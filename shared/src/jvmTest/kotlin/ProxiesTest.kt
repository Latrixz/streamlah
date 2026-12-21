package com.streamlah

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.*

class ProxiesTest {
    /** A proxy on this computer that answers every request itself, and tells what was asked of it. */
    private class Proxy {
        val server = ServerSocket(0)
        val asked = LinkedBlockingQueue<String>()
        init { thread(isDaemon = true) { while (!server.isClosed) runCatching { server.accept().use { s ->
            val line = s.getInputStream().bufferedReader().readLine().orEmpty(); asked.put(line)
            s.getOutputStream().write(if (line.startsWith("CONNECT")) "HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray() else "HTTP/1.1 200 OK\r\nContent-Length: 9\r\nConnection: close\r\n\r\nvia proxy".toByteArray())
        } } } }
        val at get() = ProxyAt("127.0.0.1", server.localPort)
    }

    @Test fun everyRequestGoesThroughIt() {
        val p = Proxy(); val was = Proxying.now
        try {
            Proxies.install()
            Proxying.now = p.at
            // Made after it was installed, as the app's clients are: with nothing of the proxy of its own.
            val c = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
            c.newCall(Request.Builder().url("http://films.example/list").build()).execute().use { assertEquals("via proxy", it.body.string()) }
            assertEquals("GET http://films.example/list HTTP/1.1", p.asked.poll(2, TimeUnit.SECONDS))
            // https is a tunnel the proxy is asked for; the name goes to it unresolved.
            runCatching { c.newCall(Request.Builder().url("https://films.example/list").build()).execute().close() }
            assertEquals("CONNECT films.example:443 HTTP/1.1", p.asked.poll(2, TimeUnit.SECONDS))
            Thread.sleep(200); p.asked.clear()
            // Its own computer goes straight: this one answers, the proxy hears nothing.
            val here = ServerSocket(0)
            thread(isDaemon = true) { here.accept().use { s -> s.getInputStream().bufferedReader().readLine(); s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 8\r\nConnection: close\r\n\r\nstraight".toByteArray()) } }
            c.newCall(Request.Builder().url("http://127.0.0.1:${here.localPort}/").build()).execute().use { assertEquals("straight", it.body.string()) }
            assertNull(p.asked.poll(300, TimeUnit.MILLISECONDS))
            // Turned off: as before.
            Proxying.now = null
            assertEquals(listOf(java.net.Proxy.NO_PROXY), java.net.ProxySelector.getDefault().select(java.net.URI("https://films.example/")))
        } finally { Proxying.now = was; p.server.close() }
    }

    /** ByeDPI's way: an extension makes its own the process's, and clients made before (Android's player) go its way too. */
    @Test fun anExtensionsOwnIsAskedToo() {
        val p = Proxy(); val was = Proxying.now
        Proxies.install()
        val before = java.net.ProxySelector.getDefault()
        try {
            Proxying.now = null
            val c = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
            val failed = LinkedBlockingQueue<String>()
            java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
                override fun select(uri: java.net.URI?) = listOf(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", p.server.localPort)))
                override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) { failed.put(uri.toString()) }
            })
            c.newCall(Request.Builder().url("http://films.example/list").build()).execute().use { assertEquals("via proxy", it.body.string()) }
            assertEquals("GET http://films.example/list HTTP/1.1", p.asked.poll(2, TimeUnit.SECONDS))
            // Told when its proxy fails, as it would be had the client been made after it (ByeDPI then rests its proxy).
            Proxies.connectFailed(java.net.URI("https://films.example/"), null, java.io.IOException("refused"))
            assertEquals("https://films.example/", failed.poll(1, TimeUnit.SECONDS))
            // The person's own proxy still comes first.
            Proxying.now = ProxyAt("127.0.0.1", 10000)
            assertEquals("127.0.0.1:10000", (Proxies.select(java.net.URI("https://films.example/")).single().address() as java.net.InetSocketAddress).let { "${it.hostString}:${it.port}" })
            // One that throws (an extension taken away) leaves the way straight.
            Proxying.now = null
            java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
                override fun select(uri: java.net.URI?): List<java.net.Proxy> = throw NoClassDefFoundError("gone")
                override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) {}
            })
            assertEquals(listOf(java.net.Proxy.NO_PROXY), Proxies.select(java.net.URI("https://films.example/")))
            // One that asks the app's again isn't asked round and round.
            java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
                override fun select(uri: java.net.URI?) = Proxies.select(uri)
                override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) {}
            })
            assertEquals(listOf(java.net.Proxy.NO_PROXY), Proxies.select(java.net.URI("https://films.example/")))
        } finally { java.net.ProxySelector.setDefault(before); Proxying.now = was; p.server.close() }
    }

    /** Web pages go where an extension sends the app's requests (ByeDPI's SOCKS proxy on this device), as a web view's rule; not where the person set a proxy, nor to one elsewhere, nor with none. */
    @Test fun webPagesFollowAnExtensionsProxy() {
        val was = Proxying.now
        Proxies.install()
        val before = java.net.ProxySelector.getDefault()
        fun extension(type: java.net.Proxy.Type, host: String) = object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI?) = listOf(java.net.Proxy(type, java.net.InetSocketAddress.createUnresolved(host, 1080)), java.net.Proxy.NO_PROXY)
            override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) {}
        }
        try {
            Proxying.now = null
            assertNull(Proxies.extensionRule())
            java.net.ProxySelector.setDefault(extension(java.net.Proxy.Type.SOCKS, "127.0.0.1"))
            assertEquals("socks://127.0.0.1:1080", Proxies.extensionRule())
            java.net.ProxySelector.setDefault(extension(java.net.Proxy.Type.HTTP, "localhost"))
            assertEquals("http://localhost:1080", Proxies.extensionRule())
            java.net.ProxySelector.setDefault(extension(java.net.Proxy.Type.SOCKS, "203.0.113.9"))
            assertNull(Proxies.extensionRule())
            java.net.ProxySelector.setDefault(extension(java.net.Proxy.Type.SOCKS, "127.0.0.1"))
            Proxying.now = ProxyAt("127.0.0.1", 10000)
            assertNull(Proxies.extensionRule())
        } finally { java.net.ProxySelector.setDefault(before); Proxying.now = was }
    }

    @Test fun theEngineFollowsTheApp() {
        val was = Proxying.now
        val f = File.createTempFile("proxy", ".txt").apply { deleteOnExit() }
        try {
            Proxies.write(f, ProxyAt("127.0.0.1", 10000))
            Proxies.follow(f)
            assertEquals(ProxyAt("127.0.0.1", 10000), Proxying.now)
            val selected = java.net.ProxySelector.getDefault().select(java.net.URI("https://films.example/")).single()
            assertEquals("127.0.0.1:10000", (selected.address() as java.net.InetSocketAddress).let { "${it.hostString}:${it.port}" })
            // Changed in the app: read again within a second or so.
            Proxies.write(f, null); f.setLastModified(System.currentTimeMillis() + 5000)
            Thread.sleep(1100)
            assertEquals(listOf(java.net.Proxy.NO_PROXY), java.net.ProxySelector.getDefault().select(java.net.URI("https://films.example/")))
            assertNull(Proxying.now)
        } finally { Proxies.unfollow(); Proxying.now = was }
    }

    /** The system's answers, IPv6 first as a phone on an IPv6 network has them: IPv4 goes first, each kind in its order, none dropped. */
    @Test fun fourFirstKeepsSix() {
        val a = { s: String -> java.net.InetAddress.getByName(s) }
        val found = listOf(a("2606:4700:20::681a:96e"), a("104.26.9.110"), a("2606:4700:20::ac43:456d"), a("172.67.69.109"))
        assertEquals(listOf(found[1], found[3], found[0], found[2]), fourFirst(found))
        // Only IPv6 (a network without IPv4, or a server without it): as it was.
        assertEquals(listOf(found[0], found[2]), fourFirst(listOf(found[0], found[2])))
    }
}
