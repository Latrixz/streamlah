package com.streamlah

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp

/** YouTube's player on a computer: laid over the panel's place in StreamLah's window (a Mac's), or in a window of its own (Windows', Linux's). */
internal class DesktopTube(private val page: WebHelper.Page, start: String, private val headers: Map<String, String>, private val own: Boolean) : TubePlayer {
    override var gone by mutableStateOf(false); private set
    override var onLink: ((String?) -> Unit)? = null
    init {
        page.onStop = { _, _, u -> javax.swing.SwingUtilities.invokeLater { onLink?.invoke(u) } }
        page.onTab = { u -> javax.swing.SwingUtilities.invokeLater { onLink?.invoke(u) } }
        page.onShut = { gone = true }
        page.load(start, headers)
        page.dockHere("YouTube")
    }
    @Composable override fun Page(modifier: Modifier) {
        Box(modifier.onGloballyPositioned { c -> val at = c.positionInWindow(); page.place(at.x, at.y, c.size.width.toFloat(), c.size.height.toFloat()) }, Alignment.Center) {
            if (own) Txt(ownWindowSaid(), LocalType.current.body, Modifier.padding(24.dp), 2)
        }
    }
    override fun go(url: String) = page.load(url, headers)
    override suspend fun ask(script: String) = page.eval(script)?.trim('"')
    override fun covered(on: Boolean) { page.hideHere(on); if (own) page.hideOwn(on) }
    override fun close() { page.onShut = null; page.onStop = null; onLink = null; page.close() }
}
