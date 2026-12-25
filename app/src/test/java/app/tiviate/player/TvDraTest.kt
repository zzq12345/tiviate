package app.tiviate.player

import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.TsPayloadReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TV build: DRA audio in MPEG-TS, hardware first, FFmpeg libdra behind it. */
@RunWith(RobolectricTestRunner::class)
class TvDraTest {

    @Test
    fun pmtDescriptorsNameDra() {
        val registration = byteArrayOf(0x05, 0x04) + "DRA1".toByteArray(Charsets.US_ASCII)
        assertTrue(TvDra.declaredInPmt(0x06, registration))
        assertTrue(TvDra.declaredInPmt(0x14, registration))
        // DRA audio descriptor (0xA0) on private data.
        assertTrue(TvDra.declaredInPmt(0x06, byteArrayOf(0xA0.toByte(), 0x02, 0x12, 0x34)))
        assertTrue(!TvDra.declaredInPmt(0x06, byteArrayOf(0x05, 0x04) + "av3a".toByteArray(Charsets.US_ASCII)))
        assertTrue(!TvDra.declaredInPmt(0x0F, null))
        assertEquals("audio/vnd.dra", TvDra.CANONICAL_MIME)
        assertTrue(TvDra.isDraMime("audio/dra"))
        assertTrue(!TvDra.isDraMime("audio/mp4a-latm"))
    }

    @Test
    fun hardwareMimeSpellingsAreChosen() {
        assertEquals("audio/vnd.dra", TvDra.chooseMime(listOf("OMX.vendor.dra.decoder" to listOf("audio/vnd.dra"))))
        assertEquals("audio/dra", TvDra.chooseMime(listOf("c2.vendor.decoder" to listOf("audio/dra"))))
        assertEquals("audio/vnd.vendor.x", TvDra.chooseMime(listOf("OMX.vendor.dra.decoder" to listOf("audio/vnd.vendor.x"))))
        // A DRA-named component listing only a well-known other type must not mislabel DRA as AAC.
        assertEquals(null, TvDra.chooseMime(listOf("OMX.vendor.dra.decoder" to listOf("audio/mp4a-latm"))))
        assertEquals(null, TvDra.chooseMime(emptyList()))
    }

    @Test
    fun frameHeaderParses() {
        // Short header: 25 words = 100 bytes, 48 kHz (index 8), 5.1 (5 normal + 1 LFE).
        val header = TvDra.frameHeader(frame(words = 25, sampleRateIndex = 8, normal = 5, lfe = 1))
        assertEquals(100, header?.frameBytes)
        assertEquals(48_000, header?.sampleRate)
        assertEquals(6, header?.channels)
        assertEquals(null, TvDra.frameHeader(byteArrayOf(0x00, 0x01, 0x02)))
    }

    @Test
    fun pesFramesAreCutAndLabelled() {
        val output = Output()
        val reader = DraElementaryReader("audio/vnd.dra", "zho")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        val first = frame(words = 4, sampleRateIndex = 8, normal = 2, lfe = 0, fill = 0x11)
        val second = frame(words = 4, sampleRateIndex = 8, normal = 2, lfe = 0, fill = 0x22)
        // Two frames packed in one PES, then one split over two PES packets.
        packet(1_000_000, first + second)
        packet(1_042_666, first.copyOfRange(0, 6))
        packet(-9223372036854775807L, first.copyOfRange(6, first.size))
        reader.endOfInputReached()

        assertEquals(1, output.formats.size)
        assertEquals("audio/vnd.dra", output.formats.single().sampleMimeType)
        assertEquals(48_000, output.formats.single().sampleRate)
        assertEquals(2, output.formats.single().channelCount)
        assertEquals(3, output.samples.size)
        assertEquals(1_000_000L, output.samples[0].first)
        assertEquals(1_000_000L + 1024L * 1_000_000L / 48_000L, output.samples[1].first)
        assertTrue(output.sampleBytes.all { it.size == 16 })
    }

    /** DRA frame: syncword + short header + filler to [words] * 4 bytes. */
    private fun frame(words: Int, sampleRateIndex: Int, normal: Int, lfe: Int, fill: Int = 0x55): ByteArray {
        var bits = 0L
        var count = 0
        fun put(value: Int, width: Int) {
            bits = (bits shl width) or value.toLong()
            count += width
        }
        put(0, 1) // short header
        put(words, 10)
        put(0, 2) // blocks per frame
        put(sampleRateIndex, 4)
        put(normal - 1, 3)
        put(lfe, 1)
        put(0, 1) // aux data
        val header = ByteArray(6)
        header[0] = 0x7F
        header[1] = 0xFF.toByte()
        val shifted = bits shl (32 - count)
        for (i in 0 until 4) header[2 + i] = (shifted shr (24 - 8 * i)).toByte()
        return header + ByteArray(words * 4 - 6) { fill.toByte() }
    }

    private class Output : ExtractorOutput {
        val formats = mutableListOf<Format>()
        val samples = mutableListOf<Pair<Long, Int>>()
        val sampleBytes = mutableListOf<ByteArray>()

        override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput {
            private var pending: ByteArray? = null
            override fun format(format: Format) { formats += format }
            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                val bytes = ByteArray(length)
                data.readBytes(bytes, 0, length)
                pending = bytes
            }
            override fun sampleData(input: androidx.media3.common.DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int = length
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                samples += timeUs to flags
                sampleBytes += pending ?: ByteArray(0)
                pending = null
            }
        }

        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) = Unit
    }
}
