package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * An episode or chapter only looked at (Lims, Discord): nothing of it is kept, not its place, its mark, the time watched nor
 * what trackers are told ([Screen.Play.preview], [Screen.Read.preview], [Screen.Novel.preview]). From a held episode's or chapter's
 * menu always; where the person asked for it ([Orders.askPlace]), pressing one out of order asks first.
 */

/** Which way an episode is from where one is in its title: the one one is at or the next ([Here]), further back or ahead; nothing begun yet, [Start]. */
internal enum class Way2 { Here, Start, Back, Ahead }

private fun Episode.isAs(e: Episode) = data == e.data || number != null && number == e.number && (season ?: 1) == (e.season ?: 1) &&
    // Chapter 44 and 44.5 have one whole number: their names tell them apart.
    (season != null || (MangaParts.numberIn(name) ?: number) == (MangaParts.numberIn(e.name) ?: e.number))

/** The way to [e] from [here] in [line], the order they play in. Extras, or what isn't in one line with it, count as further back: the place is kept first. */
internal fun wayTo(line: List<Episode>, here: Episode?, e: Episode): Way2 {
    if (here == null) return Way2.Start
    if (e.isAs(here)) return Way2.Here
    if (e.season == 0 && here.season != 0) return Way2.Back
    val at = line.indexOfFirst { it.data == here.data }.let { if (it < 0) line.indexOfFirst { x -> x.isAs(here) } else it }
    val to = line.indexOfFirst { it.data == e.data }
    if (at < 0 || to < at) return Way2.Back
    // The same chapter by another group stands between one and the next.
    val next = line.drop(at + 1).firstOrNull { !it.isAs(here) }
    return if (next != null && e.isAs(next)) Way2.Here else Way2.Ahead
}

/** Where the person is in a title: by its place in Keep watching, else the first episode not seen once some are. Null: nothing begun. */
internal fun hereIn(all: List<Episode>, p: Progress?, marks: Map<String, Float>): Episode? =
    p?.let { Episode(it.episode, it.season, it.number, it.data, null, null, null) }?.let { placeOf(all, it) ?: it }
        ?: if (all.any { marks[it.id] == 1f }) queue(all, all.first()).firstOrNull { marks[it.id] != 1f } else null

/** The pill of a preview: that it is one, and pressed, what to do about it. */
@Composable
private fun PreviewKey(modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(19.dp)
    Row(modifier.pressable(19.dp, onClick = onClick).smokeGlass(shape, Color(0xE6181A20), CARD_VEIL).border(1.dp, Ink.glow.copy(alpha = .7f), shape).heightIn(min = 38.dp).padding(start = 12.dp, end = 15.dp).testTag("previewing"),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(eyeOn, 17.dp, Ink.glow); Txt(tr("Previewing"), LocalType.current.small.copy(color = Ink.glow, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/** What the pill asks: to go on so, or to keep the place from here on. */
private fun previewSheet(store: Store, t: Title, e: Episode, after: () -> Unit, keep: () -> Unit): Sheet {
    val at = store.known(t)?.let { hereIn(it.episodes, store.progress(t), store.marks(t)) }?.takeIf { !it.isAs(e) }
    return menuOf(e.label, null, listOf(
        Doing(tr("Go on previewing"), eyeOn, 0) { after() },
        Doing(tr("Keep my place here"), Icons.bookmark, 1) { keep(); after() },
    ), main = true, over = t.name, note = listOfNotNull(tr("Nothing here is kept: no history, no marks, and your trackers aren't told."), at?.let { tr("Your place stays at {1}", atSaid(it, t.read)) }).joinToString("\n"), art = posterArt(t))
}

/** Over the video, with the controls: under the bar on top, at its end. A remote's Up comes to it, as to [NextSourcePill], whose place it takes. */
@Composable
internal fun BoxScope.PreviewPill(s: Screen.Play, nav: Nav, player: Player, shown: Boolean, barFoot: Float, root: FocusRequester) {
    val store = LocalStore.current; var on by remember(s) { mutableStateOf(false) }
    val up = shown || on
    DisposableEffect(s, up) { s.pillUp = up; onDispose { s.pillUp = false; if (s.pillOn) { s.pillOn = false; runCatching { root.requestFocus() } } } }
    if (!up) return
    fun leave() { on = false; s.pillOn = false; runCatching { root.requestFocus() } }
    store.platform.BackHandler(on) { leave() }
    val top = with(LocalDensity.current) { barFoot.toDp() }.takeIf { it > 0.dp } ?: (store.platform.topBar + if (store.playsShort(s.title)) 76.dp else 24.dp)
    PreviewKey(Modifier.align(Alignment.TopEnd).padding(top = top).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(end = if (LocalWide.current) 24.dp else 14.dp, top = 4.dp)
        .onFocusChanged { on = it.hasFocus; s.pillOn = it.hasFocus }.onPreviewKeyEvent { e ->
            // Its arrows lead back to the video, whichever.
            if (e.key != Key.DirectionDown && e.key != Key.DirectionUp && e.key != Key.DirectionLeft && e.key != Key.DirectionRight) false
            else { if (e.type == KeyEventType.KeyDown) leave(); true }
        }.focusRequester(s.pill)) {
        nav.sheet = previewSheet(store, s.title, s.episodes[s.index], ::leave) {
            val e = s.episodes[s.index]; s.preview = false
            if (player.showing) { store.openedIn(s, e); store.watchedIn(s, e, player.positionMs, player.durationMs) }
        }
    }
}

/** Under a reader's top bar, at its end, while the bars are shown. [keep]: the place from here on is kept, and this one now. */
@Composable
internal fun ColumnScope.ReaderPreview(t: Title, e: Episode, nav: Nav, after: () -> Unit, keep: () -> Unit) {
    val store = LocalStore.current
    PreviewKey(Modifier.align(Alignment.End).padding(end = 12.dp, top = 8.dp)) { nav.sheet = previewSheet(store, t, e, after, keep) }
}
