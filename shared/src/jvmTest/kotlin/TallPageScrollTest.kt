package com.streamlah

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A long page's piece ([TallPage]) let go before it was read (scrolled past) is no broken page. It was taken for one, and
 * the page fell back to being read whole, shrunk to fit and blown up again: the owner's Aqua Manga page on a Mac, blurred
 * where the site showed it sharp (2026-12-16).
 */
class TallPageScrollTest {
    /** As pagePiece reads: on another thread, anything that goes wrong (being let go too) kept in and answered as null. */
    private suspend fun slowRead(): ImageBitmap? = withContext(Dispatchers.Default) { runCatching { delay(5_000); null as ImageBitmap? }.getOrNull() }

    @Test fun letGoIsNotBroken() = runBlocking {
        var broken = 0
        val job = launch { pieceOr({ broken++ }) { slowRead() } }
        delay(100); job.cancel(); job.join()
        assertEquals(0, broken)
    }

    @Test fun unreadableIsBroken() = runBlocking {
        var broken = 0
        pieceOr({ broken++ }) { null }
        pieceOr({ broken++ }) { error("not a picture") }
        assertEquals(2, broken)
    }
}
