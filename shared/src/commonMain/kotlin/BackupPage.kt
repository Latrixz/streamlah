package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One of a page's main actions, as a big tile: Back up, Restore. [lit]: the one most come for, in the accent; [badge]: a word on how it will go. */
class BigTile(val icon: ImageVector, val title: String, val note: String, val lit: Boolean, val badge: String?, val modifier: Modifier, val onClick: () -> Unit)

/** Big tiles side by side where there is room, one under another on a phone, where each lies on its side. */
@Composable
fun BigTiles(vararg tiles: BigTile) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side = maxWidth >= 520.dp
        if (side) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) { for (t in tiles) Tile(t, true, Modifier.weight(1f).fillMaxHeight()) }
        else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { for (t in tiles) Tile(t, false, Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun Tile(t: BigTile, tall: Boolean, modifier: Modifier) {
    val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    val ground = if (t.lit) Brush.linearGradient(listOf(Ink.pandan.copy(alpha = if (Ink.light) .16f else .14f), Ink.pandan.copy(alpha = .03f))) else Brush.linearGradient(listOf(Ink.raised, Ink.raised))
    val icon = @Composable {
        Box(Modifier.size(44.dp).background(if (t.lit) Ink.pandan else Ink.line, RoundedCornerShape(13.dp)), Alignment.Center) { Icon(t.icon, 22.dp, if (t.lit) Ink.on else Ink.ivory) }
    }
    val words = @Composable { m: Modifier ->
        Column(m) {
            Txt(t.title, type.label.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), maxLines = 2)
            Txt(t.note, settingNote(type), Modifier.padding(top = 3.dp), 4)
            if (t.badge != null) Row(Modifier.padding(top = 10.dp).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(Ink.pandan, CircleShape)); Txt(t.badge, type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), maxLines = 2)
            }
        }
    }
    val m = t.modifier.then(modifier).foundHere(t.title, shape).pressable(20.dp, inside = shape, onClick = t.onClick).background(ground, shape).border(1.dp, if (t.lit) Ink.pandan.copy(alpha = .4f) else Ink.line, shape).padding(18.dp)
    if (tall) Column(m, Arrangement.spacedBy(12.dp)) { icon(); words(Modifier) }
    else Row(m, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { icon(); words(Modifier.weight(1f)) }
}

/** The backup's password: the field, what it keeps and what is lost without it, and that a forgotten one is gone. */
@Composable
fun PasswordCard(pass: TextFieldState) {
    val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().background(Ink.raised, shape).padding(12.dp), Arrangement.spacedBy(10.dp)) {
        Field(pass, tr("Password (optional)"), Modifier.fillMaxWidth(), ImeAction.Done, hidden = true, ground = Ink.base) {}
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val with = @Composable { m: Modifier -> Side(tr("With a password"), tr("Sign-ins to trackers, media servers and subtitle sites, debrid keys and friends come back too."), Color(0xFF5FE3B5), pass.text.isNotEmpty(), m) }
            val without = @Composable { m: Modifier -> Side(tr("Without one"), tr("You sign in again after restoring, and your friends add you again. It still holds your keys for services: keep it to yourself."), Ink.ivory, pass.text.isEmpty(), m) }
            if (maxWidth >= 520.dp) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) { with(Modifier.weight(1f).fillMaxHeight()); without(Modifier.weight(1f).fillMaxHeight()) }
            else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { with(Modifier.fillMaxWidth()); without(Modifier.fillMaxWidth()) }
        }
        Txt(tr("A forgotten password can't be got back."), settingNote(type).copy(color = Color(0xFFFFB14A)), Modifier.padding(start = 4.dp, bottom = 2.dp), 2)
    }
}

@Composable
private fun Side(title: String, text: String, hue: Color, now: Boolean, modifier: Modifier) {
    val type = LocalType.current
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.background(Ink.base, shape).border(1.dp, if (now) hue.copy(alpha = .35f) else Color.Transparent, shape).padding(12.dp)) {
        Txt(title, type.small.copy(color = hue, fontWeight = FontWeight.Bold, fontSize = 13.sp), maxLines = 2)
        Txt(text, settingNote(type), Modifier.padding(top = 3.dp), 5)
    }
}
