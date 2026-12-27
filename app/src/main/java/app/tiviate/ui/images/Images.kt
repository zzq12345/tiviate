package app.tiviate.ui.images

import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import kotlinx.coroutines.asCoroutineDispatcher
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/** Some logo/CDN hosts reject non-browser clients, so images are fetched with a browser-like User-Agent. */
val IMAGE_USER_AGENT = "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

/**
 * Its own connection pool and dispatcher, always presenting a browser User-Agent: logo fetches
 * used to share the app pool, so a grid of logos evicted the idle playlist/guide connections a
 * zap or a sync then re-handshook for. Short timeouts so a dead logo URL falls through to the
 * next candidate quickly instead of leaving a tile empty.
 */
fun imageHttpClient(http: OkHttpClient): OkHttpClient = http.newBuilder()
    // Its own dispatcher (above), with room for a poster/logo grid from one host:
    // OkHttp's default five per host queued the rest of a grid behind the first
    // five even when the network was idle. The TV fetcher threads still bound
    // how many actually run there; phones use the wider lane.
    .dispatcher(Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = 10 })
    .connectionPool(okhttp3.ConnectionPool(5, 5, java.util.concurrent.TimeUnit.MINUTES))
    .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
    .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
    .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", IMAGE_USER_AGENT).build()) }
    .build()

/**
 * TV logo fetch/decode: two background-priority threads of their own (not the sync threads, so a
 * guide parse never queues logos and logos never queue a parse).
 */
private val tvImageDispatcher by lazy {
    java.util.concurrent.Executors.newFixedThreadPool(2) { r ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            r.run()
        }, "tiviate-images").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}

/** A device that gives apps 256 MB or less (most TV sticks and boxes). */
fun lowMemory(context: Context): Boolean {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    return am.isLowRamDevice || am.memoryClass <= 256
}

fun buildImageLoader(context: Context, http: OkHttpClient): ImageLoader {
    val imageHttp = imageHttpClient(http)
    return ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { imageHttp }))
            add(SvgDecoder.Factory())
        }
        // TV (low-end boxes): logos fetch/decode two at a time at background priority, so a fast
        // scroll's worth of logo decodes never competes with focus movement; a smaller memory
        // cache leaves RAM for the guide. Phones keep Coil's defaults. Report 433 (224 MB for
        // apps, out of memory): a quarter of that in pictures left too little on small TVs.
        .apply {
            if (app.tiviate.BuildConfig.FORM_FACTOR == "tv") {
                fetcherCoroutineContext(tvImageDispatcher)
                decoderCoroutineContext(tvImageDispatcher)
            }
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, when {
                    lowMemory(context) -> 0.12
                    app.tiviate.BuildConfig.FORM_FACTOR == "tv" -> 0.15
                    else -> 0.25
                })
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("images").toOkioPath())
                .maxSizeBytes(250L * 1024 * 1024)
                .build()
        }
        .crossfade(false)
        .apply { if (app.tiviate.BuildConfig.DEBUG) logger(coil3.util.DebugLogger()) }
        .build()
}
