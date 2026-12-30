package com.streamlah

import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** The person's own books and music: what is added and what isn't, the files between two of their devices, sync and backup. */
class OwnFilesTest {
    private fun own(title: String, artist: String?, ms: Long, place: String, size: Long = 4_000_000, noise: Boolean = false, copy: Boolean = false) =
        OwnSong(SongSort.idOf(title, artist, size), place, "/m", size, 1, title, artist, null, ms, noise = noise, copy = copy)
    private fun sorted(files: List<OwnSong>, lists: List<Song> = emptyList(), down: Set<String> = emptySet(), removed: Set<String> = emptySet(), anyway: Set<String> = emptySet(), out: Set<String> = emptySet()) =
        SongSort.sorted(files, lists, down, removed, anyway, out)

    /** Only what Streamlah hasn't got is added, and each file left out says why. */
    @Test fun onlyWhatIsNew() {
        val liked = Song("9", "Ocean Eyes (Remastered 2020)", "audius", artist = "Billie Eilish", ms = 200_000)
        val files = listOf(
            own("Ocean Eyes", "Billie Eilish", 201_500, "/m/a.mp3"), own("Ocean Eyes (Live)", "Billie Eilish", 260_000, "/m/live.mp3"),
            own("Yellow", "Coldplay", 266_000, "/m/y.mp3"), own("Yellow", "Coldplay", 267_000, "/m/y.flac", size = 30_000_000),
            own("Yellow", "Someone Else", 266_000, "/m/cover.mp3"), own("Voice 01", null, 90_000, "/m/v.m4a", noise = true),
            own("Kept", "By Streamlah", 180_000, "/d/kept.mp3"), own("Gone", "X", 180_000, "/m/gone.mp3"))
        val s = sorted(files, listOf(liked), down = setOf("/d/kept.mp3"), removed = setOf(files.last().id))
        assertEquals(listOf("/m/live.mp3", "/m/y.flac", "/m/cover.mp3"), s.added.map { it.place })
        assertEquals("/m/a.mp3", s.joined[liked.key]?.place)
        assertEquals(mapOf("/m/a.mp3" to SongSkip.InLists, "/m/y.mp3" to SongSkip.Twice, "/m/v.m4a" to SongSkip.NotMusic, "/d/kept.mp3" to SongSkip.Downloaded), s.skipped.associate { it.song.place to it.why })
        // Add anyway, and a folder left out.
        assertTrue(sorted(files, anyway = setOf(files[5].id)).added.any { it.place == "/m/v.m4a" })
        assertTrue(sorted(files, out = setOf("/m")).added.none { it.place.startsWith("/m") })
    }
    @Test fun namesOfFiles() {
        assertEquals("Song" to "Artist", SongSort.named("/m/03 - Artist - Song.mp3")); assertEquals("Just a song" to null, SongSort.named("/m/Just_a_song.mp3"))
        assertEquals("99 Luftballons" to null, SongSort.named("/m/99 Luftballons.mp3")); assertEquals("Song" to null, SongSort.named("/m/07 Song.mp3"))
        assertTrue(SongSort.noise("/sdcard/Ringtones/x.mp3", 60_000)); assertTrue(SongSort.noise("/m/x.mp3", 10_000)); assertFalse(SongSort.noise("/m/x.mp3", 0))
    }
    /** Ten thousand songs sorted against a thousand in lists, and told to sync: quickly, and every entry within what the server keeps. */
    @Test fun tenThousand() {
        val files = (0 until 10_000).map { i -> own("Song number ${i % 9000}", "Artist ${i % 700}", 180_000L + i % 9000, "/m/${i}.mp3", size = 4_000_000L + i) }
        val lists = (0 until 1000).map { Song("$it", "Song number $it", "audius", artist = "Artist ${it % 700}", ms = 180_000L + it) }
        sorted(files.take(500))
        val at = System.nanoTime(); val s = sorted(files, lists); val ms = (System.nanoTime() - at) / 1_000_000
        println("10,000 songs sorted in $ms ms: ${s.added.size} added, ${s.skipped.size} not"); assertEquals(10_000, s.added.size + s.skipped.size); assertEquals(1000, s.joined.size)
        assertTrue(ms < 2000, "$ms ms")
        val e = SongSort.entries("d1", s.added); println("${e.size} entries, the largest ${e.values.maxOf { it.length } / 1024} KB")
        assertTrue(e.values.all { it.encodeToByteArray().size < 200 * 1024 }); assertTrue(e.size < 500)
        val back = SongSort.elsewhere(e, "me", HashMap()).single(); assertEquals(s.added.map { it.id }.toSet(), back.songs.map { it.id }.toSet())
        // One more song changes one entry.
        val more = SongSort.entries("d1", s.added + own("One more", "Z", 1000, "/m/z.mp3")); assertEquals(1, more.count { e[it.key] != it.value })
        // The most there can be of each width stays within it too: the longest names in letters of three bytes.
        val long = (0 until 10_999).map { own("歌".repeat(60) + it, "名".repeat(20), 1000, "/m/$it.mp3") }
        assertTrue(SongSort.entries("d", long).values.maxOf { it.encodeToByteArray().size } < 256 * 1024, "${SongSort.entries("d", long).values.maxOf { it.encodeToByteArray().size }}")
    }

    /** An MP3 with an ID3v2.3 tag, a picture in it, and [frames] of sound. */
    private fun mp3(title: String, artist: String, frames: Int = 400, art: ByteArray? = null): ByteArray {
        val body = ByteArrayOutputStream()
        fun frame(id: String, data: ByteArray) { body.write(id.toByteArray()); body.write(java.nio.ByteBuffer.allocate(4).putInt(data.size).array()); body.write(ByteArray(2)); body.write(data) }
        frame("TIT2", byteArrayOf(1) + title.toByteArray(Charsets.UTF_16)); frame("TPE1", byteArrayOf(0) + artist.toByteArray(Charsets.ISO_8859_1)); frame("TALB", byteArrayOf(0) + "An Album".toByteArray())
        if (art != null) frame("APIC", byteArrayOf(0) + "image/png".toByteArray() + 0 + 3 + 0 + art)
        val n = body.size(); val out = ByteArrayOutputStream(); out.write("ID3".toByteArray()); out.write(byteArrayOf(3, 0, 0, (n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte())); out.write(body.toByteArray())
        // MPEG 1 Layer III, 128 kbps, 44.1 kHz: 417 bytes a frame.
        val f = ByteArray(417); f[0] = 0xFF.toByte(); f[1] = 0xFB.toByte(); f[2] = 0x90.toByte(); repeat(frames) { out.write(f) }
        return out.toByteArray()
    }

    private class Dev(val real: Platform, val server: SyncTest.Server, override val deviceName: String) : Platform by real {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = if ("workers.dev" in url) server.answer(url, headers, body) else if (Nearby.ofHome(url.removePrefix("http://").trimEnd('/'))) real.send(url, headers, body, method) else throw java.io.IOException("offline")
        override suspend fun fetch(url: String): String = throw java.io.IOException("offline")
        override suspend fun engine(request: String) = """{"id":1,"result":{}}"""
        var music: File? = null
        override val songFiles: SongFiles? = object : SongFiles {
            override val all = false
            override suspend fun list(): SongsThere { val m = music ?: return SongsThere(emptyList(), emptyList()); return SongsThere(listOf(VideoFolder(m.path, "Music")), songsAmong(m.path, m.path, real.filesUnder(m.path))) }
        }
    }
    private suspend fun until(what: String, ms: Long = 15_000, f: () -> Boolean) { val end = System.nanoTime() + ms * 1_000_000; while (!f()) { check(System.nanoTime() < end) { "waited for: $what" }; delay(20) } }

    /** Tags read from the files themselves; what was looked through isn't read again; removed, it stays away. */
    @Test fun foundOnThisDevice() = runBlocking<Unit> {
        val main = CoroutineScope(SupervisorJob() + newSingleThreadContext("own1")); val dir = Files.createTempDirectory("sl-own").toFile()
        try { withContext(main.coroutineContext) {
            val music = File(dir, "music").apply { mkdirs() }; File(music, "a.mp3").writeBytes(mp3("Ocean Eyes", "Billie", 4000, PIXEL)); File(music, "b.mp3").writeBytes(mp3("Yellow", "Coldplay", 5000)); File(music, ".hidden.mp3").writeBytes(mp3("Hidden", "X", 4000)); File(music, "beep.mp3").writeBytes(mp3("Beep", "X", 20))
            val d = Dev(DesktopPlatform(File(dir, "data").apply { mkdirs() }, File("/tmp/none"), main), SyncTest.Server(), "Mac").apply { this.music = music }
            val s = Store(d, main); s.start().join(); s.ownSongs.ready(); assertTrue(s.ownSongs.offers)
            s.ownSongs.look(); until("a look") { s.ownSongs.looking == null && s.ownSongs.kept.used }
            assertEquals(listOf("Ocean Eyes", "Yellow"), s.ownSongs.songs.map { it.title }); assertFalse(s.ownSongs.offers)
            val a = s.ownSongs.songs[0]; assertEquals("Billie", a.artist); assertEquals("An Album", a.album); assertTrue(a.ms in 100_000..110_000, "${a.ms}"); assertContentEquals(PIXEL, s.ownSongs.artHere(a.id))
            assertEquals(File(music, "a.mp3").path, s.music.sources.of(OWN_SONGS)!!.stream(a).url.removePrefix("file://"))
            assertEquals(listOf(SongSkip.NotMusic), s.ownSongs.sorted.skipped.map { it.why })
            // Found by Music's search.
            assertEquals("Yellow", s.music.sources.of(OWN_SONGS)!!.search("coldplay yel").tracks.single().title)
            // Its details edited: so wherever it is listed and found, its album in the person's order; its file as it was, and still the same song; and back.
            s.music.edit(a, SongDetails("Zebra Eyes", "Billie", "Edited", 2016, 2, a.art, null, a)); assertEquals(listOf("Yellow", "Zebra Eyes"), s.ownSongs.songs.map { it.title }); assertTrue(s.ownSongs.holds(a))
            val y = s.ownSongs.songs[0]; s.music.edit(y, SongDetails("Yellow", "Billie", "Edited", 2016, 1, null, null, y))
            s.music.yours.ready().albums.single { it.name == "Edited" }.let { g -> assertEquals(listOf("Yellow", "Zebra Eyes"), g.songs.map { it.title }); assertEquals(2016, g.year) }
            assertEquals("Zebra Eyes", s.music.sources.of(OWN_SONGS)!!.search("zebra").tracks.single().title)
            s.ownSongs.settle(); assertEquals(listOf("Yellow", "Zebra Eyes"), s.ownSongs.songs.map { it.title })
            s.music.edit(y, null); s.music.edit(a, null); assertEquals(listOf("Ocean Eyes", "Yellow"), s.ownSongs.songs.map { it.title }); assertEquals(a, s.ownSongs.songs[0])
            // Removed, it doesn't come back; a new one does.
            s.ownSongs.remove(listOf(a.id)); until("removed") { s.ownSongs.songs.size == 1 }
            File(music, "c.mp3").writeBytes(mp3("Fix You", "Coldplay", 5000)); s.ownSongs.look(byHand = false); until("a second look") { s.ownSongs.songs.size == 2 }
            assertEquals(listOf("Fix You", "Yellow"), s.ownSongs.songs.map { it.title }); assertEquals("1 new song added", s.notice)
            s.ownSongs.putBack(a.id); until("put back") { s.ownSongs.songs.size == 3 }
            // Kept across a start.
            delay(700); val again = Store(d, main); again.start().join(); again.ownSongs.ready(); assertEquals(3, again.ownSongs.songs.size)
        } } finally { main.cancel(); dir.deleteRecursively() }
    }

    /** Apple Music's own folder, which a Mac asks about: opened when the person looks, never by itself, and its songs stay. */
    @Test fun appleMusicOnlyByHand() = runBlocking<Unit> {
        val main = CoroutineScope(SupervisorJob() + newSingleThreadContext("own-apple")); val dir = Files.createTempDirectory("sl-apple").toFile()
        try { withContext(main.coroutineContext) {
            val music = File(dir, "Music"); val apple = File(music, "Music"); val media = File(apple, "Media.localized/Music/Coldplay").apply { mkdirs() }
            File(music, "a.mp3").writeBytes(mp3("Ocean Eyes", "Billie", 4000)); File(media, "b.mp3").writeBytes(mp3("Yellow", "Coldplay", 5000))
            val d = object : Platform by Dev(DesktopPlatform(File(dir, "data").apply { mkdirs() }, File("/tmp/none"), main), SyncTest.Server(), "Mac") {
                override val songFiles = DesktopSongs(this, music, DesktopVideos(this, music, File(dir, "folders.txt"), main) {}, apple)
            }
            assertEquals(listOf("a.mp3"), d.songFiles.quietly().files.map { File(it.path).name }); assertEquals(2, d.songFiles.list().files.size)
            val s = Store(d, main); s.start().join(); s.ownSongs.ready()
            suspend fun look(byHand: Boolean) { val was = s.ownSongs.kept.lookedAt; delay(5); s.ownSongs.look(byHand); until("a look") { s.ownSongs.looking == null && s.ownSongs.kept.lookedAt != was } }
            look(true); assertEquals(listOf("Ocean Eyes", "Yellow"), s.ownSongs.songs.map { it.title })
            // By itself: a new song beside it is found, one in Apple's folder waits, and those known from it stay.
            File(music, "c.mp3").writeBytes(mp3("Fix You", "Coldplay", 5000)); File(media, "d.mp3").writeBytes(mp3("Clocks", "Coldplay", 5000))
            look(false); assertEquals(listOf("Fix You", "Ocean Eyes", "Yellow"), s.ownSongs.songs.map { it.title })
            File(media, "b.mp3").delete(); look(true); assertEquals(listOf("Clocks", "Fix You", "Ocean Eyes"), s.ownSongs.songs.map { it.title })
        } } finally { main.cancel(); dir.deleteRecursively() }
    }

    /** A book and a song of one device read and played on another: named by sync, their files over the network, sealed, and kept; the device away, it is said. */
    @Test fun fromOneDeviceToAnother() = runBlocking<Unit> {
        if (lanHere() == null) { println("No network here: not tried"); return@runBlocking }
        val main = CoroutineScope(SupervisorJob() + newSingleThreadContext("own2")); val dir = Files.createTempDirectory("sl-own").toFile()
        try { withContext(main.coroutineContext) {
            val server = SyncTest.Server(); val music = File(dir, "music").apply { mkdirs() }
            // Larger than a piece: 2.1 MB.
            val song = mp3("Ocean Eyes", "Billie", 5000, PIXEL); File(music, "a.mp3").writeBytes(song)
            val phone = Dev(DesktopPlatform(File(dir, "phone").apply { mkdirs() }, File("/tmp/none"), main), server, "Pixel").apply { this.music = music }
            val a = Store(phone, main); a.start().join(); assertNull(a.sync.create())
            val file = File(dir, "book.epub").apply { writeBytes(smallBook()) }
            val book = a.ownBooks.add(listOf(PickedFile("book.epub", file.path, false))).single(); assertTrue(file.exists(), "the person's own file stays")
            assertEquals(1, a.ownBooks.add(listOf(PickedFile("again.epub", file.path, false))).size); assertEquals(1, a.ownBooks.books.size); assertTrue("already" in a.notice!!)
            a.ownSongs.look(); until("a look") { a.ownSongs.songs.size == 1 }; a.nearby.settle(); a.sync.run()

            val mac = Dev(DesktopPlatform(File(dir, "mac").apply { mkdirs() }, File("/tmp/none"), main), server, "Mac"); val b = Store(mac, main); b.start().join()
            assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
            until("the book named there") { b.ownBooks.books.size == 1 }; until("the song named there") { b.ownSongs.elsewhere.isNotEmpty() }
            assertTrue(b.ownBooks.here.isEmpty()); assertEquals(book.title, b.ownBooks.books[0].title); assertEquals("Pixel", b.ownBooks.holders(book.id).single().name)
            // Nothing sync carries has the book's words, nor may the server read what it is called.
            val all = server.spaces.values.flatMap { it.values }.joinToString("\n") { it.data.toString() }; assertFalse(book.title in all); assertFalse("Ocean Eyes" in all)
            val t = b.ownBooks.title(b.ownBooks.books[0]); val d = b.ownBooks.details(t); assertTrue(d.episodes.isNotEmpty()); assertTrue(book.id in b.ownBooks.here)
            assertTrue(b.ownBooks.chapter(t, d.episodes[0]).isNotEmpty())
            val there = b.ownSongs.elsewhere.single().songs.single(); assertFalse(b.ownSongs.isHere(there))
            val got = b.music.sources.of(OWN_SONGS)!!.stream(there).url.removePrefix("file://"); assertContentEquals(song, File(got).readBytes()); assertTrue(b.ownSongs.isHere(there)); assertTrue(b.ownSongs.notHere().isEmpty())
            // Someone else on the network gets nothing: neither with another's key nor without one.
            assertNull(a.nearby.knocked("hello")); assertNull(a.nearby.knocked(sealWith(hexBytes(sha256("streamlah-files-key|other")), """{"k":"b","id":"${book.id}","at":0}""")))
            // Its file dropped here, and the other away: said where it is.
            b.ownBooks.dropFile(book.id); assertFalse(book.id in b.ownBooks.here); a.ownBooks.dropFile(book.id)
            val said = assertFailsWith<EngineError> { b.ownBooks.details(t) }.message.orEmpty(); assertTrue("Pixel" in said, said)
            // Deleted on one, gone from the other.
            a.ownBooks.delete(book.id); a.sync.run(); b.sync.run(); b.takeKit(); until("deleted there") { b.ownBooks.books.isEmpty() }
        } } finally { main.cancel(); dir.deleteRecursively() }
    }

    /** A backup has the books, their files too unless they are left out; put back, they are read without another device. */
    @Test fun inABackup() = runBlocking<Unit> {
        val main = CoroutineScope(SupervisorJob() + newSingleThreadContext("own3")); val dir = Files.createTempDirectory("sl-own").toFile()
        try { withContext(main.coroutineContext) {
            suspend fun store(name: String) = Store(Dev(DesktopPlatform(File(dir, name).apply { mkdirs() }, File("/tmp/none"), main), SyncTest.Server(), name), main).also { it.start().join() }
            val a = store("a"); val file = File(dir, "book.epub").apply { writeBytes(smallBook()) }; val book = a.ownBooks.add(listOf(PickedFile("book.epub", file.path, false))).single()
            val whole = a.backup(); a.booksInBackup = false; val named = a.backup()
            val b = store("b"); b.restore(b.planRestore(whole)!!, false); assertTrue(book.id in b.ownBooks.here); assertEquals(1, b.ownBooks.of(b.profile.id).size); assertTrue(b.ownBooks.details(b.ownBooks.title(b.ownBooks.books[0])).episodes.isNotEmpty())
            val c = store("c"); c.restore(c.planRestore(named)!!, false); assertEquals(listOf(book.title), c.ownBooks.books.map { it.title }); assertTrue(c.ownBooks.here.isEmpty())
        } } finally { main.cancel(); dir.deleteRecursively() }
    }
}
