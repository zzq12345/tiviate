package app.tiviate.data.ai

import app.tiviate.data.EventLog
import app.tiviate.data.Labelled
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** Where live subtitles are recognised (Settings → AI assistant). Cloud is the original behaviour and stays the default. */
enum class LiveSubtitleSource(override val english: String) : Labelled {
    CLOUD("Cloud speech-to-text"),
    LOCAL("On this device (sherpa-onnx)"),
}

/**
 * One downloadable on-device sherpa-onnx streaming ASR model, ported from the FongMi custom build's
 * SherpaModelManager (same upstream release assets, so a pack means the same model in both apps).
 * [code] is the stable identifier stored in settings; [modelId] is the upstream asset name and the
 * on-disk directory name under filesDir/asr/. [downloadBytes] is the archive size, a UI hint and
 * progress fallback only. Paraformer packs (Cantonese) have encoder/decoder/tokens, no joiner.
 */
enum class SherpaLanguagePack(
    val code: String,
    val modelId: String,
    val downloadBytes: Long,
    val paraformer: Boolean,
    override val english: String,
) : Labelled {
    ZH_EN("zh-en", "sherpa-onnx-streaming-zipformer-small-bilingual-zh-en-2023-02-16", 458_187_351L, false, "Chinese + English"),
    ZH("zh", "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30", 133_000_000L, false, "Mandarin Chinese"),
    // Cantonese has no streaming transducer upstream; the official streaming option is this
    // trilingual Paraformer (Mandarin + Cantonese + English). Large (~1 GB) and heavy for TV boxes.
    YUE("yue", "sherpa-onnx-streaming-paraformer-trilingual-zh-cantonese-en", 1_048_000_000L, true, "Cantonese + Mandarin + English"),
    EN("en", "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06", 57_300_000L, false, "English"),
    FR("fr", "sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06", 57_200_000L, false, "French"),
    ES("es", "sherpa-onnx-streaming-zipformer-es-kroko-2025-08-06", 124_000_000L, false, "Spanish"),
    // No streaming Japanese-only model; this multilingual pack is the one that covers Japanese.
    JA("ja", "sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10", 259_000_000L, false, "Japanese (multilingual)"),
    DE("de", "sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06", 57_600_000L, false, "German"),
    KO("ko", "sherpa-onnx-streaming-zipformer-korean-2024-06-16", 418_000_000L, false, "Korean"),
    ;

    fun downloadUrl(): String =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$modelId.tar.bz2"

    companion object {
        val DEFAULT: SherpaLanguagePack = ZH_EN

        /** Unknown / unset codes fall back to [DEFAULT]. */
        fun fromCode(code: String?): SherpaLanguagePack =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

/** The files a streaming recognizer needs, stored under these unified names whatever the archive calls them. */
enum class SherpaSlot(val fileName: String) {
    ENCODER("encoder.onnx"),
    DECODER("decoder.onnx"),
    JOINER("joiner.onnx"),
    TOKENS("tokens.txt"),
}

internal fun sherpaRequiredSlots(pack: SherpaLanguagePack): List<SherpaSlot> =
    SherpaSlot.entries.filter { it != SherpaSlot.JOINER || !pack.paraformer }

/** filesDir/asr/<modelId>, the same layout the FongMi custom build uses. */
internal fun sherpaModelDir(filesDir: File, pack: SherpaLanguagePack): File =
    File(File(filesDir, "asr"), pack.modelId)

/** Which slot an archive member / on-disk file name belongs to, or null for everything else in the archive. */
internal fun sherpaSlotOf(name: String): SherpaSlot? {
    val lower = name.lowercase(Locale.ROOT)
    if (lower == SherpaSlot.TOKENS.fileName) return SherpaSlot.TOKENS
    if (!lower.endsWith(".onnx")) return null
    return when {
        lower.startsWith("encoder") -> SherpaSlot.ENCODER
        lower.startsWith("decoder") -> SherpaSlot.DECODER
        lower.startsWith("joiner") -> SherpaSlot.JOINER
        else -> null
    }
}

/**
 * Preference among candidates for one slot; higher wins. Encoder/joiner prefer int8 weights (much
 * smaller, same recognizer config), the decoder prefers int8 too where shipped, later epochs beat
 * earlier ones, plain names beat chunk-size variants, and shallower archive paths beat nested ones
 * (e.g. a stray test_wavs/tokens.txt). Same ranking as the FongMi build.
 */
internal fun sherpaRankOf(slot: SherpaSlot, path: String, name: String): Int {
    val lower = name.lowercase(Locale.ROOT)
    val int8 = "int8" in lower
    var rank = 0
    if (slot == SherpaSlot.ENCODER || slot == SherpaSlot.JOINER) rank += if (int8) 1_000_000 else 0
    if (slot == SherpaSlot.DECODER) rank += if (int8) 500_000 else 0
    Regex("epoch-(\\d+)").find(lower)?.let { rank += it.groupValues[1].toInt() * 1_000 }
    if ("chunk" in lower) rank -= 100
    return rank - path.count { it == '/' }
}

private fun usable(file: File): Boolean = file.isFile && file.length() > 0

/** Best legacy/epoch-suffixed file for a slot already in [dir], or null. */
internal fun sherpaBestInDirectory(dir: File, slot: SherpaSlot): File? =
    dir.listFiles()
        ?.filter { usable(it) && sherpaSlotOf(it.name) == slot }
        ?.maxByOrNull { sherpaRankOf(slot, it.name, it.name) }

/** One model file of a pack in [dir]: the unified name when present, else the best legacy name, else the missing unified path. */
internal fun sherpaResolveModelFile(dir: File, slot: SherpaSlot): File {
    val unified = File(dir, slot.fileName)
    if (usable(unified)) return unified
    return sherpaBestInDirectory(dir, slot) ?: unified
}

/** Cheap check: completion marker plus every required model file present and non-empty. */
internal fun sherpaIsInstalled(dir: File, pack: SherpaLanguagePack): Boolean {
    if (!File(dir, SHERPA_MARKER_FILE).isFile) return false
    return sherpaRequiredSlots(pack).all { usable(sherpaResolveModelFile(dir, it)) }
}

internal const val SHERPA_MARKER_FILE = ".complete"
private const val PART_SUFFIX = ".part"
private const val PROGRESS_STEP_BYTES = 256L * 1024

/** What Settings shows for the selected pack's model. */
sealed interface SherpaModelState {
    val pack: SherpaLanguagePack

    data class NotDownloaded(override val pack: SherpaLanguagePack) : SherpaModelState
    data class Downloading(override val pack: SherpaLanguagePack, val downloadedBytes: Long, val totalBytes: Long) : SherpaModelState {
        val percent: Int get() = if (totalBytes > 0) (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else 0
    }
    data class Ready(override val pack: SherpaLanguagePack, val installedBytes: Long) : SherpaModelState
    data class Failed(override val pack: SherpaLanguagePack, val message: String) : SherpaModelState
}

/**
 * Downloads and stores the on-device sherpa-onnx models. Every pack is only published as one
 * .tar.bz2 release asset on GitHub; the archive is streamed through a bzip2/tar reader and only
 * the files the recognizer needs are kept (fp32 weights where an int8 variant exists, test wavs
 * and the rest are discarded while streaming), so disk use stays at the kept size even though
 * some downloads are several hundred MB. Files land as <name>.part and are renamed into place,
 * with a .complete marker written last, so an interrupted download never looks installed.
 *
 * One download at a time across all packs. [init] is called once from AppGraph; before that (unit
 * tests, previews) everything reports not downloaded instead of crashing.
 */
object SherpaModelManager {
    @Volatile private var filesDir: File? = null
    @Volatile private var http: (() -> OkHttpClient)? = null

    private val downloading = AtomicBoolean(false)
    @Volatile private var activeCall: Call? = null

    private val _state = MutableStateFlow<SherpaModelState>(SherpaModelState.NotDownloaded(SherpaLanguagePack.DEFAULT))
    val state: StateFlow<SherpaModelState> = _state

    fun init(filesDir: File, http: () -> OkHttpClient) {
        this.filesDir = filesDir
        this.http = http
    }

    fun modelDir(pack: SherpaLanguagePack): File? = filesDir?.let { sherpaModelDir(it, pack) }

    fun isInstalled(pack: SherpaLanguagePack): Boolean = modelDir(pack)?.let { sherpaIsInstalled(it, pack) } ?: false

    /** Encoder/decoder/joiner/tokens of an installed pack, by slot; empty when not installed. */
    fun modelFiles(pack: SherpaLanguagePack): Map<SherpaSlot, File> {
        val dir = modelDir(pack) ?: return emptyMap()
        if (!sherpaIsInstalled(dir, pack)) return emptyMap()
        return sherpaRequiredSlots(pack).associateWith { sherpaResolveModelFile(dir, it) }
    }

    fun installedBytes(pack: SherpaLanguagePack): Long =
        modelDir(pack)?.let { dir -> sherpaRequiredSlots(pack).sumOf { sherpaResolveModelFile(dir, it).length() } } ?: 0L

    fun isDownloading(pack: SherpaLanguagePack): Boolean =
        (_state.value as? SherpaModelState.Downloading)?.pack == pack

    /** Re-reads the disk state for [pack] (Settings opening, pack switched); a download in flight keeps its progress. */
    fun refresh(pack: SherpaLanguagePack) {
        val current = _state.value
        if (current is SherpaModelState.Downloading) return
        if (current is SherpaModelState.Failed && current.pack == pack) return
        _state.value = if (isInstalled(pack)) SherpaModelState.Ready(pack, installedBytes(pack))
        else SherpaModelState.NotDownloaded(pack)
    }

    fun cancelDownload() {
        activeCall?.cancel()
    }

    /** Removes a pack (and any partial download). No-op while that pack is downloading. */
    fun delete(pack: SherpaLanguagePack): Boolean {
        if (isDownloading(pack)) return false
        val dir = modelDir(pack) ?: return false
        val gone = dir.deleteRecursively()
        if (gone) _state.value = SherpaModelState.NotDownloaded(pack)
        return gone
    }

    /**
     * Downloads and extracts [pack], reporting progress through [state]. Really runs: the Settings
     * row launches this and the state moves NotDownloaded → Downloading(%) → Ready/Failed.
     */
    suspend fun download(pack: SherpaLanguagePack) {
        if (isInstalled(pack)) {
            _state.value = SherpaModelState.Ready(pack, installedBytes(pack))
            return
        }
        if (!downloading.compareAndSet(false, true)) return
        _state.value = SherpaModelState.Downloading(pack, 0, pack.downloadBytes)
        try {
            withContext(Dispatchers.IO) { downloadArchive(pack) }
            _state.value = SherpaModelState.Ready(pack, installedBytes(pack))
            EventLog.note("Assistant", "local speech model ready: ${pack.code}")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val message = e.message ?: e.javaClass.simpleName
            _state.value = SherpaModelState.Failed(pack, message)
            EventLog.note("Assistant", "local speech model download failed (${pack.code}): $message")
        } finally {
            activeCall = null
            downloading.set(false)
        }
    }

    private fun downloadArchive(pack: SherpaLanguagePack) {
        val dir = modelDir(pack) ?: throw IOException("No files directory")
        val client = (http?.invoke() ?: throw IOException("No HTTP client")).newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create model directory")
        // A stale marker must not survive a re-download.
        File(dir, SHERPA_MARKER_FILE).delete()
        val call = client.newCall(Request.Builder().url(pack.downloadUrl()).build())
        activeCall = call
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Model download HTTP ${response.code}")
                val body = response.body ?: throw IOException("Model download has no body")
                val total = if (body.contentLength() > 0) body.contentLength() else pack.downloadBytes
                extract(pack, body.byteStream(), dir, total)
            }
        } catch (e: IOException) {
            deleteParts(dir)
            throw if (call.isCanceled()) IOException("Model download cancelled", e) else e
        }
        if (!sherpaRequiredSlots(pack).all { usable(File(dir, it.fileName)) || sherpaBestInDirectory(dir, it) != null }) {
            deleteParts(dir)
            throw IOException("Model archive is missing required files")
        }
        FileOutputStream(File(dir, SHERPA_MARKER_FILE)).use { it.write(pack.modelId.toByteArray(StandardCharsets.UTF_8)) }
        _state.value = SherpaModelState.Downloading(pack, pack.downloadBytes, pack.downloadBytes)
    }

    /**
     * Streams the archive, keeping the best-ranked member per slot under its unified name. A
     * better candidate arriving later replaces the one already stored; worse or unrelated
     * members are skipped (the tar reader drains them).
     */
    private fun extract(pack: SherpaLanguagePack, raw: InputStream, dir: File, total: Long) {
        val bestRank = mutableMapOf<SherpaSlot, Int>()
        val counting = CountingInputStream(BufferedInputStream(raw, 64 * 1024)) { downloaded ->
            _state.value = SherpaModelState.Downloading(pack, downloaded, total)
        }
        TarArchiveInputStream(BZip2CompressorInputStream(counting)).use { tar ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory) continue
                val path = entry.name
                val name = File(path).name
                val slot = sherpaSlotOf(name) ?: continue
                if (slot !in sherpaRequiredSlots(pack)) continue
                val rank = sherpaRankOf(slot, path, name)
                if (rank <= (bestRank[slot] ?: Int.MIN_VALUE)) continue
                val part = File(dir, slot.fileName + PART_SUFFIX)
                FileOutputStream(part).use { output ->
                    while (true) {
                        val read = tar.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
                val target = File(dir, slot.fileName)
                if (target.exists() && !target.delete()) throw IOException("Cannot replace ${slot.fileName}")
                if (!part.renameTo(target)) throw IOException("Cannot store ${slot.fileName}")
                bestRank[slot] = rank
            }
        }
    }

    private fun deleteParts(dir: File) {
        SherpaSlot.entries.forEach { File(dir, it.fileName + PART_SUFFIX).delete() }
    }

    private class CountingInputStream(
        private val input: InputStream,
        private val onProgress: (Long) -> Unit,
    ) : InputStream() {
        private var downloaded = 0L
        private var reported = 0L

        override fun read(): Int {
            val value = input.read()
            if (value != -1) advance(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = input.read(buffer, offset, length)
            if (read > 0) advance(read)
            return read
        }

        private fun advance(count: Int) {
            downloaded += count
            if (downloaded - reported < PROGRESS_STEP_BYTES) return
            reported = downloaded
            onProgress(downloaded)
        }

        override fun close() = input.close()
    }
}
