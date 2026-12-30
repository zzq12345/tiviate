package app.tiviate.ui.guide

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.PlayCircle
import app.tiviate.ui.player.backgroundWithHole
import app.tiviate.ui.player.VideoSlot
import android.text.format.DateUtils
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import app.tiviate.ui.components.tvFocusTrap
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.tv.material3.Text
import app.tiviate.data.AppSettings
import app.tiviate.data.Category
import app.tiviate.data.DisplayMode
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.LocalScreenActive
import app.tiviate.ui.Screen
import app.tiviate.ui.components.KeyAction
import app.tiviate.ui.components.HoldStepper
import app.tiviate.ui.organise.ChannelSheet
import app.tiviate.ui.organise.SheetTarget
import app.tiviate.ui.components.LongPressDetector
import app.tiviate.ui.components.Clock
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.ProgressLine
import app.tiviate.ui.components.formatTime
import app.tiviate.ui.components.progressOf
import app.tiviate.ui.components.minutesLeft
import app.tiviate.ui.components.rememberNow
import app.tiviate.ui.player.VideoSurface
import app.tiviate.ui.player.categoryLabel
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.theme.Tokens
import app.tiviate.ui.components.RemoteImage
import kotlinx.coroutines.launch
import app.tiviate.ui.t
import app.tiviate.ui.tf

@Composable
fun GuideScreen() {
    val settings by LocalGraph.current.settings.screenSettings.collectAsStateWithLifecycle(AppSettings())
    GuideTextSize(settings) {
        androidx.compose.runtime.CompositionLocalProvider(LocalCableGuide provides (app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.TV && settings.guideStyle == app.tiviate.data.GuideStyle.CABLE)) {
            GuideScreenBody()
        }
    }
}

@Composable
private fun GuideScreenBody() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    val vm: GuideViewModel = viewModel(factory = GuideViewModel.factory(graph))
    val scope = rememberCoroutineScope()
    // Declared up here: okOn/fullscreenChannel below report a failed external-player open in it.
    var toast by remember { mutableStateOf<String?>(null) }

    val ready by vm.ready.collectAsStateWithLifecycle()
    val category by vm.category.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val current by graph.player.current.collectAsStateWithLifecycle()
    val settings by graph.settings.screenSettings.collectAsStateWithLifecycle(AppSettings())
    val reminders = remember(settings.reminders) { app.tiviate.data.Reminders.keys(settings) }
    val recordings by remember { graph.db.recordings().observeActive() }.collectAsStateWithLifecycle(emptyList())
    val items = vm.channels.collectAsLazyPagingItems()

    val now = rememberNow(30_000)
    val state = remember { GuideState(System.currentTimeMillis()) }
    var tick by remember { mutableIntStateOf(0) } // bumps after every GuideState change
    var initialised by remember(category) { mutableStateOf(false) }
    LaunchedEffect(ready) { if (!ready) initialised = false }
    var details by remember { mutableStateOf<FocusBlock?>(null) }
    // Opened from the playing video: Back returns to it instead of asking to exit (GitHub #63).
    val backToVideo = remember { GuideLaunch.fromVideo }
    LaunchedEffect(Unit) { GuideLaunch.fromVideo = false }
    // Back from Movies & Series (opened from the menu) comes back to the menu, on Movies & Series (a viewer's email).
    // Flipping to the main side menu (Settings' first-level Left / leaf Right, the player's
    // menu key) lands on TV: openMenu outranks the remembered place, or backing out of
    // Settings restored the grid/groups and the flip never showed the menu at all.
    val openMenuOnTv = remember { GuideLaunch.openMenu }
    var side by remember { mutableStateOf(when {
        openMenuOnTv -> SideNav.RAIL
        Tokens.IsTv && GuideMemory.restore -> GuideMemory.side
        GuideLaunch.menuOnLibrary && !Tokens.IsTv -> SideNav.RAIL
        else -> SideNav.GRID
    }) }
    // The rail takes the focus on TV when it is flipped to (openMenu, or Left from the
    // groups); entering the groups clears it, so Back from there still returns to the
    // menu item last operated on.
    var railFocusTv by remember { mutableStateOf(openMenuOnTv) }
    var railStart by remember { mutableStateOf(if (GuideLaunch.menuOnLibrary) RailItem.LIBRARY else RailItem.TV) }
    LaunchedEffect(Unit) { GuideLaunch.menuOnLibrary = false; GuideLaunch.openMenu = false }
    LaunchedEffect(side) { if (side == SideNav.GRID) railStart = RailItem.TV }
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val playlist by vm.playlist.collectAsStateWithLifecycle()
    val cable = LocalCableGuide.current
    val channelWidth = if (cable) CableStyle.ChannelWidth else GUIDE_CHANNEL_WIDTH
    val favorites by remember(playlist?.id) { playlist?.id?.let { graph.channels.favoriteKeys(it) } ?: kotlinx.coroutines.flow.flowOf(emptySet()) }
        .collectAsStateWithLifecycle(emptySet())
    val showCatchup = rememberShowCatchup(playlist?.id, settings.showCatchupGroup)
    val archiveDays by remember(playlist?.id) { playlist?.id?.let { graph.db.channels().archiveDays(it) } ?: kotlinx.coroutines.flow.flowOf(0) }
        .collectAsStateWithLifecycle(0)
    LaunchedEffect(settings.epgPastDays, archiveDays) { state.pastDays = maxOf(settings.epgPastDays, archiveDays) }
    val libraryCount by remember(playlist?.id) { graph.library.shownCount(playlist?.id) }
        .collectAsStateWithLifecycle(0)
    // Profiles: a kids profile has no Movies & Series here; the side menu names who is watching.
    val kids by graph.profiles.kidsOn.collectAsStateWithLifecycle(false)
    val profileList by graph.profiles.observe().collectAsStateWithLifecycle(emptyList())
    val activeProfile = profileList.firstOrNull { it.id == settings.activeProfileId }
    val hasGuide by remember(playlist?.id) { playlist?.id?.let { graph.db.channels().hasGuide(it) } ?: kotlinx.coroutines.flow.flowOf(false) }
        .collectAsStateWithLifecycle(false)
    val leftPress = remember { LongPressDetector() }
    val okPress = remember { LongPressDetector() }
    // Phone: "This channel" is a tab above the guide. TV has no such tab (owner 24 Dec):
    // OK on a channel in the multi-column guide opens that channel (preview + EPG), Back returns.
    var tabsFocused by remember { mutableStateOf(false) }
    var listView by remember { mutableStateOf(Tokens.IsTv && GuideMemory.restore && GuideMemory.listView) }
    var listChannel by remember { mutableStateOf(if (Tokens.IsTv && GuideMemory.restore) GuideMemory.listChannel else null) }
    var listIndex by remember { mutableIntStateOf(if (Tokens.IsTv && GuideMemory.restore) GuideMemory.listIndex else -1) }
    // The programme OK was pressed on in the grid, selected once This channel's list loads.
    var listStartMs by remember { mutableStateOf<Long?>(null) }
    var archiveStart by remember { mutableStateOf(false) }
    // Multi-column guide: a 3-hour time grid across the width the preview used to take.
    LaunchedEffect(listView) {
        if (Tokens.IsTv) { state.setWindowMs(if (listView) 2 * 3_600_000L else 3 * 3_600_000L); tick++ }
    }
    val programmeList = rememberLazyListState()
    var sheet by remember { mutableStateOf<SheetTarget?>(null) }
    // GitHub #70: the side menu's playlist entry opens the playlists to choose from.
    var pickingPlaylist by remember { mutableStateOf(false) }
    // OK on a show still to come: a small card to be reminded, record it, or watch the channel now.
    var upcoming by remember { mutableStateOf<Pair<app.tiviate.data.db.ChannelEntity, app.tiviate.data.db.ProgrammeEntity>?>(null) }
    // Long OK / Menu on a programme the archive still has (GitHub #142): watch it again, or download it to a file.
    var archiveChoice by remember { mutableStateOf<Pair<app.tiviate.data.db.ChannelEntity, app.tiviate.data.db.ProgrammeEntity>?>(null) }
    val customGroups by vm.customGroups.collectAsStateWithLifecycle()
    FollowCustomGroup(category, customGroups) { vm.selectCategory(it) }
    val listState = rememberLazyListState()
    val gridFocus = remember { FocusRequester() }
    // Bumped when a sheet/dialog over the groups column closes, so its focus comes back (the grid's does below).
    var groupRefocus by remember { mutableIntStateOf(0) }
    var browsing by remember { mutableStateOf<Category?>(null) }
    // Keep the last operation synced; leaving for a pushed screen arms the restore above,
    // leaving for the video (guide no longer on the stack) clears it.
    if (Tokens.IsTv) {
        androidx.compose.runtime.SideEffect {
            GuideMemory.side = side
            GuideMemory.listView = listView
            GuideMemory.listChannel = listChannel
            GuideMemory.listIndex = listIndex
            GuideMemory.row = state.row
        }
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { GuideMemory.restore = nav.entries.contains(Screen.Guide) }
        }
    }
    // TV groups list defaults hide All/Favorites/Recent: opening on a remembered one of
    // those (now hidden) lands on the first group that is shown instead. Once per open,
    // so My List can still open Favorites explicitly while its group is hidden.
    var groupChecked by remember { mutableStateOf(false) }
    LaunchedEffect(ready, groups, customGroups) {
        if (!Tokens.IsTv || !ready || groupChecked) return@LaunchedEffect
        groupChecked = true
        val latest = graph.settings.latest
        val hidden = when (category) {
            Category.All -> !latest.showAllChannels
            Category.Favorites, Category.AllFavorites -> !latest.showFavoritesGroup && !latest.favoritesOnly
            Category.Recent, Category.AllRecent -> !latest.showRecentGroup
            else -> false
        }
        if (hidden) {
            val entries = groupEntries(groups, playlists, playlist?.id, customGroups, latest.showAllChannels, latest.showFavoritesGroup, latest.showRecentGroup, latest.favoritesOnly, showCatchup, allPlaylistsChannels = latest.allPlaylistsChannels)
            entries.filterIsInstance<GroupEntry.Pick>().firstOrNull()?.let {
                vm.selectCategory(it.category)
                state.focusRow(0, emptyList())
                scope.launch { listState.scrollToItem(0) }
                tick++
            }
        }
    }

    /** Leaving the groups column right after moving: show (and keep) the group the viewer stopped on. */
    fun commitBrowse() {
        val c = browsing ?: return
        browsing = null
        if (c != category) {
            vm.selectCategory(c)
            state.focusRow(0, emptyList())
            scope.launch { listState.scrollToItem(0) }
            tick++
        }
    }
    // Every start (first open, or back from the TV home screen) refreshes the guide and its preview.
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val logoPx = with(androidx.compose.ui.platform.LocalDensity.current) { 80.dp.roundToPx() }
    LaunchedEffect(playlist?.id) { playlist?.id?.let { vm.prefetchLogos(appContext, logoPx) } }
    LifecycleStartEffect(Unit) {
        groupChecked = false
        vm.open()
        state.backToNow(System.currentTimeMillis(), (if (state.row < items.itemCount) items.peek(state.row) else null)?.epgRef?.let { vm.programmes[it] }.orEmpty())
        tick++
        onStopOrDispose { }
    }
    fun visibleRows() = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)

    fun channelAt(row: Int) = if (row in 0 until items.itemCount) items.peek(row) else null
    fun rowProgrammes(row: Int) = channelAt(row)?.epgRef?.let { vm.programmes[it] }.orEmpty()

    fun keepRowVisible() {
        val first = listState.firstVisibleItemIndex
        // Fully visible rows only: the last one on screen is usually cut off.
        val fullyVisible = listState.layoutInfo.visibleItemsInfo.count { it.offset + it.size <= listState.layoutInfo.viewportEndOffset }.coerceAtLeast(1)
        val target = when {
            state.row < first -> state.row
            state.row >= first + fullyVisible -> state.row - fullyVisible + 1
            else -> return
        }
        scope.launch { listState.scrollToItem(target.coerceAtLeast(0)) }
    }

    // An empty group (no favourites yet, Recent cleared, a group gone after a refresh) still gets the
    // focus, so the remote works: Left opens the groups, OK and Menu respond.
    val loadedEmpty = ready && items.itemCount == 0 &&
        items.loadState.refresh is androidx.paging.LoadState.NotLoading && items.loadState.append.endOfPaginationReached
    LaunchedEffect(loadedEmpty, category) {
        if (loadedEmpty && !initialised) {
            initialised = true
            if (side == SideNav.GRID) focusSoon(gridFocus)
        }
    }

    // Loading still holds the remote: without focus the arrows/Left/OK were dead
    // until the first rows arrived (the grid's canFocus already limits this to GRID).
    LaunchedEffect(side, category) { if (Tokens.IsTv && side == SideNav.GRID) focusSoon(gridFocus) }

    // Open on the playing channel with the programme on air focused.
    LaunchedEffect(ready, items.itemCount, category) {
        if (!ready || items.itemCount == 0 || initialised) return@LaunchedEffect
        val row = (if (Tokens.IsTv && GuideMemory.restore) GuideMemory.row else vm.initialRow).coerceIn(0, items.itemCount - 1)
        state.focusRow(row, rowProgrammes(row))
        listState.scrollToItem((row - 2).coerceAtLeast(0))
        initialised = true
        tick++
        if (side == SideNav.GRID) focusSoon(gridFocus) // also This channel: its keys arrive here // while browsing groups the focus stays there
    }

    // TV: the group shrank under the focused row (a refresh removed channels): no row was
    // highlighted and OK did nothing until an arrow happened to coerce the row back in.
    LaunchedEffect(items.itemCount, initialised) {
        if (Tokens.IsTv && initialised && items.itemCount > 0 && state.row >= items.itemCount) {
            state.focusRow(items.itemCount - 1, rowProgrammes(items.itemCount - 1))
            keepRowVisible()
            tick++
        }
    }

    // Load programmes for the rows on screen and the window being shown. Keyed on the rows' guide
    // links too: after login the guide opens before its data arrives, and channels get linked later.
    val firstRow = listState.firstVisibleItemIndex
    val visibleRefs = (firstRow until minOf(firstRow + 12, items.itemCount)).mapNotNull { channelAt(it)?.epgRef }
    // Not keyed on tick: Up/Down inside the same window and rows must not re-ask for programmes
    // on every step (remote smoothness on the N1); scrolling or moving in time still does.
    val viewStartKey = withTick(tick) { state.viewStartMs }
    LaunchedEffect(visibleRefs, viewStartKey, state.windowMs) {
        vm.ensureProgrammes(visibleRefs, viewStartKey, viewStartKey + state.windowMs)
    }
    // TV: the whole category's EPG preloads as soon as the guide is up (and on a group
    // change), so no row waits for its programmes when the remote reaches it.
    LaunchedEffect(ready, playlist?.id, category, state.windowMs) {
        if (ready) vm.preloadAllProgrammes(viewStartKey, viewStartKey + state.windowMs)
    }

    // When the focused row's programmes arrive after the focus was set, snap onto the real programme.
    val focusedRowProgrammes = channelAt(state.row)?.epgRef?.let { vm.programmes[it] }
    LaunchedEffect(focusedRowProgrammes) {
        if (focusedRowProgrammes != null && state.focused?.programme == null && initialised) {
            state.focusRow(state.row, focusedRowProgrammes)
            tick++
        }
    }

    // Another playlist: the focus starts again on its first channel. It kept the last playlist's show, which the header
    // then showed beside the new playlist's channel.
    val shownPlaylist = playlist?.id
    val lastPlaylist = remember { arrayOfNulls<Long>(1) }
    LaunchedEffect(shownPlaylist) {
        val before = lastPlaylist[0]
        lastPlaylist[0] = shownPlaylist
        if (before == null || shownPlaylist == null || before == shownPlaylist || !initialised) return@LaunchedEffect
        state.focusRow(0, emptyList())
        listState.scrollToItem(0)
        tick++
    }

    // A guide left open keeps up with the clock (until the viewer moves in time).
    LaunchedEffect(now) {
        if (initialised && state.keepUpWith(System.currentTimeMillis(), rowProgrammes(state.row))) tick++
    }

    // TV This channel: its channel starts in the preview window (a short debounce). The
    // multi-column TV guide has no preview window, so moving there tunes nothing. Not while
    // browsing the groups/menu, with a sheet open, for a locked channel (no PIN popup from
    // just resting on it), or via the external player.
    LaunchedEffect(listChannel?.id, tick, side, tabsFocused, listView, initialised, sheet, upcoming, archiveChoice, details, pickingPlaylist) {
        if (!Tokens.IsTv || !initialised || side != SideNav.GRID || tabsFocused || !listView) return@LaunchedEffect
        if (sheet != null || upcoming != null || archiveChoice != null || details != null || pickingPlaylist) return@LaunchedEffect
        val channel = listChannel ?: return@LaunchedEffect
        if (settings.alwaysExternalPlayer) return@LaunchedEffect
        if (channel.stableKey == current?.stableKey && channel.playlistId == current?.playlistId) return@LaunchedEffect
        if (!graph.player.unlocked.value && app.tiviate.data.Parental.locked(settings, channel)) return@LaunchedEffect
        kotlinx.coroutines.delay(600)
        if (listView && listChannel?.id == channel.id) vm.tune(channel)
    }

    // Holding Up/Down steps on its own, faster the longer it is held (same pace as the timeshift
    // panel). The remote's uneven repeats were what made a long scroll stutter. At the top the
    // hold just stops (a single Up there goes to the tabs, but a hold shouldn't jump into them).
    val guideHold = remember { HoldStepper { delta ->
        val rows = items.itemCount
        // An empty group (or the list still loading): nothing to step through (95 crash reports, 0.8.0).
        if (rows == 0 || (delta < 0 && state.row == 0)) return@HoldStepper
        state.keepUpWith(System.currentTimeMillis(), rowProgrammes(state.row))
        state.moveRow(delta, rows, rowProgrammes((state.row + delta).coerceIn(0, rows - 1)))
        keepRowVisible()
        tick++
    } }

    fun openSheet() {
        val pid = playlist?.id ?: return
        sheet = SheetTarget(channelAt(state.row)?.playlistId ?: pid, channelAt(state.row), category, state.focused?.programme?.title, state.focused?.programme?.startMs, state.focused?.programme?.stopMs)
    }

    fun openList(channel: app.tiviate.data.db.ChannelEntity? = channelAt(state.row), focusStartMs: Long? = null) {
        listChannel = channel
        listIndex = -1
        listStartMs = focusStartMs
        tabsFocused = false
        listView = true
    }

    /** OK on [block] of [channel]: what aired plays from the archive, fullscreen (true); otherwise the channel live. */
    fun okOn(channel: app.tiviate.data.db.ChannelEntity, block: FocusBlock?): Boolean {
        val nowMs = System.currentTimeMillis()
        // A programme that already aired plays from the channel's archive (catch-up), fullscreen.
        // (Also where the guide has no information: that half hour of the archive.)
        if (block != null && block.stopMs <= nowMs && !settings.alwaysExternalPlayer && vm.playCatchup(channel, block)) {
            nav.back()
            return true
        }
        // Other programmes play the channel live; a programme's description is in the long-OK menu.
        when {
            channel.stableKey == current?.stableKey -> nav.back() // already playing: go fullscreen, no reconnect
            settings.alwaysExternalPlayer -> {
                val opened = activity?.let { app.tiviate.player.ExternalPlayer.open(it, channel.streamUrl, channel.name, useRemembered = true) } ?: false
                if (!opened) toast = t("No other video player is installed")
            }
            // This channel keeps the preview; a second OK there (now playing) goes fullscreen.
            else -> vm.tune(channel)
        }
        return false
    }

    /** TV This channel: OK always takes this channel live fullscreen, whatever programme (or none) is focused. */
    fun fullscreenChannel(channel: app.tiviate.data.db.ChannelEntity) {
        when {
            channel.stableKey == current?.stableKey -> nav.back() // already playing: no reconnect
            settings.alwaysExternalPlayer -> {
                val opened = activity?.let { app.tiviate.player.ExternalPlayer.open(it, channel.streamUrl, channel.name, useRemembered = true) } ?: false
                if (!opened) toast = t("No other video player is installed")
            }
            else -> { vm.tune(channel); nav.back() }
        }
    }

    fun onOk() {
        val channel = channelAt(state.row) ?: return
        val block = state.focused
        // TV: OK on a channel in the guide is that channel's own screen (preview + EPG),
        // on the programme that was focused; Back returns to the guide. A cell with no
        // guide content has nothing to show there, so OK plays the channel fullscreen.
        if (Tokens.IsTv) {
            if (block?.programme == null) fullscreenChannel(channel)
            else { openList(channel, block.programme.startMs); tick++ }
            return
        }
        val nowMs = System.currentTimeMillis()
        // A show still to come (the owner: OK played what was on instead of offering a reminder).
        block?.programme?.takeIf { it.startMs > nowMs }?.let { upcoming = channel to it; return }
        val live = block == null || (block.startMs <= nowMs && nowMs < block.stopMs)
        if (okOn(channel, block)) return
        if (!live) {
            state.backToNow(nowMs, rowProgrammes(state.row))
            tick++
        }
    }

    val listProgrammes = rememberChannelProgrammes(if (listView) listChannel else null, settings.epgPastDays, now, settings.catchupGuess)
    // The list starts on what is on now and keeps the selected programme in view.
    LaunchedEffect(listProgrammes) {
        if (listView && listIndex < 0 && listProgrammes.isNotEmpty()) {
            val onAir = onAirIndex(listProgrammes, System.currentTimeMillis())
            val wanted = listStartMs?.let { start -> listProgrammes.indexOfFirst { it.startMs == start }.takeIf { it >= 0 } }
            listIndex = wanted ?: if (archiveStart) (onAir - 1).coerceAtLeast(0) else onAir // the archive opens on what aired last
        } else if (Tokens.IsTv && listView && listProgrammes.isNotEmpty() && listIndex > listProgrammes.lastIndex) {
            // The reload dropped aired programmes and the selection fell off the end:
            // nothing was highlighted and Down did nothing until Up walked it back in.
            listIndex = listProgrammes.lastIndex
        }
    }
    LaunchedEffect(listIndex, listView) {
        if (listView && listIndex >= 0) runCatching {
            if (Tokens.IsTv) {
                // Only scroll when the selected programme leaves the screen: scrollToItem on
                // every Up/Down pinned it to the third row and made the list jump each step.
                val info = programmeList.layoutInfo
                val visible = info.visibleItemsInfo.filter { it.offset >= 0 && it.offset + it.size <= info.viewportEndOffset }
                if (visible.none { it.index == listIndex }) {
                    val target = when {
                        visible.isEmpty() || listIndex < visible.first().index -> (listIndex - 2).coerceAtLeast(0)
                        else -> (listIndex - visible.size + 1).coerceAtLeast(0)
                    }
                    programmeList.scrollToItem(target)
                }
            } else programmeList.animateScrollToItem((listIndex - 2).coerceAtLeast(0))
        } /* report #156 */
    }

    // This channel opened without a channel (the Guide key): its EPG is the playing channel's (or the focused row's).
    LaunchedEffect(listView, current?.stableKey, initialised) {
        if (Tokens.IsTv && listView && listChannel == null && initialised) {
            (current ?: channelAt(state.row))?.let { listChannel = it; listIndex = -1 }
        }
    }

    // Player options → Archive: straight to the playing channel's programmes.
    LaunchedEffect(Unit) {
        val key = GuideLaunch.archiveOf ?: return@LaunchedEffect
        GuideLaunch.archiveOf = null
        graph.player.current.value?.takeIf { it.stableKey == key }?.let { archiveStart = true; openList(it) }
    }

    fun listSheet() {
        val p = listProgrammes.getOrNull(listIndex)
        val ch = listChannel ?: return
        sheet = SheetTarget(ch.playlistId, ch, category, p?.title, p?.startMs, p?.stopMs)
    }

    /**
     * Long OK / Menu in This channel: a future programme keeps reminder/record; one the archive still has
     * (GitHub #142, a Stalker portal's 168 hours included) can be watched again or downloaded; otherwise the
     * channel menu (still one choice inside the archive card, so nothing it offered is lost).
     */
    fun listMenu() {
        val p = listProgrammes.getOrNull(listIndex)
        val ch = listChannel
        val nowMs = System.currentTimeMillis()
        when {
            Tokens.IsTv && ch != null && p != null && p.startMs > nowMs -> upcoming = ch to p
            Tokens.IsTv && ch != null && p != null && !settings.alwaysExternalPlayer && app.tiviate.core.catchup.Catchup.available(
                app.tiviate.core.catchup.Catchup.effectiveType(ch.catchupType, ch.catchupSource, settings.catchupGuess),
                ch.catchupSource, ch.catchupDays, p.startMs, p.stopMs, nowMs,
            ) -> archiveChoice = ch to p
            else -> listSheet()
        }
    }

    // "This channel" (and the phone tabs above the guide): TV OK is always this channel live fullscreen
    // (even with no programme information); long OK/Menu keeps reminder/record and the channel menu.
    // On the phone OK plays (what aired from the archive), long OK: menu.
    fun handleListKey(native: AndroidKeyEvent): Boolean {
        val code = native.keyCode
        if (!tabsFocused && (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER)) {
            when (okPress.onKey(native)) {
                KeyAction.Short -> listChannel?.let { ch ->
                    if (Tokens.IsTv) fullscreenChannel(ch)
                    else listProgrammes.getOrNull(listIndex)?.let { p -> okOn(ch, FocusBlock(p.startMs, p.stopMs, p)) }
                }
                KeyAction.Long -> listMenu()
                KeyAction.None -> Unit
            }
            return true
        }
        if (native.action != AndroidKeyEvent.ACTION_DOWN) return false
        when (code) {
            AndroidKeyEvent.KEYCODE_DPAD_UP -> when {
                tabsFocused -> Unit
                // TV: dock at the top; an unset/out-of-range index first lands back in range.
                Tokens.IsTv -> if (listProgrammes.isNotEmpty()) listIndex =
                    if (listIndex < 0) onAirIndex(listProgrammes, System.currentTimeMillis())
                    else (listIndex.coerceAtMost(listProgrammes.lastIndex) - 1).coerceAtLeast(0)
                listIndex <= 0 -> tabsFocused = true
                else -> listIndex--
            }
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> when {
                tabsFocused -> tabsFocused = false
                Tokens.IsTv -> if (listProgrammes.isNotEmpty()) listIndex =
                    if (listIndex < 0) onAirIndex(listProgrammes, System.currentTimeMillis())
                    else (listIndex.coerceIn(0, listProgrammes.lastIndex) + 1).coerceAtMost(listProgrammes.lastIndex)
                listIndex < listProgrammes.lastIndex -> listIndex++
            }
            AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER -> tabsFocused = false
            // Left returns to the guide (TV); on the phone it walks the tabs back.
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> when {
                Tokens.IsTv -> { listView = false; tabsFocused = false; side = SideNav.GRID }
                tabsFocused && listView -> listView = false
                tabsFocused -> listView = false
            }
            // Phone tabs: This channel is the one in the preview (GitHub issue #7), not that row's.
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> when {
                tabsFocused && !listView -> openList(current ?: channelAt(state.row))
                tabsFocused && listView -> tabsFocused = false
                // TV This channel: Right opens the selected programme's details
                // (the preview beside the list), instead of being swallowed.
                Tokens.IsTv && listView -> listProgrammes.getOrNull(listIndex)?.let { p -> details = FocusBlock(p.startMs, p.stopMs, p) }
            }
            AndroidKeyEvent.KEYCODE_MENU -> if (!tabsFocused) listMenu()
            AndroidKeyEvent.KEYCODE_GUIDE -> if (listView) nav.back() else openList()
            else -> return false
        }
        tick++
        return true
    }

    fun handleKey(native: AndroidKeyEvent): Boolean {
        if (tabsFocused || listView) return handleListKey(native)
        // Left on the programme on air opens the groups column; a long Left (or Left elsewhere) moves in time.
        if (native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_LEFT) {
            // TV, an empty (or still loading) group: Up/Down/OK have nothing to act on,
            // and Left only walked back in time towards a programme that isn't there.
            if (Tokens.IsTv && items.itemCount == 0 && native.action == AndroidKeyEvent.ACTION_DOWN) {
                side = SideNav.GROUPS
                return true
            }
            state.keepUpWith(System.currentTimeMillis(), rowProgrammes(state.row)) // what is on air right now, as for Right
            if (!state.leftOpensGroups(System.currentTimeMillis())) {
                if (native.action == AndroidKeyEvent.ACTION_DOWN) {
                    state.moveTime(-1, rowProgrammes(state.row))
                    keepRowVisible()
                    tick++
                }
                return true
            }
            // "Left goes back to aired programmes" (Settings): on a channel with an archive, a long Left opens the groups.
            val toArchive = settings.leftToArchive &&
                channelAt(state.row)?.let { app.tiviate.core.catchup.Catchup.supported(app.tiviate.core.catchup.Catchup.effectiveType(it.catchupType, it.catchupSource, settings.catchupGuess), it.catchupSource) } == true
            val back = { state.moveTime(-1, rowProgrammes(state.row)); keepRowVisible(); tick++ }
            when (leftPress.onKey(native)) {
                KeyAction.Short -> if (toArchive) back() else { side = SideNav.GROUPS }
                KeyAction.Long -> if (toArchive) { side = SideNav.GROUPS } else back()
                KeyAction.None -> Unit
            }
            return true
        }
        // OK: preview / fullscreen / details; long OK: the channel and programme menu.
        if (native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER || native.keyCode == AndroidKeyEvent.KEYCODE_ENTER) {
            when (okPress.onKey(native)) {
                KeyAction.Short -> onOk()
                KeyAction.Long -> openSheet()
                KeyAction.None -> Unit
            }
            return true
        }
        // Repeats of a held Up/Down are ignored: the hold below steps on its own (faster and
        // smoother than the remote's uneven repeats, which restarted the scroll each time).
        if (native.action == AndroidKeyEvent.ACTION_UP &&
            (native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP || native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN)) {
            guideHold.stop()
            return true
        }
        if (native.action != AndroidKeyEvent.ACTION_DOWN) return false
        val rows = items.itemCount
        state.keepUpWith(System.currentTimeMillis(), rowProgrammes(state.row)) // Up/Down land on what is on now
        when (native.keyCode) {
            // Up on the top row: the phone tabs above the guide (GitHub #5); on TV there are
            // none, so "Loop lists" wraps to this group's last row instead of staying put.
            // keepRowVisible() below scrolls it into view at the bottom. A held Up still
            // stops at the top (guideHold), it does not loop round and round.
            AndroidKeyEvent.KEYCODE_DPAD_UP -> if (native.repeatCount == 0) when {
                state.row > 0 -> guideHold.start(-1, scope)
                !Tokens.IsTv -> tabsFocused = true
                settings.wrapLists && rows > 1 -> state.focusRow(rows - 1, rowProgrammes(rows - 1))
                else -> Unit
            }
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> if (native.repeatCount == 0) {
                // "Loop lists": Down on the last row goes back to the first.
                if (settings.wrapLists && rows > 1 && state.row == rows - 1) {
                    state.focusRow(0, rowProgrammes(0))
                    scope.launch { listState.scrollToItem(0) }
                } else guideHold.start(+1, scope)
            }
            AndroidKeyEvent.KEYCODE_CHANNEL_UP, AndroidKeyEvent.KEYCODE_PAGE_UP ->
                visibleRows().let { n -> state.moveRow(-n, rows, rowProgrammes((state.row - n).coerceAtLeast(0))) }
            AndroidKeyEvent.KEYCODE_CHANNEL_DOWN, AndroidKeyEvent.KEYCODE_PAGE_DOWN ->
                visibleRows().let { n -> state.moveRow(n, rows, rowProgrammes((state.row + n).coerceAtMost(rows - 1))) }
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> state.moveTime(+1, rowProgrammes(state.row))
            AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD, AndroidKeyEvent.KEYCODE_MEDIA_NEXT -> state.jumpHours(2, rowProgrammes(state.row))
            AndroidKeyEvent.KEYCODE_MEDIA_REWIND, AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS -> state.jumpHours(-2, rowProgrammes(state.row))
            AndroidKeyEvent.KEYCODE_MENU -> { openSheet(); return true }
            // Info: the highlighted show's whole description.
            AndroidKeyEvent.KEYCODE_INFO -> { state.focused?.takeIf { it.programme != null }?.let { details = it }; return true }
            // The Guide key: this channel's programmes; again: back to the video.
            AndroidKeyEvent.KEYCODE_GUIDE -> { openList(); tick++; return true }
            else -> return false
        }
        keepRowVisible()
        tick++
        return true
    }

    // Back closes what is open; on the bare guide it leaves the app (after a second press unless turned off).
    var lastBackAt by remember { mutableStateOf(0L) }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(2_000); toast = null } }
    fun leave() {
        when {
            // "Back in the TV guide returns to the channel" (Settings, GitHub #63): Back goes between the video and the guide.
            settings.guideBackToVideo && current != null -> nav.replaceAll(app.tiviate.ui.Screen.Player)
            !settings.confirmExit || System.currentTimeMillis() - lastBackAt < 2_000 -> activity?.finish()
            else -> {
                lastBackAt = System.currentTimeMillis()
                toast = t("Press Back again to exit")
            }
        }
    }
    // "Back opens the menus" (Settings, GitHub #198): Back walks out the way Left goes in, guide → groups → side menu → out.
    val backOut = settings.backThroughMenus
    BackHandler(enabled = LocalScreenActive.current) {
        when {
            upcoming != null -> upcoming = null
            archiveChoice != null -> archiveChoice = null
            sheet != null -> sheet = null
            pickingPlaylist -> pickingPlaylist = false
            details != null -> details = null
            side == SideNav.RAIL -> { if (backOut) leave() else side = SideNav.GROUPS }
            side == SideNav.GROUPS -> { if (backOut) side = SideNav.RAIL else { commitBrowse(); side = SideNav.GRID } }
            listView || tabsFocused -> { listView = false; tabsFocused = false; tick++ }
            // Moved back (or ahead) in time: Back returns to what is on now first.
            !state.followsNow -> { state.backToNow(System.currentTimeMillis(), rowProgrammes(state.row)); tick++ }
            backOut -> side = SideNav.GROUPS
            backToVideo -> nav.back()
            else -> leave()
        }
    }
    LaunchedEffect(details, side, sheet, upcoming, archiveChoice) {
        if (details == null && sheet == null && upcoming == null && archiveChoice == null && initialised) {
            // The dialog had the focus; hand it back to the level that opened it, or the remote is dead.
            if (side == SideNav.GRID) focusSoon(gridFocus) else if (side == SideNav.GROUPS) groupRefocus++
        }
    }
    // The group browsed to is saved once the groups column closes (not on every move).
    LaunchedEffect(side) { if (side == SideNav.GRID) vm.rememberGroup() }

    // Overlay mode: the guide sits over the full-screen video instead of next to a preview window.
    // TV This channel always keeps its preview window (the owner: 缺少视频窗口), overlay or not.
    val thisChannelPreview = Tokens.IsTv && !cable && listView && side != SideNav.RAIL
    if (settings.guideOverlay && !thisChannelPreview) {
        VideoSlot(settings.displayModeFor(current?.let { "${it.playlistId}:${it.stableKey}" }), settings.zoomPercent, Modifier.fillMaxSize())
    }
    var previewRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    // The preview's bounds are on-screen; the guide column starts further right while the groups are open.
    var guideOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    // Moving through the groups shows that group's channels after a short pause (no OK needed).
    LaunchedEffect(browsing) {
        val c = browsing ?: return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        // Read the category as it is now, not as captured when the pause started: a
        // pick/switch during the pause must not be overwritten by the browsed group.
        if (c != vm.category.value) {
            vm.selectCategory(c, save = false)
            state.focusRow(0, emptyList())
            listState.scrollToItem(0)
            tick++
        }
    }
    // The groups and side menu sit at the far right; guide content stays on the left.
    LaunchedEffect(side == SideNav.RAIL || side == SideNav.GROUPS) {
        if (side != SideNav.GRID) playlist?.id?.let { pid -> graph.channels.warmSportsAndRadar(pid, settings.showSports && hasGuide, settings.showRadar && hasGuide && !kids) }
    }
    // TV layout, cascade columns side by side: [left menu | groups | channels+EPG | preview].
    // Focus on the first level (left menu) shows the second (groups) and hides the third
    // (channels/EPG and preview); focus on the groups shows the third and hides the menu;
    // focus on the channels/EPG hides the groups too.
    // Left walks back up a level at a time (grid -> groups -> menu), Right/OK walks down
    // (menu -> groups -> grid), and Back closes one level at a time (menu -> groups -> grid).
    val tvLayout = Tokens.IsTv
    Row(
        Modifier.fillMaxSize().then(
            // Cable style (Settings → Guide style): its own background, and the preview hole
            // is the cable top's picture; the custom TV grid has no preview to cut out.
            if (settings.guideOverlay && !thisChannelPreview) Modifier.background((if (cable) CableStyle.Background else Tokens.Background).copy(alpha = 0.82f * (1f - app.tiviate.ui.theme.ThemeState.transparency / 100f)))
            else Modifier.backgroundWithHole(if (cable) CableStyle.Background else Tokens.Background, { if (tvLayout && !cable && (!listView || side == SideNav.RAIL)) null else previewRect }, cornerRadius = if (cable) 0.dp else 10.dp),
        ),
    ) {
    if (tvLayout && side == SideNav.RAIL) {
      Column(Modifier.width(200.dp).fillMaxHeight().background(if (cable) CableStyle.Column else Tokens.PanelSlate)) {
        TvGuideLeftMenu(
            active = true,
            // Pushing a screen keeps this level as the last operation: Back from there
            // returns to this menu item, the next Back/Left steps to the groups.
            onSearch = { nav.push(Screen.Search) },
            onTv = { commitBrowse(); side = SideNav.GRID },
            onRecordings = { nav.push(Screen.Recordings) },
            onMyList = {
                if (libraryCount > 0 && !kids) { GuideLaunch.menuOnLibrary = true; nav.push(Screen.Library) }
                else { side = SideNav.GRID; browsing = null; vm.selectCategory(app.tiviate.data.Category.Favorites); state.focusRow(0, emptyList()); scope.launch { listState.scrollToItem(0) }; tick++ }
            },
            onSettings = { nav.push(Screen.Settings) },
            // Upstream rail entries, in the custom left menu (order/hidden honoured there).
            onSports = if (settings.showSports && (hasGuide || settings.sports.sportsScores)) ({ side = SideNav.GRID; nav.push(Screen.Sports) }) else null,
            onRadar = if (settings.showRadar && hasGuide && !kids) ({ side = SideNav.GRID; nav.push(Screen.Radar) }) else null,
            onAssistant = if (!kids && settings.assistantShown) ({ side = SideNav.GRID; nav.push(Screen.Assistant) }) else null,
            playlistName = playlist?.name,
            onPlaylists = if (playlists.count { it.enabled } > 1) ({ pickingPlaylist = true }) else null,
            profileName = if (settings.profiles) activeProfile?.name ?: t("Profiles") else null,
            onProfile = { graph.askProfile.value = true },
            onRight = { railFocusTv = false; side = SideNav.GROUPS },
            onLeft = { railFocusTv = false; side = SideNav.GROUPS },
            order = settings.menuEntries, hidden = settings.hiddenMenuEntries,
            initialIndex = GuideMemory.railIndex,
            focusOnTv = railFocusTv,
            onFocusedIndex = { GuideMemory.railIndex = it },
        )
      }
    }
    // Groups show only while they or the left menu have the focus; on the channels/EPG they hide.
    if (tvLayout && side != SideNav.GRID) {
      Column(Modifier.width(if (side == SideNav.RAIL) 208.dp else 248.dp).fillMaxHeight().background(if (cable) CableStyle.Column else Tokens.PanelSlate)) {
        GroupsColumn(
            playlistName = playlist?.name,
            playlistKind = when (playlist?.type) {
                app.tiviate.data.db.PlaylistType.M3U_URL -> t("M3U link")
                app.tiviate.data.db.PlaylistType.M3U_FILE -> t("Local file")
                app.tiviate.data.db.PlaylistType.XTREAM -> t("Xtream Codes")
                app.tiviate.data.db.PlaylistType.STALKER -> t("Stalker portal")
                app.tiviate.data.db.PlaylistType.TVHEADEND -> t("Tvheadend")
                null -> null
            },
            entries = remember(groups, playlists, playlist?.id, customGroups, settings.showAllChannels, settings.showFavoritesGroup, settings.showRecentGroup, settings.favoritesOnly, showCatchup, settings.allPlaylistsChannels, settings.playlistSections) {
                groupEntries(groups, playlists, playlist?.id, customGroups, settings.showAllChannels, settings.showFavoritesGroup, settings.showRecentGroup, settings.favoritesOnly, showCatchup, allPlaylistsChannels = settings.allPlaylistsChannels)
                    .let { if (settings.playlistSections) groupTree(it, playlists, playlist?.id) else it }
            },
            selected = category,
            onPick = { picked ->
                browsing = null
                side = SideNav.GRID
                if (picked != category) {
                    vm.selectCategory(picked)
                    state.focusRow(0, emptyList())
                    scope.launch { listState.scrollToItem(0) }
                    tick++
                }
            },
            onSwitch = { p -> browsing = null; side = SideNav.GRID; vm.switchPlaylist(p.id) },
            onLeft = { commitBrowse(); side = SideNav.GRID },
            // Physical Left from the groups flips to the main side menu, focus on TV
            // (GroupsColumn's leftSide swap calls this onRight; see GuideSideNav).
            onRight = { railFocusTv = true; side = SideNav.RAIL },
            onBrowse = { browsing = it },
            onHold = { c -> playlist?.id?.let { sheet = SheetTarget(it, null, c) } },
            active = side == SideNav.GROUPS,
            leftSide = true,
            columnWidth = if (side == SideNav.RAIL) 208.dp else 248.dp,
            embedded = true,
            fillHeight = true,
            refocusKey = groupRefocus,
        )
      }
    }
    if (!tvLayout || side != SideNav.RAIL) Column(
        Modifier.weight(1f).fillMaxHeight()
            .onGloballyPositioned { guideOrigin = it.positionInRoot() }
            .then(
                // Report 248: Settings → Panel transparency reaches the guide over the video too (0 % keeps it as it was).
                if (settings.guideOverlay) Modifier.background((if (cable) CableStyle.Background else Tokens.Background).copy(alpha = 0.82f * (1f - app.tiviate.ui.theme.ThemeState.transparency / 100f)))
                else Modifier.backgroundWithHole(if (cable) CableStyle.Background else Tokens.Background, { if (tvLayout && !cable && (!listView || side == SideNav.RAIL)) null else previewRect }, cornerRadius = if (cable) 0.dp else 10.dp),
            )
            .testTag("guide_screen"),
    ) {
        val preview: @Composable (Modifier) -> Unit = { size ->
            Box(size.testTag("guide_preview"), contentAlignment = Alignment.Center) {
                val playback by graph.player.engine.state.collectAsStateWithLifecycle()
                VideoSlot(DisplayMode.FIT, 100, Modifier.fillMaxSize(), onBounds = { previewRect = it })
                when {
                    // Nothing playing yet: a play sign until the viewer picks a channel.
                    playback.channelKey == null -> androidx.tv.material3.Icon(
                        androidx.compose.material.icons.Icons.Rounded.PlayCircle, contentDescription = null,
                        tint = Tokens.TextSecondary, modifier = Modifier.size(56.dp),
                    )
                    playback.issue != null -> Text(t(playback.issue!!.title), modifier = Modifier.padding(16.dp), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    playback.isBuffering -> app.tiviate.ui.components.Spinner(32.dp)
                }
                // Discussion #107: the playing channel's picture quality, as the info bar shows it.
                if (playback.videoHeight > 0 && playback.issue == null) {
                    Text(
                        app.tiviate.ui.player.resolutionLabel(playback.videoHeight, playback.videoWidth),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Tokens.Scrim, Tokens.SmallShape)
                            .padding(horizontal = 8.dp, vertical = 2.dp).testTag("guide_preview_quality"),
                        style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
        val focusedChannel = withTick(tick) { if (listView) listChannel else channelAt(state.row) }
        val listed = withTick(tick) { listProgrammes.getOrNull(listIndex)?.takeIf { listView } }
        val focusedShow = withTick(tick) { listed?.let { FocusBlock(it.startMs, it.stopMs, it) } ?: state.focused.takeIf { !listView } }
        // Top: live preview of the playing channel and details of the focused programme.
        // "Smaller video preview in the TV guide" leaves more rows of the guide in view (Reddit, 5 Dec 2026).
        val top = if (settings.guideSmallPreview) 0.25f else 0.4f
        if (cable) {
            CableGuideTop(focusedShow, focusedChannel, if (settings.guideSmallPreview) 150.dp else 210.dp, preview.takeIf { !settings.guideOverlay })
        } else if (!tvLayout) {
            Row(Modifier.fillMaxWidth().weight(top).padding(start = Tokens.SafeMargin, end = Tokens.SafeMargin, top = 24.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                if (!settings.guideOverlay) preview(Modifier.fillMaxHeight().aspectRatio(16f / 9f))
                FocusDetails(focusedShow, focusedChannel, now, Modifier.weight(1f))
                if (!Tokens.IsTv || app.tiviate.ui.theme.ThemeState.showClock) Clock(TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.Medium))
            }
        }

        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(if (cable || tvLayout) 1f else 1f - top)
                .padding(
                    start = if (cable) CableStyle.EdgeMargin else 12.dp,
                    end = if (cable) 0.dp else 12.dp,
                    top = if (tvLayout && !cable) 12.dp else 0.dp,
                    bottom = if (tvLayout && !cable) 12.dp else 0.dp,
                )
                // One holder takes the keys for the grid and "This channel" alike (the guide's own key handling).
                .focusRequester(gridFocus).focusProperties { canFocus = !tvLayout || side == SideNav.GRID }.focusable().onKeyEvent { handleKey(it.nativeKeyEvent) },
        ) {
            val channelWidth = if (cable) CableStyle.ChannelWidth else if (tvLayout) (if (side == SideNav.RAIL) 150.dp else 190.dp) else GUIDE_CHANNEL_WIDTH
            val stripWidth = (maxWidth - channelWidth).coerceAtLeast(80.dp)
            val viewStart = withTick(tick) { state.viewStartMs }
            Column(Modifier.fillMaxSize()) {
                // Clicks (an air mouse, a tablet): a tab does what Left and Right do on the tabs; a programme is picked, a second click is OK.
                // The cable style keeps the tabs out of sight until Up reaches them.
                if (!cable || tabsFocused || listView) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (tvLayout && !cable) {
                        // No This channel tab on TV: just the guide's name (OK on a channel opens it).
                        Text(
                            t("TV guide"),
                            // Touch (the TV build on a phone, an air mouse) has no Left key:
                            // tapping the guide's name walks up a level, as Left does —
                            // grid to the groups, groups to the left menu. Not focusable,
                            // so the remote's chain is unchanged.
                            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                                .pointerInput(side, listView) {
                                    detectTapGestures {
                                        when {
                                            listView -> { listView = false; tabsFocused = false; side = SideNav.GROUPS }
                                            side == SideNav.GRID -> side = SideNav.GROUPS
                                            side == SideNav.GROUPS -> { commitBrowse(); railFocusTv = true; side = SideNav.RAIL }
                                            else -> Unit
                                        }
                                        tick++
                                    }
                                }
                                .background(Tokens.Raised, Tokens.PillShape).padding(horizontal = 14.dp, vertical = 4.dp)
                                .testTag("guide_groups_touch"),
                            style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold),
                        )
                    } else GuideTabs(listView, tabsFocused) { list ->
                        if (!list) listView = false else if (!listView) openList(current ?: channelAt(state.row))
                        tabsFocused = false
                        tick++
                    }
                    // Multi-column guide has no preview column to carry the clock; keep it top-right.
                    if (tvLayout && !cable && !listView && app.tiviate.ui.theme.ThemeState.showClock) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            Clock(TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.Medium))
                        }
                    }
                }
                }
                if (listView) {
                    ChannelProgrammes(listChannel, listProgrammes, now, listIndex.takeIf { !tabsFocused }, programmeList, guessCatchup = settings.catchupGuess, modifier = Modifier.fillMaxSize()) { p ->
                        val i = listProgrammes.indexOf(p)
                        if (i == listIndex && !tabsFocused) listChannel?.let { ch ->
                            if (Tokens.IsTv) fullscreenChannel(ch)
                            else okOn(ch, FocusBlock(p.startMs, p.stopMs, p))
                        } else listIndex = i
                        tabsFocused = false
                        tick++
                    }
                    return@Column
                }
                // TV: the groups column on the left already names the group, so the grid
                // header keeps only the day (no repeated first-level name on top).
                val headerLabel = remember(viewStart, category, tvLayout, cable, app.tiviate.ui.I18n.current) {
                    if (tvLayout && !cable) dayLabel(viewStart, System.currentTimeMillis())
                    else dayLabel(viewStart, System.currentTimeMillis()) + "  ·  " + categoryLabel(category)
                }
                if (cable) CableGuideHeader(viewStart, state.windowMs, state.slotMs, stripWidth, headerLabel, channelWidth, now, slide = null)
                else GuideHeader(viewStart, state.windowMs, state.slotMs, stripWidth, headerLabel, channelWidth = channelWidth, nowMs = now, multiColumn = tvLayout && !listView)
                // Touch screens (a tablet held sideways) and pointers (an air mouse on a TV box, TOX3 report #70; TVs once
                // ignored them): drag sideways through time, up and down through channels; a click picks, a second plays.
                val stripPx = with(androidx.compose.ui.platform.LocalDensity.current) { stripWidth.toPx() }
                val channelPx = with(androidx.compose.ui.platform.LocalDensity.current) { channelWidth.toPx() }
                Box(
                    Modifier.fillMaxWidth().weight(1f).then(
                        Modifier.pointerInput(stripPx) {
                            var pending = 0f
                            detectHorizontalDragGestures(onDragEnd = { pending = 0f }) { change, dx ->
                                change.consume()
                                pending += dx
                                val ms = (-pending / stripPx * state.windowMs).toLong()
                                if (kotlin.math.abs(ms) >= 2 * 60_000L) { // a redraw per 2 minutes, not per frame
                                    pending = 0f
                                    state.panBy(ms)
                                    tick++
                                }
                            }
                        },
                    ),
                ) {
                    // Read once here: rows that are not focused get the same inputs as before and skip redrawing.
                    val focusedRow = withTick(tick) { state.row }
                    val focusedBlock = withTick(tick) { state.focused }
                    val windowMs = state.windowMs
                    if (!cable) NowLine(viewStart, state.windowMs, now, stripWidth, channelWidth = channelWidth, multiColumn = tvLayout && !listView) // under the rows: shows between tiles, behind no words
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                    val usualRow = if (cable) CableStyle.RowHeight * guideScale(settings).coerceAtLeast(1f) else guideRowHeight(guideScale(settings))
                    val rowHeight = wholeRowHeight(maxHeight, usual = usualRow, smallest = (if (cable) 48.dp else 42.dp) * guideScale(settings).coerceAtLeast(1f))
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(count = items.itemCount, key = { i -> channelAt(i)?.id ?: -i.toLong() - 1 }, contentType = { "row" }) { i ->
                            val channel = items[i]
                            val isFocusedRow = i == focusedRow
                            val rowList = channel?.epgRef?.let { vm.programmes[it] }.orEmpty()
                            val guideLoaded = channel?.epgRef?.let { vm.programmes.containsKey(it) } ?: true
                            val empty = remember(rowList, viewStart, windowMs) { state.emptyBlocks(rowList, viewStart, viewStart + windowMs) }
                            Box(
                                Modifier.pointerInput(i, viewStart, rowList) {
                                    // A tap selects the programme under the finger; tapping it again plays (like OK).
                                    detectTapGestures { pos ->
                                        val at = viewStart + ((pos.x - channelPx).coerceAtLeast(0f) / stripPx * windowMs).toLong()
                                        val block = state.blockAt(rowList, at)
                                        tabsFocused = false
                                        if (i == state.row && state.focused == block) onOk() else { state.tapAt(i, at, rowList); tick++ }
                                    }
                                },
                            ) {
                            GuideRow(
                                channel = channel,
                                programmes = rowList,
                                emptyBlocks = empty,
                                viewStartMs = viewStart,
                                windowMs = state.windowMs,
                                nowMs = now,
                                stripWidth = stripWidth,
                                channelWidth = channelWidth,
                                isPlaying = channel != null && channel.stableKey == current?.stableKey,
                                showNumber = settings.showChannelNumbers,
                                focused = if (isFocusedRow) focusedBlock else null,
                                highlight = settings.guideHighlight,
                                reminders = reminders,
                                recordings = recordings,
                                guessCatchup = settings.catchupGuess,
                                number = if (app.tiviate.data.numbersFromOne(category, settings.numberEachGroup, settings.numberFavorites)) i + 1 else null,
                                rowHeight = rowHeight,
                                genreColours = settings.genreColours,
                                guideLoaded = guideLoaded,
                                multiColumn = tvLayout && !listView,
                                favorite = channel != null && channel.playlistId == playlist?.id && channel.stableKey in favorites,
                            )
                            }
                        }
                    }
                    }
                }
            }
        }
    }
    if (tvLayout && !cable && listView && side != SideNav.RAIL) {
        // This channel: top-right preview box, EPG introduction under it; hidden while the
        // left menu (first level) holds the focus, like the rest of the third level.
        // Preview takes ~44% of the screen width (the picture was too small at a fixed dp width
        // on wide-density TVs); behind the left menu+groups it takes ~34% so the programme
        // list (weight 1f) keeps time + title readable. Details below follow the column.
        // side == RAIL never reaches here (the column is hidden then): the narrow
        // preview is for when the groups column is open beside it.
        // Share of the fixed 960 dp TV design canvas, not the system's screenWidthDp
        // (non-320dpi boxes overflowed and cropped the 16:9 preview; see ChannelPanel).
        val previewWidth = (Tokens.TvDesignWidthDp *
            if (side == SideNav.GROUPS) 0.34f else 0.44f).dp
        Column(
            Modifier.width(previewWidth).fillMaxHeight().padding(start = 4.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)
                .testTag("guide_preview_column"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!Tokens.IsTv || app.tiviate.ui.theme.ThemeState.showClock) Clock(TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.Medium))
            }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).testTag("guide_preview"), contentAlignment = Alignment.Center) {
                val playback by graph.player.engine.state.collectAsStateWithLifecycle()
                VideoSlot(DisplayMode.FIT, 100, Modifier.fillMaxSize(), onBounds = { previewRect = it })
                when {
                    playback.channelKey == null -> androidx.tv.material3.Icon(
                        androidx.compose.material.icons.Icons.Rounded.PlayCircle, contentDescription = null,
                        tint = Tokens.TextSecondary, modifier = Modifier.size(56.dp),
                    )
                    playback.issue != null -> Text(t(playback.issue!!.title), modifier = Modifier.padding(16.dp), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    playback.isBuffering -> app.tiviate.ui.components.Spinner(32.dp)
                }
                if (playback.videoHeight > 0 && playback.issue == null) {
                    Text(
                        app.tiviate.ui.player.resolutionLabel(playback.videoHeight),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Tokens.Scrim, Tokens.SmallShape)
                            .padding(horizontal = 8.dp, vertical = 2.dp).testTag("guide_preview_quality"),
                        style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
            val focusedChannel = withTick(tick) { if (listView) listChannel else channelAt(state.row) }
            withTick(tick) {
                val listed = listProgrammes.getOrNull(listIndex)?.takeIf { listView }
                FocusDetails(listed?.let { FocusBlock(it.startMs, it.stopMs, it) } ?: state.focused.takeIf { !listView }, focusedChannel, now, Modifier.weight(1f))
            }
        }
    }
    if (!tvLayout && side != SideNav.GRID) {
        // Menu: one column at the far right (non-TV only; TV has the resident left menu card).
        Row(Modifier.fillMaxHeight().background(Tokens.Background)) {
            NavRail(
                onSearch = { side = SideNav.GRID; nav.push(Screen.Search) },
                onTv = { side = if (tvLayout) SideNav.GROUPS else if (side == SideNav.GROUPS) SideNav.RAIL else SideNav.GROUPS },
                onSettings = { side = SideNav.GRID; nav.push(Screen.Settings) },
                onLibrary = if (libraryCount > 0 && !kids) ({ side = SideNav.GRID; GuideLaunch.menuOnLibrary = true; nav.push(Screen.Library) }) else null,
                onRecordings = { side = SideNav.GRID; nav.push(Screen.Recordings) },
                onSports = if (settings.showSports && (hasGuide || settings.sports.sportsScores)) ({ side = SideNav.GRID; nav.push(Screen.Sports) }) else null,
                onRadar = if (settings.showRadar && hasGuide && !kids) ({ side = SideNav.GRID; nav.push(Screen.Radar) }) else null,
                onAssistant = if (!kids && settings.assistantShown) ({ side = SideNav.GRID; nav.push(Screen.Assistant) }) else null,
                playlistName = playlist?.name,
                onPlaylists = if (playlists.count { it.enabled } > 1) ({ pickingPlaylist = true }) else null,
                profileName = if (settings.profiles) activeProfile?.name ?: t("Profiles") else null,
                onProfile = { graph.askProfile.value = true },
                focusFirst = railStart,
                order = settings.menuEntries, hidden = settings.hiddenMenuEntries,
                onLeft = { if (tvLayout) side = SideNav.GROUPS else { commitBrowse(); side = SideNav.GRID } },
                onRight = { if (tvLayout) { commitBrowse(); side = SideNav.GRID } },
                expandedTag = if (!tvLayout && side == SideNav.GROUPS) "rail_tv" else null,
                expandedContent = {
                    GroupsColumn(
                        playlistName = playlist?.name,
                        playlistKind = when (playlist?.type) {
                            app.tiviate.data.db.PlaylistType.M3U_URL -> t("M3U link")
                            app.tiviate.data.db.PlaylistType.M3U_FILE -> t("Local file")
                            app.tiviate.data.db.PlaylistType.XTREAM -> t("Xtream Codes")
                            app.tiviate.data.db.PlaylistType.STALKER -> t("Stalker portal")
                            app.tiviate.data.db.PlaylistType.TVHEADEND -> t("Tvheadend")
                            null -> null
                        },
                        entries = remember(groups, playlists, playlist?.id, customGroups, settings.showAllChannels, settings.showFavoritesGroup, settings.showRecentGroup, settings.favoritesOnly, showCatchup, settings.allPlaylistsChannels, settings.playlistSections) {
                            groupEntries(groups, playlists, playlist?.id, customGroups, settings.showAllChannels, settings.showFavoritesGroup, settings.showRecentGroup, settings.favoritesOnly, showCatchup, allPlaylistsChannels = settings.allPlaylistsChannels)
                                .let { if (settings.playlistSections) groupTree(it, playlists, playlist?.id) else it }
                        },
                        selected = category,
                        onPick = { picked ->
                            browsing = null
                            side = SideNav.GRID
                            if (picked != category) {
                                vm.selectCategory(picked)
                                state.focusRow(0, emptyList())
                                scope.launch { listState.scrollToItem(0) }
                                tick++
                            }
                        },
                        onSwitch = { p -> browsing = null; side = SideNav.GRID; vm.switchPlaylist(p.id) },
                        onLeft = { commitBrowse(); side = SideNav.GRID },
                        onRight = { side = SideNav.RAIL },
                        onBrowse = { browsing = it },
                        onHold = { c -> playlist?.id?.let { sheet = SheetTarget(it, null, c) } },
                        active = side == SideNav.GROUPS,
                        embedded = true,
                    )
                },
            )
        }
    }
    }
    details?.let { ProgrammeDetailsDialog(it) { details = null } }
    upcoming?.let { (ch, p) ->
        UpcomingChoices(ch, p, onClose = { upcoming = null }, onMessage = { toast = it }) {
            upcoming = null
            // Watch now: what OK did before, the channel live, and the guide back on now.
            if (!okOn(ch, FocusBlock(p.startMs, p.stopMs, p))) { state.backToNow(System.currentTimeMillis(), rowProgrammes(state.row)); tick++ }
        }
    }
    archiveChoice?.let { (ch, p) ->
        ArchiveChoices(
            ch, p, onClose = { archiveChoice = null }, onMessage = { toast = it },
            onWatch = {
                // From the archive, fullscreen; false (no archive after all) leaves the guide as it is.
                vm.playCatchup(ch, FocusBlock(p.startMs, p.stopMs, p)).also { if (it) { archiveChoice = null; nav.back() } }
            },
            onChannelOptions = { archiveChoice = null; listSheet() },
        )
    }
    if (pickingPlaylist) {
        app.tiviate.ui.player.ChoiceDialog(
            t("Playlists"),
            playlists.filter { it.enabled }.map { p ->
                app.tiviate.ui.player.Choice(p.name, p.id == playlist?.id) {
                    pickingPlaylist = false
                    side = SideNav.GRID
                    if (p.id != playlist?.id) { browsing = null; vm.switchPlaylist(p.id) }
                }
            },
            tag = "playlist_picker", onDismiss = { pickingPlaylist = false },
        )
    }
    sheet?.let { t ->
        ChannelSheet(
            t, onClose = { sheet = null }, onDescription = state.focused?.let { b -> { details = b } }, onMessage = { toast = it },
            // Any channel's programmes as a list (GitHub issue #7).
            onProgrammes = t.channel?.let { c -> { openList(c) } },
            onStartedOver = { nav.back() }, // fullscreen, as for a programme from the archive
        )
    }
    toast?.let { app.tiviate.ui.player.Toast(it) }
}

/** OK on a show still to come (the guide, Radar): be reminded, record it (not on a kids profile), or watch the channel now. */
@Composable
internal fun UpcomingChoices(
    ch: app.tiviate.data.db.ChannelEntity, p: app.tiviate.data.db.ProgrammeEntity,
    onClose: () -> Unit, onMessage: (String) -> Unit, onWatch: () -> Unit,
) {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by graph.settings.settings.collectAsState(initial = app.tiviate.data.AppSettings())
    val kids by graph.profiles.kidsOn.collectAsState(initial = false)
    val active by remember { graph.db.recordings().observeActive() }.collectAsState(initial = emptyList())
    val now = System.currentTimeMillis()
    val reminded = app.tiviate.data.Reminders.key(ch.playlistId, ch.stableKey, p.startMs) in app.tiviate.data.Reminders.keys(settings)
    val booked = active.firstOrNull { it.playlistId == ch.playlistId && it.stableKey == ch.stableKey && it.stopMs >= p.stopMs && it.title == p.title }
    val choices = buildList {
        add(app.tiviate.ui.player.Choice(if (reminded) t("Cancel reminder") else t("Remind me"), false) {
            onClose()
            graph.appScope.launch {
                runCatching { app.tiviate.data.Reminders.toggle(context, graph.settings, ch, p.title, p.startMs) }
                    .onSuccess { set ->
                        onMessage(if (set) tf("Reminder set for %s", dayLabel(p.startMs, now) + " " + android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(p.startMs))) else t("Reminder cancelled"))
                    }
                    .onFailure { onMessage(t("Couldn't change the reminder")) }
            }
        })
        if (settings.recordingAllowed && !kids) add(app.tiviate.ui.player.Choice(if (booked != null) t("Cancel recording") else t("Record"), false) {
            onClose()
            graph.appScope.launch {
                runCatching {
                    if (booked != null) {
                        app.tiviate.data.record.Recordings.stop(context, booked.id)
                        t("Recording cancelled")
                    } else {
                        app.tiviate.data.record.Recordings.schedule(context, ch, p.title, p.startMs, p.stopMs + app.tiviate.data.record.Recordings.lateMs(settings))
                        t("Recording scheduled")
                    }
                }.onSuccess { onMessage(it) }
                    .onFailure { onMessage(t("Recording failed")) }
            }
        })
        add(app.tiviate.ui.player.Choice(t("Watch now"), false, onClick = onWatch))
    }
    app.tiviate.ui.player.ChoiceDialog(
        p.title, choices, tag = "upcoming_choices", onDismiss = onClose,
        message = dayLabel(p.startMs, now) + " · " + formatTime(p.startMs) + " – " + formatTime(p.stopMs) + " · " + ch.name,
    )
}

/**
 * Long OK on a programme the archive still has (GitHub #142): watch it from catch-up, download it to a file
 * (Recordings, as a film's download; not on a kids profile), or — where the caller offers it — the channel menu
 * long OK opened before. [onWatch] answers false when the archive turns out not to have it.
 */
@Composable
internal fun ArchiveChoices(
    ch: app.tiviate.data.db.ChannelEntity, p: app.tiviate.data.db.ProgrammeEntity,
    onClose: () -> Unit, onMessage: (String) -> Unit, onWatch: () -> Boolean,
    onChannelOptions: (() -> Unit)? = null,
) {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by graph.settings.settings.collectAsState(initial = app.tiviate.data.AppSettings())
    val kids by graph.profiles.kidsOn.collectAsState(initial = false)
    val now = System.currentTimeMillis()
    val choices = buildList {
        add(app.tiviate.ui.player.Choice(t("Watch from catch-up"), false) {
            if (!onWatch()) { onClose(); onMessage(t("Catch-up isn't available for this programme.")) }
        })
        if (settings.recordingAllowed && !kids) add(app.tiviate.ui.player.Choice(t("Download"), false) {
            onClose()
            graph.appScope.launch {
                runCatching {
                    app.tiviate.data.record.Recordings.downloadArchive(
                        context, ch, graph.playlists.get(ch.playlistId), p.title, p.startMs, p.stopMs, settings.catchupGuess,
                    )
                }.onSuccess { result ->
                    onMessage(
                        when (result) {
                            app.tiviate.data.record.Recordings.ArchiveDownload.STARTED -> tf("Downloading %s. It's in Recordings.", p.title)
                            app.tiviate.data.record.Recordings.ArchiveDownload.ALREADY -> t("This programme is already in Recordings")
                            app.tiviate.data.record.Recordings.ArchiveDownload.FAILED -> t("Recording failed")
                        },
                    )
                }.onFailure { onMessage(t("Recording failed")) }
            }
        })
        onChannelOptions?.let { add(app.tiviate.ui.player.Choice(t("Channel options"), false, onClick = it)) }
    }
    app.tiviate.ui.player.ChoiceDialog(
        p.title, choices, tag = "archive_choices", onDismiss = onClose,
        message = dayLabel(p.startMs, now) + " · " + formatTime(p.startMs) + " – " + formatTime(p.stopMs) + " · " + ch.name,
    )
}

/** Reads a value while depending on [tick], so the composable refreshes after GuideState changes. */
@Composable
private inline fun <T> withTick(@Suppress("UNUSED_PARAMETER") tick: Int, block: () -> T): T = block()

internal fun dayLabel(ms: Long, now: Long): String = when {
    DateUtils.isToday(ms) -> t("Today")
    DateUtils.isToday(ms - DateUtils.DAY_IN_MILLIS) -> t("Tomorrow")
    DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS) -> t("Yesterday")
    else -> java.text.SimpleDateFormat("EEE d MMM", app.tiviate.ui.I18n.locale).format(java.util.Date(ms))
}

@Composable
/** The description fills what room is left under the times, beside either preview size (discussion #171). */
private fun FocusDetails(block: FocusBlock?, channel: app.tiviate.data.db.ChannelEntity?, now: Long, modifier: Modifier) {
    val p = block?.programme
    val live = block != null && block.startMs <= now && now < block.stopMs
    // The card only where the details keep room beside it: with the side menu and groups open the guide is narrow,
    // and a card at full size squeezed the title and times into one letter a line.
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxHeight()) {
    val card = (block != null || channel != null) && maxWidth - maxHeight * 0.87f - 20.dp >= 240.dp
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            channel?.name?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold)) }
            // Discussion #212: no title line for a channel with no guide linked at all (it never gets one).
            if (p != null || channel?.epgRef != null) Text(p?.title ?: t("No programme information"), maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
            if (block != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${formatTime(block.startMs)} – ${formatTime(block.stopMs)}" + (p?.episode?.let { "  ·  $it" } ?: ""), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
                    if (p?.isNew == true) app.tiviate.ui.components.NewBadge()
                }
                // No room for the card: the time left as a line under the times, as before.
                if (live && !card) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProgressLine(progressOf(block.startMs, block.stopMs, now), Modifier.weight(1f))
                        Text(tf("%d min left", minutesLeft(block.stopMs, now)), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    }
                }
            }
            // Discussion #132 (dav-hofmann): as much of it as the space below holds, not four lines with room left under them.
            p?.description?.let { Text(it, modifier = Modifier.weight(1f, fill = false).testTag("guide_description"), overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize)) }
        }
        // Design 4: the time left as a ring on a card, over the programme's picture or the channel's logo.
        if (card) {
            TimeCard(p?.iconUrl, channel, block?.takeIf { live }?.let { progressOf(it.startMs, it.stopMs, now) to minutesLeft(it.stopMs, now) })
        }
    }
    }
}

/** How much of the programme has played, as a ring: a faint track and the accent part. */
@Composable
private fun TimeRing(played: Float, modifier: Modifier, stroke: androidx.compose.ui.unit.Dp) {
    val accent = Tokens.Cyan
    androidx.compose.foundation.Canvas(modifier) {
        val w = stroke.toPx()
        val topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2)
        val arc = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
        drawArc(Color.White.copy(alpha = 0.18f), 0f, 360f, false, topLeft, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
        drawArc(accent, -90f, 360f * played.coerceIn(0f, 1f), false, topLeft, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

/**
 * The card beside the details: the programme's picture (GitHub #97: whole, not cropped; GitHub #102: no taller than
 * the video beside it), else the channel's logo; on the programme airing now, a ring of how much has played and the
 * minutes left. One shape for both, so moving between channels with and without pictures doesn't shift the details.
 */
@Composable
private fun TimeCard(pictureUrl: String?, channel: app.tiviate.data.db.ChannelEntity?, left: Pair<Float, Int>?) {
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxHeight().aspectRatio(0.87f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(16.dp)).background(Tokens.Surface),
    ) {
        if (pictureUrl != null) {
            RemoteImage(pictureUrl, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().testTag("guide_programme_icon"))
        } else if (channel != null) {
            app.tiviate.ui.components.ChannelLogo(
                channel, if (left != null) 28.dp else 56.dp,
                Modifier.align(if (left != null) Alignment.TopStart else Alignment.Center).padding(10.dp),
            )
        }
        left?.let { (played, minutes) ->
            if (pictureUrl != null) {
                // On a picture: a small badge in its corner (the owner: the big ring in the middle covered the poster).
                Row(
                    Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.72f), Tokens.PillShape)
                        .padding(start = 5.dp, end = 10.dp, top = 5.dp, bottom = 5.dp).testTag("guide_time_ring"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TimeRing(played, Modifier.size(20.dp), stroke = 3.dp)
                    Text(tf("%d min", minutes), maxLines = 1, style = TextStyle(color = Tokens.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold))
                }
            } else {
                // A plain card (the channel's logo): the ring big in the middle.
                val ring = (maxHeight * 0.55f).coerceIn(44.dp, 84.dp)
                Box(Modifier.align(Alignment.Center).size(ring).testTag("guide_time_ring"), contentAlignment = Alignment.Center) {
                    TimeRing(played, Modifier.fillMaxSize(), stroke = 6.dp)
                    Text(tf("%d min", minutes), maxLines = 1, style = TextStyle(color = Tokens.Text, fontSize = (ring.value * 0.19f).sp, fontWeight = FontWeight.ExtraBold))
                }
            }
        }
    }
}

@Composable
private fun ProgrammeDetailsDialog(block: FocusBlock, onClose: () -> Unit) = ProgrammeDetailsDialog(block.programme, block.startMs, block.stopMs, onClose)

/** A programme's picture, title, times and whole description, over the screen; also the channel list's Right (GitHub #127). */
@Composable
internal fun ProgrammeDetailsDialog(p: app.tiviate.data.db.ProgrammeEntity?, startMs: Long, stopMs: Long, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    // Back closes the details, not the guide behind them.
    BackHandler { onClose() }
    Box(
        Modifier.fillMaxSize().background(Tokens.Scrim).testTag("programme_details")
            // The scrim takes the tap itself (closing, as Back does): without this it fell
            // through to the guide behind and picked or played a programme under the dialog.
            .pointerInput(onClose) { detectTapGestures { onClose() } },
        contentAlignment = if (Tokens.IsTv) Alignment.CenterEnd else Alignment.Center,
    ) {
        Column(
            (if (Tokens.IsTv) Modifier.width(560.dp).fillMaxHeight().background(Tokens.Surface).padding(28.dp)
            else Modifier.width(620.dp).background(Tokens.Surface, Tokens.Shape).padding(28.dp))
                // Arrows stay in the details; without the trap Left/Down from Close
                // landed on guide cells behind the scrim.
                .then(if (Tokens.IsTv) Modifier.tvFocusTrap() else Modifier)
                .pointerInput(Unit) { detectTapGestures { } }, // a tap on the panel itself doesn't close it
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            p?.iconUrl?.let { RemoteImage(it, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(240.dp).background(Tokens.Raised, Tokens.SmallShape)) }
            Text(p?.title ?: t("No programme information"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${formatTime(startMs)} – ${formatTime(stopMs)}", style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
                if (p?.isNew == true) app.tiviate.ui.components.NewBadge()
            }
            // Capped and scrollable: a long description used to push Close off the
            // bottom of the screen, leaving the focus on an invisible button.
            p?.description?.let {
                Text(
                    it,
                    modifier = Modifier.weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .then(if (Tokens.IsTv) Modifier.focusable() else Modifier),
                    style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize),
                )
            }
            FocusSurface(onClick = onClose, modifier = Modifier.focusRequester(first), container = Tokens.Raised) {
                Text(t("Close"), modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

/** A one-shot request from the player: open the guide on this channel's archive ("This channel", what aired last). */
/**
 * TV: where the remote was when the guide was left for a pushed screen (Settings, Search,
 * Recordings, My list…). Back from there returns to that exact place — the menu level, This
 * channel or the grid row — and only the next Back (or Left in a menu, which does the same)
 * steps up a level. Leaving the guide for the video clears it, so opening the guide afresh
 * starts on the playing channel as before.
 */
private object GuideMemory {
    var restore = false
    var side: SideNav = SideNav.GRID
    var railIndex = 1
    var listView = false
    var listChannel: app.tiviate.data.db.ChannelEntity? = null
    var listIndex = -1
    var row = 0
}

object GuideLaunch {
    var archiveOf: String? = null
    /** The guide was opened from the playing video (not by backing out of it): Back returns there. */
    var fromVideo = false

    /** Movies & Series was opened from the side menu: coming back opens the menu on it. */
    var menuOnLibrary = false

    /**
     * Flip to the main side menu, focus on TV: Left past the channel list's groups
     * (GitHub #198), Settings' first-level Left and leaf Right. Outranks the guide's
     * remembered place, so the menu really shows with TV focused.
     */
    var openMenu = false
}
