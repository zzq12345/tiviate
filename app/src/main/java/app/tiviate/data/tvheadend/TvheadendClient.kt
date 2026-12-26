package app.tiviate.data.tvheadend

import app.tiviate.data.sync.SyncException
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import org.json.JSONArray
import org.json.JSONObject

/** A channel of a Tvheadend server. [icon] is as the server wrote it (often a path on the server itself). */
data class TvheadendChannel(
    val uuid: String,
    val name: String,
    /** The channel number the server gives it; null when it has none (0 there). */
    val number: Int?,
    val icon: String?,
    /** The uuids of its channel tags, in the server's order; the first is its main group. */
    val tagUuids: List<String>,
    val enabled: Boolean,
)

/** Live tuner reading for the playing channel; null fields are readings the server did not give. */
data class TvheadendSignal(
    val frequencyMHz: Double?,
    val signalPercent: Int?,
    val signalDbm: Double?,
    val snrPercent: Int?,
    val snrDb: Double?,
)

/** A channel tag: a group of channels, as the server's web interface shows them. */
data class TvheadendTag(val uuid: String, val name: String, val enabled: Boolean)

/** A recording on the server (scheduled, recording or finished), from its DVR list. Times are epoch seconds. */
data class TvheadendRecording(
    val uuid: String,
    val title: String,
    val subtitle: String?,
    val description: String?,
    val channelName: String?,
    val startSec: Long,
    val stopSec: Long,
    val status: String?,
)

/**
 * A Tvheadend server's HTTP API (the one its web interface uses), spoken to with the viewer's login.
 *
 * Tvheadend asks for Digest authentication by default (its "plain" setting asks for Basic instead), so every request
 * here goes through [TvheadendAuthenticator], which answers whichever challenge the server sends. An empty username
 * means the server lets anyone in: no login is sent at all.
 *
 * Playing a channel is the one thing this cannot authenticate the same way: a stored channel row can only carry a
 * fixed link and fixed headers, and a Digest answer depends on the server's nonce. [streamUrl] therefore carries the
 * login in the link itself (the form Tvheadend's own stream links take, and one Digest-capable players answer the
 * challenge from), and the sync also stores a Basic Authorization header with the channel, which is what the
 * in-app player's OkHttp sends. A server set to Digest only will refuse that header: playback then needs an
 * authenticator on the player's client, which no channel row can give it.
 */
class TvheadendClient(
    private val http: OkHttpClient,
    server: String,
    username: String,
    private val password: String,
    private val userAgent: String? = null,
) {
    /** The server's address, normalised ([normalizeServer]): no trailing slash, no login in it. */
    val base: String = normalizeServer(server)

    private val user = username.trim()

    /** The shared client with this server's login answering its challenges; the plain client when there is no login. */
    private val authed: OkHttpClient =
        if (user.isEmpty()) http else http.newBuilder().authenticator(TvheadendAuthenticator(user, password)).build()

    /**
     * [http] with this server's login, but only for a link on this server itself: a guide link the viewer typed that
     * points elsewhere must never be answered with this login, however it challenges.
     */
    fun httpFor(url: String): OkHttpClient {
        if (user.isEmpty()) return http
        val target = url.toHttpUrlOrNull() ?: return http
        val origin = base.toHttpUrlOrNull() ?: return http
        val same = target.scheme == origin.scheme && target.host == origin.host && target.port == origin.port
        return if (same) authed else http
    }

    /** The server's own guide for all its channels, as XMLTV. It wants the login too: fetch it through [httpFor]. */
    fun xmltvUrl(): String = "$base/xmltv/channels"

    /** A channel's live stream (an MPEG-TS mux), with the login in the link (see the class note). */
    fun streamUrl(channelUuid: String): String = withLogin("$base/stream/channel/${encodePath(channelUuid)}")

    /** The Basic Authorization header for this login, to store with a channel; null when there is no login. */
    fun basicHeader(): String? = if (user.isEmpty()) null else Credentials.basic(user, password)

    /** A channel icon as a link the picture loader can fetch: paths on the server get the login, other links stay. */
    fun iconUrl(icon: String?): String? {
        val link = icon?.trim()?.ifEmpty { null } ?: return null
        val parsed = link.toHttpUrlOrNull()
        return when {
            parsed != null -> if (httpFor(link) === authed) withLogin(link) else link
            link.startsWith("/") -> withLogin(origin() + link)
            else -> withLogin("$base/$link")
        }
    }

    /** Every channel the login may see, disabled ones included (the sync leaves those out). */
    fun channels(): List<TvheadendChannel> = grid("/api/channel/grid", "Channels").mapNotNull(::channelOf)

    /** Every channel tag, disabled ones included. */
    fun tags(): List<TvheadendTag> = grid("/api/channeltag/grid", "Channel groups").mapNotNull(::tagOf)

    /** The server's recordings: scheduled, recording and finished, as its DVR list has them. */
    fun listRecordings(): List<TvheadendRecording> = grid("/api/dvr/entry/grid", "Recordings").mapNotNull(::recordingOf)

    /**
     * The tuner reading for [channelName] as it plays: the active subscription names the service
     * ("DVB-T #0/Network/602MHz/Channel"), the input status carries signal/SNR for that mux.
     * Null when no subscription/input matches or the login may not read status (admin-only on
     * Tvheadend); callers simply hide the reading then.
     */
    fun signalFor(channelName: String): TvheadendSignal? = runCatching {
        parseSignal(get("/api/status/subscriptions", "Signal"), get("/api/status/inputs", "Signal"), channelName)
    }.getOrNull()

    /**
     * Books a recording of one guide event ([eventId], the server's EPG event id) under the DVR profile
     * [configUuid] (the server's default when null). Returns the new recording's uuid when the server names it.
     */
    fun scheduleRecording(eventId: Long, configUuid: String? = null): String? {
        val query = "event_id=$eventId" + (configUuid?.trim()?.ifEmpty { null }?.let { "&config_uuid=${encodePath(it)}" } ?: "")
        val body = get("/api/dvr/entry/create_by_event?$query", "Recording")
        return runCatching { JSONObject(body).optString("uuid").trim().ifEmpty { null } }.getOrNull()
    }

    /** One grid answer, page by page: a grid lists [PAGE] entries at a time unless asked for more. */
    private fun grid(path: String, what: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var start = 0
        while (true) {
            val root = try {
                JSONObject(get("$path?start=$start&limit=$PAGE", what))
            } catch (e: org.json.JSONException) {
                throw SyncException("$what download failed: the server sent an answer Tiviate couldn't read. Is this a Tvheadend server?", e)
            }
            val entries = root.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until entries.length()) entries.optJSONObject(i)?.let(out::add)
            val total = root.optInt("total", out.size)
            if (entries.length() == 0 || entries.length() < PAGE || out.size >= total) return out
            start += entries.length()
        }
    }

    private fun get(path: String, what: String): String {
        if (base.toHttpUrlOrNull() == null) {
            throw SyncException("Couldn't reach the Tvheadend server. Check its address (for example http://192.168.1.10:9981).")
        }
        val request = Request.Builder().url(base + path)
            .apply { if (!userAgent.isNullOrBlank()) header("User-Agent", userAgent) }
            .build()
        try {
            authed.newCall(request).execute().use { response ->
                if (response.code == 401 || response.code == 403) {
                    throw SyncException("Tvheadend login failed — check the username and password")
                }
                if (!response.isSuccessful) throw SyncException("$what download failed: HTTP ${response.code}")
                return response.body.string()
            }
        } catch (e: SyncException) {
            throw e
        } catch (e: IOException) {
            throw SyncException("Couldn't reach the Tvheadend server. Check its address (for example http://192.168.1.10:9981).", e)
        }
    }

    /** [url] with this login in it ("http://user:pass@host/…"), for links fetched without an authenticator. */
    private fun withLogin(url: String): String {
        if (user.isEmpty()) return url
        val parsed = url.toHttpUrlOrNull() ?: return url
        return parsed.newBuilder().username(user).password(password).build().toString()
    }

    private fun origin(): String = base.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" } ?: base

    companion object {
        private const val PAGE = 1000

        /**
         * The server's address as the API wants it: a scheme (http when none was typed), no trailing slash, no login
         * or query in it. A plain http address with no port and no path is a Tvheadend on its own port, 9981; an
         * address with a path is behind a proxy (or has an http root) and keeps the port it was given. Write the
         * port out (":80") for a proxy on the plain http port with no path.
         */
        fun normalizeServer(server: String): String {
            var u = server.trim().trimEnd('/')
            if (u.isEmpty()) return u
            if ("://" !in u) u = "http://$u"
            val parsed = u.toHttpUrlOrNull() ?: return u
            val builder = parsed.newBuilder().username("").password("").query(null).fragment(null)
            val authority = u.substringAfter("://").substringBefore('/').substringAfterLast('@')
            val hasPort = if (authority.startsWith("[")) authority.substringAfter(']', "").startsWith(":") else ':' in authority
            val path = parsed.encodedPath.trimEnd('/')
            if (!hasPort && parsed.scheme == "http" && path.isEmpty()) builder.port(9981)
            builder.encodedPath(path.ifEmpty { "/" })
            return builder.build().toString().trimEnd('/')
        }

        /** The XMLTV guide link of a server address as typed, before any login is known. */
        fun xmltvUrl(server: String): String = "${normalizeServer(server)}/xmltv/channels"

        /** A channel grid answer, as [channels] reads it. */
        fun parseChannels(json: String): List<TvheadendChannel> = entries(json).mapNotNull(::channelOf)

        /** A channel tag grid answer, as [tags] reads it. */
        fun parseTags(json: String): List<TvheadendTag> = entries(json).mapNotNull(::tagOf)

        /** A DVR grid answer, as [listRecordings] reads it. */
        fun parseRecordings(json: String): List<TvheadendRecording> = entries(json).mapNotNull(::recordingOf)

        /** Subscription + input status answers, matched to [channelName]; see [signalFor]. */
        fun parseSignal(subscriptionsJson: String, inputsJson: String, channelName: String): TvheadendSignal? {
            val subs = entries(subscriptionsJson)
            val sub = subs.firstOrNull { it.optString("channel").equals(channelName, ignoreCase = true) }
                ?: subs.firstOrNull { it.optString("service").substringAfterLast('/').equals(channelName, ignoreCase = true) }
                ?: return null
            val service = sub.optString("service")
            val frequency = frequencyMHz(service)
            val adapter = service.substringBefore('/').trim()
            val inputs = entries(inputsJson).filter { it.optInt("subs", 0) > 0 || it.has("signal") || it.has("snr") }
            val input = inputs.firstOrNull { o ->
                val stream = o.optString("stream")
                (frequency == null || frequencyMHz(stream) == frequency) &&
                    (adapter.isEmpty() || o.optString("input").contains(adapter, ignoreCase = true) || stream.contains(adapter, ignoreCase = true))
            } ?: inputs.firstOrNull { frequency != null && frequencyMHz(it.optString("stream")) == frequency }
                ?: inputs.singleOrNull()
                ?: return null
            val (signalPercent, signalDbm) = reading(input, "signal", "signal_scale")
            val (snrPercent, snrDb) = reading(input, "snr", "snr_scale")
            if (frequency == null && signalPercent == null && signalDbm == null && snrPercent == null && snrDb == null) return null
            return TvheadendSignal(frequency ?: frequencyMHz(input.optString("stream")), signalPercent, signalDbm, snrPercent, snrDb)
        }

        private fun frequencyMHz(text: String): Double? =
            Regex("""(\d+(?:\.\d+)?)\s*MHz""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toDoubleOrNull()

        /** Scale 1: relative, 65535 = 100%. Scale 2: absolute, 1000 = 1 dB. No scale: negative is dB, else relative. */
        private fun reading(o: JSONObject, value: String, scale: String): Pair<Int?, Double?> {
            if (!o.has(value) || o.isNull(value)) return null to null
            val raw = o.optDouble(value, Double.NaN)
            if (raw.isNaN()) return null to null
            return when (o.optInt(scale, if (raw < 0) 2 else 1)) {
                1 -> (raw * 100.0 / 65535.0).toInt().coerceIn(0, 100) to null
                2 -> null to raw / 1000.0
                else -> null to null
            }
        }

        private fun entries(json: String): List<JSONObject> {
            val array = runCatching { JSONObject(json).optJSONArray("entries") }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        }

        private fun channelOf(o: JSONObject): TvheadendChannel? {
            val uuid = o.optString("uuid").trim().ifEmpty { return null }
            val tags = o.optJSONArray("tags")?.let { array ->
                (0 until array.length()).mapNotNull { array.optString(it).trim().ifEmpty { null } }
            }.orEmpty()
            return TvheadendChannel(
                uuid = uuid,
                name = o.optString("name").trim().ifEmpty { uuid },
                number = o.optInt("number", 0).takeIf { it > 0 },
                icon = o.optString("icon_public_url").trim().ifEmpty { null } ?: o.optString("icon").trim().ifEmpty { null },
                tagUuids = tags,
                enabled = bool(o, "enabled", default = true),
            )
        }

        private fun tagOf(o: JSONObject): TvheadendTag? {
            val uuid = o.optString("uuid").trim().ifEmpty { return null }
            val name = o.optString("name").trim().ifEmpty { return null }
            return TvheadendTag(uuid, name, bool(o, "enabled", default = true))
        }

        private fun recordingOf(o: JSONObject): TvheadendRecording? {
            val uuid = o.optString("uuid").trim().ifEmpty { return null }
            return TvheadendRecording(
                uuid = uuid,
                title = o.optString("disp_title").trim().ifEmpty { o.optString("title").trim() },
                subtitle = o.optString("disp_subtitle").trim().ifEmpty { null },
                description = o.optString("disp_description").trim().ifEmpty { null },
                channelName = o.optString("channelname").trim().ifEmpty { null },
                startSec = o.optLong("start", 0),
                stopSec = o.optLong("stop", 0),
                status = o.optString("status").trim().ifEmpty { null },
            )
        }

        /** A grid flag: a JSON boolean, or the 1/0 and "true"/"false" some answers write instead. */
        private fun bool(o: JSONObject, name: String, default: Boolean): Boolean = when (val v = o.opt(name)) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> v.equals("true", ignoreCase = true) || v == "1"
            else -> default
        }

        private fun encodePath(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}

/**
 * Answers a server's login challenge with [username] and [password]: Digest when it is offered (Tvheadend's
 * default), Basic when that is all it asks for. A challenge already answered once is not answered again, unless the
 * server says the nonce went stale.
 */
class TvheadendAuthenticator(
    private val username: String,
    private val password: String,
    private val cnonce: () -> String = { randomHex() },
) : Authenticator {

    override fun authenticate(route: Route?, response: Response): Request? {
        val prior = response.request.header("Authorization")
        val digest = response.challenges().firstOrNull { it.scheme?.equals("Digest", ignoreCase = true) == true }
        if (digest != null) {
            val params = digest.authParams.mapKeys { it.key?.lowercase() ?: "" }
            val stale = params["stale"]?.equals("true", ignoreCase = true) == true
            // A Basic header stored with a channel is replaced; a Digest answer of our own that was refused is final.
            if (prior != null && prior.startsWith("Digest", ignoreCase = true) && !stale) return null
            val uri = response.request.url.encodedPath + (response.request.url.encodedQuery?.let { "?$it" } ?: "")
            val header = TvheadendAuth.digestHeader(username, password, response.request.method, uri, params, cnonce())
                ?: return null
            return response.request.newBuilder().header("Authorization", header).build()
        }
        if (response.challenges().any { it.scheme?.equals("Basic", ignoreCase = true) == true }) {
            if (prior != null && prior.startsWith("Basic", ignoreCase = true)) return null
            return response.request.newBuilder().header("Authorization", Credentials.basic(username, password)).build()
        }
        return null
    }

    private companion object {
        fun randomHex(): String {
            val bytes = ByteArray(8)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

/** The Digest answer itself (RFC 7616): MD5 as Tvheadend asks, SHA-256 where a server asks for that instead. */
object TvheadendAuth {

    /**
     * The Authorization header for one challenge ([params] as OkHttp parsed it), or null when the challenge asks for
     * something not answered here (no nonce, an unknown algorithm, or integrity protection only).
     */
    fun digestHeader(
        username: String,
        password: String,
        method: String,
        uri: String,
        params: Map<String, String>,
        cnonce: String,
    ): String? {
        val nonce = params["nonce"]?.ifEmpty { null } ?: return null
        val realm = params["realm"].orEmpty()
        val algorithm = params["algorithm"]?.ifEmpty { null } ?: "MD5"
        val hashName = when (algorithm.uppercase().removeSuffix("-SESS")) {
            "MD5" -> "MD5"
            "SHA-256" -> "SHA-256"
            else -> return null
        }
        val qop = params["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        if (params.containsKey("qop") && qop == null) return null
        var ha1 = hash(hashName, "$username:$realm:$password")
        if (algorithm.uppercase().endsWith("-SESS")) ha1 = hash(hashName, "$ha1:$nonce:$cnonce")
        val ha2 = hash(hashName, "$method:$uri")
        val nc = "00000001"
        val answer = if (qop != null) hash(hashName, "$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else hash(hashName, "$ha1:$nonce:$ha2")
        val parts = ArrayList<String>()
        parts += "username=${quoted(username)}"
        parts += "realm=${quoted(realm)}"
        parts += "nonce=${quoted(nonce)}"
        parts += "uri=${quoted(uri)}"
        parts += "response=${quoted(answer)}"
        parts += "algorithm=$algorithm"
        if (qop != null) {
            parts += "qop=$qop"
            parts += "nc=$nc"
            parts += "cnonce=${quoted(cnonce)}"
        }
        params["opaque"]?.let { parts += "opaque=${quoted(it)}" }
        return parts.joinToString(", ", prefix = "Digest ")
    }

    private fun hash(name: String, text: String): String =
        MessageDigest.getInstance(name).digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
