package com.streamlah

import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * One window on Windows and Linux: a second start hands the first its link and goes. Only whoever can read the app's own folder can.
 * One started while the first is closing ([closing]: it saves and says goodbye to sync, some seconds) waits for it to be gone and
 * opens: it was told the app was open already, and nothing came up (jeckson, Discord: it won't open).
 */
class OneWindow(private val dir: File) {
    private val said = java.util.UUID.randomUUID().toString()
    @Volatile private var going = false
    /** This one is on its way out. */
    fun closing() { going = true }
    private fun ask(link: String): String? = runCatching {
        val (port, word) = File(dir, "open").readText().split(" ")
        Socket().use { k ->
            k.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port.toInt()), 700); k.soTimeout = 1500
            k.getOutputStream().write("$word $link\n".toByteArray()); k.getOutputStream().flush()
            k.getInputStream().bufferedReader().readLine()
        }
    }.getOrNull()
    /** Whether one that is open took [link]; false: this one is to open, after one closing is gone, or [most] ms. */
    fun hand(link: String, most: Long = 12_000): Boolean {
        val until = System.currentTimeMillis() + most
        while (true) when (ask(link)) {
            "ok" -> return true
            "closing" -> if (System.currentTimeMillis() > until) return false else Thread.sleep(150)
            else -> return false
        }
    }
    fun listen(onLink: (String) -> Unit) = runCatching {
        val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        dir.mkdirs(); File(dir, "open").writeText("${server.localPort} $said")
        kotlin.concurrent.thread(isDaemon = true) {
            while (true) runCatching { server.accept().use { k ->
                k.soTimeout = 1500
                val line = k.getInputStream().bufferedReader().readLine().orEmpty().take(4096)
                if (line.substringBefore(' ') == said) {
                    val go = going
                    k.getOutputStream().write((if (go) "closing\n" else "ok\n").toByteArray()); k.getOutputStream().flush()
                    if (!go) onLink(line.substringAfter(' ', ""))
                }
            } }
        }
    }
}
