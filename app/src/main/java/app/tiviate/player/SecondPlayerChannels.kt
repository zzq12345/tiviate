package app.tiviate.player

import android.content.Context
import android.os.Build
import java.io.File

/** Channels the viewer gave the second player (Options → Player): they start on it until changed back. */
internal object SecondPlayerChannels {
    private const val PREFS = "second_player"
    private const val KEY = "channels"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun chosen(context: Context, channelKey: String): Boolean = channelKey in prefs(context).getStringSet(KEY, emptySet()).orEmpty()

    fun choose(context: Context, channelKey: String, secondPlayer: Boolean) {
        val now = prefs(context).getStringSet(KEY, emptySet()).orEmpty()
        prefs(context).edit().putStringSet(KEY, if (secondPlayer) now + channelKey else now - channelKey).apply()
    }
}

/**
 * Whether this device can have the second player at all, without loading [MpvPlayer] (and with it the
 * libmpv classes): the check runs while the player/settings screens compose, i.e. on the start-up path,
 * and merely loading MpvPlayer there meant a missing/stripped libmpv class closed the app at start on
 * every device (30 Dec). Android 8 or later, and this build's libmpv for its processor (report 478:
 * on Android 7 the option was there and did nothing). nativeLibraryDir is a platform type (null on
 * some boxes): answer, never throw, while a screen draws.
 */
internal object SecondPlayerSupport {
    fun supported(context: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT >= 26 &&
            context.applicationInfo.nativeLibraryDir?.let { File(it, "libmpv.so").exists() } == true
    }.getOrDefault(false)
}
