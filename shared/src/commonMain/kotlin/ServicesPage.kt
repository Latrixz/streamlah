package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** How a service's card ends: a key of the person's own, one that works without it, or a key to add. */
enum class KeyState { Own, Given, Missing }

/** A service, as a card of Services and keys. [onClick] null: nothing to open (Find online). */
class ServiceCard(val name: String, val hue: Color, val note: String, val state: KeyState, val word: String, val modifier: Modifier = Modifier, val onClick: (() -> Unit)?)

/** Service cards, two across where there is room, one on a phone; a remote goes card to card as they lie. */
@Composable
fun ServiceCards(cards: List<ServiceCard>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth < 520.dp) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in cards.chunked(cols)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                for (c in row) Card(c, Modifier.weight(1f).fillMaxHeight())
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Card(c: ServiceCard, modifier: Modifier) {
    val type = LocalType.current
    val shape = RoundedCornerShape(20.dp)
    val own = c.state == KeyState.Own
    Row(
        c.modifier.then(modifier).foundHere(c.name, shape).then(if (c.onClick != null) Modifier.pressable(20.dp, inside = shape, onClick = c.onClick) else Modifier)
            .background(Ink.raised, shape).border(1.dp, if (own) Ink.pandan.copy(alpha = .45f) else Ink.line, shape).padding(14.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        LetterLogo(c.name, c.hue, 38.dp)
        Column(Modifier.weight(1f)) { Txt(c.name, settingName(type).copy(fontWeight = FontWeight.SemiBold), maxLines = 1); Txt(c.note, settingNote(type), Modifier.padding(top = 2.dp), 3) }
        when (c.state) {
            KeyState.Own -> ValuePill(c.word, true)
            KeyState.Given -> ValuePill(c.word, false)
            KeyState.Missing -> Box(Modifier.background(Ink.line, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 7.dp)) { Txt(c.word, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), maxLines = 1) }
        }
    }
}

/** A service's own colour, for its letter. */
val SubtitlePlace.hue get() = Color(when (this) {
    SubtitlePlace.OpenSubtitles -> 0xFF1E8E4E; SubtitlePlace.SubDL -> 0xFF3A64C8; SubtitlePlace.SubSource -> 0xFFC83A6B; SubtitlePlace.Tmdb -> 0xFF0D7FA8
    SubtitlePlace.RealDebrid -> 0xFF2E7D32; SubtitlePlace.AllDebrid -> 0xFFE08A1E; SubtitlePlace.TorBox -> 0xFF6B3AD2; SubtitlePlace.IntroDb -> 0xFF4A4F5A
})
