package com.streamlah.manga

import java.net.InetAddress
import java.util.function.BiFunction
import java.util.function.Function
import java.util.function.Supplier

/**
 * What the app does for the host. The host runs in a class loader of its own, with its own OkHttp, so these pass
 * only Java's own types (see MangaRuntime).
 */
object Hooks {
    /** A site's clearance from the app's browser: its cookies, the agent they are bound to, and whether the browser earned it just now (else one it held). */
    class Clearance(val cookies: Map<String, String>, val agent: String, val earned: Boolean)
    /** What a request sent from inside one of the site's pages got: its status, where it ended up, its headers, its body as text. */
    class PageAnswer(val status: Int, val url: String, val headers: Map<String, String>, val body: String)

    /**
     * [url]'s clearance; null where it failed. [failed]: the cookies a request just met the check with, so the browser
     * solves again rather than hand that one back.
     */
    @Volatile var solve: (url: String, failed: Map<String, String>?) -> Clearance? = { _, _ -> null }
    /** A request sent from inside one of the site's pages, for a site that lets only its browser through; null where it can't be. */
    @Volatile var fetch: (url: String, method: String, headers: Map<String, String>, body: String?) -> PageAnswer? = { _, _, _, _ -> null }
    @Volatile var dns: (host: String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
    @Volatile var agent: () -> String? = { null }
    @Volatile var log: (String) -> Unit = {}

    @Suppress("UNCHECKED_CAST")
    fun take(from: Map<String, Any>) {
        fun clearance(m: Map<String, String>?) = m?.let { Clearance(it.filterKeys { k -> !k.startsWith("\u0000") }, it["\u0000agent"] ?: "", it["\u0000earned"] != "false") }
        // Naming the clearance that failed; an app from before passes the address alone.
        when (val f = from["solve"]) {
            is BiFunction<*, *, *> -> (f as BiFunction<String, Map<String, String>?, Map<String, String>?>).let { g -> solve = { url, failed -> clearance(g.apply(url, failed)) } }
            is Function<*, *> -> (f as Function<String, Map<String, String>?>).let { g -> solve = { url, _ -> clearance(g.apply(url)) } }
        }
        (from["fetch"] as? Function<Map<String, Any?>, Map<String, Any?>?>)?.let { f ->
            fetch = { url, method, headers, body ->
                f.apply(mapOf("url" to url, "method" to method, "headers" to headers, "body" to body))?.let { a ->
                    val status = (a["status"] as? Number)?.toInt() ?: return@let null
                    PageAnswer(status, a["url"] as? String ?: url, (a["headers"] as? Map<String, String>).orEmpty(), a["body"] as? String ?: "")
                }
            }
        }
        (from["dns"] as? Function<String, List<InetAddress>>)?.let { f -> dns = { f.apply(it) } }
        (from["agent"] as? Supplier<String?>)?.let { f -> agent = { f.get() } }
        (from["version"] as? String)?.let { eu.kanade.tachiyomi.AppInfo.name = it }
        (from["log"] as? java.util.function.Consumer<String>)?.let { f -> log = { f.accept(it) } }
    }
}
