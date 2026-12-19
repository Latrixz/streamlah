package com.streamlah

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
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
 * Mac's), or in a window of its own (Windows'). Its shield is the helper's: ad servers never asked, pop-ups and jumps stopped.
 */
internal class DesktopSiteView(private val page: WebHelper.Page, start: String, popups: Boolean, private val own: Boolean) : SiteView(start, popups) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** The pages it was at, as the person went: Back goes to the one before while there is one. */
    private val trail = ArrayList<String>()

    init {
        page.onAsk = { u, _ ->
            if (u.startsWith(SHIELD)) u.removePrefix(SHIELD).let { k -> if (k.startsWith("popup:")) stopped(BlockKind.Popup, hostIn(k.removePrefix("popup:")).orEmpty()) else if (k.startsWith("ad:")) stopped(BlockKind.Request, hostIn(k.removePrefix("ad:")).orEmpty()) }
            else asked(u)
        }
        page.onStop = { k, host -> stopped(if (k == "popup") BlockKind.Popup else BlockKind.Jump, host) }
        page.onShut = { gone = true }
        page.load(start, emptyMap())
        page.dockHere(hostIn(start) ?: start)
        // Where it is and its name, as the page says (the helper tells of every frame's address, not only the page's).
        scope.launch {
            while (true) {
                val a = runCatching { page.eval("JSON.stringify([location.href, document.title, document.readyState])") }.getOrNull()
                    ?.let { t -> runCatching { (Json.parseToJsonElement(Json.parseToJsonElement(t).jsonPrimitive.content) as? JsonArray) }.getOrNull() }
                if (a != null) {
                    val href = (a.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (href.startsWith("http") && href != at) { if (trail.lastOrNull() != href) trail += href; went(href) }
                    (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.let { named(it) }
                    loaded((a.getOrNull(2) as? JsonPrimitive)?.contentOrNull == "complete")
                }
                delay(1000)
            }
        }
    }
    override val above get() = true

    @Composable
    override fun Page(modifier: Modifier, toBar: () -> Unit) {
        Box(modifier.onGloballyPositioned { c -> val at = c.positionInWindow(); page.place(at.x, at.y, c.size.width.toFloat(), c.size.height.toFloat()) }, Alignment.Center) {
            if (own) Txt(ownWindowSaid(), LocalType.current.body, Modifier.padding(24.dp), 2)
        }
    }
    override fun focusPage() {}
    override fun covered(on: Boolean) = page.hideHere(on)
    override fun back(): Boolean {
        if (trail.size < 2) return false
        trail.removeAt(trail.size - 1)
        scope.launch { runCatching { page.eval("history.back()") } }
        return true
    }
    override fun reload() { page.load(at, emptyMap()) }
    override fun go(url: String) = page.load(url, emptyMap())
    override fun pause() { page.hideHere(true); scope.launch { runCatching { page.eval("document.querySelectorAll('video,audio').forEach(function(v){try{v.pause()}catch(e){}})") } } }
    override fun resume() { page.hideHere(false) }
    override fun close() { scope.cancel(); page.onShut = null; page.close() }
    override fun allowPopups(on: Boolean) { super.allowPopups(on); page.popups(on) }
    override suspend fun eval(script: String) = page.eval(script)
    override suspend fun cookies(url: String) = page.cookies(url)
    override suspend fun agent() = page.agent()

    companion object {
        const val SHIELD = "slshield:"
        const val TELL = "webkit.messageHandlers.sl.postMessage(['slshield:' + k + ':' + u, 'GET']);"
    }
}
