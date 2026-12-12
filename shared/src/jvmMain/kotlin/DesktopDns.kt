package com.streamlah

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.net.spi.InetAddressResolver
import java.net.spi.InetAddressResolverProvider
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.stream.Stream

/**
 * Secure DNS on a computer, for the whole Java process: the app's, the engine's and the extensions' connections all look names
 * up through Java ([DnsProvider]), which asks here. Over https when it is set; where the resolver can't be reached, the system
 * is asked, so nothing stops working. The player and the browser look names up themselves: they go by [DnsRelay].
 */
object DesktopDns {
    private class Kept(val until: Long, val found: List<InetAddress>)
    private val kept = ConcurrentHashMap<String, Kept>()
    @Volatile private var url = ""
    @Volatile private var at: List<InetAddress> = emptyList()
    /** Java's own resolver, as it was before ours: set by [DnsProvider]. */
    @Volatile internal var system: InetAddressResolver? = null
    /** The engine's process: the app writes the resolver here, and it is read again as it changes. */
    @Volatile private var file: File? = null
    @Volatile private var looked = 0L; @Volatile private var stamp = -1L
    /** In tests, an answer without asking anyone. */
    @Volatile internal var asker: ((host: String, type: Int) -> DnsAnswer?)? = null

    val on get() = (read() ?: url).isNotEmpty()

    private fun systemLookup(host: String): List<InetAddress> =
        system?.lookupByName(host, InetAddressResolver.LookupPolicy.of(InetAddressResolver.LookupPolicy.IPV4 or InetAddressResolver.LookupPolicy.IPV6))?.toList()
            ?: throw UnknownHostException(host)

    // Its own name is reached by the addresses known for it, so a network that blocks names can't stop the resolver itself.
    private val client by lazy {
        OkHttpClient.Builder().callTimeout(4, TimeUnit.SECONDS).dns(object : okhttp3.Dns {
            override fun lookup(hostname: String) = at.ifEmpty { systemLookup(hostname) }
        }).build()
    }

    /** The setting, in the app. False where nothing changed. */
    fun use(r: Resolver, custom: String): Boolean {
        val to = if (r == Resolver.Custom) custom.trim().takeIf { it.toHttpUrlOrNull()?.isHttps == true }.orEmpty() else r.url
        if (to == url) return false
        set(to, r.at)
        return true
    }
    private fun set(to: String, addresses: List<String>) {
        at = addresses.mapNotNull { runCatching { InetAddress.getByAddress(it, numeric(it)) }.getOrNull() }; url = to; kept.clear()
    }

    /** What the engine is told: the resolver's address, then the addresses it is at. */
    fun write(f: File, r: Resolver) { runCatching { f.parentFile?.mkdirs(); f.writeText(if (url.isEmpty()) "" else (listOf(url) + r.at).joinToString("\n")) } }
    /** Followed from [f], which the app keeps ([write]). */
    fun follow(f: File) { file = f; stamp = -1; looked = 0; read() }
    internal fun unfollow() { file = null }

    private fun read(): String? {
        val f = file ?: return null
        val now = System.currentTimeMillis(); if (now - looked < 1000) return url
        looked = now
        val stamped = f.lastModified(); if (stamped == stamp) return url
        stamp = stamped
        val lines = runCatching { f.readLines().map { it.trim() }.filter { it.isNotEmpty() } }.getOrDefault(emptyList())
        val to = lines.firstOrNull()?.takeIf { it.toHttpUrlOrNull()?.isHttps == true }.orEmpty()
        if (to != url) set(to, lines.drop(1))
        return url
    }

    /** [host]'s addresses, or null where the system is to be asked. */
    fun lookup(host: String): List<InetAddress>? {
        read()
        val to = url.toHttpUrlOrNull()
        // Addresses as they are, and names only this network knows.
        if (to == null || !host.contains('.') || nearby(host) || Regex("[0-9.]+|.*:.*").matches(host) || host.equals(to.host, true)) return null
        kept[host]?.let { if (it.until > System.currentTimeMillis()) return it.found }
        val four = ask(to.toString(), host, 1) ?: return null
        val six = ask(to.toString(), host, 28)
        val found = (four.addresses + six?.addresses.orEmpty()).map { InetAddress.getByAddress(host, it) }
        if (found.isEmpty()) throw UnknownHostException("$host isn't known to the secure DNS")
        if (kept.size > 400) kept.clear()
        kept[host] = Kept(System.currentTimeMillis() + four.seconds * 1000L, found)
        return found
    }

    private fun ask(to: String, host: String, type: Int): DnsAnswer? = asker?.let { return it(host, type) } ?: try {
        val q = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(dnsQuestion(host, type))
        val u = to.toHttpUrlOrNull()!!.newBuilder().setQueryParameter("dns", q).build()
        client.newCall(Request.Builder().url(u).header("Accept", "application/dns-message").build()).execute().use { if (it.isSuccessful) dnsAnswer(it.body.bytes(), type) else null }
    } catch (_: java.io.IOException) { null } catch (_: IllegalArgumentException) { null }

    private fun numeric(ip: String): ByteArray = if (':' in ip) Inet6Address.getByName(ip).address else ip.split('.').map { it.toInt().toByte() }.toByteArray()
}

/** Java's resolver for the process (named in META-INF/services): ours where secure DNS is on, the system's otherwise. */
class DnsProvider : InetAddressResolverProvider() {
    override fun name() = "StreamLah"
    override fun get(configuration: Configuration): InetAddressResolver {
        val system = configuration.builtinResolver()
        DesktopDns.system = system
        return object : InetAddressResolver {
            override fun lookupByName(host: String, policy: InetAddressResolver.LookupPolicy): Stream<InetAddress> {
                val found = DesktopDns.lookup(host) ?: return system.lookupByName(host, policy)
                val c = policy.characteristics()
                val four = c and InetAddressResolver.LookupPolicy.IPV4 != 0; val six = c and InetAddressResolver.LookupPolicy.IPV6 != 0
                val sixFirst = c and InetAddressResolver.LookupPolicy.IPV6_FIRST != 0
                val fit = found.filter { (four && it is Inet4Address) || (six && it is Inet6Address) }.sortedBy { if ((it is Inet6Address) == sixFirst) 0 else 1 }
                if (fit.isEmpty()) throw UnknownHostException(host)
                return fit.stream()
            }
            override fun lookupByAddress(addr: ByteArray) = system.lookupByAddress(addr)
        }
    }
}
