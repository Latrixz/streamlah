package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * How the player's controls look, as each person likes them (Fallingsky on Discord, "Better player ui"): how dark the picture goes
 * behind them, glass behind the buttons or none, and which buttons are on which bar, in their own order (Settings → Player → Controls).
 * What the app has always had is the start: nobody sees a change they didn't choose.
 */

/** How dark the picture goes while the controls show: [Strong] as it always was, [Soft] at the top and bottom edges only, [None], or [Own] ([Prefs.shadeLevel]). */
enum class Shade(val word: String) { Strong("Strong"), Soft("Gentle"), None("None"), Own("My own"); val label get() = tr(word) }

/** What is behind the buttons: nothing but the shading ([Picture]), one glass pill behind each run of them ([Grouped]), or one behind each ([Separate]). */
enum class ButtonGround(val word: String) { Picture("No background"), Grouped("Grouped"), Separate("Separate"); val label get() = tr(word) }

/** The buttons on each bar, in their order, by [Ctl]'s names (one this version doesn't know is passed over). Those on none are in More. */
@Serializable @Immutable
data class ButtonBars(
    val top: List<String> = emptyList(), val middle: List<String> = emptyList(), val bottom: List<String> = emptyList(),
    /** A computer's own bars ([Bars.computer]); null: the app's. */ val computer: ButtonBars? = null,
    /** 0 in bars kept before a computer had bars of its own ([read]). */ val v: Int = 0,
)

/** Each kind of device has its own: a phone's player isn't a computer's or a television's. */
enum class BarsKind { Touch, Desk, Tv }

/** The bars a person puts buttons on, and Not shown. */
enum class ControlBar(val word: String) { Top("Top bar"), Middle("Middle"), Bottom("Bottom bar"), Off("Not shown"); val label get() = tr(word) }

/** What a television's player has: only its bar along the bottom (its remote moves back and ahead). */
val BarsKind.bars get() = if (this == BarsKind.Tv) listOf(ControlBar.Bottom) else listOf(ControlBar.Top, ControlBar.Middle, ControlBar.Bottom)

/** A button of the player's, that may go on any bar (Minimise only on the top one). */
enum class Ctl(val word: String) {
    Minimise("Minimise"), Bookmark("Bookmark"), /** To another device: a phone, TV or computer with Streamlah, or a TV cast to. */ Cast("Play on another device"), Party("Watch party"), Float("Picture in picture"), Turn("Turn the screen"), Lock("Lock"),
    Rewind("{1} seconds back"), Play("Play"), Ahead("{1} seconds ahead"),
    /** 85 seconds on, past an anime's opening in one press (asked for): on no bar until put on one. */ Skip("{1} seconds ahead"), Previous("Previous episode"), Next("Next episode"), Time("Time and length"),
    Episodes("Episodes"), Subtitles("Subtitles"), Speech("Time by speech"), Audio("Audio"), Sources("Sources"), Quality("Quality"), More("More"), Fit("Picture"),
    Volume("Volume"),
    /** The sound off and on again in one press (issue 36: through Live TV's adverts): on no bar, nor in More, until the person puts it on one. */
    Mute("Mute"),
    Full("Full screen"),
    /** A phone's time and how full its battery is (its own bar being hidden): on any bar as the buttons are (asked on Discord), the top's to begin with where [Prefs.playerClock]. */
    Clock("Time and battery"),
    /** How fast it plays, named by its speed (1x), the card of speeds with 1x a tap away (asked on Discord: the bar's speed button was gone, and with it the way back to normal); before the picture's fit. */
    Speed("Speed");
    fun label(step: Int) = if (this == Rewind || this == Ahead) tr(word, step) else if (this == Skip) tr(word, SKIP_SECONDS) else tr(word)
    /** Opens the player's panel, whose tabs have More among them. Episodes isn't one: a film has none. */
    val opensPanel get() = this == Subtitles || this == Audio || this == Sources || this == Quality
    /** One of the choices drawn as the bar's own (a panel's, the picture's fit, Time by speech), named where names are on. */
    val choice get() = this == Episodes || this == Subtitles || this == Speech || this == Audio || this == Sources || this == Quality || this == More || this == Speed || this == Fit
    fun icon(step: Int): ImageVector = when (this) {
        Minimise -> PlayerIcons.minimise; Bookmark -> Icons.bookmark; Cast -> PlayerIcons.tv; Party -> PlayerIcons.people; Float -> PlayerIcons.float
        Turn -> PlayerIcons.turn; Lock -> PlayerIcons.lock; Rewind -> PlayerIcons.rewind(step); Play -> PlayerIcons.play; Ahead -> PlayerIcons.ahead(step); Skip -> PlayerIcons.ahead(SKIP_SECONDS)
        Previous -> PlayerIcons.previous; Next -> PlayerIcons.next; Time -> Icons.clock; Episodes -> PlayerIcons.episodes; Subtitles -> PlayerIcons.captions
        Speech -> PlayerIcons.timed; Audio -> PlayerIcons.audio; Sources -> PlayerIcons.streams; Quality -> PlayerIcons.quality; More -> PlayerIcons.more
        Fit -> PlayerIcons.fit; Volume -> PlayerIcons.sound; Mute -> PlayerIcons.mute; Full -> PlayerIcons.full; Clock -> Icons.clock; Speed -> Icons.speed
    }
    /** Whether this kind of device has it at all. */
    fun on(k: BarsKind, canFloat: Boolean) = when (this) {
        Minimise, Lock -> k != BarsKind.Tv
        Turn -> k == BarsKind.Touch
        Float -> canFloat && k != BarsKind.Tv
        Volume, Full -> k == BarsKind.Desk
        Clock -> k == BarsKind.Touch
        else -> true
    }
}

/** The player's buttons as the app has always had them: everything, or Minimal's few (the timeline and play); a TV's previous and next where [turn];
 *  a phone's time and battery first on the top bar where [clock]. */
fun standardBars(k: BarsKind, minimal: Boolean, turn: Boolean, clock: Boolean = false): Bars {
    val time = if (clock) listOf(Ctl.Clock) else emptyList()
    val choices = listOf(Ctl.Episodes, Ctl.Subtitles, Ctl.Speech, Ctl.Audio, Ctl.Sources, Ctl.Quality, Ctl.More, Ctl.Speed, Ctl.Fit)
    return when (k) {
        BarsKind.Touch -> Bars(time + if (minimal) listOf(Ctl.Minimise) else listOf(Ctl.Minimise, Ctl.Bookmark, Ctl.Cast, Ctl.Party, Ctl.Float, Ctl.Turn, Ctl.Lock),
            if (minimal) listOf(Ctl.Play) else listOf(Ctl.Rewind, Ctl.Play, Ctl.Ahead), listOf(Ctl.Time) + choices)
        BarsKind.Desk -> Bars(if (minimal) listOf(Ctl.Minimise) else listOf(Ctl.Minimise, Ctl.Bookmark, Ctl.Cast, Ctl.Party, Ctl.Float, Ctl.Lock), emptyList(),
            listOf(Ctl.Play) + (if (minimal) emptyList() else listOf(Ctl.Previous, Ctl.Rewind, Ctl.Ahead, Ctl.Next)) + Ctl.Time + choices + listOf(Ctl.Volume, Ctl.Full))
        BarsKind.Tv -> Bars(emptyList(), emptyList(), listOf(Ctl.Play) + (if (turn) listOf(Ctl.Previous, Ctl.Next) else emptyList()) + listOf(Ctl.Time, Ctl.Bookmark, Ctl.Cast, Ctl.Party) + choices)
    }
}

/** The bars as they are drawn: each button on one only, only those this device has, Play always somewhere, and More unless it is hidden and another button opens its panel ([mayHide]).
 *  As kept, the bars are a phone's and a television's, and [computer] a computer's own (null: the app's): a computer's player is laid out
 *  so unlike a phone's (play and seeking on its bottom bar, not in the middle) that bars arranged on a Mac emptied a phone's middle (the owner). */
@Immutable
data class Bars(val top: List<Ctl>, val middle: List<Ctl>, val bottom: List<Ctl>, val computer: Bars? = null) {
    operator fun get(b: ControlBar) = when (b) { ControlBar.Top -> top; ControlBar.Middle -> middle; ControlBar.Bottom -> bottom; ControlBar.Off -> emptyList() }
    fun barOf(c: Ctl) = when (c) { in top -> ControlBar.Top; in middle -> ControlBar.Middle; in bottom -> ControlBar.Bottom; else -> ControlBar.Off }
    val all get() = top + middle + bottom
    /** Whether [c] may be on no bar: not Play; More (jeckson, Discord: some don't need it) while another button opens the panel it is a tab of. */
    fun mayHide(c: Ctl) = c != Ctl.Play && (c != Ctl.More || all.any { it.opensPanel })
    fun with(b: ControlBar, l: List<Ctl>) = when (b) { ControlBar.Top -> copy(top = l); ControlBar.Middle -> copy(middle = l); ControlBar.Bottom -> copy(bottom = l); ControlBar.Off -> this }
    /** [c] taken off its bar, and put at the end of [to] (or on none). */
    fun moved(c: Ctl, to: ControlBar) = Bars(top - c, middle - c, bottom - c, computer).let { if (to == ControlBar.Off) it else it.with(to, it[to] + c) }
    fun stored(): ButtonBars = ButtonBars(top.map { it.name }, middle.map { it.name }, bottom.map { it.name }, computer?.stored(), v = 1)
}

/** What this kind of device draws: the person's own bars, else the app's, made right for it ([Bars]). */
fun barsOf(p: Prefs, k: BarsKind, canFloat: Boolean): Bars = p.playerBars?.read().let { own ->
    (if (k == BarsKind.Desk) own?.computer else own?.clocked(p.playerClock)) ?: standardBars(k, p.minimal, p.turnButtons, p.playerClock)
}.fitted(k, canFloat)

/** The person's own bars with the time and battery first on the top where this phone has it on ([Prefs.playerClock]) and no bar has it yet:
 *  as it was before it went on any bar, and on bars arranged before it could. */
private fun Bars.clocked(clock: Boolean) = if (clock && Ctl.Clock !in all) copy(top = listOf(Ctl.Clock) + top) else this

/** [p] with the time and battery shown or not: first on the top bar, or on none. */
fun Prefs.withClock(on: Boolean): Prefs = if (on) copy(playerClock = true) else copy(playerClock = false, playerBars = playerBars?.read()?.moved(Ctl.Clock, ControlBar.Off)?.stored())

/** The bars as they were stored, every button in them, those this device lacks too. Kept before a computer had bars of its own ([v] 0),
 *  they are a computer's as they were, and a phone's middle emptied by arranging on a computer (play and seeking on the bottom bar) is
 *  the phone's middle again. */
fun ButtonBars.read(): Bars {
    fun l(x: List<String>) = x.mapNotNull { n -> Ctl.entries.firstOrNull { it.name == n } }
    val b = Bars(l(top), l(middle), l(bottom))
    if (v > 0) return b.copy(computer = computer?.read()?.copy(computer = null))
    val seeking = listOf(Ctl.Rewind, Ctl.Play, Ctl.Ahead)
    val phone = if (b.middle.isEmpty() && b.bottom.containsAll(seeking)) b.copy(middle = seeking, bottom = b.bottom - seeking.toSet()) else b
    return phone.copy(computer = b)
}

private fun Bars.fitted(k: BarsKind, canFloat: Boolean): Bars {
    val seen = HashSet<Ctl>()
    fun keep(l: List<Ctl>) = l.filter { it.on(k, canFloat) && seen.add(it) }
    // A television has only its bottom bar: what another put above goes there, first.
    var b = if (k == BarsKind.Tv) Bars(emptyList(), emptyList(), keep(top + middle + bottom)) else Bars(keep(top), keep(middle), keep(bottom))
    // Minimise is on the top bar only.
    if (Ctl.Minimise in b.middle || Ctl.Minimise in b.bottom) b = Bars(b.top + Ctl.Minimise, b.middle - Ctl.Minimise, b.bottom - Ctl.Minimise)
    if (Ctl.Play !in b.all) b = if (k == BarsKind.Touch) b.copy(middle = b.middle + Ctl.Play) else b.copy(bottom = listOf(Ctl.Play) + b.bottom)
    if (Ctl.More !in b.all && !b.mayHide(Ctl.More)) b = b.copy(bottom = b.bottom + Ctl.More)
    return b
}

/** The player's look as a profile keeps it, the same on every device of the profile (the owner): the shading, the buttons' background and
 *  names, Full or Minimal, and the bars. It goes with the profile ([Profile.player]) as its colours and look go, not with the device's settings. */
@Serializable
data class PlayerStyle(
    val shade: Shade = Shade.Strong, val level: Int = 50, val ground: ButtonGround = ButtonGround.Picture,
    val names: Boolean = false, val minimal: Boolean = false, val bars: ButtonBars? = null,
) {
    fun code(): String = styleJson.encodeToString(serializer(), this)
    companion object {
        fun read(code: String?): PlayerStyle? = code?.let { runCatching { styleJson.decodeFromString(serializer(), it) }.getOrNull() }
    }
}
private val styleJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }
fun Prefs.playerStyle() = PlayerStyle(controlShade, shadeLevel.coerceIn(0, 100), buttonGround, buttonNames, minimal, playerBars)
fun Prefs.withStyle(s: PlayerStyle) = copy(controlShade = s.shade, shadeLevel = s.level.coerceIn(0, 100), buttonGround = s.ground, buttonNames = s.names, minimal = s.minimal, playerBars = s.bars)

/** How big the player's controls can be drawn, in hundredths ([Turning.controlSize]). */
val CONTROL_SIZES = listOf(100, 115, 130)

/** How far the skip button goes: an anime's opening, about a minute and a half. */
const val SKIP_SECONDS = 85

/** Those this kind of device has that are on no bar: they are in More. */
fun hiddenOf(b: Bars, k: BarsKind, canFloat: Boolean) = Ctl.entries.filter { it.on(k, canFloat) && it !in b.all }

/** Which of its own a person chose: the app's (Full or Minimal), or their own bars. */
enum class ControlsKind(val word: String, val note: String) {
    Full("Full", "Seeking buttons and the top bar"), Minimal("Minimal", "Just the timeline and play"), Own("My own", "Every button where you put it");
    val label get() = tr(word)
}
fun controlsKindOf(p: Prefs, k: BarsKind) = if (p.playerBars != null) ControlsKind.Own else if (p.minimal && k != BarsKind.Tv) ControlsKind.Minimal else ControlsKind.Full

/** [p] with [c] chosen, on every device: the app's again, or the person's own, starting from what this one shows. */
fun Prefs.withControls(c: ControlsKind, k: BarsKind, canFloat: Boolean): Prefs = when (c) {
    // On a computer, the computer's from what it shows, a phone's the app's.
    ControlsKind.Own -> if (playerBars != null) this else if (k == BarsKind.Desk) withBars(barsOf(this, k, canFloat), k, canFloat) else copy(playerBars = barsOf(this, k, canFloat).stored())
    ControlsKind.Full -> copy(playerBars = null, minimal = false)
    ControlsKind.Minimal -> copy(playerBars = null, minimal = true)
}

/** [p] with the bars this device shows arranged as [b]: one set of bars for every phone and television (the owner). What this one can't show
 *  stays where another put it; a television, with its bottom bar alone, changes the order of what it shows and leaves each button on the bar
 *  it was on. A computer's are its own ([Bars.computer]), on every computer of the profile: a phone's stay as they are, the app's where none. */
fun Prefs.withBars(b: Bars, k: BarsKind, canFloat: Boolean = true): Prefs {
    if (k == BarsKind.Desk) {
        val shared = playerBars?.read() ?: standardBars(BarsKind.Touch, minimal, turnButtons, playerClock)
        return copy(playerBars = shared.copy(computer = b.copy(computer = null)).stored())
    }
    // A phone's time and battery is on as long as it is on a bar; taken off, it stays off.
    val clock = if (k == BarsKind.Touch) Ctl.Clock in b.all else playerClock
    val old = playerBars?.read() ?: return copy(playerBars = b.stored(), playerClock = clock)
    val here = b.all.toSet()
    fun barFor(c: Ctl) = if (k == BarsKind.Tv) old.barOf(c).takeIf { it != ControlBar.Off } ?: ControlBar.Bottom else b.barOf(c)
    val bars = listOf(ControlBar.Top, ControlBar.Middle, ControlBar.Bottom).map { x ->
        val l = b.all.filter { barFor(it) == x }.toMutableList()
        // Those this device doesn't have, back where they were.
        old[x].forEachIndexed { i, c -> if (!c.on(k, canFloat) && c !in here && c !in l) l.add(i.coerceAtMost(l.size), c) }
        l
    }
    return copy(playerBars = Bars(bars[0], bars[1], bars[2], old.computer).stored(), playerClock = clock)
}

private fun black(a: Float) = Color.Black.copy(alpha = a.coerceIn(0f, 1f))

/** Over the whole picture, a phone's and a computer's: dark at the top and bottom, a little in the middle; null where it has none. */
fun shadeOver(p: Prefs): Brush? = when (p.controlShade) {
    Shade.Strong -> Brush.verticalGradient(0f to Color(0xB3000000), .3f to Color(0x40000000), .7f to Color(0x40000000), 1f to Color(0xD9000000))
    Shade.Soft -> Brush.verticalGradient(0f to Color(0x73000000), .22f to Color.Transparent, .72f to Color.Transparent, 1f to Color(0x8C000000))
    Shade.None -> null
    Shade.Own -> (p.shadeLevel / 100f).takeIf { it > 0f }?.let { l -> Brush.verticalGradient(0f to black(.8f * l), .3f to black(.3f * l), .7f to black(.3f * l), 1f to black(.95f * l)) }
}

/** A television's: a band along the bottom, under its bar. */
fun shadeBand(p: Prefs): Brush? = when (p.controlShade) {
    Shade.Strong -> Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)))
    Shade.Soft -> Brush.verticalGradient(listOf(Color.Transparent, Color(0x8C000000)))
    Shade.None -> null
    Shade.Own -> (p.shadeLevel / 100f).takeIf { it > 0f }?.let { l -> Brush.verticalGradient(listOf(Color.Transparent, black(l))) }
}

/** Little or no shading and nothing behind them: each button and word has a soft shadow of its own, to be seen on a bright picture. */
fun keyShadowOf(p: Prefs) = p.buttonGround == ButtonGround.Picture && when (p.controlShade) { Shade.Strong -> false; Shade.Soft, Shade.None -> true; Shade.Own -> p.shadeLevel < 40 }

/** What is behind the player's buttons where they are drawn (only its controls say; elsewhere a button has nothing behind it). */
val LocalGround = staticCompositionLocalOf { ButtonGround.Picture }
/** A soft shadow behind each button ([keyShadowOf]). */
val LocalKeyShadow = staticCompositionLocalOf { false }
/** Whether the player's buttons are glass where glass is on: Settings' small player says, as the app around it may be glass and the player not ([GlassStyle.player]). */
private val LocalKeysLit = staticCompositionLocalOf { true }

/** See-through glass behind a button or a run of them; nearly solid where nothing is to be see-through (Settings, Appearance). */
@Composable
fun Modifier.glass(shape: Shape = CircleShape): Modifier {
    val solid = LocalStore.current.prefs.solid
    // With the Glass look, lit as glass is. Never blurred: that would be done again with every frame of the video.
    return smokeGlass(shape, Color(if (solid) 0xF01A1C22 else 0x6B16181DL), BUTTON_VEIL, Color(0x2EFFFFFF), lit = Ink.glass && LocalKeysLit.current)
}

/** How thick glass over a video is: a button's, a few words', and a card's with more to read. */
internal const val BUTTON_VEIL = .42f
internal const val WORDS_VEIL = .6f
internal const val CARD_VEIL = .82f
/** Over a page of words, which would be read through anything thinner. */
internal const val PAGE_VEIL = .93f

/**
 * What lies over a video, or is dark on every theme (Discord, KnightX: they were black panes on glass): with glass on, a light grey smoke lit from the top with a bright rim,
 * as the glass is set ([GlassDials]); else [plain], with [edge] around it. White words are read on it, so where there are words it never gets much clearer than [veil].
 * [rim] off: a bar that goes from edge to edge of the screen. [lit]: whether it is glass.
 */
fun Modifier.smokeGlass(shape: Shape, plain: Color, veil: Float = WORDS_VEIL, edge: Color? = null, rim: Boolean = true, lit: Boolean = Ink.glass): Modifier {
    if (!lit) return background(plain, shape).then(if (edge != null) Modifier.border(1.dp, edge, shape) else Modifier)
    val d = Ink.glassAs.dials; val shine = d.rim / 50f
    return background(smoke(d, veil), shape).background(Brush.verticalGradient(0f to Color(0x33FFFFFF), .45f to Color(0x0DFFFFFF), 1f to Color(0x1AFFFFFF)), shape)
        .then(if (rim) Modifier.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = (.5f * shine).coerceAtMost(1f)), Color.White.copy(alpha = (.18f * shine).coerceAtMost(1f)))), shape) else Modifier)
}
/** The smoke in it: with the glass's own colour where it has one. */
internal fun smoke(d: GlassDials, veil: Float): Color {
    val of = d.colour(Ink.pandan)?.let { mixed(SMOKE, it, .3f) } ?: SMOKE
    return of.copy(alpha = if (veil <= BUTTON_VEIL) d.veil(veil) else if (d.clear <= 50) d.veil(veil) else veil * (1f - .2f * (d.clear - 50) / 50f))
}
private val SMOKE = Color(0xFF2C313C)

/** A run of buttons: on one pill of glass where they are [Grouped][ButtonGround.Grouped]. */
@Composable
fun GlassRun(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val on = LocalGround.current == ButtonGround.Grouped
    Row(modifier.then(if (on) Modifier.glass(RoundedCornerShape(26.dp)).padding(horizontal = 4.dp) else Modifier), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** A soft dark round under a button, where [LocalKeyShadow] says. */
@Composable
fun KeyShadow(size: Dp) { if (LocalKeyShadow.current) Box(Modifier.size(size).background(Brush.radialGradient(listOf(Color(0x66000000), Color.Transparent)), CircleShape)) }

/** One of the player's buttons, to be pressed. */
class PKey(val icon: ImageVector, val label: String, val go: () -> Unit, val tint: Color = Color.White)

/** What the player's buttons do, where they are drawn; a button whose is null isn't there now. */
class BarActs(
    val step: Int, val playing: Boolean, val toggle: () -> Unit, val stepBy: (Long) -> Unit, val turn: (Int) -> Unit, val hasPrevious: Boolean, val hasNext: Boolean,
    val party: (PartyView) -> Unit, val partyOn: Boolean,
    val minimise: (() -> Unit)? = null, val mark: (() -> Unit)? = null, val marked: Boolean = false, val cast: (() -> Unit)? = null, val casting: Boolean = false,
    val float: (() -> Unit)? = null, val rotate: (() -> Unit)? = null, val lock: (() -> Unit)? = null,
    val volume: (() -> Unit)? = null, val soundOn: Boolean = true, val full: (() -> Unit)? = null, val isFull: Boolean = false,
    /** The speeds: a phone's and a computer's card, a television's More; [speedNow] how fast it plays. */ val speed: (() -> Unit)? = null, val speedNow: Float = 1f,
    /** The sound off or on again ([CastAware.silence]); [muted] while it is off. */ val mute: (() -> Unit)? = null, val muted: Boolean = false,
    /** A television's: a phone is what it mostly goes to ([Ctl.Cast]). */ val toPhone: Boolean = false,
)

/** [c]'s buttons as they are now (the watch party's and, while one is on, its chat); none where it isn't there, or is drawn its own way (the time, the choices). */
fun keysOf(c: Ctl, a: BarActs): List<PKey> = when (c) {
    Ctl.Minimise -> a.minimise?.let { listOf(PKey(PlayerIcons.minimise, tr("Minimise"), it)) }
    Ctl.Bookmark -> a.mark?.let { listOf(PKey(Icons.bookmark, if (a.marked) tr("Remove bookmark") else tr("Bookmark"), it, if (a.marked) Ink.pandan else Color.White)) }
    Ctl.Cast -> a.cast?.let { listOf(PKey(if (a.casting) PlayerIcons.casting else if (a.toPhone) PlayerIcons.phone else PlayerIcons.tv, if (a.casting) tr("Stop casting") else tr("Play on another device"), it, if (a.casting) Ink.pandan else Color.White)) }
    Ctl.Party -> listOfNotNull(PKey(PlayerIcons.people, tr("Watch party"), { a.party(PartyView.Room) }), if (a.partyOn) PKey(PlayerIcons.chat, tr("Chat"), { a.party(PartyView.Chat) }) else null)
    Ctl.Float -> a.float?.let { listOf(PKey(PlayerIcons.float, tr("Picture in picture"), it)) }
    Ctl.Turn -> a.rotate?.let { listOf(PKey(PlayerIcons.turn, tr("Turn the screen"), it)) }
    Ctl.Lock -> a.lock?.let { listOf(PKey(PlayerIcons.lock, tr("Lock"), it)) }
    Ctl.Rewind -> listOf(PKey(PlayerIcons.rewind(a.step), tr("{1} seconds back", a.step), { a.stepBy(-a.step * 1000L) }))
    Ctl.Ahead -> listOf(PKey(PlayerIcons.ahead(a.step), tr("{1} seconds ahead", a.step), { a.stepBy(a.step * 1000L) }))
    Ctl.Skip -> listOf(PKey(PlayerIcons.ahead(SKIP_SECONDS), tr("{1} seconds ahead", SKIP_SECONDS), { a.stepBy(SKIP_SECONDS * 1000L) }))
    Ctl.Play -> listOf(PKey(if (a.playing) PlayerIcons.pause else PlayerIcons.play, if (a.playing) tr("Pause") else tr("Play"), a.toggle))
    Ctl.Previous -> if (a.hasPrevious) listOf(PKey(PlayerIcons.previous, tr("Previous episode"), { a.turn(-1) })) else null
    Ctl.Next -> if (a.hasNext) listOf(PKey(PlayerIcons.next, tr("Next episode"), { a.turn(1) })) else null
    Ctl.Volume -> a.volume?.let { listOf(PKey(if (a.soundOn) PlayerIcons.sound else PlayerIcons.mute, tr("Volume"), it)) }
    Ctl.Mute -> a.mute?.let { listOf(PKey(if (a.muted) PlayerIcons.mute else PlayerIcons.sound, if (a.muted) tr("Unmute") else tr("Mute"), it, if (a.muted) Ink.pandan else Color.White)) }
    Ctl.Speed -> a.speed?.let { listOf(PKey(Icons.speed, speedLabel(a.speedNow), it, if (a.speedNow != 1f) Ink.pandan else Color.White)) }
    Ctl.Full -> a.full?.let { listOf(PKey(if (a.isFull) PlayerIcons.unfull else PlayerIcons.full, if (a.isFull) tr("Leave full screen") else tr("Full screen"), it)) }
    else -> null
} ?: emptyList()

private val screenBrush = Brush.linearGradient(listOf(Color(0xFF8FB7D9), Color(0xFFC9B48E), Color(0xFF55684A)))

/** The player as these settings make it, drawn small: its shading, what is behind its buttons, and each bar's buttons in their order. */
@Composable
fun ControlsPreview(p: Prefs, k: BarsKind, canFloat: Boolean, modifier: Modifier = Modifier) =
    CompositionLocalProvider(LocalKeysLit provides p.lights.glass.player) { DrawnControls(p, k, canFloat, modifier) }

@Composable
private fun DrawnControls(p: Prefs, k: BarsKind, canFloat: Boolean, modifier: Modifier) {
    val type = LocalType.current; val wide = LocalWide.current
    val bars = barsOf(p, k, canFloat)
    val ground = p.buttonGround
    val small = type.small.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
    val shadow = keyShadowOf(p)
    @Composable fun Mark(c: Ctl, size: Dp = 15.dp) {
        val words = c == Ctl.Time || c == Ctl.Clock
        Box((if (words) Modifier.height(size + 12.dp).widthIn(min = size + 12.dp) else Modifier.size(size + 12.dp)).then(if (ground == ButtonGround.Separate) Modifier.glass(if (words) RoundedCornerShape(12.dp) else CircleShape) else Modifier), Alignment.Center) {
            if (shadow && !words) KeyShadow(size + 12.dp)
            if (c == Ctl.Clock) Row(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt("21:40", small); MiniRing() }
            else if (words) Txt("18:32", small, Modifier.padding(horizontal = 6.dp)) else Icon(if (c == Ctl.Play) PlayerIcons.pause else c.icon(10), size, Color.White)
        }
    }
    @Composable fun Run(l: List<Ctl>, size: Dp = 15.dp) = CompositionLocalProvider(LocalGround provides ground) { GlassRun { for (c in l) Mark(c, size) } }
    Box(modifier.fillMaxWidth().height(if (wide) 210.dp else 170.dp).clip(RoundedCornerShape(18.dp)).background(screenBrush)) {
        // A dark hill, so the shading shows on what is bright and what isn't.
        Box(Modifier.align(Alignment.BottomStart).padding(start = 60.dp).size(90.dp, 110.dp).background(Color(0xFF2A3A28), RoundedCornerShape(topStart = 45.dp, topEnd = 45.dp)))
        (if (k == BarsKind.Tv) shadeBand(p) else shadeOver(p))?.let { b -> Box(Modifier.fillMaxSize().then(if (k == BarsKind.Tv) Modifier.padding(top = 60.dp) else Modifier).background(b)) }
        Txt(tr("Preview"), type.small.copy(fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, color = Ink.on),
            // Above the bottom bar's end, as the top bar's buttons are at the top's, as in the player.
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 50.dp).background(Ink.pandan, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
        if (k != BarsKind.Tv) {
            // As the player's top bar: the way back and the title at the left, the buttons at the right; on a phone held upright, the
            // buttons on a line of their own under the title, at the right.
            val tops = bars.top; val apart = !wide && tops.isNotEmpty()
            Column(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp), Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Row(Modifier.then(if (ground == ButtonGround.Grouped) Modifier.glass(RoundedCornerShape(20.dp)).padding(end = 10.dp) else Modifier), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(27.dp).then(if (ground == ButtonGround.Separate) Modifier.glass() else Modifier), Alignment.Center) { Icon(PlayerIcons.back, 15.dp, Color.White) }
                            Box(if (ground == ButtonGround.Separate) Modifier.glass(RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 3.dp) else Modifier) { Txt(tr("Title"), small) }
                        }
                    }
                    if (!apart) Run(tops)
                }
                if (apart) Row(Modifier.fillMaxWidth(), Arrangement.End) { Run(tops) }
            }
            if (bars.middle.isNotEmpty()) Row(Modifier.align(Alignment.Center).offset(y = (-6).dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                CompositionLocalProvider(LocalGround provides if (ground != ButtonGround.Picture) ButtonGround.Separate else ground) {
                    for (c in bars.middle) if (c == Ctl.Play) Box(Modifier.size(42.dp).then(if (ground != ButtonGround.Picture) Modifier.glass() else Modifier.smokeGlass(CircleShape, Color(0x66000000), BUTTON_VEIL, lit = Ink.glass && LocalKeysLit.current)), Alignment.Center) { Icon(PlayerIcons.pause, 20.dp, Color.White) }
                    else if (c == Ctl.Time || c == Ctl.Clock) Mark(c, 20.dp)
                    else Box(Modifier.size(32.dp).then(if (ground != ButtonGround.Picture) Modifier.glass() else Modifier), Alignment.Center) { if (shadow) KeyShadow(32.dp); Icon(c.icon(10), 16.dp, Color.White) }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(3.dp).background(Color.White.copy(alpha = .35f), CircleShape)) { Box(Modifier.fillMaxWidth(.38f).fillMaxHeight().background(Ink.pandan, CircleShape)) }
            val cut = bars.bottom.indexOf(Ctl.Time)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                if (cut >= 0) Run(bars.bottom.take(cut + 1))
                Spacer(Modifier.weight(1f))
                Run(bars.bottom.drop(cut + 1))
            }
        }
    }
}

/** The three ways to have the controls, side by side, each drawn small: the app's Full and Minimal (not a television's), and the person's own. */
@Composable
fun ControlsTiles(now: ControlsKind, tv: Boolean, modifier: Modifier = Modifier, set: (ControlsKind) -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(12.dp), Arrangement.spacedBy(10.dp)) {
        for (c in ControlsKind.entries) {
            if (tv && c == ControlsKind.Minimal) continue
            val on = c == now; val shape = RoundedCornerShape(14.dp)
            Column(Modifier.weight(1f).pressable(14.dp) { set(c) }.background(Ink.well, shape).border(1.5.dp, if (on) Ink.pandan else Ink.line, shape).padding(8.dp), Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(9.dp)).background(Brush.linearGradient(listOf(Color(0xFF3B2A5A), Color(0xFF7A3B4A), Color(0xFF1D1A2A))))) {
                    val faint = Color.White.copy(alpha = .45f)
                    if (c != ControlsKind.Minimal) {
                        Box(Modifier.align(Alignment.TopCenter).padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .3f), CircleShape))
                        Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(11.dp).background(if (c == ControlsKind.Own) Ink.pandan else faint, CircleShape)); Box(Modifier.size(17.dp).background(Color.White.copy(alpha = .8f), CircleShape)); Box(Modifier.size(11.dp).background(faint, CircleShape))
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .3f), CircleShape)) { Box(Modifier.fillMaxWidth(.4f).fillMaxHeight().background(Ink.pandan, CircleShape)) }
                }
                Column(Modifier.padding(horizontal = 2.dp)) {
                    Txt(c.label, type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold))
                    Txt(tr(c.note), settingNote(type), maxLines = 2)
                }
            }
        }
    }
}

/**
 * Each bar's buttons, to be put in order and on another bar: held, one lifts and is dragged along its bar (or the arrows and a remote's
 * Left and Right move it), as a television's home arranges (Arrange.kt); pressed, it asks which bar it goes on, Not shown among them.
 * Anything done here makes the buttons the person's own ([ControlsKind.Own]).
 */
fun LazyListScope.buttonBars(p: Prefs, k: BarsKind, canFloat: Boolean, nav: Nav, set: ((Prefs) -> Prefs) -> Unit) {
    heading(tr("Where the buttons go"))
    val bars = barsOf(p, k, canFloat)
    fun choose(c: Ctl) {
        val places = (if (c == Ctl.Minimise) listOf(ControlBar.Top) else k.bars) + (if (bars.mayHide(c)) listOf(ControlBar.Off) else emptyList())
        nav.sheet = Sheet(c.label(p.step), tr("Which bar it is on"), places.map { b -> b.label to { set { q -> q.withBars(barsOf(q, k, canFloat).moved(c, b), k, canFloat) } } }, places.indexOf(bars.barOf(c)))
    }
    for (b in k.bars + ControlBar.Off) item("bar ${b.name}", SettingRow) {
        val here = if (b == ControlBar.Off) hiddenOf(bars, k, canFloat) else bars[b]
        BarLine(b, here, p.step, b != ControlBar.Off, ::choose) { l -> set { q -> q.withBars(barsOf(q, k, canFloat).with(b, l), k, canFloat) } }
    }
    aside(if (k == BarsKind.Desk) tr("Drag a button to move it along its bar; click it to choose its bar. Back and the title stay at the top. Those not shown are in More.")
        else tr("Hold a button to move it along its bar; press it to choose its bar. Back and the title stay at the top. Those not shown are in More."), top = 4.dp)
    if (Ctl.More !in bars.all) bars.all.firstOrNull { it.opensPanel }?.let { aside(tr("More is hidden. To open it, press {1} and choose its tab.", it.label(p.step)), top = 4.dp) }
}

@Composable
private fun BarLine(bar: ControlBar, here: List<Ctl>, step: Int, arranges: Boolean, choose: (Ctl) -> Unit, save: (List<Ctl>) -> Unit) {
    val type = LocalType.current
    val w = 86.dp
    val along = rememberLazyListState()
    val arr = rememberRowArranging(along, w, 8.dp, { here.map { it.name } }, grabs = true) { l -> save(l.mapNotNull { n -> Ctl.entries.firstOrNull { it.name == n } }) }
    val moving = arr.moving
    val shown = arr.shown(here) { it.name }
    Column(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 30.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(bar.label, settingName(type), Modifier.weight(1f), 1)
            if (moving != null) {
                val c = Ctl.entries.firstOrNull { it.name == moving }
                Button(tr("Another bar")) { arr.done(); c?.let(choose) }
                Button(tr("Done"), Icons.check, Look.Primary) { arr.done() }
            }
        }
        if (moving != null) Txt(tr("Drag it into place, or use the arrows"), settingNote(type), Modifier.padding(horizontal = 16.dp), 2)
        if (shown.isEmpty()) Txt(tr("None"), settingNote(type), Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        else LazyRow(Modifier.fillMaxWidth().mouseDrags(along), along, PaddingValues(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown.size, key = { shown[it].name }) { i ->
                val c = shown[i]; val me = c.name == moving
                Box(if (arranges) arranged(arr, c.name, here) else Modifier) {
                    val shape = RoundedCornerShape(12.dp)
                    Column(Modifier.width(w).height(74.dp).pressable(12.dp, onLong = { if (arranges) arr.hold(c.name) else choose(c) }) { if (moving == null) choose(c) else if (me) arr.done() else arr.moving = c.name }
                        .background(Ink.well, shape).border(if (me) 2.dp else 1.dp, if (me) Ink.pandan else Ink.line, shape).padding(horizontal = 6.dp, vertical = 8.dp),
                        Arrangement.spacedBy(5.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                        Icon(c.icon(step), 20.dp, if (bar == ControlBar.Off) Ink.mute else Ink.ivory)
                        Txt(c.label(step), type.small.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, color = if (bar == ControlBar.Off) Ink.mute else Ink.ivory), maxLines = 2)
                    }
                    if (arranges) ArrangeArrows(arr, c.name, -(10).dp)
                }
            }
        }
    }
}

/** The battery's ring drawn small, for a preview. */
@Composable
private fun MiniRing() = Box(Modifier.size(15.dp).border(1.5.dp, Color.White.copy(alpha = .75f), CircleShape))
