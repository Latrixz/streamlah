package com.streamlah

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.test.*

class TrackerKeptTest {
    /** A profile's tracker sign-ins are kept as they are written in Trackers (a map by Tracker, its type given, not a class of its own):
     *  on an iPhone (Kotlin/Native) an enum not marked @Serializable has no serializer there, and signing in crashed the app. */
    @Test fun signInsKept() {
        val json = Json { ignoreUnknownKeys = true }
        val logins = mapOf(Tracker.Trakt to Login("t", "r", 5L), Tracker.Tmdb to Login("s", user = "42"))
        val text = json.encodeToString(logins)
        assertTrue("\"Trakt\"" in text, text)
        assertEquals(logins, json.decodeFromString<Map<Tracker, Login>>(text))
    }
}
