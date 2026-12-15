package com.streamlah

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.skia.*

internal actual suspend fun pageDims(path: String): Pair<Int, Int>? = withContext(Dispatchers.Default) {
    runCatching {
        val bytes = fileBytes(path) ?: return@runCatching null
        if (mayMove(bytes.copyOf(minOf(bytes.size, 64)))) return@runCatching null
        val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
        try { if (codec.width > 0 && codec.height > 0) codec.width to codec.height else null } finally { codec.close() }
    }.getOrNull()
}

/** The page last read whole, as its pieces are cut from it in turn: Skia reads no part of a picture alone. */
private val lock = Mutex()
private var last: Pair<String, Image>? = null

/** Rows [top] to [bottom] of a page as a JPEG, [most] across at most: a slice sent to Google Lens ([lensWords]). */
internal suspend fun pageJpegSkia(path: String, top: Int, bottom: Int, most: Int): ByteArray? = withContext(Dispatchers.Default) {
    runCatching {
        val bytes = fileBytes(path) ?: return@runCatching null
        val image = Image.makeFromEncoded(bytes)
        try {
            val iw = image.width; val b = minOf(bottom, image.height)
            val pw = minOf(iw, most).coerceAtLeast(1); val ph = ((b - top).toLong() * pw / iw).toInt().coerceAtLeast(1)
            val surface = Surface.makeRasterN32Premul(pw, ph)
            try {
                surface.canvas.drawImageRect(image, Rect.makeLTRB(0f, top.toFloat(), iw.toFloat(), b.toFloat()), Rect.makeWH(pw.toFloat(), ph.toFloat()), SamplingMode.MITCHELL, null, true)
                val snap = surface.makeImageSnapshot()
                try { snap.encodeToData(EncodedImageFormat.JPEG, 85)?.bytes } finally { snap.close() }
            } finally { surface.close() }
        } finally { image.close() }
    }.getOrNull()
}

internal actual suspend fun pagePiece(path: String, top: Int, bottom: Int, w: Int): ImageBitmap? = withContext(Dispatchers.Default) {
    runCatching {
        lock.withLock {
            val image = last?.takeIf { it.first == path }?.second ?: run {
                val bytes = fileBytes(path) ?: return@withLock null
                last?.second?.close(); last = null
                // Read now, once: a picture made from its file is read again each time it is drawn.
                val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
                val bitmap = try { Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(codec.width, codec.height)); codec.readPixels(this); setImmutable() } } finally { codec.close() }
                Image.makeFromBitmap(bitmap).also { last = path to it }
            }
            val iw = image.width; val pw = pieceWidth(iw, w); val ph = pieceHeight(iw, bottom - top, pw)
            val surface = Surface.makeRasterN32Premul(pw, ph)
            try {
                surface.canvas.drawImageRect(image, Rect.makeLTRB(0f, top.toFloat(), iw.toFloat(), bottom.toFloat()), Rect.makeWH(pw.toFloat(), ph.toFloat()), SamplingMode.MITCHELL, null, true)
                surface.makeImageSnapshot().toComposeImageBitmap()
            } finally { surface.close() }
        }
    }.getOrNull()
}
