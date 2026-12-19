package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A TV asked once, before Home, which look it is to have ([Store.asksLook]), as the owner chose (board tv-look-choice, A):
 * Smooth, what suits a TV and kept by OK at once or Back, or the full look. Two cards side by side, Left and Right between them,
 * each with a still picture of what it means: nothing here moves, so a slow box draws it at once.
 */
@Composable
fun LookChoice() {
    val store = LocalStore.current; val type = LocalType.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true) { store.chooseLook(full = false) }
    Box(Modifier.fillMaxSize().ground()) {
        // The question below it, clear of it in a long language too (Tamil takes two lines).
        Logo(40.dp, Modifier.clearOfTop().padding(start = 28.dp, top = 20.dp))
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(start = 32.dp, end = 32.dp, top = 64.dp, bottom = 20.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Txt(tr("How should Streamlah look on this TV?"), type.hero.copy(fontSize = 32.sp, lineHeight = 36.sp, textAlign = TextAlign.Center), maxLines = 3)
            Txt(tr("Pick the one that feels right. Nothing else changes."), type.body.copy(textAlign = TextAlign.Center), maxLines = 3)
            Row(Modifier.padding(vertical = 14.dp).focusGroup(), Arrangement.spacedBy(28.dp), Alignment.Top) {
                LookCard(tr("Smooth"), tr("Quick on every TV. A still background, a ring on the poster you're on, rows that jump."), full = false, recommended = true, Modifier.focusRequester(first)) { store.chooseLook(full = false) }
                LookCard(tr("Full look"), tr("The background follows what you're on, posters grow, rows slide. Best on a fast TV box."), full = true, recommended = false) { store.chooseLook(full = true) }
            }
            Txt(tr("You can change this any time in {1}.", listOf(tr("Settings"), tr("Appearance"), tr("Graphics")).joinToString(" › ")), type.body.copy(textAlign = TextAlign.Center), maxLines = 2)
        }
    }
}

@Composable
private fun LookCard(name: String, says: String, full: Boolean, recommended: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    var on by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.width(340.dp).onFocusChanged { on = it.isFocused }.pressable(20.dp, onClick = onClick)
        .background(Ink.raised, shape).border(2.dp, if (on) Ink.pandan else Ink.line, shape).padding(14.dp)) {
        LookPicture(full)
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(name, type.row, Modifier.weight(1f, fill = false))
            if (recommended) Txt(tr("Recommended"), type.small.copy(color = Ink.on), Modifier.background(Ink.pandan, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        Txt(says, type.body, Modifier.padding(top = 4.dp), maxLines = 4)
    }
}

/** A still drawing of Home in each look: flat posters with a ring on one, or a coloured background with the one reached grown. */
@Composable
private fun LookPicture(full: Boolean) {
    val posters = listOf(0xFF3A1C71 to 0xFFFFAF7B, 0xFF0F2027 to 0xFF2C5364, 0xFF42275A to 0xFF734B6D, 0xFF134E5E to 0xFF71B280, 0xFF614385 to 0xFF516395, 0xFFE65C00 to 0xFFF9D423)
    val behind = if (full) Brush.radialGradient(listOf(Color(0xFFD76D77), Color(0xFF3A1C71), Color(0xFF101217)), center = androidx.compose.ui.geometry.Offset(560f, 0f), radius = 700f)
        else Brush.linearGradient(listOf(Color(0xFF101217), Color(0xFF101217)))
    Box(Modifier.fillMaxWidth().height(140.dp).background(behind, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(110.dp, 9.dp).background(if (full) Color(0x8CFFFFFF) else Color(0xFF2A2D34), RoundedCornerShape(5.dp)))
            Box(Modifier.size(72.dp, 7.dp).background(if (full) Color(0x4DFFFFFF) else Color(0xFF22252B), RoundedCornerShape(4.dp)))
        }
        Row(Modifier.align(Alignment.BottomStart), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
            posters.take(if (full) 5 else 6).forEachIndexed { i, (a, b) ->
                val big = full && i == 0
                val w: Dp = if (big) 56.dp else 40.dp
                Box(Modifier.size(w, w * 1.45f).then(if (!full && i == 0) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(7.dp)).padding(3.dp) else Modifier)
                    .background(Brush.linearGradient(listOf(Color(a), Color(b))), RoundedCornerShape(if (!full && i == 0) 4.dp else 6.dp)))
            }
        }
    }
}
