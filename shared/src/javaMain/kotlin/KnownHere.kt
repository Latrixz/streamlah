package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** [Platform.knownHere] where Java looks names up: the system's DNS, as the app's requests use it while Secure DNS is off. */
suspend fun javaKnownHere(host: String): Boolean? = withTimeoutOrNull(6_000) {
    withContext(Dispatchers.IO) {
        try { java.net.InetAddress.getAllByName(host); true } catch (_: java.net.UnknownHostException) { false } catch (_: Exception) { null }
    }
}
