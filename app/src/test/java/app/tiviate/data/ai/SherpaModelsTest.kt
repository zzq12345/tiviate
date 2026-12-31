package app.tiviate.data.ai

import app.tiviate.data.AppSettings
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Local (sherpa-onnx) live subtitles: the pure pieces that don't need a TV or a model download. */
class SherpaModelsTest {

    @Test
    fun onDeviceIsTheOnlySourceAndZhEnTheDefaultPack() {
        val settings = AppSettings()
        // The cloud source (which depended on the AI assistant) is gone: LOCAL is the only
        // entry, so a stored "CLOUD" falls back to it in Settings read().
        assertEquals(listOf(LiveSubtitleSource.LOCAL), LiveSubtitleSource.entries)
        assertEquals(LiveSubtitleSource.LOCAL, settings.aiLiveSubtitleSource)
        assertEquals("zh-en", settings.aiLiveSubtitlePack)
        assertFalse(settings.aiLiveSubtitles)
        assertEquals(TranslationBackend.LOCAL_OFFLINE, settings.aiTranslationBackend)
    }

    @Test
    fun packsResolveByCodeWithZhEnFallback() {
        assertEquals(SherpaLanguagePack.ZH_EN, SherpaLanguagePack.fromCode(null))
        assertEquals(SherpaLanguagePack.ZH_EN, SherpaLanguagePack.fromCode(""))
        assertEquals(SherpaLanguagePack.ZH_EN, SherpaLanguagePack.fromCode("xx"))
        assertEquals(SherpaLanguagePack.YUE, SherpaLanguagePack.fromCode("yue"))
        assertEquals(SherpaLanguagePack.KO, SherpaLanguagePack.fromCode(" KO "))
        assertEquals(
            listOf("zh-en", "zh", "yue", "en", "fr", "es", "ja", "de", "ko"),
            SherpaLanguagePack.entries.map { it.code },
        )
    }

    @Test
    fun downloadUrlIsTheUpstreamReleaseAsset() {
        assertEquals(
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" +
                "sherpa-onnx-streaming-zipformer-small-bilingual-zh-en-2023-02-16.tar.bz2",
            SherpaLanguagePack.ZH_EN.downloadUrl(),
        )
    }

    @Test
    fun paraformerPackNeedsNoJoiner() {
        assertEquals(
            listOf(SherpaSlot.ENCODER, SherpaSlot.DECODER, SherpaSlot.TOKENS),
            sherpaRequiredSlots(SherpaLanguagePack.YUE),
        )
        assertEquals(SherpaSlot.entries, sherpaRequiredSlots(SherpaLanguagePack.ZH_EN))
    }

    @Test
    fun modelDirIsFilesDirAsrModelId() {
        val filesDir = File("/data/files")
        assertEquals(
            File("/data/files/asr/sherpa-onnx-streaming-paraformer-trilingual-zh-cantonese-en"),
            sherpaModelDir(filesDir, SherpaLanguagePack.YUE),
        )
    }

    @Test
    fun archiveMembersMapToSlotsAndInt8Wins() {
        assertEquals(SherpaSlot.ENCODER, sherpaSlotOf("encoder-epoch-99-avg-1.int8.onnx"))
        assertEquals(SherpaSlot.DECODER, sherpaSlotOf("decoder-epoch-99-avg-1.onnx"))
        assertEquals(SherpaSlot.JOINER, sherpaSlotOf("joiner.onnx"))
        assertEquals(SherpaSlot.TOKENS, sherpaSlotOf("tokens.txt"))
        assertEquals(null, sherpaSlotOf("test_wavs/0.wav"))
        assertEquals(null, sherpaSlotOf("README.md"))
        val int8 = sherpaRankOf(SherpaSlot.ENCODER, "m/encoder-epoch-99-avg-1.int8.onnx", "encoder-epoch-99-avg-1.int8.onnx")
        val fp32 = sherpaRankOf(SherpaSlot.ENCODER, "m/encoder-epoch-99-avg-1.onnx", "encoder-epoch-99-avg-1.onnx")
        assertTrue(int8 > fp32)
        // A nested tokens.txt never beats the pack's own.
        assertTrue(
            sherpaRankOf(SherpaSlot.TOKENS, "m/tokens.txt", "tokens.txt") >
                sherpaRankOf(SherpaSlot.TOKENS, "m/test_wavs/tokens.txt", "tokens.txt"),
        )
    }

    @Test
    fun installedNeedsMarkerAndEveryRequiredFile() {
        val dir = Files.createTempDirectory("sherpa-test").toFile()
        try {
            val pack = SherpaLanguagePack.YUE // paraformer: no joiner needed
            assertFalse(sherpaIsInstalled(dir, pack))
            listOf("encoder.onnx", "decoder.onnx", "tokens.txt").forEach { File(dir, it).writeBytes(byteArrayOf(1)) }
            assertFalse("no marker yet", sherpaIsInstalled(dir, pack))
            File(dir, SHERPA_MARKER_FILE).writeText(pack.modelId)
            assertTrue(sherpaIsInstalled(dir, pack))
            // A transducer pack in the same directory still wants its joiner.
            assertFalse(sherpaIsInstalled(dir, SherpaLanguagePack.ZH_EN))
            File(dir, "joiner-epoch-99-avg-1.int8.onnx").writeBytes(byteArrayOf(1))
            assertTrue("legacy joiner name counts", sherpaIsInstalled(dir, SherpaLanguagePack.ZH_EN))
            // An empty file is not a model.
            File(dir, "encoder.onnx").writeBytes(ByteArray(0))
            assertFalse(sherpaIsInstalled(dir, pack))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun segmentHelpersJoinHoldFragmentsAndTailPartials() {
        assertEquals("hello world", LiveCaptions.joinSegments("hello", "world"))
        assertEquals("hello", LiveCaptions.joinSegments("hello", ""))
        assertEquals("world", LiveCaptions.joinSegments("", "world"))
        assertTrue(LiveCaptions.isFragment("copy that"))
        assertTrue(LiveCaptions.isFragment("this is a longer recognised sentence"))
        assertFalse(LiveCaptions.isFragment("this is a longer recognised sentence."))
        // Spaceless Japanese: segments join with no forced space, and a short complete
        // sentence is not held back as a fragment just for having no spaces.
        assertEquals("今日は良い天気です", LiveCaptions.joinSegments("今日は", "良い天気です"))
        assertEquals("hello世界", LiveCaptions.joinSegments("hello", "世界"))
        assertTrue(LiveCaptions.isFragment("今日は良い天気です"))
        assertFalse(LiveCaptions.isFragment("今日は良い天気です。"))
        assertTrue(LiveCaptions.isFragment("ありがとうございました"))
        assertTrue(LiveCaptions.isFragment("안녕하세요여러분"))
        assertTrue(LiveCaptions.isFragment("はいそうです"))
        assertEquals("short", LiveCaptions.tailText("short", 120))
        assertEquals("cdef", LiveCaptions.tailText("abcdef", 4))
    }

    @Test
    fun pcm16BecomesFloatSamples() {
        val samples = LiveCaptions.toFloatSamples(byteArrayOf(0, 0, 0xFF.toByte(), 0x7F, 0, 0x80.toByte()))
        assertEquals(3, samples.size)
        assertEquals(0f, samples[0], 0.0001f)
        assertEquals(32767 / 32768f, samples[1], 0.0001f)
        assertEquals(-1f, samples[2], 0.0001f)
    }

    @Test
    fun downloadStatePercentIsBounded() {
        assertEquals(0, SherpaModelState.Downloading(SherpaLanguagePack.EN, 0, 0).percent)
        assertEquals(50, SherpaModelState.Downloading(SherpaLanguagePack.EN, 50, 100).percent)
        assertEquals(100, SherpaModelState.Downloading(SherpaLanguagePack.EN, 150, 100).percent)
    }

    @Test
    fun downloadSourcesStartWithGithubThenMirrors() {
        val urls = SherpaLanguagePack.EN.downloadUrls()
        assertEquals(SherpaLanguagePack.EN.downloadUrl(), urls.first())
        assertEquals(3, urls.size)
        assertEquals(true, urls.drop(1).all { it.endsWith(SherpaLanguagePack.EN.downloadUrl()) })
        assertEquals(
            "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06.tar.bz2",
            SherpaLanguagePack.EN.manualFileName,
        )
    }
}
