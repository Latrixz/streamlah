package com.streamlah

/**
 * A look as a short code to give a friend, as K7QF-2A9M (longer where it holds the person's own theme or the newer letters): the theme, its colour, light by day, the cards (their titles, Keep
 * watching's pictures, poster size, tags, Live TV's circles), glass and what it is made of, the pages' light, the banner, how close together, the letters, poster corners, and what makes it easier to see.
 * All in the code itself, so nothing is sent anywhere: its first letter says which way it was written, its last checks the rest.
 */
object LookCode {
    private const val LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val VERSION = 1
    /** A longer code: the same first 30 bits, then the letters past the first four and the person's own theme. */
    private const val LONGER = 2
    /** Soft first: a code from before corners were in it reads as Soft. */
    private val CORNERS = listOf(Corners.Soft, Corners.Square, Corners.Round)
    /** Mixed into the bits, so codes look unlike one another and a plain look isn't mostly zeros. */
    private const val MIX = 0x2B5E3C97L and ((1L shl 30) - 1)

    /** What a look is: only these of [Prefs]. */
    fun of(p: Prefs): Prefs = Prefs().copy(room = p.room, accent = p.accent, timed = p.timed, names = p.names, watchCards = p.watchCards, posterSize = p.posterSize, posters = PosterLook(tags = p.tags, lights = shared(p.lights)),
        banner = p.banner, bannerSize = p.bannerSize, compact = p.compact, liveRound = p.liveRound, contrast = p.contrast, thickRing = p.thickRing, solid = p.solid, glassy = p.glassy, letters = p.letters, corners = p.corners,
        theme = p.theme?.takeIf { p.room == Room.Custom })

    /** The pages' light and the glass are a look's; what lies in a video's black bars, and whether the player is glass too, is the player's. Dials of one's own only where they are on. */
    private fun shared(l: Lights) = Lights(pages = l.pages.copy(own = l.pages.own.takeIf { l.pages.look == LightLook.Own }), glass = l.glass.copy(own = l.glass.own.takeIf { l.glass.look == GlassLook.Own }, player = true))
    /** Another look taken: the dials the person had of their own stay for My own. */
    private fun PageLight.keeping(was: PageLight) = if (look == LightLook.Own) this else copy(own = was.own)
    private fun GlassStyle.keeping(was: GlassStyle) = copy(own = if (look == GlassLook.Own) own else was.own, player = was.player)

    /** A friend's [look] used here: its poster size is this kind of device's ([PosterLook.sizes]), as the one shown. */
    fun tried(to: Prefs, look: Prefs, platform: Platform) = apply(to, look).withPosterSize(platform, look.posterSize)

    /** [to] with [look]'s look, the rest as it was. */
    fun apply(to: Prefs, look: Prefs) = to.copy(room = look.room, accent = look.accent, timed = look.timed, names = look.names, watchCards = look.watchCards, posterSize = look.posterSize, posters = to.posters.copy(tags = look.tags, lights = to.lights.copy(pages = look.lights.pages.keeping(to.lights.pages), glass = look.lights.glass.keeping(to.lights.glass))),
        banner = look.banner, bannerSize = look.bannerSize, compact = look.compact, liveRound = look.liveRound, contrast = look.contrast, thickRing = look.thickRing, solid = look.solid, glassy = look.glassy, letters = look.letters, corners = look.corners,
        // One of Your themes comes back as it is kept there, its name and all.
        theme = look.theme?.takeIf { look.room == Room.Custom }?.let { t -> to.themes.firstOrNull { it.sameAs(t) } ?: t } ?: to.theme)

    fun write(p: Prefs): String {
        val own = p.theme?.takeIf { p.room == Room.Custom }
        var n = 0L; var at = 0
        fun put(v: Int, bits: Int) { n = n or (v.toLong() and ((1L shl bits) - 1) shl at); at += bits }
        fun flag(b: Boolean) = put(if (b) 1 else 0, 1)
        put((if (p.room == Room.Custom && own == null) Room.Ink else p.room).ordinal, 5); put(p.accent.ordinal, 4); put(p.names.ordinal, 2); put(p.watchCards?.let { it.ordinal + 1 } ?: 0, 2)
        put(codedSizes.indices.minBy { kotlin.math.abs(codedSizes[it] - p.posterSize) }, 3)
        flag(p.timed); flag(p.tags); flag(p.banner); flag(p.bannerSize == BannerSize.Low); flag(p.compact); flag(p.liveRound); flag(p.contrast); flag(p.thickRing); flag(p.solid); put(p.letters.ordinal and 3, 2); put(CORNERS.indexOf(p.corners), 2); flag(p.glassy)
        n = n xor MIX
        val longer = own != null || p.letters.ordinal > 3 || shared(p.lights) != Lights()
        // 1 + 6 letters + 1: the version, 30 bits, a check. A longer one has more letters before its check.
        val body = LETTERS[if (longer) LONGER else VERSION] + (0 until 6).joinToString("") { i -> LETTERS[((n shr (i * 5)) and 31).toInt()].toString() } + (if (longer) more(p, own) else "")
        val code = body + LETTERS[check(body)]
        return code.chunked(4).joinToString("-")
    }

    /** The longer code's own letters: the letters' high bit, then the theme where there is one (its colours, and which of the rest are set by hand). */
    private fun more(p: Prefs, own: OwnTheme?): String {
        val bits = ArrayList<Boolean>()
        fun put(v: Long, n: Int) { for (i in 0 until n) bits.add((v shr i) and 1L == 1L) }
        put((p.letters.ordinal shr 2).toLong(), 1); put(if (own != null) 1 else 0, 1)
        if (own != null) {
            put(own.base, 24); put(own.accent, 24)
            val rest = listOf(own.raised, own.line, own.text, own.mute, own.glowA, own.glowB)
            for (c in rest) put(if (c != null) 1 else 0, 1)
            for (c in rest) if (c != null) put(c, 24)
        }
        // The light and the glass, each where it isn't as it is at first. A Streamlah from before them reads no further than the theme.
        val l = shared(p.lights); val lit = l.pages != PageLight(); val glass = l.glass != GlassStyle()
        fun hue(t: Int) { put(when { t >= 0 -> 1L; t == ACCENT_TINT -> 2L; else -> 0L }, 2); if (t >= 0) put(t.toLong(), 24) }
        if (lit || glass) {
            put(if (lit) 1 else 0, 1)
            if (lit) { put(l.pages.look.ordinal.toLong(), 3); if (l.pages.look == LightLook.Own) l.pages.dials.let { d -> for (v in listOf(d.bright, d.reach, d.soft, d.move, d.rich)) put(v.toLong(), 8); hue(d.tint) } }
            put(if (glass) 1 else 0, 1)
            if (glass) { put(l.glass.look.ordinal.toLong(), 2); put(if (l.glass.moves) 1 else 0, 1); if (l.glass.look == GlassLook.Own) l.glass.dials.let { d -> for (v in listOf(d.blur, d.bend, d.rim, d.clear, d.rich)) put(v.toLong(), 8); hue(d.tint) } }
        }
        while (bits.size % 5 != 0) bits.add(false)
        return bits.chunked(5).mapIndexed { i, g -> LETTERS[g.foldIndexed(0) { k, a, b -> if (b) a or (1 shl k) else a } xor stir(i)] }.joinToString("")
    }
    private fun stir(i: Int) = ((i * 29 + 11) * 0x9E37 shr 4) and 31

    /** The look in [code], or null where it isn't one (a letter wrong, or written by a newer StreamLah). */
    fun read(code: String): Prefs? {
        // As it is typed: small letters, spaces, O for 0 and I or L for 1.
        val c = code.uppercase().filter { it.isLetterOrDigit() }.map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }.joinToString("")
        if (c.length < 8 || c.any { it !in LETTERS }) return null
        val version = LETTERS.indexOf(c[0])
        if (LETTERS.indexOf(c.last()) != check(c.dropLast(1)) || version !in listOf(VERSION, LONGER) || (version == VERSION) != (c.length == 8) || version == LONGER && c.length < 9) return null
        var n = 0L
        for (i in 0 until 6) n = n or (LETTERS.indexOf(c[1 + i]).toLong() shl (i * 5))
        n = n xor MIX
        var at = 0
        fun take(bits: Int): Int { val v = ((n shr at) and ((1L shl bits) - 1)).toInt(); at += bits; return v }
        fun flag() = take(1) == 1
        val room = Room.entries.getOrNull(take(5)) ?: return null
        val accent = Accent.entries.getOrNull(take(4)) ?: return null
        val names = Names.entries.getOrNull(take(2)) ?: return null
        val cards = take(2).let { if (it == 0) null else WatchCards.entries.getOrNull(it - 1) ?: return null }
        val size = codedSizes.getOrNull(take(3)) ?: return null
        val look = Prefs().copy(room = room, accent = accent, names = names, watchCards = cards, posterSize = size, timed = flag(), posters = PosterLook(tags = flag()), banner = flag(),
            bannerSize = if (flag()) BannerSize.Low else BannerSize.Big, compact = flag(), liveRound = flag(), contrast = flag(), thickRing = flag(), solid = flag())
        val low = take(2); val corners = CORNERS.getOrNull(take(2)) ?: return null; val glassy = flag()
        if (version == VERSION) return look.copy(letters = AppLetters.entries.getOrNull(low) ?: return null, corners = corners, glassy = glassy).takeIf { room != Room.Custom }
        // The longer one's own letters.
        val extra = c.substring(7, c.length - 1)
        val bits = extra.flatMapIndexed { i, ch -> val v = LETTERS.indexOf(ch) xor stir(i); (0 until 5).map { (v shr it) and 1 == 1 } }
        var k = 0
        fun get(n: Int): Long? { if (k + n > bits.size) return null; var v = 0L; for (i in 0 until n) if (bits[k + i]) v = v or (1L shl i); k += n; return v }
        val letters = AppLetters.entries.getOrNull(low or ((get(1) ?: return null).toInt() shl 2)) ?: return null
        val own = if (get(1) == 1L) {
            val base = get(24) ?: return null; val acc = get(24) ?: return null
            val set = (0 until 6).map { get(1) ?: return null }
            val rest = set.map { if (it == 1L) get(24) ?: return null else null }
            OwnTheme("c" + extra.take(12), "", base, acc, rest[0], rest[1], rest[2], rest[3], rest[4], rest[5])
        } else null
        if ((room == Room.Custom) != (own != null)) return null
        // Nothing more: from before the light and the glass were in it.
        fun hue(): Int? = when (get(2) ?: return null) { 1L -> get(24)?.toInt(); 2L -> ACCENT_TINT; else -> NO_TINT }
        fun five(): List<Int>? { return List(5) { (get(8) ?: return null).toInt() } }
        var lights = Lights()
        if (get(1) == 1L) {
            val kind = LightLook.entries.getOrNull((get(3) ?: return null).toInt()) ?: return null
            lights = lights.copy(pages = PageLight(kind, if (kind == LightLook.Own) five()?.let { (a, b, c, d, e) -> LightDials(a, b, c, d, e, hue() ?: return null).kept() } ?: return null else null))
        }
        if (get(1) == 1L) {
            val kind = GlassLook.entries.getOrNull((get(2) ?: return null).toInt()) ?: return null; val moves = get(1) == 1L
            lights = lights.copy(glass = GlassStyle(kind, if (kind == GlassLook.Own) five()?.let { (a, b, c, d, e) -> GlassDials(a, b, c, d, e, hue() ?: return null).kept() } ?: return null else null, moves))
        }
        return look.copy(letters = letters, corners = corners, glassy = glassy, theme = own, posters = look.posters.copy(lights = lights))
    }

    private fun check(s: String): Int = s.foldIndexed(7) { i, a, ch -> (a * 31 + LETTERS.indexOf(ch) * (i + 3)) % 32 }

    /** What it is, in a few words: "Pure black · Pink · Posters 115%". */
    fun said(p: Prefs): String = listOfNotNull(if (p.timed) tr("Light by day, dark at night") else p.theme?.takeIf { p.room == Room.Custom }?.label ?: p.room.label, if (p.room == Room.Custom) null else p.accent.label,
        if (p.glassy && p.room != Room.Glass) tr("Liquid glass") else null, p.lights.pages.look.takeIf { it != LightLook.Soft }?.let { tr("Ambient light: {1}", it.label) }, if (p.letters != AppLetters.Own) p.letters.label else null, tr("Posters {1}%", p.posterSize),
        if (p.compact) tr("Compact") else null, if (p.contrast) tr("High contrast") else null).joinToString(" · ")
}
