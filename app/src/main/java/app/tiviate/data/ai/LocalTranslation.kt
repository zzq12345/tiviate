package app.tiviate.data.ai

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

/**
 * Lightweight on-device subtitle translation (owner, 28 Dec 2026): ML Kit Translation runs the
 * model on the box/TV itself, so after the one-time model download (about 30 MB per language,
 * into app storage) translation needs no network and no key.
 *
 * Honest boundaries, not yet device-verified: the first download needs the network and Google's
 * model service to be reachable — on a box/TV where Google services are blocked or absent the
 * download fails and this backend cannot start. The model is in Google's proprietary format,
 * so it cannot be downloaded or imported by hand either (Settings says so, and points at the
 * cn-box build's hand-placeable OPUS model); playback then falls back to Google free
 * translation, then the custom large model when one is set (see SubtitleTranslator), and the
 * one-click test reports the failure as-is. Nothing here downloads a model silently during
 * playback: the viewer downloads it from Settings → Live translation. This is the default
 * backend (owner, 28 Dec); one sentence gets [TRANSLATE_TIMEOUT_MS] on-device, so a weak box
 * that cannot keep up hands over to the fallback chain instead of dragging the subtitles.
 */
object LocalTranslation {

    /** Model state for one language pair, for the Settings row. */
    sealed interface ModelState {
        val source: String
        val target: String

        data class NotDownloaded(override val source: String, override val target: String) : ModelState
        data class Downloading(override val source: String, override val target: String) : ModelState
        data class Ready(override val source: String, override val target: String) : ModelState
        data class Failed(override val source: String, override val target: String, val message: String) : ModelState
    }

    private val _state = MutableStateFlow<ModelState?>(null)
    val state: StateFlow<ModelState?> = _state

    // One Translator per language pair; switching pair closes the old client (ML Kit clients
    // hold native resources and must be closed).
    private var client: Translator? = null
    private var clientPair: Pair<String, String>? = null

    /**
     * ML Kit language tag for an app tag (zh / zh-Hant / en / ja / …), or null when ML Kit has
     * no model for it (Cantonese "yue" included). Traditional Chinese maps to ML Kit's "zh"
     * model; the result is converted to Traditional afterwards (see [isTraditional]).
     */
    internal fun mlKitTag(appTag: String?): String? {
        val tag = appTag?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT).orEmpty()
        if (tag.isEmpty()) return null
        if (tag == "yue" || tag.startsWith("yue-")) return null
        if (tag.startsWith("zh")) return TranslateLanguage.CHINESE
        val primary = when (val p = tag.substringBefore('-')) {
            "nb", "nn" -> "no"
            "iw" -> "he"
            "in" -> "id"
            "fil" -> "tl"
            else -> p
        }
        return primary.takeIf { it in SUPPORTED }
    }

    /** Whether the app target tag asks for Traditional Chinese characters. */
    internal fun isTraditional(appTag: String?): Boolean {
        val tag = appTag?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT).orEmpty()
        return tag == "zh-hant" || tag == "zh-tw" || tag == "zh-hk" || tag == "zh-mo"
    }

    /**
     * Source language (ML Kit tag) for recognised/subtitle text: the script decides where it can
     * (kana → Japanese, hangul → Korean, han → Chinese unless the recognition pack is Japanese,
     * whose kanji-only lines are Japanese), Latin text follows the recognition pack
     * ([packCode]: zh-en/zh/yue/en/fr/es/ja/de/ko) and defaults to English for the bilingual
     * packs, whose Latin lines are the English half. Null when nothing usable is recognised.
     */
    internal fun detectSourceTag(text: String, packCode: String?): String? {
        val pack = packCode?.trim()?.lowercase(Locale.ROOT)
        var latin = false
        var han = false
        for (ch in text) {
            when (ch.code) {
                in 0x3040..0x30FF, in 0xFF66..0xFF9D -> return TranslateLanguage.JAPANESE
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> return TranslateLanguage.KOREAN
                in 0x0E00..0x0E7F -> return "th"
                in 0x0400..0x04FF -> return "ru"
                in 0x0600..0x06FF -> return "ar"
                in 0x0900..0x097F -> return "hi"
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> han = true
                else -> if (ch in 'a'..'z' || ch in 'A'..'Z' || ch.code in 0x00C0..0x024F) latin = true
            }
        }
        if (han) return if (pack == "ja") TranslateLanguage.JAPANESE else TranslateLanguage.CHINESE
        if (!latin) return null
        return when (pack) {
            "fr" -> "fr"
            "es" -> "es"
            "de" -> "de"
            "ja" -> TranslateLanguage.JAPANESE
            "ko" -> TranslateLanguage.KOREAN
            else -> TranslateLanguage.ENGLISH // en, zh-en, zh, yue: Latin lines are English
        }
    }

    /**
     * The source language the Settings download row manages: from the recognition pack, picking
     * the pack language that is not already the target (zh-en pack + Chinese target → English).
     * Null for Cantonese, which ML Kit cannot translate.
     */
    internal fun settingsSourceTag(packCode: String?, targetTag: String?): String? {
        val target = mlKitTag(targetTag) ?: return null
        val candidates = when (packCode?.trim()?.lowercase(Locale.ROOT)) {
            "zh-en" -> listOf(TranslateLanguage.ENGLISH, TranslateLanguage.CHINESE)
            "zh" -> listOf(TranslateLanguage.CHINESE)
            "yue" -> return null
            "en" -> listOf(TranslateLanguage.ENGLISH)
            "fr" -> listOf("fr")
            "es" -> listOf("es")
            "ja" -> listOf(TranslateLanguage.JAPANESE)
            "de" -> listOf("de")
            "ko" -> listOf(TranslateLanguage.KOREAN)
            else -> listOf(TranslateLanguage.ENGLISH)
        }
        return candidates.firstOrNull { it != target } ?: candidates.first()
    }

    /** True when [text] is already in the target language and needs no model at all. */
    internal fun alreadyTarget(text: String, packCode: String?, targetTag: String?): Boolean {
        val target = mlKitTag(targetTag) ?: return false
        val source = detectSourceTag(text, packCode) ?: return false
        // Simplified Chinese into a Traditional target still wants the character conversion.
        if (source == TranslateLanguage.CHINESE && target == TranslateLanguage.CHINESE && isTraditional(targetTag)) return false
        return source == target
    }

    /** Languages of a pair that need a downloaded model (English is built into the SDK). */
    internal fun downloadable(source: String, target: String): List<String> =
        listOf(source, target).distinct().filter { it != TranslateLanguage.ENGLISH }

    /** Re-read whether the pair's models are on the device; updates [state]. */
    suspend fun refresh(source: String, target: String) {
        if (_state.value is ModelState.Downloading) return
        _state.value = try {
            if (downloadable(source, target).all { isDownloaded(it) }) ModelState.Ready(source, target)
            else ModelState.NotDownloaded(source, target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ModelState.Failed(source, target, e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Really downloads the pair's models (about 30 MB per language) into app storage. No Wi-Fi
     * requirement: a TV on wired ethernet has no Wi-Fi to require. Runs to completion in the
     * caller's scope (Settings uses appScope, so leaving the page does not stop it); progress is
     * the Downloading state — ML Kit reports no percentage.
     */
    suspend fun downloadModels(source: String, target: String) {
        _state.value = ModelState.Downloading(source, target)
        try {
            val conditions = DownloadConditions.Builder().build()
            for (language in downloadable(source, target)) {
                withTimeout(DOWNLOAD_TIMEOUT_MS) {
                    RemoteModelManager.getInstance()
                        .download(TranslateRemoteModel.Builder(language).build(), conditions)
                        .await()
                }
            }
            _state.value = ModelState.Ready(source, target)
        } catch (e: CancellationException) {
            _state.value = ModelState.NotDownloaded(source, target)
            throw e
        } catch (e: Exception) {
            _state.value = ModelState.Failed(source, target, e.message ?: e.javaClass.simpleName)
        }
    }

    /** Deletes the pair's downloaded models (English is built in and stays). */
    suspend fun deleteModels(source: String, target: String) {
        try {
            for (language in downloadable(source, target)) {
                RemoteModelManager.getInstance()
                    .deleteDownloadedModel(TranslateRemoteModel.Builder(language).build())
                    .await()
            }
            closeClient()
            _state.value = ModelState.NotDownloaded(source, target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = ModelState.Failed(source, target, e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Translates [text] on-device into the app target tag. [packCode] is the recognition pack,
     * used to judge the source language. Already-target text returns unchanged. Throws
     * [IOException] when the language is unsupported or the model is not downloaded yet — it
     * never downloads a model silently during playback.
     */
    suspend fun translate(text: String, packCode: String?, targetTag: String?): String {
        if (text.isBlank()) return text
        val target = mlKitTag(targetTag)
            ?: throw IOException("local translation does not support target language $targetTag")
        val source = detectSourceTag(text, packCode)
            ?: throw IOException("local translation could not tell the source language")
        if (alreadyTarget(text, packCode, targetTag)) return text
        if (source == TranslateLanguage.CHINESE && target == TranslateLanguage.CHINESE) {
            // Simplified → Traditional is a character conversion, no model needed.
            return toTraditional(text)
        }
        for (language in downloadable(source, target)) {
            if (!isDownloaded(language)) {
                throw IOException(
                    "local translation model for $language is not downloaded " +
                        "(Settings → Live translation → Download local translation model)",
                )
            }
        }
        val translator = clientFor(source, target)
        val out = withTimeout(TRANSLATE_TIMEOUT_MS) { translator.translate(text).await() }
        if (out.isNullOrBlank()) throw IOException("local translation returned empty translation")
        return if (target == TranslateLanguage.CHINESE && isTraditional(targetTag)) toTraditional(out) else out
    }

    private suspend fun isDownloaded(language: String): Boolean =
        RemoteModelManager.getInstance()
            .isModelDownloaded(TranslateRemoteModel.Builder(language).build())
            .await() == true

    @Synchronized
    private fun clientFor(source: String, target: String): Translator {
        val pair = source to target
        client?.takeIf { clientPair == pair }?.let { return it }
        closeClient()
        val created = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(source)
                .setTargetLanguage(target)
                .build(),
        )
        client = created
        clientPair = pair
        return created
    }

    @Synchronized
    private fun closeClient() {
        runCatching { client?.close() }
        client = null
        clientPair = null
    }

    /**
     * Simplified → Traditional via the platform ICU transliterator (Android 7+ has
     * android.icu; minSdk is 24). Any failure returns the text unchanged rather than losing
     * the subtitle.
     */
    private fun toTraditional(text: String): String = runCatching {
        android.icu.text.Transliterator.getInstance("Simplified-Traditional").transliterate(text)
    }.getOrDefault(text)

    /** Task → coroutine without the coroutines-play-services dependency. */
    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }

    /** One sentence on-device; past this the hybrid fallback chain takes over (weak boxes). */
    private const val TRANSLATE_TIMEOUT_MS = 4_000L
    private const val DOWNLOAD_TIMEOUT_MS = 10 * 60_000L

    /** ML Kit Translate language tags (TranslateLanguage.fromLanguageTag values). */
    private val SUPPORTED = setOf(
        "af", "ar", "be", "bg", "bn", "ca", "cs", "cy", "da", "de", "el", "en", "eo", "es",
        "et", "fa", "fi", "fr", "ga", "gl", "gu", "he", "hi", "hr", "ht", "hu", "id", "is",
        "it", "ja", "ka", "kn", "ko", "lt", "lv", "mr", "ms", "mt", "nl", "no", "pl", "pt",
        "ro", "ru", "sk", "sl", "sq", "sv", "sw", "ta", "te", "th", "tl", "tr", "uk", "ur",
        "vi", "zh",
    )
}
