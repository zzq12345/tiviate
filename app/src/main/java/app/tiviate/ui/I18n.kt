package app.tiviate.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import org.json.JSONObject

/**
 * Tiviate's menus in the viewer's language. Texts are looked up by their English wording in
 * `assets/i18n/<language>.json`; anything without a translation shows in English.
 */
object I18n {
    /** Languages offered in Settings → General → Language (tag → own name). */
    val LANGUAGES: List<Pair<String, String>> = listOf(
        "ar" to "العربية", "bg" to "Български", "bn" to "বাংলা", "cs" to "Čeština", "da" to "Dansk", "de" to "Deutsch",
        "el" to "Ελληνικά", "en" to "English", "en-US" to "English (US)", "es" to "Español", "fi" to "Suomi", "fr" to "Français", "gu" to "ગુજરાતી",
        "he" to "עברית", "hi" to "हिन्दी", "hr" to "Hrvatski", "hu" to "Magyar", "it" to "Italiano", "ka" to "ქართული",
        "kn" to "ಕನ್ನಡ", "lt" to "Lietuvių", "lv" to "Latviešu", "ml" to "മലയാളം", "mr" to "मराठी", "nb" to "Norsk",
        "nl" to "Nederlands", "pa" to "ਪੰਜਾਬੀ", "pl" to "Polski", "pt-BR" to "Português (Brasil)", "pt-PT" to "Português (Portugal)", "ro" to "Română",
        "ru" to "Русский", "sk" to "Slovenčina", "sl" to "Slovenščina", "sr" to "Српски", "sv" to "Svenska",
        "ta" to "தமிழ்", "te" to "తెలుగు", "tr" to "Türkçe", "uk" to "Українська", "vi" to "Tiếng Việt",
        "zh" to "简体中文", "zh-Hant" to "繁體中文",
    )

    private var table by mutableStateOf<Map<String, String>>(emptyMap())
    var current by mutableStateOf("en")
        private set

    /**
     * The language file for a device language: Brazilian Portuguese in Brazil, European Portuguese elsewhere; American
     * spelling ("program", "favorite") in the US (Reddit), the British one elsewhere; Traditional Chinese for a
     * Hant script or a Taiwan/Hong Kong/Macau device, Simplified Chinese otherwise.
     */
    fun tagFor(locale: Locale): String = when {
        locale.language == "pt" -> if (locale.country == "BR") "pt-BR" else "pt-PT"
        locale.language == "en" && locale.country == "US" -> "en-US"
        locale.language == "zh" ->
            if (locale.script.equals("Hant", ignoreCase = true) || locale.country in setOf("TW", "HK", "MO")) "zh-Hant" else "zh"
        else -> locale.language
    }

    /** The locale dates and times are written in: the chosen language, not the device's. */
    val locale: Locale
        get() = when (current) {
            "zh-Hant" -> Locale.TAIWAN
            "zh" -> Locale.SIMPLIFIED_CHINESE
            else -> Locale.forLanguageTag(current)
        }

    /**
     * The offered tag a stored or restored language means: a backup or another device may
     * carry "zh-TW", "zh_CN", "pt" or "en-GB", and the picker must show the language that
     * is actually in use, not "TV's language". Unknown tags are kept as they are.
     */
    fun normalize(tag: String): String {
        val clean = tag.trim().replace('_', '-')
        LANGUAGES.firstOrNull { it.first.equals(clean, ignoreCase = true) }?.let { return it.first }
        val lower = clean.lowercase()
        return when {
            lower == "iw" -> "he"
            lower == "in" -> "id"
            lower == "zh" || lower.startsWith("zh-hans") || lower in setOf("zh-cn", "zh-sg", "zh-my") -> "zh"
            lower.startsWith("zh") -> "zh-Hant" // zh-TW / zh-HK / zh-MO / zh-Hant-…
            lower == "pt" || lower.startsWith("pt-") -> if (lower == "pt-br") "pt-BR" else "pt-PT"
            lower == "en-us" -> "en-US"
            lower.startsWith("en-") -> "en"
            else -> clean
        }
    }

    /** Loads [tag], or the TV's language when null. */
    fun use(context: Context, tag: String?) {
        val resolved = normalize(tag ?: tagFor(Locale.getDefault()))
        if (resolved == current && table.isNotEmpty()) return
        current = resolved
        table = if (resolved == "en") emptyMap() else load(context, resolved)
    }

    private fun load(context: Context, tag: String): Map<String, String> = runCatching {
        val json = context.assets.open("i18n/$tag.json").bufferedReader().use { it.readText() }
        val obj = JSONObject(json)
        obj.keys().asSequence().associateWith { obj.getString(it) }
    }.getOrDefault(emptyMap())

    fun t(english: String): String {
        table[english]?.let { return app.tiviate.branded(it) }
        // A sync error stored with its detail in it ("Guide download failed: HTTP 404"):
        // the sentence is translated, the detail stays as the server or system said it.
        DOWNLOAD_FAILED.matchEntire(english)?.let { m ->
            val what = table[m.groupValues[1]] ?: m.groupValues[1]
            val detail = m.groupValues[2]
            val http = detail.removePrefix("HTTP ").toIntOrNull()
            val pattern = if (http != null) table["%s download failed: HTTP %d"] else table["%s download failed: %s"]
            if (pattern != null) {
                return app.tiviate.branded(
                    runCatching { if (http != null) pattern.format(what, http) else pattern.format(what, detail) }
                        .getOrDefault(english),
                )
            }
        }
        return app.tiviate.branded(english)
    }

    private val DOWNLOAD_FAILED = Regex("""(.+) download failed: (.+)""")
}

/** Translates an English UI text (see [I18n]). */
fun t(english: String): String = I18n.t(english)

/** Translates a text with %s / %d placeholders, then fills them in. */
fun tf(english: String, vararg args: Any?): String = runCatching { I18n.t(english).format(*args) }.getOrDefault(english.format(*args))
