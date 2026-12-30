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
        return listOf(Proxy(if (p.socks) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(p.host, p.port)))
    }
    /**
     * Where an extension sends the app's requests (ByeDPI's proxy on this device, against blocking), as a web view's proxy rule
     * ("socks://127.0.0.1:1080"): web pages go its way too. Null where none does, or where the person set a proxy of their own.
     */
    fun extensionRule(): String? {
        if (Proxying.now != null) return null
        val o = other()?.takeIf { it !== before } ?: return null
        asking.set(true)
        return try {
            o.select(URI("https://example.com/")).orEmpty().firstNotNullOfOrNull { p ->
                val a = p.address() as? InetSocketAddress ?: return@firstNotNullOfOrNull null
                val host = a.hostString.orEmpty()
                if (host != "127.0.0.1" && host != "localhost" && host != "::1") null
                else when (p.type()) { Proxy.Type.SOCKS -> "socks://$host:${a.port}"; Proxy.Type.HTTP -> "http://$host:${a.port}"; else -> null }
            }
        } catch (_: Throwable) { null } finally { asking.remove() }
    }
    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        if (Proxying.now != null) return
        val o = other() ?: return
        asking.set(true)
        try { runCatching { o.connectFailed(uri, sa, ioe) } } finally { asking.remove() }
    }
}

/**
 * One way at a time for the app's clients. OkHttp 5 otherwise starts the next way while one is still connecting (fast
 * fallback, 250 ms), and behind an extension's proxy (ByeDPI's) the next way is going straight: on the networks such a
 * proxy is for, straight connects at once, into the block, and wins the race against the proxy's slower, working way.
 * The player opens a new connection at every seek, so seeking failed on what played. One at a time, as CloudStream's
 * OkHttp 4 goes, the proxy is given its turn first, and straight stays what it was: the way out when the proxy fails.
 * [SeekRoutesTest] holds it so.
 */
fun okhttp3.OkHttpClient.Builder.oneWayAtATime(): okhttp3.OkHttpClient.Builder = fastFallback(false)

/**
 * [found] with its IPv4 addresses first, each kind in the order it came: as Secure DNS's own answers come (SecureDns), where
 * the system's put IPv6 first on a network that has it. NetMirror's Disney+ Hotstar played on a phone in India with any Secure
 * DNS and not with the phone's own (AdGuard as Android's Private DNS, so not its filter): over IPv6 its second server answered
 * the playlist with "File Has been Removed.". IPv6 stays: where IPv4 can't be reached it fails at once and the next is tried.
 */
fun fourFirst(found: List<java.net.InetAddress>): List<java.net.InetAddress> = found.sortedBy { it !is java.net.Inet4Address }
