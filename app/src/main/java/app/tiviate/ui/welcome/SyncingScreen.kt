package app.tiviate.ui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.data.SyncProgress
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.tiviate.ui.t
import app.tiviate.ui.tf

/**
 * Loads the channels, then opens the player straight away; the TV guide keeps loading in the
 * background so the user is watching within seconds.
 */
@Composable
fun SyncingScreen(playlistId: Long, isEdit: Boolean = false) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    var channels by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val firstButton = remember { FocusRequester() }
    // The failure buttons are the only way out; on TV they must take the focus when they appear.
    LaunchedEffect(failure) { if (failure != null && Tokens.IsTv) app.tiviate.ui.player.focusSoon(firstButton) }

    LaunchedEffect(attempt) {
        failure = null
        val opened = kotlinx.coroutines.CompletableDeferred<Boolean>()
        graph.appScope.launch {
            // The collector runs on the app scope, whose handler only logs: a throw here (or the
            // flow simply ending) never completed [opened], so the screen sat on "Loading your
            // channels…" with no Try again / Change details to press.
            try {
                graph.playlists.sync(playlistId).collect { p ->
                    when (p) {
                        is SyncProgress.Channels -> channels = p.count
                        is SyncProgress.Guide -> opened.complete(true)
                        is SyncProgress.Failed -> if (!opened.isCompleted) { failure = p.message; opened.complete(false) }
                        SyncProgress.Done -> opened.complete(true)
                    }
                }
                if (!opened.isCompleted) { failure = t("The playlist didn't load."); opened.complete(false) }
            } catch (e: kotlinx.coroutines.CancellationException) { opened.complete(false); throw e }
            catch (e: Exception) {
                if (!opened.isCompleted) { failure = e.message ?: e.javaClass.simpleName; opened.complete(false) }
            }
        }
        if (opened.await()) {
            try {
                graph.settings.update { it.copy(activePlaylistId = playlistId, lastChannelKey = null, lastGroup = null) }
                graph.player.stop()
                nav.replaceAll(Screen.Player)
                if (graph.settings.settings.first().let { !it.startFullscreen && it.guideScreen }) nav.push(Screen.Guide)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { failure = e.message ?: e.javaClass.simpleName }
        }
    }

    val status: @Composable () -> Unit = {
        val f = failure
        if (f == null) {
            Text(t("Loading your channels…"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
            Text(if (channels > 0) tf("%d channels so far", channels) else t("Connecting to your provider"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize), modifier = Modifier.padding(top = 10.dp))
        } else {
            Text(t("Couldn't load the playlist"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
            Text(f, style = TextStyle(color = Tokens.Danger, fontSize = Tokens.BodySize), modifier = Modifier.padding(top = 10.dp, bottom = 24.dp).testTag("sync_error"))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ActionButton(t("Try again"), onClick = { attempt++ }, modifier = Modifier.focusRequester(firstButton), primary = true)
                ActionButton(t("Change details"), onClick = {
                    // Only a playlist just being added is removed; an edited one keeps its channels and set-up.
                    if (isEdit) { nav.back(); return@ActionButton }
                    graph.appScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        // Discussion #233: the form comes back with what was typed, not empty.
                        val typed = graph.playlists.get(playlistId)
                        nav.back()
                        if (typed != null && nav.current is Screen.AddPlaylist) { nav.back(); nav.push(Screen.AddPlaylist(typed.type, draft = typed)) }
                        graph.playlists.delete(playlistId)
                    }
                })
            }
        }
    }
    if (Tokens.IsTv) {
        // TV widescreen: left picture/information area, status and actions in the right panel.
        Row(Modifier.fillMaxSize().background(Tokens.Background).testTag("syncing_screen")) {
            Box(Modifier.weight(1f).fillMaxHeight())
            Column(
                Modifier.width(Tokens.TvPanelWidth).fillMaxHeight().background(Tokens.PanelSlate)
                    .padding(horizontal = 28.dp, vertical = 40.dp),
                verticalArrangement = Arrangement.Center,
            ) { status() }
        }
    } else {
        Column(
            Modifier.fillMaxSize().padding(Tokens.SafeMargin).testTag("syncing_screen"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) { status() }
    }
}
