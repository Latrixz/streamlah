package com.streamlah

import kotlinx.serialization.json.Json
import kotlin.test.*

/** Sounds and player's looks of the person's own: on a link and off it, to their other devices, and in a backup. */
class MusicTonesTest {
    private val sound = SongSound("s1", "Kopi & 夜", List(10) { (it * 3 - 12).coerceIn(-SongSound.MOST, SongSound.MOST) }, SoundEffect.OldTape.name, 65)
    private val look = OwnLook("l1", "மழை", PlayerLook.Record.name, LookCover.Round.name, 0x7B5CD6, LookLetters.Typed.name, LookWords.Few.name)

    /** Everything set comes over the link, and nothing that isn't a choice; every effect, look, cover, letters and words has its place in it. */
    @Test fun byLink() {
        val s = ToneCode.sound(ToneCode.of(sound))!!; assertEquals(sound.copy(id = ""), s); val l = ToneCode.look(ToneCode.of(look))!!; assertEquals(look.copy(id = "").tidy(), l)
        // Sent ones must go on being read: these two are in bot/tone.test.mjs as well.
        assertEquals("1y0369cfiloo41t.S29waSAmIOWknA", ToneCode.of(sound)); assertEquals("1y12217b5cd6.4K6u4K604K-I", ToneCode.of(look)); assertEquals("1b0369cfiloo41tg.S29waSAmIOWknA", ToneCode.of(sound.copy(pitch = 4)))
        for (v in SongSound.SPEEDS step 5) for (p in listOf(-12, 0, 5)) assertEquals(sound.copy(id = "", speed = v, pitch = p), ToneCode.sound(ToneCode.of(sound.copy(speed = v, pitch = p))))
        assertEquals("1n0369cfiloo41tcf.S29waSAmIOWknA", ToneCode.of(sound.copy(speed = 125))); assertEquals(200, sound.copy(speed = 999).tidy().speed); assertEquals(105, SongSound.paced(104)); assertFalse(SongSound(speed = 90).plain); assertTrue(soundSaid(SongSound(speed = 125)).contains("1.25x"))
        for (p in -12..12) assertEquals(p, ToneCode.sound(ToneCode.of(sound.copy(pitch = p)))!!.pitch)
        for (e in SoundEffect.entries) assertEquals(e, ToneCode.sound(ToneCode.of(sound.copy(effect = e.name)))!!.kind); assertNull(ToneCode.sound(ToneCode.of(sound.copy(effect = null)))!!.effect)
        for (p in PlayerLook.entries) for (c in LookCover.entries + null) for (w in LookWords.entries) for (f in LookLetters.entries) { val x = OwnLook("", "x", p.name, c?.name, null, f.name, w.name).tidy(); assertEquals(x.style, ToneCode.look(ToneCode.of(x))!!.style, "$x") }
        for (link in listOf(ToneCode.link(sound), "streamlah://sound?code=" + ToneCode.of(sound), ToneCode.link(sound) + "?fbclid=x")) assertEquals(Link(Gives.Sound, ToneCode.of(sound)), parseLink(link), link)
        assertEquals(Link(Gives.Look, ToneCode.of(look)), parseLink(ToneCode.link(look)))
    }
    /** One cut short, changed on its way, or of another kind opens nothing. */
    @Test fun brokenLinks() {
        val c = ToneCode.of(sound); for (x in listOf("", "1", c.dropLast(1), c.dropLast(3), c.replaceFirstChar { '9' }, c.take(4) + (if (c[4] == 'a') 'b' else 'a') + c.drop(5), "../../x", "x".repeat(500), ToneCode.of(look))) assertNull(ToneCode.sound(x), x)
        assertNull(ToneCode.look(c)); assertNull(parseLink("$ASSISTANT/sound/")); assertNull(parseLink("streamlah://look?code=zzz"))
    }
    /** What came by another hand is held to what can be: no louder, no name without end. */
    /** Several effects, a curve of one's own and a side go in a link too, whole; one that isn't whole is none. */
    @Test fun moreInALink() {
        val s = SongSound("", "Free", List(10) { it - 5 }, SoundEffect.Slowed.name, 40, 2, 110, listOf(SoundPart("BigHall", 35), SoundPart("LateNight", 0)), true, listOf(SoundPoint(20, -12, 2), SoundPoint(480, 5, 7), SoundPoint(20_000, 12, 40)), -35)
        assertEquals(s, ToneCode.sound(ToneCode.of(s))); assertEquals(Link(Gives.Sound, ToneCode.of(s)), parseLink(ToneCode.link(s)))
        assertEquals("18789abcdefg014ec-e50ze200s1tcp00k002p0dch07pffko14.RnJlZQ", ToneCode.of(s), "The bot's test has the same")
        for (x in listOf(s.copy(also = emptyList(), free = false, points = emptyList()), s.copy(free = false, points = emptyList()), SongSound(name = "x", side = 100), SongSound(name = "y", free = true, points = List(8) { SoundPoint(100 * (it + 1), it) }))) assertEquals(x, ToneCode.sound(ToneCode.of(x)))
        assertTrue(soundSaid(s).lines().size == 7, soundSaid(s))
    }
    /** Two that can't both be heard make room for each other; the rest are heard together. */
    @Test fun together() {
        var s = SongSound(); fun press(e: SoundEffect) { s = s.toggled(e) }; fun on() = s.effects.mapNotNull { it.kind }.toSet()
        press(SoundEffect.Slowed); press(SoundEffect.BigHall); press(SoundEffect.LateNight); assertEquals(setOf(SoundEffect.Slowed, SoundEffect.BigHall, SoundEffect.LateNight), on()); s = s.strong(SoundEffect.BigHall, 20); assertEquals(20, s.strong(SoundEffect.BigHall)); assertEquals(60, s.strong(SoundEffect.Slowed))
        press(SoundEffect.SpedUp); assertEquals(setOf(SoundEffect.SpedUp, SoundEffect.BigHall, SoundEffect.LateNight), on()); press(SoundEffect.Dreamy); assertEquals(setOf(SoundEffect.Dreamy, SoundEffect.LateNight), on())
        press(SoundEffect.Wide); press(SoundEffect.RoundHead); assertTrue(SoundEffect.Wide in on()); press(SoundEffect.BothEars); assertEquals(setOf(SoundEffect.Dreamy, SoundEffect.LateNight, SoundEffect.BothEars), on()); press(SoundEffect.BothEars); press(SoundEffect.LateNight); press(SoundEffect.Dreamy); assertTrue(s.plain)
        assertEquals(SoundEffect.entries.toSet(), SoundEffect.PATH.toSet()); assertTrue(SongSound(effect = "Wide", also = listOf(SoundPart("LateNight"))).sameAs(SongSound(effect = "LateNight", also = listOf(SoundPart("Wide")))))
    }
    /** A curve begins as the bands were. */
    @Test fun pointsFromBands() { for (p in SoundPreset.entries) { val a = SongSound(bands = p.bands.toList()).curve(); val b = SongSound(free = true, points = pointsOf(p.bands.toList())).curve(); val off = a.indices.sumOf { kotlin.math.abs(a[it] - b[it]) } / a.size; assertTrue(off < 2.6, "$p is $off dB away") } }
    @Test fun heldShort() { val x = sound.copy(name = "n".repeat(900), bands = List(40) { 99 }, strong = 4000, effect = "Nope").tidy(); assertEquals(10, x.bands.size); assertTrue(x.bands.all { it <= SongSound.MOST } && x.strong <= 100 && x.name.length <= 60 && x.kind == null)
        assertNotNull(ToneCode.sound(ToneCode.of(x))) }

    /** Every look is in one group of those to choose from, and its place in a link stays what it was. */
    @Test fun lookKinds() { assertEquals(PlayerLook.entries.toSet(), LookKind.entries.flatMap { it.looks }.toSet()); assertEquals(PlayerLook.entries.size, LookKind.entries.sumOf { it.looks.size }); assertEquals(28, PlayerLook.entries.size)
        assertEquals(19, PlayerLook.Petals.ordinal); for (l in PlayerLook.entries) assertEquals(l, ToneCode.look(ToneCode.of(OwnLook(base = l.name, name = "x")))!!.style.scene) }
    /** A look there is no more, which one of the person's own was made from, is Melt. */
    @Test fun lookNoMore() { assertEquals(PlayerLook.Melt, look.copy(base = "Waves").style.scene) }

    @Test fun toOtherDevices() {
        val a = MusicSaved(sounds = listOf(sound), looks = listOf(look), look = "l1"); val b = MusicSaved().taking(musicChanges("p", MusicSaved(), a))
        assertEquals(a.sounds, b.sounds); assertEquals(a.looks, b.looks); assertEquals("l1", b.look)
        // Changed there, taken away there, and back to Melt.
        val c = b.copy(sounds = listOf(sound.copy(name = "Night")), looks = emptyList(), look = ""); val d = a.taking(musicChanges("p", b, c))
        assertEquals("Night", d.sounds.single().name); assertTrue(d.looks.isEmpty()); assertEquals("", d.look); assertTrue(musicChanges("p", c, c).isEmpty())
        assertTrue(musicChanges("p", MusicSaved(), a).keys.all(::isMusicKey))
    }
    @Test fun inABackup() {
        val text = Json.encodeToString(Backup.serializer(), Backup(saved = Saved(music = MusicSaved(sounds = listOf(sound), looks = listOf(look), look = "l1")))); val got = parseBackup(text)!!.saved
        val none = Saved().shelf().merged(got.shelf()).music; assertEquals(listOf(sound), none.sounds); assertEquals(listOf(look), none.looks); assertEquals("l1", none.look)
        // Beside those here, whose own choice stays.
        val both = Saved(music = MusicSaved(looks = listOf(look.copy(id = "l2")), look = "Print")).shelf().merged(got.shelf()).music; assertEquals(listOf("l2", "l1"), both.looks.map { it.id }); assertEquals("Print", both.look)
    }
}
