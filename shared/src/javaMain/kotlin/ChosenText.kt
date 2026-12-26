package com.streamlah

import java.io.InputStream

/** The text of a file the person chose; null where it can't be read, is empty or is past [TEXT_FILE_MOST]. */
fun InputStream?.chosenText(): String? = runCatching { this?.use { s -> s.readBytes().takeIf { it.isNotEmpty() && it.size < TEXT_FILE_MOST }?.decodeToString() } }.getOrNull()
