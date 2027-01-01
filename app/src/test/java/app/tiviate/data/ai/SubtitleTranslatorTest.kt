package app.tiviate.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTranslatorTest {
    @Test fun normalize() {
        assertEquals("Hello, world!", SubtitleTranslator.normalize("  Hello ,\n  world ! "))
        assertEquals("one two", SubtitleTranslator.normalize("one\r\n\ttwo"))
        assertEquals("你好，世界。", SubtitleTranslator.normalize("你好 ， 世界 。"))
        assertEquals("(aside) yes", SubtitleTranslator.normalize("( aside ) yes"))
        assertEquals("", SubtitleTranslator.normalize("  \n "))
    }

    @Test fun completeSentence() {
        assertTrue(SubtitleTranslator.isCompleteSentence("The news at ten."))
        assertTrue(SubtitleTranslator.isCompleteSentence("Really?"))
        assertTrue(SubtitleTranslator.isCompleteSentence("Watch out!"))
        assertTrue(SubtitleTranslator.isCompleteSentence("這是新聞。"))
        assertTrue(SubtitleTranslator.isCompleteSentence("他說「好。」"))
        assertTrue(SubtitleTranslator.isCompleteSentence("And then…"))
        assertFalse(SubtitleTranslator.isCompleteSentence("and then we went to"))
        assertFalse(SubtitleTranslator.isCompleteSentence("the president said,"))
        assertFalse(SubtitleTranslator.isCompleteSentence(""))
    }

    @Test fun mergeFragments() {
        // Plain continuation.
        assertEquals(
            "and then we went to the store.",
            SubtitleTranslator.mergeFragments("and then we went", "to the store."),
        )
        // Rolling captions: the new cue repeats the buffer's tail.
        assertEquals(
            "we are going to the store now",
            SubtitleTranslator.mergeFragments("we are going to the", "to the store now"),
        )
        // The new cue already contains the whole buffer.
        assertEquals(
            "we are going to the store",
            SubtitleTranslator.mergeFragments("we are going", "we are going to the store"),
        )
        // A repeated tail adds nothing.
        assertEquals(
            "we are going to the store",
            SubtitleTranslator.mergeFragments("we are going to the store", "the store"),
        )
        // CJK fragments join without a space; punctuation attaches.
        assertEquals("我們去商店買東西", SubtitleTranslator.mergeFragments("我們去商店", "買東西"))
        assertEquals("hello, world", SubtitleTranslator.mergeFragments("hello", ", world"))
        // Hyphenated word split.
        assertEquals("well-known fact", SubtitleTranslator.mergeFragments("well-", "known fact"))
        // CJK rolling captions: the repeated tail has no space boundary, but the
        // overlap is still recognised instead of appended a second time.
        assertEquals(
            "今日は良い天気ですね",
            SubtitleTranslator.mergeFragments("今日は良い天気", "良い天気ですね"),
        )
        assertEquals(
            "明日は雨ですから傘を持って",
            SubtitleTranslator.mergeFragments("明日は雨です", "ですから傘を持って"),
        )
        assertEquals("我們去商店買東西", SubtitleTranslator.mergeFragments("我們去商店買", "商店買東西"))
    }

    @Test fun cacheKeyScopes() {
        val base = SubtitleTranslator.cacheKey("Hello, world.", TranslationBackend.LOCAL_OFFLINE, "zh-Hant", "en")
        // Same sentence, spacing/case differences: same key (repeated sentence hits).
        assertEquals(base, SubtitleTranslator.cacheKey(" hello ,  WORLD. ", TranslationBackend.LOCAL_OFFLINE, "zh-Hant", "en"))
        // Backend, target language and recognition pack each scope the key.
        assertNotEquals(base, SubtitleTranslator.cacheKey("Hello, world.", TranslationBackend.GOOGLE_FREE, "zh-Hant", "en"))
        assertNotEquals(base, SubtitleTranslator.cacheKey("Hello, world.", TranslationBackend.CUSTOM_LLM, "zh-Hant", "en"))
        assertNotEquals(base, SubtitleTranslator.cacheKey("Hello, world.", TranslationBackend.LOCAL_OFFLINE, "zh", "en"))
        assertNotEquals(base, SubtitleTranslator.cacheKey("Hello, world.", TranslationBackend.LOCAL_OFFLINE, "zh-Hant", "zh-en"))
        assertNotEquals(base, SubtitleTranslator.cacheKey("Hello, there.", TranslationBackend.LOCAL_OFFLINE, "zh-Hant", "en"))
    }

    @Test fun sameLanguageShowsOriginal() {
        // Chinese channel, Chinese target: original is the translation, no backend.
        assertEquals("這是一件事", SubtitleTranslator.sameLanguageText("這是一件事", "zh-en", "zh"))
        assertEquals("Hello there", SubtitleTranslator.sameLanguageText("Hello there", "en", "en"))
        // Different languages still need a backend.
        assertEquals(null, SubtitleTranslator.sameLanguageText("Hello there", "en", "zh-Hant"))
        assertEquals(null, SubtitleTranslator.sameLanguageText("這是一件事", "zh-en", "en"))
    }
}
