package app.tiviate.data.ai

import app.tiviate.data.Labelled
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Subtitle translation backend (owner screenshot, 26 Dec 2026): the on-device ML Kit model
 * first (28 Dec, see LocalTranslation), then free key-less web endpoints, or the AI service.
 * LOCAL_OFFLINE is the default (hybrid mode, 28 Dec): during playback its failure falls back
 * to Google free and then the custom AI model; see SubtitleTranslator.
 */
enum class TranslationBackend(override val english: String) : Labelled {
    LOCAL_OFFLINE("Local offline translation"),
    GOOGLE("Google free"),
    YOUDAO("Youdao free"),
    BING("Bing free"),
    DEEPL("DeepL free"),
    TENCENT("Tencent free"),
    MYMEMORY("MyMemory free"),
    AI("AI service"),
}

/**
 * Key-free translation through unofficial public web endpoints (ported from the FongMi custom
 * build's FreeTextTranslation): no key, but they may rate-limit, challenge or stop working.
 * Every failure throws; the caller shows the recognised original. Blocking; call off-main.
 */
object FreeTranslation {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36 Edg/126.0"
    @Volatile private var bingToken: String? = null
    @Volatile private var bingTokenAt = 0L

    fun translate(http: OkHttpClient, backend: TranslationBackend, text: String, targetTag: String): String {
        if (text.isBlank()) return text
        val client = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
        return when (backend) {
            TranslationBackend.GOOGLE -> google(client, text, targetTag)
            TranslationBackend.YOUDAO -> youdao(client, text)
            TranslationBackend.BING -> bing(client, text, targetTag)
            TranslationBackend.DEEPL -> deepl(client, text, targetTag)
            TranslationBackend.TENCENT -> tencent(client, text, targetTag)
            TranslationBackend.MYMEMORY -> myMemory(client, text, targetTag)
            TranslationBackend.AI -> throw IOException("AI backend is not a free endpoint")
            TranslationBackend.LOCAL_OFFLINE -> throw IOException("local offline backend is not a free endpoint")
        }.ifBlank { throw IOException("${backend.name} returned empty translation") }
    }

    /** Per-backend target code; app tags are like zh / zh-Hant / en / ja. */
    internal fun targetCode(backend: TranslationBackend, tag: String): String {
        val traditional = tag.equals("zh-Hant", true) || tag.equals("zh-TW", true) || tag.equals("zh-HK", true)
        val chinese = traditional || tag.startsWith("zh", true)
        if (!chinese) return when (backend) {
            TranslationBackend.DEEPL -> tag.substringBefore('-').uppercase()
            else -> tag.substringBefore('-').lowercase()
        }
        return when (backend) {
            TranslationBackend.BING -> if (traditional) "zh-Hant" else "zh-Hans"
            TranslationBackend.DEEPL -> if (traditional) "ZH-HANT" else "ZH"
            TranslationBackend.YOUDAO -> if (traditional) "zh-CHT" else "zh-CHS"
            TranslationBackend.GOOGLE, TranslationBackend.MYMEMORY -> if (traditional) "zh-TW" else "zh-CN"
            TranslationBackend.LOCAL_OFFLINE, TranslationBackend.AI, TranslationBackend.TENCENT -> "zh"
        }
        }
    }

    private fun execute(client: OkHttpClient, request: Request, name: String): String {
        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("$name HTTP ${r.code}")
            return r.body?.string() ?: throw IOException("$name has no body")
        }
    }

    private fun google(client: OkHttpClient, text: String, tag: String): String {
        val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx").addQueryParameter("sl", "auto")
            .addQueryParameter("tl", targetCode(TranslationBackend.GOOGLE, tag))
            .addQueryParameter("dt", "t").addQueryParameter("q", text).build()
        val root = JSONArray(execute(client, Request.Builder().url(url).header("User-Agent", UA).build(), "Google"))
        val segments = root.getJSONArray(0)
        return buildString { for (i in 0 until segments.length()) append(segments.getJSONArray(i).optString(0)) }
    }

    private fun myMemory(client: OkHttpClient, text: String, tag: String): String {
        if (text.toByteArray(Charsets.UTF_8).size > 500) throw IOException("MyMemory subtitle exceeds the request limit")
        val url = "https://api.mymemory.translated.net/get".toHttpUrl().newBuilder()
            .addQueryParameter("q", text)
            .addQueryParameter("langpair", "autodetect|" + targetCode(TranslationBackend.MYMEMORY, tag)).build()
        val root = JSONObject(execute(client, Request.Builder().url(url).header("User-Agent", UA).build(), "MyMemory"))
        val status = root.optInt("responseStatus")
        if (status != 200) throw IOException("MyMemory status $status")
        return root.getJSONObject("responseData").optString("translatedText")
    }

    private fun youdao(client: OkHttpClient, text: String): String {
        // The free endpoint auto-detects and translates into Chinese (FongMi behaviour).
        val request = Request.Builder().url("https://fanyi.youdao.com/translate?doctype=json&type=AUTO")
            .header("User-Agent", UA).header("Referer", "https://fanyi.youdao.com/")
            .post(FormBody.Builder().add("i", text).build()).build()
        val rows = JSONObject(execute(client, request, "Youdao")).getJSONArray("translateResult")
        return buildString {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONArray(i)
                for (j in 0 until row.length()) append(row.getJSONObject(j).optString("tgt"))
            }
        }
    }

    private fun bing(client: OkHttpClient, text: String, tag: String): String {
        var token = bingToken
        if (token.isNullOrEmpty() || System.currentTimeMillis() - bingTokenAt > 8 * 60_000L) {
            token = execute(client, Request.Builder().url("https://edge.microsoft.com/translate/auth").header("User-Agent", UA).build(), "Bing auth").trim()
            if (token.isEmpty()) throw IOException("Bing auth returned no token")
            bingToken = token; bingTokenAt = System.currentTimeMillis()
        }
        val payload = JSONArray().put(JSONObject().put("Text", text)).toString()
        val url = "https://api-edge.cognitive.microsofttranslator.com/translate?to=" +
            targetCode(TranslationBackend.BING, tag) + "&api-version=3.0"
        val request = Request.Builder().url(url).header("User-Agent", UA)
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody("application/json".toMediaType())).build()
        return try {
            JSONArray(execute(client, request, "Bing")).getJSONObject(0)
                .getJSONArray("translations").getJSONObject(0).optString("text")
        } catch (e: Exception) { bingToken = null; throw e }
    }

    private fun deepl(client: OkHttpClient, text: String, tag: String): String {
        val body = JSONObject()
            .put("jsonrpc", "2.0").put("method", "LMT_handle_texts").put("id", 1)
            .put("params", JSONObject()
                .put("texts", JSONArray().put(JSONObject().put("text", text)))
                .put("splitting", "newlines")
                .put("lang", JSONObject().put("source_lang_user_selected", "auto")
                    .put("target_lang", targetCode(TranslationBackend.DEEPL, tag))))
        val request = Request.Builder().url("https://www2.deepl.com/jsonrpc").header("User-Agent", UA)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val translated = JSONObject(execute(client, request, "DeepL")).getJSONObject("result")
            .getJSONArray("texts").getJSONObject(0).optString("text")
        if (translated.contains("older version of DeepL")) throw IOException("DeepL free endpoint rejected the request")
        return translated
    }

    private fun tencent(client: OkHttpClient, text: String, tag: String): String {
        val body = JSONObject()
            .put("header", JSONObject().put("fn", "auto_translation")
                .put("client_key", "browser-chrome-126.0.0-Windows_10-" + System.nanoTime().toString(16) + "-" + System.currentTimeMillis()))
            .put("type", "plain").put("model_category", "normal").put("text_domain", "general")
            .put("source", JSONObject().put("lang", "auto").put("text_list", JSONArray().put(text)))
            .put("target", JSONObject().put("lang", targetCode(TranslationBackend.TENCENT, tag)))
        val request = Request.Builder().url("https://transmart.qq.com/api/imt").header("User-Agent", UA)
            .header("Referer", "https://transmart.qq.com/")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val root = JSONObject(execute(client, request, "Tencent"))
        return firstString(root) ?: throw IOException("Tencent returned empty translation")
    }

    private fun firstString(value: Any?): String? = when (value) {
        is String -> value.takeIf { it.isNotBlank() }
        is JSONArray -> (0 until value.length()).firstNotNullOfOrNull { firstString(value.opt(it)) }
        is JSONObject -> listOf("auto_translation", "translation", "translatedText")
            .firstNotNullOfOrNull { firstString(value.opt(it)) }
        else -> null
    }
}
