package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// Profile → Frames: every frame and moving picture there is, the profile's and the rest, how each is got and how far along it is;
// a frame's details; and the card that tells of one just got. The frames themselves are drawn in FrameArt.kt.

/** Where tips go: the owner's Buy Me a Coffee. */
private const val TIP_PAGE = "https://buymeacoffee.com/latrixz"

private fun Rarity.hue() = when (this) { Rarity.Common -> Color(0xFF8A8D96); Rarity.Epic -> Color(0xFFC08CFF); Rarity.Legendary -> Color(0xFFFFB14A); Rarity.Mythic -> Color(0xFFFF7EA0); Rarity.Team -> Color(0xFFDDFB7C) }

/** Which frames the page shows. */
private enum class FrameFilter(val word: String) { All("All"), Yours("Yours"), Ranks("Ranks"), Listening("Listening"), Seasons("Seasons"), Deeds("Things you do"), Supporters("Supporters"), Pictures("Moving pictures"), Team("Streamlah team");
    val label get() = tr(word)
    fun shows(k: FrameKind, got: Boolean) = when (this) { All -> true; Yours -> got; Ranks -> k.group == FrameGroup.Ranks; Listening -> k.group == FrameGroup.Listening; Seasons -> k.group == FrameGroup.Seasons; Deeds -> k.group == FrameGroup.Deeds
        Supporters -> k.group == FrameGroup.Supporters; Pictures -> k.group == FrameGroup.Pictures; Team -> k.group == FrameGroup.Team } }
fun frameFilterWords() = FrameFilter.entries.map { it.word }

/** How far along [k] is, said short: "214 / 500 h", "Opens in 10 days", or that it is the profile's. */
fun FrameKind.status(f: FrameFacts, got: Boolean, today: Int): String {
    val s = season
    return when {
        got && s != null -> f.firstYear(s)?.let { tr("Got in {1}", it) } ?: tr("Yours")
        got -> tr("Yours")
        team -> tr("Team only")
        s != null -> s.nextFrom(today)?.let { r -> if (today in r) tr("On now") else if (r.first - today == 1) tr("Opens tomorrow") else tr("Opens in {1} days", r.first - today) } ?: s.label
        measure == Measure.DayOne -> tr("No longer given")
        measure == Measure.Hours || measure == Measure.Heard -> tr("{1} / {2} h", minOf(f.count(this), need), groupedNumber(need))
        else -> tr("{1} / {2}", minOf(f.count(this), need), need)
    }
}

/** A frame shown on the profile's own picture. */
@Composable
fun FramePreview(me: Profile, k: FrameKind, size: Dp, moving: Boolean) =
    // A picture alone, without the frame worn: else a picture's card and the worn frame's card, each with what the other has on, looked alike.
    if (k.picture) Avatar(me.avatar, size, picture = k.id, moving = moving, own = true)
    else Avatar(me.avatar, size, photo = me.photo, frame = k.id, picture = LocalStore.current.frames.look().shownPicture, moving = moving, own = true, grand = moving)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FramesPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val me = store.profile; val look = store.frames.look(); val facts = store.frames.facts()
    val today = localDay(store.platform.now())
    var filter by remember { mutableStateOf(FrameFilter.All) }
    var open by remember { mutableStateOf<FrameKind?>(null) }
    // What was new is new while the page is open; looked at, it isn't when it opens again.
    val newOnes = remember { frameKinds.filter { look.isNew(it.id) }.map { it.id }.toSet() }
    LaunchedEffect(Unit) { store.frames.opened(); store.frames.tips(now = true); store.frames.earn() }
    val edge = if (wide) 40.dp else 20.dp
    // What anyone can get: team frames aren't counted.
    val got = earnableKinds.count { it.id in look.earned }; val all = earnableKinds.size
    Box(Modifier.fillMaxSize().ground()) {
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(top = 16.dp, bottom = 120.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                BackKey(nav)
                Txt(tr("Frames"), type.title, Modifier.weight(1f))
                Txt(tr("{1} of {2}", got, all), type.label.copy(color = Ink.pandan))
            }
            // Got so far, as a bar.
            Box(Modifier.padding(horizontal = edge, vertical = 12.dp).fillMaxWidth().height(6.dp).background(Ink.line, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(got.toFloat() / all).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(3.dp)))
            }
            // What is worn now.
            Row(Modifier.padding(horizontal = edge, vertical = 8.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                Box(Modifier.padding(18.dp)) { Avatar(me, if (wide) 112.dp else 92.dp, moving = true, own = true) }
                Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    Txt(me.label, type.row, maxLines = 2)
                    Txt(frameKind(look.shownFrame)?.let { tr("Wearing {1}", it.label) } ?: tr("No frame"), type.body)
                    if (look.shownFrame != null) Txt(tr("Take it off"), type.small.copy(color = Ink.pandan), Modifier.pressable(8.dp) { store.frames.wear("") }.padding(vertical = 4.dp))
                }
            }
            // Which to show.
            // The margins inside what scrolls, with room above and below: a pill's ring under the mouse shows whole, the last one's too.
            Row(Modifier.padding(top = 2.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = edge, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                for (f in FrameFilter.entries) Chip(f.label, f == filter) { filter = f }
            }
            for (g in FrameGroup.entries) {
                val kinds = frameKinds.filter { it.group == g && filter.shows(it, it.id in look.earned) }
                if (kinds.isEmpty()) continue
                Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
                    Txt(capitals(g.label), type.small.copy(letterSpacing = 1.sp), Modifier.weight(1f))
                    when (g) {
                        FrameGroup.Ranks -> Txt(tr("{1} hours watched", groupedNumber(facts.hours)), type.small)
                        FrameGroup.Listening -> Txt(tr("{1} hours listened", groupedNumber(facts.heard)), type.small)
                        FrameGroup.Seasons -> Txt(tr("Back every year"), type.small)
                        FrameGroup.Team -> Txt(tr("Team only"), type.small)
                        else -> {}
                    }
                }
                // As many tiles to a row as fit at their narrowest, widened to fill it: no room left over at the right.
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = edge - 4.dp)) {
                    val gap = 10.dp; val least = if (wide) 132.dp else 104.dp
                    val across = ((maxWidth + gap) / (least + gap)).toInt().coerceAtLeast(1)
                    val width = (maxWidth - gap * (across - 1)) / across - 1.dp // a pixel spare, as each is rounded
                    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap), Arrangement.spacedBy(gap), maxItemsInEachRow = across) {
                        for (k in kinds) FrameTile(me, k, facts, look, k.id in newOnes, today, width, Modifier.fillMaxRowHeight()) { open = k }
                    }
                }
                if (g == FrameGroup.Supporters && (filter == FrameFilter.All || filter == FrameFilter.Supporters)) SupportBox(Modifier.padding(start = edge, end = edge, top = 12.dp), wide)
            }
        }
        open?.let { k -> FrameDetails(me, k, facts, look, today, wide) { open = null } }
    }
}

@Composable
private fun FrameTile(me: Profile, k: FrameKind, facts: FrameFacts, look: FrameLook, new: Boolean, today: Int, width: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val got = k.id in look.earned
    val worn = look.shownFrame == k.id || look.shownPicture == k.id
    Column(modifier.width(width).heightIn(min = 156.dp).pressable(16.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(16.dp))
        .border(2.dp, if (worn) Ink.pandan else Color.Transparent, RoundedCornerShape(16.dp)).padding(horizontal = 6.dp, vertical = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(16.dp)) {
            Box(Modifier.align(Alignment.TopStart).size(8.dp).background(k.rarity.hue(), CircleShape))
            when {
                worn -> Txt(tr("On"), type.small.copy(color = Ink.on, fontSize = 10.sp), Modifier.align(Alignment.TopEnd).background(Ink.pandan, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
                new -> Txt(tr("New"), type.small.copy(color = Color(0xFF0B0C0F), fontSize = 10.sp), Modifier.align(Alignment.TopEnd).background(Color(0xFFFFB14A), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
                !got -> Icon(Icons.lock, 14.dp, Ink.mute, Modifier.align(Alignment.TopEnd))
            }
        }
        Box(Modifier.padding(vertical = 6.dp).alpha(if (got) 1f else .6f), Alignment.Center) { FramePreview(me, k, 56.dp, false) }
        Txt(k.label, type.label.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth(), 2)
        // What is under the name sits at the foot, so the lines of a row's tiles, all as tall as its tallest, are level.
        Spacer(Modifier.weight(1f))
        val c = facts.count(k)
        // The bar's room is kept where there is none, so tiles with and without one are as tall.
        val bar = !got && k.need > 1 && c > 0
        Box(Modifier.padding(top = 2.dp).width(64.dp).height(4.dp).background(if (bar) Ink.line else Color.Transparent, RoundedCornerShape(2.dp))) {
            if (bar) Box(Modifier.fillMaxWidth((c.toFloat() / k.need).coerceIn(0f, 1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp))) }
        Txt(k.status(facts, got, today), type.small.copy(fontSize = 11.sp, textAlign = TextAlign.Center, color = if (!got && k.season != null && k.season.nextFrom(today)?.let { today in it || it.first - today <= 14 } == true) Color(0xFFFFB14A) else Ink.mute), Modifier.fillMaxWidth(), 2)
    }
}

/** A frame's details: big and moving on the profile's picture, how it is got, how far along, and wearing it. */
@Composable
private fun BoxScope.FrameDetails(me: Profile, k: FrameKind, facts: FrameFacts, look: FrameLook, today: Int, wide: Boolean, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    store.platform.BackHandler(true, onClose)
    val got = k.id in look.earned
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(k.id) { first.take() }
    Box(Modifier.matchParentSize().background(Color(0xB3000000)).clickable(null, null, onClick = onClose))
    Column(Modifier.align(if (wide) Alignment.Center else Alignment.BottomCenter).widthIn(max = 460.dp).fillMaxWidth()
        .background(Ink.raised, if (wide) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).clickable(null, null) {}
        // Above the keyboard while the tips' email is typed, and scrolled where it is taller than what is left.
        .navigationBarsPadding().imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 36.dp, bottom = 28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box(Modifier.padding(36.dp), Alignment.Center) { FramePreview(me, k, if (k.team) 96.dp else 120.dp, true) }
        Txt(capitals(k.rarity.label), type.small.copy(color = k.rarity.hue(), letterSpacing = 1.2.sp), Modifier.background(k.rarity.hue().copy(alpha = .15f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 3.dp))
        Txt(k.label, type.title.copy(textAlign = TextAlign.Center), maxLines = 2)
        Txt(k.how, type.body.copy(textAlign = TextAlign.Center), maxLines = 3)
        val c = facts.count(k)
        if (!got && k.need > 1) Column(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(6.dp)) {
            Row { Txt(tr("Your progress"), type.label, Modifier.weight(1f)); Txt(if (k.measure == Measure.Hours || k.measure == Measure.Heard) tr("{1} of {2} hours", groupedNumber(minOf(c, k.need)), groupedNumber(k.need)) else tr("{1} of {2}", minOf(c, k.need), k.need), type.label.copy(color = Ink.pandan)) }
            Box(Modifier.fillMaxWidth().height(10.dp).background(Ink.line, RoundedCornerShape(5.dp))) {
                Box(Modifier.fillMaxWidth((c.toFloat() / k.need).coerceIn(0f, 1f)).fillMaxHeight().background(Brush.horizontalGradient(listOf(Ink.pandan.copy(alpha = .7f), Ink.pandan)), RoundedCornerShape(5.dp))) }
        }
        val note = when {
            got -> k.season?.let { s -> facts.firstYear(s)?.let { tr("Got in {1}", it) } } ?: look.earned[k.id]?.let { tr("Got on {1}", dayText(localDay(it))) }
            k.measure == Measure.Days || k.measure == Measure.Nights -> tr("Any day counts. No streak needed")
            k.measure == Measure.Heard -> tr("Music, radio and audiobooks count")
            k.season != null -> k.season.nextFrom(today)?.let { r -> if (today in r) tr("On now: it comes within a minute") else tr("Next: {1} to {2}", dayText(r.first), dayText(r.last)) }
            k.measure == Measure.Tips -> tr("Tips keep Streamlah going. Thank you!")
            k.team -> tr("Only those the Streamlah team names wear it, and everyone sees it's real.")
            else -> null
        }
        note?.let { Txt(it, type.small.copy(textAlign = TextAlign.Center), Modifier.padding(top = 4.dp), 2) }
        Spacer(Modifier.height(8.dp))
        val m = Modifier.fillMaxWidth().focusRequester(first)
        when {
            got && k.picture -> if (look.shownPicture == k.id) Button(tr("Use my own picture"), null, Look.Plain, m) { store.frames.wearPicture(null) }
                else Button(tr("Use this picture"), null, Look.Primary, m) { store.frames.wearPicture(k.id); onClose() }
            got -> if (look.shownFrame == k.id) Button(tr("Take it off"), null, Look.Plain, m) { store.frames.wear("") }
                else Button(tr("Wear it"), null, Look.Primary, m) { store.frames.wear(k.id); onClose() }
            k.measure == Measure.Tips -> SupportBox(m)
            else -> Button(tr("Close"), null, Look.Plain, m) { onClose() }
        }
    }
}

/** A day, as "20 Dec 2026". */
fun dayText(day: Int): String { val (y, m, d) = civil(day); return tr("{1} {2} {3}", d, monthWord(m), y) }
private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
fun monthWords() = months
private fun monthWord(m: Int) = tr(months[m - 1])

/** Supporting StreamLah: the page for tips, the code that brings a tip to this profile, and tips made before, by their email. */
@Composable
fun SupportBox(modifier: Modifier = Modifier, wide: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf<String?>(null) }; var said by remember { mutableStateOf<String?>(null) }
    var claiming by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    val email = remember { TextFieldState() }
    LaunchedEffect(Unit) { code = store.friends.tipCode().first }
    val words: @Composable ColumnScope.() -> Unit = {
        Txt(tr("Support Streamlah"), type.row)
        Txt(tr("A tip gets you the Supporter frame, and three get you Seraph. Put your code in the tip's message so it comes to this profile."), type.body, maxLines = 5)
    }
    val acts: @Composable ColumnScope.() -> Unit = {
        code?.let { Row(Modifier.fillMaxWidth().background(Ink.base, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(tr("Your code"), type.small, Modifier.weight(1f)); Txt(it, type.row.copy(color = Ink.pandan, letterSpacing = 1.5.sp)) } }
        Button(tr("Open the tip page"), Icons.coffee, Look.Primary, Modifier.fillMaxWidth()) { store.platform.openPage(TIP_PAGE) }
        if (!claiming) Txt(tr("Already tipped? Use the email you tipped with"), type.small.copy(color = Ink.pandan), Modifier.pressable(8.dp) { claiming = true }.padding(vertical = 4.dp), 2)
        else {
            Field(email, tr("Email"), Modifier.fillMaxWidth(), ImeAction.Done) {}
            Button(if (busy) tr("Checking…") else tr("Check my tips"), null, Look.Plain, Modifier.fillMaxWidth(), enabled = !busy) {
                busy = true
                scope.launch {
                    val (n, e) = store.friends.claimTips(email.text.toString())
                    said = e ?: tr("Tips found: {1}", n ?: 0)
                    if (n != null) { store.frames.tips(now = true); store.frames.earn() }
                    busy = false
                }
            }
            Txt(tr("Only a scrambled form of the email is kept, to match it with tips."), type.small, maxLines = 3)
        }
        said?.let { Txt(it, type.small.copy(color = Ink.ivory), Modifier.seenWhileTyping(it), 3) }
    }
    val box = Modifier.background(Ink.raised, RoundedCornerShape(18.dp)).border(1.dp, Ink.line, RoundedCornerShape(18.dp))
    // On a computer or TV, wide as the page, a banner of no more than a phone's two widths: what it is on the left, the code and the buttons on the right.
    if (wide) Row(modifier.widthIn(max = 820.dp).fillMaxWidth().then(box).padding(20.dp), Arrangement.spacedBy(24.dp), Alignment.Top) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp), content = words)
        Column(Modifier.width(300.dp), Arrangement.spacedBy(10.dp), content = acts)
    }
    else Column(modifier.fillMaxWidth().then(box).padding(16.dp), Arrangement.spacedBy(10.dp)) { words(); acts() }
}

/** A frame just got: told once (on any device), not while a video plays; several, one after the other. */
@Composable
fun BoxScope.NewFrameCard(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    // With sync on, not before what the other devices told of has come (a new device told again of them all).
    if (store.sync.on && !store.framesHeard) return
    val untold = store.frames.untold
    val k = untold.firstOrNull() ?: return
    val me = store.profile; val look = store.frames.look()
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(k.id) { first.take() }
    fun later() = store.frames.told(listOf(k.id))
    store.platform.BackHandler(true) { later() }
    Box(Modifier.matchParentSize().background(Brush.radialGradient(listOf(Color(0x40FFC850), Color(0xEB060709)))).clickable(null, null) {})
    Column(Modifier.align(Alignment.Center).padding(20.dp).widthIn(max = 420.dp).fillMaxWidth().background(Ink.panel, RoundedCornerShape(28.dp)).border(1.dp, Ink.line, RoundedCornerShape(28.dp))
        .padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 22.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        if (untold.size > 1) Txt(tr("{1} of {2}", 1, untold.size), type.small, Modifier.align(Alignment.End))
        Box(Modifier.padding(40.dp), Alignment.Center) { FramePreview(me, k, if (k.team) 104.dp else 132.dp, true) }
        Txt(capitals(if (k.picture) tr("New moving picture") else tr("New frame")), type.small.copy(color = Color(0xFFFFB14A), letterSpacing = 1.6.sp))
        Txt(k.label, type.hero.copy(textAlign = TextAlign.Center), maxLines = 2)
        Txt(if (store.frames.putOn == k.id) tr("You're now wearing it.") else "✓ " + k.how, type.body.copy(textAlign = TextAlign.Center), maxLines = 3)
        Spacer(Modifier.height(10.dp))
        val m = Modifier.fillMaxWidth().focusRequester(first)
        when {
            k.picture && look.shownPicture != k.id -> Button(tr("Use this picture"), null, Look.Primary, m) { store.frames.wearPicture(k.id); later() }
            !k.picture && look.shownFrame != k.id -> Button(tr("Wear it"), null, Look.Primary, m) { store.frames.wear(k.id); later() }
            else -> Button(tr("Nice"), null, Look.Primary, m) { later() }
        }
        Button(if (store.frames.putOn == k.id) tr("Choose another") else tr("Later"), null, Look.Plain, Modifier.fillMaxWidth()) {
            if (store.frames.putOn == k.id) { store.frames.told(untold.map { it.id }); nav.push(Screen.Frames) } else later() }
        Txt(tr("See all frames"), type.small.copy(color = Ink.pandan), Modifier.padding(top = 6.dp).pressable(8.dp) { store.frames.told(untold.map { it.id }); nav.push(Screen.Frames) }.padding(6.dp))
        // What comes next, of the ranks.
        if (k.group == FrameGroup.Ranks) ranks.getOrNull(rankOf(k.id) + 1)?.let { n -> Txt(tr("Next: {1}, {2}", n.label, n.how), type.small, maxLines = 2) }
    }
}
