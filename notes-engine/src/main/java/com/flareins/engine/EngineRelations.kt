package com.flareins.engine

/** Read-only graph and relation projections over the derived index. */
internal class EngineRelations(private val engine: Engine) {
    private val index get() = engine.indexStore
    private val vault get() = engine.vault

    fun orphanPages(scope: Scope): List<NoteSummary> = engine.withEngineLock {
        val stats = pageRelationStats(scope)
        engine.queryNotes(NoteQuery(limit = 500), scope)
            .filter { it.path.startsWith("${vault.config.pagesDirectory}/") }
            .filter { stats[it.path]?.first == 0 && stats[it.path]?.second == 0 }
    }

    fun pageRelations(scope: Scope): List<PageRelationStats> = engine.withEngineLock {
        val pages = index.notePaths("${vault.config.pagesDirectory}/") { scope.canRead(it) }
        val stats = pageRelationStats(scope)
        pages.map { (path, title) ->
            val counts = stats.getValue(path)
            PageRelationStats(
                path = path,
                title = title,
                incoming = counts.first,
                outgoing = counts.second,
                broken = counts.third,
            )
        }.sortedWith(compareByDescending<PageRelationStats> { it.incoming }.thenBy { it.path })
    }

    fun allTags(scope: Scope): List<String> =
        engine.withEngineLock { index.allTags { scope.canRead(it) } }

    private fun pageRelationStats(scope: Scope): Map<String, Triple<Int, Int, Int>> {
        val prefix = "${vault.config.pagesDirectory}/"
        val pages = index.notePaths(prefix) { scope.canRead(it) }.toMap()
        val incoming = mutableMapOf<String, Int>()
        val outgoing = mutableMapOf<String, Int>()
        val broken = mutableMapOf<String, Int>()
        for (ref in index.allRefs { scope.canRead(it) }) {
            val target = LinkRef.resolve(ref.targetPage)
            if (target in pages) incoming[target] = (incoming[target] ?: 0) + 1
            if (ref.sourcePath !in pages) continue
            val name = ref.targetPage.substringAfterLast('/')
            if (name.endsWith(".md") || !name.contains(".")) {
                outgoing[ref.sourcePath] = (outgoing[ref.sourcePath] ?: 0) + 1
                if (ref.dangling) broken[ref.sourcePath] = (broken[ref.sourcePath] ?: 0) + 1
            }
        }
        return pages.keys.associateWith {
            Triple(incoming[it] ?: 0, outgoing[it] ?: 0, broken[it] ?: 0)
        }
    }
}
