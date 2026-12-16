package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Spotlight's rows stepped by a trackpad and a wheel ([Swipes]): a row a swipe, its glide after the fingers lift not another. */
class SwipesTest {
    /** Each scroll's time and size: what rows it stepped, added up. */
    private fun Swipes.run(scrolls: List<Pair<Long, Float>>) = scrolls.sumOf { (t, d) -> take(t, 0f, d) }

    /** A trackpad's swipe: a few growing scrolls, then a long glide getting smaller every 16 ms. */
    private fun swipe(at: Long, sign: Float = 1f): List<Pair<Long, Float>> {
        val push = listOf(.05f, .2f, .45f, .7f, .8f)
        val glide = generateSequence(.8f) { it * .93f }.takeWhile { it > .005f }.toList()
        return (push + glide).mapIndexed { i, d -> at + i * 16L to d * sign }
    }

    @Test fun aSwipeAndItsGlideStepOneRow() = assertEquals(1, Swipes().run(swipe(0)))

    @Test fun twoSwipesStepTwo() = assertEquals(2, Swipes().run(swipe(0) + swipe(2_000)))

    @Test fun aSwipeDuringTheGlideIsANewOne() {
        // The second one starts while the first still glides (fingers on the pad stop its glide): its scrolls grow again.
        assertEquals(2, Swipes().run(swipe(0).filter { it.first < 400 } + swipe(400)))
    }

    @Test fun upAfterDown() = assertEquals(0, Swipes().run(swipe(0) + swipe(2_000, -1f)))

    @Test fun aWheelStepsARowATurn() = assertEquals(4, Swipes().run(List(4) { it * 200L to 1f }))

    @Test fun aWheelTurnedFastStillSteps() = assertEquals(3, Swipes().run(List(3) { it * 300L to 1f }))

    @Test fun aSwipeAlongWaveringIsNoStep() {
        // Along a row, wavering up and down as fingers do, some scrolls more down than along.
        val s = Swipes(); var steps = 0
        swipe(0).forEachIndexed { i, (t, d) -> steps += s.take(t, d, if (i % 3 == 0) d * 1.3f else d * .2f) }
        assertEquals(0, steps)
    }

    @Test fun aBigUnevenSwipeStepsOneRow() {
        // Long and strong, its fingers' scrolls rising and dipping by a third, its glide wavering a tenth.
        for (seed in 1L..40L) {
            val r = java.util.Random(seed)
            val push = List(24) { i -> (.2f + i * .15f) * (1f + (r.nextFloat() - .5f) * .7f) }
            val glide = generateSequence(3.6f) { it * .95f }.takeWhile { it > .005f }.map { it * (1f + (r.nextFloat() - .5f) * .2f) }.toList()
            assertEquals(1, Swipes().run((push + glide).mapIndexed { i, d -> i * 16L to d }), "seed $seed")
        }
    }

    /**
     * The owner's own swipes on a Mac's trackpad, as StreamLah was sent them (time in ms, along, down): small and big ones down,
     * a dozen up, some begun as the one before still glided. Each starts where a step is wanted, no more.
     */
    @Test fun aMacTrackpadsRealSwipes() {
        val scrolls = javaClass.getResource("/mac-trackpad-swipes.txt")!!.readText().lines().filter { it.isNotBlank() }.map { l -> l.split(" ").let { Triple(it[0].toLong(), it[1].toFloat(), it[2].toFloat()) } }
        val s = Swipes()
        val steps = scrolls.mapNotNull { (t, x, y) -> s.take(t, x, y).takeIf { it != 0 }?.let { t to it } }
        val starts = listOf(0L to 1, 2283L to 1, 3892L to 1, 4883L to 1, 6342L to 1, 7833L to -1, 8867L to -1, 9800L to -1, 10742L to -1, 11825L to -1,
            12975L to -1, 14317L to -1, 15892L to -1, 17708L to 1, 18725L to 1, 19692L to 1, 20751L to 1, 22158L to 1, 23217L to 1, 24099L to 1, 25062L to 1,
            26980L to -1, 28304L to -1, 29896L to 1)
        assertEquals(starts.size, steps.size, "one step a swipe: $steps")
        starts.zip(steps).forEach { (want, got) -> assertTrue(got.first - want.first in 0..60 && got.second == want.second, "a step at $want: $got") }
    }

    @Test fun aSmallNudgeIsNothing() = assertEquals(0, Swipes().run(listOf(0L to .1f, 16L to .1f, 32L to .05f)))
}
