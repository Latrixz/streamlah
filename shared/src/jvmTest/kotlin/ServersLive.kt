package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Against real servers, where they are given (skipped otherwise):
 * SL_JELLYFIN=http://127.0.0.1:18096 SL_USER=tester SL_PASS=pass123 ./gradlew :shared:jvmTest --tests '*ServersLive*'
 * SL_WEBDAV=http://127.0.0.1:18080 SL_SMB=127.0.0.1:1445 (with SL_SHARE) for the others.
 */
class ServersLive {
    private fun env(k: String) = System.getenv(k)?.takeIf { it.isNotBlank() }
    private fun store(): Store {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val dir = File("/tmp/sl-live").apply { deleteRecursively(); mkdirs() }
        return Store(DesktopPlatform(dir, File("/tmp/none"), scope), scope)
    }

    @Test fun jellyfin() = runBlocking {
        val address = env("SL_JELLYFIN") ?: return@runBlocking
        val store = store()
        val (s, token) = checkServer(store, ServerKind.Jellyfin, "j1", address, env("SL_USER")!!, env("SL_PASS")!!, "")
        println("SERVER ${s.name} ${s.address} user=${s.userId}")
        assertFailsWith<ServerError> { checkServer(store, ServerKind.Jellyfin, "j2", address, env("SL_USER")!!, "wrong", "") }.also { println("WRONG  ${it.message}") }
        store.keepServer(s, token)
        val source = store.library.sources().single()
        val shelf = store.library.shelf(source)
        val rows = shelf.rows()
        rows.forEach { r -> println("ROW    ${r.name}: ${r.items.joinToString { "${it.name} (${it.type})" }}") }
        assertTrue(rows.isNotEmpty())
        // Its collections and playlists are rows of their own, where it has them, and open as the others do.
        rows.filter { it.section!!.startsWith("set:") || it.section!!.startsWith("list:") }.forEach { r -> assertEquals(r.items.map { it.url }, shelf.page(r.section!!, 1).items.map { it.url }) }
        val film = rows.flatMap { it.items }.first { it.type == "Movie" }
        val d = shelf.details(film)
        println("FILM   ${d.title.name} ${d.title.year} plot=${d.plot?.take(40)} data=${d.movieData} ids=${d.ids}")
        val st = shelf.streams(d.movieData!!)
        st.links.forEach { println("LINK   ${it.name} ${it.url} ${it.headers.keys}") }; st.subtitles.forEach { println("SUB    ${it.lang} ${it.url}") }
        val a = store.platform.send(st.links[0].url, st.links[0].headers + ("Range" to "bytes=0-1023"), null, "GET")
        println("BYTES  ${a.code} ${a.bytes.size}"); assertTrue(a.code in 200..299 && a.bytes.isNotEmpty())
        val show = rows.flatMap { it.items }.first { it.type == "TvSeries" }
        val sd = store.details(show)
        sd.episodes.forEach { println("EP     S${it.season}E${it.number} ${it.name} ${it.data}") }
        assertTrue(sd.episodes.isNotEmpty())
        val found = store.search(source, film.name.take(4))?.items.orEmpty()
        println("SEARCH ${found.map { it.name }}"); assertTrue(found.isNotEmpty())
        val streams = store.streams(show, sd.episodes[0].data); assertTrue(streams.links.isNotEmpty())
        println("OWNED  ${store.library.owned(film.name, film.year, emptyMap()).map { it.second.name }}")
        // Left part way: Jellyfin keeps it, and the next play starts there; seen to the end, it starts over.
        // (Jellyfin keeps no place in one under five minutes: the long one.)
        val long = shelf.search("Long Test").first().url
        shelf.played(long, 95_000, 380_000)
        println("RESUME ${shelf.streams(long).resumeMs}"); assertEquals(95_000, shelf.streams(long).resumeMs)
        shelf.played(long, 380_000, 380_000)
        println("RESUME after the end ${shelf.streams(long).resumeMs}"); assertEquals(0, shelf.streams(long).resumeMs)
    }

    /**
     * Jellyfin's Live TV (with an M3U tuner and an XMLTV guide): its channels in Live TV, its guide, and a channel playing from it.
     * SL_GUIDE: a playlist naming its guide (url-tvg), for the XMLTV side, as http://127.0.0.1:8097/tv.m3u.
     */
    @Test fun jellyfinLiveTv() = runBlocking {
        val address = env("SL_JELLYFIN") ?: return@runBlocking
        val store = store(); store.start().join()
        val (s, token) = checkServer(store, ServerKind.Jellyfin, "j1", address, env("SL_USER")!!, env("SL_PASS")!!, "")
        store.keepServer(s, token)
        val live = store.live
        live.load()
        withTimeout(30_000) { while (live.loading || live.channels.none { it.feed == s.sourceId }) delay(200) }
        val mine = live.channels.filter { it.feed == s.sourceId }
        mine.forEach { println("CHANNEL ${it.title.name} ${it.title.url} ${it.title.poster} ${it.group}") }
        assertTrue(mine.isNotEmpty()); assertTrue(mine.all { it.plays })
        assertEquals(s.shown, live.nameOf(s.sourceId))
        withTimeout(30_000) { while (live.guide.loading || live.guide.shows.isEmpty()) delay(200) }
        val now = store.platform.now()
        for (c in mine) println("NOW     ${c.title.name}: ${live.guide.now(c.title.key, now)?.name} / next ${live.guide.next(c.title.key, now)?.name} (${live.guide.shows[c.title.key]?.size})")
        assertTrue(mine.all { live.guide.now(it.title.key, now) != null })
        val st = store.streams(mine[0].title, mine[0].title.url)
        st.links.forEach { println("LINK    ${it.name} ${it.type} ${it.url.take(140)}") }
        val hls = st.links.first { it.type == "M3U8" }
        val a = store.platform.send(hls.url, hls.headers, null, "GET")
        println("HLS     ${a.code} ${a.text.take(120)}"); assertTrue(a.ok && a.text.startsWith("#EXTM3U"))
        env("SL_GUIDE")?.let { list ->
            println("ADD     " + live.add(list))
            withTimeout(30_000) { while (live.loading || live.channels.none { it.feed == list }) delay(200) }
            live.guide.load(force = true)
            delay(300); withTimeout(30_000) { while (live.guide.loading) delay(200) }
            val ours = live.channels.filter { it.feed == list }
            println("SAID    ${live.guide.said.toMap()}")
            for (c in ours) println("XMLTV   ${c.title.name} ${c.guide}: ${live.guide.now(c.title.key, now)?.name}")
            assertTrue(ours.all { live.guide.now(it.title.key, now) != null })
            assertTrue(live.guide.channels.isNotEmpty())
            // The person's own .xml.gz, chosen by hand for a channel.
            println("OWN     " + live.guide.add(list.substringBeforeLast('/') + "/guide.xml.gz"))
            live.guide.choose(ours[0], "kids3"); delay(300); withTimeout(30_000) { while (live.guide.loading) delay(200) }
            println("CHOSEN  ${ours[0].title.name}: ${live.guide.now(ours[0].title.key, now)?.name}")
            assertTrue(live.guide.now(ours[0].title.key, now)!!.name.startsWith("Cartoon"))
        }
        Unit
    }

    @Test fun webdav() = runBlocking {
        val address = env("SL_WEBDAV") ?: return@runBlocking
        val store = store()
        assertFailsWith<ServerError> { checkServer(store, ServerKind.WebDav, "w0", address, "nas", "wrong", "") }.also { println("WRONG  ${it.message}") }
        assertFailsWith<ServerError> { checkServer(store, ServerKind.WebDav, "w0", address, env("SL_USER") ?: "nas", env("SL_PASS") ?: "secret123", "Nope") }.also { println("NOPE   ${it.message}") }
        val (s, secret) = checkServer(store, ServerKind.WebDav, "w1", address, env("SL_USER") ?: "nas", env("SL_PASS") ?: "secret123", "")
        store.keepServer(s, secret)
        val n = store.library.scan(s) { }
        println("SCAN   $n titles")
        val source = store.library.sources().single()
        val shelf = store.library.shelf(source)
        shelf.rows().forEach { r -> println("ROW    ${r.name}: ${r.items.joinToString { "${it.name} ${it.year ?: ""} (${it.type}) ${if (it.poster != null) "pic" else ""}" }}") }
        val show = shelf.rows().flatMap { it.items }.first { it.type == "TvSeries" }
        val d = store.details(show); d.episodes.forEach { println("EP     S${it.season}E${it.number} ${it.data}") }
        assertEquals(2, d.episodes.size)
        val film = shelf.rows().flatMap { it.items }.first { it.name.startsWith("Big") }
        val fd = store.details(film)
        val st = store.streams(film, fd.movieData!!)
        st.links.forEach { println("LINK   ${it.name} ${it.url} q=${it.quality}") }; st.subtitles.forEach { println("SUB    ${it.lang} ${it.url}") }
        assertEquals(1, st.subtitles.size)
        val a = store.platform.send(st.links[0].url, st.links[0].headers + ("Range" to "bytes=0-1023"), null, "GET")
        println("BYTES  ${a.code} ${a.bytes.size}"); assertTrue(a.code in 200..299 && a.bytes.isNotEmpty())
        println("OWNED  ${store.library.owned("Big Test", 2019, emptyMap()).map { it.second.name }}")
        println("SEARCH ${store.search(source, "test")?.items?.map { it.name }}")
    }

    @Test fun smb() = runBlocking {
        val address = env("SL_SMB") ?: return@runBlocking
        val store = store()
        assertFailsWith<ServerError> { checkServer(store, ServerKind.Smb, "s0", address, "nas", "wrong", "Videos") }.also { println("WRONG  ${it.message}") }
        assertFailsWith<ServerError> { checkServer(store, ServerKind.Smb, "s0", address, "nas", "secret123", "Videos/Nope") }.also { println("NOPE   ${it.message}") }
        val (s, secret) = checkServer(store, ServerKind.Smb, "s1", address, "nas", "secret123", env("SL_SHARE") ?: "Videos")
        println("SERVER ${s.name} ${s.address} ${s.path}")
        store.keepServer(s, secret)
        println("SCAN   ${store.library.scan(s) { }} titles")
        val source = store.library.sources().single()
        val shelf = store.library.shelf(source)
        shelf.rows().forEach { r -> println("ROW    ${r.name}: ${r.items.joinToString { "${it.name} ${it.year ?: ""} (${it.type})" }}") }
        val film = shelf.rows().flatMap { it.items }.first { it.name.startsWith("Big") }
        val st = store.streams(film, store.details(film).movieData!!)
        st.links.forEach { println("LINK   ${it.name} ${it.url}") }; st.subtitles.forEach { println("SUB    ${it.lang} ${it.url}") }
        val whole = store.platform.send(st.links[0].url, emptyMap(), null, "GET")
        val part = store.platform.send(st.links[0].url, mapOf("Range" to "bytes=1000-1999"), null, "GET")
        val file = File("/tmp/slmedia/Films/Big Test (2019)/Big.Test.2019.1080p.BluRay.x264.mkv").readBytes()
        println("BYTES  ${whole.code} ${whole.bytes.size}/${file.size} range ${part.code} ${part.bytes.size}")
        assertContentEquals(file, whole.bytes); assertContentEquals(file.copyOfRange(1000, 2000), part.bytes)
        assertEquals("Hello from a sidecar", store.platform.send(st.subtitles[0].url, emptyMap(), null, "GET").text.lines()[2])
    }

    /** Each server's first film, played by mpv as the Mac and Windows apps do: SL_MPV=1 with the servers above. */
    @Test fun mpvPlays() {
        if (env("SL_MPV") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val store = store()
        val got = runBlocking {
            listOfNotNull(
                env("SL_JELLYFIN")?.let { checkServer(store, ServerKind.Jellyfin, "pj", it, env("SL_USER")!!, env("SL_PASS")!!, "") },
                env("SL_WEBDAV")?.let { checkServer(store, ServerKind.WebDav, "pw", it, "nas", "secret123", "") },
                env("SL_SMB")?.let { checkServer(store, ServerKind.Smb, "ps", it, "nas", "secret123", "Videos") },
            ).map { (s, secret) ->
                store.keepServer(s, secret); store.library.scan(s)
                val source = store.library.sources().first { it.server == s.id }
                val film = store.library.shelf(source).rows().flatMap { it.items }.first { it.type == "Movie" }
                s.kind to store.streams(film, store.details(film).movieData!!)
            }
        }
        for ((kind, st) in got) runBlocking(Dispatchers.Main) {
            val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/looks/subs"), 0, false)
            p.size(640, 360); p.look(Prefs(volume = 0))
            p.open(st.links[0], st.subtitles, 0, false, 0)
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 15_000 && !(p.showing && p.positionMs > 1500)) delay(50)
            println("MPV    $kind showing=${p.showing} pos=${p.positionMs}/${p.durationMs} h=${p.height} subs=${p.subtitleTracks.map { it.label }} fail=${p.failure}")
            File("/tmp/looks").mkdirs(); p.frame?.let { File("/tmp/looks/server-$kind.png").writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            assertTrue(p.showing && p.positionMs > 0, "$kind")
            p.release(); delay(500)
        }
    }
}
