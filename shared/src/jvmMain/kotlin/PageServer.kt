package com.streamlah

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * An extension's own page (a game it unpacked into its files) served on this computer, as Android's web view reads
 * it from its file: a page from a file the system's browsers here won't load, nor give its scripts. Each folder under
 * its own name; an HTML page gets the extension's JavaScript interfaces ([PageBridge]), whose calls come back to
 * [Served.call] at `__sl` below it.
 */
internal object PageServer {
    private class Served(val folder: File, @Volatile var bridge: String, @Volatile var call: suspend (String) -> String)
    private val served = ConcurrentHashMap<String, Served>()
    private var server: HttpServer? = null

    /** The address [folder] is served at, ending in "/", for [name]. */
    @Synchronized fun serve(name: String, folder: File, bridge: String, call: suspend (String) -> String): String? {
        val s = server ?: start() ?: return null
        val key = name.filter { it.isLetterOrDigit() }.ifEmpty { return null }
        served[key] = Served(folder.canonicalFile, bridge, call)
        return "http://127.0.0.1:${s.address.port}/$key/"
    }

    private fun start(): HttpServer? {
        val loop = InetAddress.getLoopbackAddress()
        // The same port each run where it is free: a page's own storage is kept by its address.
        val s = runCatching { HttpServer.create(InetSocketAddress(loop, PORT), 0) }.getOrNull()
            ?: runCatching { HttpServer.create(InetSocketAddress(loop, 0), 0) }.getOrNull() ?: return null
        s.executor = Executors.newCachedThreadPool { r -> Thread(r, "page-server").apply { isDaemon = true } }
        s.createContext("/") { x -> runCatching { handle(x) }; x.close() }
        s.start()
        server = s
        return s
    }

    private fun handle(x: HttpExchange) {
        val path = x.requestURI.rawPath.removePrefix("/")
        val key = path.substringBefore('/')
        val s = served[key] ?: return x.sendResponseHeaders(404, -1)
        val rest = URLDecoder.decode(path.substringAfter('/', "").replace("+", "%2B"), Charsets.UTF_8).ifEmpty { "index.html" }
        x.responseHeaders.add("Cache-Control", "no-store")
        if (rest == "__sl") {
            if (x.requestMethod != "POST") return x.sendResponseHeaders(405, -1)
            val body = x.requestBody.readBytes().toString(Charsets.UTF_8)
            val answer = runBlocking { s.call(body) }.toByteArray(Charsets.UTF_8)
            x.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            x.sendResponseHeaders(200, answer.size.toLong()); x.responseBody.write(answer); return
        }
        val file = File(s.folder, rest).canonicalFile
        if (!file.path.startsWith(s.folder.path + File.separator) || !file.isFile) return x.sendResponseHeaders(404, -1)
        val type = pageType(file.name)
        var bytes = file.readBytes()
        if (type.startsWith("text/html")) bytes = withBridge(bytes.toString(Charsets.UTF_8), s.bridge, "/$key/__sl").toByteArray(Charsets.UTF_8)
        x.responseHeaders.add("Content-Type", type)
        if (x.requestMethod == "HEAD") return x.sendResponseHeaders(200, -1)
        x.sendResponseHeaders(200, bytes.size.toLong()); x.responseBody.write(bytes)
    }

    private const val PORT = 47231
}
