package com.rrajath.grove.coredata.data

import com.rrajath.grove.coreorg.index.OutlineHeading
import com.rrajath.grove.coreorg.index.OutlineNotebook
import com.rrajath.grove.coreorg.index.OutlineSnapshot
import androidx.room.InvalidationTracker
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Process-wide cache of every notebook row plus every heading outline row:
 * what the link picker, the refile/location pickers and the auto-link
 * suggester all build their vault-wide indexes from. Without it each picker
 * open re-ran [IndexDao.notebooks] + [IndexDao.allHeadingOutlines] and rebuilt
 * the same index, though the rows change only when the index does.
 *
 * Kept current by a Room [InvalidationTracker] observer on `notes` and
 * `notebooks` ([observer], registered in [GroveDatabase]'s builder). Room
 * delivers that notification asynchronously after a write commits, so a read
 * racing a write can briefly see the previous snapshot, the same staleness a
 * picker opened just before a reindex always had. Dropping the snapshot is
 * O(1), so a full reindex's per-file invalidations need no debounce: the next
 * read after the burst reloads once.
 */
class HeadingOutlineCache(private val dao: IndexDao) {

    /**
     * One consistent read of both tables. [derived] memoizes indexes built from
     * it, so a picker reopened with no index change reuses the built list too.
     */
    class Snapshot(
        val notebooks: List<NotebookEntity>,
        /** Ordered by (fileName, lineIndex), as [IndexDao.allHeadingOutlines] returns them. */
        val headings: List<NoteOutlineRow>,
    ) {
        /**
         * The UI-facing wrapper for this snapshot. Built lazily and held here so
         * repeated [outlineSnapshot] calls return the same instance and its
         * `derived` memo survives until the index is invalidated.
         */
        val outline: OutlineSnapshot by lazy {
            OutlineSnapshot(
                notebooks = notebooks.map { OutlineNotebook(it.fileName, it.title, it.noteCount) },
                headings = headings.map { OutlineHeading(it.fileName, it.lineIndex, it.level, it.title, it.orgId) },
            )
        }

        private val memo = ConcurrentHashMap<Any, Any>()

        /** [build] once per [key] for this snapshot (two racing first calls may both build; one result wins). */
        @Suppress("UNCHECKED_CAST")
        fun <T : Any> derived(key: Any, build: (Snapshot) -> T): T =
            memo[key] as T? ?: build(this).let { memo.putIfAbsent(key, it) as T? ?: it }
    }

    @Volatile
    private var cached: Snapshot? = null

    // Bumped on every invalidation, so a load that overlapped one isn't cached.
    private val generation = AtomicLong()
    private val loadMutex = Mutex()

    val observer: InvalidationTracker.Observer = object : InvalidationTracker.Observer(TABLES) {
        override fun onInvalidated(tables: Set<String>) = invalidate()
    }

    fun invalidate() {
        generation.incrementAndGet()
        cached = null
        cachedKeyCounts = null
    }

    @Volatile
    private var cachedKeyCounts: Map<String, Int>? = null

    /**
     * How many property drawers across the vault use each key, for the editor's
     * property-key suggestions ([countPropertyKeys]).
     * Cached alongside [snapshot] and dropped by the same invalidation, but loaded
     * separately: most snapshot readers never need it. Counting is CPU work over
     * one row per drawer (10k+ in a roam vault), so it runs on Default, never on
     * the caller's (usually Main) thread.
     */
    suspend fun propertyKeyCounts(): Map<String, Int> {
        cachedKeyCounts?.let { return it }
        val gen = generation.get()
        val rows = dao.allPropertyKeys()
        val loaded = withContext(Dispatchers.Default) { countPropertyKeys(rows) }
        if (generation.get() == gen) cachedKeyCounts = loaded
        return loaded
    }

    suspend fun snapshot(): Snapshot {
        cached?.let { return it }
        // Concurrent cold reads (e.g. two pickers' loaders) share one query.
        return loadMutex.withLock {
            cached ?: run {
                val gen = generation.get()
                val loaded = Snapshot(dao.notebooks(), dao.allHeadingOutlines())
                if (generation.get() == gen) cached = loaded
                loaded
            }
        }
    }

    /**
     * UI-facing view of [snapshot]. Kept here, next to the Room rows, so
     * `:org-editor-ui` and `:task-editor` never need a compile dependency on
     * `:core-data` (and therefore on Room).
     */
    suspend fun outlineSnapshot(): OutlineSnapshot = snapshot().outline

    private companion object {
        val TABLES = arrayOf("notes", "notebooks")
    }
}
