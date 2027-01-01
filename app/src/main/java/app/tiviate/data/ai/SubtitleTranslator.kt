package app.tiviate.data.ai

import android.util.LruCache
import app.tiviate.AppGraph
import app.tiviate.data.EventLog
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Subtitle translation (owner, 28–30 Dec 2026): five backends, none of them the AI
 * assistant — local offline translation (the default), Google free translation, and the
 * viewer's own custom large model (address/key/model under Live translation itself).
 * During playback a local failure (model not downloaded yet, weak box timing out,
 * unsupported language) falls back to Google free, then to the custom large model when one
 * is set, so subtitles never just stop; a Google-free failure likewise falls to the custom
 * large model when set. The one-click test still proves the chosen backend itself, with no
 * fallback dressing a failure up as success.
 *
 * Fragments are merged into a full sentence before translating — channel cues and live-recognition
 * finals both arrive in pieces, and translating piece by piece reads badly. An incomplete
 * fragment waits a short window ([FRAGMENT_WAIT_MS]) for its continuation, bounded by
 * [MAX_MERGE_CHARS] / [MAX_MERGE_WAIT_MS]; a complete or long sentence translates at once.
 * Repeated sentences come from an LRU cache keyed by normalised text + backend + target language
 * + recognition pack, so switching language or backend never serves a stale translation.
 * A failing chain leaves the translation blank for a minute, then tries again. Subtitles sent
 * as pictures can't be read, so they stay as they are.
 */
class SubtitleTranslator(private val graph: AppGraph, private val clock: () -> Long = System::currentTimeMillis) {
    private val _text = MutableStateFlow<String?>(null)
    /**
     * The true translation of the current (merged) sentence, or null while it is still being
     * translated, after a failure, or in original-only mode. Never the original dressed up as a
     * translation: in translation-only display the original flashed first and the translation
     * replaced it (owner, 28 Dec), which is exactly what that mode promises not to show. The
     * display layer decides what a null means per mode (blank for translation only, original
     * alone on top for bilingual).
     */
    val text: StateFlow<String?> = _text

    private val _original = MutableStateFlow<String?>(null)
    /** The merged original sentence, for bilingual display above its translation (discussion #175). */
    val original: StateFlow<String?> = _original

    private val _diagnostic = MutableStateFlow<String?>(null)
    /** Last playback translation failure (backend + reason), for the on-screen diagnostic; null after a success. */
    val diagnostic: StateFlow<String?> = _diagnostic

    private val cache = LruCache<String, String>(1000)
    private var job: Job? = null
    /** Last normalised cue seen, so the player's repeats of one line don't restart anything (#175). */
    private var lastCue: String? = null
    /** The incomplete sentence still collecting fragments; null once it has been sent to translate. */
    private var buffer: String? = null
    private var bufferSinceMs = 0L
    private var generation = 0L
    private var pausedUntil = 0L
    /** Newest sentence waiting for the translation worker; older pending ones are dropped, never queued stale. */
    private var pendingFlush: Pair<String, Long>? = null
    private var flushActive = false
    /** Newest generation whose translation is on screen; a completed older sentence never overwrites a newer one. */
    private var shownGeneration = 0L

    /** From the player, on its thread, each time the subtitle lines change ([lines] null: none shown). */
    fun onCues(lines: String?) {
        val cue = lines?.let { normalize(it) }.orEmpty()
        if (cue.isEmpty()) {
            // A gap between cues: an incomplete sentence still waiting keeps its short window
            // (the continuation may be the next cue); otherwise the shown line goes away.
            if (buffer == null) {
                lastCue = null
                _original.value = null
                _text.value = null
            }
            return
        }
        if (cue == lastCue) return
        lastCue = cue
        generation++
        job?.cancel()
        val merged = buffer?.let { mergeFragments(it, cue) } ?: cue
        if (buffer == null) bufferSinceMs = clock()
        buffer = merged
        _original.value = merged
        // Blank until the true translation lands — never the original first (see [text]).
        _text.value = null
        // Original only never shows a translation, so don't spend a backend call on one either;
        // the buffer still merges fragments for display, then lets go of the finished sentence.
        val originalOnly =
            graph.settings.latest.aiSubtitleDisplayMode == app.tiviate.data.SubtitleDisplayMode.ORIGINAL_ONLY
        val cjk = isCjkText(merged)
        val waitMs = when {
            isCompleteSentence(merged) || merged.length >= MAX_MERGE_CHARS -> 0L
            // CJK finals arrive a few characters at a time; 700 ms flushed each piece
            // alone (one or two translated characters). Wait longer and collect up
            // to a full clause; 16+ characters translate at once.
            cjk && merged.length >= CJK_MIN_CHARS -> 0L
            !cjk && merged.length >= SPACED_MIN_CHARS -> 0L
            cjk -> minOf(CJK_FRAGMENT_WAIT_MS, (bufferSinceMs + CJK_MAX_MERGE_WAIT_MS - clock()).coerceAtLeast(0L))
            else -> minOf(FRAGMENT_WAIT_MS, (bufferSinceMs + MAX_MERGE_WAIT_MS - clock()).coerceAtLeast(0L))
        }
        val mine = generation
        job = graph.appScope.launch(Dispatchers.IO) {
            if (waitMs > 0) delay(waitMs)
            if (mine != generation) return@launch
            val sentence = buffer ?: return@launch
            buffer = null
            bufferSinceMs = 0L
            if (originalOnly) return@launch
            requestFlush(sentence, mine)
        }
    }

    /** Translates one merged sentence (cache first) and shows it if it is still the current one. */
    private suspend fun flush(sentence: String, mine: Long) {
        val s = graph.settings.latest
        val key = cacheKey(sentence, s.aiTranslationBackend, s.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current, s.aiLiveSubtitlePack)
        cache.get(key)?.let {
            if (mine > shownGeneration) { shownGeneration = mine; _text.value = it }
            return
        }
        // Already in the target language: the original IS the translation. No backend
        // call, and no failure pause may blank it (Chinese channel, Chinese target).
        sameLanguageText(sentence, s.aiLiveSubtitlePack, s.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current)?.let {
            cache.put(key, it)
            _diagnostic.value = null
            if (mine > shownGeneration) { shownGeneration = mine; _text.value = it }
            return
        }
        if (clock() < pausedUntil) return
        val translated = try {
            translate(sentence)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pausedUntil = clock() + 15_000
            EventLog.note("Assistant", "subtitle translation failed: ${(e as? AiException)?.kind ?: e.javaClass.simpleName}")
            return
        }
        cache.put(key, translated)
        if (mine > shownGeneration) { shownGeneration = mine; _text.value = translated }
    }

    /**
     * Single translation worker: a new recognised sentence must not cancel the backend
     * call already in flight (live speech finals arrive every few seconds; cancelling
     * each time meant no translation ever landed). Only the newest pending sentence
     * waits; the in-flight one finishes and shows, then the newest is translated.
     */
    private fun requestFlush(sentence: String, mine: Long) {
        synchronized(this) {
            pendingFlush = sentence to mine
            if (flushActive) return
            flushActive = true
        }
        graph.appScope.launch(Dispatchers.IO) {
            while (true) {
                val next = synchronized(this@SubtitleTranslator) {
                    val n = pendingFlush
                    pendingFlush = null
                    if (n == null) flushActive = false
                    n
                } ?: break
                try {
                    flush(next.first, next.second)
                } catch (e: CancellationException) {
                    synchronized(this@SubtitleTranslator) { flushActive = false }
                    throw e
                }
            }
        }
    }

    fun clear() {
        job?.cancel()
        generation++
        synchronized(this) { pendingFlush = null }
        shownGeneration = generation
        lastCue = null
        buffer = null
        bufferSinceMs = 0L
        _original.value = null
        _text.value = null
        _diagnostic.value = null
    }

    /** Save and apply: forget cached lines, any buffered fragment and any failure pause, so the new backend/language take effect at once. */
    fun applySettings() {
        clear()
        cache.evictAll()
        pausedUntil = 0L
    }

    data class TranslationTest(val ok: Boolean, val millis: Long, val sample: String, val detail: String)

    /**
     * One-click test (owner screenshot): really translate one sample line with the current backend
     * and target language, bypassing the cache, the fragment buffer and the failure pause, and
     * time it. The test proves the chosen backend itself — local as local only, Google free as
     * Google only, the custom large model as itself only; no fallback in the test.
     */
    suspend fun test(): TranslationTest {
        val s = graph.settings.settings.first()
        val sample = "Hello, welcome to the evening news."
        val started = clock()
        return try {
            val out = translate(sample, s, allowFallback = false)
            TranslationTest(out.isNotBlank(), clock() - started, out, "")
        } catch (e: Exception) {
            TranslationTest(false, clock() - started, "", (e as? AiException)?.kind?.name ?: e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun translate(lines: String): String = translate(lines, graph.settings.settings.first())

    private suspend fun translate(
        lines: String,
        s: app.tiviate.data.AppSettings,
        allowFallback: Boolean = true,
    ): String {
        val tag = s.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current
        val local: suspend () -> String = { LocalTranslation.translate(lines, s.aiLiveSubtitlePack, tag) }
        val google: suspend () -> String = { GoogleFreeTranslation.translate(graph.http, lines, tag) }
        val tencent: suspend () -> String = { TencentFreeTranslation.translate(graph.http, lines, s.aiLiveSubtitlePack, tag) }
        val volcengine: suspend () -> String = { VolcengineFreeTranslation.translate(graph.http, lines, tag) }
        val custom: suspend () -> String = { customLlmTranslate(lines, s, tag) }
        val customSet = !s.llmAddress.isNullOrBlank() && !s.llmModel.isNullOrBlank()
        return when (s.aiTranslationBackend) {
            // Playback chain: local → Google free → custom large model (when set).
            TranslationBackend.LOCAL_OFFLINE ->
                if (!allowFallback) local()
                else chain(
                    listOf("local offline" to local, "Google free" to google) +
                        if (customSet) listOf("custom large model" to custom) else emptyList(),
                )
            // Chosen Google free is used directly; in playback its failure may still fall
            // to the custom large model when one is set (the test never falls back).
            TranslationBackend.GOOGLE_FREE ->
                if (!allowFallback || !customSet) google()
                else chain(listOf("Google free" to google, "custom large model" to custom))
            // Chosen Tencent/Doubao free: playback failure falls to Google free, then the
            // custom large model when set (the test never falls back).
            TranslationBackend.TENCENT_FREE ->
                if (!allowFallback) tencent()
                else chain(
                    listOf("Tencent free" to tencent, "Google free" to google) +
                        if (customSet) listOf("custom large model" to custom) else emptyList(),
                )
            TranslationBackend.VOLCENGINE_FREE ->
                if (!allowFallback) volcengine()
                else chain(
                    listOf("Doubao free" to volcengine, "Google free" to google) +
                        if (customSet) listOf("custom large model" to custom) else emptyList(),
                )
            TranslationBackend.CUSTOM_LLM -> custom()
        }
    }

    /**
     * Playback fallback: each step that fails says why in the event log and hands over to
     * the next; only when every step has failed does the last error reach the 60 s pause.
     */
    private suspend fun chain(steps: List<Pair<String, suspend () -> String>>): String {
        var last: Exception? = null
        for ((index, step) in steps.withIndex()) {
            try {
                return step.second()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                val next = steps.getOrNull(index + 1)?.first
                EventLog.note(
                    "Assistant",
                    if (next != null) "${step.first} translation failed (${reason(e)}), trying $next"
                    else "${step.first} translation failed (${reason(e)})",
                )
            }
        }
        throw last ?: AiException(AiException.Kind.OTHER, "no translation backend")
    }

    /**
     * The viewer's own custom large model, straight from the Live translation fields
     * (llmAddress/llmKey/llmModel — any OpenAI-compatible chat endpoint, Ollama included);
     * the AI assistant's service is not consulted. No address or no model is an error the
     * test can show, not a silent fallback.
     */
    private suspend fun customLlmTranslate(lines: String, s: app.tiviate.data.AppSettings, tag: String): String {
        val address = s.llmAddress?.trim()?.ifBlank { null }
            ?: throw AiException(AiException.Kind.KEY, "No custom large model address")
        val model = s.llmModel?.trim()?.ifBlank { null }
            ?: throw AiException(AiException.Kind.MODEL, "No custom large model chosen")
        val chat = OpenAiChat(graph.http, s.llmKey, model, systemFor(languageName(tag)), emptyList(), address)
        return when (val reply = chat.ask(lines)) {
            // A blank or tool reply is no translation at all; returning the original here would
            // publish it as the translation (and cache it as one).
            is AiReply.Done -> reply.text.ifBlank { throw AiException(AiException.Kind.OTHER, "empty translation") }
            is AiReply.Tools -> throw AiException(AiException.Kind.OTHER, "no translation in reply")
        }
    }

    private fun reason(e: Exception): String =
        (e as? AiException)?.kind?.name ?: e.message ?: e.javaClass.simpleName

    companion object {
        /** How long an incomplete fragment waits for its continuation before translating as-is. */
        internal const val FRAGMENT_WAIT_MS = 1_200L
        internal const val CJK_FRAGMENT_WAIT_MS = 1_200L
        internal const val CJK_MAX_MERGE_WAIT_MS = 4_000L
        internal const val CJK_MIN_CHARS = 16
        internal const val SPACED_MIN_CHARS = 40
        /** A merged sentence this long translates at once, complete or not. */
        internal const val MAX_MERGE_CHARS = 220
        /** Total time fragments may keep collecting before the sentence translates as-is. */
        internal const val MAX_MERGE_WAIT_MS = 4_000L

        /**
         * One line, tidy spacing: line breaks and runs of whitespace collapse to single spaces,
         * and no space is left before closing punctuation or after an opening bracket.
         */
        internal fun normalize(text: String): String = text
            .replace(Regex("\\s+"), " ")
            .replace(Regex(" +([,.!?;:%，。！？；：、)）\\]】」』])"), "$1")
            .replace(Regex("([（【「『(]) +"), "$1")
            .replace(Regex("([，。！？；：、]) +"), "$1")
            .trim()

        /** Ends a sentence: terminal punctuation, optionally followed by a closing quote/bracket. */
        internal fun isCompleteSentence(text: String): Boolean {
            val t = text.trim().trimEnd('"', '\'', '”', '’', ')', '）', '】', '」', '』')
            return t.isNotEmpty() && t.last() in ".!?。！？…"
        }

        /**
         * Joins the next fragment onto the buffered incomplete sentence. Rolling captions repeat
         * the tail: when [next] already contains [buffer], or starts with the buffer's tail, only
         * the new part is appended. Otherwise the fragment is appended with a space, except
         * across CJK text, punctuation or a hyphenated word split, where no space belongs.
         */
        internal fun mergeFragments(buffer: String, next: String): String {
            val b = normalize(buffer)
            val n = normalize(next)
            if (b.isEmpty()) return n
            if (n.isEmpty() || b == n || b.endsWith(n)) return b
            if (n.startsWith(b)) return n
            // Largest overlap: buffer's tail == next's head (rolling captions). Spaced
            // text must overlap on a word boundary; CJK text has no spaces, so CJK
            // adjacency is a boundary too — requiring a space there never recognised
            // the overlap and the repeated tail was appended again, inflating the
            // sentence sent to translate. A 2-character overlap counts only when it
            // is all CJK (short Japanese tails like です repeat across cues).
            var overlap = 0
            for (k in minOf(b.length, n.length) downTo 2) {
                if (!b.endsWith(n.substring(0, k))) continue
                if (k < 3 && !n.substring(0, k).all { isCjk(it) }) continue
                val beforeOk = b.length == k || b[b.length - k - 1] == ' ' ||
                    isCjk(b[b.length - k - 1]) || isCjk(n[0])
                val afterOk = k == n.length || n[k] == ' ' || n[k] in ",.!?;:，。！？；：、" ||
                    isCjk(n[k]) || isCjk(n[k - 1])
                if (beforeOk && afterOk) { overlap = k; break }
            }
            if (overlap > 0) {
                val rest = n.substring(overlap).trimStart()
                return if (rest.isEmpty()) b else join(b, rest)
            }
            return join(b, n)
        }

        private fun join(first: String, second: String): String {
            val noSpace = first.endsWith('-') ||
                second.first() in ",.!?;:%)，。！？；：、）】」』" ||
                isCjk(first.last()) || isCjk(second.first())
            return if (noSpace) first + second else "$first $second"
        }

        private fun isCjk(ch: Char): Boolean =
            ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF ||
                ch.code in 0x3040..0x30FF || ch.code in 0xAC00..0xD7AF

        internal fun isCjkText(text: String): Boolean =
            text.any { isCjk(it) } && text.none { it.isWhitespace() }

        /**
         * The text itself when it is already in the target language (source and target
         * share a primary language, e.g. recognised Chinese with a Chinese target), so
         * translation-only display shows it instead of blanking on a backend that has
         * no same-language model. Simplified Chinese into a Traditional target still
         * gets the character conversion. Null when a real translation is needed.
         */
        internal fun sameLanguageText(text: String, packCode: String?, targetTag: String?): String? {
            val target = targetTag?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT)
                ?.substringBefore('-')?.let { when (it) { "nb", "nn" -> "no"; "iw" -> "he"; "in" -> "id"; "fil" -> "tl"; else -> it } }
                ?: return null
            val source = LocalTranslation.detectSourceTag(text, packCode) ?: return null
            if (source != target) return null
            val traditional = targetTag.trim().replace('_', '-').lowercase(Locale.ROOT) in
                setOf("zh-hant", "zh-tw", "zh-hk", "zh-mo")
            if (source == "zh" && traditional) {
                return runCatching {
                    android.icu.text.Transliterator.getInstance("Simplified-Traditional").transliterate(text)
                }.getOrDefault(text)
            }
            return text
        }

        /** Repeated-sentence cache key: normalised text, scoped to backend, target language and recognition pack. */
        internal fun cacheKey(text: String, backend: TranslationBackend, targetTag: String, packCode: String): String =
            listOf(backend.name, targetTag, packCode, normalize(text).lowercase(Locale.ROOT))
                .joinToString("\u0001")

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
