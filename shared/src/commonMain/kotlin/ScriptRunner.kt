package com.streamlah

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.AsyncFunctionBinding
import com.dokar.quickjs.binding.FunctionBinding
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

/** What a script's requests say they are where they don't say: a browser, as the sites they ask expect. */
const val SCRIPT_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
private fun quote(x: String) = JsonPrimitive(x).toString()

/** What a script has of the world, for as long as it runs. */
interface ScriptWorld {
    suspend fun fetch(o: JsonObject): String
    fun crypto(o: JsonObject): String
    fun page(op: String, o: JsonObject): String
    fun close()
}

/** What a script asks of the app ([what], with [payload]): the answer it is given as text, or null for none. */
typealias ScriptAsk = suspend (what: String, payload: JsonElement) -> String?

/** Runs scripts people add: in an engine of their own, with the web and nothing of this device. */
class ScriptRunner(private val on: CoroutineDispatcher, private val world: () -> ScriptWorld) {
    /** The web and pages as a script has them, for a source run elsewhere (an Aidoku one). */
    fun newWorld(): ScriptWorld = world()
    /** What scripts write to their console, where someone listens (tests). */
    var heard: ((String) -> Unit)? = null
    /**
     * A site's bot check cleared by the app's browser (hidden, else waiting for the person), as CloudStream's are:
     * the headers that pass it ("Cookie", "User-Agent"), or null where it wasn't. A script's own time stands still meanwhile.
     */
    var clearance: (suspend (url: String) -> Map<String, String>?)? = null
    /** A captcha on a site's page answered in the app's browser: its token, or null where none came. Time stands still meanwhile, as for [clearance]. */
    var captcha: (suspend (siteKey: String, url: String) -> String?)? = null
    /** What a Nuvio scraper answers: {"streams":[…]}, {"layout":[…]} or {"error":…}. */
    suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String =
        run(listOf(polyfill.replace("__NUVIO_SCRAPER_ID__", quote(id)).replace("__NUVIO_SETTINGS__", settings).replace("__NUVIO_TMDB_KEY__", quote(tmdbKey)), TIMERS,
            "var module = { exports: {} };\nvar exports = module.exports;\n(function() {\n$code\n})();", call), "nuvio_result", timeoutMs) { _, _ -> null }

    /**
     * A SkyStream plugin's answer to one call: {"value":…} or {"error":…}, with "prefs", what it set of its own
     * (a key to null where it was taken away). [setup] is nuvio.js and sky.js, ready to run. What it asks of the
     * app itself (sky_ask) goes to [ask].
     */
    suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk? = null): String {
        val set = LinkedHashMap<String, JsonElement>()
        val answer = run(setup + TIMERS + wrap(code) + call, "sky_result", timeoutMs, ask) { channel, text ->
            if (channel == "sky_pref") { val o = obj(text); o["key"]?.jsonPrimitive?.contentOrNull?.let { set[it] = o["value"] ?: JsonNull } }
            null
        }
        val o = runCatching { lax.parseToJsonElement(answer).jsonObject }.getOrElse { buildJsonObject { put("error", "It gave no answer") } }
        return JsonObject(o + ("prefs" to JsonObject(set))).toString()
    }

    private suspend fun run(scripts: List<String>, done: String, timeoutMs: Long, ask: ScriptAsk? = null, other: (channel: String, text: String) -> Any?): String {
        val result = CompletableDeferred<String>()
        val clearing = kotlinx.coroutines.flow.MutableStateFlow(0)
        val world = world()
        val js = QuickJs.create(on)
        js.memoryLimit = 96L shl 20; js.maxStackSize = 2L shl 20
        try {
            js.defineBinding("__host", FunctionBinding<Any?> { a ->
                val channel = a[0].toString(); val text = a.getOrNull(1)?.toString() ?: "{}"
                when {
                    channel == done -> { result.complete(text); null }
                    channel == "nuvio_log" -> { heard?.invoke(text); null }
                    channel == "nuvio_crypto" -> world.crypto(obj(text))
                    channel.startsWith("nuvio_dom_") -> world.page(channel.removePrefix("nuvio_dom_"), obj(text))
                    else -> other(channel, text)
                }
            })
            js.defineBinding("__hostFetch", AsyncFunctionBinding<Any?> { a -> world.fetch(obj(a[0].toString())) })
            js.defineBinding("__hostClear", AsyncFunctionBinding<Any?> { a ->
                val url = (a.getOrNull(0) as? String).orEmpty()
                val clear = clearance
                if (clear == null || !url.startsWith("http")) null
                else { clearing.update { it + 1 }; try { clear(url)?.let { h -> JsonObject(h.mapValues { JsonPrimitive(it.value) }).toString() } } finally { clearing.update { it - 1 } } }
            })
            js.defineBinding("__hostCaptcha", AsyncFunctionBinding<Any?> { a ->
                val o = obj(a[0].toString())
                val key = o["siteKey"]?.jsonPrimitive?.contentOrNull.orEmpty(); val url = o["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val solve = captcha
                if (solve == null || key.isBlank() || !url.startsWith("http")) null
                else { clearing.update { it + 1 }; try { solve(key, url) } finally { clearing.update { it - 1 } } }
            })
            // What a script asks of the app itself (a Mangayomi extension's extractor): its answer as text, or null.
            js.defineBinding("__hostAsk", AsyncFunctionBinding<Any?> { a ->
                val o = obj(a[0].toString())
                val on = ask
                if (on == null) null
                else { clearing.update { it + 1 }; try { on(o["what"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["payload"] ?: JsonNull) } finally { clearing.update { it - 1 } } }
            })
            js.defineBinding("__sleep", AsyncFunctionBinding<Any?> { a -> delay((a.getOrNull(0) as? Number)?.toLong()?.coerceIn(0, 120_000) ?: 0); clearing.first { it == 0 }; null })
            return coroutineScope {
                val run = launch(on) {
                    try {
                        js.evaluate<Any?>(BRIDGE)
                        for (s in scripts) js.evaluate<Any?>(s)
                        result.complete("""{"error":"It gave no answer"}""")
                    } catch (e: CancellationException) { throw e } catch (t: Throwable) { result.complete(buildJsonObject { put("error", t.message ?: t::class.simpleName) }.toString()) }
                }
                // Its time stands still while a site's check is being cleared for it.
                var left = timeoutMs
                var out: String? = null
                while (out == null && left > 0) {
                    out = withTimeoutOrNull(minOf(left, 1000)) { result.await() }
                    if (clearing.value == 0) left -= 1000
                }
                out = out ?: """{"error":"It took too long"}"""
                world.close(); runCatching { js.interruptEvaluation() }
                withTimeoutOrNull(3000) { run.cancelAndJoin() }
                out
            }
        } finally { withContext(NonCancellable + on) { runCatching { js.close() } } }
    }
    private fun obj(text: String) = lax.parseToJsonElement(text).jsonObject

    companion object {
        /** A plugin's code, as SkyStream runs it: in a function of its own, its four calls taken from it. */
        fun wrap(code: String) = "globalThis.__sky_exports = (function () {\nvar manifest = globalThis.manifest;\n$code\n;return { " +
            listOf("getHome", "search", "load", "loadStreams", "getSettings", "getProviders").joinToString(", ") { "$it: typeof $it !== 'undefined' ? $it : globalThis.$it" } + " };\n})();"
        // The app's own __host kept here: a Yorin extension's setup puts its host in its place.
        private const val BRIDGE = """
(function (H) {
globalThis.sendMessage = function (channel, text) {
  if (channel === 'nuvio_fetch') {
    var id = JSON.parse(text).id;
    __hostFetch(text).then(function (t) { var p = JSON.parse(t); if (p.__nuvioError) __nuvio_settle(id, null, p.__nuvioError); else __nuvio_settle(id, p, null); });
    return null;
  }
  if (channel === 'nuvio_cf_solve') {
    var c = JSON.parse(text);
    __hostClear(String(c.url || '')).then(function (t) { if (t) __nuvio_settle(c.id, JSON.parse(t), null); else __nuvio_settle(c.id, null, 'Cloudflare check not cleared'); }, function () { __nuvio_settle(c.id, null, 'Cloudflare check not cleared'); });
    return null;
  }
  if (channel === 'sky_captcha') {
    var k = JSON.parse(text);
    __hostCaptcha(text).then(function (t) { if (t) __nuvio_settle(k.id, t, null); else __nuvio_settle(k.id, null, 'The captcha was not answered'); }, function () { __nuvio_settle(k.id, null, 'The captcha was not answered'); });
    return null;
  }
  if (channel === 'sky_ask') {
    var q = JSON.parse(text);
    __hostAsk(text).then(function (t) { if (t != null) __nuvio_settle(q.id, t, null); else __nuvio_settle(q.id, null, 'It was not answered'); }, function (e) { __nuvio_settle(q.id, null, String(e)); });
    return null;
  }
  return H(channel, text);
};
})(__host);"""
        // The engine keeps the time itself.
        private const val TIMERS = """
(function (G) {
  var live = {}, seq = 0;
  G.setTimeout = function (fn, ms) { var id = ++seq, a = Array.prototype.slice.call(arguments, 2); live[id] = 1; __sleep(Number(ms) || 0).then(function () { if (!live[id]) return; delete live[id]; fn.apply(null, a); }).catch(function () {}); return id; };
  G.setInterval = function (fn, ms) { var id = ++seq, a = Array.prototype.slice.call(arguments, 2); live[id] = 1; (function again() { __sleep(Math.max(1, Number(ms) || 0)).then(function () { if (!live[id]) return; try { fn.apply(null, a); } catch (e) {} again(); }); })(); return id; };
  G.clearTimeout = G.clearInterval = G.clearImmediate = function (id) { delete live[id]; };
  G.setImmediate = function (fn) { return G.setTimeout(fn, 0); };
})(globalThis);"""
    }
}

