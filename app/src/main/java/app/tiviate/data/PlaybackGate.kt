package app.tiviate.data

/**
 * "A channel is tuning and has not pictured yet", shared between the player and
 * background work that competes with it for bandwidth and connections.
 *
 * Startup auto-loads playlists and guides (the owner's settled default) and the
 * guide downloads six at a time; when the viewer zaps -- or the last channel
 * auto-plays -- in the middle of that, a guide link that has not started yet
 * waits briefly instead of opening another connection against the stream's
 * first seconds. Downloads already in flight are never dropped (that would
 * waste what they fetched and restart them), parsing already runs serially at
 * background priority, and the wait is bounded: a channel that never pictures
 * holds nothing back past [TUNING_WINDOW_MS], and each guide link waits at most
 * the caller's cap before it proceeds anyway. Nothing is cancelled and the
 * guide still loads in full -- it just does not start new transfers into the
 * exact seconds a zap needs the network.
 */
object PlaybackGate {
    /** How long one tune counts as "starting" without a picture (the first-frame watchdog's cap). */
    const val TUNING_WINDOW_MS = 8_000L

    @Volatile private var tuningSinceMs = 0L

    /** A tune started (or restarted): background transfers hold new starts briefly. */
    fun tuningStarted(nowMs: Long = System.currentTimeMillis()) {
        tuningSinceMs = nowMs
    }

    /** The picture is up (or the tune gave up / playback stopped): no hold. */
    fun tuningFinished() {
        tuningSinceMs = 0L
    }

    /** A tune is in its first seconds and has not pictured yet. Pure given the clock. */
    fun isTuning(nowMs: Long = System.currentTimeMillis()): Boolean {
        val since = tuningSinceMs
        return since != 0L && nowMs - since in 0 until TUNING_WINDOW_MS
    }

    /**
     * Wait, at most [maxWaitMs], for the current tune to picture before starting a
     * new background transfer. Returns at once when nothing is tuning. The wait
     * also ends when the tuning window expires, so a dead channel cannot stall
     * the guide; the caller then proceeds regardless.
     */
    suspend fun awaitTuningClear(maxWaitMs: Long) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (isTuning()) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return
            kotlinx.coroutines.delay(minOf(left, 100L))
        }
    }
}
