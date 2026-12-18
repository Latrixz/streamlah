package com.streamlah

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlin.test.*

/** Secure DNS on a computer: Java asks it for every name, the engine follows the app's file, and the player's relay goes by it. */
class DesktopDnsTest {
    private fun answer(vararg to: Pair<String, String>) {
        DesktopDns.asker = { host, type -> DnsAnswer(if (type == 1) listOfNotNull(to.toMap()[host]?.let { InetAddress.getByName(it).address }) else emptyList(), 60) }
    }
    @AfterTest fun off() { DesktopDns.unfollow(); DesktopDns.use(Resolver.Off, ""); DesktopDns.asker = null }

    @Test fun javaAsksIt() {
        answer("one.streamlah.test" to "10.1.2.3")
        assertTrue(DesktopDns.use(Resolver.Cloudflare, "")); assertFalse(DesktopDns.use(Resolver.Cloudflare, ""))
        assertTrue(DesktopDns.on)
        assertEquals(listOf("10.1.2.3"), InetAddress.getAllByName("one.streamlah.test").map { it.hostAddress })
        // Unknown to it: not known at all, rather than the network's answer.
        assertFails { InetAddress.getAllByName("none.streamlah.test") }
        // This device and its network, and addresses, are as they were.
        assertTrue(InetAddress.getByName("localhost").isLoopbackAddress)
        assertEquals("192.168.1.9", InetAddress.getByName("192.168.1.9").hostAddress)
        DesktopDns.use(Resolver.Off, "")
        assertFalse(DesktopDns.on)
        assertFalse(DesktopDns.use(Resolver.Custom, "http://not.https/dns-query"))
    }

    @Test fun engineFollows() {
        val f = File.createTempFile("dns", ".txt").apply { deleteOnExit() }
        DesktopDns.use(Resolver.Google, "")
        DesktopDns.write(f, Resolver.Google)
        assertEquals(listOf("https://dns.google/dns-query", "8.8.8.8", "8.8.4.4"), f.readLines())
        DesktopDns.use(Resolver.Off, "")
        DesktopDns.write(f, Resolver.Off)
        assertEquals("", f.readText())
        f.writeText("https://dns.google/dns-query\n8.8.8.8")
        DesktopDns.follow(f)
        assertTrue(DesktopDns.on)
        f.writeText(""); f.setLastModified(f.lastModified() + 5000)
        DesktopDns.follow(f)
        assertFalse(DesktopDns.on)
    }

    @Test fun relay() {
        val site = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/hello") { x -> val b = "hello ${x.requestURI}".toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }
            start()
        }
        try {
            answer("site.streamlah.test" to "127.0.0.1")
            DesktopDns.use(Resolver.Cloudflare, "")
            val at = DnsRelay.start()
            assertEquals(at, DnsRelay.start())
            val port = site.address.port
            // As mpv asks for http: the whole address, the name found by secure DNS.
            val c = OkHttpClient.Builder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(at.host, at.port))).build()
            c.newCall(Request.Builder().url("http://site.streamlah.test:$port/hello?x=1").build()).execute().use { assertEquals(200, it.code); assertEquals("hello /hello?x=1", it.body.string()) }
            // And for https: a tunnel.
            Socket(at.host, at.port).use { s ->
                s.getOutputStream().write("CONNECT site.streamlah.test:$port HTTP/1.1\r\nHost: site.streamlah.test:$port\r\n\r\n".toByteArray())
                val r = s.getInputStream()
                val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) head.append(r.read().toChar())
                assertTrue(head.startsWith("HTTP/1.1 200"), head.toString())
                s.getOutputStream().write("GET /hello HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".toByteArray())
                assertTrue(r.readBytes().decodeToString().endsWith("hello /hello"))
            }
            // A name it doesn't know: refused.
            Socket(at.host, at.port).use { s ->
                s.getOutputStream().write("CONNECT gone.streamlah.test:443 HTTP/1.1\r\n\r\n".toByteArray())
                assertTrue(s.getInputStream().readBytes().decodeToString().startsWith("HTTP/1.1 502"))
            }
        } finally { site.stop(0) }
    }

    /** Android's: the relay asks the lookup it is given (its secure DNS), where the system's DNS doesn't know the name (a network blocking a sign-in page by it). */
    @Test fun relayByLookup() {
        val site = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
            createContext("/") { x -> val b = "page".toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }
            start()
        }
        try {
            DnsRelay.lookup = { host -> if (host == "blocked.streamlah.test") listOf(InetAddress.getByName("127.0.0.1")) else throw java.net.UnknownHostException(host) }
            val at = DnsRelay.start()
            // Where it is said to be: as a web view is told.
            assertEquals("127.0.0.1", at.host)
            Socket(at.host, at.port).use { s ->
                s.getOutputStream().write("CONNECT blocked.streamlah.test:${site.address.port} HTTP/1.1\r\n\r\n".toByteArray())
                val r = s.getInputStream()
                val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) head.append(r.read().toChar())
                assertTrue(head.startsWith("HTTP/1.1 200"), head.toString())
                s.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".toByteArray())
                assertTrue(r.readBytes().decodeToString().endsWith("page"))
            }
            // What the lookup doesn't know: refused, not asked of the system.
            Socket(at.host, at.port).use { s ->
                s.getOutputStream().write("CONNECT localhost:${site.address.port} HTTP/1.1\r\n\r\n".toByteArray())
                assertTrue(s.getInputStream().readBytes().decodeToString().startsWith("HTTP/1.1 502"))
            }
        } finally { DnsRelay.lookup = null; site.stop(0) }
    }

    @Test fun playerGoesByIt() {
        val was = Proxying.now to Proxying.relay
        try {
            Proxying.now = null; Proxying.relay = ProxyAt("127.0.0.1", 4000)
            assertEquals(ProxyAt("127.0.0.1", 4000), Proxying.forUrl("https://example.com/a.m3u8"))
            assertNull(Proxying.forUrl("http://127.0.0.1:41234/relay/1"))
            // A proxy set is used instead.
            Proxying.now = ProxyAt("127.0.0.1", 10000)
            assertEquals(ProxyAt("127.0.0.1", 10000), Proxying.forUrl("https://example.com/a.m3u8"))
        } finally { Proxying.now = was.first; Proxying.relay = was.second }
    }
}
