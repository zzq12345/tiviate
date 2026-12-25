package app.tiviate.ui.player

import app.tiviate.ui.components.ListFocusRoom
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
) {
    val big = large && Tokens.IsTv && app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.TV
    val first = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // TV: every row (and the toggle under them) has a handle, so the arrows can wrap round the
    // ends of this single column instead of stopping there; Left/Right step like Up/Down.
    val tvPicker = Tokens.IsTv && app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.TV
    val rowFocus = remember(choices.size) { List(choices.size) { FocusRequester() } }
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
        val requester = if (target < choices.size) rowFocus[target] else toggleFocus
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
            // Stable row identity (label+detail, occurrence suffix only on repeats):
            // index keys shifted rows under the focus when choices arrived or left.
            val choiceKeys = remember(choices) {
                val seen = HashMap<String, Int>()
                choices.map { c ->
                    val base = "${c.label}|${c.detail}"
                    val n = seen.getOrDefault(base, 0)
                    seen[base] = n + 1
                    if (n == 0) base else "$base#$n"
                }
            }
            LazyColumn(listModifier, state = listState, verticalArrangement = Arrangement.spacedBy(if (big) 10.dp else 6.dp), contentPadding = ListFocusRoom) {
                itemsIndexed(choices, key = { i, _ -> choiceKeys[i] }) { i, c ->
                    ChoiceRow(
                        c.label, c.selected,
                        (if (i == start) Modifier.focusRequester(first) else Modifier)
                            .focusRequester(rowFocus[i])
                            .onFocusChanged { if (it.isFocused) focusedRow = i }
                            .testTag("choice_${c.label}"),
                        c.onClick, c.detail, big,
                    )
                }
            }
            toggle?.let { t ->
                var checked by remember(t.checked) { mutableStateOf(t.checked) }
                FocusSurface(
                    onClick = { val next = !checked; if (t.onToggle(next)) checked = next },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                        .then(if (choices.isEmpty()) Modifier.focusRequester(first) else Modifier)
                        .focusRequester(toggleFocus)
                        .onFocusChanged { if (it.isFocused) focusedRow = choices.size }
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
                    Text(v, style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium))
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
    add(t("Buffer") to "%.1f s".format(s.bufferedMs / 1000f))
    add(t("Dropped") to "${s.droppedFrames} frames")
    add(t("Connection") to if (s.bandwidthKbps > 0) "%.1f Mbps".format(s.bandwidthKbps / 1000f) else "—")
}
