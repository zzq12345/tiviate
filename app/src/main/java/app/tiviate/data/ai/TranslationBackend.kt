package app.tiviate.data.ai

import app.tiviate.data.Labelled

/**
 * Subtitle translation backend (owner, 28 Dec 2026): local offline translation by default,
 * or the viewer's custom AI model (the AI service). The free key-less web endpoints were
 * removed at the owner's request ("去掉免费的语音翻译，都不好用"); a stored value naming
 * one of them no longer matches an entry, so Settings read() falls back to LOCAL_OFFLINE.
 * During playback a local failure falls back to the custom AI model when one is set;
 * see SubtitleTranslator.
 */
enum class TranslationBackend(override val english: String) : Labelled {
    LOCAL_OFFLINE("Local offline translation"),
    AI("AI service"),
}
