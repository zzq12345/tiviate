package app.tiviate.player

/**
 * Per-tune startup breakdown for the event log: where the spinner time went
 * (request -> prepare -> tracks identified -> decoder initialised -> first
 * picture, or the system player's prepared -> rendering-start). Marks are
 * first-only within a tune; [start] also counts restarts (fallbacks,
 * reconnects) so a slow tune that took three routes says so instead of
 * looking like one long prepare. Pure timing, no playback decisions: the
 * watchdog/budget rules live in Recovery.kt and are untouched by this.
 */
internal class StartupMetrics {
    private var requestedAtMs = -1L
    private var prepareAtMs = -1L
    private var tracksAtMs = -1L
    private var decoderAtMs = -1L
    private var nativePreparedAtMs = -1L
    private var starts = 0
    private var reported = false

    fun begin(nowMs: Long) {
        requestedAtMs = nowMs
        prepareAtMs = -1L
        tracksAtMs = -1L
        decoderAtMs = -1L
        nativePreparedAtMs = -1L
        starts = 0
        reported = false
    }

    /** A (re)start of a route: Media3 prepare, or the system player taking the link. */
    fun start(nowMs: Long) {
        if (requestedAtMs < 0) return
        starts++
        if (prepareAtMs < 0) prepareAtMs = nowMs
    }

    fun tracks(nowMs: Long) {
        if (requestedAtMs >= 0 && tracksAtMs < 0) tracksAtMs = nowMs
    }

    fun decoder(nowMs: Long) {
        if (requestedAtMs >= 0 && decoderAtMs < 0) decoderAtMs = nowMs
    }

    fun nativePrepared(nowMs: Long) {
        if (requestedAtMs >= 0 && nativePreparedAtMs < 0) nativePreparedAtMs = nowMs
    }

    /** The one-line summary at first picture; null when already reported or never begun. */
    fun finish(nowMs: Long, route: String): String? {
        if (requestedAtMs < 0 || reported) return null
        reported = true
        fun at(label: String, atMs: Long) = if (atMs >= 0) " $label=+${atMs - requestedAtMs}ms" else ""
        return "Startup ($route): total=${nowMs - requestedAtMs}ms" +
            at("prepare", prepareAtMs) + at("tracks", tracksAtMs) +
            at("decoder", decoderAtMs) + at("nativePrepared", nativePreparedAtMs) +
            " starts=$starts"
    }
}
