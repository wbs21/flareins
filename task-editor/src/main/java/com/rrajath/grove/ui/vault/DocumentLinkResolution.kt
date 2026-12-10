package com.rrajath.grove.taskeditor.ui.vault

import com.rrajath.grove.taskeditor.R
import com.rrajath.grove.coredata.data.IndexDao
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreorg.vault.Notebook
import com.rrajath.grove.coreorg.vault.matchDenoteNotebook
import com.rrajath.grove.coreorg.vault.matchOpenedFileToNotebook

/** Find a heading by exact title, then case-insensitively. */
internal fun findHeadlineByTitle(doc: OrgDocument, text: String): OrgHeadline? {
    val wanted = text.trim()
    return doc.findByTitle(wanted)
        ?: doc.headlines.firstOrNull { it.title.equals(wanted, ignoreCase = true) }
}

/** Match a link's file path to an indexed notebook (exact path, then basename). */
internal suspend fun resolveNotebook(path: String, dao: IndexDao): String? {
    val known = dao.notebooks().map { Notebook(it.fileName, it.noteCount, it.lastModified) }
    return matchOpenedFileToNotebook(path, known)?.fileName
}

/** Match a Denote identifier to the indexed notebook carrying it in its file name. */
internal suspend fun resolveDenote(
    identifier: String,
    currentFile: String,
    dao: IndexDao,
): String? {
    val known = dao.notebooks().map { Notebook(it.fileName, it.noteCount, it.lastModified) }
    return matchDenoteNotebook(identifier, known, currentFile.substringBeforeLast('/', ""))?.fileName
}

internal fun missingAttachmentMessage(name: String) = UiText.res(R.string.link_not_found, name)
