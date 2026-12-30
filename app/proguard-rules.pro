# VerifyError start crash (30 Dec, Android 17/API 37 strict verifier): R8 optimisation
# generated invalid dex (l9.k4 methods rejecting invocation, expected 1 argument registers)
# crashing in TiviateApp.onCreate before any screen. Shrinking/obfuscation stay on;
# only optimisation is off until AGP/R8 is upgraded and re-verified on device.
-dontoptimize

# Tiviate R8 rules. Libraries (Media3, Room, OkHttp, Coil, Compose) ship their own consumer rules.
# XmlPullParser is provided by the Android platform at runtime.
-dontwarn org.xmlpull.v1.**
-dontwarn org.kxml2.**

# Media3 finds the FFmpeg audio renderer by its class name (DefaultRenderersFactory, extension mode ON):
# keep the name and the constructor it calls, or release builds silently lose AC3/E-AC3/DTS audio.
-keep class androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer {
    <init>(android.os.Handler, androidx.media3.exoplayer.audio.AudioRendererEventListener, androidx.media3.exoplayer.audio.AudioSink);
}

# Report 315: "None of the available extractors (b, b, d, …)": their real names make the log readable.
-keepnames class * implements androidx.media3.extractor.Extractor

# AVS+/DRA software bridge binds JNI by class/method name (avssoft_jni.c):
# renaming either side silently disables the FFmpeg fallback in release builds.
-keep class app.tiviate.player.TvAvsSoft { *; }
-keep class app.tiviate.player.TvDraSoft { *; }
-keep class app.tiviate.player.TvAvs3Soft { *; }
# smbj (network folders): its event bus (mbassador) finds handlers by annotation, and it names optional parts
# (Kerberos, a logging backend, EL) that Android doesn't have and Tiviate doesn't use.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.impl.**

# The second player (libmpv): its native code calls back into these classes by name.
-keep class dev.jdtech.mpv.** { *; }

# Startup/release safety (30 Dec, all flavors closed at start): names other code
# or the system looks up must survive R8 exactly as written.
# libmpv's native code calls back into dev.jdtech.mpv by name (kept above);
# its optional parts must not fail the build or the first load.
-dontwarn dev.jdtech.mpv.**
# Media3 finds both FFmpeg extension renderers by class name.
-keep class androidx.media3.decoder.ffmpeg.FfmpegVideoRenderer { *; }
-keep class androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer { *; }
# WorkManager instantiates workers by the class name stored in its database:
# a renamed worker from an earlier build must still be found after an update.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
# Manifest components (application, launcher activity, providers, receiver):
# the system starts these by name before any app code runs.
-keep class app.tiviate.TiviateApp { *; }
-keep class app.tiviate.TiviateActivity { *; }
-keep class app.tiviate.HomeCards { *; }
-keep class app.tiviate.BootReceiver { *; }
-keep class app.tiviate.player.BackgroundPlayback { *; }
-keep class app.tiviate.player.PlayerChosenReceiver { *; }

# Start-up reflection (30 Dec, phone/TV/box all closed at start in release): these are reached by name
# from merged manifests / Room's generated code, before any screen draws, so R8 must not strip or
# rename them even if a library's consumer rules change. (No ML Kit keep: this build has no
# live translation.) Minify is currently off; these guard re-enabling it.
-keep class androidx.startup.** { *; }
-keep class androidx.profileinstaller.** { *; }
# Room's generated database/DAO implementations are instantiated by name.
-keep class app.tiviate.data.db.*_Impl { *; }
