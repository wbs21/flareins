package com.flareins.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Date

/** Acceptance suite ported from the original Swift XCTest cases. */
@RunWith(RobolectricTestRunner::class)
class EngineTest {
    private val container: File = File(System.getProperty("java.io.tmpdir"), "FlareInsTests-${System.currentTimeMillis()}-${Math.random()}")
    private val engine: Engine = Engine(
        vaultRoot = File(container, "vault"),
        indexFile = File(container, "index/index.sqlite"),
    )

    @After
    fun closeEngine() {
        engine.close()
    }

    // MARK: - Write-through

    @Test
    fun appendBlockWritesMarkdownAndIndex() {
        val block = engine.appendBlock("闪念一闪，随手就记 #idea", page = "journals/2026-11-29.md")
        assertTrue(block.blockID.isNotEmpty())
        val text = engine.vault.read("journals/2026-11-29.md")
        assertTrue(text.contains("闪念一闪，随手就记"))
        assertFalse(text.contains("created:: "))
        assertTrue(text.contains("^${block.blockID}"))
        assertTrue(text.startsWith("---\n"))

        val blocks = engine.queryBlocks(BlockQuery(path = "journals/2026-11-29.md"))
        assertEquals(1, blocks.size)
        assertEquals(block.blockID, blocks.first().blockID)
        assertTrue(blocks.first().tags.contains("idea"))
    }

    @Test
    fun appendParagraphWritesPlainMarkdownWithoutIdentity() {
        val page = "journals/2026-11-29.md"
        val paragraph = engine.appendParagraph("普通的一段话 #idea", page = page)
        assertFalse(paragraph.hasExplicitID)
        assertFalse(paragraph.isExplicitBlock)
        val text = engine.vault.read(page)
        assertTrue(text.contains("普通的一段话 #idea"))
        assertFalse(text.contains("created:: "))
        assertFalse(text.contains("^${paragraph.blockID}"))
        assertFalse(text.contains("- 普通的一段话"))

        // Editing still works through the synthetic in-memory ID.
        val updated = engine.updateBlock(paragraph.blockID, page, "改过的一段话")
        assertEquals("改过的一段话", updated.text)
        assertEquals("改过的一段话", engine.queryBlocks(BlockQuery(path = page)).single().text)
        assertFalse(engine.vault.read(page).contains("^"))
    }

    @Test
    fun createUpdateAndSoftDelete() {
        val path = "pages/主题.md"
        engine.createNote(path, "---\ntags: [topic]\n---\n# 主题\n正文")
        assertEquals(path, engine.queryNotes().first().path)
        assertEquals("主题", engine.queryNotes().first().title)

        engine.updateNote(path, "---\ntags: [topic]\n---\n新正文")
        assertEquals("---\ntags: [topic]\n---\n新正文", engine.vault.read(path))

        engine.deleteNote(path)
        assertTrue(engine.queryNotes().isEmpty())
        assertEquals(1, engine.queryNotes(NoteQuery(includeDeleted = true)).size)
        assertTrue(engine.vault.read(path).contains("deletedAt: "))

        engine.restoreNote(path)
        assertEquals(path, engine.queryNotes().single().path)
        assertFalse(engine.vault.read(path).contains("deletedAt: "))
    }

    @Test
    fun frontmatterPreservesUnknownKeysByteForByte() {
        val path = "pages/custom.md"
        val original = "---\ncustom: keep-me-exactly\naliases: [旧名]\ntags: [x]\n---\n正文"
        engine.createNote(path, original)
        engine.deleteNote(path)
        val text = engine.vault.read(path)
        assertTrue(text.contains("custom: keep-me-exactly"))
        assertTrue(text.contains("aliases: [旧名]"))
        assertTrue(text.contains("deleted: true"))
    }

    // MARK: - Parsing / knowledge model

    @Test
    fun parsesBlocksTasksIDsCreatedAndWikiLinks() {
        val text = """
            ---
            tags: [journal]
            ---
            # 今天
            - 第一条 #idea created:: 2026-11-29T14:30 ^a1b2c3
              - 子块补充 [[主题]]
            - [x] 完成项 [[主题#^a1b2c3]] #done
            - 嵌入 ![[图片.png]]
        """.trimIndent()
        val parsed = MarkdownParser.parse(text, "journals/2026-11-29.md")

        assertEquals(4, parsed.blocks.size)
        assertEquals("a1b2c3", parsed.blocks[0].blockID)
        assertEquals("2026-11-29T14:30", parsed.blocks[0].created)
        assertTrue(parsed.blocks[0].tags.contains("idea"))
        assertEquals(1, parsed.blocks[1].indent)
        assertEquals("a1b2c3", parsed.blocks[1].parentBlockID)
        assertEquals(TaskState.DONE, parsed.blocks[2].taskState)
        assertEquals("a1b2c3", parsed.blocks[2].links.first().blockID)
        assertEquals(null, parsed.blocks[2].links.first().heading)
        assertTrue(parsed.blocks.last().links.first().isEmbed)
        assertEquals("今天", parsed.title)
        assertEquals("图片.png", parsed.firstImage)
    }

    @Test
    fun noteSummaryExposesTheFirstLocalImage() {
        val page = "pages/thumbnail.md"
        engine.createNote(
            page,
            "# Thumb\n\n" +
                "![[attachments/first.png]]\n\n" +
                "![remote](https://example.com/remote.png)\n\n" +
                "![[attachments/second.jpg]]",
        )

        val note = engine.queryNotes(NoteQuery(pathPrefix = "pages/thumbnail")).single()
        assertEquals("attachments/first.png", note.firstImage)
    }

    @Test
    fun firstImageIgnoresImageSyntaxInsideCode() {
        val text = """
            # 两种模式怎么定义

            - 编辑器里只显示占位标记：`![[photo.png]]` 变成可点击的附件卡片；

            ```markdown
            ![[fenced.png]]
            ![alt](fenced-2.png)
            ```

            Real embed: ![[attachments/real.png]]
        """.trimIndent()
        val parsed = MarkdownParser.parse(text, "pages/modes.md")

        assertEquals("attachments/real.png", parsed.firstImage)
    }

    @Test
    fun firstImageIsNullWhenImagesOnlyAppearInCode() {
        val parsed = MarkdownParser.parse(
            "# Docs\n\nUse `![[photo.png]]` to embed.\n\n```md\n![[example.png]]\n```\n",
            "pages/docs.md",
        )

        assertNull(parsed.firstImage)
    }

    @Test
    fun parsesLogseqTaskMarkers() {
        val text = """
            - TODO 待办
            - DOING 进行中
            - DONE 完成
            - WAIT 等待
            - CANCELED 取消
        """.trimIndent()
        val parsed = MarkdownParser.parse(text, "pages/tasks.md")

        assertEquals(
            listOf(TaskState.TODO, TaskState.DOING, TaskState.DONE, TaskState.WAITING, TaskState.CANCELED),
            parsed.blocks.map { it.taskState },
        )
        assertEquals("待办", parsed.blocks[0].text)
    }

    @Test
    fun parsesScheduledTasks() {
        val text = """
            - TODO 会议 scheduled:: 2026-12-05 reminder:: 09:30
            - [ ] 复核 SCHEDULED: <2026-12-08>
        """.trimIndent()
        val parsed = MarkdownParser.parse(text, "pages/tasks.md")

        assertEquals("2026-12-05", parsed.blocks[0].scheduled)
        assertEquals("会议", parsed.blocks[0].text)
        assertEquals("2026-12-08", parsed.blocks[1].scheduled)
        assertEquals(TaskPriority.NONE, parsed.blocks[0].priority)
        assertEquals(TaskRepeat.NONE, parsed.blocks[0].repeat)
        assertEquals("09:30", parsed.blocks[0].reminderTime)
    }

    @Test
    fun taskPriorityCanBeSetAndParsed() {
        val page = "pages/priority.md"
        engine.createNote(page, "- [ ] 重要任务")
        val block = engine.queryBlocks(BlockQuery(path = page)).single()

        val priority = engine.setTaskPriority(block.blockID, page, TaskPriority.HIGH)
        assertEquals(TaskPriority.HIGH, priority.priority)
        assertTrue(engine.vault.read(page).contains("priority:: high"))
        assertEquals(
            TaskPriority.HIGH,
            MarkdownParser.parse(engine.vault.read(page), page).blocks.single().priority,
        )

        val cleared = engine.setTaskPriority(block.blockID, page, TaskPriority.NONE)
        assertEquals(TaskPriority.NONE, cleared.priority)
        assertFalse(engine.vault.read(page).contains("priority::"))
    }

    @Test
    fun weeklyTaskCreatesNextOccurrenceWhenCompleted() {
        val page = "pages/repeat.md"
        engine.createNote(page, "- [ ] 每周复盘")
        val block = engine.queryBlocks(BlockQuery(path = page)).single()
        val scheduled = engine.scheduleBlock(block.blockID, page, "2026-12-01")
        val repeated = engine.setTaskRepeat(scheduled.blockID, page, TaskRepeat.WEEKLY)
        assertEquals(TaskRepeat.WEEKLY, repeated.repeat)
        val reminded = engine.setTaskReminder(repeated.blockID, page, "09:30")
        assertEquals("09:30", reminded.reminderTime)

        val doing = engine.toggleTask(reminded.blockID, page)
        assertEquals(TaskState.DOING, doing.taskState)
        val done = engine.toggleTask(reminded.blockID, page)
        assertEquals(TaskState.DONE, done.taskState)

        val next = engine.queryBlocks(BlockQuery(path = page))
            .single { it.taskState == TaskState.TODO }
        assertEquals("2026-12-08", next.scheduled)
        assertEquals(TaskRepeat.WEEKLY, next.repeat)
        assertEquals("09:30", next.reminderTime)
        assertEquals("每周复盘", next.text)
    }

    @Test
    fun completeTaskMarksDoneAndCreatesNextOccurrence() {
        val page = "pages/notification-task.md"
        engine.createNote(page, "- [ ] 每日站会")
        val block = engine.queryBlocks(BlockQuery(path = page)).single()
        engine.scheduleBlock(block.blockID, page, "2026-12-01")
        engine.setTaskRepeat(block.blockID, page, TaskRepeat.DAILY)

        val completed = engine.completeTask(block.blockID, page)

        assertEquals(TaskState.DONE, completed.taskState)
        val next = engine.queryBlocks(BlockQuery(path = page))
            .single { it.taskState == TaskState.TODO }
        assertEquals("2026-12-02", next.scheduled)
        assertEquals(TaskRepeat.DAILY, next.repeat)
    }

    @Test
    fun plainParagraphsAreIndexedAndEditable() {
        val page = "pages/plain.md"
        engine.createNote(page, "第一段普通文字\n\n## 小标题\n第二段")
        val blocks = engine.queryBlocks(BlockQuery(path = page))

        assertEquals(listOf("第一段普通文字", "## 小标题", "第二段"), blocks.map { it.text })
        assertTrue(blocks.all { !it.isOutline })
        assertThrows(EngineError::class.java) { engine.toggleTask(blocks.first().blockID, page) }

        engine.updateBlock(blocks.first().blockID, page, "修改后的普通文字")
        assertTrue(engine.vault.read(page).contains("修改后的普通文字"))
        assertFalse(engine.vault.read(page).contains("- 修改后的普通文字"))
    }

    @Test
    fun frontmatterFieldPreservesCommentAndRemovesDuplicates() {
        val fm = Frontmatter.split("---\ntags: [a]\ncreated: 2026-01-01 # keep me\ncreated: 2026-02-02\n---\n").first
        val updated = fm.withField("created", null)
        assertFalse(updated.lines.any { it.trim().startsWith("created:") })
        assertTrue(updated.lines.any { it.trim() == "tags: [a]" })

        val commented = fm.withField("created", "2026-03-03")
        assertTrue(commented.lines.any { it.contains("created: 2026-03-03 # keep me") })
    }

    @Test
    fun blockReferenceIsOnlyValidOnItsTargetPage() {
        engine.createNote("pages/A.md", "- 引用 [[B#^shared]]")
        engine.createNote("pages/B.md", "- 其他")
        assertTrue(engine.backlinks("pages/B.md").first().dangling)

        engine.updateNote("pages/B.md", "- 目标 ^shared")
        assertFalse(engine.backlinks("pages/B.md").first().dangling)
    }

    @Test
    fun failedIndexWriteRestoresPreviousFile() {
        val page = "pages/duplicate-id.md"
        engine.createNote(page, "原文")

        assertThrows(Exception::class.java) {
            engine.updateNote(page, "- 第一段 ^same\n- 第二段 ^same")
        }
        assertEquals("原文", engine.vault.read(page))
        assertEquals("原文", engine.queryBlocks(BlockQuery(path = page)).single().text)
    }

    @Test
    fun purgingTargetMarksBacklinksDangling() {
        val source = "pages/Source.md"
        val target = "pages/Target.md"
        engine.createNote(source, "- 链接 [[Target]]")
        engine.createNote(target, "目标")
        assertFalse(engine.backlinks(target).first().dangling)

        engine.purgeNote(target)
        assertTrue(engine.backlinks(target).first().dangling)
        assertEquals(1, engine.pageRelations().single { it.path == source }.broken)
    }

    @Test
    fun settingTaskMetadataPreservesIndentation() {
        val page = "journals/2026-12-02.md"
        engine.createNote(page, "- 父\n  - [ ] 子")
        val child = engine.queryBlocks(BlockQuery(path = page)).last()

        val updated = engine.setTaskPriority(child.blockID, page, TaskPriority.HIGH)
        assertEquals(1, updated.indent)
        assertTrue(engine.vault.read(page).contains("  - [ ] 子 priority:: high"))
    }

    @Test
    fun editingTaskTextPreservesAllMetadata() {
        val page = "journals/2026-12-01.md"
        engine.createNote(
            page,
            "- [ ] Review scheduled:: 2026-12-01 priority:: high repeat:: weekly reminder:: 09:30 ^abc123",
        )
        val block = engine.queryBlocks(BlockQuery(path = page)).single()

        engine.updateBlock(block.blockID, page, "Changed")
        val text = engine.vault.read(page)
        assertTrue(text.contains("Changed"))
        assertTrue(text.contains("scheduled:: 2026-12-01"))
        assertTrue(text.contains("priority:: high"))
        assertTrue(text.contains("repeat:: weekly"))
        assertTrue(text.contains("reminder:: 09:30"))
        assertTrue(text.contains("^abc123"))

        val updated = engine.queryBlocks(BlockQuery(path = page)).single()
        assertEquals("2026-12-01", updated.scheduled)
        assertEquals(TaskPriority.HIGH, updated.priority)
        assertEquals(TaskRepeat.WEEKLY, updated.repeat)
        assertEquals("09:30", updated.reminderTime)
    }

    @Test
    fun paragraphCanBeInsertedAfterAnotherBlock() {
        val page = "journals/2026-11-29.md"
        engine.createNote(page, "第一段\n\n第二段\n\n第三段")
        val blocks = engine.queryBlocks(BlockQuery(path = page))
        val target = blocks[0]

        val inserted = engine.insertParagraphAfter(target.blockID, "插入的段落", page)
        assertEquals("插入的段落", inserted.text)
        val reordered = engine.queryBlocks(BlockQuery(path = page)).map { it.text }
        assertEquals(listOf("第一段", "插入的段落", "第二段", "第三段"), reordered)
        assertTrue(engine.vault.read(page).contains("第一段\n插入的段落"))
    }

    @Test
    fun fencedCodeBlocksAreIndexedAndEditable() {
        val page = "pages/code.md"
        engine.createNote(
            page,
            "说明\n\n```kotlin\nfun main() {\n    println(\"hi\")\n}\n```\n\n结尾",
        )

        val blocks = engine.queryBlocks(BlockQuery(path = page))
        assertEquals(listOf("说明", "结尾"), blocks.filterNot { it.isCode }.map { it.text })
        val code = blocks.single { it.isCode }
        assertEquals("kotlin", code.codeLanguage)
        assertEquals("fun main() {\n    println(\"hi\")\n}", code.text)
        assertFalse(code.isExplicitBlock)

        engine.updateBlock(code.blockID, page, "fun main() = Unit")
        assertTrue(engine.vault.read(page).contains("```kotlin\nfun main() = Unit\n```"))

        val updated = engine.queryBlocks(BlockQuery(path = page)).single { it.isCode }
        engine.deleteParagraph(updated.blockID, page)
        val text = engine.vault.read(page)
        assertFalse(text.contains("```"))
        assertTrue(text.contains("说明"))
        assertTrue(text.contains("结尾"))
    }

    @Test
    fun excalidrawFilesAreRecognizedWithoutIndexingDrawingData() {
        val page = "Excalidraw/test.excalidraw.md"
        engine.createNote(
            page,
            "---\nexcalidraw-plugin: parsed\ntags: [excalidraw]\n---\n## Drawing\n```compressed-json\nN4IgLgpgDgpiBcIYA8DGBDANgSwCYCd0B3EAGhADcZ8BnbAewDsEAmcm+gV31TkQAswYKDXgB6MQHNsYfpwBGAOlT0AtmIBeNCtlQbs6RmPry6uA4wC0KDDgLFLUTJ2lH8MTDHQ0YNMWHRJMRZFAA5FAGYyJE9VGEYwGgQAbQBdcnQoKABlALA+UEl8PGzsDT5GTkxMch0YIgAhdFQAayKuRlwAYXpMenwEEABiADMx8ZAAX0mgA\n```\n",
        )

        val note = engine.queryNotes().single { it.path == page }
        assertTrue(note.isExcalidraw)
        assertTrue(engine.queryBlocks(BlockQuery(path = page)).isEmpty())
        assertTrue(engine.searchText("N4IgLgpgDgpiBcIYA8DGBDANgSwCYCd").isEmpty())
    }

    @Test
    fun backlinksAndOutboundLinks() {
        engine.createNote("pages/主题.md", "---\n---\n主题页")
        val journal = "journals/2026-11-29.md"
        engine.createNote(
            journal,
            "- 引用 [[主题]] 与 [[主题#^a1b2c3]] created:: 2026-11-29T14:30 ^a1b2c3",
        )

        val backlinks = engine.backlinks("pages/主题.md")
        assertEquals(2, backlinks.size)
        assertTrue(backlinks.all { it.sourcePath == journal })
        val outbound = engine.outboundLinks(journal)
        assertEquals(2, outbound.size)
        assertTrue(outbound.any { it.kind == LinkKind.BLOCK })

        val contexts = engine.backlinkContexts("pages/主题.md")
        assertEquals(1, contexts.size)
        assertTrue(contexts.first().snippet.contains("引用 [[主题]]"))
        assertNotNull(contexts.first().ref.sourceBlockID)
        assertEquals("attachments/photo.png", LinkRef.resolve("attachments/photo.png"))
        assertEquals(
            "Imported/Journey/attachments/photo.png",
            LinkRef.resolve("Imported/Journey/attachments/photo.png"),
        )
    }

    @Test
    fun reconcileNotifiesOnlyWhenItChangedSomething() {
        var calls = 0
        val listener: () -> Unit = { calls++ }
        engine.addChangeListener(listener)
        try {
            engine.reconcile()
            assertEquals(0, calls)

            engine.vault.write("# external\n", "pages/External.md")
            engine.reconcile()
            assertEquals(1, calls)
            assertTrue(engine.vault.exists("pages/External.md"))

            engine.reconcile()
            assertEquals(1, calls)
        } finally {
            engine.removeChangeListener(listener)
        }
    }

    @Test
    fun changeListenersFireAfterMutations() {
        var calls = 0
        val listener: () -> Unit = { calls++ }
        engine.addChangeListener(listener)
        try {
            engine.createNote("pages/Listen.md", "one")
            engine.updateNote("pages/Listen.md", "two")
            engine.purgeNote("pages/Listen.md")
            assertTrue(calls >= 3)
        } finally {
            engine.removeChangeListener(listener)
        }
    }

    @Test
    fun createNoteIfAbsentRefusesToOverwrite() {
        assertTrue(engine.createNoteIfAbsent("pages/Unique.md", "first"))
        assertEquals("first", engine.vault.read("pages/Unique.md"))
        assertFalse(engine.createNoteIfAbsent("pages/Unique.md", "second"))
        assertEquals("first", engine.vault.read("pages/Unique.md"))
    }

    @Test
    fun orphanPagesExcludeLinkedPages() {
        engine.createNote("pages/Orphan.md", "---\ntags: []\n---\n没有关系")
        engine.createNote("pages/Source.md", "---\ntags: []\n---\n- 链接 [[Target]]")
        engine.createNote("pages/Target.md", "---\ntags: []\n---\n目标")

        assertEquals(listOf("pages/Orphan.md"), engine.orphanPages().map { it.path })
    }

    @Test
    fun pageRelationsReportIncomingOutgoingAndBrokenLinks() {
        engine.createNote("pages/A.md", "- 链接 [[B]] 和 [[Missing]]")
        engine.createNote("pages/B.md", "- 返回 [[A]]")

        val relations = engine.pageRelations().associateBy { it.path }
        val a = relations.getValue("pages/A.md")
        assertEquals(1, a.incoming)
        assertEquals(2, a.outgoing)
        assertEquals(1, a.broken)

        val b = relations.getValue("pages/B.md")
        assertEquals(1, b.incoming)
        assertEquals(1, b.outgoing)
        assertEquals(0, b.broken)
    }

    @Test
    fun renameNoteRewritesReferencesAndMovesAssets() {
        val oldPath = "pages/Old.md"
        val newPath = "pages/New.md"
        engine.createNote(oldPath, "---\ntags: []\n---\n- 自我引用 [[Old]]")
        engine.createNote(
            "pages/Reference.md",
            "- 普通链接 [[Old]] 和带后缀 [[pages/Old.md#^abc123|别名]]",
        )
        engine.recordAsset(
            AssetRecord("attachments/pic.png", "pic.png", "abc", "image/png", 42, oldPath)
        )

        engine.moveNote(oldPath, newPath)

        assertFalse(engine.vault.exists(oldPath))
        assertTrue(engine.vault.read(newPath).contains("[[New]]"))
        val reference = engine.vault.read("pages/Reference.md")
        assertTrue(reference.contains("[[New]]"))
        assertTrue(reference.contains("[[pages/New.md#^abc123|别名]]"))
        assertEquals(newPath, engine.queryNotes().first { it.path == newPath }.path)
        assertEquals(1, engine.assets(linkedFrom = newPath).size)
    }

    // MARK: - Search

    @Test
    fun trigramSearchFindsCjkSubstrings() {
        engine.appendBlock("闪念测试中文内容 searchable", page = "journals/2026-11-29.md")
        val hits = engine.searchText("测试中文")
        assertEquals(1, hits.size)
        assertEquals("journals/2026-11-29.md", hits.first().path)

        // Two-character queries use the LIKE fallback instead of trigram MATCH.
        assertEquals(1, engine.searchText("中文").size)
        assertTrue(engine.searchText("不存在的词xyz").isEmpty())
    }

    @Test
    fun searchTextReturnsDistinctNotesBeyondFiftyBlocks() {
        engine.createNote("multi.md", "needle one\n\nneedle two\n")
        repeat(60) { index ->
            engine.createNote("bulk-$index.md", "needle body $index\n")
        }

        val hits = engine.searchText("needle", limit = 100)
        assertEquals(61, hits.size)
        assertEquals(61, hits.map { it.path }.toSet().size)
        assertEquals(1, hits.count { it.path == "multi.md" })

        // The default cap still applies when callers do not ask for more.
        assertEquals(50, engine.searchText("needle").size)
    }

    @Test
    fun queryFilterAndPagination() {
        repeat(5) { engine.appendBlock("第 $it 条 #tag${it % 2}", page = "journals/2026-11-29.md") }
        assertEquals(1, engine.queryNotes(NoteQuery(limit = 1)).size)
        assertEquals(0, engine.queryNotes(NoteQuery(limit = 1, offset = 1)).size)

        val blocks = engine.queryBlocks(BlockQuery(tag = "tag0", limit = 10))
        assertEquals(3, blocks.size)
        val paginated = engine.queryBlocks(BlockQuery(tag = "tag0", limit = 2, offset = 1))
        assertEquals(2, paginated.size)
    }

    @Test
    fun indentAndTaskToggle() {
        val page = "journals/2026-11-29.md"
        val parent = engine.appendBlock("父块", page = page)
        val child = engine.appendBlock("子块", page = page)

        val indented = engine.indentBlock(child.blockID, page, 1)
        assertEquals(1, indented.indent)
        assertTrue(engine.vault.read(page).contains("  - 子块"))

        val todo = engine.toggleTask(parent.blockID, page)
        assertEquals(TaskState.TODO, todo.taskState)
        val doing = engine.toggleTask(parent.blockID, page)
        assertEquals(TaskState.DOING, doing.taskState)
        val done = engine.toggleTask(parent.blockID, page)
        assertEquals(TaskState.DONE, done.taskState)
        val todoAgain = engine.toggleTask(parent.blockID, page)
        assertEquals(TaskState.TODO, todoAgain.taskState)
        assertTrue(engine.vault.read(page).contains("- [ ] 父块"))
    }

    @Test
    fun taskToggleCyclesThroughDoing() {
        val page = "journals/2026-11-29.md"
        engine.createNote(page, "- [ ] 三态任务")
        val original = engine.queryBlocks(BlockQuery(path = page)).single()
        val doing = engine.toggleTask(original.blockID, page)
        assertEquals(TaskState.DOING, doing.taskState)
        assertTrue(engine.vault.read(page).contains("- DOING 三态任务"))

        val done = engine.toggleTask(original.blockID, page)
        assertEquals(TaskState.DONE, done.taskState)
        assertTrue(engine.vault.read(page).contains("- [x] 三态任务"))

        val todo = engine.toggleTask(original.blockID, page)
        assertEquals(TaskState.TODO, todo.taskState)
        assertTrue(engine.vault.read(page).contains("- [ ] 三态任务"))
    }

    @Test
    fun scheduleBlockWritesDateAndUpdatesIndex() {
        val page = "pages/scheduled.md"
        engine.createNote(page, "- [ ] 重要会议")
        val block = engine.queryBlocks(BlockQuery(path = page)).single()

        val scheduled = engine.scheduleBlock(block.blockID, page, "2026-12-05")
        assertEquals("2026-12-05", scheduled.scheduled)
        assertTrue(engine.vault.read(page).contains("scheduled:: 2026-12-05"))
        assertEquals(
            block.blockID,
            engine.queryBlocks(BlockQuery(scheduledOn = "2026-12-05")).single().blockID,
        )

        val cleared = engine.scheduleBlock(block.blockID, page, null)
        assertNull(cleared.scheduled)
        assertTrue(engine.queryBlocks(BlockQuery(scheduledOn = "2026-12-05")).isEmpty())
    }

    @Test
    fun updateBlockPreservesMetadataAndIndex() {
        val page = "journals/2026-11-29.md"
        val block = engine.appendBlock("旧内容", page = page)
        val updated = engine.updateBlock(block.blockID, page, "新内容")
        assertEquals("新内容", updated.text)
        assertEquals(block.blockID, updated.blockID)
        val text = engine.vault.read(page)
        assertTrue(text.contains("新内容"))
        assertFalse(text.contains("旧内容"))
        assertFalse(text.contains("created:: "))
        assertTrue(text.contains("^${block.blockID}"))
        assertEquals("新内容", engine.queryBlocks(BlockQuery(path = page)).first().text)
    }

    @Test
    fun updateBlockPreservesTaskState() {
        val page = "journals/2026-11-29.md"
        val block = engine.appendBlock("[ ] 买菜", page = page)
        assertEquals(TaskState.TODO, block.taskState)

        val updated = engine.updateBlock(block.blockID, page, "买水果")
        assertEquals(TaskState.TODO, updated.taskState)
        assertTrue(engine.vault.read(page).contains("- [ ] 买水果 ^${block.blockID}"))
    }

    @Test
    fun updateBlockDoesNotDuplicateStructuralMarkersFromDraftText() {
        val page = "journals/2026-11-29.md"
        val task = engine.appendBlock("[ ] 买菜", page = page)
        engine.updateBlock(task.blockID, page, "[ ] 买水果")
        val paragraph = engine.appendParagraph("普通正文", page = page)
        engine.updateBlock(paragraph.blockID, page, "- 改过的正文")

        val text = engine.vault.read(page)
        assertTrue(text.contains("- [ ] 买水果 ^${task.blockID}"))
        assertTrue(text.contains("改过的正文"))
        assertFalse(text.contains("[ ] [ ]"))
        assertFalse(text.contains("- - "))
    }

    @Test
    fun appendParagraphStripsListMarkerAndStaysPlain() {
        val page = "journals/2026-11-29.md"
        val paragraph = engine.appendParagraph("- 普通正文", page = page)
        assertFalse(paragraph.isOutline)
        assertFalse(paragraph.hasExplicitID)

        val text = engine.vault.read(page)
        assertTrue(text.contains("普通正文"))
        assertFalse(text.contains("- 普通正文"))
    }

    @Test
    fun appendBlockStripsRedundantListMarker() {
        val page = "journals/2026-11-29.md"
        val block = engine.appendBlock("- [ ] 买菜", page = page)
        assertEquals(TaskState.TODO, block.taskState)
        assertEquals("买菜", block.text)

        val text = engine.vault.read(page)
        assertTrue(text.contains("- [ ] 买菜 ^${block.blockID}"))
        assertFalse(text.contains("- - "))
    }

    @Test
    fun blockTextIsNormalizedToSingleLine() {
        val page = "journals/2026-11-29.md"
        val block = engine.appendBlock("第一行\n第二行", page = page)
        assertEquals("第一行 第二行", block.text)

        val updated = engine.updateBlock(block.blockID, page, "第三行\r\n第四行")
        assertEquals("第三行 第四行", updated.text)
        assertEquals(1, engine.queryBlocks(BlockQuery(path = page)).size)
        assertTrue(engine.vault.read(page).contains("- 第三行 第四行 ^${block.blockID}"))
    }

    // MARK: - Deletion / recovery

    @Test
    fun deleteBlockMovesToArchive() {
        val page = "journals/2026-11-29.md"
        val block = engine.appendBlock("要删除的内容 #temp", page = page)
        engine.deleteBlock(block.blockID, page)

        assertFalse(engine.vault.read(page).contains("要删除的内容"))
        val archivePage = engine.vault.archivePath()
        assertTrue(engine.vault.exists(archivePage))
        val archive = engine.vault.read(archivePage)
        assertTrue(archive.contains("要删除的内容"))
        assertTrue(archive.contains("来自 [[journals/2026-11-29]]"))
        assertTrue(archive.contains("deletedAt:: "))
        assertTrue(engine.queryBlocks(BlockQuery(path = page)).isEmpty())
    }

    @Test
    fun moveBlockMovesSubtreeBetweenPages() {
        val inbox = "pages/Inbox.md"
        val target = "pages/Projects.md"
        engine.createNote(inbox, "- 整理需求\n  - 补充验收条件\n- 保留这一条")
        engine.createNote(target, "---\ntags: []\n---\n")
        val block = engine.queryBlocks(BlockQuery(path = inbox)).first { it.text == "整理需求" }

        engine.moveBlock(block.blockID, inbox, target)

        val remaining = engine.vault.read(inbox)
        val moved = engine.vault.read(target)
        assertFalse(remaining.contains("整理需求"))
        assertTrue(remaining.contains("保留这一条"))
        assertTrue(moved.contains("整理需求"))
        assertTrue(moved.contains("补充验收条件"))
    }

    @Test
    fun reorderBlockMovesSubtreeAmongSiblings() {
        val page = "pages/reorder.md"
        engine.createNote(page, "- One\n  - Child\n- Two\n- Three")
        val two = engine.queryBlocks(BlockQuery(path = page)).first { it.text == "Two" }

        engine.reorderBlock(two.blockID, page, -1)

        val texts = engine.queryBlocks(BlockQuery(path = page)).map { it.text }
        assertEquals(listOf("Two", "One", "Child", "Three"), texts)
    }

    @Test
    fun deleteBlocksArchivesSelectionInOnePass() {
        val page = "pages/multi-archive.md"
        engine.createNote(page, "- Keep\n- Remove one\n  - Child\n- Remove two")
        val blocks = engine.queryBlocks(BlockQuery(path = page))
        val ids = blocks.filter { it.text in setOf("Remove one", "Remove two") }
            .map { it.blockID }
            .toSet()

        engine.deleteBlocks(ids, page)

        assertEquals(listOf("Keep"), engine.queryBlocks(BlockQuery(path = page)).map { it.text })
        val archive = engine.vault.read(engine.vault.archivePath())
        assertTrue(archive.contains("Remove one"))
        assertTrue(archive.contains("Child"))
        assertTrue(archive.contains("Remove two"))
    }

    @Test
    fun restoreBlockFromArchive() {
        val page = "journals/2026-11-29.md"
        val block = engine.appendBlock("恢复测试内容", page = page)
        engine.deleteBlock(block.blockID, page)
        val archivePage = engine.vault.archivePath()

        val restored = engine.restoreBlock(block.blockID, archivePage, to = page)
        assertEquals(block.blockID, restored.blockID)
        assertTrue(engine.vault.read(page).contains("恢复测试内容"))
        assertFalse(engine.vault.read(archivePage).contains("恢复测试内容"))
    }

    @Test
    fun recentRecoveryCapturesAndRestoresPreviousPageContent() {
        val page = "pages/recovery.md"
        engine.createNote(page, "第一版")
        engine.updateNote(page, "第二版")

        val previous = engine.recoveryVersions(page).single()
        assertEquals("第一版", engine.restoreRecovery(page, previous.id))
        assertEquals("第一版", engine.vault.read(page))
        assertEquals(2, engine.recoveryVersions(page).size)
    }

    @Test
    fun recentRecoveryDeduplicatesAndKeepsTwentySnapshots() {
        val page = "pages/recovery-limit.md"
        engine.createNote(page, "v0")
        engine.updateNote(page, "v0")
        assertTrue(engine.recoveryVersions(page).isEmpty())

        repeat(25) { index ->
            engine.updateNote(page, "v${index + 1}")
        }
        assertEquals(20, engine.recoveryVersions(page, limit = 50).size)
    }

    @Test
    fun renameKeepsRecentRecoveryAttachedToPage() {
        val oldPath = "pages/recovery-old.md"
        val newPath = "pages/recovery-new.md"
        engine.createNote(oldPath, "旧标题")
        engine.updateNote(oldPath, "更新后的内容")
        engine.moveNote(oldPath, newPath)

        assertTrue(engine.recoveryVersions(newPath).isNotEmpty())
        assertTrue(engine.recoveryVersions(oldPath).isEmpty())
    }

    @Test
    fun recoverySnapshotsAreExcludedFromIndexAndVaultExport() {
        val page = "pages/recovery-hidden.md"
        engine.createNote(page, "第一版")
        engine.updateNote(page, "第二版")

        assertEquals(listOf(page), engine.vault.listMarkdownFiles())
        val export = File(container, "recovery-export")
        engine.exportVault(export)
        assertFalse(File(export, ".flareins").exists())
        engine.rebuild()
        assertEquals(listOf(page), engine.queryNotes().map { it.path })
    }

    @Test
    fun exportManifestIsRereadAndDetectsTampering() {
        val page = "pages/export-verify.md"
        engine.createNote(page, "导出验证内容")
        val export = File(container, "export-verify")
        val manifest = engine.exportVault(export)

        val reread = ExportManifest.fromJson(File(export, ExportManifest.FILE_NAME).readText())
        assertEquals(manifest, reread)
        manifest.verify(export)

        File(export, page).writeText("tampered")
        assertThrows(EngineError::class.java) { manifest.verify(export) }
    }

    @Test
    fun exportManifestRejectsUnsafePaths() {
        val json = """{"formatVersion":1,"createdAt":"now","totalFiles":1,"totalBytes":1,"files":[{"path":"pages/../evil.md","size":1,"sha256":"abc"}]}"""
        assertThrows(EngineError::class.java) { ExportManifest.fromJson(json) }
        val selfReferencing = """{"formatVersion":1,"createdAt":"now","totalFiles":1,"totalBytes":1,"files":[{"path":"${ExportManifest.FILE_NAME}","size":1,"sha256":"abc"}]}"""
        assertThrows(EngineError::class.java) { ExportManifest.fromJson(selfReferencing) }
    }

    @Test
    fun exportRejectsOverlappingTarget() {
        assertThrows(EngineError::class.java) { engine.exportVault(File(engine.vault.root, "export")) }
        assertThrows(EngineError::class.java) {
            engine.exportVault(requireNotNull(engine.vault.root.parentFile))
        }
    }

    @Test
    fun restoreRejectsOverlappingSource() {
        val parent = requireNotNull(engine.vault.root.parentFile)
        assertThrows(EngineError::class.java) { engine.replaceVaultContents(parent) }
    }

    @Test
    fun recoveryApisNormalizePaths() {
        val page = "pages/normalized.md"
        engine.createNote(page, "第一版")
        engine.updateNote(page, "第二版")

        val versions = engine.recoveryVersions("pages/./normalized.md")
        assertEquals(1, versions.size)
        assertEquals("第一版", engine.restoreRecovery("pages/./normalized.md", versions.single().id))
    }

    @Test
    fun importedRecoveryVersionKeepsOriginAndHash() {
        val page = "pages/imported-history.md"
        engine.createNote(page, "当前内容")
        val imported = engine.importRecoveryVersion(
            path = page,
            content = "桌面端旧版本",
            createdAt = System.currentTimeMillis(),
            remoteDevice = "Studio",
            sourceId = "123_abcdef01",
        )

        assertEquals(64, imported.sha256?.length)
        assertEquals("Studio", imported.device)
        assertEquals("123_abcdef01", imported.sourceId)
        assertEquals("桌面端旧版本", engine.restoreRecovery(page, imported.id))
    }

    @Test
    fun replaceVaultContentsRestoresFilesAndRebuildsIndex() {
        engine.createNote("pages/original.md", "原文件")
        val staged = File(container, "restore-staging").apply { mkdirs() }
        File(staged, "pages").mkdirs()
        File(staged, "pages/restored.md").writeText("---\ntags: [restored]\n---\n还原文件", Charsets.UTF_8)

        engine.replaceVaultContents(staged)

        assertFalse(engine.vault.exists("pages/original.md"))
        assertEquals("pages/restored.md", engine.queryNotes().single().path)
        assertTrue(engine.vault.read("pages/restored.md").contains("还原文件"))
        assertTrue(engine.queryNotes().single().tags.contains("restored"))
    }

    @Test
    fun purgeExpiredTrashRemovesPagesAndArchivedBlocks() {
        val page = "pages/expired.md"
        engine.createNote(page, "---\ntags: []\n---\n")
        engine.deleteNote(page)

        val journal = "journals/2026-11-29.md"
        engine.appendBlock("过期块", page = journal)
        val block = engine.queryBlocks(BlockQuery(path = journal)).single()
        engine.deleteBlock(block.blockID, journal)

        val future = Date(System.currentTimeMillis() + 2 * 60 * 1000)
        assertEquals(2, engine.purgeExpiredTrash(retentionDays = 0, now = future))
        assertFalse(engine.vault.exists(page))
        assertFalse(engine.vault.read(engine.vault.archivePath()).contains("过期块"))
    }

    @Test
    fun rebuildAfterExternalFileChange() {
        val page = "pages/external.md"
        engine.createNote(page, "原始内容")
        engine.vault.write("- 外部修改后的内容", page)
        assertEquals("原始内容", engine.queryBlocks(BlockQuery(path = page)).single().text)

        engine.rebuild()
        assertEquals(1, engine.searchText("外部修改后").size)
    }

    @Test
    fun assetMetadataOnly() {
        val page = "journals/2026-11-29.md"
        engine.createNote(page, "---\ntags: [journal]\n---\n")
        engine.recordAsset(AssetRecord("attachments/pic.png", "pic.png", "abc", "image/png", 42, page))
        val assets = engine.assets(linkedFrom = page)
        assertEquals(1, assets.size)
        assertEquals("abc", assets.first().hash)
        engine.purgeNote(page)
        assertTrue(engine.assets(linkedFrom = page).isEmpty())
    }

    @Test
    fun importAssetWritesBytesAndMetadata() {
        val page = "pages/attachments.md"
        val bytes = "attachment-body".toByteArray()
        engine.createNote(page, "---\ntags: []\n---\n")

        val asset = engine.importAsset(
            input = ByteArrayInputStream(bytes),
            path = "attachments/sample.txt",
            name = "sample.txt",
            mime = "text/plain",
            linkedFrom = page,
        )

        assertEquals("attachments/sample.txt", asset.path)
        assertEquals(bytes.size.toLong(), asset.size)
        assertEquals(64, asset.hash?.length)
        assertEquals(bytes.toList(), engine.vault.resolver.resolve(asset.path).readBytes().toList())
        assertEquals(listOf(asset), engine.assets(linkedFrom = page))

        engine.appendBlock("引用附件", page = page)
        assertEquals(listOf(asset), engine.assets(linkedFrom = page))

        val export = File(container, "export")
        engine.exportVault(export)
        assertEquals(bytes.toList(), File(export, asset.path).readBytes().toList())
    }

    // MARK: - Safety

    @Test(expected = EngineError::class)
    fun pathTraversalRejected() {
        engine.createNote("../evil.md", "x")
    }

    @Test(expected = EngineError::class)
    fun absolutePathRejected() {
        engine.createNote("/tmp/evil.md", "x")
    }

    @Test
    fun scopeIsolation() {
        val journal = "journals/2026-11-29.md"
        val page = "pages/private.md"
        engine.createNote(journal, "公开日志 #journal-only")
        engine.createNote(page, "私密页 #private-only")

        val journalOnly = Scope("journalOnly", listOf("journals"), listOf("journals"))
        assertEquals(listOf(journal), engine.queryNotes(NoteQuery(), journalOnly).map { it.path })
        assertEquals(listOf("journal-only"), engine.allTags(journalOnly))

        var blocked = false
        try {
            engine.createNote("pages/blocked.md", "x", journalOnly)
        } catch (e: EngineError) {
            blocked = e.code == EngineError.Code.PATH_OUTSIDE_WRITE_SCOPE
        }
        assertTrue(blocked)
    }

    @Test
    fun engineInitializesAndIsReady() {
        assertNotNull(engine.vault.root)
        assertTrue(engine.vault.root.exists())
    }

    @Test
    fun largeVaultRebuildAndSearchRemainConsistent() {
        repeat(1_200) { index ->
            val suffix = index.toString().padStart(4, '0')
            engine.createNote(
                "pages/bulk-$suffix.md",
                "---\ntags: [bulk]\n---\nstress-canary-$suffix",
            )
        }

        assertEquals(500, engine.queryNotes(NoteQuery(limit = 500)).size)
        assertEquals(1, engine.searchText("stress-canary-1199").size)
        assertEquals(listOf("bulk"), engine.allTags())

        engine.rebuild()

        assertEquals(1, engine.searchText("stress-canary-0000").size)
        assertEquals(1, engine.searchText("stress-canary-1199").size)
        assertEquals(listOf("bulk"), engine.allTags())
    }
}
