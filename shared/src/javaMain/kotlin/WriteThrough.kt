package com.streamlah

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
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

/**
 * The same for [text], turned into bytes a little at a time: a person's 2,500 extensions (Rebecca, Discord) made it so long
 * that its bytes, whole and beside it, were more than was left of the app's memory.
 */
internal fun File.writeThrough(text: String) = FileOutputStream(this).use { out ->
    val w = out.bufferedWriter(); var at = 0
    while (at < text.length) { val n = minOf(1 shl 16, text.length - at); w.write(text, at, n); at += n }
    w.flush()
    runCatching { out.fd.sync() }
}

private val writers = ConcurrentHashMap<String, Any>()
/** One writer of [file] at a time: two at once wrote into the same new file beside it. */
internal fun <T> oneWriter(file: File, write: () -> T): T = synchronized(writers.getOrPut(file.path) { Any() }, write)

/** [LineFiles.readLines] of [file]. */
internal fun <T> linesOf(file: File, take: (Sequence<String>) -> T): T? = if (file.exists()) file.useLines(block = take) else null

/** [lines] in this file, each as it comes, [through] to the disk itself ([writeThrough]). What didn't end well is taken away again. */
internal fun File.writeLines(lines: Sequence<String>, through: Boolean) = try {
    FileOutputStream(this).use { out ->
        val w = out.bufferedWriter()
        for (l in lines) { w.write(l); w.write("\n") }
        w.flush()
        if (through) runCatching { out.fd.sync() }
    }
} catch (t: Throwable) { delete(); throw t }

/** [what] in this file as [json] has it, a little at a time ([JsonFiles]), [through] to the disk itself ([writeThrough]). What didn't end well is taken away again. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> File.writeJson(json: Json, of: KSerializer<T>, what: T, through: Boolean) = try {
    FileOutputStream(this).use { out ->
        val b = out.buffered(1 shl 16)
        json.encodeToStream(of, what, b)
        b.flush()
        if (through) runCatching { out.fd.sync() }
    }
} catch (t: Throwable) { delete(); throw t }
