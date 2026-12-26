@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
package com.streamlah

import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

actual fun packBackup(b: Backup): ByteArray {
    val out = ByteArrayOutputStream(1 shl 16)
    GZIPOutputStream(out, 1 shl 16).use { backupJson.encodeToStream(Backup.serializer(), b, it) }
    return out.toByteArray()
}
actual fun unpackBackup(bytes: ByteArray): Backup = GZIPInputStream(bytes.inputStream(), 1 shl 16).use { backupJson.decodeFromStream(Backup.serializer(), it) }
