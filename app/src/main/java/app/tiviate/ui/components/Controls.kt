package app.tiviate.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.tv.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.ui.theme.Tokens
import app.tiviate.ui.t

/**
 * Remote-friendly text input using the TV "click to edit" pattern: the field is an ordinary focusable
 * row (so the D-pad moves freely between fields), OK starts editing and opens the keyboard, and the
 * keyboard's Next/Done key returns to D-pad navigation on the following field.
 */
@Composable
fun TvTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
    hint: String = "",
    keyboardType: KeyboardType = KeyboardType.Uri,
    password: Boolean = false,
    /** The keyboard's action key; Search fires [onSearch] instead of moving the focus down. */
    imeAction: ImeAction = ImeAction.Next,
    onSearch: (() -> Unit)? = null,
    /** Touch devices only: a clear button while the field has text. */
    clearable: Boolean = false,
    /** Search's bar: a taller pill with bigger text and [leadingIcon] at its start. */
    pill: Boolean = false,
    leadingIcon: ImageVector? = null,
    /** Room kept free at the end, for a button laid over the field (Search's microphone). */
    endRoom: androidx.compose.ui.unit.Dp = 0.dp,
    /** Work running for what was typed (a search): a spinner in place of [leadingIcon]. */
    busy: Boolean = false,
) {
    @Composable
    fun Lead(start: androidx.compose.ui.unit.Dp) {
        val m = Modifier.padding(start = start).size(22.dp)
        if (busy && app.tiviate.ui.theme.ThemeState.loadingSpinner) Spinner(22.dp, m.then(if (tag != null) Modifier.testTag("${tag}_busy") else Modifier))
        else leadingIcon?.let { Icon(it, contentDescription = null, tint = Tokens.TextSecondary, modifier = m) }
    }
    val focusManager = LocalFocusManager.current
    val shape = if (pill) Tokens.PillShape else Tokens.SmallShape
    val textSize = if (pill) 17.sp else Tokens.BodySize
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Phones and tablets: a tap goes straight into the field (the TV "OK to edit" step swallowed taps).
    val touch = app.tiviate.ui.LocalFormFactor.current != app.tiviate.ui.FormFactor.TV
    // The TV build on a phone: the form stays the TV one, but once a finger has touched the
    // screen the field offers the phone's Paste (and Clear) buttons beside it — pasting a
    // playlist address is how it gets in, and the TV row had no way to paste at all.
    val touchInput = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Touch
    var editing by remember { mutableStateOf(false) }
    var rowFocused by remember { mutableStateOf(false) }
    val input = remember { FocusRequester() }
    // The field's own row (TV): where focus lands when leaving the editor finds nothing that way.
    val row = remember { FocusRequester() }
    val closeKeyboard = { keyboard?.hide(); Unit }
    // Leave the editor that way; with nothing there (the first/last field, a trapped panel edge) the
    // move fails and focus would stay on the input, which stops being focusable once editing ends,
    // leaving nothing focused at all. Fall back to the field's row instead.
    val leave = { direction: FocusDirection ->
        editing = false
        closeKeyboard()
        // On touch the row requester is unattached, so this reports the move as it did before.
        focusManager.moveFocus(direction) || runCatching { row.requestFocus() }.getOrDefault(false)
    }
    val finish = { leave(FocusDirection.Down); Unit }
    LaunchedEffect(editing) {
        if (editing) {
            keyboard?.show()
            // requestFocus() reports failure in its return value, not by throwing: one try
            // could miss before the field was laid out, and the keyboard then typed nowhere.
            repeat(60) {
                if (runCatching { input.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                kotlinx.coroutines.delay(16)
            }
        }
    }
    // While editing, Left moves the cursor; the settings panel must not take it as "back a level".
    val leftGuard = LocalSettingsLeftGuard.current
    androidx.compose.runtime.DisposableEffect(editing, leftGuard) {
        if (editing) leftGuard?.let { it.value++ }
        onDispose { if (editing) leftGuard?.let { it.value-- } }
    }

    val field = @Composable { fieldModifier: Modifier ->
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = Tokens.Text, fontSize = textSize),
                cursorBrush = SolidColor(Tokens.Cyan),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else keyboardType,
                    imeAction = if (onSearch != null) ImeAction.Search else imeAction,
                    autoCorrectEnabled = false,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { finish() },
                    onDone = { finish() },
                    // Back on the row first (the input stops being focusable), then the search may move focus itself.
                    onSearch = { closeKeyboard(); editing = false; runCatching { row.requestFocus() }; onSearch?.invoke() },
                ),
                modifier = fieldModifier
                    .focusRequester(input)
                    .focusProperties { canFocus = editing || touch }
                    .onFocusChanged { rowFocused = it.isFocused; if (!it.isFocused && editing) { editing = false; closeKeyboard() } }
                    .then(if (tag != null) Modifier.testTag("${tag}_input") else Modifier)
                    // While editing without the keyboard shown, Up/Down still leave the field.
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> leave(FocusDirection.Down)
                            Key.DirectionUp -> leave(FocusDirection.Up)
                            else -> false
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = if (pill) 16.dp else 12.dp),
                decorationBox = { inner ->
                    if (value.isEmpty() && hint.isNotEmpty()) Text(hint, maxLines = 1, style = TextStyle(color = Tokens.TextSecondary, fontSize = textSize))
                    inner()
                },
            )
    }

    // On TV the caller's modifier goes on this column: a Row weight passed in (Search) worked vertically on the field
    // inside and stretched it over the screen, hiding the results (GitHub #52, 0.8.0). Touch puts it on the field below.
    Column((if (touch) Modifier else modifier).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label.isNotEmpty()) Text(label, style = TextStyle(color = Tokens.TextSecondary, fontSize = if (Tokens.IsTv) 11.5.sp else Tokens.CaptionSize, fontWeight = FontWeight.Medium))
        if (touch) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
            val edge = if (rowFocused) Tokens.Cyan else Tokens.TextSecondary.copy(alpha = 0.45f)
            Row(
                Modifier.fillMaxWidth()
                    .background(if (pill) Tokens.Surface else Tokens.Raised, shape)
                    .border(1.dp, edge, shape)
                    .then(if (tag != null) Modifier.testTag(tag) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // A fixed height and the caller modifier on the field itself: a RowScope weight passed in
                // would be honored by this Column on the wrong axis and stretch the row over half the
                // screen (measured on a phone), pushing the text under whatever comes next.
                // At least 52 dp: a large system font still fits (review of PR #64).
                Lead(18.dp)
                Box(Modifier.weight(1f).heightIn(min = if (Tokens.IsTv) 44.dp else 52.dp), contentAlignment = Alignment.CenterStart) {
                    field(Modifier.fillMaxWidth().then(modifier))
                }
                if (endRoom > 0.dp) Spacer(Modifier.width(endRoom))
                // Clear: wipes the field at once (typing and deleting work, but a hidden caret made it look stuck).
                if (clearable && value.isNotEmpty()) Box(
                    Modifier.size(48.dp)
                        .focusProperties { canFocus = false }
                        .clickable(onClickLabel = t("Clear")) { onValueChange("") }
                        .then(if (tag != null) Modifier.testTag("${tag}_clear") else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = t("Clear"), tint = Tokens.TextSecondary, modifier = Modifier.size(22.dp))
                }
                // Paste replaces the field with the copied text (links and logins are usually copied whole).
                Box(
                    Modifier.size(48.dp)
                        .focusProperties { canFocus = false }
                        .clickable(onClickLabel = t("Paste")) {
                            val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!clip.isNullOrEmpty()) {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.VirtualKey)
                                onValueChange(if (password) clip else clip.trim())
                            } else {
                                android.widget.Toast.makeText(context, t("Nothing to paste"), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        .then(if (tag != null) Modifier.testTag("${tag}_paste") else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = t("Paste"), tint = Tokens.TextSecondary, modifier = Modifier.size(22.dp))
                }
            }
        } else {
            FocusSurface(
                onClick = { editing = true },
                modifier = Modifier.fillMaxWidth().focusRequester(row).then(if (tag != null) Modifier.testTag(tag) else Modifier),
                shape = shape,
                scale = 1f,
                // Raised, as on phones: in a dialog (Surface on Surface) an empty field didn't show at all. Search's pill
                // stands on the screen's own background, so the Surface colour shows there.
                container = if (pill) Tokens.Surface else Tokens.Raised,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Lead(20.dp)
                    // An air mouse clicks the text itself, which takes no focus until editing: the click went nowhere (TOX3
                    // report #70). Seen first and left for the field, it starts editing as OK does.
                    Box(Modifier.weight(1f)) {
                        field(
                            Modifier.fillMaxWidth().pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    if (waitForUpOrCancellation(PointerEventPass.Initial) != null) editing = true
                                }
                            },
                        )
                    }
                    if (endRoom > 0.dp) Spacer(Modifier.width(endRoom))
                    if (touchInput) {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
                        if (clearable && value.isNotEmpty()) Box(
                            Modifier.size(48.dp)
                                .focusProperties { canFocus = false }
                                .clickable(onClickLabel = t("Clear")) { onValueChange("") }
                                .then(if (tag != null) Modifier.testTag("${tag}_clear") else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = t("Clear"), tint = Tokens.TextSecondary, modifier = Modifier.size(22.dp))
                        }
                        Box(
                            Modifier.size(48.dp)
                                .focusProperties { canFocus = false }
                                .clickable(onClickLabel = t("Paste")) {
                                    val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                                        ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                                    if (!clip.isNullOrEmpty()) {
                                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.VirtualKey)
                                        onValueChange(if (password) clip else clip.trim())
                                    } else {
                                        android.widget.Toast.makeText(context, t("Nothing to paste"), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .then(if (tag != null) Modifier.testTag("${tag}_paste") else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = t("Paste"), tint = Tokens.TextSecondary, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    tag: String? = null,
    icon: ImageVector? = null,
    danger: Boolean = false,
) {
    val fg = when {
        primary -> Tokens.Background
        danger -> Tokens.Danger
        else -> Tokens.Text
    }
    FocusSurface(
        onClick = onClick,
        modifier = modifier.then(if (tag != null) Modifier.testTag(tag) else Modifier),
        shape = Tokens.PillShape,
        container = if (primary) Tokens.Cyan else Tokens.Raised,
        focusedContainer = when {
            primary -> Tokens.Text
            danger -> Tokens.Danger.copy(alpha = 0.3f).compositeOver(Tokens.Raised)
            else -> Tokens.Focused
        },
    ) {
        Row(
            // Centred: a button stretched to the full width (a phone's Play) keeps its words in the middle.
            Modifier.align(Alignment.Center).padding(horizontal = if (icon != null) 16.dp else 20.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon?.let { Icon(it, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp)) }
            Text(text, maxLines = 1, style = TextStyle(color = fg, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        }
    }
}

/** A small rounded info chip: an icon and a short text (channels, last update, account state). */
@Composable
fun InfoChip(icon: ImageVector, text: String, tint: Color = Tokens.TextSecondary) {
    Row(
        Modifier.background(Tokens.Raised, Tokens.PillShape).padding(horizontal = if (Tokens.IsTv) 8.dp else 12.dp, vertical = if (Tokens.IsTv) 3.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(if (Tokens.IsTv) 12.dp else 16.dp))
        Text(text, maxLines = 1, style = TextStyle(color = if (tint == Tokens.TextSecondary) Tokens.Text else tint, fontSize = if (Tokens.IsTv) 10.sp else Tokens.CaptionSize, fontWeight = FontWeight.Medium))
    }
}

/**
 * Where Left goes from a settings row: the open section in the TV settings' list (GitHub #105, Denio-7: Left from the
 * TV guide's rows went to the "Add a guide link" field further down, which starts a little further left than the rows,
 * and Left inside a field only moves its cursor). Null elsewhere, and inside dialogs: Left searches as usual.
 */
val LocalRowLeft = androidx.compose.runtime.compositionLocalOf<FocusRequester?> { null }

/**
 * TV settings: how many things on screen currently keep Left for themselves (an entered folded
 * group, a text field being edited). While it is above zero, the section panel does not take
 * Left as "back to the first level"; the inner level handles it instead.
 */
val LocalSettingsLeftGuard = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.MutableState<Int>?> { null }

/** [LocalRowLeft] as this row's Left, when there is one. */
fun Modifier.leftTo(row: FocusRequester?): Modifier =
    if (row == null || !Tokens.IsTv) this else focusProperties { left = row }

/**
 * TV menus: the last row the remote operated on, by test tag. Leaving a settings section for a
 * sub-screen (Menu buttons, Remote buttons, Manage groups…) and pressing Back once lands back on
 * that exact row — the last operation — and only the next Back (or Left, which does the same)
 * steps up a menu level. Cleared when focus returns to the first level, so a fresh entry into
 * Settings starts at the first level as before. Phones never record or restore.
 */
object TvMenuFocus {
    var lastTag: String? = null
    private val requesters = mutableMapOf<String, FocusRequester>()

    fun requester(tag: String): FocusRequester = requesters.getOrPut(tag) { FocusRequester() }

    /** Put the focus back on the last operated row; false when there is none or it is not composed. */
    fun focusLast(): Boolean =
        lastTag?.let { runCatching { requesters[it]?.requestFocus() }.getOrDefault(false) } ?: false
}

/** Marks a TV menu row as the last operation while it holds focus, and makes it restorable by tag. */
fun Modifier.tvMenuRow(tag: String?): Modifier =
    if (tag == null || !Tokens.IsTv) this
    else focusRequester(TvMenuFocus.requester(tag))
        .onFocusChanged { if (it.isFocused) TvMenuFocus.lastTag = tag }

/**
 * TV menu panels (a settings section, a dialog, the options sheet): directional focus stays inside
 * the panel instead of escaping to the screen behind it, where the highlight is invisible and the
 * arrows move things the viewer cannot see. [onLeftExit], when given, is the one way out: Left at
 * the panel's left edge goes back a level, as Back does. Phones are untouched.
 */
fun Modifier.tvFocusTrap(onLeftExit: (() -> Unit)? = null): Modifier =
    if (!Tokens.IsTv) this
    else focusProperties {
        onExit = {
            cancelFocusChange()
            if (requestedFocusDirection == FocusDirection.Left) onLeftExit?.invoke()
        }
    }.focusGroup()

/**
 * TV settings, one menu level's rows in layout order (top to bottom, then left to right for
 * controls sharing a line: a stepper's − and +, a guide field and its Add button, flow-row
 * chips). Up/Down walk this chain row by row and wrap at the ends, instead of relying on
 * geometric focus search inside the submenu panels: on the box Down did nothing inside an
 * entered group (Appearance → Groups list's first toggle, Playback → Decoder's radio rows,
 * every group alike), while the same rows' Left/Right/OK and the levels above moved fine.
 * Walking an explicit chain cannot be cancelled by a panel boundary or skip a row. Every
 * [FocusSurface] composed under a chain registers itself (see [rememberTvRowChainEntry]);
 * headings, captions and info lines never register,
 * so they are stepped over. Phones never provide a chain and are untouched.
 */
class TvRowChain {
    class Entry(val requester: FocusRequester) {
        var isFocused = false
        var hasFocus = false
        // Layout position, refreshed on every placement (scrolling included): sorting by it at
        // move time keeps rows that appear in the middle (a field and its Save button, load
        // choices, an extra toggle) in their visual place, not at the end of the chain.
        var x = Float.MAX_VALUE
        var y = Float.MAX_VALUE
    }

    private val rows = mutableListOf<Entry>()

    fun register(entry: Entry) {
        if (entry !in rows) rows += entry
    }

    fun unregister(entry: Entry) {
        rows -= entry
    }

    /** True while one of this level's rows holds the focus. */
    fun hasFocus(): Boolean = rows.any { it.isFocused || it.hasFocus }

    /**
     * Focus this level's topmost row; false when it is not laid out / not focusable yet.
     * Entering a submenu retries this until it takes: a single requestFocus() that returns
     * false (the preview's not-focusable trap still up, rows not laid out on a slow box)
     * used to be read as success, so Right on a playlist did nothing at all.
     */
    fun focusFirst(): Boolean {
        if (rows.isEmpty()) return false
        // Skip rows that refuse focus (a preview trap still up, a disabled row): giving up
        // on the first one left the level with nothing focused and the arrows dead.
        return rows.sortedWith(compareBy<Entry> { it.y }.thenBy { it.x })
            .any { runCatching { it.requester.requestFocus() }.getOrDefault(false) }
    }

    /** Focus this level's bottommost row; false when it is not laid out / not focusable yet. */
    fun focusLast(): Boolean {
        if (rows.isEmpty()) return false
        return rows.sortedWith(compareBy<Entry> { it.y }.thenBy { it.x }).reversed()
            .any { runCatching { it.requester.requestFocus() }.getOrDefault(false) }
    }

    /** True when another focusable control shares the focused row, to its right (a stepper's +). */
    fun hasSameRowRight(): Boolean {
        val current = rows.firstOrNull { it.isFocused } ?: return false
        return rows.any { it !== current && kotlin.math.abs(it.y - current.y) <= 1f && it.x > current.x + 1f }
    }

    /**
     * Like [move] but stops at the ends: false at the first/last row, so the caller can
     * continue the chain into the parent level's next row instead of wrapping inside a
     * submenu (Info bar → History: Down past its last row lands on Panel timeout below).
     */
    fun moveBounded(delta: Int): Boolean {
        if (rows.isEmpty()) return false
        val ordered = rows.sortedWith(compareBy<Entry> { it.y }.thenBy { it.x })
        val current = ordered.indexOfFirst { it.isFocused }.takeIf { it >= 0 }
            ?: ordered.indexOfFirst { it.hasFocus }.takeIf { it >= 0 }
            ?: return false
        var target = current + delta
        while (target in ordered.indices) {
            if (runCatching { ordered[target].requester.requestFocus() }.getOrDefault(false)) return true
            target += delta
        }
        return false
    }

    /** True when a row sits below ([delta] > 0) or above the given layout y. */
    fun hasAfter(y: Float, delta: Int): Boolean =
        rows.any { if (delta > 0) it.y > y + 1f else it.y < y - 1f }

    /** Focus the first row below ([delta] > 0) or above the given layout y; false when there is none. */
    fun focusAfter(y: Float, delta: Int): Boolean {
        val ordered = rows.sortedWith(compareBy<Entry> { it.y }.thenBy { it.x })
        val candidates = if (delta > 0) ordered.filter { it.y > y + 1f } else ordered.filter { it.y < y - 1f }.reversed()
        return candidates.any { runCatching { it.requester.requestFocus() }.getOrDefault(false) }
    }

    /** Focus the row [delta] steps from the focused one, wrapping at both ends; false when this level holds no focus. */
    fun move(delta: Int): Boolean {
        if (rows.isEmpty()) return false
        val ordered = rows.sortedWith(compareBy<Entry> { it.y }.thenBy { it.x })
        val current = ordered.indexOfFirst { it.isFocused }.takeIf { it >= 0 }
            ?: ordered.indexOfFirst { it.hasFocus }.takeIf { it >= 0 }
            ?: return false
        // Step over rows that refuse focus instead of reporting the move failed, which
        // handed the key to geometric search (the search that does nothing in submenus).
        for (step in 1 until ordered.size) {
            val target = ordered[(current + delta * step).mod(ordered.size)]
            if (runCatching { target.requester.requestFocus() }.getOrDefault(false)) return true
        }
        return false
    }
}

/** The row chain of the TV menu level being composed; null on phones and outside Settings menus. */
val LocalTvRowChain = androidx.compose.runtime.compositionLocalOf<TvRowChain?> { null }

/**
 * Registers the row this modifier is applied to in the current level's [TvRowChain] (TV only).
 * Applied by [FocusSurface] itself, so toggle, value, nav, radio, header, button and text-field
 * rows all join the chain without each row type opting in.
 */
@Composable
fun rememberTvRowChainEntry(): Modifier {
    val chain = LocalTvRowChain.current
    if (!Tokens.IsTv || chain == null) return Modifier
    val requester = remember { FocusRequester() }
    val entry = remember(chain, requester) { TvRowChain.Entry(requester) }
    DisposableEffect(chain, entry) {
        chain.register(entry)
        onDispose { chain.unregister(entry) }
    }
    return Modifier.focusRequester(requester)
        .onFocusChanged { entry.isFocused = it.isFocused; entry.hasFocus = it.hasFocus }
        .onGloballyPositioned { val at = it.positionInRoot(); entry.x = at.x; entry.y = at.y }
}

/**
 * Up/Down walk [chain] row by row (see [TvRowChain]); [enabled] is read at key time, so a level
 * can stand aside while a text field is being edited (its own Up/Down leave the field) or while
 * a deeper level holds the focus. Left, Right and OK are not touched. Phones are untouched.
 */
fun Modifier.tvRowChainKeys(chain: TvRowChain, enabled: () -> Boolean = { true }): Modifier =
    if (!Tokens.IsTv) this
    else onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown || !enabled()) false
        else when (e.key) {
            Key.DirectionDown -> chain.move(1)
            Key.DirectionUp -> chain.move(-1)
            else -> false
        }
    }

@Composable
fun ToggleRow(label: String, checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, tag: String? = null, caption: String? = null, icon: ImageVector? = null) {
    val badge = if (Tokens.IsTv) null else icon ?: LocalRowIcon.current(tag)
    FocusSurface(onClick = onToggle, modifier = modifier.tvMenuRow(tag).focusIfTarget(tag).leftTo(LocalRowLeft.current).fillMaxWidth().heightIn(min = if (Tokens.IsTv) 52.dp else 56.dp).layoutId(GroupedRow).then(if (tag != null) Modifier.testTag(tag) else Modifier), shape = Tokens.RowShape, scale = if (Tokens.IsTv) 1f else 1.01f, container = if (Tokens.IsTv) Color.Transparent else Tokens.Surface, focusedContainer = if (Tokens.IsTv) Tokens.PanelFocus else Tokens.Focused, focusedBorderColor = if (Tokens.IsTv) Color.Transparent else Tokens.Cyan) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (Tokens.IsTv) 9.dp else 16.dp, vertical = if (Tokens.IsTv) 4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (Tokens.IsTv) 6.dp else 14.dp)) {
            badge?.let { RowIcon(it) }
            RowText(label, caption, Modifier.weight(1f))
            Switch(checked, Modifier.semantics { stateDescription = if (checked) t("On") else t("Off") })
        }
    }
}

/**
 * Marks a list row (a setting): Settings draws consecutive rows in one rounded panel with thin lines between them
 * (design A). Elsewhere it changes nothing.
 */
object GroupedRow

/** Settings' search and Ask Tiviate's "Open it": the tag of the row that takes the focus as soon as it shows (then null). */
val LocalRowTarget = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableState<String?>?> { null }

/** Focuses this row once when it is the one [LocalRowTarget] names; the scroll brings it into view. */
@Composable
fun Modifier.focusIfTarget(tag: String?): Modifier {
    val target = LocalRowTarget.current
    if (tag == null || target == null || target.value != tag) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { app.tiviate.ui.player.focusSoon(requester); target.value = null }
    return focusRequester(requester)
}

/** The icon a row shows for its test tag (Settings gives each setting one); none elsewhere. */
val LocalRowIcon = androidx.compose.runtime.staticCompositionLocalOf<(String?) -> ImageVector?> { { null } }

/** A row's icon in a small tonal badge (design A); red for a row that deletes or turns something off. */
@Composable
fun RowIcon(icon: ImageVector, danger: Boolean = false) {
    val tint = if (danger) Tokens.Danger else Tokens.Cyan
    Box(Modifier.size(36.dp).background(tint.copy(alpha = 0.16f).compositeOver(Tokens.Surface), androidx.compose.foundation.shape.RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

/**
 * TV settings menu depth (1 = section list, 2 = a section's rows, 3 = a folded group's rows):
 * type steps down a level at a time, so the hierarchy reads at a glance. Phones ignore it.
 */
val LocalSettingsMenuLevel = androidx.compose.runtime.compositionLocalOf { 2 }

/** A setting's name, with its help line under it in the same row. */
@Composable
fun RowText(label: String, caption: String?, modifier: Modifier = Modifier, color: Color = Tokens.Text) {
    val level = LocalSettingsMenuLevel.current
    // Menu levels keep their order (first > second > third) at the bigger TV type size.
    val labelSize = if (!Tokens.IsTv) Tokens.BodySize else when (level) { 1 -> 17.sp; 3 -> 14.sp; else -> 16.sp }
    val captionSize = if (!Tokens.IsTv) Tokens.CaptionSize else when (level) { 1 -> 12.5.sp; 3 -> 11.5.sp; else -> 12.5.sp }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (Tokens.IsTv) 2.dp else 3.dp)) {
        Text(label, style = TextStyle(color = color, fontSize = labelSize, lineHeight = labelSize * 1.25f, fontWeight = FontWeight.Medium))
        caption?.let { Text(it, style = TextStyle(color = Tokens.TextSecondary, fontSize = captionSize, lineHeight = captionSize * 1.3f)) }
    }
}

/** A switch in the Material 3 shape: an outlined track and small knob when off; accent track and a knob with a tick when on. */
@Composable
fun Switch(checked: Boolean, modifier: Modifier = Modifier) {
    val knobX by androidx.compose.animation.core.animateDpAsState(if (checked) (if (Tokens.IsTv) 15.dp else 24.dp) else (if (Tokens.IsTv) 3.dp else 6.dp), Tokens.motion(), label = "switch")
    val knob by androidx.compose.animation.core.animateDpAsState(if (checked) (if (Tokens.IsTv) 14.dp else 24.dp) else (if (Tokens.IsTv) 10.dp else 16.dp), Tokens.motion(), label = "switchKnob")
    Box(
        modifier
            .size(width = if (Tokens.IsTv) 32.dp else 52.dp, height = if (Tokens.IsTv) 20.dp else 32.dp)
            .background(if (checked) (if (Tokens.IsTv) Tokens.SwitchBlue else Tokens.Cyan) else if (Tokens.IsTv) Color(0xFF546E7A) else Tokens.Raised, Tokens.PillShape)
            .then(if (checked || Tokens.IsTv) Modifier else Modifier.border(2.dp, Tokens.Outline, Tokens.PillShape)),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = knobX)
                .size(knob)
                .background(if (Tokens.IsTv) Color.White else if (checked) Tokens.Background else Tokens.TextSecondary, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked && !Tokens.IsTv) Icon(Icons.Rounded.Check, contentDescription = null, tint = Tokens.Cyan, modifier = Modifier.size(14.dp))
        }
    }
}
