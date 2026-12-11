package com.rrajath.grove.checkinfeature.checkin

import com.rrajath.grove.coreorg.vault.FileStore
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.flareins.record.CheckinOrg
import com.flareins.record.CheckinProject

/**
 * File-backed check-in projects: one `.org` per project under `checkins/`.
 *
 * [mutex] defaults to the store's vault-wide write gate when the host shares
 * one (so check-ins cannot race LAN sync or FlareIns' task writes), falling back
 * to the process-wide per-feature lock for standalone stores.
 */
class CheckinRepository(
    private val store: FileStore,
    private val mutex: Mutex = store.writeMutex ?: sharedMutex,
) {

    suspend fun list(): List<CheckinProject> = mutex.withLock { listUnlocked() }

    suspend fun get(fileName: String): CheckinProject? = mutex.withLock { getUnlocked(fileName) }

    private suspend fun listUnlocked(): List<CheckinProject> {
        val projects = mutableListOf<CheckinProject>()
        for (entry in store.listDir("")) {
            val name = entry.name
            if (!name.endsWith(".org", ignoreCase = true) || name.startsWith(".")) continue
            projects += CheckinOrg.parse(name, read(name))
        }
        return projects.sortedWith(
            compareBy<CheckinProject> { it.order }.thenBy { it.title.lowercase() },
        )
    }

    private suspend fun getUnlocked(fileName: String): CheckinProject? {
        if (!store.exists(fileName)) return null
        return CheckinOrg.parse(fileName, read(fileName))
    }

    suspend fun create(title: String, description: String): String = mutex.withLock {
        // i18n: fallback title only; the UI disables creating an empty name
        val cleanTitle = title.trim().ifEmpty { "Checkin" }
        val base = sanitize(cleanTitle)
        var name = "$base.org"
        var suffix = 2
        while (store.exists(name)) {
            name = "$base-$suffix.org"
            suffix++
        }
        val order = (listUnlocked().maxOfOrNull { it.order } ?: 0) + 1
        val project = CheckinProject(
            fileName = name,
            title = cleanTitle,
            description = description.trim(),
            order = order,
            archived = false,
            dates = emptyList(),
        )
        if (!store.exists(name)) store.create(name)
        store.write(name, CheckinOrg.render(project))
        name
    }

    suspend fun update(fileName: String, title: String, description: String) = mutex.withLock {
        val project = getUnlocked(fileName) ?: return@withLock
        store.write(
            fileName,
            CheckinOrg.render(
                project.copy(
                    title = title.trim().ifEmpty { project.title },
                    description = description.trim(),
                ),
            ),
        )
    }

    suspend fun setArchived(fileName: String, archived: Boolean) = mutex.withLock {
        val project = getUnlocked(fileName) ?: return@withLock
        store.write(fileName, CheckinOrg.render(project.copy(archived = archived)))
    }

    suspend fun delete(fileName: String) = mutex.withLock {
        store.delete(fileName)
    }

    suspend fun addCheckin(fileName: String, date: LocalDate) = mutex.withLock {
        val project = getUnlocked(fileName) ?: return@withLock
        store.write(
            fileName,
            CheckinOrg.render(project.copy(dates = (project.dates + date).sortedDescending())),
        )
    }

    /** Removes up to [count] occurrences of [date]. */
    suspend fun removeCheckin(fileName: String, date: LocalDate, count: Int = 1) = mutex.withLock {
        val project = getUnlocked(fileName) ?: return@withLock
        val dates = project.dates.toMutableList()
        repeat(count.coerceAtLeast(1)) { dates.remove(date) }
        store.write(fileName, CheckinOrg.render(project.copy(dates = dates)))
    }

    /** Moves an active project one slot up/down in the manual order. */
    suspend fun move(fileName: String, delta: Int) = mutex.withLock {
        // Archived projects have their own section, so they must not take a
        // slot in the active list's ordering.
        val projects = listUnlocked().filterNot { it.archived }.toMutableList()
        val index = projects.indexOfFirst { it.fileName == fileName }
        if (index < 0) return
        val target = (index + delta).coerceIn(0, projects.lastIndex)
        if (target == index) return
        val moved = projects.removeAt(index)
        projects.add(target, moved)
        projects.forEachIndexed { i, project ->
            if (project.order != i + 1) {
                store.write(
                    project.fileName,
                    CheckinOrg.render(project.copy(order = i + 1)),
                )
            }
        }
    }

    private suspend fun read(name: String): String = runCatching { store.read(name) }
        .getOrElse {
            runCatching { store.openInput(name).use { it.readBytes().toString(Charsets.UTF_8) } }
                .getOrDefault("")
        }

    private companion object {
        /** Shared across standalone repositories so edits to one file serialize. */
        val sharedMutex = Mutex()
    }

    private fun sanitize(title: String): String {
        val cleaned = title
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "-")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .take(60)
            .trim()
        // i18n: fallback file name only; the UI disables creating an empty name
        return cleaned.ifEmpty { "Checkin" }
    }
}
