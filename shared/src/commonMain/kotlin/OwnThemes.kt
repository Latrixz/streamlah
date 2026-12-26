package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.focusGroup

/** The colours offered at once beside the picker: the app's accents. */
private val accents = Accent.entries.map { it.argb and 0xFFFFFF }
/** Backgrounds to start from: dark and light, each of a colour. */
private val grounds = listOf(0x0B0C0FL, 0x1B2A4AL, 0x2A1030L, 0x14261FL, 0x2B1D14L, 0x3A0F1AL, 0xF5F4F0L, 0xFDECF3L, 0xE8F1FFL, 0xF1F6E9L)

private fun newThemeId() = "t" + secureRandom().let { r -> (1..10).map { "abcdefghijkmnpqrstuvwxyz23456789"[r.nextInt(32)] }.joinToString("") }

/**
 * Making one of the person's own themes, or changing one: a background and an accent, glass or not, its name; in Advanced, any of
 * the rest by hand. The whole app is in it as it changes (Nav.draft); saved, it is among Your themes and in use; left, nothing changes.
 */
@Composable
fun ThemeMaker(top: Screen.MakeTheme, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    val old = remember { p.themes.firstOrNull { it.id == top.id } ?: p.theme?.takeIf { it.id == top.id }?.let { t -> p.themes.firstOrNull { it.sameAs(t) } ?: t } }
    var t by remember { mutableStateOf(old ?: startingTheme(p, newThemeId())) }
    var glassy by remember { mutableStateOf(p.glassy) }
    var advanced by remember { mutableStateOf(old?.simple == false) }
    var open by remember { mutableStateOf<String?>(null) }
    val name = remember { TextFieldState(old?.name.orEmpty()) }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    // Seen as it will be, at once; left without saving, it goes back.
    LaunchedEffect(t, glassy) { nav.draft = store.prefs.copy(room = Room.Custom, theme = t, glassy = glassy, timed = false) }
    DisposableEffect(Unit) { onDispose { nav.draft = null } }
    val pal = remember(t) { t.palette() }
    val kept = old != null && p.themes.any { it.id == old.id }
    fun save() {
        val done = t.copy(name = name.text.toString().trim().take(24))
        store.notice = tr("Theme saved")
        store.wear { s -> s.copy(room = Room.Custom, theme = done, glassy = glassy, themes = if (s.themes.any { it.id == done.id }) s.themes.map { if (it.id == done.id) done else it } else s.themes + done) }
        nav.pop()
    }
    val edge = if (wide) 28.dp else 20.dp
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 90.dp) { val middle = centred(640.dp, edge); val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { PageName(if (kept) tr("Edit theme") else tr("New theme"), nav) }
            item { LookPreview(nav.draft ?: p, Modifier.padding(top = 6.dp)) }
            item { FieldLine {
                Field(name, tr("Name"), Modifier.weight(1f).focusRequester(first), ImeAction.Done, ground = Ink.raised) {}
                Button(tr("Save theme"), null, Look.Primary) { save() }
            } }
            item { ColourPicker(tr("Background"), t.base, grounds) { t = t.copy(base = it) } }
            item { ColourPicker(tr("Accent"), t.accent, accents) { t = t.copy(accent = it) } }
            item { Pick(tr("Glass effect"), glassy, value = if (glassy) tr("On") else tr("Off"), note = tr("Cards and bars as frosted glass over soft lights, in this theme's colours")) { glassy = !glassy } }
            item { Pick(tr("Advanced"), advanced, value = if (advanced) tr("On") else tr("Off"), note = tr("Every colour on its own: cards, lines, text and glass's lights")) { advanced = !advanced; open = null } }
            if (advanced) {
                pal.hardToRead()?.let { warn -> item { Row(Modifier.fillMaxWidth().background(Color(0x1FFFB14A), RoundedCornerShape(14.dp)).border(1.dp, Color(0x66FFB14A), RoundedCornerShape(14.dp)).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Icon(Icons.info, 18.dp, Color(0xFFFFB14A)); Txt(warn, type.small.copy(color = Color(0xFFFFB14A)), Modifier.weight(1f), 3)
                } } }
                val rows = listOf<Triple<String, Long, (Long) -> OwnTheme>>(
                    Triple(tr("Cards"), pal.raised.rgb()) { v -> t.copy(raised = v) },
                    Triple(tr("Lines"), pal.line.rgb()) { v -> t.copy(line = v) },
                    Triple(tr("Text"), pal.text.rgb()) { v -> t.copy(text = v) },
                    Triple(tr("Quiet text"), pal.mute.rgb()) { v -> t.copy(mute = v) },
                    Triple(tr("Glass light 1"), pal.glowA.copy(alpha = 1f).rgb()) { v -> t.copy(glowA = v) },
                    Triple(tr("Glass light 2"), pal.glowB.copy(alpha = 1f).rgb()) { v -> t.copy(glowB = v) },
                )
                for ((label, now, set) in rows) item(key = "adv:$label") {
                    if (open == label) ColourPicker(label, now, listOf(pal.base.rgb(), pal.text.rgb(), pal.accent.rgb()), onClose = { open = null }) { t = set(it) }
                    else ColourLine(label, now) { open = label }
                }
                if (!t.simple) item { Button(tr("Back to worked-out colours"), null, Look.Plain, Modifier.fillMaxWidth()) { t = t.worked(); open = null } }
            }
            if (kept) item { Button(tr("Delete theme"), null, Look.Plain, Modifier.fillMaxWidth().padding(top = 10.dp)) {
                nav.sheet = Sheet(tr("Delete this theme?"), t.label, listOf(tr("Keep it") to {}, tr("Delete") to {
                    store.setPrefs { s -> s.copy(themes = s.themes.filter { it.id != t.id }, room = if (s.room == Room.Custom && s.theme?.id == t.id) Room.Ink else s.room, theme = if (s.theme?.id == t.id) null else s.theme) }
                    nav.pop(); Unit }) )
            } }
        } }
    }
}

/** A colour of Advanced, shut: its swatch, name and code; pressed, it opens. */
@Composable
private fun ColourLine(label: String, rgb: Long, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).background(opaque(rgb), RoundedCornerShape(8.dp)).border(1.dp, Ink.line, RoundedCornerShape(8.dp)))
        Txt(label, type.label, Modifier.weight(1f))
        Txt(hexOf(rgb), type.small.copy(fontFamily = FontFamily.Monospace))
    }
}

/**
 * A colour chosen: a square of how strong and how bright, a strip of hues, its code to type, and [presets] to take at once.
 * On a remote, the arrows move in the square and along the strip.
 */
@Composable
fun ColourPicker(label: String, rgb: Long, presets: List<Long>, onClose: (() -> Unit)? = null, onChange: (Long) -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(18.dp)
    // Hue kept apart: grey has none, and it would be lost as the colour went grey and came back.
    var hsvNow by remember { mutableStateOf(hsvOf(opaque(rgb))) }
    LaunchedEffect(rgb) { if (hsv(hsvNow.first, hsvNow.second, hsvNow.third).rgb() != rgb) hsvNow = hsvOf(opaque(rgb)).let { if (it.second == 0f) it.copy(first = hsvNow.first) else it } }
    fun set(h: Float, s: Float, v: Float) { hsvNow = Triple(h.mod(360f), s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)); onChange(hsv(hsvNow.first, hsvNow.second, hsvNow.third).rgb()) }
    val hex = remember { TextFieldState(hexOf(rgb)) }
    // What the code last said, written here or typed: only what the person types is a colour chosen. Written as a finger moves, it is
    // a frame behind the colour; taken for typed, the two would change each other back and forth without end.
    val said = remember { arrayOf(hex.text.toString()) }
    LaunchedEffect(rgb) { if (hexRead(hex.text.toString()) != rgb) { said[0] = hexOf(rgb); hex.setTextAndPlaceCursorAtEnd(said[0]) } }
    val now by rememberUpdatedState(rgb); val change by rememberUpdatedState(onChange)
    LaunchedEffect(Unit) { snapshotFlow { hex.text.toString() }.collect { typed -> if (typed != said[0]) {
        said[0] = typed
        hexRead(typed)?.let { if (it != now) { hsvNow = hsvOf(opaque(it)); change(it) } }
    } } }
    val (h, s, v) = hsvNow
    Column(Modifier.fillMaxWidth().background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(26.dp).background(opaque(rgb), CircleShape).border(1.dp, Ink.line, CircleShape))
            Txt(label, type.label, Modifier.weight(1f))
            Field(hex, "#000000", Modifier.width(120.dp), ImeAction.Done, ground = Ink.base) {}
            if (onClose != null) Box(Modifier.size(36.dp).semantics { contentDescription = tr("Done") }.pressable(18.dp, onClick = onClose), Alignment.Center) { Icon(Icons.check, 18.dp, Ink.pandan) }
        }
        var lit by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp))
            .border(if (lit) 2.dp else 0.dp, if (lit) Ink.pandan else Color.Transparent, RoundedCornerShape(12.dp))
            .onFocusChanged { lit = it.isFocused }.focusable()
            .onPreviewKeyEvent { e -> if (e.type != KeyEventType.KeyDown) false else when (e.key) {
                Key.DirectionLeft -> { set(h, s - .05f, v); true }; Key.DirectionRight -> { set(h, s + .05f, v); true }
                Key.DirectionUp -> if (v >= 1f) false else { set(h, s, v + .05f); true }; Key.DirectionDown -> if (v <= 0f) false else { set(h, s, v - .05f); true }
                else -> false } }
            .pointerInput(Unit) { fun at(o: Offset) = set(hsvNow.first, o.x / size.width, 1f - o.y / size.height)
                detectTapGestures { at(it) } }
            .pointerInput(Unit) { fun at(o: Offset) = set(hsvNow.first, o.x / size.width, 1f - o.y / size.height)
                detectDragGestures(onDragStart = { at(it) }) { c, _ -> c.consume(); at(c.position) } }
            .drawBehind {
                drawRect(Brush.horizontalGradient(listOf(Color.White, hsv(h, 1f, 1f))))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val c = Offset(s * size.width, (1f - v) * size.height)
                drawCircle(Color.Black.copy(alpha = .4f), 11.dp.toPx(), c, style = Stroke(5.dp.toPx()))
                drawCircle(Color.White, 10.dp.toPx(), c, style = Stroke(3.dp.toPx()))
            })
        var hueLit by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(11.dp))
            .border(if (hueLit) 2.dp else 0.dp, if (hueLit) Ink.pandan else Color.Transparent, RoundedCornerShape(11.dp))
            .onFocusChanged { hueLit = it.isFocused }.focusable()
            .onPreviewKeyEvent { e -> if (e.type != KeyEventType.KeyDown) false else when (e.key) {
                Key.DirectionLeft -> { set(h - 6f, s, v); true }; Key.DirectionRight -> { set(h + 6f, s, v); true }; else -> false } }
            .pointerInput(Unit) { detectTapGestures { set(it.x / size.width * 360f, hsvNow.second, hsvNow.third) } }
            .pointerInput(Unit) { detectDragGestures(onDragStart = { set(it.x / size.width * 360f, hsvNow.second, hsvNow.third) }) { c, _ -> c.consume(); set((c.position.x / size.width).coerceIn(0f, .999f) * 360f, hsvNow.second, hsvNow.third) } }
            .drawBehind {
                drawRect(Brush.horizontalGradient((0..6).map { hsv(it * 60f, 1f, 1f) }))
                val c = Offset(h / 360f * size.width, size.height / 2)
                drawCircle(Color.White, 9.dp.toPx(), c, style = Stroke(3.dp.toPx()))
            })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in presets) {
                val on = c and 0xFFFFFF == rgb and 0xFFFFFF
                Box(Modifier.size(32.dp).semantics { contentDescription = hexOf(c) }.pressable(16.dp) { hsvNow = hsvOf(opaque(c)); onChange(c and 0xFFFFFF) }
                    .border(2.dp, if (on) Ink.ivory else Color.Transparent, CircleShape).padding(3.dp).background(opaque(c), CircleShape).border(1.dp, Ink.line, CircleShape))
            }
        }
    }
}

/** A theme of the person's own as a tile, in its own colours: its ground, a card, the accent; the one in use ringed. */
@Composable
private fun OwnThemeTile(t: OwnTheme, glassy: Boolean, on: Boolean, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(16.dp)
    val pal = remember(t) { t.palette() }
    Column(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.25f).pressable(16.dp, inside = shape, onLong = onLong, onClick = onClick).clip(shape).background(pal.base).border(if (on) 2.5.dp else 1.dp, if (on) Ink.pandan else Ink.line, shape)) {
            if (glassy) Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(pal.glowA, Color.Transparent))))
            Column(Modifier.align(Alignment.BottomStart).padding(8.dp), Arrangement.spacedBy(4.dp)) {
                Box(Modifier.width(30.dp).height(6.dp).background(pal.text.copy(alpha = .85f), RoundedCornerShape(3.dp)))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(16.dp, 10.dp).background(if (glassy) Color.White.copy(alpha = if (pal.light) .55f else .11f) else pal.raised, RoundedCornerShape(3.dp)).border(1.dp, pal.line, RoundedCornerShape(3.dp)))
                    Box(Modifier.size(10.dp).background(pal.accent, CircleShape))
                }
            }
            if (on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.check, 11.dp, Ink.on) }
        }
        Txt(t.label, type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold), maxLines = 1)
    }
}

/**
 * Your themes: those the person made or kept, the one in use first where it is none of them (a friend's, tried), and Make your own.
 * Pressed, one is used; pressed again (or held), it is changed.
 */
@Composable
fun OwnThemeTiles(p: Prefs, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val using = p.theme?.takeIf { p.room == Room.Custom }
    // The one in use is one of them where its colours are, though it came from elsewhere (a profile's look, synced).
    val all = (if (using != null && p.themes.none { it.id == using.id || it.sameAs(using) }) listOf(using) else emptyList()) + p.themes
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = when { maxWidth < 380.dp -> 3; maxWidth < 560.dp -> 4; else -> 5 }
        val tiles: List<@Composable (Modifier) -> Unit> = all.map { t -> @Composable { m: Modifier ->
            val on = using != null && (using.id == t.id || using.sameAs(t))
            OwnThemeTile(t, p.glassy, on, m, onLong = { nav.push(Screen.MakeTheme(t.id)) }) {
                if (on) nav.push(Screen.MakeTheme(t.id)) else store.wear { it.copy(room = Room.Custom, theme = t) }
            }
        } } + @Composable { m: Modifier ->
            val shape = RoundedCornerShape(16.dp)
            Column(m, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.25f).pressable(16.dp, inside = shape) { nav.push(Screen.MakeTheme(null)) }.clip(shape).background(Ink.base).border(1.5.dp, Ink.line, shape), Alignment.Center) { Icon(Icons.plus, 22.dp, Ink.pandan) }
                Txt(tr("Make your own"), type.small, maxLines = 1)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in tiles.chunked(cols)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                for (tile in row) tile(Modifier.weight(1f))
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The fonts as samples, each "Aa Bb" in its own letters and its name under it; the one in use ringed. */
@Composable
fun FontTiles(now: AppLetters, pick: (AppLetters) -> Unit) {
    val type = LocalType.current
    val ownDisplay = rememberType(letters = AppLetters.Own).hero.fontFamily
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth < 380.dp) 2 else if (maxWidth < 600.dp) 3 else 4
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in AppLetters.entries.chunked(cols)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for (l in row) {
                    val on = l == now; val shape = RoundedCornerShape(14.dp)
                    val family = when (l) { AppLetters.Own -> ownDisplay; AppLetters.Device -> FontFamily.Default; AppLetters.Serif -> FontFamily.Serif; else -> lettersOf(l)?.first }
                    Column(Modifier.weight(1f).pressable(14.dp, inside = shape) { pick(l) }.background(Ink.raised, shape).border(if (on) 2.dp else 1.dp, if (on) Ink.pandan else Ink.line, shape).padding(12.dp), Arrangement.spacedBy(4.dp)) {
                        Txt(if (l == AppLetters.Condensed) "AA BB" else "Aa Bb", type.title.copy(fontFamily = family, fontSize = 26.sp, letterSpacing = 0.sp))
                        Txt(l.label, type.small.copy(color = if (on) Ink.ivory else Ink.mute), maxLines = 1)
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A theme a friend sent, in its own colours: its ground, a card with the accent. */
@Composable
fun ThemeSwatch(t: OwnTheme, glassy: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val pal = remember(t) { t.palette() }
    Box(modifier.size(size * 1.4f, size).clip(RoundedCornerShape(10.dp)).background(pal.base).then(if (glassy) Modifier.background(Brush.radialGradient(listOf(pal.glowA, Color.Transparent))) else Modifier).border(1.dp, Ink.line, RoundedCornerShape(10.dp))) {
        Row(Modifier.align(Alignment.BottomStart).padding(6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Box(Modifier.size(size * .45f, size * .3f).background(if (glassy) Color.White.copy(alpha = if (pal.light) .55f else .11f) else pal.raised, RoundedCornerShape(3.dp)).border(1.dp, pal.line, RoundedCornerShape(3.dp)))
            Box(Modifier.size(size * .26f).background(pal.accent, CircleShape))
        }
    }
}
