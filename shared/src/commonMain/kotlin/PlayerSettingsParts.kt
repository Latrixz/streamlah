package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd

/*
 * The pictures of Settings → Player: the player as its settings make it, the two kinds of controls, what is skipped where,
 * and words that put streams first or last as chips.
 */

private val screenBrush = Brush.linearGradient(listOf(Color(0xFF3B2A5A), Color(0xFF7A3B4A), Color(0xFF1D1A2A)))

/** The player as the settings above it make it: its controls full or few, names on its buttons, the picture's size, a preview on the timeline, the time. */
@Composable
fun PlayerPreview(p: Prefs, tv: Boolean, modifier: Modifier = Modifier) {
    val type = LocalType.current; val white = Color.White
    val small = type.small.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = white.copy(alpha = .9f))
    Box(modifier.fillMaxWidth().height(if (LocalWide.current) 210.dp else 168.dp).clip(RoundedCornerShape(18.dp)).background(screenBrush)) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .7f)), startY = 120f)))
        Txt(tr("Preview"), type.small.copy(fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, color = white.copy(alpha = .8f)),
            Modifier.padding(12.dp).background(Color.Black.copy(alpha = .35f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp))
        if (p.playerClock) Txt("21:40 · 82%", small, Modifier.align(Alignment.TopEnd).padding(14.dp))
        // In the middle: back, pause, on; not with Minimal (a television always has them).
        if (!p.minimal || tv) Row(Modifier.align(Alignment.Center).offset(y = (-10).dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
            for ((icon, big) in listOf(PlayerIcons.replay to false, PlayerIcons.pause to true, PlayerIcons.ahead to false))
                Box(Modifier.size(if (big) 50.dp else 36.dp).background(Color.Black.copy(alpha = if (big) .18f else .3f), CircleShape), Alignment.Center) { Icon(icon, if (big) 22.dp else 16.dp, white) }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth()) {
                if (p.sizeMark) Txt("1080p", type.small.copy(fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = white), Modifier.align(Alignment.CenterEnd).border(1.dp, white.copy(alpha = .6f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                if (p.previews) Box(Modifier.padding(start = 140.dp).size(64.dp, 36.dp).background(Brush.linearGradient(listOf(Color(0xFF555A7A), Color(0xFFA0605A))), RoundedCornerShape(6.dp)).border(1.5.dp, white, RoundedCornerShape(6.dp)))
                else Spacer(Modifier.height(36.dp))
            }
            Box(Modifier.fillMaxWidth().height(4.dp).background(white.copy(alpha = .25f), CircleShape)) {
                Box(Modifier.fillMaxWidth(.38f).fillMaxHeight().background(Ink.pandan, CircleShape))
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Txt("18:32 / 46:00", small); Spacer(Modifier.weight(1f))
                for ((icon, name) in listOf(PlayerIcons.captions to tr("Subtitles"), PlayerIcons.audio to tr("Audio"), PlayerIcons.streams to tr("Streams")))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { Icon(icon, 15.dp, white); if (p.buttonNames && LocalWide.current) Txt(name, small) }
                if (tv && p.turnButtons) Icon(Icons.next, 15.dp, white)
            }
        }
    }
}

/** The two kinds of controls side by side, each drawn small: Full, with seeking in the middle and a top bar; Minimal, only the timeline and play. */
@Composable
fun ControlsTiles(minimal: Boolean, modifier: Modifier = Modifier, set: (Boolean) -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(12.dp), Arrangement.spacedBy(10.dp)) {
        for (few in listOf(false, true)) {
            val on = few == minimal; val shape = RoundedCornerShape(14.dp)
            Column(Modifier.weight(1f).pressable(14.dp) { set(few) }.background(Ink.base, shape).border(1.5.dp, if (on) Ink.pandan else Ink.line, shape).padding(8.dp), Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(9.dp)).background(screenBrush)) {
                    if (!few) {
                        Box(Modifier.align(Alignment.TopCenter).padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .3f), CircleShape))
                        Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(11.dp).background(Color.White.copy(alpha = .45f), CircleShape)); Box(Modifier.size(17.dp).background(Color.White.copy(alpha = .8f), CircleShape)); Box(Modifier.size(11.dp).background(Color.White.copy(alpha = .45f), CircleShape))
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .3f), CircleShape)) { Box(Modifier.fillMaxWidth(.4f).fillMaxHeight().background(Ink.pandan, CircleShape)) }
                }
                Column(Modifier.padding(horizontal = 2.dp)) {
                    Txt(if (few) tr("Minimal") else tr("Full"), type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold))
                    Txt(if (few) tr("Just the timeline and play") else tr("Seeking buttons and the top bar"), settingNote(type), maxLines = 2)
                }
            }
        }
    }
}

/** A timeline with what may be skipped on it: the intro and recap near the start, the credits at the end. */
@Composable
fun SkipStrip(modifier: Modifier = Modifier) {
    val type = LocalType.current
    val intro = Color(0xFF6FB6FF); val recap = Color(0xFFB79CFF); val credits = Color(0xFFFFB14A)
    Column(modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(6.dp).background(Ink.line, CircleShape)) {
            Spacer(Modifier.weight(.04f)); Box(Modifier.weight(.12f).fillMaxHeight().background(intro, CircleShape)); Spacer(Modifier.weight(.02f))
            Box(Modifier.weight(.06f).fillMaxHeight().background(recap, CircleShape)); Spacer(Modifier.weight(.62f)); Box(Modifier.weight(.12f).fillMaxHeight().background(credits, CircleShape)); Spacer(Modifier.weight(.02f))
        }
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(.04f)); Txt(tr("Intro"), type.small.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = intro), Modifier.weight(.14f))
            Txt(tr("Recap"), type.small.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = recap), Modifier.weight(.5f)); Spacer(Modifier.weight(.18f))
            Txt(tr("Credits"), type.small.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = credits), Modifier.weight(.14f))
        }
    }
}

/** Words a stream's name may say ([now], separated by commas) as chips, each taken away when tapped; a field adds one. [bad]: in red, as those played last. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordChips(name: String, example: String, now: String, bad: Boolean, modifier: Modifier = Modifier, set: (String) -> Unit) {
    val type = LocalType.current
    val words = remember(now) { now.split(',').map { it.trim() }.filter { it.isNotEmpty() } }
    val adding = remember { androidx.compose.foundation.text.input.TextFieldState() }
    // Several typed at once, separated by commas, are several chips.
    fun add() { val more = adding.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() && it !in words }; if (more.isNotEmpty()) set((words + more).distinct().joinToString(", ")); adding.setTextAndPlaceCursorAtEnd("") }
    Column(modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
        Txt(name, settingName(type), maxLines = 2)
        if (words.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (w in words) Row(Modifier.pressable(8.dp) { set((words - w).joinToString(", ")) }.background(Ink.line, RoundedCornerShape(8.dp)).padding(start = 10.dp, end = 8.dp, top = 5.dp, bottom = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Txt(w, type.small.copy(fontWeight = FontWeight.Bold, color = if (bad) Color(0xFFFF6A4D) else Ink.ivory))
                Icon(Icons.close, 10.dp, Ink.mute)
            }
        }
        Field(adding, example, Modifier.fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done, icon = Icons.plus) { add() }
    }
}

/** A setting's picture: its icon on a tile of its colour, a little smaller than on Settings' first page. */
@Composable
fun SettingIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color, size: Dp = 34.dp) = HueTile(icon, hue, size)
