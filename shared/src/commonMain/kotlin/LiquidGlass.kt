package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.ceil

/*
 * Liquid glass (Discord: genome; the owner chose "Frosted" of liquid-glass-bars.html): what lies behind a bar is really blurred, and bent
 * along the bar's edges. Only with the Glass theme or Liquid glass on (Settings, Appearance, Liquid glass), as [Ink.glassAs] has it. The page is kept as it is drawn ([keptBehind]), and glass laid over it
 * draws the part beneath itself again, through [glassEffect]. Glass that is part of the page itself has nothing kept to draw: it stays the
 * tint it was ([glassy]), as does all of it where graphics are light, on a TV and on Android before 12. Android 12 blurs without bending.
 */

private val BLUR = 11.dp
private val FROST = 36.dp
/** How far in from its edge the glass bends, and by how much at most. */
private val BEND = 13.dp
private val BENT_BY = 16.dp
private val PLAIN: DrawScope.() -> Unit = { glassLight() }
private const val VIVID = 1.6f

/** The page that glass is laid over, as it was last drawn. */
@Stable
class Behind(internal val page: GraphicsLayer, /** The glass is beside this page, not over it (a computer's rail): the page goes on beneath it, mirrored at its edge. What both lie on is this one's ground. */ internal val beside: Behind? = null) {
    /** What the page itself lies on, where that isn't part of it. */
    internal var ground: DrawScope.() -> Unit by mutableStateOf(PLAIN)
    /** How many pieces of glass are in sight over it: with none, nothing is kept. */
    internal var seen by mutableIntStateOf(0)
    internal var at by mutableStateOf(Offset.Zero)
    internal var size by mutableStateOf(IntSize.Zero)
}

/** What the glass here lies over. Given only to what is drawn over the page, never to the page: glass can't draw a page it is itself in. */
val LocalBehind = staticCompositionLocalOf<Behind?> { null }

/** What a piece of glass is made of: how blurred, bent at its edges or not (how far in, and by how much), its tint, how bright its rim, and how rich the colours behind it. */
@Immutable
data class GlassKind(val blur: Dp, val bends: Boolean, val tint: Color, val rim: Float, val vivid: Float = VIVID, val bend: Dp = BEND, val by: Dp = BENT_BY)

/** The theme's colour under a glass's words, with some of the glass's own colour where it has one. */
private fun glassTint(d: GlassDials): Color = lit(Ink.panel).let { own -> d.colour(Ink.pandan)?.let { mixed(own, it, if (Ink.light) .25f else .3f) } ?: own }
/** A dark theme's colour with light in it: as it was, glass over a dark page looked black (Discord, KnightX). */
private fun lit(c: Color): Color = if (Ink.light) c else mixed(c, Color.White, .1f)

/**
 * A bar's or a button's: clear enough to see what goes by beneath. [of]: its tint's colour (a cover's), else the theme's. Thicker on a light theme: its dark icons were lost over a dark poster.
 * As the person has it ([Ink.glassAs]); each dial at its middle is the glass there was before there were any.
 */
fun barGlass(of: Color? = null, d: GlassDials = Ink.glassAs.dials): GlassKind = Ink.light.let { l ->
    val half = if (l) (if (of == null) .72f else .75f) else if (of == null) .42f else .55f
    GlassKind(BLUR * (d.blur / 50f), true, (of ?: glassTint(d)).copy(alpha = d.veil(half)), ((if (l) .95f else .5f) * d.rim / 50f).coerceAtMost(1f), VIVID * d.rich / 100f, BEND * (d.bend / 50f).coerceIn(.5f, 1.5f), BENT_BY * (d.bend / 50f)) }
/** A menu's or a sheet's: frosted, for there is much to read on it; how clear the glass is set changes it only a little. */
fun sheetGlass(): GlassKind = Ink.light.let { l -> val d = Ink.glassAs.dials; val half = if (l) .9f else .7f
    GlassKind(FROST * (.5f + d.blur / 100f), false, glassTint(d).copy(alpha = (half - (d.clear - 50) / 50f * (if (l) .08f else .14f)).coerceAtMost(.97f)), ((if (l) .7f else .4f) * d.rim / 50f).coerceAtMost(1f), VIVID * d.rich / 100f) }

/** What a menu or a dialog lies on: [Ink.panel]; with glass on frosted where the page behind it is kept ([LocalBehind]), else a thick pane. */
@Composable
fun Modifier.panelled(shape: Shape): Modifier = LocalBehind.current?.let { then(LiquidGlass(it, shape, sheetGlass())) } ?: thickPane(shape)

/** What the pages here lie on, where it isn't the plain light of glass: Home's and Explore's picture of light ([ambient]). */
val LocalPageGround = compositionLocalOf<(DrawScope.() -> Unit)?> { null }

/** Blurred, more vivid, and bent at the edges of a [size] of glass with corners of [corner], which has [pad] of the page around it. None where a device can't. */
expect fun glassEffect(blur: Float, vivid: Float, size: Size, corner: Float, pad: Float, bend: Float, by: Float): RenderEffect?
/** Whether [glassEffect] gives anything here. */
expect val glassBlurs: Boolean
/** Whether it bends it at the edges too (Android from 13). */
expect val glassBends: Boolean
/** How large the page is drawn again to be blurred, of its size: smaller costs a phone far less, and the blur hides it. */
expect val glassScale: Float

/** For a page with glass over it; none where the glass is only a tint. */
@Composable
fun rememberBehind(/** [Behind.beside]. */ beside: Behind? = null): Behind? {
    val store = LocalStore.current
    if (!glassBlurs || !Ink.glass || store.light || store.platform.isTv) return null
    val page = rememberGraphicsLayer()
    val ground = LocalPageGround.current
    // One and the same for as long as the page is there: another ground (another tab) is only told to it.
    return remember(page, beside) { Behind(page, beside) }.also { SideEffect { it.ground = ground ?: PLAIN } }
}

/** The page is drawn as ever, and kept for the glass over it; only while glass is in sight over it (not while a dock hides, or no sheet is open), as it costs each frame. */
fun Modifier.keptBehind(behind: Behind?): Modifier = if (behind == null) this else
    onGloballyPositioned { behind.at = it.positionInRoot(); behind.size = it.size }.drawWithContent {
        if (behind.seen == 0) { drawContent(); return@drawWithContent }
        behind.page.record { this@drawWithContent.drawContent() }
        drawLayer(behind.page)
    }

internal data class LiquidGlass(val behind: Behind, val shape: Shape, val kind: GlassKind) : ModifierNodeElement<LiquidGlassNode>() {
    override fun create() = LiquidGlassNode(behind, shape, kind)
    override fun update(node: LiquidGlassNode) { node.over(behind); node.shape = shape; node.kind = kind; node.forget(); node.invalidateDraw() }
}

internal class LiquidGlassNode(private var behind: Behind, var shape: Shape, var kind: GlassKind) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {
    private var at by mutableStateOf(Offset.Zero)
    private var soft: GraphicsLayer? = null
    private var madeFor: Any? = null
    fun forget() { madeFor = null }

    /** Counted in [Behind.seen]. */
    private var counted = false
    private fun count(on: Boolean) { if (on != counted) { counted = on; behind.seen += if (on) 1 else -1 } }
    fun over(b: Behind) { if (b !== behind) { val was = counted; count(false); behind = b; count(was) } }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        at = coordinates.positionInRoot()
        val y = at.y - behind.at.y
        // The page may not have been placed yet: then it is taken as in sight.
        count(coordinates.size.height > 0 && (behind.size.height == 0 || y < behind.size.height) && y + coordinates.size.height > 0)
    }
    override fun onDetach() { count(false); soft?.let { requireGraphicsContext().releaseGraphicsLayer(it) }; soft = null; madeFor = null }

    override fun ContentDrawScope.draw() {
        if (size.minDimension <= 0f) { drawContent(); return }
        val off = at - behind.at; val ground = behind.size.toSize(); val page = behind.page
        // Out of sight, as a dock is while the page scrolls: nothing to blur.
        if (off.y >= ground.height || off.y + size.height <= 0f) { drawContent(); return }
        val outline = shape.createOutline(size, layoutDirection, this)
        val whole = Path().apply { addOutline(outline) }
        val blur = kind.blur.toPx()
        // Room around it, for the blur to take in what is just beyond its edges.
        val pad = ceil(blur * 2)
        // Much blurred, a phone draws it smaller still.
        val k = if (glassScale < 1f && !kind.bends) glassScale / 2 else glassScale
        val layer = soft ?: requireGraphicsContext().createGraphicsLayer().also { soft = it }
        val made = Triple(if (kind.bends) size else null, density, kind)
        if (madeFor != made) {
            val corner = ((shape as? RoundedCornerShape)?.topStart?.toPx(size, this) ?: 0f).coerceAtMost(size.minDimension / 2)
            layer.renderEffect = glassEffect(blur * k, kind.vivid, size * k, corner * k, pad * k, if (kind.bends) kind.bend.toPx() * k else 0f, if (kind.bends) kind.by.toPx() * k else 0f); madeFor = made
        }
        layer.record(size = IntSize(ceil((size.width + pad * 2) * k).toInt(), ceil((size.height + pad * 2) * k).toInt())) {
            drawRect(Ink.base)
            scale(k, k, Offset.Zero) { translate(pad - off.x, pad - off.y) {
                // The page has no ground of its own: what it lies on, as large as it is.
                val was = drawContext.size; val all = behind.beside
                if (all == null) { drawContext.size = ground; behind.ground(this) }
                else translate(all.at.x - behind.at.x, all.at.y - behind.at.y) { drawContext.size = all.size.toSize(); behind.ground(this) }
                drawContext.size = was
                drawLayer(page)
                if (all != null) scale(-1f, 1f, Offset(if (off.x < ground.width / 2) 0f else ground.width, 0f)) { drawLayer(page) }
            } }
        }
        clipPath(whole) {
            translate(-pad, -pad) { scale(1 / k, 1 / k, Offset.Zero) { drawLayer(layer) } }
            drawRect(kind.tint)
        }
        // Lit from the top left, and a little where the light leaves it at the bottom right.
        val lit = kind.rim
        // A sheet's only at its top: it ends at the screen's own edges.
        val rim = if (kind.bends) Brush.linearGradient(listOf(Color.White.copy(alpha = lit), Color.White.copy(alpha = lit * .25f), Color.White.copy(alpha = lit * .7f)), Offset.Zero, Offset(size.width, size.height))
            else Brush.verticalGradient(listOf(Color.White.copy(alpha = lit), Color.White.copy(alpha = lit * .12f)), 0f, minOf(size.height, 90.dp.toPx()))
        clipPath(whole) { drawOutline(outline, rim, style = Stroke(2.dp.toPx())) }
        drawContent()
    }
}

/** Bends the page along the glass's edge, more the nearer to it, as a rounded edge of glass does. */
internal const val BENDS = """
uniform shader page;
uniform float2 size;
uniform float pad;
uniform float corner;
uniform float bend;
uniform float by;
half4 main(float2 p) {
    float2 h = size * 0.5;
    float2 c = p - float2(pad) - h;
    float2 q = abs(c) - (h - float2(corner));
    float far = length(max(q, float2(0.0)));
    float d = far + min(max(q.x, q.y), 0.0) - corner;
    if (d <= -bend || d > 0.0) { return page.eval(p); }
    float2 n = float2(0.0, 1.0);
    if (q.x > 0.0 && q.y > 0.0) { n = q / max(far, 0.001); } else if (q.x > q.y) { n = float2(1.0, 0.0); }
    float t = 1.0 + d / bend;
    return page.eval(p - n * sign(c) * (1.0 - sqrt(max(0.0, 1.0 - t * t))) * by);
}
"""
