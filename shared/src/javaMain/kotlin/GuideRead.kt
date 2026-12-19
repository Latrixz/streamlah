package com.streamlah

/** A file's bytes a piece at a time, a gzip's unpacked as they come (Java's own, much faster than [gunzip]). */
actual fun eachChunk(r: ReadAt, each: (ByteArray, Int) -> Unit) {
    val head = ByteArray(2)
    val gz = r.read(0, head, 2) == 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()
    val input = object : java.io.InputStream() {
        var at = 0L; val one = ByteArray(1); var piece = ByteArray(1 shl 16)
        override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at >= r.size) return -1
            if (piece.size < len) piece = ByteArray(len)
            val n = r.read(at, piece, len)
            if (n <= 0) return -1
            piece.copyInto(b, off, 0, n); at += n
            return n
        }
    }
    val from = if (gz) java.util.zip.GZIPInputStream(input, 1 shl 16) else input
    val b = ByteArray(1 shl 16)
    from.use { while (true) { val n = it.read(b); if (n < 0) break; if (n > 0) each(b, n) } }
}
