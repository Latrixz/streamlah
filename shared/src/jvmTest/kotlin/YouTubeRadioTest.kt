package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What follows a song: its own artist's first, then what is like it, and never by another artist of the same name. */
class YouTubeRadioTest {
    private val asked = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, String?>>(); private var answers: (String) -> String = { "{}" }
    private val real get() = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), CoroutineScope(Dispatchers.Unconfined))
    private inner class P(r: Platform) : Platform by r { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked += url to body; return Answer(200, answers(url).encodeToByteArray()) } }
    private class Video(val has: Boolean) : MusicSource {
        override val id = "v"; override val name = "v"
        override suspend fun home() = emptyList<MusicShelf>(); override suspend fun search(query: String) = MusicFound(); override suspend fun page(item: MusicItem): MusicPage = error("")
        override suspend fun stream(t: Song) = if (has) MusicStream("video:" + t.id) else throw MusicError("no")
    }
    private val nowhere = SongFinder { emptyList() }
    private fun radio(p: Platform = P(real), video: Boolean = true) = YouTubeRadio(p, nowhere) { Video(video) }

    private fun run(t: String, to: String? = null) = """{"text":"$t"${to?.let { ""","navigationEndpoint":{"browseEndpoint":{"browseId":"$it"}}""" }.orEmpty()}}"""
    private fun found(id: String, title: String, by: String, long: String) = """{"musicResponsiveListItemRenderer":{"flexColumns":[
        {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$title","navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}]}}},
        {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[${run(by, "UC$by")},${run(" • ")},${run("A", "MPREb_1")},${run(" • ")},${run(long)}]}}}]}}"""
    private fun next(id: String, title: String, by: String, whose: String, type: String = "ATV") = """{"playlistPanelVideoRenderer":{"videoId":"$id","title":{"runs":[{"text":"$title"}]},"longBylineText":{"runs":[${run(by, whose)},${run(" • ")},${run("Album", "MPREb_2")}]},
        "lengthText":{"runs":[{"text":"1:04:30"}]},"thumbnail":{"thumbnails":[{"url":"https://i/x=w60-h60-l90-rj"}]},"navigationEndpoint":{"watchEndpoint":{"watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_$type"}}}}}}"""
    private val queue = "[" + listOf(next("s", "光年之外", "G.E.M. 鄧紫棋", "UC1"), next("a", "星辰大海", "黄霄云", "UC2"), next("b", "倒數", "G.E.M.", "UC1"), next("u", "歌詞", "4K Music", "UC3", "UGC"), next("c", "小幸運", "田馥甄", "UC4"), next("d", "泡沫", "G.E.M. 鄧紫棋", "UC1")).joinToString(",") + "]"
    private fun tube(vararg found: String): (String) -> String = { if ("search" in it) """{"x":[${found.joinToString(",")}]}""" else """{"y":$queue}""" }

    @Test fun sameArtistFirst() = runBlocking<Unit> {
        answers = tube(found("z", "Another", "Else", "3:00"), found("s", "光年之外", "鄧紫棋", "3:56")); val s = Song("1", "光年之外", "x", "鄧紫棋", ms = 236_000)
        val l = radio().like(s, "鄧紫棋", true); assertEquals(listOf("b", "d", "a", "c"), l.map { it.id })
        assertTrue("RDAMVMs" in asked.last().second!!)
        l[0].let { assertEquals(listOf<Any?>("倒數", "G.E.M.", "Album", 3_870_000L, "https://i/x=w544-h544-l90-rj", YouTubeRadio.ID), listOf(it.title, it.artist, it.album, it.ms, it.art, it.source)) }
        assertEquals(listOf("a", "b", "c", "d"), radio().like(s, "鄧紫棋", false).map { it.id })
    }
    @Test fun foundHowever() = runBlocking<Unit> {
        // Simplified there, traditional here: as long. Not there: one by the same artist. Neither: none, rather than another's.
        answers = tube(found("s", "演员", "薛之谦", "4:22")); assertEquals("s", radio().find(Song("1", "演員", "x", "薛之謙", ms = 262_000), "薛之謙")?.id)
        answers = tube(found("q", "Else", "Nobody", "3:00"), found("t", "Third", "Ann", "3:10")); assertEquals("t", radio().find(Song("1", "First", "x", "Ann", ms = 100_000), "Ann")?.id)
        answers = tube(found("q", "Else", "Nobody", "3:00")); assertEquals(emptyList(), radio().like(Song("1", "First", "x", "Ann", ms = 100_000), "Ann", true))
    }
    /** None of the person's sources has it: its video; that fails too: none has it, so the player passes it over. */
    @Test fun playsFromVideo() = runBlocking<Unit> {
        val s = Song("a", "T", YouTubeRadio.ID, "Ann"); assertEquals("video:a", radio().stream(s).url); assertFailsWith<SongNotFound> { radio(video = false).stream(s) }
    }
    /** 五月天 is Mayday, and so are others: by the song, else by a name only one has. */
    @Test fun namesakes() = runBlocking<Unit> {
        val d = DeezerSongs(P(real), nowhere); val s = Song("1", "倔強", "x", "Mayday", ms = 260_000); var songs = """{"id":5,"title":"倔強","duration":260,"artist":{"id":65091,"name":"Mayday"}}"""
        answers = { if ("search/artist" in it) """{"data":[{"id":395172,"name":"MAYDAY!"},{"id":65091,"name":"Mayday"}]}""" else """{"data":[$songs]}""" }
        assertEquals("65091", d.artist(s, "Mayday")); songs = ""; assertNull(d.artist(s, "Mayday"))
    }
    /** The real ones: RADIO="周杰倫 - 晴天;Mayday - 突然好想你". */
    @Test fun live() = runBlocking<Unit> {
        for (q in System.getenv("RADIO")?.split(";").orEmpty()) {
            val (by, t) = q.split(" - "); val s = Song("1", t, "x", by); val l = radio(real).like(s, by, true)
            println("RADIO  $q (${l.size}): ${l.map { "${it.title} – ${it.artist}" }}"); println("DEEZER $q: ${DeezerSongs(real, nowhere).artist(s, by)}"); assertTrue(l.size > 10)
        }
    }
}
