package com.streamlah

import kotlin.concurrent.Volatile

/** A proxy StreamLah's requests go through (wireproxy's, a VPN's, a school's or an office's): its host and port, http's or, with [socks], SOCKS5's. */
data class ProxyAt(val host: String, val port: Int, val socks: Boolean = false) {
    private val at get() = if (':' in host) "[$host]:$port" else "$host:$port"
    /** As it is written and kept ([proxyAt] reads it): an http one without its scheme, as before there were others. */
    override fun toString() = if (socks) "socks5://$at" else at
    val url get() = if (socks) "socks5://$at" else "http://$at"
}

/** What was written: "127.0.0.1:10000", "http://127.0.0.1:10000/", "[::1]:8080", "socks5://127.0.0.1:1080". Null where it isn't one. */
fun proxyAt(text: String): ProxyAt? {
    val said = Regex("^(http|socks5h?|socks)://", RegexOption.IGNORE_CASE).find(text.trim())
    val t = text.trim().substring(said?.value?.length ?: 0).trimEnd('/')
    val m = Regex("^(\\[[0-9a-fA-F:.]+]|[A-Za-z0-9.-]+):(\\d{1,5})$").find(t) ?: return null
    val port = m.groupValues[2].toInt().takeIf { it in 1..65535 } ?: return null
    return ProxyAt(m.groupValues[1].removePrefix("[").removeSuffix("]"), port, said?.value?.startsWith("socks", true) == true)
}

/**
 * This device and its own network: reached straight, never through the proxy. TorrServer, the engine's relay, a Jellyfin
 * or Plex at home and a television's cast are there, and a tunnel's far end couldn't reach them.
 */
fun nearby(host: String): Boolean {
    val h = host.lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')
    if (h.isEmpty() || h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
    if (':' in h) return h == "::1" || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")
    if ('.' !in h) return true
    val n = h.split('.').takeIf { it.size == 4 }?.map { it.toIntOrNull() ?: return false } ?: return false
    return n[0] == 127 || n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] in 16..31 || n[0] == 169 && n[1] == 254 || n[0] == 0
}

/** The proxy set on this device (Settings → Network), null for none. Each platform puts it to use in [Platform.network]. */
object Proxying {
    @Volatile var now: ProxyAt? = null
    /**
     * Where the player and the browser go when no proxy is set but secure DNS is ([DnsRelay]): they look names up themselves.
     * And where the proxy set is a SOCKS one, which mpv can't be told of: the relay goes on through it.
     */
    @Volatile var relay: ProxyAt? = null
    /** What the player and the browser are told: the proxy (a SOCKS one by the relay; without that, the proxy itself, never straight), else the relay. */
    val outside get() = now?.let { if (it.socks) relay ?: it else it } ?: relay
    /** The proxy [url] goes by, or null where it goes straight. */
    fun forUrl(url: String): ProxyAt? = outside?.takeUnless { !url.startsWith("http", true) || nearby(hostOnly(url)) }
}

/** [url]'s host without its port. */
fun hostOnly(url: String) = hostOf(url).let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }

/** What a browser is told to reach straight (Chromium's and WebView's rules). */
val NEARBY_RULES = listOf("<local>", "localhost", "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "[::1]", "*.local", "*.lan")
