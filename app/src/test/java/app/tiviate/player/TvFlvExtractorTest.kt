package app.tiviate.player

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TV build FLV: HEVC/AV1/AVS and Enhanced RTMP tags Media3's extractor leaves out. */
@RunWith(RobolectricTestRunner::class)
class TvFlvExtractorTest {

    @Test
    fun legacyHevcWithAacAndAHeaderThatDeclaresNeither() {
        val bytes = flv(flags = 0) {
            tag(18, metadata(width = 1920, height = 1080), 0)
            tag(8, byteArrayOf(0xAF.toByte(), 0, 0x12, 0x10), 1_000) // AAC LC 44.1 kHz stereo setup
            tag(9, byteArrayOf(0x1C, 0, 1, 1, 1, 0), 1_000) // HEVC (CodecID 12) sequence header
            // Keyframe, composition +40 ms, one length-prefixed NAL unit.
            tag(9, byteArrayOf(0x1C, 1, 0, 0, 40, 0, 0, 0, 3, 0x26, 0x01, 0xAA.toByte()), 1_000)
            tag(8, byteArrayOf(0xAF.toByte(), 1, 0x21, 0x10, 0x04), 1_023)
        }
        val output = read(bytes)
        assertEquals(listOf(MimeTypes.VIDEO_H265), output.videoFormats.map { it.sampleMimeType })
        assertEquals(1920, output.videoFormats.single().width)
        assertEquals(listOf(MimeTypes.AUDIO_AAC), output.audioFormats.map { it.sampleMimeType })
        val video = output.samples.single { it.type == C.TRACK_TYPE_VIDEO }
        assertEquals(40_000L, video.timeUs)
        assertTrue(video.flags and C.BUFFER_FLAG_KEY_FRAME != 0)
        assertTrue(video.bytes.copyOfRange(0, 4).contentEquals(byteArrayOf(0, 0, 0, 1))) // Annex B now
    }

    @Test
    fun configTagsAtZeroAndPicturesStampedWithTheStreamsAgeRebaseOnTheFirstSample() {
        // Fengshows live FLV as probed: script/AAC-config/AVC-config tags stamped 0, then
        // pictures stamped 140,063,367 ms. Rebasing on the config tags put samples 38 hours
        // ahead and nothing played.
        val age = 140_063_367
        val bytes = flv(flags = 5) {
            tag(18, metadata(width = 1280, height = 720), 0)
            tag(8, byteArrayOf(0xAF.toByte(), 0, 0x11, 0x90.toByte()), 0) // AAC LC 48 kHz setup
            tag(9, byteArrayOf(0x1C, 0, 1, 1, 1, 0), 0) // HEVC sequence header
            tag(9, byteArrayOf(0x1C, 1, 0, 0, 0, 0, 0, 0, 3, 0x26, 0x01, 0xAA.toByte()), age)
            tag(8, byteArrayOf(0xAF.toByte(), 1, 0x21, 0x10, 0x04), age + 17)
            tag(9, byteArrayOf(0x2C, 1, 0, 0, 0, 0, 0, 0, 3, 0x02, 0x01, 0xBB.toByte()), age + 40)
        }
        val output = read(bytes)
        assertEquals(
            listOf(0L, 17_000L, 40_000L),
            output.samples.map { it.timeUs },
        )
    }

    @Test
    fun enhancedHvc1AndAv01AreNamed() {
        val hevc = flv(flags = 5) {
            tag(18, metadata(1280, 720), 0)
            tag(9, byteArrayOf(0x90.toByte()) + "hvc1".toByteArray() + byteArrayOf(1, 1, 1), 0)
            tag(9, byteArrayOf(0x91.toByte()) + "hvc1".toByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 2, 0x26, 0x01), 0)
        }
        assertEquals(listOf(MimeTypes.VIDEO_H265), read(hevc).videoFormats.map { it.sampleMimeType })

        val av1 = flv(flags = 5) {
            tag(18, metadata(1280, 720), 0)
            tag(9, byteArrayOf(0x90.toByte()) + "av01".toByteArray() + byteArrayOf(0x81.toByte(), 0, 0, 0), 0)
            tag(9, byteArrayOf(0x91.toByte()) + "av01".toByteArray() + byteArrayOf(0x12, 0x00), 0)
        }
        val output = read(av1)
        assertEquals(listOf(MimeTypes.VIDEO_AV1), output.videoFormats.map { it.sampleMimeType })
        assertEquals(1, output.samples.count { it.type == C.TRACK_TYPE_VIDEO })
    }

    @Test
    fun codec14WithAvsStartCodesIsAvs2ForTheBoxDecoder() {
        val bytes = flv(flags = 1) {
            tag(9, byteArrayOf(0x1E, 1) + TvAvsTest.sequenceHeader(1920, 1080, 6, kind = TvAvs.Kind.AVS2) +
                byteArrayOf(0, 0, 1, 0xB3.toByte(), 0x11, 0x22), 0)
        }
        val output = read(bytes) { kind -> "video/" + kind.name.lowercase() }
        assertEquals(listOf("video/avs2"), output.videoFormats.map { it.sampleMimeType })
        assertEquals(1920, output.videoFormats.single().width)
        assertTrue(output.samples.single().flags and C.BUFFER_FLAG_KEY_FRAME != 0)
    }

    @Test
    fun enhancedAvs3FourCcIsNamed() {
        val bytes = flv(flags = 1) {
            tag(9, byteArrayOf(0x91.toByte()) + "avs3".toByteArray() +
                TvAvsTest.sequenceHeader(3840, 2160, 8, kind = TvAvs.Kind.AVS3) + byteArrayOf(0, 0, 1, 0xB3.toByte(), 0x11), 0)
        }
        val output = read(bytes) { kind -> "video/" + kind.name.lowercase() }
        assertEquals(listOf("video/avs3"), output.videoFormats.map { it.sampleMimeType })
        assertEquals(3840, output.videoFormats.single().width)
    }

    @Test
    fun seekBackToStartEndsTracksAgain() {
        val bytes = flv(flags = 5) {
            tag(18, metadata(1280, 720), 0)
            tag(9, byteArrayOf(0x90.toByte()) + "hvc1".toByteArray() + byteArrayOf(1, 1, 1), 0)
            tag(9, byteArrayOf(0x91.toByte()) + "hvc1".toByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 2, 0x26, 0x01), 0)
        }
        val extractor = TvFlvExtractor { null }
        val output = Output()
        extractor.init(output)
        run(extractor, bytes)
        val firstEnd = output.endTracksCount
        assertTrue(firstEnd > 0)
        extractor.seek(0, 0)
        run(extractor, bytes)
        assertTrue(output.endTracksCount > firstEnd)
    }

    private fun read(bytes: ByteArray, avsMime: (TvAvs.Kind) -> String? = { null }): Output {
        val extractor = TvFlvExtractor(avsMime)
        val output = Output()
        extractor.init(output)
        run(extractor, bytes)
        return output
    }

    private fun run(extractor: TvFlvExtractor, bytes: ByteArray) {
        var at = 0
        val reader = DataReader { buffer, offset, length ->
            if (at >= bytes.size) C.RESULT_END_OF_INPUT
            else minOf(length, bytes.size - at).also { n -> System.arraycopy(bytes, at, buffer, offset, n); at += n }
        }
        val input = DefaultExtractorInput(reader, 0, C.LENGTH_UNSET.toLong())
        val holder = PositionHolder()
        @Suppress("ControlFlowWithEmptyBody")
        while (extractor.read(input, holder) == Extractor.RESULT_CONTINUE) {}
    }

    private class TagWriter(private val out: ByteArrayOutputStream) {
        fun tag(type: Int, data: ByteArray, ms: Int) {
            val size = data.size
            out.write(
                byteArrayOf(
                    type.toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte(),
                    (ms shr 16).toByte(), (ms shr 8).toByte(), ms.toByte(), (ms shr 24).toByte(), 0, 0, 0,
                ),
            )
            out.write(data)
            val total = 11 + size
            out.write(byteArrayOf((total shr 24).toByte(), (total shr 16).toByte(), (total shr 8).toByte(), total.toByte()))
        }
    }

    private fun flv(flags: Int, tags: TagWriter.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('F'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte(), 1, flags.toByte(), 0, 0, 0, 9))
        out.write(byteArrayOf(0, 0, 0, 0))
        TagWriter(out).tags()
        return out.toByteArray()
    }

    /** AMF0 onMetaData with width/height numbers. */
    private fun metadata(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun string(value: String) {
            out.write(byteArrayOf((value.length shr 8).toByte(), value.length.toByte()))
            out.write(value.toByteArray(Charsets.US_ASCII))
        }
        fun number(key: String, value: Double) {
            string(key)
            out.write(0)
            val bits = value.toBits()
            for (i in 7 downTo 0) out.write((bits shr (8 * i)).toInt())
        }
        out.write(2)
        string("onMetaData")
        out.write(8)
        out.write(byteArrayOf(0, 0, 0, 2))
        number("width", width.toDouble())
        number("height", height.toDouble())
        out.write(byteArrayOf(0, 0, 9))
        return out.toByteArray()
    }

    private class Output : ExtractorOutput {
        data class Sample(val type: Int, val timeUs: Long, val flags: Int, val bytes: ByteArray)

        val videoFormats = mutableListOf<Format>()
        val audioFormats = mutableListOf<Format>()
        val samples = mutableListOf<Sample>()
        var endTracksCount = 0

        override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput {
            private var pending = ByteArray(0)
            override fun format(format: Format) {
                if (type == C.TRACK_TYPE_VIDEO) videoFormats += format else audioFormats += format
            }
            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
                input.read(ByteArray(length), 0, length)
            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                pending = ByteArray(length).also { data.readBytes(it, 0, length) }
            }
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                samples += Sample(type, timeUs, flags, pending)
            }
        }
        override fun endTracks() { endTracksCount++ }
        override fun seekMap(seekMap: SeekMap) {}
    }
}
