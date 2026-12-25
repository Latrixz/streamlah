package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * A model run on this device ([DeviceAi]) by llama.cpp's server: started by [start] (a program beside the app on a computer,
 * a process of the app's own on Android) on a free port of this device's own, with a key made anew at each start, and asked
 * there. Started with the model asked for; another model, it starts again with that one. Unused for [IDLE] it stops, and its
 * memory (a few GB) is given back. One that can't start or goes away (the memory isn't free) is [DeviceShort]; one whose
 * engine or model file isn't there, [DeviceCant].
 */
abstract class LlamaRunner(protected val http: OkHttpClient, private val scope: CoroutineScope) : DeviceAi {
    /** A server started: whether it still runs, and how it is stopped. */
    interface Started { val alive: Boolean; fun stop() }
    private class Running(val started: Started, val model: String, val url: String, val key: String)
    private var now: Running? = null
    private val lock = Mutex()
    private var idle: Job? = null
    private val asking = http.newBuilder().readTimeout(10, TimeUnit.MINUTES).callTimeout(15, TimeUnit.MINUTES).build()

    /** Starts the server on [model], answering on 127.0.0.1:[port] to those with [key]; [args] are the rest of its arguments. */
    protected abstract suspend fun start(model: String, port: Int, key: String, args: List<String>): Started

    override suspend fun chat(path: String, ask: String): String {
        val r = lock.withLock { running(path) }
        idle?.cancel()
        try {
            return withContext(Dispatchers.IO) {
                val call = asking.newCall(Request.Builder().url("${r.url}/v1/chat/completions").header("Authorization", "Bearer ${r.key}")
                    .post(ask.toRequestBody("application/json".toMediaType())).build())
                runInterruptible { call.execute() }.use { a ->
                    val text = a.body.string()
                    if (a.code >= 500 && Regex("(?i)alloc|out of memory|memory").containsMatchIn(text)) throw DeviceShort()
                    if (!a.isSuccessful) throw java.io.IOException("llama-server said ${a.code}: ${text.take(200)}")
                    text
                }
            }
        } catch (e: java.io.IOException) {
            // It went away while it answered (the system took its memory back): said as memory short, started again next time.
            if (!r.started.alive) { lock.withLock { if (now === r) now = null }; throw DeviceShort() }
            throw e
        } finally {
            idle = scope.launch { delay(IDLE); lock.withLock { if (now === r) { r.started.stop(); now = null } } }
        }
    }

    override fun free() { idle?.cancel(); now?.started?.stop(); now = null }

    private suspend fun running(path: String): Running = withContext(Dispatchers.IO) {
        now?.takeIf { it.started.alive && it.model == path }?.let { return@withContext it }
        now?.started?.stop(); now = null
        if (!java.io.File(path).isFile) throw DeviceCant()
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        val key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        // What is asked is a few dozen lines, so 6144 tokens is room for the question and its answer; its memory halved (q8_0).
        val s = start(path, port, key, listOf("-c", "6144", "-np", "1", "-ngl", "99", "-fa", "on", "-ctk", "q8_0", "-ctv", "q8_0",
            "--reasoning-budget", "0", "--no-webui", "--no-slots"))
        val r = Running(s, path, "http://127.0.0.1:$port", key)
        // Up once the model is read (a few seconds; the first time from a disk, or on a phone, longer).
        repeat(900) {
            if (!s.alive) throw DeviceShort()
            val up = runCatching { http.newCall(Request.Builder().url("${r.url}/health").header("Authorization", "Bearer $key").build()).execute().use { it.code == 200 } }.getOrDefault(false)
            if (up) { now = r; return@withContext r }
            delay(200)
        }
        s.stop(); throw DeviceShort()
    }

    companion object {
        /** How long it is kept ready after its last answer: the next chapter's is asked soon after the last. */
        const val IDLE = 5 * 60_000L
    }
}
