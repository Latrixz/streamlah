package com.streamlah

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.AsyncFunctionBinding
import com.dokar.quickjs.binding.FunctionBinding
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /** What one call has of its engine while it runs: where its answer goes, its web, what it asks. */
    private class Call(val done: String, val world: ScriptWorld, val ask: ScriptAsk?, val other: (channel: String, text: String) -> Any?) {
        val result = CompletableDeferred<String>()
        val clearing = kotlinx.coroutines.flow.MutableStateFlow(0)
        /** Done once the call is over: a request a script is held at ([fetchNow]) is let go. */
        val over = CompletableDeferred<Unit>()
        /**
         * A request answered at once, the script held meanwhile, for extensions written so (Mornye's): the app's own answer to
         * "fetch" ([ask]) where it has one, else the web's.
         */
        fun fetchNow(o: JsonObject): String = runBlocking {
            val asked = async { try { ask?.invoke("fetch", o) ?: world.fetch(o) } catch (e: CancellationException) { throw e } catch (t: Throwable) { buildJsonObject { put("__nuvioError", t.message ?: "It failed") }.toString() } }
            val end = launch { over.await(); asked.cancel() }
            try { asked.await() } catch (_: CancellationException) { """{"__nuvioError":"cancelled"}""" } finally { end.cancel() }
        }
    }

    /** An engine with an extension's setup read once, kept for its next call: [call] the one running in it. */
    private inner class Engine(val setup: List<String>) {
        val js = QuickJs.create(on).also { it.memoryLimit = 96L shl 20; it.maxStackSize = 2L shl 20 }
        @kotlin.concurrent.Volatile var call: Call? = null
        var ready = false
        var uses = 0
        var idleSince = 0L
        private fun now() = call ?: throw IllegalStateException("No call")
        init {
            js.defineBinding("__host", FunctionBinding<Any?> { a ->
                val c = now()
                val channel = a[0].toString(); val text = a.getOrNull(1)?.toString() ?: "{}"
                when {
                    channel == c.done -> { c.result.complete(text); null }
                    channel == "nuvio_log" -> { heard?.invoke(text); null }
                    channel == "nuvio_crypto" -> c.world.crypto(obj(text))
                    channel == "fetch_now" -> c.fetchNow(obj(text))
                    channel.startsWith("nuvio_dom_") -> c.world.page(channel.removePrefix("nuvio_dom_"), obj(text))
                    else -> c.other(channel, text)
                }
            })
            js.defineBinding("__hostFetch", AsyncFunctionBinding<Any?> { a -> now().world.fetch(obj(a[0].toString())).also(SilentSizes::saw) })
            js.defineBinding("__hostClear", AsyncFunctionBinding<Any?> { a ->
                val c = now()
                val url = (a.getOrNull(0) as? String).orEmpty()
                val clear = clearance
                if (clear == null || !url.startsWith("http")) null
                else { c.clearing.update { it + 1 }; try { clear(url)?.let { h -> JsonObject(h.mapValues { JsonPrimitive(it.value) }).toString() } } finally { c.clearing.update { it - 1 } } }
            })
            js.defineBinding("__hostCaptcha", AsyncFunctionBinding<Any?> { a ->
                val c = now()
                val o = obj(a[0].toString())
                val key = o["siteKey"]?.jsonPrimitive?.contentOrNull.orEmpty(); val url = o["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val solve = captcha
                if (solve == null || key.isBlank() || !url.startsWith("http")) null
                else { c.clearing.update { it + 1 }; try { solve(key, url) } finally { c.clearing.update { it - 1 } } }
            })
            // What a script asks of the app itself (a Mangayomi extension's extractor): its answer as text, or null.
            js.defineBinding("__hostAsk", AsyncFunctionBinding<Any?> { a ->
                val c = now()
                val o = obj(a[0].toString())
                val on = c.ask
                if (on == null) null
                else { c.clearing.update { it + 1 }; try { on(o["what"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["payload"] ?: JsonNull) } finally { c.clearing.update { it - 1 } } }
            })
            js.defineBinding("__sleep", AsyncFunctionBinding<Any?> { a -> val c = now(); delay((a.getOrNull(0) as? Number)?.toLong()?.coerceIn(0, 120_000) ?: 0); c.clearing.first { it == 0 }; null })
        }
        /** Its setup read, once: a big one (mangayomi.js, vega.js) from what it was compiled into before, in any engine. */
        suspend fun prepare() {
            if (ready) return
            js.evaluate<Any?>(BRIDGE)
            for (s in setup) {
                if (s.length < COMPILED_FROM) { js.evaluate<Any?>(s); continue }
                val code = compiled.get(s) ?: js.compile(s, "setup.js", false).also { compiled.put(s, it) }
                js.evaluate<Any?>(code)
            }
            ready = true
        }
        fun close() { runCatching { js.close() } }
    }

    /** Big scripts compiled once (the same mangayomi.js for every Mangayomi extension), the newest few. */
    private val compiled = object {
        private val kept = LinkedHashMap<String, ByteArray>()
        private val lock = Mutex()
        suspend fun get(s: String) = lock.withLock { kept.remove(s)?.also { kept[s] = it } }
        suspend fun put(s: String, b: ByteArray) = lock.withLock { kept[s] = b; while (kept.size > 4) kept.remove(kept.keys.first()) }
    }

    /**
     * How many engines are kept between calls, ready (a few MB each): fewer on a device short of memory, none at 0.
     * An engine idle longer than [IDLE_MS] is closed as the next call comes.
     */
    var keep = 6
    private val idle = ArrayList<Engine>()
    private val idleLock = Mutex()
    private fun clock() = START.elapsedNow().inWholeMilliseconds

    private suspend fun take(setup: List<String>): Engine? {
        val old = ArrayList<Engine>()
        val got = idleLock.withLock {
            val t = clock()
            idle.removeAll { e -> (t - e.idleSince > IDLE_MS).also { if (it) old += e } }
            idle.indexOfFirst { it.setup == setup }.takeIf { it >= 0 }?.let { idle.removeAt(it) }
        }
        old.forEach { it.close() }
        return got
    }
    private suspend fun give(e: Engine) {
        val out = ArrayList<Engine>()
        idleLock.withLock {
            e.idleSince = clock()
            if (keep > 0) idle += e else out += e
            while (idle.size > keep.coerceAtLeast(0)) out += idle.removeAt(0)
        }
        out.forEach { it.close() }
    }
    /** Every kept engine closed (the device short of memory; extensions changed). */
    suspend fun forget() { val out = idleLock.withLock { idle.toList().also { idle.clear() } }; out.forEach { it.close() } }

    private suspend fun run(scripts: List<String>, done: String, timeoutMs: Long, ask: ScriptAsk? = null, other: (channel: String, text: String) -> Any?): String {
        val setup = scripts.dropLast(1); val last = scripts.last()
        val kept = take(setup)
        val answer = runIn(kept ?: Engine(setup), last, done, timeoutMs, ask, other)
        // A script that kept something of a call before which this one tripped over: once more, in an engine of its own.
        if (kept != null && kept.uses > 0 && faulted(answer)) return runIn(Engine(setup), last, done, timeoutMs, ask, other)
        return answer
    }

    private suspend fun runIn(engine: Engine, last: String, done: String, timeoutMs: Long, ask: ScriptAsk?, other: (channel: String, text: String) -> Any?): String {
        val c = Call(done, world(), ask, other)
        engine.call = c
        var clean = false
        try {
            return coroutineScope {
                val run = launch(on) {
                    try {
                        engine.prepare()
                        engine.js.evaluate<Any?>(last)
                        c.result.complete("""{"error":"It gave no answer"}""")
                    } catch (e: CancellationException) { throw e } catch (t: Throwable) { c.result.complete(buildJsonObject { put("error", t.message ?: t::class.simpleName) }.toString()) }
                }
                // Its time stands still while a site's check is being cleared for it.
                var left = timeoutMs
                var out: String? = null
                while (out == null && left > 0) {
                    out = withTimeoutOrNull(minOf(left, 1000)) { c.result.await() }
                    if (c.clearing.value == 0) left -= 1000
                }
                val answered = out != null
                out = out ?: """{"error":"It took too long"}"""
                // What it left going (a request it didn't wait for, a timer) given a moment to end, else the engine is let go.
                clean = answered && withTimeoutOrNull(SETTLE_MS) { run.join() } != null && !run.isCancelled && !(engine.uses > 0 && faulted(out))
                c.over.complete(Unit)
                c.world.close()
                if (!clean) { runCatching { engine.js.interruptEvaluation() }; withTimeoutOrNull(3000) { run.cancelAndJoin() } }
                out
            }
        } finally {
            engine.call = null
            engine.uses++
            withContext(NonCancellable + on) {
                val small = clean && engine.ready && runCatching { engine.js.memoryUsage.memoryUsedSize < KEPT_BYTES }.getOrDefault(false)
                if (small) give(engine) else engine.close()
            }
        }
    }
    private fun faulted(answer: String) = "\"error\"" in answer && FAULT.containsMatchIn(answer)

    private fun obj(text: String) = lax.parseToJsonElement(text).jsonObject

    companion object {
        private val START = kotlin.time.TimeSource.Monotonic.markNow()
        /** Scripts this long or more are compiled once and kept so (mangayomi.js, vega.js, lnreader.js: 340 KB and more). */
        private const val COMPILED_FROM = 64 * 1024
        /** An engine left unused this long is closed. */
        private const val IDLE_MS = 3 * 60_000L
        /** How long what a script left going after its answer may take to end, for its engine to be kept. */
        private const val SETTLE_MS = 400L
        /** An engine holding more than this after a call is not kept. */
        private const val KEPT_BYTES = 24L shl 20
        /** A script's own fault (not a site's), which an engine used before may have caused. */
        private val FAULT = Regex("TypeError|ReferenceError|is not a function|is not defined|cannot read propert|InternalError", RegexOption.IGNORE_CASE)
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

