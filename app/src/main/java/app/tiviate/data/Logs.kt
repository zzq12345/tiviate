package app.tiviate.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.tiviate.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "Send logs" (Settings → About): Tiviate's own recent log as a text file, with logins taken out, to attach to a bug report. */
object Logs {
    @Volatile private var crashHandlerInstalled = false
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
    /** The crash file's name in Download/<app>/: sortable, and the newest is the last one. */
    fun crashFileName(atMs: Long): String =
        "xivimate-crash-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(atMs)) + ".txt"

    /** The whole crash report as text: build, device, thread, stack; logins taken out. */
    fun crashText(e: Throwable, version: String, atMs: Long, threadName: String = ""): String = clean(
        "${app.tiviate.APP_NAME} $version (${BuildConfig.APPLICATION_ID}, ${BuildConfig.FORM_FACTOR}/${BuildConfig.AVS2_ROUTE}) " +
            "crashed at ${Date(atMs)} on thread $threadName (${heap()})\n" +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            e.stackTraceToString(),
    ).take(100_000)

    fun keepCrash(dir: File, e: Throwable, version: String, atMs: Long) {
        runCatching { File(dir, CRASH).writeText(crashText(e, version, atMs)) }
    }

    /**
     * The crash report where a file manager finds it without the app opening first:
     * Download/<app>/xivimate-crash-<time>.txt (Documents if Download is refused, as
     * backups go), else the app's own external Download folder. Best effort only:
     * a crash handler must never throw or hang on its own report.
     */
    fun saveCrashToDownloads(context: Context, text: String, atMs: Long): String? {
        val name = crashFileName(atMs)
        runCatching {
            return app.tiviate.data.backup.BackupFiles.saveFile(context, name, "text/plain") {
                it.write(text.toByteArray())
            }
        }
        return runCatching {
            val dir = File(
                context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: return null,
                app.tiviate.APP_NAME,
            ).apply { mkdirs() }
            File(dir, name).writeText(text)
            "Android/data/${context.packageName}/files/Download/${app.tiviate.APP_NAME}/$name"
        }.getOrNull()
    }

    // Fire TV crashes ran out of the heap (reports 280, 289) or the disk (SQLITE_FULL) and no report said how close it was.
    private fun heap(): String = Runtime.getRuntime().let { "heap ${(it.totalMemory() - it.freeMemory()) / MB} of ${it.maxMemory() / MB} MB" }

    internal fun resources(context: Context): String =
        "${heap()} · storage free ${context.filesDir.usableSpace / MB} MB · database ${context.getDatabasePath("tiviate.db").length() / MB} MB"

    private const val MB = 1024L * 1024L

    // An empty file (its write cut off by a full disk or a kill) is no crash: it sent empty crash reports (0.8.0).
    fun lastCrash(dir: File): String? = runCatching {
        File(dir, CRASH).takeIf { it.isFile && it.length() in 1..200_000 }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun forgetCrash(dir: File) {
        File(dir, CRASH).delete()
    }

    /**
     * At start: a crash is written down before the app closes, then handled as before.
     * Two copies: the app's own last-crash.txt (the next start offers to send it) and
     * Download/<app>/xivimate-crash-<time>.txt with the event diary's tail, so a build
     * that cannot even open still leaves a report the viewer can find and send.
     */
    /**
     * Writes [text] to Download/<app>/[name], replacing the previous copy. Android 10+ goes through
     * MediaStore's Downloads collection (no storage permission needed for the app's own file); older
     * versions write the public Download folder directly (the manifest's WRITE_EXTERNAL_STORAGE up to
     * API 28 covers it once granted, and a refusal is silent). Never throws: this runs at start-up and
     * in the crash handler, where a second failure would lose the original report.
     */
    private fun writeToDownload(context: Context, name: String, text: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val relative = "${Environment.DIRECTORY_DOWNLOADS}/${app.tiviate.APP_NAME}"
                // Reuse the file from the last start instead of piling up "xivimate-startup (1).txt" copies.
                var uri: android.net.Uri? = null
                resolver.query(
                    collection, arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
                    arrayOf(name, "$relative/"), null,
                )?.use { c -> if (c.moveToFirst()) uri = android.content.ContentUris.withAppendedId(collection, c.getLong(0)) }
                val target = uri ?: resolver.insert(collection, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, relative)
                })
                if (target != null) resolver.openOutputStream(target, "wt")?.use { it.write(text.toByteArray()) }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), app.tiviate.APP_NAME)
                dir.mkdirs()
                File(dir, name).writeText(text)
            }
        }
    }

    /** Synchronous start-stage marker: proves how far start-up got even if the next step is a native crash. */
    fun breadcrumb(context: Context, stage: String) {
        writeToDownload(context, "xivimate-startup.txt", "${java.util.Date()} $stage\n")
        runCatching { context.getExternalFilesDir(null)?.let { File(it, "xivimate-startup.txt").writeText("${java.util.Date()} $stage\n") } }
    }

    fun keepCrashes(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val app = context.applicationContext
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            val now = System.currentTimeMillis()
            runCatching { keepCrash(app.filesDir, e, BuildConfig.VERSION_NAME, now) }
            runCatching {
                val text = crashText(e, BuildConfig.VERSION_NAME, now, thread.name) +
                    "\n\nEvents:\n" + clean(EventLog.text()).takeLast(50_000)
                saveCrashToDownloads(app, text, now)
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
