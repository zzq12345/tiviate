package app.tiviate.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tiviate.BuildConfig
import app.tiviate.data.AppSettings
import app.tiviate.data.BackgroundTheme
import app.tiviate.data.ClockBackground
import app.tiviate.data.ClockFormat
import app.tiviate.data.ClockSize
import app.tiviate.data.LogoStyle

/**
 * Appearance chosen in Settings → Appearance. Compose state, so anything reading [Tokens] redraws
 * when the viewer changes a colour, transparency or style — no restart needed.
 */
object ThemeState {
    var accent by mutableStateOf(if (BuildConfig.FORM_FACTOR == "tv") Color(0xFFFFC400) else Color(0xFF16D9E3))
    var background by mutableStateOf(if (BuildConfig.FORM_FACTOR == "tv") BackgroundTheme.BLUE_GREY else BackgroundTheme.DARK)
    /** 0 (solid) … 60 % see-through panels. */
    var transparency by mutableStateOf(0)
    var animations by mutableStateOf(true)
    var logoStyle by mutableStateOf(LogoStyle.ROUNDED)
    var twoLineNames by mutableStateOf(false)
    var twoLineTitles by mutableStateOf(false)
    var showClock by mutableStateOf(true)
    var clockSize by mutableStateOf(ClockSize.MEDIUM)
    var clockShowDate by mutableStateOf(false)
    var clockFormat by mutableStateOf(ClockFormat.H24)
    var clockBackground by mutableStateOf(ClockBackground.OPAQUE)
    var showStreamBadges by mutableStateOf(true)
    var solidInfoBar by mutableStateOf(false)
    var infoBarTransparency by mutableStateOf(0)
    var loadingSpinner by mutableStateOf(true)
    var guideLogosFirst by mutableStateOf(false)
    var bigLogos by mutableStateOf(false)
    /** Settings → Appearance → Font → Font size, for layouts that size in dp (bottom menu). */
    var fontSizeScale by mutableStateOf(1f)

    fun apply(s: AppSettings) {
        loadingSpinner = s.loadingSpinner
        guideLogosFirst = s.guideLogosFirst
        bigLogos = s.bigLogos
        fontSizeScale = s.fontSize.scale
        accent = Color(s.accent.argb)
        background = s.backgroundTheme
        transparency = s.panelTransparency.coerceIn(0, 60)
        animations = s.animations
        logoStyle = s.logoStyle
        twoLineNames = s.twoLineNames
        twoLineTitles = s.twoLineTitles
        showClock = s.showClock
        clockSize = s.clockSize
        clockShowDate = s.clockShowDate
        clockFormat = s.clockFormat
        clockBackground = s.clockBackground
        showStreamBadges = s.showStreamBadges
        solidInfoBar = s.solidInfoBar
        infoBarTransparency = s.infoBarTransparency.coerceIn(0, 60)
    }
}

/** Tiviate's own visual language, derived from the app logo (deep navy, blue → cyan). */
object Tokens {
    val Background: Color get() = when (ThemeState.background) {
        BackgroundTheme.DARK -> Color(0xFF05080F)
        BackgroundTheme.BLACK -> Color(0xFF000000)
        BackgroundTheme.BLUE_GREY -> if (IsTv) Color(0xFF071426) else Color(0xFF0F1720)
    }
    val Surface: Color get() = when (ThemeState.background) {
        BackgroundTheme.DARK -> Color(0xFF0B1220)
        BackgroundTheme.BLACK -> Color(0xFF0B0B0B)
        BackgroundTheme.BLUE_GREY -> if (IsTv) Color(0xFF0D2138) else Color(0xFF18232E)
    }
    val Raised: Color get() = when (ThemeState.background) {
        BackgroundTheme.DARK -> Color(0xFF121C30)
        BackgroundTheme.BLACK -> Color(0xFF171717)
        BackgroundTheme.BLUE_GREY -> if (IsTv) Color(0xFF16304E) else Color(0xFF223140)
    }
    val Outline: Color get() = when (ThemeState.background) {
        BackgroundTheme.DARK -> Color(0xFF1E2A44)
        BackgroundTheme.BLACK -> Color(0xFF282828)
        BackgroundTheme.BLUE_GREY -> if (IsTv) Color(0xFF2A4A6B) else Color(0xFF2E3F50)
    }
    val Text = Color(0xFFEAF2FF)
    // Brighter than the first 0xFF8DA2C0: times, descriptions and past shows were hard to read from the sofa (Reddit, 17 Dec).
    val TextSecondary get() = if (IsTv) Color(0xFFB8C4D0) else Color(0xFFA9BBD6)
    val Blue = Color(0xFF2D6BFF)
    /** TV panels/buttons: deep navy, gold focus, blue switches (screenshot palette). */
    val IsTv = BuildConfig.FORM_FACTOR == "tv"
    val PanelSlate = Color(0xFF0A1E33)
    val PanelTitle = Color(0xFF123152)
    val PanelFocus = Color(0xFF1D4E79)
    val SwitchBlue = Color(0xFF2D9CDB)
    val SectionBlue = Color(0xFF5DA9E9)
    /** Gold: focus border, progress and the channel number. */
    val Gold = Color(0xFFFFB300)
    /** Info capsules cycle blue / green / purple / orange, as in the screenshot. */
    val CapsuleColors = listOf(Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFF6A3FA0), Color(0xFFB26A00))

    /** The accent colour (named Cyan for its default). */
    val Cyan: Color get() = ThemeState.accent
    val Danger = Color(0xFFFF5A6E)
    /** The playing ("live") channel: its own colour, different from the focus. */
    val Live = Color(0xFF3DDC84)
    /** The playing channel's outline: a light green, so the yellow selection stands out over it. */
    val LiveSoft = Color(0xFF9BEFC0).copy(alpha = 0.6f)
    /** The channel the viewer is moving through with Up/Down in the guide: yellow, noticed at once. */
    val Selector get() = if (IsTv) Gold else Color(0xFFFFD23F)

    /** Panel backgrounds over video; "UI transparency" makes them more see-through. */
    // Neutral black (not the navy background) so panels over the video never tint the picture blue.
    val Scrim: Color get() = (if (IsTv) Color(0xFF04101F) else Color.Black).copy(alpha = 0.86f * (1f - ThemeState.transparency / 100f))
    /** Behind the info bar's words: its own transparency (discussion #183), not the panels'. */
    val InfoScrim: Color get() = (if (IsTv) Color(0xFF04101F) else Color.Black).copy(alpha = 0.86f * (1f - ThemeState.infoBarTransparency / 100f))
    val ScrimSoft: Color get() = (if (IsTv) Color(0xFF04101F) else Color.Black).copy(alpha = 0.58f * (1f - ThemeState.transparency / 100f))

    val BrandGradient: Brush get() = Brush.horizontalGradient(listOf(Blue, Cyan))

    /** TV widescreen design canvas: every TV layout is drawn for 960 × 540 dp (16:9), whatever the panel density. */
    const val TvDesignWidthDp = 960f
    /** The classic right-hand operation panel; the picture/information stays on the left. */
    val TvPanelWidth = 380.dp
    val SafeMargin = 24.dp
    val Radius get() = if (IsTv) 4.dp else 14.dp
    val Shape = RoundedCornerShape(Radius)
    val SmallShape get() = RoundedCornerShape(if (IsTv) 4.dp else 10.dp)
    /** Settings rows and other list rows (Expressive look: rounder than cards' content). */
    val RowShape get() = RoundedCornerShape(if (IsTv) 4.dp else 18.dp)
    val PillShape = RoundedCornerShape(50)

    /** Focused rows and cards: a glow of the accent over the raised surface (white text stays readable). */
    val Focused: Color get() = Cyan.copy(alpha = if (IsTv) 0.45f else 0.38f).compositeOver(Raised)
    /** The selected (current) item when not focused: a faint accent tint. */
    val Selected: Color get() = Cyan.copy(alpha = if (IsTv) 0.22f else 0.12f).compositeOver(Surface)

    val LogoShape: Shape get() = when (ThemeState.logoStyle) {
        LogoStyle.ROUNDED -> SmallShape
        LogoStyle.SQUARE -> RectangleShape
        LogoStyle.CIRCLE -> CircleShape
    }

    /** Focused items grow slightly; "Animations" off keeps them still. */
    val FocusScale: Float get() = if (ThemeState.animations) 1.03f else 1f
    val FocusBorder get() = if (IsTv) 3.dp else 2.dp

    /** All UI motion stays short and simple so TV GPUs never drop frames. */
    val MotionMs: Int get() = if (IsTv) 50 else 140
    fun <T> motion(): FiniteAnimationSpec<T> = if (IsTv || !ThemeState.animations) snap() else tween(durationMillis = MotionMs, easing = FastOutSlowInEasing) // TV: no UI animation at all (low-end boxes)

    // TV builds: larger type, readable from the sofa with fewer, clearer rows (simple classic TV look).
    private val tv = BuildConfig.FORM_FACTOR == "tv"
    val TitleSize = if (tv) 28.sp else 24.sp
    val HeadingSize = if (tv) 21.sp else 18.sp
    val BodySize = if (tv) 17.sp else 15.sp
    val CaptionSize = if (tv) 14.sp else 12.sp
}
