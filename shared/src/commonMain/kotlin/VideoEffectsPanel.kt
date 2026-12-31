package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The panel's tabs. Upscaling only where the player can draw it ([Platform.upscales]). */
private enum class EffectTab(val word: String) { Upscaling("Upscaling"), Looks("Looks"), Adjust("Adjust"), Presets("Presets"); val label get() = tr(word) }

/**
 * The player's Video effects, along the bottom with the picture in sight above (someone asked for Anime4K so): anime upscaling's modes, the looks,
 * the dials, and those kept under a name; how much of each is seen; and Compare, a line across the video with the picture as it is on its left.
 * It stays while a dial or the line is moved; Hide puts it away, for the whole picture before and after, and a tap (a remote's OK or Back) brings it back. [type] is the title's: upscaling is anime's unless asked for every video.
 */
@Composable
fun VideoEffectsPanel(player: Player, type: String?, /** How the picture is made larger now, for the line of before and after to lie where the player cuts it. */ zoom: Zoom = Zoom(), onClose: () -> Unit) {
    val store = LocalStore.current; val prefs = store.prefs; val e = prefs.effects; val up = prefs.upscale
    val upscales = store.platform.upscales; val anime = Anime4K.drawnOver(type)
    val tabs = remember(upscales) { EffectTab.entries.filter { it != EffectTab.Upscaling || upscales } }
    var tab by remember { mutableStateOf(if (upscales && (anime || up.drawn || e.none)) EffectTab.Upscaling else EffectTab.Looks) }
    var comparing by remember { mutableStateOf(false) }
    var line by remember { mutableFloatStateOf(.5f) }
    var naming by remember { mutableStateOf(false) }
    // Put away by Hide: the picture alone, and the line. How to have it back is said a moment ([hint]).
    var hidden by remember { mutableStateOf(false) }; var hint by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }; val handle = remember { FocusRequester() }; val show = remember { FocusRequester() }
    val modes = LocalInputModeManager.current; val density = LocalDensity.current
    var holds by remember { mutableStateOf(false) }
    // Into the panel for a remote as it opens, on what is chosen; opened by touch, the first arrow takes it there.
    fun enter(): Boolean { if (modes.inputMode != InputMode.Keyboard) modes.requestInputMode(InputMode.Keyboard); return runCatching { first.requestFocus() }.getOrDefault(false) }
    LaunchedEffect(Unit) { if (store.platform.keyed || !store.platform.hasTouch) { if (modes.inputMode != InputMode.Keyboard) modes.requestInputMode(InputMode.Keyboard); first.take() } }
    DisposableEffect(Unit) { val take = { if (holds) false else enter() }; PanelArrows.take = take; onDispose { if (PanelArrows.take === take) PanelArrows.take = null } }
    store.platform.BackHandler(naming) { naming = false }
    store.platform.BackHandler(hidden) { hidden = false }
    val away by animateFloatAsState(if (hidden) 0f else 1f, tween(if (store.light) 0 else 160))
    LaunchedEffect(hidden) { if (hidden) { hint = true; delay(2500); hint = false } }
    // A remote's focus goes with it: to the line, or to Show, and back into the panel.
    var hid by remember { mutableStateOf(false) }
    LaunchedEffect(hidden) {
        if (hidden) { hid = true; if (modes.inputMode == InputMode.Keyboard) (if (comparing) handle else show).take() }
        else if (hid && modes.inputMode == InputMode.Keyboard) first.take()
    }
    val rise = remember { Animatable(if (store.light) 0f else 1f) }
    LaunchedEffect(Unit) { rise.animateTo(0f, tween(240, easing = FastOutSlowInEasing)) }

    // Choosing anything turns both on: off is for the lot, not for one of them.
    fun look(f: (VideoEffects) -> VideoEffects) = store.setPrefs { it.copy(effects = f(it.effects).copy(on = true), upscale = it.upscale.copy(on = true)) }
    fun scale(f: (Upscaling) -> Upscaling) = store.setPrefs { it.copy(effects = it.effects.copy(on = true), upscale = f(it.upscale).copy(on = true)) }
    val chosen = !e.plain || upscales && up.mode != Upscale.Off
    val on = !e.none || upscales && up.drawn

    BoxWithConstraints(Modifier.fillMaxSize().onFocusChanged { holds = it.hasFocus }.onPreviewKeyEvent { k ->
        // Back on a card only took the focus off it (Android), and closed the panel the second time.
        if (k.key != Key.Back && k.key != Key.Escape) return@onPreviewKeyEvent false
        if (k.type == KeyEventType.KeyUp) { if (hidden) hidden = false else if (naming) naming = false else onClose() }
        true
    }) {
        val w = with(density) { maxWidth.toPx() }; val h = with(density) { maxHeight.toPx() }
        val narrow = maxWidth < 600.dp
        val at = compareAt(line, w, h, player.ratio, prefs.fit, zoom)
        val x = line.coerceIn(at.from, at.to)
        LaunchedEffect(player, comparing, at) { player.compare(if (comparing) at else null) }
        DisposableEffect(player) { onDispose { player.compare(null) } }

        // Put away, a tap anywhere has it back.
        if (hidden && !comparing) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { hidden = false } })
        // The line: dragged or tapped anywhere over the picture (dragged alone while the panel is away: a tap has that back); with a remote, its handle's Left and Right.
        if (comparing) {
            var lit by remember { mutableStateOf(false) }
            val px = x * w; val initial = PointerEventPass.Initial
            // Heard before the handle is: it is dragged by it as by any other place.
            Box(Modifier.fillMaxSize().pointerInput(at.from, at.to) {
                awaitEachGesture {
                    val down = awaitFirstDown(false, initial); down.consume()
                    fun to(p: Float) { line = (p / size.width).coerceIn(at.from, at.to) }
                    var drags = !hidden; if (drags) to(down.position.x)
                    while (true) {
                        val c = awaitPointerEvent(initial).changes.firstOrNull { it.id == down.id } ?: break; c.consume()
                        if (!c.pressed) { if (!drags) hidden = false; break }
                        if (!drags && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) drags = true
                        if (drags) to(c.position.x)
                    }
                }
            }) {
                Box(Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { IntOffset((px - 1.5.dp.toPx()).toInt(), 0) }.width(3.dp).fillMaxHeight().background(Color.White))
                Box(Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { IntOffset((px - 23.dp.toPx()).toInt(), (h * .26f).toInt()) }
                    .onFocusChanged { lit = it.isFocused }.onPreviewKeyEvent { k ->
                        if (k.key != Key.DirectionLeft && k.key != Key.DirectionRight) false
                        else { if (k.type == KeyEventType.KeyDown) { line = (x + if (k.key == Key.DirectionLeft) -.02f else .02f).coerceIn(at.from, at.to) }; true }
                    }.focusRequester(handle).pressable(23.dp) { if (hidden) hidden = false else enter() }.size(46.dp).background(Color.White, RoundedCornerShape(23.dp))
                    .semantics { contentDescription = tr("Before and after") }.testTag("compareLine"), Alignment.Center) { Icon(PlayerIcons.sides, 22.dp, Color.Black) }
            }
            // Said for a remote, as the handle has it.
            if (lit && !store.platform.hasTouch && (!hidden || hint)) OverSaid(tr("Left and Right move the line, OK is done"), Modifier.align(Alignment.TopCenter).padding(top = with(density) { (h * .26f).toDp() } + 62.dp))
        }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = store.platform.topBar).safeDrawingPadding().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.SpaceBetween, Alignment.Top) {
            if (comparing) Over { Txt(tr("Before"), LocalType.current.label.copy(color = Color.White)) } else Spacer(Modifier)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // What the other side is drawn with; beside Compare where there is room, by itself while the panel is away.
            if (comparing && upscaledHere(type) && player.canUpscale && (hidden || !narrow)) Anime4KPill(up.mode)
            if (away > 0f) Over(Modifier.graphicsLayer { alpha = away }.pressable(21.dp) { comparing = !comparing }.testTag("compare")) { Txt(tr("Compare"), LocalType.current.label.copy(color = Color.White)); Spacer(Modifier.width(10.dp)); Toggle(comparing) }
            }
        }
        // By keys, turned on, the line is what is moved next.
        LaunchedEffect(comparing) { if (comparing && modes.inputMode == InputMode.Keyboard && !store.platform.hasTouch) handle.take() }
        // Kept while unseen where there is no line: a remote's focus is on it.
        if (hidden && (hint || !comparing)) Over(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 20.dp).graphicsLayer { alpha = if (hint) 1f else 0f }
            .focusRequester(show).pressable(21.dp) { hidden = false }.testTag("showEffects")) { Icon(Icons.up, 16.dp, Color.White); Spacer(Modifier.width(8.dp)); Txt(tr("Show"), LocalType.current.label.copy(color = Color.White)) }

        // On what is touched it lies along the very bottom, what is in it clear of the system's bar; on a TV or a computer it is a card by itself.
        val low = store.platform.hasTouch; val shape = if (low) RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) else RoundedCornerShape(26.dp)
        val bars = with(density) { (WindowInsets.safeDrawing.getBottom(this) - WindowInsets.ime.getBottom(this)).coerceAtLeast(0).toDp() }
        val foot = if (low) maxOf(12.dp, bars - 6.dp) else 12.dp
        if (away > 0f) Column(
            Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = away; translationY = rise.value * size.height }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(if (low) WindowInsetsSides.Horizontal else WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).imePadding()
                .then(if (low) Modifier.padding(horizontal = if (narrow) 0.dp else 14.dp) else Modifier.padding(if (narrow) 8.dp else 14.dp)).widthIn(max = 1000.dp).fillMaxWidth()
                // Pressed between its things, it isn't the video that is pressed.
                .pointerInput(Unit) { detectTapGestures { } }
                .testTag("videoEffects").background(Ink.base.copy(alpha = .92f), shape).border(1.dp, Ink.line, shape).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = foot),
            Arrangement.spacedBy(10.dp),
        ) {
            val heads: @Composable RowScope.() -> Unit = {
                RoundKey(Icons.refresh, tr("Reset"), chosen) { store.setPrefs { it.copy(effects = it.effects.reset(), upscale = it.upscale.copy(mode = Upscale.Off, strength = 100, on = true)) } }
                Box(Modifier.pressable(16.dp) { if (chosen) store.setPrefs { it.copy(effects = it.effects.copy(on = !on), upscale = it.upscale.copy(on = !on)) } }
                    .graphicsLayer { alpha = if (chosen) 1f else .4f }.padding(vertical = 7.dp, horizontal = 2.dp).semantics { contentDescription = tr("Video effects") }.testTag("effectsOn")) { Toggle(on) }
                RoundKey(Icons.down, tr("Hide"), true) { naming = false; hidden = true }
                RoundKey(Icons.close, tr("Close"), true, onClose)
            }
            val strength: (@Composable (Modifier) -> Unit)? = when (tab) {
                EffectTab.Upscaling -> { m -> EffectSlide(tr("Intensity"), up.strength, 0..100, 5, { "$it%" }, m, up.mode != Upscale.Off, live = { player.upscaleBy(it / 100f) }) { v -> scale { it.copy(strength = v) } } }
                EffectTab.Looks -> { m -> EffectSlide(tr("Intensity"), e.strength, 0..100, 5, { "$it%" }, m, e.look != VideoLook.None, live = { player.tune(e.copy(strength = it, on = true)) }) { v -> look { it.copy(strength = v) } } }
                else -> null
            }
            val switch: @Composable (Modifier) -> Unit = { m -> SwitchLine(tabs.map { it.label }, tabs.indexOf(tab), m, 42.dp) { naming = false; tab = tabs[it] } }
            if (narrow) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Txt(tr("Video effects"), LocalType.current.row.copy(fontWeight = FontWeight.Bold), Modifier.weight(1f).padding(start = 4.dp)); heads() }
                switch(Modifier)
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                // As wide as the tabs and the slider need, whatever the language: the tabs go along where they don't fit.
                switch(Modifier.weight(1.35f)); if (strength != null) strength(Modifier.weight(1f)) else Spacer(Modifier.weight(1f)); heads()
            }
            if (!player.drawsEffects) Txt(tr("Video effects and upscaling aren't drawn with software decoding. Turn it off in More to see them."), LocalType.current.small.copy(color = Ink.pandan), Modifier.padding(horizontal = 4.dp), 3)
            when (tab) {
                EffectTab.Upscaling -> {
                    val cards: @Composable (Modifier) -> Unit = { m ->
                        Cards(Upscale.entries, up.mode, first, m, { it.name }) { u, pick -> EffectCard(u.label, tr(u.about), u.letter, u == up.mode, pick, { EyePicture(u) }) { scale { it.copy(mode = u) } } }
                    }
                    val quality: @Composable (Modifier) -> Unit = { m -> SwitchLine(listOf(tr("Lightest"), tr("Fast"), tr("Best")), if (up.best) 2 else if (up.least) 0 else 1, m, 38.dp) { scale { u -> u.copy(best = it == 2, least = it == 0, simple = it == 0 && u.simple) } } }
                    // Where there is only the one way to draw it, there's nothing to choose between.
                    val simply = store.platform.upscalesSimply
                    val every: @Composable (Modifier) -> Unit = { m ->
                        Row(m.pressable(12.dp) { store.setPrefs { it.copy(upscaleAll = !it.upscaleAll) } }.padding(horizontal = 4.dp, vertical = 5.dp).testTag("everyVideo"), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Txt(tr("Every video"), LocalType.current.small.copy(color = Ink.ivory), Modifier.weight(1f).padding(end = 8.dp), 2); Toggle(prefs.upscaleAll)
                        }
                    }
                    if (narrow) { cards(Modifier); Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { Anime4KMark(Modifier.padding(start = 4.dp)); strength?.invoke(Modifier.weight(1f)) }; Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { if (!simply) quality(Modifier.weight(1.35f)); every(Modifier.weight(1f)) } }
                    else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        cards(Modifier.weight(1f))
                        Column(Modifier.width(212.dp), Arrangement.spacedBy(6.dp)) { Anime4KMark(Modifier.padding(start = 4.dp, top = 2.dp)); if (!simply) quality(Modifier.fillMaxWidth()); every(Modifier.fillMaxWidth()) }
                    }
                    if (up.drawn && !anime && !prefs.upscaleAll) Txt(tr("Only anime and cartoons are upscaled. Turn on Every video for this one too."), LocalType.current.small.copy(color = Ink.pandan), Modifier.padding(horizontal = 4.dp), 3)
                }
                EffectTab.Looks -> {
                    Cards(VideoLook.entries, e.look, first, Modifier, { it.name }) { l, pick -> EffectCard(l.label, null, "", l == e.look, pick, { LookPicture(l, Modifier.fillMaxSize()) }) { look { it.copy(look = l) } } }
                    if (narrow) strength?.invoke(Modifier)
                }
                EffectTab.Adjust -> {
                    fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "−${-v}" else "0"
                    val dials = listOf<@Composable (Modifier) -> Unit>(
                        { m -> EffectSlide(tr("Brightness"), e.brightness, VideoEffects.RANGE, VideoEffects.STEP, ::signed, m.focusRequester(first), lined = true, live = { player.tune(e.copy(brightness = it, on = true)) }) { v -> look { it.copy(brightness = v) } } },
                        { m -> EffectSlide(tr("Contrast"), e.contrast, VideoEffects.RANGE, VideoEffects.STEP, ::signed, m, lined = true, live = { player.tune(e.copy(contrast = it, on = true)) }) { v -> look { it.copy(contrast = v) } } },
                        { m -> EffectSlide(tr("Saturation"), e.saturation, VideoEffects.RANGE, VideoEffects.STEP, ::signed, m, lined = true, live = { player.tune(e.copy(saturation = it, on = true)) }) { v -> look { it.copy(saturation = v) } } },
                        { m -> EffectSlide(tr("Gamma"), e.gamma, VideoEffects.RANGE, VideoEffects.STEP, ::signed, m, lined = true, live = { player.tune(e.copy(gamma = it, on = true)) }) { v -> look { it.copy(gamma = v) } } },
                        { m -> EffectSlide(tr("Depth"), e.depth, 0..100, VideoEffects.STEP, { "$it%" }, m, lined = true, live = { player.tune(e.copy(depth = it, on = true)) }) { v -> look { it.copy(depth = v) } } },
                    )
                    val note = @Composable { m: Modifier -> Txt(tr("Gamma above 0 brings up the dark parts: for an HDR video that looks dark on a screen without HDR."), LocalType.current.small, m.padding(horizontal = 4.dp), 3) }
                    if (narrow) { dials.forEach { it(Modifier) }; note(Modifier) }
                    // The note beside the last: a row less over the picture.
                    else (dials + note).chunked(2).forEach { two -> Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) { two.forEach { it(Modifier.weight(1f)) } } }
                }
                EffectTab.Presets -> {
                    val here = if (upscales) up else null
                    val worn = e.saved.firstOrNull { it.isOn(e, here) }
                    if (naming) {
                        val text = rememberTextFieldState(); val field = remember { FocusRequester() }
                        // A name to begin with, what is on: a remote only has to press Save.
                        LaunchedEffect(Unit) { text.setTextAndPlaceCursorAtEnd(partsOf(VideoPreset.of("", e, up)).take(VideoPreset.NAME)); field.take() }
                        fun keep() {
                            val name = text.text.toString().trim().take(VideoPreset.NAME); if (name.isEmpty()) return
                            look { it.copy(saved = it.saved.filter { p -> p.name != name } + VideoPreset.of(name, it, if (upscales) up else Upscaling())) }; naming = false
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Field(text, tr("Give it a name"), Modifier.weight(1f).focusRequester(field), ImeAction.Done) { keep() }
                            Button(tr("Save"), look = Look.Primary) { keep() }
                            if (!narrow) Button(tr("Cancel")) { naming = false }
                        }
                    } else {
                        val rows = e.saved.map { it as VideoPreset? } + null
                        Cards(rows, worn, first, Modifier, { it?.let { p -> "p" + p.name } ?: "+" }, end = {
                            if (worn != null) item("remove") { EffectCard(tr("Remove"), worn.name, "", false, Modifier, { Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(Icons.bin, 22.dp, Ink.chili) } }) { look { it.copy(saved = it.saved - worn) } } }
                        }) { p, pick ->
                            if (p == null) EffectCard(tr("Save this"), if (chosen) tr("Give it a name") else tr("Choose something first"), "", false, pick, { Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(Icons.plus, 24.dp, if (chosen) Ink.ivory else Ink.mute) } }) { if (chosen) naming = true }
                            else EffectCard(p.name, partsOf(p), "", p == worn, pick, { LookPicture(p.look, Modifier.fillMaxSize()) }) {
                                store.setPrefs { it.copy(effects = p.over(it.effects), upscale = if (upscales) p.upscaling else it.upscale) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What is in a preset, by name: "Crisp · Vivid · Adjusted". */
private fun partsOf(p: VideoPreset) = listOfNotNull(p.upscaling.mode.takeIf { it != Upscale.Off }?.label, p.look.takeIf { it != VideoLook.None }?.label,
    tr("Adjusted").takeIf { p.brightness != 0 || p.contrast != 0 || p.saturation != 0 || p.gamma != 0 || p.depth != 0 }).joinToString(" · ")

/** Anime4K's name as a mark (it has no logo of its own; the owner chose this one of three): a name, the same in every language. */
@Composable
internal fun Anime4KMark(modifier: Modifier = Modifier, ink: Color = Ink.ivory) {
    val s = LocalType.current.label.copy(fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .3.sp)
    Row(modifier.testTag("anime4k").clearAndSetSemantics { contentDescription = "Anime4K" }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Txt("ANIME", s.copy(color = ink), maxLines = 1)
        Txt("4K", s.copy(color = Ink.on), Modifier.background(Ink.pandan, RoundedCornerShape(5.dp)).padding(horizontal = 4.dp, vertical = 1.dp), 1)
    }
}
/** The mark over the picture, with the mode in use. */
@Composable
internal fun Anime4KPill(mode: Upscale, modifier: Modifier = Modifier) = Over(modifier) { Anime4KMark(ink = Color.White); Spacer(Modifier.width(8.dp)); Txt(mode.label, LocalType.current.label.copy(color = Color(0xFFDDDDDD)), maxLines = 1) }

/** Words over the picture, on a dark pill. */
@Composable
private fun Over(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.background(Color(0xCC101216), RoundedCornerShape(21.dp)).heightIn(min = 42.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, content = content)
@Composable
private fun OverSaid(text: String, modifier: Modifier) = Over(modifier) { Txt(text, LocalType.current.label.copy(color = Color.White), maxLines = 2) }

@Composable
private fun RoundKey(icon: androidx.compose.ui.graphics.vector.ImageVector, said: String, on: Boolean, press: () -> Unit) =
    Box(Modifier.pressable(20.dp) { if (on) press() }.size(40.dp).background(Ink.raised, RoundedCornerShape(20.dp)).semantics { contentDescription = said }, Alignment.Center) { Icon(icon, 18.dp, if (on) Ink.ivory else Ink.mute.copy(alpha = .5f)) }

/** Cards along a line, the one chosen brought into sight and [first] on it (or on the first of them) for a remote to come to. */
@Composable
private fun <T> Cards(all: List<T>, now: T?, first: FocusRequester, modifier: Modifier, key: (T) -> String, end: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {}, card: @Composable (T, Modifier) -> Unit) {
    val at = all.indexOf(now).coerceAtLeast(0)
    val state = rememberLazyListState((at - 1).coerceAtLeast(0))
    LazyRow(modifier.fillMaxWidth().testTag("effectCards"), state, contentPadding = PaddingValues(3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(all.size, { key(all[it]) }) { i -> card(all[i], if (i == at) Modifier.focusRequester(first) else Modifier) }
        end()
    }
}

@Composable
private fun EffectCard(name: String, about: String?, letter: String, on: Boolean, modifier: Modifier, picture: @Composable () -> Unit, press: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(14.dp)
    Column(modifier.pressable(14.dp, onClick = press).width(118.dp).background(Ink.raised, shape).then(if (on) Modifier.border(2.dp, Ink.pandan, shape) else Modifier).padding(5.dp).padding(bottom = 3.dp)) {
        Box(Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(10.dp)).background(Ink.line)) {
            picture()
            if (on) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).background(Ink.pandan, RoundedCornerShape(10.dp)), Alignment.Center) { Icon(Icons.check, 13.dp, Ink.on) }
        }
        Row(Modifier.padding(start = 3.dp, end = 3.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), Modifier.weight(1f))
            if (letter.isNotEmpty()) Txt(letter, type.small.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), Modifier.padding(start = 4.dp).border(1.dp, Ink.mute.copy(alpha = .4f), RoundedCornerShape(5.dp)).padding(horizontal = 3.dp))
        }
        if (about != null) Txt(about, type.small.copy(fontSize = 11.sp), Modifier.padding(horizontal = 3.dp, vertical = 1.dp))
    }
}

/** An eye drawn as anime is, before the mode and after: what it mends, exaggerated, as the modes look alike this small. */
@Composable
private fun EyePicture(u: Upscale) {
    val bytes by produceState(eyes[u], u) { if (value == null) value = runCatching { com.streamlah.res.Res.readBytes("files/upscale/${u.name.lowercase()}.webp") }.getOrNull()?.also { eyes[u] = it } }
    bytes?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
}
private val eyes = mutableMapOf<Upscale, ByteArray>()

/**
 * A dial as a line: its name, a track dragged by a finger or a mouse, where it stands; a remote's Left and Right turn it. Dragged, its knob is
 * the finger's and only the picture hears of it ([live]); let go, it is kept ([set]): each step saved redrew all of the player, and the knob jerked.
 */
@Composable
private fun EffectSlide(name: String, now: Int, range: IntRange, by: Int, label: (Int) -> String, modifier: Modifier, on: Boolean = true, /** One of several under each other: their names as wide, their tracks in line. */ lined: Boolean = false, live: (Int) -> Unit, set: (Int) -> Unit) {
    val type = LocalType.current; val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val value by rememberUpdatedState(now); val able by rememberUpdatedState(on)
    val far = (range.last - range.first).toFloat()
    var held by remember { mutableStateOf<Float?>(null) }
    fun at(f: Float) = (range.first + f * far).roundToInt()
    val seen = held?.let(::at) ?: now
    Row(modifier.onPreviewKeyEvent { k ->
        if (k.key != Key.DirectionLeft && k.key != Key.DirectionRight || !able) false
        else { if (k.type == KeyEventType.KeyDown) { val n = (value + if ((k.key == Key.DirectionLeft) != rtl) -by else by).coerceIn(range); if (n != value) set(n) }; true }
    }.pressable(14.dp) {}.graphicsLayer { alpha = if (on) 1f else .45f }.height(42.dp).padding(horizontal = 8.dp).testTag("slide $name"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt(name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), if (lined) Modifier.width(104.dp) else Modifier.widthIn(max = 104.dp))
        DialTrack(held ?: ((now - range.first) / far), rtl, Modifier.weight(1f), { held?.let { set(at(it)) }; held = null }) { f -> if (able) { val was = held?.let(::at) ?: value; held = f; if (at(f) != was) live(at(f)) } }
        // As wide whatever it says, or the track's end moves under the finger.
        Txt(label(seen), type.small, Modifier.width(38.dp), 1)
    }
}
