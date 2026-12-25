package app.tiviate.ui.library

import app.tiviate.ui.components.roomForFocus
import app.tiviate.ui.components.FocusRoom
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.core.meta.TmdbPerson
import app.tiviate.data.db.MovieEntity
import app.tiviate.data.db.SeriesEntity
import app.tiviate.ui.FormFactor
import app.tiviate.ui.LocalFormFactor
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.RemoteImage
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.t
import app.tiviate.ui.theme.Tokens

/** Someone from a title's cast (TMDB): photo, name, a short biography and their films and series in the playlist. */
@Composable
fun PersonScreen(playlistId: Long, personId: Long) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val phone = LocalFormFactor.current == FormFactor.PHONE
    val tv = LocalFormFactor.current == FormFactor.TV
    // Null person + not loaded yet is "Loading…"; loaded and still null (no key, gone, or the
    // lookup threw) used to spin on Loading for ever. The playlist row likewise said "None of
    // their films…" while it was still looking.
    var personLoaded by remember(personId) { mutableStateOf(false) }
    val person by produceState<TmdbPerson?>(null, personId) {
        value = try { graph.meta.person(personId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        personLoaded = true
    }
    var creditsLoaded by remember(person) { mutableStateOf(false) }
    val inPlaylist by produceState(emptyList<Any>(), person) {
        value = try { person?.let { graph.library.findInLibrary(playlistId, it.credits) }.orEmpty() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        creditsLoaded = true
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(inPlaylist.isNotEmpty(), person == null) { if (inPlaylist.isNotEmpty() || tv) focusSoon(first) }
    val p = person
    Column(Modifier.fillMaxSize().padding(Tokens.SafeMargin).testTag("person_screen"), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (p == null) {
            Text(if (personLoaded) t("This person couldn't be loaded.") else t("Loading…"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
            // TV: nothing else here can take the focus; without a button the remote is dead if this never loads.
            if (tv) ActionButton(t("Back"), { nav.back() }, Modifier.focusRequester(first), tag = "person_back")
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Box(Modifier.width(if (phone) 96.dp else 140.dp).aspectRatio(2f / 3f).background(Tokens.Raised, Tokens.SmallShape)) {
                RemoteImage(graph.meta.image(p.photo, "w185"), Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(p.name, style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
                p.biography?.let { Text(it, maxLines = 6, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize)) }
            }
        }
        Text(t("In your playlist"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.SemiBold))
        if (inPlaylist.isEmpty()) {
            Text(if (creditsLoaded) t("None of their films or series are in this playlist.") else t("Loading…"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
            // TV: no posters, so this is the only thing the remote can land on.
            if (tv) ActionButton(t("Back"), { nav.back() }, Modifier.focusRequester(first), tag = "person_back")
        }
        LazyRow(Modifier.roomForFocus(), contentPadding = FocusRoom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(inPlaylist) { i, item ->
                val modifier = if (i == 0) Modifier.focusRequester(first) else Modifier
                Box(modifier) {
                    when (item) {
                        is MovieEntity -> PosterCard(item.name, item.poster, "person_item_$i", width = 110.dp) { nav.push(Screen.MovieDetails(playlistId, item.streamId)) }
                        is SeriesEntity -> PosterCard(item.name, item.cover, "person_item_$i", width = 110.dp) { nav.push(Screen.SeriesDetails(playlistId, item.seriesId)) }
                    }
                }
            }
        }
    }
}
