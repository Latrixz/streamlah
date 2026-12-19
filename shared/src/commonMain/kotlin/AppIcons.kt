package com.streamlah

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The app's icon on the home screen, the Dock or the taskbar, as the person chooses (GitHub issue 27): drawn by brand/make.py, each
 * platform's copy named by [id]. Christmas's Reindeer isn't among them: it stands in for Classic by itself ([shownIcon]).
 */
enum class AppIcon(val word: String, val id: String, val ground: Pair<Long, Long>, val mark: Pair<Long, Long>) {
    Classic("Classic", "classic", 0xFF1D2026 to 0xFF0B0C0F, 0xFFC7F24A to 0xFFF5F1E8),
    Ivory("Ivory", "ivory", 0xFFFBF8F1 to 0xFFECE6D8, 0xFF4E7A0B to 0xFF17181C),
    Mono("Monochrome", "mono", 0xFF000000 to 0xFF000000, 0xFFF5F1E8 to 0xFF8E8F8A),
    Sunset("Sunset", "sunset", 0xFFFF9A4D to 0xFFE2366F, 0xFFFFF1C9 to 0xFFFFFFFF),
    Ocean("Ocean", "ocean", 0xFF13508F to 0xFF071A33, 0xFF5FE3B5 to 0xFFF5F1E8);
    val label get() = tr(word)
}

/** Christmas's icon, from 1 to 25 December in place of Classic, where the platform has it ([Platform.christmasIcon]). */
const val CHRISTMAS_ICON = "reindeer"

/** The icon to show today: the one chosen, or at Christmas the Reindeer for one who kept Classic. */
fun shownIcon(chosen: AppIcon, today: String, christmas: Boolean) = if (chosen == AppIcon.Classic && christmas && snowSeason(today)) CHRISTMAS_ICON else chosen.id

fun Store.shownIcon(today: String = platform.today()) = shownIcon(prefs.appIcon, today, platform.christmasIcon)

/** One icon, as small as a tile: its ground and the mark in its colours. */
@Composable
fun AppIconPicture(icon: AppIcon, modifier: Modifier = Modifier) {
    val v = remember(icon) { iconMark(Color(icon.mark.first), Color(icon.mark.second)) }
    Box(modifier.clip(RoundedCornerShape(22)).background(Brush.verticalGradient(listOf(Color(icon.ground.first), Color(icon.ground.second))))) {
        Image(rememberVectorPainter(v), null, Modifier.fillMaxSize())
    }
}

/** The icons to choose from, in a row that wraps; the one in use ringed. A remote or a keyboard goes along them. */
@Composable
fun AppIconTiles(now: AppIcon, pick: (AppIcon) -> Unit) {
    val type = LocalType.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth < 380.dp) 3 else 5
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in AppIcon.entries.chunked(cols)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for (i in row) {
                    val on = i == now; val shape = RoundedCornerShape(14.dp)
                    Column(Modifier.weight(1f).semantics { selected = on; role = Role.RadioButton }.pressable(14.dp, inside = shape) { pick(i) }
                        .background(Ink.raised, shape).border(if (on) 2.dp else 1.dp, if (on) Ink.pandan else Ink.line, shape).padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppIconPicture(i, Modifier.size(52.dp))
                        Txt(i.label, type.small.copy(color = if (on) Ink.ivory else Ink.mute), maxLines = 1)
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
