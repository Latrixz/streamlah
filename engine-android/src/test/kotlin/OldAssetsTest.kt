package dev.akash.cs3engine.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Android before 9.0 opens only files with an AndroidManifest.xml as assets: a .cs3 is given a copy with one. */
class OldAssetsTest {
    private val dir = Files.createTempDirectory("old-assets").toFile()

    private fun cs3(name: String, vararg entries: Pair<String, String>) = File(dir, name).also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for ((n, t) in entries) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }

    @Test fun givenAManifest() {
        val plugin = cs3("Eclipsia.cs3", "manifest.json" to "{}", "assets/" to "", "assets/scrapers/a.js" to "function getStreams() {}")
        val out = File(dir, "out")
        val made = OldAssets.prepare(plugin, out, 23)
        ZipFile(made).use { z ->
            assertNotNull(z.getEntry("AndroidManifest.xml"))
            assertEquals("function getStreams() {}", z.getInputStream(z.getEntry("assets/scrapers/a.js")).readBytes().decodeToString())
            assertEquals("{}", z.getInputStream(z.getEntry("manifest.json")).readBytes().decodeToString())
        }
        // Kept, and made again only when the extension changes.
        assertEquals(made, OldAssets.prepare(plugin, out, 23))
        plugin.writeBytes(plugin.readBytes() + ByteArray(0)); plugin.setLastModified(plugin.lastModified() + 5000)
        val again = OldAssets.prepare(plugin, out, 23)
        assert(again != made && !made.exists() && again.isFile)
    }

    @Test fun leftAsItIs() {
        val plugin = cs3("Has.cs3", "AndroidManifest.xml" to "", "assets/x" to "x")
        assertEquals(plugin, OldAssets.prepare(plugin, File(dir, "out"), 23))
        val plain = cs3("Plain.cs3", "assets/x" to "x")
        assertEquals(plain, OldAssets.prepare(plain, File(dir, "out"), 28))
        ZipFile(plain).use { assertNull(it.getEntry("AndroidManifest.xml")) }
    }
}
