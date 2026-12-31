package app.tiviate.data.ai

import app.tiviate.data.Labelled

/**
 * Subtitle translation backend (owner, 30 Dec 2026): five — local offline
 * (the default), Google free translation, or the viewer's own custom large model
 * (address/key/model filled in under Live translation itself). The old "AI service"
 * backend is gone: translation no longer depends on the AI assistant's service, and a
 * stored "AI" value no longer matches an entry, so Settings read() falls back to
 * LOCAL_OFFLINE (the defaults_version 11 step also rewrites it once). During playback
 * a failure hands over to the next backend (local → Google free → custom large model
 * when configured); see SubtitleTranslator.
 */
enum class TranslationBackend(override val english: String) : Labelled {
    LOCAL_OFFLINE("Local offline translation"),
    GOOGLE_FREE("Google free translation"),
    TENCENT_FREE("Tencent free translation"),
    VOLCENGINE_FREE("Doubao free translation (Volcengine)"),
    CUSTOM_LLM("Custom large model"),
}
