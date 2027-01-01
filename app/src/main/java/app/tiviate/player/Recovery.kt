package app.tiviate.player

import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException

/** Exponential backoff for reconnecting a failed stream: 1, 2, 4, 8, 16 s, then give up. */
class RetryPolicy(private val delaysMs: List<Long> = listOf(1_000, 2_000, 4_000, 8_000, 16_000)) {
    fun nextDelay(attempt: Int): Long? = delaysMs.getOrNull(attempt)

    companion object {
        /**
         * Slower, longer schedule (~83 s) for "account busy" refusals: the stream is fine, another
         * session holds the account's only connection and usually frees it within a minute.
         */
        fun accountBusy() = RetryPolicy(listOf(3_000, 5_000, 8_000, 10_000, 12_000, 15_000, 15_000, 15_000))
    }
}

/**
 * Why a channel isn't playing, in words a viewer understands. Each issue carries its own retry
 * schedule: an account busy elsewhere is worth waiting for; a channel that's down at the provider is not.
 */
enum class PlaybackIssue(val title: String, val body: String, val retry: RetryPolicy, val longRetry: Boolean = false) {
    CHANNEL_UNAVAILABLE(
        "This channel isn't available right now",
        "Your provider couldn't start this channel. It is probably down at the provider's end — other channels should still play.",
        RetryPolicy(listOf(1_000, 3_000)),
    ),
    ACCOUNT_BUSY(
        "Your account is in use elsewhere",
        "Your provider allows a limited number of connections and another device is using it. Close the other player, then try again.",
        RetryPolicy.accountBusy(),
        longRetry = true,
    ),
    ACCESS_DENIED(
        "Your provider denied access",
        "Your subscription may have expired, or this channel isn't part of your package.",
        RetryPolicy(listOf(2_000)),
    ),
    NO_CONNECTION(
        "Can't reach the stream",
        "Check that this device is connected to the internet. Tiviate keeps trying automatically.",
        RetryPolicy(),
    ),
    UNSUPPORTED_FORMAT(
        "This device can't play this channel",
        "The channel uses a format this TV can't decode. Try opening it in another player.",
        RetryPolicy(emptyList()),
    ),
    DRM_REFUSED(
        "This channel's protection couldn't be unlocked",
        "The channel is protected (DRM) and its licence or keys weren't accepted. The keys in your playlist may be out of date, or this device doesn't support this protection.",
        RetryPolicy(emptyList()),
    ),
    UNKNOWN(
        "Playback stopped",
        "Something went wrong while playing this channel.",
        RetryPolicy(),
    ),
    ;

    companion object {
        /**
         * [played]: the stream had already shown its picture. Bytes it can't read then (an error page or cut-off data from
         * the server mid-stream, a busy account) are the provider's hiccup, not a format this device can't play: it was
         * playing that format a moment ago. Those reconnect (GitHub #217, reports 447, 449, 456).
         */
        fun classify(httpStatus: Int?, errorCode: Int, played: Boolean = false): PlaybackIssue = when {
            // Reports 589, 625: hours in, a damaged piece of Dolby sound read as a format with no name ("Sample MIME type is null").
            played && httpStatus == null && (errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED) -> UNKNOWN
            errorCode in PlaybackException.ERROR_CODE_DRM_UNSPECIFIED..PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED -> DRM_REFUSED
            httpStatus == 458 || httpStatus == 407 || httpStatus == 429 || httpStatus == 509 -> ACCOUNT_BUSY
            httpStatus == 401 || httpStatus == 403 -> ACCESS_DENIED
            httpStatus != null && httpStatus >= 400 -> CHANNEL_UNAVAILABLE
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> NO_CONNECTION
            // Decoder init/query failure is not "this format can't be decoded": Now News showed a
            // picture in the preview, then the secure decoder failed to initialise (busy after the
            // previous channel/preview, a transient resource refusal) and the viewer got the
            // "can't play this channel" card with no retry at all. It reconnects on the ordinary
            // schedule instead; the engine's own fallback (fresh player, next decoder, software)
            // runs first, so this only decides what happens when those are spent.
                errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> NO_CONNECTION
            // Reports 279, 438: Media3's own operations taking too long ("Detaching surface timed out" on slow boxes) are
            // no network trouble: the channel starts again at once, without "no connection".
            errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> UNKNOWN
            errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> UNKNOWN
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> UNSUPPORTED_FORMAT
            else -> UNKNOWN
        }
    }
}

/**
 * The next DRM retry stage after a DRM failure, or null when the stages are spent (the
 * DRM_REFUSED card then shows). Stage 1: a fresh player, so the preview's or previous
 * channel's sessions are closed before new ones open. Stage 2: a single DRM session — a
 * multi-session manager opens a session per track (Now News: video plus four sound
 * tracks), and an old box's DRM (Phicomm N1, Android 7) answers the extra sessions with
 * ERROR_CODE_DRM_SYSTEM_ERROR / CryptoException "Unknown Error". Stage 3: the same,
 * with Widevine forced to security level L3 — the box's L1 (secure decoder / TEE) path
 * is the broken one on such firmware, while other players, which ask for L3, play the
 * same MPD. Content and licence-expiry errors are not retried: a new session at another
 * level cannot fix keys that do not match the content.
 */
internal fun drmRetryStage(errorCode: Int, spent: Int): Int? {
    val retryable = errorCode == PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR ||
        errorCode == PlaybackException.ERROR_CODE_DRM_UNSPECIFIED ||
        errorCode == PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED ||
        errorCode == PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED
    if (!retryable || spent >= 3) return null
    return spent + 1
}

/**
 * Detects streams that are stuck: buffering for longer than [bufferingLimitMs], or "playing" while the
 * position hasn't moved for [frozenLimitMs] (a frozen picture). Fed once per second by the engine.
 */
class StallWatchdog(var bufferingLimitMs: Long = 20_000, private val frozenLimitMs: Long = 10_000) {
    private var bufferingSince: Long? = null
    private var lastPosition: Long = Long.MIN_VALUE
    private var lastAdvanceAt: Long? = null

    /** Returns true when the stream should be re-prepared. [arriving]: data came in since the last sample, too little to play yet. */
    fun onSample(nowMs: Long, isPlaying: Boolean, isBuffering: Boolean, positionMs: Long, arriving: Boolean = false): Boolean {
        if (isBuffering) {
            val since = bufferingSince ?: nowMs.also { bufferingSince = it }
            // GitHub #230 (restart after 5 s): each restart threw away the half-loaded piece, so the channel never filled up.
            if (nowMs - since >= bufferingLimitMs && !(arriving && nowMs - since < ARRIVING_LIMIT_MS)) return trigger()
        } else {
            bufferingSince = null
        }

        if (isPlaying) {
            if (positionMs != lastPosition || lastAdvanceAt == null) {
                lastPosition = positionMs
                lastAdvanceAt = nowMs
            } else if (nowMs - lastAdvanceAt!! >= frozenLimitMs) {
                return trigger()
            }
        } else if (!isBuffering) {
            lastAdvanceAt = null // paused: nothing to watch
        }
        return false
    }

    fun reset() {
        bufferingSince = null
        lastPosition = Long.MIN_VALUE
        lastAdvanceAt = null
    }

    private fun trigger(): Boolean {
        reset()
        return true
    }

    private companion object {
        /** A stream that is still arriving gets at least the usual 20 s, however short the viewer's restart time is. */
        const val ARRIVING_LIMIT_MS = 20_000L
    }
}

/**
 * The picture stopped while the sound plays on (Reddit and report #240, Google TV Streamer: the box's video decoder froze
 * live TV on every channel, the software one played it). The stall watchdog can't see it: the clock still moves.
 */
class FrozenPictureWatch(private val limitMs: Long = 6_000) {
    private var frames = -1L
    private var since = 0L
    private var position = 0L
    private var reported = false

    fun reset() { frames = -1L; reported = false }

    /**
     * True once per freeze episode, when no new frame was shown for [limitMs] while
     * playback moved on by about as much. Reporting every sample made the engine
     * retry/log the fallback every second when it had no route left (AVS2/AVS3
     * hardware-only, no tunneling): the other watches report once too.
     */
     * True when the decoder gave no picture for [limitMs] while playback moved on by about as much. [leftOut]: pictures it gave
     * that came too late or had no screen to go to. It works then, and another one changes nothing (report 499: 332 late).
     */
    fun onSample(nowMs: Long, playing: Boolean, framesShown: Long, positionMs: Long, leftOut: Long = 0): Boolean {
        val given = framesShown + leftOut
        if (!playing || given != frames) {
            frames = given
            since = nowMs
            position = positionMs
            reported = false
            return false
        }
        if (reported) return false
        val frozen = nowMs - since >= limitMs && positionMs - position >= limitMs - 1_000
        if (frozen) reported = true
        return frozen
    }
}

/**
 * The decoder gave its pictures, and nearly all lay before the place playback started at (report 675: 248 of 249): the
 * stream's own times are wrong, and another decoder changes nothing.
 */
fun picturesBeforeStart(taken: Int, shown: Int, leftOut: Int): Boolean = taken >= 50 && shown <= 1 && leftOut * 10 >= taken * 9

enum class StuckDecoder { PICTURE, SOUND }

/**
 * The decoder that holds a stream up which is downloaded but doesn't play, from what each was given and gave out; null when
 * neither does. In reports 526, 542, 545 and 561 both had given out nearly all they took in, so another decoder couldn't help.
 * [deviceSound]: the device's own Dolby, DTS or MP2 decoder plays the sound. The picture waits for the sound's clock, so one
 * stuck there stops both (kaczi99: "Prefer software video decoder" didn't help), and it goes first.
 */
fun stuckDecoder(pictureIn: Int, pictureOut: Int, soundIn: Int, soundOut: Int, deviceSound: Boolean): StuckDecoder? = when {
    soundIn > 0 && soundOut == 0 -> StuckDecoder.SOUND // report 500: the first picture was out and waited for the sound
    pictureOut > 1 -> null
    deviceSound -> StuckDecoder.SOUND
    pictureIn > 0 -> StuckDecoder.PICTURE
    else -> null
}

/**
 * A picture that jerks: the decoder's pictures come too late and are left out while the sound plays on (Reddit, ex58). Viewers
 * saw it and the log didn't. Two spans of [spanMs] in a row, playing without a stop, with a quarter of the pictures left out.
 */
class JerkWatch(private val spanMs: Long = 10_000) {
    private var since = -1L
    private var shown = 0L
    private var late = 0L
    private var bad = 0
    private var reported = false

    fun reset() { since = -1L; bad = 0; reported = false }

    /** The pictures shown and left out so far. True once for each channel that is opened. */
    fun onSample(nowMs: Long, playing: Boolean, shownNow: Long, lateNow: Long): Boolean {
        if (reported) return false
        // Waiting for data, paused, or a new decoder whose counts start again: a new span.
        if (!playing || since < 0 || shownNow < shown || lateNow < late) {
            since = if (playing) nowMs else -1L
            shown = shownNow; late = lateNow; bad = 0
            return false
        }
        if (nowMs - since < spanMs) return false
        val pictures = shownNow - shown + lateNow - late
        bad = if (pictures >= 100 && (lateNow - late) * 4 >= pictures) bad + 1 else 0
        since = nowMs; shown = shownNow; late = lateNow
        reported = bad >= 2
        return reported
    }
}

/**
 * GitHub #170 (Lenovo TB138FC, a 1080i50 TS channel): the tablet's video decoder handed its pictures back in the order they
 * were decoded, not the order they are shown, so the picture stuttered while VLC played it smoothly. Counts pictures that
 * come earlier in the stream than the one before (by under a second: a jump in the stream or a seek is more) within
 * [windowUs] of stream. Ordinary decoders give none.
 */
class OutOfOrderWatch(private val limit: Int = 20, private val windowUs: Long = 5_000_000) {
    private var lastUs = UNSET
    private var windowStartUs = UNSET
    private var back = 0
    private var reported = false
    /** The times given last, to see how many places too late a picture comes. */
    private val given = LongArray(MAX_PLACES) { UNSET }
    private var next = 0
    /** The most places a picture came too late: so many must be kept back to put them in order ([OrderedCodec]). */
    @Volatile var places = 0
        private set

    @Synchronized
    fun reset() {
        lastUs = UNSET
        windowStartUs = UNSET
        back = 0
        reported = false
        given.fill(UNSET)
        places = 0
    }

    /** The picture given out at [presentationTimeUs], shown or not. True once, when [limit] pictures came out of order within the window. */
    @Synchronized
    fun onFrame(presentationTimeUs: Long): Boolean {
        val last = lastUs
        lastUs = presentationTimeUs
        if (reported) return false
        if (windowStartUs == UNSET || presentationTimeUs - windowStartUs !in 0..windowUs) {
            windowStartUs = presentationTimeUs
            back = 0
        }
        if (last != UNSET && presentationTimeUs < last && last - presentationTimeUs < 1_000_000) {
            back++
            places = maxOf(places, given.count { it != UNSET && it > presentationTimeUs && it - presentationTimeUs < 1_000_000 })
        }
        given[next] = presentationTimeUs
        next = (next + 1) % MAX_PLACES
        if (back < limit) return false
        reported = true
        return true
    }

    companion object {
        private const val UNSET = Long.MIN_VALUE
        /** No more than a decoder can spare of its buffers. That many too late is too many to put in order. */
        const val MAX_PLACES = 6
    }
}

/**
 * Interlaced broadcast (1080i50, e.g. Hong Kong DTMB H.264) stuttering while data is buffered:
 * the decoder/deinterlacer path, not the network. True once when, over [windowMs] of playing
 * with at least [minBufferedMs] buffered, dropped frames reach [minDropped] and exceed an
 * eighth of the frames shown. The buffer gate is 1 s, not 3: live data arrives in real time,
 * so a live channel sits around its start/restart buffer (1.5–3 s) and a 3 s gate meant this
 * watch never fired on live TV (Sony, Hong Kong DTMB slideshow). Samples only count while
 * playing, so a starved network (buffering, not playing) still never triggers.
 */
class DroppedFrameWatch(
    private val windowMs: Long = 10_000,
    private val minDropped: Int = 25,
    private val minBufferedMs: Long = 1_000,
) {
    private var startMs = -1L
    private var startDropped = 0
    private var startShown = 0L
    private var reported = false

    fun reset() {
        startMs = -1L
        reported = false
    }

    fun onSample(nowMs: Long, playing: Boolean, dropped: Int, shown: Long, bufferedMs: Long): Boolean {
        if (reported) return false
        if (!playing || bufferedMs < minBufferedMs || dropped < startDropped || shown < startShown) {
            startMs = if (playing && bufferedMs >= minBufferedMs) nowMs else -1L
            startDropped = dropped
            startShown = shown
            return false
        }
        if (startMs < 0) {
            startMs = nowMs
            startDropped = dropped
            startShown = shown
            return false
        }
        if (nowMs - startMs < windowMs) return false
        val droppedDelta = dropped - startDropped
        val shownDelta = shown - startShown
        startMs = nowMs
        startDropped = dropped
        startShown = shown
        if (droppedDelta < minDropped || shownDelta <= 0 || droppedDelta * 8 <= shownDelta) return false
        reported = true
        return true
    }
}

/**
 * The picture is shown far slower than the stream's frame rate while data is buffered
 * (Hong Kong DTMB 1080i50: the decoder deinterlaces at half rate / holds fields, so no
 * frames are counted dropped, yet lips move unnaturally slowly against the sound).
 * True once when, over [windowMs] of playing with at least [minBufferedMs] buffered,
 * rendered frames are under 65% of [expectedFps]. Network starvation (buffering, not
 * playing) never triggers.
 */
class LowFrameRateWatch(
    private val windowMs: Long = 6_000,
    private val minBufferedMs: Long = 1_000,
) {
    private var startMs = -1L
    private var startShown = 0L
    private var reported = false

    fun reset() { startMs = -1L; reported = false }

    fun onSample(nowMs: Long, playing: Boolean, shown: Long, bufferedMs: Long, expectedFps: Float): Boolean {
        if (reported || expectedFps < 40f) return false
        if (!playing || bufferedMs < minBufferedMs || shown < startShown) {
            startMs = if (playing && bufferedMs >= minBufferedMs) nowMs else -1L
            startShown = shown
            return false
        }
        if (startMs < 0) { startMs = nowMs; startShown = shown; return false }
        if (nowMs - startMs < windowMs) return false
        val shownDelta = shown - startShown
        val expected = expectedFps * (nowMs - startMs) / 1_000f
        startMs = nowMs; startShown = shown
        if (shownDelta >= expected * 0.65f) return false
        reported = true
        return true
    }
}

/**
 * Picture playing, sound decoder fed but giving nothing out (Android 7 box, Now Finance DASH:
 * image with no sound and no error -- the chip AAC decoder takes the 32 kHz track and never
 * renders). True once when, while playing, the picture renders new frames and the sound
 * decoder queues new input for [limitMs] without rendering one output buffer. A decoder that
 * renders silence still advances its output count and is not caught here; the multi-audio
 * guard covers that shape on old Android. Buffering/paused samples never trigger.
 */
class SilentAudioWatch(private val limitMs: Long = 6_000) {
    private var sinceMs = -1L
    private var startVideoShown = 0L
    private var startAudioQueued = 0L
    private var lastAudioRendered = -1L
    private var reported = false

    fun reset() { sinceMs = -1L; lastAudioRendered = -1L; reported = false }

    fun onSample(
        nowMs: Long, playing: Boolean, videoShown: Long, audioQueued: Long, audioRendered: Long,
    ): Boolean {
        if (!playing || audioQueued <= 0) { sinceMs = -1L; lastAudioRendered = audioRendered; return false }
        if (audioRendered != lastAudioRendered) {
            // Sound is coming out (or the counters restarted after a rebuild): re-arm.
            lastAudioRendered = audioRendered
            sinceMs = -1L
            reported = false
            return false
        }
        if (reported) return false
        if (sinceMs < 0) {
            sinceMs = nowMs; startVideoShown = videoShown; startAudioQueued = audioQueued
            return false
        }
        if (nowMs - sinceMs < limitMs) return false
        val pictureMoved = videoShown > startVideoShown
        val soundFed = audioQueued > startAudioQueued
        sinceMs = nowMs; startVideoShown = videoShown; startAudioQueued = audioQueued
        if (!pictureMoved || !soundFed) return false
        reported = true
        return true
    }
}

/** 1080-line broadcast at field rate (1080i50/60, reported 50/60 fps): the chip should deinterlace via tunneling from the start. */
internal fun interlacedBroadcast(height: Int, frameRate: Float): Boolean =
    height in 1_000..1_100 && frameRate in 48f..62f

/** One sound track as the multi-audio guard sees it (Now News with four sound tracks played silent). */
internal data class AudioTrackChoice(
    val mimeType: String?,
    val channelCount: Int,
    val language: String?,
    val supported: Boolean,
    val selected: Boolean,
)

/**
 * Which sound track to switch to when the automatic choice is silent on a TV, or null to keep it.
 * Two silent shapes: no sound track selected at all although supported ones exist, and a selected
 * 4-channel (quad) or AC-4 track — many TV/projector sinks take neither (no quad AudioTrack mask,
 * AC-4 passthrough only), so the picture plays with no sound while a stereo track sits unused.
 * The replacement is a supported stereo/mono track, same language first, AAC first. A normal
 * stereo or 5.1/7.1 selection is never touched, and with no stereo alternative nothing changes.
 */
internal fun audioGuardPick(tracks: List<AudioTrackChoice>): Int? {
    val selected = tracks.indexOfFirst { it.selected }
    val sel = tracks.getOrNull(selected)
    val risky = sel == null || !sel.supported || sel.channelCount == 4 || sel.mimeType == MimeTypes.AUDIO_AC4
    if (!risky) return null
    val stereo = tracks.withIndex().filter { (i, t) -> i != selected && t.supported && t.channelCount <= 2 }
    if (stereo.isEmpty()) {
        // Nothing selected and no stereo track: any supported track beats silence.
        return if (sel == null) tracks.indexOfFirst { it.supported }.takeIf { it >= 0 } else null
    }
    return stereo.sortedWith(
        compareBy(
            { if (sel?.language != null && it.value.language != sel.language) 1 else 0 },
            { if (it.value.mimeType == MimeTypes.AUDIO_AAC) 0 else 1 },
            { when (it.value.channelCount) { 2 -> 0; 1 -> 1; else -> 2 } },
        ),
    ).first().index
}

object StreamType {
    /**
     * Picks the media type from the URL path; null lets ExoPlayer detect progressive formats
     * (e.g. MPEG-TS). FLV is named on phone and TV alike, so its extractor is chosen first
     * instead of the stream being guessed at (and, on failure, retried as HLS). The [tv]
     * parameter is kept for callers that still pass it; it no longer gates FLV.
     */
    const val FLV_MIME = "video/x-flv"

    fun mimeFromUrl(url: String, tv: Boolean = false): String? {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            // A resolver link (fenghuangshow.php?id=fhzw) names no container at all, and some
            // state it in the query instead (?type=flv); the redirect target is only known once
            // the stream is opened, so the engine also retries by sniffing (see Media3Engine).
            isFlvUrl(url) -> FLV_MIME
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
    }

    /**
     * True for a DASH link, however it was named: the playlist's stated type, a forced type from a
     * retry, or a ".mpd" path. DASH keeps the player's previous behaviour (no forced/learned
     * tunneling, no decoder avoidance from dropped frames): an MPD is progressive segments with
     * separate sound/video adaptation sets, and tunneling it left some channels unwatchable and
     * others silent, where the same links played before.
     */
    fun isDash(url: String, forcedMime: String? = null, manifestMime: String? = null): Boolean =
        forcedMime == MimeTypes.APPLICATION_MPD || manifestMime == MimeTypes.APPLICATION_MPD ||
            mimeFromUrl(url) == MimeTypes.APPLICATION_MPD

    /** True for a link that says FLV: a ".flv" path (also mid-path) or a type/format query. */
    fun isFlvUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        if (path.endsWith(".flv") || ".flv/" in path) return true
        val query = url.substringAfter('?', "").substringBefore('#').lowercase()
        return query.split('&').any { it.substringBefore('=') in FLV_QUERY_KEYS && it.substringAfter('=', "") == "flv" }
    }

    private val FLV_QUERY_KEYS = setOf("type", "format", "container", "streamtype", "stream_type")

    /**
     * True for a live channel's link whose length the player should not believe (report #234): many servers give a live
     * stream a made-up length. Local files and links ending in a film container keep theirs, as seeking in them needs it.
     */
    fun lengthIsMadeUp(url: String): Boolean {
        if (url.substringBefore(':').lowercase() in LOCAL_SCHEMES) return false
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return name.substringAfterLast('.', "").lowercase() !in FILE_CONTAINERS
    }

    private val LOCAL_SCHEMES = setOf("file", "content", "asset", "android.resource")
    private val FILE_CONTAINERS = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "3gp")

    /** True when the first bytes of a response are an HLS playlist (used when a URL has no extension). */
    fun looksLikeHls(firstBytes: ByteArray): Boolean =
        firstBytes.toString(Charsets.UTF_8).trimStart('﻿', ' ', '\t', '\r', '\n').startsWith("#EXTM3U")

    /** True when the first bytes are an FLV header, whatever the URL or Content-Type claimed. */
    fun looksLikeFlv(firstBytes: ByteArray): Boolean =
        firstBytes.size >= 3 && firstBytes[0] == 'F'.code.toByte() &&
            firstBytes[1] == 'L'.code.toByte() && firstBytes[2] == 'V'.code.toByte()

    /** True when a response says FLV: its Content-Type, or the link it landed on after redirects. */
    fun responseIsFlv(contentType: String?, finalUrl: String?): Boolean =
        contentType.orEmpty().substringBefore(';').trim().lowercase() in FLV_CONTENT_TYPES ||
            (finalUrl != null && isFlvUrl(finalUrl))

    private val FLV_CONTENT_TYPES = setOf(FLV_MIME, "video/flv", "application/x-flv", "flv-application/octet-stream")
}

/**
 * Decides when to reconnect and when to give up, for stream errors and stalls alike. A stream that
 * stays open but never delivers data raises no error, so stalls spend the same retry budget —
 * otherwise the spinner would turn forever instead of showing the error card.
 */
class Reconnector(
    private val watchdog: StallWatchdog,
    private val schedule: (delayMs: Long, issue: PlaybackIssue) -> Unit,
    private val giveUp: (PlaybackIssue, detail: String?) -> Unit,
) {
    /** Reconnects spent on the current channel since it last played. */
    var attempt = 0
        private set
    private var waiting = false

    /** A stand-in link from another playlist: give up at its first failure until it has played once. */
    var quick = false

    /** A (re)connection was opened. */
    fun onStarted() {
        waiting = false
        watchdog.reset()
    }

    fun onPlaying() {
        attempt = 0
        quick = false
    }

    /** New channel or "Try again": full budget. */
    fun reset() {
        attempt = 0
        waiting = false
        quick = false
        watchdog.reset()
    }

    /** True when the stream was found stuck (it reconnects, or gives up when the retries are spent). */
    fun onSample(nowMs: Long, isPlaying: Boolean, isBuffering: Boolean, positionMs: Long, arriving: Boolean = false): Boolean {
        if (waiting || !watchdog.onSample(nowMs, isPlaying, isBuffering, positionMs, arriving)) return false
        onIssue(PlaybackIssue.NO_CONNECTION, STALL_DETAIL)
        return true
    }

    /**
     * [played]: the link played a moment ago. "Not found" then is a hiccup at the provider, not a dead channel: it gets the
     * full schedule (TOX3 report #70, playback "freezing" while the server answered 404 for a few seconds).
     */
    fun onIssue(issue: PlaybackIssue, detail: String?, played: Boolean = false) {
        val retry = if (played && issue == PlaybackIssue.CHANNEL_UNAVAILABLE) RetryPolicy() else issue.retry
        val delay = if (quick) null else retry.nextDelay(attempt)
        if (delay == null) {
            waiting = false
            giveUp(issue, detail)
            return
        }
        attempt++
        waiting = true
        schedule(delay, issue)
    }

    companion object {
        const val STALL_DETAIL = "No data from the stream"
    }
}

/**
 * Some providers serve a channel in only one format. When a channel fails with a format or "not found"
 * kind of error, the same link in the other format (.ts <-> .m3u8) is tried once before the error shows.
 */
object StreamFallback {
    /**
     * Some resolvers hand out an https:// link to a port that only speaks plain HTTP (a live FLV
     * dispatch port, say): the TLS handshake fails before a byte of stream arrives. The same link
     * over http is the stream the provider meant. Null when the link is not https.
     */
    fun plainHttp(url: String): String? =
        if (url.startsWith("https://", ignoreCase = true)) "http://" + url.substring(8) else null

    /**
     * The same User-Agent without its ExoPlayerLib token, or null when it carries none. Some
     * live dispatchers (Fengshows' FLV one) answer an agent naming ExoPlayerLib with a download
     * web page instead of the stream; the same link under a plain agent is the stream itself.
     */
    fun plainAgent(userAgent: String): String? {
        if (!userAgent.contains("ExoPlayerLib", ignoreCase = true)) return null
        val plain = userAgent.replace(Regex("""\s*ExoPlayerLib/\S+""", RegexOption.IGNORE_CASE), "").trim()
        return plain.ifEmpty { "okhttp/4.12.0" }
    }

    /** True when [error]'s cause chain is a TLS failure: https spoken to a plain-HTTP port. */
    fun tlsFailed(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { it is javax.net.ssl.SSLException }

    fun otherFormat(url: String): String? {
        val q = url.indexOf('?').let { if (it < 0) url.length else it }
        val path = url.substring(0, q)
        val rest = url.substring(q)
        return when {
            path.endsWith(".ts", ignoreCase = true) -> path.dropLast(3) + ".m3u8" + rest
            path.endsWith(".m3u8", ignoreCase = true) -> path.dropLast(5) + ".ts" + rest
            else -> null
        }
    }

    /** Busy accounts, denied access and a lost connection are not format problems: another format won't help. */
    fun worthTrying(issue: PlaybackIssue, alreadyTried: Boolean): Boolean = !alreadyTried && issue in setOf(
        PlaybackIssue.CHANNEL_UNAVAILABLE, PlaybackIssue.UNSUPPORTED_FORMAT, PlaybackIssue.UNKNOWN,
    )

    /**
     * An archive's next form (another link for the same programme) can be on another server: a "denied" or an
     * unreachable host from the first says nothing about it (GitHub #31). Only a busy account stays busy.
     */
    fun nextFormWorthTrying(issue: PlaybackIssue): Boolean = issue != PlaybackIssue.ACCOUNT_BUSY
}
