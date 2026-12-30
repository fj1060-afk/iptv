-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.**

# Media3 finds the FFmpeg renderer by its class name (DefaultRenderersFactory): keep it and its constructor
-keep class androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer { <init>(...); }
-keep class androidx.media3.decoder.ffmpeg.FfmpegLibrary { *; }
-keepclasseswithmembernames class androidx.media3.decoder.ffmpeg.** { native <methods>; }
