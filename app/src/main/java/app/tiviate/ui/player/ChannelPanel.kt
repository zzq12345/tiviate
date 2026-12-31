package app.tiviate.ui.player

import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.RoundedCornerShape
import app.tiviate.ui.components.ListFocusRoom
import kotlinx.coroutines.launch
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.History
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Text
import app.tiviate.data.Category
import app.tiviate.data.NowNext
import app.tiviate.data.db.CategoryRow
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.ui.components.ChannelLogo
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.HoldStepper
import app.tiviate.ui.components.ProgressLine
import app.tiviate.ui.components.formatTime
import app.tiviate.ui.components.minutesLeft
import app.tiviate.ui.components.progressOf
import app.tiviate.ui.components.rememberNow
import app.tiviate.ui.theme.Tokens
import app.tiviate.ui.components.RemoteImage
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import app.tiviate.ui.t
import app.tiviate.ui.tf

sealed interface RailEntry {
    data object Search : RailEntry
    data object Sports : RailEntry
    data class Pick(val category: Category, val label: String, val count: Int?) : RailEntry
    data class SwitchPlaylist(val playlist: PlaylistEntity) : RailEntry
    /** A section's title in [railTree]: "All playlists" (null), or the playlist in use, which OK closes and opens again. */
    data class Header(val playlist: PlaylistEntity?) : RailEntry
    data object Settings : RailEntry
    /** TV main side menu (Left from the groups): My list and Recordings, as in the guide menu. */
    data object MyList : RailEntry
    data object Recordings : RailEntry
}

/**
 * A rail row's stable identity across list changes (counts/labels change; the
 * category/playlist does not). Keying rows by index+hashCode shifted rows under the
 * focus when groups arrived or counts changed, so the focused node silently became
 * another group without a focus-change callback.
 */
internal fun railEntryKey(e: RailEntry): String = when (e) {
    RailEntry.Search -> "search"
    RailEntry.Sports -> "sports"
    RailEntry.Settings -> "settings"
    RailEntry.MyList -> "my_list"
    RailEntry.Recordings -> "recordings"
    is RailEntry.Pick -> "pick:" + when (val c = e.category) {
        is Category.Group -> "group:${c.name}"
        is Category.Custom -> "custom:${c.id}"
        else -> c.toString()
    }
    is RailEntry.SwitchPlaylist -> "switch:${e.playlist.id}"
    is RailEntry.Header -> "header:${e.playlist?.id}"
}

fun railEntries(
    groups: List<CategoryRow>,
    playlists: List<PlaylistEntity>,
    activeId: Long?,
    custom: List<app.tiviate.data.db.CustomGroupEntity> = emptyList(),
    showAll: Boolean = true,
    showFavorites: Boolean = true,
    showRecent: Boolean = true,
    /** The playlist has a guide, or scores are on: Sports is offered. */
    sports: Boolean = false,
    favoritesOnly: Boolean = false,
    showCatchup: Boolean = false,
    allPlaylistsChannels: Boolean = false,
): List<RailEntry> = buildList {
    add(RailEntry.Search)
    if (sports) add(RailEntry.Sports)
    if (showAll && !favoritesOnly) add(RailEntry.Pick(Category.All, t("All channels"), groups.sumOf { it.count }.takeIf { it > 0 }))
    if (allPlaylistsChannels && !favoritesOnly && playlists.count { it.enabled } > 1) add(RailEntry.Pick(Category.AllChannels, t("All channels in all playlists"), null))
    if (showFavorites || favoritesOnly) add(RailEntry.Pick(Category.Favorites, t("Favorites"), null))
    if ((showFavorites || favoritesOnly) && playlists.count { it.enabled } > 1) add(RailEntry.Pick(Category.AllFavorites, t("Global favorites"), null))
    if (!favoritesOnly) {
        if (showRecent) add(RailEntry.Pick(Category.Recent, t("Recent"), null))
        if (showRecent && playlists.count { it.enabled } > 1) add(RailEntry.Pick(Category.AllRecent, t("Recent from all playlists"), null))
        if (showCatchup) add(RailEntry.Pick(Category.CatchUp, t("Catch-up"), null))
        custom.forEach { add(RailEntry.Pick(Category.Custom(it.id, it.name), it.name, null)) }
        groups.forEach { g -> g.name?.let { add(RailEntry.Pick(Category.Group(it), g.shownName ?: it, g.count)) } }
    }
    playlists.filter { it.id != activeId && it.enabled }.forEach { add(RailEntry.SwitchPlaylist(it)) }
    add(RailEntry.Settings)
}

/** The player's list as playlist sections ([app.tiviate.ui.guide.groupTree]): Search and Sports first, Settings last. */
fun railTree(flat: List<RailEntry>, playlists: List<PlaylistEntity>, activeId: Long?): List<RailEntry> {
    val middle = flat.filter { it is RailEntry.Pick || it is RailEntry.SwitchPlaylist }
    val sections = app.tiviate.ui.guide.playlistSections(
        middle, playlists, activeId,
        shared = { it is RailEntry.Pick && app.tiviate.ui.guide.isAllPlaylists(it.category) },
        own = { it is RailEntry.Pick && !app.tiviate.ui.guide.isAllPlaylists(it.category) },
        header = { RailEntry.Header(it) }, other = { RailEntry.SwitchPlaylist(it) },
    )
    if (sections === middle) return flat
    return flat.filter { it == RailEntry.Search || it == RailEntry.Sports } + sections + flat.filter { it == RailEntry.Settings }
}

fun closeRailSection(entries: List<RailEntry>): List<RailEntry> =
    app.tiviate.ui.guide.closedSection(entries, { it is RailEntry.Header && it.playlist != null }, { it is RailEntry.Pick })

fun categoryLabel(c: Category) = when (c) {
    Category.All -> t("All channels")
    Category.Favorites -> t("Favorites")
    Category.AllFavorites -> t("Global favorites")
    Category.AllChannels -> t("All channels in all playlists")
    Category.AllRecent -> t("Recent from all playlists")
    Category.Recent -> t("Recent")
    Category.CatchUp -> t("Catch-up")
    is Category.Group -> c.name
    is Category.Custom -> c.name
}

/**
 * TV channel-list columns, left to right: groups, channel names, the EPG timetable, then the
 * preview box at the top right with the programme's detailed introduction under it. The widths
 * shrink together on a 960 dp TV so all four columns stay on screen; PlayerScreen sizes the
 * preview window from the same numbers (including whether the groups are showing). Focus on
 * the channels (second level) or the timetable (third) hides the groups (first level), and
 * the three visible columns split the screen 610 / 680 / 650 (the proportions the user
 * approved on a 1940-wide mockup: a wide channel list on the left, the EPG
 * timetable in the middle, and the preview on the right) at both levels
 * (groups / channels / preview, then channels / timetable / preview).
 */
internal object TvChannelPanelLayout {
    data class Widths(val groups: androidx.compose.ui.unit.Dp, val channels: androidx.compose.ui.unit.Dp, val programmes: androidx.compose.ui.unit.Dp, val right: androidx.compose.ui.unit.Dp)

    // Approved proportions 610 / 680 / 650 of 1940 (left / middle / right), so on the
    // 960 dp TV design canvas the three visible columns are about 302 / 336 / 322 dp.
    private const val LEFT = 610f / 1940f
    private const val MIDDLE = 680f / 1940f

    fun widths(screenWidth: androidx.compose.ui.unit.Dp, programmes: Boolean, groupsVisible: Boolean = true): Widths {
        if (!programmes) {
            // No timetable: the middle share goes to the channels, preview keeps its width.
            val groups = if (groupsVisible) screenWidth * LEFT else 0.dp
            val channels = screenWidth * (LEFT + MIDDLE) - groups
            return Widths(groups, channels, 0.dp, screenWidth - groups - channels)
        }
        // Groups showing: groups / channels / preview = 610 / 680 / 650, timetable hidden.
        // Groups hidden: channels / timetable / preview = 610 / 680 / 650. The preview
        // column keeps the same width at both levels; the timetable takes the
        // middle share. On a 960 dp TV both splits are about 302 / 336 / 322.
        if (groupsVisible) {
            val groups = screenWidth * LEFT
            val channels = screenWidth * MIDDLE
            // Remainder, so the three columns always add up to the full width (no rounding gap).
            return Widths(groups, channels, 0.dp, screenWidth - groups - channels)
        }
        val channels = screenWidth * LEFT
        val timetable = screenWidth * MIDDLE
        return Widths(0.dp, channels, timetable, screenWidth - channels - timetable)
    }

    /**
     * Height reserved at the top of the right column for the preview picture: about 60% of
     * the column's height (the 16:9 design canvas is screenWidth * 9/16 tall, so 324 dp of
     * 540 dp on a 960 dp TV), leaving the lower 40% for the channel name and EPG details.
     * PlayerScreen sizes the video window from this same number.
     */
    fun previewHeight(screenWidth: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp =
        screenWidth * 9f / 16f * 0.60f
}

/**
 * Channel list over the right of the video, with an optional categories rail at the far right and a details card
 * for the focused channel (programme image, times, description and what's next).
 */
@OptIn(FlowPreview::class)
@Composable
fun ChannelPanel(
    channels: LazyPagingItems<ChannelEntity>,
    category: Category,
    current: ChannelEntity?,
    categoriesFocused: Boolean,
    railEntries: List<RailEntry>,
    favorites: Set<String>,
    nowNext: Map<String, NowNext>,
    /** TV: every channel's timetable, preloaded whole when the list opened (see PlayerViewModel). */
    preloadedProgrammes: Map<String, List<app.tiviate.data.db.ProgrammeEntity>> = emptyMap(),
    showNumbers: Boolean,
    /** Number the rows 1, 2, 3… instead of the channels' own numbers ("Number favorites", in Favorites). */
    numberFromOne: Boolean = false,
    showProgramme: Boolean,
    showDescription: Boolean,
    initialIndex: Int,
    requestNowNext: (Collection<String>) -> Unit,
    onTune: (ChannelEntity) -> Unit,
    onRowMenu: (ChannelEntity) -> Unit = {},
    /** Hold OK on a group in the categories (GitHub #14: its rename / hide / lock menu). */
    onGroupMenu: (Category) -> Unit = {},
    autoplayDelaySec: Int = 0,
    onAutoplay: (ChannelEntity) -> Unit = {},
    onRail: (RailEntry) -> Unit,
    onOpenRail: () -> Unit,
    onCloseRail: () -> Unit,
    onBrowse: (Category) -> Unit = {},
    /** GitHub #198: Left past the groups (and the other playlists) opens the side menu; null: Left stops there. */
    onMenu: (() -> Unit)? = null,
    /** Raised by one when the channel menu closes: the row highlighted last (the one held) gets the focus back. */
    refocus: Int = 0,
    /** "Loop lists": a single Down on the last row goes to the first, Up on the first to the last. */
    wrap: Boolean = false,
    /** "Left goes back to aired programmes": on such a channel Left opens [onArchive], a held Left the groups. */
    hasArchive: (ChannelEntity) -> Boolean = { false },
    onArchive: (ChannelEntity) -> Unit = {},
    /** GitHub #83, #84 (TV): the focused channel's programmes beside the list; Right goes into them, OK [onProgramme]. */
    programmes: Boolean = false,
    /** Discussion #131: the focused channel's details card beside the list; off with [programmes] off = the list alone. */
    details: Boolean = true,
    /** An aired programme the channel's archive still has. */
    playable: (ChannelEntity, app.tiviate.data.db.ProgrammeEntity) -> Boolean = { _, _ -> false },
    onProgramme: (ChannelEntity, app.tiviate.data.db.ProgrammeEntity) -> Unit = { _, _ -> },
    /** "Preview in the channel list" (the video in a window at the top right): the programme's description goes under it. */
    descriptionUnderVideo: Boolean = false,
    /** Discussion #173: the playing stream's tags (quality, sound, its languages), shown with [current]'s details. */
    currentBadges: List<String> = emptyList(),
    /** Something modal is over the panel (error card, channel menu): don't take the focus back until it goes. */
    focusSuspended: Boolean = false,
    /** TV main side menu order/hidden (Settings \u2192 Side menu), as in the guide. */
    menuOrder: List<String> = app.tiviate.data.DEFAULT_MENU_ENTRIES,
    menuHidden: Set<String> = emptySet(),
) {
    val programmeFocus = remember { FocusRequester() }
    // Attached to the programme row that last had the focus, so closing the right-hand
    // menu returns there instead of to the programme on now ([programmeFocus]).
    val programmeReturnFocus = remember { FocusRequester() }
    // Bumped on Right from a channel into its programmes: land on the topmost programme.
    var programmeEntryTick by remember { mutableIntStateOf(0) }
    // The programme the programmes column describes, for the space under the video window (discussion #121).
    var about by remember { mutableStateOf<app.tiviate.data.db.ProgrammeEntity?>(null) }
    val leftPress = remember { app.tiviate.ui.components.LongPressDetector() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (initialIndex - 3).coerceAtLeast(0))
    val rowFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf<ChannelEntity?>(current) }
    // The programmes column and details beside the list follow the focused channel at once:
    // the whole category's EPG is preloaded when the list opens, so following the remote is
    // a cache read, not a query to wait for.
    var settled by remember { mutableStateOf<ChannelEntity?>(current) }
    // Each row's focus handle, to give the focus back to the row the channel menu was opened on.
    val rowHandles = remember(category) { HashMap<Long, FocusRequester>() }
    // TV: a handle per row index as well, so wrap/page jumps can land on a row that is
    // still a paging placeholder (no channel id yet) instead of giving up on it.
    val rowIndexHandles = remember(category) { HashMap<Int, FocusRequester>() }
    val now = rememberNow()
    val focusManager = LocalFocusManager.current
    // TV accordion: group submenus (channels) start hidden; picking a group expands its channels below it.
    val tvAccordion = app.tiviate.ui.flavorFormFactor == app.tiviate.ui.FormFactor.TV
    // TV layout: the menu (Search / Sports / Settings) is a far-right column, opened with Right.
    var menuFocused by remember { mutableStateOf(false) }
    // TV: Left from the groups (first level) flips to the main side menu (Search/TV/My list/
    // Recordings/Settings) over the groups column, focus on TV; Right from the far-right menu
    // (the last level) flips there too. Right/Left/Back/TV returns to where it was opened from.
    var mainMenuFocused by remember { mutableStateOf(false) }
    // Where closing that menu hands the focus back: "channels", "programmes" or "groups".
    var menuReturn by remember { mutableStateOf("channels") }
    var mainMenuReturn by remember { mutableStateOf("groups") }
    var panelHasFocus by remember { mutableStateOf(false) }
    var railRefocus by remember { mutableIntStateOf(0) }
    // Right-hand menu rows (Settings/Search/Sports plus Exit at the bottom): handles so
    // Up/Down wrap round the ends instead of stopping on Settings or Exit.
    val menuHandles = remember { List(4) { FocusRequester() } }
    var focusedMenuIndex by remember { mutableIntStateOf(0) }
    // Which menu entry has the focus, by identity: entries come and go (Sports appears
    // once the guide loads), which shifts indices under a stale [focusedMenuIndex] and
    // made Up/Down from Exit wrap to the wrong entry.
    var focusedMenuEntry by remember { mutableStateOf<RailEntry?>(null) }
    var focusedMenuExit by remember { mutableStateOf(false) }
    // Autoplay: the channel you rest on starts playing after a short pause. On TV the cursor
    // landing on a channel always starts it (a short debounce, so a fast scroll tunes nothing);
    // the phone keeps its "Play the channel you stop on" setting (0 = off).
    // snapshotFlow, not effect keys: reading `focused` in composition to key the effects
    // recomposed the whole panel on every Up/Down step. collectLatest keeps the same
    // debounce (a new focus cancels the pending tune/settle).
    LaunchedEffect(autoplayDelaySec) {
        snapshotFlow { listOf(focused?.id, focused?.stableKey, categoriesFocused, menuFocused, mainMenuFocused) }.collectLatest { keys ->
            val f = focused
            if (f == null || keys[2] == true || keys[3] == true || keys[4] == true) return@collectLatest
            val waitMs = when {
                Tokens.IsTv -> 220L
                autoplayDelaySec > 0 -> autoplayDelaySec * 1_000L
                else -> return@collectLatest
            }
            delay(waitMs)
            onAutoplay(f)
        }
    }
    LaunchedEffect(tvAccordion) {
        snapshotFlow { focused }.collectLatest { f -> settled = f }
    }
    fun pageRows() = (listState.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)

    // Holding Up/Down steps on its own (faster the longer it is held): the remote's own repeats
    // arrive unevenly and every one restarts the focus scroll, which reads as stuttering.
    val holdScope = rememberCoroutineScope()
    // Loop lists (Reddit, a viewer's email): only the press itself wraps; a hold stops at the end as before.
    var focusedIndex by remember { mutableStateOf(-1) }
    val firstStep = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    /** The row that has the focus this moment; -1 while none has. */
    var rowInFocus by remember { mutableStateOf(-1) }
    val wrapping = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    // Reddit (Djjubee), Up on the first channel: the last rows load late, and once they are in, the list builds the row again
    // and its focus falls to the video behind (requestFocus() says neither, Compose 1.11). Asked until the row keeps it, or
    // the viewer presses the next key.
    fun wrapTo(index: Int) {
        wrapping[0]?.cancel()
        wrapping[0] = holdScope.launch {
            listState.scrollToItem(index)
            var kept = 0
            repeat(180) {
                // The list can reload meanwhile (report 452: 40 rows left of 9 671); peek past its end throws.
                if (index >= channels.itemCount) return@launch
                if (rowInFocus == index) {
                    if (++kept >= 40) return@launch
                } else {
                    kept = 0
                    // TV: by index, so a placeholder row at either end can still take the focus.
                    if (!(tvAccordion && rowIndexHandles.getOrPut(index) { FocusRequester() }.tryFocus())) {
                        channels.peek(index)?.id?.let { id -> runCatching { rowHandles.getOrPut(id) { FocusRequester() }.requestFocus() } }
                    }
                }
                delay(16)
            }
        }
    }
    LaunchedEffect(refocus) {
        if (refocus <= 0) return@LaunchedEffect
        val held = focused
        val at = focusedIndex
        focusSoon(held?.let { rowHandles[it.id] } ?: rowFocus)
        // The held row may have just left the list (Hide channel; Reddit, Tokyotree: Up/Down then started at the top): the
        // channel now in its place takes the focus.
        if (held == null || at < 0) return@LaunchedEffect
        val gone = kotlinx.coroutines.withTimeoutOrNull(2_000) {
            androidx.compose.runtime.snapshotFlow { channels.itemCount > 0 && channels.peek(at.coerceAtMost(channels.itemCount - 1))?.id.let { it != null && it != held.id } }
                .first { it }
        }
        if (gone == true) wrapTo(at.coerceAtMost(channels.itemCount - 1))
    }
    val hold = remember(wrap, channels, rowHandles) { HoldStepper { delta ->
        val first = firstStep.getAndSet(false)
        val last = channels.itemCount - 1
        when {
            // TV: a single press at either end wraps round whatever "Loop lists" says, so
            // Up/Down never stop dead in the channel column; a hold still stops at the end.
            // >=, not ==: the list can shrink under the focused row, leaving its index past the end.
            last > 0 && delta > 0 && focusedIndex >= last -> if ((wrap || tvAccordion) && first) wrapTo(0)
            last > 0 && delta < 0 && focusedIndex == 0 -> if ((wrap || tvAccordion) && first) wrapTo(last)
            else -> focusManager.moveFocus(if (delta < 0) FocusDirection.Up else FocusDirection.Down)
        }
    } }
    androidx.compose.runtime.DisposableEffect(hold) { onDispose { hold.stop() } }

    LaunchedEffect(listState, channels) {
        // TV: no debounce — the visible rows ask at once (a priority lane ahead of the
        // whole-category preload); the phone keeps its settle delay.
        val visible = snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
        (if (tvAccordion) visible else visible.debounce(120))
            // The list may have shrunk (category switch) since these indices were measured.
            .collect { indices -> requestNowNext(indices.filter { it < channels.itemCount }.mapNotNull { i -> channels.peek(i)?.epgRef }) }
    }
    // Deep in a long category the target row is a placeholder at first: focus it once it has loaded.
    val targetLoaded by remember(channels, initialIndex) {
        derivedStateOf { initialIndex < channels.itemCount && channels.peek(initialIndex) != null }
    }
    // Another group (or the start row moved): bring the start row on screen so it can take the focus.
    LaunchedEffect(category, initialIndex) {
        listState.scrollToItem((initialIndex - 3).coerceAtLeast(0))
    }
    // An empty group (Catch-up without archives, Favorites before the first one) has no row to focus: its message takes
    // the focus so Left and OK still lead back to the groups (Reddit: an empty group kept the remote stuck).
    val emptyFocus = remember { FocusRequester() }
    var expandedCategory by remember { mutableStateOf<Category?>(null) }
    val menuFocus = remember { FocusRequester() }
    LaunchedEffect(menuFocused) {
        if (!menuFocused) return@LaunchedEffect
        if (tvAccordion) repeat(60) { if (menuFocus.tryFocus()) return@LaunchedEffect; delay(16) } else focusSoon(menuFocus)
    }
    // Back to the channel row the focus was on, brought back on screen first: the old code
    // asked only the list's start row, which deep in a group is not composed any more, so
    // closing the right-hand menu could hand the focus to nothing and kill every arrow.
    fun focusChannelRow() {
        holdScope.launch {
            if (channels.itemCount == 0) {
                repeat(30) { if (emptyFocus.tryFocus()) return@launch; delay(16) }
                return@launch
            }
            if (focusedIndex >= 0) runCatching { listState.scrollToItem((focusedIndex - 3).coerceAtLeast(0)) }
            val handle = focused?.let { rowHandles[it.id] }
            repeat(30) {
                if (handle?.tryFocus() == true) return@launch
                if (rowFocus.tryFocus()) return@launch
                delay(16)
            }
        }
    }
    fun focusRowAt(index: Int) {
        if (channels.itemCount == 0) { focusChannelRow(); return }
        val target = index.coerceIn(0, channels.itemCount - 1)
        holdScope.launch {
            listState.scrollToItem((target - 3).coerceAtLeast(0))
            repeat(30) {
                // By index: the target row may still be a paging placeholder with no id.
                if (rowIndexHandles.getOrPut(target) { FocusRequester() }.tryFocus()) return@launch
                delay(16)
            }
            focusChannelRow()
        }
    }
    fun openMenu(from: String) { menuReturn = from; menuFocused = true }
    fun openMainMenu(from: String) { mainMenuReturn = from; menuFocused = false; mainMenuFocused = true }
    fun closeMenu() {
        menuFocused = false
        when (menuReturn) {
            // The groups column becomes active again and takes the focus back itself.
            "groups" -> Unit
            "programmes" -> holdScope.launch {
                // Back to the programme that had the focus, not the one on now.
                repeat(30) {
                    if (programmeReturnFocus.tryFocus()) return@launch
                    if (programmeFocus.tryFocus()) return@launch
                    delay(16)
                }
                focusChannelRow()
            }
            else -> focusChannelRow()
        }
    }
    fun closeMainMenu() {
        mainMenuFocused = false
        // Hand the focus back to the level the main menu was opened from (groups take it
        // back themselves when their column becomes active again).
        menuReturn = mainMenuReturn
        closeMenu()
    }
    // Right from the channels: into the programmes when there are any, else the far-right menu.
    fun openRightFromChannels() {
        if (programmes && focused?.epgRef != null) {
            settled = focused // Right opens this channel's programmes, not the last rested one
            // The programme column takes the focus at its topmost row (entryTick below);
            // programmeFocus alone pointed at the programme on now, mid-list.
            programmeEntryTick++
        } else openMenu("channels")
    }
    androidx.activity.compose.BackHandler(enabled = menuFocused) { closeMenu() }
    // Back from the main side menu returns to the channel panel groups, as Right does.
    androidx.activity.compose.BackHandler(enabled = mainMenuFocused) { closeMainMenu() }
    // Back steps up one level: groups -> channels -> closed, as Left does. Without
    // this the player's Back closed the whole panel from the groups column.
    androidx.activity.compose.BackHandler(enabled = tvAccordion && categoriesFocused && !menuFocused && !mainMenuFocused) { onCloseRail() }
    // Focus recovery (TV): the error card or channel menu over the panel takes the focus and
    // can hand it to nothing when it goes; take it back to wherever the viewer was. Never
    // while something modal is still up ([focusSuspended]).
    LaunchedEffect(tvAccordion) {
        snapshotFlow { listOf(panelHasFocus, focusSuspended, menuFocused, mainMenuFocused, categoriesFocused, focused?.id) }.collectLatest {
            if (!tvAccordion || focusSuspended || panelHasFocus || mainMenuFocused) return@collectLatest
            delay(400)
            when {
                menuFocused -> repeat(30) { if (menuFocus.tryFocus()) return@collectLatest; delay(16) }
                categoriesFocused -> railRefocus++
                else -> focusChannelRow()
            }
        }
    }
    LaunchedEffect(categoriesFocused, expandedCategory, channels.itemCount, targetLoaded, initialIndex) {
        // TV: never steal the focus from the right-hand menu or a modal over the panel when
        // the paging count changes under them; recovery above hands it back afterwards.
        if (tvAccordion && (menuFocused || mainMenuFocused || focusSuspended)) return@LaunchedEffect
        if (!categoriesFocused || expandedCategory != null) {
            // DeepListTest (upstream): the list opens before its rows load. Taken for an empty group, the message got the
            // focus, and when the rows came it fell to the first one on screen, 4 above the playing channel. The message
            // waits until loading is over, and the start row is asked again (requestFocus() doesn't throw for a row not
            // laid out yet, Compose 1.11) until a row has the focus; then it stops, so a viewer already moving isn't
            // pulled back. TV asks with tryFocus(), which only succeeds once the row really takes it.
            repeat(120) {
                val loading = channels.loadState.refresh is androidx.paging.LoadState.Loading
                when {
                    channels.itemCount > 0 -> {
                        if (tvAccordion) { if (rowFocus.tryFocus()) return@LaunchedEffect }
                        else runCatching { rowFocus.requestFocus() }
                    }
                    !loading -> {
                        if (tvAccordion) { if (emptyFocus.tryFocus()) return@LaunchedEffect }
                        else { runCatching { emptyFocus.requestFocus() }; return@LaunchedEffect }
                    }
                }
                delay(16)
                if (focusedIndex >= 0) return@LaunchedEffect
            }
        }
    }

    // TV layout is drawn on the fixed 960 dp design canvas (Theme normalizes density to it),
    // so column widths must come from that canvas, not the system's screenWidthDp: on a box
    // reporting e.g. 1280 dp the 20/30/50 columns overflowed the canvas, the preview column
    // was squeezed and the 16:9 preview (sized from the same numbers in PlayerScreen) was
    // covered/cropped by the channel and programme columns.
    val screenWidth = if (Tokens.IsTv) Tokens.TvDesignWidthDp.dp
        else androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
    LaunchedEffect(categoriesFocused) { if (categoriesFocused) expandedCategory = null }
    @Composable
    fun ChannelColumn(modifier: Modifier) {
        Column(
            modifier
                .background(panelBackground())
                .padding(top = if (Tokens.IsTv) 12.dp else 24.dp, start = 16.dp, end = 12.dp)
                .testTag("channel_panel"),
        ) {
            // TV: no group-name title on top of the channel list — the groups column on the
            // left already shows it (owner screenshot: "中文新聞 109" twice). The space goes
            // to the list. Phones/car screens keep it: tapping it opens the groups (GitHub #79).
            // TV, on the channels level the groups are hidden and touch has no Left key:
            // the group name stands here (not a duplicate then) and a tap goes back to the
            // groups, as Left does. Not focusable, so the remote's chain is unchanged.
            if (Tokens.IsTv && tvAccordion && !categoriesFocused) Row(
                Modifier.padding(start = 4.dp, bottom = 10.dp).testTag("channel_panel_groups_touch")
                    .pointerInput(onOpenRail, menuFocused) {
                        detectTapGestures {
                            if (menuFocused) menuFocused = false
                            onOpenRail()
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = t("Groups"), tint = Tokens.Cyan, modifier = Modifier.size(20.dp))
                Text(
                    categoryLabel(category), modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = Tokens.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                )
                if (channels.itemCount > 0 && groupCountsShown()) Text(
                    "${channels.itemCount}", modifier = Modifier.background(Tokens.Raised, Tokens.PillShape).padding(horizontal = 9.dp, vertical = 2.dp),
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold),
                )
            }
            if (!Tokens.IsTv) Row(
                Modifier.padding(start = 4.dp, bottom = 10.dp).testTag("channel_panel_title")
                    .pointerInput(onOpenRail) { detectTapGestures { onOpenRail() } },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV) {
                    androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = t("Groups"), tint = Tokens.Cyan, modifier = Modifier.size(24.dp))
                }
                Box(Modifier.size(38.dp).background(Tokens.Cyan.copy(alpha = 0.16f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    androidx.tv.material3.Icon(app.tiviate.ui.guide.groupIcon(category), contentDescription = null, tint = Tokens.Cyan, modifier = Modifier.size(20.dp))
                }
                Text(
                    categoryLabel(category), modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = Tokens.Text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.2).sp),
                )
                if (channels.itemCount > 0 && groupCountsShown()) Text(
                    "${channels.itemCount}", modifier = Modifier.background(Tokens.Raised, Tokens.PillShape).padding(horizontal = 9.dp, vertical = 2.dp),
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold),
                )
            }
            if (channels.itemCount == 0) {
                var emptyFocused by remember { mutableStateOf(false) }
                Column(
                    Modifier.padding(4.dp).fillMaxWidth()
                        .background(Tokens.Surface, RoundedCornerShape(16.dp))
                        .then(if (emptyFocused) Modifier.border(if (Tokens.IsTv) 3.dp else 2.dp, if (Tokens.IsTv) Tokens.Selector else Tokens.Cyan, RoundedCornerShape(16.dp)) else Modifier)
                        .padding(16.dp)
                        .testTag("channel_panel_empty").focusRequester(emptyFocus)
                        // TV: only while this column is the active level, so Up/Down focus
                        // search in the groups/menu can't escape sideways into here (the
                        // level state would still say groups/menu and Left would be dead).
                        .focusProperties { canFocus = !tvAccordion || (!categoriesFocused && !menuFocused && !mainMenuFocused) }
                        .onFocusChanged { emptyFocused = it.isFocused }
                        .onPreviewKeyEvent { e ->
                            val back = e.key == Key.DirectionLeft || e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                            when {
                                back -> { if (e.type == KeyEventType.KeyDown) onOpenRail(); true }
                                tvAccordion && e.key == Key.DirectionRight -> {
                                    if (e.type == KeyEventType.KeyDown) openRightFromChannels()
                                    true
                                }
                                tvAccordion && (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> true
                                else -> false
                            }
                        }
                        .focusable(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(t("No channels here yet"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                    // How a group like this fills up.
                    if (category == Category.Favorites || category == Category.AllFavorites) {
                        Text(t("Hold OK on a channel and choose Add to Favorites."), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) wrapping[0]?.cancel()
                        val archived = focused?.takeIf { e.key == Key.DirectionLeft && hasArchive(it) }
                        if (archived != null) {
                            when (leftPress.onKey(e.nativeKeyEvent)) {
                                app.tiviate.ui.components.KeyAction.Short -> onArchive(archived)
                                app.tiviate.ui.components.KeyAction.Long -> onOpenRail()
                                app.tiviate.ui.components.KeyAction.None -> Unit
                            }
                            return@onPreviewKeyEvent true
                        }
                        when (e.type) {
                            // Release stops the hold (the hold below is what moves the focus).
                            KeyEventType.KeyUp -> when (e.key) {
                                Key.DirectionUp, Key.DirectionDown -> { hold.stop(); true }
                                else -> false
                            }
                            KeyEventType.KeyDown -> when (e.key) {
                                Key.DirectionRight -> {
                                    if (tvAccordion) {
                                        // Right: into the programmes/EPG on the right, else the far-right menu.
                                        openRightFromChannels()
                                        true
                                    } else (programmes && focused?.epgRef != null).also { if (it) holdScope.launch { focusSoon(programmeFocus) } }
                                }
                                // Left: to the groups (far left on TV, left rail upstream on phone).
                                Key.DirectionLeft -> { onOpenRail(); true }
                                Key.DirectionUp, Key.DirectionDown -> {
                                    val delta = if (e.key == Key.DirectionUp) -1 else 1
                                    if (e.nativeKeyEvent.repeatCount == 0) { firstStep.set(true); hold.start(delta, holdScope) }
                                    true
                                }
                                // A page at a time: CH±, Pg± and RW/FF move the focus by one screen of rows.
                                // TV: by index inside this column — repeated focus search at the
                                // end of the list escaped sideways into groups/programmes.
                                Key.PageDown, Key.ChannelDown, Key.MediaFastForward -> {
                                    if (tvAccordion) focusRowAt((if (focusedIndex >= 0) focusedIndex else initialIndex) + pageRows())
                                    else repeat(pageRows()) { focusManager.moveFocus(FocusDirection.Down) }
                                    true
                                }
                                Key.PageUp, Key.ChannelUp, Key.MediaRewind -> {
                                    if (tvAccordion) focusRowAt((if (focusedIndex >= 0) focusedIndex else initialIndex) - pageRows())
                                    else repeat(pageRows()) { focusManager.moveFocus(FocusDirection.Up) }
                                    true
                                }
                                else -> false
                            }
                            else -> false
                        }
                    },
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 40.dp), // top: room for the first row's ring
            ) {
                items(count = channels.itemCount, key = channels.itemKey { it.id }, contentType = { "channel" }) { index ->
                    val channel = channels[index]
                    // The row the list starts on: the playing channel's place in this group, or the first row.
                    // (Keyed on the playing channel only, a group without it had no focusable row at all.)
                    val isTarget = index == initialIndex
                    var rowFocused by remember { mutableStateOf(false) }
                    // The focused row can move to another index without a focus change
                    // (the list refreshed under it): keep its index current, or the
                    // end-of-list wrap and page jumps act on where it used to be.
                    if (tvAccordion) androidx.compose.runtime.SideEffect {
                        if (rowFocused) {
                            focusedIndex = index
                            // The placeholder this row was loaded into its channel.
                            if (channel != null && focused?.id != channel.id) focused = channel
                        }
                    }
                    ChannelRow(
                        channel = channel,
                        isPlaying = channel != null && channel.stableKey == current?.stableKey,
                        isFavorite = channel != null && channel.stableKey in favorites,
                        info = if (showProgramme) channel?.epgRef?.let(nowNext::get) else null,
                        now = now,
                        showNumber = showNumbers,
                        number = if (numberFromOne) index + 1 else null,
                        modifier = (if (isTarget) Modifier.focusRequester(rowFocus) else Modifier)
                            .then(if (channel != null) Modifier.focusRequester(rowHandles.getOrPut(channel.id) { FocusRequester() }) else Modifier)
                            .then(if (tvAccordion) Modifier.focusRequester(rowIndexHandles.getOrPut(index) { FocusRequester() }) else Modifier)
                            // TV: only while this column is the active level (see the empty row above).
                            .focusProperties { canFocus = !tvAccordion || (!categoriesFocused && !menuFocused && !mainMenuFocused) }
                            .onFocusChanged {
                                rowFocused = it.isFocused
                                if (it.isFocused) rowInFocus = index else if (rowInFocus == index) rowInFocus = -1
                                // TV: a placeholder row counts too: leaving focusedIndex on the
                                // previous channel made Down on the last placeholder escape
                                // sideways and Up on the first wrap from the wrong row.
                                if (it.isFocused && (tvAccordion || channel != null)) {
                                    focusedIndex = index
                                    // A placeholder has no channel yet: clear the previous
                                    // one, or Right/Left acted on that channel instead.
                                    focused = channel
                                }
                            },
                        onClick = { channel?.let(onTune) },
                        onLongClick = { channel?.let(onRowMenu) },
                    )
                }
            }
        }
    }

    if (tvAccordion) {
        // TV layout, left to right: groups, channel names, the EPG timetable, then the preview
        // box at the top right with the programme's detailed introduction under it. The menu is
        // a far-right column over the preview column when opened (Right from the timetable).
        // Levels hide as the remote goes deeper: focus on the groups (first) shows groups +
        // channels with the third level hidden; focus on the channels (second) or the
        // timetable (third) hides the groups and shows channels + programmes + details.
        // Left walks back up (timetable -> channels -> groups), as does Back from the timetable.
        val groupEntries = railEntries.filter { it is RailEntry.Pick || it is RailEntry.SwitchPlaylist || it is RailEntry.Header }
        // Settings at the top of the right-hand menu; Exit Tiviate is added at the very bottom below.
        val menuEntries = listOf(RailEntry.Settings, RailEntry.Search, RailEntry.Sports).filter { it in railEntries }
        val layout = TvChannelPanelLayout.widths(screenWidth, programmes, groupsVisible = categoriesFocused)
        // The picture takes about 60% of the right column's height; the channel name and
        // EPG details fill the lower 40% under it.
        val previewHeight = TvChannelPanelLayout.previewHeight(screenWidth)
        Box(
            Modifier.fillMaxSize().testTag("channel_panel_tv")
                .onFocusChanged { panelHasFocus = it.hasFocus },
        ) {
            Row(Modifier.fillMaxSize()) {
                if (categoriesFocused) CategoriesRail(
                    groupEntries, category,
                    // A tap on a group while the far-right menu is up (its rows can't take
                    // focus then, but taps still land) must close the menu too, or it stays
                    // over the groups with the level state saying groups.
                    onRail = { menuFocused = false; mainMenuFocused = false; onRail(it) },
                    onClose = onCloseRail, onBrowse = onBrowse, onHold = onGroupMenu,
                    leftSide = true, active = !menuFocused && !mainMenuFocused, railWidth = layout.groups,
                    onLeftMenu = { openMainMenu("groups") }, refocus = railRefocus,
                )
                ChannelColumn(Modifier.width(layout.channels).fillMaxHeight())
                val ch = settled ?: current
                // Focus on the groups (first level) shows the channels (second) only: the
                // programmes and details (third) stay hidden until the remote is on the channels.
                if (programmes && !categoriesFocused) {
                    if (ch != null && ch.epgRef != null) {
                        // The timetable keeps the middle column; its focused programme is the
                        // one described in detail under the preview on the right.
                        ProgrammeColumn(
                            ch, now, programmeFocus, false, { playable(ch, it) }, { onProgramme(ch, it) },
                            cached = ch.epgRef?.let(preloadedProgrammes::get),
                            onLeft = { focusChannelRow() },
                            onAbout = { about = it },
                            onRight = { openMenu("programmes") },
                            width = layout.programmes, rightSide = true, entryTick = programmeEntryTick,
                            active = !menuFocused && !mainMenuFocused, returnFocus = programmeReturnFocus,
                            modifier = Modifier.fillMaxHeight(),
                        )
                    } else {
                        Column(
                            Modifier.width(layout.programmes).fillMaxHeight().background(panelBackground())
                                .padding(top = 24.dp, start = 16.dp, end = 12.dp).testTag("channel_programmes_empty"),
                        ) {
                            Text(t("No programme information"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // The preview window (PlayerScreen, top-right) shows through here.
                    Spacer(Modifier.height(previewHeight))
                    if (ch != null && !categoriesFocused) {
                        ProgrammeDetailsUnderPreview(
                            ch,
                            about?.takeIf { it.epgRef == ch.epgRef },
                            ch.epgRef?.let(nowNext::get),
                            now,
                            Modifier.weight(1f),
                        )
                    // First level: details (third level) hidden, but the area under the
                    // preview is still panel, not a black void where the video isn't.
                    } else Spacer(Modifier.weight(1f).fillMaxWidth().background(panelBackground()))
                }
            }
            if (mainMenuFocused) {
                Column(
                    Modifier.align(Alignment.CenterStart).width(layout.groups).fillMaxHeight()
                        .background(Tokens.PanelSlate.copy(alpha = 0.98f * (1f - app.tiviate.ui.theme.ThemeState.transparency / 100f)))
                        .testTag("channel_main_menu"),
                ) {
                    app.tiviate.ui.guide.TvGuideLeftMenu(
                        active = true,
                        onSearch = { mainMenuFocused = false; onRail(RailEntry.Search) },
                        onTv = { closeMainMenu() },
                        onRecordings = { mainMenuFocused = false; onRail(RailEntry.Recordings) },
                        onMyList = { mainMenuFocused = false; onRail(RailEntry.MyList) },
                        onSettings = { mainMenuFocused = false; onRail(RailEntry.Settings) },
                        onRight = { closeMainMenu() },
                        onLeft = { closeMainMenu() },
                        order = menuOrder, hidden = menuHidden,
                        focusOnTv = true,
                    )
                }
            }
            if (menuFocused) {
                Column(
                    Modifier.align(Alignment.CenterEnd).width(248.dp).fillMaxHeight()
                        .background(Tokens.PanelSlate.copy(alpha = 0.98f * (1f - app.tiviate.ui.theme.ThemeState.transparency / 100f)))
                        .padding(top = 24.dp, bottom = 16.dp, start = 12.dp, end = 12.dp)
                        .testTag("channel_menu_right")
                        .onPreviewKeyEvent { e ->
                            when {
                                // Left closes back to the column the menu was opened from;
                                // Right (this is the last level) flips to the main side menu, focus on TV.
                                e.key == Key.DirectionLeft -> {
                                    if (e.type == KeyEventType.KeyDown) closeMenu()
                                    true
                                }
                                e.key == Key.DirectionRight -> {
                                    if (e.type == KeyEventType.KeyDown) openMainMenu(menuReturn)
                                    true
                                }
                                e.key == Key.DirectionUp || e.key == Key.DirectionDown -> {
                                    if (e.type == KeyEventType.KeyDown) {
                                        val total = menuEntries.size + 1 // + Exit at the bottom
                                        val delta = if (e.key == Key.DirectionUp) -1 else 1
                                        val current = if (focusedMenuExit) menuEntries.size
                                            else menuEntries.indexOf(focusedMenuEntry).takeIf { it >= 0 }
                                                ?: focusedMenuIndex.coerceIn(0, total - 1)
                                        menuHandles[(current + delta).mod(total)].tryFocus()
                                    }
                                    true
                                }
                                else -> false
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    menuEntries.forEachIndexed { i, entry ->
                        val (label, icon) = when (entry) {
                            RailEntry.Search -> t("Search") to androidx.compose.material.icons.Icons.Rounded.Search
                            RailEntry.Sports -> t("Sports") to androidx.compose.material.icons.Icons.Rounded.SportsSoccer
                            else -> t("Settings") to androidx.compose.material.icons.Icons.Rounded.Settings
                        }
                        FocusSurface(
                            onClick = { menuFocused = false; onRail(entry) },
                            modifier = (if (i == 0) Modifier.focusRequester(menuFocus) else Modifier)
                                .focusRequester(menuHandles[i])
                                .onFocusChanged { if (it.isFocused) { focusedMenuIndex = i; focusedMenuEntry = entry; focusedMenuExit = false } }
                                .fillMaxWidth()
                                .testTag("channel_menu_" + label.lowercase()),
                            container = androidx.compose.ui.graphics.Color.Transparent, shape = Tokens.PillShape, scale = 1.02f,
                        ) {
                            Row(Modifier.padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                androidx.tv.material3.Icon(icon, contentDescription = null, tint = Tokens.Cyan, modifier = Modifier.size(20.dp))
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
                            }
                        }
                    }
                    // Exit Tiviate sits at the very bottom of the right-hand menu.
                    Spacer(Modifier.weight(1f))
                    run {
                        val context = LocalContext.current
                        FocusSurface(
                            onClick = { (context as? android.app.Activity)?.finish() },
                            modifier = Modifier.focusRequester(menuHandles[menuEntries.size])
                                .onFocusChanged { if (it.isFocused) { focusedMenuIndex = menuEntries.size; focusedMenuEntry = null; focusedMenuExit = true } }
                                .fillMaxWidth().testTag("channel_menu_exit"),
                            container = androidx.compose.ui.graphics.Color.Transparent, shape = Tokens.PillShape, scale = 1.02f,
                        ) {
                            Row(Modifier.padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ExitToApp, contentDescription = null, tint = Tokens.Cyan, modifier = Modifier.size(20.dp))
                                Text(t("Exit Tiviate"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
                            }
                        }
                    }
                }
            }
        }
        return
    }
    // Phone (upstream layout): groups rail on the left when open, then channels, then programmes/details.
    Row(Modifier.fillMaxSize()) {
        if (categoriesFocused) CategoriesRail(railEntries, category, onRail, onCloseRail, onBrowse, onGroupMenu, onMenu = onMenu)
        ChannelColumn(
            Modifier.width(if (descriptionUnderVideo) screenWidth * PreviewLayout.CHANNELS else 400.dp).fillMaxHeight(),
        )
        if (!categoriesFocused) focused?.let { ch ->
            if (programmes && ch.epgRef != null) {
                val badges = if (ch.id == current?.id) currentBadges else emptyList()
                ProgrammeColumn(
                    ch, now, programmeFocus, showDescription && !descriptionUnderVideo, { playable(ch, it) }, { onProgramme(ch, it) },
                    onLeft = { runCatching { rowHandles[ch.id]?.requestFocus() } },
                    onAbout = { about = it },
                    width = if (descriptionUnderVideo) screenWidth * PreviewLayout.PROGRAMMES else 360.dp,
                    badges = if (descriptionUnderVideo && showDescription) emptyList() else badges,
                )
                if (descriptionUnderVideo && showDescription) DescriptionUnderVideo(about, badges)
            } else if (details) DetailsCard(ch, ch.epgRef?.let(nowNext::get), now, showDescription, Modifier.weight(1f), if (ch.id == current?.id) currentBadges else emptyList())
        }
    }
}

/**
 * The channel list with the preview window, as shares of the screen's width (discussion #121's sketch, GitHub #127): the
 * channels, the programmes, then the whole video window with the description under it, both as wide as that third column.
 * With fixed widths a 960 dp TV left the third column 200 dp: the programmes hid most of the video, the description was a strip.
 */
/** A popup laid from the window's corner, whatever it was opened from. */
private object WholeScreen : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize,
    ) = androidx.compose.ui.unit.IntOffset.Zero
}

internal object PreviewLayout {
    const val CHANNELS = 0.31f
    const val PROGRAMMES = 0.28f

    /** The video window (16:9) and the description under it: the third column less a margin each side. */
    fun videoWidth(screenWidth: androidx.compose.ui.unit.Dp) = screenWidth * (1f - CHANNELS - PROGRAMMES) - Tokens.SafeMargin * 2
}

/**
 * Discussion #121 (puxxi2003): with the video in its window at the top right, the space under it was empty while the
 * description had four lines at the bottom of the programmes. Window and description are [PreviewLayout.videoWidth] wide.
 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.DescriptionUnderVideo(p: app.tiviate.data.db.ProgrammeEntity?, badges: List<String> = emptyList()) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
        val screenWidth = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
        val width = PreviewLayout.videoWidth(screenWidth)
        val top = Tokens.SafeMargin + width * 9f / 16f + 16.dp
        val text = p?.description
        if (text == null && badges.isEmpty()) return@BoxWithConstraints
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = top, end = Tokens.SafeMargin, bottom = Tokens.SafeMargin)
                .width(minOf(maxWidth - Tokens.SafeMargin, width))
                .background(panelBackground(), RoundedCornerShape(16.dp)).padding(18.dp).testTag("channel_programme_about_wide"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (p != null) {
                Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Bold))
                Text("${formatTime(p.startMs)} – ${formatTime(p.stopMs)}" + (p.episode?.let { "  ·  $it" } ?: ""), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            }
            if (badges.isNotEmpty()) BadgeRow(badges, Modifier.testTag("channel_stream_badges"))
            text?.let { Text(it, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, lineHeight = 18.sp)) }
        }
    }
}

/**
 * GitHub #83 (just this channel's programmes) and #84 (selivanoff2009: the archive beside the list, no extra screen): the
 * focused channel's programmes, the aired ones its archive still has above the one on now, the day's later ones below.
 * Right or Back returns to the channel; the focused programme's description shows at the bottom.
 */
@Composable
private fun ProgrammeColumn(
    channel: ChannelEntity, now: Long, entry: FocusRequester, showDescription: Boolean,
    playable: (app.tiviate.data.db.ProgrammeEntity) -> Boolean, onPick: (app.tiviate.data.db.ProgrammeEntity) -> Unit, onLeft: () -> Unit,
    /** The programme described (the focused one, else the one on now), for a description shown elsewhere. */
    onAbout: (app.tiviate.data.db.ProgrammeEntity?) -> Unit = {},
    /** TV layout: Right leaves the timetable for the far-right menu instead of opening the description. */
    onRight: (() -> Unit)? = null,
    width: androidx.compose.ui.unit.Dp = 360.dp,
    /** Discussion #173: the playing stream's tags, when [channel] is the one playing. */
    badges: List<String> = emptyList(),
    /** TV layout: Left returns to the channels; Right opens the menu (or the whole description). */
    rightSide: Boolean = false,
    /** TV: bumped on Right from the channels; the focus lands on the topmost programme. */
    entryTick: Int = 0,
    /** TV: false while the far-right menu has the focus, so its Up/Down can't escape in here. */
    active: Boolean = true,
    /** TV: attached to the programme row that last had the focus (menu return). */
    returnFocus: FocusRequester? = null,
    /** TV: this channel's timetable from the whole-category preload; shown at once, no query wait. */
    cached: List<app.tiviate.data.db.ProgrammeEntity>? = null,
    modifier: Modifier = Modifier,
) {
    val graph = app.tiviate.ui.LocalGraph.current
    val archive = app.tiviate.core.catchup.Catchup.supported(channel.catchupType, channel.catchupSource)
    // The preloaded timetable shows at once. A query still runs only where the preload
    // cannot serve: an archive channel (its aired programmes are not preloaded) or a
    // channel the preload has not reached yet. Its result replaces the cache in place;
    // a failed query keeps what is shown instead of blanking the column.
    var queried by remember(channel.epgRef) { mutableStateOf(emptyList<app.tiviate.data.db.ProgrammeEntity>()) }
    LaunchedEffect(channel.epgRef, now / 300_000, cached == null) {
        val ref = channel.epgRef ?: return@LaunchedEffect
        if (cached != null && !archive) return@LaunchedEffect
        if (!Tokens.IsTv) delay(250) // phone: held Up/Down, only the rested row asks the guide
        val back = if (archive) (channel.catchupDays?.takeIf { it > 0 } ?: app.tiviate.core.catchup.Catchup.DEFAULT_DAYS).coerceAtMost(7) * 86_400_000L else 0L
        queried = runCatching { graph.db.epg().programmesFor(listOf(ref), now - back, now + 24 * 3_600_000L) }
            .getOrDefault(queried)
    }
    val list = queried.ifEmpty { cached.orEmpty() }
    // GitHub #153: while an archived programme of this channel plays, the list starts on it, not on what's live.
    val playing by graph.player.current.collectAsState()
    val catchup by graph.player.catchup.collectAsState()
    val from = catchup?.startMs?.takeIf { playing?.playlistId == channel.playlistId && playing?.stableKey == channel.stableKey } ?: now
    val nowIndex = list.indexOfFirst { it.stopMs > from }.coerceAtLeast(0)
    val state = rememberLazyListState()
    // Brought to what's on now once per channel, not at every reload (the viewer may have scrolled).
    LaunchedEffect(channel.epgRef, list.isNotEmpty()) { if (list.isNotEmpty()) state.scrollToItem((nowIndex - 2).coerceAtLeast(0)) }
    var shown by remember(channel.id) { mutableStateOf<app.tiviate.data.db.ProgrammeEntity?>(null) }
    // By id, not index: the 5-minute reload drops aired programmes off the top, shifting
    // every index under the focused row without a focus change. A stale index made the
    // top/bottom wrap below miss, and Up/Down focus-search escaped the column sideways.
    var focusedProgrammeId by remember(channel.id) { mutableStateOf<Long?>(null) }
    val programmeHandles = remember(channel.epgRef) { HashMap<Int, FocusRequester>() }
    val programmeScope = rememberCoroutineScope()
    fun focusProgramme(index: Int) {
        if (list.isEmpty()) { entry.tryFocus(); return }
        val target = index.mod(list.size)
        programmeScope.launch {
            state.scrollToItem((target - 2).coerceAtLeast(0))
            repeat(30) {
                if (programmeHandles.getOrPut(target) { FocusRequester() }.tryFocus()) return@launch
                delay(16)
            }
        }
    }
    // Right from the channel list enters at the top of the timetable, not at the
    // programme on now (that is only where the column first scrolls to for preview).
    // Keyed on the tick alone: keying on the list loading would steal the focus back
    // here whenever another channel's programmes arrive while browsing the channels.
    LaunchedEffect(entryTick) {
        if (!rightSide || entryTick == 0) return@LaunchedEffect
        var waited = 0
        while (list.isEmpty() && waited++ < 90) delay(16)
        if (list.isEmpty()) {
            repeat(30) { if (entry.tryFocus()) return@LaunchedEffect; delay(16) }
            return@LaunchedEffect
        }
        state.scrollToItem(0)
        repeat(30) {
            if (programmeHandles.getOrPut(0) { FocusRequester() }.tryFocus()) return@LaunchedEffect
            delay(16)
        }
    }
    var details by remember(channel.id) { mutableStateOf<app.tiviate.data.db.ProgrammeEntity?>(null) }
    // Its own window over the whole screen: Back closes it, and the programme keeps the focus for when it does.
    details?.let { p ->
        androidx.compose.ui.window.Popup(
            popupPositionProvider = WholeScreen, onDismissRequest = { details = null },
            properties = androidx.compose.ui.window.PopupProperties(focusable = true),
        ) { app.tiviate.ui.guide.ProgrammeDetailsDialog(p, p.startMs, p.stopMs) { details = null } }
    }
    // Back returns to the channel. (The system takes the Back key before the screen sees it, so a key handler can't.)
    var focusedHere by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = focusedHere) { onLeft() }
    Column(
        modifier.width(width).then(if (rightSide) Modifier else Modifier.fillMaxHeight()).background(panelBackground())
            // A thin line between the channels and this channel's programmes.
            .drawBehind { drawLine(Tokens.Outline, androidx.compose.ui.geometry.Offset(if (rightSide) size.width else 0f, 0f), androidx.compose.ui.geometry.Offset(if (rightSide) size.width else 0f, size.height), 1.dp.toPx()) }
            .padding(top = 24.dp, start = if (rightSide) 16.dp else 12.dp, end = if (rightSide) 12.dp else 16.dp, bottom = 16.dp)
            .onFocusChanged { focusedHere = it.hasFocus }
            .onPreviewKeyEvent { e ->
                when {
                    // On the right, Left returns to the channels and Right opens the far-right
                    // menu where there is one, else shows the whole description.
                    e.key == Key.DirectionLeft -> { if (e.type == KeyEventType.KeyDown) onLeft(); true }
                    e.key == Key.DirectionRight -> {
                        if (e.type == KeyEventType.KeyDown) { if (onRight != null) onRight() else shown?.let { details = it } }
                        true
                    }
                    // TV: Up on the first programme wraps to the last, Down on the last to the
                    // first (and a lone/empty timetable just stays), instead of focus-searching
                    // out of the column or stopping dead.
                    rightSide && (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                        if (e.type == KeyEventType.KeyDown && list.size > 1) {
                            val current = list.indexOfFirst { it.id == focusedProgrammeId }
                            when {
                                e.key == Key.DirectionUp && current <= 0 -> focusProgramme(list.lastIndex)
                                e.key == Key.DirectionDown && (current < 0 || current >= list.lastIndex) -> focusProgramme(0)
                                else -> return@onPreviewKeyEvent false
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
            .testTag("channel_programmes"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.padding(start = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            app.tiviate.ui.components.ChannelLogo(channel, 38.dp)
            Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold))
        }
        if (list.isEmpty()) {
            if (rightSide) {
                FocusSurface(
                    // OK goes back to the channels, as Left does: a focusable row whose OK did
                    // nothing read as a dead button.
                    onClick = onLeft,
                    modifier = Modifier.focusRequester(entry)
                        .focusProperties { canFocus = !rightSide || active }
                        .fillMaxWidth().testTag("channel_programmes_empty_focus"),
                    container = androidx.compose.ui.graphics.Color.Transparent, shape = RoundedCornerShape(12.dp), scale = 1.02f,
                ) {
                    Text(
                        t("No programme information"),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                    )
                }
            } else {
                Text(t("No programme information"), modifier = Modifier.padding(start = 8.dp), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            }
        }
        LazyColumn(
            state = state,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = ListFocusRoom,
        ) {
            itemsIndexed(list, key = { _, p -> p.id }) { i, p ->
                val aired = p.stopMs <= now
                val onNow = p.startMs <= now && now < p.stopMs
                val canPlay = aired && playable(p)
                // A new day starts a little heading.
                val day = app.tiviate.ui.guide.dayLabel(p.startMs, now)
                if (i == 0 || app.tiviate.ui.guide.dayLabel(list[i - 1].startMs, now) != day) {
                    Text(day, modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold))
                }
                FocusSurface(
                    onClick = { onPick(p) },
                    modifier = (if (i == nowIndex) Modifier.focusRequester(entry) else Modifier)
                        .focusRequester(programmeHandles.getOrPut(i) { FocusRequester() })
                        .then(if (returnFocus != null && p.id == focusedProgrammeId) Modifier.focusRequester(returnFocus) else Modifier)
                        .focusProperties { canFocus = !rightSide || active }
                        .fillMaxWidth()
                        .onFocusChanged { if (it.isFocused) { shown = p; focusedProgrammeId = p.id } }
                        .testTag(if (onNow) "channel_programme_now" else if (canPlay) "channel_programme_archive" else "channel_programme"),
                    // The one on now stands out even without the focus.
                    container = if (onNow) Tokens.Cyan.copy(alpha = 0.12f).compositeOver(Tokens.Background) else androidx.compose.ui.graphics.Color.Transparent,
                    shape = RoundedCornerShape(12.dp), scale = 1.02f,
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(formatTime(p.startMs), modifier = Modifier.widthIn(min = 58.dp), maxLines = 1, style = TextStyle(color = if (onNow) Tokens.Cyan else Tokens.TextSecondary, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                            Text(
                                p.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(color = when { onNow -> Tokens.Cyan; aired && !canPlay -> Tokens.TextSecondary; else -> Tokens.Text }, fontSize = Tokens.BodySize, fontWeight = if (onNow) FontWeight.SemiBold else FontWeight.Normal),
                            )
                            if (p.isNew) app.tiviate.ui.components.NewBadge()
                            // The archive has it: OK plays it.
                            if (canPlay) androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.Rounded.History, contentDescription = t("Catch-up"), tint = Tokens.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                        if (onNow) ProgressLine(progressOf(p.startMs, p.stopMs, now), height = 2.dp)
                    }
                }
            }
        }
        // What the focused programme is about (or the one on now's, until the focus comes here).
        val about = shown ?: list.getOrNull(nowIndex)
        LaunchedEffect(about) { onAbout(about) }
        val aboutText = about?.description
        if ((showDescription && about != null && aboutText != null) || badges.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().background(Tokens.Surface, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (badges.isNotEmpty()) BadgeRow(badges, Modifier.testTag("channel_stream_badges"))
                if (showDescription && about != null && aboutText != null) {
                    Text(about.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold))
                    Text(aboutText, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("channel_programme_about"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize, lineHeight = 17.sp))
                }
            }
        }
    }
}

@Composable
internal fun ChannelRow(
    channel: ChannelEntity?,
    isPlaying: Boolean,
    isFavorite: Boolean,
    info: NowNext?,
    now: Long,
    showNumber: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    /** Shown instead of the channel's own number (favourites counted from 1). */
    number: Int? = null,
    onLongClick: () -> Unit = {},
    /** Touch screens: a tap on the logo (instead of the row) shows the channel's programmes. */
    onLogoClick: (() -> Unit)? = null,
) {
    // Phones and tablets (GitHub #145, trmdi): the playing row is tinted instead of outlined, other rows' progress is grey,
    // and a › at the end opens the programmes as the logo does.
    val touch = onLogoClick != null
    FocusSurface(
        onClick = onClick, onLongClick = onLongClick,
        modifier = modifier.fillMaxWidth().height(if (touch) 64.dp else 61.dp).then(if (isPlaying && !touch) Modifier.border(1.5.dp, Tokens.LiveSoft, RoundedCornerShape(14.dp)) else Modifier),
        container = if (isPlaying && touch) Tokens.Selected else androidx.compose.ui.graphics.Color.Transparent, shape = RoundedCornerShape(if (touch) 14.dp else 4.dp), scale = 1.02f,
    ) {
        if (channel == null) return@FocusSurface
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showNumber) {
                Text("${number ?: channel.number}", modifier = Modifier.width(40.dp), style = TextStyle(color = if (isPlaying) Tokens.Cyan else Tokens.TextSecondary, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
            }
            if (onLogoClick == null) {
                ChannelLogo(channel, 42.dp)
            } else {
                androidx.compose.foundation.layout.Box(
                    Modifier.clickable(onClickLabel = t("Programmes"), role = androidx.compose.ui.semantics.Role.Button, onClick = onLogoClick)
                        .testTag("phone_channel_logo"),
                ) { ChannelLogo(channel, 48.dp) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.tiviate.ui.components.ScrollText(
                        (if (isFavorite) "★ " else "") + channel.name,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = if (app.tiviate.ui.theme.ThemeState.twoLineNames) 2 else 1,
                        style = TextStyle(color = if (isPlaying) Tokens.Cyan else Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold),
                    )
                    ArchiveMark(channel)
                    if (isPlaying) app.tiviate.ui.guide.PlayingBars("channel_playing")
                }
                val p = info?.now
                if (p != null) {
                    app.tiviate.ui.components.ScrollText(p.title, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    ProgressLine(progressOf(p.startMs, p.stopMs, now), height = 2.dp, color = if (touch && !isPlaying) Tokens.TextSecondary.copy(alpha = 0.55f) else Tokens.Cyan)
                }
            }
            if (onLogoClick != null) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(48.dp).clickable(onClickLabel = t("Programmes"), role = androidx.compose.ui.semantics.Role.Button, onClick = onLogoClick)
                        .testTag("phone_channel_programmes"),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.tv.material3.Icon(
                        androidx.compose.material.icons.Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = t("Programmes"),
                        tint = Tokens.TextSecondary, modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

/**
 * TV layout: the detailed introduction under the preview picture (top right), for the programme
 * focused in the EPG timetable beside it, else the one on now: channel, programme name, times,
 * progress with the time left, and as much of the description as the space under the picture
 * holds, then what's next.
 */
@Composable
private fun ProgrammeDetailsUnderPreview(
    channel: ChannelEntity,
    focused: app.tiviate.data.db.ProgrammeEntity?,
    info: NowNext?,
    now: Long,
    modifier: Modifier,
) {
    val p = focused ?: info?.now
    Box(modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).testTag("channel_preview_details"), contentAlignment = Alignment.TopStart) {
        Column(
            Modifier.fillMaxSize().background(panelBackground(), RoundedCornerShape(22.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
            if (p == null) {
                Text(t("No programme information"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
                return@Column
            }
            // Two lines at most: the details now hold the lower 40% under the picture,
            // and the description below needs its room.
            Text(p.title, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            listOfNotNull(p.subtitle, p.episode, p.category).filter { it.isNotBlank() }.distinct().takeIf { it.isNotEmpty() }?.let {
                Text(it.joinToString("  ·  "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${formatTime(p.startMs)} – ${formatTime(p.stopMs)}", style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
                if (p.isNew) app.tiviate.ui.components.NewBadge()
            }
            if (p.startMs <= now && now < p.stopMs) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProgressLine(progressOf(p.startMs, p.stopMs, now), Modifier.weight(1f))
                    Text(tf("%d min left", minutesLeft(p.stopMs, now)), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                }
            }
            // The whole introduction the space holds, not a four-line strip: the column under
            // the picture is tall, and the timetable beside it already shows the times.
            p.description?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    modifier = Modifier.weight(1f, fill = false).testTag("channel_preview_description"),
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, lineHeight = 21.sp),
                )
            }
            if (p.id == info?.now?.id) info.next?.let {
                Text(tf("Next  %s  %s", formatTime(it.startMs), it.title), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DetailsCard(channel: ChannelEntity, info: NowNext?, now: Long, showDescription: Boolean, modifier: Modifier, badges: List<String> = emptyList(), underPreview: Boolean = false) {
    Box(modifier.then(if (underPreview) Modifier else Modifier.fillMaxHeight()).padding(if (underPreview) 16.dp else Tokens.SafeMargin).testTag("channel_details"), contentAlignment = if (underPreview) Alignment.TopStart else Alignment.BottomEnd) {
        Column(
            Modifier.then(if (underPreview) Modifier.fillMaxWidth() else Modifier.width(440.dp)).background(panelBackground(), RoundedCornerShape(22.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val p = info?.now
            p?.iconUrl?.let { url ->
                RemoteImage(url, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(200.dp).background(Tokens.Raised, Tokens.SmallShape)) // whole (#97)
            }
            Text(channel.name, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            if (badges.isNotEmpty()) BadgeRow(badges, Modifier.testTag("channel_stream_badges"))
            if (p != null) {
                Text(p.title, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${formatTime(p.startMs)} – ${formatTime(p.stopMs)}", style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    if (p.isNew) app.tiviate.ui.components.NewBadge()
                }
                ProgressLine(progressOf(p.startMs, p.stopMs, now))
                if (showDescription) p.description?.let { Text(it, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize), maxLines = 4, overflow = TextOverflow.Ellipsis) }
                info.next?.let { Text(tf("Next  %s  %s", formatTime(it.startMs), it.title), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                // A viewer's email: what's on later (the evening), under now and next.
                val graph = app.tiviate.ui.LocalGraph.current
                // Tagged with its ref: produceState keeps the previous channel's list
                // while the new query waits, and it must not show under this channel.
                val loadedLater by androidx.compose.runtime.produceState<Pair<String?, List<app.tiviate.data.db.ProgrammeEntity>>>(null to emptyList(), channel.epgRef, now / 300_000) {
                    val ref = channel.epgRef ?: return@produceState
                    if (!Tokens.IsTv) delay(250) // phone: held Up/Down, only the rested row asks the guide
                    value = ref to runCatching { graph.db.epg().programmesFor(listOf(ref), now, now + 12 * 3_600_000L) }
                        .getOrDefault(emptyList()).filter { it.startMs > now }.drop(1).take(5)
                }
                (if (loadedLater.first == channel.epgRef) loadedLater.second else emptyList()).forEach {
                    Text("${formatTime(it.startMs)}  ${it.title}", modifier = Modifier.testTag("channel_later"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text(t("No programme information"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
            }
        }
    }
}

/**
 * Browsing groups with the focus: a group's channels load once the focus has rested on it a moment. Holding Up/Down
 * through many groups loaded every one on the way and felt heavy (owner, on his TV). Leaving the groups (Right, OK)
 * loads the waiting one at once; when the groups close, nothing loads late.
 */
internal class SettledBrowse(private val scope: kotlinx.coroutines.CoroutineScope, private val browse: () -> (Category) -> Unit) {
    private var job: kotlinx.coroutines.Job? = null
    private var pending: Category? = null

    fun focus(category: Category) {
        pending = category
        job?.cancel()
        job = scope.launch { delay(if (Tokens.IsTv) 150 else SETTLE_MS); take()?.let(browse()) }
    }

    fun flush() {
        job?.cancel()
        take()?.let(browse())
    }

    private fun take(): Category? = pending.also { pending = null }

    companion object {
        const val SETTLE_MS = 300L
    }
}

@Composable
internal fun rememberSettledBrowse(onBrowse: (Category) -> Unit): SettledBrowse {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val latest by androidx.compose.runtime.rememberUpdatedState(onBrowse)
    return remember { SettledBrowse(scope) { latest } }
}

@Composable
private fun CategoriesRail(
    entries: List<RailEntry>, selected: Category, onRail: (RailEntry) -> Unit, onClose: () -> Unit, onBrowse: (Category) -> Unit,
    onHold: (Category) -> Unit,
    expandedCategory: Category? = null,
    expandedContent: (@Composable () -> Unit)? = null,
    /** TV layout: groups are the far-left column, shown while they hold the focus; focus only while [active]. */
    leftSide: Boolean = false,
    active: Boolean = true,
    railWidth: androidx.compose.ui.unit.Dp = 300.dp,
    /** Left from the far-left groups opens the far-right menu. */
    onLeftMenu: () -> Unit = {},
    /** Raised when the panel lost the focus entirely and the groups should take it back (TV). */
    refocus: Int = 0,
    /** GitHub #198: Left past the groups opens the side menu (non-TV rail; TV uses [onLeftMenu]). */
    onMenu: (() -> Unit)? = null,
) {
    val counts = groupCountsShown()
    // Playlists as sections ([railTree]): OK on the open one closes it, and opens it again.
    val tree = entries.any { it is RailEntry.Header }
    var open by remember { androidx.compose.runtime.mutableStateOf(true) }
    val shown = if (open) entries else closeRailSection(entries)
    val first = remember { FocusRequester() }
    // Focus starts on the group the rail opened on; moving through the groups shows their channels.
    val openedOn = remember { selected }
    // The opened-on group may not be listed (hidden by settings, or its section closed):
    // its section header stands in, else the first focusable row. Falling back to index 0
    // could land on the non-focusable "All playlists" title, leaving [first] attached to
    // nothing and the whole groups column unreachable.
    val selectedIndex = if (!leftSide) shown.indexOfFirst { it is RailEntry.Pick && it.category == openedOn }.coerceAtLeast(0)
        else shown.indexOfFirst { it is RailEntry.Pick && it.category == openedOn }.takeIf { it >= 0 }
            ?: shown.indexOfFirst { it is RailEntry.Header && it.playlist != null }.takeIf { it >= 0 }
            ?: shown.indexOfFirst { !(it is RailEntry.Header && it.playlist == null) }.coerceAtLeast(0)
    // Opens a few rows above its group; near the top it starts at the top (the "All playlists" title showed half cut off).
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 3).let { if (it <= 3) 0 else it })
    // Left keeps going (Reddit, Tokyotree): channel list, groups, then the other playlists at the end of the rail.
    val playlistsAt = shown.indexOfFirst { it is RailEntry.SwitchPlaylist }
    val playlistFocus = remember { FocusRequester() }
    var focusedAt by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val browse = rememberSettledBrowse(onBrowse)
    // TV: per-row handles + the focused row, so Up/Down wrap round the ends of the groups.
    // Handles are keyed by the row's stable identity, not its index: recreating them
    // whenever the size changed (or keying rows by index) shifted rows under the focus.
    val rowKeys = remember(shown) {
        val seen = HashMap<String, Int>()
        shown.map { e ->
            val base = railEntryKey(e)
            val n = seen.getOrDefault(base, 0)
            seen[base] = n + 1
            if (n == 0) base else "$base#$n"
        }
    }
    val railHandles = remember { HashMap<String, FocusRequester>() }
    var focusedRailIndex by remember { mutableIntStateOf(-1) }
    // By stable key as well: entries arriving/leaving (or a section closing) shift indices
    // under the focused row without a focus change, and a stale index made the end wrap
    // miss so Up/Down focus-search escaped into the channels with the level still on groups.
    // (Entry equality includes label/count, so it went stale when a count changed.)
    var focusedRailKey by remember { mutableStateOf<String?>(null) }
    fun focusRail(index: Int) {
        scope.launch {
            state.scrollToItem((index - 3).coerceAtLeast(0))
            repeat(30) { if (rowKeys.getOrNull(index)?.let { railHandles[it] }?.tryFocus() == true) return@launch; delay(16) }
        }
    }
    // Reddit (Djjubee): the groups loop as the channel list does ("Loop lists"): Up on the first goes to the last, Down on
    // the last to the first (the non-TV rail; the TV groups wrap below whatever the setting says). The press itself only.
    val graph = app.tiviate.ui.LocalGraph.current
    val topIndex = shown.indexOfFirst { !(it is RailEntry.Header && it.playlist == null) }
    val bottomIndex = shown.lastIndex
    val topFocus = remember { FocusRequester() }
    val bottomFocus = remember { FocusRequester() }
    LaunchedEffect(active, refocus) {
        if (!active) return@LaunchedEffect
        if (leftSide) {
            // Coming back from the right-hand menu (or focus recovery): the group that
            // had the focus, not the selected one — browsing hasn't selected it yet, and
            // landing on the selected group would also overwrite the browsed-to group.
            val back = focusedRailKey?.let { rowKeys.indexOf(it) } ?: -1
            if (back >= 0) {
                runCatching { state.scrollToItem((back - 3).coerceAtLeast(0)) }
                repeat(30) { if (railHandles[rowKeys[back]]?.tryFocus() == true) return@LaunchedEffect; delay(16) }
            }
            repeat(60) { if (first.tryFocus()) return@LaunchedEffect; delay(16) }
        } else repeat(10) {
            if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(16)
        }
    }
    val rightPress = remember { app.tiviate.ui.components.LongPressDetector() }
    LazyColumn(
        state = state,
        modifier = Modifier
            .width(railWidth)
            .fillMaxHeight()
            .background(
                if (leftSide) Tokens.PanelSlate.copy(alpha = 0.98f * (1f - app.tiviate.ui.theme.ThemeState.transparency / 100f))
                else Tokens.Raised.copy(alpha = 0.98f * (1f - app.tiviate.ui.theme.ThemeState.transparency / 100f)),
                if (leftSide) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
            )
            .padding(start = 12.dp, end = 12.dp) // its top space is inside the list, below: outside it cut the first ring flat
            .testTag("categories_rail")
            .onPreviewKeyEvent { e ->
                when {
                    leftSide && e.key == Key.DirectionRight -> {
                        // Right to the channels; a held Right jumps to the other playlists.
                        when (rightPress.onKey(e.nativeKeyEvent)) {
                            app.tiviate.ui.components.KeyAction.Short -> { browse.flush(); onClose() }
                            app.tiviate.ui.components.KeyAction.Long -> if (playlistsAt >= 0) scope.launch { state.scrollToItem(playlistsAt); focusSoon(playlistFocus) } else { browse.flush(); onClose() }
                            app.tiviate.ui.components.KeyAction.None -> Unit
                        }
                        true
                    }
                    e.type != KeyEventType.KeyDown -> false
                    // Phone/upstream: Right closes the left rail; Left jumps to the other playlists.
                    !leftSide && e.key == Key.DirectionRight -> { browse.flush(); onClose(); true }
                    e.key == Key.DirectionLeft && leftSide -> { browse.flush(); onLeftMenu(); true }
                    !leftSide && e.key == Key.DirectionUp && focusedAt == topIndex && bottomIndex > topIndex && topIndex >= 0 && e.nativeKeyEvent.repeatCount == 0 && graph.settings.latest.wrapLists -> {
                        scope.launch { state.scrollToItem(bottomIndex); focusSoon(bottomFocus) }
                        true
                    }
                    !leftSide && e.key == Key.DirectionDown && focusedAt == bottomIndex && bottomIndex > topIndex && topIndex >= 0 && e.nativeKeyEvent.repeatCount == 0 && graph.settings.latest.wrapLists -> {
                        scope.launch { state.scrollToItem(topIndex); focusSoon(topFocus) }
                        true
                    }
                    // A fresh press only: the held Left that opened the rail mustn't run on into the playlists.
                    e.key == (if (leftSide) Key.DirectionRight else Key.DirectionLeft) && playlistsAt >= 0 && e.nativeKeyEvent.repeatCount == 0 -> {
                        scope.launch { state.scrollToItem(playlistsAt); focusSoon(playlistFocus) }
                        true
                    }
                    // TV: Up on the first group wraps to the last row, Down on the last to the
                    // first, instead of stopping dead at the end of the column.
                    leftSide && (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                        val focusable = shown.indices.filter { !(shown[it] is RailEntry.Header && (shown[it] as RailEntry.Header).playlist == null) }
                        val current = focusedRailKey?.let { rowKeys.indexOf(it) }?.takeIf { it >= 0 } ?: focusedRailIndex
                        when {
                            focusable.size <= 1 -> true
                            e.key == Key.DirectionUp && current == focusable.first() -> { focusRail(focusable.last()); true }
                            e.key == Key.DirectionDown && current == focusable.last() -> { focusRail(focusable.first()); true }
                            else -> false
                        }
                    }
                    // GitHub #198: one more Left (from the playlists, or the groups without them) opens the side menu.
                    !leftSide && e.key == Key.DirectionLeft && onMenu != null && e.nativeKeyEvent.repeatCount == 0 -> { browse.flush(); onMenu(); true }
                    else -> false
                }
            },
        verticalArrangement = Arrangement.spacedBy(3.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 24.dp, bottom = 8.dp),
    ) {
        // TV: every list hidden and no provider groups (a flat playlist) left nothing
        // focusable here, so the groups level had nowhere for the focus to land and
        // Left/Right did nothing. One row keeps the remote alive, as in the guide:
        // OK/Right goes to the channels, Left to the menu.
        if (leftSide && shown.isEmpty()) item(key = "rail_empty") {
            FocusSurface(
                onClick = { browse.flush(); onClose() },
                modifier = Modifier.focusRequester(first)
                    .focusProperties { canFocus = active }
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) { focusedRailIndex = 0; focusedRailKey = null } }
                    .testTag("rail_empty"),
                container = app.tiviate.ui.guide.groupRowColor(true),
                shape = Tokens.PillShape,
                scale = 1.02f,
            ) {
                app.tiviate.ui.guide.GroupRowContent(app.tiviate.ui.guide.groupIcon(Category.All), t("All channels"), true, null, showIcon = false)
            }
        }
        itemsIndexed(shown, key = { i, _ -> rowKeys[i] }) { i, entry ->
            if (entry is RailEntry.Header && entry.playlist == null) {
                Text(
                    t("All playlists"), modifier = Modifier.padding(start = 12.dp, top = 4.dp).testTag("rail_header_all"),
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold),
                )
                return@itemsIndexed
            }
            val label = when (entry) {
                RailEntry.Search -> t("Search")
                RailEntry.Sports -> t("Sports")
                RailEntry.Settings -> t("Settings")
                RailEntry.MyList -> t("My list")
                RailEntry.Recordings -> t("Recordings")
                is RailEntry.SwitchPlaylist -> if (tree) entry.playlist.name else tf("Playlist: %s", entry.playlist.name)
                is RailEntry.Header -> entry.playlist!!.name
                is RailEntry.Pick -> entry.label
            }
            val icon = when (entry) {
                RailEntry.Search -> androidx.compose.material.icons.Icons.Rounded.Search
                RailEntry.Sports -> androidx.compose.material.icons.Icons.Rounded.SportsSoccer
                RailEntry.Settings -> androidx.compose.material.icons.Icons.Rounded.Settings
                RailEntry.MyList -> androidx.compose.material.icons.Icons.Rounded.Bookmark
                RailEntry.Recordings -> androidx.compose.material.icons.Icons.Rounded.FiberManualRecord
                is RailEntry.SwitchPlaylist, is RailEntry.Header -> androidx.compose.material.icons.Icons.Rounded.PlaylistPlay
                is RailEntry.Pick -> app.tiviate.ui.guide.groupIcon(entry.category)
            }
            val highlight = entry is RailEntry.Pick && entry.category == selected
            val count = (entry as? RailEntry.Pick)?.count?.takeIf { counts }
            // A section: ^ open, v closed (the others open by switching to them).
            val expand = when (entry) {
                is RailEntry.Header -> open
                is RailEntry.SwitchPlaylist -> if (tree) false else null
                else -> null
            }
            // A thin line before your own lists (Favorites, All channels, Recent…) end and the provider's groups begin, and before Settings.
            val firstProviderGroup = entry is RailEntry.Pick && entry.category is Category.Group &&
                (shown.getOrNull(i - 1) as? RailEntry.Pick)?.category?.let { it !is Category.Group } == true
            if (firstProviderGroup || entry == RailEntry.Settings) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).height(1.dp).background(Tokens.Outline.copy(alpha = 0.6f)))
            FocusSurface(
                onClick = { browse.flush(); if (entry is RailEntry.Header) open = !open else onRail(entry) },
                onLongClick = (entry as? RailEntry.Pick)?.let { p -> { onHold(p.category) } },
                modifier = (if (i == selectedIndex) Modifier.focusRequester(first) else Modifier)
                    .then(if (i == playlistsAt) Modifier.focusRequester(playlistFocus) else Modifier)
                    .focusRequester(railHandles.getOrPut(rowKeys[i]) { FocusRequester() })
                    .then(if (i == topIndex) Modifier.focusRequester(topFocus) else Modifier)
                    .then(if (i == bottomIndex) Modifier.focusRequester(bottomFocus) else Modifier)
                    .then(if (entry is RailEntry.SwitchPlaylist) Modifier.testTag("rail_playlist_${entry.playlist.id}") else Modifier)
                    .then(if (entry is RailEntry.Header) Modifier.testTag("rail_header_${entry.playlist?.id}") else Modifier)
                    // TV: only while the groups are the active level, so the menu's
                    // Up/Down focus search can't escape sideways in here.
                    .focusProperties { canFocus = !leftSide || active }
                    // A section's lists sit a little in from its title.
                    .padding(start = if (tree && entry is RailEntry.Pick) 12.dp else 0.dp)
                    .fillMaxWidth()
                    .onFocusChanged {
                        if (it.isFocused) {
                            focusedRailIndex = i
                            focusedAt = i
                            focusedRailKey = rowKeys[i]
                            if (entry is RailEntry.Pick) browse.focus(entry.category)
                        }
                    },
                container = app.tiviate.ui.guide.groupRowColor(highlight),
                shape = Tokens.PillShape,
                scale = 1.02f,
            ) {
                // TV groups (far left): no icons, just the names, as in the guide — the badge
                // ate 42 dp of an already narrow column and cut every group name short.
                app.tiviate.ui.guide.GroupRowContent(icon, label, highlight, count, expand, showIcon = !leftSide)
            }
            if (entry is RailEntry.Pick && entry.category == expandedCategory) expandedContent?.invoke()
        }
        item { Spacer(Modifier.height(40.dp)) }
    }
}

/** The panels over the video: the app's background, nearly solid (Settings → transparency still applies), so busy pictures don't show through the text. */
@Composable
private fun panelBackground() = if (Tokens.IsTv && app.tiviate.ui.theme.ThemeState.transparency == 0) Tokens.Background else Tokens.Background.copy(alpha = 0.95f * (1f - app.tiviate.ui.theme.ThemeState.transparency / 100f)) // TV opaque: no blend pass over the video

/** A clock after the name of a channel with an archive (catch-up), as on the guide's past programmes (report #149). */
/** Settings → Appearance → "Channel counts beside the groups" (Reddit, flchamp89: some want them gone). */
@Composable
internal fun groupCountsShown(): Boolean {
    val graph = app.tiviate.ui.LocalGraph.current
    val flow = remember(graph) { graph.settings.screenSettings.map { it.groupCounts }.distinctUntilChanged() }
    return flow.collectAsState(initial = !Tokens.IsTv).value // TV defaults counts off: no flash of numbers first
}

@Composable
internal fun ArchiveMark(channel: ChannelEntity) {
    if (!app.tiviate.core.catchup.Catchup.supported(channel.catchupType, channel.catchupSource)) return
    androidx.tv.material3.Icon(
        androidx.compose.material.icons.Icons.Rounded.History, contentDescription = t("Catch-up"), tint = Tokens.TextSecondary,
        modifier = Modifier.size(16.dp).testTag("channel_archive"),
    )
}
