package app.tiviate.ui.guide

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
import app.tiviate.data.db.CategoryRow
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.ProgrammeEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class GuideViewModel(private val graph: AppGraph) : ViewModel() {

    private val repo = graph.channels

    private val _playlist = MutableStateFlow<PlaylistEntity?>(null)
    val playlist: StateFlow<PlaylistEntity?> = _playlist

    private val _category = MutableStateFlow<Category>(Category.All)
    val category: StateFlow<Category> = _category

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    /** Row of the playing channel when the guide opened. */
    var initialRow = 0
        private set

    /** Row of [channel] in the current playlist and category, for screens that position themselves. */
    suspend fun rowOf(channel: ChannelEntity?): Int {
        val p = _playlist.value ?: return 0
        return channel?.let { repo.positionOf(p.id, _category.value, it) } ?: 0
    }

    val playlists: StateFlow<List<PlaylistEntity>> = graph.playlists.playlists
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val customGroups: StateFlow<List<app.tiviate.data.db.CustomGroupEntity>> = _playlist.filterNotNull().flatMapLatest { repo.customGroupsIn(it.id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val groups: StateFlow<List<CategoryRow>> = _playlist.filterNotNull()
        .flatMapLatest { repo.groups(it.id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val channels: Flow<PagingData<ChannelEntity>> = combine(_playlist, _category) { p, c -> p to c }
        .flatMapLatest { (p, c) -> if (p == null) emptyFlow() else repo.page(p.id, c) }
        .cachedIn(viewModelScope)

    /** Programmes per guide reference, loaded for the rows on screen and the window around the view. */
    val programmes = mutableStateMapOf<String, List<ProgrammeEntity>>()
    private val loadedFrom = HashMap<String, Long>()
    private val loadedTo = HashMap<String, Long>()
    // Loads race: a slow query for an older window (or from before a guide swap) must not
    // land after a newer one and leave the row showing the older programmes.
    private var loadSeq = 0L
    private val appliedSeq = HashMap<String, Long>()

    private var openJob: Job? = null

    /**
     * Called each time the guide opens: picks up the active playlist, group and playing channel.
     * [categoryOverride] (a playlist switch opening on Favorites) wins over the remembered
     * group; applying it after open() instead raced open's own restore and was overwritten.
     */
    fun open(categoryOverride: Category? = null) {
        _ready.value = false
        // A second open (lifecycle + playlist switch) must not let the older, slower
        // one land last and restore the previous playlist/category over the new.
        openJob?.cancel()
        openJob = viewModelScope.launch {
            val settings = graph.settings.settings.first()
            // Ready either way: with no playlist the guide is empty, not loading for ever
            // (initialisation and the empty-group focus both wait on this).
            val pid = settings.activePlaylistId ?: run { _ready.value = true; return@launch }
            val p = graph.playlists.get(pid) ?: run { _ready.value = true; return@launch }
            _category.value = categoryOverride
                ?: if (settings.favoritesOnly) Category.Favorites else repo.restoreGroup(pid, settings.lastGroup)
            savedGroup = settings.lastGroup
            _playlist.value = p
            // Nothing starts by itself: the guide opens on the playing channel, or the last watched one; OK plays it.
            val focusOn = graph.player.current.value ?: settings.lastChannelKey?.let { repo.byKey(pid, it) }
            // Played from Search or Sports, the channel can be in another group than the one the guide reopens on (owner,
            // 15 Dec: Back from a news channel showed Movies' first row): the guide opens on its own group then, else on All.
            if (focusOn != null && focusOn.playlistId == pid && categoryOverride == null && !settings.favoritesOnly && !repo.contains(pid, _category.value, focusOn)) {
                val own = focusOn.groupName?.takeIf { it.isNotBlank() }?.let { Category.Group(it) }
                listOfNotNull(own, Category.All).firstOrNull { repo.contains(pid, it, focusOn) }?.let { _category.value = it }
            }
            initialRow = focusOn?.let { repo.positionOf(pid, _category.value, it) } ?: 0
            // Guide about to run out (provider publishes day by day): fetch it again in the background.
            graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { graph.playlists.refreshGuideIfRunningOut(pid) }
            _ready.value = true
        }
    }

    init {
        // A guide refresh swapped in new programmes: reload only the changed sources' rows that are
        // on screen, in place, coalescing a multi-source refresh into one reload. Reloading every
        // loaded channel per source swap made the remote stutter on low-end boxes.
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
                    val refs = loadedFrom.keys.filter { ref ->
                        all || ref.substringBefore(':').toLongOrNull() in ids
                    }
                    val seq = ++loadSeq
                    for ((window, windowRefs) in refs.groupBy { loadedFrom.getValue(it) to loadedTo.getValue(it) }) {
                        // Like ensureProgrammes: a failed reload keeps the old rows and
                        // must not escape viewModelScope and crash the guide.
                        val loaded = try {
                            repo.programmes(windowRefs, window.first, window.second)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            continue
                        }
                        for (ref in windowRefs) {
                            if (loadedFrom[ref] != window.first || loadedTo[ref] != window.second) continue
                            if ((appliedSeq[ref] ?: 0L) > seq) continue
                            appliedSeq[ref] = seq
                            val fresh = loaded[ref].orEmpty()
                            if (programmes[ref] != fresh) programmes[ref] = fresh
                        }
                    }
                }
            }
        }
    }

    /** Guide links of the open category, preloaded whole; the scroll eviction never drops them. */
    private var preloadedRefs: Set<String> = emptySet()
    private var preloadJob: Job? = null

    /**
     * TV: as soon as the guide opens (or the group changes), load every channel's programmes
     * for the shown window in the largest batches one query may bind (900 links), instead of
     * loading each row as the remote reaches it. Batches land one after another, so the rows
     * on screen fill first and the rest are ready before the remote gets there.
     */
    fun preloadAllProgrammes(fromMs: Long, toMs: Long) {
        if (app.tiviate.BuildConfig.FORM_FACTOR != "tv") return
        val pid = _playlist.value?.id ?: return
        val category = _category.value
        preloadJob?.cancel()
        preloadJob = viewModelScope.launch {
            val refs = runCatching { repo.epgRefs(pid, category) }.getOrDefault(emptyList())
            if (!isActive || _playlist.value?.id != pid || _category.value != category) return@launch
            preloadedRefs = refs.toSet()
            // The previous group's rows go, so memory holds one category, not every visited one.
            loadedFrom.keys.retainAll(preloadedRefs); loadedTo.keys.retainAll(preloadedRefs)
            programmes.keys.retainAll(preloadedRefs); appliedSeq.keys.retainAll(preloadedRefs)
            for (chunk in refs.chunked(PRELOAD_BATCH)) {
                if (_playlist.value?.id != pid || _category.value != category) return@launch
                fetchProgrammes(chunk, fromMs, toMs)
            }
        }
    }

    /** Loads programmes for [refs] so that [fromMs, toMs] is covered, with a margin for scrolling. */
    fun ensureProgrammes(refs: Collection<String>, fromMs: Long, toMs: Long) {
        if (loadedFrom.size > 300) {
            // Long scrolls kept every channel's programmes in memory; keep the rows on
            // screen and the preloaded category (dropping it undid the whole preload).
            val keep = refs.toSet() + preloadedRefs
            loadedFrom.keys.retainAll(keep); loadedTo.keys.retainAll(keep); programmes.keys.retainAll(keep); appliedSeq.keys.retainAll(keep)
        }
        viewModelScope.launch { fetchProgrammes(refs, fromMs, toMs) }
    }

    private suspend fun fetchProgrammes(refs: Collection<String>, fromMs: Long, toMs: Long) {
        val need = refs.filter { ref -> (loadedFrom[ref] ?: Long.MAX_VALUE) > fromMs || (loadedTo[ref] ?: Long.MIN_VALUE) < toMs }
        if (need.isEmpty()) return
        val from = fromMs - 2 * HOUR
        val to = toMs + 4 * HOUR
        need.forEach { loadedFrom[it] = from; loadedTo[it] = to }
        val seq = ++loadSeq
        val loaded = try {
            repo.programmes(need.toList(), from, to)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // The markers above were set before the query: clear them (where still
            // ours) so the next ask retries instead of showing no guide for ever.
            for (ref in need) {
                if (loadedFrom[ref] == from && loadedTo[ref] == to) { loadedFrom.remove(ref); loadedTo.remove(ref) }
            }
            return
        }
        for (ref in need) {
            // Evicted, or a newer load (window or guide swap) already landed: keep that.
            if (loadedFrom[ref] != from || loadedTo[ref] != to) continue
            if ((appliedSeq[ref] ?: 0L) > seq) continue
            appliedSeq[ref] = seq
            programmes[ref] = loaded[ref].orEmpty()
        }
    }

    /** [save] = false while the viewer is only moving through the groups; [rememberGroup] saves it later. */
    fun selectCategory(c: Category, save: Boolean = true) {
        _category.value = c
        initialRow = 0
        if (save) rememberGroup()
    }

    private var savedGroup: String? = null

    fun rememberGroup() {
        val g = Category.remember(_category.value)
        if (g == savedGroup) return
        savedGroup = g
        viewModelScope.launch { graph.settings.update { it.copy(lastGroup = g) } }
    }

    private val prefetched = mutableSetOf<Long>()

    /** Logos of this playlist's channels, fetched in the background once per run. */
    fun prefetchLogos(context: android.content.Context, sizePx: Int) {
        val pid = _playlist.value?.id ?: return
        if (!prefetched.add(pid)) return
        viewModelScope.launch {
            // Background only: a failure must not crash the guide, and a later visit retries.
            runCatching {
                val channels = repo.list(pid, Category.All, limit = 600)
                app.tiviate.ui.components.prefetchLogos(context, channels, sizePx)
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; prefetched.remove(pid) }
        }
    }

    /** The channel's own playlist (Favorites from all playlists lists other playlists' channels too). */
    private fun playlistOf(channel: ChannelEntity) = _playlist.value?.takeIf { it.id == channel.playlistId } ?: playlists.value.firstOrNull { it.id == channel.playlistId }

    fun tune(channel: ChannelEntity) = graph.player.tune(channel, playlistOf(channel)?.userAgent)

    /** A programme that already aired, from the channel's archive; false when it has none. */
    fun playCatchup(channel: ChannelEntity, block: FocusBlock): Boolean =
        graph.player.playCatchup(channel, playlistOf(channel), block.programme?.title, block.startMs, block.stopMs)

    /** Shows another playlist: its first (or last watched) channel starts in the preview. */
    fun switchPlaylist(id: Long) {
        if (graph.player.needsPlaylistPin(id) { switchPlaylist(id) }) return
        // At once, before anything can save the old playlist's group for the new one.
        _category.value = Category.All
        savedGroup = Category.remember(Category.All)
        viewModelScope.launch {
            try {
                graph.player.stop()
                graph.settings.update { it.copy(activePlaylistId = id, lastChannelKey = null, lastGroup = null) }
                val s = graph.settings.settings.first()
                open(if (s.openPlaylistOn == app.tiviate.data.OpenOn.FAVORITES || s.favoritesOnly) Category.Favorites else null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                open() // back to a ready guide on whichever playlist is active, not a crash
            }
        }
    }

    companion object {
        private const val HOUR = 3_600_000L
        /** Guide links per preload query: the most one IN list may bind (999 variables, API <= 30). */
        private const val PRELOAD_BATCH = 900
        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory { initializer { GuideViewModel(graph) } }
    }
}
