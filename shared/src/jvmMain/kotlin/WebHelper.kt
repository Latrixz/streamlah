package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The system's own browser, in a small program beside the app: WebKit on a Mac, WebView2 on Windows. */
internal class WebHelper(private val scope: CoroutineScope, private val data: File) : WebPages {
    private val windows = System.getProperty("os.name").startsWith("Win")
    private val program: File? by lazy {
        val dir = File(System.getProperty("streamlah.native") ?: System.getProperty("compose.application.resources.dir")?.let { "$it/native" } ?: ".")
        File(dir, if (windows) "streamlah-web.exe" else "streamlah-web").takeIf { it.exists() }?.also { if (!it.canExecute()) it.setExecutable(true) }
    }
    val there get() = program != null
    private val numbers = AtomicInteger(1)
    private val pages = ConcurrentHashMap<Int, Page>()
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<JsonElement?>>()
    private var process: Process? = null

    @Synchronized private fun process(): Process? = process?.takeIf { it.isAlive } ?: program?.let { f -> runCatching {
        ProcessBuilder(f.path, File(data, "web").path).redirectError(ProcessBuilder.Redirect.DISCARD).start().also { p ->
            process = p
            Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
            Thread {
                p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { l -> runCatching { Json.parseToJsonElement(l).jsonObject }.getOrNull()?.let(::heard) }
                waiting.values.forEach { it.complete(null) }; waiting.clear()
                scope.launch { pages.values.toList().forEach { it.onShut?.invoke() }; pages.clear() }
            }.apply { isDaemon = true }.start()
        }
    }.getOrNull() }
    private fun heard(o: JsonObject) {
        o["n"]?.jsonPrimitive?.intOrNull?.let { waiting.remove(it)?.complete(o["r"]); return }
        val p = pages[o["p"]?.jsonPrimitive?.intOrNull ?: return] ?: return
        scope.launch {
            o["ask"]?.jsonPrimitive?.contentOrNull?.let { p.onAsk?.invoke(it, o["m"]?.jsonPrimitive?.contentOrNull ?: "GET") }
            o["go"]?.jsonPrimitive?.contentOrNull?.let { p.onGo?.invoke(it) }
            if ("shut" in o) p.onShut?.invoke()
        }
    }
    private fun say(f: JsonObjectBuilder.() -> Unit) { val p = process() ?: return; runCatching { synchronized(p) { p.outputStream.write((buildJsonObject(f).toString() + "\n").toByteArray(Charsets.UTF_8)); p.outputStream.flush() } } }
    private suspend fun ask(ms: Long = 8000, f: JsonObjectBuilder.() -> Unit): JsonElement? { val n = numbers.getAndIncrement(); val d = CompletableDeferred<JsonElement?>(); waiting[n] = d; say { f(); put("n", n) }; return withTimeoutOrNull(ms) { d.await() }.also { waiting.remove(n) } }

    private inner class Page(val n: Int) : WebPage {
        override var stopAt: String? = null
            set(v) { field = v; say { put("op", "stop"); put("p", n); put("at", v) } }
        override var onGo: ((String) -> Unit)? = null
        override var onAsk: ((String, String) -> Unit)? = null
        override var onShut: (() -> Unit)? = null
        override fun load(url: String, headers: Map<String, String>) = say { put("op", "load"); put("p", n); put("url", url); putJsonObject("headers") { headers.forEach { (k, v) -> put(k, v) } } }
        override suspend fun eval(script: String) = ask { put("op", "eval"); put("p", n); put("js", script) }?.jsonPrimitive?.contentOrNull
        override suspend fun cookies(url: String) = (ask { put("op", "cookies"); put("p", n); put("url", url) } as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
        override suspend fun agent() = eval("navigator.userAgent")?.let { runCatching { Json.parseToJsonElement(it).jsonPrimitive.content }.getOrNull() } ?: AGENT
        override fun agent(name: String) = say { put("op", "agent"); put("p", n); put("name", name) }
        override fun show(title: String) = say { put("op", "show"); put("p", n); put("title", title) }
        override fun close() { pages.remove(n); say { put("op", "close"); put("p", n) } }
    }
    override suspend fun open(): WebPage? = withContext(Dispatchers.IO) {
        if (process() == null) return@withContext null
        Page(numbers.getAndIncrement()).also { p -> pages[p.n] = p; say { put("op", "open"); put("p", p.n); put("watch", if (windows) "" else watchScript("webkit.messageHandlers.sl.postMessage([u, m]);")) } }
    }
    override suspend fun forget(site: String) { ask { put("op", "forget"); put("site", site) } }
}
