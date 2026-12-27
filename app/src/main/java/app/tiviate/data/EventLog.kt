package app.tiviate.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Tiviate's own short diary for bug reports (owner, 4 Dec 2026): what played, which archive links were tried and what
 * the servers answered, syncs and errors. A phone's system log kept only minutes of window noise (GitHub #31), so a
 * report needs this. It stays on the device; logins and link paths are taken out as each line is written.
 *
 * Writing is asynchronous and batched on one background thread: note() is called from the
 * main thread (player callbacks, zap handling) and from sync threads, and the old
 * synchronous append -- open/write/close per line, plus a whole-file read+rewrite once
 * past half the cap, all under a lock -- put disk latency on the zap path itself. The
 * caller now only formats the line and queues it (logcat stays synchronous, so a crash
 * still leaves the last lines there); the writer drains the queue in batches, appends
 * once per batch and rotates at most once per batch. The queue is bounded: a flood
 * drops diary lines rather than growing memory or blocking a caller. [text] waits for
 * the queue to drain first, so a bug report never misses the lines that led to it.
 */
class EventLog(private val dir: File, private val maxBytes: Long = 300_000L) {

    /** Queued entries: a formatted line, or a latch [text] waits on once its batch landed. */
    private val queue = LinkedBlockingQueue<Any>(MAX_QUEUED)
    private val fileLock = Any()

    @Volatile private var writer: Thread? = null

    fun add(area: String, message: String) {
        val line = "${STAMP.get()!!.format(Date())} $area: ${Logs.clean(message).replace('\n', ' ')}\n"
        ensureWriter()
        // Full queue: the diary drops the line (logcat kept it); never block the caller.
        queue.offer(line)
    }

    /** Everything kept, after every line queued so far has landed. */
    fun text(): String {
        ensureWriter()
        val drained = CountDownLatch(1)
        if (queue.offer(drained)) runCatching { drained.await(2, TimeUnit.SECONDS) }
        return synchronized(fileLock) { File(dir, FILE).takeIf { it.exists() }?.readText().orEmpty() }
    }

    private fun ensureWriter() {
        if (writer != null) return
        synchronized(this) {
            if (writer != null) return
            writer = Thread({ writeLoop() }, "tiviate-eventlog").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
                start()
            }
        }
    }

    private fun writeLoop() {
        val batch = ArrayList<Any>()
        while (true) {
            val first = try {
                queue.take()
            } catch (e: InterruptedException) {
                return
            }
            batch.clear()
            batch += first
            // Whatever else is already waiting goes in the same append.
            queue.drainTo(batch, MAX_BATCH - 1)
            val lines = StringBuilder()
            val waiting = ArrayList<CountDownLatch>()
            for (entry in batch) {
                if (entry is CountDownLatch) waiting += entry else lines.append(entry as String)
            }
            if (lines.isNotEmpty()) runCatching {
                synchronized(fileLock) {
                    val file = File(dir, FILE)
                    // Past the limit, the older half goes (whole lines only), at most
                    // once per batch instead of once per line.
                    if (file.length() > maxBytes / 2) {
                        file.writeText(file.readText().takeLast((maxBytes / 4).toInt()).substringAfter('\n'))
                    }
                    file.appendText(lines.toString())
                    // A big batch can jump the cap in one append: trim back at once,
                    // so the file never sits over the limit between batches.
                    if (file.length() > maxBytes) {
                        file.writeText(file.readText().takeLast((maxBytes / 4).toInt()).substringAfter('\n'))
                    }
                }
            }
            waiting.forEach { it.countDown() }
        }
    }

    companion object {
        private const val FILE = "events.log"
        private const val MAX_QUEUED = 2_000
        private const val MAX_BATCH = 256
        private val STAMP = ThreadLocal.withInitial { SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US) }

        @Volatile private var current: EventLog? = null

        fun init(context: Context) { current = EventLog(context.filesDir) }

        /** Writes down what happened, in the app's diary and the system log. */
        fun note(area: String, message: String) {
            android.util.Log.i("Tiviate", "$area: $message")
            current?.add(area, message)
        }

        fun text(): String = current?.text().orEmpty()

        /** Where [problem] reports go (set at start: sent when the viewer turned automatic reports on). */
        @Volatile var onProblem: ((String) -> Unit)? = null

        /** Something that shouldn't happen, written down and, when the viewer allows it, reported (owner, 5 Dec 2026). */
        fun problem(area: String, message: String) {
            note(area, "PROBLEM $message")
            onProblem?.invoke("$area: $message")
        }
    }
}
