package com.streamlah


import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Velocity
import kotlin.math.roundToInt

/** A page's top (its name, its switches, its chips) that goes up as what is under it is scrolled up and comes back as it is scrolled
 *  down, as a phone's apps do (Discord, Cruezxsp: Library's top took a third of the screen). What goes is marked [goesWithTop]: the
 *  page goes up as far as the lowest of them ends, so what is under them, the posters, keeps the whole screen. */
class TopHider {
    internal var shift by mutableFloatStateOf(0f)
    internal val marks = HashMap<Any, LayoutCoordinates>()
    internal var page: LayoutCoordinates? = null
    /** How far it can go: to where the lowest mark ends, as laid out before it went. */
    internal val most: Float get() {
        val on = page?.takeIf { it.isAttached } ?: return 0f
        return marks.values.filter { it.isAttached }.maxOfOrNull { on.localPositionOf(it, Offset(0f, it.size.height.toFloat())).y }?.coerceAtLeast(0f) ?: 0f
    }
    fun show() { shift = 0f }
}

internal val LocalTopHider = staticCompositionLocalOf<TopHider?> { null }

/** Marks what goes up with the page's top ([TopHides]); in focus (a key, a remote), the top comes back. */
@Composable
fun Modifier.goesWithTop(): Modifier {
    val hider = LocalTopHider.current ?: return this
    val key = remember { Any() }
    DisposableEffect(hider, key) { onDispose { hider.marks.remove(key); hider.shift = hider.shift.coerceAtMost(hider.most) } }
    return onGloballyPositioned { hider.marks[key] = it }
        .onFocusChanged { if (it.hasFocus) hider.show() }
}

/** [content] whose marked top ([goesWithTop]) goes up while it is scrolled, where [on] (a phone's narrow screen), back in full when [again] changes. */
@Composable
fun TopHides(on: Boolean, again: Any?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val hider = remember { TopHider() }
    val light = LocalStore.current.light
    LaunchedEffect(on, again) { hider.shift = 0f }
    val scroll = remember(hider, on, light) { object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!on) return Offset.Zero
            val was = hider.shift
            hider.shift = (was - available.y).coerceIn(0f, hider.most)
            return Offset(0f, was - hider.shift)
        }
        // Left half way, it goes the rest of the way it is nearer.
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            val all = hider.most; val now = hider.shift
            if (on && now > 0f && now < all) { val to = if (now > all / 2) all else 0f; if (light) hider.shift = to else animate(now, to, animationSpec = tween(180)) { v, _ -> hider.shift = v } }
            return Velocity.Zero
        }
    } }
    CompositionLocalProvider(LocalTopHider provides hider) {
        Box(modifier.clipToBounds().nestedScroll(scroll)) {
            // Laid out as tall as it is shown and the top it lost, put that much higher: the posters' edge stays at the screen's.
            Box(Modifier.fillMaxSize().layout { m, c ->
                val up = if (on) hider.shift.roundToInt() else 0
                val p = m.measure(if (c.hasBoundedHeight) c.copy(minHeight = c.minHeight + up, maxHeight = c.maxHeight + up) else c)
                layout(p.width, c.maxHeight.takeIf { c.hasBoundedHeight } ?: p.height) { p.place(0, -up) }
            }.onGloballyPositioned { hider.page = it }) { content() }
        }
    }
}
