package com.streamlah

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

/**
 * Tsundoku's novel extensions (GitHub issue 25: NovelSourcery's list): Mihon's kind, run by the manga host, their titles
 * novels read in the novel reader, their lists with the novels' ones. The host's side: engine-manga-jvm's NovelJvmTest.
 */
class TsundokuTest {
    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject
    /** As the host reads NovelSourcery's index.pb ([Index]), with one of Mihon's manga beside for contrast. */
    private val list = MangaParts.repo("https://raw.githubusercontent.com/novelsourcery/extensions/repo/index.pb", obj("""{"name":"NovelSourcery","extensions":[
        {"novel":true,"name":"Baka-Tsuki","package":"eu.kanade.tachiyomi.novelextension.en.bakatsuki","apk":"b.apk","jar":"b.jar","lang":"en","versionName":"1.6.10","sites":["https://www.baka-tsuki.org"]},
        {"name":"Royal Road","package":"eu.kanade.tachiyomi.novelextension.en.royalroad","apk":"r.apk","jar":"r.jar","lang":"en","versionName":"1.6.3"}]}"""))
    private val manga = MangaParts.repo("https://m/index.pb", obj("""{"name":"Keiyoushi","extensions":[
        {"name":"MangaDex","package":"eu.kanade.tachiyomi.extension.all.mangadex","apk":"d.apk","jar":"d.jar","lang":"all","versionName":"1.4.5"}]}"""))
    /** As the host answers "load" for one of them. */
    private val loaded = obj("""{"name":"Baka-Tsuki","package":"eu.kanade.tachiyomi.novelextension.en.bakatsuki","novel":true,
        "sources":[{"id":"2390732695802024531","name":"Baka-Tsuki","lang":"en","latest":true,"baseUrl":"https://www.baka-tsuki.org","novel":true}]}""")

    @Test fun novelsOfMihonsKind() {
        assertTrue(list.manga && !list.anime && !list.novel && list.hostNovel, "a list of Mihon's kind, of novels")
        assertEquals(listOf(listOf(NovelParts.KIND)), list.plugins.map { it.tvTypes }.distinct(), "known by its package too, where the list doesn't say")
        assertTrue(list.plugins.all { it.hostNovel && it.jar != null })
        assertFalse(manga.hostNovel); assertFalse(manga.plugins[0].hostNovel); assertEquals(listOf(MangaParts.KIND), manga.plugins[0].tvTypes)
        // Shared in a pack, it is said to be novels (issue 28); Mihon's own stays manga.
        assertEquals(Kind.Novels, kindOfList(list)); assertEquals(Kind.Manga, kindOfList(manga))

        val source = MangaParts.sources(loaded, list.plugins[0].internalName, null, setOf("en")).single()
        assertTrue(source.hostNovel); assertEquals("2390732695802024531", source.manga); assertEquals(listOf(NovelParts.KIND), source.types)
        assertEquals(setOf(Media.Novels), source.mediaCan())
        // Its titles are novels: read in the novel reader, kept and synced as novels are.
        val t = MangaParts.title(obj("""{"title":"Amaryllis in the Ice Country","url":"Amaryllis_in_the_Ice_Country"}"""), source)!!
        assertEquals(NovelParts.KIND, t.type); assertTrue(t.read)
        val d = MangaParts.details(t, obj("""{"manga":{"title":"Amaryllis in the Ice Country","status":2},"chapters":[{"url":"Amaryllis_in_the_Ice_Country:Prologue","name":"Prologue","number":1.0}]}"""), source)
        assertEquals(NovelParts.KIND, d.title.type); assertEquals(1, d.episodes.size)
        assertEquals("Amaryllis_in_the_Ice_Country:Prologue", Json.parseToJsonElement(d.episodes[0].data!!).jsonObject["url"]!!.toString().trim('"'))
        // Explore asks it for novels, never for manga or videos.
        assertTrue(seeks(Title("Mother of Learning", "1", ANILIST, type = NovelParts.KIND), source))
        assertFalse(seeks(Title("One Piece", "2", ANILIST, type = MangaParts.KIND), source))
        assertFalse(seeks(Title("Dune", "3", TMDB, type = "Movie"), source))
        // A manga source of Mihon's stays one.
        val mangaSource = MangaParts.sources(obj("""{"sources":[{"id":"1","name":"MangaDex","lang":"en"}]}"""), manga.plugins[0].internalName, null, setOf("en")).single()
        assertFalse(mangaSource.hostNovel); assertEquals(MangaParts.KIND, MangaParts.title(obj("""{"title":"x","url":"y"}"""), mangaSource)!!.type)
    }

    /** In Discover, as LNReader's are: for novels, read in the reader. */
    @Test fun offeredAsNovels() {
        val offers = offersOf(listOf(ListRead(list.url, list.name, list)))
        assertEquals(2, offers.size)
        assertTrue(offers.all { it.eco == Ecosystem.Mihon && it.likeOf == Ecosystem.LNReader && it.mainly == Purpose.Novels })
        assertTrue(offersOf(listOf(ListRead(list.url, list.name, list)), reads = false).isEmpty(), "not where Mihon's can't run (Android 6 and 7)")
    }

    /** Tsundoku's own links to a list, and NovelSourcery's index.min.json (a stand-in for old apps), as its index.pb. */
    @Test fun addresses() {
        assertEquals(listAddresses("https://raw.githubusercontent.com/novelsourcery/extensions/repo/index.min.json"),
            listAddresses("tsundoku://add-repo?url=https%3A%2F%2Fraw.githubusercontent.com%2Fnovelsourcery%2Fextensions%2Frepo%2Findex.min.json"))
        assertEquals("https://raw.githubusercontent.com/novelsourcery/extensions/repo/index.pb", listAddresses("https://raw.githubusercontent.com/novelsourcery/extensions/repo/index.min.json").first())
        assertTrue(looksLikeAddress("tsundoku://add-repo?url=https://x/index.min.json"))
        assertEquals(Link(Gives.List, "https://raw.githubusercontent.com/novelsourcery/extensions/repo/index.min.json"),
            parseLink("tsundoku://add-repo?url=https%3A%2F%2Fraw.githubusercontent.com%2Fnovelsourcery%2Fextensions%2Frepo%2Findex.min.json"))
    }
}
