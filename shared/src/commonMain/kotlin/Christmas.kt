package com.streamlah

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.sin

/**
 * Christmas, 1 to 25 December ([snowSeason]), beyond the snow: a Santa hat on the corner picture, holly by the logo, fairy
 * lights and pine along Home and Explore's top, snow resting on the tabs and some cards, a row of Christmas films, the days left to the 25th, three looks to try
 * and a greeting on the day. All off with Settings › Appearance › Christmas touches, and gone by themselves on the 26th.
 * On a TV only what is still and useful shows: the row and the days; nothing is hung on its screen.
 */
val Store.christmasNow get() = prefs.christmas && snowSeason(platform.today())

/** The hung things (hat, holly, lights, snow on the tabs): never on a TV, nor the cards ([ChristmasCards]). */
val Store.christmasDressed get() = christmasNow && !platform.isTv

/** A stable third of titles wear settled snow: the same title keeps it across Home, Explore, Nuvio, add-ons and Search. */
fun christmasSnowed(key: String) = (key.hashCode() and Int.MAX_VALUE) % 3 == 0

/** Days left to the 25th, by this device's date; null outside the season. */
fun daysToChristmas(today: String): Int? {
    if (!snowSeason(today)) return null
    val d = today.substring(8, 10).toIntOrNull() ?: return null
    return 25 - d
}

/** A look to try for the season: a theme with the colour that suits it. */
class ChristmasLook(val word: String, val room: Room, val accent: Accent) { val label get() = tr(word) }
val christmasLooks = listOf(ChristmasLook("Pine", Room.Pine, Accent.Red), ChristmasLook("Cranberry", Room.Cranberry, Accent.Orange), ChristmasLook("Snow", Room.Light, Accent.Red))

/** Takes [l] for the season, keeping what was set to go back to on the 26th ([endChristmasLook]). */
fun Store.tryChristmasLook(l: ChristmasLook) {
    setPrefs { it.copy(roomBack = it.roomBack ?: it.room.takeIf { r -> !r.seasonal }, accentBack = it.accentBack ?: it.accent, room = l.room, accent = l.accent, christmasOffered = true) }
}

/** From the 26th: the theme from before comes back; a Christmas room with nothing to go back to goes to Dark. */
fun Store.endChristmasLook() {
    if (prefs.roomBack == null && prefs.accentBack == null && !prefs.room.seasonal) return
    setPrefs { it.copy(room = it.roomBack ?: if (it.room.seasonal) Room.Ink else it.room, accent = it.accentBack ?: it.accent, roomBack = null, accentBack = null) }
}

/** Home's chip with the days to the 25th: pressed, the Christmas films. There only while the films are there to open, and only in Movies (not Anime, Audiobooks…). */
@Composable
fun ChristmasChip(nav: Nav, small: Boolean, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    if (!store.christmasNow || store.prefs.mediaNow != Media.Films || store.explore.christmasTitles.size < 4) return
    val days = daysToChristmas(store.platform.today()) ?: return
    val word = when (days) { 0 -> tr("Merry Christmas!"); 1 -> tr("Christmas is tomorrow"); else -> tr("{1} days to Christmas", days) }
    val type = LocalType.current
    val round = RoundedCornerShape(19.dp)
    Row(modifier.pressable(19.dp) { nav.push(christmasPage(store)) }.height(38.dp).background(Color(0xFFD9434B).copy(alpha = if (Ink.light) .14f else .2f), round).border(1.dp, Color(0xFFD9434B).copy(alpha = .45f), round)
        .padding(horizontal = if (small) 10.dp else 14.dp).semantics { contentDescription = word }, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        MiniTree(17.dp)
        Txt(if (small && days > 0) days.toString() else word, type.label.copy(fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** The Christmas films whole, newest of the popular first (Explore.christmasTitles). */
fun christmasPage(store: Store): Screen = Screen.Listing(tr("Christmas films"), tr("Until the 25th"),
    Pager(store.scope, Page(store.explore.christmasTitles, false)) { Page(emptyList(), false) })

/**
 * On Home while all is calm, never on a TV: once, the three looks of the season to try ([christmasLooks]); and on the 25th,
 * once a year, a Merry Christmas. Each goes for good when pressed or closed; the looks also go unanswered after a while.
 */
@Composable
fun ChristmasCards(nav: Nav, calm: Boolean, modifier: Modifier) {
    val store = LocalStore.current
    // Only once the films are there (TMDB answered): Home is settled, and nothing pops where nothing else of the season could.
    if (!calm || !store.christmasDressed || store.arrivals.since.isNotEmpty() || store.explore.christmasTitles.size < 4) return
    val today = store.platform.today()
    val year = today.take(4).toIntOrNull() ?: return
    val type = LocalType.current
    val p = store.prefs
    if (today.endsWith("-12-25") && p.greetedYear < year) {
        val done = { store.setPrefs { it.copy(greetedYear = year) } }
        Column(modifier.padding(horizontal = 16.dp).padding(bottom = 96.dp).widthIn(max = 440.dp).swipeAway(year) { done() }.background(Color(0xF7261318), RoundedCornerShape(22.dp)).border(1.dp, Color(0xFFD9434B).copy(alpha = .5f), RoundedCornerShape(22.dp)).padding(20.dp).testTag("greeting")) {
            if (store.motion == Motion.Full) Confetti(Modifier.fillMaxWidth().height(16.dp))
            Txt(tr("Merry Christmas, {1}!", store.profile.label), type.title.copy(color = Color(0xFFF5F1E8)), maxLines = 2)
            Txt(tr("Thanks for watching with us this year."), type.body.copy(color = Color(0xFFCBB3B6)), Modifier.padding(top = 6.dp), maxLines = 2)
            Box(Modifier.align(Alignment.End).padding(top = 14.dp).pressable(18.dp) { done() }.background(Color(0xFFD9434B), RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 9.dp)) {
                Txt(tr("Thanks"), type.label.copy(color = Color.White, fontWeight = FontWeight.Bold), maxLines = 1)
            }
        }
    } else if (!p.christmasOffered) {
        // Unanswered a while, it goes, and stays gone: the looks wait in Appearance.
        LaunchedEffect(Unit) { delay(14_000); store.setPrefs { it.copy(christmasOffered = true) } }
        Column(modifier.padding(horizontal = 16.dp).padding(bottom = 96.dp).widthIn(max = 440.dp).swipeAway(Unit) { store.setPrefs { it.copy(christmasOffered = true) } }.background(Color(0xF71E2027), RoundedCornerShape(22.dp)).border(1.dp, Color.White.copy(alpha = .16f), RoundedCornerShape(22.dp)).padding(16.dp).testTag("look offer")) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Txt(tr("Try the Christmas look?"), type.label.copy(color = Color(0xFFF5F1E8), fontWeight = FontWeight.Bold), maxLines = 1)
                Box(Modifier.pressable(16.dp) { store.setPrefs { it.copy(christmasOffered = true) } }.size(32.dp).semantics { contentDescription = tr("Not now") }, Alignment.Center) { Icon(Icons.close, 16.dp, Color(0xFFA4A59F)) }
            }
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                for (l in christmasLooks) Column(Modifier.weight(1f).testTag("look " + l.word).pressable(14.dp) { store.tryChristmasLook(l); store.notice = tr("You can change this any time in {1}.", listOf(tr("Settings"), tr("Appearance")).joinToString(" › ")) }
                    .background(Color(l.room.raised), RoundedCornerShape(14.dp)).border(1.dp, Color(l.room.line), RoundedCornerShape(14.dp)).padding(10.dp), Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(14.dp).background(Color(if (l.room.light) l.accent.deep else l.accent.argb), CircleShape))
                    Txt(l.label, type.small.copy(color = Color(l.room.text), fontWeight = FontWeight.SemiBold), maxLines = 1)
                }
            }
        }
    }
}

/** A little confetti over the greeting: a few pieces falling once. Only while everything moves. */
@Composable
private fun Confetti(modifier: Modifier) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { val start = withInfiniteAnimationFrameNanos { it }; while (t < 1f) withInfiniteAnimationFrameNanos { t = ((it - start) / 2.6e9f).coerceAtMost(1f) } }
    val colors = listOf(Color(0xFFF2C46B), Color(0xFFD9434B), Color(0xFF5FE3B5), Color(0xFFF4F7FB))
    Canvas(modifier.graphicsLayer()) {
        val w = size.width
        for (i in 0 until 14) {
            val x = w * (i + .5f) / 14f + sin(t * 6f + i) * 8.dp.toPx()
            val y = (t * 1.4f - .2f) * (size.height + 26.dp.toPx()) * (.6f + (i % 4) * .15f)
            rotate(i * 40f + t * 240f, Offset(x, y)) { drawRoundRect(colors[i % 4], Offset(x - 2.dp.toPx(), y - 3.5f.dp.toPx()), Size(4.dp.toPx(), 7.dp.toPx()), CornerRadius(1.5f.dp.toPx()), alpha = (1f - t).coerceIn(0f, 1f)) }
        }
    }
}

/** A small tree, drawn: three tiers, a trunk and the star. */
@Composable
fun MiniTree(size: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    val w = this.size.width; val h = this.size.height
    drawRect(Color(0xFF7A4A2A), Offset(w * .44f, h * .78f), Size(w * .12f, h * .22f))
    fun tier(top: Float, half: Float, bottom: Float, c: Color) { val p = Path(); p.moveTo(w / 2, h * top); p.lineTo(w / 2 - w * half, h * bottom); p.lineTo(w / 2 + w * half, h * bottom); p.close(); drawPath(p, c) }
    tier(.08f, .3f, .46f, Color(0xFF2B7A5B)); tier(.3f, .4f, .64f, Color(0xFF1F5E46)); tier(.5f, .48f, .84f, Color(0xFF2B7A5B))
    drawCircle(Color(0xFFF2C46B), w * .09f, Offset(w / 2, h * .08f))
}

/** A Santa hat leaning on the corner of the profile's picture. */
@Composable
fun SantaHat(size: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size * .8f, size * .55f).testTag("hat")) {
    val w = this.size.width; val h = this.size.height
    rotate(-14f, Offset(w * .4f, h * .8f)) {
        val cone = Path()
        cone.moveTo(w * .12f, h * .78f)
        cone.quadraticBezierTo(w * .2f, h * .08f, w * .82f, h * .14f)
        cone.quadraticBezierTo(w * .56f, h * .3f, w * .72f, h * .78f)
        cone.close()
        drawPath(cone, Color(0xFFD9434B))
        drawRoundRect(Color(0xFFF4F7FB), Offset(w * .04f, h * .66f), Size(w * .74f, h * .26f), CornerRadius(h * .13f))
        drawCircle(Color(0xFFF4F7FB), h * .17f, Offset(w * .85f, h * .16f))
    }
}

/** A sprig of holly: two leaves and three berries, by the logo. */
@Composable
fun Holly(size: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size).testTag("holly")) {
    val w = this.size.width; val h = this.size.height
    fun leaf(angle: Float, c: Color) = rotate(angle, Offset(w * .5f, h * .52f)) {
        val p = Path()
        p.moveTo(w * .5f, h * .5f)
        p.quadraticBezierTo(w * .2f, h * .18f, w * .62f, h * .04f)
        p.quadraticBezierTo(w * .56f, h * .3f, w * .5f, h * .5f)
        p.close()
        drawPath(p, c)
    }
    leaf(-52f, Color(0xFF2B7A5B)); leaf(34f, Color(0xFF1F5E46))
    drawCircle(Color(0xFFD9434B), w * .13f, Offset(w * .38f, h * .64f))
    drawCircle(Color(0xFFD9434B), w * .13f, Offset(w * .62f, h * .68f))
    drawCircle(Color(0xFFB03038), w * .11f, Offset(w * .5f, h * .82f))
}

/**
 * Pine and fairy lights along Home and Explore's very top: small bulbs of gold, red and mint, one at a time glowing up and
 * fading. Drawn on a layer of its own; still where nothing moves.
 */
@Composable
fun FairyLights(modifier: Modifier = Modifier) {
    val store = LocalStore.current
    var seconds by remember { mutableFloatStateOf(0f) }
    val moving = store.motion == Motion.Full && !store.still
    if (moving) LaunchedEffect(Unit) {
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { seconds = (it - start) / 1e9f }
    }
    val colors = listOf(Color(0xFFF2C46B), Color(0xFFD9434B), Color(0xFF5FE3B5))
    val wireColor = if (Ink.light) Color(0x4D4A5240) else Color(0xFF3A3F2A)
    Canvas(modifier.fillMaxWidth().height(26.dp).graphicsLayer().testTag("lights")) {
        val w = size.width; val dp = density
        val step = 60f * dp
        val n = (w / step).toInt().coerceAtLeast(4)
        // A quiet garland behind the wire: two staggered rows of short pine needles, never low enough to cover a page's words.
        val pine = if (Ink.light) Color(0xFF2B6A52) else Color(0xFF1F5E46)
        val pine2 = if (Ink.light) Color(0xFF3A8067) else Color(0xFF2B7A5B)
        for (i in 0..n * 3) {
            val x = w * i / (n * 3f)
            val y = (3f + (i % 3) * 2.2f) * dp
            drawLine(if (i % 2 == 0) pine else pine2, Offset(x - 12f * dp, y), Offset(x + 12f * dp, y + 5f * dp), 3.2f * dp)
            drawLine(pine, Offset(x - 8f * dp, y + 5f * dp), Offset(x + 8f * dp, y), 2.4f * dp)
        }
        val wire = Path()
        wire.moveTo(0f, 5f * dp)
        for (i in 0 until n) wire.quadraticBezierTo(w * (i + .5f) / n, (if (i % 2 == 0) 20f else 14f) * dp, w * (i + 1f) / n, 5f * dp)
        drawPath(wire, wireColor, style = Stroke(1.2f * dp))
        // One after another comes up bright, breathes a moment and dims.
        val t = seconds
        for (i in 0 until n) {
            val x = w * (i + .5f) / n
            val y = (if (i % 2 == 0) 16f else 11.5f) * dp
            val c = colors[i % 3]
            val lit = (1f - ((t * .7f) % n.toFloat() - i).let { if (it < 0) it + n else it } / 1.6f).coerceIn(0f, 1f)
            val glow = .35f + lit * .65f
            if (lit > .1f) drawCircle(c.copy(alpha = lit * .35f), 7f * dp, Offset(x, y))
            drawCircle(c.copy(alpha = glow), 3.2f * dp, Offset(x, y))
        }
    }
}

/** A shallow, uneven cap over a chosen poster. Static, and drawn before its badges and saved ribbon so those stay readable. */
@Composable
fun ChristmasCardSnow(width: Dp, modifier: Modifier = Modifier) = Canvas(modifier.width(width).height(18.dp).testTag("card snow")) {
    val w = size.width; val h = size.height
    val snow = if (Ink.light) Color(0xFFC9D6E6) else Color(0xFFF4F7FB)
    val p = Path().apply {
        moveTo(0f, 0f)
        quadraticBezierTo(w * .12f, h * .72f, w * .27f, h * .25f)
        quadraticBezierTo(w * .43f, h * .95f, w * .58f, h * .3f)
        quadraticBezierTo(w * .78f, h * .82f, w, h * .12f)
        lineTo(w, 0f); close()
    }
    drawPath(p, snow, alpha = .92f)
    drawRoundRect(snow, Offset(w * .22f, h * .42f), Size(7.dp.toPx(), 9.dp.toPx()), CornerRadius(4.dp.toPx()), alpha = .92f)
    drawRoundRect(snow, Offset(w * .72f, h * .32f), Size(5.dp.toPx(), 7.dp.toPx()), CornerRadius(3.dp.toPx()), alpha = .92f)
}

/** Snow resting along the top of the tabs' pill, inside its corners. */
fun Modifier.snowCap(on: Boolean): Modifier = if (!on) this else drawWithContent {
    drawContent()
    val w = size.width; val dp = density
    val c = if (Ink.light) Color(0xFFC9D6E6) else Color(0xFFF4F7FB)
    val path = Path()
    val x0 = w * .1f; val x1 = w * .9f
    path.moveTo(x0, 0f)
    val bumps = ((x1 - x0) / (46f * dp)).toInt().coerceAtLeast(3)
    val step = (x1 - x0) / bumps
    var x = x0
    for (i in 0 until bumps) { path.quadraticBezierTo(x + step / 2, (if (i % 2 == 0) 9f else 6f) * dp, x + step, 1.5f * dp); x += step }
    path.lineTo(x1, 0f)
    path.close()
    drawPath(path, c, alpha = .88f)
}
