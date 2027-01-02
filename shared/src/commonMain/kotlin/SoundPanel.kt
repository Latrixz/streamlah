package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Music's Sound: an equaliser, effects and the person's own, over the player (a phone's foot, a wide screen's side) and in Settings, Music.
 * The song goes on under it, so each change is heard as it is made.
 */

internal object SoundIcons {
    val sliders = Icons.huge("M5 3V8M5 14V21", "M2.5 11a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z", "M12 3V13M12 19V21", "M9.5 16a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z", "M19 3V5M19 11V21", "M16.5 8a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z")
    val back = Icons.huge("M8 5L4 9L8 13", "M4 9H14A5 5 0 0 1 14 19H10"); val forth = Icons.huge("M16 5L20 9L16 13", "M20 9H10A5 5 0 0 0 10 19H14")
    private val slow = Icons.huge("M4.5 7.5A9 9 0 1 1 3 12", "M3.5 3.5V7.8H7.8", "M12 7.5V12L15 14")
    private val fast = Icons.huge("M3.5 6V18L11.5 12Z", "M12.5 6V18L20.5 12Z")
    private val tape = Icons.huge("M4 5H20C21.1 5 22 5.9 22 7V17C22 18.1 21.1 19 20 19H4C2.9 19 2 18.1 2 17V7C2 5.9 2.9 5 4 5Z", "M6.2 11a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0 -3.6 0z", "M14.2 11a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0 -3.6 0z", "M7 19L8.5 15.5H15.5L17 19")
    private val hall = Icons.huge("M3 21V11C3 6 7 3 12 3C17 3 21 6 21 11V21", "M7.5 21V12.5C7.5 9.8 9.5 8 12 8C14.5 8 16.5 9.8 16.5 12.5V21")
    private val dream = Icons.huge("M7 18.5C4.2 18.5 2 16.4 2 13.8C2 11.4 3.8 9.5 6.1 9.2C7 6.7 9.3 5 12 5C15.4 5 18.1 7.5 18.4 10.8C20.5 11.2 22 12.9 22 15C22 17 20.4 18.5 18.4 18.5Z")
    private val water = Icons.huge("M12 3C15.5 7 18.5 10.6 18.5 14.4C18.5 18 15.6 21 12 21C8.4 21 5.5 18 5.5 14.4C5.5 10.6 8.5 7 12 3Z", "M9 15C9 16.7 10.3 18 12 18")
    private val wide = Icons.huge("M8 7L3 12L8 17", "M16 7L21 12L16 17", "M3.5 12H20.5")
    val ear = Icons.huge("M7 9.5C7 6.5 9.3 4 12.2 4C15.2 4 17.5 6.4 17.5 9.3C17.5 13.5 13.5 13.8 13.5 17C13.5 18.7 12.4 20 10.8 20C9.4 20 8.4 19.2 8 18", "M10 10C10 8.6 11 7.5 12.2 7.5C13.5 7.5 14.5 8.6 14.5 9.8")
    fun of(e: SoundEffect): ImageVector = when (e) {
        SoundEffect.Slowed -> slow; SoundEffect.SpedUp -> fast; SoundEffect.LateNight -> BookIcons.moon; SoundEffect.SingIt -> Icons.mic; SoundEffect.OldTape -> tape; SoundEffect.BigHall -> hall
        SoundEffect.RoundHead -> BookIcons.headphones; SoundEffect.OldRadio -> MusicIcons.radio; SoundEffect.Dreamy -> dream; SoundEffect.Underwater -> water; SoundEffect.Wide -> wide; SoundEffect.BothEars -> ear
    }
}

/**
 * A panel over music's player, in the app's own colours whatever the player's look: along a phone's foot, the song seen above it; at a wide
 * screen's side. Pressed beside, drawn down by its top or Back closes it. [end]: beside its name (a switch). [first]: where a remote's focus goes in.
 */
@Composable
internal fun BoxScope.NowPanel(name: String, close: () -> Unit, first: FocusRequester, end: (@Composable () -> Unit)? = null, /** Under what scrolls, always in sight. */ foot: (@Composable ColumnScope.() -> Unit)? = null,
    /** Its own ground, in a cover's colours, where it isn't the app's. */ paint: LookPaint? = null, /** A line under its name. */ under: String? = null, /** Over its name. */ above: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val store = LocalStore.current; val wide = LocalWide.current; val still = store.light; val type = LocalType.current
    store.platform.BackHandler(true) { close() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val come = remember { Animatable(if (still) 0f else 1f) }; LaunchedEffect(Unit) { come.animateTo(0f, tween(240, easing = FastOutSlowInEasing)) }
    val shape = if (wide) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp); val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { close() } }.keepsFocus(), if (wide) Alignment.CenterEnd else Alignment.BottomCenter) {
        val high = maxHeight
        // A phone's panel is drawn down by its top, all of it following the finger, and springs back or slides on down and closes (as the shared Drawer does).
        val drop = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); var tall by remember { mutableFloatStateOf(1f) }
        Column((if (wide) Modifier.clearOfTop().padding(20.dp).width(if (paint == null) minOf(480.dp, maxWidth * .56f) else minOf(700.dp, maxWidth * .58f)) else Modifier.widthIn(max = 560.dp).fillMaxWidth()).heightIn(max = if (wide) high - 40.dp else high * (if (paint == null) .86f else .95f))
            .onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f) }
            .graphicsLayer { if (wide) { translationX = size.width * 1.1f * come.value * (if (rtl) -1 else 1) } else translationY = size.height * come.value + drop.value }
            .takesArrows().then(if (paint == null) Modifier.background(Ink.base, shape).thickPane(shape, Ink.base).border(1.dp, Ink.line, shape) else Modifier.background(Brush.verticalGradient(listOf(paint.top, lerp(paint.top, paint.low, .75f), paint.low)), shape).background(Brush.radialGradient(listOf(paint.second.copy(alpha = .75f), Color.Transparent), Offset(Float.POSITIVE_INFINITY, 0f), 900f), shape).border(1.dp, paint.ink.copy(alpha = .1f), shape)).pointerInput(Unit) { detectTapGestures { } }
            .then(if (wide) Modifier else Modifier.navigationBarsPadding()).imePadding().testTag("nowPanel")) {
            Column(Modifier.fillMaxWidth().then(if (wide) Modifier else Modifier.pullsDown(drop, scope, { tall }, close)).padding(horizontal = 20.dp)) {
                if (!wide) Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).size(38.dp, 4.dp).background(if (paint == null) Ink.line else paint.ink.copy(alpha = .35f), RoundedCornerShape(2.dp)))
                above?.invoke(this)
                Row(Modifier.fillMaxWidth().padding(top = if (wide) 18.dp else 8.dp, bottom = 12.dp).heightIn(min = 44.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    if (under == null) Txt(name, type.title.copy(fontSize = 22.sp, lineHeight = 27.sp), Modifier.weight(1f), 2)
                    else Column(Modifier.weight(1f)) { Txt(name, type.title.copy(fontSize = 29.sp, lineHeight = 33.sp), maxLines = 2); Txt(under, type.small.copy(fontSize = 14.sp, lineHeight = 18.sp), Modifier.padding(top = 2.dp), 1) }
                    end?.invoke()
                    if (wide || store.platform.hasWindow) Tap(Icons.close, size = 20.dp, said = tr("Close"), onClick = close)
                }
            }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().then(if (foot == null || store.platform.isTv) Modifier else Modifier.fadesAtFoot()).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = if (foot == null) 20.dp else 26.dp), content = content)
            if (foot != null) Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 18.dp), content = foot)
        }
    }
}

/** What scrolls goes out of sight softly above what stays under it. */
private fun Modifier.fadesAtFoot() = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent { drawContent(); val h = 22.dp.toPx(); drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - h, size.height), androidx.compose.ui.geometry.Offset(0f, size.height - h), androidx.compose.ui.geometry.Size(size.width, h), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn) }

/** The sound's own colours, of the cover of the song that plays: what is deep, the middle, and what is high. */
@Immutable internal class SoundHues(val all: List<Color>) { val across = Brush.horizontalGradient(all); val tile = Brush.linearGradient(all.map { it.toned(.62f, .46f) }) }
@Composable
internal fun rememberSoundHues(art: String?): SoundHues {
    val h = rememberCoverHues(art); val light = LocalNow.current == null && Ink.base.luminance() > .4f
    return remember(h, light) {
        val a = h.first.hsl(); val b = h.second.hsl(); val by = ((b.h - a.h + 540f) % 360f) - 180f; val l = if (light) .5f else .7f
        fun of(hue: Float, s: Float) = Color.hsl(hue.mod(360f), (s * 1.9f).coerceIn(0f, .95f), l)
        SoundHues(listOf(of(a.h, a.s), of(a.h + by / 2, (a.s + b.s) / 2), of(b.h, b.s)))
    }
}
/** The page's ground, deep in the cover's colours: what is on it is always light. */
@Composable
internal fun rememberSoundPaint(art: String?): LookPaint { val h = rememberCoverHues(art); return remember(h) { LookPaint(h.first.toned(.42f, .25f), h.first.toned(.34f, .09f), Color(0xFFFFF8F0), h.second.toned(.45f, .3f), h.second, Color(0xFFFFF8F0)) } }

/** On or off, with its name said: the panel's own switch. */
@Composable
internal fun SoundSwitch(modifier: Modifier = Modifier) {
    val t = LocalStore.current.music.tones; val on = t.now.on; val ink = nowInk; val still = LocalStore.current.light
    val at by animateFloatAsState(if (on) 1f else 0f, if (still) snap() else tween(200))
    Box(modifier.pressable(18.dp) { t.on(!on) }.padding(2.dp).semantics { contentDescription = tr("Sound"); stateDescription = if (on) tr("On") else tr("Off") }.testTag("soundOn")) {
        val knob = nowOn
        Box(Modifier.size(52.dp, 32.dp).drawBehind { drawRoundRect(ink.copy(alpha = .2f + .8f * at), cornerRadius = CornerRadius(size.height / 2)); drawCircle(lerp(ink, knob, at), 13.dp.toPx(), Offset(16.dp.toPx() + 20.dp.toPx() * at, size.height / 2)) })
    }
}

@Composable
internal fun BoxScope.SoundPanel(nav: Nav?, close: () -> Unit) {
    val first = remember { FocusRequester() }; val store = LocalStore.current; val t = store.music.tones; val wide = LocalWide.current; val page = rememberSoundPage()
    val p = store.music.player; val song = p.now; val type = LocalType.current; val paint = rememberSoundPaint(song?.art)
    DisposableEffect(Unit) { onDispose { t.bare(false) } }
    Dressed(LookStyle(), paint) {
        NowPanel(t.using?.name ?: tr("Sound"), close, first, { SoundSwitch() }, if (page.naming == null) ({ SoundFoot(t, page) }) else null, paint = paint, under = if (t.now.on) t.now.sound.said else tr("Songs play as they are"), above = if (wide || song == null) null else ({
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Art(song.title, song.art, 44.dp, radius = 11.dp)
                Column(Modifier.weight(1f)) { Txt(song.title, LocalType.current.label.copy(fontWeight = FontWeight.Bold), maxLines = 1); song.artist?.let { Txt(it, LocalType.current.small, maxLines = 1) } }
                Tap(if (p.playing) Icons.pause else Icons.play, size = 20.dp, said = if (p.playing) tr("Pause") else tr("Play"), modifier = Modifier.background(nowInk.copy(alpha = .12f), CircleShape)) { p.toggle() }
            }
        })) { SoundTabs(nav, first, page, song?.art) }
    }
}

/** What the page of a sound is at: its tab, and a sound being named. */
@Stable internal class SoundPage { var tab by mutableIntStateOf(0); var naming by mutableStateOf<SongSound?>(null); /** The point of a free curve that is held. */ var point by mutableIntStateOf(0) }
@Composable internal fun rememberSoundPage() = remember { SoundPage() }

/** The song as it is while it is held, and what was made kept. */
@Composable
internal fun SoundFoot(t: MusicTones, page: SoundPage, modifier: Modifier = Modifier) {
    val type = LocalType.current; val ink = nowInk; var lit by remember { mutableStateOf(false) }; val still = !t.now.on || t.now.sound.plain
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 50.dp).graphicsLayer { alpha = if (still) .45f else 1f }.border(2.dp, if (lit) ink else Color.Transparent, CircleShape).background(ink.copy(alpha = if (t.bare) .3f else .12f), CircleShape)
            .onFocusChanged { lit = it.isFocused; if (!lit) t.bare(false) }.onKeyEvent { e -> if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter && e.key != Key.Spacebar) false else { if (!still) t.bare(e.type == KeyEventType.KeyDown); true } }.focusable()
            .pointerInput(still) { detectTapGestures(onPress = { if (!still) { t.bare(true); try { tryAwaitRelease() } finally { t.bare(false) } } }) }.semantics { contentDescription = tr("Hold to hear the original"); role = androidx.compose.ui.semantics.Role.Button }.testTag("bare").padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Icon(SoundIcons.ear, 18.dp, ink); Txt(tr("Hold to hear the original"), type.label.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold), maxLines = 2) }
        val can = !t.now.sound.plain
        Box(Modifier.heightIn(min = 50.dp).graphicsLayer { alpha = if (can) 1f else .45f }.pressable(25.dp, ink) { if (can) page.naming = t.now.sound.copy(id = "", name = "") }.background(ink, CircleShape).padding(horizontal = 26.dp).semantics { role = androidx.compose.ui.semantics.Role.Button }, Alignment.Center) {
            Txt(tr("Save"), type.label.copy(color = nowOn, fontWeight = FontWeight.Bold), maxLines = 1) }
    }
}

/** The three pages of [SoundPanel], in the player and in Settings. */
@Composable
internal fun ColumnScope.SoundTabs(nav: Nav?, first: FocusRequester, page: SoundPage = rememberSoundPage(), art: String? = null) {
    val store = LocalStore.current; val t = store.music.tones; val type = LocalType.current; val hues = rememberSoundHues(art)
    // A panel, or a page of Settings, with room for two beside each other.
    SwitchLine(listOf(tr("Equaliser"), tr("Effects"), tr("Your sounds")), page.tab, Modifier.focusRequester(first).focusGroup(), 46.dp, ground = nowInk.copy(alpha = .08f)) { page.tab = it; page.naming = null }
    Spacer(Modifier.height(14.dp))
    page.naming?.let { s -> NameIt(tr("Name this sound"), s.name, s.said, { page.naming = null }) { n -> if (s.id.isEmpty()) t.use(t.save(n, s)) else t.rename(s, n); page.naming = null; page.tab = 2 }; return }
    when (page.tab) {
        0 -> {
            val free = t.now.on && t.now.sound.free
            if (free) FreeCurve(t, page, hues) else Equaliser(t, hues)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SlidingChoice(listOf(tr("Ten bands"), tr("Free curve")), if (free) 1 else 0, Modifier.horizontalScroll(rememberScrollState()), 40.dp, nowInk.copy(alpha = .08f), quiet = true) { page.point = 0; t.free(it == 1) } }
                Round(SoundIcons.back, tr("Undo"), t.undoes) { t.undo() }; Round(SoundIcons.forth, tr("Redo"), t.redoes) { t.redo() }
            }
            if (free) PointSet(t, page, hues) else Presets(t, hues)
            val now = t.now.sound.takeIf { t.now.on } ?: SongSound()
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                val two = maxWidth > 560.dp
                val speed: @Composable (Modifier) -> Unit = { m -> Ruler(tr("Speed"), now.speed, SongSound.SPEEDS, 5, SongSound::speedSaid, listOf(50, 75, 100, 125, 150, 175, 200), hues, m.testTag("songSpeed")) { v -> t.change { it.copy(speed = SongSound.paced(v)) } } }
                val pitch: @Composable (Modifier) -> Unit = { m -> Ruler(tr("Pitch"), now.pitch, -SongSound.MOST..SongSound.MOST, 1, SongSound::pitchSaid, listOf(-12, -6, 0, 6, 12), hues, m.testTag("pitch")) { v -> t.change { it.copy(pitch = v) } } }
                if (two) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(30.dp)) { speed(Modifier.weight(1f)); pitch(Modifier.weight(1f)) }
                else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) { speed(Modifier.fillMaxWidth()); pitch(Modifier.fillMaxWidth()) }
            }
        }
        1 -> {
            val on = if (t.now.on) t.now.sound.effects.map { it.kind!! to it.strong } else emptyList()
            BoxWithConstraints(Modifier.fillMaxWidth()) { val n = if (maxWidth > 560.dp) 3 else 2
                Column(Modifier.fillMaxWidth()) { SoundEffect.entries.chunked(n).forEach { some ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
                    for (e in some) EffectTile(e, on.firstOrNull { it.first == e }?.second, hues, Modifier.weight(1f).fillMaxHeight()) { if (!t.now.on && t.now.sound.strong(e) != null) t.on(true) else t.effect(e) }
                    repeat(n - some.size) { Spacer(Modifier.weight(1f)) } }
                    // How strong, under what was pressed: what is above stays where it is, and a remote's Down comes to it.
                    val dials = on.filter { it.first.dial && it.first in some }
                    if (dials.isNotEmpty()) Carded(Modifier.padding(bottom = 10.dp)) { dials.forEach { (e, k) -> key(e) { Glide(e.label, k, 0..100, 5, { "$it%" }, hues, Modifier.testTag("strong${e.name}")) { v -> t.strong(e, v) } } } }
                } } }
            Carded(Modifier.padding(top = 2.dp)) { Glide(tr("Left or right"), if (t.now.on) t.now.sound.side else 0, -100..100, 10, { SongSound(side = it).sideSaid }, hues, Modifier.testTag("side")) { v -> t.change { it.copy(side = v) } } }
        }
        else -> {
            val using = t.using
            if (t.sounds.isEmpty()) Txt(tr("Save a sound and it is kept here, on all your devices. Which one is on stays with each device."), type.body, Modifier.padding(vertical = 14.dp), 6)
            BoxWithConstraints(Modifier.fillMaxWidth()) { val n = if (maxWidth > 560.dp) 2 else 1
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { t.sounds.chunked(n).forEach { some -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) {
                    for (s in some) key(s.id) { OwnSound(s, s.id == using?.id, hues, Modifier.weight(1f).fillMaxHeight(), { nav?.let { soundMenu(store, it, s) { page.naming = s } } }) { if (s.id == using?.id) nav?.let { soundMenu(store, it, s) { page.naming = s } } else t.use(s) } }
                    repeat(n - some.size) { Spacer(Modifier.weight(1f)) } } } } }
        }
    }
}

/** What can be done with a saved sound. */
internal fun soundMenu(store: Store, nav: Nav, s: SongSound, rename: () -> Unit) { nav.sheet = menuOf(s.name, s.said, listOf(
    Doing(tr("Share"), Icons.share) { shareTone(store, nav, s.name, ToneCode.link(s)) },
    Doing(tr("Rename"), Icons.edit, run = rename),
    Doing(tr("Delete"), Icons.bin, danger = true) { nav.sheet = Sheet(tr("Delete {1}?", s.name), tr("It goes from all your devices"), listOf(tr("Keep it") to {}, tr("Delete") to { store.music.tones.remove(s) })) },
), main = true, art = signArt(SoundIcons.sliders)) }

/** A name asked for inside a panel: Save, or back. Left empty, it is called [said]. */
@Composable
internal fun ColumnScope.NameIt(title: String, was: String, said: String, back: () -> Unit, save: (String) -> Unit) {
    val type = LocalType.current; val text = rememberTextFieldState(was); val field = remember { FocusRequester() }; val store = LocalStore.current
    store.platform.BackHandler(true) { back() }
    LaunchedEffect(Unit) { field.take() }
    Txt(title, type.row, Modifier.padding(bottom = 10.dp), 2)
    // The field and its buttons are the app's own, in its own inks, whatever they stand on.
    AppInks {
        Field(text, said, Modifier.fillMaxWidth().focusRequester(field), ImeAction.Done) { save(text.text.toString()) }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(12.dp)) {
            Button(tr("Back"), modifier = Modifier.weight(1f), onClick = back)
            Button(tr("Save"), look = Look.Primary, modifier = Modifier.weight(1f)) { save(text.text.toString()) }
        }
    }
}

/** What is the app's own, in its own letters and inks, on a ground of another. */
@Composable
private fun AppInks(content: @Composable () -> Unit) { val store = LocalStore.current; CompositionLocalProvider(LocalNow provides null, LocalType provides rememberType(store.platform.hasWindow, store.prefs.letters), content = content) }

// The equaliser

private fun quad(a: Offset, b: Offset, c: Offset, d: Offset, p: Path) = p.cubicTo(b.x + (c.x - a.x) / 6, b.y + (c.y - a.y) / 6, c.x - (d.x - b.x) / 6, c.y - (d.y - b.y) / 6, c.x, c.y)
/** A round line through [all]. */
private fun through(all: List<Offset>) = Path().apply { if (all.isEmpty()) return@apply; moveTo(all[0].x, all[0].y); for (i in 0 until all.size - 1) quad(all[maxOf(i - 1, 0)], all[i], all[i + 1], all[minOf(i + 2, all.size - 1)], this) }
/** The curve of [all] over a ground of its own colours, glowing a little where the device draws freely. */
private fun DrawScope.curve(all: List<Offset>, hues: SoundHues, floor: Float, on: Boolean, ink: Color, glows: Boolean) {
    val line = through(all); val brush = if (on) Brush.horizontalGradient(hues.all, 0f, size.width) else SolidColor(ink.copy(alpha = .4f))
    if (on) { val under = Path().apply { addPath(line); lineTo(all.last().x, floor); lineTo(all[0].x, floor); close() }
        // Its colours fade away downward: drawn as thin slices, each fainter.
        val n = 14; val step = floor / n; clipPath(under) { for (i in 0 until n) drawRect(brush, Offset(0f, i * step), Size(size.width, step + 1f), alpha = .5f * (1f - i / n.toFloat())) } }
    if (on && glows) for ((w, a) in listOf(16f to .07f, 10f to .11f, 6f to .18f)) drawPath(line, brush, a, Stroke(w.dp.toPx(), cap = StrokeCap.Round))
    drawPath(line, brush, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
}
private fun DrawScope.lines(top: Float, floor: Float, ink: Color) { for (i in 0..4) { val y = top + (floor - top) * i / 4; drawRect(ink.copy(alpha = if (i == 2) .22f else .07f), Offset(0f, y), Size(size.width, 1.dp.toPx())) } }
private fun DrawScope.bubble(measure: androidx.compose.ui.text.TextMeasurer, said: String, style: TextStyle, x: Float, y: Float, ink: Color, on: Color) {
    val t = measure.measure(said, style.copy(color = on, fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 1); val w = t.size.width + 22.dp.toPx(); val h = 27.dp.toPx()
    val left = (x - w / 2).coerceIn(2f, size.width - w - 2f); val top = if (y > h + 22.dp.toPx()) y - h - 18.dp.toPx() else y + 20.dp.toPx()
    drawRoundRect(ink, Offset(left, top), Size(w, h), CornerRadius(h / 2)); drawText(t, topLeft = Offset(left + 11.dp.toPx(), top + (h - t.size.height) / 2))
}
private fun dbSaid(db: Int) = (if (db > 0) "+$db" else if (db < 0) "−${-db}" else "0") + " dB"

/** Ten dots on one curve, deep to high, left to right whatever is read. A finger draws one up or down; with a remote Left and Right go between them, Up and Down move one. */
@Composable
private fun Equaliser(t: MusicTones, hues: SoundHues) {
    val type = LocalType.current; val on = t.now.on; val bands = if (on) t.now.sound.bands else SongSound.FLAT; val store = LocalStore.current; val still = store.light; val ink = nowInk; val inkOn = nowOn; val most = SongSound.MOST
    var held by remember { mutableIntStateOf(-1) }; var lit by remember { mutableIntStateOf(-1) }; val measure = rememberTextMeasurer()
    val at = bands.mapIndexed { i, db -> animateFloatAsState(db.toFloat(), if (held == i || still) snap() else tween(220, easing = FastOutSlowInEasing)) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().height(if (maxWidth > 560.dp) 270.dp else 232.dp).drawBehind {
                val top = 14.dp.toPx(); val floor = size.height - 28.dp.toPx(); val mid = (top + floor) / 2; val each = size.width / bands.size
                fun y(db: Float) = mid - (floor - top) / 2 * db / most
                lines(top, floor, ink)
                val dots = at.mapIndexed { i, a -> Offset(each * (i + .5f), y(a.value)) }
                curve(listOf(Offset(0f, dots[0].y)) + dots + Offset(size.width, dots.last().y), hues, floor, on, ink, !still)
                val chosen = if (held >= 0) held else lit
                dots.forEachIndexed { i, d ->
                    if (i == chosen) { drawRect(ink.copy(alpha = .28f), Offset(d.x - .5.dp.toPx(), top), Size(1.dp.toPx(), floor - top)); if (held >= 0) drawCircle(ink.copy(alpha = .18f), 19.dp.toPx(), d) else drawCircle(ink, 16.dp.toPx(), d, style = Stroke(3.dp.toPx())) }
                    drawCircle(ink, (if (i == chosen) 9.dp else 5.dp).toPx(), d)
                    val name = measure.measure(SongSound.hzSaid(i), type.small.copy(fontSize = 11.sp, color = ink.copy(alpha = if (i == chosen) 1f else .62f), fontWeight = if (i == chosen) FontWeight.Bold else FontWeight.Medium), maxLines = 1)
                    drawText(name, topLeft = Offset(d.x - name.size.width / 2, size.height - name.size.height - 2.dp.toPx()))
                }
                if (chosen >= 0) bubble(measure, dbSaid(bands[chosen]), type.small, dots[chosen].x, dots[chosen].y, ink, inkOn)
            }) { bands.forEachIndexed { i, db -> Band(i, db, Modifier.weight(1f).fillMaxHeight(), { lit = if (it) i else if (lit == i) -1 else lit }, { held = if (it) i else if (held == i) -1 else held }) { v -> t.band(i, v) } } }
        }
    }
}

/** One band's strip of the curve: pressed, drawn or moved by keys. */
@Composable
private fun Band(i: Int, db: Int, modifier: Modifier, lit: (Boolean) -> Unit, held: (Boolean) -> Unit, set: (Int) -> Unit) {
    val to by rememberUpdatedState(set); val now by rememberUpdatedState(db); val most = SongSound.MOST; val hold by rememberUpdatedState(held)
    Box(modifier.onFocusChanged { lit(it.isFocused) }.onKeyEvent { e ->
        val by = when (e.key) { Key.DirectionUp -> 1; Key.DirectionDown -> -1; else -> return@onKeyEvent false }
        // At its end it lets the focus go on, or a remote could never leave.
        if (now + by !in -most..most) return@onKeyEvent false
        if (e.type == KeyEventType.KeyDown) to(now + by); true
    }.focusable().semantics { contentDescription = tr("{1} Hz", SongSound.HZ[i]); stateDescription = dbSaid(db); progressBarRangeInfo = ProgressBarRangeInfo(db.toFloat(), -most.toFloat()..most.toFloat(), 2 * most - 1); setProgress { v -> to(v.roundToInt().coerceIn(-most, most)); true } }.testTag("band$i")
        .pointerInput(Unit) { fun of(y: Float): Int { val top = 14.dp.toPx(); val floor = size.height - 28.dp.toPx(); return ((1 - (y - top) / (floor - top)) * 2 * most - most).roundToInt().coerceIn(-most, most) }
            detectVerticalDragGestures({ hold(true) }, { hold(false) }, { hold(false) }) { c, _ -> c.consume(); val v = of(c.position.y); if (v != now) to(v) } }
        .pointerInput(Unit) { fun of(y: Float): Int { val top = 14.dp.toPx(); val floor = size.height - 28.dp.toPx(); return ((1 - (y - top) / (floor - top)) * 2 * most - most).roundToInt().coerceIn(-most, most) }; detectTapGestures { to(of(it.y)) } })
}

/** A curve of the person's own points: drawn any way by a finger, one more where it is pressed. With a remote Left and Right go between them, Up and Down move one; how high and how wide is set beneath. */
@Composable
private fun FreeCurve(t: MusicTones, page: SoundPage, hues: SoundHues) {
    val type = LocalType.current; val s = t.now.sound; val still = LocalStore.current.light; val ink = nowInk; val inkOn = nowOn; val most = SongSound.MOST; val measure = rememberTextMeasurer()
    val said = remember(s.points) { s.curve(97) }; val points by rememberUpdatedState(s.points); var held by remember { mutableStateOf(false) }; var lit by remember { mutableIntStateOf(-1) }
    val chosen = page.point.coerceIn(0, (s.points.size - 1).coerceAtLeast(0))
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { BoxWithConstraints(Modifier.fillMaxWidth()) {
        val high = if (maxWidth > 560.dp) 270.dp else 250.dp; val wide = maxWidth
        Box(Modifier.fillMaxWidth().height(high).testTag("freeCurve").drawBehind {
            val top = 14.dp.toPx(); val floor = size.height - 28.dp.toPx(); val mid = (top + floor) / 2; fun y(db: Double) = (mid - (floor - top) / 2 * (db / most)).toFloat().coerceIn(0f, floor)
            lines(top, floor, ink)
            for (hz in listOf(50, 200, 1000, 4000, 14_000)) { val x = SoundPoint.place(hz) * size.width; drawRect(ink.copy(alpha = .07f), Offset(x, top), Size(1.dp.toPx(), floor - top))
                val name = measure.measure(if (hz < 1000) "$hz" else "${hz / 1000}k", type.small.copy(fontSize = 11.sp, color = ink.copy(alpha = .62f)), maxLines = 1); drawText(name, topLeft = Offset(x - name.size.width / 2, size.height - name.size.height - 2.dp.toPx())) }
            curve(said.mapIndexed { i, db -> Offset(size.width * i / (said.size - 1), y(db)) }, hues, floor, true, ink, !still)
            s.points.forEachIndexed { i, p -> val d = Offset(SoundPoint.place(p.hz) * size.width, y(p.db.toDouble())); val is_ = i == chosen
                if (is_) { val half = p.wide / 20f / (ln(1000.0) / ln(2.0)).toFloat() * size.width; drawRect(ink, Offset(d.x - half, d.y - 1.dp.toPx()), Size(half * 2, 2.dp.toPx())); for (k in listOf(-1, 1)) drawCircle(ink, 4.5.dp.toPx(), Offset(d.x + half * k, d.y)); drawCircle(ink.copy(alpha = .18f), 21.dp.toPx(), d) }
                if (i == lit) drawCircle(ink, 18.dp.toPx(), d, style = Stroke(3.dp.toPx()))
                drawCircle(if (is_) ink else inkOn, 12.dp.toPx(), d); drawCircle(ink, 12.dp.toPx(), d, style = Stroke(2.dp.toPx()))
                val n = measure.measure("${i + 1}", type.small.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (is_) inkOn else ink)); drawText(n, topLeft = Offset(d.x - n.size.width / 2, d.y - n.size.height / 2)) }
            s.points.getOrNull(chosen)?.takeIf { held || lit == chosen }?.let { p -> bubble(measure, SoundPoint.said(p.hz) + "  " + dbSaid(p.db), type.small, SoundPoint.place(p.hz) * size.width, y(p.db.toDouble()) - 6.dp.toPx(), ink, inkOn) }
        }.pointerInput(Unit) {
            val top = 14.dp.toPx(); val floor = size.height - 28.dp.toPx(); fun place(p: SoundPoint) = Offset(SoundPoint.place(p.hz) * size.width, (top + floor) / 2 - (floor - top) / 2 * p.db / most)
            fun db(y: Float) = ((1 - (y - top) / (floor - top)) * 2 * most - most).roundToInt().coerceIn(-most, most)
            awaitEachGesture {
                val down = awaitFirstDown(); val near = points.indices.minByOrNull { (place(points[it]) - down.position).getDistance() }?.takeIf { (place(points[it]) - down.position).getDistance() < 34.dp.toPx() }
                if (near == null) { // Pressed where none is: one more. A finger that goes on is scrolling the page.
                    val up = waitForUpOrCancellation(); if (up != null && points.size < SoundPoint.MOST) { page.point = points.size; t.change { x -> x.copy(points = x.points + SoundPoint(SoundPoint.hz(up.position.x / size.width), db(up.position.y))) } }
                    return@awaitEachGesture }
                down.consume(); page.point = near; held = true
                try { var moved = false; while (true) { val e = awaitPointerEvent(); val c = e.changes.firstOrNull { it.id == down.id } ?: break; if (!c.pressed) { c.consume(); break }
                    if (!moved && (c.position - down.position).getDistance() > viewConfiguration.touchSlop / 2) moved = true
                    if (moved) { c.consume(); val hz = SoundPoint.hz(c.position.x / size.width); val db = db(c.position.y); if (points.getOrNull(near)?.let { it.hz != hz || it.db != db } == true) t.point(near) { it.copy(hz = hz, db = db) } } } } finally { held = false }
            }
        }) { s.points.forEachIndexed { i, p -> key(i) {
            Box(Modifier.offset(wide * SoundPoint.place(p.hz) - 20.dp, 0.dp).size(40.dp, high).onFocusChanged { if (it.isFocused) { lit = i; page.point = i } else if (lit == i) lit = -1 }.onKeyEvent { e ->
                val by = when (e.key) { Key.DirectionUp -> 1; Key.DirectionDown -> -1; else -> return@onKeyEvent false }
                val now = points.getOrNull(i)?.db ?: return@onKeyEvent false; if (now + by !in -most..most) return@onKeyEvent false
                if (e.type == KeyEventType.KeyDown) t.point(i) { it.copy(db = now + by) }; true
            }.focusable().semantics { contentDescription = tr("Point {1}", i + 1); stateDescription = SoundPoint.said(p.hz) + ", " + dbSaid(p.db) }.testTag("point$i")) } } }
    } }
}

/** The point held, number by number; taken away; one more. */
@Composable
private fun PointSet(t: MusicTones, page: SoundPage, hues: SoundHues) {
    val type = LocalType.current; val ink = nowInk; val all = t.now.sound.points; val i = page.point.coerceIn(0, (all.size - 1).coerceAtLeast(0)); val p = all.getOrNull(i)
    if (p != null) Carded(Modifier.padding(top = 14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Txt(tr("Point {1}", i + 1), type.label.copy(fontWeight = FontWeight.Bold), maxLines = 1)
            Box(Modifier.pressable(12.dp, ink) { page.point = (i - 1).coerceAtLeast(0); t.change { s -> s.copy(points = s.points.filterIndexed { j, _ -> j != i }) } }.padding(horizontal = 8.dp, vertical = 6.dp)) { Txt(tr("Remove"), type.small, maxLines = 1) } }
        // How high goes by octaves: a hundredth of the way is a step.
        Glide(tr("How high"), (SoundPoint.place(p.hz) * 100).roundToInt(), 0..100, 1, { SoundPoint.said(p.hz) }, hues, Modifier.testTag("pointHz")) { v -> t.point(i) { it.copy(hz = SoundPoint.hz(v / 100f)) } }
        Glide(tr("Louder or softer"), p.db, -SongSound.MOST..SongSound.MOST, 1, ::dbSaid, hues) { v -> t.point(i) { it.copy(db = v) } }
        Glide(tr("How wide"), p.wide, SoundPoint.WIDE, 1, { if (it < 8) tr("Narrow reach") else if (it <= 16) tr("Medium reach") else tr("Wide reach") }, hues, Modifier.testTag("pointWide")) { v -> t.point(i) { it.copy(wide = v) } }
    }
    if (all.size < SoundPoint.MOST) Row(Modifier.fillMaxWidth().padding(top = 12.dp).pressable(22.dp, ink) { page.point = all.size
        // In the widest gap there is between those there are.
        t.change { s -> val at = (listOf(0f) + s.points.map { SoundPoint.place(it.hz) }.sorted() + 1f).zipWithNext().maxBy { (a, b) -> b - a }; s.copy(points = s.points + SoundPoint(SoundPoint.hz((at.first + at.second) / 2), 3)) } }
        .border(1.5.dp, ink.copy(alpha = .26f), RoundedCornerShape(22.dp)).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp).testTag("addPoint"), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Icon(Icons.plus, 18.dp, ink); Txt(tr("Add a point"), type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1); Txt(tr("or tap the curve"), type.small, maxLines = 1) }
}

/** The equalisers ready made, each its shape: along, as many as there are. */
@Composable
private fun Presets(t: MusicTones, hues: SoundHues) {
    val now = if (t.now.on) SoundPreset.of(t.now.sound.bands) else SoundPreset.Flat; val ink = nowInk; val type = LocalType.current; val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().padding(top = 14.dp).mouseDrags(scroll).horizontalScroll(scroll).focusGroup(), Arrangement.spacedBy(10.dp)) {
        for (p in SoundPreset.entries) { val on = p == now; val shape = RoundedCornerShape(18.dp)
            Column(Modifier.widthIn(min = 94.dp).pressable(18.dp, ink) { t.change { it.copy(free = false, bands = p.bands.toList()) } }.background(ink.copy(alpha = if (on) .17f else .07f), shape).then(if (on) Modifier.border(1.5.dp, ink.copy(alpha = .6f), shape) else Modifier).padding(14.dp, 12.dp).semantics { selected = on }.testTag("preset${p.name}")) {
                Shape(p.bands.toList(), if (on) hues.across else SolidColor(ink.copy(alpha = .6f)), Modifier.size(66.dp, 28.dp)); Txt(p.label, type.small.copy(color = ink.copy(alpha = if (on) 1f else .7f), fontWeight = FontWeight.SemiBold), Modifier.padding(top = 8.dp), 1) } } }
}

/** An equaliser's shape, small. */
@Composable
private fun Shape(bands: List<Int>, brush: Brush, modifier: Modifier, line: Dp = 2.dp) = androidx.compose.foundation.Canvas(modifier) {
    val most = 13f; drawPath(through(bands.mapIndexed { i, b -> Offset(size.width * i / (bands.size - 1), size.height / 2 * (1 - b / most)) }), brush, style = Stroke(line.toPx(), cap = StrokeCap.Round)) }

// What is set with a finger or keys

@Composable
private fun Round(icon: ImageVector, said: String, can: Boolean, press: () -> Unit) = Box(Modifier.graphicsLayer { alpha = if (can) 1f else .4f }.pressable(20.dp, nowInk) { if (can) press() }.size(40.dp).background(nowInk.copy(alpha = .1f), CircleShape).semantics { contentDescription = said }, Alignment.Center) { Icon(icon, 18.dp, nowInk) }
@Composable
private fun Carded(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().background(nowInk.copy(alpha = .07f), RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp), content = content)

/** A number along a line in the sound's colours, from its start or, where it goes both ways, from the middle. Left and Right move it by [step]. */
@Composable
internal fun Glide(name: String, now: Int, range: IntRange, step: Int, said: (Int) -> String, hues: SoundHues, modifier: Modifier = Modifier, set: (Int) -> Unit) {
    val type = LocalType.current; val ink = nowInk; var lit by remember { mutableStateOf(false) }; val to by rememberUpdatedState(set); val at by rememberUpdatedState(now); val long = (range.last - range.first).toFloat(); val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(modifier.fillMaxWidth().onFocusChanged { lit = it.isFocused }.onKeyEvent { e ->
        val by = when (e.key) { Key.DirectionLeft -> -step; Key.DirectionRight -> step; else -> return@onKeyEvent false }
        val v = (at + by).coerceIn(range); if (v == at) return@onKeyEvent false; if (e.type == KeyEventType.KeyDown) to(v); true
    }.focusable().semantics(true) { stateDescription = said(now); progressBarRangeInfo = ProgressBarRangeInfo(now.toFloat(), range.first.toFloat()..range.last.toFloat()); setProgress { v -> to((v / step).roundToInt().times(step).coerceIn(range)); true } }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Txt(name, type.label.copy(fontWeight = FontWeight.SemiBold), Modifier.weight(1f), 2); Txt(said(now), type.label.copy(fontWeight = FontWeight.Bold), maxLines = 1) }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Box(Modifier.fillMaxWidth().height(34.dp).pointerInput(range, step) {
            val k = 10.dp.toPx(); fun of(x: Float) = ((((x - k) / (size.width - 2 * k)).coerceIn(0f, 1f) * long + range.first) / step).roundToInt().times(step).coerceIn(range)
            detectHorizontalDragGestures { c, _ -> c.consume(); val v = of(c.position.x); if (v != at) to(v) }
        }.pointerInput(range, step) { val k = 10.dp.toPx(); detectTapGestures { to(((((it.x - k) / (size.width - 2 * k)).coerceIn(0f, 1f) * long + range.first) / step).roundToInt().times(step).coerceIn(range)) } }.drawBehind {
            val k = 10.dp.toPx(); val w = size.width - 2 * k; val y = size.height / 2; val h = 6.dp.toPx(); val x = k + w * (now - range.first) / long; val from = if (range.first < 0) k + w * -range.first / long else k
            drawRoundRect(ink.copy(alpha = .15f), Offset(k, y - h / 2), Size(w, h), CornerRadius(h / 2))
            drawRoundRect(Brush.horizontalGradient(hues.all, k, k + w), Offset(minOf(from, x), y - h / 2), Size(abs(x - from), h), CornerRadius(h / 2))
            if (lit) drawCircle(ink, 15.dp.toPx(), Offset(x, y), style = Stroke(2.5.dp.toPx())); drawCircle(Color.Black.copy(alpha = .22f), 11.dp.toPx(), Offset(x, y + 1.dp.toPx())); drawCircle(if (ink.luminance() > .4f) ink else Color.White, 10.dp.toPx(), Offset(x, y))
        }) }
    }
}

/** A number on a ruler that is drawn along under a needle that stays; Left and Right move it by [step]. */
@Composable
private fun Ruler(name: String, now: Int, range: IntRange, step: Int, said: (Int) -> String, marks: List<Int>, hues: SoundHues, modifier: Modifier, set: (Int) -> Unit) {
    val type = LocalType.current; val ink = nowInk; val still = LocalStore.current.light; var lit by remember { mutableStateOf(false) }; var held by remember { mutableStateOf<Float?>(null) }; val to by rememberUpdatedState(set); val at by rememberUpdatedState(now); val measure = rememberTextMeasurer(); val touch = LocalHapticFeedback.current
    val stands by animateFloatAsState(now.toFloat(), if (still || held != null) snap() else tween(200)); val gap = 9.dp
    Column(modifier.border(2.dp, if (lit) ink.copy(alpha = .8f) else Color.Transparent, RoundedCornerShape(16.dp)).onFocusChanged { lit = it.isFocused }.onKeyEvent { e ->
        val by = when (e.key) { Key.DirectionLeft -> -step; Key.DirectionRight -> step; else -> return@onKeyEvent false }
        val v = (at + by).coerceIn(range); if (v == at) return@onKeyEvent false; if (e.type == KeyEventType.KeyDown) to(v); true
    }.focusable().semantics(true) { stateDescription = said(now); progressBarRangeInfo = ProgressBarRangeInfo(now.toFloat(), range.first.toFloat()..range.last.toFloat()); setProgress { v -> to((v / step).roundToInt().times(step).coerceIn(range)); true } }.padding(horizontal = 2.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Txt(name, type.label.copy(fontWeight = FontWeight.Bold), Modifier.weight(1f), 2); Txt(said(now), type.label.copy(fontWeight = FontWeight.Bold), maxLines = 1) }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(46.dp).pointerInput(range, step) {
            detectHorizontalDragGestures({ held = at.toFloat() }, { held = null }, { held = null }) { c, by -> c.consume(); val h = ((held ?: at.toFloat()) - by / gap.toPx() * step).coerceIn(range.first.toFloat(), range.last.toFloat()); held = h
                val v = (h / step).roundToInt().times(step).coerceIn(range); if (v != at) { to(v); touch.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
        }.pointerInput(range, step) { detectTapGestures { to((at + ((it.x - size.width / 2) / gap.toPx()).roundToInt() * step).coerceIn(range)) } }.drawBehind {
            val mid = size.width / 2; val g = gap.toPx(); val v = held ?: stands; val floor = 25.dp.toPx()
            for (n in range step step) { val x = mid + (n - v) / step * g; if (x < 0 || x > size.width) continue; val f = (1 - abs(x - mid) / mid).coerceIn(0f, 1f).let { kotlin.math.sqrt(it) }; val big = n in marks
                drawLine(ink.copy(alpha = f * if (big) .85f else .38f), Offset(x, (if (big) 4.dp else 9.dp).toPx()), Offset(x, floor), 1.5.dp.toPx(), StrokeCap.Round)
                if (big) { val w = measure.measure(said(n), type.small.copy(fontSize = 11.sp, color = ink.copy(alpha = .25f + .5f * f)), maxLines = 1); if (x - w.size.width / 2 >= 0 && x + w.size.width / 2 <= size.width) drawText(w, topLeft = Offset(x - w.size.width / 2, size.height - w.size.height)) } }
            drawLine(hues.all.last(), Offset(mid, 1.dp.toPx()), Offset(mid, floor + 3.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        }) }
    }
}

// Effects, each drawn

@Composable
private fun EffectTile(e: SoundEffect, strong: Int?, hues: SoundHues, modifier: Modifier, press: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(22.dp); val on = strong != null; val ink = if (on) Color.White else nowInk
    Column(modifier.pressable(22.dp, nowInk, onClick = press).then(if (on) Modifier.background(hues.tile, shape) else Modifier.background(nowInk.copy(alpha = .07f), shape)).padding(15.dp, 13.dp).semantics { selected = on }.testTag("effect${e.name}"), Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { androidx.compose.foundation.Canvas(Modifier.weight(1f).height(44.dp)) { effectArt(e, ink.copy(alpha = if (on) 1f else .55f)) }
            if (on && e.dial) Txt("$strong%", type.small.copy(color = ink, fontWeight = FontWeight.Bold), maxLines = 1) else if (on) Icon(Icons.check, 17.dp, ink) }
        Column(Modifier.padding(top = 10.dp)) { Txt(e.label, type.label.copy(color = ink, fontWeight = FontWeight.Bold, lineHeight = 18.sp), maxLines = 2); Txt(e.note, type.small.copy(color = ink.copy(alpha = if (on) .92f else .68f), fontSize = 12.sp, lineHeight = 16.sp), Modifier.padding(top = 2.dp), 3) }
    }
}
/** What an effect does to a sound, as a drawing. */
private fun DrawScope.effectArt(e: SoundEffect, ink: Color) {
    val w = minOf(size.width, 140.dp.toPx()); val h = size.height; val mid = h / 2; val pen = 2.dp.toPx(); val full = 2 * PI
    fun wave(alpha: Float = 1f, f: (Double) -> Double) { val p = Path(); for (i in 0..72) { val x = i / 72.0; val y = mid - f(x).toFloat() * mid; if (i == 0) p.moveTo(0f, y) else p.lineTo((x * w).toFloat(), y) }; drawPath(p, ink, alpha, Stroke(pen, cap = StrokeCap.Round)) }
    fun bars(f: (Double) -> Double) { val n = 20; for (i in 0 until n) { val x = (i + .5f) * w / n; val v = (f(i / (n - 1.0)) * mid).toFloat(); drawLine(ink, Offset(x, mid - v), Offset(x, mid + v), 3.dp.toPx(), StrokeCap.Round) } }
    when (e) {
        SoundEffect.Slowed -> wave { .8 * sin(full * 1.5 * it) }; SoundEffect.SpedUp -> wave { .8 * sin(full * 6 * it) }
        SoundEffect.LateNight -> bars { .28 + .08 * sin(it * 19) }; SoundEffect.SingIt -> bars { if (it in .33.. .67) .06 else .5 + .35 * sin(it * 23) }
        SoundEffect.OldTape -> wave { .55 * sin(it * 18 + 2.2 * sin(it * 9)) + .12 * sin(it * 90) }; SoundEffect.BigHall -> bars { .9 * exp(-3.1 * it) + .04 }
        SoundEffect.RoundHead -> { drawOval(ink, Offset(w * .13f, mid - h * .33f), Size(w * .74f, h * .66f), .5f, Stroke(pen)); drawCircle(ink, h * .18f, Offset(w / 2, mid), .35f); drawCircle(ink, h * .13f, Offset(w * .8f, mid - h * .2f)) }
        SoundEffect.OldRadio -> bars { if (it in .2.. .8) (if ((it * 19).toInt() % 3 == 0) .75 else .35) else .05 }
        SoundEffect.Dreamy -> for ((k, a) in listOf(0.0 to .9f, .7 to .5f, 1.4 to .25f)) wave(a) { .8 * sin(full * 2 * it - k) }
        SoundEffect.Underwater -> wave { .75 * sin(it * 16) * exp(-1.6 * it) - .5 * it }
        SoundEffect.Wide -> { drawCircle(ink, h * .11f, Offset(w / 2, mid)); for (k in listOf(-1, 1)) { val tip = w / 2 + k * w * .44f; val a = h * .22f; drawLine(ink, Offset(w / 2 + k * w * .13f, mid), Offset(tip, mid), pen, StrokeCap.Round); for (v in listOf(-1, 1)) drawLine(ink, Offset(tip, mid), Offset(tip - k * a, mid + v * a), pen, StrokeCap.Round) } }
        SoundEffect.BothEars -> { for (k in listOf(.31f, .69f)) drawCircle(ink, h * .33f, Offset(w * k, mid), style = Stroke(pen)); for (v in listOf(-1, 1)) drawLine(ink, Offset(w * .46f, mid + v * h * .07f), Offset(w * .54f, mid + v * h * .07f), pen, StrokeCap.Round) }
    }
}

/** A saved sound as a card, its curve on it, in two colours that are its own. */
@Composable
private fun OwnSound(s: SongSound, on: Boolean, hues: SoundHues, modifier: Modifier, menu: () -> Unit, press: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(26.dp)
    val ground = remember(s.id) { val a = (s.id.fold(7) { x, c -> (x * 31 + c.code) and 0xFFFF } % 360).toFloat(); Brush.linearGradient(listOf(Color.hsl(a, .5f, .36f), Color.hsl((a + 42f) % 360f, .5f, .44f))) }
    val line = remember(s) { if (s.free) s.curve(24).map { it.roundToInt() } else s.bands }
    Column(modifier.then(if (on) Modifier.border(2.dp, nowInk, RoundedCornerShape(30.dp)) else Modifier).padding(4.dp).pressable(26.dp, nowInk, onLong = menu, onClick = press).background(ground, shape).heightIn(min = 150.dp).padding(18.dp, 15.dp).semantics { selected = on }.testTag("own${s.id}"), Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) { Txt(s.name, type.title.copy(color = Color.White, fontSize = 20.sp, lineHeight = 25.sp), maxLines = 2); if (s.said != s.name) Txt(s.said, type.small.copy(color = Color.White), Modifier.padding(top = 2.dp), 2) }
            Box(Modifier.pressable(18.dp, nowInk, onClick = menu).size(36.dp).background(if (on) Color.White else Color.Black.copy(alpha = .24f), CircleShape).semantics { contentDescription = tr("More") }, Alignment.Center) { Icon(if (on) Icons.check else MusicIcons.dots, 17.dp, if (on) Color(0xFF241326) else Color.White) }
        }
        Shape(line, SolidColor(Color.White), Modifier.fillMaxWidth().padding(top = 14.dp).height(48.dp), 2.5.dp)
    }
}
