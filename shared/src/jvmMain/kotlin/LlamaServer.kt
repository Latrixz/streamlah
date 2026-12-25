package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * llama.cpp's llama-server on a computer: a program of its own beside the app as TorrServer is, on the graphics chip (Metal on a
 * Mac, Vulkan on Windows), its key handed over in a file only this user reads, not on its command line where other programs see
 * it. A Mac's is in the app (tools/llama.sh); Windows' is llama.cpp's own build, fetched with the first model ([WindowsLlama]).
 */
class LlamaServer(private val bundled: File?, private val dir: File, http: OkHttpClient, scope: CoroutineScope, private val pack: WindowsLlama? = null) : LlamaRunner(http, scope) {
    private val program: File? get() = bundled?.takeIf { it.isFile } ?: pack?.program?.takeIf { pack.here }

    override val needs: Long get() = if (program != null || pack == null) 0 else WindowsLlama.SIZE
    override suspend fun fetchEngine(told: (Long) -> Boolean) = program != null || pack?.download(http, told) == true

    override suspend fun start(model: String, port: Int, key: String, args: List<String>): Started {
        val exe = program ?: throw DeviceCant()
        val keep = File(dir, "models").apply { mkdirs() }
        val keyFile = File(keep, ".server-key").apply { delete(); createNewFile(); setReadable(false, false); setReadable(true, true); writeText(key) }
        val p = try {
            ProcessBuilder(listOf(exe.absolutePath, "-m", model, "--host", "127.0.0.1", "--port", "$port", "--api-key-file", keyFile.path) + args)
                .directory(keep).redirectErrorStream(true)
                .redirectOutput(System.getenv("STREAMLAH_LLAMA_LOG")?.let { ProcessBuilder.Redirect.appendTo(File(it)) } ?: ProcessBuilder.Redirect.DISCARD)
                .also { b -> pack?.path?.let { b.environment()["PATH"] = it + File.pathSeparator + (b.environment()["PATH"] ?: "") } }
                .start()
        } catch (e: java.io.IOException) { keyFile.delete(); throw DeviceCant() }
        Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
        // Read as it starts; gone from the disk a moment after.
        Thread { Thread.sleep(30_000); keyFile.delete() }.apply { isDaemon = true }.start()
        return object : Started { override val alive get() = p.isAlive; override fun stop() { p.destroy(); keyFile.delete() } }
    }
}

/**
 * Windows' llama-server: llama.cpp's own build (Vulkan, with ggml's CPU parts for every x64 processor) of the very commit the
 * Mac's is built from (release b13368 is v1.2.0), unchanged, fetched from GitHub with the first model and checked by its
 * SHA-256, so the installer doesn't carry 30 MB for what only some use. Only what the server needs is kept from it. It runs
 * with Microsoft's C++ runtime, which the app's Java has ([runtimeBin]), and Vulkan's loader the app has for mpv ([native]).
 */
class WindowsLlama(dataDir: File, private val runtimeBin: File, private val native: File, private val mirror: () -> Boolean) {
    companion object {
        const val TAG = "b13368"
        const val NAME = "llama-b13368-bin-win-vulkan-x64.zip"
        const val SHA = "77549767d85ad0fa04d8c5823394baad7b24ee032e2f444b065c65d51e125a07"
        const val SIZE = 30_696_248L
        private val kept = setOf("llama-server.exe", "llama-server-impl.dll", "llama-common.dll", "llama.dll", "mtmd.dll", "ggml.dll", "ggml-base.dll", "ggml-vulkan.dll", "libomp.dll")
        fun keeps(name: String) = name in kept || (name.startsWith("ggml-cpu-") && name.endsWith(".dll"))
    }
    private val root = File(dataDir, "llama")
    private val dir = File(root, TAG)
    val program = File(dir, "llama-server.exe")
    val here: Boolean get() = runCatching { File(dir, "done").readText() == SHA }.getOrDefault(false) && kept.all { File(dir, it).isFile }
    val path: String get() = listOf(dir, runtimeBin, native).joinToString(File.pathSeparator) { it.path }

    suspend fun download(http: OkHttpClient, told: (Long) -> Boolean): Boolean = withContext(Dispatchers.IO) {
        if (here) return@withContext true
        root.mkdirs()
        val tmp = File(root, "$NAME.part")
        val got = runCatching {
            orMirror("https://github.com/ggml-org/llama.cpp/releases/download/$TAG/$NAME", mirror()) { url ->
                http.newCall(Request.Builder().url(url).header("User-Agent", "StreamLah/$APP_VERSION").build()).execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                    val d = MessageDigest.getInstance("SHA-256"); var n = 0L
                    r.body.byteStream().use { i -> tmp.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); d.update(b, 0, k); n += k; if (!told(n)) return@use false } } }
                    d.digest().joinToString("") { "%02x".format(it) } == SHA
                }
            }
        }.getOrElse { if (it is kotlinx.coroutines.CancellationException) { tmp.delete(); throw it }; false }
        if (!got) { tmp.delete(); return@withContext false }
        val fresh = File(root, "$TAG.new")
        try {
            fresh.deleteRecursively(); fresh.mkdirs()
            ZipInputStream(tmp.inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { e ->
                val name = e.name.substringAfterLast('/')
                if (!e.isDirectory && keeps(name)) File(fresh, name).outputStream().use { z.copyTo(it) }
            } }
            if (!kept.all { File(fresh, it).isFile }) return@withContext false
            File(fresh, "done").writeText(SHA)
            dir.deleteRecursively(); if (!fresh.renameTo(dir)) return@withContext false
            root.listFiles()?.filter { it.isDirectory && it.name != TAG }?.forEach { it.deleteRecursively() }
            true
        } catch (e: java.io.IOException) { fresh.deleteRecursively(); false }
        finally { tmp.delete() }
    }
}
