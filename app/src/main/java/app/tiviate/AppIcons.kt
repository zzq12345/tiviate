package app.tiviate

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes

/**
 * The launcher icons to choose from (Settings → Appearance → App icon). Each is an activity-alias in the manifest
 * and exactly one is enabled. The first keeps the launcher name older versions had, so home-screen shortcuts survive.
 *
 * Android closes the app when the alias that started it is switched off, so a choice waits until Tiviate
 * leaves the screen ([applyPending] from the activity's onStop).
 */
object AppIcons {
    data class Choice(val key: String, val alias: String, val label: String, @DrawableRes val preview: Int)

    val all = listOf(
        Choice("classic", "app.tiviate.MainActivity", "Classic", R.drawable.icon_preview_classic),
        Choice("tv", "app.tiviate.icon.Tv", "TV", R.drawable.icon_preview_tv),
        Choice("retro", "app.tiviate.icon.Retro", "Retro TV", R.drawable.icon_preview_retro),
        Choice("play", "app.tiviate.icon.Play", "Play", R.drawable.icon_preview_play),
        Choice("satellite", "app.tiviate.icon.Satellite", "Satellite", R.drawable.icon_preview_satellite),
        Choice("mono", "app.tiviate.icon.Mono", "Mono", R.drawable.icon_preview_mono),
        Choice("blue", "app.tiviate.icon.Blue", "Blue", R.drawable.icon_preview_blue),
        Choice("dark", "app.tiviate.icon.Dark", "Dark", R.drawable.icon_preview_dark),
    )

    private fun prefs(context: Context) = context.getSharedPreferences("app_icon", Context.MODE_PRIVATE)
    private fun component(context: Context, c: Choice) = ComponentName(context.packageName, c.alias)

    /** The icon the launcher shows now. A component the system doesn't know (a renamed alias) reads as not shown, never a crash. */
    fun current(context: Context): Choice {
        val pm = context.packageManager
        return all.firstOrNull { c ->
            when (runCatching { pm.getComponentEnabledSetting(component(context, c)) }.getOrNull()) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> c == all.first() // as the manifest says
                else -> false
            }
        } ?: all.first()
    }

    /** The icon picked but not shown yet (it changes when Tiviate leaves the screen), or null. */
    fun pending(context: Context): Choice? =
        runCatching { prefs(context).getString("pending", null) }.getOrNull()?.let { k -> all.firstOrNull { it.key == k } }

    fun choose(context: Context, choice: Choice) {
        runCatching {
            prefs(context).edit().apply { if (choice == current(context)) remove("pending") else putString("pending", choice.key) }.apply()
        }
    }

    /**
     * Shows the pending icon in the launcher: the new one is switched on first, so there is always one.
     * Runs from onStop: a component the system refuses must not close the app on its way out, and
     * if the new alias cannot be switched on the others stay as they are (one entry always remains).
     */
    fun applyPending(context: Context) {
        val choice = pending(context) ?: return
        runCatching { prefs(context).edit().remove("pending").apply() }
        val pm = context.packageManager
        val on = runCatching {
            pm.setComponentEnabledSetting(component(context, choice), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        }.isSuccess
        if (!on) return
        for (other in all) if (other != choice) {
            runCatching {
                pm.setComponentEnabledSetting(component(context, other), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }
        // The pre-TVphile Tiviate alias (manifest, disabled by default, not in the picker): keep the
        // exactly-one-enabled invariant even if something enabled it, or two launcher entries show.
        runCatching {
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, "app.tiviate.icon.Tiviate"),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
            )
        }
    }
}
