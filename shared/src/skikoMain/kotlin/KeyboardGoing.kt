package com.streamlah

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity

@Composable
actual fun keyboardGoing(): Int = WindowInsets.ime.getBottom(LocalDensity.current)
