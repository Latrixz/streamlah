package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64

/** A photo's square, as JPEG: [px] across at most, the middle of the picture, held the way it was taken. Null where it can't be read. */
expect fun squarePhoto(bytes: ByteArray, px: Int, quality: Int): ByteArray?
/**
 * A moving picture's pictures and how long each shows. One too large to keep them all ([read] given: Android's AVIF) keeps its
 * first in [pictures] and reads each in turn as it plays, one ahead; [close] lets go of what reads them.
 */
class Frames(val pictures: List<ImageBitmap>, val ms: List<Int>, val read: (suspend (Int) -> ImageBitmap?)? = null, val close: () -> Unit = {})

fun isGif(b: ByteArray) = b.size > 6 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()
/** A GIF kept by an app from before pictures of one's own stood still went to the other devices as it was: no bigger than a playlist file does ([FILE_MOST] in text). */
const val GIF_MOST = FILE_MOST / 4 * 3
private const val PHOTO_PX = 256
/** A photo fits in one piece of sync. */
private const val PHOTO_MOST = 24_000

/** A picture chosen, as a profile keeps it: a small square that stands still, a GIF's first picture too. What moves is earned (the moving pictures of Frames). */
fun choosePhoto(bytes: ByteArray): String? {
    for (px in listOf(PHOTO_PX, 192, 128)) for (q in listOf(85, 75, 60, 45)) {
        val text = Base64.encode(squarePhoto(bytes, px, q) ?: return null)
        if (text.length <= PHOTO_MOST) return text
    }
    return null
}

/** What was read of each picture, by its name: they are few, and seen again and again. */
private val photoBytes = HashMap<String, ByteArray>()

/** A profile's own picture, filling [modifier]. One kept as a GIF (chosen with an app from before) shows its first picture: it doesn't move. */
@Composable
fun PhotoFace(id: String, size: Dp, shape: Shape, modifier: Modifier) {
    val platform = LocalStore.current.platform
    val bytes by produceState(photoBytes[id], id) {
        if (value == null) value = withContext(Dispatchers.Default) {
            platform.read(photoFile(id))?.takeIf { it.isNotEmpty() }?.let { runCatching { Base64.decode(it) }.getOrNull() }
                ?.let { b -> if (isGif(b)) squarePhoto(b, PHOTO_PX, 85) ?: b else b }
        }?.also { photoBytes[id] = it }
    }
    val px = with(LocalDensity.current) { size.roundToPx() }
    val context = LocalPlatformContext.current
    val b = bytes
    when {
        b != null -> {
            val request = remember(id, px) { ImageRequest.Builder(context).data(b).size(px, px).memoryCacheKey("photo$id@$px").build() }
            AsyncImage(request, null, modifier, contentScale = ContentScale.Crop)
        }
        else -> Box(modifier.background(Ink.raised, shape))
    }
}
