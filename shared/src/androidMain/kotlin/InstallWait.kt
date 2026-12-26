package com.streamlah

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File

/**
 * The app opened while Android still compiles what it has just installed ([installUpdate]: an update, or Make it faster on a TV).
 * The new version is in place by then and opens, but Android closes it once more when it is done: a Mi Box takes minutes over
 * that with nothing on the screen, and a person who opened the app meanwhile had it start slowly beside the compiler, then
 * close under them, and the next start said it had failed. A page says so instead, drawn with Android's own views, and nothing
 * else of the app starts.
 */
object InstallWait {
    /** The longest it is believed: Android gives its compiler up after nine and a half minutes. */
    private const val MOST = 12 * 60_000L
    private fun mark(context: Context) = File(context.noBackupFilesDir, "update.installing")

    /** Handed to Android as [session]: which, when by the clock, and by the time the device has been up. */
    internal fun begun(context: Context, session: Int) { runCatching { mark(context).writeText("$session ${System.currentTimeMillis()} ${SystemClock.elapsedRealtime()}") } }
    internal fun over(context: Context) { runCatching { mark(context).delete() } }

    /**
     * The new version is in place and Android isn't done with it: its session is still there. Not while Android only asks (the
     * version in place is from before), nor after the device started again, which ends the compiling.
     */
    fun going(context: Context): Boolean = runCatching {
        val (session, at, up) = mark(context).takeIf { it.isFile }?.readText()?.trim()?.split(' ')?.map { it.toLong() } ?: return false
        val pm = context.packageManager
        SystemClock.elapsedRealtime() - up in 0..MOST && pm.getPackageInfo(context.packageName, 0).lastUpdateTime >= at &&
            pm.packageInstaller.mySessions.any { it.sessionId == session.toInt() }
    }.getOrDefault(false)

    /** The page, until Android closes the app; [open] starts it here where Android was done without closing it. */
    fun show(a: Activity, open: () -> Unit) {
        // In the device's language, as StartTrouble's: the app's own choice isn't read yet.
        runCatching { kotlinx.coroutines.runBlocking { Lang.use(appLanguage(java.util.Locale.getDefault().toLanguageTag())) } }
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun text(s: String, sp: Float, color: Int) = TextView(a).apply { text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f); maxWidth = dp(560) }
        val page = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(32), dp(32), dp(32), dp(32)); setBackgroundColor(Color.rgb(0x0B, 0x0C, 0x0F))
            addView(ProgressBar(a).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0xC7, 0xF2, 0x4A)) }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(text(tr("Getting Streamlah ready"), 26f, Color.rgb(0xF5, 0xF1, 0xE8)).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(24), 0, dp(12)) }, WRAP_CONTENT, WRAP_CONTENT)
            addView(text(tr("Android is still installing it, which can take a few minutes. Streamlah closes when that's done. If it doesn't open again by itself, open it then."), 16f, Color.rgb(0xA4, 0xA5, 0x9F)), WRAP_CONTENT, WRAP_CONTENT)
        }
        a.setContentView(page, android.view.ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (Lang.rtl) a.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        page.postDelayed(object : Runnable {
            override fun run() { if (a.isFinishing || a.isDestroyed) return; if (going(a)) page.postDelayed(this, 2000) else open() }
        }, 2000)
    }
}
