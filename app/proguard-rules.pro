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

# The second player (libmpv): its native code calls back into these classes by name.
-keep class dev.jdtech.mpv.** { *; }
