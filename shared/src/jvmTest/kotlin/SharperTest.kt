package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

class SharperTest {
    @Test fun askedBigEnoughForTheScreen() {
        assertEquals("https://image.tmdb.org/t/p/original/a.jpg", sharper("https://image.tmdb.org/t/p/w500/a.jpg", 2560))
        assertEquals("https://image.tmdb.org/t/p/w1280/a.jpg", sharper("https://image.tmdb.org/t/p/w500/a.jpg", 1080))
        assertEquals(null, sharper("https://image.tmdb.org/t/p/original/a.jpg", 2560))
        assertEquals("https://episodes.metahub.space/tt9813792/1/1/original.jpg", sharper("https://episodes.metahub.space/tt9813792/1/1/w780.jpg", 2560))
        assertEquals(null, sharper("https://images.metahub.space/background/medium/tt1/img", 2560))
        assertEquals(null, sharper("https://kaa.lt/image/thumbnail/x/ep-1-hq.webp", 2560))
    }
}
