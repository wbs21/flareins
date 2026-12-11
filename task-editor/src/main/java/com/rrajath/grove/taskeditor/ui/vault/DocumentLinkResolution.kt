package com.rrajath.grove.taskeditor.ui.vault

import com.rrajath.grove.attachlib.attach.AttachmentFiles
import com.rrajath.grove.attachlib.attach.AttachmentIntents
import com.rrajath.grove.attachlib.attach.AttachmentLookup
import com.rrajath.grove.attachlib.attach.LocalAttachment
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.taskeditor.R
import com.rrajath.grove.taskeditor.port.TaskEditorAppPort
import com.rrajath.grove.taskeditor.port.TaskEditorIndex
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.OrgLinkParser
import com.rrajath.grove.coreorg.org.OrgLinkTarget
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreorg.vault.Notebook
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coreorg.vault.matchDenoteNotebook
import com.rrajath.grove.coreorg.vault.matchOpenedFileToNotebook
import com.rrajath.grove.taskeditor.port.TaskNoteLocation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Find a heading by exact title, then case-insensitively. */
internal fun findHeadlineByTitle(doc: OrgDocument, text: String): OrgHeadline? {
    val wanted = text.trim()
    return doc.findByTitle(wanted)
        ?: doc.headlines.firstOrNull { it.title.equals(wanted, ignoreCase = true) }
}

/** Match a link's file path to an indexed notebook (exact path, then basename). */
internal suspend fun resolveNotebook(path: String, index: TaskEditorIndex): String? {
    val known = index.notebooks()
    return matchOpenedFileToNotebook(path, known)?.fileName
}

/** Match a Denote identifier to the indexed notebook carrying it in its file name. */
internal suspend fun resolveDenote(
    identifier: String,
    currentFile: String,
    index: TaskEditorIndex,
): String? {
    val known = index.notebooks()
    return matchDenoteNotebook(identifier, known, currentFile.substringBeforeLast('/', ""))?.fileName
}

internal fun missingAttachmentMessage(name: String) = UiText.res(R.string.link_not_found, name)

/**
 * Resolves tapped org links and attachment links against the current document,
 * the note index, and the vault. Split out of [DocumentViewModel]: the view
 * model keeps the navigation callbacks, this class only decides what a target
 * means (or that it can't be resolved).
 */
internal class OrgLinkResolver(
    private val vaultFlow: StateFlow<Vault?>,
    private val index: TaskEditorIndex,
    private val dispatchers: AppDispatchers,
    private val app: TaskEditorAppPort,
    private val showToast: (UiText) -> Unit,
) {

    /**
     * Opens the file [attachment] points at with the "Open with" chooser (until
     * attachments get an in-app viewer). False when the file doesn't exist;
     * true once handled, including the no-viewer toast.
     */
    suspend fun openAttachmentLink(
        attachment: LocalAttachment,
        rawTarget: String,
        currentFile: String,
        doc: OrgDocument?,
        scopeNote: NoteRef?,
    ): Boolean {
        val store = vaultFlow.value?.fileStore() ?: return false
        val preferLines = scopeNote?.let { ref -> doc?.headlineFor(ref)?.let { it.lineIndex until doc.subtreeEndLine(it) } }
        val path = withContext(dispatchers.io) {
            AttachmentLookup(AttachmentFiles(store), app.attachConfig()).find(attachment, rawTarget, currentFile, doc, preferLines)
        } ?: return false
        when (app.openAttachment(store, path)) {
            AttachmentIntents.Result.Launched -> Unit
            AttachmentIntents.Result.NoHandler -> showToast(UiText.res(AttachmentIntents.NO_HANDLER_MESSAGE))
            AttachmentIntents.Result.Missing -> showToast(missingAttachmentMessage(attachment.fileName))
        }
        return true
    }

    suspend fun resolve(
        rawTarget: String,
        currentFile: String,
        doc: OrgDocument?,
    ): LinkResolution {
        val vault = vaultFlow.value

        fun noteIn(file: String, headline: OrgHeadline) =
            LinkResolution.Note(NoteRef(file, headline.lineIndex, headline.customId ?: headline.id))
        // [id] is the heading's :ID:/:CUSTOM_ID: when known, so the ref re-resolves
        // by id even if the indexed line has drifted (see OrgDocument.headlineFor).
        fun noteAt(key: TaskNoteLocation, id: String? = null) =
            LinkResolution.Note(NoteRef(key.fileName, key.lineIndex, id))
        // A `::*heading` / `::#custom-id` search inside a [file] that resolved.
        // If the heading is gone, the file's outline is the best graceful
        // landing rather than a dead end.
        suspend fun headingIn(file: String, text: String): LinkResolution {
            val headline = vault?.open(file)?.let { findHeadlineByTitle(it, text) }
            return if (headline != null) noteIn(file, headline) else LinkResolution.Outline(file)
        }
        suspend fun customIdIn(file: String, customId: String): LinkResolution {
            val headline = vault?.open(file)?.findByCustomId(customId)
            return if (headline != null) noteIn(file, headline) else LinkResolution.Outline(file)
        }

        return when (val t = OrgLinkParser.parse(rawTarget, currentFile)) {
            is OrgLinkTarget.External -> LinkResolution.External(t.uri)

            is OrgLinkTarget.Id -> {
                doc?.findById(t.id)?.let { return noteIn(currentFile, it) }
                // A file-level `:ID:` (the leading property drawer) targets the
                // whole file: land on its outline, the way `[[file:…]]` does.
                if (doc?.fileId == t.id) return LinkResolution.Outline(currentFile)
                index.noteLocationByOrgId(t.id)?.let { return noteAt(it, t.id) }
                index.notebookByOrgId(t.id)?.let { return LinkResolution.Outline(it) }
                LinkResolution.NotFound("id:${t.id}")
            }

            is OrgLinkTarget.CustomId -> {
                doc?.findByCustomId(t.customId)?.let { return noteIn(currentFile, it) }
                index.noteLocationByCustomId(t.customId)?.let { return noteAt(it, t.customId) }
                LinkResolution.NotFound("#${t.customId}")
            }

            is OrgLinkTarget.Heading -> {
                doc?.let { findHeadlineByTitle(it, t.text) }?.let { return noteIn(currentFile, it) }
                LinkResolution.NotFound(t.text)
            }

            is OrgLinkTarget.File ->
                resolveNotebook(t.path, index)?.let { LinkResolution.Outline(it) }
                    ?: LinkResolution.NotFound(t.path)

            is OrgLinkTarget.FileHeading -> {
                val file = resolveNotebook(t.path, index) ?: return LinkResolution.NotFound(t.path)
                headingIn(file, t.text)
            }

            is OrgLinkTarget.FileCustomId -> {
                val file = resolveNotebook(t.path, index) ?: return LinkResolution.NotFound(t.path)
                customIdIn(file, t.customId)
            }

            is OrgLinkTarget.Denote ->
                resolveDenote(t.identifier, currentFile, index)?.let { LinkResolution.Outline(it) }
                    ?: LinkResolution.NotFound("denote:${t.identifier}")

            is OrgLinkTarget.DenoteHeading -> {
                val file = resolveDenote(t.identifier, currentFile, index)
                    ?: return LinkResolution.NotFound("denote:${t.identifier}")
                headingIn(file, t.text)
            }

            is OrgLinkTarget.DenoteCustomId -> {
                val file = resolveDenote(t.identifier, currentFile, index)
                    ?: return LinkResolution.NotFound("denote:${t.identifier}")
                customIdIn(file, t.customId)
            }

            is OrgLinkTarget.Attachment -> {
                // Reached when attachments are off (or the file wasn't found and
                // [openOrgLink] already said so): keep the old fuzzy-link behavior,
                // a same-titled heading else a toast with the raw target.
                val text = rawTarget.trim()
                doc?.let { findHeadlineByTitle(it, text) }?.let { return noteIn(currentFile, it) }
                LinkResolution.NotFound(text)
            }

            is OrgLinkTarget.Fuzzy -> {
                // A no-scheme `[[Heading]]` link only ever targets a heading in
                // the current file (like `[[*Heading]]`, minus the leading star).
                doc?.let { findHeadlineByTitle(it, t.text) }?.let { return noteIn(currentFile, it) }
                LinkResolution.NotFound(t.text)
            }
        }
    }
}
