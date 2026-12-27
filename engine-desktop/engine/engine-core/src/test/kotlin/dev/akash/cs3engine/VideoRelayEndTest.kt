package dev.akash.cs3engine

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** A piece whose server doesn't say how long it is (Cloudflare's, Kisskh's donghua): the relay says where it ends, and doesn't where it broke off. */
class VideoRelayEndTest {
    private object NoPlugins : PluginLoader {
        override fun prepare(file: File) = PreparedPlugin(SyncIdsTest::class.java.classLoader)
    }

    private val piece = Random(5).nextBytes(200_001)
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))

    init {
        thread(isDaemon = true) {
            while (true) {
                val k = runCatching { server.accept() }.getOrNull() ?: break
                k.use {
                    val from = it.getInputStream().bufferedReader(); val path = from.readLine().orEmpty()
                    while (!from.readLine().isNullOrEmpty()) Unit
                    val out = it.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n${piece.size.toString(16)}\r\n".toByteArray())
                    if ("broken" in path) out.write(piece, 0, 90_000) else { out.write(piece); out.write("\r\n0\r\n\r\n".toByteArray()) }
                    out.flush()
                }
            }
        }
    }

    @AfterTest
    fun stop() = server.close()

    private fun ask(name: String): HttpURLConnection {
        val engine = Engine(NoPlugins, { Context() }, "test")
        val url = "http://127.0.0.1:${server.localPort}/$name"
        return URI(VideoRelay.address(engine, url, url, emptyMap(), always = true)!!).toURL().openConnection() as HttpURLConnection
    }

    @Test
    fun `the end of a piece of no known length is said`() {
        val c = ask("piece.png")
        assertEquals(200, c.responseCode)
        assertEquals("chunked", c.getHeaderField("Transfer-Encoding"))
        assertContentEquals(piece, c.inputStream.readBytes())
    }

    @Test
    fun `a piece that broke off isn't taken for whole`() {
        assertFailsWith<IOException> { ask("broken.png").inputStream.readBytes() }
    }
}
