package app.tiviate.data

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import app.tiviate.BuildConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "Send logs" (Settings → About): Tiviate's own recent log as a text file, with logins taken out, to attach to a bug report. */
object Logs {
    private val USER_INFO = Regex("""(://)[^/\s@"'<>]+@""")
    private val LINK = Regex("""\b([a-z][a-z0-9+.-]*://[^/\s"'<>?#]+)[^\s"'<>]*""", RegexOption.IGNORE_CASE)
    private val SECRET = Regex("""(?i)\b(user(?:name)?|pass(?:word)?|mac|token|key)=([^&\s"'<>]+)""")

    /** Links keep only their scheme and server (paths and queries can hold a login); `password=…`-style values are masked. */
    fun clean(text: String): String = text
        .replace(USER_INFO, "$1")
        .replace(LINK, "$1/…")
        .replace(SECRET, "$1=•••")

    private const val CRASH = "last-crash.txt"

    /** A link as the log names it (archive forms, GitHub #31/#47): its file and query, number values (times) only; never server, path or login. */
    fun archiveForm(url: String): String {
        val file = url.substringBefore('?').trimEnd('/').substringAfterLast('/')
        val query = url.substringAfter('?', "").ifEmpty { return file }
        return file + "?" + query.split('&').joinToString("&") { p ->
            if (p.substringAfter('=', "").all { it.isDigit() || it == '-' }) p else p.substringBefore('=') + "=•••"
        }
    }

    /**
     * A crash's error, kept on the device (logins taken out) for the next Send logs: after a restart the log no longer
     * has it (an imd-tv idea, 0.7.4). Nothing is sent anywhere by itself.
     */
    fun keepCrash(dir: File, e: Throwable, version: String, atMs: Long) {
        val text = clean("${app.tiviate.APP_NAME} $version crashed at ${java.util.Date(atMs)} (${heap()})\n" + e.stackTraceToString()).take(100_000)
        runCatching { File(dir, CRASH).writeText(text) }
        // Also where the viewer can actually reach it with a file manager when the app
        // will not open at all (startup crash on phone/TV/box, 30 Dec 2026): the public
        // Download/Xivimate folder (writable with all-files access / on older Android)
        // and, in keepCrashes below, the app-specific Download folder, which always is.
        runCatching {
            val downloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            File(downloads, "Xivimate").apply { mkdirs() }.resolve("xivimate-crash.txt").writeText(text)
        }
        writeFallback(context, name, text)
    }

    /**
     * Startup breadcrumb in Download (same reachable places as the crash file): each
     * stage overwrites xivimate-startup.txt, so after a startup crash the last stage
     * written says how far the process got -- "attachBaseContext" alone means a
     * ContentProvider died before Application.onCreate (the ORT telemetry provider
     * did exactly that), "graph ready" means the crash is in the first screen.
     */
    internal fun writeFallback(context: Context, name: String, text: String) {
        runCatching { context.getExternalFilesDir(null)?.let { File(it, name).writeText(text) } }
    }

    fun breadcrumb(context: Context, stage: String) {
        val text = "${app.tiviate.APP_NAME} ${BuildConfig.VERSION_NAME} start stage: $stage at ${java.util.Date()}\n" +
            "Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL} · ${context.packageName}\n"
        runCatching {
            val downloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            File(downloads, "Xivimate").apply { mkdirs() }.resolve("xivimate-startup.txt").writeText(text)
        }
        runCatching {
            context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)?.resolve("xivimate-startup.txt")?.writeText(text)
        }
        runCatching { File(context.filesDir, "startup-stage.txt").writeText(text) }
    }

    // Fire TV crashes ran out of the heap (reports 280, 289) or the disk (SQLITE_FULL) and no report said how close it was.
    private fun heap(): String = Runtime.getRuntime().let { "heap ${(it.totalMemory() - it.freeMemory()) / MB} of ${it.maxMemory() / MB} MB" }

    internal fun resources(context: Context): String =
        "${heap()} · storage free ${context.filesDir.usableSpace / MB} MB · database ${context.getDatabasePath("tiviate.db").length() / MB} MB"

    private const val MB = 1024L * 1024L

    // An empty file (its write cut off by a full disk or a kill) is no crash: it sent empty crash reports (0.8.0).
    fun lastCrash(dir: File): String? = File(dir, CRASH).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }

    fun forgetCrash(dir: File) {
        File(dir, CRASH).delete()
    }

    @Volatile private var crashHandlerInstalled = false

    /**
     * At start: a crash is written down before the app closes, then handled as before.
     * Installed from TiviateApp.attachBaseContext, i.e. before ContentProviders run and
     * before Application.onCreate: a provider dying at startup (ORT telemetry loading
     * its native library) used to crash with no log anywhere the viewer could reach.
     * Idempotent, so the old onCreate call site stays harmless.
     */
    fun keepCrashes(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val appContext = context.applicationContext ?: context
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            keepCrash(appContext.filesDir, e, BuildConfig.VERSION_NAME, System.currentTimeMillis())
            // App-specific Download folder: always writable, no permission needed
            // (Android/data/<package>/files/Download/xivimate-crash.txt).
            runCatching {
                val text = lastCrash(appContext.filesDir) ?: clean(e.stackTraceToString()).take(100_000)
                appContext.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
                    ?.resolve("xivimate-crash.txt")?.writeText(text)
            }
            before?.uncaughtException(thread, e)
        }
    }

    /**
     * The report: version and device, the last crash, Tiviate's own events (what played, archive links tried, syncs) and
     * the end of the system log, all with logins taken out. [maxSystemLog] keeps a sent report small.
     */
    suspend fun reportText(context: Context, maxSystemLog: Int = 500_000): String = withContext(Dispatchers.IO) {
        val crash = lastCrash(context.filesDir)
        val log = runCatching {
            ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${android.os.Process.myPid()}")
                .redirectErrorStream(true).start().inputStream.bufferedReader().use { it.readText() }
        }.getOrDefault("")
        "${app.tiviate.APP_NAME} ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}\n${resources(context)}\n\n" +
            (crash?.let { "Last crash:\n$it\n\n" } ?: "") +
            "${app.tiviate.APP_NAME} events:\n${EventLog.text()}\n\nSystem log:\n" + clean(log).takeLast(maxSystemLog)
    }

    /** Opens the share sheet with the log (and the last crash, once); false when the log couldn't be written or nothing can receive it. */
    suspend fun share(context: Context): Boolean {
        val text = reportText(context)
        val file = withContext(Dispatchers.IO) {
            runCatching { File(context.cacheDir, "logs").apply { mkdirs() }.resolve("tiviate-log.txt").apply { writeText(text) } }.getOrNull()
        } ?: return false
        forgetCrash(context.filesDir)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "${app.tiviate.APP_NAME} log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The share sheet reads the file too, for its preview: without the grant it logged "Permission Denial" (TOX3 report).
            .apply { clipData = android.content.ClipData.newRawUri("", uri) }
        return runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
