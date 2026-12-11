package com.rrajath.grove.taskeditor.ui.vault

import android.content.Intent
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.orgeditorui.R as EditorUiR
import com.rrajath.grove.taskeditor.R
import com.rrajath.grove.attachlib.attach.AttachmentBase
import com.rrajath.grove.attachlib.attach.AttachmentInventory
import com.rrajath.grove.attachlib.attach.AttachmentLink
import com.rrajath.grove.attachlib.attach.DirPin
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.attachlib.attach.FollowAction
import com.rrajath.grove.attachlib.attach.orgIdsIn
import com.rrajath.grove.coreorg.clock.ClockFix
import com.rrajath.grove.taskeditor.ui.clock.ClockAction
import com.rrajath.grove.taskeditor.ui.clock.ClockActions
import com.rrajath.grove.coreorg.clock.ClockResult
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.RunningClock
import com.rrajath.grove.coreorg.org.ArchiveTarget
import com.rrajath.grove.coreorg.org.LocalDates
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.org.OrgMutations
import com.rrajath.grove.coreorg.org.OrgParser
import com.rrajath.grove.coreorg.org.headingRemap
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.clocks
import com.rrajath.grove.coreorg.org.runningClock
import com.rrajath.grove.coreorg.org.warmClockCaches
import com.rrajath.grove.coreorg.org.advancedRepeatingPlanning
import com.rrajath.grove.coreorg.org.nextRepeatOccurrence
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.taskeditor.ui.util.markedDoneMessage
import com.rrajath.grove.taskeditor.port.TaskEditorAppPort
import com.rrajath.grove.taskeditor.port.TaskEditorClock
import com.rrajath.grove.taskeditor.port.TaskEditorIndex
import com.rrajath.grove.taskeditor.port.TaskEditorSettings
import com.rrajath.grove.coreorg.vault.undoFilesNow
import com.rrajath.grove.coreorg.vault.UndoFile
import com.rrajath.grove.taskeditor.vault.AutoArchive
import com.rrajath.grove.taskeditor.vault.StateChangeResult
import com.rrajath.grove.coreorg.vault.Vault
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.rrajath.grove.coreui.ui.vault.OutlineSnack
import com.rrajath.grove.coreui.ui.vault.OutlineToast
import com.rrajath.grove.orgeditorui.ui.vault.RefileUiState
import com.rrajath.grove.orgeditorui.ui.vault.headlineAtLine
import com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel.UndoSnapshot

fun DocumentViewModel.undo() {
        if (undoSnapshot == null) return
        val vault = vaultFlow.value ?: return
        // Restores whole files, so no line it was asked with needs following.
        mutate(followLines = false) {
            // Read under the lock: an edit that was still running when UNDO was
            // tapped has replaced the snapshot with its own by now.
            val snap = undoSnapshot ?: return@mutate
            undoSnapshot = null
            _snack.value = null
            // A sync or another edit changed a file since: restoring would drop it.
            // Checked before anything below lets go of the editor's buffer.
            val guardChanged = withContext(dispatchers.io) {
                snap.guard?.let { guard ->
                    for (entry in guard) {
                        if (vault.open(entry.fileName)?.text != entry.after) return@withContext true
                    }
                    false
                } ?: false
            }
            if (guardChanged) {
                showToast(UiText.res(R.string.undo_file_changed))
                return@mutate
            }
            // The focused line indexes the pre-undo document; don't let the
            // command bar act on whatever headline lands there after restore.
            _selectedLines.value = emptySet()
            // The snapshot predates whatever the editor is holding, so restoring it
            // would put the file back behind an unsaved buffer that could then clobber
            // it again; the editor lets go of the buffer instead.
            if (pending.edit != null) {
                pending.persistAndClear()
            }
            snap.cancelOnUndo?.cancel()
            val currentTexts = if (snap.files.size > 1) {
                withContext(dispatchers.io) {
                    snap.files.associate { (name, _) ->
                        name to if (name == loaded.fileName) loaded.document.text else vault.open(name)?.text
                    }
                }
            } else {
                emptyMap()
            }
            val rewrites = if (snap.files.size > 1) {
                snap.files.mapNotNull { (name, text) ->
                    currentTexts[name]?.let { FileRewrite(name, it, text) }
                }
            } else {
                emptyList()
            }
            withContext(dispatchers.io) {
                snap.files.forEach { (name, text) -> vault.save(name, text) }
            }
            snap.files.forEach { (name, text) ->
                sync.requestReindex(name, text, "undo")
            }
            followAttachments(rewrites, FollowAction.Undone)
            snap.files.firstOrNull { it.first == loaded.fileName }?.let { (_, text) ->
                val doc = withContext(dispatchers.default) {
                    OrgParser.parse(text, loaded.document.keywords)
                }
                publish(loaded.fileName, loaded.document, doc)
            }
            showToast(UiText.res(R.string.outline_undone))
        }
    }

    /**
     * A metadata action was invoked on a file's intro, the heading-less content
     * before its first heading, which has
     * no headline to hang metadata on. In one atomic edit: insert a blank
     * top-level heading directly above the content (so the content becomes its
     * body), then apply [mutate] to that heading. [describe] is the metadata
     * action's own toast (shown alongside the "added a heading" snack).
     * Publishes the new heading's line via [introPromotedLine] so the read
     * screen can re-open it as a normal note. Undoable in a single step.
     */
fun DocumentViewModel.withIntroHeading(describe: String, mutate: (OrgDocument, OrgHeadline) -> String) {
        vaultFlow.value ?: return
        this.mutate {
            if (!loaded.document.hasIntro) return@mutate
            val (finalText, newLine, finalDoc) = withContext(dispatchers.default) {
                val (wrapped, line) = OrgMutations.wrapIntroInHeading(loaded.document)
                val wrappedDoc = OrgParser.parse(wrapped, loaded.document.keywords)
                val h = wrappedDoc.headlineAtLine(line)
                    ?: return@withContext Triple(wrapped, line, wrappedDoc)
                val text = mutate(wrappedDoc, h)
                Triple(text, line, OrgParser.parse(text, loaded.document.keywords))
            }
            undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
            publish(loaded.fileName, loaded.document, finalDoc)
            saveDoc(loaded.fileName, finalText, "intro promoted to heading", finalDoc)
            showSnack(UiText.res(R.string.outline_intro_heading_added))
            if (describe.isNotEmpty()) showToast(describe)
            _introPromotedLine.value = newLine
        }
    }

    /**
     * Apply an undoable structural edit to each heading at [lines] (see
     * [OrgMutations.applyToEach]): one undo snapshot for the whole batch, publish
     * the in-memory parse immediately, persist and sync in the background. The
     * selection follows the headings to their new lines.
     */
internal fun DocumentViewModel.applyStructure(
        lines: Set<Int>,
        op: OrgMutations.StructureOp,
        text: StructureText,
        afterUndoWindow: (suspend (fileName: String) -> Unit)? = null,
    ) {
        vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val result = withContext(dispatchers.default) {
                OrgMutations.applyToEach(loaded.document, lines, op)
            }
            if (result == null) {
                text.blocked?.let(::showToast)
                return@mutate
            }
            // Not viewModelScope: leaving the screen before the window ends
            // doesn't cancel what the user confirmed; only UNDO does.
            val deferred = afterUndoWindow?.let { work ->
                val fileName = loaded.fileName
                app.appScope.launch {
                    delay(DocumentViewModel.UNDO_WINDOW_MS)
                    work(fileName)
                }
            }
            undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text), deferred)
            _selectedLines.value = _selectedLines.value.mapNotNull(result.remap).toSet()
            publish(loaded.fileName, loaded.document, result.doc, result.remap)
            saveDoc(loaded.fileName, result.text, "outline edit", result.doc)
            showSnack(
                when {
                    result.attempted == 1 -> UiText.res(text.single)
                    result.applied == result.attempted -> UiText.plural(text.all, result.applied)
                    else -> UiText.plural(text.partial, result.attempted, result.applied, result.attempted)
                }
            )
        }
    }

fun DocumentViewModel.moveUp(headline: OrgHeadline) = moveUp(setOf(headline.lineIndex))
fun DocumentViewModel.moveDown(headline: OrgHeadline) = moveDown(setOf(headline.lineIndex))
fun DocumentViewModel.promote(headline: OrgHeadline) = promote(setOf(headline.lineIndex))
fun DocumentViewModel.demote(headline: OrgHeadline) = demote(setOf(headline.lineIndex))
fun DocumentViewModel.deleteNote(headline: OrgHeadline) = deleteNotes(setOf(headline.lineIndex))

    /**
     * The messages of one [applyStructure] command: [single] when one heading
     * moved, [all] (count = moved) when every selected one did, [partial]
     * (count = selected; args moved, selected) otherwise, and [blocked] when
     * none could (null = no toast).
     */
    internal class StructureText(
        @StringRes val single: Int,
        @PluralsRes val all: Int,
        @PluralsRes val partial: Int,
        val blocked: UiText?,
    )

fun DocumentViewModel.moveUp(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.MOVE_UP,
        StructureText(
            R.string.outline_moved_up, R.plurals.outline_moved_up_n, R.plurals.outline_moved_up_partial,
            UiText.res(R.string.outline_move_blocked),
        ),
    )

fun DocumentViewModel.moveDown(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.MOVE_DOWN,
        StructureText(
            R.string.outline_moved_down, R.plurals.outline_moved_down_n, R.plurals.outline_moved_down_partial,
            UiText.res(R.string.outline_move_blocked),
        ),
    )

fun DocumentViewModel.promote(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.PROMOTE,
        StructureText(
            R.string.outline_promoted, R.plurals.outline_promoted_n, R.plurals.outline_promoted_partial,
            UiText.res(R.string.outline_promote_blocked),
        ),
    )

fun DocumentViewModel.demote(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.DEMOTE,
        StructureText(
            R.string.outline_demoted, R.plurals.outline_demoted_n, R.plurals.outline_demoted_partial,
            UiText.res(if (lines.size > 1) R.string.outline_demote_blocked_many else R.string.outline_demote_blocked_one),
        ),
    )

    /**
     * Delete the subtrees at [lines] (undoable). With [attachments] (the user
     * ticked "Also delete attachments" in the 1n-style sheet), their attach dirs
     * are deleted once the UNDO window runs out; UNDO cancels that. Each dir is
     * re-checked right before: one whose ID turned up again in the file or in
     * another file of the same directory is kept.
     */
fun DocumentViewModel.deleteNotes(lines: Set<Int>, attachments: AttachmentInventory? = null) {
        val lifecycle = app.attachmentLifecycle()
        val work: (suspend (String) -> Unit)? =
            if (lifecycle == null || attachments == null || attachments.isEmpty) null else { fileName ->
                val vault = vaultFlow.value
                withContext(dispatchers.io) {
                    val ids = vault?.open(fileName)?.text?.let(::orgIdsIn).orEmpty()
                    runCatching {
                        lifecycle.deleteDirs(fileName, attachments) { id -> id in ids || lifecycle.heldInDir(fileName, id) }
                    }
                }
            }
        applyStructure(
            lines, OrgMutations.StructureOp.DELETE,
            StructureText(
                R.string.outline_note_deleted, R.plurals.outline_deleted_n, R.plurals.outline_deleted_partial,
                blocked = null,
            ),
            afterUndoWindow = work,
        )
    }

    /**
     * The attach dirs the subtrees at [lines] own (design 10.4), for the Outline
     * delete sheet. Empty when attachments are off or there are none, in which
     * case the plain delete dialog shows.
     */
suspend fun DocumentViewModel.headingDeleteAttachments(lines: Set<Int>): AttachmentInventory {
        val lifecycle = app.attachmentLifecycle() ?: return AttachmentInventory.Empty
        val loaded = _state.value as? DocumentUiState.Loaded ?: return AttachmentInventory.Empty
        return withContext(dispatchers.io) {
            runCatching { lifecycle.inventoryForSubtrees(loaded.fileName, loaded.document, lines) }
                .getOrDefault(AttachmentInventory.Empty)
        }
    }

    /** Create a blank child note and report its line index so the caller can open the editor. */
fun DocumentViewModel.newChild(headline: OrgHeadline, onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        this.headline(headline)?.let { OrgMutations.newChild(doc, it, "", options) }
    }

    /** Insert menu: blank sibling note immediately above [headline] (same level). */
fun DocumentViewModel.insertSiblingAbove(headline: OrgHeadline, onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        this.headline(headline)?.let { OrgMutations.insertSiblingAbove(doc, it, "", options) }
    }

    /** Insert menu: blank sibling note immediately below [headline]'s subtree (same level). */
fun DocumentViewModel.insertSiblingBelow(headline: OrgHeadline, onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        this.headline(headline)?.let { OrgMutations.insertSiblingBelow(doc, it, "", options) }
    }

    /** Outline FAB: add a blank top-level note to this notebook (PRD §5.3). */
fun DocumentViewModel.newTopLevelNote(onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        OrgMutations.newTopLevel(doc, "", options)
    }

    /** [insert] returns the new text and the new heading's line, or null when its anchor heading is gone. */
internal fun DocumentViewModel.newNote(
        onCreated: (Int) -> Unit,
        insert: Mutation.(OrgDocument, OrgMutations.NewNoteOptions) -> Pair<String, Int>?,
    ) {
        vaultFlow.value ?: return
        mutate {
            val settings = settings.settings.first()
            val (newText, lineIndex) = insert(
                loaded.document,
                OrgMutations.NewNoteOptions(
                    id = if (settings.addIdToNewNotes) orgIds(1).single() else null,
                    createdAt = if (settings.addCreatedToNewNotes) LocalDateTime.now() else null,
                ),
            ) ?: return@mutate
            val newDoc = withContext(dispatchers.default) {
                OrgParser.parse(newText, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "note added", newDoc)
            onCreated(lineIndex)
        }
    }

    /**
     * Swipe-right quick action: set the TODO state to exactly the keyword the
     * user picked from the state sheet (null = clear it). Picking a done-type
     * keyword applies full org-todo "mark done" semantics: a repeating
     * SCHEDULED/DEADLINE advances instead of closing, otherwise a CLOSED stamp
     * is written; leaving a done-type keyword (including clearing it to none)
     * drops that stamp, via [OrgMutations.changeKeyword], so marking a task
     * done/reopening it from the outline behaves the same as from the metadata
     * sheet, Search's state sheet, or the agenda swipe.
     */
