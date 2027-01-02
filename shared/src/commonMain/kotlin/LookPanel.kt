package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Choosing how Music's player looks, and making a look of one's own, over the player and in Settings, Music. A look pressed is the player's at
 * once; one being made shows as it is changed, and is kept only by Save.
 */

@Composable
internal fun BoxScope.LookPanel(nav: Nav?, s: Song, hues: CoverHues, close: () -> Unit) {
    val store = LocalStore.current; val t = store.music.tones; val first = remember { FocusRequester() }
    // The one being made: changed here, seen behind.
    var naming by remember { mutableStateOf(false) }; val making = t.trying
    if (making == null) NowPanel(tr("Player's look"), close, first, foot = {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Button(tr("Change it"), modifier = Modifier.weight(1f)) { t.trying = changing(t) }
            Button(tr("Done"), look = Look.Primary, modifier = Modifier.weight(1f), onClick = close)
        }
    }) { LookGrid(nav, s, if (t.style.asEver) rememberCoverHues(s.art) else hues, first) { t.trying = it } }
    else {
        val back = { naming = false; t.trying = null }
        NowPanel(making.name.ifEmpty { tr("Make yours") }, back, first, foot = if (naming) null else ({ LookFoot(nav, making) { if (making.id.isEmpty()) naming = true else t.save(making) } })) {
            if (naming) NameIt(tr("Name this look"), making.name, making.style.scene.label, { naming = false }) { n -> naming = false; t.save(making, n) }
            else LookMaker(making, first) { t.trying = it }
        }
    }
}

/** What Change it begins from: the person's own look that is on, or a new one like the look that is. */
internal fun changing(t: MusicTones): OwnLook = t.own ?: OwnLook(base = t.style.scene.name)

@Composable
internal fun LookFoot(nav: Nav?, l: OwnLook, save: () -> Unit) {
    val store = LocalStore.current
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Button(tr("Share"), Icons.share, modifier = Modifier.weight(1f)) { shareTone(store, nav, l.name.ifEmpty { l.style.scene.label }, ToneCode.link(l)) }
        Button(tr("Save"), look = Look.Primary, modifier = Modifier.weight(1f), onClick = save)
    }
}

/** The looks at a glance, with [s]'s cover, the person's own after them, then one to make. One of their own held (or a remote's OK held) has its menu. */
@Composable
internal fun LookGrid(nav: Nav?, s: Song, hues: CoverHues, first: FocusRequester, make: (OwnLook) -> Unit) {
    val store = LocalStore.current; val t = store.music.tones; val type = LocalType.current; val gap = 12.dp; val now = t.own?.id ?: t.style.scene.name
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val n = ((maxWidth + gap) / 128.dp).toInt().coerceIn(3, 8); val w = (maxWidth - gap * (n - 1)) / n; val h = w * 1.5f
        val kinds: List<Pair<String, List<Pair<String, OwnLook?>>>> = LookKind.entries.map { k -> k.label to k.looks.map { it.name to null } } + (tr("Your own looks") to t.looks.map { it.id to it } + ("" to null))
        // So many of them are drawn a row with each frame, after the panel is there.
        var drawn by remember { mutableIntStateOf(1) }; LaunchedEffect(Unit) { while (drawn < 40) { withFrameNanos {}; drawn++ } }
        var n0 = 0
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { for ((title, tiles) in kinds) { Txt(title, type.row.copy(fontSize = 17.sp), Modifier.padding(top = if (title == kinds[0].first) 0.dp else 8.dp).semantics { heading() })
            for (row in tiles.chunked(n)) { val at = n0++; Row(horizontalArrangement = Arrangement.spacedBy(gap)) { for ((id, own) in row) {
            val on = id == now; val name = if (id.isEmpty()) tr("Make yours") else own?.name ?: PlayerLook.valueOf(id).label
            Column(Modifier.width(w).then(if (on) Modifier.focusRequester(first) else Modifier).pressable(16.dp, onLong = own?.let { o -> { nav?.let { lookMenu(store, it, o, make) } } }) { if (id.isEmpty()) make(OwnLook(base = t.style.scene.name)) else if (on && own != null) make(own) else t.look(id) }
                .semantics { selected = on }.testTag("look$id"), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.border(if (on) 2.5.dp else 1.dp, if (on) Ink.pandan else Ink.line, RoundedCornerShape(16.dp)).padding(if (on) 4.dp else 0.dp)) {
                    val k = if (on) 8.dp else 0.dp
                    if (id.isEmpty()) Box(Modifier.size(w, h).background(Ink.lineAt(.45f), RoundedCornerShape(14.dp)), Alignment.Center) { Icon(Icons.plus, 26.dp) }
                    else if (at >= drawn && !on) Box(Modifier.size(w, h).background(Ink.lineAt(.45f), RoundedCornerShape(14.dp)))
                    else LookPreview(s, own?.style ?: LookStyle(PlayerLook.valueOf(id)), hues, Modifier, w - k, h - k)
                }
                Txt(name, type.small.copy(color = if (on) Ink.pandan else Ink.ivory, textAlign = TextAlign.Center, lineHeight = 16.sp), Modifier.fillMaxWidth().padding(top = 6.dp), 2)
            }
        } } } } }
    }
}

internal fun lookMenu(store: Store, nav: Nav, l: OwnLook, change: (OwnLook) -> Unit) { nav.sheet = menuOf(l.name, tr("From {1}", l.style.scene.label), listOf(
    Doing(tr("Change it"), Icons.edit) { change(l) },
    Doing(tr("Share"), Icons.share) { shareTone(store, nav, l.name, ToneCode.link(l)) },
    Doing(tr("Delete"), Icons.bin, danger = true) { nav.sheet = Sheet(tr("Delete {1}?", l.name), tr("It goes from all your devices"), listOf(tr("Keep it") to {}, tr("Delete") to { store.music.tones.remove(l) })) },
), main = true, art = signArt(Icons.palette)) }

/** The four things of a look that can be changed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.LookMaker(l: OwnLook, first: FocusRequester, change: (OwnLook) -> Unit) {
    val type = LocalType.current; val style = l.style
    @Composable fun part(name: String, content: @Composable FlowRowScope.() -> Unit) {
        Txt(name, type.label, Modifier.padding(bottom = 9.dp)); FlowRow(Modifier.fillMaxWidth().padding(bottom = 18.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), content = content)
    }
    part(tr("Cover")) {
        // Melt's own is the full one.
        if (style.scene != PlayerLook.Melt) Chip(tr("The look's own"), style.cover == null, Modifier.focusRequester(first)) { change(l.copy(cover = null)) }
        for (c in LookCover.entries) { val on = style.cover == c || style.cover == null && style.scene == PlayerLook.Melt && c == LookCover.Full
            Chip(c.label, on, if (style.scene == PlayerLook.Melt && c == LookCover.Full) Modifier.focusRequester(first) else Modifier) { change(l.copy(cover = c.name.takeIf { style.scene != PlayerLook.Melt || c != LookCover.Full })) } }
    }
    part(tr("Colour")) {
        val hues = listOf(Color(0xFFB4557A), Color(0xFFF0A25C), Color(0xFF3B2A66), Color(0xFFB4557A))
        for (c in listOf<Int?>(null) + LookStyle.COLOURS) { val on = style.colour == c
            Box(Modifier.pressable(21.dp) { change(l.copy(colour = c)) }.size(42.dp).border(2.dp, if (on) Ink.ivory else Color.Transparent, CircleShape).padding(5.dp)
                .then(if (c == null) Modifier.background(Brush.sweepGradient(hues), CircleShape) else Modifier.background(Color(0xFF000000 or c.toLong()), CircleShape)).border(1.dp, Ink.ivory.copy(alpha = .3f), CircleShape)
                .semantics { selected = on; contentDescription = if (c == null) tr("From the cover") else colourName(c) }.testTag("lookColour$c")) }
    }
    part(tr("Letters")) { for (f in LookLetters.entries) Chip(f.label, style.face == f) { change(l.copy(letters = f.name)) } }
    part(tr("Lyrics")) { for (w in LookWords.entries) Chip(w.label, style.sung == w) { change(l.copy(words = w.name)) } }
}
private fun colourName(c: Int) = when (LookStyle.COLOURS.indexOf(c)) { 0 -> tr("Green"); 1 -> tr("Violet"); 2 -> tr("Red"); 3 -> tr("Blue"); 4 -> tr("Cream"); else -> tr("Black") }

/** What the looks are shown with where nothing plays: the song heard last, else one made up. */
@Composable
internal fun lookSong(): Song { val m = LocalStore.current.music; return m.player.now?.takeIf { !it.live && it.source != Books.SOURCE } ?: m.saved.recent.firstOrNull { !it.live } ?: Song("look", tr("Your song"), "look", ms = 245_000) }
