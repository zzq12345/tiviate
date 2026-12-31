package app.tiviate.data.ai

import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Tencent free and Doubao free (Volcengine) translation (owner, 31 Dec 2026): two more
 * key-less web endpoints beside Google free, for boxes where Google is unreachable.
 * Tencent is TranSmart's interactive-translation endpoint (transmart.qq.com/api/imt,
 * POST JSON header/source/target, reply in auto_translation); the old Tencent Translator
 * (fanyi.qq.com) service is shut down and is not used. Doubao's own web translation needs
 * a signed-in cookie, which a TV cannot keep, so this uses the Volcengine channel inside
 * it instead: translate.volcengine.com/crx/translate/v1/ (POST source_language /
 * target_language / text, reply in translation), no sign-in. Both are unofficial
 * endpoints: they may rate-limit or stop working at any time, so failures throw
 * [AiException] and the playback chain falls back to Google free, then the custom large
 * model; the one-click test proves the chosen one itself.
 */
private const val FREE_TRANSLATION_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36 Edg/126.0"

object TencentFreeTranslation {


    /** TranSmart target code: Traditional keeps zh-TW, Simplified is zh, regions drop. */
    internal fun targetCode(tag: String?): String {
        val t = tag?.trim().orEmpty()
        return when {
            t.isEmpty() -> "en"
            t.equals("zh-Hant", true) || t.equals("zh-TW", true) ||
                t.equals("zh-HK", true) || t.equals("zh-MO", true) -> "zh-TW"
            t.startsWith("zh", true) -> "zh"
            t.equals("nb", true) -> "no"
            else -> t.substringBefore('-').lowercase()
        }
    }

    /** Source code from the recognition pack; TranSmart wants a named source language. */
    internal fun sourceCode(packCode: String?): String = when (packCode?.trim()?.lowercase()) {
        "zh-en" -> "en"
        "yue", "zh" -> "zh"
        null, "" -> "en"
        else -> packCode.trim().lowercase().substringBefore('-')
    }

    internal fun requestBody(text: String, packCode: String?, targetTag: String?): String =
        JSONObject()
            .put(
                "header",
                JSONObject()
                    .put("fn", "auto_translation")
                    .put("session", "")
                    .put("auth", "")
                    .put(
                        "client_key",
                        "browser-chrome-${UUID.randomUUID()}-${System.currentTimeMillis()}",
                    )
                    .put("user", ""),
            )
            .put("type", "plain")
            .put("model_category", "normal")
            .put("text_domain", "")
            .put(
                "source",
                JSONObject().put("lang", sourceCode(packCode))
                    .put("text_list", JSONArray().put(text)),
            )
            .put("target", JSONObject().put("lang", targetCode(targetTag)))
            .toString()

    internal fun request(text: String, packCode: String?, targetTag: String?): Request =
        Request.Builder()
            .url("https://transmart.qq.com/api/imt")
            .header("User-Agent", FREE_TRANSLATION_USER_AGENT)
            .header("Origin", "https://transmart.qq.com")
            .header("Referer", "https://transmart.qq.com/")
            .post(requestBody(text, packCode, targetTag).toRequestBody(JSON))
            .build()

    /** The translation out of a TranSmart reply: auto_translation pieces joined in order. */
    internal fun parseResponse(body: String): String {
        val root = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw AiException(AiException.Kind.OTHER, "Tencent free translation returned invalid translation")
        }
        val ret = root.optJSONObject("header")?.optString("ret_code").orEmpty()
        if (ret.isNotEmpty() && ret != "succ") {
            throw AiException(AiException.Kind.OTHER, "Tencent free translation failed ($ret)")
        }
        val pieces = root.optJSONArray("auto_translation")
            ?: throw AiException(AiException.Kind.OTHER, "Tencent free translation returned invalid translation")
        val out = StringBuilder()
        for (i in 0 until pieces.length()) {
            val piece = pieces.opt(i)
            if (piece == JSONObject.NULL) continue
            if (piece !is String) {
                throw AiException(AiException.Kind.OTHER, "Tencent free translation returned invalid translation")
            }
            out.append(piece)
        }
        return out.toString().ifBlank {
            throw AiException(AiException.Kind.OTHER, "Tencent free translation returned empty translation")
        }
    }

    suspend fun translate(http: OkHttpClient, text: String, packCode: String?, targetTag: String?): String {
        if (text.isBlank()) return text
        return post(http, request(text, packCode, targetTag), "Tencent free translation", ::parseResponse)
    }
}

object VolcengineFreeTranslation {

    /** Volcengine target code: Traditional is zh-Hant, Simplified zh, regions drop. */
    internal fun targetCode(tag: String?): String {
        val t = tag?.trim().orEmpty()
        return when {
            t.isEmpty() -> "en"
            t.equals("zh-Hant", true) || t.equals("zh-TW", true) ||
                t.equals("zh-HK", true) || t.equals("zh-MO", true) -> "zh-Hant"
            t.startsWith("zh", true) -> "zh"
            t.equals("nb", true) -> "no"
            else -> t.substringBefore('-').lowercase()
        }
    }

    internal fun requestBody(text: String, targetTag: String?): String =
        JSONObject()
            .put("source_language", "auto")
            .put("target_language", targetCode(targetTag))
            .put("text", text)
            .toString()

    internal fun request(text: String, targetTag: String?): Request =
        Request.Builder()
            .url("https://translate.volcengine.com/crx/translate/v1/")
            .header("User-Agent", FREE_TRANSLATION_USER_AGENT)
            .post(requestBody(text, targetTag).toRequestBody(JSON))
            .build()

    /** The translation out of a Volcengine reply; a non-zero base_resp status is a failure. */
    internal fun parseResponse(body: String): String {
        val root = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw AiException(AiException.Kind.OTHER, "Doubao free translation returned invalid translation")
        }
        val base = root.optJSONObject("base_resp")
        if (base != null && base.optInt("status_code", 0) != 0) {
            throw AiException(
                AiException.Kind.OTHER,
                "Doubao free translation failed (${base.optString("status_message")})",
            )
        }
        return root.optString("translation").ifBlank {
            throw AiException(AiException.Kind.OTHER, "Doubao free translation returned empty translation")
        }
    }

    suspend fun translate(http: OkHttpClient, text: String, targetTag: String?): String {
        if (text.isBlank()) return text
        return post(http, request(text, targetTag), "Doubao free translation", ::parseResponse)
    }
}

private val JSON = "application/json; charset=utf-8".toMediaType()

/** One POST, no redirect chasing and no retry: a failure must reach the fallback chain. */
private suspend fun post(
    http: OkHttpClient,
    request: Request,
    name: String,
    parse: (String) -> String,
): String {
    val client = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(8_000L, TimeUnit.MILLISECONDS)
        .build()
    return withContext(Dispatchers.IO) {
        val response = try {
            client.newCall(request).execute()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw AiException(AiException.Kind.NETWORK, e.message ?: e.javaClass.simpleName)
        }
        response.use { r ->
            when {
                r.code == 429 ->
                    throw AiException(AiException.Kind.BUSY, "$name rate limited (HTTP 429)")
                !r.isSuccessful ->
                    throw AiException(AiException.Kind.OTHER, "$name HTTP ${r.code}")
                else -> parse(r.body?.string().orEmpty())
            }
        }
    }
}
