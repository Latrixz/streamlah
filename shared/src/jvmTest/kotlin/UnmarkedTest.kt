package com.streamlah

import kotlinx.serialization.json.*
import kotlin.test.*

/** Descriptions Mihon's extensions write in Markdown are shown as words (Kayn Scans: "**Type:** Web Novel ... ---", GitHub issue 51). */
class UnmarkedTest {
    @Test fun marks() {
        assertEquals("★★★★ 4.5\nType: Web Novel · Origin: Korean\n\n\n\nA story.", unmarked("★★★★ 4.5\n**Type:** Web Novel · **Origin:** Korean\n\n---\n\nA story."))
        assertEquals("About\n• one\n• two\nsaid", unmarked("## About\n- one\n* two\n> said"))
        assertEquals("Read it here, now slanted so and struck", unmarked("Read it [here](https://x.example/a), *now* _slanted_ `so` and ~~struck~~![p](https://x/p.png)"))
        assertEquals("bold and slanted", unmarked("***bold and slanted***"))
    }
    /** What isn't a mark stays: sums, names, a lone star, what the source escaped. */
    @Test fun words() {
        for (t in listOf("5 * 3 * 2 = 30", "a_name_so and snake_case_too", "Rated 4* by all", "He -- well -- left", "Re:Zero - Part 2", "I <3 you", "#1 of all", "It cost \$5 [sold out]")) assertEquals(t, unmarked(t))
        assertEquals("*not slanted* [1] - so", unmarked("\\*not slanted\\* \\[1\\] \\- so"))
    }
    @Test fun shown() {
        val s = Source("Kayn Scans", "k", manga = "1", types = listOf(NovelParts.KIND))
        val d = MangaParts.details(Title("T", "u", s.id), buildJsonObject { putJsonObject("manga") { put("title", "T"); put("description", "**Type:** Web Novel\n\n---\n\nA story.") } }, s)
        assertEquals("Type: Web Novel  A story.", d.plot)
    }
}
