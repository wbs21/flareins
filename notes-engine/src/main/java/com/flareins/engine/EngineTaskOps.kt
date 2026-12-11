package com.flareins.engine

import java.time.LocalDate

/**
 * Task-state operations of [Engine] (cycle, complete, schedule, priority,
 * repeat, reminder).
 *
 * Split from [EngineBlockOps] so the structural block operations (append,
 * edit, move, archive) and the task metadata lifecycle can be read and tested
 * independently. The public API stays on [Engine]; every operation runs through
 * the same outer vault gate and engine index lock.
 */
internal class EngineTaskOps(private val engine: Engine) {
    private val vault get() = engine.vault

    private fun insertNextOccurrence(
        parsed: ParsedNote,
        block: ParsedBlock,
        lines: MutableList<String>,
        body: String,
        indent: String,
    ) {
        val nextDate = block.scheduled?.let { scheduled ->
            runCatching { block.repeat.nextDate(LocalDate.parse(scheduled)) }.getOrNull()
        } ?: return
        var repeatedBody = Engine.SCHEDULED_REGEX.replace(body, "scheduled:: $nextDate")
        repeatedBody = Engine.CREATED_REGEX.replace(repeatedBody, "").trim()
        repeatedBody = Engine.BLOCK_ID_SUFFIX_REGEX.replace(repeatedBody, "").trimEnd()
        val subtreeEnd = parsed.blocks
            .filter { it.line > block.line && it.indent > block.indent }
            .maxOfOrNull { it.line }
            ?: block.line
        lines.add(subtreeEnd, "$indent- [ ] $repeatedBody ^${Engine.newBlockID()}")
    }

    fun toggleTask(
        blockID: String,
        page: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        return engine.vaultWrite {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            if (!block.isOutline) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "only outline blocks can become tasks")
            }
            val lines = content.split("\n").toMutableList()
            val lineIndex = block.line - 1
            if (lineIndex !in lines.indices) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")

            val original = lines[lineIndex]
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            var body = original.drop(indent.length)
            if (body.startsWith("- ")) body = body.drop(2)
            body = Engine.TASK_MARKER_REGEX.replace(body, "")

            val newMarker = when (block.taskState) {
                TaskState.TODO -> "- DOING "
                TaskState.DOING -> "- [x] "
                TaskState.DONE, TaskState.NONE, TaskState.WAITING, TaskState.CANCELED -> "- [ ] "
            }
            if (body.startsWith("[ ] ") || body.startsWith("[x] ") || body.startsWith("[X] ")) {
                body = body.drop(4)
            }
            lines[lineIndex] = indent + newMarker + body
            if (block.taskState == TaskState.DOING && block.repeat != TaskRepeat.NONE) {
                insertNextOccurrence(parsed, block, lines, body, indent)
            }
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "task block not indexed")
        }
    }

    /** Marks a task complete directly; used by notification actions. */
    fun completeTask(
        blockID: String,
        page: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        return engine.vaultWrite {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            if (!block.isOutline) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "only outline blocks can become tasks")
            }
            val lines = content.split("\n").toMutableList()
            val lineIndex = block.line - 1
            if (lineIndex !in lines.indices) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")
            val original = lines[lineIndex]
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            var body = original.drop(indent.length)
            if (body.startsWith("- ")) body = body.drop(2)
            body = Engine.TASK_MARKER_REGEX.replace(body, "")
            if (body.startsWith("[ ] ") || body.startsWith("[x] ") || body.startsWith("[X] ")) {
                body = body.drop(4)
            }
            if (block.taskState != TaskState.DONE) {
                lines[lineIndex] = "$indent- [x] $body"
                if (block.repeat != TaskRepeat.NONE) {
                    insertNextOccurrence(parsed, block, lines, body, indent)
                }
                engine.writePageUnlockedInternal(page, lines.joinToString("\n"))
            }

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "completed task not indexed")
        }
    }

    /** Sets or clears a task's scheduled date (`scheduled:: YYYY-MM-DD`). */
    fun scheduleBlock(
        blockID: String,
        page: String,
        date: String?,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        if (date != null && !Engine.SCHEDULED_DATE_PATTERN.matches(date)) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "invalid scheduled date")
        }
        return engine.vaultWrite {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = Engine.METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = Engine.SCHEDULED_REGEX.replace(base, "").trimEnd()
            if (date != null) base += " scheduled:: $date"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "scheduled block not indexed")
        }
    }

    /** Sets or clears `priority:: low|medium|high` on a task. */
    fun setTaskPriority(
        blockID: String,
        page: String,
        priority: TaskPriority,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        return engine.vaultWrite {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = Engine.METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = Engine.replaceMetadataToken(base, Engine.PRIORITY_REGEX, "")
            if (priority != TaskPriority.NONE) base += " priority:: ${priority.marker}"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "priority update not indexed")
        }
    }

    /** Sets or clears `repeat:: daily|weekly|monthly` on a task. */
    fun setTaskRepeat(
        blockID: String,
        page: String,
        repeat: TaskRepeat,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        return engine.vaultWrite {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = Engine.METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = Engine.replaceMetadataToken(base, Engine.REPEAT_REGEX, "")
            if (repeat != TaskRepeat.NONE) base += " repeat:: ${repeat.marker}"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "repeat update not indexed")
        }
    }

    /** Sets or clears the local reminder time (`reminder:: HH:mm`) on a task. */
    fun setTaskReminder(
        blockID: String,
        page: String,
        time: String?,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        if (time != null && !Engine.REMINDER_TIME_PATTERN.matches(time)) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "invalid reminder time")
        }
        return engine.vaultWrite {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = Engine.METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = Engine.replaceMetadataToken(base, Engine.REMINDER_REGEX, "")
            if (time != null) base += " reminder:: $time"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "reminder update not indexed")
        }
    }

}
