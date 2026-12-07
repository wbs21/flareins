package com.rrajath.grove.ui.vault

import com.rrajath.grove.data.matches
import com.rrajath.grove.org.INTRO_LINE_INDEX
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import kotlinx.coroutines.flow.first

/**
 * Note identity: "fileName@headlineLineIndex[#customId]". [lineIndex] is a snapshot from
 * whenever this ref was created (e.g. a favorite added earlier, or an outline row tapped just
 * now); it can go stale if the file was edited externally (this app's primary edit path) or
 * elsewhere in-app between then and when the ref is resolved. [customId] — the heading's
 * `:CUSTOM_ID:`/`:ID:`, when known — is the stable identity to resolve against; see
 * [OrgDocument.headlineFor]. Null for refs with no id at hand (fresh outline taps resolve
 * against the live doc so [lineIndex] alone is already correct there).
 */
data class NoteRef(val fileName: String, val lineIndex: Int, val customId: String? = null) {
    fun encode(): String = if (customId != null) "$fileName@$lineIndex#$customId" else "$fileName@$lineIndex"

    /** True when this ref points at the file's intro (see [INTRO_LINE_INDEX]). */
    val isIntro: Boolean get() = lineIndex == INTRO_LINE_INDEX

    companion object {
        /** A ref to [fileName]'s intro: its heading-less content. */
        fun intro(fileName: String) = NoteRef(fileName, INTRO_LINE_INDEX)

        fun decode(noteId: String): NoteRef? {
            val hash = noteId.indexOf('#')
            val base = if (hash >= 0) noteId.substring(0, hash) else noteId
            val customId = if (hash >= 0) noteId.substring(hash + 1).takeIf { it.isNotEmpty() } else null
            val at = base.lastIndexOf('@')
            if (at <= 0) return null
            val line = base.substring(at + 1).toIntOrNull() ?: return null
            return NoteRef(base.substring(0, at), line, customId)
        }
    }
}

fun OrgDocument.headlineAtLine(lineIndex: Int): OrgHeadline? =
    headlines.firstOrNull { it.lineIndex == lineIndex }

/**
 * The heading a row read from the index at [lineIndex] with [title] means, in
 * this freshly read document. The index can lag the file (a sync or another
 * device changed it since), so the line alone may now hold another heading:
 * use it only when its title still matches, else the one heading in the file
 * with that title, else null (gone, renamed or ambiguous), and the caller
 * must not write.
 */
fun OrgDocument.relocateHeadline(lineIndex: Int, title: String): OrgHeadline? =
    headlineAtLine(lineIndex)?.takeIf { it.title == title }
        ?: headlines.filter { it.title == title }.singleOrNull()

/**
 * Resolves a [NoteRef] to its headline. Tries [NoteRef.customId] first (via `:CUSTOM_ID:` then
 * `:ID:`), which stays correct even when [NoteRef.lineIndex] has drifted from an external edit;
 * falls back to a raw line lookup when there's no id (older favorites, refs created directly
 * from a just-loaded doc, or an id search that came up empty).
 */
fun OrgDocument.headlineFor(ref: NoteRef): OrgHeadline? {
    val byId = ref.customId?.let { findByCustomId(it) ?: findById(it) }
    return byId ?: headlineAtLine(ref.lineIndex)
}
