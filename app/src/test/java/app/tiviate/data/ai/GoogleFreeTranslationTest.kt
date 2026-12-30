package app.tiviate.data.ai

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Google free translation, ported from the FongMi custom build: request shape, segment
 * parsing and the /sorry/ challenge check. Offline fixtures only — no real request.
 */
@RunWith(RobolectricTestRunner::class)
class GoogleFreeTranslationTest {

    @Test
    fun segmentsAreConcatenatedAndNullsSkipped() {
        // The gtx shape: [[["譯文一","原文一",null,null,3],["譯文二","原文二",null,null,3]],null,"en",…]
        val body = """[[["晚間新聞","the evening news",null,null,3],["歡迎收看","welcome",null,null,3]],null,"en"]"""
        assertEquals("晚間新聞歡迎收看", GoogleFreeTranslation.parse(body))
        val withNull = """[[["你好","hello",null,null,3],[null,"world",null,null,3],["。",".",null,null,3]],null,"en"]"""
        assertEquals("你好。", GoogleFreeTranslation.parse(withNull))
    }

    @Test
    fun invalidOrEmptyRepliesThrow() {
        for (body in listOf("not json", "[]", """[[[null,"hello"]],null,"en"]""", """[[["","hello"]],null,"en"]""")) {
            try {
                GoogleFreeTranslation.parse(body)
                fail("expected AiException for: $body")
            } catch (e: AiException) {
                assertEquals(AiException.Kind.OTHER, e.kind)
            }
        }
    }

    @Test
    fun targetCodesKeepTheChineseSplitAndPassOthersThrough() {
        assertEquals("zh-TW", GoogleFreeTranslation.targetCode("zh-Hant"))
        assertEquals("zh-TW", GoogleFreeTranslation.targetCode("zh-MO"))
        assertEquals("zh-CN", GoogleFreeTranslation.targetCode("zh"))
        assertEquals("en", GoogleFreeTranslation.targetCode("en"))
        assertEquals("ja", GoogleFreeTranslation.targetCode("ja"))
        assertEquals("pt-BR", GoogleFreeTranslation.targetCode("pt-BR"))
    }

    @Test
    fun requestIsTheGtxShapeWithTheChromeUserAgent() {
        val request = GoogleFreeTranslation.request("Hello, world.", "zh-Hant")
        val url = request.url
        assertEquals("translate.googleapis.com", url.host)
        assertEquals("/translate_a/single", url.encodedPath)
        assertEquals("gtx", url.queryParameter("client"))
        assertEquals("auto", url.queryParameter("sl"))
        assertEquals("zh-TW", url.queryParameter("tl"))
        assertEquals("t", url.queryParameter("dt"))
        assertEquals("Hello, world.", url.queryParameter("q"))
        assertTrue(request.header("User-Agent")!!.contains("Chrome/126.0"))
    }

    @Test
    fun sorryRedirectIsTheChallenge() {
        fun response(code: Int, location: String?): Response {
            val builder = Response.Builder()
                .request(Request.Builder().url("https://translate.googleapis.com/translate_a/single").build())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
            if (location != null) builder.header("Location", location)
            return builder.build()
        }
        assertTrue(GoogleFreeTranslation.isChallenge(response(302, "https://www.google.com/sorry/index?continue=x")))
        assertFalse(GoogleFreeTranslation.isChallenge(response(302, "https://translate.googleapis.com/elsewhere")))
        assertFalse(GoogleFreeTranslation.isChallenge(response(200, "https://www.google.com/sorry/index")))
        assertFalse(GoogleFreeTranslation.isChallenge(response(302, null)))
    }
}
