package com.streamlah.compose.light

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every call of Compose's that extensions' screens make is here, by its exact name and types: calls.txt, read out of the
 * extensions themselves by tools/compose-calls.py. One missing would fail its screen as it opens.
 */
class CallsTest {
    private class Has(val over: List<String>, val all: Set<String>)
    private val read = HashMap<String, Has?>()
    private fun has(name: String): Has? = read.getOrPut(name) {
        val bytes = javaClass.classLoader.getResourceAsStream("$name.class")?.use { it.readBytes() } ?: return@getOrPut null
        val over = ArrayList<String>(); val all = HashSet<String>()
        ClassReader(bytes).accept(object : ClassVisitor(Opcodes.ASM9) {
            override fun visit(v: Int, access: Int, n: String, sig: String?, sup: String?, interfaces: Array<out String>?) { sup?.let(over::add); interfaces?.let(over::addAll) }
            override fun visitMethod(access: Int, n: String, d: String, s: String?, e: Array<out String>?): MethodVisitor? { if (access and Opcodes.ACC_PRIVATE == 0) all += n + d; return null }
            override fun visitField(access: Int, n: String, d: String, s: String?, v: Any?): FieldVisitor? { if (access and Opcodes.ACC_PRIVATE == 0) all += "$n:$d"; return null }
        }, ClassReader.SKIP_CODE)
        Has(over, all)
    }
    private fun there(name: String, member: String): Boolean = has(name)?.let { member in it.all || it.over.any { o -> there(o, member) } } ?: false

    @Test fun everyCallExtensionsMake() {
        val calls = javaClass.getResourceAsStream("/calls.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() }.map { it.split('\t') }
        assertTrue(calls.size > 200, "the calls were read")
        assertEquals("", calls.filterNot { (c, m) -> there(c, m) }.joinToString("\n") { (c, m) -> "$c $m" })
    }
}
