package com.streamlah

import kotlin.test.*

/** Pictures asked of sites as they can give them. */
class PicturesTest {
    /** DramaBox's posters (DramaExpress's) came with "@w=3840", which its server fails to make: 1080 wide is asked. Others as they are. */
    @Test fun smaller() {
        val box = "https://thwztchapter.dramaboxdb.com/data/cppartner/4x2/42x0/420x0/42000029956/42000029956.jpg"
        assertEquals("$box@w=1080", smallerPicture("$box@w=3840"))
        assertEquals("$box@w=1080&h=2000", smallerPicture("$box@w=3840&h=2000"))
        assertNull(smallerPicture("$box@w=600")); assertNull(smallerPicture("$box@w=1080")); assertNull(smallerPicture(box))
        assertNull(smallerPicture("https://image.tmdb.org/t/p/w342/a.jpg")); assertNull(smallerPicture("https://x.com/a@w=38400px.jpg"))
    }
}
