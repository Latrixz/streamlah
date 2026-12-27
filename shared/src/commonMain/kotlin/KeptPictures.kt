package com.streamlah

import coil3.disk.DiskCache
import okio.IOException
import okio.Path

/** A picture's file as Coil names it: what its address comes to, .0 (what came with it) or .1 (the picture), .tmp while it is written. */
private val PICTURE_FILE = Regex("""([a-z0-9_-]{1,120})\.[01](\.tmp)?""")

/**
 * The files in the pictures' folder that Coil's own list (its journal) doesn't have: left by two apps open on one folder, or
 * one ended as it wrote. Coil neither counts them nor ever takes them away, so the folder grew past its limit (64 MB of them
 * on the owner's Mac). [before]: only those last written before then, as one coming in now may not be on the list yet.
 */
internal fun DiskCache.strays(before: Long? = null): List<Path> {
    // The files first, then the list: one that comes in between is on the list and not among the files.
    val files = fileSystem.listOrNull(directory).orEmpty().mapNotNull { f -> PICTURE_FILE.matchEntire(f.name)?.let { f to it.groupValues[1] } }
    if (files.isEmpty()) return emptyList()
    val listed = HashSet<String>()
    // No list to go by: nothing is known to be left over (Coil makes one, or empties the folder itself).
    val lines = try { fileSystem.read(directory / "journal") { readUtf8() }.split('\n') } catch (_: IOException) { return emptyList() }
    if (lines.firstOrNull() != "libcore.io.DiskLruCache") return emptyList()
    for (l in lines.drop(5)) {
        val p = l.split(' '); if (p.size < 2) continue
        if (p[0] == "REMOVE") listed.remove(p[1]) else listed.add(p[1])
    }
    return files.filter { (f, key) -> key !in listed && (before == null || (fileSystem.metadataOrNull(f)?.lastModifiedAtMillis ?: Long.MAX_VALUE) < before) }.map { it.first }
}

/** Takes the [strays] away; one that is held open (Windows) stays for the next time. */
internal fun DiskCache.sweep(before: Long? = null) { for (f in strays(before)) try { fileSystem.delete(f, mustExist = false) } catch (_: IOException) {} }

/** All of it gone, what Coil doesn't know of too. */
internal fun DiskCache.empty() { clear(); sweep() }

/** What the folder really takes, not only what Coil counts. */
internal fun DiskCache.bytes(): Long = fileSystem.listOrNull(directory).orEmpty().filter { PICTURE_FILE.matches(it.name) }.sumOf { fileSystem.metadataOrNull(it)?.size ?: 0L }
