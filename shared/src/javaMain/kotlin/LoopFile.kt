package com.streamlah

import java.io.File

/** [sound] in a file of [dir], for a player to read: written once, and again when a new version of the app has another recording. */
internal fun kept(dir: File, name: String, sound: ByteArray): File {
    val f = File(dir, "$name.m4a")
    if (f.length() == sound.size.toLong() && runCatching { f.readBytes().contentEquals(sound) }.getOrDefault(false)) return f
    dir.mkdirs()
    val t = File.createTempFile(name, ".tmp", dir); t.writeBytes(sound)
    if (!t.renameTo(f)) { f.delete(); if (!t.renameTo(f)) return t }
    return f
}
