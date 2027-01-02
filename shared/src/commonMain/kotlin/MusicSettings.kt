package com.streamlah

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Settings › Music: how its player looks, and how it sounds. The same as over the player itself ([LookPanel], [SoundPanel]). */
@Composable
fun MusicSettings(nav: Nav) {
    val store = LocalStore.current; val t = store.music.tones; val edge = if (LocalWide.current) 28.dp else 20.dp
    var tab by rememberSaveable { mutableIntStateOf(0) }; val first = remember { FocusRequester() }; FirstFocus(first)
    val song = lookSong(); val hues = rememberCoverHues(song.art); var naming by remember { mutableStateOf(false) }
    // One begun and not saved isn't the player's.
    DisposableEffect(Unit) { onDispose { t.trying = null } }
    LaunchedEffect(nav.found) { if (nav.found != null) { tab = 0; t.trying = null } }
    val making = t.trying; val back = { naming = false; t.trying = null }
    store.platform.BackHandler(making != null, back)
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val list = rememberLazyListState()
        val looked = remember(nav.found) { mutableSetOf<Int>() }
        key(tab) { SeeksFound(nav, list) { looked += tab; val to = listOf(0, 1, 2).firstOrNull { it !in looked }; if (to != null) tab = to; to != null } }
        LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped {
            item { SettingHead(Part.Music, nav) }
            item { SettingTabs(listOf(tr("Look"), tr("Sound"), tr("Playback")), tab, Modifier.padding(top = 6.dp), first) { tab = it; back() } }
            if (tab == 0) {
                heading(tr("Player's look"))
                if (making == null) {
                    item("looks") { LookGrid(nav, song, hues, remember { FocusRequester() }) { t.trying = it } }
                    item("change") { Button(tr("Change it"), modifier = Modifier.padding(top = 10.dp)) { t.trying = changing(t) } }
                    aside(tr("Only the player changes. In the player, hold the cover to choose."))
                } else item("making") { val begin = remember { FocusRequester() }
                    if (store.platform.keys) LaunchedEffect(Unit) { begin.take() }
                    Column {
                        Box(Modifier.fillMaxWidth().padding(bottom = 18.dp), Alignment.Center) { LookPreview(song, making.style, hues, Modifier, 170.dp, 255.dp) }
                        if (naming) NameIt(tr("Name this look"), making.name, making.style.scene.label, { naming = false }) { n -> naming = false; t.save(making, n) }
                        else { LookMaker(making, begin) { t.trying = it }; LookFoot(nav, making) { if (making.id.isEmpty()) naming = true else t.save(making) } }
                    }
                }
            } else if (tab == 2) playback(store, nav, t) else {
                item("on", SettingRow) { Pick(tr("Change how music sounds"), t.now.on, value = if (t.now.on) tr("On") else tr("Off"), note = tr("Its equaliser and effects, on this device")) { t.on(!t.now.on) } }
                heading(tr("Equaliser and effects"))
                item("sound") { val page = rememberSoundPage(); Column { SoundTabs(nav, remember { FocusRequester() }, page, song.art); if (page.naming == null) SoundFoot(t, page, Modifier.padding(top = 16.dp)) } }
                aside(tr("Films, stations and audiobooks sound as they always do."))
            }
        } } } }
}

/** How good the sound is asked for, how songs follow each other, and how large their words are. */
private fun LazyListScope.playback(store: Store, nav: Nav, t: MusicTones) {
    fun quality(name: String, now: SoundQuality, note: String?, set: (SoundQuality) -> Unit) = item(name, SettingRow) {
        Pick(name, false, value = now.label, note = note) { nav.sheet = Sheet(name, null, SoundQuality.entries.map { q -> (q.label + if (q == now) " ✓" else "") to { set(q) } }) } }
    heading(tr("Audio quality"))
    quality(if (store.platform.hasMobile) tr("Songs over Wi-Fi") else tr("Songs' quality"), t.here.wifi, t.here.wifi.note) { q -> t.here { it.copy(wifi = q) } }
    if (store.platform.hasMobile) quality(tr("Songs over mobile data"), t.here.mobile, t.here.mobile.note) { q -> t.here { it.copy(mobile = q) } }
    aside(tr("Where a source has more than one: your own music servers, music extensions and YouTube. It counts from the next song. Downloads are always the best."))
    heading(tr("Music sources"))
    item("order", SettingRow) { Pick(tr("Order of music sources"), false, note = tr("Which are first in search, and where songs play from")) { openSources(nav, edit = true) } }
    heading(tr("Statistics"))
    item("import plays", SettingRow) { Pick(tr("Import listening history"), false, note = tr("From Musicolet or ListenBrainz")) { nav.push(Screen.StatsImport()) } }
    heading(tr("From song to song"))
    item("even", SettingRow) { Pick(tr("Same volume for every song"), t.flow.even, value = if (t.flow.even) tr("On") else tr("Off"), note = tr("Quiet and loud songs are evened out")) { t.flow { it.copy(even = !it.even) } } }
    item("blend", SettingRow) { NumberDial(tr("Blend songs"), t.flow.blend, 0..MusicFlow.MOST, 1, { if (it == 0) tr("Off") else tr("{1} s", it) }, track = true) { v -> t.flow { it.copy(blend = v) } } }
    item("trim", SettingRow) { Pick(tr("Skip silence at the end"), t.flow.trim, value = if (t.flow.trim) tr("On") else tr("Off"), note = tr("On to the next song once one has gone quiet")) { t.flow { it.copy(trim = !it.trim) } } }
    item("similar", SettingRow) { Pick(tr("Keep playing similar songs"), t.flow.similar, value = if (t.flow.similar) tr("On") else tr("Off"), note = tr("After a song from search, and when an album or playlist ends")) { t.flow { it.copy(similar = !it.similar) } } }
    aside(tr("Blended, a song begins while the last one fades. An album's songs in a row run on as they were recorded."))
    if (store.platform.swipedAway) { heading(tr("Leaving Streamlah"))
        item("swiped", SettingRow) { val name = tr("When Streamlah is swiped away"); val keeps = tr("Keep playing"); val stops = tr("Stop the music")
            Pick(name, false, value = if (t.here.stops) stops else keeps, note = tr("From the list of open apps")) { nav.sheet = Sheet(name, tr("Going Home or to another app never stops the music."), listOf(false to keeps, true to stops).map { (v, w) -> (w + if (v == t.here.stops) " ✓" else "") to { t.here { it.copy(stops = v) } } }) } } }
    heading(tr("Song lyrics"))
    item("words", SettingRow) { NumberDial(tr("Size of the lyrics"), t.here.words, MusicHere.SIZES.indices, 1, { MusicHere.NAMES[it] }, track = true) { v -> t.here { it.copy(words = v) } } }
    val u = store.saved.music.under
    item("latin", SettingRow) { Pick(tr("Lyrics in Latin letters"), u.latin, value = if (u.latin) tr("On") else tr("Off"), note = tr("Spelled out by Google Translate")) { t.under { it.copy(latin = !it.latin) } } }
    item("meaning", SettingRow) { Pick(tr("Translated lyrics"), u.meaning, value = if (u.meaning) tr("On") else tr("Off"), note = translatorName(store)) { t.under { it.copy(meaning = !it.meaning) } } }
    if (u.meaning) item("into", SettingRow) { Pick(tr("Translate into"), false, value = targetName(store.prefs), note = tr("The same for manga, novels and subtitles")) { chooseTarget(store, nav) } }
    item("sung") { val type = LocalType.current; Txt(tr("The words of a song, this large"), type.title.copy(fontSize = 24.sp * t.here.larger, lineHeight = 31.sp * t.here.larger, fontWeight = FontWeight.Bold), Modifier.padding(horizontal = 16.dp, vertical = 10.dp), 4) }
}
