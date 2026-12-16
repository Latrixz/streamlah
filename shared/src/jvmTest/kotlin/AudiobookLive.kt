package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.net.URLEncoder
import kotlin.test.Test

/**
 * BOOKS=1: the audiobook extensions as they are: GoldenAudiobooks (Phisher), GoldenAudiobook and LibriVoxAudiobook (CNC)
 * installed, a book searched for in each, its chapters and the streams of its first, as the listening player is given them.
 */
class AudiobookLive {
    @Test fun books() {
        if (System.getenv("BOOKS") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slbooks"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        val wanted = listOf(
            "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json" to "GoldenAudiobooks",
            "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json" to "GoldenAudiobook",
            "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json" to "LibriVoxAudiobook",
        )
        for ((repo, plugin) in wanted) {
            if (store.saved.installed.none { it.info.internalName == plugin }) {
                main { store.accept(parseLink("streamlah://install?repo=${URLEncoder.encode(repo, "UTF-8")}&plugin=$plugin")!!) }
                val t = System.currentTimeMillis(); while (store.saved.installed.none { it.info.internalName == plugin } && System.currentTimeMillis() - t < 90_000) Thread.sleep(200)
            }
            val src = store.sources.firstOrNull { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } } ?: run { println("BOOK $plugin not installed: ${store.notice}"); continue }
            println("BOOK $plugin source ${src.id} ${src.name} types ${src.types} media ${src.mediaDefault()}")
            val t = runCatching { main { store.search(src, System.getenv("FIND") ?: "sherlock")?.items.orEmpty().firstOrNull() } }.getOrElse { println("BOOK search failed $it"); null } ?: continue
            println("BOOK title ${t.name} type ${t.type} poster ${t.poster}")
            val d = runCatching { main { store.details(t) } }.getOrElse { println("BOOK details failed $it"); continue }
            println("BOOK episodes ${d.episodes.size} movieData ${d.movieData?.take(120)} tags ${d.tags} plot ${d.plot?.take(100)}")
            d.episodes.take(4).forEach { println("BOOK  ep ${it.season}/${it.number} ${it.name} data ${it.data.take(120)}") }
            val data = d.episodes.firstOrNull()?.data ?: d.movieData ?: continue
            val s = runCatching { main { store.links(t, data) } }.getOrElse { println("BOOK links failed $it"); continue }
            s.links.take(5).forEach { println("BOOK  link ${it.name} q ${it.quality} type ${it.type} headers ${it.headers} url ${it.url.take(160)}") }
            // Heard as a book is: in Music's player, through this computer's mpv, with the source's headers.
            if (System.getenv("HEAR") == plugin && d.episodes.size > 1) {
                main { store.books.play(t, queue(d.episodes, d.episodes[0]), 0, 0, null, partial = false) }
                val p = store.music.player
                repeat(30) { Thread.sleep(500); val (pos, dur, going, failed) = main { listOf(p.positionMs, p.durationMs, p.playing, p.failed) }; println("BOOK  hear at $pos of $dur playing $going failed $failed") }
                main { store.books.skip(30_000) }; Thread.sleep(2_000); println("BOOK  after skip ${main { p.positionMs }}")
                main { store.books.speed(2f) }; val a = main { p.positionMs }; Thread.sleep(4_000); println("BOOK  at 2x went ${main { p.positionMs } - a} ms in 4 s")
                main { store.books.speed(1f); p.stop() }
                println("BOOK  kept ${main { store.progress(t) }?.let { "${it.episode} at ${it.positionMs} of ${it.durationMs}" }}")
            }
        }
        scope.cancel()
    }
}
