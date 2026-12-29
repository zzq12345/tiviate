package app.tiviate.data.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

/**
 * Google free translation, ported from the FongMi custom build's
 * PublicSubtitleTranslationApi / FreeTextTranslation (owner, 30 Dec 2026): the key-less
 * gtx endpoint, GET translate.googleapis.com/translate_a/single?client=gtx&sl=auto&
 * tl=<code>&dt=t&q=<text>. The reply is a JSON array whose [0] is the segment array;
 * each segment's [0] is a piece of the translation and all pieces are joined (null
 * pieces skipped). A 429 or a redirect to www.google.com/sorry/ is rate limiting /
 * a challenge, not a translation, so redirects are not followed and both fail as
 * [AiException.Kind.BUSY]. Unofficial endpoint: it may rate-limit or stop working at
 * any time; every failure throws and the caller's fallback chain takes over.
 */
internal object GoogleFreeTranslation {

    /** The Chrome user agent the FongMi free backends send. */
    internal const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36 Edg/126.0"

    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    private const val TIMEOUT_MS = 10_000L

    /**
     * gtx target code for an app language tag: Traditional/Simplified Chinese keep
     * their distinction (zh-Hant → zh-TW, zh → zh-CN, which gtx supports); every
     * other tag goes as it is.
     */
    internal fun targetCode(tag: String): String = when (tag) {
        "zh-Hant" -> "zh-TW"
        "zh" -> "zh-CN"
        else -> tag
    }

    internal fun request(text: String, tag: String): Request {
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", targetCode(tag))
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", text)
            .build()
        return Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
    }

    /** Joins the translated pieces of a gtx reply; null pieces are skipped. */
    internal fun parse(body: String): String {
        val segments = try {
            JSONArray(body).optJSONArray(0)
        } catch (e: Exception) {
            throw AiException(AiException.Kind.OTHER, "Google free translation returned invalid translation")
        } ?: throw AiException(AiException.Kind.OTHER, "Google free translation returned invalid translation")
        val out = StringBuilder()
        for (i in 0 until segments.length()) {
            val segment = segments.optJSONArray(i) ?: continue
            if (segment.isNull(0)) continue
            val piece = segment.opt(0) as? String
                ?: throw AiException(AiException.Kind.OTHER, "Google free translation returned invalid translation")
            out.append(piece)
        }
        return out.toString()
    }

    /** One sentence through the gtx endpoint; failures throw [AiException]. */
    suspend fun translate(http: OkHttpClient, text: String, tag: String): String = withContext(Dispatchers.IO) {
        // No redirects: a bounce to www.google.com/sorry/ is the challenge page, and
        // following it would hand HTML to the parser instead of failing cleanly.
        val client = http.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        val response = try {
            client.newCall(request(text, tag)).execute()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw AiException(AiException.Kind.NETWORK, e.message ?: e.javaClass.simpleName)
        }
        response.use { r ->
            val location = r.header("Location")
            val challenge = r.isRedirect && location != null &&
                r.request.url.resolve(location)?.let { it.host == "www.google.com" && it.encodedPath.startsWith("/sorry/") } == true
            if (challenge || r.code == 429) {
                throw AiException(AiException.Kind.BUSY, "Google free translation rate limited")
            }
            if (!r.isSuccessful) {
                throw AiException(AiException.Kind.OTHER, "Google free translation HTTP ${r.code}")
            }
            val body = r.body?.string()
                ?: throw AiException(AiException.Kind.OTHER, "Google free translation has no body")
            parse(body).ifBlank {
                throw AiException(AiException.Kind.OTHER, "Google free translation returned empty translation")
            }
        }
    }
}
