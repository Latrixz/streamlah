package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/** A site that wants to see a person before it answers. */
@Immutable data class Check(val site: String, val url: String)

/** The part of an address its owner registers: "a.b.co.uk" is of "b.co.uk". */
fun siteOf(url: String): String? {
    val host = Regex("^https?://(?:[^/@]*@)?([^/:?#]+)", RegexOption.IGNORE_CASE).find(url.trim())?.groupValues?.get(1)?.lowercase()?.trim('.') ?: return null
    if (Regex("[0-9.]+").matches(host)) return host
    val p = host.split('.')
    if (p.size <= 2) return host
    val two = p[p.size - 2] in setOf("co", "com", "net", "org", "gov", "edu", "ac") && p.last().length == 2
    return p.takeLast(if (two) 3 else 2).joinToString(".")
}

/** Whether a page's title is a check's: null is none, true one that only computes, false one that may want a person. */
fun checkOf(title: String): Boolean? {
    val t = title.trim()
    fun of(p: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(t)
    return when {
        of("^(making sure you('|’|&#39;)re not a bot|проверяем, что вы не бот|vercel security checkpoint|verification\\.\\.\\.$)") -> true
        of("^(just a moment|un instant|einen moment|un momento|um momento|een ogenblik|chwileczkę|один момент|bir dakika|しばらくお待ちください|请稍候|請稍候|잠시만 기다리십시오|performing security verification|checking your browser|security check)|ddos-guard") -> false
        else -> null
    }
}

/** Where something couldn't be reached and a site asks for a person: shows it to them, then [again]. */
@Composable
fun CheckButton(modifier: Modifier = Modifier, again: () -> Unit) {
    val store = LocalStore.current
    val check = store.platform.checks.lastOrNull() ?: return
    val scope = rememberCoroutineScope()
    Button(tr("Open {1}'s check", check.site), null, Look.Primary, modifier) { scope.launch { if (store.platform.openCheck(check)) again() } }
}
