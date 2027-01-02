package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** One page looked through at a time: each is held whole in grey meanwhile. */
private val finding = Mutex()

/** The panels of the page at [path] ([panelsOf]); none where it can't be read. Its file is only looked at. */
internal suspend fun panelsIn(platform: Platform, path: String, backwards: Boolean): PagePanels = finding.withLock {
    try { platform.pageGrey(path)?.let { g -> withContext(Dispatchers.Default) { panelsOf(g, backwards) } } ?: PagePanels.Whole }
    catch (e: CancellationException) { throw e } catch (_: Throwable) { PagePanels.Whole }
}

/** A chapter read panel by panel: each page's panels, once found, and which of them is read. */
@Stable
internal class PanelSteps {
    val found = mutableStateMapOf<Int, PagePanels>()
    private val steps = mutableStateMapOf<Int, Int>()
    /** The whole page looked at for now (a double tap), until the next step. */
    var whole by mutableStateOf(false)
    fun count(page: Int) = found[page]?.all?.size ?: 0
    fun at(page: Int) = (steps[page] ?: 0).coerceIn(0, (count(page) - 1).coerceAtLeast(0))
    /** On to the next panel of [page], or back; false where there is none that way: the page is turned. */
    fun step(page: Int, by: Int): Boolean {
        val to = at(page) + by
        if (to !in 0 until count(page)) return false
        whole = false; steps[page] = to; return true
    }
    private var waited = -1
    /** On from [page] while its panels are still looked for ([there]: its picture has come): it waits for them, they are close; asked again, it is turned. */
    fun waits(page: Int, by: Int, there: Boolean): Boolean {
        if (by < 0 || !there || page in found || waited == page) return false
        waited = page; return true
    }
    /** [page] is come to: read from its first panel, or, gone back to, from its last. */
    fun come(page: Int, by: Int) { steps[page] = if (by < 0) Int.MAX_VALUE else 0 }
    /** [page] is the one read now: the others begin again. */
    fun settled(page: Int) { whole = false; if (waited != page) waited = -1; (steps.keys - page).forEach { steps.remove(it) } }
}

/** How dark the panels not read are. */
private const val VEIL = .74f

/**
 * A page shown whole ([content], in the middle of its room, as large as [sheet] says), brought close to its panel [at]: gliding from
 * one to the next, the others dimmed, or those to come not shown yet ([others]). [found]: null until it is known, when one
 * with panels to hide stays covered. [crop]: the margins cut from what is shown.
 */
@Composable
internal fun PanelView(found: PagePanels?, at: Int, whole: Boolean, others: OtherPanels, sheet: (Size) -> Size?, crop: Crop?, paper: Color, atOnce: Boolean, content: @Composable () -> Unit) {
    val all = found?.all.orEmpty(); val near = all.size > 1 && !whole
    val go = remember { Animatable(at.toFloat()) }; val close = remember { Animatable(if (near) 1f else 0f) }
    LaunchedEffect(found, at, near, atOnce) {
        // From a panel to the one beside it; from further off (a page come back to) it is there at once.
        launch { if (atOnce || abs(go.value - at) > 1.01f) go.snapTo(at.toFloat()) else go.animateTo(at.toFloat(), tween(420, easing = FastOutSlowInEasing)) }
        launch { val to = if (near) 1f else 0f; if (atOnce) close.snapTo(to) else close.animateTo(to, tween(420, easing = FastOutSlowInEasing)) }
    }
    // Black paper's blank is black, unless the colours are turned round.
    val blank = if (found?.dark == true) { if (paper.red + paper.green + paper.blue > 1.5f) Color.Black else Color.White } else paper
    fun page(room: Size): Rect? = sheet(room)?.let { s -> Rect(Offset((room.width - s.width) / 2, (room.height - s.height) / 2), s) }
    fun x(v: Float, p: Rect) = p.left + p.width * (if (crop == null) v else ((v - crop.left) / (1f - crop.left - crop.right)).coerceIn(0f, 1f))
    fun y(v: Float, p: Rect) = p.top + p.height * (if (crop == null) v else ((v - crop.top) / (1f - crop.top - crop.bottom)).coerceIn(0f, 1f))
    Box(Modifier.fillMaxSize().graphicsLayer {
        val p = if (all.size > 1 && close.value > 0f) page(size) else null
        if (p != null) {
            // Where it looks at, and how close, for a panel: all of it in sight, a little room round it.
            fun view(i: Int): Triple<Float, Float, Float> {
                val q = all[i.coerceIn(all.indices)]; val l = x(q.left, p); val r = x(q.right, p); val t = y(q.top, p); val b = y(q.bottom, p)
                return Triple((l + r) / 2, (t + b) / 2, minOf(size.width * .97f / (r - l).coerceAtLeast(1f), size.height * .94f / (b - t).coerceAtLeast(1f)).coerceIn(1f, 4f))
            }
            val a = view(floor(go.value).toInt()); val z = view(ceil(go.value).toInt()); val k = go.value - floor(go.value); val c = close.value
            fun mix(from: Float, to: Float, by: Float) = from + (to - from) * by
            val s = mix(1f, mix(a.third, z.third, k), c)
            scaleX = s; scaleY = s
            translationX = (size.width / 2 - mix(size.width / 2, mix(a.first, z.first, k), c)) * s
            translationY = (size.height / 2 - mix(size.height / 2, mix(a.second, z.second, k), c)) * s
        }
    }.drawWithContent {
        drawContent()
        val p = page(size) ?: return@drawWithContent
        // Not looked through yet: nothing of it is given away.
        if (found == null) { if (others == OtherPanels.Hidden && !whole) drawRect(paper, p.topLeft, p.size); return@drawWithContent }
        if (all.size < 2 || close.value <= 0f) return@drawWithContent
        val now = go.value; val hides = others == OtherPanels.Hidden
        fun veil(i: Int) = if (hides) (i - now).coerceIn(0f, 1f) else abs(i - now).coerceAtMost(1f)
        // What is between the panels is as the ones not read; with the last one come to, the page is there.
        val between = if (hides) (all.lastIndex - now).coerceIn(0f, 1f) else 1f
        val colour = if (hides) blank else Color.Black; val most = close.value * (if (hides) 1f else VEIL)
        fun Path.add(q: ComicPanel) { for (i in q.xs.indices) { val px = x(q.xs[i], p); val py = y(q.ys[i], p); if (i == 0) moveTo(px, py) else lineTo(px, py) }; close() }
        // In one piece where they are as dark as each other: no seams.
        val rest = Path().apply { fillType = PathFillType.EvenOdd; addRect(p) }
        for ((i, q) in all.withIndex()) { val v = veil(i); if (v != between) { rest.add(q); if (v > 0f) drawPath(Path().apply { add(q) }, colour.copy(alpha = v * most)) } }
        if (between > 0f) drawPath(rest, colour.copy(alpha = between * most))
    }) { content() }
}

/** A page of four panels, the second read: the others dimmed, or those to come not there yet ([OtherPanels]); [on] for the one set. */
@Composable
internal fun OtherPanelsPicture(others: OtherPanels, on: Boolean) {
    val mark = if (on) Ink.pandan else Ink.mute
    Canvas(Modifier.size(34.dp, 50.dp)) {
        val w = size.width; val h = size.height; val g = 2.5.dp.toPx(); val r = CornerRadius(2.dp.toPx())
        val rows = listOf(Rect(0f, 0f, w, h * .3f), Rect(w * .42f + g, h * .3f + g, w, h * .66f), Rect(0f, h * .3f + g, w * .42f, h * .66f), Rect(0f, h * .66f + g, w, h))
        rows.forEachIndexed { i, b ->
            val a = if (i == 1) 1f else if (others == OtherPanels.Dimmed) .28f else if (i == 0) 1f else 0f
            if (a > 0f) drawRoundRect(mark.copy(alpha = a), b.topLeft, b.size, r)
            else drawRoundRect(mark.copy(alpha = .35f), b.topLeft, b.size, r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))))
        }
    }
}
