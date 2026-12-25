package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.*

/**
 * Collections of manga and novels alone, made before their planner was a reader's and never planned, open as their covers once
 * (Discord #general, Dan: Mihon's categories had come in as planners); what was planned, made since or mixed with shows stays.
 */
class ReadingCoversTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun manga(n: String) = Title(n, "/$n", "x/Asura", type = MangaParts.KIND)
    private fun id(at: Long) = "c" + at.toString(36) + "5"

    @Test fun oldReadingCollectionsOpenAsCovers() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("covers").toFile()
        try {
            val old = id(READER_PLANNER - 86_400_000L); val newer = id(READER_PLANNER + 1000)
            val drama = Title("Moving", "/m", "x/Kisskh", type = "AsianDrama")
            val saved = Saved(collections = listOf(
                OwnList(old, "Planning", listOf(manga("Tower of God"), manga("Solo Leveling"))),
                OwnList(old + "1", "Arranged", listOf(manga("Omniscient Reader")), order = listOf("x")),
                OwnList(old + "2", "With a goal", listOf(manga("Lookism")), goal = Goal(perWeek = 10)),
                OwnList(old + "3", "Mixed", listOf(manga("Eleceed"), drama)),
                OwnList(newer, "Made since", listOf(manga("Wind Breaker"))),
                OwnList(old + "4", "Empty"),
            ))
            File(dir, "saved.json").writeText(Json.encodeToString(Saved.serializer(), saved))
            suspend fun started(): Store { val s = Store(DesktopPlatform(dir, File("/tmp/none"), scope), scope); s.start().join(); return s }
            val s = started()
            val grid = s.saved.collections.associate { it.name to it.grid }
            assertEquals(mapOf("Planning" to true, "Arranged" to false, "With a goal" to false, "Mixed" to false, "Made since" to false, "Empty" to false), grid)
            // Chosen as a planner again afterwards, it stays one: once on each device for each profile.
            s.showGrid(old, false)
            withTimeoutOrNull(5000) { while (!File(dir, "saved.json").readText().let { t -> Json { ignoreUnknownKeys = true }.decodeFromString(Saved.serializer(), t).collections.first { it.id == old }.grid.not() }) delay(10) } ?: fail("not saved")
            delay(200)
            assertFalse(started().saved.collections.first { it.id == old }.grid)
        } finally { dir.deleteRecursively() }
    }
}
