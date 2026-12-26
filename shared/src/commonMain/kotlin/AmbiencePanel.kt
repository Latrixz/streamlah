package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How loud a sound begins. */
private const val BEGINS = 60

/**
 * Atmosphere's lines, in the reader's panel and in Settings, Novel reader: on or off, ready scenes, the sounds to make one's own of, and
 * a volume for each that plays. [heard]: in Settings, where no novel is open, what is chosen is heard for a few seconds.
 */
internal fun LazyListScope.ambienceLines(store: Store, heard: Boolean, name: Boolean) {
    val a = store.prefs.ambience
    fun set(to: Ambience) { store.setPrefs { it.copy(ambience = to) }; if (heard) store.ambience.hear(if (to.on) to.mix else emptyMap()) }
    if (name) heading(tr("Atmosphere"))
    item("ambience", SettingRow) { Pick(tr("Sounds behind the book"), a.on, value = if (a.on) tr("On") else tr("Off"), lead = { SettingIcon(Icons.fire, Hue.orange) }) { set(a.copy(on = !a.on)) } }
    heading(tr("Scenes"))
    item("ambience scenes") {
        val along = rememberScrollState()
        Row(Modifier.fillMaxWidth().mouseDrags(along).horizontalScroll(along).padding(vertical = 3.dp), Arrangement.spacedBy(10.dp)) {
            for (s in Scene.entries) if (s != Scene.Mine || a.own.isNotEmpty()) SceneCard(s, a.on && a.now == s) { set(a.with(s)) }
        }
    }
    heading(tr("Sounds"))
    item("ambience sounds") {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (line in NatureSound.entries.chunked(4)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for (s in line) { val on = a.on && s in a.mix; SoundTile(s, on, Modifier.weight(1f)) { set(a.with(s, if (on) null else a.mix[s] ?: BEGINS)) } }
                repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    if (a.on) for ((s, v) in a.mix) item("ambience ${s.key}", SettingRow) { VolumeLine(s, v) { set(store.prefs.ambience.with(s, it)) } }
    // Neither makes a sound: nothing is heard for them in Settings.
    item("ambience moving", SettingRow) { Pick(tr("Moving background"), a.moving, note = tr("The scene you hear, drawn softly behind the words"), value = if (a.moving) tr("On") else tr("Off")) { store.setPrefs { it.copy(ambience = it.ambience.copy(moving = !a.moving)) } } }
    if (a.moving) item("ambience strength", SettingRow) { NumberDial(tr("Background strength"), a.strength, 10..100, 10, track = true) { v -> store.setPrefs { it.copy(ambience = it.ambience.copy(strength = v)) } } }
}

@Composable
private fun SceneCard(s: Scene, on: Boolean, pick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.pressable(14.dp, onClick = pick).size(128.dp, 84.dp).background(Brush.linearGradient(listOf(Color(s.from), Color(s.to))), shape)
        .then(if (on) Modifier.border(2.5.dp, Ink.pandan, shape) else Modifier).padding(10.dp)) {
        Icon(s.icon, 24.dp, Color.White.copy(alpha = .85f), Modifier.align(Alignment.TopEnd))
        Txt(s.label, LocalType.current.small.copy(color = Color.White, fontWeight = FontWeight.Bold, lineHeight = 16.sp), Modifier.align(Alignment.BottomStart), 2)
    }
}

@Composable
private fun SoundTile(s: NatureSound, on: Boolean, modifier: Modifier, turn: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.pressable(14.dp, onClick = turn).heightIn(min = 70.dp).background(Ink.raised, shape).then(if (on) Modifier.border(1.5.dp, Ink.pandan, shape) else Modifier)
        .padding(horizontal = 4.dp, vertical = 10.dp), Arrangement.spacedBy(5.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(s.icon, 24.dp, if (on) s.hue else Ink.mute)
        Txt(s.label, LocalType.current.small.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), maxLines = 1)
    }
}

/** A sound's volume on one line: its track dragged or tapped, a remote's left and right a step at a time. */
@Composable
private fun VolumeLine(s: NatureSound, now: Int, set: (Int) -> Unit) {
    val type = LocalType.current; val to by rememberUpdatedState(set); val at by rememberUpdatedState(now)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val end = LocalEnd.current
    Row(Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
        if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) false
        else { if (e.type == KeyEventType.KeyDown) to((at + if ((e.key == Key.DirectionRight) != rtl) 5 else -5).coerceIn(5, 100)); true }
    }.pressable(14.dp, inside = end?.ring) {}.background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 7.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(s.icon, 20.dp, s.hue)
        Txt(s.label, settingName(type), Modifier.width(96.dp), 1)
        DialTrack((now - 5) / 95f, rtl, Modifier.weight(1f)) { f -> to((5 + f * 95 + .5f).toInt().coerceIn(5, 100)) }
        Txt("$now%", type.small.copy(textAlign = TextAlign.End), Modifier.width(42.dp), 1)
    }
}

/** Over the reader's keys: what plays behind the novel, paused and played again here. It comes and goes with them. */
@Composable
internal fun AmbienceBar(store: Store, modifier: Modifier = Modifier) {
    val a = store.prefs.ambience; val type = LocalType.current
    // Paused here, it stays to be played again; never turned on, there is none.
    var used by remember { mutableStateOf(a.on) }
    if (a.on) SideEffect { used = true }
    if (!a.on && !used) return
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(a.now.icon, 22.dp, if (a.on) Ink.pandan else Color.White.copy(alpha = .5f))
        Column(Modifier.weight(1f)) {
            Txt(a.now.label, type.label.copy(color = Color.White), maxLines = 1)
            Txt(a.mix.keys.joinToString("  ·  ") { it.label }, type.small.copy(color = Color.White.copy(alpha = .7f)), maxLines = 1)
        }
        PlayerKey(if (a.on) Icons.pause else Icons.play, if (a.on) tr("Pause") else tr("Play"), 40, Color.White) { store.setPrefs { it.copy(ambience = it.ambience.copy(on = !it.ambience.on)) } }
    }
}
