package com.streamlah

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.tween
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import kotlin.math.roundToLong
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class Panel(val word: String) { Quality("Quality"), Sources("Sources"), Episodes("Episodes"), Subtitles("Subtitles"), Audio("Audio"), More("More"), /** [VideoEffectsPanel], not one of [PlayerPanel]'s tabs: opened from More. */ Effects("Video effects"); val label get() = tr(word) }

/** Each tab's picture: the same as its button on the player's bar. */
private val Panel.icon get() = when (this) {
    Panel.Quality -> PlayerIcons.quality; Panel.Sources -> PlayerIcons.streams; Panel.Episodes -> PlayerIcons.episodes
    Panel.Subtitles -> PlayerIcons.captions; Panel.Audio -> PlayerIcons.audio; Panel.More, Panel.Effects -> PlayerIcons.more
}

/** Everything there is to choose while a video plays. */
class PanelActions(
    val onSubtitle: (Track?) -> Unit, val onOnline: (Subtitle) -> Unit, val onFile: () -> Unit, val onAudio: (Track) -> Unit, val onDelay: (Long) -> Unit,
    val onStream: (Int) -> Unit, val onSoftware: () -> Unit, val onEpisode: (Int) -> Unit, val onElsewhere: () -> Unit, val onFloat: () -> Unit, val onMore: () -> Unit,
    /** Times this person marked and sent were taken: they show and are offered here at once. */ val onSkipSent: (Skip) -> Unit = {},
    /** A quality, from whichever source has it; null: Auto. */ val onQuality: (QualityChoice?) -> Unit = {},
    /** The same episode in another dub (Sub, Dub), from where it is. */ val onDub: (Episode) -> Unit = {},
    /** Time by speech ([SpeechTiming]), and back to the delay before. */ val onTime: () -> Unit = {}, val onUndoTime: () -> Unit = {}, /** The lines as they were made, delay and speed; null where they are. */ val onResetTime: (() -> Unit)? = null,
    /** The subtitle shown, translated into another language (asked first: its words go to Google). */ val onTranslate: () -> Unit = {},
    /** The name of the one inside the video translated as it plays, shown on in place of the one it is read from; null for none. */ val translatedInside: String? = null, /** Its first line not in yet. */ val translatingInside: Boolean = false,
    /** The picture made larger by hand, and made so here (a remote has no fingers). */ val zoom: () -> Zoom = { Zoom() }, val onZoom: (Zoom) -> Unit = {},
    /**
     * Subtitle 2, under Subtitle 1: the files there are to choose from, and the tracks inside the stream this player can show
     * second; the one on, by its name (null: off); picking a file (null: off) or a track; one found online for it; Subtitle 1
     * translated into a language for it (its code), and how far that is (null while it isn't); its own timing.
     */
    val seconds: List<Subtitle> = emptyList(), val secondTracks: List<Track> = emptyList(), val second: String? = null, val secondUrl: String? = null, val secondTrack: String? = null,
    val onSecond: (Subtitle?) -> Unit = {}, val onSecondTrack: (Track) -> Unit = {}, val onSecondOnline: (Subtitle) -> Unit = {},
    val onSecondTranslate: (String) -> Unit = {}, val secondProgress: Float? = null, val secondDelayMs: Long = 0, val onSecondDelay: (Long) -> Unit = {}, /** The sound against the picture. */ val soundTiming: SoundTiming? = null,
    /** The player's buttons the person put on no bar (Settings → Player → Controls): here instead, so each is still a press away. */ val hidden: List<PKey> = emptyList(),
)

@Composable
fun PlayerPanel(
    tab: Panel, onTab: (Panel) -> Unit, s: Screen.Play, player: Player, looking: Boolean, more: Boolean, streams: Streams?, pick: Int, software: Boolean, delayMs: Long, match: Match?, film: Boolean,
    act: PanelActions, modifier: Modifier,
    /** Where each stream came from ([bySource]); the places of those that didn't play; the quality chosen in this player, if any; this episode in its other dubs. */
    sourceOf: (Stream) -> String = { s.title.source }, failed: Set<Int> = emptySet(), slow: Set<Int> = emptySet(), want: Int? = null, dubs: List<Episode> = emptyList(),
    /** What timing by speech has done. */ timing: TimingState = TimingState.Idle,
    /** The Nuvio list a scraper is from, by its name ([Store.scraperList]); null for any other source. */ listOf: ((String) -> String?)? = null,
    /** Pulled down off the screen on a phone, as a drawer: it closes. */ onClose: () -> Unit = {},
) {
    val store = LocalStore.current; val prefs = store.prefs
    // The source whose streams are shown under it: the one playing until another is opened.
    var openSource by remember { mutableStateOf<String?>(null) }
    val links = streams?.links.orEmpty()
    val groups = remember(links) { bySource(links, sourceOf) }
    val names = remember(groups) { groups.flatMap { g -> g.rows.map { it to g.name } }.toMap() }
    // Its sources by the list they come from, as Nuvio's player has them: a scraper's under its Nuvio list (PlugX, Michat88's),
    // any other under its own name. A tab for each, beside All, where that makes fewer than there are sources.
    val shelfOf = remember(groups, store.saved.nuvio) { groups.associate { it.name to ((listOf ?: store::scraperList)(it.name) ?: it.name) } }
    val shelves = remember(shelfOf) { shelfOf.values.distinct().takeIf { it.size in 2 until groups.size }.orEmpty() }
    var shelf by remember { mutableStateOf<String?>(null) }
    if (shelf != null && shelf !in shelves) shelf = null
    val qs = remember(links, player.heights, player.ratio) { qualities(links, player.heights.map { named(it, player.ratio) }) }
    val others by produceState(false) { value = store.platform.players().isNotEmpty() }
    val head = remember { FocusRequester() }
    val modes = androidx.compose.ui.platform.LocalInputModeManager.current
    var finding by remember { mutableStateOf(false) }
    // Back where it was left, with a start or end marked for this episode.
    var marking by remember { mutableStateOf(s.marked?.episode == s.episodes[s.index].data) }
    var info by remember { mutableStateOf(false) }
    // In Subtitles, a page of Subtitle 1's or 2's own, translating into 2 and all its languages; Find online for the one it was asked from.
    var subPage by remember { mutableStateOf<SubPage?>(null) }
    var findFor by remember { mutableIntStateOf(1) }
    var into by remember { mutableStateOf<String?>(null) }
    store.platform.BackHandler(finding || subPage != null || marking || info) {
        if (finding) finding = false else subPage = when (subPage) { SubPage.Languages -> SubPage.Translate; SubPage.Translate -> SubPage.Two; else -> null }
        marking = false; info = false
    }
    val tabs = Panel.entries.filter { it != Panel.Effects && (it != Panel.Episodes || s.episodes.size > 1) }
    // Into the panel for a remote, as it opens where arrows or a remote are used; opened by touch, the first arrow takes it there (PanelArrows).
    LaunchedEffect(Unit) {
        if (!store.platform.keyed && store.platform.hasTouch) return@LaunchedEffect
        if (modes.inputMode != androidx.compose.ui.input.InputMode.Keyboard) modes.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
        head.take()
    }
    // Beside the video on a computer or a TV, against the window's right from its top to its bottom; on a phone, up from the bottom.
    val wide = LocalWide.current
    val shape = if (wide) RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    // While it is open, an arrow anywhere else (the bar behind it a click left the focus on, its timeline, nothing at all) brings the
    // focus to its tab, rather than seeking the video or changing its sound.
    var holds by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val take = {
            if (holds) false
            else { if (modes.inputMode != androidx.compose.ui.input.InputMode.Keyboard) modes.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard); runCatching { head.requestFocus() }.getOrDefault(false) }
        }
        PanelArrows.take = take; onDispose { if (PanelArrows.take === take) PanelArrows.take = null }
    }
    // On a phone, a drawer (Discord: More couldn't be hidden): its handle and tabs, or its list once at its top, pulled down take it down with the finger;
    // let go a third of the way down, or flicked, it closes, else it goes back up. Wide, beside the video, it stays as it is.
    var pulled by remember { mutableFloatStateOf(0f) }
    var tallPx by remember { mutableIntStateOf(0) }
    val drawer = rememberCoroutineScope()
    // A stream held (or clicked with the right button): its link or name copied, as in the list before playing (issue 31).
    val heldNav = LocalNav.current
    fun settle(v: Float) {
        if (pulled <= 0f) return
        val shut = v > 900f || pulled > tallPx / 3f
        drawer.launch { androidx.compose.animation.core.animate(pulled, if (shut) tallPx.toFloat() else 0f, v, tween(if (shut) 160 else 220)) { x, _ -> pulled = x }; if (shut) onClose() }
    }
    val pulls = rememberDraggableState { d -> pulled = (pulled + d).coerceIn(0f, tallPx.toFloat()) }
    val pullsList = remember { object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
        // Pulled down and then up again: the sheet goes back up before the list moves.
        override fun onPreScroll(available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
            if (available.y >= 0 || pulled <= 0f) return Offset.Zero
            val by = maxOf(available.y, -pulled); pulled += by; return Offset(0f, by)
        }
        // Down at the list's top: what it couldn't scroll takes the sheet down (a finger's, not a fling's).
        override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
            if (available.y <= 0 || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return Offset.Zero
            pulled = minOf(tallPx.toFloat(), pulled + available.y); return Offset(0f, available.y)
        }
        override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
            if (pulled <= 0f) return androidx.compose.ui.unit.Velocity.Zero
            settle(available.y); return available
        }
    } }
    Column(
        // Wide, it fills the window's right from its top to its bottom, as the owner asked, rounded on its left only.
        modifier.then(if (wide) Modifier else Modifier.offset { IntOffset(0, pulled.roundToInt()) }.onSizeChanged { tallPx = it.height }.stretches(true, upOnly = true, drags = false).nestedScroll(pullsList)).videoPane(shape).fingerLit(shape, false)
            .pointerInput(Unit) { detectTapGestures { } }.then(if (wide) Modifier.clearOfTop().padding(top = 20.dp) else Modifier).onFocusChanged { holds = it.hasFocus }.keepsFocus(),
    ) {
        if (wide) Tabs(tabs, tab, head) { t -> finding = false; subPage = null; marking = false; info = false; onTab(t) }
        else Column(Modifier.fillMaxWidth().draggable(pulls, Orientation.Vertical, onDragStopped = { v -> settle(v) })) {
            // Its handle, in the room above its tabs.
            Box(Modifier.fillMaxWidth().height(18.dp), Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).background(Ink.line, RoundedCornerShape(2.dp))) }
            Tabs(tabs, tab, head) { t -> finding = false; subPage = null; marking = false; info = false; onTab(t) }
        }
        CompositionLocalProvider(LocalLit provides Ink.springs) { BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Tall enough for what plays now whole above the sources; where it isn't (a phone on its side), only its bar.
            val tall = maxHeight >= 360.dp
            when (tab) {
                Panel.Subtitles -> {
                    fun find(n: Int) { findFor = n; finding = true }
                    fun translate(to: String?) { into = to; subPage = SubPage.Translate }
                    if (finding) FindOnline(s.title, s.episodes[s.index], match, film, { finding = false }) { if (findFor == 2) { subPage = null; act.onSecondOnline(it) } else act.onOnline(it) }
                    else when (subPage) {
                        SubPage.One -> SubtitleOne(player, act, { subPage = null }) { find(1) }
                        SubPage.Two -> SubtitleTwo(player, act, { subPage = null }, { find(2) }) { translate(null) }
                        SubPage.Translate -> TranslateTwo(player, act, into, { into = it }, { subPage = SubPage.Two }) { subPage = SubPage.Languages }
                        SubPage.Languages -> AllTongues({ subPage = SubPage.Translate }) { into = it; subPage = SubPage.Translate }
                        null -> Subtitles(player, delayMs, timing, act, { subPage = it }, ::find, ::translate)
                    }
                }
                Panel.Audio -> Sounds(player, act, prefs, store)
                Panel.Quality -> Rows {
                    // Sub or Dub first, where the title has both: what follows is for that one.
                    if (dubs.isNotEmpty()) item(key = "dubs") {
                        val now = s.episodes[s.index]
                        SubOrDub(dubs.map { dubLabel(it.dub) }, dubs.indexOfFirst { it.data == now.data }) { i -> if (dubs[i].data != now.data) act.onDub(dubs[i]) }
                    }
                    val auto = want == null && player.chosenHeight == 0
                    val shown = shownQuality(player.height, player.ratio)
                    line("auto") { Pick(tr("Auto"), auto, note = if (shown != null) tr("The best that plays smoothly. Now {1}", shown) else tr("The best that plays smoothly"), lead = { ChoiceDot(auto) }, trail = {}) { act.onQuality(null) } }
                    lines(qs, { it.step }) { q ->
                        val on = !auto && (if (player.chosenHeight > 0) qualityStep(named(player.chosenHeight, player.ratio)) == q.step else want == q.step)
                        // Where it would come from: the sources that have it, the one playing first where it offers it.
                        val where = (listOfNotNull(names[pick].takeIf { q.own }) + q.rows.mapNotNull { names[it] }).distinct().joinToString(", ")
                        Pick(heightName(q.step) ?: "", on, note = where.ifEmpty { null }, lead = { ChoiceDot(on) }, trail = {}) { act.onQuality(q) }
                    }
                    if (qs.isEmpty() && links.size > 1) note(tr("These streams don't say their quality. Choose one in Sources."))
                }
                Panel.Sources -> { val playing = groups.firstOrNull { pick in it.rows }?.name
                    val about = if (s.episodes.size > 1) s.episodes[s.index].full() else s.title.name
                    // Read only where they are shown: they change each second, the rest of the panel doesn't.
                    val facts = nowFacts(player, pick >= 0 && player.showing); val told by remember(facts) { derivedStateOf { facts.value != null } }
                    val list = rememberLazyListState(); val shrink = remember(list) { NowShrink(list) }
                    val all = { info = true; onTab(Panel.More) }
                    Box(Modifier.fillMaxSize()) { Rows(state = list, shrink = shrink.takeIf { told }, barOnly = !tall) {
                    // What plays now, as Stream info has it, in short (issue 31); none while one is being chosen.
                    if (tall && pick >= 0 && player.showing) item(key = "now") { facts.value?.let { NowPlaying(it, player, shrink, playing, about, all) } }
                    val open = openSource ?: playing
                    if (heldNav != null && s.places != null) item(key = "next source") { NextSourceLines(s, heldNav, player) }
                    if (shelves.isNotEmpty()) item(key = "shelves") {
                        val type = LocalType.current; val all = listOf<String?>(null) + shelves
                        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(all.size, { all[it] ?: "" }) { n ->
                                val x = all[n]; val on = shelf == x
                                val count = groups.filter { x == null || shelfOf[it.name] == x }.sumOf { it.rows.size }
                                Column(Modifier.pressable(8.dp) { shelf = x }.padding(horizontal = 8.dp).padding(top = 6.dp), horizontalAlignment = Alignment.Start) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Txt(x ?: tr("All"), type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (on) Ink.ivory else Ink.mute), maxLines = 1)
                                        Txt("$count", type.small.copy(fontSize = 12.sp, color = if (on) Ink.pandan else Ink.mute.copy(alpha = .7f)), Modifier.padding(start = 5.dp, bottom = 1.dp))
                                    }
                                    Box(Modifier.padding(top = 8.dp).height(2.dp).width(if (on) 28.dp else 0.dp).background(Ink.ivory, RoundedCornerShape(1.dp)))
                                }
                            }
                        }
                    }
                    for ((k, g) in groups.withIndex()) {
                        if (shelf != null && shelfOf[g.name] != shelf) continue
                        val here = g.name == playing
                        val best = g.rows.maxOfOrNull { links[it].quality }?.let(::qualityStep)?.let(::heightName)
                        val down = !here && g.rows.all { it in failed }
                        // Each source a card of its own, its streams in it under it.
                        if (k > 0) item(key = "gap" + g.name) { Spacer(Modifier.height(0.dp)) }
                        line("s" + g.name) {
                            Pick(g.name, here, value = if (here) (if (player.showing) tr("Playing now") else tr("Opening")) else null, note = listOfNotNull(counted(g.rows.size, "stream"), best?.let { tr("up to {1}", it) }).joinToString("  ·  "),
                                lead = { Letter(g.name, if (down) Hue.slate else hues[k % hues.size]) }, trail = if (down) ({ Tag(tr("Didn't play"), Ink.chili) }) else null) {
                                openSource = if (open == g.name) "" else g.name
                            }
                        }
                        if (open == g.name) lines(g.rows, { "r$it" }) { i ->
                            StreamPick(links[i], i == pick, if (i == pick) null else if (i in slow) tr("Slow to start") else if (i in failed) tr("Didn't play") else null, i in failed && i !in slow,
                                onHold = heldNav?.let { n -> { n.sheet = heldStream(store, drawer, s.title, s.episodes[s.index], links[i], streams?.subtitles.orEmpty(), elsewhere = false, download = true).menu() } },
                                // A computer's buttons at its end: its link, its download (another app is under More).
                                quick = remember(links[i], s.index) { heldStream(store, drawer, s.title, s.episodes[s.index], links[i], streams?.subtitles.orEmpty(), elsewhere = false, download = true).row }) { act.onStream(i) }
                        }
                    }
                    // Torrents it gave that can't play here: said, so that they aren't thought missing.
                    val asks = s.episodes[s.index].data
                    // And the add-ons that gave nothing, each with why: one that failed isn't thought not to have been asked.
                    store.addonsSaid[asks].orEmpty().forEachIndexed { n, a ->
                        item(key = "gap said$n") { Spacer(Modifier.height(0.dp)) }
                        line { Pick(a.name, false, note = if (a.torrents > 0) a.why + "\n" + store.leftOutWhy() else a.why, noteLines = 5, opens = false, lead = { Letter(a.name, Hue.slate) }) {} }
                    }
                    val off = store.leftOutBeside(asks)
                    if (off > 0) { item(key = "gap torrents") { Spacer(Modifier.height(0.dp)) }; line { Pick(tr("Torrents not shown ({1})", off), false, note = store.leftOutWhy(), opens = false, lead = tile(Icons.close, Hue.slate)) {} } }
                    if (looking) { item(key = "gap looking") { Spacer(Modifier.height(0.dp)) }; line { Pick(store.asking ?: tr("Looking in other sources"), false, note = if (store.askingSome) tr("Only those most likely to have it are asked. The ones you put in “{1}” go first", tr("Which plays first")) else null, noteLines = 4, lead = { Busy(Modifier.width(30.dp)) }) {} } }
                    // Its sources still asked: said while it waits on them, not once it plays (what they find joins the list quietly), as a person
                    // read it as the video still being looked for. Said while the person chooses (pick -1), the episode before still on the screen.
                    else if (store.lateAsking != null) { if (!player.showing || pick < 0) { item(key = "gap late") { Spacer(Modifier.height(0.dp)) }; line { Pick(store.lateAsking.orEmpty(), false) {} } } }
                    else if (more && streams != null) item(key = "more") {
                        Column(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Button(tr("Look in other sources"), Icons.search, Look.Primary, Modifier.fillMaxWidth(), onClick = act.onMore)
                            Txt(tr("These are its own"), LocalType.current.small, Modifier.padding(top = 8.dp))
                        }
                    }
                    }
                    if (told) NowBar(facts, shrink, !tall, playing, about, all) }
                }
                Panel.Episodes -> Episodes(s, act)
                Panel.Effects -> Unit
                Panel.More -> if (marking) MarkSkip(s, player, film, act) { marking = false } else if (info) StreamInfo(s, player, streams?.links?.getOrNull(pick), software) { info = false } else Rows {
                    // How it plays.
                    // Every speed Settings has (1.75x, 2.5x…, Dusht asked), as a dial with a track to drag: ten side by side don't fit, nor a row to scroll on a computer.
                    // Not a channel's, which has nothing ahead to be faster for.
                    if (player.paces(s.title)) line {
                        val all = (startSpeeds + player.speed).distinct().sorted(); val at = all.indexOf(player.speed)
                        Dial(tr("Speed"), if (player.speed == 1f) tr("Normal") else speedLabel(player.speed), note = store.speedKeptFor(player, s.title), lead = tile(Icons.speed, Hue.blue),
                            less = { if (at > 0) store.chooseSpeed(player, s.title, all[at - 1]) }, at = at.toFloat() / all.lastIndex,
                            slide = { f -> all[kotlin.math.round(f * all.lastIndex).toInt().coerceIn(0, all.lastIndex)].let { v -> if (v != player.speed) store.chooseSpeed(player, s.title, v) } },
                            // Back to normal in one tap (asked on Discord: the row of speeds before had 1x a tap away).
                            reset = if (player.speed != 1f) { { store.chooseSpeed(player, s.title, 1f) } } else null, resetName = tr("Normal")) { if (at < all.lastIndex) store.chooseSpeed(player, s.title, all[at + 1]) }
                    }
                    line { Few(tr("Picture"), Fit.entries, prefs.fit, { it.label }, lead = tile(Icons.fit, Hue.slate)) { f -> store.setPrefs { it.copy(fit = f) } } }
                    // Larger by steps, about the middle; two fingers or the wheel with Ctrl choose any size and move it about.
                    val zoomed = act.zoom()
                    line { Few(tr("Zoom"), (Zoom.steps + kotlin.math.round(zoomed.scale * 20) / 20f).distinct().sorted(), kotlin.math.round(zoomed.scale * 20) / 20f, { "${kotlin.math.round(it * 100).toInt()}%" }, lead = tile(Icons.search, Hue.slate)) { act.onZoom(Zoom(it)) } }
                    val upscaling = store.platform.upscales && prefs.upscale.drawn
                    line { Pick(tr("Video effects"), !prefs.effects.none || upscaling, value = prefs.effects.let { e -> if (e.none) (if (upscaling) tr("Anime upscaling") else tr("None")) else if (e.look != VideoLook.None) e.look.label else tr("Adjusted") }, icon = Icons.forward, lead = tile(Icons.palette, Hue.pink)) { onTab(Panel.Effects) } }
                    // Its brightness here too, seen as it is moved; the rest on its page in Settings.
                    prefs.lights.bars.let { b -> fun bars(f: (BarLight) -> BarLight) = store.setPrefs { it.withLights { l -> l.copy(bars = f(l.bars).kept()) } }
                        line { Pick(tr("Ambient light"), b.on, value = if (b.on) tr("On") else tr("Off"), note = tr("A glow of the picture in a video's black bars"), lead = tile(Icons.rainbow, Hue.violet)) { bars { it.copy(on = !it.on) } } }
                        if (b.on) line { NumberDial(tr("Brightness"), b.bright, 10..100, 5, lead = tile(Icons.sparkle, Hue.violet), track = true) { v -> bars { it.copy(bright = v) } } }
                        if (b.on && !store.glowStill) line { Few(tr("How closely it follows the video"), Follows.entries, b.follow, { it.label }, lead = tile(Icons.forward, Hue.violet)) { x -> bars { it.copy(follow = x) } } } }
                    line { Pick(tr("Software decoding"), software, value = if (software) tr("On") else tr("Off"), lead = tile(Icons.sparkle, Hue.teal), onClick = act.onSoftware) }
                    // Android's two (ExoPlayer, mpv): what plays goes on in the other from where it is. Not while it plays on a TV.
                    val two = store.platform.secondPlayer; val here = (player as? CastAware)?.takeIf { it.remote == null }?.local ?: player.takeIf { it !is CastAware }
                    if (two != null && here != null) line {
                        val on = two.plays(here)
                        Few(tr("Built-in player"), listOf(false, true), on, { if (it) two.name else two.firstName }, lead = tile(Icons.play, Hue.violet)) { x ->
                            if (x == on) return@Few
                            fun go() { if (!two.swap(here)) store.notice = tr("mpv couldn't start on this device") }
                            if (!x || two.here) go() else { store.notice = tr("Downloading mpv… {1}%", 0); two.download { e -> if (e == null) go() else store.notice = e } }
                        }
                    }
                    // Skipping, and what comes next.
                    item(key = "gap skips") { Spacer(Modifier.height(0.dp)) }
                    line { Pick(tr("Offer to skip intro and credits"), prefs.skips, value = if (prefs.skips) tr("On") else tr("Off"), lead = tile(Icons.next, Hue.green)) { store.setPrefs { it.copy(skips = !it.skips) } } }
                    line { Pick(tr("Play the next episode by itself"), prefs.autoNext, value = if (prefs.autoNext) tr("On") else tr("Off"), note = if (store.playsShort(s.title)) tr("Shorts always go on to the next episode") else null, lead = tile(Icons.play, Hue.violet)) { store.setPrefs { it.copy(autoNext = !it.autoNext) } } }
                    if (prefs.sendSkips && player.durationMs > 0 && !player.live) line { Pick(tr("Send skip times"), false, note = tr("Mark an intro, recap or credits for everyone"), icon = Icons.forward, lead = tile(Icons.tag, Hue.pink)) { marking = true } }
                    // Elsewhere: to a friend, in a small window, in another app.
                    val friend = store.friends.book().friends.isNotEmpty() && s.title.type != "Live"
                    if (friend || store.platform.canFloat || others) item(key = "gap elsewhere") { Spacer(Modifier.height(0.dp)) }
                    // To a friend: this title from here, in their chat.
                    if (friend) line { Pick(tr("Send this moment"), false, note = tr("To a friend, who plays it from here"), icon = Icons.forward, lead = tile(Icons.chat, Hue.violet)) { NavHolder.nav?.let { sendMoment(store, it, s, player.positionMs) } } }
                    if (store.platform.canFloat) line { Pick(tr("Picture in picture"), false, lead = tile(Icons.float, Hue.teal), onClick = act.onFloat) }
                    if (others) line { Pick(tr("Play in another app"), false, lead = tile(Icons.box, Hue.slate), onClick = act.onElsewhere) }
                    // The buttons on no bar: each a line, as it would be on the bar.
                    if (act.hidden.isNotEmpty()) item(key = "gap hidden") { Spacer(Modifier.height(0.dp)) }
                    for (k in act.hidden) line("hidden " + k.label) { Pick(k.label, false, opens = false, lead = { HueTile(k.icon, if (k.tint == Color.White) Hue.slate else Hue.green) }, onClick = k.go) }
                    item(key = "gap info") { Spacer(Modifier.height(0.dp)) }
                    line { Pick(tr("Stream info"), false, note = tr("What plays and how, and a report to copy"), icon = Icons.forward, lead = tile(Icons.info, Hue.blue)) { info = true } }
                }
            }
        } }
    }
}

/** The tabs as one switch, each its picture over its name; where the names don't fit (a long language), only the chosen one says its name. On a remote the tab under the focus is the one that shows. */
@Composable
private fun Tabs(tabs: List<Panel>, tab: Panel, head: FocusRequester, onTab: (Panel) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val words = type.small.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val n = tabs.size
        fun wordWidth(p: Panel): Dp = with(density) { measurer.measure(p.label, words, maxLines = 1).size.width.toDp() }
        // Each tab's room for its name, less its own margins.
        val room = (maxWidth - 8.dp - 2.dp * (n - 1)) / n - 8.dp
        val all = tabs.all { wordWidth(it) <= room }
        val chosenWidth = if (all) 0.dp else (wordWidth(tab) + 20.dp).coerceAtMost(maxWidth - 8.dp - 2.dp * (n - 1) - 36.dp * (n - 1))
        Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(4.dp).focusProperties { onEnter = { head.requestFocus() } }.focusGroup(), Arrangement.spacedBy(2.dp)) {
            for (t in tabs) {
                val on = t == tab; val named = all || on
                Column(
                    (if (!all && on) Modifier.width(chosenWidth) else Modifier.weight(1f)).then(if (on) Modifier.focusRequester(head) else Modifier)
                        .onFocusChanged { if (it.isFocused && (store.platform.keys || store.platform.keyed) && t != tab) onTab(t) }
                        .pressable(12.dp) { onTab(t) }.background(if (on) Ink.ivory else Color.Transparent, RoundedCornerShape(12.dp)).padding(horizontal = 4.dp, vertical = 7.dp)
                        .then(if (named) Modifier else Modifier.semantics { contentDescription = t.label }),
                    Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally,
                ) {
                    Icon(t.icon, 18.dp, if (on) Ink.base else Ink.mute)
                    if (named) Txt(t.label, words.copy(color = if (on) Ink.base else Ink.mute, textAlign = TextAlign.Center))
                }
            }
        }
    }
}

/** The pages within Subtitles: Subtitle 1's, Subtitle 2's, Subtitle 1 translated for 2, and every language to translate into. */
enum class SubPage { One, Two, Translate, Languages }

/** The one shown as Subtitle 1: its name, the one inside translated as it plays, or null for none. */
private fun firstOn(player: Player, act: PanelActions) = act.translatedInside ?: player.subtitleTracks.firstOrNull { it.on && it.id !in player.deadSubtitles }?.label

/** The Audio panel: the stream's sounds, its timing against the picture, and how loud every video is. */
@Composable
private fun Sounds(player: Player, act: PanelActions, prefs: Prefs, store: Store) {
    val dial = remember { FocusRequester() }; val scope = rememberCoroutineScope()
    Rows {
        if (player.audioTracks.isEmpty()) note(tr("This stream has no separate sound tracks."))
        lines(player.audioTracks, { it.id }) { t -> Pick(t.label, t.on, lead = { ChoiceDot(t.on) }, trail = {}) { act.onAudio(t) } }
        act.soundTiming?.takeIf { player.delaysSound }?.let { t ->
            heading(tr("This stream"))
            line { Dial(tr("Sound timing"), soundDelayLabel(t.ms), modifier = Modifier.focusRequester(dial), lead = tile(Icons.clock, Hue.teal), less = { t.move(player, t.ms - SOUND_STEP_MS) },
                typed = DialTyping("${t.ms}") { w -> soundDelayTyped(w)?.let { t.move(player, it) } }) { t.move(player, t.ms + SOUND_STEP_MS) } }
            // Its line goes once pressed: a remote is on the timing then, as on subtitles'.
            if (t.ms != 0L) line { Pick(tr("Reset"), false, note = tr("As made"), opens = false, lead = tile(Icons.refresh, Hue.slate)) { t.move(player, 0); scope.launch { dial.take() } } }
            note(tr("If the sound doesn't match the picture: + plays it later, − earlier."))
        }
        heading(tr("For every video"))
        line { NumberDial(tr("Volume"), prefs.volume, 100..200, 10, { if (it == 100) tr("Normal") else "$it%" }, lead = tile(Icons.sound, Hue.blue)) { v -> store.setPrefs { it.copy(volume = v) } } }
        line { Pick(tr("Volume levelling"), prefs.boost, value = if (prefs.boost) tr("On") else tr("Off"), note = tr("Quiet speech louder, loud scenes softer"), lead = tile(Icons.pulse, Hue.amber)) { store.setPrefs { it.copy(boost = !it.boost) } } }
    }
}

/** Subtitles: two boxes, Subtitle 1 on top and Subtitle 2 under it, each saying what it shows and opening its own page; then their timing and look. */
@Composable
private fun Subtitles(player: Player, delayMs: Long, timing: TimingState, act: PanelActions, open: (SubPage) -> Unit, find: (Int) -> Unit, translate: (String?) -> Unit) {
    val store = LocalStore.current; val prefs = store.prefs; val type = LocalType.current
    val none = player.subtitleTracks.isEmpty()
    val first = firstOn(player, act)
    val dial = remember { FocusRequester() }; val scope = rememberCoroutineScope()
    Rows {
        if (!none && player.subtitleTracks.all { it.maybe }) note(tr("This stream brings none of its own. Any you can see are part of the picture and can't be turned off."))
        line("box one") {
            SubBox(1, tr("Subtitle 1"), tr("On top"), first ?: if (none) tr("None") else tr("Off"), { open(SubPage.One) }) {
                if (none) {
                    Txt(tr("This video has no subtitles. Find some online, or load a file."), settingNote(type), maxLines = 3)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        Button(tr("Find online"), look = Look.Primary, modifier = Modifier.weight(1f)) { find(1) }
                        Button(tr("Load a file"), modifier = Modifier.weight(1f), onClick = act.onFile)
                    }
                }
            }
        }
        line("box two") {
            SubBox(2, tr("Subtitle 2"), tr("Underneath, for a second person"), act.second ?: tr("Off"), { open(SubPage.Two) }) {
                val going = act.secondProgress
                if (going != null) Progressing(going)
                else if (act.second == null && first == null && act.seconds.isEmpty() && act.secondTracks.isEmpty()) {
                    Txt(tr("Find Subtitle 1 first, then translate it here. Or find a second language online."), settingNote(type), maxLines = 3)
                    Button(tr("Find online"), modifier = Modifier.fillMaxWidth()) { find(2) }
                } else if (act.second == null && first != null) {
                    // Into its language where one is set: the page opens with it chosen.
                    val to = tongueFor(prefs.subtitleToo)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        Button(if (to != null) tr("Translate into {1}", tongueName(to)) else tr("Translate"), look = Look.Primary, modifier = Modifier.weight(1.4f)) { translate(to) }
                        Button(tr("Find online"), modifier = Modifier.weight(1f)) { find(2) }
                    }
                }
            }
        }
        if (!none) {
            heading(tr("Text"))
            line { Dial(tr("Timing"), delayLabel(delayMs), modifier = Modifier.focusRequester(dial), lead = tile(Icons.clock, Hue.teal), less = { act.onDelay(delayMs - 100) }, typed = delayTyping(delayMs, act.onDelay)) { act.onDelay(delayMs + 100) } }
            // Moved to where people speak, by what is heard of the sound around here.
            if (!player.live) line {
                Pick(tr("Time by speech"), false, note = when (timing) {
                    TimingState.Idle -> tr("Moves the lines to where people speak")
                    TimingState.Working -> tr("Listening…")
                    is TimingState.Moved -> if (timing.speed == 1.0) tr("Moved to {1}", delayLabel(timing.delayMs)) else tr("Moved to {1}, speed {2}", delayLabel(timing.delayMs), paceLabel(timing.speed))
                    TimingState.Right -> tr("Already matches the speech")
                    is TimingState.Failed -> timing.why
                }, opens = false, lead = tile(Icons.mic, Hue.violet)) { act.onTime() }
            }
            // Its line goes once pressed: a remote is on Timing then.
            act.onResetTime?.let { back -> line { Pick(tr("Reset"), false, note = tr("As made"), opens = false, lead = tile(Icons.refresh, Hue.slate)) { back(); scope.launch { dial.take() } } } }
            // Where that isn't what Undo goes back to.
            if (timing is TimingState.Moved && (timing.beforeMs != 0L || timing.beforeSpeed != 1.0)) line { Pick(tr("Undo"), false, note = tr("Back to {1}", delayLabel(timing.beforeMs)), opens = false, lead = tile(Icons.refresh, Hue.slate)) { act.onUndoTime() } }
            heading(tr("How they look"))
            look(prefs, store)
        }
    }
}

/** One of the two: its number, its name and where it shows; what it shows, which opens its page; and under it, where it needs them, ways on. */
@Composable
internal fun SubBox(n: Int, name: String, where: String, value: String, onOpen: () -> Unit, more: @Composable ColumnScope.() -> Unit) {
    val type = LocalType.current
    val hue = if (n == 1) Color(0xFF9CC1FF) else Ink.pandan
    Column(Modifier.padding(vertical = 5.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(6.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().pressable(14.dp, onClick = onOpen).padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).background(hue.copy(alpha = .16f), RoundedCornerShape(10.dp)), Alignment.Center) {
                Txt("$n", type.label.copy(color = hue, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp))
            }
            Column(Modifier.weight(1f)) {
                Txt(name, settingName(type).copy(fontWeight = FontWeight.Bold, fontSize = 16.sp))
                Txt(where, settingNote(type), maxLines = 2)
            }
            Row(Modifier.widthIn(max = 170.dp).background(Ink.line, RoundedCornerShape(20.dp)).padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Txt(value, type.label.copy(fontWeight = FontWeight.SemiBold), Modifier.weight(1f, false))
                Icon(Icons.forward, 14.dp, Ink.mute)
            }
        }
        Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), content = more)
    }
}

/** Subtitle 1 translated for Subtitle 2, this far (0 to 1). */
@Composable
internal fun Progressing(f: Float) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Txt(tr("Translating…"), type.label.copy(fontWeight = FontWeight.SemiBold))
            Txt("${(f * 100).toInt()}%", type.label.copy(color = Ink.pandan, fontWeight = FontWeight.Bold))
        }
        Box(Modifier.fillMaxWidth().height(6.dp).background(Ink.line, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(f.coerceIn(.02f, 1f)).height(6.dp).background(Ink.pandan, RoundedCornerShape(3.dp)))
        }
    }
}

/** Subtitle 1's page: off, or the video's own (the language set first); found online, a file, or translated in its place. */
@Composable
private fun SubtitleOne(player: Player, act: PanelActions, onBack: () -> Unit, onFind: () -> Unit) {
    val store = LocalStore.current; val prefs = store.prefs
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    var others by remember { mutableStateOf(false) }
    Column {
        BackLine(tr("Subtitle 1"), first, onBack)
        Rows(Modifier.weight(1f)) {
            note(tr("Shown on top."))
            if (player.subtitleTracks.isEmpty()) note(tr("This video has no subtitles. Find some online, or load a file."))
            else {
                val translated = act.translatedInside
                val off = translated == null && player.subtitleTracks.none { it.on }
                line("off") { Pick(tr("Off"), off, lead = { ChoiceDot(off) }, trail = {}) { act.onSubtitle(null) } }
                // Drawn by the app over the video, read from the one picked (kept on, hidden): it shows as on, that one as not.
                if (translated != null) line("translated inside") { Pick(translated, true, note = if (act.translatingInside) tr("Translating…") else null, lead = { ChoiceDot(true) }, trail = {}) {} }
                // The language that is set comes first, then those it doesn't name, and last the others, folded away.
                val (unnamed, rest) = player.subtitleTracks.partition { it.unnamed }
                val mine = rest.filter { choose(listOf(it), prefs.subtitleLang, or = false) != null }
                fun LazyListScope.tracks(tracks: List<Track>) = lines(tracks, { it.id }) { t ->
                    val on = translated == null && t.on && t.id !in player.deadSubtitles
                    Pick(t.label, on, note = if (t.id in player.deadSubtitles) tr("Didn't load") else if (t.maybe) tr("Often empty") else null, lead = { ChoiceDot(on) }, trail = {}) { act.onSubtitle(t) }
                }
                val (other, read) = (rest - mine.toSet()).partition { foreign(prefs, it.label, it.lang) }
                if (mine.isEmpty() && rest.isNotEmpty()) note(tr("None in {1}. Choose one in another language to read it, or to translate it.", tr(prefs.subtitleLang)))
                tracks(mine + read)
                folding(other, { translated == null && it.on }, others, { others = !others }) { tracks(it) }
                if (unnamed.isNotEmpty()) { heading(tr("Language not given by the source")); tracks(unnamed) }
            }
            heading(tr("Add"))
            line { Pick(tr("Find online"), false, icon = Icons.forward, lead = tile(Icons.search, Hue.blue), onClick = onFind) }
            line { Pick(tr("Load a file"), false, icon = Icons.forward, lead = tile(Icons.folder, Hue.orange), onClick = act.onFile) }
            // The one shown, its words translated in its place (Google Translate, free, or the person's own AI); for a second person, Subtitle 2's.
            if (player.subtitleTracks.any { it.on }) line { Pick(tr("Translate Subtitle 1"), false, note = tr("Replaces it with a translation into {1}, with {2}", targetName(prefs), translatorName(store)), icon = Icons.forward, lead = tile(PlayerIcons.translate, Hue.blue), onClick = act.onTranslate) }
        }
    }
}

/** Subtitle 2's page: off, or what the video already has; if it isn't there, Subtitle 1 translated, or one found online; its own timing. */
@Composable
private fun SubtitleTwo(player: Player, act: PanelActions, onBack: () -> Unit, onFind: () -> Unit, onTranslate: () -> Unit) {
    val store = LocalStore.current; val prefs = store.prefs
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val one = firstOn(player, act)
    var others by remember { mutableStateOf(false) }
    // Its language first, then as they came.
    val files = act.seconds.sortedBy { if (prefs.subtitleToo != null && spokenIn(it.lang) == prefs.subtitleToo) 0 else 1 }
    Column {
        BackLine(tr("Subtitle 2"), first, onBack)
        Rows(Modifier.weight(1f)) {
            note(tr("Shown underneath Subtitle 1, so two people can each read their own language."))
            heading(tr("This video has"))
            val off = act.second == null
            line("two off") { Pick(tr("Off"), off, lead = { ChoiceDot(off) }, trail = {}) { act.onSecond(null) } }
            fun LazyListScope.files(files: List<Subtitle>) = lines(files, { "two " + it.url }) { x ->
                val on = act.secondUrl == x.url
                // The one Subtitle 1 shows is there, but not to be picked again.
                if (!on && x.lang == one) Pick(x.lang, false, note = tr("Already Subtitle 1"), lead = { ChoiceDot(false) }, trail = {}) {}
                else Pick(x.lang, on, lead = { ChoiceDot(on) }, trail = {}) { act.onSecond(x) }
            }
            fun LazyListScope.tracks(tracks: List<Track>) = lines(tracks, { "two track " + it.id }) { t ->
                val on = act.secondTrack == t.id
                if (t.on) Pick(t.label, false, note = tr("Already Subtitle 1"), lead = { ChoiceDot(false) }, trail = {}) {}
                else Pick(t.label, on, lead = { ChoiceDot(on) }, trail = {}) { act.onSecondTrack(t) }
            }
            // A file or a track inside: those in a language this person reads, or in none that is said, then the others folded away.
            val (otherFiles, readFiles) = files.partition { foreign(prefs, it.lang) }
            val (otherTracks, readTracks) = act.secondTracks.partition { !it.unnamed && foreign(prefs, it.label, it.lang) }
            files(readFiles); tracks(readTracks)
            folding(otherFiles + otherTracks, { if (it is Track) act.secondTrack == it.id else act.secondUrl == (it as Subtitle).url }, others, { others = !others }) { files(it.filterIsInstance<Subtitle>()); tracks(it.filterIsInstance<Track>()) }
            if (files.isEmpty() && act.secondTracks.isEmpty()) note(tr("This video brings no other subtitles. Translate Subtitle 1, or find some online."))
            heading(tr("Not in the list?"))
            item("two translate", SettingRow) { Button(tr("Translate Subtitle 1 into another language"), look = Look.Primary, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = onTranslate) }
            item("two find", SettingRow) { Button(tr("Find online"), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = onFind) }
            // One inside the video comes as the player has it: no timing of its own.
            if (act.second != null && act.secondTrack == null) {
                heading(tr("Subtitle 2 only"))
                line { Dial(tr("Timing"), delayLabel(act.secondDelayMs), note = tr("Beside Subtitle 1's timing"), lead = tile(Icons.clock, Hue.teal), less = { act.onSecondDelay(act.secondDelayMs - 100) }, typed = delayTyping(act.secondDelayMs, act.onSecondDelay)) { act.onSecondDelay(act.secondDelayMs + 100) } }
            }
        }
    }
}

/** Subtitle 1 translated into a language for Subtitle 2: the few at hand, or all of them; what is sent, and where; how far it is. */
@Composable
private fun TranslateTwo(player: Player, act: PanelActions, into: String?, onInto: (String) -> Unit, onBack: () -> Unit, onAll: () -> Unit) {
    val store = LocalStore.current; val prefs = store.prefs; val type = LocalType.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val one = firstOn(player, act)
    val oneCode = one?.let(::spokenIn)?.let(::tongueFor)
    val hand = tonguesAtHand(prefs, oneCode)
    val to = into ?: hand.firstOrNull() ?: "en"
    val shown = if (to in hand) hand else listOf(to) + hand.dropLast(1)
    Column {
        BackLine(tr("Translate into Subtitle 2"), first, onBack)
        Rows(Modifier.weight(1f)) {
            if (one == null) note(tr("Turn on Subtitle 1 first: it is what is translated."))
            else item("from", SettingRow) {
                Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(10.dp)) {
                    Txt(tr("From {1} (Subtitle 1)", one), settingNote(type))
                    Txt(tr("Into"), settingNote(type))
                    FlowRow(Modifier.focusGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                        for (c in shown) Chip(tongueName(c), c == to) { onInto(c) }
                        Chip(tr("More languages…"), false, onClick = onAll)
                    }
                }
            }
            val going = act.secondProgress
            if (going != null) item("going", SettingRow) { Box(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(14.dp)) { Progressing(going) } }
            else if (one != null) {
                item("go", SettingRow) { Button(tr("Translate into {1}", tongueName(to)), look = Look.Primary, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) { act.onSecondTranslate(to) } }
                note(tr("The lines of Subtitle 1 are sent to {1}. It takes a few seconds, and is kept for next time.", translatorName(store)))
            }
        }
    }
}

/** Every language there is to translate into: found by typing a few letters of its name, in this language, in English or its own. */
@Composable
internal fun AllTongues(onBack: () -> Unit, onPick: (String) -> Unit) {
    val first = remember { FocusRequester() }
    val q = remember { androidx.compose.foundation.text.input.TextFieldState() }
    val found = remember(q.text, Lang.code) { tonguesFound(q.text.toString()) }
    LaunchedEffect(Unit) { first.take() }
    Column {
        BackLine(tr("All languages"), first, onBack)
        Field(q, tr("Search languages"), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), icon = Icons.search, onClear = { q.clearText() }) {}
        Rows(Modifier.weight(1f)) {
            if (found.isEmpty()) note(tr("No language is called that."))
            lines(found, { "tongue " + it.code }) { t -> Pick(t.label, false, value = t.own.takeIf { it != t.label }, opens = false) { onPick(t.code) } }
        }
    }
}

/** How subtitles look, as Settings has it, with a few choices side by side where they fit and the colours as colours. */
private fun LazyListScope.look(p: Prefs, store: Store) {
    fun set(f: (Prefs) -> Prefs) { store.setPrefs(f) }
    line("look size") { NumberDial(tr("Size"), p.size, 30..220, 10) { v -> set { it.copy(size = v) } } }
    line("look raise") { NumberDial(tr("Height"), p.raise, 0..40, 2) { v -> set { it.copy(raise = v) } } }
    line("look width") { NumberDial(tr("Width"), p.subtitles.width, 40..100, 5) { v -> set { it.copy(subtitles = it.subtitles.copy(width = v)) } } }
    line("look tint") { ColourLine(tr("Colour"), p.textColour) { v -> set { it.withText(v) } } }
    line("look solid") { NumberDial(tr("Opacity"), p.textSolid, 20..100, 10) { v -> set { it.copy(textSolid = v) } } }
    line("look edge") { Few(tr("Edge"), Edge.entries, p.edge, { it.label }) { v -> set { it.copy(edge = v) } } }
    if (p.edge == Edge.Outline) line("look outline") { NumberDial(tr("Outline thickness"), p.outline, 50..400, 25) { v -> set { it.copy(subtitles = it.subtitles.copy(outline = v)) } } }
    if (p.edge != Edge.None) line("look edge tint") { ColourLine(tr("Edge colour"), p.edgeColour) { v -> set { it.copy(edgeRgb = v) } } }
    if (p.edge != Edge.None) line("look edge solid") { NumberDial(tr("Edge opacity"), p.edgeSolid, 10..100, 10) { v -> set { it.copy(edgeSolid = v) } } }
    line("look box") { NumberDial(tr("Background"), p.boxSolid, 0..100, 10, { if (it == 0) tr("None") else "$it%" }) { v -> set { it.copy(box = v) } } }
    if (p.boxSolid > 0) line("look box tint") { ColourLine(tr("Background colour"), p.boxColour) { v -> set { it.withBox(v) } } }
    line("look font") { Few(tr("Letters"), subtitleLetters(store, p.font), p.font, { it.label }) { v -> set { it.copy(font = v) } } }
    line("look own font") { OwnFontRow(p, store) }
    line("look bold") { Pick(tr("Bold"), p.bold, value = if (p.bold) tr("On") else tr("Off")) { set { it.copy(bold = !it.bold) } } }
}

/** A subtitle delay as it is shown: "As made", or "+1.2 s". */
fun delayLabel(ms: Long): String = if (ms == 0L) tr("As made") else "${if (ms > 0) "+" else "−"}${kotlin.math.abs(ms) / 1000}.${kotlin.math.abs(ms) % 1000 / 100} s"

/** First which title it is (asked once, then kept), then its subtitles for this episode; the one chosen is fetched and given to [onPick]. */
@Composable
private fun FindOnline(title: Title, e: Episode, known: Match?, film: Boolean, onBack: () -> Unit, onPick: suspend (Subtitle) -> Unit) {
    val store = LocalStore.current
    val name = remember { androidx.compose.foundation.text.input.TextFieldState(lookupName(title.name)) }
    var match by remember { mutableStateOf(known) }
    var choices by remember { mutableStateOf<List<Match>?>(null) }
    var subs by remember { mutableStateOf<List<Subtitle>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var asked by remember { mutableIntStateOf(0) }
    var season by remember { mutableIntStateOf(e.season ?: 1) }
    var number by remember { mutableIntStateOf(e.number ?: 1) }
    val first = remember { FocusRequester() }
    var fetching by remember { mutableStateOf<String?>(null) }
    // One language at a time, as a search finds many: the person's own first.
    var only by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(asked, match) {
        if (match != null) return@LaunchedEffect
        failed = false; choices = null
        // As the source names it: it may be sure by itself. Not once the person has said it is another.
        if (asked == 0) { store.idsOf(title, store.known(title), film); store.found(title)?.let { match = it; return@LaunchedEffect } }
        try { choices = store.matches(name.text.toString().trim(), film) } catch (x: CancellationException) { throw x } catch (_: Throwable) { failed = true }
    }
    LaunchedEffect(match, season, number, asked) {
        val m = match ?: return@LaunchedEffect
        failed = false; subs = null
        kotlinx.coroutines.delay(300)
        try { subs = store.onlineSubtitles(m, season, number) } catch (x: CancellationException) { throw x } catch (_: Throwable) { failed = true }
    }
    LaunchedEffect(match == null) { first.take() }
    Column {
        BackLine(tr("Back to subtitles"), first, onBack)
        Rows(Modifier.weight(1f)) {
            val m = match
            if (m == null) {
                heading(tr("Which title is it?"))
                item { Field(name, tr("Title"), Modifier.fillMaxWidth()) { asked++ } }
                item { Spacer(Modifier.height(0.dp)) }
                line { Pick(tr("Search"), false, lead = tile(Icons.search, Hue.blue)) { asked++ } }
                when {
                    failed -> note(tr("Couldn't reach the title list. Try again in a moment."))
                    choices == null -> item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Busy() } }
                    choices!!.isEmpty() -> note(tr("No title by that name. Try its English name."))
                    else -> { item { Spacer(Modifier.height(0.dp)) }; lines(choices!!, { it.imdb }) { c -> Pick(c.name, false, note = listOfNotNull(if (c.film) tr("Film") else tr("Series"), c.year).joinToString("  ·  ")) { store.setMatch(title, c); match = c } } }
                }
            } else {
                line { Pick(m.name.ifEmpty { title.name }, false, note = tr("Not this one? Choose another title"), icon = Icons.forward, lead = tile(Icons.film, Hue.blue)) { asked++; match = null } }
                if (!m.film) {
                    line { NumberDial(tr("Season"), season, 1..999, 1, { "$it" }) { season = it } }
                    line { NumberDial(tr("Episode"), number, 1..9999, 1, { "$it" }) { number = it } }
                }
                when {
                    failed -> { item { Spacer(Modifier.height(0.dp)) }; line { Pick(tr("Couldn't reach the subtitle sites. Try again"), false) { asked++ } } }
                    subs == null -> item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Busy() } }
                    subs!!.isEmpty() -> note(tr("None for this episode. The season or number may be counted differently there."))
                    else -> {
                        val counts = subs!!.groupingBy { it.lang }.eachCount()
                        val langs = counts.keys.toList()
                        val lang = only?.takeIf { it in langs } ?: langs.first()
                        if (langs.size > 1) item(key = "langs") {
                            val row = rememberLazyListState(langs.indexOf(lang).coerceAtLeast(0))
                            // Room within for a chip's ring.
                            LazyRow(Modifier.mouseDrags(row).fillMaxWidth().padding(top = 4.dp).focusGroup(), row, PaddingValues(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(langs, key = { it }) { l -> Counted(tr(l), counts[l] ?: 0, l == lang) { only = l } }
                            }
                        } else item { Spacer(Modifier.height(0.dp)) }
                        lines(subs!!.filter { it.lang == lang }, { it.url }) { o ->
                            Found(o, fetching == o.url) {
                                if (fetching == null) scope.launch {
                                    fetching = o.url
                                    try { onPick(store.services.fetch(o, season.takeIf { !m.film }, number.takeIf { !m.film })) } catch (x: CancellationException) { if (x is kotlinx.coroutines.TimeoutCancellationException) store.notice = tr("It didn't answer") else throw x } catch (x: Throwable) { store.notice = x.message ?: tr("That one couldn't be fetched") } finally { fetching = null }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What is marked of an episode's intro, recap or credits; -1 is not marked. */
@Immutable data class Marked(val episode: String, val kind: SkipKind = SkipKind.Intro, val from: Long = -1, val to: Long = -1)

internal fun SkipKind.part() = when (this) { SkipKind.Intro -> tr("Intro"); SkipKind.Recap -> tr("Recap"); SkipKind.Credits -> tr("Credits") }

/** Marking an intro, recap or credits as it plays, where it starts and where it ends, then sending it for everyone (Store.sendSkip). */
@Composable
private fun MarkSkip(s: Screen.Play, player: Player, film: Boolean, act: PanelActions, onBack: () -> Unit) {
    val store = LocalStore.current
    val e = s.episodes[s.index]
    // Kept on the screen, not here: closing the panel to play on to where it ends loses nothing.
    val m = s.marked?.takeIf { it.episode == e.data } ?: Marked(e.data)
    fun mark(f: (Marked) -> Marked) { s.marked = f(m) }
    // Marking has begun: closed, the video shows its buttons to mark with as it plays.
    LaunchedEffect(e.data) { if (s.marked?.episode != e.data) s.marked = Marked(e.data) }
    val kind = m.kind; val from = m.from; val to = m.to
    var sending by remember { mutableStateOf(false) }
    var said by remember(e.data) { mutableStateOf<Pair<Boolean, String>?>(null) }
    val ids by produceState<Map<String, String>?>(null, s.title, e.data) { value = store.idsOf(s.title, store.known(s.title), film) }
    val place = ids?.let { skipPlace(it) }
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { first.take() }
    fun at(ms: Long) = if (ms < 0) tr("Not marked") else clock(ms)
    Column {
        BackLine(tr("Back"), first, onBack)
        Rows(Modifier.weight(1f)) {
            note(when {
                ids == null -> tr("Finding which title this is")
                place == null -> tr("It isn't known which title this is. Choose it in Subtitles, Find online, then send")
                else -> tr("Play to where it starts and mark it, then to where it ends. It is sent to {1} for everyone who watches this.", place.label)
            })
            line { Few(tr("What it is"), SkipKind.entries, kind, { it.part() }) { k -> mark { it.copy(kind = k) }; said = null } }
            line { Pick(tr("It starts here"), from >= 0, value = at(from), note = tr("Where the video is now"), opens = false, lead = tile(Icons.previous, Hue.green)) { val at = player.positionMs; mark { it.copy(from = at) }; said = null } }
            line { Pick(tr("It ends here"), to >= 0, value = at(to), note = tr("Where the video is now"), opens = false, lead = tile(Icons.next, Hue.red)) { val at = player.positionMs; mark { it.copy(to = at) }; said = null } }
            if (from >= 0) line { Pick(tr("Watch it from its start"), false, lead = tile(Icons.refresh, Hue.slate)) { player.seekTo((from - 2000).coerceAtLeast(0)) } }
            if (place != null) item {
                Button(if (sending) tr("Sending") else tr("Send to {1}", place.label), Icons.forward, Look.Primary, Modifier.fillMaxWidth().padding(top = 14.dp)) {
                    val problem = skipProblem(kind, from, to, player.durationMs)
                    if (problem != null) said = false to problem
                    else if (!sending) scope.launch {
                        sending = true
                        try {
                            val wrong = store.sendSkip(ids.orEmpty(), e, film, kind, from, to, player.durationMs, s.title.source)
                            said = if (wrong == null) true to tr("Sent. Thank you") else false to wrong
                            if (wrong == null) { act.onSkipSent(Skip(kind, from, to)); s.marked = null }
                        } finally { sending = false }
                    }
                }
            }
            said?.let { (ok, text) -> item { Said(text, ok, Modifier.padding(vertical = 6.dp)) } }
        }
    }
}

/** What plays and how, read again every second, and all of it as text to paste into a message (the server's name, never its link). */
@Composable
private fun StreamInfo(s: Screen.Play, player: Player, stream: Stream?, software: Boolean, onBack: () -> Unit) {
    val store = LocalStore.current
    val facts by produceState<Facts?>(null, player) { while (true) { value = runCatching { player.facts() }.getOrNull(); kotlinx.coroutines.delay(1000) } }
    val first = remember { FocusRequester() }
    var copied by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { first.take() }
    val f = facts
    val e = s.episodes[s.index]
    fun none(v: String?) = v?.takeIf { it.isNotBlank() } ?: tr("Not known")
    fun mbps(bits: Long) = if (bits >= 1_000_000) tr("{1} Mbps", ((bits / 100_000) / 10.0).toString()) else tr("{1} kbps", bits / 1000)
    fun channels(n: Int) = when (n) { 0 -> null; 1 -> tr("Mono"); 2 -> tr("Stereo"); 6 -> "5.1"; 8 -> "7.1"; else -> n.toString() }
    fun size(w: Int, h: Int): String? {
        if (w <= 0 || h <= 0) return null
        val k = when { w >= 3800 || h >= 2100 -> "4K"; w >= 2500 || h >= 1400 -> "1440p"; w >= 1900 || h >= 1000 -> "1080p"; w >= 1260 || h >= 700 -> "720p"; else -> "${h}p" }
        return "$w × $h ($k)"
    }
    val subtitle = player.subtitleTracks.firstOrNull { it.on }
    val audio = player.audioTracks.firstOrNull { it.on }
    val sections: List<Pair<String, List<Pair<String, String>>>> = listOf(
        tr("Source") to listOfNotNull(
            tr("Title") to (s.title.name + if (s.episodes.size > 1) " · " + e.full() else ""),
            tr("Source") to (store.source(s.title.source)?.name ?: s.title.source),
            stream?.let { tr("Stream") to (it.name + (it.quality.takeIf { q -> q > 0 }?.let { q -> " · ${q}p" } ?: "")) },
            stream?.from?.takeIf { it.isNotBlank() }?.let { tr("Given by") to it },
            stream?.let { tr("Server") to none(hostOf(it.url)) },
        ),
        // A torrent whose files are known: the whole of it (a season's or a show's pack) and the one file that plays, as a source tells only one of them.
        packSizes(stream, store.torrents.listed).let { p -> tr("Torrent") to listOfNotNull(p?.let { tr("Whole torrent") to it.first }, p?.let { tr("This file") to it.second }) },
        tr("Player") to listOfNotNull(
            tr("Engine") to none(f?.engine),
            tr("Decoder") to (f?.decoder?.let { d -> d + " · " + if (f.software) tr("Software") else tr("Hardware") } ?: tr("Not known")),
            tr("Software decoding") to if (software) tr("On") else tr("Off"),
        ),
        tr("Video") to listOfNotNull(
            tr("Codec") to none(listOfNotNull(f?.hdr, f?.codec?.takeIf { it != "Dolby Vision" }).joinToString(" · ")),
            tr("Resolution") to none(f?.let { size(it.width, it.height) }),
            tr("Bitrate") to none(f?.bitrate?.takeIf { it > 0 }?.let(::mbps)),
            tr("Frame rate") to none(f?.fps?.takeIf { it > 0 }?.let { tr("{1} fps", ((it * 1000).toInt() / 1000.0).toString()) }),
            tr("HDR") to (f?.hdr ?: tr("None")),
        ),
        tr("Audio") to listOfNotNull(
            tr("Track") to none(audio?.label?.trim()),
            tr("Codec") to none(f?.audioCodec),
            tr("Channels") to none(f?.channels?.let(::channels)),
            tr("Sample rate") to none(f?.sampleRate?.takeIf { it > 0 }?.let { tr("{1} kHz", (it / 100 / 10.0).toString().removeSuffix(".0")) }),
        ),
        tr("Subtitle") to listOf(
            tr("Name") to (subtitle?.label ?: tr("Off")),
        ) + listOfNotNull(subtitle?.lang?.takeIf { it.isNotBlank() }?.let { tr("Language") to it }),
        tr("This device") to listOfNotNull(
            tr("Device") to store.platform.deviceName,
            tr("App") to store.platform.version,
            f?.display?.let { tr("Screen's HDR") to (it.joinToString(", ").ifEmpty { tr("None") }) },
        ),
        tr("Playback") to listOf(
            tr("First picture") to (f?.firstFrameMs?.takeIf { it > 0 }?.let { tr("{1} s", ((it / 100) / 10.0).toString()) } ?: tr("Not yet")),
            tr("Waits for the stream") to (f?.rebuffers ?: 0).toString(),
        ),
    ).filter { it.second.isNotEmpty() }
    Column {
        BackLine(tr("Back"), first, onBack)
        Rows(Modifier.weight(1f)) {
            if (f == null) note(tr("This player doesn't say more of what it plays."))
            for ((name, facts) in sections) {
                heading(name)
                lines(facts.withIndex().toList(), { name + it.index }) { (_, kv) -> Fact(kv.first, kv.second) }
            }
        }
        // Kept in view at the foot, wherever the facts are scrolled to.
        Column(Modifier.fillMaxWidth().background(if (Ink.glass) Color.Transparent else Ink.base).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Button(tr("Copy report"), Icons.copy, Look.Primary, Modifier.fillMaxWidth()) {
                copied = store.platform.copy(sections.joinToString("\n\n", "Streamlah ${store.platform.version}\n\n") { (name, lines) -> name + "\n" + lines.joinToString("\n") { (k, v) -> "$k: $v" } })
            }
            Txt(if (copied == true) tr("Copied") else if (copied == false) tr("Nothing here can copy") else tr("All of the above as text, to paste into a message. No link is in it"), LocalType.current.small.copy(textAlign = TextAlign.Center), Modifier.padding(top = 8.dp), 2)
        }
    }
}

/** The torrent [stream] plays from, where its files are known ([l]): the whole torrent's size, and the file playing's, with its name. */
fun packSizes(stream: Stream?, l: Torrents.Listed?): Pair<String, String>? {
    if (stream == null || l == null || !stream.torrent || hashOf(stream.url) != l.hash) return null
    return sizeText(l.files.sumOf { it.bytes }) to sizeText(l.chosen.bytes) + " · " + l.chosen.path.substringAfterLast('/')
}

/** One thing Stream info says: what it is, and what it is here. Focusable, so a remote scrolls through them. */
@Composable
private fun Fact(name: String, value: String) {
    val type = LocalType.current; val end = LocalEnd.current
    Row(Modifier.fillMaxWidth().pressable(14.dp, inside = end?.ring) {}.background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp)) {
        Txt(name, type.small.copy(color = Ink.mute), Modifier.width(120.dp).padding(top = 2.dp), 2)
        Txt(value, type.label, Modifier.weight(1f), 3)
    }
}

/** A language to look at, with how many there are in it. */
@Composable
private fun Counted(text: String, n: Int, on: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.pressable(18.dp, onClick = onClick).background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(18.dp)).height(36.dp).padding(horizontal = 15.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Txt(text, type.small.copy(color = if (on) Ink.base else Ink.ivory))
        Txt("$n", type.small.copy(color = if (on) Ink.base.copy(alpha = .55f) else Ink.mute))
    }
}

/** One subtitle a search found: its language's code, the release it was made for, and where it is from. */
@Composable
private fun Found(o: Subtitle, fetching: Boolean, onClick: () -> Unit) {
    val type = LocalType.current; val end = LocalEnd.current
    // A note is "where  ·  which release".
    val from = o.note?.substringBefore("  ·  "); val release = o.note?.substringAfter("  ·  ", "")?.ifEmpty { null }
    Row(Modifier.fillMaxWidth().pressable(14.dp, inside = end?.ring, onClick = onClick).background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.widthIn(min = 34.dp).height(24.dp).border(1.5.dp, Ink.pandan.copy(alpha = .8f), RoundedCornerShape(7.dp)).padding(horizontal = 5.dp), Alignment.Center) {
            Txt(languageCode(o.lang), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold))
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            // A release name breaks after its dots, not inside a word.
            Txt(release?.replace(".", ".​")?.replace("_", "_​") ?: tr(o.lang), type.label, maxLines = 2)
            if (from != null) Txt(from, type.small)
        }
        if (fetching) Busy(Modifier.width(30.dp)) else Icon(Icons.download, 20.dp, Ink.mute)
    }
}

@Composable
private fun Episodes(s: Screen.Play, act: PanelActions) {
    val index = s.index
    // With pictures, where TMDB has them for this title.
    val store = LocalStore.current
    // Or, where the show is known and they have none yet, its own picture standing in for them.
    val stand = s.art ?: s.title.poster
    val looks = store.looks(s.title)?.takeIf { l -> s.episodes.any { l.of(it)?.picture != null } || stand != null && s.episodes.any { l.of(it) != null } }
    // Of several seasons, one at a time (the last, of what has no season); a long one, or one season, 50 at a time.
    val seasons = remember(s.episodes) { s.episodes.map { it.season }.distinct().takeIf { it.size > 1 } }
    val pages = remember(s.episodes) { episodePages(s.episodes) }
    fun label(i: Int): String { val n = s.episodes[pages[i].first()].season
        return episodePageName(seasons != null, n, rangeLabel(pages[i].map { s.episodes[it] }, pages[i].first()), pages.count { p -> s.episodes[p.first()].season == n } > 1) }
    var page by remember(pages) { mutableIntStateOf(pages.indexOfFirst { index in it }.coerceAtLeast(0)) }
    // The page turned to: its pictures too (anime's are found a page at a time).
    LaunchedEffect(pages, page) { store.findLooks(s.title, store.known(s.title), s.episodes, pages[page].map { s.episodes[it] }) }
    // Gone into from Keep watching, its title's page never asked: their scores, and what each is about where TMDB and Kitsu don't say.
    LaunchedEffect(s.episodes) { store.findEpisodeScores(s.title, store.known(s.title), s.episodes) }
    // Their scores and what each is about, as the title's page has them; a list without pictures shows them too.
    val marks = store.marks(s.title)
    val told = looks != null || s.episodes.any { store.episodeScore(s.title, it) != null || store.episodePlot(s.title, it) != null || episodeKind(s.title, it) != null }
    val state = rememberLazyListState()
    // Opens at the episode that plays.
    LaunchedEffect(page) { state.scrollToItem((pages[page].indexOf(index) - 1).coerceAtLeast(0)) }
    Column {
        if (pages.size > 1) Margins(16.dp, 16.dp) { val drag = rememberLazyListState(page); LazyRow(Modifier.mouseDrags(drag).padding(top = 10.dp).focusGroup(), drag, PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages.size) { i -> Chip(label(i), i == page, tail = if (seasons == null) null else store.averageScore(s.title, pages[i].map { s.episodes[it] })?.let { shownScore(it) to scoreInk(it) }) { page = i } }
        } }
        Margins(16.dp, 32.dp) { LazyColumn(Modifier.weight(1f).padding(top = 4.dp).scrollBar(state), state, PaddingValues(16.dp, 8.dp, 16.dp, 24.dp)) { grouped {
            lines(pages[page], { it }) { i -> val e = s.episodes[i]
                if (!told) Pick(e.full(), i == index) { act.onEpisode(i) }
                else { val end = LocalEnd.current; Row(Modifier.fillMaxWidth().pressable(14.dp, inside = end?.ring) { act.onEpisode(i) }.background(if (i == index) Ink.line else Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    val look = looks?.of(e)
                    // Still to come: its day, and no play sign.
                    val ahead = i != index && store.ahead(s.title, e, look)
                    if (looks != null) EpisodePicture(s.title, look, 112.dp, stand, out = !ahead)
                    val score = store.episodeScore(s.title, e)
                    // Not seen yet, where spoilers are hidden: what it is about blurred.
                    val hidden = store.prefs.spoilers && i != index && (marks[e.id] ?: 0f) < 1f
                    // Its number above its own name, its score beside the number; alone where it has none, as its name has it ("Episode 29.1").
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        val named = lookTitle(s.title, e, look) != null
                        if (named) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            shownNumber(e)?.let { n -> Txt(if (e.season != null && e.season > 0) "S${e.season} E$n" else "E$n", LocalType.current.small.copy(color = if (i == index) Ink.pandan else Ink.mute), Modifier.weight(1f, fill = false)) }
                            score?.let { EpisodeScoreTag(it) }
                            episodeKind(s.title, e)?.let { EpisodeKindPill(it) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Txt(lookName(s.title, e, look), LocalType.current.label.copy(color = if (i == index) Ink.pandan else Ink.ivory), Modifier.weight(1f, fill = false), maxLines = 2)
                            if (!named) { score?.let { EpisodeScoreTag(it) }; episodeKind(s.title, e)?.let { EpisodeKindPill(it) } }
                        }
                        EpisodeLines(if (ahead) store.outLine(s.title, e, look) else null, store.episodePlot(s.title, e), hidden, 2)
                    }
                    if (i == index) Icon(Icons.check, 18.dp, Ink.pandan)
                } }
            }
        } } }
    }
}

/**
 * A tab's list: its lines one after another in cards, as Settings has them; what isn't a line between them parts the cards. With
 * [shrink], what plays now is its first thing and stays as a bar over it ([NowBar]; [barOnly]: the bar alone, always): what scrolls goes
 * under the bar, and a remote's focus stops clear of it.
 */
@Composable
internal fun Rows(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), shrink: NowShrink? = null, barOnly: Boolean = false, content: LazyListScope.() -> Unit) =
    Box(modifier) { Margins(if (shrink == null) 16.dp else nowTop + nowBar + 16.dp, 40.dp) { Whole(shrink) {
        // Where its cards let through what is behind them, the lines end at the bar's foot; else under its middle, for its round corners.
        val edge = if (Ink.raised.alpha < 1f) nowTop + nowBar else nowTop + nowBar / 2
        LazyColumn(
            Modifier.fillMaxSize().scrollBar(state).then(if (shrink == null) Modifier else Modifier
                .onFocusChanged { if (!it.hasFocus) shrink.walked = false }.onPreviewKeyEvent { shrink.walked = true; false }
                .pointerInput(shrink) { awaitPointerEventScope { while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); shrink.walked = false } } }
                .drawWithContent {
                if (barOnly || shrink.isBar(this)) clipRect(top = edge.toPx()) { this@drawWithContent.drawContent() } else drawContent()
            }),
            state, contentPadding = PaddingValues(16.dp, if (barOnly && shrink != null) nowTop + nowBar + 8.dp else nowTop, 16.dp, 28.dp),
        ) { grouped { content() } }
    } } }

/** The room above what plays now, and how high it is as a bar. */
private val nowTop = 12.dp
private val nowBar = 46.dp

/** What plays now over [list], its first thing: whole at the list's top, closing to a bar as it scrolls, and open again back there. */
@Stable
internal class NowShrink(val list: LazyListState) {
    /** Its height whole, in pixels. */
    var full by mutableIntStateOf(0)
    /** The focus is in it (All details): it is shown whole. */
    var focused by mutableStateOf(false)
    /** A remote or keyboard goes along the list, by what was last used on it: a key, or a finger or mouse. */
    var walked = false
    /** Whether the list has left its top at all. */
    val begun by derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 }
    /** How far it has to go from whole to a bar. */
    fun way(d: Density) = (full - with(d) { nowBar.toPx() }).coerceAtLeast(1f)
    /** How far it has gone, in pixels: never past the bar. */
    fun gone(d: Density) = if (list.firstVisibleItemIndex > 0) way(d) else list.firstVisibleItemScrollOffset.toFloat().coerceAtMost(way(d))
    fun isBar(d: Density) = gone(d) >= way(d)
    /** Not read out by a screen reader where it isn't the one shown: the whole one ([whole]) once closed, the bar until then. */
    @Composable
    fun unread(whole: Boolean): Modifier {
        val d = androidx.compose.ui.platform.LocalDensity.current; val bar by remember(this, d) { derivedStateOf { isBar(d) } }
        return if (bar == whole) Modifier.clearAndSetSemantics { } else Modifier
    }
    /** Its words, from the whole one's (0) to the bar's (1), once more than half closed: by themselves, so that a list too short to close it has one or the other. */
    @Composable
    fun words(): State<Float> {
        val d = androidx.compose.ui.platform.LocalDensity.current; val still = LocalStore.current.light
        val bar by remember(this, d) { derivedStateOf { gone(d) > way(d) * .6f } }
        return androidx.compose.animation.core.animateFloatAsState(if (bar) 1f else 0f, if (still) androidx.compose.animation.core.snap() else tween(140))
    }
}

/** With the focus in what plays now, the list goes to its very top, where it is whole, not only as far as All details needs. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Whole(shrink: NowShrink?, content: @Composable () -> Unit) {
    if (shrink == null) { content(); return }
    val usual = LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(usual, shrink) { object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
            if (shrink.focused && shrink.list.firstVisibleItemIndex == 0) -shrink.list.firstVisibleItemScrollOffset.toFloat() else usual.calculateScrollDistance(offset, size, containerSize)
    } }, content = content)
}

/** A line of a card. */
internal fun LazyListScope.line(key: Any? = null, content: @Composable LazyItemScope.() -> Unit) = item(key, SettingRow, content)
/** Lines of a card, one for each of [all]. */
internal fun <T> LazyListScope.lines(all: List<T>, key: (T) -> Any, content: @Composable LazyItemScope.(T) -> Unit) = items(all.size, { key(all[it]) }, { SettingRow }) { content(all[it]) }
internal fun LazyListScope.note(text: String) = item { Txt(text, LocalType.current.body, Modifier.seenWhileTyping(text).padding(horizontal = 4.dp, vertical = 6.dp), 3) }

/**
 * Subtitles in languages the person doesn't read ([foreign]): one line saying how many, which shows them under it (a video may bring
 * thirty). One that is on shows all the same, and a single one isn't worth folding.
 */
internal fun <T> LazyListScope.folding(all: List<T>, on: (T) -> Boolean, open: Boolean, onOpen: () -> Unit, show: LazyListScope.(List<T>) -> Unit) {
    if (all.size < 2) { show(all); return }
    val out = if (open) emptyList() else all.filter(on)
    show(out)
    line("other languages") { Pick(tr("Other languages"), false, trail = {
        Txt("${all.size - out.size}", LocalType.current.small.copy(color = Ink.mute)); Icon(Icons.down, 16.dp, Ink.mute, Modifier.rotate(if (open) 180f else 0f))
    }, onClick = onOpen) }
    if (open) show(all)
}

/** A line's picture on a tile of its colour. */
private fun tile(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color): @Composable () -> Unit = { HueTile(icon, hue, 30.dp) }
private val hues = listOf(Hue.green, Hue.violet, Hue.blue, Hue.amber, Hue.teal, Hue.pink)

/** Which of several is chosen: a ring, filled in the accent for the one that is. */
@Composable
internal fun ChoiceDot(on: Boolean) = Box(Modifier.size(20.dp).border(if (on) 6.dp else 2.dp, if (on) Ink.pandan else Ink.mute.copy(alpha = .55f), CircleShape))

/** A source's first letter on a tile of its colour. */
@Composable
private fun Letter(name: String, hue: Color) = Box(Modifier.size(30.dp).background(hue.copy(alpha = if (Ink.light) .14f else .2f), RoundedCornerShape(10.dp)), Alignment.Center) {
    Txt(name.trim().take(1).uppercase(), LocalType.current.label.copy(color = hue, fontWeight = FontWeight.Bold))
}

/** A stream's quality, outlined; in the accent for the one playing. */
@Composable
private fun QualityTag(text: String, lit: Boolean) = Box(Modifier.border(1.5.dp, if (lit) Ink.pandan else Ink.mute.copy(alpha = .6f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
    Txt(text, LocalType.current.small.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (lit) Ink.pandan else Ink.ivory))
}

/** What came of a stream tried: it didn't play ([down], in red), or was slow to. */
@Composable
private fun StreamStatus(status: String, down: Boolean) = Txt(status, settingNote(LocalType.current).copy(color = if (down) Ink.chili else Ink.mute, fontWeight = FontWeight.SemiBold), Modifier.padding(top = 2.dp), 1)

/**
 * One stream in the player's Sources, as the list of streams before it plays has it: its name (whole, every line of it, where
 * the person chose names as given), what else it says, its badges, and its size and quality at its end. [status]: it didn't play,
 * or was slow to.
 */
@Composable
private fun StreamPick(s: Stream, on: Boolean, status: String?, /** It didn't play: [status] in red. */ down: Boolean, onHold: (() -> Unit)? = null, /** Buttons at its end. */ quick: List<RowAction> = emptyList(), onClick: () -> Unit) {
    val type = LocalType.current
    val whole = LocalStore.current.prefs.wholeStreamNames
    val f = remember(s.name, s.quality) { streamFace(s.name).let { if (it.height <= 0 && s.quality > 0) it.copy(height = s.quality) else it } }
    val facts = remember(f) { factsOf(f) }
    // Its quality is at its end, as before: not again among the badges.
    val badges = remember(f) { badgesOf(f).filter { it.kind != BadgeKind.Quality } }
    // Its buttons, Right from the row; Left from the first comes back.
    val self = remember { FocusRequester() }; val into = remember { FocusRequester() }
    // Its group's corners (square under its source's line), as an episode's line has them.
    val end = LocalEnd.current
    val lines = if (whole && f.given.isNotEmpty()) remember(f, s.lines) { givenLines(f.copy(lines = s.lines)) } else emptyList()
    // As given, in several lines: they have the row's whole width, its size and buttons under them.
    val below = lines.size > 1
    Column(Modifier.fillMaxWidth().then(if (quick.isEmpty()) Modifier else Modifier.focusRequester(self).onPreviewKeyEvent { k ->
        k.type == KeyEventType.KeyDown && k.key == Key.DirectionRight && runCatching { into.requestFocus(); true }.getOrDefault(false)
    }).pressable(14.dp, inside = end?.ring, onLong = onHold, onClick = onClick).background(if (on) Ink.line else Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(start = 20.dp, end = 14.dp, top = 12.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), if (lines.isEmpty()) Alignment.CenterVertically else Alignment.Top) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                if (lines.isNotEmpty()) Txt(lines[0], settingName(type).copy(fontSize = 14.sp, fontWeight = if (below) FontWeight.Bold else FontWeight.Medium, lineHeight = 19.sp), maxLines = 12)
                else {
                    Txt(f.head, settingName(type).copy(fontWeight = FontWeight.SemiBold, lineHeight = 19.sp), maxLines = 4)
                    if (facts.isNotEmpty()) Txt(facts.joinToString("  ·  "), settingNote(type), maxLines = 8)
                    StreamBadges(badges, Modifier.padding(top = 4.dp), named = false)
                }
                if (status != null && !below) StreamStatus(status, down)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    f.quality?.let { QualityTag(it, on) }
                    if (on) Icon(Icons.check, 16.dp, Ink.pandan)
                }
                if (!below) {
                    if (f.size != null) Txt(f.size, type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold))
                    if (quick.isNotEmpty()) RowActions(quick, into, self)
                }
            }
        }
        if (below) {
            GivenLines(lines.drop(1), Modifier.padding(top = 2.dp))
            if (status != null) StreamStatus(status, down)
            if (f.size != null || quick.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (f.size != null) Txt(f.size, type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold))
                Spacer(Modifier.weight(1f))
                if (quick.isNotEmpty()) RowActions(quick, into, self)
            }
        }
    }
}

/** What the player says of what it plays, asked each second while [on]; null where it says nothing (a TV cast to). */
@Composable
private fun nowFacts(player: Player, on: Boolean): State<Facts?> =
    produceState<Facts?>(null, player, on) { if (!on) value = null else while (true) { value = runCatching { player.facts() }.getOrNull(); kotlinx.coroutines.delay(1000) } }

/** Its quality, by the picture's own size. */
private fun Facts.quality(): String? { val w = width; val h = height
    return if (w <= 0 || h <= 0) null else when { w >= 3800 || h >= 2100 -> "4K"; w >= 2500 || h >= 1400 -> "1440p"; w >= 1900 || h >= 1000 -> "1080p"; w >= 1260 || h >= 700 -> "720p"; else -> "${h}p" } }
private fun Facts.size() = if (width > 0 && height > 0) "$width×$height" else null
private fun Facts.rate() = bitrate.takeIf { it > 0 }?.let { b -> if (b >= 1_000_000) tr("{1} Mbps", ((b / 100_000) / 10.0).toString()) else tr("{1} kbps", b / 1000) }

/** The ground of what plays now, from [top] of it down: the same whole and as a bar, so that one becomes the other unseen. */
@Composable
private fun Modifier.nowGround(top: DrawScope.() -> Float = { 0f }): Modifier {
    val ground = Ink.raised; val edge = Ink.ivory.copy(alpha = .07f)
    val light = Brush.linearGradient(listOf(Ink.pandan.copy(alpha = if (Ink.light) .12f else .16f), Color.Transparent), end = Offset(700f, 500f))
    return drawWithContent {
        val from = top(); val r = CornerRadius(18.dp.toPx()); val line = 1.dp.toPx(); val area = Size(size.width, size.height - from)
        translate(top = from) { drawRoundRect(ground, size = area, cornerRadius = r); drawRoundRect(light, size = area, cornerRadius = r) }
        drawContent()
        translate(top = from) { drawRoundRect(edge, Offset(line / 2, line / 2), Size(area.width - line, area.height - line), r, style = Stroke(line)) }
    }
}

/**
 * What plays now as a bar at the top of Sources once its list has scrolled (the owner's drawing board, sources-now-compact), over where
 * the whole of it closed to: its quality, where it comes from and the episode, its bitrate (else the picture's size), the dot. Pressed, the
 * list goes to its top, where it is whole; [alone], where there is no room for the whole, it is always there and opens Stream info.
 * Never a stop for a remote: going up opens it.
 */
@Composable
private fun NowBar(facts: State<Facts?>, shrink: NowShrink, alone: Boolean, source: String?, about: String, onAll: () -> Unit) {
    val still = LocalStore.current.light; val scope = rememberCoroutineScope(); val list = shrink.list
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Left half closed, it goes on to the nearer end: whole, or a bar. With a remote only ever on to the bar, as the line in focus would go out of sight.
    if (!alone) LaunchedEffect(shrink, still) {
        val apart = this
        snapshotFlow { list.isScrollInProgress }.collectLatest { moving ->
            if (moving) return@collectLatest
            kotlinx.coroutines.delay(120)
            val gone = shrink.gone(density); val way = shrink.way(density)
            if (gone <= 0f || gone >= way || shrink.walked && shrink.focused) return@collectLatest
            val by = if (shrink.walked || gone > way / 2 && list.canScrollForward) way - gone else -gone
            if (by > 0 && !list.canScrollForward) return@collectLatest
            // Apart from what waits here on the list to be still, which its own moving would stop.
            apart.launch { if (still) list.scrollBy(by) else list.animateScrollBy(by, tween(180)) }
        }
    }
    val words = shrink.words()
    if (!alone && !shrink.begun) return
    val f = facts.value ?: return
    val type = LocalType.current; val accent = Ink.pandan
    Row((if (alone) Modifier else shrink.unread(false)).padding(start = 16.dp, end = 16.dp, top = nowTop).fillMaxWidth().height(nowBar)
        .graphicsLayer { alpha = if (alone || shrink.isBar(this)) 1f else words.value }
        // Its ground only once closed: until then it is the whole one's, beneath.
        .then(if (alone || remember(shrink, density) { derivedStateOf { shrink.isBar(density) } }.value) Modifier.nowGround() else Modifier)
        .focusProperties { canFocus = false }
        .clickable(null, null) { if (alone) onAll() else scope.launch { if (still) list.scrollToItem(0) else list.animateScrollToItem(0) } }
        .padding(horizontal = 12.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
        f.quality()?.let { Txt(it, type.label.copy(fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = accent), Modifier.background(accent.copy(alpha = .16f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) }
        Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Txt(source ?: tr("Playing now"), type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), Modifier.weight(1f, fill = false))
            Txt("·", settingNote(type)); Txt(about, settingNote(type), Modifier.weight(1f, fill = false))
        }
        (f.rate() ?: f.size())?.let { Txt(it, settingNote(type)) }
        Breathing(Hue.green)
    }
}

/**
 * What plays now, at the top of Sources (issue 31), as a card: its quality (by the picture's own size) big in the accent, where it
 * comes from and [about] (the episode), a dot that breathes; the picture in four numbers on a darker band; the sound in chips, its
 * language's flag first; All details along its foot, to Stream info ([onAll]), the one stop for a remote. It stays where it is as the
 * list scrolls, its foot coming up, until it is as high as its bar ([NowBar]), which then stands for it.
 */
@Composable
private fun NowPlaying(f: Facts, player: Player, shrink: NowShrink, source: String?, about: String?, onAll: () -> Unit) {
    val type = LocalType.current; val words = shrink.words()
    val accent = Ink.pandan
    val picture = listOfNotNull(
        f.size()?.let { tr("Picture") to it },
        f.fps.takeIf { it > 0 }?.let { tr("Frame rate") to ((it * 1000).toInt() / 1000.0).toString().removeSuffix(".0") },
        f.rate()?.let { tr("Bitrate") to it },
        listOfNotNull(f.hdr, f.codec?.takeIf { it != "Dolby Vision" }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { tr("Video") to it },
    )
    val lang = languageNamed(player.audioTracks.firstOrNull { it.on }?.lang)
    val sound = listOfNotNull(
        f.audioCodec?.takeIf { it.isNotBlank() },
        when (f.channels) { 0 -> null; 1 -> tr("Mono"); 2 -> tr("Stereo"); 6 -> "5.1"; 8 -> "7.1"; else -> f.channels.toString() },
        f.sampleRate.takeIf { it > 0 }?.let { tr("{1} kHz", (it / 100 / 10.0).toString().removeSuffix(".0")) },
    )
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).onSizeChanged { shrink.full = it.height }
        .graphicsLayer { alpha = if (shrink.isBar(this)) 0f else 1f }.nowGround { shrink.gone(this) }) {
        // Its head and numbers stay where they are, its foot coming up over them with the list.
        Column(shrink.unread(true).graphicsLayer { translationY = shrink.gone(this) }.drawWithContent { clipRect(bottom = size.height - shrink.gone(this)) { this@drawWithContent.drawContent() } }.padding(start = 16.dp, end = 16.dp, top = 16.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.graphicsLayer { alpha = 1f - words.value }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                f.quality()?.let { Txt(it, type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = accent), Modifier.background(accent.copy(alpha = .16f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 1) }
                Column(Modifier.weight(1f)) {
                    Txt(source ?: tr("Playing now"), type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    Txt(about ?: tr("Playing now"), settingNote(type), maxLines = 1)
                }
                Breathing(Hue.green)
            }
            // The picture: four numbers on a darker band, a hairline between them.
            if (picture.isEmpty()) Txt(tr("Starting…"), settingNote(type), maxLines = 1)
            else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = if (Ink.light) .05f else .22f))) {
                picture.forEachIndexed { i, (name, value) ->
                    if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.ivory.copy(alpha = .06f)))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 9.dp)) {
                        Txt(name.uppercase(), type.small.copy(fontSize = 10.sp, letterSpacing = .5.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
                        Txt(value, type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), Modifier.padding(top = 2.dp), maxLines = 1)
                    }
                }
            }
            // The sound: quiet chips, its language's flag first.
            if (lang != null || sound.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                val chip = Modifier.background(Ink.ivory.copy(alpha = .06f), RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 5.dp)
                lang?.let { l -> Row(chip, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Flag(l, 14.dp); Txt(tr(l), type.small.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink.ivory), maxLines = 1) } }
                sound.forEach { Txt(it, type.small.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink.ivory), chip, maxLines = 1) }
            }
        }
        // All details along its foot.
        Column(Modifier.graphicsLayer { alpha = 1f - words.value }.padding(top = 12.dp)) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.ivory.copy(alpha = .06f)))
            Row(Modifier.fillMaxWidth().onFocusChanged { shrink.focused = it.hasFocus }.pressable(0.dp, inside = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp), onClick = onAll).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Txt(tr("All details"), type.small.copy(fontSize = 12.5.sp, color = accent, fontWeight = FontWeight.SemiBold), Modifier.weight(1f), maxLines = 1)
                Icon(Icons.forward, 12.dp, accent)
            }
        }
    }
}

/** A dot that breathes, slowly: something going on now (still where graphics are light). */
@Composable
private fun Breathing(hue: Color) {
    val still = LocalStore.current.light
    val glow = if (still) 1f else androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(.35f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1400), androidx.compose.animation.core.RepeatMode.Reverse)).value
    Box(Modifier.size(18.dp), Alignment.Center) {
        Box(Modifier.size(16.dp).background(hue.copy(alpha = .18f * glow), CircleShape))
        Box(Modifier.size(8.dp).background(hue, CircleShape))
    }
}

/** A word in a pill of its colour ("Didn't play", in red). */
@Composable
private fun Tag(text: String, hue: Color) = Txt(text, LocalType.current.small.copy(color = hue, fontWeight = FontWeight.SemiBold), Modifier.widthIn(max = 150.dp).background(hue.copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp))

/** The way back from a page within a tab: a round arrow and where it goes, under the tabs. */
@Composable
internal fun BackLine(text: String, first: FocusRequester, onBack: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).focusRequester(first).pressable(20.dp, onClick = onBack).padding(end = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).background(Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.back, 16.dp, Ink.ivory) }
        Txt(text, type.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold))
    }
}

/** Sub or Dub, side by side across the panel, the one playing lit; each its own stop for a remote. */
@Composable
private fun SubOrDub(labels: List<String>, at: Int, pick: (Int) -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp).background(Ink.raised, RoundedCornerShape(14.dp)).padding(4.dp).focusGroup(), Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == at
            Box(Modifier.weight(1f).pressable(10.dp) { pick(i) }.background(if (on) Ink.ivory else Color.Transparent, RoundedCornerShape(10.dp)).padding(vertical = 9.dp), Alignment.Center) {
                Txt(l, type.small.copy(color = if (on) Ink.base else Ink.mute, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium))
            }
        }
    }
}

/**
 * A few choices side by side ([Segments]) where each says itself in the room it has; where they don't fit (a long language), the dial
 * that steps through them. [short] is how each is named side by side, [long] in the dial.
 */
@Composable
private fun <T> Few(name: String, all: List<T>, now: T, short: (T) -> String, long: (T) -> String = short, lead: (@Composable () -> Unit)? = null, set: (T) -> Unit) {
    val type = LocalType.current; val measurer = rememberTextMeasurer()
    val labels = all.map(short)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        // Under its name, as wide as the line less its margins: each choice's share, less its own.
        val room = (maxWidth - 28.dp - 8.dp - 2.dp * (all.size - 1)) / all.size - 20.dp
        val style = type.small.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        val fits = labels.all { l -> with(density) { measurer.measure(l, style, maxLines = 1).size.width.toDp() } <= room }
        if (fits) Segments(name, null, all, now, labels, Modifier, set, lead) else Dial(name, all, now, long, lead = lead, set = set)
    }
}

/** Colours to choose, as colours: left and right on a remote go through them, a touch takes one. */
/**
 * A subtitle colour, as colours: its hues in a row, then the chosen one's shades from dark to light (Fallingsky, Discord).
 * Two stops for a remote, each Left and Right along its row (OK the next); a tap picks any of them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColourLine(name: String, rgb: Int, set: (Int) -> Unit) {
    val type = LocalType.current; val end = LocalEnd.current
    // Black and white are every hue's: the hue stays the one it was taken from, so its row of shades stays there to go back along.
    var was by remember { mutableStateOf<SubHue?>(null) }
    val (hue, shade) = SubHue.of(rgb, was)
    SideEffect { was = hue }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val pick by rememberUpdatedState(set)
    @Composable
    fun row(all: List<Int>, at: Int, gap: androidx.compose.ui.unit.Dp) {
        val here by rememberUpdatedState(at); val list by rememberUpdatedState(all)
        // On one line where they can be: smaller on a phone (eleven shades, twelve hues), never less than a finger can take.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        val size = ((maxWidth - 16.dp - gap * (all.size - 1)) / all.size).coerceIn(20.dp, 28.dp)
        FlowRow(Modifier.padding(top = 8.dp).onPreviewKeyEvent { e ->
            if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) false
            else { if (e.type == KeyEventType.KeyDown) { val by = if ((e.key == Key.DirectionLeft) != rtl) -1 else 1; val to = (here + by).coerceIn(0, list.lastIndex); if (to != here) pick(list[to]) }; true }
        }.pressable(12.dp) { pick(list[(here + 1) % list.size]) }.padding(4.dp), Arrangement.spacedBy(gap), Arrangement.spacedBy(8.dp)) {
            all.forEachIndexed { i, c ->
                val on = i == at
                Box(Modifier.size(size).then(if (on) Modifier.border(2.dp, Ink.pandan, CircleShape) else Modifier).padding(if (on) 4.dp else 2.dp)
                    .background(Color(solidOf(c, 100)), CircleShape).border(1.dp, Ink.ivory.copy(alpha = .25f), CircleShape).clip(CircleShape).pointerInput(c) { detectTapGestures { pick(c) } })
            }
        }
        }
    }
    Column((if (end != null) Modifier.foundHere(name) else Modifier).fillMaxWidth().background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(start = 12.dp, end = 10.dp, top = 12.dp, bottom = 10.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(name, settingName(type), Modifier.weight(1f), 2)
            Txt(hue.label(rgb), type.small.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal))
        }
        // A hue keeps the shade it was at (how light), so stepping along the hues stays as light.
        row(SubHue.entries.map { it.shades[if (it == hue) shade else shade.coerceIn(1, it.shades.lastIndex - 1)] }, hue.ordinal, 4.dp)
        row(hue.shades, shade, 5.dp)
    }
}

@Composable
fun Pick(text: String, on: Boolean, value: String? = null, note: String? = null, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, /** Where it opens nothing (a line that only says what is so): no arrow after its value. */ opens: Boolean = true, /** Lines its note may take; else 2 in a wide window, 3 otherwise. */ noteLines: Int? = null, /** A picture before its name: a service's mark. */ lead: (@Composable () -> Unit)? = null, /** Drawn at its end in place of its value or tick (the player's quality tags and pills). */ trail: (@Composable () -> Unit)? = null, /** On or off is a switch; not where it opens its choices, Off one of them. */ turns: Boolean = true, onClick: () -> Unit) {
    val type = LocalType.current
    // In a group of settings: its place there gives its corners, and on or off is a switch, where a touch turns it rather than opens a page.
    val end = LocalEnd.current
    val toggle = turns && end != null && icon == null && (value == tr("On") || value == tr("Off"))
    // In a page of Settings: brought to and lit where Settings' search found it.
    Row((if (end != null) modifier.foundHere(text) else modifier).fillMaxWidth().pressable(14.dp, inside = end?.ring, onClick = onClick).background(if (on && value == null) Ink.line else Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(horizontal = if (end != null) 16.dp else 14.dp, vertical = if (note != null) 12.dp else 15.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        lead?.invoke()
        Column(Modifier.weight(1f)) { Txt(text, settingName(type), maxLines = 2); if (note != null) Txt(note, settingNote(type), Modifier.padding(top = 3.dp), noteLines ?: if (LocalWide.current) 2 else 3) }
        if (trail != null) trail()
        else if (toggle) Toggle(value == tr("On"))
        // In Settings, a state that is on (signed in, a key of its own) is a pill in the accent; what a line is set to, quiet words and the way on.
        else if (value != null && end != null && on) ValuePill(value, true)
        // Beside a picture, less room for it: the name comes first.
        else if (value != null && end != null) Txt(value, type.small.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal), Modifier.widthIn(max = if (lead != null) 120.dp else 200.dp), 1)
        else if (value != null) Txt(value, type.small.copy(color = if (on) Ink.pandan else Ink.mute))
        else if (on) Icon(Icons.check, 16.dp, Ink.pandan)
        if (icon != null) Icon(icon, 18.dp, Ink.mute)
        else if (end != null && !toggle && value != null && opens) Icon(Icons.forward, 15.dp, Ink.mute)
    }
}

/** A setting's name and the words under it. */
internal fun settingName(type: Type) = type.label.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp)
internal fun settingNote(type: Type) = type.small.copy(fontWeight = FontWeight.Normal, lineHeight = 16.sp)

/** One line for a thing with steps: left and right change it on a remote, its arrows on a touch screen. */
@Composable
fun Dial(name: String, value: String, note: String? = null, modifier: Modifier = Modifier, /** A picture before its name ([HueTile]). */ lead: (@Composable () -> Unit)? = null, less: () -> Unit, /** Where it is between its ends (0 to 1), drawn as a track under it that a finger or mouse drags; null: none. */ at: Float? = null, /** Set from the track: where it was dragged or tapped, 0 to 1. */ slide: ((Float) -> Unit)? = null,
    /** Back to where it began ([resetName], as a speed's Normal), a tap away while it is elsewhere; OK on a remote does it too. Null: it is there. */ reset: (() -> Unit)? = null, resetName: String = "",
    /** Its value can be typed too, a tap on it or OK away, or a digit on a keyboard ([DialTyping]). */ typed: DialTyping? = null, more: () -> Unit) {
    val type = LocalType.current; val me = remember { FocusRequester() }
    var typing by remember { mutableStateOf<TextFieldState?>(null) }; val now by rememberUpdatedState(typed)
    var refocus by remember { mutableIntStateOf(0) }; LaunchedEffect(refocus) { if (refocus > 0) me.take() }
    fun type(first: Char? = null) { val was = now ?: return; if (typing == null) typing = first?.let { TextFieldState(it.toString()) } ?: TextFieldState(was.text, TextRange(0, was.text.length)) }
    val back by rememberUpdatedState(less); val on by rememberUpdatedState(more); val home by rememberUpdatedState(reset)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Column(
        (if (LocalEnd.current != null) modifier.foundHere(name) else modifier).fillMaxWidth().onPreviewKeyEvent { e ->
            if (typing != null || e.key != Key.DirectionLeft && e.key != Key.DirectionRight) false
            else { if (e.type == KeyEventType.KeyDown) { if ((e.key == Key.DirectionLeft) != (rtl)) back() else on() }; true }
        }.then(if (typed == null) Modifier else Modifier.focusRequester(me).onKeyEvent { e ->
            // A digit (or a sign) on a keyboard, with the focus on it: typed at once.
            val c = e.utf16CodePoint.toChar()
            if (typing != null || e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isMetaPressed || e.isAltPressed || !(c.isDigit() || c == '-' || c == '+')) false else { type(c); true }
        }).pressable(14.dp, inside = LocalEnd.current?.ring) { if (typed != null) type() else home?.invoke() ?: on() }.background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(14.dp)).padding(start = if (LocalEnd.current != null) 16.dp else 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) { Row(verticalAlignment = Alignment.CenterVertically) {
        if (lead != null) { lead(); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) { Txt(name, settingName(type)); if (note != null) Txt(note, settingNote(type), Modifier.padding(top = 3.dp), 2) }
        if (reset != null) Box(Modifier.padding(end = 8.dp).height(34.dp).clip(RoundedCornerShape(10.dp)).background(Ink.pandan.copy(alpha = .18f)).pointerInput(Unit) { detectTapGestures { home?.invoke() } }.padding(horizontal = 10.dp), Alignment.Center) {
            Txt(resetName, type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        // A stepper: less, the value, more, in one outlined piece.
        Row(Modifier.padding(end = 10.dp).border(1.dp, Ink.line, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp)), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp, 34.dp).pointerInput(Unit) { detectTapGestures { typing?.sign(true) ?: back() } }, Alignment.Center) { Txt("−", type.label.copy(fontSize = 17.sp)) }
            Box(Modifier.height(34.dp).background(Ink.lineAt(.55f)).widthIn(min = 54.dp, max = 130.dp).then(if (typed == null) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { type() } }).padding(horizontal = 8.dp), Alignment.Center) { val t = typing; if (t != null) DialField(t) { keep, again -> typing = null; if (keep) now?.set?.invoke(t.text.toString()); if (again) refocus++ } else Txt(value, type.small.copy(color = Ink.ivory, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold), maxLines = 1) }
            Box(Modifier.size(36.dp, 34.dp).pointerInput(Unit) { detectTapGestures { typing?.sign(false) ?: on() } }, Alignment.Center) { Txt("+", type.label.copy(fontSize = 17.sp)) }
        }
        }
        if (at != null && slide != null) DialTrack(at, rtl, Modifier.padding(end = 10.dp, bottom = 2.dp), set = slide)
    }
}

/** A dial whose value is typed: [text] is what it stands at, there to be written over; [set] is given what was typed. */
class DialTyping(val text: String, val set: (String) -> Unit)
/** A subtitle's timing, typed in seconds: what isn't a number leaves it as it was. */
private fun delayTyping(ms: Long, set: (Long) -> Unit) = DialTyping(delayText(ms)) { t -> delayTyped(t)?.let { if (it != ms) set(it) } }
/** [ms] in seconds, as it is typed: "-17.1". */
fun delayText(ms: Long) = (if (ms < 0) "-" else "") + "${kotlin.math.abs(ms) / 1000}.${kotlin.math.abs(ms) % 1000 / 100}"
/** Seconds as typed ("-17.1", "+2", "1,5", in any script's digits) in milliseconds, to a tenth as the buttons go; null where it is no number. */
fun delayTyped(text: String): Long? {
    val t = text.trim().removeSuffix("s").trim().map { c -> c.digitToIntOrNull()?.let { '0' + it } ?: when (c) { ',', '٫' -> '.'; '−', '–' -> '-'; else -> c } }.joinToString("")
    return if (!delaySeconds.matches(t)) null else (t.toDouble() * 10).roundToLong() * 100
}
private val delaySeconds = Regex("[+-]?([0-9]{1,6}([.][0-9]*)?|[.][0-9]+)")
/** The sign of what is typed, by the dial's own − and +: a phone's keyboard for numbers has none. */
private fun TextFieldState.sign(minus: Boolean) = edit { if (length > 0 && charAt(0) in "+-−") replace(0, 1, ""); if (minus) replace(0, 0, "-"); selection = TextRange(length) }

/** Where a dial's value is typed: Enter, or going elsewhere, sets it; Escape or Back leaves it. [done]: whether it is set, and whether the dial has the focus again. */
@Composable
private fun DialField(text: TextFieldState, done: (Boolean, Boolean) -> Unit) {
    val type = LocalType.current; val me = remember { FocusRequester() }; var had by remember { mutableStateOf(false) }; var over by remember { mutableStateOf(false) }
    val end by rememberUpdatedState(done)
    fun finish(keep: Boolean, again: Boolean) { if (!over) { over = true; end(keep, again) } }
    // Under a phone's keyboard, or held sideways: drawn along the top as any box typed in.
    val above = remember(text) { Typed(text) }
    DisposableEffect(above) { onDispose { if (TypingAbove.now === above) TypingAbove.now = null } }
    LocalStore.current.platform.BackHandler(true) { finish(false, true) }
    LaunchedEffect(text) { me.requestFocus() }
    BasicTextField(text, Modifier.width(64.dp).focusRequester(me).onGloballyPositioned { above.bottom = it.boundsInWindow().bottom }
        .onFocusChanged { if (it.isFocused) { had = true; TypingAbove.now = above } else if (had) finish(true, false) }
        .onPreviewKeyEvent { e ->
            when (e.key) {
                Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> { if (e.type == KeyEventType.KeyDown) finish(true, true); true }
                Key.Escape -> { if (e.type == KeyEventType.KeyDown) finish(false, true); true }
                else -> false
            }
        },
        inputTransformation = InputTransformation.maxLength(8), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Ink.pandan),
        textStyle = type.small.copy(color = Ink.ivory, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done), onKeyboardAction = { finish(true, true) })
}

/** A dial's track: filled in the accent as far as it is set, its knob dragged or the line tapped (from the right in a language read so). */
@Composable
internal fun DialTrack(at: Float, rtl: Boolean, modifier: Modifier, /** Let go of. */ done: () -> Unit = {}, set: (Float) -> Unit) {
    val to by rememberUpdatedState(set); val end by rememberUpdatedState(done)
    fun of(x: Float, w: Int) = ((if (rtl) w - x else x) / w).coerceIn(0f, 1f)
    Box(modifier.fillMaxWidth().height(30.dp)
        .pointerInput(rtl) { detectTapGestures { to(of(it.x, size.width)); end() } }
        .pointerInput(rtl) { detectHorizontalDragGestures(onDragEnd = { end() }, onDragCancel = { end() }) { c, _ -> c.consume(); to(of(c.position.x, size.width)) } }
        .drawBehind {
            val h = 4.dp.toPx(); val k = 8.dp.toPx(); val w = size.width - k * 2; val y = size.height / 2
            val x = k + w * (if (rtl) 1f - at.coerceIn(0f, 1f) else at.coerceIn(0f, 1f))
            drawRoundRect(Ink.line, Offset(k, y - h / 2), Size(w, h), CornerRadius(h / 2))
            if (rtl) drawRoundRect(Ink.pandan, Offset(x, y - h / 2), Size(k + w - x, h), CornerRadius(h / 2))
            else drawRoundRect(Ink.pandan, Offset(k, y - h / 2), Size(x - k, h), CornerRadius(h / 2))
            drawCircle(Ink.ivory, k, Offset(x, y))
        })
}

/** A dial over a few named things; it stops at either end. */
@Composable
fun <T> Dial(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, set: (T) -> Unit) {
    val at = all.indexOf(now).coerceAtLeast(0)
    Dial(name, label(now), note, modifier, lead, less = { if (at > 0) set(all[at - 1]) }) { if (at < all.lastIndex) set(all[at + 1]) }
}

@Composable
fun NumberDial(name: String, now: Int, range: IntRange, by: Int, label: (Int) -> String = { "$it%" }, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, /** A track under it, dragged to any number in its range ([by] still its arrows' step). */ track: Boolean = false, set: (Int) -> Unit) =
    Dial(name, label(now), null, modifier, lead,
        at = if (track) (now - range.first).toFloat() / (range.last - range.first).coerceAtLeast(1) else null,
        slide = if (track) { f -> set((range.first + f * (range.last - range.first) + .5f).toInt().coerceIn(range)) } else null,
        less = { set((now - by).coerceIn(range)) }) { set((now + by).coerceIn(range)) }

/** The player's open panel, where an arrow goes first when the focus is anywhere but in it: [take] puts it on the panel's tab (true) or, the focus already in it, does nothing (false). */
object PanelArrows { var take: (() -> Boolean)? = null }

/** The same for a drawer over the player or a page (the watch party's): put before its focus group, an arrow from anywhere else goes into it. */
@Composable
fun Modifier.takesArrows(): Modifier {
    val r = remember { FocusRequester() }; var holds by remember { mutableStateOf(false) }
    val modes = androidx.compose.ui.platform.LocalInputModeManager.current
    DisposableEffect(Unit) {
        val take = {
            if (holds) false
            else { if (modes.inputMode != androidx.compose.ui.input.InputMode.Keyboard) modes.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard); runCatching { r.requestFocus() }.getOrDefault(false) }
        }
        PanelArrows.take = take; onDispose { if (PanelArrows.take === take) PanelArrows.take = null }
    }
    return onFocusChanged { holds = it.hasFocus }.focusRequester(r)
}

/**
 * A downloaded episode's subtitles ([Screen.DownloadSubtitles]): those kept, each to take away; the others its source has, each to keep;
 * and more, found online or translated from one that is kept, kept with it to play offline.
 */
@Composable
fun DownloadSubtitlesScreen(s: Screen.DownloadSubtitles, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val d = store.downloads.all.firstOrNull { it.id == s.id }
    LaunchedEffect(d == null) { if (d == null) nav.pop() }
    if (d == null) return
    val scope = rememberCoroutineScope()
    val source = sourceName(store, d.title)
    // The source's own, asked for again; null while they are.
    var given by remember { mutableStateOf<List<Subtitle>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        given = try { inLanguageOrder(store.links(d.title, d.data).subtitles.distinctBy { it.url }.map { it.copy(lang = spokenIn(it.lang) ?: it.lang) }, store.prefs.subtitleLang) }
            catch (e: CancellationException) { throw e } catch (_: Throwable) { failed = true; emptyList() }
    }
    // Those being kept, by their address; translating, while it is.
    var keeping by remember { mutableStateOf(setOf<String>()) }
    var translating by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    store.platform.BackHandler(finding) { finding = false }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(finding) { if (!finding) first.take() }
    fun keep(x: Subtitle, from: String?, after: () -> Unit = {}) {
        if (x.url in keeping) return
        keeping = keeping + x.url
        scope.launch {
            try { if (store.downloads.addText(d, x, from)) { store.notice = tr("{1} is kept", tr(x.lang)); after() } else store.notice = tr("That one couldn't be fetched") }
            finally { keeping = keeping - x.url }
        }
    }
    // One of the person's own files: its language as its name says it ("Name.ar.srt"), else asked.
    fun load() {
        fun keepOwn(x: Subtitle, lang: String) { scope.launch { store.notice = if (store.downloads.addOwnText(d, x, lang)) tr("{1} is kept", tr(lang)) else tr("That file isn't subtitles this app can read") } }
        val asked = store.platform.pickSubtitle { x -> scope.launch {
            val said = x.lang.substringAfterLast('.', "").trim().lowercase().let { w -> languagesOf.entries.firstOrNull { (_, codes) -> w in codes }?.key }
            if (said != null) keepOwn(x, said)
            else { val all = (downloadLangs(store.prefs) + languagesOf.keys.sortedBy { tr(it) }).distinct(); nav.sheet = Sheet(tr("Which language is it in?"), null, all.map { l -> tr(l) to { keepOwn(x, l) } }) }
        } }
        if (!asked) store.notice = tr("This device has nothing to choose a file with")
    }
    fun translate(to: String) {
        if (translating) return
        val lang = languageNamed(to.substringBefore('-'))
        translating = true
        scope.launch {
            store.notice = tr("Translating subtitles…")
            var shown = 0
            val ok = try { store.downloads.translateText(d, lang, to) { f -> val n = (f * 100).toInt() / 5 * 5; if (n > shown && n < 100) { shown = n; store.notice = tr("Translating subtitles… {1}%", n) } } }
                catch (e: CancellationException) { throw e } catch (e: Throwable) { store.platform.note("translate: $e"); false } finally { translating = false }
            store.notice = if (ok) tr("Translated into {1}", translateLanguages[to] ?: to) else tr("The subtitles couldn't be translated")
        }
    }
    Box(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp), Alignment.TopCenter) { Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
        if (finding) FindOnline(d.title, d.episode, store.found(d.title), d.film, { finding = false }) { o -> keep(o, o.note?.substringBefore("  ·  ")) { finding = false } }
        else {
            val edge = if (wide) 36.dp else 20.dp
            PageName(tr("Subtitles"), nav, Modifier.padding(horizontal = edge))
            Txt(if (d.film) d.title.name else d.title.name + "  ·  " + d.label, type.small, Modifier.padding(start = edge, end = edge, top = 6.dp), 2)
            Rows(Modifier.weight(1f)) {
                // Those inside its video file, which come with it and can't be taken away.
                val within = d.inside.orEmpty()
                if (within.isNotEmpty()) {
                    heading(tr("In the video"))
                    lines(within, { "in $it" }) { l -> Pick(tr(l), false, note = tr("Inside the video file"), opens = false, lead = { LangCode(l) }, modifier = if (l == within.first()) Modifier.focusRequester(first) else Modifier) {} }
                }
                if (d.texts.isNotEmpty() || within.isEmpty()) heading(tr("On this device"))
                if (d.texts.isEmpty() && within.isEmpty()) note(if (hardSubbed(d.from)) tr("This stream's subtitles are in the picture itself.") else tr("None yet. Keep one below."))
                lines(d.texts, { it.path }) { t ->
                    val note = when {
                        t.of != null -> tr("Translated from {1}, with {2}", tr(t.of), t.by.orEmpty())
                        t.inside -> tr("Copied out of the video file, to translate from")
                        d.langs != null && t.lang !in d.langs -> t.from?.let { tr("From {1}, kept to translate from", it) }
                        else -> t.from?.let { tr("From {1}", it) }
                    }
                    Pick(tr(t.lang), false, note = note, icon = Icons.close, lead = { LangCode(t.lang) }, modifier = if (within.isEmpty() && t === d.texts.first()) Modifier.focusRequester(first) else Modifier) {
                        nav.sheet = Sheet(tr("Remove {1}?", tr(t.lang)), null, listOf(tr("Keep it") to {}, tr("Remove it") to { scope.launch { store.downloads.dropText(d, t) }; Unit }))
                    }
                }
                heading(tr("From {1}", source))
                val others = given?.filter { x -> d.texts.none { it.url == x.url } }
                when {
                    others == null -> item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Busy() } }
                    failed -> note(tr("{1} didn't answer. Try again in a moment.", source))
                    others.isEmpty() -> note(if (given!!.isEmpty()) tr("{1} gives none of its own.", source) else tr("All of them are kept."))
                    else -> lines(others, { it.url }) { x ->
                        Pick(tr(x.lang), false, note = x.kind?.uppercase(), icon = Icons.download, lead = { LangCode(x.lang) }, trail = if (x.url in keeping) { { Busy(Modifier.width(30.dp)) } } else null,
                            modifier = if (d.texts.isEmpty() && within.isEmpty() && x === others.first()) Modifier.focusRequester(first) else Modifier) { keep(x, source) }
                    }
                }
                heading(tr("Get more"))
                line { Pick(tr("Search subtitles online"), false, note = tr("OpenSubtitles, SubDL and your add-ons"), lead = tile(Icons.search, Hue.blue), modifier = if (d.texts.isEmpty() && within.isEmpty() && others.isNullOrEmpty()) Modifier.focusRequester(first) else Modifier) { finding = true } }
                line { Pick(tr("Load a file"), false, note = tr("Subtitles you have on this device"), lead = tile(Icons.folder, Hue.orange)) { load() } }
                val to = translateTarget(store.prefs); val toLang = languageNamed(to.substringBefore('-'))
                // Into the language chosen to translate into, where it isn't kept already.
                store.downloads.translatedFrom(d)?.takeIf { d.texts.none { saysLanguage(it.lang, toLang) } }?.let { from ->
                    line {
                        Pick(tr("Translate into {1}", if ('-' in to) translateLanguages[to] ?: to else tr(toLang)), false, note = if (translating) tr("Translating subtitles…") else tr("From {1}, with {2}", tr(from.lang), translatorName(store)), lead = tile(Icons.translate, Hue.blue)) {
                            nav.sheet = Sheet(tr("Translate these subtitles?"), if (ownAiOf(store.prefs, store.saved.keys)?.onDevice == true) tr("Their words are translated on this device; nothing is sent. It takes a few minutes.") else tr("Their words are sent to Google Translate, free and without an account; it takes a few seconds."),
                                listOf(tr("Translate into {1}", targetName(store.prefs)) to { translate(to) }, tr("Another language") to { chooseTarget(store, nav) { translate(translateTarget(store.prefs)) } }))
                        }
                    }
                }
            }
        }
    } }
}

/** A language's short code in an outline, before its name: in the accent, else in [hue] (amber for one to be looked for). */
@Composable
fun LangCode(lang: String, hue: Color = Ink.pandan) = Box(Modifier.widthIn(min = 34.dp).height(24.dp).border(1.5.dp, hue.copy(alpha = .8f), RoundedCornerShape(7.dp)).padding(horizontal = 5.dp), Alignment.Center) {
    Txt(languageCode(lang), LocalType.current.small.copy(color = hue, fontWeight = FontWeight.Bold))
}
