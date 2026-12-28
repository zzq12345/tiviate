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
 * new line (lines seen before come from memory); a failing service leaves the translation blank for a minute, then tries again.
 * Subtitles sent as pictures can't be read, so they stay as they are.
 */
class SubtitleTranslator(private val graph: AppGraph, private val clock: () -> Long = System::currentTimeMillis) {
    private val _text = MutableStateFlow<String?>(null)
    /**
     * The true translation of the current line, or null while it is still being translated, after a
     * failure, or in original-only mode. Never the original dressed up as a translation: in
     * translation-only display the original flashed first and the translation replaced it (owner,
     * 28 Dec), which is exactly what that mode promises not to show. The display layer decides
     * what a null means per mode (blank for translation only, original alone on top for bilingual).
     */
    val text: StateFlow<String?> = _text

    private val _original = MutableStateFlow<String?>(null)
    /** The line as the channel sends it, for "Show the original above the translation" (discussion #175). */
    val original: StateFlow<String?> = _original

    private val cache = LruCache<String, String>(400)
    private var job: Job? = null
    private var current: String? = null
    private var pausedUntil = 0L

    /** From the player, on its thread, each time the subtitle lines change ([lines] null: none shown). */
    fun onCues(lines: String?) {
        // The player repeats a line while it shows; starting its translation again each time, a service slower than the
        // repeats never answered (discussion #175).
        if (lines == current) return
        current = lines
        _original.value = lines?.takeIf { it.isNotBlank() }
        job?.cancel()
        if (lines.isNullOrBlank()) { _text.value = null; return }
        cache.get(lines)?.let { _text.value = it; return }
        // Blank until the true translation lands — never the original first (see [text]).
        _text.value = null
        // Original only never shows a translation, so don't spend a backend call on one either.
        if (graph.settings.latest.aiSubtitleDisplayMode == app.tiviate.data.SubtitleDisplayMode.ORIGINAL_ONLY) return
        if (clock() < pausedUntil) return
        job = graph.appScope.launch(Dispatchers.IO) {
            val translated = runCatching { translate(lines) }.getOrElse { e ->
                pausedUntil = clock() + 60_000
                EventLog.note("Assistant", "subtitle translation failed: ${(e as? AiException)?.kind ?: e.javaClass.simpleName}")
                null
            } ?: return@launch
            cache.put(lines, translated)
            if (current == lines) _text.value = translated
        }
    }

    fun clear() {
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
            // The test must prove the chosen backend itself: local offline is tested as local
            // only, with no silent Google fallback dressing a failure up as success.
            val out = translate(sample, s, allowLocalFallback = false)
            TranslationTest(out.isNotBlank(), clock() - started, out, "")
        } catch (e: Exception) {
            TranslationTest(false, clock() - started, "", (e as? AiException)?.kind?.name ?: e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun translate(lines: String): String = translate(lines, graph.settings.settings.first())

    private suspend fun translate(
        lines: String,
        s: app.tiviate.data.AppSettings,
        allowLocalFallback: Boolean = true,
    ): String {
        val tag = s.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current
        if (s.aiTranslationBackend == TranslationBackend.LOCAL_OFFLINE) {
            return try {
                LocalTranslation.translate(lines, s.aiLiveSubtitlePack, tag)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!allowLocalFallback) throw e
                // Playback must not lose subtitles because the local model is missing or Google
                // services are unreachable on this box: fall back to Google free silently and
                // leave the reason in the event log. The one-click test does not fall back.
                EventLog.note(
                    "Assistant",
                    "local offline translation failed, using Google free: ${e.message ?: e.javaClass.simpleName}",
                )
                FreeTranslation.translate(graph.http, TranslationBackend.GOOGLE, lines, tag)
            }
        }
        if (s.aiTranslationBackend != TranslationBackend.AI) {
            return FreeTranslation.translate(graph.http, s.aiTranslationBackend, lines, tag)
        }
        val chat = newChat(graph.http, s, systemFor(languageName(tag)), emptyList())
        return when (val reply = chat.ask(lines)) {
            // A blank or tool reply is no translation at all; returning the original here would
            // publish it as the translation (and cache it as one).
            is AiReply.Done -> reply.text.ifBlank { throw AiException(AiException.Kind.OTHER, "empty translation") }
            is AiReply.Tools -> throw AiException(AiException.Kind.OTHER, "no translation in reply")
        }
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
