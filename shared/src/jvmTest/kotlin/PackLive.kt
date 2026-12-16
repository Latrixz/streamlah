package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A shared set read from StreamLah Assistant and installed, as on a computer, over the network: PACK=<code> (a set with lists, extensions and add-ons). */
class PackLive {
    @Test fun installs() {
        val code = System.getenv("PACK") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/slpack").apply { deleteRecursively(); mkdirs() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        val (p, why) = main { Packs.read(platform, code) }
        assertNull(why); p!!
        println("PACK read ${p.name}: ${p.says}; has here ${store.packHas(p)}")
        val said = main { withTimeout(240_000) { store.takePack(p) } }
        println("PACK said: $said; lists ${store.saved.repos.map { it.name }}, installed ${store.saved.installed.map { it.info.internalName }}, add-ons ${store.saved.addons.map { it.name }}")
        assertEquals(p.keys, store.packHas(p), "all of it is here")
        // Again: nothing new.
        assertEquals(tr("They are already here"), main { store.takePack(p) })
    }
}
