package com.streamlah

import androidx.compose.ui.text.font.FontFamily

/** Null too where the file only begins as a font does: drawing with it would fail later, in the middle of a page. */
actual fun subFontFamily(path: String, bytes: ByteArray): FontFamily? = runCatching {
    org.jetbrains.skia.FontMgr.default.makeFromData(org.jetbrains.skia.Data.makeFromBytes(bytes))?.close() ?: return null
    FontFamily(androidx.compose.ui.text.platform.Font("subfont:$path", bytes))
}.getOrNull()
