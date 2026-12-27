package dev.akash.cs3engine.jvm

import dev.akash.cs3engine.Behind
import dev.akash.cs3engine.LoadedClasses
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** As Eclipsia's: a server's map of words, reached from an object through others. */
class Gates { class Gate(val url: String, val headers: Map<String, String>, var at: Long); class Text(val bytes: ByteArray)
    val gates = LinkedHashMap<String, Gate>(); val texts = LinkedHashMap<String, Text>() }
class Owner { val server by lazy { Gates() }; var self: Any? = null }
object Extension { @JvmField val owner = Owner() }

class BehindTest {
    private class Loader(parent: ClassLoader) : ClassLoader(parent), LoadedClasses {
        private val made = ArrayList<Class<*>>()
        override val loaded get() = made.toList()
        override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(this) {
            if (!name.startsWith("dev.akash.cs3engine.jvm.")) return super.loadClass(name, resolve)
            findLoadedClass(name) ?: parent.getResourceAsStream(name.replace('.', '/') + ".class")!!.use { it.readBytes() }.let { defineClass(name, it, 0, it.size) }.also { made += it }
        }
    }

    @Test
    fun `an address of an extension's own server is told for what it stands for`() {
        val loader = Loader(javaClass.classLoader)
        val owner = loader.loadClass("dev.akash.cs3engine.jvm.Extension").let { Class.forName(it.name, true, loader) }.getField("owner").get(null)
        owner.javaClass.getMethod("setSelf", Any::class.java).invoke(owner, owner)
        val server = owner.javaClass.getMethod("getServer").invoke(owner)
        @Suppress("UNCHECKED_CAST") val gates = server.javaClass.getMethod("getGates").invoke(server) as MutableMap<String, Any>
        @Suppress("UNCHECKED_CAST") val texts = server.javaClass.getMethod("getTexts").invoke(server) as MutableMap<String, Any>
        val word = "0123456789abcdef0123456789abcdef"
        fun gate(url: String) = loader.loadClass("dev.akash.cs3engine.jvm.Gates\$Gate").constructors.single().newInstance(url, mapOf("Referer" to "https://r/"), 5L)
        gates[word] = gate("https://far/list.m3u8"); gates["b".repeat(32)] = gate("http://127.0.0.1:9/g/other")
        texts["c".repeat(32)] = loader.loadClass("dev.akash.cs3engine.jvm.Gates\$Text").constructors.single().newInstance(ByteArray(3))

        val found = Behind.find("http://127.0.0.1:4000/g/$word.m3u8", loader)!!
        assertEquals("https://far/list.m3u8", found.url); assertEquals(mapOf("Referer" to "https://r/"), found.headers)
        gates["d".repeat(32)] = gate("https://far/later.m3u8")
        assertEquals("https://far/later.m3u8", Behind.find("http://127.0.0.1:4000/g/${"d".repeat(32)}.m3u8", loader)?.url, "one given after the map was found")
        assertNull(Behind.find("http://127.0.0.1:4000/g/${"a".repeat(32)}.m3u8", loader), "not one it gave")
        assertNull(Behind.find("http://127.0.0.1:4000/g/${"b".repeat(32)}.m3u8", loader), "one on the device again")
        assertNull(Behind.find("http://127.0.0.1:4000/p/${"c".repeat(32)}.m3u8", loader), "a list it wrote itself")
        assertNull(Behind.find("https://far/g/$word.m3u8", loader)); assertNull(Behind.find("http://127.0.0.1:4000/x", loader))
    }
}
