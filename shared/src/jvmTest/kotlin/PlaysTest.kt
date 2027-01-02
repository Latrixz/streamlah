package com.streamlah

import kotlinx.coroutines.*
import kotlin.test.*

/** Statistics' boxes and figures (Plays.kt, PlayStats.kt), and what other apps' lists are read as (PlaysImport.kt). */
class PlaysTest {
    private val utc: (Long) -> Long = { 0L }
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) = epochDay(y, m, d) * 86_400L + h * 3600 + min * 60
    private fun song(t: String, a: String, b: String? = null, ms: Long = 200_000, k: String = "yt|$t") = PlaySong(t, a, b, ms, k)
    private fun box(vararg p: Play) = PlayBox(p.toList(), p.groupBy { (it.at / HALF_HOUR).toInt() }.mapValues { (_, l) -> l.sumOf { it.heard } })

    @Test fun boxes() {
        val rain = song("After the Rain", "Tom Arden", "Evening Roads"); val low = song("Low Tide", "June Okada, Mira Vale")
        val a = PlayBox(listOf(Play(1_000, rain, 180), Play(1_400, low, 90)), mapOf(0 to 270), listOf(Undated(song("Old", "Sol", k = ""), 7)))
        assertEquals(a, unpackBox(packBox(boxText(a)))); assertEquals(boxText(a), boxText(a.copy(plays = a.plays.reversed()))); assertNull(unpackBox("nonsense")); assertNull(unpackBox(PLAYS_MARK_BAD))
        // Two copies: each play once, the longer of it.
        val b = PlayBox(listOf(Play(1_400, low, 150), Play(9_000, rain, 200)), mapOf(0 to 330, 5 to 200))
        val one = boxesAsOne(a, b); assertEquals(listOf(180, 150, 200), one.plays.map { it.heard }); assertEquals(mapOf(0 to 330, 5 to 200), one.slots); assertEquals(one, boxesAsOne(b, a)); assertEquals(one, boxesAsOne(one, a))
        // Taken away with its time, over a half hour's turn too.
        val c = PlayBox(listOf(Play(1_700, rain, 200), Play(1_950, low, 100)), mapOf(0 to 100, 1 to 200)); val left = boxWithout(c, setOf(1_700L))
        assertEquals(listOf(low), left.plays.map { it.song }); assertEquals(100, left.slots.values.sum()); assertSame(c, boxWithout(c, setOf(5L)))
        assertEquals(1, boxSince(c, 1_800_000).plays.size)
    }
    @Test fun counts() {
        assertNull(playNeeds(20_000)); assertEquals(30_000, playNeeds(60_000)); assertEquals(PLAY_ENOUGH, playNeeds(3_600_000)); assertEquals(PLAY_ENOUGH, playNeeds(0))
    }
    @Test fun stretches() {
        val sat = epochDay(2027, 1, 2)
        assertEquals(StatStretch(StatSpan.Week, epochDay(2026, 12, 28), epochDay(2027, 1, 3)), stretch(StatSpan.Week, sat)); assertEquals(epochDay(2026, 12, 21), stretch(StatSpan.Week, sat, 1).from)
        assertEquals(StatStretch(StatSpan.Month, epochDay(2027, 1, 1), epochDay(2027, 1, 31)), stretch(StatSpan.Month, sat)); assertEquals(StatStretch(StatSpan.Month, epochDay(2026, 12, 1), epochDay(2026, 12, 31)), stretch(StatSpan.Month, sat, 1))
        assertEquals(epochDay(2025, 2, 28), stretch(StatSpan.Month, epochDay(2026, 2, 5), 12).to); assertEquals(StatStretch(StatSpan.Year, epochDay(2026, 1, 1), epochDay(2026, 12, 31)), stretch(StatSpan.Year, sat, 1))
    }
    @Test fun figures() {
        val rain = song("After the Rain", "Tom Arden", "Evening Roads"); val rainToo = song("After the Rain (Remastered 2011)", "Tom Arden", "Evening Roads", k = "sub|77"); val low = song("Low Tide", "June Okada; Mira Vale", "Paper Moonlight", 600_000)
        val today = epochDay(2027, 1, 2)
        val own = box(Play(at(2026, 12, 20), rain, 200), Play(at(2026, 12, 31, 21), rain, 200), Play(at(2027, 1, 1, 21), rainToo, 200), Play(at(2027, 1, 1, 21, 10), low, 650), Play(at(2027, 1, 2, 9), rain, 200))
        // ListenBrainz was told of the one on the 2nd too, by another app; the one of 2025 only it knows.
        val lb = PlayBox(listOf(Play(at(2027, 1, 2, 9) + 190, song("After The Rain", "Tom Arden", k = ""), 0), Play(at(2025, 5, 5), song("Northbound", "Ines Park", ms = 0, k = ""), 0)))
        val h = PlayHistory(mapOf("me~1" to own, "lb~2027-01" to lb), utc)
        assertEquals(6, h.plays.size); assertEquals(epochDay(2025, 5, 5), h.first); assertEquals(3, h.run(today)); assertEquals(3, h.run(today + 1)); assertEquals(0, h.run(today + 2))
        val w = h.listening(stretch(StatSpan.Week, today), today)
        assertEquals(4, w.plays); assertEquals(2, w.songs); assertEquals(2, w.artists); assertEquals(1_250_000, w.ms); assertFalse(w.about)
        // One song under two names and sources; by time the long one is first.
        assertEquals(listOf("After the Rain" to 3, "Low Tide" to 1), w.by(Rank.Songs, false).map { SongMatch.title(it.name) to it.plays }); assertEquals("Low Tide", w.by(Rank.Songs, true).first().name)
        assertEquals("June Okada", w.by(Rank.Artists, true).first().name); assertEquals(listOf("Evening Roads", "Paper Moonlight"), w.by(Rank.Albums, false).map { it.name })
        assertEquals(7, w.bars.size); assertEquals(listOf(0L, 0, 0, 200_000, 850_000, 200_000, 0), w.bars.map { it.ms }); assertEquals(21, w.hour); assertEquals(listOf("June Okada"), w.fresh.map { it.name })
        // Against the same days of the week before (Monday to Saturday), where nothing was heard: nothing is said.
        assertNull(w.more); val b = h.listening(stretch(StatSpan.Month, today), today); assertNull(b.more)
        val y = h.listening(stretch(StatSpan.Year, today, 1), today); assertEquals(400_000 - 210_000, y.more); assertEquals(12, y.bars.size)
        val all = h.listening(stretch(StatSpan.All, today), today); assertEquals(6, all.plays); assertTrue(all.about); assertEquals(1_450_000 + 210_000, all.ms); assertEquals(21, all.bars.size)
        assertEquals(1, h.back(StatSpan.Month, epochDay(2025, 6, 3))); assertEquals(0, h.back(StatSpan.All, today)); assertEquals(2, h.back(StatSpan.Year, today))
        // Counts without dates: All time alone.
        val old = PlayHistory(mapOf("me~1" to own, MUSICOLET_BOX to PlayBox(undated = listOf(Undated(song("Low Tide", "June Okada", ms = 300_000, k = ""), 10)))), utc)
        assertEquals(5, old.listening(stretch(StatSpan.Year, today), today).plays + old.listening(stretch(StatSpan.Year, today, 1), today).plays)
        val a = old.listening(stretch(StatSpan.All, today), today); assertEquals(15, a.plays); assertEquals(11, a.by(Rank.Songs, false).first().plays); assertEquals("yt|Low Tide", a.by(Rank.Songs, false).first().song.k); assertEquals(1_450_000 + 3_000_000, a.ms)
        assertTrue(PlayHistory(emptyMap(), utc).empty); assertTrue(PlayHistory(emptyMap(), utc).listening(stretch(StatSpan.All, today), today).empty)
    }
    @Test fun musicoletList() {
        val b = musicolet("\uFEFFFILE_PATH,TITLE,ARTIST,ALBUM,ALBUM_ARTIST,COMPOSER,GENRE,YEAR,DURATION_MS,PLAY_COUNT\r\n\"/m/a, b.mp3\",\"Rain, again\",\"Tom \"\"T\"\" Arden\",Roads,,<unknown>,<unknown>,1999,71239,294\r\n/m/c.mp3,Low,<unknown>,<unknown>,,,,,1000,0\r\n/m/Sol - Old one.mp3,,Sol,,,,,,90000,3\r\n")!!
        assertEquals(listOf(PlaySong("Rain, again", "Tom \"T\" Arden", "Roads", 71_239) to 294, PlaySong("Old one", "Sol", null, 90_000) to 3), b.undated.map { it.song to it.plays })
        assertNull(musicolet("Title,Year\nFilm,1999")); assertNull(musicolet("")); assertNull(musicolet("<html></html>"))
        // A real export, where there is one (never kept here): PLAYS_CSV=<path>.
        System.getenv("PLAYS_CSV")?.let { f -> val r = musicolet(java.io.File(f).readText())!!; val h = PlayHistory(mapOf(MUSICOLET_BOX to r), utc).listening(stretch(StatSpan.All, 0), 0)
            println("csv: ${r.undated.size} songs, ${h.plays} plays, ${h.artists} artists, ${h.ms / 3_600_000} h, packed ${packBox(boxText(r)).length}") }
    }
    @Test fun listens() {
        val l = listensOf("""{"payload":{"count":2,"listens":[{"listened_at":1771414109,"track_metadata":{"additional_info":{"duration_ms":402390},"artist_name":"Röyksopp","mbid_mapping":{"caa_id":329,"caa_release_mbid":"f141"},"release_name":"Mysteries","track_name":"Resolve"}},{"listened_at":1771413706,"track_metadata":{"artist_name":"Sol","track_name":"Old","additional_info":{"duration":"12.5"}}},{"listened_at":5,"track_metadata":{}}]}}""")!!
        assertEquals(listOf("Resolve", "Old"), l.map { it.song.t }); assertEquals(402_390, l[0].song.ms); assertEquals("https://coverartarchive.org/release/f141/329-250.jpg", l[0].song.p); assertEquals(12_500, l[1].song.ms)
        assertNull(listensOf("<!doctype html>")); assertEquals(emptyList(), listensOf("""{"payload":{"listens":[]}}"""))
    }
    /** ListenBrainz as its rules are: by name page by page up to 10,000, a longer history as the file it makes for the profile's token. */
    @Test fun listenBrainzByItsRules() {
        fun listen(at: Long) = """{"listened_at":$at,"track_metadata":{"track_name":"Song ${at % 7}","artist_name":"Tom","release_name":"Roads","additional_info":{"duration_ms":200000}}}"""
        val asked = java.util.Collections.synchronizedList(ArrayList<String>()); var polled = 0; var fails = false
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> val path = x.requestURI.toString(); val key = x.requestHeaders.getFirst("Authorization"); asked += "${x.requestMethod} $path"; var code = 200
            val out: ByteArray = when {
                path.startsWith("/1/export") && key != "Token good" -> { code = 401; "{}".toByteArray() }
                path.endsWith("/few/listen-count") -> """{"payload":{"count":1500}}""".toByteArray(); path.endsWith("/many/listen-count") -> """{"payload":{"count":57522}}""".toByteArray()
                path.endsWith("/none/listen-count") -> """{"payload":{"count":0}}""".toByteArray(); path.contains("/nobody/") -> { code = 404; "{}".toByteArray() }
                path.contains("/few/listens") -> { val top = path.substringAfter("max_ts=", "1700001500").toLong(); val l = (top - 1 downTo maxOf(1_700_000_000, top - 1000)).map(::listen)
                    """{"payload":{"listens":[${l.joinToString(",")}]}}""".toByteArray() }
                path == "/1/export/list" -> """[{"export_id":3,"type":"export_all_user_data","status":"completed","created":"2020-01-01T00:00:00+00:00","start_time":null,"end_time":null}]""".toByteArray()
                path == "/1/export/" && x.requestMethod == "POST" -> """{"export_id":9,"type":"export_all_user_data","status":"waiting","start_time":null,"end_time":null}""".toByteArray()
                path == "/1/export/9" -> """{"export_id":9,"status":"${if (fails) "failed" else if (polled++ < 2) "in_progress" else "completed"}"}""".toByteArray()
                path == "/1/export/9/download" -> java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> fun put(n: String, t: String) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
                    put("user.json", "{}"); put("feedback.jsonl", listen(5)); for (y in 2004..2025) for (m in 1..12) put("listens/$y/$m.jsonl", listen(java.time.LocalDate.of(y, m, 3).toEpochDay() * 86_400) + "\nnot a line\n") } }.toByteArray()
                else -> { code = 404; ByteArray(0) } }
            x.sendResponseHeaders(code, out.size.toLong()); x.responseBody.use { it.write(out) } }
        server.start(); val dir = kotlin.io.path.createTempDirectory("plays").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { runBlocking { val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join(); val from = PlaysImport(store, "http://127.0.0.1:${server.address.port}", .001)
            suspend fun go(name: String, token: String = ""): String { from.listenBrainz(name, token); return withTimeout(30_000) { while (from.going != null || from.said == null) delay(10); from.said!! } }
            suspend fun kept() = store.plays.of(store.profile.id).filterKeys { it.startsWith(LB_BOX) }.values.sumOf { it.plays.size }
            go("https://listenbrainz.org/user/few/"); assertFalse(from.wrong, from.said); assertEquals(1500, kept()); assertFalse(from.wantsToken)
            go("nobody"); assertTrue(from.wrong); go("none"); assertTrue(from.wrong); assertEquals(1500, kept(), "what was there stays")
            // Long: not one page is asked for, the token is.
            asked.clear(); go("many"); assertTrue(from.wrong && from.wantsToken); assertEquals(listOf("GET /1/user/many/listen-count"), asked.toList())
            go("many", "bad"); assertTrue(from.wrong); assertEquals(1500, kept()); fails = true; go("many", "good"); assertTrue(from.wrong); fails = false
            asked.clear(); go("many", " good "); assertFalse(from.wrong, from.said); assertEquals(22 * 12, kept(), "every month of 22 years, in place of what was there"); assertEquals(1, asked.count { it.startsWith("POST") }); assertFalse(from.wantsToken)
        } } finally { server.stop(0); scope.cancel(); dir.deleteRecursively() }
    }
    private companion object { const val PLAYS_MARK_BAD = "SLP1:AAAA" }
}
