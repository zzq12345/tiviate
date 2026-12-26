package app.tiviate.player

import androidx.media3.common.C
import androidx.media3.common.DataReader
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

/** TV build: AV3A / Audio Vivid in MPEG-TS, recognised for the box's hardware decoder. */
@RunWith(RobolectricTestRunner::class)
class TvAv3aTest {

    @Test
    fun streamTypeAndDescriptorsNameAv3a() {
        assertEquals(0xD5, TvAv3a.STREAM_TYPE)
        assertEquals("audio/av3a", TvAv3a.CANONICAL_MIME)
        val registration = byteArrayOf(0x05, 0x04) + "av3a".toByteArray(Charsets.US_ASCII)
        assertTrue(TvAv3a.declaredInDescriptors(registration))
        assertTrue(!TvAv3a.declaredInDescriptors(byteArrayOf(0x05, 0x04) + "cuvv".toByteArray(Charsets.US_ASCII)))
        val language = byteArrayOf(0x0A, 0x04) + "zho".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        assertEquals("zho", TvAv3a.languageInDescriptors(language))
    }

    @Test
    fun hardwareMimeSpellingsAreChosen() {
        assertEquals("audio/av3a", TvAv3a.chooseMime(listOf("OMX.vendor.av3a.decoder" to listOf("audio/av3a"))))
        assertEquals("audio/x-av3a", TvAv3a.chooseMime(listOf("c2.vendor.decoder" to listOf("audio/x-av3a"))))
        assertEquals("audio/vnd.vendor.vivid", TvAv3a.chooseMime(listOf("OMX.vendor.audiovivid.decoder" to listOf("audio/vnd.vendor.vivid"))))
        assertEquals(null, TvAv3a.chooseMime(listOf("OMX.vendor.av3a.decoder" to listOf("audio/mp4a-latm"))))
        // No hardware decoder: no software AV3A body is bundled, so nothing is claimed.
        assertEquals(null, TvAv3a.chooseMime(emptyList()))
        assertTrue(TvAv3a.isAv3aMime("audio/av3a"))
        assertTrue(!TvAv3a.isAv3aMime("audio/mp4a-latm"))
    }

    @Test
    fun pesFramesAreReassembledAndLabelled() {
        val output = Output()
        val reader = Av3aElementaryReader("audio/av3a", "zho")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        // Mid-frame data before any sync (after a seek) is dropped.
        packet(0, byteArrayOf(0x11, 0x22))
        // One frame split over two PES packets: joined, emitted at the next sync.
        packet(1_000_000, frame(0x33))
        packet(C.TIME_UNSET, byteArrayOf(0x44, 0x55))
        packet(1_021_333, frame(0x66))
        reader.endOfInputReached()

        assertEquals(1, output.formats.size)
        val format = output.formats.single()
        assertEquals("audio/av3a", format.sampleMimeType)
        assertEquals(48_000, format.sampleRate)
        assertEquals(10, format.channelCount)
        assertEquals("zho", format.language)
        assertEquals(2, output.samples.size)
        assertEquals(1_000_000L, output.samples[0].first)
        assertTrue(output.sampleBytes[0].takeLast(2).toByteArray().contentEquals(byteArrayOf(0x44, 0x55)))
        assertEquals(1_021_333L, output.samples[1].first)
    }

    /** AATF syncword (12 one-bits) + audio_codec_id 0, then payload. */
    private fun frame(payload: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xF0.toByte(), payload.toByte(), 0x77)

    private class Output : ExtractorOutput {
        val formats = mutableListOf<Format>()
        val samples = mutableListOf<Pair<Long, Int>>()
        val sampleBytes = mutableListOf<ByteArray>()
        override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput {
            override fun format(format: Format) { formats += format }
            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
                input.read(ByteArray(length), 0, length)
            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                val bytes = ByteArray(length)
                data.readBytes(bytes, 0, length)
                sampleBytes += bytes
            }
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                samples += timeUs to flags
            }
        }
        override fun endTracks() {}
        override fun seekMap(seekMap: SeekMap) {}
    }
}
