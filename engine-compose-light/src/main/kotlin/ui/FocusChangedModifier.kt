@file:JvmName("FocusChangedModifierKt")

package androidx.compose.ui.focus

import androidx.compose.ui.Modifier

/** Focus is the app's own, in its panel: a screen hears nothing of it. */
fun Modifier.onFocusChanged(onFocusChanged: (FocusState) -> Unit): Modifier = this
