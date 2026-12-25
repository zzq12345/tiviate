package app.tiviate.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.tiviate.core.qr.QrCode
import app.tiviate.data.PhoneLink
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.t
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "Easier with your phone": the address, a QR code that opens it with the code filled in, and the code. What the
 * phone sends goes to [onReceive] (on the main thread); the page is served only while this panel is shown.
 */
@Composable
fun PhonePanel(
    form: PhoneLink.Form, onReceive: suspend (Map<String, String>) -> Unit, modifier: Modifier = Modifier,
    /** Organise from your phone: the page's questions, answered as JSON (on the page's own thread). */
    onAsk: (suspend (Map<String, String>) -> String)? = null,
) {
    val scope = rememberCoroutineScope()
    val receive by rememberUpdatedState(onReceive)
    val ask by rememberUpdatedState(onAsk)
    var status by remember { mutableStateOf<String?>(null) }
    // The viewer's choice in Settings → Remote control → Fixed code (off: a new random code each time).
    val fixedCode = LocalGraph.current.settings.latest.phoneFixedCode
    val link = remember(form) {
        PhoneLink(form, onAsk = if (onAsk == null) null else { fields -> kotlinx.coroutines.runBlocking { ask?.invoke(fields) ?: "{}" } }, fixedCode = fixedCode) { fields ->
            scope.launch(Dispatchers.Main) {
                // Only say it arrived once it was actually taken: a failed receive used to
                // crash this scope after already claiming success.
                status = try {
                    receive(fields)
                    t("Received from your phone.")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    t("Couldn't use what your phone sent.")
                }
            }
        }
    }
    var running by remember { mutableStateOf(false) }
    DisposableEffect(link) {
        running = link.start()
        onDispose { link.stop() }
    }
    val code by link.code.collectAsState()
    val address = remember(running) { if (running) link.address() else null }
    // A rounded panel as in Settings: a phone badge and title, the steps, the code beside the QR in a pill.
    // In a narrow settings submenu (the EPG add-link panel is about half the screen, less at
    // the larger TV font sizes) the QR + address + code row overflowed: the address wrapped
    // mid-host, the code pill wrapped onto two lines, and the steps drew over each other.
    // Below 420dp everything stacks in one column instead, so the panel simply grows taller
    // and the surrounding settings column scrolls it into view.
    BoxWithConstraints(modifier) {
    // 640, not 420: a settings panel is ~480dp wide before its list column, and at the
    // large TV font the side-by-side row still folded over itself there (two QR codes
    // and the steps drawn on top of each other on device).
    val narrow = maxWidth < 640.dp
    Column(
        Modifier.fillMaxWidth().background(Tokens.Surface, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).padding(if (narrow) 14.dp else 18.dp).testTag("phone_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RowIcon(androidx.compose.material.icons.Icons.Rounded.Smartphone)
            Text(t("Easier with your phone"), modifier = Modifier.weight(1f), style = TextStyle(color = Tokens.Text, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold))
        }
        if (address == null) {
            Text(t("Connect this TV to your Wi-Fi or network to send the details from a phone."), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            return@Column
        }
        Step(1, t("Connect your phone to the same Wi-Fi as this TV."))
        Step(2, t("Scan the code with the phone's camera, or open this address in its browser:"))
        if (narrow) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                QrImage("$address/?code=$code", 132.dp, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).testTag("phone_qr"))
                Text(address, modifier = Modifier.testTag("phone_address"), style = TextStyle(color = Tokens.Text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("Code"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    Text(
                        code, maxLines = 1, softWrap = false,
                        modifier = Modifier.background(Tokens.Selected, Tokens.PillShape).padding(horizontal = 14.dp, vertical = 2.dp).testTag("phone_code"),
                        style = TextStyle(color = Tokens.Cyan, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp),
                    )
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                QrImage("$address/?code=$code", 108.dp, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).testTag("phone_qr"))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(address, modifier = Modifier.testTag("phone_address"), style = TextStyle(color = Tokens.Text, fontSize = Tokens.BodySize, lineHeight = Tokens.BodySize * 1.25f, fontWeight = FontWeight.SemiBold))
                    Text(t("Code"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
                    Text(
                        code, maxLines = 1, softWrap = false,
                        modifier = Modifier.background(Tokens.Selected, Tokens.PillShape).padding(horizontal = 14.dp, vertical = 2.dp).testTag("phone_code"),
                        style = TextStyle(color = Tokens.Cyan, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp),
                    )
                }
            }
        }
        Step(3, t("Enter the code shown here (scanning fills it in)."))
        Step(4, when (form) {
            PhoneLink.Form.PLAYLIST -> t("Send your login, a link or an M3U file. The playlist then loads here.")
            PhoneLink.Form.KEYS -> t("Paste your keys and send them. They're saved and checked here.")
            PhoneLink.Form.SYNC_CODE -> t("Type or paste your sync code and send it.")
            PhoneLink.Form.ORGANISE, PhoneLink.Form.SYNC -> t("Hide, rename and move groups and channels on the phone; changes show here at once.")
            PhoneLink.Form.ASK -> t("Type, or speak with your phone's microphone: the TV answers here and on screen.")
            PhoneLink.Form.GUIDE -> t("Paste the guide link and send it. It is added here.")
        })
        status?.let { Text(it, modifier = Modifier.testTag("phone_status"), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold)) }
    }
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(22.dp).background(Tokens.Selected, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.Bold))
        }
        Text(text, modifier = Modifier.weight(1f), style = TextStyle(color = Tokens.Text, fontSize = Tokens.CaptionSize, lineHeight = Tokens.CaptionSize * 1.35f))
    }
}

/** [text] as a QR code: dark modules on white, with the quiet zone phones need around it. */
@Composable
fun QrImage(text: String, size: Dp, modifier: Modifier = Modifier) {
    val grid = remember(text) { QrCode.encode(text) } ?: return
    Canvas(modifier.size(size).semantics { contentDescription = text }) {
        val quiet = 4
        val n = grid.size + 2 * quiet
        val cell = this.size.width / n
        drawRect(Color.White)
        for (y in grid.indices) for (x in grid.indices) {
            if (grid[y][x]) drawRect(Color.Black, topLeft = Offset((x + quiet) * cell, (y + quiet) * cell), size = Size(cell + 0.5f, cell + 0.5f))
        }
    }
}
