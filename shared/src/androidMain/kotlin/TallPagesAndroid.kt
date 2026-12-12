package com.streamlah

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal actual suspend fun pageDims(path: String): Pair<Int, Int>? = withContext(Dispatchers.IO) {
    runCatching {
        val head = ByteArray(64); val n = File(path).inputStream().use { it.read(head) }
        if (n <= 0 || mayMove(head.copyOf(n))) return@runCatching null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }.getOrNull()
}

/** Read by Android's region decoder (JPEG, PNG, WebP; HEIF from 9), a power of two smaller where it is much wider, then to width. */
@Suppress("DEPRECATION")
internal actual suspend fun pagePiece(path: String, top: Int, bottom: Int, w: Int): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val d = BitmapRegionDecoder.newInstance(path, false) ?: return@runCatching null
        try {
            val iw = d.width; val pw = pieceWidth(iw, w)
            var sample = 1; while (iw / (sample * 2) >= pw) sample *= 2
            val b = d.decodeRegion(Rect(0, top, iw, bottom.coerceAtMost(d.height)), BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
            val out = if (b.width == pw) b else Bitmap.createScaledBitmap(b, pw, pieceHeight(b.width, b.height, pw), true).also { if (it !== b) b.recycle() }
            out.asImageBitmap()
        } finally { d.recycle() }
    }.getOrNull()
}
