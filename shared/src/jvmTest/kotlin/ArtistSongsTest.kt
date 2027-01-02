package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** All of an artist's songs and who their fans also like: read as YouTube Music writes them, the right artist or none, each song once. */
class ArtistSongsTest {
    private val asked = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, String>>(); private var answers: (String, String) -> String = { _, _ -> "{}" }
    private val real get() = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), CoroutineScope(Dispatchers.Unconfined))
    private inner class P(r: Platform) : Platform by r { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked += url to body.orEmpty(); return Answer(200, answers(url, body.orEmpty()).encodeToByteArray()) } }
    private val nowhere = SongFinder { emptyList() }
    private fun tube(p: Platform = P(real)) = YouTubeRadio(p, nowhere) { error("") }

    private fun run(t: String, to: String? = null) = """{"text":"$t"${to?.let { ""","navigationEndpoint":{"browseEndpoint":{"browseId":"$it"}}""" }.orEmpty()}}"""
    private fun column(vararg runs: String) = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[${runs.joinToString(",")}]}}}"""
    private fun title(id: String, t: String) = """{"text":"$t","navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}"""
    private fun row(id: String, t: String, plays: String, by: String = "Ann", whose: String = "UCann") = """{"musicResponsiveListItemRenderer":{"thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://i/$id=w60-h60-l90-rj"}]}}},"flexColumns":[${column(title(id, t))},${column(run(by, whose))},${column(run(plays))},${column(run("Tides", "MPREb_1"))}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:20"}]}}}]}}"""
    private fun found(id: String, t: String, by: String, whose: String, long: String) = """{"musicResponsiveListItemRenderer":{"flexColumns":[${column(title(id, t))},${column(run(by, whose), run(" • "), run("Tides", "MPREb_1"), run(" • "), run(long))}]}}"""
    private fun cards(name: String, vararg c: Pair<String, String>) = """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"$name"}]}}},"contents":[${c.joinToString(",") { (id, n) -> """{"musicTwoRowItemRenderer":{"title":{"runs":[${run(n, id)}]},"subtitle":{"runs":[{"text":"EP"},{"text":" • "},{"text":"2024"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"$id"}}}}""" }}]}}"""
    private val artistPage = """{"header":{"musicImmersiveHeaderRenderer":{"title":{"runs":[{"text":"Ann"}]},"description":{"runs":[{"text":"Sings."}]},"thumbnail":{"thumbnails":[{"url":"https://i/a=w60-h60-l90-rj"}]}}},"rows":[
        {"musicShelfRenderer":{"title":{"runs":[${run("Top songs", "VLall")}]},"contents":[${row("a", "One", "5M plays")}]}},${cards("Albums", "MPREb_1" to "Tides")},${cards("Singles & EPs", "MPREb_2" to "Foam")},${cards("Fans might also like", "UCben" to "Ben", "UCann" to "Ann", "MPREb_9" to "Not one")}]}"""
    private fun song(id: String, t: String, ms: Long = 200_000, by: String = "Ann", source: String = "own") = Song(id, t, source, by, ms = ms)

    @Test fun wholeList() = runBlocking<Unit> {
        answers = { _, b -> when {
            "VLall" in b -> """{"musicPlaylistShelfRenderer":{"contents":[${row("a", "One", "5M plays")},${row("b", "Two", "1.2B plays")},{"c":{"continuationCommand":{"token":"NEXT"}}}]},"other":${row("x", "Suggested", "9B plays")}}"""
            "NEXT" in b -> """{"items":[${row("c", "Three", "1,234 plays")},${row("d", "Four", "")}]}"""
            else -> artistPage
        } }
        val (songs, alike) = tube().whole("UCann")
        assertEquals(listOf("a" to 5_000_000L, "b" to 1_200_000_000L, "c" to 1_234L, "d" to null), songs.map { it.first.id to it.second })
        songs[0].first.let { assertEquals(listOf<Any?>("One", "Ann", "UCann", "Tides", "MPREb_1", 200_000L, "https://i/a=w544-h544-l90-rj"), listOf(it.title, it.artist, it.artistId, it.album, it.albumId, it.ms, it.art)) }
        assertEquals(listOf("UCben" to "Ben"), alike.map { it.id to it.name })
        val p = tube().page(MusicItem(MusicKind.Artist, "UCann", "?", YouTubeRadio.ID))
        assertEquals(listOf("Ann", "Sings.", "https://i/a=w544-h544-l90-rj"), listOf(p.item.name, p.about, p.banner)); assertEquals(listOf("Tides" to "2024", "Foam" to "2024"), p.albums.map { it.name to it.sub })
        // The list doesn't come: the few on the page do.
        answers = { _, b -> if ("VLall" in b) "no" else artistPage }; assertEquals(listOf("a"), tube().whole("UCann").first.map { it.first.id })
    }
    @Test fun albumPage() = runBlocking<Unit> {
        answers = { _, _ -> """{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Tides"}]},"subtitle":{"runs":[{"text":"Album"},{"text":"2023"}]},"straplineTextOne":{"runs":[${run("Ann", "UCann")}]}},"musicShelfRenderer":{"contents":[{"musicResponsiveListItemRenderer":{"flexColumns":[${column(title("a", "One"))},${column()},${column(run("1M plays"))}]}}]}}""" }
        val p = tube().page(MusicItem(MusicKind.Album, "MPREb_1", "?", YouTubeRadio.ID)); assertEquals("Tides" to 2023, p.item.name to p.year)
        p.tracks.single().let { assertEquals(listOf<Any?>("One", "Ann", "UCann", "Tides", "MPREb_1"), listOf(it.title, it.artist, it.artistId, it.album, it.albumId)) }
    }
    /** By the song, never by a name others have too; under another name where two songs say so; else nobody. */
    @Test fun rightArtist() = runBlocking<Unit> {
        answers = { _, _ -> """{"x":[${found("z", "Else", "Ann", "UCother", "3:20")},${found("a", "One", "Ann", "UCann", "3:20")}]}""" }
        assertEquals("UCann", tube().artist(listOf(song("1", "One")), "Ann"))
        assertNull(tube().artist(listOf(song("1", "Never there", ms = 100_000)), "Ann"))
        answers = { _, b -> """{"x":[${if ("晴天" in b) found("s", "晴天", "Jay Chou", "UCjay", "4:30") else found("t", "稻香", "Jay Chou", "UCjay", "3:43")}]}""" }
        val jay = listOf(song("1", "晴天", 270_000, "周杰倫"), song("2", "稻香", 223_000, "周杰倫"))
        assertEquals("UCjay", tube().artist(jay, "周杰倫")); assertNull(tube().artist(jay.take(1), "周杰倫"))
    }
    @Test fun eachOnce() {
        val own = listOf(song("1", "One"), song("2", "Only here"), song("3", "Two (Live)"))
        val there = listOf(song("a", "One", source = "t") to 5L, song("b", "Two", source = "t") to 9L, song("b2", "Two", source = "t") to 3L, song("c", "Three", source = "t") to null, song("d", "Two (Live)", source = "t") to 7L)
        val m = ArtistMore.of(own, there, emptyList(), 1)
        assertEquals(listOf("t|b", "own|3", "own|1", "t|c", "own|2"), m.songs.map { it.key }); assertEquals(mapOf("t|b" to 9L, "own|3" to 7L, "own|1" to 5L), m.plays)
        assertEquals(listOf("own|1", "own|2", "own|3", "t|b", "t|c"), artistQueue(own, m).map { it.key })
    }
    @Test fun counts() {
        assertEquals(listOf("999", "1K", "9.9K", "412M", "5.9B"), listOf(999L, 1_000L, 9_999L, 412_300_000L, 5_900_000_000L).map { shortCount(it, "en") })
        assertEquals(listOf("999", "1.2万", "4.1亿"), listOf(999L, 12_345L, 412_300_000L).map { shortCount(it, "zh") })
        assertEquals(listOf(1L, 1_234L, 5_900_000_000L, null), listOf("1 play", "1,234 plays", "5.9B plays", "Tides").map { YouTubeRadio.plays(it) })
    }
    /** The real ones: ARTIST="Modest Mouse - Float On;周杰倫 - 晴天". */
    @Test fun live() = runBlocking<Unit> {
        for (q in System.getenv("ARTIST")?.split(";").orEmpty()) {
            val (by, t) = q.split(" - "); val at = tube(real).artist(listOf(Song("1", t, "x", by)), by); val t0 = System.currentTimeMillis()
            val m = at?.let { tube(real).whole(it) }?.let { (s, a) -> ArtistMore.of(listOf(Song("1", t, "x", by)), s, a, 0).also { m -> println("ARTIST $q $at: ${s.size} → ${m.songs.size}, ${System.currentTimeMillis() - t0} ms; ${m.songs.take(8).map { "${it.title} ${m.plays[it.key]?.let(::shortCount)}" }}; last ${m.songs.last().title}; fans ${a.map { it.name }}") } }
            val d = DeezerSongs(real, nowhere); val dz = d.artistOf(Song("1", t, "x", by), by); println("DEEZER $q $dz: ${dz?.let { d.top(it).size to d.alike(it).map { a -> a.name } }}")
            m?.songs?.firstOrNull { it.albumId != null }?.let { s -> tube(real).page(MusicItem(MusicKind.Album, s.albumId!!, "", YouTubeRadio.ID)).let { p -> println("ALBUM ${p.item.name} ${p.year} ${p.tracks.map { it.title + "/" + it.artist }}") } }
            at?.let { a -> tube(real).page(MusicItem(MusicKind.Artist, a, "", YouTubeRadio.ID)).let { p -> println("PAGE ${p.item.name} ${p.banner} ${p.tracks.firstOrNull()?.art} ${p.albums.firstOrNull()?.art} ${p.tracks.size} ${p.albums.size}") } }
        }
    }
}
