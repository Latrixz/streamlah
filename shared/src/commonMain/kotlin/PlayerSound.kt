package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * The sound by a computer's keys and the wheel. M silences this player alone ([CastAware.silence]), through its next episodes: it took
 * the app's own level to nothing before, which is kept, so that the next show opened, days later too, started without sound.
 */
internal class PlayerSound(private val store: Store, private val player: CastAware, private val level: LevelShown) {
    fun louder(by: Float) {
        if (player.silenced) {
            // Turned down it is silent still; turned up, it is heard.
            if (by <= 0f) { level.show(Swipe.Volume, 0f); return }
            player.silence(false)
        }
        level.show(Swipe.Volume, store.platform.nudgeVolume(by))
    }
    fun mute() {
        val now = store.platform.sound
        when {
            player.silenced -> { player.silence(false); level.show(Swipe.Volume, now) }
            now > 0f -> { player.silence(true); level.show(Swipe.Volume, 0f) }
            // The level itself is at nothing (the wheel took it there): all of it.
            else -> louder(1f)
        }
    }
    /** Opened with the level kept at nothing: the loudspeaker crossed out for a few seconds, or it would seem the show has no sound. */
    suspend fun tellSilent() {
        snapshotFlow { player.showing }.first { it }
        repeat(4) { if (store.platform.sound > 0f) return; level.show(Swipe.Volume, 0f); delay(800) }
    }
}

@Composable
internal fun rememberPlayerSound(store: Store, player: CastAware, level: LevelShown): PlayerSound {
    val sound = remember(player) { PlayerSound(store, player, level) }
    if (store.platform.hasWindow) LaunchedEffect(sound) { sound.tellSilent() }
    return sound
}
