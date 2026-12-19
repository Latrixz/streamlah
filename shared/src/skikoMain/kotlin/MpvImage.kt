package com.streamlah

import androidx.compose.ui.graphics.toComposeImageBitmap

actual typealias MpvImage = org.jetbrains.skia.Image
actual fun dropImage(i: MpvImage) = i.close()
actual fun MpvImage.bitmap(): androidx.compose.ui.graphics.ImageBitmap = toComposeImageBitmap()
