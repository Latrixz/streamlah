package com.streamlah

import kotlin.test.*

/** A kept path found where the app's folder is now ([hereNow]), on a phone and inside LiveContainer. */
class HereNowTest {
    private val tail = "/Library/Application Support/StreamLah/downloads/Title/S01E01.mp4"
    private val plainHome = "/var/mobile/Containers/Data/Application/CCCCCCCC-1111-2222-3333-444444444444"
    // LiveContainer gives the app a home inside its own folder, a level deeper.
    private val lcHome = "/var/mobile/Containers/Data/Application/AAAAAAAA-1111-2222-3333-444444444444/Documents/Data/Application/BBBBBBBB-5555-6666-7777-888888888888"

    /** A path of this very home stays as it is, looked at any number of times: the downloaded file is found at play time. */
    @Test fun unchangedWhereItIs() {
        assertEquals(plainHome + tail, hereNow(plainHome + tail, plainHome))
        assertEquals(lcHome + tail, hereNow(lcHome + tail, lcHome))
        assertEquals(lcHome + tail, hereNow(hereNow(lcHome + tail, lcHome), lcHome))
    }
    /** The app's folder moved (an update): the old path is found at the new home, plain or LiveContainer's. */
    @Test fun movedHome() {
        assertEquals(plainHome + tail, hereNow("/var/mobile/Containers/Data/Application/DDDDDDDD-1111-2222-3333-444444444444$tail", plainHome))
        assertEquals(lcHome + tail, hereNow("/var/mobile/Containers/Data/Application/99999999-1111-2222-3333-444444444444/Documents/Data/Application/BBBBBBBB-5555-6666-7777-888888888888$tail", lcHome))
        // A simulator's longer path too.
        assertEquals(plainHome + tail, hereNow("/Users/x/Library/Developer/CoreSimulator/Devices/E/data/Containers/Data/Application/DDDDDDDD-1111-2222-3333-444444444444$tail", plainHome))
    }
    /** What the growing bug wrote a level too deep keeps its place: those downloads play, nothing is lost. */
    @Test fun grownKept() {
        val doubled = lcHome + "/Documents/Data/Application/BBBBBBBB-5555-6666-7777-888888888888" + tail
        assertEquals(doubled, hereNow(doubled, lcHome))
    }
}
