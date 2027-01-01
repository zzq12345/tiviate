package app.tiviate.ui.settings

import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import app.tiviate.data.SyncProgress
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.SettingsInputAntenna
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.foundation.shape.CircleShape
import app.tiviate.ui.components.InfoChip
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.foundation.layout.size
import androidx.tv.material3.Icon
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Shop
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.tiviate.data.withPhoneKeys
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Constraints
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import app.tiviate.ui.components.GroupedRow
import app.tiviate.ui.components.LocalTvRowChain
import app.tiviate.ui.components.TvRowChain
import app.tiviate.ui.components.leftTo
import app.tiviate.ui.components.rememberTvRowChainEntry
import app.tiviate.ui.components.tvMenuRow
import app.tiviate.ui.components.tvRowChainKeys
import androidx.compose.ui.focus.FocusDirection
import app.tiviate.ui.components.focusIfTarget
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.aspectRatio
import app.tiviate.ui.player.backgroundWithHole
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.tv.material3.Text
import app.tiviate.BuildConfig
import app.tiviate.core.xtream.XtreamAccount
import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.data.AppSettings
import app.tiviate.data.BufferPreset
import app.tiviate.data.ChannelSort
import app.tiviate.data.DecoderMode
import app.tiviate.data.DisplayMode
import app.tiviate.data.OpenOn
import app.tiviate.data.REAR_PERCENT_RANGE
import app.tiviate.data.StereoUpmixMode
import app.tiviate.data.Tracker
import app.tiviate.data.GuideHighlight
import app.tiviate.AutoStart
import app.tiviate.data.UpDownMode
import app.tiviate.data.sync.SyncScheduler
import app.tiviate.data.db.EpgOrigin
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalFormFactor
import app.tiviate.ui.FormFactor
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.ToggleRow
import app.tiviate.ui.components.TvTextField
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.player.tryFocus
import app.tiviate.ui.player.withMultiLayout
import app.tiviate.ui.theme.Tokens
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
import app.tiviate.ui.t
import app.tiviate.ui.tf
import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import app.tiviate.data.Parental
import app.tiviate.data.PhoneLink
import app.tiviate.data.ai.PendingJsonRestore
import app.tiviate.ui.components.PinDialog
import app.tiviate.ui.components.QrImage
import app.tiviate.ui.organise.DialogFrame
import app.tiviate.ui.organise.TextInputDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Section(val tag: String, val english: String, val icon: ImageVector) {
    GENERAL("section_general", "General", Icons.Rounded.Tune),
    AI("section_ai", "AI assistant", Icons.Rounded.AutoAwesome),
    PLAYLISTS("section_playlists", "Playlists", Icons.Rounded.PlaylistPlay),
    GUIDE("section_guide", "TV guide", Icons.Rounded.CalendarMonth),
    LIVE_TRANSLATION("section_live_translation", "Live translation", Icons.Rounded.ClosedCaption),
    SPORTS("section_sports", "Sports", Icons.Rounded.SportsSoccer),
    APPEARANCE("section_appearance", "Appearance", Icons.Rounded.Palette),
    PLAYER("section_player", "Playback", Icons.Rounded.PlayCircle),
    REMOTE("section_remote", "Remote control", Icons.Rounded.SettingsRemote),
    RECORDING("section_recording", "Recording", Icons.Rounded.FiberManualRecord),
    PARENTAL("section_parental", "Parental control", Icons.Rounded.Lock),
    PROFILES("section_profiles", "Profiles", Icons.Rounded.People),
    API_KEYS("section_api_keys", "API keys", Icons.Rounded.Key),
    SYNC("section_sync", "Sync", Icons.Rounded.Sync),
    OTHER("section_other", "Other", Icons.Rounded.MoreHoriz),
    ABOUT("section_about", "About", Icons.Rounded.Info),
    /** GitHub build where Google Play is: opened from the banner above the sections (the list itself keeps its order). */
    MOVE("section_move", "Move to Google Play", Icons.Rounded.Shop);

    companion object {
        /** The sections listed; [MOVE] has its banner instead. */
        val listed = entries.filter { it != MOVE }
    }

    /** Looked up each time, so a language change shows at once. */
    val label: String get() = if (Tokens.IsTv) when (english) {
        // Screenshot first level (part 1): General / Playlists / EPG / Appearance / Playback /
        // Recording / Remote control / Parental controls / Other / About.
        "TV guide" -> "EPG"
        "Parental control" -> t("Parental controls")
        "Recording" -> t("Recording settings")
        else -> t(english)
    } else if (english == "Recording") t("Recording settings") else t(english)
}

/** The TV first level, in screenshot order; everything else is under About → More. */
private val ClassicSections = listOf(
    Section.GENERAL, Section.PLAYLISTS, Section.GUIDE, Section.LIVE_TRANSLATION, Section.APPEARANCE,
    Section.PLAYER, Section.RECORDING, Section.REMOTE, Section.PARENTAL,
    Section.OTHER, Section.ABOUT,
)

/**
 * Two-pane settings: sections on the left drive the content on the right. On a phone (narrower than
 * 600 dp) it is two pages instead: the list of sections, then the chosen section full width.
 */
@Composable
fun SettingsScreen(playInSettings: Boolean) {
    val graph = LocalGraph.current
    // [playInSettings] comes from AppRoot, which already has it: read here, the first frame said "off" while AppRoot had
    // stopped drawing the background, so the video showed through Settings for a moment (Reddit, Cool_Preference4053).
    // Only whether a channel is current matters here; collecting the channel itself
    // recomposed the whole settings tree on every channel/state change (menu flashing).
    val hasCurrent by remember { graph.player.current.map { it != null }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(false)
    var videoRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val isTv = app.tiviate.ui.flavorFormFactor == app.tiviate.ui.FormFactor.TV
    // TV: settings is only the rightmost panel over the picture, never a fullscreen card page.
    val withVideo = (isTv || playInSettings) && hasCurrent
    // A row the search named that this device doesn't show: forgotten, so it can't take the focus later on.
    val target = SettingsMemory.target.value
    if (target != null) LaunchedEffect(target) { kotlinx.coroutines.delay(2_000); if (SettingsMemory.target.value == target) SettingsMemory.target.value = null }
    androidx.compose.foundation.layout.BoxWithConstraints(
        // With the channel playing, Settings paints its own background around the picture (AppRoot leaves it see-through).
        Modifier.fillMaxSize().then(if (!isTv && playInSettings) Modifier.backgroundWithHole(Tokens.Background, { videoRect.takeIf { withVideo } }) else Modifier),
    ) {
        // Remembered: a fresh lambda here made TwoPaneSettings unskippable, so any
        // recomposition above redrew the whole menu (the flashing the owner reported).
        val video: (@Composable (Modifier) -> Unit)? = remember(withVideo) {
            if (!withVideo) null else { m: Modifier ->
                app.tiviate.ui.player.VideoSlot(app.tiviate.data.DisplayMode.FIT, 100, m.testTag("settings_video"), onBounds = { videoRect = it })
            }
        }
        if (app.tiviate.ui.flavorFormFactor == app.tiviate.ui.FormFactor.PHONE) PhoneSettings() else TwoPaneSettings(video)
    }
}

/** The section the viewer had open last: Settings reopens where they left it, focus included. */
private object SettingsMemory {
    var section: Section = Section.GENERAL
    /** Phones: open [section] at once (a hint elsewhere sent the viewer here), not the list. */
    var jump = false
    /**
     * Phones: the section open while the viewer went to a page from it (GitHub #116: Back, Save or Cancel on Edit
     * playlist came back to the Settings list, not to Playlists). Back from the section clears it.
     */
    var phoneOpen: Section? = null
    /**
     * TV: where the remote was when Settings was left for a sub-screen (Menu buttons, Remote
     * buttons, Manage groups, Edit playlist…). Back from there returns to that exact place —
     * the level, the entered groups and the last row (TvMenuFocus) — and only the next Back
     * or Left steps up a level. Synced continuously by TwoPaneSettings, so backing up to the
     * first level and leaving from there reopens at the first level, not deep inside.
     */
    var tvExpanded: Section? = null
    var tvInSecond = false
    // Snapshot state, with each entered group's depth: the Back handlers read it to let
    // only the deepest entered level answer Back, so one press steps up one level
    // instead of whichever handler happened to be registered last.
    val tvEnteredGroups = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    var tvPlaylistKey: String? = null
    var tvPlaylistEntered by mutableStateOf(false)
    var tvGuideKey: String? = null
    var tvGuideEntered by mutableStateOf(false)
    /** The AI assistant section opens its model list at once (Ask Tiviate's "Choose another model"). */
    var pickModel = false
    /** The row to focus when it shows (Settings' search, Ask Tiviate's "Open it"); see [app.tiviate.ui.components.focusIfTarget]. */
    val target = mutableStateOf<String?>(null)
}

/** Settings opens on the section named [english] (as the section list says it), with the row [tag] focused: the assistant's "Open it". */
fun settingsOpenSection(english: String, tag: String? = null) {
    Section.entries.firstOrNull { it.english == english }?.let {
        SettingsMemory.section = it
        SettingsMemory.jump = true
        // A fresh jump is not a return from a sub-screen: a stale last row would block
        // the section's autofocus and leave nothing focused.
        app.tiviate.ui.components.TvMenuFocus.lastTag = null
        SettingsMemory.target.value = tag
    }
}

/** Settings opens on the AI assistant with its model list open: the assistant's model can't be used. */
fun settingsPickModel() {
    settingsOpenSection("AI assistant")
    SettingsMemory.pickModel = true
}

/** The section a catalogue row is in. */
private fun sectionOf(info: app.tiviate.data.ai.SettingInfo) = Section.entries.firstOrNull { it.english == info.section }

/** The search's answer as rows: each opens its section with the setting focused. */
@Composable
private fun SearchResults(query: String, first: FocusRequester, onPick: (Section, String) -> Unit) {
    val results = remember(query) { searchSettings(query).filter { sectionOf(it) != null } }
    if (results.isEmpty()) Caption(tf("No setting matches \"%s\".", query.trim()))
    results.forEachIndexed { i, info ->
        val section = sectionOf(info)!!
        NavRow(
            searchLabel(info), { onPick(section, info.id) }, tag = "settings_result_$i",
            caption = listOfNotNull(section.label, info.heading?.let(::t)).joinToString(" \u203a "),
            modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
        )
    }
}

/** The search box at the top of Settings: on a TV OK opens the keyboard, on a phone a tap; the keyboard's Search goes to the first result. */
@Composable
private fun SettingsSearchField(query: String, onQuery: (String) -> Unit, results: FocusRequester) {
    val scope = rememberCoroutineScope()
    TvTextField(
        "", query, onQuery, tag = "settings_search", hint = t("Search settings"), keyboardType = KeyboardType.Text,
        pill = true, leadingIcon = Icons.Rounded.Search, clearable = true,
        onSearch = { if (query.isNotBlank()) scope.launch { app.tiviate.ui.player.focusSoon(results) } },
    )
}

/** Settings opens on API keys: the films' "free TMDB key" hint (sofiane, 11 Dec: TMDB was there but hard to find). */
fun settingsOnApiKeys() {
    SettingsMemory.section = Section.API_KEYS
    SettingsMemory.jump = true
    app.tiviate.ui.components.TvMenuFocus.lastTag = null
}

/** The open section's place in the TV settings' list, for Left from its rows (see LocalRowLeft). */
private val LocalSectionsFocus = androidx.compose.runtime.compositionLocalOf<FocusRequester?> { null }

/** TV: Left at a section's left edge returns to the section list, as Back does; null on phones. */
private val LocalSectionLeftExit = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

/** TV: a section shown behind the first level does not take focus until Right enters it. */
private val LocalSectionAutoFocus = androidx.compose.runtime.compositionLocalOf { true }

/**
 * TV: flip out of Settings to the main side menu, focus on TV — Left at the first
 * level, Right on a leaf row (the deepest level has no child level to enter).
 * Back still returns to the place last operated on; only these two keys flip.
 * The guide already under Settings is returned to, not pushed again (a second
 * Guide on the stack would Back into Settings); opened from elsewhere, it is pushed.
 */
private fun flipToMainMenuTv(nav: app.tiviate.ui.Navigator) {
    app.tiviate.ui.guide.GuideLaunch.openMenu = true
    if (Screen.Guide in nav.entries) {
        while (nav.current != Screen.Guide) nav.back()
    } else {
        nav.push(Screen.Guide)
    }
}

/** How deep a [Folded] group sits inside another one; nested groups keep their own open state. */
private val LocalFoldedDepth = androidx.compose.runtime.compositionLocalOf { 0 }

/**
 * Focus [requester], retrying until it actually takes. requestFocus() returning false
 * (target not laid out yet, a preview's not-focusable trap still up on a slow box) is not
 * an exception, so a retry loop reading isSuccess stopped after one failed try and the
 * remote stayed on the previous level — Right into a submenu appeared to do nothing.
 */
private suspend fun focusRetry(requester: FocusRequester) {
    repeat(60) {
        if (requester.tryFocus()) return
        kotlinx.coroutines.delay(16)
    }
}

/**
 * TV hidden submenu (no dropdowns): a [Folded] group never expands in place under its header.
 * While the remote rests on the header its rows register here and [SectionColumn] shows them in
 * a panel beside the same-level list as a preview (visible, not focusable); Right/OK enters the
 * panel, Left/Back returns to the header. A nested group registers one level deeper and its
 * panel covers the parent panel (the parent stays composed underneath, so Left lands back on
 * the nested header). Phones never register: their groups still fold open in place.
 */
private class TvSubmenuSlot {
    class Entry(
        val tag: String,
        val title: String,
        val depth: Int,
        val entered: Boolean,
        val autoFocus: Boolean,
        /** Bumped on every Right/OK entry, so the panel restarts at its topmost row. */
        val enterTick: Int = 0,
        val header: FocusRequester,
        val content: @Composable () -> Unit,
        val onExit: () -> Unit,
        /** Down past the last row / Up past the first: continue into the parent level's next row. */
        val onExitTo: (Int) -> Boolean = { false },
        val onInsideFocus: (Boolean) -> Unit,
    )

    var stack by mutableStateOf<List<Entry>>(emptyList())
        private set

    /** Bumped when the remote enters a group, so its panel takes the focus at its top row. */
    var enterTick by mutableStateOf(0)
        private set
    var enterTag: String? = null
        private set

    fun requestEnter(tag: String) {
        enterTag = tag
        enterTick++
    }

    /** Registers [entry] and returns the entry actually on the stack (an unchanged one is kept). */
    fun register(entry: Entry): Entry {
        val current = stack
        val existing = current.firstOrNull { it.tag == entry.tag }
        if (existing != null && existing.title == entry.title && existing.entered == entry.entered &&
            existing.autoFocus == entry.autoFocus && existing.depth == entry.depth &&
            existing.enterTick == entry.enterTick
        ) return existing
        // One entry per level: registering a shallower group drops the deeper ones above it.
        stack = current.filter { it.depth < entry.depth && it.tag != entry.tag } + entry
        return entry
    }

    /**
     * Drops [tag] and everything above it. With [entry] given, only when that exact entry is
     * still the registered one: a group recreated by a fresh column (enterGeneration) registers
     * its new entry before the old instance is disposed, and the old instance's dispose must
     * not unregister the new entry — the panel vanished for a frame and came back (flashing,
     * the About panel showing twice at two offsets in a photo of the TV).
     */
    fun unregister(tag: String, entry: Entry? = null) {
        val index = stack.indexOfFirst { it.tag == tag }
        if (index < 0) return
        if (entry != null && stack[index] !== entry) return
        stack = stack.take(index)
    }
}

/** The [TvSubmenuSlot.Entry] one [Folded] instance currently has registered, if any. */
private class TvSubmenuRegistration {
    var entry: TvSubmenuSlot.Entry? = null
}

private val LocalTvSubmenuSlot = androidx.compose.runtime.compositionLocalOf<TvSubmenuSlot?> { null }

/**
 * TV menu width from the longest label at the same level: measure every label in its real
 * type, add the row/panel padding and icons ([extra]), then clamp to [min]..[max]. Short
 * labels make a narrow frame, long labels a wider one; nothing is truncated to fit a fixed
 * width. Phones never call this (their settings are full width).
 */
@Composable
private fun menuWidthFor(
    labels: List<String>,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight,
    extra: androidx.compose.ui.unit.Dp,
    min: androidx.compose.ui.unit.Dp,
    max: androidx.compose.ui.unit.Dp,
): androidx.compose.ui.unit.Dp {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(labels, fontSize, fontWeight, extra, min, max, density) {
        // Cached across sections and re-entries too: swapping the preview used to re-measure
        // every label of the incoming section on the frame the remote rested.
        val key = MenuWidthKey(labels, fontSize, fontWeight, extra, min, max, density.density, density.fontScale)
        MenuWidthCache[key] ?: run {
            val widest = labels.maxOfOrNull { label ->
                with(density) {
                    measurer.measure(
                        androidx.compose.ui.text.AnnotatedString(label),
                        TextStyle(fontSize = fontSize, fontWeight = fontWeight),
                        maxLines = 1,
                    ).size.width.toDp()
                }
            } ?: 0.dp
            (widest + extra).coerceIn(min, max).also { width ->
                if (MenuWidthCache.size > 64) MenuWidthCache.clear()
                MenuWidthCache[key] = width
            }
        }
    }
}

private data class MenuWidthKey(
    val labels: List<String>,
    val fontSize: androidx.compose.ui.unit.TextUnit,
    val fontWeight: FontWeight,
    val extra: androidx.compose.ui.unit.Dp,
    val min: androidx.compose.ui.unit.Dp,
    val max: androidx.compose.ui.unit.Dp,
    val density: Float,
    val fontScale: Float,
)

private val MenuWidthCache = HashMap<MenuWidthKey, androidx.compose.ui.unit.Dp>()

/** The same-level (second-level) item labels of a section, for [menuWidthFor]. */
private fun sectionMenuLabels(section: Section): List<String> = when (section) {
    Section.GENERAL -> listOf(t("When Tiviate starts"), t("Connection"), t("Backup"))
    Section.PLAYLISTS -> listOf(t("Add another playlist"), t("Update all playlists"), t("Options"))
    Section.GUIDE -> listOf(t("Add a guide link"), t("Update guide now"), t("Options"))
    Section.LIVE_TRANSLATION -> listOf(t("Live translation"))
    Section.APPEARANCE -> listOf(
        t("Appearance"), t("Language"), t("Channels"), t("Groups list"), t("TV guide"), t("Screens"),
        t("Search"), t("Info bar"), t("Bottom menu size"), t("Button hide switches"),
        t("History / current channel"), t("Panel timeout (seconds)"), t("Time settings"),
    )
    Section.PLAYER -> listOf(
        t("Player"), t("Decoder"), t("Buffer size"), t("Picture and sound"),
        t("Live TV and the archive"), t("Films and series"), t("More"), t("For all channels"),
    )
    Section.RECORDING -> listOf(t("Recording settings"), t("Downloads"))
    Section.REMOTE -> listOf(t("Remote control"), t("Bottom menu"), t("Remote buttons"), t("Fixed code"))
    Section.PARENTAL -> listOf(t("Parental control"))
    Section.OTHER -> listOf(t("Backup"), t("Recent channels"))
    Section.ABOUT -> listOfNotNull(
        t("More"), t("About"), t("Updates"), if (Tokens.IsTv) null else t("Help and feedback"), t("Legal"),
        t("Profiles"), t("Sports"), t("AI assistant"), t("API keys"), t("Sync between devices"),
    )
    Section.AI -> listOf(t("AI assistant"))
    Section.SPORTS -> listOf(t("Sports"), t("Leagues"), t("Teams you follow"))
    Section.PROFILES -> listOf(t("Profiles"))
    Section.API_KEYS -> listOf(t("API keys"))
    Section.SYNC -> listOf(t("Sync between devices"))
    Section.MOVE -> listOf(t("Move to Google Play"))
}

@Composable
private fun TwoPaneSettings(video: (@Composable (Modifier) -> Unit)? = null) {
    val nav = LocalNavigator.current
    var section by remember { mutableStateOf(SettingsMemory.section) }
    // TV focus logic: only the first level is kept; the second level is hidden until the remote
    // lands on a first-level item, when that item's second level shows beside it (a preview, not
    // focusable). Moving along the first level swaps the preview. Right enters the second level
    // and the first hides; Left or Back returns a level and hides the deeper one.
    var expanded by remember { mutableStateOf(if (SettingsMemory.jump) SettingsMemory.section else if (Tokens.IsTv) SettingsMemory.tvExpanded else null) }
    var inSecond by remember { mutableStateOf(SettingsMemory.jump || (Tokens.IsTv && SettingsMemory.tvInSecond && SettingsMemory.tvExpanded != null)) }
    // No settings search box on TV or phone (removed at the viewer's request).
    // Keep the place synced: leaving for a sub-screen from deep inside returns here exactly.
    androidx.compose.runtime.SideEffect {
        if (!Tokens.IsTv) return@SideEffect
        SettingsMemory.tvExpanded = expanded
        SettingsMemory.tvInSecond = inSecond
        if (!inSecond) {
            // Back at the first level: the last operation is this level now, so a later
            // re-entry must not jump back into a row or an entered group.
            app.tiviate.ui.components.TvMenuFocus.lastTag = null
            SettingsMemory.tvEnteredGroups.clear()
            SettingsMemory.tvPlaylistEntered = false
            SettingsMemory.tvGuideEntered = false
        }
    }
    // Returning from a sub-screen: land on the last operated row, not the section's first row.
    LaunchedEffect(Unit) {
        if (inSecond && app.tiviate.ui.components.TvMenuFocus.lastTag != null) {
            repeat(60) {
                if (app.tiviate.ui.components.TvMenuFocus.focusLast()) return@LaunchedEffect
                kotlinx.coroutines.delay(16)
            }
        }
    }
    // TV remote smoothness (N1): a section's content is one tall non-lazy column, so composing
    // the preview on every Up/Down step made the first level stutter. The focus moves at once;
    // the preview follows once the remote rests (~120 ms), skipping sections only passed over.
    // Right/OK still enter the focused section immediately (below).
    // Not composition state: writing it on every first-level focus step recomposed the
    // whole two-pane layout (preview column included) per D-pad press. A flow collected
    // outside composition debounces the preview swap without invalidating anything.
    val pendingPreview = remember { kotlinx.coroutines.flow.MutableStateFlow<Section?>(null) }
    LaunchedEffect(Unit) {
        pendingPreview.collectLatest { target ->
            if (target == null || inSecond || target == expanded) return@collectLatest
            kotlinx.coroutines.delay(70)
            if (!inSecond && pendingPreview.value == target) expanded = target
        }
    }
    SettingsMemory.jump = false
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    // Focus the first level on entry and on returning from the second; not on every preview swap,
    // which the remote's own move already caused.
    LaunchedEffect(inSecond) { if (!inSecond) focusRetry(first) }
    fun returnFromSecond() {
        if (expanded !in ClassicSections) {
            // Switching section in place: the old section's last row is gone, and keeping
            // it blocked the About column's autofocus (nothing focused, arrows dead).
            app.tiviate.ui.components.TvMenuFocus.lastTag = null
            section = Section.ABOUT
            SettingsMemory.section = Section.ABOUT
            expanded = Section.ABOUT
            inSecond = true
        } else {
            app.tiviate.ui.components.TvMenuFocus.lastTag = null
            // The first level's focus requester sits on the selected section's row, and
            // `section` can lag `expanded` (preview swaps only move the preview), so sync
            // it first: Left/Back from the second level's topmost row lands back on the
            // corresponding first-level item (e.g. General), not a stale one.
            expanded?.let { section = it; SettingsMemory.section = it }
            inSecond = false
            scope.launch { focusRetry(first) }
        }
    }
    // Back steps up exactly one entered level: an entered group handles it first (its own
    // BackHandler), then the second level returns to the first, then the first leaves
    // Settings. The second level merely previewed beside the first is not an entered
    // level, so Back there must not spend a press just hiding the preview.
    androidx.activity.compose.BackHandler(
        enabled = !inSecond || (SettingsMemory.tvEnteredGroups.isEmpty() &&
            !SettingsMemory.tvPlaylistEntered && !SettingsMemory.tvGuideEntered),
    ) {
        if (inSecond) returnFromSecond() else nav.back()
    }

    @Composable
    fun Panel(title: String, width: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, titleSize: androidx.compose.ui.unit.TextUnit = 14.sp, showTitle: Boolean = true, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
        Column(
            modifier.width(width).fillMaxHeight().padding(start = 3.dp, top = 6.dp, end = 6.dp, bottom = 6.dp)
                .background(if (Tokens.IsTv) Tokens.PanelSlate else Color(0xFF24262B), RoundedCornerShape(12.dp)).padding(vertical = 4.dp),
            content = {
                // The second-level panel shows no title: the first level on the left already
                // names the section, and the space goes to the list.
                if (showTitle) Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = titleSize, fontWeight = FontWeight.Bold))
                }
                content()
            },
        )
    }

    // First level is a comfortable ~140 dp (not shrunk to its shortest label); the second
    // level takes the rest so first + second reach ~50% of a 960 dp TV screen (480 dp).
    val firstLabels = remember(app.tiviate.ui.I18n.current) { ClassicSections.map { it.label } + t("Settings") }
    val firstWidth = menuWidthFor(
        firstLabels,
        fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        // Longest first-level label ("即時翻譯") must show in full, never ellipsised.
        extra = 56.dp, min = 140.dp, max = 320.dp,
    )
    val openSection = expanded
    val secondWidth = if (openSection == null) 0.dp else {
        // Entered, the section panel alone takes the ~50%: its same-level list sits beside the
        // focused item's hidden submenu panel, like Playlists/EPG. Previewing from the first
        // level, first + second together stay ~50% and only the same-level list shows.
        val wide = inSecond
        val secondLabels = remember(openSection, app.tiviate.ui.I18n.current) { sectionMenuLabels(openSection) + openSection.label }
        val measured = menuWidthFor(
            secondLabels,
            fontSize = 16.sp, fontWeight = FontWeight.Bold,
            // Panel/row padding + expand icon; the minimum keeps third-level rows (label +
            // switch) comfortable inside the same frame, long rows wrap instead of truncating.
            extra = 72.dp, min = if (wide) 480.dp else 320.dp, max = 480.dp,
        )
        if (wide) measured else 480.dp - firstWidth
    }

    val inputModeManager = androidx.compose.ui.platform.LocalInputModeManager.current
    Row(Modifier.fillMaxSize().testTag("settings_screen")) {
        // Left: the picture (or guide behind) stays, full height, like the classic right-panel menu.
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (video != null) video.invoke(Modifier.fillMaxSize())
        }
        if (!inSecond) {
            Panel(
                t("Settings"),
                firstWidth,
                titleSize = 17.sp,
                modifier = Modifier.onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) false
                    else when (e.key) {
                        // After Left/Back hid the preview, expanded and pending are both null
                        // and no new focus event fires on the row the remote still sits on, so
                        // Right was dead until the remote moved away and back. The focused
                        // section is the one onFocusSection last recorded.
                        Key.DirectionRight -> {
                            val target = pendingPreview.value ?: expanded
                                ?: SettingsMemory.section.takeIf { it in ClassicSections }
                            if (target != null) { app.tiviate.ui.components.TvMenuFocus.lastTag = null; expanded = target; section = target; SettingsMemory.section = target; pendingPreview.value = null; inSecond = true; true } else false
                        }
                        // TV first level: Left flips to the main side menu, focus on TV
                        // (Back still leaves Settings to the item last operated on).
                        // The preview beside the first level is not an entered level, so
                        // hiding it first was an extra dead press before anything moved.
                        Key.DirectionLeft -> if (Tokens.IsTv) { flipToMainMenuTv(nav); true }
                            else if (expanded != null || pendingPreview.value != null) { pendingPreview.value = null; expanded = null; true } else false
                        else -> false
                    }
                },
            ) {
                SectionList(
                    // The open section is the corresponding first-level item; `section`
                    // alone can lag behind preview swaps.
                    selectedSection = expanded ?: section,
                    first = first,
                    modifier = Modifier.weight(1f),
                    spacing = 0.dp,
                    onFocusSection = { picked ->
                        // The remote landing on a first-level item shows its second level beside it
                        // (after the short rest above, so passing over a section composes nothing).
                        if (!inSecond) {
                            // No composition state written per focus step (see pendingPreview):
                            // `section` only moves on enter/pick, so the preview column and
                            // the first-level list do not recompose while the remote travels.
                            SettingsMemory.section = picked
                            pendingPreview.value = picked
                        }
                    },
                    onEnterSection = { picked ->
                        app.tiviate.ui.components.TvMenuFocus.lastTag = null
                        section = picked
                        SettingsMemory.section = picked
                        pendingPreview.value = null
                        expanded = picked
                        inSecond = true
                    },
                ) { picked ->
                    section = picked
                    SettingsMemory.section = picked
                    pendingPreview.value = null
                    expanded = picked
                    // OK on the remote only previews the section (Right enters it); a tap has
                    // no Right, so a tap enters the second level at its topmost row, as the
                    // folded-group and playlist headers already do on a tap.
                    inSecond = inputModeManager.inputMode == androidx.compose.ui.input.InputMode.Touch
                }
            }
        }
        expanded?.let { open ->
            Panel(open.label, secondWidth, titleSize = 16.5.sp, showTitle = false) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 2.dp)
                        .then(if (inSecond) Modifier else Modifier.focusProperties { canFocus = false }),
                ) {
                    // Left from a section's rows returns to the first level, as Back does.
                    androidx.compose.runtime.CompositionLocalProvider(
                        app.tiviate.ui.components.LocalSettingsMenuLevel provides 2,
                        LocalSectionsFocus provides null,
                        LocalSectionLeftExit provides { returnFromSecond() },
                        LocalSectionAutoFocus provides inSecond,
                    ) {
                        // A fresh section starts with every folded group hidden.
                        androidx.compose.runtime.key(open) { SectionContent(open) {
                            // About → More → a section: same in-place switch, same stale
                            // last row blocking the new section's autofocus.
                            app.tiviate.ui.components.TvMenuFocus.lastTag = null
                            section = it
                            SettingsMemory.section = it
                            expanded = it
                            inSecond = true
                        } }
                    }
                }
            }
        }
    }
}

/** Page titles in Settings (design A): big and bold, like the welcome screen's. */
private val BigTitle = TextStyle(color = Tokens.Text, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp)

/**
 * Phones: what a section's scroll starts with (its big title, so the title scrolls away with the rows instead of
 * standing above them), set by [PhoneSettings] and read by [SectionColumn].
 */
private val LocalSectionTop = androidx.compose.runtime.compositionLocalOf<(@Composable () -> Unit)?> { null }


/**
 * Phones: the sections as tiles; a tap opens one full width, Back (or the edge swipe) returns. The big title scrolls
 * with the page; on a section a small bar keeps Back in reach and takes the section's name once the big title has gone
 * under it (a fixed header took a fifth of the screen and cut the rows off flat below it).
 */
@Composable
private fun PhoneSettings() {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SettingsMemory.section.takeIf { SettingsMemory.jump } ?: SettingsMemory.phoneOpen) }
    SettingsMemory.jump = false
    androidx.compose.runtime.SideEffect { SettingsMemory.phoneOpen = open }
    androidx.activity.compose.BackHandler(enabled = open != null) { open = null }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val firstResult = remember { FocusRequester() }
    androidx.activity.compose.BackHandler(enabled = open == null && query.isNotEmpty()) { query = "" }
    val s = open
    var barBottom by remember { mutableStateOf(0f) }
    var titleGone by remember(s) { mutableStateOf(false) }
    val bigTitle = @Composable { text: String ->
        Text(
            text, style = BigTitle.copy(fontSize = 34.sp, lineHeight = 38.sp),
            modifier = Modifier.padding(start = 4.dp, top = if (s == null) 12.dp else 4.dp, bottom = 10.dp)
                .onGloballyPositioned { titleGone = it.positionInRoot().y + it.size.height < barBottom },
        )
    }
    Column(Modifier.fillMaxSize().testTag("settings_screen")) {
    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
        if (s == null) {
            // Remembered for the wide layout too, so turning the phone sideways keeps this section open.
            SectionTiles(
                Modifier.weight(1f),
                header = { bigTitle(t("Settings")); SettingsSearchField(query, { query = it }, firstResult) },
                results = if (query.isBlank()) null else { {
                    SearchResults(query, firstResult) { section, tag -> SettingsMemory.section = section; SettingsMemory.target.value = tag; query = ""; open = section }
                } },
            ) { open = it; SettingsMemory.section = it }
        } else {
            val shown by androidx.compose.animation.core.animateFloatAsState(if (titleGone) 1f else 0f, label = "bar title")
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp)
                    .onGloballyPositioned { barBottom = it.positionInRoot().y + it.size.height }
                    // A thin line under the bar once the rows go under it.
                    .drawBehind { if (shown > 0f) drawLine(Tokens.Outline.copy(alpha = shown), Offset(0f, size.height + 6.dp.toPx()), Offset(size.width, size.height + 6.dp.toPx()), 1.dp.toPx()) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                FocusSurface(onClick = { open = null }, container = Tokens.Surface, shape = CircleShape, scale = 1f, modifier = Modifier.size(44.dp).testTag("settings_back")) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = t("Back"), tint = Tokens.Text, modifier = Modifier.size(22.dp))
                    }
                }
                Text(
                    s.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.graphicsLayer { alpha = shown },
                    style = TextStyle(color = Tokens.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalSectionTop provides { bigTitle(s.label) }) { SectionContent(s) }
            }
        }
    }
        // The tabs stay at the foot (owner, 15 Dec); out of the way while the keyboard is up (API keys, the guide's links).
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        if (!androidx.compose.foundation.layout.WindowInsets.isImeVisible) app.tiviate.ui.phone.PhoneBottomBar(app.tiviate.ui.phone.PhoneTab.SETTINGS)
    }
}

/** The sections; the list scrolls, so on a short screen (a TV, larger text) the last ones come into view too. */
@Composable
private fun SectionList(selectedSection: Section?, first: FocusRequester, modifier: Modifier, spacing: androidx.compose.ui.unit.Dp, expandedSection: Section? = null, expandedContent: (@Composable (Section) -> Unit)? = null, onFocusSection: (Section) -> Unit = {}, onEnterSection: (Section) -> Unit = {}, onPick: (Section) -> Unit) {
    // First level: Up/Down walk the sections row by row and wrap (see TvRowChain).
    val chain = remember { TvRowChain() }
    Column(
        modifier
            .tvRowChainKeys(chain)
            // Back from a section's settings, focus returns to that section, not the one beside the row it left (Reddit,
            // Cool_Preference4053, 7 Dec 2026: Left from General's settings landed on Profiles).
            .then(if (selectedSection == null) Modifier else Modifier.focusProperties { onEnter = { first.requestFocus() } }.focusGroup())
            // TV: at the list's edges the arrows stay here instead of escaping behind the panel.
            .tvCycleFocus()
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
            // Inside the scroll: room for the focused row's zoom and ring, which the scroll's clip would cut flat (and for the gesture bar).
            .padding(horizontal = 5.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalTvRowChain provides chain) {
        Column(Modifier.fillMaxWidth().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239), RoundedCornerShape(13.dp)).padding(vertical = 4.dp)) {
            MoveBanner(compact = true, selected = selectedSection == Section.MOVE) { onPick(Section.MOVE) }
            ClassicSections.forEachIndexed { i, s ->
                val selected = s == selectedSection
                FocusSurface(
                    onClick = { onPick(s) },
                    // Focus lands on the section in use, so re-entering Settings keeps the viewer's place.
                    modifier = (if (s == selectedSection || (selectedSection == null && i == 0)) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (Tokens.IsTv && it.isFocused) onFocusSection(s) }
                        .onPreviewKeyEvent { e ->
                            // TV: Right enters the focused section's second level; focus alone shows it.
                            if (Tokens.IsTv && e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { onEnterSection(s); true } else false
                        }
                        .fillMaxWidth().testTag(s.tag),
                    container = Color.Transparent,
                    focusedContainer = if (Tokens.IsTv) Tokens.PanelFocus else Color(0xFF454854),
                    shape = RoundedCornerShape(9.dp),
                    scale = 1f,
                    focusedBorderColor = Color.Transparent,
                ) {
                    Row(Modifier.padding(horizontal = if (Tokens.IsTv) 10.dp else 14.dp, vertical = if (Tokens.IsTv) 10.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = if (Tokens.IsTv) 17.sp else Tokens.BodySize, lineHeight = if (Tokens.IsTv) 21.sp else Tokens.BodySize * 1.25f, fontWeight = if (Tokens.IsTv) FontWeight.SemiBold else FontWeight.Normal))
                    }
                }
            }
        }
        }
    }
}

/**
 * GitHub build, where Google Play is: "Move to TVphile on Google Play" above the sections, so it is the first thing
 * Settings shows (owner, 29 Dec 2026); it opens its own page ([Section.MOVE]). Nothing elsewhere.
 */
@Composable
private fun MoveBanner(compact: Boolean, selected: Boolean, onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shown = remember { app.tiviate.data.backup.AppMove.newPackage != null && app.tiviate.data.backup.AppMove.storeAvailable(context) }
    if (!shown) return
    FocusSurface(
        onClick = onClick, modifier = Modifier.fillMaxWidth().testTag("settings_move_banner"),
        container = if (selected) Tokens.Selected else Tokens.Cyan.copy(alpha = 0.14f).compositeOver(Tokens.Surface),
        shape = if (compact) Tokens.PillShape else RoundedCornerShape(22.dp), scale = if (compact) 1.02f else 1f,
    ) {
        Row(
            Modifier.padding(horizontal = if (compact) 6.dp else 14.dp, vertical = if (compact) 6.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionBadge(Section.MOVE, lit = true, size = if (compact) 28.dp else 36.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // The TV's section list is narrow: the section's short name there.
                Text(if (compact) Section.MOVE.label else t("Move to TVphile on Google Play"), maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = if (compact) Tokens.BodySize else 15.5.sp, fontWeight = FontWeight.Bold))
                if (!compact) Text(t("Install it, then move everything with one button"), style = TextStyle(color = Tokens.TextSecondary, fontSize = 12.sp))
            }
        }
    }
}

/** A section's icon in a tonal badge; the open (or lit) section's badge is a filled circle. */
@Composable
private fun SectionBadge(s: Section, lit: Boolean, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size).background(
            if (lit) Tokens.Cyan else Tokens.Cyan.copy(alpha = 0.16f).compositeOver(Tokens.Surface),
            if (lit) CircleShape else RoundedCornerShape(size / 3),
        ),
        contentAlignment = Alignment.Center,
    ) { Icon(s.icon, contentDescription = null, tint = if (lit) Tokens.Background else Tokens.Cyan, modifier = Modifier.size(size * 0.56f)) }
}

/** Phones (design B): the sections as tiles, two a row, each with its current value or what it holds. */
@Composable
private fun SectionTiles(modifier: Modifier, header: @Composable () -> Unit = {}, results: (@Composable () -> Unit)? = null, onPick: (Section) -> Unit) {
    val graph = LocalGraph.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    Column(modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        header()
        // Searching: the matching settings in place of the tiles (the box above keeps the keyboard).
        if (results == null) MoveBanner(compact = false, selected = false) { onPick(Section.MOVE) }
        if (results != null) results() else Section.listed.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { s ->
                    FocusSurface(onClick = { onPick(s) }, modifier = Modifier.weight(1f).height(104.dp).testTag(s.tag), shape = RoundedCornerShape(22.dp), scale = 1f) {
                        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            SectionBadge(s, lit = s == Section.GENERAL, size = 36.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold))
                                sectionSummary(s, settings)?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.TextSecondary, fontSize = 12.sp)) }
                            }
                        }
                    }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

/** A tile's second line: the section's current value where one says it all, else what it holds (texts already translated). */
private fun sectionSummary(s: Section, settings: AppSettings): String? = when (s) {
    Section.GENERAL -> settings.language?.let { tag -> app.tiviate.ui.I18n.LANGUAGES.firstOrNull { it.first == tag }?.second } ?: t("TV's language")
    Section.GUIDE -> t("TV guide sources")
    Section.SPORTS -> if (settings.showSports) t("On") else t("Off")
    Section.APPEARANCE -> settings.accent.label
    Section.PLAYER -> settings.bufferPreset.label
    Section.PROFILES -> if (settings.profiles) t("On") else t("Off")
    Section.SYNC -> t("Sync between devices")
    Section.AI -> if (settings.aiService == app.tiviate.data.ai.AiService.OFF) t("Off") else settings.aiService.label
    Section.LIVE_TRANSLATION -> if (settings.aiLiveSubtitles) t("On") else t("Off")
    Section.OTHER -> t("Recent channels")
    Section.ABOUT -> BuildConfig.VERSION_NAME
    else -> null
}

@Composable
private fun SectionContent(section: Section, onOpenSection: (Section) -> Unit = {}) {
            when (section) {
                Section.GENERAL -> GeneralSection()
                Section.AI -> AiSection()
                Section.PLAYLISTS -> PlaylistsSection()
                Section.GUIDE -> GuideSection()
                Section.LIVE_TRANSLATION -> LiveTranslationSection()
                Section.SPORTS -> SportsSection()
                Section.APPEARANCE -> AppearanceSection()
                Section.PLAYER -> PlayerSection()
                Section.REMOTE -> RemoteSection()
                Section.RECORDING -> RecordingSection()
                Section.PARENTAL -> ParentalSection()
                Section.PROFILES -> ProfilesSection()
                Section.API_KEYS -> ApiKeysSection()
                Section.SYNC -> SyncSection()
                Section.OTHER -> OtherSection()
                Section.ABOUT -> AboutSection(onOpenSection)
                Section.MOVE -> SectionColumn { MoveToPlayRows() }
            }
}

/**
 * Household profiles (off by default): each person's own favourites, recent channels, Continue watching, My list and
 * teams; a kids profile sees only the groups chosen for it, and leaving it needs the PIN.
 */
@Composable
private fun ProfilesSection() {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    val profiles by graph.profiles.observe().collectAsStateWithLifecycle(emptyList())
    var naming by remember { mutableStateOf<Boolean?>(null) } // a new profile: true = for kids
    var acting by remember { mutableStateOf<app.tiviate.data.db.ProfileEntity?>(null) }
    var renaming by remember { mutableStateOf<app.tiviate.data.db.ProfileEntity?>(null) }
    var choosing by remember { mutableStateOf<app.tiviate.data.db.ProfileEntity?>(null) }
    // The PIN first (switching to a profile that asks for it, or no longer asking): then [pinThen].
    var pinThen by remember { mutableStateOf<(() -> Unit)?>(null) }
    pinThen?.let { then ->
        PinDialog(t("Enter the PIN"), onPin = { pin -> app.tiviate.data.Parental.matches(settings, pin).also { if (it) { pinThen = null; then() } } }, onCancel = { pinThen = null })
        return
    }
    SectionColumn {
        SettingsGroup(t("Profiles"), "setting_profiles_group", phoneHeading = false) {
        ToggleRow(t("Profiles"), settings.profiles, {
            scope.launch { if (settings.profiles) graph.profiles.disable() else graph.profiles.enable(t("Me")) }
        }, tag = "setting_profiles", caption = t("Everyone who watches gets their own favourites, recent channels, Continue watching, My list and teams; Tiviate asks who's watching when it starts. A kids profile shows only the groups you choose, and leaving it needs the PIN."))
        if (settings.profiles) {
            profiles.forEach { p ->
                val pinned = settings.pinHash != null && p.id.toString() in settings.lockedProfiles
                val note = listOfNotNull(t("Kids").takeIf { p.kids }, t("PIN").takeIf { pinned }, t("Watching").takeIf { p.id == settings.activeProfileId }).joinToString(" · ")
                ValueRow(p.name, note, "setting_profile_${p.id}") { acting = p }
            }
            NavRow(t("Add profile"), { naming = false }, tag = "setting_add_profile")
            NavRow(t("Add kids profile"), {
                if (settings.pinHash == null) android.widget.Toast.makeText(context, t("Set a PIN first: Settings → Parental control"), android.widget.Toast.LENGTH_LONG).show()
                else naming = true
            }, tag = "setting_add_kids_profile")
        }
        }
    }
    naming?.let { kids ->
        app.tiviate.ui.organise.TextInputDialog(if (kids) t("Add kids profile") else t("Add profile"), t("Name"), "", onSave = { name ->
            naming = null
            scope.launch {
                val id = graph.profiles.add(name.trim().ifEmpty { t("Profile") }, kids, emptySet())
                if (kids) choosing = graph.db.profiles().get(id)
            }
        }, onCancel = { naming = null }, tag = "profile_name_dialog")
    }
    renaming?.let { p ->
        app.tiviate.ui.organise.TextInputDialog(t("Rename profile"), t("Name"), p.name, onSave = { name ->
            renaming = null
            scope.launch { graph.profiles.rename(p.id, name.trim().ifEmpty { p.name }) }
        }, onCancel = { renaming = null }, tag = "profile_name_dialog")
    }
    acting?.let { p ->
        val watching = p.id == settings.activeProfileId
        app.tiviate.ui.player.ChoiceDialog(
            p.name,
            buildList {
                if (!watching) add(app.tiviate.ui.player.Choice(t("Watch as this profile"), false) {
                    acting = null
                    val switch = { graph.appScope.launch { app.tiviate.ui.profiles.switchProfile(graph, p) }; Unit }
                    val active = profiles.firstOrNull { it.id == settings.activeProfileId }
                    if (app.tiviate.data.Profiles.needsPin(settings, active, p)) pinThen = switch else switch()
                })
                // A grown-up profile that asks for the PIN before anyone switches to it.
                if (!p.kids) {
                    val pinned = p.id.toString() in settings.lockedProfiles
                    add(app.tiviate.ui.player.Choice(if (pinned) t("Remove the PIN") else t("Ask for the PIN"), false) {
                        acting = null
                        val change = { scope.launch { graph.settings.update { it.copy(lockedProfiles = if (pinned) it.lockedProfiles - p.id.toString() else it.lockedProfiles + p.id.toString()) } }; Unit }
                        when {
                            settings.pinHash == null -> android.widget.Toast.makeText(context, t("Set a PIN first: Settings → Parental control"), android.widget.Toast.LENGTH_LONG).show()
                            pinned -> pinThen = change
                            else -> change()
                        }
                    })
                }
                add(app.tiviate.ui.player.Choice(t("Rename"), false) { acting = null; renaming = p })
                if (p.kids) add(app.tiviate.ui.player.Choice(t("Choose groups"), false) { acting = null; choosing = p })
                if (!watching) add(app.tiviate.ui.player.Choice(t("Delete"), false) { acting = null; scope.launch { graph.profiles.delete(p.id) } })
            },
            tag = "profile_menu", onDismiss = { acting = null }, backToDismiss = true,
        )
    }
    choosing?.let { p -> KidsGroupsDialog(p, onDone = { choosing = null }) }
}

/** One country's groups: live TV's, and those of Movies and Series (films came back from every country). */
private data class CountryGroups(
    val live: List<String> = emptyList(), val liveShown: Boolean = false,
    val movies: List<String?> = emptyList(), val moviesShown: Boolean = false,
    val series: List<String?> = emptyList(), val seriesShown: Boolean = false,
) {
    val size get() = live.size + movies.size + series.size
    val shown get() = liveShown || moviesShown || seriesShown
}

private suspend fun countryGroups(graph: app.tiviate.AppGraph, playlistId: Long): Map<String, CountryGroups> {
    val out = HashMap<String, CountryGroups>()
    fun country(name: String?) = name?.let(app.tiviate.core.match.GroupCountry::of)
    for (g in graph.channels.allGroups(playlistId).first()) {
        val c = country(g.name) ?: continue
        val e = out[c] ?: CountryGroups()
        out[c] = e.copy(live = e.live + g.name, liveShown = e.liveShown || !g.hidden)
    }
    for (g in graph.library.groups(playlistId, series = false).first()) {
        val c = country(g.name) ?: continue
        val e = out[c] ?: CountryGroups()
        out[c] = e.copy(movies = e.movies + g.name, moviesShown = e.moviesShown || !g.hidden)
    }
    for (g in graph.library.groups(playlistId, series = true).first()) {
        val c = country(g.name) ?: continue
        val e = out[c] ?: CountryGroups()
        out[c] = e.copy(series = e.series + g.name, seriesShown = e.seriesShown || !g.hidden)
    }
    return out
}

/**
 * Choose countries: the groups of the countries left out are hidden (and shown again when picked), in live TV, Movies
 * and Series; groups with no country stay. Closing the list (Back, a tap above it) keeps the choice as Done does.
 */
@Composable
private fun CountriesDialog(playlistId: Long, countries: Map<String, CountryGroups>, onDone: () -> Unit, onFinishReady: ((() -> Unit)?) -> Unit = {}) {
    val graph = LocalGraph.current
    val initial = remember(countries) { countries.filterValues { it.shown }.keys }
    var picked by remember(countries) { mutableStateOf(initial) }
    fun finish() {
        val choice = picked
        if (choice != initial) graph.appScope.launch {
            countries.forEach { (country, g) ->
                val hidden = country !in choice
                graph.channels.setGroupsHidden(playlistId, g.live, hidden)
                if (g.movies.isNotEmpty()) graph.library.setGroupsHidden(playlistId, false, g.movies, hidden)
                if (g.series.isNotEmpty()) graph.library.setGroupsHidden(playlistId, true, g.series, hidden)
            }
        }
        onDone()
    }
    // The Dialog window's own Back/dismiss must save like Done, not discard the ticks.
    androidx.compose.runtime.SideEffect { onFinishReady(::finish) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onFinishReady(null) } }
    app.tiviate.ui.player.ChoiceDialog(
        t("Choose countries"),
        listOf(app.tiviate.ui.player.Choice(tf("Done (%d chosen)", picked.size), false) { finish() }) + countries.keys.sorted().map { c ->
            app.tiviate.ui.player.Choice(tf("%s · %d groups", c, countries.getValue(c).size), c in picked) { picked = if (c in picked) picked - c else picked + c }
        },
        message = t("The groups of the countries you leave out are hidden. Groups without a country stay as they are."),
        tag = "countries_dialog", onDismiss = ::finish, backToDismiss = true,
    )
}

/** A kids profile's groups, from every playlist that is on: OK adds or removes one, Done keeps them. */
@Composable
private fun KidsGroupsDialog(profile: app.tiviate.data.db.ProfileEntity, onDone: () -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var picked by remember(profile.id) { mutableStateOf(app.tiviate.data.Profiles.decode(profile.allowed)) }
    val groups by produceState(emptyList<Pair<String, String>>()) {
        val playlists = graph.playlists.playlists.first().filter { it.enabled }
        value = playlists.flatMap { pl ->
            graph.db.profiles().groups(pl.id).map { g -> app.tiviate.data.Profiles.groupKey(pl.id, g) to if (playlists.size > 1) "${pl.name} · $g" else g }
        }
    }
    app.tiviate.ui.player.ChoiceDialog(
        tf("Groups for %s", profile.name),
        listOf(app.tiviate.ui.player.Choice(tf("Done (%d chosen)", picked.size), false) {
            scope.launch { graph.profiles.setAllowed(profile.id, picked); onDone() }
        }) + groups.map { (key, label) ->
            app.tiviate.ui.player.Choice(label, key in picked) { picked = if (key in picked) picked - key else picked + key }
        },
        empty = t("Loading channels…"), tag = "kids_groups", onDismiss = onDone, backToDismiss = true,
    )
}

/**
 * The viewer's own free keys for Movies & Series extras: TMDB, OMDb, OpenSubtitles. Saved as typed, shown as dots,
 * checked with a request that costs nothing; a guide says how to get each one.
 */
/**
 * The AI assistant (owner, 21 Dec 2026): which service, the viewer's own key, the model, and whether it may change
 * settings. The key stays on this device (not in backups or sync); it costs the viewer money if it leaks.
 */
@Composable
private fun AiSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val nav = LocalNavigator.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    val service = settings.aiService
    var key by remember(settings.aiKey) { mutableStateOf(settings.aiKey.orEmpty()) }
    var address by remember(service, settings.aiAddress) { mutableStateOf(settings.aiAddress ?: service.address.orEmpty()) }
    var pickingService by remember { mutableStateOf(false) }
    var models by remember(service) { mutableStateOf<List<String>?>(null) }
    var pickingModel by remember { mutableStateOf(false) }
    // GitHub #192 (trmdi): OpenRouter lists hundreds of models; words typed here ("free", "deepseek") narrow the list.
    var modelFilter by remember(service) { mutableStateOf("") }
    var status by remember(service) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var checking by remember { mutableStateOf(false) }
    var pendingServerCodeFor by remember { mutableStateOf<String?>(null) } // "mcp" or "skill"
    val mcpState by graph.mcp.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(settings.mcpEnabled, settings.skillServerEnabled, settings.phoneFixedCode) { graph.mcp.sync(settings) }
    androidx.activity.compose.BackHandler(enabled = pickingService || pickingModel) { pickingService = false; pickingModel = false }

    suspend fun save() = graph.settings.update { s ->
        s.copy(aiKey = key.trim().ifEmpty { null }, aiAddress = address.trim().takeIf { it.isNotEmpty() && it != service.address })
    }
    // The key and address saved, then the service's model list: it proves the key works and gives the choices.
    suspend fun check(): List<String>? {
        checking = true
        try {
        save()
        val s = graph.settings.settings.first()
        val where = s.aiAddress ?: service.address.orEmpty()
        val found = try {
            if (service.isClaude) app.tiviate.data.ai.ClaudeChat.models(graph.http, s.aiKey.orEmpty(), where)
            else app.tiviate.data.ai.OpenAiChat.models(graph.http, s.aiKey, where)
        } catch (e: app.tiviate.data.ai.AiException) {
            status = aiProblem(e) to false
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            checking = false
            throw e
        } catch (e: Exception) {
            // Never a crash from what the viewer typed or what a service answered (reports 307, 308, 313).
            status = aiProblem(app.tiviate.data.ai.AiException(app.tiviate.data.ai.AiException.Kind.OTHER, e.message ?: e.javaClass.simpleName)) to false
            null
        }
        if (found != null) status = tf("The key works: %d models.", found.size) to true
        return found
        } finally {
            // A failure while saving left "Checking…" up for good and the button dead.
            checking = false
        }
    }
    LaunchedEffect(Unit) {
        if (!SettingsMemory.pickModel) return@LaunchedEffect
        SettingsMemory.pickModel = false
        check()?.let { models = it; pickingModel = true }
    }

    SectionColumn {
        SettingsGroup(t("AI assistant"), "setting_ai_group", phoneHeading = false) {
        Caption(t("Ask Tiviate in your own words: play a channel, find what's on, record, change a setting, or ask how something works and why a channel won't play. It uses your own AI key, so each question costs a little on that AI account."))
        ValueRow(t("AI service"), service.label, "setting_ai_service") { pickingService = true }
        // GitHub #200 (trmdi): the buttons go, the key and its other uses (subtitles) stay. Also without a service chosen.
        ToggleRow(
            t("Show Ask Tiviate"), settings.assistantShown,
            { scope.launch { graph.settings.update { it.copy(assistantShown = !it.assistantShown) } } },
            tag = "setting_assistant_shown", caption = t("Off hides its buttons in the side menu, the options, Search and the phone's bar. Your key stays."),
        )
        if (service != app.tiviate.data.ai.AiService.OFF) {
            TvTextField(
                t("Key"), key, { key = it },
                Modifier.fillMaxWidth(), tag = "ai_key", password = true, keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
            )
            service.keyPage?.let { Caption(tf("Get a key at %s", it)) }
            // Long keys are easier to paste on a phone.
            if (LocalFormFactor.current == FormFactor.TV) {
                app.tiviate.ui.components.PhonePanel(app.tiviate.data.PhoneLink.Form.KEYS, { f ->
                    graph.settings.update { it.withPhoneKeys(f) }
                f["ai"]?.trim()?.ifEmpty { null }?.let { v -> key = v; check() }
                }, Modifier.fillMaxWidth())
            }
            if (!service.isClaude || settings.aiAddress != null) {
                TvTextField(t("Service address"), address, { address = it }, Modifier.fillMaxWidth(), tag = "ai_address", hint = service.address ?: "http://…/v1")
            }
            if (service == app.tiviate.data.ai.AiService.OPENROUTER || (models?.size ?: 0) > 12) {
                TvTextField(
                    t("Filter models"), modelFilter, { modelFilter = it }, Modifier.fillMaxWidth(), tag = "ai_model_filter",
                    hint = "free, deepseek…", keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
                )
            }
            ValueRow(t("Model"), settings.aiModel ?: service.defaultModel ?: t("Choose one"), "setting_ai_model") {
                scope.launch {
                    val list = models ?: if (service.isClaude && settings.aiKey.isNullOrBlank()) app.tiviate.data.ai.AiService.CLAUDE_MODELS else check()
                    models = list
                    if (list != null) pickingModel = true
                }
            }
            ActionButton(if (checking) t("Checking…") else t("Save and check"), { if (!checking) scope.launch { models = check() } }, primary = true, tag = "ai_check")
            status?.let { (text, ok) -> InfoRow(text, color = if (ok) Tokens.Cyan else Tokens.Danger) }
            ToggleRow(
                t("Let the assistant change settings"), settings.aiChangesSettings,
                { scope.launch { graph.settings.update { it.copy(aiChangesSettings = !it.aiChangesSettings) } } },
                tag = "setting_ai_changes", caption = t("Each change shows Undo. Off: it only says where a setting is."),
            )
            NavRow(t("Talk to Tiviate now"), { scope.launch { save(); nav.push(Screen.Assistant) } }, tag = "setting_ai_open")
            Caption(t("What goes to the AI service: your questions, and the names of the channels, programmes, films and settings Tiviate looks up to answer them. Never your logins, playlist links or PIN. The key stays on this device and isn't in backups."))
        }
        // Optional local MCP & Skill (REST API) server (GitHub #140): works without an in-app AI key; both require a fixed code (6+ digits).
        Heading(t("Local AI server"))
        ToggleRow(
            t("MCP server"), settings.mcpEnabled,
            {
                if (!settings.mcpEnabled) {
                    val code = settings.phoneFixedCode
                    if (code.isNullOrBlank() || code.length < PhoneLink.MIN_FIXED_CODE) {
                        Toast.makeText(context, t("Set a fixed code first (at least 6 digits)."), Toast.LENGTH_LONG).show()
                        pendingServerCodeFor = "mcp"
                    } else {
                        scope.launch { graph.settings.update { it.copy(mcpEnabled = true) } }
                    }
                } else {
                    scope.launch { graph.settings.update { it.copy(mcpEnabled = false) } }
                }
            },
            tag = "setting_mcp_enabled",
            caption = t("Lets an external AI assistant on your Wi-Fi configure and control Tiviate using your fixed code. Off by default; turn off when not needed."),
        )
        if (settings.mcpEnabled) {
            val urlText = mcpState.address?.let { tf("MCP URL: %s", it) }
                ?: mcpState.error
                ?: t("Waiting for Wi-Fi…")
            Column(
                Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(18.dp).testTag("setting_mcp_url"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(urlText, style = TextStyle(color = if (mcpState.address != null) Tokens.Cyan else Tokens.TextSecondary, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                Text(
                    t("Send your fixed code as Authorization: Bearer <code>."),
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                )
            }
        }
        ToggleRow(
            t("Skill server (REST API)"), settings.skillServerEnabled,
            {
                if (!settings.skillServerEnabled) {
                    val code = settings.phoneFixedCode
                    if (code.isNullOrBlank() || code.length < PhoneLink.MIN_FIXED_CODE) {
                        Toast.makeText(context, t("Set a fixed code first (at least 6 digits)."), Toast.LENGTH_LONG).show()
                        pendingServerCodeFor = "skill"
                    } else {
                        scope.launch { graph.settings.update { it.copy(skillServerEnabled = true) } }
                    }
                } else {
                    scope.launch { graph.settings.update { it.copy(skillServerEnabled = false) } }
                }
            },
            tag = "setting_skill_enabled",
            caption = t("Exposes all tools over REST (/api/tools) and serves SKILL.md for AI agents that use skills instead of MCP. Requires a fixed code."),
        )
        if (settings.skillServerEnabled) {
            val skillUrl = mcpState.skillAddress
            val restUrl = mcpState.restAddress
            Column(
                Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(18.dp).testTag("setting_skill_panel"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (skillUrl != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        QrImage(
                            skillUrl, 108.dp,
                            Modifier.clip(RoundedCornerShape(14.dp)).testTag("setting_skill_qr"),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(t("Skill file"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                            Text(skillUrl, modifier = Modifier.testTag("setting_skill_url"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                            restUrl?.let {
                                Text(tf("REST API: %s", it), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                            }
                        }
                    }
                    Text(
                        t("Scan the QR code or open this link to get SKILL.md for your AI agent (also in docs/SKILL.md on GitHub). Send your fixed code as Authorization: Bearer <code>."),
                        style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize, lineHeight = 19.sp),
                    )
                } else {
                    Text(mcpState.error ?: t("Waiting for Wi-Fi…"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                }
            }
        }
        }
    }
    if (pendingServerCodeFor != null) {
        val target = pendingServerCodeFor
        TextInputDialog(
            t("Fixed code"), t("Set a fixed code (6+ digits) to turn on the local AI server"), settings.phoneFixedCode.orEmpty(),
            onSave = { typed ->
                val code = typed.filter(Char::isDigit).take(PhoneLink.MAX_CODE)
                if (code.length >= PhoneLink.MIN_FIXED_CODE) {
                    pendingServerCodeFor = null
                    scope.launch {
                        graph.settings.update {
                            it.copy(
                                phoneFixedCode = code,
                                mcpEnabled = if (target == "mcp") true else it.mcpEnabled,
                                skillServerEnabled = if (target == "skill") true else it.skillServerEnabled,
                            )
                        }
                    }
                } else {
                    Toast.makeText(context, t("The code needs at least 6 digits."), Toast.LENGTH_LONG).show()
                }
            },
            onCancel = { pendingServerCodeFor = null }, tag = "mcp_fixed_code_dialog",
            keyboardType = KeyboardType.Number,
            clearable = true,
        )
    }
    if (pickingService) {
        app.tiviate.ui.player.ChoiceDialog(
            t("AI service"),
            app.tiviate.data.ai.AiService.entries.map { s ->
                app.tiviate.ui.player.Choice(s.label, s == service) {
                    pickingService = false
                    // A new service starts with its own address and default model.
                    scope.launch { graph.settings.update { it.copy(aiService = s, aiModel = null, aiAddress = null) } }
                }
            },
            tag = "ai_service_dialog", onDismiss = { pickingService = false },
        )
    }
    if (pickingModel) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Model"),
            filterModels(models.orEmpty(), modelFilter).map { m ->
                app.tiviate.ui.player.Choice(m, m == (settings.aiModel ?: service.defaultModel)) {
                    pickingModel = false
                    scope.launch { graph.settings.update { it.copy(aiModel = m) } }
                }
            },
            empty = t("No models found"), tag = "ai_model_dialog", onDismiss = { pickingModel = false },
        )
    }
}


/**
 * Live translation (owner, 26 Dec 2026): its own first-level section under
 * EPG. Sherpa-onnx on this device turns the sound into subtitles (the cloud source, which
 * depended on the AI assistant, was removed 30 Dec); translation of the recognised words
 * and of subtitle tracks uses the backend chosen here — local offline, Google free, or the
 * custom large model filled in here — never the AI assistant.
 */
@Composable
private fun LiveTranslationSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var pickingLanguage by remember { mutableStateOf(false) }
    var pickingPack by remember { mutableStateOf(false) }
    var pickingBackend by remember { mutableStateOf(false) }
    var pickingDisplay by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    var savedNote by remember { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = pickingLanguage || pickingPack || pickingBackend || pickingDisplay) { pickingLanguage = false; pickingPack = false; pickingBackend = false; pickingDisplay = false }
    SectionColumn {
        SettingsGroup(t("Live translation"), "setting_live_translation_group", phoneHeading = false) {
        // Live subtitles from the sound: on this device with sherpa-onnx only; no service
        // or key is needed for recognition, and translation uses the backend chosen below.
        Caption(t("Recognises the playing audio on this device and shows subtitles at once, translated into the chosen language. Live playback starts recognition automatically; the sound is taken from the player, so passthrough and tunnelling cannot provide it."))
        ToggleRow(
            t("Enable playback audio recognition"), settings.aiLiveSubtitles,
            {
                // Master switch, same as the player's bottom-row button (owner, 29 Dec):
                // recognition and subtitle translation move together and turning off
                // clears the overlay/in-flight work immediately.
                val turningOn = !settings.aiLiveSubtitles
                scope.launch {
                    graph.settings.update { it.copy(aiLiveSubtitles = turningOn, aiSubtitles = turningOn) }
                }
                if (!turningOn) {
                    app.tiviate.data.ai.LiveCaptions.clear()
                    graph.subtitleTranslator.clear()
                }
            },
            tag = "setting_ai_live_subtitles",
            caption = t("Turns what's said into subtitles, recognised on this device (sherpa-onnx); the sound never leaves the box."),
        )
        run {
            val pack = app.tiviate.data.ai.SherpaLanguagePack.fromCode(settings.aiLiveSubtitlePack)
            val modelState by app.tiviate.data.ai.SherpaModelManager.state.collectAsStateWithLifecycle()
            LaunchedEffect(pack) { app.tiviate.data.ai.SherpaModelManager.refresh(pack) }
            ValueRow(
                t("Recognition language"),
                t(pack.english) + " · " + (pack.downloadBytes / 1_000_000) + " MB",
                "setting_ai_live_subtitle_pack",
            ) { pickingPack = true }
            if (!app.tiviate.data.ai.SherpaRuntime.available()) {
                InfoRow(t("Local speech recognition is not in this build (no sherpa-onnx runtime)."), color = Tokens.Danger)
            }
            val state = modelState.takeIf { it.pack == pack }
            NavRow(
                when (state) {
                    is app.tiviate.data.ai.SherpaModelState.Downloading -> t("Cancel language pack download")
                    is app.tiviate.data.ai.SherpaModelState.Ready -> t("Delete language pack")
                    is app.tiviate.data.ai.SherpaModelState.ManualFound -> t("Import language pack from Download")
                    else -> t("Download language pack")
                },
                {
                    when (state) {
                        is app.tiviate.data.ai.SherpaModelState.Downloading ->
                            app.tiviate.data.ai.SherpaModelManager.cancelDownload()
                        is app.tiviate.data.ai.SherpaModelState.Ready -> {
                            app.tiviate.data.ai.SherpaModelManager.delete(pack)
                            app.tiviate.data.ai.SherpaRecognizerPool.evict(pack)
                        }
                        // Really downloads (appScope, so leaving Settings doesn't stop it);
                        // progress and the result stay on this row.
                        else -> graph.appScope.launch { app.tiviate.data.ai.SherpaModelManager.download(pack) }
                    }
                },
                tag = "setting_ai_live_subtitle_model",
                caption = when (state) {
                    is app.tiviate.data.ai.SherpaModelState.Downloading -> when {
                        state.extracting -> tf("Extracting language pack… %d%%", state.percent)
                        state.totalBytes > 0 -> tf("Downloading… %d%%", state.percent)
                        else -> tf("Downloading… %d MB", state.downloadedBytes / 1_000_000)
                    }
                    is app.tiviate.data.ai.SherpaModelState.Ready -> tf("Ready · %d MB on this device", state.installedBytes / 1_000_000)
                    is app.tiviate.data.ai.SherpaModelState.Failed -> tf("Download failed: %s", state.message)
                    is app.tiviate.data.ai.SherpaModelState.ManualFound ->
                        tf("Found %s in Download/Xivimate/models/ — import without network", pack.manualFileName)
                    else -> tf("Language pack: not downloaded (download about %d MB, or place %s in Download/Xivimate/models/ yourself)",
                        pack.downloadBytes / 1_000_000, pack.manualFileName)
                },
            )
            if (state !is app.tiviate.data.ai.SherpaModelState.Ready &&
                state !is app.tiviate.data.ai.SherpaModelState.Downloading
            ) {
                Caption(tf(
                    "Manual download: get %s from %s and put it in Download/Xivimate/models/, then come back here — it is detected on this screen and the row above imports it without network. Or scan the code with your phone to download it there first.",
                    pack.manualFileName, pack.downloadUrl(),
                ))
                QrImage(pack.downloadUrl(), 132.dp)
            }
            Caption(t("Recognised on this device; the sound never leaves the box. Only the recognised words go to the chosen translation backend."))
        }
        Heading(t("Subtitle translation"))
        // Subtitle translation: its own switch, off until turned on.
        ToggleRow(
            t("Translate subtitles"), settings.aiSubtitles,
            {
                val turningOn = !settings.aiSubtitles
                scope.launch { graph.settings.update { it.copy(aiSubtitles = turningOn) } }
                if (!turningOn) graph.subtitleTranslator.clear()
            },
            tag = "setting_ai_subtitles",
            caption = t("Subtitles that are on are translated as they appear by the chosen backend below. Subtitles sent as pictures stay as they are."),
        )
        // Discussion #175: the translation in its own colour, so the two lines are easy to tell apart.
        if (settings.aiSubtitles) ValueRow(t("Translation colour"), t(settings.aiTranslationColor.english), "setting_ai_translation_color") {
            scope.launch { graph.settings.update { it.copy(aiTranslationColor = app.tiviate.data.SubtitleColor.entries.after(it.aiTranslationColor)) } }
        }
        run {
            ValueRow(
                t("Subtitle translation language"),
                app.tiviate.ui.I18n.LANGUAGES.firstOrNull { it.first == (settings.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current) }?.second ?: (settings.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current),
                "setting_ai_subtitle_language",
            ) { pickingLanguage = true }
        }
        ValueRow(t("Translation backend"), t(settings.aiTranslationBackend.english), "setting_ai_translation_backend") { pickingBackend = true }
        Caption(t("Tencent free and Doubao free (Volcengine) need no key or sign-in; if the chosen one fails during playback, Google free takes over, then your custom large model when set."))
        Caption(t("Local offline translation first (model downloads once, about 30 MB per language, then no network); if it fails, Google free translation takes over, then your custom large model (when set). Google free needs no key but may be rate-limited. Fragments are merged into full sentences before translating, and repeated sentences come from cache."))
        if (settings.aiTranslationBackend == app.tiviate.data.ai.TranslationBackend.LOCAL_OFFLINE) {
            // The pair follows the recognition pack and the target language above; the model
            // download really runs in appScope, so leaving Settings does not stop it, and the
            // result stays on this row. Playback never downloads a model by itself.
            val targetTag = settings.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current
            val localTarget = app.tiviate.data.ai.LocalTranslation.mlKitTag(targetTag)
            val localSource = app.tiviate.data.ai.LocalTranslation.settingsSourceTag(settings.aiLiveSubtitlePack, targetTag)
            if (localSource == null || localTarget == null) {
                Caption(t("Local offline translation does not support Cantonese recognition yet; choose another recognition language or backend."))
            } else {
                val localState by app.tiviate.data.ai.LocalTranslation.state.collectAsStateWithLifecycle()
                LaunchedEffect(localSource, localTarget) {
                    app.tiviate.data.ai.LocalTranslation.refresh(localSource, localTarget)
                }
                val state = localState?.takeIf { it.source == localSource && it.target == localTarget }
                NavRow(
                    when (state) {
                        is app.tiviate.data.ai.LocalTranslation.ModelState.Downloading -> t("Downloading local translation model…")
                        is app.tiviate.data.ai.LocalTranslation.ModelState.Ready -> t("Delete local translation model")
                        else -> t("Download local translation model")
                    },
                    {
                        when (state) {
                            is app.tiviate.data.ai.LocalTranslation.ModelState.Downloading -> Unit
                            is app.tiviate.data.ai.LocalTranslation.ModelState.Ready ->
                                graph.appScope.launch { app.tiviate.data.ai.LocalTranslation.deleteModels(localSource, localTarget) }
                            else -> graph.appScope.launch { app.tiviate.data.ai.LocalTranslation.downloadModels(localSource, localTarget) }
                        }
                    },
                    tag = "setting_ai_local_translation_model",
                    caption = when (state) {
                        is app.tiviate.data.ai.LocalTranslation.ModelState.Downloading -> t("Downloading local translation model…")
                        is app.tiviate.data.ai.LocalTranslation.ModelState.Ready -> t("Local translation model ready · works offline")
                        is app.tiviate.data.ai.LocalTranslation.ModelState.Failed -> tf("Local translation model download failed: %s", state.message)
                        else -> t("Local translation model: not downloaded (download about 30 MB per language, then translation works offline)")
                    },
                )
                Caption(t("This model is fetched by Google's model service in a proprietary format, so it cannot be downloaded or imported by hand. On a box without Google services it will not download: use Google free translation or the custom large model instead, or the cn-box build, whose OPUS model can be placed by hand in Download/Xivimate/models/opus-mt-en-zh/."))
            }
        }
        if (settings.aiTranslationBackend == app.tiviate.data.ai.TranslationBackend.CUSTOM_LLM) {
            // The custom large model is filled in right here (owner, 30 Dec): no trip to the
            // AI assistant, whose service translation no longer depends on.
            var llmAddress by remember(settings.llmAddress) { mutableStateOf(settings.llmAddress.orEmpty()) }
            var llmKey by remember(settings.llmKey) { mutableStateOf(settings.llmKey.orEmpty()) }
            var llmModel by remember(settings.llmModel) { mutableStateOf(settings.llmModel.orEmpty()) }
            TvTextField(
                t("Service address"), llmAddress,
                { v -> llmAddress = v; scope.launch { graph.settings.update { it.copy(llmAddress = v.trim().ifEmpty { null }) } } },
                Modifier.fillMaxWidth(), tag = "llm_address", hint = "http://…/v1",
            )
            TvTextField(
                t("Key"), llmKey,
                { v -> llmKey = v; scope.launch { graph.settings.update { it.copy(llmKey = v.trim().ifEmpty { null }) } } },
                Modifier.fillMaxWidth(), tag = "llm_key", password = true,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
            )
            TvTextField(
                t("Model"), llmModel,
                { v -> llmModel = v; scope.launch { graph.settings.update { it.copy(llmModel = v.trim().ifEmpty { null }) } } },
                Modifier.fillMaxWidth(), tag = "llm_model",
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
            )
            Caption(t("Any OpenAI-compatible service, filled in here — no need to set up the AI assistant. The key stays on this device and isn't in backups."))
        }
        // Screenshot tail: display mode, one-click test, save and apply — all really execute.
        ValueRow(t("Subtitle display"), t(settings.aiSubtitleDisplayMode.english), "setting_ai_subtitle_display") { pickingDisplay = true }
        NavRow(
            if (testing) t("Testing…") else t("Test the current translation setup and delay"),
            {
                if (!testing) {
                    testing = true; testResult = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { graph.subtitleTranslator.test() }
                        testing = false; testOk = r.ok
                        testResult = if (r.ok) tf("Works · %d ms · %s", r.millis.toInt(), r.sample)
                            else tf("Failed · %d ms · %s", r.millis.toInt(), r.detail)
                    }
                }
            },
            tag = "setting_ai_translation_test",
            caption = t("Really translates one sample line with the chosen backend and language, and times it."),
        )
        testResult?.let { InfoRow(it, color = if (testOk) Tokens.Cyan else Tokens.Danger) }
        NavRow(
            t("Save and apply"),
            {
                scope.launch {
                    // Rows save as they change; this writes the whole section back in one go and
                    // applies it now: cached translations and any failure pause are dropped and
                    // recognition restarts, so playback picks the new setup up without a restart.
                    graph.settings.update { it.copy(aiSubtitlesBilingual = it.aiSubtitleDisplayMode == app.tiviate.data.SubtitleDisplayMode.BILINGUAL) }
                    graph.subtitleTranslator.applySettings()
                    app.tiviate.data.ai.LiveCaptions.clear()
                    savedNote = t("Saved and applied")
                }
            },
            tag = "setting_ai_translation_save",
        )
        savedNote?.let { InfoRow(it, color = Tokens.Cyan) }
        }
    }
    if (pickingLanguage) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Subtitle translation language"),
            app.tiviate.ui.I18n.LANGUAGES.map { (tag, name) ->
                app.tiviate.ui.player.Choice(name, tag == (settings.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current)) {
                    pickingLanguage = false
                    scope.launch { graph.settings.update { it.copy(aiSubtitleLanguage = tag) } }
                }
            },
            tag = "ai_language_dialog", onDismiss = { pickingLanguage = false },
        )
    }
    if (pickingPack) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Recognition language"),
            app.tiviate.data.ai.SherpaLanguagePack.entries.map { pack ->
                app.tiviate.ui.player.Choice(
                    t(pack.english) + " · " + (pack.downloadBytes / 1_000_000) + " MB",
                    pack.code == settings.aiLiveSubtitlePack,
                ) {
                    pickingPack = false
                    scope.launch { graph.settings.update { it.copy(aiLiveSubtitlePack = pack.code) } }
                }
            },
            tag = "ai_pack_dialog", onDismiss = { pickingPack = false },
        )
    }
    if (pickingDisplay) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Subtitle display"),
            app.tiviate.data.SubtitleDisplayMode.entries.map { mode ->
                app.tiviate.ui.player.Choice(t(mode.english), mode == settings.aiSubtitleDisplayMode) {
                    pickingDisplay = false
                    scope.launch {
                        graph.settings.update {
                            it.copy(
                                aiSubtitleDisplayMode = mode,
                                aiSubtitlesBilingual = mode == app.tiviate.data.SubtitleDisplayMode.BILINGUAL,
                            )
                        }
                    }
                }
            },
            tag = "ai_display_dialog", onDismiss = { pickingDisplay = false },
        )
    }
    if (pickingBackend) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Translation backend"),
            app.tiviate.data.ai.TranslationBackend.entries.map { backend ->
                app.tiviate.ui.player.Choice(t(backend.english), backend == settings.aiTranslationBackend) {
                    pickingBackend = false
                    scope.launch { graph.settings.update { it.copy(aiTranslationBackend = backend) } }
                }
            },
            tag = "ai_backend_dialog", onDismiss = { pickingBackend = false },
        )
    }
}

/** [models] holding every word of [filter] (any case); all of them for an empty filter. */
internal fun filterModels(models: List<String>, filter: String): List<String> {
    val words = filter.lowercase().split(' ', ',').filter { it.isNotBlank() }
    return if (words.isEmpty()) models else models.filter { m -> words.all { it in m.lowercase() } }
}

/** An assistant problem in plain words (also on its screen). */
internal fun aiProblem(e: app.tiviate.data.ai.AiException): String = when (e.kind) {
    app.tiviate.data.ai.AiException.Kind.KEY -> t("The AI service didn't accept the key. Check it in Settings → About → More → AI assistant.")
    // Report 320: OpenRouter's paid models need credits on the account; its ":free" ones don't.
    app.tiviate.data.ai.AiException.Kind.CREDIT -> {
        val d = e.detail.lowercase()
        when {
            "openrouter" in d && "credit" in d ->
                t("OpenRouter needs credits on your account for this model. Models ending in :free work without credits: choose one in Settings → About → More → AI assistant → Model.")
            // Reports 407, 412: "Insufficient Balance", "You have no credits remaining".
            listOf("credit", "balance", "billing", "payment", "insufficient", "exceeded your current quota").any { it in d } ->
                t("Your account with this AI service has no credit left. Add credit on the service's website, or choose a service with a free plan (Gemini or Groq) in Settings → About → More → AI assistant.")
            else -> t("Too many questions at once for this AI service. Wait a minute and ask again.")
        }
    }
    app.tiviate.data.ai.AiException.Kind.BUSY -> t("The AI service is busy. Try again in a moment.")
    app.tiviate.data.ai.AiException.Kind.MODEL -> t("This AI model can't be used any more, and no other model of this service worked. Choose another model.")
    app.tiviate.data.ai.AiException.Kind.NETWORK -> t("Couldn't reach the AI service. Check the internet connection and the service address.")
    app.tiviate.data.ai.AiException.Kind.REFUSED -> t("The AI declined to answer that one.")
    app.tiviate.data.ai.AiException.Kind.OTHER -> tf("Something went wrong: %s", e.detail.take(160))
}

@Composable
private fun ApiKeysSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var tmdb by remember(settings.tmdbKey) { mutableStateOf(settings.tmdbKey.orEmpty()) }
    var omdb by remember(settings.omdbKey) { mutableStateOf(settings.omdbKey.orEmpty()) }
    var openSubtitles by remember(settings.openSubtitlesKey) { mutableStateOf(settings.openSubtitlesKey.orEmpty()) }
    var results by remember { mutableStateOf<Map<app.tiviate.data.MetaRepository.Service, app.tiviate.data.MetaRepository.KeyCheck>>(emptyMap()) }
    var checking by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf<Tracker?>(null) }
    var ownId by remember { mutableStateOf<Tracker?>(null) }
    SectionColumn {
        SettingsGroup(t("API keys"), "setting_apikeys_group", phoneHeading = false) {
        Caption(t("Optional. With your own free keys, Movies & Series add IMDb and Rotten Tomatoes ratings, cast, Top 10 today, Because you watched and subtitles from the internet. Without keys, Tiviate shows what your provider sends."))
        NavRow(if (guide) t("Hide the guide") else t("How to get the keys"), { guide = !guide }, tag = "apikeys_guide")
        if (guide) ApiKeysGuide()
        // Long keys are easier to paste on a phone.
        if (LocalFormFactor.current == FormFactor.TV) {
            app.tiviate.ui.components.PhonePanel(app.tiviate.data.PhoneLink.Form.KEYS, { f ->
                checking = true
                try {
                    graph.settings.update { it.withPhoneKeys(f) }
                    results = app.tiviate.data.MetaRepository.Service.entries.associateWith { graph.meta.check(it) }
                } finally { checking = false }
            }, Modifier.fillMaxWidth())
        }
        val services = app.tiviate.data.MetaRepository.Service.entries
        listOf(
            Triple("TMDB", t("Descriptions, pictures, cast, Top 10 and recommendations"), tmdb to { v: String -> tmdb = v }),
            Triple("OMDb", t("IMDb and Rotten Tomatoes ratings (with TMDB)"), omdb to { v: String -> omdb = v }),
            Triple("OpenSubtitles", t("Subtitles from the internet in the film player"), openSubtitles to { v: String -> openSubtitles = v }),
        ).forEachIndexed { i, (name, what, field) ->
            val service = services[i]
            // Design A: one panel per key: what it adds and its state on top, the field under them.
            Column(Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    app.tiviate.ui.components.RowText(name, what, Modifier.weight(1f))
                    results[service]?.let { r ->
                        val (text, color) = when (r) {
                            app.tiviate.data.MetaRepository.KeyCheck.Works -> t("Key works") to Tokens.Cyan
                            app.tiviate.data.MetaRepository.KeyCheck.Rejected -> t("Key not accepted") to Tokens.Danger
                            app.tiviate.data.MetaRepository.KeyCheck.Missing -> t("No key") to Tokens.TextSecondary
                            is app.tiviate.data.MetaRepository.KeyCheck.Failed -> tf("Couldn't check: %s", r.message) to Tokens.Danger
                        }
                        StatePill(text, color, "apikeys_result_${service.name.lowercase()}")
                    }
                }
                TvTextField(t("Paste or type the key"), field.first, field.second, tag = "apikeys_${service.name.lowercase()}", hint = name, password = true)
            }
        }
        ActionButton(if (checking) t("Checking…") else t("Save and check"), {
            if (checking) return@ActionButton
            checking = true
            scope.launch {
                try {
                    graph.settings.update {
                        it.copy(tmdbKey = tmdb.trim().ifEmpty { null }, omdbKey = omdb.trim().ifEmpty { null }, openSubtitlesKey = openSubtitles.trim().ifEmpty { null })
                    }
                    results = services.associateWith { graph.meta.check(it) }
                } finally { checking = false }
            }
        }, primary = true, tag = "apikeys_check")
        Caption(t("This product uses the TMDB API but is not endorsed or certified by TMDB."))
        TrackerRows(settings, onConnect = { connecting = it }, onOwnId = { ownId = it })
        }
    }
    connecting?.let { TrackerConnectDialog(it) { connecting = null } }
    ownId?.let { tracker ->
        val current = tracker.ownClientId(settings)
        TextInputDialog(tf("Your own %s client ID", tracker.label), t("Client ID (empty: Tiviate's own)"), current.orEmpty(), onSave = { typed ->
            ownId = null
            val id = typed.trim().ifEmpty { null }
            // A sign-in belongs to the client ID that made it: another ID means connecting again.
            if (id != current) graph.appScope.launch { graph.trackers.disconnect(tracker); graph.settings.update { tracker.withClientId(it, id) } }
        }, onCancel = { ownId = null }, tag = "tracker_client_id_dialog", keyboardType = KeyboardType.Text, clearable = true)
    }
}

/** Trakt and Simkl, under their own heading: connect with a code, the account connected, disconnect, and a client ID of the viewer's own. */
@Composable
private fun TrackerRows(settings: AppSettings, onConnect: (Tracker) -> Unit, onOwnId: (Tracker) -> Unit) {
    val graph = LocalGraph.current
    fun who(tracker: Tracker) = tracker.account(settings)?.user?.let { tf("Connected as %s", it) } ?: t("Connected")
    fun disconnect(tracker: Tracker) { graph.appScope.launch { graph.trackers.disconnect(tracker) } }
    fun own(id: String?) = id?.let { tf("Your own: %s", it.take(10) + "…") } ?: t("Off: Tiviate's own is used")
    Heading(t("Trakt and Simkl"))
    Caption(t("Connect an account: the films and episodes you play here are marked watched there, its watchlist shows in Movies & Series, and what you watched elsewhere shows as watched. Nothing is sent before you connect."))
    if (Tracker.TRAKT.account(settings) == null) NavRow(t("Connect Trakt"), { onConnect(Tracker.TRAKT) }, tag = "setting_trakt", caption = t("Not connected"))
    else NavRow(t("Disconnect Trakt"), { disconnect(Tracker.TRAKT) }, tag = "setting_trakt_disconnect", caption = who(Tracker.TRAKT))
    NavRow(t("Use my own Trakt client ID"), { onOwnId(Tracker.TRAKT) }, tag = "setting_trakt_client_id", caption = own(Tracker.TRAKT.ownClientId(settings)))
    if (Tracker.SIMKL.account(settings) == null) NavRow(t("Connect Simkl"), { onConnect(Tracker.SIMKL) }, tag = "setting_simkl", caption = t("Not connected"))
    else NavRow(t("Disconnect Simkl"), { disconnect(Tracker.SIMKL) }, tag = "setting_simkl_disconnect", caption = who(Tracker.SIMKL))
    NavRow(t("Use my own Simkl client ID"), { onOwnId(Tracker.SIMKL) }, tag = "setting_simkl_client_id", caption = own(Tracker.SIMKL.ownClientId(settings)))
    Caption(t("Tiviate uses Trakt but is not endorsed or certified by Trakt."))
}

/** How to get each key, step by step (also in docs/API_KEYS.md). */
@Composable
private fun ApiKeysGuide() {
    val step = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize)
    Column(Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(20.dp).testTag("apikeys_guide_text"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Caption(t("Use a phone or a computer for the websites; then type each key here once, or paste it on a phone."))
        Text("TMDB", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        Text(t("1. Create a free account on themoviedb.org."), style = step)
        Text(t("2. In your account settings, open API and ask for an API key (personal use)."), style = step)
        Text(t("3. Copy the \"API Key\" (the short one, not the long \"Read Access Token\") into TMDB here."), style = step)
        Text("OMDb", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        Text(t("1. Open omdbapi.com/apikey.aspx, choose FREE (1,000 lookups a day) and enter your email."), style = step)
        Text(t("2. Open the link in the email to turn the key on, then copy the key into OMDb here."), style = step)
        Text("OpenSubtitles", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        Text(t("1. Create a free account on opensubtitles.com."), style = step)
        Text(t("2. Open opensubtitles.com/consumers, add a consumer (any name) and copy its API key into OpenSubtitles here."), style = step)
        Text(t("3. A free key allows a few subtitle downloads a day."), style = step)
        Caption(t("To look titles up, Tiviate sends their names to these services. Your playlist, logins and viewing history stay on this device."))
    }
}

/** Where the grouped panels and the lines between rows go; set while laying out, read while drawing. */
private class PanelGeometry {
    var panels by mutableStateOf(emptyList<Pair<Float, Float>>())
    var lines by mutableStateOf(emptyList<Float>())
}

/**
 * TV settings focus: Up/Down move through the rows and wrap at the ends, Right moves on to the
 * next row (a folded header intercepts Right first to expand and enter its submenu, and rows
 * with a right-hand control are reached by the normal search), and Left at the left edge
 * returns to the previous level. No arrow is a dead end. Phones are untouched.
 */
@Composable
private fun Modifier.tvCycleFocus(onLeftExit: (() -> Unit)? = null, onRightNext: (() -> Boolean)? = null): Modifier {
    if (!Tokens.IsTv) return this
    val focusManager = LocalFocusManager.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // While a wrap is walking focus to the far end, the exit it hits there must not wrap back.
    val wrapping = androidx.compose.runtime.remember { mutableStateOf(false) }
    fun wrap(block: () -> Unit) {
        scope.launch {
            wrapping.value = true
            try { block() } finally { wrapping.value = false }
        }
    }
    return focusProperties {
        onExit = {
            // An explicit requestFocus() into the next level (Right/OK entering a submenu,
            // Left returning to its item) is not a directional escape: never cancel it.
            // Cancelling every exit left the remote on the same-level row — Right on a
            // playlist showed its submenu preview but focus never moved into it.
            if (requestedFocusDirection != FocusDirection.Enter) cancelFocusChange()
            if (!wrapping.value) when (requestedFocusDirection) {
                FocusDirection.Left -> onLeftExit?.invoke()
                // At the top row Up wraps to the bottom row; at the bottom Down wraps to the top.
                FocusDirection.Up -> wrap { while (focusManager.moveFocus(FocusDirection.Down)) { /* to the last row */ } }
                FocusDirection.Down -> wrap { while (focusManager.moveFocus(FocusDirection.Up)) { /* to the first row */ } }
                // Right off a row's right edge goes to the next row: the level's row chain
                // when it has one (geometric search is what failed inside the submenus).
                FocusDirection.Right -> if (onRightNext?.invoke() != true) wrap {
                    if (!focusManager.moveFocus(FocusDirection.Down)) {
                        while (focusManager.moveFocus(FocusDirection.Up)) { /* wrap to the first row */ }
                    }
                }
                else -> Unit
            }
        }
    }.focusGroup()
}

/**
 * A section's content, scrolling. Rows next to each other (ToggleRow, ValueRow, NavRow: marked [GroupedRow]) share one
 * rounded panel with thin lines between them (design A); headings, help lines and buttons sit between panels.
 * Padding is inside the scroll: the top room keeps the first focused row's ring whole (a scroll clips at its edge),
 * the bottom room lets the last row scroll clear of the screen edge.
 */
@Composable
internal fun SectionColumn(content: @Composable () -> Unit) {
    val nav = LocalNavigator.current
    val geometry = remember { PanelGeometry() }
    // TV: opening a section used to leave nothing focused (the section list that had the focus is
    // replaced by this content), so the first arrows did nothing visible. Focus the first row, and
    // trap the panel's edges (Left returns to the section list) so focus can't escape behind it.
    val firstRow = remember { FocusRequester() }
    val leftExit = LocalSectionLeftExit.current
    val autoFocus = LocalSectionAutoFocus.current
    // Left is handled explicitly below, not left to focus search: at the second level's topmost
    // row (a toggle, a folded header) search could land on a control or wrap instead of leaving.
    // An entered folded group or a text field being edited raises the guard and keeps Left.
    val leftGuard = remember { mutableStateOf(0) }
    // Returning from a sub-screen restores the last operated row instead (TwoPaneSettings);
    // autofocusing the first row here would race it and land on the wrong row.
    // Right from the first level always lands on this level's topmost row: the column is
    // composed fresh on entry (new generation below), so neither the focus group's memory
    // of the last row nor the scroll position can pull the landing down the list.
    var enterGeneration by remember { mutableIntStateOf(0) }
    var wasAutoFocus by remember { mutableStateOf(autoFocus) }
    LaunchedEffect(autoFocus) {
        if (Tokens.IsTv && autoFocus && !wasAutoFocus &&
            app.tiviate.ui.components.TvMenuFocus.lastTag == null
        ) enterGeneration++
        wasAutoFocus = autoFocus
    }
    // Second level: Up/Down walk this level's rows (group headers, or a section's own rows)
    // row by row and wrap (see TvRowChain). The submenu panel beside it has its own chain.
    val chain = remember { TvRowChain() }
    LaunchedEffect(autoFocus, enterGeneration) {
        if (Tokens.IsTv && autoFocus && app.tiviate.ui.components.TvMenuFocus.lastTag == null) {
            // Land on this level's topmost row, retrying until it takes (see focusRetry).
            repeat(60) {
                if (chain.hasFocus()) return@LaunchedEffect
                chain.focusFirst()
                kotlinx.coroutines.delay(16)
            }
            if (!chain.hasFocus()) firstRow.tryFocus()
        }
    }
    val panel = Tokens.Surface
    val line = if (Tokens.IsTv) Tokens.PanelSlate else Tokens.Background
    val top = LocalSectionTop.current
    // TV hidden submenu: the same-level list on the left, the focused group's rows in a panel
    // beside it (see TvSubmenuSlot). The panel only shows once this level holds the focus;
    // previewing the section from the first level shows the same-level list alone.
    val slot = remember { TvSubmenuSlot() }
    androidx.compose.runtime.CompositionLocalProvider(
        app.tiviate.ui.components.LocalRowIcon provides ::settingIcon,
        app.tiviate.ui.components.LocalRowLeft provides LocalSectionsFocus.current,
        app.tiviate.ui.components.LocalSettingsLeftGuard provides leftGuard,
        LocalTvSubmenuSlot provides if (Tokens.IsTv) slot else null,
        app.tiviate.ui.components.LocalRowTarget provides SettingsMemory.target,
    ) {
    @Composable
    fun column(modifier: Modifier) { Layout(
        { top?.invoke(); content() },
        modifier
            .onPreviewKeyEvent { e ->
                // Second level, topmost row included: Left returns to the first level at once.
                if (Tokens.IsTv && leftExit != null && leftGuard.value == 0 &&
                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft
                ) { leftExit(); true } else false
            }
            // While a group is entered (or a field edited) the guard is up and this level
            // stands aside: the submenu panel's own chain walks its rows.
            .tvRowChainKeys(chain) { leftGuard.value == 0 }
            // Right means "into the child level": a group header / child-page row
            // consumes it in its own preview handler; an unhandled Right on a leaf row
            // (no child level) flips to the main side menu, focus on TV, instead of
            // focus-searching to another same-level row. A control sharing the row on
            // the right (a stepper's +) still receives it, as does a field being
            // edited (the guard is up then).
            .onKeyEvent { e ->
                if (Tokens.IsTv && leftGuard.value == 0 && e.type == KeyEventType.KeyDown &&
                    e.key == Key.DirectionRight && !chain.hasSameRowRight()
                ) { flipToMainMenuTv(nav); true } else false
            }
            .focusRequester(firstRow).tvCycleFocus(leftExit) { leftGuard.value == 0 && chain.move(1) }
            .verticalScroll(rememberScrollState()).padding(top = if (Tokens.IsTv) 2.dp else 4.dp, bottom = if (Tokens.IsTv) 12.dp else 36.dp).drawBehind {
            val corner = CornerRadius(if (Tokens.IsTv) 11.dp.toPx() else 24.dp.toPx())
            geometry.panels.forEach { (top, bottom) -> drawRoundRect(panel, Offset(0f, top), Size(size.width, bottom - top), corner) }
            val inset = if (Tokens.IsTv) 12.dp.toPx() else 22.dp.toPx()
            geometry.lines.forEach { y -> drawLine(line, Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx()) }
        },
    ) { measurables, constraints ->
        val pad = if (Tokens.IsTv) 3.dp.roundToPx() else 6.dp.roundToPx()
        val gap = if (Tokens.IsTv) 2.dp.roundToPx() else 6.dp.roundToPx()
        val seam = 1.dp.roundToPx().coerceAtLeast(1)
        val width = constraints.maxWidth
        val grouped = measurables.map { it.layoutId == GroupedRow }
        val placeables = measurables.mapIndexed { i, m ->
            val w = if (grouped[i]) (width - 2 * pad).coerceAtLeast(0) else width
            m.measure(Constraints(minWidth = if (grouped[i]) w else 0, maxWidth = w))
        }
        val ys = IntArray(placeables.size)
        val panels = mutableListOf<Pair<Float, Float>>()
        val lines = mutableListOf<Float>()
        var y = 0
        var top = 0
        placeables.forEachIndexed { i, p ->
            if (grouped[i]) {
                if (i == 0 || !grouped[i - 1]) {
                    if (i > 0) y += gap
                    top = y
                    y += pad
                } else {
                    lines += y + seam / 2f
                    y += seam
                }
                ys[i] = y
                y += p.height
                if (i == placeables.lastIndex || !grouped[i + 1]) {
                    y += pad
                    panels += top.toFloat() to y.toFloat()
                }
            } else {
                if (i > 0) y += gap
                ys[i] = y
                y += p.height
            }
        }
        // At least the screen's height, content at the top: a shorter layout would be centred (blank space above a short section).
        layout(width, maxOf(y, constraints.minHeight)) {
            if (geometry.panels != panels) geometry.panels = panels
            if (geometry.lines != lines) geometry.lines = lines
            placeables.forEachIndexed { i, p -> p.place(if (grouped[i]) pad else 0, ys[i]) }
        }
    } }
    if (!Tokens.IsTv) {
        column(Modifier.fillMaxSize())
    } else {
        val shown = autoFocus && slot.stack.isNotEmpty()
        Row(Modifier.fillMaxSize()) {
            // Same-level list: full width while every submenu is hidden, a narrow column
            // beside the submenu panel once the remote rests on a group.
            Box(if (shown) Modifier.width(168.dp).fillMaxHeight() else Modifier.weight(1f).fillMaxHeight()) {
                androidx.compose.runtime.key(enterGeneration) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalTvRowChain provides chain) {
                        column(Modifier.fillMaxSize())
                    }
                }
            }
            if (shown) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239)))
                Box(Modifier.weight(1f).fillMaxHeight()) { TvSubmenuPanels(slot, leftGuard) }
            }
        }
    }
    }
}

/**
 * TV: the hidden submenu panels beside a section's same-level list, one layer per entered or
 * previewed group (see [TvSubmenuSlot]). The top layer is the next level: a preview while its
 * header holds the focus (not focusable, so Up/Down keep moving along the same level), entered
 * with Right/OK at its topmost row, Left/Back returns to the header. Lower layers stay
 * composed underneath so a nested group's Left lands back on its header.
 */
@Composable
private fun TvSubmenuPanels(slot: TvSubmenuSlot, leftGuard: androidx.compose.runtime.MutableState<Int>) {
    val nav = LocalNavigator.current
    val stack = slot.stack
    Box(Modifier.fillMaxSize()) {
        stack.forEachIndexed { index, entry ->
            val isTop = index == stack.lastIndex
            // The deepest entered layer owns the remote even when a nested group's preview
            // sits on top of it (the remote rests on that group's header inside this panel):
            // requiring isTop there disabled this panel's row chain and Left, so Up/Down fell
            // back to geometric search and Left escaped to the header with the group still
            // entered (guard stuck up, same-level chain dead).
            val deepestEntered = entry.entered && stack.drop(index + 1).none { it.entered }
            androidx.compose.runtime.key(entry.tag) {
                val panelFocus = remember { FocusRequester() }
                // This submenu's rows in layout order: Up/Down walk them row by row and wrap,
                // whatever row type they are (see TvRowChain).
                val chain = remember { TvRowChain() }
                // Entering (Right/OK on the header) lands on the panel's topmost row; on a
                // slow box the rows may not be laid out on the first try, so retry briefly.
                // Restoring the last operated row after a sub-screen is TwoPaneSettings' job
                // (autoFocus false then), so it is not raced here.
                LaunchedEffect(entry.entered, slot.enterTick) {
                    if (!entry.entered || !isTop) return@LaunchedEffect
                    if (!entry.autoFocus && slot.enterTag != entry.tag) return@LaunchedEffect
                    // Land on the topmost row itself, retrying until it takes: requestFocus()
                    // returning false (preview trap still up, rows not laid out) is not an
                    // exception, so reading isSuccess stopped after one failed try and
                    // Right on the header appeared to do nothing.
                    // Verify the row itself took the focus: falling back to the panel
                    // container on the first try (rows not laid out yet on a slow box)
                    // left Right on History / current channel looking dead — panel
                    // shown, no row highlighted, arrows exiting to the parent level.
                    repeat(60) {
                        if (chain.hasFocus()) return@LaunchedEffect
                        chain.focusFirst()
                        kotlinx.coroutines.delay(16)
                    }
                    if (!chain.hasFocus()) panelFocus.tryFocus()
                }
                // Fresh composition per Right/OK entry: focus memory restarts, so the landing
                // is the submenu's topmost row, not the row left last time. Entered is NOT
                // part of the key: recreating the panel on the preview↔entered flip drew the
                // same content twice at two scroll offsets for a frame (the About panel
                // duplicated and flashing). The preview's not-focusable trap is a modifier
                // below and updates in place when entered flips; the scroll resets instead.
                val scroll = rememberScrollState()
                LaunchedEffect(entry.entered, entry.enterTick) { scroll.scrollTo(0) }
                androidx.compose.runtime.key(entry.enterTick) {
                Column(
                    Modifier.fillMaxSize()
                        // Lower layers stay composed so Left lands back on the nested header,
                        // but only the top layer is drawn: drawing every layer stacked the
                        // same panel twice (preview under entered, parent under nested) and
                        // the lower copy showed through wherever the top one scrolled or
                        // recomposed — duplicated content and flashing.
                        .graphicsLayer { alpha = if (isTop) 1f else 0f }
                        .background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239), RoundedCornerShape(11.dp))
                        .onFocusChanged { entry.onInsideFocus(it.hasFocus) }
                        .onPreviewKeyEvent { e ->
                            // Next level, topmost row included: Left returns to this group's
                            // header, unless a deeper group or a text field keeps Left.
                            if (deepestEntered && leftGuard.value == entry.depth + 1 &&
                                e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft
                            ) { entry.onExit(); true } else false
                        }
                        // Up/Down walk this submenu's rows. The guard stands at depth+1 while
                        // this level holds the focus; a text field being edited raises it and
                        // keeps Up/Down for leaving the field, a deeper group takes the keys
                        // in its own panel (this one is not its ancestor).
                        .onPreviewKeyEvent { e ->
                            // Up/Down walk this submenu's rows; past either end the chain
                            // continues into the parent level's row below/above this
                            // group's header (History → Panel timeout), wrapping inside
                            // only when the header is the parent level's last/first row.
                            if (!deepestEntered || leftGuard.value != entry.depth + 1 || e.type != KeyEventType.KeyDown) false
                            else when (e.key) {
                                // Focus on the panel container itself (no row yet):
                                // Down/Right land on the first row, Up on the last.
                                Key.DirectionDown -> if (chain.hasFocus()) chain.moveBounded(1) || entry.onExitTo(1) || chain.move(1) else { chain.focusFirst(); true }
                                Key.DirectionUp -> if (chain.hasFocus()) chain.moveBounded(-1) || entry.onExitTo(-1) || chain.move(-1) else { chain.focusLast(); true }
                                Key.DirectionRight -> if (chain.hasFocus()) false else { chain.focusFirst(); true }
                                else -> false
                            }
                        }
                        // Unhandled Right on a leaf row (the deepest level, no child
                        // level to enter) flips to the main side menu, focus on TV;
                        // a nested header / child-page row consumes it first in its
                        // preview handler, a same-row control on the right keeps it,
                        // and a field being edited raises the guard past this level.
                        .onKeyEvent { e ->
                            if (deepestEntered && leftGuard.value == entry.depth + 1 &&
                                e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight &&
                                chain.hasFocus() && !chain.hasSameRowRight()
                            ) { flipToMainMenuTv(nav); true } else false
                        }
                        .focusRequester(panelFocus)
                        .tvCycleFocus({ if (deepestEntered) entry.onExit() }) {
                            deepestEntered && leftGuard.value == entry.depth + 1 && chain.move(1)
                        }
                        .then(
                            when {
                                // Preview: shown beside the list, never takes the focus.
                                !entry.entered -> Modifier.focusProperties { canFocus = false }
                                // Covered by an entered deeper panel: arrows stay in that
                                // panel instead of searching into the rows underneath.
                                stack.drop(index + 1).any { it.entered } -> Modifier.focusProperties {
                                    onEnter = { cancelFocusChange() }
                                }
                                else -> Modifier
                            },
                        )
                        // Preview (not entered): not scrollable, so no scrollbar indicator
                        // stands at the panel's right edge while the remote rests on the header.
                        .verticalScroll(scroll, enabled = entry.entered)
                        .padding(horizontal = 5.dp, vertical = 4.dp),
                ) {
                    // No title on top: the same-level list on the left already names this
                    // group; the space goes to its rows.
                    androidx.compose.runtime.CompositionLocalProvider(LocalTvRowChain provides chain) {
                        entry.content()
                    }
                }
                }
            }
        }
    }
}

@Composable
internal fun Caption(text: String) {
    val size = if (!Tokens.IsTv) Tokens.CaptionSize else if (LocalFoldedDepth.current > 0) 10.5.sp else 11.sp
    Text(text, Modifier.padding(horizontal = if (Tokens.IsTv) 10.dp else 16.dp), style = TextStyle(color = Tokens.TextSecondary, fontSize = size, lineHeight = size * 1.35f))
}

/** A setting showing its current value in a pill; OK moves to the next choice. Its help line, if any, sits under the name. */
@Composable
internal fun ValueRow(label: String, value: String, tag: String, caption: String? = null, swatch: androidx.compose.ui.graphics.Color? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val badge = if (Tokens.IsTv) null else app.tiviate.ui.components.LocalRowIcon.current(tag)
    FocusSurface(onClick = onClick, modifier = modifier.tvMenuRow(tag).focusIfTarget(tag).leftTo(app.tiviate.ui.components.LocalRowLeft.current).fillMaxWidth().heightIn(min = if (Tokens.IsTv) 52.dp else 56.dp).layoutId(GroupedRow).testTag(tag), shape = Tokens.RowShape, scale = if (Tokens.IsTv) 1f else 1.01f, container = if (Tokens.IsTv) Color.Transparent else Tokens.Surface, focusedContainer = if (Tokens.IsTv) Tokens.PanelFocus else Tokens.Focused, focusedBorderColor = if (Tokens.IsTv) Color.Transparent else Tokens.Cyan) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (Tokens.IsTv) 10.dp else 16.dp, vertical = if (Tokens.IsTv) 6.dp else 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (Tokens.IsTv) 8.dp else 14.dp)) {
            badge?.let { app.tiviate.ui.components.RowIcon(it) }
            if (Tokens.IsTv) app.tiviate.ui.components.RowText(label, caption ?: value, Modifier.weight(1f)) else SideOrUnder(Modifier.weight(1f), { app.tiviate.ui.components.RowText(label, caption) }) {
                Row(
                    Modifier.widthIn(max = 280.dp).background(Tokens.Cyan.copy(alpha = 0.16f).compositeOver(Tokens.Surface), Tokens.PillShape).padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    swatch?.let { Box(Modifier.size(14.dp).background(it, CircleShape)) }
                    Text(value, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Cyan, fontSize = 14.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

/**
 * A setting's name and what sits on its right (a value, buttons): side by side while the name keeps [minText] of room,
 * else the right-hand part goes under the name. On a phone a long value ("Up: next channel · Down: options") squeezed
 * the name into a column one word wide.
 */
@Composable
private fun SideOrUnder(modifier: Modifier, text: @Composable () -> Unit, minText: androidx.compose.ui.unit.Dp = 150.dp, side: @Composable () -> Unit) {
    Layout(contents = listOf(text, side), modifier = modifier) { (textPart, sidePart), c ->
        val gap = 14.dp.roundToPx()
        val under = 8.dp.roundToPx()
        val v = sidePart.first().measure(Constraints(maxWidth = c.maxWidth))
        if (c.maxWidth - v.width - gap >= minText.roundToPx()) {
            val t = textPart.first().measure(Constraints(maxWidth = c.maxWidth - v.width - gap))
            val h = maxOf(t.height, v.height)
            layout(c.maxWidth, h) { t.place(0, (h - t.height) / 2); v.place(c.maxWidth - v.width, (h - v.height) / 2) }
        } else {
            val t = textPart.first().measure(Constraints(maxWidth = c.maxWidth))
            layout(c.maxWidth, t.height + under + v.height) { t.place(0, 0); v.place(0, t.height + under) }
        }
    }
}

/**
 * An action or another screen as a row with a ›, in the same panel as the settings around it: Down reaches it like
 * any setting, instead of a small button found with Left/Right.
 */
@Composable
internal fun NavRow(label: String, onClick: () -> Unit, tag: String? = null, caption: String? = null, danger: Boolean = false, icon: ImageVector? = null, modifier: Modifier = Modifier, rightOpens: Boolean = false) {
    FocusSurface(
        onClick = onClick,
        // Right = into the child level: rows that open a sub-page take it like OK;
        // action rows (Clear history, Update now, Delete) never fire on Right.
        modifier = modifier.then(
            if (rightOpens) Modifier.onPreviewKeyEvent { e ->
                if (Tokens.IsTv && e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { onClick(); true } else false
            } else Modifier,
        ).tvMenuRow(tag).focusIfTarget(tag).leftTo(app.tiviate.ui.components.LocalRowLeft.current).fillMaxWidth().heightIn(min = if (Tokens.IsTv) 52.dp else 56.dp).layoutId(GroupedRow).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        shape = Tokens.RowShape,
        scale = if (Tokens.IsTv) 1f else 1.01f,
        container = if (Tokens.IsTv) Color.Transparent else Tokens.Surface,
        focusedContainer = if (Tokens.IsTv) Tokens.PanelFocus else Tokens.Focused,
        focusedBorderColor = if (Tokens.IsTv) Color.Transparent else Tokens.Cyan,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (Tokens.IsTv) 10.dp else 16.dp, vertical = if (Tokens.IsTv) 6.dp else 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (Tokens.IsTv) 8.dp else 14.dp)) {
            if (!Tokens.IsTv) (icon ?: app.tiviate.ui.components.LocalRowIcon.current(tag))?.let { app.tiviate.ui.components.RowIcon(it, danger) }
            app.tiviate.ui.components.RowText(label, caption, Modifier.weight(1f), color = if (danger) Tokens.Danger else Tokens.Text)
            if (!Tokens.IsTv) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Tokens.TextSecondary, modifier = Modifier.size(22.dp))
        }
    }
}

/** A value changed with − and + (a guide's time offset): the name, then two small buttons, inside a settings panel. */
@Composable
private fun StepperRow(label: String, labelTag: String, minus: String, minusTag: String, onMinus: () -> Unit, plus: String, plusTag: String, onPlus: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (Tokens.IsTv) 52.dp else 56.dp).layoutId(GroupedRow).padding(horizontal = if (Tokens.IsTv) 10.dp else 14.dp, vertical = if (Tokens.IsTv) 6.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SideOrUnder(Modifier.weight(1f), { Text(label, Modifier.testTag(labelTag), style = TextStyle(color = Tokens.Text, fontSize = if (Tokens.IsTv) (if (LocalFoldedDepth.current > 0) 14.sp else 16.sp) else Tokens.BodySize, fontWeight = FontWeight.Medium)) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(minus, onMinus, Modifier.leftTo(app.tiviate.ui.components.LocalRowLeft.current), tag = minusTag)
                ActionButton(plus, onPlus, tag = plusTag)
            }
        }
    }
}

/** A line of information inside a settings panel (a code, a state, an error): no ›, nothing to press. */
@Composable
internal fun InfoRow(label: String, caption: String? = null, color: androidx.compose.ui.graphics.Color = Tokens.Text, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (Tokens.IsTv) 52.dp else 56.dp).layoutId(GroupedRow).padding(horizontal = if (Tokens.IsTv) 9.dp else 14.dp, vertical = if (Tokens.IsTv) 6.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        app.tiviate.ui.components.RowText(label, caption, Modifier.weight(1f), color = color)
        trailing?.invoke()
    }
}

/** A short coloured state in a pill (Key works, Key not accepted…). */
@Composable
private fun StatePill(text: String, color: androidx.compose.ui.graphics.Color, tag: String) {
    Text(
        text,
        Modifier.background(color.copy(alpha = 0.16f).compositeOver(Tokens.Surface), Tokens.PillShape).padding(horizontal = 12.dp, vertical = 5.dp).testTag(tag),
        style = TextStyle(color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold),
    )
}

private fun <T> List<T>.after(current: T): T = this[(indexOf(current).coerceAtLeast(0) + 1) % size]

/** GitHub #172: picture subtitles' steps, down (+) then up (−), in % of the picture's height. */
private val PICTURE_SHIFTS = listOf(0, 5, 10, 15, 20, 25, -5, -10)

@Composable
private fun GeneralSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var ua by remember(settings.defaultUserAgent) { mutableStateOf(settings.defaultUserAgent.orEmpty()) }
    var pickLanguage by remember { mutableStateOf(false) }
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    if (pickLanguage) {
        app.tiviate.ui.player.ChoiceDialog(
            title = t("Language"),
            choices = listOf(app.tiviate.ui.player.Choice(t("TV's language"), settings.language == null) { pickLanguage = false; update { it.copy(language = null) } }) +
                app.tiviate.ui.I18n.LANGUAGES.map { (tag, name) ->
                    app.tiviate.ui.player.Choice(name, settings.language == tag) { pickLanguage = false; update { it.copy(language = tag) } }
                },
            tag = "language_dialog",
            onDismiss = { pickLanguage = false }, backToDismiss = true,
        )
        return
    }
    var udpProxy by remember(settings.udpProxy) { mutableStateOf(settings.udpProxy.orEmpty()) }
    var editingUa by remember { mutableStateOf(false) }
    var editingUdp by remember { mutableStateOf(false) }
    // Saving removes the field and button that had the focus; put it back on the row (TV).
    val uaRow = remember { FocusRequester() }
    val udpRow = remember { FocusRequester() }
    var wasEditingUa by remember { mutableStateOf(false) }
    var wasEditingUdp by remember { mutableStateOf(false) }
    LaunchedEffect(editingUa) { if (!editingUa && wasEditingUa && Tokens.IsTv) focusSoon(uaRow); wasEditingUa = editingUa }
    LaunchedEffect(editingUdp) { if (!editingUdp && wasEditingUdp && Tokens.IsTv) focusSoon(udpRow); wasEditingUdp = editingUdp }
    SectionColumn {
        if (Tokens.IsTv) {
        // Classic TV General, in the reference order: wake, last channel, PiP, double Back,
        // User-Agent, UDP proxy, back up / restore. The rest of General follows below.
        val context = androidx.compose.ui.platform.LocalContext.current
        SettingsGroup(t("When Tiviate starts"), "setting_general_start_group", phoneHeading = false) {
        // Google Play builds leave out starting with the TV: it needs "Display over other apps", which Play restricts.
        if (!BuildConfig.PLAY) {
            ToggleRow(
                if (Tokens.IsTv) t("Start after waking from sleep") else t("Start Tiviate when the TV turns on"),
                settings.autoStartOnBoot, {
                    val turningOn = !settings.autoStartOnBoot
                    update { it.copy(autoStartOnBoot = turningOn) }
                    if (turningOn) AutoStart.askPermissionIfNeeded(context)
                }, tag = "setting_autostart",
                caption = if (Tokens.IsTv) t("May not work on all devices") else t("On Android 10 and newer, allow \"Display over other apps\" for Tiviate when asked \u2014 the TV needs it to open Tiviate at start-up."),
            )
        }
        ToggleRow(
            if (Tokens.IsTv) t("Open the last watched channel after starting") else t("Open last channel fullscreen on start"),
            settings.startFullscreen, { update { it.copy(startFullscreen = !it.startFullscreen) } }, tag = "setting_start_fullscreen",
            caption = if (Tokens.IsTv) null else t("When off, Tiviate starts on the TV guide; OK on a channel plays it."),
        )
        // Phones upright (GitHub discussion #42): the last channel plays below the list; a TV always resumes it.
        if (LocalFormFactor.current != FormFactor.TV) {
            ToggleRow(t("Play the last channel when Tiviate opens"), settings.resumeOnPhone, { update { it.copy(resumeOnPhone = !it.resumeOnPhone) } }, tag = "setting_resume_phone")
        }
        if (Tokens.IsTv) {
            ToggleRow(t("Switch to picture-in-picture with the Home button"), settings.pipOnHome, { update { it.copy(pipOnHome = !it.pipOnHome) } }, tag = "setting_pip_home")
        }
        ToggleRow(
            if (Tokens.IsTv) t("Double-press Back to exit") else t("Confirm exit with a second Back"),
            settings.confirmExit, { update { it.copy(confirmExit = !it.confirmExit) } }, tag = "setting_confirm_exit",
        )
        }
        if (Tokens.IsTv) {
            SettingsGroup(t("Connection"), "setting_general_connection_group", phoneHeading = false) {
            ValueRow("User-Agent", settings.defaultUserAgent ?: t("Not set"), "setting_ua", modifier = Modifier.focusRequester(uaRow)) { editingUa = !editingUa }
            if (editingUa) {
                TvTextField(t("Default User-Agent (optional)"), ua, { ua = it }, tag = "setting_ua_field", hint = t("Leave empty to use Tiviate's"))
                ActionButton(t("Save User-Agent"), { update { it.copy(defaultUserAgent = ua.trim().ifEmpty { null }) }; editingUa = false })
            }
            ValueRow(t("UDP proxy (address:port)"), settings.udpProxy ?: t("Not set"), "setting_udp_proxy", modifier = Modifier.focusRequester(udpRow)) { editingUdp = !editingUdp }
            if (editingUdp) {
                TvTextField(t("UDP proxy (optional)"), udpProxy, { udpProxy = it }, tag = "setting_udp_proxy_field", hint = "192.168.1.1:4022")
                Caption(t("For udp:// and rtp:// multicast channels: the address of a udpxy proxy on your network."))
                ActionButton(t("Save proxy"), { update { it.copy(udpProxy = udpProxy.trim().ifEmpty { null }) }; editingUdp = false }, tag = "setting_udp_proxy_save")
            }
            }
            SettingsGroup(t("Backup"), "setting_general_backup_group", phoneHeading = false) {
                BackupRows(classic = true)
            }
        }
        if (!Tokens.IsTv) {
            Heading(t("Connection"))
            TvTextField(t("Default User-Agent (optional)"), ua, { ua = it }, tag = "setting_ua", hint = t("Leave empty to use Tiviate's"))
            ActionButton(t("Save User-Agent"), { update { it.copy(defaultUserAgent = ua.trim().ifEmpty { null }) } })
            TvTextField(t("UDP proxy (optional)"), udpProxy, { udpProxy = it }, tag = "setting_udp_proxy", hint = "192.168.1.1:4022")
            Caption(t("For udp:// and rtp:// multicast channels: the address of a udpxy proxy on your network."))
            ActionButton(t("Save proxy"), { update { it.copy(udpProxy = udpProxy.trim().ifEmpty { null }) } }, tag = "setting_udp_proxy_save")
        }
        } else {
        // Phone: upstream General order and headings, unchanged.
        ValueRow(t("Language"), settings.language?.let { tag -> app.tiviate.ui.I18n.LANGUAGES.firstOrNull { it.first == tag }?.second } ?: t("TV's language"), "setting_language") { pickLanguage = true }
        Heading(t("When Tiviate starts"))
        ToggleRow(t("Open last channel fullscreen on start"), settings.startFullscreen, { update { it.copy(startFullscreen = !it.startFullscreen) } }, tag = "setting_start_fullscreen", caption = t("When off, Tiviate starts on the TV guide; OK on a channel plays it."))
        if (LocalFormFactor.current != FormFactor.TV) {
            ToggleRow(t("Play the last channel when Tiviate opens"), settings.resumeOnPhone, { update { it.copy(resumeOnPhone = !it.resumeOnPhone) } }, tag = "setting_resume_phone")
        }
        ToggleRow(
            t("Show the TV guide"), settings.guideScreen, { update { it.copy(guideScreen = !it.guideScreen) } }, tag = "setting_guide_screen",
            caption = t("When off, Tiviate opens fullscreen, Right opens the channel list and Back leaves the app.") +
                (if (!settings.guideScreen) " " + t("The TV guide is still in the player's options when your playlist has one.") else ""),
        )
        val context = androidx.compose.ui.platform.LocalContext.current
        // Google Play builds don't ask for "Display over other apps" (Play restricts it): the switch is there, and works where
        // Android lets an app open at start-up without it (Android 9 and older).
        ToggleRow(t("Start Tiviate when the TV turns on"), settings.autoStartOnBoot, {
            val turningOn = !settings.autoStartOnBoot
            update { it.copy(autoStartOnBoot = turningOn) }
            if (turningOn && !BuildConfig.PLAY) AutoStart.askPermissionIfNeeded(context)
        }, tag = "setting_autostart", caption = if (BuildConfig.PLAY) t("Works on TVs with Android 9 and older. Newer Android opens apps at start-up only with \"Display over other apps\", which the Google Play version doesn't ask for.") else t("On Android 10 and newer, allow \"Display over other apps\" for Tiviate when asked — the TV needs it to open Tiviate at start-up."))
        Heading(t("Back"))
        ToggleRow(t("Back in the TV guide returns to the channel"), settings.guideBackToVideo, { update { it.copy(guideBackToVideo = !it.guideBackToVideo) } }, tag = "setting_guide_back_to_video", caption = t("Back then goes between the channel and the TV guide; leave Tiviate with Exit Tiviate in the options."))
        // GitHub #198: Back walks out the way Left goes in: the guide, its groups, the side menu, then out.
        ToggleRow(t("Back opens the menus"), settings.backThroughMenus, { update { it.copy(backThroughMenus = !it.backThroughMenus) } }, tag = "setting_back_through_menus", caption = t("In the TV guide, Back opens the groups, then the side menu, then leaves Tiviate."))
        ToggleRow(t("Confirm exit with a second Back"), settings.confirmExit, { update { it.copy(confirmExit = !it.confirmExit) } }, tag = "setting_confirm_exit")
        ToggleRow(t("Keep the channel playing in Settings"), settings.playInSettings, { update { it.copy(playInSettings = !it.playInSettings) } }, tag = "setting_play_in_settings", caption = t("To lock Settings with a PIN: Parental control \u2192 Lock Settings too."))
        Heading(t("Connection"))
        TvTextField(t("Default User-Agent (optional)"), ua, { ua = it }, tag = "setting_ua", hint = t("Leave empty to use Tiviate's"))
        ActionButton(t("Save User-Agent"), { update { it.copy(defaultUserAgent = ua.trim().ifEmpty { null }) } })
        TvTextField(t("UDP proxy (optional)"), udpProxy, { udpProxy = it }, tag = "setting_udp_proxy", hint = "192.168.1.1:4022")
        Caption(t("For udp:// and rtp:// multicast channels: the address of a udpxy proxy on your network."))
        ActionButton(t("Save proxy"), { update { it.copy(udpProxy = udpProxy.trim().ifEmpty { null }) } }, tag = "setting_udp_proxy_save")
        }
    }
}
@Composable
private fun RemoteSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var editingFixed by remember { mutableStateOf(false) }
    SectionColumn {
        SettingsGroup(t("Remote control"), "setting_remote_keys_group", phoneHeading = false) {
        ValueRow(
            t("Up / Down while watching"),
            if (settings.upDownMode == UpDownMode.UP_NEXT_DOWN_OPTIONS) t("Up: next channel · Down: options") else t("Up and Down: change channel"),
            "setting_updown",
            caption = t("Menu or a long press of OK always opens the options. CH+ and CH− always change channel."),
        ) {
            scope.launch {
                graph.settings.update {
                    it.copy(upDownMode = if (it.upDownMode == UpDownMode.ZAP) UpDownMode.UP_NEXT_DOWN_OPTIONS else UpDownMode.ZAP)
                }
            }
        }
        ToggleRow(t("Swap channel up and down"), settings.invertChannelKeys, {
            scope.launch { graph.settings.update { it.copy(invertChannelKeys = !it.invertChannelKeys) } }
        }, tag = "setting_invert_channel_keys", caption = t("Up and CH+ go to the previous channel, Down and CH− to the next."))
        ToggleRow(t("Left / Right change channel"), settings.leftRightZap, {
            scope.launch { graph.settings.update { it.copy(leftRightZap = !it.leftRightZap) } }
        }, tag = "setting_left_right_zap", caption = t("When on, the channel list and groups are on OK → Channels."))
        // TV: OK always brings up the info box while watching (Menu or a long press of OK opens
        // the full menu), so these two choices are phone-only.
        if (!Tokens.IsTv) {
            ToggleRow(t("OK opens the channel list"), settings.okOpensChannelList, {
                scope.launch { graph.settings.update { it.copy(okOpensChannelList = !it.okOpensChannelList, okShowsInfo = false) } }
            }, tag = "setting_ok_list")
            // A viewer's email: OK shows what's on, and it goes away by itself.
            ToggleRow(t("OK shows the info bar"), settings.okShowsInfo, {
                scope.launch { graph.settings.update { it.copy(okShowsInfo = !it.okShowsInfo, okOpensChannelList = false) } }
            }, tag = "setting_ok_info", caption = t("Hold OK or press Menu for the player options."))
        }
        ToggleRow(t("Loop lists"), settings.wrapLists, {
            scope.launch { graph.settings.update { it.copy(wrapLists = !it.wrapLists) } }
        }, tag = "setting_wrap_lists", caption = t("Down on the last channel or TV guide row goes back to the first. The channel list and the option cards also go round the other way."))
        ToggleRow(t("Media buttons change channel"), settings.mediaButtons, {
            scope.launch { graph.settings.update { it.copy(mediaButtons = !it.mediaButtons) } }
        }, tag = "setting_media_buttons", caption = t("Next and Previous on headphones, Bluetooth remotes and car steering wheels switch channels, and Play/Pause pauses."))
        ToggleRow(t("Left goes back to aired programmes"), settings.leftToArchive, {
            scope.launch { graph.settings.update { it.copy(leftToArchive = !it.leftToArchive) } }
        }, tag = "setting_left_archive", caption = t("Channels with an archive, in the TV guide and the channel list: Left goes to the programmes you can watch again. Hold Left for the groups."))
        }
        val nav = LocalNavigator.current
        SettingsGroup(t("Bottom menu"), "setting_remote_bottom_menu_group", phoneHeading = false) {
        if (Tokens.IsTv) ToggleRow(t("Show bottom menu"), settings.showBottomMenu, {
            scope.launch { graph.settings.update { it.copy(showBottomMenu = !it.showBottomMenu) } }
        }, tag = "setting_show_bottom_menu", caption = t("Off hides the whole bottom menu while watching; only the channel info and seek bar show. Turn it back on here."))
        if (Tokens.IsTv) NavRow(t("Menu buttons"), { nav.push(Screen.OptionCards) }, tag = "setting_option_cards", caption = t("Visible buttons show in the one bottom menu row; hidden buttons do not show."), rightOpens = true) else NavRow(t("Option cards (show, hide, order)"), { nav.push(Screen.OptionCards) }, tag = "setting_option_cards")
        }
        SettingsGroup(t("Remote buttons"), "setting_remote_buttons_group", phoneHeading = false) {
            // GitHub #198: hide Ask Tiviate, Recordings… from the TV side menu, and order it.
            if (Tokens.IsTv) NavRow(t("Side menu (show, hide, order)"), { nav.push(Screen.SideMenu) }, tag = "setting_side_menu", rightOpens = true)
            NavRow(t("Remote buttons"), { nav.push(Screen.RemoteButtonSettings) }, tag = "setting_remote_buttons", rightOpens = true)
        }
        SettingsGroup(t("Fixed code"), "setting_remote_fixed_code_group", phoneHeading = false) {
        // Fixed code (GitHub #140, the issue's first part): unset, the TV shows a new random code each time.
        ValueRow(
            t("Fixed code"),
            settings.phoneFixedCode ?: t("A new code each time"),
            "setting_fixed_code",
            caption = t("Off: the TV shows a new code each time. On: it keeps the code you choose. Anyone on your Wi-Fi who knows it can send things to this TV, so use at least 6 digits and a network you trust."),
        ) { editingFixed = true }
        }
    }
    // Outside the scrolling column, as every dialog in Settings: inside it a phone's sheet has no height to fill.
    if (editingFixed) {
        val context = androidx.compose.ui.platform.LocalContext.current
        app.tiviate.ui.organise.TextInputDialog(
            t("Fixed code"), t("6+ digits; empty: a new code each time"), settings.phoneFixedCode.orEmpty(),
            onSave = { typed ->
                val code = typed.filter(Char::isDigit).take(app.tiviate.data.PhoneLink.MAX_CODE)
                when {
                    code.isEmpty() -> { editingFixed = false; scope.launch { graph.settings.update { it.copy(phoneFixedCode = null, mcpEnabled = false, skillServerEnabled = false) } } }
                    code.length >= app.tiviate.data.PhoneLink.MIN_FIXED_CODE -> { editingFixed = false; scope.launch { graph.settings.update { it.copy(phoneFixedCode = code) } } }
                    else -> android.widget.Toast.makeText(context, t("The code needs at least 6 digits."), android.widget.Toast.LENGTH_LONG).show()
                }
            },
            onCancel = { editingFixed = false }, tag = "fixed_code_dialog",
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
            clearable = true,
        )
    }
}

/** "0 h", "+1 h", "−2 h 30 min". */
internal fun offsetLabel(minutes: Int): String {
    if (minutes == 0) return tf("%d h", 0)
    val sign = if (minutes > 0) "+" else "−"
    val m = kotlin.math.abs(minutes)
    return sign + tf("%d h", m / 60) + if (m % 60 != 0) " " + tf("%d min", m % 60) else ""
}

@Composable
private fun RecordingSection() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    // Discussion #194 (dav-hofmann): a USB drive plugged in while Tiviate ran wasn't offered until the app restarted.
    // The drives are listed again whenever Android says one came or went.
    var drives by remember { mutableStateOf(0) }
    androidx.compose.runtime.DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) { drives++ }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_MEDIA_MOUNTED); addAction(android.content.Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(android.content.Intent.ACTION_MEDIA_REMOVED); addAction(android.content.Intent.ACTION_MEDIA_EJECT); addDataScheme("file")
        }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    val folders = remember(drives) { app.tiviate.data.record.Recordings.folders(context) }
    var nasField by remember { mutableStateOf<NasField?>(null) }
    var nasResult by remember { mutableStateOf<String?>(null) }
    var nasTesting by remember { mutableStateOf(false) }
    val current = app.tiviate.data.record.Recordings.folder(context, settings.recordingFolder)
    val index = folders.indexOfFirst { it.path == current.path }.coerceAtLeast(0)
    SectionColumn {
        SettingsGroup(t("Recording settings"), "setting_recording_group", phoneHeading = false) {
        Caption(t("Record the channel you are watching from the options, or a programme from the TV guide (long-press OK on it). While it records, a recording uses one of your provider's connections."))
        ToggleRow(t("Allow recording"), settings.recordingAllowed, { scope.launch { graph.settings.update { it.copy(recordingAllowed = !it.recordingAllowed) } } }, tag = "setting_recording_allowed", caption = t("Off: Record disappears from the player options and the TV guide, so nobody fills the storage by mistake. Recordings already made or booked stay."))
        val free = android.text.format.Formatter.formatShortFileSize(context, app.tiviate.data.record.Recordings.freeBytes(current))
        ValueRow(
            t("Save recordings to"),
            (if (index == 0) t("This device") else t("USB drive or memory card")) + "  ·  " + tf("%s free", free),
            "setting_recording_folder",
        ) {
            if (folders.size > 1) {
                val next = folders[(index + 1) % folders.size]
                scope.launch { graph.settings.update { it.copy(recordingFolder = next.path) } }
            }
        }
        if (folders.size == 1) Caption(t("Plug in a USB drive to record onto it."))
        ValueRow(t("Start recordings early"), tf("%d min", settings.recordEarlyMin), "setting_record_early") {
            scope.launch { graph.settings.update { it.copy(recordEarlyMin = listOf(0, 1, 2, 5, 10, 15).after(it.recordEarlyMin)) } }
        }
        ValueRow(t("End recordings late"), tf("%d min", settings.recordLateMin), "setting_record_late") {
            scope.launch { graph.settings.update { it.copy(recordLateMin = listOf(0, 2, 5, 10, 15, 30, 45, 60, 90).after(it.recordLateMin)) } }
        }
        Caption(t("Guides are often a few minutes off: a programme recorded from the TV guide starts this much earlier and ends this much later."))
        }
        SettingsGroup(t("Downloads"), "setting_downloads_group", phoneHeading = false) {
        ToggleRow(t("Download films and episodes"), settings.downloads, { scope.launch { graph.settings.update { it.copy(downloads = !it.downloads) } } }, tag = "setting_downloads", caption = t("A Download button on films, and hold OK on an episode. Downloads are kept, played and deleted with the recordings; while one downloads it uses one of your provider's connections."))
        NavRow(t("Open recordings"), { nav.push(Screen.Recordings) }, tag = "setting_open_recordings", rightOpens = true)
        Heading(t("Network folder"))
        ToggleRow(t("Save recordings to a network folder"), settings.nas.nasEnabled, { scope.launch { graph.settings.update { it.copy(nas = it.nas.copy(nasEnabled = !it.nas.nasEnabled)) } } }, tag = "setting_nas", caption = t("Recordings are made on this device; when one ends, it is copied to a shared folder on your network (SMB: a NAS, a router's drive or a computer) over Wi-Fi or Ethernet, and leaves the device once the copy is checked. It plays from there. Downloads stay on the device."))
        if (settings.nas.nasEnabled) {
            ValueRow(t("Server"), settings.nas.nasHost ?: t("Not set"), "setting_nas_host") { nasField = NasField.HOST }
            ValueRow(t("Shared folder"), settings.nas.nasShare ?: t("Not set"), "setting_nas_share") { nasField = NasField.SHARE }
            ValueRow(t("Folder in it"), settings.nas.nasFolder ?: t("None"), "setting_nas_folder") { nasField = NasField.FOLDER }
            ValueRow(t("User name"), settings.nas.nasUser ?: t("Guest"), "setting_nas_user") { nasField = NasField.USER }
            ValueRow(t("Password"), if (settings.nas.nasPass.isNullOrEmpty()) t("None") else "••••••", "setting_nas_password") { nasField = NasField.PASSWORD }
            ActionButton(if (nasTesting) t("Testing…") else t("Test"), {
                val c = app.tiviate.data.record.NasConfig.from(settings)
                if (c == null) { nasResult = t("Set the server and the shared folder first."); return@ActionButton }
                if (nasTesting) return@ActionButton
                nasTesting = true
                nasResult = null
                scope.launch {
                    nasResult = app.tiviate.data.record.NetworkFolder.test(c)?.let { tf("Couldn't use the folder: %s", it) } ?: t("Works: Tiviate can write to the folder.")
                    nasTesting = false
                }
            }, tag = "setting_nas_test")
            nasResult?.let { Caption(it) }
        }
    }
    nasField?.let { field ->
        val (title, hint, initial) = when (field) {
            NasField.HOST -> Triple(t("Server"), t("Name or address, like nas.local or 192.168.1.20"), settings.nas.nasHost)
            NasField.SHARE -> Triple(t("Shared folder"), t("Its name on the server, like Recordings"), settings.nas.nasShare)
            NasField.FOLDER -> Triple(t("Folder in it"), t("Like TV/Tiviate (empty: the shared folder itself)"), settings.nas.nasFolder)
            NasField.USER -> Triple(t("User name"), t("Empty for guest access"), settings.nas.nasUser)
            NasField.PASSWORD -> Triple(t("Password"), t("Password"), settings.nas.nasPass)
        }
        app.tiviate.ui.organise.TextInputDialog(title, hint, initial.orEmpty(), onSave = { v ->
            nasField = null
            val value = (if (field == NasField.PASSWORD) v else v.trim()).ifEmpty { null }
            nasResult = null
            scope.launch {
                graph.settings.update {
                    when (field) {
                        NasField.HOST -> it.copy(nas = it.nas.copy(nasHost = value))
                        NasField.SHARE -> it.copy(nas = it.nas.copy(nasShare = value))
                        NasField.FOLDER -> it.copy(nas = it.nas.copy(nasFolder = value))
                        NasField.USER -> it.copy(nas = it.nas.copy(nasUser = value))
                        NasField.PASSWORD -> it.copy(nas = it.nas.copy(nasPass = value))
                    }
                }
            }
        }, onCancel = { nasField = null }, tag = "setting_nas_dialog", clearable = true, password = field == NasField.PASSWORD,
            keyboardType = if (field == NasField.PASSWORD) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Uri)
    }
    }
}

private enum class NasField { HOST, SHARE, FOLDER, USER, PASSWORD }

private enum class PinStep { NEW, CONFIRM, CHECK_THEN_NEW, CHECK_THEN_OFF }

@Composable
private fun ParentalSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var step by remember { mutableStateOf<PinStep?>(null) }
    var firstPin by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var settingWord by remember { mutableStateOf(false) }
    if (settingWord) {
        app.tiviate.ui.organise.TextInputDialog(t("Recovery word"), t("A word only grown-ups know (empty: none)"), "", onSave = { word ->
            settingWord = false
            scope.launch { graph.settings.update { it.copy(pinRecoveryHash = word.takeIf(String::isNotBlank)?.let(Parental::recoveryHash)) } }
            note = if (word.isBlank()) t("Recovery word removed") else t("Recovery word saved")
        }, onCancel = { settingWord = false }, tag = "pin_recovery_dialog")
        return
    }
    SectionColumn {
        SettingsGroup(t("Parental control"), "setting_parental_group", phoneHeading = false) {
        Caption(t("A 4-digit PIN locks the channels and groups you choose. Long-press OK on a channel (or in a group) and pick Lock. Locked channels ask for the PIN before they play."))
        Caption(t("The same PIN can lock Settings too, so nobody changes them without it (Lock Settings too, once a PIN is set)."))
        ToggleRow(
            t("Hide adult films and series"), settings.hideAdult, { scope.launch { graph.settings.update { it.copy(hideAdult = !it.hideAdult) } } }, tag = "setting_hide_adult",
            caption = t("The ones the provider marks for adults, and the ones whose name or group says XXX, 18+ or Adult, in every group. Providers send no age ratings, so some may still show."),
        )
        if (settings.pinHash == null) {
            NavRow(t("Set a PIN"), { note = null; step = PinStep.NEW }, tag = "setting_pin_set")
        } else {
            Caption(tf("Locked: %1\$d channels, %2\$d groups", settings.lockedChannels.size, settings.lockedGroups.size))
            ToggleRow(t("Lock Settings too"), settings.lockSettings, {
                scope.launch { graph.settings.update { it.copy(lockSettings = !it.lockSettings) } }
            }, tag = "setting_lock_settings")
            ValueRow(
                t("Stay unlocked"),
                when (settings.unlockMinutes) {
                    0 -> t("Until you leave Tiviate")
                    app.tiviate.data.UNLOCK_EVERY_TIME -> t("Ask every time")
                    else -> tf("%d min", settings.unlockMinutes)
                },
                "setting_unlock_minutes",
            ) {
                scope.launch { graph.settings.update { it.copy(unlockMinutes = listOf(0, app.tiviate.data.UNLOCK_EVERY_TIME, 10, 30, 60, 120).after(it.unlockMinutes)) } }
            }
            ValueRow(
                t("Close the PIN screen after"),
                when (val sec = settings.pinTimeoutSec) { 0 -> t("Off"); in 1..59 -> tf("%d s", sec); else -> tf("%d min", sec / 60) },
                "setting_pin_timeout",
            ) {
                scope.launch { graph.settings.update { it.copy(pinTimeoutSec = listOf(0, 30, 60, 120).after(it.pinTimeoutSec)) } }
            }
            ValueRow(
                t("Ask for the PIN for titles rated"), if (settings.pinAgeLimit == 0) t("Off") else "${settings.pinAgeLimit}+", "setting_pin_age",
                caption = t("Films and series rated for this age or older ask for the PIN first. The ratings come from TMDB (Settings → API keys); titles without one aren't asked about."),
            ) { scope.launch { graph.settings.update { it.copy(pinAgeLimit = listOf(0, 12, 16, 18).after(it.pinAgeLimit)) } } }
            ToggleRow(t("Pause the PIN after 5 wrong tries"), settings.pinLockout, { scope.launch { graph.settings.update { it.copy(pinLockout = !it.pinLockout) } } }, tag = "setting_pin_lockout")
            NavRow(t("Change PIN"), { note = null; step = PinStep.CHECK_THEN_NEW }, tag = "setting_pin_change")
            ValueRow(t("Recovery word"), if (settings.pinRecoveryHash != null) t("Set") else t("None"), "setting_pin_recovery", caption = t("If the PIN is forgotten, the PIN pad's Forgot PIN? takes this word instead: it opens the lock and removes the PIN, to choose a new one.")) { settingWord = true }
            NavRow(t("Turn off parental control"), { note = null; step = PinStep.CHECK_THEN_OFF }, tag = "setting_pin_off", danger = true)
        }
        note?.let { Caption(it) }
        }
    }
    when (step) {
        PinStep.NEW -> PinDialog(t("Choose a 4-digit PIN"), onPin = { pin -> firstPin = pin; step = PinStep.CONFIRM; true }, onCancel = { step = null })
        PinStep.CONFIRM -> PinDialog(t("Enter the same PIN again"), onPin = { pin ->
            if (pin == firstPin) {
                scope.launch { graph.settings.update { it.copy(pinHash = Parental.hash(pin)) } }
                graph.player.unlock()
                note = t("PIN saved")
            } else {
                note = t("The PINs didn't match. Try again.")
            }
            step = null
            true
        }, onCancel = { step = null })
        PinStep.CHECK_THEN_NEW, PinStep.CHECK_THEN_OFF -> PinDialog(t("Enter the current PIN"), onPin = { pin ->
            Parental.matches(settings, pin).also { ok ->
                if (!ok) return@also
                if (step == PinStep.CHECK_THEN_NEW) {
                    step = PinStep.NEW
                } else {
                    scope.launch { graph.settings.update { it.copy(pinHash = null, pinRecoveryHash = null, lockedChannels = emptySet(), lockedGroups = emptySet(), lockedPlaylists = emptySet(), lockSettings = false) } }
                    note = t("Parental control is off")
                    step = null
                }
            }
        }, onCancel = { step = null })
        null -> Unit
    }
}

@Composable
internal fun Heading(text: String) = Text(text, Modifier.padding(start = if (Tokens.IsTv) 8.dp else 4.dp, top = if (Tokens.IsTv) 3.dp else 14.dp, bottom = if (Tokens.IsTv) 1.dp else 2.dp), style = if (Tokens.IsTv) TextStyle(color = Tokens.SectionBlue, fontSize = if (LocalFoldedDepth.current > 0) 13.sp else 14.5.sp, fontWeight = FontWeight.Medium) else TextStyle(color = Tokens.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold))

@Composable
private fun PlaylistsSection() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val playlists by graph.playlists.playlists.collectAsStateWithLifecycle(emptyList())
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var confirm by remember { mutableStateOf<PlaylistEntity?>(null) }

    val pending = confirm
    if (pending != null) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusSoon(first) }
        androidx.activity.compose.BackHandler { confirm = null }
        // Delete and Cancel side by side: Up/Down step between them like rows (see TvRowChain).
        val chain = remember { TvRowChain() }
        Column(Modifier.fillMaxWidth().tvRowChainKeys(chain).then(if (Tokens.IsTv) Modifier.focusProperties { onExit = { cancelFocusChange() } }.focusGroup() else Modifier).background(Tokens.Surface, Tokens.Shape).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tf("Delete “%s”?", pending.name), style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
            Caption(t("Its channels, favorites and history on this device are removed."))
            androidx.compose.runtime.CompositionLocalProvider(LocalTvRowChain provides chain) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(t("Delete"), {
                    confirm = null
                    // On the app's scope: leaving Settings right away must not stop a delete halfway.
                    graph.appScope.launch {
                        graph.player.stop()
                        graph.playlists.delete(pending.id)
                        val remaining = graph.db.playlists().all()
                        if (remaining.isEmpty()) {
                            graph.settings.update { it.copy(activePlaylistId = null, lastChannelKey = null, lastGroup = null) }
                            nav.replaceAll(Screen.Welcome)
                        } else if (settings.activePlaylistId == pending.id) {
                            graph.settings.update { it.copy(activePlaylistId = (remaining.firstOrNull { p -> p.enabled } ?: remaining.first()).id, lastChannelKey = null, lastGroup = null) }
                        }
                    }
                }, Modifier.focusRequester(first), primary = true, tag = "confirm_delete")
                ActionButton(t("Cancel"), { confirm = null })
            }
            }
        }
        return
    }

    if (Tokens.IsTv) {
        TvPlaylistsSection(playlists, settings) { confirm = it }
        return
    }

    SectionColumn {
        // Your playlists first: most come here to manage them; the options follow, grouped.
        // The same player model the Live screen uses: switching here plays the new playlist there.
        val player: app.tiviate.ui.player.PlayerViewModel = androidx.lifecycle.viewmodel.compose.viewModel(factory = app.tiviate.ui.player.PlayerViewModel.factory(graph))
        playlists.forEachIndexed { i, p ->
            // Keyed: after Move up / down the focused button travels with its playlist.
            androidx.compose.runtime.key(p.id) {
                PlaylistCard(i, p, active = p.id == settings.activePlaylistId, movable = playlists.size > 1, onDelete = { confirm = p }, onUse = { player.switchPlaylist(p.id); nav.replaceAll(Screen.Player) })
            }
        }
        if (playlists.any { !it.enabled }) Caption(t("A playlist that is off keeps its channels but is not updated, not offered when switching and not used as a backup."))
        if (playlists.size > 1) UpdateAllPlaylistsRow()
        // Rows, not a line of buttons: Down walks through them like the settings (design A); same words as the welcome screen.
        Heading(t("Add another playlist"))
        AddPlaylistTypeRows()
        PlaylistOptionRows(playlists, settings)
    }
}



/**
 * TV Playlists, one level deeper than the section list: the second level is only the playlists
 * themselves, "Add another playlist" and the playlist options, all at the same level. Their
 * submenus stay hidden while the first level holds focus; once the remote is on this level, the
 * focused item's submenu shows beside it as a preview (visible, not focusable, so Up/Down keep
 * moving along this level). Right (or OK) enters the submenu at its topmost row, Left or Back
 * returns here, and Left here returns to the first level. Phones keep the old single column.
 */
@Composable
private fun TvPlaylistsSection(
    playlists: List<PlaylistEntity>,
    settings: AppSettings,
    onDelete: (PlaylistEntity) -> Unit,
) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val player: app.tiviate.ui.player.PlayerViewModel =
        androidx.lifecycle.viewmodel.compose.viewModel(factory = app.tiviate.ui.player.PlayerViewModel.factory(graph))
    val inSecond = LocalSectionAutoFocus.current
    val leftExit = LocalSectionLeftExit.current
    val keys = playlists.map { "playlist:${it.id}" } + listOf("add", "options")
    // Back from a sub-screen (Edit playlist…) returns to this exact item/submenu.
    var focusedKey by remember { mutableStateOf(SettingsMemory.tvPlaylistKey?.takeIf { it in keys } ?: keys.first()) }
    var shownKey by remember { mutableStateOf(focusedKey) }
    var entered by remember { mutableStateOf(SettingsMemory.tvPlaylistEntered && inSecond) }
    androidx.compose.runtime.SideEffect {
        SettingsMemory.tvPlaylistKey = focusedKey
        SettingsMemory.tvPlaylistEntered = entered
    }
    val rowRequesters = remember { mutableMapOf<String, FocusRequester>() }
    fun rowRequester(key: String) = rowRequesters.getOrPut(key) { FocusRequester() }
    val submenuFirst = remember { FocusRequester() }
    val submenuScroll = rememberScrollState()
    val leftGuard = remember { mutableStateOf(0) }
    // Up/Down walk each level's rows row by row and wrap (see TvRowChain).
    val listChain = remember { TvRowChain() }
    val submenuChain = remember { TvRowChain() }

    LaunchedEffect(keys) {
        if (focusedKey !in keys) {
            focusedKey = keys.first()
            shownKey = focusedKey
            entered = false
            if (inSecond) focusRetry(rowRequester(focusedKey))
        }
    }
    // The preview follows once the remote rests, so passing over a playlist composes nothing.
    LaunchedEffect(focusedKey, entered, inSecond) {
        if (inSecond && !entered && shownKey != focusedKey) {
            kotlinx.coroutines.delay(90)
            if (inSecond && !entered) shownKey = focusedKey
        }
    }
    // A preview starts at its top: the shared scroll state kept the previous item's
    // offset, so the next preview showed its middle with the top rows cut off.
    LaunchedEffect(shownKey) { if (!entered) submenuScroll.scrollTo(0) }
    var wasInSecond by remember { mutableStateOf(inSecond) }
    LaunchedEffect(inSecond) {
        // Right from the first level lands on this level's topmost item, not the playlist
        // operated on last time. Restoring the last row inside the submenu after a
        // sub-screen is the exception: TwoPaneSettings focuses it, don't pull it back.
        val entering = inSecond && !wasInSecond
        wasInSecond = inSecond
        if (inSecond) {
            if (entering && !(entered && app.tiviate.ui.components.TvMenuFocus.lastTag != null)) {
                focusedKey = keys.first()
                shownKey = focusedKey
                entered = false
            }
            if (!(entered && app.tiviate.ui.components.TvMenuFocus.lastTag != null)) {
                focusRetry(rowRequester(focusedKey))
            }
        } else entered = false
    }
    fun enter(key: String) {
        app.tiviate.ui.components.TvMenuFocus.lastTag = null
        focusedKey = key
        shownKey = key
        entered = true
        scope.launch {
            // Right/OK into the submenu lands on its topmost row, scrolled back to the top.
            // Retry until the focus actually takes (requestFocus() returning false is not
            // an exception): while the preview's not-focusable trap is still up, or the
            // rows are not laid out yet on a slow box, one try left the remote on this
            // list and Right appeared to do nothing.
            submenuScroll.scrollTo(0)
            repeat(60) {
                if (!entered || focusedKey != key || submenuChain.hasFocus()) return@launch
                submenuChain.focusFirst()
                kotlinx.coroutines.delay(16)
            }
            if (entered && focusedKey == key && !submenuChain.hasFocus()) submenuFirst.tryFocus()
        }
    }
    fun backToList() {
        // Left and Back do the same here: one step back to the item that was operated on.
        entered = false
        val key = focusedKey
        scope.launch {
            repeat(60) {
                if (entered || focusedKey != key || listChain.hasFocus()) return@launch
                if (rowRequester(key).tryFocus()) return@launch
                kotlinx.coroutines.delay(16)
            }
        }
    }
    // Down past the submenu's last row / Up past its first continues to the
    // same-level item below/above this one (wrapping the list), as in Folded groups.
    fun exitToSibling(delta: Int): Boolean {
        val at = keys.indexOf(focusedKey)
        if (at < 0 || keys.isEmpty()) return false
        val target = keys[(at + delta).mod(keys.size)]
        entered = false
        focusedKey = target
        shownKey = target
        scope.launch {
            repeat(60) {
                if (entered || focusedKey != target || listChain.hasFocus()) return@launch
                if (rowRequester(target).tryFocus()) return@launch
                kotlinx.coroutines.delay(16)
            }
        }
        return true
    }
    androidx.activity.compose.BackHandler(enabled = entered && inSecond && SettingsMemory.tvEnteredGroups.isEmpty()) { backToList() }

    // Same-level list width from its longest label (playlist names included).
    val playlistLabels = remember(playlists, app.tiviate.ui.I18n.current) { playlists.map { it.name } + listOf(t("Add another playlist"), t("Options")) }
    val listWidth = menuWidthFor(
        playlistLabels,
        fontSize = 16.sp, fontWeight = FontWeight.Medium,
        extra = 76.dp, min = 140.dp, max = 210.dp,
    )
    Row(Modifier.fillMaxSize()) {
        Column(
            (if (inSecond) Modifier.width(listWidth) else Modifier.weight(1f))
                .fillMaxHeight()
                .tvRowChainKeys(listChain)
                .tvCycleFocus(leftExit)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 5.dp, vertical = 4.dp),
        ) {
            androidx.compose.runtime.CompositionLocalProvider(LocalTvRowChain provides listChain) {
            Column(
                Modifier.fillMaxWidth().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239), RoundedCornerShape(11.dp))
                    .padding(vertical = 4.dp),
            ) {
                playlists.forEachIndexed { i, p ->
                    val key = "playlist:${p.id}"
                    androidx.compose.runtime.key(p.id) {
                        TvSettingsLevelRow(
                            label = p.name,
                            caption = listOfNotNull(
                                when (p.type) {
                                    PlaylistType.M3U_URL -> t("M3U/TXT link")
                                    PlaylistType.M3U_FILE -> t("Local file (.m3u/.txt)")
                                    PlaylistType.XTREAM -> t("Xtream Codes")
                                    PlaylistType.STALKER -> t("Stalker portal")
                                    PlaylistType.TVHEADEND -> t("Tvheadend")
                                },
                                t("Active").takeIf { p.id == settings.activePlaylistId },
                                t("Off").takeIf { !p.enabled },
                            ).joinToString(" · "),
                            icon = when (p.type) {
                                PlaylistType.M3U_URL -> Icons.Rounded.Link
                                PlaylistType.M3U_FILE -> Icons.Rounded.FolderOpen
                                PlaylistType.XTREAM -> Icons.Rounded.Dns
                                PlaylistType.STALKER -> Icons.Rounded.Router
                                PlaylistType.TVHEADEND -> Icons.Rounded.SettingsInputAntenna
                            },
                            tag = "playlist_menu_$i",
                            selected = inSecond && shownKey == key,
                            modifier = Modifier.focusRequester(rowRequester(key)),
                            onFocused = { focusedKey = key },
                            onEnter = { enter(key) },
                            onLeft = { leftExit?.invoke() },
                        )
                    }
                }
                TvSettingsLevelRow(
                    label = t("Add another playlist"),
                    caption = null,
                    icon = Icons.Rounded.PlaylistAdd,
                    tag = "playlist_add_menu",
                    selected = inSecond && shownKey == "add",
                    modifier = Modifier.focusRequester(rowRequester("add")),
                    onFocused = { focusedKey = "add" },
                    onEnter = { enter("add") },
                    onLeft = { leftExit?.invoke() },
                )
                TvSettingsLevelRow(
                    label = t("Options"),
                    caption = null,
                    icon = Icons.Rounded.Tune,
                    tag = "playlist_options_menu",
                    selected = inSecond && shownKey == "options",
                    modifier = Modifier.focusRequester(rowRequester("options")),
                    onFocused = { focusedKey = "options" },
                    onEnter = { enter("options") },
                    onLeft = { leftExit?.invoke() },
                )
            }
            }
            if (playlists.any { !it.enabled }) {
                Caption(t("A playlist that is off keeps its channels but is not updated, not offered when switching and not used as a backup."))
            }
        }
        if (inSecond) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239)))
            androidx.compose.runtime.CompositionLocalProvider(
                app.tiviate.ui.components.LocalSettingsMenuLevel provides 3,
                app.tiviate.ui.components.LocalRowLeft provides rowRequester(focusedKey),
                app.tiviate.ui.components.LocalSettingsLeftGuard provides leftGuard,
                LocalTvRowChain provides submenuChain,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .onPreviewKeyEvent { e ->
                            // Submenu, topmost row included: Left returns to this level's list.
                            if (entered && leftGuard.value == 0 && e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) {
                                backToList(); true
                            } else false
                        }
                        // Up/Down walk the submenu's rows; a text field being edited raises
                        // the guard and keeps Up/Down for leaving the field.
                        .onPreviewKeyEvent { e ->
                            if (!entered || leftGuard.value != 0 || e.type != KeyEventType.KeyDown) false
                            else when (e.key) {
                                Key.DirectionDown -> submenuChain.moveBounded(1) || exitToSibling(1)
                                Key.DirectionUp -> submenuChain.moveBounded(-1) || exitToSibling(-1)
                                else -> false
                            }
                        }
                        // Leaf row in the deepest level: Right flips to the main side
                        // menu, focus on TV (a child-page row / same-row control /
                        // field being edited keeps Right, as in SectionColumn).
                        .onKeyEvent { e ->
                            if (entered && leftGuard.value == 0 && e.type == KeyEventType.KeyDown &&
                                e.key == Key.DirectionRight && submenuChain.hasFocus() &&
                                !submenuChain.hasSameRowRight()
                            ) { flipToMainMenuTv(nav); true } else false
                        }
                        .tvCycleFocus({ backToList() }) { entered && leftGuard.value == 0 && submenuChain.move(1) }
                        .then(if (entered) Modifier else Modifier.focusProperties { canFocus = false })
                        .verticalScroll(submenuScroll)
                        .padding(horizontal = 5.dp, vertical = 4.dp),
                ) {
                    Column(
                        Modifier.fillMaxWidth().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239), RoundedCornerShape(11.dp))
                            .padding(vertical = 4.dp),
                    ) {
                        when {
                            shownKey == "add" -> {
                                AddPlaylistTypeRows(Modifier.focusRequester(submenuFirst))
                            }
                            shownKey == "options" -> {
                                PlaylistOptionRows(
                                    playlists, settings,
                                    firstAction = Modifier.focusRequester(submenuFirst),
                                    includeUpdateAll = true,
                                )
                            }
                            else -> {
                                val index = playlists.indexOfFirst { "playlist:${it.id}" == shownKey }
                                val playlist = playlists.getOrNull(index)
                                if (playlist != null) {
                                    androidx.compose.runtime.key(playlist.id) {
                                        PlaylistCard(
                                            index, playlist,
                                            active = playlist.id == settings.activePlaylistId,
                                            movable = playlists.size > 1,
                                            onDelete = { onDelete(playlist) },
                                            onUse = {
                                                player.switchPlaylist(playlist.id)
                                                nav.replaceAll(Screen.Player)
                                            },
                                            firstAction = Modifier.focusRequester(submenuFirst),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One second-level row in TV Playlists: focus shows its submenu beside it, Right/OK enters it. */
@Composable
private fun TvSettingsLevelRow(
    label: String,
    caption: String?,
    icon: ImageVector,
    tag: String,
    selected: Boolean,
    modifier: Modifier,
    onFocused: () -> Unit,
    onEnter: () -> Unit,
    onLeft: () -> Unit,
) {
    FocusSurface(
        onClick = onEnter,
        modifier = modifier.tvMenuRow(tag)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else when (e.key) {
                    Key.DirectionRight -> { onEnter(); true }
                    Key.DirectionLeft -> { onLeft(); true }
                    else -> false
                }
            }
            .fillMaxWidth().heightIn(min = if (Tokens.IsTv) 48.dp else 36.dp).testTag(tag),
        container = if (selected) (if (Tokens.IsTv) Tokens.Raised else Color(0xFF3A3D47)) else Color.Transparent,
        focusedContainer = Tokens.PanelFocus,
        shape = RoundedCornerShape(9.dp),
        scale = 1f,
        focusedBorderColor = Color.Transparent,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Tokens.TextSecondary, modifier = Modifier.size(16.dp))
            app.tiviate.ui.components.RowText(label, caption, Modifier.weight(1f))
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = Tokens.TextSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun AddPlaylistTypeRows(firstAction: Modifier = Modifier) {
    val nav = LocalNavigator.current
    NavRow(t("M3U/TXT link"), { nav.push(Screen.AddPlaylist(PlaylistType.M3U_URL)) }, caption = t("Paste an .m3u or .txt playlist web address"), icon = Icons.Rounded.Link, modifier = firstAction)
    NavRow(t("Xtream Codes"), { nav.push(Screen.AddPlaylist(PlaylistType.XTREAM)) }, caption = t("Server, username and password"), icon = Icons.Rounded.Key)
    NavRow(t("Stalker portal"), { nav.push(Screen.AddPlaylist(PlaylistType.STALKER)) }, tag = "add_stalker", caption = t("Portal address and MAC"))
    // Tvheadend is a TV-flavour source only; the phone build keeps its four rows.
    if (app.tiviate.ui.flavorFormFactor == FormFactor.TV) {
        NavRow(t("Tvheadend"), { nav.push(Screen.AddPlaylist(PlaylistType.TVHEADEND)) }, tag = "add_tvheadend", caption = t("Server address and login (password optional)"), icon = Icons.Rounded.SettingsInputAntenna)
    }
    NavRow(t("Local file (.m3u/.txt)"), { nav.push(Screen.AddPlaylist(PlaylistType.M3U_FILE)) }, caption = t("An .m3u or .txt file on this device"), icon = Icons.Rounded.FolderOpen)
}

/**
 * "Update all playlists": really updates every playlist that is on, and says so.
 * The press used to flip the label to "Updating…" and back with no result — a
 * failure (or every playlist being off) looked exactly like nothing happening,
 * and an exception left the row stuck on "Updating…" and dead to further presses.
 */
@Composable
private fun UpdateAllPlaylistsRow(firstAction: Modifier = Modifier) {
    val graph = LocalGraph.current
    var updatingAll by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    // The repository's own count: the local flag reset on leaving Settings, so a
    // second press queued a second full update behind the first, invisibly.
    val syncAllActive by graph.playlists.syncAllActive.collectAsStateWithLifecycle()
    val busy = updatingAll || syncAllActive > 0
    NavRow(if (busy) t("Updating…") else t("Update all playlists"), {
        if (busy && !updatingAll) {
            result = t("Waiting to update…")
        } else if (!updatingAll) {
            updatingAll = true
            result = t("Updating…")
            graph.appScope.launch {
                try {
                    val on = graph.db.playlists().all().filter { it.enabled }
                    if (on.isEmpty()) {
                        result = t("No playlist is on. Turn one on first.")
                    } else {
                        graph.playlists.syncAll()
                        val after = graph.db.playlists().all().filter { p -> on.any { it.id == p.id } }
                        val failed = after.count { it.lastError != null }
                        result = if (failed > 0) {
                            tf("Playlists updated: %d of %d, %d failed. See the playlist for the error.", after.size - failed, after.size, failed)
                        } else {
                            tf("Playlists updated: %d of %d.", after.size, after.size)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    result = tf("Playlist update failed: %s", e.message ?: e.javaClass.simpleName)
                } finally {
                    updatingAll = false
                }
            }
        }
    }, tag = "playlist_update_all", modifier = firstAction, caption = result)
}

@Composable
private fun PlaylistOptionRows(
    playlists: List<PlaylistEntity>,
    settings: AppSettings,
    firstAction: Modifier = Modifier,
    includeUpdateAll: Boolean = false,
) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val updateAllFirst = includeUpdateAll && playlists.size > 1
    if (updateAllFirst) UpdateAllPlaylistsRow(firstAction)
    // Organise from your phone (0.7.4): the page is served only while this panel is open.
    val active = settings.activePlaylistId
    if (active != null) {
        var organising by remember { mutableStateOf(false) }
        NavRow(
            if (organising) t("Stop organising from your phone") else t("Organise from your phone"), { organising = !organising }, tag = "setting_organise_phone", modifier = if (updateAllFirst) Modifier else firstAction,
            caption = t("Hide, rename and move groups and channels from a phone on the same Wi-Fi, or copy this TV's setup to another TV."),
        )
        if (organising) {
            val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
            val organiser = remember(active) {
                app.tiviate.data.PhoneOrganiser(
                    graph.channels, active,
                    backup = { app.tiviate.data.backup.Backup(graph.db, graph.settings, BuildConfig.VERSION_NAME).toJson() },
                    restore = { json ->
                        require(org.json.JSONObject(json).optString("app") in app.tiviate.APP_NAMES) { "Not a ${app.tiviate.APP_NAME} backup" }
                        graph.appScope.launch {
                            restoreJson(graph, json)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { activity?.recreate() }
                        }
                    },
                    addGuide = { url -> graph.playlists.addEpgSource(url) },
                )
            }
            // On a TV the panel opened below the screen, and Down had nothing to move to (Reddit, Tokyotree, 5 Dec 2026):
            // it scrolls into view, again as it grows (the code shows once its server is up).
            val inView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
            var panelHeight by remember { mutableIntStateOf(0) }
            LaunchedEffect(panelHeight) { if (panelHeight > 0) inView.bringIntoView() }
            app.tiviate.ui.components.PhonePanel(
                app.tiviate.data.PhoneLink.Form.ORGANISE, onReceive = {},
                Modifier.fillMaxWidth().bringIntoViewRequester(inView).onSizeChanged { panelHeight = it.height },
                onAsk = organiser::answer,
            )
        }
    }
    Heading(t("Channels"))
    ToggleRow(t("Tidier channel names"), settings.plainChannelNames, {
        val on = !settings.plainChannelNames
        scope.launch { graph.settings.update { it.copy(plainChannelNames = on) }; graph.playlists.applyPlainNames(on) }
    }, tag = "setting_plain_names", modifier = if (updateAllFirst || settings.activePlaylistId != null) Modifier else firstAction, caption = t("Styled letters such as ⓋⒾⓅ or ᴿᴬᵂ become plain, symbols go, and rows like \"##### UK SPORTS #####\" that only separate the list are hidden."))
    ValueRow(t("Sort channels"), settings.channelSort.label, "setting_channel_sort") {
        scope.launch { graph.settings.update { it.copy(channelSort = ChannelSort.entries.after(it.channelSort)) } }
    }
    ToggleRow(t("Number every group 1, 2, 3…"), settings.numberEachGroup, { scope.launch { graph.settings.update { it.copy(numberEachGroup = !it.numberEachGroup) } } }, tag = "setting_number_each_group", caption = t("Each group counts its channels from 1, and the number keys pick from the group you are in. All channels keeps the playlist's numbers."))
    ToggleRow(t("Give a channel's repeats one number"), settings.oneNumberForRepeats, { scope.launch { graph.settings.update { it.copy(oneNumberForRepeats = !it.oneNumberForRepeats) } } }, tag = "setting_one_number_repeats")
    ValueRow(t("Open a playlist on"), settings.openPlaylistOn.label, "setting_open_on") {
        scope.launch { graph.settings.update { it.copy(openPlaylistOn = OpenOn.entries.after(it.openPlaylistOn)) } }
    }
    Heading(t("Guide"))
    ToggleRow(t("Match guides more loosely"), settings.looseGuideMatch, {
        val on = !settings.looseGuideMatch
        scope.launch { graph.settings.update { it.copy(looseGuideMatch = on) }; graph.playlists.relinkGuides(on, settings.guideIdOnly) }
    }, tag = "setting_loose_guide", caption = t("More channels find their guide: \"&\" counts as \"and\", long names one letter apart match, and a channel without a guide takes its other copy's. Hold OK on a channel → Assign guide to fix one."))
    ToggleRow(t("Match guides by channel id only"), settings.guideIdOnly, {
        val on = !settings.guideIdOnly
        scope.launch { graph.settings.update { it.copy(guideIdOnly = on) }; graph.playlists.relinkGuides(settings.looseGuideMatch, on) }
    }, tag = "setting_guide_id_only", caption = t("For a guide made for your list: a channel gets a guide only when its tvg-id is the guide's channel id, never by its name."))
    // Favorites (Reddit, r/Tiviate): their own sort, and numbers 1, 2, 3… for the remote's number keys.
    Heading(t("Favorites"))
    ValueRow(t("Sort favorites"), settings.favoritesSort.label, "setting_favorites_sort") {
        scope.launch { graph.settings.update { it.copy(favoritesSort = listOf(ChannelSort.MANUAL, ChannelSort.NAME, ChannelSort.NUMBER).after(it.favoritesSort)) } }
    }
    ToggleRow(t("Number favorites 1, 2, 3…"), settings.numberFavorites, { scope.launch { graph.settings.update { it.copy(numberFavorites = !it.numberFavorites) } } }, tag = "setting_number_favorites", caption = t("In Favorites the list counts from 1, and the number keys pick from it."))
    Heading(t("Updates"))
    if (Tokens.IsTv) ToggleRow(
        t("Update programme sources on start"), settings.sourceUpdateOnStart,
        { scope.launch { graph.settings.update { it.copy(sourceUpdateOnStart = !it.sourceUpdateOnStart) } } },
        tag = "setting_source_update_on_start",
        caption = t("Every start, all programme sources update in the background. Playback is not held up."),
    )
    ValueRow(t("Update playlists"), settings.playlistUpdate.label, "setting_playlist_update") {
        scope.launch { graph.settings.update { it.copy(playlistUpdate = app.tiviate.data.PlaylistUpdate.entries.after(it.playlistUpdate)) } }
    }
    ToggleRow(t("Don't load hidden groups"), settings.skipHiddenGroups, {
        scope.launch {
            graph.settings.update { it.copy(skipHiddenGroups = !it.skipHiddenGroups) }
            graph.appScope.launch { graph.playlists.syncAll() } // the change shows after a reload
        }
    }, tag = "setting_skip_hidden")
    ToggleRow(t("Update a playlist when switching to it"), settings.updateOnSwitch, { scope.launch { graph.settings.update { it.copy(updateOnSwitch = !it.updateOnSwitch) } } }, tag = "setting_update_on_switch", caption = t("Hidden groups are left out when a playlist loads, guide included: much faster with very big playlists. Showing a group again reloads the playlist."))
}

@Composable
private fun PlaylistCard(index: Int, p: PlaylistEntity, active: Boolean, movable: Boolean, onDelete: () -> Unit, onUse: () -> Unit, firstAction: Modifier = Modifier) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var channels by remember(p.id) { mutableStateOf<Int?>(null) }
    var account by remember(p.id) { mutableStateOf<XtreamAccount?>(null) }
    var syncing by remember(p.id) { mutableStateOf(false) }
    var syncProgress by remember(p.id) { mutableStateOf<String?>(null) }
    var syncResult by remember(p.id) { mutableStateOf<String?>(null) }
    // Queued behind the start-up update (or another playlist's): say so, and don't
    // queue a second full update of the same playlist on another press.
    val updateQueued by graph.playlists.playlistUpdateQueued.collectAsStateWithLifecycle()
    val updateRunning by graph.playlists.playlistUpdateRunning.collectAsStateWithLifecycle()
    val queuedElsewhere = !syncing && (updateQueued[p.id] ?: 0) > 0
    val runningElsewhere = !syncing && (updateRunning[p.id] ?: 0) > 0
    var namesEditor by remember(p.id) { mutableStateOf(false) }
    // Closing these dialogs left nothing focused on TV; return to the row that opened them.
    val namesRow = remember { FocusRequester() }
    val countriesRow = remember { FocusRequester() }
    var wasNames by remember { mutableStateOf(false) }
    LaunchedEffect(namesEditor) { if (!namesEditor && wasNames && Tokens.IsTv) focusSoon(namesRow); wasNames = namesEditor }
    // Choose countries (an imd-tv idea, 0.7.4): offered when the groups name two countries or more.
    var choosingCountries by remember { mutableStateOf(false) }
    var wasCountries by remember { mutableStateOf(false) }
    LaunchedEffect(choosingCountries) { if (!choosingCountries && wasCountries && Tokens.IsTv) focusSoon(countriesRow); wasCountries = choosingCountries }
    // Read again each time the list opens: films and series load after the channels, and the choice changes what is hidden.
    val countries by produceState(emptyMap<String, CountryGroups>(), p.id, p.lastSyncAt, choosingCountries) {
        value = countryGroups(graph, p.id)
    }
    // Its own window over the whole screen: drawn here, inside the scrolling list of settings, the sheet showed only its
    // title and none of the countries.
    var countriesFinish by remember { mutableStateOf<(() -> Unit)?>(null) }
    if (choosingCountries) androidx.compose.ui.window.Dialog(
        { countriesFinish?.invoke() ?: run { choosingCountries = false } },
        androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(app.tiviate.ui.components.LocalRowLeft provides null) { CountriesDialog(p.id, countries, { choosingCountries = false }) { countriesFinish = it } }
    }
    // What to load (an imd-tv idea, 0.7.4): only accounts with films and series offer it.
    var loadChoices by remember { mutableStateOf(false) }
    val titles by remember(p.id) { graph.library.count(p.id) }.collectAsStateWithLifecycle(0)
    // An M3U list with films in it, or with one of the choices turned off (its films are then gone from the count).
    val hasLibrary = titles > 0 || !p.loadLive || !p.loadMovies || !p.loadSeries ||
        remember(p) { p.type == app.tiviate.data.db.PlaylistType.STALKER || runCatching { app.tiviate.data.LibraryRepository.libraryCreds(p) }.getOrNull() != null }
    fun setLoad(live: Boolean = p.loadLive, movies: Boolean = p.loadMovies, series: Boolean = p.loadSeries) = graph.appScope.launch {
        // Same visible progress/result as "Update now": this reload used to run
        // silently, so toggling what to load looked like it did nothing.
        syncing = true
        syncResult = null
        syncProgress = t("Updating…")
        try {
            graph.playlists.setLoad(p.id, live, movies, series)
            var loaded = 0
            graph.playlists.sync(p.id).collect { progress ->
                when (progress) {
                    is app.tiviate.data.SyncProgress.Channels -> {
                        loaded = progress.count
                        syncProgress = tf("Updating playlist… %d channels", progress.count)
                    }
                    is app.tiviate.data.SyncProgress.Guide ->
                        syncProgress = tf("Updating guide… %d programmes", progress.programmes)
                    is app.tiviate.data.SyncProgress.Failed ->
                        syncResult = tf("Playlist update failed: %s", t(progress.message))
                    app.tiviate.data.SyncProgress.Done ->
                        syncResult = tf("Playlist updated: %d channels.", loaded)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            syncResult = tf("Playlist update failed: %s", e.message ?: e.javaClass.simpleName)
        } finally {
            syncing = false
            syncProgress = null
        }
    }
    // Lock with the PIN: what changes this playlist asks for the PIN first ([pinThen] runs once it is right).
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    val unlocked by graph.player.unlocked.collectAsStateWithLifecycle()
    val locked = Parental.playlistLocked(settings, p.id)
    var pinThen by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guarded(then: () -> Unit) { if (locked && !unlocked) pinThen = then else then() }
    // No PIN yet: one is chosen (typed twice) and the playlist locked with it. null = not choosing, "" = the first time.
    var newPin by remember { mutableStateOf<String?>(null) }
    var lockNote by remember { mutableStateOf<String?>(null) }
    pinThen?.let { then ->
        PinWindow(t("This playlist is locked. Enter the PIN"), { pin -> Parental.matches(settings, pin).also { if (it) { graph.player.unlock(); pinThen = null; then() } } }) { pinThen = null }
    }
    newPin?.let { firstPin ->
        if (firstPin.isEmpty()) PinWindow(t("Choose a 4-digit PIN"), { pin -> newPin = pin; true }) { newPin = null }
        else PinWindow(t("Enter the same PIN again"), { pin ->
            if (pin == firstPin) {
                graph.appScope.launch { graph.settings.update { it.copy(pinHash = Parental.hash(pin), lockedPlaylists = it.lockedPlaylists + p.id.toString()) } }
                graph.player.unlock()
                lockNote = t("PIN saved")
            } else {
                lockNote = t("The PINs didn't match. Try again.")
            }
            newPin = null
            true
        }) { newPin = null }
    }
    var prefixes by remember(p.id, p.namePrefixes) { mutableStateOf(p.namePrefixes.orEmpty()) }
    var suffixes by remember(p.id, p.nameSuffixes) { mutableStateOf(p.nameSuffixes.orEmpty()) }
    LaunchedEffect(p.id, p.lastSyncAt) {
        channels = graph.playlists.channelCount(p.id)
        if (p.type != PlaylistType.M3U_FILE) account = graph.playlists.xtreamAccount(p.id)
    }
    val typeIcon = when (p.type) {
        PlaylistType.M3U_URL -> Icons.Rounded.Link
        PlaylistType.M3U_FILE -> Icons.Rounded.FolderOpen
        PlaylistType.XTREAM -> Icons.Rounded.Dns
        PlaylistType.STALKER -> Icons.Rounded.Router
        PlaylistType.TVHEADEND -> Icons.Rounded.SettingsInputAntenna
    }
    // Design A: the playlist is one panel of rows in the Settings list (they group by themselves): what it is first,
    // then each action as a row with a › that Down reaches, instead of a block of small buttons.
    Column(Modifier.fillMaxWidth().layoutId(GroupedRow).padding(if (Tokens.IsTv) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (Tokens.IsTv) 7.dp else 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (Tokens.IsTv) 8.dp else 14.dp)) {
            Box(Modifier.size(if (Tokens.IsTv) 34.dp else 48.dp).background(Tokens.BrandGradient, CircleShape), contentAlignment = Alignment.Center) {
                Icon(typeIcon, contentDescription = null, tint = Tokens.Text, modifier = Modifier.size(if (Tokens.IsTv) 17.dp else 24.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(p.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = if (Tokens.IsTv) 14.sp else 19.sp, fontWeight = FontWeight.Bold))
                    if (active) Text(t("Active"), style = TextStyle(color = Tokens.Background, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold), modifier = Modifier.background(Tokens.Cyan, Tokens.PillShape).padding(horizontal = 10.dp, vertical = 2.dp))
                    if (!p.enabled) Text(t("Off"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold), modifier = Modifier.background(Tokens.TextSecondary.copy(alpha = 0.35f), Tokens.PillShape).padding(horizontal = 10.dp, vertical = 2.dp).testTag("playlist_off_$index"))
                }
                Text(
                    when (p.type) {
                        PlaylistType.M3U_URL -> t("M3U/TXT link")
                        PlaylistType.M3U_FILE -> t("Local file (.m3u/.txt)")
                        PlaylistType.XTREAM -> t("Xtream Codes")
                        PlaylistType.STALKER -> t("Stalker portal")
                        PlaylistType.TVHEADEND -> t("Tvheadend")
                    },
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            channels?.let { InfoChip(Icons.Rounded.LiveTv, "$it") }
            p.lastSyncAt?.let { InfoChip(Icons.Rounded.Sync, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, app.tiviate.ui.I18n.locale).format(Date(it))) }
            account?.let { a ->
                a.status?.let { InfoChip(Icons.Rounded.VerifiedUser, it, if (it.equals("Active", ignoreCase = true)) Tokens.Cyan else Tokens.Danger) }
                a.expiresAtMs?.let { exp ->
                    val days = ((exp - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
                    InfoChip(Icons.Rounded.Event, tf("Expires %s", DateFormat.getDateInstance(DateFormat.MEDIUM, app.tiviate.ui.I18n.locale).format(Date(exp))) + "  ·  " + tf("%d days", days), if (days < 7) Tokens.Danger else Tokens.TextSecondary)
                }
                a.maxConnections?.let { InfoChip(Icons.Rounded.Devices, "${a.activeConnections ?: 0}/$it") }
            }
        }
        p.lastError?.let { Text(t(it), style = TextStyle(color = Tokens.Danger, fontSize = Tokens.CaptionSize)) }
    }
    if (!active && p.enabled) NavRow(t("Use this playlist"), onUse, tag = "playlist_use_$index", icon = Icons.Rounded.PlayArrow, modifier = firstAction)
    // The progress and the result stay on the row: the press used to flip the label
    // to "Updating…" and back, discarding every progress/failed/done event, so a
    // real update, a queued one and a failed one all looked like nothing happened.
    NavRow(
        when {
            syncing -> syncProgress ?: t("Updating…")
            queuedElsewhere -> t("Waiting to update…")
            runningElsewhere -> t("Updating…")
            else -> t("Update now")
        },
        {
        if (queuedElsewhere || runningElsewhere) {
            syncResult = t("Waiting to update…")
        } else if (!syncing) {
            syncing = true
            syncResult = null
            syncProgress = t("Updating…")
            graph.appScope.launch {
                var loaded = 0
                try {
                    // Immediate update = programme source only, never the EPG.
                    graph.playlists.sync(p.id, includeGuide = false).collect { progress ->
                        when (progress) {
                            is app.tiviate.data.SyncProgress.Channels -> {
                                loaded = progress.count
                                syncProgress = tf("Updating playlist… %d channels", progress.count)
                            }
                            is app.tiviate.data.SyncProgress.Guide ->
                                syncProgress = tf("Updating guide… %d programmes", progress.programmes)
                            is app.tiviate.data.SyncProgress.Failed ->
                                syncResult = tf("Playlist update failed: %s", t(progress.message))
                            app.tiviate.data.SyncProgress.Done ->
                                syncResult = tf("Playlist updated: %d channels.", loaded)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    syncResult = tf("Playlist update failed: %s", e.message ?: e.javaClass.simpleName)
                } finally {
                    syncing = false
                    syncProgress = null
                }
            }
        }
    }, tag = "playlist_refresh_$index", icon = Icons.Rounded.Refresh, modifier = if (!active && p.enabled) Modifier else firstAction, caption = syncResult)
    NavRow(t("Edit"), { guarded { nav.push(Screen.AddPlaylist(p.type, editId = p.id)) } }, tag = "playlist_edit_$index", icon = Icons.Rounded.Edit)
    // This playlist's EPG: automatic, none, or any one of the listed sources (shared
    // links are downloaded once, however many playlists pick them).
    val epgSources by graph.playlists.epgSources.collectAsStateWithLifecycle(emptyList())
    var pickingEpg by remember(p.id) { mutableStateOf(false) }
    val epgRow = remember { FocusRequester() }
    var wasPickingEpg by remember { mutableStateOf(false) }
    LaunchedEffect(pickingEpg) { if (!pickingEpg && wasPickingEpg && Tokens.IsTv) focusSoon(epgRow); wasPickingEpg = pickingEpg }
    val ownEpg = epgSources.firstOrNull { it.id == p.autoEpgSourceId }
        ?: epgSources.firstOrNull { it.origin == EpgOrigin.AUTO && it.playlistId == p.id }
    val epgChoiceLabel = when {
        p.epgSourceId == -1L -> t("No EPG")
        p.epgSourceId != null -> epgSources.firstOrNull { it.id == p.epgSourceId }?.let { t("Manual") + " · " + it.name } ?: t("Automatic")
        ownEpg != null -> t("Automatic") + " · " + ownEpg.name
        else -> t("Automatic")
    }
    ValueRow(
        t("EPG for this playlist"), epgChoiceLabel, "playlist_epg_$index",
        modifier = Modifier.focusRequester(epgRow).onPreviewKeyEvent { e ->
            // Right enters the choice like OK (the settings row chain would otherwise
            // just step to the next row, leaving the choice unreachable by Right).
            if (Tokens.IsTv && e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { pickingEpg = true; true } else false
        },
    ) { pickingEpg = true }
    if (pickingEpg) {
        fun pick(choice: Long?) {
            pickingEpg = false
            graph.appScope.launch {
                graph.playlists.setPlaylistEpgChoice(p.id, choice, graph.settings.latest.looseGuideMatch, graph.settings.latest.guideIdOnly)
                if (choice != -1L) runCatching { graph.playlists.refreshGuide(p.id) }
            }
        }
        // Its own window over the whole screen: drawn inline in the scrolling
        // settings panel the choice list fell below the panel edge — title and
        // message showed, the rows did not, and the remote seemed dead.
        androidx.compose.ui.window.Dialog(
            { pickingEpg = false },
            androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
        app.tiviate.ui.player.ChoiceDialog(
            title = t("Choose EPG"),
            choices = listOf(
                app.tiviate.ui.player.Choice(t("Automatic (its own guide and added links)"), p.epgSourceId == null) { pick(null) },
                app.tiviate.ui.player.Choice(t("No EPG"), p.epgSourceId == -1L) { pick(-1L) },
            ) + epgSources.map { source ->
                app.tiviate.ui.player.Choice(
                    t("Manual") + " · " + source.name + if (source.origin == EpgOrigin.AUTO) "  (" + t("from playlist") + ")" else "",
                    p.epgSourceId == source.id,
                    detail = source.url,
                ) { pick(source.id) }
            },
            message = t("The same link is one shared source, downloaded once for every playlist that uses it."),
            tag = "playlist_epg_dialog_$index",
            onDismiss = { pickingEpg = false },
            large = true,
        )
        }
    }
    NavRow(t("Names editor"), { guarded { namesEditor = true } }, tag = "playlist_names_$index", icon = Icons.Rounded.TextFields, modifier = Modifier.focusRequester(namesRow))
    // Reddit (ariadri): in the scrolling list the remote couldn't get from the fields to Apply. Its own window, as
    // "Choose countries": the fields and the buttons together, Back cancels.
    if (namesEditor) androidx.compose.ui.window.Dialog(
        { namesEditor = false },
        androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(app.tiviate.ui.components.LocalRowLeft provides null) {
            val first = remember { androidx.compose.ui.focus.FocusRequester() }
            val apply = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { app.tiviate.ui.player.focusSoon(first) }
            app.tiviate.ui.organise.DialogFrame(t("Names editor"), "names_editor_$index", onDismiss = { namesEditor = false }) {
                Caption(t("Remove these from the start and end of channel names, separated by commas — for example \"UK:, IN |\" and \"| FHD, HEVC\"."))
                TvTextField(t("Prefixes to remove"), prefixes, { prefixes = it }, Modifier.focusRequester(first), tag = "names_prefixes_$index")
                // Down from the wide field went to Cancel, the button nearer its middle: Apply is the one wanted.
                TvTextField(t("Suffixes to remove"), suffixes, { suffixes = it }, Modifier.focusProperties { down = apply }, tag = "names_suffixes_$index")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionButton(t("Apply"), {
                        namesEditor = false
                        scope.launch { graph.playlists.setNameEditor(p.id, prefixes, suffixes) }
                    }, primary = true, tag = "names_apply_$index", modifier = Modifier.focusRequester(apply))
                    ActionButton(t("Cancel"), { namesEditor = false; prefixes = p.namePrefixes.orEmpty(); suffixes = p.nameSuffixes.orEmpty() }, tag = "names_cancel_$index")
                }
            }
        }
    }
    if (hasLibrary) {
        NavRow(
            t("What to load"), { guarded { loadChoices = !loadChoices } }, tag = "playlist_load_$index", icon = Icons.Rounded.Tune,
            caption = if (loadChoices) t("Turn off what you don't watch from this account: it loads faster and uses less storage. The playlist updates now.") else null,
        )
        if (loadChoices) {
            ToggleRow(t("Live TV"), p.loadLive, { setLoad(live = !p.loadLive) }, tag = "playlist_load_live_$index")
            ToggleRow(t("Movies"), p.loadMovies, { setLoad(movies = !p.loadMovies) }, tag = "playlist_load_movies_$index")
            ToggleRow(t("Series"), p.loadSeries, { setLoad(series = !p.loadSeries) }, tag = "playlist_load_series_$index")
        }
    }
    if (countries.size > 1) NavRow(t("Choose countries"), { guarded { choosingCountries = true } }, tag = "playlist_countries_$index", icon = Icons.Rounded.Public, modifier = Modifier.focusRequester(countriesRow))
    ToggleRow(t("Lock with the PIN"), locked, {
        lockNote = null
        when {
            settings.pinHash == null -> newPin = ""
            locked -> guarded { graph.appScope.launch { graph.settings.update { it.copy(lockedPlaylists = it.lockedPlaylists - p.id.toString()) } } }
            else -> graph.appScope.launch { graph.settings.update { it.copy(lockedPlaylists = it.lockedPlaylists + p.id.toString()) } }
        }
    }, tag = "playlist_lock_$index", icon = Icons.Rounded.Lock, caption = lockNote ?: if (settings.pinHash == null) {
        t("You choose a PIN first. Then switching to this playlist, playing its channels and changing it here ask for the PIN.")
    } else {
        t("Switching to this playlist, playing its channels and changing it here ask for the PIN.")
    })
    if (!active) NavRow(if (p.enabled) t("Turn off") else t("Turn on"), { guarded { scope.launch { graph.playlists.setEnabled(p.id, !p.enabled) } } }, tag = "playlist_enabled_$index", icon = Icons.Rounded.PowerSettingsNew)
    if (movable) {
        // Always shown (a no-op at the ends) so the focused row never vanishes on TV.
        NavRow(t("Move up"), { scope.launch { graph.playlists.move(p.id, up = true) } }, tag = "playlist_up_$index", icon = Icons.Rounded.ArrowUpward)
        NavRow(t("Move down"), { scope.launch { graph.playlists.move(p.id, up = false) } }, tag = "playlist_down_$index", icon = Icons.Rounded.ArrowDownward)
    }
    NavRow(t("Delete"), { guarded(onDelete) }, tag = "playlist_delete_$index", icon = Icons.Rounded.Delete, danger = true)
    Box(Modifier) // ends this playlist's panel: the next playlist gets its own
}

/** The PIN pad in its own window over Settings: inside the scrolling list of settings it would be cut to the list. */
@Composable
private fun PinWindow(title: String, onPin: (String) -> Boolean, onCancel: () -> Unit) = androidx.compose.ui.window.Dialog(
    onCancel, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
) {
    androidx.compose.runtime.CompositionLocalProvider(app.tiviate.ui.components.LocalRowLeft provides null) { PinDialog(title, onPin, onCancel) }
}

@Composable
private fun GuideSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val sources by graph.playlists.epgSources.collectAsStateWithLifecycle(emptyList())
    val playlists by graph.playlists.playlists.collectAsStateWithLifecycle(emptyList())
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var url by remember { mutableStateOf("") }
    var unguided by remember { mutableStateOf<List<app.tiviate.data.db.ChannelEntity>?>(null) }
    var assigning by remember { mutableStateOf<app.tiviate.data.db.ChannelEntity?>(null) }
    assigning?.let { ch ->
        app.tiviate.ui.organise.AssignGuideDialog(ch, onDismiss = { assigning = null }) {
            assigning = null
            scope.launch { unguided = graph.db.channels().withoutGuide(ch.playlistId) }
        }
        return
    }
    val manualSources = sources.count { it.origin == EpgOrigin.MANUAL }
    if (Tokens.IsTv) {
        TvGuideSection(
            sources = sources,
            playlists = playlists,
            settings = settings,
            url = url,
            onUrl = { url = it },
            unguided = unguided,
            onUnguided = { unguided = it },
            onAssign = { assigning = it },
        )
        return
    }
    SectionColumn {
        Heading(t("TV guide sources"))
        Caption(t("The guide from your playlist is added automatically. Add more XMLTV links (plain, .gz or .xz) to fill gaps."))
        Caption(t("Every playlist's guide is listed here. The same link is one shared source, downloaded once; any source can be removed, and each playlist can pick its EPG in its own settings."))
        // Design A: one panel per guide. Its switch turns it on or off (GitHub #54: the playlist's own guide can step
        // aside for one the viewer added); the rows under it adjust, rename, remove and order it.
        sources.forEach { s ->
            androidx.compose.runtime.key(s.id) { EpgSourceRows(s, settings, manualSources, playlists) }
            Box(Modifier) // ends this guide's panel: the next guide gets its own
        }
        if (manualSources > 1) Caption(t("When two guide links have the same channel, the higher one wins (from the next guide update)."))
        AddGuideLinkRows(url, onUrl = { url = it })
        UpdateGuideRows(settings, url, { url = it }, unguided, { unguided = it }, onAssign = { assigning = it })
        Heading(t("Updates"))
        GuideOptionRows(settings)
    }
}



/**
 * TV EPG, the same pattern as Playlists: the second level is only the guide sources,
 * "Add a guide link", "Update guide now" and the guide options, all at the same level.
 * Submenus stay hidden while the first level holds focus; on this level the focused item's
 * submenu shows beside it as a preview. Right (or OK) enters it at its topmost row, Left or
 * Back returns here, and Left here returns to the first level. Phones keep the old column.
 */
@Composable
private fun TvGuideSection(
    sources: List<app.tiviate.data.db.EpgSourceEntity>,
    playlists: List<PlaylistEntity>,
    settings: AppSettings,
    url: String,
    onUrl: (String) -> Unit,
    unguided: List<app.tiviate.data.db.ChannelEntity>?,
    onUnguided: (List<app.tiviate.data.db.ChannelEntity>?) -> Unit,
    onAssign: (app.tiviate.data.db.ChannelEntity) -> Unit,
) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val inSecond = LocalSectionAutoFocus.current
    val leftExit = LocalSectionLeftExit.current
    val manualSources = sources.count { it.origin == EpgOrigin.MANUAL }
    val keys = sources.map { "source:${it.id}" } + listOf("add", "update", "options")
    var focusedKey by remember { mutableStateOf(SettingsMemory.tvGuideKey?.takeIf { it in keys } ?: keys.first()) }
    var shownKey by remember { mutableStateOf(focusedKey) }
    var entered by remember { mutableStateOf(SettingsMemory.tvGuideEntered && inSecond) }
    androidx.compose.runtime.SideEffect {
        SettingsMemory.tvGuideKey = focusedKey
        SettingsMemory.tvGuideEntered = entered
    }
    val rowRequesters = remember { mutableMapOf<String, FocusRequester>() }
    fun rowRequester(key: String) = rowRequesters.getOrPut(key) { FocusRequester() }
    val submenuFirst = remember { FocusRequester() }
    val submenuScroll = rememberScrollState()
    val leftGuard = remember { mutableStateOf(0) }
    // Up/Down walk each level's rows row by row and wrap (see TvRowChain).
    val listChain = remember { TvRowChain() }
    val submenuChain = remember { TvRowChain() }

    LaunchedEffect(keys) {
        if (focusedKey !in keys) {
            focusedKey = keys.first()
            shownKey = focusedKey
            entered = false
            if (inSecond) focusRetry(rowRequester(focusedKey))
        }
    }
    LaunchedEffect(focusedKey, entered, inSecond) {
        if (inSecond && !entered && shownKey != focusedKey) {
            kotlinx.coroutines.delay(90)
            if (inSecond && !entered) shownKey = focusedKey
        }
    }
    // A preview starts at its top: the shared scroll state kept the previous item's
    // offset, so the next preview showed its middle with the top rows cut off.
    LaunchedEffect(shownKey) { if (!entered) submenuScroll.scrollTo(0) }
    var wasInSecond by remember { mutableStateOf(inSecond) }
    LaunchedEffect(inSecond) {
        // Right from the first level lands on this level's topmost item (see Playlists).
        val entering = inSecond && !wasInSecond
        wasInSecond = inSecond
        if (inSecond) {
            if (entering && !(entered && app.tiviate.ui.components.TvMenuFocus.lastTag != null)) {
                focusedKey = keys.first()
                shownKey = focusedKey
                entered = false
            }
            if (!(entered && app.tiviate.ui.components.TvMenuFocus.lastTag != null)) {
                focusRetry(rowRequester(focusedKey))
            }
        } else entered = false
    }
    fun enter(key: String) {
        app.tiviate.ui.components.TvMenuFocus.lastTag = null
        focusedKey = key
        shownKey = key
        entered = true
        scope.launch {
            // Right/OK into the submenu lands on its topmost row; retry until the focus
            // actually takes, as in Playlists (one failed try left Right doing nothing).
            submenuScroll.scrollTo(0)
            repeat(60) {
                if (!entered || focusedKey != key || submenuChain.hasFocus()) return@launch
                submenuChain.focusFirst()
                kotlinx.coroutines.delay(16)
            }
            if (entered && focusedKey == key && !submenuChain.hasFocus()) submenuFirst.tryFocus()
        }
    }
    fun backToList() {
        entered = false
        val key = focusedKey
        scope.launch {
            repeat(60) {
                if (entered || focusedKey != key || listChain.hasFocus()) return@launch
                if (rowRequester(key).tryFocus()) return@launch
                kotlinx.coroutines.delay(16)
            }
        }
    }
    // Down past the submenu's last row / Up past its first continues to the
    // same-level item below/above this one (wrapping the list), as in Folded groups.
    fun exitToSibling(delta: Int): Boolean {
        val at = keys.indexOf(focusedKey)
        if (at < 0 || keys.isEmpty()) return false
        val target = keys[(at + delta).mod(keys.size)]
        entered = false
        focusedKey = target
        shownKey = target
        scope.launch {
            repeat(60) {
                if (entered || focusedKey != target || listChain.hasFocus()) return@launch
                if (rowRequester(target).tryFocus()) return@launch
                kotlinx.coroutines.delay(16)
            }
        }
        return true
    }
    androidx.activity.compose.BackHandler(enabled = entered && inSecond && SettingsMemory.tvEnteredGroups.isEmpty()) { backToList() }

    // Same-level list width from its longest label (guide source names included).
    val sourceLabels = remember(sources, app.tiviate.ui.I18n.current) { sources.map { it.name } + listOf(t("Add a guide link"), t("Update guide now"), t("Options")) }
    val listWidth = menuWidthFor(
        sourceLabels,
        fontSize = 16.sp, fontWeight = FontWeight.Medium,
        extra = 76.dp, min = 140.dp, max = 210.dp,
    )
    Row(Modifier.fillMaxSize()) {
        Column(
            (if (inSecond) Modifier.width(listWidth) else Modifier.weight(1f))
                .fillMaxHeight()
                .tvRowChainKeys(listChain)
                .tvCycleFocus(leftExit)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 5.dp, vertical = 4.dp),
        ) {
            androidx.compose.runtime.CompositionLocalProvider(LocalTvRowChain provides listChain) {
            Column(
                Modifier.fillMaxWidth().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239), RoundedCornerShape(11.dp))
                    .padding(vertical = 4.dp),
            ) {
                sources.forEachIndexed { i, source ->
                    val key = "source:${source.id}"
                    androidx.compose.runtime.key(source.id) {
                        TvSettingsLevelRow(
                            label = source.name,
                            caption = listOfNotNull(
                                t("from playlist").takeIf { source.origin == EpgOrigin.AUTO },
                                playlists.count { app.tiviate.data.sync.EpgUrls.uses(it, source) }
                                    .takeIf { it > 0 }?.let { tf("Used by %d playlists", it) },
                                if (source.enabled) t("On") else t("Off"),
                                source.lastSyncAt?.let {
                                    tf(
                                        "Updated %s",
                                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, app.tiviate.ui.I18n.locale).format(Date(it)),
                                    )
                                } ?: t("Not updated yet"),
                            ).joinToString(" · "),
                            icon = Icons.Rounded.CalendarMonth,
                            tag = "epg_source_menu_$i",
                            selected = inSecond && shownKey == key,
                            modifier = Modifier.focusRequester(rowRequester(key)),
                            onFocused = { focusedKey = key },
                            onEnter = { enter(key) },
                            onLeft = { leftExit?.invoke() },
                        )
                    }
                }
                TvSettingsLevelRow(
                    label = t("Add a guide link"),
                    caption = null,
                    icon = Icons.Rounded.Link,
                    tag = "epg_add_menu",
                    selected = inSecond && shownKey == "add",
                    modifier = Modifier.focusRequester(rowRequester("add")),
                    onFocused = { focusedKey = "add" },
                    onEnter = { enter("add") },
                    onLeft = { leftExit?.invoke() },
                )
                TvSettingsLevelRow(
                    label = t("Update guide now"),
                    caption = null,
                    icon = Icons.Rounded.Refresh,
                    tag = "epg_update_menu",
                    selected = inSecond && shownKey == "update",
                    modifier = Modifier.focusRequester(rowRequester("update")),
                    onFocused = { focusedKey = "update" },
                    onEnter = { enter("update") },
                    onLeft = { leftExit?.invoke() },
                )
                TvSettingsLevelRow(
                    label = t("Options"),
                    caption = null,
                    icon = Icons.Rounded.Tune,
                    tag = "epg_options_menu",
                    selected = inSecond && shownKey == "options",
                    modifier = Modifier.focusRequester(rowRequester("options")),
                    onFocused = { focusedKey = "options" },
                    onEnter = { enter("options") },
                    onLeft = { leftExit?.invoke() },
                )
            }
            }
            if (manualSources > 1) {
                Caption(t("When two guide links have the same channel, the higher one wins (from the next guide update)."))
            }
        }
        if (inSecond) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239)))
            androidx.compose.runtime.CompositionLocalProvider(
                app.tiviate.ui.components.LocalSettingsMenuLevel provides 3,
                app.tiviate.ui.components.LocalRowLeft provides rowRequester(focusedKey),
                app.tiviate.ui.components.LocalSettingsLeftGuard provides leftGuard,
                LocalTvRowChain provides submenuChain,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .onPreviewKeyEvent { e ->
                            if (entered && leftGuard.value == 0 &&
                                e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft
                            ) {
                                backToList(); true
                            } else false
                        }
                        // Up/Down walk the submenu's rows; a text field being edited raises
                        // the guard and keeps Up/Down for leaving the field.
                        .onPreviewKeyEvent { e ->
                            if (!entered || leftGuard.value != 0 || e.type != KeyEventType.KeyDown) false
                            else when (e.key) {
                                Key.DirectionDown -> submenuChain.moveBounded(1) || exitToSibling(1)
                                Key.DirectionUp -> submenuChain.moveBounded(-1) || exitToSibling(-1)
                                else -> false
                            }
                        }
                        // Leaf row in the deepest level: Right flips to the main side
                        // menu, focus on TV (a child-page row / same-row control /
                        // field being edited keeps Right, as in SectionColumn).
                        .onKeyEvent { e ->
                            if (entered && leftGuard.value == 0 && e.type == KeyEventType.KeyDown &&
                                e.key == Key.DirectionRight && submenuChain.hasFocus() &&
                                !submenuChain.hasSameRowRight()
                            ) { flipToMainMenuTv(nav); true } else false
                        }
                        .tvCycleFocus({ backToList() }) { entered && leftGuard.value == 0 && submenuChain.move(1) }
                        .then(if (entered) Modifier else Modifier.focusProperties { canFocus = false })
                        .verticalScroll(submenuScroll)
                        .padding(horizontal = 5.dp, vertical = 4.dp),
                ) {
                    Column(
                        Modifier.fillMaxWidth().background(if (Tokens.IsTv) Tokens.Surface else Color(0xFF303239), RoundedCornerShape(11.dp))
                            .padding(vertical = 4.dp),
                    ) {
                        when {
                            shownKey == "add" -> {
                                Caption(t("The guide from your playlist is added automatically. Add more XMLTV links (plain, .gz or .xz) to fill gaps."))
                                Caption(t("Every playlist's guide is listed here. The same link is one shared source, downloaded once; any source can be removed, and each playlist can pick its EPG in its own settings."))
                                AddGuideLinkRows(url, onUrl, Modifier.focusRequester(submenuFirst))
                            }
                            shownKey == "update" -> {
                                UpdateGuideRows(
                                    settings, url, onUrl, unguided, onUnguided,
                                    firstAction = Modifier.focusRequester(submenuFirst),
                                    onAssign = onAssign,
                                )
                            }
                            shownKey == "options" -> {
                                GuideOptionRows(settings, Modifier.focusRequester(submenuFirst))
                            }
                            else -> {
                                val source = sources.firstOrNull { "source:${it.id}" == shownKey }
                                if (source != null) {
                                    androidx.compose.runtime.key(source.id) {
                                        EpgSourceRows(
                                            source, settings, manualSources, playlists,
                                            firstAction = Modifier.focusRequester(submenuFirst),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpgSourceRows(
    s: app.tiviate.data.db.EpgSourceEntity,
    settings: AppSettings,
    manualSources: Int,
    playlists: List<PlaylistEntity> = emptyList(),
    firstAction: Modifier = Modifier,
) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val updated = s.lastSyncAt?.let { tf("Updated %s", DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, app.tiviate.ui.I18n.locale).format(Date(it))) } ?: t("Not updated yet")
    ToggleRow(
        s.name + if (s.origin == EpgOrigin.AUTO) "  (" + t("from playlist") + ")" else "",
        s.enabled,
        { scope.launch { graph.playlists.setEpgSourceEnabled(s.id, !s.enabled, settings.looseGuideMatch, settings.guideIdOnly) } },
        tag = "epg_enabled_${s.id}", modifier = firstAction,
        // A playlist's guide can be a list of many links: the first, and how many more (all of them filled a phone's screen).
        caption = if (s.url.startsWith(app.tiviate.data.sync.EpgSyncer.PORTAL_GUIDE)) t("Stalker portal") + "\n" + updated
        else s.url.split(',').map { it.trim() }.filter { it.isNotEmpty() }.let { links ->
            XtreamUrls.redact(links.firstOrNull() ?: s.url) + if (links.size > 1) "  +${links.size - 1}" else ""
        } + "\n" + updated +
            playlists.count { app.tiviate.data.sync.EpgUrls.uses(it, s) }
                .takeIf { it > 0 }?.let { "\n" + tf("Used by %d playlists", it) }.orEmpty(),
    )
    s.lastError?.let { InfoRow(t(it), color = Tokens.Danger) } // known errors are translated
    // A guide in the wrong time zone: move all its programmes by an hour at a time.
    StepperRow(
        tf("Time offset: %s", offsetLabel(s.timeOffsetMin)), "epg_offset_${s.id}",
        "−" + tf("%d h", 1), "epg_offset_minus_${s.id}", { scope.launch { graph.channels.setEpgOffset(s.id, s.timeOffsetMin - 60) } },
        "+" + tf("%d h", 1), "epg_offset_plus_${s.id}", { scope.launch { graph.channels.setEpgOffset(s.id, s.timeOffsetMin + 60) } },
    )
    var renaming by remember(s.id) { mutableStateOf(false) }
    var newName by remember(s.id, s.name) { mutableStateOf(s.name) }
    // Renaming replaces the focused Rename row with the field, and Save replaces it back:
    // without this the focus was lost both ways on TV.
    val renameField = remember { FocusRequester() }
    val renameRow = remember { FocusRequester() }
    var wasRenaming by remember(s.id) { mutableStateOf(false) }
    LaunchedEffect(renaming) {
        if (Tokens.IsTv && renaming) focusSoon(renameField)
        else if (Tokens.IsTv && wasRenaming) focusSoon(renameRow)
        wasRenaming = renaming
    }
    if (renaming) {
        TvTextField(t("Source name"), newName, { newName = it }, Modifier.focusRequester(renameField), tag = "epg_name_${s.id}")
        ActionButton(t("Save name"), { renaming = false; scope.launch { graph.playlists.renameEpgSource(s.id, newName) } }, tag = "epg_name_save_${s.id}")
    } else {
        NavRow(t("Rename"), { renaming = true }, tag = "epg_rename_${s.id}", modifier = Modifier.focusRequester(renameRow))
    }
    // Any listed source can go, a playlist's own guide included; the playlists stay.
    NavRow(
        t("Remove"),
        { scope.launch { graph.playlists.deleteEpgSource(s.id, settings.looseGuideMatch, settings.guideIdOnly) } },
        tag = "epg_remove_${s.id}", danger = true,
        caption = t("Deleting removes this EPG for every playlist that uses it. The playlists stay."),
    )
    if (s.origin == EpgOrigin.MANUAL && manualSources > 1) {
        NavRow(t("Move up"), { scope.launch { graph.playlists.moveEpgSource(s.id, up = true) } }, tag = "epg_up_${s.id}")
        NavRow(t("Move down"), { scope.launch { graph.playlists.moveEpgSource(s.id, up = false) } }, tag = "epg_down_${s.id}")
    }
}

@Composable
private fun AddGuideLinkRows(url: String, onUrl: (String) -> Unit, firstAction: Modifier = Modifier) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var addResult by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvTextField(t("Add a guide link"), url, onUrl, Modifier.weight(1f).then(firstAction), tag = "epg_url", hint = "http://…/guide.xml.gz")
        ActionButton(t("Add"), {
            val link = url.trim()
            // A press with an empty or non-web link used to do nothing at all, silently.
            if (link.startsWith("http://", ignoreCase = true) || link.startsWith("https://", ignoreCase = true)) {
                scope.launch {
                    addResult = runCatching { graph.playlists.addEpgSource(link) }.fold(
                        onSuccess = { onUrl(""); t("Guide link added. Update the guide to load it.") },
                        onFailure = { e -> tf("Guide update failed: %s", e.message ?: e.javaClass.simpleName) },
                    )
                }
            } else {
                addResult = t("Enter an address starting with http:// or https://")
            }
        }, Modifier.padding(bottom = 4.dp), tag = "epg_add")
    }
    addResult?.let { Caption(it) }
    // TV: typing a long guide link with the remote is slow, so the same phone page as
    // playlists/keys (QR code + code) takes it; the panel is served only while open.
    if (Tokens.IsTv) {
        var fromPhone by remember { mutableStateOf(false) }
        NavRow(
            if (fromPhone) t("Stop adding from your phone") else t("Add a guide link from your phone"),
            { fromPhone = !fromPhone }, tag = "epg_add_phone",
            caption = t("Scan the QR code with your phone and paste the guide link there."),
        )
        if (fromPhone) {
            // Its own full-screen window, like the EPG chooser above: inline in the
            // narrow scrolling submenu the panel folded over itself on device (two QR
            // codes, steps on top of each other) and the bringIntoView/onSizeChanged
            // loop made the screen flicker as the panel height kept changing.
            androidx.compose.ui.window.Dialog(
                { fromPhone = false },
                androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.width(560.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Focus starts at the top, not on Cancel: on a short screen the
                        // bring-into-view scrolled the QR code off the top with no way back.
                        val topFocus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { app.tiviate.ui.player.focusSoon(topFocus) }
                        Spacer(Modifier.fillMaxWidth().height(1.dp).focusRequester(topFocus).focusable())
                        app.tiviate.ui.components.PhonePanel(
                            app.tiviate.data.PhoneLink.Form.GUIDE, { f ->
                                val link = f["guide"]?.trim().orEmpty()
                                if (link.startsWith("http://", ignoreCase = true) || link.startsWith("https://", ignoreCase = true)) {
                                    graph.playlists.addEpgSource(link); onUrl(""); fromPhone = false
                                } else if (link.isNotEmpty()) { onUrl(link); fromPhone = false }
                            },
                            Modifier.fillMaxWidth(),
                        )
                        ActionButton(t("Cancel"), { fromPhone = false }, tag = "epg_add_phone_cancel")
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateGuideRows(
    settings: AppSettings,
    url: String,
    onUrl: (String) -> Unit,
    unguided: List<app.tiviate.data.db.ChannelEntity>?,
    onUnguided: (List<app.tiviate.data.db.ChannelEntity>?) -> Unit,
    firstAction: Modifier = Modifier,
    onAssign: (app.tiviate.data.db.ChannelEntity) -> Unit,
) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val guide by graph.playlists.guideProgress.collectAsStateWithLifecycle()
    val guideQueued by graph.playlists.guideUpdateQueued.collectAsStateWithLifecycle()
    val updating = guide != null || guideQueued > 0
    // The result stays under the row: progress alone flashed by (or never showed when the
    // active playlist used no guide), so a press looked like it did nothing.
    var result by remember { mutableStateOf<String?>(null) }
    NavRow(guide?.let { g -> g.percent?.let { tf("Updating guide… %d%%", it) } ?: tf("Updating guide… %d programmes", g.programmes) } ?: if (guideQueued > 0) t("Waiting to update…") else t("Update guide now"), {
        val link = url.trim().takeIf { it.startsWith("http", ignoreCase = true) }
        if (link != null) onUrl("")
        if (updating) result = t("Waiting to update…")
        else graph.appScope.launch {
            result = t("Updating guide…")
            link?.let { graph.playlists.addEpgSource(it) }
            result = runCatching { graph.playlists.refreshAllGuides() }.fold(
                onSuccess = { r ->
                    when {
                        r.okSources == 0 && r.failedSources == 0 -> t("No guide source to update. Add a guide link or pick an EPG for a playlist.")
                        r.failedSources > 0 -> tf("Guide update finished: %d programmes, %d sources failed. See the source list for the error.", r.programmes, r.failedSources)
                        else -> tf("Guide updated: %d programmes from %d sources.", r.programmes, r.okSources)
                    }
                },
                onFailure = { e -> tf("Guide update failed: %s", e.message ?: e.javaClass.simpleName) },
            )
        }
    }, tag = "epg_refresh", modifier = firstAction, caption = result)
    settings.activePlaylistId?.let { pid ->
        NavRow(if (unguided == null) t("Channels without a guide") else t("Hide the list"), {
            scope.launch { onUnguided(if (unguided == null) graph.db.channels().withoutGuide(pid) else null) }
        }, tag = "epg_unguided")
        var clearResult by remember { mutableStateOf<String?>(null) }
        NavRow(t("Clear guide data"), {
            // Pressing while a guide update ran, and any failure, used to be swallowed.
            if (updating) {
                clearResult = t("Waiting to update…")
            } else graph.appScope.launch {
                clearResult = t("Updating guide…")
                clearResult = runCatching { graph.playlists.clearGuide(pid) }.fold(
                    onSuccess = { r -> tf("Guide updated: %d programmes from %d sources.", r.programmes, r.okSources) },
                    onFailure = { e -> tf("Guide update failed: %s", e.message ?: e.javaClass.simpleName) },
                )
            }
        }, tag = "epg_clear", caption = clearResult ?: t("Clear guide data removes every programme and loads the guide again: it helps when the guide shows old or wrong programmes."))
        unguided?.let { list ->
            Caption(if (list.isEmpty()) t("Every channel has a guide.") else tf("%d channels have no guide. OK picks one by hand.", list.size))
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.take(300).forEach { ch -> ActionButton(ch.name, { onAssign(ch) }, tag = "unguided_${ch.id}") }
            }
        }
    }
}

@Composable
private fun GuideOptionRows(settings: AppSettings, firstAction: Modifier = Modifier) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    ValueRow(t("Keep past programmes for"), tf("%d days", settings.epgPastDays), "setting_epg_past_days", modifier = firstAction) {
        scope.launch { graph.settings.update { it.copy(epgPastDays = listOf(1, 2, 3, 7).after(it.epgPastDays)) } }
    }
    ToggleRow(t("Programme descriptions"), settings.guideDescriptions, { scope.launch { graph.settings.update { it.copy(guideDescriptions = !it.guideDescriptions) } } }, tag = "setting_guide_descriptions", caption = t("Off keeps only programme titles: the guide loads faster and takes less space. Applies at the next guide update."))
    ValueRow(t("Reminders come before the start"), tf("%d min", settings.reminderLeadMinutes), "setting_reminder_lead") {
        scope.launch { graph.settings.update { it.copy(reminderLeadMinutes = listOf(1, 2, 5, 10, 15).after(it.reminderLeadMinutes)) } }
    }
    // GitHub #89 (trmdi): phones and tablets choose how much time the guide shows; less time, wider tiles.
    if (app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV) {
        ValueRow(t("Time shown in the guide"), tf("%d min", settings.phoneGuideMinutes), "setting_phone_guide_minutes") {
            scope.launch { graph.settings.update { it.copy(phoneGuideMinutes = app.tiviate.ui.phone.nextPhoneGuideMinutes(it.phoneGuideMinutes)) } }
        }
    }
    // GitHub #94: a reminder nobody answers switches to its channel when the programme starts.
    ToggleRow(t("Switch to the channel when it starts"), settings.reminderAutoSwitch, { scope.launch { graph.settings.update { it.copy(reminderAutoSwitch = !it.reminderAutoSwitch) } } }, tag = "setting_reminder_auto_switch")
    // Reddit (WillingObscurity): Radar out of the side menus; Search keeps its button.
    ToggleRow(t("Show Radar"), settings.showRadar, { scope.launch { graph.settings.update { it.copy(showRadar = !it.showRadar) } } }, tag = "setting_show_radar")
    // My reminders: the ones still to come; OK cancels one.
    val upcoming = app.tiviate.data.Reminders.all(settings).filter { it.startMs > System.currentTimeMillis() }
    if (upcoming.isNotEmpty()) {
        Caption(t("Your reminders (OK cancels one):"))
        val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
        val dateFormat = android.text.format.DateFormat.getMediumDateFormat(context)
        upcoming.forEach { r ->
            val day = java.util.Date(r.startMs)
            ActionButton("${dateFormat.format(day)} ${timeFormat.format(day)}  ·  ${r.channelName}  ·  ${r.title}", {
                scope.launch { app.tiviate.data.Reminders.cancel(context, graph.settings, r) }
            }, tag = "reminder_row_${r.startMs}")
        }
    }
    if (Tokens.IsTv) ToggleRow(
        t("Update EPG programme guide on start"), settings.epgUpdateOnStart,
        { scope.launch { graph.settings.update { it.copy(epgUpdateOnStart = !it.epgUpdateOnStart) } } },
        tag = "setting_epg_update_on_start",
        caption = t("Every start, the EPG programme guide updates in the background. Playback is not held up."),
    ) else ToggleRow(t("Update the guide when Tiviate starts"), settings.updateOnStart, { scope.launch { graph.settings.update { it.copy(updateOnStart = !it.updateOnStart) } } }, tag = "setting_update_on_start")
    ValueRow(t("Update the guide every"), tf("%d hours", settings.updateIntervalHours), "setting_update_interval") {
        // TV also offers every hour / every two hours; the phone keeps 6/12/24.
        val next = (if (Tokens.IsTv) listOf(1, 2, 6, 12, 24) else listOf(6, 12, 24)).after(settings.updateIntervalHours)
        scope.launch { graph.settings.update { it.copy(updateIntervalHours = next) } }
        graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { SyncScheduler.schedulePeriodic(context, next) }
    }
}

/**
 * Scores and fixtures from ESPN (off until turned on), the leagues to show and the teams followed. The first league
 * change keeps the country's leagues as the viewer's own list, with that one changed.
 */
@Composable
private fun SportsSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    val country = remember { java.util.Locale.getDefault().country }
    val follows = app.tiviate.data.SportsScores.followed(settings)
    // A team stays listed (shown off) until the section closes: OK on it doesn't take the focus away with the row.
    var shownTeams by remember { mutableStateOf(emptyList<app.tiviate.data.FollowedTeam>()) }
    LaunchedEffect(follows) { shownTeams = (shownTeams + follows).distinct() }
    SectionColumn {
        SettingsGroup(t("Sports"), "setting_sports_group", phoneHeading = false) {
        ToggleRow(t("Show Sports"), settings.showSports, { update { it.copy(showSports = !it.showSports) } }, tag = "setting_show_sports", caption = t("Off takes Sports out of the menus and the games out of an empty Search. Turn it back on here."))
        if (settings.showSports) {
        ToggleRow(t("Scores and fixtures from the internet"), settings.sports.sportsScores, { update { it.copy(sports = it.sports.copy(sportsScores = !it.sports.sportsScores)) } }, tag = "setting_sports_scores", caption = t("Downloads public scores, schedules and tables from ESPN for the leagues below: while Sports is open, and for This game, Live now, game reminders and the team options you turn on below. ESPN sees your IP address, the app and Android versions, and which leagues and days are asked for. Nothing about your channels or playlists is sent.") + " " + t("On phones, Sports is at the top of Search, so scores load there too."))
        if (settings.sports.sportsScores) {
            ToggleRow(t("Only games my channels show"), settings.sports.sportsWithChannelOnly, { update { it.copy(sports = it.sports.copy(sportsWithChannelOnly = !it.sports.sportsWithChannelOnly)) } }, tag = "setting_sports_with_channel_only", caption = t("Leaves out games none of your channels shows. Results stay."))
            ToggleRow(t("Best quality first"), settings.sports.sportsBestQuality, { update { it.copy(sports = it.sports.copy(sportsBestQuality = !it.sports.sportsBestQuality)) } }, tag = "setting_sports_best_quality", caption = t("A game's channels list 4K first, then FHD, HD and SD, as their names say."))
            ValueRow(t("Hide scores"), settings.sports.sportsHideScores.label, "setting_sports_hide_scores", caption = t("Spoiler-free: scores stay hidden until you ask. OK on a finished game, or hold OK on any game, shows its score.")) {
                update { it.copy(sports = it.sports.copy(sportsHideScores = app.tiviate.data.ScoreSpoilers.entries.after(it.sports.sportsHideScores))) }
            }
            ToggleRow(t("Goal alerts for my teams"), settings.goalAlerts, { update { it.copy(goalAlerts = !it.goalAlerts) } }, tag = "setting_goal_alerts", caption = t("While Tiviate is open, a goal of a team you follow (football, hockey) shows for a few seconds over any screen."))
            ToggleRow(t("Preview a game while choosing"), settings.sports.sportsPreview, { update { it.copy(sports = it.sports.copy(sportsPreview = !it.sports.sportsPreview)) } }, tag = "setting_sports_preview", caption = t("Resting on a live game for a moment plays its channel beside the scores."))
            ToggleRow(t("Open Tiviate in Sports Mode"), settings.sports.sportsMode, { update { it.copy(sports = it.sports.copy(sportsMode = !it.sports.sportsMode)) } }, tag = "setting_sports_mode", caption = t("Tiviate starts on Sports: your leagues and teams on the left, the day's games, and the game you pick playing beside them. Live TV is one step away."))
            // Notifications as reminders post them (a Fire TV shows them too). The look starts and stops with this, the scores
            // and the teams followed (TiviateActivity); Android 13 and later ask for notifications first.
            val alertContext = androidx.compose.ui.platform.LocalContext.current
            val askAlerts = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
            ToggleRow(t("Sports alerts when Tiviate is closed"), settings.sports.sportsAlertsClosed, {
                val on = !settings.sports.sportsAlertsClosed
                update { it.copy(sports = it.sports.copy(sportsAlertsClosed = on)) }
                if (on && android.os.Build.VERSION.SDK_INT >= 33 &&
                    alertContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) askAlerts.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }, tag = "setting_sports_alerts_closed", caption = t("Kick-offs, goals and final scores of the teams you follow, as notifications. Android lets Tiviate look only every 15 minutes, so an alert can come up to 15 minutes late; each look uses a little battery and data."))
            if (settings.recordingAllowed) ToggleRow(t("Record my teams' games"), settings.sports.sportsRecordTeams, { update { it.copy(sports = it.sports.copy(sportsRecordTeams = !it.sports.sportsRecordTeams)) } }, tag = "setting_sports_record_teams", caption = t("A game of a team you follow is recorded from kick-off when one of your channels shows it."))
            SettingsGroup(t("Channels for games"), "setting_sports_channels_group") {
            var countriesOpen by remember { mutableStateOf(false) }
            ValueRow(
                t("Countries first"), settings.sports.sportsCountries.sorted().joinToString(", ").ifEmpty { t("None") }, "setting_sports_countries",
                caption = t("A game's channels from these countries come first, as their names or groups say (US |, UK:, CA)."),
            ) { countriesOpen = true }
            val playlists by graph.playlists.playlists.collectAsStateWithLifecycle(emptyList())
            val enabled = playlists.filter { it.enabled }
            if (enabled.size > 1) {
                val chosen = enabled.firstOrNull { it.id == settings.sports.sportsPlaylistId }
                ValueRow(t("Look for games in"), chosen?.name ?: t("The playlist in use"), "setting_sports_playlist") {
                    update { s -> s.copy(sports = s.sports.copy(sportsPlaylistId = (listOf<Long?>(null) + enabled.map { it.id }).after(enabled.firstOrNull { it.id == s.sports.sportsPlaylistId }?.id))) }
                }
            }
            if (countriesOpen) {
                // The countries the playlists' groups are tagged with.
                val found by androidx.compose.runtime.produceState<List<String>?>(null) {
                    value = enabled.flatMap { graph.channels.groups(it.id).first() }.mapNotNull { app.tiviate.core.match.ChannelCountry.of("", it.name) }.distinct().sorted()
                }
                found?.let { codes ->
                    app.tiviate.ui.player.ChoiceDialog(
                        t("Countries first"),
                        (codes + settings.sports.sportsCountries).distinct().map { code ->
                            val name = java.util.Locale("", code).displayCountry.takeIf { it.isNotBlank() && it != code }
                            app.tiviate.ui.player.Choice(listOfNotNull(code, name).joinToString(" · "), code in settings.sports.sportsCountries) {
                                update { s -> s.copy(sports = s.sports.copy(sportsCountries = if (code in s.sports.sportsCountries) s.sports.sportsCountries - code else s.sports.sportsCountries + code)) }
                            }
                        },
                        empty = t("Your playlists' groups name no countries."), tag = "sports_countries_dialog",
                        message = t("OK adds or removes a country. Back when done."), onDismiss = { countriesOpen = false },
                    )
                    androidx.activity.compose.BackHandler { countriesOpen = false }
                }
            }
            }
            SettingsGroup(t("Leagues"), "setting_sports_leagues_group") {
            val nav = LocalNavigator.current
            NavRow(t("Order of the leagues"), { nav.push(Screen.LeagueOrder) }, tag = "setting_league_order", caption = t("Leagues with a game on now still come first."), rightOpens = true)
            val picked = app.tiviate.data.SportsScores.leagues(settings, country)
            app.tiviate.core.sports.Leagues.ALL.groupBy { it.group }.forEach { (group, leagues) ->
                Caption(t(group))
                leagues.forEach { l ->
                    ToggleRow(t(l.name), l.id in picked, {
                        update { s -> app.tiviate.data.SportsScores.leagues(s, country).let { now -> s.copy(sports = s.sports.copy(sportsLeagues = if (l.id in now) now - l.id else now + l.id)) } }
                    }, tag = "setting_league_${l.id}")
                }
            }
            }
            SettingsGroup(t("Teams you follow"), "setting_sports_teams_group") {
            // Empty list: the note itself takes the focus on TV, so entering this group lands
            // somewhere and Left/Back step back out (phones keep the plain caption).
            if (shownTeams.isEmpty()) {
                if (Tokens.IsTv) Box(Modifier.fillMaxWidth().reachableByRemote().padding(vertical = 6.dp)) {
                    Caption(t("None yet: in Sports, hold OK on a game to follow a team."))
                } else Caption(t("None yet: in Sports, hold OK on a game to follow a team."))
            }
            shownTeams.forEach { team ->
                val league = app.tiviate.core.sports.Leagues.byId(team.league)?.name?.let(::t) ?: team.league
                ToggleRow("${team.name} · $league", team in follows, {
                    update { s -> s.copy(sports = s.sports.copy(sportsTeams = if (team.stored in s.sports.sportsTeams) s.sports.sportsTeams - team.stored else s.sports.sportsTeams + team.stored)) }
                }, tag = "setting_team_${team.league}:${team.teamId}")
            }
            }
        }
        }
        }
    }
}

@Composable
private fun PlayerSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    val externalDecoderContext = androidx.compose.ui.platform.LocalContext.current
    SectionColumn {
        if (Tokens.IsTv) {
            // TV player page, as in the viewer's screenshot: channel list / info panel /
            // black on switch, every group folded until opened. The clock is the next
            // same-level group below; history, the button hide switches and panel
            // timeout stay under Appearance.
            SettingsGroup(t("Player"), "setting_player_group", phoneHeading = false) {
            Folded(t("Channel list"), "setting_player_channel_list") {
                ToggleRow(t("Channel list with a small video window"), settings.listPreview, { update { it.copy(listPreview = !it.listPreview) } }, tag = "setting_player_list_preview")
                ToggleRow(t("Stay on the channel list after switching"), settings.stayOnList, { update { it.copy(stayOnList = !it.stayOnList) } }, tag = "setting_player_stay_on_list")
                ToggleRow(t("Show what's on in the channel list"), settings.listShowProgramme, { update { it.copy(listShowProgramme = !it.listShowProgramme) } }, tag = "setting_player_list_programme")
                ToggleRow(t("Show programme descriptions"), settings.listShowDescription, { update { it.copy(listShowDescription = !it.listShowDescription) } }, tag = "setting_player_list_description")
                ToggleRow(t("The channel's programmes beside the list"), settings.programmesBesideList, { update { it.copy(programmesBesideList = !it.programmesBesideList) } }, tag = "setting_player_programmes_beside_list")
                ToggleRow(t("The channel's details beside the list"), settings.detailsBesideList, { update { it.copy(detailsBesideList = !it.detailsBesideList) } }, tag = "setting_player_details_beside_list")
                ToggleRow(t("Show channel numbers"), settings.showChannelNumbers, { update { it.copy(showChannelNumbers = !it.showChannelNumbers) } }, tag = "setting_player_show_numbers")
            }
            Folded(t("Info panel"), "setting_player_info_panel") {
                ToggleRow(t("Solid black info bar"), settings.solidInfoBar, { update { it.copy(solidInfoBar = !it.solidInfoBar) } }, tag = "setting_player_solid_info_bar")
                if (!settings.solidInfoBar) ValueRow(t("Info bar transparency"), "${settings.infoBarTransparency} %", "setting_player_info_bar_transparency") { update { it.copy(infoBarTransparency = listOf(0, 20, 40, 60).after(it.infoBarTransparency)) } }
                ToggleRow(t("Show video and sound details"), settings.showStreamBadges, { update { it.copy(showStreamBadges = !it.showStreamBadges) } }, tag = "setting_player_stream_badges")
                ToggleRow(t("Show playlist and group name in the info bar"), settings.showPlaylistAndGroup, { update { it.copy(showPlaylistAndGroup = !it.showPlaylistAndGroup) } }, tag = "setting_player_show_source")
                ValueRow(t("Info bar stays for"), "${settings.bannerTimeoutMs / 1000} s", "setting_player_banner_timeout") { update { it.copy(bannerTimeoutMs = nextBanner(it.bannerTimeoutMs)) } }
            }
            ToggleRow(t("Black screen while switching channels"), settings.blackOnSwitch, { update { it.copy(blackOnSwitch = !it.blackOnSwitch) } }, tag = "setting_player_black")
            }
        }
        // TV: decoder choice always visible (not folded in Advanced). The default
        // is native hardware first, with Media3's decoders as the fallback.
        if (Tokens.IsTv) {
            SettingsGroup(t("Decoder"), "setting_decoder_group", phoneHeading = false) {
            DecoderMode.entries.forEach { mode ->
                val selected = settings.decoderMode == mode
                FocusSurface(
                    onClick = {
                        if (mode == DecoderMode.EXTERNAL) app.tiviate.player.ExternalPlayer.forget(externalDecoderContext)
                        update { it.copy(decoderMode = mode, alwaysExternalPlayer = mode == DecoderMode.EXTERNAL) }
                    },
                    modifier = Modifier.leftTo(app.tiviate.ui.components.LocalRowLeft.current).fillMaxWidth().heightIn(min = if (Tokens.IsTv) 36.dp else 40.dp)
                        .layoutId(app.tiviate.ui.components.GroupedRow).testTag("setting_decoder_${mode.name.lowercase()}"),
                    shape = Tokens.RowShape, scale = 1f, container = Color.Transparent,
                    focusedContainer = Tokens.PanelFocus, focusedBorderColor = Color.Transparent,
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (Tokens.IsTv) 4.dp else 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.size(17.dp).border(2.dp, if (selected) Tokens.Selector else Tokens.TextSecondary, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) Box(Modifier.size(9.dp).background(Tokens.Selector, CircleShape))
                        }
                        app.tiviate.ui.components.RowText(mode.label, t(when (mode) {
                            DecoderMode.DEFAULT -> "The platform's own decoder order."
                            DecoderMode.HARDWARE -> "The TV box chip's own decoder is called first; if it is missing or fails, Media3's other decoders take over. HDR Vivid metadata goes to the box and display unchanged."
                            DecoderMode.EXO -> "Media3 ExoPlayer with the platform's decoder order and decoder fallback."
                            DecoderMode.SYSTEM_VIEW -> "The picture goes through a TextureView instead of straight to the display hardware."
                            DecoderMode.SOFTWARE -> "Only software video decoders are called; the chip decoder is not used."
                            DecoderMode.EXTERNAL -> "Channels always open in another player app."
                        }), Modifier.weight(1f))
                    }
                }
            }
            // Global native decoding (DIYP mode), TV only: every live zap goes
            // straight to the system player (the firmware's own decoder chain),
            // whatever the codec; Media3 is the silent fallback. On by default
            // on TV; the phone has no such row and keeps it off.
            ToggleRow(t("Global native decoding (DIYP mode)"), settings.avs.globalNativeDecoding, { update { it.copy(avs = it.avs.copy(globalNativeDecoding = !it.avs.globalNativeDecoding)) } }, tag = "setting_global_native_decoding",
                caption = t("On by default on TV. Every live channel change is handed straight to the system player (the firmware's own decoder chain), whatever the codec, with no Media3 identification first; if it cannot show the channel, Media3 takes over silently, with no error card in between. Off: Media3 first, and only learned or MStar AVS2 channels use the system player. DASH/MPD, DRM, catch-up, films, external subtitles, software and external-player modes keep the Media3 route."),
            )
            ToggleRow(t("Try a named AVS2 decoder after the system player"), settings.avs.tryNamedAvs2Decoder, { update { it.copy(avs = it.avs.copy(tryNamedAvs2Decoder = !it.avs.tryNamedAvs2Decoder)) } }, tag = "setting_try_named_avs2_decoder",
                caption = t("Off by default. If the system player cannot show an AVS2 channel, the named firmware decoder component is tried directly. Video only, no audio."),
            )
            // No-ADB self-check (export TVs like TCL C3Q often have no ADB):
            // all three AVS2 routes on one screenshot-able page. Read-only,
            // so it is not a catalogue setting.
            var routeCheckOpen by remember { mutableStateOf(false) }
            NavRow(t("AVS2 route self-check (no ADB)"), { routeCheckOpen = true },
                tag = "setting_route_self_check",
                caption = t("Shows the system-player, Media3 hardware and proxy routes on this TV: SoC, registered AVS decoders, switches and recent playback events. Screenshot it to report a problem."),
            )
            if (routeCheckOpen) {
                androidx.compose.ui.window.Dialog(
                    { routeCheckOpen = false },
                    androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
                ) {
                    Box(
                        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier.width(760.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val topFocus = remember { FocusRequester() }
                            LaunchedEffect(Unit) { app.tiviate.ui.player.focusSoon(topFocus) }
                            Spacer(Modifier.fillMaxWidth().height(1.dp).focusRequester(topFocus).focusable())
                            Text(
                                t("AVS2 route self-check (no ADB)") + "\n" + app.tiviate.player.RouteSelfCheck.deviceLabel(),
                                style = TextStyle(color = Tokens.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, lineHeight = 22.sp),
                            )
                            val checkLines = remember(settings.avs.globalNativeDecoding, settings.avs.tryNamedAvs2Decoder, settings.udpProxy) {
                                app.tiviate.player.RouteSelfCheck.deviceLines(
                                    settings.avs.globalNativeDecoding, settings.avs.tryNamedAvs2Decoder, settings.udpProxy,
                                )
                            }
                            checkLines.forEach { line ->
                                Text(line, style = TextStyle(color = Tokens.TextSecondary, fontSize = 13.sp, lineHeight = 17.sp))
                            }
                            ActionButton(t("Close"), { routeCheckOpen = false }, tag = "route_self_check_close")
                        }
                    }
                }
            }
            }
        }
        // HDR / Dolby Vision and decoder-by-name, phone and TV (the FongMi decoder panel's
        // choices, self-written on public Media3; no DV-to-HDR10+ conversion exists there).
        SettingsGroup(t("HDR and decoder names"), "setting_hdr_decoder_group", phoneHeading = false) {
            ValueRow(
                t("Dolby Vision"), settings.dolbyVisionPolicy.label, "setting_dolby_vision_policy",
                caption = t("Automatic: the box's Dolby Vision decoder when it has one, else the HDR10 base layer. Display has none: prefer the HDR10/HLG rendition. No conversion to HDR10+ is done."),
            ) { update { it.copy(dolbyVisionPolicy = app.tiviate.data.DolbyVisionPolicy.entries.after(it.dolbyVisionPolicy)) } }
            val videoDecoders = remember { listOf<String?>(null) + app.tiviate.player.TvHdr.decoderNames(video = true) }
            ValueRow(
                t("Preferred video decoder"), settings.preferredVideoDecoder ?: t("Platform order"), "setting_preferred_video_decoder",
                caption = t("Tried first when it can take the stream; an incompatible name changes nothing."),
            ) { update { it.copy(preferredVideoDecoder = videoDecoders.after(it.preferredVideoDecoder)) } }
            val audioDecoders = remember { listOf<String?>(null) + app.tiviate.player.TvHdr.decoderNames(video = false) }
            ValueRow(
                t("Preferred audio decoder"), settings.preferredAudioDecoder ?: t("Platform order"), "setting_preferred_audio_decoder",
                caption = t("Tried first when it can take the stream; an incompatible name changes nothing."),
            ) { update { it.copy(preferredAudioDecoder = audioDecoders.after(it.preferredAudioDecoder)) } }
        }
        // Discussion #83: related options together, the rarely needed ones folded away (Advanced, at the end).
        SettingsGroup(t("Buffer size"), "setting_buffer_group", phoneHeading = false) {
        val label = settings.bufferPreset.label
        ValueRow(t("Buffer size"), label, "setting_buffer", caption = t("A bigger buffer helps if channels often pause to load; a smaller one changes channels faster on a good connection.")) {
            update { it.copy(bufferPreset = nextPreset(it.bufferPreset)) }
        }
        // TV automatic quality always prefers the highest quality; the toggle stays on there.
        ToggleRow(t("Always highest quality"), Tokens.IsTv || settings.highestQuality, { if (!Tokens.IsTv) update { it.copy(highestQuality = !it.highestQuality) } }, tag = "setting_highest_quality", caption = if (Tokens.IsTv) t("Automatic quality plays the highest quality first.") else t("Off: automatic — the quality follows your connection."))
        if (!Tokens.IsTv) ToggleRow(t("Black screen while switching channels"), settings.blackOnSwitch, { update { it.copy(blackOnSwitch = !it.blackOnSwitch) } }, tag = "setting_black")
        // Reddit (azione1992): another player restarts a stream stuck loading after 5–30 s, the viewer's choice.
        ValueRow(t("Restart a channel stuck loading after"), tf("%d s", settings.stuckRestartSec), "setting_stuck_restart") {
            update { it.copy(stuckRestartSec = listOf(5, 10, 15, 20, 30).after(it.stuckRestartSec)) }
        }
        }
        SettingsGroup(t("Picture and sound"), "setting_picture_sound_group") {
        ToggleRow(t("Match TV refresh rate to video"), settings.matchRefreshRate, { update { it.copy(matchRefreshRate = !it.matchRefreshRate) } }, tag = "setting_afr", caption = t("Switches the TV to each channel's frame rate (50 Hz for 25 or 50 fps, 60 Hz for 30 or 60 fps), which removes judder; the screen may blink when it switches."))
        ToggleRow(t("Prefer surround sound (5.1/7.1) when a channel has it"), settings.preferSurround, { update { it.copy(preferSurround = !it.preferSurround) } }, tag = "setting_surround")
        ToggleRow(t("Prefer AAC sound when a channel has it"), settings.preferAac, { update { it.copy(preferAac = !it.preferAac) } }, tag = "setting_prefer_aac")
        ValueRow(
            t("Volume boost"), if (settings.volumeBoostDb == 0) t("Off") else "+${settings.volumeBoostDb} dB", "setting_volume_boost",
            caption = t("Louder than the TV's own maximum, for quiet channels. Passthrough skips it; tunneling is suspended while it's on."),
        ) { update { it.copy(volumeBoostDb = app.tiviate.data.BOOST_STEPS.after(it.volumeBoostDb)) } }
        ToggleRow(
            t("Night mode"), settings.nightMode, { update { it.copy(nightMode = !it.nightMode) } }, tag = "setting_night_mode",
            caption = t("Loud parts quieter and quiet speech louder, for watching late. Passthrough skips it."),
        )
        ValueRow(t("Upmix stereo to 5.1"), settings.stereoUpmixMode.label, "setting_stereo_upmix",
            caption = t("Requires 5.1 PCM output. Passthrough skips the effect. Tunneling is suspended while upmix is on.")) {
            update { it.copy(stereoUpmixMode = StereoUpmixMode.entries.after(it.stereoUpmixMode)) }
        }
        if (settings.stereoUpmixMode == StereoUpmixMode.FULL_STEREO) {
            fun adjustRear(delta: Int) = update {
                it.copy(rearSpeakerPercent = (it.rearSpeakerPercent + delta).coerceIn(REAR_PERCENT_RANGE))
            }
            StepperRow(
                tf("Rear speakers (%d%% of front level)", settings.rearSpeakerPercent), "setting_rear_level",
                "−1%", "setting_rear_minus", { adjustRear(-1) },
                "+1%", "setting_rear_plus", { adjustRear(1) },
            )
        }
        ToggleRow(t("Audio passthrough (Dolby, DTS)"), settings.audioPassthrough, { update { it.copy(audioPassthrough = !it.audioPassthrough) } }, tag = "setting_passthrough", caption = t("Surround sound goes to the TV, soundbar or receiver as it is, when it can take it. Turn off if one gives no sound: Tiviate then decodes it."))
        ValueRow(t("Audio sync"), app.tiviate.ui.player.audioSyncLabel(settings.audioOffsetMs), "setting_audio_sync") {
            update { it.copy(audioOffsetMs = listOf(0, 50, 100, 150, 200, 300, 400, 500, -500, -400, -300, -200, -150, -100, -50).after(it.audioOffsetMs)) }
        }
        var subtitleSyncOpen by remember { mutableStateOf(false) }
        ValueRow(t("Subtitle sync"), app.tiviate.ui.player.subtitleSyncDeltaLabel(settings.subtitleOffsetMs), "setting_subtitle_sync") {
            subtitleSyncOpen = true
        }
        if (subtitleSyncOpen) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { subtitleSyncOpen = false },
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                app.tiviate.ui.player.SubtitleSyncDialog(
                    offsetMs = settings.subtitleOffsetMs,
                    onOffsetChange = { ms -> update { it.copy(subtitleOffsetMs = ms) } },
                    tag = "setting_subtitle_sync_dialog",
                    onDismiss = { subtitleSyncOpen = false },
                )
            }
        }
        }
        SettingsGroup(t("Live TV and the archive"), "setting_live_archive_group") {
        ToggleRow(t("Rewind live TV"), settings.liveRewind, { update { it.copy(liveRewind = !it.liveRewind) } }, tag = "setting_live_rewind")
        if (settings.liveRewind) {
            ValueRow(t("Keep the last"), tf("%d min", settings.liveRewindMinutes), "setting_live_rewind_minutes") {
                update { it.copy(liveRewindMinutes = listOf(15, 30, 60, 120).after(it.liveRewindMinutes)) }
            }
        }
        Caption(t("Pause and go back on any live channel: Tiviate keeps the last minutes on the device while you watch (about 1 GB an hour in HD). Channels take a moment longer to start."))
        // GitHub #53: how far Left/Right skip in the archive (to jump past adverts).
        ValueRow(t("Skip with Left/Right in the archive"), settings.archiveSkipSec.let { if (it < 60) tf("%d s", it) else tf("%d min", it / 60) }, "setting_archive_skip") {
            update { it.copy(archiveSkipSec = listOf(5, 10, 15, 30, 60, 120, 300).after(it.archiveSkipSec)) }
        }
        // GitHub #105 (Denio-7): the corner badge while the archive plays can go.
        ToggleRow(t("Show \"Catch-up\" in the corner while the archive plays"), settings.catchupBadge, { update { it.copy(catchupBadge = !it.catchupBadge) } }, tag = "setting_catchup_badge")
        ToggleRow(t("Play from another playlist when a channel can't play"), settings.failoverToOtherPlaylists, { update { it.copy(failoverToOtherPlaylists = !it.failoverToOtherPlaylists) } }, tag = "setting_failover")
        ToggleRow(t("Pre-resolve neighbouring channels"), settings.avs.neighborResolvePrewarm, { update { it.copy(avs = it.avs.copy(neighborResolvePrewarm = !it.avs.neighborResolvePrewarm)) } }, tag = "setting_neighbor_resolve_prewarm", caption = t("While a channel plays, the two channels either side whose links go through a PHP resolver (x.php?id=...) are resolved in the background, so zapping onto them starts at once. Only the redirect is followed; their streams are not opened early."))
        ToggleRow(t("Play a channel's repeats as its sources"), settings.repeatsAsSources, { update { it.copy(repeatsAsSources = !it.repeatsAsSources) } }, tag = "setting_repeats_as_sources", caption = t("Multi-source lists (one channel listed with several links) show one row; the player's Sources option picks a link."))
        if (Tokens.IsTv) ToggleRow(t("Group quality variants of a channel"), settings.groupQualityVariants, { update { it.copy(groupQualityVariants = !it.groupQualityVariants) } }, tag = "setting_group_quality_variants", caption = t("A channel listed once per quality (SD, HD, FHD, 4K) shows once, as its best variant; the other qualities are its sources in the player."))
        // GitHub #202 (Romerski): "DAZN F1 4K", "DAZN F1 FHD" and "DAZN F1 HD" are separate rows with their own stream ids.
        ToggleRow(t("Show a channel's quality copies as one"), settings.qualityCopiesAsOne, { update { it.copy(qualityCopiesAsOne = !it.qualityCopiesAsOne) } }, tag = "setting_quality_copies", caption = t("Channels listed in several qualities (4K, FHD, HD, SD) show one row; the others play as its sources. Favourites and your own groups keep every row."))
        if (settings.qualityCopiesAsOne) {
            ValueRow(t("Quality to play first"), settings.preferredQuality.label, "setting_preferred_quality") {
                update { it.copy(preferredQuality = app.tiviate.data.PreferredQuality.entries.after(it.preferredQuality)) }
            }
        }
        // Only with repeats or quality variants or copies as sources: the player looks up a channel's other links then.
        if (settings.repeatsAsSources || settings.groupQualityVariants || settings.qualityCopiesAsOne) {
            ToggleRow(t("Try the channel's other sources in the same list"), settings.failoverWithinPlaylist, { update { it.copy(failoverWithinPlaylist = !it.failoverWithinPlaylist) } }, tag = "setting_failover_siblings", caption = t("Multi-source lists (one channel listed with several links) play the next link when one fails."))
        }
        }
        SettingsGroup(t("Films and series"), "setting_films_series_group") {
        ToggleRow(t("Speed button for films and episodes"), settings.filmSpeed, { update { it.copy(filmSpeed = !it.filmSpeed) } }, tag = "setting_film_speed", caption = t("Play films and episodes from 0.5× to 2×. Live channels always play at normal speed."))
        ToggleRow(t("Play the next episode automatically"), settings.autoNextEpisode, { update { it.copy(autoNextEpisode = !it.autoNextEpisode) } }, tag = "setting_auto_next")
        ToggleRow(t("Skip intro times from IntroDB"), settings.introDb, { update { it.copy(introDb = !it.introDb) } }, tag = "setting_intro_db", caption = t("Episodes offer Skip intro, Skip recap and, at the credits, Next episode, from times viewers share on introdb.app. To find the series, IntroDB gets its IMDb id (looked up with your TMDB key), season and episode. Your own \"Intro ends here\" comes first."))
        }
        SettingsGroup(t("More"), "setting_playback_more_group") {
        // Reddit (dberthia): more Multi-view layouts; four equal, one big and three small, or two side by side.
        val layout = app.tiviate.ui.player.multiLayout(settings.multiViewBig, settings.multiViewTwo, settings.multiViewLayout)
        val multiLayout = when (layout) {
            app.tiviate.ui.player.MultiLayout.GRID -> t("Four equal pictures")
            app.tiviate.ui.player.MultiLayout.BIG -> t("One big picture and three small")
            app.tiviate.ui.player.MultiLayout.TWO -> t("Two pictures side by side")
            app.tiviate.ui.player.MultiLayout.BIG_TWO -> t("One big picture and two small")
            app.tiviate.ui.player.MultiLayout.PIP -> t("A small picture over a big one")
        }
        ValueRow(t("Multi-view"), multiLayout, "setting_multiview_layout") {
            update { s -> s.withMultiLayout(app.tiviate.ui.player.MultiLayout.entries.after(layout)) }
        }
        // Sofiane: channels go straight to the player picked the first time; turning this off forgets it (the next pick asks again).
        val externalContext = androidx.compose.ui.platform.LocalContext.current
        if (!Tokens.IsTv) ToggleRow(t("Always open channels in another player"), settings.alwaysExternalPlayer, { app.tiviate.player.ExternalPlayer.forget(externalContext); update { it.copy(alwaysExternalPlayer = !it.alwaysExternalPlayer) } }, tag = "setting_external")
        if (!Tokens.IsTv) ToggleRow(t("Picture-in-picture when Home is pressed"), settings.pipOnHome, { update { it.copy(pipOnHome = !it.pipOnHome) } }, tag = "setting_pip_home")
        // Swipes need a touch screen; a TV remote has none (review of PR #60).
        if (app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV) {
            ToggleRow(t("Brightness and volume gestures"), settings.touchSideGestures, { update { it.copy(touchSideGestures = !it.touchSideGestures) } }, tag = "setting_touch_gestures", caption = t("Phones and tablets: swipe up/down in the left quarter of the screen to change brightness and in the right quarter for volume; the middle of the screen still changes channels."))
            // Discussion #69 (AlexYangYH): turning the phone works also with its rotation lock on.
            ToggleRow(t("Turn with the device, even with auto-rotate off"), settings.followTilt, { update { it.copy(followTilt = !it.followTilt) } }, tag = "setting_follow_tilt", caption = t("Sideways goes fullscreen and upright brings back the list and the TV guide, whatever the rotation lock says."))
            ToggleRow(t("Fullscreen stays upright"), settings.fullscreenUpright, { update { it.copy(fullscreenUpright = !it.fullscreenUpright) } }, tag = "setting_fullscreen_upright", caption = t("The fullscreen button fills the upright screen instead of turning it sideways. Back returns to the list."))
            // GitHub #73: the clock and battery stay in view; fullscreen video still hides them.
            ToggleRow(t("Show the status bar when the phone is upright"), settings.statusBarUpright, { update { it.copy(statusBarUpright = !it.statusBarUpright) } }, tag = "setting_status_bar")
        }
        // Phones and tablets only: on TVs it would lag and fail.
        if (app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV) {
            val bgContext = androidx.compose.ui.platform.LocalContext.current
            // Android 13+: the notification with play/pause and stop needs this permission.
            val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
            ToggleRow(t("Keep playing in the background"), settings.backgroundPlayback, {
                val turningOn = !settings.backgroundPlayback
                update { it.copy(backgroundPlayback = !it.backgroundPlayback) }
                if (turningOn && android.os.Build.VERSION.SDK_INT >= 33 &&
                    bgContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }, tag = "setting_background_playback", caption = t("Leaving Tiviate or turning the screen off keeps the sound playing, with play/pause in the notification."))
        }
        val captionContext = androidx.compose.ui.platform.LocalContext.current
        NavRow(t("Subtitle style (TV settings)"), {
            runCatching { captionContext.startActivity(android.content.Intent(android.provider.Settings.ACTION_CAPTIONING_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, tag = "setting_caption_style", caption = t("Subtitles use the size, colour and background chosen in the TV's caption settings."))
        // GitHub #165: Tiviate's own subtitle look, each over the TV's caption setting (the default) and the channel's own style.
        ValueRow(t("Subtitle size"), settings.subtitleSize.label, "setting_subtitle_size") {
            update { it.copy(subtitleSize = app.tiviate.data.SubtitleSize.entries.after(it.subtitleSize)) }
        }
        ValueRow(t("Subtitle position"), settings.subtitlePosition.label, "setting_subtitle_position") {
            update { it.copy(subtitlePosition = app.tiviate.data.SubtitlePosition.entries.after(it.subtitlePosition)) }
        }
        // GitHub #172: DVB picture subtitles are placed by the channel, often a third of the way up: these move them.
        ValueRow(
            t("Picture subtitles"),
            when {
                settings.pictureSubtitleShift > 0 -> tf("%d %% lower", settings.pictureSubtitleShift)
                settings.pictureSubtitleShift < 0 -> tf("%d %% higher", -settings.pictureSubtitleShift)
                else -> t("Where the channel puts them")
            },
            "setting_picture_subtitle_shift",
            caption = t("Subtitles some channels send as pictures (DVB) are placed by the channel; this moves them down or up."),
        ) { update { it.copy(pictureSubtitleShift = PICTURE_SHIFTS.after(it.pictureSubtitleShift)) } }
        ValueRow(t("Subtitle background"), settings.subtitleBackground.label, "setting_subtitle_background", caption = t("Subtitles sent as pictures keep their own look.")) {
            update { it.copy(subtitleBackground = app.tiviate.data.SubtitleBackground.entries.after(it.subtitleBackground)) }
        }
        }
        SettingsGroup(t("For all channels"), "setting_all_channels_group") {
        ValueRow(
            t("Audio language"),
            settings.preferredAudioLanguage?.let { java.util.Locale.forLanguageTag(it).displayLanguage.ifBlank { it } } ?: t("Not set"),
            "setting_audio_lang",
        ) { if (settings.preferredAudioLanguage != null) update { it.copy(preferredAudioLanguage = null) } }
        Caption(t("Choose it while watching: Down → Audio → \"Use this language for all channels\". OK here clears it."))
        ToggleRow(t("Subtitles on"), settings.subtitlesForAll, { update { it.copy(subtitlesForAll = !it.subtitlesForAll) } }, tag = "setting_subs_all")
        ToggleRow(t("Subtitles on for English channels"), settings.englishSubtitles, { update { it.copy(englishSubtitles = !it.englishSubtitles) } }, tag = "setting_subs_english")
        ValueRow(t("Display mode"), settings.displayMode.label, "setting_display_mode") { update { it.copy(displayMode = DisplayMode.entries.after(it.displayMode)) } }
        ValueRow(t("Zoom"), "${settings.zoomPercent}%", "setting_zoom") { update { it.copy(zoomPercent = app.tiviate.ui.player.ZOOM_STEPS.after(it.zoomPercent)) } }
        val mpvContext = androidx.compose.ui.platform.LocalContext.current
        if (remember { app.tiviate.player.MpvPlayer.supported(mpvContext) }) ToggleRow(t("Second player when a channel won't play"), settings.secondPlayer, { update { it.copy(playbackGuide = it.playbackGuide.copy(secondPlayer = !it.secondPlayer)) } }, tag = "setting_second_player", caption = t("When the usual player can't play a channel (its picture or format), mpv tries it. Options → Player switches a channel by hand."))
        }
        // For a channel that plays without sound or a picture that turns green: most never need these.
        Folded(t("Advanced"), "setting_playback_advanced") {
            if (!Tokens.IsTv) ToggleRow(t("Prefer software video decoder"), settings.preferSoftwareDecoder, { update { it.copy(preferSoftwareDecoder = !it.preferSoftwareDecoder) } }, tag = "setting_software")
            ToggleRow(t("Prefer software audio decoder"), settings.preferSoftwareAudio, { update { it.copy(preferSoftwareAudio = !it.preferSoftwareAudio) } }, tag = "setting_software_audio", caption = t("Turn on if a channel plays without sound or the sound stutters."))
            ToggleRow(t("Tunneled playback"), settings.tunneling, { update { it.copy(tunneling = !it.tunneling) } }, tag = "setting_tunneling")
            if (!Tokens.IsTv) ToggleRow(t("Use TextureView for the video"), settings.videoTextureView, { update { it.copy(videoTextureView = !it.videoTextureView) } }, tag = "setting_texture_view", caption = t("Keeps the last picture on screen while switching (some TVs turn green without it); may cost HDR or overlays on others."))
            ToggleRow(
                t("Whole pictures for the video decoder"), settings.ts.wholePictures,
                { update { it.copy(playbackGuide = it.playbackGuide.copy(ts = it.ts.copy(wholePictures = !it.ts.wholePictures))) } },
                tag = "setting_whole_pictures",
                caption = t("On: a .ts channel's picture reaches the decoder in one piece. Turn it off if a channel that played well doesn't any more."),
            )
            ToggleRow(
                t("Sync DVB subtitles to the picture (beta)"), settings.ts.syncDvbSubtitles,
                { update { it.copy(playbackGuide = it.playbackGuide.copy(ts = it.ts.copy(syncDvbSubtitles = !it.ts.syncDvbSubtitles))) } },
                tag = "setting_sync_dvb_subs",
                caption = t("On: subtitle pages from providers that send them on another clock are put back on the stream's clock. Off keeps the player exactly as before."),
            )
            // Reports 278, 279, 330: off by default, as it changes how live HLS channels are read.
            ToggleRow(
                t("Every sound track on HLS channels"), settings.hlsAllAudio,
                { update { it.copy(hlsAllAudio = !it.hlsAllAudio) } },
                tag = "setting_hls_all_audio",
                caption = t("For live channels that show one sound track where other players show more. Not while Rewind live TV is on."),
            )
            ToggleRow(t("Try catch-up even when the playlist says nothing about it"), settings.catchupGuess, { update { it.copy(catchupGuess = !it.catchupGuess) } }, tag = "setting_catchup_guess")
        }
    }
}

/**
 * One same-level item in a settings section: on TV its rows are the next level, hidden until
 * the remote lands on this item (then shown as a preview), Right/OK enters them and Left
 * returns a level. Phones keep the plain heading and rows, unchanged.
 */
@Composable
internal fun SettingsGroup(
    title: String,
    tag: String,
    phoneHeading: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (Tokens.IsTv) Folded(title, tag, content)
    else {
        if (phoneHeading) Heading(title)
        content()
    }
}

/**
 * A group of options hidden until opened (discussion #83: the rarely needed ones out of the way).
 * TV: a hidden submenu, never a dropdown expanding in place. The next level stays hidden until
 * the remote lands on this level's header, when it shows beside the same-level list as a preview
 * (visible, not focusable, so Up/Down keep moving along this level). Right (or OK) enters the
 * submenu panel at its topmost row; Left from its rows returns to the header, Left on the header
 * returns to the previous level at once, and Back inside returns to the header. Moving focus
 * away hides it again. The header carries a right arrow, not a dropdown arrow.
 * Phones keep the old saved open state, toggled by tapping the header, expanding in place.
 */
@Composable
private fun Folded(title: String, tag: String, content: @Composable () -> Unit) {
    val depth = LocalFoldedDepth.current
    val savedOpen = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // TV: [preview] while the header holds focus, [entered] while focus is inside the group.
    // [suppressed] is Left on the header: hide the preview until focus leaves and lands again.
    var preview by remember { mutableStateOf(false) }
    var enterGeneration by remember { mutableIntStateOf(0) }
    // Returning from a sub-screen opened inside this group: the group is entered again and
    // TwoPaneSettings lands the focus on the last operated row inside it.
    val inSecondAtEntry = LocalSectionAutoFocus.current
    var entered by remember { mutableStateOf(Tokens.IsTv && inSecondAtEntry && tag in SettingsMemory.tvEnteredGroups) }
    var suppressed by remember { mutableStateOf(false) }
    var wasInside by remember { mutableStateOf(false) }
    // Until the restored focus actually lands inside, don't let the focus-loss close below
    // shut the group again.
    var restorePending by remember { mutableStateOf(entered) }
    androidx.compose.runtime.SideEffect {
        if (Tokens.IsTv) {
            if (entered) SettingsMemory.tvEnteredGroups[tag] = depth else SettingsMemory.tvEnteredGroups.remove(tag)
        }
    }
    // A searched setting that didn't show in a moment is folded away, maybe in here: phones open
    // every group (upstream); on TV only the group the catalogue names enters, so the hidden
    // submenu stack is not buried under every group at once.
    val searchTarget = SettingsMemory.target.value
    if (searchTarget != null) LaunchedEffect(searchTarget) {
        kotlinx.coroutines.delay(300)
        if (SettingsMemory.target.value == searchTarget) {
            if (!Tokens.IsTv) savedOpen.value = true
            else {
                val heading = app.tiviate.data.ai.CATALOGUE.firstOrNull { it.id == searchTarget }?.heading
                if (heading != null && t(heading) == title) { entered = true; suppressed = false }
            }
        }
    }
    val open = if (Tokens.IsTv) entered || (preview && !suppressed) else savedOpen.value
    val header = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val inSecond = LocalSectionAutoFocus.current
    val parentLeft = app.tiviate.ui.components.LocalRowLeft.current
    val sectionLeftExit = LocalSectionLeftExit.current
    // While entered, Left belongs to this group (back to its header), not to the section panel.
    val leftGuard = app.tiviate.ui.components.LocalSettingsLeftGuard.current
    val slot = LocalTvSubmenuSlot.current
    // This header's own level chain and layout y: Down past the submenu's last row
    // continues to the row below this header in the same level (and Up likewise).
    val parentChain = LocalTvRowChain.current
    val headerY = remember { floatArrayOf(Float.MAX_VALUE) }
    fun enter() {
        enterGeneration++
        entered = true
        suppressed = false
        slot?.requestEnter(tag)
    }
    fun exitToHeader() {
        restorePending = false
        entered = false
        // Top group: keep its panel as the preview while the focus travels back to the header,
        // so the panel does not blink away and back. Nested group: pop its panel first, so the
        // parent panel underneath is the top level again when its header takes the focus; the
        // header's focus then shows this group as the preview again.
        preview = depth == 0
        // Left/Back lands back on this group's header, retrying until it takes (see focusRetry).
        scope.launch { focusRetry(header) }
    }
    fun exitToSibling(delta: Int): Boolean {
        val chain = parentChain ?: return false
        if (headerY[0] == Float.MAX_VALUE) return false
        // Leave first, then focus the sibling: while this panel is entered the
        // parent panel refuses focus entry (it is covered), so asking first failed.
        // No sibling that way (header is the parent level's last/first row): wrap
        // to the parent level's first/last row, so Down/Up keep walking the same
        // level instead of wrapping inside the child panel.
        restorePending = false
        entered = false
        preview = false
        suppressed = true
        val y = headerY[0]
        scope.launch {
            repeat(60) {
                if (chain.focusAfter(y, delta)) return@launch
                if (!chain.hasAfter(y, delta) &&
                    (if (delta > 0) chain.focusFirst() else chain.focusLast())) return@launch
                kotlinx.coroutines.delay(16)
            }
            focusRetry(header)
        }
        return true
    }
    // Back and Left inside do the same one step: back to this group's header (the item that
    // was operated on); the next Back/Left steps up another level.
    // Only the deepest entered group answers Back; a shallower one answering first
    // skipped a level on the way out.
    androidx.activity.compose.BackHandler(
        enabled = Tokens.IsTv && entered && inSecond &&
            SettingsMemory.tvEnteredGroups.values.none { it > depth },
    ) { exitToHeader() }
    androidx.compose.runtime.DisposableEffect(entered, leftGuard) {
        if (entered) leftGuard?.let { it.value++ }
        onDispose { if (entered) leftGuard?.let { it.value-- } }
    }
    // TV: register the rows as the hidden submenu beside the same-level list while the header
    // holds the focus (preview) or the panel is entered; hidden otherwise. The wrappers are
    // stable and read the latest content/callbacks, so registering never loops recomposition.
    val latestContent = androidx.compose.runtime.rememberUpdatedState(content)
    val latestExit = androidx.compose.runtime.rememberUpdatedState(::exitToHeader)
    val latestExitTo = androidx.compose.runtime.rememberUpdatedState(::exitToSibling)
    val panelContent: @Composable () -> Unit = remember(tag, depth) {
        @Composable {
            androidx.compose.runtime.CompositionLocalProvider(
                app.tiviate.ui.components.LocalSettingsMenuLevel provides 3,
                app.tiviate.ui.components.LocalRowLeft provides header,
                app.tiviate.ui.components.LocalSettingsLeftGuard provides leftGuard,
                LocalTvSubmenuSlot provides slot,
                LocalFoldedDepth provides depth + 1,
            ) { latestContent.value() }
        }
    }
    val onInsideFocus = remember(tag) {
        { hasFocus: Boolean ->
            if (hasFocus) {
                wasInside = true
                restorePending = false
            } else if (wasInside) {
                wasInside = false
                // Focus leaving the entered panel hides it again, unless a deeper entered
                // panel above it took the focus (then this group stays entered underneath).
                // A nested preview on top is not that: leaving for another same-level row
                // (air mouse) with only a preview above left this group entered for good,
                // its guard up and the same-level chain/Left dead.
                if (slot?.stack?.none { it.depth > depth && it.entered } != false) entered = false
            }
            Unit
        }
    }
    // Registered in a SideEffect, not a LaunchedEffect: the async effect let a frame draw
    // with the stack momentarily empty (the old group unregistered, the new one not yet
    // registered), so the same-level list jumped full width and the panel came back beside
    // it — flashing, with the panel visible at both widths at once. A SideEffect runs in
    // the same apply phase as the focus change that opened/closed the group, so the stack
    // swap is atomic before the next frame. Registering an unchanged entry is a no-op in
    // the slot, so running this on every recomposition cannot loop.
    val registration = remember { TvSubmenuRegistration() }
    androidx.compose.runtime.SideEffect {
        if (Tokens.IsTv && slot != null) {
            if (open) registration.entry = slot.register(
                TvSubmenuSlot.Entry(
                    tag = tag,
                    title = title,
                    depth = depth,
                    entered = entered,
                    autoFocus = !restorePending,
                    enterTick = enterGeneration,
                    header = header,
                    content = panelContent,
                    onExit = { latestExit.value() },
                    onExitTo = { delta -> latestExitTo.value(delta) },
                    onInsideFocus = onInsideFocus,
                ),
            ) else if (registration.entry != null) {
                // Only ever drop this instance's own entry: a closed group that never
                // registered must not unregister a same-tag group that is open.
                slot.unregister(tag, registration.entry)
                registration.entry = null
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(tag, slot) {
        onDispose { registration.entry?.let { slot?.unregister(tag, it) } }
    }
    FocusSurface(
        onClick = { if (Tokens.IsTv) enter() else savedOpen.value = !savedOpen.value },
        modifier = Modifier.focusRequester(header).tvMenuRow(tag).leftTo(app.tiviate.ui.components.LocalRowLeft.current)
            .onGloballyPositioned { headerY[0] = it.positionInRoot().y }
            .onFocusChanged {
                if (Tokens.IsTv) {
                    preview = it.isFocused
                    if (!it.isFocused) suppressed = false
                }
            }
            .onPreviewKeyEvent { e ->
                if (!Tokens.IsTv || e.type != KeyEventType.KeyDown) false
                else when (e.key) {
                    // Left returns to the previous level at once, at every level: a nested
                    // group's header goes back to its parent header, a top group's header
                    // back to the section list. The submenu hides as focus leaves.
                    Key.DirectionLeft -> {
                        entered = false
                        preview = false
                        suppressed = true
                        if (depth > 0 && parentLeft != null) scope.launch { focusRetry(parentLeft) }
                        else sectionLeftExit?.invoke()
                        true
                    }
                    // Right enters the hidden submenu: land on its topmost row.
                    Key.DirectionRight -> { enter(); true }
                    else -> false
                }
            }
            .fillMaxWidth().padding(top = if (Tokens.IsTv) 0.dp else 8.dp).heightIn(min = if (Tokens.IsTv) 56.dp else 56.dp).testTag(tag),
        container = Color.Transparent, shape = Tokens.RowShape,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (Tokens.IsTv) 9.dp else 16.dp, vertical = if (Tokens.IsTv) 4.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = if (Tokens.IsTv) (if (depth > 0) 14.sp else 16.sp) else 17.sp, lineHeight = if (Tokens.IsTv) (if (depth > 0) 17.5.sp else 20.sp) else 21.sp, fontWeight = FontWeight.Bold))
            // TV: a right arrow into the hidden submenu; phones keep the dropdown arrow.
            if (Tokens.IsTv) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Tokens.TextSecondary)
            else Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = Tokens.TextSecondary)
        }
    }
    // Phones only: the group expands in place under its header. On TV the rows live in the
    // hidden submenu panel beside the list (registered above), never under the header.
    if (!Tokens.IsTv && open) androidx.compose.runtime.CompositionLocalProvider(
        app.tiviate.ui.components.LocalSettingsMenuLevel provides 3,
        app.tiviate.ui.components.LocalRowLeft provides app.tiviate.ui.components.LocalRowLeft.current,
        LocalFoldedDepth provides depth + 1,
    ) { content() }
}

private fun nextPreset(p: BufferPreset) = BufferPreset.entries[(p.ordinal + 1) % BufferPreset.entries.size]

/** The launcher icon (TV or player styles); the one picked shows once Tiviate leaves the screen (see AppIcons). */
@Composable
private fun AppIconPicker() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shown = remember { app.tiviate.AppIcons.current(context) }
    var picked by remember { mutableStateOf(app.tiviate.AppIcons.pending(context) ?: shown) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        app.tiviate.AppIcons.all.forEach { c ->
            val selected = c == picked
            FocusSurface(
                onClick = { app.tiviate.AppIcons.choose(context, c); picked = c },
                modifier = Modifier.leftTo(app.tiviate.ui.components.LocalRowLeft.current).testTag("app_icon_${c.key}")
                    .then(if (selected) Modifier.border(1.5.dp, Tokens.Cyan, Tokens.SmallShape) else Modifier),
                container = if (selected) Tokens.Selected else Tokens.Surface,
                shape = Tokens.SmallShape,
            ) {
                Column(Modifier.width(96.dp).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(c.preview), contentDescription = null, modifier = Modifier.size(64.dp))
                    Text(
                        t(c.label), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = if (selected) Tokens.Cyan else Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    )
                }
            }
        }
    }
    if (picked != shown) Caption(t("The new icon appears after you leave Tiviate."))
}

@Composable
private fun AppearanceSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(transform) }
    // TV: Language (with its rows) lives here under Appearance, between the Appearance
    // and Channels groups; phones keep Language in General, unchanged.
    var pickLanguage by remember { mutableStateOf(false) }
    if (pickLanguage) {
        app.tiviate.ui.player.ChoiceDialog(
            title = t("Language"),
            choices = listOf(app.tiviate.ui.player.Choice(t("TV's language"), settings.language == null) { pickLanguage = false; update { it.copy(language = null) } }) +
                app.tiviate.ui.I18n.LANGUAGES.map { (tag, name) ->
                    app.tiviate.ui.player.Choice(name, settings.language == tag) { pickLanguage = false; update { it.copy(language = tag) } }
                },
            tag = "language_dialog",
            onDismiss = { pickLanguage = false }, backToDismiss = true,
        )
        return
    }
    SectionColumn {
        SettingsGroup(t("Font"), "setting_font_group", phoneHeading = false) {
        // Explicit Font menu: size (small/medium/large, whole UI + bottom menu) and
        // Traditional/Simplified Chinese, without hunting through Language.
        ValueRow(t("Font size"), settings.fontSize.label, "setting_font_size") {
            update { it.copy(fontSize = when (it.fontSize) {
                app.tiviate.data.FontSize.SMALL -> app.tiviate.data.FontSize.MEDIUM
                app.tiviate.data.FontSize.MEDIUM -> app.tiviate.data.FontSize.LARGE
                else -> app.tiviate.data.FontSize.SMALL
            }) }
        }
        ValueRow(t("Chinese script"), if (settings.language == "zh") "简体中文" else "繁體中文", "setting_chinese_script") {
            update { it.copy(language = if (it.language == "zh") "zh-Hant" else "zh") }
        }
        // Reddit (dberthia): the guide's text apart from the rest of the app.
        ValueRow(t("TV guide font size"), settings.guideFontSize?.label ?: t("Same as the app"), "setting_guide_font_size") {
            update { it.copy(guideFontSize = app.tiviate.ui.guide.nextGuideFontSize(it.guideFontSize)) }
        }
        }
        SettingsGroup(t("Appearance"), "setting_appearance_group", phoneHeading = false) {
        ValueRow(t("Accent colour"), settings.accent.label, "setting_accent", swatch = androidx.compose.ui.graphics.Color(settings.accent.argb)) { update { it.copy(accent = app.tiviate.data.AccentColor.entries.after(it.accent)) } }
        ValueRow(t("Background"), settings.backgroundTheme.label, "setting_background") { update { it.copy(backgroundTheme = app.tiviate.data.BackgroundTheme.entries.after(it.backgroundTheme)) } }
        ValueRow(t("Panel transparency"), "${settings.panelTransparency} %", "setting_transparency") { update { it.copy(panelTransparency = listOf(0, 20, 40, 60).after(it.panelTransparency)) } }
        ToggleRow(t("Solid black info bar"), settings.solidInfoBar, { update { it.copy(solidInfoBar = !it.solidInfoBar) } }, tag = "setting_solid_info_bar")
        // Discussion #183: the info bar's words stay readable when the panels are made see-through for the guide.
        if (!settings.solidInfoBar) ValueRow(t("Info bar transparency"), "${settings.infoBarTransparency} %", "setting_info_bar_transparency") { update { it.copy(infoBarTransparency = listOf(0, 20, 40, 60).after(it.infoBarTransparency)) } }
        ToggleRow(t("Animations"), settings.animations, { update { it.copy(animations = !it.animations) } }, tag = "setting_animations")
        ToggleRow(t("Loading spinner"), settings.loadingSpinner, { update { it.copy(loadingSpinner = !it.loadingSpinner) } }, tag = "setting_loading_spinner", caption = t("The spinning wheel while a channel opens or changes."))
        }
        if (Tokens.IsTv) {
        SettingsGroup(t("Language"), "setting_general_language_group", phoneHeading = false) {
        ValueRow(t("Language"), settings.language?.let { tag -> app.tiviate.ui.I18n.LANGUAGES.firstOrNull { it.first == tag }?.second } ?: t("TV's language"), "setting_language") { pickLanguage = true }
        ToggleRow(
            t("Show the TV guide"), settings.guideScreen, { update { it.copy(guideScreen = !it.guideScreen) } }, tag = "setting_guide_screen",
            caption = t("When off, Tiviate opens fullscreen, Right opens the channel list and Back leaves the app.") +
                (if (!settings.guideScreen) " " + t("The TV guide is still in the player's options when your playlist has one.") else ""),
        )
        // GitHub #63 (trmdi): Back from the guide back to the channel, not out of Tiviate.
        ToggleRow(t("Back in the TV guide returns to the channel"), settings.guideBackToVideo, { update { it.copy(guideBackToVideo = !it.guideBackToVideo) } }, tag = "setting_guide_back_to_video", caption = t("Back then goes between the channel and the TV guide; leave Tiviate with Exit Tiviate in the options."))
        ToggleRow(t("Keep the channel playing in Settings"), settings.playInSettings, { update { it.copy(playInSettings = !it.playInSettings) } }, tag = "setting_play_in_settings", caption = t("To lock Settings with a PIN: Parental control \u2192 Lock Settings too."))
        }
        }
        SettingsGroup(t("Channels"), "setting_appearance_channels_group") {
        ToggleRow(t("Bigger channel logos"), settings.bigLogos, { update { it.copy(bigLogos = !it.bigLogos) } }, tag = "setting_big_logos")
        ValueRow(t("Logo style"), settings.logoStyle.label, "setting_logo_style") { update { it.copy(logoStyle = app.tiviate.data.LogoStyle.entries.after(it.logoStyle)) } }
        ToggleRow(t("Two-line channel names"), settings.twoLineNames, { update { it.copy(twoLineNames = !it.twoLineNames) } }, tag = "setting_two_line_names")
        ToggleRow(t("Show channel numbers"), settings.showChannelNumbers, { update { it.copy(showChannelNumbers = !it.showChannelNumbers) } }, tag = "setting_show_numbers")
        ToggleRow(t("Prefer the guide's channel logos"), settings.guideLogosFirst, { update { it.copy(guideLogosFirst = !it.guideLogosFirst) } }, tag = "setting_guide_logos_first", caption = t("Off: the playlist's logo comes first and the guide's icon fills in where it has none."))
        val logoContext = androidx.compose.ui.platform.LocalContext.current
        var folderNote by remember { mutableStateOf<String?>(null) }
        val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching { logoContext.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                update { it.copy(logoFolder = uri.toString()) }
            }
        }
        NavRow(
            if (settings.logoFolder == null) t("Choose a logos folder") else t("Change the logos folder"),
            { runCatching { folderPicker.launch(null) }.onFailure { folderNote = t("This device can't pick a folder.") } },
            tag = "setting_logo_folder",
            caption = folderNote ?: t("Pictures named like a channel (for example \"BBC One.png\") replace its logo."),
        )
        if (settings.logoFolder != null) NavRow(t("Stop using the folder"), { update { it.copy(logoFolder = null) } }, tag = "setting_logo_folder_off")
        // Logos and posters load again from the provider: for pictures that changed or broke.
        val imageContext = androidx.compose.ui.platform.LocalContext.current
        var cacheCleared by remember { mutableStateOf(false) }
        NavRow(if (cacheCleared) t("Picture cache cleared") else t("Clear picture cache"), {
            coil3.SingletonImageLoader.get(imageContext).let { it.memoryCache?.clear(); it.diskCache?.clear() }
            cacheCleared = true
        }, tag = "setting_clear_images")
        }
        SettingsGroup(t("Groups list"), "setting_appearance_groups_group") {
        ToggleRow(t("Show \"All channels\""), settings.showAllChannels, { update { it.copy(showAllChannels = !it.showAllChannels) } }, tag = "setting_show_all")
        // GitHub #139: every enabled playlist's channels in one group (with two playlists or more).
        ToggleRow(t("Show \"All channels in all playlists\""), settings.allPlaylistsChannels, { update { it.copy(allPlaylistsChannels = !it.allPlaylistsChannels) } }, tag = "setting_all_playlists_channels")
        ToggleRow(t("Show \"Favorites\""), settings.showFavoritesGroup, { update { it.copy(showFavoritesGroup = !it.showFavoritesGroup) } }, tag = "setting_show_favorites")
        ToggleRow(t("Show \"Recent\""), settings.showRecentGroup, { update { it.copy(showRecentGroup = !it.showRecentGroup) } }, tag = "setting_show_recent")
        ToggleRow(t("Show \"Catch-up\": every channel with an archive"), settings.showCatchupGroup, { update { it.copy(showCatchupGroup = !it.showCatchupGroup) } }, tag = "setting_show_catchup")
        ToggleRow(t("Channel counts beside the groups"), settings.groupCounts, { update { it.copy(groupCounts = !it.groupCounts) } }, tag = "setting_group_counts")
        ToggleRow(t("Playlists as sections in the groups"), settings.playlistSections, { update { it.copy(playlistSections = !it.playlistSections) } }, tag = "setting_playlist_sections")
        ToggleRow(t("Continue watching on the TV's home screen"), settings.homeWatchNext, { update { it.copy(homeWatchNext = !it.homeWatchNext) } }, tag = "setting_home_watch_next", caption = t("Films and episodes you haven't finished appear in the home screen's Watch Next row (Android TV, not Fire TV)."))
        ToggleRow(t("Show Favorites only"), settings.favoritesOnly, { update { it.copy(favoritesOnly = !it.favoritesOnly) } }, tag = "setting_favorites_only", caption = t("The groups list offers only your favorites, and every playlist opens on them."))
        // Hide, show and order the playlist's groups (also in a channel's menu): where people coming from other players look.
        settings.activePlaylistId?.let { pid ->
            val nav = LocalNavigator.current
            NavRow(t("Manage groups"), { nav.push(Screen.ManageGroups(pid)) }, tag = "setting_manage_groups", rightOpens = true)
        }
        }
        SettingsGroup(t("TV guide"), "setting_appearance_guide_group") {
        // TVs only: the phone guide has one look.
        if (LocalFormFactor.current == FormFactor.TV) ValueRow(t("Guide style"), settings.guideStyle.label, "setting_guide_style") {
            update { it.copy(playbackGuide = it.playbackGuide.copy(guideStyle = app.tiviate.data.GuideStyle.entries.after(it.guideStyle))) }
        }
        ToggleRow(t("TV guide over the full-screen video"), settings.guideOverlay, { update { it.copy(guideOverlay = !it.guideOverlay) } }, tag = "setting_guide_overlay")
        if (!settings.guideOverlay) ToggleRow(t("Smaller video preview in the TV guide"), settings.guideSmallPreview, { update { it.copy(guideSmallPreview = !it.guideSmallPreview) } }, tag = "setting_guide_small_preview")
        ToggleRow(t("Two-line programme titles in the guide"), settings.twoLineTitles, { update { it.copy(twoLineTitles = !it.twoLineTitles) } }, tag = "setting_two_line_titles")
        ToggleRow(
            t("Colour shows by genre"), settings.genreColours, { update { it.copy(genreColours = !it.genreColours) } }, tag = "setting_genre_colours",
            caption = t("Movies purple, series pink, sports orange, news blue, kids yellow, documentaries teal. Not every guide says the genre."),
        )
        ValueRow(t("Highlight in the TV guide"), settings.guideHighlight.label, "setting_guide_highlight") {
            update { it.copy(guideHighlight = GuideHighlight.entries.after(it.guideHighlight)) }
        }
        }
        SettingsGroup(t("Screens"), "setting_appearance_screens_group") {
        ToggleRow(t("Channel list with a small video window"), settings.listPreview, { update { it.copy(listPreview = !it.listPreview) } }, tag = "setting_list_preview")
        ToggleRow(t("Stay on the channel list after switching"), settings.stayOnList, { update { it.copy(stayOnList = !it.stayOnList) } }, tag = "setting_stay_on_list")
        // TV: the cursor landing on a channel always plays it, so there is no delay to set.
        if (!Tokens.IsTv) ValueRow(t("Play the channel you stop on in the list"), if (settings.autoplayDelaySec == 0) t("Off") else "after ${settings.autoplayDelaySec} s", "setting_autoplay") {
            update { it.copy(autoplayDelaySec = listOf(0, 1, 2, 3).after(it.autoplayDelaySec)) }
        }
        ToggleRow(t("Show what's on in the channel list"), settings.listShowProgramme, { update { it.copy(listShowProgramme = !it.listShowProgramme) } }, tag = "setting_list_programme")
        ToggleRow(t("Show programme descriptions"), settings.listShowDescription, { update { it.copy(listShowDescription = !it.listShowDescription) } }, tag = "setting_list_description")
        if (LocalFormFactor.current == FormFactor.TV) {
            ToggleRow(t("The channel's programmes beside the list"), settings.programmesBesideList, { update { it.copy(programmesBesideList = !it.programmesBesideList) } }, tag = "setting_programmes_beside_list", caption = t("Right goes to them: OK plays an aired one from the archive, the one on now, or sets a reminder for a later one."))
            // Discussion #131 (baloo2): with both off, the Channels action shows the list alone.
            ToggleRow(t("The channel's details beside the list"), settings.detailsBesideList, { update { it.copy(detailsBesideList = !it.detailsBesideList) } }, tag = "setting_details_beside_list", caption = t("What's on and next beside the list when its programmes aren't shown. With both off, only the channel list opens."))
        }
        if (!Tokens.IsTv) ValueRow(
            t("Close the channel list and options after"),
            if (settings.panelTimeoutSec == 0) t("Never") else "${settings.panelTimeoutSec} s",
            "setting_panel_timeout",
        ) { update { it.copy(panelTimeoutSec = listOf(0, 10, 20, 30).after(it.panelTimeoutSec)) } }
        }
        SettingsGroup(t("Search"), "setting_appearance_search_group") {
        ToggleRow(t("Favorites first in search"), settings.searchFavoritesFirst, { update { it.copy(searchFavoritesFirst = !it.searchFavoritesFirst) } }, tag = "setting_search_favorites_first")
        ToggleRow(t("Remember recent searches"), settings.searchHistoryOn, {
            update { it.copy(searchHistoryOn = !it.searchHistoryOn, recentSearches = if (it.searchHistoryOn) emptyList() else it.recentSearches) }
        }, tag = "setting_search_history")
        ToggleRow(t("Movies and series in search"), settings.searchLibrary, { update { it.copy(searchLibrary = !it.searchLibrary) } }, tag = "setting_search_library")
        ToggleRow(
            t("Also search descriptions, cast and directors"), settings.searchDetails, { update { it.copy(searchDetails = !it.searchDetails) } }, tag = "setting_search_details",
            caption = t("Programme descriptions and series' cast, director and story; with a TMDB key (Settings → API keys), also films by actor or director. Slower on very big guides."),
        )
        ToggleRow(t("Remember watched programmes"), settings.programmeHistoryOn, {
            update { it.copy(programmeHistoryOn = !it.programmeHistoryOn, programmeHistory = if (it.programmeHistoryOn) emptyList() else it.programmeHistory) }
        }, tag = "setting_programme_history", caption = t("Search shows the programmes you watched lately; OK plays one again from catch-up when the channel has it."))
        }
        SettingsGroup(t("Info bar"), "setting_appearance_info_bar_group") {
        ToggleRow(t("Show video and sound details"), settings.showStreamBadges, { update { it.copy(showStreamBadges = !it.showStreamBadges) } }, tag = "setting_stream_badges", caption = t("The resolution, frame rate and sound format beside the channel's name."))
        ToggleRow(t("Show playlist and group name in the info bar"), settings.showPlaylistAndGroup, { update { it.copy(showPlaylistAndGroup = !it.showPlaylistAndGroup) } }, tag = "setting_show_source")
        val seconds = settings.bannerTimeoutMs / 1000
        ValueRow(t("Info bar stays for"), "$seconds s", "setting_banner_timeout") { update { it.copy(bannerTimeoutMs = nextBanner(it.bannerTimeoutMs)) } }
        if (Tokens.IsTv) {
            // Bottom menu size and the button hide switches are same-level rows here, not
            // children of a folded "Bottom menu" header: nested inside that header the hide
            // switches could not be reached with the remote. The explicit Down/Right and Up
            // links below keep the pair reachable even where focus search would skip a row;
            // Left still returns to the Info bar header via the entered group, and OK on the
            // hide switches opens the visible/hidden button ordering page.
            val bottomMenuSizeFocus = remember { FocusRequester() }
            val buttonHideFocus = remember { FocusRequester() }
            // 100% is twice the old compact size; each press steps down to 50% (that old size), then back to 100%.
            ValueRow(
                t("Bottom menu size"), "${settings.bottomMenuScalePercent} %", "setting_bottom_menu_scale",
                modifier = Modifier.focusRequester(bottomMenuSizeFocus).onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
                        buttonHideFocus.requestFocus(); true
                    } else false
                },
            ) {
                update { it.copy(bottomMenuScalePercent = app.tiviate.data.BOTTOM_MENU_SCALE_STEPS.after(it.bottomMenuScalePercent)) }
            }
            val nav = LocalNavigator.current
            NavRow(
                t("Button hide switches"),
                { nav.push(Screen.OptionCards) },
                tag = "setting_button_menu_hide",
                caption = t("Choose which buttons show in the one bottom menu row. Same setting as Remote control → Menu buttons."),
                modifier = Modifier.focusRequester(buttonHideFocus).onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) {
                        bottomMenuSizeFocus.requestFocus(); true
                    } else false
                },
                rightOpens = true,
            )
            Folded(t("History / current channel"), "setting_player_history") {
                ToggleRow(t("Show \"Recent\""), settings.showRecentGroup, { update { it.copy(showRecentGroup = !it.showRecentGroup) } }, tag = "setting_player_show_recent")
                ValueRow(t("Channels to keep"), "${settings.recentCount}", "setting_player_recent_count") {
                    update { it.copy(recentCount = listOf(20, 50, 100).after(it.recentCount)) }
                }
                ValueRow(t("Add a channel after watching for"), "${settings.recentDelaySec} s", "setting_player_recent_delay") {
                    update { it.copy(recentDelaySec = listOf(3, 5, 10, 30).after(it.recentDelaySec)) }
                }
                NavRow(t("Clear history"), {
                    scope.launch { graph.playlists.clearAllHistory(); graph.player.clearPrevious() }
                }, tag = "setting_player_clear_history")
            }
            ValueRow(
                t("Panel timeout (seconds)"),
                if (settings.panelTimeoutSec == 0) t("Never") else "${settings.panelTimeoutSec}",
                "setting_player_panel_timeout",
                caption = t("The info box and bottom menu close by themselves after this many idle seconds."),
            ) { update { it.copy(panelTimeoutSec = listOf(5, 10, 20, 30, 0).after(it.panelTimeoutSec)) } }
        }
        // TV: the clock is its own Time settings group under Appearance (below);
        // phones keep it here in the info bar group.
        if (!Tokens.IsTv) {
        ToggleRow(t("Show clock"), settings.showClock, { update { it.copy(showClock = !it.showClock) } }, tag = "setting_appearance_clock")
        Folded(t("Clock"), "setting_clock_group") {
            ValueRow(t("Clock size"), settings.clockSize.label, "setting_clock_size") { update { it.copy(clockSize = app.tiviate.data.ClockSize.entries.after(it.clockSize)) } }
            if (Tokens.IsTv) ValueRow(t("Clock format"), settings.clockFormat.label, "setting_clock_format") { update { it.copy(clockFormat = app.tiviate.data.ClockFormat.entries.after(it.clockFormat)) } }
            if (Tokens.IsTv) ValueRow(t("Clock background"), settings.clockBackground.label, "setting_clock_background") { update { it.copy(clockBackground = app.tiviate.data.ClockBackground.entries.after(it.clockBackground)) } }
            ToggleRow(t("Show the date"), settings.clockShowDate, { update { it.copy(clockShowDate = !it.clockShowDate) } }, tag = "setting_clock_date")
            ValueRow(t("Clock on the video"), settings.clockCorner.label, "setting_clock_corner") { update { it.copy(clockCorner = app.tiviate.data.ClockCorner.entries.after(it.clockCorner)) } }
        }
        }
        }
        if (Tokens.IsTv) {
            // Time settings: its own same-level group under Appearance, so focus
            // on it previews the clock rows and Right/OK enters them; Left/Back
            // returns to this group. Moved here from Playback at the viewer's ask.
            SettingsGroup(t("Time settings"), "setting_clock_group", phoneHeading = false) {
                ToggleRow(t("Show clock"), settings.showClock, { update { it.copy(showClock = !it.showClock) } }, tag = "setting_appearance_clock", caption = if (settings.showClock) t("On") else t("Off"))
                ValueRow(t("Clock size"), settings.clockSize.label, "setting_clock_size") { update { it.copy(clockSize = app.tiviate.data.ClockSize.entries.after(it.clockSize)) } }
                ValueRow(t("Clock format"), settings.clockFormat.label, "setting_clock_format") { update { it.copy(clockFormat = app.tiviate.data.ClockFormat.entries.after(it.clockFormat)) } }
                ValueRow(t("Clock background"), settings.clockBackground.label, "setting_clock_background") { update { it.copy(clockBackground = app.tiviate.data.ClockBackground.entries.after(it.clockBackground)) } }
                ToggleRow(t("Show the date"), settings.clockShowDate, { update { it.copy(clockShowDate = !it.clockShowDate) } }, tag = "setting_clock_date")
                ValueRow(t("Clock on the video"), settings.clockCorner.label, "setting_clock_corner") { update { it.copy(clockCorner = app.tiviate.data.ClockCorner.entries.after(it.clockCorner)) } }
            }
        }
        // Discussion #83: set once, so folded away. Both builds (the Play build leaves out the old name's icon: AppIcons).
        Folded(t("App icon"), "setting_app_icon_group") { AppIconPicker() }
    }
}

private fun nextBanner(ms: Int): Int = listOf(3_000, 4_000, 6_000, 8_000).let { list -> list[(list.indexOf(ms).coerceAtLeast(0) + 1) % list.size] }

@Composable
private fun OtherSection() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var done by remember { mutableStateOf(false) }
    SectionColumn {
        SettingsGroup(t("Backup"), "setting_other_backup_group", phoneHeading = false) {
            BackupRows(heading = !Tokens.IsTv)
        }
        SettingsGroup(t("Recent channels"), "setting_recent_channels_group") {
        ValueRow(t("Channels to keep"), "${settings.recentCount}", "setting_recent_count") {
            scope.launch { graph.settings.update { it.copy(recentCount = listOf(20, 50, 100).after(it.recentCount)) } }
        }
        ValueRow(t("Add a channel after watching for"), "${settings.recentDelaySec} s", "setting_recent_delay") {
            scope.launch { graph.settings.update { it.copy(recentDelaySec = listOf(3, 5, 10, 30).after(it.recentDelaySec)) } }
        }
        NavRow(if (done) t("History cleared") else t("Clear history"), {
            settings.activePlaylistId?.let { pid -> scope.launch { graph.playlists.clearHistory(pid); done = true } }
        }, tag = "clear_history")
        }
    }
}

@Composable
private fun AboutSection(onOpenSection: (Section) -> Unit = {}) {
    var reporting by remember { mutableStateOf(false) }
    SectionColumn {
        if (Tokens.IsTv) {
            // Advanced sections live here so the first level stays the screenshot ten.
            // (MOVE has its banner above the sections, so it isn't repeated here.)
            SettingsGroup(t("More"), "setting_about_more_group", phoneHeading = false) {
                Section.entries.filter { it !in ClassicSections && it != Section.MOVE }.forEach { s ->
                    NavRow(s.label, { onOpenSection(s) }, tag = s.tag)
                }
            }
        }
        SettingsGroup(t("About"), "setting_about_group", phoneHeading = false) {
            AboutHero()
        }
        // Google Play builds can't update themselves (Play's rule): Play does it, and the rest of the section stays.
        SettingsGroup(t("Updates"), "setting_about_updates_group") {
            if (BuildConfig.SELF_UPDATE) UpdateRows() else PlayUpdateRows()
        }
        // Xivimate TV: no Help and feedback menu (phones keep it).
        if (!Tokens.IsTv) {
        SettingsGroup(t("Help and feedback"), "setting_about_help_group") {
        val context = androidx.compose.ui.platform.LocalContext.current
        val scope = rememberCoroutineScope()
        var logNote by remember { mutableStateOf<String?>(null) }
        NavRow(
            t("Send logs"), { scope.launch { if (!app.tiviate.data.Logs.share(context)) logNote = t("No app on this device can receive the log.") } }, tag = "about_send_logs",
            caption = logNote ?: t("Shares Tiviate's recent log as a text file for a bug report. Links are cut down to their server name and logins are taken out."),
        )
        // Owner (4 Dec 2026): a report straight to the developer, also from a TV with no app to share to (GitHub #31).
        if (app.tiviate.data.Reports.available) {
            val graph = LocalGraph.current
            val settings by graph.settings.screenSettings.collectAsStateWithLifecycle(graph.settings.latest)
            NavRow(
                t("Send a report to the developer"), { reporting = true }, tag = "about_send_report",
                caption = t("Sends what Tiviate did lately (what played, errors), the Tiviate version and the device model to the developer. Logins and links are taken out."),
            )
            ToggleRow(
                t("Send crash and problem reports automatically"), settings.autoCrashReports,
                { scope.launch { graph.settings.update { it.copy(autoCrashReports = !it.autoCrashReports) } } }, tag = "setting_auto_crash_reports",
            )
        }
        // Google Play builds: no donation links in the app (Play's payments policy), the website and the privacy policy linked.
        if (!BuildConfig.PLAY) SupportRows()
        LinkPanel(t("Website"), WEBSITE_URL, "about_website")
        if (BuildConfig.PLAY) LinkPanel(t("Privacy policy"), PRIVACY_URL, "about_privacy")
        }
        }
        SettingsGroup(t("Legal"), "setting_about_legal_group") {
        Column(Modifier.fillMaxWidth().reachableByRemote().background(Tokens.Surface, AboutPanel).padding(horizontal = 20.dp, vertical = 18.dp).testTag("about_legal"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LegalText(t("Tiviate is a player only. It does not provide, host or store any channels, playlists or streams."))
            LegalText(t("You add your own subscription from your own provider, and you are responsible for having the right to watch it."))
            // The same line in both builds: naming another app invites a trademark flag (Google Play), and this says it all.
            LegalText(t("Tiviate is an independent project. It is not affiliated with any other IPTV app or provider, and contains none of their code, images or text."))
            LegalText(t("No accounts, no ads and no tracking: your logins stay on this device."))
            Text(t("Licence: GNU GPL v3.0"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
            LegalText(
                t("Open-source components: AndroidX Media3 (ExoPlayer), Jetpack Compose & Compose for TV, Room, WorkManager, ") +
                    t("DataStore, Paging (Apache-2.0); OkHttp & Okio, Moshi (Apache-2.0); Coil (Apache-2.0); XZ for Java (0BSD); Kotlin (Apache-2.0); ") +
                    t("Jellyfin FFmpeg decoder and FFmpeg (GPL-3.0)."),
            )
        }
        }
    }
    // Outside the scrolling column, like the other sections' dialogs: inside it a phone's sheet had no height to fill.
    if (reporting) ReportDialog { reporting = false }
}

private val AboutPanel = RoundedCornerShape(24.dp)

/**
 * A panel with nothing to press (QR codes, the legal text) that the remote can still reach: Down moves onto it, so the
 * page scrolls to it; a ring shows it is there. Without it, focus stopped at the last button and the rest stayed hidden.
 */
@Composable
private fun Modifier.reachableByRemote(): Modifier {
    var focused by remember { mutableStateOf(false) }
    // Join the level's row chain too, so Up/Down step onto (and off) this panel like a row;
    // a group whose only content is such a panel (About, Legal) is then enterable at all.
    val chainEntry = rememberTvRowChainEntry()
    return then(chainEntry).onFocusChanged { focused = it.isFocused }
        .focusable()
        .then(if (focused) Modifier.border(Tokens.FocusBorder, Tokens.Cyan, AboutPanel) else Modifier)
}

@Composable
private fun LegalText(text: String) = Text(text, style = TextStyle(color = Tokens.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp))

/** About's header (design A): the app with its version and what it is, then who made it. */
@Composable
private fun AboutHero() {
    // TV: the About group's only content, so it must take the focus itself (see reachableByRemote);
    // entering that group otherwise landed nowhere and the arrows did nothing.
    Column(Modifier.fillMaxWidth().then(if (Tokens.IsTv) Modifier.reachableByRemote() else Modifier).background(Tokens.Surface, AboutPanel).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // The logo layer of the adaptive icon (as on the welcome screen); the Play build's resources give TVphile's.
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(app.tiviate.R.mipmap.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(84.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(app.tiviate.APP_NAME, style = TextStyle(color = Tokens.Text, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp))
                    Text(
                        BuildConfig.VERSION_NAME,
                        Modifier.background(Tokens.Cyan.copy(alpha = 0.16f).compositeOver(Tokens.Surface), Tokens.PillShape).padding(horizontal = 12.dp, vertical = 4.dp),
                        style = TextStyle(color = Tokens.Cyan, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    )
                }
                Text(t("A player for your own IPTV playlists. Tiviate doesn't provide any channels or content."), style = TextStyle(color = Tokens.TextSecondary, fontSize = 14.sp, lineHeight = 20.sp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Tokens.Background))
        if (Tokens.IsTv) {
            // Xivimate TV credit: upstream project only, no personal profile link.
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tf("A fork based on %s", "https://$PROJECT_URL"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                Text(tf("Developer: %s", t("Anonymous")), style = TextStyle(color = Tokens.TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            }
        } else {
            // Who made it.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).background(Tokens.BrandGradient, CircleShape), contentAlignment = Alignment.Center) {
                    Text("AK", style = TextStyle(color = Tokens.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold))
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tf("Made by %s", AUTHOR_NAME), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                    Text("github.com/$AUTHOR_GITHUB", style = TextStyle(color = Tokens.Cyan, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                    // Google Play builds update only through Play.
                    Text(
                        if (BuildConfig.PLAY) tf("Source code: %s", PROJECT_URL) else tf("Source code and updates: %s", PROJECT_URL),
                        style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                    )
                }
            }
        }
    }
}

/**
 * Support Tiviate: QR codes for the maker's PayPal page and UPI ID on TVs (Fire TV has no browser); on phones, buttons
 * that open PayPal and the phone's UPI app.
 */
@Composable
private fun SupportRows() {
    val context = androidx.compose.ui.platform.LocalContext.current
    fun open(uri: String) = runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    Heading(t("Support Tiviate"))
    Caption(t("Tiviate is free. If you like it, you can support it with PayPal or UPI."))
    if (LocalFormFactor.current == FormFactor.TV) {
        Row(Modifier.fillMaxWidth().reachableByRemote().background(Tokens.Surface, AboutPanel).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            for ((label, uri, shown, tag) in listOf(
                listOf("PayPal", DONATE_URL, DONATE_URL.removePrefix("https://"), "support_paypal"),
                listOf("UPI", UPI_URI, UPI_ID, "support_upi"),
            )) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.tiviate.ui.components.QrImage(uri, 120.dp, Modifier.testTag(tag))
                    Text(label, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                    Text(shown, style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium))
                }
            }
        }
    } else {
        NavRow(t("Donate with PayPal"), { open(DONATE_URL) }, tag = "support_paypal_open", caption = DONATE_URL.removePrefix("https://"))
        NavRow(t("Pay with UPI"), { open(UPI_URI) }, tag = "support_upi_open", caption = "UPI: $UPI_ID")
    }
}

const val DONATE_URL = "https://paypal.me/amitoo7"
const val UPI_ID = "amitk2108@ptyes"
/** A UPI payment link any UPI app opens (or scans as a QR code): the amount is the payer's to choose. */
const val UPI_URI = "upi://pay?pa=$UPI_ID&pn=Amit%20Kumar&cu=INR"

/** The maker of Tiviate, shown in Settings → About (and in the README). */
const val AUTHOR_NAME = "Amit Kumar"
const val AUTHOR_GITHUB = "Amitk2108"
const val PROJECT_URL = "github.com/Amitk2108/tiviate"

/**
 * A link: a QR code on TVs (Fire TV has no browser), a button on phones. Google Play wants the privacy policy reachable in
 * the app; the website is where the rest is (the GitHub build's support page among it).
 */
@Composable
private fun LinkPanel(title: String, url: String, tag: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (LocalFormFactor.current == FormFactor.TV) {
        Row(Modifier.fillMaxWidth().reachableByRemote().background(Tokens.Surface, AboutPanel).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            app.tiviate.ui.components.QrImage(url, 96.dp, Modifier.testTag(tag))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                Text(url.removePrefix("https://"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium))
            }
        }
    } else {
        NavRow(title, {
            runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, tag = "${tag}_open", caption = url.removePrefix("https://"))
    }
}

const val WEBSITE_URL = "https://amitcoder.com/tvphile"

/** GitHub build, where Google Play is: install TVphile from Play, hand it everything, then uninstall this copy (owner, 29 Dec 2026). */
@Composable
private fun MoveToPlayRows() {
    val pkg = app.tiviate.data.backup.AppMove.newPackage ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    if (remember { !app.tiviate.data.backup.AppMove.storeAvailable(context) }) return
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(app.tiviate.data.backup.AppMove.newAppInstalled(context)) }
    var current by remember { mutableStateOf(app.tiviate.data.backup.AppMove.newAppTakesEverything(context)) }
    var sent by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    // Back from Google Play: installed now?
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        installed = app.tiviate.data.backup.AppMove.newAppInstalled(context)
        current = app.tiviate.data.backup.AppMove.newAppTakesEverything(context)
        onPauseOrDispose { }
    }
    Heading(t("Move to TVphile on Google Play"))
    Caption(t("TVphile is on Google Play, where it updates by itself. Install it, then move your playlists, favourites, channel changes, film progress and settings to it with one button. Recordings stay here."))
    NavRow(
        t("1. Install TVphile from Google Play"), { app.tiviate.data.backup.AppMove.openStore(context, pkg) }, tag = "move_install",
        caption = if (installed) t("Installed") else t("Opens its page on Google Play"),
    )
    // An older TVphile from Play (before 1.6.0) would leave this device's own settings behind: it is updated first.
    if (installed && !current) NavRow(
        t("2. Update TVphile on Google Play first"), { app.tiviate.data.backup.AppMove.openStore(context, pkg) }, tag = "move_update",
        caption = t("Version 1.6.0 or newer takes every setting along"),
    )
    if (installed && current) NavRow(t("2. Move my data to TVphile"), {
        scope.launch {
            val json = app.tiviate.data.backup.Backup(graph.db, graph.settings, BuildConfig.VERSION_NAME).toMoveJson(app.tiviate.data.backup.AppMove.prefsJson(context))
            sent = runCatching { app.tiviate.data.backup.AppMove.send(context, json, pkg) }.getOrDefault(false)
            status = if (sent) null else t("TVphile didn't open. Open it once from the home screen, then try again.")
        }
    }, tag = "move_send", caption = t("TVphile opens and asks before it replaces what it has"))
    if (sent) NavRow(
        t("3. Uninstall this copy"), { app.tiviate.data.backup.AppMove.openOwnAppSettings(context) }, tag = "move_uninstall",
        caption = t("When everything is in TVphile: opens this copy's app page, where Uninstall is"),
    )
    status?.let { Caption(it) }
}

const val PRIVACY_URL = "https://amitcoder.com/tvphile/privacy.html"


/** Google Play builds: updates come from Play; its page is a button away, and "what's new" works as on GitHub. */
@Composable
private fun PlayUpdateRows() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    NavRow(t("Updates come from Google Play"), { app.tiviate.data.backup.AppMove.openStore(context, context.packageName) }, tag = "update_play", caption = t("Opens its page on Google Play"))
    ToggleRow(t("Show what's new after an update"), settings.whatsNew, { scope.launch { graph.settings.update { it.copy(whatsNew = !it.whatsNew) } } }, tag = "setting_whats_new", caption = t("A few lines about the new version, once, the first time it opens."))
}

@Composable
private fun UpdateRows() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    NavRow(if (checking) t("Updating…") else t("Check for updates"), {
            if (checking) return@NavRow
            checking = true
            result = null
            scope.launch {
                val latest = try {
                    app.tiviate.data.update.UpdateChecker.latest(graph.http, settings.testBuilds)
                } finally {
                    checking = false
                }
                result = when {
                    latest == null -> t("Couldn't check for updates")
                    app.tiviate.data.update.UpdateChecker.isNewer(latest.version, BuildConfig.VERSION_NAME, settings.testBuilds) -> { app.tiviate.ui.components.UpdatePrompt.release = latest; null }
                    else -> t("You have the latest version")
                }
            }
        }, tag = "about_check_updates", caption = result)
    ToggleRow(t("Check for updates automatically"), settings.checkUpdates, { scope.launch { graph.settings.update { it.copy(checkUpdates = !it.checkUpdates) } } }, tag = "setting_check_updates")
    ToggleRow(t("Show what's new after an update"), settings.whatsNew, { scope.launch { graph.settings.update { it.copy(whatsNew = !it.whatsNew) } } }, tag = "setting_whats_new", caption = t("A few lines about the new version, once, the first time it opens."))
    ToggleRow(t("Test builds"), settings.testBuilds, { scope.launch { graph.settings.update { it.copy(testBuilds = !it.testBuilds) } } }, tag = "setting_test_builds", caption = t("Early versions with the newest fixes, before the release. They can have new bugs; the next release replaces them."))
}

/**
 * Restores the backup at [uri] (its playlists' channels load first), then restarts the screens; [done] says whether it
 * worked. The guides and Movies & Series load afterwards in the background: waiting for a big guide kept the dialog up
 * for many minutes (GitHub #45).
 */
internal fun restoreBackup(graph: app.tiviate.AppGraph, activity: android.app.Activity, uri: android.net.Uri, done: (Boolean) -> Unit) {
    graph.appScope.launch {
        val ok = runCatching {
            val json = app.tiviate.data.backup.BackupFiles.read(activity, uri)
            restoreJson(graph, json)
            // The move from the GitHub build: its track picks, second-player channels, rotation and icon too.
            app.tiviate.data.backup.AppMove.restorePrefs(activity, json)
        }.isSuccess
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            done(ok)
            if (ok) activity.recreate()
        }
    }
}

/** A backup's data, settings and channels; then the guides and films in the background. */
internal suspend fun restoreJson(graph: app.tiviate.AppGraph, json: String) {
    graph.player.stop()
    app.tiviate.data.backup.Backup(graph.db, graph.settings, BuildConfig.VERSION_NAME).restore(json) { id -> graph.playlists.syncChannels(id) }
    graph.playlists.loadGuidesAndLibraries()
}

/** A backup file opened from a file manager: restore it, or not. */
@Composable
internal fun RestoreBackupDialog(uri: android.net.Uri, onClose: () -> Unit) {
    val graph = LocalGraph.current
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    // While restoring the buttons go away; if it fails they return and need the focus back (TV).
    LaunchedEffect(busy, failed) { if (!busy && failed && Tokens.IsTv) focusSoon(first) }
    // Back closes it, also while restoring (that goes on, and the screens restart when it's done): on a TV the dialog
    // had no way out (GitHub #45).
    androidx.activity.compose.BackHandler { onClose() }
    app.tiviate.ui.organise.DialogFrame(t("Restore this backup?"), "restore_backup_dialog", onDismiss = { onClose() }) {
        Caption(
            when {
                failed -> t("Couldn't read this backup")
                busy -> t("Restoring… loading your channels")
                else -> t("It replaces the playlists, favourites and settings on this TV.")
            },
        )
        if (!busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(t("Restore"), {
                    val a = activity ?: return@ActionButton
                    busy = true
                    restoreBackup(graph, a, uri) { ok -> busy = false; if (ok) onClose() else failed = true }
                }, Modifier.focusRequester(first), primary = true, tag = "restore_backup_confirm")
                ActionButton(t("Cancel"), onClose, tag = "restore_backup_cancel")
            }
        }
    }
}

/** A backup or sync payload sent over MCP: asks for explicit viewer confirmation on screen before replacing the setup. */
@Composable
internal fun RestoreJsonDialog(request: PendingJsonRestore, onClose: () -> Unit) {
    val graph = LocalGraph.current
    val activity = LocalContext.current as? Activity
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    // While restoring the buttons go away; if it fails they return and need the focus back (TV).
    LaunchedEffect(busy, failed) { if (!busy && failed && Tokens.IsTv) focusSoon(first) }
    BackHandler { onClose() }
    val title = when (request) {
        is PendingJsonRestore.Backup -> t("Restore this backup?")
        is PendingJsonRestore.Sync -> t("Apply synced setup?")
    }
    DialogFrame(title, "restore_json_dialog", onDismiss = { onClose() }) {
        Caption(
            when {
                failed -> t("Couldn't read this backup")
                busy -> t("Restoring… loading your channels")
                else -> t("Sent from a device on your network. It replaces the playlists, favourites and settings on this TV.")
            },
        )
        if (!busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(t("Cancel"), onClose, Modifier.focusRequester(first), primary = true, tag = "restore_json_cancel")
                ActionButton(t("Restore"), {
                    val a = activity ?: return@ActionButton
                    busy = true
                    graph.appScope.launch {
                        val ok = runCatching {
                            val mine = runCatching { org.json.JSONObject(graph.deviceSync.side.snapshot()) }.getOrNull()
                            val json = app.tiviate.data.ai.McpTools.withOwnSecrets(request.json, mine)
                            when (request) {
                                is PendingJsonRestore.Backup -> restoreJson(graph, json)
                                is PendingJsonRestore.Sync -> graph.deviceSync.side.apply(json)
                            }
                        }.isSuccess
                        withContext(Dispatchers.Main) {
                            busy = false
                            if (ok) {
                                onClose()
                                a.recreate()
                            } else {
                                failed = true
                            }
                        }
                    }
                }, tag = "restore_json_confirm")
            }
        }
    }
}

/** "Send a report to the developer": what happened, in the viewer's words, then Send. */
@Composable
private fun ReportDialog(onClose: () -> Unit) {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var note by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val closeButton = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    // Sent removes the Send button that had the focus; Close takes it (TV).
    LaunchedEffect(sent) { if (sent && Tokens.IsTv) focusSoon(closeButton) }
    androidx.activity.compose.BackHandler { onClose() }
    app.tiviate.ui.organise.DialogFrame(t("Send a report to the developer"), "report_dialog", onDismiss = { onClose() }) {
        if (!sent) {
            TvTextField(t("What happened? (you can leave it empty)"), note, { note = it }, Modifier.fillMaxWidth().focusRequester(first), tag = "report_note", keyboardType = androidx.compose.ui.text.input.KeyboardType.Text)
            // The owner (7 Dec 2026): reports came in anonymous and couldn't be answered. Only if the viewer fills it in.
            TvTextField(t("How can I reach you? (optional: an email, or a Reddit or GitHub name)"), contact, { contact = it }, Modifier.fillMaxWidth(), tag = "report_contact", keyboardType = androidx.compose.ui.text.input.KeyboardType.Email)
        }
        Caption(status ?: t("Sends what Tiviate did lately (what played, errors), the Tiviate version and the device model to the developer. Logins and links are taken out."))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!sent) ActionButton(if (busy) t("Sending…") else t("Send"), {
                if (busy) return@ActionButton
                busy = true
                graph.appScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    status = runCatching { app.tiviate.data.Reports.send(context, graph.http, "report", if (contact.isBlank()) note else listOf(note.trim(), "Contact: ${contact.trim()}").filter { it.isNotEmpty() }.joinToString("\n\n")) }.fold(
                        { n -> sent = true; tf("Sent, report number %d. Mention it when you write about the problem.", n) },
                        { e -> tf("Couldn't send the report: %s", e.message ?: "") },
                    )
                    busy = false
                }
            }, primary = true, tag = "report_send")
            ActionButton(if (sent) t("Close") else t("Cancel"), onClose, Modifier.focusRequester(closeButton), tag = "report_close")
        }
    }
}

@Composable
private fun BackupRows(classic: Boolean = false, heading: Boolean = true) {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? android.app.Activity
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf(emptyList<app.tiviate.data.backup.BackupFile>()) }
    var confirm by remember { mutableStateOf<android.net.Uri?>(null) }
    // TV: the confirm panel takes the focus when it appears, and gives it back to the restore
    // row when it closes (its buttons are removed with it).
    val confirmFirst = remember { FocusRequester() }
    val restoreRow = remember { FocusRequester() }
    var wasConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) {
        if (Tokens.IsTv && confirm != null) focusSoon(confirmFirst)
        else if (Tokens.IsTv && wasConfirm) focusSoon(restoreRow)
        wasConfirm = confirm != null
    }
    val backup = remember { app.tiviate.data.backup.Backup(graph.db, graph.settings, BuildConfig.VERSION_NAME) }
    LaunchedEffect(Unit) { backups = app.tiviate.data.backup.BackupFiles.list(context) }

    fun restore(uri: android.net.Uri) {
        val a = activity
        if (a == null) {
            // busy was set before this return, leaving every backup row dead.
            status = t("Couldn't read this backup")
            return
        }
        busy = true
        status = t("Restoring… loading your channels")
        restoreBackup(graph, a, uri) { ok -> busy = false; if (!ok) status = t("Couldn't read this backup") }
    }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirm = uri
    }
    val writePermission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    if (!classic && heading) {
        Heading(t("Backup"))
        Caption(t("Backups include your playlist logins — keep the file private."))
    }
    // Design A: one panel of rows (back up, restore from a file, each saved backup, move), not a line of buttons.
    NavRow(if (classic) t("Back up data") else t("Back up now"), {
            if (busy) return@NavRow
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) { writePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE); return@NavRow }
            scope.launch {
                // A save that fails says so, with the reason (it said "Couldn't read this backup", Reddit), and logs it.
                status = runCatching {
                    val where = app.tiviate.data.backup.BackupFiles.save(context, backup.toJson())
                    tf("Saved to %s", where) + if (where.startsWith("Android/data/")) " " +
                        t("This TV doesn't let apps save in Download, so it's in Tiviate's own folder, which goes if Tiviate is uninstalled: copy it elsewhere to keep it.") else ""
                }
                    .getOrElse { e ->
                        app.tiviate.data.EventLog.note("Backup", "save failed: $e")
                        tf("Couldn't save the backup: %s", e.message ?: e.javaClass.simpleName)
                    }
                backups = app.tiviate.data.backup.BackupFiles.list(context)
            }
        }, tag = "backup_now")
    val openPicker: () -> Unit = {
        // Report #158: Fire TV has no file picker.
        runCatching { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }.onFailure { status = t("This device can't pick a file.") }
    }
    var browsing by remember { mutableStateOf(false) }
    val onTv = LocalFormFactor.current == FormFactor.TV
    // TVs: Tiviate's own folders, which the remote can use (Reddit, Sir-3842: Fire TV's picker showed the file but couldn't select it).
    NavRow(if (classic) t("Restore data") else t("Restore a backup"), { if (onTv) browsing = true else openPicker() }, tag = "backup_pick", caption = if (classic) null else t("Choose a file…"), modifier = Modifier.focusRequester(restoreRow))
    if (browsing) app.tiviate.ui.welcome.BackupBrowserDialog({ browsing = false; confirm = it }, { browsing = false }) { browsing = false; openPicker() }
    backups.take(5).forEach { f ->
        NavRow(t("Restore") + ": " + f.name.substringAfter("-backup-").removeSuffix(".json"), { confirm = f.uri }, tag = "backup_restore_${f.name}")
    }
    // Moving to the renamed app on Google Play (owner, 8 Dec 2026): the whole backup handed straight to it.
    if (!classic) app.tiviate.data.backup.AppMove.newPackage?.takeIf { app.tiviate.data.backup.AppMove.storeAvailable(context) }?.let { pkg ->
        val name = app.tiviate.data.backup.AppMove.newName ?: pkg
        NavRow(tf("Move everything to %s", name), {
            if (busy) return@NavRow
            // An older TVphile from Play would leave this device's own settings behind: updated first (as on the move page).
            if (app.tiviate.data.backup.AppMove.newAppInstalled(context) && !app.tiviate.data.backup.AppMove.newAppTakesEverything(context)) {
                status = t("Version 1.6.0 or newer takes every setting along")
                app.tiviate.data.backup.AppMove.openStore(context, pkg)
                return@NavRow
            }
            scope.launch {
                val sent = runCatching { app.tiviate.data.backup.AppMove.send(context, backup.toMoveJson(app.tiviate.data.backup.AppMove.prefsJson(context)), pkg) }.getOrDefault(false)
                if (!sent) status = tf("Install %s from Google Play, then try again.", name)
            }
        }, tag = "backup_move", caption = tf("Sends your playlists, favourites, channel changes, film progress and settings straight to %s. Recordings stay here.", name))
    }
    status?.let { Caption(it) }
    confirm?.let { uri ->
        Column(Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(24.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("Restore this backup?"), style = TextStyle(color = Tokens.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold))
            Caption(t("It replaces the playlists, favourites and settings on this TV."))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(t("Restore"), { confirm = null; restore(uri) }, Modifier.focusRequester(confirmFirst), primary = true, tag = "backup_confirm")
                // One of the backups listed here (not a file picked elsewhere): it can be deleted too (Reddit).
                if (backups.any { it.uri == uri }) ActionButton(t("Delete"), {
                    confirm = null
                    scope.launch {
                        status = if (app.tiviate.data.backup.BackupFiles.delete(context, uri)) t("Backup deleted")
                            else t("Couldn't delete this backup. Delete it with a file manager.")
                        backups = app.tiviate.data.backup.BackupFiles.list(context)
                    }
                }, tag = "backup_delete", icon = androidx.compose.material.icons.Icons.Rounded.Delete)
                ActionButton(t("Cancel"), { confirm = null }, tag = "backup_cancel")
            }
        }
    }
}
