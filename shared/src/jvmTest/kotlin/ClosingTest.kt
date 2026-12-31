package com.streamlah

import java.io.File
import java.util.concurrent.Executors
import kotlin.test.*
import kotlinx.coroutines.*

/** The app closed on a computer: its window's thread waits for the last save (Main.kt, leave), and nothing chosen before it is lost. */
class ClosingTest {
    /** jeckson (Discord, Windows, 1.5.2): Choose your language came back at every start. Closed while an earlier save was still being written. */
    @Test fun closedWhileSaving() {
        val window = Executors.newSingleThreadExecutor { Thread(it, "window").apply { isDaemon = true } }.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + window); val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val slow = java.util.concurrent.atomic.AtomicBoolean(); val writing = CompletableDeferred<Unit>()
        val disk = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { if (name == SAVED && slow.get()) { writing.complete(Unit); Thread.sleep(700) }; files[name] = text }
        }
        runBlocking {
            val s = Store(disk, scope); withContext(window) { s.start() }.join(); delay(500); slow.set(true)
            withContext(window) { s.setPrefs { it.copy(size = 120) } }; writing.await()
            // As Main.kt's leave does: the window's thread stands still until it is done, or 4.5 s.
            withContext(window) {
                s.languagesChosen()
                Thread { runBlocking { withTimeoutOrNull(4_000) { s.leaving(closing = true) } } }.apply { isDaemon = true; start(); join(4_500) }
                assertTrue(files[SAVED]!!.contains("\"langAsked\":true"), "What was chosen last wasn't saved as the app closed")
            }
        }
        scope.cancel()
    }
    /** Started again while the first is closing: it waits and opens. While the first is simply open: it hands over and goes. */
    @Test fun startedWhileClosing() {
        val dir = File.createTempFile("one", "").apply { delete(); mkdirs() }
        try {
            val heard = java.util.concurrent.CopyOnWriteArrayList<String>(); val first = OneWindow(dir); first.listen { heard += it }
            assertTrue(OneWindow(dir).hand("streamlah://a")); Thread.sleep(100); assertEquals(listOf("streamlah://a"), heard.toList())
            first.closing()
            val gone = Thread { Thread.sleep(600); File(dir, "open").delete() }.apply { start() }
            val from = System.currentTimeMillis(); assertFalse(OneWindow(dir).hand("streamlah://b"), "It went, and nothing opened")
            assertTrue(System.currentTimeMillis() - from >= 500, "It didn't wait for the one closing"); gone.join(); assertEquals(1, heard.size)
            // One that never goes isn't waited for forever.
            OneWindow(dir).apply { listen {}; closing() }; assertFalse(OneWindow(dir).hand("", most = 300))
        } finally { dir.deleteRecursively() }
    }
    /** Something holds the file so that it can't be replaced: it is written into. */
    @Test fun heldFile() {
        val dir = File.createTempFile("held", "").apply { delete(); mkdirs() }
        try {
            val to = File(dir, SAVED).apply { writeText("old, and longer than the new") }; val t = File(dir, "$SAVED.tmp").apply { writeText("new") }; var tries = 0
            putInPlace(t, to, SAVED) { _, _ -> tries++; throw java.nio.file.AccessDeniedException(to.path) }
            assertEquals(6, tries); assertEquals("new", to.readText()); assertFalse(t.exists())
            t.writeText("newer"); putInPlace(t, to, SAVED); assertEquals("newer", to.readText())
        } finally { dir.deleteRecursively() }
    }
}
