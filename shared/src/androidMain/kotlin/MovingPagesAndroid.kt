package com.streamlah

import android.os.Build
import coil3.ImageLoader
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.gif.AnimatedImageDecoder
import coil3.request.ImageRequest
import coil3.request.Options

/** Coil plays them here ([moving]). */
actual suspend fun pageFrames(path: String, w: Int): Frames? = null

actual fun ImageRequest.Builder.moving(): ImageRequest.Builder = decoderFactory(MovingPage)

/**
 * A page that may move, read by Android's own decoder, which plays it: GIFs and animated WebP from Android 9, AVIF from 12
 * (as it moves where that Android plays AVIF sequences, else its first picture). Any other, as before.
 */
private object MovingPage : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        if (Build.VERSION.SDK_INT < 28) return null
        val head = runCatching { val s = result.source.source().peek(); s.request(64); s.readByteArray(minOf(64L, s.buffer.size)) }.getOrNull() ?: return null
        val ok = isGif(head) || isMovingWebp(head) || isAvifSequence(head) && Build.VERSION.SDK_INT >= 31
        return if (ok) AnimatedImageDecoder(result.source, options) else null
    }
}
