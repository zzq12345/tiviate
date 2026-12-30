package app.tiviate.data.ai

import app.tiviate.data.EventLog
import app.tiviate.data.Labelled
import android.os.Environment
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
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

/**
 * Where live subtitles are recognised: on this device only (sherpa-onnx), since 30 Dec 2026 —
 * the cloud source depended on the AI assistant's service and was removed at the owner's
 * request. The enum keeps its single LOCAL entry so a stored "CLOUD" value no longer matches
 * and Settings read() falls back to LOCAL via enumOr (the v11 migration rewrites it too).
 */
enum class LiveSubtitleSource(override val english: String) : Labelled {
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

    /**
     * Download sources in order: GitHub direct first, then public GitHub-release
     * mirrors (prefix proxies) for networks where github.com stalls. Mirrors are
     * untrusted transport only — the archive must still unpack as bzip2/tar and
     * contain every required model file, and a size wildly off the known archive
     * size is rejected, before anything is marked installed.
     */
    fun downloadUrls(): List<String> = listOf(
        downloadUrl(),
        "https://gh-proxy.com/" + downloadUrl(),
        "https://ghfast.top/" + downloadUrl(),
    )

    /** Manual import file name under Download/Xivimate/models/. */
    val manualFileName: String get() = "$modelId.tar.bz2"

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
/** Extract progress per MB: each StateFlow update recomposes Settings and must not compete with bzip2 on a slow box. */
private const val EXTRACT_PROGRESS_STEP_BYTES = 1024L * 1024
private const val EXTRACT_BUFFER_BYTES = 256 * 1024
/** No compressed byte consumed for this long = stuck; fail instead of spinning forever. */
private const val EXTRACT_STALL_MS = 90_000L
/** Overall extract budget floor; larger packs scale by size (see extract()). */
private const val EXTRACT_MIN_BUDGET_MS = 8 * 60_000L
private const val EXTRACT_BUDGET_BYTES_PER_SEC = 128L * 1024

/** What Settings shows for the selected pack's model. */
sealed interface SherpaModelState {
    val pack: SherpaLanguagePack

    data class NotDownloaded(override val pack: SherpaLanguagePack) : SherpaModelState
    data class Downloading(
        override val pack: SherpaLanguagePack,
        val downloadedBytes: Long,
        /** 0 when the server gave no length; UI then shows downloaded MB, never a fake 0%. */
        val totalBytes: Long,
        val extracting: Boolean = false,
    ) : SherpaModelState {
        val percent: Int get() = if (totalBytes > 0) (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else 0
    }
    /** A manually placed archive was found in Download/Xivimate/models/ and can be imported offline. */
    data class ManualFound(override val pack: SherpaLanguagePack, val archiveBytes: Long) : SherpaModelState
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
    // Cancel must also work while extracting, when there is no active network call.
    private val cancelRequested = AtomicBoolean(false)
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
        _state.value = when {
            isInstalled(pack) -> SherpaModelState.Ready(pack, installedBytes(pack))
            else -> manualArchive(pack)?.let { SherpaModelState.ManualFound(pack, it.length()) }
                ?: SherpaModelState.NotDownloaded(pack)
        }
    }

    fun cancelDownload() {
        cancelRequested.set(true)
        activeCall?.cancel()
    }

    /**
     * Download/Xivimate/models/<modelId>.tar.bz2 placed by the viewer (same manual
     * route as the OPUS files). May be unreadable without storage permission on
     * Android 11+; guarded, simply reports absent.
     */
    fun manualArchive(pack: SherpaLanguagePack): File? = runCatching {
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Xivimate/models/${pack.manualFileName}",
        ).takeIf { it.isFile && it.length() > 0 }
    }.getOrNull()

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
        cancelRequested.set(false)
        _state.value = SherpaModelState.Downloading(pack, 0, 0)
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

    /**
     * Two phases, so progress is real and a stall is visible instead of a frozen
     * 0%: (1) download the archive to a temp file with byte progress and a stall
     * watchdog — a 20 s socket read timeout with no bytes (or any failure) moves to the next
     * source: manual file first when present, then GitHub, then mirrors;
     * (2) extract from the temp file. The old stream-extract-while-downloading
     * coupled network reads to bzip2 decompression on the box and had a 60 s read
     * timeout with no source fallback, so a stalled connection sat at 0%.
     */
    private fun downloadArchive(pack: SherpaLanguagePack) {
        val dir = modelDir(pack) ?: throw IOException("No files directory")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create model directory")
        // A stale marker must not survive a re-download.
        File(dir, SHERPA_MARKER_FILE).delete()
        val archive = File(dir, "archive.tar.bz2.part")
        archive.delete()
        try {
            val manual = manualArchive(pack)
            if (manual != null) {
                EventLog.note("Assistant", "local speech model import from manual archive: ${pack.code}")
                _state.value = SherpaModelState.Downloading(pack, 0, manual.length(), extracting = true)
                extract(pack, manual.inputStream(), dir, manual.length())
            } else {
                downloadToFile(pack, archive)
                _state.value = SherpaModelState.Downloading(pack, 0, archive.length(), extracting = true)
                extract(pack, archive.inputStream(), dir, archive.length())
            }
        } catch (e: IOException) {
            deleteParts(dir)
            throw e
        } finally {
            archive.delete()
        }
        if (!sherpaRequiredSlots(pack).all { usable(File(dir, it.fileName)) || sherpaBestInDirectory(dir, it) != null }) {
            deleteParts(dir)
            throw IOException("Model archive is missing required files")
        }
        FileOutputStream(File(dir, SHERPA_MARKER_FILE)).use { it.write(pack.modelId.toByteArray(StandardCharsets.UTF_8)) }
    }

    /** Tries each source in order; a stall or failure moves to the next, last error wins. */
    private fun downloadToFile(pack: SherpaLanguagePack, archive: File) {
        val client = (http?.invoke() ?: throw IOException("No HTTP client")).newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        var lastError: IOException? = null
        for ((index, url) in pack.downloadUrls().withIndex()) {
            archive.delete()
            _state.value = SherpaModelState.Downloading(pack, 0, 0)
            val call = client.newCall(Request.Builder().url(url).build())
            activeCall = call
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Model download HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Model download has no body")
                    val total = body.contentLength().coerceAtLeast(0)
                    var downloaded = 0L
                    var reported = 0L
                    body.byteStream().buffered(64 * 1024).use { input ->
                        FileOutputStream(archive).buffered(64 * 1024).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (downloaded - reported >= PROGRESS_STEP_BYTES) {
                                    reported = downloaded
                                    _state.value = SherpaModelState.Downloading(pack, downloaded, total)
                                }
                            }
                        }
                    }
                    if (downloaded == 0L) throw IOException("Model download was empty")
                    if (total > 0 && downloaded != total) {
                        throw IOException("Model download incomplete: $downloaded of $total bytes")
                    }
                    // Mirror sanity: reject a body wildly off the known archive size
                    // (error pages, wrong file). Exact sizes are not published for
                    // every pack, so this is a coarse band, with tar/bzip2 integrity
                    // and required-file checks as the real verification.
                    val expected = pack.downloadBytes
                    if (downloaded < expected / 2 || downloaded > expected * 2) {
                        throw IOException("Model download size $downloaded far from expected $expected")
                    }
                    _state.value = SherpaModelState.Downloading(pack, downloaded, if (total > 0) total else downloaded)
                }
                EventLog.note("Assistant", "local speech model archive from source ${index + 1}: ${pack.code}")
                return
            } catch (e: IOException) {
                if (call.isCanceled()) throw IOException("Model download cancelled", e)
                lastError = e
                EventLog.note("Assistant", "local speech model source ${index + 1} failed (${pack.code}): ${e.message}")
            } finally {
                activeCall = null
            }
        }
        throw lastError ?: IOException("Model download failed")
    }

    /**
     * Streams the archive, keeping the best-ranked member per slot under its unified name. A
     * better candidate arriving later replaces the one already stored; worse or unrelated
     * members are skipped (the tar reader drains them).
     */
    private fun extract(pack: SherpaLanguagePack, raw: InputStream, dir: File, total: Long) {
        val startedAt = System.currentTimeMillis()
        // Budget scaled by archive size with an 8-minute floor: the English pack
        // (57 MB) gets ~8 min on a slow box, then fails with a reason instead of
        // sitting on "extracting" forever. A 90 s no-progress stall fails sooner.
        val budgetMs = maxOf(EXTRACT_MIN_BUDGET_MS, total / EXTRACT_BUDGET_BYTES_PER_SEC * 1_000L)
        var lastProgressAt = startedAt
        var lastProgressBytes = 0L
        fun checkAlive(consumed: Long) {
            if (cancelRequested.get()) throw IOException("Model download cancelled")
            val now = System.currentTimeMillis()
            if (consumed > lastProgressBytes) {
                lastProgressBytes = consumed
                lastProgressAt = now
            }
            if (now - lastProgressAt > EXTRACT_STALL_MS) {
                throw IOException(
                    "Language pack extraction stalled at ${consumed / 1_000_000} MB; " +
                        "try again or import manually from Download/Xivimate/models/",
                )
            }
            if (now - startedAt > budgetMs) {
                throw IOException(
                    "Language pack extraction timed out after ${budgetMs / 60_000} min; " +
                        "try again or import manually from Download/Xivimate/models/",
                )
            }
        }
        EventLog.note("Assistant", "local speech model extracting: ${pack.code} ${total / 1_000_000} MB")
        val bestRank = mutableMapOf<SherpaSlot, Int>()
        // Slots already stored in a form good enough to stop: encoder/joiner must
        // be the int8 weights (fp32 is several times larger and slower to
        // recognise with), decoder/tokens any. Once every required slot is good,
        // the rest of the archive (test wavs, extra variants) is not decompressed
        // at all — on a slow box that tail was minutes of pure bzip2.
        val goodSlots = mutableSetOf<SherpaSlot>()
        val counting = CountingInputStream(BufferedInputStream(raw, EXTRACT_BUFFER_BYTES), EXTRACT_PROGRESS_STEP_BYTES) { downloaded ->
            checkAlive(downloaded)
            _state.value = SherpaModelState.Downloading(pack, downloaded, total, extracting = true)
        }
        TarArchiveInputStream(BZip2CompressorInputStream(counting, false)).use { tar ->
            val buffer = ByteArray(EXTRACT_BUFFER_BYTES)
            while (true) {
                checkAlive(lastProgressBytes)
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory) continue
                val path = entry.name
                val name = File(path).name
                val slot = sherpaSlotOf(name) ?: continue
                if (slot !in sherpaRequiredSlots(pack)) continue
                val rank = sherpaRankOf(slot, path, name)
                if (rank <= (bestRank[slot] ?: Int.MIN_VALUE)) continue
                val part = File(dir, slot.fileName + PART_SUFFIX)
                BufferedOutputStream(FileOutputStream(part), EXTRACT_BUFFER_BYTES).use { output ->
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
                val int8 = "int8" in name.lowercase(Locale.ROOT)
                if (slot == SherpaSlot.DECODER || slot == SherpaSlot.TOKENS || int8) goodSlots += slot
                if (goodSlots.containsAll(sherpaRequiredSlots(pack))) break
            }
        }
        _state.value = SherpaModelState.Downloading(pack, total, total, extracting = true)
        EventLog.note(
            "Assistant",
            "local speech model extracted: ${pack.code} in ${(System.currentTimeMillis() - startedAt) / 1_000} s",
        )
    }

    private fun deleteParts(dir: File) {
        SherpaSlot.entries.forEach { File(dir, it.fileName + PART_SUFFIX).delete() }
    }

    private class CountingInputStream(
        private val input: InputStream,
        private val stepBytes: Long = PROGRESS_STEP_BYTES,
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
            if (downloaded - reported < stepBytes) return
            reported = downloaded
            onProgress(downloaded)
        }

        override fun close() = input.close()
    }
}
