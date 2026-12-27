package app.tiviate.ui.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import app.tiviate.AppGraph
import app.tiviate.BuildConfig
import app.tiviate.data.Parental
import app.tiviate.data.PlaylistChannel
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.RecordingStatus
import app.tiviate.data.db.accountKey
import app.tiviate.data.sync.HttpClients
import app.tiviate.player.FlvFixingExtractors
import app.tiviate.player.StreamType
import app.tiviate.player.SubtitleClockExtractorsFactory
import app.tiviate.player.SubtitleClockHlsExtractorFactory
import app.tiviate.ui.FormFactor
import app.tiviate.ui.LocalFormFactor
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

private const val TILES = 4

enum class TileMove { LEFT, RIGHT, UP, DOWN }

/**
 * 2 × 2, one big and three small, two side by side (Reddit, dberthia: more layouts), one big and two small, or a small
 * picture over a big one (D#122; IPTVnator's floating window). [tiles]: how many play; the others stay closed.
 */
internal enum class MultiLayout(val tiles: Int) { GRID(4), BIG(4), TWO(2), BIG_TWO(3), PIP(2) }

/** The layout chosen in Settings: [name] for the newer ones, else the two switches older versions kept. */
internal fun multiLayout(big: Boolean, two: Boolean, name: String = ""): MultiLayout = when {
    name == MultiLayout.BIG_TWO.name -> MultiLayout.BIG_TWO
    name == MultiLayout.PIP.name -> MultiLayout.PIP
    two -> MultiLayout.TWO
    big -> MultiLayout.BIG
    else -> MultiLayout.GRID
}

/** [to] as the three stored settings (two switches for the older layouts, a name for the newer ones). */
internal fun app.tiviate.data.AppSettings.withMultiLayout(to: MultiLayout) = copy(
    multiViewBig = to == MultiLayout.BIG, multiViewTwo = to == MultiLayout.TWO,
    multiViewLayout = if (to == MultiLayout.BIG_TWO || to == MultiLayout.PIP) to.name else "",
)

internal fun multiViewMove(selected: Int, move: TileMove, big: Boolean): Int = multiViewMove(selected, move, if (big) MultiLayout.BIG else MultiLayout.GRID)

/** The tile the D-pad moves to: in 2 × 2, with one big tile (0) left and three small (1-3) down the right, or two side by side. */
internal fun multiViewMove(selected: Int, move: TileMove, layout: MultiLayout): Int = when (layout) {
    MultiLayout.BIG -> when (move) {
        TileMove.LEFT -> 0
        TileMove.RIGHT -> if (selected == 0) 1 else selected
        TileMove.UP -> if (selected >= 2) selected - 1 else selected
        TileMove.DOWN -> if (selected in 1..2) selected + 1 else selected
    }
    MultiLayout.TWO, MultiLayout.PIP -> when (move) {
        TileMove.LEFT -> 0
        TileMove.RIGHT -> 1
        TileMove.UP, TileMove.DOWN -> selected
    }
    MultiLayout.BIG_TWO -> when (move) {
        TileMove.LEFT -> 0
        TileMove.RIGHT -> if (selected == 0) 1 else selected
        TileMove.UP -> if (selected == 2) 1 else selected
        TileMove.DOWN -> if (selected == 1) 2 else selected
    }
    MultiLayout.GRID -> when (move) {
        TileMove.LEFT -> if (selected % 2 == 1) selected - 1 else selected
        TileMove.RIGHT -> if (selected % 2 == 0) selected + 1 else selected
        TileMove.UP -> if (selected >= 2) selected - 2 else selected
        TileMove.DOWN -> if (selected < 2) selected + 2 else selected
    }
}

/** TV: [multiViewMove] with the edges wrapped round, so no arrow stops dead at a tile's side. */
internal fun tvMultiViewMove(selected: Int, move: TileMove, layout: MultiLayout): Int {
    val at = selected.coerceIn(0, layout.tiles - 1)
    return when (layout) {
        MultiLayout.GRID -> when (move) {
            TileMove.LEFT, TileMove.RIGHT -> if (at % 2 == 0) at + 1 else at - 1
            TileMove.UP, TileMove.DOWN -> if (at < 2) at + 2 else at - 2
        }
        MultiLayout.BIG -> when (move) {
            TileMove.LEFT -> if (at == 0) 1 else 0
            TileMove.RIGHT -> if (at == 0) 1 else 0
            TileMove.UP -> when (at) { 0 -> 3; 1 -> 3; else -> at - 1 }
            TileMove.DOWN -> when (at) { 0 -> 1; 3 -> 1; else -> at + 1 }
        }
        MultiLayout.BIG_TWO -> when (move) {
            TileMove.LEFT -> if (at == 0) 1 else 0
            TileMove.RIGHT -> if (at == 0) 1 else 0
            TileMove.UP -> when (at) { 0 -> 2; 1 -> 2; else -> 1 }
            TileMove.DOWN -> when (at) { 0 -> 1; 1 -> 2; else -> 1 }
        }
        MultiLayout.TWO, MultiLayout.PIP -> if (at == 0) 1 else 0
    }
}

/**
 * Up to four channels at once (2 × 2, or one big and three small: Settings → Playback). The selected tile has the sound and a yellow frame. Remote: the
 * D-pad picks a tile, OK chooses its channel, Back shows the selected one fullscreen. Touch: tap a tile to
 * select it, tap it again to choose its channel. Each tile is a small player of its own (at most 720p, so
 * low-end TVs keep up); each one uses one of the provider's connections.
 */
@Composable
fun MultiViewScreen() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val tiles = remember { mutableStateListOf<TileChoice?>(*arrayOfNulls(TILES)) }
    var selected by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    val root = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    // Each provider account's max_connections, asked once per visit.
    val limits = remember { mutableMapOf<String, Int?>() }
    // One pick at a time, each counting the ones before it (asking a limit can take seconds); a newer pick or
    // Empty for a tile replaces one still waiting.
    val pickLock = remember { Mutex() }
    val picks = remember { arrayOfNulls<Job>(TILES) }
    // A pick can wait seconds on an account limit: the tile says so instead of looking
    // unchanged (or empty) until the channel suddenly appears.
    val pendingTiles = remember { mutableStateListOf(*Array(TILES) { false }) }
    val pendingTokens = remember { IntArray(TILES) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { delay(2_000); toast = null } }
    val layout by produceState(MultiLayout.GRID) { graph.settings.screenSettings.collect { value = multiLayout(it.multiViewBig, it.multiViewTwo, it.multiViewLayout) } }
    // Layouts with a main picture: a small one's channel can swap into it.
    val big = layout == MultiLayout.BIG || layout == MultiLayout.BIG_TWO || layout == MultiLayout.PIP
    // Sound off for every tile (IPTV Deck's Mute all); otherwise the selected tile is heard.
    var muted by remember { mutableStateOf(false) }
    val playlistUa by produceState<String?>(null) {
        value = graph.settings.settings.first().activePlaylistId?.let { graph.playlists.get(it)?.userAgent }
    }

    // The channel on screen starts in the first tile (from the playlist it was playing from); the main player rests meanwhile.
    LaunchedEffect(Unit) {
        val current = graph.player.current.value
        val from = graph.player.playingFrom.value
        graph.player.stop()
        if (tiles[0] == null && current != null) {
            val playing = from ?: graph.playlists.get(current.playlistId)?.let { PlaylistChannel(current, it) }
            tiles[0] = TileChoice(current, playing, from?.let { tf("Playing from %s", it.playlist.name) })
        }
        // Ask Tiviate → "show these together": the channels it found, tile by tile (within the account's connections).
        graph.multiViewChannels.value.takeIf { it.isNotEmpty() }?.let { chosen ->
            graph.multiViewChannels.value = emptyList()
            chosen.take(TILES).forEachIndexed { i, ch -> tiles[i] = withinLimit(graph, ch, tiles.filterIndexed { j, _ -> j < i }.filterNotNull(), limits) }
        }
        // Sports → Watch in multi-view: the game's channel in the next tile (within the account's connections).
        graph.multiViewExtra.value?.let { extra ->
            graph.multiViewExtra.value = null
            if (extra.stableKey != current?.stableKey || extra.playlistId != current?.playlistId) {
                tiles[1] = withinLimit(graph, extra, tiles.filterIndexed { i, _ -> i != 1 }.filterNotNull(), limits)
            }
        }
        // Retried until it takes: Compose 1.11 doesn't throw for a target not laid out yet, so focusSoon stopped at its
        // first try and OK right after opening did nothing until an arrow was pressed. The root is a plain focus target.
        repeat(60) { if (root.tryFocus()) return@LaunchedEffect; delay(16) }
    }
    if (LocalFormFactor.current == FormFactor.PHONE) {
        DisposableEffect(Unit) {
            val activity = context as? Activity
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { activity?.let { app.tiviate.ui.phone.Rotation.free(it) } }
        }
    }
    // Back: the selected channel fullscreen (the main player takes over).
    fun leave() {
        val channel = (tiles[selected] ?: tiles.firstOrNull { it != null })?.picked
        nav.back()
        channel?.let { graph.player.tune(it, playlistUa) }
    }
    BackHandler(enabled = !picking) { leave() }
    // One big and three small: a small tile's channel swaps into the big one (an imd-tv idea). Also straight from the
    // tile: hold OK, or on a touch screen a double tap or a long press (discussion #122, AlexYangYH).
    fun makeMain(i: Int): Boolean {
        if (!big || i == 0 || tiles[i] == null) return false
        val small = tiles[i]
        tiles[i] = tiles[0]
        tiles[0] = small
        selected = 0
        return true
    }
    val okPress = remember { app.tiviate.ui.components.LongPressDetector() }
    val tvMulti = Tokens.IsTv && LocalFormFactor.current == FormFactor.TV
    var rootHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(rootHasFocus, picking) {
        if (!tvMulti || picking || rootHasFocus) return@LaunchedEffect
        delay(400)
        repeat(30) { if (root.tryFocus()) return@LaunchedEffect; delay(16) }
    }

    Column(
        Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).testTag("multiview_screen")
            .onFocusChanged { rootHasFocus = it.hasFocus }
            .focusRequester(root)
            .onKeyEvent { e ->
                if (picking) return@onKeyEvent false
                val code = e.nativeKeyEvent.keyCode
                if (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER) {
                    when (okPress.onKey(e.nativeKeyEvent)) {
                        app.tiviate.ui.components.KeyAction.Short -> picking = true
                        app.tiviate.ui.components.KeyAction.Long -> if (!makeMain(selected)) picking = true
                        app.tiviate.ui.components.KeyAction.None -> Unit
                    }
                    return@onKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                fun move(tileMove: TileMove): Boolean {
                    selected = if (tvMulti) tvMultiViewMove(selected, tileMove, layout) else multiViewMove(selected, tileMove, layout)
                    return true
                }
                when (code) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> move(TileMove.LEFT)
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> move(TileMove.RIGHT)
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> move(TileMove.UP)
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> move(TileMove.DOWN)
                    else -> false
                }
            }
            .focusable(),
    ) {
        @Composable
        fun tile(i: Int, modifier: Modifier) = Tile(
            choice = tiles[i], index = i, selected = i == selected, sound = i == selected && !muted, http = graph.http,
            overlay = layout == MultiLayout.PIP && i == 1, pending = pendingTiles[i],
            modifier = modifier.pointerInput(i) {
                // Double tap / long press swaps a small tile into the main picture; where
                // there is no main picture (or the tile is empty) it chooses a channel,
                // as a second tap does, instead of doing nothing.
                detectTapGestures(
                    onDoubleTap = { if (!makeMain(i)) { selected = i; picking = true } },
                    onLongPress = { if (!makeMain(i)) { selected = i; picking = true } },
                ) { if (selected == i) picking = true else selected = i }
            },
        )
        if (layout == MultiLayout.TWO) {
            // Two side by side: tiles 2 and 3 stay closed (no players, no connections).
            Row(Modifier.fillMaxSize().testTag("multiview_two")) {
                for (i in 0 until 2) tile(i, Modifier.weight(1f).fillMaxSize())
            }
        } else if (layout == MultiLayout.BIG_TWO) {
            Row(Modifier.fillMaxSize().testTag("multiview_big_two")) {
                tile(0, Modifier.weight(2f).fillMaxSize())
                Column(Modifier.weight(1f).fillMaxSize()) { for (i in 1 until 3) tile(i, Modifier.weight(1f).fillMaxWidth()) }
            }
        } else if (layout == MultiLayout.PIP) {
            // A small picture in the corner of a big one.
            Box(Modifier.fillMaxSize().testTag("multiview_pip")) {
                tile(0, Modifier.fillMaxSize())
                tile(
                    1,
                    Modifier.align(Alignment.BottomEnd).padding(24.dp)
                        .fillMaxWidth(0.3f).aspectRatio(16f / 9f).background(androidx.compose.ui.graphics.Color.Black),
                )
            }
        } else if (big) {
            Row(Modifier.fillMaxSize().testTag("multiview_big")) {
                tile(0, Modifier.weight(3f).fillMaxSize())
                Column(Modifier.weight(1f).fillMaxSize()) { for (i in 1 until TILES) tile(i, Modifier.weight(1f).fillMaxWidth()) }
            }
        } else {
            for (row in 0 until 2) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    for (col in 0 until 2) tile(row * 2 + col, Modifier.weight(1f).fillMaxSize())
                }
            }
        }
    }
    if (tiles.all { it == null } && !picking) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(t("OK: choose a channel for the selected tile"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
        }
    }
    if (picking) {
        // Reddit (Tiareid1): thousands of channels in one list, from which playlist? The list opens on all channels of
        // the tile's playlist as before; Back goes up to that playlist's groups, then to the playlists.
        var at by remember(selected) { mutableStateOf<PickAt?>(null) }
        LaunchedEffect(selected) {
            val pid = tiles[selected]?.picked?.playlistId ?: graph.settings.settings.first().activePlaylistId
            at = pid?.let { graph.playlists.get(it) }?.let { PickAt.Channels(it, null) }
        }
        val playlists by produceState(emptyList<PlaylistEntity>()) { value = graph.playlists.playlists.first().filter { it.enabled } }
        // Games on now, each with the channels found for it: from the scores board while scores are on, else the TV guide.
        val live by produceState(emptyList<Pair<String, List<ChannelEntity>>>()) {
            val pid = graph.settings.settings.first().activePlaylistId ?: return@produceState
            value = runCatching {
                graph.scores.board(pid, app.tiviate.data.SportsDay.TODAY)?.let { b ->
                    (b.mine + b.leagues.flatMap { it.second }).distinctBy { it.game.id }
                        .filter { it.game.state == app.tiviate.core.sports.GameState.LIVE && it.channels.isNotEmpty() }
                        .map { app.tiviate.ui.search.gameName(it) to it.channels.map { c -> c.channel } }
                } ?: graph.channels.sports(pid).onNow.map { it.programme.title to it.channels }
            }.getOrDefault(emptyList())
        }
        // Null while loading: the layout/sound rows are always there, so an empty list
        // alone never said whether channels were still coming or there were none.
        val list by produceState<List<Any>?>(null, at) {
            value = try {
                when (val a = at) {
                    null, PickAt.LiveNow -> emptyList()
                    PickAt.Playlists -> playlists
                    is PickAt.Groups -> graph.channels.groups(a.playlist.id).first()
                    is PickAt.Channels -> if (a.group == null) graph.db.channels().allInPlaylist(a.playlist.id).filter { !it.hidden }
                        else graph.channels.list(a.playlist.id, app.tiviate.data.Category.Group(a.group))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
        }
        val channels = list?.filterIsInstance<ChannelEntity>().orEmpty()
        fun up() {
            at = when (val a = at) {
                PickAt.LiveNow -> tiles[selected]?.picked?.playlistId?.let { id -> playlists.firstOrNull { it.id == id } }?.let { PickAt.Channels(it, null) }
                    ?: playlists.firstOrNull { p -> p.id == graph.settings.latest.activePlaylistId }?.let { PickAt.Channels(it, null) }
                is PickAt.Channels -> PickAt.Groups(a.playlist)
                is PickAt.Groups -> if (playlists.size > 1) PickAt.Playlists else null
                else -> null
            }
            if (at == null) { picking = false; root.requestFocusSafely() }
        }
        var firstChannel = 0
        fun pickChannel(c: ChannelEntity) {
            val slot = selected
            picking = false
            root.requestFocusSafely()
            picks[slot]?.cancel()
            val token = ++pendingTokens[slot]
            pendingTiles[slot] = true
            picks[slot] = scope.launch {
                try {
                    pickLock.withLock {
                        val choice = withinLimit(graph, c, tiles.filterIndexed { i, _ -> i != slot }.filterNotNull(), limits)
                        ensureActive() // replaced meanwhile
                        tiles[slot] = choice
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // This scope has no handler: a failed lookup used to crash
                    // (or vanish) with the picker already closed.
                    toast = t("Failed")
                } finally {
                    if (pendingTokens[slot] == token) pendingTiles[slot] = false
                }
            }
        }
        ChoiceDialog(
            listOfNotNull(
                tf("Tile %d", selected + 1),
                t("Live now").takeIf { at == PickAt.LiveNow },
                (at as? PickAt.Groups)?.playlist?.name ?: (at as? PickAt.Channels)?.playlist?.name,
                (at as? PickAt.Channels)?.let { it.group ?: t("All channels") },
            ).joinToString(" · "),
            buildList {
                // The layout from here too, not only in Settings: on the list the picker opens with.
                val opening = at.let { it == null || it is PickAt.Channels && it.group == null }
                fun layoutChoice(to: MultiLayout, label: String) = add(Choice(label, false) {
                    graph.appScope.launch { graph.settings.update { it.withMultiLayout(to) } }
                    if (selected >= to.tiles) selected = 0
                    picking = false
                    root.requestFocusSafely()
                })
                if (opening && layout != MultiLayout.GRID) layoutChoice(MultiLayout.GRID, t("Four equal pictures"))
                if (opening && layout != MultiLayout.BIG) layoutChoice(MultiLayout.BIG, t("One big picture and three small"))
                if (opening && layout != MultiLayout.TWO) layoutChoice(MultiLayout.TWO, t("Two pictures side by side"))
                if (opening && layout != MultiLayout.BIG_TWO) layoutChoice(MultiLayout.BIG_TWO, t("One big picture and two small"))
                if (opening && layout != MultiLayout.PIP) layoutChoice(MultiLayout.PIP, t("A small picture over a big one"))
                // The games on now, each with its channels, one step from the list.
                if (opening && live.isNotEmpty()) add(Choice(t("Live now"), false, detail = tf("%d games on now", live.size)) { at = PickAt.LiveNow })
                if (at == PickAt.LiveNow) live.forEach { (game, found) ->
                    found.forEach { c -> add(Choice(c.name, c.id == tiles[selected]?.picked?.id, detail = game) { pickChannel(c) }) }
                }
                if (opening) add(Choice(if (muted) t("Sound on") else t("Sound off"), false) {
                    muted = !muted
                    picking = false
                    root.requestFocusSafely()
                })
                if (big && selected != 0 && tiles[selected] != null) add(Choice(t("Make main picture"), false) {
                    makeMain(selected)
                    picking = false
                    root.requestFocusSafely()
                })
                if (tiles[selected] != null) add(Choice(t("Empty"), false) {
                    picks[selected]?.cancel()
                    pendingTokens[selected]++; pendingTiles[selected] = false
                    tiles[selected] = null; picking = false; root.requestFocusSafely()
                })
                list?.filterIsInstance<PlaylistEntity>().orEmpty().forEach { p -> add(Choice(p.name, p.id == tiles[selected]?.picked?.playlistId) { at = PickAt.Groups(p) }) }
                (at as? PickAt.Groups)?.let { g ->
                    add(Choice(t("All channels"), false) { at = PickAt.Channels(g.playlist, null) })
                    list?.filterIsInstance<app.tiviate.data.db.CategoryRow>().orEmpty().forEach { r ->
                        add(Choice("${r.shownName} (${r.count})", r.name == tiles[selected]?.picked?.groupName) { at = PickAt.Channels(g.playlist, r.name) })
                    }
                }
                // An empty tile opens on its first channel, not on a layout row above it (OK there changed the layout).
                firstChannel = size
                channels.forEach { c -> add(Choice(c.name, c.id == tiles[selected]?.picked?.id) { pickChannel(c) }) }
            },
            empty = t("Loading channels…"),
            tag = "multiview_picker",
            initial = if (at is PickAt.Channels) firstChannel else 0,
            message = when {
                list == null -> t("Loading channels…")
                at is PickAt.Channels -> t("Back: the groups, then your playlists")
                at == PickAt.LiveNow -> t("Back: all channels")
                else -> null
            },
            onDismiss = { picking = false },
        )
        BackHandler { up() }
    }
    toast?.let { Toast(it) }
}

/** Where a tile's channel list is: the playlists, a playlist's groups, or a group's channels (null: all of them). */
private sealed interface PickAt {
    data object Playlists : PickAt
    /** The games on now and their channels. */
    data object LiveNow : PickAt
    data class Groups(val playlist: PlaylistEntity) : PickAt
    data class Channels(val playlist: PlaylistEntity, val group: String?) : PickAt
}

/** A tile's channel, the row whose stream it plays (null: none, its account has no free connection) and a note. */
private data class TileChoice(val picked: ChannelEntity, val playing: PlaylistChannel?, val note: String? = null)

/**
 * Keeps the tiles within each provider account's connections (other tiles plus running recordings against
 * max_connections): the channel's own account when it has room, else the same channel from an account that
 * has (when "Play from another playlist" is on), else no stream. Unknown limits never block.
 */
private suspend fun withinLimit(graph: AppGraph, c: ChannelEntity, others: List<TileChoice>, limits: MutableMap<String, Int?>): TileChoice {
    val playlists = graph.db.playlists().all().associateBy { it.id }
    val now = System.currentTimeMillis()
    val recording = graph.db.recordings().observeActive().first().filter { it.status == RecordingStatus.RECORDING && it.stopMs > now }
    val open = others.mapNotNull { it.playing?.playlist?.accountKey } + recording.mapNotNull { playlists[it.playlistId]?.accountKey }
    suspend fun limit(p: PlaylistEntity): Int? =
        if (p.accountKey in limits) limits[p.accountKey]
        else graph.playlists.xtreamAccount(p.id)?.maxConnections?.takeIf { it > 0 }.also { limits[p.accountKey] = it }
    suspend fun free(p: PlaylistEntity) = limit(p)?.let { max -> open.count { it == p.accountKey } < max } ?: true
    val own = playlists[c.playlistId] ?: return TileChoice(c, null)
    if (free(own)) return TileChoice(c, PlaylistChannel(c, own))
    val s = graph.settings.settings.first()
    val copy = if (!s.failoverToOtherPlaylists) null else graph.channels.elsewhere(c)
        .firstOrNull { (graph.player.unlocked.value || !Parental.locked(s, it.channel)) && free(it.playlist) }
    return copy?.let { TileChoice(c, it, tf("Playing from %s", it.playlist.name)) }
        ?: TileChoice(c, null, tf("Connections: %d/%d", open.count { it == own.accountKey }, limit(own) ?: 0))
}

@OptIn(UnstableApi::class)
@Composable
private fun Tile(choice: TileChoice?, index: Int, selected: Boolean, sound: Boolean, http: OkHttpClient, modifier: Modifier, overlay: Boolean = false, pending: Boolean = false) {
    val context = LocalContext.current
    val stream = choice?.playing
    var playing by remember { mutableStateOf(false) }
    // Keyed by row: the same stable key from another account is another stream.
    var failed by remember(stream?.channel?.id) { mutableStateOf(false) }
    // The device ran out of video decoders (a TV box often has one or two): no use blaming the provider (Reddit, JoaoMelo71).
    var noDecoder by remember(stream?.channel?.id) { mutableStateOf(false) }
    val latestSettings = app.tiviate.ui.LocalGraph.current.settings.latest
    val decoderMode = latestSettings.decoderMode
    val player = remember(stream?.channel?.id, decoderMode, latestSettings.dolbyVisionPolicy, latestSettings.preferredVideoDecoder, latestSettings.preferredAudioDecoder) {
        stream?.let { tilePlayer(context, http, it.channel.userAgent ?: it.playlist.userAgent ?: app.tiviate.data.stalker.StalkerLinks.userAgent(it.channel.streamUrl) ?: HttpClients.defaultUserAgent, it.channel, latestSettings) }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying; if (isPlaying) failed = false }
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                noDecoder = error.errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                app.tiviate.data.EventLog.note("Multi-view", "tile ${index + 1} (${choice?.picked?.name}): ${error.errorCodeName}")
            }
            // Live TV never "ends": the provider closed the connection, so open it again.
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) player?.let { it.seekToDefaultPosition(); it.prepare(); it.play() }
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener); player?.release(); playing = false }
    }
    // A tile that failed tries again every few seconds (providers drop extra connections now and then).
    LaunchedEffect(player, failed) {
        if (player != null && failed) { delay(4_000); player.prepare(); player.play() }
    }
    LaunchedEffect(player, sound) { player?.volume = if (sound) 1f else 0f }
    Box(
        modifier.padding(2.dp)
            .then(if (selected) Modifier.border(3.dp, Tokens.Selector) else Modifier)
            .testTag("multiview_tile_$index")
            .semantics { stateDescription = if (playing) "playing" else "" },
    ) {
        if (player != null) {
            AndroidView(
                factory = {
                    PlayerView(it).apply {
                        useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; setShutterBackgroundColor(android.graphics.Color.BLACK)
                        // Tiles never draw the channel's own subtitles while live translation is
                        // on: beside the main translated line that is the original showing again
                        // in translation-only mode.
                        subtitleView?.visibility = if (latestSettings.aiSubtitles || latestSettings.aiLiveSubtitles) android.view.View.INVISIBLE else android.view.View.VISIBLE
                        // A picture over another: video surfaces that overlap draw in no set order unless the upper one says so.
                        if (overlay) (videoSurfaceView as? android.view.SurfaceView)?.setZOrderMediaOverlay(true)
                    }
                },
                update = {
                    it.player = player
                    it.subtitleView?.visibility = if (latestSettings.aiSubtitles || latestSettings.aiLiveSubtitles) android.view.View.INVISIBLE else android.view.View.VISIBLE
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            when {
                pending -> t("Loading…")
                choice == null -> t("Empty · OK to choose a channel")
                failed && noDecoder -> tf("%s · this device can't play another picture at once", choice.picked.name)
                failed -> tf("%s · can't play (connection limit?)", choice.picked.name)
                else -> listOfNotNull(choice.picked.name, choice.note).joinToString(" · ")
            },
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(if (choice == null) Alignment.Center else Alignment.TopStart).padding(8.dp)
                .background(Tokens.Scrim, Tokens.SmallShape).padding(horizontal = 8.dp, vertical = 4.dp),
            style = TextStyle(color = if (selected) Tokens.Selector else Tokens.Text, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Medium),
        )
    }
}

/** A light player for one tile: at most 720p, FFmpeg sound for AC3/DTS, starts at once. */
@OptIn(UnstableApi::class)
private fun tilePlayer(context: Context, http: OkHttpClient, userAgent: String, channel: ChannelEntity, settings: app.tiviate.data.AppSettings): ExoPlayer {
    val decoderMode = settings.decoderMode
    // A tile is live TV at 720p: the same fast-fail waits as the main player's
    // live route (connect 5 s, silent read 10 s), except DASH/DRM tiles, which
    // keep the shared client's settled waits.
    val tileMime = StreamType.resolveMime(channel.streamUrl, manifestMime = app.tiviate.player.DrmSupport.mime(channel.manifestType, BuildConfig.FORM_FACTOR == "tv"), tv = BuildConfig.FORM_FACTOR == "tv")
    val tileHttp = if (tileMime == MimeTypes.APPLICATION_MPD || app.tiviate.player.DrmSupport.of(channel) != null) http
        else http.newBuilder()
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            // Trickle-bound manifest only; no blanket callTimeout (progressive tiles).
            .addInterceptor(HttpClients.manifestCallTimeout())
            .build()
    val network = OkHttpDataSource.Factory(tileHttp).setUserAgent(userAgent)
        .setDefaultRequestProperties(channel.requestHeaders())
    val selector = DefaultTrackSelector(context).apply { setParameters(buildUponParameters().setMaxVideoSize(1280, 720)) }
    val tv = BuildConfig.FORM_FACTOR == "tv"
    val dataSource = DefaultDataSource.Factory(context, network)
    // TV tiles read the same streams as the main player: AVS pictures for the box's decoder,
    // FLV through the TV extractor, hardware video decoders first. The phone build is unchanged.
    // The tile's segment extractors, shared by the default factory and the DASH source below:
    // DASH must keep the previous segment parsing, only the manifest repair is added.
    val tileExtractors: androidx.media3.extractor.ExtractorsFactory = if (tv) {
        val flags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        val subtitleFormats = listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).build())
        FlvFixingExtractors(
            SubtitleClockExtractorsFactory(
                DefaultExtractorsFactory().setTsExtractorFlags(flags).setConstantBitrateSeekingEnabled(true)
                    .setTsSubtitleFormats(subtitleFormats),
                flags, subtitleFormats, tvAvs = true, guardSubtitles = false,
            ),
            tv = true,
        )
    } else {
        DefaultExtractorsFactory()
    }
    val sources = if (tv) DefaultMediaSourceFactory(dataSource, tileExtractors) else DefaultMediaSourceFactory(dataSource)
    // Live tiles: one load retry like the main player; DASH/DRM tiles keep defaults.
    if (tileMime != MimeTypes.APPLICATION_MPD && app.tiviate.player.DrmSupport.of(channel) == null) {
        sources.setLoadErrorHandlingPolicy(androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(1))
    }
    app.tiviate.player.DrmSupport.of(channel)?.let { spec -> val manager = app.tiviate.player.DrmSupport.sessionManager(spec, network); sources.setDrmSessionManagerProvider { manager } }
    val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioRenderers(
            context: Context, extensionRendererMode: Int,
            mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
            enableDecoderFallback: Boolean, audioSink: androidx.media3.exoplayer.audio.AudioSink,
            eventHandler: android.os.Handler,
            eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener,
            out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
        ) {
            super.buildAudioRenderers(
                context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                audioSink, eventHandler, eventListener, out,
            )
            // TV tiles: same DRA routing as the main player (hardware first, libdra behind).
            if (tv) {
                val dra = app.tiviate.player.TvDraSoftRenderer(
                    eventHandler, eventListener, audioSink,
                    decoderMode == app.tiviate.data.DecoderMode.SOFTWARE,
                )
                if (decoderMode == app.tiviate.data.DecoderMode.SOFTWARE) out.add(0, dra) else out.add(dra)
            }
        }

        override fun buildVideoRenderers(
            context: Context, extensionRendererMode: Int,
            mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
            enableDecoderFallback: Boolean, eventHandler: android.os.Handler,
            eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
            allowedVideoJoiningTimeMs: Long,
            out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
        ) {
            super.buildVideoRenderers(
                context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                eventHandler, eventListener, allowedVideoJoiningTimeMs, out,
            )
            // Same AVS 1080 chip-decoder offer as the main player (TvAvs.kt).
            if (tv) {
                app.tiviate.player.TvAvs.installVideoRenderer(
                    out, context, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs,
                    allowHardwareAvs = decoderMode != app.tiviate.data.DecoderMode.SOFTWARE,
                    avs2Supported = BuildConfig.AVS2_ROUTE != "none",
                    tvBuild = tv,
                )
            }
            if (tv) {
                // Same AVS routing as the main player: FFmpeg AVS+ software
                // behind the chip decoder, in front only when AVS+ was forced
                // to software after a hardware failure, or under "always
                // software". AVS2/AVS3 are hardware-only in tiles too.
                val claimAll = decoderMode == app.tiviate.data.DecoderMode.SOFTWARE
                val soft = listOf(
                    app.tiviate.player.TvAvsSoftRenderer(allowedVideoJoiningTimeMs, eventHandler, eventListener, 50, claimAll),
                )
                if (claimAll || app.tiviate.player.TvAvs.anySoftwareForced()) out.addAll(0, soft) else out.addAll(soft)
            }
            // Same as the main player: native hardware first keeps the AVS+
            // software renderer behind the chip decoder as Media3 fallback.
        }
    }
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        .setEnableDecoderFallback(true)
    renderers.setMediaCodecSelector { mimeType, secure, tunneling ->
        // Same Dolby Vision policy and decoder-by-name choice as the main player.
        if (app.tiviate.player.TvHdr.isDolbyVisionMime(mimeType)) {
            val dv = app.tiviate.player.TvHdr.dolbyVisionDecoders(settings.dolbyVisionPolicy, secure, tunneling)
            if (dv.isNotEmpty()) return@setMediaCodecSelector app.tiviate.player.TvHdr.preferredFirst(dv, settings.preferredVideoDecoder)
            val base = listOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_AV1).flatMap { baseMime ->
                runCatching { MediaCodecUtil.getDecoderInfos(baseMime, secure, tunneling) }.getOrDefault(emptyList())
            }.distinctBy { it.name }
            val hardwareBase = if (tv && decoderMode == app.tiviate.data.DecoderMode.SOFTWARE) base.filterNot { it.hardwareAccelerated }
                else if (tunneling) base.filter { it.hardwareAccelerated }.ifEmpty { base }
                else base.sortedBy { !it.hardwareAccelerated }
            return@setMediaCodecSelector app.tiviate.player.TvHdr.preferredFirst(hardwareBase, settings.preferredVideoDecoder)
        }
        val all = MediaCodecUtil.getDecoderInfos(mimeType, secure, tunneling)
        // AV3A: hardware decoder first (no bundled software AV3A decoder).
        // AVS: the vendor decoder is the chip decoder even when the
        // hardwareAccelerated flag misses it (E900V22C, Android 9), and a
        // tunneling query that comes back empty falls back to it untunnelled.
        val pool = (if (tv && tunneling && all.isEmpty() && app.tiviate.player.TvAvs.isAvsMime(mimeType)) {
            runCatching { MediaCodecUtil.getDecoderInfos(mimeType, secure, false) }.getOrDefault(emptyList())
        } else all).let { candidates ->
            // MStar AVS2 never opens through MediaCodec in a tile either
            // (HAL crashes mediaserver; tiles have no system-player route,
            // so the tile stays without that picture instead of crashing).
            if (app.tiviate.player.TvAvs.kindForFormat(null, mimeType) == app.tiviate.player.TvAvs.Kind.AVS2) {
                candidates.filterNot { app.tiviate.player.TvAvs.isMStarDecoder(it.name) }
            } else candidates
        }
        val chipAvs = { info: androidx.media3.exoplayer.mediacodec.MediaCodecInfo ->
            info.hardwareAccelerated || app.tiviate.player.TvAvs.isVendorDecoder(info.name)
        }
        val ordered = if (app.tiviate.player.TvAv3a.isAv3aMime(mimeType) || app.tiviate.player.TvDra.isDraMime(mimeType)) pool.sortedBy { !it.hardwareAccelerated }
        else if (tv && app.tiviate.player.TvAvs.isAvsMime(mimeType)) when {
            decoderMode == app.tiviate.data.DecoderMode.HARDWARE ->
                if (tunneling) pool.filter(chipAvs) else pool.sortedBy { !chipAvs(it) }
            decoderMode == app.tiviate.data.DecoderMode.SOFTWARE -> pool.filterNot(chipAvs)
            else -> pool.sortedBy { !chipAvs(it) }
        }
        else if (!MimeTypes.isVideo(mimeType)) pool else when {
            // Same choice as the main player: native hardware first with the
            // Media3 list behind it (tunneling hardware-only); always
            // software stays in kind.
            tv && decoderMode == app.tiviate.data.DecoderMode.HARDWARE ->
                if (tunneling) pool.filter { it.hardwareAccelerated } else pool.sortedBy { !it.hardwareAccelerated }
            tv && decoderMode == app.tiviate.data.DecoderMode.SOFTWARE -> pool.filter { !it.hardwareAccelerated }
            else -> pool
        }
        app.tiviate.player.TvHdr.preferredFirst(
            ordered,
            if (MimeTypes.isVideo(mimeType)) settings.preferredVideoDecoder else settings.preferredAudioDecoder,
        )
    }
    return ExoPlayer.Builder(context, renderers)
        .setMediaSourceFactory(sources)
        .setTrackSelector(selector)
        // "Starts at once" needs saying: without a LoadControl a tile used
        // Media3's defaults (2.5 s before first picture, 5 s after a stall,
        // buffering towards 50 s), so four tiles each downloaded far ahead
        // and competed with each other and the main picture. A tile starts
        // on 500 ms and keeps at most 15 s.
        .setLoadControl(
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(5_000, 15_000, 500, 1_000)
                .setTargetBufferBytes(16 shl 20)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build(),
        )
        .build()
        .apply {
            val mime = StreamType.resolveMime(channel.streamUrl, manifestMime = app.tiviate.player.DrmSupport.mime(channel.manifestType, tv), tv = tv)
            val item = MediaItem.Builder().setUri(channel.streamUrl).setMimeType(mime).build()
            if (tv && mime == MimeTypes.APPLICATION_MPD) {
                // Same sloppy-manifest repair as the main player (TvDashManifest.kt), with the
                // previous segment extractors, as DefaultMediaSourceFactory would have built it.
                setMediaSource(
                    androidx.media3.exoplayer.dash.DashMediaSource.Factory(
                        androidx.media3.exoplayer.dash.DefaultDashChunkSource.Factory(androidx.media3.exoplayer.source.chunk.BundledChunkExtractor.Factory(), dataSource, 5),
                        dataSource,
                    )
                        .setManifestParser(app.tiviate.player.TvDashManifestParser())
                        .apply {
                            app.tiviate.player.DrmSupport.of(channel)?.let { spec ->
                                val manager = app.tiviate.player.DrmSupport.sessionManager(spec, network)
                                setDrmSessionManagerProvider { manager }
                            }
                        }
                        .createMediaSource(item),
                )
            } else if (tv && mime == MimeTypes.APPLICATION_M3U8) {
                // DRM HLS (incl. SAMPLE-AES) keeps the extractor factory, with its session manager.
                setMediaSource(
                    HlsMediaSource.Factory(dataSource)
                        .apply {
                            if (app.tiviate.player.DrmSupport.of(channel) == null) {
                                setLoadErrorHandlingPolicy(androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(1))
                            }
                        }
                        .setExtractorFactory(SubtitleClockHlsExtractorFactory(tvAvs = true, guardSubtitles = false))
                        .apply {
                            app.tiviate.player.DrmSupport.of(channel)?.let { spec ->
                                val manager = app.tiviate.player.DrmSupport.sessionManager(spec, network)
                                setDrmSessionManagerProvider { manager }
                            }
                        }
                        .createMediaSource(item),
                )
            } else {
                setMediaItem(item)
            }
            volume = 0f
            playWhenReady = true
            prepare()
        }
}

private fun FocusRequester.requestFocusSafely() {
    // The root is always composed, but a picker closing in the same frame could still win the
    // race on a slow box; the TV recovery effect above is the backstop if this misses.
    if (!tryFocus()) runCatching { requestFocus() }
}
