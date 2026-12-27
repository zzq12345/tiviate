package app.tiviate.player

import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException

/** Backoff for reconnecting a failed stream: 0.5, 1, 2, 4 s, then give up (was 1..16 s: stacked under load retries and the stall watchdog it spun for minutes). Account-busy keeps its own long schedule below. */
class RetryPolicy(private val delaysMs: List<Long> = listOf(500, 1_000, 2_000, 4_000)) {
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
        fun classify(httpStatus: Int?, errorCode: Int): PlaybackIssue = when {
            errorCode in PlaybackException.ERROR_CODE_DRM_UNSPECIFIED..PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED -> DRM_REFUSED
            httpStatus == 458 || httpStatus == 407 || httpStatus == 429 || httpStatus == 509 -> ACCOUNT_BUSY
            httpStatus == 401 || httpStatus == 403 -> ACCESS_DENIED
            httpStatus != null && httpStatus >= 400 -> CHANNEL_UNAVAILABLE
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> NO_CONNECTION
            // Decoder init/query failure is not "this format can't be decoded": Now News showed a
            // picture in the preview, then the secure decoder failed to initialise (busy after the
            // previous channel/preview, a transient resource refusal) and the viewer got the
            // "can't play this channel" card with no retry at all. It reconnects on the ordinary
            // schedule instead; the engine's own fallback (fresh player, next decoder, software)
            // runs first, so this only decides what happens when those are spent.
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
/**
 * How long buffering may last before a restart: a first tune that never pictured
 * ([fastStart]: live, not DASH/DRM/archive/VOD) is judged in at most 8 s instead of
 * the full stuck-restart setting (20 s default) -- the load retries have already had
 * their turn by then. A stream that played, and the settled DASH/DRM/archive/VOD
 * routes, keep the viewer's setting exactly.
 */
internal fun stuckLimitMs(settingSec: Int, fastStart: Boolean): Long =
    (if (fastStart) minOf(settingSec, 8) else settingSec) * 1_000L

/**
 * One tune's format/link fallback budget: at most [maxPaths] serial fallback paths
 * (HLS->FLV, plain agent, next link form, ...) and only within [budgetMs] of the
 * tune. Each path re-runs the load retries, so an unbounded chain on a dead channel
 * spun for minutes; past the budget the error goes to the reconnect schedule / card.
 * Decoder, audio and DRM recovery are not format guessing and never spend this.
 */
/** The shape of a live link, for the learned-route table: what kind of line pictured. */
enum class LinkForm { HTTP, MULTICAST, RTSP, OTHER }

internal fun linkForm(url: String): LinkForm = when (url.substringBefore("://", "").lowercase()) {
    "http", "https" -> LinkForm.HTTP
    "rtp", "udp" -> LinkForm.MULTICAST
    "rtsp" -> LinkForm.RTSP
    else -> LinkForm.OTHER
}

/** Which engine pictured a channel: Media3 (public library) or the system player (private route). */
enum class RouteEngine { MEDIA3, NATIVE }

/**
 * One learned route: channel -> link form -> engine -> pictured. Only a pictured
 * combination is ever stored (rendering-start / first rendered frame, never
 * "prepared" or sound-only), so the next tune can go straight to the verified
 * combination and an unlearned channel is the only one short-probed. Stored as
 * "form|engine|1|channelKey" (key last: it may itself contain separators).
 */
internal data class LearnedRoute(val form: LinkForm, val engine: RouteEngine, val pictured: Boolean = true)

internal fun encodeLearnedRoutes(routes: Map<String, LearnedRoute>): Set<String> =
    routes.entries.map { (key, r) ->
        "${r.form.name.lowercase()}|${r.engine.name.lowercase()}|${if (r.pictured) 1 else 0}|$key"
    }.toSet()

private fun decodeRoutes(stored: Set<String>, pictured: Boolean): Map<String, LearnedRoute> =
    stored.mapNotNull { entry ->
        val parts = entry.split("|", limit = 4)
        if (parts.size < 4 || parts[2] != (if (pictured) "1" else "0") || parts[3].isEmpty()) return@mapNotNull null
        val form = LinkForm.values().firstOrNull { it.name.equals(parts[0], ignoreCase = true) } ?: return@mapNotNull null
        val engine = RouteEngine.values().firstOrNull { it.name.equals(parts[1], ignoreCase = true) } ?: return@mapNotNull null
        parts[3] to LearnedRoute(form, engine, pictured = pictured)
    }.toMap()

/** Pictured combinations only (the success half of the bidirectional table). */
internal fun decodeLearnedRoutes(stored: Set<String>): Map<String, LearnedRoute> = decodeRoutes(stored, pictured = true)

/** Dead combinations (the failure half): demoted next tune, never deleted evidence. */
internal fun decodeFailedRoutes(stored: Set<String>): Map<String, LearnedRoute> = decodeRoutes(stored, pictured = false)

/**
 * Bidirectional verdicts for one channel: success learns the pictured
 * combination, failure learns the dead line/engine to demote. The latest
 * verdict on the same form+engine wins (a pictured combo that later dies
 * loses its success; a dead combo that later pictures loses its failure);
 * a verdict on another combo leaves the other half standing.
 */
internal data class RouteVerdicts(
    val success: Map<String, LearnedRoute> = emptyMap(),
    val failed: Map<String, LearnedRoute> = emptyMap(),
) {
    fun withVerdict(channelKey: String, route: LearnedRoute): RouteVerdicts {
        val sameCombo = { r: LearnedRoute? -> r != null && r.form == route.form && r.engine == route.engine }
        return if (route.pictured) copy(
            success = success + (channelKey to route),
            failed = if (sameCombo(failed[channelKey])) failed - channelKey else failed,
        ) else copy(
            success = if (sameCombo(success[channelKey])) success - channelKey else success,
            failed = failed + (channelKey to route),
        )
    }
}

/** Ordering score for a link form next tune: pictured form first, dead form last. */
internal fun routeScore(form: LinkForm, success: LearnedRoute?, failed: LearnedRoute?): Int = when {
    success?.pictured == true && success.form == form -> 0
    failed != null && !failed.pictured && failed.form == form -> 2
    else -> 1
}

/**
 * A failure worth learning as a dead line/engine. Account-busy, denied
 * access and DRM refusal say nothing about the line or engine (another
 * session / package / licence), so they never demote a combination.
 */
internal fun failureWorthLearning(issue: PlaybackIssue): Boolean = issue !in setOf(
    PlaybackIssue.ACCOUNT_BUSY, PlaybackIssue.ACCESS_DENIED, PlaybackIssue.DRM_REFUSED,
)

/**
 * Total silent rounds one tune may spend (native silent re-tunes, both-
 * libraries loops, surface-not-ready reposts) before the candidates are
 * declared spent: switch lines if one waits, else the error card. Generous
 * enough for the TCL display-plane race, finite so no tune spins silently
 * forever. Reset on a new tune, "Try again", and a pictured frame.
 */
class SilentBudget(private val maxRounds: Int = 10) {
    private var spent = 0
    fun reset() { spent = 0 }
    fun trySpend(): Boolean {
        if (spent >= maxRounds) return false
        spent++
        return true
    }
}

/**
 * First-frame judgement for a live tune that has never pictured. The staged
 * watchdog stays: at most 8 s (see [stuckLimitMs]), and a played stream /
 * DASH / DRM / archive / VOD keeps the viewer's setting exactly -- that is
 * the rebuffer watchdog, separate from startup. Only an unlearned channel
 * with a next line actually waiting (an alternative link, a backup address,
 * another playlist's copy) is short-probed at 5 s: past that the serial
 * switch to the next line beats more spinner on this one. A channel already
 * learned pictured on this form+engine keeps the full staged 8 s -- it is
 * the verified combination, not a probe. No parallel probing ever: the
 * current connection is stopped before the next line opens, so a
 * single-connection account is never kicked by our own second stream.
 */
internal fun firstFrameLimitMs(
    settingSec: Int, fastStart: Boolean, hasNextLine: Boolean, learnedPictured: Boolean,
): Long = when {
    !fastStart -> stuckLimitMs(settingSec, fastStart = false)
    hasNextLine && !learnedPictured -> minOf(settingSec, 5) * 1_000L
    else -> stuckLimitMs(settingSec, fastStart = true)
}

/**
 * May a stalled first tune switch lines instead of reconnecting the same one?
 * Only live, never pictured yet, with a next line waiting. DASH/DRM keep
 * their settled route, archive keeps its own next-form rule, VOD its place;
 * a stream that already pictured rebuffers on the same line (the separate
 * rebuffer watchdog), it does not hop lines mid-programme.
 */
internal fun switchLineOnStall(
    played: Boolean, isDash: Boolean, hasDrm: Boolean, isArchive: Boolean, isVod: Boolean, hasNextLine: Boolean,
): Boolean = !played && !isDash && !hasDrm && !isArchive && !isVod && hasNextLine

class TuneFallbackBudget(private val maxPaths: Int = 3, private val budgetMs: Long = 12_000) {
    private var startedAtMs = 0L
    private var spent = 0
    fun reset(nowMs: Long) { startedAtMs = nowMs; spent = 0 }
    fun trySpend(nowMs: Long): Boolean {
        if (spent >= maxPaths || nowMs - startedAtMs > budgetMs) return false
        spent++
        return true
    }
}

class StallWatchdog(var bufferingLimitMs: Long = 20_000, private val frozenLimitMs: Long = 10_000) {
    private var bufferingSince: Long? = null
    private var lastPosition: Long = Long.MIN_VALUE
    private var lastAdvanceAt: Long? = null

    /** Returns true when the stream should be re-prepared. */
    fun onSample(nowMs: Long, isPlaying: Boolean, isBuffering: Boolean, positionMs: Long): Boolean {
        if (isBuffering) {
            val since = bufferingSince ?: nowMs.also { bufferingSince = it }
            if (nowMs - since >= bufferingLimitMs) return trigger()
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
    fun onSample(nowMs: Long, playing: Boolean, framesShown: Long, positionMs: Long): Boolean {
        if (!playing || framesShown != frames) {
            frames = framesShown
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

    @Synchronized
    fun reset() {
        lastUs = UNSET
        windowStartUs = UNSET
        back = 0
        reported = false
    }

    /** The picture shown at [presentationTimeUs]. True once, when [limit] pictures came out of order within the window. */
    @Synchronized
    fun onFrame(presentationTimeUs: Long): Boolean {
        val last = lastUs
        lastUs = presentationTimeUs
        if (reported) return false
        if (windowStartUs == UNSET || presentationTimeUs - windowStartUs !in 0..windowUs) {
            windowStartUs = presentationTimeUs
            back = 0
        }
        if (last != UNSET && presentationTimeUs < last && last - presentationTimeUs < 1_000_000) back++
        if (back < limit) return false
        reported = true
        return true
    }

    private companion object { const val UNSET = Long.MIN_VALUE }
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
        resolveMime(url, forcedMime, manifestMime) == MimeTypes.APPLICATION_MPD

    /**
     * The container a link is actually read as. A retry's forced type wins, then the link's own
     * stated container (.m3u8/.mpd/.flv in the path, FLV in the query), and only then the type
     * the playlist stated (`manifest_type`). The playlist's word used to win over the link
     * itself: a YouTube live .m3u8 listed with `manifest_type=mpd` (a common KODIPROP left
     * over from another source) was handed to the DASH parser, which died on the playlist
     * text as Manifest Malformed (XmlPullParserException, unterminated entity ref) and never
     * reached HLS; an .flv link stated as hls/mpd likewise never reached the FLV extractor.
     * An extensionless resolver link still takes the playlist's stated type, and a .mpd link
     * is DASH whatever the playlist says, so the settled MPD path is unchanged.
     */
    fun resolveMime(url: String, forcedMime: String? = null, manifestMime: String? = null, tv: Boolean = false): String? =
        forcedMime ?: mimeFromUrl(url, tv) ?: manifestMime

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

    /** True for a link naming a film container (.mp4/.mkv/.webm/...), however it is served. */
    fun isFileContainer(url: String): Boolean {
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return name.substringAfterLast('.', "").lowercase() in FILE_CONTAINERS
    }

    /** True for a link read from this device or the network folder (smb://), not a provider stream. */
    fun isLocalLink(url: String): Boolean =
        url.substringBefore(':').lowercase() in LOCAL_SCHEMES || url.startsWith("smb://", ignoreCase = true)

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
    fun onSample(nowMs: Long, isPlaying: Boolean, isBuffering: Boolean, positionMs: Long): Boolean {
        if (waiting || !watchdog.onSample(nowMs, isPlaying, isBuffering, positionMs)) return false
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
        // A signed manifest (a resolved YouTube live .m3u8 on googlevideo, carrying its
        // expire/signature in the path) has no .ts twin: swapping the extension only
        // manufactures a 404 that then masks the real refusal (an expired link's 403)
        // on the error card and in the log. The same holds for any signature= link,
        // whose signature covers the path being swapped.
        val lower = url.lowercase()
        if ("googlevideo.com" in lower || "/expire/" in lower || "/signature/" in lower ||
            "signature=" in lower
        ) return null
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
