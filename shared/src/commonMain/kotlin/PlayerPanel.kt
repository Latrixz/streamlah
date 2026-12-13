package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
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

enum class Panel(val word: String) { Quality("Quality"), Sources("Sources"), Episodes("Episodes"), Subtitles("Subtitles"), Audio("Audio"), More("More"); val label get() = tr(word) }

/** Each tab's picture: the same as its button on the player's bar. */
private val Panel.icon get() = when (this) {
    Panel.Quality -> PlayerIcons.quality; Panel.Sources -> PlayerIcons.streams; Panel.Episodes -> PlayerIcons.episodes
    Panel.Subtitles -> PlayerIcons.captions; Panel.Audio -> PlayerIcons.audio; Panel.More -> PlayerIcons.more
}

/** Everything there is to choose while a video plays. */
class PanelActions(
    val onSubtitle: (Track?) -> Unit, val onOnline: (Subtitle) -> Unit, val onFile: () -> Unit, val onAudio: (Track) -> Unit, val onDelay: (Long) -> Unit,
    val onStream: (Int) -> Unit, val onSoftware: () -> Unit, val onEpisode: (Int) -> Unit, val onElsewhere: () -> Unit, val onFloat: () -> Unit, val onMore: () -> Unit,
    /** Times this person marked and sent were taken: they show and are offered here at once. */ val onSkipSent: (Skip) -> Unit = {},
    /** A quality, from whichever source has it; null: Auto. */ val onQuality: (QualityChoice?) -> Unit = {},
    /** The same episode in another dub (Sub, Dub), from where it is. */ val onDub: (Episode) -> Unit = {},
    /** Time by speech ([SpeechTiming]), and back to the delay before. */ val onTime: () -> Unit = {}, val onUndoTime: () -> Unit = {},
    /** The subtitle shown, translated into another language (asked first: its words go to Google). */ val onTranslate: () -> Unit = {},
    /** The name of the one inside the video translated as it plays, shown on in place of the one it is read from; null for none. */ val translatedInside: String? = null, /** Its first line not in yet. */ val translatingInside: Boolean = false,
    /** The picture made larger by hand, and made so here (a remote has no fingers). */ val zoom: () -> Zoom = { Zoom() }, val onZoom: (Zoom) -> Unit = {},
)

@Composable
fun PlayerPanel(
    tab: Panel, onTab: (Panel) -> Unit, s: Screen.Play, player: Player, looking: Boolean, more: Boolean, streams: Streams?, pick: Int, software: Boolean, delayMs: Long, match: Match?, film: Boolean,
    act: PanelActions, modifier: Modifier,
    /** Where each stream came from ([bySource]); the places of those that didn't play; the quality chosen in this player, if any; this episode in its other dubs. */
    sourceOf: (Stream) -> String = { s.title.source }, failed: Set<Int> = emptySet(), slow: Set<Int> = emptySet(), want: Int? = null, dubs: List<Episode> = emptyList(),
    /** What timing by speech has done. */ timing: TimingState = TimingState.Idle,
) {
    val store = LocalStore.current; val prefs = store.prefs
    // The source whose streams are shown under it: the one playing until another is opened.
    var openSource by remember { mutableStateOf<String?>(null) }
    val links = streams?.links.orEmpty()
    val groups = remember(links) { bySource(links, sourceOf) }
    val names = remember(groups) { groups.flatMap { g -> g.rows.map { it to g.name } }.toMap() }
    val qs = remember(links, player.heights, player.ratio) { qualities(links, player.heights.map { named(it, player.ratio) }) }
    val others by produceState(false) { value = store.platform.players().isNotEmpty() }
    val head = remember { FocusRequester() }
    val modes = androidx.compose.ui.platform.LocalInputModeManager.current
    var finding by remember { mutableStateOf(false) }
    // Back where it was left, with a start or end marked for this episode.
    var marking by remember { mutableStateOf(s.marked?.episode == s.episodes[s.index].data) }
    var info by remember { mutableStateOf(false) }
    store.platform.BackHandler(finding || marking || info) { finding = false; marking = false; info = false }
    val tabs = Panel.entries.filter { it != Panel.Episodes || s.episodes.size > 1 }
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
    Column(
        // Wide, it fills the window's right from its top to its bottom, as the owner asked, rounded on its left only.
        modifier.background(Ink.base, shape)
            .pointerInput(Unit) { detectTapGestures { } }.then(if (wide) Modifier.clearOfTop().padding(top = 20.dp) else Modifier.padding(top = 18.dp)).onFocusChanged { holds = it.hasFocus }.keepsFocus(),
    ) {
        Tabs(tabs, tab, head) { t -> finding = false; marking = false; info = false; onTab(t) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Panel.Subtitles -> if (finding) FindOnline(s, match, film, { finding = false }, act) else Subtitles(player, delayMs, timing, act) { finding = true }
                Panel.Audio -> Rows {
                    if (player.audioTracks.isEmpty()) note(tr("This stream has no separate sound tracks."))
                    lines(player.audioTracks, { it.id }) { t -> Pick(t.label, t.on, lead = { ChoiceDot(t.on) }, trail = {}) { act.onAudio(t) } }
                    heading(tr("For every video"))
                    line { NumberDial(tr("Volume"), prefs.volume, 100..200, 10, { if (it == 100) tr("Normal") else "$it%" }, lead = tile(Icons.sound, Hue.blue)) { v -> store.setPrefs { it.copy(volume = v) } } }
                    line { Pick(tr("Volume levelling"), prefs.boost, value = if (prefs.boost) tr("On") else tr("Off"), note = tr("Quiet speech louder, loud scenes softer"), lead = tile(Icons.pulse, Hue.amber)) { store.setPrefs { it.copy(boost = !it.boost) } } }
                }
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
                Panel.Sources -> Rows {
                    val playing = groups.firstOrNull { pick in it.rows }?.name
                    val open = openSource ?: playing
                    for ((k, g) in groups.withIndex()) {
                        val here = g.name == playing
                        val best = g.rows.maxOfOrNull { links[it].quality }?.let(::qualityStep)?.let(::heightName)
                        val down = !here && g.rows.all { it in failed }
                        // Each source a card of its own, its streams in it under it.
                        if (k > 0) item(key = "gap" + g.name) { Spacer(Modifier.height(0.dp)) }
                        line("s" + g.name) {
                            Pick(g.name, here, value = if (here) tr("Playing now") else null, note = listOfNotNull(counted(g.rows.size, "stream"), best?.let { tr("up to {1}", it) }).joinToString("  ·  "),
                                lead = { Letter(g.name, if (down) Hue.slate else hues[k % hues.size]) }, trail = if (down) ({ Tag(tr("Didn't play"), Ink.chili) }) else null) {
                                openSource = if (open == g.name) "" else g.name
                            }
                        }
                        if (open == g.name) lines(g.rows, { "r$it" }) { i ->
                            Pick(links[i].name, i == pick, note = if (i == pick) null else if (i in slow) tr("Slow to start") else if (i in failed) tr("Didn't play") else null, lead = { Spacer(Modifier.width(6.dp)) },
                                trail = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { heightName(links[i].quality)?.let { QualityTag(it, i == pick) }; if (i == pick) Icon(Icons.check, 16.dp, Ink.pandan) } }) { act.onStream(i) }
                        }
                    }
                    // Torrents it gave that can't play here: said, so that they aren't thought missing.
                    val off = store.leftOutOf(s.episodes[s.index].data)
                    if (off > 0) { item(key = "gap torrents") { Spacer(Modifier.height(0.dp)) }; line { Pick(tr("Torrents not shown ({1})", off), false, note = store.leftOutWhy(), opens = false, lead = tile(Icons.close, Hue.slate)) {} } }
                    if (looking) { item(key = "gap looking") { Spacer(Modifier.height(0.dp)) }; line { Pick(store.asking ?: tr("Looking in other sources"), false, lead = { Busy(Modifier.width(30.dp)) }) {} } }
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
                Panel.Episodes -> Episodes(s, act)
                Panel.More -> if (marking) MarkSkip(s, player, film, act) { marking = false } else if (info) StreamInfo(s, player, streams?.links?.getOrNull(pick), software) { info = false } else Rows {
                    // How it plays.
                    line { Few(tr("Speed"), (listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f) + player.speed).distinct().sorted(), player.speed, ::speedLabel, { v -> if (v == 1f) tr("Normal") else "${v.toString().removeSuffix(".0")}x" }, tile(Icons.speed, Hue.blue)) { store.chooseSpeed(player, it) } }
                    line { Few(tr("Picture"), Fit.entries, prefs.fit, { it.label }, lead = tile(Icons.fit, Hue.slate)) { f -> store.setPrefs { it.copy(fit = f) } } }
                    // Larger by steps, about the middle; two fingers or the wheel with Ctrl choose any size and move it about.
                    val zoomed = act.zoom()
                    line { Few(tr("Zoom"), (Zoom.steps + kotlin.math.round(zoomed.scale * 20) / 20f).distinct().sorted(), kotlin.math.round(zoomed.scale * 20) / 20f, { "${kotlin.math.round(it * 100).toInt()}%" }, lead = tile(Icons.search, Hue.slate)) { act.onZoom(Zoom(it)) } }
                    line { Pick(tr("Software decoding"), software, value = if (software) tr("On") else tr("Off"), lead = tile(Icons.sparkle, Hue.teal), onClick = act.onSoftware) }
                    // Skipping, and what comes next.
                    item(key = "gap skips") { Spacer(Modifier.height(0.dp)) }
                    line { Pick(tr("Offer to skip intro and credits"), prefs.skips, value = if (prefs.skips) tr("On") else tr("Off"), lead = tile(Icons.next, Hue.green)) { store.setPrefs { it.copy(skips = !it.skips) } } }
                    line { Pick(tr("Play the next episode by itself"), prefs.autoNext, value = if (prefs.autoNext) tr("On") else tr("Off"), lead = tile(Icons.play, Hue.violet)) { store.setPrefs { it.copy(autoNext = !it.autoNext) } } }
                    if (prefs.sendSkips && player.durationMs > 0) line { Pick(tr("Send skip times"), false, note = tr("Mark an intro, recap or credits for everyone"), icon = Icons.forward, lead = tile(Icons.tag, Hue.pink)) { marking = true } }
                    // Elsewhere: to a friend, in a small window, in another app.
                    val friend = store.friends.book().friends.isNotEmpty() && s.title.type != "Live"
                    if (friend || store.platform.canFloat || others) item(key = "gap elsewhere") { Spacer(Modifier.height(0.dp)) }
                    // To a friend: this title from here, in their chat.
                    if (friend) line { Pick(tr("Send this moment"), false, note = tr("To a friend, who plays it from here"), icon = Icons.forward, lead = tile(Icons.chat, Hue.violet)) { NavHolder.nav?.let { sendMoment(store, it, s, player.positionMs) } } }
                    if (store.platform.canFloat) line { Pick(tr("Picture in picture"), false, lead = tile(Icons.float, Hue.teal), onClick = act.onFloat) }
                    if (others) line { Pick(tr("Play in another app"), false, lead = tile(Icons.box, Hue.slate), onClick = act.onElsewhere) }
                    item(key = "gap info") { Spacer(Modifier.height(0.dp)) }
                    line { Pick(tr("Stream info"), false, note = tr("What plays and how, and a report to copy"), icon = Icons.forward, lead = tile(Icons.info, Hue.blue)) { info = true } }
                }
            }
        }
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

@Composable
private fun Subtitles(player: Player, delayMs: Long, timing: TimingState, act: PanelActions, onFind: () -> Unit) {
    val store = LocalStore.current; val prefs = store.prefs
    Rows {
        if (player.subtitleTracks.all { it.maybe }) note(tr("This stream brings none of its own. Any you can see are part of the picture and can't be turned off."))
        if (player.subtitleTracks.isNotEmpty()) {
            val translated = act.translatedInside
            val none = translated == null && player.subtitleTracks.none { it.on }
            line("off") { Pick(tr("Off"), none, lead = { ChoiceDot(none) }, trail = {}) { act.onSubtitle(null) } }
            // Drawn by the app over the video, read from the one picked (kept on, hidden): it shows as on, that one as not.
            if (translated != null) line("translated inside") { Pick(translated, true, note = if (act.translatingInside) tr("Translating…") else null, lead = { ChoiceDot(true) }, trail = {}) {} }
            // The language that is set comes first, then the others as the source has them, and last those it doesn't name.
            val (unnamed, rest) = player.subtitleTracks.partition { it.unnamed }
            val mine = rest.filter { choose(listOf(it), prefs.subtitleLang, or = false) != null }
            fun LazyListScope.tracks(tracks: List<Track>) = lines(tracks, { it.id }) { t ->
                val on = translated == null && t.on && t.id !in player.deadSubtitles
                Pick(t.label, on, note = if (t.id in player.deadSubtitles) tr("Didn't load") else if (t.maybe) tr("Often empty") else null, lead = { ChoiceDot(on) }, trail = {}) { act.onSubtitle(t) }
            }
            tracks(mine + (rest - mine.toSet()))
            if (unnamed.isNotEmpty()) { heading(tr("Language not given by the source")); tracks(unnamed) }
        }
        heading(tr("Add"))
        line { Pick(tr("Find online"), false, icon = Icons.forward, lead = tile(Icons.search, Hue.blue), onClick = onFind) }
        line { Pick(tr("Load a file"), false, icon = Icons.forward, lead = tile(Icons.folder, Hue.orange), onClick = act.onFile) }
        // The one shown, its words translated (Google Translate, free, or the person's own AI): where it is a file, not one inside the video.
        if (player.subtitleTracks.any { it.on }) line { Pick(tr("Translate these subtitles"), false, note = tr("Into {1}, with {2}", targetName(prefs), translatorName(LocalStore.current)), icon = Icons.forward, lead = tile(PlayerIcons.translate, Hue.blue), onClick = act.onTranslate) }
        if (player.subtitleTracks.isNotEmpty()) {
            heading(tr("Text"))
            line { Dial(tr("Timing"), delayLabel(delayMs), lead = tile(Icons.clock, Hue.teal), less = { act.onDelay(delayMs - 100) }) { act.onDelay(delayMs + 100) } }
            // Moved to where people speak, by what is heard of the sound around here.
            line {
                Pick(tr("Time by speech"), false, note = when (timing) {
                    TimingState.Idle -> tr("Moves the lines to where people speak")
                    TimingState.Working -> tr("Listening…")
                    is TimingState.Moved -> tr("Moved to {1}", delayLabel(timing.delayMs))
                    TimingState.Right -> tr("Already matches the speech")
                    is TimingState.Failed -> timing.why
                }, opens = false, lead = tile(Icons.mic, Hue.violet)) { act.onTime() }
            }
            if (timing is TimingState.Moved) line { Pick(tr("Undo"), false, note = tr("Back to {1}", delayLabel(timing.beforeMs)), opens = false, lead = tile(Icons.refresh, Hue.slate)) { act.onUndoTime() } }
            heading(tr("How they look"))
            look(prefs, store)
        }
    }
}

/** How subtitles look, as Settings has it, with a few choices side by side where they fit and the colours as colours. */
private fun LazyListScope.look(p: Prefs, store: Store) {
    fun set(f: (Prefs) -> Prefs) { store.setPrefs(f) }
    line("look size") { NumberDial(tr("Size"), p.size, 60..220, 10) { v -> set { it.copy(size = v) } } }
    line("look raise") { NumberDial(tr("Height"), p.raise, 0..40, 2) { v -> set { it.copy(raise = v) } } }
    line("look tint") { Swatches(tr("Colour"), Tint.entries, p.text) { v -> set { it.copy(text = v) } } }
    line("look solid") { NumberDial(tr("Opacity"), p.textSolid, 20..100, 10) { v -> set { it.copy(textSolid = v) } } }
    line("look edge") { Few(tr("Edge"), Edge.entries, p.edge, { it.label }) { v -> set { it.copy(edge = v) } } }
    if (p.edge == Edge.Outline) line("look outline") { NumberDial(tr("Outline thickness"), p.outline, 50..400, 25) { v -> set { it.copy(outline = v) } } }
    line("look box") { NumberDial(tr("Background"), p.boxSolid, 0..100, 10, { if (it == 0) tr("None") else "$it%" }) { v -> set { it.copy(box = v) } } }
    if (p.boxSolid > 0) line("look box tint") { Swatches(tr("Background colour"), listOf(Tint.Black, Tint.Grey, Tint.White), p.boxTint) { v -> set { it.copy(boxTint = v) } } }
    line("look font") { Few(tr("Letters"), Letters.entries, p.font, { it.label }) { v -> set { it.copy(font = v) } } }
    line("look bold") { Pick(tr("Bold"), p.bold, value = if (p.bold) tr("On") else tr("Off")) { set { it.copy(bold = !it.bold) } } }
}

/** A subtitle delay as it is shown: "As made", or "+1.2 s". */
fun delayLabel(ms: Long): String = if (ms == 0L) tr("As made") else "${if (ms > 0) "+" else "−"}${kotlin.math.abs(ms) / 1000}.${kotlin.math.abs(ms) % 1000 / 100} s"

/** First which title it is (asked once, then kept), then its subtitles for this episode. */
@Composable
private fun FindOnline(s: Screen.Play, known: Match?, film: Boolean, onBack: () -> Unit, act: PanelActions) {
    val store = LocalStore.current
    val e = s.episodes[s.index]
    val name = remember { androidx.compose.foundation.text.input.TextFieldState(lookupName(s.title.name)) }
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
        if (asked == 0) { store.idsOf(s.title, store.known(s.title), film); store.found(s.title)?.let { match = it; return@LaunchedEffect } }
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
                    else -> { item { Spacer(Modifier.height(0.dp)) }; lines(choices!!, { it.imdb }) { c -> Pick(c.name, false, note = listOfNotNull(if (c.film) tr("Film") else tr("Series"), c.year).joinToString("  ·  ")) { store.setMatch(s.title, c); match = c } } }
                }
            } else {
                line { Pick(m.name.ifEmpty { s.title.name }, false, note = tr("Not this one? Choose another title"), icon = Icons.forward, lead = tile(Icons.film, Hue.blue)) { asked++; match = null } }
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
                                    try { act.onOnline(store.services.fetch(o, season.takeIf { !m.film }, number.takeIf { !m.film })) } catch (x: CancellationException) { if (x is kotlinx.coroutines.TimeoutCancellationException) store.notice = tr("It didn't answer") else throw x } catch (x: Throwable) { store.notice = x.message ?: tr("That one couldn't be fetched") } finally { fetching = null }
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
        Column(Modifier.fillMaxWidth().background(Ink.base).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Button(tr("Copy report"), Icons.copy, Look.Primary, Modifier.fillMaxWidth()) {
                copied = store.platform.copy(sections.joinToString("\n\n", "StreamLah ${store.platform.version}\n\n") { (name, lines) -> name + "\n" + lines.joinToString("\n") { (k, v) -> "$k: $v" } })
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
    val pages = remember(s.episodes) {
        if (seasons == null) pagesOf(s.episodes.indices.toList(), 50)
        else seasons.sortedBy { it ?: Int.MAX_VALUE }.flatMap { n -> pagesOf(s.episodes.indices.filter { s.episodes[it].season == n }, 50) }
    }
    fun label(i: Int): String {
        val range = rangeLabel(pages[i].map { s.episodes[it] }, pages[i].first())
        if (seasons == null) return range
        val n = s.episodes[pages[i].first()].season
        val season = if (n == null) tr("Other") else tr("Season {1}", n)
        return if (pages.count { p -> s.episodes[p.first()].season == n } > 1) "$season  ·  $range" else season
    }
    var page by remember(pages) { mutableIntStateOf(pages.indexOfFirst { index in it }.coerceAtLeast(0)) }
    // The page turned to: its pictures too (anime's are found a page at a time).
    LaunchedEffect(pages, page) { store.findLooks(s.title, store.known(s.title), s.episodes, pages[page].map { s.episodes[it] }) }
    val state = rememberLazyListState()
    // Opens at the episode that plays.
    LaunchedEffect(page) { state.scrollToItem((pages[page].indexOf(index) - 1).coerceAtLeast(0)) }
    Column {
        if (pages.size > 1) Margins(16.dp, 16.dp) { val drag = rememberLazyListState(page); LazyRow(Modifier.mouseDrags(drag).padding(top = 10.dp).focusGroup(), drag, PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages.size) { i -> Chip(label(i), i == page) { page = i } }
        } }
        Margins(16.dp, 32.dp) { LazyColumn(Modifier.weight(1f).padding(top = 4.dp).scrollBar(state), state, PaddingValues(16.dp, 8.dp, 16.dp, 24.dp)) { grouped {
            lines(pages[page], { it }) { i -> val e = s.episodes[i]
                if (looks == null) Pick(e.full(), i == index) { act.onEpisode(i) }
                else { val end = LocalEnd.current; Row(Modifier.fillMaxWidth().pressable(14.dp, inside = end?.ring) { act.onEpisode(i) }.background(if (i == index) Ink.line else Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    val look = looks.of(e)
                    EpisodePicture(s.title, look, 112.dp, stand)
                    // Its number above its own name; alone where it has none, as its name has it ("Episode 29.1").
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        if (lookTitle(s.title, e, look) != null) shownNumber(e)?.let { n -> Txt(if (e.season != null && e.season > 0) "S${e.season} E$n" else "E$n", LocalType.current.small.copy(color = if (i == index) Ink.pandan else Ink.mute)) }
                        Txt(lookName(s.title, e, look), LocalType.current.label.copy(color = if (i == index) Ink.pandan else Ink.ivory), maxLines = 2)
                    }
                    if (i == index) Icon(Icons.check, 18.dp, Ink.pandan)
                } }
            }
        } } }
    }
}

/** A tab's list: its lines one after another in cards, as Settings has them; what isn't a line between them parts the cards. */
@Composable
private fun Rows(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) =
    Box(modifier) { Margins(16.dp, 40.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().scrollBar(barred), barred, contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 28.dp)) { grouped { content() } } } }

/** A line of a card. */
private fun LazyListScope.line(key: Any? = null, content: @Composable LazyItemScope.() -> Unit) = item(key, SettingRow, content)
/** Lines of a card, one for each of [all]. */
private fun <T> LazyListScope.lines(all: List<T>, key: (T) -> Any, content: @Composable LazyItemScope.(T) -> Unit) = items(all.size, { key(all[it]) }, { SettingRow }) { content(all[it]) }
private fun LazyListScope.note(text: String) = item { Txt(text, LocalType.current.body, Modifier.seenWhileTyping(text).padding(horizontal = 4.dp, vertical = 6.dp), 3) }

/** A line's picture on a tile of its colour. */
private fun tile(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color): @Composable () -> Unit = { HueTile(icon, hue, 30.dp) }
private val hues = listOf(Hue.green, Hue.violet, Hue.blue, Hue.amber, Hue.teal, Hue.pink)

/** Which of several is chosen: a ring, filled in the accent for the one that is. */
@Composable
private fun ChoiceDot(on: Boolean) = Box(Modifier.size(20.dp).border(if (on) 6.dp else 2.dp, if (on) Ink.pandan else Ink.mute.copy(alpha = .55f), CircleShape))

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

/** A word in a pill of its colour ("Didn't play", in red). */
@Composable
private fun Tag(text: String, hue: Color) = Txt(text, LocalType.current.small.copy(color = hue, fontWeight = FontWeight.SemiBold), Modifier.widthIn(max = 150.dp).background(hue.copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp))

/** The way back from a page within a tab: a round arrow and where it goes, under the tabs. */
@Composable
private fun BackLine(text: String, first: FocusRequester, onBack: () -> Unit) {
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
@Composable
private fun Swatches(name: String, all: List<Tint>, now: Tint, set: (Tint) -> Unit) {
    val type = LocalType.current; val end = LocalEnd.current
    val at = all.indexOf(now).coerceAtLeast(0)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val here by rememberUpdatedState(at); val pick by rememberUpdatedState(set)
    Column(
        Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
            if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) false
            else { if (e.type == KeyEventType.KeyDown) { val by = if ((e.key == Key.DirectionLeft) != rtl) -1 else 1; val to = (here + by).coerceIn(0, all.lastIndex); if (to != here) pick(all[to]) }; true }
        }.pressable(14.dp, inside = end?.ring) { pick(all[(here + 1) % all.size]) }.background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(name, settingName(type), Modifier.weight(1f), 2)
            Txt(now.label, type.small.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal))
        }
        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            for (t in all) {
                val on = t == now
                Box(Modifier.size(28.dp).then(if (on) Modifier.border(2.dp, Ink.pandan, CircleShape) else Modifier).padding(if (on) 4.dp else 2.dp).background(Color(t.argb), CircleShape).border(1.dp, Ink.ivory.copy(alpha = .25f), CircleShape).clip(CircleShape).pointerInput(t) { detectTapGestures { pick(t) } })
            }
        }
    }
}

@Composable
fun Pick(text: String, on: Boolean, value: String? = null, note: String? = null, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, /** Where it opens nothing (a line that only says what is so): no arrow after its value. */ opens: Boolean = true, /** A picture before its name: a service's mark. */ lead: (@Composable () -> Unit)? = null, /** Drawn at its end in place of its value or tick (the player's quality tags and pills). */ trail: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    // In a group of settings: its place there gives its corners, and on or off is a switch, where a touch turns it rather than opens a page.
    val end = LocalEnd.current
    val toggle = end != null && icon == null && (value == tr("On") || value == tr("Off"))
    Row(modifier.fillMaxWidth().pressable(14.dp, inside = end?.ring, onClick = onClick).background(if (on && value == null) Ink.line else Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(horizontal = if (end != null) 16.dp else 14.dp, vertical = if (note != null) 12.dp else 15.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        lead?.invoke()
        Column(Modifier.weight(1f)) { Txt(text, settingName(type), maxLines = 2); if (note != null) Txt(note, settingNote(type), Modifier.padding(top = 3.dp), if (LocalWide.current) 2 else 3) }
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
fun Dial(name: String, value: String, note: String? = null, modifier: Modifier = Modifier, /** A picture before its name ([HueTile]). */ lead: (@Composable () -> Unit)? = null, less: () -> Unit, more: () -> Unit) {
    val type = LocalType.current
    val back by rememberUpdatedState(less); val on by rememberUpdatedState(more)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Row(
        modifier.fillMaxWidth().onPreviewKeyEvent { e ->
            if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) false
            else { if (e.type == KeyEventType.KeyDown) { if ((e.key == Key.DirectionLeft) != (rtl)) back() else on() }; true }
        }.pressable(14.dp, inside = LocalEnd.current?.ring) { on() }.background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(14.dp)).padding(start = if (LocalEnd.current != null) 16.dp else 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead != null) { lead(); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) { Txt(name, settingName(type)); if (note != null) Txt(note, settingNote(type), Modifier.padding(top = 3.dp), 2) }
        // A stepper: less, the value, more, in one outlined piece.
        Row(Modifier.padding(end = 10.dp).border(1.dp, Ink.line, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp)), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp, 34.dp).pointerInput(Unit) { detectTapGestures { back() } }, Alignment.Center) { Txt("−", type.label.copy(fontSize = 17.sp)) }
            Box(Modifier.height(34.dp).background(Ink.line.copy(alpha = .55f)).widthIn(min = 54.dp, max = 130.dp).padding(horizontal = 8.dp), Alignment.Center) { Txt(value, type.small.copy(color = Ink.ivory, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold), maxLines = 1) }
            Box(Modifier.size(36.dp, 34.dp).pointerInput(Unit) { detectTapGestures { on() } }, Alignment.Center) { Txt("+", type.label.copy(fontSize = 17.sp)) }
        }
    }
}

/** A dial over a few named things; it stops at either end. */
@Composable
fun <T> Dial(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, set: (T) -> Unit) {
    val at = all.indexOf(now).coerceAtLeast(0)
    Dial(name, label(now), note, modifier, lead, { if (at > 0) set(all[at - 1]) }) { if (at < all.lastIndex) set(all[at + 1]) }
}

@Composable
fun NumberDial(name: String, now: Int, range: IntRange, by: Int, label: (Int) -> String = { "$it%" }, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, set: (Int) -> Unit) =
    Dial(name, label(now), null, modifier, lead, { set((now - by).coerceIn(range)) }) { set((now + by).coerceIn(range)) }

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
