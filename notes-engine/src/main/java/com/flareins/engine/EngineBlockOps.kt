package com.flareins.engine

import java.time.LocalDate
import kotlin.random.Random

/**
 * Block-level operations of [Engine] (append, edit, move, task state, archive):
 * everything that edits a page's outline blocks by `^blockid`.
 *
 * Split out of `Engine.kt` to keep the engine's lifecycle/IO core readable. The
 * public API stays on [Engine]; this class runs through the same outer vault
 * gate and index lock (`engine.vaultWrite`), the same written-page hook
 * (`writePageUnlockedInternal`), and the same index.
 */
internal class EngineBlockOps(private val engine: Engine) {
    private val vault get() = engine.vault

    fun appendBlock(
        text: String,
        page: String? = null,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        val target = page ?: vault.journalPath()
        engine.authorizeWrite(target, scope)
        val trimmed = Engine.stripStructuralPrefix(Engine.normalizeBlockText(text), TaskState.NONE)
        if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")

        return engine.vaultWrite {
            val existing = if (vault.exists(target)) vault.read(target) else ""
            val split = Frontmatter.split(existing)
            val frontmatter = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [journal]", "created: ${Engine.localDate()}"))
            else split.first
            var body = split.second
            if (body.isNotEmpty() && !body.endsWith("\n")) body += "\n"

            val blockID = Engine.newBlockID()
            body += "- $trimmed ^$blockID\n"
            engine.writePageUnlockedInternal(target, frontmatter.blockText + body)

            engine.index.blockSummary(target, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "block not indexed after write")
        }
    }

    /**
     * Appends ordinary prose as a plain Markdown paragraph.
     *
     * No `created::` and no `^blockid` are written: prose stays implicit, is
     * indexed with a synthetic in-memory ID, and is only promoted to an explicit
     * block when it is referenced, archived or moved.
     */
    fun appendParagraph(
        text: String,
        page: String? = null,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        val target = page ?: vault.journalPath()
        engine.authorizeWrite(target, scope)
        val trimmed = Engine.stripStructuralPrefix(Engine.normalizeBlockText(text), TaskState.NONE)
        if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")

        return engine.vaultWrite {
            val existing = if (vault.exists(target)) vault.read(target) else ""
            val split = Frontmatter.split(existing)
            val frontmatter = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [journal]", "created: ${Engine.localDate()}"))
            else split.first
            var body = split.second
            if (body.isNotEmpty() && !body.endsWith("\n")) body += "\n"
            if (body.isNotEmpty() && !body.endsWith("\n\n")) body += "\n"
            body += "$trimmed\n"
            val content = frontmatter.blockText + body
            val expectedLine = content.split("\n").indexOfLast { it.isNotBlank() } + 1
            engine.writePageUnlockedInternal(target, content)

            engine.index.blockSummaryAtLine(target, expectedLine)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "paragraph not indexed after write")
        }
    }

    /**
     * Inserts a plain prose paragraph directly after an existing block, so a new
     * thought can be added where the user is reading instead of at the page end.
     */
    fun insertParagraphAfter(
        blockID: String,
        text: String,
        page: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        val trimmed = Engine.stripStructuralPrefix(Engine.normalizeBlockText(text), TaskState.NONE)
        if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")

        return engine.vaultWrite {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val lines = content.split("\n").toMutableList()
            val targetIndex = block.line - 1
            val original = lines.getOrElse(targetIndex) { "" }
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            var lastLine = targetIndex
            if (block.isCode) {
                val marker = original.trimStart().takeWhile { it == '`' || it == '~' }.ifEmpty { "```" }
                lastLine = (block.line until lines.size).firstOrNull { index ->
                    val value = lines[index].trim()
                    value.length >= marker.length && value.all { it == marker.first() }
                } ?: lines.lastIndex
            } else {
                // Insert after the subtree so children stay attached to their parent.
                for (index in block.line until lines.size) {
                    val childIndent = lines[index].takeWhile { it == ' ' || it == '\t' }.length
                    if (childIndent <= indent.length) break
                    lastLine = index
                }
            }
            val insertAt = lastLine + 1
            lines.add(insertAt, "$indent$trimmed")
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            val expectedLine = insertAt + 1
            engine.index.blockSummaryAtLine(page, expectedLine)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "inserted paragraph not indexed")
        }
    }

    /** Replaces one block's text in place, keeping existing Obsidian metadata such as `^blockid`. */
    fun updateBlock(
        blockID: String,
        page: String,
        text: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)

        return engine.vaultWrite {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val lines = content.split("\n").toMutableList()
            if (block.line > lines.size) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")

            if (block.isCode) {
                val openIndex = block.line - 1
                val opening = lines[openIndex]
                val marker = opening.trimStart()
                    .takeWhile { it == '`' || it == '~' }
                    .ifEmpty { "```" }
                val closingIndex = (openIndex + 1 until lines.size).firstOrNull {
                    lines[it].trim().startsWith(marker)
                } ?: lines.lastIndex
                val fenceIndent = opening.takeWhile { it == ' ' || it == '\t' }
                val code = Engine.normalizeCodeText(text)
                val replacement = buildList {
                    add(opening)
                    if (code.isNotEmpty()) addAll(code.split("\n"))
                    add(fenceIndent + marker)
                }
                repeat(closingIndex - openIndex + 1) { lines.removeAt(openIndex) }
                lines.addAll(openIndex, replacement)
                engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

                return@vaultWrite engine.index.blockSummary(page, blockID)
                    ?: throw EngineError(EngineError.Code.INDEX_FAILED, "updated code block not indexed")
            }

            val trimmed = Engine.normalizeBlockText(text)
            if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")
            val original = lines[block.line - 1]
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            val metadata = Engine.metadataFor(block)
            val bodyForState = if (block.isOutline) block.taskState else TaskState.NONE
            val body = Engine.stripStructuralPrefix(trimmed, bodyForState)
            if (body.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")
            lines[block.line - 1] = if (block.isOutline) {
                "$indent- ${Engine.taskMarker(block.taskState)}$body$metadata"
            } else {
                val heading = Engine.HEADING_PREFIX_REGEX.find(original)?.value.orEmpty()
                "$indent$heading$body$metadata"
            }
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "updated block not indexed")
        }
    }

    /**
     * Removes an implicit paragraph from the page without archiving it.
     *
     * Prose deletion is a light operation: the pre-delete snapshot created by
     * [writePageUnlocked] keeps it recoverable through page history.
     */
    fun deleteParagraph(
        blockID: String,
        page: String,
        scope: Scope = Scope.FULL,
    ) {
        engine.authorizeWrite(page, scope)
        engine.vaultWrite {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val lines = content.split("\n").toMutableList()
            val lineIndex = block.line - 1
            if (lineIndex !in lines.indices) {
                throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")
            }
            if (block.isCode) {
                val opening = lines[lineIndex]
                val marker = opening.trimStart()
                    .takeWhile { it == '`' || it == '~' }
                    .ifEmpty { "```" }
                val closingIndex = (lineIndex + 1 until lines.size).firstOrNull {
                    lines[it].trim().startsWith(marker)
                } ?: lines.lastIndex
                repeat(closingIndex - lineIndex + 1) { lines.removeAt(lineIndex) }
                engine.writePageUnlockedInternal(page, lines.joinToString("\n"))
                return@vaultWrite
            }
            if (block.hasExplicitID || block.taskState != TaskState.NONE) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "explicit blocks must be archived")
            }
            lines.removeAt(lineIndex)
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))
        }
    }

    /** Changes a block's outline level by ±1 (Tab / Shift-Tab). Descendants follow. */
    fun indentBlock(
        blockID: String,
        page: String,
        delta: Int,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(page, scope)
        if (delta != -1 && delta != 1) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "delta must be ±1")
        }
        return engine.vaultWrite {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            if (!block.isOutline) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "only outline blocks can be indented")
            }
            val touched = parsed.blocks.filter {
                it.line == block.line || (it.line > block.line && it.indent > block.indent)
            }
            val lines = content.split("\n").toMutableList()
            for (item in touched) {
                val lineIndex = item.line - 1
                if (lineIndex !in lines.indices) continue
                val original = lines[lineIndex]
                val body = original.dropWhile { it == ' ' || it == '\t' }
                val currentWidth = original.length - body.length
                val newWidth = maxOf(0, currentWidth + delta * 2)
                lines[lineIndex] = " ".repeat(newWidth) + body
            }
            engine.writePageUnlockedInternal(page, lines.joinToString("\n"))

            engine.index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "indented block not indexed")
        }
    }

    /** Cycles a task marker TODO -> DOING -> DONE -> TODO, Logseq style. */
    /** Moves one outline block and its descendants from Inbox to another page. */
    fun moveBlock(
        blockID: String,
        from: String,
        to: String,
        scope: Scope = Scope.FULL,
    ) {
        engine.authorizeWrite(from, scope)
        engine.authorizeWrite(to, scope)
        if (from == to) throw EngineError(EngineError.Code.INVALID_QUERY, "source and target are the same")
        engine.vaultWrite {
            val sourceText = vault.read(from)
            val parsed = MarkdownParser.parse(sourceText, from)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$from#^$blockID")
            val movedLineNumbers = mutableSetOf(block.line)
            parsed.blocks.filter { it.line > block.line && it.indent > block.indent }
                .forEach { movedLineNumbers += it.line }
            val sourceLines = sourceText.split("\n")
            val movedLines = movedLineNumbers.sorted().mapNotNull { line ->
                sourceLines.getOrNull(line - 1)
            }.map { line -> Engine.withExplicitID(line) }
            if (movedLines.isEmpty()) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, blockID)
            val sourceRemaining = sourceLines.withIndex()
                .filter { it.index + 1 !in movedLineNumbers }
                .joinToString("\n") { it.value }

            val targetExisted = vault.exists(to)
            val targetOriginal = if (targetExisted) vault.read(to) else ""
            val targetBase = if (targetExisted) {
                targetOriginal
            } else if (to.startsWith("${vault.config.journalPathTemplate.substringBefore('{')}")) {
                "---\ntags: [journal]\ncreated: ${Engine.localDate()}\n---\n"
            } else {
                "---\ntags: []\n---\n"
            }
            val targetUpdated = targetBase.trimEnd() + "\n\n" + movedLines.joinToString("\n") + "\n"
            engine.writePageUnlockedInternal(to, targetUpdated)
            try {
                engine.writePageUnlockedInternal(from, sourceRemaining)
            } catch (error: Exception) {
                if (targetExisted) {
                    runCatching { engine.writePageUnlockedInternal(to, targetOriginal) }
                } else {
                    runCatching {
                        vault.remove(to)
                        engine.index.removeNote(to)
                    }
                }
                throw error
            }
        }
    }

    /** Reorders a block and its descendants among siblings. Direction is -1 or 1. */
    fun reorderBlock(
        blockID: String,
        page: String,
        direction: Int,
        scope: Scope = Scope.FULL,
    ) {
        engine.authorizeWrite(page, scope)
        if (direction !in setOf(-1, 1)) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "direction must be -1 or 1")
        }
        engine.vaultWrite {
            val text = vault.read(page)
            val parsed = MarkdownParser.parse(text, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val blockEnd = parsed.blocks
                .filter { it.line > block.line && it.indent > block.indent }
                .maxOfOrNull { it.line }
                ?: block.line
            val sibling = if (direction < 0) {
                parsed.blocks
                    .filter { it.line < block.line && it.indent == block.indent }
                    .maxByOrNull { it.line }
            } else {
                parsed.blocks
                    .filter { it.line > blockEnd && it.indent == block.indent }
                    .minByOrNull { it.line }
            } ?: return@vaultWrite
            val siblingEnd = parsed.blocks
                .filter { it.line > sibling.line && it.indent > sibling.indent }
                .maxOfOrNull { it.line }
                ?: sibling.line
            val lines = text.split("\n").toMutableList()
            val blockStart = block.line - 1
            val siblingStart = sibling.line - 1
            val blockLines = lines.subList(blockStart, blockEnd).toList()
            val siblingLines = lines.subList(siblingStart, siblingEnd).toList()
            val reordered = if (direction < 0) {
                buildList {
                    addAll(lines.subList(0, siblingStart))
                    addAll(blockLines)
                    addAll(lines.subList(siblingEnd, blockStart))
                    addAll(siblingLines)
                    addAll(lines.subList(blockEnd, lines.size))
                }
            } else {
                buildList {
                    addAll(lines.subList(0, blockStart))
                    addAll(siblingLines)
                    addAll(lines.subList(blockEnd, siblingStart))
                    addAll(blockLines)
                    addAll(lines.subList(siblingEnd, lines.size))
                }
            }
            engine.writePageUnlockedInternal(page, reordered.joinToString("\n"))
        }
    }

    /** Deletes a block by moving it (and its descendants) into the monthly Archive page. */
    fun deleteBlock(blockID: String, from: String, scope: Scope = Scope.FULL) {
        engine.authorizeWrite(from, scope)
        engine.vaultWrite {
            val text = vault.read(from)
            val parsed = MarkdownParser.parse(text, from)
            val target = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$from#^$blockID")
            val removedLines = mutableSetOf(target.line)
            for (block in parsed.blocks) {
                if (block.line > target.line && block.indent > target.indent) removedLines.add(block.line)
            }

            val lines = text.split("\n")
            val remaining = lines.withIndex().filter { it.index + 1 !in removedLines }.map { it.value }
            val newBody = remaining.joinToString("\n")

            val archivePage = vault.archivePath()
            engine.authorizeWrite(archivePage, scope)
            val archiveText = if (vault.exists(archivePage)) vault.read(archivePage) else ""
            val split = Frontmatter.split(archiveText)
            val archiveFM = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [archive]"))
            else split.first
            var archiveBody = split.second
            if (archiveBody.isNotEmpty() && !archiveBody.endsWith("\n")) archiveBody += "\n"
            for (lineNumber in removedLines.sorted()) {
                if (lineNumber - 1 < lines.size) {
                    archiveBody += Engine.withExplicitID(lines[lineNumber - 1]) + "\n"
                }
            }
            archiveBody += "来自 [[${from.removeSuffix(".md")}]] deletedAt:: ${Engine.localTimestamp()}\n"

            engine.writePageUnlockedInternal(archivePage, archiveFM.blockText + archiveBody)
            engine.writePageUnlockedInternal(from, newBody)
        }
    }

    /** Archives multiple selected blocks and their descendants in one write. */
    fun deleteBlocks(
        blockIDs: Collection<String>,
        from: String,
        scope: Scope = Scope.FULL,
    ) {
        engine.authorizeWrite(from, scope)
        if (blockIDs.isEmpty()) return
        engine.vaultWrite {
            val text = vault.read(from)
            val parsed = MarkdownParser.parse(text, from)
            val selected = parsed.blocks.filter { it.blockID in blockIDs }
            if (selected.isEmpty()) return@vaultWrite
            val removedLines = mutableSetOf<Int>()
            selected.forEach { target ->
                removedLines += target.line
                parsed.blocks.filter { it.line > target.line && it.indent > target.indent }
                    .forEach { removedLines += it.line }
            }
            val lines = text.split("\n")
            val remaining = lines.withIndex()
                .filter { it.index + 1 !in removedLines }
                .joinToString("\n") { it.value }
            val archivePage = vault.archivePath()
            engine.authorizeWrite(archivePage, scope)
            val archiveText = if (vault.exists(archivePage)) vault.read(archivePage) else ""
            val split = Frontmatter.split(archiveText)
            val archiveFM = if (split.first.lines.isEmpty()) {
                Frontmatter(listOf("tags: [archive]"))
            } else {
                split.first
            }
            var archiveBody = split.second
            if (archiveBody.isNotEmpty() && !archiveBody.endsWith("\n")) archiveBody += "\n"
            removedLines.sorted().forEach { lineNumber ->
                archiveBody += Engine.withExplicitID(lines.getOrNull(lineNumber - 1).orEmpty()) + "\n"
            }
            archiveBody += "来自 [[${from.removeSuffix(".md")}]] deletedAt:: ${Engine.localTimestamp()}\n"
            engine.writePageUnlockedInternal(archivePage, archiveFM.blockText + archiveBody)
            engine.writePageUnlockedInternal(from, remaining)
        }
    }

    /** Restores an archived block to a page (today's journal by default). */
    fun restoreBlock(
        blockID: String,
        from: String,
        to: String? = null,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        engine.authorizeWrite(from, scope)
        val targetPage = to ?: vault.journalPath()
        engine.authorizeWrite(targetPage, scope)

        return engine.vaultWrite {
            val archiveText = vault.read(from)
            val parsed = MarkdownParser.parse(archiveText, from)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$from#^$blockID")
            val lines = archiveText.split("\n")
            val removed = mutableSetOf(block.line)
            for (other in parsed.blocks) {
                if (other.line > block.line && other.indent > block.indent) removed.add(other.line)
            }
            // The provenance line "来自 [[page]]" is written immediately after the last block line.
            val lastRemoved = removed.maxOrNull()
            if (lastRemoved != null && lastRemoved < lines.size && lines[lastRemoved].startsWith("来自 [[")) {
                removed.add(lastRemoved + 1)
            }
            val remaining = lines.withIndex().filter { it.index + 1 !in removed }.map { it.value }
            engine.writePageUnlockedInternal(from, remaining.joinToString("\n"))

            val archivedBlockLines = removed.sorted().mapNotNull { lineNumber ->
                if (lineNumber - 1 < lines.size && !lines[lineNumber - 1].startsWith("来自 [["))
                    lines[lineNumber - 1]
                else null
            }
            val targetText = if (vault.exists(targetPage)) vault.read(targetPage) else ""
            val split = Frontmatter.split(targetText)
            val fm = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [journal]", "created: ${Engine.localDate()}"))
            else split.first
            var body = split.second
            if (body.isNotEmpty() && !body.endsWith("\n")) body += "\n"
            body += archivedBlockLines.joinToString("\n") + "\n"
            engine.writePageUnlockedInternal(targetPage, fm.blockText + body)

            engine.index.blockSummary(targetPage, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "restored block not indexed")
        }
    }
}
