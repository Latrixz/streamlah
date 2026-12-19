package com.streamlah

import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TombstoneTest {
    private class Msg {
        val out = ByteArrayOutputStream()
        private fun varint(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; out.write(x.toInt()) }
        fun num(n: Int, v: Long) = apply { varint((n shl 3).toLong()); varint(v) }
        fun bytes(n: Int, b: ByteArray) = apply { varint(((n shl 3) or 2).toLong()); varint(b.size.toLong()); out.write(b) }
        fun text(n: Int, s: String) = bytes(n, s.encodeToByteArray())
        fun msg(n: Int, m: Msg) = bytes(n, m.out.toByteArray())
    }
    private fun frame(fn: String, file: String, off: Long = 0) = Msg().num(1, 0x1234).text(4, fn).num(5, off).text(6, file)
    private fun thread(id: Long, name: String, vararg frames: Msg) = Msg().num(1, id).text(2, name).apply { frames.forEach { msg(4, it) } }

    /** The thread that crashed comes out whole, though written after others, with the abort and the run's last log lines. */
    @Test fun crashedThreadAndLog() {
        val t = Msg().text(4, "2026-12-19 20:00:03+0530").num(5, 11000).num(6, 11042)
            .msg(10, Msg().num(1, 6).text(2, "SIGABRT").num(3, -6).text(4, "SI_QUEUE"))
            .text(14, "JNI ERROR (app bug): attempt to remove stale Global 0x70b2 (should be 0x70b6)")
            .msg(16, Msg().num(1, 11001).msg(2, thread(11001, "DefaultExecutor", frame("syscall", "/apex/com.android.runtime/lib64/bionic/libc.so"),
                frame("kotlinx.coroutines.DefaultExecutor.run", "/data/app/x/oat/arm64/base.odex"))))
            .msg(16, Msg().num(1, 11042).msg(2, thread(11042, "DefaultDispatch", frame("abort", "/apex/com.android.runtime/lib64/bionic/libc.so", 164),
                frame("Java_com_dokar_quickjs_QuickJs_releaseContext", "/data/app/x/lib/arm64/libquickjs.so", 40),
                frame("com.dokar.quickjs.QuickJs.close", "/data/app/x/oat/arm64/base.odex"))))
            .msg(18, Msg().text(1, "main").msg(2, Msg().text(1, "2026-12-19 20:00:03.100").num(2, 11000).num(3, 11042).num(4, 7).text(5, "m.streamlah.app")
                .text(6, "  at com.dokar.quickjs.QuickJs.close(QuickJs.kt:1)")).msg(2, Msg().text(1, "2026-12-19 20:00:02.000").num(4, 4).text(5, "StreamLah").text(6, "fine")))
        val lines = Tombstone.read(t.out.toByteArray())!!
        val text = lines.joinToString("\n")
        assertTrue("signal SIGABRT (SI_QUEUE)" in lines, text)
        assertTrue(lines.any { it.startsWith("abort: JNI ERROR") }, text)
        val at = lines.indexOf("crashed in DefaultDispatch (11042):")
        assertTrue(at >= 0, text)
        assertEquals("  #00 libc.so abort+164", lines[at + 1])
        assertEquals("  #01 libquickjs.so Java_com_dokar_quickjs_QuickJs_releaseContext+40", lines[at + 2])
        assertEquals("  #02 com.dokar.quickjs.QuickJs.close", lines[at + 3])
        // A thread only waiting says nothing.
        assertTrue(lines.none { it.startsWith("DefaultExecutor") }, text)
        assertTrue(lines.any { "F/m.streamlah.app (11042):   at com.dokar.quickjs.QuickJs.close" in it }, text)
        assertTrue(lines.indexOfFirst { "I/StreamLah" in it } < lines.indexOfFirst { "F/m.streamlah.app" in it }, text)
    }

    /** Android 11's text, or anything else, isn't taken for one. */
    @Test fun notOne() {
        assertNull(Tombstone.read("*** *** *** *** *** ***\nBuild fingerprint: 'x'\n".encodeToByteArray()))
        assertNull(Tombstone.read(ByteArray(0)))
    }

    /** A real one: TOMBSTONE=<a tombstone_NN.pb>, its text beside it (tombstone_NN) to compare. */
    @Test fun real() {
        val f = System.getenv("TOMBSTONE")?.let(::File) ?: return
        val lines = Tombstone.read(f.readBytes())
        println(lines?.joinToString("\n") ?: "not read")
        assertTrue(lines != null && lines.any { it.startsWith("crashed in ") && "not kept" !in it })
    }
}
