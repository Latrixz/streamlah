package com.streamlah

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * llama.cpp's server for Android (tools/llama.sh android): too big to be in every app (13 MB, 29 unpacked) for what only some
 * use, it is downloaded with the first model, as the mpv pack is, from streamlah-get, else GitHub's copy. 64-bit only: a
 * 32-bit app hasn't the memory a model needs.
 */
internal object LlamaPack {
    const val TAG = "v1.2.0-llama1"
    private const val SHA = "dee3a627ad15fb839eb4fae85d96fd98230a00147bb019a4f0e6e2248531a5fc"
    const val SIZE = 13_009_469L
    const val NAME = "llama-arm64-v8a.zip"
    /** In the order each needs the ones before it; ggml's CPU parts (libggml-cpu-*) are loaded by ggml from the folder. */
    val order = listOf("libc++_shared.so", "libggml-base.so", "libggml.so", "libllama.so", "libmtmd.so", "libllama-common.so", "libllama-server-impl.so", "libslllama.so")
    val runs: Boolean get() = android.os.Process.is64Bit()
    private fun root(c: Context) = File(c.filesDir, "llama")
    fun dir(c: Context) = File(root(c), TAG)
    /** Here as this app made it: its "done" says the SHA-256 it was checked against. */
    fun here(c: Context): Boolean = runCatching { File(dir(c), "done").readText() == SHA }.getOrDefault(false) && order.all { File(dir(c), it).isFile }

    /** Downloads and keeps it; false where it didn't come whole. [told]: bytes so far, false to stop. */
    suspend fun download(c: Context, http: OkHttpClient, told: (Long) -> Boolean): Boolean = withContext(Dispatchers.IO) {
        val tmp = File(c.cacheDir, "$NAME.part")
        var got = false
        for (url in listOfNotNull(testMirror?.let { "$it/$NAME" }, "$DOWNLOADS/$TAG/$NAME", "https://github.com/$APP_REPO/releases/download/$TAG/$NAME")) {
            ensureActive()
            got = runCatching {
                http.newCall(Request.Builder().url(url).header("User-Agent", "StreamLah/$APP_VERSION").build()).execute().use { r ->
                    if (!r.isSuccessful) return@use false
                    val d = MessageDigest.getInstance("SHA-256"); var n = 0L
                    r.body.byteStream().use { i -> tmp.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); d.update(b, 0, k); n += k; if (!told(n)) return@use false } } }
                    d.digest().joinToString("") { "%02x".format(it) } == SHA
                }
            }.getOrElse { if (it is CancellationException) { tmp.delete(); throw it }; false }
            if (got) break
        }
        if (!got) { tmp.delete(); return@withContext false }
        val into = dir(c); val fresh = File(root(c), "$TAG.new")
        try {
            fresh.deleteRecursively(); fresh.mkdirs()
            ZipInputStream(tmp.inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { e ->
                val f = File(fresh, e.name.substringAfterLast('/'))
                if (!e.isDirectory && f.name.endsWith(".so")) { f.outputStream().use { z.copyTo(it) }; f.setReadOnly() }
            } }
            if (!order.all { File(fresh, it).isFile }) return@withContext false
            File(fresh, "done").writeText(SHA)
            into.deleteRecursively(); if (!fresh.renameTo(into)) return@withContext false
            // Other versions' packs.
            root(c).listFiles()?.filter { it.name != TAG }?.forEach { it.deleteRecursively() }
            true
        } catch (e: java.io.IOException) { fresh.deleteRecursively(); false }
        finally { tmp.delete() }
    }
}

/**
 * Where models and the engine are fetched from instead, for trying them on an emulator before they are published: set only by
 * adb (`adb shell setprop debug.streamlah.mirror http://10.0.2.2:8771`), each file still checked against its SHA-256.
 */
internal val testMirror: String? get() = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.streamlah.mirror") as String }.getOrNull()?.takeIf { it.startsWith("http") }

internal object LlamaNative {
    @JvmStatic external fun run(dir: String, args: Array<String>): Int
    @JvmStatic external fun stop()
}

/**
 * The model runs in a process of the app's own (":llama", the manifest): a model too big for the memory free ends that
 * process, not the app, and its memory all comes back when it ends. Started by being bound, with the server's arguments;
 * let go, it ends. Never seen outside the app.
 */
class LlamaService : Service() {
    private var thread: Thread? = null
    override fun onBind(intent: Intent): IBinder {
        val dir = intent.getStringExtra("dir").orEmpty()
        val args = intent.getStringArrayExtra("args").orEmpty()
        if (thread == null) thread = Thread({
            val code = try {
                LlamaPack.order.forEach { System.load(File(dir, it).path) }
                LlamaNative.run(dir, arrayOf("llama-server") + args)
            } catch (t: Throwable) { android.util.Log.w("StreamLah", "llama: $t"); -1 }
            // Ended by itself (the model couldn't be read): this process goes, which the app sees.
            android.util.Log.i("StreamLah", "llama: ended $code")
            android.os.Process.killProcess(android.os.Process.myPid())
        }, "llama").apply { start() }
        return Binder()
    }
    override fun onDestroy() {
        runCatching { LlamaNative.stop() }
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}

/** [LlamaRunner] on Android: its server in [LlamaService]; its pack fetched with the first model ([DeviceAi.needs]). */
internal class AndroidLlama(private val context: Context, http: OkHttpClient, scope: CoroutineScope) : LlamaRunner(http, scope) {
    override val needs: Long get() = if (LlamaPack.here(context)) 0 else LlamaPack.SIZE
    override suspend fun fetchEngine(told: (Long) -> Boolean) = LlamaPack.here(context) || LlamaPack.download(context, http, told)

    override suspend fun start(model: String, port: Int, key: String, args: List<String>): Started = withContext(Dispatchers.Main) {
        if (!LlamaPack.here(context)) throw DeviceCant()
        var up = true
        val bound = CompletableDeferred<Boolean>()
        val c = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) { bound.complete(true) }
            override fun onServiceDisconnected(n: ComponentName?) { up = false }
            override fun onBindingDied(n: ComponentName?) { up = false }
            override fun onNullBinding(n: ComponentName?) { up = false; bound.complete(false) }
        }
        // The key goes in the server's own arguments, inside the app: no other app sees it.
        val i = Intent(context, LlamaService::class.java).putExtra("dir", LlamaPack.dir(context).path)
            .putExtra("args", (listOf("-m", model, "--host", "127.0.0.1", "--port", "$port", "--api-key", key) + args).toTypedArray())
        if (!context.bindService(i, c, Context.BIND_AUTO_CREATE)) throw DeviceCant()
        if (withTimeoutOrNull(15_000) { bound.await() } != true) { runCatching { context.unbindService(c) }; throw DeviceShort() }
        object : Started {
            override val alive get() = up
            override fun stop() { up = false; runCatching { context.unbindService(c) } }
        }
    }
}
