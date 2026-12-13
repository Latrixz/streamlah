package com.streamlah

import java.io.File

private var trimmed = 0L

/**
 * Where a page's picture read online is kept a while: [name] in [dir], whose oldest go once it is past 300 MB (looked
 * at every ten minutes at most), as the manga host keeps its own.
 */
internal fun pageIn(dir: File, name: String): String {
    dir.mkdirs()
    val now = System.currentTimeMillis()
    if (now - trimmed > 600_000) {
        trimmed = now
        var total = 0L
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { f -> total += f.length(); if (total > 300L * 1024 * 1024) f.delete() }
    }
    return File(dir, name).absolutePath
}
