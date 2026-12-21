package com.streamlah

import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.ui.platform.ClipEntry

internal actual fun TextContextMenuComponent.press(session: TextContextMenuSession): Boolean { val i = this as? TextContextMenuItem ?: return false; i.onClick(session); return true }
internal actual suspend fun ClipEntry.plainText(): String? = clipData.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
internal actual fun commandKey() = "Ctrl"
