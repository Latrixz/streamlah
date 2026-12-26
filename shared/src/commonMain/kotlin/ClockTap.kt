package com.streamlah

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * An iPhone's clock tapped takes the list in sight to its top, as the iPhone's own lists do. Compose's lists aren't UIKit's, so
 * the iPhone doesn't know them: a scroll view out of sight hears it (main.swift) and tells [tapped]. Every page's list says it is
 * here through [scrollBar]; the one in sight is the newest of those taking up most of the screen (a page opened over another, a
 * sheet over a page), not a narrow side list.
 */
object ClockTap {
    private class Spot(val n: Long, val state: ScrollableState, val scope: CoroutineScope) { var at = Rect.Zero }
    private val spots = mutableListOf<Spot>()
    private var count = 0L
    /** How many times it took a list there: a page whose top folds ([TopFold]) opens it. */
    var taps by mutableIntStateOf(0); private set

    fun tapped() {
        val shown = spots.filter { it.at.width > 0f && it.at.height > 0f && it.state.upright() }
        val most = shown.maxOfOrNull { it.at.width * it.at.height } ?: return
        val s = shown.filter { it.at.width * it.at.height >= most * .4f }.maxByOrNull { it.n } ?: return
        s.scope.launch { s.state.toTop(); taps++ }
    }

    /** Which of these a list in sight is: the newest of the big ones (as [tapped] picks). For tests. */
    internal fun chosen(): ScrollableState? {
        val shown = spots.filter { it.at.width > 0f && it.at.height > 0f && it.state.upright() }
        val most = shown.maxOfOrNull { it.at.width * it.at.height } ?: return null
        return shown.filter { it.at.width * it.at.height >= most * .4f }.maxByOrNull { it.n }?.state
    }

    internal fun follow(state: ScrollableState): Modifier = Modifier.composed {
        val scope = rememberCoroutineScope()
        val spot = remember(state) { Spot(count++, state, scope) }
        DisposableEffect(spot) { spots += spot; onDispose { spots -= spot } }
        Modifier.onGloballyPositioned { spot.at = if (it.isAttached) it.boundsInWindow() else Rect.Zero }
    }

    /** Going down the page, not along a row; a chat's list from the bottom has no top to go to. */
    private fun ScrollableState.upright() = when (this) {
        is LazyListState -> layoutInfo.orientation == Orientation.Vertical && !layoutInfo.reverseLayout
        is LazyGridState -> layoutInfo.orientation == Orientation.Vertical && !layoutInfo.reverseLayout
        is LazyStaggeredGridState -> layoutInfo.orientation == Orientation.Vertical
        is ScrollState -> true
        else -> false
    }

    private suspend fun ScrollableState.toTop() {
        when (this) {
            is LazyListState -> { if (firstVisibleItemIndex > 12) scrollToItem(8); animateScrollToItem(0) }
            is LazyGridState -> { if (firstVisibleItemIndex > 40) scrollToItem(24); animateScrollToItem(0) }
            is LazyStaggeredGridState -> { if (firstVisibleItemIndex > 40) scrollToItem(24); animateScrollToItem(0) }
            is ScrollState -> animateScrollTo(0)
        }
    }
}
