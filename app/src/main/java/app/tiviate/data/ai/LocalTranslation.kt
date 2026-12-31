package app.tiviate.data.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.os.Environment
import app.tiviate.data.EventLog
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Local offline subtitle translation for the domestic-box branch (owner, 28 Dec 2026):
 * boxes/TVs without Google services cannot download the ML Kit model, so this branch
 * runs OPUS-MT English->Chinese (Helsinki-NLP, CC-BY-4.0, onnx-community ONNX export)
 * on the device with ONNX Runtime. No Google service is involved anywhere.
 *
 * The model (about 238 MiB in total; the int8 decoder is still large because the
 * 65001x512 embedding is not quantized) is obtained one of two ways, both verified
 * against the size/SHA256 manifest below (HuggingFace API LFS oids, 28 Dec 2026):
 *  - Settings downloads it from HuggingFace into filesDir/opus-mt-en-zh/;
 *  - or the viewer places the same files in Download/Xivimate/models/opus-mt-en-zh/
 *    by USB/phone transfer and they are used in place.
 * Playback never downloads by itself; a missing/unsupported direction throws and the
 * chain in SubtitleTranslator falls back to Google free, then the custom large model.
 *
 * Only English->Chinese is supported in this branch. Other directions throw a clear
 * error instead of pretending to work. Traditional Chinese targets get the Simplified
 * model output converted with the platform ICU transliterator.
 */
object LocalTranslation {

    /** Model state for the Settings row. */
    sealed interface ModelState {
        data object NotDownloaded : ModelState
        data class Downloading(val doneBytes: Long, val totalBytes: Long) : ModelState
        /** [manual] true when the files are used from Download/Xivimate/models/. */
        data class Ready(val manual: Boolean) : ModelState
        data class Failed(val message: String) : ModelState
    }

    private val _state = MutableStateFlow<ModelState>(ModelState.NotDownloaded)
    val state: StateFlow<ModelState> = _state

    internal data class ModelFile(val name: String, val remotePath: String, val size: Long, val sha256: String)

    /** onnx-community/opus-mt-en-zh @ 4dc37af, sizes/SHA256 from the HF API (LFS oids;
     *  vocab/config hashes computed from the downloaded files, 28 Dec 2026). */
    internal val MODEL_FILES = listOf(
        ModelFile("encoder_model_quantized.onnx", "onnx/encoder_model_quantized.onnx", 52_875_078L,
            "cb02c542d2ab3010766031f3ce04e9041ffb6bd2df15caa7c41f3aead7cfe6dc"),
        ModelFile("decoder_model_merged_quantized.onnx", "onnx/decoder_model_merged_quantized.onnx", 193_290_224L,
            "c6fe901b5bae6235237f07ac0dfb421bf2a14aaaa02d4024bd1965be5b1d215e"),
        ModelFile("source.spm", "source.spm", 806_435L,
            "5775ddc9e3ff2fae91554da56468ad35ff56edaba870fea74447bc7234bfdaa8"),
        ModelFile("target.spm", "target.spm", 804_600L,
            "81dc94efa84e4025ef38d25d5d07429fe41e3eb29d44003f1db6fe98487b0052"),
        ModelFile("vocab.json", "vocab.json", 1_747_795L,
            "22c957348eed495ee925afc40a36da3e387c8a34a734c8486967c2dca271613e"),
        ModelFile("config.json", "config.json", 1_520L,
            "ed3129cecc03a7e8301def052c0f41a7ed709656dcfd68755b428ce4a0a60edc"),
    )
    internal val MODEL_TOTAL_BYTES: Long = MODEL_FILES.sumOf { it.size }
    internal const val MODEL_DIR_NAME = "opus-mt-en-zh"
    internal const val MANUAL_RELATIVE_PATH = "Download/Xivimate/models/opus-mt-en-zh"
    private const val HF_BASE = "https://huggingface.co/onnx-community/opus-mt-en-zh/resolve/main/"
    // Public HF mirror, tried when huggingface.co stalls/fails; every file is
    // still size+SHA256 verified, so the mirror is untrusted transport only.
    private const val HF_MIRROR_BASE = "https://hf-mirror.com/onnx-community/opus-mt-en-zh/resolve/main/"

    // config.json (verified 28 Dec 2026): Marian, d_model 512, 6+6 layers, 8 heads.
    private const val PAD_ID = 65000
    private const val EOS_ID = 0
    private const val DECODER_START_ID = 65000
    private const val DECODER_LAYERS = 6
    private const val NUM_HEADS = 8
    private const val HEAD_DIM = 64
    private const val MAX_NEW_TOKENS = 160
    private const val TRANSLATE_TIMEOUT_MS = 4_000L
    /** Cold first sentence: ORT graph/session warm-up on a weak box is far slower
     *  than steady-state per-token decode, so the first inference gets its own
     *  generous deadline instead of the warm 4 s (owner N1 one-click failure,
     *  31 Dec 2026: load+first inference blew the old single 6 s budget). */
    private const val COLD_TRANSLATE_TIMEOUT_MS = 30_000L
    /** Engine load (238 MiB SHA256 + vocab/SPM parse + two ORT sessions) is NOT
     *  inference: it gets a long cooperative budget checked between steps and
     *  never eats the inference deadline. */
    private const val ENGINE_LOAD_TIMEOUT_MS = 60_000L

    /** Last load/inference split for the one-click test detail line. */
    @Volatile var lastLoadMs: Long = -1L
        private set
    @Volatile var lastInferMs: Long = -1L
        private set

    /** "load 12.3s + inference 1.2s" once a translation has run, else "". */
    fun lastTimingDetail(): String {
        if (lastLoadMs < 0 && lastInferMs < 0) return ""
        fun sec(ms: Long) = if (ms < 0) "?" else String.format(Locale.ROOT, "%.1fs", ms / 1000.0)
        return "load ${sec(lastLoadMs)} + inference ${sec(lastInferMs)}"
    }

    @Volatile private var filesDir: File? = null
    @Volatile private var http: (() -> OkHttpClient)? = null
    private val downloading = AtomicBoolean(false)
    private val translateMutex = Mutex()

    fun init(filesDir: File, http: () -> OkHttpClient) {
        this.filesDir = filesDir
        this.http = http
    }

    private fun internalDir(): File? = filesDir?.let { File(it, MODEL_DIR_NAME) }

    /** Download/Xivimate/models/opus-mt-en-zh — may be unreadable without storage
     *  permission on Android 11+; every access is guarded and simply reports absent. */
    private fun manualDir(): File? = runCatching {
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Xivimate/models/$MODEL_DIR_NAME")
    }.getOrNull()

    private fun sizesMatch(dir: File?): Boolean = dir != null && MODEL_FILES.all { f ->
        val file = File(dir, f.name)
        runCatching { file.isFile && file.length() == f.size }.getOrDefault(false)
    }

    // Model files are hash-verified once per process per directory (238 MiB hashing
    // on a weak box takes seconds; size+mtime key keeps repeat visits cheap). Size
    // alone is not enough: a same-size corrupt/truncated-then-padded file must never
    // be marked Ready or handed to ORT, whose parser can abort natively on bad input
    // instead of throwing (owner one-click crash, 29 Dec 2026).
    @Volatile private var verifiedKeys: Set<String> = emptySet()

    private fun dirKey(dir: File): String = dir.absolutePath + "|" + MODEL_FILES.joinToString("|") { f ->
        val file = File(dir, f.name)
        "${f.name}:${runCatching { file.length() }.getOrDefault(-1)}:${runCatching { file.lastModified() }.getOrDefault(-1)}"
    }

    private fun hashesMatch(dir: File): Boolean {
        val key = dirKey(dir)
        if (key in verifiedKeys) return true
        val ok = MODEL_FILES.all { f ->
            runCatching { sha256(File(dir, f.name)) == f.sha256 }.getOrDefault(false)
        }
        if (ok) verifiedKeys = verifiedKeys + key
        return ok
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Where a usable model lives right now, or null. Internal download wins.
     *  Both locations must pass size AND SHA256 before Ready/engine use. */
    private fun modelDirBlocking(): Pair<File, Boolean>? {
        internalDir()?.takeIf { sizesMatch(it) && hashesMatch(it) }?.let { return it to false }
        val manual = manualDir() ?: return null
        if (!sizesMatch(manual) || !hashesMatch(manual)) return null
        return manual to true
    }

    /** Re-read the disk state for the Settings row (files are hash-checked). */
    suspend fun refresh() {
        if (_state.value is ModelState.Downloading) return
        _state.value = withContext(Dispatchers.IO) {
            val found = modelDirBlocking()
            if (found != null) ModelState.Ready(found.second) else ModelState.NotDownloaded
        }
    }

    /**
     * Downloads the model from HuggingFace into app storage, verifying size and
     * SHA256 per file; partial files are removed on failure. Runs in the caller's
     * scope (Settings uses appScope, so leaving the page does not stop it).
     */
    suspend fun downloadModels() {
        if (!downloading.compareAndSet(false, true)) return
        try {
            withContext(Dispatchers.IO) {
                val dir = internalDir() ?: throw IOException("No files directory")
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create model directory")
                val client = (http?.invoke() ?: throw IOException("No HTTP client")).newBuilder()
                    .connectTimeout(30, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .callTimeout(0, TimeUnit.MILLISECONDS)
                    .build()
                var done = 0L
                _state.value = ModelState.Downloading(0, MODEL_TOTAL_BYTES)
                for (f in MODEL_FILES) {
                    val target = File(dir, f.name)
                    if (target.isFile && target.length() == f.size && sha256(target) == f.sha256) {
                        done += f.size
                        _state.value = ModelState.Downloading(done, MODEL_TOTAL_BYTES)
                        continue
                    }
                    val part = File(dir, f.name + ".part")
                    part.delete()
                    try {
                        var lastError: Exception? = null
                        var fetched = false
                        for (base in listOf(HF_BASE, HF_MIRROR_BASE)) {
                            part.delete()
                            try {
                        client.newCall(Request.Builder().url(base + f.remotePath).build()).execute().use { response ->
                            if (!response.isSuccessful) throw IOException("${f.name} HTTP ${response.code}")
                            val body = response.body ?: throw IOException("${f.name} has no body")
                            body.byteStream().buffered().use { input ->
                                part.outputStream().buffered().use { output ->
                                    val buffer = ByteArray(256 * 1024)
                                    var fileDone = 0L
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read < 0) break
                                        output.write(buffer, 0, read)
                                        fileDone += read
                                        _state.value = ModelState.Downloading(done + fileDone, MODEL_TOTAL_BYTES)
                                    }
                                }
                            }
                        }
                        if (part.length() != f.size) throw IOException("${f.name} size ${part.length()} != ${f.size}")
                        if (sha256(part) != f.sha256) throw IOException("${f.name} SHA256 mismatch")
                                fetched = true
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                lastError = e
                            }
                            if (fetched) break
                        }
                        if (!fetched) throw lastError ?: IOException("${f.name} download failed")
                        if (!part.renameTo(target)) throw IOException("Cannot move ${f.name} into place")
                    } catch (e: Exception) {
                        part.delete()
                        throw e
                    }
                    done += f.size
                    _state.value = ModelState.Downloading(done, MODEL_TOTAL_BYTES)
                }
                // Wait out any in-flight inference before freeing sessions.
                translateMutex.withLock { closeEngine() }
                _state.value = ModelState.Ready(manual = false)
                EventLog.note("Assistant", "OPUS local translation model ready (downloaded)")
            }
        } catch (e: CancellationException) {
            _state.value = ModelState.NotDownloaded
            throw e
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            _state.value = ModelState.Failed(message)
            EventLog.note("Assistant", "OPUS model download failed: $message")
        } finally {
            downloading.set(false)
        }
    }

    /** Deletes the downloaded model from app storage. Manual files are the viewer's
     *  own and are never deleted; if they exist the state stays Ready(manual). */
    suspend fun deleteModels() {
        // Wait out any in-flight inference before freeing sessions/deleting files.
        translateMutex.withLock {
        withContext(Dispatchers.IO) {
            closeEngine()
            internalDir()?.deleteRecursively()
            val manual = manualDir()?.takeIf { sizesMatch(it) && hashesMatch(it) }
            _state.value = if (manual != null) ModelState.Ready(manual = true) else ModelState.NotDownloaded
        }
        }
    }

    /** Whether the app target tag asks for Traditional Chinese characters. */
    internal fun isTraditional(appTag: String?): Boolean {
        val tag = appTag?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT).orEmpty()
        return tag == "zh-hant" || tag == "zh-tw" || tag == "zh-hk" || tag == "zh-mo"
    }

    internal fun isChineseTarget(appTag: String?): Boolean =
        appTag?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT)?.startsWith("zh") == true

    /**
     * Source language for recognised/subtitle text, same script-first logic as the
     * main branch: kana -> ja, hangul -> ko, han -> zh (ja pack kanji -> ja), Latin
     * follows the recognition pack and defaults to English for bilingual packs.
     */
    internal fun detectSourceTag(text: String, packCode: String?): String? {
        val pack = packCode?.trim()?.lowercase(Locale.ROOT)
        var latin = false
        var han = false
        for (ch in text) {
            when (ch.code) {
                in 0x3040..0x30FF, in 0xFF66..0xFF9D -> return "ja"
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> return "ko"
                in 0x0E00..0x0E7F -> return "th"
                in 0x0400..0x04FF -> return "ru"
                in 0x0600..0x06FF -> return "ar"
                in 0x0900..0x097F -> return "hi"
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> han = true
                else -> if (ch in 'a'..'z' || ch in 'A'..'Z' || ch.code in 0x00C0..0x024F) latin = true
            }
        }
        if (han) return if (pack == "ja") "ja" else "zh"
        if (!latin) return null
        return when (pack) {
            "fr" -> "fr"
            "es" -> "es"
            "de" -> "de"
            "ja" -> "ja"
            "ko" -> "ko"
            else -> "en"
        }
    }

    /** True when [text] is already Chinese and the target is Chinese. */
    internal fun alreadyTarget(text: String, packCode: String?, targetTag: String?): Boolean {
        if (!isChineseTarget(targetTag)) return false
        if (detectSourceTag(text, packCode) != "zh") return false
        // Simplified into a Traditional target still wants the character conversion.
        return !isTraditional(targetTag)
    }

    /**
     * Translates English [text] to Chinese on-device. Throws [IOException] for any
     * other direction or a missing model; never downloads during playback.
     */
    suspend fun translate(text: String, packCode: String?, targetTag: String?): String {
        if (text.isBlank()) return text
        if (!isChineseTarget(targetTag)) {
            throw IOException("local OPUS translation in this branch is English-to-Chinese only (target $targetTag)")
        }
        val source = detectSourceTag(text, packCode)
            ?: throw IOException("local translation could not tell the source language")
        if (source == "zh") {
            // Already Chinese: only the Simplified->Traditional conversion may apply.
            return if (isTraditional(targetTag)) toTraditional(text) else text
        }
        if (source != "en") {
            throw IOException("local OPUS translation in this branch is English-to-Chinese only (source $source)")
        }
        val out = try {
            // One inference at a time: the one-click test and playback subtitles
            // share the sessions, and concurrent ORT runs on one session from
            // two threads are not a supported pattern here. NO withTimeout around
            // this blocking work: cancelling a coroutine does not stop a native
            // ORT run, it only releases the mutex and lets the next caller enter
            // the same session concurrently (and a later closeEngine() could free
            // sessions mid-run) — that is the crash shape. Instead the blocking
            // section runs NonCancellable so the mutex is held until inference
            // truly ends, and deadlines are cooperative checks inside the engine
            // (load steps, encoder run, per token). Load and inference are timed
            // separately: cold load never eats the inference deadline.
            translateMutex.withLock {
                withContext(NonCancellable + Dispatchers.Default) {
                    val loadStart = System.currentTimeMillis()
                    val eng = engine()
                    lastLoadMs = System.currentTimeMillis() - loadStart
                    val inferStart = System.currentTimeMillis()
                    try {
                        eng.translate(text)
                    } finally {
                        lastInferMs = System.currentTimeMillis() - inferStart
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            // A caller-side timeout must read as a failed translation with its
            // reason (test screen / playback fallback), never propagate as a
            // bare cancellation that kills the test coroutine.
            val reason = "TimeoutCancellationException: ${e.message ?: "timed out"}"
            EventLog.note("Assistant", "OPUS local translation failed: $reason")
            throw IOException("local OPUS translation failed ($reason)", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // ORT load/session/inference failures can be Errors (UnsatisfiedLinkError,
            // OutOfMemoryError, NoClassDefFoundError), not Exceptions: convert so the
            // test screen shows the reason and playback falls back instead of crashing.
            // Deliberately NO closeEngine() here: freeing sessions while any native
            // run could still be in flight is a use-after-free crash; a broken
            // engine simply keeps failing into the fallback chain, and a fresh
            // download/delete still closes it explicitly.
            val reason = "${e.javaClass.simpleName}: ${e.message ?: "no message"}"
            EventLog.note("Assistant", "OPUS local translation failed: $reason")
            throw IOException("local OPUS translation failed ($reason)", e)
        }
        if (out.isBlank()) throw IOException("local OPUS translation returned empty translation")
        return if (isTraditional(targetTag)) toTraditional(out) else out
    }

    private fun toTraditional(text: String): String = runCatching {
        android.icu.text.Transliterator.getInstance("Simplified-Traditional").transliterate(text)
    }.getOrDefault(text)

    // --- ONNX engine: lazy sessions, one translation at a time. ---

    private class Engine(
        val dir: File,
        val env: OrtEnvironment,
        val encoder: OrtSession,
        val decoder: OrtSession,
        val sourceSpm: SentencePiece,
        val targetSpm: SentencePiece,
        val vocab: Map<String, Int>,
        val idToPiece: Map<Int, String>,
    ) {
        fun close() {
            runCatching { encoder.close() }
            runCatching { decoder.close() }
        }

        @Volatile private var firstRunDone = false

        /** Greedy decode with the merged decoder's KV cache; deadline-checked per token. */
        fun translate(text: String): String {
            val cold = !firstRunDone
            if (cold) EventLog.note("Assistant", "OPUS first inference start")
            val budgetMs = if (cold) COLD_TRANSLATE_TIMEOUT_MS else TRANSLATE_TIMEOUT_MS
            val deadline = System.currentTimeMillis() + budgetMs
            val unkId = vocab[sourceSpm.unknownPieceText] ?: vocab["<unk>"] ?: 1
            val srcIds = sourceSpm.encodeIds(text, vocab, unkId) + EOS_ID
            val srcLen = srcIds.size
            val inputIds = OnnxTensor.createTensor(
                env, LongBuffer.wrap(LongArray(srcLen) { srcIds[it].toLong() }), longArrayOf(1, srcLen.toLong()))
            val attention = OnnxTensor.createTensor(
                env, LongBuffer.wrap(LongArray(srcLen) { 1L }), longArrayOf(1, srcLen.toLong()))
            try {
                if (System.currentTimeMillis() > deadline) {
                    throw IOException("local OPUS translation timed out after ${budgetMs}ms (before encoder)")
                }
                encoder.run(mapOf("input_ids" to inputIds, "attention_mask" to attention)).use { encOut ->
                    if (System.currentTimeMillis() > deadline) {
                        throw IOException("local OPUS translation timed out after ${budgetMs}ms (after encoder)")
                    }
                    val hidden = encOut.get("last_hidden_state").get() as OnnxTensor
                    val result = decode(hidden, attention, deadline, budgetMs)
                    firstRunDone = true
                    return result
                }
            } finally {
                inputIds.close()
                attention.close()
            }
        }

        private fun decode(hidden: OnnxTensor, attention: OnnxTensor, deadline: Long, budgetMs: Long): String {
            var past: Map<String, OnnxTensor> = emptyPast()
            var lastToken = DECODER_START_ID
            val generated = ArrayList<Int>()
            try {
                for (step in 0 until MAX_NEW_TOKENS) {
                    if (System.currentTimeMillis() > deadline) {
                        throw IOException("local OPUS translation timed out after ${budgetMs}ms")
                    }
                    val ids = OnnxTensor.createTensor(
                        env, LongBuffer.wrap(longArrayOf(lastToken.toLong())), longArrayOf(1, 1))
                    val useCache = OnnxTensor.createTensor(env, booleanArrayOf(step > 0))
                    try {
                        val inputs = HashMap<String, OnnxTensor>(past.size + 4)
                        inputs["input_ids"] = ids
                        inputs["encoder_attention_mask"] = attention
                        inputs["encoder_hidden_states"] = hidden
                        inputs["use_cache_branch"] = useCache
                        inputs.putAll(past)
                        decoder.run(inputs).use { out ->
                            val logits = out.get("logits").get() as OnnxTensor
                            val next = argmaxLast(logits)
                            // Detach present.* from the Result so it survives close().
                            // Encoder KV is only valid on step 0: on later steps the merged
                            // decoder returns present.*.encoder with a garbage shape
                            // (0,8,1,64) and feeding it back aborts ORT natively (owner
                            // phone crash on one-click test, 29 Dec 2026; verified against
                            // the real model). Keep step 0's encoder KV for every step,
                            // replace only the decoder KV.
                            val newPast = HashMap(past)
                            val replaced = ArrayList<OnnxTensor>()
                            for (layer in 0 until DECODER_LAYERS) {
                                for (kv in listOf("key", "value")) {
                                    val decName = "past_key_values.$layer.decoder.$kv"
                                    past[decName]?.let { replaced += it }
                                    newPast[decName] = cloneTensor(
                                        env, out.get("present.$layer.decoder.$kv").get() as OnnxTensor)
                                    if (step == 0) {
                                        val encName = "past_key_values.$layer.encoder.$kv"
                                        past[encName]?.let { replaced += it }
                                        newPast[encName] = cloneTensor(
                                            env, out.get("present.$layer.encoder.$kv").get() as OnnxTensor)
                                    }
                                }
                            }
                            replaced.forEach { runCatching { it.close() } }
                            past = newPast
                            if (next == EOS_ID) return finish(generated)
                            generated += next
                            lastToken = next
                        }
                    } finally {
                        ids.close()
                        useCache.close()
                    }
                }
                return finish(generated)
            } finally {
                past.values.forEach { runCatching { it.close() } }
            }
        }

        private fun finish(generated: List<Int>): String =
            targetSpm.detokenizeIds(generated, idToPiece)

        private fun emptyPast(): Map<String, OnnxTensor> {
            val past = HashMap<String, OnnxTensor>()
            for (layer in 0 until DECODER_LAYERS) {
                for (kind in listOf("decoder", "encoder")) {
                    for (kv in listOf("key", "value")) {
                        past["past_key_values.$layer.$kind.$kv"] = OnnxTensor.createTensor(
                            env, FloatBuffer.allocate(0),
                            longArrayOf(1, NUM_HEADS.toLong(), 0, HEAD_DIM.toLong()))
                    }
                }
            }
            return past
        }

        /** Argmax over the last position's logits; pad is banned (generation_config). */
        private fun argmaxLast(logits: OnnxTensor): Int {
            val buffer = logits.floatBuffer
            val shape = logits.info.shape
            if (shape.size < 3) throw IOException("local OPUS logits shape ${shape.contentToString()}")
            val vocabSize = shape[2].toInt()
            if (vocabSize <= 0 || buffer.limit() < vocabSize) {
                throw IOException("local OPUS logits buffer ${buffer.limit()} < vocab $vocabSize")
            }
            val offset = buffer.limit() - vocabSize
            var best = EOS_ID
            var bestValue = Float.NEGATIVE_INFINITY
            for (i in 0 until vocabSize) {
                if (i == PAD_ID) continue
                val v = buffer.get(offset + i)
                if (v > bestValue) { bestValue = v; best = i }
            }
            return best
        }
    }

    @Volatile private var engineInstance: Engine? = null
    private val engineLock = Any()

    private fun engine(): Engine {
        engineInstance?.let { return it }
        synchronized(engineLock) {
            engineInstance?.let { return it }
            val loadDeadline = System.currentTimeMillis() + ENGINE_LOAD_TIMEOUT_MS
            fun checkLoadDeadline(step: String) {
                if (System.currentTimeMillis() > loadDeadline) {
                    throw IOException(
                        "local OPUS engine load timed out after ${ENGINE_LOAD_TIMEOUT_MS}ms at $step")
                }
            }
            val found = modelDirBlocking()
                ?: throw IOException(
                    "local OPUS model is not downloaded or failed SHA256 verification " +
                        "(Settings -> Live translation -> Download local translation model, " +
                        "or place files in $MANUAL_RELATIVE_PATH/)")
            val dir = found.first
            // Breadcrumbs: if a native step aborts the process, the event log shows
            // exactly which step was last reached (29 Dec 2026 one-click crash).
            EventLog.note("Assistant", "OPUS engine load start (${dir.absolutePath})")
            try {
                System.loadLibrary("onnxruntime")
            } catch (e: Throwable) {
                throw IOException(
                    "ONNX Runtime native library cannot load on this device " +
                        "(${e.javaClass.simpleName}: ${e.message ?: "no message"})", e)
            }
            checkLoadDeadline("model hash verification")
            // Parse the cheap pure-Kotlin inputs first: bad vocab/SPM fails here
            // with a catchable error, before any native session exists.
            val vocabJson = JSONObject(File(dir, "vocab.json").readText())
            val vocab = HashMap<String, Int>(vocabJson.length() * 2)
            val idToPiece = HashMap<Int, String>(vocabJson.length() * 2)
            val keys = vocabJson.keys()
            while (keys.hasNext()) {
                val piece = keys.next()
                val id = vocabJson.getInt(piece)
                vocab[piece] = id
                idToPiece[id] = piece
            }
            if (vocab.size < PAD_ID) {
                throw IOException("local OPUS vocab.json is incomplete (${vocab.size} pieces)")
            }
            val sourceSpm = SentencePiece.fromModelProto(File(dir, "source.spm").readBytes())
            val targetSpm = SentencePiece.fromModelProto(File(dir, "target.spm").readBytes())
            checkLoadDeadline("vocab/SPM parse")
            val env = OrtEnvironment.getEnvironment()
            fun sessionOptions() = OrtSession.SessionOptions().apply {
                // Conservative: few threads, sequential execution, basic graph
                // optimisation only. ALL_OPT layout transforms on the quantized
                // merged decoder are an unneeded native-crash surface on boxes.
                setIntraOpNumThreads(2)
                setInterOpNumThreads(1)
                setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            }
            var encoderSession: OrtSession? = null
            var decoderSession: OrtSession? = null
            val created = try {
                EventLog.note("Assistant", "OPUS creating encoder session")
                sessionOptions().use { options ->
                    encoderSession = env.createSession(
                        File(dir, "encoder_model_quantized.onnx").absolutePath, options)
                }
                checkLoadDeadline("encoder session")
                EventLog.note("Assistant", "OPUS creating decoder session")
                sessionOptions().use { options ->
                    decoderSession = env.createSession(
                        File(dir, "decoder_model_merged_quantized.onnx").absolutePath, options)
                }
                Engine(
                    dir = dir,
                    env = env,
                    encoder = encoderSession!!,
                    decoder = decoderSession!!,
                    sourceSpm = sourceSpm,
                    targetSpm = targetSpm,
                    vocab = vocab,
                    idToPiece = idToPiece,
                )
            } catch (e: Throwable) {
                // No half-built engine may stay cached: close what opened, retry next time.
                runCatching { encoderSession?.close() }
                runCatching { decoderSession?.close() }
                engineInstance = null
                throw e
            }
            engineInstance = created
            EventLog.note("Assistant", "OPUS local translation engine loaded from ${dir.absolutePath}")
            return created
        }
    }

    private fun closeEngine() {
        synchronized(engineLock) {
            engineInstance?.close()
            engineInstance = null
        }
    }
    /** Copy a float tensor so it survives its Result closing (ORT 1.32 OnnxTensor has no clone()). */
    private fun cloneTensor(env: OrtEnvironment, tensor: OnnxTensor): OnnxTensor {
        val shape = tensor.info.shape
        if (shape.any { it < 0 }) {
            throw IOException("local OPUS present tensor shape ${shape.contentToString()}")
        }
        val src = tensor.floatBuffer
        val copy = FloatBuffer.allocate(src.remaining())
        copy.put(src.duplicate())
        copy.flip()
        return OnnxTensor.createTensor(env, copy, shape)
    }

}
