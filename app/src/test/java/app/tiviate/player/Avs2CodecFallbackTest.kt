package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Avs2CodecFallbackTest {

    @Test
    fun gateNeedsSwitchFormatAvs2HttpAndNamedDecoder() {
        assertTrue(avs2CodecFallbackAllowed(true, NativeFailure.FORMAT, TvAvs.Kind.AVS2, "http://h/rtp/239.0.0.1:5146", "OMX.MS.AVS2.Decoder"))
        assertFalse(avs2CodecFallbackAllowed(false, NativeFailure.FORMAT, TvAvs.Kind.AVS2, "http://h/x", "OMX.MS.AVS2.Decoder"))
        assertFalse(avs2CodecFallbackAllowed(true, NativeFailure.NETWORK, TvAvs.Kind.AVS2, "http://h/x", "OMX.MS.AVS2.Decoder"))
        assertFalse(avs2CodecFallbackAllowed(true, NativeFailure.SERVER_DIED, TvAvs.Kind.AVS2, "http://h/x", "OMX.MS.AVS2.Decoder"))
        assertFalse(avs2CodecFallbackAllowed(true, NativeFailure.FORMAT, TvAvs.Kind.AVS3, "http://h/x", "OMX.MS.AVS2.Decoder"))
        assertFalse(avs2CodecFallbackAllowed(true, NativeFailure.FORMAT, TvAvs.Kind.AVS2, "rtp://239.0.0.1:5146", "OMX.MS.AVS2.Decoder"))
        assertFalse(avs2CodecFallbackAllowed(true, NativeFailure.FORMAT, TvAvs.Kind.AVS2, "http://h/x", null))
    }

    @Test
    fun ptsConversionIs100Over9() {
        assertEquals(1_000_000L, avs2PtsUs(90_000L))
        assertEquals(40_000L, avs2PtsUs(3_600L))
    }

    private fun packet(pid: Int, pusi: Boolean, payload: ByteArray): ByteArray {
        val out = ByteArray(188) { 0xFF.toByte() }
        out[0] = 0x47
        out[1] = (((if (pusi) 0x40 else 0) or (pid shr 8)) and 0xFF).toByte()
        out[2] = (pid and 0xFF).toByte()
        out[3] = 0x10 // payload only
        payload.copyInto(out, 4)
        return out
    }

    private fun pat(pmtPid: Int): ByteArray {
        val section = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0x00, 0x01, (0xE0 or (pmtPid shr 8)).toByte(), (pmtPid and 0xFF).toByte(),
            0, 0, 0, 0,
        )
        return packet(0, true, byteArrayOf(0) + section)
    }

    private fun pmt(pmtPid: Int, videoPid: Int, streamType: Int): ByteArray {
        val section = byteArrayOf(
            0x02, 0xB0.toByte(), 0x12, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0xE1.toByte(), 0x00, 0xF0.toByte(), 0x00,
            streamType.toByte(), (0xE0 or (videoPid shr 8)).toByte(), (videoPid and 0xFF).toByte(),
            0xF0.toByte(), 0x00,
            0, 0, 0, 0,
        )
        return packet(pmtPid, true, byteArrayOf(0) + section)
    }

    private fun pes(videoPid: Int, pts90k: Long, es: ByteArray): ByteArray {
        val pts = byteArrayOf(
            (0x20 or (((pts90k shr 30).toInt() and 0x07) shl 1) or 1).toByte(),
            (pts90k shr 22).toInt().toByte(),
            ((((pts90k shr 15).toInt() and 0x7F) shl 1) or 1).toByte(),
            (pts90k shr 7).toInt().toByte(),
            (((pts90k.toInt() and 0x7F) shl 1) or 1).toByte(),
        )
        val header = byteArrayOf(0, 0, 1, 0xE0.toByte(), 0, 0, 0x80.toByte(), 0x80.toByte(), 5) + pts
        return packet(videoPid, true, header + es)
    }

    @Test
    fun demuxFindsAvs2PidAndAssemblesPes() {
        val demuxer = Avs2TsDemuxer()
        assertEquals(null, demuxer.feed(pat(0x100)))
        assertEquals(null, demuxer.feed(pmt(0x100, 0x101, 0xD2)))
        assertTrue(demuxer.foundVideo)
        val es = byteArrayOf(0, 0, 1, 0xB0.toByte(), 0x22, 0x66)
        assertEquals(null, demuxer.feed(pes(0x101, 90_000L, es)))
        val completed = demuxer.feed(pes(0x101, 93_600L, es))
        assertEquals(1_000_000L, completed?.ptsUs)
        assertTrue(completed!!.data.copyOf(es.size).contentEquals(es))
        val last = demuxer.flush()
        assertEquals(1_040_000L, last?.ptsUs)
    }

    @Test
    fun demuxIgnoresNonAvs2Video() {
        val demuxer = Avs2TsDemuxer()
        demuxer.feed(pat(0x100))
        demuxer.feed(pmt(0x100, 0x101, 0x1B)) // H.264
        assertFalse(demuxer.foundVideo)
    }
}
