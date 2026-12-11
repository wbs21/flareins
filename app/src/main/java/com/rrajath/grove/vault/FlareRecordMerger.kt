package com.rrajath.grove.vault

import com.flareins.app.lan.RecordMerger
import com.flareins.engine.Engine
import com.rrajath.grove.accountfeature.account.AccountOrg
import com.rrajath.grove.checkinfeature.checkin.CheckinOrg
import com.rrajath.grove.coreorg.org.TaskRecordMerge
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gives LAN sync the record semantics for the Flare-owned libraries under
 * `FlareIns/`. Everything else keeps file-level conflict handling.
 *
 * Deleted task and accounting records are kept in a small synced journal next
 * to their library. The journal stops a peer that never saw the deletion from
 * re-adding the record on its first sync. Check-in projects use whole-file
 * tombstones instead.
 */
class FlareRecordMerger(
    flareDirName: String,
    private val now: () -> Long = System::currentTimeMillis,
    private val engineProvider: () -> Engine,
) : RecordMerger {
    private val tasksPrefix = "$flareDirName/${FlareVaultLayout.TASKS_DIR}/"
    private val checkinsPrefix = "$flareDirName/${FlareVaultLayout.CHECKINS_DIR}/"
    private val accountPrefix = "$flareDirName/${FlareVaultLayout.ACCOUNT_DIR}/"
    private val accountFile = "$accountPrefix${AccountOrg.FILE_NAME}"
    private val taskTombstones = "${tasksPrefix}sync-tombstones.json"
    private val accountTombstones = "${accountPrefix}sync-tombstones.json"

    override fun journalPaths(): List<String> = listOf(taskTombstones, accountTombstones)

    override fun handles(path: String): Boolean = when {
        path == taskTombstones || path == accountTombstones -> true
        path == accountFile -> true
        path.startsWith(tasksPrefix) -> path.endsWith(".org", ignoreCase = true)
        path.startsWith(checkinsPrefix) -> path.endsWith(".org", ignoreCase = true)
        else -> false
    }

    override fun merge(
        path: String,
        baseText: String?,
        aText: String,
        bText: String,
    ): String? = when {
        path == taskTombstones || path == accountTombstones ->
            mergeTombstones(aText, bText)
        path.startsWith(tasksPrefix) ->
            mergeTasks(baseText, aText, bText)
        path.startsWith(checkinsPrefix) -> CheckinOrg.mergeForSync(aText, bText)
        path == accountFile ->
            mergeAccount(baseText, aText, bText)
        else -> null
    }

    override fun collectTombstones(allPeersSyncedAt: Long, now: Long): Int {
        var removed = 0
        listOf(taskTombstones, accountTombstones).forEach { path ->
            val known = loadTombstones(path)
            if (known.isEmpty()) return@forEach
            val kept = known.filterValues { at ->
                now - at < RecordMerger.TOMBSTONE_GRACE_MS || allPeersSyncedAt < at
            }
            val dropped = known.size - kept.size
            if (dropped <= 0) return@forEach
            removed += dropped
            if (kept.isEmpty()) {
                runCatching { engineProvider().vault.remove(path) }
            } else {
                saveTombstones(path, kept)
            }
        }
        return removed
    }

    private fun mergeTasks(
        baseText: String?,
        aText: String,
        bText: String,
    ): String {
        val known = loadTombstones(taskTombstones)
        val merged = TaskRecordMerge.mergeForSync(baseText, aText, bText, known.keys).text
        recordNewDeletions(
            journal = taskTombstones,
            known = known,
            baseText = baseText,
            mergedText = merged,
            ids = TaskRecordMerge::recordIds,
        )
        return merged
    }

    private fun mergeAccount(
        baseText: String?,
        aText: String,
        bText: String,
    ): String {
        val known = loadTombstones(accountTombstones)
        val merged = AccountOrg.mergeForSyncText(baseText, aText, bText, known.keys)
        recordNewDeletions(
            journal = accountTombstones,
            known = known,
            baseText = baseText,
            mergedText = merged,
            ids = AccountOrg::recordIds,
        )
        return merged
    }

    private fun recordNewDeletions(
        journal: String,
        known: Map<String, Long>,
        baseText: String?,
        mergedText: String,
        ids: (String) -> Set<String>,
    ) {
        if (baseText.isNullOrBlank()) return
        val baseIds = ids(baseText)
        val mergedIds = ids(mergedText)
        val deleted = baseIds - mergedIds
        if (deleted.isEmpty()) return
        val at = now()
        val next = known.toMutableMap()
        deleted.forEach { id -> if (id !in next) next[id] = at }
        saveTombstones(journal, next)
    }

    private fun loadTombstones(path: String): Map<String, Long> {
        val engine = engineProvider()
        if (!engine.vault.exists(path)) return emptyMap()
        return parseTombstones(runCatching { engine.vault.read(path) }.getOrNull().orEmpty())
    }

    private fun saveTombstones(path: String, ids: Map<String, Long>) {
        if (ids.isEmpty()) return
        runCatching {
            engineProvider().vault.write(renderTombstones(ids), path)
        }
    }

    private fun mergeTombstones(aText: String, bText: String): String {
        val merged = parseTombstones(aText).toMutableMap()
        parseTombstones(bText).forEach { (id, at) ->
            merged[id] = maxOf(merged[id] ?: at, at)
        }
        return renderTombstones(merged)
    }

    private fun parseTombstones(text: String): Map<String, Long> {
        if (text.isBlank()) return emptyMap()
        return runCatching {
            val deleted = JSONObject(text).opt("deleted")
            val result = mutableMapOf<String, Long>()
            when (deleted) {
                is JSONArray -> {
                    // Version 1 journals were a plain id array.
                    for (index in 0 until deleted.length()) {
                        deleted.optString(index).takeIf { it.isNotEmpty() }?.let { result[it] = 0L }
                    }
                }
                is JSONObject -> {
                    deleted.keys().forEach { id ->
                        val value = deleted.opt(id)
                        val at = if (value is JSONObject) value.optLong("at", 0L) else deleted.optLong(id, 0L)
                        result[id] = at
                    }
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun renderTombstones(ids: Map<String, Long>): String {
        val deleted = JSONObject()
        ids.toSortedMap().forEach { (id, at) -> deleted.put(id, at) }
        return JSONObject()
            .put("format", 2)
            .put("deleted", deleted)
            .toString(2) + "\n"
    }
}
