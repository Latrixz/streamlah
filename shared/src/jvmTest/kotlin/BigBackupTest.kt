package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import kotlin.test.*

/** A backup past 20 MB restores (Du5ht, Discord #general: his of 20.6 MB did nothing when chosen, not even asking for its password; those of 8 and 9 MB opened). */
@OptIn(ExperimentalTestApi::class)
class BigBackupTest {
    private class P(val real: DesktopPlatform) : Platform by real {
        var file: File? = null
        var place: FilePlace? = null
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(503, ByteArray(0))
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = real.BackHandler(enabled, onBack)
        // As the pickers of Android and computers read it.
        override fun pickText(onFailed: () -> Unit, place: FilePlace?, onPicked: (String) -> Unit): Boolean { this.place = place; val t = runCatching { file!!.inputStream() }.getOrNull().chosenText(); if (t != null) onPicked(t) else onFailed(); return true }
    }
    private fun big() = Json.encodeToString(Backup.serializer(), Backup(version = "1.5.0", saved = Saved(library = listOf(Title("Kept film", "movie/1", TMDB, type = "Movie"))),
        files = mapOf("bookmark-x.jpg" to "QUJD".repeat(5_000_000))))
    private fun page(file: File?, then: ComposeUiTest.(Store, Nav) -> Unit) = runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)).also { it.file = file }, scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use("en") }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(false), LocalWide provides false) { Box(Modifier.size(390.dp, 844.dp)) { SettingPage(Part.Backup, nav) } } }
        waitForIdle(); onNodeWithText("Restore").performClick()
        then(store, nav)
    }

    /**
     * A phone's backup on a TV, its extensions and all (Deco, Discord: the shows came, the extensions didn't). It said nothing of the look
     * a TV asks about, so that question came up in place of the page, and the restoring went with the page.
     */
    @Test fun extensionsOnATv() = runComposeUiTest {
        val list = Repo("https://l/repo.json", "List", plugins = listOf(PluginInfo("Good", "Good", "https://l/good.cs3", 1), PluginInfo("Gone", "Gone", "https://l/gone.cs3", 1)))
        val had = list.plugins.map { Installed(it, "/x/" + it.name, listOf(Source(it.name, it.internalName)), list.url) }
        val b = Backup(version = "1.5.2", saved = Saved(library = listOf(Title("Kept film", "movie/1", TMDB, type = "Movie")), repos = listOf(list), installed = had, prefs = Prefs(graphics = Graphics.Full, buffer = 512, bold = false)))
        val scope = CoroutineScope(Dispatchers.Unconfined); val go = CompletableDeferred<Unit>()
        val real = P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        real.file = File.createTempFile("backup", ".json").apply { deleteOnExit(); writeText(Json.encodeToString(Backup.serializer(), b)) }
        val tv = object : Platform by real {
            override val isTv = true
            override suspend fun download(url: String, name: String): String { go.await(); if ("gone" in url) throw java.io.IOException("HTTP 404"); return "/tmp/none/$name" }
        }
        val store = Store(tv, scope); val nav = Nav(); var there by mutableStateOf(true)
        runBlocking { store.start().join(); Lang.use("en") }
        store.chooseLook(full = false); val before = store.prefs; assertFalse(store.asksLook)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalNav provides nav, LocalType provides rememberType(true), LocalWide provides true) { Box(Modifier.size(960.dp, 540.dp)) { if (there) SettingPage(Part.Backup, nav) } } }
        waitForIdle(); onNodeWithText("Restore").performClick()
        waitUntil("it didn't ask", 30_000) { nav.sheet?.title == "Install its extensions too?" }
        runOnIdle { nav.sheet!!.actions.first().second() }
        waitUntil("its lists didn't come", 30_000) { store.saved.library.isNotEmpty() }
        assertFalse(store.asksLook, "the look is asked again, over the restoring")
        // Left while they install: they come all the same, and what didn't is said.
        there = false; waitForIdle(); nav.sheet = null; go.complete(Unit)
        waitUntil("it never ended", 30_000) { nav.sheet?.title == "Restore" }
        assertEquals(listOf("Good"), store.saved.installed.map { it.info.name })
        assertTrue("These couldn't be installed: Gone." in nav.sheet!!.note.orEmpty(), nav.sheet!!.note)
        // What suits this screen stays its own; how the person has subtitles comes.
        assertEquals(before.graphics, store.prefs.graphics); assertEquals(before.buffer, store.prefs.buffer); assertFalse(store.prefs.bold)
        // One made on a TV brings all of it.
        val own = runBlocking { parseBackup(store.backup())!! }; assertEquals(true, own.tv)
        assertEquals(Graphics.Full, Prefs(graphics = Graphics.Full).takenOn(before, same = true).graphics)
        scope.cancel()
    }

    /** Du5ht: Back up and Restore open in the folder last used, not Downloads each time. */
    @Test fun sameFolderAgain() {
        val dir = kotlin.io.path.createTempDirectory("places").toFile(); val kept = File(dir, "My backups").apply { mkdirs() }
        try {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val p = DesktopPlatform(File(dir, "data"), File("/tmp/none"), scope)
            val backups = FilePlace("backup"); val first = File(dir, "Films").apply { mkdirs() }
            assertEquals(null, p.placeOf(backups))
            // The first time, where downloads are kept.
            assertEquals(first, p.placeOf(FilePlace("backup", first.path)))
            p.keepPlace(backups, File(kept, "Streamlah-backup.json"))
            // A log or a list saved elsewhere moves nothing.
            p.keepPlace(null, File(dir, "log.txt"))
            assertEquals(kept, DesktopPlatform(File(dir, "data"), File("/tmp/none"), scope).placeOf(FilePlace("backup", first.path)))
            kept.deleteRecursively()
            assertEquals(null, p.placeOf(backups))
        } finally { dir.deleteRecursively() }
        val f = File.createTempFile("backup", ".json").apply { deleteOnExit(); writeText("{}") }
        page(f) { store, _ -> assertEquals("backup", (store.platform as P).place?.name) }
    }

    @Test fun lockedPast20MB() {
        val f = File.createTempFile("backup", ".json").apply { deleteOnExit(); writeText(oldLocked(big(), "hunter2")) }
        assertTrue(f.length() > 25_000_000)
        page(f) { store, nav ->
            waitUntil("its password wasn't asked for", 30_000) { onAllNodesWithText("This backup is locked with a password.").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Password of the backup").performTextInput("hunter2"); onNodeWithText("Unlock").performClick()
            waitUntil("it wasn't restored", 30_000) { nav.sheet?.title == "Restore" }
            assertEquals(listOf("Kept film"), store.saved.library.map { it.name })
        }
    }
    @Test fun openPast20MB() {
        val f = File.createTempFile("backup", ".json").apply { deleteOnExit(); writeText(big() + " ".repeat(6_000_000)) }
        page(f) { store, nav -> waitUntil("it wasn't restored", 30_000) { nav.sheet?.title == "Restore" }; assertEquals(1, store.saved.library.size) }
    }
    /** One that can't be read is said, never nothing. */
    @Test fun unreadable() {
        page(File("/tmp/none/none.json")) { store, _ -> waitForIdle(); assertEquals(tr("That file couldn't be read, or it is too large"), store.notice) }
        // Past the limit: null, not a crash.
        assertNull((null as InputStream?).chosenText()); assertNull(object : InputStream() { override fun read(): Int = throw java.io.IOException("gone") }.chosenText())
    }

    /** With 200 MB of extensions' lists, in no more memory than a phone gives the app (the tests' own, 512 MB). Its file is a small part of that. */
    @Test fun listsOf200MB() {
        assertTrue(Runtime.getRuntime().maxMemory() < 600_000_000)
        val plugins = (1..400_000).map { PluginInfo("Extension $it", "Extension$it", "https://example.org/lists/builds/Extension$it.cs3") }
        val one = Json.encodeToString(PluginInfo.serializer(), plugins[0]).length
        // The same ones in several lists, as they are held once here: only what is written grows.
        val repos = (1..(200_000_000 / (one * plugins.size) + 1)).map { Repo("https://example.org/$it.json", "List $it", plugins = plugins) }
        for (password in listOf(null, "hunter2")) {
            val text = writeBackup(Backup(saved = Saved(repos = repos)), password)
            assertTrue(text.length < 60_000_000, "${text.length}")
            println("BIG ${text.length} of ${repos.size * plugins.size.toLong() * one}")
            assertEquals(password != null, lockedBackup(text))
        }
    }
    /** 100 MB of bookmarks' pictures and spaces, which don't pack, made and read again. */
    @Test fun picturesOf100MB() {
        val r = java.util.Random(1); val files = (1..100).associate { "bookmark-$it.jpg" to kotlin.io.encoding.Base64.encode(ByteArray(750_000).also(r::nextBytes)) }
        val text = writeBackup(Backup(files = files), "hunter2"); println("BIG pictures ${text.length}")
        assertEquals(files.keys, unlockBackup(text, "hunter2")!!.backup!!.files.keys)
    }
}
