package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.*

internal actual suspend fun untangle(path: String, u: Untangle): ByteArray? = withContext(Dispatchers.Default) {
    runCatching {
        val bytes = fileBytes(path) ?: return@runCatching null
        val image = Image.makeFromEncoded(bytes)
        try {
            val surface = Surface.makeRasterN32Premul(u.width, u.height)
            try {
                val c = surface.canvas
                c.clear(Color.WHITE)
                // Each tile as it is, pixel for pixel: no smoothing to bleed its neighbour in at the edges.
                for (t in u.tiles) c.drawImageRect(image, Rect.makeXYWH(t.sx.toFloat(), t.sy.toFloat(), t.sw.toFloat(), t.sh.toFloat()),
                    Rect.makeXYWH(t.dx.toFloat(), t.dy.toFloat(), t.dw.toFloat(), t.dh.toFloat()), SamplingMode.DEFAULT, null, true)
                val snap = surface.makeImageSnapshot()
                try { snap.encodeToData(EncodedImageFormat.JPEG, 92)?.bytes } finally { snap.close() }
            } finally { surface.close() }
        } finally { image.close() }
    }.getOrNull()
}
