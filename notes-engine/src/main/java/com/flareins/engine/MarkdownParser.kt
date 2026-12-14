package com.flareins.engine

/** One `[[wiki]]` / `![[embed]]` occurrence found in a block or heading. */
data class ParsedLink(
    val target: String,
    val heading: String?,
    val blockID: String?,
    val isEmbed: Boolean,
    val raw: String,
)

/** One outline block (`- ...`) parsed from a page. IDs use Obsidian `^blockid`. */
data class ParsedBlock(
    val blockID: String,
    val hasExplicitID: Boolean,
    val line: Int,
    val indent: Int,
    val text: String,
    val taskState: TaskState,
    val created: String?,
    val scheduled: String?,
    val priority: TaskPriority,
    val repeat: TaskRepeat,
    val reminderTime: String?,
    val tags: List<String>,
    val links: List<ParsedLink>,
    val parentBlockID: String?,
    val isOutline: Boolean,
    val isCode: Boolean = false,
    val codeLanguage: String? = null,
)

data class ParsedNote(
    val frontmatter: Frontmatter,
    val body: String,
    val blocks: List<ParsedBlock>,
    val links: List<ParsedLink>,
    val tags: List<String>,
    val title: String?,
    /** Frontmatter `title`, which may differ from the body H1 in [title]. */
    val frontmatterTitle: String? = null,
    /** First local image target in the body, e.g. `attachments/photo.png`. */
    val firstImage: String? = null,
)

/** Parses Obsidian-native Markdown into frontmatter, outline blocks, links and tags. */
object MarkdownParser {
    private val LIST_REGEX = Regex("^([ \\t]*)([-*+])\\s+(.*)$")
    private val ID_REGEX = Regex("\\^([A-Za-z0-9][A-Za-z0-9_-]*)\\s*$")
    private val WORD_TASK_REGEX = Regex("^(TODO|DOING|DONE|WAIT|CANCELED|CANCELLED)\\s+(.*)$")
    private val CREATED_REGEX = Regex("created::\\s*(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2})")
    private val SCHEDULED_REGEX = Regex(
        "(?:scheduled::\\s*|SCHEDULED:\\s*<)(\\d{4}-\\d{2}-\\d{2})>?",
        RegexOption.IGNORE_CASE,
    )
    private val PRIORITY_REGEX = Regex("priority::\\s*(low|medium|high)", RegexOption.IGNORE_CASE)
    private val REPEAT_REGEX = Regex("repeat::\\s*(daily|weekly|monthly)", RegexOption.IGNORE_CASE)
    private val REMINDER_REGEX = Regex("reminder::\\s*((?:[01]\\d|2[0-3]):[0-5]\\d)", RegexOption.IGNORE_CASE)
    private val TAG_REGEX = Regex("(?<![\\w/])#([\\p{L}\\p{N}_/-]+)")
    private val LINK_REGEX = Regex("(!?)\\[\\[([^\\]]+)\\]\\]")
    private val WIKI_STRIP_REGEX = Regex("\\[\\[[^\\]]*\\]\\]")
    private val WIKI_IMAGE_REGEX = Regex("""!\[\[([^\]|#]+)(?:[|#][^\]]*)?]]""")
    private val MD_IMAGE_REGEX = Regex("""!\[[^\]]*]\(([^)\s]+)(?:\s+"[^"]*")?\)""")
    private val IMAGE_EXTENSION_REGEX = Regex("""\.(png|jpe?g|webp|gif|bmp|heic|heif|avif)$""", RegexOption.IGNORE_CASE)
    private val INLINE_CODE_REGEX = Regex("(`+)[^\\n]*?\\1")

    fun parse(text: String, path: String): ParsedNote {
        val split = Frontmatter.split(text)
        val fm = split.first
        val body = split.second
        if (path.endsWith(".excalidraw.md", ignoreCase = true)) {
            return ParsedNote(
                frontmatter = fm,
                body = body,
                blocks = emptyList(),
                links = emptyList(),
                tags = fm.tags.sorted(),
                title = path.substringAfterLast('/').removeSuffix(".excalidraw.md"),
                frontmatterTitle = fm.scalarValue("title"),
                firstImage = null,
            )
        }
        val lines = body.split("\n").map { it.replace("\r", "") }

        val blocks = mutableListOf<ParsedBlock>()
        val allLinks = mutableListOf<ParsedLink>()
        var title: String? = null
        var fenceStartLine: Int? = null
        var fenceMarker: String? = null
        var codeLanguage: String? = null
        val codeLines = mutableListOf<String>()
        // Line numbers refer to the whole document, including the frontmatter fence.
        val frontmatterOffset = if (fm.lines.isEmpty()) 0 else fm.lines.size + 2
        // Stack of (indent, blockID) used to resolve parents.
        val stack = ArrayDeque<Pair<Int, String>>()

        fun flushCodeBlock() {
            val start = fenceStartLine ?: return
            val code = codeLines.joinToString("\n")
            if (code.isNotBlank()) {
                blocks.add(
                    ParsedBlock(
                        blockID = "code-${stableHash(path)}-$start",
                        hasExplicitID = false,
                        line = start,
                        indent = 0,
                        text = code,
                        taskState = TaskState.NONE,
                        created = null,
                        scheduled = null,
                        priority = TaskPriority.NONE,
                        repeat = TaskRepeat.NONE,
                        reminderTime = null,
                        tags = emptyList(),
                        links = emptyList(),
                        parentBlockID = null,
                        isOutline = false,
                        isCode = true,
                        codeLanguage = codeLanguage,
                    )
                )
            }
            fenceStartLine = null
            fenceMarker = null
            codeLanguage = null
            codeLines.clear()
        }

        for ((offset, line) in lines.withIndex()) {
            val lineNumber = offset + 1 + frontmatterOffset
            val trimmed = line.trim()
            val openFence = fenceMarker
            if (openFence != null) {
                val fenceChar = openFence.first()
                val isClosing = trimmed.length >= openFence.length &&
                    trimmed.all { it == fenceChar }
                if (isClosing) {
                    flushCodeBlock()
                } else {
                    codeLines.add(line)
                }
                continue
            }
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fenceStartLine = lineNumber
                fenceMarker = if (trimmed.startsWith("```")) "```" else "~~~"
                codeLanguage = trimmed.removePrefix(fenceMarker!!).trim().ifBlank { null }
                codeLines.clear()
                continue
            }

            if (title == null && trimmed.startsWith("# ")) {
                title = trimmed.drop(2).trim()
                continue
            }

            val listMatch = LIST_REGEX.find(line)
            if (listMatch == null && trimmed.isEmpty()) continue
            val indent = listMatch?.let { indentWidth(it.groupValues[1]) / 2 } ?: 0
            var content = listMatch?.groupValues?.get(3) ?: trimmed
            val isOutline = listMatch != null

            var taskState = TaskState.NONE
            if (isOutline && content.startsWith("[ ] ")) {
                taskState = TaskState.TODO
                content = content.drop(4)
            } else if (isOutline && (content.startsWith("[x] ") || content.startsWith("[X] "))) {
                taskState = TaskState.DONE
                content = content.drop(4)
            } else if (isOutline) {
                WORD_TASK_REGEX.find(content)?.let { match ->
                    taskState = when (match.groupValues[1]) {
                        "TODO" -> TaskState.TODO
                        "DOING" -> TaskState.DOING
                        "DONE" -> TaskState.DONE
                        "WAIT" -> TaskState.WAITING
                        else -> TaskState.CANCELED
                    }
                    content = match.groupValues[2]
                }
            }

            var explicitID: String? = null
            ID_REGEX.find(content)?.let { idMatch ->
                explicitID = idMatch.groupValues[1]
                content = content.removeRange(idMatch.range)
            }

            var created: String? = null
            CREATED_REGEX.find(content)?.let { createdMatch ->
                created = createdMatch.groupValues[1]
                content = content.removeRange(createdMatch.range)
            }

            var scheduled: String? = null
            SCHEDULED_REGEX.find(content)?.let { scheduledMatch ->
                scheduled = scheduledMatch.groupValues[1]
                content = content.removeRange(scheduledMatch.range)
            }

            var priority = TaskPriority.NONE
            PRIORITY_REGEX.find(content)?.let { priorityMatch ->
                priority = TaskPriority.fromMarker(priorityMatch.groupValues[1])
                content = content.removeRange(priorityMatch.range)
            }

            var repeat = TaskRepeat.NONE
            REPEAT_REGEX.find(content)?.let { repeatMatch ->
                repeat = TaskRepeat.fromMarker(repeatMatch.groupValues[1])
                content = content.removeRange(repeatMatch.range)
            }

            var reminderTime: String? = null
            REMINDER_REGEX.find(content)?.let { reminderMatch ->
                reminderTime = reminderMatch.groupValues[1]
                content = content.removeRange(reminderMatch.range)
            }

            val links = parseLinks(content)
            allLinks.addAll(links)

            val withoutLinks = WIKI_STRIP_REGEX.replace(content, " ")
            val tags = parseTags(withoutLinks)

            while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeLast()
            val parentID = stack.lastOrNull()?.second
            val blockID = explicitID ?: "${if (isOutline) "auto" else "plain"}-${stableHash(path)}-$lineNumber"
            blocks.add(
                ParsedBlock(
                    blockID = blockID,
                    hasExplicitID = explicitID != null,
                    line = lineNumber,
                    indent = indent,
                    text = content.trim(),
                    taskState = taskState,
                    created = created,
                    scheduled = scheduled,
                    priority = priority,
                    repeat = repeat,
                    reminderTime = reminderTime,
                    tags = tags,
                    links = links,
                    parentBlockID = parentID,
                    isOutline = isOutline,
                )
            )
            stack.addLast(indent to blockID)
        }
        flushCodeBlock()

        val bodyTags = blocks.flatMap { it.tags }.toSet().sorted()
        allLinks.addAll(parseLinks(title ?: ""))
        return ParsedNote(
            frontmatter = fm,
            body = body,
            blocks = blocks,
            links = allLinks,
            tags = (fm.tags + bodyTags).toSet().sorted(),
            title = title,
            frontmatterTitle = fm.scalarValue("title"),
            firstImage = firstImage(body),
        )
    }

    private fun firstImage(body: String): String? {
        // Code samples often mention ![[image.png]] without embedding anything.
        val prose = stripCode(body)
        val raw = WIKI_IMAGE_REGEX.find(prose)?.groupValues?.get(1)
            ?: MD_IMAGE_REGEX.find(prose)?.groupValues?.get(1)
            ?: return null
        val target = raw.trim().substringBefore('|').substringBefore('#').trim()
        if (target.isEmpty()) return null
        if (target.startsWith("http://", true) || target.startsWith("https://", true) ||
            target.startsWith("data:", true)
        ) return null
        if (!IMAGE_EXTENSION_REGEX.containsMatchIn(target)) return null
        return target
    }

    /** Body with fenced blocks and inline code spans blanked out. */
    private fun stripCode(body: String): String {
        val prose = StringBuilder()
        var fence: String? = null
        for (line in body.split("\n")) {
            val trimmed = line.trim()
            val open = fence
            if (open != null) {
                if (trimmed.length >= open.length &&
                    trimmed.startsWith(open) &&
                    trimmed.all { it == open.first() }
                ) {
                    fence = null
                }
                continue
            }
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fence = trimmed.take(3)
                continue
            }
            prose.append(line).append('\n')
        }
        return INLINE_CODE_REGEX.replace(prose.toString(), " ")
    }

    private fun indentWidth(prefix: String): Int =
        prefix.fold(0) { width, character -> width + if (character == '\t') 2 else 1 }

    private fun parseLinks(text: String): List<ParsedLink> {
        if (text.isEmpty()) return emptyList()
        return LINK_REGEX.findAll(text).mapNotNull { match ->
            val raw = match.groupValues[0]
            val isEmbed = match.groupValues[1] == "!"
            val destination = match.groupValues[2].trim()
            val parts = destination.split("#", limit = 2)
            val page = parts[0].trim()
            if (page.isEmpty()) return@mapNotNull null
            var heading: String? = null
            var blockID: String? = null
            if (parts.size == 2) {
                val suffix = parts[1].trim()
                if (suffix.startsWith("^")) blockID = suffix.drop(1)
                else if (suffix.isNotEmpty()) heading = suffix
            }
            ParsedLink(
                target = page,
                heading = heading,
                blockID = blockID,
                isEmbed = isEmbed,
                raw = raw,
            )
        }.toList()
    }

    private fun parseTags(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return TAG_REGEX.findAll(text).map { it.groupValues[1] }.toList()
    }

    /** Small stable hash (djb2) so synthetic block IDs need no crypto dependency. */
    private fun stableHash(text: String): String {
        var hash = 5381u
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            hash = hash * 33u + byte.toUInt()
        }
        return "%08x".format(hash.toLong() and 0xffffffffL)
    }
}
