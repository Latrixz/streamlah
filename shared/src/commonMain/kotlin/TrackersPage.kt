package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Trakt and the like: what is watched here is told there, for the profile in use. */
@Composable
fun TrackersPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val t = store.trackers
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    var pressed by remember { mutableStateOf<Tracker?>(null) }
    var said by remember { mutableStateOf<Outcome?>(null) }
    var invite by remember { mutableStateOf<Invite?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    /** The one whose token is being asked for. */
    var token by remember { mutableStateOf<Tracker?>(null) }
    val scope = rememberCoroutineScope()
    val edge = if (wide) 28.dp else 20.dp
    FirstFocus(first)
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; back.take() } } }
    fun stop() { job?.cancel(); job = null; invite = null; nav.closedSheet++ }
    fun enter(x: Tracker) {
        said = null; job?.cancel()
        job = scope.launch {
            val wrong = if (x.page) { if (store.platform.canSignIn) t.byPage(x) else tr("{1} can't be signed in to on this device yet", x.label) } else t.byCode(x) { invite = it }
            // Signed in after all (what went wrong came after): it is said as on, never as failing beside Connected.
            said = wrong?.takeIf { x !in t.logins }?.let(::bad) ?: good(tr("{1} is on. What you watch from now on is told there", x.label))
            invite = null; job = null; nav.closedSheet++
        }
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); SeeksFound(nav, barred); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped {
            item { SettingHead(Part.Trackers, nav, tr("Each profile has its own logins, and they stay on this device."), Modifier.padding(bottom = 10.dp)) }
            item {
                val on = Tracker.entries.filter { it in t.logins }
                StatusCard(
                    if (on.isEmpty()) tr("None connected yet") else tr("{1} of {2} connected", on.size, Tracker.entries.size) + " · " + on.joinToString(listComma()) { it.label },
                    if (on.isEmpty()) tr("Connect one, and what you watch here is marked there") else tr("What {1} watches here is marked there", store.profile.label),
                    if (on.isEmpty()) Health.Off else Health.Good, Modifier.padding(bottom = 6.dp),
                )
            }
            said?.let { s -> item { Said(s) } }
            heading(tr("Your trackers"))
            item {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cols = if (maxWidth < 560.dp) 1 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (row in Tracker.entries.chunked(cols)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                            for (x in row) TrackerCard(x, x in t.logins, pressed == x && job != null, t.logins[x]?.not.orEmpty(), t.told[x],
                                (if (x == Tracker.entries.first()) Modifier.focusRequester(first) else Modifier).then(if (pressed == x) Modifier.focusRequester(back) else Modifier).weight(1f).fillMaxHeight(),
                                choose = { k -> t.choose(x, k) }) {
                                pressed = x
                                if (x.client.isEmpty()) said = bad(tr("This build has no {1}", x.label))
                                else if (x in t.logins) nav.sheet = Sheet(x.label, tr("What is marked there stays."), listOf(tr("Stay signed in") to {}, tr("Sign out") to { t.signOut(x); Unit }))
                                else if (x == Tracker.MangaBaka) { said = null; token = x }
                                else enter(x)
                            }
                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            heading(tr("Manga"))
            item(contentType = SettingRow) {
                val on = store.prefs.orders.trackManga; val name = tr("Add saved manga to AniList"); val m = store.mangaTrack
                LaunchedEffect(store.profile.id) { m.load() }
                Pick(name, on, value = if (on) tr("On") else tr("Off"), lead = { SettingIcon(Icons.book, Hue.blue) }, noteLines = 12, note = when {
                    Tracker.AniList !in t.logins -> tr("Connect AniList first")
                    m.left > 0 && on -> tr("{1} added · {2} not found there · {3} left to check", m.kept.added.size, m.kept.missing.size, m.left)
                    on && m.kept.who != null -> tr("{1} added · {2} not found there", m.kept.added.size, m.kept.missing.size)
                    else -> tr("Those on none of your lists there go to Reading, at the last chapter you read, or to Plan to read. Only an exact name counts. NSFW ones are left out")
                }) { store.setPrefs { it.copy(orders = it.orders.copy(trackManga = !on)) }; store.trackManga() }
            }
            item { Fact("✓", tr("An episode or film counts as watched at nine tenths. Titles that can't be told apart for certain are left alone."), Modifier.padding(top = 12.dp)) }
            item { Fact("↺", tr("Your lists there show in Library, and what you are partway through comes to Keep watching.")) }
        } } }
        invite?.let { v -> InvitePanel(pressed?.label.orEmpty(), v, ::stop) }
        token?.let { x -> TokenPanel(x, BAKA_TOKENS, { token = null; nav.closedSheet++ }) { said = good(tr("{1} is on. What you read from now on is told there", x.label)); token = null; nav.closedSheet++ } }
    }
}

/** A tracker, as a card: its mark, what it knows, and Connect, or that it is connected and what it is sent. */
@Composable
private fun TrackerCard(x: Tracker, on: Boolean, waiting: Boolean, not: Set<Kindof>, /** What it was last told of, and when. */ told: Pair<Long, String>?, modifier: Modifier, choose: (Kindof) -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.background(Ink.raised, shape).border(1.dp, if (on) Ink.pandan.copy(alpha = .45f) else Ink.line, shape)) {
        Row(Modifier.fillMaxWidth().pressable(20.dp, inside = shape, onClick = onClick).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            TrackerLogo(x, 42.dp)
            Column(Modifier.weight(1f)) { Txt(x.label, settingName(type).copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), maxLines = 1); Txt(x.note, settingNote(type), Modifier.padding(top = 2.dp), 2) }
            if (on) ValuePill(tr("Connected"), true)
            else Box(Modifier.background(if (waiting) Ink.line else Ink.pandan, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp)) {
                Txt(if (waiting) tr("One moment") else tr("Connect"), type.small.copy(color = if (waiting) Ink.ivory else Ink.on, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 1)
            }
        }
        if (on && told != null) Row(Modifier.fillMaxWidth().parted(true, 14.dp).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = if (x.choices) 0.dp else 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(Ink.pandan, RoundedCornerShape(50)))
            Txt(tr("Last told: {1}, {2}", told.second, ago(LocalStore.current.platform.now() - told.first)), type.small, Modifier.weight(1f), 1)
        }
        // What it hears of, where it is told of more than anime.
        if (on && x.choices) Row(Modifier.fillMaxWidth().parted(true, 14.dp).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(tr("Send"), type.small)
            for (k in Kindof.entries) Chip(k.label, k !in not) { choose(k) }
        }
    }
}


/** A short line of what is so, after a sign: under a page's cards, for what used to be a grey paragraph. */
@Composable
internal fun Fact(sign: String, text: String, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(10.dp)) {
        Txt(sign, LocalType.current.small.copy(color = Ink.pandan, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 1)
        Txt(text, LocalType.current.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal, lineHeight = 17.sp), Modifier.weight(1f), 5)
    }

/** A tracker signed in to by a token the person makes on its [page]: where to make it, a field for it, and what came of it. */
@Composable
private fun BoxScope.TokenPanel(x: Tracker, page: String, onClose: () -> Unit, onDone: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current || store.platform.isTv
    val token = remember { TextFieldState() }; val first = remember { FocusRequester() }; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }; var wrong by remember { mutableStateOf<String?>(null) }
    if (!store.platform.hasTouch) LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    fun save() {
        val v = token.text.toString().trim()
        if (v.isEmpty()) { wrong = tr("It needs a token"); return }
        if (!busy) scope.launch { busy = true; wrong = null; try { wrong = store.trackers.byToken(x, v); if (wrong == null) onDone() } finally { busy = false } }
    }
    val short = page.removePrefix("https://")
    Box(Modifier.fillMaxSize().dimsPage().clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Column(Modifier.align(Alignment.Center).imePadding().padding(16.dp).widthIn(max = if (wide) 720.dp else 560.dp).panelled(RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }) {
        Row(Modifier.weight(1f, fill = false).then(if (store.platform.hasTouch) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(start = 24.dp, end = 24.dp, top = 24.dp), Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    TrackerLogo(x, 46.dp)
                    Column(Modifier.weight(1f)) { Txt(tr("Sign in to {1}", x.label), type.title, maxLines = 2); Txt(x.note, settingNote(type), Modifier.padding(top = 3.dp), 2) }
                }
                Txt(tr("Sign in on its page, make a token there and paste it here. It lasts a year."), settingNote(type), maxLines = 6)
                Field(token, tr("Token"), Modifier.focusRequester(first).fillMaxWidth(), ImeAction.Done, ground = Ink.base) { save() }
                if (busy) Txt(tr("Checking"), settingNote(type), maxLines = 1) else wrong?.let { Said(bad(it)) }
                if (!store.platform.isTv) Row(Modifier.fillMaxWidth().pressable(16.dp) { store.platform.openPage(page) }.background(Ink.base, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).background(Ink.line, RoundedCornerShape(10.dp)), Alignment.Center) { Icon(Icons.key, 16.dp, Ink.pandan) }
                    Column(Modifier.weight(1f)) { Txt(tr("Make a token"), settingName(type), maxLines = 2); Txt(short, settingNote(type), maxLines = 2) }
                    Icon(Icons.forward, 16.dp, Ink.mute)
                }
            }
            if (wide) Column(Modifier.width(172.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                QrPicture(page, 156.dp)
                Txt(short, type.small.copy(textAlign = TextAlign.Center), maxLines = 3)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 20.dp).parted(true, 0.dp).padding(horizontal = 24.dp, vertical = 16.dp).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(10.dp, Alignment.End), Alignment.CenterVertically) {
            Button(tr("Close"), look = Look.Quiet, onClick = onClose)
            Button(if (busy) tr("Checking") else tr("Connect"), look = Look.Primary) { save() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.InvitePanel(name: String, v: Invite, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    Box(Modifier.fillMaxSize().dimsPage().clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    // Where there is a clipboard (not on a television), the code copies: by its button, or by a touch on the code itself.
    val copies = !store.platform.isTv
    var copied by remember(v.code) { mutableStateOf(false) }
    fun copy() { if (store.platform.copy(v.code)) copied = true else store.notice = tr("It couldn't be copied") }
    // A touch on the panel stays on it: only the dark around it closes it.
    Row(Modifier.align(Alignment.Center).padding(16.dp).widthIn(max = 640.dp).panelled(RoundedCornerShape(26.dp)).focusProperties { canFocus = false }.clickable(null, null) {}.padding(28.dp).keepsFocus(), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
        if (wide || store.platform.isTv) QrPicture(v.page, 184.dp)
        Column(Modifier.weight(1f, fill = false), Arrangement.spacedBy(10.dp)) {
            Txt(tr("Sign in to {1}", name), type.title)
            Txt(tr("Scan this with a phone, or open {1}, and enter", v.page.removePrefix("https://").removePrefix("www.")), type.small, maxLines = 3)
            Txt(v.code, type.hero.copy(color = Ink.pandan, textAlign = TextAlign.Start), if (copies) Modifier.focusProperties { canFocus = false }.clickable(null, null) { copy() } else Modifier)
            FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
                Button(tr("Close"), look = Look.Primary, modifier = Modifier.focusRequester(first), onClick = onClose)
                if (copies) Button(tr("Copy code"), Icons.copy) { copy() }
                if (copies) Button(tr("Open the page")) { store.platform.openPage(v.page) }
            }
            Txt(if (copied) tr("Code copied") else tr("Waiting for you"), type.small)
        }
    }
}
