package com.streamlah

import android.content.Context
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Semaphore
import java.util.zip.ZipInputStream

/*
 * mpv on Android: the second built-in player, ExoPlayer's other (Settings › Player). It isn't in the APK: the person downloads it
 * ([MpvPack]), about 12 MB, libmpv-android's mpv and FFmpeg with StreamLah's bridge to them (tools/mpv-android). What plays is the
 * very player of the computers and the iPhone ([MpvVideo]); mpv draws the picture and lays the subtitles in on a surface of its own.
 */

/** libmpv's own calls, through StreamLah's bridge (tools/mpv-android/slmpv.c). Only once [MpvPack.load] has loaded it. */
internal object MpvJni {
    @JvmStatic external fun create(): Long
    @JvmStatic external fun initialize(h: Long): Int
    @JvmStatic external fun destroy(h: Long)
    @JvmStatic external fun option(h: Long, name: String, value: String): Int
    @JvmStatic external fun set(h: Long, name: String, value: String): Int
    @JvmStatic external fun get(h: Long, name: String): String?
    @JvmStatic external fun command(h: Long, args: Array<String>): Int
    @JvmStatic external fun observe(h: Long, name: String): Int
    @JvmStatic external fun wakeup(h: Long)
    @JvmStatic external fun hookAdd(h: Long, name: String, priority: Int): Int
    @JvmStatic external fun hookContinue(h: Long, id: Long): Int
    @JvmStatic external fun waitEvent(h: Long, timeout: Double, nums: LongArray, text: Array<String?>): Int
    @JvmStatic external fun ref(surface: Surface): Long
    @JvmStatic external fun wid(h: Long, ref: Long): Int
    @JvmStatic external fun forget(ref: Long)
    @JvmStatic external fun setAsync(h: Long, name: String, value: String): Int
}

/**
 * The mpv pack: its zip for this device's kind of processor, from StreamLah's downloads (GitHub's copy where they fail), checked
 * against the SHA-256 it was made with, its libraries kept in the app's own files, read-only. One version at a time: a newer pack
 * (another [TAG]) is downloaded afresh and the old one let go.
 */
internal object MpvPack {
    const val TAG = "v0.42.0-mpv1"
    /** By ABI: the zip's SHA-256 and size (tools/mpv-android.sh says them). */
    private val made = mapOf(
        "arm64-v8a" to ("80e77db6140c30c1d644031b3585baa46d3186eb0a05983281fbee6cbf2ebd80" to 12_530_718L),
        "armeabi-v7a" to ("84bf149e88bcbc10c9454ba6129937bee68a004d79e20c5624ade7d525489be5" to 12_067_011L),
    )
    /** In the order each needs the ones before it. */
    private val order = listOf("libc++_mpvown.so", "libsvutil.so", "libsvresample.so", "libsvscale.so", "libsvcodec.so", "libsvformat.so", "libsvfilter.so", "libsvdevice.so", "libmpv.so", "libslmpv.so")
    /** What this app runs as: a 64-bit phone may run the 32-bit APK. */
    val abi: String get() = if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
    val size: Long get() = made[abi]?.second ?: 0L
    private fun root(c: Context) = File(c.filesDir, "mpv")
    private fun dir(c: Context) = File(root(c), "$TAG/$abi")
    /** Here as this app made it: its "done" says the SHA-256 it was checked against, another pack's is downloaded again. */
    fun here(c: Context): Boolean = runCatching { File(dir(c), "done").readText() == made[abi]?.first }.getOrDefault(false) && order.all { File(dir(c), it).isFile }
    @Volatile var loaded = false; private set
    @Volatile private var failed = false
    /** Removed in this process: what plays in it goes on (its libraries stay mapped), and nothing new starts in mpv. */
    @Volatile private var removed = false

    /** Loaded once a process; false where it isn't here or Android refused it. */
    @Synchronized fun load(c: Context): Boolean {
        if (removed) return false
        if (loaded) return true
        if (failed || !here(c)) return false
        return try { order.forEach { System.load(File(dir(c), it).path) }; loaded = true; true }
        catch (t: Throwable) { android.util.Log.w("StreamLah", "mpv pack: $t"); failed = true; false }
    }

    /** Downloads and keeps it; what went wrong, or null. [told]: bytes so far, of all. */
    suspend fun download(c: Context, http: OkHttpClient, told: (Long, Long) -> Unit): String? = withContext(Dispatchers.IO) {
        val (sum, total) = made[abi] ?: return@withContext tr("This device's processor can't run mpv")
        val name = "mpv-$abi.zip"
        val tmp = File(c.cacheDir, "$name.part")
        val urls = listOf("$DOWNLOADS/$TAG/$name", "https://github.com/$APP_REPO/releases/download/$TAG/$name")
        var got = false
        for (url in urls) {
            ensureActive()
            got = runCatching {
                http.newCall(Request.Builder().url(url).header("User-Agent", "StreamLah/$APP_VERSION").build()).execute().use { r ->
                    if (!r.isSuccessful) return@use false
                    val d = MessageDigest.getInstance("SHA-256"); var n = 0L
                    r.body.byteStream().use { i -> tmp.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); d.update(b, 0, k); n += k; told(n, total) } } }
                    d.digest().joinToString("") { "%02x".format(it) } == sum
                }
            }.getOrElse { if (it is CancellationException) { tmp.delete(); throw it }; false }
            if (got) break
        }
        if (!got) { tmp.delete(); return@withContext tr("mpv didn't download. Try again") }
        val into = dir(c); val fresh = File(into.parentFile, "$abi.new")
        try {
            fresh.deleteRecursively(); fresh.mkdirs()
            ZipInputStream(tmp.inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { e ->
                val f = File(fresh, e.name.substringAfterLast('/'))
                if (!e.isDirectory && f.name.endsWith(".so")) { f.outputStream().use { z.copyTo(it) }; f.setReadOnly() }
            } }
            if (!order.all { File(fresh, it).isFile }) return@withContext tr("mpv didn't download. Try again")
            File(fresh, "done").writeText(sum)
            into.deleteRecursively(); if (!fresh.renameTo(into)) return@withContext tr("There isn't room for mpv. Free {1} MB and try again", 40)
            // Other versions' packs.
            root(c).listFiles()?.filter { it.name != TAG }?.forEach { it.deleteRecursively() }
            back()
            null
        } catch (e: java.io.IOException) { fresh.deleteRecursively(); tr("There isn't room for mpv. Free {1} MB and try again", 40) }
        finally { tmp.delete() }
    }

    /** Let go: ExoPlayer plays again. Loaded in this process, its files go all the same (Android keeps what is mapped). */
    @Synchronized fun remove(c: Context) { removed = true; root(c).deleteRecursively() }
    /** Downloaded again: in this process too, where it was loaded before (the same [TAG], so the same libraries). */
    @Synchronized fun back() { removed = false }
}

/**
 * One mpv, its calls from any thread; mpv draws on the surface it is given ([attach]). Every call holds [alive]'s read lock and
 * [end] its write lock, so none reaches an mpv ended. Android's main thread gives and takes the surface ([attach], [detach]) without
 * ever waiting for mpv, whose threads may be waiting on that very surface (it stopped answering when it waited): only mpv's calls
 * that return at once, and no lock another thread holds while it waits for mpv.
 */
internal class AndroidMpv private constructor(private val h: Long, private val shaderDir: File) : MpvCore {
    companion object {
        fun make(c: Context): AndroidMpv? = if (!MpvPack.load(c)) null else MpvJni.create().takeIf { it != 0L }?.let { AndroidMpv(it, File(c.cacheDir, "shaders")) }
    }
    override val tellsLate get() = true
    private val alive = java.util.concurrent.locks.ReentrantReadWriteLock()
    @Volatile private var ended = false
    private inline fun <T> live(otherwise: T, f: () -> T): T {
        val l = alive.readLock(); l.lock()
        try { return if (ended) otherwise else f() } finally { l.unlock() }
    }
    override fun option(name: String, value: String) { live(Unit) { MpvJni.option(h, name, value) } }
    override fun get(name: String): String? = live(null) { MpvJni.get(h, name) }
    override fun set(name: String, value: String) { live(Unit) { MpvJni.set(h, name, value) } }
    override fun command(vararg a: String): Int = live(-1) { MpvJni.command(h, arrayOf(*a)) }
    /** There are no pictures to hand over (mpv draws them); a thread waits for none. */
    override fun start(onPicture: () -> Unit): Boolean = live(false) {
        MpvJni.initialize(h); MpvJni.hookAdd(h, "on_preloaded", 50)
        synchronized(refs) { going = true; if (shown != 0L) show(shown); if (size != null) MpvJni.setAsync(h, "android-surface-size", size!!) }
        true
    }
    override fun startSound() { live(Unit) { MpvJni.initialize(h) } }
    override fun wait(seconds: Double): MpvCore.Heard = live(MpvCore.Heard(1)) {
        val nums = LongArray(3); val text = arrayOfNulls<String>(2)
        when (val id = MpvJni.waitEvent(h, seconds, nums, text)) {
            7 -> MpvCore.Heard(id, nums[0].toInt(), nums[1].toInt())
            25 -> MpvCore.Heard(id, hook = nums[2])
            22 -> MpvCore.Heard(id, name = text[0], value = text[1])
            else -> MpvCore.Heard(id)
        }
    }
    override fun observe(name: String) { live(Unit) { MpvJni.observe(h, name) } }
    // From the main thread as the player closes: never kept waiting while it ends (it is ending then anyway).
    override fun wakeup() { val l = alive.readLock(); if (l.tryLock()) try { if (!ended) MpvJni.wakeup(h) } finally { l.unlock() } }
    override fun goOn(hook: Long) { live(Unit) { MpvJni.hookContinue(h, hook) } }
    override fun fresh() = false
    override fun picture(w: Int, h: Int): MpvImage? = null
    override fun stopPictures() {}
    /** Ended: mpv lets its surface go itself; the references to the surfaces it had after. */
    override fun end() {
        val w = alive.writeLock(); w.lock()
        try { if (ended) return; ended = true; MpvJni.destroy(h) } finally { w.unlock() }
        synchronized(refs) { refs.forEach(MpvJni::forget); refs.clear() }
    }
    // MediaCodec's pictures copied for mpv's drawing (vo gpu): its shaders (Anime4K, the looks) go over them.
    override val hwdec get() = "mediacodec-copy"
    override fun shaders(glsl: List<String>) {
        runCatching {
            shaderDir.mkdirs()
            val paths = glsl.map { g -> if (ownShader(g)) g else File(shaderDir, "${g.hashCode().toUInt()}-${g.length}.glsl").also { if (!it.isFile) it.writeText(g) }.path }
            set("glsl-shaders", paths.joinToString(":"))
        }
    }

    /** The surfaces given, kept until mpv ends: one let go while mpv may still be taking it up would be read after it is gone. */
    private val refs = mutableListOf<Long>()
    // The surface there now and its size, given to mpv once it has started (asked before, it would not hear them).
    private var shown = 0L
    private var size: String? = null
    private var going = false
    /**
     * Android's main thread, as a surface comes or goes: mpv is told and not waited for, as its drawing may be waiting on this
     * very thread (it stopped answering). Not while it ends ([end] holds the lock): it lets the surface go itself.
     */
    private inline fun quickly(f: () -> Unit) { val l = alive.readLock(); if (l.tryLock()) try { if (!ended) synchronized(refs) { f() } } finally { l.unlock() } }
    private fun show(r: Long) { MpvJni.wid(h, r); MpvJni.setAsync(h, "force-window", "yes"); MpvJni.setAsync(h, "vo", "gpu") }
    @Volatile private var on: Surface? = null; @Volatile private var room = 0 to 0
    override suspend fun glance(): IntArray? = on?.let { s -> glanceAt(room.first, room.second) { b, done, h -> if (s.isValid) android.view.PixelCopy.request(s, b, done, h) else done.onPixelCopyFinished(-1) } }
    /** Drawn on [s] from now. */
    fun attach(s: Surface) = quickly { on = s;  shown = MpvJni.ref(s).also { refs += it }; if (going) show(shown) }
    fun sized(w: Int, t: Int) = quickly { room = w to t; size = "${w}x$t"; if (going) MpvJni.setAsync(h, "android-surface-size", size!!) }
    /** The surface is going: drawn nowhere until another comes; it plays on, its sound too. */
    fun detach() = quickly {
        on = null
        if (shown == 0L) return@quickly
        shown = 0L; size = null
        if (going) { MpvJni.setAsync(h, "vo", "null"); MpvJni.setAsync(h, "force-window", "no"); MpvJni.wid(h, 0) }
    }
}

/** What the player asks of Android: the app's own connection ([client]), where every stream is fetched ([relay]). */
internal class AndroidMpvHost(private val client: (String) -> OkHttpClient, private val cache: File, private val agentName: String) : MpvHost {
    override val agent get() = agentName
    override val buffer get() = 64
    override val plain get() = "sans-serif"
    // mpv draws once a surface is given: none until then. The sound through Android's own AudioTrack.
    override val options get() = mapOf("vo" to "null", "force-window" to "no", "gpu-context" to "android", "opengl-es" to "yes", "ao" to "audiotrack,opensles",
        "hwdec-codecs" to "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1", "profile" to "fast", "config-dir" to cache.path,
        // mpv's own Lua scripts, of no use here (it has no keys nor screen of its own): threads not started.
        "load-stats-overlay" to "no", "load-console" to "no", "load-select" to "no", "load-commands" to "no", "load-context-menu" to "no",
        "load-auto-profiles" to "no", "load-positioning" to "no",
        // Opened where the other player was (a switch of players, a resumed video): exactly, not at the keyframe before, which may be
        // many seconds back. The app's own seeks say how they are made.
        "hr-seek" to "default")
    override fun now() = System.currentTimeMillis()
    private fun ask(url: String) = client(url).newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    override suspend fun load(url: String, headers: Map<String, String>, most: Int) = withContext(Dispatchers.IO) { runCatching {
        ask(url).newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { if (it.isSuccessful) it.request.url.toString() to (if (most == Int.MAX_VALUE) it.body.bytes() else it.peekBody(most.toLong()).bytes()) else null }
    }.getOrNull() }
    override suspend fun status(url: String, headers: Map<String, String>) = withContext(Dispatchers.IO) { runCatching {
        ask(url).newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; header("Range", "bytes=0-0") }.build()).execute().use { it.code }
    }.getOrDefault(0) }
    override suspend fun ranges(url: String, headers: Map<String, String>) = withContext(Dispatchers.IO) { runCatching {
        ask(url).newBuilder().protocols(listOf(okhttp3.Protocol.HTTP_1_1)).build()
            .newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; header("Range", "bytes=1048576-") }.build()).execute().use { it.code == 206 }
    }.getOrNull() }
    override fun resolve(base: String, url: String) = base.toHttpUrlOrNull()?.resolve(url)?.toString()
    override fun keep(name: String, text: String): String = File(cache.apply { mkdirs() }, name).apply { writeText(text) }.path
    override fun keep(name: String, bytes: ByteArray): String? = File(cache.apply { mkdirs() }, name).apply { writeBytes(bytes) }.path
    override fun path(url: String): String = runCatching { File(java.net.URI(url.replace(" ", "%20"))).path }.getOrNull() ?: url.removePrefix("file://")
    override fun local(url: String) = File(path(url)).readBytes()
    override fun piece(path: String, at: Long, most: Int): ByteArray = runCatching {
        java.io.RandomAccessFile(path, "r").use { f -> val n = (f.length() - at).coerceIn(0, most.toLong()).toInt(); ByteArray(n).also { f.seek(at); f.readFully(it) } }
    }.getOrDefault(ByteArray(0))
    override fun drop(path: String) { File(path).delete() }
    override fun text(bytes: ByteArray, encoding: String?) = readText(bytes, encoding)
    override fun language(code: String): String = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH)
}

/**
 * Where libass finds letters: fontconfig, told of Android's own fonts (each language's, as the system falls back to them), its cache
 * in the app's. Written before the first mpv starts.
 */
internal fun mpvFonts(c: Context) {
    val dir = File(c.filesDir, "mpv-fonts").apply { mkdirs() }
    val conf = File(dir, "fonts.conf")
    val text = """<?xml version="1.0"?>
<!DOCTYPE fontconfig SYSTEM "fonts.dtd">
<fontconfig>
  <dir>/system/fonts</dir>
  <dir>/product/fonts</dir>
  <cachedir>${File(c.cacheDir, "fontconfig").path}</cachedir>
  <alias><family>sans-serif</family><prefer><family>Roboto</family><family>Noto Sans</family><family>Noto Sans CJK SC</family><family>Noto Sans CJK JP</family></prefer></alias>
  <alias><family>serif</family><prefer><family>Noto Serif</family><family>Droid Serif</family></prefer></alias>
  <alias><family>monospace</family><prefer><family>Droid Sans Mono</family><family>Cutive Mono</family></prefer></alias>
  <alias><family>Georgia</family><prefer><family>Noto Serif</family></prefer></alias>
  <alias><family>Courier New</family><prefer><family>Droid Sans Mono</family><family>Cutive Mono</family></prefer></alias>
</fontconfig>
"""
    if (!conf.isFile || conf.readText() != text) conf.writeText(text)
    runCatching { android.system.Os.setenv("FONTCONFIG_FILE", conf.path, true); android.system.Os.setenv("FONTCONFIG_PATH", dir.path, true) }
}

/** The picture of a video mpv plays: a surface it draws on, made larger by hand as ExoPlayer's is. */
@Composable
internal fun MpvSurface(player: MpvVideo, modifier: Modifier, zoom: Zoom) {
    val core = player.core as? AndroidMpv ?: return
    AndroidView({ c -> SurfaceView(c).apply {
        keepScreenOn = true; isFocusable = false
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { core.attach(h.surface) }
            override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, t: Int) { core.sized(w, t) }
            override fun surfaceDestroyed(h: SurfaceHolder) { core.detach() }
        })
    } }, modifier, onRelease = { core.detach() }) { v ->
        v.scaleX = zoom.scale; v.scaleY = zoom.scale; v.translationX = zoom.x * v.width; v.translationY = zoom.y * v.height
    }
}

actual class MpvImage
actual fun dropImage(i: MpvImage) {}
actual fun MpvImage.glance(ratio: Float): IntArray? = null
actual fun MpvImage.bitmap(): androidx.compose.ui.graphics.ImageBitmap = error("mpv draws its own pictures on Android")
actual class Signal { private val s = Semaphore(0); actual fun wake() { s.release() }; actual fun await() { s.acquire(); s.drainPermits() } }
actual fun inThread(name: String, f: () -> Unit): Running { val t = Thread(f, name).apply { isDaemon = true; start() }; return object : Running { override fun join(ms: Long) = t.join(ms) } }
