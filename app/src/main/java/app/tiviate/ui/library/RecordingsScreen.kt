package app.tiviate.ui.library

import app.tiviate.ui.components.ListFocusRoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.tiviate.data.VodPlay
import app.tiviate.data.db.RecordingEntity
import app.tiviate.data.db.RecordingStatus
import app.tiviate.data.record.NetworkFolder
import app.tiviate.data.record.Recordings
import androidx.work.WorkInfo
import kotlinx.coroutines.flow.map
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.LocalNavigator
import app.tiviate.ui.Screen
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.flipToMainMenuTv
import app.tiviate.ui.components.tvMainMenuEdges
import app.tiviate.ui.player.clock
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.launch

/** Recordings: the ones to come, the one running, and the finished ones to watch or delete. */
@Composable
fun RecordingsScreen() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val recordings by remember { graph.db.recordings().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val first = remember { FocusRequester() }
    LaunchedEffect(recordings.isNotEmpty()) { focusSoon(first) }
    // TV: Delete/Cancel/Stop removes or replaces the focused button once the list updates, leaving
    // nothing focused. Remember the list as it was; when it changes, land on the first entry again.
    var pendingRefocus by remember { mutableStateOf<List<Pair<Long, String>>?>(null) }
    val signature = recordings.map { it.id to it.status }
    LaunchedEffect(signature, pendingRefocus) {
        val before = pendingRefocus ?: return@LaunchedEffect
        if (signature != before) { pendingRefocus = null; focusSoon(first) }
    }
    LaunchedEffect(pendingRefocus) {
        if (pendingRefocus != null) { kotlinx.coroutines.delay(3_000); pendingRefocus = null }
    }
    var notice by remember { mutableStateOf<String?>(null) }
    fun act(block: suspend () -> Unit) {
        if (Tokens.IsTv) pendingRefocus = signature
        graph.appScope.launch {
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { notice = tf("Failed: %s", e.message ?: e.javaClass.simpleName) }
        }
    }
    // GitHub #191: a delete can take a while on a USB drive; the row says so instead of looking stuck.
    var deleting by remember { mutableStateOf(emptySet<Long>()) }
    // GitHub #105: a copy to Download (a big file takes a while), and where it went or why not.
    var saving by remember { mutableStateOf(emptySet<Long>()) }
    var stopping by remember { mutableStateOf(emptySet<Long>()) }
    // Android 9 and older: Download needs the storage permission, asked as Back up now asks it; OK again saves.
    val writePermission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        notice = if (granted) t("Storage permission allowed. Press Save to Downloads again.")
        else t("Storage permission denied. Saving to Downloads needs it.")
    }
    // Settings → Recording → network folder: where each recording is, and its copy on the way there.
    val nasOn by remember { graph.settings.screenSettings.map { it.nas.nasEnabled } }.collectAsStateWithLifecycle(false)
    val copies by remember { androidx.work.WorkManager.getInstance(context).getWorkInfosByTagFlow(NetworkFolder.TAG) }.collectAsStateWithLifecycle(emptyList())
    val copyState = remember(copies) {
        copies.mapNotNull { w -> w.tags.firstNotNullOfOrNull { tag -> tag.takeIf { it.startsWith("nas-copy:") }?.removePrefix("nas-copy:")?.toLongOrNull() }?.let { it to w.state } }.toMap()
    }

    fun play(r: RecordingEntity) {
        val path = r.path ?: run { notice = t("Couldn't play this recording."); return }
        nav.push(Screen.VodPlayer(VodPlay(r.playlistId, "recording:${r.id}", "${r.title} · ${r.channelName}", null, Recordings.playUrl(path))))
    }

    // TV: Left on a recording's first button / Right on its last flip to the main side menu,
    // focus on TV; moving between the buttons and Back are kept.
    Column(
        Modifier.fillMaxSize().padding(Tokens.SafeMargin).testTag("recordings_screen")
            .tvMainMenuEdges { flipToMainMenuTv(nav) },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(t("Recordings"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
        notice?.let { Text(it, modifier = Modifier.testTag("recordings_notice"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.BodySize)) }
        if (recordings.isEmpty()) {
            Text(
                t("Nothing recorded yet. In the TV guide, long-press OK on a programme and pick Record; while watching, open the options and pick Record."),
                style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize),
            )
            ActionButton(t("Back"), { nav.back() }, Modifier.focusRequester(first))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = ListFocusRoom) {
            itemsIndexed(recordings, key = { _, r -> r.id }) { i, r ->
                Column(Modifier.fillMaxWidth().testTag("recording_$i"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, fontWeight = FontWeight.Medium))
                    val time = android.text.format.DateFormat.getMediumDateFormat(context).format(java.util.Date(r.startMs)) + " " +
                        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(r.startMs))
                    val size = if (r.bytes > 0) "  ·  " + android.text.format.Formatter.formatShortFileSize(context, r.bytes) else ""
                    Text("${r.channelName}  ·  $time${if (r.url == null) "  ·  " + clock(r.stopMs - r.startMs) else ""}$size", style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    val where = whereLabel(r, copyState[r.id], nasOn)
                    Text(statusLabel(r) + where?.let { "  ·  $it" }.orEmpty(), style = TextStyle(color = if (r.status == RecordingStatus.FAILED) Tokens.Danger else Tokens.Cyan, fontSize = Tokens.CaptionSize))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val firstModifier = if (i == 0) Modifier.focusRequester(first) else Modifier
                        when (r.status) {
                            RecordingStatus.DONE -> ActionButton(t("Play"), { play(r) }, firstModifier, primary = true, tag = "recording_play_$i")
                            RecordingStatus.RECORDING -> ActionButton(
                                if (r.id in stopping) t("Stopping…") else if (r.url != null) t("Stop download") else t("Stop recording"),
                                { if (r.id !in stopping) { stopping = stopping + r.id; act { try { Recordings.stop(context, r.id) } finally { stopping = stopping - r.id } } } },
                                firstModifier, tag = "recording_stop_$i",
                            )
                            RecordingStatus.SCHEDULED -> ActionButton(
                                if (r.id in stopping) t("Stopping…") else t("Cancel"),
                                { if (r.id !in stopping) { stopping = stopping + r.id; act { try { Recordings.stop(context, r.id) } finally { stopping = stopping - r.id } } } },
                                firstModifier, tag = "recording_cancel_$i",
                            )
                        }
                        if (Recordings.savable(r)) {
                            val busy = r.id in saving
                            ActionButton(if (busy) t("Saving…") else t("Save to Downloads"), {
                                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
                                    androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                ) {
                                    writePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                } else if (!busy) {
                                    saving = saving + r.id
                                    graph.appScope.launch {
                                        try {
                                            notice = try { tf("Saved in %s", Recordings.saveToDownloads(context, r)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { tf("Couldn't save: %s", e.message ?: e.javaClass.simpleName) }
                                        } finally { saving = saving - r.id }
                                    }
                                }
                            }, tag = "recording_save_$i")
                        }
                        if (copyState[r.id] == WorkInfo.State.FAILED && !NetworkFolder.isRemote(r.path)) {
                            ActionButton(t("Copy again"), { graph.appScope.launch { NetworkFolder.queueIfOn(context, r.id) } }, tag = "recording_copy_$i")
                        }
                        if (r.status != RecordingStatus.RECORDING) {
                            val busy = r.id in deleting
                            ActionButton(if (busy) t("Deleting…") else t("Delete"), {
                                if (!busy) {
                                    deleting = deleting + r.id
                                    act { try { Recordings.delete(context, r.id) } finally { deleting = deleting - r.id } }
                                }
                            }, if (r.status == RecordingStatus.DONE || r.status == RecordingStatus.SCHEDULED) Modifier else firstModifier, tag = "recording_delete_$i", danger = true)
                        }
                    }
                }
            }
        }
    }
}

/** Where a finished recording is: on the network folder, on its way there, or on this device (said only once the network folder was used). */
@Composable
private fun whereLabel(r: RecordingEntity, copy: WorkInfo.State?, nasOn: Boolean): String? = when {
    NetworkFolder.isRemote(r.path) -> t("On the network folder")
    r.status != RecordingStatus.DONE -> null
    copy == WorkInfo.State.RUNNING -> t("Copying to the network folder…")
    copy == WorkInfo.State.ENQUEUED || copy == WorkInfo.State.BLOCKED -> t("On this device until it's copied to the network folder (on Wi-Fi or Ethernet)")
    copy == WorkInfo.State.FAILED -> t("On this device: it couldn't be copied to the network folder")
    nasOn -> t("On this device")
    else -> null
}

@Composable
private fun statusLabel(r: RecordingEntity): String = when (r.status) {
    RecordingStatus.SCHEDULED -> t("Scheduled")
    RecordingStatus.RECORDING -> if (r.url != null) t("● Downloading") else t("● Recording")
    RecordingStatus.DONE -> if (r.url != null) t("Downloaded") else t("Recorded")
    RecordingStatus.CANCELLED -> t("Cancelled")
    else -> r.error?.let { tf("Failed: %s", it) } ?: t("Failed")
}
