package com.streamlah

import androidx.compose.ui.graphics.toComposeImageBitmap
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.*

/** An AVIF sequence's pictures, which Skia can't read: the system's, or a player's. Null where it has one. */
internal expect suspend fun sequenceFrames(bytes: ByteArray, path: String, w: Int): Frames?
internal expect fun fileBytes(path: String): ByteArray?

actual fun ImageRequest.Builder.moving(): ImageRequest.Builder = this

actual suspend fun pageFrames(path: String, w: Int): Frames? = withContext(Dispatchers.Default) {
    val bytes = fileBytes(path) ?: return@withContext null
    runCatching { when {
        isAvifSequence(bytes) -> sequenceFrames(bytes, path, w)
        isGif(bytes) || isMovingWebp(bytes) -> skiaFrames(bytes, w)
        else -> null
    } }.getOrNull()
}

/** A GIF's or an animated WebP's pictures, as Skia reads them. */
private fun skiaFrames(bytes: ByteArray, w: Int): Frames? {
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    try {
        val n = codec.frameCount; if (n < 2) return null
        val info = codec.framesInfo; val picks = movingPicks(n)
        val (pw, ph) = movingSize(codec.width, codec.height, w, picks.size)
        val whole = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(codec.width, codec.height)) }
        val pictures = ArrayList<androidx.compose.ui.graphics.ImageBitmap>(); val ms = ArrayList<Int>()
        for (r in picks) {
            // Each as it shows: the codec draws in the pictures it is laid over.
            whole.erase(0); codec.readPixels(whole, r.first)
            val surface = Surface.makeRasterN32Premul(pw, ph)
            surface.canvas.drawImageRect(Image.makeFromBitmap(whole), Rect.makeWH(codec.width.toFloat(), codec.height.toFloat()), Rect.makeWH(pw.toFloat(), ph.toFloat()), SamplingMode.MITCHELL, null, true)
            pictures += surface.makeImageSnapshot().toComposeImageBitmap(); surface.close()
            ms += r.sumOf { info[it].duration.takeIf { d -> d > 10 } ?: 100 }
        }
        whole.close()
        return Frames(pictures, ms)
    } finally { codec.close() }
}
