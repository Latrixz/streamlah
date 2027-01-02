package com.streamlah

import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap

actual typealias MpvImage = org.jetbrains.skia.Image
actual fun dropImage(i: MpvImage) = i.close()
actual fun MpvImage.bitmap(): androidx.compose.ui.graphics.ImageBitmap = toComposeImageBitmap()
actual fun MpvImage.glance(ratio: Float): IntArray? = runCatching {
    val at = fitted(width.toFloat(), height.toFloat(), ratio); val w = GLANCE_W * 6; val h = GLANCE_H * 6
    val out = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(w, h) }
    org.jetbrains.skia.Canvas(out).drawImageRect(this, org.jetbrains.skia.Rect.makeLTRB(at.left * width, at.top * height, at.right * width, at.bottom * height), org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), org.jetbrains.skia.SamplingMode.LINEAR, null, true)
    glanceOf(out.asComposeImageBitmap())
}.getOrNull()
