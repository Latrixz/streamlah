package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.delay

/**
 * One of YouTube's players, for the trailers of the feed that are its (an anime's: TrailerFeed.kt): the same player told the next
 * video, which begins in under a second, where its page loaded anew takes several. Driven by what its own page answers to.
 */
@Stable class TubeTurn(private val store: Store, private val onLink: (String) -> Unit) {
    enum class End { Ended, Failed }
    var player by mutableStateOf<TubePlayer?>(null); private set
    /** The video it has, once that one is there: until then the trailer's picture is. */
    var shown by mutableStateOf<String?>(null); private set
    private var muted = false; private var gone = false; private var out = false; private var state = NONE; private var wasGoing = false

    /** Plays [video], until it is over or won't be played. */
    suspend fun play(video: String, mute: Boolean): End {
        muted = mute; shown = null; state = NONE
        val p = player?.takeIf { !it.gone }?.also { it.ask("(function(p){if(p&&p.loadVideoById)p.loadVideoById('$video')})($PLAYER)") } ?: run {
            player?.close(); player = null
            PrivatePages.on = store.space != null
            val made = store.platform.tubePlayer(tubeAddress(video), TUBE_HEADERS) ?: return End.Failed
            if (gone) { made.close(); return End.Failed }
            made.onLink = { onLink(it?.takeIf { u -> u.startsWith("https://") } ?: "https://www.youtube.com/watch?v=${shown ?: video}") }
            player = made; made
        }
        var idle = 0; var begun = false; var quiet = false
        while (true) {
            delay(TICK)
            if (p.gone) return End.Failed
            if (out) continue
            val said = p.ask(SAYS)?.split('|'); val its = said?.getOrNull(0) == video
            if (its && said?.getOrNull(2) == "1") return End.Failed
            state = said?.getOrNull(1)?.toIntOrNull()?.takeIf { its } ?: NONE
            // An advertisement before it: YouTube's, so waited out.
            val ad = its && said?.getOrNull(3) == "1"
            if (its && !quiet) { quiet = true; mute(muted) }
            if (its && (ad || state == GOING || state == PAUSED || state == WAITS)) { shown = video; if (state == GOING) begun = true; idle = 0; continue }
            if (its && state == OVER && begun) return End.Ended
            // Told the next one, it sometimes only has it there: a push begins it.
            if (++idle % 4 == 0 && its) run("p.playVideo()")
            if (idle * TICK > 15_000) return End.Failed
        }
    }
    private suspend fun run(what: String) { player?.ask("(function(p){if(p&&p.playVideo){$what}})($PLAYER)") }
    suspend fun mute(on: Boolean) { muted = on; run(if (on) "p.mute()" else "p.unMute()") }
    suspend fun toggle() = run(if (state == GOING) "p.pauseVideo()" else "p.playVideo()")
    /** Another trailer, not its, is shown. */
    suspend fun stop() { shown = null; state = NONE; if (player != null) run("p.pauseVideo()") }
    /** The app is out of sight, or back: it goes on as it was left. */
    suspend fun away(on: Boolean) { if (on == out) return; if (on) wasGoing = state == GOING; out = on; run(if (on) "p.pauseVideo()" else if (wasGoing) "p.playVideo()" else "") }
    fun close() { gone = true; player?.close(); player = null; shown = null }

    private companion object {
        const val TICK = 250L
        const val NONE = -1; const val OVER = 0; const val GOING = 1; const val PAUSED = 2; const val WAITS = 3
        const val PLAYER = "document.getElementById('movie_player')"
        /** The video it has, its state (YouTube's numbers), whether it says it can't, whether it shows an advertisement. */
        const val SAYS = "(function(p){if(!p||!p.getPlayerState)return '';var e=document.querySelector('.ytp-error');return [(p.getVideoData()||{}).video_id,p.getPlayerState(),e?1:0,p.getAdState&&p.getAdState()==1?1:0].join('|')})($PLAYER)"
    }
}
