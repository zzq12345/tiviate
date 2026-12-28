package app.tiviate.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistTracker
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.PlayerView
import app.tiviate.BuildConfig
import app.tiviate.data.AppSettings
import app.tiviate.data.DecoderMode
import app.tiviate.data.StereoUpmixMode
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient

/**
 * Media3 ExoPlayer tuned for live IPTV on TV boxes: hardware decoding with fallback, fast start,
 * live speed pinned at 1.0×, automatic reconnect with backoff and a stall watchdog.
 * Must be used from the main thread.
 */
@OptIn(UnstableApi::class)
class Media3Engine(
    private val context: Context,
    private val http: OkHttpClient,
    private var settings: AppSettings,
    /**
     * False when [settings] is still the defaults (the stored ones haven't been read yet): the first
     * [reconfigure] then restores the learned decoder/tunneling sets instead of treating a decoder-mode
     * difference from the defaults as the viewer changing it (which clears them, GitHub #170).
     */
    settingsAreLoaded: Boolean = true,
    private val watchdog: StallWatchdog = StallWatchdog(),
) : PlaybackEngine {

    private data class Request(
        val url: String,
        val headers: Map<String, String>,
        val userAgent: String,
        val channelKey: String,
        val forcedMime: String? = null,
        /** The other format (.ts <-> .m3u8) was already tried for this channel. */
        val triedOtherFormat: Boolean = false,
        /** The link was already retried as FLV after HLS parsing failed on it (TV build). */
        val triedFlv: Boolean = false,
        /** The link was already retried under a User-Agent without ExoPlayerLib (TV build). */
        val triedPlainAgent: Boolean = false,
        /** A DASH link that failed through the manifest-repair path was already retried the plain previous way. */
        val triedPlainDash: Boolean = false,
        /** Fresh-player retries spent on a decoder that failed to initialise (Now News: picture, then init failed). */
        val decoderInitRetries: Int = 0,
        /** DRM retry stage spent (see drmRetryStage): 1 fresh player, 2 single session, 3 single session at Widevine L3. */
        val drmRetries: Int = 0,
        /** The channel's own link from the playlist (url may be the other format, after a fallback). */
        val originalUrl: String = url,
        /** The stream has played at least once: later errors reconnect to the same link, no format guessing. */
        val played: Boolean = false,
        /** Decided when it first plays: a film (fixed length), not live. A live list that later ends stays live. */
        val film: Boolean = false,
        /** An archive link was checked once its window was known (did the server ignore the archive query?). */
        val archiveChecked: Boolean = false,
        /** Resume point of a film, used for the first connection only. */
        val startAtMs: Long = 0,
        val drm: DrmSpec? = null,
        /** The stream type the playlist states (e.g. DASH for a link without ".mpd"). */
        val manifestMime: String? = null,
        /** Links still to try while nothing has played yet. */
        val alternatives: List<String> = emptyList(),
        val subtitle: ExternalSubtitle? = null,
    )

    /** Channels that only played in the other format: later tunes go straight to it (this run of the app). */
    private val workingUrl = HashMap<String, String>()

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state

    @Volatile private var request: Request? = null

    /** Sound against picture, µs (+ = sound later); read by the audio sink on the playback thread. */
    @Volatile private var audioOffsetUs: Long = settings.audioOffsetMs * 1_000L
    /** Subtitles against picture, µs (+ = subtitles later); read by the subtitle stream wrapper on the playback thread. */
    @Volatile private var subtitleOffsetUs: Long = settings.subtitleOffsetMs * 1_000L
    @Volatile private var rearSpeakerPercent = settings.rearSpeakerPercent
    private var surroundChecked = false
    private var subtitlesChecked = false
    /** The multi-audio guard's last switch (channel + track list + pick), so it never loops on one list. */
    private var audioGuardSignature: String? = null
    /** Sound shapes (mime|language|channels) whose decoder already failed on this channel. */
    private val failedAudioSignatures = HashSet<String>()
    /** The channel's tracks as last written to the log: each change once (a report shows what played). */
    private var tracksNoted: String? = null
    /** The all-unsupported sound tracks as last written to the log (see [noteUnsupportedAudio]). */
    private var audioUnsupportedNoted: String? = null
    /** kaczi99's FHD RAW channels started, then stopped, and the reports couldn't say why: the decoders and sound path a channel
     *  used, and its first wait for data after it started, are written once per channel. */
    private val decodersNoted = mutableSetOf<String>()
    /**
     * Video decoders that gave their pictures out of order or failed (GitHub #170): the next one is used.
     * Learned on this device and kept across restarts ([AppSettings.avoidedDecoders]); before the player:
     * buildPlayer() reads it.
     */
    private val avoidedDecoders: MutableSet<String> =
        java.util.Collections.synchronizedSet(settings.avoidedDecoders.toMutableSet())
    /** The stored settings have reached the engine (see the constructor): a decoder-mode change is the viewer's. */
    private var settingsSeen = settingsAreLoaded

    /** The learned sets changed: the owner saves them ([AppSettings.avoidedDecoders] / [AppSettings.tunnelingChannels]). */
    var onLearnedPlayback: ((avoidedDecoders: Set<String>, tunnelingChannels: Set<String>) -> Unit)? = null

    /** The learned sets as they stand, for saving and for tests. */
    internal fun learnedPlayback(): Pair<Set<String>, Set<String>> =
        synchronized(avoidedDecoders) { avoidedDecoders.toSet() } to synchronized(tunnelingChannels) { tunnelingChannels.toSet() }

    private fun persistLearned() {
        val (avoided, tunneling) = learnedPlayback()
        // Bounded, so years of channels can't grow the settings file without end; a dropped channel re-learns.
        onLearnedPlayback?.invoke(avoided.take(MAX_AVOIDED_DECODERS).toSet(), tunneling.take(MAX_TUNNELING_CHANNELS).toSet())
    }

    /** Channels demux identified AVS2/AVS3 (or the system player pictured): kept on this box
     *  (AppSettings.avs), across restarts, so re-zaps skip Media3 demux entirely. */
    var onLearnedNativeAvs2: ((Set<String>) -> Unit)? = null

    private fun persistNativeAvs2() {
        // Only while a native-first route is on (force AVS2 or global native;
        // both default on on TV private, off on box/phone) are its learned
        // channels kept.
        if (settings.avs.forceNativeAvs2 || settings.avs.globalNativeDecoding) {
            onLearnedNativeAvs2?.invoke(encodeLearnedNative(nativeChannels).take(MAX_NATIVE_AVS2_CHANNELS).toSet())
        }
    }

    /**
     * Learn this channel native by key AND by stream fingerprint
     * (TvAvs2NativeRoute): the fingerprint survives a playlist being
     * deleted and re-added and matches the same source in another
     * playlist or in its rtp2http/multicast twin form. Only an MStar
     * AVS2 component enters the MStar table -- identification alone
     * used to put every AVS2 channel there, which then bypassed the
     * box build's public-library-first route and the no-bounce memory.
     */
    private fun learnNative(channelKey: String, url: String, kind: TvAvs.Kind) {
        nativeChannels[channelKey] = kind
        nativeStreamFingerprint(url)?.let { nativeChannels[it] = kind }
        if (kind == TvAvs.Kind.AVS2 &&
            TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind))
        ) mStarNativeChannels[channelKey] = TvAvs.Kind.AVS2
    }

    /** Forget the native learning for this request, fingerprint included. */
    private fun unlearnNative(r: Request) {
        nativeChannels.remove(r.channelKey)
        mStarNativeChannels.remove(r.channelKey)
        (listOf(r.url) + r.alternatives).forEach { url ->
            nativeStreamFingerprint(url)?.let { nativeChannels.remove(it) }
        }
    }

    /**
     * The kind that may go straight native on this tune, before any
     * demux: learned (by key or fingerprint), else the AVS2/AVS3
     * whitelist in the link itself -- each only through its settled
     * gates, and never for a channel the system player already failed
     * this run (Media3 took it; a re-tune must not bounce back, and
     * "Try again" is what clears that memory).
     */
    private fun directNativeKind(channelKey: String, url: String, alternatives: List<String>): TvAvs.Kind? {
        if (channelKey in media3AfterNativeKeys) return null
        // Learned is not a wider route than identified (learnedNativeDirect):
        // the box keeps the public library first even for a channel its
        // system-player fallback pictured, switch-off returns to Media3,
        // the phone never goes native; MStar AVS2 safety still leads.
        val route = avs2Route(BuildConfig.AVS2_ROUTE)
        fun direct(kind: TvAvs.Kind) = learnedNativeDirect(
            kind, route, settings.avs.forceNativeAvs2,
            TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)),
        )
        learnedNativeKind(nativeChannels, channelKey, listOf(url) + alternatives)
            ?.takeIf { direct(it) }?.let { return it }
        mStarNativeChannels[channelKey]?.takeIf { direct(it) }?.let { return it }
        return avsWhitelistKind(url)?.takeIf { avsNativeFirst(it) }
    }

    /**
     * Why this live channel goes straight to the system player with the
     * codec unknown, or null for the codec-first Media3 start: global
     * native decoding (DIYP mode) is on -- every eligible live zap, any
     * codec, no identification first, independent of the force-AVS2
     * switch -- or the channel already proved to picture native (this
     * run, or the persisted engine+line verdict on the same link form),
     * or a raw multicast group on the TV private route, which the
     * firmware joins itself with no demux or proxy trial in front. With
     * global native off, ordinary unknown m3u8/MPD return null and start
     * in Media3 exactly as settled; the phone (route NONE) always does.
     * A channel the system player already failed this tune and Media3
     * took over is not bounced back within the tune; only a fresh zap
     * ([zap], from play) leads with the private route again under global
     * native, as in main.
     */
    private fun directGenericNativeReason(r: Request, zap: Boolean = false): String? {
        val route = avs2Route(BuildConfig.AVS2_ROUTE)
        val isLive = archiveSpan == null && !r.channelKey.startsWith(VOD_KEY)
        if (globalNativeLiveFirst(
                settings, route, BuildConfig.FORM_FACTOR == "tv",
                settings.tvDecoderMode, isLive, hasDrm = r.drm != null, isDash = isDashRequest(r),
                hasExternalSubtitle = r.subtitle != null, url = r.url, hasUdpProxy = true,
                liveRewind = settings.liveRewind,
            ) && (zap || r.channelKey !in media3AfterNativeKeys)
        ) return "global native decoding (DIYP mode); system player before Media3, no codec identification"
        if (r.channelKey in media3AfterNativeKeys) return null
        val picturedForm = routeVerdicts.success[r.channelKey]
            ?.takeIf { it.pictured && it.engine == RouteEngine.NATIVE }?.form
        if (provenNativeDirect(
                route, settings.avs.forceNativeAvs2, BuildConfig.FORM_FACTOR == "tv",
                settings.tvDecoderMode, isLive, hasDrm = r.drm != null, isDash = isDashRequest(r),
                hasExternalSubtitle = r.subtitle != null, url = r.url,
                picturedForm = picturedForm, picturedThisRun = r.channelKey in nativeLiveChannels,
            )
        ) return "channel already pictured through the system player; straight native, no demux"
        if (directMulticastNative(
                route, settings.avs.forceNativeAvs2, BuildConfig.FORM_FACTOR == "tv",
                settings.tvDecoderMode, isLive, hasDrm = r.drm != null, isDash = isDashRequest(r),
                hasExternalSubtitle = r.subtitle != null, url = r.url,
            )
        ) return "live multicast; system player joins the group directly, no identification"
        return null
    }
    /**
     * Learned routes (channel -> link form -> engine -> pictured, Recovery.kt), kept across
     * restarts ([AppSettings.learnedRoutes]): a pictured combination is not short-probed and
     * its link form leads the alternatives next tune. A native verdict on the same link
     * form directs the next tune straight native (provenNativeDirect, TV private route
     * only); an unproved channel still starts codec-first in Media3.
     */
    private var routeVerdicts = RouteVerdicts(
        success = decodeLearnedRoutes(settings.learnedRoutes),
        failed = decodeFailedRoutes(settings.learnedRoutes),
    )
    var onLearnedRoutes: ((Set<String>) -> Unit)? = null

    private fun recordRouteVerdict(channelKey: String, url: String, engine: RouteEngine, pictured: Boolean) {
        if (channelKey.startsWith(VOD_KEY) || archiveSpan != null) return
        val route = LearnedRoute(linkForm(url), engine, pictured = pictured)
        val next = routeVerdicts.withVerdict(channelKey, route)
        if (next == routeVerdicts) return
        routeVerdicts = next
        onLearnedRoutes?.invoke(
            (encodeLearnedRoutes(next.success) + encodeLearnedRoutes(next.failed))
                .take(MAX_LEARNED_ROUTES).toSet()
        )
    }

    private fun recordLearnedRoute(channelKey: String, url: String, engine: RouteEngine) =
        recordRouteVerdict(channelKey, url, engine, pictured = true)

    /** A dead line/engine: demoted next tune (failure half of the table). */
    private fun recordFailedRoute(channelKey: String, url: String, engine: RouteEngine) =
        recordRouteVerdict(channelKey, url, engine, pictured = false)

    /** This request is the verified pictured combination (same form, Media3): no short probe. */
    private fun learnedPicturedHere(r: Request): Boolean =
        routeVerdicts.success[r.channelKey]?.let { it.pictured && it.engine == RouteEngine.MEDIA3 && it.form == linkForm(r.url) } == true

    @Volatile private var videoDecoderName: String? = null
    @Volatile private var videoDecoderKind: String? = null
    @Volatile private var audioDecoderName: String? = null
    /** Tune to first playing picture of the current request, for the Stats overlay; null until it plays. */
    @Volatile private var tuneMs: Long? = null
    /** Per-tune startup breakdown (StartupMetrics.kt), logged at first picture. */
    private val startupMetrics = StartupMetrics()
    /**
     * Bumped on every tune and stop: async work started for an older tune
     * (the rewind-buffer start) must not land on the channel that replaced
     * it. The old guard compared URLs, which a zap away and back to the
     * same link (A->B->A, or a same-URL retry) defeated.
     */
    private var tuneGeneration = 0L
    private var bufferJob: kotlinx.coroutines.Job? = null
    /** This tune's serial format/link fallback budget (Recovery.kt). */
    private val fallbackBudget = TuneFallbackBudget()
    /** This tune's total silent-round budget: finite, then switch lines or the card. */
    private val silentBudget = SilentBudget()
    /** Per-channel silent-round cap + cooldown across zaps (NativeRouteGate):
     *  SilentBudget resets per tune, this does not, so A->B->A cannot
     *  hand a black channel fresh silent rounds on every return. */
    private val nativeRouteGate = NativeRouteGate()
    /** Host:port the current stream actually landed on after redirects (the real CDN), for neighbour warm-up. */
    @Volatile private var finalEndpoint: Pair<String, Int>? = null
    internal fun finalStreamEndpoint(): Pair<String, Int>? = finalEndpoint
    /** Spend one format/link fallback path; settled routes (played/DASH/DRM/archive/VOD) are never budgeted. */
    private fun fallbackAllows(r: Request): Boolean =
        r.played || r.drm != null || isDashRequest(r) || archiveSpan != null ||
            r.channelKey.startsWith(VOD_KEY) || fallbackBudget.trySpend(SystemClock.elapsedRealtime())
    private var stillHereAtMs = 0L
    /** A Pluto TV session of this playback's own (see [withOwnPlutoSession]). */
    @Volatile private var plutoSid = java.util.UUID.randomUUID().toString()
    private val outOfOrder = OutOfOrderWatch()
    private val droppedWatch = DroppedFrameWatch()
    private val lowRateWatch = LowFrameRateWatch()
    private val silentAudioWatch = SilentAudioWatch()
    private var interlacedTriedKey: String? = null
    /** Channels whose 4K AVS picture was already routed to tunneling once (see
     * the tick rule). A set, not one key: A->B->A must not force tunneling
     * (and rebuild the player) again on the return to A. Channel keys are
     * also persisted through [tunnelingChannels] by forceTunneling, so a
     * learned channel starts tunnelled after a restart; this set covers
     * local files (keyed by URL) within the run. */
    private val avs4kTriedKeys: MutableSet<String> =
        java.util.Collections.synchronizedSet(mutableSetOf())
    /**
     * Channels whose interlaced picture stuttered until the chip took over via tunneling (deinterlace/order in
     * hardware), by engine channel key. Learned and kept across restarts, like [avoidedDecoders] (#170).
     */
    private val tunnelingChannels: MutableSet<String> =
        java.util.Collections.synchronizedSet(settings.tunnelingChannels.toMutableSet())
    private var tunnelingForced = false
    /** [tunnelingForced] came from the learned set at tune start, not from a
     * stutter/frozen rescue this tune: a picture now proved progressive
     * unlearns it (the old 1080-line rule learned progressive 1080p50/60
     * channels), while a rescue this tune reaffirms it via forceTunneling. */
    private var tunnelingLearnedAtStart = false
    /** Last scan verdict logged, so the tick notes it once per channel/shape. */
    private var scanNotedKey: String? = null
    /** Latest scan verdict, for forceTunneling's bookkeeping below. */
    private var lastScan = ScanType.UNKNOWN
    /** This tune's idet-style scan tally (see ScanVote): static evidence is
     *  re-read each tick, rescue signals accumulate; tunneling opens only
     *  at the threshold, Undetermined opens nothing. */
    private val scanVote = ScanVote()
    /** The scan verdict this tune already acted on (tunnelled, or unlearned
     *  tunneling): reversing it needs the vote's higher reversal bar, so
     *  alternating evidence cannot oscillate the path. Inherited learned
     *  tunneling is not an incumbent: a proved-progressive picture still
     *  unlearns an old-rule entry on first evidence. */
    private var scanActed = ScanType.UNKNOWN
    /** Progressive channels whose learned tunneling was unlearned this run,
     * and those a later rescue proved need it after all: without this, a
     * progressive channel that genuinely freezes untunnelled would unlearn,
     * freeze, relearn and unlearn again on every zap. Session-only: the
     * next run re-tests once, which is how an old-rule entry finally clears. */
    private val progressiveUnlearnedKeys = mutableSetOf<String>()
    private val progressiveTunnelingKeptKeys = mutableSetOf<String>()
    private var stallNoted = false
    private var droppedFrames = 0
    private var playingSinceMs = 0L
    /** Rewind live TV (Settings → Playback): the buffer on the device, and which link it holds (or couldn't). */
    private var liveBuffer: LiveBuffer? = null
    private var bufferedLink: String? = null
    private var bufferedLocal: String? = null
    private var unbufferable: String? = null
    /** The rewind buffer is taking a channel in (it holds a connection to the provider). */
    internal val rewindBufferAlive: Boolean get() = liveBuffer?.alive == true
    /** An HLS link that listed no sound: started again reading the stream itself instead of trusting its playlist. */
    private var hlsReadStream: String? = null
    /**
     * Channels proved to need that read-the-stream start (the restart found the sound
     * the playlist hid), kept across restarts ([AppSettings.hlsReadStreamChannels]):
     * they start reading the stream itself at once instead of paying a whole first
     * start plus restart on every zap -- the old single-URL memory was lost whenever
     * another such channel intervened, and always on an app restart. By channel key,
     * not link: a tokenised link is new every tune (report 409's lesson).
     */
    private val hlsReadStreamChannels: MutableSet<String> = settings.hlsReadStreamChannels.toMutableSet()
    /** Channels read-the-stream still found no sound on: genuinely silent, not restarted again this run. */
    private val hlsSilentChannels = mutableSetOf<String>()
    var onLearnedHlsReadStream: ((Set<String>) -> Unit)? = null

    private fun learnHlsReadStream(channelKey: String) {
        if (hlsReadStreamChannels.add(channelKey)) {
            onLearnedHlsReadStream?.invoke(hlsReadStreamChannels.take(MAX_HLS_READ_STREAM_CHANNELS).toSet())
        }
    }
    /** Reports 278, 279, 330: the source playing reads an HLS list as one TS stream ([HlsAsTsDataSource]); and the channels that failed so. */
    private var allAudioPath = false
    // Report 409: kept by channel, not link: a link with a new token each tune was tried (and waited for) every time.
    private val allAudioFailed = HashSet<String>()
    private val bufferScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    /** Reddit (Mi Box S): MPEG-TS streams don't state their frame rate, so "Match refresh rate" measures it. */
    private val frameRateMeter = FrameRateMeter()
    private val tunnelledRate = FrameCountRate()

    /** "Select surround audio track by default": once per channel, switch to a 5.1/7.1 track if there is one. */
    private fun preferSurround(tracks: Tracks) {
        val groups = tracks.groups
        if (groups.none { it.type == C.TRACK_TYPE_AUDIO }) return
        surroundChecked = true
        val current = tracks.selectedFormat(C.TRACK_TYPE_AUDIO)
        if ((current?.channelCount ?: 0) >= 6) return
        for (group in groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                if (group.isTrackSupported(i) && f.channelCount >= 6 && (current?.language == null || f.language == current.language)) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                    return
                }
            }
        }
    }

    /**
     * A channel with several sound tracks whose automatic choice is silent on this TV (Now News:
     * four sound tracks, picture with no sound): no track selected although supported ones exist,
     * or a 4-channel/AC-4 track the sink can't take. Switch once per track list to a supported
     * stereo track (see [audioGuardPick]). The viewer's own pick and the surround preference win.
     */
    private fun guardAudioSelection(tracks: Tracks) {
        if (BuildConfig.FORM_FACTOR != "tv" || soundOff || settings.preferSurround) return
        val key = request?.channelKey ?: return
        if (audioPicks.containsKey(key)) return
        val entries = ArrayList<Pair<Tracks.Group, Int>>()
        val choices = ArrayList<AudioTrackChoice>()
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                entries += group to i
                choices += AudioTrackChoice(f.sampleMimeType, f.channelCount, f.language, group.isTrackSupported(i), group.isTrackSelected(i))
            }
        }
        if (choices.isEmpty()) return
        // Android 7 boxes (N1): Now's DASH sound is four 32 kHz AAC tracks with no channel
        // count stated, and the chip AAC decoder renders silence/no output for them -- picture
        // with no sound and no error to recover from (Now Finance). FFmpeg software sound
        // decodes them; once on, it stays for the run, as after a sound decoder failure.
        val selected = choices.firstOrNull { it.selected }
        if (android.os.Build.VERSION.SDK_INT <= 25 && choices.size > 1 && selected != null &&
            selected.channelCount <= 0 && !softwareAudio && !settings.preferSoftwareAudio
        ) {
            softwareAudio = true
            app.tiviate.data.EventLog.note(
                "Player",
                "Sound guard: Android ${android.os.Build.VERSION.SDK_INT}, ${choices.size} sound tracks with no channel count (${selected.mimeType}): software sound decoder from now on",
            )
            rebuildAndResume()
            return
        }
        val pick = audioGuardPick(choices) ?: return
        val signature = key + "|" + choices.joinToString(",") { "${it.mimeType}/${it.channelCount}/${it.language}/${it.selected}" } + ">" + pick
        if (signature == audioGuardSignature) return
        audioGuardSignature = signature
        val (group, index) = entries[pick]
        val from = choices.firstOrNull { it.selected }
        app.tiviate.data.EventLog.note(
            "Player",
            "Sound guard: ${from?.let { "${it.mimeType} ${it.channelCount}ch" } ?: "no sound track selected"} -> " +
                "${choices[pick].mimeType} ${choices[pick].channelCount}ch (of ${choices.size} sound tracks)",
        )
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
    }

    /** English channels: once per channel, show an English (or unlabelled) subtitle track if the stream has one. */
    private fun englishChannelSubtitles(tracks: Tracks) {
        val audio = tracks.selectedFormat(C.TRACK_TYPE_AUDIO) ?: return
        // Closed captions are injected into every TS stream (see EXTRACTORS) and only shown when chosen:
        // while they are the only text tracks, the stream's own subtitles may still be on their way, so decide again.
        val texts = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) && !isClosedCaptions(g.getTrackFormat(it)) }.map { g to it } }
        if (texts.isEmpty() && tracks.groups.any { it.type == C.TRACK_TYPE_TEXT }) return
        subtitlesChecked = true
        if (!autoSubtitles(audio.language, settings.englishSubtitles, settings.subtitlesForAll)) return
        val pick = pickSubtitle(texts.map { (g, i) -> g.getTrackFormat(i).language }) ?: return
        val (group, index) = texts[pick]
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
    }

    /** Called when a stream ends; returning true means the caller takes over (no reconnect). */
    var onEnded: (() -> Boolean)? = null

    /** The stream failed for good; true = the caller takes over and calls [showIssue] if nothing else plays. */
    var onGiveUp: ((PlaybackIssue, String?) -> Boolean)? = null

    /**
     * A next line for this channel is known to be waiting (backup address / another
     * playlist's copy, prefetched from the database only -- no stream is opened to ask).
     * Lets an unlearned first tune short-probe at 5 s instead of the staged 8 s.
     */
    var nextLineAvailable: (() -> Boolean)? = null

    /**
     * First-frame stall with a next line waiting: switch to it now (serially -- the
     * engine stops this connection first, so a single-connection account never sees two
     * of our streams at once) instead of reconnecting the same dead line. True = the
     * caller took over; false = no candidate after all, same-line retries continue and
     * the error card still waits for every candidate to be spent.
     */
    var onSwitchLine: (() -> Boolean)? = null

    /** The caller is finding another link: the spinner stays although the player is idle. */
    private var handingOver = false

    /** The link the next (re)connection will use. */
    val currentUrl: String? get() = request?.url

    /** How many times a stream connection was (re)opened; lets tests prove the guide never re-tunes. */
    var startCount: Int = 0
        private set
    private var pausedAtMs: Long? = null
    private var boundView: PlayerView? = null

    /** System MediaPlayer fallback for AVS2/AVS3 the MediaCodec path cannot show (TvNativePlayer.kt). */
    private var nativePlayer: NativeAvsPlayer? = null
    /**
     * Live-HLS fast-start thresholds (ms) for the source now starting; 0 keeps the
     * buffer preset as-is. Set in startCurrent before prepare, read by the
     * LoadControl wrapper on the playback thread.
     */
    @Volatile private var hlsFastStartMs = 0
    @Volatile private var hlsFastRestartMs = 0
    /**
     * Connection pool for playback only, kept across zaps: the shared pool's five
     * idle slots are evicted by EPG/logo/playlist traffic between zaps, so the
     * next tune paid a fresh TCP (and TLS) handshake before the first playlist
     * byte. This pool holds only stream connections (playlist + segments of the
     * channels zapped between, a non-DRM MPD's manifest/init/segments, a film's
     * Range reopens), so a zap back reuses them. DRM keeps the shared pool
     * exactly. (Name kept from the live-HLS-first version.)
     */
    private val liveHlsPool = okhttp3.ConnectionPool(8, 5, java.util.concurrent.TimeUnit.MINUTES)
    private val multicastProxy = MulticastProxy(context)
    /** Scrambled-stream stripper for the system-player retry (TsScrambleFilter.kt). */
    private val scrambleProxy = TsScrambleProxy(context, http)
    /** Channels whose TS carries a scrambled stream (e.g. AV3A) the system player choked on:
     *  their native attempts go through the scramble filter from the start. */
    private val scrambleFilteredKeys = mutableSetOf<String>()
    private var nativeKind: TvAvs.Kind? = null
    private var nativeWidth = 0
    private var nativeHeight = 0
    private var nativeRenderingNoted = false
    /** Channels already handed to the system player this run: once each, no loop back into it. */
    private val nativeTriedKeys = mutableSetOf<String>()
    /** Channels the system player actually showed a picture for: straight there next tune.
     * Restored from [AppSettings.avs] when the switch is on, so a restart does not re-learn them. */
    private val nativeChannels = HashMap<String, TvAvs.Kind>(
        if (settings.avs.forceNativeAvs2 || settings.avs.globalNativeDecoding)
            decodeLearnedNative(settings.avs.nativeAvs2Channels)
        else emptyMap()
    )
    /** Channels the system player proved it cannot show this run: fail fast on re-tune. */
    private val nativeUnavailable = HashMap<String, TvAvs.Kind>()
    /** AVS2 channels the system player (private route) failed on this run and Media3 (public
     *  library) took over: re-tunes go straight to Media3 instead of sitting black through the
     *  private verdict again. "Try again" clears a channel, so the private route leads again. */
    private val media3AfterNativeKeys = mutableSetOf<String>()
    /** Channels demux already identified as MStar AVS2: straight to TvNativePlayer on (re)start, no Media3 first. */
    private val mStarNativeChannels = HashMap<String, TvAvs.Kind>()
    /** Original rtp/udp link behind the current native attempt, for the raw-multicast retry. */
    private var nativeOriginalUrl: String? = null
    private var nativeRewrittenFromMulticast = false
    private var nativeOriginalMulticastTried = false
    /** rtp2http http unicast kept behind an MStar AVS2 original-multicast first attempt. */
    private var nativeHttpFallbackUrl: String? = null
    private var nativeHttpFallbackTried = false
    /** Raw group went direct first and no proxy has joined it yet: the local proxy is the deferred fallback. */
    private var nativeMulticastProxyFallbackPending = false
    /** Channel whose direct-native attempt this tune already ran: startCurrent must not re-run it. */
    private var directNativeGuardKey: String? = null
    /** Link form that actually pictured each channel this run: tried first on a switch back. */
    private val nativePictureUrls = HashMap<String, String>()
    /** Link form the current native attempt is playing (for learning + the no-picture retry). */
    private var nativeLastUrl: String? = null
    /** Same-route fresh-player retries spent on this tune after a black-with-sound verdict. */
    private var nativeNoPictureRetries = 0
    /** Silent re-tune rounds spent on a not-yet-learned channel (error card delayed behind them). */
    private var nativeSilentRounds = 0
    private var pendingNativeKind: TvAvs.Kind? = null
    /** A silent re-tune is owed to the generic live native route (kind not identified). */
    private var pendingNativeGeneric = false
    /** Live channels the system player pictured this run (codec unknown): native first again on re-zap. */
    private val nativeLiveChannels = mutableSetOf<String>()
    /** Silent re-tune for a learned native channel that came up black: no error card. */
    private val nativeSilentRetry = Runnable { silentNativeRetry() }

    private fun silentNativeRetry() {
        val r = request ?: return
        val learned = learnedNativeKind(nativeChannels, r.channelKey, listOf(r.url) + r.alternatives)
            ?: mStarNativeChannels[r.channelKey] ?: pendingNativeKind
        if (learned == null && !pendingNativeGeneric && r.channelKey !in nativeLiveChannels) return
        nativeNoPictureRetries = 0
        nativeOriginalMulticastTried = false
        nativeHttpFallbackTried = false
        // Buffering, never an error card, while the silent retry is owed.
        _state.update { it.copy(isBuffering = true, issue = null, issueDetail = null, error = null, retrying = 0) }
        if (!startNative(learned, "silent retry after black tune; no error card", force = true)) {
            // Surface not ready yet: reposting counts against the same total
            // silent budget, so this loop cannot spin forever either.
            if (silentBudget.trySpend()) main.postDelayed(nativeSilentRetry, 1_500L)
            else exhaustSilent("system player could not start")
        }
    }

    /**
     * Silent rounds spent: release everything first (native player, Media3
     * connection, rewind buffer, surface back to Media3), then switch to a
     * waiting next line; only with no candidate left does the error card
     * show. Never another silent round.
     */
    private fun exhaustSilent(why: String) {
        val r = request ?: return
        main.removeCallbacks(nativeSilentRetry)
        main.removeCallbacks(retryRunnable)
        recordFailedRoute(r.channelKey, nativeLastUrl ?: r.url, RouteEngine.NATIVE)
        parkNative()
        multicastProxy.stop() // silent rounds spent: leave the group before switching lines / the card
        handingOver = true
        player.stop()
        dropBuffer()
        app.tiviate.data.EventLog.problem(
            "Player", "Silent retry budget spent ($why); switching lines or showing the error card",
        )
        if (onSwitchLine?.invoke() == true) {
            _state.update { it.copy(isBuffering = true, retrying = 0, notice = null, issue = null, error = null) }
            return
        }
        if (onGiveUp?.invoke(PlaybackIssue.NO_CONNECTION, why) != true) {
            handingOver = false
            showIssue(PlaybackIssue.NO_CONNECTION, why)
        } else {
            _state.update { it.copy(isBuffering = true, retrying = 0, notice = null) }
        }
    }

    /** Owe this channel a silent native re-tune instead of an error card (zap must not flash one). */
    private fun scheduleSilentNativeRetry(kind: TvAvs.Kind?, why: String, delayMs: Long = 600L) {
        val r = request ?: return
        if (!silentBudget.trySpend()) {
            exhaustSilent(why)
            return
        }
        // Cross-zap cap: this channel already spent its silent rounds and
        // is cooling down -- switch lines / error card, no more silent
        // re-tunes into the firmware player until the cooldown serves or
        // the viewer explicitly retries.
        if (!nativeRouteGate.tryRound(r.channelKey, SystemClock.elapsedRealtime())) {
            exhaustSilent(
                "native route cooldown (${nativeRouteGate.remainingCooldownMs(r.channelKey, SystemClock.elapsedRealtime()) / 1_000} s left): $why",
            )
            return
        }
        pendingNativeKind = kind
        pendingNativeGeneric = kind == null
        nativeTriedKeys.remove(r.channelKey)
        _state.update { it.copy(isBuffering = true, isPlaying = false, issue = null, issueDetail = null, error = null, retrying = 0, notice = null) }
        app.tiviate.data.EventLog.note(
            "Player",
            "${kind?.label ?: "Live"}: $why; silent retry, no error card",
        )
        main.removeCallbacks(nativeSilentRetry)
        main.postDelayed(nativeSilentRetry, delayMs)
    }
    private val nativeActive: Boolean get() = nativePlayer?.active == true
    /** Second-level AVS2 named-decoder fallback (Avs2CodecFallback.kt), off by default. */
    private var codecFallbackPlayer: Avs2CodecPlayer? = null
    private val codecFallbackTriedKeys = mutableSetOf<String>()
    private val codecFallbackActive: Boolean get() = codecFallbackPlayer?.active == true
    internal val nativeSurfaceActive: Boolean get() = nativeActive || codecFallbackActive

    private val retryRunnable = Runnable { startCurrent(keepPlace = true) }
    private val reconnector: Reconnector = Reconnector(
        watchdog,
        schedule = { delay, issue ->
            _state.update { it.copy(isBuffering = true, retrying = reconnector.attempt, notice = if (issue.longRetry) BUSY_NOTICE else null) }
            main.postDelayed(retryRunnable, delay)
        },
        giveUp = { issue, detail -> gaveUp(issue, detail) },
    )

    /**
     * Hand a stalled first tune to the caller's next line. This connection is stopped
     * (and the rewind buffer dropped) before the caller opens the next one: serial
     * switching only, never a parallel probe stream on a single-connection account.
     * False (no candidate after all) leaves the scheduled same-line retry standing.
     */
    private fun switchToNextLine(r: Request): Boolean {
        val switch = onSwitchLine ?: return false
        main.removeCallbacks(retryRunnable)
        handingOver = true // spinner stays while the caller opens the next line
        player.stop()
        dropBuffer()
        if (switch()) {
            recordFailedRoute(r.channelKey, r.url, RouteEngine.MEDIA3)
            reconnector.reset()
            _state.update { it.copy(isBuffering = true, retrying = 0, notice = null, issue = null, error = null) }
            app.tiviate.data.EventLog.note(
                "Player",
                "No picture in ${watchdog.bufferingLimitMs / 1_000} s on ${app.tiviate.data.Logs.archiveForm(r.url)}; switching to the next line instead of reconnecting it",
            )
            return true
        }
        handingOver = false
        // No candidate: put the same-line reconnect back on its schedule.
        main.postDelayed(retryRunnable, 500L)
        return false
    }

    internal fun gaveUp(issue: PlaybackIssue, detail: String?) {
        // Both libraries have had this live channel this tune (native first,
        // Media3 second) and neither pictured: no error card on zap --
        // silently go round again (private route, then public) until the
        // picture lands or the viewer zaps away. DASH/DRM never enter the
        // native route, so their settled card/failover path is untouched.
        val r = request
        if (r != null && archiveSpan == null && !r.channelKey.startsWith(VOD_KEY) &&
            r.channelKey in media3AfterNativeKeys && settings.avs.forceNativeAvs2 &&
            BuildConfig.FORM_FACTOR == "tv"
        ) {
            media3AfterNativeKeys.remove(r.channelKey)
            nativeNoPictureRetries = 0
            nativeSilentRounds = 0
            scheduleSilentNativeRetry(
                nativeChannels[r.channelKey] ?: mStarNativeChannels[r.channelKey],
                "both libraries failed this tune (${issue.title}); silent retry, no error card",
                delayMs = 1_500L,
            )
            return
        }
        if (r != null && !r.played && failureWorthLearning(issue)) {
            recordFailedRoute(r.channelKey, r.url, RouteEngine.MEDIA3)
        }
        handingOver = true // set before stop(): its idle event must not hide the spinner
        player.stop() // a stalled stream still holds the account's connection
        dropBuffer() // and so does the rewind buffer; "Try again" takes the channel in afresh
        when {
            onGiveUp?.invoke(issue, detail) != true -> showIssue(issue, detail)
            handingOver -> _state.update { it.copy(isBuffering = true, retrying = 0, notice = null) } // not answered at once: still looking
        }
    }

    /** The error card for [issue]. */
    fun showIssue(issue: PlaybackIssue, detail: String?) {
        // The system player owns the picture (or a silent retry is owed): a
        // stale give-up from the last channel/route must not flash the error
        // card over a picture that is coming (Liaoning -> Guizhou zap report).
        if (nativeActive || codecFallbackActive) return
        handingOver = false
        _state.update {
            it.copy(isBuffering = false, isPlaying = false, issue = issue, issueDetail = detail, error = issue.title, notice = null, retrying = 0)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            // The system player owns the picture now: the Media3 watches below
            // would read a stopped ExoPlayer and "recover" over it.
            if (nativeActive || codecFallbackActive) {
                main.postDelayed(this, 1_000)
                return
            }
            if (request != null && pausedAtMs == null) {
                val buffering = p.playbackState == Player.STATE_BUFFERING
                // Staged: a first live tune that never pictured is judged in <=8 s,
                // not the full stuck setting; played/DASH/DRM/archive/VOD keep it.
                val rq = request
                // Startup and rebuffer are separate watchdogs: a pictured stream keeps the
                // viewer's stuck setting; a first tune is staged at 8 s, short-probed at
                // 5 s only when unlearned and a next line is waiting to switch to.
                val fastStart = rq != null && !rq.played && rq.drm == null && !isDashRequest(rq) &&
                    archiveSpan == null && !rq.channelKey.startsWith(VOD_KEY)
                val hasNextLine = rq != null && (rq.alternatives.isNotEmpty() || nextLineAvailable?.invoke() == true)
                watchdog.bufferingLimitMs = firstFrameLimitMs(
                    settings.stuckRestartSec, fastStart, hasNextLine,
                    learnedPictured = rq != null && learnedPicturedHere(rq),
                )
                // Logged: these restarts were silent, and a loop of them (report #234) left nothing to go on.
                if (reconnector.onSample(SystemClock.elapsedRealtime(), p.isPlaying, buffering, p.currentPosition)) {
                    val r = request
                    if (r != null && leaveAllAudioPath(r, "stuck loading for ${watchdog.bufferingLimitMs / 1_000} s")) Unit
                    else if (r != null && !r.played && r.alternatives.isNotEmpty() &&
                        (archiveSpan != null || switchLineOnStall(r.played, isDashRequest(r), r.drm != null, archiveSpan != null, r.channelKey.startsWith(VOD_KEY), hasNextLine = true)) &&
                        fallbackAllows(r)
                    ) {
                        // GitHub #105 (iLook): archive-…m3u8 answered with a list that then never loaded, and only that link was
                        // tried again; timeshift_rel-… worked. An archive link that never started gives way to the next form.
                        main.removeCallbacks(retryRunnable)
                        reconnector.reset()
                        if (archiveSpan == null) recordFailedRoute(r.channelKey, r.url, RouteEngine.MEDIA3)
                        val next = r.alternatives.first()
                        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} never started; next: ${app.tiviate.data.Logs.archiveForm(next)}")
                        _state.update { it.copy(retrying = 0, notice = null) }
                        request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
                        startCurrent()
                    } else if (r != null && reconnector.attempt > 0 && switchLineOnStall(
                            r.played, isDashRequest(r), r.drm != null, archiveSpan != null,
                            r.channelKey.startsWith(VOD_KEY), nextLineAvailable?.invoke() == true,
                        ) && switchToNextLine(r)
                    ) {
                        // Switched lines; the candidate's own first tune is judged afresh.
                        Unit
                    } else {
                        app.tiviate.data.EventLog.note("Player", (if (buffering) "Stuck loading for ${watchdog.bufferingLimitMs / 1_000} s (retry ${reconnector.attempt}, ${p.totalBufferedDuration} ms buffered)" else "Picture stuck for 10 s (retry ${reconnector.attempt})") + "; " + decoderCounts(p))
                        if (buffering && p.totalBufferedDuration >= 5_000 && stuckWithData(p)) {
                            main.removeCallbacks(retryRunnable)
                            reconnector.reset()
                        }
                    }
                }
                // AVS picture buffering with data downloaded but no frame out: do not wait
                // out the 20 s stuck-loading watchdog (phone AVS.ts spun with nothing in
                // the log). A registered-but-broken box decoder goes to FFmpeg software
                // after ~6 s; already on software, say so once with the decoder counts.
                run {
                    val format = p.videoFormat
                    val kind = TvAvs.kindForFormat(format?.label, format?.sampleMimeType)
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount }
                    val stuck = buffering && kind != null &&
                        (shown == null || shown <= 1) && p.totalBufferedDuration >= 3_000
                    if (!stuck) {
                        avsStuckSinceMs = 0L
                    } else {
                        val now = SystemClock.elapsedRealtime()
                        if (avsStuckSinceMs == 0L) avsStuckSinceMs = now
                        if (now - avsStuckSinceMs >= avsStuckLimitMs(kind, BuildConfig.FORM_FACTOR == "tv")) {
                            avsStuckSinceMs = 0L
                            val routed = if (kind == TvAvs.Kind.AVS_PLUS) {
                                avsSoftwareFallback(format, "no picture out while buffering with data")
                            } else {
                                nativeFallback(format, "no picture out while buffering with data")
                            }
                            if (!routed) {
                                val key = request?.channelKey
                                if (key != null && key != avsStuckNotedKey) {
                                    avsStuckNotedKey = key
                                    app.tiviate.data.EventLog.problem(
                                        "Player",
                                        "AVS+ stuck buffering with ${p.totalBufferedDuration} ms downloaded, " +
                                            "decoder ${videoDecoderName ?: "?"}; " + decoderCounts(p),
                                    )
                                }
                            }
                        }
                    }
                }
                // Discussion #184: the programme on air, from a list that goes on past its end (a timeshift): live at its end.
                if (archiveToNow && archiveGrowing && seekInfo()?.let { it.positionMs >= it.durationMs } == true) {
                    archiveToNow = false
                    onEnded?.invoke()
                }
                // A portal channel: the box's "still here" every 2 minutes while it plays, as a MAG box does; some portals end
                // the stream after a few minutes without it.
                val playing = request?.url
                if (playing != null && p.isPlaying && playing.startsWith(app.tiviate.data.stalker.StalkerLinks.SCHEME + "://") &&
                    SystemClock.elapsedRealtime() - stillHereAtMs >= 120_000
                ) {
                    stillHereAtMs = SystemClock.elapsedRealtime()
                    Thread { runCatching { app.tiviate.data.stalker.StalkerLinks.stillHere(playing) } }.start()
                }
                // Tunnelled video shows frames the app can't check for a frozen picture; a software decoder in use has nothing to fall back to.
                // Tunneling forced for this channel (stutter recovery) is still checked: the rendered count advances
                // tunnelled (see tunnelledRate), and a picture frozen even tunnelled must fall through to the next route.
                val video = p.videoFormat
                if (video != null && !softwareVideo && !settings.preferSoftwareVideo && (!settings.useTunneling || tunnelingForced)) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (shown != null && frozenPicture.onSample(SystemClock.elapsedRealtime(), p.isPlaying, shown, p.currentPosition)) {
                        // AVS: the box decoder opened but shows nothing (black/frozen
                        // while the sound plays) -- route to FFmpeg software instead
                        // of staying black. Hardware was tried first.
                        if (!avsSoftwareFallback(video, "hardware decoder produced no picture")) {
                            // Chip first: tunneling (deinterlace/order in hardware) before any software
                            // decoder, which on 1080i broadcast is a slideshow. Only a picture frozen
                            // even tunnelled, or tunneling unavailable, goes software below.
                            if (!tunnelingForced && settings.tunnelingAllowed && forceTunneling("picture frozen on the hardware decoder")) {
                                // rebuildAndResume already ran inside forceTunneling
                            } else if (settings.softwareFallbackAllowed && (BuildConfig.FORM_FACTOR != "tv" || hasSoftwareVideo(video.sampleMimeType))) {
                                softwareVideo = true
                                // Frozen even tunnelled: unlearn tunneling for this channel, or the
                                // track selector would keep offering only tunnelled hardware.
                                if (tunnelingForced) {
                                    tunnelingForced = false
                                    if (request?.channelKey?.let(tunnelingChannels::remove) == true) persistLearned()
                                }
                                request?.channelKey?.let(softwareVideoChannels::add)
                                app.tiviate.data.EventLog.note("Player", "The picture stopped while the sound played (${video.sampleMimeType} ${video.width}×${video.height}): software video decoder for this channel")
                                rebuildAndResume()
                            } else {
                                // AVS2/AVS3 frozen even tunnelled, no software decoder:
                                // the system player's own route to the chip is last.
                                nativeFallback(video, "hardware decoder produced no picture")
                            }
                        }
                    }
                }
                // Automatic interlaced/progressive identification, idet-style
                // (see ScanVote): evidence the stream and the stutter watches
                // already produce is tallied, never height+rate alone and
                // never a software frame analysis -- the chip deinterlaces
                // via tunneling once the vote crosses its threshold, and
                // Undetermined opens nothing. Static evidence is re-read
                // each tick (an ABR variant can change it); each source
                // votes once, so re-reading cannot inflate the score.
                val scanEvidenceNow = video?.let {
                    scanEvidence(it.sampleMimeType, it.label, it.codecs, it.initializationData) +
                        listOfNotNull(fieldRateEvidence(it.height, it.frameRate))
                }.orEmpty()
                scanVote.setStatic(scanEvidenceNow)
                val scan = scanEvidenceNow.maxByOrNull { it.source.weight }?.scan ?: ScanType.UNKNOWN
                lastScan = scan
                val scanVerdict = scanVote.verdict(scanActed)
                if (video != null) noteScanVote()
                // 1080i50 stutter with data buffered: decoder/deinterlace path, not network.
                // Also watched while a software decoder is in use: that is exactly the slideshow
                // (Sony, Hong Kong DTMB), and stutterFallback routes back to the chip from there.
                // Effective tunneling only: useTunneling can be on while an AVS software forcing
                // silently disables it in the track selector, which must not blind this watch.
                if (video != null && !(settings.useTunneling && !TvAvs.anySoftwareForced()) && !settings.preferSoftwareVideo) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (shown != null && droppedWatch.onSample(SystemClock.elapsedRealtime(), p.isPlaying, droppedFrames, shown, p.totalBufferedDuration)) {
                        stutterFallback(
                            "dropped $droppedFrames frames with ${p.totalBufferedDuration} ms buffered",
                            ScanEvidenceSource.DROPPED,
                        )
                    }
                }
                // Proved progressive but starting tunnelled only because an
                // earlier rule/rescue learned this channel: unlearn it, or
                // every zap re-enters a chip path this picture never needed
                // (and some firmware stutters on). The viewer's own global
                // tunneling switch is untouched, and a rescue later this
                // tune can still force tunneling again. DASH/DRM never
                // inherit learned tunneling in the first place.
                if (video != null && scanVerdict == ScanType.PROGRESSIVE &&
                    tunnelingForced && (tunnelingLearnedAtStart || scanActed == ScanType.INTERLACED) &&
                    request?.channelKey !in progressiveTunnelingKeptKeys &&
                    !isDashRequest() && request?.drm == null
                ) {
                    tunnelingForced = false
                    tunnelingLearnedAtStart = false
                    scanActed = ScanType.PROGRESSIVE
                    interlacedTriedKey = null // a later reversal over the higher bar may tunnel again
                    request?.channelKey?.let(progressiveUnlearnedKeys::add)
                    if (request?.channelKey?.let(tunnelingChannels::remove) == true) persistLearned()
                    app.tiviate.data.EventLog.note(
                        "Player",
                        "Progressive picture: learned tunneling unlearned for this channel (plain surface path); " +
                            "scan vote ${scanVote.describe(scanActed)}",
                    )
                    applyPreferences(settings, keepOverrides = true)
                }
                // Interlaced broadcast (Hong Kong DTMB 1080i50, 576i/480i):
                // tunnel from the start so the chip deinterlaces at field
                // rate; waiting for stutter left lips moving slowly against
                // the sound at half rate. Once per channel; a frozen
                // tunnelled picture unlearns it above. AVS still tunnels
                // only where the component declares it (forceTunneling's
                // capability/MStar gate: plain-path chip deinterlace or the
                // native route otherwise), and DASH/DRM/film never enter.
                // Marked tried only on success: a refusal that is temporary
                // (volume boost/night mode holding tunnelingAllowed off)
                // must not spend the one attempt for the whole tune.
                if (video != null && BuildConfig.FORM_FACTOR == "tv" && p.isPlaying &&
                    scanVerdict == ScanType.INTERLACED &&
                    !(settings.useTunneling && !TvAvs.anySoftwareForced()) && !settings.preferSoftwareVideo &&
                    settings.tunnelingAllowed && request?.film != true &&
                    request?.drm == null && !isDashRequest() &&
                    interlacedTriedKey != request?.channelKey &&
                    forceTunneling("interlaced broadcast, chip deinterlace from the start")
                ) {
                    interlacedTriedKey = request?.channelKey
                }
                // A channel learned tunnelled before the capability gate existed:
                // unlearn it once the AVS picture is known and its selected
                // component declares no tunneled AVS playback (TCL/MStar plain
                // video/avs2 included), or every start re-enters a tunnelled
                // path the firmware never declared.
                if (video != null && tunnelingForced) {
                    val kind = TvAvs.kindForFormat(video.label, video.sampleMimeType)
                    if (kind != null && !TvAvs.avsTunnelingSupportedFor(kind)) {
                        tunnelingForced = false
                        if (request?.channelKey?.let(tunnelingChannels::remove) == true) persistLearned()
                        app.tiviate.data.EventLog.note(
                            "Player",
                            "${kind.label}: decoder ${TvAvs.selectedDecoderName(kind)} declares no " +
                                "tunneled AVS playback, tunneling unlearned for this channel (plain surface path)",
                        )
                        applyPreferences(settings, keepOverrides = true)
                    }
                }
                // 4K AVS on a television whose selected component really
                // declares tunneled AVS playback: route it to tunneling from
                // the start, once per channel; a frozen tunnelled picture
                // unlearns it above. Capability decides, not size alone --
                // firmware with only a plain video/avs2 decoder (TCL 75V2,
                // OMX.MS.AVS2.Decoder) never enters here and the plain
                // decoder takes the picture.
                if (video != null && BuildConfig.FORM_FACTOR == "tv" && p.isPlaying &&
                    !(settings.useTunneling && !TvAvs.anySoftwareForced()) && !settings.preferSoftwareVideo &&
                    settings.tunnelingAllowed &&
                    video.width in 3840..8192 && video.height in 1920..4320 &&
                    TvAvs.kindForFormat(video.label, video.sampleMimeType)?.let { kind ->
                        TvAvs.avsTunnelingSupportedFor(kind)
                    } == true &&
                    (request?.channelKey ?: request?.url)?.let { it !in avs4kTriedKeys } == true
                ) {
                    (request?.channelKey ?: request?.url)?.let { avs4kTriedKeys.add(it) }
                    forceTunneling("4K AVS picture on a decoder declaring tunneled AVS playback")
                }
                // Shown far slower than the stream rate with data buffered (half-rate
                // deinterlace counts no drops): same hardware route.
                if (video != null && !(settings.useTunneling && !TvAvs.anySoftwareForced()) && !settings.preferSoftwareVideo) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    // Interlaced reported at frame rate (25) is shown at
                    // field rate (50) once deinterlaced: judge against 50,
                    // or the half-rate shape never arms this watch.
                    val expectedFps = expectedShownFps(scan, video.frameRate)
                    if (shown != null && lowRateWatch.onSample(SystemClock.elapsedRealtime(), p.isPlaying, shown, p.totalBufferedDuration, expectedFps)) {
                        stutterFallback(
                            "picture shown far slower than $expectedFps fps with ${p.totalBufferedDuration} ms buffered",
                            ScanEvidenceSource.HALF_RATE,
                        )
                    }
                }
                // Picture playing, sound decoder fed but rendering nothing (Android 7, Now
                // Finance: image, no sound, no error): FFmpeg software sound first, then
                // another of the channel's sound tracks. Never while sound is off by choice
                // of the recovery path, and the watch re-arms once sound renders again.
                if (!soundOff && p.audioFormat != null) {
                    val a = p.audioDecoderCounters?.also { it.ensureUpdated() }
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (a != null && shown != null && silentAudioWatch.onSample(
                            SystemClock.elapsedRealtime(), p.isPlaying, shown,
                            a.queuedInputBufferCount.toLong(), a.renderedOutputBufferCount.toLong(),
                        )
                    ) {
                        val failed = p.audioFormat
                        when {
                            !softwareAudio && !settings.preferSoftwareAudio -> {
                                softwareAudio = true
                                app.tiviate.data.EventLog.note("Player", "Picture playing but the sound decoder renders nothing (${failed?.sampleMimeType} ${failed?.channelCount}ch): software sound decoder from now on")
                                rebuildAndResume()
                            }
                            failed != null && switchOtherAudioTrack(failed) -> Unit
                            else -> app.tiviate.data.EventLog.note("Player", "Picture playing but no sound renders (${failed?.sampleMimeType}); no other sound route left")
                        }
                    }
                }
                // Tunnelled frames never reach frameRateMeter: count them instead, for "Match refresh rate".
                if (video != null && settings.useTunneling && settings.matchRefreshRate && video.frameRate <= 0 && _state.value.frameRate == null) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (shown != null) tunnelledRate.onSample(SystemClock.elapsedRealtime(), p.isPlaying, shown)?.let { fps -> _state.update { it.copy(frameRate = fps) } }
                }
            }
            main.postDelayed(this, 1_000)
        }
    }

    /** The text subtitle lines as they change (null: none), for AI subtitles; set only while those are on. */
    @Volatile var onCueText: ((String?) -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
            // GitHub #172: once a channel's subtitles come as pictures, the picture-subtitle position applies (until the next channel).
            if (!_state.value.pictureSubtitles && cueGroup.cues.any { it.bitmap != null }) _state.update { it.copy(pictureSubtitles = true) }
            val send = onCueText ?: return
            // Text only: subtitles sent as pictures (DVB) have no words to translate.
            send(cueGroup.cues.mapNotNull { it.text?.toString()?.trim()?.ifEmpty { null } }.joinToString("\n").ifEmpty { null })
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            noteArchiveSeekable(timeline)
            checkArchiveWindow(timeline)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING || handingOver) }
            if (playbackState == Player.STATE_BUFFERING && request?.played == true && pausedAtMs == null && !stallNoted) {
                stallNoted = true
                // Little buffered: the data came too slowly. Seconds buffered: the decoders or the sound clock held playback up.
                val shown = player.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount }
                app.tiviate.data.EventLog.note(
                    "Player",
                    "Waiting for data ${(SystemClock.elapsedRealtime() - playingSinceMs) / 1000} s after it started: " +
                        "${player.totalBufferedDuration} ms buffered, ${shown ?: "?"} frames shown, $droppedFrames dropped",
                )
            }
            // Live TV never "ends": the provider closed the connection (or the HLS list ended), so reconnect
            // instead of leaving a frozen picture with no spinner.
            if (playbackState == Player.STATE_ENDED && request != null && pausedAtMs == null && !archiveGoesOnToNow() && onEnded?.invoke() != true) {
                reconnector.onIssue(PlaybackIssue.NO_CONNECTION, "Stream ended")
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                reconnector.onPlaying()
                request?.let {
                    if (!it.played) {
                        // The settings that change what is heard, for a report on a silent channel (TOX3 reports).
                        val how = listOfNotNull(
                            if (settings.liveRewind) "rewind" else null, if (settings.useTunneling) "tunneling" else null,
                            if (settings.stereoUpmix) "stereo upmix enabled" else null,
                            if (settings.volumeBoostDb > 0) "volume boost +${settings.volumeBoostDb} dB" else null,
                            if (settings.nightMode) "night mode" else null,
                            if (settings.audioPassthrough) null else "passthrough off", if (settings.preferSoftwareAudio) "software audio" else null,
                            if (settings.matchRefreshRate) "refresh rate match" else null,
                            if (allAudioPath) "every sound track" else null,
                            if (subtitleOffsetMs != 0) "subtitle sync ${if (subtitleOffsetMs > 0) "+" else ""}${subtitleOffsetMs} ms" else null,
                        ).joinToString(", ")
                        app.tiviate.data.EventLog.note("Player", "Playing ${app.tiviate.data.Logs.archiveForm(it.url)}" + if (how.isEmpty()) "" else " ($how)")
                        playingSinceMs = SystemClock.elapsedRealtime()
                        if (tuneMs == null && requestedAtMs > 0) tuneMs = playingSinceMs - requestedAtMs
                        val film = player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive && player.duration != C.TIME_UNSET
                        request = it.copy(played = true, film = film)
                        if (it.url.startsWith(app.tiviate.data.stalker.StalkerLinks.SCHEME + "://")) app.tiviate.data.stalker.StalkerLinks.played(it.url)
                    }
                }
            }
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    error = if (isPlaying) null else it.error,
                    issue = if (isPlaying) null else it.issue,
                    retrying = if (isPlaying) 0 else it.retrying,
                    notice = if (isPlaying) null else it.notice,
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            _state.update { it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!tracks.isEmpty) startupMetrics.tracks(SystemClock.elapsedRealtime())
            // A track switch is asynchronous: the pickers redraw when the list they chose from finally changed.
            _state.update { it.copy(tracksVersion = it.tracksVersion + 1) }
            val video = tracks.selectedFormat(C.TRACK_TYPE_VIDEO)
            val audio = tracks.selectedFormat(C.TRACK_TYPE_AUDIO)
            val r = request
            // Codec first, before any sound/subtitle pick is applied: an
            // AVS2/AVS3 picture that cuts to the system player must not
            // first pay restoreAudio/preferSurround/guardAudioSelection/
            // englishChannelSubtitles/keepPicks -- each assigns track
            // parameters and reselects (initialising decoders for a
            // picture that will not show; the Android 7 sound guard could
            // even rebuild the whole player) only for the cut to throw
            // it away. Ordinary codecs fall through to the picks below
            // exactly as before.
            // Demux checked the codec FIRST, before the no-sound restart below: an
            // identified AVS2/AVS3 that must go straight to TvNativePlayer (MStar's
            // crashing HAL, or the force-system-player switch on the TV private
            // route) cuts there now. An AVS2 HLS channel whose playlist also lists
            // no sound used to pay a whole Media3 read-the-stream restart first and
            // only then cut native -- two demuxes for one zap. Anything else stays
            // in Media3 -- no native probe was run.
            if (!nativeActive) {
                val nativeFirstKind = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    .flatMap { g -> (0 until g.length).map { g.getTrackFormat(it) } }
                    .firstNotNullOfOrNull { f ->
                        TvAvs.kindForFormat(f.label, f.sampleMimeType, f.codecs)?.takeIf { avsNativeFirst(it) }
                    }
                val req = request
                if (nativeFirstKind != null && req != null) {
                    // Learn at identification, before any picture: the next
                    // zap (and next app start) goes straight native.
                    learnNative(req.channelKey, req.url, nativeFirstKind)
                    persistNativeAvs2()
                    // Cut now, on this callback: a main.post hop is a frame
                    // or more of spinner for nothing.
                    if (!startNative(
                            nativeFirstKind,
                            "${nativeFirstKind.label} identified by demux; system player is the default path",
                            force = true,
                        )
                    ) {
                        scheduleSilentNativeRetry(nativeFirstKind, "system player refused the ${nativeFirstKind.label} link on zap")
                    }
                    return
                }
            }
            // An AVS2/AVS3 picture no MediaCodec component claims (firmware never
            // registered it for third-party apps): sound plays, picture never
            // will through Media3. The system player may still reach the chip.
            // Cut on this callback, like the identified route above: the old
            // main.post hop only added a frame of black-with-sound (the box
            // build's public-library-first failure cut).
            if (video == null && !nativeActive) {
                val unsupportedAvs = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    .flatMap { g -> (0 until g.length).filter { !g.isTrackSupported(it, true) }.map { g.getTrackFormat(it) } }
                    .firstOrNull { TvAvs.kindForFormat(it.label, it.sampleMimeType, it.codecs).let { k -> k == TvAvs.Kind.AVS2 || k == TvAvs.Kind.AVS3 } }
                if (unsupportedAvs != null && r != null && !nativeActive) {
                    val kind = TvAvs.kindForFormat(unsupportedAvs.label, unsupportedAvs.sampleMimeType, unsupportedAvs.codecs)
                    val tookRoute = when {
                        // An AVS2 that must not open MediaCodec (MStar's
                        // HAL crashes mediaserver, or the switch is on):
                        // straight to the system player, never through
                        // a decoder error first.
                        kind != null && avs2NativeFirst(kind) -> {
                            learnNative(r.channelKey, r.url, kind)
                            persistNativeAvs2()
                            if (!startNative(
                                    kind,
                                    "MStar AVS2 MediaCodec HAL crashes mediaserver; system player before MediaCodec",
                                    force = true,
                                )
                            ) {
                                // Proxy/eligibility refused: silent retry,
                                // never a card and never into the HAL.
                                scheduleSilentNativeRetry(kind, "system player refused the link on zap")
                            }
                            true
                        }
                        // Already fell back from the system player this tune and
                        // Media3 has no decoder either: back to the private
                        // route silently instead of the error card.
                        r.channelKey in media3AfterNativeKeys -> {
                            scheduleSilentNativeRetry(kind, "Media3 has no decoder for this picture either")
                            true
                        }
                        else -> nativeFallback(unsupportedAvs, "no MediaCodec decoder registered for this picture")
                    }
                    // A route took the channel (or a silent retry is owed): the
                    // sound/subtitle picks below belong to a Media3 picture that
                    // will not show. Only a refused fallback falls through.
                    if (tookRoute) return
                }
            }
            if (!audioChecked && restoreAudio()) Unit else if (settings.preferSurround && !surroundChecked) preferSurround(tracks)
            guardAudioSelection(tracks)
            if (!subtitlesChecked && !restoreSubtitles()) englishChannelSubtitles(tracks)
            keepPicks()
            if (!tracks.isEmpty) describeTracks(tracks).takeIf { it != tracksNoted }?.let { tracksNoted = it; app.tiviate.data.EventLog.note("Player", "Tracks: $it") }
            noteUnsupportedAudio(tracks)
            // Raima (TOX3, reports #152 #153): HD channels played without sound, no audio track at all. Their HLS playlist names only
            // the video codec, and Media3's quick start believes it: start again, reading the stream itself. A channel
            // proved to need that starts reading the stream itself at once next zap (learned, kept across restarts),
            // and one still silent after reading itself is genuinely silent -- never restarted for sound again this run.
            if (r != null && player.currentMediaItem?.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8 &&
                tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
            ) {
                if (tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }) {
                    hlsSilentChannels.remove(r.channelKey)
                    if (hlsReadStream == r.url) learnHlsReadStream(r.channelKey)
                } else if (hlsReadStream == r.url || r.channelKey in hlsReadStreamChannels) {
                    hlsSilentChannels += r.channelKey
                } else if (r.channelKey !in hlsSilentChannels) {
                    hlsReadStream = r.url
                    app.tiviate.data.EventLog.note("Player", "No sound track listed: reading the stream itself")
                    main.post { startCurrent(keepPlace = true) }
                    return
                }
            }
            // TV HDR (incl. HDR Vivid): the metadata only works if the box/display pipeline does;
            // log what Android says the display can do (it has no HDR Vivid type of its own).
            if (TvHdr.hdrLabel(video) != null) noteDisplayHdr()
            _state.update {
                it.copy(
                    frameRate = video?.frameRate?.takeIf { f -> f > 0 } ?: it.frameRate, audioLabel = audio?.let(::audioBadge),
                    audioTrackLabel = audio?.let(::audioTrackLabel),
                    audioLanguages = tracks.formats(C.TRACK_TYPE_AUDIO).map { f -> f.language },
                    // Not the closed captions Tiviate offers on every MPEG-TS channel: those may well be empty.
                    subtitleLanguages = tracks.formats(C.TRACK_TYPE_TEXT).filterNot { f -> isClosedCaptions(f) && f.language == null }.map { f -> f.language },
                )
            }
        }

        override fun onRenderedFirstFrame() {
            app.tiviate.data.PlaybackGate.tuningFinished()
            if (tuneMs == null && requestedAtMs > 0) tuneMs = SystemClock.elapsedRealtime() - requestedAtMs
            startupMetrics.finish(SystemClock.elapsedRealtime(), "Media3")
                ?.let { app.tiviate.data.EventLog.note("Player", it) }
            // Pictured, not merely playing: sound-only/black never learns a route.
            silentBudget.reset()
            request?.let { nativeRouteGate.clear(it.channelKey) }
            request?.let { recordLearnedRoute(it.channelKey, it.url, RouteEngine.MEDIA3) }
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    // Declared after the listener/runnables above: Kotlin initialises properties in order.
    // Before the player: buildPlayer() attaches it.
    private val analytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
        ) {
            startupMetrics.decoder(SystemClock.elapsedRealtime())
            videoDecoderName = decoderName
            // The Stats overlay names the decoding path on every form factor, not only TV:
            // "is it on the chip's decoder?" is the first question on any box.
            val mime = player.videoFormat?.sampleMimeType
            val hw = mime?.let { runCatching { MediaCodecUtil.getDecoderInfos(it, false, false) }.getOrDefault(emptyList()) }
                ?.firstOrNull { it.name == decoderName }?.hardwareAccelerated
            videoDecoderKind = when (hw) { true -> "hardware"; false -> "software"; null -> null }
            val kind = if (BuildConfig.FORM_FACTOR == "tv") {
                " (${settings.decoderMode.name.lowercase()}, ${when (hw) { true -> "native hardware"; false -> "software"; null -> "kind unknown" }})"
            } else ""
            noteDecoder("video $decoderName$kind")
        }

        override fun onAudioDecoderInitialized(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
        ) {
            audioDecoderName = decoderName
            noteDecoder("audio $decoderName")
        }

        override fun onAudioTrackInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            if (!androidx.media3.common.util.Util.isEncodingLinearPcm(audioTrackConfig.encoding)) {
                noteDecoder("sound sent undecoded (${undecodedName(audioTrackConfig.encoding)})" + if (audioTrackConfig.offload) ", offload" else "")
            }
        }

        override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            this@Media3Engine.droppedFrames += droppedFrames
        }

        // DASH startup breakdown (StartupMetrics.load): which serial step a
        // slow MPD start spent its spinner on -- manifest fetch, a UTCTiming
        // round trip, initialization segment, or the first media segment.
        // Observation only; nothing here feeds a playback decision, and the
        // settled DASH/DRM route is untouched.
        override fun onLoadStarted(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
            loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
            mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
        ) {
            if (isDashRequest() && mediaLoadData.dataType == C.DATA_TYPE_MEDIA) {
                startupMetrics.load("mediaStart", loadEventInfo.elapsedRealtimeMs)
            }
        }

        override fun onLoadCompleted(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
            loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
            mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
        ) {
            if (!isDashRequest()) return
            val label = when (mediaLoadData.dataType) {
                C.DATA_TYPE_MANIFEST -> "manifest"
                C.DATA_TYPE_TIME_SYNCHRONIZATION -> "timeSync"
                C.DATA_TYPE_MEDIA_INITIALIZATION -> "init"
                else -> return
            }
            startupMetrics.load(
                label,
                loadEventInfo.elapsedRealtimeMs + loadEventInfo.loadDurationMs,
                loadEventInfo.loadDurationMs,
            )
        }
    }

    private fun noteDisplayHdr() {
        if (!decodersNoted.add("display-hdr")) return
        val types = runCatching {
            val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            @Suppress("DEPRECATION")
            display?.hdrCapabilities?.supportedHdrTypes?.joinToString(",") { type ->
                when (type) {
                    android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "DolbyVision"
                    android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                    android.view.Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                    android.view.Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                    else -> "type$type"
                }
            }
        }.getOrNull()
        app.tiviate.data.EventLog.note("Player", "Display HDR types: ${types?.ifEmpty { "none" } ?: "unknown"} (Android lists no HDR Vivid type; Vivid needs the box/display pipeline itself)")
    }

    private fun noteDecoder(what: String) {
        if (decodersNoted.add(what)) app.tiviate.data.EventLog.note("Player", "Decoder: $what")
    }

    /**
     * A channel with sound tracks none of which this box can play (every track of every audio group
     * unsupported, even past the decoders' stated specs) plays silent with no error: say so in the log,
     * with what the tracks are, once per distinct set — a report then shows why there was no sound.
     */
    private fun noteUnsupportedAudio(tracks: Tracks) {
        val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audio.isEmpty() || audio.any { g -> (0 until g.length).any { g.isTrackSupported(it, true) } }) {
            audioUnsupportedNoted = null
            return
        }
        val what = audio.flatMap { g ->
            (0 until g.length).map { i ->
                val f = g.getTrackFormat(i)
                listOfNotNull(f.sampleMimeType, f.codecs, f.language, "${f.channelCount}ch".takeIf { f.channelCount > 0 })
                    .joinToString(" ")
            }
        }.joinToString(", ")
        if (what == audioUnsupportedNoted) return
        audioUnsupportedNoted = what
        app.tiviate.data.EventLog.note("Player", "No playable sound: every audio track is unsupported on this box ($what)")
    }

    // The current player's selector: tunneling lives on its extended Parameters, so
    // applyPreferences updates it here instead of rebuilding the player. Declared
    // before player, whose initializer (buildPlayer) assigns it.
    private var trackSelector: DefaultTrackSelector? = null

    var player: ExoPlayer = buildPlayer(settings)
        private set

    init {
        watchdog.bufferingLimitMs = settings.stuckRestartSec * 1_000L
        applyPreferences(settings)
        main.post(tick)
    }

    /**
     * "For all channels" choices: the preferred audio language, and subtitles on (with a language)
     * or off. Per-channel picks are overrides that a channel change clears again.
     * [textDefaultChanged]: this call follows a change of the "for all channels" subtitle choice, which may overrule a channel's own pick.
     */
    private fun applyPreferences(s: AppSettings, keepOverrides: Boolean = false, textDefaultChanged: Boolean = false, enableAudio: Boolean = false) {
        // This channel's own sound pick, by language, as the initial preference: the first
        // selection then already lands on it instead of starting the default track's decoder
        // and switching (with tunneling, that switch restarted the whole stream on zap).
        // restoreAudio still puts the exact pick back if the language alone chose another.
        // request is null while the engine is being built, before audioPicks exists.
        val pickLanguage = if (keepOverrides) null else request?.channelKey?.let { audioPicks[it]?.language }
        val builder = player.trackSelectionParameters.buildUpon()
            .apply { if (!keepOverrides) clearOverrides() }
            .apply { if (enableAudio) setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false) }
            // Tunneling is changed at runtime below, on the selector's extended
            // Parameters (setTunnelingEnabled is not on the base builder): it used to
            // force a whole player rebuild (release, surface rebind, source re-download) on
            // every zap between a tunnelled and a plain channel, and across the DASH line
            // with the global switch on. Effective tunneling still never applies to DASH.
            .setPreferredAudioLanguages(*listOfNotNull(pickLanguage, s.preferredAudioLanguage).distinct().toTypedArray())
            .setPreferredAudioMimeTypes(*if (s.preferAac) arrayOf(MimeTypes.AUDIO_AAC) else emptyArray())
            .setPreferredTextLanguages(*listOfNotNull(s.preferredTextLanguage.takeIf { s.subtitlesForAll }).toTypedArray())
            .setSelectUndeterminedTextLanguage(s.subtitlesForAll)
            // TV: automatic quality always prefers the highest supported quality, even if an older
            // install stored the toggle off. Phone keeps the viewer's highest-quality choice.
            .setForceHighestSupportedBitrate(s.highestQuality || BuildConfig.FORM_FACTOR == "tv")
        // A channel's own subtitle choice (on or off) is in force while it plays: changing an unrelated
        // preference (audio language, quality) must not turn it back off or on.
        val ownPick = keepOverrides && !textDefaultChanged && request?.channelKey?.let { textPicks.containsKey(it) } == true
        if (!ownPick) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !s.subtitlesForAll)
            // The new default overrules the old pick; a stale override or remembered pick would win it back.
            if (textDefaultChanged) {
                builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                // The "all channels" choice overrules every channel's remembered pick, not just the one playing.
                textPicks.clear()
            }
        }
        // Assigning identical parameters still invalidates the selection of the channel
        // still playing (a decoder reselection on the zap path, before the source even
        // changes): only a real change is handed to the player.
        val parameters = builder.build()
        if (parameters != player.trackSelectionParameters) player.trackSelectionParameters = parameters
        // Player parameters merge into the selector's extended Parameters, keeping
        // tunneling; update it in place, only on a real change (an identical set
        // would invalidate the playing channel's selection on the zap path).
        val tunneling = effectiveTunneling(s) && !TvAvs.anySoftwareForced()
        trackSelector?.takeIf { it.parameters.tunnelingEnabled != tunneling }
            ?.let { selector -> selector.setParameters(selector.buildUponParameters().setTunnelingEnabled(tunneling)) }
    }

    /** TV decoder choice; null on the phone build, which keeps its own switches. */
    private val AppSettings.tvDecoderMode get() = if (BuildConfig.FORM_FACTOR == "tv") decoderMode else null

    /**
     * Runtime fall to a software video decoder (through Media3) is allowed in
     * every mode except "always software" (already software) and external.
     * In the default native-hardware-first mode the chip decoder is tried
     * first and only a failure / frozen picture / absent hardware decoder
     * falls through to Media3's remaining decoders.
     */
    private val AppSettings.softwareFallbackAllowed get() =
        tvDecoderMode == null || tvDecoderMode == DecoderMode.HARDWARE || tvDecoderMode == DecoderMode.DEFAULT || tvDecoderMode == DecoderMode.EXO || tvDecoderMode == DecoderMode.SYSTEM_VIEW

    // Tunneling needs the hardware decoder writing to a SurfaceView: off for the software,
    // system-view (TextureView) and external choices, whatever the tunneling switch says.
    // Hardware tunneling bypasses PCM processing. Preserve the user's preference for later.
    private val AppSettings.tunnelingAllowed get() = !stereoUpmix && volumeBoostDb == 0 && !nightMode && !speedChanged &&
        (tvDecoderMode?.let { it == DecoderMode.HARDWARE || it == DecoderMode.DEFAULT || it == DecoderMode.EXO }
            ?: !videoTextureView)
    private val AppSettings.useTunneling get() = (tunneling || tunnelingForced) && tunnelingAllowed

    /**
     * Tunneling as it may actually engage: never for DASH. An MPD's separate sound/video adaptation
     * sets tunnelled left some channels unwatchable and others silent (Catchplay, Now News), where
     * the same links played before — so the viewer's global tunneling switch, like the forced and
     * learned kinds, does not apply to DASH. TS/HLS keep it exactly as chosen.
     */
    private fun effectiveTunneling(s: AppSettings = settings): Boolean = s.useTunneling && !isDashRequest()

    // Phone: the stored switch. TV: only the "always software" choice; the default is the
    // box chip's own native hardware decoder (see the selector in buildPlayer).
    // softwareVideo remains the runtime escape hatch where the mode allows it.
    private val AppSettings.preferSoftwareVideo get() =
        if (BuildConfig.FORM_FACTOR == "tv") decoderMode == DecoderMode.SOFTWARE else preferSoftwareDecoder

    private fun buildPlayer(s: AppSettings): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(context) {
            // Audio sync: the picture follows the audio clock, so shifting the reported clock shifts sound against picture.
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
                // Without a Context the sink defaults to PCM only, forcing Dolby/DTS decoding.
                @Suppress("DEPRECATION")
                val builder = if (s.audioPassthrough && !speedChanged) DefaultAudioSink.Builder(context) else DefaultAudioSink.Builder()
                val processors = mutableListOf<androidx.media3.common.audio.AudioProcessor>()
                // Volume boost and night mode: only in the chain while one is on, so the sound path is unchanged otherwise.
                if (s.volumeBoostDb > 0 || s.nightMode) processors += Loudness(s.volumeBoostDb, s.nightMode)
                if (s.stereoUpmix) {
                    val fullStereo = s.stereoUpmixMode == StereoUpmixMode.FULL_STEREO
                    processors += StereoUpmix(fullStereo, { rearSpeakerPercent }) { rate -> supportsPcm51(context, rate) }
                }
                if (processors.isNotEmpty()) builder.setAudioProcessors(processors.toTypedArray())
                val sink = builder.setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .build()
                return object : ForwardingAudioSink(sink) {
                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        return shiftAudioClock(super.getCurrentPositionUs(sourceEnded), audioOffsetUs)
                    }
                }
            }

            // Native hardware first, Media3/FFmpeg software only as fallback:
            // extension renderers stay behind the MediaCodec ones for video
            // whatever the audio preference says (the extension mode below
            // used to flip both together), so a picture the chip cannot
            // decode falls through to them instead of failing. AVS2/AVS3 are
            // hardware-only (software cancelled 2026-12-24).
            override fun buildVideoRenderers(
                context: Context, extensionRendererMode: Int,
                mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, eventHandler: Handler,
                eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<Renderer>,
            ) {
                super.buildVideoRenderers(
                    context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs, out,
                )
                // AVS 1080 on vendor firmware whose declared capabilities reject it
                // (E900V22C): the chip decoder is offered anyway (TvAvs.kt).
                TvAvs.installVideoRenderer(
                    out, context, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs,
                    allowHardwareAvs = s.tvDecoderMode != DecoderMode.SOFTWARE,
                    avoidedDecoders = { avoidedDecoders },
                    avs2Supported = BuildConfig.AVS2_ROUTE != "none",
                    tvBuild = BuildConfig.FORM_FACTOR == "tv",
                )
                // Phone and TV: FFmpeg AVS+ software (Actions-built) only; AVS2/AVS3 have
                // no software renderer. Normally behind the MediaCodec renderer, so the
                // chip decoder wins whenever the device has one. In front only when AVS+
                // was forced to software after its hardware decoder failed, or the viewer
                // chose software (TV "always software", phone "prefer software decoder"):
                // renderer order is what routes the track, and supportsFormat stays
                // kind-precise either way. The phone build used to have no AVS entry at
                // all -- TS AVS tracks were dropped and FLV AVS had no renderer.
                run {
                    val claimAll = s.tvDecoderMode == DecoderMode.SOFTWARE ||
                        (BuildConfig.FORM_FACTOR != "tv" && s.preferSoftwareDecoder)
                    val soft = listOf(
                        TvAvsSoftRenderer(allowedVideoJoiningTimeMs, eventHandler, eventListener, 50, claimAll),
                    )
                    // No hardware AVS+ decoder on this device (a phone running the TV
                    // build): software in front, so a MediaCodec entry that cannot
                    // actually take the picture cannot shadow it. Hardware-first is
                    // unchanged wherever a hardware decoder is registered.
                    val noHardwareAvs = TvAvs.hardwareMime(TvAvs.Kind.AVS_PLUS) == null
                    if (claimAll || TvAvs.anySoftwareForced() || noHardwareAvs) out.addAll(0, soft) else out.addAll(soft)
                }
                // Native hardware first keeps the AVS+ software renderer behind
                // the chip decoder as the Media3 fallback (it claims only when
                // no hardware AVS+ decoder exists or one was forced off after
                // a failure); stripping it left such channels with no picture.
            }

            override fun buildAudioRenderers(
                context: Context, extensionRendererMode: Int,
                mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler,
                eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener,
                out: java.util.ArrayList<Renderer>,
            ) {
                super.buildAudioRenderers(
                    context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    audioSink, eventHandler, eventListener, out,
                )
                // Phone and TV: DRA audio software fallback (FFmpeg libdra) behind the
                // MediaCodec renderer; it claims only when the device has no hardware DRA
                // decoder, under a software preference, or after the hardware DRA decoder
                // failed (then in front). Without the last case a registered-but-failing
                // hardware DRA decoder shadowed libdra and the channel went silent.
                run {
                    val claimAll = draSoftwareForced || s.tvDecoderMode == DecoderMode.SOFTWARE ||
                        (BuildConfig.FORM_FACTOR != "tv" && s.preferSoftwareAudio)
                    val dra = TvDraSoftRenderer(eventHandler, eventListener, audioSink, claimAll)
                    if (claimAll) out.add(0, dra) else out.add(dra)
                }
                // The software-audio preference moves only the FFmpeg audio renderer forward.
                if (s.preferSoftwareAudio || softwareAudio) {
                    val ffmpeg = out.filter { it.javaClass.name.endsWith("FfmpegAudioRenderer") }
                    out.removeAll(ffmpeg)
                    out.addAll(0, ffmpeg)
                }
            }

            // GitHub #172: DVB subtitles (pictures, in MPEG-TS) reach the text renderer undecoded, and nothing was drawn.
            // Legacy decoding hands them to Media3's own DVB decoder; other subtitles take the same path as before.
            // Found by rodvieirasilva (PR #136).
            override fun buildTextRenderers(
                context: Context, output: androidx.media3.exoplayer.text.TextOutput, outputLooper: android.os.Looper,
                extensionRendererMode: Int, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                out.add(androidx.media3.exoplayer.text.TextRenderer(output, outputLooper).apply { experimentalSetLegacyDecodingEnabled(true) })
            }
        }
            .setEnableDecoderFallback(true)
            // FFmpeg audio only when the device has no decoder for the track (AC3/DTS on many TV chips),
            // or first when the viewer prefers software audio; AVS soft renderers are added separately.
            .setExtensionRendererMode(if (s.preferSoftwareAudio || softwareAudio) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val softwareFirst = s.preferSoftwareVideo || decoderInitSoftwareEscape || (softwareVideo && s.softwareFallbackAllowed)
        val tvMode = s.tvDecoderMode
        renderers.setMediaCodecSelector { mimeType, secure, tunneling ->
            // Dolby Vision (phone and TV): the viewer's policy decides which decoders are
            // offered. AUTO/ASSUME_SUPPORTED: the box's DV decoder (ASSUME_SUPPORTED also
            // finds one registered under another mime, by component name). No DV decoder
            // registered and AUTO: fall through to the HEVC/AV1 base-layer decoders below,
            // so a compatible profile (7/8/10) still shows a picture instead of none;
            // profile 5 has no compatible base and will fail honestly rather than show
            // wrong colours. ASSUME_UNSUPPORTED: base-layer decoders only, and the track
            // selector prefers a non-DV rendition when the manifest offers one.
            if (TvHdr.isDolbyVisionMime(mimeType)) {
                val dv = TvHdr.dolbyVisionDecoders(s.dolbyVisionPolicy, secure, tunneling)
                // The six decoder modes apply to Dolby Vision too: "always software" used
                // to be handed the chip's DV decoder, and "always native hardware" a
                // software one, because this branch returned before the mode filter below.
                val dvInMode = when {
                    decoderInitSoftwareEscape -> dv.sortedBy { it.hardwareAccelerated }
                    // Native hardware first, Media3 fallback after: hardware DV
                    // decoders ahead of any software one (tunneling stays
                    // hardware-only, a software decoder cannot tunnel).
                    tvMode == DecoderMode.HARDWARE -> if (tunneling) dv.filter { it.hardwareAccelerated } else dv.sortedBy { !it.hardwareAccelerated }
                    tvMode == DecoderMode.SOFTWARE -> dv.filterNot { it.hardwareAccelerated }
                    // Hardware first, always: getDecoderInfos returns the platform list order,
                    // which on some TVs (Sony) puts a software decoder ahead of the chip's.
                    else -> if (softwareFirst) dv.sortedBy { it.hardwareAccelerated } else dv.sortedBy { !it.hardwareAccelerated }
                }
                if (dvInMode.isNotEmpty()) {
                    val usable = dvInMode.filterNot { it.name in avoidedDecoders }
                        .ifEmpty { if (tvMode == DecoderMode.SOFTWARE) emptyList() else dvInMode }
                    if (usable.isNotEmpty()) {
                        return@setMediaCodecSelector TvHdr.preferredFirst(usable, s.preferredVideoDecoder)
                    }
                }
                val base = listOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_AV1).flatMap { baseMime ->
                    runCatching { MediaCodecUtil.getDecoderInfos(baseMime, secure, tunneling) }.getOrDefault(emptyList())
                }.distinctBy { it.name }
                // Base layer in the mode's kind only for the "always" modes; other modes
                // prefer hardware (or software, when that preference is on) with fallback.
                // Note the selector sees only the mime, not the DV profile: a profile 5
                // stream (no compatible base) may be refused by the base decoder or show
                // wrong colours -- it cannot be told apart here, and is not claimed fixed.
                val hardwareBase = when {
                    decoderInitSoftwareEscape -> base.sortedBy { it.hardwareAccelerated }
                    tvMode == DecoderMode.HARDWARE -> if (tunneling) base.filter { it.hardwareAccelerated } else base.sortedBy { !it.hardwareAccelerated }
                    tvMode == DecoderMode.SOFTWARE -> base.filterNot { it.hardwareAccelerated }
                    else -> if (softwareFirst) base.sortedBy { it.hardwareAccelerated }
                        else base.filter { it.hardwareAccelerated }.ifEmpty { base }
                }
                val usable = hardwareBase.filterNot { it.name in avoidedDecoders }
                    .ifEmpty { if (tvMode == DecoderMode.SOFTWARE) emptyList() else hardwareBase }
                return@setMediaCodecSelector TvHdr.preferredFirst(usable, s.preferredVideoDecoder)
            }
            val all = MediaCodecUtil.getDecoderInfos(mimeType, secure, tunneling)
            if (!MimeTypes.isVideo(mimeType)) {
                // Reports 327 and 336 (Galaxy S24/S25): every Full HD channel with MP2 sound stayed loading on Samsung's own MP2
                // decoder, while 720p channels with AAC played. FFmpeg's takes MP2 there, as VLC and Kodi decode it.
                if (mimeType == MimeTypes.AUDIO_MPEG_L2 && FFMPEG_MP2) return@setMediaCodecSelector all.filterNot { it.name.startsWith(SAMSUNG_CODEC) }
                // AV3A / Audio Vivid: the box chip's hardware decoder first, always --
                // there is no bundled software AV3A decoder to fall back to, and a
                // software MediaCodec entry must not shadow the hardware one.
                if (TvAv3a.isAv3aMime(mimeType) || TvDra.isDraMime(mimeType)) {
                    return@setMediaCodecSelector TvHdr.preferredFirst(
                        all.sortedBy { !it.hardwareAccelerated }
                            .filterNot { it.name in avoidedDecoders }.ifEmpty { all },
                        s.preferredAudioDecoder,
                    )
                }
                // Sound keeps the platform order and its own fallback, with the viewer's
                // chosen decoder name first when it is compatible with this track.
                return@setMediaCodecSelector TvHdr.preferredFirst(
                    all.filterNot { it.name in avoidedDecoders }.ifEmpty { all },
                    s.preferredAudioDecoder,
                )
            }
            // AVS: the box vendor's decoder is the hardware decoder, whatever
            // Media3's hardwareAccelerated flag says on Android 9 firmware
            // (E900V22C). Software mode keeps only software; every other mode
            // offers the chip decoder first.
            if (TvAvs.isAvsMime(mimeType)) {
                // A tunneling query answers with the firmware's real tunneled
                // list only (`all` is already tunneling-filtered): never hand
                // a plain decoder back as tunnelled. Firmware with no tunneled
                // AVS variant (TCL 75V2: plain OMX.MS.AVS2.Decoder only)
                // answers empty here, the renderer claims no tunneling, and
                // the plain query below offers the plain video/avs2 decoder.
                // MStar components are filtered out even if listed.
                // MStar AVS2 never opens through MediaCodec (HAL crashes
                // mediaserver): filter it from the AVS2 pool in every mode,
                // not only tunneling queries. AVS+/AVS3 MStar components and
                // other vendors keep their paths; an AVS2 track labelled
                // under a unified/alias MIME is refused in the renderer,
                // which sees the label.
                val pool = if (tunneling || TvAvs.kindForFormat(null, mimeType) == TvAvs.Kind.AVS2) {
                    all.filterNot { TvAvs.isMStarDecoder(it.name) }
                } else all
                val chip = pool.filter { it.hardwareAccelerated || TvAvs.isVendorDecoder(it.name) }
                val inMode = when {
                    tvMode == DecoderMode.SOFTWARE -> pool.filterNot { it in chip }
                    softwareFirst -> pool.sortedBy { it in chip }
                    // Chip (native hardware) first, the rest of Media3's list
                    // behind it as fallback; tunneling stays chip-only.
                    tunneling -> chip
                    else -> chip + pool.filterNot { it in chip }
                }
                val usable = inMode.filterNot { it.name in avoidedDecoders }
                    .ifEmpty { if (tvMode == DecoderMode.SOFTWARE) emptyList() else inMode }
                // Probed component first (TCL: OMX.MS.AVS2.Decoder for
                // video/avs2), plain surface path: tunneling queries already
                // answered empty above for firmware with no tunneled AVS.
                val probedFirst = TvAvs.probedFirst(usable, { it.name }, TvAvs.probedDecoderForMime(mimeType))
                return@setMediaCodecSelector TvHdr.preferredFirst(probedFirst, s.preferredVideoDecoder)
            }
            // Stable order: the vendor's own order stays within hardware (and within software).
            val ordered = when {
                // Native hardware first (the default): the box chip's own
                // MediaCodec decoders ahead, in the vendor's order, and
                // Media3's remaining decoders behind them -- with decoder
                // fallback enabled, a codec the chip has no hardware decoder
                // for, or a chip decoder that fails to open, falls through
                // to the public library's next decoder instead of failing.
                // Tunneling stays hardware-only (software cannot tunnel);
                // an empty tunnelled list retries the hardware untunnelled.
                tvMode == DecoderMode.HARDWARE && !softwareFirst -> if (tunneling) {
                    all.filter { it.hardwareAccelerated }.ifEmpty {
                        MediaCodecUtil.getDecoderInfos(mimeType, secure, false).filter { it.hardwareAccelerated }
                    }
                } else all.sortedBy { !it.hardwareAccelerated }
                // Always software: only software (e.g. c2.android.*) video decoders.
                tvMode == DecoderMode.SOFTWARE -> all.filter { !it.hardwareAccelerated }
                softwareFirst -> all.sortedBy { it.hardwareAccelerated }
                // Default / ExoPlayer / system view / external / phone: hardware first, stable
                // within each kind. getDecoderInfos returns the platform list order unsorted
                // (the hardware-first sort lives in MediaCodecSelector.DEFAULT, which this
                // custom selector replaces); on some TVs (Sony) that order puts c2.android.*
                // software ahead of the chip decoder, and 1080i broadcast then plays as a
                // slideshow with no hardware decoder ever called.
                else -> all.sortedBy { !it.hardwareAccelerated }
            }
            // A learned avoidance must never leave only software (or nothing) while a hardware
            // decoder exists: avoiding the chip decoder for one stuttering channel used to put
            // every later channel on the software decoder. Restore the hardware decoders then;
            // stutter recovery now tunnels first instead of avoiding (see stutterFallback).
            val usable = ordered.filterNot { it.name in avoidedDecoders }.let { left ->
                if (!softwareFirst && tvMode != DecoderMode.SOFTWARE &&
                    left.none { it.hardwareAccelerated } && ordered.any { it.hardwareAccelerated }
                ) ordered.filter { it.hardwareAccelerated } else left
            }
            // In "always software" an empty list stays empty (no silent switch
            // of kind); otherwise a decoder that failed before is still better
            // than none, and native-hardware-first keeps its Media3 fallback.
            val result = if (tvMode == DecoderMode.SOFTWARE) usable else usable.ifEmpty { ordered }
            // The viewer's decoder-by-name choice first, within the kind the mode allows:
            // a name outside the compatible list (or filtered out by the mode) changes nothing.
            TvHdr.preferredFirst(result, s.preferredVideoDecoder)
        }

        val preset = s.bufferPreset
        // Wrapped only for the fast-start threshold (see
        // HlsFastStartLoadControl): every other decision, and DASH/DRM
        // sources, are the preset's DefaultLoadControl as before.
        val loadControl = HlsFastStartLoadControl(DefaultLoadControl.Builder()
            .setBufferDurationsMs(preset.minMs, preset.maxMs, preset.startMs, preset.restartMs)
            // At most a quarter of the heap, and that limit wins over time: a film downloads faster than it plays, and the
            // time-first buffer (~144 MB) filled a Fire TV's 384 MB heap while a film played (reports 280, 291). Playback
            // starts once the limit is reached, so nothing waits for time that no longer fits.
            .setTargetBufferBytes(bufferLimitBytes(Runtime.getRuntime().maxMemory()))
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()) { rebuffering -> if (rebuffering) hlsFastRestartMs else hlsFastStartMs }
        val trackSelector = DefaultTrackSelector(context).apply {
            this@Media3Engine.trackSelector = this
            // Tunnelling needs the hardware decoder writing to a SurfaceView; the
            // AVS software renderer cannot tunnel, so it is off while forced.
            setParameters(
                buildUponParameters()
                    .setTunnelingEnabled(effectiveTunneling(s) && !TvAvs.anySoftwareForced())
                    .apply {
                        // Display has no Dolby Vision: an adaptive manifest's HDR10/HLG/SDR
                        // rendition wins over the DV one; a lone DV stream still plays
                        // through its base layer (see the selector above).
                        if (s.dolbyVisionPolicy == app.tiviate.data.DolbyVisionPolicy.ASSUME_UNSUPPORTED) {
                            setPreferredVideoMimeTypes(
                                MimeTypes.VIDEO_H265, MimeTypes.VIDEO_AV1, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_H264,
                            )
                        }
                    },
            )
        }
        return ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // Report #237 (Vontar X3): the video's decoder let go of the screen slower than Media3's 2 s, which ended
            // playback ("Detaching surface timed out") as the picture moved between the guide's preview and fullscreen.
            .setDetachSurfaceTimeoutMs(8_000)
            .build()
            .apply {
                videoChangeFrameRateStrategy = frameRateStrategy(s)
                // shortcut: tunnelled playback reports no frames here, so a TS stream's rate stays unknown with tunnelling on.
                setVideoFrameMetadataListener { presentationTimeUs, _, format, _ ->
                    if (outOfOrder.onFrame(presentationTimeUs)) main.post { decoderOutOfOrder() }
                    if (format.frameRate <= 0) frameRateMeter.onFrame(presentationTimeUs)?.let { fps ->
                        if (_state.value.frameRate != fps) _state.update { s -> s.copy(frameRate = fps) }
                    }
                }
                playWhenReady = true
                addListener(listener)
                addAnalyticsListener(analytics)
            }
    }

    /**
     * The video asks the screen for its frame rate only with "Match refresh rate" on. Asked by default, Android 14 TVs
     * with QMS (Google TV Streamer) switched the refresh rate on every channel and the picture froze while the sound
     * went on (Reddit: two Streamer viewers, and "A14 QMS: audio plays, video does not").
     */
    private fun frameRateStrategy(s: AppSettings) =
        if (s.matchRefreshRate) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF

    /** Rebuilds the player when buffer/decoder/tunneling settings change, resuming the current channel. */
    fun reconfigure(newSettings: AppSettings) {
        val needsRebuild = newSettings.bufferPreset != settings.bufferPreset ||
            newSettings.preferSoftwareDecoder != settings.preferSoftwareDecoder ||
            newSettings.decoderMode != settings.decoderMode ||
            newSettings.dolbyVisionPolicy != settings.dolbyVisionPolicy ||
            newSettings.preferredVideoDecoder != settings.preferredVideoDecoder ||
            newSettings.preferredAudioDecoder != settings.preferredAudioDecoder ||
            newSettings.preferSoftwareAudio != settings.preferSoftwareAudio ||
            newSettings.audioPassthrough != settings.audioPassthrough ||
            // The upmix processor and tunnelingAllowed are chosen at build time:
            // toggling upmix alone (mode unchanged) must rebuild too.
            newSettings.stereoUpmix != settings.stereoUpmix ||
            newSettings.stereoUpmixMode != settings.stereoUpmixMode ||
            newSettings.volumeBoostDb != settings.volumeBoostDb ||
            newSettings.nightMode != settings.nightMode ||
            // Tunneling alone is a runtime track-selection parameter (applyPreferences):
            // toggling it reselections the decoders in place, no player rebuild.
            newSettings.videoTextureView != settings.videoTextureView ||
            // The subtitle clock is chosen when the media source is built: rebuild to apply it now.
            newSettings.syncDvbSubtitles != settings.syncDvbSubtitles ||
            newSettings.hlsAllAudio != settings.hlsAllAudio
        val prefsChanged = newSettings.tunneling != settings.tunneling ||
            newSettings.preferAac != settings.preferAac ||
            newSettings.preferredAudioLanguage != settings.preferredAudioLanguage ||
            newSettings.subtitlesForAll != settings.subtitlesForAll ||
            newSettings.preferredTextLanguage != settings.preferredTextLanguage ||
            newSettings.highestQuality != settings.highestQuality
        val subtitlesForAllChanged = newSettings.subtitlesForAll != settings.subtitlesForAll
        // The switch may arrive with the stored settings after the engine was built from the defaults:
        // restore its learned channels then, and whenever the viewer turns it on. Turning it off
        // clears them, so the whole route really is behind a setting that is off by default.
        if (newSettings.avs.forceNativeAvs2 != settings.avs.forceNativeAvs2) {
            media3AfterNativeKeys.clear()
            nativeLiveChannels.clear()
            nativeChannels.clear()
            if (newSettings.avs.forceNativeAvs2) {
                nativeChannels.putAll(decodeLearnedNative(newSettings.avs.nativeAvs2Channels))
            }
        }
        // Global native toggled (or arriving with the stored settings): only
        // which route leads the next zap changes. The within-tune fallback
        // memory and proved-generic set clear so the new choice leads at
        // once; learned AVS2/AVS3 channels stay learned either way -- they
        // belong to the force switch's route as much as this one.
        if (newSettings.avs.globalNativeDecoding != settings.avs.globalNativeDecoding) {
            media3AfterNativeKeys.clear()
            nativeLiveChannels.clear()
        }
        if (!settingsSeen) {
            // The stored settings arriving after the engine was built from the defaults: restore what this
            // device learned (#170). A decoder mode that differs from the defaults is the stored choice,
            // not the viewer changing it now, so nothing is cleared.
            settingsSeen = true
            avoidedDecoders.addAll(newSettings.avoidedDecoders)
            tunnelingChannels.addAll(newSettings.tunnelingChannels)
            hlsReadStreamChannels.addAll(newSettings.hlsReadStreamChannels)
            routeVerdicts = RouteVerdicts(
                success = routeVerdicts.success + decodeLearnedRoutes(newSettings.learnedRoutes),
                failed = routeVerdicts.failed + decodeFailedRoutes(newSettings.learnedRoutes),
            )
        } else if (newSettings.decoderMode != settings.decoderMode) {
            softwareVideo = false; decoderInitSoftwareEscape = false; avoidedDecoders.clear(); decodersNoted.clear(); tunnelingChannels.clear(); tunnelingForced = false
            // A new decoder choice gives the hardware another chance; the cleared sets are saved too,
            // or the restore above would bring them back at the next start.
            persistLearned()
            TvAvs.clearSoftwareForced()
            nativeChannels.clear()
            mStarNativeChannels.clear()
            nativeTriedKeys.clear()
            nativeUnavailable.clear()
            media3AfterNativeKeys.clear()
            nativeRouteGate.clearAll()
            persistNativeAvs2()
        }
        audioOffsetUs = newSettings.audioOffsetMs * 1_000L
        if (newSettings.subtitleOffsetMs != settings.subtitleOffsetMs) subtitleOffsetUs = newSettings.subtitleOffsetMs * 1_000L
        watchdog.bufferingLimitMs = newSettings.stuckRestartSec * 1_000L
        rearSpeakerPercent = newSettings.rearSpeakerPercent
        settings = newSettings
        player.videoChangeFrameRateStrategy = frameRateStrategy(newSettings)
        if (!needsRebuild) {
            // Keeps this channel's own picks: a subtitle chosen "for all channels" reset its sound track to the first (GitHub #137).
            if (prefsChanged) applyPreferences(newSettings, keepOverrides = true, textDefaultChanged = subtitlesForAllChanged)
            return
        }
        if (nativeActive) {
            // Settings that rebuild Media3 do not disturb a picture the system
            // player is showing, unless the new decoder choice forbids it.
            if (newSettings.tvDecoderMode == DecoderMode.SOFTWARE || newSettings.tvDecoderMode == DecoderMode.EXTERNAL) {
                stopNative()
            } else return
        }
        player.removeListener(listener)
        player.release()
        player = buildPlayer(newSettings)
        applyPreferences(newSettings)
        boundView?.player = player
        // A new player starts with no tracks listed: put the channel's own audio/subtitle picks back as they arrive.
        audioChecked = false
        surroundChecked = false
        subtitlesChecked = false
        tracksNoted = null
        audioUnsupportedNoted = null
        if (request != null) startCurrent(keepPlace = true)
    }

    override fun play(
        url: String, headers: Map<String, String>, userAgent: String, channelKey: String, startAtMs: Long, drm: DrmSpec?, manifestMime: String?,
        alternatives: List<String>, subtitle: ExternalSubtitle?, quick: Boolean,
    ) {
        main.removeCallbacks(retryRunnable)
        tuneGeneration++
        bufferJob?.cancel(); bufferJob = null
        nativeNoPictureRetries = 0
        nativeSilentRounds = 0
        pendingNativeKind = null
        pendingNativeGeneric = false
        nativeMulticastProxyFallbackPending = false
        directNativeGuardKey = null
        main.removeCallbacks(nativeSilentRetry)
        // Zap hand-over: park the system player (instance + surface kept,
        // old tune cancelled at once) instead of releasing it and handing
        // the surface to Media3 only for startNative to grab it back --
        // that round trip is the slow, black-prone part of a switch. If
        // this channel takes the Media3 route instead, startCurrent parks
        // the instance detached and rebinds the view; the next native zap
        // reuses the same MediaPlayer either way.
        stopCodecFallback()
        if (nativeActive) {
            nativePlayer?.park()
            nativeKind = null
        } else {
            parkNative()
        }
        if (parseMulticast(url) == null) multicastProxy.stop()
        if (channelKey !in scrambleFilteredKeys) scrambleProxy.stop()
        // A new channel: forget the last one's SEI-detected HDR kind (HDR10+/Vivid).
        TvHdr.clearDetected()
        // Reports 327, 336: viewers left channels that never started before the 20 s check, so the log never said which
        // decoder held them. Now a channel left loading after 3 s or more notes how far each decoder got.
        val waited = SystemClock.elapsedRealtime() - requestedAtMs
        if (request?.played == false && player.playbackState == Player.STATE_BUFFERING && waited >= 3_000) {
            app.tiviate.data.EventLog.note("Player", "Left after ${waited / 1000} s without starting (${player.totalBufferedDuration} ms loaded); ${decoderCounts(player)}")
        }
        requestedAtMs = SystemClock.elapsedRealtime()
        startupMetrics.begin(requestedAtMs)
        // Background guide downloads hold new starts until this tune pictures (PlaybackGate).
        app.tiviate.data.PlaybackGate.tuningStarted()
        fallbackBudget.reset(requestedAtMs)
        silentBudget.reset()
        tuneMs = null
        videoDecoderName = null; videoDecoderKind = null; audioDecoderName = null
        plutoSid = java.util.UUID.randomUUID().toString()
        // Straight to the verified combination: when this channel pictured on another
        // link form and an alternative carries that form, it leads (the channel's own
        // link stays as the next alternative). Same-form alternatives keep their order,
        // DASH/DRM/VOD/archive are never reordered.
        val successRoute = routeVerdicts.success[channelKey]
        val failedRoute = routeVerdicts.failed[channelKey]
        val reorderable = drm == null && archiveSpan == null &&
            !channelKey.startsWith(VOD_KEY) && !StreamType.isDash(url, null, manifestMime)
        val orderedAlternatives = if (reorderable && (successRoute != null || failedRoute != null))
            alternatives.sortedBy { routeScore(linkForm(it), successRoute, failedRoute) } else alternatives
        // Direct to the better verdict: a pictured form leads, a dead own
        // form is demoted behind any neutral/pictured alternative.
        val directUrl = orderedAlternatives.firstOrNull()?.takeIf {
            reorderable && workingUrl[channelKey] == null &&
                routeScore(linkForm(it), successRoute, failedRoute) <
                routeScore(linkForm(url), successRoute, failedRoute)
        }
        request = Request(
            directUrl ?: workingUrl[channelKey]?.takeIf { StreamFallback.otherFormat(it) == url } ?: url, headers, userAgent, channelKey,
            originalUrl = url, startAtMs = startAtMs, drm = drm, manifestMime = manifestMime,
            alternatives = if (directUrl != null) listOf(url) + orderedAlternatives.drop(1) else orderedAlternatives,
            subtitle = subtitle,
            // A channel that only played at a DRM retry stage goes straight there next tune
            // instead of failing through the earlier stages again (this run of the app).
            drmRetries = if (drm == null) 0 else drmStages[channelKey] ?: 0,
        )
        reconnector.reset()
        reconnector.quick = quick
        pausedAtMs = null
        rewound = false
        archiveOffsetMs = 0
        archiveUnseekable = false
        archiveGrowing = false
        main.removeCallbacks(reopenRunnable)
        reopenAt = null
        surroundChecked = false
        audioChecked = false
        subtitlesChecked = false
        tracksNoted = null
        audioUnsupportedNoted = null
        decodersNoted.clear()
        stallNoted = false
        droppedFrames = 0
        frameRateMeter.reset()
        tunnelledRate.reset()
        if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f) // a film's speed never carries over
        if (speedChanged) { speedChanged = false; rebuildBeforeStart = true } // the viewer's sound and tunnelling again
        // The video decoder this channel needed (the device's or the software one): a new player when it differs.
        val wantSoftware = channelKey in softwareVideoChannels
        if (wantSoftware != softwareVideo) { softwareVideo = wantSoftware; rebuildBeforeStart = true }
        // The init-failure software escape was for the last channel only: hardware first again.
        if (decoderInitSoftwareEscape) { decoderInitSoftwareEscape = false; rebuildBeforeStart = true }
        // A DASH channel never inherits learned tunneling (see StreamType.isDash): channels
        // learned while the 1080-line rule tunnelled every 1080p50 MPD play as before again.
        // Tunneling itself is applied as a track-selection parameter below, before prepare:
        // crossing between tunnelled/plain and DASH/other channels no longer rebuilds the
        // player (release + surface rebind) on every such zap.
        tunnelingForced = channelKey in tunnelingChannels && !isDashRequest(request)
        tunnelingLearnedAtStart = tunnelingForced
        val enableAudio = soundOff
        soundOff = false
        applyPreferences(settings, enableAudio = enableAudio) // a new channel starts from the "for all channels" choices
        audioGuardSignature = null
        failedAudioSignatures.clear()
        droppedWatch.reset()
        lowRateWatch.reset()
        scanVote.reset()
        scanActed = ScanType.UNKNOWN
        scanNotedKey = null
        lastScan = ScanType.UNKNOWN
        silentAudioWatch.reset()
        interlacedTriedKey = null
        // avs4kTriedKeys deliberately survives a channel change (A->B->A).
        _state.value = PlaybackState(channelKey = channelKey, isBuffering = true)
        // Global native decoding (DIYP mode, TV private default on, box/
        // phone default off) leads when on: every eligible live zap goes
        // straight to the system player whatever the codec, no Media3
        // identification first; failure falls back to Media3 silently and
        // is not bounced back within the tune. With it off, check the
        // codec first (owner, 27 Dec): only a channel already learned
        // AVS2/AVS3 (or proved native / raw multicast) goes straight to
        // the system player (the firmware's private decoder, TCL/MStar);
        // everything else -- ordinary m3u8, MPD, any unknown codec --
        // starts in Media3 (the public library) at once, with no native
        // probe spinning in front of it (that probe was the 4-8 spinner
        // turns on m3u8). Media3 demux identifies the codec as it reads:
        // AVS2/AVS3 then cut over to the private route in
        // onTracksChanged / the unsupported-track fallback, silently,
        // never through an error card. DASH/DRM/archive/VOD/external
        // subtitle/live-rewind/software/external modes keep their settled
        // Media3 route throughout, whichever switch is on.
        val learned = request?.let { directNativeKind(channelKey, it.url, it.alternatives) }
        val genericReason = if (learned == null) request?.let { directGenericNativeReason(it, zap = true) } else null
        if (learned != null || genericReason != null) directNativeGuardKey = channelKey
        val startedNative = when {
            learned != null ->
                startNative(learned, "learned/whitelisted AVS channel; system player before demux", force = true)
            genericReason != null -> startNative(null, genericReason, force = true)
            else -> false
        }
        if (!startedNative) startCurrent()
    }

    /** A film keeps its place when reconnecting or resuming after a long pause. */
    private fun isFilm(): Boolean = request?.film == true || archiveSpan != null

    /** The playing link is DASH/MPD: previous behaviour, no forced tunneling or decoder avoidance. */
    private fun isDashRequest(r: Request? = request): Boolean =
        r != null && StreamType.isDash(r.url, r.forcedMime, r.manifestMime)

    /**
     * The current request may take the system-player route for MStar AVS2:
     * TV build and a decoder mode that did not forbid the chip or demand
     * another player, and no DRM/DASH/archive/external subtitle: the
     * system player cannot play MPD/Widevine, so those keep their settled
     * Media3 route. Multicast counts: startNative
     * rewrites it through the local proxy and re-checks eligibility with
     * the rewritten URL. Amlogic/N1 requests are untouched by this gate --
     * it only ever refuses an MStar AVS2 component (see TvAvs).
     */
    private fun mStarAvs2NativeRoute(s: AppSettings = settings): Boolean {
        val r = request ?: return false
        return BuildConfig.FORM_FACTOR == "tv" &&
            s.tvDecoderMode != DecoderMode.SOFTWARE && s.tvDecoderMode != DecoderMode.EXTERNAL &&
            r.drm == null && !isDashRequest(r) &&
            archiveSpan == null && r.subtitle == null &&
            nativeAvsUrlOk(r.url, hasUdpProxy = true)
    }

    /**
     * An AVS2 picture that must go straight to the system player: the MStar
     * component whose HAL crashes mediaserver, or -- with the
     * "Force system player for AVS2" switch on -- any identified AVS2 picture,
     * even when the firmware registered no AVS2 MediaCodec component at all.
     * The same gate (TV build, decoder mode, DASH/DRM/archive/subtitle, link
     * shape) applies to both, so the switch never widens an unsupported route.
     */
    private fun avs2NativeFirst(kind: TvAvs.Kind?): Boolean {
        if (kind != TvAvs.Kind.AVS2 || !mStarAvs2NativeRoute()) return false
        // The private route already failed this tune and Media3 took over:
        // demux identifying AVS2 again must not bounce it back -- unless it
        // is the MStar component, whose MediaCodec HAL crashes mediaserver:
        // safety wins over the no-bounce memory, back to the system player.
        if (request?.channelKey?.let { it in media3AfterNativeKeys } == true &&
            !TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind))
        ) return false
        // Either independent switch leads identified AVS2 native: the force
        // switch, or global native decoding with the force switch off.
        val forced = forceNativeAvs2(
            settings, kind, BuildConfig.FORM_FACTOR == "tv", settings.tvDecoderMode,
            hasDrm = request?.drm != null, isDash = isDashRequest(), isArchive = archiveSpan != null,
            hasExternalSubtitle = request?.subtitle != null, url = request?.url.orEmpty(),
            hasUdpProxy = true,
        ) || globalNativeAvs2(
            settings, avs2Route(BuildConfig.AVS2_ROUTE), kind, BuildConfig.FORM_FACTOR == "tv",
            settings.tvDecoderMode, hasDrm = request?.drm != null, isDash = isDashRequest(),
            isArchive = archiveSpan != null, hasExternalSubtitle = request?.subtitle != null,
            url = request?.url.orEmpty(), hasUdpProxy = true,
        )
        // Three builds: phone no AVS2, TV private route first, box public
        // library (Media3 + chip decoder) first with the system player as
        // the unsupported/failed fallback (nativeFallback callers) -- the
        // MStar HAL-crash guard leads on both AVS2 builds.
        return avs2SystemPlayerFirst(
            avs2Route(BuildConfig.AVS2_ROUTE), forced,
            TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)),
        )
    }

    /**
     * Demux identified this kind: does it cut to the system player now?
     * AVS2 keeps its settled rule (MStar safety in every AVS2 build, TV
     * private-first, box public-first). AVS3 cuts over only on the TV
     * private route with the switch on -- the box keeps Media3 + chip
     * decoder first and reaches the system player through the
     * unsupported-track fallback; the phone has no AVS2 route and keeps
     * its settled AVS3 handling. Non-AVS kinds never cut over.
     */
    private fun avsNativeFirst(kind: TvAvs.Kind?): Boolean = when (kind) {
        TvAvs.Kind.AVS2 -> avs2NativeFirst(kind)
        TvAvs.Kind.AVS3 -> (BuildConfig.AVS2_ROUTE == "private" && nativeLiveFirst(
            settings, kind, BuildConfig.FORM_FACTOR == "tv", settings.tvDecoderMode,
            isLive = archiveSpan == null && request?.channelKey?.startsWith(VOD_KEY) != true,
            hasDrm = request?.drm != null, isDash = isDashRequest(),
            hasExternalSubtitle = request?.subtitle != null, url = request?.url.orEmpty(),
            hasUdpProxy = true,
        ) || globalNativeLiveFirst(
            // Global native on (box opted in included) also cuts identified
            // AVS3 over, force switch off notwithstanding; live-rewind and
            // the other settled gates still keep Media3.
            settings, avs2Route(BuildConfig.AVS2_ROUTE), BuildConfig.FORM_FACTOR == "tv",
            settings.tvDecoderMode,
            isLive = archiveSpan == null && request?.channelKey?.startsWith(VOD_KEY) != true,
            hasDrm = request?.drm != null, isDash = isDashRequest(),
            hasExternalSubtitle = request?.subtitle != null, url = request?.url.orEmpty(),
            hasUdpProxy = true, liveRewind = settings.liveRewind,
        )) && request?.channelKey?.let { it !in media3AfterNativeKeys } == true
        else -> false
    }

    /** Force the system player for an MStar AVS2 picture (or the switch's AVS2); false keeps the ordinary path. */
    private fun forceMStarAvs2Native(format: Format?, reason: String): Boolean {
        val kind = TvAvs.kindForFormat(format?.label, format?.sampleMimeType, format?.codecs) ?: return false
        if (!avs2NativeFirst(kind)) return false
        return startNative(kind, reason, force = true)
    }

    private fun startCurrent(keepPlace: Boolean = false) {
        val r = request ?: return
        // The system player owns the picture: a stale reconnect/reconfigure
        // must not restart Media3 over it (or into the MStar AVS2 HAL).
        if (nativeActive) return
        // A channel already proved native-only goes straight there on every
        // (re)start, before Media3 demux -- and a channel the system player
        // proved it cannot show (incl. SERVER_DIED) fails fast instead of
        // re-entering either route. "Try again" clears unavailable first.
        // play() already ran this tune's direct attempt and it refused:
        // do not run the same native trial again on the way to Media3.
        // The guard is spent here, so a later reconnect directs again.
        val directGuarded = directNativeGuardKey == r.channelKey
        if (directGuarded) directNativeGuardKey = null
        val learnedNative = if (directGuarded) null else directNativeKind(r.channelKey, r.url, r.alternatives)
        if (learnedNative != null &&
            startNative(learnedNative, "learned/whitelisted AVS channel; system player before Media3 demux", force = true)
        ) return
        val unavailableNative = nativeUnavailable[r.channelKey]
        if (unavailableNative != null &&
            TvAvs.mStarAvs2NativeOnly(unavailableNative, TvAvs.selectedDecoderName(unavailableNative))
        ) {
            // MStar AVS2 the system player proved it cannot show: Media3 must
            // never open it (HAL crash), so keep silently re-trying the
            // private route instead of flashing the error card on zap.
            scheduleSilentNativeRetry(unavailableNative, "system player cannot show this channel yet", delayMs = 2_000L)
            return
        }
        // Proved-native / raw-multicast live channel (codec unknown):
        // straight to the system player on a reconnect or Try again too.
        val genericReason = if (directGuarded) null else directGenericNativeReason(r)
        if (genericReason != null && startNative(null, genericReason, force = true)) return
        parkNative()
        allAudioPath = false // set again below, once the source is built
        if (rebuildBeforeStart) {
            rebuildBeforeStart = false
            player.removeListener(listener)
            player.release()
            player = buildPlayer(settings)
            applyPreferences(settings)
            boundView?.player = player
        }
        // An archive that can't seek would start over (Media3 plays such a stream from its start): it reopens at its place.
        if (keepPlace && archiveUnseekable && player.playbackState != Player.STATE_ENDED) {
            archiveLinkAt(r, archiveOffsetMs + player.currentPosition)?.let { request = it; return startCurrent() }
        }
        handingOver = false
        // A film reconnecting mid-way carries on where it was (at its end it starts again, as before).
        val place = if (keepPlace && isFilm() && player.playbackState != Player.STATE_ENDED) player.currentPosition
            else r.startAtMs.takeIf { it > 0 && !r.played }
                // An archive starts at the programme's start: some servers hand it as a list the player reads as live, whose
                // default place is its live end, "now" (GitHub #16, EDEM). 1 ms, not 0: Media3 reads a start of 0 as "no start given".
                ?: 1L.takeIf { archiveSpan != null }
        // (A reconnecting archive stays where it was too: starting over would replay what was seen.)
        startCount++
        main.removeCallbacks(retryRunnable)
        reconnector.onStarted()
        frozenPicture.reset()
        outOfOrder.reset()
        // A player-side client: same pool as the app's, plus the catch-up end tag (see SealCatchupInterceptor).
        // Live (not DASH/DRM/archive/VOD, whose settled waits stay): a dead or stalled
        // server must fail in seconds, not stack the shared 8 s connect + 20 s read
        // waits under Media3's retries and the engine's reconnects (ten-plus spinner
        // turns). Read timeout is inactivity between bytes, so a flowing stream --
        // however slow -- is untouched; only a silent one is cut at 10 s.
        val liveFastFail = r.drm == null && !isDashRequest(r) && archiveSpan == null && !r.channelKey.startsWith(VOD_KEY)
        // This link is HLS (by extension/stated type, as the item below decides):
        // the live-HLS-only fast paths key off it, never off a guess.
        val hlsLink = StreamType.resolveMime(r.url, r.forcedMime, r.manifestMime, BuildConfig.FORM_FACTOR == "tv") ==
            androidx.media3.common.MimeTypes.APPLICATION_M3U8
        val streamHttp = http.newBuilder()
            .apply {
                if (liveFastFail) {
                    connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    // All live formats on their own pool (see liveHlsPool): HLS
                    // playlist/segment connections, and a TS/FLV dispatcher's
                    // redirect/retry connection to the same host, survive
                    // EPG/logo traffic between zaps instead of paying a fresh
                    // TCP/TLS handshake before the first stream byte.
                    // Synchronous Media3 loads never counted against the shared
                    // dispatcher's per-host cap, so no dispatcher change helps.
                    connectionPool(liveHlsPool)
                    // A trickling manifest never trips the read timeout: bound the
                    // manifest call itself (12 s). No blanket callTimeout -- a
                    // progressive TS/FLV stream is one long call.
                    addInterceptor(app.tiviate.data.sync.HttpClients.manifestCallTimeout())
                } else if (r.drm == null) {
                    // Non-DRM DASH/VOD/archive on the same playback pool:
                    // manifest/init/segment and Range-reopen connections
                    // survive EPG/logo traffic and a zap away and back,
                    // instead of a fresh TCP/TLS handshake in front of the
                    // first byte. Nothing else changes -- DASH keeps its
                    // timeouts, load retries, live offset and quality
                    // exactly (the N1 MPD boundary), and DRM keeps the
                    // shared pool untouched.
                    connectionPool(liveHlsPool)
                }
            }
            .addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // Remember where redirects actually landed: neighbour warm-up then
                // preconnects the real CDN endpoint, not the playlist's raw host.
                if (response.isSuccessful) {
                    val u = response.request.url
                    finalEndpoint = u.host to u.port
                }
                response
            }
            .addInterceptor(SealCatchupInterceptor()).addInterceptor(ManifestTokenInterceptor()).build()
        val network = OkHttpDataSource.Factory(streamHttp)
            .setUserAgent(r.userAgent)
            .setDefaultRequestProperties(r.headers)
        // Links go over the network; recordings (file://) and picked files (content://) are read locally, recordings on the
        // network folder (smb://) from there.
        // Stalker portal channels are stored as stalker:// links: each tune (and reconnect) asks the portal for a fresh
        // one; an extractor reopen past 0 (MP4 moov / MKV cues seek) reuses this tune's link (StalkerLinks.resolveForOpen).
        val dataSource = androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context) { SmbOrOther(network.createDataSource()) { app.tiviate.data.record.NasConfig.from(settings) } }) { spec ->
            val proxied = playableUrl(spec.uri.toString())
            if (proxied != spec.uri.toString()) spec.withUri(android.net.Uri.parse(proxied))
            else if (spec.uri.scheme != app.tiviate.data.stalker.StalkerLinks.SCHEME) {
                val own = withOwnPlutoSession(spec.uri.toString(), plutoSid)
                if (own == spec.uri.toString()) spec else spec.withUri(android.net.Uri.parse(own))
            }
            else spec.withUri(android.net.Uri.parse(app.tiviate.data.stalker.StalkerLinks.resolveForOpen(spec.uri.toString(), spec.position) ?: throw java.io.IOException("The portal gave no link for this channel")))
                .withAdditionalHeaders(app.tiviate.data.stalker.StalkerLinks.headersCached(spec.uri.toString()))
        }
        // Rewind live TV: an ordinary live link plays from the buffer once it has a few seconds (else as usual).
        val tv = BuildConfig.FORM_FACTOR == "tv"
        val local = if (bufferable(r)) bufferedLocal?.takeIf { bufferedLink == r.url && liveBuffer?.alive == true } ?: run { startBuffer(r); return } else null
        // What plays now isn't buffered (an archive, a film, DRM): the buffer of the channel before it lets go of its connection.
        if (local == null) dropBuffer()
        // Live HLS direct (not the rewind buffer's local list, not DRM/archive/
        // VOD/DASH): start nearer the live edge and picture on less buffered
        // media, as the players that start in 1-2 spinner turns do. Media3's
        // default target offset is 3x the playlist target duration (18 s on a
        // 6 s-segment proxy list, 30 s on 10 s segments), snapped back to a
        // segment start: the first segment fetched is then an old one a local
        // proxy may no longer hold hot, and the picture sits that far behind
        // live. 6 s lands on the last segment (6/10 s lists) or the one before
        // (4 s lists; 2 s lists unchanged), still a full segment of cushion
        // ahead once it downloads. Speed stays pinned at 1x, so nothing
        // chases the edge afterwards.
        val hlsLive = liveFastFail && local == null && hlsLink
        // The 400/800 ms start/resume thresholds are not HLS-specific: a paced
        // live TS/FLV/RTSP stream (or RTP/UDP through the local proxy) delivers
        // media in real time, so the preset's 800/1500 ms Medium threshold was
        // literal spinner on every zap, exactly as on HLS. Same gate as the
        // other live fast paths (no DASH/DRM/archive/VOD, not the rewind
        // buffer's local list). Large/Very large stay untouched inside
        // hlsFastStartThresholds.
        val liveFastStart = liveFastFail && local == null && StreamType.lengthIsMadeUp(r.url)
        // The same thresholds for a film/archive/file container (Xtream VOD
        // .mp4/.mkv/.webm, catch-up, a local or SMB recording): the preset's
        // 800/1500 ms Medium gate is spinner in front of a file whose first
        // bytes are already arriving, and on a paced archive it is literal
        // waiting. DASH keeps the preset exactly (live offset, quality and
        // recovery are the settled N1 MPD behaviour) and DRM likewise.
        val fileFastStart = r.drm == null && !isDashRequest(r) && local == null &&
            (archiveSpan != null || r.channelKey.startsWith(VOD_KEY) ||
                StreamType.isFileContainer(r.url) || StreamType.isLocalLink(r.url))
        val fastThresholds = if (liveFastStart || fileFastStart) hlsFastStartThresholds(settings.bufferPreset) else 0 to 0
        hlsFastStartMs = fastThresholds.first
        hlsFastRestartMs = fastThresholds.second
        val item = MediaItem.Builder()
            .setUri(local ?: r.url)
            .setMimeType(if (local != null) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else StreamType.resolveMime(r.url, r.forcedMime, r.manifestMime, tv))
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f)
                    .apply { if (hlsLive) setTargetOffsetMs(HLS_LIVE_TARGET_OFFSET_MS) }.build(),
            )
            .apply {
                r.subtitle?.let { s ->
                    val mime = if (s.path.endsWith(".vtt", ignoreCase = true)) androidx.media3.common.MimeTypes.TEXT_VTT else androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                    setSubtitleConfigurations(
                        listOf(
                            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(java.io.File(s.path)))
                                .setMimeType(mime).setLanguage(s.language).setLabel(s.label).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build(),
                        ),
                    )
                }
            }
            .build()
        val live = archiveSpan == null && !r.channelKey.startsWith(VOD_KEY) && StreamType.lengthIsMadeUp(r.url)
        // Beta setting (Settings → Playback): off keeps main's extractors exactly; on adds the subtitle clock guard (SubtitleClock.kt).
        // The TV build always reads TS through that factory too, for AVS+/AVS2/AVS3 pictures the
        // box decodes itself (TvAvs.kt), and FLV through its own extractor (TvFlvExtractor.kt).
        val syncSubtitleClock = settings.syncDvbSubtitles
        // Phone and TV alike: TS AVS+/AVS2/AVS3, DRA and AV3A tracks are read for the
        // device's own decoder (or the AVS+/DRA software fallback), and FLV through the
        // extractor that knows HEVC/AV1/VVC/AVS tags. The phone build previously dropped
        // those TS tracks and read FLV as H.264/AAC only.
        val extractors = FlvFixingExtractors(
            SubtitleClockExtractorsFactory(EXTRACTORS, TS_PAYLOAD_READER_FLAGS, TS_SUBTITLE_FORMATS, tvAvs = true, guardSubtitles = syncSubtitleClock),
            tv = true,
        )
        val factory = DefaultMediaSourceFactory(if (live) androidx.media3.datasource.DataSource.Factory { LengthUnknown(dataSource.createDataSource()) } else dataSource, extractors)
        // Live HLS/TS/FLV: one load retry, not Media3's three -- the engine's own
        // reconnect (and budgeted format/other-link fallbacks) is the next step
        // anyway, so further silent retries only stack read-timeouts of spinner.
        // DASH/DRM keep Media3's default policy exactly (the factory also builds plain DASH).
        if (liveFastFail) factory.setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(1))
        r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network, r.drmRetries); factory.setDrmSessionManagerProvider { manager } }
        // A kind of link this build has no player part for (rtsp://, Smooth Streaming): the error card, not a crash (report #132).
        val isHls = item.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8
        val isDash = item.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_MPD
        // Reports 278, 279, 330 (setting, off by default): a live HLS channel read as one TS stream, so every sound PID is a track.
        // Not archives, films, DRM or the rewind buffer; a link that failed so before it played goes back to the HLS player.
        allAudioPath = settings.hlsAllAudio && isHls && live && local == null && r.drm == null && r.channelKey !in allAudioFailed
        val rawSource = try {
            if (isDash && r.subtitle == null && !r.triedPlainDash) {
                // Phone and TV: a manifest with raw "&" in its URLs (not "&amp;") is repaired and read
                // anyway instead of failing as Manifest Malformed (TvDashManifest.kt). Everything else
                // is the previous DASH path exactly as DefaultMediaSourceFactory built it: the same
                // data source and the same segment extractors (TS flags, subtitle formats, AVS/FLV
                // routing). DashMediaSource.Factory(dataSource) alone silently swapped in a plain
                // DefaultExtractorsFactory for the segments, and some MPDs then would not play or
                // lost their sound. DRM keeps the same session manager the default factory would use.
                val dashDataSource =
                    if (live) androidx.media3.datasource.DataSource.Factory { LengthUnknown(dataSource.createDataSource()) } else dataSource
                androidx.media3.exoplayer.dash.DashMediaSource.Factory(
                    androidx.media3.exoplayer.dash.DefaultDashChunkSource.Factory(androidx.media3.exoplayer.source.chunk.BundledChunkExtractor.Factory(), dashDataSource, 5),
                    dashDataSource,
                ).setManifestParser(TvDashManifestParser())
                    .apply { r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network, r.drmRetries); setDrmSessionManagerProvider { manager } } }
                    .createMediaSource(item)
            } else if (allAudioPath) {
                androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory({ HlsAsTsDataSource(dataSource.createDataSource()) }, extractors)
                    .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(1))
                    .createMediaSource(item.buildUpon().setMimeType(MimeTypes.VIDEO_MP2T).build())
            } else if ((hlsReadStream == r.url || r.channelKey in hlsReadStreamChannels) && isHls && (r.drm == null || r.subtitle == null)) {
                // Second try without trusting the playlist's CODECS; the subtitle clock guard when the setting is on.
                // DRM (e.g. SAMPLE-AES) keeps its session manager on this factory too.
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource).setAllowChunklessPreparation(false)
                    .apply { if (hlsLive && (tv || settings.highestQuality)) setPlaylistTrackerFactory(HighestPrimaryPlaylistTrackerFactory) }
                    .apply { if (r.drm == null) setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(if (liveFastFail) 1 else 2)) }
                    .setExtractorFactory(SubtitleClockHlsExtractorFactory(ignorePlaylistCodecs = true, tvAvs = true, guardSubtitles = syncSubtitleClock))
                    .apply { r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network, r.drmRetries); setDrmSessionManagerProvider { manager } } }
                    .createMediaSource(item)
            } else if (isHls && (r.drm == null || r.subtitle == null)) {
                // HLS segments get the subtitle clock guard (see SubtitleClock.kt) and AVS
                // pictures for the device's decoder, phone and TV. DRM channels (Widevine,
                // ClearKey, SAMPLE-AES…) take this factory too, with their session manager,
                // instead of losing the extractor factory on the default path.
                // Chunkless preparation explicit (Media3's default since 1.0):
                // with CODECS in the master list, tracks are known from the list
                // and the first segment download overlaps decoder init instead
                // of waiting behind a preparation chunk. A list without usable
                // CODECS still falls back to reading the segment, as before.
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource)
                    .setAllowChunklessPreparation(true)
                    .apply { if (hlsLive && (tv || settings.highestQuality)) setPlaylistTrackerFactory(HighestPrimaryPlaylistTrackerFactory) }
                    .apply { if (r.drm == null) setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(if (liveFastFail) 1 else 2)) }
                    .setExtractorFactory(SubtitleClockHlsExtractorFactory(tvAvs = true, guardSubtitles = syncSubtitleClock))
                    .apply { r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network, r.drmRetries); setDrmSessionManagerProvider { manager } } }
                    .createMediaSource(item)
            } else if (liveFastFail && r.subtitle == null && r.url.startsWith("rtsp://", ignoreCase = true)) {
                // Live RTSP explicitly, not DefaultMediaSourceFactory's reflective
                // default: that waits DEFAULT_TIMEOUT_MS (8 s) of UDP silence
                // before retrying RTP-over-TCP, so an rtsp link behind NAT (UDP
                // blocked, the common provider case) spun 8 s before a byte.
                // 4 s halves that serial wait; the same timeout is also the
                // end-of-stream detector, and a live stream silent 4 s is
                // reconnected by the engine either way. UDP stays first (lower
                // latency when it works); archive/VOD RTSP keeps the default.
                androidx.media3.exoplayer.rtsp.RtspMediaSource.Factory()
                    .setTimeoutMs(RTSP_UDP_FALLBACK_TIMEOUT_MS)
                    .setUserAgent(r.userAgent)
                    .createMediaSource(item)
            } else factory.createMediaSource(item)
        } catch (e: IllegalStateException) {
            val kind = android.net.Uri.parse(r.url).scheme ?: "?"
            app.tiviate.data.EventLog.problem("Player", "No player for $kind links: ${e.cause?.message ?: e.message}")
            if (archiveSpan == null && !r.channelKey.startsWith(VOD_KEY) && settings.avs.forceNativeAvs2 &&
                BuildConfig.FORM_FACTOR == "tv"
            ) {
                // rtsp & friends: Media3 cannot even demux them, so codec-first has
                // nothing to check -- the system player is the only route and takes
                // the link now, not after a 1.5 s silent-retry delay that pictured
                // nothing. Refused there (eligibility), the honest card shows.
                media3AfterNativeKeys.remove(r.channelKey)
                if (!startNative(null, "Media3 has no player for $kind links; system player", force = true)) {
                    showIssue(PlaybackIssue.UNSUPPORTED_FORMAT, "$kind://")
                }
            } else showIssue(PlaybackIssue.UNSUPPORTED_FORMAT, "$kind://")
            return
        }
        val source = SubtitleOffsetMediaSource(rawSource) { subtitleOffsetUs }
        // No player.stop() before the new source: stop() reset every renderer (video and
        // audio decoders released, AudioTrack torn down) on every live zap, so the next
        // channel paid a full decoder re-init before its first frame. setMediaSource on
        // the playback thread releases the old source and its connection before the new
        // one is prepared -- the same serial order stop() gave, since stop() was only a
        // queued message too -- so a single-connection account still never sees two of
        // our streams overlap. DASH/DRM/archive/VOD never took the stop() and are unchanged.
        if (place != null) player.setMediaSource(source, place) else player.setMediaSource(source, /* resetPosition = */ true)
        player.prepare()
        startupMetrics.start(SystemClock.elapsedRealtime())
        if (pausedAtMs == null) player.play() else player.pause()
    }

    /** Live (not a film or an archive), a web link with no DRM or DASH, and not already found unbufferable. */
    private fun bufferable(r: Request): Boolean = settings.liveRewind && !isFilm() && r.drm == null && unbufferable != r.url &&
        !StreamType.isDash(r.url, r.forcedMime, r.manifestMime) && (r.url.startsWith("http://") || r.url.startsWith("https://")) &&
        UdpProxy.rewrite(r.url, settings.udpProxy) == r.url &&
        // The rewind buffer only understands HLS/MPEG-TS; a TV FLV link plays directly instead.
        !(StreamType.isFlvUrl(r.url) || r.forcedMime == StreamType.FLV_MIME)

    /** The rewind buffer stops downloading and forgets what it kept: one-connection accounts need the connection back. */
    private fun dropBuffer() {
        bufferJob?.cancel(); bufferJob = null
        if (bufferedLink == null && liveBuffer?.alive != true) return
        liveBuffer?.clear()
        bufferedLink = null
        bufferedLocal = null
    }

    private fun startBuffer(r: Request) {
        val window = settings.liveRewindMinutes * 60_000L
        val buffer = liveBuffer?.takeIf { it.windowMs == window } ?: LiveBuffer(java.io.File(context.cacheDir, "live"), http, window).also { liveBuffer?.clear(); liveBuffer = it }
        bufferedLink = r.url
        bufferedLocal = null
        bufferJob?.cancel()
        val generation = tuneGeneration
        bufferJob = bufferScope.launch {
            val local = buffer.start(r.url, r.userAgent, r.headers)
            // A newer tune (or stop) owns the player now -- even if it came
            // back to this same URL, this completion is the old tune's.
            if (generation != tuneGeneration) return@launch
            if (local == null) unbufferable = r.url else bufferedLocal = local
            startCurrent()
        }
    }

    /** When the current channel was asked for (elapsed realtime). */
    private var requestedAtMs = 0L

    /** The box's own sound decoder failed: FFmpeg's from now on, for this run of the app (GitHub #88). */
    private var softwareAudio = false

    /**
     * The box's hardware DRA decoder failed: libdra takes DRA from now on, for this run.
     * DRA-only, unlike [softwareAudio], so an AVS2+DRA channel cannot change the sound
     * route of every later channel (MPD included).
     */
    private var draSoftwareForced = false

    /** The box's own video decoder froze the picture: the software one from now on, for this run of the app (report #240). */
    private var softwareVideo = false

    /**
     * The hardware video decoder failed to initialise and no other hardware decoder exists
     * (Now News, Widevine DASH: a picture in the preview, then ERROR_CODE_DECODER_INIT_FAILED
     * and the "can't play" card). Software first for this channel only, even in the "always
     * native hardware" mode: a software picture beats no picture. Cleared on the next channel,
     * on "Try again", and when the viewer changes the decoder mode.
     */
    private var decoderInitSoftwareEscape = false

    /**
     * The channels that needed the software video decoder. GitHub #172: one stalled channel switched every channel to the
     * software decoder until Tiviate restarted, and a TV then played them all slowly and with greyish colours.
     */
    private val softwareVideoChannels = mutableSetOf<String>()

    /** The DRM retry stage each protected channel needed (see drmRetryStage), this run of the app. */
    private val drmStages = HashMap<String, Int>()
    private val frozenPicture = FrozenPictureWatch()

    /** When the current AVS picture started buffering with data but no frame out (tick watch). */
    private var avsStuckSinceMs = 0L
    private var avsStuckNotedKey: String? = null

    /** The video decoder gave its pictures out of order (1080i50 fields): next decoder, or tunneling. */
    private fun decoderOutOfOrder() =
        stutterFallback("pictures out of order", ScanEvidenceSource.OUT_OF_ORDER)

    /**
     * Force tunneling for this channel (chip deinterlaces and orders the pictures), learned
     * across restarts. False when tunneling is not allowed here. An AVS+ software forcing from
     * an earlier channel silently disables tunneling in the track selector; for a non-AVS
     * picture it is cleared, or the forced tunneling would never actually engage.
     */
    private fun forceTunneling(reason: String): Boolean {
        // DASH plays as before: never tunnelled by the 1080-line rule, stutter or frozen-picture
        // recovery, and never learned. (The viewer's own tunneling switch is untouched.)
        if (isDashRequest()) return false
        if (!settings.tunnelingAllowed) return false
        // AVS tunnels only when the selected component really declares
        // tunneled AVS playback (capability query, not picture size):
        // firmware without a tunneled AVS variant (E900V22C, TCL/MStar plain
        // video/avs2) must not be forced into tunneling by the 1080-line or
        // stutter rules -- the chip decoder deinterlaces on the plain
        // surface path instead.
        val avsVideo = player.videoFormat
        val avsKind = TvAvs.kindForFormat(avsVideo?.label, avsVideo?.sampleMimeType)
        if (avsKind != null && !TvAvs.avsTunnelingSupportedFor(avsKind)) return false
        val mime = player.videoFormat?.sampleMimeType
        if (TvAvs.anySoftwareForced() && TvAvs.kindForFormat(player.videoFormat?.label, mime) == null) {
            TvAvs.clearSoftwareForced()
        }
        tunnelingForced = true
        tunnelingLearnedAtStart = false // forced on evidence this tune, not inherited
        // A rescue on a proved-progressive channel that was unlearned this
        // run: it really needs the chip path, keep it for the rest of the run.
        if (lastScan == ScanType.PROGRESSIVE) {
            request?.channelKey?.takeIf { it in progressiveUnlearnedKeys }
                ?.let(progressiveTunnelingKeptKeys::add)
        }
        if (request?.channelKey?.let(tunnelingChannels::add) == true) persistLearned()
        app.tiviate.data.EventLog.note(
            "Player",
            "Stutter ($reason) on ${videoDecoderName ?: "?"}: tunneling for this channel " +
                "(chip deinterlaces); scan vote ${scanVote.describe(scanActed)}",
        )
        scanActed = ScanType.INTERLACED
        // In place, keeping the source, its buffer and the channel's track picks: the old
        // rebuild released the player and re-downloaded manifest and segment, so a channel
        // that had just pictured (1080-line rule) spun again before it settled tunnelled.
        applyPreferences(settings, keepOverrides = true)
        return true
    }

    /**
     * Interlaced stutter recovery, hardware first. Tunneling before avoiding any decoder:
     * avoiding the chip decoder is learned globally and used to leave later channels on a
     * software decoder (1080i slideshow, no hardware called). A software decoder found in
     * use goes straight back to the chip. Only stutter that survives tunneling tries the
     * next hardware decoder; software is substituted only when no hardware decoder exists.
     */
    /** Log the scan tally when it changes: verdict, confidence and evidence,
     *  Undetermined included, once per change rather than once per tick. */
    private fun noteScanVote() {
        val video = player.videoFormat
        val noted = "${request?.channelKey}|${scanVote.describe(scanActed)}|" +
            "${video?.width}x${video?.height}"
        if (noted == scanNotedKey) return
        scanNotedKey = noted
        app.tiviate.data.EventLog.note(
            "Player",
            "Scan vote: ${scanVote.describe(scanActed)} " +
                "(${video?.sampleMimeType} ${video?.width}x${video?.height} ${video?.frameRate}fps)",
        )
    }

    private fun stutterFallback(reason: String, source: ScanEvidenceSource? = null) {
        val name = videoDecoderName ?: return
        if (settings.preferSoftwareVideo) return
        // The rescue signal is a vote, not a verdict (idet-style): dropped
        // frames alone stay Undetermined and open no tunneling and avoid no
        // decoder -- network trouble looks the same, and each watch reports
        // once, so a second signal can still accumulate and cross the
        // threshold. DASH never votes and the phone build keeps its
        // upstream rescue: DASH dropped frames are the network
        // or an adaptive switch, and its path does not change. A proved-
        // progressive picture skips tunneling but may still avoid a bad
        // decoder below; stutter surviving tunneling likewise.
        val voteSource = source?.takeIf { BuildConfig.FORM_FACTOR == "tv" && !isDashRequest() }
        if (voteSource != null) {
            scanVote.add(voteSource, ScanType.INTERLACED)
            noteScanVote()
        }
        val verdict = scanVote.verdict(scanActed)
        val mayTunnel = voteSource == null || verdict == ScanType.INTERLACED
        val mime = player.videoFormat?.sampleMimeType
        val decoders = mime?.let {
            runCatching { MediaCodecUtil.getDecoderInfos(it, request?.drm != null, false) }.getOrDefault(emptyList())
        }.orEmpty()
        val currentHardware = decoders.firstOrNull { it.name == name }?.hardwareAccelerated
        val hardware = decoders.filter { it.hardwareAccelerated }
        // Slideshow on a software decoder while the chip has one: back to hardware at once,
        // tunneling for this channel, and un-avoid the chip decoders that led here.
        if ((softwareVideo || currentHardware == false) && hardware.isNotEmpty()) {
            softwareVideo = false
            request?.channelKey?.let(softwareVideoChannels::remove)
            if (avoidedDecoders.removeAll(hardware.map { it.name }.toSet())) persistLearned()
            app.tiviate.data.EventLog.note(
                "Player",
                "Stutter ($reason) on software decoder $name: back to hardware ${hardware.first().name} for this channel",
            )
            if (!mayTunnel || !forceTunneling(reason)) rebuildAndResume()
            return
        }
        // DASH dropped frames are the network/adaptive switch, not a decoder to avoid: avoiding
        // the chip decoder is learned globally and broke later MPDs. Previous behaviour: play on.
        if (isDashRequest()) return
        val effectiveTunneling = settings.useTunneling && !TvAvs.anySoftwareForced()
        if (!effectiveTunneling && mayTunnel && forceTunneling(reason)) return
        if (!effectiveTunneling && voteSource != null && verdict == ScanType.UNKNOWN) {
            app.tiviate.data.EventLog.note(
                "Player",
                "Stutter ($reason) on $name: scan undetermined, no tunneling yet; " +
                    "waiting for more evidence (${scanVote.describe(scanActed)})",
            )
            return
        }
        // Native hardware first: another chip decoder is preferred below, but
        // a software decoder stays available as the Media3 fallback.
        val alternatives = decoders.filter { it.name != name && it.name !in avoidedDecoders }.filter {
            when (settings.tvDecoderMode) {
                DecoderMode.SOFTWARE -> !it.hardwareAccelerated
                else -> true
            }
        }.sortedBy { !it.hardwareAccelerated }
        val hardwareAlternative = alternatives.firstOrNull { it.hardwareAccelerated }
        when {
            hardwareAlternative != null && avoidedDecoders.add(name) -> {
                persistLearned()
                app.tiviate.data.EventLog.note("Player", "Stutter ($reason) on $name: trying ${hardwareAlternative.name} from now on")
                rebuildAndResume()
            }
            // No other hardware decoder for this codec (or none at all): the
            // next decoder Media3 offers, software included. Tunneling was
            // already tried above, so this is the last route before giving up.
            alternatives.isNotEmpty() && avoidedDecoders.add(name) -> {
                persistLearned()
                app.tiviate.data.EventLog.note("Player", "Stutter ($reason) on $name: trying ${alternatives.first().name} from now on")
                rebuildAndResume()
            }
            else -> app.tiviate.data.EventLog.note("Player", "Stutter ($reason) on $name: no other hardware decoder and tunneling unavailable")
        }
    }

    /** For the log: how much each decoder took in and gave out, which shows which one a stall is in (report 318). */
    private fun decoderCounts(p: ExoPlayer): String {
        fun of(name: String, c: androidx.media3.exoplayer.DecoderCounters?) =
            c?.let { it.ensureUpdated(); "$name ${it.queuedInputBufferCount} in, ${it.renderedOutputBufferCount} out" } ?: "$name no decoder"
        return of("picture", p.videoDecoderCounters) + ", " + of("sound", p.audioDecoderCounters)
    }

    /** A software decoder exists for this picture codec; AVS usually has none, so "software from now on" would only hurt later channels. */
    private fun hasSoftwareVideo(mime: String?): Boolean = mime != null && runCatching {
        MediaCodecUtil.getDecoderInfos(mime, false, false)
    }.getOrDefault(emptyList()).any { !it.hardwareAccelerated }

    /**
     * Report 318 (Galaxy S25 Ultra, FHD channels with Dolby sound): "Stuck loading" with 13 s of the stream downloaded, so
     * it isn't the network: a decoder isn't taking the data. The one stuck gives way to the software one, for this run of
     * the app, as after a frozen picture or a failed sound decoder. False when nothing is left to try.
     */
    private fun stuckWithData(p: ExoPlayer): Boolean {
        val video = p.videoDecoderCounters?.also { it.ensureUpdated() }
        val pictureStuck = p.videoFormat != null && (video == null || video.renderedOutputBufferCount <= 1)
        // The picture waits for the sound's clock: one stuck in the device's Dolby decoder stops both, and kaczi99 found
        // "Prefer software video decoder" didn't help. Sound the device decodes itself, other than AAC, goes first.
        val ownSound = !softwareAudio && !settings.preferSoftwareAudio && p.audioFormat?.sampleMimeType in DEVICE_DECODED_SOUND
        // AVS picture stuck with data downloaded: the box decoder took the
        // stream and gave no pictures -- FFmpeg software, before blaming sound.
        // Tunneling does not gate this: a tunnelled decoder giving no picture
        // is exactly the stuck case, and the software renderer cannot tunnel.
        if (pictureStuck &&
            avsSoftwareFallback(p.videoFormat, "hardware decoder stuck with no pictures out")) return true
        // Chip first again: tunneling before a software video decoder (1080i slideshow).
        if (pictureStuck && !softwareVideo && !settings.preferSoftwareVideo && !tunnelingForced &&
            forceTunneling("stuck with the stream downloaded and no pictures out")) return true
        if (pictureStuck && nativeFallback(p.videoFormat, "hardware decoder stuck with no pictures out")) return true
        when {
            ownSound -> {
                softwareAudio = true
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded: Tiviate's own sound decoder (${p.audioFormat?.sampleMimeType}) from now on")
            }
            pictureStuck && !softwareVideo && !settings.preferSoftwareVideo && !settings.useTunneling &&
                settings.softwareFallbackAllowed &&
                (BuildConfig.FORM_FACTOR != "tv" || hasSoftwareVideo(p.videoFormat?.sampleMimeType)) -> {
                softwareVideo = true
                request?.channelKey?.let(softwareVideoChannels::add)
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded and no pictures out: software video decoder for this channel")
            }
            !softwareAudio && !settings.preferSoftwareAudio && p.audioFormat != null -> {
                softwareAudio = true
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded: Tiviate's own sound decoder (${p.audioFormat?.sampleMimeType}) from now on")
            }
            else -> return false
        }
        rebuildAndResume()
        return true
    }

    /**
     * Route an AVS kind to the FFmpeg software renderer after its hardware
     * decoder failed (open/configure error, or opened and produced no
     * picture), and rebuild. Media3's decoder fallback has already tried
     * every other decoder in the selector list by the time an error surfaces,
     * so this is not a retry of the same decoder. Applies in every TV decoder
     * mode except "always software" (already software) and external: the
     * default "always native hardware" is exactly where a registered-but-
     * broken box decoder used to reconnect into itself forever. False when
     * the format is not AVS, no software decoder is linked in, or the kind
     * is already on software (its failure is then the ordinary error path).
     */
    private fun avsSoftwareFallback(format: Format?, reason: String): Boolean {
        if (settings.tvDecoderMode == DecoderMode.SOFTWARE || settings.tvDecoderMode == DecoderMode.EXTERNAL) return false
        if (BuildConfig.FORM_FACTOR != "tv" && settings.alwaysExternalPlayer) return false
        val kind = TvAvs.kindForFormat(format?.label, format?.sampleMimeType, format?.codecs) ?: return false
        if (!TvAvsSoft.availableFor(kind)) {
            // AVS2/AVS3 (or AVS+ in a build without the FFmpeg prefix):
            // no software route; say so once in the event log.
            TvAvs.noteNoSoftwareFallback(kind, reason)
            return false
        }
        if (!TvAvs.forceSoftware(kind)) return false
        if (videoDecoderName?.let { avoidedDecoders.add(it) } == true) persistLearned()
        app.tiviate.data.EventLog.note(
            "Player",
            "${kind.label}: $reason (${videoDecoderName ?: "box decoder"}); FFmpeg software decoder from now on",
        )
        rebuildAndResume()
        return true
    }

    /**
     * Hand an AVS2/AVS3 picture Media3 cannot show to the system player
     * (TvNativePlayer.kt): the firmware's own route to the chip, as a native
     * player's "native" choice takes. Last resort only -- callers reach here
     * after hardware, tunneling and other decoders -- once per channel per
     * run, never for DASH/DRM/archives. False when not eligible or already
     * tried, so the ordinary error path still decides.
     */
    /** Configured udpxy wins; otherwise rtp/udp go through the built-in local multicast proxy. */
    private fun playableUrl(url: String): String {
        val external = UdpProxy.rewrite(url, settings.udpProxy)
        if (external != url) return external
        return multicastProxy.start(url) ?: url
    }

    private fun nativeFallback(format: Format?, reason: String): Boolean {
        if (nativeActive) return true
        val kind = TvAvs.kindForFormat(format?.label, format?.sampleMimeType, format?.codecs) ?: return false
        // Phone build carries no AVS2 at all (owner, 27 Dec): no renderer
        // claim above and no system-player fallback here.
        if (kind == TvAvs.Kind.AVS2 && BuildConfig.AVS2_ROUTE == "none") return false
        return startNative(kind, reason, force = false)
    }

    private fun startNative(
        kind: TvAvs.Kind?,
        reason: String,
        force: Boolean,
        urlOverride: String? = null,
        originalMulticastRetry: Boolean = false,
        httpFallbackRetry: Boolean = false,
    ): Boolean {
        val r = request ?: return false
        if (nativeActive) return true
        val label = kind?.label ?: "Live"
        // Rewrite first: eligibility follows the URL actually handed over.
        // A multicast link only counts as proxied when the rewrite really
        // produced an http:// URL (udpxy or the built-in local proxy);
        // if the proxy could not start, udp/rtp stays ineligible -- except
        // the deliberate raw-multicast attempt, which hands the original
        // rtp/udp link to the firmware player itself.
        //
        // MStar AVS2 behind an rtp2http unicast link is that deliberate
        // attempt, first: DIYP's native choice pictures the raw group on
        // TCL while the http unicast form comes up audio-only, so waiting
        // for a no-picture verdict on http only delays the route that
        // works. The http unicast stays as the one fallback if the group
        // itself fails. Every other native picture keeps http first with
        // the group as its no-picture retry.
        // Raw multicast on the direct route (TV private + switch, or the
        // MStar safety route in any AVS2 build): the group itself first,
        // no proxy joined in front of it -- the local proxy is only the
        // deferred fallback if the firmware player cannot take the group,
        // so a pictured channel never pays a second join. A configured
        // udpxy rewrite is just a URL and stays as the http fallback.
        // Every other native picture keeps the settled proxied-first
        // order (box fallback, switch-off fallback, scramble-filtered).
        val multicastDirectFirst = urlOverride == null && nativeIsRawMulticast(r.url) &&
            r.channelKey !in scrambleFilteredKeys &&
            (avs2SystemPlayerFirst(
                avs2Route(BuildConfig.AVS2_ROUTE), settings.avs.forceNativeAvs2,
                TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)),
            ) || (kind == null && settings.avs.globalNativeDecoding &&
                avs2Route(BuildConfig.AVS2_ROUTE) != Avs2Route.NONE))
        val externalProxy = if (multicastDirectFirst) {
            UdpProxy.rewrite(r.url, settings.udpProxy).takeIf { it != r.url }
        } else null
        val requestedUrl = urlOverride ?: if (multicastDirectFirst) {
            multicastProxy.stop() // leave any previous channel's group before joining this one natively
            r.url
        } else if (r.channelKey in scrambleFilteredKeys) {
            scrambleProxy.start(r.url, r.headers, r.userAgent) ?: playableUrl(r.url)
        } else playableUrl(r.url)
        val derived = if (urlOverride == null) originalMulticastFromRtp2Http(r.url) else null
        // Group first for MStar AVS2, and for any channel whose persisted
        // engine+line verdict pictured on the multicast form last time:
        // the learned line leads after a restart too, not only in-run.
        val multicastFirst = derived != null &&
            (TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)) ||
                // Global native on MStar firmware: unknown codec, but the
                // raw group is the form its private chain pictures first
                // (main's nativeLanMulticastFirst); http stays fallback.
                (kind == null && settings.avs.globalNativeDecoding &&
                    TvAvs.isMStarDecoder(TvAvs.selectedDecoderName(TvAvs.Kind.AVS2))) ||
                routeVerdicts.success[r.channelKey]?.let {
                    it.pictured && it.engine == RouteEngine.NATIVE && it.form == LinkForm.MULTICAST
                } == true)
        val attempts = if (multicastDirectFirst) {
            nativeMulticastAttempts(r.url, externalProxy, directFirst = true)
        } else nativeAttemptsPicturedFirst(
            nativeRtp2HttpAttempts(requestedUrl, derived, multicastFirst),
            if (urlOverride == null) nativePictureUrls[r.channelKey] else null,
        )
        val url = attempts.first()
        val proxied = requestedUrl != r.url && requestedUrl.startsWith("http", ignoreCase = true)
        val eligible = if (kind != null) nativeAvsEligible(
            kind, BuildConfig.FORM_FACTOR == "tv", settings.tvDecoderMode,
            hasDrm = r.drm != null, isDash = isDashRequest(r), isArchive = archiveSpan != null,
            hasExternalSubtitle = r.subtitle != null, url = url,
            hasUdpProxy = proxied || originalMulticastRetry || multicastFirst || nativeIsRawMulticast(url),
        ) else BuildConfig.FORM_FACTOR == "tv" && archiveSpan == null &&
            !r.channelKey.startsWith(VOD_KEY) && nativeLiveEligible(
                settings.tvDecoderMode,
                hasDrm = r.drm != null, isDash = isDashRequest(r),
                hasExternalSubtitle = r.subtitle != null, url = url,
                hasUdpProxy = proxied || originalMulticastRetry || multicastFirst || nativeIsRawMulticast(url),
            )
        if (!eligible) {
            if (proxied) multicastProxy.stop()
            return false
        }
        if (!originalMulticastRetry && !httpFallbackRetry) {
            nativeOriginalMulticastTried = nativeIsRawMulticast(url)
            nativeHttpFallbackTried = false
            nativeMulticastProxyFallbackPending = multicastDirectFirst && externalProxy == null
            // Whatever form is second (unicast behind multicast, or the
            // group behind a pictured-first unicast) is the one fallback.
            nativeHttpFallbackUrl = attempts.getOrNull(1)
            val proxiedMulticast = proxied &&
                r.url.substringBefore("://", "").lowercase() in setOf("rtp", "udp")
            nativeOriginalUrl = if (proxiedMulticast) r.url else derived
            nativeRewrittenFromMulticast = proxiedMulticast || derived != null
            if (multicastDirectFirst) {
                val uri = runCatching { android.net.Uri.parse(r.url) }.getOrNull()
                app.tiviate.data.EventLog.note(
                    "Player",
                    "${label}: original multicast ${uri?.scheme}://${uri?.host}:${uri?.port} " +
                        "directly to the system player, " +
                        if (externalProxy != null) "udpxy http kept as fallback"
                        else "local proxy kept as deferred fallback",
                )
            } else if (proxiedMulticast) {
                val uri = runCatching { android.net.Uri.parse(r.url) }.getOrNull()
                app.tiviate.data.EventLog.note(
                    "Player",
                    "${label}: original multicast ${uri?.scheme}://${uri?.host}:${uri?.port} " +
                        "rewritten to http for the system player",
                )
            } else if (derived != null) {
                val uri = runCatching { android.net.Uri.parse(derived) }.getOrNull()
                app.tiviate.data.EventLog.note(
                    "Player",
                    if (multicastFirst) {
                        "${label}: MStar rtp2http unicast; trying original multicast " +
                            "${uri?.scheme}://${uri?.host}:${uri?.port} directly first, http unicast kept as fallback"
                    } else {
                        "${label}: rtp2http unicast for the system player; " +
                            "original multicast ${uri?.scheme}://${uri?.host}:${uri?.port} kept for a no-picture retry"
                    },
                )
            }
        } else if (httpFallbackRetry) {
            nativeHttpFallbackTried = true
            app.tiviate.data.EventLog.note(
                "Player",
                "${label}: original multicast failed; trying rtp2http http unicast fallback",
            )
        } else {
            nativeOriginalMulticastTried = true
            val uri = runCatching { android.net.Uri.parse(url) }.getOrNull()
            app.tiviate.data.EventLog.note(
                "Player",
                "${label}: rewritten multicast failed; trying original ${uri?.scheme}://${uri?.host}:${uri?.port} directly",
            )
        }
        if (!force && !nativeTriedKeys.add(r.channelKey)) return false
        nativeTriedKeys.add(r.channelKey)
        val place = when {
            r.played && player.currentPosition > 0 -> player.currentPosition
            r.startAtMs > 0 -> r.startAtMs
            else -> 0L
        }
        main.removeCallbacks(retryRunnable)
        reconnector.reset()
        dropBuffer()
        // On a native-to-native zap Media3 is already stopped and the view
        // already playerless: touching either again only churns the surface.
        if (player.playbackState != Player.STATE_IDLE) player.stop()
        if (boundView?.player != null) boundView?.player = null
        // PlayerView's black shutter covers the surface while its player is
        // null -- exactly the native route's state -- which reads as
        // sound with a black picture. Clear it while native owns the view.
        boundView?.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
        nativeKind = kind
        nativeWidth = 0
        nativeHeight = 0
        nativeRenderingNoted = false
        val native = nativePlayer ?: NativeAvsPlayer(
            context,
            onPrepared = { width, height, duration -> nativePrepared(width, height, duration) },
            onBuffering = { buffering ->
                if (nativeActive) _state.update { it.copy(isBuffering = buffering) }
            },
            onRenderingStart = {
                val req = request
                val k = nativeKind
                if (req != null) {
                    // Picture is up: no error card may sit over it, whatever
                    // a stale route scheduled before the zap landed.
                    app.tiviate.data.PlaybackGate.tuningFinished()
                    startupMetrics.finish(SystemClock.elapsedRealtime(), "native")
                        ?.let { app.tiviate.data.EventLog.note("Player", it) }
                    _state.update { it.copy(isPlaying = true, isBuffering = false, issue = null, issueDetail = null, error = null, retrying = 0, notice = null) }
                    if (k != null) learnNative(req.channelKey, req.url, k) else nativeLiveChannels.add(req.channelKey)
                    silentBudget.reset()
                    nativeRouteGate.clear(req.channelKey)
                    nativeMulticastProxyFallbackPending = false
                    // Engine+line learning records the channel's own line:
                    // a loopback proxy/scramble form pictured it, but the
                    // form that must lead next tune is the multicast/http
                    // line itself, not a dead 127.0.0.1 port.
                    val picturedLine = nativeLastUrl?.takeUnless {
                        it.contains("://127.0.0.1") || it.contains("://localhost")
                    } ?: req.url
                    recordLearnedRoute(req.channelKey, picturedLine, RouteEngine.NATIVE)
                    nativeLastUrl?.let { nativePictureUrls[req.channelKey] = it }
                    nativeUnavailable.remove(req.channelKey)
                    media3AfterNativeKeys.remove(req.channelKey)
                    nativeSilentRounds = 0
                    pendingNativeKind = null
                    pendingNativeGeneric = false
                    // Kept on this box: the next tune (and the next app start) goes
                    // straight to the system player, without waiting for a picture verdict.
                    persistNativeAvs2()
                    // Picture proven on this route: the alternate link is
                    // no longer a fallback for a later stream end.
                    nativeHttpFallbackUrl = null
                    nativeRewrittenFromMulticast = false
                    if (!nativeRenderingNoted) {
                        nativeRenderingNoted = true
                        app.tiviate.data.EventLog.note("Player", "${k?.label ?: "Live"}: system native player is showing the picture")
                    }
                }
            },
            onError = { kind, why -> nativeFailed(kind, why) },
            onCompletion = {
                val req = request
                when {
                    req == null -> Unit
                    req.film -> {
                        stopNative()
                        _state.update { it.copy(isPlaying = false, isBuffering = false, isPaused = true) }
                        onEnded?.invoke()
                    }
                    else -> nativeFailed(NativeFailure.NETWORK, "system player ended the stream")
                }
            },
        ).also { nativePlayer = it }
        nativeLastUrl = url
        native.attach(boundView)
        _state.update { it.copy(isBuffering = true, isPlaying = false, issue = null, issueDetail = null, error = null, retrying = 0, notice = null) }
        app.tiviate.data.EventLog.note(
            "Player",
            "${label}: $reason (${videoDecoderName ?: "no MediaCodec decoder"}); " +
                "system native player (MediaPlayer) for this channel",
        )
        if (kind == TvAvs.Kind.AVS2) {
            app.tiviate.data.EventLog.note(
                "Player",
                nativeAvs2Diagnosis(
                    TvAvs.selectedDecoderName(kind), url, settings.avs.forceNativeAvs2,
                    settings.avs.globalNativeDecoding,
                ),
            )
        }
        // Short failure verdict: whenever another route waits behind the
        // system player -- a generic unknown-codec probe, or an
        // identified/whitelisted/learned AVS2/AVS3 with the silent Media3
        // fallback behind it -- prepare/render judge in 4 s/2 s instead
        // of holding the spinner for the settled timeouts. MStar AVS2
        // (no fallback; MediaCodec crashes mediaserver) keeps the
        // settled patience.
        val fastFail = nativeVerdictFastFail(
            kind,
            // Unknown codec, proved or first multicast: Media3 waits
            // behind it, so the verdict is short either way.
            genericProbe = kind == null,
            media3FallbackWaiting = nativeMedia3FallbackAllowed(
                kind, NativeFailure.FORMAT,
                settings.avs.forceNativeAvs2 || settings.avs.globalNativeDecoding,
                TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)),
                r.channelKey in media3AfterNativeKeys,
            ),
        )
        if (!native.start(url, r.headers, r.userAgent, place, playWhenReady = pausedAtMs == null, fastFail = fastFail)) {
            parkNative()
            // The group itself could not even be fed: join it through
            // the deferred local proxy instead.
            if (startMulticastProxyFallback(kind, "refused")) return true
            // MStar AVS2 original multicast could not even be fed: fall
            // back to the rtp2http http unicast it was derived from.
            val httpFallback = nativeHttpFallbackUrl
            if (httpFallback != null &&
                !(if (nativeIsRawMulticast(httpFallback)) nativeOriginalMulticastTried else nativeHttpFallbackTried)
            ) {
                return startNative(kind, "alternate link form refused; trying the other form", force = true, urlOverride = httpFallback, originalMulticastRetry = nativeIsRawMulticast(httpFallback), httpFallbackRetry = !nativeIsRawMulticast(httpFallback))
            }
            // Rewritten multicast could not even be fed: one raw attempt
            // with the original rtp/udp link before giving the route up.
            val original = nativeOriginalUrl
            if (nativeRewrittenFromMulticast && !nativeOriginalMulticastTried && original != null) {
                return startNative(kind, "rewritten multicast refused; original link", force = true, urlOverride = original, originalMulticastRetry = true)
            }
            // Hand the surface back and let the caller's ordinary path
            // decide, as if this route did not exist.
            return false
        }
        // A native tune is a start too: the controller's async failover from
        // the last channel must see the count move and stand down, or its
        // error card lands on the new channel (Liaoning -> Guizhou report).
        startCount++
        startupMetrics.start(SystemClock.elapsedRealtime())
        return true
    }

    private fun nativePrepared(width: Int, height: Int, durationMs: Long) {
        val r = request ?: return
        val kind = nativeKind
        nativeWidth = width
        nativeHeight = height
        // Not learned yet: prepared can still be black; rendering-start records success.
        val scheme = r.url.substringBefore("://", "").lowercase()
        val film = durationMs > 0 && (scheme == "file" || scheme == "content" || r.startAtMs > 0)
        request = r.copy(played = true, film = film)
        reconnector.onPlaying()
        startupMetrics.nativePrepared(SystemClock.elapsedRealtime())
        if (tuneMs == null && requestedAtMs > 0) tuneMs = SystemClock.elapsedRealtime() - requestedAtMs
        app.tiviate.data.EventLog.note("Player", "${kind?.label ?: "Live"}: system native player prepared ${width}x$height")
        _state.update {
            it.copy(
                isPlaying = pausedAtMs == null, isBuffering = false, isPaused = pausedAtMs != null,
                videoWidth = width, videoHeight = height, issue = null, issueDetail = null, error = null, retrying = 0,
            )
        }
    }

    private fun nativeFailed(failure: NativeFailure, why: String) {
        val r = request ?: return
        val kind = nativeKind
        // Retain the instance for the alternate form / silent re-tune /
        // next native zap (the player already released it itself for the
        // no-picture and SERVER_DIED verdicts).
        parkNative()
        // MStar AVS2 tried the original multicast first and it failed
        // (refused, no picture, network): one attempt on the rtp2http
        // http unicast. Never after SERVER_DIED (mediaserver crashed).
        val httpFallback = nativeHttpFallbackUrl
        if (failure != NativeFailure.SERVER_DIED &&
            httpFallback != null &&
            !(if (nativeIsRawMulticast(httpFallback)) nativeOriginalMulticastTried else nativeHttpFallbackTried) &&
            startNative(kind, "alternate link form failed ($why); trying the other form", force = true, urlOverride = httpFallback, originalMulticastRetry = nativeIsRawMulticast(httpFallback), httpFallbackRetry = !nativeIsRawMulticast(httpFallback))
        ) return
        // The raw group went direct first and failed: now join it
        // through the deferred local proxy, once. Never after
        // SERVER_DIED (mediaserver already crashed).
        if (failure != NativeFailure.SERVER_DIED &&
            startMulticastProxyFallback(kind, "failed ($why)")
        ) return
        // The rtp->http rewrite may be what the firmware private path does
        // not recognise: one attempt handing over the original multicast
        // link itself. Never after SERVER_DIED (mediaserver already crashed).
        val original = nativeOriginalUrl
        if (failure != NativeFailure.SERVER_DIED &&
            nativeRewrittenFromMulticast && !nativeOriginalMulticastTried && original != null &&
            startNative(kind, "rewritten multicast failed ($why); original link", force = true, urlOverride = original, originalMulticastRetry = true)
        ) return
        // Black with sound on a switch is often the display-plane race, not
        // a format verdict: one fresh system player on the same link form
        // before the channel is unlearned and marked unavailable. The
        // alternate-form fallbacks above are already spent by here.
        // A channel that already pictured through the system player keeps the
        // settled silent-retry behaviour (the TCL display-plane race). A
        // not-yet-learned AVS2 channel with Media3 waiting behind the private
        // route gets a shorter verdict: one fresh player, no silent rounds,
        // then the public library -- not the better part of a minute black.
        // A scrambled companion stream (the AV3A/Audio-Vivid track in the
        // owner's unplayable 4K sample is ciphertext while picture and AC-3
        // are clear) can make the firmware player fail the whole TS. Once
        // per channel, retry with scrambled packets stripped and the stream
        // taken out of the PMT; channels that pictured directly never come
        // here, so their route is unchanged.
        // Scramble-stripping is the AVS2 sample's fix (clear picture, ciphered
        // AV3A companion). On a generic unknown-codec tune it only added a
        // whole extra native attempt (prepare + no-picture verdict) before
        // Media3 -- skip it there and fail over fast.
        if (failure != NativeFailure.SERVER_DIED && kind == TvAvs.Kind.AVS2 &&
            r.channelKey !in scrambleFilteredKeys
        ) {
            val filtered = scrambleProxy.start(r.url, r.headers, r.userAgent)
            if (filtered != null) {
                scrambleFilteredKeys.add(r.channelKey)
                app.tiviate.data.EventLog.note(
                    "Player",
                    "${kind?.label ?: "Live"}: system player failed ($why); retrying with scrambled TS streams stripped",
                )
                if (startNative(
                        kind, "scrambled streams stripped for the system player", force = true,
                        urlOverride = filtered, httpFallbackRetry = true,
                    )
                ) return
                scrambleFilteredKeys.remove(r.channelKey)
            }
        }
        val learnedNative = nativeChannels[r.channelKey] != null || mStarNativeChannels[r.channelKey] != null ||
            r.channelKey in nativeLiveChannels
        val media3FallbackWaiting = nativeMedia3FallbackAllowed(
            kind, failure, settings.avs.forceNativeAvs2 || settings.avs.globalNativeDecoding,
            TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)),
            r.channelKey in media3AfterNativeKeys,
        )
        val retryLimit = nativeNoPictureRetryLimit(media3FallbackWaiting, generic = kind == null)
        val lastUrl = nativeLastUrl
        if (failure == NativeFailure.FORMAT && lastUrl != null && nativeNoPictureRetries < retryLimit) {
            nativeNoPictureRetries++
            app.tiviate.data.EventLog.note(
                "Player",
                "${kind?.label ?: "Live"}: no picture ($why); fresh system player retry ${nativeNoPictureRetries}/$retryLimit",
            )
            if (startNative(
                    kind, "no picture on switch; fresh system player retry", force = true,
                    urlOverride = lastUrl,
                    originalMulticastRetry = nativeIsRawMulticast(lastUrl),
                    httpFallbackRetry = !nativeIsRawMulticast(lastUrl),
                )
            ) return
        }
        if (!media3FallbackWaiting && nativeSilentRetryAllowed(learnedNative, failure, nativeSilentRounds)) {
            nativeSilentRounds++ // learned rounds count too: generous cap, not unlimited
            // No public-library fallback exists for this picture (MStar
            // AVS2): a black tune is the firmware race, not a verdict. Keep
            // the learning, never mark unavailable, no error card -- buffer
            // and silently re-tune until the picture lands.
            scheduleSilentNativeRetry(kind, "channel black ($why), silent round $nativeSilentRounds")
            return
        }
        if (failure == NativeFailure.SERVER_DIED) {
            // mediaserver crashed under the system player too: record the
            // channel unavailable so a re-tune fails fast instead of
            // triggering another SIGSEGV. Only an explicit "Try again"
            // (which clears nativeUnavailable) may attempt it again.
            unlearnNative(r)
            persistNativeAvs2()
            kind?.let { nativeUnavailable[r.channelKey] = it }
            app.tiviate.data.EventLog.problem(
                "Player",
                "${kind?.label ?: "Live"}: $why; mediaserver died, silent retry instead of error card",
            )
            // No card on zap and no immediate re-entry into a crashed
            // mediaserver: buffer, then silently try the private route again.
            scheduleSilentNativeRetry(kind, "mediaserver died ($why)", delayMs = 10_000L)
        } else if (failure == NativeFailure.FORMAT) {
            // Private route first, public library second: Media3 takes the
            // channel (full sound and tracks) before the opt-in named-decoder
            // level, which stays for MStar, where Media3 must not open AVS2.
            if (startMedia3AfterNativeFailure(kind, failure, why)) return
            unlearnNative(r)
            persistNativeAvs2()
            kind?.let { nativeUnavailable[r.channelKey] = it }
            // Second level, opt-in only: rtp retries above are spent, so the
            // named firmware component is tried directly. NETWORK keeps its
            // reconnect path and SERVER_DIED never reaches here.
            if (startCodecFallback(kind, why)) return
            app.tiviate.data.EventLog.problem("Player", "${kind?.label ?: "Live"}: $why; silent retry instead of error card")
            scheduleSilentNativeRetry(kind, "no route left this round ($why)", delayMs = 1_500L)
        } else {
            // The system player could not even open the source (headers,
            // redirects it does not follow): Media3 gets its turn before the
            // no-connection card. Learned channels never reach here (silent
            // retry above), so their learning is untouched either way.
            if (startMedia3AfterNativeFailure(kind, failure, why)) return
            // Network/source failure says nothing about the firmware decoder:
            // keep any learned native channel and allow another native try.
            nativeTriedKeys.remove(r.channelKey)
            app.tiviate.data.EventLog.problem("Player", "${kind?.label ?: "Live"}: $why; source/network failure, silent retry")
            scheduleSilentNativeRetry(kind, "source/network failure ($why)", delayMs = 1_500L)
        }
    }

    /**
     * The system player (the firmware's private route) failed this AVS2
     * channel: hand it to Media3 (the public library) instead of the error
     * card. The channel is remembered for this run, so demux identifying
     * AVS2 again does not bounce it back into the private route, and a
     * re-tune goes straight to Media3; "Try again" clears that and the
     * private route leads again. MStar AVS2 never takes this path (its
     * MediaCodec HAL crashes mediaserver), nor does SERVER_DIED.
     */
    private fun startMedia3AfterNativeFailure(kind: TvAvs.Kind?, failure: NativeFailure, why: String): Boolean {
        val r = request ?: return false
        if (!nativeMedia3FallbackAllowed(
                kind, failure, settings.avs.forceNativeAvs2 || settings.avs.globalNativeDecoding,
                TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)),
                r.channelKey in media3AfterNativeKeys,
            )
        ) return false
        recordFailedRoute(r.channelKey, nativeLastUrl ?: r.url, RouteEngine.NATIVE)
        media3AfterNativeKeys.add(r.channelKey)
        nativeUnavailable.remove(r.channelKey)
        pendingNativeKind = null
        pendingNativeGeneric = false
        app.tiviate.data.EventLog.note(
            "Player",
            "${kind?.label ?: "Live"}: system player failed ($why); falling back to Media3 (public library), no error card",
        )
        _state.update { it.copy(isBuffering = true, isPlaying = false, issue = null, issueDetail = null, error = null, retrying = 0, notice = null) }
        startCurrent()
        return true
    }

    /**
     * Opt-in second level after the system player's format/no-picture
     * verdict: pull the TS over http and feed the named AVS2 component
     * directly (video only). False when the switch is off, the failure is
     * not FORMAT, no component is registered, or this channel already tried.
     */
    private fun startCodecFallback(kind: TvAvs.Kind?, why: String): Boolean {
        val r = request ?: return false
        val decoderName = if (kind == TvAvs.Kind.AVS2) TvAvs.selectedDecoderName(kind) else null
        val url = if (r.url.startsWith("http", ignoreCase = true)) r.url else playableUrl(r.url)
        if (!avs2CodecFallbackAllowed(settings.avs.tryNamedAvs2Decoder, NativeFailure.FORMAT, kind, url, decoderName)) {
            if (settings.avs.tryNamedAvs2Decoder && kind == TvAvs.Kind.AVS2 && decoderName == null) {
                app.tiviate.data.EventLog.problem(
                    "Player",
                    "AVS2 codec fallback: no public route to the firmware decoder (no component registered for apps)",
                )
            }
            return false
        }
        if (!codecFallbackTriedKeys.add(r.channelKey)) return false
        val mime = TvAvs.hardwareMime(TvAvs.Kind.AVS2) ?: TvAvs.Kind.AVS2.canonicalMime
        app.tiviate.data.EventLog.note(
            "Player",
            "AVS2: system player failed ($why); trying named decoder $decoderName directly (video only, no audio)",
        )
        val fallback = codecFallbackPlayer ?: Avs2CodecPlayer(
            http,
            onRenderingStart = { width, height ->
                _state.update {
                    it.copy(isPlaying = true, isBuffering = false, isPaused = false,
                        videoWidth = width, videoHeight = height, issue = null, issueDetail = null, error = null)
                }
            },
            onError = { message ->
                stopCodecFallback()
                app.tiviate.data.EventLog.problem("Player", message)
                scheduleSilentNativeRetry(TvAvs.Kind.AVS2, "named decoder failed", delayMs = 1_500L)
            },
            onEnded = {
                stopCodecFallback()
                scheduleSilentNativeRetry(TvAvs.Kind.AVS2, "named decoder stream ended", delayMs = 1_500L)
            },
        ).also { codecFallbackPlayer = it }
        boundView?.player = null
        boundView?.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
        fallback.attach(boundView)
        _state.update { it.copy(isBuffering = true, isPlaying = false, issue = null, issueDetail = null, error = null, retrying = 0) }
        fallback.start(url, r.headers, r.userAgent, decoderName!!, mime)
        return true
    }

    private fun stopCodecFallback() {
        if (codecFallbackPlayer == null) return
        codecFallbackPlayer?.stop()
        boundView?.setShutterBackgroundColor(android.graphics.Color.BLACK)
        boundView?.player = player
    }

    /**
     * The deferred local-proxy attempt behind a direct raw-multicast
     * tune: join the group here and hand the system player the http
     * form, once. False when no proxy fallback is owed or the proxy
     * could not start, so the caller's ordinary path still decides.
     */
    private fun startMulticastProxyFallback(kind: TvAvs.Kind?, why: String): Boolean {
        if (!nativeMulticastProxyFallbackPending) return false
        nativeMulticastProxyFallbackPending = false
        val r = request ?: return false
        val proxied = playableUrl(r.url)
        if (!proxied.startsWith("http", ignoreCase = true)) {
            multicastProxy.stop()
            return false
        }
        app.tiviate.data.EventLog.note(
            "Player",
            "${kind?.label ?: "Live"}: original multicast $why; trying the local proxy form",
        )
        return startNative(
            kind, "multicast through the local proxy for the system player", force = true,
            urlOverride = proxied, httpFallbackRetry = true,
        )
    }

    /**
     * Park the system player and give the surface back to Media3, keeping
     * the one MediaPlayer instance for the next native tune (DIYP's
     * shape): a Media3 channel in between must not cost a release +
     * recreate on the next native zap. [stopNative] still releases, for
     * stop/release and a decoder choice that forbids the chip.
     */
    private fun parkNative() {
        stopCodecFallback()
        nativePlayer?.park(detachSurface = true)
        // The multicast proxy is not stopped here: a native retry or the
        // Media3 fallback on this same channel reuses its join, and
        // play()/startNative/stop own leaving the group. Stopping it
        // here killed the loopback form a fresh-player retry was about
        // to hand back to the system player.
        nativeKind = null
        nativeWidth = 0
        nativeHeight = 0
        boundView?.setShutterBackgroundColor(android.graphics.Color.BLACK)
        if (boundView?.player == null) boundView?.player = player
    }

    /** Stop the system player and give the surface back to Media3. */
    private fun stopNative() {
        stopCodecFallback()
        // Generic live route has no kind: keying the early return on it left
        // boundView playerless with a transparent shutter after a native
        // failure, so the Media3 fallback pictured into nothing.
        if (nativePlayer?.active != true && nativeKind == null && boundView?.player != null) return
        nativePlayer?.stop()
        codecFallbackPlayer?.stop()
        multicastProxy.stop()
        nativeKind = null
        nativeWidth = 0
        nativeHeight = 0
        boundView?.setShutterBackgroundColor(android.graphics.Color.BLACK)
        boundView?.player = player
    }

    /**
     * A video decoder errored: avoid it for this run and rebuild on the next one. Returns false
     * when no other decoder exists, so the ordinary reconnect/error path still decides.
     */
    private fun videoDecoderFallback(error: PlaybackException): Boolean {
        val format = (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat
        val mime = format?.sampleMimeType ?: return false
        // AVS hardware open/configure/decode failure: straight to FFmpeg
        // software. The alternatives below are MediaCodec entries only, and
        // in "always native hardware" mode there is usually no second one --
        // returning false there reconnected into the same failing decoder.
        if (avsSoftwareFallback(format, "hardware decoder failed (${error.errorCodeName})")) return true
        // Already on the AVS software renderer and it failed too: do not bounce
        // back to the hardware decoder that failed first (that would loop).
        val avsKind = TvAvs.kindForFormat(format?.label, mime)
        if (avsKind != null && TvAvs.isSoftwareForced(avsKind)) return false
        // The decoder that actually failed, from the error itself: videoDecoderName is only set
        // once a decoder initialised, so on an init failure it is null or the previous channel's
        // decoder -- avoiding that name persistently punished the wrong decoder, and the failed
        // one stayed first in the list to fail again (Now News).
        val failed = failedDecoderName(error) ?: videoDecoderName
        val alternatives = runCatching {
            MediaCodecUtil.getDecoderInfos(mime, request?.drm != null, settings.useTunneling)
        }.getOrDefault(emptyList()).filter { it.name != failed && it.name !in avoidedDecoders }
            // Native hardware first: the next chip decoder if one exists,
            // otherwise Media3's remaining (software) decoders. "Always
            // software" stays in kind.
            .filter {
                when (settings.tvDecoderMode) {
                    DecoderMode.SOFTWARE -> !it.hardwareAccelerated
                    else -> true
                }
            }
            .sortedBy { !it.hardwareAccelerated }
        if (alternatives.isEmpty()) {
            // No other decoder of the allowed kind (the usual case: one chip decoder, and in
            // "always native hardware" no software offered). An init failure is often transient
            // -- the secure decoder was still held by the preview/previous channel -- so once,
            // a fresh player tries the same decoder again instead of the "can't play" card.
            val r = request
            if (error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && r != null && r.decoderInitRetries == 0) {
                request = r.copy(decoderInitRetries = 1)
                app.tiviate.data.EventLog.note(
                    "Player",
                    "Video decoder ${failed ?: "?"} failed to initialise: fresh player, same decoder once more",
                )
                rebuildAndResume()
                return true
            }
            // Still failing: a software decoder for this channel, even in "always native
            // hardware" -- a software picture beats the error card. Queried without the secure
            // requirement too: a Widevine L3 session decodes through a non-secure decoder.
            val software = runCatching {
                MediaCodecUtil.getDecoderInfos(mime, false, false)
            }.getOrDefault(emptyList()).filter { !it.hardwareAccelerated && it.name != failed && it.name !in avoidedDecoders }
            if (software.isNotEmpty() && !decoderInitSoftwareEscape && settings.tvDecoderMode != DecoderMode.SOFTWARE) {
                decoderInitSoftwareEscape = true
                softwareVideo = true
                app.tiviate.data.EventLog.note(
                    "Player",
                    "Video decoder ${failed ?: "?"} failed (${error.errorCodeName}) and no other hardware decoder exists: software decoder ${software.first().name} for this channel",
                )
                rebuildAndResume()
                return true
            }
            // AVS2/AVS3 with no other decoder and no software route: the
            // system player's own path to the chip, before the error card.
            if (nativeFallback(format, "hardware decoder failed (${error.errorCodeName})")) return true
            return false
        }
        if (failed != null && avoidedDecoders.add(failed)) persistLearned()
        // No hardware left to try: the software decoder takes over where the mode allows it
        // (and the frozen-picture watchdog stands down, as there is nothing further to fall back to).
        if (alternatives.none { it.hardwareAccelerated } && settings.softwareFallbackAllowed) softwareVideo = true
        app.tiviate.data.EventLog.note(
            "Player",
            "Video decoder ${failed ?: "?"} failed (${error.errorCodeName}): trying ${alternatives.first().name} from now on",
        )
        rebuildAndResume()
        return true
    }

    /** A new player with the decoders chosen now, carrying on where the stream was. */
    private fun rebuildAndResume() {
        if (nativeActive) return
        silentAudioWatch.reset()
        player.removeListener(listener)
        player.release()
        player = buildPlayer(settings)
        applyPreferences(settings)
        boundView?.player = player
        audioChecked = false
        surroundChecked = false
        subtitlesChecked = false
        tracksNoted = null
        audioUnsupportedNoted = null
        startCurrent(keepPlace = true)
    }

    /** Reports 278, 279, 330: a list read as one stream failed or stalled before it played: once, the usual HLS player instead. */
    private fun leaveAllAudioPath(r: Request, why: String): Boolean {
        if (!allAudioPath || r.played) return false
        allAudioFailed += r.channelKey
        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)}: every sound track failed (${app.tiviate.data.Logs.clean(why).take(160)}); the usual HLS player instead")
        main.removeCallbacks(retryRunnable)
        reconnector.reset()
        _state.update { it.copy(retrying = 0, notice = null) }
        startCurrent()
        return true
    }

    /** A sound shape (mime|language|channels) as [failedAudioSignatures] keeps it. */
    private fun audioSignature(f: Format): String = "${f.sampleMimeType}|${f.language}|${f.channelCount}"

    /**
     * The selected sound track's decoder failed and the channel has other sound tracks (Now News'
     * four): switch to an untried supported one — same language first, AAC stereo first — instead
     * of software audio for every channel or silence. False when no other track is left to try.
     * A remembered pick of the failed shape is dropped, or keepPicks would switch straight back.
     */
    private fun tryOtherAudioTrack(error: PlaybackException): Boolean {
        val failed = (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat ?: return false
        return switchOtherAudioTrack(failed)
    }

    /** Switch away from [failed] (decoder error, or fed-but-silent) to an untried supported sound track. */
    private fun switchOtherAudioTrack(failed: Format): Boolean {
        failedAudioSignatures += audioSignature(failed)
        request?.channelKey?.let { key ->
            val pick = audioPicks[key] ?: return@let
            val parts = pick.formatKey.split('|')
            if (parts.size > 10 && "${parts[0]}|${parts[2].ifEmpty { null }}|${parts[10]}" in failedAudioSignatures) {
                audioPicks.remove(key)
                savePick(AUDIO_PICK, key, null)
            }
        }
        val candidates = ArrayList<Triple<Tracks.Group, Int, Format>>()
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i) || !group.isTrackSupported(i)) continue
                val f = group.getTrackFormat(i)
                if (audioSignature(f) in failedAudioSignatures) continue
                candidates += Triple(group, i, f)
            }
        }
        val pick = candidates.sortedWith(
            compareBy(
                { if (failed.language != null && it.third.language != failed.language) 1 else 0 },
                { if (it.third.sampleMimeType == MimeTypes.AUDIO_AAC) 0 else 1 },
                { when (it.third.channelCount) { 2 -> 0; 1 -> 1; in 3..6 -> 2; else -> 3 } },
            ),
        ).firstOrNull() ?: return false
        app.tiviate.data.EventLog.note(
            "Player",
            "Sound track unusable (${failed.sampleMimeType} ${failed.channelCount}ch ${failed.language}): trying ${pick.third.sampleMimeType} ${pick.third.channelCount}ch ${pick.third.language} instead",
        )
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(pick.first.mediaTrackGroup, pick.second))
            .build()
        audioGuardSignature = null
        startCurrent(keepPlace = true)
        return true
    }

    /**
     * A private sound track (DRA / AV3A) failed on an AVS broadcast: degrade the sound,
     * never the picture. DRA goes to libdra first; AV3A has no bundled software decoder,
     * and DRA whose software decoder also failed (or is absent) plays picture-only.
     * Deliberately not the generic software-audio route: that flag is run-wide and would
     * change later channels' sound, and FFmpeg's renderer cannot take DRA/AV3A anyway.
     * DASH/DRM requests are excluded untouched -- their recovery order is settled.
     */
    private fun privateAudioDegrade(error: PlaybackException): Boolean {
        val r = request ?: return false
        if (r.drm != null || isDashRequest(r) || !audioDecoderFailed(error)) return false
        val format = (error as androidx.media3.exoplayer.ExoPlaybackException).rendererFormat ?: return false
        val draAlreadySoftware = draSoftwareForced || settings.tvDecoderMode == DecoderMode.SOFTWARE ||
            (BuildConfig.FORM_FACTOR != "tv" && settings.preferSoftwareAudio)
        return when (privateAudioFallback(format.sampleMimeType, draAlreadySoftware, TvDraSoft.available)) {
            PrivateAudioFallback.DRA_SOFTWARE -> {
                draSoftwareForced = true
                app.tiviate.data.EventLog.note(
                    "Player",
                    "Hardware DRA decoder failed (${format.sampleMimeType}): libdra software DRA from now on",
                )
                rebuildAndResume()
                true
            }
            PrivateAudioFallback.PICTURE_ONLY -> {
                if (soundOff) return false
                soundOff = true
                app.tiviate.data.EventLog.note(
                    "Player",
                    "No decoder takes this sound (${format.sampleMimeType}, ${format.channelCount} channels): playing the picture without it",
                )
                player.trackSelectionParameters =
                    player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                onNotice?.invoke("This channel's sound can't be played on this device: playing without it")
                startCurrent(keepPlace = true)
                true
            }
            null -> false
        }
    }

    private fun handleError(error: PlaybackException) {
        // A stale Media3 error after the system player took the picture must
        // not recover over it.
        if (nativeActive) return
        val r = request ?: return
        if (leaveAllAudioPath(r, generateSequence<Throwable>(error) { it.cause }.last().let { it.message ?: it.javaClass.simpleName })) return
        // A portal's link refused before it played (report 305: create_link's answered 404 every time): the channel's own
        // link, or back to create_link's, once each.
        val refused = httpStatus(error)
        if (!r.played && refused != null && refused in 400..599 && r.url.startsWith(app.tiviate.data.stalker.StalkerLinks.SCHEME + "://") &&
            app.tiviate.data.stalker.StalkerLinks.failed(r.url)
        ) {
            app.tiviate.data.EventLog.note("Stalker", "the link failed (HTTP $refused): trying the other one")
            startCurrent(keepPlace = true)
            return
        }
        when {
            // DRM refused by the box itself (Phicomm N1, Android 7, Now/Catchplay MPD:
            // ERROR_CODE_DRM_SYSTEM_ERROR / CryptoException "Unknown Error", and the
            // DRM_REFUSED card with no retry at all). Stage 1: fresh player (the old
            // player's sessions close first). Stage 2: a single DRM session instead of one
            // per track. Stage 3: the same at Widevine security level L3, as the players
            // that play these MPDs on the box ask. Only then the card.
            r.drm != null && drmRetryStage(error.errorCode, r.drmRetries) != null -> {
                val stage = drmRetryStage(error.errorCode, r.drmRetries)!!
                request = r.copy(drmRetries = stage)
                drmStages[r.channelKey] = stage
                app.tiviate.data.EventLog.note(
                    "Player",
                    "DRM failed (${error.errorCodeName}): fresh player" + when (stage) {
                        1 -> " (closing the old DRM sessions first)"
                        2 -> ", one DRM session only"
                        else -> ", one DRM session at Widevine security level L3"
                    },
                )
                rebuildAndResume()
                return
            }
            // TV: an https link to a plain-HTTP port (live FLV dispatchers do this) fails the TLS
            // handshake before any stream arrives; the same link over http plays. Once only: the
            // retried link is http, so this cannot loop.
            !r.played && StreamFallback.tlsFailed(error) &&
                StreamFallback.plainHttp(r.url) != null && fallbackAllows(r) -> {
                val plain = StreamFallback.plainHttp(r.url)!!
                app.tiviate.data.EventLog.note("Player", "TLS failed on an https link: retrying over plain http")
                request = r.copy(url = plain, originalUrl = plain, forcedMime = null)
                workingUrl[r.channelKey] = plain
                startCurrent()
                return
            }
            // One of several sound tracks failed to decode (Now News' four tracks): another track
            // first, before software audio for everything or playing silent.
            audioDecoderFailed(error) && tryOtherAudioTrack(error) -> return
            // DRA/AV3A sound failed and no other sound track is left: libdra, or the
            // picture without sound -- before any generic route can blame the picture.
            privateAudioDegrade(error) -> return
            // Taken for DASH only because the playlist stated manifest_type=mpd, on a link
            // that names no container (a resolver), and what came back is not an MPD at all
            // (Manifest Malformed: the DASH parser meeting HLS/FLV text): read it as HLS
            // once -- and if that is malformed too, the HLS branch below retries it as FLV.
            // A .mpd link (and any DRM channel) never takes this branch: its settled plain
            // retry below is unchanged.
            !r.played && r.drm == null &&
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED &&
                isDashRequest(r) && StreamType.mimeFromUrl(r.url) != MimeTypes.APPLICATION_MPD && fallbackAllows(r) -> {
                app.tiviate.data.EventLog.note("Player", "Not a DASH manifest after all: retrying as HLS")
                request = r.copy(forcedMime = MimeTypes.APPLICATION_M3U8)
                startCurrent()
                return
            }
            // A DASH channel that never started through the manifest-repair path (Catchplay played
            // before, then would not): once more exactly the previous way, through
            // DefaultMediaSourceFactory, before decoder avoidance or any format guessing.
            !r.played && !r.triedPlainDash && isDashRequest(r) && r.subtitle == null -> {
                app.tiviate.data.EventLog.note("Player", "DASH failed (${error.errorCodeName}): retrying the plain previous way")
                request = r.copy(triedPlainDash = true)
                startCurrent()
                return
            }
            // The chip's video decoder failed: try the next decoder (another hardware one first,
            // then software) instead of reconnecting into the same failure. Decoder fallback inside
            // Media3 already had its chance; this rebuild is the last resort, once per decoder.
            // MStar AVS2 should never have opened MediaCodec (refused at
            // track selection); if a decoder/server-died error still arrives
            // for it, force the system player now instead of trying the
            // next MediaCodec component into the same crashing HAL.
            (videoDecoderFailed(error) || isServerDiedCause(error)) &&
                forceMStarAvs2Native(
                    (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat,
                    "AVS2 decoder failed (${error.errorCodeName}); system player, no more MediaCodec",
                ) -> return
            videoDecoderFailed(error) && videoDecoderFallback(error) -> return
            audioDecoderFailed(error) && !softwareAudio && !settings.preferSoftwareAudio -> {
                // GitHub #88 (Fire TV Stick 4K Max): MPEG Layer 2 sound that the box's decoder can't take. The same
                // channel again with the software decoder, as "Prefer software audio decoder" would.
                softwareAudio = true
                app.tiviate.data.EventLog.note("Player", "Sound decoder failed (${(error as androidx.media3.exoplayer.ExoPlaybackException).rendererFormat?.sampleMimeType}): software audio from now on")
                rebuildAndResume()
                return
            }
            // Report 293 (a channel's AAC sound declared 0 channels): neither the box's decoder nor FFmpeg takes it, and the
            // whole channel failed. The picture plays without the sound, and the viewer is told.
            audioDecoderFailed(error) && !soundOff -> {
                soundOff = true
                app.tiviate.data.EventLog.note("Player", "No decoder takes this sound (${(error as androidx.media3.exoplayer.ExoPlaybackException).rendererFormat?.let { "${it.sampleMimeType}, ${it.channelCount} channels" }}): playing without it")
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                onNotice?.invoke("This channel's sound can't be played on this device: playing without it")
                startCurrent(keepPlace = true)
                return
            }
            error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                player.seekToDefaultPosition()
                player.prepare()
                return
            }
            // Raima (TOX3, report #166): the HLS playlist describes other tracks than the stream carries, so the player
            // can't match them. Read the stream itself (as for a playlist that lists no sound), before any other link
            // form: the .ts form of these links is refused (403), which then blamed the provider.
            hlsTracksMismatch(error) && hlsReadStream != r.url && r.channelKey !in hlsReadStreamChannels && r.drm == null &&
                player.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8 -> {
                hlsReadStream = r.url
                app.tiviate.data.EventLog.note("Player", "The playlist's tracks don't match the stream: reading the stream itself")
                startCurrent(keepPlace = true)
                return
            }
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && r.forcedMime == null && !r.played &&
                !StreamType.isFlvUrl(r.url) && fallbackAllows(r) -> {
                // URL without an extension that is actually HLS: retry once as HLS. Logged: when the HLS try failed too, only
                // "does not start with #EXTM3U" was left in the log, not why the stream itself wasn't read (GitHub #174).
                app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)}: not a stream the player reads (${generateSequence<Throwable>(error) { it.cause }.last().message?.take(160)}); trying it as an HLS list")
                request = r.copy(forcedMime = MimeTypes.APPLICATION_M3U8)
                startCurrent()
                return
            }
            // TV: the link was taken for HLS (a ".m3u8" path, the playlist's manifest_type, or the
            // retry above) but what came back doesn't start with #EXTM3U: a resolver (.php, no
            // extension) that redirects to a live FLV does exactly this, and the FLV extractor
            // never got a chance because the HLS parser claimed the stream first. Retry once as
            // progressive FLV: the extractor sniffs the FLV header itself, so a genuinely broken
            // playlist fails as container-unsupported instead of looping.
            !r.played && !r.triedFlv && r.drm == null &&
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED &&
                player.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8 && fallbackAllows(r) -> {
                app.tiviate.data.EventLog.note("Player", "Not an HLS playlist after all: retrying as FLV")
                unbufferable = r.url // the rewind buffer only understands HLS/MPEG-TS
                request = r.copy(forcedMime = StreamType.FLV_MIME, triedFlv = true)
                startCurrent()
                return
            }
            // TV: format guessing exhausted and what came back still isn't a stream. A dispatcher
            // may be refusing the User-Agent itself: Fengshows' FLV dispatcher answers an agent
            // naming ExoPlayerLib with a download web page (HTML sniffs as neither HLS nor FLV),
            // while the same link under a plain agent is the FLV stream. Retry once stripped,
            // guessing the format afresh.
            !r.played && !r.triedPlainAgent && r.drm == null &&
                (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED) &&
                (StreamFallback.plainAgent(r.userAgent) != null ||
                    r.headers.any { (k, v) -> k.equals("User-Agent", ignoreCase = true) && StreamFallback.plainAgent(v) != null }) && fallbackAllows(r) -> {
                app.tiviate.data.EventLog.note("Player", "Not a stream under this User-Agent: retrying without ExoPlayerLib")
                request = r.copy(
                    userAgent = StreamFallback.plainAgent(r.userAgent) ?: r.userAgent,
                    headers = r.headers.mapValues { (k, v) ->
                        if (k.equals("User-Agent", ignoreCase = true)) StreamFallback.plainAgent(v) ?: v else v
                    },
                    forcedMime = null, triedFlv = false, triedPlainAgent = true,
                )
                startCurrent()
                return
            }
            // Taken for FLV (a .flv link, or manifest_type=flv on a resolver) but what came
            // back is no FLV stream: a resolver that now redirects to an HLS playlist does
            // exactly this, and the HLS player never got a chance. Retry once as HLS;
            // triedFlv is spent, so a malformed playlist there cannot bounce back to FLV.
            // After the plain-agent branch above, so Fengshows' verified UA retry still
            // leads when the agent carries ExoPlayerLib.
            !r.played && !r.triedFlv && r.drm == null &&
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                StreamType.resolveMime(r.url, r.forcedMime, r.manifestMime) == StreamType.FLV_MIME && fallbackAllows(r) -> {
                app.tiviate.data.EventLog.note("Player", "Not an FLV stream after all: retrying as HLS")
                request = r.copy(forcedMime = MimeTypes.APPLICATION_M3U8, triedFlv = true)
                startCurrent()
                return
            }
        }
        val status = httpStatus(error)
        val issue = PlaybackIssue.classify(status, error.errorCode)
        // The server doesn't know this link: the next form of it.
        val next = r.alternatives.firstOrNull()
        if (next != null && !r.played && StreamFallback.nextFormWorthTrying(issue) && fallbackAllows(r)) {
            if (failureWorthLearning(issue)) recordFailedRoute(r.channelKey, r.url, RouteEngine.MEDIA3)
            app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} failed (${status?.let { "HTTP $it" } ?: error.errorCodeName}); next: ${app.tiviate.data.Logs.archiveForm(next)}")
            request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
            startCurrent()
            return
        }
        // A catch-up link is built from the playlist's own catchup template: swapping the extension
        // produces a URL the provider never promised. On Huawei UWP archives the .ts form of a playseek
        // link 404s unconditionally, so when such a link hiccuped mid-playback the swap abandoned the
        // working stream for a dead one and the reconnect loop kept hitting 404.
        val other = if (r.url.contains("playseek=", ignoreCase = true)) null else StreamFallback.otherFormat(r.url)
        if (other != null && !r.played && StreamFallback.worthTrying(issue, r.triedOtherFormat) && fallbackAllows(r)) {
            // Logged here too: a report showed only the other form's failure, never why the channel's own link failed.
            app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} failed (${status?.let { "HTTP $it" } ?: error.errorCodeName}); trying ${app.tiviate.data.Logs.archiveForm(other)}")
            request = r.copy(url = other, forcedMime = null, triedOtherFormat = true)
            workingUrl[r.channelKey] = other // kept only if it plays (cleared below on a second failure)
            startCurrent()
            return
        }
        if (r.triedOtherFormat && !r.played) {
            // The other format failed too: reconnect attempts (and "Try again") use the channel's own link.
            workingUrl.remove(r.channelKey)
            request = r.copy(url = r.originalUrl, forcedMime = null)
        }
        // The deepest cause says where it failed ("Failed to connect to host:port"): a report alone showed no more than the code.
        // No message: the full class name and where it was thrown, which a shrunk build's mapping can look up ("l" alone, in
        // reports 239–289, and a bare IllegalArgumentException starting films, report 280, couldn't be).
        // Report 324: shrinking gave Media3's "stuck list" the name of an unrelated class; these say what happened in words.
        val cause = generateSequence(error.cause) { it.cause }.lastOrNull()?.let {
            " — " + when (it) {
                is androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker.PlaylistStuckException -> "the live list stopped updating"
                is androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker.PlaylistResetException -> "the live list started over"
                else -> app.tiviate.data.Logs.clean(it.message ?: "${it.javaClass.name} at ${it.stackTrace.firstOrNull()}")
            }
        }.orEmpty()
        val what = "${app.tiviate.data.Logs.archiveForm(r.url)}: ${status?.let { "HTTP $it" } ?: error.errorCodeName} (${issue.name}), played=${r.played}$cause"
        // A stream Tiviate can't decode is Tiviate's to fix; dead channels and busy accounts are the provider's.
        if (issue == PlaybackIssue.UNSUPPORTED_FORMAT) app.tiviate.data.EventLog.problem("Player", what) else app.tiviate.data.EventLog.note("Player", what)
        reconnector.onIssue(issue, status?.let { "HTTP $it" } ?: error.errorCodeName, played = r.played)
    }

    override fun togglePause() {
        if (request == null) return
        val paused = pausedAtMs
        if (paused == null) {
            if (nativeActive) nativePlayer?.pause() else player.pause()
            pausedAtMs = SystemClock.elapsedRealtime()
            rewound = true // live TV picks up from here, behind the live picture
            _state.update { it.copy(isPaused = true) }
        } else {
            pausedAtMs = null
            _state.update { it.copy(isPaused = false) }
            when {
                nativeActive && isFilm() -> nativePlayer?.resume()
                // Long pauses on live streams: rejoin the live edge with a fresh connection.
                SystemClock.elapsedRealtime() - paused > LIVE_REJOIN_MS -> {
                    rewound = false
                    val kind = nativeKind
                    if (nativeActive && kind != null) {
                        parkNative()
                        if (!startNative(kind, "rejoining the live edge", force = true)) startCurrent()
                    } else startCurrent()
                }
                nativeActive -> nativePlayer?.resume()
                isFilm() -> player.play() // a paused film carries on from the same place
                else -> player.play()
            }
        }
    }

    /** A resync changed the playing channel's link (e.g. a rotated token): later reconnects use it. */
    fun updateUrl(channelKey: String, url: String) {
        val r = request ?: return
        if (r.channelKey != channelKey || r.originalUrl == url) return
        // Playing on the other format: follow the new link in that same format.
        val onFallback = r.url != r.originalUrl
        request = r.copy(url = if (onFallback) StreamFallback.otherFormat(url) ?: url else url, originalUrl = url, forcedMime = null)
    }

    /** Leaves a pause and rejoins the live edge with a fresh connection. */
    fun goLive() {
        if (request == null) return
        pausedAtMs = null
        rewound = false
        _state.update { it.copy(isPaused = false) }
        val kind = nativeKind
        if (nativeActive) {
            parkNative()
            if (!startNative(kind, "back to live", force = true)) startCurrent()
        } else startCurrent()
    }

    /**
     * GitHub #214: back in the foreground after [awayMs] out of sight with live TV still playing
     * (background playback, or covered without stopping): drop the stale buffer and rejoin the
     * live edge instead of stuttering/skipping through it. A seekable live window (HLS, the
     * rewind buffer) seeks to its edge, keeping the connection; anything else (a TS/FLV stream,
     * the system player) reconnects fresh, as [goLive] does. DASH, DRM, archive and films are
     * never touched (see [shouldRefreshLiveOnForeground]). True when it refreshed.
     */
    fun refreshLiveAfterForeground(awayMs: Long): Boolean {
        val r = request ?: return false
        val state = _state.value
        if (!shouldRefreshLiveOnForeground(
                awayMs = awayMs,
                played = r.played,
                isArchive = archiveSpan != null,
                isVod = r.channelKey.startsWith(VOD_KEY),
                isFilm = isFilm(),
                hasDrm = r.drm != null,
                isDash = isDashRequest(r),
                isPaused = pausedAtMs != null,
                rewound = rewound,
                recovering = state.error != null || state.issue != null || state.retrying > 0,
                codecFallback = codecFallbackActive,
            )
        ) return false
        app.tiviate.data.EventLog.note("Player", "Back in the foreground after ${awayMs / 1000} s away: rejoining the live edge")
        if (!nativeActive && player.isCurrentMediaItemLive && player.isCurrentMediaItemSeekable) {
            player.seekToDefaultPosition()
            player.play()
        } else {
            goLive()
        }
        return true
    }

    override fun retryNow() {
        // "Try again" starts over from the best known link, with format guessing allowed again.
        request = request?.let { r ->
            r.copy(
                url = workingUrl[r.channelKey] ?: r.originalUrl, forcedMime = null,
                triedOtherFormat = false, triedFlv = false, triedPlainAgent = false, triedPlainDash = false, played = false,
                decoderInitRetries = 0, drmRetries = 0,
            )
        }
        // "Try again" also gives the box's own DRM security level another chance.
        request?.channelKey?.let { drmStages.remove(it) }
        failedAudioSignatures.clear()
        audioGuardSignature = null
        // Sound disabled after a decoder failure comes back too, as on a fresh play.
        if (soundOff) {
            soundOff = false
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build()
        }
        reconnector.reset()
        fallbackBudget.reset(SystemClock.elapsedRealtime())
        silentBudget.reset()
        _state.update { it.copy(error = null, issue = null, issueDetail = null, isBuffering = true) }
        // "Try again" may hand the picture to the system player again; a channel
        // learned to need it goes straight there.
        nativeNoPictureRetries = 0
        nativeSilentRounds = 0
        pendingNativeKind = null
        pendingNativeGeneric = false
        main.removeCallbacks(nativeSilentRetry)
        request?.channelKey?.let { nativeTriedKeys.remove(it); nativeUnavailable.remove(it); media3AfterNativeKeys.remove(it); scrambleFilteredKeys.remove(it); nativeRouteGate.clear(it) }
        val learnedNative = request?.let {
            (learnedNativeKind(nativeChannels, it.channelKey, listOf(it.url) + it.alternatives)
                ?: mStarNativeChannels[it.channelKey])
                ?.takeIf { kind ->
                    learnedNativeDirect(
                        kind, avs2Route(BuildConfig.AVS2_ROUTE), settings.avs.forceNativeAvs2,
                        TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind)),
                    )
                }
        }
        if (learnedNative != null) {
            parkNative()
            if (startNative(learnedNative, "try again through the system player", force = true)) return
        }
        // Unknown/non-AVS codec: "Try again" also goes straight to Media3
        // (no native probe); demux re-identifies AVS2/AVS3 and cuts over.
        // "Try again" gives the hardware decoder another chance before any software escape:
        // the player was built software-first, so it is rebuilt, not just restarted.
        if (decoderInitSoftwareEscape) { decoderInitSoftwareEscape = false; rebuildAndResume() } else startCurrent(keepPlace = true)
    }

    /**
     * The archived programme playing (start, stop), or null for live TV. Some providers hand catch-up as a
     * list the player reads as live — the duration it reports then covers the last few segments — so the
     * programme's own span is what the bar measures against.
     */
    @Volatile var archiveSpan: Pair<Long, Long>? = null

    /** The channel's live link while an archive plays: an archive form that is this link plus a query can be ignored. */
    @Volatile var archiveLive: String? = null

    /**
     * The same archive from a later start (epoch ms), as the caller's list of forms: a stream that can't seek (an Xtream or
     * Flussonic .ts archive) reopens at the place instead, since Media3 sends a seek in it back to its start (GitHub #105).
     */
    @Volatile var archiveFrom: ((startMs: Long) -> List<String>)? = null

    /**
     * Discussion #184: the archive playing is the programme on air, from its start, so its links end at "now": jumps stop
     * short of now, and a link that ends well behind now goes on from there (else the caller plays the channel live).
     */
    @Volatile var archiveToNow = false

    /** How far into the programme the archive link playing starts (it was reopened there). */
    private var archiveOffsetMs = 0L

    /** The archive playing can't seek (its timeline says so): jumps and reconnects reopen it at the place. */
    private var archiveUnseekable = false

    /**
     * Report 325: the archive comes as a live-style list that holds only what has played so far of a timeshift from the
     * programme (?utc=, EDEM-style servers): a jump past its end reopens the link there, as for a stream that can't seek.
     */
    private var archiveGrowing = false

    private fun noteArchiveSeekable(timeline: androidx.media3.common.Timeline) {
        if (archiveSpan == null || archiveUnseekable || timeline.isEmpty) return
        val w = timeline.getWindow(player.currentMediaItemIndex.coerceIn(0, timeline.windowCount - 1), androidx.media3.common.Timeline.Window())
        if (w.isPlaceholder) return
        if (w.isLive && w.isSeekable) {
            if (!archiveGrowing) app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(request?.url.orEmpty())} is a growing list: a jump past its end reopens the archive there")
            archiveGrowing = true
            return
        }
        if (w.isSeekable) return
        archiveUnseekable = true
        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(request?.url.orEmpty())} can't seek: a jump reopens the archive at that place")
    }

    /**
     * The archive link of the form playing now, from [targetMs] into the programme; null when there's no list to make it from.
     * [forwardFromMs]: a jump forward from there, which must not land back before it.
     */
    private fun archiveLinkAt(r: Request, targetMs: Long, forwardFromMs: Long? = null): Request? {
        val span = archiveSpan ?: return null
        val from = archiveFrom ?: return null
        fun form(startMs: Long) = runCatching { from(startMs) }.getOrNull()?.let { sameArchiveForm(it, r.alternatives.size) }
        var start = archiveReopenStart(span.first, span.second, targetMs, minutes = false, forwardFromMs)
        var link = form(start) ?: return null
        if (MINUTE_ARCHIVE.containsMatchIn(link)) {
            start = archiveReopenStart(span.first, span.second, targetMs, minutes = true, forwardFromMs)
            link = form(start) ?: return null
        }
        val url = if (r.url != r.originalUrl) StreamFallback.otherFormat(link) ?: link else link
        archiveOffsetMs = start - span.first
        app.tiviate.data.EventLog.note("Player", "Archive reopened ${archiveOffsetMs / 1000}s in: ${app.tiviate.data.Logs.archiveForm(url)}")
        return r.copy(url = url, originalUrl = link, archiveChecked = true)
    }

    /**
     * How far the archive link playing has got from where it starts: a live-style list that slides on (a timeshift) counts
     * from its first piece, not from where its window starts now; any other link is its own position.
     */
    private fun archiveLinkPositionMs(p: Player): Long {
        val t = p.currentTimeline
        if (t.isEmpty) return p.currentPosition
        val w = t.getWindow(p.currentMediaItemIndex.coerceIn(0, t.windowCount - 1), androidx.media3.common.Timeline.Window())
        return (if (w.isPlaceholder) 0 else w.positionInFirstPeriodMs.coerceAtLeast(0)) + p.currentPosition
    }

    /** Discussion #184: a link of the programme on air ended well behind "now": the archive reopens there for the next stretch. */
    private fun archiveGoesOnToNow(): Boolean {
        val r = request ?: return false
        val span = archiveSpan?.takeIf { archiveToNow } ?: return false
        val reached = archiveOffsetMs + archiveLinkPositionMs(player)
        if (!archiveGoesOn(span.first, span.second, archiveOffsetMs, reached, System.currentTimeMillis())) return false
        request = archiveLinkAt(r, reached) ?: return false
        reconnector.reset()
        startCurrent()
        return true
    }

    /**
     * #105 (Denio-7): the archive link that plays, from the programme's start (a link reopened later in the programme is
     * made again from its start), for recording the programme; null while no archive plays.
     */
    fun archiveLinkFromStart(): String? {
        val r = request ?: return null
        val span = archiveSpan ?: return null
        if (archiveOffsetMs == 0L && !archiveToNow) return r.url // (a link of the programme on air ends where "now" was)
        val link = archiveFrom?.let { runCatching { it(span.first) }.getOrNull() }?.let { sameArchiveForm(it, r.alternatives.size) } ?: return null
        return if (r.url != r.originalUrl) StreamFallback.otherFormat(link) ?: link else link
    }

    /** A jump waiting to reopen the archive (held arrows send several): where it lands, and where the first one began. */
    private var reopenAt: Pair<Long, Long>? = null

    private val reopenRunnable = Runnable {
        val (target, began) = reopenAt ?: return@Runnable
        reopenAt = null
        val moved = request?.let { archiveLinkAt(it, target, began.takeIf { target > it }) } ?: return@Runnable
        request = moved
        reconnector.reset()
        _state.update { it.copy(isBuffering = true, error = null, issue = null, issueDetail = null) }
        startCurrent()
    }

    /** The server answered every archive link with live TV (GitHub #31): the caller plays the channel live and says so. */
    var onArchiveIgnored: (() -> Unit)? = null

    /** A short message for the viewer (the caller shows it), such as a channel playing without its sound. */
    var onNotice: ((String) -> Unit)? = null

    /** This channel's sound can't be decoded by any decoder (report 293: AAC with 0 channels): it plays without it. */
    private var soundOff = false

    /**
     * Once an archive link's window is known (its timeline arrived): did the server ignore the archive query? Then the
     * next form, or the caller takes over. Checked once per link: a growing list (EDEM) changes its window all the time.
     */
    private fun checkArchiveWindow(timeline: androidx.media3.common.Timeline) {
        val r = request ?: return
        val span = archiveSpan ?: return
        if (r.archiveChecked || timeline.isEmpty) return
        val window = timeline.getWindow(player.currentMediaItemIndex.coerceIn(0, timeline.windowCount - 1), androidx.media3.common.Timeline.Window())
        if (window.durationMs == C.TIME_UNSET || window.durationMs <= 0) return // not known yet: the next update
        request = r.copy(archiveChecked = true)
        val now = System.currentTimeMillis()
        val form = app.tiviate.data.Logs.archiveForm(r.url)
        val list = archiveListNote(window.isLive, window.durationMs, window.windowStartTimeMs, span.first, now)
        // The programme on air was asked for up to "now" (discussion #184): a list that long is the archive, not a cut-off one.
        if (!archiveIgnored(r.url, archiveLive, window.isLive, window.durationMs, window.windowStartTimeMs, span.first, minOf(span.second, now), now)) {
            app.tiviate.data.EventLog.note("Player", "$form: playing as the archive ($list)")
            return
        }
        // No clock in the list: a timeshift server (?utc=, ?offset=&utcstart=) answers with a live-style list that starts at
        // the programme, and one that ignored the query with its live list (#31): the live list itself tells them apart.
        val live = archiveLive
        val hls = player.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest
        if (window.windowStartTimeMs == C.TIME_UNSET && hls != null && live != null) {
            val names = segmentNames(hls.mediaPlaylist.segments.map { it.url })
            val headers = r.headers + ("User-Agent" to r.userAgent)
            Thread {
                val liveNames = runCatching { liveSegmentNames(http, live, headers) }.getOrNull()
                main.post {
                    if (request?.url != r.url) return@post
                    when {
                        liveNames == null -> archiveIsLive(r, "$list; the live list didn't load to compare")
                        liveNames.none { it in names } -> app.tiviate.data.EventLog.note("Player", "$form: playing as the archive ($list, other segments than live TV: a timeshift from the programme)")
                        else -> archiveIsLive(r, "$list, the same segments as live TV")
                    }
                }
            }.start()
            return
        }
        archiveIsLive(r, list)
    }

    /** The server ignored the archive link: the next form, or the caller plays the channel live. */
    private fun archiveIsLive(r: Request, why: String) {
        val next = r.alternatives.firstOrNull()
        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)}: the server sent live TV, not the archive ($why)" + (next?.let { "; next: ${app.tiviate.data.Logs.archiveForm(it)}" } ?: ""))
        if (next != null) {
            request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
            startCurrent()
        } else {
            onArchiveIgnored?.invoke()
        }
    }

    override fun seekInfo(): SeekInfo? {
        if (nativeActive) {
            val duration = nativePlayer?.durationMs ?: -1L
            if (request == null || duration <= 0) return null
            val live = request?.film != true
            if (live && duration < MIN_REWIND_MS) return null
            return SeekInfo((nativePlayer?.positionMs ?: 0L).coerceIn(0, duration), duration, live, rewound = live && rewound)
        }
        val p = player
        // An archive knows its own span before the player has parsed anything: the bar is there from the
        // first moment of the stretch, so it does not blink away between one stretch and the next.
        archiveSpan?.let { span ->
            val total = (span.second - span.first).coerceAtLeast(1L)
            val at = reopenAt?.first ?: (archiveOffsetMs + archiveLinkPositionMs(p))
            return SeekInfo(at.coerceIn(0, total), total, live = false)
        }
        if (request == null || !p.isCurrentMediaItemSeekable) return null
        val duration = p.duration
        if (duration == C.TIME_UNSET || duration <= 0) return null
        val live = p.isCurrentMediaItemLive
        // A live list's last few segments aren't worth a bar; Tiviate's own buffer (Rewind live TV) has one from the start.
        val ownBuffer = bufferedLocal != null && bufferedLink == request?.url
        if (live && duration < MIN_REWIND_MS && !ownBuffer) return null
        return SeekInfo(p.currentPosition.coerceIn(0, duration), duration, live, rewound = live && rewound)
    }

    /** The viewer paused live TV or moved back in it: the bar's Live button and Options → Back to live show. */
    private var rewound = false

    override fun seekTo(positionMs: Long) {
        val info = seekInfo() ?: return
        if (nativeActive) {
            nativePlayer?.seekTo(positionMs.coerceIn(0, info.durationMs))
            return
        }
        // Discussion #184: in the programme on air, no nearer "now" than the archive may hold.
        val limit = archiveSpan?.takeIf { archiveToNow }?.let { onAirSeekLimit(it.first, System.currentTimeMillis()) } ?: info.durationMs
        val target = positionMs.coerceIn(0, minOf(info.durationMs, limit))
        // GitHub #105 (RWKomov): something sends an archive back to its start seconds after a jump; the report names the caller.
        val caller = if (target < 1_000 && info.positionMs > 10_000) " from " + Throwable().stackTrace.drop(1).take(4).joinToString(" < ") { "${it.className}.${it.methodName}:${it.lineNumber}" } else ""
        if (archiveSpan != null) app.tiviate.data.EventLog.note("Player", "Archive seek ${info.positionMs / 1000}s → ${target / 1000}s of ${info.durationMs / 1000}s$caller")
        // The programme on air too: its link ends where "now" was, and a reopened one starts later than the programme.
        if (archiveSpan != null && (archiveUnseekable || archiveGrowing || archiveToNow) && archiveFrom != null && request != null) {
            // A growing list: within what it holds, an ordinary seek (its window counts from where it now starts).
            val w = player.currentTimeline.takeUnless { it.isEmpty }?.getWindow(player.currentMediaItemIndex, androidx.media3.common.Timeline.Window())
            val held = w?.takeIf { !it.isPlaceholder && it.durationMs != C.TIME_UNSET }?.let { it.positionInFirstPeriodMs.coerceAtLeast(0) to it.durationMs }
            val local = target - archiveOffsetMs
            if (!archiveUnseekable && reopenAt == null && held != null && local in held.first..(held.first + held.second - 3_000)) {
                player.seekTo(local - held.first)
                return
            }
            reopenAt = target to (reopenAt?.second ?: info.positionMs)
            main.removeCallbacks(reopenRunnable)
            main.postDelayed(reopenRunnable, REOPEN_WAIT_MS)
            return
        }
        // Forward into the live end of a rewind window: back to the live edge (going back always goes back, even in a short window).
        val toEdge = info.live && target >= info.durationMs - LIVE_EDGE_MS && target > info.positionMs
        if (info.live) rewound = !toEdge
        if (toEdge) player.seekToDefaultPosition() else player.seekTo(target)
    }

    override fun seekBy(deltaMs: Long) {
        seekInfo()?.let { seekTo(it.positionMs + deltaMs) }
    }

    /**
     * Discussion #184: a speed other than 1× did nothing on some boxes. Sound passed through to the amplifier (on by
     * default) and tunnelled video play at 1× only, so for another speed the player is built again with the sound decoded
     * and no tunnelling; the next channel goes back to the viewer's settings.
     */
    private var speedChanged = false
    private var rebuildBeforeStart = false

    override fun setSpeed(speed: Float) {
        if (nativeActive) {
            nativePlayer?.setSpeed(speed)
            return
        }
        if (speed != 1f && !speedChanged && (settings.audioPassthrough || settings.tunneling)) {
            speedChanged = true
            app.tiviate.data.EventLog.note("Player", "Speed ${speed}×: sound decoded, no tunnelling, until the next channel")
            rebuildAndResume()
        } else if (speed == 1f && speedChanged) {
            // Back to 1×: the viewer's passthrough/tunnelling return now, not only
            // at the next channel.
            speedChanged = false
            rebuildAndResume()
        }
        player.setPlaybackSpeed(speed)
    }

    override val speed: Float get() = player.playbackParameters.speed

    override fun setSubtitleOffsetMs(offsetMs: Int) {
        subtitleOffsetUs = offsetMs * 1_000L
    }

    override val subtitleOffsetMs: Int get() = (subtitleOffsetUs / 1_000L).toInt()

    override fun stop() {
        tuneGeneration++
        bufferJob?.cancel(); bufferJob = null
        app.tiviate.data.PlaybackGate.tuningFinished()
        // Callers may arrive from a background coroutine (e.g. after a playlist sync): the player only runs on its own thread.
        if (Looper.myLooper() != player.applicationLooper) { main.post { stop() }; return }
        main.removeCallbacks(retryRunnable)
        main.removeCallbacks(nativeSilentRetry)
        main.removeCallbacks(reopenRunnable)
        reopenAt = null
        stopNative()
        multicastProxy.stop()
        scrambleProxy.stop()
        request = null
        pausedAtMs = null
        handingOver = false
        // No archive state outlives the stop: seekInfo() reads archiveSpan before
        // the request, so a stale span reported a seek bar for a stopped player.
        archiveSpan = null
        archiveLive = null
        archiveFrom = null
        archiveToNow = false
        archiveOffsetMs = 0
        archiveUnseekable = false
        archiveGrowing = false
        player.stop()
        player.clearMediaItems()
        _state.value = PlaybackState()
        liveBuffer?.clear()
        bufferedLocal = null
        bufferedLink = null
    }

    override fun release() {
        main.removeCallbacksAndMessages(null)
        nativePlayer?.stop()
        multicastProxy.stop()
        nativeKind = null
        liveBuffer?.clear()
        player.removeListener(listener)
        player.release()
    }

    // The system player chooses its own tracks; listing Media3's stale ones
    // would offer picks that do nothing.
    override fun audioTracks(): List<TrackOption> = if (nativeActive || codecFallbackActive) emptyList() else options(C.TRACK_TYPE_AUDIO)
    override fun textTracks(): List<TrackOption> = if (nativeActive || codecFallbackActive) emptyList() else options(C.TRACK_TYPE_TEXT)
    override fun videoTracks(): List<TrackOption> = if (nativeActive || codecFallbackActive) emptyList() else options(C.TRACK_TYPE_VIDEO)

    override fun selectVideo(option: TrackOption?) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (option == null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            // Returning to Automatic on TV re-asserts highest-quality-first.
            builder.setForceHighestSupportedBitrate(settings.highestQuality || BuildConfig.FORM_FACTOR == "tv")
        } else {
            val (group, index) = findTrack(option, C.TRACK_TYPE_VIDEO) ?: return
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        player.trackSelectionParameters = builder.build()
        restartIfTunneled()
    }

    /** True unless the viewer picked a fixed quality for this channel. */
    fun isAutoQuality(): Boolean = player.trackSelectionParameters.overrides.values.none { it.type == C.TRACK_TYPE_VIDEO }

    override fun stats(): PlaybackStats {
        if (nativeActive) {
            return PlaybackStats(
                videoCodec = nativeKind?.label,
                width = nativeWidth,
                height = nativeHeight,
                videoDecoder = "Android MediaPlayer (system native)",
                streamKind = request?.url?.let { streamKindOf(it) },
                tuneMs = tuneMs,
            )
        }
        val v = player.videoFormat
        val a = player.audioFormat
        return PlaybackStats(
            videoCodec = v?.let { codecName(it) },
            width = v?.width?.takeIf { it > 0 } ?: 0,
            height = v?.height?.takeIf { it > 0 } ?: 0,
            frameRate = v?.frameRate?.takeIf { it > 0 } ?: _state.value.frameRate,
            videoBitrate = v?.bitrate?.takeIf { it > 0 },
            audioCodec = a?.let { codecName(it) },
            audioChannels = a?.channelCount?.takeIf { it > 0 } ?: 0,
            sampleRate = a?.sampleRate?.takeIf { it > 0 } ?: 0,
            bufferedMs = player.totalBufferedDuration,
            droppedFrames = player.videoDecoderCounters?.droppedBufferCount ?: 0,
            bandwidthKbps = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(context).bitrateEstimate / 1000,
            hdrFormat = TvHdr.hdrLabel(v),
            colorFormat = TvHdr.colorLabel(v),
            videoDecoder = videoDecoderName?.let { name -> videoDecoderKind?.let { "$name ($it)" } ?: name },
            audioDecoder = audioDecoderName,
            streamKind = request?.url?.let { streamKindOf(it) },
            tuneMs = tuneMs,
        )
    }

    /** The shape of a link for the Stats overlay: scheme and container only, no host, path or token. */
    private fun streamKindOf(url: String): String? {
        val scheme = url.substringBefore("://", "").lowercase(Locale.ROOT)
        val path = url.substringBefore('?').lowercase(Locale.ROOT)
        return when {
            scheme == "rtp" || scheme == "udp" -> "${scheme.uppercase(Locale.ROOT)} multicast"
            scheme == "rtsp" || scheme == "rtmp" -> scheme.uppercase(Locale.ROOT)
            path.endsWith(".m3u8") || "/index.m3u8" in path -> "HLS"
            path.endsWith(".mpd") -> "DASH"
            path.endsWith(".flv") -> "FLV"
            path.endsWith(".ts") || path.endsWith("/mpegts") -> "MPEG-TS"
            scheme == "http" || scheme == "https" -> "HTTP stream"
            else -> null
        }
    }

    private fun codecName(f: Format): String =
        (f.codecs?.substringBefore('.')?.takeIf { it.isNotBlank() } ?: f.sampleMimeType?.substringAfter('/') ?: "?").uppercase(Locale.ROOT)

    override fun selectAudio(option: TrackOption) {
        failedAudioSignatures.clear() // a hand pick may retry a shape that failed automatically
        audioGuardSignature = null
        request?.channelKey?.let { key -> TextPick(option.language, option.label, option.formatKey).let { audioPicks[key] = it; savePick(AUDIO_PICK, key, it) } }
        app.tiviate.data.EventLog.note("Player", "Audio picked: ${option.label}")
        applyAudio(option)
    }

    /**
     * GitHub #172 (351740531): the sound and subtitles picked on each channel are kept on this device, so they come back
     * after Tiviate restarts too. shortcut: never trimmed (one short line per channel picked); trim if it grows large.
     */
    private val pickStore = context.getSharedPreferences("track_picks", Context.MODE_PRIVATE)

    private fun savePick(kind: Char, key: String, pick: TextPick?) = pickStore.edit().putString("$kind$key", pick?.encode().orEmpty()).apply()

    /** GitHub #134 (zlxyc): the sound track picked on each channel, put back when it plays again. */
    private val audioPicks = HashMap<String, TextPick>().apply {
        pickStore.all.forEach { (k, v) -> if (k.firstOrNull() == AUDIO_PICK) TextPick.decode(v as? String)?.let { put(k.drop(1), it) } }
    }
    private var audioChecked = false

    /**
     * Report 410 (yufeilai666): a live stream lists its tracks anew now and then (a new period), and Media3 drops a choice
     * made on the old list: the subtitles picked went back to CC seconds later. Once the channel's pick was put back, it is
     * put back again on a new list that lost it. Not the sound with tunnelling on, where a sound change restarts the stream.
     */
    private fun keepPicks() {
        val key = request?.channelKey ?: return
        if (subtitlesChecked) textPicks[key]?.let { pick -> matchPick(pick, options(C.TRACK_TYPE_TEXT))?.takeIf { !it.selected }?.let(::applyText) }
        if (audioChecked && !effectiveTunneling()) audioPicks[key]?.let { pick ->
            val match = matchPick(pick, options(C.TRACK_TYPE_AUDIO))?.takeIf { !it.selected } ?: return@let
            val (group, index) = findTrack(match, C.TRACK_TYPE_AUDIO) ?: return@let
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
                .build()
        }
    }

    /** The track a pick stands for: the same format, else the same language and name, else the same language. */
    private fun matchPick(pick: TextPick, options: List<TrackOption>): TrackOption? =
        options.firstOrNull { pick.formatKey.isNotEmpty() && it.formatKey == pick.formatKey }
            ?: options.firstOrNull { it.language == pick.language && it.label == pick.label }
            ?: options.firstOrNull { pick.language != null && it.language == pick.language }

    /** The channel's own sound choice, if it has one; false lets the defaults (surround first, language) decide. */
    private fun restoreAudio(): Boolean {
        val pick = request?.channelKey?.let { audioPicks[it] } ?: return false
        val options = options(C.TRACK_TYPE_AUDIO)
        if (options.isEmpty()) return true // its tracks aren't listed yet: again when they are
        audioChecked = true
        val match = matchPick(pick, options)
        if (match != null && !match.selected) applyAudio(match)
        return true
    }

    private fun applyAudio(option: TrackOption) {
        val (group, index) = findTrack(option, C.TRACK_TYPE_AUDIO) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
        restartIfTunneled()
    }

    /**
     * Tunneled playback can't swap one track in place on many TV chips: playback broke until the channel was changed
     * (Reddit). The stream restarts where it was, keeping the track just chosen (a channel change is what clears it).
     */
    private fun restartIfTunneled() {
        if (effectiveTunneling() && request != null) main.post { startCurrent(keepPlace = true) }
    }

    override fun selectText(option: TrackOption?) {
        request?.channelKey?.let { key -> option?.let { o -> TextPick(o.language, o.label, o.formatKey) }.let { textPicks[key] = it; savePick(TEXT_PICK, key, it) } }
        // A manual pick wins: the automatic choice must not replace it as more tracks arrive.
        subtitlesChecked = true
        applyText(option)
    }

    /** GitHub #126 (zlxyc): the subtitles picked on each channel (null = off), put back when it plays again. */
    private val textPicks = HashMap<String, TextPick?>().apply {
        pickStore.all.forEach { (k, v) -> if (k.firstOrNull() == TEXT_PICK) put(k.drop(1), TextPick.decode(v as? String)) }
    }

    /** A track picked by hand; stored as one line (an empty line: subtitles off). */
    internal data class TextPick(val language: String?, val label: String, val formatKey: String = "") {
        fun encode() = listOf(language.orEmpty(), label, formatKey).joinToString(SEP)

        companion object {
            private const val SEP = "\u001F"
            fun decode(line: String?): TextPick? = line?.takeIf { it.isNotEmpty() }?.split(SEP)?.takeIf { it.size == 3 }
                ?.let { (language, label, format) -> TextPick(language.ifEmpty { null }, label, format) }
        }
    }

    /** The channel's own subtitle choice, if it has one; false lets the defaults decide. */
    private fun restoreSubtitles(): Boolean {
        val key = request?.channelKey ?: return false
        if (!textPicks.containsKey(key)) return false
        val pick = textPicks[key]
        if (pick == null) {
            subtitlesChecked = true
            applyText(null)
            return true
        }
        // Its tracks may be listed a moment after the video's (a TS stream starts with a synthetic CC
        // track): wait for the picked one instead of giving up on the first list that has any text.
        // A language-less pick (closed captions) waits for its own track, not another undetermined one listed first.
        val match = matchPick(pick, options(C.TRACK_TYPE_TEXT)) ?: return true
        subtitlesChecked = true
        applyText(match)
        return true
    }

    private fun applyText(option: TrackOption?) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (option == null) {
            // Off is Off: a leftover override would come back the next time text is turned on.
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        } else {
            val (group, index) = findTrack(option, C.TRACK_TYPE_TEXT) ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        player.trackSelectionParameters = builder.build()
    }

    override fun bindView(view: PlayerView) {
        boundView = view
        if (nativeActive || codecFallbackActive) {
            view.player = null
            view.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
            nativePlayer?.attach(view)
            codecFallbackPlayer?.attach(view)
        } else {
            view.setShutterBackgroundColor(android.graphics.Color.BLACK)
            view.player = player
        }
    }

    private fun options(type: Int): List<TrackOption> {
        val out = ArrayList<TrackOption>()
        player.currentTracks.groups.forEachIndexed { gi, group ->
            if (group.type != type) return@forEachIndexed
            for (ti in 0 until group.length) {
                if (!group.isTrackSupported(ti)) continue
                val f = group.getTrackFormat(ti)
                val name = f.label ?: if (isClosedCaptions(f)) "CC" else f.language?.let { Locale.forLanguageTag(it).displayLanguage.takeIf(String::isNotBlank) } ?: "Track ${out.size + 1}"
                val label = when (type) {
                    C.TRACK_TYPE_AUDIO -> audioTrackLabel(f) ?: name
                    C.TRACK_TYPE_VIDEO -> listOfNotNull(
                        "${f.width} × ${f.height}".takeIf { f.width > 0 && f.height > 0 },
                        f.bitrate.takeIf { it > 0 }?.let { "%.1f Mbps".format(Locale.ROOT, it / 1_000_000f) },
                    ).joinToString(" · ").ifBlank { "Track ${out.size + 1}" }
                    else -> name
                }
                out += TrackOption(gi, ti, label, group.isTrackSelected(ti), f.language, trackKey(f))
            }
        }
        return out
    }

    /**
     * Resolve a picker entry against the *current* tracks. The entry may be old
     * (the list was read when the dialog opened, and tracks come and go as a
     * live stream is parsed), so the positional index is only trusted when it
     * still points at the same format; otherwise the format is searched for.
     */
    private fun findTrack(option: TrackOption, type: Int): Pair<Tracks.Group, Int>? {
        val groups = player.currentTracks.groups
        val direct = groups.getOrNull(option.groupIndex)
        if (direct != null && direct.type == type && option.trackIndex < direct.length &&
            trackKey(direct.getTrackFormat(option.trackIndex)) == option.formatKey
        ) {
            return direct to option.trackIndex
        }
        for (group in groups) {
            if (group.type != type) continue
            for (index in 0 until group.length) {
                if (trackKey(group.getTrackFormat(index)) == option.formatKey) return group to index
            }
        }
        return null
    }

    private fun Tracks.selectedFormat(type: Int): Format? {
        for (group in groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) if (group.isTrackSelected(i)) return group.getTrackFormat(i)
        }
        return null
    }


    companion object {
        /** Caps for the learned sets saved in the settings (#170): far above what a box learns, still bounded. */
        private const val MAX_AVOIDED_DECODERS = 128
        private const val MAX_TUNNELING_CHANNELS = 512
        private const val MAX_NATIVE_AVS2_CHANNELS = 1024
        private const val MAX_LEARNED_ROUTES = 512
        private const val MAX_HLS_READ_STREAM_CHANNELS = 512
        private const val LIVE_REJOIN_MS = 30_000L
        /** Live channels get a seek bar only when the provider keeps at least this much to rewind. */
        private const val MIN_REWIND_MS = 2 * 60_000L
        private const val LIVE_EDGE_MS = 10_000L
        /** Sound formats whose device decoders were seen to stall (report 318: Samsung's c2.dolby with Dolby Digital). */
        private val DEVICE_DECODED_SOUND = setOf(
            MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_AC4,
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_MPEG_L2,
        )
        private const val SAMSUNG_CODEC = "c2.sec."
        /** Whether the FFmpeg extension in this build decodes MP2 (it falls back to the device's decoder when not). */
        private val FFMPEG_MP2: Boolean by lazy {
            runCatching { androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_MPEG_L2) }.getOrDefault(false)
        }
        private const val BUSY_NOTICE = "Your account is busy on another device — waiting for it to free up…"

        private const val TS_PAYLOAD_READER_FLAGS =
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS

        // Closed captions ride inside the video, and IPTV streams seldom announce them: offer them anyway, as
        // ExoPlayer once did (Reddit, 5 Dec 2026). A channel without any shows nothing when they are chosen.
        private val TS_SUBTITLE_FORMATS = listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).build())

        private val EXTRACTORS = DefaultExtractorsFactory()
            .setTsExtractorFlags(TS_PAYLOAD_READER_FLAGS)
            .setConstantBitrateSeekingEnabled(true)
            .setTsSubtitleFormats(TS_SUBTITLE_FORMATS)

        fun audioBadge(f: Format): String? = listOfNotNull(audioCodec(f), audioChannels(f)).joinToString(" ").ifEmpty { null }

        /**
         * The selected track as the bottom menu names it: its own label/language first
         * (Now's four tracks are lang="aaa".."ddd", shown AAA..DDD), then codec/channels.
         * A DASH track may carry only a generic audio/mp4 mime with codecs="mp4a.40.2",
         * which left the badge empty and the button reading "Default" while a track played.
         */
        fun audioTrackLabel(f: Format): String? {
            val name = f.label?.takeIf(String::isNotBlank) ?: f.language?.takeIf(String::isNotBlank)?.let { lang ->
                val display = Locale.forLanguageTag(lang).displayLanguage
                if (display.isBlank() || display.equals(lang, ignoreCase = true)) lang.uppercase(Locale.ROOT) else display
            }
            return listOfNotNull(name, audioBadge(f)).joinToString(" · ").ifEmpty { null }
        }

        fun audioCodec(f: Format): String? = when (f.sampleMimeType) {
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_AC3 -> "Dolby Digital"
            MimeTypes.AUDIO_E_AC3 -> "Dolby Digital+"
            // JOC is the Atmos object layer over E-AC-3; TrueHD may carry Atmos too, but the
            // format alone does not say so, so only JOC is labelled Atmos.
            MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
            MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
            MimeTypes.AUDIO_AC4 -> "AC-4"
            MimeTypes.AUDIO_DTS -> "DTS"
            MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
            MimeTypes.AUDIO_DTS_X -> "DTS:X"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_MPEG_L2 -> "MP2"
            MimeTypes.AUDIO_OPUS -> "Opus"
            else -> if (TvAv3a.isAv3aMime(f.sampleMimeType)) "AV3A" else if (TvDra.isDraMime(f.sampleMimeType)) "DRA"
            else when (f.codecs?.substringBefore('.')?.lowercase(Locale.ROOT)) {
                "mp4a" -> "AAC"; "ac-3" -> "Dolby Digital"; "ec-3" -> "Dolby Digital+"; "ac-4" -> "AC-4"
                "dtsc", "dtse", "dtsh", "dtsl" -> "DTS"; "opus" -> "Opus"; "flac", "fLaC" -> "FLAC"
                else -> null
            }
        }

        fun undecodedName(encoding: Int): String = when (encoding) {
            C.ENCODING_AC3 -> "Dolby Digital"
            C.ENCODING_E_AC3 -> "Dolby Digital+"
            C.ENCODING_E_AC3_JOC -> "Dolby Atmos (passthrough)"
            C.ENCODING_AC4 -> "AC-4"
            C.ENCODING_DTS -> "DTS"
            C.ENCODING_DTS_HD -> "DTS-HD"
            C.ENCODING_DTS_UHD_P2 -> "DTS:X"
            C.ENCODING_DOLBY_TRUEHD -> "Dolby TrueHD"
            else -> "encoding $encoding"
        }

        fun audioChannels(f: Format): String? = when (f.channelCount) {
            1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; 10 -> "7.1.2"; Format.NO_VALUE -> null; else -> "${f.channelCount}ch"
        }
    }
}

/**
 * Audio sync: the picture follows the audio clock, so reporting the clock [offsetUs] ahead shows
 * pictures sooner, which makes the sound come later. Unknown positions pass through.
 */
/** The HLS playlist named tracks the stream doesn't carry (report #166): Media3 can't bind them. */
internal fun hlsTracksMismatch(error: PlaybackException): Boolean =
    generateSequence<Throwable>(error) { it.cause }.any { it.message?.contains("Unable to bind a sample queue to TrackGroup") == true }

/** A decoder of the sound (not the picture) failed to start or to decode (GitHub #88). */
internal fun audioDecoderFailed(error: PlaybackException): Boolean =
    error is androidx.media3.exoplayer.ExoPlaybackException && error.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER &&
        error.rendererFormat?.sampleMimeType?.let(MimeTypes::isAudio) == true

/** How a failed private sound track degrades; see Media3Engine.privateAudioDegrade. */
internal enum class PrivateAudioFallback { DRA_SOFTWARE, PICTURE_ONLY }

/**
 * DRA first tries libdra (once: [draAlreadySoftware] means that route is already the
 * one that failed); AV3A, and DRA with no software decoder bundled, play picture-only.
 * Any other sound keeps the generic recovery chain.
 */
internal fun privateAudioFallback(
    mimeType: String?,
    draAlreadySoftware: Boolean,
    draSoftwareAvailable: Boolean,
): PrivateAudioFallback? = when {
    TvDra.isDraMime(mimeType) ->
        if (!draAlreadySoftware && draSoftwareAvailable) PrivateAudioFallback.DRA_SOFTWARE
        else PrivateAudioFallback.PICTURE_ONLY
    TvAv3a.isAv3aMime(mimeType) -> PrivateAudioFallback.PICTURE_ONLY
    else -> null
}

/** A decoder of the picture (not the sound) failed to start or to decode. */
internal fun videoDecoderFailed(error: PlaybackException): Boolean =
    error is androidx.media3.exoplayer.ExoPlaybackException && error.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER &&
        error.rendererFormat?.sampleMimeType?.let(MimeTypes::isVideo) == true

/**
 * The decoder named by a decoder-init failure, or null. The engine's remembered decoder name is
 * only set on successful initialisation, so it cannot name the one that failed to initialise.
 */
internal fun failedDecoderName(error: PlaybackException): String? =
    generateSequence<Throwable>(error) { it.cause }
        .filterIsInstance<androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException>()
        .firstNotNullOfOrNull { it.codecInfo?.name ?: it.fallbackDecoderInitializationException?.codecInfo?.name }

internal fun shiftAudioClock(positionUs: Long, offsetUs: Long): Long =
    if (positionUs == AudioSink.CURRENT_POSITION_NOT_SET) positionUs else (positionUs + offsetUs).coerceAtLeast(0)

private fun isEnglish(language: String?) = language?.lowercase()?.let { it == "en" || it == "eng" || it.startsWith("en-") } == true

/** Of an archive's forms for a new start, the one in the place of the form playing now ([remaining] forms are still to try after it). */
internal fun sameArchiveForm(links: List<String>, remaining: Int): String? = links.getOrNull(links.size - 1 - remaining)

/** Xtream's archive links (/timeshift/…/Y-m-d:H-M/…, timeshift.php) start on whole minutes. */
private val MINUTE_ARCHIVE = Regex("""/timeshift/[^/?]+/[^/?]+/\d+/\d{4}-\d{2}-\d{2}:\d{2}-\d{2}/|/timeshift\.php\?""")

/** How long a jump in an archive that can't seek waits for the next one (a held arrow) before the archive reopens. */
private const val REOPEN_WAIT_MS = 700L

/** Discussion #184: how near "now" the programme on air plays from the archive (the server may not hold the last moments yet). */
private const val ARCHIVE_EDGE_MS = 60_000L

/** Discussion #184: how far into the programme on air from [spanStart] a jump may go: a little short of "now". */
internal fun onAirSeekLimit(spanStart: Long, nowMs: Long): Long = (nowMs - ARCHIVE_EDGE_MS - spanStart).coerceAtLeast(0)

/**
 * Discussion #184: a link of the programme on air (from [spanStart] to [spanEnd]) that began [linkStartMs] into it ended
 * [reachedMs] in. True: the archive goes on from there, still minutes behind "now". False: near now or at the programme's
 * end the channel plays live; so it does after a link that stopped within its first minute (trouble, not the end of what
 * the archive holds), rather than opening the same place again and again.
 */
internal fun archiveGoesOn(spanStart: Long, spanEnd: Long, linkStartMs: Long, reachedMs: Long, nowMs: Long): Boolean =
    reachedMs - linkStartMs >= ARCHIVE_EDGE_MS && spanStart + reachedMs < minOf(spanEnd, nowMs) - 2 * ARCHIVE_EDGE_MS

/**
 * Where a reopened archive starts (epoch ms), [targetMs] into the programme from [spanStart] to [spanEnd]: inside it, and on
 * a whole minute for links that name no seconds ([minutes]). A jump forward from [forwardFromMs] that a whole minute would
 * send back to or before that place goes on to the next minute.
 */
internal fun archiveReopenStart(spanStart: Long, spanEnd: Long, targetMs: Long, minutes: Boolean, forwardFromMs: Long?): Long {
    val last = maxOf(spanStart, spanEnd - 60_000)
    var start = (spanStart + targetMs.coerceAtLeast(0)).coerceIn(spanStart, last)
    if (minutes) {
        start = start / 60_000 * 60_000
        if (forwardFromMs != null && start <= spanStart + forwardFromMs) start += 60_000
    }
    return start.coerceIn(spanStart, last)
}

/** Subtitles on by default? Only for English sound, when the setting is on and "for all channels" is not deciding. */
/**
 * A server that ignores an archive's query (?utc=, playseek=) answers with its live window, so what plays is "now", not the
 * programme (GitHub #31, Markíza). Only the live link plus a query is judged: dedicated archive paths (timeshift_abs,
 * /timeshift/) can look live and are real archives. A growing list from the programme's start (EDEM) is long enough; a
 * sealed playseek answer comes as a "recording", then a fraction of the programme's length gives it away.
 */
internal fun archiveIgnored(
    formUrl: String, liveUrl: String?, isLive: Boolean, windowMs: Long, windowStartMs: Long, programmeStartMs: Long, programmeEndMs: Long, nowMs: Long,
): Boolean {
    if (liveUrl == null || formUrl == liveUrl || formUrl.substringBefore('?') != liveUrl.substringBefore('?')) return false
    val age = nowMs - programmeStartMs
    if (age < 10 * 60_000 || windowMs <= 0) return false
    // A list with a clock (EXT-X-PROGRAM-DATE-TIME, DASH): live TV when it starts nearer now than the programme. A
    // timeshift (Flussonic ?utc=) or a growing list (EDEM) starts at the programme, however short or live-style it is.
    if (isLive && windowStartMs != C.TIME_UNSET) return windowStartMs > programmeStartMs + age / 2
    if (isLive) return windowMs < age / 2
    // A recording much shorter than the programme: live TV only when Tiviate sealed the list (a playseek link,
    // SealCatchupInterceptor); any other short recording is a short archive and plays.
    val sealed = formUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) && Regex("""[?&]playseek=""").containsMatchIn(formUrl)
    return sealed && windowMs < (programmeEndMs - programmeStartMs) / 4
}

/** For the log (D#99): what the archive link answered, "live-style list, 1 min, starts 4 min ago (the programme 277 min ago)". */
internal fun archiveListNote(isLive: Boolean, windowMs: Long, windowStartMs: Long, programmeStartMs: Long, nowMs: Long): String {
    fun min(ms: Long) = if (ms < 120_000) "${ms / 1000} s" else "${ms / 60_000} min"
    val kind = if (isLive) "live-style list" else "recording"
    val start = if (windowStartMs == C.TIME_UNSET) "no clock" else "starts ${min(nowMs - windowStartMs)} ago"
    return "$kind, ${min(windowMs)}, $start; the programme began ${min(nowMs - programmeStartMs)} ago"
}

/** A segment list's file names, without their queries (tokens change from one list to the next). */
internal fun segmentNames(urls: List<String>): Set<String> = urls.map { it.substringBefore('?').substringAfterLast('/') }.filter { it.isNotEmpty() }.toSet()

/** The segment names of the channel's live HLS list (its first variant when [url] is a master list); null when it isn't HLS. */
internal fun liveSegmentNames(http: OkHttpClient, url: String, headers: Map<String, String>): Set<String>? {
    val client = http.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
    fun get(u: String): String = client.newCall(okhttp3.Request.Builder().url(u).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { it.body?.string().orEmpty() }
    fun lines(text: String) = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
    var text = get(url)
    if (!text.trimStart().startsWith("#EXTM3U")) return null
    if ("#EXT-X-STREAM-INF" in text) {
        val variant = lines(text).firstOrNull() ?: return null
        text = get(java.net.URI(url).resolve(variant).toString())
    }
    return segmentNames(lines(text))
}

/**
 * Report 319 (Pluto TV from a public list, stalling after a minute): such lists carry a fixed sid and deviceId that
 * everyone using the list shares, and Pluto builds each session's stream (with its adverts) by them. Each playback gets
 * its own sid, and this app run its own deviceId. Other hosts' links are left as they are.
 */
internal fun withOwnPlutoSession(url: String, sid: String, deviceId: String = PLUTO_DEVICE): String {
    val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
    if (!(host == "pluto.tv" || host.endsWith(".pluto.tv")) || '?' !in url) return url
    return url.replace(Regex("([?&]sid=)[^&#]*"), "\$1$sid").replace(Regex("([?&]deviceId=)[^&#]*"), "\$1$deviceId")
}

private val PLUTO_DEVICE = java.util.UUID.randomUUID().toString()

/** The player's buffer limit for a heap of [heapMax] bytes: a quarter of it, between 16 MB and Media3's own ~144 MB. */
private const val AUDIO_PICK = 'a'
private const val TEXT_PICK = 't'

/** " ExoPlayerLib/1.11.1" in a User-Agent (GitHub #174). */
internal val EXO_AGENT = Regex("""\s*ExoPlayerLib/\S+""")

/** The stream's bytes weren't a format or list the player reads (as when a server sends a web page instead). */
internal fun unreadable(error: PlaybackException) = error.errorCode in setOf(
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
)

internal fun bufferLimitBytes(heapMax: Long): Int = (heapMax / 4).coerceIn(16L shl 20, 144L shl 20).toInt()

/** The HTTP status behind a playback error, if the server gave one. */
internal fun httpStatus(error: Throwable): Int? {
    var t: Throwable? = error
    while (t != null) {
        if (t is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return t.responseCode
        // OkHttp turns a panel's 407 (its connection limit) into an error before there's a response: it read as "Can't
        // reach the stream" in 11 reports. As the code it is, it's "account in use elsewhere", with its longer retries.
        if (t is java.net.ProtocolException && t.message?.contains("HTTP_PROXY_AUTH (407)") == true) return 407
        t = t.cause
    }
    return null
}

/**
 * One log line on a channel's tracks: "*" on the ones playing, "(can't play)" on those this device can't decode. A report
 * then shows why a channel is silent or keeps one language (TOX3 reports, 5-6 Dec 2026).
 */
internal fun describeTracks(tracks: Tracks): String {
    fun of(type: Int): List<String> = tracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).map { i ->
            val f = g.getTrackFormat(i)
            val mime = f.sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT) ?: "?"
            val about = when (type) {
                C.TRACK_TYPE_VIDEO -> listOfNotNull(mime, "${f.width}×${f.height}".takeIf { f.width > 0 && f.height > 0 }, TvHdr.hdrLabel(f))
                C.TRACK_TYPE_AUDIO -> listOfNotNull(Media3Engine.audioCodec(f) ?: mime, Media3Engine.audioChannels(f), f.language)
                else -> listOf(f.language ?: mime)
            }
            // "Beyond specs": past what the decoder declares (level, size), yet it usually plays; Fire TV's HEVC said "can't play"
            // in every report while it played (reports 255–295).
            val support = when { g.isTrackSupported(i) -> null; g.isTrackSupported(i, true) -> "(beyond specs)"; else -> "(can't play)" }
            (about + listOfNotNull("*".takeIf { g.isTrackSelected(i) }, support)).joinToString(" ")
        }
    }
    val subtitles = of(C.TRACK_TYPE_TEXT)
    return listOfNotNull(
        "video " + of(C.TRACK_TYPE_VIDEO).joinToString(", ").ifEmpty { "none" },
        "audio " + of(C.TRACK_TYPE_AUDIO).joinToString(", ").ifEmpty { "none" },
        subtitles.takeIf { it.isNotEmpty() }?.let { "subtitles " + it.joinToString(", ") },
    ).joinToString("; ")
}

internal fun autoSubtitles(audioLanguage: String?, enabled: Boolean, forAll: Boolean): Boolean =
    enabled && !forAll && isEnglish(audioLanguage)

/** The playable tracks of one type. */
internal fun androidx.media3.common.Tracks.formats(type: Int): List<Format> =
    groups.filter { it.type == type }.flatMap { g -> (0 until g.length).filter(g::isTrackSupported).map(g::getTrackFormat) }

internal fun isClosedCaptions(f: Format): Boolean =
    listOf(f.sampleMimeType, f.codecs).any { it == MimeTypes.APPLICATION_CEA608 || it == MimeTypes.APPLICATION_CEA708 }

/**
 * Identity of a track format, used to re-find it after the track list changed. id (the TS PID for DVB)
 * and roleFlags tell apart two tracks of the same language (e.g. normal + hearing-impaired); size,
 * bitrate and frame rate tell apart adaptive renditions that share codec/id/label (picking a quality
 * otherwise re-found the first rendition), channel count/sample rate likewise for sound.
 */
internal fun trackKey(f: Format): String =
    listOf(
        f.sampleMimeType, f.codecs, f.language, f.label, f.id, f.roleFlags.toString(),
        f.width.toString(), f.height.toString(), f.bitrate.toString(), f.frameRate.toString(),
        f.channelCount.toString(), f.sampleRate.toString(),
    ).joinToString("|") { it ?: "" }

/** Which subtitle track: English first, then one without a language; none otherwise. */
internal fun pickSubtitle(languages: List<String?>): Int? =
    languages.indexOfFirst(::isEnglish).takeIf { it >= 0 } ?: languages.indexOfFirst { it == null || it == "und" }.takeIf { it >= 0 }

/**
 * Media3 reads an HLS segment for only the codecs its playlist names: AAC sound in a playlist that names only the video is
 * left out (Raima's TOX3, reports #152 #153). For the second try on such a link, the segments are read for what they hold.
 * Used when the subtitle clock setting is off; with it on, [SubtitleClockHlsExtractorFactory] does the same and guards subtitles.
 */
private object HlsIgnoringPlaylistCodecs : androidx.media3.exoplayer.hls.HlsExtractorFactory by androidx.media3.exoplayer.hls.HlsExtractorFactory.DEFAULT {
    override fun createExtractor(
        uri: android.net.Uri, format: androidx.media3.common.Format, muxedCaptionFormats: List<androidx.media3.common.Format>?,
        timestampAdjuster: androidx.media3.common.util.TimestampAdjuster, responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: androidx.media3.extractor.ExtractorInput, playerId: androidx.media3.exoplayer.analytics.PlayerId,
    ) = androidx.media3.exoplayer.hls.HlsExtractorFactory.DEFAULT.createExtractor(
        uri, format.buildUpon().setCodecs(null).build(), muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId,
    )
}

/**
 * A live stream opened as it comes, its length unknown (report #234). With a length, Media3's TS reader jumps to the stream's
 * "end" to measure it: a second connection, which a live server answers with the stream from its start, and Media3 skips
 * through that until the watchdog starts over, every 20 s, with no error. VLC never asks for the end.
 */
@OptIn(UnstableApi::class)
private class LengthUnknown(private val upstream: androidx.media3.datasource.DataSource) : androidx.media3.datasource.DataSource by upstream {
    override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
        upstream.open(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }
}

/** Live HLS target offset: see startCurrent. 6 s, snapped by Media3 to a segment start. */
internal const val HLS_LIVE_TARGET_OFFSET_MS = 6_000L

/** Live RTSP UDP-silence before RTP-over-TCP retry (Media3 default 8 s): see startCurrent. */
internal const val RTSP_UDP_FALLBACK_TIMEOUT_MS = 4_000L

/**
 * Start/restart buffered-media thresholds (ms) for [preset] (live HLS, paced
 * progressive TS/FLV/RTSP, and film/archive/file containers alike; name kept
 * from the HLS-first version): Small/Medium
 * picture on 400 ms and resume on 800 ms instead of the preset's 500/1000 and
 * 800/1500 -- the segment download itself is the wait on a pacing local proxy, so
 * every 100 ms of threshold is 100 ms of spinner. Large/Very large are the
 * viewer's weak-connection choice and keep their thresholds exactly (0 = preset).
 * Pure, for tests.
 */
internal fun hlsFastStartThresholds(preset: app.tiviate.data.BufferPreset): Pair<Int, Int> = when (preset) {
    app.tiviate.data.BufferPreset.SMALL, app.tiviate.data.BufferPreset.MEDIUM -> 400 to 800
    app.tiviate.data.BufferPreset.LARGE, app.tiviate.data.BufferPreset.VERY_LARGE -> 0 to 0
}

/**
 * The preset's [DefaultLoadControl], except a fast-start source may start/resume
 * once [thresholdMs] of media is buffered (0 disables, and DASH/DRM always see
 * the delegate's own decision).
 * Loading itself (how much to fetch ahead, back buffer, allocator) is the
 * delegate's unchanged, so no extra segment connection is ever opened.
 */
@OptIn(UnstableApi::class)
private class HlsFastStartLoadControl(
    private val delegate: LoadControl,
    private val thresholdMs: (rebuffering: Boolean) -> Int,
) : LoadControl by delegate {
    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val threshold = thresholdMs(parameters.rebuffering)
        if (threshold > 0 && parameters.playWhenReady && parameters.bufferedDurationUs >= threshold * 1_000L) return true
        return delegate.shouldStartPlayback(parameters)
    }
}

/**
 * Playlist tracker whose primary variant is the highest-bitrate one. Media3
 * picks the primary playlist (the one loaded first, for the timeline) by the
 * bandwidth estimate, which starts low; with highest quality forced (TV, or
 * the viewer's switch) track selection then chooses the top variant anyway,
 * so its playlist was fetched second, serially, before any segment. Reporting
 * a high estimate to the tracker only aligns the first fetch with the variant
 * that will actually play -- quality, ABR and the player's own bandwidth
 * meter are untouched, and no second stream connection is opened.
 */
@OptIn(UnstableApi::class)
private object HighestPrimaryPlaylistTrackerFactory : HlsPlaylistTracker.Factory {
    override fun createTracker(
        dataSourceFactory: androidx.media3.exoplayer.hls.HlsDataSourceFactory,
        loadErrorHandlingPolicy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy,
        playlistParserFactory: androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory,
        cmcdConfiguration: androidx.media3.exoplayer.upstream.CmcdConfiguration?,
        downloadExecutorSupplier: com.google.common.base.Supplier<androidx.media3.exoplayer.util.ReleasableExecutor>?,
    ): HlsPlaylistTracker {
        val delegate = DefaultHlsPlaylistTracker.FACTORY.createTracker(
            dataSourceFactory, loadErrorHandlingPolicy, playlistParserFactory, cmcdConfiguration, downloadExecutorSupplier,
        )
        return object : HlsPlaylistTracker by delegate {
            override fun start(
                initialPlaylistUri: android.net.Uri,
                eventDispatcher: androidx.media3.exoplayer.source.MediaSourceEventListener.EventDispatcher,
                primaryPlaylistListener: HlsPlaylistTracker.PrimaryPlaylistListener,
                bandwidthMeter: BandwidthMeter,
            ) {
                delegate.start(initialPlaylistUri, eventDispatcher, primaryPlaylistListener, HighEstimateBandwidthMeter(bandwidthMeter))
            }
        }
    }
}

/** The real meter for transfers/listeners; only the estimate the tracker reads is high. */
@OptIn(UnstableApi::class)
private class HighEstimateBandwidthMeter(private val delegate: BandwidthMeter) : BandwidthMeter by delegate {
    override fun getBitrateEstimate(): Long = 100_000_000L
}
