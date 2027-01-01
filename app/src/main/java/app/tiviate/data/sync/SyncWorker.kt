package app.tiviate.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.tiviate.TiviateApp
import app.tiviate.data.PlaylistUpdate
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Background updates: the guide every run, playlists when their schedule says so
 * (Settings → Playlists → Update playlists), then the airings "Record series" has to book.
 * [KEY_AT_START] marks the run made when Tiviate starts.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as TiviateApp).graph
        val settings = graph.settings.settings.first()
        // shortcut: a single guide that takes over 10 minutes never loads here, only from Settings; these tries end so it can't go on all day.
        if (runAttemptCount >= MAX_TRIES) {
            app.tiviate.data.EventLog.note("Guide", "the background update was stopped $runAttemptCount times: no more tries until the next one")
            return Result.success()
        }
        graph.playlists.scheduledUpdate(settings.playlistUpdate, inputData.getBoolean(KEY_AT_START, false), settings.updateOnStart, forceStart = inputData.getBoolean(KEY_FORCE_START, false), sourcesOnStart = settings.sourceUpdateOnStart, epgOnStart = settings.epgUpdateOnStart, again = runAttemptCount > 0)
        // Record series: the fresh guide's airings are booked here too. They were booked only while Tiviate was open,
        // two days ahead, so on a TV left alone for longer a series stopped recording.
        try {
            app.tiviate.data.record.SeriesRecordings.bookDue(applicationContext)
            app.tiviate.data.record.SportsRecordings.bookDue(applicationContext)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // The update itself went through: a booking that failed is tried again at the next one.
        }
        return Result.success()
    }

    companion object {
        const val KEY_AT_START = "at_start"
        const val KEY_FORCE_START = "force_start"
        private const val MAX_TRIES = 10
    }
}

object SyncScheduler {
    private const val PERIODIC = "tiviate-sync-periodic"
    private const val NOW = "tiviate-sync-now"
    const val STALE_MS = 12 * 3_600_000L
    /** TV start update begins at once: M3U sources and the EPG load automatically on
     *  every start, in the background, so playback is not blocked waiting for them. */
    const val TV_START_DELAY_SEC = 0L
    /** An update that goes on after it was stopped leaves the guides loaded within this time. */
    const val AGAIN_MS = 3 * 3_600_000L

    /**
     * "Update when Tiviate starts": refresh unless it was updated within the last hour. A playlist
     * that never loaded is always fetched.
     */
    fun shouldSyncOnStart(enabled: Boolean, lastSyncAt: Long?, nowMs: Long): Boolean =
        lastSyncAt == null || (enabled && nowMs - lastSyncAt >= 3_600_000L)

    /** Is a playlist last updated at [lastSyncAt] due under [mode]? A playlist that never loaded always is. */
    fun playlistDue(mode: PlaylistUpdate, lastSyncAt: Long?, nowMs: Long, atStart: Boolean, appUpdatedAt: Long): Boolean = when {
        lastSyncAt == null -> true
        // Loaded by an older Tiviate: this version may read more from it (catch-up, DRM, films).
        lastSyncAt < appUpdatedAt -> true
        mode == PlaylistUpdate.ON_START -> atStart && nowMs - lastSyncAt >= 3_600_000L
        else -> nowMs - lastSyncAt >= mode.days * 24 * 3_600_000L
    }

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Background refresh every [hours] (setting "Update every"); changing it reschedules the job. */
    fun schedulePeriodic(context: Context, hours: Int = 12) {
        val h = hours.coerceIn(1, 72).toLong()
        val request = PeriodicWorkRequestBuilder<SyncWorker>(h, TimeUnit.HOURS)
            .setConstraints(network)
            .setInitialDelay(h, TimeUnit.HOURS)
            .addTag("every-${h}h")
            .build()
        val wm = WorkManager.getInstance(context)
        val current = wm.getWorkInfosForUniqueWork(PERIODIC).get().firstOrNull { !it.state.isFinished }
        val policy = if (current != null && "every-${h}h" !in current.tags) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
        wm.enqueueUniquePeriodicWork(PERIODIC, policy, request)
    }

    /** [delaySec]: the start-up refresh waits a little, so downloading the guide doesn't slow the first zaps. */
    fun syncNow(context: Context, atStart: Boolean = false, delaySec: Long = 0, forceStart: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(network)
            .setInitialDelay(delaySec, TimeUnit.SECONDS)
            .setInputData(workDataOf(SyncWorker.KEY_AT_START to atStart, SyncWorker.KEY_FORCE_START to forceStart)).build()
        // Not KEEP: a press landing while the delayed start update was queued (or one was
        // already running, started before a playlist was added) was dropped with its flags.
        // The repository locks serialise the runs, so queueing a second is safe.
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
