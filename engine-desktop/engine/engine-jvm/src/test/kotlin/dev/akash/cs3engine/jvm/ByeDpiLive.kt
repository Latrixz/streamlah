package dev.akash.cs3engine.jvm

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import dev.akash.cs3engine.WayOut
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * StreamLah, by hand with ByeDPI itself (Phisher's): `BYEDPI=/path/ByeDPI.cs3 ./gradlew -p engine-desktop/engine :engine-jvm:test --tests '*ByeDpiLive*'`.
 * A site that fails through its proxy, the proxy working, leaves it on: it once sent every request straight for 15 s.
 */
class ByeDpiLive {
    @Test fun aSiteFailingLeavesItOn() {
        val file = System.getenv("BYEDPI") ?: return
        val engine = JvmEngine.create(createTempDirectory("byedpi").toFile(), "test")
        val mapper = jacksonObjectMapper()
        val loaded = mapper.readTree(runBlocking { engine.respond(mapper.writeValueAsString(mapOf("id" to 1, "method" to "loadPlugin", "params" to mapOf("path" to File(file).absolutePath)))) })
        println("BYEDPI $loaded".take(400))
        assertTrue(loaded["result"]["network"].asBoolean())
        val until = System.currentTimeMillis() + 10_000
        while (System.getProperty("byedpi.enabled") != "1" && System.currentTimeMillis() < until) Thread.sleep(50)
        assertEquals("1", System.getProperty("byedpi.enabled"))
        val client = com.lagradost.cloudstream3.app.baseClient
        assertTrue(client.proxySelector is WayOut && java.net.ProxySelector.getDefault() is WayOut)
        System.clearProperty("byedpi.cooldown")
        val failed = runCatching { client.newCall(okhttp3.Request.Builder().url("https://nothing-here.invalid/").build()).execute().close() }.exceptionOrNull()
        println("BYEDPI failed as $failed, cooldown ${System.getProperty("byedpi.cooldown")}")
        assertNotNull(failed)
        assertNull(System.getProperty("byedpi.cooldown"))
        // Unguarded, as it was: the same failure sends everything straight for a while.
        WayOut.of(client.proxySelector)!!.connectFailed(java.net.URI("https://nothing-here.invalid/"), java.net.InetSocketAddress("127.0.0.1", System.getProperty("byedpi.port").toInt()), java.io.IOException())
        assertNotNull(System.getProperty("byedpi.cooldown"))
        assertEquals(listOf(java.net.Proxy.NO_PROXY), client.proxySelector.select(java.net.URI("https://4khdhub.one/")))
    }
}
