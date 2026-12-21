package com.streamlah

import java.io.File

/**
 * Players of a computer's own a video can be played in instead (issue 31): VLC, PotPlayer, mpv and IINA, where they are installed.
 * Each by an id of its own ([id]), the one Settings › Player › Play videos in keeps on this device.
 */
internal class OtherPlayer(val id: String, val name: String, val program: File)

internal object OtherPlayers {
    private val os = System.getProperty("os.name")
    private val mac = os.startsWith("Mac"); private val windows = os.startsWith("Win")

    /** On the system's PATH (mpv, as Homebrew, Scoop and Linux put it). */
    private fun onPath(name: String): File? = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }
        .flatMap { d -> if (windows) listOf(File(d, "$name.exe"), File(d, "$name.com")) else listOf(File(d, name)) }.firstOrNull { it.isFile && it.canExecute() }

    private fun first(vararg f: File?) = f.firstOrNull { it != null && it.isFile }

    /** Those installed here, in this order. */
    fun found(): List<OtherPlayer> {
        val home = System.getProperty("user.home")
        val apps = listOf("/Applications", "$home/Applications")
        val programs = listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"), System.getenv("ProgramW6432")).distinct()
        fun app(name: String, inside: String) = first(*apps.map { File("$it/$name.app/Contents/MacOS/$inside") }.toTypedArray())
        fun win(vararg path: String) = first(*programs.flatMap { p -> path.map { File(p, it) } }.toTypedArray())
        val vlc = when { mac -> app("VLC", "VLC"); windows -> win("VideoLAN\\VLC\\vlc.exe"); else -> onPath("vlc") }
        val pot = if (windows) win("DAUM\\PotPlayer\\PotPlayerMini64.exe", "DAUM\\PotPlayer\\PotPlayerMini.exe", "PotPlayer\\PotPlayerMini64.exe") else null
        val mpv = when {
            mac -> app("mpv", "mpv") ?: first(File("/opt/homebrew/bin/mpv"), File("/usr/local/bin/mpv")) ?: onPath("mpv")
            windows -> onPath("mpv") ?: first(File("$home\\scoop\\shims\\mpv.exe")) ?: win("mpv\\mpv.exe")
            else -> onPath("mpv")
        }
        val iina = if (mac) app("IINA", "iina-cli") else null
        return listOfNotNull(vlc?.let { OtherPlayer("vlc", "VLC", it) }, pot?.let { OtherPlayer("potplayer", "PotPlayer", it) },
            iina?.let { OtherPlayer("iina", "IINA", it) }, mpv?.let { OtherPlayer("mpv", "mpv", it) })
    }

    /**
     * What [p] is started with to play [url] from [atMs], named [title], with [subtitles] (addresses or files). [headers] go to mpv and IINA
     * as they are; VLC and PotPlayer take only a referer and an agent, so a stream that needs more is handed to them through the
     * engine's relay ([url] already that).
     */
    fun command(p: OtherPlayer, url: String, title: String, atMs: Long, subtitles: List<String>, headers: Map<String, String>): List<String> {
        val secs = atMs / 1000
        val agent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value
        val rest = headers.filterKeys { !it.equals("User-Agent", true) && !it.equals("Referer", true) }
        return when (p.id) {
            "vlc" -> listOfNotNull(p.program.path, url, "--meta-title=$title", if (secs > 0) "--start-time=$secs" else null,
                agent?.let { ":http-user-agent=$it" }, referer?.let { ":http-referrer=$it" }) + subtitles.take(1).map { "--sub-file=$it" } + subtitles.drop(1).map { "--input-slave=$it" }
            "potplayer" -> listOfNotNull(p.program.path, url, if (secs > 0) "/seek=$secs" else null, agent?.let { "/user_agent=$it" }, referer?.let { "/referer=$it" },
                subtitles.firstOrNull()?.let { "/sub=$it" }, "/title=$title")
            // mpv and IINA (mpv inside, its options given with --mpv-).
            else -> {
                val o = if (p.id == "iina") "--mpv-" else "--"
                listOfNotNull(p.program.path, if (p.id == "iina") "--no-stdin" else null, url, "${o}force-media-title=$title", if (secs > 0) "${o}start=$secs" else null,
                    agent?.let { "${o}user-agent=$it" }, referer?.let { "${o}referrer=$it" }) +
                    rest.map { (k, v) -> "${o}http-header-fields-append=$k: $v" } + subtitles.map { "${o}sub-file=$it" }
            }
        }
    }
}
