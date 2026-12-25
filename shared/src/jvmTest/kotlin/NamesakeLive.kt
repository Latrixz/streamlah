package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test

/** LIVE=1 (PAGES=n): the show each of Kisskh's most watched is matched to, by its name, year and country: none another country's namesake. */
class NamesakeLive {
    private val http = HttpClient.newHttpClient()
    private fun get(u: String) = http.send(HttpRequest.newBuilder(URI(u)).header("User-Agent", "Mozilla/5.0").build(), HttpResponse.BodyHandlers.ofString()).body()
    @Test fun matched() = runBlocking<Unit> {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default)
        val p = DesktopPlatform(File("/tmp/nl"), File("/tmp/none"), scope)
        val on = object : Platform by p { override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {} }
        val s = Store(on, scope); s.start().join()
        val ids = listOf("6943") + (1..(System.getenv("PAGES")?.toInt() ?: 2)).flatMap { n -> Json.parseToJsonElement(get("https://kisskh.do/api/DramaList/List?page=$n&type=0&sub=0&country=0&status=0&order=1&pageSize=60")).jsonObject["data"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content } }
        val out = java.util.Collections.synchronizedList(ArrayList<String>())
        coroutineScope { val gate = kotlinx.coroutines.sync.Semaphore(3); ids.distinct().map { id -> async(Dispatchers.IO) { gate.acquire(); try {
            var det: JsonObject? = null
            for (n in 1..4) { det = runCatching { Json.parseToJsonElement(get("https://kisskh.do/api/DramaList/Drama/$id?isq=false")).jsonObject }.getOrNull(); if (det != null) break; delay(1500L * n) }
            if (det == null || det["type"]?.jsonPrimitive?.contentOrNull == "Movie") return@async
            val name = det["title"]!!.jsonPrimitive.content; val year = det["releaseDate"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull(); val country = det["country"]?.jsonPrimitive?.contentOrNull
            val t = Title(name, "https://kisskh.do/Drama/x?id=$id", "Kisskh/Kisskh Asia", type = "AsianDrama", year = year)
            val eps = (1..4).map { Episode("Episode $it", null, it, "$id/$it", null, null, null) }
            val d = Details(t, null, null, listOfNotNull(country, "TV Series"), null, null, eps, emptyList())
            val imdb = s.idsOf(t, d, false)["imdb"]
            s.findLooks(t, d, eps)
            val l = s.looks(t)
            out += "NL $name | $year | $country | $imdb | ${l?.of(eps[0])?.picture?.substringAfterLast('/')} ${l?.of(eps[1])?.name}"
        } finally { gate.release() } } }.awaitAll() }
        File(System.getenv("OUT") ?: "/tmp/namesake.txt").writeText(out.sorted().joinToString("\n"))
    }
}
