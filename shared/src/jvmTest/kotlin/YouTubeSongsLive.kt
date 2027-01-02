package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A few well-known songs looked for and played from Mornye's YouTube Music, one after the other: YTSONGS="Yellow Coldplay|…". Few at a time: YouTube turns a network that asks too much away. */
class YouTubeSongsLive {
    @Test fun songs() = runBlocking {
        val songs = System.getenv("YTSONGS")?.ifEmpty { null }?.split('|') ?: return@runBlocking
        val p = DesktopPlatform(File("/tmp/sl-yt-songs").apply { mkdirs() }, File("/tmp/none"), CoroutineScope(Dispatchers.Default + SupervisorJob()))
        val url = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"
        val info = MusicLists.parse(url, p.fetch(url))!!.sources.single { it.id == "ytmusic-spotiflac" }
        val s = ScriptSource(MusicPlugins(p), MusicPlugin(info, url, p.download(info.url, "yt-${info.version}.sflx")))
        println("VERSION ${info.version}")
        for (q in songs) {
            val at = System.currentTimeMillis()
            val f = runCatching { s.search(q) }.onFailure { println("NOSEARCH $q: ${it.message}") }.getOrNull() ?: continue
            println("FOUND  $q (${System.currentTimeMillis() - at} ms): ${f.tracks.take(4).map { "${it.title} – ${it.artist} ${it.ms}" }}")
            val t = f.tracks.firstOrNull() ?: continue
            val from = System.currentTimeMillis()
            val st = runCatching { s.stream(t) }.onFailure { println("NONE   ${t.title}: ${it.message} in ${System.currentTimeMillis() - from} ms") }.getOrNull() ?: continue
            val got = System.currentTimeMillis() - from
            val u = st.url
            val size = Regex("[?&]clen=(\\d+)").find(u)?.groupValues?.get(1)?.toLong() ?: 0
            val parts = listOf(0L, 1_000_000L, size / 2, size - 5_000).filter { it >= 0 }.map { b -> p.send(u, st.headers + ("Range" to "bytes=$b-${b + 4095}"), null, "GET").code }
            println("STREAM ${t.title} in $got ms c=${Regex("[?&]c=([^&]+)").find(u)?.groupValues?.get(1)} itag=${Regex("itag=(\\d+)").find(u)?.groupValues?.get(1)} size=$size parts=$parts")
            println("PLAYS  ${runCatching { MusicLive().plays(st, false) }.getOrElse { it.message }}")
            delay(1_000)
        }
    }
}
