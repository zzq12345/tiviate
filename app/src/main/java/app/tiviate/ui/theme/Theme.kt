package app.tiviate.ui.theme

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import app.tiviate.data.AppSettings

private val typography = Typography(
    headlineSmall = TextStyle(fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold, color = Tokens.Text),
    titleMedium = TextStyle(fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold, color = Tokens.Text),
    bodyLarge = TextStyle(fontSize = Tokens.BodySize, color = Tokens.Text),
    bodyMedium = TextStyle(fontSize = Tokens.BodySize, color = Tokens.Text),
    bodySmall = TextStyle(fontSize = Tokens.CaptionSize, color = Tokens.TextSecondary),
    labelMedium = TextStyle(fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium, color = Tokens.TextSecondary),
)

/** Applies the Appearance settings: colours and styles through [ThemeState], font size through the text scale. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TiviateTheme(settings: AppSettings = AppSettings(), content: @Composable () -> Unit) {
    SideEffect { ThemeState.apply(settings) }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(settings.language) { app.tiviate.ui.I18n.use(context, settings.language) }
    val colors = darkColorScheme(
        primary = Tokens.Cyan,
        onPrimary = Tokens.Background,
        secondary = Tokens.Blue,
        background = Tokens.Background,
        onBackground = Tokens.Text,
        surface = Tokens.Surface,
        onSurface = Tokens.Text,
        surfaceVariant = Tokens.Raised,
        onSurfaceVariant = Tokens.TextSecondary,
        border = Tokens.Outline,
        error = Tokens.Danger,
    )
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    // TV widescreen: normalize every panel to the 960 dp-wide (16:9) design canvas. A 1080p TV at
    // density 2 is unchanged; boxes reporting density 1 or a phone running the TV build no longer
    // get a tiny or cramped interface. The long side is used so the canvas is right while rotating.
    val designDensity = if (Tokens.IsTv) {
        val longSidePx = maxOf(configuration.screenWidthDp, configuration.screenHeightDp) * density.density
        if (longSidePx > 0f) longSidePx / Tokens.TvDesignWidthDp else density.density
    } else density.density
    CompositionLocalProvider(
        // TV type is 1.5x the size it had (the smallest font-size step included, every
        // step alike): sofa distance made the old size hard to read. The viewer's own
        // font-size step still multiplies on top; phones are unchanged.
        LocalDensity provides Density(designDensity, density.fontScale * settings.fontSize.scale * if (Tokens.IsTv) 1.275f else 1f),
        // TV menus: the focused row is brought into view at once. The default spec animates
        // that scroll (~300 ms), so every D-pad step in a menu queued another scroll
        // animation and the remote felt laggy on the N1. Phones keep the animated scroll.
        LocalBringIntoViewSpec provides if (Tokens.IsTv) InstantComfortableScroll else ComfortableScroll,
    ) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}

/**
 * How far a list scrolls to show the focused item. The item keeps a fifth of the list's height (or
 * width) clear on either side, so the rows around it stay readable and the heading above the first
 * row comes back into view on the way up. Items already inside that zone do not scroll.
 */
fun comfortScroll(offset: Float, size: Float, containerSize: Float): Float {
    val margin = minOf(containerSize * 0.2f, ((containerSize - size) / 2f).coerceAtLeast(0f))
    val leading = offset
    val trailing = offset + size
    return when {
        leading < margin -> leading - margin
        trailing > containerSize - margin -> trailing - (containerSize - margin)
        else -> 0f
    }
}

@OptIn(ExperimentalFoundationApi::class)
private val ComfortableScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = comfortScroll(offset, size, containerSize)
}

/** Same resting place as [ComfortableScroll], reached instantly instead of animated (TV menus). */
@OptIn(ExperimentalFoundationApi::class)
private val InstantComfortableScroll = object : BringIntoViewSpec {
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> =
        androidx.compose.animation.core.snap()
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = comfortScroll(offset, size, containerSize)
}
