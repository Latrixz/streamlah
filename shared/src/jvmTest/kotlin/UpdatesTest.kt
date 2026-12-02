package com.streamlah

import kotlin.test.*

class UpdatesTest {
    /** Betas in order, the final after its betas, the next version after both. */
    @Test fun order() {
        assertTrue(newerVersion("0.9.0-beta.2", "0.9.0-beta.1")); assertFalse(newerVersion("0.9.0-beta.1", "0.9.0-beta.2"))
        assertTrue(newerVersion("0.9.0-beta.10", "0.9.0-beta.9")); assertTrue(newerVersion("0.9.0", "0.9.0-beta.3")); assertFalse(newerVersion("0.9.0-beta.3", "0.9.0"))
        assertTrue(newerVersion("v0.9.1-beta.1", "0.9.0")); assertTrue(newerVersion("1.0.0", "0.9.9")); assertFalse(newerVersion("0.9.0", "0.9.0")); assertFalse(newerVersion("0.9.0-beta.1", "0.9.0-beta.1"))
    }
}
