package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Settings › Appearance › Ambient light (board ambient-settings; Discord, KnightX): lit as it is set, so the page is its own preview.
 */

/** What a page is lit with where there is no title yet: a dusk of its own. */
private fun dusk(): ImageBitmap = ImageBitmap(96, 96).also { b ->
    val c = Canvas(b); val all = Rect(0f, 0f, 96f, 96f); val size = Size(96f, 96f)
    fun fill(x: Brush) = c.drawRect(all, Paint().apply { shader = (x as ShaderBrush).createShader(size) })
    fill(Brush.linearGradient(listOf(Color(0xFF5B3FA8), Color(0xFFC65A6E), Color(0xFFF0A860)), Offset.Zero, Offset(96f, 96f)))
    fill(Brush.radialGradient(listOf(Color(0xFF2FA3B5), Color.Transparent), Offset(82f, 14f), 60f))
}

/** Titles to try the light with: the one on top now, the person's own, then the source's; the first dozen that have a picture. */
internal fun lightTitles(store: Store, nav: Nav): List<Title> =
    (listOfNotNull(nav.lead) + store.saved.library.take(12) + store.rows.flatMap { it.items.take(4) }).filter { !it.poster.isNullOrBlank() }.distinctBy { it.poster }.take(12)

/** [t]'s poster, small, to be painted with; [dusk] until it is here, or where it isn't to be had. */
@Composable
private fun posterOf(t: Title?): ImageBitmap {
    val context = LocalPlatformContext.current; val none = remember { dusk() }
    val got by produceState<ImageBitmap?>(null, t?.poster) {
        value = null; if (t == null) return@produceState
        value = (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).poster(t).size(96, 96).scale(coil3.size.Scale.FILL).software().memoryCacheKey("ambient96:${t.poster}").build()) as? SuccessResult)?.image?.asSoftwareBitmap()
    }
    return got ?: none
}

/** [src] painted as a page of the app's theme is lit in [look]; null while it is painted, and with no light. */
@Composable
private fun litBy(src: ImageBitmap, look: PageLight): State<ImageBitmap?> = produceState<ImageBitmap?>(null, src, look, Ink.base) {
    value = if (look.look == LightLook.Off) null else withContext(Dispatchers.Default) { bake(src, false, false, look = look).uploaded() }
}

@Composable
fun AmbientPage(nav: Nav) {
    val store = LocalStore.current; val wide = LocalWide.current; val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp
    // Streamlah TV's pages lie on a plain ground, which keeps it quick: only the player's light there.
    val pages = !Lite.on
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(if (nav.barLight || !pages) 1 else 0) }
    LaunchedEffect(Unit) { nav.barLight = false }
    LaunchedEffect(nav.found) { if (nav.found != null && pages) tab = 0 }
    val first = remember { FocusRequester() }; FirstFocus(first)
    val titles = remember { lightTitles(store, nav) }; var turn by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val title = titles.getOrNull(if (titles.isEmpty()) 0 else turn % titles.size)
    val src = posterOf(title)
    val look = p.lights.pages; val b = p.lights.bars
    val light = ambientLight(litBy(src, look), quick = true)
    val root = if (look.look == LightLook.Off || !pages) Modifier.ground() else Modifier.clipToBounds().drawBehind(light)
    fun page(f: (PageLight) -> PageLight) = store.setPrefs { it.withLights { l -> l.copy(pages = f(l.pages)) } }
    fun bars(f: (BarLight) -> BarLight) = store.setPrefs { it.withLights { l -> l.copy(bars = f(l.bars).kept()) } }
    Box(Modifier.fillMaxSize().then(root), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState()
        // Each tab once, from whichever is shown: a remote's focus coming in may have turned it meanwhile.
        val looked = remember(nav.found) { mutableSetOf<Int>() }
        key(tab) { SeeksFound(nav, barred) { looked += tab; val to = (if (pages) listOf(0, 1) else listOf(1)).firstOrNull { it !in looked }; if (to != null) tab = to; to != null } }
        LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped {
            item { SettingHead(Part.Ambient, nav) }
            if (pages) item { SettingTabs(listOf(tr("App pages"), tr("Player")), tab, Modifier.padding(top = 6.dp), first) { tab = it } }
            if (tab == 0) {
                heading(tr("Look"))
                item { LightTiles(look, src) { x -> page { it.copy(look = x) } } }
                aside(if (look.look == LightLook.Off) tr("Pages lie on the theme's plain colour") else tr("Home, Explore and a title's page are lit by its picture. Change anything and the look becomes your own"))
                if (look.look != LightLook.Off) {
                    val d = look.dials
                    if (titles.size > 1) item("try", SettingRow) { Pick(tr("Try it with"), false, value = title?.name, note = tr("Press for another title's picture")) { turn++ } }
                    heading(tr("The light"))
                    item("bright", SettingRow) { NumberDial(tr("Brightness"), d.bright, 20..200, 10, track = true) { v -> page { it.turned { x -> x.copy(bright = v) } } } }
                    item("reach", SettingRow) { NumberDial(tr("How far down"), d.reach, 10..100, 5, { if (it == 100) tr("Whole page") else "$it%" }, track = true) { v -> page { it.turned { x -> x.copy(reach = v) } } } }
                    item("soft", SettingRow) { NumberDial(tr("Softness"), d.soft, 0..100, 5, track = true) { v -> page { it.turned { x -> x.copy(soft = v) } } } }
                    // Where nothing drifts (a TV, light graphics, less movement) there is no such line.
                    if (store.drifts) item("move", SettingRow) { NumberDial(tr("Drifting"), d.move, 0..100, 10, { if (it == 0) tr("Stays still") else "$it%" }, track = true) { v -> page { it.turned { x -> x.copy(move = v) } } } }
                    heading(tr("Its colours"))
                    item("rich", SettingRow) { NumberDial(tr("Richness"), d.rich, 0..200, 10, track = true) { v -> page { it.turned { x -> x.copy(rich = v) } } } }
                    item("tint", SettingRow) { TintLine(tr("Colour of the light"), d.tint, tr("From the picture"), false) { v -> page { it.turned { x -> x.copy(tint = v) } } } }
                }
                if (p.lights.pages != PageLight()) item("back", SettingRow) { Pick(tr("Back to how it was"), false, note = tr("Soft, as pages have always been"), opens = false) { page { PageLight() } } }
            } else {
                item { BarsPreview(src, b, Modifier.padding(top = 10.dp)) }
                heading(tr("In the black bars"))
                item("bars", SettingRow) { Pick(tr("Light in the black bars"), b.on, value = if (b.on) tr("On") else tr("Off"), note = tr("A soft glow of the picture beside them, changing with it"), modifier = if (pages) Modifier else Modifier.focusRequester(first)) { bars { it.copy(on = !it.on) } } }
                if (b.on) {
                    item("bar bright", SettingRow) { NumberDial(tr("Brightness"), b.bright, 10..100, 5, track = true) { v -> bars { it.copy(bright = v) } } }
                    item("bar soft", SettingRow) { NumberDial(tr("Softness"), b.soft, 0..100, 5, track = true) { v -> bars { it.copy(soft = v) } } }
                    item("bar fade", SettingRow) { NumberDial(tr("Fade at the edges"), b.fade, 0..100, 10, { if (it == 0) tr("None") else "$it%" }, track = true) { v -> bars { it.copy(fade = v) } } }
                    // Where the glow stands still there is nothing to follow.
                    if (!store.glowStill) item("bar follow", SettingRow) { tr("How closely it follows the video").let { name ->
                        ChoiceLine(name, Follows.entries, b.follow, { it.label }, b.follow.about, sheet = { nav.sheet = Sheet(name, null, Follows.entries.map { x -> x.label to { bars { it.copy(follow = x) } } }, b.follow.ordinal) }, set = { x -> bars { it.copy(follow = x) } })
                    } }
                    heading(tr("Its colours"))
                    item("bar rich", SettingRow) { NumberDial(tr("Richness"), b.rich, 0..200, 10, track = true) { v -> bars { it.copy(rich = v) } } }
                    item("bar tint", SettingRow) { TintLine(tr("Colour of the light"), b.tint, tr("From the picture"), false) { v -> bars { it.copy(tint = v) } } }
                    if (b != BarLight(on = true)) item("bar back", SettingRow) { Pick(tr("Back to how it was"), false, opens = false) { bars { BarLight(on = true) } } }
                }
                aside(if (store.glowStill) tr("Here the glow is of the title's picture and stands still, so playing stays smooth") else tr("Where a video can't be read (protected ones), the glow is of the title's picture and stands still"))
            }
        } } } }
}

/** Whether a page's light may drift here. */
internal val Store.drifts: Boolean get() = motion == Motion.Full && !platform.isTv
/** Whether the player's glow is only ever the title's picture: a TV, and light graphics. */
internal val Store.glowStill: Boolean get() = light || platform.isTv

/** The looks as small pages lit by [src], each with a card and a line of words on it; the one set ringed. */
@Composable
private fun LightTiles(now: PageLight, src: ImageBitmap, pick: (LightLook) -> Unit) {
    // My own has a tile once there is one.
    val looks = LightLook.entries.filter { it != LightLook.Own || now.look == LightLook.Own || now.own != null }
    Tiles(looks, looks.indexOf(now.look), { it.label }, { pick(it) }) { x ->
        val made by litBy(src, now.copy(look = x))
        Box(Modifier.fillMaxSize().background(Ink.base).drawBehind { made?.let { drawImage(it, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1), filterQuality = FilterQuality.Medium) } }) {
            Column(Modifier.align(Alignment.BottomStart).padding(8.dp), Arrangement.spacedBy(4.dp)) {
                Box(Modifier.width(34.dp).height(5.dp).background(Ink.ivory.copy(alpha = .9f), RoundedCornerShape(3.dp)))
                Box(Modifier.width(22.dp).height(4.dp).background(Ink.mute, RoundedCornerShape(2.dp)))
            }
        }
    }
}

/** Looks to choose from, three or more to a line, as the themes' are: a small picture of each and its name. */
@Composable
internal fun <T> Tiles(all: List<T>, chosen: Int, name: (T) -> String, pick: (T) -> Unit, picture: @Composable (T) -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(16.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth < 560.dp) 3 else 6
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((r, row) in all.chunked(cols).withIndex()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                for ((i, x) in row.withIndex()) { val on = r * cols + i == chosen; val latest by rememberUpdatedState { pick(x) }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1.25f).semantics { contentDescription = name(x) }.pressable(16.dp, inside = shape) { latest() }.clip(shape).border(if (on) 2.5.dp else 1.dp, if (on) Ink.pandan else Ink.line, shape)) {
                            picture(x)
                            if (on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.check, 11.dp, Ink.on) }
                        }
                        Txt(name(x), type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold), Modifier.pointerInput(Unit) { detectTapGestures { latest() } }, maxLines = 1)
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private val TINTS = listOf(0xFF5A5A, 0xFF9A3D, 0xF2C94C, 0x5FD08A, 0x35C4D7, 0x5B8CFF, 0x9B6BFF, 0xFF7AB8)

/** A colour of its own for the light or the glass: none ([none]), the app's accent where [accent], one of a few, or any at all from the picker under them. */
@Composable
internal fun TintLine(name: String, now: Int, none: String, accent: Boolean, set: (Int) -> Unit) {
    val type = LocalType.current; var open by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(set); val own = now >= 0 && now !in TINTS
    @Composable fun Dot(on: Boolean, said: String, ground: Modifier, ink: Color = Color(0xFF0B0C0F), sign: androidx.compose.ui.graphics.vector.ImageVector? = null, f: () -> Unit) =
        Box(Modifier.size(38.dp).semantics { contentDescription = said }.pressable(19.dp, onClick = f).border(2.5.dp, if (on) Ink.ivory else Color.Transparent, CircleShape).padding(5.dp).clip(CircleShape).then(ground), Alignment.Center) {
            if (on) Icon(Icons.check, 14.dp, ink) else if (sign != null) Icon(sign, 14.dp, ink) }
    Column(Modifier.foundHere(name).fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(name, settingName(type), Modifier.weight(1f), 2)
            Txt(if (now == NO_TINT) none else if (now == ACCENT_TINT) tr("The app's colour") else hexOf(now.toLong()), settingNote(type), maxLines = 1)
        }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            Dot(now == NO_TINT, none, Modifier.background(Brush.sweepGradient(listOf(Color(0xFFFF7A7A), Color(0xFFF2C94C), Color(0xFF5FD08A), Color(0xFF5B8CFF), Color(0xFF9B6BFF), Color(0xFFFF7A7A))).takeIf { !accent } ?: SolidColor(Ink.line)), if (accent) Ink.ivory else Color(0xFF0B0C0F), if (accent) Icons.close else null) { open = false; latest(NO_TINT) }
            if (accent) Dot(now == ACCENT_TINT, tr("The app's colour"), Modifier.background(Ink.pandan), Ink.on, Icons.palette) { open = false; latest(ACCENT_TINT) }
            for (t in TINTS) Dot(now == t, hexOf(t.toLong()), Modifier.background(opaque(t.toLong()))) { open = false; latest(t) }
            Dot(own, tr("Any colour"), Modifier.background(if (own) opaque(now.toLong()) else Ink.line), if (own) Color(0xFF0B0C0F) else Ink.ivory, Icons.plus) { open = !open; if (open && now < 0) latest(TINTS[5]) }
        }
        if (open) ColourPicker(name, (if (now >= 0) now else TINTS[5]).toLong(), TINTS.map { it.toLong() }, onClose = { open = false }) { latest(it.toInt() and 0xFFFFFF) }
    }
}

/** A video on a phone held sideways, with its bars as they are set: the title's own picture in the middle of it. */
@Composable
private fun BarsPreview(src: ImageBitmap, b: BarLight, modifier: Modifier) {
    val glance = remember(src) { glanceOf(src) }
    val at = remember { fitted(21f, 9f, 16f / 9f).let { val d = .03f; Rect(it.left + d, 0f, it.right - d, 1f) } }
    val glow = remember(glance, b) { if (b.on) painted(barGlow(glance, at, b)) else null }
    Box(modifier.fillMaxWidth().widthIn(max = 560.dp).aspectRatio(21f / 9f).clip(RoundedCornerShape(18.dp)).border(1.dp, Ink.line, RoundedCornerShape(18.dp)).drawBehind {
        drawRect(Color.Black); glow?.let { stretched(it) }
        val w = size.width * (at.right - at.left); val left = size.width * at.left
        // The poster's own part a little below its top, where faces are.
        val sh = (src.width * size.height / w).toInt().coerceIn(1, src.height)
        drawImage(src, IntOffset(0, ((src.height - sh) * .24f).toInt()), IntSize(src.width, sh), IntOffset(left.toInt(), 0), IntSize(w.toInt(), size.height.toInt()), filterQuality = FilterQuality.High)
    })
}

/** A glow over all there is to draw on. */
internal fun DrawScope.stretched(glow: ImageBitmap, alpha: Float = 1f) = drawImage(glow, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1), alpha = alpha, filterQuality = FilterQuality.High)
