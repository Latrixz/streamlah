package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A title sent by link (TitleLinks.kt): what the link says and never says, where it opens on the other's device, and how it is sent on each kind of device. */
class TitleLinkTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val repo = "https://cs.example/repo.json"
    private val pages = mapOf(repo to """{"name":"CS Example","pluginLists":["https://cs.example/plugins.json"]}""",
        "https://cs.example/plugins.json" to """[{"internalName":"Naughty","name":"Naughty","url":"https://cs.example/n.cs3","version":1,"status":1,"language":"en","tvTypes":["NSFW"]}]""")
    private var answer = Answer(200, """{"code":"Q6QDH4"}""".encodeToByteArray()); private val sent = ArrayList<Pair<String, String?>>()
    private var copied: String? = null; private var shared: String? = null
    private fun store(tv: Boolean = false, phone: Boolean = false, seed: (Saved) -> Saved = { it }): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override val isTv get() = tv
            override val sharesText get() = phone
            override fun shareText(text: String): Boolean { if (phone) shared = text; return phone }
            override fun copy(text: String): Boolean { copied = text; return true }
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = pages[url] ?: throw Exception("HTTP 404")
            override suspend fun follow(url: String): Pair<String, String> = url to (pages[url] ?: throw Exception("HTTP 404"))
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { sent += url to body; return answer }
        }
        return Store(p, scope).also { s -> runBlocking { s.start().join() }; s.changeForTests(seed) }
    }
    private fun ext(name: String, plugin: String = name, from: String? = repo) = Installed(PluginInfo(plugin, plugin, "https://cs.example/k.cs3"), "/x/$plugin", listOf(Source(name, plugin)), from)
    private val drama = Title("Queen of Tears", "https://k.example/Drama/9", "Kisskh/Kisskh", "https://i.example/q.jpg", type = "AsianDrama", year = 2024)

    @Test fun codesAndLinks() {
        for (x in listOf("$ASSISTANT/title/Q6QDH4", "$ASSISTANT/title/q6qdh4/", "$ASSISTANT/title/Q6QDH4?fbclid=x", "streamlah://title?code=Q6QDH4")) assertEquals(Link(Gives.Title, "Q6QDH4"), parseLink(x), x)
        for (x in listOf("$ASSISTANT/title/", "$ASSISTANT/title/Q6QDH", "streamlah://title", "streamlah://title?code=../x")) assertNull(parseLink(x), x)
        assertEquals("Queen of Tears (2024)\n$ASSISTANT/title/Q6QDH4", TitleLinks.message(TitleLink("Queen of Tears", 2024), "Q6QDH4"))
    }

    @Test fun saysWhereItIs() {
        val s = store { it.copy(repos = listOf(Repo(repo, "CS")), installed = listOf(ext("Kisskh"))) }
        val l = s.titleLink(drama)
        assertEquals(TitleLink("Queen of Tears", 2024, "AsianDrama", "https://i.example/q.jpg", "https://k.example/Drama/9", "Kisskh", repo, "Kisskh"), l)
        // On another device the source is known by the same name, under whatever key it has there.
        val there = store { it.copy(installed = listOf(ext("Kisskh", "Other"), ext("Kisskh"))) }
        assertEquals("Kisskh/Kisskh", there.linkedHere(l)!!.source); assertEquals(drama.url, there.linkedHere(l)!!.url)
        assertNull(store().linkedHere(l))
        val film = Title("Dune", "movie/438631", TMDB, "https://image.tmdb.org/t/p/w342/x.jpg", type = "Movie", year = 2021)
        assertEquals(film, store().linkedHere(s.titleLink(film)))
    }

    @Test fun neverSaysWhatIsPrivate() {
        val s = store { it.copy(installed = listOf(ext("Kisskh", from = "https://cs.example/repo.json?token=abc")),
            servers = listOf(MediaServer("m", ServerKind.Jellyfin, "Home", "http://192.168.1.4:8096")),
            addons = listOf(Addon("https://a.example", "Films", catalogs = listOf(AddonCatalog("movie", "top", "Top")), resources = listOf(AddonResource("meta", listOf("movie")))))) }
        assertNull(s.titleLink(drama).repo); assertNull(s.titleLink(drama).plugin)
        // The person's own server: the name alone, to be looked for.
        val own = s.titleLink(Title("Dune", "item-77", "$SERVER_PLUGIN/Home", "http://192.168.1.4:8096/p.jpg?api_key=k", type = "Movie", year = 2021))
        assertEquals(TitleLink("Dune", 2021, "Movie"), own)
        // An add-on's: by its id; a poster from a place of the person's own (their key in its address) stays here.
        val on = s.sources.first { it.addon == "https://a.example" }.id
        val film = s.titleLink(Title("Dune", "movie|tt1160419", on, "https://api.ratingposterdb.com/my-key/imdb/poster-default/tt1160419.jpg", type = "Movie"))
        assertTrue(film.byId); assertNull(film.poster); assertNull(film.repo); assertEquals("movie|tt1160419", film.url); assertEquals(on, s.linkedHere(film)!!.source)
        for (t in listOf(Title("x", "/a.mkv", DIRECT), Title("x", "u", LIVE), drama.copy(type = "Live"), drama.copy(name = " "))) assertFalse(shareable(s, t), "$t")
        assertTrue(shareable(s, drama))
    }

    @Test fun followed() {
        val l = TitleLink("Queen of Tears", 2024, "AsianDrama", null, drama.url, "Kisskh", repo, "Kisskh")
        // Here: its page at once.
        val has = store { it.copy(installed = listOf(ext("Kisskh"))) }; val a = Nav(); showLinked(has, a, l)
        assertEquals(drama.url, (a.stack.single() as Screen.DetailsOf).title.url); assertNull(a.sheet)
        // Not here: asked first, installing said to be from where.
        val b = Nav(); showLinked(store(), b, l)
        assertTrue(b.stack.isEmpty()); assertEquals(listOf("Install Kisskh and open it", "Search every source"), b.sheet!!.actions.map { it.first }); assertTrue("cs.example" in b.sheet!!.note!!)
        // Nothing to install: looked for by its name.
        val c = Nav(); showLinked(store(), c, l.copy(repo = null, plugin = null))
        assertNull(c.sheet); assertEquals(Tab.Search, c.tab); assertEquals("Queen of Tears", c.query.text.toString())
    }

    @Test fun nsfwIsNotInstalledByLink() = runBlocking<Unit> {
        val s = store()
        assertEquals("Naughty is NSFW, so it isn't installed here", s.installForParty(TitleLink("X", url = "u", source = "Naughty", repo = repo, plugin = "Naughty").media(), guarded = true))
        assertTrue(s.saved.repos.isEmpty() && s.saved.installed.isEmpty())
    }

    @Test fun sentOnEachDevice() {
        val seed = { x: Saved -> x.copy(installed = listOf(ext("Kisskh"))) }; val said = "Queen of Tears (2024)\n$ASSISTANT/title/Q6QDH4"
        shareTitle(store(phone = true, seed = seed), Nav(), drama); assertEquals(said, shared); assertNull(copied)
        assertEquals("$ASSISTANT/title", sent.last().first); assertTrue("\"plugin\":\"Kisskh\"" in sent.last().second!!)
        val pc = store(seed = seed); shareTitle(pc, Nav(), drama); assertEquals(said, copied); assertEquals("Link copied", pc.notice)
        copied = null; val tv = Nav(); shareTitle(store(tv = true, seed = seed), tv, drama); assertNull(copied); assertNotNull(tv.sheet!!.head!!.art)
        answer = Answer(429, """{"error":"many"}""".encodeToByteArray()); val held = store(phone = true, seed = seed); shared = null; shareTitle(held, Nav(), drama)
        assertNull(shared); assertEquals("Too many links made from here. Try again in an hour", held.notice)
    }

    @Test fun read() = runBlocking<Unit> {
        val p = store().platform
        answer = Answer(200, """{"code":"Q6QDH4","v":1,"name":"Dune","type":"Movie","new":1}""".encodeToByteArray()); assertEquals(TitleLink("Dune", type = "Movie") to null, TitleLinks.read(p, "Q6QDH4"))
        assertEquals("$ASSISTANT/title/Q6QDH4.json", sent.last().first)
        answer = Answer(404, "{}".encodeToByteArray()); assertEquals("That link is over, or isn't whole. Ask for it again", TitleLinks.read(p, "Q6QDH4").second)
        answer = Answer(502, "<html>".encodeToByteArray()); assertEquals("The title can't be reached. Try again", TitleLinks.read(p, "Q6QDH4").second)
    }
}
