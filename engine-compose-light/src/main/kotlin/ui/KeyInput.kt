@file:JvmName("KeyInputModifierKt")

package androidx.compose.ui.input.key

import androidx.compose.ui.Modifier

/** Keys are the app's own (a keyboard, a remote): a screen gets its presses, not keys. */
fun Modifier.onPreviewKeyEvent(onPreviewKeyEvent: (KeyEvent) -> Boolean): Modifier = this
fun Modifier.onKeyEvent(onKeyEvent: (KeyEvent) -> Boolean): Modifier = this
