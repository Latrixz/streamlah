@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import kotlinx.cinterop.*
import platform.zlib.*

/** zlib's compress2 (a zlib stream), its deflate put in a gzip file's header and trailer (RFC 1952). */
actual fun gzip(bytes: ByteArray): ByteArray {
    val src = if (bytes.isEmpty()) ByteArray(1) else bytes
    val bound = compressBound(bytes.size.convert()).toInt()
    val dest = ByteArray(bound)
    val made = memScoped {
        val len = alloc<uLongfVar>(); len.value = bound.convert()
        val ok = dest.usePinned { d -> src.usePinned { s -> compress2(d.addressOf(0).reinterpret(), len.ptr, s.addressOf(0).reinterpret(), bytes.size.convert(), 9) } }
        check(ok == Z_OK) { "zlib $ok" }
        len.value.toInt()
    }
    val crc = src.usePinned { s -> crc32(0u.convert(), s.addressOf(0).reinterpret(), bytes.size.convert()) }.toLong()
    fun le(v: Long) = ByteArray(4) { ((v shr (8 * it)) and 0xff).toByte() }
    // The zlib stream's two bytes of header and four of Adler-32 go; gzip's ten and eight come instead.
    return byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0, 2, 3) + dest.copyOfRange(2, made - 4) + le(crc) + le(bytes.size.toLong())
}
