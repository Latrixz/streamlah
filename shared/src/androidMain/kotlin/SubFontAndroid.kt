package com.streamlah

import androidx.compose.ui.text.font.FontFamily

/** Null too where the file only begins as a font does: Compose would close the app when it came to draw with it. */
actual fun subFontFamily(path: String, bytes: ByteArray): FontFamily? = runCatching {
    val file = java.io.File(path)
    if (android.os.Build.VERSION.SDK_INT >= 26) android.graphics.Typeface.Builder(file).build() ?: return null else android.graphics.Typeface.createFromFile(file)
    FontFamily(androidx.compose.ui.text.font.Font(file))
}.getOrNull()
