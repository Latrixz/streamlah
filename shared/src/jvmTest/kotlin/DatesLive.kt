package com.streamlah

import kotlinx.coroutines.*
import java.nio.file.Files
import kotlin.test.*

/** Real lists' dates from GitHub, as the page of sources added twice asks them: DATES=1 ./gradlew :shared:jvmTest --tests '*DatesLive*'. */
class DatesLive {
    @Test fun asked() = runBlocking<Unit> {
        if (System.getenv("DATES") == null) return@runBlocking
        val dir = Files.createTempDirectory("dates").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val s = Store(DesktopPlatform(dir, dir, scope), scope); val raw = "https://raw.githubusercontent.com"
        fun i(url: String, name: String, vega: Boolean = false) = Installed(PluginInfo(name, name, url), "/x", listOf(Source(name, url, vega = vega)), key = url)
        val all = listOf(i("$raw/SaurabhKaperwan/CSX/builds/MoviesDrive.cs3", "MoviesDrive"), i("$raw/phisher98/cloudstream-extensions-phisher/refs/heads/builds/Anichi.cs3", "Anichi"),
            i("$raw/keyiflerolsun/Kekik-cloudstream/builds/DiziBox.cs3", "DiziBox"), i("$raw/Zenda-Cross/vega-providers/main/dist/vega", "vega", true))
        val at = System.currentTimeMillis(); withTimeout(50_000) { s.dates.ask(all) }
        for (x in all) println("${x.info.name}: ${s.dates.known[x.key]?.let { isoTime(it.code) + " list " + isoTime(it.list) }}"); println("${System.currentTimeMillis() - at} ms")
        assertNotNull(s.dates.known[all[0].key]!!.sure); assertNull(s.dates.known[all[1].key]!!.sure); assertTrue(s.dates.known[all[1].key]!!.list > 0); assertNotNull(s.dates.known[all[3].key]!!.sure)
    }
}
