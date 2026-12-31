package app.tiviate.ui.player

import androidx.compose.ui.unit.IntSize
import app.tiviate.data.DisplayMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** Collects channel-number digits typed on the remote and commits them after a short pause. */
class NumberEntry(private val commitDelayMs: Long = 1_500, private val maxDigits: Int = 4) {
    var text: String = ""
        private set
    private var lastInputAt = 0L

    fun append(digit: Int, nowMs: Long) {
        if (text.length < maxDigits) text += digit
        lastInputAt = nowMs
    }

    /** Returns the number once the pause has elapsed (and clears the entry); null while still typing. */
    fun commitIfDue(nowMs: Long): Int? {
        if (text.isEmpty() || nowMs - lastInputAt < commitDelayMs) return null
        val value = text.toIntOrNull()?.takeIf { it > 0 }
        text = ""
        return value
    }

    fun clear() {
        text = ""
    }
}

data class DisplayModeInfo(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

/**
 * Chooses a display mode whose refresh rate is an integer multiple of the video frame rate
 * (25 fps → 50 Hz, 23.976 → 23.976 Hz) at the current resolution, which removes judder.
 */
object DisplayModeMatcher {
    fun pick(modes: List<DisplayModeInfo>, current: DisplayModeInfo, frameRate: Float): DisplayModeInfo? {
        if (frameRate <= 1f) return null
        // Smallest error first (#95): 59.94 fps → the 59.94 Hz mode, not 60 Hz (both are within
        // the multiple tolerance, and picking the highest up to 60 Hz chose 60). Errors within
        // ERROR_TIE of the best count as equal, so nominal rates reported a hair off (50.001 Hz)
        // don't lose to an exact lower mode; among equals the highest up to 60 Hz wins:
        // 25 fps → 50 Hz, not the TV's 25 Hz (discussion #121). Above 60 Hz only when no
        // equally exact mode at or below 60 Hz fits (59.94 fps with only 60/119.88 Hz → 119.88).
        val scored = modes
            .filter { it.width == current.width && it.height == current.height }
            .mapNotNull { mode -> multipleError(mode.refreshRate, frameRate)?.let { mode to it } }
        val best = scored.minOfOrNull { it.second } ?: return null
        val matches = scored.filter { it.second <= best + ERROR_TIE }.map { it.first }
        return matches.filter { it.refreshRate <= 60.5f }.maxByOrNull { it.refreshRate } ?: matches.minByOrNull { it.refreshRate }
    }

    /** How far [refresh] is from an exact integer multiple of [fps] (in ratio units); null if it isn't one. */
    private fun multipleError(refresh: Float, fps: Float): Float? {
        val ratio = refresh / fps
        val n = ratio.roundToInt()
        val error = abs(ratio - n)
        return if (n >= 1 && error < 0.01f) error else null
    }

    // Well under the 59.94-vs-60 gap (~0.001 in ratio units), well over float/reporting noise.
    private const val ERROR_TIE = 0.0005f
}

/**
 * Size of the picture for a display mode and zoom, centred in the container (anything larger is
 * cropped by the screen). The video is drawn stretched into this frame.
 */
fun videoFrame(mode: DisplayMode, zoomPercent: Int, containerW: Int, containerH: Int, videoW: Int, videoH: Int): IntSize {
    val cw = containerW.toFloat()
    val ch = containerH.toFloat()
    fun boxOf(aspect: Float): Pair<Float, Float> = if (cw / ch > aspect) (ch * aspect) to ch else cw to (cw / aspect)
    val known = videoW > 0 && videoH > 0
    val videoAspect = if (known) videoW.toFloat() / videoH else cw / ch
    val (w, h) = when (mode) {
        DisplayMode.FIT -> boxOf(videoAspect)
        DisplayMode.FILL -> cw to ch
        DisplayMode.ZOOM -> if (cw / ch > videoAspect) cw to (cw / videoAspect) else (ch * videoAspect) to ch
        DisplayMode.RATIO_16_9 -> boxOf(16f / 9f)
        DisplayMode.RATIO_4_3 -> boxOf(4f / 3f)
    }
    val z = zoomPercent.coerceIn(50, 300) / 100f
    return IntSize(Math.round(w * z), Math.round(h * z))
}

/** The video's size to lay out: while the next channel's isn't known yet (0×0), the last one's. */
fun keptVideoSize(current: IntSize, last: IntSize): IntSize = if (current.width > 0 && current.height > 0) current else last

/** GitHub #81: a held Left/Right in the archive goes faster the longer it is held: the set skip, then 1, then 5 minutes. */
fun archiveStepSec(heldMs: Long, skipSec: Int): Int = when {
    heldMs < 1_500 -> skipSec
    heldMs < 4_000 -> maxOf(skipSec, 60)
    else -> maxOf(skipSec, 300)
}

/** A held Left/Right on the seek bar (or a film's picture): the step grows with how long the key is held. */
fun seekHoldStepMs(heldMs: Long): Long = when {
    heldMs <= 1_500 -> 10_000L
    heldMs <= 4_000 -> 30_000L
    heldMs <= 9_000 -> 60_000L
    heldMs <= 16_000 -> 3 * 60_000L
    else -> 10 * 60_000L
}

/** Discussion #225 (universam1): Left/Right on a film's picture, held or pressed quickly in a row, in growing steps. */
class SeekStreak {
    private var since = 0L
    private var last = 0L
    private var wasBack: Boolean? = null

    /** How far this key press moves (back: below zero); null for a held key's repeat that comes too soon after the last step. */
    fun step(back: Boolean, repeat: Boolean, atMs: Long): Long? {
        if (repeat && wasBack == back && atMs - last < 300) return null // as the seek bar, whatever the remote's repeat rate
        // A repeat gets longer: a remote's first one comes late. Not for ever: a hold that began elsewhere starts small.
        if (wasBack != back || atMs - last > (if (repeat) 1_500 else 600)) since = atMs
        wasBack = back
        last = atMs
        return seekHoldStepMs(atMs - since) * (if (back) -1 else 1)
    }
}

/** Subtitle sync goes up to a minute either way (a live stream's buffer can't give more for "earlier" anyway). */
const val SUBTITLE_SYNC_LIMIT_MS = 60_000

/** Holding − / + in Subtitle sync starts at 100 ms and accelerates to 500 ms after 1.2 s, up to [SUBTITLE_SYNC_LIMIT_MS]. */
fun subtitleSyncStepMs(heldMs: Long): Int = if (heldMs < 1_200L) 100 else 500
