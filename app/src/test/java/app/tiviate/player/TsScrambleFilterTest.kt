package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The unplayable 4K sample: clear AVS2 + clear AC-3 + a scrambled AV3A
 * track. The filter drops the scrambled packets and removes that stream
 * from the PMT, leaving an ordinary clear TS for the system player.
 */
class TsScrambleFilterTest {

    private fun packet(pid: Int, payload: ByteArray, scrambled: Boolean = false, start: Boolean = false): ByteArray {
        val out = ByteArray(TS_PACKET) { 0xFF.toByte() }
        out[0] = 0x47
        out[1] = (((pid shr 8) and 0x1F) or if (start) 0x40 else 0).toByte()
        out[2] = (pid and 0xFF).toByte()
        out[3] = (0x10 or if (scrambled) 0x80 else 0).toByte()
        payload.copyInto(out, 4, 0, minOf(payload.size, TS_PACKET - 4))
        return out
    }

    private fun sectionPacket(pid: Int, section: ByteArray): ByteArray =
        packet(pid, byteArrayOf(0) + section, start = true)

    private fun withCrc(section: ByteArray): ByteArray {
        val crc = mpegCrc32(section, 0, section.size)
        return section + byteArrayOf(
            (crc shr 24).toByte(), (crc shr 16).toByte(), (crc shr 8).toByte(), crc.toByte(),
        )
    }

    /** PAT naming PMT PID 0x1020, as in the sample. */
    private fun pat(): ByteArray {
        val body = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC7.toByte(), 0x00, 0x00,
            0x00, 0x01, 0xF0.toByte(), 0x20,
        )
        return sectionPacket(0, withCrc(body))
    }

    /** PMT: AVS2 0x1022, AC-3 0x1023, AV3A 0x01F7 (the sample's shape). */
    private fun pmt(): ByteArray {
        val entries = byteArrayOf(
            0xD2.toByte(), 0xF0.toByte(), 0x22, 0xF0.toByte(), 0x06,
            0x40, 0x04, 0x22, 0x56, 0x19, 0x20,
            0x06, 0xF0.toByte(), 0x23, 0xF0.toByte(), 0x00,
            0xD5.toByte(), 0xE1.toByte(), 0xF7.toByte(), 0xF0.toByte(), 0x06,
            0x05, 0x04, 'a'.code.toByte(), 'v'.code.toByte(), '3'.code.toByte(), 'a'.code.toByte(),
        )
        val sectionLength = 9 + entries.size + 4
        val head = byteArrayOf(
            0x02, (0xB0 or (sectionLength shr 8)).toByte(), (sectionLength and 0xFF).toByte(),
            0x02, 0x09, 0xC7.toByte(), 0x00, 0x00,
            0xF0.toByte(), 0x22, 0xF0.toByte(), 0x00,
        )
        return sectionPacket(0x1020, withCrc(head + entries))
    }

    @Test
    fun scrambledPacketsAreDroppedAndPmtLosesThatStream() {
        val video = packet(0x1022, byteArrayOf(0, 0, 1, 0xB0.toByte()), start = true)
        val scrambledAudio = packet(0x01F7, ByteArray(100) { 0x5A }, scrambled = true, start = true)
        val clearAudio = packet(0x1023, byteArrayOf(0, 0, 1, 0xBD.toByte()), start = true)
        val filter = TsScrambleFilter()
        val out = filter.process(pat() + scrambledAudio + pmt() + video + clearAudio)
        assertEquals(1L, filter.droppedPackets)
        assertEquals(4 * TS_PACKET, out.size)
        val pids = (0 until out.size step TS_PACKET).map { tsPacketPid(out, it) }
        assertEquals(listOf(0, 0x1020, 0x1022, 0x1023), pids)
        // The rewritten PMT no longer names the AV3A PID and its CRC checks.
        val pmtOut = out.copyOfRange(TS_PACKET, 2 * TS_PACKET)
        assertFalse(pmtOut.toList().windowed(2).any { it[0] == 0xE1.toByte() && it[1] == 0xF7.toByte() })
        val section = pmtOut.copyOfRange(5, TS_PACKET)
        val length = 3 + (((section[1].toInt() and 0x0F) shl 8) or (section[2].toInt() and 0xFF))
        assertEquals(0, mpegCrc32(section, 0, length))
    }

    @Test
    fun clearStreamPassesByteForByte() {
        val input = pat() + pmt() +
            packet(0x1022, ByteArray(50) { 1 }, start = true) +
            packet(0x1023, ByteArray(50) { 2 }, start = true)
        val filter = TsScrambleFilter()
        // Split mid-packet: chunking must not change the output.
        val out = filter.process(input.copyOfRange(0, 300)) +
            filter.process(input.copyOfRange(300, input.size))
        assertTrue(input.contentEquals(out))
        assertEquals(0L, filter.droppedPackets)
    }

    @Test
    fun scrambledDetectionReadsTheHeaderBits() {
        assertTrue(tsPacketScrambled(packet(0x01F7, ByteArray(10), scrambled = true)))
        assertFalse(tsPacketScrambled(packet(0x1022, ByteArray(10))))
    }
}
