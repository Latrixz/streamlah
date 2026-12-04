# The subtitles' outline is made thicker inside Media3, by name (outlineWidth in AndroidPlatform.kt).
-keepclassmembers class androidx.media3.ui.SubtitleView { androidx.media3.ui.SubtitleView$Output output; }
-keep class androidx.media3.ui.CanvasSubtitleOutput { java.util.List painters; }
-keep class androidx.media3.ui.SubtitlePainter { <init>(android.content.Context); float outlineWidth; }
