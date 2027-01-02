package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private enum class Group(val word: String) { Playing("Playing"), Controls("Controls"), Streams("Streams"), Sound("Sound"), Subtitles("Subtitles"), Skipping("Skipping"), Touch("Touch"), Keys("Mouse and keys"); val label get() = tr(word) }

internal fun playerGroups() = Group.entries.map { it.word }

/** For every video. The tabs stay; a line shows what it is set to, and opens its choices or turns with left and right. */
@Composable
fun PlayerSettings(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs; val tv = store.platform.keys
    val edge = if (wide) 28.dp else 20.dp
    var group by remember { mutableStateOf(Group.Playing) }
    val groups = Group.entries.filter { (it != Group.Touch || store.platform.hasTouch) && (it != Group.Keys || store.platform.hasWindow) }
    // Found by Settings' search: looked for from the first tab, each in turn, until the one that has it (SeeksFound).
    LaunchedEffect(nav.found) { if (nav.found != null) group = groups.first() }
    val nextTab = { groups.getOrNull(groups.indexOf(group) + 1)?.let { group = it; true } ?: false }
    var opened by remember { mutableStateOf<String?>(null) }
    val head = remember { FocusRequester() }; val back = remember { FocusRequester() }
    val others by produceState(emptyList<Pair<String, String>>()) { value = store.platform.players() }
    if (tv) FirstFocus(head)
    // Back on the line whose choices were open.
    if (tv) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (!back.take()) head.take() } } }
    fun set(f: (Prefs) -> Prefs) { store.setPrefs(f) }
    fun mark(name: String) = if (opened == name) Modifier.focusRequester(back) else Modifier
    // Each line with its picture on a tile of its colour, as on Settings' first page.
    fun tile(icon: androidx.compose.ui.graphics.vector.ImageVector?, hue: Color): (@Composable () -> Unit)? = icon?.let { { SettingIcon(it, hue) } }
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, hue: Color = Hue.slate, f: (Prefs) -> Prefs) =
        item(name, SettingRow) { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note, lead = tile(icon, hue)) { set(f) } }
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, about: String? = null, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, hue: Color = Hue.slate, f: (T) -> Unit) = item(name, SettingRow) {
        ChoiceLine(name, all, now, label, note, about, mark(name), { opened = name; nav.sheet = Sheet(name, about, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) }, f, tile(icon, hue))
    }
    // The other languages, in a sheet with a search: one picked there is chosen as a card here.
    fun moreLanguages(shown: List<String>, pick: (String) -> Unit) {
        val rest = languagesOf.keys.filter { it !in shown }.sortedBy { languageWord(it) }
        nav.sheet = Sheet(tr("More languages"), null, rest.map { l -> languageWord(l) to { pick(l) } }, find = tr("Search languages"))
    }
    // Words a stream's name says, as chips: one taken away when tapped, one added in the field.
    fun LazyListScope.words(name: String, example: String, bad: Boolean, now: (Prefs) -> String, f: (Prefs, String) -> Prefs) = item(name, SettingRow) {
        WordChips(name, example, now(store.prefs), bad) { x -> set { f(it, x) } }
    }
    val bars = if (store.platform.hasWindow) BarsKind.Desk else if (store.platform.hasTouch) BarsKind.Touch else BarsKind.Tv
    val tall = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
    val pinned = tall >= 460.dp; val shrink = if (tall < 640.dp) .6f else if (tall < 800.dp) .8f else 1f
    val sizes = listOf(0, 2160, 1080, 720, 480, 360)
    fun size(q: Int) = when (q) { -1 -> tr("As on Wi-Fi"); 0 -> tr("What suits this device"); 2160 -> tr("Best there is"); else -> tr("Up to {1}p", q) }
    Column(Modifier.fillMaxSize().ground().clearOfTop(), horizontalAlignment = Alignment.CenterHorizontally) {
        // Its head and its groups in the middle; the list as wide as the window, its rows in the middle, so its scroll bar is at the edge.
        Column(Modifier.fillMaxWidth()) { Column(Modifier.widthIn(max = 780.dp).fillMaxWidth().align(Alignment.CenterHorizontally)) {
            SettingHead(Part.Player, nav, modifier = Modifier.padding(start = edge, end = edge, top = 24.dp))
            SettingTabs(groups.map { it.label }, groups.indexOf(group).coerceAtLeast(0), Modifier.padding(start = edge, end = edge, top = 14.dp, bottom = 4.dp), head) { group = groups[it] }
            // The player as these make it, changing as they change: above the lines, so it is seen whichever is changed; smaller where the window is low,
            // and among them where there is no room for both (a phone on its side).
            if (pinned) { if (group == Group.Playing) PlayerPreview(p, tv, Modifier.padding(start = edge, end = edge, top = 10.dp, bottom = 2.dp).shrunk(shrink)) else if (group == Group.Controls) ControlsPreview(p, bars, store.platform.canFloat, Modifier.padding(start = edge, end = edge, top = 10.dp, bottom = 2.dp).shrunk(shrink)) }
            if (group == Group.Subtitles) TextPreview(p, Modifier.padding(start = edge, end = edge, top = 10.dp))
            }
            key(group) { Margins(20.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); SeeksFound(nav, barred, nextTab); LazyColumn(Modifier.weight(1f).fillMaxWidth().then(middle.modifier).scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 12.dp, middle.side, 80.dp)) { grouped {
                when (group) {
                    Group.Playing -> {
                        if (!pinned) item("preview") { PlayerPreview(p, store.platform.isTv, Modifier.padding(bottom = 4.dp)) }
                        heading(tr("When it starts"))
                        switch(tr("Play the next episode by itself"), p.autoNext, tr("Shorts always go on to the next episode"), icon = Icons.next, hue = Hue.green) { it.copy(autoNext = !it.autoNext) }
                        switch(tr("Start videos paused"), p.orders.startPaused, tr("A video waits on its first picture until you play it. The episodes after it play on"), icon = Icons.pause, hue = Hue.blue) { it.copy(orders = it.orders.copy(startPaused = !it.orders.startPaused)) }
                        switch(tr("Skip filler episodes"), p.skipFiller, tr("In anime, the next episode and Up next go past filler and recaps. Mixed ones are played; one you choose always is."), icon = Icons.ahead, hue = Hue.amber) { it.copy(skipFiller = !it.skipFiller) }
                        choice(tr("Ask if I'm still watching"), stillAskChoices, p.stillAsk, { if (it == 0) tr("Off") else tr("After {1}", counted(it, "episode")) },
                            about = tr("After this many episodes in a row play by themselves with nothing pressed, it asks. If nobody answers within a minute, it pauses."), icon = Icons.pause, hue = Hue.pink) { x -> set { it.copy(stillAsk = x) } }
                        choice(tr("Left and right move by"), listOf(5, 10, 15, 20, 30, 60, 120), p.step, { if (it < 60) tr("{1} seconds", it) else if (it == 60) tr("1 minute") else tr("{1} minutes", it / 60) }, icon = Icons.ahead, hue = Hue.violet) { x -> set { it.copy(step = x) } }
                        // Each type its own (Du5ht), at normal speed until one is chosen here or in the player; a private space's is in its own settings.
                        heading(tr("Speed videos start at"))
                        for (m in speedTypes) choice(m.label, (startSpeeds + p.speedOf(m)).distinct().sorted(), p.speedOf(m), { if (it == 1f) tr("Normal") else speedLabel(it) }, icon = m.icon, hue = m.color) { x -> set { it.withSpeed(m, x) } }
                        aside(tr("One chosen in the player is kept for that type. Live TV, music and watch parties always start at normal speed."))
                        heading(tr("Playback"))
                        switch(tr("Hardware decoding"), !p.software, tr("Best left on. Off is for boxes whose picture breaks up; large videos may stutter"), icon = Icons.sparkle, hue = Hue.teal) { it.copy(software = !it.software) }
                        // Two built in (Android: ExoPlayer, and mpv downloaded once chosen): for every video; the player's menu switches the one playing.
                        store.platform.secondPlayer?.let { two ->
                            val going = two.downloading
                            choice(tr("Built-in player"), listOf(false, true), p.secondPlayer && two.here, { if (it) two.name else two.firstName },
                                note = if (going != null) tr("Downloading mpv… {1}%", (going * 100).toInt()) else if (!two.here) tr("mpv downloads once it is chosen, about {1} MB", two.megabytes) else null,
                                about = tr("Either plays every video. ExoPlayer is Android's own and opens quickest; mpv plays more kinds of video and subtitles, as computers do. The one playing can be switched in the player's menu."),
                                icon = Icons.play, hue = Hue.violet) { x ->
                                if (!x) set { it.copy(secondPlayer = false) }
                                else two.download { e -> if (e == null) { set { it.copy(secondPlayer = true) }; store.notice = tr("Videos play in mpv from now on") } else store.notice = e }
                            }
                            // Downloaded: it can be let go again, its room given back, and ExoPlayer plays.
                            if (two.here && going == null) item("Remove mpv", SettingRow) {
                                Pick(tr("Remove mpv"), false, note = tr("Frees about {1} MB. ExoPlayer plays every video; mpv can be downloaded again", two.megabytes), modifier = mark("Remove mpv"), lead = tile(Icons.bin, Hue.red)) {
                                    set { it.copy(secondPlayer = false) }; two.remove(); store.notice = tr("mpv removed")
                                }
                            }
                        }
                        item("mpv files", SettingRow) { Pick(tr("Your mpv files"), false, value = if (store.ownMpv.on && store.ownMpv.files.isNotEmpty()) tr("On") else tr("Off"), note = Part.MpvFiles.about, modifier = mark("mpv files"), lead = tile(Icons.paper, Hue.slate)) { opened = "mpv files"; nav.openSetting(Part.MpvFiles) } }
                        item("ambient", SettingRow) { Pick(tr("Ambient light"), false, value = if (p.lights.bars.on) tr("On") else tr("Off"), note = tr("A glow of the picture in a video's black bars"), modifier = mark("ambient"), lead = tile(Icons.rainbow, Hue.violet)) { opened = "ambient"; nav.barLight = true; nav.openSetting(Part.Ambient) } }
                        if (store.platform.buffers.size > 1) choice(tr("Read ahead"), listOf(0) + readAheadSizes(store.platform.buffers, p.buffer), p.buffer, { if (it == 0) tr("What suits this device") else "$it MB" }, about = tr("More rides out a bad connection, and takes memory. From the next video."), icon = Icons.pulse, hue = Hue.amber) { x -> set { it.copy(buffer = x) } }
                        // Kept of what was played, a megabyte a second at most: no more than the most read ahead this device allows.
                        val behinds = listOf(0, -1) + listOf(15, 30, 120, 300, 600).filter { it <= (store.platform.buffers.lastOrNull() ?: 0) }
                        if (behinds.size > 2) choice(tr("Rewind buffer"), behinds, p.keepBehind.takeIf { it in behinds } ?: 0,
                            { when { it == 0 -> tr("What suits this device"); it < 0 -> tr("Off"); it < 60 -> tr("{1} s", it); else -> tr("{1} minutes", it / 60) } },
                            about = tr("Keeps what was just played, so going back plays at once instead of loading again. More takes memory. From the next video."), icon = Icons.rewind, hue = Hue.teal) { x -> set { it.copy(keepBehind = x) } }
                        store.platform.videoCache?.let { cache ->
                            choice(tr("Video cache"), VIDEO_CACHES, p.videoCacheMb(store.platform.isTv), { if (it == 0) tr("Off") else if (it < 1000) "$it MB" else "${it / 1000} GB" },
                                about = tr("Keeps streamed video on this device, so going back or opening it again doesn't load it again. An episode's is deleted once you finish it or go to another, a stream's once you change it; the rest after {1} days. From the next video.", p.videoKeptMs() / 86_400_000),
                                icon = Icons.box, hue = Hue.blue) { x -> set { it.copy(turning = it.turning.copy(videoCache = x)) } }
                            if (p.videoCacheMb(store.platform.isTv) > 0) item("Clear video cache", SettingRow) {
                                var used by remember { mutableStateOf<Long?>(null) }
                                LaunchedEffect(cache) { used = cache.used() }
                                Pick(tr("Clear video cache"), false, value = used?.let(::sizeText), modifier = mark("Clear video cache"), lead = tile(Icons.bin, Hue.red)) {
                                    store.scope.launch { cache.clear(); used = cache.used(); store.notice = tr("Video cache cleared") }
                                }
                            }
                        }
                        if (others.isNotEmpty() || p.player != null) choice(tr("Play videos in"), listOf<String?>(null) + listOfNotNull("ask".takeIf { store.platform.androidHost }) + others.map { it.first }, p.player, { id -> when (id) { null -> "Streamlah"; "ask" -> tr("Ask each time"); else -> others.firstOrNull { it.first == id }?.second ?: id } },
                            about = tr("In another app there are no skips, and the next episode isn't played by itself."), icon = Icons.box, hue = Hue.slate) { x -> set { it.copy(player = x) } }
                        // Live TV's own (issue 21): a channel in this player, films in another, or the other way round.
                        if (others.isNotEmpty() || p.livePlayer.isNotEmpty()) choice(tr("Play Live TV in"), listOfNotNull("", LIVE_HERE, "ask".takeIf { store.platform.androidHost }) + others.map { it.first }, p.livePlayer,
                            { id -> when (id) { "" -> tr("Same as videos"); LIVE_HERE -> "Streamlah"; "ask" -> tr("Ask each time"); else -> others.firstOrNull { it.first == id }?.second ?: id } },
                            icon = Icons.tv, hue = Hue.red) { x -> set { it.copy(livePlayer = x) } }
                        // A television has no Touch tab: its mouse holds for speed too.
                        if (store.platform.isTv) switch(tr("Hold for twice the speed"), p.holdFast, tr("Holding the mouse button on the video"), icon = Icons.speed, hue = Hue.teal) { it.copy(holdFast = !it.holdFast) }
                        heading(tr("On screen"))
                        choice(tr("Picture"), Fit.entries, p.fit, { it.label }, icon = Icons.fit, hue = Hue.slate) { x -> set { it.copy(fit = x) } }
                        switch(tr("Show the picture's size"), p.sizeMark, tr("Such as 1080p, above the timeline"), icon = Icons.tv, hue = Hue.amber) { it.copy(sizeMark = !it.sizeMark) }
                        switch(tr("Ending time"), p.orders.endsAt, tr("When what is playing will finish, above the timeline"), icon = Icons.clock, hue = Hue.teal) { it.copy(orders = it.orders.copy(endsAt = !it.orders.endsAt)) }
                        if (previewsHere) switch(tr("Previews on the timeline"), p.previews, tr("A picture of the moment under the mouse or finger. Not over mobile data"), icon = Icons.picture, hue = Hue.blue) { it.copy(previews = !it.previews) }
                        item("While a video opens", SettingRow) { OpeningChoice(p.orders.openingArt, Modifier) { x -> set { it.copy(orders = it.orders.copy(openingArt = x)) } } }
                        if (p.orders.openingArt) switch(tr("Streams while it opens"), p.openingStreams, tr("Which stream is being tried. Off, none is named until it plays"), icon = PlayerIcons.streams, hue = Hue.slate) { it.copy(openingStreams = !it.openingStreams) }
                        switch(tr("Stream names as given"), p.wholeStreamNames, tr("In Which stream?, each name whole as its source writes it, emojis and all. Off, tidied into lines and badges"), icon = Icons.paper, hue = Hue.slate) { it.copy(wholeStreamNames = !it.wholeStreamNames) }
                        switch(tr("Details while paused"), p.pauseDetails, tr("The title, the episode and what happens in it, over the paused picture"), icon = Icons.info, hue = Hue.blue) { it.copy(pauseDetails = !it.pauseDetails) }
                        if (p.pauseDetails) choice(tr("Show details after"), PAUSE_WAITS, p.orders.pauseAfter, { if (it < 60) tr("{1} seconds", it) else minutesWord(it / 60) },
                            about = tr("How long the picture stays clear once you pause"), icon = Icons.pause, hue = Hue.blue) { x -> set { it.copy(orders = it.orders.copy(pauseAfter = x)) } }
                        switch(tr("Age rating as it starts"), p.startRating, tr("For a few seconds at the top, where the title has one"), icon = Icons.lock, hue = Hue.red) { it.copy(startRating = !it.startRating) }
                        // The age rating alone, else what is in it in one of its looks; null is the rating.
                        if (p.startRating) choice(tr("Show as it starts"), listOf(null) + AdviceLook.entries, p.orders.adviceLook.takeIf { p.startAdvice }, { it?.label ?: tr("Age rating") },
                            about = tr("List or Dots: violence, nudity, profanity and the like, and how much, from IMDb's parents guide. The age rating where IMDb has none"), icon = Icons.info, hue = Hue.red) { x ->
                            set { it.copy(startAdvice = x != null, orders = it.orders.copy(adviceLook = x ?: AdviceLook.List)) } }
                    }
                    // How the controls look (PlayerLook.kt): the app's, Minimal's or the person's own buttons on each bar, the shading behind them, glass behind the buttons.
                    Group.Controls -> {
                        val kind = bars
                        val canFloat = store.platform.canFloat
                        if (!pinned) item("controls preview") { ControlsPreview(p, kind, canFloat, Modifier.padding(bottom = 4.dp)) }
                        item("controls", SettingRow) { ControlsTiles(controlsKindOf(p, kind), kind == BarsKind.Tv) { x -> set { it.withControls(x, kind, canFloat) } } }
                        // A television's, while its buttons are the app's: with its own they are among the others.
                        if (kind == BarsKind.Tv && controlsKindOf(p, kind) != ControlsKind.Own) switch(tr("Previous and next buttons"), p.turnButtons, icon = Icons.next, hue = Hue.violet) { it.copy(turnButtons = !it.turnButtons) }
                        switch(tr("Names on the buttons"), p.buttonNames, tr("Subtitles, Audio, Streams and the others with their names beside their pictures, where they fit. Off, the pictures alone"), icon = Icons.tag, hue = Hue.green) { it.copy(buttonNames = !it.buttonNames) }
                        // This device's, as its screen is: a tablet's bigger than a phone's (issue 36).
                        choice(tr("Size of the controls"), CONTROL_SIZES, p.turning.controlSize, { tr("{1}%", it) }, about = tr("The player's buttons, their words and the room between them"), icon = Icons.fit, hue = Hue.teal) { x -> set { it.copy(turning = it.turning.copy(controlSize = x)) } }
                        // Only where torrents play with peers: a debrid service's have no card. A remote can't press the card, so its button opens it.
                        if (store.torrents.withPeers) choice(tr("Torrent details"), listOf(false, true), p.turning.statsByHand, { if (it) tr("Manual") else tr("Automatic") },
                            about = if (kind == BarsKind.Tv) tr("Automatic: opens and closes with the controls. Manual: stays small until you press its button; pressed again, it turns off.") else tr("Automatic: opens and closes with the controls. Manual: stays small until you press it, and closes when pressed again."),
                            icon = PlayerIcons.info, hue = Hue.green) { x -> set { it.copy(turning = it.turning.copy(statsByHand = x)) } }
                        heading(tr("Behind the controls"))
                        choice(tr("Shading behind the controls"), Shade.entries, p.controlShade, { it.label }, about = tr("How dark the picture goes while the controls show"), icon = PlayerIcons.fit, hue = Hue.slate) { x -> set { it.copy(controlShade = x) } }
                        if (p.controlShade == Shade.Own) item("shade level", SettingRow) { NumberDial(tr("Darkness"), p.shadeLevel, 0..100, 5, track = true) { v -> set { it.copy(shadeLevel = v) } } }
                        choice(tr("Button background"), ButtonGround.entries, p.buttonGround, { it.label }, about = tr("Grouped: one glass pill behind each row of buttons. Separate: one behind each button"), icon = Icons.options, hue = Hue.blue) { x -> set { it.copy(buttonGround = x) } }
                        buttonBars(p, kind, canFloat, nav) { f -> set(f) }
                    }
                    Group.Streams -> {
                        heading(tr("Quality"))
                        choice(tr("Start videos with"), sizes, p.quality, ::size, icon = Icons.tv, hue = Hue.amber) { x -> set { it.copy(quality = x) } }
                        if (store.platform.hasMobile) choice(tr("On mobile data"), listOf(-1) + sizes, p.mobileQuality, ::size, icon = Icons.phone, hue = Hue.blue) { x -> set { it.copy(mobileQuality = x) } }
                        choice(tr("Streams to hide"), Hide.entries, p.hide, { it.label }, if (p.quality == 0 && p.mobileQuality <= 0) tr("Once a quality is chosen above") else p.hide.note, icon = Icons.fit, hue = Hue.slate) { x -> set { it.copy(hide = x) } }
                        // The qualities wanted: none ticked is all of them.
                        item("qualities", SettingRow) {
                            Column(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
                                Column { Txt(tr("Qualities I want"), settingName(type)); Txt(tr("Which stream? shows these. None ticked is all of them"), settingNote(type), Modifier.padding(top = 3.dp), 3) }
                                QualityCards(p.streamQualities.toSet()) { q -> set { it.copy(streamQualities = if (q in it.streamQualities) it.streamQualities - q else (it.streamQualities + q).sortedDescending()) } }
                            }
                        }
                        heading(tr("Languages"))
                        val sounds = soundLanguages(p).mapNotNull(::languageOf).distinct()
                        switch(tr("Like my sound language"), p.streamLikeSound, if (sounds.isEmpty()) tr("Once a language is chosen in Sound") else sounds.joinToString(", ") { languageWord(it) }, icon = Icons.sound, hue = Hue.violet) { it.copy(streamLikeSound = !it.streamLikeSound) }
                        item("stream languages", SettingRow) {
                            val shown = (listOf(MULTI) + commonLanguages.take(if (LocalWide.current) 11 else 7) + p.streamLangs).distinct()
                            Column(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
                                Txt(if (p.streamLikeSound) tr("And these") else tr("Streams in these languages"), settingName(type), Modifier.padding(start = 4.dp))
                                LanguageCards(shown, p.streamLangs, CardPick.Many) { l -> set { it.copy(streamLangs = if (l in it.streamLangs) it.streamLangs - l else it.streamLangs + l) } }
                                Pick(tr("More languages"), false, icon = Icons.forward, modifier = Modifier.padding(top = 2.dp)) { moreLanguages(shown) { l -> set { it.copy(streamLangs = (it.streamLangs + l).distinct()) } } }
                            }
                        }
                        if (mineOf(p) != null) choice(tr("Streams in other languages or qualities"), listOf(true, false), p.streamHideOthers, { if (it) tr("Hidden") else tr("Put last") },
                            about = tr("Played all the same when none of yours plays. Hidden ones are a tap away above the list"), icon = Icons.options, hue = Hue.slate) { x -> set { it.copy(streamHideOthers = x) } }
                        heading(tr("Which plays first"))
                        firstSources(tr("Sources to play first"), nav)
                        choice(tr("File size"), FileSize.entries, p.orders.fileSize, { it.label }, about = if (store.platform.hasMobile) tr("Up to the quality in Start videos with. Automatic on mobile data") else tr("Up to the quality in Start videos with"), icon = Icons.lines, hue = Hue.teal) { x -> set { it.copy(orders = it.orders.copy(fileSize = x)) } }
                        switch(tr("Choose the stream myself"), p.chooseStream, tr("Play lists the streams as they are found and waits for you to pick one. If it doesn't play, the list comes back"), icon = PlayerIcons.streams, hue = Hue.violet) { it.copy(chooseStream = !it.chooseStream) }
                        words(tr("Play first: streams that say"), tr("Such as RD+, 1080p, Vidcloud"), false, { it.playFirst }) { q, x -> q.copy(playFirst = x) }
                        words(tr("Play last: streams that say"), tr("Such as CAM, HEVC"), true, { it.playLast }) { q, x -> q.copy(playLast = x) }
                        aside(tr("Words in a stream's name: those with the first come before those with the next. Between slashes, a pattern (regex)."), top = 4.dp)
                        heading(tr("Finding streams"))
                        switch(tr("Ask for streams early"), p.early, if (store.streamsEarly) tr("While you are on Home, for the first titles in Keep watching, on a title's page, and near the end for the next episode. Starts sooner") else tr("Near the end, for the next episode. Starts sooner"), icon = Icons.ahead, hue = Hue.green) { it.copy(early = !it.early) }
                        switch(tr("Look in other sources"), p.elsewhere, tr("When none of a source's own streams plays"), icon = Icons.search, hue = Hue.blue) { it.copy(elsewhere = !it.elsewhere) }
                        if (p.elsewhere) choice(tr("Other sources at once"), SOURCES_AT_ONCE, p.turning.sources, { if (it == 0) tr("Automatic ({1})", store.platform.sourcesAtOnce) else "$it" },
                            about = tr("How many of your other sources are asked for a title at the same time. More find streams sooner but use more memory: a TV bears fewer. On this device only"), icon = Icons.search, hue = Hue.blue) { x -> set { it.copy(turning = it.turning.copy(sources = x)) } }
                        switch(tr("Look on the page when a source finds nothing"), p.lookOnPage, tr("Opens the title's page out of sight and catches its video"), icon = Icons.globe, hue = Hue.teal) { it.copy(lookOnPage = !it.lookOnPage) }
                        val told = p.orders.reports
                        switch(tr("Use others' wrong film reports"), told.use, tr("A source three others reported as having another film under a title's name goes last for it. It can still be chosen"), icon = Icons.people, hue = Hue.teal) { it.copy(orders = it.orders.copy(reports = told.copy(use = !told.use))) }
                        switch(tr("Send my wrong film reports"), told.send, tr("The title, the source and a random code for this device are sent, scrambled. Not your name or account."), icon = Icons.share, hue = Hue.blue) { it.copy(orders = it.orders.copy(reports = told.copy(send = !told.send, asked = true))) }
                        item("take back reports", SettingRow) { Pick(tr("Take back my reports"), false, note = tr("All that this device sent is taken off the server"), lead = tile(Icons.refresh, Hue.slate)) { store.scope.launch { store.notice = if (store.reports.takeBack()) tr("Your reports were taken back") else tr("The server didn't answer") } } }
                        choice(tr("Wait for each stream"), (0..10).toList(), p.streamWait, { if (it == 0) tr("Automatic") else if (it == 1) tr("1 second") else tr("{1} seconds", it) },
                            about = tr("How long a stream that sends nothing is given before the next one is tried. One whose server doesn't answer is passed at once; one whose server answers gets at least 5 seconds. Automatic goes on to the one that starts soonest."), icon = Icons.clock, hue = Hue.amber) { x -> set { it.copy(streamWait = x) } }
                        choice(tr("Nuvio scrapers at once"), SCRAPERS_AT_ONCE, p.turning.scrapers, { if (it == 0) tr("Automatic ({1})", store.platform.scriptsAtOnce) else "$it" },
                            about = tr("How many of your Nuvio scrapers look for streams at the same time. More find them sooner but use more memory: a TV bears fewer. On this device only"), icon = Icons.search, hue = Hue.violet) { x -> set { it.copy(turning = it.turning.copy(scrapers = x)) } }
                        switch(tr("Play the last link again"), p.reuseLinks, tr("An episode you played before starts at once with the stream it played with. New ones are found if it no longer plays"), icon = Icons.link, hue = Hue.teal) { it.copy(reuseLinks = !it.reuseLinks) }
                        if (p.reuseLinks) choice(tr("Keep the last link for"), listOf(6, 24, 72, 168), p.reuseHours, { if (it < 24) tr("{1} hours", it) else if (it == 24) tr("1 day") else tr("{1} days", it / 24) }, about = tr("A source's links stop working after a while. One that no longer plays only costs a moment."), icon = Icons.clock, hue = Hue.slate) { x -> set { it.copy(reuseHours = x) } }
                    }
                    Group.Sound -> {
                        item("volume", SettingRow) { NumberDial(tr("Volume"), p.volume, 100..200, 10, { if (it == 100) tr("Normal") else "$it%" }) { v -> set { it.copy(volume = v) } } }
                        switch(tr("Volume levelling"), p.boost, tr("Quiet speech louder, loud scenes softer")) { it.copy(boost = !it.boost) }
                        if (store.platform.hasWindow) switch(tr("Surround sound"), p.surround, tr("5.1 and 7.1 to speakers that have them. Off: two channels, voices clear on earbuds and laptops")) { it.copy(surround = !it.surround) }
                        // A first, and a second for when the first isn't there: streams with either play before those in another language.
                        heading(tr("Language"))
                        item("sound languages", SettingRow) {
                            val chosen = soundLanguages(p).mapNotNull(::languageOf).distinct()
                            val shown = (commonLanguages.take(if (LocalWide.current) 8 else 5) + chosen).distinct()
                            fun tap(l: String) = set { soundTapped(it, l) }
                            Column(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(12.dp), Arrangement.spacedBy(10.dp)) {
                                Txt(tr("Tap once for first, again for second"), settingNote(type), Modifier.padding(start = 4.dp), 2)
                                LanguageCards(shown, chosen, CardPick.Two, none = tr("As the video has it"), onNone = { set { it.copy(audio = null, audioToo = null, subtitles = it.subtitles.copy(knows = null)) } }) { tap(it) }
                                Pick(tr("More languages"), false, icon = Icons.forward) { moreLanguages(shown) { tap(it) } }
                            }
                        }
                        if (soundLanguages(p).isNotEmpty()) aside(tr("Streams with the sound in these play first. One that turns out to be in another language gives way to the next, while there is one."), top = 4.dp)
                    }
                    Group.Subtitles -> {
                        switch(tr("Show them when a video has some"), p.showSubtitles, tr("Turning them off while watching lasts until the app closes"), icon = Icons.captions, hue = Hue.amber) { it.copy(showSubtitles = !it.showSubtitles) }
                        switch(tr("Use forced subtitles"), p.subtitles.forced, tr("With sound in your language, only signs and foreign lines. With any other sound, full subtitles"), icon = Icons.globe, hue = Hue.blue) { it.copy(subtitles = it.subtitles.copy(forced = !it.subtitles.forced)) }
                        switch(tr("Hide sound descriptions (SDH)"), p.subtitles.noSounds, tr("Leaves out what is written for the hard of hearing, like [door slams] and JOHN:"), icon = Icons.mic, hue = Hue.teal) { it.copy(subtitles = it.subtitles.copy(noSounds = !it.subtitles.noSounds)) }
                        heading(tr("Language"))
                        item("subtitle languages", SettingRow) {
                            val shown = (commonLanguages.take(if (LocalWide.current) 9 else 6) + p.subtitleLang).distinct()
                            Column(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(12.dp), Arrangement.spacedBy(10.dp)) {
                                LanguageCards(shown, listOf(p.subtitleLang), CardPick.One) { l -> set { it.copy(subtitleLang = l) } }
                                Pick(tr("More languages"), false, icon = Icons.forward) { moreLanguages(shown) { l -> set { it.copy(subtitleLang = l) } } }
                            }
                        }
                        // Another under them, in another language (SecondSubtitles.kt): two people each reading their own.
                        heading(tr("Subtitle 2"))
                        item("second subtitle languages", SettingRow) {
                            val shown = (commonLanguages.take(if (LocalWide.current) 8 else 5) + listOfNotNull(p.subtitleToo)).distinct()
                            Column(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(12.dp), Arrangement.spacedBy(10.dp)) {
                                LanguageCards(shown, listOfNotNull(p.subtitleToo), CardPick.One, none = tr("Off"), onNone = { set { it.copy(subtitleToo = null) } }) { l -> set { it.copy(subtitleToo = l) } }
                                Pick(tr("More languages"), false, icon = Icons.forward) { moreLanguages(shown) { l -> set { it.copy(subtitleToo = l) } } }
                            }
                        }
                        aside(tr("Shown underneath Subtitle 1, so two people can each read their own language. Off unless you choose one. In the player: Subtitles, Subtitle 2"), top = 4.dp)
                        heading(tr("Timing"))
                        switch(tr("Time them by speech"), p.timeBySpeech, icon = Icons.mic, hue = Hue.violet, note =  tr("A subtitle file that is early or late moves to where people speak, by itself. Also in the player: Subtitles, Time by speech")) { it.copy(timeBySpeech = !it.timeBySpeech) }
                        choice(tr("Text encoding"), listOf(null) + encodings.values, p.encoding, { e -> encodings.entries.firstOrNull { it.value == e }?.key?.let { k -> tr(k) } ?: tr("Found out") }, about = tr("Only when subtitles show as strange letters. From the next video."), icon = Icons.translate, hue = Hue.blue) { x -> set { it.copy(encoding = x) } }
                        heading(tr("How they look"))
                        textLook(p, store)
                        item("reset", SettingRow) { Pick(tr("Back to how they were"), false, note = tr("The look of the text, not the language")) { set { it.plainText() } } }
                    }
                    Group.Skipping -> {
                        item("skip strip", SettingRow) { SkipStrip() }
                        switch(tr("Offer to skip intro, recap and credits"), p.skips, tr("Also marks them on the timeline"), icon = Icons.next, hue = Hue.green) { it.copy(skips = !it.skips) }
                        if (p.skips) {
                            switch("AniSkip", p.aniSkip, tr("Times for anime. Told the title and episode you play"), icon = Icons.sparkle, hue = Hue.pink) { it.copy(aniSkip = !it.aniSkip) }
                            switch("IntroDB", p.introDb, tr("Times for series. Told the title and episode you play"), icon = Icons.film, hue = Hue.blue) { it.copy(introDb = !it.introDb) }
                            switch(tr("Look titles up by name"), p.matchNames, tr("Asks Cinemeta, and IMDb for names not in English, where a source doesn't say which title it is"), icon = Icons.search, hue = Hue.slate) { it.copy(matchNames = !it.matchNames) }
                            heading(tr("Skip without asking"))
                            for ((kind, name, note) in listOf(Triple(SkipKind.Intro, tr("Intro and openings"), tr("Skips intros and anime openings as they start")), Triple(SkipKind.Recap, tr("Recap"), tr("Skips what happened before as it starts")),
                                Triple(SkipKind.Credits, tr("Credits and endings"), tr("Skips credits and anime endings as they start; to a scene after them, else to the next episode where it plays by itself"))))
                                switch(name, kind in p.autoSkip, note, icon = when (kind) { SkipKind.Intro -> Icons.play; SkipKind.Recap -> Icons.refresh; else -> Icons.next }, hue = when (kind) { SkipKind.Intro -> Hue.blue; SkipKind.Recap -> Hue.violet; else -> Hue.amber }) { it.copy(autoSkip = if (kind in it.autoSkip) it.autoSkip - kind else it.autoSkip + kind) }
                        }
                        item("introdb key", SettingRow) { Pick(tr("IntroDB key"), false, note = tr("In Services and keys"), icon = Icons.forward) { nav.openSetting(Part.Services) } }
                        switch(tr("Send skip times"), p.sendSkips, tr("In the player, under More: mark an intro, recap or credits and send it to AniSkip or IntroDB for everyone. They are told the title, the episode and the times"), icon = Icons.cloud, hue = Hue.teal) { it.copy(sendSkips = !it.sendSkips) }
                    }
                    Group.Touch -> {
                        if (store.platform.canFloat) switch(tr("Small window when I leave"), p.floatAway, tr("The video goes on over other apps"), icon = Icons.float, hue = Hue.violet) { it.copy(floatAway = !it.floatAway) }
                        if (store.platform.tellsWatching) switch(tr("Show videos in media controls"), p.orders.videoCard, tr("Off, only music and audiobooks show there. Earbuds still control videos"), icon = Icons.bell, hue = Hue.teal) { it.copy(orders = it.orders.copy(videoCard = !it.orders.videoCard)) }
                        // Issue 32: one who watches standing has it open so every time; the rotate button still turns it.
                        choice(tr("Open the player"), listOf(null, Way.Tall, Way.Wide), p.turning.opens, { when (it) { null -> tr("As the video has it"); Way.Tall -> tr("Portrait"); Way.Wide -> tr("Landscape") } }, icon = Icons.phone, hue = Hue.blue) { x -> set { it.copy(turning = it.turning.copy(opens = x)) } }
                        switch(tr("Turn the phone with the video"), p.turn, icon = Icons.turn, hue = Hue.blue) { it.copy(turning = it.turning.copy(withVideo = !it.turn)) }
                        switch(tr("Time and battery"), Ctl.Clock in barsOf(p, BarsKind.Touch, store.platform.canFloat).all, tr("While the controls show. Under Controls, put it on any bar"), icon = Icons.clock, hue = Hue.slate) { it.withClock(Ctl.Clock !in barsOf(it, BarsKind.Touch, store.platform.canFloat).all) }
                        choice(tr("Swipe on the left"), Swipe.entries, p.leftSwipe, { it.label }, icon = Icons.back, hue = Hue.amber) { x -> set { it.copy(leftSwipe = x) } }
                        choice(tr("Swipe on the right"), Swipe.entries, p.rightSwipe, { it.label }, icon = Icons.forward, hue = Hue.amber) { x -> set { it.copy(rightSwipe = x) } }
                        switch(tr("Double tap to move"), p.doubleTap, icon = Icons.ahead, hue = Hue.green) { it.copy(doubleTap = !it.doubleTap) }
                        switch(tr("Double tap the middle to pause"), p.tapMiddle, icon = Icons.play, hue = Hue.green) { it.copy(tapMiddle = !it.tapMiddle) }
                        switch(tr("Hide everything in Shorts"), p.orders.cleanShorts, tr("The title, buttons and timeline go after a few seconds. A tap pauses and brings them back"), icon = eyeOff, hue = Hue.violet) { it.copy(orders = it.orders.copy(cleanShorts = !it.orders.cleanShorts)) }
                        switch(tr("Swipe sideways to seek"), p.swipeSeek, icon = Icons.rewind, hue = Hue.teal) { it.copy(swipeSeek = !it.swipeSeek) }
                        switch(tr("Hold for twice the speed"), p.holdFast, icon = Icons.speed, hue = Hue.teal) { it.copy(holdFast = !it.holdFast) }
                    }
                    // A computer's: what the mouse does, and every key the player answers (as asked on Discord: the keys weren't written anywhere).
                    Group.Keys -> {
                        heading(tr("Mouse"))
                        choice(tr("Hover or click for the controls"), listOf(false, true), p.clickControls, { if (it) tr("On a click") else tr("On hover") },
                            about = tr("On a click: a click shows or hides them, as a tap does on a phone, and the mouse can rest on the picture. Space plays and pauses, a double click fills the screen."), icon = Icons.options, hue = Hue.blue) { x -> set { it.copy(clickControls = x) } }
                        heading(tr("Keyboard shortcuts"))
                        val ctrl = if (store.platform.deviceName.startsWith("Mac")) "⌘" else tr("Ctrl")
                        val step = p.step.let { if (it < 60) tr("{1} seconds", it) else if (it == 60) tr("1 minute") else tr("{1} minutes", it / 60) }
                        playerKeys(ctrl, step, p.clickControls).forEach { (caps, what, note) -> item("key $what", SettingRow) { Pick(what, false, note = note, opens = false, trail = { KeyCaps(caps) }) {} } }
                    }
                }
            } } } }
        }
    }
}

/** How subtitles look: the same lines here and beside a playing video. */
fun LazyListScope.textLook(p: Prefs, store: Store) {
    fun set(f: (Prefs) -> Prefs) { store.setPrefs(f) }
    item("look size", SettingRow) { NumberDial(tr("Size"), p.size, 30..220, 10) { v -> set { it.copy(size = v) } } }
    item("look raise", SettingRow) { NumberDial(tr("Height"), p.raise, 0..40, 2) { v -> set { it.copy(raise = v) } } }
    item("look width", SettingRow) { NumberDial(tr("Width"), p.subtitles.width, 40..100, 5) { v -> set { it.copy(subtitles = it.subtitles.copy(width = v)) } } }
    item("look tint", SettingRow) { ColourLine(tr("Colour"), p.textColour) { v -> set { it.withText(v) } } }
    item("look solid", SettingRow) { NumberDial(tr("Opacity"), p.textSolid, 20..100, 10) { v -> set { it.copy(textSolid = v) } } }
    item("look edge", SettingRow) { Dial(tr("Edge"), Edge.entries, p.edge, { it.label }) { v -> set { it.copy(edge = v) } } }
    if (p.edge == Edge.Outline) item("look outline", SettingRow) { NumberDial(tr("Outline thickness"), p.outline, 50..400, 25) { v -> set { it.copy(subtitles = it.subtitles.copy(outline = v)) } } }
    if (p.edge != Edge.None) item("look edge tint", SettingRow) { ColourLine(tr("Edge colour"), p.edgeColour) { v -> set { it.copy(edgeRgb = v) } } }
    if (p.edge != Edge.None) item("look edge solid", SettingRow) { NumberDial(tr("Edge opacity"), p.edgeSolid, 10..100, 10) { v -> set { it.copy(edgeSolid = v) } } }
    item("look box", SettingRow) { NumberDial(tr("Background"), p.boxSolid, 0..100, 10, { if (it == 0) tr("None") else "$it%" }) { v -> set { it.copy(box = v) } } }
    if (p.boxSolid > 0) item("look box tint", SettingRow) { ColourLine(tr("Background colour"), p.boxColour) { v -> set { it.withBox(v) } } }
    item("look font", SettingRow) { Dial(tr("Letters"), subtitleLetters(store, p.font), p.font, { it.label }) { v -> set { it.copy(font = v) } } }
    item("look own font", SettingRow) { OwnFontRow(p, store) }
    item("look bold", SettingRow) { Pick(tr("Bold"), p.bold, value = if (p.bold) tr("On") else tr("Off")) { set { it.copy(bold = !it.bold) } } }
}

/** The letters of a subtitle as [p] has them, for what the app draws itself: StreamLah's own fonts, the person's own file where it is ready ([Store.subFont]). */
@Composable
internal fun subtitleFamily(p: Prefs): FontFamily {
    appLettersOf(p.font)?.let { l -> lettersOf(l)?.let { return it.second } }
    val store = LocalStore.current
    val file = store.subFont?.regular?.takeIf { p.font == Letters.Own }
    val own by produceState<FontFamily?>(null, file) { value = file?.let { f -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { store.platform.readBytes(f)?.let { subFontFamily(f, it) } } } }
    return own ?: when (p.font) { Letters.Serif -> FontFamily.Serif; Letters.Mono -> FontFamily.Monospace; else -> FontFamily.SansSerif }
}

/** The lower part of a picture, at two thirds of its size on a television. */
@Composable
private fun TextPreview(p: Prefs, modifier: Modifier) {
    val store = LocalStore.current
    LaunchedEffect(p.font, store.ownFont) { store.readySubFont(p.font) }
    val tall = 360
    val style = TextStyle(
        Color(p.textArgb), (tall * .0533f * p.size / 100).sp, if (p.bold) FontWeight.Bold else FontWeight.Normal,
        fontFamily = subtitleFamily(p),
        shadow = if (p.edge == Edge.Shadow) Shadow(Color(p.edgeArgb), Offset(3f, 3f), 4f) else null,
    )
    Box(modifier.fillMaxWidth().height(116.dp).background(remember { Brush.linearGradient(listOf(Color(0xFF34506A), Color(0xFF9A7B58), Color(0xFF22313F))) }, RoundedCornerShape(14.dp))) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth(p.subtitles.width.coerceIn(40, 100) / 100f).padding(bottom = (tall * p.raise / 100f).coerceAtMost(116f - 24f - tall * .06f * p.size / 100).coerceAtLeast(0f).dp), Alignment.BottomCenter) {
            Box(Modifier.background(Color(p.boxArgb)).padding(horizontal = 4.dp)) {
                val centred = style.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                if (p.edge == Edge.Outline) Txt(tr("This is how subtitles look"), centred.copy(color = Color(p.edgeArgb), drawStyle = Stroke(5f * p.outline / 100)))
                Txt(tr("This is how subtitles look"), centred)
            }
        }
    }
}

/** The letters of a subtitle as [p] would have them, for a picture this tall (a twentieth of its height at the usual size). */
internal fun subtitleStyle(p: Prefs, tall: Float, family: FontFamily) = TextStyle(
    Color(p.textArgb), (tall * .0533f * p.size / 100).sp, if (p.bold) FontWeight.Bold else FontWeight.Normal,
    fontFamily = family,
    shadow = if (p.edge == Edge.Shadow) Shadow(Color(p.edgeArgb), Offset(3f, 3f), 4f) else null,
    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
)

/** An outline as thick as the player's own: mpv's is 2.6 (at its usual thickness) on a 720 high picture, and grows with it; a stroke is half hidden under the letters, so twice that. */
internal fun outlinePx(p: Prefs, tallDp: Float, density: Float) = 2f * 2.6f * p.outline / 100f * tallDp * density / 720f

/** How far in from each side of a picture this wide a subtitle's lines keep: the 32 dp they always had, more where [SubtitleLook.width] keeps them to the middle. */
internal fun subtitleSides(p: Prefs, wide: androidx.compose.ui.unit.Dp) = maxOf(32.dp, wide * ((100 - p.subtitles.width.coerceIn(40, 100)) / 200f))

/** A subtitle line the app draws itself over the video (one translated as it plays), where and as the player would. */
@Composable
internal fun DrawnSubtitle(text: String, p: Prefs, modifier: Modifier) = BoxWithConstraints(modifier) {
    val tall = maxHeight.value
    val style = subtitleStyle(p, tall, subtitleFamily(p))
    val side = subtitleSides(p, maxWidth)
    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = (tall * (p.raise - 3).coerceAtLeast(0) / 100f).dp, start = side, end = side)
        .background(Color(p.boxArgb)).padding(horizontal = 4.dp)) {
        if (p.edge == Edge.Outline) Txt(text, style.copy(color = Color(p.edgeArgb), drawStyle = Stroke(outlinePx(p, tall, androidx.compose.ui.platform.LocalDensity.current.density))), maxLines = 4)
        Txt(text, style, maxLines = 4)
    }
}

/** The keys the player answers on a computer (see keys() in PlayerScreen): what is pressed, what it does, and a word more. */
internal fun playerKeys(ctrl: String, step: String, click: Boolean): List<Triple<List<String>, String, String?>> = listOf(
    Triple(listOf(tr("Space bar")), tr("Play or pause"), if (click) tr("Enter too") else tr("Enter too, or a click on the picture")),
    Triple(listOf("←", "→"), tr("Back or ahead"), tr("{1} at a time", step)),
    Triple(listOf("↑", "↓"), tr("Louder or quieter"), tr("The mouse wheel too")),
    Triple(listOf("M"), tr("Sound off or on"), null),
    Triple(listOf("F", "F11"), tr("Full screen"), tr("A double click too")),
    Triple(listOf(tr("Esc")), tr("Leave full screen, or go back"), null),
    Triple(listOf("N"), tr("Next episode"), null),
    Triple(listOf("+", "−", "0"), tr("Larger, smaller, or as it was"), tr("{1} and the mouse wheel too, about the mouse", ctrl)),
    Triple(listOf("L"), tr("Lock or unlock"), tr("Locked, the mouse and the other keys do nothing")),
    Triple(listOf("B"), tr("Bookmark, or remove it"), tr("The manga and novel readers too")),
)

/** Keys as they look on a keyboard: each in a small raised box. */
@Composable
internal fun KeyCaps(caps: List<String>) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    val type = LocalType.current
    for (c in caps) Box(Modifier.widthIn(min = 30.dp).height(30.dp).background(Ink.line, RoundedCornerShape(7.dp)).padding(horizontal = 9.dp), Alignment.Center) {
        Txt(c, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold, fontSize = 13.sp), maxLines = 1)
    }
}

/** The sizes offered, and the one [chosen] when others were (computers had 20, 100, 200, 400 and 800 MB): it goes on, so it shows. */
internal fun readAheadSizes(offered: List<Int>, chosen: Int) = if (chosen <= 0) offered else (offered + chosen).distinct().sorted()

/**
 * [l] tapped among the sound's languages: the first, the second beside it (in place of the second there was), or no longer chosen, the second then first.
 * A track's own name picked in the player ("Track 1") is no language and isn't among the cards: it gives way, else it stays the first
 * unseen and each language tapped takes the place of the one before (Du5ht, Discord).
 */
internal fun soundTapped(p: Prefs, l: String): Prefs {
    val now = soundLanguages(p).distinctBy(::languageOf)
    val next = if (now.any { languageOf(it) == l }) now.filter { languageOf(it) != l } else now.take(1) + l
    return p.copy(audio = next.getOrNull(0), audioToo = next.getOrNull(1), subtitles = p.subtitles.copy(knows = null))
}

/** While a video opens: the title's picture and logo, or straight into the player ([Orders.openingArt]); each drawn small above the switch. */
@Composable
internal fun OpeningChoice(art: Boolean, modifier: Modifier, set: (Boolean) -> Unit) {
    val type = LocalType.current; val name = tr("While a video opens")
    // A television shows little of the page at once under its preview: the pictures lower, so the whole line is seen.
    val low = LocalStore.current.platform.isTv
    Column(modifier.fillMaxWidth().foundHere(name).background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(if (low) 9.dp else 12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            SettingIcon(Icons.picture, Hue.violet)
            Column(Modifier.weight(1f)) { Txt(name, settingName(type)); Txt(tr("The title's picture, or straight into the player to choose a source as it loads"), settingNote(type), Modifier.padding(top = 3.dp), 4) }
        }
        Row(Modifier.fillMaxWidth().widthIn(max = 420.dp), Arrangement.spacedBy(10.dp)) { for (picture in listOf(true, false)) {
            val shape = RoundedCornerShape(12.dp)
            // The switch beneath is what a remote comes to; a finger or a mouse may press the picture as well.
            Box(Modifier.weight(1f).unfocused().pressable(12.dp) { set(picture) }.height(if (low) 46.dp else 84.dp).clip(shape)
                .background(if (picture) Brush.linearGradient(listOf(Color(0xFF15110E), Color(0xFF6B4526))) else SolidColor(Color.Black)).border(1.5.dp, if (art == picture) Ink.pandan else Ink.line, shape)) {
                if (picture) Box(Modifier.align(Alignment.BottomStart).padding(12.dp).size(58.dp, 11.dp).background(Color(0xFFDDA766), RoundedCornerShape(3.dp)))
                else {
                    val accent = Ink.pandan
                    Canvas(Modifier.align(Alignment.Center).offset(y = (-6).dp).size(if (low) 18.dp else 28.dp)) {
                        drawCircle(Color.White.copy(alpha = .22f), style = Stroke(3.dp.toPx())); drawArc(accent, -90f, 80f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Box(Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .3f), CircleShape))
                }
            }
        } }
        SlidingChoice(listOf(tr("Title's picture"), tr("Player")), if (art) 0 else 1, ground = Ink.well, quiet = true) { set(it == 0) }
    }
}
