package app.tiviate.player

import app.tiviate.data.record.Hls
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Rewind live TV (Settings → Playback, off by default; a Tevium idea): Tiviate itself takes the live stream into
 * short segments on the device and the player plays them as a live HLS list, so the seek bar reaches back
 * [windowMs] on any channel. A plain MPEG-TS stream is cut at its keyframes ([TsSegmenter]); an HLS one has its
 * segments copied as they come. It is the one connection to the provider, as before. Encrypted HLS isn't buffered.
 */
class LiveBuffer(private val dir: File, private val http: OkHttpClient, val windowMs: Long) {
    private class Segment(val sequence: Long, val file: File, val durationUs: Long, val discontinuity: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val segments = ArrayDeque<Segment>()
    private var nextSequence = 0L
    private var droppedDiscontinuities = 0
    private var init: String? = null
    private var newConnection = false
    private var job: Job? = null
    // Bumped on every stop/start: a cancelled fill blocked in a socket read can still
    // deliver a segment afterwards, and it must not land in the next channel's buffer
    // (or mark it dead in its finally).
    @Volatile private var generation = 0L
    /** The provider call in flight now: stop() cancels it, so a timed-out or zapped-away
     *  buffer does not keep holding the account's one connection while direct playback
     *  opens its own (cancelling the coroutine alone cannot interrupt a socket read). */
    @Volatile private var currentCall: okhttp3.Call? = null

    /** Still taking the stream in (false once it stopped for good: the engine then starts it again). */
    @Volatile var alive = false
        private set

    /**
     * Starts taking [url] in; the local list once the first segment is there, or null when
     * it can't (the channel then plays as usual). One segment is enough to picture: waiting
     * for two cost a whole extra segment of spinner on every zap (a plain TS needed two
     * ~2 s cuts, so the 4 s cap expired and the wait was wasted before direct playback).
     * The fill keeps running behind the picture and the rewind depth builds forward; this
     * stays the one connection to the provider -- no parallel direct start.
     * Setup (deleting the last channel's kept segments) runs on IO, not the caller's
     * main thread, where it stalled the zap itself.
     */
    suspend fun start(url: String, userAgent: String, headers: Map<String, String>): String? = withContext(Dispatchers.IO) {
        // Claim the new generation first, under the lock: two starts racing
        // (a fast zap while the first is still setting up on IO) used to
        // both read the post-stop generation, so the loser's fill was never
        // cancelled and its call held the account's one connection beside
        // the winner's. Now the later claim invalidates the earlier fill,
        // and every get() below refuses to open a call for a stale gen.
        val gen = synchronized(lock) {
            ++generation
            job?.cancel(); job = null
            currentCall?.cancel(); currentCall = null
            alive = false
            segments.clear()
            nextSequence = 0
            droppedDiscontinuities = 0
            init = null
            newConnection = false
            dir.deleteRecursively()
            generation
        }
        if (generation != gen) return@withContext null
        if (!dir.mkdirs() || dir.usableSpace < MIN_FREE) return@withContext null
        val ready = CompletableDeferred<Boolean>()
        val fillJob = scope.launch {
            try {
                fill(url, userAgent, headers, gen) { if (synchronized(lock) { segments.size } >= START_READY) ready.complete(true) }
            } catch (e: IOException) {
                // Can't be reached, or stopped for good.
            } finally {
                if (generation == gen) alive = false
                ready.complete(false)
            }
        }
        synchronized(lock) {
            if (generation == gen) { job = fillJob; alive = true } else fillJob.cancel()
        }
        if (generation != gen) return@withContext null
        if (withTimeoutOrNull(START_TIMEOUT_MS) { ready.await() } != true) {
            // Only stop our own fill: a newer start may already own the buffer.
            if (generation == gen) stop()
            return@withContext null
        }
        File(dir, PLAYLIST).toURI().toString()
    }

    /** Stops taking the stream in; [clear] also deletes what was kept. */
    fun stop() {
        synchronized(lock) {
            generation++
            job?.cancel()
            job = null
            alive = false
            // Release the provider connection now, not when the blocked read times out.
            currentCall?.cancel()
            currentCall = null
        }
    }

    fun clear() {
        stop()
        val gen = generation
        // Deleting a window of segments is disk work: off the caller's (main) thread.
        // Skipped if a new fill has since taken the directory over.
        scope.launch {
            synchronized(lock) { if (generation == gen) dir.deleteRecursively() }
        }
    }

    private suspend fun fill(url: String, userAgent: String, headers: Map<String, String>, gen: Long, onAdded: () -> Unit) {
        val first = get(url, userAgent, headers, gen)
        val source = first.body.source()
        source.request(16)
        val headBytes = source.buffer.snapshot(minOf(16L, source.buffer.size).toInt()).toByteArray()
        val head = headBytes.toString(Charsets.UTF_8)
        // A resolver link with no extension can land on a live FLV (its final URL or Content-Type
        // says so, or the bytes do): the buffer only understands HLS/MPEG-TS, so hand the channel
        // back to play directly instead of cutting FLV up as TS or reading it as a playlist.
        if (StreamType.looksLikeFlv(headBytes) || StreamType.responseIsFlv(first.header("Content-Type"), first.request.url.toString())) {
            first.close(); throw IOException("FLV isn't kept")
        }
        // Where redirects landed: relative segment links resolve against
        // this, not the resolver link that was asked for (a redirect to a
        // CDN path made every relative segment 404 and the buffer never fill).
        val finalUrl = first.request.url.toString()
        val claimsHls = url.substringBefore('?').endsWith(".m3u8") || finalUrl.substringBefore('?').endsWith(".m3u8") || first.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true)
        // Report #178: a ".m3u8" link that streams video (TS packets start with 'G', 0x47) isn't a list; read as one it
        // grew to 272 MB and ran out of memory. A list is also never read past 2 MB.
        val hls = Hls.isPlaylist(head) || (claimsHls && !head.startsWith("G"))
        if (hls) fillHls(finalUrl, first.use { playlistText(it) }, userAgent, headers, gen, onAdded) else fillPlain(url, first, userAgent, headers, gen, onAdded)
    }

    private fun playlistText(response: Response): String {
        val source = response.body.source()
        if (source.request(MAX_PLAYLIST_BYTES + 1)) throw java.io.IOException("Not a playlist: over 2 MB")
        return source.buffer.readUtf8()
    }

    /** [response]'s body, refusing more than [limit] bytes instead of reading a stream whole. */
    private fun boundedBytes(response: Response, limit: Long): ByteArray {
        val source = response.body.source()
        if (source.request(limit + 1)) throw IOException("Segment over ${limit / (1024 * 1024)} MB")
        return source.buffer.readByteArray()
    }

    private suspend fun fillPlain(url: String, first: Response, userAgent: String, headers: Map<String, String>, gen: Long, onAdded: () -> Unit) {
        var response: Response? = first
        var failures = 0
        val bytes = ByteArray(64 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            val r = response ?: runCatching { get(url, userAgent, headers, gen) }.getOrNull()
            response = null
            var got = 0L
            if (r != null) {
                // Each connection gets its own cutter: the stream's clock may start over, so the next segment says so.
                synchronized(lock) { if (generation == gen) newConnection = segments.isNotEmpty() }
                val segmenter = TsSegmenter(TARGET_US, tvAvs3 = true, firstTargetUs = FIRST_TARGET_US) { segment, us -> if (add("ts", us, gen) { out -> segment.writeTo(out) }) onAdded() }
                try {
                    val input = r.body.byteStream()
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(bytes)
                        if (n < 0) break
                        segmenter.write(bytes, 0, n)
                        got += n
                    }
                } catch (e: IOException) {
                    // Dropped: opened again below.
                } finally {
                    r.close()
                }
            }
            failures = if (got > WORKING_BYTES) 1 else failures + 1
            if (failures > MAX_FAILURES) throw IOException("The channel kept stopping")
            delay(RETRY_MS)
        }
    }

    private suspend fun fillHls(url: String, firstText: String, userAgent: String, headers: Map<String, String>, gen: Long, onAdded: () -> Unit) {
        var playlistUrl = url
        var text = firstText
        if (Hls.isMaster(text)) {
            // TOX3 reports (Go3 Sport HD): kept without its separate sound, the channel played silent with no language
            // to pick. Such a channel plays as usual, without Rewind.
            if (Hls.separateAudio(text)) throw IOException("Separate audio isn't kept")
            playlistUrl = Hls.bestVariant(text, url) ?: throw IOException("No variant")
            // Capped like the first list (a variant link answering with a
            // stream must not be read whole into memory), and relative
            // segments resolve against where this fetch landed.
            val variant = get(playlistUrl, userAgent, headers, gen).use { it.request.url.toString() to playlistText(it) }
            playlistUrl = variant.first
            text = variant.second
        }
        var last = -1L
        var failures = 0
        while (true) {
            coroutineContext.ensureActive()
            val media = Hls.media(text, playlistUrl)
            // Start at the live edge, not the playlist's oldest segment: downloading
            // the whole window first (a minute or more of segments) competed with
            // playback for bandwidth and left the picture that far behind live.
            // Only the last READY segments are taken in; the rewind depth then
            // builds forward as new segments arrive.
            // The newest segment may still be being written; starting from the
            // segment before it avoids a short/404 first fetch stalling the
            // buffer (it is picked up complete on the next poll). Only that
            // one segment is fetched before the picture; the rest of the
            // window is not downloaded up front.
            val initial = last == -1L && media.segments.size > START_READY
            val take = if (initial) media.segments.dropLast(1) else media.segments
            if (initial) {
                // A two-segment list leaves one in take: index -1 crashed
                // the fill and the buffer never started. Start before it.
                last = take.getOrNull(take.size - START_READY - 1)?.sequence
                    ?: (take.first().sequence - 1)
            }
            if (media.encrypted) throw IOException("Encrypted streams aren't kept")
            media.init?.let { uri -> if (init == null && generation == gen) { File(dir, "init.mp4").writeBytes(get(uri, userAgent, headers, gen).use { boundedBytes(it, MAX_INIT_BYTES) }); if (generation == gen) init = "init.mp4" } }
            for (s in take) {
                if (s.sequence <= last) continue
                last = s.sequence
                // Bounded by the segment's own length: a segment link that
                // streams forever (or a wrong link) must not be read whole
                // into memory on a low-end box.
                val data = runCatching { get(s.uri, userAgent, headers, gen).use { boundedBytes(it, liveBufferSegmentLimitBytes(s.durationMs)) } }.getOrNull() ?: continue
                if (add(if (media.init != null) "m4s" else "ts", s.durationMs * 1000, gen) { out -> out.write(data) }) onAdded()
            }
            if (media.ended) return
            delay((media.targetDurationMs / 2).coerceIn(1_000, 6_000))
            text = try {
                get(playlistUrl, userAgent, headers, gen).use { r ->
                    playlistUrl = r.request.url.toString()
                    playlistText(r)
                }.also { failures = 0 }
            } catch (e: IOException) {
                if (++failures > MAX_FAILURES) throw e
                text
            }
        }
    }

    /**
     * A new segment; the oldest go once the rest still fill the window (or while storage
     * runs short); then the list. False when [gen] is no longer the running fill: the
     * segment is dropped, not written into the next channel's buffer.
     */
    private fun add(extension: String, durationUs: Long, gen: Long, write: (java.io.OutputStream) -> Unit): Boolean = synchronized(lock) {
        if (generation != gen) return false
        val sequence = nextSequence++
        val file = File(dir, "seg_$sequence.$extension").apply { outputStream().use(write) }
        segments.addLast(Segment(sequence, file, durationUs, newConnection))
        newConnection = false
        var total = segments.sumOf { it.durationUs }
        while (segments.size > READY && (total - segments.first().durationUs >= windowMs * 1000 || dir.usableSpace < RESERVE)) {
            val old = segments.removeFirst()
            total -= old.durationUs
            if (old.discontinuity) droppedDiscontinuities++
            old.file.delete()
        }
        writePlaylist()
        true
    }

    private fun writePlaylist() {
        val target = maxOf(1, segments.maxOf { Math.ceil(it.durationUs / 1e6).toInt() })
        val text = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:").append(if (init != null) 6 else 3).append('\n')
            append("#EXT-X-TARGETDURATION:").append(target).append('\n')
            append("#EXT-X-MEDIA-SEQUENCE:").append(segments.first().sequence).append('\n')
            append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(droppedDiscontinuities).append('\n')
            init?.let { append("#EXT-X-MAP:URI=\"").append(it).append("\"\n") }
            for (s in segments) {
                if (s.discontinuity) append("#EXT-X-DISCONTINUITY\n")
                append(String.format(Locale.US, "#EXTINF:%.3f,\n", s.durationUs / 1e6)).append(s.file.name).append('\n')
            }
        }
        // Replaced whole, so the player never reads half a list.
        val tmp = File(dir, "$PLAYLIST.tmp").apply { writeText(text) }
        val list = File(dir, PLAYLIST)
        if (!tmp.renameTo(list)) { list.delete(); tmp.renameTo(list) }
    }

    private fun get(url: String, userAgent: String, headers: Map<String, String>, gen: Long): Response {
        // A stale fill (zapped away, timed out) must never open a new call:
        // it would hold the single-connection account beside the direct
        // playback that replaced it, until a read timeout freed it. The
        // assignment is under stop()'s lock, closing the race where
        // stop() read currentCall just before this call was published.
        val request = Request.Builder().url(url).header("User-Agent", userAgent).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val call = http.newCall(request)
        // Publish under the lock stop() takes: a stale fill must not
        // overwrite the new channel's currentCall with its own (stop()
        // would then cancel the dead call and leave the live one holding
        // the account's one connection).
        synchronized(lock) {
            if (generation != gen) { call.cancel(); throw IOException("buffer superseded") }
            currentCall = call
        }
        val response = call.execute()
        if (generation != gen) { response.close(); throw IOException("buffer superseded") }
        if (!response.isSuccessful) {
            response.close()
            throw IOException("HTTP ${response.code}")
        }
        return response
    }

    companion object {
        private const val MAX_PLAYLIST_BYTES = 2L * 1024 * 1024
        private const val MAX_INIT_BYTES = 16L * 1024 * 1024
        const val PLAYLIST = "live.m3u8"
        /** Segments kept at minimum before the oldest may go (the rewind floor). */
        private const val READY = 2
        /** Segments before the player starts: the first one pictures, the fill runs on behind it. */
        private const val START_READY = 1
        private const val TARGET_US = 2_000_000L
        /** The first plain-TS cut comes at the first keyframe past 1 s, not 2 s: the picture
         *  starts a GOP earlier; later segments keep the 2 s target. */
        private const val FIRST_TARGET_US = 1_000_000L
        private const val START_TIMEOUT_MS = 4_000L
        private const val MAX_FAILURES = 8
        private const val RETRY_MS = 3_000L
        private const val WORKING_BYTES = 1_000_000L
        /** Not started with less free; the oldest go early below [RESERVE]. */
        private const val MIN_FREE = 300L * 1024 * 1024
        private const val RESERVE = 200L * 1024 * 1024
    }
}

/**
 * How many bytes one kept HLS segment may be: generous for its stated
 * length (16 MB/s is ~128 Mbit/s, above any broadcast segment), with a
 * floor for lists that state no length, and a ceiling so a bogus stated
 * length cannot license an unbounded read. Pure, for tests.
 */
internal fun liveBufferSegmentLimitBytes(durationMs: Long): Long {
    val seconds = (durationMs.coerceIn(0, 600_000) / 1_000) + 5
    return maxOf(32L * 1024 * 1024, seconds * 16L * 1024 * 1024)
}
