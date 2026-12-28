package app.tiviate.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure language/manifest logic of the OPUS local backend (domestic-box branch);
 *  ONNX/ICU calls are not exercised here. */
class LocalTranslationTest {

    @Test fun chineseTargetDetection() {
        assertTrue(LocalTranslation.isChineseTarget("zh"))
        assertTrue(LocalTranslation.isChineseTarget("zh-Hant"))
        assertTrue(LocalTranslation.isChineseTarget("zh-TW"))
        assertFalse(LocalTranslation.isChineseTarget("en"))
        assertFalse(LocalTranslation.isChineseTarget("ja"))
        assertFalse(LocalTranslation.isChineseTarget(""))
        assertFalse(LocalTranslation.isChineseTarget(null))
    }

    @Test fun traditionalDetection() {
        assertTrue(LocalTranslation.isTraditional("zh-Hant"))
        assertTrue(LocalTranslation.isTraditional("zh-TW"))
        assertTrue(LocalTranslation.isTraditional("zh-HK"))
        assertFalse(LocalTranslation.isTraditional("zh"))
        assertFalse(LocalTranslation.isTraditional("zh-Hans"))
        assertFalse(LocalTranslation.isTraditional("en"))
    }

    @Test fun sourceDetectionByScriptAndPack() {
        assertEquals("ja", LocalTranslation.detectSourceTag("こんばんは、ニュースです", "zh-en"))
        assertEquals("ko", LocalTranslation.detectSourceTag("안녕하세요", "zh-en"))
        assertEquals("zh", LocalTranslation.detectSourceTag("晚上好，欢迎收看新闻", "zh-en"))
        // Kanji-only lines follow the Japanese pack, not Chinese.
        assertEquals("ja", LocalTranslation.detectSourceTag("東京は晴れ", "ja"))
        assertEquals("en", LocalTranslation.detectSourceTag("Hello, welcome to the news", "zh-en"))
        assertEquals("fr", LocalTranslation.detectSourceTag("Bonjour et bienvenue", "fr"))
        assertEquals("de", LocalTranslation.detectSourceTag("Guten Abend", "de"))
        assertEquals("es", LocalTranslation.detectSourceTag("Buenas noches", "es"))
        assertNull(LocalTranslation.detectSourceTag("12345 …", "zh-en"))
    }

    @Test fun alreadyTargetOnlyForChinese() {
        assertTrue(LocalTranslation.alreadyTarget("晚上好", "zh-en", "zh"))
        assertFalse(LocalTranslation.alreadyTarget("Hello there", "zh-en", "zh"))
        assertFalse(LocalTranslation.alreadyTarget("晚上好", "zh-en", "en"))
        // Simplified into a Traditional target still wants character conversion.
        assertFalse(LocalTranslation.alreadyTarget("晚上好", "zh-en", "zh-Hant"))
    }

    @Test fun modelManifestIsComplete() {
        // onnx-community/opus-mt-en-zh, verified against the HF API 28 Dec 2026.
        assertEquals(249_525_652L, LocalTranslation.MODEL_TOTAL_BYTES)
        assertEquals(
            listOf(
                "encoder_model_quantized.onnx", "decoder_model_merged_quantized.onnx",
                "source.spm", "target.spm", "vocab.json", "config.json",
            ),
            LocalTranslation.MODEL_FILES.map { it.name },
        )
        for (f in LocalTranslation.MODEL_FILES) {
            assertTrue(f.name, f.size > 0)
            assertTrue(f.name, f.sha256.matches(Regex("[0-9a-f]{64}")))
        }
        assertEquals("Download/Xivimate/models/opus-mt-en-zh", LocalTranslation.MANUAL_RELATIVE_PATH)
    }
}
