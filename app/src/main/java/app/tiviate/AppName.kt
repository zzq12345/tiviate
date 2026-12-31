package app.tiviate

/**
 * The app's name: Xivimate in the custom builds, or TVphile in the Google Play build (gradle -Pplay: the same code
 * under Play's own name, icon and package). The texts say "Tiviate" (the upstream name); [branded] puts the build's
 * own name in, in every language.
 */
val APP_NAME: String = if (BuildConfig.PLAY) "TVphile" else "Xivimate"

/** Every name the app has had: a backup from any of them restores (Couchwave TV was the Play build's first name). */
val APP_NAMES = listOf("Xivimate", "Tiviate", "TVphile", "Couchwave")

/** A text that names TVphile itself (the rename's own notes: "Tiviate is now TVphile") keeps the old name as written. */
fun branded(text: String): String = if (APP_NAME in text) text else text.replace("Tiviate", APP_NAME)
