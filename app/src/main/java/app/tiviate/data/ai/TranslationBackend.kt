package app.tiviate.data.ai

import app.tiviate.data.Labelled

/**
 * Subtitle translation backend (owner, 30 Dec 2026): five, none of them the AI
 * assistant — local offline translation (the default), Google free translation (the key-less
 * gtx endpoint, ported from the FongMi custom build), or the viewer's own custom large model
 * (address/key/model filled in under Live translation itself). The old "AI" value (the AI
 * assistant's service) no longer matches an entry, so Settings read() falls back to
 * LOCAL_OFFLINE via enumOr; the v11 migration also rewrites it explicitly. During playback a
 * local failure falls back to Google free, then to the custom large model when one is set;
 * see SubtitleTranslator.
 */
enum class TranslationBackend(override val english: String) : Labelled {
    LOCAL_OFFLINE("Local offline translation"),
    GOOGLE_FREE("Google free translation"),
    TENCENT_FREE("Tencent free translation"),
    VOLCENGINE_FREE("Doubao free translation (Volcengine)"),
    CUSTOM_LLM("Custom large model"),
}
