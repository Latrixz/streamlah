@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
package com.streamlah

import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItemWithComposableLeadingIcon
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession

// Compose's own item on computers and iPhones is kept internal (its menu draws it); pressed here as that menu would.
internal actual fun TextContextMenuComponent.press(session: TextContextMenuSession): Boolean { val i = this as? TextContextMenuItemWithComposableLeadingIcon ?: return false; session.(i.onClick)(); return true }
