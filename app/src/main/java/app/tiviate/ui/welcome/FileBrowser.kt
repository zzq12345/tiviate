package app.tiviate.ui.welcome

import app.tiviate.ui.components.ListFocusRoom
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.tv.material3.Text
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.theme.Tokens
import java.io.File
import app.tiviate.ui.t

/**
 * Minimal file browser for devices without a system document picker (most Fire TV models).
 * Lists folders and .m3u/.m3u8 files on shared storage.
 */
@Composable
fun FileBrowser(
    onPicked: (String) -> Unit,
    onCancel: () -> Unit,
    title: String? = null,
    extensions: Set<String> = setOf("m3u", "m3u8"),
    systemPicker: (() -> Unit)? = null,
    start: File? = null,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT > Build.VERSION_CODES.S_V2 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) runCatching { permission.launch(Manifest.permission.READ_EXTERNAL_STORAGE) } }
    // Android 11+ scoped storage: without all-files access the box's own storage lists as
    // empty (the owner, 25 Dec: local file could not open the set-top box space), so the
    // browser offers the system switch and re-checks when the viewer comes back from it.
    var allFiles by remember { mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                allFiles = Environment.isExternalStorageManager()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val needsAllFiles = Tokens.IsTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !allFiles
    val canBrowse = granted && allFiles
    // Up to /storage, where USB drives and SD cards are (report #154), when the device lets Tiviate list it. Looked
    // at again once storage access is allowed: before that /storage looks empty (report #162, Android 9).
    val root = remember(granted, allFiles) { File("/storage").takeIf { it.listFiles()?.isNotEmpty() == true } ?: Environment.getExternalStorageDirectory() }
    // TV opens on the box's own storage, not buried in Download: that is the space the
    // viewer is looking for, and Download may not even list under scoped storage.
    var dir by remember { mutableStateOf(start?.takeIf { it.isDirectory } ?: if (Tokens.IsTv) Environment.getExternalStorageDirectory() else File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS).takeIf { it.isDirectory } ?: Environment.getExternalStorageDirectory()) }
    // USB drives and cards, wherever the box mounts them, one press away from any folder.
    val internal = remember { Environment.getExternalStorageDirectory() }
    val drives = remember(granted, allFiles) {
        // The box's own space first, one press away from any folder; storageRoots skips
        // emulated/self, so internal storage never appeared as an entry of its own.
        (if (Tokens.IsTv) listOf(internal) else emptyList()) +
            storageRoots(listOf(File("/storage"), File("/mnt/usb"), File("/mnt/media_rw")))
    }

    // TV: Back steps up one folder, as in every other menu level, and only leaves the
    // browser at the top. Without this Back left the browser (and, from Add playlist,
    // the whole form) from however deep the remote had browsed.
    // Internal storage and each drive root are top level: Back there leaves, instead
    // of walking up through /storage/emulated first.
    val topLevel = dir == root || dir == internal || drives.any { it == dir }
    androidx.activity.compose.BackHandler(enabled = Tokens.IsTv) {
        val parent = dir.parentFile
        if (!topLevel && parent != null) dir = parent else onCancel()
    }
    val entries = remember(dir, granted, allFiles) {
        dir.listFiles().orEmpty()
            .filter { it.isDirectory || it.extension.lowercase() in extensions }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
    }

    // Focus on TV: the first entry (or Cancel in an empty folder, where it is the only way out).
    // Entering a folder replaces the list, so this runs again for the new folder instead of
    // leaving the focus on an entry that no longer exists.
    val firstEntry = remember { FocusRequester() }
    val cancelButton = remember { FocusRequester() }
    val systemButton = remember { FocusRequester() }
    val allowButton = remember { FocusRequester() }
    val hasEntries = (!topLevel && dir.parentFile != null) || drives.any { it != dir } || entries.isNotEmpty()
    LaunchedEffect(dir, granted, allFiles) {
        if (Tokens.IsTv) app.tiviate.ui.player.focusSoon(if (hasEntries) firstEntry else cancelButton)
    }
    // Left from any entry goes to Cancel (spatial search from a top entry often found nothing,
    // Cancel sitting at the bottom of the other panel); Right from Cancel returns to the list.
    val entryModifier = if (Tokens.IsTv) Modifier.focusProperties { left = cancelButton } else Modifier
    val heading: @Composable () -> Unit = {
        Text(title ?: t("Choose a playlist file"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.TitleSize, fontWeight = FontWeight.SemiBold))
        Text(dir.absolutePath, style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
        if (!canBrowse) Text(t("Allow storage access to browse files."), style = TextStyle(color = Tokens.Danger, fontSize = Tokens.BodySize))
    }
    val actions: @Composable () -> Unit = {
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                t("Cancel"), onClick = onCancel,
                modifier = Modifier.focusRequester(cancelButton)
                    // Right walks the actions row first, then into the list: pointing Cancel
                    // straight at the list left "Choose a file…" unreachable on TV.
                    .then(
                        when {
                            needsAllFiles -> Modifier.focusProperties { right = allowButton }
                            Tokens.IsTv && systemPicker != null -> Modifier.focusProperties { right = systemButton }
                            Tokens.IsTv && hasEntries -> Modifier.focusProperties { right = firstEntry }
                            else -> Modifier
                        },
                    ),
            )
            if (needsAllFiles) {
                ActionButton(
                    t("Allow access to box storage"), tag = "browser_allow_storage",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName)),
                            )
                        }.recoverCatching {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    },
                    modifier = Modifier.focusRequester(allowButton)
                        .focusProperties {
                            left = cancelButton
                            if (systemPicker != null) right = systemButton else if (hasEntries) right = firstEntry
                        },
                )
            }
            systemPicker?.let {
                ActionButton(
                    t("Choose a file…"), onClick = it, tag = "browser_system_picker",
                    modifier = Modifier.focusRequester(systemButton)
                        .then(if (Tokens.IsTv) Modifier.focusProperties { left = if (needsAllFiles) allowButton else cancelButton; if (hasEntries) right = firstEntry } else Modifier),
                )
            }
        }
    }
    val files: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = ListFocusRoom) {
            val up = !topLevel && dir.parentFile != null
            val shownDrives = drives.filter { it != dir }
            if (up) {
                item(key = "..") { Entry("⬆  " + app.tiviate.ui.t("Up one folder"), entryModifier.focusRequester(firstEntry)) { dir.parentFile?.let { dir = it } } } // two quick presses reached the top (crash report #261)
            }
            items(shownDrives, key = { "drive:" + it.absolutePath }) { d ->
                Entry(
                    if (d == internal) "💾  " + t("Internal storage") else "💾  ${d.name}",
                    if (!up && d == shownDrives.first()) entryModifier.focusRequester(firstEntry) else entryModifier,
                ) { dir = d }
            }
            if (entries.isEmpty()) item(key = "empty") {
                Text(
                    if (canBrowse) t("This folder is empty.") else t("Allow storage access to browse files."),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize),
                )
            }
            items(entries, key = { it.absolutePath }) { f ->
                Entry(
                    if (f.isDirectory) "📁  ${f.name}" else "📄  ${f.name}",
                    if (!up && shownDrives.isEmpty() && f == entries.first()) entryModifier.focusRequester(firstEntry) else entryModifier,
                ) {
                    if (f.isDirectory) dir = f else onPicked(f.absolutePath)
                }
            }
        }
    }
    if (Tokens.IsTv) {
        // TV widescreen: folder information/actions on the left, files in the right-hand panel.
        Row(Modifier.fillMaxSize().background(Tokens.Background)) {
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(horizontal = 48.dp, vertical = 40.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                heading()
                Box(Modifier.weight(1f))
                actions()
            }
            Column(
                Modifier.width(520.dp).fillMaxHeight().background(Tokens.PanelSlate)
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { files(Modifier.weight(1f)) }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(Tokens.SafeMargin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            heading()
            files(Modifier.weight(1f))
            actions()
        }
    }
}

/**
 * A backup to restore, picked with the remote: Fire TV's own file picker shows the file but can't select it (Reddit,
 * Sir-3842). [systemPicker] stays one press away for TVs that don't let apps list Download (Android 13+).
 */
@Composable
fun BackupBrowserDialog(onPicked: (android.net.Uri) -> Unit, onCancel: () -> Unit, systemPicker: () -> Unit) {
    androidx.compose.ui.window.Dialog(onCancel, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Tokens.Background)) {
            // Opens where "Back up now" saves: Download/Tiviate, or Documents/Tiviate where Download isn't allowed.
            val saved = remember { listOf(Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DOCUMENTS).map { File(Environment.getExternalStoragePublicDirectory(it), app.tiviate.APP_NAME) }.firstOrNull { it.isDirectory } }
            FileBrowser({ onPicked(android.net.Uri.fromFile(File(it))) }, onCancel, t("Restore a backup"), setOf("json"), systemPicker, saved)
        }
    }
}

/** The folders of USB drives and memory cards under [bases] that can be read (not the phone's own storage). */
internal fun storageRoots(bases: List<File>): List<File> =
    bases.flatMap { base -> base.listFiles().orEmpty().filter { it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead() } }
        .sortedBy { it.name.lowercase() }

@Composable
private fun Entry(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), scale = 1.01f) {
        Text(label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
    }
}
