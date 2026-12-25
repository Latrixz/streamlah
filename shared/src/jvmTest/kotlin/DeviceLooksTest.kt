package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The reader's bar where the model on this device is short of memory: on a phone, in long and short words (LOOKS=dir saves them). */
@OptIn(ExperimentalTestApi::class)
class DeviceLooksTest {
    @Test fun memoryShortBar() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        runBlocking { store.start().join() }
        var google = 0; var again = 0
        var lang by mutableStateOf("en")
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false,
            androidx.compose.ui.platform.LocalLayoutDirection provides if (lang == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
            key(lang) { Box(Modifier.size(390.dp, 420.dp).background(Ink.base)) { MemoryShortBar(Modifier.align(Alignment.TopCenter), { google++ }, { again++ }) } }
        } }
        for (l in listOf("en", "ta", "zh", "ar")) {
            runBlocking { Lang.use(l) }; runOnIdle { lang = l }
            repeat(4) { Thread.sleep(100); waitForIdle() }
            onNodeWithText(tr("Not enough memory free to translate here")).assertExists()
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "memory-short-$l.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        }
        runBlocking { Lang.use("en") }; runOnIdle { lang = "en" }; waitForIdle()
        onNodeWithText(tr("Google for this chapter")).performClick(); onNodeWithText(tr("Try again")).performClick(); waitForIdle()
        assertEquals(1 to 1, google to again)
        scope.cancel()
    }
}
