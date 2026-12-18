package com.streamlah

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.*

/**
 * The player's way to a video through an extension's own proxy (ByeDPI's), on the network such a proxy is for: the name
 * resolves and a straight connection is taken, but nothing ever comes back through the block. Every seek opens a new
 * connection, and each must go the proxy's way, not race it straight into the block ([oneWayAtATime]).
 */
class SeekRoutesTest {
    /** A little video server, where the proxy's way out comes: whole (200) or from a place asked for (206, Range), as a file host answers a seek. */
    private class Origin {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val body = ByteArray(100_000) { (it % 251).toByte() }
        init { thread(isDaemon = true) { while (!server.isClosed) runCatching { val s = server.accept(); thread(isDaemon = true) { answer(s) } } } }
        private fun answer(s: Socket): Unit = s.use {
            val r = it.getInputStream().bufferedReader()
            val first = r.readLine() ?: return
            var range: String? = null
            while (true) { val l = r.readLine() ?: break; if (l.isEmpty()) break; if (l.lowercase().startsWith("range:")) range = l.substringAfter(':').trim() }
            val out = it.getOutputStream()
            val from = Regex("bytes=(\\d+)-").find(range.orEmpty())?.groupValues?.get(1)?.toInt()
            if (first.startsWith("GET") && from != null) {
                val part = body.copyOfRange(from, body.size)
                out.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-${body.size - 1}/${body.size}\r\nContent-Length: ${part.size}\r\nConnection: close\r\n\r\n").toByteArray()); out.write(part)
            } else {
                out.write(("HTTP/1.1 200 OK\r\nAccept-Ranges: bytes\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray()); out.write(body)
            }
            out.flush()
        }
    }

    /** The block itself: a straight connection reaches it and is taken, and nothing ever answers, as a DPI's dropping leaves it. */
    private class Wall {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val hits = AtomicInteger(0)
        init { thread(isDaemon = true) { while (!server.isClosed) runCatching {
            val c = server.accept(); hits.incrementAndGet()
            thread(isDaemon = true) { runCatching { c.use { it.getInputStream().read(ByteArray(4096)); Thread.sleep(8000) } } }
        } } }
    }

    /** ByeDPI's local SOCKS5 proxy, as the extension runs it: any name asked for goes to the origin. One connection can be made to fail as a restart's or a cut's would. */
    private class Socks(val originPort: Int) {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val refuseNext = AtomicBoolean(false)
        val carried = AtomicInteger(0)
        init { thread(isDaemon = true) { while (!server.isClosed) runCatching {
            val c = server.accept()
            if (refuseNext.compareAndSet(true, false)) { c.close(); return@runCatching }
            thread(isDaemon = true) { handle(c) }
        } } }
        private fun handle(c: Socket) = runCatching { c.use { client ->
            val i = client.getInputStream(); val o = client.getOutputStream()
            if (i.read() != 5) return@use
            // A real connection through ByeDPI takes a while (its desync, its secure DNS, the way to the host):
            // long enough that a racing second way would be started beside it.
            Thread.sleep(400)
            val n = i.read(); repeat(n) { i.read() }
            o.write(byteArrayOf(5, 0)); o.flush()
            val hdr = ByteArray(4); var k = 0; while (k < 4) { val b = i.read(); if (b < 0) return@use; hdr[k++] = b.toByte() }
            when (hdr[3].toInt()) { 1 -> repeat(4) { i.read() }; 3 -> { val l = i.read(); repeat(l) { i.read() } }; 4 -> repeat(16) { i.read() }; else -> return@use }
            i.read(); i.read() // the port asked for; everything goes to the origin
            // Its own way out is straight, as ByeDPI's channels are: never back through the chooser, or it would meet itself.
            Socket(java.net.Proxy.NO_PROXY).use { remote ->
                remote.connect(InetSocketAddress("127.0.0.1", originPort), 2000)
                o.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); o.flush()
                carried.incrementAndGet()
                val t = thread(isDaemon = true) { runCatching { remote.getInputStream().copyTo(o) } }
                runCatching { i.copyTo(remote.getOutputStream()) }
                t.join(5000)
            }
        } }
        val at get() = InetSocketAddress("127.0.0.1", server.localPort)
    }

    /** The extension's chooser, as ByeDPI's is: its proxy first and straight as the way out behind it; a failure of the proxy itself rests it for 15 s. */
    private class TheirSelector(val proxy: InetSocketAddress) : java.net.ProxySelector() {
        @Volatile var cooldownUntil = 0L
        override fun select(uri: URI?): List<java.net.Proxy> =
            if (System.currentTimeMillis() < cooldownUntil) listOf(java.net.Proxy.NO_PROXY)
            else listOf(java.net.Proxy(java.net.Proxy.Type.SOCKS, proxy), java.net.Proxy.NO_PROXY)
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            val at = sa as? InetSocketAddress ?: return
            if (at.port == proxy.port && at.hostString == "127.0.0.1") cooldownUntil = System.currentTimeMillis() + 15_000
        }
    }

    /** The engine's guard ([WayOut] there): a failure reaches the extension's chooser only when its proxy no longer takes a connection. */
    private class Guarded(val inner: java.net.ProxySelector) : java.net.ProxySelector() {
        override fun select(uri: URI?): List<java.net.Proxy> = inner.select(uri)
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            val at = sa as? InetSocketAddress
            if (at != null && runCatching { Socket(java.net.Proxy.NO_PROXY).use { it.connect(InetSocketAddress(at.hostString, at.port), 300) }; true }.getOrDefault(false)) return
            inner.connectFailed(uri, sa, ioe)
        }
    }

    @Test fun everyConnectionOfASeekGoesTheProxysWay() {
        val origin = Origin(); val wall = Wall(); val socks = Socks(origin.server.localPort)
        val theirs = TheirSelector(socks.at)
        Proxies.install()
        val was = Proxying.now; val before = java.net.ProxySelector.getDefault()
        try {
            Proxying.now = null
            // The blocked name resolves (to the block), and at once (the secure DNS answered here), as on such networks it does.
            DesktopDns.use(Resolver.Cloudflare, "")
            DesktopDns.asker = { host, type -> if (host == "blocked.invalid") DnsAnswer(if (type == 1) listOf(byteArrayOf(127, 0, 0, 1)) else emptyList(), 60) else null }
            // On Android a plain socket goes straight; Java's here would ask the chooser again, and nothing would ever
            // go straight at all. The straight way must truly be straight, as it is on the phones this bug was on.
            val straight = object : javax.net.SocketFactory() {
                override fun createSocket() = Socket(java.net.Proxy.NO_PROXY)
                override fun createSocket(host: String?, port: Int) = throw UnsupportedOperationException()
                override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int) = throw UnsupportedOperationException()
                override fun createSocket(host: InetAddress?, port: Int) = throw UnsupportedOperationException()
                override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int) = throw UnsupportedOperationException()
            }
            // The client as the app's are made ([oneWayAtATime]): before the extension came, keeping [Proxies], which asks the extension's chooser.
            val client = OkHttpClient.Builder().oneWayAtATime().socketFactory(straight).readTimeout(1500, TimeUnit.MILLISECONDS).callTimeout(20, TimeUnit.SECONDS).build()
            java.net.ProxySelector.setDefault(Guarded(theirs))
            val url = "http://blocked.invalid:${wall.server.localPort}/video.mp4"

            // Opened: the whole file comes through the proxy, nothing going straight into the block.
            client.newCall(Request.Builder().url(url).build()).execute().use { assertEquals(200, it.code); assertEquals(100_000, it.body.bytes().size) }
            assertEquals(1, socks.carried.get(), "the opening carried")
            assertEquals(0, wall.hits.get(), "the opening went straight into the block")

            // One connection cut as it was made (the proxy restarting, a seek cutting it): that request may fail, or go straight and meet the block.
            socks.refuseNext.set(true)
            runCatching { client.newCall(Request.Builder().url(url).header("Range", "bytes=50000-").build()).execute().use { it.code to it.body.bytes().size } }
            val walled = wall.hits.get()

            // The seek after it: asked from mid-file, as the player seeks. Through the proxy, not into the block, and not rested straight for 15 s.
            val seek = runCatching { client.newCall(Request.Builder().url(url).header("Range", "bytes=60000-").build()).execute().use { it.code to it.body.bytes().size } }
            assertEquals(206 to 40_000, seek.getOrNull(), "a seek after one cut connection: ${seek.exceptionOrNull()}")

            // And the next, with nothing in the way.
            val next = runCatching { client.newCall(Request.Builder().url(url).header("Range", "bytes=70000-").build()).execute().use { it.code to it.body.bytes().size } }
            assertEquals(206 to 30_000, next.getOrNull(), "the next seek: ${next.exceptionOrNull()}")
            assertEquals(walled, wall.hits.get(), "a seek went straight into the block")
        } finally {
            DesktopDns.asker = null; DesktopDns.use(Resolver.Off, "")
            java.net.ProxySelector.setDefault(before); Proxying.now = was
            origin.server.close(); wall.server.close(); socks.server.close()
        }
    }
}
