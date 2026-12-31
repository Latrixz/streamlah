package com.streamlah

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One go at putting [t] where [to] is, whole or not at all. */
internal fun swap(t: File, to: File) { Files.move(t.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }

/**
 * [t], just written, in the place of [to]. Windows replaces no file something else has open (a virus scanner, a search index, a
 * backup): tried for about a second, then written into the file as it stands, which most of those allow. It was only said in the
 * log, and what was chosen was gone at the next start.
 */
internal fun putInPlace(t: File, to: File, name: String, move: (File, File) -> Unit = ::swap) {
    for (n in 1..6) try { return move(t, to) } catch (e: IOException) {
        if (n < 6) { Thread.sleep(60L * n); continue }
        try { t.inputStream().use { i -> java.io.FileOutputStream(to).use { o -> i.copyTo(o); runCatching { o.fd.sync() } } }; t.delete(); System.err.println("Saved into the file as it stands: $name: $e") }
        catch (x: IOException) { System.err.println("Not saved: $name: $e; $x") }
    }
}
