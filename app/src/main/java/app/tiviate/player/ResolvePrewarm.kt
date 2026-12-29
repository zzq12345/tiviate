package app.tiviate.player

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Neighbour resolver pre-warming: many lists carry thousands of PHP resolver links
 * (a local KSWEB or router script, `http://127.0.0.1:8080/x.php?id=...`) that answer
 * with a 302 to the real stream. Zapping waits on that script every time. Once a
 * channel plays steadily, the two channels either side have their resolver links
 * followed in the background and the final stream address kept for a few minutes,
 * so a CH+/CH- zap starts on the resolved address at once.
 *
 * Only the redirect chain is followed, by hand: the moment a hop lands on a direct
 * stream address it is stored WITHOUT being opened -- no stream session is started
 * early (single-connection providers), and no body is downloaded. A resolver that
 * answers 200 with a playlist body instead of redirecting is left alone: there is
 * no final address to keep, and the original link plays as before.
 *
 * The kept address can go stale (short-lived tokens, one-shot links), so playback
 * treats it as a hint: on failure the entry is dropped and the original resolver
 * link is retried once before the usual failover chain (PlayerController).
 */
object ResolvePrewarm {

    /** How long a resolved address is trusted. Resolver tokens are usually minutes-lived. */
    const val TTL_MS = 180_000L

    /** At most this many resolved addresses are kept; the least recently used go first. */
    const val MAX_ENTRIES = 64

    /** Redirect hops followed before giving up (resolver -> CDN -> stream is two). */
    private const val MAX_HOPS = 5

    /** Direct stream/container extensions: never a resolver, never pre-warmed, and a
     *  redirect landing on one is the final address (stored, not opened). */
    private val DIRECT_EXTENSIONS = setOf(
        "m3u8", "mpd", "ts", "flv", "f4v", "mp4", "m4v", "mkv", "mov", "avi", "webm",
        "mp3", "aac", "mp2", "m4s", "mpg", "mpeg", "wmv", "asf",
    )

    private data class Entry(val resolvedUrl: String, val storedAtMs: Long)

    // Access-ordered, so the eldest entry is the least recently used one.
    private val cache = LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true)

    /** At most two resolver requests in flight, however many neighbours queue up. */
    private val gate = Semaphore(2)

    /**
     * True when [url] looks like a resolver link worth pre-warming: http(s), not a
     * direct stream address, and either a `.php` path or a query string (the shape
     * of `x.php?id=...` and `play?id=...` scripts). A plain path with neither is
     * left alone -- it is as likely a direct stream with a hidden extension.
     */
    fun isResolverUrl(url: String): Boolean {
        val parsed = parse(url) ?: return false
        if (parsed.extension in DIRECT_EXTENSIONS) return false
        return parsed.extension == "php" || parsed.hasQuery
    }

    /** True when [url] is a direct stream address: a redirect landing here is final. */
    fun isDirectStreamUrl(url: String): Boolean {
        val parsed = parse(url) ?: return false
        return parsed.extension in DIRECT_EXTENSIONS
    }

    private class Parsed(val extension: String, val hasQuery: Boolean)

    private fun parse(url: String): Parsed? {
        val scheme = url.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val rest = url.substringAfter("://")
        val path = rest.substringAfter('/', "").substringBefore('?').substringBefore('#')
        if (path.isEmpty() && '?' !in rest) return null
        val lastSegment = path.substringAfterLast('/')
        val extension = if ('.' in lastSegment) lastSegment.substringAfterLast('.').lowercase() else ""
        return Parsed(extension, hasQuery = '?' in rest.substringBefore('#'))
    }

    /** The kept final address for [url], or null when absent or older than [TTL_MS]. */
    @Synchronized
    fun cached(url: String, nowMs: Long = System.currentTimeMillis()): String? {
        val entry = cache[url] ?: return null
        if (nowMs - entry.storedAtMs > TTL_MS) {
            cache.remove(url)
            return null
        }
        return entry.resolvedUrl
    }

    /** Keeps [resolvedUrl] for [url], evicting least recently used entries past the cap. */
    @Synchronized
    fun store(url: String, resolvedUrl: String, nowMs: Long = System.currentTimeMillis()) {
        if (resolvedUrl == url) return
        cache[url] = Entry(resolvedUrl, nowMs)
        while (cache.size > MAX_ENTRIES) cache.remove(cache.keys.first())
    }

    /** Drops any kept address for [url] (it failed to play; do not offer it again). */
    @Synchronized
    fun evict(url: String) {
        cache.remove(url)
    }

    @Synchronized
    internal fun size(): Int = cache.size

    @Synchronized
    internal fun clear() = cache.clear()

    /**
     * Follows [url]'s redirect chain and keeps the final address. Silent on every
     * failure: pre-warming must never disturb the channel being watched. Already
     * cached and still fresh links are skipped. Cancelling the calling coroutine
     * cancels the in-flight request (a zap abandons the old neighbours).
     */
    suspend fun warm(client: OkHttpClient, url: String, headers: Map<String, String>, userAgent: String?) {
        if (!isResolverUrl(url) || cached(url) != null) return
        gate.withPermit {
            if (cached(url) != null) return
            val resolved = runCatching { resolve(client, url, headers, userAgent) }
                .getOrElse { if (it is CancellationException) throw it else null }
            if (resolved != null) store(url, resolved)
        }
    }

    /**
     * The final address behind [url]'s redirects, or null when the chain does not
     * end on a different address. Each hop is a GET whose body is closed unread;
     * a hop landing on a direct stream address returns it unopened. A 200 answer
     * (a playlist body, an error page) ends the chain with nothing to keep.
     */
    internal suspend fun resolve(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        userAgent: String?,
    ): String? {
        // Manual redirects, bounded time: a slow script must not hold a warm slot.
        val noRedirect = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        var current = url
        repeat(MAX_HOPS) {
            val request = Request.Builder().url(current).apply {
                headers.forEach { (name, value) -> runCatching { header(name, value) } }
                if (!userAgent.isNullOrBlank()) header("User-Agent", userAgent)
            }.build()
            val location = noRedirect.newCall(request).awaitLocation() ?: return null
            val next = request.url.resolve(location)?.toString() ?: return null
            if (next == url) return null
            if (isDirectStreamUrl(next) || !isResolverUrl(next)) return next
            current = next
        }
        return null
    }

    /** The Location header of a redirect answer; null for any other answer. Body closed unread. */
    private suspend fun Call.awaitLocation(): String? = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val location = response.use {
                    if (it.code in 300..399) it.header("Location") else null
                }
                if (cont.isActive) cont.resume(location)
            }
        })
    }
}
