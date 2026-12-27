package app.tiviate.data.ai

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

/** AI subtitles and the kept conversation: the pieces that don't need a TV. */
@RunWith(RobolectricTestRunner::class)
class AiSubtitlesTest {

    @Test
    fun soundBecomesSixSecondsOfMonoSpeechInAWavFile() {
        LiveCaptions.flush(48_000, 2, C.ENCODING_PCM_16BIT)
        // One second of 48 kHz stereo: 48,000 frames, a tone on both sides.
        val second = ByteBuffer.allocate(48_000 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(48_000) { i -> val v = (Math.sin(i / 10.0) * 8000).toInt().toShort(); second.putShort(v); second.putShort(v) }
        second.flip()
        LiveCaptions.handleBuffer(second)
        val wav = LiveCaptions.wav(ByteArray(32_000))
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals(44 + 32_000, wav.size)
        // 16 kHz mono 16-bit in the header.
        assertEquals(16_000, ByteBuffer.wrap(wav, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(1, ByteBuffer.wrap(wav, 22, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt())
        LiveCaptions.clear()
    }

    @Test
    fun languagesAreNamedForTheTranslation() {
        assertEquals("German", SubtitleTranslator.languageName("de"))
        assertEquals("Portuguese (Brazil)", SubtitleTranslator.languageName("pt-BR"))
        assertTrue(SubtitleTranslator.systemFor("German").contains("into German"))
    }

    @Test
    fun subtitleDisplayModesShowOnlyTheirLines() {
        // Live, translation of the final segment still on its way: partials are in `heard`, no translation yet.
        // Translation only must show nothing — not the partial/original first (owner, 27 Dec 2026).
        assertEquals(
            SubtitleDisplayLines(null, null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.TRANSLATION_ONLY, translating = true, live = true, heard = "partial words", original = "final words", translation = null),
        )
        // Translation only, landed: the translation alone, partials of the next segment ignored.
        assertEquals(
            SubtitleDisplayLines(null, "譯文"),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.TRANSLATION_ONLY, translating = true, live = true, heard = "next partial", original = "final words", translation = "譯文"),
        )
        // Original only: recognised words as they come, translation never.
        assertEquals(
            SubtitleDisplayLines("partial words", null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.ORIGINAL_ONLY, translating = true, live = true, heard = "partial words", original = "final words", translation = "譯文"),
        )
        // Bilingual: original above, its translation below — the final segment, not the next partial.
        assertEquals(
            SubtitleDisplayLines("final words", "譯文"),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.BILINGUAL, translating = true, live = true, heard = "next partial", original = "final words", translation = "譯文"),
        )
        // Bilingual before the first final segment: partials alone; pending: original alone, no duplicate line.
        assertEquals(
            SubtitleDisplayLines("partial words", null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.BILINGUAL, translating = true, live = true, heard = "partial words", original = null, translation = null),
        )
        assertEquals(
            SubtitleDisplayLines("final words", null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.BILINGUAL, translating = true, live = false, heard = null, original = "final words", translation = "final words"),
        )
        // Channel subtitles (not live): same three modes off the cue line.
        assertEquals(
            SubtitleDisplayLines(null, null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.TRANSLATION_ONLY, translating = true, live = false, heard = null, original = "cue", translation = null),
        )
        assertEquals(
            SubtitleDisplayLines("cue", null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.ORIGINAL_ONLY, translating = true, live = false, heard = null, original = "cue", translation = "譯文"),
        )
        // Translation not enabled / backend unusable: translation-only still never shows the
        // original (owner, 27 Dec 2026, original + translation on screen); the other modes
        // keep the recognised words.
        assertEquals(
            SubtitleDisplayLines(null, null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.TRANSLATION_ONLY, translating = false, live = true, heard = "heard words", original = "heard words", translation = "譯文"),
        )
        assertEquals(
            SubtitleDisplayLines("heard words", null),
            subtitleDisplayLines(app.tiviate.data.SubtitleDisplayMode.BILINGUAL, translating = false, live = true, heard = "heard words", original = null, translation = null),
        )
        // A backend echoing the original above the translation is stripped, so the
        // translation line itself never carries both lines.
        assertEquals("譯文", stripEchoedOriginal("final words", "final words\n譯文"))
        assertEquals("譯文", stripEchoedOriginal("line one\nline two", "line one\nline two\n譯文"))
        assertEquals("譯文", stripEchoedOriginal("final words", "譯文"))
        assertEquals("final words", stripEchoedOriginal("final words", "final words"))
    }

    @Test
    fun aSupersededLinesFailureDoesNotPauseFreshTranslations() {
        // The line on screen failing in its own epoch pauses; a stale line
        // (blocking request outliving cancellation) or a pre-apply failure not.
        assertTrue(translationFailurePauses("now", "now", 3, 3))
        assertEquals(false, translationFailurePauses("next line", "now", 3, 3))
        assertEquals(false, translationFailurePauses(null, "now", 3, 3))
        assertEquals(false, translationFailurePauses("now", "now", 3, 4))
    }

    @Test
    fun speechModelsForTheServicesThatHaveOne() {
        assertEquals("whisper-1", speechModelFor(app.tiviate.data.AppSettings(ai = app.tiviate.data.AiPrefs(aiService = AiService.OPENAI))))
        assertEquals("whisper-large-v3-turbo", speechModelFor(app.tiviate.data.AppSettings(ai = app.tiviate.data.AiPrefs(aiService = AiService.GROQ))))
        assertEquals(null, speechModelFor(app.tiviate.data.AppSettings(ai = app.tiviate.data.AiPrefs(aiService = AiService.CLAUDE))))
        assertEquals("mine", speechModelFor(app.tiviate.data.AppSettings(ai = app.tiviate.data.AiPrefs(aiService = AiService.OTHER, aiSpeechModel = "mine"))))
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
