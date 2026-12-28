package app.tiviate.ui.player

import app.tiviate.data.SubtitleDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The three subtitle display modes are strict (owner, 28 Dec 2026): translation only must never
 * flash the English line before the Chinese one, bilingual is original above translation, and
 * original only is the original alone.
 */
class SubtitleDisplayModeTest {

    private fun lines(
        mode: SubtitleDisplayMode,
        translating: Boolean = true,
        live: Boolean = true,
        heard: String? = "Good evening.",
        original: String? = "Good evening.",
        translated: String? = "晚安。",
    ) = subtitleDisplayLines(mode, translating, live, heard, original, translated)

    @Test
    fun translationOnlyShowsOnlyTheTrueTranslation() {
        assertEquals("晚安。" to null, lines(SubtitleDisplayMode.TRANSLATION_ONLY))
        // Still being translated: blank, never the original first.
        assertEquals(null to null, lines(SubtitleDisplayMode.TRANSLATION_ONLY, translated = null))
        // Channel subtitles (not live) follow the same rule.
        assertEquals(null to null, lines(SubtitleDisplayMode.TRANSLATION_ONLY, live = false, translated = null))
        assertEquals("晚安。" to null, lines(SubtitleDisplayMode.TRANSLATION_ONLY, live = false))
    }

    @Test
    fun bilingualIsOriginalAboveTranslation() {
        assertEquals("晚安。" to "Good evening.", lines(SubtitleDisplayMode.BILINGUAL))
        // While the translation is on its way the recognised partials show on top alone.
        assertEquals(
            null to "Good eve",
            lines(SubtitleDisplayMode.BILINGUAL, heard = "Good eve", original = null, translated = null),
        )
        // The translation pairs with the final segment that produced it, not the next partials.
        assertEquals(
            "晚安。" to "Good evening.",
            lines(SubtitleDisplayMode.BILINGUAL, heard = "Next story"),
        )
        // Already in the target language: shown once, not twice.
        assertEquals(null to "晚安。", lines(SubtitleDisplayMode.BILINGUAL, heard = "晚安。", original = "晚安。", translated = "晚安。"))
    }

    @Test
    fun originalOnlyShowsOnlyTheOriginal() {
        assertEquals("Good evening." to null, lines(SubtitleDisplayMode.ORIGINAL_ONLY))
        assertEquals("Good evening." to null, lines(SubtitleDisplayMode.ORIGINAL_ONLY, live = false))
    }

    @Test
    fun withoutTranslationTheHeardWordsStillShow() {
        assertEquals(
            "Good evening." to null,
            lines(SubtitleDisplayMode.TRANSLATION_ONLY, translating = false, translated = null),
        )
        // No live captions and no translation: the channel's own subtitle view draws, not this.
        assertEquals(null to null, lines(SubtitleDisplayMode.BILINGUAL, translating = false, live = false))
    }
}
