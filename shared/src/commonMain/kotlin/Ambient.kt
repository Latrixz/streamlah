package com.streamlah

import androidx.compose.animation.core.Animatable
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
    if (!t.posterHeaders.isNullOrEmpty() || signIn != null) {
        httpHeaders(NetworkHeaders.Builder().apply { t.posterHeaders?.forEach { (k, v) -> set(k, v) }; signIn?.forEach { (k, v) -> set(k, v) } }.build())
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
    LaunchedEffect(Unit) {
        snapshotFlow { latest() }.collectLatest { l ->
            if (l == null) return@collectLatest
            delay(if (out.value == null) 0 else if (l.full || l.centre) wait else 420) // the person is still moving
            // The plain light is a blur of five by four: a small picture is enough of it.
            val shape = if (l.full) l.screen?.takeIf { it.width > 0 && it.height > 0 }?.let { fit(it) } ?: IntSize(if (sharp) 1600 else 960, if (sharp) 900 else 540) else null
            val px = if (shape != null) maxOf(shape.width, shape.height) else if (l.wide) (if (sharp) (if (l.centre) 1440 else 1000) else (if (l.centre) 640 else 440)) else 96
            suspend fun get(art: String) = (SingletonImageLoader.get(context).execute(
                // A poster's own request headers are for its site alone.
                ImageRequest.Builder(context).apply { if (shape != null) { if (art == l.bare) data(art) else poster(l.title, art) } else if (art == l.or || l.or == null) poster(l.title, art) else data(art) }
                    // A full one comes at its own size where smaller than the screen, to be weighed against the others.
                    .apply { if (shape != null) size(shape.width, shape.height).precision(coil3.size.Precision.INEXACT) else size(px, px) }.scale(coil3.size.Scale.FILL).software().memoryCacheKey("ambient${shape ?: px}:$art").build(),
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
            out.value = withContext(Dispatchers.Default) { image.asSoftwareBitmap().let { if (shape != null) cover(it, shape.width, shape.height, l.clean) else bake(it, l.wide, sharp, l.wide && l.centre, l.start) }.uploaded() }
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

private fun bake(src: ImageBitmap, wide: Boolean, sharp: Boolean, centre: Boolean = false, start: Boolean = false): ImageBitmap {
    val W = if (!wide) 128 else if (sharp) 1440 else 640; val H = W * 9 / 16
    val smooth = Paint().apply { filterQuality = FilterQuality.Medium; isAntiAlias = true }
    // Down in steps: straight to 5x4 would sample single pixels.
    fun shrink(from: ImageBitmap, w: Int, h: Int) = ImageBitmap(w, h).also {
        Canvas(it).drawImageRect(from, IntOffset.Zero, IntSize(from.width, from.height), IntOffset.Zero, IntSize(w, h), smooth)
    }
    val tiny = listOf(96 to 96, 24 to 24, 5 to 4).fold(src) { b, (w, h) -> shrink(b, w, h) }
    val out = ImageBitmap(W, H)
    val c = Canvas(out)
    val size = Size(W.toFloat(), H.toFloat())
    fun fill(area: Rect, b: Brush) = c.drawRect(area, Paint().apply { shader = (b as ShaderBrush).createShader(size) })
    val all = Rect(0f, 0f, size.width, size.height)
    c.drawRect(all, Paint().apply { color = Ink.base })
    c.drawImageRect(tiny, IntOffset.Zero, IntSize(5, 4), IntOffset(-W / 8, -H / 3), IntSize(W * 5 / 4, H * 4 / 3), Paint().apply { filterQuality = FilterQuality.High; alpha = .5f })
    if (centre) {
        // The art itself across the width, its top third first (faces), melting downwards into the light.
        val h = H * 80 / 100
        val k = maxOf(W.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (W / k).toInt().coerceAtMost(src.width); val sh = (h / k).toInt().coerceAtMost(src.height)
        val area = Rect(0f, 0f, W.toFloat(), h.toFloat())
        c.saveLayer(area, Paint())
        c.drawImageRect(src, IntOffset((src.width - sw) / 2, ((src.height - sh) * .22f).toInt()), IntSize(sw, sh), IntOffset.Zero, IntSize(W, h), smooth)
        c.drawRect(area, Paint().apply { shader = (Brush.verticalGradient(0f to Color.Black, .5f to Color.Black, 1f to Color.Transparent, startY = 0f, endY = h.toFloat()) as ShaderBrush).createShader(size); blendMode = BlendMode.DstIn })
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
        c.restore()
    }
    fill(all, Brush.verticalGradient(0f to Color.Transparent, .5f to Ink.base.copy(alpha = .5f), .82f to Ink.base, startY = 0f, endY = size.height))
    if (centre) {
        // Behind the words, below the middle; and the top a little, for what is up there.
        if (start) fill(all, Brush.horizontalGradient(0f to Ink.base.copy(alpha = .72f), .3f to Ink.base.copy(alpha = .42f), .62f to Color.Transparent, startX = if (Lang.rtl) size.width else 0f, endX = if (Lang.rtl) 0f else size.width))
        else fill(all, Brush.radialGradient(0f to Ink.base.copy(alpha = .62f), .55f to Ink.base.copy(alpha = .3f), 1f to Color.Transparent, center = androidx.compose.ui.geometry.Offset(W / 2f, H * .42f), radius = W * .4f))
        fill(all, Brush.verticalGradient(0f to Ink.base.copy(alpha = .35f), .2f to Color.Transparent, startY = 0f, endY = size.height))
    } else fill(all, Brush.horizontalGradient(0f to Ink.base.copy(alpha = .8f), .4f to Ink.base.copy(alpha = .4f), .75f to Color.Transparent, startX = if (Lang.rtl) size.width else 0f, endX = if (Lang.rtl) 0f else size.width))
    return out
}

@Composable
fun Modifier.ambient(picture: State<ImageBitmap?>): Modifier = drawBehind(ambientLight(picture))

/** What [ambient] draws, for glass over such a page to be over it too ([LocalPageGround]). */
@Composable
fun ambientLight(picture: State<ImageBitmap?>): androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit {
    val still = LocalStore.current.light
    val time = if (LocalStore.current.platform.isTv) 420 else 620
    val shown = remember { mutableStateOf<ImageBitmap?>(null) }
    val before = remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(picture) {
        snapshotFlow { picture.value }.collect { next ->
            if (next == null) return@collect
            before.value = shown.value; shown.value = next
            if (still) before.value = null else { fade.snapTo(0f); fade.animateTo(1f, tween(time)); before.value = null }
        }
    }
    return remember(still) { {
        val size = IntSize(this.size.width.toInt(), this.size.height.toInt())
        val a = fade.value
        val old = before.value; val new = shown.value
        if (old == null && (new == null || a < 1f)) { if (Ink.glass) glassLight() else drawRect(Ink.base) }
        // Covering the window, not stretched to its shape: its edges trimmed, its top kept (faces), [grow] more around its middle.
        fun covered(it: ImageBitmap, grow: Float, alpha: Float, quality: FilterQuality) {
            val k = maxOf(size.width.toFloat() / it.width, size.height.toFloat() / it.height)
            val w0 = it.width * k; val h0 = it.height * k; val w = (w0 * (1f + grow)).toInt(); val h = (h0 * (1f + grow)).toInt()
            drawImage(it, dstOffset = IntOffset(((size.width - w) / 2f).toInt(), ((h0 - h) / 2f).toInt()), dstSize = IntSize(w, h), alpha = alpha, filterQuality = quality)
        }
        old?.let { covered(it, 0f, 1f, FilterQuality.Low) }
        // A picture settles as it comes; a plain light only comes.
        new?.let { covered(it, if (old != null && it.width >= 640) (1f - a) * (1f - a) * .035f else 0f, a, if (it.width >= 960) FilterQuality.Medium else FilterQuality.Low) }
    } }
}
