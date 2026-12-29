package app.tiviate.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Google free translation (gtx, ported from the FongMi build): the reply parsing and
 * language codes, from offline fixtures — no real request is made.
 */
@RunWith(RobolectricTestRunner::class)
class GoogleFreeTranslationTest {

    @Test
    fun segmentsAreJoinedAndNullPiecesSkipped() {
        // The gtx shape: [0] is the segment array, each segment's [0] its translated piece.
        val body = """[[["你好，","Hello, ",null,null,3],["世界。","world.",null,null,3]],null,"en"]"""
        assertEquals("你好，世界。", GoogleFreeTranslation.parse(body))
        val withNull = """[[[null,"Hello",null,null,3],["你好","Hello",null,null,3]],null,"en"]"""
        assertEquals("你好", GoogleFreeTranslation.parse(withNull))
    }

    @Test
    fun invalidRepliesThrowACatchableFailure() {
        for (body in listOf("not json", "[]", """{"error":1}""", """[[[42,"x"]]]""")) {
            try {
                GoogleFreeTranslation.parse(body)
                fail("expected AiException for $body")
            } catch (e: AiException) {
                assertEquals(AiException.Kind.OTHER, e.kind)
            }
        }
    }

    @Test
    fun chineseKeepsItsScriptAndOtherTagsGoAsTheyAre() {
        assertEquals("zh-TW", GoogleFreeTranslation.targetCode("zh-Hant"))
        assertEquals("zh-CN", GoogleFreeTranslation.targetCode("zh"))
        assertEquals("en", GoogleFreeTranslation.targetCode("en"))
        assertEquals("ja", GoogleFreeTranslation.targetCode("ja"))
        assertEquals("pt-BR", GoogleFreeTranslation.targetCode("pt-BR"))
    }

    @Test
    fun requestIsTheGtxEndpointWithTheChromeUserAgent() {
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
    fun backendsAreExactlyTheThree() {
        assertEquals(
            listOf(TranslationBackend.LOCAL_OFFLINE, TranslationBackend.GOOGLE_FREE, TranslationBackend.CUSTOM_LLM),
            TranslationBackend.entries,
        )
    }
}
