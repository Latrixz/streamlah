package com.streamlah

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal actual suspend fun untangle(path: String, u: Untangle): ByteArray? = withContext(Dispatchers.IO) {
    runCatching {
        val src = BitmapFactory.decodeFile(path) ?: return@runCatching null
        val out = Bitmap.createBitmap(u.width, u.height, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(out)
            c.drawColor(Color.WHITE)
            // Each tile as it is, pixel for pixel (no paint: no filtering to bleed its neighbour in at the edges).
            for (t in u.tiles) c.drawBitmap(src, Rect(t.sx, t.sy, t.sx + t.sw, t.sy + t.sh), Rect(t.dx, t.dy, t.dx + t.dw, t.dy + t.dh), null)
            ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
        } finally { out.recycle(); src.recycle() }
    }.getOrNull()
}
