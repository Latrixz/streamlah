package com.streamlah

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Where the file playing ([playing]: its address as the source gave it) was found, once its server has sent the player on to it: asked
 * for there from then on. A Matroska file is opened three or four times before its first picture (its head, its index at the end, its
 * start again), and once more at each seek; through a resolver (PenguPlay's, 1 to 2 s to work out each time) every one of them
 * worked the file out anew. Where the found address no longer gives it, the source's own is asked again, as though none was kept.
 * Not a playlist's: its server may send each asking elsewhere on purpose.
 */
class FoundAddress(private val playing: () -> HttpUrl?) : Interceptor {
    private class Found(val from: HttpUrl, val at: HttpUrl)
    @Volatile private var found: Found? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.request()
        if (r.method != "GET" || r.url != playing()) return chain.proceed(r)
        found?.takeIf { it.from == r.url }?.let { f ->
            // What was meant for the first server alone isn't told to another, as OkHttp does when it is sent on.
            val there = r.newBuilder().url(f.at).apply { if (f.at.host != r.url.host || f.at.port != r.url.port || f.at.scheme != r.url.scheme) { removeHeader("Authorization"); removeHeader("Cookie") } }.build()
            val a = try { chain.proceed(there) } catch (e: IOException) { if (chain.call().isCanceled()) throw e; null }
            // Past the file's end (416) is an answer about the part asked for, not the address.
            if (a != null && (a.isSuccessful && isFile(a) || a.code == 416)) return a
            a?.close(); found = null
        }
        val a = chain.proceed(r)
        if (a.isSuccessful && a.request.url != r.url && isFile(a)) found = Found(r.url, a.request.url)
        return a
    }

    private fun isFile(a: Response): Boolean {
        val kind = a.header("Content-Type").orEmpty().lowercase()
        return "mpegurl" !in kind && "dash" !in kind && !kind.startsWith("text/") && "json" !in kind && "xml" !in kind
    }
}
