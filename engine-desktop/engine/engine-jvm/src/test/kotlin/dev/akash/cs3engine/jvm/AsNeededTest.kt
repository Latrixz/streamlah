package dev.akash.cs3engine.jvm

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * An extension's classes converted as they are needed (Dex2Jar.open) against a whole conversion (Dex2Jar.convert), and what
 * is kept of them. On the test extension; CS3=<a .cs3, or a folder of them> on others too.
 */
class AsNeededTest {
    private val fixture = File(javaClass.getResource("/SkyStreamTest.cs3")!!.toURI())
    private val files = System.getenv("CS3")?.let(::File)?.let { at -> at.listFiles { f -> f.extension == "cs3" }?.sorted() ?: listOf(at) } ?: listOf(fixture)

    /** What a class is and does: its bytes differ from one conversion to the next (locals' numbers), its calls don't. */
    private fun said(bytes: ByteArray): List<String> {
        val all = ArrayList<String>()
        ClassReader(bytes).accept(object : ClassVisitor(Opcodes.ASM9) {
            override fun visit(version: Int, access: Int, name: String, signature: String?, superName: String?, interfaces: Array<out String>?) { all += "$version $access $name $signature $superName ${interfaces?.toList()}" }
            override fun visitOuterClass(owner: String, name: String?, descriptor: String?) { all += "in $owner $name $descriptor" }
            override fun visitInnerClass(name: String, outerName: String?, innerName: String?, access: Int) { all += "inner $name $outerName $innerName $access" }
            override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor {
                all += "$access $name$descriptor"
                return object : MethodVisitor(Opcodes.ASM9) {
                    override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) { all += "$opcode $owner.$name$descriptor $isInterface" }
                    override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) { all += "$opcode $owner.$name$descriptor" }
                    override fun visitLdcInsn(value: Any?) { all += "$value" }
                }
            }
        }, 0)
        return all.sorted()
    }

    private fun finished(a: Dex2Jar.AsNeeded, seconds: Int = 50) { for (i in 1..seconds * 10) if (a.done) return else Thread.sleep(100); error("not finished") }

    @Test fun sameAsWhole() {
        for (f in files) {
            val whole = Dex2Jar.convert(f, createTempDirectory("whole").toFile())
            val open = assertNotNull(Dex2Jar.open(f, createTempDirectory("needed").toFile()).asNeeded, f.name)
            assertEquals(whole.dexClasses, open.count)
            assertEquals(whole.interfaces.sorted(), open.interfaces().sorted().filter { it in whole.interfaces }, "${f.name}: an interface missed")
            println("NEEDED ${f.name}: ${open.count} classes, whole ${whole.ms} ms, also said to be interfaces: ${open.interfaces() - whole.interfaces}")
            ZipFile(whole.jar).use { zip ->
                for (e in zip.entries()) {
                    val name = e.name.removeSuffix(".class")
                    val bytes = assertNotNull(open.bytes(name), "${f.name}: $name")
                    assertEquals(said(zip.getInputStream(e).use { it.readBytes() }), said(bytes), "${f.name}: $name")
                }
            }
            assertNull(open.bytes("no/such/Thing"))
        }
    }

    /** Many threads asking for the same classes, as a loader is still asked while the rest is converted: then it is all kept, and the loader goes on from there. */
    @Test fun finishesBehindALoader() {
        val cache = createTempDirectory("finish").toFile()
        val open = Dex2Jar.open(fixture, cache); val a = assertNotNull(open.asNeeded)
        assertSame(a, Dex2Jar.open(fixture, cache).asNeeded, "one for every loader of the file")
        val names = ZipFile(Dex2Jar.convert(fixture, createTempDirectory("whole").toFile()).jar).use { z -> z.entries().toList().map { it.name.removeSuffix(".class").replace('/', '.') } }
        fun load(loader: ClassLoader, some: List<String>) = some.count { runCatching { Class.forName(it, false, loader) }.isSuccess }
        PluginClassLoader(open, fixture, javaClass.classLoader).use { loader ->
            val pool = Executors.newFixedThreadPool(4)
            val early = names.take(names.size / 2)
            assertEquals(setOf(early.size), (1..4).map { pool.submit<Int> { load(loader, early) } }.map { it.get() }.toSet())
            pool.shutdown()
            finished(a)
            assertEquals(names.size, load(loader, names), "from the jar now")
            assertNull(a.bytes(names[0].replace('.', '/')))
        }
        val kept = assertNotNull(Dex2Jar.open(fixture, cache).result, "kept for the next start")
        assertTrue(kept.cached); assertEquals(names.size, kept.jvmClasses); assertEquals(0, kept.failedMethods)
        PluginClassLoader(Dex2Jar.open(fixture, cache), fixture, javaClass.classLoader).use { assertEquals(names.size, load(it, names)) }
        assertTrue(File(cache, "v${Dex2Jar.CACHE_VERSION}").list()!!.none { ".tmp" in it })
    }

    /** Not enough disk, or the cache cleared meanwhile: it goes on with what it has in memory. */
    @Test fun goesOnUnkept() {
        val cache = createTempDirectory("unkept").toFile()
        val a = assertNotNull(Dex2Jar.open(fixture, cache).asNeeded)
        val root = File(cache, "v${Dex2Jar.CACHE_VERSION}").apply { deleteRecursively(); writeText("in the way") }
        a.finish()
        assertTrue(!a.done); assertTrue(root.isFile)
        val name = ZipFile(Dex2Jar.convert(fixture, createTempDirectory("whole").toFile()).jar).use { z -> z.entries().toList().first().name.removeSuffix(".class") }
        assertNotNull(a.bytes(name))
    }
}
