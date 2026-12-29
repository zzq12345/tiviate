package app.tiviate.data.ai

import app.tiviate.data.Labelled

/**
 * Subtitle translation backend (owner, 30 Dec 2026): exactly three, none of them the AI
 * assistant — local offline translation by default, Google's free key-less endpoint, or the
 * viewer's own custom large model (address/key/model filled in under Live translation
 * itself, an OpenAI-compatible chat endpoint). The old "AI service" backend is gone: a
 * stored "AI" (or any older free-backend name) no longer matches an entry, so Settings
 * read() enumOr falls back to LOCAL_OFFLINE. During playback the chain is local → Google
 * free → custom large model when set; see SubtitleTranslator.
 */
enum class TranslationBackend(override val english: String) : Labelled {
    LOCAL_OFFLINE("Local offline translation"),
    GOOGLE_FREE("Google free translation"),
    CUSTOM_LLM("Custom large model"),
}
