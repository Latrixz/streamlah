package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.*

/**
 * Home's Live TV row has its own channels alone (the owner: 20,000 to 30,000 channels read and fetched as the app opened are too
 * much for a TV box or a slow phone). Home fetches the feeds in order only until its row has what it shows, and keeps the row by
 * itself; every channel comes when Live TV's page (or its settings) opens.
 */
class LiveRowTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun list(name: String, n: Int) = "#EXTM3U\n" + (1..n).joinToString("") { "#EXTINF:-1,$name $it\nhttps://tv.example/$name/$it.m3u8\n" }
    private val pages = ConcurrentHashMap(mapOf(
        "https://tv.example/a.m3u" to list("A", 20),
        "https://tv.example/b.m3u" to list("B", 5),
        "https://tv.example/c.m3u" to list("C", 3),
    ))
    private val files = ConcurrentHashMap<String, String>()
    private val asked = ConcurrentHashMap<String, Int>()
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            // Playlists asked for (iptv-org's logos aside).
            override suspend fun fetch(url: String): String { if (url.endsWith(".m3u")) asked.merge(url, 1, Int::plus); return pages[url] ?: throw Exception("HTTP 404") }
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }
    private fun Store.lists() = setPlaylists { listOf(Playlist("https://tv.example/a.m3u", "A"), Playlist("https://tv.example/b.m3u", "B"), Playlist("https://tv.example/c.m3u", "C")) }
    private fun Store.settled() = runBlocking { delay(50); repeat(200) { if (!live.loading) return@runBlocking; delay(20) } }

    /** A playlist that gives an app it doesn't know an empty page (live40, on the iPhone): asked again as okhttp; empty still, it says so and what it had stays. */
    @Test fun anEmptyPlaylistIsAskedAgain() {
        val url = "https://tv.example/picky.m3u"; pages[url] = ""; var agent: String? = null; var gives = list("P", 4)
        val p = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String = pages[url] ?: throw Exception("HTTP 404")
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { agent = headers["User-Agent"]; return Answer(200, gives.encodeToByteArray()) }
        }
        val s = Store(p, scope).also { runBlocking { it.start().join() } }
        s.setPlaylists { listOf(Playlist(url, "Picky")) }
        s.live.start(); s.settled()
        assertEquals("okhttp/4.12.0", agent); assertEquals(4, s.live.channels.size); assertTrue(s.live.failed.isEmpty())
        gives = ""; s.live.reload(); s.settled()
        assertEquals(4, s.live.channels.size); assertEquals("Could not load Picky", s.live.failed[url])
    }

    /** A list whose addresses hold a cookie of some hours (JioTV's; Neko Daioh, Discord): the favourite is asked for again as it opens, and goes to its new address, on Home and in its group. */
    @Test fun aFavouriteWhoseAddressRanOutIsAskedAgain() {
        val url = "https://tv.example/jio.m3u"; val now = System.currentTimeMillis() / 1000
        // Each channel twice, as there: a DASH and an HLS of one name; the HLS has its cookie as a header.
        fun jio(exp: Long) = "#EXTM3U\n" + listOf("CN", "CN HD", "Hungama").joinToString("") { n -> val at = n.replace(" ", "")
            "#EXTINF:-1 group-title=\"Kids\",$n\nhttps://cdn.example/$at/index.mpd?__hdnea__=st=1~exp=$exp~acl=/*\n#EXTINF:-1 group-title=\"Kids\",$n\nhttps://cdn.example/$at.m3u8|Cookie=__hdnea__%3Dst%3D1~exp%3D$exp\n" }
        pages[url] = jio(now + 3600)
        val s = store(); s.setPlaylists { listOf(Playlist(url, "Jio")) }
        s.live.start(); s.settled()
        val fav = s.live.channels[2]; val hls = s.live.channels[3]; val g = s.live.newGroup("Mine", hls); s.live.toggleIn(FAVOURITES, fav)
        assertFalse(s.live.isWorn(fav)); asked.clear()
        assertSame(fav, runBlocking { s.live.fresh(fav) }); assertTrue(asked.isEmpty())
        // The next list, before the old one ran out: what is kept goes along.
        pages[url] = jio(now - 10); s.live.reload(); s.settled()
        val old = s.live.row().single(); assertEquals("CN HD", old.title.name); assertTrue("exp=${now - 10}" in old.title.url); assertTrue(s.live.isWorn(old))
        assertEquals(setOf(old.title.key, s.live.channels[3].title.key), s.saved.liveKept.keys); assertEquals(listOf(s.live.channels[3].title.key), s.prefs.liveGroups.single { it.id == g }.keys)
        // The app opened again, on Home: the row is as kept. Opened, the channel is the list's as it is now.
        val b = store(); b.live.startRow(); b.settled()
        val row = b.live.row().single(); assertEquals(old.title.key, row.title.key)
        pages[url] = jio(now + 7200)
        val got = runBlocking { b.live.fresh(row) }
        assertTrue("exp=${now + 7200}" in got.title.url && ".mpd" in got.title.url, got.title.url); assertEquals("CN HD", got.title.name)
        assertEquals(listOf(got.title.key), b.prefs.livePinned); assertEquals(got.title.key, b.live.row().single().title.key)
        assertTrue(".m3u8" in b.saved.liveKept[b.prefs.liveGroups.single { it.id == g }.keys.single()]!!.title.url)
        // No answer: as it was.
        pages.remove(url); val gone = got.copy(title = got.title.copy(url = got.title.url.replace("${now + 7200}", "${now - 5}")))
        assertSame(gone, runBlocking { b.live.fresh(gone) })
    }

    /** An extension's channel with all it plays in its address, as "Jio Tv +" has: the same by its name in its feed; in doubt none. */
    @Test fun sourcesChannelAtItsNewAddress() {
        fun ch(name: String, exp: Int, group: String = "Kids", feed: String = "jio") = Channel(Title(name, "https://list.example/[{\"url\":\"https://cdn.example/${name.hashCode()}.mpd\",\"cookie\":\"__hdnea__=st=1~exp=$exp~acl=/*\"}]", "p/Jio Tv +", null, null, "Live"), group, feed, "Jio Tv +")
        fun by(vararg c: Channel) = c.groupBy { it.title.name }
        val old = ch("CN HD+ English", 1798544065)
        assertEquals(1798544065000, runsOutAt(old.title.url)); assertEquals(1798544065000, runsOutAt("cookie\\u003dx~exp\\u003d1798544065~")); assertNull(runsOutAt("https://tv.example/1.m3u8?regexp=1798544065"))
        val new = ch("CN HD+ English", 1798565665)
        assertSame(new, sameNow(old, by(new, ch("CN HD+ Tamil", 1798565665))))
        assertNull(sameNow(old, by(ch("CN HD+ Tamil", 1798565665)))); assertNull(sameNow(old, by(ch("CN HD+ English", 1798565665, feed = "other"))))
        assertNull(sameNow(old, by(new, ch("CN HD+ English", 1798565666)))); assertSame(new, sameNow(old, by(new, ch("CN HD+ English", 1798565666, "Other"))))
        // One with a page of its own isn't taken for another by its name.
        val page = Channel(Title("News", "https://site.example/news-1", "p/S", null, null, "Live"), "", "s", "S")
        assertNull(sameNow(page, by(page.copy(title = page.title.copy(url = "https://site.example/news-2")))))
    }

    @Test fun homeFetchesOnlyWhatItsRowShows() {
        val s = store(); s.lists(); asked.clear()
        s.live.startRow(); s.settled()
        // The first playlist has the row's 15: the others aren't asked, and every channel isn't kept.
        assertEquals(listOf("https://tv.example/a.m3u"), asked.keys.toList())
        assertEquals((1..LIVE_ROW).map { "A $it" }, s.live.row().map { it.title.name })
        assertEquals(LIVE_ROW, s.live.channels.size)
        assertNull(files["live.json"]); assertNotNull(files["live-row.json"])

        // Next start: the kept row is shown, nothing fetched while it is a day old or less.
        asked.clear()
        val again = store(); again.live.startRow(); again.settled()
        assertTrue(asked.isEmpty()); assertEquals((1..LIVE_ROW).map { "A $it" }, again.live.row().map { it.title.name })
    }

    @Test fun aFavouriteFurtherOnIsFetchedForTheRow() {
        val s = store(); s.lists()
        val fav = parseM3u(list("C", 3), "https://tv.example/c.m3u", "C")[1].title.key
        s.setPrefs { it.copy(livePinned = listOf(fav)) }; asked.clear()
        s.live.startRow(); s.settled()
        // Favourites are the row: the feeds are read on until it is found, each kept channel of the others let go.
        assertEquals(listOf("C 2"), s.live.row().map { it.title.name })
        assertEquals(setOf("https://tv.example/a.m3u", "https://tv.example/b.m3u", "https://tv.example/c.m3u"), asked.keys)
        assertTrue(s.live.channels.size <= LIVE_ROW + 1)

        // A favourite added since (on another device, by sync): the kept row lacks it, so it is asked for again.
        val more = parseM3u(list("B", 5), "https://tv.example/b.m3u", "B")[0].title.key
        s.setPrefs { it.copy(livePinned = listOf(fav, more)) }; runBlocking { delay(500) }; asked.clear()
        val again = store(); again.live.startRow(); again.settled()
        assertTrue(asked.isNotEmpty()); assertEquals(listOf("C 2", "B 1"), again.live.row().map { it.title.name })
    }

    /** Arranged on a device without some of the favourites (their playlist not there, or gone from it): those stay, in their places. */
    @Test fun arrangingKeepsFavouritesNotHere() {
        assertEquals(listOf("c", "x", "a", "y", "b"), arrangedKeys(listOf("a", "x", "b", "y", "c"), listOf("c", "a", "b")))
        // Taken off the row: gone, the others kept.
        assertEquals(listOf("x", "c", "y"), arrangedKeys(listOf("a", "x", "c", "y"), listOf("c"), out = "a"))
        // No favourites yet: the row as arranged.
        assertEquals(listOf("b", "a"), arrangedKeys(emptyList(), listOf("b", "a")))
        val s = store(); s.lists()
        val a = parseM3u(list("A", 20), "https://tv.example/a.m3u", "A").map { it.title.key }
        val gone = "live/Playlist|https://tv.example/gone/1.m3u8"
        s.setPrefs { it.copy(livePinned = listOf(a[0], gone, a[1])) }
        s.live.start(); s.settled()
        assertEquals(listOf("A 1", "A 2"), s.live.row().map { it.title.name })
        s.live.arrange(listOf(a[1], a[0]))
        assertEquals(listOf(a[1], gone, a[0]), s.prefs.livePinned)
    }

    @Test fun liveTvsPageHasEveryChannel() {
        val s = store(); s.lists()
        s.live.startRow(); s.settled()
        assertEquals(LIVE_ROW, s.live.channels.size)
        // Live TV's page: every channel, kept for its next opening; Home's row the same as before.
        s.live.start(); s.settled()
        assertEquals(28, s.live.channels.size); assertNotNull(files["live.json"])
        assertEquals((1..LIVE_ROW).map { "A $it" }, s.live.row().map { it.title.name })
        // Home's refresh with every channel here asks for them all again, not the row alone.
        asked.clear(); s.live.reload(); s.settled()
        assertEquals(3, asked.size); assertEquals(28, s.live.channels.size)
    }

    /** The owner's live40, which lists other channels each time it is fetched: a favourite gone from it stays, by its name, and is asked for no more. */
    @Test fun aFavouriteGoneFromItsPlaylistStays() {
        val s = store(); s.lists(); s.live.start(); s.settled()
        val c = s.live.channels.first { it.title.name == "C 2" }; val a = s.live.channels.first { it.title.name == "A 1" }
        s.live.toggleIn(FAVOURITES, c); s.live.toggleIn(FAVOURITES, a)
        assertEquals(setOf(c.title.key, a.title.key), s.saved.liveKept.keys)
        pages["https://tv.example/c.m3u"] = "#EXTM3U\n#EXTINF:-1,Other\nhttps://tv.example/other.m3u8\n"
        s.live.reload(); s.settled()
        assertTrue(s.live.channels.none { it.title.name == "C 2" }); assertTrue(s.live.isGone(c)); assertFalse(s.live.isGone(a))
        assertEquals(listOf("C 2", "A 1"), s.live.row().map { it.title.name })
        s.live.page(null, null, "", s.live.favourites()).let { p -> assertEquals(listOf("C 2", "A 1"), p.shown.map { it.title.name }); assertEquals(setOf(c.title.key), p.gone); assertEquals(2, p.owned[FAVOURITES]) }

        // The next start: on Home at once, its playlists not all fetched to look for it.
        runBlocking { delay(500) }; asked.clear()
        val again = store(); again.live.startRow(); again.settled()
        assertEquals(listOf("C 2", "A 1"), again.live.row().map { it.title.name }); assertTrue(asked.isEmpty(), "$asked")
        // Its playlist turned off, or removed: hidden with it.
        again.setPrefs { it.copy(liveOff = setOf("https://tv.example/c.m3u")) }; assertEquals(listOf("A 1"), again.live.row().map { it.title.name })
        again.setPrefs { it.copy(liveOff = emptySet()) }; again.live.remove(again.saved.playlists[2]); assertEquals(listOf("A 1"), again.live.row().map { it.title.name })
        // Taken out of Favourites: not kept.
        s.live.toggleIn(FAVOURITES, c); assertEquals(setOf(a.title.key), s.saved.liveKept.keys); assertEquals(listOf("A 1"), s.live.row().map { it.title.name })
    }

    private fun Store.to(id: String) = runBlocking { withTimeout(5000) { while (saved.profile != id) { enter(id); delay(5) } } }
    /** Favourites are each profile's own (Akshay Sungat: the family's showed on their own profile too): so are groups and the row on Home, and a channel stays kept while another has it. */
    @Test fun eachProfileItsFavourites() {
        val s = store(); s.lists(); s.live.start(); s.settled()
        val c = s.live.channels.first { it.title.name == "C 2" }; val b = s.live.channels.first { it.title.name == "B 1" }
        s.live.toggleIn(FAVOURITES, c); s.setPrefs { it.copy(liveOff = setOf("x/y")) }
        s.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); runBlocking { withTimeout(3000) { while (s.profiles.size < 2) delay(5) } }
        val kid = s.profiles.first { it.name == "Kid" }.id; s.to(kid)
        // A new one has none: the first channels, not the other's favourites.
        assertTrue(s.prefs.livePinned.isEmpty()); assertEquals("A 1", s.live.row()[0].title.name); assertEquals(LIVE_ROW, s.live.row().size); assertEquals(setOf("x/y"), s.prefs.liveOff)
        s.live.toggleIn(FAVOURITES, b); s.live.newGroup("Mine", c); s.setPrefs { it.copy(liveHome = false) }
        s.live.deleteGroup(s.prefs.liveGroups.single().id)
        assertTrue(c.title.key in s.saved.liveKept)
        s.to(MAIN)
        assertEquals(listOf("C 2"), s.live.row().map { it.title.name }); assertTrue(s.prefs.liveGroups.isEmpty()); assertTrue(s.prefs.liveHome)
        // The next start, on Home's row alone: each its own there too, the one's channels never the first of the other's.
        runBlocking { delay(500) }
        val again = store(); again.live.startRow(); again.settled(); assertEquals(listOf("C 2"), again.live.row().map { it.title.name })
        again.to(kid); again.settled(); assertEquals(listOf("B 1"), again.live.row().map { it.title.name })
        again.live.toggleIn(FAVOURITES, b); assertEquals((1..LIVE_ROW).map { "A $it" }, again.live.row().map { it.title.name })
        again.to(MAIN); again.settled(); assertEquals(listOf("C 2"), again.live.row().map { it.title.name })
        // In a backup, each its own.
        val kept = runBlocking { parseBackup(again.backup())!!.saved }; assertEquals(listOf(c.title.key), kept.prefs.livePinned); assertTrue(kid in kept.ownLive)
        // One set for every profile, where the person chose that.
        again.setPrefs { it.copy(profileSettings = false) }; again.to(kid); assertEquals(listOf(c.title.key), again.prefs.livePinned)
    }
    /** From a version with one set for all: each profile starts with it, and goes its own way. */
    @Test fun oneSetForAllComesApart() {
        val s = store(); s.changeForTests { it.copy(profiles = listOf(Profile(MAIN, "Me"), Profile("kid", "Kid")), prefs = it.prefs.copy(livePinned = listOf("live|x"))) }
        runBlocking { s.setPrefs { it.copy(speeds = Speeds()) }; delay(500) }
        val now = store(); now.setPrefs { it.copy(livePinned = emptyList()) }
        now.to("kid"); assertEquals(listOf("live|x"), now.prefs.livePinned); now.to(MAIN); assertTrue(now.prefs.livePinned.isEmpty())
    }
    /** A source's channel plays at once where it has one thing to play; its page opens where there is more to choose. */
    @Test fun aSourcesChannelPlays() {
        val t = Title("Colors HD", "https://x.example/7", "jio/JioTV", "logo", null, "Live")
        fun d(data: String?, n: Int = 0, type: String? = "Live") = Details(t.copy(url = "https://x.example/seven", type = type), null, null, emptyList(), null, data, (1..n).map { Episode("E$it", null, it, "e$it", null, null, null) }, emptyList())
        val p = channelPlay(t, d("data", type = "Movie"))!!
        assertEquals("data", p.episodes.single().data); assertEquals("Live", p.title.type); assertEquals(t.url, p.title.url); assertEquals("Colors HD", p.episodes.single().name)
        assertEquals("e1", channelPlay(t, d(null, 1))!!.episodes.single().data)
        assertNull(channelPlay(t, d(null, 3))); assertNull(channelPlay(t, d(null))); assertNull(channelPlay(t, d("data", type = OWN_PLAY)))
    }

    /** One gone before channels were kept: known by its address alone, in Favourites on Live TV's page, and on Home once the person names it. */
    @Test fun aFavouriteKnownByItsAddressIsNamed() {
        val s = store(); s.lists(); val gone = "live/Playlist|{\"url\":\"http://tv.example/me/1891\",\"kind\":\"M3U8\"}"
        val a = parseM3u(list("A", 20), "https://tv.example/a.m3u", "A")[0].title.key
        s.setPrefs { it.copy(livePinned = listOf(a, gone)) }; s.live.start(); s.settled()
        assertEquals(listOf("A 1"), s.live.row().map { it.title.name })
        val bare = s.live.page(null, null, "", s.live.favourites()).also { assertEquals(2, it.owned[FAVOURITES]) }.shown[1]
        assertEquals("1891", bare.title.name); assertEquals(gone, bare.title.key); assertTrue(bare.plays); assertTrue(s.live.isGone(bare))
        // Put in a group too, it is still not taken for one that is known.
        val id = s.live.newGroup("Films", bare); assertFalse(gone in s.saved.liveKept)
        s.live.rename(bare, " HBO Family "); assertEquals(listOf("A 1", "HBO Family"), s.live.row().map { it.title.name })
        s.live.toggleIn(FAVOURITES, bare); assertTrue(gone in s.saved.liveKept); s.live.deleteGroup(id); assertFalse(gone in s.saved.liveKept)
    }

    /** A channel that doesn't play is found in the playlists under another address; never another country's of the same name. */
    @Test fun theSameChannelElsewhere() {
        fun ch(name: String, guide: String? = null, url: String = "https://x.example/$name") = Channel(Title(name, url, LIVE, null, null, "Live"), "", "f", "F", guide)
        assertTrue(sameChannel(ch("HBO Family"), ch("HBO Family HD"))); assertTrue(sameChannel(ch("Channel 5 HD", "Ch.5.(HD).sg"), ch("Channel 5 (Singapore) (720p)", "Channel5.sg@SD")))
        assertFalse(sameChannel(ch("Channel 5", "Channel5.uk"), ch("Channel 5", "Channel5.sg"))); assertFalse(sameChannel(ch("Channel 5"), ch("Channel 5 (Singapore)")))
        assertTrue(sameChannel(ch("CNA (1080p) [Geo-blocked]"), ch("CNA"))); assertFalse(sameChannel(ch("HBO"), ch("HBO Family"))); assertFalse(sameChannel(ch("A", "102"), ch("B", "102")))
        pages["https://tv.example/b.m3u"] = "#EXTM3U\n#EXTINF:-1,HBO Family\nhttps://tv.example/old.m3u8\n"
        val s = store(); s.lists(); s.live.start(); s.settled()
        val hbo = s.live.channels.first { it.title.name == "HBO Family" }; s.live.toggleIn(FAVOURITES, hbo)
        pages["https://tv.example/b.m3u"] = "#EXTM3U\n#EXTINF:-1,HBO Family HD\nhttps://tv.example/new.m3u8\n"
        runBlocking { delay(500) }
        // Every channel here, and Home's row alone: its playlist is asked.
        for (home in listOf(false, true)) {
            val x = if (home) store().also { it.live.startRow() } else s.also { it.live.reload() }; x.settled()
            val own = runBlocking { x.links(hbo.title, hbo.title.url) }; assertEquals(listOf("https://tv.example/old.m3u8"), own.links.map { it.url }); assertTrue(own.more)
            assertEquals(listOf("HBO Family HD · B" to "https://tv.example/new.m3u8"), runBlocking { x.others(hbo.title, hbo.title.url) }.links.map { it.name to it.url })
        }
    }
}
