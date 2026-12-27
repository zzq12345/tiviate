package app.tiviate.data.sync

import android.os.Build
import app.tiviate.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.net.Inet4Address
import java.net.InetAddress
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

object HttpClients {

    // TV: no ExoPlayerLib token. Some live dispatchers (Fengshows' FLV one, checked 2026-12-23)
    // answer a User-Agent carrying it with a download web page instead of the stream, so the
    // channel failed as "not HLS / not FLV" while PotPlayer (a different agent) played it.
    // The phone build keeps the upstream agent unchanged.
    val defaultUserAgent: String =
        "${app.tiviate.APP_NAME}/${BuildConfig.VERSION_NAME} (Linux; Android ${Build.VERSION.RELEASE})" +
            if (BuildConfig.FORM_FACTOR == "tv") "" else " ExoPlayerLib/1.11.2"

    /**
     * One shared client (one connection pool) for playlists, guides, logos and streams.
     * Follows http↔https redirects, which IPTV providers and CDNs use heavily.
     */
    fun create(userAgent: String = defaultUserAgent): OkHttpClient = OkHttpClient.Builder()
        // Async calls (playlist/EPG sync) to one provider host queued behind OkHttp's
        // default 5-per-host; streams load synchronously and never counted there.
        .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 10 })
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .dns(Ipv4FirstDns())
        .cookieJar(SessionCookies())
        // Links carrying a login (Tvheadend streams): answer the server's Basic/Digest challenge with it.
        .authenticator { _, response ->
            val url = response.request.url
            val user = java.net.URLDecoder.decode(url.username, "UTF-8")
            if (user.isEmpty()) null
            else app.tiviate.data.tvheadend.TvheadendAuthenticator(user, java.net.URLDecoder.decode(url.password, "UTF-8"))
                .authenticate(null, response)
        }
        .addInterceptor { chain ->
            val original = chain.request()
            // A remembered Digest challenge (Tvheadend) is answered at once
            // instead of Basic-then-401 (see digestChallenges); the login
            // still leaves the address, and no other header changes.
            val preemptive = preemptiveDigest(original)
            val req = (if (preemptive != null) original.newBuilder()
                .url(original.url.newBuilder().username("").password("").build())
                .header("Authorization", preemptive).build()
            else withUrlLogin(original))
                .let { if (it.header("User-Agent") == null) it.newBuilder().header("User-Agent", userAgent).build() else it }
            fun proceed(request: Request): Response {
                val response = chain.proceed(request)
                // Discussion #208 (SileC): Tvheadend asks for Digest by default, not Basic: answered once with the address's login.
                val challenge = response.headers("WWW-Authenticate").firstOrNull { it.startsWith("Digest", ignoreCase = true) }
                val url = original.url
                if (response.code == 401 && challenge == null && preemptive != null && url.username.isNotEmpty()) {
                    // The server stopped asking Digest: forget the challenge
                    // and answer Basic, as before it was ever remembered.
                    digestChallenges.remove(digestKey(url))
                    response.close()
                    return chain.proceed(request.newBuilder().header("Authorization", okhttp3.Credentials.basic(url.username, url.password)).build())
                }
                if (response.code != 401 || challenge == null || url.username.isEmpty() || original.header("Authorization") != null) return response
                rememberDigestChallenge(url, challenge)
                response.close()
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                return chain.proceed(request.newBuilder().header("Authorization", digestLogin(challenge, request.method, path, url.username, url.password)).build())
            }
            try {
                proceed(req)
            } catch (e: javax.net.ssl.SSLException) {
                // TV only, and only the case this exists for: some live FLV dispatchers hand out an
                // https:// link to a port that only speaks plain HTTP; the TLS handshake fails before
                // any stream arrives, and the same link over http is the stream meant. Anything else
                // must NOT silently downgrade -- an attacker who can break TLS could otherwise force
                // playlists, guides or Tvheadend logins onto cleartext and inject the answer. So the
                // retry is limited to a credential-free GET of an .flv stream: no Authorization (a
                // login in the address was already turned into one by withUrlLogin), no Cookie header,
                // no body. Playlists/EPG/API calls fail as TLS errors instead.
                val url = req.url
                if (!tlsDowngradeAllowed(req)) throw e
                app.tiviate.data.EventLog.note("Player", "TLS failed on an https FLV link (${url.host}): retrying over plain http")
                proceed(req.newBuilder().url(url.newBuilder().scheme("http").build()).build())
            }
        }
        .build()

    /**
     * Bounds a trickling HLS manifest: a playlist that drips bytes never trips the
     * read (inactivity) timeout, so the whole manifest call gets 12 s. Deliberately
     * NOT a blanket callTimeout on the stream client -- a progressive TS/FLV live
     * stream is one long call and would be cut mid-picture; segments and progressive
     * streams keep only connect/read (inactivity) timeouts.
     */
    fun manifestCallTimeout(): okhttp3.Interceptor = okhttp3.Interceptor { chain ->
        val path = chain.request().url.encodedPath.lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".m3u")) {
            // Interceptor.Chain has no withCallTimeout in this OkHttp; bound the
            // whole call through the call's own timeout instead (manifest only).
            chain.call().timeout().timeout(12, TimeUnit.SECONDS)
            chain.proceed(chain.request())
        } else chain.proceed(chain.request())
    }

    /**
     * Whether an https request that failed TLS may be retried over plain http (see the interceptor):
     * TV builds only, a GET with no credentials and no body, and an .flv stream path -- the one
     * dispatcher shape known to need it. Everything else keeps its TLS failure.
     */
    internal fun tlsDowngradeAllowed(req: Request): Boolean {
        val url = req.url
        return BuildConfig.FORM_FACTOR == "tv" && url.scheme == "https" && req.method == "GET" &&
            req.body == null && req.header("Authorization") == null && req.header("Cookie") == null &&
            url.username.isEmpty() && url.encodedPath.lowercase().endsWith(".flv")
    }

    /** The answer to a Digest challenge (RFC 7616: MD5 or SHA-256, qop "auth" or none). */
    internal fun digestLogin(
        challenge: String, method: String, uri: String, user: String, password: String,
        cnonce: String = java.util.UUID.randomUUID().toString().replace("-", "").take(16), nc: String = "00000001",
    ): String {
        val p = Regex("""(\w+)=(?:"([^"]*)"|([^,\s]*))""").findAll(challenge.substringAfter(' '))
            .associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
        val realm = p["realm"].orEmpty()
        val nonce = p["nonce"].orEmpty()
        val qop = p["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        val algorithm = p["algorithm"]
        val digest = java.security.MessageDigest.getInstance(if (algorithm?.startsWith("SHA-256", ignoreCase = true) == true) "SHA-256" else "MD5")
        fun h(s: String) = digest.digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        val ha1 = h("$user:$realm:$password")
        val ha2 = h("$method:$uri")
        val response = if (qop != null) h("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else h("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\"")
            if (qop != null) append(", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
            p["opaque"]?.let { append(", opaque=\"$it\"") }
            algorithm?.let { append(", algorithm=$it") }
        }
    }

    /**
     * GitHub #193 (zlxyc, a Tvheadend link "http://user:pass@host:9981/playlist/auth/channels"): the login in the address
     * was never sent, as OkHttp doesn't, and the server answered 401. It goes as HTTP Basic login, as browsers send it, and
     * leaves the address. A request that already carries its own login keeps it.
     */
    // Tvheadend asks Digest by default: every request used to pay
    // Basic -> 401 -> Digest, a serial round trip in front of each zap,
    // playlist, guide and Range reopen (an MP4 moov seek reopens twice
    // more). The challenge a server last gave for an origin and login is
    // remembered and answered preemptively, nc counting up per nonce as
    // RFC 7616 asks; a 401 anyway (a stale nonce) falls through to the
    // challenge retry in the interceptor, which refreshes the memory. It
    // is only ever sent to the origin that issued the challenge, for the
    // login in that request's own address -- the Basic header it replaces
    // was already sent there preemptively.
    private class DigestChallenge(val challenge: String, val nc: java.util.concurrent.atomic.AtomicInteger)
    private val digestChallenges = java.util.concurrent.ConcurrentHashMap<String, DigestChallenge>()

    private fun digestKey(url: okhttp3.HttpUrl) = "${url.scheme}://${url.host}:${url.port}|${url.username}"

    /** The preemptive Digest header for [req]'s login, or null when no challenge is remembered for it. */
    internal fun preemptiveDigest(req: Request): String? {
        val url = req.url
        if (url.username.isEmpty() || req.header("Authorization") != null) return null
        val remembered = digestChallenges[digestKey(url)] ?: return null
        val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        val nc = "%08x".format(remembered.nc.incrementAndGet())
        return digestLogin(remembered.challenge, req.method, path, url.username, url.password, nc = nc)
    }

    internal fun rememberDigestChallenge(url: okhttp3.HttpUrl, challenge: String) {
        if (url.username.isEmpty()) return
        // The retry answering this challenge uses nc=00000001; preemptive
        // answers count on from there. The same challenge again keeps its
        // counter: nc must not go backwards for one nonce.
        digestChallenges.compute(digestKey(url)) { _, old ->
            if (old?.challenge == challenge) old
            else DigestChallenge(challenge, java.util.concurrent.atomic.AtomicInteger(1))
        }
    }

    internal fun withUrlLogin(req: Request): Request {
        val url = req.url
        if (url.username.isEmpty() || req.header("Authorization") != null) return req
        return req.newBuilder()
            .url(url.newBuilder().username("").password("").build())
            .header("Authorization", okhttp3.Credentials.basic(url.username, url.password))
            .build()
    }
}

/**
 * Lists IPv4 addresses before IPv6 ones. Networks with half-working IPv6 (and the Android emulator)
 * accept IPv6 connections that never deliver data, which stalls logos and streams; IPv6 stays as the
 * fallback when a host has no IPv4 address or IPv4 fails.
 */
class Ipv4FirstDns(private val delegate: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val (v4, other) = delegate.lookup(hostname).partition { it is Inet4Address }
        return v4 + other
    }
}

/**
 * The cookies servers set, sent back to them until Tiviate closes, as browsers and other players do: some providers set
 * a session cookie on one request (a playlist, an "activate" channel) and refuse the streams without it. Memory only.
 */
class SessionCookies : okhttp3.CookieJar {
    // Many connections at once: a CopyOnWriteArrayList's removeAll {} from two of them closed Tiviate (report #249).
    private val jar = ArrayList<okhttp3.Cookie>()

    @Synchronized
    override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
        for (c in cookies) {
            jar.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
            if (c.expiresAt > System.currentTimeMillis()) jar += c
        }
    }

    @Synchronized
    override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> {
        val now = System.currentTimeMillis()
        jar.removeAll { it.expiresAt <= now }
        return jar.filter { it.matches(url) }
    }
}

/** A sync failure with a message suitable to show the user. */
class SyncException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Executes a GET and returns the open response; throws [SyncException] for non-2xx statuses. */
internal fun OkHttpClient.getOrThrow(url: String, userAgent: String?, what: String): Response {
    val request = Request.Builder().url(url).apply { if (!userAgent.isNullOrBlank()) header("User-Agent", userAgent) }.build()
    val response = try {
        newCall(request).execute()
    } catch (e: IOException) {
        throw SyncException("$what download failed: ${e.message ?: e.javaClass.simpleName}", e)
    }
    if (!response.isSuccessful) {
        response.close()
        throw SyncException("$what download failed: HTTP ${response.code}")
    }
    return response
}
