package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * An iPhone's clock tapped: the page's list in sight goes to its top, not a row across it nor a narrow list beside it; a sheet
 * opened over the page is the one that goes; a chat's list from the bottom is left alone.
 */
@OptIn(ExperimentalTestApi::class)
class ClockTapTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    @Test fun listInSightToTop() = runComposeUiTest {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override val hasWindow = false
            override val clockTaps = true
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
        }
        val s = Store(p, scope)
        lateinit var page: LazyListState; lateinit var row: LazyListState; lateinit var side: LazyListState; lateinit var sheet: LazyListState
        var sheetOpen by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalStore provides s) {
                page = rememberLazyListState(); row = rememberLazyListState(); side = rememberLazyListState(); sheet = rememberLazyListState()
                Box(Modifier.size(390.dp, 800.dp)) {
                    Row(Modifier.fillMaxSize()) {
                        LazyColumn(Modifier.weight(1f).fillMaxHeight().scrollBar(page), page) {
                            item { LazyRow(Modifier.fillMaxWidth().height(80.dp).scrollBar(row), row) { items(40) { BasicText("r$it", Modifier.width(90.dp)) } } }
                            items(300) { BasicText("Title $it", Modifier.height(60.dp)) }
                        }
                        LazyColumn(Modifier.width(60.dp).fillMaxHeight().scrollBar(side), side) { items(100) { BasicText("s$it", Modifier.height(40.dp)) } }
                    }
                    if (sheetOpen) LazyColumn(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().height(560.dp).scrollBar(sheet), sheet) { items(100) { BasicText("Sheet $it", Modifier.height(50.dp)) } }
                }
            }
        }
        waitForIdle()
        runOnIdle { runBlocking { page.scrollToItem(250); row.scrollToItem(20); side.scrollToItem(50) } }
        waitForIdle()
        runOnIdle { ClockTap.tapped() }
        waitUntil(timeoutMillis = 5_000) { page.firstVisibleItemIndex == 0 && page.firstVisibleItemScrollOffset == 0 }
        assertEquals(20, row.firstVisibleItemIndex, "a row across the page stays where it was")
        assertEquals(50, side.firstVisibleItemIndex, "a narrow list beside it stays")

        // A sheet over the page: the sheet goes to its top, the page stays.
        runOnIdle { runBlocking { page.scrollToItem(120) }; sheetOpen = true }
        waitForIdle()
        runOnIdle { runBlocking { sheet.scrollToItem(60) } }
        waitForIdle()
        runOnIdle { ClockTap.tapped() }
        waitUntil(timeoutMillis = 5_000) { sheet.firstVisibleItemIndex == 0 }
        assertEquals(120, page.firstVisibleItemIndex)

        // Closed, the page is the one again.
        runOnIdle { sheetOpen = false }
        waitForIdle()
        runOnIdle { ClockTap.tapped() }
        waitUntil(timeoutMillis = 5_000) { page.firstVisibleItemIndex == 0 }
    }
}
