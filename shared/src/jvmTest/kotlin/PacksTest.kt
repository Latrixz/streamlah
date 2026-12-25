package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

/** Shared sets (Settings, Share setup): what goes in one, its links and codes, and StreamLah Assistant's answers. */
class PacksTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Test fun codesAndLinks() {
        assertEquals("ABC234", packCode("abc 234")); assertEquals("ABC234", packCode("$ASSISTANT/pack/ABC234")); assertEquals("ABC234", packCode("streamlah://pack?code=abc-234"))
        assertNull(packCode("csasian")); assertNull(packCode("ABC10O")); assertNull(packCode(""))
        assertEquals(Link(Gives.Pack, "ABC234"), parseLink("streamlah://pack?code=ABC234"))
        assertEquals(Link(Gives.Pack, "Q6QDH4"), parseLink("$ASSISTANT/pack/Q6QDH4"))
        assertNull(parseLink("streamlah://pack?code=nope")); assertNull(parseLink("$ASSISTANT/pack/"))
        // A party's page is still a party's.
        assertEquals(Gives.Party, parseLink("$ASSISTANT/party/Q6QDH4")?.gives)
        assertEquals("$ASSISTANT/pack/Q6QDH4", Packs.link("Q6QDH4"))
    }

    @Test fun keysAreLeftOut() {
        for (u in listOf("https://torrentio.strem.fun/realdebrid=ABC123|sort=size/manifest.json", "https://aio.example/stremio/0b6a7c1e-2f3d-4e5a-9b8c-7d6e5f4a3b2c/eyJhbGciOiJIUzI1NiJ9xYz12AbCdEfGh/manifest.json",
            "http://iptv.example/get.php?username=me&password=secret&type=m3u", "https://me:pw@host.example/list.m3u", "https://comet.example/eyJpbmRleGVycyI6WyJiaXRzZWFyY2giXSwiZGVicmlkU2VydmljZSI6InJlYWxkZWJyaWQifQ==/manifest.json"))
            assertTrue(mayHoldKeys(u), u)
        for (u in listOf("https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json", "https://raw.githubusercontent.com/someone/cloudstream-extensions-multilingual/builds/repo.json",
            "https://v3-cinemeta.strem.io/manifest.json", "https://torrentio.strem.fun/manifest.json", "https://iptv-org.github.io/iptv/index.m3u", "https://keiyoushi.github.io/extensions/index.min.json"))
            assertFalse(mayHoldKeys(u), u)
    }

    private val repo = Repo("https://r.example/repo.json", "Asian", plugins = listOf(PluginInfo("Kisskh", "Kisskh", "https://r.example/k.cs3"), PluginInfo("Dramacool", "Dramacool", "https://r.example/d.cs3")))
    private val manga = Repo("https://m.example/index.min.json", "Keiyoushi", manga = true)
    private val saved = Saved(
        repos = listOf(repo, manga),
        installed = listOf(Installed(PluginInfo("Kisskh", "Kisskh", "u"), "/k", repo = repo.url)),
        addons = listOf(Addon("https://v3-cinemeta.strem.io", "Cinemeta"), Addon("https://torrentio.strem.fun/realdebrid=KEY", "Torrentio RD")),
        playlists = listOf(Playlist("https://iptv-org.github.io/iptv/index.m3u", "iptv-org"), Playlist("kept:playlist-1.m3u", "Mine")),
    )

    @Test fun whatIsShared() {
        val p = saved.pack { r -> saved.installed.filter { it.repo == r.url } }
        assertEquals(listOf("CloudStream", "Manga"), p.lists.map { it.kind })
        assertEquals(listOf(PackName("Kisskh", "Kisskh")), p.lists[0].plugins, "only what is installed from it")
        assertEquals(listOf("https://iptv-org.github.io/iptv/index.m3u"), p.live.map { it.url }, "a playlist kept from a file has no address to share")
        assertEquals("https://v3-cinemeta.strem.io/manifest.json", p.addons[0].url)
        // At first: everything but the add-on that holds a key.
        val first = p.shareFirst()
        assertTrue(packAddonKey("https://torrentio.strem.fun/realdebrid=KEY/manifest.json") !in first)
        val shared = p.chosen(first)
        assertEquals(1, shared.addons.size); assertEquals(2, shared.lists.size); assertEquals(1, shared.live.size)
        assertEquals("3 lists, 2 extensions", shared.says)
        // A list chosen without its extensions goes as a list alone; one not chosen takes its extensions with it.
        val some = p.chosen(setOf(packListKey(repo.url), packExtensionKey(manga.url, "x")))
        assertEquals(listOf(repo.url), some.lists.map { it.url }); assertTrue(some.lists[0].plugins.isEmpty())
        assertTrue(p.chosen(emptySet()).empty)
    }

    /** A set opened where its lists are here but their extensions aren't (Discord, Du5ht: his own set, to have them back; Install was greyed out). */
    @Test fun extensionsOfAListHere() {
        val names = listOf("a", "b", "c").map { PackName(it, it) }
        val p = Pack(lists = listOf(PackItem("L", plugins = names), PackItem("N", plugins = names), PackItem("Whole", plugins = names)), music = listOf(PackItem("M", plugins = names)))
        fun x(l: String, i: String) = packExtensionKey(l, i)
        val has = setOf(packListKey("L"), x("L", "a"), packMusicKey("M"), packMusicSourceKey("M", "a"), packListKey("Whole")) + names.map { x("Whole", it.id) }
        val first = p.keys - has
        val add = p.toAdd(first, has)
        assertEquals(mapOf("L" to listOf("b", "c"), "N" to listOf("a", "b", "c")), add.lists.associate { l -> l.url to l.plugins.map { it.id } }, "one with nothing left to add stays out")
        assertEquals(listOf("b", "c"), add.music.single().plugins.map { it.id })
        assertTrue(p.toAdd(p.keys, p.keys).empty)
        // A list here is ticked while any of the rest is, and its tick takes them all off and puts them back.
        val l = names.map { x("L", it.id) }
        assertTrue(listOn(first, packListKey("L"), l, has))
        val off = toggled(first, packListKey("L"), l, has)
        assertFalse(listOn(off, packListKey("L"), l, has)); assertEquals(listOf("N"), p.toAdd(off, has).lists.map { it.url })
        assertEquals(add, p.toAdd(toggled(off, packListKey("L"), l, has), has))
        // One not here goes by its own tick, as before.
        assertEquals(listOf("L"), p.toAdd(toggled(first, packListKey("N"), names.map { x("N", it.id) }, has), has).lists.map { it.url })
    }

    @Test fun websitesGoWithTheirMap() = runBlocking<Unit> {
        val map = SiteMap(search = "https://cinezo.example/search?q={q}", rows = listOf(SiteRow("Films", "https://cinezo.example/movies", listOf(SiteRow("Action", "https://cinezo.example/genre/action"), SiteRow("x", "javascript:x"))), SiteRow("bad", "data:x")),
            works = true, popups = true, kind = "Movie")
        val mine = saved.copy(servers = listOf(MediaServer("site-1", ServerKind.Website, "cinezo.example", "https://cinezo.example/", site = map, label = "Cinezo"), MediaServer("j", ServerKind.Jellyfin, "Home", "http://192.168.1.2:8096", "me")))
        val p = mine.pack { emptyList() }
        assertEquals(listOf("https://cinezo.example/"), p.websites.map { it.url }, "a website, never a media server")
        assertEquals("Cinezo", p.websites[0].name); assertFalse(p.websites[0].site!!.popups, "pop-ups let through stay the person's")
        assertTrue(packSiteKey("https://cinezo.example/") in p.shareFirst())
        assertEquals("1 website", Pack(websites = p.websites).says)
        assertTrue(p.chosen(setOf(packSiteKey("https://cinezo.example/"))).let { it.websites.size == 1 && it.lists.isEmpty() })
        // Taken: kept with its map (web addresses only), not looked at again; a second time it is here already.
        val taken = map.taken()
        assertEquals(listOf("https://cinezo.example/movies"), taken.rows.map { it.url }); assertEquals(1, taken.rows[0].choices.size); assertFalse(taken.popups)
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val store = Store(object : Platform by real { override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {} }, scope)
        store.start().join()
        val shared = Json.decodeFromString<Pack>(Json.encodeToString(Pack(websites = p.websites)))
        assertTrue(packSiteKey("https://cinezo.example/") !in store.packHas(shared))
        assertEquals("Added 1 website", store.takePack(shared))
        val got = store.saved.servers.single { it.kind == ServerKind.Website }
        assertEquals("Cinezo", got.shown); assertEquals("https://cinezo.example/search?q={q}", got.site?.search); assertTrue(got.site!!.works)
        assertTrue(packSiteKey("https://cinezo.example/") in store.packHas(shared))
        assertEquals("They are already here", store.takePack(shared))
    }

    /** Settings go in a set by their parts: never what is private or the device's, in whatever a set says it has; and they can be had back. */
    @Test fun settingsInASet() = runBlocking<Unit> {
        val fields = Json { encodeDefaults = true; explicitNulls = true }.encodeToJsonElement(Prefs.serializer(), Prefs()).let { it as kotlinx.serialization.json.JsonObject }.keys
        val shared = SetupLine.entries.flatMap { it.fields }
        assertEquals(emptySet(), shared.toSet() - fields, "a line names a setting that isn't there"); assertEquals(shared.size, shared.toSet().size, "a setting in two lines")
        for (never in listOf("adult", "spaceLine", "aiPrompt", "playFirst", "proxy", "dnsUrl", "directory", "placed", "deviceNames", "readingOf", "watchOrder", "homeMix", "catalogs")) assertTrue(never !in shared, never)
        val own = OwnTheme(id = "mine", name = "Mine", base = 0x101010, accent = 0xFF8800)
        val his = Prefs().copy(room = Room.Custom, theme = own, themes = listOf(own), accent = Accent.entries.last(), speeds = Speeds(films = 1.5f), bookSize = 24, homeOff = setOf(HomePart.entries.first()), language = "ta", aiPrompt = "secret words", subtitleLang = "Thai")
        val set = setupOf(his)
        assertFalse("secret words" in set.toString())
        // What the Assistant's page takes of a set's settings.
        assertTrue(set.toString().length < 16 * 1024, "${set.toString().length}"); assertFalse("://" in set.toString())
        val keep = OwnTheme(id = "hers", name = "Hers", base = 0x202020, accent = 0x00FF88)
        val hers = Prefs().copy(themes = listOf(keep), aiPrompt = "hers", bookSize = 18)
        // Through the link and back, all but the language and the novels'.
        val came = Json.decodeFromString<Pack>(Json.encodeToString(Pack(settings = set))).chosen(SetupLine.entries.filter { it != SetupLine.Language && it != SetupLine.Novels }.mapTo(HashSet()) { it.id })
        assertEquals(SetupLine.entries.size - 2, came.setup.size); assertFalse(came.empty)
        val now = withSetup(hers, came.settings)
        assertEquals(Room.Custom, now.room); assertEquals("Mine", now.theme?.name); assertEquals(1.5f, now.speeds.films); assertEquals("Thai", now.subtitleLang); assertEquals(his.homeOff, now.homeOff)
        assertEquals(hers.bookSize, now.bookSize); assertEquals(hers.language, now.language); assertEquals("hers", now.aiPrompt)
        assertEquals(setOf("Hers", "Mine"), now.themes.map { it.name }.toSet(), "her own themes stay beside his")
        assertEquals(hers, withoutSetup(now, hers, came.setup))
        // A set that says more than a line has, or in a way not known: only what is a line's is taken, and the rest of it goes on.
        fun o(s: String) = Json.parseToJsonElement(s) as kotlinx.serialization.json.JsonObject
        val odd = withSetup(hers, mapOf("playing" to o("""{"speed":1.25,"adult":true,"aiPrompt":"his"}"""), "novels" to o("""{"bookSize":"big"}"""), "later" to o("""{"adult":true}""")))
        assertEquals(1.25f, odd.speeds.films); assertEquals(hers.adult, odd.adult); assertEquals("hers", odd.aiPrompt); assertEquals(18, odd.bookSize)
        // At first everything but the app's language, which a friend may not read.
        val first = Pack(settings = set).shareFirst(); assertTrue(SetupLine.Language.id !in first); assertTrue(SetupLine.Colours.id in first)
        // Taken into a profile, and back.
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val store = Store(object : Platform by real { override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {} }, scope)
        store.start().join(); val was = store.prefs
        store.takePack(came.copy(code = "Q6QDH4")); assertEquals(1.5f, store.prefs.speeds.films); assertEquals("Q6QDH4", store.setupBack?.code)
        store.putSetupBack(); assertEquals(was.speeds.films, store.prefs.speeds.films); assertEquals(was.room, store.prefs.room); assertNull(store.setupBack)
    }

    /** By category: an extension of any list with its list, one by one, and the list gone with its last. */
    @Test fun byCategory() {
        val p = Pack(lists = listOf(PackItem("https://a.example/repo.json", "CS Asian", "CloudStream", listOf(PackName("Kisskh", "Kisskh"), PackName("ShortMax", "ShortMax"), PackName("DramaBox", "DramaBox"))), PackItem("https://b.example/repo.json", "Books", "CloudStream", listOf(PackName("Tokybook", "Tokybook")))),
            addons = listOf(PackItem("https://v3-cinemeta.strem.io/manifest.json", "Cinemeta")))
        fun k(l: String, x: String) = packExtensionKey("https://$l.example/repo.json", x)
        val lines = p.lines(mapOf(k("a", "ShortMax") to setOf(Media.Shorts), k("a", "DramaBox") to setOf(Media.Shorts), k("a", "Kisskh") to setOf(Media.Films), k("b", "Tokybook") to setOf(Media.Audiobooks)))
        assertEquals(listOf("Kisskh", "ShortMax", "DramaBox", "Tokybook"), lines.map { it.name }, "what is in no category isn't here"); assertEquals("CS Asian", lines[1].from)
        val shorts = lines.filter { Media.Shorts in it.media }
        val on = shorts.fold(emptySet<String>()) { c, l -> withLine(c, l, true, lines) }
        assertEquals(listOf("ShortMax", "DramaBox"), p.chosen(on).lists.single().plugins.map { it.name })
        assertEquals("1 list, 2 extensions", p.chosen(on).says)
        val one = withLine(on, shorts[0], false, lines); assertTrue(packListKey("https://a.example/repo.json") in one)
        assertEquals(emptySet(), withLine(one, shorts[1], false, lines), "the list goes with its last")
    }

    @Test fun madeAndRead() = runBlocking<Unit> {
        var answer = Answer(200, """{"code":"Q6QDH4","link":"x"}""".encodeToByteArray()); val sent = ArrayList<Pair<String, String?>>()
        val net = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { sent += url to body; return answer }
        }
        val p = Pack("Family", lists = listOf(PackItem("https://r.example/repo.json", "Asian", "CloudStream", listOf(PackName("Kisskh", "Kisskh")))))
        assertEquals("Q6QDH4" to null, Packs.make(net, p))
        assertEquals("$ASSISTANT/pack", sent.last().first)
        val body = sent.last().second!!
        assertTrue("\"Kisskh\"" in body && "\"code\"" !in body, body)
        answer = Answer(429, """{"error":"many"}""".encodeToByteArray()); assertEquals(null to "Too many links made from here. Try again in an hour", Packs.make(net, p))
        answer = Answer(502, "<html>".encodeToByteArray()); assertEquals(null to "The link couldn't be made. Try again", Packs.make(net, p))
        // Read: what the Assistant keeps, with its code.
        answer = Answer(200, """{"code":"Q6QDH4","v":1,"name":"Family","lists":[{"url":"https://r.example/repo.json","name":"Asian","kind":"CloudStream","plugins":[{"id":"Kisskh","name":"Kisskh"}]}],"addons":[],"nuvio":[],"music":[],"live":[]}""".encodeToByteArray())
        val (got, why) = Packs.read(net, "Q6QDH4")
        assertNull(why); assertEquals("Family", got!!.name); assertEquals("Kisskh", got.lists[0].plugins[0].id); assertEquals("$ASSISTANT/pack/Q6QDH4.json", sent.last().first)
        answer = Answer(404, """{"error":"gone"}""".encodeToByteArray()); assertEquals(null to "That code wasn't found. Check it and try again", Packs.read(net, "Q6QDH4"))
        answer = Answer(200, "{}".encodeToByteArray()); assertEquals(null to "The set can't be reached. Try again", Packs.read(net, "Q6QDH4"))
        assertTrue(Packs.message(p, "Q6QDH4").endsWith("\n$ASSISTANT/pack/Q6QDH4"))
    }
}
