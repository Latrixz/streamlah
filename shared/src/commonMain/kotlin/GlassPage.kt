package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp

/*
 * Settings › Appearance › Liquid glass (board glass-settings; Discord, KnightX): its switch, what it is made of, and a bar of it kept in sight over the lines.
 */

/** Whether glass is more than a tint here: the page beneath it blurred. */
internal val Store.glassLiquid: Boolean get() = glassBlurs && !light && !platform.isTv

@Composable
fun GlassPage(nav: Nav) {
    val store = LocalStore.current; val wide = LocalWide.current; val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp; val g = p.lights.glass; val d = g.dials; val liquid = store.glassLiquid
    val on = p.room == Room.Glass || p.glassy
    val first = remember { FocusRequester() }; FirstFocus(first)
    fun set(f: (GlassStyle) -> GlassStyle) = store.setPrefs { it.withLights { l -> l.copy(glass = f(l.glass)) } }
    val tall = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
    val pinned = tall >= 520.dp
    val titles = remember { lightTitles(store, nav) }
    Column(Modifier.fillMaxSize().ground().clearOfTop(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 780.dp).fillMaxWidth()) {
            SettingHead(Part.Glass, nav, modifier = Modifier.padding(start = edge, end = edge, top = 24.dp))
            // Over the lines, so it is seen whichever is changed; among them where the window is too low for both.
            if (pinned) GlassPreview(nav, titles, Modifier.padding(start = edge, end = edge, top = 8.dp, bottom = 6.dp))
        }
        Margins(60.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); SeeksFound(nav, barred)
            LazyColumn(Modifier.weight(1f).fillMaxWidth().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 6.dp, middle.side, 120.dp)) { grouped {
                if (!pinned) item { GlassPreview(nav, titles, Modifier.padding(bottom = 6.dp)) }
                // The Glass theme is glass already.
                if (p.room != Room.Glass) item("on", SettingRow) { Pick(tr("Liquid glass"), p.glassy, value = if (p.glassy) tr("On") else tr("Off"), note = tr("Bars, cards and menus as glass, on any theme"), modifier = Modifier.focusRequester(first)) { store.setPrefs { it.copy(glassy = !it.glassy) } } }
                else item("theme", SettingRow) { Pick(tr("The Glass theme is on"), false, note = tr("It is glass all through. What it is made of is set here"), modifier = Modifier.focusRequester(first), opens = false) {} }
                if (on && p.solid) item("solid", SettingRow) { Pick(tr("Less see-through is on"), false, note = tr("It keeps all glass solid. Press to turn it off")) { store.setPrefs { it.copy(solid = false) } } }
                if (on && !p.solid) {
                    item("player", SettingRow) { Pick(tr("Glass in the video player"), g.player, value = if (g.player) tr("On") else tr("Off"), note = tr("Its buttons, panels and notices. Off: plain and dark")) { set { it.copy(player = !it.player) } } }
                    heading(tr("Look"))
                    item { GlassTiles(g, titles) { x -> set { it.copy(look = x) } } }
                    if (!liquid) aside(tr("Here glass is a tint: what is beneath it isn't blurred or bent"))
                    heading(tr("The glass"))
                    if (liquid) item("blur", SettingRow) { NumberDial(tr("Blur"), d.blur, 0..100, 5, track = true) { v -> set { it.turned { x -> x.copy(blur = v) } } } }
                    if (liquid && glassBends) item("bend", SettingRow) { NumberDial(tr("Bending at the edges"), d.bend, 0..100, 5, track = true) { v -> set { it.turned { x -> x.copy(bend = v) } } } }
                    item("rim", SettingRow) { NumberDial(tr("Light on the edge"), d.rim, 0..100, 5, track = true) { v -> set { it.turned { x -> x.copy(rim = v) } } } }
                    item("clear", SettingRow) { NumberDial(tr("See-through"), d.clear, 0..100, 5, track = true) { v -> set { it.turned { x -> x.copy(clear = v) } } } }
                    heading(tr("Its colours"))
                    if (liquid) item("rich", SettingRow) { NumberDial(tr("Richness"), d.rich, 0..200, 10, track = true) { v -> set { it.turned { x -> x.copy(rich = v) } } } }
                    item("tint", SettingRow) { TintLine(tr("Colour in the glass"), d.tint, tr("None"), true) { v -> set { it.turned { x -> x.copy(tint = v) } } } }
                    if (store.drifts) {
                        heading(tr("Movement"))
                        item("moves", SettingRow) { Pick(tr("Liquid movement"), g.moves, value = if (g.moves) tr("On") else tr("Off"), note = tr("The open tab flows under your finger")) { set { it.copy(moves = !it.moves) } } }
                    }
                    if (g != GlassStyle()) item("back", SettingRow) { Pick(tr("Back to how it was"), false, note = tr("Frosted, as glass has always been"), opens = false) { set { GlassStyle() } } }
                }
            } }
        }
    }
}

/** What glass is shown over: posters side by side, or where there are none, their colours. */
@Composable
private fun Backdrop(titles: List<Title>, modifier: Modifier) {
    val hues = listOf(0xFF7A5CFF, 0xFF2FA3B5, 0xFFE0754A, 0xFF4E9A5A, 0xFFB94A7A, 0xFF4A6FD1, 0xFFC9A23A)
    Row(modifier.background(Ink.base).padding(horizontal = 8.dp).wrapContentWidth(Alignment.Start, unbounded = true), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        for (i in 0 until 12) { val t = titles.getOrNull(i)
            if (t != null) Poster(t, 74.dp, 111.dp, radius = 10.dp)
            else Box(Modifier.size(74.dp, 111.dp).clip(RoundedCornerShape(10.dp)).background(Brush.verticalGradient(Color(hues[i % hues.size]).let { listOf(it, it.copy(alpha = .5f)) }))) }
    }
}

/** What lies behind a piece of glass drawn here in Settings, kept for it ([keptBehind]); null where glass is only a tint. */
@Composable
private fun ownBehind(): Behind? { val on = LocalStore.current.glassLiquid; val page = rememberGraphicsLayer(); val b = remember(page) { Behind(page) }; return b.takeIf { on } }

/** A bar of glass over posters, as the choices make it, with a button to see a menu of it. */
@Composable
private fun GlassPreview(nav: Nav, titles: List<Title>, modifier: Modifier) {
    val type = LocalType.current; val shape = RoundedCornerShape(20.dp); val round = RoundedCornerShape(28.dp); val behind = ownBehind()
    Box(modifier.fillMaxWidth().height(150.dp).clip(shape).border(1.dp, Ink.line, shape), Alignment.Center) {
        Backdrop(titles, Modifier.fillMaxSize().keptBehind(behind))
        CompositionLocalProvider(LocalBehind provides behind) {
            val glass = if (Ink.glass) Modifier.glassy(round) else Modifier.background(Ink.panel, round)
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).then(glass).padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                for (t in listOf(Tab.Home, Tab.Explore, Tab.Search, Tab.Library)) Box(Modifier.size(46.dp).then(if (t == Tab.Home) Modifier.background(Color.White.copy(alpha = if (Ink.light) .6f else .15f), CircleShape) else Modifier), Alignment.Center) { TabIcon(t, 21.dp, if (t == Tab.Home) Ink.pandan else Ink.ivory) }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(10.dp).pressable(18.dp) {
                nav.sheet = menuOf(tr("A menu"), tr("Made as your glass is"), listOf(Doing(tr("Watch"), Icons.play) {}, Doing(tr("Download"), Icons.download) {}, Doing(tr("Share"), Icons.share, 2) {}), main = true, art = signArt(Icons.sparkle))
            }.then(if (Ink.glass) Modifier.glassy(RoundedCornerShape(18.dp)) else Modifier.background(Ink.panel, RoundedCornerShape(18.dp))).padding(horizontal = 14.dp, vertical = 8.dp)) { Txt(tr("Try a menu"), type.small.copy(color = Ink.ivory), maxLines = 1) }
        }
    }
}

/** The kinds of glass, each a piece of it over the same posters. */
@Composable
private fun GlassTiles(now: GlassStyle, titles: List<Title>, pick: (GlassLook) -> Unit) {
    val looks = GlassLook.entries.filter { it != GlassLook.Own || now.look == GlassLook.Own || now.own != null }
    Tiles(looks, looks.indexOf(now.look), { it.label }, { pick(it) }) { x ->
        val kind = barGlass(d = now.copy(look = x).dials); val behind = ownBehind(); val shape = RoundedCornerShape(16.dp)
        Box(Modifier.fillMaxSize()) {
            Backdrop(titles.drop(1), Modifier.fillMaxSize().keptBehind(behind))
            Box(Modifier.align(Alignment.Center).fillMaxWidth(.78f).height(34.dp).then(if (behind != null) LiquidGlass(behind, shape, kind) else Modifier.background(kind.tint.copy(alpha = kind.tint.alpha.coerceAtLeast(.6f)), shape).border(1.dp, Color.White.copy(alpha = kind.rim * .6f), shape)), Alignment.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { for (i in listOf(Icons.home, Icons.search, Icons.library)) Icon(i, 14.dp, Ink.ivory) }
            }
        }
    }
}
