package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** A picture asked for far bigger than a screen needs, from a site that makes it at the size asked ("…jpg@w=3840"): asked at 1080 wide.
 *  DramaBox's (as DramaExpress gives them) failed at 3840, its server taking too long to make one that big. */
fun smallerPicture(url: String): String? = pictureWidth.find(url)?.takeIf { it.groupValues[1].toInt() > 1080 }?.let { url.replaceRange(it.range, "@w=1080") }
private val pictureWidth = Regex("@w=(\\d{4,})(?=$|[&,_?])")
/**
 * The whole picture a site's small copy was made from, where its address says how: WordPress's "cover-175x238.jpg" (manga sites
 * built on Madara give those as covers, blurred on any screen), Jetpack's "…jpg?resize=165,225" (asked at 720 wide). Tried first,
 * the small one where it isn't there. Not a GIF's: those are moving, and many megabytes whole.
 */
fun wholePicture(url: String): String? {
    jetpackSize.find(url)?.takeIf { url.contains(".wp.com/") }?.let { m -> return url.replaceRange(m.groups[1]!!.range, "w=720") }
    return wpSize.find(url)?.takeIf { it.groupValues[1].toInt() <= 500 }?.let { url.removeRange(it.range) }
}
private val wpSize = Regex("-(\\d{2,4})x\\d{2,4}(?=\\.(?:jpe?g|png|webp|avif)(?:$|\\?))", RegexOption.IGNORE_CASE)
private val jetpackSize = Regex("[?&]((?:resize|fit)=\\d+(?:,|%2C)\\d+)", RegexOption.IGNORE_CASE)

object SmallerPictureMapper : coil3.map.Mapper<String, String> { override fun map(data: String, options: coil3.request.Options): String? = smallerPicture(data) }

fun ImageRequest.Builder.poster(t: Title, url: String? = t.poster) = apply {
    data(url)
    // And the sign-in of the server it is on, where its extension gives one only when turned away (Komga's: [SignIns]).
    val signIn = url?.let(SignIns::of)
    val headers = t.posterHeaders?.ifEmpty { null } ?: url?.let(OwnPictures::headersOf)
    if (headers != null || signIn != null) {
        httpHeaders(NetworkHeaders.Builder().apply { headers?.forEach { (k, v) -> set(k, v) }; signIn?.forEach { (k, v) -> set(k, v) } }.build())
    }
}

/**
 * The room's light: the title's poster, shrunk to a blur and shaded into the ink, baked once into one tiny opaque picture.
 * Drawing it is a single stretched quad: no blur, no gradient and no layer per frame.
 */
/** What lights the room: the title (for its request headers), the picture, and whether the picture itself shows. */
@Immutable data class Light(val title: Title, val art: String, val wide: Boolean, /** Over the whole screen, dark enough to read on. */ val full: Boolean = false, /** Where [art] isn't there. */ val or: String? = null, /** The same, [art] still asked for as the title's own pictures are. */ val spare: String? = null, /** A [full] one's screen in pixels: made at its shape and size, not stretched to it. */ val screen: IntSize? = null,
    /** A [full] one's other pictures, tried in turn where [art] is too small for the screen: the first that is big enough, else the biggest. */ val more: List<String> = emptyList(),
    /** Of these, the one asked for without the title's request headers (not of its site). */ val bare: String? = null,
    /** A [wide] one behind words down the middle (Home's banner): the art across the whole width, darker in the middle below. */ val centre: Boolean = false,
    /** A [centre] one whose words are at the start (a phone on its side, a tablet): darker there, the rest of the picture clear. */ val start: Boolean = false,
    /** A [full] one as it is: what lies over it brings its own shade. */ val clean: Boolean = false)

/** [light] is read outside composition: a new one swaps the picture and rebuilds nothing. */
@Composable
fun rememberAmbient(light: () -> Light?): State<ImageBitmap?> {
    val context = LocalPlatformContext.current
    val out = remember { mutableStateOf<ImageBitmap?>(null) }
    val latest by rememberUpdatedState(light)
    // A computer's window is large and near.
    val sharp = LocalStore.current.platform.hasWindow
    // A remote passes over many on its way; a hand or a mouse means the one it turned to.
    val wait = if (LocalStore.current.platform.isTv) 240L else 140L
    // The picture last loaded: another look chosen paints it again at once, without asking for it.
    val had = remember { arrayOfNulls<Any>(2) }
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(latest(), Ink.lit, Ink.base) }.collectLatest { (l, look, _) ->
            if (l == null) return@collectLatest
            // No light: a picture shown itself (a wide page's art) still is; else the page's plain ground.
            if (look.look == LightLook.Off && !l.wide && !l.full) { out.value = null; return@collectLatest }
            had[1]?.takeIf { had[0] == l && !l.full }?.let { src -> delay(16); out.value = withContext(Dispatchers.Default) { bake(src as ImageBitmap, l.wide, sharp, l.wide && l.centre, l.start, look).uploaded() }; return@collectLatest }
            delay(if (out.value == null) 0 else if (l.full || l.centre) wait else 420) // the person is still moving
            // The plain light is a blur of five by four: a small picture is enough of it.
            val shape = if (l.full) l.screen?.takeIf { it.width > 0 && it.height > 0 }?.let { fit(it) } ?: IntSize(if (sharp) 1600 else 960, if (sharp) 900 else 540) else null
            val px = if (shape != null) maxOf(shape.width, shape.height) else if (l.wide) (if (sharp) (if (l.centre) 1440 else 1000) else (if (l.centre) 640 else 440)) else 96
            suspend fun get(art: String) = (SingletonImageLoader.get(context).execute(
                // A poster's own request headers are for its site alone.
                ImageRequest.Builder(context).apply { if (shape != null) { if (art == l.bare) data(art) else poster(l.title, art) } else if (art == l.or || l.or == null) poster(l.title, art) else data(art) }
                    // A full one comes at its own size where smaller than the screen, to be weighed against the others.
                    .apply { if (shape != null) size(shape.width, shape.height).precision(coil3.size.Precision.INEXACT)
                        // Nor is a small one made larger as it is read: that is done in hard squares (a cover of 256 behind a whole window). [bake] stretches it smoothly.
                        else size(px, px).precision(coil3.size.Precision.INEXACT) }.scale(coil3.size.Scale.FILL).software().memoryCacheKey("ambient${shape ?: px}:$art").build(),
            ) as? SuccessResult)?.image
            val image = if (shape != null) {
                // How far each would be blown up to cover the screen: the first at most half again, else the least.
                var best: coil3.Image? = null; var least = Float.MAX_VALUE
                for (art in (listOf(l.art) + l.more).distinct()) {
                    val got = sharper(art, shape.width)?.let { get(it) } ?: get(art) ?: continue
                    val k = maxOf(shape.width.toFloat() / got.width, shape.height.toFloat() / got.height)
                    if (k < least) { best = got; least = k }
                    if (k <= 1.5f) break
                }
                best ?: return@collectLatest
            } else get(l.art) ?: (l.or ?: l.spare)?.let { get(it) } ?: return@collectLatest
            out.value = withContext(Dispatchers.Default) { image.asSoftwareBitmap().let { if (shape != null) cover(it, shape.width, shape.height, l.clean) else run { had[0] = l; had[1] = it; bake(it, l.wide, sharp, l.wide && l.centre, l.start, look) } }.uploaded() }
        }
    }
    return out
}

@Composable
fun rememberAmbient(title: Title?, wide: Boolean, art: String? = title?.poster): State<ImageBitmap?> =
    rememberAmbient { if (title != null && art != null) Light(title, art, wide) else null }

/** A picture from a site that makes it at the size asked (TMDB's "/t/p/w500/", metahub's episodes' "w780.jpg"), asked big enough for a screen [wide] pixels across: 1280, its original beyond that. */
fun sharper(url: String, wide: Int): String? {
    val big = if (wide > 1400) "original" else "w1280"
    tmdbSize.find(url)?.let { m -> return if (m.groupValues[1] == big) null else url.replaceRange(m.groups[1]!!.range, big) }
    metahubEpisode.find(url)?.let { m -> return if (m.groupValues[1] == big) null else url.replaceRange(m.groups[1]!!.range, big) }
    return wholePicture(url)
}
private val tmdbSize = Regex("image\\.tmdb\\.org/t/p/(w\\d+|original)/")
private val metahubEpisode = Regex("episodes\\.metahub\\.space/.+/(w\\d+|original)\\.jpg$")

/** A screen's size, its longest side at most 2560: drawn on it nearly one to one, never stretched. */
private fun fit(screen: IntSize): IntSize {
    val k = minOf(1f, 2560f / maxOf(screen.width, screen.height))
    return IntSize((screen.width * k).toInt().coerceAtLeast(1), (screen.height * k).toInt().coerceAtLeast(1))
}

/** The art from edge to edge at the screen's own shape, shaded only where the words are, so it stays bright. Of a poster, the part a little below its top, where faces are. */
private fun cover(src: ImageBitmap, W: Int, H: Int, clean: Boolean = false): ImageBitmap {
    val out = ImageBitmap(W, H); val c = Canvas(out); val size = Size(W.toFloat(), H.toFloat()); val all = Rect(0f, 0f, size.width, size.height)
    val k = maxOf(W.toFloat() / src.width, H.toFloat() / src.height)
    val sw = (W / k).toInt().coerceIn(1, src.width); val sh = (H / k).toInt().coerceIn(1, src.height)
    c.drawRect(all, Paint().apply { color = Ink.base })
    c.drawImageRect(src, IntOffset((src.width - sw) / 2, ((src.height - sh) * .24f).toInt()), IntSize(sw, sh), IntOffset.Zero, IntSize(W, H), Paint().apply { filterQuality = FilterQuality.High; isAntiAlias = true })
    if (clean) return out
    fun fill(b: Brush) = c.drawRect(all, Paint().apply { shader = (b as ShaderBrush).createShader(size) })
    // Behind the words and the streams, in the middle: a shade that fades out well before the edges.
    c.drawRect(all, Paint().apply { color = Ink.base.copy(alpha = .12f) })
    fill(Brush.radialGradient(0f to Ink.base.copy(alpha = .62f), .55f to Ink.base.copy(alpha = .3f), 1f to Color.Transparent, center = androidx.compose.ui.geometry.Offset(W / 2f, H * .55f), radius = maxOf(W, H) * .5f))
    fill(Brush.verticalGradient(0f to Ink.base.copy(alpha = .25f), .22f to Color.Transparent, .6f to Color.Transparent, 1f to Ink.base.copy(alpha = .6f), startY = 0f, endY = size.height))
    return out
}

/** The picture as a page is lit with it: [LightLook.Soft] as it always was; else as [look]'s dials have it, with the art's own shades kept to the art, for the light to reach further down. */
internal fun bake(src: ImageBitmap, wide: Boolean, sharp: Boolean, centre: Boolean = false, start: Boolean = false, look: PageLight = PageLight()): ImageBitmap {
    val made = if (look.look == LightLook.Soft) null else LightMade(look.dials); val off = look.look == LightLook.Off
    val W = if (!wide) 128 else if (sharp) 1440 else 640; val H = W * 9 / 16
    val smooth = Paint().apply { filterQuality = FilterQuality.Medium; isAntiAlias = true }
    // Down in steps: straight to 5x4 would sample single pixels.
    fun shrink(from: ImageBitmap, w: Int, h: Int) = ImageBitmap(w, h).also {
        Canvas(it).drawImageRect(from, IntOffset.Zero, IntSize(from.width, from.height), IntOffset.Zero, IntSize(w, h), smooth)
    }
    val tiny = listOf(96 to 96, 24 to 24, if (made == null) 5 to 4 else made.across to made.down).fold(src) { b, (w, h) -> shrink(b, w, h) }
    val out = ImageBitmap(W, H)
    val c = Canvas(out)
    val size = Size(W.toFloat(), H.toFloat())
    fun fill(area: Rect, b: Brush) = c.drawRect(area, Paint().apply { shader = (b as ShaderBrush).createShader(size) })
    val all = Rect(0f, 0f, size.width, size.height)
    c.drawRect(all, Paint().apply { color = Ink.base })
    if (made == null) c.drawImageRect(tiny, IntOffset.Zero, IntSize(5, 4), IntOffset(-W / 8, -H / 3), IntSize(W * 5 / 4, H * 4 / 3), Paint().apply { filterQuality = FilterQuality.High; alpha = .5f })
    else if (!off) {
        // Each piece of the small light by itself, never too bright for words: nothing between two of them is brighter than they are.
        val px = IntArray(made.across * made.down); tiny.readPixels(px)
        val spots = ImageBitmap(made.across, made.down); val pc = Canvas(spots); val base = Ink.base; val light = Ink.light
        for (y in 0 until made.down) for (x in 0 until made.across)
            pc.drawRect(Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f), Paint().apply { isAntiAlias = false; color = lit(Color(px[y * made.across + x]).copy(alpha = 1f), base, light, made) })
        c.drawImageRect(spots, IntOffset.Zero, IntSize(made.across, made.down), IntOffset(-W / 8, -H / 5), IntSize(W * 5 / 4, H * 7 / 5), Paint().apply { filterQuality = FilterQuality.High })
        fill(all, Brush.verticalGradient(0f to Color.Transparent, made.half to Ink.base.copy(alpha = made.middle), made.whole to Ink.base.copy(alpha = made.foot), 1f to Ink.base.copy(alpha = made.foot), startY = 0f, endY = size.height))
        if (!wide) fill(all, Brush.horizontalGradient(0f to Ink.base.copy(alpha = .8f * made.aside), .4f to Ink.base.copy(alpha = .4f * made.aside), .75f to Color.Transparent, startX = if (Lang.rtl) size.width else 0f, endX = if (Lang.rtl) 0f else size.width))
    }
    // The shade over the art, as Soft has it over all of the picture: here the art itself fades by as much, and the light under it shows.
    fun fades(area: Rect) { if (made != null) c.drawRect(area, Paint().apply { shader = (Brush.verticalGradient(0f to Color.Black, .5f to Color.Black.copy(alpha = .5f), .82f to Color.Transparent, startY = 0f, endY = size.height) as ShaderBrush).createShader(size); blendMode = BlendMode.DstIn }) }
    if (centre) {
        // The art itself across the width, its top third first (faces), melting downwards into the light.
        val h = H * 80 / 100
        val k = maxOf(W.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (W / k).toInt().coerceAtMost(src.width); val sh = (h / k).toInt().coerceAtMost(src.height)
        val area = Rect(0f, 0f, W.toFloat(), h.toFloat())
        c.saveLayer(area, Paint())
        c.drawImageRect(src, IntOffset((src.width - sw) / 2, ((src.height - sh) * .22f).toInt()), IntSize(sw, sh), IntOffset.Zero, IntSize(W, h), smooth)
        c.drawRect(area, Paint().apply { shader = (Brush.verticalGradient(0f to Color.Black, .5f to Color.Black, 1f to Color.Transparent, startY = 0f, endY = h.toFloat()) as ShaderBrush).createShader(size); blendMode = BlendMode.DstIn })
        fades(area)
        c.restore()
    } else if (wide) {
        // The art itself on the right, its top third first (faces), melting into the light.
        val rtl = Lang.rtl; val from = W * 42 / 100; val left = if (rtl) 0 else from; val w = W - from; val h = H * 74 / 100
        val k = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (w / k).toInt().coerceAtMost(src.width); val sh = (h / k).toInt().coerceAtMost(src.height)
        val area = Rect(left.toFloat(), 0f, (left + w).toFloat(), h.toFloat())
        c.saveLayer(area, Paint())
        c.drawImageRect(src, IntOffset((src.width - sw) / 2, ((src.height - sh) * .22f).toInt()), IntSize(sw, sh), IntOffset(left, 0), IntSize(w, h), smooth)
        fun melt(b: Brush) = c.drawRect(area, Paint().apply { shader = (b as ShaderBrush).createShader(size); blendMode = BlendMode.DstIn })
        melt(Brush.horizontalGradient(0f to Color.Transparent, .35f to Color.Black.copy(alpha = .35f), .8f to Color.Black.copy(alpha = .9f), startX = if (rtl) w.toFloat() else left.toFloat(), endX = if (rtl) 0f else W.toFloat()))
        melt(Brush.verticalGradient(0f to Color.Black, .45f to Color.Black, 1f to Color.Transparent, startY = 0f, endY = h.toFloat()))
        fades(area)
        c.restore()
    }
    if (made == null) fill(all, Brush.verticalGradient(0f to Color.Transparent, .5f to Ink.base.copy(alpha = .5f), .82f to Ink.base, startY = 0f, endY = size.height))
    if (centre) {
        // Behind the words, below the middle; and the top a little, for what is up there.
        if (start) fill(all, Brush.horizontalGradient(0f to Ink.base.copy(alpha = .72f), .3f to Ink.base.copy(alpha = .42f), .62f to Color.Transparent, startX = if (Lang.rtl) size.width else 0f, endX = if (Lang.rtl) 0f else size.width))
        else fill(all, Brush.radialGradient(0f to Ink.base.copy(alpha = .62f), .55f to Ink.base.copy(alpha = .3f), 1f to Color.Transparent, center = androidx.compose.ui.geometry.Offset(W / 2f, H * .42f), radius = W * .4f))
        fill(all, Brush.verticalGradient(0f to Ink.base.copy(alpha = .35f), .2f to Color.Transparent, startY = 0f, endY = size.height))
    } else if (made == null || wide) fill(all, Brush.horizontalGradient(0f to Ink.base.copy(alpha = .8f * (made?.aside?.coerceAtLeast(.6f) ?: 1f)), .4f to Ink.base.copy(alpha = .4f * (made?.aside?.coerceAtLeast(.6f) ?: 1f)), .75f to Color.Transparent, startX = if (Lang.rtl) size.width else 0f, endX = if (Lang.rtl) 0f else size.width))
    return out
}

@Composable
fun Modifier.ambient(picture: State<ImageBitmap?>): Modifier = drawBehind(ambientLight(picture))

/** A light on a page, and how far it has come in. */
private class LightLayer(val image: ImageBitmap, seen: Float) { val seen = Animatable(seen) }
/** No more at once than these: pages turned faster than they fade. */
private const val MOST_LIGHTS = 5

/** What [ambient] draws, for glass over such a page to be over it too ([LocalPageGround]). */
@Composable
fun ambientLight(picture: State<ImageBitmap?>, /** Settings', where a dial is turned: at once. */ quick: Boolean = false): androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit {
    val still = LocalStore.current.light
    val tv = LocalStore.current.platform.isTv; val time = if (quick) 300 else if (tv) 420 else 900
    // Each light comes in over those before it, which go on coming in beneath: one that comes while another does starts at once, and nothing jumps.
    // A TV draws no more than two at a time: there the next waits for the last.
    val layers = remember { mutableStateListOf<LightLayer>() }
    LaunchedEffect(picture) {
        val scope = this
        snapshotFlow { picture.value }.collect { next ->
            if (next == null) { if (Ink.lit.look == LightLook.Off) layers.clear(); return@collect }
            if (layers.lastOrNull()?.image === next) return@collect
            if (still) { layers.clear(); layers += LightLayer(next, 1f); return@collect }
            val new = LightLayer(next, 0f); layers += new; if (layers.size > MOST_LIGHTS) layers.removeAt(0)
            suspend fun come() { new.seen.animateTo(1f, tween(time, easing = EaseInOutSine)); val i = layers.indexOf(new); if (i > 0) layers.removeRange(0, i) }
            if (tv) come() else scope.launch { come() }
        }
    }
    // Drifting from side to side, slowly: only the plain light (a page's own art stays), where all may move and the app is in sight. About 20 times a second.
    val drift = remember { mutableFloatStateOf(0f) }
    val moves = Ink.lit.dials.move; val may = LocalStore.current.drifts
    LaunchedEffect(moves, may) {
        if (moves == 0 || !may) { drift.floatValue = 0f; return@LaunchedEffect }
        var last = -1L; var at = 0f
        while (true) { withFrameNanos { now -> if (last >= 0) at += ((now - last) / 1e9f).coerceAtMost(.2f) * (.12f + .28f * moves / 100f); last = now }; drift.floatValue = at; delay(45) }
    }
    val sway = if (may) .05f + .13f * moves / 100f else 0f
    return remember(still, sway, moves) { {
        val size = IntSize(this.size.width.toInt(), this.size.height.toInt())
        val lowest = layers.firstOrNull()
        if (lowest == null || lowest.seen.value < 1f) { if (Ink.glass) glassLight() else drawRect(Ink.base) }
        // Covering the window, not stretched to its shape: its edges trimmed, its top kept (faces), [grow] more around its middle.
        fun covered(it: ImageBitmap, grow: Float, alpha: Float, quality: FilterQuality) {
            val k = maxOf(size.width.toFloat() / it.width, size.height.toFloat() / it.height)
            val w0 = it.width * k; val h0 = it.height * k; val w = (w0 * (1f + grow)).toInt(); val h = (h0 * (1f + grow)).toInt()
            // The plain light a little larger than the window, for it to drift without an edge coming in.
            if (moves > 0 && sway > 0f && it.width < 400) {
                val t = drift.floatValue; val ww = (w0 * (1f + sway * 2)).toInt(); val hh = (h0 * (1f + sway * .8f)).toInt()
                return drawImage(it, dstOffset = IntOffset(((size.width - ww) / 2f + kotlin.math.sin(t) * w0 * sway * .95f).toInt(), (-(hh - h0) * (.5f + .45f * kotlin.math.sin(t * .63f))).toInt()), dstSize = IntSize(ww, hh), alpha = alpha, filterQuality = quality)
            }
            drawImage(it, dstOffset = IntOffset(((size.width - w) / 2f).toInt(), ((h0 - h) / 2f).toInt()), dstSize = IntSize(w, h), alpha = alpha, filterQuality = quality)
        }
        layers.forEachIndexed { i, x -> val a = x.seen.value
            // A picture settles as it comes; a plain light only comes.
            covered(x.image, if (i > 0 && x.image.width >= 640) (1f - a) * (1f - a) * .035f else 0f, a, if (x.image.width >= 960 && i == layers.lastIndex) FilterQuality.Medium else FilterQuality.Low) }
    } }
}
