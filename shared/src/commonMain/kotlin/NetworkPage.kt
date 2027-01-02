package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.TimeSource

/** Where this resolver is asked; for [Resolver.Custom], the address written, where it is https. Empty for none. */
fun Resolver.address(custom: String): String = if (this == Resolver.Custom) custom.trim().takeIf { it.startsWith("https://") && it.length > 8 }.orEmpty() else url

/**
 * How long the resolver at [url] takes to say where github.com is, over https, in milliseconds; null where it doesn't answer.
 * It is asked twice and the second is timed: the first also opens the way to it, which a lookup in use doesn't wait for.
 */
@OptIn(ExperimentalEncodingApi::class)
suspend fun Platform.timeDns(url: String): Long? = withTimeoutOrNull(8_000) {
    val q = Base64.UrlSafe.encode(dnsQuestion("github.com", 1)).trimEnd('=')
    val at = url + (if ('?' in url) "&" else "?") + "dns=" + q
    var took: Long? = null
    for (i in 0..1) {
        val m = TimeSource.Monotonic.markNow()
        val a = runCatching { send(at, mapOf("Accept" to "application/dns-message"), null) }.getOrNull()
        if (a == null || !a.ok || dnsAnswer(a.bytes, 1) == null) return@withTimeoutOrNull null
        took = m.elapsedNow().inWholeMilliseconds.coerceAtLeast(1)
    }
    took
}

/** What a resolver's tile says of its time: asking, no answer, or how long. Empty where it isn't asked. */
private fun timeWord(url: String, times: Map<String, Long?>): String = when {
    url.isEmpty() -> ""
    url !in times -> "…"
    else -> times[url]?.let { tr("{1} ms", it) } ?: tr("No answer")
}

/** The top of the Network page: whether lookups are private, through whom, and how fast they answered; a way to ask again. */
@Composable
internal fun DnsCard(now: Resolver, custom: String, times: Map<String, Long?>, onTest: () -> Unit) {
    val url = now.address(custom)
    val ms = times[url]
    val health = when { now == Resolver.Off -> Health.Off; url.isEmpty() || url in times && ms == null -> Health.Wrong; url !in times -> Health.Waiting; else -> Health.Good }
    val title = if (now == Resolver.Off) tr("Secure DNS off") else tr("Private lookups on · {1}", now.label)
    val about = when {
        now == Resolver.Off -> tr("Sites are found by your network's own lookups")
        url.isEmpty() -> if (custom.isBlank()) tr("Write its address below") else tr("That isn't an https address")
        url !in times -> tr("Asking…")
        ms == null -> tr("{1} didn't answer. Sites may not open until it does, or until you choose another", now.label)
        else -> tr("Sites are found over https · answered in {1} ms", ms)
    }
    StatusCard(title, about, health) { Button(tr("Test connection")) { onTest() } }
}

/** The resolvers, as tiles: the one in use lit, each with its time. Arrows go between them as they lie; OK chooses. */
@Composable
internal fun DnsTiles(now: Resolver, custom: String, times: Map<String, Long?>, first: FocusRequester, pick: (Resolver) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth < 520.dp) 2 else 3
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in Resolver.entries.chunked(cols)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                for (r in row) DnsTile(r, r == now, custom, times, (if (r == now) Modifier.focusRequester(first) else Modifier).weight(1f).fillMaxHeight()) { pick(r) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun DnsTile(r: Resolver, lit: Boolean, custom: String, times: Map<String, Long?>, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(14.dp)
    val name = if (r == Resolver.Off) tr("Off") else r.label
    val time = timeWord(r.address(custom), times)
    val words = when (r) {
        Resolver.Off -> listOf(r.label)
        Resolver.AdGuard -> listOf(tr("Blocks ads"), time)
        Resolver.Custom -> listOf(if (custom.isBlank()) "https://…/dns-query" else custom.trim().removePrefix("https://"), time)
        else -> listOf(time)
    }.filter { it.isNotEmpty() }.joinToString(" · ") + if (lit) " ✓" else ""
    Column(
        modifier.pressable(14.dp, inside = shape) { onClick() }
            .background(if (lit) Ink.pandan.copy(alpha = if (Ink.light) .12f else .08f) else Ink.raised, shape)
            .border(if (lit) 1.5.dp else 1.dp, if (lit) Ink.pandan else Ink.line, shape)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Txt(name, type.label.copy(fontWeight = FontWeight.Bold), maxLines = 1)
        Txt(words, settingNote(type).copy(color = if (lit) Ink.pandan else Ink.mute, fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Normal), Modifier.padding(top = 2.dp), 2)
    }
}

/** A field and its button, and under them what is wrong with what is written, or that it is in use. */
@Composable
internal fun AddressLine(text: TextFieldState, hint: String, wrong: String?, inUse: Boolean, ground: Color = Ink.raised, onClear: (() -> Unit)? = null, use: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(text, hint, Modifier.weight(1f), ImeAction.Done, ground = ground, onClear = onClear) { use() }
            Button(tr("Use"), null, Look.Primary) { use() }
        }
        if (wrong != null) Txt(wrong, settingNote(type).copy(color = Ink.chili), Modifier.padding(start = 6.dp, top = 6.dp), 3)
        else if (inUse) Row(Modifier.padding(start = 6.dp, top = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(Ink.pandan, CircleShape)); Txt(tr("In use"), settingNote(type).copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
    }
}

/** The proxy, HTTP or SOCKS5: a switch, and while it is on, its address. Off keeps what was written, for turning it on again. */
@Composable
internal fun ProxyCard(proxy: String, first: FocusRequester?, use: (String) -> String?) {
    val type = LocalType.current
    val at = remember { TextFieldState(proxy) }
    var open by remember { mutableStateOf(proxy.isNotEmpty()) }
    var wrong by remember { mutableStateOf<String?>(null) }
    fun apply() { wrong = use(at.text.toString()); if (wrong == null && at.text.isBlank()) open = false }
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().background(Ink.raised, shape)) {
        Row(
            Modifier.fillMaxWidth().then(if (first != null) Modifier.focusRequester(first) else Modifier).pressable(20.dp, inside = shape) {
                open = !open; wrong = null
                if (!open) { if (proxy.isNotEmpty()) use("") } else if (at.text.isNotBlank()) apply()
            }.padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) { Txt(tr("HTTP or SOCKS5 proxy"), settingName(type), maxLines = 2); Txt(tr("wireproxy's, a VPN's or your network's"), settingNote(type), Modifier.padding(top = 3.dp), 3) }
            Toggle(open)
        }
        if (open) Box(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
            AddressLine(at, "127.0.0.1:10000", wrong, proxy.isNotEmpty(), ground = Ink.well, onClear = { at.edit { replace(0, length, "") } }) { apply() }
        }
    }
}
