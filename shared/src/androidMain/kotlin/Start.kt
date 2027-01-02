package com.streamlah

import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/** A little below drawing. Not BACKGROUND: boxes keep that on a sliver of one core, and posters took forever. */
private fun quiet(threads: Int) = java.util.concurrent.Executors.newFixedThreadPool(threads) { r ->
    Thread({ android.os.Process.setThreadPriority(5); r.run() }, "pictures")
}.asCoroutineDispatcher()

/** One per process: a rotated or restored activity finds the same data. */
object Shared {
    private var store: Store? = null
    private lateinit var platform: AndroidPlatform
    fun store(context: Context): Store = store ?: run {
        val app = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        Probe.bits = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.streamlah") as String }.getOrNull()?.toIntOrNull() ?: 0
        // The hidden pages (ours and extensions') to chrome://inspect, for finding one left running: `adb shell setprop debug.streamlah 32`.
        if (Probe.on(32)) runCatching { android.webkit.WebView.setWebContentsDebuggingEnabled(true) }
        platform = AndroidPlatform(app, scope)
        SingletonImageLoader.setSafe {
            // Pictures wait for drawing, not the other way round: few at once, and below it in priority.
            val decoders = quiet(if (platform.lowMemory) (if (Probe.on(8)) 2 else 3) else 4); val fetchers = quiet(8)
            ImageLoader.Builder(app).components { add(PlexPictureMapper); add(SmallerPictureMapper); add(OkHttpNetworkFetcherFactory({ platform.pictures })); add(SvgPictures); add(SpacePictures); add(OwnPictures); add(PassedPictures); add(PictureAgent)
                // AVIF (Kisskh's posters) where Android reads none.
                if (Build.VERSION.SDK_INT < 31) add(AvifPicture.Factory()) }
                .memoryCache { MemoryCache.Builder().maxSizeBytes((if (platform.lowMemory) 28L else 90L) * 1024 * 1024).build() }
                .diskCache { DiskCache.Builder().directory(app.cacheDir.resolve("pictures").toOkioPath()).maxSizeBytes(120L * 1024 * 1024).build() }
                .decoderCoroutineContext(decoders).fetcherCoroutineContext(fetchers).build()
        }
        Store(platform, scope).also { store = it; it.start(); hearScreen(app, it) }
    }
    /**
     * The screen going off locks an open private space ([Store.screenLocked]). Its coming on says it was off, too: an app the system
     * froze meanwhile is told only the later of the two. Kept awake a few seconds for it, or the phone sleeps halfway through.
     */
    private fun hearScreen(app: Context, store: Store) {
        androidx.core.content.ContextCompat.registerReceiver(app, object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) {
                if (store.space == null) return
                runCatching { (app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "streamlah:space").acquire(5_000) }
                store.screenLocked()
            }
        }, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF).apply { addAction(android.content.Intent.ACTION_SCREEN_ON) }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    fun offer(link: String, type: String? = null) {
        val s = store ?: return
        // A .torrent file handed over: read here, and played as its magnet.
        if ((link.startsWith("content:") || link.startsWith("file:")) && (type == "application/x-bittorrent" || platform.isTorrent(android.net.Uri.parse(link)))) {
            CoroutineScope(Dispatchers.IO).launch { platform.torrentAt(android.net.Uri.parse(link))?.let { (n, b) -> withContext(Dispatchers.Main) { magnetOfTorrent(b)?.let { s.offer(it, n) } ?: run { s.notice = tr("That isn't a torrent file") } } } }
            return
        }
        // An EPUB book opened with the app: copied, as another app lets it be read only now, and put in Your books.
        if ((link.startsWith("content:") || link.startsWith("file:")) && (type == "application/epub+zip" || platform.isBook(android.net.Uri.parse(link)))) {
            CoroutineScope(Dispatchers.IO).launch { val f = platform.copied(android.net.Uri.parse(link)); withContext(Dispatchers.Main) { if (f != null) s.ownBooks.bring(listOf(f)) else s.notice = tr("That book couldn't be added") } }
            return
        }
        val kind = type?.lowercase()?.substringBefore(';')?.trim(); val web = link.startsWith("http://", true) || link.startsWith("https://", true)
        // A song: played in Music. A list of streams calls itself audio too, and is a video's.
        if (kind != null && "mpegurl" !in kind && (kind.startsWith("audio/") || kind == "application/ogg" || kind == "application/x-ogg")) {
            CoroutineScope(Dispatchers.Main.immediate).launch { val f = withContext(Dispatchers.IO) { platform.songAt(android.net.Uri.parse(link)) }; s.openingSong = s.ownSongs.open(f) }
            return
        }
        // A link tapped in another app, Streamlah being the browser chosen (Streamlah TV has no Browser).
        if (web && kind == null && !platform.lite) { s.visit(link); return }
        // Said to be a video, whatever its address ends in.
        if (web && kind?.startsWith("video/") == true && parseLink(link) == null) { s.opening = playDirect(s, link, null); return }
        s.offer(link, if (link.startsWith("content:")) platform.nameOf(android.net.Uri.parse(link)) else null)
    }
    /** A notification of something new, tapped: its title's page ([Store.openKey]). */
    fun openTitle(key: String) { store?.openKey = key }
    /** A title on the home screen's Continue widget, tapped: played on where it was left ([Store.resumeKey]). */
    fun resumeTitle(key: String) { store?.resumeKey = key }
    /** The home screen's Music widget, tapped with nothing in the player: the app on Music. */
    fun openMusic() { store?.openMusic = true }
    /** What the app is doing, for the beats of StreamLah Test's report (AndroidCrashes). */
    fun doing(): String? = store?.busyNow()?.takeIf { it.isNotEmpty() }
    fun settleBars() { if (store != null) platform.settleBars() }
    fun typing(on: Boolean) { if (store != null) platform.typing(on) }
    /** A remote's or a keyboard's arrows show the focus; a touch puts it away again (see AndroidPlatform.keyed). */
    fun key(e: android.view.KeyEvent) {
        if (store == null || e.action != android.view.KeyEvent.ACTION_DOWN) return
        when (e.keyCode) { android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_TAB -> platform.arrowsUsed(true) }
    }
    fun touched(e: android.view.MotionEvent) { if (store != null && e.actionMasked == android.view.MotionEvent.ACTION_DOWN && e.getToolType(0) == android.view.MotionEvent.TOOL_TYPE_FINGER) platform.arrowsUsed(false) }
    private var drags: MouseDrag? = null
    /** A touch on its way to the screen: on a television a mouse's drag goes on as a finger's ([MouseDrag]). */
    fun dragged(at: android.app.Activity, e: android.view.MotionEvent, send: (android.view.MotionEvent) -> Boolean): Boolean {
        if (store == null || !platform.isTv) return send(e)
        return (drags ?: MouseDrag(android.view.ViewConfiguration.get(at).scaledTouchSlop.toFloat()).also { drags = it }).pass(e, send)
    }
    internal fun floating(on: Boolean) { platform.floating = on }
    internal fun left() = platform.left()
    internal fun back() = platform.back()
    // Not made yet where the screen closed while it showed only a start's trouble (StartTrouble): nothing to let go of.
    fun attach(activity: ComponentActivity) { if (::platform.isInitialized) platform.attach(activity) }
    /** [activity] destroyed; another may be up already (AndroidPlatform.detach). */
    fun detach(activity: ComponentActivity) { if (::platform.isInitialized) platform.detach(activity) }
    /** The screen left: the icon chosen goes on now (AndroidPlatform.iconOnLeaving). */
    fun leaving() { if (store != null) platform.iconOnLeaving() }
}

/** A home screen Continue widget's choices, in a window of their own ([WidgetSetup]). */
fun ComponentActivity.showWidgetSetup(shows: WidgetShows, posters: Boolean, clear: Boolean, done: (WidgetShows, Boolean, Boolean) -> Unit) {
    val store = Shared.store(this)
    setContent { WidgetSetup(store, shows, posters, clear, done) }
}

fun ComponentActivity.showStreamLah() {
    val store = Shared.store(this)
    // A start that fails, on purpose, to see what the next shows (StartTrouble): `adb shell setprop debug.streamlah 128`.
    AndroidCrashes.step("store")
    if (Probe.on(128)) throw IllegalStateException("A start failed on purpose (debug.streamlah 128)")
    Shared.attach(this)
    addOnPictureInPictureModeChangedListener { Shared.floating(it.isInPictureInPictureMode) }
    addOnUserLeaveHintListener { Shared.left() }
    lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) Shared.back() })
    enableEdgeToEdge()
    // The opening animation, once for the app's start (not as the screen comes back while the app runs).
    Opening.arm()
    // On a TV, Compose's animations go as fast as StillMotion says: not at all with light graphics.
    if (store.platform.isTv) setContent(stillOnTv(store)) { App(store) } else setContent { BarsWhileTyping(Shared::typing) { App(store) } }
    // A mouse pressed outside what has the focus takes it away. An older television then hands it to the first thing on
    // the page, which scrolls there under the mouse and loses the click. There, what is clicked takes it instead (pressable).
    if (store.platform.isTv) composeView(window.decorView)?.autoClearFocusBehavior = androidx.compose.ui.platform.AutoClearFocusBehavior.None
    if (store.platform.isTv) holdRefocus()
    if (store.platform.isTv) QuietAccessibility.keep(this, window.decorView)
    // A TV: the app paints every pixel; the window's own ground would be painted beneath all of them. A phone keeps it, in the
    // app's own colour (AndroidPlatform.bars): its window is moved and resized as the keyboard comes and goes, and without a
    // ground a strip not yet painted could show. (The white strip with the status bar hidden is the keyboard's own: AndroidPlatform.typing.)
    if (store.platform.isTv) window.setBackgroundDrawable(null)
}

/**
 * A TV (not in touch mode) asks for the focus again at once when the thing that had it goes: Compose lets it go in the middle
 * of a change (a list's item taken away, Extensions' after a source was added), and Android's asking again came back into
 * that change, where Compose put the focus on an item it was just taking away and crashed ("Pin should not be called on
 * an already disposed item": a Mi Box 4 of Android 9, every time a source was added). Asked then, the page is asked once
 * the change is done.
 */
private fun ComponentActivity.holdRefocus() {
    val content = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
    val page = content.getChildAt(0) ?: return
    if (page is RefocusLater) return
    content.removeView(page)
    content.addView(RefocusLater(this).apply { addView(page, android.view.ViewGroup.LayoutParams(-1, -1)) }, android.view.ViewGroup.LayoutParams(-1, -1))
}

private class RefocusLater(context: android.content.Context) : android.widget.FrameLayout(context) {
    private var letGo = false
    override fun clearChildFocus(child: android.view.View?) {
        super.clearChildFocus(child)
        // Android asks for it again within this call: from here until the next message, a request waits for the change to end.
        if (!letGo) { letGo = true; post { letGo = false } }
    }
    override fun onRequestFocusInDescendants(direction: Int, previouslyFocusedRect: android.graphics.Rect?): Boolean {
        if (!letGo) return super.onRequestFocusInDescendants(direction, previouslyFocusedRect)
        post { if (findFocus() == null) super.onRequestFocusInDescendants(direction, null) }
        return false
    }
}

private fun composeView(v: android.view.View): androidx.compose.ui.platform.AbstractComposeView? = when (v) {
    is androidx.compose.ui.platform.AbstractComposeView -> v
    is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { composeView(v.getChildAt(it)) }
    else -> null
}

/**
 * How fast Compose's own animations go on a TV: as Android is set (its animator duration scale) and, with light graphics, not
 * at all: each ends at once, as with Android's animations turned off. A row slides to the card the remote lands on by an
 * animation of its own that our margins can't change (a lazy list keeps where its row stops, not how it gets there): 400 ms
 * for a press that moved a row, eight to twenty frames on the owner's projector, each drawing the whole screen. What else
 * moves there already goes by Motion, which light graphics stills; what must move (loading signs, the screensaver) goes by
 * rememberLoop, by the frame's own clock.
 */
private class StillMotion(private val store: Store, private val system: Float) : androidx.compose.ui.MotionDurationScale {
    init { Opening.systemStill = system == 0f }
    override val scaleFactor: Float get() = if (store.light) 0f else system
}

/** The activity's own recomposer, as Android's would be (paused while it is out of sight, gone with it), with [StillMotion]. */
private fun ComponentActivity.stillOnTv(store: Store): androidx.compose.runtime.Recomposer {
    val system = runCatching { android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
    val ui = androidx.compose.ui.platform.AndroidUiDispatcher.CurrentThread
    val clock = androidx.compose.runtime.PausableMonotonicFrameClock(ui[androidx.compose.runtime.MonotonicFrameClock]!!).apply { pause() }
    val context = ui + clock + StillMotion(store, system)
    val recomposer = androidx.compose.runtime.Recomposer(context)
    val job = SupervisorJob()
    CoroutineScope(context + job).launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
    lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e ->
        when (e) {
            androidx.lifecycle.Lifecycle.Event.ON_START -> clock.resume()
            androidx.lifecycle.Lifecycle.Event.ON_STOP -> clock.pause()
            androidx.lifecycle.Lifecycle.Event.ON_DESTROY -> { recomposer.cancel(); job.cancel() }
            else -> {}
        }
    })
    return recomposer
}
