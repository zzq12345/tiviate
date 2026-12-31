package app.tiviate.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Surface
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import app.tiviate.ui.theme.Tokens

/**
 * The one focusable building block: a tv-material Surface with Tiviate's focus look
 * (cyan border, slight scale). tv-material animates these on the render thread.
 * The TV Surface only reacts to the remote's OK key, so taps and long-presses are handled here too
 * (phones and tablets); while a phone screen is being touched, the focus look stays off.
 * On TV the remote's menu is always highlighted wherever it sits — touch input mode
 * (an air mouse, a tap earlier) must never suppress it.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = Tokens.Shape,
    container: Color = Tokens.Surface,
    focusedContainer: Color = Tokens.Focused,
    scale: Float = Tokens.FocusScale,
    focusedBorderColor: Color = Tokens.Cyan,
    focusedBorderWidth: androidx.compose.ui.unit.Dp = Tokens.FocusBorder,
    /** Upstream's name for the same thing (the guide's cable style); when given, it wins over [focusedBorderColor]. */
    focusBorder: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val touch = LocalInputModeManager.current.inputMode == InputMode.Touch
    val suppressFocusLook = touch && !Tokens.IsTv
    // TV menus: a bright frame wherever the remote is, even on rows that only asked for a
    // filled background (settings rows). Items that draw their own focus mark pass a
    // transparent container as well (the bottom menu's yellow circle) and keep it.
    val chosenBorderColor = focusBorder ?: focusedBorderColor
    val effectiveBorderColor = if (Tokens.IsTv && chosenBorderColor == Color.Transparent && focusedContainer != Color.Transparent) Tokens.Selector else chosenBorderColor
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    val haptics = LocalHapticFeedback.current
    val ok = remember { OkPress() }
    // A tap (touch on a phone running the TV build, an air mouse) also lands the focus here, as
    // OK would: otherwise the highlight stayed wherever the remote last left it and the next
    // arrow jumped from there, not from the row just touched. Preview rows (canFocus = false)
    // simply refuse the request and keep acting as a preview.
    val tapFocus = remember { FocusRequester() }
    // TV Settings menus: join the level's row chain, so Up/Down walk row by row (see TvRowChain).
    val chainEntry = rememberTvRowChainEntry()
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = { if (ok.swallowClick) ok.swallowClick = false else click() },
        // The remote's long press is handled by [OkPress], which never lets the TV Surface see a held OK; passing it
        // here keeps the long-click action for TalkBack and Switch Access.
        onLongClick = onLongClick,
        modifier = modifier.then(chainEntry).focusRequester(tapFocus).onPreviewKeyEvent { ok.consume(it.nativeKeyEvent, longClick) }.pointerInput(Unit) {
            detectTapGestures(
                onTap = { haptics.performHapticFeedback(HapticFeedbackType.VirtualKey); runCatching { tapFocus.requestFocus() }; click() },
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    runCatching { tapFocus.requestFocus() }
                    longClick?.invoke() ?: click()
                },
            )
        },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            focusedContainerColor = if (suppressFocusLook) container else focusedContainer,
            pressedContainerColor = focusedContainer,
            contentColor = Tokens.Text,
            focusedContentColor = Tokens.Text,
        ),
        // TV: the highlight lands instantly. tv-material's default focus animations keep
        // redrawing for ~300 ms after every D-pad step, which reads as menu lag on the N1
        // and queues up while holding an arrow. Phones keep the animated focus look.
        // This tv-material version's scale/border/glow defaults take no animationSpec;
        // focusedScale 1f plus a static border/glow already land without a scale redraw.
        scale = if (Tokens.IsTv) ClickableSurfaceDefaults.scale(
            focusedScale = 1f,
        ) else ClickableSurfaceDefaults.scale(focusedScale = if (app.tiviate.ui.theme.ThemeState.animations && !touch) scale else 1f),
        border = if (Tokens.IsTv) ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(focusedBorderWidth, effectiveBorderColor), shape = shape),
        ) else ClickableSurfaceDefaults.border(
            focusedBorder = if (suppressFocusLook) Border.None else Border(BorderStroke(focusedBorderWidth, effectiveBorderColor), shape = shape),
        ),
        // No glow: it is drawn as a shadow, which is expensive on low-end TV GPUs. Border + scale read clearly.
        glow = if (Tokens.IsTv) ClickableSurfaceDefaults.glow(
            glow = Glow.None, focusedGlow = Glow.None, pressedGlow = Glow.None,
        ) else ClickableSurfaceDefaults.glow(glow = Glow.None, focusedGlow = Glow.None, pressedGlow = Glow.None),
        interactionSource = interaction,
        // Read in here, so a focus that moves redraws only the names that scroll with it ([ScrollText]).
        content = {
            val focused by interaction.collectIsFocusedAsState()
            CompositionLocalProvider(LocalRowFocused provides (focused && !touch)) { content() }
        },
    )
}

/**
 * One card's view of the remote's OK key. A release only counts on the card that saw the press: a held OK that
 * opened a menu used to "click" the menu's first item (Add to favourites) when it was let go, because the TV
 * Surface clicks on any release. The long press is detected here too: the TV Surface's own long-press flag stayed
 * set when the release went to the menu, and the card's next short press was then lost.
 */
internal class OkPress {
    private var down = false
    private var longFired = false
    /** The release that ends a long press: the TV Surface reports it as a click, which is dropped. */
    var swallowClick = false

    /** True when [e] must not reach the TV Surface. */
    fun consume(e: android.view.KeyEvent, onLong: (() -> Unit)?): Boolean {
        if (e.keyCode != android.view.KeyEvent.KEYCODE_DPAD_CENTER && e.keyCode != android.view.KeyEvent.KEYCODE_ENTER &&
            e.keyCode != android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) return false
        return when (e.action) {
            android.view.KeyEvent.ACTION_DOWN -> when {
                e.repeatCount == 0 -> { down = true; longFired = false; swallowClick = false; false }
                !down -> true // a hold that began on another card
                // A long press never clicks on release, even with no long action:
                // in menus it executed the focused button (Clear channels, Exit).
                !longFired -> { longFired = true; onLong?.invoke(); true }
                else -> true
            }
            android.view.KeyEvent.ACTION_UP -> if (!down) true else { down = false; swallowClick = longFired; false }
            else -> false
        }
    }
}

/**
 * Room for a focused card to grow (scale and ring) past a row's edges: a lazy row clips at its bounds, which cut the
 * first card's side off (Sports, Movies & Series; owner and GitHub #49). Pair with [FocusRoom] as the row's contentPadding
 * so the cards stay where they were.
 */
fun Modifier.roomForFocus(): Modifier = layout { measurable, constraints ->
    val extra = FOCUS_ROOM.roundToPx()
    val wide = if (constraints.hasBoundedWidth) constraints.copy(minWidth = constraints.minWidth + 2 * extra, maxWidth = constraints.maxWidth + 2 * extra) else constraints
    val p = measurable.measure(wide)
    layout((p.width - 2 * extra).coerceAtLeast(0), p.height) { p.place(-extra, 0) }
}

private val FOCUS_ROOM = 14.dp
val FocusRoom = androidx.compose.foundation.layout.PaddingValues(horizontal = FOCUS_ROOM)

/**
 * Up-and-down lists (the owner, 14 and 15 Dec 2026: "cutting" all over the app): room inside the list above the first row
 * and below the last, so a focused row's ring and zoom are never cut flat at the list's edge. Every LazyColumn or
 * grid whose rows take the focus gets it as contentPadding (or adds it to its own).
 */
val ListFocusRoom = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)
