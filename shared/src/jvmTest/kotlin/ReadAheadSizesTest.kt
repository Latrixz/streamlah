package com.streamlah

import kotlin.test.*

/** Read ahead on computers: a phone's small sizes for old ones, and what suits a computer by the memory it has. */
class ReadAheadSizesTest {
    @Test fun smallOnesEverywhere() {
        for (mb in listOf(0L, 1_900L, 3_900L, 8_000L, 32_000L)) assertEquals(listOf(16, 32, 64, 128), readAheads(mb).take(4), "$mb MB")
        assertEquals(128, readAheads(1_000).last()); assertEquals(256, readAheads(2_000).last())
        assertEquals(512, readAheads(3_900).last()); assertEquals(1024, readAheads(16_000).last())
    }
    @Test fun anOldComputerKeepsLess() {
        val client = okhttp3.OkHttpClient(); val dir = java.io.File("build")
        fun host(chosen: Int, mb: Long) = JvmHost(client, dir, chosen, mb).let { it.buffer to it.behind }
        assertEquals(160 to 300, host(0, 16_000)); assertEquals(160 to 300, host(0, 0))
        assertEquals(96 to 64, host(0, 3_900)); assertEquals(48 to 24, host(0, 1_900))
        // Chosen small: no more behind than ahead, on any computer. Chosen large: what suits it.
        assertEquals(16, host(16, 16_000).second); assertEquals(64, host(64, 16_000).second); assertEquals(300, host(128, 16_000).second)
    }
    /** A size chosen before the list changed goes on, and shows as chosen. */
    @Test fun anOldChoiceShows() {
        assertEquals(listOf(16, 32, 64, 100, 128), readAheadSizes(listOf(16, 32, 64, 128), 100))
        assertEquals(listOf(16, 32), readAheadSizes(listOf(16, 32), 32)); assertEquals(listOf(16, 32), readAheadSizes(listOf(16, 32), 0))
    }
}
