package app.tiviate.data.ai

import android.util.LruCache
import app.tiviate.AppGraph
import app.tiviate.data.EventLog
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AI subtitles (owner, 21 Dec 2026; Settings → AI assistant → "Translate subtitles with AI", off by default): each text
 * subtitle line the player shows is translated by the viewer's AI service and shown in its place. One short question per
 * new line (lines seen before come from memory); a failing service pauses for a minute, then tries again.
 * Subtitles sent as pictures can't be read, so they stay as they are.
 *
 * The two lines are kept apart so the display mode can be honoured exactly (owner, 27 Dec 2026): [text] only ever
 * holds a real translation — never the original while it is being translated or after a failure, which made
 * "Translation only" flash the original first and then swap in the translation — and [original] holds the line as
 * recognised / as the channel sends it. Which of them shows (original only, translation only, or bilingual with the
 * original above the translation) is decided by [subtitleDisplayLines].
 */
class SubtitleTranslator(private val graph: AppGraph, private val clock: () -> Long = System::currentTimeMillis) {
    private val _text = MutableStateFlow<String?>(null)
    /** The translation of [original]; null while it is being translated, after a failure, or when there is no line. */
    val text: StateFlow<String?> = _text

    private val _original = MutableStateFlow<String?>(null)
    /** The line as recognised / as the channel sends it, for the original and bilingual display modes. */
    val original: StateFlow<String?> = _original

    private val cache = LruCache<String, String>(400)
    private var job: Job? = null
    @Volatile private var current: String? = null
    @Volatile private var pausedUntil = 0L
    /** Bumped by clear/applySettings: a translation started before it must not
     *  re-cache (old backend/language) or re-pause after Save-and-apply. */
    @Volatile private var epoch = 0L

    /** From the player, on its thread, each time the subtitle lines change ([lines] null: none shown). */
    fun onCues(lines: String?) {
        // The player repeats a line while it shows; starting its translation again each time, a service slower than the
        // repeats never answered (discussion #175).
        if (lines == current) return
        current = lines
        _original.value = lines?.takeIf { it.isNotBlank() }
        job?.cancel()
        if (lines.isNullOrBlank()) { _text.value = null; return }
        cache.get(lines)?.let { _text.value = stripEchoedOriginal(lines, it); return }
        // Nothing in the translation line until the translation is back: putting the original here made
        // "Translation only" show the original first and the translation second (owner, 27 Dec 2026).
        // The original is in [original] for the modes that show it; a failure likewise leaves this empty.
        _text.value = null
        if (clock() < pausedUntil) return
        val startedEpoch = epoch
        job = graph.appScope.launch(Dispatchers.IO) {
            // The backends block on a socket, so cancelling this job when the
            // next line arrives does not stop the request: it still completes
            // or fails later, as a stale line. Its failure must not pause the
            // fresh line's translations for a minute (and a CancellationException
            // from the settings read is not a backend failure at all).
            val translated = try {
                translate(lines)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (translationFailurePauses(current, lines, startedEpoch, epoch)) {
                    pausedUntil = clock() + 60_000
                    EventLog.note("Assistant", "subtitle translation failed: ${(e as? AiException)?.kind ?: e.javaClass.simpleName}")
                }
                null
            }?.takeIf { it.isNotBlank() } ?: return@launch
            val clean = stripEchoedOriginal(lines, translated)
            if (startedEpoch == epoch) cache.put(lines, clean)
            if (current == lines && startedEpoch == epoch) _text.value = clean
        }
    }

    fun clear() {
        epoch++
        job?.cancel()
        current = null
        _original.value = null
        _text.value = null
    }

    /** Save and apply: forget cached lines and any failure pause, so the new backend/language take effect at once. */
    fun applySettings() {
        clear()
        cache.evictAll()
        pausedUntil = 0L
    }

    data class TranslationTest(val ok: Boolean, val millis: Long, val sample: String, val detail: String)

    /**
     * One-click test (owner screenshot): really translate one sample line with the current backend
     * and target language, bypassing the cache and the failure pause, and time it.
     */
    suspend fun test(): TranslationTest {
        val s = graph.settings.settings.first()
        val sample = "Hello, welcome to the evening news."
        val started = clock()
        return try {
            val out = translate(sample, s)
            TranslationTest(out.isNotBlank(), clock() - started, out, "")
        } catch (e: Exception) {
            TranslationTest(false, clock() - started, "", (e as? AiException)?.kind?.name ?: e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun translate(lines: String): String = translate(lines, graph.settings.settings.first())

    private suspend fun translate(lines: String, s: app.tiviate.data.AppSettings): String {
        val tag = s.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current
        if (s.aiTranslationBackend != TranslationBackend.AI && s.aiTranslationBackend != TranslationBackend.CUSTOM) {
            return FreeTranslation.translate(graph.http, s.aiTranslationBackend, lines, tag)
        }
        val chat = if (s.aiTranslationBackend == TranslationBackend.CUSTOM) customChat(graph.http, s, systemFor(languageName(tag)))
            else newChat(graph.http, s, systemFor(languageName(tag)), emptyList())
        // No original-as-translation fallback: it would surface in the translation line (see above).
        return when (val reply = chat.ask(lines)) {
            is AiReply.Done -> reply.text.ifBlank { throw AiException(AiException.Kind.OTHER, "empty translation") }
            is AiReply.Tools -> throw AiException(AiException.Kind.OTHER, "no translation in reply")
        }
    }

    /** The viewer's own paid model (OpenAI-compatible), set in Live translation itself. */
    private fun customChat(http: okhttp3.OkHttpClient, s: app.tiviate.data.AppSettings, system: String): AiChat {
        val address = s.aiCustomTranslationAddress?.trim()?.ifEmpty { null }
            ?: throw AiException(AiException.Kind.OTHER, "No custom model address")
        val model = s.aiCustomTranslationModel?.trim()?.ifEmpty { null }
            ?: throw AiException(AiException.Kind.MODEL, "No custom model chosen")
        return OpenAiChat(http, s.aiCustomTranslationKey?.trim()?.ifEmpty { null }, model, system, emptyList(), address)
    }

    companion object {
        internal fun systemFor(language: String) =
            "You translate TV subtitles into $language. Reply with only the translation of the text the user sends, keeping its line breaks, " +
                "with no notes, quotes or explanations. If it is already in $language, reply with it unchanged."

        /** "pt-BR" → "Portuguese (Brazil)", "de" → "German", "zh-Hant" → "Traditional Chinese". */
        internal fun languageName(tag: String): String {
            if (tag == "zh-Hant") return "Traditional Chinese"
            if (tag == "zh") return "Simplified Chinese"
            val l = Locale.forLanguageTag(tag)
            val name = l.getDisplayLanguage(Locale.ENGLISH).ifBlank { tag }
            return if (l.country.isNotEmpty()) "$name (${l.getDisplayCountry(Locale.ENGLISH)})" else name
        }
    }
}

/** The two subtitle lines to draw: [original] above, [translation] below; either may be absent. */
data class SubtitleDisplayLines(val original: String?, val translation: String?)

/**
 * Which lines show for each display mode (owner, 27 Dec 2026):
 * - Original only: the recognised words as they come (live partials included) / the channel line; no translation.
 * - Translation only: the translation and nothing else — live partials and the original never show, so while a
 *   translation is still on its way (or failed) the line is empty rather than flashing the original first.
 * - Bilingual: the original above, its translation below. Live, the original is the final segment the translation
 *   belongs to (partials of the next segment don't pair with the previous translation); before the first final
 *   segment, the partial words show alone. A translation identical to the original isn't drawn twice.
 *
 * [translating] off (translation not enabled / no backend / backend unusable) never resurrects the original in
 * translation-only mode (owner, 27 Dec 2026, still seeing original + translation): that mode shows nothing until a
 * real translation exists. Original-only and bilingual keep the recognised words, as before.
 */
internal fun subtitleDisplayLines(
    mode: app.tiviate.data.SubtitleDisplayMode,
    translating: Boolean,
    live: Boolean,
    heard: String?,
    original: String?,
    translation: String?,
): SubtitleDisplayLines {
    if (!translating) {
        return if (mode == app.tiviate.data.SubtitleDisplayMode.TRANSLATION_ONLY) SubtitleDisplayLines(null, null)
        else SubtitleDisplayLines(if (live) heard else null, null)
    }
    return when (mode) {
        app.tiviate.data.SubtitleDisplayMode.ORIGINAL_ONLY ->
            SubtitleDisplayLines(if (live) heard else original, null)
        app.tiviate.data.SubtitleDisplayMode.TRANSLATION_ONLY ->
            SubtitleDisplayLines(null, translation)
        app.tiviate.data.SubtitleDisplayMode.BILINGUAL -> {
            val above = if (live) original ?: heard else original
            SubtitleDisplayLines(above, translation?.takeIf { it != above })
        }
    }
}

/**
 * Some backends echo the original above the translation ("original\ntranslation"), which made
 * translation-only show one original line and one translation line even with the original line
 * suppressed. Strip an echoed original (whole block, or its lines repeated at the top); a reply
 * that is only the original (already in the target language) is kept as the translation.
 */
internal fun stripEchoedOriginal(original: String, translated: String): String {
    val source = original.trim()
    val result = translated.trim()
    if (source.isEmpty() || result == source) return result
    if (result.startsWith(source)) {
        val rest = result.removePrefix(source).trimStart('\n', '\r', ' ', '\t')
        if (rest.isNotEmpty()) return rest
    }
    val sourceLines = source.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val resultLines = result.lines()
    var drop = 0
    while (drop < resultLines.size && drop < sourceLines.size &&
        resultLines[drop].trim() == sourceLines[drop]
    ) drop++
    if (drop == sourceLines.size && drop < resultLines.size) {
        val rest = resultLines.drop(drop).joinToString("\n").trim()
        if (rest.isNotEmpty()) return rest
    }
    return result
}

/**
 * Whether a failed translation pauses later lines: only the failure of the
 * line still on screen, in the settings epoch it started in. A superseded
 * line (its blocking request outlived its cancellation) or one from before
 * Save-and-apply must not pause fresh translations. Pure, for tests.
 */
internal fun translationFailurePauses(currentLine: String?, failedLine: String, epochAtStart: Long, epochNow: Long): Boolean =
    currentLine == failedLine && epochAtStart == epochNow
