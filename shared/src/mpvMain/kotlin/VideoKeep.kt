package com.streamlah

import kotlinx.coroutines.flow.Flow

/** The video cache as mpv is given it: an address on this device it reads a video by, what is kept answered from the disk and the rest from its server. */
interface VideoKeep {
    val rules: VideoCache
    /**
     * It asks a server with the app's own client, as the app's relay does (Android): what is to be kept is asked for by its own address
     * then, not the relay's, which is another at each start of the app.
     */
    val asApp: Boolean get() = false
    /**
     * [url], [owner]'s, by an address of this device. [list]: it is an HLS list, whose pieces then come this way too. [called]: what it is
     * known by in the cache, where [url] is another way to it (where it leads in the end, the engine's relay). [looked]: for the
     * timeline's pictures, which take a little from all along a video: what is kept is used, and nothing more is kept. [dash]: it is a
     * DASH list, its pieces then this way too. Null where that can't be.
     */
    fun through(url: String, owner: String, list: Boolean, called: String = url, looked: Boolean = false, dash: Boolean = false): String?
    /** Whose file turned out to be another than the one kept: what was kept of it is gone, and it is to be opened anew. */
    val others: Flow<String>
    /** Whose kept list had addresses that are refused now, and none to be had for them: it is gone, and the video is to be opened anew. */
    val stale: Flow<String>
    /** The HLS list at [url], [owner]'s, and where it was had: from the disk where it is kept, else from its server, once, and kept where it is a recording's ([KeptLists]). */
    suspend fun list(url: String, owner: String, headers: Map<String, String>, called: String = url, most: Int = 16_000_000): Pair<String, ByteArray>?
    /** How often [owner]'s lists were asked for and had from the disk, for the log. */
    fun told(owner: String): String?
    /** The sound [owner]'s was last heard in, where it has the sounds [of] says ([KeptLists.sound]). */
    fun sound(owner: String, of: String): String? = null
    fun sound(owner: String, of: String, id: String) {}
    /** [owner]'s kept lists go: what is asked for next comes from the server. */
    fun forget(owner: String)
}
