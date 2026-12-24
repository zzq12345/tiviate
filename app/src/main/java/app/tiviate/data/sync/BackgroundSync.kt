package app.tiviate.data.sync

import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * Where playlist/guide/library parsing and database writes run: two threads at background
 * priority, so a refresh (startup auto-update above all) yields the CPU to the remote, focus
 * movement and playback on low-end boxes (E900V22C: the remote stuttered while other players
 * stayed smooth). Dispatchers.IO threads run at normal priority and compete with the UI.
 * Two threads: a guide parse and a library load may overlap; each kind is already serialised
 * by its own lock in PlaylistRepository, and EPG parsing itself stays single-threaded.
 */
object BackgroundSync {
    val dispatcher: CoroutineDispatcher = Executors.newFixedThreadPool(2) { r ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            r.run()
        }, "tiviate-sync").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}

/** Runs [block] (blocking download/copy work on a pooled thread) at background priority, restoring it after. */
inline fun <T> atBackgroundPriority(block: () -> T): T {
    val tid = android.os.Process.myTid()
    val before = runCatching { android.os.Process.getThreadPriority(tid) }.getOrDefault(0)
    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
    try {
        return block()
    } finally {
        runCatching { android.os.Process.setThreadPriority(tid, before) }
    }
}
