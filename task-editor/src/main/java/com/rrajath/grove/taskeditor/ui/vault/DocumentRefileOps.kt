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

    // --- refile (design spec Gestures screen) ---

fun DocumentViewModel.startRefile(headline: OrgHeadline) = refilePicker.start(listOf(headline))

    /**
     * Refile several headlines at once; one inside another selected headline's
     * subtree travels with it rather than being moved on its own.
     */
fun DocumentViewModel.startRefileEach(lines: Set<Int>) {
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        refilePicker.start(OrgMutations.selectedRoots(loaded.document, lines))
    }

suspend fun DocumentViewModel.refileSelectSearchResult(item: LinkSearchItem): Boolean =
        refilePicker.selectSearchResult(item)

fun DocumentViewModel.refilePickNotebook(fileName: String) = refilePicker.pickNotebook(fileName)

fun DocumentViewModel.refileDrillInto(line: Int) = refilePicker.drillInto(line)

fun DocumentViewModel.refileBack() = refilePicker.back()

fun DocumentViewModel.refileCancel() = refilePicker.cancel()

fun DocumentViewModel.refileConfirm() {
        val picker = refilePicker.current() ?: return
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val destFile = picker.pickedFile ?: return
        val headingPath = picker.path.mapNotNull { picker.pickedDoc?.headlineAtLine(it)?.title }
        if (picker.sourceLines.size > 1) {
            refilePicker.close()
            refileEachTo(picker.sourceLines.toSet(), destFile, picker.path.lastOrNull(), headingPath)
            return
        }
        val source = loaded.document.headlineAtLine(picker.sourceLine) ?: return
        refilePicker.close()
        refileTo(source, destFile, picker.path.lastOrNull(), headingPath)
    }

    /** One-tap archive: refile the source subtree straight to its resolved `ARCHIVE` target, creating any missing file/heading. */
fun DocumentViewModel.refileToArchive() {
        val picker = refilePicker.current() ?: return
        val target = picker.archiveTarget ?: return
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val vault = vaultFlow.value ?: return
        if (picker.sourceLines.size > 1) {
            refilePicker.close()
            refileEachToResolvedTarget(
                vault, picker.sourceLines, target,
                archive = true, syncReason = "archive", createFileIfMissing = true,
                archivedAt = LocalDateTime.now(),
            )
            return
        }
        val source = loaded.document.headlineAtLine(picker.sourceLine) ?: return
        refilePicker.close()
        mutate {
            val source = this.headline(source) ?: return@mutate
            refileToResolvedTarget(
                loaded, vault, source, target,
                archive = true, syncReason = "archive", createFileIfMissing = true,
                archivedAt = LocalDateTime.now(),
            )
        }
    }

    /** One-tap refile straight to the destination of the most recent successful refile. */
fun DocumentViewModel.refileToLastUsed() {
        val picker = refilePicker.current() ?: return
        val target = picker.lastUsedTarget ?: return
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val vault = vaultFlow.value ?: return
        if (picker.sourceLines.size > 1) {
            refilePicker.close()
            refileEachToResolvedTarget(
                vault, picker.sourceLines, target,
                archive = false, syncReason = "refile", createFileIfMissing = false,
            )
            return
        }
        val source = loaded.document.headlineAtLine(picker.sourceLine) ?: return
        refilePicker.close()
        mutate {
            val source = this.headline(source) ?: return@mutate
            refileToResolvedTarget(
                loaded, vault, source, target,
                archive = false, syncReason = "refile", createFileIfMissing = false,
            )
        }
    }

    /** Shared refile-to-a-resolved-path logic behind both [refileToArchive] and [refileToLastUsed]. */
internal suspend fun DocumentViewModel.refileToResolvedTarget(
        loaded: DocumentUiState.Loaded,
        vault: Vault,
        source: OrgHeadline,
        target: ArchiveTarget,
        archive: Boolean,
        syncReason: String,
        createFileIfMissing: Boolean,
        archivedAt: LocalDateTime? = null,
    ) {
        val write = AutoArchive.refileSubtree(
            vault, loaded.document, loaded.fileName, source, target, createFileIfMissing, archivedAt,
        )
        if (write == null) {
            showToast(UiText.res(R.string.location_open_failed, target.fileName.removeSuffix(".org")))
            return
        }
        undoSnapshot = UndoSnapshot(
            if (write.sourceFile == write.destFile) {
                listOf(write.sourceFile to loaded.document.text)
            } else {
                listOf(loaded.fileName to loaded.document.text, write.destFile to write.destTextBefore)
            }
        )
        _selectedLines.value = emptySet()
        val newSourceDoc = OrgParser.parse(write.sourceText, loaded.document.keywords)
        publish(loaded.fileName, loaded.document, newSourceDoc)
        if (write.destFile != loaded.fileName) {
            withContext(dispatchers.io) { vault.save(write.destFile, write.destText) }
            sync.requestReindex(write.destFile, write.destText, syncReason)
        }
        saveDoc(loaded.fileName, write.sourceText, syncReason, newSourceDoc)
        if (write.destFile != loaded.fileName) {
            followAttachments(
                listOf(
                    FileRewrite(loaded.fileName, loaded.document.text, write.sourceText),
                    FileRewrite(write.destFile, write.destTextBefore, write.destText),
                ),
                if (archive) FollowAction.Archived else FollowAction.Refiled,
            )
        }
        showSnack(UiText.res(if (archive) R.string.refile_snack_archived_to else R.string.refile_snack_refiled_to, write.label))
    }

    /** [refileToResolvedTarget] for several headlines, all to [target], as one undo step. */
internal fun DocumentViewModel.refileEachToResolvedTarget(
        vault: Vault,
        lines: List<Int>,
        target: ArchiveTarget,
        archive: Boolean,
        syncReason: String,
        createFileIfMissing: Boolean,
        archivedAt: LocalDateTime? = null,
    ) {
        mutate {
            val lines = lines.mapNotNull(this::line)
            val result = AutoArchive.refileEach(
                vault, loaded.document, loaded.fileName, lines.map { it to target }, createFileIfMissing, archivedAt,
            )
            if (result.labels.isEmpty()) {
                showToast(UiText.res(R.string.location_open_failed, target.fileName.removeSuffix(".org")))
                return@mutate
            }
            commitBulkRefile(
                loaded, vault, lines, result.sourceText, result.sourceDoc, result.destWrites, syncReason,
                UiText.plural(
                    if (archive) R.plurals.refile_snack_archived_n_to else R.plurals.refile_snack_refiled_n_to,
                    result.labels.size, result.labels.size, result.labels.first(),
                ),
                attachAction = if (archive) FollowAction.Archived else FollowAction.Refiled,
            )
        }
    }

    /** [refileTo] for several headlines: all go under the picked heading, in their original order. */
internal fun DocumentViewModel.refileEachTo(lines: Set<Int>, destFile: String, targetLine: Int?, headingPath: List<String>) {
        val vault = vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val roots = OrgMutations.selectedRoots(loaded.document, lines)
            val destLabel = destFile.removeSuffix(".org")
            if (destFile == loaded.fileName) {
                val targetLine = targetLine?.let { line(it) ?: return@mutate showToast(UiText.res(R.string.refile_dest_heading_missing)) }
                val targetTitle = targetLine?.let { loaded.document.headlineAtLine(it)?.title }
                // Each root keeps an inherited :DIR: its attachments use, if the new place would resolve another.
                val pins = roots.map { DirPin.of(loaded.document, loaded.fileName, it) }
                val newDoc = withContext(dispatchers.default) {
                    OrgMutations.refileEachWithinFile(loaded.document, lines, targetLine) { i, st, into, t ->
                        pins[i]?.apply(st, into, loaded.fileName, t) ?: st
                    }
                }
                if (newDoc == null) {
                    showToast(UiText.res(R.string.refile_into_own_subtree))
                    return@mutate
                }
                commitBulkRefile(
                    loaded, vault, roots.map { it.lineIndex }, newDoc.text, newDoc, emptyList(), "refile",
                    refiledUnder(roots.size, destLabel, targetTitle),
                )
            } else {
                val destDoc = withContext(dispatchers.io) { vault.open(destFile) }
                if (destDoc == null) {
                    showToast(UiText.res(R.string.location_open_failed, destLabel))
                    return@mutate
                }
                val target = targetLine?.let { destDoc.headlineAtLine(it) }
                val pins = roots.map { DirPin.of(loaded.document, loaded.fileName, it) }
                val result = withContext(dispatchers.default) {
                    val lifted = OrgMutations.liftSubtrees(loaded.document, lines)
                    val subtrees = lifted.subtrees.mapIndexed { i, st -> pins[i]?.apply(st, destDoc, destFile, target) ?: st }
                    OrgMutations.insertEach(destDoc, targetLine, subtrees)?.let { lifted.doc to it }
                }
                if (result == null) {
                    showToast(UiText.res(R.string.refile_dest_heading_missing))
                    return@mutate
                }
                val (newSourceDoc, newDestDoc) = result
                commitBulkRefile(
                    loaded, vault, roots.map { it.lineIndex }, newSourceDoc.text, newSourceDoc,
                    listOf(Triple(destFile, destDoc.text, newDestDoc.text)), "refile",
                    refiledUnder(roots.size, destLabel, target?.title),
                )
            }
            rememberRefileTarget(destFile, headingPath)
        }
    }

    /**
     * Publish and persist a bulk refile of the headlines at [lines] as one undo
     * step: the source file plus each of [destWrites] (file, before, after).
     */
internal suspend fun DocumentViewModel.commitBulkRefile(
        loaded: DocumentUiState.Loaded,
        vault: Vault,
        lines: List<Int>,
        sourceText: String,
        sourceDoc: OrgDocument,
        destWrites: List<Triple<String, String, String>>,
        syncReason: String,
        message: UiText,
        attachAction: FollowAction = FollowAction.Refiled,
    ) {
        undoSnapshot = UndoSnapshot(
            listOf(loaded.fileName to loaded.document.text) + destWrites.map { (file, before, _) -> file to before }
        )
        _selectedLines.value = emptySet()
        publish(loaded.fileName, loaded.document, sourceDoc)
        destWrites.forEach { (file, _, after) ->
            withContext(dispatchers.io) { vault.save(file, after) }
            sync.requestReindex(file, after, syncReason)
        }
        saveDoc(loaded.fileName, sourceText, syncReason, sourceDoc)
        followAttachments(
            listOf(FileRewrite(loaded.fileName, loaded.document.text, sourceText)) +
                destWrites.map { (file, before, after) -> FileRewrite(file, before, after) },
            attachAction,
        )
        showSnack(message)
    }

    /** "Refiled to inbox › Projects" (one heading) or "Refiled 3 notes to …"; a null [title] is the top level. */
internal fun DocumentViewModel.refiledUnder(count: Int, destLabel: String, title: String?): UiText {
        val under = title ?: UiText.res(EditorUiR.string.refile_top_level)
        return if (count == 1) UiText.res(R.string.refile_snack_refiled_under, destLabel, under)
        else UiText.plural(R.plurals.refile_snack_refiled_n_under, count, count, destLabel, under)
    }

internal fun DocumentViewModel.rememberRefileTarget(fileName: String, headingPath: List<String>) {
        viewModelScope.launch {
            settings.setLastRefileTarget(fileName, headingPath)
        }
    }

internal fun DocumentViewModel.refileTo(source: OrgHeadline, destFile: String, targetLine: Int?, headingPath: List<String>) {
        val vault = vaultFlow.value ?: return
        mutate {
            val source = this.headline(source) ?: return@mutate
            val destLabel = destFile.removeSuffix(".org")
            if (destFile == loaded.fileName) {
                val targetLine = targetLine?.let { line(it) ?: return@mutate showToast(UiText.res(R.string.refile_dest_heading_missing)) }
                val targetTitle = targetLine?.let { loaded.document.headlineAtLine(it)?.title }
                val result = withContext(dispatchers.default) {
                    val pin = DirPin.of(loaded.document, loaded.fileName, source)
                    OrgMutations.refileWithinFile(loaded.document, source, targetLine) { st, into, t ->
                        pin?.apply(st, into, loaded.fileName, t) ?: st
                    }?.let { (text, _) -> text to OrgParser.parse(text, loaded.document.keywords) }
                }
                if (result == null) {
                    showToast(UiText.res(R.string.refile_into_own_subtree))
                    return@mutate
                }
                undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
                _selectedLines.value = emptySet()
                publish(loaded.fileName, loaded.document, result.second)
                saveDoc(loaded.fileName, result.first, "refile", result.second)
                showSnack(refiledUnder(1, destLabel, targetTitle))
                rememberRefileTarget(destFile, headingPath)
            } else {
                val destDoc = withContext(dispatchers.io) { vault.open(destFile) }
                if (destDoc == null) {
                    showToast(UiText.res(R.string.location_open_failed, destLabel))
                    return@mutate
                }
                val target = targetLine?.let { destDoc.headlineAtLine(it) }
                val (newSourceText, newDestText, newSourceDoc) = withContext(dispatchers.default) {
                    // Keep an inherited :DIR: its attachments use, if the new place would resolve another.
                    val subtree = OrgMutations.subtreeText(loaded.document, source).let { st ->
                        DirPin.of(loaded.document, loaded.fileName, source)?.apply(st, destDoc, destFile, target) ?: st
                    }
                    val srcText = OrgMutations.deleteSubtree(loaded.document, source)
                    val (dstText, _) = OrgMutations.refileInsert(destDoc, target, subtree)
                    Triple(srcText, dstText, OrgParser.parse(srcText, loaded.document.keywords))
                }
                undoSnapshot = UndoSnapshot(
                    listOf(loaded.fileName to loaded.document.text, destFile to destDoc.text)
                )
                _selectedLines.value = emptySet()
                publish(loaded.fileName, loaded.document, newSourceDoc)
                withContext(dispatchers.io) { vault.save(destFile, newDestText) }
                sync.requestReindex(destFile, newDestText, "refile")
                saveDoc(loaded.fileName, newSourceText, "refile", newSourceDoc)
                followAttachments(
                    listOf(
                        FileRewrite(loaded.fileName, loaded.document.text, newSourceText),
                        FileRewrite(destFile, destDoc.text, newDestText),
                    ),
                    FollowAction.Refiled,
                )
                showSnack(refiledUnder(1, destLabel, target?.title))
                rememberRefileTarget(destFile, headingPath)
            }
        }
    }

