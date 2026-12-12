package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Downloads' first card: how many titles are kept and how much room they take, beside what is left where they go, as a bar;
 * pressed, what is downloaded. [free]: -1 where it can't be told.
 */
@Composable
fun StorageCard(titles: Int, used: Long, free: Long, place: String?, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.fillMaxWidth().pressable(20.dp, inside = shape, onClick = onClick).background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(18.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(44.dp).background(Ink.pandan.copy(alpha = .16f), RoundedCornerShape(13.dp)), Alignment.Center) { Icon(Icons.download, 22.dp, Ink.pandan) }
            Column(Modifier.weight(1f)) {
                Txt(if (titles == 0) tr("Nothing downloaded yet") else counted(titles, "title"), type.label.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                Txt(listOfNotNull(if (used > 0) tr("{1} used", sizeText(used)) else null, if (free >= 0) tr("{1} free", sizeText(free)) else null, place).joinToString("  ·  "), settingNote(type), Modifier.padding(top = 2.dp), 2)
            }
            Icon(Icons.forward, 16.dp, Ink.mute)
        }
        // What downloads take of what is left for them.
        if (free >= 0) {
            val part = if (used + free <= 0) 0f else (used.toFloat() / (used + free)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Ink.line)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(if (used > 0) part.coerceAtLeast(.015f) else 0f).background(Ink.pandan, RoundedCornerShape(4.dp)))
            }
        }
    }
}
