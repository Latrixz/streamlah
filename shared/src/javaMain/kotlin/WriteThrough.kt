package com.streamlah

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Written, and on the disk itself before this returns: renamed over the old file without that, a device losing power
 * was left with the new name and nothing in it.
 */
internal fun File.writeThrough(bytes: ByteArray) = FileOutputStream(this).use { out ->
    out.write(bytes)
    // Some folders' file systems can't be asked: written as before there.
    runCatching { out.fd.sync() }
}

private val writers = ConcurrentHashMap<String, Any>()
/** One writer of [file] at a time: two at once wrote into the same new file beside it. */
internal fun <T> oneWriter(file: File, write: () -> T): T = synchronized(writers.getOrPut(file.path) { Any() }, write)
