@file:JvmName("ScrollKt")

package androidx.compose.foundation

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/** Scrolling is the app's own: a screen is always given whole. */
class ScrollState(initial: Int) {
    val value: Int = initial
    val maxValue: Int = 0
    val interactionSource: InteractionSource = MutableInteractionSource()
    suspend fun scrollTo(value: Int): Float = 0f
}
@Composable fun rememberScrollState(initial: Int = 0): ScrollState = remember { ScrollState(initial) }
fun Modifier.verticalScroll(state: ScrollState, enabled: Boolean = true, flingBehavior: FlingBehavior? = null, reverseScrolling: Boolean = false): Modifier = this
fun Modifier.horizontalScroll(state: ScrollState, enabled: Boolean = true, flingBehavior: FlingBehavior? = null, reverseScrolling: Boolean = false): Modifier = this
