package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test

/** Music's search over real sources (a list's, and Audius), joined: ONCE="words|other words" ./gradlew :shared:jvmTest --tests '*SongsOnceLive*'. Looked at by eye: what was joined, and what wasn't. */
class SongsOnceLive {
    @Test fun joined() {
        val finds = System.getenv("ONCE")?.split('|') ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val p = DesktopPlatform(File("/tmp/sl-once").apply { mkdirs() }, File("/tmp/none"), scope)
        runBlocking {
            val address = System.getenv("MORNYE_LIST")?.ifEmpty { null } ?: "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"; val l = MusicLists.parse(address, p.fetch(address))!!; val runner = MusicPlugins(p)
            val sources = l.sources.filter { it.id != Mornye.JELLYFIN }.mapNotNull { i -> runCatching { ScriptSource(runner, MusicPlugin(i, l.url, p.download(i.url, i.id + ".sflx")), null) }.getOrNull() } + Audius(p)
            println("SOURCES ${sources.map { it.name + if (it.catalogue) "*" else "" }}")
            for (q in finds) {
                val j = SongJoiner(q, false); var raw = 0
                val got = sources.map { s -> async { val t = System.currentTimeMillis(); val f = runCatching { withTimeoutOrNull(20_000) { s.search(q) } }.getOrNull(); Triple(s, f, System.currentTimeMillis() - t) } }.awaitAll()
                println("\n== $q: " + got.joinToString { (s, f, ms) -> "${s.name} ${f?.tracks?.size ?: "failed"} ${ms}ms" })
                got.forEachIndexed { i, (s, f, _) -> if (f != null) { raw += f.tracks.size; j.add(s.id, s.name, i, s.catalogue, f) } }
                val f = j.now()
                fun line(o: OneSong) = "${o.face.title} – ${o.face.artist} ${length(o.face.ms)} [${o.at.joinToString { it.name }}]"
                println("$raw songs are ${f.songs.size + if (f.best != null) 1 else 0}"); f.best?.let { println("BEST   ${line(it)}") }; f.star?.let { s -> println("STAR   ${s.face.name} [${s.at.joinToString { it.name }}]") }
                f.songs.take(14).forEach { println("  " + line(it)) }
                for (t in (f.artists.take(5) + f.albums.take(8))) println("  ${t.face.kind} ${t.face.name} · ${t.face.sub} [${t.at.joinToString { it.name }}]")
            }
        }
        scope.cancel()
    }
}
