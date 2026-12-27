package com.streamlah

/** How long the whole file is, by an answer with a part of it: its Content-Range, else what is [left] from [position]; -1 where neither says. */
internal fun wholeLength(headers: Map<String, List<String>>, position: Long, left: Long): Long =
    headers.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.firstOrNull()?.substringAfterLast('/', "")?.trim()?.toLongOrNull()
        ?: if (left >= 0) position + left else -1
