package app.tiviate.ui.components
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.tiviate.data.update.Release
import app.tiviate.data.update.UpdateChecker
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.launch

/** The update being offered, drawn by the app root over whatever screen is open. */
object UpdatePrompt {
    var release by mutableStateOf<Release?>(null)
}

/** "Version X is available": Install downloads the APK and opens the installer; Later skips this version. */
@Composable
fun UpdateDialog(release: Release, onClose: () -> Unit) {
    androidx.activity.compose.BackHandler { onClose() }
    val graph = LocalGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Int?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val install = remember { FocusRequester() }
    val later = remember { FocusRequester() }
    // TV: the two buttons are one row; Up/Down step between them too (and wrap), as Left/Right do.
    val toLater = if (Tokens.IsTv) Modifier.focusProperties { up = later; down = later } else Modifier
    val toInstall = if (Tokens.IsTv) Modifier.focusProperties { up = install; down = install } else Modifier
    LaunchedEffect(Unit) { focusSoon(install) }
    val body = @Composable {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = Tokens.Cyan)
                Text(tf("Version %s is available", release.version), style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.Bold))
            }
            if (release.notes.isNotBlank()) {
                Text(plainNotes(release.notes), maxLines = 8, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            }
            progress?.let { p ->
                Text(tf("Downloading… %d%%", p), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
                ProgressLine(p / 100f, Modifier.fillMaxWidth())
            }
            message?.let { Text(it, style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize)) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(t("Install"), {
                    // Busy (or done, installer open) until a failure / the permission page
                    // resets progress below: at 100% a second press used to download again.
                    if (progress != null) return@ActionButton
                    message = null
                    scope.launch {
                        try {
                            progress = 0
                            val apk = UpdateChecker.download(context, graph.http, release) { progress = it }
                            app.tiviate.data.EventLog.note("Update", "${release.version} downloaded (${apk.length() / 1_048_576} MB)")
                            if (UpdateChecker.install(context, apk)) {
                                message = t("The installer is open. Follow its steps to finish.")
                            } else {
                                // Retry is possible once permission is granted, as the message says.
                                progress = null
                                message = t("Allow Tiviate to install apps, then press Install again.") +
                                    "\n" + t("Fire TV: Settings \u2192 My Fire TV \u2192 Developer options \u2192 Install unknown apps \u2192 Tiviate.")
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e // left with Back (reports 576, 577): no fault
                        } catch (e: Exception) {
                            // Report 477: the update "won't install", and the log said nothing; and this said "check", not download.
                            app.tiviate.data.EventLog.problem("Update", "download or install failed: ${e.javaClass.simpleName} ${e.message.orEmpty().take(120)}")
                            progress = null
                            message = t("Couldn't download the update. Check the connection and try again.")
                        }
                    }
                }, modifier = Modifier.focusRequester(install).then(toLater), primary = true, tag = "update_install")
                ActionButton(t("Later"), {
                    // appScope, not this dialog's scope: closing the dialog cancels the
                    // composition scope, which could drop the save and offer it again.
                    graph.appScope.launch { graph.settings.update { it.copy(skippedUpdate = release.version) } }
                    onClose()
                }, modifier = Modifier.focusRequester(later).then(toInstall), tag = "update_later")
            }
    }
    if (usesBottomSheets()) {
        BottomSheet(onClose, "update_dialog") { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) { body() } }
        return
    }
    // Trapped on TV like the other dialogs: at the buttons' edges the arrows used to escape
    // to the screen behind, moving an invisible highlight there.
    Box(
        Modifier.fillMaxSize().background(Tokens.Scrim).testTag("update_dialog").tvFocusTrap()
            // The scrim takes the tap itself and closes, as Back does, instead of letting
            // it fall through to the screen behind the dialog.
            .pointerInput(onClose) {
                detectTapGestures { onClose() }
            },
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            Modifier.width(560.dp).fillMaxHeight().background(Tokens.Surface).padding(28.dp)
                .pointerInput(Unit) {
                    detectTapGestures { } // a tap on the panel itself doesn't close it
                },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) { body() }
    }
}

/** Release notes as plain text: links show their label, and Markdown marks (#, *, >, `) go. */
internal fun plainNotes(markdown: String): String = markdown
    .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
    .lines().joinToString("\n") { it.trimStart('>', '#', ' ').replace(Regex("[*`]"), "").trimEnd() }
    .replace(Regex("\n{3,}"), "\n\n")
    .trim()
