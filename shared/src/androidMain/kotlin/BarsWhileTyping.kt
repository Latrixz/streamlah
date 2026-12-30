package com.streamlah

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.PlatformTextInputInterceptor

/**
 * Says when the keyboard is wanted: as a field asks for it, before it comes, until it has gone all the way down (a website's
 * fields, which don't ask through Compose, as it comes). For [AndroidPlatform.typing].
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun BarsWhileTyping(typing: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val near = LocalDensity.current; val ime = WindowInsets.ime; val going = WindowInsets.imeAnimationTarget
    val up = { ime.getBottom(near) > 0 || going.getBottom(near) > 0 }
    val shown by rememberUpdatedState(up)
    LaunchedEffect(Unit) { snapshotFlow { shown() }.collect { typing(it) } }
    val asked = remember { PlatformTextInputInterceptor { request, next ->
        typing(true)
        // Let go of without the keyboard having come (one of keys on a cable): nothing else would say so.
        try { next.startInputMethod(request) } finally { if (!shown()) typing(false) }
    } }
    InterceptPlatformTextInput(asked, content)
}
