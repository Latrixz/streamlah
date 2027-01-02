package com.streamlah

import com.sun.jna.*
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.Semaphore

/** libmpv's own functions. */
internal interface LibMpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(h: Pointer): Int
    fun mpv_terminate_destroy(h: Pointer)
    fun mpv_set_option_string(h: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(h: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(h: Pointer, name: String): Pointer?
    fun mpv_free(p: Pointer)
    fun mpv_command(h: Pointer, args: Array<String?>): Int
    fun mpv_command_async(h: Pointer, id: Long, args: Array<String?>): Int
    fun mpv_wait_event(h: Pointer, timeout: Double): Pointer
    fun mpv_observe_property(h: Pointer, userdata: Long, name: String, format: Int): Int
    fun mpv_wakeup(h: Pointer)
    fun mpv_hook_add(h: Pointer, id: Long, name: String, priority: Int): Int
    fun mpv_hook_continue(h: Pointer, id: Long): Int
    fun mpv_render_context_create(out: PointerByReference, h: Pointer, params: Pointer): Int
    fun mpv_render_context_set_update_callback(c: Pointer, f: Update?, data: Pointer?)
    fun mpv_render_context_update(c: Pointer): Long
    fun mpv_render_context_render(c: Pointer, params: Pointer): Int
    fun mpv_render_context_free(c: Pointer)
    interface Update : Callback { fun invoke(data: Pointer?) }
    interface GetProc : Callback { fun invoke(ctx: Pointer?, name: String?): Pointer? }

    companion object {
        /** Null where the library isn't there. */
        val it: LibMpv? by lazy {
            // mpv only starts with numbers written the C way; on Linux, Java has set them to the system's language.
            if (System.getProperty("os.name").startsWith("Linux")) runCatching { (Native.load("c", CLib::class.java) as CLib).setlocale(1 /* LC_NUMERIC */, "C") }
            val dir = File(System.getProperty("streamlah.native") ?: System.getProperty("compose.application.resources.dir")?.let { "$it/native" } ?: ".")
            val file = listOf("libmpv.dylib", "libmpv-2.dll", "mpv-2.dll", "libmpv.so.2", "libmpv.so.1").map { File(dir, it) }.firstOrNull { it.exists() }
            // Linux: the library bundled with the app (its folder on the library path), or the system's.
            val names = if (file != null) listOf(file.path) else listOf("mpv", "libmpv.so.2", "libmpv.so.1")
            names.firstNotNullOfOrNull { n -> runCatching { Native.load(n, LibMpv::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")) as LibMpv }.onFailure { System.err.println("mpv ($n): $it") }.getOrNull() }
        }
    }
}

internal interface CLib : Library { fun setlocale(category: Int, locale: String?): Pointer? }

/** (type, data) pairs for the render calls, ended by a zero. */
private class Params(vararg pairs: Pair<Int, Pointer?>) {
    val at = Memory(16L * (pairs.size + 1)).apply { clear(); pairs.forEachIndexed { i, (t, p) -> setInt(16L * i, t); setPointer(16L * i + 8, p) } }
    private val keep = pairs.map { it.second }
}

internal class JvmMpv private constructor(private val lib: LibMpv, private val h: Pointer) : MpvCore {
    companion object {
        /**
         * Windows' sound in two channels, as a Mac's is: a laptop that says it has 5.1 (its driver set to it, or Spatial sound) was given
         * a film's 5.1 whole, and earbuds then heard only its sides, the voices of its centre lost (very quiet, even at the laptop's most).
         */
        private val twoChannels = System.getProperty("os.name").startsWith("Windows")
        /**
         * macOS 27 on: sound through AVFoundation, never CoreAudio. mpv 0.41's CoreAudio output fails there every time (its channel
         * layout is refused, -50) after it has asked CoreAudio to call it when a sound device comes or goes, and it doesn't take that
         * back: mpv went on to AVFoundation and the failed output was freed, so the next device that came or went (AirPlay, a
         * Bluetooth headset, a Mac nearby, even with nothing playing) called into freed memory and the app was ended (SIGABRT in
         * hotplug_cb, mp_msg). Mended in mpv after 0.41 ("register hotplug after successful audiounit init").
         */
        private val avFoundation = System.getProperty("os.name").startsWith("Mac") &&
            (System.getProperty("os.version")?.substringBefore('.')?.toIntOrNull() ?: 0) >= 27
        /**
         * Windows' mpv (0.42, every decoder) turns each picture into the colours drawn with zimg where it may, which on the
         * processor made a third of the pictures (8 a second of a 24's); FFmpeg's swscale, as before, makes them all.
         */
        fun make(): MpvCore? = LibMpv.it?.let { l -> l.mpv_create()?.let { h -> JvmMpv(l, h).also {
            if (twoChannels) { it.option("audio-channels", "stereo"); it.option("sws-allow-zimg", "no") }
            if (avFoundation) it.option("ao", "avfoundation")
        } } }
    }
    /**
     * Each call into mpv holds this to read, its end to write: a command still on its way from another thread (a seek, a
     * property read for the stats or the subtitles, the next stream's loadfile) as a stream is let go isn't made on a player
     * already destroyed. On Windows that wrote into freed memory and the app was ended with no report of Java's.
     */
    private val alive = java.util.concurrent.locks.ReentrantReadWriteLock()
    @Volatile private var ended = false
    private inline fun <T> live(otherwise: T, f: () -> T): T {
        val l = alive.readLock(); l.lock()
        try { return if (ended) otherwise else f() } finally { l.unlock() }
    }
    override fun option(name: String, value: String) { live(Unit) { lib.mpv_set_option_string(h, name, value) } }
    override fun get(name: String): String? = live(null) { val p = lib.mpv_get_property_string(h, name) ?: return@live null; try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) } }
    override fun set(name: String, value: String) { live(Unit) { lib.mpv_set_property_string(h, name, value) } }
    override fun command(vararg a: String) = live(-1) { lib.mpv_command(h, arrayOf(*a, null)) }
    private var render: Pointer? = null
    // Held here: the library calls it for as long as it lives.
    private var onUpdate: LibMpv.Update? = null
    override fun start(onPicture: () -> Unit): Boolean = live(false) {
        lib.mpv_initialize(h); lib.mpv_hook_add(h, 0, "on_preloaded", 50)
        onUpdate = object : LibMpv.Update { override fun invoke(data: Pointer?) = onPicture() }
        if (!make(false)) return@live false
        org.jetbrains.skia.impl.Library.staticLoad()
        true
    }

    /*
     * Anime upscaling ([Upscale]): mpv's shaders are drawn only where mpv draws on the graphics chip. While some are given, the pictures
     * are made there, into a texture of an OpenGL context of the player's own ([OffscreenGl]), and read back; with none, on the processor
     * as ever. Both are only ever spoken to from the thread that makes the pictures, which moves between them ([picture]).
     */
    /** Pictures are made on the graphics chip now. */
    @Volatile private var onChip = false
    /** Whether they should be: shaders were given. */
    @Volatile private var wantChip = false
    /** The graphics chip couldn't be had or drawn on: the processor from then on. */
    @Volatile private var chipBroken = false
    private var gl: OffscreenGl? = null; private var calls: GlCalls? = null
    private var target = 0 to 0; private var tw = 0; private var th = 0
    // Held: mpv calls it while the render context lives.
    private val getProc = object : LibMpv.GetProc { override fun invoke(ctx: Pointer?, name: String?): Pointer? = name?.let { gl?.proc(it) } }
    override val looksAlone get() = false
    override val shaded get() = onChip
    override val shades get() = OffscreenGl.can && !chipBroken
    override fun shaders(glsl: List<String>) {
        if (!OffscreenGl.can || chipBroken) return
        live(Unit) {
            // Written as files beside the others of the app's for a while; the list set in one go (between paths mpv takes ':', on Windows ';'):
            // one by one, each waited its turn, and a picture could come between them with half of the list.
            val dir = File(System.getProperty("java.io.tmpdir"), "streamlah-shaders").apply { mkdirs() }
            val paths = glsl.map { g -> if (ownShader(g)) g else File(dir, "${g.hashCode().toUInt()}-${g.length}.glsl").also { if (!it.exists()) it.writeText(g) }.path }
            lib.mpv_set_property_string(h, "glsl-shaders", paths.joinToString(File.pathSeparator))
        }
        wantChip = glsl.isNotEmpty() || always
        // The thread that makes pictures moves to it with the next one, asked for now.
        onUpdate?.invoke(null)
    }

    private var always = false
    override fun chipAlways() { if (OffscreenGl.can && !chipBroken) { always = true; wantChip = true; onUpdate?.invoke(null) } }

    private fun make(chip: Boolean): Boolean {
        val out = PointerByReference()
        val ok = if (!chip) {
            val api = Memory(3).apply { setString(0, "sw") }
            lib.mpv_render_context_create(out, h, Params(1 to api).at) == 0
        } else {
            val g = gl ?: OffscreenGl.make()?.also { gl = it; calls = GlCalls(it) } ?: return false
            if (!g.current()) return false
            // OpenGL drawn by the processor would make Anime4K crawl: as if there were none.
            val who = calls?.renderer()
            if (OffscreenGl.software(who)) { System.err.println("mpv: OpenGL is drawn by the processor here ($who)"); return false }
            val api = Memory(7).apply { setString(0, "opengl") }
            // mpv_opengl_init_params: where OpenGL's functions are, and nothing more.
            val init = Memory(24).apply { clear(); setPointer(0, CallbackReference.getFunctionPointer(getProc)) }
            lib.mpv_render_context_create(out, h, Params(1 to api, 2 to init).at) == 0
        }
        if (!ok || out.value == null) return false
        render = out.value; onChip = chip
        lib.mpv_render_context_set_update_callback(out.value, onUpdate, null)
        return true
    }
    /** Let go of the render context, and what the graphics chip kept for it. */
    private fun drop() {
        val r = render ?: return
        if (onChip) gl?.current()
        lib.mpv_render_context_set_update_callback(r, null, null); lib.mpv_render_context_free(r); render = null
        if (onChip) { runCatching { calls?.drop(target.first, target.second) }; target = 0 to 0; tw = 0; th = 0 }
        onChip = false
    }
    /** To the graphics chip or away from it: a render context let go takes the video with it, which is asked back. */
    private fun moveTo(chip: Boolean) {
        if (render == null || onChip == chip) return
        moving = true
        try { moved(chip) } finally { moving = false }
    }
    private fun moved(chip: Boolean) {
        // The video taken off first: a render context let go under it is a failed video output, which ends a file with no sound.
        val vid = get("vid")
        if (vid != null && vid != "no") { set("vid", "no"); val t0 = System.currentTimeMillis(); while (get("current-vo") != null && System.currentTimeMillis() - t0 < 1000) Thread.sleep(5) }
        drop()
        if (!make(chip) && chip) { System.err.println("mpv: no OpenGL, anime upscaling left out"); chipBroken = true; wantChip = false; make(false) }
        if (vid != null && vid != "no") set("vid", vid)
    }
    private fun letGoOfChip() { gl?.let { runCatching { it.close() } }; gl = null; calls = null }
    // The event is mpv's own memory, good until the next wait: read inside.
    override fun wait(seconds: Double): MpvCore.Heard = live(MpvCore.Heard(1)) {
        val e = lib.mpv_wait_event(h, seconds)
        when (val id = e.getInt(0)) {
            7 -> e.getPointer(16).let { MpvCore.Heard(id, it.getInt(0), it.getInt(4)) }
            25 -> MpvCore.Heard(id, hook = e.getPointer(16).getLong(8))
            // mpv_event_property: its name, its format (1 is text), and a pointer to the text's pointer.
            22 -> e.getPointer(16).let { p -> MpvCore.Heard(id, name = p.getPointer(0)?.getString(0, "UTF-8"), value = if (p.getInt(8) == 1) p.getPointer(16)?.getPointer(0)?.getString(0, "UTF-8") else null) }
            else -> MpvCore.Heard(id)
        }
    }
    override fun observe(name: String) { live(Unit) { lib.mpv_observe_property(h, 0, name, 1) } }
    // From the window's thread as it closes: never kept waiting while the player ends (it is ending then anyway).
    override fun wakeup() { val l = alive.readLock(); if (l.tryLock()) try { if (!ended) lib.mpv_wakeup(h) } finally { l.unlock() } }
    private val upright = Upright()
    /**
     * The video waits to be opened until its pictures are made where they are to be: one opened in the moment between two render contexts
     * ("No render context set") had no picture at all, only its sound, for as long as it played.
     */
    private fun settled() { val until = System.currentTimeMillis() + 3000; while (!stopped && (moving || wantChip != onChip && !chipBroken) && System.currentTimeMillis() < until) Thread.sleep(3) }
    /** Between two render contexts ([moveTo]): there is none a while. */
    @Volatile private var moving = false
    /** No pictures are made any more: nothing to wait for. */
    @Volatile private var stopped = false
    override fun goOn(hook: Long) { settled(); runCatching { upright.of(this) }; live(Unit) { lib.mpv_hook_continue(h, hook) } }
    // A move to the graphics chip or away from it is a picture to make too (with the video paused, the next would never come).
    override fun fresh() = live(false) { render?.let { (lib.mpv_render_context_update(it) and 1L != 0L) || wantChip != onChip } ?: false }
    // Several in turn: one that is on the screen, or on its way there, isn't written into. A picture is mpv's buffer itself,
    // not a copy: those of the last two sizes are kept as the size changes, as the picture on the screen may still be one of them.
    private val ring = arrayOfNulls<Pointer>(4); private var turn = 0; private var bw = 0; private var bh = 0
    private val size = Memory(8); private val stride = Memory(8); private val format = Memory(8).apply { setString(0, "bgr0") }; private val block = Memory(4).apply { setInt(0, 0) }
    override fun picture(w: Int, h: Int): org.jetbrains.skia.Image? = live(null) {
        if (wantChip != onChip && render != null) moveTo(wantChip)
        val c = render ?: return@live null
        val line = (w * 4 + 63) / 64 * 64
        if (bw != w || bh != h) { PictureMemory.retire(ring.toList()); ring.fill(null); bw = w; bh = h }
        turn = (turn + 1) % ring.size
        val buffer = ring[turn] ?: Memory(line.toLong() * h + 64).align(64).also { ring[turn] = it }
        size.setInt(0, w); size.setInt(4, h); stride.setLong(0, line.toLong())
        if (onChip) {
            if (onTheChip(c, w, h, line, buffer)) failed = 0
            // A graphics chip that can't draw it: on the processor again, without Anime4K, rather than no picture at all.
            else { if (++failed >= 3) { System.err.println("mpv: OpenGL failed, anime upscaling left out"); chipBroken = true; wantChip = false }; return@live null }
        }
        else {
            // Size, format, stride, where to; and no waiting for the time a picture is due.
            val p = Params(17 to size, 18 to format, 19 to stride, 20 to buffer, 12 to block)
            if (lib.mpv_render_context_render(c, p.at) < 0) return@live null
        }
        val info = org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)
        org.jetbrains.skia.Pixmap.make(info, Pointer.nativeValue(buffer), line).let { m -> org.jetbrains.skia.Image.makeFromPixmap(m).also { m.close(); PictureMemory.lend(it, buffer) } }
    }
    // mpv_opengl_fbo (framebuffer, width, height, its format: mpv's choice). Not flipped: mpv's top row lands in the texture's first,
    // which OpenGL reads back first.
    private val fboAt = Memory(16)
    /** Pictures the graphics chip failed to make, one after another. */
    private var failed = 0
    /** Drawn on the graphics chip into the texture, at [w]×[h], and read back into [to]. */
    private fun onTheChip(c: Pointer, w: Int, h: Int, line: Int, to: Pointer): Boolean {
        val g = gl ?: return false; val calls = calls ?: return false
        if (!g.current()) return false
        return runCatching {
            if (tw != w || th != h) { calls.drop(target.first, target.second); target = 0 to 0; target = calls.target(w, h); tw = w; th = h }
            fboAt.setInt(0, target.first); fboAt.setInt(4, w); fboAt.setInt(8, h); fboAt.setInt(12, 0)
            if (lib.mpv_render_context_render(c, Params(3 to fboAt, 12 to block).at) < 0) return false
            calls.read(target.first, w, h, line, to)
            true
        }.getOrElse { System.err.println("mpv on OpenGL: $it"); false }
    }
    /** Started for sound alone (a voice reading aloud): no pictures to draw. */
    override fun startSound() { live(Unit) { lib.mpv_initialize(h) } }
    override fun stopPictures() { stopped = true; live(Unit) { drop(); letGoOfChip() } }
    override fun end() {
        val l = alive.writeLock(); l.lock()
        try {
            if (ended) return
            drop(); letGoOfChip()
            ended = true
            lib.mpv_terminate_destroy(h)
            PictureMemory.retire(ring.toList()); ring.fill(null)
        } finally { l.unlock() }
    }
}

/**
 * The memory a player's pictures are in, kept from being freed while a picture made from it may still be drawn. A picture is
 * mpv's buffer itself, not a copy (Skia's image of it doesn't own it), and a buffer is JNA's, freed once nothing holds it. Only
 * the last two sizes' were held as the size changed: a window made larger or smaller (the small window's, full screen), with the
 * window's thread behind, let a buffer go while the picture on the screen, or Skia's recording of it, was still of it, and on
 * Windows the app was ended in ntdll (c0000005) with no report of Java's, as a user's log had it after streams failed over one
 * after another. Now a buffer lives as long as a picture of it (held by the picture, weakly) and a few seconds after it is put
 * aside, a player ended too.
 */
internal object PictureMemory {
    private const val KEEP_MS = 4000L
    private val lent = java.util.Collections.synchronizedMap(java.util.WeakHashMap<org.jetbrains.skia.Image, Pointer>())
    private val aside = ArrayDeque<Pair<Long, List<Pointer?>>>()
    @Volatile private var sweeping = false
    fun lend(image: org.jetbrains.skia.Image, buffer: Pointer) { lent[image] = buffer }
    fun retire(buffers: List<Pointer?>) {
        if (buffers.all { it == null }) return
        synchronized(aside) { aside.addLast(System.currentTimeMillis() to buffers) }
        sweep()
    }
    /** Buffers put aside more than [KEEP_MS] ago are let go; looked at again until none are left. */
    private fun sweep() {
        synchronized(aside) { val now = System.currentTimeMillis(); while (aside.isNotEmpty() && now - aside.first().first > KEEP_MS) aside.removeFirst(); if (aside.isEmpty() || sweeping) return; sweeping = true }
        inThread("picture-memory") {
            while (true) {
                Thread.sleep(KEEP_MS / 2)
                synchronized(aside) { val now = System.currentTimeMillis(); while (aside.isNotEmpty() && now - aside.first().first > KEEP_MS) aside.removeFirst(); if (aside.isEmpty()) { sweeping = false; return@inThread } }
            }
        }
    }
    internal val asideCount get() = synchronized(aside) { aside.size }
    internal fun lentFor(image: org.jetbrains.skia.Image): Pointer? = lent[image]
}
/** What may be read ahead of a video, in MB, on a computer with [memoryMb] (0 where it isn't known). */
internal fun readAheads(memoryMb: Long) = listOf(16, 32, 64, 128, 256, 512, 1024).filter { memoryMb <= 0 || it <= maxOf(128, memoryMb / 4) }
/**
 * What suits a computer with [memoryMb]: how much is read ahead and how much of what was played is kept, in MB. 160 and 300 on every
 * one was most of what an old one with 4 GB has left beside Windows, which then swaps to its disk as the video plays.
 */
internal fun suitsMemory(memoryMb: Long): Pair<Int, Int> = when {
    memoryMb <= 0 || memoryMb > 6_500 -> 160 to 300
    memoryMb > 3_000 -> 96 to 64
    else -> 48 to 24
}
/** [bufferMb]: the read ahead the person chose, 0 for none. */
internal class JvmHost(http: OkHttpClient, private val cache: File, private val bufferMb: Int = 0, memoryMb: Long = computerMemory() / 1_048_576) : MpvHost {
    private val client = http.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    override val agent get() = AGENT
    override val drawn get() = true
    private val suits = suitsMemory(memoryMb)
    override val buffer get() = suits.first
    /** Five minutes of what was played at a megabyte a second where the computer has the memory; no more than a small read ahead chosen, which is to save it. */
    override val behind get() = if (bufferMb in 1..64) minOf(bufferMb, suits.second) else suits.second
    override val log: String? get() = System.getenv("MPVLOG")
    override val surroundChoice get() = true
    // How an ASS file's lines are styled may be tried another way (MpvTest's ASSMODE): computers only, as the iPhone has no System.
    override val options get() = System.getProperty("streamlah.assOverride")?.let { mapOf("sub-ass-override" to it) }.orEmpty()
    override fun now() = System.currentTimeMillis()
    override suspend fun load(url: String, headers: Map<String, String>, most: Int) = withContext(Dispatchers.IO) { runCatching {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { if (it.isSuccessful) it.request.url.toString() to (if (most == Int.MAX_VALUE) it.body.bytes() else it.peekBody(most.toLong()).bytes()) else null }
    }.getOrNull() }
    override suspend fun status(url: String, headers: Map<String, String>) = withContext(Dispatchers.IO) { runCatching {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; header("Range", "bytes=0-0") }.build()).execute().use { it.code }
    }.getOrDefault(0) }
    override suspend fun leads(url: String, headers: Map<String, String>) = withContext(Dispatchers.IO) { runCatching {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; header("Range", "bytes=0-0") }.build()).execute().use { r -> r.request.url.toString().takeIf { r.isSuccessful } }
    }.getOrNull() }
    // HTTP/1.1, as FFmpeg asks: Google's downloads answered HTTP/2's ranges with the whole file even while they sent FFmpeg's parts.
    private val parts by lazy { client.newBuilder().protocols(listOf(okhttp3.Protocol.HTTP_1_1)).build() }
    override suspend fun ranges(url: String, headers: Map<String, String>) = withContext(Dispatchers.IO) { runCatching {
        // A MB in, as a seek asks; the answer let go once its first line is read, before the file.
        parts.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; header("Range", "bytes=1048576-") }.build()).execute().use { it.code == 206 }
    }.getOrNull() }
    override fun resolve(base: String, url: String) = base.toHttpUrlOrNull()?.resolve(url)?.toString()
    override fun keep(name: String, text: String): String = File(cache.apply { mkdirs() }, name).apply { writeText(text) }.path
    override fun keep(name: String, bytes: ByteArray): String? = File(cache.apply { mkdirs() }, name).apply { writeBytes(bytes) }.path
    // A download's address is "file://" and its path as it is: spaces on a Mac ("Application Support"), backslashes on Windows.
    override fun path(url: String): String = fileOf(url).path
    override fun local(url: String) = fileOf(url).readBytes()
    override fun piece(path: String, at: Long, most: Int): ByteArray = runCatching {
        java.io.RandomAccessFile(path, "r").use { f -> val n = (f.length() - at).coerceIn(0, most.toLong()).toInt(); ByteArray(n).also { f.seek(at); f.readFully(it) } }
    }.getOrDefault(ByteArray(0))
    override fun drop(path: String) { File(path).delete() }
    override fun text(bytes: ByteArray, encoding: String?) = readText(bytes, encoding)
    override fun language(code: String): String = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH)
}
internal fun fileOf(url: String): File = runCatching { File(java.net.URI(url.replace(" ", "%20"))) }.getOrNull()?.takeIf { it.exists() } ?: File(url.removePrefix("file://"))
internal fun mpvVideo(http: OkHttpClient, cache: File, bufferMb: Int, software: Boolean, sound: () -> Float = { 1f }, relay: suspend (String, Map<String, String>, String, Boolean) -> String? = { _, _, _, _ -> null }, previews: Boolean = true, own: OwnMpvReady? = null) =
    MpvVideo(JvmHost(http, cache, bufferMb), JvmMpv.make(), bufferMb, software, sound, own, relay).apply { if (previews) previewCore = { JvmMpv.make() } }

actual class Signal { private val s = Semaphore(0); actual fun wake() { s.release() }; actual fun await() { s.acquire(); s.drainPermits() } }
actual fun inThread(name: String, f: () -> Unit): Running { val t = Thread(f, name).apply { isDaemon = true; start() }; return object : Running { override fun join(ms: Long) = t.join(ms) } }
const val AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36"
