package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test

/** LIVE=1 (PAGES=n): Kisskh's most watched, each as its source names it, and whether its title page would find its logo. */
class KisskhLogosLive {
    private val http = HttpClient.newHttpClient()
    private fun get(u: String) = http.send(HttpRequest.newBuilder(URI(u)).header("User-Agent", "Mozilla/5.0").build(), HttpResponse.BodyHandlers.ofString()).body()
    @Test fun logos() = runBlocking<Unit> {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default)
        val d = DesktopPlatform(File("/tmp/kl"), File("/tmp/none"), scope)
        val on = object : Platform by d { override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {} }
        val s = Store(on, scope); s.start().join()
        val pages = System.getenv("PAGES")?.toInt() ?: 2
        val list = (1..pages).flatMap { p -> Json.parseToJsonElement(get("https://kisskh.co/api/DramaList/List?page=$p&type=0&sub=0&country=0&status=0&order=1&pageSize=60")).jsonObject["data"]!!.jsonArray.map { it.jsonObject } }
        var found = 0; var none = 0
        val out = StringBuilder()
        coroutineScope {
            val gate = kotlinx.coroutines.sync.Semaphore(2)
            list.map { r -> async(Dispatchers.IO) { gate.acquire(); try {
                val id = r["id"]!!.jsonPrimitive.content; val name = r["title"]!!.jsonPrimitive.content
                var det: JsonObject? = null
                for (n in 1..4) { det = runCatching { Json.parseToJsonElement(get("https://kisskh.co/api/DramaList/Drama/$id?isq=false")).jsonObject }.getOrNull(); if (det != null) break; delay(1500L * n) }
                val year = det?.get("releaseDate")?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
                val film = det?.get("type")?.jsonPrimitive?.contentOrNull == "Movie"
                val t = Title(name, "https://kisskh.co/Drama/x?id=$id", "Kisskh/Kisskh Asia", type = if (film) "Movie" else "AsianDrama", year = year)
                val country = det?.get("country")?.jsonPrimitive?.contentOrNull
                // As its page has it: its details, with its country among its tags.
                val d = Details(t, null, null, listOfNotNull(country, "TV Series"), null, null, emptyList(), emptyList())
                val ids = emptyMap<String, String>()
                val t0 = System.currentTimeMillis()
                val logo = runCatching { s.logoFor(t, d, film) }.getOrNull()
                val ms = System.currentTimeMillis() - t0
                val show = runCatching { s.explore.showFor(showNames(name), year, seasonInName(name), film, country) }.getOrNull()
                synchronized(out) { if (logo != null) found++ else none++; out.append("KL ${if (logo != null) "LOGO" else "NONE"} | $name | $year | $country | ${ms} ms | show $show\n") }
            } finally { gate.release() } } }.awaitAll()
        }
        println(out.toString().lines().sorted().joinToString("\n"))
        println("KL total ${list.size}: logo $found, none $none")
    }
}
