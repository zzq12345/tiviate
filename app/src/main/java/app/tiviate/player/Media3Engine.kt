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
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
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

    /** Channels whose AVS2 picture the system player showed: kept on this box (AppSettings.avs), across restarts. */
    var onLearnedNativeAvs2: ((Set<String>) -> Unit)? = null

    private fun persistNativeAvs2() {
        // Learned channels are kept whichever way the global native decoding
        // switch stands: with it off they (and MStar AVS2) are the only
        // channels that still go straight to the system player.
        onLearnedNativeAvs2?.invoke(nativeChannels.keys.take(MAX_NATIVE_AVS2_CHANNELS).toSet())
    }
    @Volatile private var videoDecoderName: String? = null
    @Volatile private var videoDecoderKind: String? = null
    @Volatile private var audioDecoderName: String? = null
    /** Tune to first playing picture of the current request, for the Stats overlay; null until it plays. */
    @Volatile private var tuneMs: Long? = null
    /**
     * Video decoders that gave a channel's pictures out of order (GitHub #170): that channel gets the next one, for this run
     * of the app. By channel: kept for all of them, one such channel took the device's decoder from every other until
     * Tiviate was started again (discussion #224).
     */
    private val avoidedByChannel = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    /** Those of the channel the player is built for. Before the player: buildPlayer()'s choice of decoder reads it. */
    @Volatile private var avoidedNow: Set<String> = emptySet()
    /** TS and HLS channels whose interlaced pictures go to the decoder with both fields in one input (WholePictures.kt), for this run. */
    private val fieldsTogether = mutableSetOf<String>()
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
    /** Channels whose pictures are put in order after the decoder ([OrderedCodec]), and how many are kept back for it, for this run. */
    private val putInOrder = HashMap<String, Int>()
    /** For the channel playing now; read on the playback thread. */
    @Volatile private var keptForOrder = 0
    /** Channels too far out of order to be put in order that had a fresh decoder of the same kind, and when, for this run. */
    private val freshForOrder = HashMap<String, Long>()
    /**
     * A decoder handed on from the channel before gave no picture on this device: each channel gets its own from now on.
     * shortcut: for this run of the app; keep it on the device if reports show the first wait at every start.
     */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var decoderEachChannel = false
    /**
     * Reports 642, 649, 654, 680, 694, 695 and 709 (Android 14, c2.amlogic): a decoder kept from the channel before broke in up
     * to one of three changes to a picture of another size ("Error 0x80000000"), hardly ever with the same size or a new
     * decoder. Amlogic and Nvidia get a new one from the start ([needsNewDecoderForSize]); any other device learns this from its
     * first failure, and keeps it.
     */
    private val decoderPrefs get() = context.getSharedPreferences("decoders", Context.MODE_PRIVATE)
    @androidx.annotation.VisibleForTesting
    @Volatile internal var newDecoderForSize = decoderPrefs.getBoolean("new_for_size", false)
    /**
     * Reports 657 and 667 (Fire TV, MediaTek): given the two fields of an interlaced picture one by one, the decoder makes two
     * pictures of each, 100 a second, and falls behind. Learned once a channel that jerked played well with its fields together.
     */
    @Volatile private var joinAllFields = decoderPrefs.getBoolean("join_fields", false)
    /** The channel playing now goes on with the decoder of the one before. */
    private var videoDecoderKept = false
    /** What a channel whose picture jerked was started again with: learned for the others once it plays well ([jerkCured]). */
    private class JerkCure(val key: String, val newDecoder: Boolean, val fields: Boolean)
    private var jerkCure: JerkCure? = null
    /** Channels started again for it once in this run: a box too slow for a channel isn't helped by a second time. */
    private val jerkTried = mutableSetOf<String>()
    /** The channel playing now was given the last one's decoder although its picture has another size. */
    @Volatile private var keptOverSize = false
    /** What the video decoder had taken, and since when no more ([noPictureOutput]). */
    private var takenBefore = 0
    private var takenSinceMs = 0L
    private val answers = AnswerWatch()
    /** Channels on which the playback thread hung once. */
    private val hungChannels = mutableSetOf<String>()
    private val bitrate = BitrateMeter()
    private var playedMs = 0L
    private var lastTickMs = 0L
    private var noStillNoted = false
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
    /** Reports 278, 279, 330: the source playing reads an HLS list as one TS stream ([HlsAsTsDataSource]); and the channels that failed so. */
    private var allAudioPath = false
    // Report 409: kept by channel, not link: a link with a new token each tune was tried (and waited for) every time.
    /**
     * Channels whose "every sound track" reading failed: the usual HLS player at once. Kept for a week across restarts
     * (reports 427, 479: each start of the app spent 5 s failing on the same channel first).
     */
    private val allAudioPrefs by lazy { context.getSharedPreferences("hls_all_audio", android.content.Context.MODE_PRIVATE) }
    private val allAudioFailed: MutableSet<String> by lazy {
        val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
        allAudioPrefs.getStringSet("failed", emptySet()).orEmpty()
            .mapNotNull { e -> e.substringBefore('|').toLongOrNull()?.takeIf { it > weekAgo }?.let { e.substringAfter('|') } }.toHashSet()
    }

    private fun rememberAllAudioFailed(channelKey: String) {
        allAudioFailed += channelKey
        val now = System.currentTimeMillis()
        val weekAgo = now - 7 * 86_400_000L
        val kept = allAudioPrefs.getStringSet("failed", emptySet()).orEmpty()
            .filter { e -> e.substringBefore('|').toLongOrNull()?.let { it > weekAgo } == true && e.substringAfter('|') != channelKey }
            .takeLast(500)
        allAudioPrefs.edit().putStringSet("failed", (kept + "$now|$channelKey").toSet()).apply()
    }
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
    /** Channels the system player actually showed a picture for: straight there next tune,
     * switch on or off (off: only these and MStar AVS2 go native). Restored from
     * [AppSettings.avs], so a restart does not re-learn them. */
    private val nativeChannels = HashMap<String, TvAvs.Kind>(
        settings.avs.nativeAvs2Channels.associateWith { TvAvs.Kind.AVS2 }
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
        val learned = nativeChannels[r.channelKey] ?: mStarNativeChannels[r.channelKey] ?: pendingNativeKind
        if (learned == null && !pendingNativeGeneric && r.channelKey !in nativeLiveChannels) return
        nativeNoPictureRetries = 0
        nativeOriginalMulticastTried = false
        nativeHttpFallbackTried = false
        // Buffering, never an error card, while the silent retry is owed.
        _state.update { it.copy(isBuffering = true, issue = null, issueDetail = null, error = null, retrying = 0) }
        if (!startNative(learned, "silent retry after black tune; no error card", force = true)) {
            main.postDelayed(nativeSilentRetry, 1_500L)
        }
    }

    /** Owe this channel a silent native re-tune instead of an error card (zap must not flash one). */
    private fun scheduleSilentNativeRetry(kind: TvAvs.Kind?, why: String, delayMs: Long = 600L) {
        val r = request ?: return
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

    internal fun gaveUp(issue: PlaybackIssue, detail: String?) {
        // Both libraries have had this live channel this tune (native first,
        // Media3 second) and neither pictured: no error card on zap --
        // silently go round again (private route, then public) until the
        // picture lands or the viewer zaps away. DASH/DRM never enter the
        // native route, so their settled card/failover path is untouched.
        val r = request
        if (r != null && archiveSpan == null && !r.channelKey.startsWith(VOD_KEY) &&
            r.channelKey in media3AfterNativeKeys && settings.avs.globalNativeDecoding &&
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
        if (!mpvTried && settings.secondPlayer && secondPlayerHelps(issue) && secondPlayerFits() && startMpv("the usual player gave up: ${issue.name.lowercase()}")) return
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
        dropHeldPicture()
        _state.update {
            it.copy(isBuffering = false, isPlaying = false, issue = issue, issueDetail = detail, error = issue.title, notice = null, retrying = 0)
        }
    }

    /** Bytes the channel's own connections brought since the last tick; counted on the loading threads. */
    private val arrivedBytes = java.util.concurrent.atomic.AtomicLong()
    private val arrivals = object : androidx.media3.datasource.TransferListener {
        override fun onTransferInitializing(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferStart(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) = Unit
        override fun onBytesTransferred(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
            arrivedBytes.addAndGet(bytesTransferred.toLong())
        }
        override fun onTransferEnd(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) = Unit
    }

    private val emptyBuffer = EmptyBufferWatch()

    /** What an HLS channel's list looks like, for the log. */
    private fun listNote(p: ExoPlayer): String = (p.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest)?.mediaPlaylist?.let { l ->
        "; list from ${l.mediaSequence}, ${l.segments.size} parts of ${l.durationUs / 1_000} ms in all, ${l.segments.lastOrNull()?.relativeDiscontinuitySequence ?: 0} breaks, " +
            "${l.segments.count { it.hasGapTag }} gaps, ${if (l.hasProgramDateTime) "with" else "without"} a clock"
    }.orEmpty()

    private val tick = object : Runnable {
        override fun run() {
            // Not elapsedRealtime: a device that slept has kept nobody waiting.
            if (request == null || mpvActive) answers.reset()
            else if (answers.onSample(SystemClock.uptimeMillis()) { answer -> android.os.Handler(player.playbackLooper).post { answer() } }) playerHung()
            val p = player
            // The system player owns the picture now: the Media3 watches below
            // would read a stopped ExoPlayer and "recover" over it.
            if (nativeActive || codecFallbackActive) {
                main.postDelayed(this, 1_000)
                return
            }
            if (request != null && pausedAtMs == null) {
            val came = arrivedBytes.getAndSet(0)
            measureBitrate(p, came)
            if (request != null && pausedAtMs == null && !mpvActive) {
                val buffering = p.playbackState == Player.STATE_BUFFERING
                // Logged: these restarts were silent, and a loop of them (report #234) left nothing to go on.
                val arriving = came > 0 && p.totalBufferedDuration < 5_000
                val loaded = p.totalBufferedDuration
                val given = listOfNotNull(p.videoDecoderCounters, p.audioDecoderCounters).sumOf { it.ensureUpdated(); it.queuedInputBufferCount }
                if (emptyBuffer.onSample(buffering && request?.played == true && loaded >= settings.bufferPreset.restartMs + 2_000, given)) {
                    loadControl?.untrueMs = loaded
                    app.tiviate.data.EventLog.note("Player", "$loaded ms count as loaded and nothing of it reaches the decoders: loading goes on (${decoderCounts(p)}${listNote(p)})")
                }
                if (reconnector.onSample(SystemClock.elapsedRealtime(), p.isPlaying, buffering, p.currentPosition, arriving)) {
                    val r = request
                    if (r != null && leaveAllAudioPath(r, "stuck loading for ${settings.stuckRestartSec} s")) Unit
                    else if (r != null && archiveSpan != null && !r.played && r.alternatives.isNotEmpty()) {
                        // GitHub #105 (iLook): archive-…m3u8 answered with a list that then never loaded, and only that link was
                        // tried again; timeshift_rel-… worked. An archive link that never started gives way to the next form.
                        main.removeCallbacks(retryRunnable)
                        reconnector.reset()
                        val next = r.alternatives.first()
                        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)} never started; next: ${app.tiviate.data.Logs.archiveForm(next)}")
                        _state.update { it.copy(retrying = 0, notice = null) }
                        request = r.copy(url = next, originalUrl = next, forcedMime = null, alternatives = r.alternatives.drop(1))
                        startCurrent()
                    } else {
                        app.tiviate.data.EventLog.note("Player", (if (buffering) "Stuck loading for ${settings.stuckRestartSec} s (retry ${reconnector.attempt}, ${p.totalBufferedDuration} ms buffered)" else "Picture stuck for 10 s (retry ${reconnector.attempt})") + "; " + decoderCounts(p))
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
                        if (now - avsStuckSinceMs >= 6_000) {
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
                if (buffering && request?.played == false && SystemClock.elapsedRealtime() - requestedAtMs >= 3_000 && p.totalBufferedDuration >= 5_000) { noPictureInput(p); noPictureOutput() }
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
                // 1080i50 stutter with data buffered: decoder/deinterlace path, not network.
                // Also watched while a software decoder is in use: that is exactly the slideshow
                // (Sony, Hong Kong DTMB), and stutterFallback routes back to the chip from there.
                // Effective tunneling only: useTunneling can be on while an AVS software forcing
                // silently disables it in the track selector, which must not blind this watch.
                if (video != null && !(settings.useTunneling && !TvAvs.anySoftwareForced()) && !settings.preferSoftwareVideo) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (shown != null && droppedWatch.onSample(SystemClock.elapsedRealtime(), p.isPlaying, droppedFrames, shown, p.totalBufferedDuration)) {
                        stutterFallback("dropped $droppedFrames frames with ${p.totalBufferedDuration} ms buffered")
                    }
                }
                // 1080i50/60 broadcast (Hong Kong DTMB): tunnel from the start so the chip
                // deinterlaces at field rate; waiting for stutter left lips moving slowly
                // against the sound at half rate. Once per channel; a frozen tunnelled
                // picture unlearns it above. Progressive 1080p50/60 tunnels too (chip path).
                if (video != null && BuildConfig.FORM_FACTOR == "tv" && p.isPlaying &&
                    !(settings.useTunneling && !TvAvs.anySoftwareForced()) && !settings.preferSoftwareVideo &&
                    settings.tunnelingAllowed && request?.film != true &&
                    interlacedBroadcast(video.height, video.frameRate) &&
                    interlacedTriedKey != request?.channelKey
                ) {
                    interlacedTriedKey = request?.channelKey
                    forceTunneling("1080-line field-rate broadcast, chip deinterlace from the start")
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
                        rebuildAndResume()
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
                    if (shown != null && lowRateWatch.onSample(SystemClock.elapsedRealtime(), p.isPlaying, shown, p.totalBufferedDuration, video.frameRate)) {
                        stutterFallback("picture shown far slower than ${video.frameRate} fps with ${p.totalBufferedDuration} ms buffered")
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
                if (video != null && !softwareVideo && !settings.preferSoftwareDecoder && !settings.useTunneling) {
                    val c = p.videoDecoderCounters?.also { it.ensureUpdated() }
                    // Without a surface (another app on top) no picture can be shown.
                    val surface = (boundView?.videoSurfaceView as? android.view.SurfaceView)?.holder?.surface?.isValid != false
                    if (c != null && frozenPicture.onSample(
                            SystemClock.elapsedRealtime(), p.isPlaying && surface, c.renderedOutputBufferCount.toLong(), p.currentPosition,
                            leftOut = c.droppedBufferCount.toLong() + c.skippedOutputBufferCount,
                        )
                    ) {
                        val key = request?.channelKey
                        val what = "The picture stopped while the sound played (${video.sampleMimeType} ${video.width}×${video.height})"
                        // A new decoder didn't help, and it gives its pictures: they are behind the sound in the stream itself (675).
                        val behind = key != null && key in newDecoderChannels && picturesBeforeStart(c.queuedInputBufferCount, c.renderedOutputBufferCount, c.skippedOutputBufferCount)
                        if (behind) {
                            frozenPicture.reset()
                            if (behindSound.add(key.orEmpty())) app.tiviate.data.EventLog.note("Player", "$what: the stream's pictures are behind its sound, the decoder stays; ${decoderCounts(p)}")
                        // The software decoder was too slow here already: a new one of the device's again.
                        } else if (key != null && (newDecoderChannels.add(key) || softwareTooSlowFor(key))) {
                            // No report yet: the new decoder usually brings the picture back (505). A second freeze is one.
                            // Report 704 (Amlogic, Android 9): its fields came one by one, and it stopped after 40 to 50 s, twice.
                            val apart = fieldsApart(key, video) && SentPictures.fields
                            if (apart) fieldsTogether += key
                            app.tiviate.data.EventLog.note("Player", "$what: a new decoder for this channel${if (apart) ", and both fields of a picture go to it together" else ""}; ${decoderCounts(p)}")
                        } else {
                            softwareVideo = true
                            key?.let(softwareVideoChannels::add)
                            app.tiviate.data.EventLog.problem("Player", "$what: software video decoder for this channel. ${decoderCounts(p)}")
                        }
                        if (!behind) {
                            surfaceHeld = true // the frozen decoder may not let go of it in time (report 652)
                            rebuildAndResume()
                        }
                    }
                }
                // Not while a film plays faster: pictures are left out on purpose then.
                if (video != null && !settings.useTunneling) p.videoDecoderCounters?.let { c ->
                    c.ensureUpdated()
                    jerkCure?.takeIf { it.key == request?.channelKey && c.renderedOutputBufferCount >= 500 && c.droppedBufferCount * 20 < c.renderedOutputBufferCount }?.let(::jerkCured)
                    if (jerking.onSample(SystemClock.elapsedRealtime(), p.isPlaying && p.playbackParameters.speed == 1f, c.renderedOutputBufferCount.toLong(), c.droppedBufferCount.toLong())) {
                        val at = SystemClock.elapsedRealtime() - requestedAtMs
                        val what = "The picture jerks (${video.sampleMimeType} ${video.width}×${video.height}). ${playedNote(p, at).orEmpty()}"
                        val key = request?.channelKey
                        when {
                            // Our own step to the software decoder made it worse: back to the device's.
                            softwareVideo && key != null -> {
                                noteSoftwareTooSlow(key, video)
                                softwareVideoChannels -= key
                                newDecoderChannels += key
                                softwareVideo = false
                                app.tiviate.data.EventLog.note("Player", "$what: the software video decoder is too slow, the device's own again for this channel")
                                rebuildAndResume()
                            }
                            // Report 706: the next decoder after one that lost the order was the software one, and the viewer had a
                            // quarter of the pictures for up to 25 minutes. The device's own plays far better, in order or not.
                            key != null && !settings.preferSoftwareDecoder && isSoftwareDecoder(videoDecoderName) && avoidedNow.any { !isSoftwareDecoder(it) } -> {
                                noteSoftwareTooSlow(key, video)
                                avoidedDecoders.remove(key)
                                avoidedNow = emptySet()
                                app.tiviate.data.EventLog.note("Player", "$what: the software video decoder is too slow, the device's own again for this channel")
                                rebuildAndResume()
                            }
                            settings.preferSoftwareDecoder && isSoftwareDecoder(videoDecoderName) ->
                                app.tiviate.data.EventLog.note("Player", "$what: \"Prefer software video decoder\" is on, and too slow for this channel")
                            // A decoder kept from the channel before can play in slow motion for as long as it lives (GitHub
                            // #224), and one given fields one by one can be too slow for them (657, 667).
                            key != null && (videoDecoderKept || fieldsApart(key, video)) && jerkTried.add(key) -> {
                                val cure = JerkCure(key, newDecoder = videoDecoderKept, fields = fieldsApart(key, video))
                                jerkCure = cure
                                if (cure.fields) fieldsTogether += key
                                app.tiviate.data.EventLog.note("Player", "$what: started again with a new decoder${if (cure.fields) ", and both fields of a picture go to it together" else ""}")
                                rebuildAndResume()
                            }
                            else -> app.tiviate.data.EventLog.problem("Player", what)
                        }
                    }
                }
                // Tunnelled frames never reach frameRateMeter: count them instead, for "Match refresh rate".
                if (video != null && settings.useTunneling && settings.matchRefreshRate && video.frameRate <= 0 && _state.value.frameRate == null) {
                    val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount.toLong() }
                    if (shown != null) tunnelledRate.onSample(SystemClock.elapsedRealtime(), p.isPlaying, shown)?.let { fps -> _state.update { it.copy(frameRate = fps) } }
                }
            }
            }
            main.postDelayed(this, 1_000)
        }
    }

    private fun measureBitrate(p: ExoPlayer, came: Long) {
        val now = SystemClock.elapsedRealtime()
        if (p.isPlaying) playedMs += ((now - lastTickMs) * p.playbackParameters.speed).toLong()
        lastTickMs = now
        if (request?.played != true || mpvActive) return
        val kbps = bitrate.onSample(came, playedMs + p.totalBufferedDuration) ?: return
        if (kbps != _state.value.bitrateKbps) _state.update { it.copy(bitrateKbps = kbps) }
    }

    /** The playback thread doesn't answer (a decoder that never returned, report 507): the channel goes on with a new player. */
    private fun playerHung() {
        val key = request?.channelKey
        // The second time on this channel the device's decoder is left alone.
        val again = key != null && !hungChannels.add(key)
        if (again && !settings.useTunneling && !softwareTooSlowFor(key)) {
            softwareVideo = true
            softwareVideoChannels += key
        }
        app.tiviate.data.EventLog.problem("Player", "The player stopped answering ($videoDecoderName, $audioDecoderName): a new one" + if (softwareVideo) " with the software video decoder" else "")
        main.removeCallbacks(retryRunnable)
        reconnector.reset()
        surfaceHeld = true
        rebuildAndResume()
    }

    /** The text subtitle lines as they change (null: none), for AI subtitles; set only while those are on. */
    @Volatile var onCueText: ((String?) -> Unit)? = null

    // ---- The last picture while the next channel loads ----
    // Reddit (Beneficial_Pool7643): the video's layer is told to keep its last picture, but many TVs clear it when the decoder
    // changes over or the picture gets another size, and every switch went through black. A still of it bridges that.
    private val held = kotlinx.coroutines.flow.MutableStateFlow<HeldPicture?>(null)
    override val heldPicture: kotlinx.coroutines.flow.StateFlow<HeldPicture?> get() = held
    /** Goes up with every still taken or let go: a copy that comes back late belongs to an earlier one. */
    private var holdNumber = 0
    /** A still is asked for or shown. */
    private var holding = false
    private val letGo = Runnable { dropHeldPicture() }

    /** Called before the player is touched: the copy is taken from what the layer shows now, and nothing waits for it. */
    private fun holdPicture() {
        // Zapping on before the channel in between showed anything: the still stays, there is no newer picture to take.
        if (holding && request?.played != true) {
            main.removeCallbacks(letGo)
            main.postDelayed(letGo, HELD_MS)
            return
        }
        dropHeldPicture()
        // "Black screen while switching channels" asks for black; a TextureView keeps its picture by itself; a tunnelled
        // or protected picture can't be copied; mpv draws on its own.
        if (settings.blackOnSwitch || settings.videoTextureView || settings.useTunneling || mpvActive) return
        val size = player.videoSize
        if (request?.let { it.played && it.drm == null } != true || size.width <= 0 || size.height <= 0) return
        val layer = (boundView?.videoSurfaceView as? android.view.SurfaceView)?.takeIf { it.holder.surface?.isValid == true } ?: return
        val width = minOf(HELD_WIDTH, size.width)
        val number = holdNumber
        runCatching {
            val still = android.graphics.Bitmap.createBitmap(width, (width.toLong() * size.height / size.width).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(layer, still, { result ->
                if (result == android.view.PixelCopy.SUCCESS && number == holdNumber) held.value = HeldPicture(still, size.width, size.height)
                else if (result != android.view.PixelCopy.SUCCESS && !noStillNoted) {
                    noStillNoted = true
                    app.tiviate.data.EventLog.note("Player", "No still of the last picture (code $result): switching channels goes through black here")
                }
            }, main)
            holding = true
        }
        main.postDelayed(letGo, HELD_MS)
    }

    private fun dropHeldPicture() {
        main.removeCallbacks(letGo)
        holdNumber++
        holding = false
        held.value = null
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            // A moment later: the layer may still be taking the new picture's size, which clears it once more.
            // With another size the layer is made anew, and is black until it is: longer then (Reddit, Beneficial_Pool7643:
            // black only when the next channel is in another group).
            main.removeCallbacks(letGo)
            val size = player.videoSize
            val sameSize = held.value?.let { it.width == size.width && it.height == size.height } != false
            main.postDelayed(letGo, if (sameSize) HELD_TAIL_MS else HELD_RESIZE_MS)
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) bitrate.reset() // what waited is thrown away
        }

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
                layerRenewed = false
                request?.let {
                    if (!it.played) {
                        // The settings that change what is heard, for a report on a silent channel (TOX3 reports).
                        val how = listOfNotNull(
                            if (settings.liveRewind) "rewind" else null, if (settings.useTunneling) "tunneling" else null,
                            if (settings.stereoUpmix) "stereo upmix enabled" else null,
                            if (settings.volumeBoostDb > 0) "volume boost +${settings.volumeBoostDb} dB" else null,
                            if (settings.nightMode) "night mode" else null,
                            if (settings.audioPassthrough) null else "passthrough off", if (settings.preferSoftwareAudio) "software audio" else null, if (settings.preferSoftwareDecoder) "software video" else null,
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
            answers.reset()
            // A track switch is asynchronous: the pickers redraw when the list they chose from finally changed.
            _state.update { it.copy(tracksVersion = it.tracksVersion + 1) }
            // A radio channel has no first picture to wait for.
            if (!tracks.isEmpty && tracks.groups.none { it.type == C.TRACK_TYPE_VIDEO }) dropHeldPicture()
            if (!audioChecked && restoreAudio()) Unit else if (settings.preferSurround && !surroundChecked) preferSurround(tracks)
            guardAudioSelection(tracks)
            if (!subtitlesChecked && !restoreSubtitles()) englishChannelSubtitles(tracks)
            keepPicks()
            if (!tracks.isEmpty) describeTracks(tracks).takeIf { it != tracksNoted }?.let { tracksNoted = it; app.tiviate.data.EventLog.note("Player", "Tracks: $it") }
            noteUnsupportedAudio(tracks)
            // Raima (TOX3, reports #152 #153): HD channels played without sound, no audio track at all. Their HLS playlist names only
            // the video codec, and Media3's quick start believes it. Once per link: start again, reading the stream itself.
            val r = request
            if (r != null && hlsReadStream != r.url && player.currentMediaItem?.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8 &&
                tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO } && tracks.groups.none { it.type == C.TRACK_TYPE_AUDIO }
            ) {
                hlsReadStream = r.url
                app.tiviate.data.EventLog.note("Player", "No sound track listed: reading the stream itself")
                main.post { startCurrent(keepPlace = true) }
                return
            }
            val video = tracks.selectedFormat(C.TRACK_TYPE_VIDEO)
            val audio = tracks.selectedFormat(C.TRACK_TYPE_AUDIO)
            // Demux identified an AVS2 that must go straight to TvNativePlayer
            // (MStar's crashing HAL, or global native decoding is on): remember
            // the channel and cut there now, not via the unsupported-track
            // fallback below (which remains as the safety net).
            if (!nativeActive) {
                val nativeFirstFormat = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    .flatMap { g -> (0 until g.length).map { g.getTrackFormat(it) } }
                    .firstOrNull { f -> avs2NativeFirst(TvAvs.kindForFormat(f.label, f.sampleMimeType)) }
                val req = request
                if (nativeFirstFormat != null && req != null && avs2NativeFirst(TvAvs.Kind.AVS2)) {
                    mStarNativeChannels[req.channelKey] = TvAvs.Kind.AVS2
                    main.post {
                        if (request?.channelKey == req.channelKey && request?.url == req.url && !nativeActive) {
                            if (!startNative(
                                    TvAvs.Kind.AVS2,
                                    "AVS2 identified by demux; system player is the default path",
                                    force = true,
                                )
                            ) {
                                scheduleSilentNativeRetry(TvAvs.Kind.AVS2, "system player refused the AVS2 link on zap")
                            }
                        }
                    }
                    return
                }
            }
            // An AVS2/AVS3 picture no MediaCodec component claims (firmware never
            // registered it for third-party apps): sound plays, picture never
            // will through Media3. The system player may still reach the chip.
            if (video == null && !nativeActive) {
                val unsupportedAvs = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    .flatMap { g -> (0 until g.length).filter { !g.isTrackSupported(it, true) }.map { g.getTrackFormat(it) } }
                    .firstOrNull { TvAvs.kindForFormat(it.label, it.sampleMimeType).let { k -> k == TvAvs.Kind.AVS2 || k == TvAvs.Kind.AVS3 } }
                val r = request
                if (unsupportedAvs != null && r != null) {
                    main.post {
                        if (request?.channelKey == r.channelKey && request?.url == r.url && !nativeActive) {
                            val kind = TvAvs.kindForFormat(unsupportedAvs.label, unsupportedAvs.sampleMimeType)
                            when {
                                // An AVS2 that must not open MediaCodec (MStar's
                                // HAL crashes mediaserver, or global native
                                // decoding is on):
                                // straight to the system player, never through
                                // a decoder error first.
                                kind != null && avs2NativeFirst(kind) -> {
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
                                }
                                // Already fell back from the system player this tune and
                                // Media3 has no decoder either: back to the private
                                // route silently instead of the error card.
                                r.channelKey in media3AfterNativeKeys ->
                                    scheduleSilentNativeRetry(kind, "Media3 has no decoder for this picture either")
                                else -> nativeFallback(unsupportedAvs, "no MediaCodec decoder registered for this picture")
                            }
                        }
                    }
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

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    // Declared after the listener/runnables above: Kotlin initialises properties in order.
    // Before the player: buildPlayer() attaches it.
    private val analytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
        ) {
            answers.reset()
            videoDecoderKept = false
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
            answers.reset()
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


    /** Before [player]: building the first one sets it. */
    private var loadControl: RealLoadControl? = null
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
    private fun applyPreferences(s: AppSettings, keepOverrides: Boolean = false, textDefaultChanged: Boolean = false) {
        val builder = player.trackSelectionParameters.buildUpon()
            .apply { if (!keepOverrides) clearOverrides() }
            .setPreferredAudioLanguages(*listOfNotNull(s.preferredAudioLanguage).toTypedArray())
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
        player.trackSelectionParameters = builder.build()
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
                val builder = if (s.audioPassthrough && !speedChanged && !soundDamaged) DefaultAudioSink.Builder(context) else DefaultAudioSink.Builder()
                val processors = mutableListOf<androidx.media3.common.audio.AudioProcessor>()
                // Volume boost and night mode: only in the chain while one is on, so the sound path is unchanged otherwise.
                if (s.volumeBoostDb > 0 || s.nightMode) processors += Loudness(s.volumeBoostDb, s.nightMode)
                if (s.stereoUpmix) {
                    val fullStereo = s.stereoUpmixMode == StereoUpmixMode.FULL_STEREO
                    processors += StereoUpmix(fullStereo, { rearSpeakerPercent }) { rate -> supportsPcm51(context, rate) }
                }
                // Live subtitles (a test, off by default): a copy of the sound for the speech-to-text; nothing changes otherwise.
                if (s.aiLiveSubtitles) processors += androidx.media3.exoplayer.audio.TeeAudioProcessor(app.tiviate.data.ai.LiveCaptions)
                if (processors.isNotEmpty()) builder.setAudioProcessors(processors.toTypedArray())
                val sink = builder.setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .build()
                return object : SteadySoundSink(sink, onHole = { us -> if (soundHoles++ == 0) app.tiviate.data.EventLog.note("Player", "Part of the sound is missing (${us / 1000} ms): silence in its place") }) {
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
                    mStarAvs2NativeOnly = { mStarAvs2NativeRoute(s) },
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
            // Media3's own renderer makes way for ours (SteadyVideo.kt), built as it builds its own.
            override fun buildVideoRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, enableDecoderFallback: Boolean,
                eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener, allowedVideoJoiningTimeMs: Long,
                out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
                val at = out.indexOfFirst { it.javaClass == androidx.media3.exoplayer.video.MediaCodecVideoRenderer::class.java }
                if (at < 0) return
                val decoders = codecAdapterFactory
                out[at] = SteadyVideoRenderer(
                    androidx.media3.exoplayer.video.MediaCodecVideoRenderer.Builder(context)
                        .setCodecAdapterFactory { OrderedCodec(decoders.createAdapter(it), depth = { keptForOrder }) }
                        .setMediaCodecSelector(mediaCodecSelector).setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                        .setEnableDecoderFallback(enableDecoderFallback).setEventHandler(eventHandler).setEventListener(eventListener)
                        .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY),
                    newDecoder = { decoderEachChannel },
                    keepOverSize = { decoder -> (!newDecoderForSize && !needsNewDecoderForSize(decoder)).also { keptOverSize = it } },
                    refreshNs = ::screenRefreshNs,
                ) { timeUs -> if (outOfOrder.onFrame(timeUs)) main.post { decoderOutOfOrder() } }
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
                val pool = if (tunneling) all.filterNot { TvAvs.isMStarDecoder(it.name) } else all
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
            // Reports 327 and 336 (Galaxy S24/S25): every Full HD channel with MP2 sound stayed loading on Samsung's own MP2
            // decoder, while 720p channels with AAC played. FFmpeg's takes MP2 there, as VLC and Kodi decode it.
            if (mimeType == MimeTypes.AUDIO_MPEG_L2 && FFMPEG_MP2) return@setMediaCodecSelector all.filterNot { it.name.startsWith(SAMSUNG_CODEC) }
            val ordered = if (softwareFirst) all.sortedBy { it.hardwareAccelerated } else all
            ordered.filterNot { it.name in avoidedNow }.ifEmpty { ordered }
        }

        val preset = s.bufferPreset
        val loadControl = RealLoadControl(preset, bufferLimitBytes(Runtime.getRuntime().maxMemory())).also { this.loadControl = it }
        val trackSelector = DefaultTrackSelector(context).apply {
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
            // The remote waits meanwhile, and Android calls an app hung after 5 s: it was 8 s (report 507).
            .setDetachSurfaceTimeoutMs(4_000)
            .build()
            .apply {
                videoChangeFrameRateStrategy = frameRateStrategy(s)
                // shortcut: tunnelled playback reports no frames here, so a TS stream's rate stays unknown with tunnelling on.
                setVideoFrameMetadataListener { presentationTimeUs, _, format, _ ->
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
            newSettings.tunneling != settings.tunneling ||
            newSettings.videoTextureView != settings.videoTextureView ||
            // The subtitle clock is chosen when the media source is built: rebuild to apply it now.
            newSettings.ts != settings.ts ||
            newSettings.hlsAllAudio != settings.hlsAllAudio ||
            newSettings.aiLiveSubtitles != settings.aiLiveSubtitles
        val prefsChanged = newSettings.preferAac != settings.preferAac ||
            newSettings.preferredAudioLanguage != settings.preferredAudioLanguage ||
            newSettings.subtitlesForAll != settings.subtitlesForAll ||
            newSettings.preferredTextLanguage != settings.preferredTextLanguage ||
            newSettings.highestQuality != settings.highestQuality
        val subtitlesForAllChanged = newSettings.subtitlesForAll != settings.subtitlesForAll
        // The switch may arrive with the stored settings after the engine was built from the
        // defaults. Toggling it only changes which route leads the next zap (global native
        // first, or Media3 first); learned channels stay learned either way -- with the
        // switch off they and MStar AVS2 are the only native-first channels left.
        if (newSettings.avs.globalNativeDecoding != settings.avs.globalNativeDecoding) {
            media3AfterNativeKeys.clear()
            nativeLiveChannels.clear()
            nativeChannels.putAll(newSettings.avs.nativeAvs2Channels.associateWith { TvAvs.Kind.AVS2 })
        }
        if (!settingsSeen) {
            // The stored settings arriving after the engine was built from the defaults: restore what this
            // device learned (#170). A decoder mode that differs from the defaults is the stored choice,
            // not the viewer changing it now, so nothing is cleared.
            settingsSeen = true
            avoidedDecoders.addAll(newSettings.avoidedDecoders)
            tunnelingChannels.addAll(newSettings.tunnelingChannels)
            nativeChannels.putAll(newSettings.avs.nativeAvs2Channels.associateWith { TvAvs.Kind.AVS2 })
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
        replacePlayer()
        if (request != null) startCurrent(keepPlace = true)
    }

    /** A new player in the old one's place, there too in a film: it started the film over (a new decoder, another speed). */
    private fun replacePlayer() {
        val at = if (player.playbackState == Player.STATE_ENDED) 0 else player.currentPosition
        player.removeListener(listener)
        player.release()
        player = buildPlayer(settings)
        player.seekTo(at)
        applyPreferences(settings)
        showPlayer()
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
        nativeNoPictureRetries = 0
        nativeSilentRounds = 0
        pendingNativeKind = null
        pendingNativeGeneric = false
        main.removeCallbacks(nativeSilentRetry)
        // Zap hand-over: park the system player (instance + surface kept,
        // old tune cancelled at once) instead of releasing it and handing
        // the surface to Media3 only for startNative to grab it back --
        // that round trip is the slow, black-prone part of a switch. If
        // this channel takes the Media3 route instead, startCurrent's
        // stopNative releases the parked player and rebinds the view.
        stopCodecFallback()
        if (nativeActive) {
            nativePlayer?.park()
            nativeKind = null
        } else {
            stopNative()
        }
        if (parseMulticast(url) == null) multicastProxy.stop()
        if (!P2pResolver.isP2p(url)) P2pResolver.stop()
        if (channelKey !in scrambleFilteredKeys) scrambleProxy.stop()
        // A new channel: forget the last one's SEI-detected HDR kind (HDR10+/Vivid).
        TvHdr.clearDetected()
        val waited = SystemClock.elapsedRealtime() - requestedAtMs
        // A picture that jerks leaves no line of its own: what a channel that played was given and showed, for the report.
        if (request?.played == true && !mpvActive && waited >= 10_000) playedNote(player, waited)?.let { app.tiviate.data.EventLog.note("Player", it) }
        holdPicture()
        // Leaving a channel that hung the player: the next one doesn't wait for the 6 s to pass.
        if (!mpvActive && answers.silentMs(SystemClock.uptimeMillis()) >= 2_500) {
            answers.reset()
            app.tiviate.data.EventLog.note("Player", "The player didn't answer as the channel was left ($videoDecoderName): a new one")
            rebuildBeforeStart = true
            surfaceHeld = true
        }
        leaveMpv()
        layerRenewed = false
        mpvTried = false
        mpvRestarts = 0
        // Reports 327, 336: viewers left channels that never started before the 20 s check, so the log never said which
        // decoder held them. Now a channel left loading after 3 s or more notes how far each decoder got.
        if (request?.played == false && player.playbackState == Player.STATE_BUFFERING && waited >= 3_000) {
            app.tiviate.data.EventLog.note("Player", "Left after ${waited / 1000} s without starting (${player.totalBufferedDuration} ms loaded); ${decoderCounts(player)}")
        }
        requestedAtMs = SystemClock.elapsedRealtime()
        tuneMs = null
        videoDecoderName = null; videoDecoderKind = null; audioDecoderName = null
        val wasDash = isDashRequest()
        plutoSid = java.util.UUID.randomUUID().toString()
        request = Request(
            workingUrl[channelKey]?.takeIf { StreamFallback.otherFormat(it) == url } ?: url, headers, userAgent, channelKey,
            originalUrl = url, startAtMs = startAtMs, drm = drm, manifestMime = manifestMime, alternatives = alternatives, subtitle = subtitle,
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
        if (soundOff) {
            soundOff = false
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build()
        }
        applyPreferences(settings) // a new channel starts from the "for all channels" choices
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
        val wantTunneling = channelKey in tunnelingChannels && !isDashRequest(request)
        if (wantTunneling != tunnelingForced) { tunnelingForced = wantTunneling; rebuildBeforeStart = true }
        // The global tunneling switch never applies to DASH (see effectiveTunneling): crossing
        // between a DASH channel and another kind needs a player built for the new kind.
        if (settings.tunneling && wasDash != isDashRequest(request)) rebuildBeforeStart = true
        audioGuardSignature = null
        failedAudioSignatures.clear()
        droppedWatch.reset()
        lowRateWatch.reset()
        silentAudioWatch.reset()
        interlacedTriedKey = null
        // avs4kTriedKeys deliberately survives a channel change (A->B->A).
        _state.value = PlaybackState(channelKey = channelKey, isBuffering = true)
        val damaged = channelKey in damagedSoundChannels
        if (damaged != soundDamaged) { soundDamaged = damaged; rebuildBeforeStart = true }
        // Decoder rebuilds this channel needs are decided before anything
        // starts: after the dispatch below they would land too late (the
        // player already built) and only take effect on some later start.
        if (channelKey in newDecoderChannels || channelKey in nonIdrHlsChannels) rebuildBeforeStart = true // GitHub #241: non-IDR decoder handed on broke pictures
        val avoid = avoidedByChannel[channelKey].orEmpty()
        if (avoid != avoidedNow) { avoidedNow = avoid; rebuildBeforeStart = true }
        // A channel the viewer gave the second player, or one it rescued
        // earlier this run, starts on it -- and only on it. This check used
        // to sit after the dispatch, so such a channel was started twice
        // (once by the dispatch, once by mpv), and every other channel was
        // started twice too (dispatch + an unconditional second
        // startCurrent), restarting the tune from zero -- the FLV channel
        // that took 6-7 s to picture on test while the current build was
        // quick. If mpv cannot start, fall through to the one dispatch.
        if (secondPlayerFits() && (SecondPlayerChannels.chosen(context, channelKey) || channelKey in mpvLearned) && startMpv("chosen for this channel")) return
        // Global native decoding (DIYP mode, on by default on TV): every
        // live zap is handed straight to the system player -- the firmware's
        // own decoder chain (TCL/MStar) -- before Media3 demux, whatever the
        // codec, with no identification first; failure falls back to Media3
        // silently (nativeFailed), never through an error card. Switch off:
        // only the learned/MStar branch above still goes native.
        // A channel learned AVS2/AVS3 keeps its kind; an unknown live
        // channel goes generic. The within-tune fallback memory
        // (media3AfterNativeKeys) does not carry across a zap: the private
        // route leads again on every channel change. DASH/DRM/archive/VOD/
        // external-subtitle/software/external modes keep their settled
        // Media3 route (the system player cannot take them), as does a
        // live-rewind buffer the viewer switched on.
        val learned = nativeChannels[channelKey] ?: mStarNativeChannels[channelKey]
        val liveZap = archiveSpan == null && !channelKey.startsWith(VOD_KEY) && startAtMs <= 0
        when {
            learned != null && startNative(learned, "this channel only played through the system player", force = true) -> Unit
            learned == null && liveZap && !settings.liveRewind && nativeLiveFirst(
                settings, BuildConfig.FORM_FACTOR == "tv", settings.tvDecoderMode,
                isLive = true, hasDrm = drm != null, isDash = isDashRequest(request),
                hasExternalSubtitle = subtitle != null, url = url, hasUdpProxy = true,
            ) && startNative(null, "live zap; system player (native decode) before Media3", force = true) -> Unit
            else -> startCurrent()
        }
        // Nothing after the dispatch: play() starts the channel exactly
        // once (mpv above, learned/DIYP native, or startCurrent).
    }

    /** Live channels only: films seek and resume, archives move through time, DRM needs the device's protection. */
    private fun secondPlayerFits(): Boolean = request?.let { it.drm == null && !isFilm() } == true

    /** A picture or format problem; a refusal, a missing channel or no connection would meet mpv the same way. */
    private fun secondPlayerHelps(issue: PlaybackIssue) = issue == PlaybackIssue.UNSUPPORTED_FORMAT || issue == PlaybackIssue.UNKNOWN

    private fun startMpv(reason: String): Boolean {
        val r = request ?: return false
        val view = boundView ?: return false.also { app.tiviate.data.EventLog.note("Player", "The second player can't start: no video view") }
        // Report 480: right after a screen change the picture's surface isn't there yet: mpv starts as it comes.
        (view.videoSurfaceView as? android.view.SurfaceView)?.takeIf { it.holder.surface?.isValid != true && mpv.available() }?.let { return waitForSurface(it, reason) }
        val surface = when (val v = view.videoSurfaceView) {
            is android.view.SurfaceView -> v.holder.surface?.takeIf { it.isValid }
            is android.view.TextureView -> v.surfaceTexture?.let { android.view.Surface(it) }
            else -> null
        } ?: return false.also { app.tiviate.data.EventLog.note("Player", "The second player can't start: no video surface (${view.videoSurfaceView?.javaClass?.simpleName})") }
        if (!mpv.available()) return false
        mpvTried = true
        main.removeCallbacks(retryRunnable)
        reconnector.reset()
        handingOver = false
        player.stop()
        dropBuffer()
        // Media3 lets go of the surface; the black curtain it shows without a player would cover mpv's picture.
        view.player = null
        view.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
        (view.videoSurfaceView as? android.view.SurfaceView)?.holder?.addCallback(mpvSurface)
        if (!mpv.start(r.url, r.headers, r.userAgent, surface)) { restoreMedia3View(); return false }
        mpvActive = true
        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)}: the second player (mpv) plays it ($reason)")
        _state.update { it.copy(channelKey = r.channelKey, isBuffering = true, isPlaying = false, issue = null, issueDetail = null, error = null, retrying = 0, notice = null) }
        return true
    }

    /** Undoes a [waitForSurface] still waiting; [surfaceWaitReason] is what it waits for. */
    private var surfaceWait: (() -> Unit)? = null
    private var surfaceWaitReason: String? = null

    private fun cancelSurfaceWait() {
        surfaceWait?.invoke()
        surfaceWait = null
        surfaceWaitReason = null
    }

    /**
     * Report 480: mpv for this channel once [v]'s surface is there (it comes with the screen); the usual player after 3 s
     * without one. True: the channel is taken care of either way.
     */
    private fun waitForSurface(v: android.view.SurfaceView, reason: String): Boolean {
        val key = request?.channelKey ?: return false
        cancelSurfaceWait()
        fun stillWanted() = request?.channelKey == key && !mpvActive
        val created = object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                main.post { if (stillWanted()) { cancelSurfaceWait(); if (!startMpv(reason)) startCurrent() } }
            }
            override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = Unit
        }
        val giveUp = Runnable {
            if (stillWanted()) {
                cancelSurfaceWait()
                app.tiviate.data.EventLog.note("Player", "The second player can't start: no video surface came; the usual player plays it")
                startCurrent()
            }
        }
        v.holder.addCallback(created)
        main.postDelayed(giveUp, SURFACE_WAIT_MS)
        surfaceWait = { v.holder.removeCallback(created); main.removeCallbacks(giveUp) }
        surfaceWaitReason = reason
        _state.update { it.copy(channelKey = key, isBuffering = true, isPlaying = false) }
        return true
    }

    /** Back to Media3 (a new channel, a stop, or the viewer's choice). */
    private fun leaveMpv() {
        cancelSurfaceWait()
        mpvSuspended = false
        if (!mpvActive) return
        mpvActive = false
        mpvPlayer?.stop()
        restoreMedia3View()
    }

    private fun restoreMedia3View() {
        val view = boundView ?: return
        (view.videoSurfaceView as? android.view.SurfaceView)?.holder?.removeCallback(mpvSurface)
        view.setShutterBackgroundColor(android.graphics.Color.BLACK)
        if (mpvPlayer?.holdsTheScreen == true) surfaceHeld = true
        showPlayer()
    }

    /** The picture's surface is still held by a decoder or an mpv that hangs. */
    private var surfaceHeld = false
    /** A decoder that couldn't start was tried again on a new surface since the channel was opened or last played. */
    private var layerRenewed = false

    /**
     * The player on the screen. Reports 489, 496, 507: an mpv or a decoder that stopped answering keeps the picture's surface,
     * and every channel after it failed as "unsupported format" (a decoder can't be set up on a surface another one holds)
     * until the screen was built again. Taken out of the screen and put back, the video's layer gets a new one (hiding it
     * doesn't: Media3 keeps the surface as long as the layer is attached). The player waits for it, as the old one still
     * looks usable meanwhile.
     */
    private fun showPlayer() {
        val view = boundView ?: return
        val layer = view.videoSurfaceView as? android.view.SurfaceView
        val frame = layer?.parent as? android.view.ViewGroup
        if (surfaceHeld && frame != null) {
            surfaceHeld = false
            view.player = null
            layer.holder.addCallback(object : android.view.SurfaceHolder.Callback {
                override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                    main.post { holder.removeCallback(this) }
                    if (boundView === view && !mpvActive) view.player = player
                }
                override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = Unit
            })
            val place = frame.indexOfChild(layer)
            frame.removeView(layer)
            frame.addView(layer, place)
            return
        }
        view.player = player
    }

    /** For tests: the playback thread hangs for [ms], as in a decoder that doesn't return (report 507). */
    @androidx.annotation.VisibleForTesting
    fun hangPlayer(ms: Long) { android.os.Handler(player.playbackLooper).post { Thread.sleep(ms) } }

    /** For tests: the second player stops answering while it plays. */
    @androidx.annotation.VisibleForTesting
    fun hangSecondPlayer(ms: Long) { mpvPlayer?.hang(ms) }

    /** mpv's picture was put away with its surface ([mpvSurface]): it comes back with the surface. */
    private var mpvSuspended = false

    /**
     * The video surface comes and goes with the screen (the app hidden, the layout rebuilt): mpv follows it. Its video track
     * goes off before the surface goes and on again with it: taking mpv's picture output away mid-stream stalled it, and
     * with it the app as it left the screen. The sound goes on meanwhile.
     */
    private val mpvSurface = object : android.view.SurfaceHolder.Callback {
        override fun surfaceCreated(holder: android.view.SurfaceHolder) {
            if (!mpvActive) return
            if (!mpvSuspended) { mpvPlayer?.attach(holder.surface); return }
            mpvSuspended = false
            mpvPlayer?.resumeVideo(holder.surface)
        }
        override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) = Unit
        override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
            if (!mpvActive) return
            mpvSuspended = true
            mpvPlayer?.suspendVideo()
        }
    }

    private val mpvListener = object : MpvPlayer.Listener {
        override fun onPlaying() {
            if (!mpvActive) return
            request = request?.copy(played = true)
            request?.channelKey?.let(mpvLearned::add)
            _state.update { it.copy(isPlaying = true, isBuffering = false, retrying = 0, tracksVersion = it.tracksVersion + 1) }
            dropHeldPicture()
        }
        override fun onBuffering(buffering: Boolean) { if (mpvActive) _state.update { it.copy(isBuffering = buffering) } }
        override fun onTracks() {
            if (!mpvActive) return
            val tracks = mpvPlayer?.tracks().orEmpty()
            _state.update { s ->
                s.copy(
                    tracksVersion = s.tracksVersion + 1,
                    audioLanguages = tracks.filter { it.type == "audio" }.map { it.language },
                    subtitleLanguages = tracks.filter { it.type == "sub" }.map { it.language },
                )
            }
        }
        override fun onStopped(error: Boolean, detail: String) {
            if (!mpvActive) return
            val r = request ?: return
            // A live stream the server closed after it played: mpv opens it again, a few times a tune.
            if (r.played && mpvRestarts < MPV_RESTARTS) {
                mpvRestarts++
                app.tiviate.data.EventLog.note("Player", "The second player lost the stream ($detail): opening it again")
                val view = boundView
                val surface = (view?.videoSurfaceView as? android.view.SurfaceView)?.holder?.surface?.takeIf { it.isValid }
                if (surface != null && mpv.start(r.url, r.headers, r.userAgent, surface)) { _state.update { it.copy(isBuffering = true) }; return }
            }
            app.tiviate.data.EventLog.note("Player", "The second player couldn't play it either ($detail)")
            request?.channelKey?.let(mpvLearned::remove)
            leaveMpv()
            gaveUp(PlaybackIssue.UNSUPPORTED_FORMAT, detail)
        }
    }

    /**
     * Options → Player: this channel plays with the other player, from now on (remembered for the channel). Null when it
     * can't: the second player isn't in this build, or the channel is a film, an archive or protected.
     */
    fun switchPlayer(): Boolean? {
        val r = request ?: return null
        if (!secondPlayerFits()) return null.also { app.tiviate.data.EventLog.note("Player", "Options → Player: a film, an archive or a protected channel stays with the usual player") }
        if (!mpv.available()) return null
        val toMpv = !mpvActive
        SecondPlayerChannels.choose(context, r.channelKey, toMpv)
        if (toMpv) return if (startMpv("chosen in the options")) true else null
        mpvLearned.remove(r.channelKey)
        leaveMpv()
        mpvTried = true // stays on Media3 for this tune
        reconnector.reset()
        _state.update { it.copy(isBuffering = true, issue = null, error = null, issueDetail = null) }
        startCurrent()
        return false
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

    /** Auto-extracted route profile applied by the player itself
     *  ([RouteSelfCheck.deviceProfile]): identified AVS2 is system-
     *  player-only when the firmware registers no AVS2 component for
     *  apps or an MStar/MTK one -- Media3 has no AVS2 picture to offer
     *  then, whatever the global-native switch says. */
    private fun autoAvs2NativeOnly(kind: TvAvs.Kind?): Boolean =
        kind == TvAvs.Kind.AVS2 && RouteSelfCheck.deviceProfile().avs2NativeOnly

    /**
     * An AVS2 picture that must go straight to the system player: the MStar
     * component whose HAL crashes mediaserver (guard applies with the switch
     * off too), or -- with global native decoding (DIYP mode) on -- any
     * identified AVS2 picture, even when the firmware registered no AVS2
     * MediaCodec component at all. The same gate (TV build, decoder mode,
     * DASH/DRM/archive/subtitle, link shape) applies to both, so the switch
     * never widens an unsupported route.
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
        val viaSwitch = avs2ViaGlobalNative(
            settings, kind, BuildConfig.FORM_FACTOR == "tv", settings.tvDecoderMode,
            hasDrm = request?.drm != null, isDash = isDashRequest(), isArchive = archiveSpan != null,
            hasExternalSubtitle = request?.subtitle != null, url = request?.url.orEmpty(),
            hasUdpProxy = true,
        )
        return viaSwitch || autoAvs2NativeOnly(kind)
    }

    /** Force the system player for an MStar AVS2 picture (or the switch's AVS2); false keeps the ordinary path. */
    private fun forceMStarAvs2Native(format: Format?, reason: String): Boolean {
        val kind = TvAvs.kindForFormat(format?.label, format?.sampleMimeType) ?: return false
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
        val learnedNative = nativeChannels[r.channelKey] ?: mStarNativeChannels[r.channelKey]
        if (learnedNative != null &&
            startNative(learnedNative, "AVS2 channel; system player before Media3 demux", force = true)
        ) return
        val unavailableNative = nativeUnavailable[r.channelKey]
        if (unavailableNative != null && autoAvs2NativeOnly(unavailableNative)) {
            // MStar AVS2 the system player proved it cannot show: Media3 must
            // never open it (HAL crash), so keep silently re-trying the
            // private route instead of flashing the error card on zap.
            scheduleSilentNativeRetry(unavailableNative, "system player cannot show this channel yet", delayMs = 2_000L)
            return
        }
        stopNative()
        if (mpvActive) return // the second player has the channel; a late retry must not start Media3 beside it
        allAudioPath = false // set again below, once the source is built
        keptOverSize = false
        takenBefore = 0
        if (rebuildBeforeStart) {
            rebuildBeforeStart = false
            player.removeListener(listener)
            player.release()
            player = buildPlayer(settings)
            applyPreferences(settings)
            showPlayer()
        }
        // An archive that can't seek would start over (Media3 plays such a stream from its start): it reopens at its place.
        if (keepPlace && archiveUnseekable && player.playbackState != Player.STATE_ENDED) {
            archiveLinkAt(r, archiveOffsetMs + player.currentPosition)?.let { request = it; return startCurrent() }
        }
        handingOver = false
        // A film reconnecting mid-way carries on where it was (at its end it starts again, as before). So does live TV
        // the viewer rewound: reconnecting must not throw them back to the live picture.
        val place = if (keepPlace && (isFilm() || rewound) && player.playbackState != Player.STATE_ENDED) player.currentPosition
            else r.startAtMs.takeIf { it > 0 && !r.played }
                // An archive starts at the programme's start: some servers hand it as a list the player reads as live, whose
                // default place is its live end, "now" (GitHub #16, EDEM). 1 ms, not 0: Media3 reads a start of 0 as "no start given".
                ?: 1L.takeIf { archiveSpan != null }
        // (A reconnecting archive stays where it was too: starting over would replay what was seen.)
        startCount++
        main.removeCallbacks(retryRunnable)
        reconnector.onStarted()
        frozenPicture.reset()
        jerking.reset()
        videoDecoderKept = true // until a new one starts
        keptForOrder = putInOrder[r.channelKey] ?: 0
        bitrate.reset()
        outOfOrder.reset()
        SentPictures.reset()
        soundHoles = 0
        loadControl?.untrueMs = 0
        // A player-side client: same pool as the app's, plus the catch-up end tag (see SealCatchupInterceptor).
        val network = OkHttpDataSource.Factory(http.newBuilder().addInterceptor(SealCatchupInterceptor()).addInterceptor(ManifestTokenInterceptor()).addInterceptor(LiveListInterceptor()).build())
            .setUserAgent(r.userAgent)
            .setDefaultRequestProperties(r.headers)
            .setTransferListener(arrivals)
        // Links go over the network; recordings (file://) and picked files (content://) are read locally, recordings on the
        // network folder (smb://) from there.
        // Stalker portal channels are stored as stalker:// links: each connect (and reconnect) asks the portal for a fresh one.
        val dataSource = androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context) { SmbOrOther(network.createDataSource()) { app.tiviate.data.record.NasConfig.from(settings) } }) { spec ->
            val proxied = playableUrl(spec.uri.toString())
            if (proxied != spec.uri.toString()) spec.withUri(android.net.Uri.parse(proxied))
            else if (spec.uri.scheme != app.tiviate.data.stalker.StalkerLinks.SCHEME) {
                val own = withOwnPlutoSession(spec.uri.toString(), plutoSid)
                if (own == spec.uri.toString()) spec else spec.withUri(android.net.Uri.parse(own))
            }
            else spec.withUri(android.net.Uri.parse(app.tiviate.data.stalker.StalkerLinks.resolve(spec.uri.toString()) ?: throw java.io.IOException("The portal gave no link for this channel")))
                .withAdditionalHeaders(app.tiviate.data.stalker.StalkerLinks.headers(spec.uri.toString()))
        }
        // Rewind live TV: an ordinary live link plays from the buffer once it has a few seconds (else as usual).
        val tv = BuildConfig.FORM_FACTOR == "tv"
        val local = if (bufferable(r)) bufferedLocal?.takeIf { bufferedLink == r.url && liveBuffer?.alive == true } ?: run { startBuffer(r); return } else null
        // What plays now isn't buffered (an archive, a film, DRM): the buffer of the channel before it lets go of its connection.
        if (local == null) dropBuffer()
        val item = MediaItem.Builder()
            .setUri(local ?: r.url)
            .setMimeType(if (local != null) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else r.forcedMime ?: r.manifestMime ?: StreamType.mimeFromUrl(r.url, tv))
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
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
        // Phone and TV alike: TS AVS+/AVS2/AVS3, DRA and AV3A tracks are read for the
        // device's own decoder (or the AVS+/DRA software fallback), and FLV through the
        // extractor that knows HEVC/AV1/VVC/AVS tags. The phone build previously dropped
        // those TS tracks and read FLV as H.264/AAC only.
        val syncSubtitleClock = settings.ts.syncDvbSubtitles || r.channelKey in damagedSoundChannels // damaged sound: our readers leave such frames out
        // Plain TS links hand the decoder whole pictures (WholePictures.kt) unless Settings → Playback turns it off; a
        // channel whose decoder gave its pictures out of order gets the two fields of a picture as one input.
        // AVS+/AVS2/AVS3/DRA/AV3A readers (tvAvs) ride the same factory either way.
        val together = joinsFields(r.channelKey)
        val extractors = FlvFixingExtractors(
            SubtitleClockExtractorsFactory(
                EXTRACTORS, TS_PAYLOAD_READER_FLAGS, TS_SUBTITLE_FORMATS,
                tvAvs = true, guardSubtitles = syncSubtitleClock,
            ) {
                SubtitleClockPayloadReaderFactory(
                    TS_PAYLOAD_READER_FLAGS, TS_SUBTITLE_FORMATS,
                    tvAvs = true, guardSubtitles = syncSubtitleClock,
                    wholePictures = settings.ts.wholePictures, joinFields = together,
                )
            },
            tv = true,
        )
        val factory = DefaultMediaSourceFactory(if (live) androidx.media3.datasource.DataSource.Factory { LengthUnknown(dataSource.createDataSource()) } else dataSource, extractors)
        r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network, r.drmRetries); factory.setDrmSessionManagerProvider { manager } }
        // A kind of link this build has no player part for (rtsp://, Smooth Streaming): the error card, not a crash (report #132).
        val isHls = item.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8
        val isDash = item.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_MPD
        // Reports 278, 279, 330 (setting, off by default): a live HLS channel read as one TS stream, so every sound PID is a track.
        // Not archives, films, DRM or the rewind buffer; a link that failed so before it played goes back to the HLS player.
        allAudioPath = settings.hlsAllAudio && isHls && live && local == null && r.drm == null && r.channelKey !in allAudioFailed
        hlsChannelKey = r.channelKey.takeIf { isHls && !allAudioPath && r.drm == null }
        val nonIdr = isHls && r.channelKey in nonIdrHlsChannels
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
                    .createMediaSource(item.buildUpon().setMimeType(MimeTypes.VIDEO_MP2T).build())
            } else if (hlsReadStream == r.url && isHls && (r.drm == null || r.subtitle == null)) {
                // Second try without trusting the playlist's CODECS; the subtitle clock guard when the setting is on.
                // DRM (e.g. SAMPLE-AES) keeps its session manager on this factory too.
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource).setAllowChunklessPreparation(false)
                    .setExtractorFactory(SubtitleClockHlsExtractorFactory(ignorePlaylistCodecs = true, tvAvs = true, guardSubtitles = syncSubtitleClock, allowNonIdrKeyframes = nonIdr, joinFields = together))
                    .apply { r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network, r.drmRetries); setDrmSessionManagerProvider { manager } } }
                    .createMediaSource(item)
            } else if (isHls && (r.drm == null || r.subtitle == null)) {
                // HLS segments get the subtitle clock guard (see SubtitleClock.kt) and AVS
                // pictures for the device's decoder, phone and TV. DRM channels (Widevine,
                // ClearKey, SAMPLE-AES…) take this factory too, with their session manager,
                // instead of losing the extractor factory on the default path.
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource)
                    .setExtractorFactory(SubtitleClockHlsExtractorFactory(tvAvs = true, guardSubtitles = syncSubtitleClock, allowNonIdrKeyframes = nonIdr, joinFields = together))
                    .apply { r.drm?.let { spec -> val manager = DrmSupport.sessionManager(spec, network, r.drmRetries); setDrmSessionManagerProvider { manager } } }
                    .createMediaSource(item)
            } else if (nonIdr && r.drm == null) {
                androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource).setExtractorFactory(nonIdrHlsExtractors()).createMediaSource(item)
            } else factory.createMediaSource(item)
        } catch (e: IllegalStateException) {
            val kind = android.net.Uri.parse(r.url).scheme ?: "?"
            app.tiviate.data.EventLog.problem("Player", "No player for $kind links: ${e.cause?.message ?: e.message}")
            if (archiveSpan == null && !r.channelKey.startsWith(VOD_KEY) && settings.avs.globalNativeDecoding &&
                BuildConfig.FORM_FACTOR == "tv"
            ) {
                media3AfterNativeKeys.remove(r.channelKey)
                scheduleSilentNativeRetry(null, "Media3 has no player for $kind links", delayMs = 1_500L)
            } else showIssue(PlaybackIssue.UNSUPPORTED_FORMAT, "$kind://")
            return
        }
        val source = SubtitleOffsetMediaSource(rawSource) { subtitleOffsetUs }
        if (place != null) player.setMediaSource(source, place) else player.setMediaSource(source, /* resetPosition = */ true)
        player.prepare()
        if (pausedAtMs == null) player.play() else player.pause()
    }

    /** Live (not a film or an archive), a web link with no DRM or DASH, and not already found unbufferable. */
    private fun bufferable(r: Request): Boolean = settings.liveRewind && !isFilm() && r.drm == null && unbufferable != r.url &&
        r.manifestMime != androidx.media3.common.MimeTypes.APPLICATION_MPD && (r.url.startsWith("http://") || r.url.startsWith("https://")) &&
        !r.url.substringBefore('?').endsWith(".mpd") && UdpProxy.rewrite(r.url, settings.udpProxy) == r.url &&
        // The rewind buffer only understands HLS/MPEG-TS; a TV FLV link plays directly instead.
        !(StreamType.isFlvUrl(r.url) || r.forcedMime == StreamType.FLV_MIME)

    /** The rewind buffer stops downloading and forgets what it kept: one-connection accounts need the connection back. */
    private fun dropBuffer() {
        bufferStart?.cancel()
        if (bufferedLink == null && liveBuffer?.alive != true) return
        liveBuffer?.clear()
        bufferedLink = null
        bufferedLocal = null
    }

    /** The buffer being started; what it leads to counts only while it is this one. */
    private var bufferStart: kotlinx.coroutines.Job? = null

    private fun startBuffer(r: Request) {
        // Asked for again (a retry, the app coming back) while it still starts: one download, and it plays once that is ready.
        if (bufferStart?.isActive == true && bufferedLink == r.url) return
        bufferStart?.cancel()
        val window = settings.liveRewindMinutes * 60_000L
        val buffer = liveBuffer?.takeIf { it.windowMs == window } ?: LiveBuffer(java.io.File(context.cacheDir, "live"), http, window).also { liveBuffer?.stop(); liveBuffer = it }
        bufferedLink = r.url
        bufferedLocal = null
        bufferStart = bufferScope.launch {
            val local = buffer.start(r.url, r.userAgent, r.headers)
            if (request?.url != r.url) return@launch // another channel meanwhile
            if (local == null) unbufferable = r.url else bufferedLocal = local
            bufferStart = null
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
    /**
     * Channels whose picture froze once: they start on a decoder of their own, not the one kept from the channel before. In
     * the reports 13 of 14 such freezes came on a kept decoder, and the software decoder they went to is too slow for
     * Full HD on many boxes. A second freeze gives them the software one, for this run of the app.
     */
    private val newDecoderChannels = mutableSetOf<String>()
    /** Channels whose stream has its pictures too far behind its sound ([picturesBeforeStart]): said once each. */
    private val behindSound = mutableSetOf<String>()
    /** Channels the software video decoder was too slow for: they don't go to it again in this run of the app. */
    private val softwareTooSlow = mutableSetOf<String>()
    /** The smallest HD picture (width × height) it was too slow for in this run: no channel with one as large goes to it either. */
    private var softwareTooSlowFrom = Int.MAX_VALUE

    private fun softwareTooSlowFor(key: String?): Boolean =
        key in softwareTooSlow || player.videoFormat?.let { it.width * it.height >= softwareTooSlowFrom } == true

    private fun noteSoftwareTooSlow(key: String, video: androidx.media3.common.Format) {
        softwareTooSlow += key
        val size = video.width * video.height
        // Smaller ones no box is too slow for: something else kept it busy.
        if (size >= 1280 * 720) softwareTooSlowFrom = minOf(softwareTooSlowFrom, size)
    }

    /**
     * Channels whose damaged Dolby Digital sound ended them (reports 649, 663, 678): read by our own readers, and the sound
     * decoded here, as silence can take the place of what is missing only in decoded sound. For this run of the app.
     */
    private val damagedSoundChannels = mutableSetOf<String>()
    private var soundDamaged = false
    /** Holes filled with silence since the channel started ([SteadySoundSink], on the playback thread). */
    @Volatile private var soundHoles = 0

    private fun damagedSound(error: PlaybackException) =
        generateSequence<Throwable>(error) { it.cause }.any { it is IndexOutOfBoundsException || it.message == "Sample MIME type is null." }

    private fun isSoftwareDecoder(name: String?) = name != null && (name.startsWith("OMX.google.") || name.startsWith("c2.android."))
    /**
     * GitHub #221 (tv.team on an Amlogic box): HLS channels whose H.264 has no IDR frames at all. Media3's HLS reader then
     * marks no sample as a keyframe and gives the decoder nothing ("picture 0 in"); after such a stall the channel's I-frames
     * count as keyframes, as on plain TS links. Kept between runs: the channel then starts at once the next day too.
     */
    private val nonIdrPrefs get() = context.getSharedPreferences("non_idr_hls", Context.MODE_PRIVATE)
    private val nonIdrHlsChannels: MutableSet<String> = runCatching { nonIdrPrefs.getStringSet("channels", emptySet()).orEmpty().toMutableSet() }.getOrDefault(mutableSetOf())

    /** True when [key] is newly noted. */
    private fun noteNonIdr(key: String): Boolean {
        if (!nonIdrHlsChannels.add(key)) return false
        // shortcut: past 500 channels the list starts again, and those are found once more when they are next watched.
        if (nonIdrHlsChannels.size > 500) { nonIdrHlsChannels.clear(); nonIdrHlsChannels += key }
        runCatching { nonIdrPrefs.edit().putStringSet("channels", HashSet(nonIdrHlsChannels)).apply() }
        return true
    }

    /**
     * GitHub #221, report 481: seconds of the stream loaded, the sound decoding, and the picture's decoder given nothing.
     * That is such a channel, and it doesn't wait for the "stuck loading" time (20 s for some) to be read the other way.
     */
    private fun noPictureInput(p: ExoPlayer) {
        val hlsKey = hlsChannelKey ?: return
        if (hlsKey in nonIdrHlsChannels || p.videoFormat == null) return
        val video = p.videoDecoderCounters?.also { it.ensureUpdated() } ?: return
        val sound = p.audioDecoderCounters?.also { it.ensureUpdated() } ?: return
        // Sound sent undecoded (Dolby Digital) counts nothing in, only out (GitHub #221, jimmy4o4).
        if (video.queuedInputBufferCount != 0 || sound.queuedInputBufferCount + sound.renderedOutputBufferCount == 0) return
        noteNonIdr(hlsKey)
        app.tiviate.data.EventLog.note("Player", "No picture reaches the decoder with ${p.totalBufferedDuration} ms of the stream loaded: the stream's I-frames count as keyframes for this channel")
        main.removeCallbacks(retryRunnable)
        reconnector.reset()
        rebuildAndResume()
    }

    /**
     * The decoder took a second or more of pictures and gave none, or took a few and no more for 3 s (report 647: 8 in, 0 out,
     * with 22 s loaded): not waited for until the "stuck loading" time, 10-20 s.
     */
    private fun noPictureOutput() {
        val video = player.videoDecoderCounters?.also { it.ensureUpdated() } ?: return
        val now = SystemClock.elapsedRealtime()
        val taken = video.queuedInputBufferCount
        if (taken != takenBefore) { takenBefore = taken; takenSinceMs = now }
        if (decoderEachChannel || softwareVideo || settings.useTunneling || now - requestedAtMs < 5_000) return
        if (taken == 0 || (taken < 30 && now - takenSinceMs < 3_000) || !gaveNoPicture()) return
        val overSize = keptOverSize
        if (overSize) learnNewDecoderForSize() else decoderEachChannel = true
        app.tiviate.data.EventLog.note("Player", "The video decoder ${videoDecoderName.orEmpty()} took $taken pictures and gave none: a new one, and one for each ${if (overSize) "change of the picture's size" else "channel"} from now on")
        main.removeCallbacks(retryRunnable)
        reconnector.reset()
        rebuildAndResume()
    }

    /** The video decoder was given pictures and none came out. */
    private fun gaveNoPicture(): Boolean = player.videoDecoderCounters?.let {
        it.ensureUpdated()
        it.queuedInputBufferCount > 0 && it.renderedOutputBufferCount + it.droppedBufferCount + it.skippedOutputBufferCount == 0
    } == true

    private fun joinsFields(key: String) = settings.ts.wholePictures && (joinAllFields || key in fieldsTogether)

    /** The picture may go to the decoder in two halves that could go together: interlaced H.264 in MPEG-TS, HLS or not. */
    private fun fieldsApart(key: String, video: Format) = settings.ts.wholePictures && !joinsFields(key) && request?.drm == null &&
        video.containerMimeType == MimeTypes.VIDEO_MP2T && interlacedH264(video)

    private fun jerkCured(cure: JerkCure) {
        jerkCure = null
        val fields = cure.fields && SentPictures.fields
        if (fields) {
            joinAllFields = true
            decoderPrefs.edit().putBoolean("join_fields", true).apply()
        } else if (cure.newDecoder) decoderEachChannel = true
        else return
        app.tiviate.data.EventLog.note("Player", "The picture is steady now: ${if (fields) "both fields of a picture go to the decoder together" else "a new decoder for each channel"} from now on")
    }

    private fun learnNewDecoderForSize() {
        newDecoderForSize = true
        decoderPrefs.edit().putBoolean("new_for_size", true).apply()
    }

    /** The channel playing now when its stream is HLS (read by [stuckWithData]). */
    private var hlsChannelKey: String? = null

    // ---- The second player (libmpv) ----
    // When Media3 gives up on a picture or format problem, the same link plays with mpv on the same surface, once per tune;
    // then, as before, the provider's other servers and the channel's copies. A refusal or a network failure skips it (mpv
    // would meet the same answer). Settings → Playback switches the automatic step off; Options → Player picks one by hand.
    private var mpvPlayer: MpvPlayer? = null
    private val mpv: MpvPlayer get() = mpvPlayer ?: MpvPlayer(context).also { it.listener = mpvListener; mpvPlayer = it }
    private var mpvActive = false
    /** This tune went to the second player already: never back and forth. */
    private var mpvTried = false
    private var mpvRestarts = 0
    /** Channels the second player rescued this run start on it next time (until Tiviate starts again). */
    private val mpvLearned = HashSet<String>()
    /** Options → Player and Stats: the second player plays the channel now. */
    val onSecondPlayer: Boolean get() = mpvActive
    private val frozenPicture = FrozenPictureWatch()
    private val jerking = JerkWatch()

    /** When the current AVS picture started buffering with data but no frame out (tick watch). */
    private var avsStuckSinceMs = 0L
    private var avsStuckNotedKey: String? = null

    /** The video decoder gave its pictures out of order (1080i50 fields): next decoder, or tunneling. */
    private fun decoderOutOfOrderNative() = stutterFallback("pictures out of order")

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
        if (request?.channelKey?.let(tunnelingChannels::add) == true) persistLearned()
        app.tiviate.data.EventLog.note("Player", "Stutter ($reason) on ${videoDecoderName ?: "?"}: tunneling for this channel (chip deinterlaces)")
        return true
    }

    /** The video decoder gave its pictures out of order: the device's next decoder (its other hardware one, then software). */
    private fun decoderOutOfOrder() {
        val name = videoDecoderName ?: return
        val key = request?.channelKey ?: return
        val avoided = avoidedByChannel[key].orEmpty()
        if (settings.useTunneling || name in avoided) return
        if (SentPictures.timesAreWrong) {
            app.tiviate.data.EventLog.note("Player", "Pictures came out of order from $name, but the stream's own times are wrong: the decoder stays")
            return
        }
        // GitHub #170: the decoder was given a picture's two fields one by one. Before it is given up, it gets them
        // together (interlaced H.264 on plain TS links only: elsewhere there are no fields to join, reports 512, 527, 529).
        val now = SystemClock.elapsedRealtime()
        if (SentPictures.fields && !joinsFields(key)) {
            fieldsTogether += key
            freshForOrder[key] = now
            app.tiviate.data.EventLog.note("Player", "The video decoder $name gave its pictures out of order (the picture stuttered): both fields of a picture go to it together on this channel")
            rebuildAndResume()
            return
        }
        // Reports 506, 513: the pictures are put in order after the decoder, which stays. Another one only when that doesn't do.
        // Reports 681, 682, 698 (MediaTek): so far out of order that the most was kept back, nearly every picture then came
        // too late. Such a decoder is started afresh (682 had played well for minutes, 706 for hours), and only when that didn't
        // last a minute, the next one takes over.
        val kept = outOfOrder.places
        val tooFar = kept >= OutOfOrderWatch.MAX_PLACES
        if (tooFar && freshForOrder[key]?.let { now - it < 60_000 } != true) {
            freshForOrder[key] = now
            app.tiviate.data.EventLog.note("Player", "The video decoder $name gave its pictures $kept or more places too late (the picture stuttered): started afresh")
            rebuildAndResume()
            return
        }
        if (kept > keptForOrder && !tooFar) {
            putInOrder[key] = kept
            keptForOrder = kept
            outOfOrder.reset()
            app.tiviate.data.EventLog.note("Player", "The video decoder $name gave its pictures up to $kept places too late (the picture stuttered): put in order from now on for this channel")
            return
        }
        if (softwareTooSlowFor(key)) {
            app.tiviate.data.EventLog.note("Player", "The video decoder $name gave its pictures out of order, and stays: the software one is too slow for this channel")
            return
        }
        avoidedByChannel[key] = avoided + name
        avoidedNow = avoided + name
        val message = "The video decoder $name gave its pictures out of order (the picture stuttered): the next decoder for this channel"
        // Reported only when the decoder before it did the same: the first change is the cure (report 529).
        if (avoided.isEmpty()) app.tiviate.data.EventLog.note("Player", message) else app.tiviate.data.EventLog.problem("Player", message)
        rebuildAndResume()
    }

    /**
     * Interlaced stutter recovery, hardware first. Tunneling before avoiding any decoder:
     * avoiding the chip decoder is learned globally and used to leave later channels on a
     * software decoder (1080i slideshow, no hardware called). A software decoder found in
     * use goes straight back to the chip. Only stutter that survives tunneling tries the
     * next hardware decoder; software is substituted only when no hardware decoder exists.
     */
    private fun stutterFallback(reason: String) {
        val name = videoDecoderName ?: return
        if (settings.preferSoftwareVideo) return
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
            if (!forceTunneling(reason)) rebuildAndResume()
            return
        }
        // DASH dropped frames are the network/adaptive switch, not a decoder to avoid: avoiding
        // the chip decoder is learned globally and broke later MPDs. Previous behaviour: play on.
        if (isDashRequest()) return
        val effectiveTunneling = settings.useTunneling && !TvAvs.anySoftwareForced()
        if (!effectiveTunneling && forceTunneling(reason)) return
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

    private fun screenRate(): Float? = runCatching {
        (context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate
    }.getOrNull()

    private var refreshNs = 0L
    private var refreshAskedMs = 0L

    /** How long the screen shows one refresh, asked once a second ("Match refresh rate" changes it); 0 when it doesn't say. Playback thread. */
    private fun screenRefreshNs(): Long {
        val now = SystemClock.elapsedRealtime()
        if (refreshAskedMs == 0L || now - refreshAskedMs >= 1_000) {
            refreshAskedMs = now
            refreshNs = screenRate()?.takeIf { it >= 20f }?.let { (1_000_000_000 / it).toLong() } ?: 0
        }
        return refreshNs
    }

    /**
     * For the log, when a channel that played is left: the pictures its decoder was given, how many were shown and how
     * many came too late, and the video's rate against the screen's. A picture that jerks shows here and nowhere else.
     */
    private fun playedNote(p: ExoPlayer, playedMs: Long): String? {
        val c = p.videoDecoderCounters ?: return null
        c.ensureUpdated()
        fun rate(f: Float) = String.format(java.util.Locale.ROOT, "%.2f", f)
        val screen = screenRate()
        val rates = listOfNotNull(_state.value.frameRate?.let { "${rate(it)} fps" }, screen?.let { "screen ${rate(it)} Hz" }).joinToString(", ")
        return "Watched ${playedMs / 1000} s: pictures ${c.queuedInputBufferCount} in, ${c.renderedOutputBufferCount} shown, " +
            "${c.droppedBufferCount} late (${c.maxConsecutiveDroppedBufferCount} in a row, ${c.droppedToKeyframeCount} jumps to a keyframe, " +
            "${c.droppedInputBufferCount} never decoded), ${c.skippedOutputBufferCount} skipped" +
            (if (keptForOrder > 0) ", put in order ($keptForOrder)" else "") +
            (if (rates.isEmpty()) "" else "; $rates") + (videoDecoderName?.let { "; $it" } ?: "")
    }

    /** For tests: the inputs the video decoder was given and the pictures shown, since the stream last started. */
    @androidx.annotation.VisibleForTesting
    fun pictureCounts(): Pair<Int, Int>? = player.videoDecoderCounters?.let { it.ensureUpdated(); it.queuedInputBufferCount to it.renderedOutputBufferCount }

    /** For tests: the video decoders made for the stream playing now; 0 when the last channel's was handed on. */
    @androidx.annotation.VisibleForTesting
    fun videoDecodersMade(): Int = player.videoDecoderCounters?.also { it.ensureUpdated() }?.decoderInitCount ?: 0

    /** For the log: how much each decoder took in and gave out, which shows which one a stall is in (report 318). */
    private fun decoderCounts(p: ExoPlayer): String {
        fun of(name: String, c: androidx.media3.exoplayer.DecoderCounters?) =
            c?.let { it.ensureUpdated(); "$name ${it.queuedInputBufferCount} in, ${it.renderedOutputBufferCount} out, ${it.droppedBufferCount} late, ${it.skippedOutputBufferCount} skipped" } ?: "$name no decoder"
        return of("picture", p.videoDecoderCounters) + ", " + of("sound", p.audioDecoderCounters)
    }

    /** A software decoder exists for this picture codec; AVS usually has none, so "software from now on" would only hurt later channels. */
    private fun hasSoftwareVideo(mime: String?): Boolean = mime != null && runCatching {
        MediaCodecUtil.getDecoderInfos(mime, false, false)
    }.getOrDefault(emptyList()).any { !it.hardwareAccelerated }

    /**
     * Report 318 (Galaxy S25 Ultra, FHD channels with Dolby sound): "Stuck loading" with 13 s of the stream downloaded, so
     * it isn't the network: a decoder isn't taking the data. The one stuck gives way to the software one, for this run of
     * the app, as after a frozen picture or a failed sound decoder. False when no decoder is stuck (the stream then only
     * starts again) or nothing is left to try.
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
        val sound = p.audioDecoderCounters?.also { it.ensureUpdated() }
        // A decoder that was given nothing ("picture 0 in") isn't the one stuck: another decoder can't help (GitHub #221).
        val pictureNoInput = p.videoFormat != null && video != null && video.queuedInputBufferCount == 0
        val hlsKey = hlsChannelKey
        val stuck = stuckDecoder(
            // Pictures left out as late came out of the decoder too: it is slow, not stuck.
            pictureIn = video?.queuedInputBufferCount ?: 0, pictureOut = video?.let { it.renderedOutputBufferCount + it.droppedBufferCount } ?: 0,
            soundIn = sound?.queuedInputBufferCount ?: 0, soundOut = sound?.renderedOutputBufferCount ?: 0,
            deviceSound = p.audioFormat?.sampleMimeType in DEVICE_DECODED_SOUND && !softwareAudio && !settings.preferSoftwareAudio && audioDecoderName?.startsWith("ffmpeg") != true,
        )
        when {
            pictureNoInput && hlsKey != null && noteNonIdr(hlsKey) ->
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded and no picture reaching the decoder: the stream's I-frames count as keyframes for this channel")
            stuck == StuckDecoder.SOUND && !softwareAudio && !settings.preferSoftwareAudio && audioDecoderName?.startsWith("ffmpeg") != true -> {
                softwareAudio = true
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded: TVphile's own sound decoder (${p.audioFormat?.sampleMimeType}) from now on")
            }
            // Report 717: kept from a channel with another picture size, it took 1123 pictures and gave one.
            stuck == StuckDecoder.PICTURE && videoDecoderKept && request?.channelKey?.let(newDecoderChannels::add) == true -> {
                surfaceHeld = true
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded and no pictures out of the decoder kept from the channel before: a new one for this channel (${decoderCounts(p)})")
            }
            pictureStuck && !softwareVideo && !settings.preferSoftwareVideo && !settings.preferSoftwareDecoder && !settings.useTunneling &&
                settings.softwareFallbackAllowed && !isSoftwareDecoder(videoDecoderName) && !softwareTooSlowFor(request?.channelKey) &&
                (BuildConfig.FORM_FACTOR != "tv" || hasSoftwareVideo(p.videoFormat?.sampleMimeType)) -> {
                softwareVideo = true
                request?.channelKey?.let(softwareVideoChannels::add)
                surfaceHeld = true // the stuck decoder may not let go of it in time (report 645)
                app.tiviate.data.EventLog.note("Player", "Stuck with the stream downloaded and no pictures out: software video decoder for this channel")
            }
            else -> {
                // Once for a stall, not at every retry of it.
                if (stuck != null && reconnector.attempt == 1) app.tiviate.data.EventLog.problem("Player", "Stuck with the stream downloaded in the ${stuck.name.lowercase()} decoder, and no other decoder left to try; ${decoderCounts(p)}")
                return false
            }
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
        val kind = TvAvs.kindForFormat(format?.label, format?.sampleMimeType) ?: return false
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
        if (P2pResolver.isP2p(url)) return P2pResolver.resolve(context, url) ?: url
        val external = UdpProxy.rewrite(url, settings.udpProxy)
        if (external != url) return external
        return multicastProxy.start(url) ?: url
    }

    private fun nativeFallback(format: Format?, reason: String): Boolean {
        if (nativeActive) return true
        val kind = TvAvs.kindForFormat(format?.label, format?.sampleMimeType) ?: return false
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
        // LAN AVS2 behind an rtp2http unicast link -- and an original
        // rtp/udp link the local proxy would rewrite -- is that deliberate
        // attempt, first: DIYP's native choice pictures the raw group on
        // TCL while the http form can come up audio-only, so waiting for
        // a no-picture verdict on http only delays the route that works
        // (the reported at-least-3 s LAN start). Known AVS2/AVS3 always,
        // and under global native decoding any live channel on MStar-AVS2
        // firmware even before demux names the codec (kind still null on
        // a generic zap -- the old MStar-only gate missed exactly that
        // first tune). The http form stays as the one fallback if the
        // group itself fails; other firmware keeps http first.
        val scrambleFiltered = r.channelKey in scrambleFilteredKeys
        val requestedUrl = urlOverride ?: if (scrambleFiltered) {
            scrambleProxy.start(r.url, r.headers, r.userAgent) ?: playableUrl(r.url)
        } else playableUrl(r.url)
        val derived = when {
            urlOverride != null || scrambleFiltered -> null
            nativeIsRawMulticast(r.url) -> r.url
            else -> originalMulticastFromRtp2Http(r.url)
        }
        // Auto-extracted profile: MT9653-class firmware registers no
        // AVS2 component for apps (decoder name null, SoC identity may
        // also be hidden on export firmware), and what pictured/failed
        // here before is mined from the diary -- the player applies
        // that verdict itself instead of waiting for a screenshot.
        val autoProfile = RouteSelfCheck.deviceProfile()
        val multicastFirst = derived != null && !autoProfile.multicastProvenBad &&
            nativeLanMulticastFirst(
                settings.avs.globalNativeDecoding, kind,
                autoProfile.multicastFirstFirmware,
            )
        val attempts = nativeAttemptOrder(
            nativeRtp2HttpAttempts(requestedUrl, derived, multicastFirst),
            if (urlOverride == null) nativePictureUrls[r.channelKey] else null,
            multicastFirst,
        ).distinct()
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
            // Whatever form is second (unicast behind multicast, or the
            // group behind a pictured-first unicast) is the one fallback.
            nativeHttpFallbackUrl = attempts.getOrNull(1)
            val rawMulticast = proxied &&
                r.url.substringBefore("://", "").lowercase() in setOf("rtp", "udp")
            nativeOriginalUrl = if (rawMulticast) r.url else derived
            nativeRewrittenFromMulticast = rawMulticast || derived != null
            if (rawMulticast && !multicastFirst) {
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
                        "${label}: LAN multicast; trying original multicast " +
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
                    _state.update { it.copy(isPlaying = true, isBuffering = false, issue = null, issueDetail = null, error = null, retrying = 0, notice = null) }
                    // The held still of the last channel covers the surface
                    // for up to HELD_MS; Media3 drops it on first frame and
                    // mpv in onPlaying, but the native route never did, so a
                    // native picture that was already up stayed hidden
                    // behind the still and the zap read as seconds slower.
                    dropHeldPicture()
                    if (k != null) nativeChannels[req.channelKey] = k else nativeLiveChannels.add(req.channelKey)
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
                        app.tiviate.data.EventLog.note("Player", "${k?.label ?: "Live"}: system native player is showing the picture (${SystemClock.elapsedRealtime() - requestedAtMs} ms from tune)")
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
                    TvAvs.selectedDecoderName(kind), url,
                    settings.avs.globalNativeDecoding, TvAvs.isMtkMStarSoc(),
                ),
            )
        }
        val alternateFormWaiting =
            (nativeHttpFallbackUrl != null &&
                !(if (nativeIsRawMulticast(nativeHttpFallbackUrl!!)) nativeOriginalMulticastTried else nativeHttpFallbackTried)) ||
                (nativeRewrittenFromMulticast && !nativeOriginalMulticastTried && nativeOriginalUrl != null && nativeOriginalUrl != url)
        val (prepareTimeoutMs, renderTimeoutMs) = nativeAttemptTimeouts(alternateFormWaiting)
        if (!native.start(url, r.headers, r.userAgent, place, playWhenReady = pausedAtMs == null, prepareTimeoutMs = prepareTimeoutMs, renderTimeoutMs = renderTimeoutMs)) {
            stopNative()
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
        stopNative()
        // MStar AVS2 tried the original multicast first and it failed
        // (refused, no picture, network): one attempt on the rtp2http
        // http unicast. Never after SERVER_DIED (mediaserver crashed).
        val httpFallback = nativeHttpFallbackUrl
        if (failure != NativeFailure.SERVER_DIED &&
            httpFallback != null &&
            !(if (nativeIsRawMulticast(httpFallback)) nativeOriginalMulticastTried else nativeHttpFallbackTried) &&
            startNative(kind, "alternate link form failed ($why); trying the other form", force = true, urlOverride = httpFallback, originalMulticastRetry = nativeIsRawMulticast(httpFallback), httpFallbackRetry = !nativeIsRawMulticast(httpFallback))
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
        if (failure != NativeFailure.SERVER_DIED &&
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
            kind, failure, settings.avs.globalNativeDecoding,
            autoAvs2NativeOnly(kind),
            r.channelKey in media3AfterNativeKeys,
        )
        val retryLimit = nativeNoPictureRetryLimit(media3FallbackWaiting)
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
            if (!learnedNative) nativeSilentRounds++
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
            nativeChannels.remove(r.channelKey)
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
            nativeChannels.remove(r.channelKey)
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
                kind, failure, settings.avs.globalNativeDecoding,
                autoAvs2NativeOnly(kind),
                r.channelKey in media3AfterNativeKeys,
            )
        ) return false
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
        replacePlayer()
        startCurrent(keepPlace = true)
    }

    /** Reports 278, 279, 330: a list read as one stream failed or stalled before it played: once, the usual HLS player instead. */
    private fun leaveAllAudioPath(r: Request, why: String): Boolean {
        if (!allAudioPath || r.played) return false
        rememberAllAudioFailed(r.channelKey)
        app.tiviate.data.EventLog.note("Player", "${app.tiviate.data.Logs.archiveForm(r.url)}: every sound track failed (${app.tiviate.data.Logs.clean(why).take(160)}); the usual HLS player instead")
        main.removeCallbacks(retryRunnable)
        reconnector.reset()
        _state.update { it.copy(retrying = 0, notice = null) }
        if (gaveNoPicture()) rebuildBeforeStart = true // not with the same stuck decoder (report 647)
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
        // Before anything is concluded about the channel: see [showPlayer]. Another decoder, link or player can't help on a
        // surface that is still held, and "every sound track" was given up on for the channel (report 654).
        if (videoDecoderFailed(error) && !layerRenewed) {
            layerRenewed = true
            surfaceHeld = true
            app.tiviate.data.EventLog.note("Player", "The video decoder couldn't start (${error.cause?.message?.take(160)}): once more on a new surface")
            rebuildAndResume()
            return
        }
        // Nor when the decoder kept from the channel before breaks on this one's first pictures (see [newDecoderForSize]): it was
        // taken for "every sound track failed", or the channel went to another link.
        if (videoDecoderBroke(error) && !layerRenewed && (keptOverSize || !r.played) && decodersNoted.none { it.startsWith("video ") }) {
            layerRenewed = true
            if (keptOverSize) learnNewDecoderForSize()
            app.tiviate.data.EventLog.note("Player", "The video decoder kept from the channel before broke (${generateSequence<Throwable>(error) { it.cause }.last().message?.take(160)}${if (keptOverSize) ", another picture size" else ""}): a new one")
            rebuildAndResume()
            return
        }
        if (leaveAllAudioPath(r, generateSequence<Throwable>(error) { it.cause }.last().let { it.message ?: it.javaClass.simpleName })) return
        // A portal's link refused before it played (report 305: create_link's answered 404 every time): the channel's own
        // link, or back to create_link's, once each.
        val refused = httpStatus(error)
        if (refused != null && refused in 400..499) app.tiviate.data.stalker.StalkerLinks.link(r.url)?.let { app.tiviate.data.stalker.StalkerLinks.refused += it.playlistId }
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
                StreamFallback.plainHttp(r.url) != null -> {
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
            (videoDecoderFailed(error) || videoDecoderBroke(error) || isServerDiedCause(error)) &&
                forceMStarAvs2Native(
                    (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat,
                    "AVS2 decoder failed (${error.errorCodeName}); system player, no more MediaCodec",
                ) -> return
            damagedSound(error) && r.drm == null && damagedSoundChannels.add(r.channelKey) -> {
                soundDamaged = true
                app.tiviate.data.EventLog.note("Player", "The channel's sound comes damaged (${generateSequence<Throwable>(error) { it.cause }.last().message}): what can't be read is left out")
                rebuildAndResume()
                return
            }
            // Report 645: the software decoder this channel was given doesn't start here: the device's own again, a new one.
            videoDecoderFailed(error) && softwareVideo -> {
                softwareTooSlow += r.channelKey
                softwareVideoChannels -= r.channelKey
                newDecoderChannels += r.channelKey
                softwareVideo = false
                app.tiviate.data.EventLog.note("Player", "The software video decoder doesn't start on this device: the device's own again for this channel")
                rebuildAndResume()
                return
            }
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
            hlsTracksMismatch(error) && hlsReadStream != r.url && r.drm == null &&
                player.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8 -> {
                hlsReadStream = r.url
                app.tiviate.data.EventLog.note("Player", "The playlist's tracks don't match the stream: reading the stream itself")
                startCurrent(keepPlace = true)
                return
            }
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && r.forcedMime == null && !r.played &&
                !StreamType.isFlvUrl(r.url) -> {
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
                player.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8 -> {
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
                    r.headers.any { (k, v) -> k.equals("User-Agent", ignoreCase = true) && StreamFallback.plainAgent(v) != null }) -> {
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
        }
        val status = httpStatus(error)
        val issue = PlaybackIssue.classify(status, error.errorCode, played = r.played)
        // The server doesn't know this link: the next form of it.
        val next = r.alternatives.firstOrNull()
        if (next != null && !r.played && StreamFallback.nextFormWorthTrying(issue)) {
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
        if (other != null && !r.played && StreamFallback.worthTrying(issue, r.triedOtherFormat)) {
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
        // Nor a picture larger than any of the device's decoders takes (report 558: 4K H.264 on a small box).
        val beyondDevice = player.currentTracks.groups.any { g -> g.type == C.TRACK_TYPE_VIDEO && (0 until g.length).any { g.getTrackSupport(it) == C.FORMAT_EXCEEDS_CAPABILITIES } }
        if (issue == PlaybackIssue.UNSUPPORTED_FORMAT && !beyondDevice) app.tiviate.data.EventLog.problem("Player", what) else app.tiviate.data.EventLog.note("Player", what)
        reconnector.onIssue(issue, status?.let { "HTTP $it" } ?: error.errorCodeName, played = r.played)
    }

    override fun togglePause() {
        if (request == null) return
        if (mpvActive) {
            val paused = !_state.value.isPaused
            mpvPlayer?.setPaused(paused)
            _state.update { it.copy(isPaused = paused) }
            return
        }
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
                        stopNative()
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
        if (mpvActive) { if (_state.value.isPaused) togglePause(); return }
        pausedAtMs = null
        rewound = false
        _state.update { it.copy(isPaused = false) }
        val kind = nativeKind
        if (nativeActive) {
            stopNative()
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
        // "Try again" starts over from the best known link, with format guessing allowed again (and the second player after it).
        leaveMpv()
        layerRenewed = false
        mpvTried = false
        mpvRestarts = 0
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
        _state.update { it.copy(error = null, issue = null, issueDetail = null, isBuffering = true) }
        // "Try again" may hand the picture to the system player again; a channel
        // learned to need it goes straight there.
        nativeNoPictureRetries = 0
        nativeSilentRounds = 0
        pendingNativeKind = null
        pendingNativeGeneric = false
        main.removeCallbacks(nativeSilentRetry)
        request?.channelKey?.let { nativeTriedKeys.remove(it); nativeUnavailable.remove(it); media3AfterNativeKeys.remove(it); scrambleFilteredKeys.remove(it) }
        val learnedNative = request?.channelKey?.let { nativeChannels[it] ?: mStarNativeChannels[it] }
        val req = request
        if (learnedNative != null) {
            stopNative()
            if (startNative(learnedNative, "try again through the system player", force = true)) return
        } else if (req != null && archiveSpan == null && !req.channelKey.startsWith(VOD_KEY) && !settings.liveRewind &&
            nativeLiveFirst(
                settings, BuildConfig.FORM_FACTOR == "tv", settings.tvDecoderMode,
                isLive = true, hasDrm = req.drm != null, isDash = isDashRequest(req),
                hasExternalSubtitle = req.subtitle != null, url = req.url, hasUdpProxy = true,
            )
        ) {
            stopNative()
            if (startNative(null, "try again; system player (native decode) before Media3", force = true)) return
        }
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
        if (mpvActive) return null // live channels only on the second player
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
        if (mpvActive) return
        val info = seekInfo() ?: return
        if (nativeActive) {
            nativePlayer?.seekTo(positionMs.coerceIn(0, info.durationMs))
            return
        }
        // Discussion #184: in the programme on air, no nearer "now" than the archive may hold.
        val limit = archiveSpan?.takeIf { archiveToNow }?.let { onAirSeekLimit(it.first, System.currentTimeMillis()) } ?: info.durationMs
        val target = positionMs.coerceIn(0, minOf(info.durationMs, limit))
        // A held arrow seeks several times a second and keeps the player loading: each jump starts the "stuck loading"
        // time again, or a long rewind counts as a hung stream and reconnects.
        watchdog.reset()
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
        if (mpvActive) return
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
        // Callers may arrive from a background coroutine (e.g. after a playlist sync): the player only runs on its own thread.
        if (Looper.myLooper() != player.applicationLooper) { main.post { stop() }; return }
        main.removeCallbacks(retryRunnable)
        main.removeCallbacks(nativeSilentRetry)
        main.removeCallbacks(reopenRunnable)
        val hdr = !mpvActive && player.videoFormat?.let(::hdrKind) != null
        leaveMpv() // also ends a wait for mpv's surface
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
        dropHeldPicture()
        _state.value = PlaybackState()
        dropBuffer()
        // GitHub #231: the layer kept the film's last HDR picture under the menus, and the TV stayed in Dolby Vision until the
        // app was closed. A new, empty layer lets it go back.
        if (hdr) { surfaceHeld = true; showPlayer() }
    }

    override fun release() {
        main.removeCallbacksAndMessages(null)
        nativePlayer?.stop()
        multicastProxy.stop()
        nativeKind = null
        leaveMpv()
        mpvPlayer?.release()
        mpvPlayer = null
        liveBuffer?.clear()
        player.removeListener(listener)
        player.release()
    }

    // The system player chooses its own tracks; listing Media3's stale ones
    // would offer picks that do nothing.
    override fun audioTracks(): List<TrackOption> = when {
        nativeActive || codecFallbackActive -> emptyList()
        mpvActive -> mpvOptions("audio")
        else -> options(C.TRACK_TYPE_AUDIO)
    }
    override fun textTracks(): List<TrackOption> = when {
        nativeActive || codecFallbackActive -> emptyList()
        mpvActive -> mpvOptions("sub")
        else -> options(C.TRACK_TYPE_TEXT)
    }
    override fun videoTracks(): List<TrackOption> =
        if (nativeActive || codecFallbackActive || mpvActive) emptyList() else options(C.TRACK_TYPE_VIDEO)

    /** The second player's tracks; [TrackOption.groupIndex] carries mpv's track id. */
    private fun mpvOptions(type: String): List<TrackOption> = mpvPlayer?.tracks().orEmpty().filter { it.type == type }.mapIndexed { i, t ->
        val name = t.title ?: t.language?.let { Locale.forLanguageTag(it).displayLanguage.takeIf(String::isNotBlank) } ?: "Track ${i + 1}"
        val channels = when (t.channels) { 0 -> null; 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${t.channels} ch" }
        TrackOption(t.id, 0, listOfNotNull(name, t.codec?.uppercase(Locale.ROOT), channels.takeIf { type == "audio" }).joinToString(" · "), t.selected, t.language, "mpv:${t.id}")
    }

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
        if (mpvActive) return mpvPlayer?.stats() ?: PlaybackStats()
        val v = player.videoFormat
        val a = player.audioFormat
        return PlaybackStats(
            videoCodec = v?.let { codecName(it) },
            width = v?.width?.takeIf { it > 0 } ?: 0,
            height = v?.height?.takeIf { it > 0 } ?: 0,
            frameRate = v?.frameRate?.takeIf { it > 0 } ?: _state.value.frameRate,
            videoBitrate = v?.bitrate?.takeIf { it > 0 } ?: _state.value.bitrateKbps?.times(1000),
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
            engine = "Media3",
            decoder = videoDecoderName,
            hdr = v?.let(::hdrKind),
        )
    }

    /** The HDR kind the stream states (what reaches the screen depends on the TV); null for SDR or unsaid. */
    private fun hdrKind(f: Format): String? = when {
        f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION || f.codecs?.substringBefore('.')?.lowercase(Locale.ROOT) in setOf("dvhe", "dvh1", "dvav", "dva1") -> "Dolby Vision"
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10 (PQ)"
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
        else -> null
    }

    private fun codecName(f: Format): String =
        (f.codecs?.substringBefore('.')?.takeIf { it.isNotBlank() } ?: f.sampleMimeType?.substringAfter('/') ?: "?").uppercase(Locale.ROOT)

    override fun selectAudio(option: TrackOption) {
        failedAudioSignatures.clear() // a hand pick may retry a shape that failed automatically
        audioGuardSignature = null
        if (mpvActive) { mpvPlayer?.selectAudio(option.groupIndex); _state.update { it.copy(tracksVersion = it.tracksVersion + 1) }; return }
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
        if (mpvActive) { mpvPlayer?.selectSubtitle(option?.groupIndex); _state.update { it.copy(tracksVersion = it.tracksVersion + 1) }; return }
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
        val old = boundView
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
        if (mpvActive) {
            // mpv draws on the new view (a screen rebuilt, the app back): Media3 stays off it and mpv follows the surface.
            (old?.videoSurfaceView as? android.view.SurfaceView)?.holder?.removeCallback(mpvSurface)
            view.player = null
            view.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
            val holder = (view.videoSurfaceView as? android.view.SurfaceView)?.holder ?: return
            holder.addCallback(mpvSurface)
            holder.surface?.takeIf { it.isValid }?.let { mpvSurface.surfaceCreated(holder) }
            return
        }
        view.player = player
        // A channel waiting for mpv's surface on the old view waits on this one (the app back on screen, report 480).
        val waiting = surfaceWaitReason ?: return
        cancelSurfaceWait()
        if (!startMpv(waiting)) startCurrent()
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
        private const val MAX_NATIVE_AVS2_CHANNELS = 512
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

        /** The still of the last picture: wide enough for a moment on a TV, 2 MB. */
        private const val HELD_WIDTH = 960
        /** A channel that takes longer shows the spinner alone: the old picture would look like the new channel. */
        private const val HELD_MS = 10_000L
        private const val HELD_TAIL_MS = 120L
        private const val HELD_RESIZE_MS = 450L

        /** How many times a tune the second player opens a live stream again after the server closed it. */
        private const val MPV_RESTARTS = 3
        /** How long mpv waits for the picture's surface before the usual player takes the channel (report 480). */
        private const val SURFACE_WAIT_MS = 3_000L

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

/** The video's decoder couldn't be set up at all. */
internal fun videoDecoderFailed(error: PlaybackException): Boolean =
    error is androidx.media3.exoplayer.ExoPlaybackException && error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED &&
        error.rendererFormat?.sampleMimeType?.let(MimeTypes::isVideo) == true

/** The video's decoder started, and failed while decoding. */
internal fun videoDecoderBroke(error: PlaybackException): Boolean =
    error is androidx.media3.exoplayer.ExoPlaybackException && error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED &&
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
private class HlsIgnoringPlaylistCodecs(
    private val base: androidx.media3.exoplayer.hls.HlsExtractorFactory,
) : androidx.media3.exoplayer.hls.HlsExtractorFactory by base {
    override fun createExtractor(
        uri: android.net.Uri, format: androidx.media3.common.Format, muxedCaptionFormats: List<androidx.media3.common.Format>?,
        timestampAdjuster: androidx.media3.common.util.TimestampAdjuster, responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: androidx.media3.extractor.ExtractorInput, playerId: androidx.media3.exoplayer.analytics.PlayerId,
    ) = base.createExtractor(
        uri, format.buildUpon().setCodecs(null).build(), muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId,
    )
}

/**
 * Media3's HLS reader as its no-argument default (CEA-608 offered, H.264/H.265 sample dependencies read), with I-frames
 * counted as keyframes: for streams without IDR frames (GitHub #221). Only that constructor sets the dependencies itself.
 */
private fun nonIdrHlsExtractors() = androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES, true)
    .experimentalSetCodecsToParseWithinGopSampleDependencies(C.VIDEO_CODEC_FLAG_H264 or C.VIDEO_CODEC_FLAG_H265)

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
