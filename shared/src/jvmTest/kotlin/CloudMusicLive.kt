package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test

/**
 * CSMUSIC=1: SimpMusic (a CloudStream extension of the kind Music) as Music's source: its home, a search, a card's tracks, a song's stream.
 * CSMUSICPLUGIN / CSMUSICREPO for another; FIND for what is searched.
 */
class CloudMusicLive {
    @Test fun simpMusic() {
        if (System.getenv("CSMUSIC") == null) return
        val plugin = System.getenv("CSMUSICPLUGIN") ?: "SimpMusic"
        val repo = System.getenv("CSMUSICREPO") ?: "https://raw.githubusercontent.com/RVRBEAST76/allforu-repo/builds/repo.json"
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slcsmusic"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        if (store.saved.installed.none { it.info.internalName == plugin }) {
            main { store.accept(parseLink("streamlah://install?repo=${java.net.URLEncoder.encode(repo, "UTF-8")}&plugin=$plugin")!!) }
            val t = System.currentTimeMillis(); while (store.saved.installed.none { it.info.internalName == plugin } && System.currentTimeMillis() - t < 90_000) Thread.sleep(200)
        }
        val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } }
        println("CSM source ${src.id} types ${src.types} media ${store.prefs.mediaOf(src)} on Movies' Home ${src in store.mediaSources}")
        val m = main { store.music.sources.all() }.first { it is CloudMusic && it.source.id == src.id }
        println("CSM music sources ${main { store.music.sources.all() }.map { it.name }}")
        val home = main { m.home() }
        home.forEach { r -> println("CSM shelf ${r.name}: ${r.tracks.size} tracks ${r.items.size} cards ${r.items.take(3).map { it.kind.name + " " + it.name }}") }
        val f = main { m.search(System.getenv("FIND") ?: "jay chou") }
        println("CSM found tracks ${f.tracks.size} albums ${f.albums.size} artists ${f.artists.size} playlists ${f.playlists.size}")
        f.tracks.take(3).forEach { println("CSM   track ${it.title} | ${it.artist} | ${it.ms}") }
        val pages = listOfNotNull(home.flatMap { it.items }.firstOrNull { it.kind == MusicKind.Album }, f.artists.firstOrNull(), home.flatMap { it.items }.firstOrNull { it.kind == MusicKind.Playlist })
        var first: Song? = null
        for (it in pages) {
            val p = main { m.page(it) }
            println("CSM page ${it.kind} ${it.name}: ${p.tracks.size} tracks, albums ${p.albums.size} playlists ${p.playlists.size} year ${p.year} about ${p.about?.take(60)} banner ${p.banner != null}")
            p.tracks.take(3).forEach { t -> println("CSM    ${t.title} | ${t.artist} | ${t.album} | ${t.ms / 1000}s | ${t.art?.take(50)}") }
            if (first == null) first = p.tracks.firstOrNull()
        }
        val song = f.tracks.firstOrNull() ?: first!!
        val st = main { m.stream(song) }
        println("CSM stream ${st.url.take(120)} headers ${st.headers.keys}")
        // Heard in Music's player, through this computer's mpv.
        val p = store.music.player
        main { store.platform.audio()?.volume(0f); p.play(listOf(song, first!!)) }
        var tries = 0; while (main { p.positionMs } < 3_000 && tries++ < 60) Thread.sleep(500)
        println("CSM heard ${main { p.now?.title }} at ${main { p.positionMs }} of ${main { p.durationMs }} playing ${main { p.playing }} failed ${main { p.failed }}")
        main { p.next() }; Thread.sleep(1_000); tries = 0; while (main { p.positionMs } < 3_000 && tries++ < 60) Thread.sleep(500)
        println("CSM next ${main { p.now?.title }} at ${main { p.positionMs }} of ${main { p.durationMs }} failed ${main { p.failed }}")
        Thread.sleep(8_000); println("CSM later ${main { p.now?.title }} at ${main { p.positionMs }} of ${main { p.durationMs }} (its own ${main { p.now?.ms }})")
        main { p.stop() }
        if (System.getenv("CSMKEEP") != null) {
            main { store.downloads.addSongs(listOf(song)) }
            tries = 0; while (main { store.downloads.song(song)?.state } != Saved2.Done && tries++ < 600) Thread.sleep(500)
            val d = main { store.downloads.song(song) }
            println("CSM kept after ${tries / 2} s: ${d?.state} ${d?.bytes} bytes at ${d?.path} why ${d?.why}")
        }
        scope.cancel()
    }
}
