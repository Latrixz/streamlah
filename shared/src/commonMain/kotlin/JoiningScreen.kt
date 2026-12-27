package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A step of what comes on joining: still to come, coming, here, or failed. */
enum class JoinStage { Waiting, Coming, Done, Failed }

/**
 * A device that has just joined sync: what comes from the others is shown coming (profiles, what was watched and kept,
 * settings and keys, then extensions, installed here), and then who's watching is asked, so that a profile with a PIN
 * or a password isn't simply opened, and Home doesn't ask for extensions that are still on their way.
 */
@Composable
fun JoiningScreen(nav: Nav) {
    val store = LocalStore.current
    val sync = store.sync; val scope = rememberCoroutineScope()
    sync.asking?.let { a ->
        store.platform.BackHandler(true) { sync.notNow() }
        return JoinQuestion(a.more, a.mine, if (store.platform.isTv) null else { -> sync.notNow() }) { sync.answer(it) }
    }
    // The first turn of sync after joining: everything here goes up, everything there comes down.
    val data = when { sync.busy || sync.state.lastAt == 0L && sync.error == null -> JoinStage.Coming; sync.error != null -> JoinStage.Failed; else -> JoinStage.Done }
    var kit by remember { mutableStateOf(JoinStage.Waiting) }
    LaunchedEffect(data) {
        if (data != JoinStage.Done || kit == JoinStage.Done) return@LaunchedEffect
        kit = JoinStage.Coming
        // Sync's turn starts bringing them too: this waits for that, and for one more for what came meanwhile.
        runCatching { store.takeKit() }
        delay(300); while (store.kitTaking) delay(200)
        kit = JoinStage.Done
    }
    JoiningLook(data, kit, store.profiles.size, sync.came.titles, store.kitStep, store.saved.installed.size, sync.error, store.profiles.size == 1 && !store.profiles[0].locked,
        own = store.saved.run { installed.size + addons.size + nuvio.size }.takeIf { SyncPart.Sources in sync.state.off },
        again = { scope.launch { sync.run() } }) { nav.stack.clear(); nav.tab = Tab.Home; store.joined() }
}

/** What [JoiningScreen] shows: how the data and the extensions stand, what came of them, and the way on ([go]). [own]: how many this device keeps for itself, extensions left out of sync. */
@Composable
fun JoiningLook(data: JoinStage, kit: JoinStage, profiles: Int, titles: Int, step: Triple<String, Int, Int>?, extensions: Int, error: String?, straightIn: Boolean, own: Int? = null, again: () -> Unit, go: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val done = data == JoinStage.Done && kit == JoinStage.Done
    val ahead = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(done, data) { ahead.take() }
    Box(Modifier.fillMaxSize().ground()) {
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(24.dp), Arrangement.spacedBy(28.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 520.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                Txt(if (done) tr("Everything is here") else tr("Bringing everything over"), type.hero.copy(textAlign = TextAlign.Center), maxLines = 3)
                Txt(if (done) tr("Next, choose who's watching.") else if (own != null) tr("Your profiles and what you watch, from your other devices.") else if (kit == JoinStage.Coming) tr("You can start watching while they install.")
                    else tr("Your profiles, what you watch and your extensions, from your other devices."), type.body.copy(textAlign = TextAlign.Center), maxLines = 4)
            }
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 8.dp)) {
                JoinStep(Icons.cloud, tr("Joined your devices"), null, JoinStage.Done)
                JoinStep(Icons.people, tr("Profiles"), if (data == JoinStage.Done) counted(profiles, "profile") else null, data)
                JoinStep(Icons.film, tr("Watching and My list"), titles.takeIf { it > 0 }?.let { counted(it, "title") }, data)
                JoinStep(Icons.settings, if (own != null) tr("Settings") else tr("Settings and keys"), null, data)
                if (own != null) JoinStep(Icons.puzzle, tr("Extensions"), if (own > 0) tr("This device keeps its own {1}", own) else null, JoinStage.Done, last = true, instead = tr("Not synced"))
                else JoinStep(Icons.puzzle, tr("Extensions"), when {
                    kit == JoinStage.Coming && step != null -> tr("Installing {1}, {2} of {3}", step.first, step.second, step.third)
                    kit == JoinStage.Done -> counted(extensions, "extension")
                    else -> null
                }, if (data == JoinStage.Failed) JoinStage.Waiting else kit, last = true)
            }
            error?.takeIf { data == JoinStage.Failed }?.let { Txt(it, type.body.copy(color = Ink.ivory, textAlign = TextAlign.Center), Modifier.widthIn(max = 520.dp), maxLines = 3) }
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                when {
                    done -> Button(if (straightIn) tr("Continue") else tr("Choose who's watching"), look = Look.Primary, modifier = Modifier.focusRequester(ahead).then(if (wide) Modifier else Modifier.fillMaxWidth())) { go() }
                    data == JoinStage.Failed -> {
                        Button(tr("Try again"), look = Look.Primary, modifier = Modifier.focusRequester(ahead).then(if (wide) Modifier else Modifier.fillMaxWidth())) { again() }
                        Button(tr("Continue in the background"), look = Look.Quiet) { go() }
                    }
                    else -> Button(tr("Continue in the background"), look = Look.Quiet, modifier = Modifier.focusRequester(ahead)) { go() }
                }
            }
        }
        Logo(if (wide) 44.dp else 36.dp, Modifier.clearOfTop().padding(start = if (wide) 28.dp else 12.dp, top = if (wide) 20.dp else 10.dp))
    }
}

/**
 * Asked before a device with extensions of its own joins others that have more ([Sync.asking]): put together, or its own kept and
 * extensions left out of sync here. [answer] is told true for the first. [leave] gives the way out a sign, where there is no Back key.
 * A phone has one card saying what each does, with the buttons always in sight beneath; wider, a card each, side by side.
 */
@Composable
fun JoinQuestion(more: List<JoinExt>, mine: List<JoinExt>, leave: (() -> Unit)?, answer: (Boolean) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val add = if (more.size == 1) tr("Add {1} extension", 1) else tr("Add {1} extensions", more.size)
    val keep = tr("Keep only my {1}", mine.size)
    val both = tr("All your devices have the same {1} extensions, and stay the same from now on.", more.size + mine.size)
    val alone = tr("Extensions, add-ons, websites, media servers and sign-ins stop syncing on this device. Your others don't change.")
    val later = tr("You can change this later in {1}", listOf(tr("Settings"), tr("Sync"), tr("What syncs")).joinToString(" › "))
    val lacks = tr("Your other devices have {1} that this one doesn't.", more.size)
    BoxWithConstraints(Modifier.fillMaxSize().ground()) {
        val small = !wide && maxHeight < 700.dp
        // A television's 540: the heading a little smaller, so that long languages keep clear of the logo.
        val head = if (wide && maxHeight < 620.dp) type.hero.copy(fontSize = 30.sp, lineHeight = 34.sp) else type.hero
        if (wide) Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(start = 24.dp, end = 24.dp, top = 68.dp, bottom = 20.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 840.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Txt(tr("Bring your other extensions here?"), head.copy(textAlign = TextAlign.Center), maxLines = 3)
                Txt(lacks, type.body.copy(textAlign = TextAlign.Center), maxLines = 3)
                Txt(tr("Your profiles and what you watch come over either way."), type.body.copy(textAlign = TextAlign.Center), maxLines = 3)
            }
            Row(Modifier.widthIn(max = 840.dp).fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(16.dp)) {
                JoinCard(more, 5, { if (it > 0) tr("+{1} more", it) else null }, tr("Add them here"), both, Modifier.weight(1f)) { Button(add, look = Look.Primary, modifier = Modifier.focusRequester(first).fillMaxWidth()) { answer(true) } }
                JoinCard(mine, 3, { tr("{1} on this device", mine.size) }, tr("Keep only what's here"), alone, Modifier.weight(1f)) { Button(keep, look = Look.Quiet, modifier = Modifier.fillMaxWidth().background(Ink.line, RoundedCornerShape(24.dp))) { answer(false) } }
            }
            Txt(later, type.small.copy(textAlign = TextAlign.Center), maxLines = 2)
        } else Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = if (small) 0.dp else 56.dp, bottom = 14.dp)) {
            Column(Modifier.weight(1f).fillMaxWidth().scrolls().padding(vertical = 14.dp), Arrangement.spacedBy(if (small) 14.dp else 22.dp, Alignment.CenterVertically)) {
                Column(Modifier.padding(end = if (small && leave != null) 44.dp else 0.dp), Arrangement.spacedBy(8.dp)) {
                    Txt(tr("Bring your other extensions here?"), if (small) type.title else type.hero, maxLines = 4)
                    Txt(lacks, type.body, maxLines = 4)
                }
                Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(horizontal = 18.dp)) {
                    Column(Modifier.padding(vertical = if (small) 12.dp else 16.dp), Arrangement.spacedBy(4.dp)) {
                        if (!small) JoinLogos(more, 4, Modifier.padding(bottom = 8.dp)) { if (it > 0) tr("+{1} more", it) else null }
                        Txt(tr("Add them"), type.label, maxLines = 2); Txt(both, type.body, maxLines = 8)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
                    Column(Modifier.padding(vertical = if (small) 12.dp else 16.dp), Arrangement.spacedBy(4.dp)) { Txt(keep, type.label, maxLines = 2); Txt(alone, type.body, maxLines = 10) }
                }
            }
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                Button(add, look = Look.Primary, modifier = Modifier.focusRequester(first).fillMaxWidth()) { answer(true) }
                Button(keep, modifier = Modifier.fillMaxWidth()) { answer(false) }
                Txt(later, type.small.copy(textAlign = TextAlign.Center), maxLines = 2)
            }
        }
        if (!small) Logo(if (wide) 44.dp else 36.dp, Modifier.clearOfTop().padding(start = if (wide) 28.dp else 12.dp, top = if (wide) 20.dp else 10.dp))
        if (leave != null) Box(Modifier.align(Alignment.TopEnd).clearOfTop().padding(end = if (wide) 24.dp else 12.dp, top = if (wide) 20.dp else 10.dp).pressable(20.dp, onClick = leave).size(40.dp).background(Ink.raised, CircleShape)
            .semantics { contentDescription = tr("Not now") }, Alignment.Center) { Icon(Icons.close, 16.dp, Ink.ivory) }
    }
}

/** One answer of [JoinQuestion] as a card of its own: whose extensions, what it does, its button at the bottom. */
@Composable
private fun JoinCard(all: List<JoinExt>, shown: Int, rest: (Int) -> String?, name: String, about: String, modifier: Modifier, button: @Composable () -> Unit) {
    val type = LocalType.current
    Column(modifier.fillMaxHeight().background(Ink.raised, RoundedCornerShape(24.dp)).padding(22.dp), Arrangement.spacedBy(12.dp)) {
        JoinLogos(all, shown, Modifier, rest)
        Txt(name, type.row, maxLines = 2)
        Txt(about, type.body, maxLines = 8)
        Spacer(Modifier.weight(1f))
        button()
    }
}

/** The first [shown] of [all] by their pictures, a letter on a tile where one has none, and [rest] said of how many more there are. */
@Composable
private fun JoinLogos(all: List<JoinExt>, shown: Int, modifier: Modifier, rest: (Int) -> String?) =
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        for (x in all.take(shown)) if (x.icon != null) Logo(x.icon, x.name, 40.dp) else LetterLogo(x.name, joinHues[(x.name.hashCode() and 0x7FFFFFFF) % joinHues.size], 40.dp)
        rest(all.size - shown)?.let { Txt(it, LocalType.current.label, Modifier.weight(1f).padding(start = 8.dp), maxLines = 2) }
    }
private val joinHues = listOf(Color(0xFF5B34C9), Color(0xFFC0283F), Color(0xFF16706A), Color(0xFFA65F14), Color(0xFF2A57B8))

/** One line of [JoiningScreen]: what it is, how it stands, and what came of it. */
@Composable
private fun JoinStep(icon: ImageVector, name: String, detail: String?, step: JoinStage, last: Boolean = false, /** Said in place of its sign. */ instead: String? = null) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(Ink.base, CircleShape), Alignment.Center) { Icon(icon, 18.dp, if (step == JoinStage.Waiting) Ink.mute else Ink.ivory) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Txt(name, type.label.copy(color = if (step == JoinStage.Waiting) Ink.mute else Ink.ivory), maxLines = 2)
            detail?.let { Txt(it, type.small, maxLines = 2) }
        }
        if (instead != null) Txt(instead, type.small, maxLines = 2) else Box(Modifier.size(28.dp), Alignment.Center) {
            when (step) {
                JoinStage.Done -> Box(Modifier.size(24.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.check, 14.dp, Color.White) }
                JoinStage.Coming -> Busy(Modifier.size(24.dp))
                JoinStage.Failed -> Icon(Icons.close, 18.dp, Ink.mute)
                JoinStage.Waiting -> Box(Modifier.size(10.dp).background(Ink.line, CircleShape))
            }
        }
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
}
