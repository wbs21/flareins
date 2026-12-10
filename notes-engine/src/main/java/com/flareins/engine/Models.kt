package com.flareins.engine

import java.time.LocalDate

/** Cheap file signature used for lazy external-change detection (mtime + size). */
data class FileSignature(val mtimeMs: Long, val size: Long) {
    val text: String get() = "$mtimeMs:$size"

    companion object {
        fun parse(text: String): FileSignature? {
            val parts = text.split(":", limit = 2)
            if (parts.size != 2) return null
            val mtime = parts[0].toLongOrNull() ?: return null
            val size = parts[1].toLongOrNull() ?: return null
            return FileSignature(mtime, size)
        }
    }
}

enum class TaskState(val raw: Int) {
    NONE(-1),
    TODO(0),
    DONE(1),
    DOING(2),
    WAITING(3),
    CANCELED(4);

    companion object {
        fun fromRaw(raw: Int): TaskState = entries.firstOrNull { it.raw == raw } ?: NONE
    }
}

enum class TaskPriority(val raw: Int, val marker: String) {
    NONE(0, ""),
    LOW(1, "low"),
    MEDIUM(2, "medium"),
    HIGH(3, "high");

    companion object {
        fun fromRaw(raw: Int): TaskPriority = entries.firstOrNull { it.raw == raw } ?: NONE
        fun fromMarker(value: String?): TaskPriority =
            entries.firstOrNull { it.marker.equals(value, ignoreCase = true) } ?: NONE
    }
}

enum class TaskRepeat(val raw: Int, val marker: String) {
    NONE(0, ""),
    DAILY(1, "daily"),
    WEEKLY(2, "weekly"),
    MONTHLY(3, "monthly");

    fun nextDate(date: LocalDate): LocalDate = when (this) {
        NONE -> date
        DAILY -> date.plusDays(1)
        WEEKLY -> date.plusWeeks(1)
        MONTHLY -> date.plusMonths(1)
    }

    companion object {
        fun fromRaw(raw: Int): TaskRepeat = entries.firstOrNull { it.raw == raw } ?: NONE
        fun fromMarker(value: String?): TaskRepeat =
            entries.firstOrNull { it.marker.equals(value, ignoreCase = true) } ?: NONE
    }
}

enum class LinkKind(val raw: String) {
    WIKI("wiki"),
    EMBED("embed"),
    BLOCK("block"),
    HEADING("heading");

    companion object {
        fun fromRaw(raw: String?): LinkKind = entries.firstOrNull { it.raw == raw } ?: WIKI
    }
}

/** Page-level projection from the derived index. */
data class NoteSummary(
    val path: String,
    val title: String?,
    val tags: List<String>,
    val deleted: Boolean,
    /** First body lines for list previews; derived from the index, never stored in Markdown. */
    val preview: String = "",
    val created: String? = null,
    val updatedAt: Long = 0L,
    /** First local image target, for the Notes list thumbnail. */
    val firstImage: String? = null,
    /** Frontmatter `aliases`, indexed so wiki-link resolution needs no file reads. */
    val aliases: List<String> = emptyList(),
    /** Frontmatter `title`, which may differ from the body H1 in [title]. */
    val frontmatterTitle: String? = null,
) {
    val id: String get() = path
    val isExcalidraw: Boolean get() = path.endsWith(".excalidraw.md", ignoreCase = true)
}

enum class NoteSort(val raw: String) {
    UPDATED("updated"),
    CREATED("created"),
    PATH("path");
}

/** Filter + pagination. `sort` is allow-listed so no caller SQL can reach the database. */
data class NoteQuery(
    val tag: String? = null,
    val pathPrefix: String? = null,
    val includeDeleted: Boolean = false,
    val sort: NoteSort = NoteSort.UPDATED,
    val ascending: Boolean = false,
    val limit: Int = 50,
    val offset: Int = 0,
) {
    val safeLimit: Int get() = limit.coerceIn(1, 500)
    val safeOffset: Int get() = offset.coerceAtLeast(0)
}

/** Block-level projection: search and pagination operate at this granularity. */
data class BlockSummary(
    val blockID: String,
    val path: String,
    val line: Int,
    val indent: Int,
    val text: String,
    val taskState: TaskState,
    val tags: List<String>,
    val scheduled: String? = null,
    val isOutline: Boolean = true,
    val priority: TaskPriority = TaskPriority.NONE,
    val repeat: TaskRepeat = TaskRepeat.NONE,
    val reminderTime: String? = null,
    val isCode: Boolean = false,
    val codeLanguage: String? = null,
) {
    val id: String get() = "$path#$blockID"

    /** True when the Markdown line carries a persisted Obsidian `^id`. */
    val hasExplicitID: Boolean
        get() = !blockID.startsWith("auto-") &&
            !blockID.startsWith("plain-") &&
            !blockID.startsWith("code-")

    /** Blocks that participate in block-first UI (tasks, references, structured inserts). */
    val isExplicitBlock: Boolean
        get() = hasExplicitID || taskState != TaskState.NONE
}

data class BlockQuery(
    val tag: String? = null,
    val path: String? = null,
    val blockID: String? = null,
    val taskState: TaskState? = null,
    val scheduledOn: String? = null,
    val scheduledOnly: Boolean = false,
    val limit: Int = 50,
    val offset: Int = 0,
) {
    val safeLimit: Int get() = limit.coerceIn(1, 500)
    val safeOffset: Int get() = offset.coerceAtLeast(0)
}

/** Attachment metadata only — file bytes are a disposable cache, never part of the index truth. */
data class AssetRecord(
    val path: String,
    val name: String,
    val hash: String? = null,
    val mime: String? = null,
    val size: Long = 0,
    val linkedFrom: String? = null,
)

data class SearchHit(
    val blockID: String,
    val path: String,
    val text: String,
    val snippet: String,
    val score: Double,
)

/** One bounded, short-lived page snapshot shown in Recent recovery. */
data class RecoveryVersion(
    val id: String,
    val path: String,
    val createdAt: Long,
    val size: Long,
    val sha256: String? = null,
    /** Device that created the snapshot; null for older local snapshots. */
    val device: String? = null,
    /** Snapshot ID on the originating device when imported from another device. */
    val sourceId: String? = null,
)

/** A parsed `[[wiki]]` / `[[page#heading]]` / `[[page#^blockid]]` / `![[embed]]` relation. */
data class LinkRef(
    val sourcePath: String,
    val sourceBlockID: String?,
    val targetPage: String,
    val targetBlockID: String?,
    val targetHeading: String?,
    val kind: LinkKind,
    val dangling: Boolean,
) {
    val resolvedTargetPath: String get() = resolve(targetPage)

    companion object {
        private val DATE_STEM = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        /** Resolves an Obsidian wiki target to a vault-relative page path. */
        const val TASKS_FILE = "tasks.md"

        fun resolve(target: String): String {
            var base = target.trim()
            if (base.equals(TASKS_FILE, ignoreCase = true) ||
                base.equals("tasks", ignoreCase = true)
            ) return TASKS_FILE
            if (base.startsWith("pages/") || base.startsWith("journals/") || base.startsWith("Archive/")) {
                return if (base.endsWith(".md")) base else "$base.md"
            }
            val fileStem = base.substringAfterLast('/')
            if (fileStem.contains('.') && !base.endsWith(".md", ignoreCase = true)) {
                return base
            }
            if (!base.endsWith(".md")) base += ".md"
            val stem = base.removeSuffix(".md")
            return (if (DATE_STEM.matches(stem)) "journals/" else "pages/") + base
        }
    }
}

data class PageRelationStats(
    val path: String,
    val title: String?,
    val incoming: Int,
    val outgoing: Int,
    val broken: Int,
) {
    val orphan: Boolean get() = incoming == 0 && outgoing == 0
}

data class BacklinkContext(
    val ref: LinkRef,
    val snippet: String,
)
