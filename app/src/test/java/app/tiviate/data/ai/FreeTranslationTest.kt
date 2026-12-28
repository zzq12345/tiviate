package app.tiviate.data.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class FreeTranslationTest {
    @Test fun targetCodes() {
        assertEquals("zh-TW", FreeTranslation.targetCode(TranslationBackend.GOOGLE, "zh-Hant"))
        assertEquals("zh-CN", FreeTranslation.targetCode(TranslationBackend.MYMEMORY, "zh"))
        assertEquals("zh-Hant", FreeTranslation.targetCode(TranslationBackend.BING, "zh-Hant"))
        assertEquals("ZH-HANT", FreeTranslation.targetCode(TranslationBackend.DEEPL, "zh-Hant"))
        assertEquals("zh-CHT", FreeTranslation.targetCode(TranslationBackend.YOUDAO, "zh-Hant"))
        assertEquals("en", FreeTranslation.targetCode(TranslationBackend.GOOGLE, "en"))
        assertEquals("JA", FreeTranslation.targetCode(TranslationBackend.DEEPL, "ja"))
        assertEquals("zh", FreeTranslation.targetCode(TranslationBackend.LOCAL_OFFLINE, "zh-Hant"))
        assertEquals("en", FreeTranslation.targetCode(TranslationBackend.LOCAL_OFFLINE, "en"))
    }
}
