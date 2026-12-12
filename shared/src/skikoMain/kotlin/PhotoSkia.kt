package com.streamlah

import org.jetbrains.skia.*

/** Skia reads a photo held the way it was taken: its image is turned as the file says. */
actual fun squarePhoto(bytes: ByteArray, px: Int, quality: Int): ByteArray? = runCatching {
    val image = Image.makeFromEncoded(bytes)
    middle(image, px).encodeToData(EncodedImageFormat.JPEG, quality)?.bytes
}.getOrNull()

/** The middle square of [image], [px] across at most. */
private fun middle(image: Image, px: Int): Image {
    val side = minOf(image.width, image.height); val out = minOf(px, side).coerceAtLeast(1)
    val surface = Surface.makeRasterN32Premul(out, out)
    surface.canvas.drawImageRect(image, Rect.makeXYWH((image.width - side) / 2f, (image.height - side) / 2f, side.toFloat(), side.toFloat()),
        Rect.makeWH(out.toFloat(), out.toFloat()), SamplingMode.LINEAR, null, true)
    return surface.makeImageSnapshot()
}
