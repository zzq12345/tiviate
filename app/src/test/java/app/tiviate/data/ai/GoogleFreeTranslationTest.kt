package app.tiviate.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Google free translation (gtx, ported from the FongMi build): offline fixtures only, no real request. */
@RunWith(RobolectricTestRunner::class)
class GoogleFreeTranslationTest {

    @Test
    fun segmentsAreJoinedAndNullPiecesSkipped() {
        // The gtx reply shape: [0] is the segment array, each segment's [0] a piece of the
        // translation (with the original and more after it), null pieces skipped.
        val body = """[[["晚間新聞，","Hello, ",null,null,3],["歡迎收看。","welcome to the evening news.",null,null,3],[null,"",null,null,1]],null,"en"]"""
        assertEquals("晚間新聞，歡迎收看。", GoogleFreeTranslation.parseResponse(body))
    }

    @Test
    fun invalidOrEmptyRepliesThrow() {
        assertThrows(AiException::class.java) { GoogleFreeTranslation.parseResponse("not json") }
        assertThrows(AiException::class.java) { GoogleFreeTranslation.parseResponse("""[null,null,"en"]""") }
        assertThrows(AiException::class.java) { GoogleFreeTranslation.parseResponse("""[[[null,"x"]]]""") }
        assertThrows(AiException::class.java) { GoogleFreeTranslation.parseResponse("""[[[42,"x"]]]""") }
    }

    @Test
    fun targetCodesKeepTraditionalAndSimplifiedApart() {
        assertEquals("zh-TW", GoogleFreeTranslation.targetCode("zh-Hant"))
        assertEquals("zh-TW", GoogleFreeTranslation.targetCode("zh-TW"))
        assertEquals("zh-TW", GoogleFreeTranslation.targetCode("zh-HK"))
        assertEquals("zh-CN", GoogleFreeTranslation.targetCode("zh"))
        assertEquals("zh-CN", GoogleFreeTranslation.targetCode("zh-Hans"))
        assertEquals("en", GoogleFreeTranslation.targetCode("en"))
        // Other tags pass as-is.
        assertEquals("pt-BR", GoogleFreeTranslation.targetCode("pt-BR"))
        assertEquals("ja", GoogleFreeTranslation.targetCode("ja"))
    }

    @Test
    fun requestIsTheFongMiGtxShapeWithItsChromeUserAgent() {
        val request = GoogleFreeTranslation.request("Hello, world.", "zh-Hant")
        val url = request.url
        assertEquals("https", url.scheme)
        assertEquals("translate.googleapis.com", url.host)
        assertEquals("/translate_a/single", url.encodedPath)
        assertEquals("gtx", url.queryParameter("client"))
        assertEquals("auto", url.queryParameter("sl"))
        assertEquals("zh-TW", url.queryParameter("tl"))
        assertEquals("t", url.queryParameter("dt"))
        assertEquals("Hello, world.", url.queryParameter("q"))
        assertTrue(request.header("User-Agent")!!.contains("Chrome/126.0"))
    }
}
