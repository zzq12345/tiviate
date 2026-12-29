package app.tiviate.data.ai

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Subtitle translation helpers and the kept assistant conversation: the pieces that don't need a TV. */
@RunWith(RobolectricTestRunner::class)
class AiSubtitlesTest {

    @Test
    fun languagesAreNamedForTheTranslation() {
        assertEquals("German", SubtitleTranslator.languageName("de"))
        assertEquals("Portuguese (Brazil)", SubtitleTranslator.languageName("pt-BR"))
        assertTrue(SubtitleTranslator.systemFor("German").contains("into German"))
    }

    @Test
    fun aKeptConversationCarriesOnWithEachService() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            val address = server.url("/v1").toString().trimEnd('/')
            val earlier = JSONArray().put(JSONObject().put("role", "user").put("content", "hello")).put(JSONObject().put("role", "assistant").put("content", "hi"))
            server.enqueue(MockResponse().setBody("""{"stop_reason":"end_turn","content":[{"type":"text","text":"again"}]}"""))
            val claude = ClaudeChat(OkHttpClient(), "k", "claude-haiku-5-5", "s", emptyList(), address, JSONArray(earlier.toString()))
            claude.ask("and now?")
            val sent = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(3, sent.getJSONArray("messages").length())
            assertTrue("no tools for a plain chat", !sent.has("tools"))
            assertEquals(4, claude.history().length())

            server.enqueue(MockResponse().setBody("""{"choices":[{"finish_reason":"stop","message":{"content":"again"}}]}"""))
            val openai = OpenAiChat(OkHttpClient(), "k", "m", "system words", emptyList(), address, JSONArray(earlier.toString()))
            openai.ask("and now?")
            val messages = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            assertEquals(4, messages.length())
            assertEquals("the system message isn't kept", "user", openai.history().getJSONObject(0).getString("role"))
        } finally {
            server.shutdown()
        }
    }
}
