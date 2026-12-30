package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * On Home, where [source]'s site asks whether one is a person ([Store.checkOf]): what it needs and one button for it, in place of
 * "nothing to show" (Discord #general: AnimePahe, whose gear one had to be told of).
 */
@Composable
fun CheckCard(source: Source, nav: Nav, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(source.iconUrl, source.name, 56.dp)
        Txt(tr("{1} needs a quick check", source.name), type.row.copy(textAlign = TextAlign.Center), Modifier.padding(top = 14.dp).widthIn(max = 460.dp), 3)
        Txt(tr("Its site wants to know you're a person. Your titles load right after."), type.body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp, bottom = 18.dp).widthIn(max = 460.dp), 4)
        Button(tr("Do the check"), Icons.shield, Look.Primary) { store.doCheck(source) }
        Button(tr("Choose another source"), null, Look.Quiet, Modifier.padding(top = 8.dp)) { nav.push(Screen.PickSource) }
    }
}

/** The same in one line, over what is there already: Home's rows kept from before, or under what a search found. [then]: once it is passed. */
@Composable
fun CheckBar(source: Source, modifier: Modifier = Modifier, then: () -> Unit = {}) {
    val store = LocalStore.current; val type = LocalType.current
    Row(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(Icons.shield, 18.dp, Ink.pandan)
        Txt(tr("{1} needs a quick check", source.name), type.label, Modifier.weight(1f), 2)
        Chip(tr("Do the check"), true) { store.doCheck(source, then) }
        PlayerKey(Icons.close, tr("Not now"), 36, Ink.ivory) { store.leaveCheck(source) }
    }
}

/**
 * What can be done where Home's source gave nothing: one thing first (this network's block, the site's check, its site where its
 * extension asks for that, else Try again), what is downloaded beside it, and the rest under More ways.
 */
@Composable
fun HomeWays(store: Store, nav: Nav, blocked: Boolean) {
    val source = store.current?.id; val error = store.homeError; val gap = Modifier.padding(bottom = 12.dp)
    var more by remember(source, error) { mutableStateOf(false) }
    val check = !blocked && store.siteCheck(error, source) != null
    val site = !blocked && !check && wantsSite(error) && (store.current?.let(store::hasSite) == true)
    val again = !blocked && !check && !site
    if (blocked) Button(tr("Secure DNS"), null, Look.Primary, gap) { nav.openSetting(Part.Network) }
    else if (check) CheckButton(error, gap, source) { store.showHome() }
    else if (site) SiteButton(error, source, null, gap) { store.showHome() }
    else Button(tr("Try again"), null, Look.Primary, gap) { store.showHome() }
    if (store.downloads.all.any { it.state == Saved2.Done }) Button(tr("Watch what is downloaded"), Icons.download, modifier = gap) { nav.showDownloads() }
    val rest = !again || (store.current?.let(store::hasSite) == true)
    if (!rest) return
    if (!more) return Button(tr("More ways"), null, Look.Quiet) { more = true }
    // More ways went as it was pressed: a remote goes on to the first of them.
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    if (!again) Button(tr("Try again"), modifier = gap.focusRequester(first)) { store.showHome() }
    if (blocked) CheckButton(error, gap, source) { store.showHome() }
    if (!site) SiteButton(error, source, null, if (again) gap.focusRequester(first) else gap) { store.showHome() }
}
