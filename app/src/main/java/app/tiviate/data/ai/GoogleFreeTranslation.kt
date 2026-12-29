package app.tiviate.data.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException

/**
 * Google free translation (owner, 30 Dec 2026), ported from the FongMi custom build's
 * PublicSubtitleTranslationApi / FreeTextTranslation: the key-less gtx endpoint,
 * GET translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=<code>&dt=t&q=<text>,
 * with that build's Chrome user agent. The reply is a JSON array whose [0] is the segment
 * array; each segment's [0] is a piece of the translation and all pieces are joined (null
 * pieces skipped). Redirects are not followed: a redirect to www.google.com/sorry/ is the
 * rate-limit challenge and fails, as does HTTP 429 — both throw [AiException] so the
 * playback fallback chain (and the one-click test) can tell. Unofficial endpoint: it may
 * rate-limit or stop working at any time; nothing here retries or dresses a failure up.
 */
object GoogleFreeTranslation {

    /** The FongMi build's Chrome UA for its free endpoints. */
    internal const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36 Edg/126.0"

    private const val TIMEOUT_MS = 8_000L

    /**
     * Target code for the gtx endpoint: Traditional Chinese keeps its own code (zh-TW) and
     * Simplified is zh-CN — gtx tells them apart, unlike the FongMi build's single "zh".
     * Every other app tag is passed as-is.
     */
    internal fun targetCode(tag: String?): String {
        val t = tag?.trim().orEmpty()
        return when {
            t.isEmpty() -> "en"
            t.equals("zh-Hant", true) || t.equals("zh-TW", true) ||
                t.equals("zh-HK", true) || t.equals("zh-MO", true) -> "zh-TW"
            t.startsWith("zh", true) -> "zh-CN"
            else -> t
        }
    }

    /** The gtx request for [text] into [targetTag], exactly the FongMi build's query shape. */
    internal fun request(text: String, targetTag: String?): Request {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("translate.googleapis.com")
            .addPathSegments("translate_a/single")
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", targetCode(targetTag))
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", text)
            .build()
        return Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
    }

    /** True when [response] is Google's rate-limit challenge redirect (www.google.com/sorry/). */
    internal fun isChallenge(response: Response): Boolean {
        val location = response.header("Location") ?: return false
        if (!response.isRedirect) return false
        val target = response.request.url.resolve(location) ?: return false
        return target.host == "www.google.com" && target.encodedPath.startsWith("/sorry/")
    }

    /**
     * The translation out of a gtx reply body: [0] is the segment array, each segment's [0]
     * a piece of the translation, joined in order with null pieces skipped. Anything else —
     * not JSON, no segments, a non-string piece, an empty result — throws [AiException].
     */
    internal fun parseResponse(body: String): String {
        val segments = try {
            JSONArray(body).optJSONArray(0)
        } catch (e: JSONException) {
            throw AiException(AiException.Kind.OTHER, "Google free translation returned invalid translation")
        } ?: throw AiException(AiException.Kind.OTHER, "Google free translation returned invalid translation")
        val out = StringBuilder()
        for (i in 0 until segments.length()) {
            val piece = segments.optJSONArray(i)?.opt(0) ?: continue
            if (piece == org.json.JSONObject.NULL) continue
            if (piece !is String) {
                throw AiException(AiException.Kind.OTHER, "Google free translation returned invalid translation")
            }
            out.append(piece)
        }
        return out.toString().ifBlank {
            throw AiException(AiException.Kind.OTHER, "Google free translation returned empty translation")
        }
    }

    /** Translates [text] into [targetTag]; throws [AiException] on any failure. */
    suspend fun translate(http: OkHttpClient, text: String, targetTag: String?): String {
        if (text.isBlank()) return text
        // No redirect following (the FongMi build's noRedirect client): the sorry/ challenge
        // must surface as a failure, not be chased into a captcha page.
        val client = http.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        return withContext(Dispatchers.IO) {
            val response = try {
                client.newCall(request(text, targetTag)).execute()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw AiException(AiException.Kind.NETWORK, e.message ?: e.javaClass.simpleName)
            }
            response.use { r ->
                when {
                    isChallenge(r) ->
                        throw AiException(AiException.Kind.BUSY, "Google translation challenge")
                    r.code == 429 ->
                        throw AiException(AiException.Kind.BUSY, "Google free translation rate limited (HTTP 429)")
                    !r.isSuccessful ->
                        throw AiException(AiException.Kind.OTHER, "Google free translation HTTP ${r.code}")
                    else -> parseResponse(r.body?.string().orEmpty())
                }
            }
        }
    }
}
