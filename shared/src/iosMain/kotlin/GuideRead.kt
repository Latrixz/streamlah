package com.streamlah

/** A file's bytes a piece at a time; a gzip's unpacked whole first ([gunzip]), as an iPhone has no stream of its own for it here. */
actual fun eachChunk(r: ReadAt, each: (ByteArray, Int) -> Unit) {
    val size = r.size.toInt()
    val all = ByteArray(size); var at = 0
    while (at < size) { val piece = ByteArray(minOf(1 shl 16, size - at)); val n = r.read(at.toLong(), piece, piece.size); if (n <= 0) break; piece.copyInto(all, at, 0, n); at += n }
    val bytes = if (at > 2 && all[0] == 0x1f.toByte() && all[1] == 0x8b.toByte()) gunzip(all.copyOf(at)) else all.copyOf(at)
    var i = 0
    while (i < bytes.size) { val n = minOf(1 shl 16, bytes.size - i); each(bytes.copyOfRange(i, i + n), n); i += n }
}
