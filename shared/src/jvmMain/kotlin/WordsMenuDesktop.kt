package com.streamlah

import androidx.compose.ui.platform.ClipEntry

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal actual suspend fun ClipEntry.plainText(): String? = runCatching { (nativeClipEntry as? java.awt.datatransfer.Transferable)?.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String }.getOrNull()
internal actual fun commandKey() = if (System.getProperty("os.name").orEmpty().startsWith("Mac")) "⌘" else "Ctrl"
