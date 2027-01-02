package com.streamlah

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

/** YouTube's player in the system's web view; its full screen over the whole activity, on its side. */
@SuppressLint("SetJavaScriptEnabled")
internal class AndroidTube(private val activity: Activity, start: String, private val headers: Map<String, String>) : TubePlayer {
    override var gone by mutableStateOf(false); private set
    override var onLink: ((String?) -> Unit)? = null
    private val page = WebView(activity)
    /** What it shows over the whole screen, and what to tell it as that ends. */
    private var whole: Pair<View, WebChromeClient.CustomViewCallback>? = null
    private var turned = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    // Out of the app, it stops: nothing of YouTube's plays on unseen.
    private val away = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) { page.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){v.pause()})", null); page.onPause() } else if (e == Lifecycle.Event.ON_START) page.onResume() }

    init {
        page.settings.javaScriptEnabled = true; page.settings.domStorageEnabled = true
        page.settings.mediaPlaybackRequiresUserGesture = false
        page.settings.allowFileAccess = false; page.settings.allowContentAccess = false; page.settings.setGeolocationEnabled(false)
        page.settings.setSupportMultipleWindows(true)
        // Its place is black, not itself: a web view's ground fills what it is clipped to, also while it is moved aside.
        page.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        // As tall as its place, said so: Compose lays a view that says nothing as one as tall as what it holds, whose page is told it has
        // no height; YouTube then gives its video none, and only its sound and controls were there (genome, Discord).
        page.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (!r.isForMainFrame) return false
                if (r.hasGesture()) onLink?.invoke(r.url.toString())
                return true
            }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { gone = true; return true }
        }
        page.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(r: PermissionRequest) = r.deny()
            override fun onCreateWindow(v: WebView, dialog: Boolean, user: Boolean, m: Message?): Boolean { if (user) onLink?.invoke(null); return false }
            override fun onShowCustomView(v: View, c: CustomViewCallback) {
                if (whole != null) { c.onCustomViewHidden(); return }
                whole = v to c; turned = activity.requestedOrientation
                v.setBackgroundColor(android.graphics.Color.BLACK)
                (activity.window.decorView as ViewGroup).addView(v, FrameLayout.LayoutParams(-1, -1))
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                bars().apply { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) }
            }
            override fun onHideCustomView() { small() }
        }
        (activity as? LifecycleOwner)?.lifecycle?.addObserver(away)
        page.loadUrl(start, headers)
    }
    private fun bars() = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    private fun small(): Boolean {
        val (v, c) = whole ?: return false
        whole = null
        (v.parent as? ViewGroup)?.removeView(v); activity.requestedOrientation = turned
        bars().show(WindowInsetsCompat.Type.systemBars()); c.onCustomViewHidden()
        return true
    }
    @Composable override fun Page(modifier: Modifier) { AndroidView({ (page.parent as? ViewGroup)?.removeView(page); page }, modifier) }
    override fun go(url: String) = page.loadUrl(url, headers)
    override suspend fun ask(script: String): String? = kotlinx.coroutines.withTimeoutOrNull(4_000) { kotlinx.coroutines.suspendCancellableCoroutine { go -> page.evaluateJavascript(script) { r -> if (go.isActive) go.resumeWith(Result.success(r?.trim('"'))) } } }
    override fun back() = small()
    override fun close() {
        onLink = null; small(); (activity as? LifecycleOwner)?.lifecycle?.removeObserver(away)
        runCatching { (page.parent as? ViewGroup)?.removeView(page); page.stopLoading(); page.destroy() }
    }
}
