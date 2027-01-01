package app.tiviate.ui.player
import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.LooksOne
import androidx.compose.material.icons.rounded.LooksTwo
import androidx.compose.material.icons.rounded.Looks3
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.TvOff
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.AvTimer
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.data.NowNext
import app.tiviate.data.db.ChannelEntity
import app.tiviate.player.PlaybackState
import app.tiviate.ui.FormFactor
import app.tiviate.ui.LocalFormFactor
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.rememberNow
import app.tiviate.ui.t
import app.tiviate.ui.theme.Tokens

/** One card in the options row: what it is, and its current value (e.g. "Audio" · "Hindi · Stereo"). */
data class OptionItem(val tag: String, val title: String, val value: String?, val onClick: () -> Unit)

/**
 * Fullscreen options (Down, Menu or long-press OK): what's on now, then a row of cards for the
 * picture and sound choices. Focus starts on [focusTag] — the card used last, so a picker that
 * closes hands focus back to the card that opened it.
 */
@Composable
fun OptionsPanel(
    channel: ChannelEntity?,
    info: NowNext?,
    playback: PlaybackState,
    showNumber: Boolean,
    requestInfo: (String) -> Unit,
    options: List<OptionItem>,
    focusTag: String,
    /** Shown between the channel details and the tiles (the seek bar). */
    top: @Composable () -> Unit = {},
    /** Watching a catch-up: the details show that programme, not the one on air now. */
    catchup: app.tiviate.player.PlayerController.CatchupPlay? = null,
    /** The channel's place in a group that counts from 1 (discussion #56); null shows its own number. */
    number: Int? = null,
    signal: app.tiviate.data.tvheadend.TvheadendSignal? = null,
    /** Where the row was scrolled when the panel last closed (first card, offset), so it reopens unmoved. */
    savedScroll: Pair<Int, Int>? = null,
    onLeave: (scroll: Pair<Int, Int>) -> Unit = {},
    /** A card was used (before its own action). */
    onUse: (tag: String) -> Unit = {},
    /** "Loop lists": Right on the last card goes to the first, Left on the first to the last (Reddit). */
    wrap: Boolean = false,
    /** "Show playlist and group name" (Settings): the line under the channel, also here, since phones open the options on a tap (Reddit). */
    source: String? = null,
    /** TV master switch (Settings → Remote control): off hides the bottom menu row, info and seek bar stay. */
    showBottomMenu: Boolean = true,
    /** TV bottom menu scale (Settings → Appearance): 100% is 1.5× the old compact size. */
    bottomMenuScalePercent: Int = 100,
    /** TV info box (short OK): focus starts on the one bottom row; Left/Right select in it and
     *  Up/Down cycle through the info area, the seek line and the row (never a channel change). */
    initialInfoMenu: Boolean = false,
    /** TV: a focusable seek line is in [top] right now, so Up/Down can cycle through it. */
    hasSeekBar: Boolean = false,
    /** Something modal is over the panel (the error card): don't take the focus back until it goes. */
    focusSuspended: Boolean = false,
    /** TV, first level: Left past the bottom row's first button (or in the info area) flips
     *  to the main side menu, focus on TV, as Left from the channel panel's groups does.
     *  Null (phone, other callers) keeps the row wrapping at its left end. The seek line's
     *  Left/Right always seek and never flip. */
    onFlipToMainMenu: (() -> Unit)? = null,
    /** The seek bar shows ([top]): the programme's own progress line is left out (#150). */
    seekable: Boolean = false,
) {
    val now = rememberNow()
    val focus = remember { FocusRequester() }
    // TV bottom menu: one row only — every visible button in the viewer's order, scrolling
    // sideways when more are switched on than fit. Hidden buttons (Settings → Playback →
    // Player → Menu) never appear; there is no second row and no Playback sub-menu.
    val bottomOptions = remember(options) { tvBottomMenuOptions(options) }
    val shownOptions = options
    // Requesters survive option-set changes by tag: recreating every requester
    // when a card arrives/leaves dropped the focus off the button holding it.
    val cardFocusByTag = remember { mutableMapOf<String, FocusRequester>() }
    val cardFocus = remember(options.map { it.tag }) {
        options.associate { it.tag to cardFocusByTag.getOrPut(it.tag) { FocusRequester() } }
    }
    var focusedCard by remember { mutableStateOf(-1) }
    var focusedTag by remember { mutableStateOf<String?>(null) }
    val wrapScope = rememberCoroutineScope()
    val start = shownOptions.indexOfFirst { it.tag == focusTag }.coerceAtLeast(0)
    // Back from a picker: the row as it was (only if the focused card is still in that view).
    val saved = savedScroll?.takeIf { start - it.first in 0..9 }
    val rowState = rememberLazyListState(saved?.first ?: firstCardShown(start), saved?.second ?: 0)
    val bottomState = rememberLazyListState()
    DisposableEffect(Unit) { onDispose { onLeave(rowState.firstVisibleItemIndex to rowState.firstVisibleItemScrollOffset) } }
    LaunchedEffect(channel?.epgRef) { channel?.epgRef?.let(requestInfo) }
    // The TV panel runs its own zone-aware opening/recovery focus below; these generic
    // effects racing it could land last and steal the focus from the info/seek zone
    // (or from wherever the viewer had already moved) back to the focusTag card.
    val tvPanel = Tokens.IsTv && LocalFormFactor.current == FormFactor.TV
    LaunchedEffect(Unit) { if (!tvPanel && !(Tokens.IsTv && focusSuspended)) focusSoon(focus) }
    // GitHub #82: "Back to live" removes its own card; the focus would stay on nothing and the remote do nothing.
    LaunchedEffect(cardFocus) { if (!tvPanel && focusedTag != null && focusedTag !in cardFocus && !(Tokens.IsTv && focusSuspended)) focusSoon(focus) }
    if (tvPanel) {
        // Direct index focus: every arrow press (repeats included) moves the focus at once,
        // with no focus search and no scroll animation in between, so the menu feels instant.
        var zone by remember { mutableStateOf(0) } // 0 the one menu row, 1 info area, 2 seek bar
        var bottomIndex by remember { mutableStateOf(if (initialInfoMenu) 0 else bottomOptions.indexOfFirst { it.tag == focusTag }.coerceAtLeast(0)) }
        // Remembered for this opening only: using a button clears the caller's flag, but the
        // arrows keep selecting in the row until this panel closes.
        val infoMenuMode = remember { initialInfoMenu }
        val seekFocus = remember { FocusRequester() }
        val infoFocus = remember { FocusRequester() }
        var infoFocused by remember { mutableStateOf(false) }
        val panelFocus = remember { FocusRequester() }
        var panelHasFocus by remember { mutableStateOf(false) }
        val noButtons = !showBottomMenu || bottomOptions.isEmpty()
        // Only the latest focus request may land: a retry loop from an earlier
        // arrow press must not steal the focus back after a later press moved it.
        var focusGeneration by remember { mutableIntStateOf(0) }
        fun focusSeek() {
            zone = 2
            val generation = ++focusGeneration
            if (!seekFocus.tryFocus()) wrapScope.launch {
                repeat(30) {
                    if (generation != focusGeneration) return@launch
                    if (seekFocus.tryFocus()) return@launch; kotlinx.coroutines.delay(8)
                }
            }
        }
        fun focusInfo() {
            zone = 1
            val generation = ++focusGeneration
            if (!infoFocus.tryFocus()) wrapScope.launch {
                repeat(30) {
                    if (generation != focusGeneration) return@launch
                    if (infoFocus.tryFocus()) return@launch; kotlinx.coroutines.delay(8)
                }
            }
        }
        fun focusPanel() {
            val generation = ++focusGeneration
            if (!panelFocus.tryFocus()) wrapScope.launch {
                repeat(30) {
                    if (generation != focusGeneration) return@launch
                    if (panelFocus.tryFocus()) return@launch; kotlinx.coroutines.delay(8)
                }
            }
        }
        // TV rows wrap at the right end whatever "Loop lists" says: an arrow must never stop
        // dead at the side of a menu (the phone row below keeps the setting). At the left end
        // a fresh Left flips to the main side menu instead ([onFlipToMainMenu]); wrapping
        // there stays only when no flip is wired.
        fun focusBottom(index: Int) {
            if (bottomOptions.isEmpty()) return
            val target = index.mod(bottomOptions.size)
            bottomIndex = target; zone = 0
            val generation = ++focusGeneration
            val requester = cardFocus[bottomOptions[target].tag] ?: return
            if (!requester.tryFocus()) wrapScope.launch {
                // Not composed yet (off the row's edge): jump there without animation, then focus.
                bottomState.scrollToItem((target - 2).coerceAtLeast(0))
                repeat(30) {
                    if (generation != focusGeneration) return@launch
                    if (requester.tryFocus()) return@launch; kotlinx.coroutines.delay(8)
                }
            }
        }
        // Up/Down walk the stops that are on screen, top to bottom (info, seek line, menu row)
        // and wrap at both ends, in the info box as in the full menu: they never reach the
        // player root behind the panel, so they never change channel or volume here.
        fun moveZone(delta: Int) {
            val stops = buildList {
                if (channel != null) add(1)
                if (hasSeekBar) add(2)
                if (!noButtons) add(0)
            }
            if (stops.isEmpty()) { focusPanel(); return }
            val at = stops.indexOf(zone)
            val target = if (at < 0) stops.first() else stops[(at + delta).mod(stops.size)]
            when (target) {
                1 -> focusInfo()
                2 -> focusSeek()
                else -> focusBottom(bottomIndex)
            }
        }
        // Opening focus: focusSoon() above gives up after one try (requestFocus() does not throw
        // for a target that is not laid out yet), which left the focus on the player root behind
        // this panel: no yellow circle, and no arrow ever reached the handler below. Keep trying
        // the actual card until it takes the focus; fall back to the menu row's first button.
        LaunchedEffect(Unit) {
            if (focusSuspended) return@LaunchedEffect // error card up: recovery focuses us when it goes
            if (noButtons) {
                // Bottom menu hidden (or every button hidden): the seek line (or the info area)
                // is the stop, and with neither the panel itself holds the remote for Back.
                repeat(60) {
                    when {
                        hasSeekBar -> if (seekFocus.tryFocus()) { zone = 2; return@LaunchedEffect }
                        channel != null -> if (infoFocus.tryFocus()) { zone = 1; return@LaunchedEffect }
                        else -> if (panelFocus.tryFocus()) return@LaunchedEffect
                    }
                    kotlinx.coroutines.delay(16)
                }
                return@LaunchedEffect
            }
            val initial = when {
                infoMenuMode -> bottomOptions.firstOrNull()?.tag
                bottomOptions.any { it.tag == focusTag } -> focusTag
                else -> bottomOptions.firstOrNull()?.tag
            }
            val initialAt = bottomOptions.indexOfFirst { it.tag == initial }
            if (initialAt > 0) runCatching { bottomState.scrollToItem((initialAt - 2).coerceAtLeast(0)) }
            val target = initial?.let { cardFocus[it] }
            repeat(60) {
                if (target?.tryFocus() == true) return@LaunchedEffect
                kotlinx.coroutines.delay(16)
            }
            bottomOptions.firstOrNull()?.let { cardFocus[it.tag] }?.let { first ->
                repeat(30) { if (first.tryFocus()) return@LaunchedEffect; kotlinx.coroutines.delay(16) }
            }
        }
        LaunchedEffect(hasSeekBar) {
            when {
                // The stream stopped being seekable while the line had the focus: its node is
                // gone and the focus with it — land back on a menu button (or the panel).
                !hasSeekBar && zone == 2 -> when {
                    !noButtons -> focusBottom(bottomIndex)
                    channel != null -> focusInfo()
                    else -> focusPanel()
                }
                // No buttons and the seek line just appeared: take it, unless the viewer is
                // already on the info area (Down reaches the line from there).
                hasSeekBar && noButtons && zone != 2 && zone != 1 -> focusSeek()
            }
        }
        // Focus recovery: the error card over the panel takes the focus and hands it to nothing
        // when it goes (retry worked), which left every arrow dead until Back. Take it back —
        // but never while that card (or anything modal) is still up.
        // snapshotFlow, not effect keys: keying on `zone` read it in composition, so every
        // Left/Right step recomposed the whole panel (info bar and every button).
        LaunchedEffect(hasSeekBar, showBottomMenu) {
            var wasSuspended = false
            androidx.compose.runtime.snapshotFlow { listOf(panelHasFocus, focusSuspended, zone) }.collectLatest {
                if (focusSuspended) { wasSuspended = true; return@collectLatest }
                if (panelHasFocus) { wasSuspended = false; return@collectLatest }
                // Coming back from over the panel (the main side menu, the error card): the
                // owner has said the modal is gone, so land at once instead of leaving the
                // arrows dead for the settle delay below.
                if (!wasSuspended) kotlinx.coroutines.delay(400)
                wasSuspended = false
                when {
                    zone == 1 && channel != null -> focusInfo()
                    noButtons && hasSeekBar -> focusSeek()
                    noButtons && channel != null -> focusInfo()
                    noButtons -> focusPanel()
                    zone == 2 && hasSeekBar -> focusSeek()
                    else -> focusBottom(bottomIndex)
                }
            }
        }
        // The option set changed under the panel (new requesters): put the focus back on the
        // button that had it, unless the viewer is on the seek bar.
        LaunchedEffect(cardFocus, focusSuspended) {
            val tag = focusedTag ?: return@LaunchedEffect
            if (zone == 1 || zone == 2 || focusSuspended) return@LaunchedEffect
            val requester = cardFocus[tag] ?: return@LaunchedEffect
            repeat(30) { if (requester.tryFocus()) return@LaunchedEffect; kotlinx.coroutines.delay(16) }
        }
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.82f)))
                .testTag("options_panel")
                .onFocusChanged { panelHasFocus = it.hasFocus }
                // Only when there is nothing else to focus (no buttons, no seek line): the panel
                // itself, so the remote is held here instead of on the player root behind it.
                .then(if (noButtons && !hasSeekBar) Modifier.focusRequester(panelFocus).focusable() else Modifier)
                .onPreviewKeyEvent { e ->
                    val key = e.key
                    if (key != Key.DirectionLeft && key != Key.DirectionRight && key != Key.DirectionUp && key != Key.DirectionDown) {
                        return@onPreviewKeyEvent false
                    }
                    // On the seek line Left/Right seek (SeekBar's own handler); every other
                    // arrow is answered here, so focus search never escapes to the root behind.
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent zone != 2 || key == Key.DirectionUp || key == Key.DirectionDown
                    when {
                        // First level, Left past its left edge flips to the main side menu
                        // (focus on TV): a fresh press on the bottom row's first button, or
                        // in the info area / on the buttonless panel, where Left has no
                        // selecting to do. A held Left stepping onto the first button does
                        // not flip — release and press again. The seek line (zone 2) is
                        // never here: its Left/Right keep seeking, below.
                        key == Key.DirectionLeft && onFlipToMainMenu != null && !focusSuspended &&
                            e.nativeKeyEvent.repeatCount == 0 &&
                            ((zone == 0 && !noButtons && bottomIndex == 0) || zone == 1 || (noButtons && zone != 2)) -> {
                            onFlipToMainMenu(); true
                        }
                        // Left/Right select in the one bottom row, wrapping at the right end
                        // (and at the left too when no main-menu flip is wired).
                        (key == Key.DirectionLeft || key == Key.DirectionRight) && zone == 0 && !noButtons -> {
                            focusBottom(bottomIndex + if (key == Key.DirectionRight) 1 else -1); true
                        }
                        // Left/Right on the seek line seek; if the line has just gone
                        // (hasSeekBar lagging the stream), land on the next stop instead of
                        // letting the arrow escape to the player root.
                        (key == Key.DirectionLeft || key == Key.DirectionRight) && zone == 2 && hasSeekBar -> false
                        key == Key.DirectionLeft || key == Key.DirectionRight -> {
                            if (zone == 2) moveZone(1) // stale seek stop: back to a live one
                            true // info area: Right (and Left with no flip wired) stay there
                        }
                        key == Key.DirectionUp -> { moveZone(-1); true }
                        else -> { moveZone(1); true } // DirectionDown
                    }
                },
            contentAlignment = Alignment.BottomStart,
        ) {
            val panelMaxHeight = maxHeight
            val panelMaxWidth = maxWidth
            // Dark backing behind the whole info block (channel, programme on now,
            // progress, the "Next: …" preview line and the bottom row), as the phone
            // panel and the zap banner already have: the faint full-screen fade alone
            // left the preview line washed out to invisibility over bright pictures.
            val backing = if (app.tiviate.ui.theme.ThemeState.solidInfoBar) Brush.verticalGradient(listOf(Color.Black, Color.Black))
                else Brush.verticalGradient(0f to Color.Transparent, 0.18f to Tokens.InfoScrim, 1f to Tokens.InfoScrim)
            Column(
                Modifier.fillMaxWidth().background(backing)
                    .padding(start = Tokens.SafeMargin, end = Tokens.SafeMargin, top = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Bottom menu scale (Settings → Appearance → Info bar → Bottom menu size):
                // 100% is 1.5× the old compact size; the setting still steps 50–100% and
                // the label type follows it directly (about 16 sp at 100%).
                val menuScale = bottomMenuScalePercent.coerceIn(50, 100) / 100f * 1.5f
                val menuGap = 4.dp * menuScale
                // Readable type first: buttons are as wide as their label needs at the
                // chosen size and the row scrolls sideways. The old fit-to-width shrink
                // squeezed nine equal buttons into the screen and shrank long labels
                // (e.g. the live-translation language) to ~8 sp, unreadable from the sofa.
                val contentScale = menuScale * app.tiviate.ui.theme.ThemeState.fontSizeScale
                val menuRowHeight = (panelMaxHeight * 0.10f).coerceIn(38.dp, 50.dp) * (contentScale / 1.5f).coerceAtLeast(0.8f)
                channel?.let {
                    // The info area is a stop of its own: Up from the row (or the seek line)
                    // lands here, Down walks back; the frame shows where the remote is.
                    Box(
                        Modifier.fillMaxWidth().focusRequester(infoFocus)
                            .onFocusChanged { infoFocused = it.isFocused; if (it.isFocused) zone = 1 }
                            // OK here goes to the menu row (or the seek line when there are no
                            // buttons): the info area is a focus stop, and an OK that did
                            // nothing on it read as a dead button.
                            .onPreviewKeyEvent { e ->
                                if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) false
                                else {
                                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                                        when {
                                            !noButtons -> focusBottom(bottomIndex)
                                            hasSeekBar -> focusSeek()
                                            else -> Unit
                                        }
                                    }
                                    true
                                }
                            }
                            .focusable()
                            .border(2.dp, if (infoFocused) Tokens.Selector else Color.Transparent, Tokens.SmallShape)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("options_info"),
                    ) { ChannelInfo(it, info, playback, showNumber, now, source = source, catchup = catchup, number = number, signal = signal, seekable = seekable) }
                }
                Box(
                    Modifier.focusRequester(seekFocus).focusGroup()
                        .onFocusChanged { if (it.hasFocus) zone = 2 }
                        // A tap/drag on the seek line also lands the remote there (seen
                        // first, never consumed, so the line's own tap/drag still seeks):
                        // otherwise Left/Right kept selecting in the bottom row.
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    if (zone != 2 && e.changes.any { it.pressed }) focusSeek()
                                }
                            }
                        },
                ) { top() }
                // The one bottom row: every visible button, scrolling sideways when more
                // are switched on than fit. A compact icon and label, focused in a circle.
                if (showBottomMenu) LazyRow(
                    state = bottomState,
                    horizontalArrangement = Arrangement.spacedBy(menuGap),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                    modifier = Modifier.fillMaxWidth().testTag("options_bottom_row"),
                ) {
                    itemsIndexed(bottomOptions, key = { _, o -> o.tag }) { i, o ->
                        // Highlight state lives in the button itself: reading a panel-wide
                        // focusedTag here recomposed every button on each Left/Right step.
                        var focused by remember(o.tag) { mutableStateOf(false) }
                        // Options arriving/leaving shift this button's index without a
                        // new focus event: keep bottomIndex on the focused button, or
                        // the next Left/Right steps from the stale index.
                        androidx.compose.runtime.SideEffect {
                            if (focused) { bottomIndex = i; focusedCard = i; focusedTag = o.tag }
                        }
                        FocusSurface(
                            onClick = { onUse(o.tag); o.onClick() },
                            modifier = (if (o.tag == focusTag || (bottomOptions.none { it.tag == focusTag } && i == 0)) Modifier.focusRequester(focus) else Modifier)
                                .focusRequester(cardFocus.getValue(o.tag))
                                .onFocusChanged { focused = it.isFocused; if (it.isFocused) { focusedCard = i; focusedTag = o.tag; bottomIndex = i; zone = 0 } }
                                .width(bottomButtonWidth(tvBottomLabel(o), contentScale)).height(menuRowHeight).testTag(o.tag),
                            container = Color.Transparent,
                            focusedContainer = Color.Transparent,
                            focusedBorderColor = Color.Transparent,
                            shape = Tokens.SmallShape,
                            scale = 1f,
                        ) {
                            TvCompactOptionContent(
                                icon = optionIcon(o.tag),
                                label = tvBottomLabel(o),
                                focused = focused,
                                compact = false,
                                scale = contentScale,
                            )
                        }
                    }
                }
            }
        }
        return
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color.Transparent, 1f to Tokens.Scrim))
            .testTag("options_panel"),
        contentAlignment = Alignment.BottomStart,
    ) {
        // Discussion #183 (puxxi2003): the info above the cards sat on the clear part of the fade, unreadable over bright
        // pictures. It gets the info bar's own backing (its transparency setting, or solid black), as the banner has.
        val backing = if (app.tiviate.ui.theme.ThemeState.solidInfoBar) Brush.verticalGradient(listOf(Color.Black, Color.Black))
            else Brush.verticalGradient(0f to Color.Transparent, 0.12f to Tokens.InfoScrim, 1f to Tokens.InfoScrim)
        Column(Modifier.fillMaxWidth().background(backing).padding(start = Tokens.SafeMargin, end = Tokens.SafeMargin, top = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            channel?.let { ChannelInfo(it, info, playback, showNumber, now, source = source, catchup = catchup, number = number, signal = signal, seekable = seekable) }
            top()
            // Tiles are sized so a whole number fits the width: no tile is cut at the screen edge.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = 8.dp
            // GitHub #211: on a phone with a large display size ten cards left "Slee…", "Scre…": fewer, wider ones then
            // (the row scrolls). A TV row keeps its ten (about 80 dp each).
            val perRow = ((maxWidth + gap) / (72.dp + gap)).toInt().coerceIn(4, 10)
            val tileWidth = (maxWidth - gap * (perRow - 1) - 12.dp) / perRow
            // GitHub #155 (car screen): a tap that moved a little scrolled the row instead of opening the tile, as the
            // tile then left the finger. While touched, the row needs three times the usual movement to count as a swipe.
            val config = androidx.compose.ui.platform.LocalViewConfiguration.current
            val touch = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Touch
            val steadyTaps = remember(config, touch) { if (touch) SteadyTapConfiguration(config) else config }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides steadyTaps) {
            LazyRow(
                state = rowState,
                horizontalArrangement = Arrangement.spacedBy(gap),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                    val last = options.lastIndex
                    val target = when {
                        !wrap || last < 1 || e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount != 0 -> null
                        e.key == Key.DirectionRight && focusedCard == last -> 0
                        e.key == Key.DirectionLeft && focusedCard == 0 -> last
                        else -> null
                    } ?: return@onPreviewKeyEvent false
                    wrapScope.launch {
                        rowState.scrollToItem(target)
                        repeat(20) { if (runCatching { cardFocus.getValue(options[target].tag).requestFocus() }.isSuccess) return@launch; kotlinx.coroutines.delay(16) }
                    }
                    true
                },
            ) {
                itemsIndexed(options, key = { _, o -> o.tag }) { i, o ->
                    FocusSurface(
                        onClick = { onUse(o.tag); o.onClick() },
                        modifier = (if (o.tag == options[start].tag) Modifier.focusRequester(focus) else Modifier).focusRequester(cardFocus.getValue(o.tag))
                            .onFocusChanged { if (it.isFocused) { focusedCard = i; focusedTag = o.tag } }
                            .width(tileWidth).height(76.dp).testTag(o.tag),
                        container = Tokens.Raised.copy(alpha = 0.85f),
                        shape = Tokens.SmallShape,
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                        ) {
                            Icon(optionIcon(o.tag), contentDescription = null, tint = Tokens.Text, modifier = Modifier.size(22.dp))
                            androidx.compose.foundation.text.BasicText(
                                o.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = Tokens.CaptionSize * 1.1f),
                                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = Tokens.CaptionSize, stepSize = 0.5.sp),
                            )
                            o.value?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = TextStyle(color = Tokens.TextSecondary, fontSize = 11.sp)) }
                        }
                    }
                }
            }
            }
            }
        }
    }
}

internal fun bottomLabelWeight(label: String): Float = label.sumOf { ch ->
    when {
        ch == ' ' -> 0.35
        ch.code > 0x2E7F -> 1.0 // CJK glyphs are full-width
        else -> 0.58
    }
}.toFloat().coerceAtLeast(1f)

/** Width a bottom-row button needs for [label] at [scale]: icon circle + gap + full label + padding. */
internal fun bottomButtonWidth(label: String, scale: Float): androidx.compose.ui.unit.Dp =
    (22f * scale + 4f + bottomLabelWeight(label) * 10.7f * scale * 1.04f + 14f).dp

/** Compact TV menu item: icon beside one label line. [scale] 1.5 = the 100% size, 1 = the old compact size. */
@Composable
private fun TvCompactOptionContent(icon: ImageVector, label: String, focused: Boolean, compact: Boolean, scale: Float = 1.5f) {
    // Auto-fit: the label must show in full, never ellipsised. The icon circle
    // yields width first, then the type shrinks to the space left (accounting
    // for the TV font scale, which multiplies every sp).
    BoxWithConstraints(
        Modifier.fillMaxSize().background(if (focused) Tokens.Selector else Color.Transparent, Tokens.SmallShape).padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(0.5f)
        val circle = minOf((if (compact) 20.dp else 22.dp) * scale, maxWidth * 0.30f)
        val textAvail = (maxWidth - circle - 10.dp).value.coerceAtLeast(12f)
        val weighted = bottomLabelWeight(label)
        val baseFont = (if (compact) 11f else 10.7f) * scale // ~16 sp at the 100% menu size
        val fittedFont = minOf(baseFont, textAvail / weighted / fontScale * 0.96f).coerceAtLeast(7f)
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(circle)
                    .background(if (focused) Tokens.Selector else Color.Transparent, androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (focused) Color.Black else Tokens.Text,
                    modifier = Modifier.size(circle * 0.59f),
                )
            }
            Text(
                label,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                style = TextStyle(
                    color = if (focused) Color.Black else Tokens.Text,
                    fontSize = fittedFont.sp,
                    fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
                ),
            )
        }
    }
}

/** [base] with three times its touch slop: a shaky tap stays a tap (GitHub #155). */
internal class SteadyTapConfiguration(private val base: androidx.compose.ui.platform.ViewConfiguration) : androidx.compose.ui.platform.ViewConfiguration by base {
    override val touchSlop: Float get() = base.touchSlop * 3
}

/** The first card in view when the options open: the row's start while the focused card is still on screen there (GitHub #48). */
// Ten cards fit the row: up to the eighth, the start stays in view with a card to spare after the focused one.
internal fun firstCardShown(focused: Int): Int = if (focused < 8) 0 else focused - 2

/** The icon for an options tile, by its tag. */
fun optionIcon(tag: String): ImageVector = when (tag) {
    "option_channels" -> Icons.Rounded.ViewList
    "option_guide", "option_programme_guide" -> Icons.Rounded.CalendarMonth
    "option_exit_fullscreen" -> Icons.Rounded.FullscreenExit
    "option_exit" -> Icons.AutoMirrored.Rounded.ExitToApp
    "option_library", "option_movies" -> Icons.Rounded.Movie
    "option_series" -> Icons.Rounded.Tv
    "option_my_list" -> Icons.Rounded.Bookmark
    "option_history" -> Icons.Rounded.History
    "option_recordings" -> Icons.Rounded.VideoLibrary
    "option_archive" -> Icons.Rounded.History // the guide's ↺ (GitHub #16)
    "option_start_over" -> Icons.Rounded.Replay
    "option_playpause" -> Icons.Rounded.Pause
    "option_live" -> Icons.Rounded.LiveTv
    "option_reload" -> Icons.Rounded.Refresh
    // Report 394: Last channel and the Recent cards all had one icon; now each is told apart at a glance.
    "option_previous" -> Icons.Rounded.SwapHoriz
    "option_recent" -> Icons.Rounded.SkipPrevious
    "option_recent_1" -> Icons.Rounded.LooksOne
    "option_recent_2" -> Icons.Rounded.LooksTwo
    "option_recent_3" -> Icons.Rounded.Looks3
    "option_clear_recent" -> Icons.Rounded.DeleteSweep
    "option_audio" -> Icons.Rounded.Audiotrack
    "option_speed" -> Icons.Rounded.Speed
    "option_subtitles" -> if (Tokens.IsTv) Icons.Rounded.ClosedCaption else Icons.Rounded.Subtitles
    "option_subtitle_sync" -> Icons.Rounded.Timer
    "option_audio_sync" -> Icons.Rounded.AvTimer
    "option_pip" -> Icons.Rounded.PictureInPictureAlt
    "option_display" -> Icons.Rounded.AspectRatio
    "option_zoom" -> Icons.Rounded.ZoomIn
    "option_quality" -> Icons.Rounded.HighQuality
    "option_stats" -> Icons.Rounded.QueryStats
    "option_sleep" -> Icons.Rounded.Bedtime
    "option_screen_off" -> Icons.Rounded.TvOff
    "option_record" -> Icons.Rounded.FiberManualRecord
    "option_multiview" -> Icons.Rounded.GridView
    "option_favorite" -> Icons.Rounded.Star
    "option_external" -> Icons.Rounded.OpenInNew
    "option_channel" -> Icons.Rounded.Tune
    "option_search" -> Icons.Rounded.Search
    "option_live_translation" -> Icons.Rounded.Translate
    "option_live_language" -> Icons.Rounded.Language
    "option_subtitle_font" -> Icons.Rounded.FormatSize
    "option_settings" -> Icons.Rounded.Settings
    else -> Icons.Rounded.MoreHoriz
}

/**
 * The TV bottom menu: every visible option, already in the viewer's saved order
 * (Settings → Appearance → Button hide switches), in the one bottom row. Hidden buttons are
 * filtered out by the caller and never appear; there is no second row to spill into.
 */
internal fun tvBottomMenuOptions(options: List<OptionItem>): List<OptionItem> = options

/** What a bottom-row button says under its icon: its current value, as in the screenshot. */
internal fun tvBottomLabel(option: OptionItem): String = when (option.tag) {
    "option_channels" -> t("Channel list")
    "option_quality" -> option.value ?: t("Video track")
    "option_audio" -> option.value
        ?.replace("Mono", t("Mono audio"))?.replace("Stereo", t("Stereo audio"))
        ?: option.title
    "option_subtitles" -> option.value ?: t("Off")
    // "Fit" is the normal, undistorted picture.
    "option_display" -> if (option.value == t("Fit")) t("Normal") else option.value ?: t("Display mode")
    // State visible in the row itself: "Live translation On" / "Live translation Off".
    "option_live_translation" -> option.title + " " + (option.value ?: t("Off"))
    "option_live_language" -> option.title + " " + (option.value ?: "").substringBefore("（").substringBefore("(").trim()
    "option_subtitle_font" -> option.title
    "option_programme_guide" -> t("Programme guide")
    "option_guide" -> t("Guide")
    else -> option.title
}
