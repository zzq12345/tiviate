package app.tiviate.player

import android.media.MediaCodecList
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.ElementaryStreamReader
import androidx.media3.extractor.ts.TsPayloadReader
import java.io.ByteArrayOutputStream

/**
 * AV3A (AVS3 audio / Audio Vivid) on the TV build.
 *
 * Media3's TS reader does not know the AV3A PMT stream type (0xD5, usually with an
 * "av3a" registration descriptor), so the track used to be dropped before a box whose
 * chip decodes Audio Vivid ever saw it. The TV build recognises it itself, asks the
 * box which MIME type its hardware decoder registered (canonical `audio/av3a`, vendor
 * spellings differ), and hands the PES payload to that decoder unchanged.
 *
 * There is deliberately no software decoder here: no AV3A decoder body is bundled, so
 * on a box with no hardware AV3A decoder the track is emitted under the canonical
 * MIME type and simply has no renderer -- it is not faked, transcoded or silently
 * replaced. A stream that also carries AAC keeps that as the playable alternative.
 *
 * Broadcast Audio Vivid is commonly 10 channels (7.1.2). The format declares those
 * 10 channels so the decoder is configured for the real layout; the downmix to what
 * the TV/AVR can actually play (stereo, 5.1, ...) is done by the box decoder and the
 * Android audio route, not by this app -- compressed AV3A cannot be downmixed here.
 */
@OptIn(UnstableApi::class)
internal object TvAv3a {

    const val STREAM_TYPE = 0xD5
    const val CANONICAL_MIME = "audio/av3a"
    const val SAMPLE_RATE = 48_000
    const val CHANNEL_COUNT = 10

    private val CANDIDATES = listOf(
        CANONICAL_MIME, "audio/x-av3a", "audio/avs3", "audio/x-avs3",
        "audio/audio-vivid", "audio/audiovivid", "audio/vnd.av3a",
    )

    private val KNOWN_AUDIO_MIMES = setOf(
        "audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3", "audio/eac3-joc",
        "audio/vnd.dts", "audio/vnd.dts.hd", "audio/opus", "audio/flac", "audio/vorbis",
        "audio/g711-alaw", "audio/g711-mlaw", "audio/amr-wb", "audio/3gpp", "audio/raw",
    )

    fun isAv3aMime(mimeType: String?): Boolean {
        val mime = mimeType?.lowercase() ?: return false
        return mime.startsWith("audio/") &&
            ("av3a" in mime || "avs3" in mime || "audio-vivid" in mime || "audiovivid" in mime)
    }

    /** PMT registration descriptor (tag 0x05) naming AV3A: "av3a". */
    fun declaredInDescriptors(descriptors: ByteArray?): Boolean {
        if (descriptors == null) return false
        var i = 0
        while (i + 2 <= descriptors.size) {
            val tag = descriptors[i].toInt() and 0xFF
            val length = descriptors[i + 1].toInt() and 0xFF
            if (tag == 0x05 && length >= 4 &&
                descriptors.copyOfRange(i + 2, minOf(i + 6, descriptors.size))
                    .toString(Charsets.US_ASCII) == "av3a"
            ) return true
            i += 2 + length
        }
        return false
    }

    /** ISO 639 language descriptor (tag 0x0A), first language, or null. */
    fun languageInDescriptors(descriptors: ByteArray?): String? {
        if (descriptors == null) return null
        var i = 0
        while (i + 2 <= descriptors.size) {
            val tag = descriptors[i].toInt() and 0xFF
            val length = descriptors[i + 1].toInt() and 0xFF
            if (tag == 0x0A && length >= 3 && i + 5 <= descriptors.size) {
                return descriptors.copyOfRange(i + 2, i + 5).toString(Charsets.US_ASCII)
                    .lowercase().takeIf { it.all { c -> c in 'a'..'z' } }
            }
            i += 2 + length
        }
        return null
    }

    private var probed = false
    private var hardwareMime: String? = null

    /**
     * The MIME type to label AV3A with: the one this box's hardware decoder registered
     * when it has one, otherwise the canonical type (no software decoder is bundled,
     * so the track then has no renderer; see the class note).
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
                    "AV3A: box decoder ${decoders.firstOrNull { it.hardwareAccelerated }?.name ?: decoders.firstOrNull()?.name} ($hardwareMime), 10ch downmix by the box/audio route",
                )
            } else {
                app.tiviate.data.EventLog.note(
                    "Player",
                    "AV3A: no hardware decoder on this box and no software AV3A decoder bundled ($CANONICAL_MIME)",
                )
            }
        }
        return hardwareMime ?: CANONICAL_MIME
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

    /** Which registered MIME type to label AV3A with, given (name, supported types). */
    internal fun chooseMime(hardware: List<Pair<String, List<String>>>): String? {
        val types = hardware.flatMap { it.second }.distinct()
        (CANDIDATES + types.filter { isAv3aMime(it) }).distinct()
            .firstOrNull { it in types }?.let { return it }
        // A decoder whose component name names AV3A/Audio Vivid but registered a
        // spelling we did not guess: use its own audio type.
        // As with DRA: never label AV3A with a well-known other audio type the same
        // component happens to list; only an unrecognised/private spelling counts.
        return hardware.firstOrNull { (name, _) ->
            val n = name.lowercase()
            "av3a" in n || "audiovivid" in n || "audio_vivid" in n
        }?.second?.firstOrNull { it.startsWith("audio/") && it !in KNOWN_AUDIO_MIMES }
    }
}

/**
 * One AV3A elementary stream from MPEG-TS. PesReader has already stripped the PES
 * header (PTS included); what remains is AATF frames. A PES packet usually carries
 * exactly one frame, but a large frame can be split over several PES packets (the
 * continuation carries no frame sync) -- those are joined back into one sample.
 * Frames are recognised by the AATF syncword: 12 one-bits followed by the 4-bit
 * audio_codec_id (0 general high-rate, 1 lossless, 2 general full-rate), i.e. a
 * first byte 0xFF and a second byte 0xF0..0xF2. The payload is never altered: the
 * box decoder gets the frame exactly as broadcast.
 */
@OptIn(UnstableApi::class)
internal class Av3aElementaryReader(
    private val mimeType: String,
    private val language: String? = null,
) : ElementaryStreamReader {

    private var output: TrackOutput? = null
    private var formatId: String? = null
    private var formatEmitted = false
    private var packetTimeUs = C.TIME_UNSET
    private val packet = ByteArrayOutputStream()
    /** The frame being assembled (split over PES packets) and its PTS. */
    private var pending: ByteArrayOutputStream? = null
    private var pendingTimeUs = C.TIME_UNSET
    private var lastTimeUs = C.TIME_UNSET

    override fun createTracks(extractorOutput: ExtractorOutput, idGenerator: TsPayloadReader.TrackIdGenerator) {
        idGenerator.generateNewId()
        formatId = idGenerator.formatId
        output = extractorOutput.track(idGenerator.trackId, C.TRACK_TYPE_AUDIO)
    }

    override fun seek() {
        packet.reset()
        pending = null
        pendingTimeUs = C.TIME_UNSET
        lastTimeUs = C.TIME_UNSET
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
        if (startsFrame(data)) {
            flushPending()
            pending = ByteArrayOutputStream().apply { write(data) }
            pendingTimeUs = when {
                packetTimeUs != C.TIME_UNSET -> packetTimeUs
                lastTimeUs != C.TIME_UNSET -> lastTimeUs + FRAME_DURATION_US
                else -> C.TIME_UNSET
            }
            if (pendingTimeUs != C.TIME_UNSET) lastTimeUs = pendingTimeUs
        } else {
            // Continuation of a frame split over PES packets; with nothing pending
            // it is mid-frame data from before a seek and cannot be decoded.
            pending?.write(data)
        }
        // The frame is held until the next sync (or end of input): emitting it at
        // once would orphan the continuation of a frame split over PES packets.
        // The cost is one audio frame (~21 ms) of latency.
    }

    override fun endOfInputReached() {
        packetFinished()
        flushPending()
    }

    private fun flushPending() {
        val current = pending ?: return
        pending = null
        val sample = current.toByteArray()
        if (sample.isEmpty()) return
        emitFormat()
        val track = output ?: return
        track.sampleData(ParsableByteArray(sample), sample.size)
        track.sampleMetadata(pendingTimeUs, C.BUFFER_FLAG_KEY_FRAME, sample.size, 0, null)
        pendingTimeUs = C.TIME_UNSET
    }

    private fun emitFormat() {
        if (formatEmitted) return
        formatEmitted = true
        output?.format(
            Format.Builder()
                .setId(formatId)
                .setLabel("AV3A / Audio Vivid")
                .setContainerMimeType(MimeTypes.VIDEO_MP2T)
                .setSampleMimeType(mimeType)
                .setSampleRate(TvAv3a.SAMPLE_RATE)
                .setChannelCount(TvAv3a.CHANNEL_COUNT)
                .apply { language?.let { setLanguage(it) } }
                .build(),
        )
    }

    internal companion object {
        /** AATF syncword (12 one-bits) + audio_codec_id 0..2. */
        fun startsFrame(data: ByteArray): Boolean =
            data.size >= 2 && data[0].toInt() and 0xFF == 0xFF &&
                (data[1].toInt() and 0xFF) in 0xF0..0xF2

        /** ~1024 samples at 48 kHz; only for interpolating a missing PTS. */
        const val FRAME_DURATION_US = 21_333L
        const val MAX_PACKET_BYTES = 4 * 1024 * 1024
    }
}
