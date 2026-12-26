package com.streamlah

actual fun packBackup(b: Backup): ByteArray = gzip(backupJson.encodeToString(Backup.serializer(), b).encodeToByteArray())
actual fun unpackBackup(bytes: ByteArray): Backup = backupJson.decodeFromString(Backup.serializer(), gunzip(bytes).decodeToString())
