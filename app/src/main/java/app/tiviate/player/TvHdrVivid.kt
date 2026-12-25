package app.tiviate.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi

/**
 * HDR Vivid (CUVA / T/UWA 005) on the TV build.
 *
 * Android has no HDR Vivid display type or MediaCodec profile: the dynamic metadata rides inside
 * the elementary stream (HEVC/VVC ITU-T T.35 SEI, AVS2/AVS3 extension data) and only the box's
 * hardware decoder plus its display pipeline can act on it. Tiviate's job is therefore to keep
 * those bytes untouched on the way to the chip decoder and the SurfaceView, and to say in the
 * log/stats when a stream carries them. Nothing here tone-maps in software.
 */
@OptIn(UnstableApi::class)
internal object TvHdrVivid {

    // T/UWA 005.2-1: itu_t_t35_country_code 0x26 (China), terminal_provide_code 0x0004,
    // terminal_provide_oriented_code 0x0005 (HDR Vivid v1.0).
    private val T35_SIGNATURE = byteArrayOf(0x26, 0x00, 0x04, 0x00, 0x05)

    // SMPTE ST 2094-40 (HDR10+): itu_t_t35_country_code 0xB5 (US), terminal_provider_code
    // 0x003C, terminal_provider_oriented_code 0x0001, application_identifier 0x04.
    private val HDR10PLUS_SIGNATURE = byteArrayOf(0xB5.toByte(), 0x00, 0x3C, 0x00, 0x01, 0x04)

    /** AVS2/AVS3 hdr_dynamic_metadata_extension: extension_id 0x5, type 0x5, then the T.35 bytes. */
    fun inAvs(data: ByteArray, codes: List<Pair<Int, Int>> = AvsStartCodes.scan(data)): Boolean {
        for ((offset, code) in codes) {
            if (code != AvsStartCodes.EXTENSION) continue
            val start = offset + 4
            if (start < data.size && data[start].toInt() and 0xFF == 0x55 &&
                data.startsWith(T35_SIGNATURE, start + 1)
            ) return true
        }
        return false
    }

    /**
     * HEVC prefix/suffix SEI (NAL types 39/40) in an Annex-B sample: a user_data_registered_itu_t_t35
     * message (payload type 4) carrying the CUVA signature. Emulation-prevention bytes are removed
     * before parsing, as the decoder sees the RBSP.
     */
    fun inHevc(data: ByteArray): Boolean = inHevcSei(data, T35_SIGNATURE)

    /** HDR10+ dynamic metadata (ST 2094-40 SEI) in an Annex-B HEVC sample. */
    fun hdr10PlusInHevc(data: ByteArray): Boolean = inHevcSei(data, HDR10PLUS_SIGNATURE)

    private fun inHevcSei(data: ByteArray, signature: ByteArray): Boolean {
        var i = 0
        while (i + 4 < data.size) {
            val startCode = when {
                data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1 -> 3
                i + 4 < data.size && data[i].toInt() == 0 && data[i + 1].toInt() == 0 &&
                    data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1 -> 4
                else -> 0
            }
            if (startCode == 0) {
                i++
                continue
            }
            val nalStart = i + startCode
            val nalType = (data[nalStart].toInt() shr 1) and 0x3F
            var nalEnd = data.size
            var j = nalStart + 2
            while (j + 3 <= data.size) {
                if (data[j].toInt() == 0 && data[j + 1].toInt() == 0 &&
                    (data[j + 2].toInt() == 1 || (j + 3 < data.size && data[j + 2].toInt() == 0 && data[j + 3].toInt() == 1))
                ) {
                    nalEnd = j
                    break
                }
                j++
            }
            if ((nalType == 39 || nalType == 40) && seiHasSignature(data, nalStart + 2, nalEnd, signature)) return true
            i = nalEnd
        }
        return false
    }

    private fun seiHasSignature(data: ByteArray, from: Int, until: Int, signature: ByteArray): Boolean {
        val rbsp = unescape(data, from, until)
        var i = 0
        while (i < rbsp.size) {
            var payloadType = 0
            while (i < rbsp.size && rbsp[i].toInt() and 0xFF == 0xFF) {
                payloadType += 255
                i++
            }
            if (i >= rbsp.size) return false
            payloadType += rbsp[i++].toInt() and 0xFF
            var payloadSize = 0
            while (i < rbsp.size && rbsp[i].toInt() and 0xFF == 0xFF) {
                payloadSize += 255
                i++
            }
            if (i >= rbsp.size) return false
            payloadSize += rbsp[i++].toInt() and 0xFF
            if (payloadType == 4 && rbsp.startsWith(signature, i)) return true
            // A run of 0xFF size bytes in a large sample could overflow Int here and
            // wrap the walk back into the buffer; a payload past the end ends the walk.
            if (payloadSize > rbsp.size - i) return false
            i += payloadSize
        }
        return false
    }

    private fun unescape(data: ByteArray, from: Int, until: Int): ByteArray {
        val out = ByteArray(until - from)
        var read = from
        var written = 0
        var zeros = 0
        while (read < until) {
            val byte = data[read++]
            if (zeros >= 2 && byte.toInt() == 3) {
                zeros = 0
                continue
            }
            out[written++] = byte
            zeros = if (byte.toInt() == 0) zeros + 1 else 0
        }
        return out.copyOf(written)
    }

    /** MPEG-TS PMT registration descriptor (tag 0x05) naming HDR Vivid: "cuvv". */
    fun inTsDescriptors(descriptors: ByteArray?): Boolean {
        if (descriptors == null) return false
        var i = 0
        while (i + 2 <= descriptors.size) {
            val tag = descriptors[i].toInt() and 0xFF
            val length = descriptors[i + 1].toInt() and 0xFF
            if (tag == 0x05 && length >= 4 && descriptors.startsWith("cuvv".toByteArray(Charsets.US_ASCII), i + 2)) return true
            i += 2 + length
        }
        return false
    }

    /**
     * The colour description an HDR Vivid track is handed to the decoder with when the stream's own
     * format says nothing: BT.2020 primaries/matrix, PQ transfer, limited range (the GY/T 358 /
     * T/UWA 005 base signal). An HLG-base Vivid stream that declares HLG keeps its own description;
     * this is only the fallback for formats that arrive with none (the AVS reader).
     */
    val vividColorInfo: ColorInfo = ColorInfo.Builder()
        .setColorSpace(C.COLOR_SPACE_BT2020)
        .setColorTransfer(C.COLOR_TRANSFER_ST2084)
        .setColorRange(C.COLOR_RANGE_LIMITED)
        .build()

    /** "HDR Vivid" for a format that carries it, else the HDR kind [TvHdr] names (DV/HDR10+/HDR10/HLG). */
    fun hdrLabel(format: Format?): String? = TvHdr.hdrLabel(format)

    private fun ByteArray.startsWith(prefix: ByteArray, offset: Int): Boolean {
        if (offset < 0 || offset + prefix.size > size) return false
        for (i in prefix.indices) if (this[offset + i] != prefix[i]) return false
        return true
    }
}
