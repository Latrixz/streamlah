package dev.akash.cs3engine.stubs

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeptServerSocketTest {
    private val here = InetAddress.getByName("127.0.0.1")
    private val said = LinkedBlockingQueue<String>()

    /** As Eclipsia's: its loop ends at the first accept that fails. */
    private fun serve(server: ServerSocket) = thread(isDaemon = true) {
        while (!server.isClosed) try { server.accept().use { it.getOutputStream().write('a'.code) } } catch (e: Exception) { said += "ended"; return@thread }
    }
    private fun ask(port: Int): Int = Socket(here, port).use { it.soTimeout = 5_000; it.getInputStream().read() }

    @Test
    fun `a server the system took away answers again at the same address`() {
        val server = KeptServerSocket(0, 16, here); val port = server.localPort; val loop = serve(server)
        repeat(3) {
            assertEquals('a'.code, ask(port))
            server.takenAway()
            val until = System.nanoTime() + 5_000_000_000
            while (runCatching { ask(port) }.getOrNull() != 'a'.code) { check(System.nanoTime() < until) { "not open again" }; Thread.sleep(20) }
            assertFalse(server.isClosed); assertEquals(port, server.localPort)
        }
        assertNull(said.poll())
        server.close()
        assertEquals("ended", said.poll(5, TimeUnit.SECONDS)); loop.join(5_000); assertTrue(server.isClosed)
        assertFailsWith<SocketException> { ask(port) }
        assertFailsWith<SocketException> { server.accept() }
    }

    @Test
    fun `it is otherwise as any other`() {
        KeptServerSocket().use { s ->
            assertFalse(s.isBound); assertFailsWith<SocketException> { s.accept() }
            s.bind(java.net.InetSocketAddress(here, 0)); assertTrue(s.isBound); assertEquals(here, s.inetAddress)
            s.soTimeout = 50; assertFailsWith<SocketTimeoutException> { s.accept() }
        }
    }
}
