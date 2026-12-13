package com.streamlah

import kotlinx.serialization.json.*
import kotlin.test.*

/**
 * A manga whose source has a chapter from more than one group (each group's scanlation) is chosen between by group, as a
 * user asked: each chapter carries its group, and the next chapter is its group's. One group, or groups that never meet
 * on a chapter (one took over from another), stays one list, as before.
 */
class ScanlationsTest {
    private val source = Source("Comix", "mihon")
    private val title = Title("Firefly Wedding", "/m/1", "mihon/comix", type = MangaParts.KIND)

    private fun chapters(vararg c: Pair<Double, String?>) = buildJsonObject {
        put("manga", buildJsonObject { put("title", "Firefly Wedding") })
        // The source lists the newest first.
        putJsonArray("chapters") { for ((n, by) in c.reversed()) addJsonObject { put("name", "Chapter ${n.toInt()}"); put("number", n); put("url", "/c/$n/$by"); if (by != null) put("scanlator", by) } }
    }

    @Test fun byGroup() {
        val d = MangaParts.details(title, chapters(1.0 to "Comikey", 1.0 to "VIZ Media", 2.0 to "Comikey", 2.0 to "VIZ Media", 3.0 to "Comikey", 3.0 to null), source)
        assertEquals(listOf("Comikey", "VIZ Media", "Comikey", "VIZ Media", "Comikey", tr("Unknown group")), d.episodes.map { it.dub })
        assertEquals("Comikey", d.episodes[0].plot)
        // Read from Comikey's, the next is Comikey's second, not VIZ Media's first.
        val line = queue(d.episodes, d.episodes[0])
        assertEquals(listOf(1, 2, 3), line.map { it.number })
        assertTrue(line.all { it.dub == "Comikey" })
    }

    @Test fun oneListWhereTheyNeverMeet() {
        // One group alone.
        assertTrue(MangaParts.details(title, chapters(1.0 to "Comikey", 2.0 to "Comikey"), source).episodes.all { it.dub == null })
        // One group took over from another: no chapter from both.
        val d = MangaParts.details(title, chapters(1.0 to "Kaori", 2.0 to "Kaori", 3.0 to "Lovesick Alley"), source)
        assertTrue(d.episodes.all { it.dub == null })
        assertEquals(listOf("Kaori", "Kaori", "Lovesick Alley"), d.episodes.map { it.plot })
        // Chapters without a number (below 0) don't count as the same chapter.
        assertTrue(MangaParts.details(title, chapters(-1.0 to "A", -1.0 to "B"), source).episodes.all { it.dub == null })
    }
}
