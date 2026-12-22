# Methods the web page calls through window.JellyfinTvHost.
-keepclassmembers class dev.wkoller.jellyfintv.** {
    @android.webkit.JavascriptInterface <methods>;
}
# Media3 finds the FFmpeg audio renderer by name, and its native code calls back into these classes.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
# Keep crash reports from the TV readable.
-keepattributes SourceFile,LineNumberTable
