package app.tiviate.data

import androidx.room.withTransaction
import app.tiviate.core.match.NameEditor
import app.tiviate.core.xtream.XtreamAccount
import app.tiviate.core.xtream.XtreamCredentials
import app.tiviate.core.xtream.XtreamJson
import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.core.xtream.xtreamCredentialsFromM3uUrl
import app.tiviate.data.db.EpgOrigin
import app.tiviate.data.db.EpgSourceEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import app.tiviate.data.db.TiviateDatabase
import app.tiviate.data.db.deleteInBatches
import app.tiviate.data.sync.EpgSyncer
import app.tiviate.data.sync.PlaylistSyncer
import app.tiviate.data.sync.SyncScheduler
import app.tiviate.data.sync.getOrThrow
import app.tiviate.data.tvheadend.TvheadendClient
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

sealed interface SyncProgress {
    data class Channels(val count: Int) : SyncProgress
    data class Guide(val programmes: Int) : SyncProgress
    data class Failed(val message: String) : SyncProgress
    data object Done : SyncProgress
}

/** How one playlist's last channel update ended, for Settings to show after the press (success or the failure's words). */
data class PlaylistUpdateOutcome(
    val playlistId: Long,
    val success: Boolean,
    /** Channels loaded, when the channel load itself worked (also when only the guide after it failed). */
    val channels: Int?,
    /** The failure's words; null when the channel load worked (a guide problem is counted below, not worded here). */
    val message: String?,
    val atMs: Long,
    /** Guide sources that failed after a good channel load (0 when the guide was not part of this update). */
    val failedGuideSources: Int = 0,
)

/** How the last "Update all playlists" ended: its failures used to be swallowed, so the press looked like a no-op. */
data class SyncAllOutcome(
    val okPlaylists: Int,
    val failedPlaylists: Int,
    val failedGuideSources: Int,
    val failedLibraries: Int,
    /** The first failure's words, for the row under the button; null when nothing failed. */
    val message: String?,
    val atMs: Long,
)

class PlaylistRepository(
    private val db: TiviateDatabase,
    private val http: OkHttpClient,
    private val playlistSyncer: PlaylistSyncer,
    private val epgSyncer: EpgSyncer,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Movies & Series (Xtream); loaded in [scope] after the channels, so nothing waits for them. */
    private val librarySyncer: app.tiviate.data.sync.LibrarySyncer? = null,
    private val scope: kotlinx.coroutines.CoroutineScope? = null,
    /** When this version of Tiviate was installed: playlists loaded before that are loaded again once. */
    private val appUpdatedAt: () -> Long = { 0L },
    /** "Tidier channel names" (Settings, off by default). */
    private val plainNames: suspend () -> Boolean = { false },
    /** How long Delete waits for a playlist update to finish before it deletes anyway (GitHub #90). */
    private val deleteWaitMs: Long = 10_000,
    private val stalker: app.tiviate.data.stalker.StalkerPortal = app.tiviate.data.stalker.StalkerPortal(http),
) {
    /**
     * Playlists being deleted leave the list at once: a 174,000-channel playlist took long enough to delete that Delete
     * seemed to do nothing, and tapping it again started a second delete (GitHub #164).
     */
    private val deleting = kotlinx.coroutines.flow.MutableStateFlow<Set<Long>>(emptySet())

    val playlists: Flow<List<PlaylistEntity>> = kotlinx.coroutines.flow.combine(db.playlists().observeAll(), deleting) { all, gone ->
        if (gone.isEmpty()) all else all.filter { it.id !in gone }
    }

    /**
     * One writer at a time per kind: overlapping playlist loads would delete each other's freshly written channels
     * (stale-stamp cleanup), overlapping guide loads would write into the same next guide generation. Each kind has
     * its own lock, so a big guide (or a long Movies & Series list) still downloading never holds up loading or
     * deleting a playlist (GitHub #90: a new playlist sat on "Connecting to your provider" and Delete did nothing).
     */
    private val syncLock = Mutex()
    private val guideLock = Mutex()
    private val libraryLock = Mutex()

    /**
     * What the update locks are doing, for Settings: a press that lands behind the start-up update (or another
     * playlist's) used to sit in [syncLock]'s queue with nothing on screen saying so, and the row's own busy flag
     * reset on leaving Settings, so a second press queued a second full update. Counts per playlist, because the
     * same playlist can be queued twice. These only report; the locks and their order are unchanged.
     */
    private val _playlistUpdateQueued = MutableStateFlow<Map<Long, Int>>(emptyMap())
    /** Playlists waiting for the channel lock, by id: how many updates of each are queued. */
    val playlistUpdateQueued: StateFlow<Map<Long, Int>> = _playlistUpdateQueued
    private val _playlistUpdateRunning = MutableStateFlow<Map<Long, Int>>(emptyMap())
    /** Playlists whose channels are loading now (the lock is theirs), by id. */
    val playlistUpdateRunning: StateFlow<Map<Long, Int>> = _playlistUpdateRunning
    private val _lastPlaylistUpdate = MutableStateFlow<Map<Long, PlaylistUpdateOutcome>>(emptyMap())
    /** Each playlist's last finished channel update, success or failure, kept for Settings to show. */
    val lastPlaylistUpdate: StateFlow<Map<Long, PlaylistUpdateOutcome>> = _lastPlaylistUpdate
    private val _guideUpdateQueued = MutableStateFlow(0)
    /** Guide updates waiting for the guide lock; [guideProgress] only covers the one actually downloading. */
    val guideUpdateQueued: StateFlow<Int> = _guideUpdateQueued
    private val _syncAllActive = MutableStateFlow(0)
    /** "Update all playlists" runs queued or running, so its row stays busy across leaving Settings. */
    val syncAllActive: StateFlow<Int> = _syncAllActive
    private val _lastSyncAll = MutableStateFlow<SyncAllOutcome?>(null)
    /** How the last "Update all playlists" ended, failures included. */
    val lastSyncAll: StateFlow<SyncAllOutcome?> = _lastSyncAll

    private fun bump(flow: MutableStateFlow<Map<Long, Int>>, ids: Collection<Long>, delta: Int) {
        if (ids.isEmpty()) return
        flow.update { cur ->
            val next = cur.toMutableMap()
            for (id in ids) {
                val n = (next[id] ?: 0) + delta
                if (n <= 0) next.remove(id) else next[id] = n
            }
            next
        }
    }

    /** [syncLock] with [ids] reported queued, then running; a cancelled waiter leaves the queue count as it found it. */
    private suspend fun <T> withPlaylistLock(ids: Collection<Long>, block: suspend () -> T): T {
        bump(_playlistUpdateQueued, ids, 1)
        var acquired = false
        try {
            return syncLock.withLock {
                acquired = true
                bump(_playlistUpdateQueued, ids, -1)
                bump(_playlistUpdateRunning, ids, 1)
                try { block() } finally { bump(_playlistUpdateRunning, ids, -1) }
            }
        } finally {
            if (!acquired) bump(_playlistUpdateQueued, ids, -1)
        }
    }

    /** [guideLock] with the wait reported in [guideUpdateQueued]. */
    private suspend fun <T> withGuideLock(block: suspend () -> T): T {
        _guideUpdateQueued.update { it + 1 }
        var acquired = false
        try {
            return guideLock.withLock {
                acquired = true
                _guideUpdateQueued.update { it - 1 }
                block()
            }
        } finally {
            if (!acquired) _guideUpdateQueued.update { it - 1 }
        }
    }

    private fun recordOutcome(playlistId: Long, success: Boolean, channels: Int?, message: String?, failedGuideSources: Int = 0) {
        _lastPlaylistUpdate.update { it + (playlistId to PlaylistUpdateOutcome(playlistId, success, channels, message, clock(), failedGuideSources)) }
    }

    suspend fun get(id: Long): PlaylistEntity? = db.playlists().get(id)

    suspend fun addM3uUrl(name: String, url: String, epgUrl: String?, userAgent: String?): Long =
        db.playlists().insert(
            PlaylistEntity(name = name, type = PlaylistType.M3U_URL, url = url.trim(), epgUrl = epgUrl.blankToNull(), userAgent = userAgent.blankToNull()),
        )

    suspend fun addM3uFile(name: String, uri: String, epgUrl: String?): Long =
        db.playlists().insert(PlaylistEntity(name = name, type = PlaylistType.M3U_FILE, url = uri, epgUrl = epgUrl.blankToNull()))

    /** Welcome → "Try free demo channels": the open movies in assets/demo.m3u, removed like any playlist. */
    suspend fun addDemo(name: String): Long = addM3uFile(name, DEMO_URI, null)

    /** [backups]: the provider's other addresses, as typed ([app.tiviate.core.xtream.XtreamServers.parse]). */
    suspend fun addXtream(name: String, creds: XtreamCredentials, preferHls: Boolean, userAgent: String? = null, backups: String? = null): Long =
        db.playlists().insert(
            PlaylistEntity(
                name = name,
                type = PlaylistType.XTREAM,
                xtreamServer = XtreamUrls.normalizeServer(creds.server),
                xtreamUser = creds.username.trim(),
                xtreamPass = creds.password,
                preferHls = preferHls,
                userAgent = userAgent.blankToNull(),
                xtreamBackupServers = backupList(backups),
            ),
        )

    private fun backupList(text: String?) = app.tiviate.core.xtream.XtreamServers.parse(text).joinToString(", ").ifEmpty { null }

    /** A Stalker portal: its address (as the provider wrote it) and the MAC address the provider registered. */
    /** [box]: the serial number and device ID some portals check ([app.tiviate.data.stalker.StalkerBox]), or null. */
    suspend fun addStalker(name: String, portal: String, mac: String, userAgent: String? = null, box: String? = null): Long =
        db.playlists().insert(
            PlaylistEntity(name = name, type = PlaylistType.STALKER, url = portal.trim(), xtreamUser = mac, xtreamPass = box, userAgent = userAgent.blankToNull()),
        )

    suspend fun updateStalker(id: Long, name: String, portal: String, mac: String, userAgent: String?, box: String? = null) = edit(id) {
        it.copy(name = name.trim().ifEmpty { it.name }, url = portal.trim(), xtreamUser = mac, xtreamPass = box, userAgent = userAgent.blankToNull())
    }

    /**
     * A Tvheadend server: its address in [PlaylistEntity.url], its login in the Xtream columns (no migration).
     * A blank username is a server that lets anyone in. It has no films or series, so those stay off.
     */
    suspend fun addTvheadend(name: String, server: String, username: String, password: String, userAgent: String? = null): Long =
        db.playlists().insert(
            PlaylistEntity(
                name = name,
                type = PlaylistType.TVHEADEND,
                url = TvheadendClient.normalizeServer(server),
                xtreamUser = username.trim().ifEmpty { null },
                xtreamPass = password.ifEmpty { null },
                userAgent = userAgent.blankToNull(),
                loadMovies = false,
                loadSeries = false,
            ),
        )

    /** A blank User-Agent clears it. A new server address drops the old guide link; the next sync finds the new one. */
    suspend fun updateTvheadend(id: Long, name: String, server: String, username: String, password: String, userAgent: String? = null) = edit(id) {
        val address = TvheadendClient.normalizeServer(server)
        it.copy(
            name = name.trim().ifEmpty { it.name },
            url = address,
            xtreamUser = username.trim().ifEmpty { null },
            xtreamPass = password.ifEmpty { null },
            userAgent = userAgent.blankToNull(),
            detectedEpgUrl = if (address == it.url) it.detectedEpgUrl else null,
        )
    }

    /** Saves edited details; the next sync uses them (favorites and history follow the channels' stable keys). */
    suspend fun updateM3uUrl(id: Long, name: String, url: String, epgUrl: String?, userAgent: String?) = db.withTransaction {
        edit(id) {
            val guide = epgUrl.blankToNull()
            val guideChanged = guide != it.epgUrl
            it.copy(
                name = name.trim().ifEmpty { it.name }, url = url.trim(), epgUrl = guide, userAgent = userAgent.blankToNull(),
                epgSourceId = if (guideChanged) null else it.epgSourceId,
                autoEpgSourceId = if (guideChanged) null else it.autoEpgSourceId,
            )
        }
        // A panel link's (get.php) films and series play with its login only. A link without one takes them away now:
        // the next library update may fail and would leave titles that cannot play.
        if (xtreamCredentialsFromM3uUrl(url.trim()) == null) { db.vod().deleteMovies(id); db.vod().deleteSeries(id) }
    }

    /** Names editor: saves the lists and renames the playlist's channels right away. */
    suspend fun setNameEditor(id: Long, prefixes: String?, suffixes: String?) {
        edit(id) { it.copy(namePrefixes = prefixes.blankToNull(), nameSuffixes = suffixes.blankToNull()) }
        val p = db.playlists().get(id) ?: return
        renameAll(p, plainNames())
    }

    /**
     * "Tidier channel names" turned on or off ([on]): every playlist's names again (renames kept), and the rows that
     * only separate the list ("##### UK SPORTS #####") hidden, or shown again.
     */
    suspend fun applyPlainNames(on: Boolean) {
        for (p in db.playlists().all()) {
            renameAll(p, on)
            db.channels().nameRows(p.id).filter { NameEditor.isSeparator(it.originalName ?: it.name) }.map { it.id }
                .chunked(900).forEach { db.channels().setSeparatorsHidden(p.id, on, it) } // IN (:ids): 999-variable limit
        }
    }

    /** What to load from a playlist (Live TV, Movies, Series); the next update follows it. */
    suspend fun setLoad(id: Long, live: Boolean, movies: Boolean, series: Boolean) = edit(id) { it.copy(loadLive = live, loadMovies = movies, loadSeries = series) }

    /** "Match guides more loosely" turned on or off: every playlist's channels matched to their guides again. */
    suspend fun relinkGuides(loose: Boolean, idOnly: Boolean) {
        for (p in db.playlists().all()) app.tiviate.data.sync.EpgLinker(db, clock, loose, idOnly).relink(p.id)
    }

    private suspend fun renameAll(p: PlaylistEntity, plain: Boolean) {
        val pre = NameEditor.parse(p.namePrefixes)
        val suf = NameEditor.parse(p.nameSuffixes)
        db.withTransaction {
            for (row in db.channels().nameRows(p.id)) {
                if (row.renamed) continue
                val cleaned = NameEditor.clean(row.originalName ?: row.name, pre, suf, plain)
                if (cleaned != row.name) db.channels().setName(row.id, cleaned, renamed = false)
            }
        }
    }

    suspend fun updateM3uFile(id: Long, name: String, uri: String, epgUrl: String?) = edit(id) {
        val guide = epgUrl.blankToNull()
        val guideChanged = guide != it.epgUrl
        it.copy(
            name = name.trim().ifEmpty { it.name }, url = uri, epgUrl = guide,
            epgSourceId = if (guideChanged) null else it.epgSourceId,
            autoEpgSourceId = if (guideChanged) null else it.autoEpgSourceId,
        )
    }

    /** [preferHls] / [userAgent] null = keep as is; a blank User-Agent clears it. */
    suspend fun updateXtream(id: Long, name: String, creds: XtreamCredentials, preferHls: Boolean? = null, userAgent: String? = null, backups: String? = null) = edit(id) {
        it.copy(
            name = name.trim().ifEmpty { it.name },
            xtreamServer = XtreamUrls.normalizeServer(creds.server),
            xtreamUser = creds.username.trim(),
            xtreamPass = creds.password,
            preferHls = preferHls ?: it.preferHls,
            userAgent = if (userAgent == null) it.userAgent else userAgent.blankToNull(),
            xtreamBackupServers = if (backups == null) it.xtreamBackupServers else backupList(backups),
        )
    }

    private suspend fun edit(id: Long, change: (PlaylistEntity) -> PlaylistEntity) {
        val p = db.playlists().get(id) ?: return
        db.playlists().update(change(p).copy(lastError = null))
    }

    /**
     * Playlist first, then (unless [includeGuide] is off) its guide. Guide failures are
     * recorded per source and never fail the playlist. "Update now" on a playlist passes
     * includeGuide = false: an immediate programme-source update must not drag a whole
     * EPG download behind it — the guide has its own update. First loads and switching
     * keep the guide, so a new playlist is never left guideless.
     */
    fun sync(playlistId: Long, includeGuide: Boolean = true): Flow<SyncProgress> = channelFlow {
        send(SyncProgress.Channels(0))
        var channels: Int? = null
        try {
            // Queued behind another update, this waits in withPlaylistLock: playlistUpdateQueued says so on screen,
            // where Channels(0) alone looked like a load that had started and stalled at nothing.
            val loaded = withPlaylistLock(listOf(playlistId)) { playlistSyncer.sync(playlistId) { trySend(SyncProgress.Channels(it)) } }
            channels = loaded.channels
            var failedGuideSources = 0
            if (includeGuide) {
                send(SyncProgress.Guide(0))
                val guide = withGuideLock { epgSyncer.syncForPlaylist(playlistId) { trySend(SyncProgress.Guide(it)) } }
                // A guide source failing is a result, not an exception: without this the update read as a clean Done
                // even when every guide source had failed (their errors sit in the source list).
                failedGuideSources = guide.failedSources
            }
            recordOutcome(playlistId, success = true, channels = channels, message = null, failedGuideSources = failedGuideSources)
            send(SyncProgress.Done)
            EventLog.note("Playlist", "$playlistId loaded")
            syncLibraryLater(playlistId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventLog.note("Playlist", "$playlistId failed: ${e.message ?: e.javaClass.simpleName}")
            recordOutcome(playlistId, success = false, channels = channels, message = e.message ?: e.javaClass.simpleName)
            send(SyncProgress.Failed(e.message ?: "Sync failed"))
        }
    }

    /** Why a playlist's films or series last failed to load, by playlist. */
    val libraryProblems: kotlinx.coroutines.flow.StateFlow<Map<Long, String>> =
        librarySyncer?.problems ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap())

    /** Loads Movies & Series again in the background (the empty tab's Try again). */
    fun reloadLibrary(playlistId: Long) = syncLibraryLater(playlistId)

    private fun syncLibraryLater(playlistId: Long) {
        val syncer = librarySyncer ?: return
        scope?.launch { libraryLock.withLock { runCatching { syncer.sync(playlistId) } } }
    }

    suspend fun refreshGuide(playlistId: Long) = withGuideLock { epgSyncer.syncForPlaylist(playlistId) }

    /**
     * "Update guide now" in Settings: every listed source, not only the active playlist's.
     * A guide belonging to another playlist (or an active playlist set to no EPG) used to
     * stay "Not updated yet" while the button appeared to do nothing.
     */
    suspend fun refreshAllGuides() = withGuideLock {
        // Every playlist (a turned-off one included) and every listed source, then every
        // playlist re-paired with its automatic/manual EPG choice for display.
        epgSyncer.syncPlaylists(db.playlists().all().map { it.id }, allSources = true, relinkAll = true)
    }

    /** The guide update running now (any of them: Settings, the daily one, a playlist's), null when none. */
    val guideProgress get() = epgSyncer.progress

    /** The playlist's channels only (a restore applies its channel choices to them; the guide can come later). */
    suspend fun syncChannels(playlistId: Long) = withPlaylistLock(listOf(playlistId)) {
        try {
            playlistSyncer.sync(playlistId) {}.also { recordOutcome(playlistId, success = true, channels = it.channels, message = null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordOutcome(playlistId, success = false, channels = null, message = e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    /** After a restore: each playlist's guide and Movies & Series, in the background. */
    fun loadGuidesAndLibraries() {
        scope?.launch { for (p in db.playlists().all()) { runCatching { refreshGuide(p.id) }; syncLibraryLater(p.id) } }
    }

    private val guideLastsUntil = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /**
     * Providers often publish the guide one day at a time. When what is stored ends within 3 hours,
     * fetch it again — at most once an hour — so tomorrow appears as soon as the provider has it.
     */
    suspend fun refreshGuideIfRunningOut(playlistId: Long): Boolean {
        val now = clock()
        // Finding the guide's end scans the whole programme table; once it is known to last, skip until then.
        if (now < (guideLastsUntil[playlistId] ?: 0L)) return false
        // This playlist's sources only: another playlist's long guide used to vouch for this one.
        val latest = db.epg().sourcesFor(playlistId).mapNotNull { db.epg().latestStopForSource(it.id) }.maxOrNull() ?: return false
        if (latest > now + 3 * 3_600_000L) { guideLastsUntil[playlistId] = latest - 3 * 3_600_000L; return false }
        val lastUpdate = db.epg().sourcesFor(playlistId).mapNotNull { it.lastSyncAt }.maxOrNull() ?: 0L
        if (now - lastUpdate < 3_600_000L) return false
        runCatching { refreshGuide(playlistId) }
        return true
    }

    val epgSources = db.epg().observeSources()

    suspend fun addEpgSource(url: String): Long {
        val clean = url.trim()
        // The same link is already listed (a playlist's guide, or added before): share
        // that one row — downloaded once — instead of adding a duplicate.
        val existing = db.epg().allSources().firstOrNull {
            app.tiviate.data.sync.EpgUrls.key(it.url) == app.tiviate.data.sync.EpgUrls.key(clean)
        }
        if (existing != null) {
            if (!existing.enabled) db.epg().updateSource(existing.copy(enabled = true))
            epgSyncer.clearFailureBackoff(existing.id) // the viewer just asked for this link again
            return existing.id
        }
        // The host only: a link with a login in it must not put the credentials in the list.
        val name = clean.substringAfter("://").substringBefore('/').substringAfter('@').ifBlank { "Guide" }
        val priority = (db.epg().observeSources().first().filter { it.origin == EpgOrigin.MANUAL }.maxOfOrNull { it.priority } ?: -1) + 1
        return db.epg().insertSource(EpgSourceEntity(url = clean, name = name, origin = EpgOrigin.MANUAL, priority = priority))
    }

    /**
     * A playlist's EPG choice: null automatic (its own guide plus added links), -1 no EPG,
     * otherwise the one listed source to use. Channels relink at once; choosing Automatic
     * again also undoes a deleted own guide.
     */
    suspend fun setPlaylistEpgChoice(playlistId: Long, sourceId: Long?, loose: Boolean = false, idOnly: Boolean = false) {
        val playlist = db.playlists().get(playlistId) ?: return
        if (sourceId != null && sourceId > 0) {
            db.epg().source(sourceId)?.takeIf { !it.enabled }?.let { db.epg().updateSource(it.copy(enabled = true)) }
            epgSyncer.clearFailureBackoff(sourceId) // chosen by hand: not held back by past failures
        }
        db.playlists().setEpgChoice(playlistId, sourceId)
        if (sourceId == null && playlist.autoEpgSourceId == -1L) db.playlists().setAutoEpgSource(playlistId, null)
        app.tiviate.data.sync.EpgLinker(db, clock, loose, idOnly).relink(playlistId)
    }

    suspend fun renameEpgSource(id: Long, name: String) {
        val clean = name.trim().takeIf { it.isNotEmpty() } ?: return
        db.epg().source(id)?.let { db.epg().updateSource(it.copy(name = clean)) }
    }

    /**
     * Turns a guide source off or on, also the playlist's own (GitHub #54: its guide kept the channels from the one
     * the viewer added). The channels are linked again at once; an updated guide follows on the next update.
     */
    suspend fun setEpgSourceEnabled(id: Long, enabled: Boolean, loose: Boolean = false, idOnly: Boolean = false) {
        db.epg().source(id)?.let { db.epg().updateSource(it.copy(enabled = enabled)) }
        if (enabled) epgSyncer.clearFailureBackoff(id)
        relinkGuides(loose, idOnly)
    }

    /** Moves an added guide link one place up or down: when two links have the same channel, the higher one wins. */
    suspend fun moveEpgSource(id: Long, up: Boolean) {
        val manual = db.epg().observeSources().first().filter { it.origin == EpgOrigin.MANUAL }.toMutableList()
        val i = manual.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in manual.indices) return
        java.util.Collections.swap(manual, i, j)
        db.withTransaction { manual.forEachIndexed { k, s -> db.epg().setSourcePriority(s.id, k) } }
    }

    /** "Clear guide data": every programme goes and the guide loads again from scratch. */
    suspend fun clearGuide(playlistId: Long) = withGuideLock {
        val sources = db.epg().observeSources().first()
        db.withTransaction { sources.forEach { db.epg().deleteProgrammes(it.id) } }
        sources.forEach { s -> db.epg().source(s.id)?.let { db.epg().updateSource(it.copy(lastSyncAt = null)) } }
        // Every source was cleared, so every playlist's guide loads again (not only this one,
        // which left the others showing "Not updated yet").
        epgSyncer.syncPlaylists(db.playlists().all().map { it.id }, allSources = true, relinkAll = true)
    }

    /**
     * Deletes any listed EPG source — a playlist's own guide included; the playlists
     * themselves stay. Playlists that used it lose it (a deleted own guide is not
     * recreated on the next update) and their channels relink to what remains.
     */
    suspend fun deleteEpgSource(id: Long, loose: Boolean = false, idOnly: Boolean = false) {
        val source = db.epg().source(id) ?: return
        val affectedIds = db.playlists().all().filter { app.tiviate.data.sync.EpgUrls.uses(it, source) }.map { it.id } +
            db.channels().playlistsLinkedToSource(id)
        val affected = affectedIds.distinct().mapNotNull { db.playlists().get(it) }
        db.withTransaction {
            db.epg().deleteProgrammes(id)
            db.epg().deleteChannels(id)
            db.epg().deleteSource(id)
            db.channels().clearEpgRefsOfSource(id)
            db.channels().clearEpgOverridesOfSource(id)
            for (p in db.playlists().all()) {
                // A playlist that had picked this source falls back to automatic (as a
                // choice pointing at a gone source does), not to no EPG at all.
                if (p.epgSourceId == id) db.playlists().setEpgChoice(p.id, null)
                if (p.autoEpgSourceId == id) db.playlists().setAutoEpgSource(p.id, -1L)
            }
        }
        affected.forEach { app.tiviate.data.sync.EpgLinker(db, clock, loose, idOnly).relink(it.id) }
    }

    suspend fun channelCount(playlistId: Long): Int = db.channels().count(playlistId)

    /** "Turn off": the playlist stays with its channels but is not updated, offered for switching or used as a backup. */
    suspend fun setEnabled(playlistId: Long, on: Boolean) = db.playlists().setEnabled(playlistId, on)

    /** Moves a playlist one place up or down in Settings and in the playlist switcher. */
    suspend fun move(playlistId: Long, up: Boolean) = db.withTransaction {
        val list = db.playlists().all().toMutableList()
        val i = list.indexOfFirst { it.id == playlistId }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return@withTransaction
        java.util.Collections.swap(list, i, j)
        // Negative positions: playlists added later (position 0) still come last.
        list.forEachIndexed { k, p -> db.playlists().setSortIndex(p.id, k - list.size) }
    }

    suspend fun clearHistory(playlistId: Long) = db.history().clear(playlistId)

    /** TV "Clear channels": all recent-channel records, without touching playlists, channels or favourites. */
    suspend fun clearAllHistory() = db.history().clearAll()

    suspend fun syncAll() {
        _syncAllActive.update { it + 1 }
        try {
            val enabled = db.playlists().all().filter { it.enabled }.map { it.id }
            var ok = 0
            var firstFailure: String? = null
            // One playlist failing still never stops the rest, but it is no longer silent: counted here, kept per
            // playlist in lastPlaylistUpdate, and logged. Cancellation is not a failure to swallow either: it used
            // to be caught per playlist and the run carried on through every remaining phase.
            withPlaylistLock(enabled) {
                for (id in enabled) {
                    try {
                        val loaded = playlistSyncer.sync(id)
                        ok++
                        recordOutcome(id, success = true, channels = loaded.channels, message = null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val words = e.message ?: e.javaClass.simpleName
                        if (firstFailure == null) firstFailure = words
                        recordOutcome(id, success = false, channels = null, message = words)
                        EventLog.note("Playlist", "$id failed (update all): $words")
                    }
                }
            }
            // No guide phase: "Update all playlists" updates programme sources only.
            // The EPG updates on its own schedule and from its own "Update guide now";
            // dragging every guide behind a playlist press made it take minutes.
            val failedGuideSources = 0
            var failedLibraries = 0
            libraryLock.withLock {
                for (id in enabled) {
                    try {
                        librarySyncer?.sync(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failedLibraries++
                        if (firstFailure == null) firstFailure = e.message ?: e.javaClass.simpleName
                        EventLog.note("Library", "$id failed (update all): ${e.message ?: e.javaClass.simpleName}")
                    }
                }
            }
            _lastSyncAll.value = SyncAllOutcome(
                okPlaylists = ok,
                failedPlaylists = enabled.size - ok,
                failedGuideSources = failedGuideSources,
                failedLibraries = failedLibraries,
                message = firstFailure,
                atMs = clock(),
            )
            EventLog.note("Playlist", "Update all: $ok/${enabled.size} playlist(s) updated (programme sources only)")
        } finally {
            _syncAllActive.update { it - 1 }
        }
    }

    /**
     * The scheduled update (background job, and once when Tiviate starts): playlists that are due
     * under [mode], then the guide. At start the guide only updates when [guideOnStart] is on and it
     * is over an hour old, or when a playlist was just reloaded.
     */
    suspend fun scheduledUpdate(
        mode: PlaylistUpdate,
        atStart: Boolean,
        guideOnStart: Boolean,
        forceStart: Boolean = false,
        sourcesOnStart: Boolean = true,
        epgOnStart: Boolean = true,
    ) {
        val enabled = db.playlists().all().filter { it.enabled }
        val now = clock()
        val startUpdate = forceStart && atStart
        // TV start: every programme source updates, whatever schedule was picked,
        // unless its own start switch is off (the EPG switch is separate).
        val due = when {
            startUpdate && sourcesOnStart -> enabled
            startUpdate -> emptyList()
            else -> enabled.filter { SyncScheduler.playlistDue(mode, it.lastSyncAt, now, atStart, appUpdatedAt()) }
        }
        // Only playlists that did reload bring the guide along: one whose server is gone stays due, and its failed reload
        // made every start and every return from the home screen download all the guides again (Fire TV reports 280–295).
        if (startUpdate) EventLog.note(
            "Update",
            "Start update: ${if (sourcesOnStart) "${due.size} programme source(s)" else "programme sources off"}" +
                ", EPG ${if (epgOnStart) "on" else "off"} (background)",
        )
        // One source failing never stops the others, the EPG, or playback: failures are
        // noted in the event log and the old channels/guide stay in place.
        // Reported queued/running like a manual press: this start-up run holding the lock is exactly what a manual
        // "Update now" queues behind, and its outcome is what Settings shows for that playlist afterwards.
        val reloaded = withPlaylistLock(due.map { it.id }) {
            due.filter { p ->
                try {
                    val loaded = playlistSyncer.sync(p.id)
                    recordOutcome(p.id, success = true, channels = loaded.channels, message = null)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    recordOutcome(p.id, success = false, channels = null, message = e.message ?: e.javaClass.simpleName)
                    if (startUpdate) EventLog.note("Update", "Source \"${p.name}\" failed: ${e.message ?: e.javaClass.simpleName}")
                    false
                }
            }
        }
        // TV start: the EPG updates too, even if no playlist reloaded or it was updated
        // recently — unless its own start switch is off. This is never throttled by how
        // recent the last success was; the only hold-back is failure backoff for a source
        // that has failed repeatedly in this process (see EpgFailureBackoff), and a manual
        // "Update guide now" always tries every source.
        if ((startUpdate && epgOnStart) || (!startUpdate && (!atStart || reloaded.isNotEmpty() || SyncScheduler.shouldSyncOnStart(guideOnStart, oldestGuideUpdate(enabled), now)))) {
            withGuideLock {
                try {
                    epgSyncer.syncPlaylists(enabled.map { it.id }, respectFailureBackoff = true) // shared guide links download once
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (startUpdate) EventLog.note("Update", "EPG update failed: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
        if (startUpdate) EventLog.note("Update", "Start update done: ${reloaded.size}/${due.size} source(s) updated")
        libraryLock.withLock { for (p in reloaded) runCatching { librarySyncer?.sync(p.id) } }
    }

    /** Is there anything for the start-up update to do? */
    suspend fun needsStartSync(mode: PlaylistUpdate, guideOnStart: Boolean): Boolean {
        val enabled = db.playlists().all().filter { it.enabled }
        val now = clock()
        return enabled.any { SyncScheduler.playlistDue(mode, it.lastSyncAt, now, atStart = true, appUpdatedAt()) } ||
            (enabled.isNotEmpty() && SyncScheduler.shouldSyncOnStart(guideOnStart, oldestGuideUpdate(enabled), now))
    }

    /** When the least recently updated guide source of these playlists was updated; null if one never was. */
    private suspend fun oldestGuideUpdate(playlists: List<PlaylistEntity>): Long? {
        val sources = playlists.flatMap { db.epg().sourcesFor(it.id) }.filter { it.enabled }
        if (sources.isEmpty()) return playlists.minOfOrNull { it.lastSyncAt ?: return null }
        // A source that keeps failing (HTTP 512 on a Fire TV, reports 283–295) never gets a newer time: it isn't counted while
        // others work, or every start and wake downloaded all the other guides again. The scheduled update still tries it.
        return sources.filter { it.lastError == null }.ifEmpty { sources }.minOf { it.lastSyncAt ?: return null }
    }

    /**
     * Waits for a playlist load that may be writing this playlist's channels, but not for ever: one that hangs (a
     * stuck link, a picture picked as the playlist file) must not leave a playlist that can't be deleted (GitHub #90).
     * A load that ends after the delete leaves nothing behind (the syncers check that their playlist still exists).
     */
    suspend fun delete(playlistId: Long) {
        // A second tap while it runs starts no second delete.
        if (playlistId in deleting.getAndUpdate { it + playlistId }) return
        try { deleteOnce(playlistId) } finally { deleting.update { it - playlistId } }
    }

    private suspend fun deleteOnce(playlistId: Long) {
        // The playlist row first, in one short write: it stays deleted even if Tiviate is closed a moment later, and a load
        // still running sees it gone. Its channels, films and guide follow in small writes; what a close cuts off there is
        // cleared at the next start (deleteLeftovers). GitHub #217: all in one write, a 780 000-channel playlist kept the
        // database busy (adding a playlist waited) and closing Tiviate meanwhile brought the playlist back.
        val guide = db.epg().autoSource(playlistId)?.id
        db.playlists().delete(playlistId)
        // tryLock, not lock() inside a timeout: a timeout landing just after lock() succeeded would keep the lock.
        val started = System.nanoTime()
        var locked = syncLock.tryLock()
        while (!locked && System.nanoTime() - started < deleteWaitMs * 1_000_000) {
            kotlinx.coroutines.delay(50)
            locked = syncLock.tryLock()
        }
        if (!locked) EventLog.note("Playlist", "$playlistId deleted while a load was still running")
        try {
            deleteRows(playlistId, guide)
        } finally {
            if (locked) syncLock.unlock()
        }
    }

    /**
     * What a cut-off delete left (Tiviate closed while a big playlist's rows were going): rows of playlists and guides that
     * are gone. Run once at start, in the background. Each is checked again just before it goes: a playlist or guide added
     * meanwhile keeps its rows.
     */
    suspend fun deleteLeftovers() = withContext(Dispatchers.IO) {
        val sql = db.openHelper.readableDatabase
        val live = db.playlists().all().mapTo(HashSet()) { it.id }
        val gone = HashSet<Long>()
        for (table in listOf("channel", "movie", "series")) distinctIds(sql, table, "playlistId").filterTo(gone) { it > 0 && it !in live }
        val cleared = gone.count { id -> db.playlists().get(id) == null && run { deleteRows(id, db.epg().autoSource(id)?.id); true } }
        // A playlist's own guide whose playlist is gone (its delete stopped before the guide went).
        val autoGuides = ArrayList<Pair<Long, Long>>()
        sql.query("SELECT id, playlistId FROM epg_source WHERE origin = 'AUTO' AND playlistId IS NOT NULL").use { c -> while (c.moveToNext()) autoGuides += c.getLong(0) to c.getLong(1) }
        for ((src, owner) in autoGuides) if (owner !in live && db.playlists().get(owner) == null) deleteGuide(src)
        // Programmes a guide load wrote after its source was deleted.
        val sources = HashSet<Long>()
        sql.query("SELECT id FROM epg_source").use { c -> while (c.moveToNext()) sources += c.getLong(0) }
        for (id in distinctIds(sql, "programme", "sourceId").filter { it !in sources }) if (db.epg().source(id) == null) db.deleteInBatches("programme", "sourceId", id)
        if (cleared > 0) EventLog.note("Playlist", "Cleared what $cleared deleted playlist(s) left behind")
    }

    /** The playlist's rows: the big tables a few thousand rows per write, so other writes (a new playlist) get in between. */
    private suspend fun deleteRows(playlistId: Long, guide: Long?) = withContext(Dispatchers.IO) {
        // Other playlists may share this guide row: it stays for them (detached in the transaction below).
        val sharedGuide = guide != null && db.playlists().all().any {
            it.id != playlistId && (it.autoEpgSourceId == guide || it.epgSourceId == guide)
        }
        if (!sharedGuide) guide?.let { deleteGuide(it) }
        db.deleteInBatches("channel", "playlistId", playlistId)
        db.deleteInBatches("movie", "playlistId", playlistId)
        db.deleteInBatches("series", "playlistId", playlistId)
        db.withTransaction {
            db.epg().autoSource(playlistId)?.let { src ->
                // Other playlists may share this guide row: it stays for them.
                val shared = db.playlists().all().any {
                    it.id != playlistId && (it.autoEpgSourceId == src.id || it.epgSourceId == src.id)
                }
                if (shared) {
                    db.epg().detachSource(src.id)
                } else {
                    db.epg().deleteProgrammes(src.id)
                    db.epg().deleteChannels(src.id)
                    db.epg().deleteSource(src.id)
                }
            }
            db.channels().deleteAll(playlistId)
            db.vod().deleteMovies(playlistId)
            db.vod().deleteSeries(playlistId)
            db.vod().clearProgress(playlistId)
            db.vod().clearMarks(playlistId)
            db.vod().uncache(LibraryRepository.SERIES_INFO, "$playlistId|")
            db.vod().uncache(LibraryRepository.VOD_INFO, "$playlistId|")
            db.vod().uncache(LibraryRepository.NEXT_UP, "$playlistId:")
            db.vod().clearPrefs(playlistId)
            db.organise().clearMembersOfPlaylist(playlistId)
            db.organise().clearCustomGroups(playlistId)
            db.organise().clearGroupPrefs(playlistId)
            db.favorites().clear(playlistId)
            db.history().clear(playlistId)
            db.playlists().delete(playlistId)
        }
    }

    /** [column]'s values in [table], one index step each (a scan of millions of programmes is seconds on a TV). */
    private fun distinctIds(sql: androidx.sqlite.db.SupportSQLiteDatabase, table: String, column: String): List<Long> {
        val out = ArrayList<Long>()
        var last = Long.MIN_VALUE
        while (true) {
            last = sql.query("SELECT `$column` FROM `$table` WHERE `$column` > ? ORDER BY `$column` LIMIT 1", arrayOf<Any?>(last))
                .use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: break
            out += last
        }
        return out
    }

    private suspend fun deleteGuide(sourceId: Long) {
        db.deleteInBatches("programme", "sourceId", sourceId)
        db.withTransaction {
            db.epg().deleteChannels(sourceId)
            db.epg().deleteSource(sourceId)
        }
    }

    suspend fun xtreamAccount(playlistId: Long): XtreamAccount? = withContext(Dispatchers.IO) {
        val p = db.playlists().get(playlistId) ?: return@withContext null
        if (p.type == PlaylistType.STALKER) {
            return@withContext stalker.expires(p.url ?: return@withContext null, p.xtreamUser ?: return@withContext null, p.userAgent, p.xtreamPass)
                ?.let { XtreamAccount(status = null, expiresAtMs = it, maxConnections = null, activeConnections = null, authorized = true, allowedFormats = emptyList()) }
        }
        // Report 292: an M3U link with the panel's login in it (get.php?username=…) is the same account: its expiry too.
        val creds = when (p.type) {
            PlaylistType.XTREAM -> XtreamCredentials(p.xtreamServer.orEmpty(), p.xtreamUser.orEmpty(), p.xtreamPass.orEmpty())
            PlaylistType.M3U_URL -> p.url?.let(::xtreamCredentialsFromM3uUrl)
            PlaylistType.M3U_FILE, PlaylistType.STALKER, PlaylistType.TVHEADEND -> null
        } ?: return@withContext null
        runCatching { http.getOrThrow(XtreamUrls.api(creds), p.userAgent, "Account").use { XtreamJson.account(it.body.source()) } }.getOrNull()
    }

    private fun String?.blankToNull() = this?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        /** A playlist file inside the app (Android's own spelling for its assets). */
        const val ASSET_PREFIX = "file:///android_asset/"
        const val DEMO_URI = ASSET_PREFIX + "demo.m3u"
    }
}
