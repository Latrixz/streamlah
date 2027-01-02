package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** The novel reader's panel's parts. */
internal enum class NovelTab(val word: String) { Look("Look"), Mode("Reading mode"), Aloud("Read aloud"), Air("Atmosphere"); val label get() = tr(word) }

/**
 * The novel reader's settings (its gear, as the manga reader's): solid, over the page dimmed, as the manga reader's settings are: on a phone from the bottom,
 * in a wide window at the side, the pages in sight beside it. In four parts, each short: how the words look (as Settings,
 * Novel reader has it, every choice shown as what it looks like), how chapters are read, reading aloud, and the sounds behind it.
 * [auto] is scrolling (or turning pages) by itself, for now; [aloud] reading aloud, now.
 */
@Composable
internal fun NovelPanel(nav: Nav, lang: String, auto: Boolean, onAuto: (Boolean) -> Unit, aloud: Boolean, onAloud: (Boolean) -> Unit, onVoice: () -> Unit, /** Save as audio; null where there is nothing to save. */ onSave: (() -> Unit)? = null, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val p = store.prefs
    var tab by remember { mutableStateOf(NovelTab.Look) }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun tile(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color): @Composable () -> Unit = { SettingIcon(icon, hue) }
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color, flip: () -> Unit) =
        item(name, SettingRow) { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note, lead = tile(icon, hue), onClick = flip) }
    val list = rememberLazyListState()
    LaunchedEffect(tab) { list.scrollToItem(0) }
    ReaderSheet(onClose, list, top = {
        // Which part: one pill, its light sliding to the one chosen.
        SwitchLine(NovelTab.entries.map { it.label }, tab.ordinal, Modifier.padding(horizontal = 16.dp, vertical = 10.dp).focusRequester(first), 40.dp) { tab = NovelTab.entries[it] }
    }) { side ->
                    when (tab) {
                        NovelTab.Look -> {
                            item("size", SettingRow) { NumberDial(tr("Text size"), p.bookSize, BOOK_SIZES, 1, { "$it" }, lead = tile(Icons.edit, Hue.amber)) { x -> store.setPrefs { it.copy(bookSize = x) } } }
                            item("lines", SettingRow) { Dial(tr("Line spacing"), listOf(1.3f, 1.5f, 1.7f, 1.9f, 2.1f, 2.4f), p.bookLines, { MangaParts.number((it * 10 + .5f).toInt() / 10.0) }, lead = tile(Icons.fill, Hue.blue)) { x -> store.setPrefs { it.copy(bookLines = x) } } }
                            bookGap(store, tile(Icons.lines, Hue.teal))
                            if (side) item("wide", SettingRow) { Dial(tr("Column width"), listOf(480, 560, 680, 800, 960, 1200), p.bookWide, { "$it" }, lead = tile(Icons.full, Hue.slate)) { x -> store.setPrefs { it.copy(bookWide = x) } } }
                            bookMargins(store, side, ::tile)
                            // Paper and letters as what they look like: "Aa" in each.
                            item("paper", SettingRow) { PictureTiles(tr("Paper"), Paper.entries, p.paper, { it.label }, lead = tile(Icons.paper, Hue.amber), height = 44.dp, picture = { x, _ -> LettersPicture(Color(x.ground), Color(x.ink), bookFamily(p.bookLetters)) }) { x -> store.setPrefs { it.copy(paper = x) } } }
                            bookLetters(store, ::tile)
                            item("tint", SettingRow) { Swatches(tr("Tint"), PageTint.entries, p.bookTint, { it.label }, { if (it == PageTint.None) null else Color(it.colour) }, note = tr("A colour over the pages, as a night light"), lead = tile(Icons.sparkle, Hue.amber)) { x -> store.setPrefs { it.copy(bookTint = x) } } }
                            if (p.bookTint != PageTint.None) item("strength", SettingRow) { NumberDial(tr("Tint strength"), p.bookTintStrength, 10..80, 10) { v -> store.setPrefs { it.copy(bookTintStrength = v) } } }
                        }
                        NovelTab.Mode -> {
                            // Scrolled down, or a page at a time: each as a small drawing of it.
                            item("way", SettingRow) { PictureTiles(tr("How chapters are read"), listOf(false, true), p.bookPages, { if (it) tr("Page by page") else tr("Scrolling") }, lead = tile(Icons.book, Hue.violet), height = 64.dp, picture = { x, on -> ReadWayPicture(x, on) }) { x -> store.setPrefs { it.copy(bookPages = x) } } }
                            if (p.bookPages) pageTurn(store, p.ambience.turn, PageTurn.None) { x -> store.setPrefs { it.copy(ambience = it.ambience.copy(turn = x)) } }
                            if (p.bookPages && side) switch(tr("Two pages side by side"), p.twoPages, tr("In a wide window, as a book lies open"), Icons.book, Hue.violet) { store.setPrefs { it.copy(twoPages = !it.twoPages) } }
                            switch(tr("Scroll by itself"), auto, icon = Icons.speed, hue = Hue.red) { onAuto(!auto) }
                            item("speed", SettingRow) { NumberDial(tr("Speed of scrolling by itself"), p.bookSpeed, 1..10, 1, { "$it" }, lead = tile(Icons.speed, Hue.red)) { v -> store.setPrefs { it.copy(bookSpeed = v) } } }
                            switch(tr("Keep the screen on"), p.bookAwake, icon = Icons.sparkle, hue = Hue.teal) { store.setPrefs { it.copy(bookAwake = !it.bookAwake) } }
                            // Page by page there is room for it beside the page's number: only scrolled can it lie over the words.
                            switch(tr("Time and battery"), p.ambience.clock.on, tr("At the bottom while the bars are hidden"), Icons.clock, Hue.slate) { store.setPrefs { it.copy(ambience = it.ambience.copy(clock = it.ambience.clock.copy(on = !it.ambience.clock.on))) } }
                            if (p.ambience.clock.on && !p.bookPages) switch(tr("See-through background"), p.ambience.clock.clear, tr("The time and battery lie over the page, outlined, rather than in a strip under it"), Icons.fill, Hue.slate) { store.setPrefs { it.copy(ambience = it.ambience.copy(clock = it.ambience.clock.copy(clear = !it.ambience.clock.clear))) } }
                            item("tap zones", SettingRow) { PictureTiles(tr("Tap zones"), TapZones.entries, p.bookTapZones, { it.label }, note = tr("Where a tap goes back or on; in the middle it shows the bars"), lead = tile(Icons.turn, Hue.blue), height = 56.dp, picture = { x, on -> TapZonesPicture(x, on) }) { x -> store.setPrefs { it.copy(bookTapZones = x) } } }
                            if (store.platform.volumeKeys) {
                                switch(tr("Volume keys turn pages"), p.bookVolumeKeys, tr("Down for the next page"), Icons.sound, Hue.amber) { store.setPrefs { it.copy(bookVolumeKeys = !it.bookVolumeKeys) } }
                                if (p.bookVolumeKeys) switch(tr("The other way round"), p.bookVolumeInverted, tr("Up for the next page"), Icons.turn, Hue.amber) { store.setPrefs { it.copy(bookVolumeInverted = !it.bookVolumeInverted) } }
                            }
                        }
                        NovelTab.Air -> ambienceLines(store, heard = false, name = false)
                        NovelTab.Aloud -> {
                            val voice = store.voice
                            if (voice == null) aside(tr("This device has no voice to read with"))
                            else {
                                switch(tr("Read aloud"), aloud, icon = Icons.sound, hue = Hue.green) { onAloud(!aloud) }
                                // Who reads: the system's voices for the novel's language, the best first.
                                item("voice", SettingRow) {
                                    val all by produceState(emptyList<VoiceChoice>(), voice, p.onlineVoices) { value = runCatching { voice.voices() }.getOrDefault(emptyList()) }
                                    val chosen = voiceFor(all, p.bookVoices[lang], lang, store.platform.language)
                                    Pick(tr("Voice") + "  ·  " + languageName(lang), false, value = voicesFor(all, lang, store.platform.language).firstOrNull { it.id == chosen }?.let(::voiceLabel) ?: tr("The system's"), lead = tile(Icons.mic, Hue.violet)) {
                                        chooseVoice(store, nav, voice, lang, all, reading = aloud, onVoice)
                                    }
                                }
                                val rates = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                                item("rate", SettingRow) { Dial(tr("Speed"), rates, p.bookRate, ::speedLabel, lead = tile(Icons.speed, Hue.red)) { x -> store.setPrefs { it.copy(bookRate = x) }; if (aloud) onVoice() } }
                                // Asked first: what is read goes to Microsoft.
                                if (voice.canGoOnline) item("online", SettingRow) {
                                    Pick(tr("Online voices"), p.onlineVoices, value = if (p.onlineVoices) tr("On") else tr("Off"), note = tr("Natural voices in every language, a woman's and a man's, from Microsoft"), lead = tile(Icons.cloud, Hue.blue)) {
                                        if (p.onlineVoices) { store.setPrefs { it.copy(onlineVoices = false) }; voice.online = false }
                                        else nav.sheet = Sheet(tr("Use online voices?"), tr("What is read aloud is sent to Microsoft, which turns it into speech, as Edge's Read aloud does. It needs a connection; without one, this device's own voice reads."),
                                            listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(onlineVoices = true) }; voice.online = true }))
                                    }
                                }
                                if ((voice.canGoOnline || voice.recordsAtOnce > 0) && onSave != null) item("save audio", SettingRow) {
                                    Pick(tr("Save as audio"), false, note = tr("Keep chapters as sound files, to hear as an audiobook"), lead = tile(Icons.download, Hue.teal)) { onSave() }
                                }
                            }
                        }
                    }
    }
}

/** Scrolling: a long sheet of lines with its scroll bar; page by page: two pages side by side. */
@Composable
private fun ReadWayPicture(pages: Boolean, on: Boolean) {
    val edge = if (on) Ink.pandan else Ink.line; val line = Ink.mute.copy(alpha = .7f)
    @Composable
    fun Lines(n: Int, m: Modifier) = Column(m, Arrangement.spacedBy(4.dp)) { repeat(n) { k -> Box(Modifier.fillMaxWidth(if (k % 4 == 3) .6f else 1f).height(3.dp).background(line, RoundedCornerShape(2.dp))) } }
    if (pages) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(2) { Lines(5, Modifier.size(34.dp, 50.dp).background(Ink.raised, RoundedCornerShape(5.dp)).border(1.dp, edge, RoundedCornerShape(5.dp)).padding(6.dp)) }
    } else Box(Modifier.size(64.dp, 56.dp).background(Ink.raised, RoundedCornerShape(5.dp)).border(1.dp, edge, RoundedCornerShape(5.dp))) {
        Lines(6, Modifier.fillMaxSize().padding(start = 7.dp, end = 12.dp, top = 6.dp))
        Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 4.dp).size(3.dp, 20.dp).background(Ink.pandan, RoundedCornerShape(2.dp)))
    }
}

/** The sizes a novel's words can be, one at a time, in the reader's panel and in Settings (a list of them skipped 15, and Settings' had no 21). */
internal val BOOK_SIZES = 14..32

/** Novels' room between paragraphs, apart from that between lines (Lims, on Discord): in the reader's panel and in Settings, dragged along its track or stepped with its arrows. */
internal fun LazyListScope.bookGap(store: Store, lead: @Composable () -> Unit) =
    item("book gap", SettingRow) { NumberDial(tr("Paragraph spacing"), store.prefs.bookGap, BOOK_GAPS, 1, { MangaParts.number(it / 10.0) }, lead = lead, track = true) { v -> store.setPrefs { it.copy(ambience = it.ambience.copy(gap = v)) } } }

/**
 * Novels' margins, in the reader's panel and in Settings: the room left and right of the words and above and below them (0 to [BOOK_MARGIN_MOST]), each
 * a number dragged along its track or stepped with its arrows (left and right on a remote), and a line that puts both back as they were.
 */
internal fun LazyListScope.bookMargins(store: Store, wide: Boolean, tile: (androidx.compose.ui.graphics.vector.ImageVector, Color) -> @Composable () -> Unit) {
    item("book sides", SettingRow) { NumberDial(tr("Side margins"), store.prefs.bookSidesOf(wide), 0..BOOK_MARGIN_MOST, 2, { "$it" }, lead = tile(Icons.fit, Hue.slate), track = true) { v -> store.setPrefs { it.copy(bookSides = v) } } }
    item("book ends", SettingRow) { NumberDial(tr("Top and bottom margins"), store.prefs.bookEnds, 0..BOOK_MARGIN_MOST, 4, { "$it" }, lead = tile(Icons.fit, Hue.teal), track = true) { v -> store.setPrefs { it.copy(bookEnds = v) } } }
    item("book margins back", SettingRow) { Pick(tr("Reset margins"), false, opens = false, lead = tile(Icons.refresh, Hue.slate)) { store.setPrefs { it.copy(bookSides = -1, bookEnds = 0) } } }
}
