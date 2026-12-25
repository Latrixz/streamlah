@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.streamlah

import com.streamlah.llama.sl_llama_run
import com.streamlah.llama.sl_llama_stop
import com.streamlah.llama.sl_llama_memory_free
import kotlinx.cinterop.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.Foundation.NSThread
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import kotlinx.coroutines.CancellationException
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import platform.posix.*
import kotlin.concurrent.Volatile

/**
 * A model run on the iPhone ([DeviceAi]): llama.cpp's server inside the app (tools/llama.sh ios, slllama.cpp), on a thread of its
 * own, answering on a free port of the phone's own to those with a key made anew at each start. The iPhone has no second process
 * for it, so one too big for the memory left (os_proc_available_memory, `sl_llama_memory_free`) isn't started: it is [DeviceShort], and the system
 * doesn't end the app for it. Unused for [IDLE] it stops and its memory is given back.
 */
class IosLlama(private val scope: CoroutineScope, private val logFile: String? = null, private val note: (String) -> Unit = {}) : DeviceAi {
    private class Running(val model: String, val url: String, val key: String) { @Volatile var alive = true }
    private var now: Running? = null
    // The last started, which may still be ending: one server at a time in the app.
    private var last: Running? = null
    private val lock = Mutex()
    private var idle: Job? = null
    // On the phone's GPU (Metal) until it fails to compute once in front; then, until the app is next brought back, on its CPU.
    @Volatile private var gpu = !simulator
    // Put away (another app, the screen locked): iOS lets no app use the GPU there, and stops its listening sockets. The model is
    // let go as the app goes, and what was being asked is asked again once it is back ([went] counts the times it went).
    @Volatile private var away = false
    @Volatile private var went = 0
    init {
        NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { _ -> away = true; went++; free() }
        NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationWillEnterForegroundNotification, null, null) { _ -> away = false; gpu = !simulator }
    }

    override suspend fun chat(path: String, ask: String): String {
        repeat(4) {
            while (away) delay(300)
            val times = went
            try {
                return try { chatOnce(path, ask) } catch (e: GpuFailed) {
                    if (away || went != times) throw e
                    // The GPU couldn't compute it in front (llama.cpp's "Compute error"): started again on the CPU, asked again.
                    lock.withLock { if (gpu) { now?.let(::stop); now = null; gpu = false } }
                    chatOnce(path, ask)
                }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                // Failed as the app was put away: asked again once it is back. Otherwise it is what it is.
                if (!away && went == times) throw e
            }
        }
        throw NetError("put away while it translated")
    }

    private class GpuFailed : Exception()

    private suspend fun chatOnce(path: String, ask: String): String {
        val r = lock.withLock { running(hereNow(path)) }
        idle?.cancel()
        try {
            val g = try {
                Net.ask(Net.request("${r.url}/v1/chat/completions", mapOf("Authorization" to "Bearer ${r.key}", "Content-Type" to "application/json"), "POST", ask.encodeToByteArray(), 15 * 60.0))
            } catch (e: NetError) {
                if (!r.alive) { lock.withLock { if (now === r) now = null }; throw DeviceShort() }
                throw e
            }
            val text = withContext(Dispatchers.Default) { g.text }
            if (g.code >= 500 && gpu && "Compute error" in text) throw GpuFailed()
            if (g.code >= 500 && Regex("(?i)alloc|out of memory|memory").containsMatchIn(text)) throw DeviceShort()
            if (g.code !in 200..299) throw NetError("llama-server said ${g.code}: ${text.take(200)}")
            return text
        } finally {
            idle = scope.launch { delay(IDLE); lock.withLock { if (now === r) { stop(r); now = null } } }
        }
    }

    override fun free() { idle?.cancel(); now?.let(::stop); now = null }

    /** Once the last one started has ended (after [free]). */
    internal suspend fun ended() { while (last?.alive == true) delay(50) }

    private fun stop(r: Running) { if (r.alive) sl_llama_stop() }

    private suspend fun running(path: String): Running {
        now?.takeIf { it.alive && it.model == path }?.let { return it }
        now = null
        last?.let { stop(it); while (it.alive) delay(50) }
        val size = FileSystem.SYSTEM.metadataOrNull(path.toPath())?.size ?: throw DeviceCant()
        // The model's weights, its working memory (a few hundred MB at 6144 tokens) and room for the app beside it.
        // (0 where the system sets no limit, as the simulator.)
        sl_llama_memory_free().takeIf { it > 0 }?.let { if (it < size + 700L * 1024 * 1024) { note("llama: memory free ${it shr 20} MB, the model ${size shr 20} MB"); throw DeviceShort() } }
        // And room in its address space, which runs out before its memory does (a phone's app has far less than its memory's
        // worth with the Java runtime's and the app's own reserved): the model is mapped whole, and the app must still find room
        // beside it. Where that isn't, it isn't started, rather than the app ending at its next save.
        if (!roomFor(size, 1024L * 1024 * 1024)) { note("llama: no address space for the model (${size shr 20} MB) and 1 GB beside it; " + spaceFree()); throw DeviceShort() }
        note("llama: starting the model (${size shr 20} MB); " + spaceFree())
        val port = freePort() ?: throw DeviceCant()
        val key = ByteArray(32).also { b -> b.usePinned { SecRandomCopyBytes(kSecRandomDefault, 32u, it.addressOf(0)) } }.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        val r = Running(path, "http://127.0.0.1:$port", key).also { last = it }
        val args = listOf("llama-server", "-m", path, "--host", "127.0.0.1", "--port", "$port", "--api-key", key,
            "-c", "6144", "-np", "1", "-ngl", if (gpu) "99" else "0", "-fa", "on", "-ctk", "q8_0", "-ctv", "q8_0", "--reasoning-budget", "0", "--no-webui", "--no-slots") +
            // What llama.cpp says of itself, kept beside the app's data (the iPhone has no console to read it from).
            (logFile?.let { listOf("--log-file", it) } ?: emptyList())
        NSThread {
            memScoped { sl_llama_run(args.size, allocArrayOf(args.map { it.cstr.ptr })) }
            r.alive = false
        }.apply { stackSize = 8uL * 1024u * 1024u; name = "llama" }.start()
        // Up once the model is read (from the phone's disk, a few seconds).
        repeat(900) {
            if (!r.alive) throw DeviceShort()
            val up = runCatching { Net.ask(Net.request("${r.url}/health", mapOf("Authorization" to "Bearer $key"), seconds = 2.0)).code == 200 }.getOrDefault(false)
            if (up) { now = r; return r }
            delay(200)
        }
        stop(r); throw DeviceShort()
    }

    companion object {
        /** How long it is kept ready after its last answer. */
        // On the phone a minute: its memory and address space are wanted back as soon as the reader or page is left.
        const val IDLE = 60_000L
        // The simulator's Metal can't make the buffers of a quantised cache (MTLSimDevice): there it runs on the Mac's CPU.
        private val simulator = platform.Foundation.NSProcessInfo.processInfo.environment["SIMULATOR_UDID"] != null
    }

    /** What address space is free now, as said in the log: in all (in pieces of 64 MB) and its biggest piece. */
    private fun spaceFree(): String {
        val piece = 64L * 1024 * 1024
        val got = ArrayList<COpaquePointer>()
        try {
            while (got.size < 400) { val p = mmap(null, piece.convert(), PROT_NONE, MAP_ANON or MAP_PRIVATE, -1, 0); if (p == MAP_FAILED || p == null) break; got += p }
        } finally { got.forEach { munmap(it, piece.convert()) } }
        var lo = 0L; var hi = 16L * 1024   // MB
        while (lo < hi) { val mid = (lo + hi + 1) / 2; val n = mid * 1024 * 1024; val p = mmap(null, n.convert(), PROT_NONE, MAP_ANON or MAP_PRIVATE, -1, 0); if (p == MAP_FAILED || p == null) hi = mid - 1 else { munmap(p, n.convert()); lo = mid } }
        return "free ${got.size * 64} MB in all, ${lo} MB in one piece"
    }

    /** Whether [one] bytes of address space can be had in one piece (the model is mapped whole) and [beside] more in pieces of 256 MB
     *  just now: reserved, and given back at once. */
    private fun roomFor(one: Long, beside: Long): Boolean {
        val piece = 256L * 1024 * 1024
        val got = ArrayList<Pair<COpaquePointer, Long>>()
        try {
            for (n in listOf(one) + List(((beside + piece - 1) / piece).toInt()) { piece }) {
                val p = mmap(null, n.convert(), PROT_NONE, MAP_ANON or MAP_PRIVATE, -1, 0)
                if (p == MAP_FAILED || p == null) return false
                got += p to n
            }
            return true
        } finally { got.forEach { (p, n) -> munmap(p, n.convert()) } }
    }

    /** A port of this phone's own no one listens on now. */
    private fun freePort(): Int? = memScoped {
        val s = socket(AF_INET, SOCK_STREAM, 0); if (s < 0) return null
        try {
            val a = alloc<sockaddr_in>().apply { sin_family = AF_INET.convert(); sin_port = 0u; sin_addr.s_addr = 0x0100007Fu /* 127.0.0.1, in the network's order */ }
            if (bind(s, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0) return null
            val n = alloc<socklen_tVar>().apply { value = sizeOf<sockaddr_in>().convert() }
            if (getsockname(s, a.ptr.reinterpret(), n.ptr) != 0) return null
            a.sin_port.toInt().let { ((it and 0xff) shl 8) or (it shr 8 and 0xff) }
        } finally { close(s) }
    }
}

/** A big file fetched on from where it was left ([Platform.fetchTo]), as Java's [fetchResuming] does. */
suspend fun fetchResumingIos(url: String, path: String, total: Long, told: (Long) -> Boolean): Long = withContext(Dispatchers.Default) {
    val fs = FileSystem.SYSTEM; val p = path.toPath(); p.parent?.let { fs.createDirectories(it) }
    var have = fs.metadataOrNull(p)?.size ?: 0L
    if (have > total) { fs.delete(p); have = 0L }
    if (have == total) return@withContext have
    var n = have; var from = have; var stopped = false; var last = 0L; var lastN = have
    var out: okio.BufferedSink? = null; val clock = kotlin.time.TimeSource.Monotonic.markNow()
    try {
        Net.stream(Net.request(url, if (have > 0) mapOf("Range" to "bytes=$have-") else emptyMap(), seconds = 60.0), onHead = { code, _ ->
            when (code) {
                416 -> false
                206 -> { out = fs.appendingSink(p).buffer(); true }
                in 200..299 -> { from = 0L; n = 0L; out = fs.sink(p).buffer(); true }
                else -> throw NetError("HTTP $code")
            }
        }) { b ->
            out!!.write(b); n += b.size
            val t = clock.elapsedNow().inWholeMilliseconds
            if (t - last > 500 || n - lastN >= 1 shl 20) { last = t; lastN = n; if (!told(n)) stopped = true }
            !stopped && n < total
        }
    } finally { out?.close() }
    if (!stopped) told(n)
    n
}

/** A file's SHA-256 read a MB at a time. */
suspend fun sha256FileIos(path: String): String? = withContext(Dispatchers.Default) {
    runCatching {
        memScoped {
            val c = alloc<platform.CoreCrypto.CC_SHA256_CTX>(); platform.CoreCrypto.CC_SHA256_Init(c.ptr)
            FileSystem.SYSTEM.source(path.toPath()).buffer().use { i ->
                val b = ByteArray(1 shl 20)
                while (true) { val k = i.read(b); if (k < 0) break; b.usePinned { platform.CoreCrypto.CC_SHA256_Update(c.ptr, it.addressOf(0), k.convert()) } }
            }
            val out = UByteArray(32); out.usePinned { platform.CoreCrypto.CC_SHA256_Final(it.addressOf(0), c.ptr) }
            out.joinToString("") { it.toString(16).padStart(2, '0') }
        }
    }.getOrNull()
}
