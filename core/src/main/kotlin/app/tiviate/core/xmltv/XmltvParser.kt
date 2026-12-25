package app.tiviate.core.xmltv

import java.io.InputStream
import org.xmlpull.v1.XmlPullParser

/**
 * Streaming XMLTV parser. Programmes are emitted only for wanted channels and only when they
 * overlap [windowStartMs, windowEndMs). A programme without `stop` ends at the next programme's
 * start on the same channel, or one hour after its own start if none follows.
 */
class XmltvParser(
    private val newPullParser: () -> XmlPullParser,
    private val windowStartMs: Long,
    private val windowEndMs: Long,
) {

    fun parse(input: InputStream, handler: XmltvHandler) {
        val p = newPullParser()
        runCatching { p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        runCatching { p.setFeature(RELAXED, true) }
        p.setInput(input, null)

        val openEnded = HashMap<String, XmltvProgramme>()
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (p.name) {
                    "channel" -> readChannel(p).takeIf { it.id.isNotEmpty() }?.let(handler::onChannel)
                    "programme" -> readProgramme(p, handler, openEnded)
                }
            }
            event = p.next()
        }
        for (prog in openEnded.values) emit(prog.copy(stopMs = prog.startMs + ONE_HOUR), handler)
    }

    private fun readChannel(p: XmlPullParser): XmltvChannel {
        val id = p.getAttributeValue(null, "id").orEmpty().trim()
        val names = ArrayList<String>(2)
        var icon: String? = null
        val depth = p.depth
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && p.depth == depth)) break
            if (e != XmlPullParser.START_TAG) continue
            when (p.name) {
                "display-name" -> readText(p).takeIf { it.isNotEmpty() }?.let { names += it }
                "icon" -> if (icon == null) icon = p.getAttributeValue(null, "src")?.trim()?.ifEmpty { null }
            }
        }
        return XmltvChannel(id, names, icon)
    }

    private fun readProgramme(p: XmlPullParser, handler: XmltvHandler, openEnded: MutableMap<String, XmltvProgramme>) {
        val channel = p.getAttributeValue(null, "channel")?.trim().orEmpty()
        // Most programmes in a big guide are for channels nobody uses: don't parse
        // their times (or read their children) at all.
        if (channel.isEmpty() || !handler.wantsChannel(channel)) {
            skipSubtree(p)
            return
        }
        val start = p.getAttributeValue(null, "start")?.let(XmltvTime::parse)
        val stop = p.getAttributeValue(null, "stop")?.let(XmltvTime::parse)
        if (start == null) {
            skipSubtree(p)
            return
        }
        // Wholly outside the kept window, with a known end: its children (often a
        // long description) never need reading. It still closes an open-ended
        // previous programme on the channel, exactly as a kept one would.
        if (stop != null && stop > start && (stop <= windowStartMs || start >= windowEndMs)) {
            val previous = openEnded.remove(channel.lowercase())
            if (previous != null) {
                val end = if (start > previous.startMs) start else previous.startMs + ONE_HOUR
                emit(previous.copy(stopMs = end), handler)
            }
            skipSubtree(p)
            return
        }

        var title: String? = null
        var subtitle: String? = null
        var desc: String? = null
        var categories: ArrayList<String>? = null
        var icon: String? = null
        var episode: String? = null
        var episodeIsOnscreen = false
        var isNew = false
        val depth = p.depth
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && p.depth == depth)) break
            if (e != XmlPullParser.START_TAG) continue
            when (p.name) {
                "title" -> if (title == null) title = readText(p)
                "sub-title" -> if (subtitle == null) subtitle = readText(p).ifEmpty { null }
                "desc" -> if (desc == null) desc = readText(p).ifEmpty { null }
                "category" -> readText(p).takeIf { it.isNotEmpty() }?.let { (categories ?: ArrayList<String>(2).also { c -> categories = c }) += it }
                "icon" -> if (icon == null) icon = p.getAttributeValue(null, "src")?.trim()?.ifEmpty { null }
                "new" -> isNew = true
                "episode-num" -> {
                    val system = p.getAttributeValue(null, "system")
                    val onscreen = system == null || system == "onscreen"
                    val text = episodeLabel(system, readText(p))
                    if (text != null && (episode == null || (onscreen && !episodeIsOnscreen))) {
                        episode = text
                        episodeIsOnscreen = onscreen
                    }
                }
            }
        }

        val previous = openEnded.remove(channel.lowercase())
        if (previous != null) {
            val end = if (start > previous.startMs) start else previous.startMs + ONE_HOUR
            emit(previous.copy(stopMs = end), handler)
        }
        val prog = XmltvProgramme(
            channelId = channel,
            startMs = start,
            stopMs = stop ?: -1L,
            title = title.orEmpty(),
            subtitle = subtitle,
            description = desc,
            category = categories?.joinToString(XmltvProgramme.CATEGORY_SEPARATOR)?.ifEmpty { null },
            iconUrl = icon,
            episode = episode,
            isNew = isNew,
        )
        if (stop == null || stop <= start) openEnded[channel.lowercase()] = prog else emit(prog, handler)
    }

    private fun emit(prog: XmltvProgramme, handler: XmltvHandler) {
        if (prog.stopMs > windowStartMs && prog.startMs < windowEndMs) handler.onProgramme(prog)
    }

    /** Reads all text inside the current element, including text of nested elements. */
    private fun readText(p: XmlPullParser): String {
        // Almost every title/description arrives as one TEXT event: keep it as-is
        // instead of copying it through a StringBuilder (66,000 programmes a guide).
        var text: String? = null
        var sb: StringBuilder? = null
        val depth = p.depth
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && p.depth == depth)) break
            if (e != XmlPullParser.TEXT) continue
            val chunk = p.text ?: continue
            val builder = sb
            when {
                builder != null -> builder.append(chunk)
                text == null -> text = chunk
                else -> sb = StringBuilder(text).append(chunk)
            }
        }
        return (sb?.toString() ?: text.orEmpty()).trim()
    }

    private fun skipSubtree(p: XmlPullParser) {
        val depth = p.depth
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && p.depth == depth)) return
        }
    }

    private companion object {
        const val ONE_HOUR = 3_600_000L
        const val RELAXED = "http://xmlpull.org/v1/doc/features.html#relaxed"
    }
}

/**
 * An episode as viewers read it (discussion #171: a provider's programme id, "567390586", showed after every time).
 * "onscreen" (XMLTV's default) as given, unless it is only a long number; "xmltv_ns" ("season.episode.part", counted
 * from 0) as "S1 E5"; any other system ("dd_progid", "crid", a database's id) means nothing to a viewer: none.
 */
internal fun episodeLabel(system: String?, raw: String): String? {
    val text = raw.trim().ifEmpty { return null }
    return when (system?.trim()?.lowercase()) {
        null, "", "onscreen" -> text.takeUnless { it.length >= 5 && it.all(Char::isDigit) }
        "xmltv_ns" -> {
            val parts = text.split('.')
            fun n(i: Int) = parts.getOrNull(i)?.substringBefore('/')?.trim()?.toIntOrNull()?.plus(1)
            listOfNotNull(n(0)?.let { "S$it" }, n(1)?.let { "E$it" }).joinToString(" ").ifEmpty { null }
        }
        else -> null
    }
}
