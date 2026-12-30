package app.tiviate.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.tiviate.data.ai.McpServer
import java.io.File
import app.tiviate.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.catch
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.onEach

/** Enum names shown on screen, in the viewer's language. */
interface Labelled {
    val english: String
    val label: String get() = app.tiviate.ui.t(english)
}

/** GitHub #165: subtitle size as a share of the picture's height; null = the TV's caption setting. */
enum class SubtitleSize(override val english: String, val fraction: Float?) : Labelled {
    TV("TV setting", null), SMALL("Small", 0.042f), MEDIUM("Medium", 0.0533f), LARGE("Large", 0.068f), EXTRA_LARGE("Extra large", 0.085f),
}

/** GitHub #165: the share of the picture kept free below subtitles (Media3's own is 0.08): higher clears the info bar. */
enum class SubtitlePosition(override val english: String, val bottomFraction: Float) : Labelled {
    // #169: "A little higher" was too high on some channels: a step half as high before it.
    BOTTOM("At the bottom", 0.08f), SLIGHTLY_HIGHER("Just above the bottom", 0.12f), A_LITTLE_HIGHER("A little higher", 0.16f), HIGHER("Higher", 0.26f),
}

/** GitHub #165: the box behind subtitles; TV = the TV's caption setting (and the channel's own box, when it sends one). */
enum class SubtitleBackground(override val english: String) : Labelled { TV("TV setting"), NONE("None"), BLACK("Black"), SEE_THROUGH("See-through") }

/** Discussion #175: the AI translation's colour; TV setting = the TV's caption colour (Settings → Accessibility → Captions). */
enum class SubtitleColor(override val english: String, val argb: Long?) : Labelled {
    TV("TV setting", null), WHITE("White", 0xFFFFFFFF), YELLOW("Yellow", 0xFFFFEB3B), CYAN("Cyan", 0xFF4DD0E1), GREEN("Green", 0xFF81C784),
}

/** Live voice translation display (owner screenshot, 26 Dec 2026): both lines, or only one of them. */
enum class SubtitleDisplayMode(override val english: String) : Labelled {
    BILINGUAL("Bilingual"), TRANSLATION_ONLY("Translation only"), ORIGINAL_ONLY("Original only"),
}

/** Buffer size: minimum/maximum buffer and how much must be buffered to start / restart after a stall. */
enum class BufferPreset(override val english: String, val minMs: Int, val maxMs: Int, val startMs: Int, val restartMs: Int) : Labelled {
    SMALL("Small (fastest start)", 5_000, 20_000, 750, 2_000),
    MEDIUM("Medium", 15_000, 40_000, 1_500, 3_000),
    LARGE("Large", 30_000, 90_000, 2_500, 5_000),
    VERY_LARGE("Very large (weak connections)", 60_000, 180_000, 4_000, 8_000),
    ;

    companion object {
        /** Reads a stored name, including the names older versions saved. */
        fun fromStored(name: String?): BufferPreset = when (name) {
            null -> MEDIUM
            "FAST" -> SMALL
            "NORMAL" -> MEDIUM
            "STABLE" -> LARGE
            else -> runCatching { valueOf(name) }.getOrDefault(MEDIUM)
        }
    }
}

/** TV decoder choice (Settings → Playback → Decoder). Phone keeps its own switches; this is read only on TV. */
enum class DecoderMode(override val english: String) : Labelled {
    DEFAULT("Use the default decoder"),
    HARDWARE("Native hardware decoder first"),
    EXO("ExoPlayer (Media3) decoder"),
    SYSTEM_VIEW("System default view (TextureView)"),
    SOFTWARE("Always use the software decoder"),
    EXTERNAL("Always use an external player"),
}

enum class StereoUpmixMode(override val english: String) : Labelled {
    OFF("Off"), SURROUND("Surround"), FULL_STEREO("Full stereo"),
}

/**
 * Dolby Vision output (Settings → Playback → Decoder), phone and TV. AUTO hands a Dolby Vision
 * track to the box's own DV decoder when it registered one; ASSUME_SUPPORTED also offers a DV
 * decoder registered under another mime (found by component name); ASSUME_UNSUPPORTED never
 * offers a DV decoder -- an adaptive manifest's HDR10/HLG rendition is preferred, and a lone
 * compatible-profile (7/8/10) stream is attempted through its HEVC/AV1 base layer. There is no
 * DV-to-HDR10+ conversion: that needs the private media3 fork FongMi ships, public Media3 has
 * no such API, so it is not faked here.
 */
enum class DolbyVisionPolicy(override val english: String) : Labelled {
    AUTO("Dolby Vision: automatic"),
    ASSUME_SUPPORTED("Dolby Vision: always try the box decoder"),
    ASSUME_UNSUPPORTED("Dolby Vision: display has none (HDR10/base layer)"),
}

/** GitHub #202: which of a channel's quality copies a list shows and plays first ([rank] as [app.tiviate.core.match.QualityFamily.rank] gives it). */
enum class PreferredQuality(override val english: String, val rank: Int) : Labelled {
    BEST("Best", 6), FULL_HD("Full HD", 4), HD("HD", 3), SD("SD", 1),
}

const val DEFAULT_REAR_PERCENT = 85

/** Volume boost steps in dB (Settings → Playback); Just Player boosts up to about 20 dB, Kodi further. */
val BOOST_STEPS = listOf(0, 3, 6, 9, 12)
const val MAX_BOOST_DB = 12
val REAR_PERCENT_RANGE = 50..100

/** Order of channels inside a group. */
enum class ChannelSort(override val english: String) : Labelled {
    PLAYLIST("Playlist order"), NAME("Name"), NUMBER("Number"), NEWEST("Newest first"), MOST_WATCHED("Most watched"), MANUAL("My order"),
}

/** What a playlist opens on when you switch to it. */
enum class OpenOn(override val english: String) : Labelled { ALL("All channels"), FAVORITES("Favorites") }

enum class AccentColor(override val english: String, val argb: Long) : Labelled {
    CYAN("Cyan", 0xFF2EC5E8), BLUE("Blue", 0xFF3B8BFF), INDIGO("Indigo", 0xFF6C7BFF), PURPLE("Purple", 0xFFB06CFF),
    PINK("Pink", 0xFFFF5FA2), RED("Red", 0xFFFF5A5A), ORANGE("Orange", 0xFFFF9A3C), AMBER("Amber", if (BuildConfig.FORM_FACTOR == "tv") 0xFFFFC400 else 0xFFFFC23D),
    YELLOW("Yellow", 0xFFE8E04A), LIME("Lime", 0xFFA6E04A), GREEN("Green", 0xFF45D483), TEAL("Teal", 0xFF2BC2A8),
}

enum class BackgroundTheme(override val english: String) : Labelled { DARK("Dark"), BLACK("Black"), BLUE_GREY("Blue grey") }

enum class FontSize(override val english: String, val scale: Float) : Labelled { SMALL("Small", 0.9f), MEDIUM("Medium", 1.0f), LARGE("Large", 1.15f), XLARGE("Extra large", 1.3f), LARGEST("Largest", 1.6f) }

enum class ClockSize(override val english: String) : Labelled { SMALL("Small"), MEDIUM("Medium"), LARGE("Large") }

/** TV clock display: 12-hour (with AM/PM) or 24-hour. */
enum class ClockFormat(override val english: String) : Labelled { H12("12-hour"), H24("24-hour") }

/** TV clock background: see-through, or a solid box behind the time. */
enum class ClockBackground(override val english: String) : Labelled { TRANSPARENT("Transparent"), OPAQUE("Opaque") }

/** A clock shown over the video in fullscreen. */
enum class ClockCorner(override val english: String) : Labelled { OFF("Off"), TOP_LEFT("Top left"), TOP_RIGHT("Top right"), BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right") }

enum class LogoStyle(override val english: String) : Labelled { ROUNDED("Rounded"), SQUARE("Square"), CIRCLE("Circle") }

/**
 * The fullscreen options cards, in their default order. On TV every visible card sits in the
 * one bottom menu row (there is no second row or Playback sub-menu) and Exit stays last; a new
 * installation shows only channel list, video track, audio track, subtitles, live translation
 * (just before settings), settings, clear channels and programme guide (right of clear
 * channels), with everything else hidden until
 * switched on in Settings → Appearance → Button hide switches.
 * Phone keeps the upstream order and shows everything by default.
 */
val DEFAULT_OPTION_CARDS = if (BuildConfig.FORM_FACTOR == "tv") listOf(
    "option_channels", "option_quality", "option_audio", "option_subtitles", "option_live_translation", "option_settings", "option_clear_recent", "option_programme_guide",
    "option_search", "option_history", "option_movies", "option_series", "option_recordings", "option_my_list",
    "option_multiview", "option_pip", "option_audio_sync", "option_subtitle_sync", "option_display",
    "option_exit_fullscreen", "option_library", "option_archive", "option_start_over", "option_playpause", "option_live", "option_reload",
    "option_previous", "option_recent", "option_speed", "option_zoom", "option_stats", "option_sleep",
    "option_screen_off", "option_record", "option_favorite", "option_channel",
    "option_external", "option_sources", "option_assistant", "option_exit",
) else listOf(
    "option_channels", "option_guide", "option_exit", "option_library", "option_recordings", "option_archive", "option_start_over", "option_playpause", "option_reload", "option_previous", "option_audio", "option_speed", "option_subtitles", "option_display", "option_zoom",
    "option_quality", "option_audio_sync", "option_subtitle_sync", "option_stats", "option_sleep", "option_screen_off", "option_record", "option_multiview", "option_favorite", "option_channel", "option_pip",
    // GitHub #206 (zlxyc): Sources could be neither hidden nor moved; last, where it always showed.
    "option_external", "option_player", "option_search", "option_assistant", "option_settings", "option_this_game", "option_sources",
)

/** The TV default order before the bottom row followed the viewer's order; an untouched saved copy migrates. */
internal val LEGACY_TV_OPTION_CARDS = listOf(
    "option_settings", "option_channels", "option_guide", "option_exit_fullscreen", "option_library", "option_recordings", "option_archive", "option_playpause", "option_live", "option_reload", "option_previous", "option_recent", "option_audio", "option_speed", "option_subtitles", "option_display", "option_zoom",
    "option_quality", "option_audio_sync", "option_stats", "option_sleep", "option_screen_off", "option_record", "option_multiview", "option_favorite", "option_channel", "option_pip",
    "option_external", "option_sources", "option_search", "option_assistant", "option_exit",
)

/** TV cards hidden on a new installation: everything after the screenshot's visible row. */
val DEFAULT_HIDDEN_OPTION_CARDS: Set<String> = if (BuildConfig.FORM_FACTOR == "tv") {
    DEFAULT_OPTION_CARDS.drop(8).toSet() // the eight visible buttons above, live translation included
} else emptySet()

/** The TV default order just before the screenshot defaults; an untouched copy migrates. */
internal val PREVIOUS_TV_OPTION_CARDS = listOf(
    "option_channels", "option_quality", "option_audio", "option_subtitles", "option_display", "option_guide", "option_settings",
    "option_exit_fullscreen", "option_library", "option_recordings", "option_archive", "option_playpause", "option_live", "option_reload",
    "option_previous", "option_recent", "option_clear_recent", "option_speed", "option_zoom", "option_audio_sync", "option_stats", "option_sleep",
    "option_screen_off", "option_record", "option_multiview", "option_favorite", "option_channel", "option_pip",
    "option_external", "option_sources", "option_search", "option_assistant", "option_exit",
)

/** TV bottom menu scale choices (Settings → Appearance); 100% is twice the old compact size. */
val BOTTOM_MENU_SCALE_STEPS = listOf(100, 90, 80, 70, 60, 50)

/** Option cards added after viewers saved their own order, and the card each goes before then. */
val NEWER_CARDS = mapOf("option_this_game" to "option_sources", "option_live_translation" to "option_settings")

/** The TV side menu's entries that can be hidden or moved, in their default order (GitHub #198). The playlist, the
 *  profile and Settings stay where they are. */
val DEFAULT_MENU_ENTRIES = listOf("rail_search", "rail_assistant", "rail_tv", "rail_sports", "rail_radar", "rail_library", "rail_recordings")

/** How the TV guide looks: Tiviate's own, or flat blue like a classic cable box. */
/** ("Default", not the app's name: the Play build has another one.) */
enum class GuideStyle(override val english: String) : Labelled { TIVIATE("Default"), CABLE("Classic cable box") }

/** How the TV guide marks programmes on air. */
enum class GuideHighlight(override val english: String) : Labelled { ON_AIR("On-air programmes"), PROGRESS("Progress only"), NONE("None") }

/** Sports, spoiler-free: whose scores the board hides until the viewer asks (Settings → Sports). */
enum class ScoreSpoilers(override val english: String) : Labelled { OFF("Off"), ALL("All games"), FOLLOWED("Teams you follow") }

/** What D-pad Up/Down do while a channel plays fullscreen. */
enum class UpDownMode { UP_NEXT_DOWN_OPTIONS, ZAP }

/** When playlists (channels and groups) update; "Update now" always works. The guide has its own interval. */
enum class PlaylistUpdate(override val english: String, val days: Int) : Labelled {
    ON_START("When Tiviate starts", 0),
    DAILY("Every day", 1),
    WEEKLY("Every week", 7),
    MONTHLY("Every month", 30),
}

/** How the picture fills the screen; applies to all channels. */
enum class DisplayMode(override val english: String) : Labelled {
    FIT("Fit"),
    FILL("Stretch"),
    ZOOM("Fill screen"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
}

/** How many recent searches Search keeps. */
const val MAX_RECENT_SEARCHES = 8

/** "Stay unlocked": the PIN is asked every time (Settings, a locked channel). */
const val UNLOCK_EVERY_TIME = -1

/** [query] first in the recent searches (once, whatever its case); the oldest past [MAX_RECENT_SEARCHES] go. */
fun rememberSearch(recent: List<String>, query: String): List<String> {
    val q = query.trim()
    if (q.isEmpty()) return recent
    return (listOf(q) + recent.filterNot { it.equals(q, ignoreCase = true) }).take(MAX_RECENT_SEARCHES)
}

/** Settings → Sports. */
data class SportsPrefs(
    /** Scores and fixtures from ESPN (Settings → Sports); off = nothing is asked of it. */
    val sportsScores: Boolean = false,
    /** The leagues picked (ids from [app.tiviate.core.sports.Leagues]); null = the device country's, empty = none. */
    val sportsLeagues: Set<String>? = null,
    /** Discussion #184 (drnks1-rgb): the leagues in the viewer's order (live ones still come first); the rest after, as listed. */
    val sportsLeagueOrder: List<String> = emptyList(),
    /** Followed teams, each "league␟teamId␟name" (␟ = \u001F). */
    val sportsTeams: Set<String> = emptySet(),
    /** A game's channels list 4K first, then FHD, HD, the untagged and SD, as their names say. */
    val sportsBestQuality: Boolean = true,
    /** Spoiler-free: scores hidden until asked. */
    val sportsHideScores: ScoreSpoilers = ScoreSpoilers.OFF,
    /** Resting on a live game's card plays its channel beside the board (an imd-tv idea, off by default). */
    val sportsPreview: Boolean = false,
    /** Sports → "Live events only" (Reddit, flchamp89): what is on now and the provider's event channels, not what starts later. */
    val sportsLiveOnly: Boolean = false,
    /** Discussion #184 (drnks1-rgb): games none of the viewer's channels shows stay out of the scores (finished ones stay). */
    val sportsWithChannelOnly: Boolean = false,
    /** Choose a channel's remembered picks, each as [SportsPicks] keeps it. */
    val sportsPicks: Set<String> = emptySet(),
    /** Countries ("US", "GB") whose channels a game's list puts first; empty: none. */
    val sportsCountries: Set<String> = emptySet(),
    /** The playlist games are looked for in; null: the one in use. */
    val sportsPlaylistId: Long? = null,
    /** Followed teams' games are recorded when a channel is found for them (off by default). */
    val sportsRecordTeams: Boolean = false,
    /** Tiviate opens on Sports (off by default). */
    val sportsMode: Boolean = false,
    /** Kick-offs, goals and results of followed teams as notifications while Tiviate is closed (off by default). */
    val sportsAlertsClosed: Boolean = false,
    /** What those notifications last told, as [app.tiviate.core.sports.SportsAlerts] keeps it. */
    val sportsAlertState: String = "",
)

/** Settings → Recording → Network folder: finished recordings are copied there over SMB and leave the device. */
data class NasPrefs(
    /** Finished recordings are copied to a network folder (SMB) and leave the device ([app.tiviate.data.record.NasConfig]). */
    val nasEnabled: Boolean = false,
    val nasHost: String? = null,
    val nasShare: String? = null,
    val nasFolder: String? = null,
    val nasUser: String? = null,
    /** Kept on this device only (never in a backup or a synced setup). */
    val nasPass: String? = null,
)

/**
 * Settings → Playback → Decoder: the global native decoding (DIYP mode) switch and what this
 * box learned. A nested class keeps [AppSettings]' constructor under the JVM's 255-parameter limit.
 */
data class AvsPrefs(
    /** Global native decoding (DIYP mode), on by default on TV only (off on phone/box -- the box
     *  route is the public library first -- and its row is TV-interface only): every live
     *  channel change is handed straight to the system MediaPlayer (the
     *  firmware's own decoder chain), whatever the codec, with no Media3 identification first;
     *  if that fails, Media3 (the public library) takes over silently. Off: Media3 first, and
     *  only learned or MStar AVS2 channels use the system player (TvAvs2NativeRoute.kt). */
    val globalNativeDecoding: Boolean = BuildConfig.AVS2_ROUTE == "private",
    /** Off by default: after the system player fails (format/no picture), try the named AVS2 MediaCodec component directly (Avs2CodecFallback.kt). Video only. */
    val tryNamedAvs2Decoder: Boolean = false,
    /** Channel keys whose picture only the system player could show; kept on this box across restarts. */
    val nativeAvs2Channels: Set<String> = emptySet(),
    /** Neighbour resolver pre-warming (Settings -> Playback): while a channel plays steadily, the
     *  two channels either side whose links are PHP-style resolvers (x.php?id=...) have their
     *  redirect followed in the background and the final stream address kept a few minutes, so
     *  zapping onto them skips the resolver wait (ResolvePrewarm.kt). On by default, phone too
     *  (a phone running KSWEB is the common case). Kept in this nested class only to hold
     *  [AppSettings]' constructor under the JVM parameter limit. */
    val neighborResolvePrewarm: Boolean = true,
)

/**
 * Sync between devices (Settings → Sync), nested so [AppSettings]' copy$default stays under
 * the dex 8-bit invoke argument count: 250+ fields plus mask parameters overflowed it and
 * Android 17 rejected the class with VerifyError. Kept on this device only (never in backups
 * or synced setups, "sync_" keys), except [cloudSyncLogins].
 */
data class SyncPrefs(
    val syncMode: String = "off",
    val syncAuto: Boolean = true,
    val syncWebdavUrl: String? = null,
    val syncWebdavUser: String? = null,
    val syncWebdavPass: String? = null,
    val syncDriveClientId: String? = null,
    val syncDriveClientSecret: String? = null,
    val syncDriveRefresh: String? = null,
    val syncFolder: String? = null,
    val syncCloudCode: String? = null,
    val syncCloudDevice: String? = null,
    val cloudSyncLogins: Boolean = false,
    val syncBases: String? = null,
    val syncLastAt: Long = 0L,
    val syncLastResult: String? = null,
)

/** Settings → Playback → Advanced: how plain MPEG-TS links are read. One class, as AppSettings' constructor is at the JVM's limit of parameters. */
data class TsReading(
    /** Each picture goes to the decoder in one piece (WholePictures.kt). Off reads these links as before 1.6.1. */
    val wholePictures: Boolean = true,
    /** Beta: put DVB subtitle pages on the stream's own clock (see SubtitleClock.kt). Off keeps main's extractors. */
    val syncDvbSubtitles: Boolean = false,
)

data class AppSettings(
    val activePlaylistId: Long?,
    val bufferPreset: BufferPreset,
    val preferSoftwareDecoder: Boolean,
    /** TV only: which decoder plays. Native hardware by default, so the box chip is called first. */
    val decoderMode: DecoderMode,
    /** Dolby Vision handling on both form factors; see [DolbyVisionPolicy]. */
    val dolbyVisionPolicy: DolbyVisionPolicy,
    /** Decoder component name to try first for video/audio; null = platform order. Never forces an incompatible codec. */
    val preferredVideoDecoder: String?,
    val preferredAudioDecoder: String?,
    /** Settings → Playback: a channel the usual player can't play (its picture or format) is tried with mpv; on by default. */
    val secondPlayer: Boolean,
    val tunneling: Boolean,
    /**
     * Learned on this device (GitHub #170), kept across restarts: video decoders that gave their pictures out of
     * order or failed, so the next one is tried first; and channels that only played smoothly with tunneling
     * (the chip deinterlaces), by engine channel key. Device-only: never in a backup or a synced setup, as
     * decoder names and channel keys belong to this box and its playlists. Changing the decoder mode clears both.
     */
    val avoidedDecoders: Set<String>,
    val tunnelingChannels: Set<String>,
    /** Always play the best quality the TV supports; off = automatic (adapts to the connection). */
    val highestQuality: Boolean,
    val matchRefreshRate: Boolean,
    val defaultUserAgent: String?,
    /** Channel numbers beside names; off by default on TV (owner, 27 Dec), on on the phone. */
    val showChannelNumbers: Boolean,
    val showClock: Boolean,
    val bannerTimeoutMs: Int,
    val lastChannelKey: String?,
    /** The playlist the last channel came from: a favourite from another playlist resumes too (GitHub #70); null = the active one. */
    val lastChannelPlaylistId: Long?,
    /** Last opened category (group, Favorites, Recent or a custom group), see [Category.remember]. */
    val lastGroup: String?,
    /** Open straight into the last channel fullscreen; off = start on the TV guide with the preview. */
    val startFullscreen: Boolean,
    /** Settings → Playlists → Sort favorites: My order (as added or moved), Name or Number (Reddit, r/Tiviate). */
    val favoritesSort: ChannelSort,
    /** Favorites counted 1, 2, 3… in their list, and the number keys pick from them there (Reddit, r/Tiviate). */
    val numberFavorites: Boolean,
    /** Every group counts its channels from 1, and a number picks that place in the group (GitHub discussion #56). */
    val numberEachGroup: Boolean,
    /** Phones upright: the last channel plays on start below the list, without going fullscreen (GitHub discussion #42). */
    val resumeOnPhone: Boolean,
    /** "Easier with your phone" asks for this code (6+ digits) instead of a new random one each time (GitHub #140); null = random. */
    val phoneFixedCode: String?,
    /** Back on the guide asks for a second press before leaving. */
    val confirmExit: Boolean,
    /** Back in the TV guide goes to the playing channel instead of leaving Tiviate (GitHub #63, trmdi). */
    val guideBackToVideo: Boolean,
    /** Back in the TV guide opens the groups, then the side menu, then leaves Tiviate (GitHub #198). */
    val backThroughMenus: Boolean,
    val upDownMode: UpDownMode,
    /** Left/Right in fullscreen switch to the previous/next channel (instead of groups / TV guide). */
    val leftRightZap: Boolean,
    /** Up / CH+ go to the previous channel and Down / CH- to the next (as some remotes and players have it). */
    val invertChannelKeys: Boolean,
    /** OK while watching opens the channel list instead of the options (GitHub issue #10); long OK and Menu still open them. */
    val okOpensChannelList: Boolean,
    /** OK while watching shows the info bar, which hides by itself (a viewer's email); off: the options (or the list, above). */
    val okShowsInfo: Boolean,
    /** A single press past the last channel, programme row or option card goes round to the first and back (Reddit, email). */
    val wrapLists: Boolean,
    /** Headphone, Bluetooth and car steering-wheel Next/Previous change channel (GitHub #76): Tiviate offers a media session. */
    val mediaButtons: Boolean,
    /** Phones held upright: the status bar (clock, battery) stays visible (GitHub #73). Fullscreen still hides it. */
    val statusBarUpright: Boolean,
    /** Channels of hidden groups aren't loaded at all (no guide either): for very big playlists. */
    val skipHiddenGroups: Boolean,
    /** A channel listed several times (multi-source) keeps one number when the list has no tvg-chno. */
    val oneNumberForRepeats: Boolean,
    /** Movies & Series: when an episode ends, the next one plays. */
    val autoNextEpisode: Boolean,
    /** Skip intro / recap and Next episode at the credits from IntroDB's times (introdb.app; off until the viewer turns it on). */
    val introDb: Boolean,
    /** The viewer's own keys for online extras (Settings → API keys); null = not used. */
    val tmdbKey: String?,
    val omdbKey: String?,
    val openSubtitlesKey: String?,
    /** Trakt and Simkl (Settings → API keys), this device only; nested: the constructor is at the JVM's parameter limit. */
    val watchSync: WatchSync,
    /** TV guide, channels with an archive: Left on what's on now goes back to what aired; a long Left opens the groups. */
    val leftToArchive: Boolean,
    /** Off: no TV guide screen; Tiviate opens fullscreen and Back leaves the app. */
    val guideScreen: Boolean,
    /** Audio language picked "for all channels" (ISO 639 code from the stream). */
    val preferredAudioLanguage: String?,
    val subtitlesForAll: Boolean,
    val preferredTextLanguage: String?,
    /** How plain MPEG-TS links are read (upstream 1.6.1): whole pictures, DVB subtitle clock. */
    val ts: TsReading,
    /** Reports 278, 279, 330: live HLS channels of plain TS segments read as one stream, so every sound track shows (HlsAsTsDataSource). */
    val hlsAllAudio: Boolean,
    val displayMode: DisplayMode,
    val zoomPercent: Int,
    val autoStartOnBoot: Boolean,
    val epgPastDays: Int,
    val updateOnStart: Boolean,
    /** TV: programme sources update on every start, independently of the EPG switch below. */
    val sourceUpdateOnStart: Boolean,
    /** TV: the EPG programme guide updates on every start, independently of the source switch above. */
    val epgUpdateOnStart: Boolean,
    val updateIntervalHours: Int,
    /** How many channels the Recent list keeps, and how long a channel must play to be added. */
    val recentCount: Int,
    val recentDelaySec: Int,
    /** Channel list: the programme on now under each name; the description in the details card. */
    val listShowProgramme: Boolean,
    val listShowDescription: Boolean,
    /** TV: the focused channel's programmes beside the channel list, Right goes into them (GitHub #83, #84). */
    val programmesBesideList: Boolean,
    /** Discussion #131 (baloo2): the channel's details card beside the list; off with the programmes off = the list alone. */
    val detailsBesideList: Boolean,
    /** The "Catch-up" badge in the corner while the archive plays (GitHub #105: some want it gone). */
    val catchupBadge: Boolean,
    val guideHighlight: GuideHighlight,
    /** Settings → Appearance → Guide style. */
    val guideStyle: GuideStyle,
    /** Channel list and options close after this many idle seconds; 0 = stay until closed (10 by default: owner, discussion #42). */
    val panelTimeoutSec: Int,
    /** Display mode chosen for single channels ("<playlistId>:<stableKey>"), overriding [displayMode]. */
    val channelDisplayModes: Map<String, DisplayMode>,
    /** Subtitle delay (ms) chosen for single channels ("<playlistId>:<stableKey>"), overriding [subtitleOffsetMs]. */
    val channelSubtitleOffsets: Map<String, Int>,
    // --- B2: organising
    val channelSort: ChannelSort,
    val playlistUpdate: PlaylistUpdate,
    val openPlaylistOn: OpenOn,
    // --- B2: screens
    /** TV guide drawn over the full-screen video (instead of the preview window). */
    val guideOverlay: Boolean,
    /** A smaller video preview at the top of the TV guide, so more of the guide fits (Reddit, 5 Dec 2026). */
    val guideSmallPreview: Boolean,
    /** Phone guide tab last chosen. TV has no This channel tab: OK on a channel opens it, Back returns. */
    val guideThisChannel: Boolean,
    /** Channel list with the video in a small window (instead of over the full-screen video). */
    val listPreview: Boolean,
    val stayOnList: Boolean,
    /** Tune the focused channel after this many seconds of browsing the list; 0 = off. */
    val autoplayDelaySec: Int,
    // --- B2: player
    val optionCards: List<String>,
    val hiddenOptionCards: Set<String>,
    /** The TV side menu's entries in the viewer's order, and the hidden ones (GitHub #198); TV always shows. */
    val menuEntries: List<String>,
    val hiddenMenuEntries: Set<String>,
    /** TV: the bottom playback menu row (Settings → Remote control); off leaves only the info and seek bar. */
    val showBottomMenu: Boolean,
    /** TV bottom menu scale percent (Settings → Appearance); 100 = twice the old compact size. */
    val bottomMenuScalePercent: Int,
    /** Subtitles on by default when the channel's sound is English (Hindi and other channels stay off). */
    val englishSubtitles: Boolean,
    /** Look for a new Tiviate on GitHub Releases once a day. */
    val checkUpdates: Boolean,
    /** "Test builds": pre-releases with the newest fixes are offered too (a report's fix early). */
    val testBuilds: Boolean,
    /** After an update, a short list of what's new in it (assets/whats_new.json). */
    val whatsNew: Boolean,
    /** The versionCode whose "What's new" was shown or skipped (this device only: each device sees its own). */
    val seenVersionCode: Int,
    // --- Parental control
    /** Hash of the parental PIN (see [Parental]); null = no PIN. */
    val pinHash: String?,
    /** A word that opens the parental lock when the PIN is forgotten (an imd-tv idea, 0.7.4); stored hashed, like the PIN. */
    val pinRecoveryHash: String?,
    /** Locked channels as "playlistId:stableKey" and groups as "playlistId|group": they need the PIN to play. */
    val lockedChannels: Set<String>,
    val lockedGroups: Set<String>,
    /** Playlists (ids) locked with the PIN (Settings → Playlists): switching to them, their channels and their settings ask for it. */
    val lockedPlaylists: Set<String>,
    /** Grown-up profiles (ids) that ask for the PIN before someone switches to them. */
    val lockedProfiles: Set<String>,
    /** Record series rules ([app.tiviate.data.record.SeriesRecordings.Rule.stored]). */
    val seriesRecordings: Set<String>,
    /** Probe catch-up on channels whose playlist says nothing about it (many servers keep one anyway). */
    val catchupGuess: Boolean,
    /** Settings open only with the PIN. */
    val lockSettings: Boolean,
    /** Programme reminders, as [Reminders.encode] writes them. */
    val reminders: Set<String>,
    /** Series with "Notify me" on, as [Follows.encode] writes them (JSON). */
    val followedSeries: String?,
    /** Where recordings go (a folder from [app.tiviate.data.record.Recordings.folders]); null = the device. */
    val recordingFolder: String?,
    /** [NasPrefs]: one class, as AppSettings' constructor and copy() would pass the JVM's limit of 255 parameters. */
    val nas: NasPrefs,
    /** [AvsPrefs]: the AVS2 system-player switch and its learned channels (one constructor slot). */
    val avs: AvsPrefs,
    val lastUpdateCheck: Long,
    /** [SyncPrefs]: sync between devices, nested to keep copy$default under the dex limit. */
    val sync: SyncPrefs,
    /** The version the viewer said "Later" to (not offered again; a newer one is). */
    val skippedUpdate: String?,
    val preferSurround: Boolean,
    /** Prefer an AAC sound track when a channel offers several (FongMi's prefer-AAC choice). */
    val preferAac: Boolean,
    /** Audio delay against the picture, ms (+ = sound later). */
    val audioOffsetMs: Int,
    /** Subtitle delay against the picture, ms (+ = subtitles later, - = earlier). */
    val subtitleOffsetMs: Int,
    val pipOnHome: Boolean,
    /** Phones and tablets: leaving Tiviate or turning the screen off keeps the sound playing (notification controls). */
    val backgroundPlayback: Boolean,
    /** Settings → Remote buttons: key code → its own action in fullscreen (see RemoteButtons); absent = as always. */
    val buttonActions: Map<Int, String>,
    /** The same for a double press and for a hold (unset: the button does what it always did). */
    val buttonDoubleActions: Map<Int, String>,
    val buttonLongActions: Map<Int, String>,
    /** Remote buttons' advanced mode: OK, the arrows and CH± can be given actions too (holding Back turns it off). */
    val remoteAdvanced: Boolean,
    /** The spinning wheel while a channel opens or changes (a Reddit request to turn it off). */
    val loadingSpinner: Boolean,
    /** Off: Record disappears everywhere, so nobody fills the storage by mistake (a Reddit request). */
    val recordingAllowed: Boolean,
    /** A scheduled recording starts this many minutes before the programme… */
    val recordEarlyMin: Int,
    /** …and runs this many minutes past the guide's end. */
    val recordLateMin: Int,
    /** Films and episodes get a Speed button, 0.5× to 2×. */
    val filmSpeed: Boolean,
    /** Multi-view: one big tile and three small ones, instead of 2 × 2 (off by default). */
    val multiViewBig: Boolean,
    /** Multi-view with two pictures side by side (Reddit, dberthia); over [multiViewBig]. */
    val multiViewTwo: Boolean,
    /** Multi-view's newer layouts by name (BIG_TWO, PIP; D#122); "" = the two switches above decide. */
    val multiViewLayout: String,
    /** Films and episodes get a Download button; downloads list with the recordings. */
    val downloads: Boolean,
    /** Rewind live TV (off by default): live channels play from Tiviate's own buffer on the device, this many minutes long. */
    val liveRewind: Boolean,
    val liveRewindMinutes: Int,
    /** How far Left/Right (and the remote's rewind and fast-forward keys) skip in the archive, in seconds (GitHub #53). */
    val archiveSkipSec: Int,
    /** A crash is sent to the developer by itself at the next start (Settings → About; off until the viewer turns it on). */
    val autoCrashReports: Boolean,
    /** Household profiles (Settings → Profiles, off by default) and the one watching now. */
    val profiles: Boolean,
    val activeProfileId: Long?,
    /** How many minutes before a programme starts its reminder comes. */
    val reminderLeadMinutes: Int,
    /** GitHub #94: a reminder left unanswered switches to its channel when the programme starts. */
    val reminderAutoSwitch: Boolean,
    /** Reddit (dberthia): the TV guide's own text size; null follows [fontSize]. */
    val guideFontSize: FontSize?,
    /** GitHub #89: the minutes across the phone guide (twice that on wide screens); fewer make the tiles wider. */
    val phoneGuideMinutes: Int,
    /** Search: favourite channels above the others. */
    val searchFavoritesFirst: Boolean,
    /** Search: the last searches show under the empty field. */
    val searchHistoryOn: Boolean,
    /** Newest first, at most [MAX_RECENT_SEARCHES]. */
    val recentSearches: List<String>,
    /** The app's own (FFmpeg) audio decoder first, the device's only as a fallback. */
    val preferSoftwareAudio: Boolean,
    /** Off: the guide keeps titles and times only (saves space on small devices). */
    val guideDescriptions: Boolean,
    /** Reload a playlist when switching to it (Settings → Playlists). */
    val updateOnSwitch: Boolean,
    /** "Show Favorites only": the groups list offers Favorites alone and every playlist opens on it. */
    val favoritesOnly: Boolean,
    /** Search also lists films and series whose name matches. */
    val searchLibrary: Boolean,
    /** Discussion #176: search also looks in programme descriptions and in series' cast, director, genre and plot (slower on big guides). */
    val searchDetails: Boolean,
    /** Discussion #177 (Parental control): films and series marked for adults stay out of every list. */
    val hideAdult: Boolean,
    /** D#177 (Parental control, with a PIN): films and series TMDB rates for this age or older ask for the PIN; 0 = off. */
    val pinAgeLimit: Int,
    /** After the PIN: 0 = locked again when Tiviate leaves the screen, [UNLOCK_EVERY_TIME] = asked each time, else unlocked for this many minutes. */
    val unlockMinutes: Int,
    /** Five wrong PINs in a row pause the PIN pad for a minute. */
    val pinLockout: Boolean,
    /** udpxy-style proxy for udp:// and rtp:// channels ("192.168.1.1:4022"); null = play them directly. */
    val udpProxy: String?,
    /** Dolby / DTS go to the TV or receiver as they are when it can take them; off = Tiviate decodes them. */
    val audioPassthrough: Boolean,
    /** Channel logos: the guide's icon before the playlist's logo. */
    val guideLogosFirst: Boolean,
    /** "Logos folder": a picked folder (document tree link) whose pictures replace channel logos. */
    val logoFolder: String?,
    /** Programmes watched for a minute or more ([WatchedProgramme] entries), newest first. */
    val programmeHistory: List<String>,
    val programmeHistoryOn: Boolean,
    /** Live TV keeps playing while Settings is open (a small picture on TVs and tablets). */
    val playInSettings: Boolean,
    /** Channel logos a fifth bigger, for reading from the sofa (GitHub discussion #20). */
    val bigLogos: Boolean,
    /** The PIN screen closes by itself after this many seconds without a key (0 = never; at least 30 when on). */
    val pinTimeoutSec: Int,
    val alwaysExternalPlayer: Boolean,
    val blackOnSwitch: Boolean,
    /** Phones/tablets: vertical swipes in the screen's outer quarters change brightness (left) / volume (right); the middle still zaps. */
    val touchSideGestures: Boolean,
    /** Phones/tablets: the screen turns with the device even with auto-rotate off (discussion #69). */
    val followTilt: Boolean,
    /** Phones: the fullscreen button keeps the screen upright, the player filling it (Reddit, kaczi99). */
    val fullscreenUpright: Boolean,
    /** A channel that can't play is played from the same channel in another playlist (another provider account). */
    val failoverToOtherPlaylists: Boolean,
    /** The video renders through a TextureView instead of a SurfaceView: switching keeps the last picture, at the cost of HDR/overlay on some TVs. */
    val videoTextureView: Boolean,
    /** A channel that can't play first tries the same channel's other streams inside its own playlist (multi-source lists). */
    val failoverWithinPlaylist: Boolean,
    /** A channel listed several times (multi-source lists) plays as one row, with its repeats as its sources. */
    val repeatsAsSources: Boolean,
    /** One channel listed per quality (SD/HD/FHD/4K) shows once, its best variant; the rest are its sources (#202, TV). */
    val groupQualityVariants: Boolean,
    /** GitHub #202: a channel's quality copies ("DAZN F1 4K", "DAZN F1 HD") show as one row, the others play as its sources. */
    val qualityCopiesAsOne: Boolean,
    val preferredQuality: PreferredQuality,
    // --- Sports
    /** [SportsPrefs]: one class, as AppSettings' constructor and copy() would pass the JVM's limit of 255 parameters. */
    val sports: SportsPrefs,
    /** Sports in the menus and the empty Search (Settings → Sports); off hides it for viewers who don't watch any. */
    val showSports: Boolean,
    /** Radar in the side menus (Reddit, WillingObscurity: some never use it); Search keeps its button. */
    val showRadar: Boolean,
    /** A channel still loading after this long starts again (Reddit, azione1992: 5–30 s like another player); 20 s before. */
    val stuckRestartSec: Int,
    /** Subtitle look (GitHub #165): each over the TV's caption setting, which stays the default. */
    val subtitleSize: SubtitleSize,
    val subtitlePosition: SubtitlePosition,
    /** GitHub #172: subtitles sent as pictures (DVB) moved down (+) or up (−), in % of the picture's height. */
    val pictureSubtitleShift: Int,
    val subtitleBackground: SubtitleBackground,
    /** The AI assistant (owner, 21 Dec 2026): the viewer's own AI service and key; off until the viewer picks one. */
    val aiService: app.tiviate.data.ai.AiService,
    /** GitHub #200 (trmdi): off hides every Ask Tiviate button (side menu, options, search, phone bar); the key stays. */
    val assistantShown: Boolean,
    val aiKey: String?,
    /** null: the service's default ([app.tiviate.data.ai.AiService.defaultModel]); else the one picked from its list. */
    val aiModel: String?,
    /** null: the service's own address; set for Ollama, another service, or a service that moved. */
    val aiAddress: String?,
    /** The assistant may change settings (each change shows Undo); off: it only says where they are. */
    val aiChangesSettings: Boolean,
    /** Subtitle translation (owner, 21 Dec): text subtitles translated by the chosen backend as they appear; off until turned on. */
    val aiSubtitles: Boolean,
    /** The language they're translated into; null = the app's language. */
    val aiSubtitleLanguage: String?,
    /** Translation backend (owner, 30 Dec): local offline by default, Google free, or the custom large model below — never the AI assistant. A stored old name ("AI", a removed free backend) falls back to local in read(). */
    val aiTranslationBackend: app.tiviate.data.ai.TranslationBackend,
    /** The custom large model for translation (owner, 30 Dec): its own OpenAI-compatible address/key/model under Live translation, apart from the AI assistant's. Seeded once from the assistant's fields by the v11 migration. */
    val llmAddress: String?,
    val llmKey: String?,
    val llmModel: String?,
    /** The original line above the translation (discussion #175); kept in step with [aiSubtitleDisplayMode]. */
    val aiSubtitlesBilingual: Boolean,
    /** Subtitle display: bilingual (default, owner screenshot), translation only, or original only. */
    val aiSubtitleDisplayMode: SubtitleDisplayMode,
    /** Discussion #175: the translated line's colour, apart from the original's. */
    val aiTranslationColor: SubtitleColor,
    /** Live subtitles from the sound (a test, off by default): recognised on this device (sherpa-onnx). */
    val aiLiveSubtitles: Boolean,
    /** Legacy cloud speech-to-text model, kept inert (owner, 30 Dec): the cloud source is gone, nothing reads this; the stored value is left alone rather than deleted under the viewer. */
    val aiSpeechModel: String?,
    /** Where live subtitles are recognised: on this device only (sherpa-onnx); a stored "CLOUD" falls back to LOCAL in read(). */
    val aiLiveSubtitleSource: app.tiviate.data.ai.LiveSubtitleSource,
    /** The on-device language pack's code ([app.tiviate.data.ai.SherpaLanguagePack]); unknown codes fall back to zh-en. */
    val aiLiveSubtitlePack: String,
    /** Optional local MCP server for external AI assistants (GitHub #140, off by default; requires [phoneFixedCode]). */
    val mcpEnabled: Boolean,
    /** Optional local Skill / REST API server exposing all tools and /skill.md (GitHub #140, off by default; requires [phoneFixedCode]). */
    val skillServerEnabled: Boolean,
    /** Port for the local MCP / Skill server (default 8787, outside PhoneLink's 8765–8775 range). */
    val mcpPort: Int,
    /** The number of channels beside each group (Reddit, flchamp89: some want them gone); off on TV by default (owner, 25 Dec). */
    val groupCounts: Boolean,
    /** Several playlists: "All playlists" and each playlist as a section in the groups (owner 11 Dec, LAUNCHdano); off = one list. */
    val playlistSections: Boolean,
    /** A goal of a followed team (football, hockey) pops up over any screen while Tiviate is open. */
    val goalAlerts: Boolean,
    // --- B2: appearance
    val accent: AccentColor,
    val backgroundTheme: BackgroundTheme,
    /** Medium by default, TV included (owner, 25 Dec); the TV type scale still multiplies on top. */
    val fontSize: FontSize,
    /** Panel transparency, 0 (solid) to 60 %. */
    val panelTransparency: Int,
    val clockSize: ClockSize,
    val clockShowDate: Boolean,
    val clockFormat: ClockFormat,
    val clockBackground: ClockBackground,
    /** The resolution, frame rate and sound format beside the channel's name in the info bar (Reddit, Fickle_Orange_1787). */
    val showStreamBadges: Boolean,
    /** The info bar on solid black instead of a fade over the picture (Reddit, Academic-Chance4660). */
    val solidInfoBar: Boolean,
    /** Discussion #183: the info bar's own see-through, 0 (dark) to 60 %. "Panel transparency" thinned it with the guide's. */
    val infoBarTransparency: Int,
    val clockCorner: ClockCorner,
    val logoStyle: LogoStyle,
    val twoLineNames: Boolean,
    val twoLineTitles: Boolean,
    /** TV guide: a coloured edge on each show by genre (movies, sport, news…). */
    val genreColours: Boolean,
    val showPlaylistAndGroup: Boolean,
    // TV: the groups list starts without All/Favorites/Recent (owner 24 Dec); each is a
    // switch under Appearance -> Groups list. Phone keeps them shown by default.
    val showAllChannels: Boolean,
    val showFavoritesGroup: Boolean,
    /** GitHub #139: one group with every enabled playlist's channels; off by default, as big playlists make it very long. */
    val allPlaylistsChannels: Boolean,
    val showRecentGroup: Boolean,
    /** A Catch-up group with every channel that has an archive (an imd-tv idea). */
    val showCatchupGroup: Boolean,
    /** Tidier channel names (an imd-tv idea): plain letters for styled ones, separator rows hidden. */
    val plainChannelNames: Boolean,
    /** Guide matching that finds more (an imd-tv idea): "&" = "and", one letter apart, a copy's guide. */
    val looseGuideMatch: Boolean,
    /** Guides only by `tvg-id`, never by name (GitHub discussion #19). */
    val guideIdOnly: Boolean,
    /** Films and episodes not finished in the Android TV home screen's Watch Next row (an imd-tv idea). */
    val homeWatchNext: Boolean,
    /** Guide time per guide channel (an imd-tv idea): "sourceId:xmltvId␟minutes" (␟ = ). */
    val guideOffsets: Set<String>,
    val animations: Boolean,
    /** UI language tag, null = the TV's language. */
    val language: String?,
    val stereoUpmixMode: StereoUpmixMode,
    val rearSpeakerPercent: Int,
    /** Volume boost in dB (0 = off), for decoded sound (Reddit, iAm_Dhillon). */
    val volumeBoostDb: Int,
    /** Night mode: loud parts quieter, quiet speech louder (decoded sound). */
    val nightMode: Boolean,
) {
    // No default values on the primary constructor: with 250+ parameters the synthetic
    // defaults constructor overflows the dex invoke argument count (8-bit) and Android 17
    // rejects the class with VerifyError. Defaults live in this secondary constructor,
    // whose delegation call fits the primary constructor's slot count.
    constructor() : this(
        activePlaylistId = null,
        bufferPreset = BufferPreset.MEDIUM,
        preferSoftwareDecoder = false,
        decoderMode = if (BuildConfig.FORM_FACTOR == "tv") DecoderMode.HARDWARE else DecoderMode.DEFAULT,
        dolbyVisionPolicy = DolbyVisionPolicy.AUTO,
        preferredVideoDecoder = null,
        preferredAudioDecoder = null,
        secondPlayer = false,
        tunneling = false,
        avoidedDecoders = emptySet(),
        tunnelingChannels = emptySet(),
        highestQuality = true,
        matchRefreshRate = false,
        defaultUserAgent = null,
        showChannelNumbers = BuildConfig.FORM_FACTOR != "tv",
        showClock = true,
        bannerTimeoutMs = 4_000,
        lastChannelKey = null,
        lastChannelPlaylistId = null,
        lastGroup = null,
        startFullscreen = false,
        favoritesSort = ChannelSort.MANUAL,
        numberFavorites = false,
        numberEachGroup = false,
        resumeOnPhone = false,
        phoneFixedCode = null,
        confirmExit = true,
        guideBackToVideo = false,
        backThroughMenus = false,
        upDownMode = UpDownMode.UP_NEXT_DOWN_OPTIONS,
        leftRightZap = false,
        invertChannelKeys = false,
        okOpensChannelList = false,
        okShowsInfo = false,
        wrapLists = true,
        mediaButtons = false,
        statusBarUpright = true,
        skipHiddenGroups = false,
        oneNumberForRepeats = false,
        autoNextEpisode = true,
        introDb = false,
        tmdbKey = null,
        omdbKey = null,
        openSubtitlesKey = null,
        watchSync = WatchSync(),
        leftToArchive = false,
        guideScreen = true,
        preferredAudioLanguage = null,
        subtitlesForAll = false,
        preferredTextLanguage = null,
        ts = TsReading(),
        hlsAllAudio = false,
        displayMode = DisplayMode.FIT,
        zoomPercent = 100,
        autoStartOnBoot = false,
        epgPastDays = 1,
        updateOnStart = true,
        sourceUpdateOnStart = true,
        epgUpdateOnStart = true,
        updateIntervalHours = 12,
        recentCount = 50,
        recentDelaySec = 5,
        listShowProgramme = true,
        listShowDescription = true,
        programmesBesideList = true,
        detailsBesideList = true,
        catchupBadge = true,
        guideHighlight = GuideHighlight.ON_AIR,
        guideStyle = GuideStyle.TIVIATE,
        panelTimeoutSec = if (BuildConfig.FORM_FACTOR == "tv") 5 else 10,
        channelDisplayModes = emptyMap(),
        channelSubtitleOffsets = emptyMap(),
        channelSort = ChannelSort.PLAYLIST,
        playlistUpdate = PlaylistUpdate.DAILY,
        openPlaylistOn = OpenOn.ALL,
        guideOverlay = false,
        guideSmallPreview = false,
        guideThisChannel = false,
        listPreview = false,
        stayOnList = false,
        autoplayDelaySec = 0,
        optionCards = DEFAULT_OPTION_CARDS,
        hiddenOptionCards = DEFAULT_HIDDEN_OPTION_CARDS,
        menuEntries = DEFAULT_MENU_ENTRIES,
        hiddenMenuEntries = emptySet(),
        showBottomMenu = true,
        bottomMenuScalePercent = 100,
        englishSubtitles = true,
        checkUpdates = true,
        testBuilds = false,
        whatsNew = true,
        seenVersionCode = 0,
        pinHash = null,
        pinRecoveryHash = null,
        lockedChannels = emptySet(),
        lockedGroups = emptySet(),
        lockedPlaylists = emptySet(),
        lockedProfiles = emptySet(),
        seriesRecordings = emptySet(),
        catchupGuess = false,
        lockSettings = false,
        reminders = emptySet(),
        followedSeries = null,
        recordingFolder = null,
        nas = NasPrefs(),
        avs = AvsPrefs(),
        lastUpdateCheck = 0,
        sync = SyncPrefs(),
        skippedUpdate = null,
        preferSurround = false,
        preferAac = false,
        audioOffsetMs = 0,
        subtitleOffsetMs = 0,
        pipOnHome = false,
        backgroundPlayback = false,
        buttonActions = emptyMap(),
        buttonDoubleActions = emptyMap(),
        buttonLongActions = emptyMap(),
        remoteAdvanced = false,
        loadingSpinner = true,
        recordingAllowed = true,
        recordEarlyMin = 1,
        recordLateMin = 2,
        filmSpeed = true,
        multiViewBig = false,
        multiViewTwo = false,
        multiViewLayout = "",
        downloads = true,
        liveRewind = false,
        liveRewindMinutes = 30,
        archiveSkipSec = 10,
        autoCrashReports = false,
        profiles = false,
        activeProfileId = null,
        reminderLeadMinutes = 1,
        reminderAutoSwitch = false,
        guideFontSize = null,
        phoneGuideMinutes = 60,
        searchFavoritesFirst = true,
        searchHistoryOn = true,
        recentSearches = emptyList(),
        preferSoftwareAudio = false,
        guideDescriptions = true,
        updateOnSwitch = false,
        favoritesOnly = false,
        searchLibrary = true,
        searchDetails = false,
        hideAdult = false,
        pinAgeLimit = 0,
        unlockMinutes = 0,
        pinLockout = true,
        udpProxy = null,
        audioPassthrough = true,
        guideLogosFirst = false,
        logoFolder = null,
        programmeHistory = emptyList(),
        programmeHistoryOn = true,
        playInSettings = false,
        bigLogos = false,
        pinTimeoutSec = 0,
        alwaysExternalPlayer = false,
        blackOnSwitch = false,
        touchSideGestures = true,
        followTilt = false,
        fullscreenUpright = false,
        failoverToOtherPlaylists = true,
        videoTextureView = false,
        failoverWithinPlaylist = true,
        repeatsAsSources = false,
        groupQualityVariants = false,
        qualityCopiesAsOne = false,
        preferredQuality = PreferredQuality.BEST,
        sports = SportsPrefs(),
        showSports = true,
        showRadar = true,
        stuckRestartSec = 20,
        subtitleSize = SubtitleSize.TV,
        subtitlePosition = SubtitlePosition.BOTTOM,
        pictureSubtitleShift = 0,
        subtitleBackground = SubtitleBackground.TV,
        aiService = app.tiviate.data.ai.AiService.OFF,
        assistantShown = true,
        aiKey = null,
        aiModel = null,
        aiAddress = null,
        aiChangesSettings = true,
        aiSubtitles = false,
        aiSubtitleLanguage = null,
        aiTranslationBackend = app.tiviate.data.ai.TranslationBackend.LOCAL_OFFLINE,
        llmAddress = null,
        llmKey = null,
        llmModel = null,
        aiSubtitlesBilingual = true,
        aiSubtitleDisplayMode = SubtitleDisplayMode.BILINGUAL,
        aiTranslationColor = SubtitleColor.TV,
        aiLiveSubtitles = false,
        aiSpeechModel = null,
        aiLiveSubtitleSource = app.tiviate.data.ai.LiveSubtitleSource.LOCAL,
        aiLiveSubtitlePack = app.tiviate.data.ai.SherpaLanguagePack.DEFAULT.code,
        mcpEnabled = false,
        skillServerEnabled = false,
        mcpPort = McpServer.DEFAULT_PORT,
        groupCounts = BuildConfig.FORM_FACTOR != "tv",
        playlistSections = true,
        goalAlerts = true,
        accent = if (BuildConfig.FORM_FACTOR == "tv") AccentColor.AMBER else AccentColor.CYAN,
        backgroundTheme = if (BuildConfig.FORM_FACTOR == "tv") BackgroundTheme.BLUE_GREY else BackgroundTheme.DARK,
        fontSize = FontSize.MEDIUM,
        panelTransparency = 0,
        clockSize = ClockSize.MEDIUM,
        clockShowDate = false,
        clockFormat = ClockFormat.H24,
        clockBackground = ClockBackground.OPAQUE,
        showStreamBadges = true,
        solidInfoBar = false,
        infoBarTransparency = 0,
        clockCorner = ClockCorner.OFF,
        logoStyle = LogoStyle.ROUNDED,
        twoLineNames = false,
        twoLineTitles = false,
        genreColours = false,
        showPlaylistAndGroup = false,
        showAllChannels = BuildConfig.FORM_FACTOR != "tv",
        showFavoritesGroup = BuildConfig.FORM_FACTOR != "tv",
        allPlaylistsChannels = false,
        showRecentGroup = BuildConfig.FORM_FACTOR != "tv",
        showCatchupGroup = true,
        plainChannelNames = true,
        looseGuideMatch = true,
        guideIdOnly = false,
        homeWatchNext = true,
        guideOffsets = emptySet(),
        animations = true,
        language = null,
        stereoUpmixMode = StereoUpmixMode.OFF,
        rearSpeakerPercent = DEFAULT_REAR_PERCENT,
        volumeBoostDb = 0,
        nightMode = false,
    )

    val stereoUpmix: Boolean get() = stereoUpmixMode != StereoUpmixMode.OFF

    // SyncPrefs shortcuts, so existing settings.syncMode-style reads keep working.
    val syncMode: String get() = sync.syncMode
    val syncAuto: Boolean get() = sync.syncAuto
    val syncWebdavUrl: String? get() = sync.syncWebdavUrl
    val syncWebdavUser: String? get() = sync.syncWebdavUser
    val syncWebdavPass: String? get() = sync.syncWebdavPass
    val syncDriveClientId: String? get() = sync.syncDriveClientId
    val syncDriveClientSecret: String? get() = sync.syncDriveClientSecret
    val syncDriveRefresh: String? get() = sync.syncDriveRefresh
    val syncFolder: String? get() = sync.syncFolder
    val syncCloudCode: String? get() = sync.syncCloudCode
    val syncCloudDevice: String? get() = sync.syncCloudDevice
    val cloudSyncLogins: Boolean get() = sync.cloudSyncLogins
    val syncBases: String? get() = sync.syncBases
    val syncLastAt: Long get() = sync.syncLastAt
    val syncLastResult: String? get() = sync.syncLastResult

    fun displayModeFor(channelKey: String?): DisplayMode = channelKey?.let { channelDisplayModes[it] } ?: displayMode

    fun subtitleOffsetFor(channelKey: String?): Int = channelKey?.let { channelSubtitleOffsets[it] } ?: subtitleOffsetMs
}

class SettingsStore private constructor(private val store: DataStore<Preferences>) {

    val settings: Flow<AppSettings> = store.data
        .catch { e ->
            // A damaged settings file must not close the app at start (owner, 30 Dec):
            // fall back to defaults for this run; the corruption handler below
            // replaces the file itself so the next start is clean.
            EventLog.note("Settings", "settings unreadable, using defaults: ${e.javaClass.simpleName}: ${e.message}")
            emit(emptyPreferences())
        }
        .map { p -> runCatching { read(p) }.getOrElse { e ->
            EventLog.note("Settings", "settings parse failed, using defaults: ${e.javaClass.simpleName}: ${e.message}")
            AppSettings()
        } }
        .onEach { latest = it }

    /**
     * The settings as last read (AppRoot reads them all the time): a screen's first frame starts from these, not from
     * the defaults, so switches don't flip as it opens (Reddit, Cool_Preference4053, 7 Dec 2026).
     */
    @Volatile var latest: AppSettings = AppSettings()
        private set

    /**
     * What screens draw from. The "where the viewer was" fields (saved on every tune and group change)
     * are left out, so saving them doesn't redraw every screen.
     */
    val screenSettings: Flow<AppSettings> = settings
        // The learned decoder/tunneling sets are left out too: saving them must not redraw every screen.
        .map { it.copy(lastChannelKey = null, lastChannelPlaylistId = null, lastGroup = null, lastUpdateCheck = 0L, avoidedDecoders = emptySet(), tunnelingChannels = emptySet(), avs = it.avs.copy(nativeAvs2Channels = emptySet())) }
        .distinctUntilChanged()

    /** Every stored setting, by key name (for backups). */
    suspend fun exportRaw(): Map<String, Any> = store.data.first().asMap().mapKeys { it.key.name }

    /** Replaces all settings with [values] (a restored backup). */
    @Suppress("UNCHECKED_CAST")
    suspend fun importRaw(values: Map<String, Any>) {
        store.edit { p ->
            p.clear()
            for ((k, v) in values) {
                when (v) {
                    is Boolean -> p[androidx.datastore.preferences.core.booleanPreferencesKey(k)] = v
                    is Int -> p[androidx.datastore.preferences.core.intPreferencesKey(k)] = v
                    is Long -> p[androidx.datastore.preferences.core.longPreferencesKey(k)] = v
                    is Float -> p[androidx.datastore.preferences.core.floatPreferencesKey(k)] = v
                    is Double -> p[androidx.datastore.preferences.core.doublePreferencesKey(k)] = v
                    is String -> p[androidx.datastore.preferences.core.stringPreferencesKey(k)] = v
                    is Set<*> -> p[androidx.datastore.preferences.core.stringSetPreferencesKey(k)] = v as Set<String>
                }
            }
        }
    }

    /**
     * Owner (0.7.7): useful features most viewers never find in Settings are on by default. An earlier install saved them
     * as off with every other setting, so they are turned on there once; one the viewer turns off again stays off.
     */
    suspend fun turnOnNewDefaults() {
        store.edit { p ->
            val version = p[DEFAULTS_VERSION] ?: 0
            if (version >= 12) return@edit
            if (version < 1) {
                for (key in listOf(SEARCH_FAVORITES_FIRST, SHOW_CATCHUP, PLAIN_NAMES, LOOSE_GUIDE, SPORTS_BEST_QUALITY, HOME_WATCH_NEXT, FILM_SPEED, DOWNLOADS)) p[key] = true
            }
            // Owner (25 Dec): TV font size defaults to Medium and the channel counts beside the groups are off.
            // An earlier install saved Large/on with every other setting, so both are set once here; a size or
            // switch the viewer picks afterwards stays. The phone keeps its own defaults untouched.
            if (version < 2 && BuildConfig.FORM_FACTOR == "tv") {
                p[FONT_SIZE] = FontSize.MEDIUM.name
                p[GROUP_COUNTS] = false
            }
            // Owner (26 Dec): on TV the M3U programme sources and the EPG load
            // automatically at every start. An earlier install may have saved either
            // switch off (or inherited the old single switch's off), so both are set
            // on once here; turning one off afterwards stays off. Phone untouched.
            if (version < 3 && BuildConfig.FORM_FACTOR == "tv") {
                p[SOURCE_UPDATE_ON_START] = true
                p[EPG_UPDATE_ON_START] = true
            }
            // Owner (27 Dec): decoding defaults to the native hardware decoder
            // first, with Media3 (the public library) as the fallback when the
            // chip decoder is absent or fails. A TV install that saved the old
            // platform-order default is moved to that choice once; an explicit
            // software / ExoPlayer / external / system-view choice is kept, and
            // picking the platform order again afterwards stays. Phone untouched
            // (its selector already puts hardware first unless software is preferred).
            if (version < 4 && BuildConfig.FORM_FACTOR == "tv" &&
                (p[DECODER_MODE] == null || p[DECODER_MODE] == DecoderMode.DEFAULT.name) &&
                p[ALWAYS_EXTERNAL] != true
            ) {
                p[DECODER_MODE] = DecoderMode.HARDWARE.name
            }
            // Owner (27 Dec): on TV global native decoding (DIYP mode) is on
            // by default: every live zap goes to the system player (the
            // firmware's own decoder chain, e.g. TCL's) first, whatever the
            // codec, and only falls back to Media3 (the public library) when
            // that cannot show it. An earlier install saved the switch off
            // with every other setting, so it is turned on once here; turning
            // it off afterwards stays off. Phone untouched, and so is the
            // box build: its interface is the TV one (FORM_FACTOR "tv") but
            // its AVS2 route is the public library first, so global native
            // stays off there by default (AVS2_ROUTE "public"; only the TV
            // build's "private" route turns it on). (The switch was renamed
            // from force_native_avs2; a value stored under the old key is
            // read as this switch, see read().)
            if (version < 5 && BuildConfig.AVS2_ROUTE == "private") {
                p[GLOBAL_NATIVE_DECODING] = true
                p.remove(FORCE_NATIVE_AVS2_LEGACY)
            }
            // Owner (27 Dec): channel numbers are not shown by default on TV.
            // An earlier install saved the switch on with every other setting,
            // so it is turned off once here; turning it on afterwards stays
            // on. Phone untouched.
            if (version < 6 && BuildConfig.FORM_FACTOR == "tv") {
                p[SHOW_NUMBERS] = false
            }
            // Owner (27 Dec): TV font size defaults to Medium. The version 2
            // step above already set it once, but installs that ran it and
            // later saved another size (or never saw it take) are set to
            // Medium once more here; a size the viewer picks afterwards
            // stays. Phone untouched (its default is Medium already).
            if (version < 7 && BuildConfig.FORM_FACTOR == "tv") {
                p[FONT_SIZE] = FontSize.MEDIUM.name
            }
            // Owner (27 Dec): live voice translation is off by default
            // (phone and TV). A new install already defaults off; an
            // earlier install that saved recognition on is turned off
            // once here, and turning it on afterwards stays on.
            if (version < 8) {
                p[AI_LIVE_SUBTITLES] = false
            }
            // Owner (28 Dec): local offline is the default backend (phone and
            // TV), with the custom AI model taking over when local fails.
            // An earlier install saved another backend with every other
            // setting, so it is moved to
            // local once here; picking another backend afterwards stays. The
            // local model still downloads once by hand in Settings; until
            // then playback simply runs on the fallback chain.
            if (version < 9) {
                p[AI_TRANSLATION_BACKEND] = app.tiviate.data.ai.TranslationBackend.LOCAL_OFFLINE.name
            }
            // Owner (30 Dec): live translation defaults to on-device
            // recognition (sherpa) plus local offline translation. The
            // source was never migrated, so an old install kept the cloud
            // source (and its "choose an AI service" warning) forever, and
            // a backend saved as the AI service stayed there. Both move to
            // local once here. (Cloud / the AI service were still pickable then; v11 below
            // removes both for good.)
            if (version < 10) {
                p[AI_LIVE_SUBTITLE_SOURCE] = app.tiviate.data.ai.LiveSubtitleSource.LOCAL.name
                p[AI_TRANSLATION_BACKEND] = app.tiviate.data.ai.TranslationBackend.LOCAL_OFFLINE.name
            }
            // Owner (30 Dec): translation backends are local offline / Google free / custom
            // large model, and live recognition is on-device only — neither depends on the
            // AI assistant any more. A backend saved as the old AI service lands on local
            // (enumOr in read() would do it too; written here so the stored value is clean),
            // a cloud source lands on local, and the custom large model's address/key/model
            // are seeded once from the AI assistant's fields when the viewer had filled
            // those in — never over a value already in the new fields.
            if (version < 11) {
                if (p[AI_TRANSLATION_BACKEND] == "AI") {
                    p[AI_TRANSLATION_BACKEND] = app.tiviate.data.ai.TranslationBackend.LOCAL_OFFLINE.name
                }
                if (p[AI_LIVE_SUBTITLE_SOURCE] == "CLOUD") {
                    p[AI_LIVE_SUBTITLE_SOURCE] = app.tiviate.data.ai.LiveSubtitleSource.LOCAL.name
                }
                if (p[LLM_ADDRESS].isNullOrBlank()) p[AI_ADDRESS]?.takeIf { it.isNotBlank() }?.let { p[LLM_ADDRESS] = it }
                if (p[LLM_KEY].isNullOrBlank()) p[AI_KEY]?.takeIf { it.isNotBlank() }?.let { p[LLM_KEY] = it }
                if (p[LLM_MODEL].isNullOrBlank()) p[AI_MODEL]?.takeIf { it.isNotBlank() }?.let { p[LLM_MODEL] = it }
            }
            // Box correction (30 Dec, export-box merged into main): the
            // version 5 step above used to key on FORM_FACTOR, which is
            // "tv" for the box build too, so an earlier box install had
            // global native decoding written on even though the box route
            // is the public library first (global native off by default).
            // Turn it off once here; turning it on afterwards stays on.
            // TV (private) and phone (none) are untouched.
            if (version < 12 && BuildConfig.AVS2_ROUTE == "public") {
                p[GLOBAL_NATIVE_DECODING] = false
                p.remove(FORCE_NATIVE_AVS2_LEGACY)
            }
            p[DEFAULTS_VERSION] = 12
        }
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        // A full device can't save (ENOSPC, crash report on an H96 box): the change is lost, not the app.
        try { edit(transform) } catch (e: java.io.IOException) { EventLog.note("Settings", "couldn't save: ${e.message}") }
    }

    private suspend fun edit(transform: (AppSettings) -> AppSettings) {
        store.edit { p ->
            val current = read(p)
            val next = transform(current)
            p.setOrRemove(ACTIVE_PLAYLIST, next.activePlaylistId)
            p[BUFFER] = next.bufferPreset.name
            p[SOFTWARE_DECODER] = next.preferSoftwareDecoder
            p[DECODER_MODE] = next.decoderMode.name
            p[DOLBY_VISION_POLICY] = next.dolbyVisionPolicy.name
            p.setOrRemove(PREFERRED_VIDEO_DECODER, next.preferredVideoDecoder)
            p.setOrRemove(PREFERRED_AUDIO_DECODER, next.preferredAudioDecoder)
            p[SECOND_PLAYER] = next.secondPlayer
            p[TUNNELING] = next.tunneling
            p[AVOIDED_DECODERS] = next.avoidedDecoders
            p[TUNNELING_CHANNELS] = next.tunnelingChannels
            p[GLOBAL_NATIVE_DECODING] = next.avs.globalNativeDecoding
            p.remove(FORCE_NATIVE_AVS2_LEGACY) // renamed switch: the old key's value now lives above
            p[TRY_NAMED_AVS2_DECODER] = next.avs.tryNamedAvs2Decoder
            p[NEIGHBOR_RESOLVE_PREWARM] = next.avs.neighborResolvePrewarm
            p[NATIVE_AVS2_CHANNELS] = next.avs.nativeAvs2Channels
            p[HIGHEST_QUALITY] = next.highestQuality
            p[MATCH_REFRESH] = next.matchRefreshRate
            p.setOrRemove(USER_AGENT, next.defaultUserAgent)
            p[SHOW_NUMBERS] = next.showChannelNumbers
            p[SHOW_CLOCK] = next.showClock
            p[BANNER_TIMEOUT] = next.bannerTimeoutMs
            p.setOrRemove(LAST_CHANNEL, next.lastChannelKey)
            p.setOrRemove(LAST_CHANNEL_PLAYLIST, next.lastChannelPlaylistId)
            p.setOrRemove(LAST_GROUP, next.lastGroup)
            p[START_FULLSCREEN] = next.startFullscreen
            p[FAVORITES_SORT] = next.favoritesSort.name
            p[NUMBER_FAVORITES] = next.numberFavorites
            p[NUMBER_EACH_GROUP] = next.numberEachGroup
            p[RESUME_ON_PHONE] = next.resumeOnPhone
            p.setOrRemove(PHONE_FIXED_CODE, next.phoneFixedCode)
            p[CONFIRM_EXIT] = next.confirmExit
            p[GUIDE_BACK_TO_VIDEO] = next.guideBackToVideo
            p[BACK_THROUGH_MENUS] = next.backThroughMenus
            p[UP_DOWN] = next.upDownMode.name
            p[LEFT_RIGHT_ZAP] = next.leftRightZap
            p[INVERT_CHANNEL_KEYS] = next.invertChannelKeys
            p[OK_OPENS_LIST] = next.okOpensChannelList
            p[OK_SHOWS_INFO] = next.okShowsInfo
            p[WRAP_LISTS] = next.wrapLists
            p[MEDIA_BUTTONS] = next.mediaButtons
            p[STATUS_BAR_UPRIGHT] = next.statusBarUpright
            p[SKIP_HIDDEN_GROUPS] = next.skipHiddenGroups
            p[ONE_NUMBER_REPEATS] = next.oneNumberForRepeats
            p[AUTO_NEXT_EPISODE] = next.autoNextEpisode
            p[INTRO_DB] = next.introDb
            p.setOrRemove(TMDB_KEY, next.tmdbKey)
            p.setOrRemove(OMDB_KEY, next.omdbKey)
            p.setOrRemove(OPENSUBTITLES_KEY, next.openSubtitlesKey)
            p.setOrRemove(TRAKT_CLIENT_ID, next.watchSync.traktClientId)
            p.setOrRemove(TRAKT_ACCOUNT, next.watchSync.traktAccount)
            p.setOrRemove(SIMKL_CLIENT_ID, next.watchSync.simklClientId)
            p.setOrRemove(SIMKL_ACCOUNT, next.watchSync.simklAccount)
            p[LEFT_TO_ARCHIVE] = next.leftToArchive
            p[GUIDE_SCREEN] = next.guideScreen
            p.setOrRemove(AUDIO_LANG, next.preferredAudioLanguage)
            p[SUBS_FOR_ALL] = next.subtitlesForAll
            p.setOrRemove(TEXT_LANG, next.preferredTextLanguage)
            p[SYNC_DVB_SUBS] = next.ts.syncDvbSubtitles
            p[WHOLE_PICTURES] = next.ts.wholePictures
            p[HLS_ALL_AUDIO] = next.hlsAllAudio
            p[DISPLAY_MODE] = next.displayMode.name
            p[ZOOM] = next.zoomPercent
            p[AUTO_START] = next.autoStartOnBoot
            p[EPG_PAST_DAYS] = next.epgPastDays
            p[UPDATE_ON_START] = next.updateOnStart
            p[SOURCE_UPDATE_ON_START] = next.sourceUpdateOnStart
            p[EPG_UPDATE_ON_START] = next.epgUpdateOnStart
            p[UPDATE_INTERVAL] = next.updateIntervalHours
            p[RECENT_COUNT] = next.recentCount
            p[RECENT_DELAY] = next.recentDelaySec
            p[LIST_SHOW_PROGRAMME] = next.listShowProgramme
            p[LIST_SHOW_DESCRIPTION] = next.listShowDescription
            p[PROGRAMMES_BESIDE_LIST] = next.programmesBesideList
            p[DETAILS_BESIDE_LIST] = next.detailsBesideList
            p[CATCHUP_BADGE] = next.catchupBadge
            p[GUIDE_HIGHLIGHT] = next.guideHighlight.name
            p[GUIDE_STYLE] = next.guideStyle.name
            p[PANEL_TIMEOUT] = next.panelTimeoutSec
            p[CHANNEL_DISPLAY] = next.channelDisplayModes.map { (k, v) -> "${v.name}=$k" }.toSet()
            p[CHANNEL_SUBTITLE_OFFSETS] = next.channelSubtitleOffsets.map { (k, v) -> "$v=$k" }.toSet()
            p[CHANNEL_SORT] = next.channelSort.name
            p[PLAYLIST_UPDATE] = next.playlistUpdate.name
            p[OPEN_ON] = next.openPlaylistOn.name
            p[GUIDE_OVERLAY] = next.guideOverlay
            p[GUIDE_SMALL_PREVIEW] = next.guideSmallPreview
            p[GUIDE_THIS_CHANNEL] = next.guideThisChannel
            p[LIST_PREVIEW] = next.listPreview
            p[STAY_ON_LIST] = next.stayOnList
            p[AUTOPLAY] = next.autoplayDelaySec
            p[OPTION_CARDS] = next.optionCards.joinToString(",")
            p[HIDDEN_CARDS] = next.hiddenOptionCards
            p[MENU_ENTRIES] = next.menuEntries.joinToString(",")
            p[HIDDEN_MENU] = next.hiddenMenuEntries
            p[PREFER_SURROUND] = next.preferSurround
            p[PREFER_AAC] = next.preferAac
            p[ENGLISH_SUBTITLES] = next.englishSubtitles
            p[CHECK_UPDATES] = next.checkUpdates
            p[TEST_BUILDS] = next.testBuilds
            p[WHATS_NEW] = next.whatsNew
            p[SEEN_VERSION] = next.seenVersionCode
            p.setOrRemove(PIN_HASH, next.pinHash)
            p.setOrRemove(PIN_RECOVERY, next.pinRecoveryHash)
            p[LOCKED_CHANNELS] = next.lockedChannels
            p[LOCKED_GROUPS] = next.lockedGroups
            p[LOCKED_PLAYLISTS] = next.lockedPlaylists
            p[LOCKED_PROFILES] = next.lockedProfiles
            p[SERIES_RECORDINGS] = next.seriesRecordings
            p[CATCHUP_GUESS] = next.catchupGuess
            p[LOCK_SETTINGS] = next.lockSettings
            p[REMINDERS] = next.reminders
            p.setOrRemove(FOLLOWED_SERIES, next.followedSeries)
            p.setOrRemove(RECORDING_FOLDER, next.recordingFolder)
            p[NAS_ENABLED] = next.nas.nasEnabled
            p.setOrRemove(NAS_HOST, next.nas.nasHost)
            p.setOrRemove(NAS_SHARE, next.nas.nasShare)
            p.setOrRemove(NAS_FOLDER, next.nas.nasFolder)
            p.setOrRemove(NAS_USER, next.nas.nasUser)
            p.setOrRemove(NAS_PASS, next.nas.nasPass)
            p[LAST_UPDATE_CHECK] = next.lastUpdateCheck
            p[SYNC_MODE] = next.syncMode
            p[SYNC_AUTO] = next.syncAuto
            p.setOrRemove(SYNC_WEBDAV_URL, next.syncWebdavUrl)
            p.setOrRemove(SYNC_WEBDAV_USER, next.syncWebdavUser)
            p.setOrRemove(SYNC_WEBDAV_PASS, next.syncWebdavPass)
            p.setOrRemove(SYNC_DRIVE_CLIENT_ID, next.syncDriveClientId)
            p.setOrRemove(SYNC_DRIVE_CLIENT_SECRET, next.syncDriveClientSecret)
            p.setOrRemove(SYNC_DRIVE_REFRESH, next.syncDriveRefresh)
            p.setOrRemove(SYNC_FOLDER, next.syncFolder)
            p.setOrRemove(SYNC_CLOUD_CODE, next.syncCloudCode)
            p.setOrRemove(SYNC_CLOUD_DEVICE, next.syncCloudDevice)
            p[CLOUD_SYNC_LOGINS] = next.cloudSyncLogins
            p.setOrRemove(SYNC_BASES, next.syncBases)
            p[SYNC_LAST_AT] = next.syncLastAt
            p.setOrRemove(SYNC_LAST_RESULT, next.syncLastResult)
            p.setOrRemove(SKIPPED_UPDATE, next.skippedUpdate)
            p[AUDIO_OFFSET] = next.audioOffsetMs
            p[SUBTITLE_OFFSET] = next.subtitleOffsetMs
            p[PIP_ON_HOME] = next.pipOnHome
            p[BACKGROUND_PLAYBACK] = next.backgroundPlayback
            p[BUTTON_ACTIONS] = app.tiviate.ui.player.RemoteButtons.encode(next.buttonActions)
            p[BUTTON_DOUBLE_ACTIONS] = app.tiviate.ui.player.RemoteButtons.encode(next.buttonDoubleActions)
            p[BUTTON_LONG_ACTIONS] = app.tiviate.ui.player.RemoteButtons.encode(next.buttonLongActions)
            p[REMOTE_ADVANCED] = next.remoteAdvanced
            p[LOADING_SPINNER] = next.loadingSpinner
            p[RECORDING_ALLOWED] = next.recordingAllowed
            p[RECORD_EARLY] = next.recordEarlyMin
            p[RECORD_LATE] = next.recordLateMin
            p[FILM_SPEED] = next.filmSpeed
            p[MULTIVIEW_BIG] = next.multiViewBig
            p[MULTIVIEW_TWO] = next.multiViewTwo
            p[MULTIVIEW_LAYOUT] = next.multiViewLayout
            p[DOWNLOADS] = next.downloads
            p[LIVE_REWIND] = next.liveRewind
            p[LIVE_REWIND_MIN] = next.liveRewindMinutes
            p[ARCHIVE_SKIP] = next.archiveSkipSec
            p[AUTO_CRASH_REPORTS] = next.autoCrashReports
            p[PROFILES] = next.profiles
            p.setOrRemove(ACTIVE_PROFILE, next.activeProfileId)
            p[REMINDER_LEAD] = next.reminderLeadMinutes
            p[REMINDER_AUTO_SWITCH] = next.reminderAutoSwitch
            p.setOrRemove(GUIDE_FONT_SIZE, next.guideFontSize?.name)
            p[PHONE_GUIDE_MINUTES] = next.phoneGuideMinutes
            p[SEARCH_FAVORITES_FIRST] = next.searchFavoritesFirst
            p[SEARCH_HISTORY_ON] = next.searchHistoryOn
            p[RECENT_SEARCHES] = next.recentSearches.joinToString("")
            p[PREFER_SOFTWARE_AUDIO] = next.preferSoftwareAudio
            p[GUIDE_DESCRIPTIONS] = next.guideDescriptions
            p[UPDATE_ON_SWITCH] = next.updateOnSwitch
            p[FAVORITES_ONLY] = next.favoritesOnly
            p[SEARCH_LIBRARY] = next.searchLibrary
            p[SEARCH_DETAILS] = next.searchDetails
            p[HIDE_ADULT] = next.hideAdult
            p[PIN_AGE_LIMIT] = next.pinAgeLimit
            p[UNLOCK_MINUTES] = next.unlockMinutes
            p[PIN_LOCKOUT] = next.pinLockout
            p.setOrRemove(UDP_PROXY, next.udpProxy)
            p[AUDIO_PASSTHROUGH] = next.audioPassthrough
            p[STEREO_UPMIX_MODE] = next.stereoUpmixMode.name
            p[VOLUME_BOOST] = next.volumeBoostDb
            p[NIGHT_MODE] = next.nightMode
            p.remove(STEREO_UPMIX)
            p[REAR_SPEAKER_PERCENT] = next.rearSpeakerPercent.coerceIn(REAR_PERCENT_RANGE)
            p[GUIDE_LOGOS_FIRST] = next.guideLogosFirst
            p.setOrRemove(LOGO_FOLDER, next.logoFolder)
            p[PROGRAMME_HISTORY] = next.programmeHistory.joinToString("")
            p[PROGRAMME_HISTORY_ON] = next.programmeHistoryOn
            p[PLAY_IN_SETTINGS] = next.playInSettings
            p[BIG_LOGOS] = next.bigLogos
            p[PIN_TIMEOUT] = next.pinTimeoutSec
            p[ALWAYS_EXTERNAL] = next.alwaysExternalPlayer
            p[BLACK_ON_SWITCH] = next.blackOnSwitch
            p[TOUCH_SIDE_GESTURES] = next.touchSideGestures
            p[FOLLOW_TILT] = next.followTilt
            p[FULLSCREEN_UPRIGHT] = next.fullscreenUpright
            p[VIDEO_TEXTURE] = next.videoTextureView
            p[REPEATS_AS_SOURCES] = next.repeatsAsSources
            p[GROUP_QUALITY_VARIANTS] = next.groupQualityVariants
            p[QUALITY_COPIES_AS_ONE] = next.qualityCopiesAsOne
            p[PREFERRED_QUALITY] = next.preferredQuality.name
            p[FAILOVER] = next.failoverToOtherPlaylists
            p[FAILOVER_SIBLINGS] = next.failoverWithinPlaylist
            p[SPORTS_SCORES] = next.sports.sportsScores
            p[SHOW_SPORTS] = next.showSports
            p[SHOW_BOTTOM_MENU] = next.showBottomMenu
            p[BOTTOM_MENU_SCALE] = next.bottomMenuScalePercent
            p[SHOW_RADAR] = next.showRadar
            p[STUCK_RESTART] = next.stuckRestartSec
            p[SUBTITLE_SIZE] = next.subtitleSize.name
            p[SUBTITLE_POSITION] = next.subtitlePosition.name
            p[PICTURE_SUBTITLE_SHIFT] = next.pictureSubtitleShift
            p[SUBTITLE_BACKGROUND] = next.subtitleBackground.name
            p[AI_SERVICE] = next.aiService.name
            p[ASSISTANT_SHOWN] = next.assistantShown
            p.setOrRemove(AI_KEY, next.aiKey)
            p.setOrRemove(AI_MODEL, next.aiModel)
            p.setOrRemove(AI_ADDRESS, next.aiAddress)
            p[AI_CHANGES] = next.aiChangesSettings
            p[AI_SUBTITLES] = next.aiSubtitles
            p.setOrRemove(AI_SUBTITLE_LANGUAGE, next.aiSubtitleLanguage)
            p[AI_TRANSLATION_BACKEND] = next.aiTranslationBackend.name
            p.setOrRemove(LLM_ADDRESS, next.llmAddress)
            p.setOrRemove(LLM_KEY, next.llmKey)
            p.setOrRemove(LLM_MODEL, next.llmModel)
            p[AI_SUBTITLES_BILINGUAL] = next.aiSubtitleDisplayMode == SubtitleDisplayMode.BILINGUAL
            p[AI_SUBTITLE_DISPLAY_MODE] = next.aiSubtitleDisplayMode.name
            p[AI_TRANSLATION_COLOR] = next.aiTranslationColor.name
            p[AI_LIVE_SUBTITLES] = next.aiLiveSubtitles
            p.setOrRemove(AI_SPEECH_MODEL, next.aiSpeechModel)
            p[AI_LIVE_SUBTITLE_SOURCE] = next.aiLiveSubtitleSource.name
            p[AI_LIVE_SUBTITLE_PACK] = next.aiLiveSubtitlePack
            p[MCP_ENABLED] = next.mcpEnabled
            p[SKILL_SERVER_ENABLED] = next.skillServerEnabled
            p[MCP_PORT] = next.mcpPort.coerceIn(McpServer.MIN_PORT, McpServer.MAX_PORT)
            p[GROUP_COUNTS] = next.groupCounts
            p[PLAYLIST_SECTIONS] = next.playlistSections
            p.setOrRemove(SPORTS_LEAGUES, next.sports.sportsLeagues)
            p[SPORTS_LEAGUE_ORDER] = next.sports.sportsLeagueOrder.joinToString(",")
            p[SPORTS_TEAMS] = next.sports.sportsTeams
            p[SPORTS_BEST_QUALITY] = next.sports.sportsBestQuality
            p[SPORTS_HIDE_SCORES] = next.sports.sportsHideScores.name
            p[SPORTS_PREVIEW] = next.sports.sportsPreview
            p[SPORTS_LIVE_ONLY] = next.sports.sportsLiveOnly
            p[SPORTS_WITH_CHANNEL_ONLY] = next.sports.sportsWithChannelOnly
            p[GOAL_ALERTS] = next.goalAlerts
            p[SPORTS_PICKS] = next.sports.sportsPicks
            p[SPORTS_COUNTRIES] = next.sports.sportsCountries
            p.setOrRemove(SPORTS_PLAYLIST, next.sports.sportsPlaylistId)
            p[SPORTS_RECORD_TEAMS] = next.sports.sportsRecordTeams
            p[SPORTS_MODE] = next.sports.sportsMode
            p[SPORTS_ALERTS_CLOSED] = next.sports.sportsAlertsClosed
            p[SPORTS_ALERT_STATE] = next.sports.sportsAlertState
            p[ACCENT] = next.accent.name
            p[BACKGROUND] = next.backgroundTheme.name
            p[FONT_SIZE] = next.fontSize.name
            p[TRANSPARENCY] = next.panelTransparency
            p[CLOCK_SIZE] = next.clockSize.name
            p[CLOCK_DATE] = next.clockShowDate
            p[CLOCK_FORMAT] = next.clockFormat.name
            p[CLOCK_BACKGROUND] = next.clockBackground.name
            p[STREAM_BADGES] = next.showStreamBadges
            p[SOLID_INFO_BAR] = next.solidInfoBar
            p[INFO_BAR_TRANSPARENCY] = next.infoBarTransparency
            p[CLOCK_CORNER] = next.clockCorner.name
            p[LOGO_STYLE] = next.logoStyle.name
            p[TWO_LINE_NAMES] = next.twoLineNames
            p[TWO_LINE_TITLES] = next.twoLineTitles
            p[GENRE_COLOURS] = next.genreColours
            p[SHOW_PLAYLIST_GROUP] = next.showPlaylistAndGroup
            p[SHOW_ALL] = next.showAllChannels
            p[SHOW_FAVORITES] = next.showFavoritesGroup
            p[ALL_PLAYLISTS_CHANNELS] = next.allPlaylistsChannels
            p[SHOW_RECENT] = next.showRecentGroup
            // TV reads its own keys (below), so an older install's stored "shown" does not
            // override the new TV default of hidden; the plain keys above stay for backups.
            if (BuildConfig.FORM_FACTOR == "tv") {
                p[SHOW_ALL_TV] = next.showAllChannels
                p[SHOW_FAVORITES_TV] = next.showFavoritesGroup
                p[SHOW_RECENT_TV] = next.showRecentGroup
            }
            p[SHOW_CATCHUP] = next.showCatchupGroup
            p[PLAIN_NAMES] = next.plainChannelNames
            p[LOOSE_GUIDE] = next.looseGuideMatch
            p[GUIDE_ID_ONLY] = next.guideIdOnly
            p[HOME_WATCH_NEXT] = next.homeWatchNext
            p[GUIDE_OFFSETS] = next.guideOffsets
            p[ANIMATIONS] = next.animations
            p.setOrRemove(LANGUAGE, next.language)
        }
    }

    private fun read(p: Preferences) = AppSettings().copy(
        activePlaylistId = p[ACTIVE_PLAYLIST],
        bufferPreset = BufferPreset.fromStored(p[BUFFER]),
        preferSoftwareDecoder = p[SOFTWARE_DECODER] ?: false,
        // No stored choice yet: an older install that always opened another player keeps doing so;
        // every other TV install starts on the native hardware decoder.
        decoderMode = enumOr(p[DECODER_MODE], when {
            p[ALWAYS_EXTERNAL] == true -> DecoderMode.EXTERNAL
            BuildConfig.FORM_FACTOR == "tv" -> DecoderMode.HARDWARE
            else -> DecoderMode.DEFAULT
        }),
        dolbyVisionPolicy = enumOr(p[DOLBY_VISION_POLICY], DolbyVisionPolicy.AUTO),
        preferredVideoDecoder = p[PREFERRED_VIDEO_DECODER],
        preferredAudioDecoder = p[PREFERRED_AUDIO_DECODER],
        secondPlayer = p[SECOND_PLAYER] ?: false,
        tunneling = p[TUNNELING] ?: false,
        avoidedDecoders = p[AVOIDED_DECODERS] ?: emptySet(),
        tunnelingChannels = p[TUNNELING_CHANNELS] ?: emptySet(),
        avs = AvsPrefs(
            // Renamed switch: a value stored under the old force_native_avs2 key (an earlier
            // install, or a backup from one) is this switch's value, so the viewer's choice
            // survives the rename. No stored choice at all: TV (private route) defaults on, phone/box stay off.
            globalNativeDecoding = p[GLOBAL_NATIVE_DECODING] ?: p[FORCE_NATIVE_AVS2_LEGACY]
                ?: (BuildConfig.AVS2_ROUTE == "private"),
            tryNamedAvs2Decoder = p[TRY_NAMED_AVS2_DECODER] ?: false,
            neighborResolvePrewarm = p[NEIGHBOR_RESOLVE_PREWARM] ?: true,
            nativeAvs2Channels = p[NATIVE_AVS2_CHANNELS] ?: emptySet(),
        ),
        highestQuality = p[HIGHEST_QUALITY] ?: true,
        matchRefreshRate = p[MATCH_REFRESH] ?: false,
        defaultUserAgent = p[USER_AGENT],
        // No stored choice yet: TV defaults to no channel numbers, phone shows them.
        showChannelNumbers = p[SHOW_NUMBERS] ?: (BuildConfig.FORM_FACTOR != "tv"),
        showClock = p[SHOW_CLOCK] ?: true,
        bannerTimeoutMs = p[BANNER_TIMEOUT] ?: 4_000,
        lastChannelKey = p[LAST_CHANNEL],
        lastChannelPlaylistId = p[LAST_CHANNEL_PLAYLIST],
        lastGroup = p[LAST_GROUP],
        startFullscreen = p[START_FULLSCREEN] ?: false,
        favoritesSort = p[FAVORITES_SORT]?.let { s -> ChannelSort.entries.firstOrNull { it.name == s } } ?: ChannelSort.MANUAL,
        numberFavorites = p[NUMBER_FAVORITES] ?: false,
        numberEachGroup = p[NUMBER_EACH_GROUP] ?: false,
        resumeOnPhone = p[RESUME_ON_PHONE] ?: false,
        phoneFixedCode = p[PHONE_FIXED_CODE],
        confirmExit = p[CONFIRM_EXIT] ?: true,
        guideBackToVideo = p[GUIDE_BACK_TO_VIDEO] ?: false,
        backThroughMenus = p[BACK_THROUGH_MENUS] ?: false,
        upDownMode = p[UP_DOWN]?.let { runCatching { UpDownMode.valueOf(it) }.getOrNull() } ?: UpDownMode.UP_NEXT_DOWN_OPTIONS,
        leftRightZap = p[LEFT_RIGHT_ZAP] ?: false,
        invertChannelKeys = p[INVERT_CHANNEL_KEYS] ?: false,
        okOpensChannelList = p[OK_OPENS_LIST] ?: false,
        okShowsInfo = p[OK_SHOWS_INFO] ?: false,
        wrapLists = p[WRAP_LISTS] ?: true,
        mediaButtons = p[MEDIA_BUTTONS] ?: false,
        statusBarUpright = p[STATUS_BAR_UPRIGHT] ?: true,
        skipHiddenGroups = p[SKIP_HIDDEN_GROUPS] ?: false,
        oneNumberForRepeats = p[ONE_NUMBER_REPEATS] ?: false,
        autoNextEpisode = p[AUTO_NEXT_EPISODE] ?: true,
        introDb = p[INTRO_DB] ?: false,
        tmdbKey = p[TMDB_KEY],
        omdbKey = p[OMDB_KEY],
        openSubtitlesKey = p[OPENSUBTITLES_KEY],
        watchSync = WatchSync(p[TRAKT_CLIENT_ID], p[TRAKT_ACCOUNT], p[SIMKL_CLIENT_ID], p[SIMKL_ACCOUNT]),
        leftToArchive = p[LEFT_TO_ARCHIVE] ?: false,
        guideScreen = p[GUIDE_SCREEN] ?: true,
        preferredAudioLanguage = p[AUDIO_LANG],
        subtitlesForAll = p[SUBS_FOR_ALL] ?: false,
        preferredTextLanguage = p[TEXT_LANG],
        ts = TsReading(wholePictures = p[WHOLE_PICTURES] ?: true, syncDvbSubtitles = p[SYNC_DVB_SUBS] ?: false),
        hlsAllAudio = p[HLS_ALL_AUDIO] ?: false,
        displayMode = p[DISPLAY_MODE]?.let { runCatching { DisplayMode.valueOf(it) }.getOrNull() } ?: DisplayMode.FIT,
        zoomPercent = p[ZOOM] ?: 100,
        autoStartOnBoot = p[AUTO_START] ?: false,
        epgPastDays = p[EPG_PAST_DAYS] ?: 1,
        updateOnStart = p[UPDATE_ON_START] ?: true,
        // Older builds had one combined TV switch: both new switches inherit it until changed separately.
        sourceUpdateOnStart = p[SOURCE_UPDATE_ON_START] ?: p[UPDATE_ON_START] ?: true,
        epgUpdateOnStart = p[EPG_UPDATE_ON_START] ?: p[UPDATE_ON_START] ?: true,
        updateIntervalHours = p[UPDATE_INTERVAL] ?: 12,
        recentCount = p[RECENT_COUNT] ?: 50,
        recentDelaySec = p[RECENT_DELAY] ?: 5,
        listShowProgramme = p[LIST_SHOW_PROGRAMME] ?: true,
        listShowDescription = p[LIST_SHOW_DESCRIPTION] ?: true,
        programmesBesideList = p[PROGRAMMES_BESIDE_LIST] ?: true,
        detailsBesideList = p[DETAILS_BESIDE_LIST] ?: true,
        catchupBadge = p[CATCHUP_BADGE] ?: true,
        guideHighlight = p[GUIDE_HIGHLIGHT]?.let { runCatching { GuideHighlight.valueOf(it) }.getOrNull() } ?: GuideHighlight.ON_AIR,
        guideStyle = p[GUIDE_STYLE]?.let { runCatching { GuideStyle.valueOf(it) }.getOrNull() } ?: AppSettings().guideStyle,
        panelTimeoutSec = p[PANEL_TIMEOUT] ?: if (BuildConfig.FORM_FACTOR == "tv") 5 else 10,
        channelDisplayModes = p[CHANNEL_DISPLAY].orEmpty().mapNotNull { entry ->
            val mode = runCatching { DisplayMode.valueOf(entry.substringBefore('=')) }.getOrNull() ?: return@mapNotNull null
            entry.substringAfter('=') to mode
        }.toMap(),
        channelSubtitleOffsets = p[CHANNEL_SUBTITLE_OFFSETS].orEmpty().mapNotNull { entry ->
            val ms = entry.substringBefore('=').toIntOrNull() ?: return@mapNotNull null
            val k = entry.substringAfter('=', "")
            if (k.isEmpty()) null else k to ms
        }.toMap(),
        channelSort = enumOr(p[CHANNEL_SORT], ChannelSort.PLAYLIST),
        playlistUpdate = enumOr(p[PLAYLIST_UPDATE], PlaylistUpdate.DAILY),
        openPlaylistOn = enumOr(p[OPEN_ON], OpenOn.ALL),
        guideOverlay = p[GUIDE_OVERLAY] ?: false,
        guideSmallPreview = p[GUIDE_SMALL_PREVIEW] ?: false,
        guideThisChannel = p[GUIDE_THIS_CHANNEL] ?: false,
        listPreview = p[LIST_PREVIEW] ?: false,
        stayOnList = p[STAY_ON_LIST] ?: false,
        autoplayDelaySec = p[AUTOPLAY] ?: 0,
        optionCards = p[OPTION_CARDS]?.split(',')?.filter { it.isNotBlank() }?.let { saved ->
            mergeCardOrder(saved, DEFAULT_OPTION_CARDS) // new cards appear where they sit by default
        } ?: DEFAULT_OPTION_CARDS,
        // A saved order/hidden set is the viewer's own and is never replaced by the new
        // defaults; only cards that did not exist in that saved order start hidden (except
        // clear channels, which stays visible in the one bottom row until switched off).
        hiddenOptionCards = migratedHiddenOptionCards(
            savedOrder = p[OPTION_CARDS]?.split(',')?.filter { it.isNotBlank() },
            savedHidden = p[HIDDEN_CARDS],
        ),
        menuEntries = p[MENU_ENTRIES]?.split(',')?.filter { it.isNotBlank() }?.let { mergeCardOrder(it, DEFAULT_MENU_ENTRIES) } ?: DEFAULT_MENU_ENTRIES,
        hiddenMenuEntries = p[HIDDEN_MENU] ?: emptySet(),
        preferSurround = p[PREFER_SURROUND] ?: false,
        preferAac = p[PREFER_AAC] ?: false,
        englishSubtitles = p[ENGLISH_SUBTITLES] ?: true,
        checkUpdates = p[CHECK_UPDATES] ?: true,
        testBuilds = p[TEST_BUILDS] ?: false,
        whatsNew = p[WHATS_NEW] ?: true,
        seenVersionCode = p[SEEN_VERSION] ?: 0,
        pinHash = p[PIN_HASH],
        pinRecoveryHash = p[PIN_RECOVERY],
        lockedChannels = p[LOCKED_CHANNELS] ?: emptySet(),
        lockedGroups = p[LOCKED_GROUPS] ?: emptySet(),
        lockedPlaylists = p[LOCKED_PLAYLISTS] ?: emptySet(),
        lockedProfiles = p[LOCKED_PROFILES] ?: emptySet(),
        seriesRecordings = p[SERIES_RECORDINGS] ?: emptySet(),
        catchupGuess = p[CATCHUP_GUESS] ?: false,
        lockSettings = p[LOCK_SETTINGS] ?: false,
        reminders = p[REMINDERS] ?: emptySet(),
        followedSeries = p[FOLLOWED_SERIES],
        recordingFolder = p[RECORDING_FOLDER],
        lastUpdateCheck = p[LAST_UPDATE_CHECK] ?: 0L,
        sync = SyncPrefs(
            syncMode = p[SYNC_MODE] ?: "off",
            syncAuto = p[SYNC_AUTO] ?: true,
            syncWebdavUrl = p[SYNC_WEBDAV_URL],
            syncWebdavUser = p[SYNC_WEBDAV_USER],
            syncWebdavPass = p[SYNC_WEBDAV_PASS],
            syncDriveClientId = p[SYNC_DRIVE_CLIENT_ID],
            syncDriveClientSecret = p[SYNC_DRIVE_CLIENT_SECRET],
            syncDriveRefresh = p[SYNC_DRIVE_REFRESH],
            syncFolder = p[SYNC_FOLDER],
            syncCloudCode = p[SYNC_CLOUD_CODE],
            syncCloudDevice = p[SYNC_CLOUD_DEVICE],
            cloudSyncLogins = p[CLOUD_SYNC_LOGINS] ?: false,
            syncBases = p[SYNC_BASES],
            syncLastAt = p[SYNC_LAST_AT] ?: 0L,
            syncLastResult = p[SYNC_LAST_RESULT],
        ),
        skippedUpdate = p[SKIPPED_UPDATE],
        audioOffsetMs = p[AUDIO_OFFSET] ?: 0,
        subtitleOffsetMs = p[SUBTITLE_OFFSET] ?: 0,
        pipOnHome = p[PIP_ON_HOME] ?: false,
        backgroundPlayback = p[BACKGROUND_PLAYBACK] ?: false,
        buttonActions = app.tiviate.ui.player.RemoteButtons.decode(p[BUTTON_ACTIONS].orEmpty()),
        buttonDoubleActions = app.tiviate.ui.player.RemoteButtons.decode(p[BUTTON_DOUBLE_ACTIONS].orEmpty()),
        buttonLongActions = app.tiviate.ui.player.RemoteButtons.decode(p[BUTTON_LONG_ACTIONS].orEmpty()),
        remoteAdvanced = p[REMOTE_ADVANCED] ?: false,
        loadingSpinner = p[LOADING_SPINNER] ?: true,
        recordingAllowed = p[RECORDING_ALLOWED] ?: true,
        recordEarlyMin = p[RECORD_EARLY] ?: 1,
        recordLateMin = p[RECORD_LATE] ?: 2,
        filmSpeed = p[FILM_SPEED] ?: true,
        multiViewBig = p[MULTIVIEW_BIG] ?: false,
        multiViewTwo = p[MULTIVIEW_TWO] ?: false,
        multiViewLayout = p[MULTIVIEW_LAYOUT] ?: "",
        downloads = p[DOWNLOADS] ?: true,
        liveRewind = p[LIVE_REWIND] ?: false,
        liveRewindMinutes = p[LIVE_REWIND_MIN] ?: 30,
        archiveSkipSec = p[ARCHIVE_SKIP] ?: 10,
        autoCrashReports = p[AUTO_CRASH_REPORTS] ?: false,
        profiles = p[PROFILES] ?: false,
        activeProfileId = p[ACTIVE_PROFILE],
        reminderLeadMinutes = p[REMINDER_LEAD] ?: 1,
        reminderAutoSwitch = p[REMINDER_AUTO_SWITCH] ?: false,
        guideFontSize = p[GUIDE_FONT_SIZE]?.let { n -> FontSize.entries.firstOrNull { it.name == n } },
        phoneGuideMinutes = p[PHONE_GUIDE_MINUTES] ?: 60,
        searchFavoritesFirst = p[SEARCH_FAVORITES_FIRST] ?: true,
        searchHistoryOn = p[SEARCH_HISTORY_ON] ?: true,
        recentSearches = p[RECENT_SEARCHES]?.split('')?.filter { it.isNotBlank() }.orEmpty(),
        preferSoftwareAudio = p[PREFER_SOFTWARE_AUDIO] ?: false,
        guideDescriptions = p[GUIDE_DESCRIPTIONS] ?: true,
        updateOnSwitch = p[UPDATE_ON_SWITCH] ?: false,
        favoritesOnly = p[FAVORITES_ONLY] ?: false,
        searchLibrary = p[SEARCH_LIBRARY] ?: true,
        searchDetails = p[SEARCH_DETAILS] ?: false,
        hideAdult = p[HIDE_ADULT] ?: false,
        pinAgeLimit = p[PIN_AGE_LIMIT] ?: 0,
        unlockMinutes = p[UNLOCK_MINUTES] ?: 0,
        pinLockout = p[PIN_LOCKOUT] ?: true,
        udpProxy = p[UDP_PROXY],
        audioPassthrough = p[AUDIO_PASSTHROUGH] ?: true,
        // Older installations and backups only have the on/off switch.
        stereoUpmixMode = enumOr(p[STEREO_UPMIX_MODE], if (p[STEREO_UPMIX] == true) StereoUpmixMode.SURROUND else StereoUpmixMode.OFF),
        volumeBoostDb = (p[VOLUME_BOOST] ?: 0).coerceIn(0, MAX_BOOST_DB),
        nightMode = p[NIGHT_MODE] ?: false,
        rearSpeakerPercent = (p[REAR_SPEAKER_PERCENT] ?: DEFAULT_REAR_PERCENT).coerceIn(REAR_PERCENT_RANGE),
        guideLogosFirst = p[GUIDE_LOGOS_FIRST] ?: false,
        logoFolder = p[LOGO_FOLDER],
        programmeHistory = p[PROGRAMME_HISTORY]?.split('')?.filter { it.isNotBlank() }.orEmpty(),
        programmeHistoryOn = p[PROGRAMME_HISTORY_ON] ?: true,
        playInSettings = p[PLAY_IN_SETTINGS] ?: false,
        bigLogos = p[BIG_LOGOS] ?: false,
        pinTimeoutSec = p[PIN_TIMEOUT]?.let { if (it in 1 until 30) 30 else it } ?: 0,
        alwaysExternalPlayer = p[ALWAYS_EXTERNAL] ?: false,
        blackOnSwitch = p[BLACK_ON_SWITCH] ?: false,
        touchSideGestures = p[TOUCH_SIDE_GESTURES] ?: true, // on by default since 0.8.5 (reports #137 #139 #143)
        followTilt = p[FOLLOW_TILT] ?: false,
        fullscreenUpright = p[FULLSCREEN_UPRIGHT] ?: false,
        videoTextureView = p[VIDEO_TEXTURE] ?: false,
        failoverToOtherPlaylists = p[FAILOVER] ?: true,
        failoverWithinPlaylist = p[FAILOVER_SIBLINGS] ?: true,
        repeatsAsSources = p[REPEATS_AS_SOURCES] ?: false,
        groupQualityVariants = p[GROUP_QUALITY_VARIANTS] ?: false,
        qualityCopiesAsOne = p[QUALITY_COPIES_AS_ONE] ?: false,
        preferredQuality = enumOr(p[PREFERRED_QUALITY], PreferredQuality.BEST),
        showSports = p[SHOW_SPORTS] ?: true,
        showBottomMenu = p[SHOW_BOTTOM_MENU] ?: true,
        bottomMenuScalePercent = p[BOTTOM_MENU_SCALE]?.takeIf { it in BOTTOM_MENU_SCALE_STEPS } ?: 100,
        showRadar = p[SHOW_RADAR] ?: true,
        stuckRestartSec = p[STUCK_RESTART] ?: 20,
        subtitleSize = p[SUBTITLE_SIZE]?.let { runCatching { SubtitleSize.valueOf(it) }.getOrNull() } ?: SubtitleSize.TV,
        subtitlePosition = p[SUBTITLE_POSITION]?.let { runCatching { SubtitlePosition.valueOf(it) }.getOrNull() } ?: SubtitlePosition.BOTTOM,
        pictureSubtitleShift = p[PICTURE_SUBTITLE_SHIFT] ?: 0,
        subtitleBackground = p[SUBTITLE_BACKGROUND]?.let { runCatching { SubtitleBackground.valueOf(it) }.getOrNull() } ?: SubtitleBackground.TV,
        aiService = enumOr(p[AI_SERVICE], app.tiviate.data.ai.AiService.OFF),
        assistantShown = p[ASSISTANT_SHOWN] ?: true,
        aiKey = p[AI_KEY],
        aiModel = p[AI_MODEL],
        aiAddress = p[AI_ADDRESS],
        aiChangesSettings = p[AI_CHANGES] ?: true,
        aiSubtitles = p[AI_SUBTITLES] ?: false,
        aiSubtitleLanguage = p[AI_SUBTITLE_LANGUAGE],
        aiTranslationBackend = enumOr(p[AI_TRANSLATION_BACKEND], app.tiviate.data.ai.TranslationBackend.LOCAL_OFFLINE),
        llmAddress = p[LLM_ADDRESS],
        llmKey = p[LLM_KEY],
        llmModel = p[LLM_MODEL],
        aiSubtitlesBilingual = p[AI_SUBTITLES_BILINGUAL] ?: true,
        // Older installs only saved the bilingual switch: on = bilingual, off = translation only.
        aiSubtitleDisplayMode = enumOr(p[AI_SUBTITLE_DISPLAY_MODE], if (p[AI_SUBTITLES_BILINGUAL] == false) SubtitleDisplayMode.TRANSLATION_ONLY else SubtitleDisplayMode.BILINGUAL),
        aiTranslationColor = enumOr(p[AI_TRANSLATION_COLOR], SubtitleColor.TV),
        aiLiveSubtitles = p[AI_LIVE_SUBTITLES] ?: false,
        aiSpeechModel = p[AI_SPEECH_MODEL],
        aiLiveSubtitleSource = enumOr(p[AI_LIVE_SUBTITLE_SOURCE], app.tiviate.data.ai.LiveSubtitleSource.LOCAL),
        aiLiveSubtitlePack = app.tiviate.data.ai.SherpaLanguagePack.fromCode(p[AI_LIVE_SUBTITLE_PACK]).code,
        mcpEnabled = p[MCP_ENABLED] ?: false,
        skillServerEnabled = p[SKILL_SERVER_ENABLED] ?: false,
        mcpPort = (p[MCP_PORT] ?: McpServer.DEFAULT_PORT).coerceIn(McpServer.MIN_PORT, McpServer.MAX_PORT),
        groupCounts = p[GROUP_COUNTS] ?: (BuildConfig.FORM_FACTOR != "tv"),
        playlistSections = p[PLAYLIST_SECTIONS] ?: true,
        goalAlerts = p[GOAL_ALERTS] ?: true,
        accent = enumOr(p[ACCENT], if (BuildConfig.FORM_FACTOR == "tv") AccentColor.AMBER else AccentColor.CYAN),
        backgroundTheme = enumOr(p[BACKGROUND], if (BuildConfig.FORM_FACTOR == "tv") BackgroundTheme.BLUE_GREY else BackgroundTheme.DARK),
        fontSize = enumOr(p[FONT_SIZE], FontSize.MEDIUM),
        panelTransparency = p[TRANSPARENCY] ?: 0,
        clockSize = enumOr(p[CLOCK_SIZE], ClockSize.MEDIUM),
        clockShowDate = p[CLOCK_DATE] ?: false,
        clockFormat = enumOr(p[CLOCK_FORMAT], ClockFormat.H24),
        clockBackground = enumOr(p[CLOCK_BACKGROUND], ClockBackground.OPAQUE),
        showStreamBadges = p[STREAM_BADGES] ?: true,
        solidInfoBar = p[SOLID_INFO_BAR] ?: false,
        infoBarTransparency = p[INFO_BAR_TRANSPARENCY] ?: 0,
        clockCorner = enumOr(p[CLOCK_CORNER], ClockCorner.OFF),
        logoStyle = enumOr(p[LOGO_STYLE], LogoStyle.ROUNDED),
        twoLineNames = p[TWO_LINE_NAMES] ?: false,
        twoLineTitles = p[TWO_LINE_TITLES] ?: false,
        genreColours = p[GENRE_COLOURS] ?: false,
        showPlaylistAndGroup = p[SHOW_PLAYLIST_GROUP] ?: false,
        showAllChannels = if (BuildConfig.FORM_FACTOR == "tv") p[SHOW_ALL_TV] ?: false else p[SHOW_ALL] ?: true,
        showFavoritesGroup = if (BuildConfig.FORM_FACTOR == "tv") p[SHOW_FAVORITES_TV] ?: false else p[SHOW_FAVORITES] ?: true,
        allPlaylistsChannels = p[ALL_PLAYLISTS_CHANNELS] ?: false,
        showRecentGroup = if (BuildConfig.FORM_FACTOR == "tv") p[SHOW_RECENT_TV] ?: false else p[SHOW_RECENT] ?: true,
        showCatchupGroup = p[SHOW_CATCHUP] ?: true,
        plainChannelNames = p[PLAIN_NAMES] ?: true,
        looseGuideMatch = p[LOOSE_GUIDE] ?: true,
        guideIdOnly = p[GUIDE_ID_ONLY] ?: false,
        homeWatchNext = p[HOME_WATCH_NEXT] ?: true,
        guideOffsets = p[GUIDE_OFFSETS] ?: emptySet(),
        animations = p[ANIMATIONS] ?: true,
        language = p[LANGUAGE]?.let { app.tiviate.ui.I18n.normalize(it) },
        sports = SportsPrefs(
            sportsScores = p[SPORTS_SCORES] ?: false,
            sportsLeagues = p[SPORTS_LEAGUES],
            sportsLeagueOrder = p[SPORTS_LEAGUE_ORDER]?.split(',')?.filter { it.isNotBlank() } ?: emptyList(),
            sportsTeams = p[SPORTS_TEAMS] ?: emptySet(),
            sportsBestQuality = p[SPORTS_BEST_QUALITY] ?: true,
            sportsHideScores = enumOr(p[SPORTS_HIDE_SCORES], ScoreSpoilers.OFF),
            sportsPreview = p[SPORTS_PREVIEW] ?: false,
            sportsLiveOnly = p[SPORTS_LIVE_ONLY] ?: false,
            sportsWithChannelOnly = p[SPORTS_WITH_CHANNEL_ONLY] ?: false,
            sportsPicks = p[SPORTS_PICKS] ?: emptySet(),
            sportsCountries = p[SPORTS_COUNTRIES] ?: emptySet(),
            sportsPlaylistId = p[SPORTS_PLAYLIST],
            sportsRecordTeams = p[SPORTS_RECORD_TEAMS] ?: false,
            sportsMode = p[SPORTS_MODE] ?: false,
            sportsAlertsClosed = p[SPORTS_ALERTS_CLOSED] ?: false,
            sportsAlertState = p[SPORTS_ALERT_STATE] ?: "",
        ),
        nas = NasPrefs(
            nasEnabled = p[NAS_ENABLED] ?: false,
            nasHost = p[NAS_HOST],
            nasShare = p[NAS_SHARE],
            nasFolder = p[NAS_FOLDER],
            nasUser = p[NAS_USER],
            nasPass = p[NAS_PASS],
        ),
    )

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

    private fun <T> androidx.datastore.preferences.core.MutablePreferences.setOrRemove(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }

    companion object {
        private val ACTIVE_PLAYLIST = longPreferencesKey("active_playlist")
        private val BUFFER = stringPreferencesKey("buffer_preset")
        private val SOFTWARE_DECODER = booleanPreferencesKey("prefer_software_decoder")
        private val DECODER_MODE = stringPreferencesKey("decoder_mode")
        private val DOLBY_VISION_POLICY = stringPreferencesKey("dolby_vision_policy")
        private val PREFERRED_VIDEO_DECODER = stringPreferencesKey("preferred_video_decoder")
        private val PREFERRED_AUDIO_DECODER = stringPreferencesKey("preferred_audio_decoder")
        private val SECOND_PLAYER = booleanPreferencesKey("second_player")
        private val TUNNELING = booleanPreferencesKey("tunneling")
        private val AVOIDED_DECODERS = stringSetPreferencesKey("avoided_decoders")
        private val TUNNELING_CHANNELS = stringSetPreferencesKey("tunneling_channels")
        private val GLOBAL_NATIVE_DECODING = booleanPreferencesKey("global_native_decoding")
        /** The same switch under its old name (force system player first / AVS2); read-only migration, removed on the next save. */
        private val FORCE_NATIVE_AVS2_LEGACY = booleanPreferencesKey("force_native_avs2")
        private val TRY_NAMED_AVS2_DECODER = booleanPreferencesKey("try_named_avs2_decoder")
        private val NEIGHBOR_RESOLVE_PREWARM = booleanPreferencesKey("neighbor_resolve_prewarm")
        private val NATIVE_AVS2_CHANNELS = stringSetPreferencesKey("native_avs2_channels")
        private val HIGHEST_QUALITY = booleanPreferencesKey("highest_quality")
        private val MATCH_REFRESH = booleanPreferencesKey("match_refresh_rate")
        private val USER_AGENT = stringPreferencesKey("default_user_agent")
        private val SHOW_NUMBERS = booleanPreferencesKey("show_channel_numbers")
        private val SHOW_CLOCK = booleanPreferencesKey("show_clock")
        private val BANNER_TIMEOUT = intPreferencesKey("banner_timeout_ms")
        private val LAST_CHANNEL = stringPreferencesKey("last_channel_key")
        private val LAST_CHANNEL_PLAYLIST = longPreferencesKey("last_channel_playlist")
        private val LAST_GROUP = stringPreferencesKey("last_group")
        private val START_FULLSCREEN = booleanPreferencesKey("start_fullscreen")
        private val FAVORITES_SORT = stringPreferencesKey("favorites_sort")
        private val NUMBER_FAVORITES = booleanPreferencesKey("number_favorites")
        private val NUMBER_EACH_GROUP = booleanPreferencesKey("number_each_group")
        private val RESUME_ON_PHONE = booleanPreferencesKey("resume_on_phone")
        private val PHONE_FIXED_CODE = stringPreferencesKey("phone_fixed_code")
        private val CONFIRM_EXIT = booleanPreferencesKey("confirm_exit")
        private val GUIDE_BACK_TO_VIDEO = booleanPreferencesKey("guide_back_to_video")
        private val BACK_THROUGH_MENUS = booleanPreferencesKey("back_through_menus")
        private val UP_DOWN = stringPreferencesKey("up_down_mode")
        private val LEFT_RIGHT_ZAP = booleanPreferencesKey("left_right_zap")
        private val INVERT_CHANNEL_KEYS = booleanPreferencesKey("invert_channel_keys")
        private val OK_OPENS_LIST = booleanPreferencesKey("ok_opens_channel_list")
        private val OK_SHOWS_INFO = booleanPreferencesKey("ok_shows_info")
        private val WRAP_LISTS = booleanPreferencesKey("wrap_lists")
        private val MEDIA_BUTTONS = booleanPreferencesKey("media_buttons")
        private val STATUS_BAR_UPRIGHT = booleanPreferencesKey("status_bar_upright")
        private val SKIP_HIDDEN_GROUPS = booleanPreferencesKey("skip_hidden_groups")
        private val ONE_NUMBER_REPEATS = booleanPreferencesKey("one_number_for_repeats")
        private val AUTO_NEXT_EPISODE = booleanPreferencesKey("auto_next_episode")
        private val INTRO_DB = booleanPreferencesKey("intro_db")
        private val TMDB_KEY = stringPreferencesKey("tmdb_key")
        private val OMDB_KEY = stringPreferencesKey("omdb_key")
        private val OPENSUBTITLES_KEY = stringPreferencesKey("opensubtitles_key")
        private val TRAKT_CLIENT_ID = stringPreferencesKey("trakt_client_id")
        private val TRAKT_ACCOUNT = stringPreferencesKey("trakt_account")
        private val SIMKL_CLIENT_ID = stringPreferencesKey("simkl_client_id")
        private val SIMKL_ACCOUNT = stringPreferencesKey("simkl_account")
        private val LEFT_TO_ARCHIVE = booleanPreferencesKey("left_to_archive")
        private val GUIDE_SCREEN = booleanPreferencesKey("guide_screen")
        private val AUDIO_LANG = stringPreferencesKey("preferred_audio_language")
        private val SUBS_FOR_ALL = booleanPreferencesKey("subtitles_for_all")
        private val TEXT_LANG = stringPreferencesKey("preferred_text_language")
        private val SYNC_DVB_SUBS = booleanPreferencesKey("sync_dvb_subtitles")
        private val WHOLE_PICTURES = booleanPreferencesKey("whole_pictures")
        private val HLS_ALL_AUDIO = booleanPreferencesKey("hls_all_audio")
        private val DISPLAY_MODE = stringPreferencesKey("display_mode")
        private val ZOOM = intPreferencesKey("zoom_percent")
        private val AUTO_START = booleanPreferencesKey("auto_start_on_boot")
        private val EPG_PAST_DAYS = intPreferencesKey("epg_past_days")
        private val UPDATE_ON_START = booleanPreferencesKey("update_on_start")
        private val SOURCE_UPDATE_ON_START = booleanPreferencesKey("source_update_on_start")
        private val EPG_UPDATE_ON_START = booleanPreferencesKey("epg_update_on_start")
        private val UPDATE_INTERVAL = intPreferencesKey("update_interval_hours")
        private val RECENT_COUNT = intPreferencesKey("recent_count")
        private val RECENT_DELAY = intPreferencesKey("recent_delay_sec")
        private val LIST_SHOW_PROGRAMME = booleanPreferencesKey("list_show_programme")
        private val LIST_SHOW_DESCRIPTION = booleanPreferencesKey("list_show_description")
        private val PROGRAMMES_BESIDE_LIST = booleanPreferencesKey("programmes_beside_list")
        private val DETAILS_BESIDE_LIST = booleanPreferencesKey("details_beside_list")
        private val CATCHUP_BADGE = booleanPreferencesKey("catchup_badge")
        private val GUIDE_HIGHLIGHT = stringPreferencesKey("guide_highlight")
        private val GUIDE_STYLE = stringPreferencesKey("guide_style")
        private val PANEL_TIMEOUT = intPreferencesKey("panel_timeout_sec")
        private val CHANNEL_DISPLAY = stringSetPreferencesKey("channel_display_modes")
        private val CHANNEL_SUBTITLE_OFFSETS = stringSetPreferencesKey("channel_subtitle_offsets")
        private val CHANNEL_SORT = stringPreferencesKey("channel_sort")
        private val PLAYLIST_UPDATE = stringPreferencesKey("playlist_update")
        private val OPEN_ON = stringPreferencesKey("open_playlist_on")
        private val GUIDE_OVERLAY = booleanPreferencesKey("guide_overlay")
        private val GUIDE_SMALL_PREVIEW = booleanPreferencesKey("guide_small_preview")
        private val GUIDE_THIS_CHANNEL = booleanPreferencesKey("guide_this_channel")
        private val LIST_PREVIEW = booleanPreferencesKey("list_preview")
        private val STAY_ON_LIST = booleanPreferencesKey("stay_on_list")
        private val AUTOPLAY = intPreferencesKey("autoplay_delay_sec")
        private val OPTION_CARDS = stringPreferencesKey("option_cards")
        private val HIDDEN_CARDS = stringSetPreferencesKey("hidden_option_cards")
        private val MENU_ENTRIES = stringPreferencesKey("menu_entries")
        private val HIDDEN_MENU = stringSetPreferencesKey("hidden_menu_entries")
        private val PREFER_SURROUND = booleanPreferencesKey("prefer_surround")
        private val PREFER_AAC = booleanPreferencesKey("prefer_aac")
        private val ENGLISH_SUBTITLES = booleanPreferencesKey("english_subtitles")
        private val CHECK_UPDATES = booleanPreferencesKey("check_updates")
        private val TEST_BUILDS = booleanPreferencesKey("test_builds")
        private val WHATS_NEW = booleanPreferencesKey("whats_new")
        private val SEEN_VERSION = intPreferencesKey("seen_version_code")
        private val PIN_HASH = stringPreferencesKey("parental_pin_hash")
        private val PIN_RECOVERY = stringPreferencesKey("parental_recovery_hash")
        private val LOCKED_CHANNELS = stringSetPreferencesKey("locked_channels")
        private val LOCKED_GROUPS = stringSetPreferencesKey("locked_groups")
        private val LOCKED_PLAYLISTS = stringSetPreferencesKey("locked_playlists")
        private val LOCKED_PROFILES = stringSetPreferencesKey("locked_profiles")
        private val SERIES_RECORDINGS = stringSetPreferencesKey("series_recordings")
        private val CATCHUP_GUESS = booleanPreferencesKey("catchup_guess")
        private val LOCK_SETTINGS = booleanPreferencesKey("lock_settings")
        private val REMINDERS = stringSetPreferencesKey("reminders")
        private val FOLLOWED_SERIES = stringPreferencesKey("followed_series")
        private val RECORDING_FOLDER = stringPreferencesKey("recording_folder")
        private val NAS_ENABLED = booleanPreferencesKey("nas_enabled")
        private val NAS_HOST = stringPreferencesKey("nas_host")
        private val NAS_SHARE = stringPreferencesKey("nas_share")
        private val NAS_FOLDER = stringPreferencesKey("nas_folder")
        private val NAS_USER = stringPreferencesKey("nas_user")
        private val NAS_PASS = stringPreferencesKey("nas_pass")
        private val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
        private val SYNC_MODE = stringPreferencesKey("sync_mode")
        private val SYNC_AUTO = booleanPreferencesKey("sync_auto")
        private val SYNC_WEBDAV_URL = stringPreferencesKey("sync_webdav_url")
        private val SYNC_WEBDAV_USER = stringPreferencesKey("sync_webdav_user")
        private val SYNC_WEBDAV_PASS = stringPreferencesKey("sync_webdav_pass")
        private val SYNC_DRIVE_CLIENT_ID = stringPreferencesKey("sync_drive_client_id")
        private val SYNC_DRIVE_CLIENT_SECRET = stringPreferencesKey("sync_drive_client_secret")
        private val SYNC_DRIVE_REFRESH = stringPreferencesKey("sync_drive_refresh")
        private val SYNC_FOLDER = stringPreferencesKey("sync_folder")
        private val SYNC_CLOUD_CODE = stringPreferencesKey("sync_cloud_code")
        private val SYNC_CLOUD_DEVICE = stringPreferencesKey("sync_cloud_device")
        private val CLOUD_SYNC_LOGINS = booleanPreferencesKey(app.tiviate.data.backup.PlaylistLogins.SETTING)
        private val SYNC_BASES = stringPreferencesKey("sync_bases")
        private val SYNC_LAST_AT = longPreferencesKey("sync_last_at")
        private val SYNC_LAST_RESULT = stringPreferencesKey("sync_last_result")
        /** Settings this device keeps to itself: never in a backup or a synced setup. */
        // The phone link's fixed code (PR #181) and local MCP server settings stay on this device, out of backups and sync.
        // So do the Trakt and Simkl sign-ins and client IDs: a token copied to another device would be a second login.
        // The learned decoder/tunneling sets (#170) are this box's too: its decoder names, its playlists' channel keys.
        fun deviceOnly(key: String) = key.startsWith("sync_") || key.startsWith("mcp_") || key == "last_update_check" || key == "ai_key" || key == "llm_key" || key == "phone_fixed_code" ||
            key == "seen_version_code" || key == "nas_pass" || key.startsWith("trakt_") || key.startsWith("simkl_") ||
            key == "avoided_decoders" || key == "tunneling_channels" || key == "native_avs2_channels" ||
            key == "sports_alert_state" // the last: what this device's sports notifications already told
        /** Also left out of a synced setup (a backup keeps them): where this device is, its profile and folders, its upgrade step. */
        fun syncLocal(key: String) = deviceOnly(key) || key in SYNC_LOCAL
        private val SYNC_LOCAL = setOf(
            "last_channel_key", "last_channel_playlist", "last_group", "active_profile", "recording_folder", "logo_folder",
            // The network folder this device copies its recordings to: another device would copy there without its password.
            "nas_enabled", "nas_host", "nas_share", "nas_folder", "nas_user",
            "defaults_version", "skipped_update",
            // Reddit (n8th8n): what suits this box's decoders, screen and speakers. Tunnelling that fixed a Sony travelled to
            // an onn box, and synced back off again, bringing the stutter back.
            "prefer_software_decoder", "prefer_software_audio", "tunneling", "global_native_decoding", "force_native_avs2", "try_named_avs2_decoder", "match_refresh_rate", "buffer_preset",
            "audio_passthrough", "video_texture_view", "audio_offset_ms", "stereo_upmix", "stereo_upmix_mode", "prefer_surround",
            "volume_boost_db", "night_mode",
            // Notifications while closed are each device's own choice (a phone wants them, the TV it syncs with may not).
            "sports_alerts_closed",
        )
        private val SKIPPED_UPDATE = stringPreferencesKey("skipped_update")
        private val AUDIO_OFFSET = intPreferencesKey("audio_offset_ms")
        private val SUBTITLE_OFFSET = intPreferencesKey("subtitle_offset_ms")
        private val PIP_ON_HOME = booleanPreferencesKey("pip_on_home")
        private val BACKGROUND_PLAYBACK = booleanPreferencesKey("background_playback")
        private val BUTTON_ACTIONS = stringSetPreferencesKey("button_actions")
        private val BUTTON_DOUBLE_ACTIONS = stringSetPreferencesKey("button_actions_double")
        private val BUTTON_LONG_ACTIONS = stringSetPreferencesKey("button_actions_long")
        private val REMOTE_ADVANCED = booleanPreferencesKey("remote_advanced")
        private val LOADING_SPINNER = booleanPreferencesKey("loading_spinner")
        private val RECORDING_ALLOWED = booleanPreferencesKey("recording_allowed")
        private val RECORD_EARLY = intPreferencesKey("record_early_min")
        private val RECORD_LATE = intPreferencesKey("record_late_min")
        private val FILM_SPEED = booleanPreferencesKey("film_speed")
        private val MULTIVIEW_BIG = booleanPreferencesKey("multiview_big")
        private val MULTIVIEW_TWO = booleanPreferencesKey("multiview_two")
        private val MULTIVIEW_LAYOUT = stringPreferencesKey("multiview_layout")
        private val DOWNLOADS = booleanPreferencesKey("downloads")
        private val DEFAULTS_VERSION = intPreferencesKey("defaults_version")
        private val LIVE_REWIND = booleanPreferencesKey("live_rewind")
        private val LIVE_REWIND_MIN = intPreferencesKey("live_rewind_minutes")
        private val ARCHIVE_SKIP = intPreferencesKey("archive_skip_sec")
        private val AUTO_CRASH_REPORTS = booleanPreferencesKey("auto_crash_reports")
        private val PROFILES = booleanPreferencesKey("profiles")
        private val ACTIVE_PROFILE = longPreferencesKey("active_profile")
        private val REMINDER_LEAD = intPreferencesKey("reminder_lead_minutes")
        private val REMINDER_AUTO_SWITCH = booleanPreferencesKey("reminder_auto_switch")
        private val GUIDE_FONT_SIZE = stringPreferencesKey("guide_font_size")
        private val PHONE_GUIDE_MINUTES = intPreferencesKey("phone_guide_minutes")
        private val SEARCH_FAVORITES_FIRST = booleanPreferencesKey("search_favorites_first")
        private val SEARCH_HISTORY_ON = booleanPreferencesKey("search_history_on")
        private val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        private val PREFER_SOFTWARE_AUDIO = booleanPreferencesKey("prefer_software_audio")
        private val GUIDE_DESCRIPTIONS = booleanPreferencesKey("guide_descriptions")
        private val UPDATE_ON_SWITCH = booleanPreferencesKey("update_on_switch")
        private val FAVORITES_ONLY = booleanPreferencesKey("favorites_only")
        private val SEARCH_LIBRARY = booleanPreferencesKey("search_library")
        private val SEARCH_DETAILS = booleanPreferencesKey("search_details")
        private val HIDE_ADULT = booleanPreferencesKey("hide_adult")
        private val PIN_AGE_LIMIT = intPreferencesKey("pin_age_limit")
        private val UNLOCK_MINUTES = intPreferencesKey("unlock_minutes")
        private val PIN_LOCKOUT = booleanPreferencesKey("pin_lockout")
        private val UDP_PROXY = stringPreferencesKey("udp_proxy")
        private val AUDIO_PASSTHROUGH = booleanPreferencesKey("audio_passthrough")
        private val STEREO_UPMIX = booleanPreferencesKey("stereo_upmix")
        private val STEREO_UPMIX_MODE = stringPreferencesKey("stereo_upmix_mode")
        private val VOLUME_BOOST = intPreferencesKey("volume_boost_db")
        private val NIGHT_MODE = booleanPreferencesKey("night_mode")
        private val REAR_SPEAKER_PERCENT = intPreferencesKey("rear_speaker_percent")
        private val GUIDE_LOGOS_FIRST = booleanPreferencesKey("guide_logos_first")
        private val LOGO_FOLDER = stringPreferencesKey("logo_folder")
        private val PROGRAMME_HISTORY = stringPreferencesKey("programme_history")
        private val PROGRAMME_HISTORY_ON = booleanPreferencesKey("programme_history_on")
        private val PLAY_IN_SETTINGS = booleanPreferencesKey("play_in_settings")
        private val BIG_LOGOS = booleanPreferencesKey("big_logos")
        private val PIN_TIMEOUT = intPreferencesKey("pin_timeout_sec")
        private val ALWAYS_EXTERNAL = booleanPreferencesKey("always_external_player")
        private val BLACK_ON_SWITCH = booleanPreferencesKey("black_on_switch")
        private val TOUCH_SIDE_GESTURES = booleanPreferencesKey("touch_side_gestures")
        private val FOLLOW_TILT = booleanPreferencesKey("follow_tilt")
        private val FULLSCREEN_UPRIGHT = booleanPreferencesKey("fullscreen_upright")
        private val SHOW_SPORTS = booleanPreferencesKey("show_sports")
        private val SHOW_BOTTOM_MENU = booleanPreferencesKey("show_bottom_menu")
        private val BOTTOM_MENU_SCALE = intPreferencesKey("bottom_menu_scale_percent")
        private val SHOW_RADAR = booleanPreferencesKey("show_radar")
        private val ALL_PLAYLISTS_CHANNELS = booleanPreferencesKey("all_playlists_channels")
        private val STUCK_RESTART = intPreferencesKey("stuck_restart_sec")
        private val SUBTITLE_SIZE = stringPreferencesKey("subtitle_size")
        private val SUBTITLE_POSITION = stringPreferencesKey("subtitle_position")
        private val PICTURE_SUBTITLE_SHIFT = intPreferencesKey("picture_subtitle_shift")
        private val SUBTITLE_BACKGROUND = stringPreferencesKey("subtitle_background")
        private val AI_SERVICE = stringPreferencesKey("ai_service")
        private val ASSISTANT_SHOWN = booleanPreferencesKey("assistant_shown")
        private val AI_KEY = stringPreferencesKey("ai_key")
        private val AI_MODEL = stringPreferencesKey("ai_model")
        private val AI_ADDRESS = stringPreferencesKey("ai_address")
        private val AI_CHANGES = booleanPreferencesKey("ai_changes_settings")
        private val AI_SUBTITLES = booleanPreferencesKey("ai_subtitles")
        private val AI_SUBTITLE_LANGUAGE = stringPreferencesKey("ai_subtitle_language")
        private val AI_TRANSLATION_BACKEND = stringPreferencesKey("ai_translation_backend")
        private val LLM_ADDRESS = stringPreferencesKey("llm_address")
        private val LLM_KEY = stringPreferencesKey("llm_key")
        private val LLM_MODEL = stringPreferencesKey("llm_model")
        private val AI_SUBTITLES_BILINGUAL = booleanPreferencesKey("ai_subtitles_bilingual")
        private val AI_SUBTITLE_DISPLAY_MODE = stringPreferencesKey("ai_subtitle_display_mode")
        private val AI_TRANSLATION_COLOR = stringPreferencesKey("ai_translation_color")
        private val AI_LIVE_SUBTITLES = booleanPreferencesKey("ai_live_subtitles")
        private val AI_SPEECH_MODEL = stringPreferencesKey("ai_speech_model")
        private val AI_LIVE_SUBTITLE_SOURCE = stringPreferencesKey("ai_live_subtitle_source")
        private val AI_LIVE_SUBTITLE_PACK = stringPreferencesKey("ai_live_subtitle_pack")
        private val MCP_ENABLED = booleanPreferencesKey("mcp_enabled")
        private val SKILL_SERVER_ENABLED = booleanPreferencesKey("mcp_skill_enabled")
        private val MCP_PORT = intPreferencesKey("mcp_port")
        private val GROUP_COUNTS = booleanPreferencesKey("group_counts")
        private val PLAYLIST_SECTIONS = booleanPreferencesKey("playlist_sections")
        private val VIDEO_TEXTURE = booleanPreferencesKey("video_texture_view")
        private val FAILOVER = booleanPreferencesKey("failover_to_other_playlists")
        private val FAILOVER_SIBLINGS = booleanPreferencesKey("failover_within_playlist")
        private val REPEATS_AS_SOURCES = booleanPreferencesKey("repeats_as_sources")
        private val GROUP_QUALITY_VARIANTS = booleanPreferencesKey("group_quality_variants")
        private val QUALITY_COPIES_AS_ONE = booleanPreferencesKey("quality_copies_as_one")
        private val PREFERRED_QUALITY = stringPreferencesKey("preferred_quality")
        private val SPORTS_SCORES = booleanPreferencesKey("sports_scores")
        private val SPORTS_LEAGUES = stringSetPreferencesKey("sports_leagues")
        private val SPORTS_LEAGUE_ORDER = stringPreferencesKey("sports_league_order")
        private val SPORTS_TEAMS = stringSetPreferencesKey("sports_teams")
        private val SPORTS_BEST_QUALITY = booleanPreferencesKey("sports_best_quality")
        private val SPORTS_HIDE_SCORES = stringPreferencesKey("sports_hide_scores")
        private val SPORTS_PREVIEW = booleanPreferencesKey("sports_preview")
        private val SPORTS_LIVE_ONLY = booleanPreferencesKey("sports_live_only")
        private val SPORTS_WITH_CHANNEL_ONLY = booleanPreferencesKey("sports_with_channel_only")
        private val GOAL_ALERTS = booleanPreferencesKey("goal_alerts")
        private val SPORTS_PICKS = stringSetPreferencesKey("sports_picks")
        private val SPORTS_COUNTRIES = stringSetPreferencesKey("sports_countries")
        private val SPORTS_PLAYLIST = longPreferencesKey("sports_playlist")
        private val SPORTS_RECORD_TEAMS = booleanPreferencesKey("sports_record_teams")
        private val SPORTS_MODE = booleanPreferencesKey("sports_mode")
        private val SPORTS_ALERTS_CLOSED = booleanPreferencesKey("sports_alerts_closed")
        private val SPORTS_ALERT_STATE = stringPreferencesKey("sports_alert_state")
        private val ACCENT = stringPreferencesKey("accent")
        private val BACKGROUND = stringPreferencesKey("background_theme")
        private val FONT_SIZE = stringPreferencesKey("font_size")
        private val TRANSPARENCY = intPreferencesKey("panel_transparency")
        private val CLOCK_SIZE = stringPreferencesKey("clock_size")
        private val CLOCK_DATE = booleanPreferencesKey("clock_show_date")
        private val CLOCK_FORMAT = stringPreferencesKey("clock_format")
        private val CLOCK_BACKGROUND = stringPreferencesKey("clock_background")
        private val STREAM_BADGES = booleanPreferencesKey("show_stream_badges")
        private val SOLID_INFO_BAR = booleanPreferencesKey("solid_info_bar")
        private val INFO_BAR_TRANSPARENCY = intPreferencesKey("info_bar_transparency")
        private val CLOCK_CORNER = stringPreferencesKey("clock_corner")
        private val LOGO_STYLE = stringPreferencesKey("logo_style")
        private val TWO_LINE_NAMES = booleanPreferencesKey("two_line_names")
        private val TWO_LINE_TITLES = booleanPreferencesKey("two_line_titles")
        private val GENRE_COLOURS = booleanPreferencesKey("genre_colours")
        private val SHOW_PLAYLIST_GROUP = booleanPreferencesKey("show_playlist_and_group")
        private val SHOW_ALL = booleanPreferencesKey("show_all_channels")
        private val SHOW_FAVORITES = booleanPreferencesKey("show_favorites_group")
        private val SHOW_RECENT = booleanPreferencesKey("show_recent_group")
        private val SHOW_ALL_TV = booleanPreferencesKey("show_all_channels_tv")
        private val SHOW_FAVORITES_TV = booleanPreferencesKey("show_favorites_group_tv")
        private val SHOW_RECENT_TV = booleanPreferencesKey("show_recent_group_tv")
        private val SHOW_CATCHUP = booleanPreferencesKey("show_catchup_group")
        private val PLAIN_NAMES = booleanPreferencesKey("plain_channel_names")
        private val LOOSE_GUIDE = booleanPreferencesKey("loose_guide_match")
        private val GUIDE_ID_ONLY = booleanPreferencesKey("guide_id_only")
        private val HOME_WATCH_NEXT = booleanPreferencesKey("home_watch_next")
        private val GUIDE_OFFSETS = stringSetPreferencesKey("guide_channel_offsets")
        private val ANIMATIONS = booleanPreferencesKey("animations")
        private val LANGUAGE = stringPreferencesKey("language")

        fun create(context: Context): SettingsStore = forFile(context.preferencesDataStoreFile("settings"))

        fun forFile(file: File): SettingsStore = SettingsStore(
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { file },
            ),
        )
    }
}

/**
 * Hidden cards for a stored settings file. No saved order is a new installation (the TV
 * screenshot defaults). With a saved order, the viewer's choices stand; cards added since
 * that order was saved start hidden when they are default-hidden, clear channels excepted.
 */
internal fun migratedHiddenOptionCards(savedOrder: List<String>?, savedHidden: Set<String>?): Set<String> {
    if (savedOrder == null) return savedHidden ?: DEFAULT_HIDDEN_OPTION_CARDS
    val untouched = savedOrder == LEGACY_TV_OPTION_CARDS || savedOrder == PREVIOUS_TV_OPTION_CARDS ||
        savedOrder == PREVIOUS_TV_OPTION_CARDS - "option_clear_recent"
    if (untouched && savedHidden.isNullOrEmpty()) return DEFAULT_HIDDEN_OPTION_CARDS
    val addedHidden = DEFAULT_HIDDEN_OPTION_CARDS.filter { it !in savedOrder && it != "option_clear_recent" }
    return (savedHidden ?: emptySet()) + addedHidden
}

/** The viewer's card order, with cards added in an update slotted in at their default position. */
/**
 * Keys sent from a phone ("Easier with your phone"): each field filled in replaces the saved key, the empty ones leave it.
 * Every screen with that panel saves them all, so a key typed on the page isn't lost on the "wrong" screen.
 */
fun AppSettings.withPhoneKeys(fields: Map<String, String>): AppSettings {
    fun given(name: String) = fields[name]?.trim()?.ifEmpty { null }
    return copy(
        tmdbKey = given("tmdb") ?: tmdbKey, omdbKey = given("omdb") ?: omdbKey, openSubtitlesKey = given("opensubtitles") ?: openSubtitlesKey,
        aiKey = given("ai") ?: aiKey, sync = sync.copy(syncDriveClientId = given("drive_id") ?: syncDriveClientId, syncDriveClientSecret = given("drive_secret") ?: syncDriveClientSecret),
        watchSync = watchSync.copy(traktClientId = given("trakt_id") ?: watchSync.traktClientId, simklClientId = given("simkl_id") ?: watchSync.simklClientId),
    )
}

fun mergeCardOrder(saved: List<String>, defaults: List<String>): List<String> {
    // An untouched legacy TV order takes the new screenshot default order.
    if ((saved == LEGACY_TV_OPTION_CARDS || saved == PREVIOUS_TV_OPTION_CARDS ||
            saved == PREVIOUS_TV_OPTION_CARDS - "option_clear_recent") && "option_history" in defaults
    ) return defaults
    val out = saved.filter { it in defaults }.toMutableList()
    defaults.forEachIndexed { i, card ->
        if (card !in out) {
            // The TV programme-guide button is new: on an existing installation it lands
            // immediately right of Clear channels, wherever the viewer put that button.
            // Once saved in the order it can be moved or hidden like every other button.
            val clearAt = if (card == "option_programme_guide") out.indexOf("option_clear_recent") else -1
            // Live translation is new too: on an existing installation it lands immediately
            // before Settings, wherever the viewer put that button.
            val settingsAt = if (card == "option_live_translation") out.indexOf("option_settings") else -1
            out.add(
                when {
                    clearAt >= 0 -> clearAt + 1
                    settingsAt >= 0 -> settingsAt
                    else -> i.coerceAtMost(out.size)
                },
                card,
            )
        }
    }
    return out
}
