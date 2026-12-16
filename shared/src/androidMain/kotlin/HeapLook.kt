package com.streamlah

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File

/**
 * What fills the app's Java memory, counted on the device itself: once in a run, when it passes three quarters of what Android
 * gives the app, its heap is written out (Android lets an app do so of its own), counted by kind (how many of each and their
 * bytes, the app's own part only) and thrown away; the most are kept in a file of the app's for the next report
 * ([AndroidCrashes.report]). As a Mi Box 4 filled 224 MB on Home, and nothing else showed with what. StreamLah Test only.
 */
object HeapLook {
    @Volatile private var done = false
    fun kept(context: android.content.Context) = File(context.filesDir, "heap.txt")

    /** Looks once if the Java memory is past [share] of the most (from the beats' thread). */
    fun maybe(context: android.content.Context, share: Double) {
        if (done) return
        val rt = Runtime.getRuntime()
        if ((rt.totalMemory() - rt.freeMemory()).toDouble() < rt.maxMemory() * share) return
        done = true
        val dump = File(context.cacheDir, "heap.hprof")
        runCatching {
            val at = System.currentTimeMillis()
            AndroidCrashes.step("heap ${(rt.totalMemory() - rt.freeMemory()) shr 20} MB, writing")
            android.os.Debug.dumpHprofData(dump.path)
            val took = System.currentTimeMillis() - at
            val top = count(dump)
            kept(context).writeText((listOf("heap at ${java.time.Instant.ofEpochMilli(at).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)} (${dump.length() shr 20} MB written in ${took / 1000}s):") + top).joinToString("\n"))
            AndroidCrashes.step("heap counted")
        }.onFailure { runCatching { kept(context).writeText("heap: ${it.javaClass.simpleName} ${it.message.orEmpty().take(120)}") } }
        dump.delete()
    }

    /** The kinds with the most bytes in the app's heap, as "MB count name". */
    fun count(f: File, most: Int = 14): List<String> {
        var id = 4
        fun DataInputStream.id(): Long = if (id == 8) readLong() else readInt().toLong() and 0xFFFFFFFFL
        fun DataInputStream.skipAll(n: Long) { var left = n; while (left > 0) { val s = skip(left); if (s <= 0) { read(); left-- } else left -= s } }
        fun open() = DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).also { d ->
            while (d.readByte().toInt() != 0) { }
            id = d.readInt(); d.readLong()
        }
        // First the classes' names' ids (strings come before and are many: only these are kept).
        val nameOf = HashMap<Long, Long>()
        open().use { d ->
            while (true) {
                val tag = d.read(); if (tag < 0) break
                d.readInt(); val len = d.readInt().toLong() and 0xFFFFFFFFL
                if (tag == 0x02) { d.readInt(); val c = d.id(); d.readInt(); nameOf[c] = d.id(); d.skipAll(len - 8 - 2L * id) } else d.skipAll(len)
            }
        }
        val wanted = nameOf.values.toHashSet()
        val names = HashMap<Long, String>()
        val tally = HashMap<Any, LongArray>()
        fun add(k: Any, bytes: Long) { val t = tally.getOrPut(k) { LongArray(2) }; t[0]++; t[1] += bytes }
        val size = intArrayOf(0, 0, 0, 0, 1, 2, 4, 8, 1, 2, 4, 8)
        val prim = arrayOf("", "", "", "", "boolean[]", "char[]", "float[]", "double[]", "byte[]", "short[]", "int[]", "long[]")
        open().use { d ->
            var app = true
            fun value(t: Int) { d.skipAll(if (t == 2) id.toLong() else size[t].toLong()) }
            while (true) {
                val tag = d.read(); if (tag < 0) break
                d.readInt(); val len = d.readInt().toLong() and 0xFFFFFFFFL
                when (tag) {
                    0x01 -> { val s = d.id(); if (s in wanted) { val b = ByteArray((len - id).toInt()); d.readFully(b); names[s] = b.decodeToString() } else d.skipAll(len - id) }
                    0x0C, 0x1C -> {
                        var left = len
                        fun used(n: Long) { left -= n }
                        while (left > 0) {
                            val sub = d.read(); used(1)
                            when (sub) {
                                0xFF, 0x05, 0x07, 0x89, 0x8A, 0x8B, 0x8C, 0x8D, 0x90 -> { d.skipAll(id.toLong()); used(id.toLong()) }
                                0x01 -> { d.skipAll(2L * id); used(2L * id) }
                                0x02, 0x03, 0x8E, 0x08 -> { d.skipAll(id + 8L); used(id + 8L) }
                                0x04, 0x06 -> { d.skipAll(id + 4L); used(id + 4L) }
                                0xFE -> { val h = d.readInt(); val n = d.id(); used(4L + id); app = names[n]?.let { it == "app" } ?: (h == 'A'.code); }
                                0x20 -> {
                                    d.skipAll(id + 4L + 6L * id + 4); var n = id + 4L + 6L * id + 4
                                    val cp = d.readUnsignedShort(); n += 2
                                    repeat(cp) { d.readUnsignedShort(); val t = d.read(); value(t); n += 3 + (if (t == 2) id else size[t]) }
                                    val st = d.readUnsignedShort(); n += 2
                                    repeat(st) { d.id(); val t = d.read(); value(t); n += id + 1 + (if (t == 2) id else size[t]) }
                                    val fs = d.readUnsignedShort(); n += 2
                                    d.skipAll(fs * (id + 1L)); n += fs * (id + 1L)
                                    used(n)
                                }
                                0x21 -> { d.id(); d.readInt(); val c = d.id(); val b = d.readInt().toLong() and 0xFFFFFFFFL; d.skipAll(b); used(2L * id + 8 + b); if (app) add(c, b + 8) }
                                0x22 -> { d.id(); d.readInt(); val n = d.readInt().toLong() and 0xFFFFFFFFL; val c = d.id(); d.skipAll(n * id); used(2L * id + 8 + n * id); if (app) add(c, n * id + 12) }
                                0x23 -> { d.id(); d.readInt(); val n = d.readInt().toLong() and 0xFFFFFFFFL; val t = d.read(); d.skipAll(n * size[t]); used(id + 9L + n * size[t]); if (app) add(prim[t], n * size[t] + 12) }
                                0xC3 -> { d.id(); d.readInt(); d.readInt(); d.read(); used(id + 9L) }
                                else -> throw IllegalStateException("heap record ${sub.toString(16)}")
                            }
                        }
                    }
                    else -> d.skipAll(len)
                }
            }
        }
        return tally.entries.sortedByDescending { it.value[1] }.take(most).map { (k, v) ->
            val name = (k as? String) ?: nameOf[k as Long]?.let(names::get) ?: "?"
            "%.1f MB %d %s".format(java.util.Locale.ROOT, v[1] / 1048576.0, v[0], name.removePrefix("java.lang.").removePrefix("java.util.").removePrefix("com.streamlah."))
        }
    }
}
