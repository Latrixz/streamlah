package dev.akash.cs3engine

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI

/**
 * StreamLah: an extension's proxy chooser that is the way out of every request (ByeDPI's local proxy, against blocking), kept
 * as it is but for one thing. A connection through its proxy that fails is passed on only when the proxy itself is gone: ByeDPI
 * takes any failure for its proxy's, sends everything straight for 15 s and starts it again. The app sends far more than
 * CloudStream does through it (every source's home, pictures, the player), so one site that failed through a proxy that was
 * working sent the next title's page straight to a blocked site ("Failed to connect to 4khdhub.one/[2606:…]:443"), as a user
 * on Discord found: some titles opened, others not. A site failing through it is still tried straight at once, as it chooses.
 */
class WayOut(val inner: ProxySelector) : ProxySelector() {
    /**
     * A plain socket goes straight, as on Android, whose sockets never ask. A computer's Java asks the process's chooser for each
     * one too ("socket://host:port"), and such an extension answers with its proxy for that as for a page: the proxy's own way to
     * a site led back into itself, hundreds deep, and so did going straight, so every request failed ("SOCKS: Connection
     * refused": Rebecca and Neko Daioh, Discord, on Windows). Requests (http, https) ask before they have a socket, and go its way.
     */
    override fun select(uri: URI?): List<Proxy> = if (uri?.scheme.equals("socket", true)) listOf(Proxy.NO_PROXY) else inner.select(uri)

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        if (answers(sa)) return
        inner.connectFailed(uri, sa, ioe)
    }

    companion object {
        /** What an extension put in place, whether guarded or not. */
        fun of(p: ProxySelector?): ProxySelector? = (p as? WayOut)?.inner ?: p

        /** A proxy on this device that takes a connection now: what failed was the site, not it. Another device's is never asked. */
        fun answers(sa: SocketAddress?): Boolean {
            val at = sa as? InetSocketAddress ?: return false
            val host = at.hostString ?: return false
            val here = host == "localhost" || host == "::1" || host == "0:0:0:0:0:0:0:1" || host.startsWith("127.") || at.address?.isLoopbackAddress == true
            if (!here || at.port <= 0) return false
            return try { Socket().use { it.connect(InetSocketAddress(host, at.port), 300) }; true } catch (_: IOException) { false }
        }
    }
}
