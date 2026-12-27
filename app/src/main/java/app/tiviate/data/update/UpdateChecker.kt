package app.tiviate.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** A newer Xivimate on this fork's GitHub Releases; [apkSha256] is the asset digest GitHub reports for it. */
data class Release(val version: String, val apkUrl: String, val apkSize: Long, val notes: String, val apkSha256: String? = null)

/**
 * Updates for sideloaded installs: asks THIS FORK's GitHub Releases for the latest version, downloads the
 * asset for this exact build (phone/tv/box + ABI), verifies its SHA-256 against the digest GitHub reports
 * for the asset and its signing certificate against the installed app's, and only then hands it to the
 * system installer. The upstream repo's APK is a different package with a different signature, so it is
 * never offered here. Nothing else is sent — just one request to GitHub.
 */
object UpdateChecker {
    const val LATEST_URL = "https://api.github.com/repos/zzq12345/tiviate/releases/latest"
    private const val DAY_MS = 24 * 3_600_000L
    /** No Xivimate APK is anywhere near this; a bigger "update" is not one. */
    internal const val MAX_APK_BYTES = 512L * 1024 * 1024

    const val RELEASES_URL = "https://api.github.com/repos/zzq12345/tiviate/releases?per_page=10"

    /**
     * The release asset for this build, e.g. "xivimate-box-armeabi-v7a.apk" (the workflow's names), or null
     * when the form/ABI can't be told — then no asset matches and no update is offered, rather than
     * downloading another flavor's APK that would install alongside instead of updating.
     */
    internal fun expectedAssetName(
        route: String = app.tiviate.BuildConfig.AVS2_ROUTE,
        abis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray(),
    ): String? {
        val form = when (route) { "none" -> "phone"; "private" -> "tv"; "public" -> "box"; else -> return null }
        val abi = abis.firstOrNull { it == "armeabi-v7a" || it == "arm64-v8a" } ?: return null
        return "xivimate-$form-$abi.apk"
    }

    /** GitHub's asset digest ("sha256:<hex>") as bare lowercase hex, or null when absent/malformed. */
    internal fun sha256Digest(digest: String?): String? =
        digest?.trim()?.lowercase()?.removePrefix("sha256:")?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

    /**
     * True when [remote] is newer than [current]. Releases are x.y.z; test builds x.y.z-test.N (GitHub pre-releases), offered
     * only with [testBuilds] ("Test builds" in Settings). A release beats its own test builds.
     */
    fun isNewer(remote: String, current: String, testBuilds: Boolean = false): Boolean {
        val r = parts(remote) ?: return false
        val c = parts(current) ?: return false
        if (r.second != null && !testBuilds) return false
        for (i in 0 until maxOf(r.first.size, c.first.size)) {
            val a = r.first.getOrElse(i) { 0 }
            val b = c.first.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        val rt = r.second
        val ct = c.second
        return when {
            rt == null -> ct != null
            ct == null -> false
            else -> rt > ct
        }
    }

    /** x.y.z → (numbers, null); x.y.z-test.N → (numbers, N); anything else → null. */
    private fun parts(v: String): Pair<List<Int>, Int?>? {
        val m = Regex("""^[vV]?(\d+(?:\.\d+)*)(?:-test\.(\d+))?$""").matchEntire(v.trim()) ?: return null
        return m.groupValues[1].split('.').map { it.toInt() } to m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt()
    }

    fun dueForCheck(enabled: Boolean, lastCheckAt: Long, nowMs: Long): Boolean = enabled && nowMs - lastCheckAt >= DAY_MS

    /** Offer [remote] unless the viewer chose "Later" for exactly that version. */
    fun shouldOffer(remote: String, current: String, skipped: String?, testBuilds: Boolean = false): Boolean =
        isNewer(remote, current, testBuilds) && remote.removePrefix("v") != skipped?.removePrefix("v")

    /** The latest release from GitHub's JSON, or null for drafts, pre-releases or one without this build's APK. */
    fun parseLatest(json: String, assetName: String? = expectedAssetName()): Release? =
        runCatching { release(JSONObject(json), testBuilds = false, assetName) }.getOrNull()

    /** The newest release in GitHub's list (newest first); with [testBuilds], pre-releases count too. */
    fun parseNewest(json: String, testBuilds: Boolean, assetName: String? = expectedAssetName()): Release? = runCatching {
        val list = org.json.JSONArray(json)
        (0 until list.length()).firstNotNullOfOrNull { release(list.getJSONObject(it), testBuilds, assetName) }
    }.getOrNull()

    private fun release(o: JSONObject, testBuilds: Boolean, assetName: String?): Release? {
        if (assetName == null) return null
        if (o.optBoolean("draft") || (o.optBoolean("prerelease") && !testBuilds)) return null
        val tag = o.getString("tag_name").removePrefix("v")
        val assets = o.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            // Only this build's own asset, and only with a digest to verify the download against:
            // the first .apk in the list could be another flavor (or, upstream, another app entirely).
            if (a.optString("name").equals(assetName, ignoreCase = true)) {
                val sha = sha256Digest(a.optString("digest").takeIf { it.isNotEmpty() }) ?: return null
                val size = a.optLong("size")
                if (size !in 1..MAX_APK_BYTES) return null
                return Release(tag, a.getString("browser_download_url"), size, o.optString("body"), sha)
            }
        }
        return null
    }

    suspend fun latest(http: OkHttpClient, testBuilds: Boolean = false): Release? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(if (testBuilds) RELEASES_URL else LATEST_URL).header("Accept", "application/vnd.github+json").build()
            http.newCall(req).execute().use {
                if (!it.isSuccessful) null else if (testBuilds) parseNewest(it.body.string(), testBuilds = true) else parseLatest(it.body.string())
            }
        }.getOrNull()
    }

    /**
     * Downloads the APK into the app's cache; [onProgress] gets 0–100. The download is bounded by the
     * asset's stated size (and [MAX_APK_BYTES]), then verified before it is returned: exact size,
     * SHA-256 equal to the digest GitHub reported for the asset, same package name as this app, and
     * signing certificate(s) identical to the installed app's. Any mismatch deletes the file and throws,
     * so an unverified APK never reaches the installer.
     */
    suspend fun download(context: Context, http: OkHttpClient, release: Release, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        check(release.apkSize in 1..MAX_APK_BYTES) { "Update size out of bounds" }
        check(release.apkSha256 != null) { "Update has no digest to verify against" }
        val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "Xivimate-${release.version}.apk")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            http.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { resp ->
                check(resp.isSuccessful) { "HTTP ${resp.code}" }
                val total = release.apkSize
                resp.body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            done += n
                            check(done <= total) { "Update is larger than stated" }
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                            val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != last) { last = pct; onProgress(pct) }
                        }
                        check(done == total) { "Incomplete download" }
                    }
                }
            }
            val got = digest.digest().joinToString("") { "%02x".format(it) }
            check(MessageDigest.isEqual(got.toByteArray(), release.apkSha256!!.toByteArray())) { "Update digest mismatch" }
            check(sameSigner(context, file)) { "Update is not signed like this app" }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        file
    }

    /** True when [apk] is this same package signed with exactly the installed app's certificate(s). */
    internal fun sameSigner(context: Context, apk: File): Boolean = runCatching {
        val pm = context.packageManager
        val archive = packageInfo(pm, apk.absolutePath) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = packageInfo(pm, null, context.packageName) ?: return false
        val a = signerDigests(archive)
        a.isNotEmpty() && a == signerDigests(installed)
    }.getOrDefault(false)

    private fun packageInfo(pm: PackageManager, archivePath: String?, packageName: String? = null): PackageInfo? {
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        return if (archivePath != null) pm.getPackageArchiveInfo(archivePath, flags)
            else pm.getPackageInfo(packageName!!, flags)
    }

    /** SHA-256 of each signing certificate, as a set (rotation history included on Android 9+). */
    internal fun signerDigests(info: PackageInfo): Set<String> {
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { si ->
                (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory)
                    ?.map { it.toByteArray() }
            }.orEmpty()
        } else {
            @Suppress("DEPRECATION") info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        val md = MessageDigest.getInstance("SHA-256")
        return certs.map { md.digest(it).joinToString("") { b -> "%02x".format(b) } }.toSet()
    }

    /**
     * Opens the system installer for [apk]. On Android 8+ the TV first needs "Install unknown apps" for
     * Tiviate: when it isn't granted yet, that settings page opens instead and this returns false.
     */
    fun install(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val pages = listOf(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), // Fire OS: Developer options → Install unknown apps
                Intent(Settings.ACTION_SETTINGS),
            )
            for (page in pages) {
                if (runCatching { context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) break
            }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // Haier TVs (Android 14, discussion #148, report 270): a file manager answered and only showed folders.
        // The system installer is asked by name; without one, Android chooses as before.
        val named = systemInstaller(context, view)?.let { Intent(view).setComponent(it) }
        if (named == null || runCatching { context.startActivity(named) }.isFailure) context.startActivity(view)
        return true
    }

    /** The system's package installer among the apps that open [view], if any. */
    internal fun systemInstaller(context: Context, view: Intent): android.content.ComponentName? =
        context.packageManager.queryIntentActivities(view, 0).map { it.activityInfo }
            .firstOrNull { it.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 && "packageinstaller" in it.packageName }
            ?.let { android.content.ComponentName(it.packageName, it.name) }
}
