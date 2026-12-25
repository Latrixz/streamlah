# The subtitles' outline is made thicker inside Media3, by name (outlineWidth in AndroidPlatform.kt).
-keepclassmembers class androidx.media3.ui.SubtitleView { androidx.media3.ui.SubtitleView$Output output; }
-keep class androidx.media3.ui.CanvasSubtitleOutput { java.util.List painters; }
-keep class androidx.media3.ui.SubtitlePainter { <init>(android.content.Context); float outlineWidth; }
# TorrServer (gomobile) is reached by name (AndroidPlatform.kt), and its Go side calls back into these by name.
-keep class torrServer.** { *; }
-keep class go.** { *; }
# Shared folders (smbj): its event bus finds its handlers by their annotations; Bouncy Castle is called directly.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
# The app's renamed classes go into a package of their own. Left at the top (xh, a, b…) they share names with an
# extension's own renamed classes, and as an extension's DEX asks the app first, it was given ours: IndStream failed
# with "No field a of type Lxh; in class Lxh;… declaration of 'xh' appears in …base.apk".
-repackageclasses 'com.streamlah.r8'
# ML Kit's text recognition (the manga reader's "On this device") finds its recognizers by their options' classes:
# renamed and moved into com.streamlah.r8, the lookup came back empty and every page failed with a NullPointerException
# in release builds only (Discord, "Some pages couldn't be translated", 1.2.0).
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-keep class com.google.android.libraries.vision.** { *; }
# On a TV with only a launcher's or a remote's accessibility helper on, Compose is told no service is (QuietAccessibility.kt), by this field.
-keepclassmembers class androidx.compose.ui.platform.AndroidComposeViewAccessibilityDelegateCompat { java.util.List _enabledServices; }
# mpv's bridge (tools/mpv-android/slmpv.c) finds these by their names: Java_com_streamlah_MpvJni_….
-keep class com.streamlah.MpvJni { native <methods>; }
# llama.cpp's wrapper (tools/llama/slllama.cpp) finds these by their names: Java_com_streamlah_LlamaNative_….
-keep class com.streamlah.LlamaNative { native <methods>; }
# QuickJS's library (libquickjs.so) makes its own classes from C by their names and constructors (MemoryUsage, for a kept
# engine's size, ScriptRunner): R8 took MemoryUsage's constructor away and every release closed at its first extension (2026-12-24).
-keep class com.dokar.quickjs.** { *; }
