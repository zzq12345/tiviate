package app.tiviate.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import app.tiviate.ui.Navigator
import app.tiviate.ui.Screen
import app.tiviate.ui.guide.GuideLaunch
import app.tiviate.ui.theme.Tokens

/**
 * TV: flip out of a menu screen to the main side menu, focus on TV — Left at its
 * first level, Right at its last level (the same flip Settings' first-level Left
 * and leaf Right make). Back is untouched and still returns to the place last
 * operated on; only these two edge keys flip. The guide already under this screen
 * is returned to, not pushed again (a second Guide on the stack would Back into
 * this screen); opened from elsewhere, it is pushed.
 */
fun flipToMainMenuTv(nav: Navigator) {
    GuideLaunch.openMenu = true
    if (Screen.Guide in nav.entries) {
        while (nav.current != Screen.Guide) nav.back()
    } else {
        nav.push(Screen.Guide)
    }
}

/**
 * TV menu-screen edges: Left/Right first try the established spatial move (the
 * next column, card or button that way keeps the key exactly as before); only
 * where that move has nowhere to go — Left at the first level, Right at the
 * last — does the key flip to the main side menu via [onFlip], instead of
 * dying at the edge. [left]/[right] turn a side off where that edge already
 * has its own action (Movies & Series' Left opens its groups drawer).
 *
 * A text field being edited raises [LocalSettingsLeftGuard] and keeps Left and
 * Right for its cursor. Holding an arrow to reach the edge does not flip on
 * the repeats that arrive there: the flip takes a fresh press at the edge, so
 * scrolling a row to its end never throws the viewer out of the screen.
 * Phones and tablets are untouched.
 */
@Composable
fun Modifier.tvMainMenuEdges(
    enabled: Boolean = true,
    left: Boolean = true,
    right: Boolean = true,
    onFlip: () -> Unit,
): Modifier {
    if (!Tokens.IsTv) return this
    val focusManager = LocalFocusManager.current
    val guard = LocalSettingsLeftGuard.current
    return onPreviewKeyEvent { e ->
        if (!enabled || e.type != KeyEventType.KeyDown || (guard?.value ?: 0) > 0) {
            return@onPreviewKeyEvent false
        }
        val direction = when {
            e.key == Key.DirectionLeft && left -> FocusDirection.Left
            e.key == Key.DirectionRight && right -> FocusDirection.Right
            else -> return@onPreviewKeyEvent false
        }
        if (focusManager.moveFocus(direction)) true
        else {
            if (e.nativeKeyEvent.repeatCount == 0) onFlip()
            true
        }
    }
}
