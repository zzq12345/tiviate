package app.tiviate.player

/**
 * GitHub #214: live TV that kept playing while Tiviate was out of sight for a while ("Keep playing
 * in the background", or another app/panel over it without the activity stopping) stutters and
 * skips frames on return, catching up through the buffer it built up behind the live edge. Coming
 * back after this long, the live picture is rejoined at the edge with the stale buffer dropped
 * (see Media3Engine.refreshLiveAfterForeground). Shorter interruptions (a dialog, the notification
 * shade, a quick app switch) keep playing untouched: a reload there would be a worse hitch.
 */
internal const val FOREGROUND_REFRESH_AWAY_MS = 15_000L

/**
 * Whether a return to the foreground rejoins the live edge. Only plain live TV that was actually
 * playing: a film, an archive (catch-up), DASH or DRM keep their settled path exactly as it was,
 * a pause or a deliberate rewind keeps its place (a long pause already rejoins on play), a stream
 * already recovering is left to its reconnect, and the AVS software-fallback picture is not
 * restarted (it would not be offered again this tune). [played]: this connection has pictured
 * once, so a channel freshly retuned on return is never restarted a second time.
 */
internal fun shouldRefreshLiveOnForeground(
    awayMs: Long,
    played: Boolean,
    isArchive: Boolean,
    isVod: Boolean,
    isFilm: Boolean,
    hasDrm: Boolean,
    isDash: Boolean,
    isPaused: Boolean,
    rewound: Boolean,
    recovering: Boolean,
    codecFallback: Boolean,
): Boolean =
    awayMs >= FOREGROUND_REFRESH_AWAY_MS && played &&
        !isArchive && !isVod && !isFilm && !hasDrm && !isDash &&
        !isPaused && !rewound && !recovering && !codecFallback
