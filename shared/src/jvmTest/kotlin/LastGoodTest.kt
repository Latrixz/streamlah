package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * What is saved outlives a phone that died as it was written (Discord: Du5ht, all gone after a flat battery) and a part of it this
 * version can't read (jeckson, after an update): the rest of it, else its last good copy, else what sync has.
 */
class LastGoodTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scopes = ArrayList<CoroutineScope>()
    private val all = File.createTempFile("last", "").let { it.delete(); it.mkdirs(); it }
    private var dir = File(all, "0").apply { mkdirs() }
    @AfterTest fun end() { scopes.forEach { it.cancel() }; pool.close(); all.deleteRecursively() }
    private fun film(n: String) = Title(n, "https://x/$n", "Src/Src", type = "Movie")
    private fun text(vararg names: String) = Json.encodeToString(Saved.serializer(), Saved(library = names.map(::film)))
    private fun file(name: String) = File(dir, name)
    private fun started(): Store = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + pool).also { scopes += it }
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real { override suspend fun fetch(url: String): String = throw Exception("offline") }
        withContext(pool) { Store(p, scope).also { it.start().join() } }
    }
    private fun names(s: Store) = s.saved.library.map { it.name }

    @Test fun emptyFileGivesTheCopy() {
        for ((n, lost) in listOf("", "\u0000".repeat(4000), text("a", "b").dropLast(40)).withIndex()) {
            // A folder each: the store before is still open, and writes in its own.
            dir = File(all, "$n").apply { mkdirs() }
            file(SAVED).writeText(lost); file(SAVED_LAST).writeText(text("a", "b"))
            val s = started(); assertEquals(listOf("a", "b"), names(s)); assertTrue(s.notice.orEmpty().contains("last good copy"), s.notice)
        }
    }
    @Test fun missingFileGivesTheCopy() { file(SAVED_LAST).writeText(text("a")); assertEquals(listOf("a"), names(started())) }
    @Test fun wellIsNotTheCopy() {
        file(SAVED).writeText(text("new")); file(SAVED_LAST).writeText(text("old"))
        val s = started(); assertEquals(listOf("new"), names(s)); assertFalse(s.notice.orEmpty().contains("damaged"))
    }
    @Test fun firstDaySaysNothing() { val s = started(); assertTrue(names(s).isEmpty()); assertFalse(s.notice.orEmpty().contains("damaged")) }
    @Test fun lostIsSaid() { file(SAVED).writeText(""); val s = started(); assertTrue(s.notice.orEmpty().contains("Restore a backup"), s.notice); assertFalse(file("saved.unread.json").exists()) }
    /** One film and one setting of a kind unknown here: they alone go, and the file is put aside as it was. */
    @Test fun onlyWhatCannotBeReadGoes() {
        val o = Json.parseToJsonElement(text("a", "b", "c")).jsonObject
        val lib = o["library"]!!.jsonArray.mapIndexed { i, t -> if (i == 1) JsonPrimitive(7) else t }
        val odd = JsonObject(o + mapOf("library" to JsonArray(lib), "prefs" to buildJsonObject { put("bookSize", "large"); put("translateTo", "th") })).toString()
        file(SAVED).writeText(odd); file(SAVED_LAST).writeText(text("old"))
        val s = started(); assertEquals(listOf("a", "c"), names(s)); assertEquals("th", s.prefs.translateTo)
        assertEquals(odd, file("saved.unread.json").readText())
    }
    /** The copy is made of what is there, and a reset leaves nothing in it. */
    @Test fun copyFollows() {
        file(SAVED).writeText(text("a")); val s = started()
        runBlocking { withContext(pool) { s.keepLast() } }; assertTrue("https://x/a" in file(SAVED_LAST).readText()); assertTrue(file(SYNC_LAST).exists())
        runBlocking { withContext(pool) { s.reset(false).join() } }; assertFalse("https://x/a" in file(SAVED_LAST).readText())
    }
    /** Many writers of one file at once: whole each time. */
    @Test fun writersTakeTurns() = runBlocking {
        val scope = CoroutineScope(SupervisorJob()).also { scopes += it }; val p = DesktopPlatform(dir, dir, scope)
        val all = (0 until 40).map { n -> "$n:" + "x".repeat(20_000 + n * 500) }
        all.map { t -> launch(Dispatchers.IO) { p.write("many.json", t) } }.joinAll()
        assertTrue(p.read("many.json") in all)
    }
}
