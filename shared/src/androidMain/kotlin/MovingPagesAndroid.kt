package com.streamlah

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.graphics.asImageBitmap
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.gif.AnimatedImageDecoder
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.size.Dimension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AVIF read by the app itself (libslavif: libavif with dav1d and libyuv, built by tools/avif-android.sh), not by Android:
 * Android's stops at 2048 by 2048 (a webtoon's moving page of 1440 by 2120, MangaDistrict's, couldn't be read on Android 13,
 * and stood still on 15), and reads no AVIF before Android 12.
 */
internal object NativeAvif {
    init { System.loadLibrary("slavif") }
    /** The picture or sequence in [bytes], opened; 0 where it can't be read. */
    @JvmStatic external fun open(bytes: ByteArray): Long
    /** Its width, height and how many pictures it has. */
    @JvmStatic external fun info(h: Long): IntArray
    /** How long each picture shows, in ms. */
    @JvmStatic external fun durations(h: Long): IntArray
    /** Picture [i] made as large as [bitmap] (ARGB_8888), into it. */
    @JvmStatic external fun frame(h: Long, i: Int, bitmap: Bitmap): Boolean
    @JvmStatic external fun close(h: Long)
}

/** Picture [i] of [h], [w] by [ph]; null where it can't be read. */
private fun avifPicture(h: Long, i: Int, w: Int, ph: Int): Bitmap? {
    val b = Bitmap.createBitmap(w, ph, Bitmap.Config.ARGB_8888)
    return if (NativeAvif.frame(h, i, b)) b else { b.recycle(); null }
}

/** An AVIF sequence's pictures, read here as it plays; GIFs and WebP Coil plays ([moving]). */
actual suspend fun pageFrames(path: String, w: Int): Frames? = withContext(Dispatchers.Default) {
    val head = runCatching { ByteArray(256).let { b -> val n = File(path).inputStream().use { it.read(b) }; b.copyOf(n.coerceAtLeast(0)) } }.getOrNull() ?: return@withContext null
    if (!isAvifSequence(head)) return@withContext null
    runCatching { avifFrames(File(path).readBytes(), w) }.getOrNull()
}

/**
 * An AVIF sequence, as wide as [w] at most, each picture read as it is to be shown: a webtoon's has 160 of 1440 by 2120, which
 * kept all at once would be 2 GB (or made small enough to fit, blurred). Two pictures held at a time, as Android's own plays them.
 */
internal fun avifFrames(bytes: ByteArray, w: Int): Frames? {
    val h = NativeAvif.open(bytes); if (h == 0L) return null
    val lock = Any(); var closed = false
    fun let() = synchronized(lock) { if (!closed) { closed = true; NativeAvif.close(h) } }
    return try {
        val (iw, ih, n) = NativeAvif.info(h).let { Triple(it[0], it[1], it[2]) }
        if (n < 2 || iw <= 0 || ih <= 0) { let(); return null }
        val (pw, ph) = avifSize(iw, ih, w, null)
        fun picture(i: Int) = synchronized(lock) { if (closed) null else avifPicture(h, i, pw, ph)?.asImageBitmap() }
        val ms = NativeAvif.durations(h).map { it.takeIf { d -> d > 10 } ?: 100 }
        val first = picture(0) ?: run { let(); return null }
        // Let go of off the main thread: a picture being read is waited for.
        Frames(listOf(first), ms, { i -> picture(i) }, { kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { let() } })
    } catch (e: Throwable) { let(); throw e }
}

actual fun ImageRequest.Builder.moving(): ImageRequest.Builder = decoderFactory(MovingPage)

/**
 * A page: AVIF read here (an AVIF sequence's first picture, its others from [pageFrames]); a GIF or an animated WebP through
 * Android's own decoder, which plays it, from Android 9. Any other, as before.
 */
private object MovingPage : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val head = runCatching { val s = result.source.source().peek(); s.request(256); s.readByteArray(minOf(256L, s.buffer.size)) }.getOrNull() ?: return null
        return when {
            isAvif(head) -> AvifPicture(result.source, options)
            Build.VERSION.SDK_INT >= 28 && (isGif(head) || isMovingWebp(head)) -> AnimatedImageDecoder(result.source, options)
            else -> null
        }
    }
}

/** An AVIF picture (a sequence's first), as large as it is asked for at most, read here. */
internal class AvifPicture(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult {
        val h = NativeAvif.open(source.source().readByteArray())
        if (h == 0L) error("This picture can't be read")
        try {
            val (iw, ih) = NativeAvif.info(h).let { it[0] to it[1] }
            fun px(d: Dimension) = (d as? Dimension.Pixels)?.px
            val (pw, ph) = avifSize(iw, ih, px(options.size.width), px(options.size.height), options.scale == coil3.size.Scale.FILL)
            val b = avifPicture(h, 0, pw, ph) ?: error("This picture can't be read")
            return DecodeResult(b.asImage(), pw < iw)
        } finally { NativeAvif.close(h) }
    }

    /** For pictures anywhere in the app where Android reads no AVIF (before 12). */
    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
            val head = runCatching { val s = result.source.source().peek(); s.request(64); s.readByteArray(minOf(64L, s.buffer.size)) }.getOrNull() ?: return null
            return if (isAvif(head)) AvifPicture(result.source, options) else null
        }
    }
}

/** A still AVIF page as a JPEG as large as it is, read here: what its words are read from ([readablePage]). */
internal actual suspend fun avifJpeg(bytes: ByteArray): ByteArray? = withContext(Dispatchers.IO) {
    runCatching {
        val h = NativeAvif.open(bytes); if (h == 0L) return@runCatching null
        try {
            val (w, ph) = NativeAvif.info(h).let { it[0] to it[1] }
            if (w <= 0 || ph <= 0 || w.toLong() * ph * 4 > 160_000_000L) return@runCatching null
            val b = avifPicture(h, 0, w, ph) ?: return@runCatching null
            try { java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray() } finally { b.recycle() }
        } finally { NativeAvif.close(h) }
    }.getOrNull()
}
