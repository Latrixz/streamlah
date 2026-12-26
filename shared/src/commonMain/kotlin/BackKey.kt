package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type

/**
 * A remote's Back, pressed on something inside a page that takes the focus itself (the player, for its keys), goes back at once. Left to
 * Compose, a Back that nothing took steps the focus out of the button onto the page, and the system never hears of it: Shorts'
 * episodes took two (353a75e6), the player's bar never went away (Telegram 2364). What is inside is still asked first.
 */
@Composable fun Modifier.backAtOnce(on: Boolean): Modifier {
    val back = LocalStore.current.platform.goBack() ?: return this
    val now by rememberUpdatedState(back)
    // Only a press that began here: the release of one that closed something else isn't another.
    val pressed = remember { mutableStateOf(false) }
    return if (!on) this else onKeyEvent { e ->
        if (e.key != Key.Back) return@onKeyEvent false
        if (e.type == KeyEventType.KeyDown) pressed.value = true
        else if (e.type == KeyEventType.KeyUp && pressed.value) { pressed.value = false; now() }
        true
    }
}
