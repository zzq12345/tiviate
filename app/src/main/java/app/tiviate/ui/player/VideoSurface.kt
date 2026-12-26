package app.tiviate.ui.player

import android.app.Activity
import android.graphics.Color
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.testTag
import app.tiviate.data.DisplayMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tiviate.data.SubtitleBackground
import app.tiviate.data.SubtitlePosition
import app.tiviate.data.SubtitleSize
import app.tiviate.player.PlaybackEngine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The video. A SurfaceView (PlayerView's default) is composited by the display hardware, which is
 * the smoothest path on TV chips. The last frame stays visible while switching channels.
 * Display mode and zoom size the view itself (see [videoFrame]); the video is stretched into it.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(engine: PlaybackEngine, mode: DisplayMode, zoomPercent: Int, videoWidth: Int, videoHeight: Int, modifier: Modifier = Modifier, blackOnSwitch: Boolean = false, textureView: Boolean = false) {
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val frame = videoFrame(mode, zoomPercent, constraints.maxWidth, constraints.maxHeight, videoWidth, videoHeight)
        val size = with(LocalDensity.current) { DpSize(frame.width.toDp(), frame.height.toDp()) }
        PlayerSurface(engine, Modifier.requiredSize(size), blackOnSwitch, videoWidth, videoHeight, textureView)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun PlayerSurface(engine: PlaybackEngine, modifier: Modifier, blackOnSwitch: Boolean, videoWidth: Int = 0, videoHeight: Int = 0, textureView: Boolean = false) {
    val graph = app.tiviate.ui.LocalGraph.current
    val settings by graph.settings.screenSettings.collectAsStateWithLifecycle(graph.settings.latest)
    val pictures by androidx.compose.runtime.remember(engine) { engine.state.map { it.pictureSubtitles }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    androidx.compose.foundation.layout.Box(modifier) {
    // The view type is part of the factory: toggling the setting rebuilds the one surface (a rare, deliberate change).
    androidx.compose.runtime.key(textureView) {
    AndroidView(
        modifier = Modifier.matchParentSize(),
        factory = { context ->
            (if (textureView) android.view.LayoutInflater.from(context)
                .inflate(app.tiviate.R.layout.player_view_texture, null) as PlayerView
            else PlayerView(context)).apply {
                useController = false
                setKeepContentOnPlayerReset(true)
                setShutterBackgroundColor(Color.BLACK)
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                isFocusable = false
                engine.bindView(this)
            }
        },
        update = {
            it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
            // Buffers at the stream's own size: resizing (guide ⇄ fullscreen) is then done by the display
            // hardware, without the decoder having to follow every step. Only when the size really changed:
            // setFixedSize rebuilds the surface buffer, and a rebuilt buffer is a visible hitch when switching channels.
            val holder = (it.videoSurfaceView as? android.view.SurfaceView)?.holder
            // Native MediaPlayer owns its surface sizing; fixed size can rebuild it on guide/fullscreen swaps.
            val nativeSurface = (engine as? app.tiviate.player.Media3Engine)?.nativeSurfaceActive == true
            if (!nativeSurface && holder != null && videoWidth > 0 && videoHeight > 0) {
                val frame = holder.surfaceFrame
                if (frame.width() != videoWidth || frame.height() != videoHeight) holder.setFixedSize(videoWidth, videoHeight)
            }
            // Native route, panel preview -> fullscreen: a leftover preview-size
            // buffer leaves the old picture shrunk. Restore the layout size --
            // after layout, not during composition: at update time the view
            // still carries the preview size, so checking then (the previous
            // fix) saw no difference and the shrink stayed. A layout listener
            // catches the real fullscreen size whenever it lands.
            val restoreNativeSize = {
                val h = (it.videoSurfaceView as? android.view.SurfaceView)?.holder
                val sv = it.videoSurfaceView as? android.view.SurfaceView
                if ((engine as? app.tiviate.player.Media3Engine)?.nativeSurfaceActive == true &&
                    h != null && sv != null && sv.width > 0 && sv.height > 0
                ) {
                    val frame = h.surfaceFrame
                    if (frame.width() != sv.width || frame.height() != sv.height) h.setSizeFromLayout()
                }
            }
            if (it.getTag(app.tiviate.R.id.native_size_listener) == null) {
                it.setTag(app.tiviate.R.id.native_size_listener, true)
                it.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> restoreNativeSize() }
            }
            if (nativeSurface) it.post { restoreNativeSize() }
            // Keep the last picture while the next channel loads, unless "black screen while switching" is on.
            it.setKeepContentOnPlayerReset(!blackOnSwitch)
            // Subtitles follow the TV's caption style (Settings → Accessibility → Captions) unless Tiviate's own is chosen (#165).
            it.subtitleView?.applyLook(settings.subtitleSize, settings.subtitlePosition, settings.subtitleBackground, if (pictures) settings.pictureSubtitleShift else null)
            it.subtitleView?.visibility = android.view.View.VISIBLE
        },
        // Detach from the shared player when this view goes away (guide ⇄ fullscreen hand-over).
        onRelease = { it.player = null },
    )
    }
    }
}

/**
 * GitHub #165: Tiviate's subtitle size, height and box, each over the TV's caption setting. A chosen size or box also
 * overrides the channel's own (its fixed box, its sizes); left on "TV setting", subtitles look as the channel sends them.
 */
@OptIn(UnstableApi::class)
internal fun SubtitleView.applyLook(size: SubtitleSize, position: SubtitlePosition, background: SubtitleBackground, pictureShift: Int? = null) {
    captionStyle(background)?.let { setStyle(it) } ?: setUserDefaultStyle()
    size.fraction?.let { setFractionalTextSize(it) } ?: setUserDefaultTextSize()
    // Lifted as a whole: subtitles that place their own lines (WebVTT, closed captions, the #165 channels) ignore the
    // bottom padding, so "Higher" moved nothing on them. The lift follows the view's size (guide preview ⇄ fullscreen).
    setBottomPaddingFraction(SubtitlePosition.BOTTOM.bottomFraction)
    // GitHub #172: picture subtitles (DVB) follow their own setting, which can also move them down.
    val lift = pictureShift?.let { -it / 100f } ?: (position.bottomFraction - SubtitlePosition.BOTTOM.bottomFraction)
    setTag(app.tiviate.R.id.subtitle_lift, lift)
    if (getTag(app.tiviate.R.id.subtitle_lift_listener) == null) {
        setTag(app.tiviate.R.id.subtitle_lift_listener, true)
        addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ -> v.translationY = -((v.getTag(app.tiviate.R.id.subtitle_lift) as? Float) ?: 0f) * (bottom - top) }
    }
    translationY = -lift * height
    setApplyEmbeddedStyles(background == SubtitleBackground.TV)
    setApplyEmbeddedFontSizes(size == SubtitleSize.TV)
}

/** The caption style for a chosen box; null = the TV's own caption setting. */
@OptIn(UnstableApi::class)
internal fun captionStyle(background: SubtitleBackground): CaptionStyleCompat? = when (background) {
    SubtitleBackground.TV -> null
    SubtitleBackground.NONE -> CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null)
    SubtitleBackground.BLACK -> CaptionStyleCompat(Color.WHITE, Color.BLACK, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.TRANSPARENT, null)
    SubtitleBackground.SEE_THROUGH -> CaptionStyleCompat(Color.WHITE, 0x99000000.toInt(), Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.TRANSPARENT, null)
}

/**
 * Keeps the TV from dimming or starting its screen saver while [on]: while something plays, on whichever screen
 * shows it (one switch, so moving between screens can't turn it off). Android TV asks apps not to do this while paused.
 */
@Composable
fun KeepScreenOn(on: Boolean) {
    val activity = LocalContext.current as? Activity
    DisposableEffect(activity, on) {
        if (on) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
