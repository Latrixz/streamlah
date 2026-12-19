package com.streamlah

/**
 * What Android kept of a native crash (from Android 12 its tombstone is a protobuf, `tombstone.proto`), as lines to read:
 * the signal and abort message, the thread that crashed with each of its calls, the other threads' first calls of the app's
 * own, and the crashed run's last lines of Android's log (where ART says what JNI error it was and from where). Read as text,
 * as it was, its bytes were spoiled and its first 300 "lines" never reached the thread that crashed. Null when it isn't one.
 */
object Tombstone {
    private class Field(val number: Int, val varint: Long, val bytes: ByteArray?)

    /** The fields of one message, or null where the bytes aren't one. */
    private fun fields(b: ByteArray, from: Int = 0, to: Int = b.size): List<Field>? {
        val out = ArrayList<Field>()
        var i = from
        fun varint(): Long? {
            var r = 0L; var shift = 0
            while (i < to && shift < 64) {
                val x = b[i++].toInt() and 0xff
                r = r or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
            }
            return null
        }
        while (i < to) {
            val key = varint() ?: return null
            val number = (key ushr 3).toInt(); if (number <= 0) return null
            when ((key and 7).toInt()) {
                0 -> out += Field(number, varint() ?: return null, null)
                1 -> { if (i + 8 > to) return null; i += 8; out += Field(number, 0, null) }
                2 -> {
                    val n = varint() ?: return null
                    if (n < 0 || i + n > to) return null
                    out += Field(number, 0, b.copyOfRange(i, i + n.toInt())); i += n.toInt()
                }
                5 -> { if (i + 4 > to) return null; i += 4; out += Field(number, 0, null) }
                else -> return null
            }
        }
        return out
    }
    private fun List<Field>.text(n: Int) = firstOrNull { it.number == n }?.bytes?.decodeToString()
    private fun List<Field>.num(n: Int) = firstOrNull { it.number == n }?.varint
    private fun List<Field>.all(n: Int) = filter { it.number == n }.mapNotNull { it.bytes }

    private class Thread(val id: Long, val name: String, val frames: List<String>)

    /** A call as "libfoo.so function+12", or the app's Java method alone; the app's folder left out. */
    private fun frame(f: List<Field>): String {
        val file = f.text(6).orEmpty().substringAfterLast('/')
        val fn = f.text(4).orEmpty()
        val off = f.num(5) ?: 0
        return when {
            fn.isNotEmpty() && (file.endsWith(".oat") || file.endsWith(".odex") || file.endsWith(".vdex") || file.endsWith(".apk") && "(" !in fn) -> fn
            fn.isNotEmpty() -> "$file $fn+$off"
            else -> "$file +0x${(f.num(1) ?: 0).toString(16)}"
        }
    }

    private fun thread(b: ByteArray): Thread? {
        val f = fields(b) ?: return null
        return Thread(f.num(1) ?: 0, f.text(2).orEmpty(), f.all(4).mapNotNull { fr -> fields(fr)?.let(::frame) })
    }

    /** Frames that say nothing of who asked: waiting, the runtime calling in, a thread's start. */
    private val plumbing = Regex("""^(libc\.so|libc\+\+\.so|libart\.so|libbase\.so|libutils\.so|libbinder\.so|libhidlbase\.so) |^art_|nativePollOnce|^java\.lang\.(Thread\.run|Object\.wait|Daemons|ref\.)|^java\.util\.concurrent\.|^android\.os\.(MessageQueue|Looper)|^kotlinx\.coroutines\.(scheduling|DefaultExecutor|EventLoop)""")

    fun read(b: ByteArray): List<String>? {
        val top = fields(b) ?: return null
        val tid = top.num(6) ?: return null
        val threads = top.all(16).mapNotNull { e -> fields(e)?.firstOrNull { it.number == 2 }?.bytes?.let(::thread) }
        if (threads.isEmpty()) return null
        val out = ArrayList<String>()
        top.text(4)?.let { out += "at $it" }
        top.firstOrNull { it.number == 10 }?.bytes?.let(::fields)?.let { s -> out += "signal ${s.text(2) ?: s.num(1)} (${s.text(4) ?: s.num(3)})" }
        top.text(14)?.takeIf { it.isNotBlank() }?.let { out += "abort: ${it.take(600)}" }
        top.all(15).mapNotNull { fields(it)?.text(1) }.forEach { out += "cause: $it" }
        val crashed = threads.firstOrNull { it.id == tid }
        if (crashed != null) {
            out += "crashed in ${crashed.name} ($tid):"
            crashed.frames.take(48).forEachIndexed { i, f -> out += "  #${i.toString().padStart(2, '0')} ${f.take(240)}" }
        } else out += "crashed in $tid (not kept)"
        // The others: only what they were doing of the app's own, a few calls each.
        threads.filter { it.id != tid }.sortedBy { it.id }.take(80).forEach { t ->
            val own = t.frames.filterNot { plumbing.containsMatchIn(it) }.take(4)
            if (own.isNotEmpty()) out += "${t.name} (${t.id}): " + own.joinToString(" < ") { it.take(160) }
        }
        // The run's log as crash_dump kept it: its last lines, and every warning or worse in them.
        val logs = top.all(18).mapNotNull(::fields).flatMap { buf -> buf.all(2).mapNotNull(::fields) }.map { m ->
            val level = "VVVDIWEF".getOrElse((m.num(4) ?: 0).toInt()) { '?' }
            Triple(m.text(1).orEmpty(), level, "$level/${m.text(5).orEmpty()} (${m.num(3) ?: 0}): ${m.text(6).orEmpty().trimEnd()}")
        }.filterNot { "]   native: #" in it.third }.sortedBy { it.first } // ART's abort says the crashed thread's native calls again
        if (logs.isNotEmpty()) {
            out += "log (${logs.size} lines kept):"
            val shown = (logs.filter { it.second == 'F' || it.second == 'E' || it.second == 'W' }.takeLast(60) + logs.takeLast(20)).distinct().sortedBy { it.first }
            shown.forEach { (at, _, line) -> out += "  ${at.substringAfter(' ').take(12)} ${line.take(400)}" }
        }
        return out
    }
}
