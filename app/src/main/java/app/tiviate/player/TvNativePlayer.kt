package app.tiviate.player

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.media3.ui.PlayerView
import app.tiviate.data.DecoderMode

/**
 * The system player's route to the chip, for AVS2/AVS3 pictures Media3's
 * MediaCodec path cannot show.
 *
 * Some TV firmware (TCL/MStar is the reported case) decodes AVS2 in its own
 * native player -- the path DIYP's "native" choice takes -- while exposing
 * no AVS2 component to third-party apps through MediaCodecList, or exposing
 * one that opens and shows nothing. Android's public [MediaPlayer] is the
 * same system framework that native player sits on (Stagefright/NuPlayer
 * inside mediaserver, vendor extractor + VPU + display plane), so handing
 * the stream to it can reach a decoder Media3 cannot name. It is a fallback
 * only: Media3 hardware first, tunneling and other decoders next, this last,
 * because MediaPlayer gives up track choice, subtitles, stats and the
 * reconnect machinery. AVS+ keeps its FFmpeg software fallback and never
 * comes here; DASH/DRM never come here: their recovery order is settled
 * and MediaPlayer has no Widevine session handling of ours.
 */

/** Whether [url] is a shape the system player can be handed at all. Multicast only via a configured udpxy rewrite. */
internal fun nativeAvsUrlOk(url: String, hasUdpProxy: Boolean = false): Boolean {
    val scheme = url.substringBefore("://", "").lowercase()
    if ((scheme == "udp" || scheme == "rtp") && !hasUdpProxy) return false
    if (scheme !in setOf("http", "https", "rtp", "udp", "rtsp", "file", "content")) return false
    val path = url.substringBefore('?').lowercase()
    // DASH/MPD and FLV the system player does not read for us.
    return !path.endsWith(".mpd") && !path.endsWith(".flv")
}

/**
 * Whether the native fallback may take this picture: television build,
 * AVS2/AVS3 (no software decoder exists for them), a decoder mode that did
 * not forbid the chip or demand another player, no DRM/DASH/archive/external
 * subtitle, and a link shape [nativeAvsUrlOk] accepts. Pure, for tests.
 *
 * No MStar exception for DRM/DASH: the system player cannot play
 * MPD/Widevine either, so widening eligibility would only turn a clear
 * unsupported-format verdict into an opaque error. MStar AVS2 is
 * intercepted after demux identifies it (or on a learned channel), never
 * forced native before the codec is known.
 */
/**
 * The original multicast behind an rtp2http/udpxy-style unicast link
 * (`http://host:5140/rtp/239.77.1.16:5146`), or null. DIYP's native path
 * pictures the raw `rtp://` group on TCL/MStar while the http unicast form
 * can come up audio-only: MStar AVS2 hands the group to the system player
 * first and keeps the unicast as fallback; other native pictures try the
 * unicast first and retry the group on a no-picture verdict. Pure, for tests.
 */
internal fun originalMulticastFromRtp2Http(url: String): String? {
    val scheme = url.substringBefore("://", "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val path = url.substringAfter("://", "").substringBefore('?').substringBefore('#')
    val segments = path.split('/').filter { it.isNotEmpty() }
    // host[:port], then "rtp"/"udp", then "<multicast-ip>:<port>"
    if (segments.size < 3) return null
    val proto = segments[1].lowercase()
    if (proto != "rtp" && proto != "udp") return null
    val target = segments[2]
    val ip = target.substringBeforeLast(':', "")
    val port = target.substringAfterLast(':', "").toIntOrNull() ?: return null
    if (port !in 1..65535) return null
    val octets = ip.split('.').map { it.toIntOrNull() ?: return null }
    if (octets.size != 4 || octets.any { it !in 0..255 } || octets[0] !in 224..239) return null
    return "$proto://$ip:$port"
}

/** Native attempt order for an rtp2http link: group first only when [multicastFirst] (MStar AVS2). Pure, for tests. */
internal fun nativeRtp2HttpAttempts(
    unicastUrl: String,
    originalMulticast: String?,
    multicastFirst: Boolean,
): List<String> = when {
    originalMulticast == null -> listOf(unicastUrl)
    multicastFirst -> listOf(originalMulticast, unicastUrl)
    else -> listOf(unicastUrl, originalMulticast)
}

/**
 * Attempt order with the route that actually pictured this channel last time
 * first (learned per run): a switch back to a channel should not re-roll the
 * multicast-vs-unicast dice that already came up black once. Pure, for tests.
 */
internal fun nativeAttemptsPicturedFirst(attempts: List<String>, picturedUrl: String?): List<String> =
    if (picturedUrl != null && picturedUrl in attempts) listOf(picturedUrl) + attempts.filter { it != picturedUrl }
    else attempts

/** Whether a native retry link is the raw multicast form (needs the multicast eligibility grant). Pure. */
internal fun nativeIsRawMulticast(url: String): Boolean =
    url.substringBefore("://", "").lowercase() in setOf("rtp", "udp")

/**
 * Attempt order for a raw multicast line handed to the system player:
 * the group itself first on the direct route (the firmware joins it; a
 * proxy in front is a trial that can come up audio-only), the proxied
 * http form kept as the one fallback. Off the direct route the settled
 * proxied-first order stands. Pure, for tests.
 */
internal fun nativeMulticastAttempts(rawUrl: String, proxiedUrl: String?, directFirst: Boolean): List<String> = when {
    proxiedUrl == null || proxiedUrl == rawUrl -> listOf(rawUrl)
    directFirst -> listOf(rawUrl, proxiedUrl)
    else -> listOf(proxiedUrl, rawUrl)
}

/**
 * Whether a native failure keeps the one MediaPlayer instance for the
 * next attempt (alternate link form, silent re-tune, next native zap):
 * recreating it is the slow, racy part of a switch on vendor firmware.
 * Two verdicts still release it: SERVER_DIED (the instance's server is
 * gone) and the no-picture verdict, whose settled fix is a genuinely
 * fresh player against the display-plane race. Pure, for tests.
 */
internal fun nativeFailureRetainsInstance(failure: NativeFailure, noPicture: Boolean): Boolean =
    failure != NativeFailure.SERVER_DIED && !noPicture

internal fun nativeAvsEligible(
    kind: TvAvs.Kind?,
    tvBuild: Boolean,
    mode: DecoderMode?,
    hasDrm: Boolean,
    isDash: Boolean,
    isArchive: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
): Boolean =
    tvBuild &&
        (kind == TvAvs.Kind.AVS2 || kind == TvAvs.Kind.AVS3) &&
        mode != DecoderMode.SOFTWARE && mode != DecoderMode.EXTERNAL &&
        !hasDrm && !isDash && !isArchive && !hasExternalSubtitle &&
        nativeAvsUrlOk(url, hasUdpProxy)

/** Live-channel shape of [nativeAvsEligible]: same gates, no codec known yet. Pure, for tests. */
internal fun nativeLiveEligible(
    mode: DecoderMode?,
    hasDrm: Boolean,
    isDash: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
): Boolean =
    mode != DecoderMode.SOFTWARE && mode != DecoderMode.EXTERNAL &&
        !hasDrm && !isDash && !hasExternalSubtitle &&
        nativeAvsUrlOk(url, hasUdpProxy)

internal enum class NativeFailure { NETWORK, FORMAT, SERVER_DIED }

/** No-picture verdict after prepared+started: 4 s, not 10 -- TCL black-with-sound
 *  was sitting 7-8 s before anything reacted. A picture that will come on this
 *  firmware comes within a couple of seconds of sound; waiting longer only
 *  delays the fresh-player retry that actually fixes the display-plane race. */
internal const val NATIVE_RENDER_TIMEOUT_MS = 2_000L

/** Fresh-player same-link retries after a no-picture verdict before giving up
 *  (learned channels then keep retrying silently instead of an error card). */
internal const val NATIVE_NO_PICTURE_RETRIES = 3

/** A channel already proved to picture through the system player (learned /
 *  persisted / MStar-identified) never gets an error card for a black tune:
 *  it retries silently. SERVER_DIED is excluded -- mediaserver crashed. Pure. */
internal fun nativeLearnedSilentRetry(learned: Boolean, failure: NativeFailure): Boolean =
    learned && failure != NativeFailure.SERVER_DIED

/** Extra silent re-tune rounds for a channel not learned yet: the first tune
 *  on this firmware can flash the error card and then picture seconds later
 *  (video report), so the card waits behind buffering while these run.
 *  Learned channels retry up to their cap (below); SERVER_DIED never retries. */
internal const val NATIVE_UNLEARNED_SILENT_ROUNDS = 2

/**
 * Learned channels keep a generous silent cap (the TCL display-plane race
 * can need several fresh players), but finite: past it the tune switches
 * lines or shows the error card instead of spinning silently forever.
 * The engine's total SilentBudget caps every silent path together.
 */
internal const val NATIVE_LEARNED_SILENT_ROUNDS = 10

internal fun nativeSilentRetryAllowed(learned: Boolean, failure: NativeFailure, roundsSpent: Int): Boolean =
    failure != NativeFailure.SERVER_DIED &&
        roundsSpent < if (learned) NATIVE_LEARNED_SILENT_ROUNDS else NATIVE_UNLEARNED_SILENT_ROUNDS

/**
 * MediaPlayer error codes: IO/timeout are source/network, malformed/
 * unsupported are format. SERVER_DIED is its own verdict: mediaserver has
 * already crashed once for this channel, so neither route may be retried
 * into it on a re-tune (the engine records the channel unavailable).
 */
internal fun nativeFailureKind(what: Int, extra: Int): NativeFailure = when {
    what == MediaPlayer.MEDIA_ERROR_SERVER_DIED -> NativeFailure.SERVER_DIED
    extra == MediaPlayer.MEDIA_ERROR_IO || extra == MediaPlayer.MEDIA_ERROR_TIMED_OUT -> NativeFailure.NETWORK
    else -> NativeFailure.FORMAT
}

/** Whether a Media3 error chain says the media server died under the decoder. */
internal fun isServerDiedCause(error: Throwable?): Boolean =
    generateSequence(error) { it.cause }.any {
        val text = "${it.javaClass.name} ${it.message.orEmpty()}".lowercase()
        "server died" in text || "server_died" in text || "mediaserver" in text && "died" in text
    }

/** Playlist headers win; never send two User-Agent keys differing only by case. */
internal fun nativeHeaders(headers: Map<String, String>, userAgent: String): Map<String, String> =
    if (headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) headers
    else headers + ("User-Agent" to userAgent)

/**
 * One [MediaPlayer] playing into the bound [PlayerView]'s surface. All calls
 * on the main thread. A session counter makes callbacks from a stopped or
 * replaced player inert, so a slow error from the last channel cannot kill
 * the next one.
 */
internal class NativeAvsPlayer(
    private val context: Context,
    private val onPrepared: (width: Int, height: Int, durationMs: Long) -> Unit,
    private val onBuffering: (Boolean) -> Unit,
    private val onRenderingStart: () -> Unit,
    private val onError: (NativeFailure, String) -> Unit,
    private val onCompletion: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var session = 0
    private var holder: SurfaceHolder? = null
    private var boundSurfaceView: SurfaceView? = null
    private var textureSurface: Surface? = null
    private var prepared = false
    private var rendering = false
    /** A tune is live on [player]; a parked player (zap hand-over) is retained but not active. */
    private var live = false
    private var preparedWidth = 0
    private var preparedHeight = 0

    val active: Boolean get() = live && player != null
    val isPlaying: Boolean get() = runCatching { player?.isPlaying == true }.getOrDefault(false)
    val positionMs: Long get() = runCatching { player?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
    val durationMs: Long get() = runCatching { player?.duration?.toLong() ?: -1L }.getOrDefault(-1L)

    private val holderCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(h: SurfaceHolder) {
            if (h === holder) player?.let {
                runCatching { it.setSurface(h.surface) }
                app.tiviate.data.EventLog.note("Player", "system native player surface created ${h.surfaceFrame.width()}x${h.surfaceFrame.height()}")
            }
        }
        override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
            // Guide <-> fullscreen swaps resize the surface under the system
            // player; MStar firmware can drop the picture (audio only) until
            // the surface is handed over again at its new size.
            if (h === holder) {
                // Layout often lands after attach (panel preview -> fullscreen):
                // the buffer can still carry the preview size here, leaving the
                // picture shrunk. Restore the layout size once it really differs;
                // the follow-up surfaceChanged then matches and stops.
                val view = boundSurfaceView
                if (view != null && view.width > 0 && view.height > 0 &&
                    (width != view.width || height != view.height)
                ) {
                    runCatching { h.setSizeFromLayout() }
                    app.tiviate.data.EventLog.note(
                        "Player",
                        "system native player surface size restored ${width}x$height -> ${view.width}x${view.height} (layout)",
                    )
                }
                player?.let {
                    runCatching { it.setSurface(h.surface) }
                    app.tiviate.data.EventLog.note("Player", "system native player surface changed ${width}x$height; surface re-attached")
                }
            }
        }
        override fun surfaceDestroyed(h: SurfaceHolder) {
            if (h === holder) player?.let { runCatching { it.setSurface(null) } }
        }
    }

    /** Hand the bound surface to [mp] again (prepared / size-known rebind). */
    private fun reattachSurface(mp: MediaPlayer) {
        holder?.takeIf { it.surface?.isValid == true }?.let { runCatching { mp.setSurface(it.surface) } }
            ?: textureSurface?.let { runCatching { mp.setSurface(it) } }
    }

    /** Point the player at [view]'s surface (guide ⇄ fullscreen hand-over), or detach with null. */
    fun attach(view: PlayerView?) {
        val surfaceView = view?.videoSurfaceView
        // Same surface as last tune (ordinary channel switch): do not tear the
        // holder callback down and rebuild it, and do not reset the buffer
        // size -- each rebuild races the firmware display plane and is one
        // way a switch lands black with sound. Just keep the binding.
        if (surfaceView is SurfaceView && surfaceView.holder === holder && textureSurface == null) {
            boundSurfaceView = surfaceView
            // Same holder, new place (panel preview -> fullscreen on a switch):
            // the buffer can still carry the preview size, leaving the old
            // picture shrunk in a corner. Restore the layout size when it
            // really differs, then hand the surface over again.
            val frame = holder?.surfaceFrame
            if (surfaceView.width > 0 && surfaceView.height > 0 &&
                (frame?.width() != surfaceView.width || frame?.height() != surfaceView.height)
            ) {
                runCatching { holder?.setSizeFromLayout() }
                app.tiviate.data.EventLog.note(
                    "Player",
                    "system native player surface size restored ${frame?.width()}x${frame?.height()} -> ${surfaceView.width}x${surfaceView.height}",
                )
            }
            player?.let { reattachSurface(it) }
            return
        }
        player?.let { runCatching { it.setSurface(null) } }
        holder?.removeCallback(holderCallback)
        holder = null
        boundSurfaceView = null
        textureSurface?.release()
        textureSurface = null
        when (surfaceView) {
            is SurfaceView -> {
                boundSurfaceView = surfaceView
                holder = surfaceView.holder.also { it.addCallback(holderCallback) }
                // Media3 pins the buffer to the stream size (3840x2160 for
                // this AVS2); the firmware private path wants the layout
                // size -- a leftover 4K fixed buffer can stay black with
                // sound. Undo it before handing the surface over, but only
                // when it really differs: setSizeFromLayout rebuilds the
                // surface, and rebuilding on every tune is itself a race.
                val frame = holder?.surfaceFrame
                if (surfaceView.width > 0 && surfaceView.height > 0 &&
                    (frame?.width() != surfaceView.width || frame?.height() != surfaceView.height)
                ) runCatching { holder?.setSizeFromLayout() }
                app.tiviate.data.EventLog.note(
                    "Player",
                    "system native player attach surface ${surfaceView.width}x${surfaceView.height} " +
                        "frame ${holder?.surfaceFrame?.width()}x${holder?.surfaceFrame?.height()} valid=${holder?.surface?.isValid}",
                )
                if (holder?.surface?.isValid == true) {
                    player?.let { runCatching { it.setSurface(holder?.surface) } }
                }
            }
            is TextureView -> {
                // No listener of our own: PlayerView/Media3 own the TextureView's.
                // If its texture dies the player errors and the fallback ends,
                // which is the honest outcome for the system-view choice.
                val texture = surfaceView.surfaceTexture
                if (texture != null) {
                    textureSurface = Surface(texture)
                    player?.let { runCatching { it.setSurface(textureSurface) } }
                }
            }
            else -> player?.let { runCatching { it.setSurface(null) } }
        }
    }

    /**
     * Start [url] (headers and user agent passed where the system player
     * accepts them), seeking to [startAtMs] once prepared. False when the
     * player could not even be created or fed the link.
     */
    fun start(url: String, headers: Map<String, String>, userAgent: String, startAtMs: Long, playWhenReady: Boolean, fastFail: Boolean = false): Boolean {
        // Reuse the one MediaPlayer across zaps (reset, never release+recreate):
        // recreating it -- and handing the surface back to Media3 and grabbing
        // it again -- is the slow, racy part of a channel switch on vendor
        // firmware; a native player that keeps its player and display plane
        // (DIYP's shape) tunes in a fraction of the time. Only the
        // no-picture and SERVER_DIED verdicts release it (a genuinely
        // fresh player for those retries), and a reset that throws
        // falls back to a new instance.
        val mine = ++session
        main.removeCallbacksAndMessages(null)
        prepared = false
        rendering = false
        preparedWidth = 0
        preparedHeight = 0
        val existing = player
        val mp = existing?.takeIf { runCatching { it.reset() }.isSuccess }
            ?: runCatching { MediaPlayer() }.getOrNull() ?: return false
        if (mp !== existing) existing?.let { runCatching { it.release() } }
        player = mp
        live = true
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            runCatching { mp.setScreenOnWhilePlaying(true) }
            // Re-attach whatever surface is bound now, before preparing.
            holder?.takeIf { it.surface?.isValid == true }?.let { mp.setSurface(it.surface) }
                ?: textureSurface?.let { mp.setSurface(it) }
            mp.setOnPreparedListener {
                if (mine != session) return@setOnPreparedListener
                prepared = true
                main.removeCallbacksAndMessages(mine)
                val width = runCatching { it.videoWidth }.getOrDefault(0)
                val height = runCatching { it.videoHeight }.getOrDefault(0)
                // 0x0 at prepare is not yet a verdict: vendor players can
                // report the video size after start (onVideoSizeChanged).
                // The rendering-start timeout below is the audio-only judge.
                if (startAtMs > 0) runCatching { it.seekTo(startAtMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
                if (playWhenReady) {
                    runCatching { it.start() }
                    // Rebind the surface after start: on a channel switch the
                    // surface was handed over before prepare, while the last
                    // channel's display plane was still being released, and
                    // MStar firmware can keep the new picture off it (sound
                    // only) until it is handed over again.
                    reattachSurface(it)
                    // Prepared is not a picture: TCL firmware can prepare, play
                    // sound and stay black. Only rendering-start proves video.
                    val renderTimeoutMs = if (fastFail) FAST_RENDER_TIMEOUT_MS else NATIVE_RENDER_TIMEOUT_MS
                    main.postAtTime(
                        { if (mine == session && !rendering) fail(mine, NativeFailure.FORMAT, "system player prepared but showed no picture in ${renderTimeoutMs / 1000} s", noPicture = true) },
                        mine, android.os.SystemClock.uptimeMillis() + renderTimeoutMs,
                    )
                }
                preparedWidth = width
                preparedHeight = height
                onPrepared(width, height, durationMs)
            }
            mp.setOnVideoSizeChangedListener { _, width, height ->
                if (mine == session && prepared && width > 0 && height > 0 &&
                    (width != preparedWidth || height != preparedHeight)
                ) {
                    preparedWidth = width
                    preparedHeight = height
                    // First real size known: rebind once more, same reason as
                    // the prepared rebind above.
                    player?.let { reattachSurface(it) }
                    onPrepared(width, height, durationMs)
                }
            }
            mp.setOnInfoListener { _, what, _ ->
                if (mine == session) {
                    when (what) {
                        MediaPlayer.MEDIA_INFO_BUFFERING_START -> onBuffering(true)
                        MediaPlayer.MEDIA_INFO_BUFFERING_END -> onBuffering(false)
                        MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> {
                            rendering = true
                            main.removeCallbacksAndMessages(mine)
                            onRenderingStart()
                        }
                    }
                }
                true
            }
            mp.setOnErrorListener { _, what, extra ->
                if (mine == session) fail(mine, nativeFailureKind(what, extra), "system player error $what/$extra")
                true
            }
            mp.setOnCompletionListener {
                if (mine == session) {
                    // Retain the instance: a live stream that ended is
                    // re-tuned on the same player; a film's engine stop
                    // releases it through stopNative.
                    park()
                    onCompletion()
                }
            }
            val scheme = url.substringBefore("://", "").lowercase()
            if (scheme in setOf("http", "https", "file", "content")) {
                val all = nativeHeaders(headers, userAgent)
                mp.setDataSource(context, Uri.parse(url), all)
            } else {
                // rtp/udp/rtsp multicast: the vendor extractor's own territory;
                // headers do not apply to a multicast join.
                mp.setDataSource(url)
            }
            mp.prepareAsync()
            // A native player that neither prepares nor errors must not spin
            // forever holding the account's one connection.
            val prepareTimeoutMs = if (fastFail) FAST_PREPARE_TIMEOUT_MS else PREPARE_TIMEOUT_MS
            main.postAtTime({ if (mine == session && !prepared) fail(mine, NativeFailure.NETWORK, "system player did not prepare in ${prepareTimeoutMs / 1000} s") }, mine, android.os.SystemClock.uptimeMillis() + prepareTimeoutMs)
            true
        } catch (e: Exception) {
            app.tiviate.data.EventLog.problem(
                "Player",
                "system native player could not take the link: ${e.javaClass.simpleName}: ${e.message}",
            )
            // A refused link says nothing about the instance: retain it
            // for the alternate form / next native zap.
            park()
            false
        }
    }

    private fun fail(mine: Int, kind: NativeFailure, why: String, noPicture: Boolean = false) {
        if (mine != session) return
        // Instance reuse across failures (nativeFailureRetainsInstance):
        // alternate-form and silent re-tunes reset the same player
        // instead of recreating it; only SERVER_DIED and the no-picture
        // verdict release it for a genuinely fresh one.
        if (nativeFailureRetainsInstance(kind, noPicture)) park() else stop()
        onError(kind, why)
    }

    fun pause() {
        if (prepared) runCatching { player?.pause() }
    }

    fun resume() {
        if (!prepared) return
        runCatching { player?.start() }
        if (!rendering) {
            val mine = session
            main.postAtTime(
                { if (mine == session && !rendering) fail(mine, NativeFailure.FORMAT, "system player showed no picture in ${NATIVE_RENDER_TIMEOUT_MS / 1000} s", noPicture = true) },
                mine, android.os.SystemClock.uptimeMillis() + NATIVE_RENDER_TIMEOUT_MS,
            )
        }
    }

    fun seekTo(positionMs: Long) {
        if (prepared) runCatching { player?.seekTo(positionMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()) }
    }

    fun setSpeed(speed: Float) {
        if (Build.VERSION.SDK_INT >= 23 && prepared) {
            runCatching { player?.playbackParams = player!!.playbackParams.setSpeed(speed) }
        }
    }

    /**
     * Park for a zap: cancel the old tune at once (session bump makes its
     * callbacks inert, reset drops its connection) but keep the MediaPlayer
     * instance and the bound surface/holder for the next tune's [start] to
     * reuse. [detachSurface] hands the display plane back first, for a
     * Media3 channel in between; the holder binding stays, so the next
     * native tune re-attaches the same surface. Leaving playback
     * altogether still goes through [stop].
     */
    fun park(detachSurface: Boolean = false) {
        val mp = player ?: return
        session++
        main.removeCallbacksAndMessages(null)
        live = false
        prepared = false
        rendering = false
        runCatching { mp.setOnPreparedListener(null) }
        runCatching { mp.setOnErrorListener(null) }
        runCatching { mp.setOnCompletionListener(null) }
        runCatching { mp.setOnInfoListener(null) }
        runCatching { mp.setOnVideoSizeChangedListener(null) }
        // Native-to-native zap: no setSurface(null), the display plane
        // stays ours. A Media3 interlude detaches it first.
        if (detachSurface) runCatching { mp.setSurface(null) }
        runCatching { mp.reset() }
    }

    fun stop() {
        live = false
        session++
        main.removeCallbacksAndMessages(null)
        player?.let { mp ->
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnInfoListener(null) }
            runCatching { mp.setOnVideoSizeChangedListener(null) }
            // Give the display plane back before release: releasing while
            // still bound lets the vendor stack free it asynchronously,
            // under the next channel's player on the same surface.
            runCatching { mp.setSurface(null) }
            runCatching { mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        player = null
        prepared = false
        rendering = false
    }

    private companion object {
        // 6 s, not 8 (and never 20): a live link the firmware player will
        // take prepares in a second or two -- DIYP's native choice is
        // picture in about that; waiting longer only delays the silent
        // retry / Media3 fallback that actually pictures. The render
        // verdict above is likewise 2 s: sound with no picture by then
        // is the display-plane race, and the fresh player fixes it.
        const val PREPARE_TIMEOUT_MS = 6_000L
        // Short verdicts (Media3 waiting behind the system player): a
        // channel the firmware player will take prepares in a second or
        // two and pictures right after sound, so 3 s prepare / 1.5 s
        // render reaches the public library (or the alternate link form)
        // without the settled patience -- and two serial forms still
        // judge inside ~6 s. MStar AVS2 keeps the settled timeouts.
        const val FAST_PREPARE_TIMEOUT_MS = 3_000L
        const val FAST_RENDER_TIMEOUT_MS = 1_500L
    }
}
