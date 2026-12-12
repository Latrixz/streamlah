package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test

/** LOOKS=<dir>: a manga's Tracking cards on a phone (AniList partway, MyAnimeList with no end yet), in English, Tamil and Chinese. */
@OptIn(ExperimentalTestApi::class)
class TrackedLooks {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
    private val store by lazy { Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) }
    private val t = Title("Regressing as the Reincarnated Bastard of the Sword Clan", "x", "s", null, type = MangaParts.KIND)

    @Test fun looks() {
        val dir = System.getenv("LOOKS") ?: return
        for (lang in listOf("en", "ta", "zh")) {
            kotlinx.coroutines.runBlocking { Lang.use(lang) }
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalStore provides store, LocalDensity provides Density(2f), LocalType provides rememberType(false)) {
                        Column(Modifier.width(360.dp).background(Ink.base).padding(16.dp), Arrangement.spacedBy(10.dp)) {
                            TrackedCard(Standing(Tracker.AniList, OnList.Watching, 45, 124, "The Bastard of Swordborne"), true, t) {}
                            TrackedCard(Standing(Tracker.Mal, OnList.Paused, 12, null, null), true, t) {}
                            TrackedCard(Standing(Tracker.AniList, OnList.Planning, 0, 24, "Frieren"), false, t) {}
                        }
                    }
                }
                waitForIdle()
                File(dir).mkdirs()
                File(dir, "tracked-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
            }
        }
        Lang.words = emptyMap()
    }
}
