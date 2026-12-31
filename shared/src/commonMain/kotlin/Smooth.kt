package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay

/**
 * Whether a video's pictures come too late to be shown, told each second how many were drawn and how many left out in all: [SECONDS]
 * seconds in a row, each with over a quarter of them left out. A second that isn't [steady] (paused, waiting, sought, played faster)
 * and one with hardly a picture begin the count again, so a rough start or a jump alone is never taken for it.
 */
class Struggle {
    private var drawn = -1; private var late = 0; private var bad = 0
    fun reset() { drawn = -1; bad = 0 }
    fun second(drawn: Int, late: Int, steady: Boolean): Boolean {
        val d = drawn - this.drawn; val l = late - this.late; val known = this.drawn >= 0 && d >= 0 && l >= 0
        this.drawn = drawn; this.late = late
        if (!known || !steady || d + l < 8) { bad = 0; return false }
        bad = if (l * 4 > d + l) bad + 1 else 0
        return bad >= SECONDS
    }
    companion object { const val SECONDS = 5 }
}

/** What to draw instead where this is more than the graphics chip draws in time: the small networks, the least there is, one pass without any, then none. */
fun Upscaling.lighter(): Upscaling = if (best) copy(best = false) else if (!least) copy(least = true) else if (!simple) copy(simple = true) else copy(on = false)

/** Upscalings lowered since the app opened: one the person chooses again all the same is left to them. */
private val lowered = mutableSetOf<Upscaling>()

/**
 * A video whose pictures come too late: anime upscaling is made lighter, then turned off, and kept so on this device, as it would be as
 * slow with the next episode. With nothing drawn over it, a video larger than 1080p is told to be more than the device plays, once a video ([of]).
 */
@Composable
fun KeptSmooth(player: Player, type: String?, of: Any?) {
    val store = LocalStore.current
    val upscaled = upscaledHere(type)
    LaunchedEffect(player, of, upscaled, store.prefs.upscale) {
        val seen = Struggle(); var at = -1L; var told = false
        while (player.framesDrawn() != null || !player.showing) {
            delay(1000)
            val (drawn, late) = player.framesDrawn() ?: continue
            val now = player.positionMs; val gone = now - at; at = now
            if (!seen.second(drawn, late, player.playing && player.showing && !player.buffering && player.speed <= 1f && gone in 500..1500)) continue
            seen.reset()
            val up = store.upscaling()
            if (upscaled && player.canUpscale && player.drawsEffects && player.height <= 1088) {
                if (!lowered.add(up.copy(strength = 100))) continue
                store.setPrefs { it.copy(upscale = up.lighter()) }
                // Lightest is still Lightest without its network: nothing to tell.
                if (up.least && !up.simple) continue
                store.notice = if (up.best) tr("Best upscaling is too much for this device, so it's on Fast now. Change it in Video effects.")
                    else if (!up.least) tr("Upscaling is too much for this device, so it's on Lightest now. Change it in Video effects.")
                    else tr("Upscaling is too much for this device, so it's off now. Turn it on again in Video effects.")
            } else if (player.height > 1088 && !told) { told = true; store.notice = tr("This video is too large for this device to play smoothly. Choose 1080p or less in Quality.") }
        }
    }
}

/** The player's switch of software decoding, kept on this device as Settings' is: the next episode is decoded the same way. */
fun Store.decodeInSoftware(on: Boolean, player: Player, type: String?) {
    val hides = on && player.effectsNeedChip && (!prefs.effects.none || platform.upscales && prefs.upscale.drawn && (prefs.upscaleAll || Anime4K.drawnOver(type)))
    setPrefs { it.copy(software = on) }
    if (on) notice = if (hides) tr("Video effects and upscaling aren't drawn with software decoding. Turn it off in More to see them.")
        else tr("Playing with software decoding: it uses more battery and can warm the device")
}
