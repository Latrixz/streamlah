package com.streamlah

import okhttp3.Cookie
import okhttp3.Interceptor
import okhttp3.Response

/**
 * The cookies a stream's servers set as it plays, given back to them as a browser and FFmpeg do: some let a list's pieces be had only
 * with the pass set beside the list (Akamai's __hdnea__, on JioTV's channels), and OkHttp keeps none by itself. A network interceptor,
 * so that one set on the way (a redirect's) counts too. What the source itself says in its Cookie header stays, and wins.
 */
class StreamCookies : Interceptor {
    private val had = LinkedHashMap<String, Cookie>()

    /** Another stream: nothing of the last one's is told to its servers. */
    fun clear() = synchronized(had) { had.clear() }

    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.request(); val now = System.currentTimeMillis()
        val said = r.header("Cookie")
        val names = said.orEmpty().split(';').map { it.substringBefore('=').trim() }.toSet()
        val mine = synchronized(had) { had.values.filter { it.expiresAt > now && it.name !in names && it.matches(r.url) } }
        val a = chain.proceed(if (mine.isEmpty()) r else r.newBuilder().header("Cookie", (listOfNotNull(said?.takeIf { it.isNotBlank() }) + mine.map { "${it.name}=${it.value}" }).joinToString("; ")).build())
        val set = Cookie.parseAll(r.url, a.headers)
        if (set.isNotEmpty()) synchronized(had) { set.forEach { had["${it.name}|${it.domain}|${it.path}"] = it } }
        return a
    }
}
