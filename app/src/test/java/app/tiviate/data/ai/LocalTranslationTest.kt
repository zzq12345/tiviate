package app.tiviate.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure language logic of the local offline backend; ML Kit/ICU calls are not exercised here. */
class LocalTranslationTest {

    @Test fun languageMapping() {
        assertEquals("zh", LocalTranslation.mlKitTag("zh"))
        assertEquals("zh", LocalTranslation.mlKitTag("zh-Hant"))
        assertEquals("zh", LocalTranslation.mlKitTag("zh-TW"))
        assertEquals("en", LocalTranslation.mlKitTag("en"))
        assertEquals("en", LocalTranslation.mlKitTag("en-US"))
        assertEquals("ja", LocalTranslation.mlKitTag("ja"))
        assertEquals("ko", LocalTranslation.mlKitTag("ko"))
        assertEquals("fr", LocalTranslation.mlKitTag("fr"))
        assertEquals("pt", LocalTranslation.mlKitTag("pt-BR"))
        assertEquals("no", LocalTranslation.mlKitTag("nb"))
        assertNull(LocalTranslation.mlKitTag("yue"))
        assertNull(LocalTranslation.mlKitTag("yue-Hant-HK"))
        assertNull(LocalTranslation.mlKitTag(""))
        assertNull(LocalTranslation.mlKitTag(null))
        assertNull(LocalTranslation.mlKitTag("xx"))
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

    @Test fun alreadyTargetReturnsUnchanged() {
        assertTrue(LocalTranslation.alreadyTarget("晚上好", "zh-en", "zh"))
        assertTrue(LocalTranslation.alreadyTarget("Hello there", "zh-en", "en"))
        assertFalse(LocalTranslation.alreadyTarget("Hello there", "zh-en", "zh"))
        assertFalse(LocalTranslation.alreadyTarget("晚上好", "zh-en", "en"))
        // Simplified into a Traditional target still wants character conversion.
        assertFalse(LocalTranslation.alreadyTarget("晚上好", "zh-en", "zh-Hant"))
    }

    @Test fun settingsSourceFollowsPackAndTarget() {
        assertEquals("en", LocalTranslation.settingsSourceTag("zh-en", "zh"))
        assertEquals("zh", LocalTranslation.settingsSourceTag("zh-en", "en"))
        assertEquals("en", LocalTranslation.settingsSourceTag("en", "zh-Hant"))
        assertEquals("ja", LocalTranslation.settingsSourceTag("ja", "zh"))
        assertNull(LocalTranslation.settingsSourceTag("yue", "zh"))
    }

    @Test fun englishModelIsBuiltIn() {
        assertEquals(listOf("zh"), LocalTranslation.downloadable("en", "zh"))
        assertEquals(listOf("ja", "zh"), LocalTranslation.downloadable("ja", "zh"))
        assertEquals(emptyList<String>(), LocalTranslation.downloadable("en", "en"))
    }
}
