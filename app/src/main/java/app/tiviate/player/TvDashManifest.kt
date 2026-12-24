package app.tiviate.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.upstream.ParsingLoadable
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicBoolean

/**
 * TV build: a DASH manifest the server wrote sloppily still plays. Some providers (the screenshot:
 * "Manifest Malformed / XmlPullParserException: unterminated entity ref") put raw `&` in segment
 * URLs (`…?token=…&expires=…`) instead of `&amp;`, and Media3's strict XML parser refuses the
 * whole manifest. The manifest is parsed as usual first; only when that fails is the text repaired
 * ([TvMpdRepair]) and parsed again, so a well-formed manifest is never touched.
 */
@OptIn(UnstableApi::class)
internal class TvDashManifestParser : ParsingLoadable.Parser<DashManifest> {
    override fun parse(uri: Uri, inputStream: InputStream): DashManifest {
        val bytes = inputStream.readBytes()
        return try {
            DashManifestParser().parse(uri, ByteArrayInputStream(bytes))
        } catch (e: ParserException) {
            val repaired = TvMpdRepair.repair(bytes) ?: throw e
            try {
                DashManifestParser().parse(uri, ByteArrayInputStream(repaired)).also {
                    if (noted.compareAndSet(false, true)) {
                        app.tiviate.data.EventLog.note(
                            "Player",
                            "The DASH manifest was not valid XML (${e.cause?.message ?: e.message}); repaired and read anyway",
                        )
                    }
                }
            } catch (repairedFailure: ParserException) {
                throw e // the server's own error, not the repair's
            }
        }
    }

    private companion object {
        /** One note per run of the app: a live manifest is re-read every few seconds. */
        val noted = AtomicBoolean(false)
    }
}

/** Repairs the XML faults sloppy MPD generators actually ship; null when nothing was changed. */
internal object TvMpdRepair {

    fun repair(bytes: ByteArray): ByteArray? {
        val charset = charsetOf(bytes)
        val text = String(bytes, charset)
        val fixed = repair(text)
        if (fixed == text) return null
        val body = fixed.toByteArray(charset)
        // Keep a BOM the manifest arrived with: the parser uses it to recognise UTF-16.
        val bom = when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> 3
            bytes.size >= 2 && (bytes[0] == 0xFF.toByte() || bytes[0] == 0xFE.toByte()) -> 2
            else -> 0
        }
        return if (bom == 0) body else bytes.copyOf(bom) + body
    }

    /** The declared encoding (or BOM), so titles in e.g. ISO-8859-1 survive the round trip. */
    private fun charsetOf(bytes: ByteArray): Charset {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) return Charsets.UTF_8
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return Charsets.UTF_16LE
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.ISO_8859_1)
        val declared = Regex("""encoding\s*=\s*["']([\w.-]+)["']""").find(head)?.groupValues?.get(1)
        return declared?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
    }

    fun repair(xml: String): String {
        var text = xml.trimStart('\uFEFF')
        // Junk a PHP/proxy layer printed before the manifest, or after it.
        val mpd = text.indexOf("<MPD")
        if (mpd > 0) {
            val declaration = text.lastIndexOf("<?xml", mpd)
            val start = if (declaration >= 0) declaration else mpd
            if (text.substring(0, start).isNotBlank()) text = text.substring(start)
        }
        val end = text.lastIndexOf("</MPD>")
        if (end >= 0 && text.substring(end + 6).isNotBlank()) text = text.substring(0, end + 6)

        val out = StringBuilder(text.length + 64)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                // Comments, CDATA and processing instructions are copied as they are.
                text.startsWith("<!--", i) -> i = copyUntil(text, i, "-->", out)
                text.startsWith("<![CDATA[", i) -> i = copyUntil(text, i, "]]>", out)
                text.startsWith("<?", i) -> i = copyUntil(text, i, "?>", out)
                text.startsWith("<!", i) -> i = copyDeclaration(text, i, out)
                c == '<' && i + 1 < text.length && (text[i + 1].isLetter() || text[i + 1] == '_' || text[i + 1] == '/') ->
                    i = copyTag(text, i, out)
                c == '<' -> { out.append("&lt;"); i++ } // a stray "<" in a title or URL
                c == '&' -> i = copyAmpersand(text, i, out)
                c.isXmlChar() -> { out.append(c); i++ }
                else -> i++ // control characters XML 1.0 forbids
            }
        }
        return out.toString()
    }

    private fun copyUntil(text: String, start: Int, terminator: String, out: StringBuilder): Int {
        val end = text.indexOf(terminator, start)
        val stop = if (end < 0) text.length else end + terminator.length
        out.append(text, start, stop)
        return stop
    }

    /** `<!DOCTYPE …>` (an internal subset in `[…]` may itself contain `>`). */
    private fun copyDeclaration(text: String, start: Int, out: StringBuilder): Int {
        var i = start
        var brackets = 0
        while (i < text.length) {
            when (text[i]) {
                '[' -> brackets++
                ']' -> if (brackets > 0) brackets--
                '>' -> if (brackets == 0) { out.append(text, start, i + 1); return i + 1 }
            }
            i++
        }
        out.append(text, start, text.length)
        return text.length
    }

    /** One tag, repairing `&` and stray `<` inside quoted attribute values (segment URLs live there). */
    private fun copyTag(text: String, start: Int, out: StringBuilder): Int {
        var i = start
        var quote: Char? = null
        while (i < text.length) {
            val c = text[i]
            when {
                quote != null && c == quote -> { quote = null; out.append(c); i++ }
                quote != null && c == '&' -> i = copyAmpersand(text, i, out)
                quote != null && c == '<' -> { out.append("&lt;"); i++ }
                quote == null && (c == '"' || c == '\'') -> { quote = c; out.append(c); i++ }
                quote == null && c == '>' -> { out.append(c); return i + 1 }
                c.isXmlChar() -> { out.append(c); i++ }
                else -> i++
            }
        }
        out.append('>') // the tag was cut off; close it rather than lose the element
        return i
    }

    /**
     * An `&` as XML allows it, or escaped. Valid references pass through; a bare `&` in a URL query
     * (`&expires=…`, the screenshot's fault) becomes `&amp;`, which the parser hands back as `&`.
     * HTML entities XML doesn't know (`&nbsp;`) become their character; unknown names stay literal.
     */
    private fun copyAmpersand(text: String, start: Int, out: StringBuilder): Int {
        val semi = text.indexOf(';', start)
        if (semi in start + 2..start + 12) {
            val name = text.substring(start + 1, semi)
            when {
                name in XML_ENTITIES -> { out.append(text, start, semi + 1); return semi + 1 }
                name.startsWith("#x") || name.startsWith("#X") ->
                    return copyNumeric(name.drop(2).toIntOrNull(16), text, start, semi, out)
                name.startsWith("#") -> return copyNumeric(name.drop(1).toIntOrNull(), text, start, semi, out)
                name.all { it.isLetterOrDigit() } && name.first().isLetter() -> {
                    val code = HTML_ENTITIES[name]
                    if (code != null) out.append("&#").append(code).append(';')
                    else out.append("&amp;").append(name).append(';')
                    return semi + 1
                }
            }
        }
        out.append("&amp;")
        return start + 1
    }

    private fun copyNumeric(code: Int?, text: String, start: Int, semi: Int, out: StringBuilder): Int {
        if (code != null && code.isXmlCodePoint()) out.append(text, start, semi + 1)
        else out.append('\uFFFD') // &#0; and friends: XML forbids them outright
        return semi + 1
    }

    private fun Char.isXmlChar(): Boolean = this == '\t' || this == '\n' || this == '\r' || code >= 0x20

    private fun Int.isXmlCodePoint(): Boolean =
        this == 0x9 || this == 0xA || this == 0xD || this in 0x20..0xD7FF || this in 0xE000..0xFFFD || this in 0x10000..0x10FFFF

    private val XML_ENTITIES = setOf("amp", "lt", "gt", "quot", "apos")

    /** The HTML entities that turn up in programme titles; XML only knows the five above. */
    private val HTML_ENTITIES = mapOf(
        "nbsp" to 160, "iexcl" to 161, "cent" to 162, "pound" to 163, "curren" to 164, "yen" to 165,
        "brvbar" to 166, "sect" to 167, "uml" to 168, "copy" to 169, "ordf" to 170, "laquo" to 171,
        "not" to 172, "shy" to 173, "reg" to 174, "macr" to 175, "deg" to 176, "plusmn" to 177,
        "sup2" to 178, "sup3" to 179, "acute" to 180, "micro" to 181, "para" to 182, "middot" to 183,
        "cedil" to 184, "sup1" to 185, "ordm" to 186, "raquo" to 187, "frac14" to 188, "frac12" to 189,
        "frac34" to 190, "iquest" to 191, "Agrave" to 192, "Aacute" to 193, "Acirc" to 194,
        "Atilde" to 195, "Auml" to 196, "Aring" to 197, "AElig" to 198, "Ccedil" to 199,
        "Egrave" to 200, "Eacute" to 201, "Ecirc" to 202, "Euml" to 203, "Igrave" to 204,
        "Iacute" to 205, "Icirc" to 206, "Iuml" to 207, "ETH" to 208, "Ntilde" to 209,
        "Ograve" to 210, "Oacute" to 211, "Ocirc" to 212, "Otilde" to 213, "Ouml" to 214,
        "times" to 215, "Oslash" to 216, "Ugrave" to 217, "Uacute" to 218, "Ucirc" to 219,
        "Uuml" to 220, "Yacute" to 221, "THORN" to 222, "szlig" to 223, "agrave" to 224,
        "aacute" to 225, "acirc" to 226, "atilde" to 227, "auml" to 228, "aring" to 229,
        "aelig" to 230, "ccedil" to 231, "egrave" to 232, "eacute" to 233, "ecirc" to 234,
        "euml" to 235, "igrave" to 236, "iacute" to 237, "icirc" to 238, "iuml" to 239,
        "eth" to 240, "ntilde" to 241, "ograve" to 242, "oacute" to 243, "ocirc" to 244,
        "otilde" to 245, "ouml" to 246, "divide" to 247, "oslash" to 248, "ugrave" to 249,
        "uacute" to 250, "ucirc" to 251, "uuml" to 252, "yacute" to 253, "thorn" to 254,
        "yuml" to 255, "ndash" to 8211, "mdash" to 8212, "lsquo" to 8216, "rsquo" to 8217,
        "ldquo" to 8220, "rdquo" to 8221, "bull" to 8226, "hellip" to 8230, "prime" to 8242,
        "Prime" to 8243, "euro" to 8364, "trade" to 8482, "larr" to 8592, "uarr" to 8593,
        "rarr" to 8594, "darr" to 8595, "harr" to 8596, "minus" to 8722, "lowast" to 8727,
        "radic" to 8730, "infin" to 8734, "cap" to 8745, "cup" to 8746, "ne" to 8800,
        "equiv" to 8801, "le" to 8804, "ge" to 8805,
    )
}
