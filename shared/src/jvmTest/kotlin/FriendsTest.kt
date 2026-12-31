package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import kotlin.test.*

/** Friends' keys and what goes between friends (Curve.kt, Friends.kt), checked against the RFCs and Java's own Ed25519 and X25519. */
class FriendsTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    private val rnd = java.util.Random(7)
    private fun bytes(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    @Test fun sha512() {
        for (n in listOf(0, 1, 55, 111, 112, 127, 128, 129, 239, 1000, 4097)) {
            val b = bytes(n); assertEquals(java.security.MessageDigest.getInstance("SHA-512").digest(b).hex(), Sha512.of(b).hex(), "$n bytes")
        }
    }

    /** RFC 8032, 7.1: tests 1 to 3. */
    @Test fun ed25519Vectors() {
        val cases = listOf(
            Triple("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60", "", "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b") to "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
            Triple("4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb", "72", "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00") to "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
            Triple("c5aa8df43f9f837bedb7442f31dcb7b166d38535076f094b85ce3a2e0b4458f7", "af82", "6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a") to "fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025",
        )
        for ((c, pk) in cases) { val (seed, msg, sig) = c
            assertEquals(pk, Curve.publicKey(hex(seed)).hex())
            assertEquals(sig, Curve.sign(hex(msg), hex(seed)).hex())
            assertTrue(Curve.verify(hex(msg), hex(sig), hex(pk)))
        }
    }

    private fun javaPrivate(seed: ByteArray) = KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(hex("302e020100300506032b657004220420") + seed))
    private fun javaPublic(pk: ByteArray) = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(hex("302a300506032b6570032100") + pk))
    /** Signed here, Java takes it; signed by Java, this does; changed, neither. */
    @Test fun ed25519AgreesWithJava() {
        repeat(40) { i ->
            val seed = bytes(32); val msg = bytes(i * 7); val pk = Curve.publicKey(seed)
            val mine = Curve.sign(msg, seed)
            assertTrue(Signature.getInstance("Ed25519").apply { initVerify(javaPublic(pk)); update(msg) }.verify(mine))
            val theirs = Signature.getInstance("Ed25519").apply { initSign(javaPrivate(seed)); update(msg) }.sign()
            assertContentEquals(theirs, mine)
            assertTrue(Curve.verify(msg, theirs, pk))
            val bent = mine.copyOf().also { it[i % 64] = (it[i % 64].toInt() xor 1).toByte() }
            assertFalse(Curve.verify(msg, bent, pk))
            if (msg.isNotEmpty()) assertFalse(Curve.verify(msg.copyOf().also { it[0] = (it[0] + 1).toByte() }, mine, pk))
            assertFalse(Curve.verify(msg, mine, Curve.publicKey(bytes(32))))
        }
        // S + L: the same point, a second signature, turned away as everyone else does.
        val seed = bytes(32); val sig = Curve.sign(byteArrayOf(1), seed)
        val L = hex("edd3f55c1a631258d69cf7a2def9de1400000000000000000000000000000010")
        var carry = 0; val s = sig.copyOf()
        for (i in 0 until 32) { val v = (s[32 + i].toInt() and 0xff) + (L[i].toInt() and 0xff) + carry; s[32 + i] = v.toByte(); carry = v shr 8 }
        assertFalse(Curve.verify(byteArrayOf(1), s, Curve.publicKey(seed)))
    }

    /** RFC 7748, 5.2 and 6.1. */
    @Test fun x25519() {
        assertEquals("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552",
            Curve.x25519(hex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"), hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")).hex())
        val a = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a"); val b = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", Curve.x25519Base(a).hex())
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", Curve.x25519Base(b).hex())
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", Curve.x25519(a, Curve.x25519Base(b)).hex())
        // As Java agrees.
        repeat(10) {
            val s = bytes(32); val p = Curve.x25519Base(bytes(32))
            val ka = javax.crypto.KeyAgreement.getInstance("X25519").apply {
                init(KeyFactory.getInstance("X25519").generatePrivate(PKCS8EncodedKeySpec(hex("302e020100300506032b656e04220420") + s)))
                doPhase(KeyFactory.getInstance("X25519").generatePublic(X509EncodedKeySpec(hex("302a300506032b656e032100") + p)), true)
            }
            assertContentEquals(ka.generateSecret(), Curve.x25519(s, p))
        }
    }

    /** A friend is one key: its X25519 half from the Ed25519 one, the same as from the secret. */
    @Test fun oneKey() {
        repeat(20) { val seed = bytes(32); assertContentEquals(Curve.x25519Base(Curve.agreeSecret(seed)), Curve.agreeKey(Curve.publicKey(seed))) }
        assertNull(Curve.agreeKey(ByteArray(31)))
    }

    /** What the server checks: the same signature as WebCrypto makes in sync/friends.test.mjs. */
    @Test fun signedRequest() {
        val id = Identity(hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"))
        assertEquals("11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo", id.key)
        val (body, sig) = signedRequest(id, "/v1/friends/handle", mapOf("handle" to JsonPrimitive("dan.k")), 1765000000000)
        assertEquals("""{"key":"11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo","at":1765000000000,"handle":"dan.k"}""", body)
        assertEquals("2jHrzYvz5wmXX11zxOJuPFMN8srCsQUF6j8657kuybNM_-C4XWMWxxqTfKd_9hUQn837C6GUSQjc5JiiumSACw", sig)
        assertEquals(id.key, Identity.of(id.secret())!!.key)
        assertNull(Identity.of("short")); assertNull(Identity.of(null))
    }

    /** Sealed for one friend: only they open it, and only as it was. */
    @Test fun sealing() {
        val dan = Identity.new(); val mei = Identity.new(); val eve = Identity.new()
        val sealed = sealFor(mei.key, "hello Mei")!!
        assertFalse("hello" in sealed)
        assertEquals("hello Mei", openSealed(mei, sealed))
        assertNull(openSealed(eve, sealed)); assertNull(openSealed(dan, sealed))
        assertNotEquals(sealed, sealFor(mei.key, "hello Mei"), "a new key each time")
        assertNull(openSealed(mei, sealed.dropLast(3) + "AAA"))
        assertNull(sealFor("not a key", "x"))
        // Signed by the sender inside: the server can't put another name on it, or make it another kind.
        val l = letter(dan, mei.key, "request", "m1aaaaaaaa", 5, mapOf("name" to JsonPrimitive("Dan")))!!
        val read = readLetter(mei, dan.key, "request", l)!!
        assertEquals("Dan", read.text("name")); assertEquals(dan.key, read.text("from"))
        assertNull(readLetter(mei, eve.key, "request", l))
        assertNull(readLetter(mei, dan.key, "accept", l))
        assertNull(readLetter(eve, dan.key, "request", l))
        // Eve seals for Mei a letter that says it is Dan's: Dan's signature isn't on it.
        val forged = sealFor(mei.key, buildJsonObject { put("m", """{"from":"${dan.key}","to":"${mei.key}","kind":"request","id":"x","at":1}"""); put("s", eve.sign("streamlah-letter|x")) }.toString())!!
        assertNull(readLetter(mei, dan.key, "request", forged))
    }

    /** The same rules as the server's (sync/friends.test.mjs). */
    @Test fun handles() {
        assertEquals("dan.k", cleanHandle(" @Dan.K "))
        assertNull(handleProblem("dan.k")); assertNull(handleProblem("a_1"))
        assertEquals(HandleProblem.Short, handleProblem("ab")); assertEquals(HandleProblem.Long, handleProblem("a".repeat(21)))
        assertEquals(HandleProblem.Letters, handleProblem("dan-k")); assertEquals(HandleProblem.Letters, handleProblem("Dan")); assertEquals(HandleProblem.Letters, handleProblem("dän"))
        for (h in listOf(".dan", "dan.", "d..an")) assertEquals(HandleProblem.Dots, handleProblem(h), h)
        for (h in listOf("streamlah", "admin", "support", "mod", "s.t.r.e.a.m.l.a.h", "streamlah_tv", "the.streamlah", "ad_min")) assertEquals(HandleProblem.Reserved, handleProblem(h), h)
    }

    /** What sync carries of a profile's friends: each one an entry, taken away as "". */
    @Test fun entries() {
        val a = Contact("k1", Bond.Friend, "dan", "Dan", 3, nickname = "D", since = 5, shown = Shown("v", 4, 9, listOf(ShownKind("Anime", .5f)), listOf(ShownTitle("Frieren", null, null)), 1)); val b = Contact("k2", Bond.Received, "mei")
        // What a friend shows, and what this profile chooses to show, sync with it.
        val book = FriendBook(FriendMe("me1", "hi", findable = false, showTaste = true, showList = true), listOf(a, b))
        val e = friendEntries("p", book)
        assertEquals(setOf(meKey("p"), contactKey("p", "k1"), contactKey("p", "k2")), e.keys)
        assertEquals(book, FriendBook().taking("p", e))
        assertEquals(book, book.taking("p", mapOf(contactKey("q", "k1") to "", meKey("q") to "")), "another profile's")
        assertEquals(listOf(b), book.taking("p", mapOf(contactKey("p", "k1") to "")).contacts)
        assertEquals(FriendMe(), book.taking("p", mapOf(meKey("p") to "")).me)
        assertTrue(friendEntries("p", FriendBook()).isEmpty())
        // Which friend rows Home has, in what order and where, sync with it too.
        val rows = book.copy(me = book.me.copy(homeOn = setOf(FriendRow.Picks, FriendRow.Plans), homeOrder = listOf(FriendRow.Picks), homeAt = RowsAt.End))
        assertEquals(rows, FriendBook().taking("p", friendEntries("p", rows)))
        assertEquals(listOf(a, b, Contact("k3", Bond.Sent)), FriendBook(contacts = listOf(a, b)).merged(FriendBook(FriendMe("x"), listOf(a.copy(nickname = "other"), Contact("k3", Bond.Sent)))).contacts)
    }

    /** Friend rows on Home: only planned parties at first; turned on, moved, in the order chosen. */
    @Test fun homeRows() {
        assertEquals(listOf(FriendRow.Plans), FriendMe().rows()); assertEquals(RowsAt.AfterWatching, FriendMe().homeAt)
        val all = FriendMe(homeOn = FriendRow.entries.toSet())
        assertEquals(listOf(FriendRow.Plans, FriendRow.Watched, FriendRow.Picks), all.rows())
        assertEquals(listOf(FriendRow.Picks, FriendRow.Plans, FriendRow.Watched), all.copy(homeOrder = listOf(FriendRow.Picks)).rows())
        assertEquals(listOf(FriendRow.Picks), all.copy(homeOrder = listOf(FriendRow.Picks), homeOn = setOf(FriendRow.Picks)).rows())
    }

    /** As sync/friends.js answers, its signatures checked with Java's Ed25519. */
    private class Server {
        val handles = HashMap<String, String>(); val codes = HashMap<String, String>(); val blocks = HashSet<Pair<String, String>>()
        class M(val id: String, val from: String, val kind: String, val body: String, val at: Long = System.currentTimeMillis())
        val inbox = HashMap<String, MutableList<M>>()
        val held = HashMap<String, String>()
        /** Not answering (a network gone). */
        var down = false
        /** Each key's open wire (wire.js): what it hears, and its end. */
        val wires = HashMap<String, Pair<(String) -> Unit, (Int) -> Unit>>()
        /** How far everyone's clocks have gone on (the devices' too). */
        var later = 0L
        fun ok(key: String, path: String, text: String, sig: String): Boolean {
            val pk = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + unb64u(key)!!))
            return Signature.getInstance("Ed25519").apply { initVerify(pk); update("streamlah-friends|$path|$text".encodeToByteArray()) }.verify(unb64u(sig))
        }
        fun wire(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket {
            val q = url.substringAfter('?').split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val b = q["b"]!!; val key = Json.parseToJsonElement(b).jsonObject.text("key")!!
            require(url.startsWith("wss://") && "/v1/friends/wire?" in url)
            if (!ok(key, "/v1/friends/wire", b, q["s"]!!)) { onEnd(1008); return object : Socket { override fun send(text: String) {}; override fun close() {} } }
            wires[key] = onText to onEnd
            return object : Socket { override fun send(text: String) { if (text == ".") onText(".") }; override fun close() { wires.remove(key) } }
        }
        fun a(s: String, c: Int = 200) = Answer(c, s.encodeToByteArray())
        /** Who wears Founder and Moderator (GET /v1/support/team). */
        val team = HashMap<String, String>()
        /** Frames given by hand (GET /v1/support/team's "given"). */
        val given = HashMap<String, List<String>>()
        /** The server's time, said with the team (null: a server from before it said it). */
        var time: Long? = null
        fun answer(url: String, h: Map<String, String>, text: String?): Answer {
            if (down) throw java.io.IOException("down")
            val path = url.substringAfter("workers.dev")
            if (text == null) {
                path.removePrefix("/v1/friends/handle/").takeIf { it != path }?.let { x -> val k = handles[x]; return a(if (k == null && x in held) """{"state":"taken"}""" else if (k == null) """{"state":"free"}""" else """{"state":"found","handle":"$x","key":"$k","since":1}""") }
                path.removePrefix("/v1/friends/code/").takeIf { it != path }?.let { c -> val k = codes[c] ?: return a("{}", 404); return a("""{"key":"$k","handle":${handles.entries.firstOrNull { it.value == k }?.key?.let { "\"$it\"" } ?: "null"}}""") }
                if (path == "/v1/support/team") return a(buildJsonObject { put("team", buildJsonObject { for ((k, v) in team) put(k, v) }); put("given", buildJsonObject { for ((k, v) in given) put(k, JsonArray(v.map { JsonPrimitive(it) })) }); time?.let { put("now", it) } }.toString())
                return a("{}", 404)
            }
            val b = Json.parseToJsonElement(text).jsonObject; val key = b.text("key")!!
            val pk = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + unb64u(key)!!))
            if (!Signature.getInstance("Ed25519").apply { initVerify(pk); update("streamlah-friends|$path|$text".encodeToByteArray()) }.verify(unb64u(h["x-sig"]!!))) return a("{}", 401)
            return when (path) {
                // One given up is held for its owner (friends.js HOLD): taken to anyone else.
                "/v1/friends/handle" -> { val x = b.text("handle")!!; if (handles[x].let { it != null && it != key } || held[x].let { it != null && it != key }) a("{}", 409) else { handles.entries.filter { it.value == key }.forEach { held[it.key] = key }; handles.entries.removeIf { it.value == key }; held.remove(x); handles[x] = key; a("""{"ok":true}""") } }
                "/v1/friends/code" -> { codes["123456"] = key; a("""{"code":"123456","expiresIn":600}""") }
                "/v1/friends/send" -> { val to = b.text("to")!!; if ((to to key) !in blocks) { inbox.getOrPut(to) { mutableListOf() } += M(b.text("id")!!, key, b.text("kind")!!, b.text("body")!!, System.currentTimeMillis() + later); wires[to]?.first?.invoke("m") }; a("""{"ok":true}""") }
                "/v1/friends/inbox" -> a(buildJsonObject { put("messages", buildJsonArray { for (m in inbox[key].orEmpty()) add(buildJsonObject { put("id", m.id); put("from", m.from); put("kind", m.kind); put("body", m.body); put("at", m.at) }) }); put("handle", handles.entries.firstOrNull { it.value == key }?.key) }.toString())
                "/v1/friends/read" -> { val ids = b["ids"]!!.jsonArray.map { it.jsonPrimitive.content }; inbox[key]?.removeAll { it.id in ids }; a("{}") }
                "/v1/friends/block" -> { val them = b.text("them")!!; if (b["blocked"]?.jsonPrimitive?.booleanOrNull == false) blocks -= key to them else { blocks += key to them; inbox[key]?.removeAll { it.from == them } }; a("{}") }
                else -> a("{}", 404)
            }
        }
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Device(val real: Platform, val server: Server) : Platform by real {
        override fun now() = real.now() + server.later
        val files = HashMap<String, String>(); val secrets = HashMap<String, String>()
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = server.answer(url, headers, body)
        override suspend fun secret(name: String) = secrets[name]
        override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = server.wire(url, onText, onEnd)
    }
    private suspend fun person(server: Server, name: String): Pair<Store, Device> {
        val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), server); val s = Store(d, scope); s.start().join(); s.languagesChosen()
        val p = s.profile; val (r, c) = s.lookOf(p); s.saveProfile(p, name, 5, r, c, null, false, false, null, null)
        withTimeout(3000) { while (s.profile.name != name) delay(5) }
        return s to d
    }

    /** Founder and Moderator: worn by those on the server's team list (put on as given, proven to a watch party by the key,
     * checked wherever another's is shown), and gone when the list no longer says so. */
    @Test fun team() = runBlocking<Unit> {
        val server = Server(); val (amy, _) = person(server, "Amy")
        val me = amy.friends.identity(make = true)!!
        amy.frames.tips(now = true); amy.frames.earn()
        assertNull(amy.frames.look().shownFrame?.takeIf { isTeamFrame(it) }, "not on the list: no team frame")
        server.team[me.key] = "founder"; server.team["SOMEONE"] = "moderator"
        amy.frames.tips(now = true); amy.frames.earn()
        assertEquals("founder", amy.frames.look().shownFrame); assertEquals("founder", amy.frames.putOn, "put on, and said on the card")
        assertEquals("founder", amy.frames.role())
        // Another's: only as the list says.
        assertTrue(amy.frames.mayWear("founder", me.key)); assertTrue(amy.frames.mayWear("moderator", "SOMEONE"))
        assertFalse(amy.frames.mayWear("founder", "SOMEONE")); assertFalse(amy.frames.mayWear("moderator", null)); assertTrue(amy.frames.mayWear("gold", null))
        // Not among those to get ("7 of 30").
        assertEquals(34, earnableKinds.size); assertTrue(earnableKinds.none { it.team })
        // To a party: the key and its signature of the room's code and the frame; any other frame as it is.
        val l = amy.frames.proven("ABC123", PartyLook("founder", "cat"))
        assertEquals(me.key, l.key); assertEquals("founder", l.frame); assertEquals("cat", l.picture)
        val pk = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + unb64u(me.key)!!))
        assertTrue(Signature.getInstance("Ed25519").apply { initVerify(pk); update("streamlah-team|ABC123|founder".encodeToByteArray()) }.verify(unb64u(l.proof!!)))
        assertEquals("""{"f":"founder","p":"cat","k":"${me.key}","s":"${l.proof}"}""", l.json().toString())
        assertEquals(PartyLook("gold"), amy.frames.proven("ABC123", PartyLook("gold")))
        // Nobody hears that someone "got" a team frame.
        assertNull(PartyChat.of(Json.parseToJsonElement("""{"n":1,"from":"a","name":"Sam","k":"frame","x":"founder"}""")))
        // Off the list: it goes, and comes off.
        server.team.remove(me.key); amy.frames.tips(now = true); amy.frames.earn()
        assertNull(amy.frames.look().shownFrame); assertFalse("founder" in amy.frames.look().earned)
    }

    /** A frame given by hand (a season's, out of its season): got as the server's list says, kept once got, worn only when
     * chosen; a team frame or one there isn't can't be given that way. */
    @Test fun given() = runBlocking<Unit> {
        val server = Server(); val (amy, _) = person(server, "Amy")
        val me = amy.friends.identity(make = true)!!
        amy.frames.tips(now = true); amy.frames.earn()
        assertFalse("sakura" in amy.frames.look().earned)
        server.given[me.key] = listOf("sakura", "founder", "nosuch"); server.given["SOMEONE"] = listOf("christmas")
        amy.frames.tips(now = true); amy.frames.earn()
        val l = amy.frames.look()
        assertTrue("sakura" in l.earned); assertFalse("christmas" in l.earned, "another's")
        assertFalse("founder" in l.earned, "not a team frame"); assertFalse("nosuch" in l.earned)
        assertNotEquals("sakura", l.shownFrame, "not put on by itself"); assertTrue(amy.frames.untold.any { it.id == "sakura" }, "said as got")
        // Taken off the list: still got.
        server.given.clear(); amy.frames.tips(now = true); amy.frames.earn()
        assertTrue("sakura" in amy.frames.look().earned)
    }

    /** A season's frame by the server's time, never the device's: a clock set to Christmas got Christmas's frame. Asked with no
     * Friends key too, and again soon while no time is heard. */
    @Test fun seasonByServerTime() = runBlocking<Unit> {
        val server = Server(); val (amy, d) = person(server, "Amy")
        val christmas = java.time.LocalDate.of(2027, 12, 24).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val june = java.time.LocalDate.of(2027, 6, 10).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        // The device's clock on Christmas, the server's in June: nothing.
        server.later = christmas - d.real.now(); server.time = june
        amy.frames.turn()
        assertFalse("christmas" in amy.frames.look().earned, "the device's clock isn't believed")
        // A server that says no time: nothing either, whatever the device says.
        server.time = null; amy.frames.tips(now = true); amy.frames.earn()
        assertFalse("christmas" in amy.frames.look().earned)
        // The server's time at Christmas: got, with no Friends key made.
        server.later = june - d.real.now(); server.time = christmas
        amy.frames.tips(now = true); amy.frames.earn()
        assertTrue("christmas" in amy.frames.look().earned, "the server's day is Christmas"); assertNull(amy.friends.identity())
        assertEquals(setOf("christmas-2027"), amy.frames.facts().seasons)
    }

    /** Season frames got by a clock set to another day (before the server's time was asked): taken off once the server's day
     * is heard, and taken off if worn; a given one, a rank and a season the server's day holds stay. */
    @Test fun cheatedSeasonsGo() = runBlocking<Unit> {
        val server = Server(); val (amy, d) = person(server, "Amy")
        fun at(y: Int, m: Int, dd: Int) = java.time.LocalDate.of(y, m, dd).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        server.later = at(2026, 12, 19) - d.real.now(); server.time = at(2026, 12, 19)
        // Got by an app from before: its clock set to each season.
        amy.tally { it.copy(seasons = setOf("christmas-2026", "abyss-2026", "sakura-2027"), baseMs = 11 * 3_600_000L) }
        amy.look { it.copy(earned = it.earned + listOf("christmas", "abyss", "sakura", "ghost").associateWith { 1L }) }
        amy.frames.earn(); assertTrue(listOf("christmas", "abyss", "sakura", "ghost", "bronze").all { it in amy.frames.look().earned }, "kept until the server's day is heard")
        amy.frames.wear("abyss"); amy.frames.wearPicture("ghost")
        amy.frames.tips(now = true); amy.frames.earn()
        val l = amy.frames.look()
        assertTrue(listOf("christmas", "abyss", "sakura", "ghost").none { it in l.earned }, "the server's day holds none of them"); assertTrue("bronze" in l.earned)
        assertNull(l.shownFrame); assertNull(l.shownPicture)
        // At Christmas by the server's day: Christmas's comes back; a season given by hand stays whatever the day.
        val me = amy.friends.identity(make = true)!!; server.given[me.key] = listOf("sakura")
        server.time = at(2026, 12, 22); amy.frames.tips(now = true); amy.frames.earn()
        assertEquals(setOf("bronze", "christmas", "sakura"), amy.frames.look().earned.keys.filter { frameKind(it)?.group != FrameGroup.Deeds && frameKind(it)?.group != FrameGroup.Pictures }.toSet() - setOf("dayone"))
    }

    /** Said only in a profile: at Who's watching, a planned party starting and a friend's notice wait until it is entered. */
    @Test fun heldAtWhosWatching() = runBlocking<Unit> {
        val (s, _) = person(Server(), "Amy"); s.enter(s.profile.id); s.askAgain(); assertFalse(s.entered)
        s.friends.change { it.copy(plans = mapOf("p1" to Plan("p1", "", SentTitle("Frieren"), s.platform.now(), listOf("k1")))) }
        s.friends.turn(); assertNull(s.notice)
        s.tell("Dan is going to Frieren") {}; assertNull(s.notice)
        s.enter(s.profile.id); s.tellHeld(); assertEquals("Dan is going to Frieren", s.notice)
        s.friends.turn(); assertEquals(tr("{1} starts now. Start the watch party", "Frieren"), s.notice)
    }

    /**
     * Both apps open, each sure the other had gone (a long video, or put away where away couldn't be said): neither said a
     * word on its beat, as a beat went only to friends heard lately, and they never saw each other again. A friend gone
     * quiet without saying away is asked, less often each time; and an app put away asks everyone again as it comes back.
     */
    @Test fun quietBothWays() = runBlocking<Unit> {
        NavHolder.nav = null
        val server = Server(); val (dan, _) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.claim("dan")); val (f, _) = mei.friends.find("dan"); assertNull(mei.friends.request(f!!))
        dan.friends.take(); assertNull(dan.friends.accept(dan.friends.book().received.single())); mei.friends.take()
        val danC = { mei.friends.book().friends.single() }; val meiC = { dan.friends.book().friends.single() }
        dan.friends.announce(true); mei.friends.take(); mei.friends.announce(true); dan.friends.take()
        assertNotNull(mei.friends.presence(danC())); assertNotNull(dan.friends.presence(meiC()))
        // Half an hour with no word either way: each has the other as gone.
        server.later += 30 * 60_000L
        assertNull(mei.friends.presence(danC())); assertNull(dan.friends.presence(meiC()))
        // Dan's next beat asks her; she says back at once: both see each other again.
        dan.friends.announce(true); mei.friends.take(); dan.friends.take()
        assertNotNull(mei.friends.presence(danC())); assertNotNull(dan.friends.presence(meiC()), "Mei answered his asking")
        // Quiet again, and asked again only after twice as long: not on every beat.
        server.inbox.clear(); server.later += 60 * 60_000L
        dan.friends.announce(true); assertEquals(1, server.inbox.values.sumOf { it.size })
        server.later += 11 * 60_000L; dan.friends.announce(true); assertEquals(1, server.inbox.values.sumOf { it.size }, "not again so soon")
        // Mei put away where away couldn't be said, and back: she asks, and Dan, here, says so back.
        server.inbox.clear(); dan.friends.take()
        mei.friends.announce(true); dan.friends.take(); mei.friends.take()
        assertNotNull(mei.friends.presence(danC())); assertNotNull(dan.friends.presence(meiC()))
        server.down = true; mei.friends.away(); server.down = false
        mei.friends.announce(true); dan.friends.take(); mei.friends.take()
        assertNotNull(dan.friends.presence(meiC())); assertNotNull(mei.friends.presence(danC()), "Dan answered her asking")
        // Away, said: nobody asks after her.
        server.inbox.clear(); mei.friends.away(); dan.friends.take(); assertNull(dan.friends.presence(meiC()))
        server.inbox.clear(); server.later += 30 * 60_000L; dan.friends.announce(true); assertTrue(server.inbox.values.all { it.isEmpty() })
        // Both left open, quiet more than a day: no longer asked on a beat; but the app used (a page opened), she is asked
        // again, and not on every page after.
        mei.friends.announce(true); dan.friends.take(); mei.friends.take(); server.inbox.clear()
        server.later += 2 * 24 * 60 * 60_000L; dan.friends.announce(true); assertTrue(server.inbox.values.all { it.isEmpty() })
        val nav = Nav().also { NavHolder.nav = it }; dan.friends.turn(); server.inbox.clear()
        val meiKey = mei.friends.identity()!!.key
        nav.push(Screen.Friends); dan.friends.turn(); assertEquals(1, server.inbox[meiKey].orEmpty().size)
        nav.pop(); dan.friends.turn(); assertEquals(1, server.inbox[meiKey].orEmpty().size, "not again so soon")
        mei.friends.take(); dan.friends.take()
        assertNotNull(dan.friends.presence(meiC()), "Mei answered his asking"); assertNotNull(mei.friends.presence(danC()))
        NavHolder.nav = null
    }

    /** "Online now" off: shown to nobody, yet it sees who is here, as long as it is open (as Discord's invisible). */
    @Test fun hiddenSees() = runBlocking<Unit> {
        NavHolder.nav = null
        val server = Server(); val (dan, _) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.claim("dan")); val (f, _) = mei.friends.find("dan"); assertNull(mei.friends.request(f!!))
        dan.friends.take(); assertNull(dan.friends.accept(dan.friends.book().received.single())); mei.friends.take()
        val danC = { mei.friends.book().friends.single() }; val meiC = { dan.friends.book().friends.single() }
        mei.friends.setMe { it.copy(showOnline = false) }
        dan.friends.announce(true); mei.friends.announce(true); dan.friends.take(); mei.friends.take(); dan.friends.take(); mei.friends.take()
        assertNotNull(mei.friends.presence(danC()), "she sees him"); assertNull(dan.friends.presence(meiC()), "he doesn't see her")
        // An hour on, each beat taken: she still sees him, and he never her.
        repeat(6) {
            server.later += 11 * 60_000L
            dan.friends.announce(true); mei.friends.announce(true); dan.friends.take(); mei.friends.take()
            assertNotNull(mei.friends.presence(danC()), "she still sees him"); assertNull(dan.friends.presence(meiC()))
        }
        // His app starts again: she isn't shown, and he goes on telling her.
        dan.friends.restarted(); dan.friends.announce(true); mei.friends.take(); dan.friends.take()
        assertNull(dan.friends.presence(meiC()))
        repeat(2) { server.later += 11 * 60_000L; dan.friends.announce(true); mei.friends.announce(true); dan.friends.take(); mei.friends.take()
            assertNotNull(mei.friends.presence(danC())); assertNull(dan.friends.presence(meiC())) }
        // Her app starts again, hidden: she asks, and sees him at once.
        mei.friends.restarted(); mei.friends.announce(true); dan.friends.take(); mei.friends.take()
        assertNotNull(mei.friends.presence(danC())); assertNull(dan.friends.presence(meiC()))
        // Shown again: he sees her.
        mei.friends.setMe { it.copy(showOnline = true) }; mei.friends.announce(true); dan.friends.take()
        assertNotNull(dan.friends.presence(meiC()))
        // Both hidden: nothing goes between them.
        mei.friends.setMe { it.copy(showOnline = false) }; dan.friends.setMe { it.copy(showOnline = false) }
        mei.friends.announce(true); dan.friends.announce(true); dan.friends.take(); mei.friends.take(); server.inbox.clear()
        server.later += 11 * 60_000L; dan.friends.announce(true); mei.friends.announce(true)
        dan.friends.take(); mei.friends.take(); assertTrue(server.inbox.values.all { it.isEmpty() })
        assertNull(dan.friends.presence(meiC())); assertNull(mei.friends.presence(danC()))
    }

    /** A wire for each profile while the app is open: what comes for it is taken at once; one that falls is opened again. */
    @Test fun wires() = runBlocking<Unit> {
        NavHolder.nav = null
        val server = Server(); val (dan, _) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.claim("dan")); val (f, _) = mei.friends.find("dan"); assertNull(mei.friends.request(f!!))
        dan.friends.take(); assertNull(dan.friends.accept(dan.friends.book().received.single())); mei.friends.take()
        val meiKey = mei.friends.identity()!!.key; val danC = { mei.friends.book().friends.single() }
        // Her app's turn: a wire, signed with her key, that answers.
        mei.friends.turn(); assertEquals(1, mei.friends.wired); assertTrue(mei.friends.wiredLive); assertTrue(meiKey in server.wires)
        // Dan comes on: she hears it at once, without looking.
        dan.friends.announce(true)
        withTimeout(3000) { while (mei.friends.presence(danC()) == null || server.inbox[meiKey].orEmpty().isNotEmpty()) delay(5) }
        // A request: said at once too.
        dan.friends.invite(dan.friends.book().friends.single(), "ABCD23", null)
        withTimeout(3000) { while (mei.friends.invites().isEmpty()) delay(5) }; assertEquals(listOf("ABCD23" to null), mei.friends.invites().map { it.code to it.what })
        // What he says of himself that didn't go (no network, or stopped half way) is said again on his next turn.
        dan.friends.restarted(); mei.friends.restarted(); server.down = true; dan.friends.announce(true); server.down = false
        assertNull(mei.friends.presence(danC())); dan.friends.announce(true)
        withTimeout(3000) { while (mei.friends.presence(danC()) == null) delay(5) }
        // Its wire falls: let go, and not opened again at once (a little later).
        server.wires.remove(meiKey)!!.second(1006); delay(20); assertEquals(0, mei.friends.wired)
        mei.friends.turn(); assertEquals(0, mei.friends.wired)
        // The app put away: none open.
        dan.friends.turn(); assertEquals(1, dan.friends.wired); dan.friends.away(); assertEquals(0, dan.friends.wired); assertTrue(server.wires.isEmpty())
    }

    /** Two people: a handle claimed, found, a request, accepted; a nickname; removed; blocked; a code. */
    @Test fun twoPeople() = runBlocking<Unit> {
        val server = Server(); val (dan, dd) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.identity(), "no key until one is wanted")
        assertEquals(HandleState.Free, dan.friends.check("@Dan.K"))
        assertNull(dan.friends.claim("@Dan.K")); assertEquals("dan.k", dan.friends.book().me.handle)
        assertNotNull(dd.secrets[friendSecret(MAIN)], "its key, kept as a secret")
        assertEquals(HandleState.Yours, dan.friends.check("dan.k"))
        // Changed, the old one is held for him: taken to others, his to take back.
        assertNull(dan.friends.claim("danny")); assertEquals(setOf("dan.k"), dan.friends.book().me.left.keys)
        assertEquals(HandleState.Taken, mei.friends.check("dan.k")); assertEquals(HandleState.Free, dan.friends.check("dan.k"))
        assertNull(dan.friends.claim("dan.k")); assertEquals("dan.k", dan.friends.book().me.handle); assertEquals(setOf("danny"), dan.friends.book().me.left.keys)
        assertEquals("That handle is taken", mei.friends.claim("dan.k"))
        assertEquals(HandleState.Bad(HandleProblem.Reserved), mei.friends.check("admin"))
        // Mei finds Dan by his handle and asks.
        val (found, e) = mei.friends.find("dan.k"); assertNull(e)
        assertEquals(dan.friends.identity()!!.key, found!!.key)
        assertNull(mei.friends.request(found)); assertEquals(Bond.Sent, mei.friends.book().of(found.key)!!.bond)
        assertFalse(server.inbox.values.flatten().any { "Mei" in it.body }, "sealed")
        dan.friends.take()
        val asked = dan.friends.book().received.single(); assertEquals("Mei", asked.name); assertEquals(5, asked.avatar)
        // Said while the app is open, and a press on it goes to Friends.
        assertEquals("Mei wants to be your friend", dan.notice); val nav = Nav().also { NavHolder.nav = it }
        dan.noticeTap!!.second(); assertEquals(Screen.Friends, nav.stack.last()); NavHolder.nav = null
        assertTrue(server.inbox.values.all { it.isEmpty() }, "read, so gone")
        assertNull(dan.friends.accept(asked)); mei.friends.take()
        assertEquals("Dan accepted your friend request", mei.notice)
        val danThere = mei.friends.book().friends.single(); assertEquals("Dan", danThere.label); assertEquals("dan.k", danThere.handle); assertTrue(danThere.since > 0)
        assertEquals("Mei", dan.friends.book().friends.single().label)
        dan.friends.rename(dan.friends.book().friends.single(), "Mei-mei"); assertEquals("Mei-mei", dan.friends.book().friends.single().label)
        // Mei removes Dan: he hears it.
        mei.friends.remove(danThere); dan.friends.take()
        assertTrue(mei.friends.book().friends.isEmpty()); assertTrue(dan.friends.book().friends.isEmpty())
        // By code: Dan shows one, Mei types it.
        val (code, _) = dan.friends.newCode(); assertEquals("123456", code!!.first)
        val (byCode, _) = mei.friends.byCode("123 456"); assertEquals(found.key, byCode!!.key)
        assertNull(mei.friends.request(byCode)); dan.friends.take(); assertEquals(1, dan.friends.book().received.size)
        // Dan blocks Mei: her request goes, and what she sends after reaches nobody.
        dan.friends.block(dan.friends.book().received.single())
        assertEquals(Bond.Blocked, dan.friends.book().contacts.single().bond)
        mei.friends.cancel(mei.friends.book().sent.single()); assertNull(mei.friends.request(found)); dan.friends.take()
        assertTrue(dan.friends.book().received.isEmpty()); assertEquals(1, dan.friends.book().blocked.size)
        dan.friends.unblock(dan.friends.book().blocked.single()); assertTrue(dan.friends.book().contacts.isEmpty())
        // Both ask each other: friends at once.
        mei.friends.cancel(mei.friends.book().sent.single()); dan.friends.take()
        val meiKey = mei.friends.identity()!!.key
        assertNull(mei.friends.request(found)); assertNull(dan.friends.request(Someone(meiKey, null, null)))
        mei.friends.take(); dan.friends.take()
        assertEquals(Bond.Friend, mei.friends.book().of(found.key)!!.bond); assertEquals(Bond.Friend, dan.friends.book().of(meiKey)!!.bond)

        // Here: Dan opens the app; Mei hears it, and says back that she is here too.
        val danC = { mei.friends.book().of(found.key)!! }; val meiC = { dan.friends.book().of(meiKey)!! }
        dan.friends.announce(true); mei.friends.take()
        assertNotNull(mei.friends.presence(danC())); assertNull(mei.friends.presence(danC())!!.watching)
        dan.friends.take(); assertNotNull(dan.friends.presence(meiC()), "Mei answered at once")
        // Said again only when it changes: nothing new on the next turn.
        val sent = server.inbox.values.sumOf { it.size }; dan.friends.announce(true); assertEquals(sent, server.inbox.values.sumOf { it.size })
        // Dan's app starts again while Mei still has him as here: he asks, and she says back at once.
        dan.friends.restarted(); assertNull(dan.friends.presence(meiC()))
        dan.friends.announce(true); mei.friends.take(); dan.friends.take(); assertNotNull(dan.friends.presence(meiC()), "Mei answered his asking")
        // Her answer doesn't ask: nothing goes back and forth.
        mei.friends.take(); dan.friends.take(); assertTrue(server.inbox.values.all { it.isEmpty() })
        // What he watches, and his card when it changes.
        val ep = Episode("Romance Dawn", 1, 3, "e", null, null, null)
        dan.friends.announce(true, Screen.Play(Title("One Piece", "u", "s"), listOf(ep), 0, 0)); mei.friends.take()
        assertEquals("One Piece · S1 E3", mei.friends.presence(danC())!!.watching)
        dan.friends.setMe { it.copy(about = "back soon") }; dan.friends.announce(true); mei.friends.take()
        assertEquals("back soon", danC().about)
        // Not showing that he is here: away to them, and nothing watched either.
        dan.friends.setMe { it.copy(showOnline = false) }; dan.friends.announce(true); mei.friends.take()
        assertNull(mei.friends.presence(danC()))
        dan.friends.setMe { it.copy(showOnline = true, showWatching = false) }; dan.friends.announce(true, Screen.Play(Title("One Piece", "u", "s"), listOf(ep), 0, 0)); mei.friends.take()
        assertNotNull(mei.friends.presence(danC())); assertNull(mei.friends.presence(danC())!!.watching)
        // The app put away.
        dan.friends.away(); mei.friends.take(); assertNull(mei.friends.presence(danC()))
        // Asked into his watch party: kept for her, with what plays, on its own card (not a passing notice).
        mei.notice = null; assertNull(dan.friends.invite(meiC(), "ABCD23", "One Piece")); mei.friends.take(); assertNull(mei.notice)
        // He sees he asked her (in the party's list and on her face), until that party is no longer his.
        assertNotNull(dan.friends.invitedAt(meiC(), "ABCD23")); assertNull(dan.friends.invitedAt(meiC(), "OTHER2"))
        // It stays, to join later, until put aside; asked again, it is there once.
        assertEquals(listOf("ABCD23" to "One Piece"), mei.friends.invites().map { it.code to it.what })
        mei.friends.dropInvite(mei.friends.invites().single()); assertTrue(mei.friends.invites().isEmpty())
        // He is told she put it aside: not "Invited" any more, and she can be asked again.
        withTimeout(3000) { while (server.inbox[found.key].orEmpty().none { it.kind == "invite" }) delay(5) }; dan.friends.take()
        assertTrue(dan.friends.declined(meiC(), "ABCD23")); assertNull(dan.friends.invitedAt(meiC(), "ABCD23"))
        repeat(2) { assertNull(dan.friends.invite(meiC(), "ABCD23", "One Piece")) }; mei.friends.take(); assertEquals(1, mei.friends.invites().size)
        assertFalse(dan.friends.declined(meiC(), "ABCD23"))
        // He is no longer in that party (closed, or left): she is told, and the ask goes.
        dan.friends.turn(); dan.friends.unwire(); mei.friends.take(); assertTrue(mei.friends.invites().isEmpty()); assertNull(dan.friends.invitedAt(meiC(), "ABCD23"))
        // Or, even if his app forgot whom it asked (started again): what he says of himself after names no such party.
        assertNull(dan.friends.invite(meiC(), "JKLM67", null)); mei.friends.take(); assertEquals(1, mei.friends.invites().size)
        dan.friends.restarted(); dan.friends.announce(true); mei.friends.take(); assertTrue(mei.friends.invites().isEmpty())
        assertEquals(partyTag("ABCD23"), partyTag("ABCD23")); assertNotEquals(partyTag("ABCD23"), partyTag("ABCD24")); assertFalse("ABCD23" in partyTag("ABCD23"))
        // One whose party is gone from the party's server goes on her next turn too.
        assertNull(dan.friends.invite(meiC(), "EFGH45", null)); mei.friends.take(); assertEquals(1, mei.friends.invites().size)
        mei.friends.turn(); assertTrue(mei.friends.invites().isEmpty(), "the party's server doesn't know it")
        // From one who isn't a friend: nothing.
        mei.notice = null; dan.friends.remove(meiC()); mei.friends.take(); assertNull(dan.friends.invite(Contact(meiKey, Bond.Friend), "ABCD23", null)); mei.friends.take(); assertNull(mei.notice)
        // His asks go with him.
        assertTrue(mei.friends.invites().isEmpty())
    }

    /** The taste a friend is sent has no kind at 0%: 1.5.2 and before close on one. */
    @Test fun tasteOfNothingUnsaid() = runBlocking<Unit> {
        val (dan, _) = person(Server(), "Dan"); for (i in 1..150) dan.toggleSaved(Title("Manga $i", "m$i", "s", type = "Manga")); dan.toggleSaved(Title("Frieren", "u1", "s", type = "Anime"))
        dan.friends.setMe { it.copy(showTaste = true) }
        assertEquals(listOf(ShownKind("Manga", .99f)), dan.friends.shownNow()!!.taste)
    }

    /** Asking to be let into a friend's watch party; and a profile's page for friends, shown only as it chooses. */
    @Test fun knockAndPage() = runBlocking<Unit> {
        val server = Server(); val (dan, _) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.claim("dan.k")); val (found, _) = mei.friends.find("dan.k")
        val meiKey = mei.friends.identity(make = true)!!.key
        assertNull(mei.friends.request(found!!)); assertNull(dan.friends.request(Someone(meiKey, null, null))); mei.friends.take(); dan.friends.take()
        val danC = { mei.friends.book().of(found.key)!! }; val meiC = { dan.friends.book().of(meiKey)!! }
        // Mei asks to be let in: Dan has it, as hers; let in, she is asked in, and goes in at once.
        assertNull(mei.friends.knock(danC())); assertNotNull(mei.friends.knockedAt(danC())); dan.friends.take()
        assertEquals(listOf(meiKey), dan.friends.knocksAll.map { it.from })
        assertTrue(dan.friends.knocks().isEmpty(), "shown only while in a party")
        dan.friends.dropKnock(dan.friends.knocksAll.single()); assertNull(dan.friends.invite(meiC(), "ABCD23", "One Piece"))
        mei.notice = null; mei.friends.take()
        assertEquals("Joining Dan's watch party", mei.notice); assertNull(mei.friends.knockedAt(danC())); assertTrue(mei.friends.invites().isEmpty())
        // Asked in without asking: an ask to answer, not in at once.
        assertNull(dan.friends.invite(meiC(), "ABCD23", "One Piece")); mei.friends.take(); assertEquals(1, mei.friends.invites().size)

        // His page: nothing shown until he chooses; then his card says it changed, she asks, and keeps what he sent.
        dan.friends.announce(true); mei.friends.take(); dan.friends.take(); assertNull(danC().shown)
        assertNull(dan.friends.shownNow())
        dan.toggleSaved(Title("The Bear", "u2", "s")); dan.toggleSaved(Title("Frieren", "u1", "s", type = "Anime"))
        dan.friends.setMe { it.copy(showList = true) }; dan.friends.announce(true); mei.friends.take()
        withTimeout(3000) { while (server.inbox[found.key].orEmpty().none { it.kind == "profile" }) delay(5) }; dan.friends.take(); mei.friends.take()
        val shown = danC().shown!!; assertEquals(listOf("Frieren", "The Bear"), shown.list!!.map { it.name }); assertEquals(2, shown.listCount)
        assertNull(shown.hours, "only what he chose"); assertNull(shown.taste); assertNull(shown.recent)
        // What he watched lately too, once he lets it show: each title once, newest first.
        dan.friends.setMe { it.copy(showRecent = true) }
        assertEquals(emptyList(), dan.friends.shownNow()!!.recent)
        // The hours he listened are a choice of their own: showing those watched doesn't show them.
        dan.addListened(12 * 3_600_000L); dan.friends.setMe { it.copy(showStats = true) }; assertNull(dan.friends.shownNow()!!.heard); assertEquals(0, dan.friends.shownNow()!!.hours)
        dan.friends.setMe { it.copy(showStats = false, showList = false, showRecent = false, showHeard = true) }; val v = danC().shown!!.v; server.later += 3 * 60_000L; dan.friends.announce(true); mei.friends.take()
        withTimeout(3000) { while (server.inbox[found.key].orEmpty().none { it.kind == "profile" }) delay(5) }; dan.friends.take(); mei.friends.take()
        assertNotEquals(v, danC().shown!!.v); assertEquals(12, danC().shown!!.heard); assertNull(danC().shown!!.hours); dan.friends.setMe { it.copy(showHeard = false) }
        // Showing nothing again: what she kept goes.
        dan.friends.setMe { it.copy(showList = false, showRecent = false) }; dan.friends.announce(true); mei.friends.take(); assertNull(danC().shown)
    }

    /** Two profiles on one device: only the one taken up is here; another taken up, the first is away; at who is watching, none. */
    @Test fun twoProfiles() = runBlocking<Unit> {
        val server = Server(); val (dan, _) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.claim("dan.k")); val (found, _) = mei.friends.find("dan.k")
        val meiKey = mei.friends.identity(make = true)!!.key
        assertNull(mei.friends.request(found!!)); assertNull(dan.friends.request(Someone(meiKey, null, null))); mei.friends.take(); dan.friends.take()
        val danC = { mei.friends.book().of(found.key)!! }
        val main = dan.profile.id; val (r, c) = dan.lookOf(dan.profile)
        dan.saveProfile(null, "Kid", 9, r, c, null, false); withTimeout(3000) { while (dan.profiles.size < 2) delay(5) }
        dan.friends.announce(true); mei.friends.take(); assertNotNull(mei.friends.presence(danC()))
        // Kid taken up: Dan's profile is away for Mei.
        dan.enter(dan.profiles.first { it.id != main }.id); withTimeout(3000) { while (dan.profile.id == main) delay(5) }
        dan.friends.announce(true); mei.friends.take(); assertNull(mei.friends.presence(danC()), "the profile left is away")
        // Dan's again: here.
        dan.enter(main); withTimeout(3000) { while (dan.profile.id != main) delay(5) }
        dan.friends.announce(true); mei.friends.take(); assertNotNull(mei.friends.presence(danC()))
        // Back at who is watching: nobody here.
        dan.askAgain(); dan.friends.announce(true); mei.friends.take(); assertNull(mei.friends.presence(danC()), "choosing a profile isn't being here")
    }

    /** Words and titles between friends: sealed, kept in each one's chat, unread until opened; gone with the friend. */
    @Test fun chats() = runBlocking<Unit> {
        val server = Server(); val (dan, _) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.claim("dan.k")); val (found, _) = mei.friends.find("dan.k")
        val meiKey = mei.friends.identity(make = true)!!.key
        assertNull(mei.friends.request(found!!)); assertNull(dan.friends.request(Someone(meiKey, null, null))); mei.friends.take(); dan.friends.take()
        val danC = { mei.friends.book().of(found.key)!! }; val meiC = { dan.friends.book().of(meiKey)!! }
        assertNull(dan.friends.say(meiC(), "  watch this tonight?  ", SentTitle("Frieren", "https://x/frieren", "src", "https://p/f.jpg", "Anime", 2023)))
        assertEquals("watch this tonight?", dan.friends.book().chat(meiKey).lines.single().text); assertEquals(0, dan.friends.book().unread)
        assertFalse(server.inbox.values.flatten().any { "Frieren" in it.body || "tonight" in it.body }, "sealed")
        mei.notice = null; mei.friends.take()
        val got = mei.friends.book().chat(found.key).lines.single()
        assertFalse(got.mine); assertEquals("Frieren", got.title!!.name); assertEquals(2023, got.title!!.year)
        assertEquals(1, mei.friends.book().unread); assertEquals("Dan: watch this tonight?", mei.notice)
        // The same id on both sides: one message, wherever it is kept.
        assertEquals(dan.friends.book().chat(meiKey).lines.single().id, got.id)
        mei.friends.readChat(found.key); assertEquals(0, mei.friends.book().unread)
        // A title alone; said as sent. With her chat open, nothing is said over the app, and it is read.
        assertNull(dan.friends.say(meiC(), "", SentTitle("The Bear"))); mei.notice = null; mei.friends.take(); assertEquals("Dan sent you The Bear", mei.notice)
        mei.friends.chatting = found.key; assertNull(dan.friends.say(meiC(), "ok")); mei.notice = null; mei.friends.take(); assertNull(mei.notice)
        assertEquals(0, mei.friends.book().unread); mei.friends.chatting = null
        assertNull(mei.friends.say(danC(), "yes!")); dan.friends.take(); assertEquals(listOf(true, true, true, false), dan.friends.book().chat(meiKey).lines.map { it.mine })
        // Nothing to say: nothing sent.
        val n = server.inbox.values.sumOf { it.size }; assertNull(dan.friends.say(meiC(), "   ")); assertEquals(n, server.inbox.values.sumOf { it.size })
        // Long words cut.
        assertNull(dan.friends.say(meiC(), "x".repeat(SAY_MOST + 50))); assertEquals(SAY_MOST, dan.friends.book().chat(meiKey).last!!.text.length)
        // Removed: the chat goes on both sides.
        mei.friends.remove(danC()); dan.friends.take()
        assertTrue(dan.friends.book().chats.isEmpty()); assertTrue(mei.friends.book().chats.isEmpty())
    }

    /** What goes with a chat: replies, moments, reactions, read, writing; a planned party answered and called off; a series along. */
    @Test fun chatsMore() = runBlocking<Unit> {
        val server = Server(); val (dan, _) = person(server, "Dan"); val (mei, _) = person(server, "Mei")
        assertNull(dan.friends.claim("dan.k")); val (found, _) = mei.friends.find("dan.k")
        val meiKey = mei.friends.identity(make = true)!!.key
        assertNull(mei.friends.request(found!!)); assertNull(dan.friends.request(Someone(meiKey, null, null))); mei.friends.take(); dan.friends.take()
        val danC = { mei.friends.book().of(found.key)!! }; val meiC = { dan.friends.book().of(meiKey)!! }
        val fr = SentTitle("Frieren", "https://x/f", "src")
        // A moment, and a reply to it.
        assertNull(dan.friends.say(meiC(), "this part", fr, moment = Moment(1, 3, "Ep 3", "d3", 754_000))); mei.friends.take()
        val first = mei.friends.book().chat(found.key).lines.single(); assertEquals(754_000, first.moment!!.ms); assertEquals("d3", first.moment!!.data)
        assertNull(mei.friends.say(danC(), "omg", reply = first.id)); dan.friends.take()
        assertEquals(first.id, dan.friends.book().chat(meiKey).last!!.reply)
        // Writing: they see it a moment; read: they see it was.
        mei.friends.typing(found.key); withTimeout(3000) { while (server.inbox[found.key].orEmpty().isEmpty()) delay(5) }; dan.friends.take(); assertTrue(dan.friends.isTyping(meiKey))
        // Her answer read his: he sees it was. And read alone, when one comes she doesn't answer.
        assertTrue(dan.friends.book().chat(meiKey).seen >= first.at)
        assertNull(dan.friends.say(meiC(), "right?")); mei.friends.take(); val later = mei.friends.book().chat(found.key).last!!
        mei.friends.readChat(found.key); withTimeout(3000) { while (server.inbox[found.key].orEmpty().isEmpty()) delay(5) }; dan.friends.take()
        assertEquals(later.at, dan.friends.book().chat(meiKey).seen)
        // A reaction, and taken back.
        assertNull(mei.friends.react(found.key, first, "🔥")); dan.friends.take(); assertEquals("🔥", dan.friends.book().chat(meiKey).lines.first().theirReact)
        assertEquals("🔥", mei.friends.book().chat(found.key).lines.first().myReact)
        assertNull(mei.friends.react(found.key, mei.friends.book().chat(found.key).lines.first(), "🔥")); dan.friends.take(); assertNull(dan.friends.book().chat(meiKey).lines.first().theirReact)

        // Planned: asked in her chat; she answers Going; he hears it, and she sees who is going.
        val at = System.currentTimeMillis() + 3_600_000
        assertNull(dan.friends.plan(fr, at, listOf(meiC()))); val planId = dan.friends.plans().single().id
        mei.notice = null; mei.friends.take()
        val got = mei.friends.plans().single(); assertEquals(found.key, got.host); assertEquals(planId, mei.friends.book().chat(found.key).last!!.plan); assertTrue(mei.notice!!.startsWith("Dan plans Frieren"))
        assertNull(mei.friends.answer(got, Rsvp.Going)); dan.notice = null; dan.friends.take()
        assertEquals(Rsvp.Going, dan.friends.plans().single().answers[meiKey]); assertEquals("Mei is going to Frieren", dan.notice)
        mei.friends.take(); assertEquals(Rsvp.Going, mei.friends.plans().single().answers[meiKey]); assertEquals(Rsvp.Going, mei.friends.plans().single().mine)
        // Called off: she is told, and it goes from her plans.
        dan.friends.callOff(dan.friends.plans().single()); mei.notice = null; mei.friends.take()
        assertTrue(mei.friends.plans().isEmpty()); assertEquals("Dan called off Frieren", mei.notice)
        // Past (an hour since it began): no longer among those to come, though its card stays in the chat a while.
        val gone = System.currentTimeMillis() - 3_600_000
        assertNull(dan.friends.plan(fr, gone, listOf(meiC()))); mei.friends.take()
        assertTrue(dan.friends.plans().isEmpty()); assertTrue(mei.friends.plans().isEmpty())
        assertTrue(dan.friends.book().plans.values.any { it.at == gone }); assertTrue(mei.friends.book().plans.values.any { it.at == gone })

        // A series along: she is told, and it is on both sides; let go, on both.
        mei.notice = null; assertNull(dan.friends.watchAlong(meiC(), fr)); mei.friends.take()
        assertEquals(listOf(found.key), mei.friends.alongsOf("frieren ").map { it.friend }); assertEquals("Dan is watching Frieren along with you", mei.notice)
        assertEquals(1, dan.friends.alongsOf("Frieren").size)
        dan.friends.stopAlong(dan.friends.alongsOf("Frieren").single()); mei.friends.take(); assertTrue(mei.friends.alongsOf("Frieren").isEmpty())
    }

    /** What friends like that this profile hasn't: by how many, and how near their taste. */
    @Test fun picks() = runBlocking<Unit> {
        val server = Server(); val (dan, _) = person(server, "Dan")
        dan.toggleSaved(Title("Seen it", "u", "s"))
        dan.friends.change { b -> b.copy(contacts = listOf(
            Contact("a", Bond.Friend, shown = Shown(list = listOf(ShownTitle("Frieren"), ShownTitle("Seen it"), ShownTitle("Odd one")))),
            Contact("b", Bond.Friend, shown = Shown(recent = listOf(ShownWatch("Frieren"), ShownWatch("Dandadan")))),
            Contact("c", Bond.Blocked, shown = Shown(list = listOf(ShownTitle("Blocked pick")))))) }
        val p = dan.friends.picks()
        assertEquals("Frieren", p.first().first.name); assertEquals(listOf("a", "b"), p.first().second.map { it.key })
        assertTrue(p.none { it.first.name == "Seen it" || it.first.name == "Blocked pick" })
    }

    /** A chat syncs a message at a time: two devices adding to it keep both; the time read only goes forward. */
    @Test fun chatEntries() {
        val a = Contact("k1", Bond.Friend, "dan")
        val l1 = ChatLine("m1", true, 10, "hi"); val l2 = ChatLine("m2", false, 20, title = SentTitle("Frieren"))
        val book = FriendBook(contacts = listOf(a), chats = mapOf("k1" to Chat(listOf(l1, l2), read = 20)))
        val e = friendEntries("p", book)
        assertEquals(setOf(chatKey("p", "k1", "m1"), chatKey("p", "k1", "m2"), chatKey("p", "k1", "r")), e.keys.filter { it.startsWith("SLC|") }.toSet())
        assertEquals(book, FriendBook(contacts = listOf(a)).taking("p", e))
        // Another device's message, added to what is here; one gone ("").
        val other = FriendBook(contacts = listOf(a), chats = mapOf("k1" to Chat(listOf(ChatLine("m3", true, 15, "also")))))
        val both = book.taking("p", friendEntries("p", other).filterKeys { it.startsWith("SLC|") })
        assertEquals(listOf("m1", "m3", "m2"), both.chat("k1").lines.map { it.id }); assertEquals(20, both.chat("k1").read)
        assertEquals(listOf("m1", "m3"), both.taking("p", mapOf(chatKey("p", "k1", "m2") to "")).chat("k1").lines.map { it.id })
        // Only with friends; a backup's added to what is here.
        assertTrue(FriendBook(contacts = listOf(a.copy(bond = Bond.Blocked)), chats = book.chats).pruned().chats.isEmpty())
        assertEquals(listOf("m1", "m3", "m2"), book.merged(other).chat("k1").lines.map { it.id })
        // Plans and series along: one entry each, there and gone.
        val pl = Plan("p1", "", SentTitle("Frieren"), 99, listOf("k1"), mapOf("k1" to Rsvp.Maybe)); val al = WatchAlong("k1", SentTitle("Frieren"), "S1 E2", "S1 E4", 1, 4)
        val more = book.copy(plans = mapOf("p1" to pl), alongs = mapOf(al.id to al)); val e2 = friendEntries("p", more)
        assertTrue(planKey("p", "p1") in e2 && alongKey("p", al.id) in e2)
        assertEquals(more, FriendBook(contacts = listOf(a)).taking("p", e2))
        assertTrue(more.taking("p", mapOf(planKey("p", "p1") to "", alongKey("p", al.id) to "")).let { it.plans.isEmpty() && it.alongs.isEmpty() })
    }

    /** The links a code goes in. */
    @Test fun links() {
        assertEquals(Link(Gives.Friend, "482913"), parseLink("streamlah://friend?code=482913"))
        assertEquals(Link(Gives.Friend, "482913"), parseLink(FRIEND_LINK + "482913"))
        assertNull(parseLink("streamlah://friend?code=12"))
    }
}
