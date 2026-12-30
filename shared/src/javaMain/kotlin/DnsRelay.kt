package com.streamlah

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket

/**
 * A proxy on this device alone, for what looks names up itself (mpv and the browser on a computer, Android's web view) while
 * secure DNS is on and no proxy is set: it reaches each site by the names secure DNS finds ([DesktopDns] through Java on a
 * computer, [lookup] where Java doesn't ask it). Where the proxy set is a SOCKS one, which mpv doesn't speak, it is what they
 * are told of, and it goes on through that one, which finds the names: never straight, even where that fails. https goes through it untouched (CONNECT), as through any proxy.
 */
object DnsRelay {
    @Volatile private var server: ServerSocket? = null
    /** How names are looked up, where Java's own way isn't secure DNS (Android's [SecureDns]). */
    @Volatile var lookup: ((String) -> List<InetAddress>)? = null

    /** Where it listens, started the first time: 127.0.0.1 as it is told, where Android's loopback is ::1. */
    @Synchronized fun start(): ProxyAt {
        server?.takeUnless { it.isClosed }?.let { return ProxyAt("127.0.0.1", it.localPort) }
        val s = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        server = s
        Thread({ while (!s.isClosed) { val c = runCatching { s.accept() }.getOrNull() ?: break; Thread({ serve(c) }, "dns-relay").apply { isDaemon = true }.start() } }, "dns-relay").apply { isDaemon = true }.start()
        return ProxyAt("127.0.0.1", s.localPort)
    }

    private fun serve(c: Socket) = c.use {
        val input = c.getInputStream(); val output = c.getOutputStream()
        val head = readHead(input) ?: return
        val lines = head.decodeToString().split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size < 3) return
        val (method, target, version) = parts
        if (method.equals("CONNECT", true)) {
            val (host, port) = hostPort(target, 443) ?: return refuse(output)
            val far = reach(host, port) ?: return refuse(output)
            far.use { output.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray()); output.flush(); join(c, it) }
            return
        }
        // http://host[:port]/path: asked of the site as its own, one request to a connection.
        val m = Regex("^http://([^/?#]+)(.*)$", RegexOption.IGNORE_CASE).find(target) ?: return refuse(output)
        val (host, port) = hostPort(m.groupValues[1], 80) ?: return refuse(output)
        val far = reach(host, port) ?: return refuse(output)
        far.use {
            val kept = lines.drop(1).filter { l -> l.isNotEmpty() && listOf("proxy-connection:", "proxy-authorization:", "connection:", "keep-alive:").none { l.lowercase().startsWith(it) } }
            val ask = (listOf("$method ${m.groupValues[2].ifEmpty { "/" }} $version") + kept + "Connection: close").joinToString("\r\n") + "\r\n\r\n"
            it.getOutputStream().write(ask.toByteArray()); it.getOutputStream().flush()
            join(c, it)
        }
    }

    private fun refuse(o: OutputStream) = runCatching { o.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); o.flush() }.let { }

    private fun reach(host: String, port: Int): Socket? {
        Proxying.now?.takeIf { it.socks && !nearby(host) }?.let { p ->
            val s = Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress(p.host, p.port)))
            return runCatching { s.apply { connect(InetSocketAddress.createUnresolved(host, port), 15_000); tcpNoDelay = true } }.onFailure { runCatching { s.close() } }.getOrNull()
        }
        val found = lookup?.let { l -> runCatching { l(host) }.getOrNull() ?: return null }
        val to = found?.map { InetSocketAddress(it, port) } ?: listOf(InetSocketAddress(host, port))
        for (a in to) runCatching { return Socket().apply { connect(a, 15_000); tcpNoDelay = true } }
        return null
    }

    private fun hostPort(s: String, default: Int): Pair<String, Int>? {
        val m = Regex("^(\\[[0-9a-fA-F:.]+]|[^:\\[\\]]+)(?::(\\d{1,5}))?$").find(s) ?: return null
        val port = m.groupValues[2].ifEmpty { "$default" }.toInt().takeIf { it in 1..65535 } ?: return null
        return m.groupValues[1].removePrefix("[").removeSuffix("]") to port
    }

    /** The request's head, up to its blank line, read a byte at a time so nothing after it is taken. */
    private fun readHead(i: InputStream): ByteArray? {
        val b = ByteArrayOutputStream()
        while (b.size() < 65_536) {
            val x = i.read(); if (x < 0) return null
            b.write(x)
            if (x == '\n'.code) { val a = b.toByteArray(); if (a.size >= 4 && a[a.size - 2] == '\r'.code.toByte() && a[a.size - 3] == '\n'.code.toByte()) return a.copyOf(a.size - 4) }
        }
        return null
    }

    /** Both ways at once, until either side ends. */
    private fun join(a: Socket, b: Socket) {
        val back = Thread({ runCatching { b.getInputStream().copyTo(a.getOutputStream(), 65_536) }; runCatching { a.shutdownOutput() } }, "dns-relay").apply { isDaemon = true; start() }
        runCatching { a.getInputStream().copyTo(b.getOutputStream(), 65_536) }; runCatching { b.shutdownOutput() }
        // A side half closed and left so: the sockets are closed after a while, which ends it.
        back.join(30_000)
    }
}
