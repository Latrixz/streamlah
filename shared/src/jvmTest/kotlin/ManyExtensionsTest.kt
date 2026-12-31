package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** Rebecca's 2,500 extensions from 60 lists (Discord, on Windows): Extensions draws them, and what is kept is written, without standing still or running out of memory. */
@OptIn(ExperimentalTestApi::class)
class ManyExtensionsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val dir: File = Files.createTempDirectory("many").toFile()
    @AfterTest fun away() { scope.cancel(); dir.deleteRecursively() }

    private fun many(lists: Int = 60, each: Int = 100, added: Int = 42): Saved {
        val repos = (1..lists).map { l -> Repo("https://lists.example/$l/repo.json", "List $l", plugins = (1..each).map { n -> PluginInfo("Ext${if (n < 5) 0 else l}x$n", "Extension $l 新 $n", "https://lists.example/$l/$n.cs3", if (n % 7 == 0) 2 else 1, if (n % 14 == 0) 0 else 1, "What it brings", "en") }) }
        // Every tenth is from before lists were kept apart; the first four of each list share their names.
        val installed = repos.flatMap { r -> r.plugins.take(added).mapIndexed { n, p -> Installed(p.copy(version = 1), "/plugins/${r.name}-${p.internalName}.cs3", listOf(Source("${r.name}/$n", p.name, p.internalName)), if (n % 10 == 9) null else r.url, key = "${r.name} ${p.internalName}") } }
        return Saved(repos = repos, installed = installed)
    }

    /** As each was worked out before, one at a time. */
    @Test fun countsAsBefore() {
        val s = many(12, 30, 20); val x = ExtensionIndex(s.installed, s.repos)
        fun of(repo: Repo) = s.installed.filter { i -> i.repo == repo.url || (i.repo == null && s.repos.firstOrNull { r -> r.plugins.any { it.internalName == i.info.internalName } }?.url == repo.url) }
        fun newer(i: Installed, repo: Repo) = repo.plugins.firstOrNull { it.internalName == i.info.internalName && it.version > i.info.version && it.status != 0 }
        for (r in s.repos) { assertEquals(of(r), x.of(r.url)); for (i in s.installed) assertEquals(newer(i, r), x.newer(i, r)) }
        for (i in s.installed) assertEquals(s.repos.firstOrNull { r -> of(r).any { it.key == i.key } }?.name, x.listName(i))
        val due = s.repos.sumOf { r -> of(r).count { newer(it, r) != null } }
        assertTrue(due > 0); assertEquals(due, x.updates)
        assertEquals(emptyList(), x.of("https://elsewhere/")); assertNull(x.listName(s.installed[0].copy(key = "gone")))
        // A list just read again, not kept yet: what it has now is what counts.
        val anew = s.repos[0].copy(plugins = s.repos[0].plugins.map { it.copy(version = 9) }); assertEquals(9, x.newer(s.installed[0], anew)?.version)
    }

    /** Written a little at a time, the same as whole; a letter of two halves falling where it is cut too. */
    @Test fun longTextIsWrittenAsItIs() = runBlocking {
        val p: Platform = DesktopPlatform(dir, File("/tmp/none"), scope)
        for (t in listOf("", "a", "x".repeat((1 shl 16) - 1) + "😀新" + "é".repeat(200_000))) { p.write("long.json", t); assertEquals(t, p.read("long.json")); assertContentEquals(t.encodeToByteArray(), File(dir, "long.json").readBytes()) }
    }

    /** What is saved is written as it is made: the same as one text of it, in a small part of that text's memory; one that fails leaves the old. */
    @Test fun savedWithoutOneLongText() = runBlocking {
        val json = Json { explicitNulls = false }; val s = many(); val text = json.encodeToString(s); val f = File(dir, "direct.json")
        val mem = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        fun used(what: () -> Unit): Long { what(); val at = mem.currentThreadAllocatedBytes; what(); return mem.currentThreadAllocatedBytes - at }
        val whole = used { f.writeThrough(json.encodeToString(s)) }; val pieces = used { f.writeJson(json, Saved.serializer(), s, true) }
        println("MANY saved: ${text.length} letters; as one text $whole bytes of memory, in pieces $pieces")
        assertEquals(text, f.readText()); assertTrue(pieces < whole / 4, "$pieces of $whole")
        val p: Platform = DesktopPlatform(dir, File("/tmp/none"), scope)
        p.writeJson(SAVED, json, Saved.serializer(), s); assertEquals(text, p.read(SAVED)); assertEquals(s, json.decodeFromString<Saved>(p.read(SAVED)!!))
        val bad = object : kotlinx.serialization.KSerializer<Saved> by Saved.serializer() { override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: Saved) { Saved.serializer().serialize(encoder, value); throw OutOfMemoryError("made up") } }
        assertFailsWith<OutOfMemoryError> { p.writeJson(SAVED, json, bad, Saved()) }
        assertEquals(text, p.read(SAVED)); assertFalse(File(dir, "$SAVED.tmp").exists())
    }

    private fun store(s: Saved): Store {
        val text = Json { encodeDefaults = true }.encodeToString(s)
        val p = object : Platform by DesktopPlatform(dir, File("/tmp/none"), scope) {
            override suspend fun read(name: String) = if (name == SAVED) text else null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = throw java.io.IOException("HTTP 404")
            override suspend fun engine(request: String) = """{"id":1,"result":{}}"""
            override suspend fun tip(path: String) = ""
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }

    /** Installed, and all of them to choose from: only those in sight are drawn, joined as one card, each with its list's name. */
    @Test fun drawnAsTheyComeIntoSight() = runComposeUiTest {
        val s = store(many()); assertEquals(2520, s.saved.installed.size)
        val nav = Nav()
        var t = System.nanoTime()
        fun took(what: String): Long { val ms = (System.nanoTime() - t) / 1_000_000; println("MANY $what $ms ms"); t = System.nanoTime(); return ms }
        setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1100.dp, 800.dp).background(Ink.base)) { ExtensionsScreen(remember { Screen.Extensions(Kind.CloudStream) }, nav) } } }
        waitForIdle(); took("opened")
        onAllNodesWithText(tr("Select"))[0].performClick(); waitForIdle(); took("to choose from")
        val rows = onAllNodes(hasText("Extension 1 新", substring = true) and hasClickAction()).fetchSemanticsNodes()
        assertTrue(rows.size in 3..40, "${rows.size} rows drawn of 2,520")
        for ((a, b) in rows.map { it.boundsInRoot }.sortedBy { it.top }.zipWithNext()) assertTrue(kotlin.math.abs(b.top - a.bottom) < 2.5f, "a gap in the card: $a, $b")
        onAllNodesWithText("List 1").onFirst().assertExists()
        onAllNodes(hasText("Extension 1 新 2") and hasClickAction()).onFirst().performClick(); waitForIdle(); took("one chosen")
        onNodeWithText(tr("{1} selected", 1)).assertExists()
    }
}
