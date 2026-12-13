package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Frames as the app goes: what the history already says (once per profile on each device), the seasons it is opened in,
 * the tips the server credits, and what that earns; a new rank is put on; the watch party hears of a frame got and sees what is worn.
 */
class FrameKeeper(private val store: Store) {
    private val saved get() = store.saved
    /** The rank just put on by itself, to be said on its card. */
    var putOn by mutableStateOf<String?>(null); private set
    /** When each profile's tips were last asked of the server. */
    private val tipsAsked = HashMap<String, Long>()

    /** The profile in use's look. */
    fun look(profile: String = saved.profile) = saved.looks[profile] ?: FrameLook()
    /** What [profile] has done, on all its devices. */
    fun facts(profile: String = saved.profile): FrameFacts {
        val mine = saved.tallies.filterKeys { it.substringBefore('|') == profile }.values
        return factsOf(mine, store.watchedMs(profile), store.friends.book(profile).contacts.count { it.bond == Bond.Friend }, role(profile),
            saved.ownKeys[profile]?.let { saved.given[it] }.orEmpty().toSet())
    }
    /** The team frame the server's list gives [profile], as last heard. */
    fun role(profile: String = saved.profile): String? = saved.ownKeys[profile]?.let { saved.team[it] }
    /** Whether [key] may wear the team frame [frame] (Founder, Moderator): any other frame may be worn by anyone. */
    fun mayWear(frame: String?, key: String?): Boolean = !isTeamFrame(frame) || (key != null && saved.team[key] == frame)
    /** The team list asked this run: until then, a team frame got isn't taken away. */
    private var teamHeard = false
    /** Got and not told of yet, in the order they are shown. */
    val untold: List<FrameKind> get() { val l = look(); return frameKinds.filter { it.id in l.earned && it.id !in l.seen } }

    /** As the app starts: the history read, today's season, and what that earns, before anything else is going on. */
    fun begin() { runCatching { here(); earn() } }
    /** Runs while the app does, each half minute after it started. */
    suspend fun run() {
        while (true) {
            delay(30_000)
            runCatching { turn() }
        }
    }

    /** What is done now: as [begin], and tips asked now and then; the party sees what is worn. */
    suspend fun turn() {
        here()
        tips()
        earn()
        store.party.wear(PartyLook(look().shownFrame, look().shownPicture))
    }

    /** The history read once (on each device, for each profile), and today's season. */
    private fun here() {
        val s = saved
        val here = s.here.ifEmpty { null }
        val mine = here?.let { s.tallies["${s.profile}|$it"] }
        if (mine?.read != true) {
            val got = tallyFromHistory(s.history, s.marks, store.watchedMs(s.profile))
            store.tally { it + got }
        }
        val today = localDay(store.platform.now())
        val y = civil(today).first
        val marks = seasonsOn(today).map { season -> season.mark(if (season.days(y).any { today in it }) y else y - 1) }
        if (marks.isNotEmpty() && !(mine?.seasons ?: emptySet()).containsAll(marks)) store.tally { it.copy(seasons = it.seasons + marks) }
    }

    /** The tips the server credits to the profile in use: asked a few times a day, or [now]. */
    suspend fun tips(now: Boolean = false) {
        val p = saved.profile; val t = store.platform.now()
        if (!now && t - (tipsAsked[p] ?: 0L) < 6 * 3_600_000L) return
        val me = store.friends.identity(p) ?: return
        tipsAsked[p] = t
        // The team too: who wears Founder and Moderator, and this profile's key, kept for checking frames without the network;
        // and the frames given by hand, which earn() adds to what was got.
        store.friends.team()?.let { (team, given) -> store.keepTeam(team, p, me.key, given); teamHeard = true }
        val n = store.friends.tips(p) ?: return
        if (n > facts(p).tips) store.tally { it.copy(tips = maxOf(it.tips, n)) }
    }

    /** What the profile in use has earned and hadn't: kept, with when; a higher rank put on; the party told. */
    fun earn() {
        val l = look(); val f = facts()
        // A team frame no longer given (the server's list heard this run) goes, and comes off.
        val gone = if (teamHeard) l.earned.keys.filter { isTeamFrame(it) && f.team != it } else emptyList()
        if (gone.isNotEmpty()) store.look { it.copy(earned = it.earned - gone.toSet(), frame = if (it.frame in gone) null else it.frame, at = if (it.frame in gone) store.platform.now() else it.at) }
        val now = earnedBy(f).filter { it !in look().earned }
        if (now.isEmpty()) return
        val at = store.platform.now()
        val best = now.filter { rankOf(it) >= 0 }.maxByOrNull { rankOf(it) }
        // A team frame goes on as it is given; a new rank goes on, unless the person chose none, or wears a frame that isn't a rank.
        val wear = now.firstOrNull { isTeamFrame(it) } ?: best?.takeIf { l.frame == null || rankOf(l.frame) in 0 until rankOf(it) }
        store.look { it.copy(earned = it.earned + now.associateWith { at }, frame = wear ?: it.frame, at = if (wear != null) at else it.at) }
        if (wear != null) putOn = wear
        // The party hears of a frame got, never of a team frame (nobody gets one by doing anything).
        if (store.party.active) for (id in now) if (!isTeamFrame(id)) store.party.earned(id)
    }

    /** [l] as a watch party in room [code] is told it: a team frame with the profile's key and its signature, for the party server to check. */
    suspend fun proven(code: String, l: PartyLook): PartyLook {
        if (!isTeamFrame(l.frame)) return l
        val me = store.friends.identity(saved.profile) ?: return l.copy(frame = null)
        return l.copy(key = me.key, proof = me.sign("streamlah-team|$code|${l.frame}"))
    }
    /** [frame] worn ("" for none); [picture] worn in place of the profile's picture (null for its own). */
    fun wear(frame: String) { store.look { it.copy(frame = frame, at = store.platform.now()) }; if (putOn != null && putOn != frame) putOn = null; shown() }
    fun wearPicture(picture: String?) { store.look { it.copy(picture = picture, at = store.platform.now()) }; shown() }
    private fun shown() = store.party.wear(PartyLook(look().shownFrame, look().shownPicture))
    /** The Frames page looked at: nothing got so far is new. */
    fun opened() = store.look { it.copy(opened = maxOf(it.opened, store.platform.now())) }
    /** The card told of [ids]. */
    fun told(ids: Collection<String>) { store.look { it.copy(seen = it.seen + ids) }; if (putOn in ids) putOn = null }
}
