package com.streamlah.app

import android.os.Bundle
import com.streamlah.Shared
import com.streamlah.showStreamLah

class AppActivity : com.lagradost.cloudstream3.MainActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); showStreamLah(); offer(intent) }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); offer(intent) }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Shared.settleBars() }
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean { Shared.key(event); return super.dispatchKeyEvent(event) }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { Shared.touched(ev); return super.dispatchTouchEvent(ev) }
    private fun offer(intent: android.content.Intent?) { intent?.data?.let { Shared.offer(it.toString(), intent.type) }; intent?.data = null }
    override fun onDestroy() { if (isFinishing) Shared.attach(null); super.onDestroy() }
}
