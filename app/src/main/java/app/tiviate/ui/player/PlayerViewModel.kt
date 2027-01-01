package app.tiviate.ui.player

import kotlinx.coroutines.sync.withLock
import android.os.SystemClock
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.PagingData
import androidx.paging.cachedIn
import app.tiviate.AppGraph
import app.tiviate.data.Category
import app.tiviate.data.NowNext
import app.tiviate.data.PlaylistChannel
import app.tiviate.data.db.CategoryRow
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.PlaylistEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest

import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import app.tiviate.ui.t
import app.tiviate.ui.tf

/** Which overlay sits on top of the video. Only one at a time keeps focus handling simple. */
sealed interface Overlay {
    data object None : Overlay
    data object Banner : Overlay
    data class Panel(val categoriesFocused: Boolean) : Overlay
    /** Fullscreen options: info plus a row of picture/sound cards (Down, Menu or long OK). */
    data object Options : Overlay
    /** A choice list opened from an options card; closing it returns to the options. */
    data class Picker(val kind: PickerKind) : Overlay
}

enum class PickerKind { AUDIO, SUBTITLES, DISPLAY, ZOOM, QUALITY, SLEEP, AUDIO_SYNC, SUBTITLE_SYNC, SOURCES, SPEED, THIS_GAME, LIVE_LANGUAGE, SUBTITLE_FONT }

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModel(private val graph: AppGraph) : ViewModel() {

    private val controller = graph.player

    private val _showStats = MutableStateFlow(false)
    /** The Stats card's overlay (stream numbers, top left). */
    val showStats: StateFlow<Boolean> = _showStats
    fun toggleStats() { _showStats.value = !_showStats.value }

    /** The options card used last; the panel reopens with it focused. */
    var lastOptionTag: String = "option_playpause"
    /** The options row's scroll when it last closed: (first visible card, offset). */
    var optionsScroll: Pair<Int, Int>? = null
    private val repo = graph.channels

    private val _playlist = MutableStateFlow<PlaylistEntity?>(null)
    val playlist: StateFlow<PlaylistEntity?> = _playlist

    val playlists: StateFlow<List<PlaylistEntity>> = graph.playlists.playlists.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _category = MutableStateFlow<Category>(Category.All)
    val category: StateFlow<Category> = _category

    private val _overlay = MutableStateFlow<Overlay>(Overlay.None)
    val overlay: StateFlow<Overlay> = _overlay

    /** Channel shown in the banner while zapping; tuning follows after a short pause. */
    private val _pending = MutableStateFlow<ChannelEntity?>(null)
    val pending: StateFlow<ChannelEntity?> = _pending

    private val _numberText = MutableStateFlow("")
    val numberText: StateFlow<String> = _numberText

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast


    val current: StateFlow<ChannelEntity?> = controller.current

    /** How many links the channel has (own + repeats + the same channel in other playlists), once Sources has looked. */
    val sourceCount = MutableStateFlow(1)

    /** The current channel's other links (own row excluded): its repeats in list order, then other playlists' copies when
     *  Sources opened. Filled only when a stream fails (for the fallback) or the Sources list opens — a normal channel
     *  switch does no extra query. */
    private var siblingCache: List<PlaylistChannel> = emptyList()

    /** The line number on screen now: 1 = the channel's own link, 2+ = one of its repeats. */
    fun currentLine(): Int {
        val own = controller.current.value ?: return 1
        val from = controller.playingFrom.value ?: return 1
        if (from.channel.id == own.id) return 1
        siblingCache.indexOfFirst { it.channel.id == from.channel.id }.takeIf { it >= 0 }?.let { return it + 2 }
        if (from.playlist.id != own.playlistId) return 1
        val i = siblingCache.indexOfFirst { it.channel.id == from.channel.id }
        return if (i >= 0) i + 2 else 2
    }

    /** The channel's sources: its own link first, then its quality copies and repeats in the same list ("Show a channel's quality
     *  copies as one", "Play a channel's repeats as its sources"), then the same channel's other links in the viewer's other playlists (Reddit,
     *  Winter_Lychee3761: several sources of one channel to pick from). Called only when the Sources list opens; it fills
     *  the cache for the line labels. */
    suspend fun sources(channel: ChannelEntity): List<PlaylistChannel> {
        val playlist = graph.playlists.get(channel.playlistId) ?: return emptyList()
        val siblings = if (graph.settings.settings.first().let { it.repeatsAsSources || it.groupQualityVariants || it.qualityCopiesAsOne }) runCatching { repo.siblingSources(channel) }.getOrDefault(emptyList()).filter { controller.allowed(it.channel) } else emptyList()
        val elsewhere = runCatching { repo.elsewhere(channel) }.getOrDefault(emptyList()).filter { controller.allowed(it.channel) }
        val found = siblings + elsewhere
        // Only cache for the channel still playing: tuning away during the lookup
        // reset the cache/count, and landing afterwards resurrected the old channel's.
        if (controller.current.value?.id == channel.id) {
            siblingCache = found
            sourceCount.value = 1 + found.size
        }
        return listOf(PlaylistChannel(channel, playlist)) + found
    }

    /** Plays the source the viewer picked by hand; it stays until the next tune. */
    fun playSource(source: PlaylistChannel) = controller.playSource(source)

    /** The picture height each source played at this session (Sources shows SD/HD/FHD, discussion #167). */
    val seenHeights = mutableStateMapOf<String, Int>()

    /**
     * Now/next per guide reference. On TV the whole category is preloaded when the channel
     * list opens ([preloadCategoryEpg]); the visible-rows request stays as a safety net.
     */
    val nowNext = mutableStateMapOf<String, NowNext>()

    /** TV: the timetable beside the list, preloaded for every channel of the open category. */
    val channelProgrammes = mutableStateMapOf<String, List<app.tiviate.data.db.ProgrammeEntity>>()

    val favoriteKeys: StateFlow<Set<String>> = _playlist.filterNotNull()
        .flatMapLatest { repo.favoriteKeys(it.id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val customGroups: StateFlow<List<app.tiviate.data.db.CustomGroupEntity>> = _playlist.filterNotNull().flatMapLatest { repo.customGroupsIn(it.id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val groups: StateFlow<List<CategoryRow>> = _playlist.filterNotNull()
        .flatMapLatest { repo.groups(it.id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val channels: Flow<PagingData<ChannelEntity>> = combine(_playlist, _category) { p, c -> p to c }
        .flatMapLatest { (p, c) -> if (p == null) emptyFlow() else repo.page(p.id, c) }
        .cachedIn(viewModelScope)

    private var bannerJob: Job? = null
    private var tuneJob: Job? = null
    private var warmJob: Job? = null
    private var numberJob: Job? = null
    private var toastJob: Job? = null
    private val numberEntry = NumberEntry()
    private val zapLock = kotlinx.coroutines.sync.Mutex()

    /**
     * Resumes the last watched channel (or the first one) unless something is already playing.
     * [autoplay] = false only loads the playlist and group (the phone screen waits for a tap).
     */
    private var ensureJob: Job? = null

    /**
     * [autoplay] null: as "Open last channel fullscreen on start" says (the phone's Live screen).
     * [categoryOverride] (a playlist switch opening on Favorites) wins over the remembered
     * group, which the switch just cleared — setting it before this call was overwritten here.
     */
    fun ensurePlaying(autoplay: Boolean? = true, categoryOverride: Category? = null) {
        // Read now: MainActivity.onResume clears it as soon as Tiviate is back on screen.
        val backFromOtherPlayer = app.tiviate.player.ExternalPlayer.handedOff
        // Overlapping calls (resume + playlist switch) must not let the older, slower
        // one land last and restore the previous playlist/category.
        ensureJob?.cancel()
        ensureJob = viewModelScope.launch {
            val settings = graph.settings.settings.first()
            val pid = settings.activePlaylistId ?: return@launch
            val playlist = graph.playlists.get(pid) ?: return@launch
            _playlist.value = playlist
            // The group last chosen anywhere (guide or channel list), so CH+/CH- zap through what the viewer
            // picked, also after switching playlist in the guide.
            _category.value = categoryOverride
                ?: if (settings.favoritesOnly) Category.Favorites else repo.restoreGroup(pid, settings.lastGroup)
            savedGroup = settings.lastGroup
            // Back from VLC, MX… with "Always open channels in another player": the channel plays there, so Tiviate's own player
            // doesn't start one (Reddit, Sir-3842: after a hiccup in VLC it "switched back to the built-in player").
            if (backFromOtherPlayer && settings.alwaysExternalPlayer) { controller.forgetHidden(); return@launch }
            if (controller.resumeAfterHidden()) return@launch
            if (!(autoplay ?: (settings.startFullscreen || settings.resumeOnPhone)) || (controller.current.value != null && controller.engine.state.value.channelKey != null)) return@launch
            // GitHub #70: a favourite from another playlist (Global favorites) is looked up in its own playlist.
            val channel = settings.lastChannelKey?.let { key -> settings.lastChannelPlaylistId?.let { repo.byKey(it, key) } ?: repo.byKey(pid, key) }
                ?: repo.first(pid, Category.All)
                ?: return@launch
            controller.tune(channel, if (channel.playlistId == pid) playlist.userAgent else graph.playlists.get(channel.playlistId)?.userAgent)
            showBanner()
            warmNeighbours(channel)
        }
    }

    fun tune(channel: ChannelEntity) {
        tuneJob?.cancel()
        peeking = false
        _pending.value = null
        // The picture of the channel being left stays up until the next one shows (TextureView).
        ChannelSwitch.mark()
        // Favourites from all playlists: a channel of another playlist plays with that playlist's user agent.
        controller.tune(channel, (if (channel.playlistId == _playlist.value?.id) _playlist.value else playlists.value.firstOrNull { it.id == channel.playlistId })?.userAgent)
        warmNeighbours(channel)
    }

    /**
     * Neighbour warm-up (see [app.tiviate.player.NeighborWarm] and
     * [app.tiviate.player.ResolvePrewarm]): after the picture is steady, the channels two
     * either side are prepared for a zap. On TV their hosts are resolved, their endpoints
     * pre-connected (bare TCP) and their now/next loaded. On TV and phone alike, neighbours
     * whose links are PHP-style resolvers (x.php?id=...) have the redirect followed and the
     * final stream address kept, so zapping onto them skips the resolver wait; the stream
     * itself is never opened early. Any new tune cancels the whole job, requests included.
     */
    private fun warmNeighbours(channel: ChannelEntity) {
        warmJob?.cancel()
        // A favourite from another playlist zaps in this playlist's category: its neighbours
        // there are not this channel's, so there is nothing correct to warm.
        if (channel.playlistId != _playlist.value?.id) return
        val pid = channel.playlistId
        val category = _category.value
        val playlistUserAgent = _playlist.value?.userAgent
        warmJob = viewModelScope.launch {
            delay(1_500)
            // Still on this channel and actually playing: warming under a stall or a zap is waste.
            if (controller.current.value?.id != channel.id) return@launch
            val state = controller.engine.state.value
            if (!state.isPlaying || state.isBuffering) return@launch
            // Two either side, in zap order; neighbor() wraps at the list ends, as CH+/CH- do.
            suspend fun step(from: ChannelEntity, forward: Boolean) =
                runCatching { repo.neighbor(pid, category, from, forward) }.getOrNull()
            val next1 = step(channel, true)
            val prev1 = step(channel, false)
            val neighbours = listOfNotNull(
                next1, prev1,
                next1?.let { step(it, true) },
                prev1?.let { step(it, false) },
            ).filter { it.id != channel.id }.distinctBy { it.id }
            if (neighbours.isEmpty()) return@launch
            if (app.tiviate.BuildConfig.FORM_FACTOR == "tv") {
                loadNowNext(neighbours.mapNotNull { it.epgRef })
                val hosts = app.tiviate.player.NeighborWarm.hostsToWarm(channel.streamUrl, neighbours.map { it.streamUrl })
                val endpoints = app.tiviate.player.NeighborWarm.endpointsToWarm(channel.streamUrl, neighbours.map { it.streamUrl })
                if (hosts.isNotEmpty() || endpoints.isNotEmpty()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        app.tiviate.player.NeighborWarm.resolve(hosts)
                        // Bare TCP only (no HTTP request): warms the path, opens no stream session.
                        app.tiviate.player.NeighborWarm.preconnect(endpoints)
                    }
                }
            }
            // Resolver pre-warming, phone included (KSWEB on the phone is the common case).
            // MPD/DRM channels keep their own route and are never resolved early.
            val settings = graph.settings.settings.first()
            if (!settings.avs.neighborResolvePrewarm) return@launch
            val resolvers = neighbours.filter {
                it.drmScheme == null && it.manifestType?.lowercase() !in setOf("mpd", "dash") &&
                    app.tiviate.player.ResolvePrewarm.isResolverUrl(it.streamUrl)
            }
            if (resolvers.isEmpty()) return@launch
            kotlinx.coroutines.coroutineScope {
                resolvers.forEach { neighbour ->
                    launch {
                        app.tiviate.player.ResolvePrewarm.warm(
                            graph.http,
                            neighbour.streamUrl,
                            neighbour.requestHeaders(),
                            neighbour.userAgent ?: playlistUserAgent ?: settings.defaultUserAgent
                                ?: app.tiviate.data.sync.HttpClients.defaultUserAgent,
                        )
                    }
                }
            }
        }
    }

    /** Previous channel ("last channel"): swaps back and forth between the last two. */
    /** Up to three channels watched before [except] (the one playing and the previous one), newest first (Reddit). */
    suspend fun earlierChannels(except: Set<Long>): List<ChannelEntity> {
        val pid = _playlist.value?.id ?: return emptyList()
        return repo.list(pid, Category.Recent).filter { it.id !in except }.take(3)
    }

    fun playEarlier(channel: ChannelEntity) {
        tune(channel)
        showBanner()
    }

    fun previousChannel() {
        controller.previous.value?.let { tune(it) } ?: showToast(t("No previous channel yet"))
        showBanner()
    }

    private var peeking = false

    /** With the info bar up, Left/Right show the next/previous channel's info without switching; OK switches. */
    fun peek(forward: Boolean) {
        val pid = _playlist.value?.id ?: return
        // A zap's delayed tune must not fire under the peek.
        tuneJob?.cancel()
        viewModelScope.launch {
            // Serialised with zap: rapid Left/Right peeks used to complete out of
            // order and land on a channel the viewer had already moved past.
            val next = zapLock.withLock {
                val from = _pending.value ?: controller.current.value ?: return@launch
                runCatching { repo.neighbor(pid, _category.value, from, forward) }.getOrNull()
                    ?.also { peeking = true; _pending.value = it }
            } ?: return@launch
            showBanner()
        }
    }

    /** OK on a peeked channel tunes it; returns false when nothing was being peeked. */
    fun commitPeek(): Boolean {
        val p = _pending.value
        if (!peeking || p == null) return false
        peeking = false
        tune(p)
        return true
    }

    /** Zaps within the current category. Rapid presses only move the banner; the stream follows 120 ms after the last press. */
    fun zap(forward: Boolean) {
        val pid = _playlist.value?.id ?: return
        viewModelScope.launch {
            // One press at a time: each starts from where the previous one landed (CH+ x3 = three channels on).
            val next = try {
                zapLock.withLock {
                    val from = _pending.value ?: controller.current.value ?: return@launch
                    // A zap is not a peek: commitPeek must not later tune the zapped-to
                    // channel a second time (or report a peek that never happened).
                    peeking = false
                    repo.neighbor(pid, _category.value, from, forward)?.also { _pending.value = it }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(t("Failed")); return@launch
            } ?: return@launch
            showBanner()
            tuneJob?.cancel()
            tuneJob = viewModelScope.launch {
                delay(120)
                tune(next)
            }
        }
    }

    /** A remote button's "Hide channel" (Reddit, Tokyotree): the channel playing leaves the list and the next one plays. */
    fun hideCurrent() {
        val pid = _playlist.value?.id ?: return
        val ch = controller.current.value ?: return
        viewModelScope.launch {
            val next = repo.neighbor(pid, _category.value, ch, forward = true)?.takeIf { it.id != ch.id }
            repo.setHidden(ch.playlistId, listOf(ch.stableKey), true)
            showToast(app.tiviate.ui.t("Hidden — show it again in Manage visibility"))
            next?.let { tune(it) }
        }
    }

    /** [save] = false while the viewer is only moving through the groups; [rememberGroup] saves it later. */
    fun selectCategory(category: Category, save: Boolean = true) {
        _category.value = category
        if (save) rememberGroup()
        // Browsing to another group with the list up: that group's EPG preloads whole too.
        if (_overlay.value is Overlay.Panel) preloadCategoryEpg()
    }

    private var savedGroup: String? = null

    fun rememberGroup() {
        val g = Category.remember(_category.value)
        if (g == savedGroup) return
        savedGroup = g
        viewModelScope.launch { graph.settings.update { it.copy(lastGroup = g) } }
    }

    fun switchPlaylist(id: Long) {
        if (controller.needsPlaylistPin(id) { switchPlaylist(id) }) return
        viewModelScope.launch {
            try {
                savedGroup = null
                graph.settings.update { it.copy(activePlaylistId = id, lastChannelKey = null, lastGroup = null) }
                if (graph.settings.settings.first().updateOnSwitch) graph.appScope.launch { graph.playlists.sync(id).collect { } }
                val opening = graph.settings.settings.first().let { if (it.openPlaylistOn == app.tiviate.data.OpenOn.FAVORITES || it.favoritesOnly) Category.Favorites else Category.All }
                _category.value = opening
                controller.stop()
                ensurePlaying(categoryOverride = opening)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(t("Failed"))
            }
        }
    }

    /** Loads now/next for [refs] that aren't cached yet or whose programme has since ended. */
    /** The guide links recently on screen (newest last); only these are kept and refreshed. */
    private val recentRefs = LinkedHashSet<String>()

    /** Guide links of the category the TV channel list has open: all preloaded, never evicted. */
    private var preloadedRefs: Set<String> = emptySet()
    private var preloadJob: Job? = null
    private var preloadKey: Pair<Long, Category>? = null
    private var preloadDoneAt = 0L

    fun loadNowNext(refs: Collection<String>) {
        for (r in refs) { recentRefs.remove(r); recentRefs.add(r) }
        if (recentRefs.size > RECENT_REFS) {
            val drop = recentRefs.size - RECENT_REFS
            val iter = recentRefs.iterator()
            repeat(drop) { iter.next(); iter.remove() }
            // The preloaded category stays whole: evicting it here put the remote back to
            // waiting for a query on every channel it had not rested on yet.
            val keep = recentRefs + preloadedRefs
            nowNext.keys.retainAll(keep)
            nowNextApplied.keys.retainAll(keep)
        }
        val now = System.currentTimeMillis()
        val missing = refs.filter { nowNext[it]?.isStaleAt(now) ?: true }
        if (missing.isNotEmpty()) reloadNowNext(missing)
    }

    /**
     * TV: as soon as the channel list is up, load the EPG of every channel in the category —
     * now/next for the rows and the timetable beside them — in large batches, instead of
     * querying each channel as the remote lands on it. Batches are as big as the SQLite
     * variable limit allows (900 links a query, see chunkedIn); they run one after another
     * off the UI thread and fill the maps as they land, so the first rows show at once and
     * the rest are already there when the remote reaches them. Switching category or closing
     * the list cancels the remainder. [force] reloads after a guide refresh swapped the data.
     */
    private fun preloadCategoryEpg(force: Boolean = false) {
        if (app.tiviate.BuildConfig.FORM_FACTOR != "tv") return
        val pid = _playlist.value?.id ?: return
        val category = _category.value
        val key = pid to category
        // Already loading this category, or loaded it moments ago (Left/Right between the
        // list's levels reopens the panel): the EPG on screen is that load's, keep it.
        if (!force && preloadKey == key &&
            (preloadJob?.isActive == true || System.currentTimeMillis() - preloadDoneAt < PRELOAD_FRESH_MS)
        ) return
        preloadKey = key
        preloadJob?.cancel()
        preloadJob = viewModelScope.launch {
            val refs = runCatching { repo.epgRefs(pid, category) }.getOrDefault(emptyList())
            if (!isActive || _playlist.value?.id != pid || _category.value != category) return@launch
            preloadedRefs = refs.toSet()
            // The previous category's timetable goes; its now/next may stay for the banner.
            channelProgrammes.keys.retainAll(preloadedRefs)
            val now = System.currentTimeMillis()
            val seq = ++nowNextSeq
            for (chunk in refs.chunked(PRELOAD_BATCH)) {
                // Closed or switched away mid-load: the next open starts its own preload.
                if (_overlay.value !is Overlay.Panel || _playlist.value?.id != pid || _category.value != category) return@launch
                val loaded = runCatching { repo.programmes(chunk, now, now + 24 * 3_600_000L) }.getOrDefault(emptyMap())
                if (!isActive) return@launch
                for (ref in chunk) {
                    val list = loaded[ref].orEmpty()
                    if (channelProgrammes[ref] != list) channelProgrammes[ref] = list
                    if ((nowNextApplied[ref] ?: 0L) <= seq) {
                        nowNextApplied[ref] = seq
                        val current = list.firstOrNull { it.startMs <= now && it.stopMs > now }
                        val next = list.firstOrNull { it.startMs >= (current?.stopMs ?: now) && it !== current }
                        val fresh = NowNext(current, next)
                        if (nowNext[ref] != fresh) nowNext[ref] = fresh
                    }
                }
            }
            preloadDoneAt = System.currentTimeMillis()
        }
    }

    // Reloads race (stale check vs guide refresh): a slower older query must not
    // land after a newer one and put the old programmes back.
    private var nowNextSeq = 0L
    private val nowNextApplied = HashMap<String, Long>()

    /** Replaces cached entries in place (no blank flash while the new info loads). */
    private fun reloadNowNext(refs: Collection<String>) {
        if (refs.isEmpty()) return
        val wanted = refs.toList()
        val seq = ++nowNextSeq
        viewModelScope.launch {
            // A failed lookup keeps the cached rows and retries on the next check,
            // instead of taking viewModelScope (and the app) down with it.
            val result = runCatching { repo.nowNext(wanted) }.getOrDefault(emptyMap())
            for (ref in wanted) {
                if ((nowNextApplied[ref] ?: 0L) > seq) continue
                nowNextApplied[ref] = seq
                val fresh = result[ref] ?: NowNext(null, null)
                if (nowNext[ref] != fresh) nowNext[ref] = fresh
            }
        }
    }

    init {
        // Programmes end while the banner or list is on screen; a guide refresh brings new data.
        viewModelScope.launch {
            while (true) {
                delay(NOW_NEXT_CHECK_MS)
                val now = System.currentTimeMillis()
                reloadNowNext(nowNext.filterValues { it.isStaleAt(now) }.keys)
            }
        }
        // Only the changed sources' rows reload, coalesced: a multi-source guide refresh used to
        // reload every cached row once per source and stutter the remote on low-end boxes.
        viewModelScope.launch {
            var pendingAll = false
            val pending = HashSet<Long>()
            var job: Job? = null
            repo.guideSourceChanges().collect { changed ->
                if (changed == null) pendingAll = true else pending += changed
                job?.cancel()
                job = viewModelScope.launch {
                    delay(600)
                    val all = pendingAll
                    val ids = pending.toSet()
                    pendingAll = false
                    pending.clear()
                    reloadNowNext(nowNext.keys.filter { ref ->
                        (ref in recentRefs || ref in preloadedRefs) && (all || ref.substringBefore(':').toLongOrNull() in ids)
                    })
                    // The timetable cache holds the old guide too: reload it whole while the list is up.
                    if (_overlay.value is Overlay.Panel) preloadCategoryEpg(force = true)
                }
            }
        }
        viewModelScope.launch {
            controller.current.filterNotNull().distinctUntilChanged().collect {
                sourceCount.value = 1
                siblingCache = emptyList()
            }
        }
        viewModelScope.launch { controller.notices.collect { showToast(t(it)) } }
        // Switching to another link of the same channel (by hand or after a failure) says so; the siblings
        // are looked up here only for such a switch, never on a normal channel change.
        viewModelScope.launch {
            controller.playingFrom.collect { from ->
                val own = controller.current.value ?: return@collect
                if (from == null || from.playlist.id != own.playlistId || from.channel.id == own.id) return@collect
                if (siblingCache.isEmpty()) runCatching { repo.siblingSources(own) }.onSuccess {
                    // Tuning away during the lookup reset the cache; don't refill it
                    // with the previous channel's links.
                    if (controller.current.value?.id == own.id) {
                        siblingCache = it
                        sourceCount.value = 1 + it.size
                    }
                }
                showToast(tf("Switched to link %d", currentLine()))
            }
        }
    }

    fun toggleFavorite(channel: ChannelEntity) {
        viewModelScope.launch {
            // viewModelScope has no exception handler: a failed toggle crashed instead
            // of saying so (the menu value simply never changed).
            runCatching { repo.toggleFavorite(channel.playlistId, channel.stableKey) }
                .onSuccess { added -> showToast(if (added) t("Added to Favorites") else t("Removed from Favorites")) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; showToast(t("Failed")) }
        }
    }

    fun digit(d: Int) {
        numberEntry.append(d, SystemClock.elapsedRealtime())
        _numberText.value = numberEntry.text
        numberJob?.cancel()
        numberJob = viewModelScope.launch {
            delay(1_550)
            val number = numberEntry.commitIfDue(SystemClock.elapsedRealtime())
            _numberText.value = numberEntry.text
            val pid = _playlist.value?.id ?: return@launch
            // "Number favorites" / "Number every group" (r/Tiviate, discussion #56): a number picks that place in the group.
            val s = graph.settings.settings.first()
            val byPlace = app.tiviate.data.numbersFromOne(_category.value, s.numberEachGroup, s.numberFavorites)
            val channel = number?.let {
                runCatching { if (byPlace) repo.channelAt(pid, _category.value, it) else repo.byNumber(pid, it) }.getOrNull()
            }
            if (channel != null) {
                tune(channel)
                showBanner()
            } else if (number != null) {
                showToast(tf("No channel %d", number))
            }
        }
    }

    /**
     * True while the viewer opened the info bar themselves (Info key) or is peeking: only then do
     * Left/Right look at other channels. The info bar that pops up after a switch leaves Left/Right
     * to open the groups and the guide.
     */
    var canPeek = false
        private set

    /** Info key: the info bar, with Left/Right peeking at the neighbouring channels. */
    fun showInfo() {
        showBanner()
        if (_overlay.value == Overlay.Banner) canPeek = true
    }

    fun showBanner() {
        if (_overlay.value != Overlay.None && _overlay.value != Overlay.Banner) return
        _overlay.value = Overlay.Banner
        bannerJob?.cancel()
        bannerJob = viewModelScope.launch {
            delay(graph.settings.settings.first().bannerTimeoutMs.toLong())
            if (_overlay.value == Overlay.Banner) _overlay.value = Overlay.None
            _pending.value = null
            peeking = false
            canPeek = false
        }
    }

    fun open(overlay: Overlay) {
        bannerJob?.cancel()
        canPeek = false
        _overlay.value = overlay
        // The channel list is up: its whole category's EPG loads now, not channel by channel.
        if (overlay is Overlay.Panel) preloadCategoryEpg()
    }

    fun close() {
        if (peeking) { peeking = false; _pending.value = null }
        canPeek = false
        _overlay.value = Overlay.None
        rememberGroup() // a group browsed to in the channel list is kept
    }

    fun togglePause() = controller.engine.togglePause()

    fun showToast(text: String) {
        _toast.value = text
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            delay(2_000)
            _toast.value = null
        }
    }

    /** [channel]'s place (from 1) in [category], or null when it isn't listed there. */
    suspend fun placeOf(category: Category, channel: ChannelEntity): Int? {
        val pid = _playlist.value?.id ?: return null
        return repo.placeOf(pid, category, channel)
    }

    suspend fun positionOf(category: Category, channel: ChannelEntity): Int {
        val pid = _playlist.value?.id ?: return 0
        return repo.positionOf(pid, category, channel)
    }

    fun refreshGuide() {
        val pid = _playlist.value?.id ?: return
        graph.appScope.launch {
            // Cached info reloads on the guide version change; a failure was only logged
            // by appScope, leaving "Updating…" as the last word for ever.
            runCatching { graph.playlists.refreshGuide(pid) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; showToast(t("Couldn't update the TV guide")) }
        }
        showToast(t("Updating the TV guide…"))
    }

    companion object {
        /** Channels scrolled past long ago are dropped: refreshing thousands every half hour stalled zapping. */
        private const val RECENT_REFS = 200
        private const val NOW_NEXT_CHECK_MS = 30_000L
        /** Guide links per preload query: the most one IN list may bind (999 variables, API <= 30). */
        private const val PRELOAD_BATCH = 900
        /** A category preloaded this recently is not preloaded again on a panel level change. */
        private const val PRELOAD_FRESH_MS = 5 * 60_000L

        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory { initializer { PlayerViewModel(graph) } }
    }
}
