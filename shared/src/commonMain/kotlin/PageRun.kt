package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * What a Yorin extension asks of a browser (its `runWebView`): [o] its options ({url, userAgent?, headers?, script?,
 * pollScript?, timeoutMs?, visible?}), run in [page], which is closed after. The script goes into each document the
 * page comes to, as soon as it can be put there (where Yorin's own app puts it before the page's own scripts, these
 * pages can only be given it after: an extension's script waits for the page itself, as Comix's does); it may call
 * `__tachiyomi.post(text)` and `__tachiyomi.done()`. The poll script is asked every half second; a non-empty answer
 * ends it. The answer is Yorin's WebViewResult: {payloads, result, html, url, timedOut}.
 */
suspend fun runPage(page: WebPage, o: JsonObject, now: () -> Long, show: (WebPage) -> Unit = {}): JsonObject {
    fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
    val url = str("url") ?: throw IllegalArgumentException("No address")
    val limit = ((o["timeoutMs"] as? JsonPrimitive)?.longOrNull ?: 30_000L).coerceIn(1_000L, 20 * 60_000L)
    val headers = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
    val payloads = ArrayList<String>()
    var result: String? = null
    var timedOut = false
    var at = url
    try {
        str("userAgent")?.takeIf { it.isNotBlank() }?.let { page.agent(it) }
        page.load(url, headers)
        if ((o["visible"] as? JsonPrimitive)?.booleanOrNull == true) show(page)
        val tick = pageTick(str("script"), str("pollScript"))
        val start = now()
        var polled = 0L
        while (true) {
            // Quickly at first, so the script is in the page soon after each document begins; the poll every half second.
            delay(if (now() - start < 3_000) 100 else 250)
            val poll = now() - polled >= 500
            val t = runCatching { page.eval(tick(poll)) }.getOrNull()?.let { unJson(it) }
            if (t != null) {
                t["p"]?.let { it as? JsonArray }?.forEach { (it as? JsonPrimitive)?.contentOrNull?.let(payloads::add) }
                (t["u"] as? JsonPrimitive)?.contentOrNull?.let { at = it }
                if (poll) polled = now()
                val r = (t["r"] as? JsonPrimitive)?.contentOrNull
                if (!r.isNullOrEmpty()) { result = r; break }
                if ((t["d"] as? JsonPrimitive)?.booleanOrNull == true) break
            }
            if (now() - start >= limit) { timedOut = true; break }
        }
        val html = runCatching { page.eval("document.documentElement ? document.documentElement.outerHTML : ''") }.getOrNull()
            ?.let { runCatching { Json.parseToJsonElement(it).jsonPrimitive.contentOrNull }.getOrNull() ?: it }.orEmpty()
        return buildJsonObject {
            putJsonArray("payloads") { payloads.forEach { add(JsonPrimitive(it)) } }
            put("result", result?.let { JsonPrimitive(it) } ?: JsonNull)
            put("html", html); put("url", at); put("timedOut", timedOut)
        }
    } catch (e: CancellationException) { throw e } finally { runCatching { page.close() } }
}

/** What a page's eval gave: JSON, or JSON of a string of JSON (as Android's gives a script's string). */
private fun unJson(text: String): JsonObject? = runCatching {
    when (val e = Json.parseToJsonElement(text)) {
        is JsonObject -> e
        is JsonPrimitive -> e.contentOrNull?.let { Json.parseToJsonElement(it).jsonObject }
        else -> null
    }
}.getOrNull()

/** The script asked each time: it puts [script] into a document once, drains what was posted, and asks [poll] when told. */
internal fun pageTick(script: String?, poll: String?): (Boolean) -> String {
    val put = if (script.isNullOrBlank()) "" else "try { (0, eval)(${Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(script))}); } catch (e) {}"
    val ask = if (poll.isNullOrBlank()) null else "try { var v = (0, eval)(${Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(poll))}); r = v == null ? null : String(v); } catch (e) {}"
    return { polling ->
        """(function () { var w = window;
if (!w.__tqIn) { w.__tqIn = 1; w.__tqP = []; w.__tqD = false; w.__tachiyomi = { post: function (t) { w.__tqP.push(String(t)); }, done: function () { w.__tqD = true; } }; $put }
var r = null; ${if (polling && ask != null) ask else ""}
var p = w.__tqP; w.__tqP = [];
return JSON.stringify({ p: p, d: w.__tqD, r: r, u: String(location.href) }); })()"""
    }
}
