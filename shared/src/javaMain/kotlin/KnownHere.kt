package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** [Platform.knownHere] where Java looks names up: the system's DNS, as the app's requests use it while Secure DNS is off. */
suspend fun javaKnownHere(host: String): Boolean? = withTimeoutOrNull(6_000) {
    withContext(Dispatchers.IO) {
        // A filtering DNS (ControlD, AdGuard, NextDNS, Pi-hole) answers a name it blocks with 0.0.0.0 (or ::), not "no such name".
        try { java.net.InetAddress.getAllByName(host).any { !it.isAnyLocalAddress } } catch (_: java.net.UnknownHostException) { false } catch (_: Exception) { null }
    }
}
