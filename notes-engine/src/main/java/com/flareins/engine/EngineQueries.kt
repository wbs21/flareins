package com.flareins.engine

/** Read-only query surface backed by the rebuildable index. */
internal class EngineQueries(private val engine: Engine) {
    private val index get() = engine.indexStore

    fun queryNotes(query: NoteQuery, scope: Scope): List<NoteSummary> =
        engine.withEngineLock { index.noteSummaries(query) { scope.canRead(it) } }

    fun queryBlocks(query: BlockQuery, scope: Scope): List<BlockSummary> =
        engine.withEngineLock { index.blockSummaries(query) { scope.canRead(it) } }

    fun searchText(text: String, scope: Scope, limit: Int): List<SearchHit> =
        engine.withEngineLock { index.search(text, { scope.canRead(it) }, scope.readPrefixes, limit) }

    fun backlinks(page: String, scope: Scope): List<LinkRef> =
        engine.withEngineLock { index.backlinks(page) { scope.canRead(it) } }

    fun backlinkContexts(page: String, scope: Scope): List<BacklinkContext> {
        val blockCache = mutableMapOf<String, List<BlockSummary>>()
        return backlinks(page, scope)
            .distinctBy { it.sourcePath to it.sourceBlockID }
            .map { ref ->
                val blocks = blockCache.getOrPut(ref.sourcePath) {
                    queryBlocks(BlockQuery(path = ref.sourcePath, limit = 500), scope)
                }
                val snippet = blocks.firstOrNull { it.blockID == ref.sourceBlockID }
                    ?.text
                    ?.replace('\n', ' ')
                    ?.trim()
                    ?.take(240)
                    .orEmpty()
                BacklinkContext(ref, snippet)
            }
    }

    fun outboundLinks(path: String, scope: Scope): List<LinkRef> =
        engine.withEngineLock { index.outboundLinks(path) { scope.canRead(it) } }

    fun assets(linkedFrom: String?, scope: Scope): List<AssetRecord> =
        engine.withEngineLock { index.assets(linkedFrom) }.filter { scope.canRead(it.path) }

    fun assetReferencedElsewhere(assetPath: String, excluding: String, scope: Scope): Boolean =
        engine.withEngineLock {
            index.assetReferencedElsewhere(assetPath, excluding) { scope.canRead(it) }
        }
}
