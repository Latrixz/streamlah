package com.streamlah

import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Dailymotion's first list of a video (at cdndirector.dailymotion.com) turns away every connection that isn't a
 * browser's: the players' (ffmpeg, ExoPlayer), the engine's and Java's are answered 403 by how their TLS looks. The lists
 * it leads to (each quality, its sound) open for any. So it is read once in the page out of sight, from Dailymotion's
 * own address, which it lets read it, and the player is given those lists: each quality with its sound beside it.
 * Nothing is got around: it is read as Dailymotion's own player reads it.
 */
object Dailymotion {
    fun guarded(url: String) = hostIn(url).equals("cdndirector.dailymotion.com", true)

    /**
     * The video a Dailymotion player plays, by its address: the player of today (geo.dailymotion.com/player/….html?video=ID,
     * which CloudStream's extractor doesn't know), an embed, a video's page, a dai.ly link. Null for any other address.
     */
    fun idOf(url: String): String? {
        val host = hostIn(url)?.lowercase() ?: return null
        if (host != "dai.ly" && host != "dailymotion.com" && !host.endsWith(".dailymotion.com")) return null
        return (Regex("[?&]video=([A-Za-z0-9]+)").find(url) ?: Regex("/(?:embed/)?video/([A-Za-z0-9]+)").find(url)
            ?: Regex("^https?://dai\\.ly/([A-Za-z0-9]+)", RegexOption.IGNORE_CASE).find(url))?.groupValues?.get(1)
    }

    /** Video [id]'s streams, as Dailymotion's own player finds them: its metadata, its qualities, its subtitles. */
    suspend fun streams(platform: Platform, id: String): Streams {
        val got = platform.send("https://www.dailymotion.com/player/metadata/video/$id", mapOf("User-Agent" to SCRIPT_AGENT, "Referer" to "https://geo.dailymotion.com/"), null, "GET")
        if (!got.ok) return Streams(emptyList(), emptyList())
        val meta = runCatching { Json.parseToJsonElement(got.text) as? JsonObject }.getOrNull() ?: return Streams(emptyList(), emptyList())
        fun str(e: Any?) = (e as? JsonPrimitive)?.contentOrNull
        val master = ((meta["qualities"] as? JsonObject)?.get("auto") as? JsonArray)?.firstNotNullOfOrNull { str((it as? JsonObject)?.get("url")) }
            ?: return Streams(emptyList(), emptyList())
        val subtitles = ((meta["subtitles"] as? JsonObject)?.get("data") as? JsonObject)?.mapNotNull { (lang, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val url = (o["urls"] as? JsonArray)?.firstNotNullOfOrNull { str(it) } ?: return@mapNotNull null
            Subtitle(str(o["label"])?.let(::plainLabel)?.ifEmpty { null } ?: lang, url)
        }.orEmpty()
        val whole = Stream("Dailymotion", master, 0, "M3U8", mapOf("User-Agent" to SCRIPT_AGENT), false, from = PAGE_FROM)
        return opened(platform, Streams(listOf(whole), subtitles))
    }

    /** [s] with each guarded list of Dailymotion's in its qualities; one that couldn't be read as it was. */
    suspend fun opened(platform: Platform, s: Streams): Streams {
        if (s.links.none { guarded(it.url) }) return s
        return s.copy(links = s.links.flatMap { l ->
            if (!guarded(l.url)) listOf(l)
            else runCatching { withTimeout(25_000) { read(platform, l.url) } }.getOrNull()?.let { qualities(it, l) }?.ifEmpty { null } ?: listOf(l)
        })
    }

    private suspend fun read(platform: Platform, url: String): String? {
        val r = platform.runPage(buildJsonObject {
            put("url", "https://geo.dailymotion.com/robots.txt"); put("timeoutMs", 20_000); put("loadImages", "false")
            put("script", "if (!window.__slDm) { window.__slDm = 1; fetch(${JsonPrimitive(url)}, { credentials: 'omit' })" +
                ".then(function (r) { return r.ok ? r.text() : '!' + r.status }).then(function (t) { window.__slDmT = t }, function (e) { window.__slDmT = '!' + e }) }")
            put("pollScript", "window.__slDmT || null")
        }) ?: return null
        return (r["result"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.trimStart().startsWith("#EXTM3U") }
    }

    /**
     * The qualities of a master list ([master]) as streams like [like]: the largest first, one of each height, H.264 where
     * there is it (AV1 plays on few televisions and phones), each with its sound group's list.
     */
    fun qualities(master: String, like: Stream): List<Stream> {
        fun attrs(line: String) = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
        val lines = master.lines().map { it.trim() }
        val sound = lines.filter { it.startsWith("#EXT-X-MEDIA:") }.map(::attrs).filter { it["TYPE"] == "AUDIO" && !it["URI"].isNullOrBlank() }
            .groupBy { it["GROUP-ID"].orEmpty() }.mapValues { (_, all) -> (all.firstOrNull { it["DEFAULT"] == "YES" } ?: all.first()) }
        data class Q(val height: Int, val av1: Boolean, val url: String, val audio: Map<String, String>?)
        val all = lines.mapIndexedNotNull { i, line ->
            if (!line.startsWith("#EXT-X-STREAM-INF:")) return@mapIndexedNotNull null
            val a = attrs(line)
            val url = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@mapIndexedNotNull null
            val height = a["NAME"]?.toIntOrNull() ?: a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: 0
            Q(height, a["CODECS"].orEmpty().contains("av01"), resolveAddress("https://cdndirector.dailymotion.com/", url) ?: url, a["AUDIO"]?.let { sound[it] })
        }
        val plain = all.filter { !it.av1 }.ifEmpty { all }
        return plain.sortedByDescending { it.height }.distinctBy { it.height }.map { q ->
            like.copy(url = q.url, quality = q.height, type = "M3U8",
                audio = listOfNotNull(q.audio?.let { AudioFile(it["NAME"]?.takeIf { n -> n.isNotBlank() && n != "(original)" } ?: it["LANGUAGE"] ?: "Dailymotion", it["URI"]!!) }))
        }
    }
}
