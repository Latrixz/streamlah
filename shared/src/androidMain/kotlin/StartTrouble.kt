package com.streamlah

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The run before ended while it started (see [AndroidCrashes.opening]): before anything else, a page drawn with Android's own
 * views, not the app's (which may be what fails), saying so, with what is known as a QR code to scan with a phone and send,
 * and Open StreamLah to start it as usual. Nothing is sent by itself. As a TV user with an app that closed at once had no way
 * to the Logs page, nor to say why.
 */
object StartTrouble {
    /** Shows the page if the last start failed ([failed], from [AndroidCrashes.opening]): true, [open] starting the app from it; false: start as usual. */
    fun showIfFailed(activity: Activity, failed: AndroidCrashes.FailedStart?, open: () -> Unit): Boolean {
        if (failed == null) return false
        val version = runCatching { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName }.getOrNull().orEmpty()
        val report = runCatching { AndroidCrashes.report(activity, version, failed, 2000) }.getOrElse { "StreamLah $version, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}: $it" }
        // In the device's language: the app's own choice is in what failed to start.
        runCatching { kotlinx.coroutines.runBlocking { Lang.use(appLanguage(java.util.Locale.getDefault().toLanguageTag())) } }
        runCatching { show(activity, report, failed.settled, open) }.onFailure { return false }
        // Turned (a phone; the screen isn't made again, as the app takes its turns itself): laid out again for its shape.
        val shape = object : android.content.ComponentCallbacks {
            override fun onConfigurationChanged(c: android.content.res.Configuration) { if (!activity.isFinishing && showing === activity) runCatching { show(activity, report, failed.settled, open) } }
            @Deprecated("") override fun onLowMemory() {}
        }
        activity.registerComponentCallbacks(shape); showing = activity
        opened = { activity.unregisterComponentCallbacks(shape); showing = null }
        return true
    }
    private var showing: Activity? = null
    private var opened: () -> Unit = {}

    private fun show(a: Activity, report: String, used: Boolean, open: () -> Unit) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val wide = a.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val ink = Color.rgb(0xF5, 0xF1, 0xE8); val mute = Color.rgb(0xA4, 0xA5, 0x9F); val accent = Color.rgb(0xC7, 0xF2, 0x4A)
        fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
            text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.15f)
        }
        fun button(words: String, filled: Boolean, safe: Boolean) = TextView(a).apply {
            text = words; setTextColor(if (filled) Color.rgb(0x0B, 0x0C, 0x0F) else accent); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(dp(28), dp(14), dp(28), dp(14)); isFocusable = true; isClickable = true
            // The ring a remote's focus shows, as the app's own buttons have.
            fun pill(ring: Boolean) = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                if (filled) { setColor(accent); if (ring) setStroke(dp(4), ink) } else { setColor(if (ring) Color.argb(0x33, 0xC7, 0xF2, 0x4A) else Color.TRANSPARENT); setStroke(dp(if (ring) 4 else 2), if (ring) ink else accent) }
            }
            background = StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused), pill(true)); addState(intArrayOf(), pill(false)) }
            setOnClickListener { SafeStart.asked = safe; opened(); open() }
        }
        val button = button(tr("Open Streamlah"), filled = true, safe = false)
        // As Magisk's start without its modules (Discord, Du5ht): Home's source isn't opened and no extension loads by itself,
        // so one that closes the app as it starts can be left out and another chosen.
        val safely = button(tr("Open safely"), filled = false, safe = true)
        val words = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(if (used) tr("Streamlah closed unexpectedly last time") else tr("Streamlah closed while starting last time"), 26f, ink, bold = true))
            addView(text(tr("Scan this with your phone and send what it shows to Streamlah on Discord or GitHub, so it can be put right. Nothing is sent by itself."), 16f, mute).apply { setPadding(0, dp(12), 0, dp(20)) })
            addView(button, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(safely, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(14) })
            addView(text(tr("Home's source isn't opened and no extension loads until you choose one."), 14f, mute).apply { setPadding(0, dp(8), 0, 0) })
            addView(text(report, 11f, mute).apply { typeface = Typeface.MONOSPACE; setPadding(0, dp(24), 0, 0); setTextIsSelectable(!wide) })
        }
        val code = ImageView(a).apply { setImageBitmap(picture(qr(report))); setBackgroundColor(Color.WHITE); setPadding(dp(12), dp(12), dp(12), dp(12)); adjustViewBounds = true }
        val side = if (wide) minOf(a.resources.displayMetrics.heightPixels - dp(96), dp(420)) else a.resources.displayMetrics.widthPixels - dp(64)
        val page = LinearLayout(a).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(32), dp(48), dp(32), dp(48))
            addView(words, LinearLayout.LayoutParams(if (wide) 0 else MATCH_PARENT, WRAP_CONTENT, if (wide) 1f else 0f))
            addView(code, LinearLayout.LayoutParams(side, side).apply { if (wide) marginStart = dp(40) else topMargin = dp(28) })
        }
        a.setContentView(ScrollView(a).apply { setBackgroundColor(Color.rgb(0x0B, 0x0C, 0x0F)); isFillViewport = true; addView(page, MATCH_PARENT, WRAP_CONTENT) })
        if (Lang.rtl) a.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        button.requestFocus()
    }

    /** The code's squares, [scale] pixels each: sharp at any size it is shown. */
    private fun picture(m: Array<BooleanArray>, scale: Int = 8): Bitmap {
        val w = m.size * scale
        val px = IntArray(w * w) { i -> if (m[i / w / scale][i % w / scale]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, w, w, Bitmap.Config.RGB_565)
    }
}
