package app.tiviate.player

import android.content.Context
import android.os.Environment
import app.tiviate.data.EventLog
import com.tvbus.engine.Listener
import com.tvbus.engine.TVCore
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * tvbus:// and sop:// P2P links, resolved through a user-supplied engine
 * library. The app bundles no P2P engine: the user places the engine .so
 * (matching the device ABI) in Download/Xivimate/engine/ and, when the
 * source needs it, a tvbus.json next to it:
 *   {"auth":"https://…","name":"…","pass":"…","domain":"…","broker":"…",
 *    "options":{"key":["value"]}}
 * The engine serves the stream as local HLS; resolve() returns that URL.
 * Without an engine the link is returned unchanged and playback errors as
 * before. rtp://, udp:// and rtsp:// do not come through here (multicast
 * proxy / native player already handle them).
 */
internal object P2pResolver {

    private val schemes = setOf("tvbus", "sop")

    fun isP2p(url: String): Boolean =
        url.substringBefore("://", "").lowercase() in schemes

    @Volatile private var core: TVCore? = null
    @Volatile private var currentUrl: String? = null
    @Volatile private var currentHls: String? = null

    @Synchronized
    fun resolve(context: Context, url: String): String? {
        if (!isP2p(url)) return null
        if (url == currentUrl) currentHls?.let { return it }
        val engine = engineFile() ?: run {
            EventLog.note("P2P", "No engine in Download/Xivimate/engine/, cannot resolve ${url.substringBefore("://")} link")
            return null
        }
        return try {
            val tvcore = core ?: startEngine(context, engine).also { core = it }
            tvcore.stop()
            val latch = CountDownLatch(1)
            var result: String? = null
            var error: String? = null
            listener = object : Listener {
                override fun onInited(result: String?) {}
                override fun onStart(result: String?) {}
                override fun onInfo(result: String?) {}
                override fun onQuit(result: String?) {}
                override fun onPrepared(r: String?) {
                    val hls = runCatching { JSONObject(r ?: "").optString("hls") }.getOrNull()
                    if (!hls.isNullOrEmpty()) {
                        result = hls
                        latch.countDown()
                    }
                }
                override fun onStop(r: String?) {
                    val errno = runCatching { JSONObject(r ?: "").optString("errno") }.getOrNull()
                    if (!errno.isNullOrEmpty() && errno.startsWith("-")) {
                        error = errno
                        latch.countDown()
                    }
                }
            }
            tvcore.listener(listener)
            tvcore.start(url)
            if (!latch.await(30, TimeUnit.SECONDS)) {
                EventLog.note("P2P", "Engine timed out resolving link")
                tvcore.stop()
                return null
            }
            val hls = result
            if (hls == null || hls.startsWith("-")) {
                EventLog.note("P2P", "Engine failed: ${error ?: hls ?: "no result"}")
                currentUrl = null; currentHls = null
                null
            } else {
                EventLog.note("P2P", "Resolved to local HLS")
                currentUrl = url; currentHls = hls
                hls
            }
        } catch (e: Throwable) {
            EventLog.note("P2P", "Engine error: ${e.message}")
            null
        }
    }

    @Volatile private var listener: Listener? = null

    @Synchronized
    fun stop() {
        currentUrl = null
        currentHls = null
        runCatching { core?.stop() }
    }

    private fun engineDir(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Xivimate/engine")

    private fun engineFile(): File? {
        val dir = engineDir()
        if (!dir.isDirectory) return null
        val preferred = listOf("libtvcore.so", "tvbus.so", "libtvbus.so")
        for (name in preferred) {
            val f = File(dir, name)
            if (f.isFile && f.length() > 0) return f
        }
        return dir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".so", ignoreCase = true) }
    }

    private fun startEngine(context: Context, engine: File): TVCore {
        val tvcore = TVCore(engine.absolutePath)
        val config = runCatching {
            val f = File(engineDir(), "tvbus.json")
            if (f.isFile) JSONObject(f.readText()) else null
        }.getOrNull()
        if (config != null) {
            tvcore.auth(config.optString("auth"))
                .name(config.optString("name"))
                .pass(config.optString("pass"))
                .domain(config.optString("domain"))
                .broker(config.optString("broker"))
            config.optJSONObject("options")?.let { options ->
                for (key in options.keys()) {
                    val values = options.optJSONArray(key)
                    val list = mutableListOf<String>()
                    if (values != null) for (i in 0 until values.length()) list += values.optString(i)
                    else list += options.optString(key)
                    tvcore.option(key, list)
                }
            }
        }
        tvcore.serv(0).play(8902).mode(1).init(context.applicationContext)
        EventLog.note("P2P", "Engine started: ${engine.name}")
        return tvcore
    }
}
