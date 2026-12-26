package com.streamlah

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A website on a computer ([SiteBrowser]): the system's browser laid over the part of StreamLah's window that holds it (a
 * Mac's), or in a window of its own (Windows', Linux's). Its shield is the helper's: ad servers never asked, pop-ups and jumps stopped.
 */
internal class DesktopSiteView(private val page: WebHelper.Page, start: String, popups: Boolean, private val own: Boolean) : SiteView(start, popups) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** The pages it was at, as the person went: Back goes to the one before while there is one. */
    private val trail = ArrayList<String>()
    /** The pages gone back from, the latest last: Forward goes to it again, until the person goes somewhere new. */
    private val ahead = ArrayList<String>()

    init {
        page.onAsk = { u, _ ->
            if (u.startsWith(SHIELD)) u.removePrefix(SHIELD).let { k -> if (k.startsWith("popup:")) stopped(BlockKind.Popup, hostIn(k.removePrefix("popup:")).orEmpty()) else if (k.startsWith("ad:")) stopped(BlockKind.Request, hostIn(k.removePrefix("ad:")).orEmpty()) }
            else asked(u)
        }
        page.onStop = { k, host, u -> stopped(if (k == "popup") BlockKind.Popup else BlockKind.Jump, host, u) }
        page.onShut = { gone = true }
        page.onTab = { u -> opensTab?.invoke(u) ?: go(u) }
        page.onPressed = { pressedPage() }
        page.strict(StrictSites.now)
        page.load(start, emptyMap())
        page.dockHere(hostIn(start) ?: start)
        // Where it is and its name, as the page says (the helper tells of every frame's address, not only the page's).
        scope.launch {
            while (true) {
                val a = runCatching { page.eval("JSON.stringify([location.href, document.title, document.readyState])") }.getOrNull()
                    ?.let { t -> runCatching { (Json.parseToJsonElement(Json.parseToJsonElement(t).jsonPrimitive.content) as? JsonArray) }.getOrNull() }
                if (a != null) {
                    val href = (a.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (href.startsWith("http") && href != at) { moved(href); went(href) }
                    (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.let { named(it) }
                    loaded((a.getOrNull(2) as? JsonPrimitive)?.contentOrNull == "complete")
                }
                delay(1000)
            }
        }
    }
    override val above get() = true
    /** The page went to [href]: somewhere new, or back or forward by the page itself (a swipe along a trackpad, a mouse's side
     *  buttons, the site's own link), which Back and Forward then go on from. */
    private fun moved(href: String) {
        when {
            trail.lastOrNull() == href -> {}
            trail.size >= 2 && trail[trail.size - 2] == href -> ahead += trail.removeAt(trail.size - 1)
            ahead.lastOrNull() == href -> trail += ahead.removeAt(ahead.size - 1)
            else -> { trail += href; ahead.clear() }
        }
    }

    @Composable
    override fun Page(modifier: Modifier, toBar: () -> Unit) {
        Box(modifier.onGloballyPositioned { c -> val at = c.positionInWindow(); page.place(at.x, at.y, c.size.width.toFloat(), c.size.height.toFloat()) }, Alignment.Center) {
            if (own) Txt(ownWindowSaid(), LocalType.current.body, Modifier.padding(24.dp), 2)
        }
    }
    // Docked on a Mac, a window floats over it; Windows' and Linux's is a window of its own, not over StreamLah's drawing.
    override val overlays get() = true
    @Composable override fun Over(modifier: Modifier, on: Boolean, keys: Boolean, content: @Composable () -> Unit) {
        if (!page.docks) super.Over(modifier, on, keys, content) else FloatingOver(page, page.owner, modifier, on, content, keys)
    }
    override fun focusPage() {}
    // Windows' and Linux's is a window of its own: hidden itself.
    override fun covered(on: Boolean) { page.hideHere(on); if (own) page.hideOwn(on) }
    override fun back(): Boolean {
        if (trail.size < 2) return false
        ahead += trail.removeAt(trail.size - 1)
        scope.launch { runCatching { page.eval("history.back()") } }
        return true
    }
    override fun forward(): Boolean {
        if (ahead.isEmpty()) return false
        trail += ahead.removeAt(ahead.size - 1)
        scope.launch { runCatching { page.eval("history.forward()") } }
        return true
    }
    override fun reload() { page.load(at, emptyMap()) }
    override fun go(url: String) = page.load(url, emptyMap())
    override fun pause() { page.hideHere(true); scope.launch { runCatching { page.eval("document.querySelectorAll('video,audio').forEach(function(v){try{v.pause()}catch(e){}})") } } }
    override fun resume() { page.hideHere(false); if (own) page.hideOwn(false) }
    override fun close() { scope.cancel(); page.onShut = null; page.close() }
    override fun allowPopups(on: Boolean) { super.allowPopups(on); page.popups(on) }
    override fun strict(sites: Set<String>) = page.strict(sites)
    override fun shield(on: Boolean) = page.shield(on)
    override suspend fun eval(script: String) = page.eval(script)
    override suspend fun cookies(url: String) = page.cookies(url)
    override suspend fun agent() = page.agent()
    override fun useAgent(agent: String) = page.agent(agent)
    override val inspects get() = true
    override suspend fun pictureInPicture() = page.pip(PIP)?.let(::unquote)
    override fun inspect() = page.inspect()

    companion object {
        const val SHIELD = "slshield:"
        /** What the shield stopped, told to the helper: WebKit (a Mac's, Linux's) hears it by its message handler, Windows' WebView2 by its web messages. */
        const val TELL = "if (window.webkit && webkit.messageHandlers && webkit.messageHandlers.sl) webkit.messageHandlers.sl.postMessage(['slshield:' + k + ':' + u, 'GET']); else if (window.chrome && chrome.webview) chrome.webview.postMessage('slshield:' + k + ':' + u);"
    }
}

/**
 * What is laid over a docked page (a Mac's), in a window of its own at the pop-up level, above the page's window (at the floating
 * one): borderless and clear, its size its [content]'s, its top right at the place [modifier] gives it in StreamLah's window.
 * Shown while the page is, StreamLah or the helper is in front, and it holds something ([on], or still going away).
 *
 * Neither its showing nor its size waits for StreamLah's window to be drawn: a Mac stops drawing a window another app's covers,
 * and a window too small to be drawn never learns its content's size. So it is given room (the most it holds) as soon as it is [on],
 * and what is in front is looked at every fifth of a second, as well as when the helper says.
 */
@Composable
internal fun FloatingOver(page: WebHelper.Page, helper: WebHelper, modifier: Modifier, on: Boolean, content: @Composable () -> Unit, keys: Boolean = false) {
    var at by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    // Its place: a speck where the card's top right would be, in StreamLah's window, beneath the page.
    Box(modifier.size(1.dp).onGloballyPositioned { c -> val p = c.positionInWindow(); at = androidx.compose.ui.geometry.Offset(p.x + c.size.width, p.y) })
    val o = page.drawnAt; val a = at
    if (o == null || a == null || !page.shownNow) return
    // How large what it holds is (points); none while it holds nothing.
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize(0, 0)) }
    val x = (o.first + a.x / o.third).toInt(); val y = (o.second + a.y / o.third).toInt()
    val measured = size.width > 1 && size.height > 1
    val holds = on || measured
    // Its size what it holds (a clear part of it would take the page's clicks), laid as soon as that is measured, there (laid
    // from StreamLah's window, a frame or two later, it trailed the card and jerked); room enough before it is.
    val (wide, high) = if (measured) size.width to size.height else ROOM
    val made = remember { arrayOfNulls<java.awt.Window>(1) }
    val wanted = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    wanted.set(holds)
    DisposableEffect(helper) {
        fun look() { made[0]?.let { w -> val want = wanted.get() && (helper.frontNow || ownActive()); if (w.isVisible != want) w.isVisible = want } }
        val told: (Boolean) -> Unit = { javax.swing.SwingUtilities.invokeLater(::look) }
        helper.onFront.add(told)
        val every = javax.swing.Timer(200) { look() }.apply { start() }
        onDispose { helper.onFront.remove(told); every.stop() }
    }
    // A menu's: the keyboard its window's as it opens (its arrows, Escape, its search box), not as a box in it is first pressed:
    // a clear window taking the keyboard is drawn again whole, and the menu blinked under the mouse (the owner, 2026-12-21).
    // StreamLah's own window has it back as it closes.
    LaunchedEffect(keys) {
        // (Shown a moment after it is asked for: looked for a little while.)
        if (keys) for (i in 0 until 20) { kotlinx.coroutines.delay(25); val w = made[0]; if (w != null && w.isVisible) { if (!w.isFocused) { w.toFront(); w.requestFocus() }; break } }
        else { val own = java.awt.Window.getWindows().firstOrNull { it is java.awt.Frame && it.isVisible && it !== made[0] }; if (made[0]?.isFocused == true) own?.toFront() }
    }
    androidx.compose.ui.window.Window(
        visible = holds && helper.front,
        create = {
            androidx.compose.ui.awt.ComposeWindow().apply {
                type = java.awt.Window.Type.POPUP; isUndecorated = true; isTransparent = true; isAlwaysOnTop = true
                isResizable = false; isAutoRequestFocus = false; focusableWindowState = true; background = java.awt.Color(0, 0, 0, 0)
                // No shadow: a Mac's would draw the clear room it is given round it.
                rootPane.putClientProperty("Window.shadow", false)
                setBounds(x - wide, y, wide, high)
                // Shown, however it came to be: the pages go beneath it, at their level as it is, or they cover it.
                addComponentListener(object : java.awt.event.ComponentAdapter() { override fun componentShown(e: java.awt.event.ComponentEvent?) { helper.under() } })
            }.also { made[0] = it }
        },
        dispose = { made[0] = null; it.dispose() },
        update = { w -> if (w.x != x - wide || w.y != y || w.width != wide || w.height != high) w.setBounds(x - wide, y, wide, high) },
    ) {
        val d = androidx.compose.ui.platform.LocalDensity.current.density
        Box(Modifier.fillMaxSize(), Alignment.TopEnd) {
            Box(Modifier.wrapContentSize(Alignment.TopEnd, unbounded = true).onSizeChanged { s ->
                size = if (s.width == 0 || s.height == 0) androidx.compose.ui.unit.IntSize(0, 0) else androidx.compose.ui.unit.IntSize((s.width / d).toInt() + 1, (s.height / d).toInt() + 1)
                // Laid at once, its top right where it was.
                made[0]?.let { w -> if (size.width > 1 && size.height > 1 && (w.width != size.width || w.height != size.height)) w.setBounds(w.x + w.width - size.width, w.y, size.width, size.height) }
            }) { content() }
        }
    }
}

/** One of StreamLah's own windows is the active one (so StreamLah is in front, whatever the helper last said). */
private fun ownActive() = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow != null

/** The room a window laid over a page is given before it knows its content's size (points): a card's width, and its tallest. */
private val ROOM = 344 to 440
