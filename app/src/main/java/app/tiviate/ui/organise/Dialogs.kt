package app.tiviate.ui.organise

import app.tiviate.ui.components.ListFocusRoom
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.tiviate.data.GuideChoice
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.CustomGroupEntity
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.components.ActionButton
import app.tiviate.ui.components.FocusSurface
import app.tiviate.ui.components.TvTextField
import app.tiviate.ui.components.tvFocusTrap
import app.tiviate.ui.player.focusSoon
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.tiviate.ui.t
import app.tiviate.ui.tf

@Composable
fun DialogFrame(
    title: String, tag: String, width: Int = 620, onDismiss: (() -> Unit)? = null,
    /** The list behind can't take the focus, as with the PIN dialog; nor can another dialog on top of this one. */
    holdFocus: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (app.tiviate.ui.components.usesBottomSheets()) {
        app.tiviate.ui.components.BottomSheet(onDismiss, tag) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
                content()
            }
        }
        return
    }
    // TV dialogs are a single-column menu panel at the far right. Focus is trapped in the panel:
    // at its edges the arrows used to escape to the screen behind, moving an invisible highlight.
    // Back closes it here too (some callers had no Back of their own, so Back left the screen).
    androidx.activity.compose.BackHandler(enabled = Tokens.IsTv && onDismiss != null) { onDismiss?.invoke() }
    // A first focus for dialogs whose caller doesn't ask for one (or asks before its rows exist):
    // the panel's first focusable. Callers that name their own first row ask for the same place.
    val panel = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (Tokens.IsTv) focusSoon(panel) }
    val hold = if (holdFocus) Modifier.focusProperties { onExit = { cancelFocusChange() } }.focusGroup() else Modifier
    Box(
        Modifier.fillMaxSize().background(Tokens.ScrimSoft).testTag(tag).then(hold)
            // The scrim takes the tap itself (closing where the owner allows it), instead
            // of letting it fall through to the screen behind the dialog.
            .pointerInput(onDismiss) { detectTapGestures { onDismiss?.invoke() } },
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            Modifier.width(width.coerceAtMost(560).dp).fillMaxHeight().focusRequester(panel).tvFocusTrap()
                .pointerInput(Unit) { detectTapGestures { } } // a tap on the panel itself doesn't close it
                .background(if (Tokens.IsTv) Tokens.PanelSlate else Tokens.Surface, if (Tokens.IsTv) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = TextStyle(color = Tokens.Text, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.SemiBold))
            content()
        }
    }
}

/** A name to type (rename a channel or group, create a group). */
@Composable
fun TextInputDialog(
    title: String, label: String, initial: String, onSave: (String) -> Unit, onCancel: () -> Unit, tag: String = "text_dialog",
    /** Digits for a code: the phone's keyboard is then a number pad. */
    keyboardType: KeyboardType = KeyboardType.Uri,
    /** A Clear button that empties the field (as the field's own X does): nothing is saved or removed until Save. */
    clearable: Boolean = false,
    /** Why the last Save was refused (the dialog stays open); null: nothing to say. */
    error: String? = null,
    /** Dots instead of what is typed. */
    password: Boolean = false,
) {
    var value by remember { mutableStateOf(initial) }
    // A second OK in quick succession saved twice (two new groups); a retry after reading
    // a refusal is well past this window.
    var lastSaveAt by remember { mutableStateOf(0L) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    // Back cancels (on a TV it went to the screen behind and left it, the dialog still open).
    androidx.activity.compose.BackHandler(onBack = onCancel)
    DialogFrame(title, tag, onDismiss = onCancel) {
        TvTextField(label, value, { value = it }, Modifier.focusRequester(first), tag = "${tag}_field", keyboardType = keyboardType, password = password)
        error?.let { Text(it, style = TextStyle(color = Tokens.Danger, fontSize = Tokens.BodySize), modifier = Modifier.testTag("${tag}_error")) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(t("Save"), {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastSaveAt > 800) { lastSaveAt = now; onSave(value) }
            }, primary = true, tag = "${tag}_save")
            ActionButton(t("Cancel"), onCancel)
            if (clearable) ActionButton(t("Clear"), { value = "" }, tag = "${tag}_clear")
        }
    }
}

/** Pick the guide channel for [channel] by hand, or go back to automatic matching. */
@Composable
fun AssignGuideDialog(channel: ChannelEntity, onDismiss: (() -> Unit)? = null, onDone: () -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(channel.name) }
    var choices by remember { mutableStateOf<List<GuideChoice>>(emptyList()) }
    var searching by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun pick(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block(); onDone() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { problem = tf("Failed: %s", e.message ?: e.javaClass.simpleName); busy = false }
        }
    }
    val first = remember { FocusRequester() }
    // What's on now on each guide channel, to tell look-alikes apart (an imd-tv idea).
    var onNow by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(query) {
        searching = true
        delay(250)
        try {
            choices = graph.channels.guideChannels(channel.playlistId, query)
            onNow = graph.channels.nowNext(choices.map { it.ref }).mapNotNull { (ref, nn) -> nn.now?.title?.let { ref to it } }.toMap()
            problem = null
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { problem = tf("Failed: %s", e.message ?: e.javaClass.simpleName) }
        searching = false
    }
    // Reddit (Djjubee): the focus fell to the channel list behind. Asked until the field has it (requestFocus() doesn't
    // say when the field isn't there yet, Compose 1.11).
    var arrived by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(60) {
            if (arrived) return@LaunchedEffect
            runCatching { first.requestFocus() }
            delay(16)
        }
    }
    // A new search replaces the rows: if the focused choice is filtered out, its node goes and
    // the focus with it, leaving the arrows dead inside the trap. Land back on the search field.
    var fieldHasFocus by remember { mutableStateOf(false) }
    var listHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(choices) {
        if (!Tokens.IsTv) return@LaunchedEffect
        delay(300)
        if (!fieldHasFocus && !listHasFocus) focusSoon(first)
    }
    DialogFrame(tf("Guide for %s", channel.name), "assign_guide_dialog", width = 760, onDismiss = onDismiss, holdFocus = true) {
        TvTextField(t("Search the guide"), query, { query = it }, Modifier.focusRequester(first).onFocusChanged { fieldHasFocus = it.hasFocus; if (it.hasFocus) arrived = true }, tag = "assign_guide_search")
        LazyColumn(Modifier.heightIn(max = 420.dp).onFocusChanged { listHasFocus = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = ListFocusRoom) {
            item(key = "auto") {
                Row(t("Automatic (match by name)"), channel.epgOverride == null) {
                    pick { graph.channels.assignGuide(channel, null) }
                }
            }
            item(key = "none") {
                Row(t("No guide"), channel.epgOverride == app.tiviate.data.sync.EpgLinker.NO_GUIDE) {
                    pick { graph.channels.noGuide(channel) }
                }
            }
            items(choices, key = { it.ref }) { c ->
                Row(listOfNotNull(c.name, onNow[c.ref]?.let { tf("Now: %s", it) }, c.xmltvId, c.sourceName).joinToString("  ·  "), c.ref == channel.epgRef) {
                    pick { graph.channels.assignGuide(channel, c.ref) }
                }
            }
        }
        problem?.let { Text(it, style = TextStyle(color = Tokens.Danger, fontSize = Tokens.CaptionSize)) }
        if (choices.isEmpty() && problem == null) Text(
            if (searching) t("Searching…") else t("Nothing in the guide matches."),
            style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize),
        )
    }
}

/** Add channels to one of the viewer's own groups, or make a new one. */
@Composable
fun AddToGroupDialog(playlistId: Long, keys: List<String>, onDismiss: (() -> Unit)? = null, onDone: (String?) -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val groups by graph.channels.customGroups().collectAsState(initial = emptyList<CustomGroupEntity>())
    var creating by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusSoon(first) }
    // The editor replaced this list; cancelling it left nothing focused on TV.
    LaunchedEffect(creating) { if (!creating && Tokens.IsTv) focusSoon(first) }
    // The groups arrive (or change) under the list: if the focused row goes with them, the
    // focus goes too and the arrows die inside the trap. Land back on "New group…".
    var listHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(groups) {
        if (!Tokens.IsTv || creating) return@LaunchedEffect
        delay(300)
        if (!listHasFocus) focusSoon(first)
    }
    if (creating) {
        TextInputDialog(t("New group"), t("Group name"), "", onSave = { name ->
            if (name.isBlank()) { nameError = t("Enter a group name."); return@TextInputDialog }
            if (busy) return@TextInputDialog
            busy = true
            scope.launch {
                try {
                    val id = graph.channels.createCustomGroup(playlistId, name)
                    if (id == null) { nameError = t("Enter a group name."); busy = false; return@launch }
                    graph.channels.addToCustomGroup(id, playlistId, keys)
                    onDone(name.trim())
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { nameError = tf("Failed: %s", e.message ?: e.javaClass.simpleName); busy = false }
            }
        }, onCancel = { creating = false; nameError = null }, tag = "new_group_dialog", error = nameError)
        return
    }
    DialogFrame(t("Add to group"), "add_to_group_dialog", onDismiss = onDismiss) {
        nameError?.let { Text(it, style = TextStyle(color = Tokens.Danger, fontSize = Tokens.CaptionSize)) }
        LazyColumn(Modifier.heightIn(max = 420.dp).onFocusChanged { listHasFocus = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = ListFocusRoom) {
            item(key = "new") { Row(t("New group…"), false, Modifier.focusRequester(first)) { creating = true } }
            items(groups, key = { it.id }) { g ->
                Row(g.name, false) {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            try { graph.channels.addToCustomGroup(g.id, playlistId, keys); onDone(g.name) }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { nameError = tf("Failed: %s", e.message ?: e.javaClass.simpleName); busy = false }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Row(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth().testTag("row_$label"), scale = 1.02f) {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (Tokens.IsTv) 9.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize))
            if (selected) Text("✓", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.HeadingSize, fontWeight = FontWeight.Bold))
        }
    }
}
