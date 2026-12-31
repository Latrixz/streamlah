package com.streamlah

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import kotlin.math.PI
import kotlin.math.sin

/** Flung, however hard, a pager turns one page; [atOnce], let go it is there, without gliding ([PageTurn.None]). */
@Composable
internal fun onePageFling(pager: PagerState, atOnce: Boolean) = PagerDefaults.flingBehavior(pager, pagerSnapDistance = PagerSnapDistance.atMost(1),
    snapAnimationSpec = if (atOnce) snap() else spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = Int.VisibilityThreshold.toFloat()))

/** To page [to]: turned to, or [atOnce]. */
internal suspend fun PagerState.turnTo(to: Int, atOnce: Boolean) { if (atOnce) scrollToPage(to) else animateScrollToPage(to) }

/**
 * A page of a pager turned as a paper is, in the novel and the manga reader: a slanted fold sweeps across the page going,
 * what is past it folded over so what is on it shows through the back faintly, lit along the bend and casting a soft
 * shadow on what it uncovers. [turn] is how far through its turn the page is: 0 read, 1 turned, -1 the next, waiting beneath.
 * [ground] is what is around the page, [paper] the back of its paper. A page narrower than its room (one shown whole in a wide
 * window) says how large it is, in the middle: [sheet], and how wide what turns is, [reach], so the fold begins at its edge.
 */
internal fun Modifier.paperTurn(
    rtl: Boolean, ground: Color, paper: Color = ground, reach: (Size) -> Float = { it.width }, sheet: (Size) -> Size? = { null }, turn: () -> Float,
): Modifier {
    fun at() = turn().coerceIn(-1f, 1f)
    return zIndex(at() + 1f).graphicsLayer {
        // The pager's own slide undone: each page sits still, the one leaving curled over it. One wholly turned is left where
        // the pager has it, out of sight: over the page read, it took the touches meant for that.
        val o = at()
        translationX = if (o >= 1f) 0f else o * size.width * (if (rtl) -1 else 1)
    }.drawWithContent {
        val o = at()
        if (o <= 0f) {
            // Waiting beneath the page turning: in its shadow until that has gone.
            drawContent()
            if (o < -0.01f) drawRect(Color.Black.copy(alpha = -o * .35f))
        } else if (o < 1f) {
            val w = size.width; val h = size.height
            // From the paper's edge to the window's: folded over, it is out of sight only once past that.
            val edge = (w + reach(size).coerceIn(0f, w)) / 2f
            val c = edge * (1f - o)
            // Gripped a little below the middle, the fold leaning most mid-turn, square again as it settles.
            val lean = -18f * sin(PI.toFloat() * o)
            val pivot = Offset(c, h * .55f)
            val middle = Offset(w / 2f, h / 2f)
            withTransform({ if (rtl) scale(-1f, 1f, middle) }) {
                // What is still to turn, bending away into the fold.
                withTransform({ rotate(lean, pivot); clipRect(-w, -h, c, h * 2f) }) {
                    withTransform({ rotate(-lean, pivot); if (rtl) scale(-1f, 1f, middle) }) { this@drawWithContent.drawContent() }
                    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = .26f), startX = c - w * .16f, endX = c),
                        topLeft = Offset(c - w * .16f, -h), size = Size(w * .16f, h * 3f))
                }
                // The back of what is folded over: the page's own paper, what is on it faint through it.
                val strip = edge - c
                if (strip > 0.5f) withTransform({ rotate(lean, pivot); clipRect(c - strip, -h, c, h * 2f) }) {
                    drawRect(ground, Offset(c - strip, -h), Size(strip, h * 3f))
                    val whole = sheet(size)
                    withTransform({ scale(-1f, 1f, pivot); rotate(-lean, pivot); if (rtl) scale(-1f, 1f, middle) }) {
                        this@drawWithContent.drawContent()
                        if (whole != null) drawRect(paper.copy(alpha = .72f), Offset((w - whole.width) / 2f, (h - whole.height) / 2f), whole)
                    }
                    if (whole == null) drawRect(ground.copy(alpha = .72f), Offset(c - strip, -h), Size(strip, h * 3f))
                    drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .22f), .3f to Color.Transparent, .85f to Color.Transparent, 1f to Color.White.copy(alpha = .18f), startX = c - strip, endX = c),
                        topLeft = Offset(c - strip, -h), size = Size(strip, h * 3f))
                }
                // Its shadow, cast just ahead on what it uncovers.
                val cast = w * .12f * (1f - o)
                if (cast > 1f) withTransform({ rotate(lean, pivot); clipRect(c, -h, w * 2f, h * 2f) }) {
                    drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .3f * (1f - o)), 1f to Color.Transparent, startX = c, endX = c + cast),
                        topLeft = Offset(c, -h), size = Size(cast, h * 3f))
                }
            }
        }
    }
}
