package app.tiviate.data.ai

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import app.tiviate.AppGraph
import app.tiviate.data.EventLog
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Live subtitles from the sound (owner, 21 Dec 2026; a test feature, Settings → Live translation, off by default). While on,
 * the player hands a copy of its sound here (a TeeAudioProcessor, added only then): it is folded to mono 16 kHz.
 *
 * On this device only (sherpa-onnx, ported from the FongMi custom build; the cloud
 * speech-to-text source was removed 30 Dec 2026 because it depended on the AI assistant's
 * service): the 16 kHz PCM streams into a local OnlineRecognizer for the chosen language
 * pack; partial words show as they are recognised and each final segment goes through the
 * subtitle-translation hook when that is on (the chosen backend — local, Google free or the
 * custom large model; the AI assistant is not consulted). No audio leaves the device. A
 * build without the sherpa runtime, or a pack that was never downloaded, says so in the
 * subtitle line and the event log instead of crashing or sitting silent.
 *
 * The playback thread only copies samples; folding and recognising happen elsewhere.
 */
@UnstableApi
object LiveCaptions : TeeAudioProcessor.AudioBufferSink {
    @Volatile var graph: AppGraph? = null

    private val _text = MutableStateFlow<String?>(null)
    /** The words of the last piece of speech (null: nothing yet, or quiet for a while). */
    val text: StateFlow<String?> = _text

    private const val OUT_RATE = 16_000
    /** Local mode feeds the recognizer in 50 ms slices so partials surface sooner (as FongMi does). */
    private const val FEED_BYTES = OUT_RATE / 20 * 2
    /** Continuous speech may never hit an endpoint; force a final segment (FongMi's limits). */
    private const val MAX_SEGMENT_CHARS = 160
    private const val MAX_SEGMENT_MS = 4_000L
    /** Endpoint fragments shorter than this are held and merged into the next segment. */
    private const val FRAGMENT_MAX_CHARS = 40
    /** Spaceless CJK (Japanese/Chinese/Korean) fragments: character count only. */
    private const val CJK_FRAGMENT_MAX_CHARS = 16
    private const val FRAGMENT_HOLD_MS = 1_500L
    /** The last words don't stay on a silent picture. */
    private const val CLEAR_AFTER_MS = 9_000L

    private val lock = Any()
    private var rate = 0
    private var channels = 0
    private var encoding = C.ENCODING_INVALID
    private var pos = 0.0
    private var acc = 0.0
    private var accN = 0
    @Volatile private var shownAt = 0L
    @Volatile private var shownGeneration = 0L

    // Local (sherpa-onnx) worker: one coroutine owns the session and all segment state.
    private val localQueue = Channel<ByteArray>(capacity = 200, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    @Volatile private var localJob: Job? = null
    @Volatile private var localFailedUntil = 0L
    @Volatile private var localFailureShown: String? = null

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) = synchronized(lock) {
        rate = sampleRateHz
        channels = channelCount
        this.encoding = encoding
        pos = 0.0
        acc = 0.0
        accN = 0
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        // Recognition is on-device only; the sink is only added while the switch is on, and
        // this gate covers a switch turned off under a running player.
        if (graph?.settings?.latest?.aiLiveSubtitles != true) {
            stopLocal()
            return
        }
        val fresh = ByteArrayOutputStream()
        synchronized(lock) {
            val bytes = when (encoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_FLOAT -> 4; else -> return }
            if (rate <= 0 || channels <= 0) return
            val frames = b.remaining() / (bytes * channels)
            val ratio = rate.toDouble() / OUT_RATE
            repeat(frames) {
                var sum = 0.0
                repeat(channels) { sum += if (bytes == 2) b.short / 32768.0 else b.float.toDouble() }
                // A box filter on the way down: the average of the samples each output sample stands for.
                acc += sum / channels
                accN++
                pos += 1.0
                if (pos >= ratio) {
                    pos -= ratio
                    val v = ((acc / accN).coerceIn(-1.0, 1.0) * 32767).toInt()
                    acc = 0.0
                    accN = 0
                    fresh.write(v and 0xff)
                    fresh.write((v shr 8) and 0xff)
                }
            }
        }
        if (fresh.size() > 0) feedLocal(fresh.toByteArray())
    }

    // --- On this device (sherpa-onnx) ---

    private fun feedLocal(bytes: ByteArray) {
        val g = graph ?: return
        if (System.currentTimeMillis() < localFailedUntil) return
        if (localJob?.isActive != true) {
            localJob = g.appScope.launch(Dispatchers.IO) { runLocal(g) }
        }
        localQueue.trySend(bytes)
    }

    private fun stopLocal() {
        localJob?.cancel()
        localJob = null
    }

    private suspend fun runLocal(g: AppGraph) {
        var session: SherpaSession? = null
        var pack = SherpaLanguagePack.fromCode(g.settings.latest.aiLiveSubtitlePack)
        var warnedPack: SherpaLanguagePack? = null
        var pending = ByteArray(0)
        var partialText = ""
        var carryText = ""
        var carrySinceMs = 0L
        var segmentStartedAtMs = 0L
        while (localQueue.tryReceive().isSuccess) Unit // sound from before this start is stale
        try {
            while (true) {
                val bytes = localQueue.receive()
                // A pack switched during playback applies to the next segment, when the new pack
                // is downloaded; otherwise the current recognizer keeps running (as FongMi does).
                val selected = SherpaLanguagePack.fromCode(g.settings.latest.aiLiveSubtitlePack)
                if (selected != pack) {
                    if (SherpaModelManager.isInstalled(selected)) {
                        session?.release(); session = null
                        pack = selected; warnedPack = null
                        partialText = ""; carryText = ""; carrySinceMs = 0; segmentStartedAtMs = 0
                        EventLog.note("Assistant", "local speech pack switched to ${pack.code}")
                    } else if (warnedPack != selected) {
                        warnedPack = selected
                        EventLog.note("Assistant", "local speech pack ${selected.code} is not downloaded; keeping ${pack.code}")
                    }
                }
                if (session == null) {
                    session = try {
                        SherpaRecognizerPool.acquire(pack)
                    } catch (e: SherpaUnavailableException) {
                        // Honest, visible, and not retried every buffer.
                        localFailedUntil = System.currentTimeMillis() + 60_000
                        if (localFailureShown != e.message) {
                            localFailureShown = e.message
                            show(e.message ?: "Local speech recognition is unavailable")
                            EventLog.note("Assistant", "live subtitles (local): ${e.message}")
                        }
                        return
                    }
                    localFailureShown = null
                    EventLog.note("Assistant", "live subtitles on this device: ${pack.code}")
                }
                pending += bytes
                while (pending.size >= FEED_BYTES) {
                    val slice = pending.copyOfRange(0, FEED_BYTES)
                    pending = pending.copyOfRange(FEED_BYTES, pending.size)
                    val (text, endpoint) = try {
                        session!!.accept(toFloatSamples(slice))
                    } catch (e: Exception) {
                        localFailedUntil = System.currentTimeMillis() + 60_000
                        EventLog.note("Assistant", "live subtitles (local) failed: ${e.javaClass.simpleName}")
                        return
                    }
                    val now = System.currentTimeMillis()
                    if (text.isNotEmpty()) {
                        if (segmentStartedAtMs == 0L) segmentStartedAtMs = now
                    }
                    if (carryText.isNotEmpty() && text.isEmpty() && carrySinceMs > 0 && now - carrySinceMs >= FRAGMENT_HOLD_MS) {
                        val held = carryText
                        carryText = ""; carrySinceMs = 0
                        publishFinal(g, held)
                    }
                    val forcedLength = text.length >= MAX_SEGMENT_CHARS
                    val forcedAge = segmentStartedAtMs > 0 && now - segmentStartedAtMs >= MAX_SEGMENT_MS && text.length >= 12
                    when {
                        endpoint || forcedLength || forcedAge -> {
                            session!!.reset()
                            segmentStartedAtMs = 0
                            val merged = joinSegments(carryText, text)
                            if (endpoint && isFragment(merged)) {
                                carryText = merged
                                if (carrySinceMs == 0L) carrySinceMs = now
                            } else {
                                carryText = ""; carrySinceMs = 0
                                if (merged.isNotBlank()) publishFinal(g, merged)
                            }
                            partialText = ""
                        }
                        text.isNotEmpty() -> {
                            val shown = joinSegments(carryText, text)
                            if (shown != partialText) {
                                partialText = shown
                                // Partials show only the tail, so a long segment cannot flood the overlay.
                                show(tailText(shown, 120))
                            }
                        }
                        else -> {
                            // Silence: the last words don't stay on a silent picture.
                            if (_text.value != null && shownAt > 0 && now - shownAt >= CLEAR_AFTER_MS) {
                                _text.value = null
                                if (g.settings.latest.aiSubtitles) g.subtitleTranslator.onCues(null)
                            }
                        }
                    }
                }
                // Never fall behind the picture: a recognizer slower than realtime drops old sound.
                if (pending.size > OUT_RATE * 2 * 4) pending = pending.copyOfRange(pending.size - OUT_RATE * 2, pending.size)
            }
        } finally {
            session?.release()
        }
    }

    private fun show(text: String) {
        _text.value = text
        shownAt = System.currentTimeMillis()
        shownGeneration++
    }

    /**
     * A final local segment: shown as recognised, and sent through the subtitle-translation
     * hook when "Translate subtitles" is on (the chosen backend decides the rest).
     */
    private fun publishFinal(g: AppGraph, words: String) {
        show(words)
        val s = g.settings.latest
        if (s.aiSubtitles) g.subtitleTranslator.onCues(words)
        val mine = shownGeneration
        g.appScope.launch {
            delay(CLEAR_AFTER_MS)
            if (shownGeneration == mine) {
                _text.value = null
                if (g.settings.latest.aiSubtitles) g.subtitleTranslator.onCues(null)
            }
        }
    }

    internal fun joinSegments(first: String, second: String): String {
        val a = first.trimEnd()
        val b = second.trimStart()
        return when {
            a.isEmpty() -> b
            b.isEmpty() -> a
            // Japanese/Chinese/Korean text takes no space between segments; a forced
            // space also breaks the translation backend's sentence reading.
            isCjk(a.last()) || isCjk(b.first()) -> a + b
            else -> "$a $b"
        }
    }

    internal fun isFragment(text: String): Boolean {
        val trimmed = text.trim()
        // Spaceless CJK text is always one "word". Recognizer endpoints chop Japanese
        // into a few characters at a time; publishing each piece translated to one or
        // two Chinese characters (owner, 1 Jan). Accumulate until a sentence ends
        // (terminal punctuation) or 16 characters collect; the 1.5 s silence hold
        // still flushes a short final sentence.
        if (trimmed.any { isCjk(it) } && trimmed.none { it.isWhitespace() }) {
            val endsSentence = trimmed.trimEnd('」','』','）',')','"').lastOrNull() in listOf('。','！','？','!','?','…')
            return !endsSentence && trimmed.length < CJK_FRAGMENT_MAX_CHARS
        }
        // Spaced languages (English/Spanish/French/German/Russian...): a couple of
        // words alone translate just as badly. Accumulate to a sentence end, 40
        // characters or 8 words; the silence hold flushes short final lines.
        val endsSentence = trimmed.trimEnd('"','\'','”','’',')','）').lastOrNull() in listOf('.','!','?','…')
        return !endsSentence && trimmed.length < FRAGMENT_MAX_CHARS &&
            trimmed.split(Regex("\\s+")).size < 8
    }

    private fun isCjk(ch: Char): Boolean =
        ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF ||
            ch.code in 0x3040..0x30FF || ch.code in 0xFF66..0xFF9F ||
            ch.code in 0xAC00..0xD7AF

    internal fun tailText(text: String, maxCodePoints: Int): String {
        val length = text.codePointCount(0, text.length)
        if (length <= maxCodePoints) return text
        return text.substring(text.offsetByCodePoints(0, length - maxCodePoints)).trim()
    }

    internal fun toFloatSamples(pcm16: ByteArray): FloatArray {
        val samples = FloatArray(pcm16.size / 2)
        for (i in samples.indices) {
            val value = (pcm16[i * 2].toInt() and 0xFF) or (pcm16[i * 2 + 1].toInt() shl 8)
            samples[i] = value / 32768f
        }
        return samples
    }

    fun clear() = synchronized(lock) {
        _text.value = null
        stopLocal()
    }
}
