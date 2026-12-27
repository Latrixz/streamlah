package dev.akash.cs3engine.jvm

import com.googlecode.d2j.dex.Dex2Asm
import com.googlecode.d2j.node.DexFileNode
import com.googlecode.d2j.node.DexMethodNode
import com.googlecode.d2j.reader.DexFileReader
import com.googlecode.d2j.reader.MultiDexFileReader
import com.googlecode.dex2jar.ir.IrMethod
import com.googlecode.dex2jar.ir.stmt.LabelStmt
import com.googlecode.dex2jar.ir.ts.Transformer
import dev.akash.cs3engine.jvm.ir.CopiesGone
import dev.akash.cs3engine.jvm.ir.OutOfSsa
import dev.akash.cs3engine.jvm.ir.Registers
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.stream.Collectors
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Streamlah's own three steps of the conversion (OutOfSsa, Registers, CopiesGone) against dex2jar's they stand in for:
 * each method, brought to where the step begins, goes through both and must come out the same. On the test extension;
 * CS3=<a .cs3, or a folder of them> on others too (methods over 3000 statements are left out unless BIG=1: dex2jar's own
 * take minutes and gigabytes on those).
 */
class FasterStepsTest {
    private class Steps : Dex2Asm() {
        val copies: Transformer = T_REMOVE_LOCAL
        val outOfSsa: Transformer = T_UNSSA
        val registers: Transformer = T_IR_2_J_REG_ASSIGN
        fun ir(node: DexMethodNode): IrMethod = dex2ir(node)
        fun before(ir: IrMethod) { T_CLEAN_LABEL.transform(ir); T_DEAD_CODE.transform(ir) }
        fun between(ir: IrMethod) {
            T_REMOVE_CONST.transform(ir); T_ZERO.transform(ir)
            if (T_NPE.transformReportChanged(ir)) { T_DEAD_CODE.transform(ir); T_REMOVE_LOCAL.transform(ir); T_REMOVE_CONST.transform(ir) }
            T_NEW.transform(ir); T_FILL_ARRAY.transform(ir); T_AGG.transform(ir); T_MULTI_ARRAY.transform(ir); T_VOID_INVOKE.transform(ir)
            T_DEAD_CODE.transform(ir); T_REMOVE_LOCAL.transform(ir); T_REMOVE_CONST.transform(ir); T_TYPE.transform(ir)
        }
    }

    /** A copy to try a step on. IrMethod.clone gives phiLabels labels that aren't the statements': they are found again. */
    private fun copy(ir: IrMethod): IrMethod = ir.clone().also { c ->
        c.locals.forEachIndexed { i, l -> l.lsIndex = i }
        if (ir.phiLabels != null) c.phiLabels = c.stmts.filterIsInstance<LabelStmt>().filter { !it.phis.isNullOrEmpty() }.toMutableList()
    }

    /** All of [ir], its locals by number, what a phi may be in order (dex2jar's is that of a hash). */
    private fun said(ir: IrMethod, numbered: Boolean): String {
        if (numbered) ir.locals.forEachIndexed { i, l -> l.lsIndex = i }
        ir.stmts.filterIsInstance<LabelStmt>().forEachIndexed { i, l -> l.displayName = "L$i"; l.phis?.forEach { p -> p.op2.ops = p.op2.ops.sortedBy { it.toString() }.toTypedArray() } }
        return ir.stmts.joinToString("\n") { s -> s.toString() + ((s as? LabelStmt)?.phis?.map { it.toString() }?.sorted() ?: "") } + ir.locals.map { it.toString() + it.valueType }
    }

    private fun same(file: File) {
        val steps = Steps()
        val dex = DexFileNode()
        MultiDexFileReader.open(file.readBytes()).accept(dex, DexFileReader.SKIP_DEBUG or DexFileReader.DONT_SANITIZE_NAMES or DexFileReader.IGNORE_READ_EXCEPTION)
        val big = System.getenv("BIG") != null
        val methods = dex.clzs.flatMap { it.methods.orEmpty() }.filter { it.codeNode != null && (big || it.codeNode.stmts.size <= 3000) }
        val wrong = ConcurrentLinkedQueue<String>(); val compared = AtomicInteger(); val phis = AtomicInteger()
        val old = AtomicLong(); val new = AtomicLong()
        fun step(name: String, at: DexMethodNode, ir: IrMethod, theirs: Transformer, ours: Transformer, numbered: Boolean): Boolean {
            val a = copy(ir); val b = copy(ir)
            val t0 = System.nanoTime(); val failed = runCatching { theirs.transform(a) }.exceptionOrNull()
            val t1 = System.nanoTime(); val mine = runCatching { ours.transform(b) }.exceptionOrNull(); val t2 = System.nanoTime()
            old.addAndGet(t1 - t0); new.addAndGet(t2 - t1)
            if (failed != null) return false
            compared.incrementAndGet()
            if (mine != null || said(a, numbered) != said(b, numbered)) wrong += "$name ${at.method.owner}.${at.method.name} ${mine ?: ""}"
            return true
        }
        methods.parallelStream().map { m ->
            runCatching { steps.ir(m).also(steps::before) }.getOrNull()?.let { ir ->
                step("copies", m, ir, steps.copies, CopiesGone(), true)
                val on = runCatching { steps.copies.transform(ir); steps.between(ir) }.isSuccess
                if (on) {
                    if (!ir.phiLabels.isNullOrEmpty()) phis.incrementAndGet()
                    if (step("out of SSA", m, ir, steps.outOfSsa, OutOfSsa(), true)) {
                        steps.outOfSsa.transform(ir)
                        step("registers", m, ir, steps.registers, Registers(), false)
                    }
                }
            }
        }.collect(Collectors.toList())
        println("STEPS ${file.name}: ${methods.size} methods, ${phis.get()} with phis, $compared compared, ${wrong.size} differ; dex2jar's ${old.get() / 1_000_000} ms, ours ${new.get() / 1_000_000} ms")
        assertTrue(compared.get() > 0)
        assertEquals(emptyList(), wrong.take(10), "$file: ${wrong.size} differ")
    }

    @Test fun sameAsDex2jars() = same(File(javaClass.getResource("/SkyStreamTest.cs3")!!.toURI()))

    /** What is over 64 KB of code is stood in for: with it, its whole class (StreamPlay 778's extractors) wouldn't load. */
    @Test fun nothingTooLongForAClass() {
        val at = File(System.getenv("CS3") ?: return)
        for (f in at.listFiles { f -> f.extension == "cs3" }?.sorted() ?: listOf(at)) {
            val got = Dex2Jar.convert(f, createTempDirectory("d2j-long").toFile())
            println("LONG ${f.name}: ${got.ms} ms, ${got.failedMethods} stood in for, out of memory ${got.outOfMemory}")
            ZipFile(got.jar).use { zip ->
                for (e in zip.entries()) ClassReader(zip.getInputStream(e).use { it.readBytes() }).accept(object : ClassVisitor(Opcodes.ASM9) {
                    override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor =
                        object : MethodVisitor(Opcodes.ASM9) {
                            var last = 0
                            override fun visitLabel(label: Label) { last = maxOf(last, runCatching { label.offset }.getOrDefault(0)) }
                            override fun visitEnd() = assertTrue(last <= 65535, "${e.name} $name: $last")
                        }
                }, 0)
            }
        }
    }

    /** One converted before, with a class that may hold a method too long: once more; and then kept. */
    @Test fun oneFromBeforeIsDoneAgain() {
        val cs3 = File(javaClass.getResource("/SkyStreamTest.cs3")!!.toURI()); val cache = createTempDirectory("d2j-before").toFile()
        val dir = Dex2Jar.convert(cs3, cache).jar.parentFile
        assertTrue(Dex2Jar.convert(cs3, cache).cached)
        fun before() = File(dir, "meta.properties").let { m -> m.writeText(m.readText().replace("budget=2", "budget=1")) }
        before()
        assertTrue(Dex2Jar.convert(cs3, cache).cached, "nothing that long in it: kept")
        java.util.zip.ZipOutputStream(File(dir, "classes.jar").outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("Long.class")); it.write(ByteArray(70_000)) }
        before()
        assertTrue(!Dex2Jar.convert(cs3, cache).cached)
        assertTrue(Dex2Jar.convert(cs3, cache).cached)
    }

    /** An update converts on the one quiet thread, to the same classes and methods (their bytes differ from one conversion to the next, quick ones too). */
    @Test fun gentlyIsTheSame() {
        val at = System.getenv("CS3")?.let(::File) ?: File(javaClass.getResource("/SkyStreamTest.cs3")!!.toURI())
        fun classes(f: File) = ZipFile(f).use { z -> z.entries().toList().flatMap { e ->
            val all = arrayListOf(e.name)
            ClassReader(z.getInputStream(e).use { it.readBytes() }).accept(object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor? { all += "${e.name} $access $name$descriptor"; return null }
            }, 0)
            all
        }.toSet() }
        for (f in at.listFiles { x -> x.extension == "cs3" }?.sorted() ?: listOf(at)) {
            val quick = Dex2Jar.convert(f, createTempDirectory("d2j-quick").toFile())
            val got = Dex2Jar.convert(f, createTempDirectory("d2j-gently").toFile(), gently = true)
            assertTrue(!got.cached); assertEquals(quick.failedMethods, got.failedMethods)
            assertEquals(classes(quick.jar), classes(got.jar), f.name)
        }
        val quiet = Thread.getAllStackTraces().keys.single { it.name == "cs3-dex2jar-quiet" }
        assertEquals(Thread.MIN_PRIORITY, quiet.priority)
    }

    /** Classes the heap had no room for are converted once more, by themselves; one it still has none for doesn't take the rest with it. */
    @Test fun lostClassesAreDoneAgain() {
        val failed = AtomicInteger(); val short = java.util.concurrent.atomic.AtomicBoolean(); val done = ArrayList<Int>()
        Dex2Jar.again(listOf(3, 5), failed, short) { done += it }
        assertEquals(listOf(3, 5), done); assertEquals(0, failed.get()); assertTrue(!short.get())
        Dex2Jar.again(listOf(7, 8, 9), failed, short) { if (it == 8) throw OutOfMemoryError(); done += it }
        assertEquals(listOf(3, 5, 7, 9), done); assertEquals(1, failed.get()); assertTrue(short.get())
    }

    /** One kept short of a class can't load (StreamPlay's AnilightEpisode, on Windows): done again, but not at every start for ever. */
    @Test fun oneShortOfClassesIsDoneAgain() {
        val cs3 = File(javaClass.getResource("/SkyStreamTest.cs3")!!.toURI()); val cache = createTempDirectory("d2j-short").toFile()
        val dir = Dex2Jar.convert(cs3, cache).jar.parentFile; val meta = File(dir, "meta.properties")
        fun short() = java.util.Properties().run {
            meta.inputStream().use(::load); setProperty("jvmClasses", (getProperty("dexClasses").toInt() - 1).toString())
            setProperty("outOfMemoryAt", Runtime.getRuntime().maxMemory().toString()); meta.outputStream().use { store(it, null) }
        }
        for (i in 1..2) { short(); assertTrue(!Dex2Jar.convert(cs3, cache).cached, "time $i") }
        assertTrue(Dex2Jar.convert(cs3, cache).cached, "whole: kept")
        short(); assertTrue(Dex2Jar.convert(cs3, cache).cached, "three times is enough")
    }

    @Test fun sameOnOthers() {
        val at = File(System.getenv("CS3") ?: return)
        val failed = (at.listFiles { f -> f.extension == "cs3" }?.sorted() ?: listOf(at)).mapNotNull { f -> runCatching { same(f) }.exceptionOrNull() }
        assertEquals(emptyList(), failed.map { it.message })
    }
}
