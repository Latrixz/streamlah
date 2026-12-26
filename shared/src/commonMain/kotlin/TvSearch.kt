package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The keys of Streamlah TV's own keyboard, six along: what a remote types a title's name with, without the system's keyboard over the page. */
private val TV_KEYS = listOf("abcdef", "ghijkl", "mnopqr", "stuvwx", "yz1234", "567890")
/** How wide Streamlah TV's search column is: the keys, the box above them and what it suggests below. */
val TV_KEYS_WIDTH = (6 * 44 + 5 * 6).dp
/** How tall the box and the keys are together, for what it suggests to fit under them. */
val TV_KEYS_HEIGHT = (52 + 14 + 7 * 40 + 7 * 6).dp

/**
 * Streamlah TV's Search, on the left (design board tv-lite-search): the box, a remote's own keyboard under it (each key types its letter
 * into [query], which searches once typing rests, as the system's keyboard did), Space, Delete and Clear, then [below] (what it suggests,
 * or the searches made lately). The box is still the system's too: pressed, its keyboard comes, with its voice and every other script.
 * [first] is on the first key: the remote comes to it from the tabs and after a search.
 */
@Composable
fun TvSearchKeys(query: TextFieldState, first: FocusRequester, box: @Composable (Modifier) -> Unit, below: @Composable ColumnScope.() -> Unit, modifier: Modifier = Modifier) {
    val type = LocalType.current
    // A phone that controls this TV types in it too.
    androidx.compose.runtime.DisposableEffect(query) { RemoteTyping.tv = query; onDispose { if (RemoteTyping.tv === query) RemoteTyping.tv = null } }
    Column(modifier.width(TV_KEYS_WIDTH).fillMaxHeight()) {
        box(Modifier.fillMaxWidth())
        Spacer(Modifier.height(14.dp))
        // Each key knows its neighbours: an arrow goes to the next key at once; past the keys' edge it is the page's (the tabs, what is found, the box).
        val at = remember { List(TV_KEYS.size * 6 + 3) { if (it == 0) first else FocusRequester() } }
        fun near(i: Int, k: Key): Int? {
            val (r, c) = if (i < TV_KEYS.size * 6) i / 6 to i % 6 else TV_KEYS.size to (i - TV_KEYS.size * 6) * 2
            return when (k) {
                Key.DirectionLeft -> if (i >= TV_KEYS.size * 6) (i - 1).takeIf { it >= TV_KEYS.size * 6 } else (i - 1).takeIf { c > 0 }
                Key.DirectionRight -> if (i >= TV_KEYS.size * 6) (i + 1).takeIf { it < at.size } else (i + 1).takeIf { c < 5 }
                Key.DirectionUp -> if (r == 0) null else if (r == TV_KEYS.size) (r - 1) * 6 + c else i - 6
                Key.DirectionDown -> if (r == TV_KEYS.size) null else if (r == TV_KEYS.size - 1) TV_KEYS.size * 6 + c / 2 else i + 6
                else -> null
            }
        }
        fun Modifier.keyed(i: Int) = focusRequester(at[i]).onPreviewKeyEvent { e ->
            if (e.key !in setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown)) return@onPreviewKeyEvent false
            val to = near(i, e.key) ?: return@onPreviewKeyEvent false
            if (e.type == KeyEventType.KeyDown) runCatching { at[to].requestFocus() }
            true
        }
        // Come back to from what is found, the remote lands on the key it left, not the one nearest where it was.
        Column(Modifier.focusRestorer(first).focusGroup(), Arrangement.spacedBy(6.dp)) {
            for ((r, line) in TV_KEYS.withIndex()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((c, ch) in line.withIndex()) {
                    val k = ch.toString()
                    // A letter is no phrase: said by its description, never shown as words to translate.
                    TvKey(k, 44.dp, Modifier.keyed(r * 6 + c), { query.edit { append(k) } }) { Txt(k, type.label.copy(color = Ink.ivory)) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val w = (TV_KEYS_WIDTH - 12.dp) / 3; val n = TV_KEYS.size * 6
                TvKey(tr("Space bar"), w, Modifier.keyed(n), { query.edit { append(" ") } }) { Txt(tr("Space bar"), type.small.copy(color = Ink.ivory)) }
                TvKey(tr("Delete"), w, Modifier.keyed(n + 1), { query.edit { if (length > 0) delete(length - 1, length) } }) { Icon(Icons.back, 18.dp, Ink.ivory) }
                TvKey(tr("Clear"), w, Modifier.keyed(n + 2), { query.clearText() }) { Txt(tr("Clear"), type.small.copy(color = Ink.ivory)) }
            }
        }
        below()
    }
}

@Composable
private fun TvKey(said: String, width: Dp, modifier: Modifier, onPress: () -> Unit, face: @Composable () -> Unit) {
    Box(modifier.pressable(10.dp, hoverRing = false, onClick = onPress).testTag("tvKey").semantics { contentDescription = said }.size(width, 40.dp).background(Ink.raised, RoundedCornerShape(10.dp)), Alignment.Center) {
        Box(Modifier.clearAndSetSemantics {}) { face() }
    }
}
