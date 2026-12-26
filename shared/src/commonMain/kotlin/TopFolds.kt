package com.streamlah

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** A phone page's top that folds to its search and chips as its list is scrolled (the owner, of Sources and Live TV: their tops took over a
 *  third of the screen and stayed): the name goes, the search comes up beside Back, and it opens out again at the list's top. [part]: how
 *  far folded, 0 open to 1. */
class TopFold {
    internal var part by mutableFloatStateOf(0f)
    /** How much lower the open one is, as last laid out. */
    internal var most = 0f
    internal suspend fun goTo(to: Float, light: Boolean) { if (light) part = to else animate(part, to, animationSpec = tween(180)) { v, _ -> part = v } }
}

@Composable
fun rememberTopFold(): TopFold {
    val fold = remember { TopFold() }; val light = LocalStore.current.light
    // An iPhone's clock takes the list to its top without a finger: the page's top opens with it.
    val taps = ClockTap.taps; val before = remember { taps }
    LaunchedEffect(taps) { if (taps != before) fold.goTo(0f, light) }
    return fold
}

/** The page whose list folds [fold]: folded before the list goes up, opened by what is left once the list is at its top. */
@Composable
fun Modifier.folds(fold: TopFold): Modifier {
    val light = LocalStore.current.light
    return nestedScroll(remember(fold, light) { object : NestedScrollConnection {
        private fun move(y: Float): Offset {
            if (fold.most <= 0f) return Offset.Zero
            val was = fold.part
            fold.part = (was - y / fold.most).coerceIn(0f, 1f)
            return Offset(0f, (was - fold.part) * fold.most)
        }
        override fun onPreScroll(available: Offset, source: NestedScrollSource) = if (available.y < 0f && fold.part < 1f) move(available.y) else Offset.Zero
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (available.y > 0f && fold.part > 0f) move(available.y) else Offset.Zero
        // Left half way, it goes the rest of the way it is nearer.
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (fold.part > 0f && fold.part < 1f) fold.goTo(if (fold.part > .5f) 1f else 0f, light)
            return Velocity.Zero
        }
    } })
}

/** The top itself: Back and [name]; [under] it; [search]; [chips], [gap] below it; [below] them. Folded, only Back, [search] and [chips] are left. */
@Composable
fun FoldingTop(fold: TopFold, nav: Nav, edge: Dp, gap: Dp, name: @Composable () -> Unit, under: @Composable () -> Unit, search: @Composable () -> Unit, chips: @Composable () -> Unit, below: @Composable () -> Unit) {
    // What folds away opens again where a keyboard or a remote comes to it.
    val opens = Modifier.onFocusChanged { if (it.hasFocus) fold.part = 0f }
    val line = Ink.line
    Layout({
        Box { if (!LocalPaned.current) BackKey(nav) }
        Box(opens) { name() }
        Column(opens) { under() }
        Box { search() }
        Box { chips() }
        Column(opens) { below() }
    }, Modifier.clipToBounds().drawBehind { val h = 1.dp.toPx(); drawRect(line, Offset(0f, size.height - h), size.copy(height = h), alpha = fold.part) }) { m, c ->
        val w = c.maxWidth; val e = edge.roundToPx(); val f = fold.part
        val free = Constraints(maxWidth = w)
        val back = m[0].measure(free)
        val nameX = e + if (back.width > 0) back.width + 14.dp.roundToPx() else 0
        val title = m[1].measure(Constraints.fixedWidth((w - e - nameX).coerceAtLeast(0)))
        val more = m[2].measure(Constraints.fixedWidth(w))
        val findX = lerp(e, e + if (back.width > 0) back.width + 10.dp.roundToPx() else 0, f)
        val find = m[3].measure(Constraints.fixedWidth((w - e - findX).coerceAtLeast(0)))
        val row = m[4].measure(Constraints.fixedWidth(w))
        val rest = m[5].measure(Constraints.fixedWidth(w))
        val top = 28.dp.roundToPx(); val near = 6.dp.roundToPx(); val room = 10.dp.roundToPx()
        val line1 = maxOf(back.height, title.height)
        val gone = top + line1 + more.height
        val findY = lerp(gone, near, f)
        val rowY = findY + find.height + lerp(gap.roundToPx(), room, f)
        val restY = rowY + row.height + lerp(0, room, f)
        val open = gone + find.height + gap.roundToPx() + row.height + rest.height
        val folded = near + find.height + room + row.height + room
        fold.most = (open - folded).toFloat()
        layout(w, lerp(open, folded, f)) {
            val up = (gone * f).toInt(); val fade = (1f - f * 2f).coerceAtLeast(0f)
            // Gone before Back and the search come over them.
            val soon = (1f - f * 4f).coerceAtLeast(0f)
            title.placeRelativeWithLayer(nameX, top + (line1 - title.height) / 2 - up) { alpha = soon }
            more.placeRelativeWithLayer(0, top + line1 - up) { alpha = soon }
            rest.placeRelativeWithLayer(0, restY) { alpha = fade }
            find.placeRelative(findX, findY)
            row.placeRelative(0, rowY)
            back.placeRelative(e, lerp(top + (line1 - back.height) / 2, near + (find.height - back.height) / 2, f))
        }
    }
}
