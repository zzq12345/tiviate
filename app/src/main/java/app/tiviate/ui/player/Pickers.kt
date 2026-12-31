package app.tiviate.ui.player

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import android.content.res.Configuration
import app.tiviate.ui.components.ListFocusRoom
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.tiviate.player.PlaybackEngine
import app.tiviate.player.PlaybackStats
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.tiviate.ui.t

/** [detail]: a second, smaller line (Sources: the link, its playlist and the size it played at, discussion #167). */
data class Choice(val label: String, val selected: Boolean, val detail: String? = null, val onClick: () -> Unit)

/** An on/off row under the choices, e.g. "Use this language for all channels".
 *  [onToggle] returns whether the change was accepted: a refused change (the audio track has
 *  no language to remember) must not flip the row to On while nothing was saved. */
data class ToggleChoice(val label: String, val checked: Boolean, val onToggle: (Boolean) -> Boolean)

/** A list of choices with the current one ticked, and an optional "for all channels" switch. */
@Composable
fun ChoiceDialog(
    title: String, choices: List<Choice>, toggle: ToggleChoice? = null, empty: String? = null, tag: String = "choice_dialog",
    /** A few words under the title (a warning, say). */
    message: String? = null,
    /** Phones: a tap above the sheet or dragging it down closes it (Back is the owner's, as on TV). */
    onDismiss: (() -> Unit)? = null,
    /** The row focused when none is ticked (multi-view: the first channel, past its layout rows). */
    initial: Int = 0,
    /** Something modal is over the picker (the error card): don't take the focus back until it goes. */
    focusSuspended: Boolean = false,
    /** TV only: a wider panel, thicker frame and larger type (the EPG chooser, read across the room). */
    large: Boolean = false,
    /** Back closes via [onDismiss] (Settings pickers); owners with layered Back leave this off. */
    backToDismiss: Boolean = false,
    /** TV player pickers only (the last level): Right flips to the main side menu, focus on
     *  TV, as Right from the channel panel's far-right menu does. Null everywhere else
     *  (Settings, guide, library…), where Right keeps stepping down the list. Left and
     *  Up/Down step as before either way. */
    onFlipToMainMenu: (() -> Unit)? = null,
) {
    if (backToDismiss && onDismiss != null) BackHandler(onBack = onDismiss)
    val big = large && Tokens.IsTv && app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.TV
    val first = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // TV: every row (and the toggle under them) has a handle, so the arrows can wrap round the
    // ends of this single column instead of stopping there; Left steps like Up, and Right like
    // Down — unless this is a player picker (the last level), where Right flips to the main
    // side menu instead ([onFlipToMainMenu]).
    val tvPicker = Tokens.IsTv && app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.TV
    // Stable row identity (label+detail, occurrence suffix only on repeats):
    // index keys/requesters shifted rows under the focus when choices arrived or left.
    val choiceKeys = remember(choices) {
        val seen = HashMap<String, Int>()
        choices.map { c ->
            val base = "${c.label}|${c.detail}"
            val n = seen.getOrDefault(base, 0)
            seen[base] = n + 1
            if (n == 0) base else "$base#$n"
        }
    }
    val rowFocusByKey = remember { mutableMapOf<String, FocusRequester>() }
    fun rowFocus(index: Int): FocusRequester =
        rowFocusByKey.getOrPut(choiceKeys[index]) { FocusRequester() }
    LaunchedEffect(choiceKeys) { rowFocusByKey.keys.retainAll(choiceKeys.toSet()) }
    val toggleFocus = remember { FocusRequester() }
    var focusedRow by remember { mutableIntStateOf(-1) }
    val pickerScope = rememberCoroutineScope()
    var focusJob by remember { mutableStateOf<Job?>(null) }
    fun focusRow(index: Int) {
        val total = choices.size + if (toggle != null) 1 else 0
        if (total == 0) { first.tryFocus(); return }
        val target = index.mod(total)
        focusedRow = target
        // A row already composed takes the focus at once, in press order: queueing every press
        // behind a scroll let an earlier press land after a later one (two Downs moved one row),
        // and scrolling on every step made the list jump under the highlight.
        val requester = if (target < choices.size) rowFocus(target) else toggleFocus
        if (tvPicker) {
            focusJob?.cancel()
            if (requester.tryFocus()) return
        }
        focusJob = pickerScope.launch {
            if (target < choices.size) listState.scrollToItem((target - 2).coerceAtLeast(0))
            repeat(30) { if (requester.tryFocus()) return@launch; delay(16) }
        }
    }
    val start = choices.indexOfFirst { it.selected }.takeIf { it >= 0 } ?: initial.coerceIn(0, (choices.size - 1).coerceAtLeast(0))
    // Focus once the choices are there (multi-view's channels load after the list opens, GitHub #38; an "Empty" row
    // can be there before them), with the ticked row scrolled into the list first: a row far down isn't composed.
    LaunchedEffect(choices.size, start) {
        if (tvPicker && focusSuspended) return@LaunchedEffect // recovery loop focuses us when it goes
        // Tracks/choices arriving after the viewer has already moved in the picker
        // must not yank the focus back to the ticked row. (Empty -> loaded still
        // focuses: the placeholder/toggle leaves focusedRow at -1 or the toggle.)
        if (tvPicker && choices.isNotEmpty() && focusedRow in choices.indices) return@LaunchedEffect
        // Nothing to choose: the switch takes the remote, not the screen behind the dialog (Reddit, 5 Dec 2026).
        if (choices.isEmpty()) {
            if (toggle != null || tvPicker) {
                if (tvPicker) repeat(60) { if (first.tryFocus()) return@LaunchedEffect; delay(16) } else focusSoon(first)
            }
            return@LaunchedEffect
        }
        listState.scrollToItem((start - 2).coerceAtLeast(0))
        if (tvPicker) repeat(60) { if (first.tryFocus()) return@LaunchedEffect; delay(16) } else focusSoon(first)
    }
    val body: @Composable (Modifier) -> Unit = { listModifier ->
            Text(title, style = TextStyle(color = Tokens.Text, fontSize = if (big) 28.sp else Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
            message?.let { Text(it, style = TextStyle(color = Tokens.TextSecondary, fontSize = if (big) 20.sp else Tokens.BodySize)) }
            if (choices.isEmpty() && empty != null) Text(empty, style = TextStyle(color = Tokens.TextSecondary, fontSize = if (big) 22.sp else Tokens.BodySize))
            // TV, nothing to choose and no switch (Sources with one link): a focusable placeholder
            // holds the remote here, so the arrows don't wander onto the screen behind; Back closes.
            if (tvPicker && choices.isEmpty() && toggle == null) {
                Spacer(Modifier.fillMaxWidth().height(1.dp).focusRequester(first)
                    .onFocusChanged { if (it.isFocused) focusedRow = -1 }.focusable().testTag("picker_empty_focus"))
            }
            LazyColumn(listModifier, state = listState, verticalArrangement = Arrangement.spacedBy(if (big) 10.dp else 6.dp), contentPadding = ListFocusRoom) {
                itemsIndexed(choices, key = { i, _ -> choiceKeys[i] }) { i, c ->
                    var rowFocused by remember(choiceKeys[i]) { mutableStateOf(false) }
                    // Choices arriving/leaving shift this row's index without a new
                    // focus event: keep focusedRow on the focused row.
                    androidx.compose.runtime.SideEffect { if (rowFocused) focusedRow = i }
                    ChoiceRow(
                        c.label, c.selected,
                        (if (i == start) Modifier.focusRequester(first) else Modifier)
                            .focusRequester(rowFocus(i))
                            .onFocusChanged { rowFocused = it.isFocused; if (it.isFocused) focusedRow = i }
                            .testTag("choice_${c.label}"),
                        c.onClick, c.detail, big,
                    )
                }
            }
            toggle?.let { t ->
                var checked by remember(t.checked) { mutableStateOf(t.checked) }
                var toggleFocused by remember { mutableStateOf(false) }
                androidx.compose.runtime.SideEffect { if (toggleFocused) focusedRow = choices.size }
                FocusSurface(
                    onClick = { val next = !checked; if (t.onToggle(next)) checked = next },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                        .then(if (choices.isEmpty()) Modifier.focusRequester(first) else Modifier)
                        .focusRequester(toggleFocus)
                        .onFocusChanged { toggleFocused = it.isFocused; if (it.isFocused) focusedRow = choices.size }
                        .testTag("picker_toggle"),
                    container = Tokens.Raised,
                    scale = 1.02f,
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = if (big) 20.dp else 16.dp, vertical = if (big) 14.dp else if (Tokens.IsTv) 9.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.label, modifier = Modifier.weight(1f), style = TextStyle(color = Tokens.Text, fontSize = if (big) 22.sp else Tokens.BodySize))
                        Text(if (checked) t("On") else t("Off"), style = TextStyle(color = if (checked) Tokens.Cyan else Tokens.TextSecondary, fontSize = if (big) 22.sp else Tokens.BodySize, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
    }
    if (app.tiviate.ui.components.usesBottomSheets()) {
        // Phone sheet only (#210): lighter dimming; the TV panel below keeps Tokens.ScrimSoft.
        app.tiviate.ui.components.BottomSheet(onDismiss, tag, scrim = app.tiviate.ui.components.PhoneSheetScrim) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { body(Modifier.weight(1f, fill = false)) }
        }
        return
    }
    // A slow TV's screen behind can take the focus after the dialog asked for it, leaving nothing highlighted and the
    // remote stuck (GitHub #67, the crash question over the guide): for its first seconds the dialog takes it back.
    var holdsFocus by remember { mutableStateOf(false) }
    // Back from over the picker (the main side menu, the error card): land on the row that
    // had the focus at once, not up to a recovery tick later with the arrows dead meanwhile.
    var wasSuspended by remember { mutableStateOf(false) }
    LaunchedEffect(focusSuspended) {
        if (focusSuspended) { wasSuspended = true; return@LaunchedEffect }
        if (!tvPicker || !wasSuspended) return@LaunchedEffect
        wasSuspended = false
        if (holdsFocus) return@LaunchedEffect
        val total = choices.size + if (toggle != null) 1 else 0
        if (focusedRow >= 0 && total > 0) focusRow(focusedRow.coerceAtMost(total - 1)) else first.tryFocus()
    }
    LaunchedEffect(focusSuspended, choices.size, toggle != null) {
        // TV: for as long as the picker is up — the error card over it can take the focus and
        // hand it to nothing when it goes, which used to leave the arrows dead until Back.
        var tries = 0
        while (tvPicker || tries < 20) {
            delay(250)
            tries++
            if (!holdsFocus && !focusSuspended && (choices.isNotEmpty() || toggle != null || tvPicker)) {
                // Clamp, don't wrap: if the choices shrank under the focused row,
                // focusRow's modulo would land on an unrelated row near the top.
                val total = choices.size + if (toggle != null) 1 else 0
                if (focusedRow >= 0 && total > 0) focusRow(focusedRow.coerceAtMost(total - 1)) else first.tryFocus()
            }
        }
    }
    // TV choices are a single-column menu panel at the far right.
    Box(
        Modifier.fillMaxSize().background(Tokens.ScrimSoft).testTag(tag)
            // The scrim takes the tap itself (closing where the owner allows it): without
            // this it fell through to the screen behind — a settings row toggled, or the
            // player closed the picker and the menu under it in one tap.
            .pointerInput(onDismiss) { detectTapGestures { onDismiss?.invoke() } },
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            Modifier.width(if (big) 560.dp else 440.dp).fillMaxHeight()
                .background(if (Tokens.IsTv) Tokens.PanelSlate else Tokens.Surface, if (Tokens.IsTv) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                .then(if (big) Modifier.border(4.dp, Tokens.Gold, androidx.compose.ui.graphics.RectangleShape) else Modifier)
                .padding(if (big) 32.dp else 24.dp)
                .onFocusChanged { holdsFocus = it.hasFocus }
                .onPreviewKeyEvent { e ->
                    if (!tvPicker) return@onPreviewKeyEvent false
                    // Last level: a fresh Right flips to the main side menu (focus on TV)
                    // instead of stepping down; Down still steps, Left still steps up.
                    if (e.key == Key.DirectionRight && onFlipToMainMenu != null && !focusSuspended) {
                        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) onFlipToMainMenu()
                        return@onPreviewKeyEvent true
                    }
                    val delta = when (e.key) {
                        Key.DirectionDown, Key.DirectionRight -> 1
                        Key.DirectionUp, Key.DirectionLeft -> -1
                        else -> return@onPreviewKeyEvent false
                    }
                    if (e.type == KeyEventType.KeyDown) {
                        val from = if (focusedRow >= 0) focusedRow else start
                        focusRow(from + delta)
                    }
                    true
                }
                // The arrows stay in the list (Reddit: Left took the focus out, onto the screen behind); OK and Back close it.
                .focusProperties {
                    onExit = {
                        if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Left || requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Right ||
                            requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Up || requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Down
                        ) cancelFocusChange()
                    }
                }
                .focusGroup()
                .pointerInput(Unit) { detectTapGestures { } }, // a tap on the panel itself doesn't close it
            verticalArrangement = Arrangement.spacedBy(if (big) 14.dp else 10.dp),
        ) {
            body(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit, detail: String? = null, big: Boolean = false) {
    FocusSurface(
        onClick = onClick, modifier = modifier.fillMaxWidth(), scale = 1.02f,
        focusedBorderWidth = if (big) 5.dp else Tokens.FocusBorder,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (big) 20.dp else 16.dp, vertical = if (big) 14.dp else if (Tokens.IsTv) 9.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text(label, style = TextStyle(color = Tokens.Text, fontSize = if (big) 22.sp else Tokens.BodySize))
                detail?.let { Text(it, style = TextStyle(color = Tokens.TextSecondary, fontSize = if (big) 17.sp else Tokens.CaptionSize)) }
            }
            if (selected) Text("✓", style = TextStyle(color = Tokens.Cyan, fontSize = if (big) 28.sp else Tokens.HeadingSize, fontWeight = FontWeight.Bold))
        }
    }
}

/**
 * Unbounded − / + subtitle sync control matching classic media players (VLC, MX Player, Kodi):
 * tap − or + for 100 ms steps, hold to accelerate to 500 ms with no upper/lower cap, and watch
 * the subtitles shift live. Sits at the top of fullscreen video (keeping bottom subtitles clear)
 * or in a bottom sheet on portrait phones (keeping the top video clear).
 */
@Composable
fun SubtitleSyncDialog(
    offsetMs: Int,
    onOffsetChange: (Int) -> Unit,
    toggle: ToggleChoice? = null,
    tag: String = "subtitle_sync_dialog",
    /** Something modal is over it (the error card): don't take the focus back. */
    focusSuspended: Boolean = false,
    /** TV player picker only (the last level): Right past the rightmost stop flips to the
     *  main side menu, focus on TV. Right from − still moves to + first, so the − / +
     *  adjustment keeps its arrows; Left is untouched. Null elsewhere (Settings, VOD). */
    onFlipToMainMenu: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var localOffset by remember { mutableIntStateOf(offsetMs) }
    var dirty by remember { mutableStateOf(false) }
    var lastToggled by remember { mutableStateOf(toggle?.checked) }
    // Load the real saved offset (even if it arrives asynchronously on frame 2) until the user starts nudging,
    // and re-sync when switching scope (channel/title vs global); ignore stale async echoes during rapid taps/holds.
    LaunchedEffect(offsetMs, toggle?.checked) {
        if (toggle?.checked != lastToggled) {
            lastToggled = toggle?.checked
            dirty = false
            localOffset = offsetMs
        } else if (!dirty) {
            localOffset = offsetMs
        }
    }
    val plusFocus = remember { FocusRequester() }
    val minusFocus = remember { FocusRequester() }
    val resetFocus = remember { FocusRequester() }
    val toggleFocus = remember { FocusRequester() }
    // Which stop holds (or last held) the remote: Right flips only past the rightmost one,
    // and coming back from the main side menu / error card lands here again, not always on +.
    var focusedStop by remember { mutableStateOf("plus") }
    fun stopFocus(stop: String): FocusRequester = when (stop) {
        "minus" -> minusFocus
        "reset" -> resetFocus
        "toggle" -> toggleFocus
        else -> plusFocus
    }
    var wasSuspended by remember { mutableStateOf(false) }
    LaunchedEffect(focusSuspended) {
        if (focusSuspended) { wasSuspended = true; return@LaunchedEffect }
        // Opening lands on +; returning from over the dialog lands back on the stop in use
        // (Reset may have gone with a zeroed offset: + then).
        val target = if (wasSuspended) stopFocus(focusedStop) else plusFocus
        wasSuspended = false
        repeat(60) { if (target.tryFocus()) return@LaunchedEffect; delay(16) }
        if (target !== plusFocus) focusSoon(plusFocus)
    }

    val latestOnChange by rememberUpdatedState(onOffsetChange)
    fun nudge(deltaMs: Int) {
        val next = (localOffset + deltaMs).coerceIn(-SUBTITLE_SYNC_LIMIT_MS, SUBTITLE_SYNC_LIMIT_MS)
        dirty = true
        localOffset = next
        latestOnChange(next)
    }
    fun reset() {
        dirty = true
        localOffset = 0
        latestOnChange(0)
        runCatching { plusFocus.requestFocus() }
    }

    val portraitPhone = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT &&
        app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV
    val compactLandscape = !portraitPhone && app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV

    val body: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                t("Subtitle sync"),
                modifier = Modifier.weight(1f),
                style = TextStyle(color = Tokens.Text, fontSize = if (compactLandscape) Tokens.BodySize else Tokens.HeadingSize, fontWeight = FontWeight.SemiBold),
            )
            if (localOffset != 0) {
                FocusSurface(
                    onClick = ::reset,
                    modifier = Modifier.focusRequester(resetFocus)
                        .onFocusChanged { if (it.isFocused) focusedStop = "reset" }
                        .testTag("${tag}_reset"),
                    container = Tokens.Raised,
                    shape = Tokens.PillShape,
                    scale = 1.03f,
                ) {
                    Text(
                        t("Reset"),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = if (compactLandscape) 0.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SyncStepButton(
                icon = Icons.Rounded.Remove,
                contentDescription = "−100 ms",
                tag = "${tag}_minus",
                compact = compactLandscape,
                modifier = Modifier.focusRequester(minusFocus)
                    .onFocusChanged { if (it.isFocused) focusedStop = "minus" },
                onStep = { step -> nudge(-step) },
            )
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    subtitleSyncDeltaLabel(localOffset),
                    modifier = Modifier.testTag("${tag}_value"),
                    textAlign = TextAlign.Center,
                    style = TextStyle(color = Tokens.Text, fontSize = if (compactLandscape) 20.sp else 22.sp, fontWeight = FontWeight.Bold),
                )
                Text(
                    if (localOffset == 0) t("In sync") else subtitleSyncLabel(localOffset),
                    textAlign = TextAlign.Center,
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
                )
            }
            SyncStepButton(
                icon = Icons.Rounded.Add,
                contentDescription = "+100 ms",
                tag = "${tag}_plus",
                compact = compactLandscape,
                modifier = Modifier.focusRequester(plusFocus)
                    .onFocusChanged { if (it.isFocused) focusedStop = "plus" },
                onStep = { step -> nudge(step) },
            )
        }
        toggle?.let { tg ->
            var checked by remember(tg.checked) { mutableStateOf(tg.checked) }
            FocusSurface(
                onClick = { checked = !checked; tg.onToggle(checked) },
                modifier = Modifier.fillMaxWidth().focusRequester(toggleFocus)
                    .onFocusChanged { if (it.isFocused) focusedStop = "toggle" }
                    .testTag("picker_toggle"),
                container = Tokens.Raised,
                scale = 1.02f,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (compactLandscape) 8.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tg.label, modifier = Modifier.weight(1f), style = TextStyle(color = Tokens.Text, fontSize = if (compactLandscape) Tokens.CaptionSize else Tokens.BodySize))
                    Text(
                        if (checked) t("On") else t("Off"),
                        style = TextStyle(color = if (checked) Tokens.Cyan else Tokens.TextSecondary, fontSize = if (compactLandscape) Tokens.CaptionSize else Tokens.BodySize, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }

    BackHandler(onBack = onDismiss)
    if (portraitPhone) {
        // Portrait phone: video is at the top, so dock the control at the bottom with no dimming over the video. GitHub #210
        // (trmdi): what's under the video is dimmed, as behind the other sheets.
        var ownTop by remember { mutableStateOf(0.dp) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        Box(
            Modifier.fillMaxSize().testTag(tag)
                .onGloballyPositioned { c -> ownTop = with(density) { c.positionOnScreen().y.toDp() } }
                .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(Modifier.fillMaxSize().padding(top = app.tiviate.ui.components.sheetTopIn(ownTop)).background(Tokens.ScrimSoft).testTag("${tag}_dim"))
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Tokens.Surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .border(1.dp, Tokens.Outline, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                body()
            }
        }
        return
    }

    var holdsFocus by remember { mutableStateOf(false) }
    LaunchedEffect(focusSuspended) {
        repeat(20) {
            delay(250)
            if (!holdsFocus && !focusSuspended && !stopFocus(focusedStop).tryFocus()) plusFocus.tryFocus()
        }
    }
    val tvSync = Tokens.IsTv && app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.TV
    // Fullscreen (landscape phone, tablet, TV): float compactly at top-center with no scrim so bottom subtitles stay 100% visible.
    Box(
        Modifier.fillMaxSize().testTag(tag)
            .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .padding(top = if (compactLandscape) 10.dp else Tokens.SafeMargin, start = 16.dp, end = 16.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .background(Tokens.Scrim, Tokens.Shape)
                .border(1.dp, Tokens.Outline, Tokens.Shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 16.dp, vertical = if (compactLandscape) 10.dp else 16.dp)
                .onFocusChanged { holdsFocus = it.hasFocus }
                .onPreviewKeyEvent { e ->
                    // Last level (TV player picker): Right past the rightmost stop flips to
                    // the main side menu (focus on TV). From − it still moves to + — the
                    // adjustment's own arrow — and Left is never touched here.
                    if (e.key != Key.DirectionRight || onFlipToMainMenu == null || focusSuspended || !tvSync
                    ) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                        if (focusedStop == "minus") plusFocus.tryFocus() else onFlipToMainMenu()
                    }
                    true
                }
                .focusProperties {
                    onExit = {
                        if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Left || requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Right ||
                            requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Up || requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Down
                        ) cancelFocusChange()
                    }
                }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 8.dp else 12.dp),
        ) {
            body()
        }
    }
}

/**
 * Repeatable − / + button: single tap (or OK press) steps 100 ms; holding repeats every 110 ms
 * and accelerates from 100 ms to 500 ms after 1.2 s, working smoothly on both touch and TV remote.
 */
@Composable
private fun SyncStepButton(
    icon: ImageVector,
    contentDescription: String,
    tag: String,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    onStep: (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestOnStep by rememberUpdatedState(onStep)
    var touchRepeated by remember { mutableStateOf(false) }
    var keyDown by remember { mutableStateOf(false) }
    var keyDownAt by remember { mutableLongStateOf(0L) }

    FocusSurface(
        onClick = {
            if (touchRepeated) touchRepeated = false else latestOnStep(100)
        },
        modifier = modifier
            .width(if (compact) 64.dp else 72.dp)
            .height(if (compact) 42.dp else 52.dp)
            .testTag(tag)
            .onFocusChanged { if (!it.isFocused) keyDown = false }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touchRepeated = false
                    val downAt = android.os.SystemClock.uptimeMillis()
                    val job = scope.launch {
                        delay(380)
                        touchRepeated = true
                        while (true) {
                            val held = android.os.SystemClock.uptimeMillis() - downAt
                            latestOnStep(subtitleSyncStepMs(held))
                            delay(110)
                        }
                    }
                    waitForUpOrCancellation(pass = PointerEventPass.Initial)
                    job.cancel()
                }
            }
            .onPreviewKeyEvent { e ->
                if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (e.nativeKeyEvent.repeatCount == 0) {
                            keyDown = true
                            keyDownAt = now
                            latestOnStep(100)
                        } else if (keyDown) {
                            latestOnStep(subtitleSyncStepMs(now - keyDownAt))
                        }
                        true
                    }
                    KeyEventType.KeyUp -> {
                        keyDown = false
                        true
                    }
                    else -> false
                }
            },
        container = Tokens.Raised,
        shape = Tokens.SmallShape,
        scale = 1.04f,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = Tokens.Text, modifier = Modifier.size(26.dp))
        }
    }
}

/** Live numbers about the stream, top left; refreshed once a second while shown. */
@Composable
fun StatsOverlay(engine: PlaybackEngine) {
    var stats by remember { mutableStateOf(engine.stats()) }
    LaunchedEffect(engine) {
        while (true) {
            delay(1_000)
            stats = engine.stats()
        }
    }
    Box(Modifier.fillMaxSize().padding(Tokens.SafeMargin), contentAlignment = Alignment.TopStart) {
        Column(Modifier.background(Tokens.Scrim, Tokens.Shape).padding(16.dp).testTag("stats_overlay"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            statsLines(stats).forEach { (k, v) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(k, modifier = Modifier.width(120.dp), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    // Decoder names are long: cap the value so the card stays on a TV screen.
                    Text(v, modifier = Modifier.widthIn(max = 440.dp), style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium))
                }
            }
        }
    }
}

fun statsLines(s: PlaybackStats): List<Pair<String, String>> = buildList {
    add(t("Video") to listOfNotNull(
        s.videoCodec,
        "${s.width} × ${s.height}".takeIf { s.width > 0 },
        s.frameRate?.let { "%.2f fps".format(it) },
        s.videoBitrate?.let { "%.1f Mbps".format(it / 1_000_000f) },
    ).joinToString(" · ").ifEmpty { "—" })
    s.hdrFormat?.let { add(t("HDR") to it) }
    s.colorFormat?.let { add(t("Colour") to it) }
    add(t("Audio") to listOfNotNull(
        s.audioCodec,
        when (s.audioChannels) { 0 -> null; 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${s.audioChannels} ch" },
        s.sampleRate.takeIf { it > 0 }?.let { "${it / 1000} kHz" },
    ).joinToString(" · ").ifEmpty { "—" })
    if (s.hdrFormat == null) s.hdr?.let { add(t("HDR") to it) }
    s.engine?.let { add(t("Player") to listOfNotNull(it, s.decoder).joinToString(" \u00b7 ")) }
    s.streamKind?.let { add(t("Stream") to it) }
    s.videoDecoder?.let { add(t("Video decoder") to it) }
    s.audioDecoder?.let { add(t("Audio decoder") to it) }
    s.tuneMs?.let { add(t("Channel change") to if (it < 1000) "$it ms" else "%.1f s".format(it / 1000f)) }
    add(t("Buffer") to "%.1f s".format(s.bufferedMs / 1000f))
    add(t("Dropped") to "${s.droppedFrames} frames")
    add(t("Connection") to if (s.bandwidthKbps > 0) "%.1f Mbps".format(s.bandwidthKbps / 1000f) else "—")
}
