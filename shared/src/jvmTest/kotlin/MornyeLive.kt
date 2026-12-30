package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Mornye's extensions against their real sites, through to an address that answers with sound: MORNYE=soundcloud|jiosaavn|ytmusic-spotiflac */
class MornyeLive {
    @Test fun plays() = runBlocking {
        val id = System.getenv("MORNYE") ?: return@runBlocking
        val p = DesktopPlatform(File("/tmp/sl-mornye-$id").apply { mkdirs() }, File("/tmp/none"), CoroutineScope(Dispatchers.Default + SupervisorJob()))
        val url = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"
        val l = MusicLists.parse(url, p.fetch(url))!!
        println("LIST   ${l.name}: ${l.sources.map { it.id + " " + it.version }}")
        val info = l.sources.single { it.id == id }
        // Jellyfin's own public demo server, signed in to as under Media servers.
        val demo = if (id == Mornye.JELLYFIN) "https://demo.jellyfin.org/stable".let { a -> jellyfinSignIn(p, a, "demo", "", "streamlah-test").let { MediaServer("demo", ServerKind.Jellyfin, "Demo", a, "demo", userId = it.userId) to it.token } } else null
        val with = object : Platform by p { override suspend fun secret(name: String) = demo?.second }
        val s = ScriptSource(MusicPlugins(with) { listOfNotNull(demo?.first) }, MusicPlugin(info, url, p.download(info.url, "$id.sflx")))
        if (info.catalogue) return@runBlocking catalogue(p, l, info)
        fun <T> timed(what: String, f: suspend () -> T): T { val t = System.currentTimeMillis(); return runBlocking { f() }.also { println("$what in ${System.currentTimeMillis() - t} ms") } }
        runCatching { timed("HOME") { s.home() } }.onFailure { println("HOME failed: ${it.message}") }.getOrNull()?.forEach { r -> println("ROW    ${r.name}: ${r.tracks.take(3).map { it.title }} ${r.items.take(3).map { "${it.kind} ${it.name}" }}") }
        val f = timed("SEARCH") { s.search(System.getenv("MORNYE_FIND")?.ifEmpty { null } ?: "Alan Walker Faded") }
        println("FOUND  tracks=${f.tracks.take(4).map { "${it.title} – ${it.artist} ${it.ms}" }} albums=${f.albums.size} artists=${f.artists.size} playlists=${f.playlists.size}")
        for (i in listOfNotNull(f.albums.firstOrNull(), f.artists.firstOrNull(), f.playlists.firstOrNull())) runCatching { timed("PAGE") { s.page(i) } }.onSuccess { g -> println("PAGE   ${g.item.kind} ${g.item.name}: tracks=${g.tracks.size} albums=${g.albums.size}") }.onFailure { println("PAGE   ${i.kind} failed: ${it.message}") }
        val st = timed("STREAM") { s.stream(f.tracks.first()) }
        println("STREAM ${st.url.take(120)} ${st.headers.keys}")
        val a = p.send(st.url, st.headers + ("Range" to "bytes=0-4095"), null, "GET")
        println("ANSWER ${a.code} ${a.type} ${a.bytes.size}")
        assertTrue(a.ok)
        // Far into it too: YouTube gives some a first part and refuses the rest.
        if (".m3u8" !in st.url) { val far = p.send(st.url, st.headers + ("Range" to "bytes=2000000-2004095"), null, "GET"); println("FAR    ${far.code} ${far.bytes.size}"); assertTrue(far.ok) }
        assertTrue(MusicLive().plays(st, false), "It didn't play")
    }

    /** A catalogue (spotify-web, tidal-web…): what it lists, a link of its own (MORNYE_LINK), and a song of it played from YouTube Music, JioSaavn or SoundCloud. */
    private suspend fun catalogue(p: DesktopPlatform, l: MusicList, info: MusicSourceInfo) {
        val runner = MusicPlugins(p)
        suspend fun of(i: MusicSourceInfo, f: SongFinder? = null) = ScriptSource(runner, MusicPlugin(i, l.url, p.download(i.url, i.id + ".sflx")), f)
        val play = l.sources.filter { !it.catalogue && it.id != Mornye.JELLYFIN }.map { of(it) }
        val s = of(info, SongFinder { play })
        println("ABOUT  ${runner.call(p.download(info.url, info.id + ".sflx"), info.id, "about", kotlinx.serialization.json.JsonArray(emptyList()))}")
        runCatching { s.home() }.onFailure { println("HOME failed: ${it.message}") }.getOrNull()?.let { println("HOME   ${it.map { r -> r.name + " " + r.tracks.size + "+" + r.items.size }}") }
        val f = s.search(System.getenv("MORNYE_FIND")?.ifEmpty { null } ?: "Alan Walker Faded")
        println("FOUND  tracks=${f.tracks.take(4).map { "${it.title} – ${it.artist} ${it.ms}" }} albums=${f.albums.size} artists=${f.artists.size} playlists=${f.playlists.size}")
        var from = f.tracks
        for (i in listOfNotNull(f.albums.firstOrNull(), f.artists.firstOrNull(), f.playlists.firstOrNull())) runCatching { s.page(i) }.onSuccess { g -> println("PAGE   ${g.item.kind} ${g.item.name}: tracks=${g.tracks.size} albums=${g.albums.size}"); if (i.kind == MusicKind.Album) from = from.take(1) + g.tracks.take(4) }.onFailure { println("PAGE   ${i.kind} failed: ${it.message}") }
        System.getenv("MORNYE_LINK")?.ifEmpty { null }?.let { u -> val g = s.search(u); println("ALBUM  ${f.albums.firstOrNull()?.id}"); println("LINK   ${(g.albums + g.artists + g.playlists).map { "${it.kind} ${it.name} ${it.id}" }} tracks=${g.tracks.size}"); (g.albums + g.playlists).firstOrNull()?.let { println("  OPEN ${s.page(it).tracks.size}") } }
        for (t in from.take(5)) {
            val at = System.currentTimeMillis()
            val st = runCatching { s.stream(t) }.onFailure { println("NONE   ${t.title} – ${t.artist} ${t.ms}: ${it.message}") }.getOrNull() ?: continue
            println("PLAYS  ${t.title} – ${t.artist} ${t.ms} from ${st.url.substringAfter("://").substringBefore('/')} in ${System.currentTimeMillis() - at} ms")
            if (t == from.first()) assertTrue(MusicLive().plays(st, false), "It didn't play")
        }
    }
}
