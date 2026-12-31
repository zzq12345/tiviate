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
 * Subtitle translation (owner, 30 Dec 2026): five backends, none of them the AI
 * assistant — local offline (the default), Google free, and the viewer's custom large
 * model (its own address/key/model under Live translation). During playback a failure
 * falls through the chain local → Google free → custom large model (when set), and a
 * Google-free choice falls to the custom model when set, so subtitles never just stop;
 * each step that fails says why in the event log. The one-click test still proves the
 * chosen backend itself, with no fallback dressing a failure up as success.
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
        } catch (e: Throwable) {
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
     * time it. The test proves the chosen backend itself — local as local only, Google free
     * as Google only, custom large model as itself only — no fallback in the test.
     */
    suspend fun test(): TranslationTest {
        val s = graph.settings.settings.first()
        val sample = "Hello, welcome to the evening news."
        val started = clock()
        // Local backend: append the load/inference split so a slow cold start
        // reads as "load 12.3s + inference 1.2s", not one unexplained number.
        fun timing(): String =
            if (s.aiTranslationBackend == TranslationBackend.LOCAL_OFFLINE) {
                LocalTranslation.lastTimingDetail().let { if (it.isEmpty()) "" else " ($it)" }
            } else ""
        return try {
            val out = translate(sample, s, allowFallback = false)
            TranslationTest(out.isNotBlank(), clock() - started, out, timing().trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Errors included: a native-library or OOM failure must read as a failed
            // test with its reason, never crash the app (owner, 29 Dec 2026).
            // Full cause chain, not just the wrapper: the OPUS IOException carries
            // the real reason (timeout step / ORT error) in its message and cause.
            val detail = buildString {
                append((e as? AiException)?.kind?.name
                    ?: "${e.javaClass.simpleName}: ${e.message ?: "no message"}")
                var cause = e.cause
                while (cause != null && cause !== e) {
                    append(" <- ${cause.javaClass.simpleName}: ${cause.message ?: "no message"}")
                    cause = cause.cause
                }
                append(timing())
            }
            EventLog.note("Assistant", "translation one-click test failed: $detail")
            TranslationTest(false, clock() - started, "", detail)
        }
    }

    private suspend fun translate(lines: String): String = translate(lines, graph.settings.settings.first())

    private suspend fun translate(
        lines: String,
        s: app.tiviate.data.AppSettings,
        allowFallback: Boolean = true,
    ): String {
        val tag = s.aiSubtitleLanguage ?: app.tiviate.ui.I18n.current
        if (!allowFallback) return translateWith(s.aiTranslationBackend, lines, s, tag)
        // Playback fallback chain (owner, 30 Dec): local → Google free → custom large
        // model (when its address and model are filled in). Choosing Google free starts
        // there and may still fall to the custom model; choosing the custom model uses
        // it directly. Each failed step says why in the event log and hands over; only
        // when every step has failed does the error reach the 60 s pause.
        val chain = when (s.aiTranslationBackend) {
            TranslationBackend.LOCAL_OFFLINE ->
                listOf(TranslationBackend.LOCAL_OFFLINE, TranslationBackend.GOOGLE_FREE, TranslationBackend.CUSTOM_LLM)
            TranslationBackend.GOOGLE_FREE ->
                listOf(TranslationBackend.GOOGLE_FREE, TranslationBackend.CUSTOM_LLM)
            TranslationBackend.TENCENT_FREE -> listOf(
                TranslationBackend.TENCENT_FREE, TranslationBackend.GOOGLE_FREE, TranslationBackend.CUSTOM_LLM,
            )
            TranslationBackend.VOLCENGINE_FREE -> listOf(
                TranslationBackend.VOLCENGINE_FREE, TranslationBackend.GOOGLE_FREE, TranslationBackend.CUSTOM_LLM,
            )
            TranslationBackend.CUSTOM_LLM -> listOf(TranslationBackend.CUSTOM_LLM)
        }.filter { it != TranslationBackend.CUSTOM_LLM || customLlmSet(s) }
        var failure: Throwable? = null
        for ((index, backend) in chain.withIndex()) {
            try {
                return translateWith(backend, lines, s, tag)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failure = e
                _diagnostic.value = "${backend.english}: ${reason(e)}"
                val next = chain.getOrNull(index + 1)
                EventLog.note(
                    "Assistant",
                    "${backend.english} failed (${reason(e)})" +
                        if (next != null) ", trying ${next.english}" else "",
                )
            }
        }
        throw failure ?: AiException(AiException.Kind.OTHER, "no translation backend")
    }

    private suspend fun translateWith(
        backend: TranslationBackend,
        lines: String,
        s: app.tiviate.data.AppSettings,
        tag: String,
    ): String = when (backend) {
        TranslationBackend.LOCAL_OFFLINE -> LocalTranslation.translate(lines, s.aiLiveSubtitlePack, tag)
        TranslationBackend.GOOGLE_FREE -> GoogleFreeTranslation.translate(graph.http, lines, tag)
        TranslationBackend.TENCENT_FREE -> TencentFreeTranslation.translate(graph.http, lines, s.aiLiveSubtitlePack, tag)
        TranslationBackend.VOLCENGINE_FREE -> VolcengineFreeTranslation.translate(graph.http, lines, tag)
        TranslationBackend.CUSTOM_LLM -> customLlmTranslate(lines, s, tag)
    }

    /** The custom large model counts as set for the fallback chain once address and model are filled in. */
    private fun customLlmSet(s: app.tiviate.data.AppSettings): Boolean =
        !s.llmAddress.isNullOrBlank() && !s.llmModel.isNullOrBlank()

    /**
     * The custom large model: an OpenAI-compatible chat endpoint at the viewer's own
     * address/key/model from Live translation, straight through [OpenAiChat] — the AI
     * assistant's service is not involved. Unfilled fields throw KEY/MODEL so the
     * one-click test says what is missing.
     */
    private suspend fun customLlmTranslate(lines: String, s: app.tiviate.data.AppSettings, tag: String): String {
        val address = s.llmAddress?.trim()?.ifEmpty { null }
            ?: throw AiException(AiException.Kind.KEY, "No custom large model address")
        val model = s.llmModel?.trim()?.ifEmpty { null }
            ?: throw AiException(AiException.Kind.MODEL, "No custom large model name")
        val chat = OpenAiChat(graph.http, s.llmKey?.trim()?.ifEmpty { null }, model, systemFor(languageName(tag)), emptyList(), address)
        return when (val reply = chat.ask(lines)) {
            // A blank or tool reply is no translation at all; returning the original here would
            // publish it as the translation (and cache it as one).
            is AiReply.Done -> reply.text.ifBlank { throw AiException(AiException.Kind.OTHER, "empty translation") }
            is AiReply.Tools -> throw AiException(AiException.Kind.OTHER, "no translation in reply")
        }
    }

    private fun reason(e: Throwable): String =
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
