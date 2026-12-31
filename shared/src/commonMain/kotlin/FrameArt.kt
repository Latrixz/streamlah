package com.streamlah

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// Frames and moving pictures, drawn in code from the mockups in .pandacode/design (frames-epic, frames-gallery).
// Everything is drawn in the mockups' 200-unit space: the picture is the circle of radius 50 at (100, 100),
// a frame's ring is centred at radius 55. The frames are their own art: their colours are not the app's.

/** A profile's picture inside its frame. [size] is the picture's diameter; the frame's ornaments (wings, flames, crown) draw outside it, beyond the layout bounds (nothing clips them), up to about 0.5×size on each side ([frameReach]); under [COMPACT_BELOW] a frame with a compact form (the team's, whose wings are wide) draws that. [moving]: animate; false draws one still frame (the same picture every time, glows at their fullest). [picture]: a moving picture's id drawn in place of [face]; [face] draws the person's own picture (already clipped to a circle by FramedFace). */
@Composable
fun FramedFace(frame: String?, picture: String?, size: Dp, moving: Boolean, modifier: Modifier = Modifier, grand: Boolean = false, face: @Composable () -> Unit) {
    // A frame with a compact form (the team's) is whole only where it is [grand]: big, with room all round (a card, a centred profile).
    val art = frame?.let { ARTS[it]?.let { a -> if (grand) a.at(size) else a.compact ?: a } }
    val pic = picture?.let { PIC_ART[it] }
    // Only a moving frame or picture has a clock; a still one (lists of many) never makes one.
    val time: State<Float>? = if (moving && (art?.moves == true || pic != null)) {
        rememberInfiniteTransition().animateFloat(0f, LOOP, infiniteRepeatable(tween((LOOP * 1000).toInt(), easing = LinearEasing)))
    } else null
    // Still, a frame is drawn once into a picture of its own, ornaments and all, and that picture is what each frame draws: a
    // TV draws its whole screen again for every frame (the owner's projector allows it no less), and the frame in the corner,
    // dozens of curves and gradients, was a third of the time each of those frames took to draw.
    // Kept with the face itself, not with this drawing: the face composed again (a Settings list composes again for each press
    // of the remote) would otherwise draw it afresh, in software, each time.
    val bakedArt = remember(art, frame) { Baked() }
    val drawn = if (art == null) modifier.size(size) else if (time == null) modifier.size(size).drawWithContent {
        if (bakedArt.at != this.size) {
            val spread = SPREADS[frame]
            val pad = this.size.width * (maxOf(art.reach, spread?.side ?: 0f, spread?.up ?: 0f, spread?.down ?: 0f) + .1f)
            bakedArt.at = this.size; bakedArt.pad = pad
            bakedArt.behind = art.behind?.let { b -> baked(pad) { inSpace { b(null) } } }
            bakedArt.front = art.front?.let { f -> baked(pad) { inSpace { f(null) } } }
        }
        val pad = bakedArt.pad
        bakedArt.behind?.let { drawImage(it, Offset(-pad, -pad)) }
        drawContent()
        bakedArt.front?.let { drawImage(it, Offset(-pad, -pad)) }
    } else modifier.size(size).drawWithContent {
        val t = time?.value
        art.behind?.let { b -> inSpace { b(t) } }
        drawContent()
        art.front?.let { f -> inSpace { f(t) } }
    }
    val bakedPic = remember(pic) { Baked() }
    Box(drawn) {
        Box(Modifier.matchParentSize().clip(CircleShape)) {
            if (pic != null) Spacer(Modifier.matchParentSize().then(
                // Still, drawn once into a picture, as a still frame is.
                if (time == null) Modifier.drawBehind {
                    if (bakedPic.at != this.size) { bakedPic.at = this.size; bakedPic.behind = baked(0f) { inSpace { pic(null) } } }
                    bakedPic.behind?.let { drawImage(it) }
                }
                else Modifier.drawBehind { val t = time.value; inSpace { pic(t) } },
            )) else face()
        }
    }
}

/** How far a frame's ornaments reach beyond the picture, as a share of its size on each side (0 for none), so callers can leave room; with the picture's [size], that of the form drawn at that size (without, the big form's). */
fun frameReach(frame: String?, size: Dp? = null): Float = frame?.let { f -> ARTS[f]?.let { if (size == null) it.reach else it.at(size).reach } } ?: 0f

/** How far a frame's big form reaches beyond the picture to either side, up and down, as a share of its size: as drawn (moving, measured). */
class Spread(val side: Float, val up: Float, val down: Float)

private val SPREADS = mapOf(
    "bronze" to Spread(.1f, .1f, .14f), "silver" to Spread(.2f, .1f, .16f), "gold" to Spread(.34f, .13f, .24f), "platinum" to Spread(.5f, .55f, .24f),
    "diamond" to Spread(.5f, .55f, .36f), "mythic" to Spread(.66f, .63f, .35f), "legend" to Spread(.5f, .55f, .35f), "seraph" to Spread(.66f, .48f, .26f),
    "phoenix" to Spread(.56f, .63f, .5f), "frostbound" to Spread(.5f, .53f, .36f), "overclock" to Spread(.36f, .36f, .35f), "stargazer" to Spread(.48f, .33f, .26f),
    "sakura" to Spread(.48f, .48f, .43f), "abyss" to Spread(.56f, .63f, .3f), "lunar" to Spread(.25f, .13f, .24f), "raya" to Spread(.25f, .26f, .11f),
    "deepavali" to Spread(.16f, .21f, .2f), "christmas" to Spread(.16f, .16f, .12f), "moon" to Spread(.3f, .27f, .11f), "songkran" to Spread(.3f, .3f, .29f),
    "host" to Spread(.3f, .35f, .12f), "binger" to Spread(.1f, .11f, .1f), "friendly" to Spread(.22f, .13f, .15f), "nightowl" to Spread(.26f, .15f, .24f),
    "dayone" to Spread(.22f, .13f, .3f), "supporter" to Spread(.26f, .14f, .23f), "founder" to Spread(1.32f, .81f, .56f), "moderator" to Spread(1.3f, .91f, .97f),
)

/** [frameReach] by direction, for the form drawn at [size] where it is grand: wide wings need room to the sides, not above. */
fun frameSpread(frame: String?, size: Dp): Spread {
    val a = frame?.let { ARTS[it] } ?: return Spread(0f, 0f, 0f)
    val drawn = a.at(size)
    return if (drawn !== a) Spread(drawn.reach, drawn.reach, drawn.reach) else SPREADS[frame] ?: Spread(a.reach, a.reach, a.reach)
}

/** A frame's own colour, for a row of many faces that shows it as a plain ring (Friends online): the colour its art is known by. */
private val TINTS = mapOf(
    "bronze" to 0xFFE3A86C, "silver" to 0xFFC9D6E3, "gold" to 0xFFF2C44D, "platinum" to 0xFF9FE7E2, "diamond" to 0xFF6FD3FF, "mythic" to 0xFFFF6A00,
    "legend" to 0xFFFFB14A, "seraph" to 0xFFFFE08A, "phoenix" to 0xFFFF7A1A, "frostbound" to 0xFFBFF3FF, "overclock" to 0xFF34F5FF, "stargazer" to 0xFF9C7BFF,
    "sakura" to 0xFFFFB0C8, "abyss" to 0xFFB14CFF, "lunar" to 0xFFC8102E, "raya" to 0xFF1E9A5B, "deepavali" to 0xFFB0307A, "christmas" to 0xFFE23B3B,
    "moon" to 0xFFF5D76E, "songkran" to 0xFF3CC6E8, "host" to 0xFFC7F24A, "binger" to 0xFF8A8F99, "friendly" to 0xFFFF8FB1, "nightowl" to 0xFF5866D8,
    "vinyl" to 0xFFE8503A, "headphones" to 0xFF8E7BFF, "equaliser" to 0xFF2FE0A2, "goldrecord" to 0xFFF2C44D,
    "dayone" to 0xFFC7F24A, "supporter" to 0xFFFFDD00, "founder" to 0xFFF2C44D, "moderator" to 0xFF3B82F6,
)
/** [TINTS]'s colour of [frame]; a frame drawn here without one has a light ring. Null for none. */
fun frameTint(frame: String?): Color? = frame?.let { TINTS[it]?.let(::Color) ?: if (it in ARTS) Color(0xCCFFFFFF) else null }

/** Under this size a frame with a compact form draws that: no wings, rays or wide lights over names and neighbours. */
val COMPACT_BELOW: Dp = 72.dp

/** Every frame and picture id that is drawn here (for previews and tests). */
internal val frameArtIds: List<String> get() = ARTS.keys.toList()
internal val pictureArtIds: List<String> get() = PIC_ART.keys.toList()

// ---------------------------------------------------------------------------------------------------------------
// Time

/** The clock runs this long, then starts again (every period below fits it, or nearly). */
private const val LOOP = 1260f

/** Where in its [period] an animation is at [t] (0 to 1), started [delay] seconds late; [still] when not moving. */
private fun phase(t: Float?, period: Float, delay: Float = 0f, still: Float = 0f): Float =
    if (t == null) still else (((t - delay) % period) + period) % period / period

/** 0 at 0 and 1, 1 at the middle: CSS's ease-in-out "0%,100% {a} 50% {b}". */
private fun swing(p: Float) = (1f - cos(2f * PI.toFloat() * p)) / 2f

/** Keyframes at even steps from 0 to 1, eased between. */
private fun kf(p: Float, vararg v: Float): Float {
    val n = v.size - 1
    val x = (p * n).coerceIn(0f, n.toFloat())
    val i = x.toInt().coerceAtMost(n - 1)
    val f = x - i
    val e = f * f * (3 - 2 * f)
    return v[i] + (v[i + 1] - v[i]) * e
}

private fun rad(deg: Float) = deg * PI.toFloat() / 180f

// ---------------------------------------------------------------------------------------------------------------
// Drawing helpers

/** Draws [block] in the 200-unit space, the picture's circle at (100, 100) with radius 50, whatever this box's size. */
private inline fun DrawScope.inSpace(block: DrawScope.() -> Unit) {
    val k = size.width / 100f
    withTransform({ translate(-size.width / 2f, -size.height / 2f); scale(k, k, Offset.Zero) }) { block() }
}

/** What [draw] draws at this size, with [pad] of room all round for what reaches beyond it, as one picture. */
/** What a still frame or picture was drawn into, and at what size. */
private class Baked { var at = Size.Unspecified; var pad = 0f; var behind: androidx.compose.ui.graphics.ImageBitmap? = null; var front: androidx.compose.ui.graphics.ImageBitmap? = null }

private fun DrawScope.baked(pad: Float, draw: DrawScope.() -> Unit): androidx.compose.ui.graphics.ImageBitmap {
    val image = androidx.compose.ui.graphics.ImageBitmap(kotlin.math.ceil(size.width + 2 * pad).toInt().coerceAtLeast(1), kotlin.math.ceil(size.height + 2 * pad).toInt().coerceAtLeast(1))
    val canvas = androidx.compose.ui.graphics.Canvas(image)
    canvas.translate(pad, pad)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(this, layoutDirection, canvas, size) { draw() }
    return image
}

private fun svg(d: String): Path = PathParser().parsePathString(d).toPath()

private val C = Offset(100f, 100f)
private fun stops(vararg s: Pair<Float, Color>) = s
private fun diag(r: Float, vararg s: Pair<Float, Color>) = Brush.linearGradient(*s, start = Offset(100 - r, 100 - r), end = Offset(100 + r, 100 + r))
private fun box(l: Float, t: Float, r: Float, b: Float, vararg s: Pair<Float, Color>) = Brush.linearGradient(*s, start = Offset(l, t), end = Offset(r, b))
/** A gem's light: brightest up and to the left, as the mockups' radial gradients with cx .35 cy .3. */
private fun gem(l: Float, t: Float, w: Float, h: Float, light: Color, mid: Color, dark: Color) =
    Brush.radialGradient(0f to light, .55f to mid, 1f to dark, center = Offset(l + .35f * w, t + .3f * h), radius = .72f * maxOf(w, h))

private fun DrawScope.ring(brush: Brush, w: Float, r: Float = 55f, alpha: Float = 1f) =
    drawCircle(brush, r, C, alpha, Stroke(w))

/** A soft light around a ring, in place of the mockups' blur filter (which old Androids can't draw). */
private fun DrawScope.ringGlow(color: Color, w: Float, strength: Float = 1f, r: Float = 55f) {
    drawCircle(color.copy(alpha = .10f * strength), r, C, style = Stroke(w + 12f))
    drawCircle(color.copy(alpha = .18f * strength), r, C, style = Stroke(w + 7f))
    drawCircle(color.copy(alpha = .30f * strength), r, C, style = Stroke(w + 3f))
}

private fun DrawScope.pathGlow(path: Path, color: Color, w: Float = 4f, strength: Float = 1f) {
    drawPath(path, color.copy(alpha = .14f * strength), style = Stroke(w * 2.2f, join = StrokeJoin.Round, cap = StrokeCap.Round))
    drawPath(path, color.copy(alpha = .26f * strength), style = Stroke(w, join = StrokeJoin.Round, cap = StrokeCap.Round))
}

private fun DrawScope.dotGlow(center: Offset, r: Float, color: Color, strength: Float = 1f) {
    drawCircle(Brush.radialGradient(0f to color.copy(alpha = .55f * strength), 1f to color.copy(alpha = 0f), center = center, radius = r), r, center)
}

/** The white shine that goes round a ring; still, it rests up and to the right. */
private fun DrawScope.sweep(t: Float?, period: Float, w: Float, alpha: Float, dash: Float = 24f, r: Float = 55f) {
    val start = if (t == null) -62f else phase(t, period) * 360f
    val arc = dash / (2f * PI.toFloat() * r) * 360f
    val tl = Offset(100 - r, 100 - r); val sz = Size(2 * r, 2 * r)
    drawArc(Color.White, start - arc * .6f, arc * 2.2f, false, tl, sz, alpha * .25f, Stroke(w))
    drawArc(Color.White, start, arc, false, tl, sz, alpha, Stroke(w))
}

private val STAR4 by lazy { svg("M0 -7 L1.8 -1.8 L7 0 L1.8 1.8 L0 7 L-1.8 1.8 L-7 0 L-1.8 -1.8 Z") }
private val STAR5 by lazy {
    Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) 1f else .45f
            val a = rad(-90f + i * 36f)
            if (i == 0) moveTo(r * cos(a), r * sin(a)) else lineTo(r * cos(a), r * sin(a))
        }
        close()
    }
}
private val HEART by lazy { svg("M0 .9 C-1.45 -.05 -1.15 -1.45 0 -.62 C1.15 -1.45 1.45 -.05 0 .9 Z") }

/** A four-pointed sparkle that twinkles (still: at its brightest). */
private fun DrawScope.twinkle(t: Float?, x: Float, y: Float, s: Float, color: Color, delay: Float = 0f, period: Float = 2f) {
    val e = swing(phase(t, period, delay, .5f))
    val k = s * (.4f + .6f * e)
    withTransform({ translate(x, y); scale(k, k, Offset.Zero) }) {
        drawPath(STAR4, color.copy(alpha = .25f), style = Stroke(3f))
        drawPath(STAR4, color, alpha = .15f + .85f * e)
    }
}

private fun DrawScope.diamondGem(top: Float, mid: Float, bottom: Float, half: Float, light: Color, midC: Color, dark: Color, edge: Color, edgeW: Float) {
    val p = Path().apply { moveTo(100f, top); lineTo(100f + half, mid); lineTo(100f, bottom); lineTo(100f - half, mid); close() }
    drawPath(p, gem(100f - half, top, 2 * half, bottom - top, light, midC, dark))
    drawPath(p, edge, style = Stroke(edgeW, join = StrokeJoin.Round))
    drawLine(Color.White.copy(alpha = .55f), Offset(100f - half * .45f, mid - (mid - top) * .35f), Offset(100f, top + (mid - top) * .25f), 1f, StrokeCap.Round)
}

private fun DrawScope.roundGem(cx: Float, cy: Float, r: Float, light: Color, mid: Color, dark: Color, edge: Color? = null, edgeW: Float = 1.5f) {
    drawCircle(gem(cx - r, cy - r, 2 * r, 2 * r, light, mid, dark), r, Offset(cx, cy))
    edge?.let { drawCircle(it, r, Offset(cx, cy), style = Stroke(edgeW)) }
    drawCircle(Color.White.copy(alpha = .7f), r * .28f, Offset(cx - r * .35f, cy - r * .38f))
}

private fun DrawScope.ruby(cx: Float, cy: Float, r: Float, edge: Color? = null) = roundGem(cx, cy, r, Color(0xFFFFD0D0), Color(0xFFE0263B), Color(0xFF6A0816), edge)
private fun DrawScope.sapphire(cx: Float, cy: Float, r: Float, edge: Color? = null) = roundGem(cx, cy, r, Color(0xFFE0F7FF), Color(0xFF2A8CFF), Color(0xFF0A2A7A), edge)

/** A conic ring cut into [n] equal pieces, coloured in turn (CSS's repeating-conic-gradient), starting at the top. */
private fun DrawScope.segments(colors: List<Color>, n: Int, w: Float, r: Float = 55f, turn: Float = 0f, fill: Float = 1f) {
    val step = 360f / n
    val tl = Offset(100 - r, 100 - r); val sz = Size(2 * r, 2 * r)
    for (i in 0 until n) drawArc(colors[i % colors.size], -90f + turn + i * step, step * fill + if (fill >= 1f) .4f else 0f, false, tl, sz, style = Stroke(w))
}

// ---------------------------------------------------------------------------------------------------------------
// Pieces of the epic frames

private class Metal(val stops: Array<out Pair<Float, Color>>, val edge: Color, val stem: Color)

private val GOLD = Metal(stops(0f to Color(0xFFFFF4C2), .35f to Color(0xFFF2C44D), .7f to Color(0xFFB07A1C), 1f to Color(0xFFFFE08A)), Color(0xFF8A5A10), Color(0xFFB07A1C))
private val PLAT_LEAF = Metal(stops(0f to Color(0xFFE9FFF8), .35f to Color(0xFF8FE0CC), .7f to Color(0xFF3E8F80), 1f to Color(0xFFC8FFF0)), Color(0xFF2E6E62), Color(0xFF3E8F80))
private val PLAT_CROWN = Metal(stops(0f to Color(0xFFF2FFFB), .35f to Color(0xFFA8E8D8), .7f to Color(0xFF4E9C8C), 1f to Color(0xFFD8FFF4)), Color(0xFF2E6E62), Color(0xFF3E8F80))
private val ICE_CROWN = Metal(stops(0f to Color(0xFFFFFFFF), .35f to Color(0xFFC6ECFF), .7f to Color(0xFF6FA8E0), 1f to Color(0xFFEAF8FF)), Color(0xFF3A6EA8), Color(0xFF6FA8E0))

private val GOLD_RING = stops(0f to Color(0xFFFFF4C2), .35f to Color(0xFFF2C44D), .7f to Color(0xFFB07A1C), 1f to Color(0xFFFFE08A))
private val BRONZE_RING = stops(0f to Color(0xFFF3C08A), .5f to Color(0xFF9A5B2A), 1f to Color(0xFFE3A86C))
private val SILVER_RING = stops(0f to Color(0xFFFFFFFF), .5f to Color(0xFF8E97A4), 1f to Color(0xFFE3E8EE))
private val PLAT_RING = stops(0f to Color(0xFFE9FFF8), .5f to Color(0xFF5FB8A6), 1f to Color(0xFFD2FFF3))
private val ICE_RING = stops(0f to Color(0xFFF2FDFF), .4f to Color(0xFF6FD3FF), .75f to Color(0xFF2A7FD8), 1f to Color(0xFFE8FBFF))
private val FIRE_RING = stops(0f to Color(0xFFFFE08A), .4f to Color(0xFFFF7A2B), .75f to Color(0xFFC8102E), 1f to Color(0xFFFFB14A))
private val NEON = stops(0f to Color(0xFF34F5FF), .5f to Color(0xFFB14CFF), 1f to Color(0xFFFF3DA5))
private val COSMIC = stops(0f to Color(0xFF8EC5FF), .4f to Color(0xFF9C7BFF), .7f to Color(0xFFFF7AD9), 1f to Color(0xFF5B3BD8))
private val SAKURA_RING = stops(0f to Color(0xFFFFE3EE), .5f to Color(0xFFFF8FB1), 1f to Color(0xFFFFD1E1))
private val VOID_RING = stops(0f to Color(0xFFE9D6FF), .3f to Color(0xFF8A4CFF), .7f to Color(0xFF2A0F45), 1f to Color(0xFFB14CFF))

private val WING by lazy {
    listOf(
        "M66 80 C54 48 40 26 22 8 C24 38 36 62 60 94 Z",
        "M63 90 C42 60 20 42 -4 32 C8 58 28 80 58 104 Z",
        "M61 102 C36 84 12 76 -12 76 C8 96 32 110 60 116 Z",
        "M62 114 C40 112 18 118 0 130 C22 136 44 132 64 124 Z",
    ).map(::svg)
}
private val WING_VEINS by lazy { listOf(svg("M54 92 C40 74 30 62 14 52"), svg("M54 106 C36 96 20 92 2 90")) }

/** The two wings, flapping about their roots (1.8 s); [gray] for Silver's small ones. */
private fun DrawScope.wings(t: Float?, gray: Boolean = false) {
    val a = if (t == null) 2f else -6f + 16f * swing(phase(t, 1.8f))
    val fill = if (gray) Brush.horizontalGradient(0f to Color.White, 1f to Color(0xFFE4E7EC), startX = -12f, endX = 66f)
    else Brush.horizontalGradient(0f to Color.White, 1f to Color(0xFFFFF1CC), startX = -12f, endX = 66f)
    val edge = if (gray) Color(0xFF9AA2AD) else Color(0xFFD9A93A)
    val vein = if (gray) Color(0xFFC3C9D1) else Color(0xFFE8C66A)
    for (side in 0..1) withTransform({
        if (side == 1) scale(-1f, 1f, C)
        rotate(a, Offset(64f, 100f))
    }) {
        for (p in WING.asReversed()) {
            drawPath(p, fill)
            drawPath(p, edge, style = Stroke(1.2f, join = StrokeJoin.Round))
        }
        for (v in WING_VEINS) drawPath(v, vein, style = Stroke(.8f))
    }
}

private val LAUREL_STEM by lazy { svg("M100 172 A72 72 0 0 1 44.8 53.7") }
private val LAUREL_LEAVES = listOf(
    floatArrayOf(18f, 11f, 4.4f, -32f), floatArrayOf(34f, 11f, 4.4f, -32f), floatArrayOf(50f, 11f, 4.4f, -32f), floatArrayOf(66f, 11f, 4.4f, -32f),
    floatArrayOf(82f, 11f, 4.4f, -32f), floatArrayOf(98f, 11f, 4.4f, -32f), floatArrayOf(114f, 10f, 4f, -32f), floatArrayOf(128f, 8.5f, 3.6f, -32f),
    floatArrayOf(26f, 9f, 3.6f, 28f), floatArrayOf(58f, 9f, 3.6f, 28f), floatArrayOf(90f, 9f, 3.6f, 28f),
)

private fun DrawScope.laurel(m: Metal) {
    for (side in 0..1) withTransform({ if (side == 1) scale(-1f, 1f, C) }) {
        drawPath(LAUREL_STEM, m.stem, style = Stroke(2.4f, cap = StrokeCap.Round))
        for (l in LAUREL_LEAVES) withTransform({ rotate(l[0], C); rotate(l[3], Offset(100f, 172f)) }) {
            val rx = l[1]; val ry = l[2]
            val tl = Offset(100f - rx, 172f - ry); val sz = Size(2 * rx, 2 * ry)
            drawOval(box(tl.x, tl.y, tl.x + sz.width, tl.y + sz.height, *m.stops), tl, sz)
            drawOval(m.edge, tl, sz, style = Stroke(.6f))
            drawLine(m.edge.copy(alpha = .5f), Offset(100f - rx * .7f, 172f), Offset(100f + rx * .7f, 172f), .5f)
        }
    }
}

private val CROWN by lazy { svg("M74 44 L78 16 L89 30 L100 6 L111 30 L122 16 L126 44 Z") }

/** The crown above the picture, bobbing (2.6 s); [tint] swaps its gold, its jewels stay. */
private fun DrawScope.crown(t: Float?, m: Metal = GOLD, period: Float = 2.6f) {
    val dy = if (t == null) 0f else -5f * swing(phase(t, period))
    translate(0f, dy) {
        val fill = box(74f, 6f, 126f, 47f, *m.stops)
        drawPath(CROWN, Color(0xFFFFE08A).copy(alpha = .18f), style = Stroke(6f, join = StrokeJoin.Round))
        drawPath(CROWN, fill)
        drawPath(CROWN, m.edge, style = Stroke(1.2f, join = StrokeJoin.Round))
        drawRoundRect(fill, Offset(73f, 38f), Size(54f, 9f), CornerRadius(2.5f))
        drawRoundRect(m.edge, Offset(73f, 38f), Size(54f, 9f), CornerRadius(2.5f), style = Stroke(1f))
        ruby(100f, 42.5f, 4f)
        sapphire(86f, 42.5f, 2.8f); sapphire(114f, 42.5f, 2.8f)
        drawCircle(Color(0xFFFFF4C2), 3f, Offset(78f, 15f)); drawCircle(Color(0xFFFFF4C2), 3.6f, Offset(100f, 5f)); drawCircle(Color(0xFFFFF4C2), 3f, Offset(122f, 15f))
    }
}

private val FLAME_A by lazy { svg("M100 18 C96 28 90 34 93 45 C95 50 105 50 107 45 C110 34 104 28 100 18 Z") }
private val FLAME_B by lazy { svg("M100 8 C94 22 86 30 90 44 C92 50 108 50 110 44 C114 30 106 22 100 8 Z") }
private val FLAME_C by lazy { svg("M100 2 C93 18 84 28 89 44 C92 51 108 51 111 44 C116 28 107 18 100 2 Z") }
private val FLAME_D by lazy { svg("M100 14 C95 26 88 33 92 45 C94 50 106 50 108 45 C112 33 105 26 100 14 Z") }
private val FLAME_E by lazy { svg("M100 -6 C92 12 82 26 88 44 C91 52 109 52 112 44 C118 26 108 12 100 -6 Z") }
private val FLAMES by lazy {
    listOf(-100f to FLAME_A, -80f to FLAME_B, -60f to FLAME_A, -40f to FLAME_C, -20f to FLAME_D, 0f to FLAME_E,
        20f to FLAME_D, 40f to FLAME_C, 60f to FLAME_A, 80f to FLAME_B, 100f to FLAME_A)
}
private val FLAME_TIPS = floatArrayOf(18f, 8f, 18f, 2f, 14f, -6f, 14f, 2f, 18f, 8f, 18f)

private fun DrawScope.heat(t: Float?, color: Color, r: Float, inner: Float = .5f, alpha: Float = .45f) {
    val k = if (t == null) 1f else .55f + .45f * swing(phase(t, 2f))
    drawCircle(Brush.radialGradient(0f to color.copy(alpha = alpha), inner to color.copy(alpha = alpha), 1f to color.copy(alpha = 0f), center = C, radius = r), r, C, alpha = k)
}

/** Eleven flames round the top, each flickering (0.8 s) about its foot. */
private fun DrawScope.flames(t: Float?) {
    FLAMES.forEachIndexed { i, (a, p) ->
        val n = i + 1
        val delay = if (n % 3 == 0) .5f else if (n % 2 == 0) .25f else 0f
        val ph = phase(t, .8f, delay, .25f)
        val sx = kf(ph, 1f, .86f, 1.06f, .92f, 1f); val sy = kf(ph, 1f, 1.16f, .88f, 1.08f, 1f)
        withTransform({ rotate(a, C); scale(sx, sy, Offset(100f, 50f)) }) {
            val tip = FLAME_TIPS[i]
            drawPath(p, Color(0xFFFF6A00), alpha = .22f, style = Stroke(5f, join = StrokeJoin.Round))
            drawPath(p, Brush.verticalGradient(0f to Color(0xFFFFF6B0), .35f to Color(0xFFFFB14A), .75f to Color(0xFFFF4D2E), 1f to Color(0xFFB0102A).copy(alpha = 0f), startY = 51f, endY = tip))
        }
    }
}

private val SHARD_BIG by lazy { svg("M100 0 L108 40 L100 48 L92 40 Z") }
private val SHARD_14 by lazy { svg("M100 14 L105 42 L100 48 L95 42 Z") }
private val SHARD_6 by lazy { svg("M100 6 L107 40 L100 48 L93 40 Z") }
private val SHARD_22 by lazy { svg("M100 22 L104 42 L100 48 L96 42 Z") }
private val SHARD_16 by lazy { svg("M100 16 L106 42 L100 48 L94 42 Z") }
private val SHARD_24 by lazy { svg("M100 24 L104 42 L100 48 L96 42 Z") }
private val SHARDS by lazy {
    listOf(0f to SHARD_BIG, -22f to SHARD_14, 22f to SHARD_14, -48f to SHARD_6, 48f to SHARD_6, -75f to SHARD_22, 75f to SHARD_22,
        -140f to SHARD_16, 140f to SHARD_16, 180f to SHARD_24)
}

/** Ice shards round the picture, turning slowly backwards (40 s). */
private fun DrawScope.shards(t: Float?) {
    val turn = if (t == null) 0f else -360f * phase(t, 40f)
    val ice = Brush.verticalGradient(0f to Color.White, .5f to Color(0xFFA8EEFF).copy(alpha = .9f), 1f to Color(0xFF3CA6E8).copy(alpha = .55f), startY = 0f, endY = 48f)
    rotate(turn, C) {
        for ((a, p) in SHARDS) rotate(a, C) {
            drawPath(p, Color(0xFFA8EEFF), alpha = .28f, style = Stroke(4f, join = StrokeJoin.Round))
            drawPath(p, ice)
            drawPath(p, Color(0xFFE8FBFF), style = Stroke(.8f, join = StrokeJoin.Round))
        }
    }
}

private val RIBBON_L by lazy { svg("M56 164 H34 L43 174 L34 184 H56 Z") }
private val RIBBON_R by lazy { svg("M144 164 H166 L157 174 L166 184 H144 Z") }
private val RIBBON by lazy { svg("M50 158 Q100 150 150 158 V180 Q100 172 50 180 Z") }

/** The red ribbon under Mythic and Legend: stars on it, no words. */
private fun DrawScope.ribbon(t: Float?) {
    drawPath(RIBBON_L, Color(0xFF8A0F22)); drawPath(RIBBON_L, Color(0xFFE8B33C), style = Stroke(1f))
    drawPath(RIBBON_R, Color(0xFF8A0F22)); drawPath(RIBBON_R, Color(0xFFE8B33C), style = Stroke(1f))
    drawPath(RIBBON, Brush.verticalGradient(0f to Color(0xFFE0203E), 1f to Color(0xFFA00C24), startY = 152f, endY = 180f))
    drawPath(RIBBON, Color(0xFFF2C44D), style = Stroke(1.4f))
    for ((i, x) in floatArrayOf(72f, 86f, 100f, 114f, 128f).withIndex()) {
        val y = 166.5f - 3.6f * (1f - ((x - 100f) / 50f).let { it * it })
        val big = i == 2
        val glow = if (t == null) 1f else .7f + .3f * swing(phase(t, 2f, i * .3f, .5f))
        withTransform({ translate(x, y); scale(if (big) 4.6f else 3.2f, if (big) 4.6f else 3.2f, Offset.Zero) }) {
            drawPath(STAR5, Color(0xFFFFF4C2), alpha = glow)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// The frames

private class Art(val reach: Float, val moves: Boolean = true, val behind: (DrawScope.(Float?) -> Unit)? = null, val front: (DrawScope.(Float?) -> Unit)? = null, val compact: Art? = null) {
    fun at(size: Dp): Art = if (compact != null && size < COMPACT_BELOW) compact else this
}

private val ARTS: Map<String, Art> by lazy {
    mapOf(
        // Ranks: one frame that gains pieces as the hours climb.
        "bronze" to Art(.1f, moves = false, front = {
            ring(diag(55f, *BRONZE_RING), 7f)
            drawCircle(Color(0xFF5A3214), 51.6f, C, style = Stroke(.8f), alpha = .6f)
            diamondGem(148f, 156f, 164f, 6f, Color(0xFFFFE2C0), Color(0xFFE3A86C), Color(0xFF8F5A2C), Color(0xFF7A4A22), .8f)
        }),
        "silver" to Art(.2f, behind = { t -> withTransform({ scale(.6f, .6f, C) }) { wings(t, gray = true) } }, front = { t ->
            ring(diag(55f, *SILVER_RING), 7f)
            sweep(t, 3.6f, 7f, .55f)
            diamondGem(146f, 156f, 166f, 8f, Color(0xFFE0F7FF), Color(0xFF2A8CFF), Color(0xFF0A2A7A), Color(0xFFE3E8EE), 1f)
        }),
        "gold" to Art(.34f, behind = { t ->
            heat(t, Color(0xFFFFC850), 78f, .62f, .3f)
            laurel(GOLD)
        }, front = { t ->
            ring(diag(55f, *GOLD_RING), 8f)
            sweep(t, 3.2f, 8f, .6f)
            ruby(100f, 45f, 6f, Color(0xFFF2C44D))
        }),
        "platinum" to Art(.5f, behind = { laurel(PLAT_LEAF) }, front = { t ->
            ring(diag(55f, *PLAT_RING), 8f)
            sweep(t, 3.2f, 8f, 1f)
            crown(t, PLAT_CROWN)
        }),
        "diamond" to Art(.5f, behind = { t -> shards(t) }, front = { t ->
            ringGlow(Color(0xFF6FD3FF), 8f)
            ring(diag(55f, *ICE_RING), 8f)
            sweep(t, 3.2f, 8f, 1f, 20f)
            crown(t, ICE_CROWN)
            diamondGem(146f, 158f, 172f, 10f, Color(0xFFE0F7FF), Color(0xFF2A8CFF), Color(0xFF0A2A7A), Color(0xFFE8FBFF), 1.4f)
        }),
        "mythic" to Art(.62f, behind = { t ->
            heat(t, Color(0xFFFF6A00), 95f)
            flames(t)
            wings(t)
        }, front = { t ->
            ringGlow(Color(0xFFFFD06B), 9f)
            ring(diag(55f, *GOLD_RING), 9f)
            sweep(t, 3.2f, 9f, 1f, 22f)
            ribbon(t)
        }),
        "legend" to Art(.5f, behind = { laurel(GOLD) }, front = { t ->
            ring(diag(55f, *GOLD_RING), 9f)
            drawCircle(Color(0xFF6A4208), 55f, C, style = Stroke(1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 5f))))
            sweep(t, 3.2f, 9f, .7f, 22f)
            ruby(45f, 100f, 6f, Color(0xFFF2C44D)); ruby(155f, 100f, 6f, Color(0xFFF2C44D))
            crown(t)
            ribbon(t)
        }),

        // Showpieces.
        "seraph" to Art(.62f, behind = { t ->
            drawCircle(Brush.radialGradient(0f to Color(0x73FFE9A8), .5f to Color(0x73FFE9A8), 1f to Color(0x00FFE9A8), center = C, radius = 92f), 92f, C)
            wings(t)
        }, front = { t ->
            ring(diag(55f, *GOLD_RING), 7f)
            sweep(t, 3.2f, 7f, .8f, 26f)
            drawCircle(Color(0xFFFFF4C2), 50.5f, C, style = Stroke(1f))
            val dy = if (t == null) 0f else -5f * swing(phase(t, 2.6f))
            translate(0f, dy) {
                val halo = Rect(70f, 16.5f, 130f, 31.5f)
                drawOval(Color(0xFFFFE08A), halo.topLeft - Offset(4f, 4f), Size(halo.width + 8f, halo.height + 8f), .12f, Stroke(10f))
                drawOval(Color(0xFFFFE08A), halo.topLeft - Offset(1f, 1f), Size(halo.width + 2f, halo.height + 2f), .3f, Stroke(7f))
                drawOval(Color(0xFFFFE08A), halo.topLeft, halo.size, style = Stroke(4f))
                drawOval(Color(0xFFFFFBE6), halo.topLeft, halo.size, style = Stroke(1.2f))
            }
            diamondGem(146f, 158f, 172f, 10f, Color(0xFFE0F7FF), Color(0xFF2A8CFF), Color(0xFF0A2A7A), Color(0xFFF2C44D), 1.6f)
            twinkle(t, 28f, 160f, 1f, Color(0xFFFFF4C2))
            twinkle(t, 172f, 168f, .7f, Color(0xFFFFF4C2), .9f)
        }),
        "phoenix" to Art(.56f, behind = { t ->
            heat(t, Color(0xFFFF6A00), 95f)
            flames(t)
            val tail = box(38f, 146f, 162f, 198f, *FIRE_RING)
            for (p in PHOENIX_TAIL) { drawPath(p, Color(0xFFFF6A00), alpha = .25f, style = Stroke(4f, join = StrokeJoin.Round)); drawPath(p, tail); drawPath(p, Color(0xFFFFB14A), style = Stroke(.8f)) }
        }, front = { t ->
            ringGlow(Color(0xFFFF7A2B), 7f)
            ring(diag(55f, *FIRE_RING), 7f)
            embers(t)
        }),
        "frostbound" to Art(.5f, behind = { t -> shards(t) }, front = { t ->
            ring(diag(55f, *ICE_RING), 7f)
            sweep(t, 2.6f, 7f, 1f, 20f)
            twinkle(t, 40f, 52f, 1f, Color.White)
            twinkle(t, 160f, 140f, .8f, Color.White, .6f)
            twinkle(t, 150f, 44f, .6f, Color(0xFFBFF3FF), 1.2f)
        }),
        "overclock" to Art(.34f, behind = { t ->
            val a = if (t == null) 0f else 360f * phase(t, 18f)
            rotate(a, C) {
                pathGlow(HEX_BIG, Color(0xFFB14CFF), 6f)
                drawPath(HEX_BIG, diag(72f, *NEON), style = Stroke(2.5f, join = StrokeJoin.Round))
            }
            val b = if (t == null) 0f else -360f * phase(t, 26f)
            rotate(b, C) { drawPath(HEX_SMALL, Color(0xFF34F5FF), alpha = .7f, style = Stroke(1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f)))) }
            drawPath(BRACKETS, Color(0xFF34F5FF), alpha = .18f, style = Stroke(6f))
            drawPath(BRACKETS, Color(0xFF34F5FF), alpha = .8f, style = Stroke(2.4f))
        }, front = { t ->
            ring(SOLID_NIGHT, 8f)
            val a = if (t == null) 0f else 360f * phase(t, 5f)
            rotate(a, C) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(62f, 24f))
                drawCircle(Color(0xFFB14CFF), 55f, C, .3f, Stroke(9f, cap = StrokeCap.Round, pathEffect = dash))
                drawCircle(diag(55f, *NEON), 55f, C, style = Stroke(5f, cap = StrokeCap.Round, pathEffect = dash))
            }
            val z1 = if (t == null) 1f else zap(phase(t, 2.4f))
            val z2 = if (t == null) 1f else zap(phase(t, 2.4f, 1.2f))
            if (z1 > 0f) { pathGlow(ZAP1, Color(0xFF34F5FF), 6f, z1); drawPath(ZAP1, Color(0xFFE6FDFF), alpha = z1, style = Stroke(2.4f, join = StrokeJoin.Round, cap = StrokeCap.Round)) }
            if (z2 > 0f) { pathGlow(ZAP2, Color(0xFFFF3DA5), 6f, z2); drawPath(ZAP2, Color(0xFFFFB8E0), alpha = z2, style = Stroke(2.2f, join = StrokeJoin.Round, cap = StrokeCap.Round)) }
        }),
        "stargazer" to Art(.48f, behind = { t ->
            drawCircle(Brush.radialGradient(0f to Color(0x8C9C7BFF), .45f to Color(0x8C9C7BFF), .75f to Color(0x2EFF7AD9), 1f to Color(0x00000000), center = C, radius = 98f), 98f, C)
            rotate(-20f, C) { drawOval(Color.White, Offset(16f, 70f), Size(168f, 60f), .22f, Stroke(1f)) }
            twinkle(t, 26f, 40f, .6f, Color.White)
            twinkle(t, 176f, 120f, .5f, Color.White, .5f)
            twinkle(t, 150f, 24f, .7f, Color(0xFFFFD6F5), 1.1f)
            twinkle(t, 30f, 168f, .5f, Color.White, 1.6f)
        }, front = { t ->
            ringGlow(Color(0xFF9C7BFF), 6f)
            ring(diag(55f, *COSMIC), 6f)
            dotGlow(Offset(56f, 56f), 20f, Color(0xFFFFF6D8), .8f)
            drawPath(MOON_CRESCENT, Color(0xFFFFF6D8))
            planet(t, 0f, 6f, Color(0xFFE0F7FF), Color(0xFF2A8CFF), Color(0xFF0A2A7A))
            planet(t, 3.5f, 4f, Color(0xFFFFE3C2), Color(0xFFFF9A4A), Color(0xFFFF7A2B))
        }),
        "sakura" to Art(.46f, behind = {
            val bark = Color(0xFF6B3A2A)
            drawPath(BRANCH_MAIN, bark, style = Stroke(4.5f, cap = StrokeCap.Round))
            drawPath(BRANCH_TWIGS, bark, style = Stroke(2.6f, cap = StrokeCap.Round))
            drawPath(BRANCH_RIGHT, bark, style = Stroke(3.4f, cap = StrokeCap.Round))
            blossom(40f, 62f, 1.2f); blossom(76f, 26f, 1f); blossom(14f, 92f, .9f); blossom(30f, 134f, 1.1f)
            blossom(22f, 42f, .7f); blossom(176f, 120f, 1f); blossom(170f, 160f, 1.2f)
        }, front = { t ->
            ring(diag(55f, *SAKURA_RING), 6f)
            petal(t, 130f, 0f, 3.4f, 5f, Color(0xFFFFC2D6), 0f, .32f)
            petal(t, 160f, 10f, 3f, 4.6f, Color(0xFFFFB0C8), 1.5f, .12f)
            petal(t, 110f, 4f, 3.2f, 4.8f, Color(0xFFFFD6E4), 3f, .6f)
            petal(t, 186f, 30f, 2.8f, 4.2f, Color(0xFFFFC2D6), 2.2f, .45f)
        }),
        "abyss" to Art(.56f, behind = { t ->
            heat(t, Color(0xFFB14CFF), 96f, .5f, .5f)
            val horn = Brush.verticalGradient(0f to Color(0xFFF0E2FF), .4f to Color(0xFF6A2FD0), 1f to Color(0xFF1A0B2E), startY = -6f, endY = 58f)
            for (p in HORNS) { drawPath(p, Color(0xFFB14CFF), alpha = .25f, style = Stroke(4f)); drawPath(p, horn); drawPath(p, Color(0xFFB14CFF), style = Stroke(1f)) }
            runes(t)
        }, front = { t ->
            ringGlow(Color(0xFFB14CFF), 8f)
            ring(diag(55f, *VOID_RING), 8f)
            val k = if (t == null) 1f else .55f + .45f * swing(phase(t, 2f))
            dotGlow(Offset(100f, 158f), 16f, Color(0xFFB14CFF), k)
            diamondGem(146f, 156f, 170f, 8f, Color(0xFFF3E6FF), Color(0xFF9C4CFF), Color(0xFF3A0F6A), Color(0xFFE9D6FF), 1.2f)
        }),

        // Listening.
        "vinyl" to Art(.24f, behind = { ringGlow(Color(0xFFE8503A), 12f, .35f, 57f) }, front = { t ->
            // The picture is the record's label; the record round it turns once in 1.8 s, as one at 33 does.
            drawCircle(Color(0xFF101116), 57.5f, C, style = Stroke(15f))
            for (r in floatArrayOf(54.5f, 56.7f, 58.9f, 61.1f)) drawCircle(Color(0xFF34363F), r, C, style = Stroke(.7f))
            drawCircle(Color(0xFF454853), 64.6f, C, style = Stroke(1f))
            rotate(if (t == null) 0f else 360f * phase(t, 1.8f), C) {
                for (a in floatArrayOf(-62f, 118f)) { drawArc(Color.White, a, 44f, false, Offset(42.5f, 42.5f), Size(115f, 115f), .10f, Stroke(13f)); drawArc(Color.White, a + 14f, 16f, false, Offset(42.5f, 42.5f), Size(115f, 115f), .20f, Stroke(13f)) }
            }
            drawCircle(diag(51f, 0f to Color(0xFFFF8A5C), .5f to Color(0xFFE8503A), 1f to Color(0xFFB02A2A)), 51f, C, style = Stroke(3f))
            tonearm(t)
        }),
        "headphones" to Art(.3f, behind = { ringGlow(Color(0xFF8E7BFF), 5f, .6f) }, front = { t ->
            ring(diag(55f, 0f to Color(0xFFB9ADFF), .5f to Color(0xFF5A45D6), 1f to Color(0xFFFF8FD0)), 5f)
            // The band over the head, a cup at each ear, beating a little.
            drawArc(Color(0xFF1B1730), 188f, 164f, false, Offset(35f, 35f), Size(130f, 130f), style = Stroke(9f, cap = StrokeCap.Round))
            drawArc(diag(65f, 0f to Color(0xFFD9D2FF), .5f to Color(0xFF8E7BFF), 1f to Color(0xFF5A45D6)), 188f, 164f, false, Offset(35f, 35f), Size(130f, 130f), style = Stroke(6f, cap = StrokeCap.Round))
            drawArc(Color.White, 232f, 40f, false, Offset(34f, 34f), Size(132f, 132f), .45f, Stroke(1.4f, cap = StrokeCap.Round))
            val beat = if (t == null) 1f else kf(phase(t, 1.2f), 1f, 1.08f, 1f, 1.05f, 1f, 1f)
            for (side in 0..1) withTransform({ if (side == 1) scale(-1f, 1f, C); scale(beat, beat, Offset(38f, 104f)) }) {
                drawRoundRect(Color(0xFF1B1730), Offset(40f, 86f), Size(10f, 36f), CornerRadius(5f))
                drawRoundRect(box(26f, 84f, 44f, 124f, 0f to Color(0xFFD9D2FF), .4f to Color(0xFF8E7BFF), 1f to Color(0xFF4632B8)), Offset(27f, 84f), Size(16f, 40f), CornerRadius(8f))
                drawRoundRect(Color(0xFFFF8FD0), Offset(31f, 94f), Size(4f, 20f), CornerRadius(2f))
            }
            floatNote(t, 30f, 66f, 0f, Color(0xFFFFC2E6)); floatNote(t, 170f, 70f, 1.5f, Color(0xFFD9D2FF))
        }),
        "equaliser" to Art(.3f, behind = { t ->
            val n = 48
            for (i in 0 until n) {
                // Each bar by waves of its own: the bass at the bottom moves most.
                val low = (1f - cos(rad(i * 360f / n))) / 2f
                val k = if (t == null) .35f + .65f * swing(i * 5f / n) else swing(phase(t, 1.1f + (i % 5) * .22f, (i * 7 % 11) * .13f)) * .7f + .3f * swing(phase(t, .7f, (i % 3) * .2f))
                val len = 4f + (9f + 7f * low) * k; val c = EQ_COLOURS[i * EQ_COLOURS.size / n]
                rotate(i * 360f / n, C) {
                    drawLine(c.copy(alpha = .25f), Offset(100f, 40f), Offset(100f, 40f - len), 7f, StrokeCap.Round)
                    drawLine(c, Offset(100f, 40f), Offset(100f, 40f - len), 3.6f, StrokeCap.Round)
                }
            }
        }, front = {
            drawCircle(Color(0xFF0E1417), 55f, C, style = Stroke(8f))
            drawCircle(Brush.sweepGradient(0f to Color(0xFFFFC94A), .25f to Color(0xFFFF5C7A), .5f to Color(0xFF34C8FF), .75f to Color(0xFF2FE0A2), 1f to Color(0xFFFFC94A), center = C), 53f, C, style = Stroke(2.6f))
        }),
        "goldrecord" to Art(.38f, behind = { ringGlow(Color(0xFFF2C44D), 13f, .8f, 58f); laurel(GOLD) }, front = { t ->
            drawCircle(diag(66f, *GOLD_RING), 58f, C, style = Stroke(16f))
            for (r in floatArrayOf(54.5f, 57f, 59.5f, 62f)) drawCircle(Color(0xFF8A5A10), r, C, alpha = .55f, style = Stroke(.7f))
            drawCircle(Color(0xFFFFF4C2), 65.6f, C, style = Stroke(1.2f)); drawCircle(Color(0xFF6E430A), 50.8f, C, style = Stroke(1.6f))
            rotate(if (t == null) 0f else 360f * phase(t, 3.6f), C) {
                for (a in floatArrayOf(-62f, 118f)) { drawArc(Color.White, a, 40f, false, Offset(42f, 42f), Size(116f, 116f), .22f, Stroke(14f)); drawArc(Color.White, a + 13f, 13f, false, Offset(42f, 42f), Size(116f, 116f), .40f, Stroke(14f)) }
            }
            // Its plaque, a note on it.
            drawCircle(Color(0xFFF2C44D), 17f, Offset(100f, 160f), .25f)
            drawCircle(Color(0xFF2A1A06), 12f, Offset(100f, 160f)); drawCircle(diag(66f, *GOLD_RING), 12f, Offset(100f, 160f), style = Stroke(2.4f))
            note(97.2f, 165.6f, .78f, Color(0xFFFFE08A))
            twinkle(t, 40f, 50f, .9f, Color(0xFFFFF4C2)); twinkle(t, 160f, 56f, .7f, Color.White, .7f); twinkle(t, 146f, 146f, .5f, Color(0xFFFFF4C2), 1.3f)
        }),

        // Seasons.
        "lunar" to Art(.25f, behind = {
            ringGlow(Color(0xFFE8B33C), 8f, .9f)
        }, front = { t ->
            segments(listOf(Color(0xFFC8102E)), 1, 8f)
            segments(listOf(Color(0xFFE8B33C)), 24, 8f, turn = 12f, fill = .2f)
            drawCircle(Color(0xFFE8B33C), 59.5f, C, style = Stroke(1.8f))
            drawCircle(Color(0xFFE8B33C), 50.8f, C, style = Stroke(.8f), alpha = .8f)
            blossomRound(52f, 56f, 6f); blossomRound(64.5f, 44.5f, 4.5f)
            val a = if (t == null) 0f else kf(phase(t, 2.2f), -9f, 9f, -9f)
            rotate(a, Offset(100f, 138f)) { lantern() }
        }),
        "raya" to Art(.25f, front = { t ->
            segments(listOf(Color(0xFF0E6B3E), Color(0xFF1E9A5B)), 24, 8f)
            segments(listOf(Color(0xFFE8C55A).copy(alpha = .6f)), 24, 5f, turn = 6f, fill = .2f)
            drawCircle(Color(0xFFE8C55A), 59.5f, C, style = Stroke(1.8f))
            val glow = if (t == null) 1f else .6f + .4f * swing(phase(t, 3f))
            dotGlow(Offset(152f, 45f), 28f, Color(0xFFFFE28C), glow)
            drawPath(RAYA_CRESCENT, Color(0xFFFFE28C))
            twinkle(t, 50.5f, 58.5f, .75f, Color(0xFFFFE28C), 0f, 1.8f)
            twinkle(t, 170f, 78f, .45f, Color(0xFFFFE28C), .7f, 1.8f)
        }),
        "deepavali" to Art(.16f, front = { t ->
            drawCircle(Brush.radialGradient(0f to Color(0xFF5B1A7A), .86f to Color(0xFF5B1A7A), 1f to Color(0xFFB0307A), center = C, radius = 59f), 55f, C, style = Stroke(8f))
            drawCircle(Color(0xFFFFB14A), 59.5f, C, style = Stroke(1.8f))
            val delays = floatArrayOf(0f, .2f, .45f, .1f, .6f, .3f)
            for (i in 0 until 6) withTransform({ rotate(i * 60f, C); scale(1.35f, 1.35f, Offset(100f, 50f)) }) { diya(t, delays[i]) }
        }),
        "christmas" to Art(.16f, front = { t ->
            segments(listOf(Color(0xFFE23B3B), Color(0xFFF7F2EA), Color(0xFF1F8A4C), Color(0xFFF7F2EA)), 36, 8f)
            drawCircle(Color.White, 59.2f, C, style = Stroke(1f), alpha = .6f)
            snow(t)
            holly()
        }),
        "moon" to Art(.3f, front = { t ->
            ring(Brush.linearGradient(0f to Color(0xFF1B2A6B), 1f to Color(0xFF0B1238), start = Offset(80f, 45f), end = Offset(120f, 155f)), 8f)
            drawCircle(Color(0xFFFFB14A), 59.5f, C, style = Stroke(1.8f))
            val g = if (t == null) 1f else swing(phase(t, 3f))
            dotGlow(Offset(152f, 48f), 26f + 9f * g, Color(0xFFFFE28C), .55f + .45f * g)
            drawCircle(Brush.radialGradient(0f to Color(0xFFFFF8D8), .7f to Color(0xFFFFD978), 1f to Color(0xFFFFD978), center = Offset(147.7f, 42.6f), radius = 20f), 18f, Offset(152f, 48f))
            drawCircle(Color(0xFFE8B850), 3f, Offset(158f, 52f), alpha = .35f); drawCircle(Color(0xFFE8B850), 2f, Offset(146f, 54f), alpha = .3f)
            miniLantern(t, 49f, 113f, 7f, 9f, 0f)
            miniLantern(t, 61.5f, 137f, 5.5f, 7f, .7f)
        }),
        "songkran" to Art(.3f, behind = { t ->
            ripple(t, 0f); ripple(t, 1.1f)
        }, front = { t ->
            drawCircle(Brush.sweepGradient(0f to Color(0xFF3CC6E8), .25f to Color(0xFF9BEBFF), .5f to Color(0xFF2C8FD8), .75f to Color(0xFF9BEBFF), 1f to Color(0xFF3CC6E8), center = C), 55f, C, style = Stroke(8f))
            drawCircle(Color.White, 58.6f, C, style = Stroke(.8f), alpha = .5f)
            drop(t, 151f, 59f, 1f, 0f); drop(t, 46f, 79.5f, .78f, .8f)
        }),

        // Things you do.
        "host" to Art(.3f, behind = { ringGlow(Color(0xFFC7F24A), 8f, .8f) }, front = { t ->
            drawCircle(Brush.sweepGradient(0f to Color(0xFFC7F24A), .25f to Color(0xFF7FD13A), .5f to Color(0xFFC7F24A), .75f to Color(0xFFE9FF9C), 1f to Color(0xFFC7F24A), center = C), 55f, C, style = Stroke(8f))
            val p = phase(t, 2.4f, still = .5f)
            val a = if (t == null) 0f else -7f + 14f * swing(p)
            val dy = if (t == null) -2f else -5f * swing(p)
            withTransform({ translate(0f, dy); rotate(a, Offset(100f, 39f)); scale(1.2f, 1.2f, Offset(100f, 50f)) }) {
                drawPath(HOST_CROWN, Color(0xFFFFD25A), alpha = .35f, style = Stroke(5f, join = StrokeJoin.Round))
                drawPath(HOST_CROWN, Brush.verticalGradient(0f to Color(0xFFFFE69A), 1f to Color(0xFFE0A82E), startY = 28f, endY = 50f))
                drawPath(HOST_CROWN, Color(0xFFB07A1C), style = Stroke(.8f, join = StrokeJoin.Round))
                drawCircle(Color(0xFFFFF4C2), 1.8f, Offset(100f, 29f)); drawCircle(Color(0xFFFFF4C2), 1.5f, Offset(83.5f, 34f)); drawCircle(Color(0xFFFFF4C2), 1.5f, Offset(116.5f, 34f))
            }
        }),
        "binger" to Art(.1f, front = { t ->
            drawCircle(Color(0xFF15171C), 55f, C, style = Stroke(9f))
            drawCircle(Color(0xFF3A3D45), 59.5f, C, style = Stroke(1f)); drawCircle(Color(0xFF3A3D45), 50.5f, C, style = Stroke(1f))
            val a = if (t == null) 0f else 360f * phase(t, 9f)
            rotate(a, C) {
                for (i in 0 until 24) rotate(i * 15f, C) {
                    drawRoundRect(Color(0xFFF5F1E8), Offset(98.2f, 42.4f), Size(3.6f, 5.2f), CornerRadius(1f))
                }
            }
        }),
        "friendly" to Art(.22f, front = { t ->
            ringGlow(Color(0xFFFF8FB1), 7f, .6f)
            ring(Brush.sweepGradient(0f to Color(0xFFFF8FB1), .3f to Color(0xFFFFC2D6), .5f to Color(0xFFC7F24A), .75f to Color(0xFFFFC2D6), 1f to Color(0xFFFF8FB1), center = C), 7f)
            drawCircle(Color(0xFFFFF1F5), 51.2f, C, style = Stroke(1f), alpha = .7f)
            // Two hearts, linked, beating (1.2 s); a little one rises on each side.
            val beat = if (t == null) 1.06f else kf(phase(t, 1.2f), 1f, 1.14f, 1f, 1.08f, 1f, 1f)
            heart(108f, 157f, 8.5f * beat, Color(0xFFC7F24A), Color(0xFF7FD13A))
            heart(93f, 155f, 9.5f * beat, Color(0xFFFF8FB1), Color(0xFFE0436E))
            floatHeart(t, 42f, 128f, 0f, Color(0xFFFFC2D6))
            floatHeart(t, 158f, 132f, 1.3f, Color(0xFFE9FF9C))
            twinkle(t, 152f, 50f, .55f, Color(0xFFFFE3EE), .4f)
        }),
        "nightowl" to Art(.26f, behind = { ringGlow(Color(0xFF5866D8), 7f, .7f) }, front = { t ->
            ring(diag(55f, 0f to Color(0xFF3A4CB0), .5f to Color(0xFF0B1238), 1f to Color(0xFF5866D8)), 7f)
            drawCircle(Color(0xFF8C9CFF), 51.2f, C, style = Stroke(.8f), alpha = .6f)
            dotGlow(Offset(146f, 50f), 22f, Color(0xFFFFE9A8), .8f)
            drawPath(OWL_MOON, Color(0xFFFFE9A8))
            twinkle(t, 44f, 52f, .6f, Color.White, 0f)
            twinkle(t, 36f, 126f, .45f, Color(0xFFBFD0FF), .8f)
            twinkle(t, 166f, 128f, .5f, Color.White, 1.4f)
            owl(t)
        }),
        "dayone" to Art(.22f, behind = { ringGlow(Color(0xFFC7F24A), 7f, .6f) }, front = { t ->
            ring(diag(55f, 0f to Color(0xFFE9FF9C), .5f to Color(0xFFC7F24A), 1f to Color(0xFF7FD13A)), 7f)
            segments(listOf(Color(0xFFF5F1E8)), 16, 2.2f, 55f, 0f, .35f)
            drawCircle(Color(0xFFF5F1E8), 59.2f, C, style = Stroke(1.2f))
            drawCircle(Color(0xFFF5F1E8), 50.8f, C, style = Stroke(1f), alpha = .8f)
            medal(t)
            twinkle(t, 42f, 48f, .8f, Color(0xFFF5F1E8))
            twinkle(t, 160f, 56f, .55f, Color(0xFFE9FF9C), 1f)
        }),

        // Supporters.
        "supporter" to Art(.26f, behind = { t ->
            val k = if (t == null) 1f else .35f + .65f * swing(phase(t, 2.4f))
            ringGlow(Color(0xFFFFDD00), 8f, k)
        }, front = { t ->
            ring(diag(55f, 0f to Color(0xFFFFF3A0), .4f to Color(0xFFFFDD00), .75f to Color(0xFFE0A800), 1f to Color(0xFFFFF3A0)), 8f)
            sweep(t, 3.4f, 8f, .7f)
            withTransform({ scale(1.25f, 1.25f, Offset(100f, 158f)) }) { coffee(t) }
            twinkle(t, 40f, 54f, .7f, Color(0xFFFFF3A0))
            twinkle(t, 162f, 60f, .5f, Color(0xFFFFF3A0), 1f)
        }),

        // The team's: given, never earned (frames-team). The wings reach out 1.3 times the picture's size on each side;
        // small (chat, lists, Home), a compact form without them, within the others' reach.
        "founder" to Art(1.32f, behind = { t -> founder(t) }, compact = Art(.62f, behind = { t -> founderSmall(t) })),
        "moderator" to Art(1.3f, behind = { t -> moderator(t) }, compact = Art(.62f, behind = { t -> moderatorSmall(t) })),
    )
}

// Pieces of the showpieces and seasons.

private val EQ_COLOURS = listOf(Color(0xFF2FE0A2), Color(0xFF8BE84A), Color(0xFFFFC94A), Color(0xFFFF8A4A), Color(0xFFFF5C7A), Color(0xFFC86BFF), Color(0xFF6E8BFF), Color(0xFF34C8FF))
private val NOTE by lazy { svg("M2.4 -.6 V-15 C5 -11.5 10 -11 8.6 -4.6 C8 -8 5.6 -9 4.2 -9.4 V0 Z") }
/** A quaver, its head at ([x], [y]). */
private fun DrawScope.note(x: Float, y: Float, s: Float, color: Color, alpha: Float = 1f) = withTransform({ translate(x, y); scale(s, s, Offset.Zero) }) {
    drawPath(NOTE, color, alpha = alpha); rotate(-18f, Offset.Zero) { drawOval(color, Offset(-4f, -2.9f), Size(8.2f, 5.8f), alpha) }
}
/** One that rises and is gone (3 s); still, it hangs part of the way. */
private fun DrawScope.floatNote(t: Float?, x: Float, y: Float, delay: Float, color: Color) { val p = phase(t, 3f, delay, .4f); note(x + 3f * sin(rad(p * 360f)), y - 26f * p, 1.1f, color, (swing(p) * 1.3f).coerceAtMost(1f)) }
/** The record player's arm, from its pivot at the top right to the record, moved a hair by the groove. */
private fun DrawScope.tonearm(t: Float?) = rotate(if (t == null) 0f else 1.6f * swing(phase(t, 1.8f)), Offset(166f, 44f)) {
    drawPath(TONEARM, Color(0xFF0B0C0F), style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(TONEARM, Color(0xFFD5DAE2), style = Stroke(2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(Color(0xFF0B0C0F), 7.4f, Offset(166f, 44f)); drawCircle(diag(66f, *SILVER_RING), 6f, Offset(166f, 44f)); drawCircle(Color(0xFF5A606B), 2.2f, Offset(166f, 44f))
    rotate(28f, Offset(150f, 129f)) { drawRoundRect(Color(0xFF0B0C0F), Offset(145.4f, 124f), Size(9.2f, 13f), CornerRadius(2.4f)); drawRoundRect(Color(0xFFE8503A), Offset(146.6f, 125.2f), Size(6.8f, 10.6f), CornerRadius(1.6f)) }
}
private val TONEARM by lazy { svg("M166 44 L170 100 L151 127") }

private val PHOENIX_TAIL by lazy {
    listOf(svg("M98 150 C80 168 58 176 38 172 C58 162 76 156 92 146 Z"), svg("M102 150 C120 168 142 176 162 172 C142 162 124 156 108 146 Z"), svg("M100 152 C94 170 98 184 106 198 C112 180 110 166 104 150 Z"))
}

private fun DrawScope.embers(t: Float?) {
    val e = listOf(
        floatArrayOf(70f, 150f, 2.2f, 0f), floatArrayOf(132f, 160f, 1.8f, .7f), floatArrayOf(50f, 120f, 1.6f, 1.4f),
        floatArrayOf(150f, 128f, 2f, 1.9f), floatArrayOf(100f, 168f, 1.6f, 1.1f),
    )
    val colors = listOf(Color(0xFFFFD06B), Color(0xFFFFB14A), Color(0xFFFFE08A), Color(0xFFFF7A2B), Color(0xFFFFD06B))
    e.forEachIndexed { i, (x, y, r, d) ->
        val p = phase(t, 2.6f, d, still = .12f + i * .07f)
        val eased = 1f - (1f - p) * (1f - p)
        val a = if (p < .15f) p / .15f else 1f - (p - .15f) / .85f
        val at = Offset(x, y - 95f * eased)
        dotGlow(at, r * 3f, colors[i], a)
        drawCircle(colors[i], r, at, alpha = a.coerceIn(0f, 1f))
    }
}

private val SOLID_NIGHT = Brush.linearGradient(0f to Color(0xFF0E1020), 1f to Color(0xFF0E1020))
private val HEX_BIG by lazy { svg("M172 100 L136 162.4 L64 162.4 L28 100 L64 37.6 L136 37.6 Z") }
private val HEX_SMALL by lazy { svg("M100 18 L171 59 L171 141 L100 182 L29 141 L29 59 Z") }
private val BRACKETS by lazy { svg("M18 40 V18 H40 M160 18 H182 V40 M182 160 V182 H160 M40 182 H18 V160") }
private val ZAP1 by lazy { svg("M150 34 L141 54 L153 58 L139 80") }
private val ZAP2 by lazy { svg("M44 150 L56 138 L48 132 L62 118") }

/** The lightning's flashes: on at 8 %, off at 11 %, on at 16 %, off at 20 % of 2.4 s. */
private fun zap(p: Float): Float = when {
    p < .08f -> p / .08f
    p < .11f -> 1f - (p - .08f) / .03f
    p < .16f -> (p - .11f) / .05f
    p < .20f -> 1f - (p - .16f) / .04f
    else -> 0f
}

private val MOON_CRESCENT by lazy {
    Path().apply {
        op(Path().apply { addOval(Rect(Offset(58f, 54f), 11f)) }, Path().apply { addOval(Rect(Offset(63f, 50f), 10f)) }, PathOperation.Difference)
    }
}

/** A planet on Stargazer's tilted orbit (7 s round). */
private fun DrawScope.planet(t: Float?, delay: Float, r: Float, light: Color, mid: Color, dark: Color) {
    val p = phase(t, 7f, -delay, still = if (delay == 0f) .72f else .3f)
    val th = PI.toFloat() + 2f * PI.toFloat() * p
    val x0 = 84f * cos(th); val y0 = 30f * sin(th)
    val c = cos(rad(-20f)); val s = sin(rad(-20f))
    val cx = 100f + x0 * c - y0 * s; val cy = 100f + x0 * s + y0 * c
    dotGlow(Offset(cx, cy), r * 2.4f, mid, .7f)
    roundGem(cx, cy, r, light, mid, dark)
}

private val BRANCH_MAIN by lazy { svg("M36 190 C24 150 22 104 40 62 C48 46 60 34 76 26") }
private val BRANCH_TWIGS by lazy { svg("M30 128 C18 118 12 104 12 92 M40 70 C28 62 22 52 22 42") }
private val BRANCH_RIGHT by lazy { svg("M168 186 C178 160 180 140 176 120") }

private fun DrawScope.blossom(x: Float, y: Float, s: Float) = withTransform({ translate(x, y); scale(s, s, Offset.Zero) }) {
    for (i in 0 until 5) rotate(i * 72f, Offset.Zero) {
        drawOval(Color(0xFFFFC2D6), Offset(-4.2f, -12.5f), Size(8.4f, 13f))
        drawOval(Color(0xFFFF8FB1), Offset(-4.2f, -12.5f), Size(8.4f, 13f), style = Stroke(.6f))
    }
    drawCircle(Color(0xFFFFD86B), 2.4f, Offset.Zero)
}

/** A falling petal (4.5 s); [still] is where it rests in a still picture. */
private fun DrawScope.petal(t: Float?, x: Float, y: Float, rx: Float, ry: Float, color: Color, delay: Float, still: Float) {
    val p = phase(t, 4.5f, delay, still)
    val a = if (p < .1f) p / .1f else 1f - (p - .1f) / .9f
    withTransform({ translate(x - 34f * p, y - 10f + 200f * p); rotate(420f * p, Offset.Zero) }) {
        drawOval(color, Offset(-rx, -ry), Size(2 * rx, 2 * ry), alpha = a)
    }
}

private val HORNS by lazy { listOf(svg("M66 58 C44 46 32 22 42 -6 C48 18 62 34 84 46 Z"), svg("M134 58 C156 46 168 22 158 -6 C152 18 138 34 116 46 Z")) }
private val DIAMOND by lazy { svg("M0 -4.5 L3.2 0 L0 4.5 L-3.2 0 Z") }
private val DIAMOND_IN by lazy { svg("M0 -2 L1.4 0 L0 2 L-1.4 0 Z") }

/** Abyss's ring of runes (✦ ◈ ✧ ◇ in the mockup, drawn as shapes), turning backwards (22 s). */
private fun DrawScope.runes(t: Float?) {
    val turn = if (t == null) 0f else -360f * phase(t, 22f)
    val c = Color(0xFFC9A2FF)
    rotate(turn, C) {
        drawCircle(c, 68f, C, .12f, Stroke(9f))
        for (i in 0 until 22) rotate(i * 360f / 22f, C) {
            withTransform({ translate(100f, 32f) }) {
                when (i % 4) {
                    0 -> { scale(.62f, .62f, Offset.Zero) { drawPath(STAR4, c.copy(alpha = .35f), style = Stroke(3f)); drawPath(STAR4, c) } }
                    1 -> { drawPath(DIAMOND, c, style = Stroke(1f)); drawPath(DIAMOND_IN, c) }
                    2 -> { scale(.62f, .62f, Offset.Zero) { drawPath(STAR4, c, style = Stroke(1.4f, join = StrokeJoin.Round)) } }
                    else -> drawPath(DIAMOND, c, style = Stroke(1f))
                }
            }
        }
    }
}

private fun DrawScope.blossomRound(x: Float, y: Float, r: Float) {
    for (i in 0 until 5) rotate(i * 72f, Offset(x, y)) { drawCircle(Color(0xFFFF8FB1), r * .5f, Offset(x, y - r * .55f)) }
    drawCircle(Color(0xFFFFB5CC), r * .45f, Offset(x, y))
    drawCircle(Color(0xFFFFE9A8), r * .25f, Offset(x, y))
}

/** Lunar New Year's red lantern, hanging from the bottom of the ring. */
private fun DrawScope.lantern() {
    dotGlow(Offset(100f, 154f), 18f, Color(0xFFFF5A3C), 1f)
    drawLine(Color(0xFFE8B33C), Offset(100f, 136f), Offset(100f, 141f), 1.2f)
    drawRoundRect(Color(0xFFE8B33C), Offset(95f, 140f), Size(10f, 5f), CornerRadius(2f))
    drawOval(Brush.radialGradient(0f to Color(0xFFFF6B5B), 1f to Color(0xFFC8102E), center = Offset(98f, 151f), radius = 12f), Offset(90f, 144f), Size(20f, 20f))
    for (dx in floatArrayOf(-5f, 0f, 5f)) drawLine(Color(0xFF8A0F22).copy(alpha = .5f), Offset(100f + dx * .9f, 145f), Offset(100f + dx * .9f, 163f), .6f)
    drawRoundRect(Color(0xFFE8B33C), Offset(95f, 162.5f), Size(10f, 3f), CornerRadius(1.5f))
    drawRoundRect(Color(0xFFE8B33C), Offset(98f, 165f), Size(4f, 9f), CornerRadius(2f))
}

private val RAYA_CRESCENT by lazy {
    // CSS: a circle's shadow moved 7 px right and 3 up, turned -20°, outside the circle.
    Path().apply {
        op(Path().apply { addOval(Rect(Offset(154.55f, 41.79f), 15f)) }, Path().apply { addOval(Rect(Offset(149f, 47f), 15f)) }, PathOperation.Difference)
    }
}

/** A Deepavali oil lamp at the top of the ring (turned for the others), its flame flickering (0.9 s). */
private fun DrawScope.diya(t: Float?, delay: Float) {
    val p = phase(t, .9f, delay, .25f)
    val sx = kf(p, 1f, .88f, 1.06f, .94f, 1f); val sy = kf(p, 1f, 1.14f, .9f, 1.08f, 1f)
    dotGlow(Offset(100f, 44f), 12f, Color(0xFFFFB14A), 1f)
    withTransform({ scale(sx, sy, Offset(100f, 50f)) }) {
        drawPath(DIYA_FLAME, Brush.radialGradient(0f to Color(0xFFFFF6B0), .55f to Color(0xFFFFB14A), 1f to Color(0xFFFF6A4D), center = Offset(100f, 46f), radius = 8f))
    }
    drawPath(DIYA_POT, Brush.verticalGradient(0f to Color(0xFFF0A040), 1f to Color(0xFFB0601C), startY = 49f, endY = 56f))
    drawLine(Color(0xFFFFE08A), Offset(93.5f, 49.4f), Offset(106.5f, 49.4f), .8f)
}
private val DIYA_FLAME by lazy { svg("M100 38 C103 42 104.5 45 104 47.5 C103.5 50 96.5 50 96 47.5 C95.5 45 97 42 100 38 Z") }
private val DIYA_POT by lazy { svg("M93 49 H107 C107 53 104 56 100 56 C96 56 93 53 93 49 Z") }

private val SNOW_CLIP by lazy { Path().apply { addOval(Rect(C, 66f)) } }

/** Snow falling across Christmas's frame (3 s), inside its circle. */
private fun DrawScope.snow(t: Float?) {
    val flakes = listOf(floatArrayOf(56.5f, 2.5f, 0f), floatArrayOf(84.5f, 2.5f, .8f), floatArrayOf(110f, 2f, 1.6f), floatArrayOf(136.5f, 2.5f, 2.2f), floatArrayOf(98.5f, 1.5f, 2.7f))
    val stills = floatArrayOf(.08f, .9f, .18f, .12f, .85f)
    clipPath(SNOW_CLIP) {
        flakes.forEachIndexed { i, (x, r, d) ->
            val p = phase(t, 3f, d, stills[i])
            val a = if (p < .15f) p / .15f else 1f - (p - .15f) / .85f
            drawCircle(Color.White, r, Offset(x, 34f - 8f + 134f * p), alpha = (a * 1.3f).coerceIn(0f, 1f))
        }
    }
}

private val LEAF by lazy { svg("M0 0 C3 -5 10 -6 15 -4 C12 1 6 4 0 0 Z") }

private fun DrawScope.holly() {
    for (side in 0..1) withTransform({ if (side == 1) scale(-1f, 1f, Offset(100f, 0f)); translate(85f, 155f); rotate(-12f, Offset.Zero) }) {
        drawPath(LEAF, Color(0xFF1F8A4C))
        drawPath(LEAF, Color(0xFF0F5A2E), style = Stroke(.7f))
        drawLine(Color(0xFF7FD09A), Offset(1f, -.5f), Offset(12f, -3.4f), .6f)
    }
    dotGlow(Offset(100f, 156f), 9f, Color(0xFFE23B3B), 1f)
    for ((x, y) in listOf(97f to 157f, 103f to 157.5f, 100f to 153f)) {
        drawCircle(Color(0xFFE23B3B), 3f, Offset(x, y)); drawCircle(Color(0xFFFFB0B0), .9f, Offset(x - 1f, y - 1f))
    }
}

/** A small Mid-Autumn lantern swaying on its string (2.6 s). */
private fun DrawScope.miniLantern(t: Float?, x: Float, y: Float, rx: Float, ry: Float, delay: Float) {
    val a = if (t == null) 0f else kf(phase(t, 2.6f, delay), -9f, 9f, -9f)
    val top = Offset(x, y - ry - 6f)
    rotate(a, top) {
        drawLine(Color(0xFFFFB14A).copy(alpha = .7f), top, Offset(x, y - ry), .7f)
        dotGlow(Offset(x, y), rx * 2.4f, Color(0xFFFFA03C), 1f)
        drawOval(Brush.radialGradient(0f to Color(0xFFFFC35A), 1f to Color(0xFFFF7A2B), center = Offset(x - rx * .2f, y - ry * .3f), radius = ry * 1.2f), Offset(x - rx, y - ry), Size(2 * rx, 2 * ry))
        drawLine(Color(0xFFC8102E), Offset(x - rx * .75f, y - ry + 1f), Offset(x + rx * .75f, y - ry + 1f), 1.2f)
        drawLine(Color(0xFFC8102E), Offset(x - rx * .75f, y + ry - 1f), Offset(x + rx * .75f, y + ry - 1f), 1.2f)
        drawLine(Color(0xFFFFE08A), Offset(x, y + ry), Offset(x, y + ry + 3f), 1f)
    }
}

private fun DrawScope.ripple(t: Float?, delay: Float) {
    val p = phase(t, 2.2f, delay, if (delay == 0f) .25f else .7f)
    val e = 1f - (1f - p) * (1f - p)
    drawCircle(Color(0xFF7FE3FF), 60f * (.86f + .46f * e), C, (.85f * (1f - p)).coerceIn(0f, 1f), Stroke(3f))
}

private val DROP by lazy { svg("M0 -7 C2.5 -3.5 5 -.5 5 2.2 C5 5 2.8 7 0 7 C-2.8 7 -5 5 -5 2.2 C-5 -.5 -2.5 -3.5 0 -7 Z") }

private fun DrawScope.drop(t: Float?, x: Float, y: Float, s: Float, delay: Float) {
    val dy = if (t == null) 0f else 2.5f * swing(phase(t, 1.6f, delay))
    withTransform({ translate(x, y + dy); scale(s, s, Offset.Zero) }) {
        dotGlow(Offset.Zero, 11f, Color(0xFF9BEBFF), .9f)
        drawPath(DROP, Brush.verticalGradient(0f to Color(0xFFE6FBFF), 1f to Color(0xFF5CCFF0), startY = -7f, endY = 7f))
        drawOval(Color.White.copy(alpha = .8f), Offset(-2.8f, -.5f), Size(1.8f, 3f))
    }
}

private val HOST_CROWN by lazy { svg("M83 50 L83 33.5 L91.5 41.2 L100 28 L108.5 41.2 L117 33.5 L117 50 Z") }

private fun DrawScope.heart(x: Float, y: Float, s: Float, fill: Color, edge: Color) = withTransform({ translate(x, y); scale(s, s, Offset.Zero) }) {
    drawPath(HEART, fill)
    drawPath(HEART, edge, style = Stroke(.12f, join = StrokeJoin.Round))
    drawCircle(Color.White.copy(alpha = .7f), .18f, Offset(-.45f, -.55f))
}

private fun DrawScope.floatHeart(t: Float?, x: Float, y: Float, delay: Float, color: Color) {
    val p = phase(t, 3f, delay, .4f)
    val a = if (p < .2f) p / .2f else 1f - (p - .2f) / .8f
    withTransform({ translate(x + 3f * sin(p * 2f * PI.toFloat()), y - 30f * p); scale(4f, 4f, Offset.Zero) }) { drawPath(HEART, color, alpha = a) }
}

private val OWL_MOON by lazy {
    Path().apply { op(Path().apply { addOval(Rect(Offset(146f, 50f), 10f)) }, Path().apply { addOval(Rect(Offset(151f, 46f), 9f)) }, PathOperation.Difference) }
}
private val OWL_BODY by lazy { svg("M100 146 C109 146 113 152 113 160 C113 168 107 173 100 173 C93 173 87 168 87 160 C87 152 91 146 100 146 Z") }
private val OWL_EARS by lazy { svg("M89 151 L88 142 L95 147 Z M111 151 L112 142 L105 147 Z") }

/** Night owl's little owl, perched on the ring, blinking (3.4 s). */
private fun DrawScope.owl(t: Float?) {
    drawPath(OWL_EARS, Color(0xFF4A3C7A))
    drawPath(OWL_BODY, Brush.verticalGradient(0f to Color(0xFF6A5AA0), 1f to Color(0xFF3A2E66), startY = 146f, endY = 173f))
    drawOval(Color(0xFFA89BD8), Offset(94f, 160f), Size(12f, 11f), alpha = .55f)
    for (i in 0..2) drawArc(Color(0xFF6A5AA0), 20f, 140f, false, Offset(96.5f + (i % 2) * 2f, 162f + i * 2.6f), Size(4f, 2.4f), style = Stroke(.6f))
    val blink = kf(phase(t, 3.4f, still = .5f), 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, .1f, 1f)
    for (ex in floatArrayOf(95f, 105f)) {
        drawCircle(Color(0xFFF5F1E8), 4.6f, Offset(ex, 154f))
        drawOval(Color(0xFFFFD978), Offset(ex - 3.4f, 154f - 3.4f * blink), Size(6.8f, 6.8f * blink))
        drawOval(Color(0xFF0B0C0F), Offset(ex - 1.7f, 154f - 1.9f * blink), Size(3.4f, 3.8f * blink))
    }
    drawPath(OWL_BEAK, Color(0xFFFFB14A))
    drawLine(Color(0xFF3A2E66), Offset(84f, 173f), Offset(116f, 173f), 2f, StrokeCap.Round)
    drawCircle(Color(0xFFFFB14A), 1.2f, Offset(96f, 172.5f)); drawCircle(Color(0xFFFFB14A), 1.2f, Offset(104f, 172.5f))
}
private val OWL_BEAK by lazy { svg("M98.4 157.5 L101.6 157.5 L100 161 Z") }

/** Day one's medal: a star on ivory, hung on lime and ivory tails; it gleams now and then. */
private fun DrawScope.medal(t: Float?) {
    drawPath(MEDAL_TAILS_L, Color(0xFFC7F24A)); drawPath(MEDAL_TAILS_R, Color(0xFFF5F1E8))
    drawCircle(Color(0xFFC7F24A), 16f, Offset(100f, 158f), .22f)
    drawCircle(Brush.radialGradient(0f to Color.White, 1f to Color(0xFFE8E2D2), center = Offset(97f, 155f), radius = 12f), 9.5f, Offset(100f, 158f))
    drawCircle(Color(0xFF7FD13A), 9.5f, Offset(100f, 158f), style = Stroke(1.8f))
    withTransform({ translate(100f, 158.6f); scale(6.2f, 6.2f, Offset.Zero) }) { drawPath(STAR5, Color(0xFF7FD13A)) }
    val g = phase(t, 4f, still = .5f)
    if (t == null || g < .3f) twinkle(t, 106f, 151f, .45f, Color.White, 0f, 1.2f)
}
private val MEDAL_TAILS_L by lazy { svg("M95 162 L89 178 L93 176 L96 180 L100 164 Z") }
private val MEDAL_TAILS_R by lazy { svg("M105 162 L111 178 L107 176 L104 180 L100 164 Z") }

/** The supporter's medal: a cup of coffee with a heart on it, its steam rising. */
private fun DrawScope.coffee(t: Float?) {
    dotGlow(Offset(100f, 158f), 18f, Color(0xFFFFDD00), .7f)
    drawCircle(Brush.radialGradient(0f to Color(0xFF5A3A22), 1f to Color(0xFF2A180C), center = Offset(97f, 154f), radius = 13f), 11f, Offset(100f, 158f))
    drawCircle(Color(0xFFFFDD00), 11f, Offset(100f, 158f), style = Stroke(1.6f))
    drawPath(CUP, Color(0xFFF5F1E8))
    drawArc(Color(0xFFF5F1E8), -90f, 180f, false, Offset(103f, 157.2f), Size(4.4f, 4.6f), style = Stroke(1.2f))
    drawRoundRect(Color(0xFFF5F1E8), Offset(92.5f, 166f), Size(13f, 1.4f), CornerRadius(.7f))
    heart(99f, 160f, 2.2f, Color(0xFFFF5E7E), Color(0xFFFF5E7E))
    for ((i, x) in floatArrayOf(97f, 101f).withIndex()) {
        val p = phase(t, 2f, i * 1f, .3f + i * .3f)
        val a = if (p < .3f) p / .3f else 1f - (p - .3f) / .7f
        withTransform({ translate(x, 155f - 3f * p) }) { drawPath(STEAM, Color(0xFFF5F1E8), alpha = a * .9f, style = Stroke(.9f, cap = StrokeCap.Round)) }
    }
}
private val CUP by lazy { svg("M94 156 H104.5 V160.5 C104.5 163.5 102 165.5 99.2 165.5 C96.5 165.5 94 163.5 94 160.5 Z") }
private val STEAM by lazy { svg("M0 0 C-1.2 -1.2 1.2 -2.3 0 -3.6") }

// ---------------------------------------------------------------------------------------------------------------
// The team's frames (frames-team): drawn in that mockup's own space, 420×400 with the picture's circle of radius 60
// at (210, 200), scaled into the 200-unit space. All of it is behind the picture, as there.

private val BC = Offset(210f, 200f)

/** Draws [block] in frames-team's space: the picture's circle at (210, 200), radius 60. */
private inline fun DrawScope.onBoard(block: DrawScope.() -> Unit) =
    withTransform({ scale(5f / 6f, 5f / 6f, C); translate(-110f, -100f) }) { block() }

/** Where a dash pattern of length [period] is at [t]: the mockup's stroke-dashoffset running to -520 in 3 s ("sweep"); [still] is the offset when not moving. */
private fun dashAt(t: Float?, period: Float, delay: Float = 0f, still: Float = 0f): Float {
    val off = if (t == null) still else -520f * phase(t, 3f, delay)
    return ((off % period) + period) % period
}

/** In place of the mockup's blur ("glow", or "glowBig"): wider, fainter strokes under a line or round a shape. */
private fun DrawScope.glowLine(path: Path, color: Color, w: Float, strength: Float = 1f, big: Boolean = false, effect: PathEffect? = null) {
    val wide = if (big) 15f else 8f
    drawPath(path, color, .13f * strength, Stroke(w + wide, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect))
    drawPath(path, color, .26f * strength, Stroke(w + wide / 2f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect))
}

private fun DrawScope.glowCircle(r: Float, color: Color, w: Float, strength: Float = 1f, big: Boolean = false, effect: PathEffect? = null) {
    val wide = if (big) 16f else 8f
    drawCircle(color, r, BC, .12f * strength, Stroke(w + wide, pathEffect = effect))
    drawCircle(color, r, BC, .22f * strength, Stroke(w + wide / 2f, pathEffect = effect))
    if (big) drawCircle(color, r, BC, .32f * strength, Stroke(w + 3f, pathEffect = effect))
}

/** A gem's pulse ("gem", 1.6 s): 0 to 1 and back; full when still. */
private fun pulse(t: Float?) = if (t == null) 1f else swing(phase(t, 1.6f))

/** The sweep of light across a crown or shield ("glint", 3.8 s): off to the left until 55 %, across by 85 %. */
private fun glintAt(t: Float?, delay: Float, still: Float): Float {
    if (t == null) return still
    val p = phase(t, 3.8f, delay)
    return when {
        p < .55f -> -120f
        p < .85f -> { val f = (p - .55f) / .3f; -120f + 260f * f * f * (3 - 2 * f) }
        else -> 140f
    }
}

/** The arcs' flashes ("zap", 3.6 s): on at 6 %, nearly off at 9 %, on at 13 %, off at 17 %. */
private fun flash(p: Float): Float = when {
    p < .06f -> p / .06f
    p < .09f -> 1f - .9f * (p - .06f) / .03f
    p < .13f -> .1f + .9f * (p - .09f) / .04f
    p < .17f -> 1f - (p - .13f) / .04f
    else -> 0f
}

private fun DrawScope.arcs(t: Float?, paths: List<Path>, delays: FloatArray, color: Color, glow: Color) {
    paths.forEachIndexed { i, p ->
        val a = if (t == null) 0f else flash(phase(t, 3.6f, delays[i]))
        if (a > 0f) {
            glowLine(p, glow, 2.5f, a, big = true)
            drawPath(p, color, a, Stroke(2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Something rising 150 and shrinking to .3 ("rise", 3.2 s), fading in by 12 % and out by the top: [draw] gets its place, size and alpha. */
private inline fun DrawScope.rising(t: Float?, x: Float, y: Float, delay: Float, still: Float, draw: DrawScope.(Offset, Float, Float) -> Unit) {
    val p = phase(t, 3.2f, delay, still)
    val e = 1f - (1f - p) * (1f - p)
    val a = if (p < .12f) p / .12f else 1f - (p - .12f) / .88f
    draw(Offset(x, y - 150f * e), 1f - .7f * e, a.coerceIn(0f, 1f))
}

/** The light that throbs behind ("throb", 2.4 s). */
private fun DrawScope.aura(t: Float?, r: Float, inner: Color, outer: Color, a0: Float) {
    val k = if (t == null) 1f else .45f + .55f * swing(phase(t, 2.4f))
    drawCircle(Brush.radialGradient(0f to inner.copy(alpha = a0), .55f to outer.copy(alpha = .18f), 1f to outer.copy(alpha = 0f), center = BC, radius = r), r, BC, k)
}

/** A bar of light skewed by 18°, [x] to [x]+[w], clipped by the caller. */
private fun DrawScope.glintBar(tx: Float, x: Float, y: Float, w: Float, h: Float) {
    withTransform({ translate(tx, 0f); transform(SKEW) }) {
        drawRect(Brush.horizontalGradient(0f to Color.White.copy(alpha = 0f), .5f to Color.White.copy(alpha = .85f), 1f to Color.White.copy(alpha = 0f), startX = x, endX = x + w), Offset(x, y), Size(w, h))
    }
}
private val SKEW by lazy { Matrix().apply { values[Matrix.SkewX] = -0.3249f } }

private val LIME = stops(0f to Color(0xFFF6FFD6), .45f to Color(0xFFC7F24A), 1f to Color(0xFF5E8A0C))
private val GOLD_V = stops(0f to Color(0xFFFFF8D6), .5f to Color(0xFFF2C14E), 1f to Color(0xFF9C6414))
private val GOLD_D = stops(0f to Color(0xFFFFF8D6), .35f to Color(0xFFF7CF5C), .7f to Color(0xFFD9952A), 1f to Color(0xFF8A5510))
private val STEEL = stops(0f to Color(0xFFEAF4FF), .45f to Color(0xFF8AB6E6), 1f to Color(0xFF233F66))
private fun vert(t: Float, b: Float, vararg s: Pair<Float, Color>) = Brush.verticalGradient(*s, startY = t, endY = b)

/** A lime gem lit by its pulse [k]. */
private fun DrawScope.limeGem(path: Path, l: Float, t: Float, r: Float, b: Float, edgeW: Float, k: Float, big: Boolean = false) {
    glowLine(path, Color(0xFFC7F24A), edgeW, .55f + .45f * k, big)
    drawPath(path, box(l, t, r, b, *LIME))
    drawPath(path, Color(0xFFFFFF9A), .4f * k)
    drawPath(path, Color(0xFF2B3A06), style = Stroke(edgeW, join = StrokeJoin.Round))
}

// Founder: gold and StreamLah's lime.

private val FEATHER by lazy { svg("M0 0 C-30 -13 -78 -14 -118 -2 C-80 9 -34 10 0 0Z") }
private val FEATHERS_BACK = floatArrayOf(-52f, 1.05f, -38f, 1.25f, -23f, 1.38f, -8f, 1.3f, 8f, 1.1f, 22f, .85f)
private val FEATHERS_MID = floatArrayOf(-44f, .82f, -30f, .95f, -16f, 1f, -2f, .9f, 12f, .7f)
private val FEATHERS_TOP = floatArrayOf(-36f, .55f, -20f, .6f, -4f, .55f)
private val FEATHER_DARK by lazy { Brush.linearGradient(0f to Color(0xFFB57A1C), 1f to Color(0xFFF7CF5C), start = Offset.Zero, end = Offset(-118f, 0f)) }
private val FEATHER_LIGHT by lazy { Brush.linearGradient(0f to Color(0xFFF7CF5C), .6f to Color(0xFFFFF1B8), 1f to Color(0xFFE9FF9E), start = Offset.Zero, end = Offset(-118f, 0f)) }
private val FEATHER_PALE by lazy { SolidColor(Color(0xFFFFF8D6)) }
/** The light along the wing, on the upper edge of its long feather (turned 8°, 1.1 times), so it stays on the wing. */
private val WING_EDGE by lazy { svg("M-6 -2.6 C-30 -11.5 -78 -12.5 -112 -2.4") }
private val RAYS by lazy {
    svg("M210 200 L200 10 L220 10Z M210 200 L400 190 L400 210Z M210 200 L220 390 L200 390Z M210 200 L20 210 L20 190Z " +
        "M210 200 L342 62 L356 76Z M210 200 L356 324 L342 338Z M210 200 L78 338 L64 324Z M210 200 L64 76 L78 62Z")
}
private val QUARTER_GEMS by lazy { listOf(svg("M286 200 l-8 9 -8 -9 8 -9z"), svg("M134 200 l8 -9 8 9 -8 9z")) }
private val F_CROWN by lazy { svg("M164 152 L170 98 L190 124 L210 70 L230 124 L250 98 L256 152Z") }
private val F_CROWN_IN by lazy { svg("M176 142 L180 112 L192 130 L210 96 L228 130 L240 112 L244 142Z") }
private val F_BAND_GEMS by lazy {
    listOf(Path().apply { addOval(Rect(179f, 149.5f, 191f, 158.5f)) }, Path().apply { addOval(Rect(229f, 149.5f, 241f, 158.5f)) }, svg("M210 144 l9 10 -9 10 -9 -10z"))
}
private val F_TOP_GEM by lazy { Path().apply { addOval(Rect(BC.copy(y = 66f), 9f)) } }
private val F_CROWN_PLAY by lazy { svg("M205 112 L219 120 L205 128Z") }
private val F_TAIL_L by lazy { svg("M128 262 L152 268 L150 292 L120 300 L132 280Z") }
private val F_TAIL_R by lazy { svg("M292 262 L268 268 L270 292 L300 300 L288 280Z") }
private val F_BANNER by lazy { svg("M148 262 Q210 296 272 262 L268 290 Q210 322 152 290Z") }
private val F_BANNER_LINE by lazy { svg("M156 272 Q210 302 264 272") }
private val F_HEX by lazy { svg("M210 276 l16 9 0 18 -16 9 -16 -9 0 -18z") }
private val F_PLAY by lazy { svg("M205 286 L219 294 L205 302Z") }
private val F_ARCS by lazy { listOf(svg("M120 150 l14 10 -6 4 16 12 -8 2 18 10"), svg("M300 250 l-14 -8 6 -5 -16 -10 8 -3 -18 -9")) }
private val F_EMBERS = listOf(
    floatArrayOf(150f, 300f, 2.5f, 0f), floatArrayOf(190f, 320f, 2f, -.7f), floatArrayOf(236f, 318f, 2.6f, -1.4f),
    floatArrayOf(272f, 300f, 2f, -2.1f), floatArrayOf(120f, 260f, 1.8f, -2.6f), floatArrayOf(300f, 262f, 2.2f, -1f),
)

private fun DrawScope.feathers(list: FloatArray, fill: Brush, edge: Color, edgeW: Float) {
    for (i in list.indices step 2) withTransform({ rotate(list[i], Offset.Zero); scale(list[i + 1], list[i + 1], Offset.Zero) }) {
        drawPath(FEATHER, fill)
        drawPath(FEATHER, edge, style = Stroke(edgeW, join = StrokeJoin.Round))
    }
}

/** Founder's golden wings, beating (3.2 s) about their roots, lime light running along their edge. */
private fun DrawScope.goldWings(t: Float?) {
    val a = if (t == null) 4f else 4f - 13f * swing(phase(t, 3.2f))
    for (side in 0..1) withTransform({
        if (side == 1) scale(-1f, 1f, BC)
        rotate(a, Offset(150f, 200f))
        translate(150f, 200f)
    }) {
        feathers(FEATHERS_BACK, FEATHER_DARK, Color(0xFF6E430C), 1.2f)
        feathers(FEATHERS_MID, FEATHER_LIGHT, Color(0xFF8A5510), 1f)
        feathers(FEATHERS_TOP, FEATHER_PALE, Color(0xFFB57A1C), .8f)
        withTransform({ rotate(8f, Offset.Zero); scale(1.1f, 1.1f, Offset.Zero) }) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(28f, 172f), dashAt(t, 200f, if (side == 1) -1.5f else 0f, -46f))
            glowLine(WING_EDGE, Color(0xFFC7F24A), 2.3f, 1.2f, effect = dash)
            drawPath(WING_EDGE, Color(0xFFE9FF9E), style = Stroke(2.3f, cap = StrokeCap.Round, pathEffect = dash))
        }
    }
}

private fun DrawScope.founderOuterRings(t: Float?) {
    rotate(if (t == null) 0f else -360f * phase(t, 26f), BC) {
        val dots = PathEffect.dashPathEffect(floatArrayOf(3f, 9f))
        glowCircle(100f, Color(0xFFC7F24A), 2.5f, .8f, effect = dots)
        drawCircle(box(110f, 100f, 310f, 300f, *LIME), 100f, BC, style = Stroke(2.5f, pathEffect = dots))
    }
    rotate(if (t == null) 0f else 360f * phase(t, 18f), BC) {
        drawCircle(Color(0xFFF7CF5C), 91f, BC, .8f, Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(60f, 20f, 6f, 20f))))
    }
}

/** Founder's gold ring, notched, its lime neon core, the white light racing round and the two gems at its sides. */
private fun DrawScope.founderRing(t: Float?) {
    drawCircle(Color(0xFFF7CF5C), 76f, BC, .25f, Stroke(22f))
    drawCircle(box(134f, 124f, 286f, 276f, *GOLD_D), 76f, BC, style = Stroke(16f))
    drawCircle(Color(0xFF5A3608), 76f, BC, .35f, Stroke(16f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 9f))))
    drawCircle(Color(0xFFFFF8D6), 84f, BC, .7f, Stroke(1.5f))
    glowCircle(66f, Color(0xFFC7F24A), 3.5f, big = true)
    drawCircle(Color(0xFFC7F24A), 66f, BC, style = Stroke(3.5f))
    drawCircle(Color(0xFFF6FFD6), 66f, BC, .6f, Stroke(1f))
    // The white light racing round (46 of 478, moving 520 in 3 s).
    val start = if (t == null) 196f else 360f * (520f / 477.5f) * phase(t, 3f)
    val tl = Offset(134f, 124f); val sz = Size(152f, 152f)
    drawArc(Color.White, start - 6f, 46f, false, tl, sz, .14f, Stroke(14f, cap = StrokeCap.Round))
    drawArc(Color.White, start - 3f, 40f, false, tl, sz, .28f, Stroke(9f, cap = StrokeCap.Round))
    drawArc(Color.White, start, 34.7f, false, tl, sz, style = Stroke(5f, cap = StrokeCap.Round))
    val k = pulse(t)
    limeGem(QUARTER_GEMS[0], 270f, 191f, 286f, 209f, 1.5f, k)
    limeGem(QUARTER_GEMS[1], 134f, 191f, 150f, 209f, 1.5f, k)
}

/** Founder's crown, bobbing (3 s), a glint passing over it. */
private fun DrawScope.founderCrown(t: Float?) {
    val dy = if (t == null) 0f else -5f * swing(phase(t, 3f))
    val k = pulse(t)
    translate(0f, dy) {
        drawPath(F_CROWN, Color(0xFFFFE08A), .22f, Stroke(8f, join = StrokeJoin.Round))
        drawPath(F_CROWN, vert(70f, 152f, *GOLD_V))
        drawPath(F_CROWN, Color(0xFF6E430C), style = Stroke(2.2f, join = StrokeJoin.Round))
        drawPath(F_CROWN_IN, Color(0xFFFFF8D6), .7f, Stroke(1.2f, join = StrokeJoin.Round))
        clipPath(F_CROWN) { glintBar(glintAt(t, 0f, 46f), 170f, 60f, 34f, 110f) }
        drawRoundRect(box(160f, 146f, 260f, 162f, *GOLD_D), Offset(160f, 146f), Size(100f, 16f), CornerRadius(5f))
        drawRoundRect(Color(0xFF6E430C), Offset(160f, 146f), Size(100f, 16f), CornerRadius(5f), style = Stroke(2f))
        limeGem(F_BAND_GEMS[0], 179f, 149.5f, 191f, 158.5f, 1f, k)
        limeGem(F_BAND_GEMS[1], 229f, 149.5f, 241f, 158.5f, 1f, k)
        limeGem(F_BAND_GEMS[2], 201f, 144f, 219f, 164f, 1.5f, k)
        dotGlow(Offset(210f, 66f), 24f, Color(0xFFC7F24A), .6f + .4f * k)
        limeGem(F_TOP_GEM, 201f, 57f, 219f, 75f, 1.5f, k, big = true)
        for (x in floatArrayOf(170f, 250f)) {
            drawCircle(Color(0xFFFFF8D6), 5f, Offset(x, 96f))
            drawCircle(Color(0xFF8A5510), 5f, Offset(x, 96f), style = Stroke(1f))
        }
        drawPath(F_CROWN_PLAY, Color(0xFF2B1A04), .7f)
    }
}

/** The gold banner at the foot, the play mark's lime gem on it. */
private fun DrawScope.founderBanner(t: Float?) {
    drawPath(F_TAIL_L, box(152f, 0f, 120f, 0f, 0f to Color(0xFFB57A1C), 1f to Color(0xFFF7CF5C)))
    drawPath(F_TAIL_L, Color(0xFF6E430C), style = Stroke(1.5f, join = StrokeJoin.Round))
    drawPath(F_TAIL_R, box(300f, 0f, 268f, 0f, 0f to Color(0xFFB57A1C), 1f to Color(0xFFF7CF5C)))
    drawPath(F_TAIL_R, Color(0xFF6E430C), style = Stroke(1.5f, join = StrokeJoin.Round))
    drawPath(F_BANNER, vert(262f, 306f, *GOLD_V))
    drawPath(F_BANNER, Color(0xFF6E430C), style = Stroke(2f, join = StrokeJoin.Round))
    drawPath(F_BANNER_LINE, Color(0xFFFFF8D6), .6f, Stroke(1f))
    val k = pulse(t)
    dotGlow(Offset(210f, 294f), 30f, Color(0xFFC7F24A), .55f + .45f * k)
    limeGem(F_HEX, 194f, 276f, 226f, 312f, 1.8f, k, big = true)
    drawPath(F_PLAY, Color(0xFF0B0C0F), .8f)
}

private fun DrawScope.founder(t: Float?) = onBoard {
    aura(t, 170f, Color(0xFFE8FF8A), Color(0xFFC7F24A), .6f)
    // The rays, shortened to within the wings' span (the mockup's reached 190).
    withTransform({ rotate(if (t == null) 0f else 360f * phase(t, 18f), BC); scale(.76f, .76f, BC) }) {
        drawPath(RAYS, Brush.radialGradient(0f to Color(0xE6E9FF9E), .3f to Color(0xE6E9FF9E), 1f to Color(0x00C7F24A), center = BC, radius = 200f), .35f)
    }
    goldWings(t)
    founderOuterRings(t)
    founderRing(t)
    founderCrown(t)
    founderBanner(t)
    arcs(t, F_ARCS, floatArrayOf(0f, -1.8f), Color(0xFFF6FFD6), Color(0xFFC7F24A))
    // The comet, round in 3.6 s, its tail behind it.
    rotate(if (t == null) 128f else 360f * phase(t, 3.6f), BC) {
        dotGlow(Offset(205f, 92.5f), 20f, Color(0xFFE9FF9E))
        drawCircle(Color(0xFFC7F24A), 1.4f, Offset(173f, 99.5f), .15f)
        drawCircle(Color(0xFFC7F24A), 2f, Offset(181f, 96.5f), .3f)
        drawCircle(Color(0xFFC7F24A), 2.8f, Offset(190f, 94f), .5f)
        drawCircle(Color(0xFFF6FFD6), 3.8f, Offset(200f, 92.5f), .75f)
        drawCircle(Color.White, 5f, Offset(210f, 92f))
    }
    F_EMBERS.forEachIndexed { i, (x, y, r, d) ->
        rising(t, x, y, d, .1f + i * .13f) { at, s, a ->
            dotGlow(at, r * s * 3.4f, Color(0xFFE9FF9E), a)
            drawCircle(Color(0xFFE9FF9E), r * s, at, a)
        }
    }
    spark(t, 60f, 95f, 15f, 0f); spark(t, 360f, 81f, 11f, -.9f); spark(t, 372f, 315f, 15f, -1.6f); spark(t, 48f, 311f, 11f, -2.2f)
}

/** A four-pointed spark of radius [r] that grows, turns by 45° and fades ("tw", 2.6 s); still, at its brightest and upright. */
private fun DrawScope.spark(t: Float?, x: Float, y: Float, r: Float, delay: Float) {
    val e = swing(phase(t, 2.6f, delay, .5f))
    dotGlow(Offset(x, y), r * 1.3f, Color(0xFFFFF1B8), .5f * e)
    val k = r / 7f * (.3f + .7f * e)
    withTransform({ translate(x, y); rotate(if (t == null) 0f else 45f * e, Offset.Zero); scale(k, k, Offset.Zero) }) {
        drawPath(STAR4, Color(0xFFFFF8D6), .1f + .9f * e)
    }
}

// Moderator: steel and electric blue.

private val BLADE by lazy { svg("M0 -7 L-104 -26 L-92 -6 L-118 2 L0 9Z") }
private val BLADES = floatArrayOf(-34f, 1.05f, -16f, 1.3f, 2f, 1.15f, 20f, .85f)
private val BLADE_FILL by lazy {
    Brush.linearGradient(0f to Color(0xFF0C1A30), .4f to Color(0xFF28507F), .8f to Color(0xFF7FB2E8), 1f to Color(0xFFE8F6FF), start = Offset.Zero, end = Offset(-118f, 0f))
}
private val BLADE_LIGHT by lazy { svg("M-8 1 L-108 -4") }
private val BRACKETS_M by lazy { svg("M120 120 l0 -18 18 0 M300 120 l0 -18 -18 0 M120 280 l0 18 18 0 M300 280 l0 18 -18 0") }
private val BEAM by lazy { svg("M210 200 L210 128 A72 72 0 0 1 258 146Z") }
private val CHEVRONS by lazy {
    listOf(svg("M182 112 L210 96 L238 112 L238 122 L210 106 L182 122Z"), svg("M182 96 L210 80 L238 96 L238 106 L210 90 L182 106Z"), svg("M182 80 L210 64 L238 80 L238 90 L210 74 L182 90Z"))
}
private val M_STAR by lazy { svg("M210 40 l6 13 14 1 -11 9 4 14 -13 -8 -13 8 4 -14 -11 -9 14 -1z") }
private val SHIELD by lazy { svg("M210 284 L250 298 L247 330 Q240 360 210 372 Q180 360 173 330 L170 298Z") }
private val SHIELD_IN by lazy { svg("M210 294 L240 305 L238 328 Q233 350 210 360 Q187 350 182 328 L180 305Z") }
private val CHECK by lazy { svg("M193 326 L206 339 L229 312") }
private val M_ARCS by lazy { listOf(svg("M118 236 l16 -6 -2 8 18 -8 -4 8 20 -6"), svg("M302 164 l-16 6 2 -8 -18 8 4 -8 -20 6")) }
private val DRONE by lazy { svg("M210 85 L217 92 L210 99 L203 92Z") }
private val MOTES = listOf(floatArrayOf(150f, 300f, 3f, 0f), floatArrayOf(270f, 306f, 3f, -.8f), floatArrayOf(128f, 258f, 2.5f, -1.6f), floatArrayOf(292f, 258f, 2.5f, -2.4f))
private val CIRCUIT = floatArrayOf(22f, 6f, 4f, 6f, 10f, 14f)

/** Moderator's blade wings, spreading and closing (2.8 s), cyan light running down the blades. */
private fun DrawScope.bladeWings(t: Float?) {
    val a = if (t == null) 3f else 3f - 9f * swing(phase(t, 2.8f))
    for (side in 0..1) withTransform({
        if (side == 1) scale(-1f, 1f, BC)
        rotate(a, Offset(148f, 200f))
        translate(148f, 200f)
    }) {
        for (i in BLADES.indices step 2) withTransform({ rotate(BLADES[i], Offset.Zero); scale(BLADES[i + 1], BLADES[i + 1], Offset.Zero) }) {
            drawPath(BLADE, Color(0xFF56D6FF), .14f, Stroke(4f, join = StrokeJoin.Round))
            drawPath(BLADE, BLADE_FILL)
            drawPath(BLADE, Color(0xFF56D6FF), style = Stroke(1.3f, join = StrokeJoin.Round))
        }
        // The light runs down the three upper blades, along each one's middle, so it ends at its tip.
        for (i in 0 until 3) {
            val k = BLADES[2 * i + 3]
            withTransform({ rotate(BLADES[2 * i + 2], Offset.Zero); scale(k, k, Offset.Zero) }) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(26f / k, 200f / k), dashAt(t, 226f, -.6f * i - .3f * side, -40f - 22f * i - 14f * side) / k)
                glowLine(BLADE_LIGHT, Color(0xFF56D6FF), 2f / k, 1.2f, effect = dash)
                drawPath(BLADE_LIGHT, Color(0xFF9BE6FF), style = Stroke(2f / k, cap = StrokeCap.Round, pathEffect = dash))
            }
        }
    }
}

private fun DrawScope.moderatorOuterRings(t: Float?) {
    for ((i, color) in listOf(Color(0xFF7FD8FF), Color(0xFF3D8BFF)).withIndex()) {
        val p = phase(t, 2.4f, -1.2f * i, if (i == 0) .2f else .62f)
        val e = 1f - (1f - p) * (1f - p)
        val k = .86f + .49f * e
        drawCircle(color, 104f * k, BC, .9f * (1f - e), Stroke(2f * k))
    }
    rotate(if (t == null) 0f else -360f * phase(t, 26f), BC) {
        drawCircle(Color(0xFF8EC5FF), 96f, BC, .7f, Stroke(5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.5f, 5f))))
    }
    rotate(if (t == null) 0f else 360f * phase(t, 18f), BC) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(70f, 18f, 8f, 18f))
        glowCircle(88f, Color(0xFF56D6FF), 2f, effect = dash)
        drawCircle(Color(0xFF56D6FF), 88f, BC, style = Stroke(2f, pathEffect = dash))
    }
    // The brackets locking on (1.6 s).
    val lock = if (t == null) 1f else 1f - .07f * swing(phase(t, 1.6f))
    scale(lock, lock, BC) {
        glowLine(BRACKETS_M, Color(0xFF7FD8FF), 3f, 1.1f)
        drawPath(BRACKETS_M, Color(0xFFCFF2FF), style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Moderator's dark steel ring, its cyan circuit light running, the blue core and the scanning beam. */
private fun DrawScope.moderatorRing(t: Float?) {
    drawCircle(box(135f, 125f, 285f, 275f, 0f to Color(0xFF4F75A6), .5f to Color(0xFF1B2C48), 1f to Color(0xFF0C1626)), 75f, BC, style = Stroke(16f))
    drawCircle(box(127f, 117f, 293f, 283f, *STEEL), 83f, BC, style = Stroke(2.5f))
    val circuit = PathEffect.dashPathEffect(CIRCUIT, dashAt(t, 62f, still = -18f))
    glowCircle(75f, Color(0xFF56D6FF), 1.6f, 1.2f, effect = circuit)
    drawCircle(Color(0xFF56D6FF), 75f, BC, style = Stroke(1.6f, pathEffect = circuit))
    glowCircle(66f, Color(0xFF3D8BFF), 3.5f, big = true)
    drawCircle(Color(0xFF3D8BFF), 66f, BC, style = Stroke(3.5f))
    drawCircle(Color(0xFFBFE6FF), 66f, BC, .5f, Stroke(1f))
    // The scanning beam (6 s round).
    rotate(if (t == null) 34f else 360f * phase(t, 6f), BC) {
        drawPath(BEAM, Brush.horizontalGradient(0f to Color(0x0056D6FF), 1f to Color(0xB3CFF2FF), startX = 210f, endX = 258f), .4f)
    }
}

/** Three chevrons lighting up in turn from the bottom (1.8 s), a star above them. */
private fun DrawScope.rank(t: Float?) {
    CHEVRONS.forEachIndexed { i, p ->
        val a = if (t == null) 1f else phase(t, 1.8f, .3f * i).let { q ->
            when {
                q < .2f -> .25f + .75f * swing(q / .4f)
                q < .4f -> 1f
                else -> 1f - .75f * swing((q - .4f) / 1.2f)
            }
        }
        val top = 96f - 16f * i
        glowLine(p, Color(0xFF7FD8FF), 1.5f, a)
        drawPath(p, box(182f, top, 238f, top + 26f, *STEEL), a)
        drawPath(p, Color(0xFF0E2240), a, Stroke(1.5f, join = StrokeJoin.Round))
    }
    val k = pulse(t)
    dotGlow(Offset(210f, 60f), 30f, Color(0xFF7FD8FF), .55f + .45f * k)
    glowLine(M_STAR, Color(0xFF56D6FF), 1.5f, .6f + .4f * k, big = true)
    drawPath(M_STAR, Color(0xFFE8F6FF))
    drawPath(M_STAR, Color(0xFF3D8BFF), style = Stroke(1.5f, join = StrokeJoin.Round))
}

/** The shield at the foot, bobbing (3 s), a glint passing over it. */
private fun DrawScope.shield(t: Float?) {
    val dy = if (t == null) 0f else -5f * swing(phase(t, 3f))
    translate(0f, dy) {
        glowLine(SHIELD, Color(0xFF56D6FF), 3f, 1.1f)
        drawPath(SHIELD, vert(284f, 372f, 0f to Color(0xFF7FD8FF), .5f to Color(0xFF3D8BFF), 1f to Color(0xFF1640A8)))
        drawPath(SHIELD, Color(0xFFE8F6FF), style = Stroke(3f, join = StrokeJoin.Round))
        drawPath(SHIELD_IN, Color(0xFFCFF2FF), .6f, Stroke(1.2f, join = StrokeJoin.Round))
        clipPath(SHIELD) { glintBar(glintAt(t, -1.4f, 104f), 176f, 280f, 30f, 100f) }
        drawPath(CHECK, Color(0xFF0E2A6A), .3f, Stroke(9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(CHECK, Color.White, style = Stroke(6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Founder small: the gold ring with its lime core, the crown (smaller, lower) and the banner with the play gem. */
private fun DrawScope.founderSmall(t: Float?) = onBoard {
    founderRing(t)
    scale(.8f, .8f, Offset(210f, 152f)) { founderCrown(t) }
    founderBanner(t)
}

/** Moderator small: the steel ring with its cyan light, the chevrons and star (smaller) and the shield (smaller, higher). */
private fun DrawScope.moderatorSmall(t: Float?) = onBoard {
    moderatorRing(t)
    scale(.62f, .62f, Offset(210f, 125f)) { rank(t) }
    withTransform({ translate(0f, -22f); scale(.7f, .7f, Offset(210f, 284f)) }) { shield(t) }
}

private fun DrawScope.moderator(t: Float?) = onBoard {
    aura(t, 170f, Color(0xFF7FD8FF), Color(0xFF3D8BFF), .55f)
    bladeWings(t)
    moderatorOuterRings(t)
    moderatorRing(t)
    rank(t)
    shield(t)
    arcs(t, M_ARCS, floatArrayOf(0f, -2f), Color(0xFFCFF2FF), Color(0xFF56D6FF))
    // The drone, round the other way in 4.4 s.
    rotate(if (t == null) -128f else -360f * phase(t, 4.4f), BC) {
        dotGlow(Offset(214f, 92f), 18f, Color(0xFF7FD8FF))
        drawCircle(Color(0xFF56D6FF), 1.8f, Offset(231f, 94f), .4f)
        drawCircle(Color(0xFF56D6FF), 2.6f, Offset(222f, 92.6f), .7f)
        drawPath(DRONE, Color(0xFFE8F6FF))
    }
    MOTES.forEachIndexed { i, (x, y, w, d) ->
        rising(t, x, y, d, .18f + i * .19f) { at, s, a ->
            val half = w * s / 2f
            dotGlow(at, w * s * 3.2f, Color(0xFF7FD8FF), a)
            drawRect(Color(0xFF7FD8FF), at - Offset(half, half), Size(2 * half, 2 * half), a)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Moving pictures: drawn in place of the face, inside its circle (face coordinates + 50, as the mockups' 100 px face).

private val PIC_ART: Map<String, DrawScope.(Float?) -> Unit> by lazy {
    mapOf("robot" to { t -> robot(t) }, "cat" to { t -> cat(t) }, "ghost" to { t -> ghost(t) }, "slime" to { t -> slime(t) })
}

private val FACE_TL = Offset(50f, 50f)
private val FACE_SIZE = Size(100f, 100f)

/** How open the eyes are: shut for a moment at 94 % of 3.2 s (still: open). */
private fun blinkOf(t: Float?, period: Float = 3.2f): Float {
    if (t == null) return 1f
    val p = phase(t, period)
    return when {
        p < .9f -> 1f
        p < .94f -> 1f - .9f * (p - .9f) / .04f
        else -> .1f + .9f * (p - .94f) / .06f
    }
}

private fun DrawScope.eye(x: Float, y: Float, w: Float, h: Float, open: Float, color: Color = Color(0xFF0B0C0F)) {
    val hh = h * open
    drawRoundRect(color, Offset(x, y + (h - hh) / 2f), Size(w, hh), CornerRadius(minOf(w, hh) / 2f))
}

private fun DrawScope.robot(t: Float?) {
    drawRect(box(50f, 50f, 150f, 150f, 0f to Color(0xFFC9D3E0), 1f to Color(0xFF7D8AA0)), FACE_TL, FACE_SIZE)
    drawRect(Color(0xFF5B6678), Offset(98f, 64f), Size(4f, 14f))
    val on = t == null || phase(t, 1.2f) < .5f
    if (on) dotGlow(Offset(100f, 61f), 14f, Color(0xFFFF6A4D), 1f)
    drawCircle(if (on) Color(0xFFFF6A4D) else Color(0xFF6B2A20), 5f, Offset(100f, 61f))
    drawRoundRect(Color(0xFF1A2230), Offset(68f, 82f), Size(64f, 30f), CornerRadius(14f))
    drawRoundRect(Color.White.copy(alpha = .08f), Offset(72f, 84f), Size(40f, 6f), CornerRadius(3f))
    val open = blinkOf(t)
    for (x in floatArrayOf(80f, 108f)) {
        dotGlow(Offset(x + 6f, 97f), 12f, Color(0xFF5FE3B5), open)
        eye(x, 89f, 12f, 16f, open, Color(0xFF5FE3B5))
    }
    for (i in 0 until 5) drawRoundRect(Color(0xFF1A2230), Offset(86f + i * 6f, 120f), Size(3f, 6f), CornerRadius(1f))
    drawCircle(Color(0xFF5B6678), 3f, Offset(60f, 100f)); drawCircle(Color(0xFF5B6678), 3f, Offset(140f, 100f))
}

private val CAT_EAR_L by lazy { svg("M79 58 L92 84 L66 84 Z") }
private val CAT_EAR_R by lazy { svg("M121 58 L134 84 L108 84 Z") }
private val CAT_EAR_IN_L by lazy { svg("M79 66 L87 82 L71 82 Z") }
private val CAT_EAR_IN_R by lazy { svg("M121 66 L129 82 L113 82 Z") }

private fun DrawScope.cat(t: Float?) {
    drawRect(box(50f, 50f, 150f, 150f, 0f to Color(0xFFFFD7A8), 1f to Color(0xFFF59A4E)), FACE_TL, FACE_SIZE)
    val twitch = if (t == null) 0f else phase(t, 4f).let { p ->
        when {
            p < .8f -> 0f
            p < .85f -> -14f * (p - .8f) / .05f
            p < .9f -> -14f + 18f * (p - .85f) / .05f
            else -> 4f - 4f * (p - .9f) / .1f
        }
    }
    rotate(twitch, Offset(79f, 84f)) { drawPath(CAT_EAR_L, Color(0xFFE07F35)); drawPath(CAT_EAR_IN_L, Color(0xFFFFB7A0)) }
    drawPath(CAT_EAR_R, Color(0xFFE07F35)); drawPath(CAT_EAR_IN_R, Color(0xFFFFB7A0))
    drawOval(Color(0xFFFFE9CC), Offset(78f, 104f), Size(44f, 30f), alpha = .55f)
    val look = if (t == null) 0f else kf(phase(t, 4.5f), 0f, 0f, 0f, 0f, 0f, 0f, 0f, 6f, 6f, 6f, 6f, 6f, 6f, 6f, -5f, -5f, -5f, -5f, -5f, -5f, 0f)
    val open = blinkOf(t)
    for (x in floatArrayOf(82f, 107f)) {
        eye(x + look, 90f, 11f, 15f, open, Color(0xFF2B3A1A))
        if (open > .6f) drawCircle(Color.White.copy(alpha = .8f), 1.5f, Offset(x + look + 3.5f, 94f))
    }
    drawPath(CAT_NOSE, Color(0xFFB8455A))
    drawPath(CAT_MOUTH, Color(0xFF8A4E24), style = Stroke(1.3f, cap = StrokeCap.Round))
    for (s in 0..1) withTransform({ if (s == 1) scale(-1f, 1f, C) }) {
        drawLine(Color(0xFF8A4E24), Offset(64f, 110f), Offset(82f, 112f), 1.4f, StrokeCap.Round)
        drawLine(Color(0xFF8A4E24), Offset(65f, 117f), Offset(82f, 115f), 1.4f, StrokeCap.Round)
    }
}
private val CAT_NOSE by lazy { svg("M96 108 H104 C104 111 101.5 114 100 114 C98.5 114 96 111 96 108 Z") }
private val CAT_MOUTH by lazy { svg("M100 114 V117 C98 120 95 119 94 117.5 M100 117 C102 120 105 119 106 117.5") }

private val GHOST by lazy {
    Path().apply {
        // 52 × 64 from (74, 70): a round top, straight sides, four scallops cut along the bottom.
        moveTo(74f, 96f)
        arcTo(Rect(74f, 70f, 126f, 122f), 180f, 180f, false)
        lineTo(126f, 134f)
        val w = 13f
        for (i in 0 until 4) {
            val x1 = 126f - i * w
            quadraticTo(x1 - w * .25f, 128f, x1 - w * .5f, 128.5f)
            quadraticTo(x1 - w * .75f, 128f, x1 - w, 134f)
        }
        close()
    }
}

private fun DrawScope.ghost(t: Float?) {
    drawRect(box(50f, 50f, 150f, 150f, 0f to Color(0xFF3B2A6B), 1f to Color(0xFF1C1438)), FACE_TL, FACE_SIZE)
    for ((x, y) in listOf(64f to 70f, 132f to 64f, 140f to 120f)) drawCircle(Color.White, .9f, Offset(x, y), .6f)
    val dy = if (t == null) -1f else 3f - 8f * swing(phase(t, 2.4f))
    drawOval(Color.Black, Offset(80f, 138f), Size(40f, 6f), alpha = .25f - dy * .01f)
    translate(0f, dy) {
        dotGlow(Offset(100f, 102f), 44f, Color(0xFFF5F1E8), .55f)
        drawPath(GHOST, Brush.verticalGradient(0f to Color.White, 1f to Color(0xFFDCD6EE), startY = 70f, endY = 134f))
        val open = blinkOf(t)
        eye(87f, 90f, 8f, 11f, open); eye(105f, 90f, 8f, 11f, open)
        drawCircle(Color(0xFF0B0C0F), 5f, Offset(100f, 111f))
        drawOval(Color(0xFFFF9EC2), Offset(80f, 104f), Size(7f, 3.5f), alpha = .5f); drawOval(Color(0xFFFF9EC2), Offset(113f, 104f), Size(7f, 3.5f), alpha = .5f)
    }
}

private val SLIME by lazy { svg("M68 134 C64 134 68 104 78 92 C86 82 114 82 122 92 C132 104 136 134 132 134 Z") }

private fun DrawScope.slime(t: Float?) {
    drawRect(box(50f, 50f, 150f, 150f, 0f to Color(0xFF1E3B2E), 1f to Color(0xFF0E2219)), FACE_TL, FACE_SIZE)
    val p = phase(t, 1.4f, still = 0f)
    val sx = 1f + .1f * swing(p); val sy = 1f - .12f * swing(p)
    drawOval(Color.Black, Offset(66f, 131f), Size(68f, 7f), alpha = .3f)
    withTransform({ scale(sx, sy, Offset(100f, 134f)) }) {
        drawPath(SLIME, Brush.radialGradient(0f to Color(0xFFE9FF9C), .55f to Color(0xFFA6D93A), 1f to Color(0xFF6FA81E), center = Offset(88f, 96f), radius = 48f))
        drawPath(SLIME, Color(0xFF4F7E12), style = Stroke(1f), alpha = .5f)
        drawOval(Color.White.copy(alpha = .7f), Offset(80f, 90f), Size(10f, 6f))
        val open = blinkOf(t)
        eye(85f, 103f, 9f, 12f, open); eye(106f, 103f, 9f, 12f, open)
        drawArc(Color(0xFF0B0C0F), 10f, 160f, false, Offset(92f, 112f), Size(16f, 9f), style = Stroke(3f, cap = StrokeCap.Round))
    }
}
