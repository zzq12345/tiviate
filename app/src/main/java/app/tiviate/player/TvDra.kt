package app.tiviate.player

import android.media.MediaCodecList
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.ElementaryStreamReader
import androidx.media3.extractor.ts.TsPayloadReader
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * DRA audio (GB/T 22726, the Chinese multichannel audio standard that rides
 * with AVS+/AVS2/AVS3 broadcast) on the TV build.
 *
 * In MPEG-TS DRA is private data (stream_type 0x06) named by the SMPTE
 * registration descriptor "DRA1" and/or the DRA audio descriptor (tag 0xA0,
 * GB/T 22726-2008 Annex C); some muxers put the "DRA1" registration on other
 * private stream types. Media3 knows none of this, so the track used to be
 * dropped: AVS picture, no sound. The TV build recognises it, labels it with
 * the MIME type the box's hardware decoder registered when it has one
 * (canonical `audio/vnd.dra`, the IANA registration), and otherwise routes
 * it to the FFmpeg `libdra` software decoder from the same community patch
 * that carries AVS+ (tools/build-avs-ffmpeg.sh), behind the MediaCodec
 * renderer so hardware always wins when present.
 */
@OptIn(UnstableApi::class)
internal object TvDra {

    const val CANONICAL_MIME = "audio/vnd.dra"

    private val CANDIDATES = listOf(
        CANONICAL_MIME, "audio/dra", "audio/x-dra", "audio/vnd.dra1", "audio/dra1",
    )

    private val KNOWN_AUDIO_MIMES = setOf(
        "audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3", "audio/eac3-joc",
        "audio/vnd.dts", "audio/vnd.dts.hd", "audio/opus", "audio/flac", "audio/vorbis",
        "audio/g711-alaw", "audio/g711-mlaw", "audio/amr-wb", "audio/3gpp", "audio/raw",
    )

    fun isDraMime(mimeType: String?): Boolean {
        val mime = mimeType?.lowercase() ?: return false
        return mime.startsWith("audio/") && "dra" in mime
    }

    /**
     * Whether a PMT entry carries DRA: registration descriptor (tag 0x05)
     * format_identifier "DRA1" on any stream type, or private data (0x06)
     * with the DRA audio descriptor (tag 0xA0).
     */
    fun declaredInPmt(streamType: Int, descriptors: ByteArray?): Boolean {
        if (descriptors == null) return false
        var i = 0
        while (i + 2 <= descriptors.size) {
            val tag = descriptors[i].toInt() and 0xFF
            val length = descriptors[i + 1].toInt() and 0xFF
            if (tag == 0x05 && length >= 4 && i + 6 <= descriptors.size &&
                descriptors.copyOfRange(i + 2, i + 6).toString(Charsets.US_ASCII) == "DRA1"
            ) return true
            if (tag == 0xA0 && streamType == 0x06) return true
            i += 2 + length
        }
        return false
    }

    private var probed = false
    private var hardwareMime: String? = null

    /**
     * The MIME type to label DRA with: the box hardware decoder's registered
     * spelling when it has one, otherwise the canonical type for the FFmpeg
     * software renderer.
     */
    @Synchronized
    fun mimeFor(): String {
        if (!probed) {
            probed = true
            hardwareMime = probe()
            if (hardwareMime != null) {
                val decoders = TvAvs.decodersFor(hardwareMime!!)
                app.tiviate.data.EventLog.note(
                    "Player",
                    "DRA: box decoder ${decoders.firstOrNull { it.hardwareAccelerated }?.name ?: decoders.firstOrNull()?.name} ($hardwareMime)",
                )
            } else {
                app.tiviate.data.EventLog.note(
                    "Player",
                    "DRA: no hardware decoder on this box, FFmpeg libdra software fallback ($CANONICAL_MIME)",
                )
            }
        }
        return hardwareMime ?: CANONICAL_MIME
    }

    /** The box hardware MIME for DRA, or null when it registered none (software fallback). */
    fun hardwareMime(): String? {
        mimeFor()
        return hardwareMime
    }

    private fun probe(): String? {
        val hardware = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder }
                .map { it.name to it.supportedTypes.map { type -> type.lowercase() } }
                .filter { (_, types) -> types.any { type -> TvAvs.decodersFor(type).any { it.hardwareAccelerated } } }
        }.getOrDefault(emptyList())
        return chooseMime(hardware)
    }

    /** Which registered MIME type to label DRA with, given (name, supported types). */
    internal fun chooseMime(hardware: List<Pair<String, List<String>>>): String? {
        val types = hardware.flatMap { it.second }.distinct()
        (CANDIDATES + types.filter { isDraMime(it) }).distinct()
            .firstOrNull { it in types }?.let { return it }
        // A component named for DRA that also lists a well-known audio type (AAC, AC-3…)
        // must not have DRA labelled as that type: the AAC decoder would be fed DRA frames.
        // Only an unrecognised/private audio spelling is taken as its DRA registration.
        return hardware.firstOrNull { (name, _) -> "dra" in name.lowercase() }
            ?.second?.firstOrNull { it.startsWith("audio/") && it !in KNOWN_AUDIO_MIMES }
    }

    /** What a DRA frame header says: total frame bytes, sample rate, channels. */
    internal data class FrameHeader(val frameBytes: Int, val sampleRate: Int, val channels: Int)

    private val SAMPLE_RATES = intArrayOf(
        8000, 12000, 11025, 16000, 22050, 24000, 32000, 44100,
        48000, 88200, 96000, 176400, 192000,
    )

    /**
     * Parse a DRA frame header at [offset]: syncword 0x7FFF, then frame
     * header type (1 bit), frame length in 32-bit words (10 or 13 bits),
     * blocks per frame (2 bits), sample-rate index (4 bits), normal
     * channels (3 or 6 bits, +1), LFE channels (1 or 2 bits).
     */
    internal fun frameHeader(data: ByteArray, offset: Int = 0): FrameHeader? {
        if (offset + 6 > data.size) return null
        if (data[offset].toInt() and 0xFF != 0x7F || data[offset + 1].toInt() and 0xFF != 0xFF) return null
        var bit = (offset + 2) * 8
        fun read(count: Int): Int {
            var value = 0
            repeat(count) {
                val byte = data.getOrElse(bit / 8) { 0 }.toInt()
                value = (value shl 1) or ((byte shr (7 - bit % 8)) and 1)
                bit++
            }
            return value
        }
        val longHeader = read(1) != 0
        val numWords = read(if (longHeader) 13 else 10)
        read(2) // blocks per frame
        val sampleRate = SAMPLE_RATES.getOrNull(read(4)) ?: return null
        val channels = read(if (longHeader) 6 else 3) + 1 + read(if (longHeader) 2 else 1)
        if (numWords < 1 || channels < 1) return null
        return FrameHeader(numWords * 4, sampleRate, channels)
    }
}

/**
 * One DRA elementary stream from MPEG-TS. PesReader has stripped the PES
 * header (PTS included); the payload is DRA frames (syncword 0x7FFF), one
 * per PES usually, sometimes several packed or one split over PES packets.
 * Frames are cut on their header length and emitted one per sample, so both
 * a vendor hardware decoder and FFmpeg's libdra get whole frames; the first
 * frame of a PES takes its PTS, packed followers step by the frame duration
 * (1024 samples).
 */
@OptIn(UnstableApi::class)
internal class DraElementaryReader(
    private val mimeType: String,
    private val language: String? = null,
) : ElementaryStreamReader {

    private var output: TrackOutput? = null
    private var formatId: String? = null
    private var emittedFormat: Pair<Int, Int>? = null
    private var packetTimeUs = C.TIME_UNSET
    private val packet = ByteArrayOutputStream()
    private val stream = ByteArrayOutputStream()
    private var nextTimeUs = C.TIME_UNSET

    override fun createTracks(extractorOutput: ExtractorOutput, idGenerator: TsPayloadReader.TrackIdGenerator) {
        idGenerator.generateNewId()
        formatId = idGenerator.formatId
        output = extractorOutput.track(idGenerator.trackId, C.TRACK_TYPE_AUDIO)
    }

    override fun seek() {
        packet.reset()
        stream.reset()
        nextTimeUs = C.TIME_UNSET
        packetTimeUs = C.TIME_UNSET
    }

    override fun packetStarted(pesTimeUs: Long, flags: Int) {
        packet.reset()
        packetTimeUs = pesTimeUs
    }

    override fun consume(data: ParsableByteArray) {
        val left = data.bytesLeft()
        if (left <= 0) return
        if (packet.size() > MAX_PACKET_BYTES) {
            data.skipBytes(left)
            return
        }
        val bytes = ByteArray(left)
        data.readBytes(bytes, 0, left)
        packet.write(bytes)
    }

    override fun packetFinished() {
        val data = packet.toByteArray()
        packet.reset()
        if (data.isEmpty()) return
        if (packetTimeUs != C.TIME_UNSET && stream.size() == 0) nextTimeUs = packetTimeUs
        stream.write(data)
        drain(final = false)
    }

    override fun endOfInputReached() {
        packetFinished()
        drain(final = true)
    }

    private fun drain(final: Boolean) {
        var data = stream.toByteArray()
        while (data.isNotEmpty()) {
            // Resync to the frame syncword; anything before it is mid-frame
            // data from before a seek and cannot be decoded.
            val sync = indexOfSync(data)
            if (sync < 0) {
                // Keep a trailing 0x7F: it may be half of a split syncword.
                val keep = if (!final && data.last().toInt() and 0xFF == 0x7F) 1 else 0
                data = data.copyOfRange(data.size - keep, data.size)
                break
            }
            if (sync > 0) data = data.copyOfRange(sync, data.size)
            val header = TvDra.frameHeader(data)
            if (header == null) {
                if (data.size < 6 && !final) break // header split over PES packets
                data = data.copyOfRange(2, data.size) // false sync: skip it and resync
                continue
            }
            if (data.size < header.frameBytes && !final) break // frame split over PES packets
            val frame = data.copyOfRange(0, minOf(header.frameBytes, data.size))
            emit(frame, header)
            data = data.copyOfRange(frame.size, data.size)
        }
        stream.reset()
        stream.write(data)
    }

    private fun indexOfSync(data: ByteArray): Int {
        for (i in 0 until data.size - 1) {
            if (data[i].toInt() and 0xFF == 0x7F && data[i + 1].toInt() and 0xFF == 0xFF) return i
        }
        return -1
    }

    private fun emit(frame: ByteArray, header: TvDra.FrameHeader) {
        val formatKey = header.sampleRate to header.channels
        if (formatKey != emittedFormat) {
            emittedFormat = formatKey
            output?.format(
                Format.Builder()
                    .setId(formatId)
                    .setLabel("DRA")
                    .setContainerMimeType(MimeTypes.VIDEO_MP2T)
                    .setSampleMimeType(mimeType)
                    .setSampleRate(header.sampleRate)
                    .setChannelCount(header.channels)
                    .apply { language?.let { setLanguage(it) } }
                    .build(),
            )
        }
        val track = output ?: return
        track.sampleData(ParsableByteArray(frame), frame.size)
        track.sampleMetadata(nextTimeUs, C.BUFFER_FLAG_KEY_FRAME, frame.size, 0, null)
        if (nextTimeUs != C.TIME_UNSET) {
            nextTimeUs += 1024L * 1_000_000L / header.sampleRate
        }
    }

    private companion object {
        const val MAX_PACKET_BYTES = 4 * 1024 * 1024
    }
}

/** FFmpeg `libdra` software DRA decoder, in the same bridge library as AVS soft decode. */
@OptIn(UnstableApi::class)
internal object TvDraSoft {

    val available: Boolean by lazy {
        runCatching {
            System.loadLibrary("avssoftbridge")
            val probe = nativeCreate()
            if (probe != 0L) nativeDelete(probe)
            probe != 0L
        }.getOrDefault(false)
    }

    @JvmStatic external fun nativeCreate(): Long
    /** Feed one DRA frame (or flush when [data] is null); returns PCM bytes written to [out], 0 when none yet. */
    @JvmStatic external fun nativeDecode(handle: Long, data: ByteArray?, ptsUs: Long, out: ByteBuffer, meta: IntArray): Int
    @JvmStatic external fun nativeReset(handle: Long)
    @JvmStatic external fun nativeDelete(handle: Long)
}

/**
 * DRA software renderer: appended behind the MediaCodec audio renderer and
 * claims only when the box registered no hardware DRA decoder (or the viewer
 * chose "always software"), so the chip decoder always wins when present.
 */
@OptIn(UnstableApi::class)
internal class TvDraSoftRenderer(
    eventHandler: Handler?,
    eventListener: AudioRendererEventListener?,
    audioSink: AudioSink,
    private val claimAll: Boolean = false,
) : DecoderAudioRenderer<TvDraSoftDecoder>(eventHandler, eventListener, audioSink) {

    override fun getName(): String = "TvDraSoftRenderer"

    override fun supportsFormatInternal(format: Format): Int =
        if (TvDraSoft.available && TvDra.isDraMime(format.sampleMimeType) &&
            (claimAll || TvDra.hardwareMime() == null) &&
            format.cryptoType == C.CRYPTO_TYPE_NONE
        ) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE

    override fun supportsMixedMimeTypeAdaptation(): Int = ADAPTIVE_NOT_SEAMLESS

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?): TvDraSoftDecoder =
        TvDraSoftDecoder(format)

    override fun getOutputFormat(decoder: TvDraSoftDecoder): Format =
        Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setChannelCount(decoder.channelCount)
            .setSampleRate(decoder.sampleRate)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .build()
}

@OptIn(UnstableApi::class)
@Suppress("UNCHECKED_CAST")
internal class TvDraSoftDecoder(format: Format) :
    SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, DecoderException>(
        Array(BUFFERS) { DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL) },
        arrayOfNulls<SimpleDecoderOutputBuffer>(BUFFERS) as Array<SimpleDecoderOutputBuffer>,
    ) {

    private var handle: Long = TvDraSoft.nativeCreate()
    private val meta = IntArray(2)
    @Volatile var channelCount: Int = if (format.channelCount > 0) format.channelCount else 2
        private set
    @Volatile var sampleRate: Int = if (format.sampleRate > 0) format.sampleRate else 48_000
        private set

    init {
        setInitialInputBufferSize(64 * 1024)
    }

    override fun getName(): String = "TvDraSoftDecoder"

    override fun createInputBuffer(): DecoderInputBuffer =
        DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun createOutputBuffer(): SimpleDecoderOutputBuffer =
        SimpleDecoderOutputBuffer(this::releaseOutputBuffer)

    override fun createUnexpectedDecodeException(error: Throwable): DecoderException =
        DecoderException("DRA software decoder failed", error)

    override fun decode(
        inputBuffer: DecoderInputBuffer,
        outputBuffer: SimpleDecoderOutputBuffer,
        reset: Boolean,
    ): DecoderException? {
        if (handle == 0L) return DecoderException("FFmpeg libdra decoder unavailable in this build")
        if (reset) TvDraSoft.nativeReset(handle)
        val data = inputBuffer.data
        val bytes = if (inputBuffer.isEndOfStream || data == null || !data.hasRemaining()) {
            null
        } else {
            ByteArray(data.remaining()).also { data.duplicate().get(it) }
        }
        val out = outputBuffer.init(inputBuffer.timeUs, OUTPUT_BYTES)
        val written = TvDraSoft.nativeDecode(handle, bytes, inputBuffer.timeUs, out, meta)
        if (written <= 0) {
            if (inputBuffer.isEndOfStream) outputBuffer.addFlag(C.BUFFER_FLAG_END_OF_STREAM)
            else outputBuffer.shouldBeSkipped = true
            return null
        }
        if (meta[0] > 0) sampleRate = meta[0]
        if (meta[1] > 0) channelCount = meta[1]
        out.position(0)
        out.limit(written)
        return null
    }

    override fun release() {
        super.release()
        if (handle != 0L) {
            TvDraSoft.nativeDelete(handle)
            handle = 0
        }
    }

    private companion object {
        const val BUFFERS = 8
        /** 1024 samples * 8 channels * 2 bytes, with headroom. */
        const val OUTPUT_BYTES = 64 * 1024
    }
}
