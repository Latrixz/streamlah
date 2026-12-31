package com.streamlah

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** How a remote or a keyboard comes to the music at the foot of the page, and leaves it. */
object MusicFocus {
    /** Its play and pause: where the focus comes in. */
    val play = FocusRequester()
    /** The tab's page: gone back to where the focus was in it. */
    val page = FocusRequester()
    /** It is on the screen. */
    var there by mutableStateOf(false)
    /** The focus is in it. */
    var inside = false

    /** An arrow: to what lies that way; down from the last thing on a page, to the music, and up from there to where the focus was on the page (a tab's: [nav]). */
    fun arrow(moves: FocusManager, way: FocusDirection, nav: Nav): Boolean {
        val within = inside
        if (within && way == FocusDirection.Up && nav.stack.isEmpty() && runCatching { page.requestFocus() }.getOrDefault(false) && !inside) return true
        return moves.moveFocus(way) || way == FocusDirection.Down && there && !within && runCatching { play.requestFocus() }.getOrDefault(false)
    }
}

/** What plays at the foot, for a remote's arrows: they come in on play and pause, from there to each of its buttons. */
@Composable
internal fun Modifier.musicFocus(): Modifier {
    DisposableEffect(Unit) { MusicFocus.there = true; onDispose { MusicFocus.there = false; MusicFocus.inside = false } }
    return onFocusChanged { MusicFocus.inside = it.hasFocus }.focusProperties { onEnter = { MusicFocus.play.requestFocus() } }.focusGroup()
}

/** On a television what takes the focus isn't left under the music at the foot: a page goes on until it is clear of it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun clearOfMusic(tv: Boolean): ProvidedValue<*> {
    val usual = LocalBringIntoViewSpec.current; val room = with(LocalDensity.current) { 84.dp.toPx() }
    val spec = if (!tv) usual else remember(usual, room) { object : BringIntoViewSpec {
        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION") override val scrollAnimationSpec get() = usual.scrollAnimationSpec
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
            val by = usual.calculateScrollDistance(offset, size, containerSize)
            // Only a page's own height, not a short list or what is taller than the room there is.
            return if (!MusicFocus.there || containerSize < room * 4 || size > containerSize - room) by else maxOf(by, offset + size - (containerSize - room))
        }
    } }
    return LocalBringIntoViewSpec provides spec
}
