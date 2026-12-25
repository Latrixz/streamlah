package com.streamlah

/**
 * How a planner's Next to watch is kept sorted ([OwnList.sort]): chosen, the whole list is put in that order and titles added later fall into
 * place; a title held and moved stays where it was put (the person's order, [OwnList.order]) and the rest keep sorting around it. Chosen
 * again, the order starts over. Shuffle keeps its draw ([seed]): drawn again only when chosen again.
 */
enum class PlanSort(val word: String) {
    Az("A to Z"), Za("Z to A"), Watched("Recently watched"), Closest("Closest to done"), NewOut("New episode out"), Added("Last saved"), First("First saved"),
    YearNew("Newest year first"), YearOld("Oldest year first"), Score("Highest score"), Shuffle("Shuffle");
    val label get() = tr(word)
    /** As it is kept and synced: its name, so never renamed. */
    val id get() = name.lowercase()
    companion object {
        /** The sort a planner keeps ("shuffle:<seed>" is Shuffle's), or null for the person's own order alone. */
        fun of(kept: String?): PlanSort? = kept?.substringBefore(':')?.let { k -> entries.firstOrNull { it.id == k } }
        fun seed(kept: String?): String = kept?.substringAfter(':', "").orEmpty()
    }
}

/** What a planner's titles are sorted by, beyond themselves: where each was left, whether a new episode is out (and when), episodes left. */
class PlanFacts(val progress: (Title) -> Progress?, val newOut: (Title) -> Long?, val left: (Title) -> Int?)

/**
 * [titles] (newest saved first) in [kept]'s sort; with [order] (md5s of keys, as the person moved them) those keep their places and the rest
 * fall in where the sort puts them. No sort: the person's order, then the rest as they come.
 */
fun planSorted(titles: List<Title>, kept: String?, order: List<String>, facts: PlanFacts): List<Title> {
    val sort = PlanSort.of(kept)
    val all = if (sort == null) titles else byPlanSort(titles, sort, PlanSort.seed(kept), facts)
    if (order.isEmpty()) return all
    val at = HashMap<String, Int>(order.size * 2).apply { order.forEachIndexed { i, k -> put(k, i) } }
    val keys = all.associateWith { md5(it.key) }
    val (put, rest) = all.partition { keys[it] in at }
    val placed = put.sortedBy { at[keys[it]] }
    if (sort == null || rest.isEmpty()) return placed + rest
    // Each new one goes just after the last of those already there that the sort puts before it (first, where none is).
    val rank = HashMap<String, Int>(all.size * 2).apply { all.forEachIndexed { i, t -> put(t.key, i) } }
    val out = ArrayList<Title>(all.size); out.addAll(placed)
    for (t in rest) { val r = rank.getValue(t.key); out.add(out.indexOfLast { rank.getValue(it.key) < r } + 1, t) }
    return out
}

/** [titles] (newest saved first) in [sort]'s order; ties as they came. */
fun byPlanSort(titles: List<Title>, sort: PlanSort, seed: String, facts: PlanFacts): List<Title> = when (sort) {
    PlanSort.Az -> titles.sortedWith(compareBy(::nameKey))
    PlanSort.Za -> titles.sortedWith(compareByDescending(::nameKey))
    PlanSort.Added -> titles
    PlanSort.First -> titles.asReversed()
    // Partway first, the last watched first; then the rest as saved.
    PlanSort.Watched -> { val at = titles.associateWith { facts.progress(it)?.at }; titles.sortedWith(compareBy<Title> { at[it] == null }.thenByDescending { at[it] ?: 0L }) }
    // Started with fewest episodes left first; started where that isn't known yet, the last watched first; then those not started.
    PlanSort.Closest -> { val at = titles.associateWith { facts.progress(it)?.at }; val left = titles.associateWith { if (at[it] != null) facts.left(it) else null }
        titles.sortedWith(compareBy<Title> { if (at[it] == null) 2 else if (left[it] == null) 1 else 0 }.thenBy { left[it] ?: 0 }.thenByDescending { at[it] ?: 0L }) }
    // Those with an episode out lately, the latest first; then the rest as saved.
    PlanSort.NewOut -> { val out = titles.associateWith { facts.newOut(it) }; titles.sortedWith(compareBy<Title> { out[it] == null }.thenByDescending { out[it] ?: 0L }) }
    PlanSort.YearNew -> titles.sortedWith(compareBy<Title> { it.year == null }.thenByDescending { it.year ?: 0 })
    PlanSort.YearOld -> titles.sortedWith(compareBy<Title> { it.year == null }.thenBy { it.year ?: 0 })
    PlanSort.Score -> titles.sortedWith(compareBy<Title> { it.score == null }.thenByDescending { it.score ?: 0.0 })
    PlanSort.Shuffle -> titles.sortedBy { md5(seed + it.key) }
}

/** A name as A to Z goes: its case and a leading "The" or "A" not counted, nor marks before its first letter. */
private fun nameKey(t: Title): String = t.name.trim().lowercase().removePrefix("the ").removePrefix("a ").trimStart { !it.isLetterOrDigit() }
