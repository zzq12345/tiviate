package app.tiviate.data.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException

/**
 * Google's free key-less translation endpoint, ported from the FongMi custom build
 * (PublicSubtitleTranslationApi.google/readGoogle/isGoogleChallenge + FreeTextTranslation's
 * Chrome user agent): GET translate.googleapis.com/translate_a/single?client=gtx&sl=auto&
 * tl=<code>&dt=t&q=<text>, the reply's [0] is the segment array and each segment's [0] is
 * its translated piece, concatenated in order with nulls skipped. HTTP 429 or a redirect
 * to www.google.com/sorry/ is rate limiting / a challenge and fails as such. It is an
 * unofficial endpoint: no key, but it may rate-limit, challenge or stop working, and a
 * domestic box may not reach Google at all — so the timeouts are short and every failure
 * throws an [AiException] quickly, letting the playback fallback chain move on instead of
 * hanging on a spinner.
 */
internal object GoogleFreeTranslation {

    /** FreeTextTranslation's user agent, unchanged. */
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36 Edg/126.0"

    /**
     * Target language code for gtx. FongMi sends plain "zh" for all Chinese; here the
     * Traditional/Simplified split is kept (gtx accepts zh-TW / zh-CN), every other tag
     * goes as it is.
     */
    internal fun targetCode(tag: String): String = when (tag) {
        "zh-Hant", "zh-TW", "zh-HK", "zh-MO" -> "zh-TW"
        "zh", "zh-Hans", "zh-CN" -> "zh-CN"
        else -> tag
    }

    internal fun request(text: String, tag: String): Request {
        val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", targetCode(tag))
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", text)
            .build()
        return Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
    }

    /** readGoogle, ported: segment pieces concatenated, null pieces skipped. */
    internal fun parse(body: String): String {
        val text = StringBuilder()
        try {
            val segments = JSONArray(body).getJSONArray(0)
            for (i in 0 until segments.length()) {
                val piece = segments.getJSONArray(i).opt(0)
                if (piece == null || piece == org.json.JSONObject.NULL) continue
                if (piece !is String) throw AiException(AiException.Kind.OTHER, "Invalid translation text")
                text.append(piece)
            }
        } catch (e: JSONException) {
            throw AiException(AiException.Kind.OTHER, "Google free translation returned invalid translation")
        }
        if (text.isBlank()) throw AiException(AiException.Kind.OTHER, "Google free translation returned empty translation")
        return text.toString()
    }

    /** isGoogleChallenge, ported: a redirect to www.google.com/sorry/… is the challenge page. */
    internal fun isChallenge(response: Response): Boolean {
        val location = response.header("Location")
        if (!response.isRedirect || location == null) return false
        val target = response.request.url.resolve(location)
        return target != null && target.host == "www.google.com" && target.encodedPath.startsWith("/sorry/")
    }

    suspend fun translate(http: OkHttpClient, text: String, tag: String): String = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext text
        // No redirects (as FongMi's noRedirect client): the /sorry/ redirect must be seen,
        // not followed. Short timeouts: unreachable Google fails fast into the next backend.
        val client = http.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        try {
            client.newCall(request(text, tag)).execute().use { r ->
                if (isChallenge(r)) throw AiException(AiException.Kind.BUSY, "Google translation challenge")
                if (r.code == 429) throw AiException(AiException.Kind.BUSY, "Google free translation HTTP 429")
                if (!r.isSuccessful) throw AiException(AiException.Kind.OTHER, "Google free translation HTTP ${r.code}")
                val body = r.body?.string() ?: throw AiException(AiException.Kind.OTHER, "Google free translation has no body")
                parse(body)
            }
        } catch (e: IOException) {
            throw AiException(AiException.Kind.NETWORK, e.message ?: e.javaClass.simpleName)
        }
    }
}
