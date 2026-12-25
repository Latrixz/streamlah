package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

/** What a source's title is looked up by for its logo: the show's name, without what Kisskh and the like add to it. */
class ShowNamesTest {
    @Test fun uncutWrittenOut() {
        assertEquals("My Stubborn", untagged("My Stubborn: Uncut"))
        assertEquals("Mr. Fanboy", untagged("Mr. Fanboy Uncut Version"))
        assertEquals("Your Sky", untagged("Your Sky: Uncut"))
        assertEquals("Payback", untagged("Payback (UNCUT)"))
        assertEquals("Knot", untagged("Knot (Uncut Version)"))
        // A name with the word inside it stays.
        assertEquals("Uncut Gems", untagged("Uncut Gems"))
    }
    @Test fun firstSeason() {
        assertEquals("All of Us Are Dead", firstSeasonless("All of Us Are Dead Season 1"))
        assertEquals("Only Friends", firstSeasonless("Only Friends Season 1"))
        assertEquals("School Trip: Joined a Group I'm Not Close To", firstSeasonless("School Trip: Joined a Group I'm Not Close To Season 1"))
        // Another season, or none: as it was.
        assertEquals("Taxi Driver Season 3", firstSeasonless("Taxi Driver Season 3"))
        assertEquals("Queen of Tears", firstSeasonless("Queen of Tears"))
    }
    @Test fun showNames() {
        assertEquals(listOf("Crash"), showNames("Crash Season 2: Fury Road"))
        assertEquals(listOf("A Shop for Killers"), showNames("A Shop for Killers Season 2"))
        assertEquals(listOf("Pit Babe The Series"), showNames("Pit Babe The Series - Season 2: Uncut"))
        assertEquals(listOf("Fourever You"), showNames("Fourever You Part 2 (Uncut Ver.)"))
        assertEquals(listOf("When Destiny Brings the Demon - Long For Fish", "When Destiny Brings the Demon", "Long For Fish"), showNames("When Destiny Brings the Demon - Long For Fish"))
        assertEquals(listOf("True Beauty"), showNames("True Beauty"))
    }
}
