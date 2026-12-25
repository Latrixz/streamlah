package com.streamlah

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlin.test.*

class TrustTest {
    private val pem = File("../androidApp/src/main/assets/cacert.pem").readText()

    /** Mozilla's list alone, as an Android 6 that knows none of today's authorities would have it: GitHub's downloads and its API are reached. */
    @Test fun listAloneReachesGitHub() {
        val (f, t) = trustWith(emptyList(), pem)
        assertTrue(t.acceptedIssuers.size > 100, "${t.acceptedIssuers.size}")
        val c = OkHttpClient.Builder().sslSocketFactory(f, t).build()
        for (u in listOf("https://release-assets.githubusercontent.com/", "https://api.github.com/", "https://streamlah-assistant.airroom.workers.dev/")) {
            runCatching { c.newCall(Request.Builder().url(u).head().build()).execute().close() }.onFailure { fail("$u: $it") }
        }
    }
    /** And with nothing trusted, the same is refused: the check above is not passed by chance. */
    @Test fun nothingTrustedIsRefused() {
        val (f, t) = trustWith(emptyList(), "")
        val c = OkHttpClient.Builder().sslSocketFactory(f, t).build()
        assertFailsWith<javax.net.ssl.SSLException> { c.newCall(Request.Builder().url("https://release-assets.githubusercontent.com/").head().build()).execute().close() }
    }
    /**
     * Made the default, a client given no trust of its own trusts it too (an extension's own OkHttpClient, Eclipsia's): with
     * nothing in it GitHub is refused, with Mozilla's list reached. The JVM's own default comes back after.
     */
    @Test fun defaultForClientsOfTheirOwn() {
        val was = java.security.Security.getProperty("ssl.TrustManagerFactory.algorithm"); val context = javax.net.ssl.SSLContext.getDefault()
        try {
            fun head() = OkHttpClient().newCall(Request.Builder().url("https://release-assets.githubusercontent.com/").head().build()).execute().close()
            trustedByDefault(trustWith(emptyList(), "").second).getOrThrow()
            assertFailsWith<javax.net.ssl.SSLException> { head() }
            trustedByDefault(trustWith(emptyList(), pem).second).getOrThrow()
            runCatching { head() }.onFailure { fail("$it") }
            // Given keys of its own, a factory is the system's, as before.
            val own = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null) }
            val t = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply { init(own) }.trustManagers.single() as javax.net.ssl.X509TrustManager
            assertEquals(0, t.acceptedIssuers.size)
        } finally {
            java.security.Security.setProperty("ssl.TrustManagerFactory.algorithm", was ?: "PKIX"); javax.net.ssl.SSLContext.setDefault(context)
            java.security.Security.getProviders().filter { it.name == "StreamLahTrust" }.forEach { java.security.Security.removeProvider(it.name) }
        }
    }
}
