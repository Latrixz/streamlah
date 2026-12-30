package com.streamlah

/**
 * Which list each extension is of, worked out once for each state of what is installed: Rebecca's 2,500 from 60 lists (Discord) were
 * gone through again for every list and every row Extensions drew, many times over, and the window stood still for seconds.
 */
internal class ExtensionIndex(val installed: List<Installed>, val repos: List<Repo>) {
    /** By the list's address. One from before lists were kept apart counts for the first list that has it. */
    private val byRepo: Map<String, List<Installed>> by lazy {
        val firstWith by lazy { HashMap<String, String>().also { m -> for (r in repos) for (p in r.plugins) if (p.internalName !in m) m[p.internalName] = r.url } }
        val out = HashMap<String, ArrayList<Installed>>()
        for (i in installed) (i.repo ?: firstWith[i.info.internalName])?.let { out.getOrPut(it) { ArrayList() }.add(i) }
        out
    }
    /** Each list's extensions by name, for the lists that are here as they are here. */
    private val plugins: Map<String, Lazy<Map<String, List<PluginInfo>>>> = repos.associate { r -> r.url to lazy { r.plugins.groupBy { it.internalName } } }
    private val lists = repos.associateBy { it.url }
    /** The name of the first list each extension is of, by its key. */
    private val names: Map<String, String> by lazy { HashMap<String, String>().also { m -> for (r in repos) for (i in of(r.url)) if (i.key !in m) m[i.key] = r.name } }

    fun of(url: String): List<Installed> = byRepo[url].orEmpty()
    fun listName(i: Installed): String? = names[i.key]
    /** What [repo] has that is newer than [i]. A list read anew, not yet kept, is looked through itself. */
    fun newer(i: Installed, repo: Repo): PluginInfo? {
        val all = if (lists[repo.url]?.plugins === repo.plugins) plugins.getValue(repo.url).value[i.info.internalName].orEmpty() else repo.plugins
        return all.firstOrNull { it.internalName == i.info.internalName && it.version > i.info.version && it.status != 0 }
    }
    val updates: Int by lazy { repos.sumOf { r -> of(r.url).count { newer(it, r) != null } } }
}
