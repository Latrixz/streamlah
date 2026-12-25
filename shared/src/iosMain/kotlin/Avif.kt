@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import coil3.ImageLoader
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreFoundation.*
import platform.CoreGraphics.*
import platform.Foundation.CFBridgingRetain
import platform.ImageIO.*

/** Pictures in AVIF, which what draws here can't read: the system can. */
internal class AvifDecoder private constructor(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult = withContext(Dispatchers.Default) {
        fun px(d: Dimension) = (d as? Dimension.Pixels)?.px
        DecodeResult((readPicture(source.source().readByteArray(), px(options.size.width), px(options.size.height)) ?: error("This picture can't be read")).asImage(), true)
    }
    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
            val s = result.source.source().peek()
            val yes = runCatching { s.request(12) && s.readByteArray(12).let { it.decodeToString(4, 8) == "ftyp" && it.decodeToString(8, 12) in setOf("avif", "avis", "mif1") } }.getOrDefault(false)
            return if (yes) AvifDecoder(result.source, options) else null
        }
    }
}
/** As large as [w] by [h] needs, filled; its own size where they aren't told. */
internal fun readPicture(bytes: ByteArray, w: Int?, h: Int?): org.jetbrains.skia.Bitmap? {
    val data = CFBridgingRetain(bytes.data()) ?: return null
    @Suppress("UNCHECKED_CAST") val from = CGImageSourceCreateWithData(data as CFDataRef, null)
    CFRelease(data); if (from == null) return null
    val image = CGImageSourceCreateImageAtIndex(from, 0u, null); CFRelease(from); if (image == null) return null
    try {
        val iw = CGImageGetWidth(image).toInt(); val ih = CGImageGetHeight(image).toInt()
        val k = minOf(1f, maxOf(w?.let { it.toFloat() / iw } ?: 0f, h?.let { it.toFloat() / ih } ?: 0f).let { if (it == 0f) 1f else it })
        val pw = (iw * k).toInt().coerceAtLeast(2); val ph = (ih * k).toInt().coerceAtLeast(2)
        val pixels = ByteArray(pw * ph * 4); val space = CGColorSpaceCreateDeviceRGB()
        val ok = pixels.usePinned { p ->
            val c = CGBitmapContextCreate(p.addressOf(0), pw.convert(), ph.convert(), 8u, (pw * 4).convert(), space, CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value)
            if (c == null) false else { CGContextSetInterpolationQuality(c, kCGInterpolationHigh); CGContextDrawImage(c, CGRectMake(0.0, 0.0, pw.toDouble(), ph.toDouble()), image); CGContextRelease(c); true }
        }
        CGColorSpaceRelease(space); if (!ok) return null
        return org.jetbrains.skia.Bitmap().apply { installPixels(org.jetbrains.skia.ImageInfo(pw, ph, org.jetbrains.skia.ColorType.RGBA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL), pixels, pw * 4); setImmutable() }
    } finally { CGImageRelease(image) }
}

internal actual fun fileBytes(path: String): ByteArray? = platform.Foundation.NSFileManager.defaultManager.contentsAtPath(path)?.toBytes()

/** An AVIF sequence's pictures, as the system reads them, each as long as its {AVIS} properties say. Null where it has one. */
internal actual suspend fun sequenceFrames(bytes: ByteArray, path: String, w: Int): Frames? = withContext(Dispatchers.Default) {
    val data = CFBridgingRetain(bytes.data()) ?: return@withContext null
    @Suppress("UNCHECKED_CAST") val from = CGImageSourceCreateWithData(data as CFDataRef, null)
    CFRelease(data); if (from == null) return@withContext null
    try {
        val n = CGImageSourceGetCount(from).toInt(); if (n < 2) return@withContext null
        val picks = movingPicks(n); var size: Pair<Int, Int>? = null
        val pictures = ArrayList<androidx.compose.ui.graphics.ImageBitmap>(); val ms = ArrayList<Int>()
        for (r in picks) {
            val image = CGImageSourceCreateImageAtIndex(from, r.first.convert(), null) ?: return@withContext null
            try {
                val (pw, ph) = size ?: movingSize(CGImageGetWidth(image).toInt(), CGImageGetHeight(image).toInt(), w, picks.size).also { size = it }
                pictures += (drawn(image, pw, ph) ?: return@withContext null).asComposeImageBitmap()
            } finally { CGImageRelease(image) }
            ms += r.sumOf { delayOf(from, it) ?: 100 }
        }
        Frames(pictures, ms)
    } finally { CFRelease(from) }
}

private fun cfText(t: String) = CFStringCreateWithCString(null, t, kCFStringEncodingUTF8)
/** How long picture [i] shows, in ms: its {AVIS} delay (a number, or a number written). */
private fun delayOf(from: CGImageSourceRef, i: Int): Int? {
    val props = CGImageSourceCopyPropertiesAtIndex(from, i.convert(), null) ?: return null
    try {
        val avis = cfText("{AVIS}"); val sub = CFDictionaryGetValue(props, avis); CFRelease(avis); if (sub == null) return null
        for (k in listOf("UnclampedDelayTime", "DelayTime")) {
            val key = cfText(k); val v = CFDictionaryGetValue(sub?.reinterpret(), key); CFRelease(key); if (v == null) continue
            val seconds = if (CFGetTypeID(v) == CFNumberGetTypeID()) memScoped { val d = alloc<DoubleVar>(); CFNumberGetValue(v.reinterpret(), kCFNumberDoubleType, d.ptr); d.value }
                else CFStringGetDoubleValue(v.reinterpret())
            if (seconds > 0) return (seconds * 1000).toInt()
        }
        return null
    } finally { CFRelease(props) }
}

/** [image] drawn [pw] by [ph]. */
private fun drawn(image: CGImageRef, pw: Int, ph: Int): org.jetbrains.skia.Bitmap? {
    val pixels = ByteArray(pw * ph * 4); val space = CGColorSpaceCreateDeviceRGB()
    val ok = pixels.usePinned { p ->
        val c = CGBitmapContextCreate(p.addressOf(0), pw.convert(), ph.convert(), 8u, (pw * 4).convert(), space, CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value)
        if (c == null) false else { CGContextSetInterpolationQuality(c, kCGInterpolationHigh); CGContextDrawImage(c, CGRectMake(0.0, 0.0, pw.toDouble(), ph.toDouble()), image); CGContextRelease(c); true }
    }
    CGColorSpaceRelease(space); if (!ok) return null
    return org.jetbrains.skia.Bitmap().apply { installPixels(org.jetbrains.skia.ImageInfo(pw, ph, org.jetbrains.skia.ColorType.RGBA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL), pixels, pw * 4); setImmutable() }
}

/** A still AVIF page as a JPEG as large as it is, read by the system: what its words are read from ([readablePage]). */
internal actual suspend fun avifJpeg(bytes: ByteArray): ByteArray? = withContext(Dispatchers.Default) {
    val b = runCatching { readPicture(bytes, null, null) }.getOrNull() ?: return@withContext null
    try { jpegOf(b) } finally { b.close() }
}
