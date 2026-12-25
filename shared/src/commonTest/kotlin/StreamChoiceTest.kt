package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamChoiceTest {
    private fun st(name: String, q: Int, from: String? = null, url: String = name) = Stream(name, url, q, "VIDEO", emptyMap(), false, from = from)
    private val links = listOf(st("a1", 1080, "Kwik"), st("b1", 2160, "MegaCloud"), st("a2", 720, "Kwik"), st("c1", 1080, "Server 1"), st("b2", 0, "MegaCloud"))
    private val where = mapOf("a1" to "AnimePahe", "a2" to "AnimePahe", "b1" to "HiAnime", "b2" to "HiAnime", "c1" to "Kisskh")
    private val sourceOf = { s: Stream -> where.getValue(s.url) }

    @Test fun bySourceWhereSeveral() {
        assertEquals(listOf(SourceStreams("AnimePahe", listOf(0, 2)), SourceStreams("HiAnime", listOf(1, 4)), SourceStreams("Kisskh", listOf(3))), bySource(links, sourceOf))
    }

    @Test fun byWhatGaveThemWhereOne() {
        val one = listOf(st("t1", 1080, "Torrentio"), st("m1", 720, "MediaFusion"), st("t2", 720, "Torrentio"), st("x", 480))
        assertEquals(listOf(SourceStreams("Torrentio", listOf(0, 2)), SourceStreams("MediaFusion", listOf(1)), SourceStreams("Cinemeta", listOf(3))), bySource(one) { "Cinemeta" })
    }

    @Test fun qualitiesFromEverySourceAndTheOnePlaying() {
        val q = qualities(links, listOf(1080, 720, 360))
        assertEquals(listOf(2160, 1080, 720, 360), q.map { it.step })
        assertEquals(listOf(0, 3), q[1].rows)
        assertEquals(listOf(false, true, true, true), q.map { it.own })
        assertEquals(emptyList(), q[3].rows)
    }

    @Test fun bestAtKeepsToTheSourceAndPassesFailures() {
        val q1080 = qualities(links, emptyList()).first { it.step == 1080 }
        assertEquals(3, bestAt(links, q1080, emptySet(), "Kisskh", sourceOf))
        assertEquals(0, bestAt(links, q1080, emptySet(), "HiAnime", sourceOf))
        assertEquals(3, bestAt(links, q1080, setOf(0), "AnimePahe", sourceOf))
        assertNull(bestAt(links, q1080, setOf(0, 3), null, sourceOf))
    }

    @Test fun heightOfAStep() {
        assertEquals(1088, heightAt(listOf(1080, 1088, 720), 1080))
        assertEquals(720, heightAt(listOf(1080, 720), 720)); assertNull(heightAt(listOf(1080), 720))
    }

    @Test fun aWidePictureIsNamedByItsWidth() {
        val film = 1920f / 800
        assertEquals(1080, named(800, film)); assertEquals("1080p", shownQuality(800, film)); assertEquals("720p", shownQuality(534, 1280f / 534))
        assertEquals("1080p", shownQuality(1080, 16f / 9)); assertEquals("4K", shownQuality(1600, 3840f / 1600)); assertEquals("540p", shownQuality(540, 16f / 9))
        assertEquals("1080p", shownQuality(1920, 1080f / 1920)); assertEquals("720p", shownQuality(1280, 720f / 1280))
        // 720p of a film whose 1080p is 800 high: its 534 high size, not the 800 one.
        assertEquals(534, heightAt(listOf(800, 534, 400), 720, film)); assertEquals(800, heightAt(listOf(800, 534), 1080, film))
    }

    @Test fun aVideoFarShorterThanItShouldBe() {
        // One Piece's 24 minutes: a 90 s clip isn't it, 22 minutes is.
        assertEquals(true, cutShort(90_000, 24, true)); assertEquals(false, cutShort(22 * 60_000L, 24, true)); assertEquals(true, cutShort(8 * 60_000L, 24, true))
        // Not said: an episode under 3 minutes; a film isn't judged so; a short one (5 minutes said) by its own length; nor what has no length.
        assertEquals(true, cutShort(60_000, null, true)); assertEquals(false, cutShort(51_000, null, true, shortForm = true)); assertEquals(false, cutShort(60_000, null, false)); assertEquals(false, cutShort(3 * 60_000L, 5, true)); assertEquals(false, cutShort(0, 24, true))
        // A short drama's episode, whatever its source says (3 minutes, or the whole drama's length): never, however short.
        assertEquals(false, cutShort(70_000, 3, true, shortForm = true)); assertEquals(false, cutShort(110_000, 300, true, shortForm = true))
    }

    @Test fun dubsOfAnEpisode() {
        fun e(n: Int, dub: String?) = Episode(null, 1, n, "$n$dub", null, null, dub)
        val all = listOf(e(1, "Subbed"), e(2, "Subbed"), e(1, "Dubbed"))
        assertEquals(listOf("Subbed", "Dubbed"), dubsOf(all[0], all).map { it.dub })
        assertEquals(emptyList(), dubsOf(all[1], all))
        assertEquals(tr("Dub"), dubLabel("Dubbed")); assertEquals(tr("Sub"), dubLabel("sub"))
    }
    /** The player says the video's own length where the source's is far too short, else the source's. */
    @Test fun lengthInThePlayer() {
        assertEquals(202, lengthSaid(3, 12_146_000)); assertEquals(195, lengthSaid(195, 12_146_000)); assertEquals(195, lengthSaid(195, 10_000))
        assertEquals(3, lengthSaid(3, 0)); assertEquals(null, lengthSaid(null, 12_146_000)); assertEquals(null, lengthSaid(0, 12_146_000))
    }
}
