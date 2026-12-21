package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

/** The finger or face on a phone (the owner chose design A, 2026-12-21): its key in the pad's corner, the space's button beside Use PIN. */
@OptIn(ExperimentalTestApi::class)
class BiometricLooksTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    /** How many prompts the phone showed; none of them the person's. */
    private var prompts = 0

    private fun store(where: String, bio: Biometric?): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val tv = where == "tv"; val touch = where == "phone"
        val p = object : Platform by real {
            override val isTv = tv; override val hasTouch = touch; override val hasWindow = !tv && !touch
            override val keyed get() = tv
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override fun biometric() = bio
            override suspend fun askBiometric(title: String, back: String): Boolean { prompts++; return false }
            override suspend fun takeBehindBiometric(name: String, title: String, back: String): String? { prompts++; return null }
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }
    private fun areaOf(where: String): Pair<Dp, Dp> = when (where) { "phone" -> 360.dp to 740.dp; "tv" -> 960.dp to 540.dp; else -> 1280.dp to 800.dp }
    private fun ComposeUiTest.snap(name: String) = System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "bio-$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }

    /** A locked profile's pad: the phone asks at once, and again from the key where ✕ was, Cancel under the pad. A TV keeps ✕ and asks nothing. */
    @Test fun keyOnThePad() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
            try {
                val s = store(where, Biometric(BioKind.FaceId, BioKind.FaceId)); prompts = 0
                runBlocking { Lang.use(lang) }
                var asked = 0; var cancelled = 0
                val (w, h) = areaOf(where)
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) {
                    Box(Modifier.size(w, h).background(Ink.base)) { PinPad(tr("Enter the PIN for {1}", "Lims"), 3, { false }, {}, { cancelled++ }, bio = BioKind.FaceId, byBio = { asked++ }, bioAtOnce = true) }
                } }
                waitForIdle()
                if (where == "tv") {
                    assertEquals(0, asked, "a TV asks nothing")
                    onAllNodesWithContentDescription(tr("Use Face ID")).assertCountEquals(0)
                    onAllNodesWithText(tr("Cancel")).assertCountEquals(0)
                } else {
                    assertEquals(1, asked, "asked as it opens")
                    onNodeWithContentDescription(tr("Use Face ID")).assertExists().performClick(); waitForIdle()
                    assertEquals(2, asked, "asked again from the key")
                    onNodeWithText(tr("Cancel")).assertExists()
                    snap("pad-$where-$lang")
                    onNodeWithText(tr("Cancel")).performClick(); waitForIdle()
                    assertEquals(1, cancelled)
                }
            } finally { runBlocking { Lang.use("en") } }
        }
    }

    /** While the face is asked the keys are put away and typing does nothing; when it is done, touches go nowhere a moment
     *  (Idle.deafUntil), so taps meant for the pad don't land on what it opened (a show's Play on Home, as the owner found). */
    @Test fun noTapsThroughTheFace() = runComposeUiTest {
        val s = store("phone", Biometric(BioKind.FaceId, BioKind.FaceId))
        val face = kotlinx.coroutines.CompletableDeferred<Unit>()
        var typed = 0
        setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides false) {
            Box(Modifier.size(360.dp, 740.dp).background(Ink.base)) { PinPad(tr("Enter the PIN for {1}", "Lims"), 3, { typed++; false }, {}, {}, bio = BioKind.FaceId, byBio = { face.await() }, bioAtOnce = true) }
        } }
        waitForIdle(); Idle.deafUntil = 0L
        snap("looking")
        for (d in "1234") onNodeWithText("$d").performClick()
        waitForIdle()
        assertEquals(0, typed, "nothing typed while the face is asked")
        face.complete(Unit); waitForIdle()
        assertTrue(Idle.deafUntil > s.platform.now(), "touches go nowhere a moment after")
        Idle.deafUntil = 0L
    }

    /** The space's box: Use fingerprint beside Use PIN for everyone with a strong one, never asked by itself; a miss says the same as any.
     *  Only a weak face: no button. A TV: none. */
    @Test fun spaceButtonForEveryone() {
        for ((where, lang, bio) in listOf(Triple("phone", "en", Biometric(BioKind.Either, BioKind.Fingerprint)), Triple("phone", "ta", Biometric(BioKind.Either, BioKind.Fingerprint)),
                Triple("phone", "zh", Biometric(BioKind.FaceId, BioKind.FaceId)), Triple("phone", "en", Biometric(BioKind.Face, null)), Triple("tv", "en", Biometric(BioKind.Fingerprint, BioKind.Fingerprint)))) runComposeUiTest {
            try {
                val s = store(where, bio); prompts = 0
                runBlocking { Lang.use(lang) }
                val (w, h) = areaOf(where)
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides (where != "phone")) {
                    Box(Modifier.size(w, h).background(Ink.base)) { SpaceBox(false) {} }
                } }
                waitForIdle()
                assertEquals(0, prompts, "never asked by itself")
                onNodeWithText(tr("Use PIN")).assertExists()
                val strong = bio.strong?.takeIf { where != "tv" }
                if (strong == null) { for (k in BioKind.entries) onAllNodesWithText(k.use).assertCountEquals(0); return@runComposeUiTest }
                snap("space-$where-$lang-${strong.name}")
                onNodeWithText(strong.use).assertExists().performClick(); waitForIdle()
                assertEquals(1, prompts)
                onNodeWithText(tr("Nothing opened that way. Type its password")).assertExists()
                // From the space's PIN pad too: its key, where ✕ was.
                onNodeWithText(tr("Use PIN")).performClick(); waitForIdle()
                onNodeWithContentDescription(strong.use).assertExists()
                snap("space-pad-$where-$lang-${strong.name}")
            } finally { runBlocking { Lang.use("en") } }
        }
    }
}
