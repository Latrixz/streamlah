@file:JvmName("ComposedModifierKt")

package androidx.compose.ui

import androidx.compose.runtime.Composer

@JvmName("materializeModifier") fun Composer.materialize(modifier: Modifier): Modifier = modifier
