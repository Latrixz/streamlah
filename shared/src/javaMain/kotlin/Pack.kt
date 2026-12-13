package com.streamlah

actual fun gzip(bytes: ByteArray): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    java.util.zip.GZIPOutputStream(out).use { it.write(bytes) }
    return out.toByteArray()
}
