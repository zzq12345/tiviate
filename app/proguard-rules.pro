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

# The FFmpeg extension's JNI (ffmpeg_jni.cc JNI_OnLoad) FindClass()es
# FfmpegAudioDecoder and GetMethodID()s this private callback by name; no Java
# code calls it, so R8 renaming/removing it breaks AC3/E-AC3/DTS software
# decoding in release builds only. The Jellyfin AAR's consumer file may carry
# the same rule; keeping it here too is harmless and does not rely on it.
# (Native entry points themselves are covered by the default
# -keepclasseswithmembernames native rule in proguard-android-optimize.txt.)
-keep, includedescriptorclasses class androidx.media3.decoder.ffmpeg.FfmpegAudioDecoder {
    private java.nio.ByteBuffer growOutputBuffer(androidx.media3.decoder.SimpleDecoderOutputBuffer, int);
}

# Report 315: "None of the available extractors (b, b, d, …)": their real names make the log readable.
-keepnames class * implements androidx.media3.extractor.Extractor

# AVS+/DRA software bridge binds JNI by class/method name (avssoft_jni.c):
# renaming either side silently disables the FFmpeg fallback in release builds.
-keep class app.tiviate.player.TvAvsSoft { native <methods>; }
-keep class app.tiviate.player.TvDraSoft { native <methods>; }
-keep class app.tiviate.player.TvAvs3Soft { native <methods>; }
# smbj (network folders): its event bus (mbassador) finds handlers by annotation, and it names optional parts
# (Kerberos, a logging backend, EL) that Android doesn't have and Tiviate doesn't use.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.impl.**

# sherpa-onnx (local live subtitles) is reached only by reflection and its JNI binds by name:
# without this, R8 strips/renames the workflow-injected jar and local recognition silently dies
# in release builds while debug works.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# ONNX Runtime (OPUS local translation, domestic-box branch): the AAR's consumer
# rules only keep telemetry classes. libonnxruntime4j_jni.so FindClass()es
# ai/onnxruntime/* by name (OnnxTensor, OrtException, ...), so R8 renaming those
# classes breaks JNI binding in release builds and aborts natively on first use
# (owner phone one-click test crash, 29 Dec 2026; debug/desktop never rename).
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# The second player (libmpv, upstream 1.6.0): its native code calls back into these classes by name.
-keep class dev.jdtech.mpv.** { *; }

# Start-up reflection (30 Dec, phone/TV/box all closed at start in release): these are reached by name
# from merged manifests / WorkManager's own database, before any screen draws, so R8 must not strip or
# rename them even if a library's consumer rules change. A missing one is a ClassNotFoundException in
# a ContentProvider or the first WorkManager call -- an instant close with no screen.
# (cn-box has no ML Kit/Firebase, so main's keeps for those are not carried over; the ONNX
# Runtime keep above stays.)
-keep class androidx.startup.** { *; }
-keep class androidx.profileinstaller.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
# Room's generated database/DAO implementations are instantiated by name.
-keep class app.tiviate.data.db.*_Impl { *; }
# Manifest components (application, launcher activity, providers, receiver):
# the system starts these by name before any app code runs.
-keep class app.tiviate.TiviateApp { *; }
-keep class app.tiviate.TiviateActivity { *; }
-keep class app.tiviate.HomeCards { *; }
-keep class app.tiviate.BootReceiver { *; }
-keep class app.tiviate.player.BackgroundPlayback { *; }
-keep class app.tiviate.player.PlayerChosenReceiver { *; }
# libmpv's optional parts must not fail the build or the first load.
-dontwarn dev.jdtech.mpv.**
# Media3 finds the FFmpeg video renderer by class name too (audio kept above).
-keep class androidx.media3.decoder.ffmpeg.FfmpegVideoRenderer { *; }
