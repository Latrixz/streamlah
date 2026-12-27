package dev.akash.cs3engine

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * An extension's proxy chooser (ByeDPI's) hears of a failure through its proxy only when the proxy itself is gone: a site
 * that failed through a working one doesn't make it send every request straight for a while.
 */
class WayOutTest {
    private class Its : ProxySelector() {
        val failed = mutableListOf<SocketAddress?>()
        override fun select(uri: URI?) = listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 1)), Proxy.NO_PROXY)
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) { failed += sa }
    }
    private val site = URI("https://films.example/")

    @Test fun aSiteFailingThroughAWorkingProxyIsKeptFromIt() {
        val its = Its(); val guarded = WayOut(its)
        ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress()).use { proxy ->
            guarded.connectFailed(site, InetSocketAddress("127.0.0.1", proxy.localPort), IOException("SOCKS: Host unreachable"))
        }
        assertEquals(emptyList(), its.failed)
    }

    @Test fun aProxyThatIsGoneIsToldOf() {
        val its = Its(); val guarded = WayOut(its)
        val port = ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        val gone = InetSocketAddress("127.0.0.1", port)
        guarded.connectFailed(site, gone, IOException("Connection refused"))
        assertEquals(listOf<SocketAddress?>(gone), its.failed)
    }

    @Test fun anotherDevicesProxyIsNeverAsked() {
        val its = Its(); val guarded = WayOut(its)
        val far = InetSocketAddress.createUnresolved("proxy.example", 1080)
        guarded.connectFailed(site, far, IOException())
        assertEquals(listOf<SocketAddress?>(far), its.failed)
    }

    /** A plain socket (the proxy's own to a site, OkHttp's going straight) isn't sent through the proxy: it went round in it for ever on computers. */
    @Test fun socketsGoStraight() {
        assertEquals(listOf(Proxy.NO_PROXY), WayOut(Its()).select(URI("socket://104.21.36.217:443")))
        val before = ProxySelector.getDefault()
        ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress()).use { site ->
            ProxySelector.setDefault(WayOut(Its()))
            try { java.net.Socket().use { it.connect(InetSocketAddress("127.0.0.1", site.localPort), 2000) } } finally { ProxySelector.setDefault(before) }
        }
    }

    @Test fun itChoosesAsBefore() {
        val its = Its(); val guarded = WayOut(its)
        assertEquals(its.select(site), guarded.select(site))
        assertSame(its, WayOut.of(guarded)); assertSame(its, WayOut.of(its))
    }
}
