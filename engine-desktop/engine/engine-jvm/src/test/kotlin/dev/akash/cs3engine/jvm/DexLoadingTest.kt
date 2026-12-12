package dev.akash.cs3engine.jvm

import dalvik.system.DexClassLoader
import dalvik.system.InMemoryDexClassLoader
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Code an extension loads itself, as MovieFox loads the StreamPlay and StreamHubOne it carries. */
class DexLoadingTest {
    private val fixture = File(javaClass.getResource("/SkyStreamTest.cs3")!!.toURI())
    private val dex = ZipFile(fixture).use { zip -> zip.getInputStream(zip.getEntry("classes.dex")).readBytes() }

    @Test
    fun `DEX given in memory loads as JVM classes under the loader it names`() {
        val root = createTempDirectory("dex").toFile()
        JvmPluginLoader(File(root, "converted"))
        val parent = javaClass.classLoader
        val loader = InMemoryDexClassLoader(ByteBuffer.wrap(dex), parent)
        val plugin = loader.loadClass("dev.akash.cs3test.TestPlugin")
        assertEquals("dev.akash.cs3test.TestPlugin", plugin.name)
        // The engine's classes come from the parent, as on Android.
        assertSame(parent.loadClass("com.lagradost.cloudstream3.plugins.Plugin"), plugin.superclass)
        assertFailsWith<ClassNotFoundException> { loader.loadClass("dev.akash.cs3test.Nothing") }
        // Kept by its contents: given again, it is the same file, and its conversion is found again.
        assertEquals(1, File(root, "dex-loaded").listFiles()!!.size)
        InMemoryDexClassLoader(ByteBuffer.wrap(dex), parent).loadClass("dev.akash.cs3test.TestPlugin")
        assertEquals(1, File(root, "dex-loaded").listFiles()!!.size)
    }

    @Test
    fun `a DEX file loads with DexClassLoader`() {
        val root = createTempDirectory("dex").toFile()
        JvmPluginLoader(File(root, "converted"))
        val file = File(root, "classes.dex").apply { writeBytes(dex) }
        val loader = DexClassLoader(file.path, root.path, null, javaClass.classLoader)
        assertTrue(loader.loadClass("dev.akash.cs3test.TestPlugin").declaredMethods.isNotEmpty())
    }
}
