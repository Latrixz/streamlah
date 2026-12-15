package com.streamlah

import androidx.compose.ui.text.font.FontFamily

actual fun subFontFamily(path: String, bytes: ByteArray): FontFamily? = runCatching { FontFamily(androidx.compose.ui.text.platform.Font("subfont:$path", bytes)) }.getOrNull()
