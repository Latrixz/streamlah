package com.streamlah

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.*
import com.streamlah.res.*
import org.jetbrains.compose.resources.Font
import kotlin.math.*

/*
 * Music's player's looks ([PlayerLook]) drawn: the ground behind the whole of it ([LookGround]), what stands for the cover ([LookCoverArt]),
 * the words on the cover's page, and what they are written in ([Dressed]). What turns or drifts does so only while the song plays, is in
 * sight and the device draws freely ([RecordTurn]); each is drawn from how far the song is, so it stands right when still.
 */

/** What is written on the player's look, and what a button in that ink says; null in the app's own colours. */
@Immutable internal class NowInk(val ink: Color, val on: Color, val lit: Color, /** Its buttons are squares ([PlayerLook.Pixels]). */ val square: Boolean = false, /** Play is an outline ([PlayerLook.Quiet]). */ val lined: Boolean = false, /** Its lines are a thick pen's ([PlayerLook.Comic]). */ val thick: Boolean = false)
internal val LocalNow = staticCompositionLocalOf<NowInk?> { null }
internal val nowInk: Color @Composable get() = LocalNow.current?.ink ?: Ink.ivory
internal val nowOn: Color @Composable get() = LocalNow.current?.on ?: Ink.base
internal val nowLit: Color @Composable get() = LocalNow.current?.lit ?: Ink.pandan

/** [content] in the look's inks and letters. */
@Composable
internal fun Dressed(style: LookStyle, paint: LookPaint?, content: @Composable () -> Unit) {
    if (paint == null) return content()
    val store = LocalStore.current; val was = LocalType.current
    val faces = lookFaces(style.face) ?: facesOf(store.prefs.letters)
    val type = if (style.face == LookLetters.Plain && paint.ink == Ink.ivory) was else typeOf(faces, paint.ink, paint.ink.copy(alpha = .72f), store.platform.hasWindow)
    val ink = remember(paint, style.scene) { NowInk(paint.ink, paint.on, paint.lit, style.scene == PlayerLook.Pixels, style.scene == PlayerLook.Quiet, style.scene == PlayerLook.Comic || style.scene == PlayerLook.MangaPage) }
    CompositionLocalProvider(LocalNow provides ink, LocalType provides type, content = content)
}
/** Null: the app's. */
@Composable
internal fun lookFaces(l: LookLetters): Pair<FontFamily, FontFamily>? = when (l) {
    LookLetters.Plain -> null; LookLetters.Typed -> FontFamily.Monospace to FontFamily.Monospace
    LookLetters.Book -> FontFamily(Font(Res.font.literata_400, FontWeight.Normal), Font(Res.font.literata_bold, FontWeight.Bold)).let { it to it }
}

/** The two colours of [art], once read. */
@Composable
internal fun rememberCoverHues(art: String?): CoverHues {
    val context = coil3.compose.LocalPlatformContext.current; var got by remember { mutableStateOf<CoverHues?>(null) }
    LaunchedEffect(art) {
        if (art == null) { got = null; return@LaunchedEffect }
        val b = smallPicture(context, art, 24) ?: run { got = null; return@LaunchedEffect }
        got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { coverHues(b) }
    }
    return got ?: PlainHues
}
private suspend fun smallPicture(context: coil3.PlatformContext, art: String, px: Int): ImageBitmap? =
    ((coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).poster(Title("", art, "music", art)).size(px, px).scale(coil3.size.Scale.FILL).software().memoryCacheKey("look$px:$art").build()) as? coil3.request.SuccessResult)?.image)?.asSoftwareBitmap()

/** How long what turns has turned ([secs]), and how fast it goes now, 0 to 1: it takes a moment to come up to speed and to stop. [beat]: 1 as the song strikes, falling off to 0. */
@Stable internal class RecordTurn { var secs by mutableFloatStateOf(0f); var speed by mutableFloatStateOf(0f); var beat by mutableFloatStateOf(0f)
    /** What the player hears of the song now ([SongBeat]); [heard]: it does. Read as [secs] is, which goes on with it. */
    internal val loud = FloatArray(SongBeat.ALL); internal var heard = false
    /** How loud the song is, 0 to 1: 1 and 2 left and right, 3 to 5 its low, middle and high notes; made up where the player can't say, [other] another way each. */
    fun level(i: Int, other: Int = i): Float { val t = secs; return if (heard) loud[i] * (1 - .12f * (other % 3)) else .5f + .32f * sin(t * (4.1f + other * .53f) + other * 1.7f) + .18f * sin(t * (9.3f + other * .41f) + other * 2.9f) } }
@Composable
internal fun rememberTurning(going: Boolean, /** It may move: in sight, on a device that draws freely. */ moves: Boolean, /** The song's own beat now, where the player hears it; else they go at a pace of their own. */ beat: (FloatArray) -> Boolean = { false }): RecordTurn {
    val t = remember { RecordTurn() }; val heard by rememberUpdatedState(beat); val now = remember { FloatArray(SongBeat.ALL) }
    LaunchedEffect(going, moves) {
        // At once where it doesn't move: the arm on the record, or off it.
        if (!moves || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) { t.speed = if (going) 1f else 0f; t.beat = 0f; return@LaunchedEffect }
        var last = 0L
        while (going || t.speed > 0f) withInfiniteAnimationFrameNanos { at ->
            val by = if (last == 0L) 0f else ((at - last) / 1e9f).coerceIn(0f, .1f); last = at
            t.speed = (t.speed + if (going) by / .9f else -by / 1.3f).coerceIn(0f, 1f); t.secs += by * t.speed
            t.heard = heard(now); if (t.heard) { val k = 1 - exp(-by * 16); for (i in 1 until now.size) t.loud[i] += (now[i] - t.loud[i]) * k }
            t.beat = ((if (t.heard) now[0] else null) ?: (t.secs * 1.6f).let { exp(-4.5f * (it - floor(it))) }) * t.speed
        }
    }
    return t
}

/** What the drawings are told of the song: all read as they are drawn, so nothing is composed as it goes on. */
@Stable internal class LookLive(val turning: RecordTurn, /** Where the cover's place ends, down from the top of the player; 0 until known. */ floor: Float = 0f, val part: () -> Float) {
    var floor by mutableFloatStateOf(floor)
    /** The whole player, which [floor] is measured in. */
    var page: androidx.compose.ui.layout.LayoutCoordinates? = null
    /** Where a finger on the ring has it, until it lets go. */
    var drag by mutableStateOf<Float?>(null)
}

/** Tells the ground where this ends, for what stands there; [up]: that much of its height higher. */
internal fun Modifier.floors(live: LookLive, up: Float = 0f) = onGloballyPositioned { at -> val low = androidx.compose.ui.geometry.Offset(0f, at.size.height * (1 - up)); val page = live.page; live.floor = if (page != null && page.isAttached) page.localPositionOf(at, low).y else at.localToRoot(low).y }

// The ground

/** Behind the whole player. [scene]: how much of what is the cover's page's own shows (stars, the window), 0 over the words and the queue. */
@Composable
internal fun BoxScope.LookGround(s: Song, style: LookStyle, paint: LookPaint, live: LookLive, scene: () -> Float, small: Boolean = false, /** The cover has a side of its own. */ wide: Boolean = false) {
    val top = paint.top; val low = paint.low
    val middle = if (!wide) .5f else if (LocalLayoutDirection.current == LayoutDirection.Rtl) .72f else .28f
    Canvas(Modifier.matchParentSize()) {
        when (style.scene) {
            PlayerLook.Record -> { drawRect(low); drawRect(Brush.radialGradient(listOf(top, low), Offset(size.width * middle, size.height * if (wide) .54f else .32f), maxOf(size.width, size.height * .75f))) }
            PlayerLook.Ring, PlayerLook.Orbit -> { drawRect(low); val c = Offset(size.width * middle, size.height * if (wide) .54f else .34f); drawRect(Brush.radialGradient(listOf(top, low), c, if (wide) size.width * .55f else size.height * .6f)) }
            // The shelf the radio stands on; over the words there is none.
            PlayerLook.KitchenRadio -> { drawRect(top); if (style.cover == null && live.floor > 0) { val y = live.floor + (size.height - live.floor) * (1 - scene()); drawRect(low, Offset(0f, y), Size(size.width, size.height - y)) } }
            PlayerLook.PaperLayers, PlayerLook.Headphones -> drawRect(top)
            PlayerLook.BigWords -> drawRect(Brush.linearGradient(listOf(top, low), Offset(size.width * .2f, 0f), Offset(size.width * .8f, size.height)))
            else -> drawRect(Brush.verticalGradient(listOf(top, low)))
        }
    }
    when (style.scene) {
        PlayerLook.NightSky -> Canvas(Modifier.matchParentSize().graphicsLayer { alpha = scene() }) { stars(small) }
        PlayerLook.Rainy -> Rain(s, live, scene, small)
        PlayerLook.Orbit -> Canvas(Modifier.matchParentSize().graphicsLayer { alpha = scene() }) { stars(small) }
        PlayerLook.Glass -> GlassGround(s, paint, live, small, wide)
        // Wood, a brick wall, a wiped board.
        PlayerLook.Hifi -> Canvas(Modifier.matchParentSize()) { val by = (if (small) 7 else 21).dp.toPx(); var x = -by * 2; var i = 0; while (x < size.width + by * 2) { val lean = size.height * .03f; drawLine(if (i % 2 == 0) Color.Black.copy(alpha = .1f) else Color.White.copy(alpha = .035f), Offset(x + lean, 0f), Offset(x - lean, size.height), by * (.25f + .3f * seeded(i, 71))); x += by * .6f; i++ } }
        PlayerLook.CafeBoard -> Canvas(Modifier.matchParentSize()) { val k = size.width / 390; for (y in listOf(60f, 300f, 540f)) drawPath(Path().apply { moveTo(-40 * k, y * k); quadraticTo(200 * k, (y - 50) * k, 430 * k, (y + 30) * k) }, Color.White.copy(alpha = .035f), style = Stroke(60 * k)) }
        PlayerLook.Neon -> { Canvas(Modifier.matchParentSize().asPicture()) { bricks((if (small) 20 else 60).dp.toPx()) }
            Canvas(Modifier.matchParentSize().graphicsLayer { alpha = scene() * (.25f + .75f * live.turning.speed) }) { val c = Offset(size.width * middle, size.height * if (wide) .5f else .34f); drawRect(Brush.radialGradient(listOf(Color(0xFFC2477F).copy(alpha = .5f), Color.Transparent), c, minOf(size.width, size.height) * if (wide) .75f else .95f)) } }
        PlayerLook.LateDesk, PlayerLook.Petals, PlayerLook.CityLights, PlayerLook.Headphones -> if (style.fills && (wide || small || live.floor > 0)) BoxWithConstraints(Modifier.matchParentSize().graphicsLayer { alpha = scene() }) {
            val hills = readUnder(Color(0xFFF3A5BB), paint.ink)
            // All of a wide screen's left side, going out into the page towards the words.
            if (wide) { val high = maxHeight; val side = wideSide(maxWidth, high); Box(Modifier.sideFades(LocalLayoutDirection.current == LayoutDirection.Rtl, when (style.scene) { PlayerLook.CityLights -> .9f; PlayerLook.Headphones -> .8f; else -> .72f })) { Filling(s, style.scene, side, high, live, paint, hills, high, 66.dp) }; return@BoxWithConstraints }
            val down = with(LocalDensity.current) { live.floor.toDp() }
            Filling(s, style.scene, maxWidth, down, live, paint, hills, maxHeight)
        }
        else -> {}
    }
}

/** A scene that fills its place from edge to edge, [down] to where what is written begins; its ground goes on to [far]. */
@Composable
private fun Filling(s: Song, scene: PlayerLook, w: Dp, down: Dp, live: LookLive, paint: LookPaint, hills: Color, far: Dp, over: Dp = 0.dp) = when (scene) {
    PlayerLook.LateDesk -> DeskScene(s, w, down, live)
    PlayerLook.CityLights -> CityScene(s, w, down, live, paint.low, far)
    PlayerLook.Headphones -> HeadphonesScene(s, w, down, live, paint.top, over)
    else -> PetalsScene(s, w, down, live, hills, far)
}

/** The cover far out of focus, turning slowly, and a sheet of glass over it with all that is written. */
@Composable
private fun BoxScope.GlassGround(s: Song, paint: LookPaint, live: LookLive, small: Boolean, wide: Boolean) {
    val context = coil3.compose.LocalPlatformContext.current; var far by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(s.art) { far = s.art?.let { smallPicture(context, it, 24) }?.let { b -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { blurred(b) } } }
    BoxWithConstraints(Modifier.matchParentSize().clipToBounds(), Alignment.Center) { val z = hypot(maxWidth.value, maxHeight.value).dp
        Canvas(Modifier.requiredSize(z).graphicsLayer { rotationZ = live.turning.secs * 14 % 360 }) { far?.let { drawImage(it, IntOffset.Zero, IntSize(it.width, it.height), dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.High) } ?: drawRect(Brush.linearGradient(listOf(paint.third, paint.second))) } }
    val round = RoundedCornerShape(if (small) 10.dp else if (wide) 26.dp else 30.dp)
    Box(Modifier.matchParentSize().padding(if (small) 5.dp else if (wide) 14.dp else 10.dp).background(paint.low.copy(alpha = .66f), round).border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .45f), Color.White.copy(alpha = .2f))), round))
}

/** How much of a wide screen's left a cover or a scene takes that fills it from edge to edge. */
internal fun wideSide(w: Dp, h: Dp) = minOf(w * .56f, h * 1.1f)
/** [stops] from the side the words aren't on to theirs. */
internal fun sideways(rtl: Boolean, vararg stops: Pair<Float, Color>) = if (rtl) Brush.horizontalGradient(*stops.map { (a, c) -> 1 - a to c }.reversed().toTypedArray()) else Brush.horizontalGradient(*stops)
/** Goes out towards the words from [from] of its width, and to the bottom from [down] of its height. */
internal fun Modifier.sideFades(rtl: Boolean, from: Float, down: Float? = null) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent(); drawRect(sideways(rtl, from to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    if (down != null) drawRect(Brush.verticalGradient(down to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

internal fun seeded(i: Int, k: Int): Float { var x = (i * 374761393 + k * 668265263); x = (x xor (x ushr 13)) * 1274126177; return ((x xor (x ushr 16)) and 0xFFFF) / 65535f }

private fun DrawScope.stars(small: Boolean) { for (i in 0 until if (small) 9 else 34) { val r = (.6f + 1.1f * seeded(i, 3)).dp.toPx() * if (small) .6f else 1f; drawCircle(Color.White.copy(alpha = .35f + .6f * seeded(i, 4)), r, Offset(size.width * seeded(i, 1), size.height * .62f * seeded(i, 2))) } }

/** The cover far out of focus behind a window, with drops on it; a few run down it while the song plays. */
@Composable
private fun BoxScope.Rain(s: Song, live: LookLive, scene: () -> Float, small: Boolean) {
    val context = coil3.compose.LocalPlatformContext.current; var far by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(s.art) { far = s.art?.let { smallPicture(context, it, 24) }?.let { b -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { blurred(b) } } }
    Canvas(Modifier.matchParentSize()) {
        far?.let { b -> val k = maxOf(size.width / b.width, size.height / b.height); val w = size.width / k; val h = size.height / k
            drawImage(b, IntOffset(((b.width - w) / 2).toInt(), ((b.height - h) / 2).toInt()), IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)), dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.High) }
        drawRect(Brush.verticalGradient(0f to Color(0x66101018), .5f to Color(0x59101018), .72f to Color(0xD9101018), 1f to Color(0xF2101018)))
    }
    Canvas(Modifier.matchParentSize().graphicsLayer { alpha = scene() }) {
        val sill = size.height * .63f; val u = if (small) .5f else 1f; val frame = Color(0xFF1B2229)
        fun drop(x: Float, y: Float, r: Float) { if (y > sill) return; drawOval(Color.White.copy(alpha = .2f), Offset(x - r * .8f, y - r), Size(r * 1.6f, r * 2.2f)); drawOval(Color.White.copy(alpha = .55f), Offset(x - r * .45f, y - r * .6f), Size(r * .6f, r * .8f)) }
        for (i in 0 until if (small) 14 else 60) drop(size.width * seeded(i, 11), sill * seeded(i, 12), (1.6f + 2.6f * seeded(i, 13)).dp.toPx() * u)
        // Those that run: each waits, then goes, a little to and fro.
        for (i in 0 until if (small) 2 else 7) { val way = (live.turning.secs * (.05f + .05f * seeded(i, 21)) + seeded(i, 22)) % 1f; val y = sill * way * way; val x = size.width * seeded(i, 23) + sin(way * 9 + i) * 3.dp.toPx(); val r = (3.2f + 2 * seeded(i, 24)).dp.toPx() * u
            drawLine(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .16f)), (y - 60.dp.toPx() * u).coerceAtLeast(0f), y + 1f), Offset(x, (y - 60.dp.toPx() * u).coerceAtLeast(0f)), Offset(x, y), r * .9f); drop(x, y, r) }
        val bar = 8.dp.toPx() * u
        drawRect(frame, Offset(size.width / 2 - bar / 2, 0f), Size(bar, sill)); drawRect(frame, Offset(0f, sill), Size(size.width, bar * 1.3f))
    }
}
/** [b] softened: drawn as large as the page it is a picture out of focus, with nothing asked of the graphics chip. */
private fun blurred(b: ImageBitmap): ImageBitmap {
    val w = b.width; val h = b.height; var px = IntArray(w * h).also { b.readPixels(it) }
    repeat(3) { val n = IntArray(px.size); for (y in 0 until h) for (x in 0 until w) { var r = 0; var g = 0; var l = 0; var c = 0
        for (j in max(0, y - 1)..min(h - 1, y + 1)) for (i in max(0, x - 1)..min(w - 1, x + 1)) { val p = px[j * w + i]; r += p shr 16 and 255; g += p shr 8 and 255; l += p and 255; c++ }
        n[y * w + x] = (255 shl 24) or (r / c shl 16) or (g / c shl 8) or (l / c) }; px = n }
    val out = ImageBitmap(w, h); val to = androidx.compose.ui.graphics.Canvas(out); val paint = Paint().apply { isAntiAlias = false }
    for (y in 0 until h) for (x in 0 until w) { paint.color = Color(px[y * w + x]); to.drawRect(Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f), paint) }
    return out
}

// What stands for the cover

/** Whether anything in it goes on by itself while the song plays. */
internal val LookStyle.moves get() = cover == LookCover.Record || cover == null && (scene == PlayerLook.Record || scene == PlayerLook.Cassette || scene >= PlayerLook.Ring) || scene == PlayerLook.Rainy
/** The cover runs into the ground from the top's edge to edge, as Melt's does. */
internal val LookStyle.full get() = cover == LookCover.Full || cover == null && scene == PlayerLook.Melt
/** Whether it has nothing in the cover's place on a phone: its ground is the cover, or it has words alone. */
internal fun LookStyle.bare() = cover == null && (scene == PlayerLook.Rainy || scene == PlayerLook.Quiet || scene == PlayerLook.BigWords)

/**
 * The song in a look, in a space of [w] by [h]: the look's own, or the cover as the person has it. [said]: the words sung, for the looks
 * that say them. A song after another comes as its look has it: a record slides in, a ticket is torn.
 */
@Composable
internal fun LookCoverArt(s: Song, style: LookStyle, paint: LookPaint, live: LookLive, w: Dp, h: Dp, said: LookSaid?, still: Boolean, small: Boolean = false) {
    val scene = style.scene
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        AnimatedContent(s, contentKey = { it.key }, contentAlignment = Alignment.Center, transitionSpec = {
            (if (still || small) EnterTransition.None togetherWith ExitTransition.None
            else if (style.cover == LookCover.Record || style.cover == null && scene == PlayerLook.Record) (slideInHorizontally(tween(620)) { it * 5 / 4 } togetherWith slideOutHorizontally(tween(520)) { -it * 5 / 4 })
            else if (style.cover == null && scene == PlayerLook.Ticket) (slideInVertically(tween(420, 260)) { -it / 5 } + fadeIn(tween(320, 260)) togetherWith fadeOut(tween(300, 320)))
            else (fadeIn(tween(420)) togetherWith fadeOut(tween(320)))).using(SizeTransform(false))
        }, label = "cover") { song ->
            val torn = transition.animateFloat({ tween(620, easing = FastOutLinearInEasing) }, "torn") { if (it == EnterExitState.PostExit) 1f else 0f }
            One(song, style, paint, if (song.key == s.key) live else remember(live) { LookLive(live.turning) { 1f } }, w, h, said.takeIf { song.key == s.key }, small, still || small) { torn.value }
        }
    }
}

@Composable
private fun One(s: Song, style: LookStyle, paint: LookPaint, live: LookLive, w: Dp, h: Dp, said: LookSaid?, small: Boolean, still: Boolean, torn: () -> Float) {
    val side = minOf(w, h); val lift = if (small) 3.dp else 16.dp
    when (style.cover) {
        LookCover.Square, LookCover.Full -> Cover(s, side, side, side * .045f, Modifier.shadow(lift, RoundedCornerShape(side * .045f)))
        LookCover.Round -> Cover(s, side, side, side / 2, Modifier.shadow(lift, CircleShape))
        LookCover.Record -> Disc(s, side, live)
        null -> when (style.scene) {
            PlayerLook.Record -> Disc(s, side, live)
            PlayerLook.Print -> Print(s, minOf(w * .86f, h * .84f), said?.line, lift)
            PlayerLook.Cassette -> Cassette(s, minOf(w, h * 1.5f), live, lift)
            PlayerLook.Ticket -> Ticket(s, minOf(w * .84f, h * .93f), live, lift, torn)
            PlayerLook.Poster -> GigPoster(s, w, h, paint, small)
            PlayerLook.NightSky -> Moon(s, w, h, live)
            PlayerLook.Pixels -> Squares(s, side * .9f, paint, live)
            PlayerLook.Melt, PlayerLook.BigWords -> Cover(s, side, side, side * .045f, Modifier.shadow(lift, RoundedCornerShape(side * .045f)))
            PlayerLook.Rainy, PlayerLook.Quiet -> {}
            PlayerLook.Ring -> RingScene(s, w, h, paint, live, small)
            PlayerLook.FrontPage -> FrontPageScene(s, w, h, paint, live, said, still)
            PlayerLook.Comic -> ComicScene(s, w, h, live, said, still)
            PlayerLook.KitchenRadio -> Box(if (small) Modifier else Modifier.floors(live, .1f)) { RadioScene(s, w, h, live) }
            PlayerLook.Postcard -> PostcardScene(s, w, h, live, said, still)
            PlayerLook.Orbit -> OrbitScene(s, w, h, paint, live, if (small) 4 else said?.next?.size ?: 0)
            PlayerLook.MangaPage -> MangaScene(s, w, h, live, said, still)
            // Drawn with the ground ([LookGround]).
            PlayerLook.LateDesk, PlayerLook.Petals, PlayerLook.CityLights, PlayerLook.Headphones -> {}
            PlayerLook.Glass -> RoundedCornerShape(side * .108f).let { round -> Box(Modifier.graphicsLayer { val k = .86f + .14f * live.turning.speed + .012f * live.turning.beat; scaleX = k; scaleY = k }.shadow(lift, round).border(1.dp, Color.White.copy(alpha = .45f), round)) { Cover(s, side * .94f, side * .94f, side * .108f) } }
            PlayerLook.Disc -> DiscScene(s, w, h, live)
            PlayerLook.Hifi -> HifiScene(s, w, h, live)
            PlayerLook.CafeBoard -> CafeScene(s, w, h, live, said, still)
            PlayerLook.PaperLayers -> PaperScene(s, w, h, paint, live, still)
            PlayerLook.Neon -> NeonScene(s, w, h, live, still)
        }
    }
}

/** The cover, cut to [w] by [h]. */
@Composable
internal fun Cover(s: Song, w: Dp, h: Dp, radius: Dp, modifier: Modifier = Modifier) {
    if (s.art != null) Poster(Title(s.title, s.art, "music", s.art), w, h, modifier, s.art, radius)
    else Box(modifier.size(w, h).background(Brush.linearGradient(listOf(PlainHues.first, PlainHues.second)), RoundedCornerShape(radius)), Alignment.Center) { Icon(MusicIcons.note, minOf(w, h) * .3f, Color.White.copy(alpha = .75f)) }
}

/** A record, the cover its label: both turn, once in two seconds; the light on it stays. Its arm goes in as the song goes on, and lifts off as it stops. */
@Composable
private fun Disc(s: Song, side: Dp, live: LookLive) = Box(Modifier.size(side), Alignment.Center) {
    val black = Color(0xFF121116)
    // Room beside it for the arm.
    val round = side * .88f
    Canvas(Modifier.size(round)) {
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .45f), Color.Transparent), Offset(center.x, center.y + r * .1f), r * 1.12f), r * 1.12f, Offset(center.x, center.y + r * .1f))
        drawCircle(black, r); drawCircle(Color.White.copy(alpha = .1f), r - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
        var g = r * .96f; val by = maxOf(r * .022f, 1.6.dp.toPx()); var n = 0
        while (g > r * .47f) { drawCircle(Color.White.copy(alpha = if (n % 9 == 4) .02f else .06f), g, style = Stroke(.8.dp.toPx())); g -= by; n++ }
        // The light, from two sides.
        drawCircle(Brush.sweepGradient(0f to Color.Transparent, .08f to Color.White.copy(alpha = .1f), .17f to Color.Transparent, .5f to Color.Transparent, .58f to Color.White.copy(alpha = .1f), .67f to Color.Transparent, 1f to Color.Transparent), r * .97f)
    }
    Box(Modifier.graphicsLayer { rotationZ = live.turning.secs * 180f % 360f }) { Cover(s, round * .45f, round * .45f, round * .225f) }
    Box(Modifier.size(side * .04f).background(black, CircleShape))
    Canvas(Modifier.fillMaxSize()) {
        val u = size.width; val at = Offset(u * .965f, u * .05f); val steel = Color(0xFFDAD5CA)
        val on = FastOutSlowInEasing.transform(live.turning.speed); val angle = -15f + on * (6f + 21f * live.part().coerceIn(0f, 1f))
        rotate(angle, at) {
            val elbow = Offset(u * .945f, u * .4f); val head = Offset(u * .82f, u * .565f); val thick = u * .013f
            drawLine(steel, at, elbow, thick, StrokeCap.Round); drawLine(steel, elbow, head, thick, StrokeCap.Round)
            drawLine(steel, Offset(head.x + (elbow.x - head.x) * .12f, head.y + (elbow.y - head.y) * .12f), head, u * .038f, StrokeCap.Round)
        }
        drawCircle(steel, u * .046f, at); drawCircle(Color(0xFF8F8A80), u * .018f, at)
    }
}

/** A print of the photo, a little askew, the line being sung in its margin. */
@Composable
private fun Print(s: Song, w: Dp, line: String?, lift: Dp) {
    val edge = w * .045f
    Column(Modifier.graphicsLayer { rotationZ = -3f }.shadow(lift).background(Color(0xFFFFFDF7)).padding(edge).width(w - edge * 2), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(s, w - edge * 2, w - edge * 2, 0.dp)
        val book = lookFaces(LookLetters.Book)!!.second; val size = with(LocalDensity.current) { (w * .052f).toSp() }
        Box(Modifier.fillMaxWidth().height(w * .155f).padding(top = edge * .7f), Alignment.Center) {
            Txt(line?.ifBlank { null } ?: s.album ?: s.title, TextStyle(Color(0xFF241C18), size, fontFamily = book, fontStyle = FontStyle.Italic, lineHeight = size * 1.25f, textAlign = TextAlign.Center, textDirection = TextDirection.Content), maxLines = 2)
        }
    }
}

/** A cassette with the cover on its sticker: its reels turn, and the tape winds from the left one to the right as the song goes on. */
@Composable
private fun Cassette(s: Song, w: Dp, live: LookLive, lift: Dp) {
    val u = w / 320; val dark = Color(0xFF24222A)
    Box(Modifier.size(w, u * 208).shadow(lift, RoundedCornerShape(u * 18)).background(dark, RoundedCornerShape(u * 18))) {
        Box(Modifier.offset(u * 20, u * 18)) { Cover(s, u * 280, u * 140, u * 9) }
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 320
            drawRoundRect(Color(0xFF17151C), Offset(60 * k, 68 * k), Size(200 * k, 62 * k), CornerRadius(31 * k))
            val p = live.part().coerceIn(0f, 1f); val least = 17f; val most = 29f
            fun wound(q: Float) = sqrt(least * least + (most * most - least * least) * q)
            drawRect(Color(0xFF5B3A29), Offset(92 * k, 126 * k), Size(136 * k, 1.6f * k))
            for ((x, q) in listOf(92f to 1 - p, 228f to p)) { val c = Offset(x * k, 99 * k)
                drawCircle(Color(0xFF5B3A29), wound(q) * k, c); drawCircle(Color(0xFFF3EEE2), 14 * k, c); drawCircle(dark, 7 * k, c)
                rotate(live.turning.secs * 110f % 360f, c) { for (i in 0 until 6) rotate(i * 60f, c) { drawRoundRect(dark, Offset(c.x - 1.6f * k, c.y - 14 * k), Size(3.2f * k, 6 * k), CornerRadius(1.2f * k)) } } }
            drawPath(Path().apply { moveTo(80 * k, 208 * k); lineTo(93 * k, 174 * k); lineTo(227 * k, 174 * k); lineTo(240 * k, 208 * k); close() }, Color(0xFF3A3742))
            for ((x, y) in listOf(10f to 10f, 310f to 10f, 10f to 198f, 310f to 198f)) drawCircle(Color(0xFF45424E), 3.4f * k, Offset(x * k, y * k))
        }
    }
}

private val Stub = GenericShape { size, _ -> cutPaper(size, top = true) }
private val Ticketed = GenericShape { size, _ -> cutPaper(size, top = false) }
/** A ticket's half: round at its outer corners, a bite out of each side where the two meet. */
private fun Path.cutPaper(size: Size, top: Boolean) {
    val c = CornerRadius(size.width * .05f); val z = CornerRadius.Zero; val bite = size.width * .042f; val y = if (top) 0f else size.height
    val sheet = Path().apply { addRoundRect(if (top) androidx.compose.ui.geometry.RoundRect(Rect(Offset.Zero, size), z, z, c, c) else androidx.compose.ui.geometry.RoundRect(Rect(Offset.Zero, size), c, c, z, z)) }
    val bites = Path().apply { addOval(Rect(Offset(0f, y), bite)); addOval(Rect(Offset(size.width, y), bite)) }
    op(sheet, bites, PathOperation.Difference)
}

/** A concert ticket: the cover, and a stub with where in the song it is; the stub is [torn] off, falling, as another comes. */
@Composable
private fun Ticket(s: Song, w: Dp, live: LookLive, lift: Dp, torn: () -> Float) {
    val paper = Color(0xFFF8EACF); val ink = Color(0xFF241C18); val edge = w * .057f; val at by remember(live) { derivedStateOf { (live.part() * s.ms / 1000).toLong() } }
    Column(Modifier.width(w)) {
        Box(Modifier.shadow(lift, Ticketed).background(paper, Ticketed).padding(edge, edge, edge, edge * 1.4f)) { Cover(s, w - edge * 2, w * .565f, w * .03f) }
        Row(Modifier.fillMaxWidth().graphicsLayer { val t = torn(); translationY = size.height * 1.7f * t * t; rotationZ = 14f * t; alpha = 1f - t * .7f }.shadow(lift / 2, Stub).background(paper, Stub)
            .drawBehind { drawLine(ink.copy(alpha = .75f), Offset(size.width * .06f, 0f), Offset(size.width * .94f, 0f), size.width * .008f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(size.width * .022f, size.width * .014f))) }
            .padding(horizontal = edge * 1.2f, vertical = edge * 1.25f), Arrangement.spacedBy(edge), Alignment.CenterVertically) {
            val size = with(LocalDensity.current) { (w * .047f).toSp() }; val typed = TextStyle(ink, size, FontWeight.Bold, fontFamily = FontFamily.Monospace, lineHeight = size * 1.55f)
            Column(Modifier.weight(1f)) { Txt(tr("Admit one"), typed); Txt(tr("Row {1}", length(at * 1000)), typed); Txt(tr("Seat {1}", length(s.ms)), typed) }
            Canvas(Modifier.size(w * .36f, w * .2f)) { var x = 0f; var i = 0; val u = this.size.width / 62; while (x < this.size.width) { val b = u * (1 + (seeded(i, s.key.hashCode()) * 3).toInt()); drawRect(ink, Offset(x, 0f), Size(minOf(b, this.size.width - x), this.size.height)); x += b + u * (1 + (seeded(i, 7) * 2).toInt()); i++ } }
        }
    }
}

/** A poster for a concert: who sings, as large as it fits, over a sun in the cover's other colour. */
@Composable
private fun GigPoster(s: Song, w: Dp, h: Dp, paint: LookPaint, small: Boolean) = Box(Modifier.size(w, h)) {
    val type = LocalType.current; val m = rememberTextMeasurer(); val density = LocalDensity.current; val name = capitals(s.artist?.let { SongMatch.artists(it).firstOrNull() } ?: s.title)
    val style = type.hero.copy(color = paint.ink, fontWeight = FontWeight.Black, letterSpacing = 0.sp)
    // The largest at which every word is whole on a line, and all of it is in the upper part.
    val size = remember(name, w, h, style, density) { with(density) { val across = w.roundToPx(); val down = (h * .56f).roundToPx(); val most = if (small) 26 else 92; val least = if (small) 9 else 26
        (most downTo least step if (small) 1 else 3).firstOrNull { z -> val t = style.copy(fontSize = z.dp.toSp(), lineHeight = (z * .98f).dp.toSp())
            name.split(' ').all { m.measure(it, t, maxLines = 1).size.width <= across } && m.measure(name, t, constraints = Constraints(maxWidth = across)).size.height <= down } ?: least } }
    val sun = minOf(w * .62f, h * .62f)
    Box(Modifier.align(Alignment.BottomEnd).padding(end = w * .02f).size(sun).background(paint.second, CircleShape))
    Column(Modifier.fillMaxWidth()) {
        with(density) { Txt(name, style.copy(fontSize = size.dp.toSp(), lineHeight = (size * .98f).dp.toSp()), maxLines = 6) }
        if (!small && s.ms > 0) { val t = (s.ms / 1000).toInt(); val said = type.label.copy(color = paint.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp)
            Column(Modifier.padding(top = 14.dp).widthIn(max = w * .4f)) { Txt(tr("One night only"), said, maxLines = 2); if (t >= 60) Txt(counted(t / 60, "minute"), said); Txt(counted(t % 60, "second"), said) } }
    }
}

/** The cover is the moon: it comes up at one side as the song begins and goes down at the other at its end. */
@Composable
private fun Moon(s: Song, w: Dp, h: Dp, live: LookLive) = Box(Modifier.size(w, h)) {
    val moon = minOf(w * .5f, h * .56f)
    Canvas(Modifier.matchParentSize()) { val p = Path().apply { for (i in 0..40) { val (x, y) = arc(i / 40f, size.width, size.height, moon.toPx()); if (i == 0) moveTo(x, y) else lineTo(x, y) } }; drawPath(p, Color.White.copy(alpha = .28f), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())))) }
    Box(Modifier.offset { val (x, y) = arc(live.part().coerceIn(0f, 1f), w.toPx(), h.toPx(), moon.toPx()); IntOffset((x - moon.toPx() / 2).roundToInt(), (y - moon.toPx() / 2).roundToInt()) }
        .drawBehind { drawCircle(Brush.radialGradient(.7f to Color(0x80F3D9A0), 1f to Color.Transparent, center = center, radius = size.width * .66f), size.width * .66f) }) { Cover(s, moon, moon, moon / 2) }
}
private fun arc(p: Float, w: Float, h: Float, moon: Float): Pair<Float, Float> { val x = moon * .42f + (w - moon * .84f) * p; val k = 2 * p - 1; return x to (moon * .56f + (h - moon * 1.12f) * k * k) }

/** The cover in big squares, as in an old game: more of them, and smaller, as the song goes on. */
@Composable
private fun Squares(s: Song, side: Dp, paint: LookPaint, live: LookLive) {
    val context = coil3.compose.LocalPlatformContext.current; var px by remember { mutableStateOf<IntArray?>(null) }
    LaunchedEffect(s.art) { px = s.art?.let { smallPicture(context, it, 96) }?.let { b -> squared(b) } }
    // Eight across at first; the last step comes near the end.
    val n by remember(live) { derivedStateOf { listOf(8, 12, 16, 24, 32, 48)[(live.part().coerceIn(0f, .999f) * 6).toInt()] } }
    val all = remember(px, n) { px?.let { averaged(it, 96, n) } }; val edge = side * .022f
    Box(Modifier.size(side).background(paint.ink).padding(edge)) { Canvas(Modifier.fillMaxSize().background(paint.top)) {
        // Each drawn to whole pixels, so no line shows between them.
        for (y in 0 until n) for (x in 0 until n) { val l = floor(size.width * x / n); val t = floor(size.height * y / n); val r = floor(size.width * (x + 1) / n); val b = floor(size.height * (y + 1) / n)
            drawRect(all?.let { Color(it[y * n + x]) } ?: if ((x + y) % 2 == 0) paint.second else paint.third, Offset(l, t), Size(r - l, b - t)) }
    } }
}
/** [b]'s middle, 96 by 96. */
private fun squared(b: ImageBitmap): IntArray { val z = min(b.width, b.height); val px = IntArray(z * z); b.readPixels(px, (b.width - z) / 2, (b.height - z) / 2, z, z); return IntArray(96 * 96) { px[(it / 96) * z / 96 * z + (it % 96) * z / 96] } }
internal fun averaged(px: IntArray, from: Int, to: Int): IntArray { val k = from / to; return IntArray(to * to) { i -> var r = 0; var g = 0; var b = 0
    for (y in 0 until k) for (x in 0 until k) { val p = px[(i / to * k + y) * from + i % to * k + x]; r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255 }
    val c = k * k; (255 shl 24) or (r / c shl 16) or (g / c shl 8) or (b / c) } }

/** A look at a glance, with the song that plays: its ground, its cover and a line where the song is; nothing in it moves. */
@Composable
internal fun LookPreview(s: Song, style: LookStyle, hues: CoverHues, modifier: Modifier, w: Dp, h: Dp) {
    val paint = style.paint(hues, Ink.pandan) ?: LookPaint(hues.first.toned(.5f, .27f), Ink.base, Ink.ivory, hues.second, hues.first, Ink.pandan)
    val deep = with(LocalDensity.current) { (h * .68f).toPx() }; val live = remember(deep) { LookLive(RecordTurn().apply { secs = .15f; speed = 1f }, deep) { .38f } }
    // A picture: what is written in it isn't read out.
    Box(modifier.size(w, h).clip(RoundedCornerShape(14.dp)).clearAndSetSemantics {}) {
        LookGround(s, style, paint, live, { 1f }, small = true)
        val type = LocalType.current; val faces = lookFaces(style.face); val melt = style.cover == LookCover.Full || style.cover == null && style.scene == PlayerLook.Melt
        if (melt) Box(Modifier.fillMaxWidth().height(h * .66f).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithFade()) { Cover(s, w, h * .66f, 0.dp) }
        else if (style.sung == LookWords.Big && style.cover == null) Txt(s.title, type.title.copy(color = paint.ink, fontSize = if (style.scene == PlayerLook.Quiet) 12.sp else 17.sp, lineHeight = if (style.scene == PlayerLook.Quiet) 15.sp else 18.sp, fontWeight = if (style.scene == PlayerLook.Quiet) FontWeight.Normal else FontWeight.Black, fontFamily = faces?.first ?: type.title.fontFamily, textAlign = if (style.scene == PlayerLook.Quiet) TextAlign.Center else TextAlign.Start),
            Modifier.fillMaxWidth().padding(horizontal = 11.dp).padding(top = if (style.scene == PlayerLook.Quiet) h * .28f else 14.dp), 5)
        else Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 10.dp).height(h * .66f), Alignment.Center) { if (!style.bare() && !style.fills) LookCoverArt(s, style, paint, live, w - 20.dp, h * .66f, null, still = true, small = true) }
        Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 13.dp).padding(bottom = 16.dp).height(3.dp)) {
            val r = CornerRadius(if (style.scene == PlayerLook.Pixels) 0f else size.height / 2); drawRoundRect(paint.ink.copy(alpha = .3f), cornerRadius = r); drawRoundRect(paint.ink, size = Size(size.width * .38f, size.height), cornerRadius = r) }
    }
}
/** Melting away at its foot. */
private fun Modifier.drawWithFade() = drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0f to Color.Black, .5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }
