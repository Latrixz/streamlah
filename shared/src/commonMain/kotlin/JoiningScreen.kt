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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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
        again = { scope.launch { sync.run() } }) { nav.stack.clear(); nav.tab = Tab.Home; store.joined() }
}

/** What [JoiningScreen] shows: how the data and the extensions stand, what came of them, and the way on ([go]). */
@Composable
fun JoiningLook(data: JoinStage, kit: JoinStage, profiles: Int, titles: Int, step: Triple<String, Int, Int>?, extensions: Int, error: String?, straightIn: Boolean, again: () -> Unit, go: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val done = data == JoinStage.Done && kit == JoinStage.Done
    val ahead = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(done, data) { ahead.take() }
    Box(Modifier.fillMaxSize().ground()) {
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(24.dp), Arrangement.spacedBy(28.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 520.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                Txt(if (done) tr("Everything is here") else tr("Bringing everything over"), type.hero.copy(textAlign = TextAlign.Center), maxLines = 3)
                Txt(if (done) tr("Next, choose who's watching.") else tr("Your profiles, what you watch and your extensions, from your other devices."), type.body.copy(textAlign = TextAlign.Center), maxLines = 4)
            }
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 8.dp)) {
                JoinStep(Icons.cloud, tr("Joined your devices"), null, JoinStage.Done)
                JoinStep(Icons.people, tr("Profiles"), if (data == JoinStage.Done) counted(profiles, "profile") else null, data)
                JoinStep(Icons.film, tr("Watching and My list"), titles.takeIf { it > 0 }?.let { counted(it, "title") }, data)
                JoinStep(Icons.settings, tr("Settings and keys"), null, data)
                JoinStep(Icons.puzzle, tr("Extensions"), when {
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

/** One line of [JoiningScreen]: what it is, how it stands, and what came of it. */
@Composable
private fun JoinStep(icon: ImageVector, name: String, detail: String?, step: JoinStage, last: Boolean = false) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(Ink.base, CircleShape), Alignment.Center) { Icon(icon, 18.dp, if (step == JoinStage.Waiting) Ink.mute else Ink.ivory) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Txt(name, type.label.copy(color = if (step == JoinStage.Waiting) Ink.mute else Ink.ivory), maxLines = 2)
            detail?.let { Txt(it, type.small, maxLines = 2) }
        }
        Box(Modifier.size(28.dp), Alignment.Center) {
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
