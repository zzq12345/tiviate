package app.tiviate.data.sync

import app.tiviate.core.io.Decompress
import app.tiviate.core.match.EpgMatcher
import app.tiviate.core.match.NameNormalizer
import app.tiviate.core.xmltv.XmltvChannel
import app.tiviate.core.xmltv.XmltvHandler
import app.tiviate.core.xmltv.XmltvParser
import app.tiviate.core.xmltv.XmltvProgramme
import app.tiviate.data.db.EpgChannelEntity
import app.tiviate.data.db.EpgOrigin
import app.tiviate.data.db.EpgSourceEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.ProgrammeEntity
import app.tiviate.data.db.TiviateDatabase
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import app.tiviate.data.tvheadend.TvheadendClient
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import org.xmlpull.v1.XmlPullParser

data class EpgSyncResult(val programmes: Int, val okSources: Int, val failedSources: Int)

/**
 * One guide link, one shared source: several playlists carrying the same EPG link (a common
 * m3u header) share a single row, so it is downloaded and loaded once for all of them.
 * Links compare by scheme/host (case and default port aside), path and query; a source may
 * hold several comma-separated links, compared as a set.
 */
object EpgUrls {
    /**
     * A source's links, comma-separated — but only a comma that starts another link splits:
     * one link may carry a comma in its path or query, and splitting there downloaded
     * two broken halves instead of the guide.
     */
    fun split(url: String): List<String> =
        url.split(Regex("""\s*,\s*(?=[A-Za-z][A-Za-z0-9+.-]*://|stalker-guide:)"""))
            .map { it.trim() }.filter { it.isNotEmpty() }

    fun key(url: String): String =
        split(url).map(::linkKey).sorted().joinToString(",")

    private fun linkKey(link: String): String {
        val uri = runCatching { java.net.URI(link) }.getOrNull() ?: return link.lowercase()
        val scheme = uri.scheme?.lowercase() ?: return link.lowercase()
        val host = uri.host?.lowercase() ?: return link.lowercase()
        val port = uri.port.takeIf { it > 0 && it != if (scheme == "https") 443 else 80 }
        val path = (uri.rawPath ?: "").trimEnd('/').ifEmpty { "/" }
        // The login in the link is part of the guide's identity: the same address with
        // another account's credentials is another guide, not a shared one.
        val user = uri.rawUserInfo?.let { "$it@" } ?: ""
        return scheme + "://" + user + host + (port?.let { ":$it" } ?: "") + path + (uri.rawQuery?.let { "?$it" } ?: "")
    }

    /** Does [playlist] use [source] under its EPG choice (automatic / none / one chosen)? */
    fun uses(playlist: PlaylistEntity, source: EpgSourceEntity): Boolean = when {
        playlist.epgSourceId == -1L -> false
        playlist.epgSourceId != null -> playlist.epgSourceId == source.id
        else -> source.id == playlist.autoEpgSourceId || source.origin == EpgOrigin.MANUAL ||
            (source.origin == EpgOrigin.AUTO && source.playlistId == playlist.id)
    }
}

/**
 * Backoff for guide sources that keep failing (#8), respected only by scheduled/start updates:
 * the first failures are always retried (a start update is never throttled for a healthy or
 * once-failing source), but after [FAILURES_BEFORE_BACKOFF] failures in a row a scheduled/start
 * update skips the source for an hour, doubling per further failure up to six hours, instead of
 * re-downloading a dead link on every return from the home screen. Manual updates
 * ("Update guide now", a playlist's refresh) never respect it and always try; a success, or the
 * viewer re-enabling/re-choosing the source, clears it.
 *
 * In memory on purpose: the database stores no failure time, and a fresh process — a real
 * start — always tries again, which is the start-update behaviour the viewer asked for.
 * Keyed by id and URL, so pointing the source at a new link is not held back by the old one.
 */
class EpgFailureBackoff {
    private data class State(val failures: Int, val retryAt: Long)

    private val states = ConcurrentHashMap<Pair<Long, String>, State>()

    fun shouldSkip(source: EpgSourceEntity, now: Long): Boolean =
        states[source.id to source.url]?.let { it.failures >= FAILURES_BEFORE_BACKOFF && now < it.retryAt } == true

    fun recordFailure(source: EpgSourceEntity, now: Long) {
        val key = source.id to source.url
        val failures = (states[key]?.failures ?: 0) + 1
        val window = if (failures < FAILURES_BEFORE_BACKOFF) 0L
            else minOf(BASE_WINDOW_MS shl (failures - FAILURES_BEFORE_BACKOFF).coerceAtMost(3), MAX_WINDOW_MS)
        states[key] = State(failures, now + window)
    }

    fun recordSuccess(source: EpgSourceEntity) {
        states.remove(source.id to source.url)
    }

    fun clear(sourceId: Long) {
        states.keys.filter { it.first == sourceId }.forEach { states.remove(it) }
    }

    companion object {
        const val FAILURES_BEFORE_BACKOFF = 3
        const val BASE_WINDOW_MS = 3_600_000L
        const val MAX_WINDOW_MS = 6 * 3_600_000L
    }
}

/**
 * Refreshes every guide source that applies to a playlist. New programmes are written under the
 * next generation and only become visible when the source's generation is swapped, so the guide
 * never goes empty while a refresh runs (or if it fails half way).
 */
class EpgSyncer(
    private val db: TiviateDatabase,
    private val http: OkHttpClient,
    private val newPullParser: () -> XmlPullParser,
    private val clock: () -> Long = System::currentTimeMillis,
    private val futureMs: Long = 7 * DAY,
    /** "Days of past programmes to keep" (setting): how far back the guide reaches. */
    private val pastDays: suspend () -> Int = { 1 },
    /** "Programme descriptions" (setting): off saves storage on large guides by keeping only titles. */
    private val descriptions: suspend () -> Boolean = { true },
    /** "Match guides more loosely" (Settings, off by default). */
    private val looseMatch: suspend () -> Boolean = { false },
    /** "Match guides by channel id only" (Settings, off by default). */
    private val idOnlyMatch: suspend () -> Boolean = { false },
    /** Hold OK on a channel → Guide time (an imd-tv idea, 0.7.4): minutes by guide channel ("sourceId:xmltvId"). */
    private val channelOffsets: suspend () -> Map<String, Int> = { emptyMap() },
    /** Stalker portals' own guides (GitHub #142), for portal playlists without a guide link. */
    private val stalker: app.tiviate.data.stalker.StalkerPortal? = null,
) {

    /** A guide being read: how far into the file (when the server gives its size) and the programmes so far. */
    data class GuideProgress(val percent: Int?, val programmes: Int)

    /** The guide update running now, null when none: Settings shows it, also after leaving and coming back (GitHub #44). */
    val progress = MutableStateFlow<GuideProgress?>(null)

    private val failureBackoff = EpgFailureBackoff()

    /** The viewer re-enabled or re-chose this source: its next update is not held back. */
    fun clearFailureBackoff(sourceId: Long) = failureBackoff.clear(sourceId)

    suspend fun syncForPlaylist(playlistId: Long, onProgress: (Int) -> Unit = {}): EpgSyncResult =
        syncPlaylists(listOf(playlistId), onProgress)

    /**
     * Refreshes every source the playlists use, each source once. A playlist's own (AUTO) source keeps
     * the channels that playlist uses; a shared (MANUAL) source keeps the channels of every enabled
     * playlist, so refreshing one playlist never drops another playlist's guide.
     */
    suspend fun syncPlaylists(
        playlistIds: List<Long>, onProgress: (Int) -> Unit = {},
        /** "Update guide now": every listed source, even one no playlist currently picks. */
        allSources: Boolean = false,
        /** Re-pair every named playlist afterwards, even if a guide's channel list did not change. */
        relinkAll: Boolean = false,
        /** Scheduled/start updates only: skip sources in failure backoff (see [EpgFailureBackoff]). */
        respectFailureBackoff: Boolean = false,
    ): EpgSyncResult = withContext(BackgroundSync.dispatcher) {
        progress.value = GuideProgress(null, 0)
        try { syncAll(playlistIds, onProgress, allSources, relinkAll, respectFailureBackoff) } finally { progress.value = null }
    }

    private suspend fun syncAll(
        playlistIds: List<Long>, onProgress: (Int) -> Unit, allSources: Boolean, relinkAll: Boolean,
        respectFailureBackoff: Boolean,
    ): EpgSyncResult {
        var playlists = playlistIds.distinct().mapNotNull { db.playlists().get(it) }
        if (playlists.isEmpty()) return EpgSyncResult(0, 0, 0)
        val pastMs = pastDays().coerceIn(1, 14) * DAY
        playlists.forEach { ensureAutoSource(it) }
        // A choice pointing at a source that is gone (deleted, or a restore that recreated
        // the guides) falls back to automatic instead of leaving the playlist guideless.
        val knownSources = db.epg().allSources().map { it.id }.toSet()
        playlists.forEach { p ->
            if (p.epgSourceId != null && p.epgSourceId > 0 && p.epgSourceId !in knownSources) db.playlists().setEpgChoice(p.id, null)
        }
        playlists = playlists.mapNotNull { db.playlists().get(it.id) } // ensureAutoSource may have pointed them at a shared row
        val used = playlists.flatMap { db.epg().sourcesFor(it.id) }
        val sources = (if (allSources) used + db.epg().allSources().filter { it.enabled } else used).distinctBy { it.id }
        // A clock not set yet (GitHub #51: a TV said March 2007) would keep no programmes: the guide stays as it is.
        if (clock() < CLOCK_SET) {
            app.tiviate.data.EventLog.note("Guide", "not updated: the device's clock says ${java.util.Date(clock())}")
            sources.forEach { db.epg().updateSource(it.copy(lastError = CLOCK_WRONG)) }
            return EpgSyncResult(0, 0, sources.size)
        }
        // A wrong clock above is not a source failure and never feeds the backoff. Skipped
        // sources count as neither updated nor failed: their stored guide simply stays.
        val dueSources = if (!respectFailureBackoff) sources else sources.filter { source ->
            val skip = failureBackoff.shouldSkip(source, clock())
            if (skip) app.tiviate.data.EventLog.note(
                "Guide", "source ${source.id} (${source.origin}) skipped: it keeps failing, backing off",
            )
            !skip
        }
        val candidatePlaylists = (db.playlists().all().filter { it.enabled } + playlists).distinctBy { it.id }
        val everyPlaylist = candidatePlaylists.map { it.id }
        // Channels with an archive keep their programmes for as long as the archive reaches (catch-up).
        val archiveMs = maxOf(pastMs, (everyPlaylist.maxOfOrNull { db.channels().archiveDays(it).first() } ?: 0).coerceAtMost(14) * DAY)

        // Downloads run up to three at a time (links across all sources share the three slots) into
        // temp files, while parsing and database writes stay serial on this background thread: the
        // network waits overlap, but a low-end box never parses three guides at once. At most three
        // downloaded sources wait for the parser, so temp files stay bounded however many sources there are.
        // A shared source keeps the programmes of every playlist that uses it, so refreshing
        // one playlist never drops another's guide; it still downloads only once.
        val jobs = dueSources.mapIndexed { index, source ->
            val users = candidatePlaylists.filter { EpgUrls.uses(it, source) }
            val owner = users.firstOrNull { u -> playlists.any { it.id == u.id } } ?: users.firstOrNull()
            val wanted = wantedFor(users.map { it.id }.ifEmpty { playlists.map { it.id } }, looseMatch())
            SourceJob(index, source, owner, wanted, users.map { it.id })
        }
        var total = 0
        var ok = 0
        var failed = 0
        val changed = HashSet<Long>()
        // The same link listed by two sources (one source's several links overlapping
        // another's) is still one download, shared by both.
        val shared = SharedDownloads(jobs)
        try {
        if (jobs.isNotEmpty()) coroutineScope {
            val downloads = Semaphore(DOWNLOAD_THREADS)
            val inFlight = Semaphore(DOWNLOAD_THREADS)
            val ready = Channel<Downloaded>(Channel.UNLIMITED)
            val tracker = DownloadProgress(jobs.size)
            val producers = jobs.map { job ->
                launch(Dispatchers.IO) {
                    var acquired = false
                    var handedOff = false
                    var bundle: Downloaded? = null
                    try {
                        inFlight.acquire()
                        acquired = true
                        bundle = downloadSource(job, downloads, tracker, shared)
                        ready.send(bundle)
                        handedOff = true
                    } catch (e: CancellationException) {
                        bundle?.deleteFiles()
                        if (acquired && !handedOff) inFlight.release()
                        throw e
                    } catch (e: Exception) {
                        // downloadSource already turns link failures into a bundle; anything else is this source's failure.
                        val failedBundle = bundle ?: Downloaded(job, emptyList(), emptyList(), e)
                        ready.send(failedBundle)
                        handedOff = true
                    }
                }
            }
            try {
                repeat(jobs.size) {
                    val bundle = ready.receive()
                    try {
                        val base = total
                        val result = parseSource(bundle, pastMs, archiveMs) { n ->
                            onProgress(base + n)
                            progress.update { it?.copy(programmes = base + n) }
                        }
                        total += result.programmes
                        if (result.changed) changed += bundle.job.source.id
                        failureBackoff.recordSuccess(bundle.job.source)
                        ok++
                        app.tiviate.data.EventLog.note("Guide", "source ${bundle.job.source.id} (${bundle.job.source.origin}): ${result.programmes} programmes")
                    } catch (e: CancellationException) {
                        withContext(NonCancellable) { discardNextGeneration(bundle.job.source.id) }
                        throw e
                    } catch (e: Exception) {
                        failed++
                        failureBackoff.recordFailure(bundle.job.source, clock())
                        app.tiviate.data.EventLog.note("Guide", "source ${bundle.job.source.id} (${bundle.job.source.origin}) failed: ${e.message ?: e.javaClass.simpleName}")
                        discardNextGeneration(bundle.job.source.id)
                        db.epg().source(bundle.job.source.id)?.let { db.epg().updateSource(it.copy(lastError = e.message ?: e.javaClass.simpleName)) }
                    } finally {
                        bundle.deleteFiles()
                        inFlight.release()
                    }
                }
            } finally {
                producers.forEach { it.cancel() }
                // Bundles downloaded but never parsed (cancellation): their files go too.
                while (true) {
                    val left = ready.tryReceive().getOrNull() ?: break
                    left.deleteFiles()
                }
            }
        }
        } finally { shared.close() }
        // Incremental: relinking rescans every channel against every guide channel. Only playlists
        // whose guide actually changed (channel list or which channels have programmes) are relinked;
        // a refresh that brought the same guide leaves links and the guide display untouched.
        // "Update guide now" relinks every playlist instead: each m3u is re-paired with the guide
        // its automatic/manual choice names, so a stale or missing pairing cannot survive it.
        val relinked = if (relinkAll) playlists.map { it.id }
            else jobs.filter { it.source.id in changed }.flatMap { it.userIds }.distinct()
        if (relinked.isNotEmpty()) {
            val loose = looseMatch()
            val idOnly = idOnlyMatch()
            relinked.forEach { EpgLinker(db, clock, loose, idOnly).relink(it) }
        }
        if (ok > 0) db.epg().deleteEndedBefore(clock() - pastMs, clock() - archiveMs)
        // Discussion #50: a refresh writes the whole guide again; the database's write-ahead log stays that big unless cut back.
        // PASSIVE, not TRUNCATE: truncating waits for every reader and stalls the UI on a big guide.
        runCatching { db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(PASSIVE)").close() }
        return EpgSyncResult(total, ok, failed)
    }

    private suspend fun wantedFor(playlistIds: List<Long>, loose: Boolean) =
        WantedChannels.from(playlistIds.flatMap { db.channels().matchRows(it) }.map { Triple(it.tvgId, it.tvgName, it.name) }, loose)

    /** Drops a half-written refresh; re-reads the source so a generation swapped meanwhile is never touched. */
    private suspend fun discardNextGeneration(sourceId: Long) {
        db.epg().source(sourceId)?.let { db.epg().deleteGeneration(it.id, it.activeGeneration + 1) }
    }

    private suspend fun ensureAutoSource(playlist: PlaylistEntity) {
        // The viewer deleted this playlist's own guide: it stays deleted (choosing
        // Automatic again, or editing the playlist's EPG link, brings it back).
        if (playlist.autoEpgSourceId == -1L) return
        val url = playlist.epgUrl?.takeIf { it.isNotBlank() } ?: playlist.detectedEpgUrl
            // Report 292: an M3U link with the panel's login in it, and no guide named: the panel's own guide.
            ?: playlist.url?.takeIf { playlist.type == app.tiviate.data.db.PlaylistType.M3U_URL }
                ?.let { app.tiviate.core.xtream.xtreamCredentialsFromM3uUrl(it) }?.let(app.tiviate.core.xtream.XtreamUrls::xmltv)
            // GitHub #142, report 322: a Stalker portal's own guide, as a MAG box shows it.
            // A Tvheadend server's own guide, even before a sync has recorded it (its address was just edited).
            ?: playlist.url?.takeIf { playlist.type == app.tiviate.data.db.PlaylistType.TVHEADEND }?.let(TvheadendClient::xmltvUrl)
            ?: "$PORTAL_GUIDE${playlist.id}".takeIf { playlist.type == app.tiviate.data.db.PlaylistType.STALKER && stalker != null }
            ?: return
        // The same link already listed (another playlist's guide, or one added by hand):
        // share that row instead of downloading the same guide again per playlist.
        val sameLink = db.epg().allSources().filter { EpgUrls.key(it.url) == EpgUrls.key(url) }
            .sortedByDescending { it.enabled } // an enabled copy wins over a turned-off one
        val shared = sameLink.firstOrNull()
        if (shared != null) {
            if (playlist.autoEpgSourceId != shared.id) db.playlists().setAutoEpgSource(playlist.id, shared.id)
            // Rows duplicated before sharing existed merge into the one shared row:
            // references move over, the copies (and their programmes) go.
            val duplicates = sameLink.drop(1)
            if (duplicates.isNotEmpty()) {
                val affected = HashSet<Long>()
                for (dup in duplicates) {
                    affected += db.channels().playlistsLinkedToSource(dup.id)
                    for (p in db.playlists().all()) {
                        if (p.autoEpgSourceId == dup.id) { db.playlists().setAutoEpgSource(p.id, shared.id); affected += p.id }
                        if (p.epgSourceId == dup.id) { db.playlists().setEpgChoice(p.id, shared.id); affected += p.id }
                    }
                    db.channels().clearEpgRefsOfSource(dup.id)
                    db.channels().clearEpgOverridesOfSource(dup.id)
                    db.epg().deleteProgrammes(dup.id)
                    db.epg().deleteChannels(dup.id)
                    db.epg().deleteSource(dup.id)
                }
                val loose = looseMatch()
                val idOnly = idOnlyMatch()
                affected.forEach { EpgLinker(db, clock, loose, idOnly).relink(it) }
            }
            return
        }
        val existing = db.epg().autoSource(playlist.id)
        if (existing == null) {
            val id = db.epg().insertSource(EpgSourceEntity(url = url, name = playlist.name.let { if (it.endsWith("guide", ignoreCase = true)) it else "$it guide" }, origin = EpgOrigin.AUTO, playlistId = playlist.id))
            db.playlists().setAutoEpgSource(playlist.id, id)
        } else if (existing.url != url) {
            // Its link changed: move the row only when no other playlist shares it,
            // otherwise this playlist gets a row of its own and the shared one stays.
            val sharedWithOthers = db.playlists().all().any {
                it.id != playlist.id && (it.autoEpgSourceId == existing.id || it.epgSourceId == existing.id)
            }
            if (sharedWithOthers) {
                val id = db.epg().insertSource(EpgSourceEntity(url = url, name = playlist.name.let { if (it.endsWith("guide", ignoreCase = true)) it else "$it guide" }, origin = EpgOrigin.AUTO, playlistId = playlist.id))
                db.playlists().setAutoEpgSource(playlist.id, id)
            } else {
                db.epg().updateSource(existing.copy(url = url))
                if (playlist.autoEpgSourceId != existing.id) db.playlists().setAutoEpgSource(playlist.id, existing.id)
            }
        } else if (playlist.autoEpgSourceId != existing.id) {
            db.playlists().setAutoEpgSource(playlist.id, existing.id)
        }
    }

    /** One source to refresh, with the channels it should keep. */
    private class SourceJob(
        val index: Int, val source: EpgSourceEntity, val owner: PlaylistEntity?,
        val wanted: WantedChannels, val userIds: List<Long>,
    )

    /** A source's guide links downloaded to temp files ([files] aligns with [links]; null = portal link or a failed link). */
    private class Downloaded(
        val job: SourceJob, val links: List<String>, val files: List<File?>, val failure: Exception?,
        /** Releases this bundle's claim on shared downloads; the file goes with the last claim. */
        private val releases: List<() -> Unit> = emptyList(),
    ) {
        fun deleteFiles() {
            if (releases.isEmpty()) files.forEach { it?.delete() } else releases.forEach { it() }
        }
    }

    /**
     * One download per link across every source in a refresh, however many sources list it.
     * The first source to ask downloads it (under the shared download slots); the others wait for
     * that file and parse it for their own source. A file is deleted when the last source
     * listing it has been parsed, so a source still queued keeps its guide.
     */
    private class SharedDownloads(jobs: List<SourceJob>) {
        class Entry(val result: CompletableDeferred<Pair<File?, Exception?>>, val claims: AtomicInteger) {
            /** The downloaded file, once the fetcher has it. */
            @Volatile var file: File? = null
        }

        private val entries = ConcurrentHashMap<String, Entry>()

        init {
            for (job in jobs) for (link in linksOf(job)) {
                if (link.startsWith(PORTAL_GUIDE)) continue
                entries.computeIfAbsent(key(job, link)) { Entry(CompletableDeferred(), AtomicInteger(0)) }
                    .claims.incrementAndGet()
            }
        }

        /** The cache identity: the link, plus who asks (a Tvheadend login or a user agent can change the answer). */
        fun key(job: SourceJob, link: String): String {
            val owner = job.owner
            val who = if (owner?.type == app.tiviate.data.db.PlaylistType.TVHEADEND) {
                "tvh:${owner.url}:${owner.xtreamUser}:${owner.xtreamPass?.hashCode()}"
            } else "ua:${owner?.userAgent}"
            return EpgUrls.key(link) + "\n" + who
        }

        /** This job's claim on [link]'s download, and whether this job must fetch it itself. */
        fun claim(job: SourceJob, link: String): Pair<Entry, Boolean> {
            val entry = entries.getValue(key(job, link))
            // The first claim to arrive fetches; marking by completing a side flag would race,
            // so the fetch is claimed by whoever wins this compare-and-set on the claims' sign:
            // claims were counted positive, the fetcher flips its own claim negative.
            val fetch = synchronized(entry) {
                if (entry.claims.get() > 0) { entry.claims.set(-entry.claims.get()); true } else false
            }
            return entry to fetch
        }

        fun release(job: SourceJob, link: String) {
            val k = key(job, link)
            val entry = entries[k] ?: return
            val left = synchronized(entry) {
                val now = entry.claims.get()
                val next = if (now < 0) now + 1 else now - 1
                entry.claims.set(next)
                next
            }
            if (left == 0) {
                entries.remove(k, entry)
                entry.file?.delete()
            }
        }

        /** Whatever is left (a refresh cancelled before every source ran) goes too. */
        fun close() {
            for (entry in entries.values) entry.file?.delete()
            entries.clear()
        }

        companion object {
            /** A source's links, each once: the same link listed twice is read once. */
            fun linksOf(job: SourceJob): List<String> =
                EpgUrls.split(job.source.url).distinctBy { EpgUrls.key(it) }
        }
    }

    private data class ParsedSource(val programmes: Int, val changed: Boolean)

    /** Overall download percent across sources; null once every download is in (the programme count shows then). */
    private inner class DownloadProgress(private val total: Int) {
        private val fractions = DoubleArray(total)
        private var finished = 0
        private var lastPercent: Int? = null
        private var lastPublishAt = 0L
        @Synchronized fun set(index: Int, fraction: Double) {
            fractions[index] = fraction.coerceIn(0.0, 1.0)
            publish()
        }
        @Synchronized fun finish(index: Int) {
            fractions[index] = 1.0
            finished++
            publish(force = true)
        }
        private fun publish(force: Boolean = false) {
            val percent = if (finished >= total) null else (fractions.sum() / total * 100).toInt().coerceIn(0, 100)
            if (percent == lastPercent) return
            // Downloads report every 64 KB; Settings only needs a few updates a
            // second. The first percent and the finished state always show.
            val nowMs = System.currentTimeMillis()
            if (!force && lastPublishAt != 0L && nowMs - lastPublishAt < PROGRESS_INTERVAL_MS) return
            lastPercent = percent
            lastPublishAt = nowMs
            progress.update { it?.copy(percent = percent) }
        }
    }

    /**
     * Guides over HTTP/1.1: a big .xml.gz behind a CDN had its HTTP/2 stream reset part way ("stream was reset:
     * PROTOCOL_ERROR", GitHub #163) while plain http:// (always HTTP/1.1) loaded it whole. One file gains nothing from HTTP/2.
     */
    // Connect in 5 s, not the shared 8: a dead guide host held one of the six
    // download slots (and startup bandwidth) that much longer. The read wait
    // stays the shared 20 s -- a panel may build a big guide before byte one.
    private val guideHttp: OkHttpClient by lazy {
        http.newBuilder().protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(5, TimeUnit.SECONDS)
            // A whole-call bound as well as the read (inactivity) timeout: a guide source that drips
            // a few bytes every few seconds never trips the read timeout and would otherwise hold a
            // download slot (and keep writing its temp file) indefinitely. Ten minutes is far beyond
            // a real guide even on a slow box; progressive streams keep no callTimeout (see HttpClients).
            .callTimeout(GUIDE_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    }

    /**
     * Downloads every link of one source to a temp file. Link downloads across all sources share the
     * [downloads] slots (six at a time); a link that fails doesn't stop the source's other links,
     * and one source failing never cancels the others.
     */
    private suspend fun downloadSource(
        job: SourceJob, downloads: Semaphore, tracker: DownloadProgress, shared: SharedDownloads,
    ): Downloaded {
        // A playlist may list several guide links (comma-separated): each is read once, one that
        // fails doesn't stop the rest, and a link another source also lists is downloaded once.
        val links = SharedDownloads.linksOf(job)
        val fractions = DoubleArray(links.size)
        fun report(i: Int, fraction: Double) {
            synchronized(fractions) {
                fractions[i] = fraction
                tracker.set(job.index, if (fractions.isEmpty()) 1.0 else fractions.average())
            }
        }
        val claims = java.util.Collections.synchronizedList(mutableListOf<String>())
        try {
            val results = coroutineScope {
                links.mapIndexed { i, link ->
                    async(Dispatchers.IO) {
                        if (link.startsWith(PORTAL_GUIDE)) {
                            report(i, 1.0)
                            return@async null to null
                        }
                        val (entry, fetch) = shared.claim(job, link)
                        claims += link
                        if (!fetch) {
                            // Another source is downloading this link; its file serves this one too.
                            val sharedResult = entry.result.await()
                            report(i, 1.0)
                            return@async sharedResult
                        }
                        // A zap in its first seconds needs the network more than a guide
                        // link that has not started: hold new downloads briefly (bounded,
                        // in-flight ones finish, parsing stays serial background). The
                        // guide still loads in full; it just does not open fresh
                        // connections into the stream's first seconds.
                        app.tiviate.data.PlaybackGate.awaitTuningClear(TUNING_HOLD_MS)
                        val result = try {
                            downloads.withPermit {
                                var file: File? = null
                                try {
                                    // A Tvheadend server's guide wants its login (Digest by default), answered only to that server
                                    // itself; every other guide link is fetched as it always was.
                                    val fetchHttp = job.owner?.takeIf { it.type == app.tiviate.data.db.PlaylistType.TVHEADEND && !it.url.isNullOrBlank() }
                                        ?.let { TvheadendClient(guideHttp, it.url!!, it.xtreamUser.orEmpty(), it.xtreamPass.orEmpty()).httpFor(link) }
                                        ?: guideHttp
                                    file = File.createTempFile("epg-", ".xml")
                                    atBackgroundPriority {
                                        fetchHttp.getOrThrow(link, job.owner?.userAgent, "Guide").use { response ->
                                            val size = response.body.contentLength()
                                            // One link's guide is bounded: a broken or hostile source must not
                                            // fill the box's storage. The stated length fails fast; the count
                                            // while streaming catches a lying/absent one. Either way the
                                            // temp file is deleted by the catch below and the old guide stays.
                                            if (size > MAX_GUIDE_BYTES) throw SyncException("Guide download too large")
                                            response.body.byteStream().use { input ->
                                                FileOutputStream(file).use { out ->
                                                    val buffer = ByteArray(256 * 1024)
                                                    var read = 0L
                                                    while (true) {
                                                        val n = input.read(buffer)
                                                        if (n < 0) break
                                                        read += n
                                                        if (read > MAX_GUIDE_BYTES) throw SyncException("Guide download too large")
                                                        out.write(buffer, 0, n)
                                                        if (size > 0) report(i, (read.toDouble() / size).coerceAtMost(1.0))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    report(i, 1.0)
                                    file to null
                                } catch (e: CancellationException) {
                                    file?.delete()
                                    throw e
                                } catch (e: Exception) {
                                    file?.delete()
                                    report(i, 1.0)
                                    null to e
                                }
                            }
                        } catch (e: CancellationException) {
                            entry.result.completeExceptionally(e)
                            throw e
                        }
                        entry.file = result.first
                        entry.result.complete(result)
                        result
                    }
                }.awaitAll()
            }
            val failure = results.firstNotNullOfOrNull { it.second }
            val held = claims.toList()
            claims.clear()
            return Downloaded(job, links, results.map { it.first }, failure, held.map { link -> { shared.release(job, link) } })
        } catch (e: Exception) {
            // This source never reached the parser: its claims go, the file with the last one.
            claims.toList().forEach { shared.release(job, it) }
            claims.clear()
            throw e
        } finally {
            tracker.finish(job.index)
        }
    }

    /** Parses one downloaded source and swaps it in. Serial (one source at a time) on the background sync thread. */
    private suspend fun parseSource(bundle: Downloaded, pastMs: Long, archiveMs: Long, onProgress: (Int) -> Unit): ParsedSource {
        val job = bundle.job
        val source = job.source
        // Every link failed (or the only one did): nothing was written, the old guide stays.
        if (bundle.failure != null && bundle.files.all { it == null } && bundle.links.none { it.startsWith(PORTAL_GUIDE) }) throw bundle.failure
        val generation = source.activeGeneration + 1
        db.epg().deleteGeneration(source.id, generation)
        val now = clock()
        // Channels assigned to this guide by hand are always wanted, even when no name or tvg-id matches.
        val assigned = db.channels().overridesForSource(source.id).map { it.substringAfter(':') }.toSet()
        val handler = Writer(source, generation, job.wanted, onProgress, assigned, descriptions(), channelOffsets())
        // GitHub #130 (TCL, Android 9): a 580,000-programme guide read at the screen's own priority made garbage faster than
        // the collector freed it, and the UI thread waited on it: the remote stopped answering until the guide was in.
        // This thread is already background priority (BackgroundSync); keep it so however it was reached.
        var failure = bundle.failure
        try {
        for ((i, link) in bundle.links.withIndex()) {
            val file = bundle.files.getOrNull(i)
            try {
                when {
                    link.startsWith(PORTAL_GUIDE) -> portalGuide(link, handler)
                    file != null -> atBackgroundPriority {
                        FileInputStream(file).use { input ->
                            // Decompressed size is bounded too (gzip/xz/zip bomb): the download cap
                            // alone would let a small archive expand without limit while parsing.
                            XmltvParser(newPullParser, windowStartMs = now - archiveMs, windowEndMs = now + futureMs)
                                .parse(BoundedInputStream(Decompress.wrap(input), MAX_GUIDE_XML_BYTES), handler)
                        }
                    }
                    else -> continue // a link that failed to download keeps its channels' programmes (keepMissing below)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // One bad link doesn't stop the rest; a single-link source fails as a whole.
                if (bundle.links.size == 1) throw e
                failure = e
                continue
            }
            handler.linkDone()
        }
        handler.flush(force = true) // waits for the write pipeline; a write failure fails the source
        } catch (e: Throwable) {
            handler.abort() // no queued batch may land after the caller discards this generation
            throw e
        }
        // Its playlist was deleted while the guide loaded (GitHub #90): what was written goes too.
        if (db.epg().source(source.id) == null) {
            db.epg().deleteProgrammes(source.id)
            db.epg().deleteChannels(source.id)
            return ParsedSource(0, changed = false)
        }
        if (handler.channels.isEmpty()) throw failure ?: SyncException("Guide has no channels — is this an XMLTV file?")
        // Channels but not one programme in the kept window, where the stored guide has some:
        // a provider hiccup, not a guide that ended — swapping it in emptied the whole guide.
        if (failure == null && handler.count == 0 && handler.wantedCount > 0 && db.epg().countProgrammes(source.id) > 0) {
            throw SyncException("Guide has no programmes — the stored guide was kept")
        }

        // Incremental: an unchanged channel list is not rewritten (no database invalidation, no
        // relink), and a guide whose channels and programme-bearing channels are the same as last
        // time does not make every playlist relink against it.
        val existingChannels = db.epg().channels(source.id)
        val channelsChanged = existingChannels.toSet() != handler.channels.toSet()
        val refsChanged = failure == null &&
            db.epg().refsWithProgrammesForSource(source.id).toSet() != handler.refsWithProgrammes
        // A link that failed this time keeps its guide channels (so channels stay linked) and their programmes.
        if (failure == null) {
            if (channelsChanged) db.epg().replaceChannels(source.id, handler.channels)
        } else {
            handler.channels.chunked(CHANNEL_BATCH).forEach { db.epg().insertChannels(it) }
        }
        db.epg().swapGeneration(source.id, generation, now, now - pastMs, now - archiveMs, keepMissing = failure != null)
        db.epg().source(source.id)?.let { db.epg().updateSource(it.copy(lastSyncAt = now, lastError = null)) }
        return ParsedSource(handler.count, changed = channelsChanged || refsChanged || failure != null)
    }

    /**
     * A Stalker portal's own guide (GitHub #142: itv get_epg_info, as MAG boxes and Kodi's Stalker add-on read it), given to
     * [handler] as an XMLTV file would be: each channel under its xmltv_id (or its portal id) with its names, so the usual
     * matching links it.
     */
    private suspend fun portalGuide(link: String, handler: Writer) {
        val p = link.removePrefix(PORTAL_GUIDE).toLongOrNull()?.let { db.playlists().get(it) } ?: throw SyncException("The portal's playlist is gone")
        val portal = stalker ?: throw SyncException("No portal")
        val entries = portal.guide(requireNotNull(p.url), requireNotNull(p.xtreamUser), p.userAgent, p.xtreamPass, PORTAL_GUIDE_HOURS)
            ?: throw SyncException("The portal sends no TV guide")
        val channels = db.channels().allInPlaylist(p.id).associateBy { it.stableKey.removePrefix("k:") }
        fun guideId(portalId: String) = channels[portalId]?.tvgId?.ifBlank { null } ?: "portal-$portalId"
        entries.map { it.first }.distinct().forEach { id ->
            val c = channels[id] ?: return@forEach
            handler.onChannel(XmltvChannel(guideId(id), listOfNotNull(c.originalName, c.name).distinct(), null))
        }
        for ((id, e) in entries) {
            if (id !in channels || !handler.wantsChannel(guideId(id))) continue
            handler.onProgramme(XmltvProgramme(guideId(id), e.startSec * 1000, e.stopSec * 1000, e.title, null, e.description, null, null, null))
        }
        app.tiviate.data.EventLog.note("Guide", "portal guide: ${entries.size} programmes for ${entries.map { it.first }.distinct().size} channels")
    }

    private inner class Writer(
        private val source: EpgSourceEntity,
        private val generation: Int,
        private val wanted: WantedChannels,
        private val onProgress: (Int) -> Unit,
        assigned: Set<String> = emptySet(),
        private val keepDescriptions: Boolean = true,
        private val channelOffsets: Map<String, Int> = emptyMap(),
    ) : XmltvHandler {
        val channels = ArrayList<EpgChannelEntity>()
        private val channelIds = HashSet<String>()
        private val channelIndex = HashMap<String, Int>()
        private val wantedIds = HashSet<String>(assigned)
        /** Channels an earlier link of the same source already filled: later links don't add them twice. */
        private val filled = HashSet<String>()
        private val filling = HashSet<String>()
        /** One spelling per guide id, the first seen: merged guides write "fox.news.hd" for "Fox.News.HD" (discussion #19). */
        private val spelling = HashMap<String, String>()
        private fun canon(id: String) = spelling.getOrPut(id.lowercase()) { id }

        // Programmes arrive grouped by channel, so the last channel's canonical id,
        // ref and time shift serve almost every programme: no lowercase, map lookup
        // or string building per programme on a 66,000-programme guide.
        private var lastRawId: String? = null
        private var lastId: String? = null
        private var lastRef: String? = null
        private var lastShift = source.timeOffsetMin * 60_000L
        private var lastCountedId: String? = null
        private fun canonCached(raw: String): String {
            if (raw == lastRawId) return lastId!!
            val id = canon(raw)
            lastRawId = raw
            lastId = id
            lastRef = "${source.id}:$id"
            lastShift = source.timeOffsetMin * 60_000L + (channelOffsets[lastRef] ?: 0) * 60_000L
            lastCountedId = null
            return id
        }

        private val buffer = ArrayList<ProgrammeEntity>(BATCH)
        /** Guide channels that got programmes this refresh, to tell whether relinking is needed at all. */
        val refsWithProgrammes = HashSet<String>()
        /** Guide channels a playlist channel corresponds to (assigned ones included). */
        val wantedCount: Int get() = wantedIds.size
        private var lastProgressAt = 0L
        var count = 0
            private set

        // Parsing and writing overlap: the parser fills the next batch while one
        // background thread inserts the previous. The queue holds two batches, so a
        // slow insert rarely stalls the parser, yet memory stays bounded (filling +
        // two queued + writing = four batches) and a slow disk still back-pressures
        // the parser instead of piling rows up without limit.
        private val writeQueue = ArrayBlockingQueue<List<ProgrammeEntity>>(2)
        private val writeFailure = AtomicReference<Throwable?>()
        @Volatile private var writeThread: Thread? = null
        private var writesFinished = false

        override fun onChannel(c: XmltvChannel) {
            val id = canon(c.id)
            if (channelIds.add(id)) {
                channelIndex[id] = channels.size
                channels += EpgChannelEntity(source.id, id, c.displayNames.joinToString(EpgChannelEntity.NAME_SEPARATOR), c.iconUrl)
            } else {
                // The same channel listed again (a merged guide, a second link): its other
                // names and icon count too, not only the first listing's.
                val i = channelIndex[id] ?: -1
                if (i >= 0) {
                    val old = channels[i]
                    val names = (old.displayNames.split(EpgChannelEntity.NAME_SEPARATOR).filter { it.isNotEmpty() } + c.displayNames).distinct()
                    channels[i] = old.copy(
                        displayNames = names.joinToString(EpgChannelEntity.NAME_SEPARATOR),
                        iconUrl = old.iconUrl ?: c.iconUrl,
                    )
                }
            }
            if (wanted.matches(c)) wantedIds += id
        }

        // Programmes listed before their <channel> element can still match directly by tvg-id.
        override fun wantsChannel(channelId: String): Boolean {
            val id = canonCached(channelId)
            return id !in filled && (id in wantedIds || wanted.hasTvgId(id))
        }

        override fun onProgramme(p: XmltvProgramme) {
            val id = canonCached(p.channelId)
            val ref = lastRef!!
            if (id != lastCountedId) {
                filling += id
                refsWithProgrammes += ref
                lastCountedId = id
            }
            val shift = lastShift
            buffer += ProgrammeEntity(
                sourceId = source.id,
                epgRef = ref,
                startMs = p.startMs + shift,
                stopMs = p.stopMs + shift,
                title = p.title,
                subtitle = p.subtitle,
                description = p.description.takeIf { keepDescriptions },
                category = p.category,
                iconUrl = p.iconUrl,
                episode = p.episode,
                generation = generation,
                isNew = p.isNew,
            )
            count++
            if (buffer.size >= BATCH) flush()
        }

        fun linkDone() {
            filled += filling
            filling.clear()
            lastCountedId = null // the next link filling the same channel counts it again
        }

        fun flush(force: Boolean = false) {
            if (buffer.isNotEmpty()) {
                enqueue(ArrayList(buffer))
                buffer.clear()
            }
            if (force) finishWrites()
            // Progress twice a second: every batch recomposed Settings on the UI thread.
            val nowMs = System.currentTimeMillis()
            if (force || nowMs - lastProgressAt >= PROGRESS_INTERVAL_MS) {
                lastProgressAt = nowMs
                onProgress(count)
            }
        }

        private fun enqueue(batch: List<ProgrammeEntity>) {
            writeFailure.get()?.let { throw it }
            ensureWriteThread()
            while (!writeQueue.offer(batch, 100, TimeUnit.MILLISECONDS)) {
                writeFailure.get()?.let { throw it }
            }
        }

        private fun ensureWriteThread() {
            if (writeThread != null) return
            writeThread = Thread {
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                try {
                    while (true) {
                        val batch = writeQueue.take()
                        if (batch.isEmpty()) break // the finish/abort marker; real batches are never empty
                        if (writeFailure.get() != null) continue // drain, so the parser never blocks on a dead writer
                        try {
                            db.epg().insertProgrammesBlocking(batch)
                        } catch (t: Throwable) {
                            writeFailure.compareAndSet(null, t)
                        }
                    }
                } catch (t: Throwable) {
                    writeFailure.compareAndSet(null, t)
                }
            }.apply { isDaemon = true; name = "tiviate-epg-writer"; start() }
        }

        /** Waits for every queued batch; a write failure is thrown here, before the generation swaps in. */
        private fun finishWrites() {
            if (writesFinished) return
            writesFinished = true
            val thread = writeThread ?: return
            while (!writeQueue.offer(emptyList(), 100, TimeUnit.MILLISECONDS)) {
                if (!thread.isAlive) break
            }
            thread.join()
            writeFailure.get()?.let { throw it }
        }

        /** Stops the pipeline after a parse failure and waits, so nothing lands after the generation is discarded. */
        fun abort() {
            if (writesFinished) return
            writesFinished = true
            buffer.clear()
            val thread = writeThread ?: return
            writeQueue.clear() // queued batches go; the one being inserted finishes first
            while (!writeQueue.offer(emptyList(), 100, TimeUnit.MILLISECONDS)) {
                if (!thread.isAlive) break
            }
            thread.join()
        }
    }

    /**
     * O(1) "does any playlist channel correspond to this guide channel?" checks.
     * [loose] mirrors EpgMatcher's loose matching ("&" as "and", one letter apart):
     * without it those channels matched at relink but their programmes were never
     * stored, so the guide stayed empty for exactly the channels loose exists for.
     */
    private class WantedChannels(private val tvgIds: Set<String>, private val names: Set<String>, private val loose: Boolean = false) {
        private val byDeletion: Map<String, List<String>> = if (!loose) emptyMap() else buildMap<String, MutableList<String>> {
            for (name in names) if (name.length >= 8) for (i in name.indices) getOrPut(name.removeRange(i, i + 1)) { ArrayList() } += name
        }
        // Programmes of one channel arrive together; remember the last answer
        // instead of lowercasing and hashing the id for every programme.
        private var lastId: String? = null
        private var lastAnswer = false
        fun hasTvgId(id: String): Boolean {
            if (id == lastId) return lastAnswer
            val answer = id.lowercase().let { it in tvgIds || (EpgMatcher.feedless(it) ?: it) in tvgIds }
            lastId = id
            lastAnswer = answer
            return answer
        }
        fun matches(c: XmltvChannel): Boolean {
            if (hasTvgId(c.id)) return true
            for (display in c.displayNames) {
                val keys = listOfNotNull(
                    NameNormalizer.guideKey(display),
                    if (loose && '&' in display) NameNormalizer.guideKey(display.replace("&", " and ")) else null,
                )
                if (keys.any { it.isNotEmpty() && (it in names || (loose && close(it))) }) return true
            }
            return false
        }

        /** A wanted name one letter away from [key], same numbers (as EpgMatcher.close). */
        private fun close(key: String): Boolean {
            if (key.length < 8) return false
            val digits = key.filter(Char::isDigit)
            val near = HashSet<String>()
            (key.indices.map { key.removeRange(it, it + 1) } + key).forEach { v -> byDeletion[v]?.let(near::addAll) }
            return near.any { it != key && it.filter(Char::isDigit) == digits && oneApart(it, key) }
        }

        private fun oneApart(a: String, b: String): Boolean {
            if (kotlin.math.abs(a.length - b.length) > 1) return false
            var i = 0
            while (i < minOf(a.length, b.length) && a[i] == b[i]) i++
            return when {
                a.length == b.length -> a.substring(i + 1) == b.substring(i + 1)
                a.length > b.length -> a.substring(i + 1) == b.substring(i)
                else -> a.substring(i) == b.substring(i + 1)
            }
        }

        companion object {
            fun from(rows: List<Triple<String?, String?, String>>, loose: Boolean = false): WantedChannels {
                val ids = HashSet<String>()
                val names = HashSet<String>()
                for ((tvgId, tvgName, name) in rows) {
                    // GitHub #114: "arte.de@SD" also wants the guide's "ARTE.de".
                    tvgId?.takeIf { it.isNotBlank() }?.trim()?.lowercase()?.let { ids += it; EpgMatcher.feedless(it)?.let(ids::add) }
                    for (n in listOfNotNull(tvgName, name)) {
                        NameNormalizer.guideKey(n).takeIf(String::isNotEmpty)?.let(names::add)
                        if (loose && '&' in n) NameNormalizer.guideKey(n.replace("&", " and ")).takeIf(String::isNotEmpty)?.let(names::add)
                    }
                }
                return WantedChannels(ids, names, loose)
            }
        }
    }

    companion object {
        const val DAY = 86_400_000L
        /** The guide link of a Stalker portal's own guide (GitHub #142): this prefix and the playlist's id. */
        const val PORTAL_GUIDE = "stalker-guide:"
        // shortcut: two days ahead, as Kodi's add-on asks a day at a time (more can run a portal out of memory); more if asked.
        private const val PORTAL_GUIDE_HOURS = 48
        /** Guide links downloaded at once, across all sources; parsing/writing stays serial. */
        private const val DOWNLOAD_THREADS = 6
        /** One guide link's download cap (compressed as sent); real guides are far below this. */
        internal const val MAX_GUIDE_BYTES = 512L * 1024 * 1024
        /** Decompressed XML cap while parsing (zip/gzip/xz bomb guard), twice the download cap. */
        internal const val MAX_GUIDE_XML_BYTES = 1024L * 1024 * 1024
        /** Whole-call bound for one guide link, so a trickling source can't hold a slot forever. */
        internal const val GUIDE_CALL_TIMEOUT_MS = 10 * 60_000L
        /** Longest a not-yet-started guide download waits for a tuning channel to picture. */
        private const val TUNING_HOLD_MS = 4_000L
        /**
         * Programmes per insert transaction. Room binds rows one by one, so this
         * is not the 999-variable SQLite limit (that binds a whole IN list): 1,000
         * (and then 4,000) was needlessly small. 16,000 cuts transaction, statement
         * and WAL-checkpoint overhead to a sixteenth of the old 1,000-row batches;
         * with the write pipeline at most four batches are in memory at once.
         */
        private const val BATCH = 16000
        /** Guide channels per insert (same reasoning; a guide can name tens of thousands). */
        private const val CHANNEL_BATCH = 8000
        /** Settings progress updates: twice a second is plenty to read. */
        private const val PROGRESS_INTERVAL_MS = 500L
        /** The guide's error while the device's clock isn't set (Settings shows it translated). */
        const val CLOCK_WRONG = "This device's date is wrong, so the guide wasn't updated. Set the date and time in the device's settings."
        // shortcut: a fixed date before this release; a clock earlier than it is unset. Move it on in a later release if needed.
        private const val CLOCK_SET = 1_767_225_600_000L // 2026-01-01
    }
}

/** An [InputStream] that fails once more than [limit] bytes have been read through it. */
internal class BoundedInputStream(private val input: java.io.InputStream, private val limit: Long) : java.io.InputStream() {
    private var read = 0L
    private fun count(n: Int): Int {
        if (n > 0) {
            read += n
            if (read > limit) throw SyncException("Guide download too large")
        }
        return n
    }
    override fun read(): Int = input.read().also { if (it >= 0) count(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = count(input.read(b, off, len))
    override fun close() = input.close()
}

/**
 * Re-applies EPG matches (and EPG logos) to a playlist's channels from the stored guide channel lists. [loose]
 * ("Match guides more loosely"): also "&" as "and", names one letter apart, and a channel with no guide takes its
 * other copy's ("BBC One FHD" the guide of "UK: BBC One HD"). A channel set to "No guide" ([NO_GUIDE]) gets none.
 */
class EpgLinker(
    private val db: TiviateDatabase, private val clock: () -> Long = System::currentTimeMillis, private val loose: Boolean = false,
    /** "Match guides by channel id only" (GitHub discussion #19): no names, no copies' guides. */
    private val idOnly: Boolean = false,
) {

    suspend fun relink(playlistId: Long) {
        val sources = db.epg().sourcesFor(playlistId)
        if (sources.isEmpty()) {
            // No EPG for this playlist (chosen, or its guide was deleted or turned off):
            // every link goes, a hand-assigned one included — the assignment itself is
            // kept, so it comes back if the playlist uses that source again.
            val updates = db.channels().matchRows(playlistId)
                .filter { it.epgRef != null }
                .map { Triple(it.id, null as String?, null as String?) }
            if (updates.isNotEmpty()) {
                withContext(Dispatchers.IO) { db.runInTransaction { for ((id, ref, icon) in updates) db.channels().setEpgBlocking(id, ref, icon) } }
            }
            return
        }
        // A guide with programmes for a channel wins over one that only names it (GitHub issue #9: a playlist's
        // own guides come first, and one of them knowing the name took channels from the guide the viewer added).
        val listed = db.epg().refsWithProgrammesAfter(clock()).toHashSet()
        val matcher = EpgMatcher(loose, idOnly)
        val icons = HashMap<String, String?>()
        sources.forEachIndexed { priority, source ->
            for (row in db.epg().channels(source.id)) {
                val names = row.displayNames.split(EpgChannelEntity.NAME_SEPARATOR).filter { it.isNotEmpty() }
                val rank = if ("${source.id}:${row.xmltvId}" in listed) priority else priority + sources.size
                matcher.add(source.id, rank, XmltvChannel(row.xmltvId, names, row.iconUrl))
                icons["${source.id}:${row.xmltvId}"] = row.iconUrl
            }
        }
        val rows = db.channels().matchRows(playlistId)
        val sourceIds = sources.map { it.id }.toSet()
        val refs = rows.associate { row ->
            row.id to when (val o = row.epgOverride) {
                null -> matcher.match(row.tvgId, listOfNotNull(row.tvgName, row.name))?.encode()
                NO_GUIDE -> null
                // A hand assignment counts only while this playlist uses that source:
                // picking one EPG (or none) must not leave another guide on some channels.
                // The assignment is kept, and counts again if the source is used again.
                else -> if (o.substringBefore(':').toLongOrNull() in sourceIds) o
                    else matcher.match(row.tvgId, listOfNotNull(row.tvgName, row.name))?.encode()
            }
        }
        // Loose: a channel left without a guide takes the one its other copy found (same name without country and quality).
        val copies = if (!loose || idOnly) emptyMap() else rows.filter { refs[it.id] != null }.groupBy { NameNormalizer.normalize(it.name) }.mapValues { refs[it.value.first().id] }
        val updates = rows.mapNotNull { row ->
            val ref = refs[row.id] ?: copies[NameNormalizer.normalize(row.name)].takeIf { row.epgOverride == null || row.epgOverride.substringBefore(':').toLongOrNull() !in sourceIds }
            val icon = ref?.let(icons::get)
            if (ref == row.epgRef && icon == row.logoFallback) null else Triple(row.id, ref, icon)
        }
        if (updates.isEmpty()) return
        // Off the main thread: Settings relinks from it, and this transaction blocks (a crash, GitHub discussion #50).
        withContext(Dispatchers.IO) { db.runInTransaction { for ((id, ref, icon) in updates) db.channels().setEpgBlocking(id, ref, icon) } }
    }

    companion object {
        /** A channel's guide set by hand to none ("No guide" in Assign guide). */
        const val NO_GUIDE = "none"
    }
}
