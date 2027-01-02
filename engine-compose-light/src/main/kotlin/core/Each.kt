package com.streamlah.compose.light

import androidx.compose.ui.CombinedModifier
import androidx.compose.ui.Modifier

/** What [this] is made of, the outermost first. */
internal fun Modifier.each(): List<Modifier> = if (this is CombinedModifier) outer.each() + inner.each() else listOf(this)
