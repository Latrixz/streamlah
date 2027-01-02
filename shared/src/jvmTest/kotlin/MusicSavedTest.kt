package com.streamlah

import kotlin.test.*

/** A profile's music as it goes between devices and into a backup. */
class MusicSavedTest {
    private fun song(n: Int) = Song("$n", "Song $n", "audius")

    @Test fun entries() {
        val a = MusicSaved(recent = listOf(song(1), song(2)))
        val b = MusicSaved().taking(musicChanges("p", MusicSaved(), a))
        assertEquals(listOf("1", "2"), b.recent.map { it.id })
        // Played on another device: first here, the rest after it.
        val c = b.taking(musicChanges("p", a, a.copy(recent = listOf(song(3), song(1), song(2)))))
        assertEquals(listOf("3", "1", "2"), c.recent.map { it.id })
        // Nothing changed, nothing sent.
        assertTrue(musicChanges("p", a, a).isEmpty())
    }

    /** The sources' order and those hidden, and the playlists pinned: to the other device, changed and taken back there; what Music showed last stays each device's own. */
    @Test fun sourcesAndPins() {
        val lists = listOf(OwnPlaylist("x", "Mine", listOf(song(2))), OwnPlaylist("y", "Theirs", listOf(song(3))))
        val a = MusicSaved(lists = lists, pinned = listOf("y"), sources = SourceOrder(listOf("b", "a"), listOf("audius")), shown = "b")
        val b = MusicSaved(shown = "library").taking(musicChanges("p", MusicSaved(), a))
        assertEquals(listOf("y"), b.pinned); assertEquals(a.sources, b.sources); assertEquals("library", b.shown); assertEquals("y", b.listsShown.first().id)
        val c = a.copy(pinned = emptyList(), sources = SourceOrder()); val d = b.taking(musicChanges("p", a, c)); assertTrue(d.pinned.isEmpty()); assertEquals(SourceOrder(), d.sources); assertEquals(lists.map { it.id }.toSet(), d.listsShown.map { it.id }.toSet())
        assertTrue(musicChanges("p", a, a.copy(shown = "z")).isEmpty())
        // A backup's order where there is none here; pins, both.
        val got = Saved(music = MusicSaved(pinned = listOf("x"))).shelf().merged(Saved(music = a).shelf()).music; assertEquals(listOf("x", "y"), got.pinned); assertEquals(a.sources, got.sources)
        val text = kotlinx.serialization.json.Json.encodeToString(Backup.serializer(), Backup(saved = Saved(music = a))); assertEquals(a.sources, parseBackup(text)!!.saved.music.sources)
    }

    /** Words chosen or moved: to the other device, changed there, and back to those found by themselves. */
    @Test fun words() {
        val a = MusicSaved(words = listOf(SongWords("audius|1", "[00:01.00]Hello", null, 500), SongWords("audius|2", shift = -1000)))
        val b = MusicSaved().taking(musicChanges("p", MusicSaved(), a)); assertEquals(a.words.toSet(), b.words.toSet())
        val c = a.copy(words = listOf(SongWords("audius|1", "Mine", "lrclib"))); assertEquals(c.words, b.taking(musicChanges("p", a, c)).words)
        // A backup's go beside those here, which stay as they are.
        assertEquals(listOf("Mine", null), Saved(music = c).shelf().merged(Saved(music = a).shelf()).music.words.map { it.text })
    }

    /** What is shown under the lines: synced, turned off again too, and in a backup, where those here stay. */
    @Test fun under() {
        val a = MusicSaved(under = LyricsShown(latin = true, meaning = true)); val b = MusicSaved().taking(musicChanges("p", MusicSaved(), a)); assertEquals(a.under, b.under)
        val sent = musicChanges("p", a, MusicSaved()); assertEquals(setOf("SLmT|p"), sent.keys); assertEquals(LyricsShown(), b.taking(sent).under)
        val text = kotlinx.serialization.json.Json.encodeToString(Backup.serializer(), Backup(saved = Saved(music = a))); val back = parseBackup(text)!!.saved
        assertEquals(a.under, Saved().shelf().merged(back.shelf()).music.under)
        assertEquals(LyricsShown(latin = true), Saved(music = MusicSaved(under = LyricsShown(latin = true))).shelf().merged(back.shelf()).music.under)
    }

    @Test fun backup() {
        val here = Saved(music = MusicSaved(liked = listOf(song(1)), lists = listOf(OwnPlaylist("x", "Mine", listOf(song(2))))))
        val text = kotlinx.serialization.json.Json.encodeToString(Backup.serializer(), Backup(saved = Saved(music = MusicSaved(liked = listOf(song(5)), lists = listOf(OwnPlaylist("x", "Mine", listOf(song(3))), OwnPlaylist("y", "Theirs")), following = listOf(MusicItem(MusicKind.Artist, "a", "A", "audius"))))))
        val b = parseBackup(text)!!
        val merged = here.shelf().merged(b.saved.shelf()).music
        assertEquals(listOf("1", "5"), merged.liked.map { it.id })
        assertEquals(listOf("2", "3"), merged.lists.single { it.id == "x" }.songs.map { it.id }); assertTrue(merged.lists.any { it.id == "y" })
        assertEquals(1, merged.following.size)
        // Lists kept downloaded: both; the choices as they are here.
        val kept = Saved(music = MusicSaved(keptDown = listOf("x"), choices = MusicChoices(fromOthers = false))).shelf().merged(Saved(music = MusicSaved(keptDown = listOf("liked", "x"), choices = MusicChoices(fromBrowser = false))).shelf()).music
        assertEquals(listOf("x", "liked"), kept.keptDown); assertEquals(MusicChoices(fromOthers = false), kept.choices)
    }
}
