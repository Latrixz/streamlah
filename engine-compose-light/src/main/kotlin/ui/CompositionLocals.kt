@file:JvmName("CompositionLocalsKt")

package androidx.compose.ui.platform

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.NoFocus

val LocalFocusManager: ProvidableCompositionLocal<FocusManager> = staticCompositionLocalOf { NoFocus }
val LocalSoftwareKeyboardController: ProvidableCompositionLocal<SoftwareKeyboardController?> = staticCompositionLocalOf { null }
