package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Planning a watch party for later: what (given, or chosen from Keep watching and My list), when (a few times to choose from,
 * moved by half hours), and which friends; each is asked in their chat and answers Going, Maybe or Can't.
 */
@Composable
fun PlanPartyPage(nav: Nav, given: SentTitle?, with: String?) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val friends = store.friends
    val scope = rememberCoroutineScope()
    val now = remember { store.platform.now() }
    val choices = remember(store.saved.history, store.saved.library) { (store.saved.history.sortedByDescending { it.at }.map { it.title } + store.saved.library).distinctBy { it.name.trim().lowercase() }
        .filter { it.type != "Live" }.take(20).map { SentTitle(it.name, it.url, it.source, it.poster, it.type, it.year) } }
    var title by remember { mutableStateOf(given ?: choices.firstOrNull()) }
    LaunchedEffect(choices) { if (title == null) title = choices.firstOrNull() }
    // Times from now: in half an hour, at the next 9 pm (here), and tomorrow's.
    val times = remember { val off = zoneOffsetMs(now); val day = 86_400_000L; val startOfDay = (now + off).floorDiv(day) * day - off
        val nine = startOfDay + 21 * 3_600_000L; val half = ((now + 30 * 60_000L) / (15 * 60_000L) + 1) * (15 * 60_000L)
        listOf(half, if (nine > now + 20 * 60_000L) nine else nine + day, (if (nine > now + 20 * 60_000L) nine else nine + day) + day).distinct() }
    var at by remember { mutableStateOf(times[1]) }
    var who by remember { mutableStateOf(listOfNotNull(with).toSet()) }
    var working by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Outcome?>(null) }
    val edge = if (wide) 28.dp else 20.dp
    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(680.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(14.dp) {
        item { PageName(tr("Plan a watch party"), nav) }
        // What.
        item { Head(tr("What")) }
        if (given != null || choices.isEmpty()) item { title?.let { SentCard(nav, it, true) } ?: Txt(tr("Add something to My list first"), type.small) }
        else item { Margins(middle.side, middle.side) { LazyRow(contentPadding = PaddingValues(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(choices.size) { i -> val t = choices[i]; val on = t == title
                val lift = rememberCardLift()
                Column(Modifier.width(100.dp).pressable(12.dp, picture = lift) { title = t }, Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.lifted(lift, 12.dp).border(if (on) 3.dp else 0.dp, if (on) Ink.pandan else Ink.line, RoundedCornerShape(12.dp)).padding(if (on) 3.dp else 0.dp)) { Poster(Title(t.name, t.url, t.source, t.poster, type = t.type), if (on) 94.dp else 100.dp, if (on) 136.dp else 144.dp) }
                    Txt(t.name, type.small.copy(color = if (on) Ink.pandan else Ink.ivory), maxLines = 2)
                }
            }
        } } }
        // When.
        item { Head(tr("When")) }
        item { Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(16.dp), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Round(Icons.less, tr("Earlier")) { at = maxOf(now + 5 * 60_000L, at - 30 * 60_000L) }
                Txt(whenText(at, now).let { if ((at + zoneOffsetMs(at)).floorDiv(86_400_000L) == (now + zoneOffsetMs(now)).floorDiv(86_400_000L)) tr("Today") + " · " + it else it }, type.title.copy(fontSize = 22.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.weight(1f), 1)
                Round(Icons.plus, tr("Later")) { at += 30 * 60_000L }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                // Named by their day here: soon, tonight, tomorrow, or the date.
                fun day(t: Long) = (t + zoneOffsetMs(t)).floorDiv(86_400_000L) - (now + zoneOffsetMs(now)).floorDiv(86_400_000L)
                for ((i, t) in times.withIndex()) Box(Modifier.weight(1f)) { Chip(when { i == 0 -> tr("Soon"); day(t) == 0L -> tr("Tonight"); day(t) == 1L -> tr("Tomorrow")
                    else -> tr("In {1} days", day(t)) }, at == t, Modifier.fillMaxWidth()) { at = t } }
            }
        } }
        // Who.
        item { Head(tr("Who")) }
        val all = friends.book().friends
        if (all.isEmpty()) item { Txt(tr("Add friends from your profile's page, then send them what you like."), type.small, maxLines = 3) }
        for (c in all) item(key = "w" + c.key) { val on = c.key in who
            Row(Modifier.fillMaxWidth().pressable(18.dp) { who = if (on) who - c.key else who + c.key }.background(Ink.raised, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                FriendFace(c, 40.dp); Txt(c.label, type.label, Modifier.weight(1f), 1)
                Box(Modifier.size(26.dp).background(if (on) Ink.pandan else Ink.base, CircleShape).border(1.dp, if (on) Ink.pandan else Ink.line, CircleShape), Alignment.Center) { if (on) Icon(Icons.check, 14.dp, Ink.base) }
            }
        }
        said?.let { s -> item { Said(s) } }
        item { Button(if (working) tr("One moment") else if (who.isEmpty()) tr("Choose friends") else tr("Ask {1} friends", who.size), Icons.people, Look.Primary, Modifier.fillMaxWidth().padding(top = 10.dp), enabled = !working && who.isNotEmpty() && title != null) {
            val t = title ?: return@Button
            scope.launch { working = true; try {
                val e = friends.plan(t, at, all.filter { it.key in who })
                if (e != null) said = bad(e) else { store.notice = tr("{1} planned for {2}", t.name, whenText(at, store.platform.now())); nav.pop() }
            } finally { working = false } }
        } }
    } } } }
}

@Composable
private fun Head(name: String) = Txt(name.uppercase(), LocalType.current.small.copy(fontSize = 11.sp, letterSpacing = 1.1.sp), Modifier.padding(start = 6.dp, top = 14.dp))

@Composable
private fun Round(icon: androidx.compose.ui.graphics.vector.ImageVector, what: String, size: Dp = 42.dp, onClick: () -> Unit) =
    Box(Modifier.pressable(size / 2, onClick = onClick).semantics { contentDescription = what }.size(size).background(Ink.base, CircleShape), Alignment.Center) { Icon(icon, 18.dp, Ink.ivory) }
