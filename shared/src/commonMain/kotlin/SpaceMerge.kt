package com.streamlah

/*
 * A private space open on two devices at once. Each seals it whole as it locks, and the newest goes to the others: so the one
 * locked last undid all the other had changed meanwhile (its titles, its settings, how it opens), as the owner found when a way
 * of opening chosen on the phone came back as it was from a Mac that had it open. Now a device locking it looks for a copy
 * sealed elsewhere since it opened it, and puts the two together: what each changed since then is kept, each title and each
 * setting from where it was changed, and both where both changed it, the one changed here winning (history: the latest watched).
 */

/** [mine] or [theirs], whichever was changed from [base]; mine where both were. */
fun <T> merged(base: T, mine: T, theirs: T): T = if (mine == base) theirs else mine

/**
 * A list put together item by item, by [key]: what this device added or changed, what the other did; one taken away on either
 * goes, unless the other changed it meanwhile. Theirs that are new here come first (lists here are newest first), then this
 * device's in its order. [both] chooses where both changed one.
 */
fun <T, K> mergedList(base: List<T>, mine: List<T>, theirs: List<T>, key: (T) -> K, both: (T, T) -> T = { m, _ -> m }): List<T> {
    val was = base.associateBy(key); val here = mine.associateBy(key); val there = theirs.associateBy(key)
    val out = LinkedHashMap<K, T>()
    for (t in theirs) { val k = key(t); if (k !in here && (k !in was || was[k] != t)) out.getOrPut(k) { t } }
    for (m in mine) {
        val k = key(m); val b = was[k]; val t = there[k]
        when {
            // Not changed here: as it is there, or gone where it was taken away there.
            b != null && m == b -> if (t != null) out.getOrPut(k) { t }
            // Changed here and there.
            b != null && t != null && t != b -> out.getOrPut(k) { both(m, t) }
            b == null && t != null && t != m -> out.getOrPut(k) { both(m, t) }
            else -> out.getOrPut(k) { m }
        }
    }
    return out.values.toList()
}

/** A map put together key by key, as [merged]: a key taken away on one goes, unless the other changed it. */
fun <K, V> mergedMap(base: Map<K, V>, mine: Map<K, V>, theirs: Map<K, V>, value: (V?, V?, V?) -> V? = { b, m, t -> merged(b, m, t) }): Map<K, V> {
    val out = LinkedHashMap<K, V>()
    for (k in mine.keys + theirs.keys) value(base[k], mine[k], theirs[k])?.let { out[k] = it }
    return out
}

fun <T> mergedSet(base: Set<T>, mine: Set<T>, theirs: Set<T>): Set<T> = (mine + theirs).filter { it !in base || (it in mine && it in theirs) }.toSet()

fun Shelf.mergedWith(base: Shelf, theirs: Shelf) = Shelf(
    library = mergedList(base.library, library, theirs.library, { it.key }),
    history = mergedList(base.history, history, theirs.history, { it.title.key }) { m, t -> if (t.at > m.at) t else m }.sortedByDescending { it.at },
    marks = mergedMap(base.marks, marks, theirs.marks) { b, m, t -> if (m != null && t != null) mergedMap(b.orEmpty(), m, t) else merged(b, m, t) },
    searches = mergedList(base.searches, searches, theirs.searches, { it }),
    collections = mergedList(base.collections, collections, theirs.collections, { it.id }) { m, t ->
        val b = base.collections.firstOrNull { it.id == m.id }
        if (b == null) m else m.copy(name = merged(b.name, m.name, t.name), items = mergedList(b.items, m.items, t.items, { it.key }), order = merged(b.order, m.order, t.order),
            hidden = merged(b.hidden, m.hidden, t.hidden), away = merged(b.away, m.away, t.away), place = merged(b.place, m.place, t.place))
    },
    music = merged(base.music, music, theirs.music),
    plans = mergedList(base.plans, plans, theirs.plans, { it.id }),
)

fun Kit.mergedWith(base: Kit, theirs: Kit) = Kit(
    repos = mergedList(base.repos, repos, theirs.repos, { it.url }),
    installed = mergedList(base.installed, installed, theirs.installed, { it.key }),
    addons = mergedList(base.addons, addons, theirs.addons, { it.base }),
    nuvio = mergedList(base.nuvio, nuvio, theirs.nuvio, { it.url }),
    currentSource = merged(base.currentSource, currentSource, theirs.currentSource),
    categorised = mergedSet(base.categorised, categorised, theirs.categorised),
)

/** What the space held as this device opened it ([base]), as it holds now here, and as another device sealed it since. */
fun SpaceData.mergedWith(base: SpaceData, theirs: SpaceData) = SpaceData(
    shelf = shelf.mergedWith(base.shelf, theirs.shelf),
    kit = kit.mergedWith(base.kit, theirs.kit),
    lockAfter = merged(base.lockAfter, lockAfter, theirs.lockAfter),
    kept = kept || theirs.kept,
    pauseAway = merged(base.pauseAway, pauseAway, theirs.pauseAway),
    settings = mergedMap(base.settings, settings, theirs.settings) { b, m, t -> if (m != null && t != null) mergedMap(b.orEmpty(), m, t) else merged(b, m, t) },
    mangaSettings = mergedMap(base.mangaSettings, mangaSettings, theirs.mangaSettings) { b, m, t -> if (m != null && t != null) mergedMap(b.orEmpty(), m, t) else merged(b, m, t) },
    // One drop box: the first made. Two devices that each made one keep this one's; what was left in the other's waits there.
    box = box ?: theirs.box,
    sites = mergedList(base.sites, sites, theirs.sites, { it.id }),
    marks = mergedList(base.marks, marks, theirs.marks, { it.url }),
    terms = mergedMap(base.terms, terms, theirs.terms) { b, m, t -> merged(b, m, t) },
    books = mergedMap(base.books, books, theirs.books),
    // Who is asked and where go together: an address is of the one it was written for.
    own = merged(base.own.dns to base.own.dnsUrl, own.dns to own.dnsUrl, theirs.own.dns to theirs.own.dnsUrl).let { (dns, url) -> SpaceOwn(merged(base.own.speed, own.speed, theirs.own.speed), dns, url, merged(base.own.bringNsfw, own.bringNsfw, theirs.own.bringNsfw), merged(base.own.lockWithScreen, own.lockWithScreen, theirs.own.lockWithScreen)) },
)
