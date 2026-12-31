package app.tiviate.data.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Tencent free (TranSmart) and Doubao free (Volcengine): offline fixtures only. */
@RunWith(RobolectricTestRunner::class)
class FreeTranslationBackendsTest {

    @Test
    fun tencentReplyPiecesAreJoined() {
        val body = """{"header":{"ret_code":"succ"},"auto_translation":["晚間新聞，","歡迎收看。"]}"""
        assertEquals("晚間新聞，歡迎收看。", TencentFreeTranslation.parseResponse(body))
        assertThrows(AiException::class.java) { TencentFreeTranslation.parseResponse("not json") }
        assertThrows(AiException::class.java) {
            TencentFreeTranslation.parseResponse("""{"header":{"ret_code":"fail"}}""")
        }
        assertThrows(AiException::class.java) {
            TencentFreeTranslation.parseResponse("""{"auto_translation":[]}""")
        }
    }

    @Test
    fun tencentRequestAndCodes() {
        assertEquals("zh-TW", TencentFreeTranslation.targetCode("zh-Hant"))
        assertEquals("zh", TencentFreeTranslation.targetCode("zh"))
        assertEquals("en", TencentFreeTranslation.targetCode("en-US"))
        assertEquals("en", TencentFreeTranslation.sourceCode("zh-en"))
        assertEquals("zh", TencentFreeTranslation.sourceCode("yue"))
        val body = JSONObject(TencentFreeTranslation.requestBody("Hello.", "en", "zh-Hant"))
        assertEquals("auto_translation", body.getJSONObject("header").getString("fn"))
        assertEquals("en", body.getJSONObject("source").getString("lang"))
        assertEquals("Hello.", body.getJSONObject("source").getJSONArray("text_list").getString(0))
        assertEquals("zh-TW", body.getJSONObject("target").getString("lang"))
    }

    @Test
    fun volcengineReplyAndCodes() {
        val body = """{"translation":"你好，歡迎收看晚間新聞。","detected_language":"en","base_resp":{"status_code":0,"status_message":""}}"""
        assertEquals("你好，歡迎收看晚間新聞。", VolcengineFreeTranslation.parseResponse(body))
        assertThrows(AiException::class.java) {
            VolcengineFreeTranslation.parseResponse(
                """{"translation":"","base_resp":{"status_code":1,"status_message":"busy"}}""",
            )
        }
        assertEquals("zh-Hant", VolcengineFreeTranslation.targetCode("zh-Hant"))
        assertEquals("zh", VolcengineFreeTranslation.targetCode("zh"))
        val req = JSONObject(VolcengineFreeTranslation.requestBody("Hello.", "zh-Hant"))
        assertEquals("auto", req.getString("source_language"))
        assertEquals("zh-Hant", req.getString("target_language"))
        assertEquals("Hello.", req.getString("text"))
    }
}
