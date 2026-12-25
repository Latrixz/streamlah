package com.streamlah

import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.ui.graphics.asComposeImageBitmap

/** Pictures in AVIF, which what draws here can't read: the player can. */
class AvifDecoder private constructor(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult = withContext(Dispatchers.IO) {
        val file = File.createTempFile("picture", ".avif")
        try {
            file.writeBytes(source.source().readByteArray())
            fun px(d: Dimension) = (d as? Dimension.Pixels)?.px
            val bitmap = (ApplePictures.read(file.readBytes(), px(options.size.width), px(options.size.height)) ?: AvifPlayer.read(file.path, px(options.size.width), px(options.size.height))) ?: error("This picture can't be read")
            DecodeResult(bitmap.asImage(), true)
        } finally { file.delete() }
    }
    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? = if (isAvif(result.source.source().peek())) AvifDecoder(result.source, options) else null
        private fun isAvif(s: okio.BufferedSource): Boolean = runCatching { s.request(12) && s.readByteArray(12).let { String(it, 4, 4, Charsets.ISO_8859_1) == "ftyp" && String(it, 8, 4, Charsets.ISO_8859_1) in setOf("avif", "avis", "mif1") } }.getOrDefault(false)
    }
}

private fun fill(iw: Int, ih: Int, w: Int?, h: Int?): Pair<Int, Int> {
    val k = minOf(1f, maxOf(w?.let { it.toFloat() / iw } ?: 0f, h?.let { it.toFloat() / ih } ?: 0f).let { if (it == 0f) 1f else it })
    return (iw * k).toInt().coerceAtLeast(2) to (ih * k).toInt().coerceAtLeast(2)
}

/** A Mac's own reading of pictures, from macOS 13 for these. */
internal object ApplePictures {
    @Structure.FieldOrder("x", "y", "w", "h") class Rect(@JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0, @JvmField var w: Double = 0.0, @JvmField var h: Double = 0.0) : Structure(), Structure.ByValue
    private fun lib(n: String) = NativeLibrary.getInstance("/System/Library/Frameworks/$n.framework/$n")
    private val mac = System.getProperty("streamlah.noapple") == null && System.getProperty("os.name").startsWith("Mac")
    private val cf by lazy { lib("CoreFoundation") }; private val cg by lazy { lib("CoreGraphics") }; private val io by lazy { lib("ImageIO") }
    private fun ptr(l: NativeLibrary, f: String, vararg a: Any?): Pointer? = l.getFunction(f).invoke(Pointer::class.java, a) as Pointer?
    private fun long(l: NativeLibrary, f: String, vararg a: Any?): Long = l.getFunction(f).invokeLong(a)
    private fun run(l: NativeLibrary, f: String, vararg a: Any?) = l.getFunction(f).invokeVoid(a)
    fun read(bytes: ByteArray, w: Int?, h: Int?): org.jetbrains.skia.Bitmap? = if (!mac) null else runCatching {
        val data = ptr(cf, "CFDataCreate", null, bytes, bytes.size.toLong()) ?: return null
        val from = ptr(io, "CGImageSourceCreateWithData", data, null); run(cf, "CFRelease", data); if (from == null) return null
        val image = ptr(io, "CGImageSourceCreateImageAtIndex", from, 0L, null); run(cf, "CFRelease", from); if (image == null) return null
        try {
            val (pw, ph) = fill(long(cg, "CGImageGetWidth", image).toInt(), long(cg, "CGImageGetHeight", image).toInt(), w, h)
            drawn(image, pw, ph)
        } finally { run(cf, "CFRelease", image) }
    }.getOrNull()

    /** [image] drawn [pw] by [ph]. */
    private fun drawn(image: Pointer, pw: Int, ph: Int): org.jetbrains.skia.Bitmap? {
        val pixels = Memory(pw * ph * 4L).apply { clear() }
        val space = ptr(cg, "CGColorSpaceCreateDeviceRGB"); val c = ptr(cg, "CGBitmapContextCreate", pixels, pw.toLong(), ph.toLong(), 8L, pw * 4L, space, 1); run(cf, "CFRelease", space)
        if (c == null) return null
        run(cg, "CGContextSetInterpolationQuality", c, 3); run(cg, "CGContextDrawImage", c, Rect(0.0, 0.0, pw.toDouble(), ph.toDouble()), image); run(cf, "CFRelease", c)
        return org.jetbrains.skia.Bitmap().apply { installPixels(org.jetbrains.skia.ImageInfo(pw, ph, org.jetbrains.skia.ColorType.RGBA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL), pixels.getByteArray(0, pw * ph * 4), pw * 4); setImmutable() }
    }
    private fun text(t: String) = ptr(cf, "CFStringCreateWithCString", null, t, 0x08000100)
    /** How long picture [i] shows, in ms, as its {AVIS} properties say (a number, or a number written). */
    private fun delay(from: Pointer, i: Int): Int? {
        val props = ptr(io, "CGImageSourceCopyPropertiesAtIndex", from, i.toLong(), null) ?: return null
        try {
            val avis = text("{AVIS}"); val sub = ptr(cf, "CFDictionaryGetValue", props, avis); run(cf, "CFRelease", avis); if (sub == null) return null
            for (k in listOf("UnclampedDelayTime", "DelayTime")) {
                val key = text(k); val v = ptr(cf, "CFDictionaryGetValue", sub, key); run(cf, "CFRelease", key); if (v == null) continue
                val seconds = if (long(cf, "CFGetTypeID", v) == long(cf, "CFNumberGetTypeID")) Memory(8).let { m -> run(cf, "CFNumberGetValue", v, 13L, m); m.getDouble(0) }
                    else (cf.getFunction("CFStringGetDoubleValue").invokeDouble(arrayOf(v)))
                if (seconds > 0) return (seconds * 1000).toInt()
            }
            return null
        } finally { run(cf, "CFRelease", props) }
    }
    /** An AVIF sequence's pictures, from macOS 13; null where it has one, or this isn't a Mac. */
    fun frames(bytes: ByteArray, w: Int): Frames? = if (!mac) null else runCatching {
        val data = ptr(cf, "CFDataCreate", null, bytes, bytes.size.toLong()) ?: return null
        val from = ptr(io, "CGImageSourceCreateWithData", data, null); run(cf, "CFRelease", data); if (from == null) return null
        try {
            val n = long(io, "CGImageSourceGetCount", from).toInt(); if (n < 2) return null
            val picks = movingPicks(n); var size: Pair<Int, Int>? = null
            val pictures = ArrayList<androidx.compose.ui.graphics.ImageBitmap>(); val ms = ArrayList<Int>()
            for (r in picks) {
                val image = ptr(io, "CGImageSourceCreateImageAtIndex", from, r.first.toLong(), null) ?: return null
                try {
                    val (pw, ph) = size ?: movingSize(long(cg, "CGImageGetWidth", image).toInt(), long(cg, "CGImageGetHeight", image).toInt(), w, picks.size).also { size = it }
                    pictures += (drawn(image, pw, ph) ?: return null).asComposeImageBitmap()
                } finally { run(cf, "CFRelease", image) }
                ms += r.sumOf { delay(from, it) ?: 100 }
            }
            Frames(pictures, ms)
        } finally { run(cf, "CFRelease", from) }
    }.getOrNull()
}

/**
 * Players of its own, kept: each plays nothing but such files, one at a time. Several side by side (half the processors,
 * at most 4), as a source's Home can be 70 of them (Kisskh's, through serveproxy.com) and one player left most of its
 * posters blank for a long while on Windows and Linux (about 0.6 s each, in turn).
 */
private object AvifPlayer {
    private val most = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
    private val idle = kotlinx.coroutines.channels.Channel<MpvCore>(most)
    private val making = Mutex()
    private var made = 0
    private var broken = false

    private fun make(): MpvCore? = JvmMpv.make()?.also { m ->
        for ((k, v) in listOf("config" to "no", "terminal" to "no", "vo" to "libmpv", "ao" to "null", "audio" to "no", "sid" to "no", "osd-level" to "0", "ytdl" to "no", "load-scripts" to "no", "idle" to "yes", "pause" to "yes", "keep-open" to "yes", "image-display-duration" to "inf", "hwdec" to "no", "network-timeout" to "5", "input-default-bindings" to "no", "autoload-files" to "no")) m.option(k, v)
    }?.takeIf { it.start {} }

    /** A free player: one waiting, else a new one while there are fewer than [most], else the next let go. */
    private suspend fun take(): MpvCore? {
        idle.tryReceive().getOrNull()?.let { return it }
        val fresh = making.withLock {
            if (broken || made >= most) null else make().also { if (it == null) broken = true else made++ }
        }
        return fresh ?: if (making.withLock { made } == 0) null else idle.receive()
    }

    /** As large as [w] by [h] needs, filled; its own size where they aren't told. */
    suspend fun read(path: String, w: Int?, h: Int?): org.jetbrains.skia.Bitmap? {
        val m = take() ?: return null
        try { return read(m, path, w, h) } finally { idle.trySend(m) }
    }

    /** An AVIF sequence's pictures, played a picture at a time; null where it has one. */
    suspend fun frames(path: String, w: Int): Frames? {
        val m = take() ?: return null
        try { return frames(m, path, w) } finally { idle.trySend(m) }
    }

    private fun frames(m: MpvCore, path: String, w: Int): Frames? {
        if (!loaded(m, path)) return null
        val n = m.get("estimated-frame-count")?.toIntOrNull() ?: return null
        if (n < 2) return null
        val iw = m.get("video-params/dw")?.toIntOrNull() ?: return null; val ih = m.get("video-params/dh")?.toIntOrNull() ?: return null
        val fps = (m.get("container-fps") ?: m.get("estimated-vf-fps"))?.toDoubleOrNull()?.takeIf { it > 0 } ?: 10.0
        val picks = movingPicks(n); val (pw, ph) = movingSize(iw, ih, w, picks.size)
        val pictures = ArrayList<androidx.compose.ui.graphics.ImageBitmap>(); val ms = ArrayList<Int>()
        var at = 0
        for (r in picks) {
            // On to the next one kept, a picture at a time: each step drawn before the next.
            while (at < r.first) {
                m.command("frame-step"); at++
                val end = System.currentTimeMillis() + 2000
                while (!m.fresh()) { if (System.currentTimeMillis() > end) return if (pictures.size > 1) Frames(pictures, ms) else null; m.wait(.005).let { if (it.id == 25) m.goOn(it.hook) } }
            }
            val image = m.picture(pw, ph) ?: return null
            val out = org.jetbrains.skia.Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(pw, ph, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)) }
            val ok = image.readPixels(out); image.close(); if (!ok) return null
            pictures += out.also { it.setImmutable() }.asComposeImageBitmap(); ms += (r.count() * 1000 / fps).toInt()
        }
        return Frames(pictures, ms)
    }

    /** [path] loaded, paused on its first picture. */
    private fun loaded(m: MpvCore, path: String): Boolean {
        if (m.command("loadfile", path, "replace") < 0) return false
        var begun = false
        // A slow computer's: a picture given up on stays blank.
        val end = System.currentTimeMillis() + 5000
        // Its picture is asked for as soon as there is one: it isn't said to be shown before that.
        while (System.currentTimeMillis() < end) {
            val e = m.wait(.01)
            when (e.id) { 25 -> m.goOn(e.hook); 6 -> begun = true; 7 -> if (begun && e.reason == 4) return false }
            if (begun && m.fresh() && m.get("video-params/dw") != null) return true
        }
        return false
    }

    private fun read(m: MpvCore, path: String, w: Int?, h: Int?): org.jetbrains.skia.Bitmap? {
        if (m.command("loadfile", path, "replace") < 0) return null
        var begun = false; var ready = false
        // A slow computer's: a picture given up on stays blank.
        val end = System.currentTimeMillis() + 5000
        // Its picture is asked for as soon as there is one: it isn't said to be shown before that.
        while (!ready && System.currentTimeMillis() < end) {
            val e = m.wait(.01)
            when (e.id) { 25 -> m.goOn(e.hook); 6 -> begun = true; 7 -> if (begun && e.reason == 4) return null }
            if (begun && m.fresh() && m.get("video-params/dw") != null) ready = true
        }
        if (!ready) return null
        val iw = m.get("video-params/dw")?.toIntOrNull() ?: return null; val ih = m.get("video-params/dh")?.toIntOrNull() ?: return null
        val (pw, ph) = fill(iw, ih, w, h)
        val image = m.picture(pw, ph) ?: return null
        // Its own copy: what it is drawn in is used again.
        val out = org.jetbrains.skia.Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(pw, ph, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)) }
        val ok = image.readPixels(out); image.close()
        return if (!ok) null else out.also { it.setImmutable() }
    }
}

/** An AVIF sequence's pictures: a Mac's own reading, else a player's. */
internal actual suspend fun sequenceFrames(bytes: ByteArray, path: String, w: Int): Frames? = withContext(Dispatchers.IO) { ApplePictures.frames(bytes, w) ?: AvifPlayer.frames(path, w) }
internal actual fun fileBytes(path: String): ByteArray? = runCatching { File(path).readBytes() }.getOrNull()

/** A still AVIF page as a JPEG as large as it is, read by the Mac, else by the player: what its words are read from ([readablePage]). */
internal actual suspend fun avifJpeg(bytes: ByteArray): ByteArray? = withContext(Dispatchers.IO) {
    val b = ApplePictures.read(bytes, null, null) ?: run {
        val file = File.createTempFile("page", ".avif")
        try { file.writeBytes(bytes); AvifPlayer.read(file.path, null, null) } finally { file.delete() }
    } ?: return@withContext null
    try { jpegOf(b) } finally { b.close() }
}
