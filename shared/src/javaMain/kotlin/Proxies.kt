package com.streamlah

import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * Java's way to a proxy, for the whole process: OkHttp's clients (the app's, the engines', pictures', the player's on
 * Android) and HttpURLConnection ask it for each connection. With none set, what was there before answers, as it did.
 * Installed before the first client is made, as a client keeps the one there was then.
 * An extension that puts its own in its place (ByeDPI's local proxy) is asked instead, by the clients made before it too:
 * on Android the player's, so a video goes its way as in CloudStream, whose player has the extensions' client.
 */
object Proxies : ProxySelector() {
    private var before: ProxySelector? = null
    @Volatile private var installed = false
    /** The engine's process on a computer: the app writes the proxy here, and it is read again as it changes. */
    @Volatile private var file: File? = null
    @Volatile private var looked = 0L; @Volatile private var stamp = -1L

    @Synchronized fun install() {
        if (installed) return
        before = getDefault()?.takeIf { it !== this }
        setDefault(this); installed = true
    }
    /** Followed from [f], which the app keeps ([write]). */
    fun follow(f: File) { file = f; install(); read() }
    internal fun unfollow() { file = null; stamp = -1 }
    fun write(f: File, to: ProxyAt?) { runCatching { f.parentFile?.mkdirs(); f.writeText(to?.toString().orEmpty()) } }

    private fun read() {
        val f = file ?: return
        val now = System.currentTimeMillis(); if (now - looked < 1000) return
        looked = now
        val at = f.lastModified(); if (at == stamp) return
        stamp = at; Proxying.now = runCatching { proxyAt(f.readText()) }.getOrNull()
    }

    /** Asking an extension's, which may ask this again. */
    private val asking = ThreadLocal<Boolean>()
    /** What answers when the person set no proxy: one an extension made the process's since, else the one before. */
    private fun other(): ProxySelector? = getDefault()?.takeIf { it !== this && asking.get() != true } ?: before

    override fun select(uri: URI?): List<Proxy> {
        read()
        val p = Proxying.now
        val scheme = uri?.scheme?.lowercase()
        if (p == null || uri == null || (scheme != "http" && scheme != "https" && scheme != "ws" && scheme != "wss") || nearby(uri.host.orEmpty())) {
            val o = other() ?: return listOf(Proxy.NO_PROXY)
            asking.set(true)
            // An extension's taken away (its classes gone) or failing: straight, as before it was there.
            return try { o.select(uri)?.takeIf { it.isNotEmpty() } ?: listOf(Proxy.NO_PROXY) } catch (_: Throwable) { before?.takeIf { it !== o }?.select(uri) ?: listOf(Proxy.NO_PROXY) } finally { asking.remove() }
        }
        return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(p.host, p.port)))
    }
    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        if (Proxying.now != null) return
        val o = other() ?: return
        asking.set(true)
        try { runCatching { o.connectFailed(uri, sa, ioe) } } finally { asking.remove() }
    }
}
