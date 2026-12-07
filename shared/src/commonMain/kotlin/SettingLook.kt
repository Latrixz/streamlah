package com.streamlah

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/** Where a line of settings lies among those beside it: the group's ends are round, the lines between it nearly square. */
internal enum class End { Only, First, Middle, Last;
    val shape get() = when (this) { Only -> RoundedCornerShape(20.dp); First -> RoundedCornerShape(20.dp, 20.dp, 6.dp, 6.dp); Middle -> RoundedCornerShape(6.dp); Last -> RoundedCornerShape(6.dp, 6.dp, 20.dp, 20.dp) } }

/** Where the [Pick] or [Dial] being drawn lies in its group; none outside a [grouped] list. */
internal val LocalEnd = staticCompositionLocalOf<End?> { null }

/** The kind of an item that is a line of settings: lines one after another make a group. */
object SettingRow

/** A heading over a group, as on the first page of Settings. */
fun LazyListScope.heading(name: String) = item { Txt(name, LocalType.current.small.copy(fontSize = 13.sp, letterSpacing = .3.sp), Modifier.padding(start = 6.dp, top = 18.dp)) }

/** A word about the lines beside it: lined up with the headings, an "i" before it. */
fun LazyListScope.aside(text: String, top: Dp = 2.dp, bottom: Dp = 2.dp) = item {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = top, bottom = bottom), Arrangement.spacedBy(8.dp)) {
        Icon(Icons.info, 15.dp, Ink.mute, Modifier.padding(top = 1.dp))
        Txt(text, LocalType.current.small, Modifier.weight(1f), 5)
    }
}

/**
 * A list of settings whose items of the kind [SettingRow], one after another, are drawn as one group.
 * Its items are known before any is drawn, so each line knows its neighbours from the start. The list's own spacing should be none.
 */
fun LazyListScope.grouped(gap: Dp = 8.dp, build: LazyListScope.() -> Unit) {
    val all = Recorder().apply(build).all
    for ((i, e) in all.withIndex()) {
        val line = e.type == SettingRow
        val up = line && all.getOrNull(i - 1)?.type == SettingRow; val down = line && all.getOrNull(i + 1)?.type == SettingRow
        val end = if (!line) null else when { up && down -> End.Middle; up -> End.Last; down -> End.First; else -> End.Only }
        // The list isn't told the kind: it is for the groups alone.
        item(e.key) {
            // Over its neighbours while in focus or under the mouse, so the ring around it shows whole.
            var focused by remember { mutableStateOf(false) }; var hovered by remember { mutableStateOf(false) }
            Box(Modifier.padding(top = if (i == 0) 0.dp else if (up) 2.dp else gap).zIndex(if (focused || hovered) 1f else 0f).onFocusChanged { focused = it.hasFocus }
                .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Enter) hovered = true else if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) hovered = false } } }) {
                CompositionLocalProvider(LocalEnd provides end) { e.content(this@item) }
            }
        }
    }
}

private class Entry(val key: Any?, val type: Any?, val content: @Composable LazyItemScope.() -> Unit)

private class Recorder : LazyListScope {
    val all = mutableListOf<Entry>()
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) { all += Entry(key, contentType, content) }
    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) {
        for (j in 0 until count) all += Entry(key?.invoke(j), contentType(j)) { itemContent(j) }
    }
}

/** On or off, as a switch: the knob slides to the side that is on. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val still = LocalStore.current.light
    val x by animateDpAsState(if (on) 18.dp else 0.dp, if (still) spring(stiffness = Spring.StiffnessHigh) else spring(dampingRatio = .7f, stiffness = 600f))
    val track by animateColorAsState(if (on) Ink.pandan else Ink.mute.copy(alpha = .35f))
    Box(modifier.size(44.dp, 26.dp).background(track, CircleShape).padding(3.dp)) {
        Box(Modifier.offset(x = x).size(20.dp).background(Color.White, CircleShape), Alignment.Center) {}
    }
}

private typealias Spring = androidx.compose.animation.core.Spring
