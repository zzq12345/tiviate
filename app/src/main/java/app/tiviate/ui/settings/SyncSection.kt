package app.tiviate.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.tiviate.data.withPhoneKeys
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.tiviate.data.backup.DriveAuth
import app.tiviate.data.backup.DriveCode
import app.tiviate.data.backup.LanStore
import app.tiviate.data.backup.SyncDirection
import app.tiviate.data.backup.SyncProblem
import app.tiviate.data.backup.SyncResult
import app.tiviate.data.backup.SyncStore
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.RowText
import app.tiviate.ui.components.ToggleRow
import app.tiviate.ui.components.TvTextField
import app.tiviate.ui.t
import app.tiviate.ui.tf
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val MODES = listOf("off", "wifi", "drive", "webdav", "folder")

private fun modeLabel(mode: String) = when (mode) {
    "wifi" -> t("Same Wi-Fi")
    "drive" -> t("Your Google Drive")
    "webdav" -> t("WebDAV (Nextcloud, a NAS)")
    "folder" -> t("A folder (Syncthing, Dropbox, USB…)")
    else -> t("Off")
}

/** What went wrong, when the last sync failed (GitHub #92): the code, the network, or the error itself. */
private fun problemLabel(p: Pair<SyncProblem, String>) = when (p.first) {
    SyncProblem.WRONG_CODE -> t("Sync failed: wrong code. Type the code the other device shows.")
    SyncProblem.UNREACHABLE -> t("Sync failed: the other device didn't answer. Open Settings → Sync on it, on the same Wi-Fi.")
    SyncProblem.OTHER -> tf("Sync failed: %s", p.second)
}

private fun resultLabel(r: String?) = when (r) {
    SyncResult.IN_SYNC.name -> t("In sync")
    SyncResult.SENT.name -> t("This device's setup was sent")
    SyncResult.RECEIVED.name -> t("The other setup was taken")
    SyncResult.MERGED.name -> t("Changes from both devices were kept")
    SyncResult.CHOOSE.name -> t("Both devices have a setup: choose which to keep")
    SyncResult.FAILED.name -> t("Sync failed: check the connection and the login")
    else -> null
}

/**
 * Settings → Sync: one setup on all the viewer's devices, without a server of ours: the same Wi-Fi, the viewer's
 * own Google Drive, WebDAV or a folder another app keeps in step.
 */
@Composable
internal fun SyncSection() {
    val graph = LocalGraph.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    val running by graph.deviceSync.running.collectAsStateWithLifecycle()
    val problem by graph.deviceSync.lastProblem.collectAsStateWithLifecycle()
    // A sync that asked which setup to keep: the store to answer for (Wi-Fi: the device picked).
    var choosing by remember { mutableStateOf<SyncStore?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    // When [message] was set: a later automatic sync writes a newer syncLastAt and its result replaces the message,
    // instead of an old failure staying on screen over a sync that has since worked.
    var messageAt by remember { mutableLongStateOf(0L) }
    // Set the moment a press is accepted, before deviceSync.running flips inside its lock: without it the Wi-Fi and
    // keep/use rows (unlike "Sync now") took a second press and queued a second whole sync behind the first.
    // Held as a state object and read through .value in run(): a press landing before recomposition would otherwise
    // see the previous composition's busy=false and queue a second sync.
    val startingState = remember { mutableStateOf(false) }
    var starting by startingState
    val busy = running || starting
    fun run(store: SyncStore?, direction: SyncDirection = SyncDirection.AUTO) {
        if (running || startingState.value) {
            message = t("Syncing…")
            messageAt = System.currentTimeMillis()
            return
        }
        starting = true
        message = t("Syncing…")
        messageAt = System.currentTimeMillis()
        val previousChoice = choosing
        // On the app's scope, not this section's: leaving Settings mid-sync used to cancel the sync where it stood
        // (possibly half-applied), with no result recorded. The outcome lands in settings either way.
        graph.appScope.launch {
            try {
                val result = graph.deviceSync.syncNow(direction, store)
                choosing = when {
                    result == SyncResult.CHOOSE -> store ?: graph.deviceSync.store(graph.settings.settings.first())
                    // Answering keep/use failed (network, wrong code): keep the choice on screen to retry,
                    // instead of dropping it and making the viewer sync from the top to get it back.
                    result == SyncResult.FAILED && direction != SyncDirection.AUTO -> previousChoice
                    else -> null
                }
                message = graph.deviceSync.lastProblem.value?.takeIf { result == SyncResult.FAILED }?.let(::problemLabel) ?: resultLabel(result.name)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // syncNow reports ordinary failures as FAILED; anything escaping it (saving the result, the store
                // lookup) used to vanish into the composition scope with the status line unchanged.
                message = tf("Sync failed: %s", e.message ?: e.javaClass.simpleName)
            } finally {
                messageAt = System.currentTimeMillis()
                starting = false
            }
        }
    }
    SectionColumn {
        SettingsGroup(t("Sync between devices"), "setting_sync_group") {
        Caption(t("Keeps your playlists, favourites, groups, watch progress and settings the same on your devices, without an account with us. When both devices changed since the last sync, the one you sync from wins."))
        ValueRow(t("Way to sync"), modeLabel(settings.syncMode), "setting_sync_mode") {
            graph.appScope.launch {
                graph.settings.update { it.copy(syncMode = MODES[(MODES.indexOf(it.syncMode) + 1) % MODES.size]) }
            }
            choosing = null
            message = null
        }
        when (settings.syncMode) {
            "wifi" -> WifiSync(busy = busy, onSync = { run(it) })
            "drive" -> DriveSync()
            "webdav" -> WebDavSync()
            "folder" -> FolderSync()
        }
        if (settings.syncMode in setOf("drive", "webdav", "folder") && graph.deviceSync.store(settings) != null) {
            ToggleRow(t("Sync by itself"), settings.syncAuto, { graph.appScope.launch { graph.settings.update { it.copy(syncAuto = !it.syncAuto) } } }, tag = "setting_sync_auto", caption = t("When the app opens and when you leave it."))
            NavRow(if (busy) t("Syncing…") else t("Sync now"), { run(null) }, tag = "setting_sync_now")
        }
        val choice = choosing
        if (choice != null) {
            Caption(t("This device and the other one were both set up before their first sync. Which setup should both keep?"))
            NavRow(t("Keep this device's setup"), { run(choice, SyncDirection.SEND) }, tag = "setting_sync_send")
            NavRow(t("Use the other setup"), { run(choice, SyncDirection.TAKE) }, tag = "setting_sync_take")
        }
        val last = problem?.takeIf { settings.syncLastResult == SyncResult.FAILED.name }?.let(::problemLabel) ?: resultLabel(settings.syncLastResult)
        // This press's message only until a newer sync (automatic, or from elsewhere) records its own result.
        (message?.takeIf { settings.syncLastAt <= messageAt } ?: last?.takeIf { settings.syncLastAt > 0 }?.let {
            it + " · " + android.text.format.DateUtils.getRelativeTimeSpanString(settings.syncLastAt)
        })?.let { Text(it, modifier = Modifier.testTag("setting_sync_status"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold)) }
        }
    }
}

/** This device's code for the others, and the devices on the Wi-Fi to sync with (each needs the code it shows). */
@Composable
private fun WifiSync(busy: Boolean, onSync: (SyncStore) -> Unit) {
    val graph = LocalGraph.current
    val host = remember { graph.deviceSync.host() }
    var hosting by remember { mutableStateOf(false) }
    DisposableEffect(host) {
        hosting = host.start()
        onDispose { host.stop() }
    }
    val code by host.code.collectAsStateWithLifecycle()
    val peers by remember { graph.deviceSync.peers(host.name) }.collectAsStateWithLifecycle(emptyList())
    var picked by remember { mutableStateOf<app.tiviate.data.backup.DeviceSyncManager.Peer?>(null) }
    var theirCode by remember { mutableStateOf("") }
    var codeError by remember { mutableStateOf<String?>(null) }
    // Design A: this device's code, the search and the devices found sit in the panel under "Way to sync".
    if (hosting) {
        InfoRow(tf("This device (%s), code:", host.name), caption = t("Open Settings → Sync on the other device too, on the same Wi-Fi.")) {
            Text(code, modifier = Modifier.testTag("sync_wifi_code"), style = TextStyle(color = Tokens.Cyan, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp))
        }
    } else {
        Caption(t("Open Settings → Sync on the other device too, on the same Wi-Fi."))
    }
    if (peers.isEmpty()) InfoRow(t("Looking for other devices…"), color = Tokens.TextSecondary)
    peers.forEachIndexed { i, p ->
        NavRow(tf("Sync with %s", p.name), { picked = p; theirCode = ""; codeError = null }, tag = "sync_peer_$i")
    }
    picked?.let { p ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvTextField(tf("The code %s shows", p.name), theirCode, { theirCode = it.filter(Char::isDigit).take(app.tiviate.data.PhoneLink.MAX_CODE); codeError = null }, tag = "sync_peer_code",
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
            ActionButton(if (busy) t("Syncing…") else t("Sync"), {
                // 4 digits for the random code, 6 or more for a fixed one. Any other length used to do nothing at
                // all on press — no sync, no words — which read as the button being dead.
                if (theirCode.length == 4 || theirCode.length >= app.tiviate.data.PhoneLink.MIN_FIXED_CODE) {
                    codeError = null
                    onSync(LanStore(graph.http, p.address, theirCode, p.name))
                } else {
                    codeError = t("Sync failed: wrong code. Type the code the other device shows.")
                }
            }, tag = "sync_peer_go", primary = true)
            codeError?.let { Caption(it) }
        }
    }
}

/** The viewer's own Google key (docs/API_KEYS.md), then sign-in with a code on another device. */
@Composable
private fun DriveSync() {
    val graph = LocalGraph.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var clientId by remember(settings.syncDriveClientId) { mutableStateOf(settings.syncDriveClientId.orEmpty()) }
    var secret by remember(settings.syncDriveClientSecret) { mutableStateOf(settings.syncDriveClientSecret.orEmpty()) }
    var code by remember { mutableStateOf<DriveCode?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val startingState = remember { mutableStateOf(false) }
    Caption(t("Your setup goes to a \"Tiviate\" folder in your own Google Drive; the app sees only the files it made. It needs a free key from your own Google account: see \"Sync with Google Drive\" in docs/API_KEYS.md on the project page."))
    TvTextField(t("Client ID"), clientId, { clientId = it.trim() }, tag = "sync_drive_client_id")
    TvTextField(t("Client secret"), secret, { secret = it.trim() }, tag = "sync_drive_secret", password = true)
    // GitHub #197 (Romerski): the client ID and secret are long to type with a remote, on each TV: from the phone instead.
    if (settings.syncDriveRefresh == null && app.tiviate.ui.LocalFormFactor.current == app.tiviate.ui.FormFactor.TV) {
        app.tiviate.ui.components.PhonePanel(app.tiviate.data.PhoneLink.Form.KEYS, { f ->
            graph.settings.update { it.withPhoneKeys(f) }
            f["drive_id"]?.trim()?.ifEmpty { null }?.let { clientId = it }
            f["drive_secret"]?.trim()?.ifEmpty { null }?.let { secret = it }
        }, Modifier.fillMaxWidth())
    }
    if (settings.syncDriveRefresh == null) {
        ActionButton(t("Sign in with Google"), {
            // A second press while Google is being asked started a second device flow and replaced the code the
            // viewer might already be typing on their phone.
            if (!startingState.value) {
                startingState.value = true
                error = null
                graph.appScope.launch {
                    try {
                        graph.settings.update { it.copy(syncDriveClientId = clientId.ifEmpty { null }, syncDriveClientSecret = secret.ifEmpty { null }) }
                        code = runCatching { DriveAuth(graph.http, clientId, secret).start() }.onFailure { e -> error = t("Google refused the key. Check the client ID and secret.") + (e.message?.let { "\n($it)" } ?: "") }.getOrNull()
                    } finally {
                        startingState.value = false
                    }
                }
            }
        }, tag = "sync_drive_sign_in", primary = true)
    } else {
        NavRow(t("Sign out"), { graph.appScope.launch { graph.settings.update { it.copy(syncDriveRefresh = null) } } }, tag = "sync_drive_sign_out", caption = t("Signed in to Google Drive."))
    }
    code?.let { c ->
        Text(tf("On your phone or computer, open %s and enter:", c.url), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
        Text(c.userCode, modifier = Modifier.testTag("sync_drive_code"), style = TextStyle(color = Tokens.Cyan, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp))
        app.tiviate.ui.components.QrImage(c.url, 120.dp)
        LaunchedEffect(c) {
            val auth = DriveAuth(graph.http, clientId, secret)
            while (System.currentTimeMillis() < c.expiresAtMs) {
                delay(c.intervalSec * 1000L)
                // Only Google's own refusals end the sign-in. A network hiccup mid-poll used to kill it too, with
                // "cancelled or took too long" while the code on screen was still good.
                val outcome = runCatching { auth.poll(c) }
                val refresh = outcome.getOrNull()
                if (refresh != null) {
                    graph.settings.update { it.copy(syncDriveRefresh = refresh) }
                    code = null
                    return@LaunchedEffect
                }
                val failure = outcome.exceptionOrNull()
                if (failure != null && failure.message in setOf("access_denied", "expired_token", "invalid_grant", "invalid_client")) {
                    error = t("Sign-in was cancelled or took too long.")
                    code = null
                    return@LaunchedEffect
                }
            }
            // The code ran out: say so, instead of the code and QR simply vanishing.
            error = t("Sign-in was cancelled or took too long.")
            code = null
        }
    }
    error?.let { Caption(it) }
}

@Composable
private fun WebDavSync() {
    val graph = LocalGraph.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var url by remember(settings.syncWebdavUrl) { mutableStateOf(settings.syncWebdavUrl.orEmpty()) }
    var user by remember(settings.syncWebdavUser) { mutableStateOf(settings.syncWebdavUser.orEmpty()) }
    var pass by remember(settings.syncWebdavPass) { mutableStateOf(settings.syncWebdavPass.orEmpty()) }
    var note by remember { mutableStateOf<String?>(null) }
    // "Sync now" below reads the saved settings, not these fields: edited-but-unsaved values used to sync the old
    // address/login with nothing saying so. The button names the unsaved state until the save lands (the fields
    // then match the settings again and it goes back to plain "Save").
    val unsaved = url != settings.syncWebdavUrl.orEmpty() || user != settings.syncWebdavUser.orEmpty() || pass != settings.syncWebdavPass.orEmpty()
    Caption(t("A WebDAV folder you have: Nextcloud, ownCloud, a NAS or a router."))
    TvTextField(t("Folder address"), url, { url = it.trim(); note = null }, tag = "sync_webdav_url", hint = "https://cloud.example.com/remote.php/dav/files/you/Tiviate")
    TvTextField(t("Username"), user, { user = it.trim(); note = null }, tag = "sync_webdav_user", keyboardType = androidx.compose.ui.text.input.KeyboardType.Text)
    TvTextField(t("Password"), pass, { pass = it; note = null }, tag = "sync_webdav_pass", password = true)
    ActionButton(if (unsaved) t("Save changes") else t("Save"), {
        // An address without http(s):// saved happily and then every sync failed against it (or "Sync now" never
        // appeared); an empty address stays allowed, as clearing the setup.
        if (url.isNotEmpty() && !url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            note = t("Enter an address starting with http:// or https://")
        } else {
            note = null
            graph.appScope.launch { graph.settings.update { it.copy(syncWebdavUrl = url.ifEmpty { null }, syncWebdavUser = user.ifEmpty { null }, syncWebdavPass = pass.ifEmpty { null }) } }
        }
    }, tag = "sync_webdav_save", primary = true)
    note?.let { Caption(it) }
}

/** A folder from Android's picker; another app (Syncthing, Dropbox, OneDrive…) or a USB drive carries it to the other devices. */
@Composable
private fun FolderSync() {
    val graph = LocalGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle(graph.settings.latest)
    var note by remember { mutableStateOf<String?>(null) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Without the persistable grant the saved folder is unreadable after a restart and every sync fails
            // against it: only save a folder this device can actually keep, and say so when it can't.
            val kept = runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }.isSuccess
            if (kept) {
                note = null
                graph.appScope.launch { graph.settings.update { it.copy(syncFolder = uri.toString()) } }
            } else {
                note = t("This device can't pick a folder.")
            }
        }
    }
    Caption(t("A folder another app keeps the same on your devices (Syncthing, Dropbox, OneDrive), or a USB drive you move."))
    NavRow(
        t("Choose a folder"), { runCatching { picker.launch(null) }.onFailure { note = t("This device can't pick a folder.") } }, tag = "sync_folder_pick",
        caption = note ?: settings.syncFolder?.let { android.net.Uri.parse(it).lastPathSegment.orEmpty() },
    )
}
