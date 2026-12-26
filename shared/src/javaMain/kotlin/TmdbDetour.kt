package com.streamlah

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * TMDB asked as any server is, else by its other name, else at the address a resolver over https gives for it, and its
 * pictures likewise (they have no other name): for networks that block it. Only TMDB's own names go this way.
 */
class TmdbDetour(plain: OkHttpClient, dns: Dns = HttpsNames(plain)) : Interceptor {
    private val titles = Ways(3); private val pictures = Ways(2)
    private val secure = plain.newBuilder().dns(dns).connectTimeout(4, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.request()
        val ways = when (r.url.host) { TMDB_HOST -> titles; TMDB_PICTURES -> pictures; else -> return chain.proceed(r) }
        // A blocked name mostly leads nowhere rather than failing: not waited for as long as a slow server is.
        val quick = chain.withConnectTimeout(4, TimeUnit.SECONDS)
        // What changes something there is sent again only where it surely never arrived.
        val safe = r.method == "GET" || r.method == "HEAD"
        return ways.go({ e -> e !is IOException || chain.call().isCanceled() || !safe && !neverSent(e) }) { way ->
            when {
                way == 0 -> quick.proceed(r)
                way == 1 && ways === titles -> quick.proceed(r.newBuilder().url(r.url.newBuilder().host(TMDB_OTHER).build()).build())
                else -> secure.newCall(r).execute()
            }
        }
    }
    private fun neverSent(e: Exception) = e is UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException || e is javax.net.ssl.SSLHandshakeException || e is javax.net.ssl.SSLPeerUnverifiedException
}

/** Names looked up over https whatever the settings say: Cloudflare's resolver, else Google's, each reached by its address. */
class HttpsNames(plain: OkHttpClient) : Dns {
    private class Kept(val until: Long, val found: List<InetAddress>)
    private val kept = ConcurrentHashMap<String, Kept>()
    private val by = listOf(Resolver.Cloudflare, Resolver.Google).map { r ->
        r to plain.newBuilder().callTimeout(4, TimeUnit.SECONDS).dns(object : Dns { override fun lookup(hostname: String) = r.at.map { InetAddress.getByName(it) } }).build()
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    override fun lookup(hostname: String): List<InetAddress> {
        kept[hostname]?.let { if (it.until > System.currentTimeMillis()) return it.found }
        val q = kotlin.io.encoding.Base64.UrlSafe.encode(dnsQuestion(hostname, 1)).trimEnd('=')
        for ((r, client) in by) {
            val a = try {
                client.newCall(Request.Builder().url(r.url.toHttpUrl().newBuilder().setQueryParameter("dns", q).build()).header("Accept", "application/dns-message").build()).execute().use { if (it.isSuccessful) dnsAnswer(it.body.bytes(), 1) else null }
            } catch (_: IOException) { null } ?: continue
            if (a.addresses.isEmpty()) continue
            return a.addresses.map { InetAddress.getByAddress(hostname, it) }.also { kept[hostname] = Kept(System.currentTimeMillis() + a.seconds * 1000L, it) }
        }
        throw UnknownHostException("Unable to resolve host \"$hostname\"")
    }
}
