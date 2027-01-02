package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

/** Mornye's extensions as music sources: its registry as a list, an extension's calls, what plays, and what is refused. */
class MornyeTest {
    private val home = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main"
    private val registry = """{"version":1,"extensions":[
        {"id":"spotify-web","display_name":"Spotify Web","version":"1.10.10","download_url":"$home/extensions/spotify-web.sflx","category":"integration"},
        {"id":"tidal-web","display_name":"Tidal","version":"1.2.26","download_url":"$home/extensions/tidal-web.sflx","category":"download"},
        {"id":"beatport","display_name":"Beatport","version":"1.0.4","download_url":"$home/extensions/beatport.sflx","category":"download"},
        {"id":"qobuz-web","display_name":"Qobuz","version":"1.2.33","download_url":"$home/extensions/qobuz-web.sflx","category":"download"},
        {"id":"python-one","display_name":"Python","version":"1.0.0","download_url":"$home/extensions/p.sflx","category":"download","runtime":"python"},
        {"id":"soundcloud","display_name":"SoundCloud","version":"1.0.16","download_url":"$home/extensions/soundcloud.sflx","category":"download","description":"Tracks"},
        {"id":"jellyfin","display_name":"Jellyfin","version":"1.1.1","download_url":"$home/extensions/jellyfin.sflx","category":"download","icon_url":"https://i/j.png"}]}"""
    private fun zip(vararg f: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> f.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
    private val manifest = """{"name":"x","version":"1.0.0","type":["metadata_provider","download_provider"],"qualityOptions":[{"id":"best"}]}"""

    private val asked = java.util.Collections.synchronizedList(ArrayList<JsonObject>())
    private val sent = java.util.Collections.synchronizedList(ArrayList<Pair<String, Map<String, String>>>())
    /** The app with [code] as the extension [id], the web answering as [web] does. */
    private fun source(id: String, code: String, server: MediaServer? = null, manifest: String = this.manifest, finder: SongFinder? = null, web: (String) -> Pair<Int, String>): ScriptSource {
        val dir = File("/tmp/sl-mornye-test").apply { mkdirs() }
        val file = File(dir, "$id-${(code + manifest).hashCode()}.sflx").apply { writeBytes(zip("manifest.json" to manifest, "index.js" to code)) }
        val runner = ScriptRunner(Dispatchers.IO) { object : ScriptWorld {
            override suspend fun fetch(o: JsonObject): String { asked += o; val (c, t) = web(o["url"]!!.jsonPrimitive.content)
                return buildJsonObject { put("ok", c in 200..299); put("status", c); put("url", o["url"]!!); put("body", t); putJsonObject("headers") {} }.toString() }
            override fun crypto(o: JsonObject) = "{}"
            override fun page(op: String, o: JsonObject) = "{}"
            override fun close() {}
        } }
        val real = DesktopPlatform(dir, File("/tmp/none"), CoroutineScope(Dispatchers.Default + SupervisorJob()))
        val p = object : Platform by real {
            override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?): String { assertFalse("REAL-TOKEN" in call, "the token was given to the script"); return runner.sky(setup, code, call, timeoutMs, ask) }
            override suspend fun secret(name: String) = if (name == "server-s1") "REAL-TOKEN" else null
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { sent += url to headers; val (c, t) = web(url); return Answer(c, t.toByteArray()) }
        }
        val info = MusicSourceInfo(id, id, "$home/extensions/$id.sflx", 1, catalogue = finder != null)
        return ScriptSource(MusicPlugins(p) { listOfNotNull(server) }, MusicPlugin(info, "$home/registry.json", file.path), finder)
    }

    /** Only those that can play here are listed; a version grows as a number; the person's server is for Mornye's own Jellyfin alone. */
    @Test fun listed() {
        val l = assertNotNull(MusicLists.parse("$home/registry.json", registry))
        assertEquals("Mornye", l.name); assertEquals(listOf("spotify-web", "tidal-web", "soundcloud", "jellyfin"), l.sources.map { it.id })
        assertEquals(listOf("spotify-web", "tidal-web"), l.sources.filter { it.catalogue }.map { it.id })
        assertEquals("SoundCloud", l.sources[2].name); assertEquals(1000016, l.sources[2].version); assertEquals("https://i/j.png", l.sources[3].icon)
        // An icon for each: its own, else the service's; another list's source of that name keeps its letter.
        assertTrue(l.sources.all { Mornye.iconOf(it)?.startsWith("https://") == true }); assertEquals("https://i/j.png", Mornye.iconOf(l.sources[3]))
        assertNull(Mornye.iconOf(MusicSourceInfo("deezer", "D", "https://x/d.js"))); assertNull(Mornye.iconOf(MusicSourceInfo("other", "O", "https://x/o.sflx")))
        assertEquals(listOf("spotify-web", "tidal-web", "soundcloud"), MusicLists.parse("https://other.example/registry.json", registry)!!.sources.map { it.id })
        assertTrue(Mornye.versionOf("1.10.0") > Mornye.versionOf("1.9.12")); assertTrue(Mornye.versionOf("2.0.0") > Mornye.versionOf("1.999.999"))
        assertNull(MusicLists.parse("https://x/r.json", """{"extensions":[{"id":"a","download_url":"https://x/a.zip"}]}""")); assertNull(MusicLists.parse("https://x/r.json", "{}"))
    }

    /** One that signs in to Mornye's server, or plays nothing, is a catalogue; one that lists nothing either isn't run. */
    @Test fun refusedFiles() {
        fun code(m: String) = Mornye.code(listOf("manifest.json" to m.toByteArray(), "index.js" to "registerExtension({})".toByteArray()))
        assertTrue("__mornye_catalogue = false" in code(manifest)!!)
        assertNull(code("""{"name":"x","type":["download_provider"],"signedSession":{"baseUrl":"https://api.zarz.moe/v2"}}"""))
        assertTrue("__mornye_catalogue = true" in code("""{"name":"x","type":["metadata_provider","download_provider"],"signedSession":{"baseUrl":"https://api.zarz.moe/v2"}}""")!!)
        assertTrue("__mornye_catalogue = true" in code("""{"name":"x","type":["metadata_provider"]}""")!!)
        assertNull(code("""{"name":"x","type":["lyrics_provider"]}""")); assertNull(Mornye.code(emptyList()))
    }

    private val site = """
        function track(i) { return { id: 't' + i, name: 'Song ' + i, artists: 'Ann', artist_id: 'a1', duration_ms: 1000 * i, cover_url: 'https://i/' + i, item_type: 'track' }; }
        registerExtension({
          initialize: function () { return true; },
          customSearch: function (q) { var r = http.get('https://site/search?q=' + encodeURIComponent(q), { A: 'b' }); if (!r.ok) throw new Error('HTTP ' + r.statusCode); var n = JSON.parse(r.body).n; storage.set('seen', String(Number(storage.get('seen') || 0) + 1));
            return [track(n), { id: 'b1', name: 'Album', artists: 'Ann', item_type: 'album' }, { id: 'a1', name: 'Ann', item_type: 'artist' }, { id: 'p1', name: 'List ' + storage.get('seen'), item_type: 'playlist' }]; },
          getAlbum: function (id) { return { id: id, name: 'Album', artists: 'Ann', release_date: '2024-05-01', cover_url: 'https://i/b', tracks: [{ id: 't1', name: 'One' }] }; },
          getArtist: function (id) { return { id: id, name: 'Ann', top_tracks: [track(1)], albums: [{ id: 'b1', name: 'Album', album_type: 'single' }] }; },
          getPlaylist: function () { return null; },
          getHomeFeed: function () { return { success: true, sections: [{ title: 'New', items: [{ id: 't9', name: 'Nine', type: 'track' }, { id: 'b2', name: 'B', type: 'album' }] }, { title: 'Empty', items: [] }] }; },
          fetchLyrics: function () { return { lines: [{ startTimeMs: 61500, words: 'La' }], plainLyrics: '' }; },
          download: function (id, q, path, cb, o) {
            if (id === 'gate') { var g = fetch('https://api.zarz.moe/v1/dl/cobalt', { method: 'POST', body: '{}' }); return { success: false, error_message: 'gate ' + g.ok + ' ' + g.error }; }
            if (id === 'parts') { var r = http.get('https://site/hls.m3u8', { 'User-Agent': 'U' }); var d = file.downloadSegments([{ url: 'https://site/1.m4s' }], path, {}); return ffmpeg.convert(d.path, path).success ? { success: true } : { success: false }; }
            var first = file.download('https://site/refused.m4a', path, {}); if (first.success) return { success: true };
            var next = file.download('https://site/' + id + '-' + q + '.m4a', path, { headers: { Referer: 'https://site/' } }); return next.success ? { success: true } : { success: false, error_message: next.error }; }
        });"""
    private fun web(u: String): Pair<Int, String> = when { "search" in u -> 200 to """{"n":3}"""; "refused" in u || "gone" in u -> 403 to ""; "hls" in u -> 200 to "#EXTM3U\n#EXTINF:4,\n1.m4s\n#EXT-X-ENDLIST"; else -> 200 to "ID" }

    @Test fun asMusic() = runBlocking<Unit> {
        val s = source("soundcloud", site, web = ::web)
        val f = s.search("a b"); val t = f.tracks.single()
        assertEquals("Song 3", t.title); assertEquals("Ann", t.artist); assertEquals(3000, t.ms); assertEquals("https://i/3", t.art); assertTrue(t.keepable)
        assertEquals("https://site/search?q=a%20b", asked.first()["url"]!!.jsonPrimitive.content)
        assertEquals(listOf("Album", "Ann", "List 1"), (f.albums + f.artists + f.playlists).map { it.name })
        // What it keeps of its own is there at its next call.
        assertEquals("List 2", s.search("a").playlists.single().name)
        val album = s.page(f.albums.single()); assertEquals(2024, album.year); assertEquals(listOf("One", "Ann", "Album", "https://i/b"), album.tracks.single().let { listOf(it.title, it.artist, it.album, it.art) })
        assertEquals(MusicKind.Album, s.page(f.artists.single()).albums.single().kind)
        assertFailsWith<MusicError> { s.page(f.playlists.single()) }
        val row = s.home().single(); assertEquals("Nine", row.tracks.single().title); assertEquals(MusicKind.Album, row.items.single().kind)
        assertEquals("[01:01.50]La", s.lyrics(t))
        // The first address is refused: the next, with what it is asked with.
        val st = s.stream(t); assertEquals("https://site/t3-best.m4a", st.url); assertEquals("https://site/", st.headers["Referer"])
        assertEquals("https://site/hls.m3u8", s.stream(t.copy(id = "parts")).url)
        assertEquals("HTTP 403", assertFailsWith<MusicError> { s.stream(t.copy(id = "gone")) }.message)
    }

    /** A catalogue as Spotify's: listed, a link of its own opened, its songs played and downloaded from another source; its own download is never run. */
    @Test fun catalogue() = runBlocking<Unit> {
        val listing = """{"name":"x","version":"1","type":["metadata_provider","download_provider"],"signedSession":{"baseUrl":"https://api.zarz.moe/v2"},"urlHandler":{"patterns":["list.example"]},"searchBehavior":{"filters":[{"id":"songs"}]}}"""
        val code = """registerExtension({ initialize: function () {},
          customSearch: function (q, o) { return o.filter === 'songs' ? [{ id: 's1', name: 'Harbour', artists: 'Ann', duration_ms: 200000, item_type: 'track' }] : [{ id: 'b1', name: 'Pier', item_type: 'album' }]; },
          handleUrl: function (u) { return { type: 'playlist', name: 'Mine', tracks: [{ id: 's1', name: 'Harbour', artists: 'Ann' }] }; },
          download: function () { http.get('https://api.zarz.moe/v2/dl'); return { success: true }; } });"""
        val other = Other("one", listOf(Song("9", "Harbour (Live)", "one", "Ann", ms = 200_000), Song("8", "Harbour", "one", "Ann", ms = 0, keepable = true), Song("7", "Harbour", "one", "Ann", ms = 201_000, keepable = true)))
        val s = source("spotify-web", code, manifest = listing, finder = SongFinder { listOf(other) }) { 200 to "" }
        val f = s.search("harbour"); val t = f.tracks.single(); assertEquals("Pier", f.albums.single().name)
        assertEquals("one:7", s.stream(t).url); assertEquals("one:7", s.keep(t)!!.url); assertEquals(listOf("Ann Harbour"), other.sought)
        val l = s.search("https://www.list.example/playlist/abc?si=1"); assertEquals("abc", l.playlists.single().id); assertEquals("Mine", l.playlists.single().name); assertEquals(1, l.tracks.size)
        assertTrue(s.search("https://notlist.example/playlist/abc").empty); assertTrue(asked.isEmpty())
        assertFailsWith<MusicError> { s.stream(t.copy(id = "s2", title = "Another")) }
    }
    /** A source that has [songs] and plays them, but for those in [broken]. */
    private class Other(override val id: String, val songs: List<Song>, override val playsFirst: Int = 2, override val catalogue: Boolean = false, val broken: Set<String> = emptySet()) : MusicSource {
        override val name = id; val sought = ArrayList<String>()
        override suspend fun home() = emptyList<MusicShelf>()
        override suspend fun search(query: String): MusicFound { sought += query; return MusicFound(songs) }
        override suspend fun page(item: MusicItem) = MusicPage(item, songs)
        override suspend fun stream(t: Song) = if (t.id in broken) throw MusicError("gone") else MusicStream("$id:${t.id}")
        override suspend fun keep(t: Song) = stream(t)
    }

    /** The person's own first, whatever the order; one that fails gives way to the next; a catalogue isn't asked for another's. */
    @Test fun foundInOrder() = runBlocking<Unit> {
        fun s(id: String, of: String) = Song(id, "Harbour", of, "Ann", ms = 200_000)
        val t = s("x", "spotify"); val web = Other("web", listOf(s("1", "web"))); val lists = Other("lists", listOf(s("2", "lists")), 0, true)
        assertEquals("home:3", SongFinder { listOf(web, lists, Other("home", listOf(s("3", "home")), 0)) }.stream(t).url); assertTrue(lists.sought.isEmpty())
        assertEquals("web:1", SongFinder { listOf(web, lists, Other("home", listOf(s("3", "home")), 0, broken = setOf("3"))) }.stream(t).url)
        // Downloaded only from where it may be.
        assertFailsWith<MusicError> { SongFinder { listOf(web) }.keep(t) }; assertFailsWith<MusicError> { SongFinder { listOf(lists) }.stream(t) }
    }

    /** What is the same song and what isn't. */
    @Test fun sameSongs() {
        fun same(a: String, by: String?, ms: Long, b: String, by2: String?, ms2: Long) = SongMatch.apart(Song("1", a, "a", by, ms = ms), Song("2", b, "b", by2, ms = ms2)) != null
        val m = 200_000L
        for ((a, b) in listOf("Faded" to "Faded", "Faded - Remastered 2011" to "Faded (2011 Remaster)", "Faded" to "Alan Walker - Faded (Official Video)", "Faded (feat. Iselin)" to "Faded", "Faded (Live at Oslo)" to "Faded - Live", "Faded (Inst.)" to "Faded (Instrumental)", "Faded (Tiësto Remix)" to "Faded - Tiesto Remix"))
            assertTrue(same(a, "Alan Walker", m, b, "Alan Walker, Iselin", m + 3000), "$a = $b")
        for ((a, b) in listOf("Faded" to "Faded (Live)", "Faded" to "Faded (Instrumental)", "Faded" to "Faded (Sped Up)", "Faded" to "Alone", "Faded (Tiësto Remix)" to "Faded (Slushii Remix)", "Faded" to "Faded (Karaoke Version)"))
            assertFalse(same(a, "Alan Walker", m, b, "Alan Walker", m), "$a ≠ $b")
        assertFalse(same("Faded", "Alan Walker", m, "Faded", "Alan Walker", m + 40_000)); assertFalse(same("Faded", "Alan Walker", m, "Faded", "Someone Else", m))
        assertTrue(same("Live and Let Die", "Wings", m, "Live And Let Die", "Wings", m)); assertTrue(same("Halo", "Beyoncé", m, "Halo", "Beyonce", 0))
        // Another script: by what is in brackets, or by a length as good as the same.
        assertTrue(same("좋은 날 (Good Day)", "아이유 (IU)", m, "Good Day", "IU", m)); assertTrue(same("좋은 날", "아이유", m, "좋은 날", "IU", m + 1000)); assertFalse(same("좋은 날", "아이유", m, "좋은 날", "IU", m + 6000))
        assertEquals("Faded Tiësto Remix", SongMatch.sought("Faded (Tiësto Remix)")); assertEquals("Faded", SongMatch.sought("Faded - Remastered 2011"))
    }

    /** The names two services give one song: an artist's title before the name, or both names in another script. */
    @Test fun otherNames() {
        fun s(t: String, by: String?, ms: Long) = Song(t, t, "a", by, ms = ms)
        fun got(w: Song, vararg f: Song) = SongMatch.best(w, f.toList()).map { it.title }
        val siti = s("Purnama Merindu", "Dato' Sri Siti Nurhaliza", 267_266)
        assertEquals(listOf("Purnama Merindu"), got(siti, s("Purnama Merindu", "Siti Nurhaliza", 268_000)))
        assertTrue(got(siti, s("Purnama Merindu", "Siti Nurhaliza", 280_000)).isEmpty()); assertTrue(got(siti, s("Purnama Merindu", "Siti Nurhaliza", 0)).isEmpty())
        assertTrue(got(s("Halo", "Queen", 200_000), s("Halo", "Queen Latifah", 200_000)).isEmpty())
        val sunny = s("Sunny Day", "Jay Chou", 269_747)
        assertEquals(listOf("晴天"), got(sunny, s("晴天", "周杰倫", 270_000), s("楓", "周杰倫", 270_000)))
        // Only the first answer, only as long as it, not live, and not by another whose name can be read.
        assertTrue(got(sunny, s("楓", "周杰倫", 278_000), s("晴天", "周杰倫", 270_000)).isEmpty()); assertTrue(got(sunny, s("晴天 (Live)", "周杰倫", 270_000)).isEmpty())
        assertTrue(got(sunny, s("晴天", "Someone", 270_000)).isEmpty()); assertTrue(got(sunny, s("晴天", "周杰倫", 0)).isEmpty()); assertTrue(got(sunny, s("Rainy Day", "周杰倫", 270_000)).isEmpty())
        // One found by its name goes before it.
        assertEquals(listOf("Sunny Day"), got(sunny, s("晴天", "周杰倫", 270_000), s("Sunny Day", "Jay Chou", 271_000)))
    }

    /** YouTube Music: its songs asked for alone and put first; where an address is refused further in, others are asked for at once, twice, and only then are all of them tried. */
    @Test fun wholeSongs() = runBlocking<Unit> {
        val listing = """{"name":"x","type":["metadata_provider","download_provider"],"searchBehavior":{"filters":[{"id":"tracks"}]}}"""
        val code = """var c = {}; registerExtension({ initialize: function () {},
          customSearch: function (q, o) { return o.filter === 'tracks' ? [{ id: 's1', name: 'Yellow', artists: 'Coldplay', duration_ms: 267000, item_type: 'track' }] : [{ id: 'v1', name: 'Yellow (Live)', artists: 'Coldplay', item_type: 'track' }, { id: 's1', name: 'Yellow', artists: 'Coldplay', item_type: 'track' }]; },
          download: function (id) { var n = c[id] = (c[id] || 0) + 1; var u = ['a', 'b'].map(function (x) { return 'https://r1.googlevideo.com/' + id + '-' + n + x + '?clen=4000000'; });
            for (var i = 0; i < u.length; i++) { var r = file.download(u[i], '/x', {}); if (r.success) return r; } return { success: false, error_message: 'All failed' }; } });"""
        val far = ArrayList<String>()
        val s = source("ytmusic-spotiflac", code, manifest = listing) { u -> val last = asked.last()["headers"]!!.jsonObject["Range"]!!.jsonPrimitive.content
            if (last == "bytes=0-1") 206 to "ab" else { far += last; (if ("one-1" in u || "two-1" in u || "two-2" in u || "two-3a" in u || "bad" in u) 403 else 206) to "ab" } }
        val f = s.search("Coldplay Yellow").tracks; assertEquals(listOf("s1", "v1"), f.map { it.id }); assertEquals(267_000, f.first().ms)
        assertEquals("https://r1.googlevideo.com/one-2a?clen=4000000", s.stream(f.first().copy(id = "one")).url); assertEquals(setOf("bytes=1500000-1500001"), far.toSet())
        assertEquals("https://r1.googlevideo.com/two-3b?clen=4000000", s.stream(f.first().copy(id = "two")).url)
        far.clear(); assertEquals("All failed", assertFailsWith<MusicError> { s.stream(f.first().copy(id = "bad")) }.message); assertEquals(4, far.size)
    }

    /** Mornye's own server is never asked. */
    @Test fun itsOwnServer() = runBlocking<Unit> {
        val s = source("ytmusic-spotiflac", site, web = ::web)
        assertEquals("gate false Not asked by Streamlah", assertFailsWith<MusicError> { s.stream(Song("gate", "G", s.id)) }.message)
        assertTrue(asked.none { "zarz" in it.toString() })
    }

    /** Jellyfin with the server under Media servers: signed in with nothing asked, the token never the script's, and no other place asked, nor anything changed there. */
    @Test fun jellyfin() = runBlocking<Unit> {
        val code = """registerExtension({ initialize: function (s) { this.s = s; return true; },
          customSearch: function (q) { var c = credentials.get('session');
            var r = http.get(this.s.server_url + '/Items?SearchTerm=' + q, { Authorization: 'MediaBrowser Token="' + c.token + '"' });
            var away = http.get('https://elsewhere.example/?t=' + c.token), near = http.get(this.s.server_url + '.elsewhere.example/'), change = http.delete(this.s.server_url + '/Items/1');
            return [{ id: 't1', name: [c.token, c.userId, c.key, r.ok, away.error, near.error, change.error].join('|'), item_type: 'track' }]; },
          download: function (id, q, path) { var c = credentials.get('session'); var d = file.download(this.s.server_url + '/Audio/' + id + '/stream?static=true&api_key=' + c.token, path, { headers: { 'X-Emby-Token': c.token } }); return { success: d.success }; } });"""
        val server = MediaServer("s1", ServerKind.Jellyfin, "Home", "http://192.168.1.5:8096/", "Ann", userId = "u1")
        val s = source("jellyfin", code, server) { 200 to "{}" }
        val no = "Only your own server is asked"
        assertEquals("streamlah-session|u1|http://192.168.1.5:8096|ann|true|$no|$no|$no", s.search("x").tracks.single().title)
        assertEquals(1, sent.size); assertEquals("MediaBrowser Token=\"REAL-TOKEN\"", sent[0].second["Authorization"]); assertTrue(asked.isEmpty())
        val st = s.stream(Song("t1", "T", s.id))
        assertEquals("http://192.168.1.5:8096/Audio/t1/stream?static=true&ApiKey=REAL-TOKEN", st.url); assertEquals(mapOf("Authorization" to "MediaBrowser Token=\"REAL-TOKEN\""), st.headers)
        assertFailsWith<MusicError> { source("jellyfin", code) { 200 to "{}" }.search("x") }
    }
}
