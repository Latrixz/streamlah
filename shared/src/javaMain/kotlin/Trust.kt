package com.streamlah

/**
 * Certificate authorities trusted together: [system]'s own and those of a PEM list (Mozilla's, assets/cacert.pem),
 * read one by one, as the list has words between its certificates. Certificates are checked just as fully against them.
 */
fun trustWith(system: List<java.security.cert.X509Certificate>, pem: String): Pair<javax.net.ssl.SSLSocketFactory, javax.net.ssl.X509TrustManager> {
    val keys = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null) }
    system.forEachIndexed { i, c -> keys.setCertificateEntry("system$i", c) }
    val made = java.security.cert.CertificateFactory.getInstance("X.509")
    Regex("-----BEGIN CERTIFICATE-----[^-]+-----END CERTIFICATE-----").findAll(pem).forEachIndexed { i, m ->
        runCatching { keys.setCertificateEntry("list$i", made.generateCertificate(m.value.byteInputStream())) }
    }
    val trust = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        .trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
    val tls = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    return tls.socketFactory to trust
}

/**
 * [trust] is what any client trusts that is given no trust of its own: an extension's own OkHttpClient (Eclipsia's scrapers
 * make theirs, so SweetFox's sites, all Let's Encrypt's, failed on an Android 6 television while the app's own requests
 * worked), Java's default SSLContext and whatever asks TrustManagerFactory for its default with no keys.
 */
fun trustedByDefault(trust: javax.net.ssl.X509TrustManager) = runCatching {
    val name = "StreamLahPKIX"
    val provider = TrustProvider(name, trust)
    java.security.Security.removeProvider(provider.name); java.security.Security.addProvider(provider)
    java.security.Security.setProperty("ssl.TrustManagerFactory.algorithm", name)
    javax.net.ssl.SSLContext.setDefault(javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) })
}

/** [trustedByDefault]'s TrustManagerFactory, [name]. */
private class TrustProvider(name: String, trust: javax.net.ssl.X509TrustManager) : java.security.Provider("StreamLahTrust", 1.0, "Today's certificate authorities on old Android") {
    init {
        putService(object : Service(this, "TrustManagerFactory", name, OldAndroidTrust::class.java.name, null, null) {
            override fun newInstance(constructorParameter: Any?): Any = OldAndroidTrust(trust)
        })
    }
}

/** The default TrustManagerFactory where [trustedByDefault] made it: [trust] where no keys are given, the system's PKIX with the keys given, as before. */
private class OldAndroidTrust(private val trust: javax.net.ssl.X509TrustManager) : javax.net.ssl.TrustManagerFactorySpi() {
    private var managers: Array<javax.net.ssl.TrustManager> = arrayOf(trust)
    override fun engineInit(keys: java.security.KeyStore?) {
        managers = if (keys == null) arrayOf(trust) else javax.net.ssl.TrustManagerFactory.getInstance("PKIX").apply { init(keys) }.trustManagers
    }
    override fun engineInit(spec: javax.net.ssl.ManagerFactoryParameters?) {
        managers = javax.net.ssl.TrustManagerFactory.getInstance("PKIX").apply { init(spec) }.trustManagers
    }
    override fun engineGetTrustManagers(): Array<javax.net.ssl.TrustManager> = managers
}
