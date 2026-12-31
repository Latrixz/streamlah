package com.streamlah

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * A file read and written a line at a time. A cache that grows with what the person added was one text on its way to the disk: a
 * Pixel 10's channels came to a text of 170 MB, made twice over as it was written, and its 512 MB of memory was full (GitHub issue
 * 61). The devices' platforms are this; one that isn't (the tests', of texts in memory) has it from [Platform.read] and
 * [Platform.write].
 */
interface LineFiles {
    /** What [take] makes of [name]'s lines, read as it asks for them; null where there is no such file. */
    suspend fun <T> readLines(name: String, take: (Sequence<String>) -> T): T?
    /** The file takes the old one's place once all of it is written: where [lines] fails or is cancelled, the old one stays. */
    suspend fun writeLines(name: String, lines: Sequence<String>)
}

suspend fun <T> Platform.readLines(name: String, take: (Sequence<String>) -> T): T? =
    (this as? LineFiles).let { f -> if (f != null) f.readLines(name, take) else read(name)?.let { take(it.lineSequence()) } }
suspend fun Platform.writeLines(name: String, lines: Sequence<String>) =
    (this as? LineFiles).let { f -> if (f != null) f.writeLines(name, lines) else write(name, lines.joinToString("\n")) }

/**
 * A file written as it is turned into JSON, a little at a time. What is saved, with thousands of extensions and their lists, was one
 * text of many megabytes, made twice over at every change: a television that gives an app 174 MB ran out of it (Rebecca, Discord).
 * Android and computers are this; the others (iPhone, the tests' texts in memory) have it from [Platform.write].
 */
interface JsonFiles {
    /** The file takes the old one's place once all of it is written: where it fails, the old one stays. */
    suspend fun <T> writeJson(name: String, json: Json, of: KSerializer<T>, what: T)
}

suspend fun <T> Platform.writeJson(name: String, json: Json, of: KSerializer<T>, what: T) =
    (this as? JsonFiles).let { f -> if (f != null) f.writeJson(name, json, of, what) else write(name, json.encodeToString(of, what)) }
