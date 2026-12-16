package com.streamlah

import io.github.charlietap.chasm.embedding.function
import io.github.charlietap.chasm.embedding.instance
import io.github.charlietap.chasm.embedding.invoke
import io.github.charlietap.chasm.embedding.module
import io.github.charlietap.chasm.embedding.moduleInfo
import io.github.charlietap.chasm.embedding.shapes.ChasmResult
import io.github.charlietap.chasm.embedding.shapes.Import
import io.github.charlietap.chasm.embedding.shapes.Instance
import io.github.charlietap.chasm.embedding.shapes.Store
import io.github.charlietap.chasm.embedding.store
import io.github.charlietap.chasm.host.HostFunction
import io.github.charlietap.chasm.host.HostMemory
import io.github.charlietap.chasm.host.readF32
import io.github.charlietap.chasm.host.readF64
import io.github.charlietap.chasm.host.readI32
import io.github.charlietap.chasm.host.withMemory
import io.github.charlietap.chasm.host.writeF32
import io.github.charlietap.chasm.host.writeF64
import io.github.charlietap.chasm.host.writeI32
import io.github.charlietap.chasm.host.writeI64
import io.github.charlietap.chasm.runtime.type.ExternalType
import io.github.charlietap.chasm.runtime.value.NumberValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.io.encoding.Base64

/** An HTML page taken apart, as Jsoup does (Ksoup on an iPhone): its nodes are the platform's own, given as they are. */
interface AidokuDom {
    fun parse(html: String, base: String, fragment: Boolean): Any
    /** 1 node, 2 text, 3 data, 4 comment, 5 element, 7 document. */
    fun kind(n: Any): Int
    /** Null where the query isn't one. */
    fun select(n: Any, query: String): List<Any>?
    fun selectFirst(n: Any, query: String): Any?
    fun children(n: Any): List<Any>
    fun childNodes(n: Any): List<Any>
    fun siblings(n: Any, nodes: Boolean): List<Any>
    fun parent(n: Any): Any?
    fun next(n: Any, nodes: Boolean): Any?
    fun previous(n: Any, nodes: Boolean): Any?
    fun text(n: Any): String
    fun untrimmedText(n: Any): String
    fun ownText(n: Any): String
    fun data(n: Any): String
    fun html(n: Any): String
    fun outerHtml(n: Any): String
    fun attr(n: Any, key: String): String
    fun hasAttr(n: Any, key: String): Boolean
    fun hasClass(n: Any, name: String): Boolean
    fun className(n: Any): String
    fun id(n: Any): String
    fun tagName(n: Any): String
    fun baseUri(n: Any): String
    /** Changes: "text", "html", "prepend", "append", "attr" ([b] its value), "removeAttr", "addClass", "removeClass", "remove". */
    fun change(n: Any, how: String, a: String, b: String): Boolean
    fun escape(text: String): String
    fun unescape(text: String): String
    /** A date [text] read by [format] (Unicode's patterns, as Swift's DateFormatter), in [locale] (none: English) and [zone] ("current" this device's): seconds, or null. */
    fun date(text: String, format: String, locale: String?, zone: String?): Double?
}

/** What an Aidoku source's host gives it: the web as the app's scripts have it, pages taken apart, and its settings kept. */
/** [clear]: a site's check passed in the app's browser (Cloudflare's), the headers that go past it; null where there is none. */
class AidokuWorld(val fetch: suspend (JsonObject) -> String, val dom: AidokuDom, val keep: (Map<String, String>) -> Unit, val log: (String) -> Unit = {},
    val clear: (suspend (String) -> Map<String, String>?)? = null)

/**
 * One Aidoku source run (its main.wasm, on Chasm), as Aidoku's own SDK (aidoku-rs, MIT) says a host is to: what it is
 * handed and hands back are descriptors to the host's things, or postcard in its memory. Not for more than one call at a time.
 */
private fun currentMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

internal class AidokuHost(wasm: ByteArray, private val id: String, prefs: Map<String, String>, private val world: AidokuWorld) {
    private class Request(var method: String) {
        var url: String? = null; val headers = LinkedHashMap<String, String>(); var body: ByteArray? = null; var timeout: Double? = null
        var status = 0; var finalUrl: String? = null; var answer: ByteArray? = null; val answerHeaders = HashMap<String, String>(); var sent = false
    }
    private class Nodes(val items: List<Any>, val nodes: Boolean)
    private class NodeRef(val n: Any, val nodes: Boolean)
    private class Buffer(val bytes: ByteArray)

    private val things = HashMap<Int, Any>()
    private var next = 1
    private fun hold(x: Any): Int { val r = next++; things[r] = x; return r }
    private fun text(s: String?): Int = if (s == null) -1 else hold(Buffer(s.encodeToByteArray()))

    /** Its settings, as postcard of the kind each was set as: "<kind>:<base64>". */
    private val kept = HashMap(prefs)
    /** Its settings as the person set them now. */
    fun prefs(p: Map<String, String>) { kept.clear(); kept.putAll(p) }
    var partial: ((ByteArray) -> Unit)? = null
    private var said = ""
    private var permits = 0; private var periodMs = 0L; private val sentAt = ArrayDeque<Long>()

    private val store: Store = store()
    private val instance: Instance
    init {
        val m = module(wasm).let { (it as? ChasmResult.Success)?.result ?: throw EngineError(tr("{1} could not be installed", id)) }
        val imports = moduleInfo(m).imports.map { d ->
            val type = (d.type as? ExternalType.Function)?.functionType ?: throw EngineError(tr("{1} could not be installed", id))
            val name = "${d.moduleName}.${d.entityName}"
            val results = type.results.types.map { it.toString() }
            Import(d.moduleName, d.entityName, function(store, type, HostFunction { p, r ->
                withMemory(0) {
                    val mem: HostMemory = this
                    val got = try { call(name, mem) { p.readI32(it) } } catch (e: AidokuStop) { throw e } catch (t: Throwable) { world.log("$name: ${t.message}"); -1L }
                    results.forEachIndexed { k, t ->
                        when {
                            "F64" in t -> r.writeF64(k, if (got is Double) got else (got as Number).toDouble())
                            "F32" in t -> r.writeF32(k, if (got is Float) got else (got as Number).toFloat())
                            "I64" in t -> r.writeI64(k, (got as Number).toLong())
                            else -> r.writeI32(k, (got as Number).toInt())
                        }
                    }
                }
            }))
        }
        instance = (instance(store, m, imports) as? ChasmResult.Success)?.result ?: throw EngineError(tr("{1} could not be installed", id))
        exports("start")
    }

    private class AidokuStop(message: String) : Exception(message)

    // ------------------------------------------------------------------ memory
    private fun HostMemory.bytes(ptr: Int, len: Int): ByteArray = if (len <= 0 || ptr == 0) ByteArray(0) else read(ByteArray(len), ptr, len)
    private fun HostMemory.str(ptr: Int, len: Int): String = bytes(ptr, len).decodeToString()
    /** A buffer the guest made: [len incl. its 8][cap] then postcard. */
    private fun HostMemory.encoded(ptr: Int): ByteArray { val len = readI32(ptr); return if (len < 8) ByteArray(0) else bytes(ptr + 8, len - 8) }

    // ------------------------------------------------------------------ imports
    /** One import asked for: what it answers ([arg] its i32 arguments; floats are read where an import has them). */
    private fun call(name: String, mem: HostMemory, arg: (Int) -> Int): Any {
        fun s(a: Int, b: Int) = mem.str(arg(a), arg(b))
        return when (name) {
            "std.destroy" -> { things.remove(arg(0)); 0 }
            "std.buffer_len" -> when (val x = things[arg(0)]) { is Buffer -> x.bytes.size; else -> -1 }
            "std.read_buffer" -> (things[arg(0)] as? Buffer)?.let { b -> val n = minOf(arg(2), b.bytes.size); mem.write(arg(1), b.bytes, 0, n); 0 } ?: -1
            "std.current_date" -> currentMillis() / 1000.0
            "std.utc_offset" -> -(zoneOffsetMs(currentMillis()) / 1000)
            "std.parse_date" -> world.dom.date(s(0, 1), s(2, 3), s(4, 5).ifEmpty { null }, s(6, 7).ifEmpty { null }) ?: -5.0
            "env.print" -> { said = s(0, 1); world.log(said); 0 }
            "env.abort" -> throw AidokuStop(said.ifEmpty { "It stopped" })
            "env.sleep" -> { runBlocking { delay(arg(0).coerceIn(0, 30) * 1000L) }; 0 }
            "env.send_partial_result" -> { partial?.invoke(mem.encoded(arg(0))); 0 }
            "defaults.get" -> kept[s(0, 1)]?.substringAfter(':')?.let { runCatching { Base64.decode(it) }.getOrNull() }?.let { hold(Buffer(it)) } ?: -1
            "defaults.set" -> {
                val key = s(0, 1); val kind = arg(2)
                if (kind == 6) kept.remove(key) else kept[key] = "$kind:" + Base64.encode(mem.encoded(arg(3)))
                world.keep(HashMap(kept)); 0
            }
            "net.init" -> hold(Request(METHODS.getOrElse(arg(0)) { "GET" }))
            "net.set_url" -> (things[arg(0)] as? Request)?.let { it.url = s(1, 2); 0 } ?: -1
            "net.set_header" -> (things[arg(0)] as? Request)?.let { it.headers[s(1, 2)] = s(3, 4); 0 } ?: -1
            "net.set_body" -> (things[arg(0)] as? Request)?.let { it.body = mem.bytes(arg(1), arg(2)); 0 } ?: -1
            "net.set_timeout" -> 0
            "net.send" -> (things[arg(0)] as? Request)?.let { send(listOf(it)).first() } ?: -1
            "net.send_all" -> {
                val rids = List(arg(1)) { mem.readI32(arg(0) + 4 * it) }
                val codes = send(rids.map { things[it] as? Request })
                if (codes.all { it == 0 }) 0 else { codes.forEachIndexed { k, c -> mem.writeI32(arg(0) + 4 * k, c) }; -10 }
            }
            "net.data_len" -> (things[arg(0)] as? Request)?.answer?.size ?: -8
            "net.read_data" -> (things[arg(0)] as? Request)?.answer?.let { a -> mem.write(arg(1), a, 0, minOf(arg(2), a.size)); 0 } ?: -8
            "net.get_status_code" -> (things[arg(0)] as? Request)?.takeIf { it.sent }?.status ?: -8
            "net.get_url" -> (things[arg(0)] as? Request)?.let { text(it.finalUrl ?: it.url) } ?: -9
            "net.get_header" -> (things[arg(0)] as? Request)?.answerHeaders?.get(s(1, 2).lowercase())?.let { text(it) } ?: -7
            "net.html" -> (things[arg(0)] as? Request)?.let { q -> q.answer?.let { hold(NodeRef(world.dom.parse(it.decodeToString(), q.finalUrl ?: q.url.orEmpty(), false), false)) } ?: -8 } ?: -1
            "net.get_image" -> -12
            "net.set_rate_limit" -> { permits = arg(0); periodMs = arg(1) * when (arg(2)) { 1 -> 60_000L; 2 -> 3_600_000L; else -> 1000L }; 0 }
            else -> if (name.startsWith("html.")) html(name.removePrefix("html."), mem, arg) else if (name.startsWith("js.")) -2 else if (name.startsWith("canvas.")) canvas(name, arg) else -1
        }
    }

    private fun canvas(name: String, arg: (Int) -> Int): Any = when (name) {
        "canvas.get_image_width", "canvas.get_image_height" -> 0f
        else -> -1
    }

    private fun html(op: String, mem: HostMemory, arg: (Int) -> Int): Any {
        val d = world.dom
        fun s(a: Int, b: Int) = mem.str(arg(a), arg(b))
        fun node(x: Any?) = if (x == null) -5 else hold(NodeRef(x, false))
        fun one() = things[arg(0)]
        fun singles(): List<Any> = when (val x = one()) { is NodeRef -> listOf(x.n); is Nodes -> x.items; else -> emptyList() }
        val x = one()
        return when (op) {
            "parse" -> hold(NodeRef(d.parse(s(0, 1), s(2, 3), false), false))
            "parse_fragment" -> hold(NodeRef(d.parse(s(0, 1), s(2, 3), true), false))
            "escape" -> text(d.escape(s(0, 1)))
            "unescape" -> text(d.unescape(s(0, 1)))
            "kind" -> when (x) { is NodeRef -> d.kind(x.n); is Nodes -> 6; else -> 0 }
            "select" -> {
                val q = s(1, 2); val all = ArrayList<Any>(); var bad = false
                for (n in singles()) { val got = d.select(n, q); if (got == null) bad = true else got.forEach { g -> if (all.none { it === g }) all += g } }
                if (bad && all.isEmpty()) -4 else hold(Nodes(all, false))
            }
            "select_first" -> singles().firstNotNullOfOrNull { d.selectFirst(it, s(1, 2)) }.let(::node)
            "size" -> (x as? Nodes)?.items?.size ?: -1
            "get" -> (x as? Nodes)?.items?.getOrNull(arg(1))?.let { hold(NodeRef(it, x.nodes)) } ?: -5
            "first" -> (x as? Nodes)?.items?.firstOrNull()?.let { hold(NodeRef(it, x.nodes)) } ?: -5
            "last" -> (x as? Nodes)?.items?.lastOrNull()?.let { hold(NodeRef(it, x.nodes)) } ?: -5
            "children" -> hold(Nodes(singles().flatMap { d.children(it) }, false))
            "child_nodes" -> (x as? NodeRef)?.let { hold(Nodes(d.childNodes(it.n), true)) } ?: -1
            "siblings" -> (x as? NodeRef)?.let { hold(Nodes(d.siblings(it.n, it.nodes), it.nodes)) } ?: hold(Nodes(emptyList(), false))
            "parent" -> (x as? NodeRef)?.let { d.parent(it.n) }.let(::node)
            "next" -> (x as? NodeRef)?.let { r -> d.next(r.n, r.nodes)?.let { hold(NodeRef(it, r.nodes)) } } ?: -5
            "previous" -> (x as? NodeRef)?.let { r -> d.previous(r.n, r.nodes)?.let { hold(NodeRef(it, r.nodes)) } } ?: -5
            "text" -> text(singles().joinToString(" ") { d.text(it) }.trim())
            "untrimmed_text" -> text(singles().joinToString("") { d.untrimmedText(it) })
            "own_text" -> text(singles().firstOrNull()?.let(d::ownText))
            "data" -> text(singles().joinToString("") { d.data(it) })
            "html" -> text(singles().joinToString("\n") { d.html(it) })
            "outer_html" -> text(singles().joinToString("\n") { d.outerHtml(it) })
            "attr" -> s(1, 2).let { k -> text(singles().firstOrNull { d.hasAttr(it, k.removePrefix("abs:")) }?.let { d.attr(it, k) } ?: "") }
            "has_attr" -> if (singles().any { d.hasAttr(it, s(1, 2)) }) 1 else 0
            "has_class" -> if (singles().any { d.hasClass(it, s(1, 2)) }) 1 else 0
            "class_name" -> text(singles().firstOrNull()?.let(d::className))
            "id" -> text(singles().firstOrNull()?.let(d::id))
            "tag_name" -> text(singles().firstOrNull()?.let(d::tagName))
            "base_uri" -> text(singles().firstOrNull()?.let(d::baseUri))
            "set_text" -> if (singles().all { d.change(it, "text", s(1, 2), "") }) 0 else -1
            "set_html" -> if (singles().all { d.change(it, "html", s(1, 2), "") }) 0 else -1
            "prepend" -> if (singles().all { d.change(it, "prepend", s(1, 2), "") }) 0 else -1
            "append" -> if (singles().all { d.change(it, "append", s(1, 2), "") }) 0 else -1
            "set_attr" -> if (singles().all { d.change(it, "attr", s(1, 2), s(3, 4)) }) 0 else -1
            "remove_attr" -> if (singles().all { d.change(it, "removeAttr", s(1, 2), "") }) 0 else -1
            "add_class" -> if (singles().all { d.change(it, "addClass", s(1, 2), "") }) 0 else -1
            "remove_class" -> if (singles().all { d.change(it, "removeClass", s(1, 2), "") }) 0 else -1
            "remove" -> { singles().forEach { d.change(it, "remove", "", "") }; 0 }
            else -> -1
        }
    }

    /** Sends each (at once where there are several), waiting its turn where the source keeps to so many a minute: each one's code, 0 for an answer. */
    private fun send(all: List<Request?>): List<Int> = runBlocking {
        all.map { q ->
            async {
                if (q == null) return@async -1
                val url = q.url ?: return@async -9
                turn()
                suspend fun ask(): JsonObject? {
                    val pass = siteOf(url)?.let { passes[it] }.orEmpty()
                    val got = try {
                        world.fetch(buildJsonObject {
                            put("url", url); put("method", q.method); put("as", "base64")
                            putJsonObject("headers") { (q.headers + pass.filterKeys { k -> q.headers.keys.none { it.equals(k, true) } }).forEach { (k, v) -> put(k, v) } }
                            q.body?.let { put("bodyBase64", Base64.encode(it)) }
                        })
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { return null }
                    return runCatching { Json.parseToJsonElement(got).jsonObject }.getOrNull()?.takeIf { it["__nuvioError"] == null }
                }
                var o = ask() ?: return@async -10
                // A site's check (Cloudflare's "Just a moment"): passed in the app's browser, then asked again with what it gave.
                if (checked(o)) world.clear?.let { clear ->
                    val site = siteOf(url)
                    val h = try { clear(url) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
                    if (site != null && h != null) { passes[site] = h; o = ask() ?: return@async -10 }
                }
                q.sent = true
                q.status = (o["status"] as? JsonPrimitive)?.intOrNull ?: 0
                q.finalUrl = (o["url"] as? JsonPrimitive)?.contentOrNull
                (o["headers"] as? JsonObject)?.forEach { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { q.answerHeaders[k.lowercase()] = it } }
                q.answer = (o["bodyBase64"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Base64.decode(it) }.getOrNull() }
                    ?: (o["body"] as? JsonPrimitive)?.contentOrNull?.let { b -> runCatching { Base64.decode(b) }.getOrNull() ?: b.encodeToByteArray() }
                0
            }
        }.awaitAll()
    }
    /** What passed each site's check, for the rest of its requests. */
    private val passes = HashMap<String, Map<String, String>>()
    private fun checked(o: JsonObject): Boolean {
        val status = (o["status"] as? JsonPrimitive)?.intOrNull ?: return false
        if (status != 403 && status != 503 && status != 429) return false
        val body = ((o["bodyBase64"] ?: o["body"]) as? JsonPrimitive)?.contentOrNull?.let { b -> runCatching { Base64.decode(b).decodeToString() }.getOrDefault(b) } ?: return false
        val title = Regex("<title>([^<]*)</title>", RegexOption.IGNORE_CASE).find(body.take(4000))?.groupValues?.get(1) ?: return "challenges.cloudflare.com" in body
        return checkOf(title) != null || "challenges.cloudflare.com" in body
    }
    private suspend fun turn() {
        if (permits <= 0 || periodMs <= 0) return
        while (true) {
            val now = currentMillis()
            val wait = synchronizedTurn(now)
            if (wait <= 0) return
            delay(wait)
        }
    }
    private fun synchronizedTurn(now: Long): Long {
        while (sentAt.isNotEmpty() && now - sentAt.first() >= periodMs) sentAt.removeFirst()
        if (sentAt.size < permits) { sentAt.addLast(now); return 0 }
        return periodMs - (now - sentAt.first()) + 5
    }

    // ------------------------------------------------------------------ calling it
    private fun exports(name: String, vararg args: Int): Int? {
        val r = invoke(store, instance, name, args.map { NumberValue.I32(it) })
        return when (r) {
            is ChasmResult.Success -> (r.result.firstOrNull() as? NumberValue.I32)?.value
            is ChasmResult.Error -> throw EngineError(said.takeIf { it.isNotBlank() } ?: r.error.error)
        }
    }
    fun has(name: String) = runCatching { io.github.charlietap.chasm.embedding.exports(instance).any { it.name == name } }.getOrDefault(false)

    /** Calls [name] with [args] (each postcard, else a number as it is); its answer's postcard, read by [read]. */
    fun <T> call(name: String, args: List<Any?>, read: (PostcardIn) -> T): T {
        val made = ArrayList<Int>()
        val values = args.map { a ->
            when (a) {
                is Int -> a
                is Boolean -> if (a) 1 else 0
                null -> -1
                is ByteArray -> hold(Buffer(a)).also { made += it }
                else -> throw IllegalArgumentException("$a")
            }
        }
        said = ""
        try {
            val r = exports(name, *values.toIntArray()) ?: throw EngineError(tr("It didn't answer"))
            if (r < 0) throw EngineError(said.removePrefix("Error: ").ifBlank { if (r == -3) tr("It didn't answer") else tr("It failed: {1}", ERRORS[r] ?: r.toString()) })
            val len = int(r)
            if (len == -1) { val total = int(r + 8); val msg = bytesAt(r + 12, total - 12).decodeToString(); free(r); throw EngineError(msg) }
            val data = bytesAt(r + 8, len - 8); free(r)
            return read(PostcardIn(data))
        } finally { made.forEach { things.remove(it) } }
    }
    private fun free(ptr: Int) { runCatching { invoke(store, instance, "free_result", listOf(NumberValue.I32(ptr))) } }
    private val memory by lazy { io.github.charlietap.chasm.embedding.exports(instance).first { it.name == "memory" }.value as io.github.charlietap.chasm.embedding.shapes.Memory }
    private fun int(ptr: Int): Int = (io.github.charlietap.chasm.embedding.memory.readInt(store, memory, ptr) as? ChasmResult.Success)?.result ?: throw EngineError(tr("It didn't answer"))
    private fun bytesAt(ptr: Int, len: Int): ByteArray = if (len <= 0) ByteArray(0) else ((io.github.charlietap.chasm.embedding.memory.readBytes(store, memory, ByteArray(len), ptr, len) as? ChasmResult.Success)?.result ?: throw EngineError(tr("It didn't answer")))

    /** A request the source built and left to the host ([get_image_request]): its address and headers. */
    fun requestOf(rid: Int): Pair<String?, Map<String, String>>? = (things.remove(rid) as? Request)?.let { it.url to it.headers.toMap() }

    companion object {
        private val METHODS = listOf("GET", "POST", "PUT", "HEAD", "DELETE", "PATCH", "OPTIONS", "CONNECT", "TRACE")
        /** Aidoku's own names for its errors, as its source would say them. */
        private val ERRORS = mapOf(-1 to "argument", -2 to "unimplemented", -4 to "HtmlError", -5 to "JsError", -6 to "CanvasError", -7 to "Utf8Error", -8 to "JsonParseError", -9 to "DeserializeError")
    }
}
