package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A real song found by Music's search and tapped, and what follows it, over the whole app without its sound: ENDLESS="Alan Walker Faded"; ENDLESS_ONLY=audius without YouTube Music. */
class EndlessQueueLive {
    private class Out : AudioOut {
        override var events: AudioEvents? = null
        val opened = mutableListOf<String>(); var readied: String? = null; var going = false
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) { opened += s.url; going = true; readied = null }
        override fun follow(s: MusicStream?, about: NowPlaying?) { readied = s?.url }
        override fun play() { going = true }; override fun pause() { going = false }; override fun seek(ms: Long) {}; override fun stop() { going = false }
        override val positionMs = 30_000L; override val durationMs = 200_000L; override val playing get() = going; override val buffering = false
        override fun show(n: NowPlaying?) {}
    }
    @Test fun follows() = runBlocking {
        val q = System.getenv("ENDLESS")?.ifEmpty { null } ?: return@runBlocking; val audius = System.getenv("ENDLESS_ONLY") == "audius"
        val one = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher(); val scope = CoroutineScope(one + SupervisorJob()); val out = Out()
        val dir = java.nio.file.Files.createTempDirectory("sl-endless").toFile()
        val real = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
        val store = Store(object : Platform by real { override fun audio(): AudioOut = out }, scope); store.start().join()
        withContext(one) {
            val m = store.music; val url = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"
            if (!audius) { println("LIST   ${m.addList(url)}"); store.saved.musicLists.single().let { l -> m.install(l.sources.single { it.id == "ytmusic-spotiflac" }, l) } }
            val s = m.sources.all().first { if (audius) it.id == Audius.ID else it.id != Audius.ID && it.id != RadioBrowser.ID }
            for (x in m.sources.all()) { val t = System.currentTimeMillis(); val r = withTimeoutOrNull(20_000) { runCatching { x.search("Alan Walker Spectre").tracks.size } }; println("ASKED  ${x.name} $r in ${System.currentTimeMillis() - t} ms") }
            val found = s.search(q).tracks; println("FOUND  ${s.name}: ${found.take(6).map { "${it.title} – ${it.artist}" }}")
            fun queue() = m.player.queue.let { x -> x.songs.drop(x.at).take(8).map { "${it.title} – ${it.artist}" } + "(${x.songs.size})" }
            m.playFound(found.first(), found); val at = System.currentTimeMillis()
            suspend fun until(what: String, ms: Long = 90_000, f: () -> Boolean) { val t = System.currentTimeMillis(); while (!f() && System.currentTimeMillis() - t < ms) delay(100); println("$what ${f()} at ${System.currentTimeMillis() - at} ms, said ${store.notice}"); assertTrue(f(), what) }
            until("PLAYS ") { out.opened.size == 1 }; until("FOLLOW") { m.player.queue.songs.size > 1 }; println("QUEUE  ${queue()}")
            repeat(3) { n ->
                until("READY ") { out.readied != null }; val was = m.player.now; println("SOUND  ${m.player.queue.songs.getOrNull(m.player.queue.at + 1)?.let { "${it.source}: ${it.title}" }} from ${out.readied?.substringAfter("://")?.substringBefore("/")}")
                out.readied = null; out.events!!.followed(); until("ON    ") { m.player.now != was }; println("NOW    ${m.player.now?.title} – ${m.player.now?.artist}; radio from ${m.player.queue.radio?.title}; left ${m.player.queue.songs.size - m.player.queue.at - 1}")
            }
            m.tones.flow { it.copy(similar = false) }; println("OFF    ${queue()}"); m.player.stop()
        }
        scope.cancel()
    }
    /** With no music source added: what follows a song plays all the same, from YouTube. NOTHING="Mayday - 突然好想你". */
    @Test fun withNothingAdded() = runBlocking<Unit> {
        val (by, title) = System.getenv("NOTHING")?.ifEmpty { null }?.split(" - ") ?: return@runBlocking; val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val dir = java.nio.file.Files.createTempDirectory("sl-nothing").toFile(); val store = Store(DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope), scope); store.start().join()
        println("HAS    ${store.music.sources.all().map { it.name }}, extensions ${store.sources.map { it.name }}")
        var played = 0; val some = store.music.radio.like(Song("1", title, "x", by)).take(6)
        for (x in some) {
            val t = System.currentTimeMillis(); val st = runCatching { store.music.sources.of(x.source)!!.stream(x) }; val ms = System.currentTimeMillis() - t
            val got = st.mapCatching { s -> val c = java.net.URI(s.url).toURL().openConnection() as java.net.HttpURLConnection; s.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }; c.setRequestProperty("Range", "bytes=0-199999"); c.connectTimeout = 15_000; c.readTimeout = 15_000; "${c.responseCode} ${c.contentType} ${c.inputStream.readBytes().size}" }
            println("VIDEO  ${x.title} – ${x.artist}: ${st.getOrNull()?.url?.take(60)} in $ms ms, $got"); if (got.isSuccess) played++
        }
        scope.cancel(); println("PLAYED $played of ${some.size}"); assertTrue(some.isNotEmpty() && played >= some.size - 1)
    }
}
