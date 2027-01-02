package com.streamlah.app

import android.os.Bundle
import com.streamlah.AndroidCrashes
import com.streamlah.InstallWait
import com.streamlah.Shared
import com.streamlah.StartTrouble
import com.streamlah.showStreamLah

/**
 * The app's one screen. Its launcher entries are activity-aliases (AndroidManifest.xml): Classic's keeps the name this had, .AppActivity,
 * so a home screen's icon from before still opens it; the others carry the icons chosen in Settings (AndroidPlatform.iconOnLeaving).
 */
class HomeActivity : com.lagradost.cloudstream3.MainActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Marked before anything else starts (CloudStream's part too): a run that ends on its way up is told at the next.
        // Not a start Android will end itself, still compiling the version it has just installed (InstallWait).
        val waits = InstallWait.going(this)
        val failed = if (waits) null else AndroidCrashes.opening(this)
        super.onCreate(savedInstanceState)
        AndroidCrashes.step("screen")
        // Its first picture: how far a start that fails came (AndroidCrashes.step).
        window.decorView.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            var drawn = 0
            override fun onDraw() { if (drawn++ == 1) AndroidCrashes.step("drawn") }
        })
        val open = { AndroidCrashes.step("opening"); showStreamLah(); offer(intent) }
        if (waits) InstallWait.show(this) { AndroidCrashes.opening(this); open() }
        else if (!StartTrouble.showIfFailed(this, failed, open)) open()
    }
    // Up and seen a while, or left as usual: it started.
    private val seen = Runnable { AndroidCrashes.settled(this) }
    override fun onResume() { super.onResume(); AndroidCrashes.step("shown"); window.decorView.postDelayed(seen, 15_000) }
    // Left by the person (Home, the recent apps, Back): nothing failed. Said here, before it is stopped, as a phone's recent
    // apps can close it before onStop comes (a run left 4 s in, then swiped away, was shown as a start that failed).
    // Put away otherwise (the screen off, another app over it) is noted: a Xiaomi froze a run then, before its onStop, and let
    // it go for memory; the next start isn't told that as one that failed, unless Android says it crashed or didn't answer.
    override fun onPause() {
        window.decorView.removeCallbacks(seen)
        if (isFinishing && !AndroidCrashes.watchOpen) AndroidCrashes.left(this) else if (!isChangingConfigurations) AndroidCrashes.step("put away")
        super.onPause()
    }
    override fun onUserLeaveHint() { if (!AndroidCrashes.watchOpen) AndroidCrashes.left(this); super.onUserLeaveHint() }
    override fun onStart() { super.onStart(); AndroidCrashes.back(this) }
    override fun onStop() { AndroidCrashes.left(this); if (!isChangingConfigurations) Shared.leaving(); super.onStop() }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); offer(intent) }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Shared.settleBars() }
    // An arrow's search for the next thing to focus can land in a list on an item Compose has just let go (a search's results changing
    // as sources answer): Compose then throws "Pin should not be called on an already disposed item" and the app closed. That press
    // is let go instead, as if it found nothing; the next one searches again (the projector, 2026-12-24).
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        Shared.key(event)
        return try { super.dispatchKeyEvent(event) } catch (e: IllegalStateException) {
            if (e.message?.contains("already disposed") != true) throw e
            AndroidCrashes.step("focus let go"); true
        }
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { Shared.touched(ev); return Shared.dragged(this, ev) { super.dispatchTouchEvent(it) } }
    private fun offer(intent: android.content.Intent?) {
        intent?.data?.let { Shared.offer(it.toString(), intent.type) }; intent?.data = null
        // "Open my music app", said by another app or a keyboard's key.
        if (intent?.hasCategory(android.content.Intent.CATEGORY_APP_MUSIC) == true) { Shared.openMusic(); intent.removeCategory(android.content.Intent.CATEGORY_APP_MUSIC) }
        // A notification of something new: its title's page.
        intent?.getStringExtra("com.streamlah.open")?.let { Shared.openTitle(it); intent.removeExtra("com.streamlah.open") }
        // The home screen's widgets: a title of Continue's goes on where it was left; Music's opens Music.
        intent?.getStringExtra(com.streamlah.HomeWidgets.RESUME)?.let { Shared.resumeTitle(it); intent.removeExtra(com.streamlah.HomeWidgets.RESUME) }
        if (intent?.getBooleanExtra(com.streamlah.HomeWidgets.MUSIC, false) == true) { Shared.openMusic(); intent.removeExtra(com.streamlah.HomeWidgets.MUSIC) }
    }
    override fun onDestroy() { if (isFinishing) Shared.detach(this); super.onDestroy() }
}
