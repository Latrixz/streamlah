package com.streamlah

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.*

/** The person's own mpv files (Endless_Strider, Discord): what of mpv.conf is the app's, whose a key is, and all of it in the real player. */
class OwnMpvTest {
    @Test fun places() {
        assertEquals("mpv.conf", mpvPlace("MPV.conf")); assertEquals("scripts/a.lua", mpvPlace("x/a.lua")); assertEquals("script-opts/a.conf", mpvPlace("a.conf")); assertEquals("shaders/b.glsl", mpvPlace("""C:\s\b.glsl"""))
        for (n in listOf("a.exe", ".lua", "", "a.js", "a.lua.txt")) assertNull(mpvPlace(n), n)
        // A set from elsewhere never writes out of mpv's folder.
        assertEquals(setOf("scripts/a.lua"), mpvFilesOf(mpvText(mapOf("scripts/a.lua" to "1", "../../evil.lua" to "2", "scripts/../../x.lua" to "3", "/etc/x.conf" to "4")))!!.keys)
        assertNull(mpvFilesOf("not json"))
    }

    @Test fun conf() {
        val c = ownConf("""
            # mine
            vo=gpu-next
            --deband=yes
            no-osc
            hwdec=auto-safe
            sub-outline-size=4
            sub-color='#FFAA00'
            glsl-shaders="~~/shaders/a.glsl;~~/shaders/gone.glsl"
            glsl-shaders-append=~~/shaders/b.glsl
            cache-secs=10
            profile=soft
            [soft]
            sub-font-size=55
            [dark]
            profile-cond=height<720
            saturation=5
            input-ipc-server=/tmp/x
        """.trimIndent(), setOf("shaders/a.glsl", "shaders/b.glsl"))
        assertEquals(listOf("vo", "osc", "hwdec", "cache-secs", "input-ipc-server"), c.left)
        assertEquals(listOf("a.glsl", "b.glsl"), c.shaders); assertEquals(listOf("gone.glsl"), c.missing)
        assertEquals(setOf("deband", "sub-border-size", "sub-color", "sub-font-size"), c.names)
        assertEquals(17, c.text.lines().size, "each line stays in its place"); assertEquals("--deband=yes", c.text.lines()[2]); assertFalse("gpu-next" in c.text || "input-ipc" in c.text)
        assertEquals("[soft]", c.text.lines()[11])
    }

    /** However a shader's path is written (Endless_Strider: `~/shaders/my.glsl`, or a whole path), it is the file added under that name. */
    @Test fun shaderPaths() {
        val have = setOf("mpv.conf", "shaders/my.glsl", "shaders/Two b.glsl")
        for (p in listOf("~/shaders/my.glsl", "~~/shaders/my.glsl", "/home/me/.config/mpv/shaders/my.glsl", """C:\mpv\shaders\my.glsl""", "my.glsl", "\"~/shaders/my.glsl\"", "'~/s/MY.glsl'", "~/shaders/my.glsl # sharpen", "\"~/my.glsl\" # a 'note'"))
            for (o in listOf("glsl-shaders", "glsl-shader", "glsl-shaders-append")) ownConf("$o=$p", have).let { assertEquals(listOf("my.glsl"), it.shaders, "$o=$p"); assertTrue(it.missing.isEmpty(), p) }
        assertEquals(listOf("my.glsl", "Two b.glsl"), ownConf("""glsl-shaders="C:\s\my.glsl;D:\s\Two b.glsl"""", have).shaders)
        assertEquals(listOf("Two b.glsl"), ownConf("glsl-shaders=~/my.glsl\nglsl-shaders-append=~/Two b.glsl\nglsl-shaders-remove=~/my.glsl", have).shaders)
        // In a profile: put on for every video, or only when its time comes.
        val c = ownConf("glsl-shaders=~/my.glsl\nprofile=more\n[more]\nglsl-shaders-append=~/x/Two b.glsl # soft\nprofile=more\n[small]\nprofile-cond=height<720\nglsl-shaders=\"~/my.glsl:/a/Two b.glsl\"\nglsl-shaders-append=~/gone.glsl", have, ';')
        assertEquals(listOf("my.glsl", "Two b.glsl"), c.shaders); assertEquals(listOf("gone.glsl"), c.missing)
        val t = c.text.lines(); assertEquals("glsl-shaders-append=\"~~/shaders/Two b.glsl\"", t[3]); assertEquals("glsl-shaders=\"~~/shaders/my.glsl;~~/shaders/Two b.glsl\"", t[7]); assertEquals("glsl-shaders-append=~/gone.glsl", t[8])
        // A key's.
        fun i(l: String, sep: Char = ':') = ownInput(l, have, sep)
        assertEquals("F2 change-list glsl-shaders toggle \"~~/shaders/my.glsl\"; show-text \"my.glsl\" # my.glsl", i("F2 change-list glsl-shaders toggle ~/shaders/my.glsl; show-text \"my.glsl\" # my.glsl"))
        assertEquals("CTRL+1 no-osd change-list glsl-shaders set \"~~/shaders/my.glsl;~~/shaders/Two b.glsl\"", i("CTRL+1 no-osd change-list glsl-shaders set \"~~/shaders/my.glsl:~/Two b.glsl\"", ';'))
        assertEquals("F3 cycle-values glsl-shaders \"~~/shaders/my.glsl\" \"\"\n", i("""F3 cycle-values glsl-shaders "C:\\s\\my.glsl" """ .trimEnd() + " \"\"\n"))
        for (l in listOf("F4 change-list glsl-shaders toggle \"~/gone.glsl\"", "F5 change-list glsl-shaders clr \"\"", "# F2 change-list glsl-shaders toggle ~/my.glsl", "g show-text \"my.glsl\"", "k show-text Don't; cycle deband")) assertEquals(l, i(l))
    }

    @Test fun keys() {
        fun k(key: Key, c: Char = '\u0000', shift: Boolean = false, ctrl: Boolean = false, desk: Boolean = true) = mpvKeys(key, c.code, shift, ctrl, false, false, desk)
        assertEquals(listOf("g"), k(Key.G, 'g')); assertEquals(listOf("G"), k(Key.G, 'G', shift = true)); assertEquals(listOf("Ctrl+h"), k(Key.H, '\u0008', ctrl = true)); assertEquals(listOf("SHARP"), k(Key.Three, '#', shift = true))
        assertEquals(listOf("Shift+LEFT"), k(Key.DirectionLeft, shift = true)); assertTrue(k(Key.DirectionLeft, desk = false).isEmpty()); assertTrue(k(Key.Enter, desk = false).isEmpty())
        assertTrue(k(Key.Escape).isEmpty()); assertTrue(k(Key.Back).isEmpty())
        assertEquals(mpvKeyName("Shift+Ctrl+f5"), mpvKeyName("Ctrl+Shift+F5")); assertEquals("Ctrl++", mpvKeyName("Ctrl++"))
        val b = mpvBindings("""[{"key":"q","cmd":"quit","is_weak":true,"section":"default","priority":-1},{"key":"g","cmd":"nonscalable script-binding a/b","is_weak":true,"section":"input_a","priority":-1},
            {"key":"g","cmd":"add gamma 1","is_weak":false,"section":"default","priority":13},{"key":"k","cmd":"nonscalable script-binding a/k","is_weak":true,"section":"input_a","priority":-1},
            {"key":"x","cmd":"no-osd quit","is_weak":false,"section":"default","priority":13},{"key":"f","cmd":"cycle fullscreen","is_weak":false,"section":"default","priority":13}]""")
        assertEquals(setOf("g", "k", "x", "f"), b.keys); assertEquals("add gamma 1", b["g"]!!.command); assertEquals("a/k", b["k"]!!.script)
        assertTrue(b["x"]!!.apps && b["f"]!!.apps && !b["g"]!!.apps && !b["k"]!!.apps)
    }

    /** Opened at once, time after time: a picture each time. Opened just as its pictures moved to the graphics chip, a video had only its sound. */
    @Test fun pictureEveryTime() {
        val native = File("../desktopApp/native/macos").canonicalFile; val video = File("../site/public/film.mp4").takeIf { it.exists() } ?: File(System.getenv("VIDEO") ?: return println("no video: not tried"))
        if (!System.getProperty("os.name").startsWith("Mac") || !File(native, "libmpv.dylib").exists()) return println("no mpv: not tried")
        System.setProperty("streamlah.native", native.path)
        val dir = File("/tmp/ownmpv-test/$MPV_DIR/two").apply { deleteRecursively(); mkdirs() }; File(dir, "mpv.conf").writeText("deband=yes\n")
        runBlocking(Dispatchers.Main) { for (i in 1..25) {
            val p = mpvVideo(OkHttpClient(), File("/tmp/ownmpv-test/subs"), 0, false, previews = false, own = OwnMpvReady(dir.path, setOf("deband"), emptyList()))
            p.size(320, 180); p.look(Prefs(volume = 0)); delay(i % 5 * 4L)
            p.open(Stream("film", video.toURI().toString(), 0, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
            val t0 = System.currentTimeMillis(); while (!(p.showing && p.frameShaded && p.frame != null) && System.currentTimeMillis() - t0 < 8_000) delay(10)
            val said = File(dir, "last.log").readText()
            p.release()
            assertTrue(p.showing && p.frameShaded && "No render context" !in said, "no picture the ${i}th time")
        } }
    }

    /** With the Mac's own mpv: the person's settings are put on and Settings' own not over them, a script runs with its settings, keys do as said, a shader is drawn, and a line mpv can't read is told. */
    @Test fun playsWithThem() {
        val native = File("../desktopApp/native/macos").canonicalFile; val video = File("../site/public/film.mp4").takeIf { it.exists() } ?: File(System.getenv("VIDEO") ?: return println("no video: not tried"))
        if (!System.getProperty("os.name").startsWith("Mac") || !File(native, "libmpv.dylib").exists()) return println("no mpv: not tried")
        System.setProperty("streamlah.native", native.path)
        val dir = File("/tmp/ownmpv-test/$MPV_DIR/one").apply { deleteRecursively(); mkdirs() }
        val conf = ownConf("sub-font-size=71\nvo=gpu\nnot-an-option=1\ndeband=yes\nglsl-shaders=~/mine/red.glsl # red\n[reds]\nglsl-shaders=/no/such/red.glsl", setOf("shaders/red.glsl"))
        fun put(n: String, t: String) = File(dir, n).apply { parentFile.mkdirs() }.writeText(t)
        put("mpv.conf", conf.text); put("input.conf", ownInput("g add saturation 7\nx quit\nF2 change-list glsl-shaders clr \"\"\nF3 change-list glsl-shaders toggle ~/else/where/red.glsl\nF4 apply-profile reds\n", setOf("shaders/red.glsl"))); put("script-opts/hello.conf", "word=hey\n"); put("scripts/broken.lua", "error('broken')")
        put("scripts/hello.lua", "local o={word='no'}; require('mp.options').read_options(o,'hello')\nmp.add_hook('on_load',50,function() mp.set_property('user-data/hook',o.word) end)\nmp.add_key_binding('k','hello',function() mp.set_property('user-data/pressed','yes') end)")
        val red = "//!HOOK OUTPUT\n//!BIND HOOKED\nvec4 hook() { return vec4(1.0, 0.0, 0.0, 1.0); }\n"
        put("shaders/red.glsl", red)
        val p = mpvVideo(OkHttpClient(), File("/tmp/ownmpv-test/subs"), 0, false, previews = false, own = OwnMpvReady(dir.path, conf.names, conf.shaders.map { "~~/shaders/$it" }))
        runBlocking(Dispatchers.Main) {
            p.size(640, 360); p.look(Prefs(volume = 0, size = 150))
            p.open(Stream("film", video.toURI().toString(), 0, "VIDEO", emptyMap(), false), emptyList(), 5_000, false, 0)
            suspend fun until(what: String, f: () -> Boolean) { val t0 = System.currentTimeMillis(); while (!f()) { check(System.currentTimeMillis() - t0 < 15_000) { "never: $what; failure=${p.failure}\n" + File(dir, "last.log").takeIf { it.exists() }?.readText()?.takeLast(3000) }; delay(40) } }
            until("a picture") { p.showing && p.frame != null }
            fun got(n: String) = p.core!!.get(n)
            assertEquals(71.0, got("sub-font-size")!!.toDouble()); assertEquals("yes", got("deband")); assertTrue("hey" in got("user-data/hook").orEmpty())
            until("keys") { p.ownKey(listOf("k")) }; until("the script's key") { "yes" in got("user-data/pressed").orEmpty() }
            assertTrue(p.ownKey(listOf("g"))); until("input.conf's key") { got("saturation")!!.toDouble() == 7.0 }
            assertFalse(p.ownKey(listOf("x")), "quit stays the app's"); assertFalse(p.ownKey(listOf("q"))); assertTrue(p in OwnMpvNow.players)
            until("the shader") { p.frameShaded && p.frame!!.bitmap().let { b -> b.toPixelMap()[320, 180].let { it.red > .9f && it.green < .1f } } }
            fun isRed() = p.frame!!.bitmap().let { b -> b.toPixelMap()[320, 180].let { it.red > .9f && it.green < .1f } }
            // The very one mpv.conf put on is taken off by a key that names it by another path, and put on again.
            assertTrue(p.ownKey(listOf("F3"))); until("off by the key") { !isRed() }; p.ownKey(listOf("F3")); until("on by the key") { isRed() }
            assertTrue(p.ownKey(listOf("F2"))); until("all off") { !isRed() }; p.ownKey(listOf("F4")); until("on by a profile") { isRed() }
            val at = p.positionMs; delay(1500); assertTrue(p.positionMs > at + 800 && p.failure == null, "plays on")
            val said = mpvSaid(File(dir, "last.log").readText(), setOf("scripts/broken.lua", "scripts/hello.lua")); println(said)
            assertTrue(said.any { "mpv.conf:3" in it && "not-an-option" in it } && said.any { it.startsWith("broken:") && "broken" in it.substringAfter(':') }, "$said")
            p.release(); delay(500); assertFalse(p in OwnMpvNow.players)
        }
    }
}
