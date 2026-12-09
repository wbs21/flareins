package com.rrajath.grove.capturefeature.ui.capture

import com.rrajath.grove.coreui.ui.components.clock.ClockControl
import androidx.compose.runtime.rememberUpdatedState
import com.rrajath.grove.coreui.ui.util.resolve
import com.rrajath.grove.taskeditor.ui.clock.ClockDialogsHost
import android.content.res.Resources
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.capturefeature.R
import com.rrajath.grove.capturefeature.host.LocalCaptureHost
import com.rrajath.grove.capturefeature.capture.CaptureContext
import com.rrajath.grove.capturefeature.capture.CaptureInserter
import com.rrajath.grove.capturefeature.capture.CaptureTemplate
import com.rrajath.grove.capturefeature.capture.DatetreeType
import com.rrajath.grove.capturefeature.capture.ExpandedTemplate
import com.rrajath.grove.capturefeature.capture.PlaceholderExpander
import com.rrajath.grove.capturefeature.capture.TargetLocation
import com.rrajath.grove.capturefeature.capture.captureIdCount
import com.rrajath.grove.capturefeature.capture.idSwaps
import com.rrajath.grove.capturefeature.capture.swapIdsKeepingSelection
import com.rrajath.grove.capturefeature.capture.withIdSwaps
import com.rrajath.grove.capturefeature.capture.templateSlug
import com.rrajath.grove.attachlib.attach.AttachDirChange
import com.rrajath.grove.attachlib.attach.AttachOwner
import com.rrajath.grove.attachlib.attach.withAttachedOwner
import com.rrajath.grove.coreorg.org.LineEditing
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.OrgMutations
import com.rrajath.grove.coreorg.org.OrgParser
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.newOrgId
import com.rrajath.grove.coreorg.org.orgLocale
import com.rrajath.grove.coreui.ui.components.EditorFabMorphMillis
import com.rrajath.grove.coreui.ui.components.ReadEditToggle
import com.rrajath.grove.coreui.ui.components.GroveTopBar
import com.rrajath.grove.coreui.ui.components.Pill
import com.rrajath.grove.coreui.ui.components.annotateOrgInline
import com.rrajath.grove.coreui.ui.components.rememberImeVisible
import com.rrajath.grove.orgeditorui.ui.screens.BodyBlocks
import com.rrajath.grove.orgeditorui.ui.editor.currentLineHighlight
import com.rrajath.grove.orgeditorui.ui.editor.AutoSaveTimestamp
import com.rrajath.grove.orgeditorui.ui.editor.BlockTemplateSuggestionStrip
import com.rrajath.grove.orgeditorui.ui.editor.applyBlockTemplate
import com.rrajath.grove.orgeditorui.ui.editor.rememberBlockTrigger
import com.rrajath.grove.orgeditorui.ui.editor.PropertyKeySuggestionStrip
import com.rrajath.grove.orgeditorui.ui.editor.applyPropertyKey
import com.rrajath.grove.orgeditorui.ui.editor.rememberPropertyKeySuggestions
import com.rrajath.grove.orgeditorui.ui.editor.rememberPropertyKeyTrigger
import com.rrajath.grove.orgeditorui.ui.editor.EditorBottomMarginLines
import com.rrajath.grove.orgeditorui.ui.editor.EditorToolbar
import com.rrajath.grove.orgeditorui.ui.editor.KeepCursorClearOfBottom
import com.rrajath.grove.orgeditorui.ui.editor.MetadataSheet
import com.rrajath.grove.orgeditorui.ui.editor.SuggestionSlot
import com.rrajath.grove.attachui.ui.attach.AttachDirNoticeDialog
import com.rrajath.grove.attachui.ui.attach.ProvideAttachmentRendering
import androidx.activity.compose.BackHandler
import com.rrajath.grove.attachui.ui.attach.DeleteAttachmentsCheckbox
import com.rrajath.grove.orgeditorui.ui.editor.SuggestionSlotHeight
import com.rrajath.grove.orgeditorui.ui.editor.AttachOverlays
import com.rrajath.grove.orgeditorui.ui.editor.rememberAttachController
import com.rrajath.grove.orgeditorui.ui.editor.scrollAwareTopInset
import com.rrajath.grove.coreui.ui.util.asString
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.rrajath.grove.orgeditorui.ui.editor.orgInputTransformation
import com.rrajath.grove.orgeditorui.ui.editor.EditorTextDirection
import com.rrajath.grove.orgeditorui.ui.editor.OrgSyntaxHighlight
import com.rrajath.grove.orgeditorui.ui.editor.applyEdit
import com.rrajath.grove.orgeditorui.ui.editor.applyToolbarLink
import com.rrajath.grove.orgeditorui.ui.editor.insertAtCursor
import com.rrajath.grove.orgeditorui.ui.editor.wrapSelection
import com.rrajath.grove.coreui.ui.screens.IconGlyph
import com.rrajath.grove.coremodel.settings.FontSizePreference
import com.rrajath.grove.coreui.ui.theme.ContentFontScale
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.PlexSerif
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.theme.priorityColor
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.IsoFields

/**
 * Capture editor (design spec §8): prompts for `%^{…}` values, then a
 * pre-expanded mono editor with the cursor at `%cursor`. Save inserts into
 * the template's target file.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptureEditorScreen(
    templateId: String,
    onClose: () -> Unit,
    /** Fired once the draft is persisted. */
    onSaved: () -> Unit,
    /** Settings § Notes: font-size lever for the editor field. App chrome is unaffected. */
    editModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Settings § Notes: uppercase the first letter typed into a heading. */
    capitalizeHeadings: Boolean = true,
    /** Settings § Notes: tint the logical line holding the caret. */
    highlightCurrentLine: Boolean = true,
    /** Opens an inline image from the Read preview in the full-screen viewer. */
    onOpenImage: ((path: String, name: String) -> Unit)? = null,
    viewModel: CaptureViewModel,
) {
    val c = MaterialTheme.grove
    val host = LocalCaptureHost.current
    val templates by viewModel.templates.collectAsStateWithLifecycle()
    val saveState by viewModel.saveState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    // Deep links (launcher shortcuts, widget, or a hand-typed bloom://capture/x
    // URL) pass the template's opaque id, but a manually-typed link is more
    // likely to use the visible name (e.g. "TODO") or the dash-separated slug
    // shown on the template editor's capture-link section, so fall back to a
    // case-insensitive name match, then a slug match, before giving up.
    val template = templates.firstOrNull { it.id == templateId }
        ?: templates.firstOrNull { it.name.equals(templateId, ignoreCase = true) }
        ?: templates.firstOrNull { templateSlug(it.name) == templateId.lowercase() }
    val keywords by host.keywords.collectAsStateWithLifecycle()

    // An explicit save finished; the attach-dir check below runs before onSaved.
    var savedEvent by remember { mutableStateOf(false) }
    // Set once the draft is thrown away, so a background flush can't write it back.
    var discarded by remember { mutableStateOf(false) }
    LaunchedEffect(saveState) {
        val saved = saveState as? SaveState.Saved
        if (saved != null) {
            viewModel.resetSaveState()
            savedEvent = true
        }
    }

    // Only once templates have actually loaded (they start as an empty list
    // while the DataStore read is in flight) is a still-missing match a real
    // "no such template" rather than a load-in-progress false negative.
    val notFoundContext = LocalContext.current
    val notFoundResources = LocalResources.current
    LaunchedEffect(template, templates) {
        if (template == null && templates.isNotEmpty()) {
            Toast.makeText(
                notFoundContext,
                notFoundResources.getString(R.string.capture_template_not_found, templateId),
                Toast.LENGTH_LONG,
            ).show()
            onClose()
        }
    }

    if (template == null) return

    val now = remember { LocalDateTime.now() }
    // The capture's org IDs: one per %id / %(id) (captureIdCount). Checking an ID
    // against the vault queries the index, which on a cold share or widget launch
    // can be the first Room access, so the editor doesn't wait for it: it renders
    // on its first frame with provisional IDs (unchecked newOrgId()s), and the
    // allocator confirms them afterwards (claim). A provisional ID the vault
    // already uses (with random UUIDs, practically never) maps to its replacement
    // in idSwaps, which is applied to the buffer below and to everything a save
    // writes. Null until confirmed; saves wait for it (awaitIds).
    val idCount = remember(template) { template.captureIdCount() }
    val provisionalIds = remember(template) { List(idCount) { newOrgId() } }
    var confirmedIdSwaps by remember(template) {
        mutableStateOf(if (idCount == 0) emptyMap<String, String>() else null)
    }
    LaunchedEffect(template) {
        if (idCount > 0) confirmedIdSwaps = idSwaps(provisionalIds, host.claimOrgIds(provisionalIds))
    }
    val prompts = remember(template) { PlaceholderExpander.prompts(template.template) }
    var promptValues by remember(template) { mutableStateOf<Map<String, String>?>(null) }

    if (prompts.isNotEmpty() && promptValues == null) {
        PromptDialog(
            prompts = prompts,
            onCancel = onClose,
            onDone = { promptValues = it },
        )
        return
    }
    val ids = provisionalIds

    val context = remember(template, promptValues, ids) {
        val share = host.pendingShare.value
        // Only read the clipboard when the template actually uses %clipboard.
        // Android 13+ shows a system toast on every clipboard read, so reading
        // unconditionally would confuse users whose templates don't need it.
        val clipboardText =
            if (template.template.contains("%clipboard")) {
                // getClipEntry() has no real suspension point on Android (it's a
                // synchronous Binder call under the hood), so runBlocking here
                // just reads it inline instead of introducing an async gap that
                // could race with textState below reading a stale, clipboard-less
                // CaptureContext.
                runBlocking { clipboard.getClipEntry() }?.clipData?.let { data ->
                    if (data.itemCount > 0) data.getItemAt(0)?.text?.toString() else null
                } ?: ""
            } else {
                ""
            }
        CaptureContext(
            now = now,
            clipboard = clipboardText,
            sharedText = share?.text ?: "",
            sharedUrl = share?.url ?: "",
            promptValues = promptValues ?: emptyMap(),
            // Allocated once per capture, not regenerated on every expand() call.
            id = ids.firstOrNull().orEmpty(),
            extraIds = ids.drop(1),
        )
    }
    // The share payload is one-shot: consumed by this capture.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { host.pendingShare.value = null }
    }
    val expanded = remember(template, context) {
        CaptureInserter.withHeadingStars(
            PlaceholderExpander.expand(template.template, context),
            template.location,
        )
    }

    // An "under heading" template whose first line isn't a heading (e.g. a
    // `- [ ] %?` checklist item under "Shopping List") captures content into
    // that heading's body. The heading shows read-only above the field, and
    // the draft is body text, so the empty-heading guard doesn't apply.
    val bodyOnly = remember(template, expanded) {
        CaptureInserter.isBodyOnly(expanded.text, template.location)
    }
    // An "under heading" target's outline path for the target bar, and whether
    // the heading couldn't be found in the file, so the user is warned before
    // saving (the save would fail).
    var targetOutline by remember(template) { mutableStateOf<List<String>?>(null) }
    var targetHeadingMissing by remember(template) { mutableStateOf(false) }
    // The depth the entry's heading lands at, once the target heading is
    // found: the draft is re-leveled to it (see below) so its stars match
    // the file, as a top/bottom-of-file or plain date tree draft's already do.
    var targetEntryLevel by remember(template) { mutableStateOf<Int?>(null) }
    LaunchedEffect(template) {
        val location = template.location
        val hasHeading = location is TargetLocation.UnderHeading ||
            (location is TargetLocation.Datetree && location.hasHeading)
        if (!hasHeading) return@LaunchedEffect
        val info = viewModel.loadTargetInfo(template)
        targetOutline = info?.outline
        targetHeadingMissing = info == null
        targetEntryLevel = info?.entryLevel
    }


    // A var so re-leveling the untouched draft to the target's depth (below)
    // moves the baseline with it and doesn't count as an edit.
    var initialText by remember(expanded) { mutableStateOf(expanded.text) }
    val textState = remember(expanded) {
        TextFieldState(expanded.text, TextRange(expanded.cursorOffset))
    }
    // Snapshot-backed, so every keystroke recomposes the draft-dependent UI
    // (auto-save indicator, discard prompt) just as the old TextFieldValue did.
    // derivedStateOf so an unrelated recomposition (readMode, metadataOpen, …)
    // doesn't re-copy the whole buffer; only an actual text change does.
    val draftText by remember(textState) { derivedStateOf { textState.text.toString() } }
    // Attachments. The buffer is a snippet bound for the target file, so the attach
    // dir and file links resolve against that file. A heading at the cursor owns the
    // files as in the note editor; with none, attach falls back to the target file on
    // disk.
    val attachTarget = template.targetFile
    // Owners this capture attached files to, so a :DIR: added, removed or changed
    // before Save moves those files (see AttachDirChange). The no-heading fallback's
    // owner is the target file on disk, which the snippet can't edit, so it's left out.
    var attachBaseline by remember(textState) { mutableStateOf(emptyList<AttachOwner>()) }
    val attach = rememberAttachController(
        textState, attachTarget, bufferReady = true,
        manager = host.attachEnvironment.manager,
        indexedOwners = { host.attachEnvironment.indexedOwners() },
        storeProvider = { host.attachEnvironment.store() },
        attachConfig = { host.attachEnvironment.attachConfig() },
        autoTag = { host.attachEnvironment.autoTag() },
        orgIds = { host.attachEnvironment.newOrgId() },
        addDiskFileId = viewModel::addFileId,
        // Resolve against the target file with the entry where Save puts it, so a
        // target heading's or the file's :DIR: is inherited.
        fileContext = {
            viewModel.attachFileContext(
                template, textState.text.toString(), context.withIdSwaps(confirmedIdSwaps.orEmpty()), bodyOnly,
            )
        },
        markDiskHeading = viewModel::markAttachHeading,
        onOwnerAttached = { owner ->
            if (owner !is AttachOwner.File) attachBaseline = withAttachedOwner(attachBaseline, owner)
        },
    )
    var attachDirNotice by remember { mutableStateOf<List<AttachDirChange>?>(null) }
    var attachDirMoving by remember { mutableStateOf(false) }
    val attachDirScope = rememberCoroutineScope()
    /** The `:DIR:` moves the draft's text implies for owners this capture attached files to. */
    suspend fun pendingAttachDirChanges(): List<AttachDirChange> {
        if (attachBaseline.isEmpty()) return emptyList()
        return runCatching {
            val doc = OrgParser.parse(draftText)
            host.attachDirMoves.detect(attachTarget, attachBaseline, doc)
        }.getOrDefault(emptyList())
    }
    LaunchedEffect(savedEvent) {
        if (!savedEvent) return@LaunchedEffect
        val changes = pendingAttachDirChanges()
        if (changes.isEmpty()) {
            savedEvent = false
            onSaved()
        } else {
            attachDirNotice = changes
        }
    }
    attachDirNotice?.let { changes ->
        AttachDirNoticeDialog(changes, busy = attachDirMoving) {
            if (attachDirMoving) return@AttachDirNoticeDialog
            attachDirMoving = true
            attachDirScope.launch {
                val outcome = host.attachDirMoves.apply(changes)
                // A clash renamed a file (point the links at the new name), or a heading needs its new :ID:.
                if (outcome.editsText) {
                    viewModel.renameLinksAfterMove(attachTarget, outcome)
                }
                attachDirNotice = null
                attachDirMoving = false
                savedEvent = false
                onSaved()
            }
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val scrollState = rememberScrollState()
    // Written from the field's onTextLayout; read only by KeepCursorClearOfBottom's flow.
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    KeepCursorClearOfBottom(textState, scrollState, { textLayout }, EditorBottomMarginLines)

    var showDiscardDialog by remember { mutableStateOf(false) }
    // The discard dialog's "Also delete attachments" box; starts checked, as in the notebook delete sheet.
    var deleteAttachmentsOnDiscard by remember { mutableStateOf(true) }
    var showEmptyHeadingAlert by remember { mutableStateOf(false) }
    var metadataOpen by remember { mutableStateOf(false) }
    var readMode by remember { mutableStateOf(false) }
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()

    val coroutineScope = rememberCoroutineScope()
    // One parse per draft change, shared by draftHeadline and the Read-mode
    // preview (each used to parse the draft on its own).
    val draftDoc = remember(draftText, keywords) { OrgParser.parse(draftText, keywords) }

    // `<q` / `<e` / `<s` block-template chip: every capture kind, no setting gate.
    val blockTrigger by rememberBlockTrigger(textState)
    val propertyKeyCounts by viewModel.propertyKeyCounts.collectAsStateWithLifecycle()
    val propertyKeyTrigger by rememberPropertyKeyTrigger(textState)
    val propertyKeySuggestions = rememberPropertyKeySuggestions(
        textState, propertyKeyTrigger, propertyKeyCounts, viewModel::loadPropertyKeyCounts,
    )

    // Outside a body-only capture the draft is a single heading (the template
    // or withHeadingStars above supplies its "* " line), so this is what the
    // metadata sheet and the read-mode preview both edit/render.
    val draftHeadline = draftDoc.headlines.firstOrNull()

    /** Metadata-sheet edits: parse the draft, apply an [OrgMutations] transform,
     *  write the result back into the field. No auto-archive path (unlike
     *  EditorViewModel.changeKeyword): the entry isn't saved anywhere yet, so
     *  marking it done has nothing to archive. */
    // The clock actions read and replace the draft after a suspend (and again
    // from the switch dialog), so they go through the field, not this frame's draftDoc.
    val currentKeywords by rememberUpdatedState(keywords)
    val readDraft = remember(textState) { { OrgParser.parse(textState.text.toString(), currentKeywords) } }
    val replaceDraft = remember(textState) {
        { from: String, to: String ->
            if (textState.text.toString() != from) {
                false
            } else {
                textState.applyEdit { tfv -> TextFieldValue(to, TextRange(tfv.selection.start.coerceAtMost(to.length))) }
                true
            }
        }
    }

    fun mutateDraft(block: (OrgDocument, OrgHeadline) -> String) {
        textState.applyEdit { tfv ->
            val doc = OrgParser.parse(tfv.text, keywords)
            val headline = doc.headlines.firstOrNull() ?: return@applyEdit null
            val newText = block(doc, headline)
            if (newText == tfv.text) null else TextFieldValue(newText, TextRange(tfv.selection.start.coerceAtMost(newText.length)))
        }
    }

    // Mirrors the note editor's auto-save indicator: a tappable save (floppy)
    // icon in the top bar, shown once the draft has been edited or saved at
    // least once. Green + tap-to-save-now while dirty; grey + tap-for-last-
    // saved-toast once clean, exactly like EditNoteScreen/EditRegionScreen.
    var lastAutoSavedAt by remember { mutableStateOf<LocalTime?>(null) }
    // Text as of the last auto-save, so dirty can be computed by comparison.
    var lastAutoSavedText by remember(expanded) { mutableStateOf(initialText) }
    val dirty = draftText != lastAutoSavedText

    // Under a heading, the entry's depth is only known once the file loads:
    // re-level the draft then, so it shows (and the user types sub-headings
    // relative to) the stars it will be saved with. Saving re-levels the same
    // way, so this is display only. Body-only drafts have no heading to move.
    LaunchedEffect(targetEntryLevel, textState) {
        val level = targetEntryLevel ?: return@LaunchedEffect
        if (bodyOnly) return@LaunchedEffect
        val before = textState.text.toString()
        val untouched = before == initialText
        textState.applyEdit { tfv ->
            val out = CaptureInserter.relevelDraft(ExpandedTemplate(tfv.text, tfv.selection.start), level)
            if (out.text == tfv.text) null
            else TextFieldValue(out.text, TextRange(out.cursorOffset.coerceIn(0, out.text.length)))
        }
        val after = textState.text.toString()
        if (untouched && after != before) {
            initialText = after
            if (lastAutoSavedText == before) lastAutoSavedText = after
        }
    }
    // A provisional ID the allocator replaced: swap it in the field (keeping the
    // cursor) and in the dirty/discard baselines, so the swap reads as no edit.
    LaunchedEffect(confirmedIdSwaps, textState) {
        val swaps = confirmedIdSwaps ?: return@LaunchedEffect
        if (swaps.isEmpty()) return@LaunchedEffect
        textState.applyEdit { tfv ->
            swapIdsKeepingSelection(tfv.text, tfv.selection, swaps)?.let { (text, selection) -> TextFieldValue(text, selection) }
        }
        initialText = initialText.withIdSwaps(swaps)
        lastAutoSavedText = lastAutoSavedText.withIdSwaps(swaps)
    }
    val toastContext = LocalContext.current
    val resources = LocalResources.current

    /** Runs [save] once the provisional IDs are confirmed: at once, nearly always. */
    fun awaitIds(save: () -> Unit) {
        if (confirmedIdSwaps != null) save()
        else coroutineScope.launch {
            snapshotFlow { confirmedIdSwaps }.first { it != null }
            save()
        }
    }

    /** [text] with confirmed IDs, in case the buffer swap above hasn't run yet. */
    fun savedText(text: String): String = text.withIdSwaps(confirmedIdSwaps.orEmpty())

    /** [context] with confirmed IDs. */
    fun savedContext(): CaptureContext = context.withIdSwaps(confirmedIdSwaps.orEmpty())

    /** Immediate autosave, used by the idle timer and by tapping the dirty save icon. */
    fun saveNow() = awaitIds {
        if (bodyOnly) {
            if (draftText.isNotBlank()) {
                viewModel.autosave(template, savedText(draftText), savedContext(), bodyOnly = true)
                lastAutoSavedAt = LocalTime.now()
                lastAutoSavedText = draftText
            }
        } else if (!CaptureInserter.hasBlankHeading(draftText)) {
            viewModel.autosave(template, savedText(draftText), savedContext())
            lastAutoSavedAt = LocalTime.now()
            lastAutoSavedText = draftText
        }
    }

    fun tryClose() {
        if (draftText != initialText || attach.hasSessionAttachments) showDiscardDialog = true else onClose()
    }

    /**
     * [deleteAttachments]: also delete the files attached during this capture
     * (stopping a copy still running) and what the no-heading fallback added
     * on disk: the :ID: in the target file, or the :ID: and attachment tag in
     * the heading a body-only capture's text goes into. Queued after the draft removal (the
     * view model's draft lock is first come, first served).
     */
    fun discard(deleteAttachments: Boolean) {
        discarded = true
        viewModel.discardDraft(template)
        if (deleteAttachments) {
            attach.addedDiskFileId?.let { viewModel.removeAddedFileId(attachTarget, it) }
            attach.addedDiskHeading?.let { viewModel.removeAddedHeadingMarks(attachTarget, it) }
            attach.discardSessionAttachments()
        }
        onClose()
    }

    // Idle auto-save: wait for a 5s pause in typing before persisting the
    // draft. A note with no heading yet (just the auto-inserted "* ") is
    // skipped rather than saved, the same blank-heading state that blocks
    // the explicit Save button in trySave() below, so autosave never writes
    // a heading-less entry the user hasn't confirmed.
    LaunchedEffect(draftText) {
        delay(5_000)
        // Not once Save went through (the attach-folder notice can keep the screen up),
        // nor after a discard (the screen stays composed while it animates out).
        if (dirty && !savedEvent && !discarded) saveNow()
    }

    // The app going to the background: write what the idle timer hasn't yet, so
    // a process kill can't drop it. The activity's lifecycle, not this back-stack
    // entry's: closing the capture stops the entry too, right after a discard.
    // Same skips as the idle timer, read live (not `dirty`, which can lag a frame).
    val activity = LocalActivity.current as? LifecycleOwner
    if (activity != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP, lifecycleOwner = activity) {
            if (!discarded && !savedEvent && draftText != lastAutoSavedText) saveNow()
        }
    }

    fun trySave() = awaitIds {
        if (bodyOnly) {
            // A blank body is refused by the view model ("Nothing to save").
            viewModel.save(template, savedText(draftText), savedContext(), bodyOnly = true)
        } else if (CaptureInserter.hasBlankHeading(draftText)) {
            showEmptyHeadingAlert = true
        } else {
            viewModel.save(template, savedText(draftText), savedContext())
        }
    }

    /**
     * System back keeps the capture, unlike the close button: an untouched draft
     * just closes (dropping any autosave of it); one with text the idle autosave
     * hasn't written yet, or a `:DIR:` edit whose files haven't moved, goes
     * through Save (blank-heading alert, attach-folder notice, then onSaved);
     * an already autosaved one closes as is. Only a copy still running asks
     * first: its links aren't in the draft yet.
     */
    var leaving by remember { mutableStateOf(false) }
    fun leaveOnBack() {
        if (leaving || savedEvent || saveState is SaveState.Saving) return
        when {
            attach.isCopying -> showDiscardDialog = true
            draftText == initialText ->
                if (attach.hasSessionAttachments) showDiscardDialog = true else discard(deleteAttachments = false)
            // Not `dirty`: that val is from the last composition and can lag the buffer.
            draftText != lastAutoSavedText -> trySave()
            else -> {
                leaving = true
                coroutineScope.launch {
                    val moves = pendingAttachDirChanges()
                    leaving = false
                    if (moves.isEmpty()) onClose() else trySave()
                }
            }
        }
    }
    BackHandler { leaveOnBack() }

    Scaffold(
        containerColor = c.bg,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            GroveTopBar(
                leading = {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = ::tryClose)
                            .padding(12.dp),
                    ) {
                        Text("×", fontFamily = PlexSans, fontSize = 22.sp, color = c.ink)
                    }
                    if (dirty || lastAutoSavedAt != null) {
                        Icon(
                            Icons.Outlined.Save,
                            contentDescription = stringResource(if (dirty) R.string.read_unsaved_save else R.string.capture_saved),
                            tint = if (dirty) c.green else c.ink3,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (dirty) {
                                        saveNow()
                                    } else {
                                        val formatted = lastAutoSavedAt?.let(AutoSaveTimestamp::format)
                                        Toast.makeText(
                                            toastContext,
                                            resources.getString(R.string.capture_autosaved_at, formatted),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                                .padding(10.dp),
                        )
                    }
                },
                title = {
                    Text(
                        template.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = c.ink,
                    )
                },
                actions = {
                    // The metadata sheet edits keyword/priority/tags/planning on the
                    // draft's single headline. Hidden for a body-only capture, whose
                    // heading already exists in the file.
                    if (!bodyOnly) {
                        IconGlyph("☰", onClick = { metadataOpen = true })
                    }
                    ReadEditToggle(isEditing = !readMode, onToggle = { readMode = !readMode })
                },
            )
        },
    ) { padding ->
        // ime.getBottom > 0 tracks the live keyboard height, unlike isImeVisible's
        // visibility flag, which can get stuck true after a gesture-dismiss that
        // leaves the field focused.
        val imeVisible by rememberImeVisible()
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                // union (not sum) of nav-bar and ime bottom insets: the ime inset
                // already spans down to the screen edge when the keyboard is up,
                // so adding navigationBarsPadding on top double-counted it and
                // left a gap above the keyboard.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)),
        ) {
            CaptureTargetBar(
                template = template,
                today = now.toLocalDate(),
                targetOutline = targetOutline,
                targetHeadingMissing = targetHeadingMissing,
                bodyOnly = bodyOnly,
            )
            (saveState as? SaveState.Failed)?.let { failed ->
                Text(
                    failed.message.asString(),
                    fontFamily = PlexSans, fontSize = 13.sp, color = c.red,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
            }
            // The suggestion slot: there whenever the keyboard is up, chips or not.
            val slotShown = imeVisible
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (readMode) {
                  // Inline images and attachment chips, resolved against the target file.
                  val previewDoc = draftDoc
                  val previewHeadline = previewDoc.headlines.firstOrNull()
                  ProvideAttachmentRendering(
                    orgFile = attachTarget,
                    doc = previewDoc,
                    preferLines = null,
                    openTarget = {},
                    toast = attach::showToast,
                    openImage = onOpenImage,
                  ) {
                    if (bodyOnly) {
                        DraftIntroPreview(
                            doc = previewDoc,
                            showTitle = false,
                            modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                        )
                    } else if (previewHeadline != null) {
                        DraftPreview(
                            doc = previewDoc,
                            headline = previewHeadline,
                            modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                        )
                    } else {
                        DraftIntroPreview(
                            doc = previewDoc,
                            modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                        )
                    }
                  }
                } else {
                    ContentFontScale(editModeFontSize) {
                        // The field owns its own vertical scrolling (rather than
                        // being wrapped in Modifier.verticalScroll): that is what
                        // lets Compose auto-scroll while a selection handle is
                        // dragged past the top or bottom edge, and keeps the cursor
                        // visible when the keyboard shrinks the viewport.
                        Column(Modifier.fillMaxSize()) {
                            if (targetHeadingMissing) {
                                TargetHeadingMissingWarning(template.targetFile)
                            }
                            BasicTextField(
                                state = textState,
                                inputTransformation = remember(keywords, capitalizeHeadings) {
                                    orgInputTransformation(keywords, capitalizeHeadings)
                                },
                                outputTransformation = remember(c, keywords) {
                                    OrgSyntaxHighlight(c, keywords, trailingBlankLines = EditorBottomMarginLines)
                                },
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                lineLimits = TextFieldLineLimits.MultiLine(),
                                textStyle = TextStyle(
                                    fontFamily = PlexMono, fontSize = 14.sp,
                                    lineHeight = 1.9.em, color = c.ink,
                                    textDirection = EditorTextDirection,
                                ),
                                cursorBrush = SolidColor(c.accent),
                                onTextLayout = { getResult -> textLayout = getResult() },
                                scrollState = scrollState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    // Scrolls away like Read mode's top contentPadding.
                                    .scrollAwareTopInset(scrollState, 20.dp)
                                    // Clears the floating Save button; while the
                                    // suggestion strip shows (Save inside it), exactly
                                    // the strip, so no gap opens above its hairline.
                                    .padding(
                                        start = 20.dp, end = 20.dp,
                                        bottom = if (slotShown) SuggestionSlotHeight else 80.dp,
                                    )
                                    .currentLineHighlight(highlightCurrentLine, textState, scrollState, { textLayout }, bleed = 20.dp)
                                    .testTag("capture_body_field")
                                    .focusRequester(focusRequester),
                            )
                        }
                    }
                }
                // Save: one button for both states, so it morphs (size, corners, shadow,
                // label) instead of swapping. Keyboard down it is a 54dp FAB floating
                // bottom-right; keyboard up it shrinks to the compact 36dp form drawn over
                // the strip's trailing slot, which only reserves its width. Stays available
                // in Read mode too, so a metadata-only capture (state/dates/tags set from
                // the sheet, no further typing) can be saved without switching to Edit.
                val density = LocalDensity.current
                var saveWidth by remember { mutableStateOf(0.dp) }
                // Lift from the row's bottom edge: 16dp when floating, or the inset that
                // centres the 36dp button in the 50dp strip.
                val saveLift by animateDpAsState(
                    if (slotShown) (SuggestionSlotHeight - 36.dp) / 2 else 16.dp,
                    tween(EditorFabMorphMillis),
                    label = "saveLift",
                )
                // The strip sits flush on the toolbar; without it, Save floats on its own
                // (above the keyboard while it's up, since the column is ime-padded).
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(),
                ) {
                    if (slotShown) {
                        SuggestionSlot(
                            Modifier.align(Alignment.BottomStart),
                            trailing = { Spacer(Modifier.width(saveWidth)) },
                        ) {
                            // Link and block chips only while typing: with the keyboard down they'd just cover the draft.
                            val block = blockTrigger
                            val keyTrigger = propertyKeyTrigger
                            // Inside a drawer, a typed `:PRO` is a key, not a new drawer.
                            if (imeVisible && keyTrigger != null && propertyKeySuggestions.isNotEmpty()) {
                                PropertyKeySuggestionStrip(
                                    keys = propertyKeySuggestions,
                                    onPick = { key -> textState.applyPropertyKey(keyTrigger, key) },
                                    modifier = Modifier.align(Alignment.CenterStart),
                                )
                            } else if (imeVisible && block != null && keyTrigger == null) {
                                BlockTemplateSuggestionStrip(
                                    template = block.template,
                                    onPick = { textState.applyBlockTemplate(block) },
                                    modifier = Modifier.align(Alignment.CenterStart),
                                )
                            }
                        }
                    }
                    CaptureSaveButton(
                        compact = slotShown,
                        saving = saveState is SaveState.Saving,
                        enabled = saveState !is SaveState.Saving,
                        onClick = { trySave() },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp)
                            .offset { IntOffset(0, -saveLift.roundToPx()) }
                            // Only the compact width matters: that is what the strip reserves.
                            .onSizeChanged { if (slotShown) saveWidth = with(density) { it.width.toDp() } },
                    )
                }
                // Keyboard down, the progress snackbar clears the floating 54dp Save FAB
                // (16dp off the bottom); keyboard up, it floats above the suggestion strip.
                AttachOverlays(attach, bottomInset = if (slotShown) SuggestionSlotHeight else 70.dp)
            }
            if (!readMode && imeVisible) EditorToolbar(
                onWrap = { marker -> textState.applyEdit { wrapSelection(it, marker) } },
                onInsert = { snippet -> textState.applyEdit { insertAtCursor(it, snippet) } },
                onLink = { textState.applyToolbarLink(clipboard) },
                onHeading = {
                    textState.applyEdit {
                        val edit = LineEditing.insertHeadingStar(it.text, it.selection.start)
                        TextFieldValue(edit.text, TextRange(edit.cursor))
                    }
                },
                onIndent = { delta ->
                    textState.applyEdit {
                        LineEditing.changeListIndent(it.text, it.selection.start, delta)
                            ?.let { edit -> TextFieldValue(edit.text, TextRange(edit.cursor)) }
                    }
                },
                onAttach = {
                    keyboard?.hide()
                    attach.open()
                },
            )
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.editor_discard_blank_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Column {
                    Text(
                        stringResource(R.string.capture_discard_body),
                        fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                    )
                    if (attach.hasSessionAttachments) {
                        DeleteAttachmentsCheckbox(
                            checked = deleteAttachmentsOnDiscard,
                            detail = captureAttachmentsDetail(
                                LocalResources.current,
                                attach.addedFiles.size,
                                addedTo = attach.addedDiskFileId?.let { attachTarget.substringAfterLast('/') }
                                    ?: attach.addedDiskHeading?.title,
                                idAdded = attach.addedDiskFileId != null || attach.addedDiskHeading?.marks?.id != null,
                                tagAdded = attach.addedDiskHeading?.marks?.tag,
                            ),
                        ) { deleteAttachmentsOnDiscard = it }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    trySave()
                }) {
                    Text(stringResource(R.string.action_save), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    discard(deleteAttachments = attach.hasSessionAttachments && deleteAttachmentsOnDiscard)
                }) {
                    Text(stringResource(R.string.action_discard), color = c.red)
                }
            },
        )
    }

    if (showEmptyHeadingAlert) {
        AlertDialog(
            onDismissRequest = { showEmptyHeadingAlert = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.capture_add_heading_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Text(
                    stringResource(R.string.capture_add_heading_body),
                    fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = { showEmptyHeadingAlert = false }) {
                    Text(stringResource(R.string.action_ok), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    if (metadataOpen) {
        MetadataSheet(
            headline = draftHeadline,
            keywords = keywords,
            allTags = allTags,
            onChangeKeyword = { kw ->
                mutateDraft { d, h -> OrgMutations.changeKeyword(d, h, kw, d.keywords, LocalDateTime.now()) }
            },
            onSetPriority = { p -> mutateDraft { d, h -> OrgMutations.setPriority(d, h, p) } },
            onSetTags = { tags -> mutateDraft { d, h -> OrgMutations.setTags(d, h, tags) } },
            onSetPlanningDates = { sched, dead, active ->
                mutateDraft { d, h -> OrgMutations.setPlanningAndActiveTimestamps(d, h, sched, dead, active) }
            },
            onAddNote = { note ->
                val stamp = LocalDateTime.now().let {
                    OrgTimestamp(it.toLocalDate(), time = it.toLocalTime().withSecond(0).withNano(0), active = false)
                }
                mutateDraft { d, h -> OrgMutations.appendLogbookNote(d, h, note.trim(), stamp) }
            },
            onGenerateId = {
                coroutineScope.launch {
                    val id = host.newOrgId()
                    mutateDraft { d, h -> OrgMutations.upsertProperty(d, h, "ID", id) }
                }
            },
            onRefile = {},
            showRefile = false,
            onIdCopied = {
                Toast.makeText(
                    toastContext,
                    R.string.metadata_toast_org_id_copied,
                    Toast.LENGTH_SHORT,
                ).show()
            },
            clock = if (!viewModel.clocking) ClockControl.Hidden else ClockControl.of(
                draftDoc, draftHeadline,
                onIn = { viewModel.clockInDraft(readDraft, replaceDraft) },
                onOut = { viewModel.clockOutDraft(readDraft, replaceDraft) },
                onCancel = { viewModel.cancelClockDraft(readDraft, replaceDraft) },
            ),
            onDismiss = { metadataOpen = false },
        )
    }

    ClockDialogsHost(viewModel.clockActions)
    LaunchedEffect(viewModel) {
        viewModel.clockMessages.collect { message ->
            Toast.makeText(toastContext, message.resolve(toastContext), Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Read mode's inline preview (design spec §8 hamburger/read-edit toggle): a
 * lighter render of the draft than [com.rrajath.grove.taskeditor.ui.screens.ReadNoteScreen]'s
 * NoteContent, since a capture draft has no file/vault identity yet to
 * navigate from (links, checkbox-toggle-writes-to-disk, refile all assume a
 * saved note). Body lines get inline org markup via [annotateOrgInline]; block
 * structure (lists, tables, code blocks) renders as plain lines.
 */
@Composable
private fun DraftPreview(doc: OrgDocument, headline: OrgHeadline, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        val tags = doc.inheritedTags(headline)
        if (tags.isNotEmpty()) {
            Row {
                tags.forEach { tag ->
                    Pill(tag, fg = c.accent, bg = c.accentSoft, outline = true)
                    Spacer(Modifier.width(7.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            headline.keyword?.let { kw ->
                val (fg, bg) = if (doc.keywords.isDone(kw)) c.green to c.greenSoft else c.amber to c.amberSoft
                Pill(kw, fg = fg, bg = bg)
                Spacer(Modifier.width(8.dp))
            }
            headline.priority?.let { p ->
                Text(
                    "[#$p]", fontFamily = PlexMono, fontWeight = FontWeight.Bold,
                    fontSize = 12.sp, color = c.priorityColor(p),
                )
                Spacer(Modifier.width(8.dp))
            }
        }
        Text(
            annotateOrgInline(headline.title.ifBlank { stringResource(R.string.capture_no_heading_yet) }, c),
            fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp, color = if (headline.title.isBlank()) c.ink3 else c.ink, lineHeight = 1.3.em,
        )
        if (headline.planning.scheduled != null || headline.planning.deadline != null) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                headline.planning.scheduled?.let {
                    Pill("SCHEDULED " + it.formatHuman(), fg = c.blue, bg = c.blueSoft)
                }
                headline.planning.deadline?.let {
                    Pill("DEADLINE " + it.formatHuman(), fg = c.red, bg = c.redSoft)
                }
            }
        }
        val body = doc.bodyOf(headline)
        if (body.any { it.isNotBlank() }) {
            Spacer(Modifier.height(16.dp))
            // The Read-mode block renderer, as in DraftIntroPreview, so attachment
            // images show inline and lists/tables render structured.
            SelectionContainer {
                Column {
                    BodyBlocks(
                        bodyLines = body,
                        lineOffset = headline.bodyStart,
                        onToggleCheckbox = { _, _ -> },
                        openTarget = {},
                        onLinkLongPress = { _, _, _ -> },
                        onEditAt = {},
                    )
                }
            }
        }
    }
}

/**
 * Read mode's inline preview for a headline-less draft (file-level
 * `:PROPERTIES:`/`#+title:` plus body, no leading `* ` headline yet). Renders
 * the `#+title:` in place of a headline title, then the heading-less content --
 * what the app elsewhere calls the "intro" (see [OrgDocument.introBody]) -- via
 * [BodyBlocks], the same block renderer
 * [com.rrajath.grove.taskeditor.ui.screens.ReadNoteScreen] uses for a saved file's intro,
 * so lists/tables/code blocks render structured rather than as plain lines.
 * Links and checkboxes are inert here, same rationale as [DraftPreview]: a
 * capture draft has no file/vault identity yet to navigate from or write a
 * checkbox toggle to. Any headlines the user has since typed into the draft
 * render below the intro, in file order.
 */
@Composable
private fun DraftIntroPreview(doc: OrgDocument, modifier: Modifier = Modifier, showTitle: Boolean = true) {
    val c = MaterialTheme.grove
    val title = doc.fileTitle
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        // A body-only capture hides the title: its heading already exists in the file.
        if (showTitle) {
            Text(
                annotateOrgInline(title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.capture_no_title_yet), c),
                fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                color = if (title.isNullOrBlank()) c.ink3 else c.ink,
                lineHeight = 1.3.em,
            )
        }
        if (doc.introBody.any { it.isNotBlank() }) {
            if (showTitle) Spacer(Modifier.height(16.dp))
            SelectionContainer {
                Column {
                    BodyBlocks(
                        bodyLines = doc.introBody,
                        lineOffset = doc.introStart,
                        onToggleCheckbox = { _, _ -> },
                        openTarget = {},
                        onLinkLongPress = { _, _, _ -> },
                        onEditAt = {},
                    )
                }
            }
        }
        doc.headlines.forEach { h ->
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                h.keyword?.let { kw ->
                    val (fg, bg) = if (doc.keywords.isDone(kw)) c.green to c.greenSoft else c.amber to c.amberSoft
                    Pill(kw, fg = fg, bg = bg)
                    Spacer(Modifier.width(8.dp))
                }
                h.priority?.let { p ->
                    Text(
                        "[#$p]", fontFamily = PlexMono, fontWeight = FontWeight.Bold,
                        fontSize = 12.sp, color = c.priorityColor(p),
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
            Text(
                annotateOrgInline(h.title, c),
                fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp, color = c.ink, lineHeight = 1.3.em,
            )
            val body = doc.bodyOf(h)
            if (body.any { it.isNotBlank() }) {
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Column {
                        BodyBlocks(
                            bodyLines = body,
                            lineOffset = h.bodyStart,
                            onToggleCheckbox = { _, _ -> },
                            openTarget = {},
                            onLinkLongPress = { _, _, _ -> },
                            onEditAt = {},
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shown above a body-only capture's field when the target heading couldn't be
 * found in [targetFile], so the user learns before saving that the capture has
 * nowhere to go.
 */
@Composable
private fun TargetHeadingMissingWarning(targetFile: String) {
    val c = MaterialTheme.grove
    Text(
        stringResource(R.string.capture_heading_missing, targetFile),
        fontFamily = PlexSans, fontSize = 13.sp, color = c.red,
        modifier = Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp),
    )
}

/** Where the capture lands, below the top bar; datetree targets add the date trail and day chip. */
@Composable
private fun CaptureTargetBar(
    template: CaptureTemplate,
    today: LocalDate,
    /** Under-heading target's ancestors + the heading itself; null while loading or missing. */
    targetOutline: List<String>?,
    targetHeadingMissing: Boolean,
    bodyOnly: Boolean,
) {
    val c = MaterialTheme.grove
    val location = template.location
    if (location is TargetLocation.Datetree) {
        DatetreeBreadcrumb(template, location, today, targetOutline, targetHeadingMissing)
        return
    }
    val label = buildAnnotatedString {
        val fileStyle = SpanStyle(color = c.accent, fontWeight = FontWeight.SemiBold)
        withStyle(fileStyle) { append(template.targetFile) }
        withStyle(SpanStyle(color = c.ink2)) {
            val headings = when {
                targetOutline != null -> targetOutline
                targetHeadingMissing && location is TargetLocation.UnderHeading ->
                    listOf(location.headingLabel.orEmpty())
                else -> emptyList()
            }
            headings.forEach { append(" › "); append(it) }
        }
    }
    val (pill, pillFg, pillBg) = when {
        location is TargetLocation.UnderHeading -> when {
            targetHeadingMissing -> Triple(R.string.capture_pill_not_found, c.red, c.redSoft)
            bodyOnly -> Triple(R.string.capture_pill_under_heading, c.accent, c.accentSoft)
            location.appendLast -> Triple(R.string.capture_pill_last_child, c.accent, c.accentSoft)
            else -> Triple(R.string.capture_pill_first_child, c.accent, c.accentSoft)
        }
        location is TargetLocation.TopOfFile -> Triple(R.string.capture_pill_top_of_file, c.accent, c.accentSoft)
        else -> Triple(R.string.capture_pill_bottom_of_file, c.accent, c.accentSoft)
    }
    CaptureTargetBarFrame {
        // Middle-ellipsized so a long path keeps both the file and the target heading visible.
        Text(
            label,
            fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink2,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f).testTag("capture_target_path"),
        )
        Spacer(Modifier.width(8.dp))
        Pill(stringResource(pill), fg = pillFg, bg = pillBg)
    }
}

@Composable
private fun CaptureTargetBarFrame(content: @Composable RowScope.() -> Unit) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.surface)
            .border(1.dp, c.line)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun DatetreeBreadcrumb(
    template: CaptureTemplate,
    location: TargetLocation.Datetree,
    today: LocalDate,
    /** The "Inside heading" outline, ancestors first; null while loading or missing. */
    targetOutline: List<String>?,
    targetHeadingMissing: Boolean,
) {
    val c = MaterialTheme.grove
    val headings = when {
        !location.hasHeading -> emptyList()
        targetOutline != null -> targetOutline
        else -> listOfNotNull(location.path.lastOrNull() ?: location.id?.let { "#$it" })
    }
    // Year, then month or ISO week; the last node (day, or month for a month
    // tree) is the highlighted chip.
    val month = today.month.getDisplayName(java.time.format.TextStyle.FULL, orgLocale())
    val (branch, leaf) = when (location.treeType) {
        DatetreeType.DAY -> listOf(CaptureInserter.yearTitle(today), month) to
            "${OrgTimestamp.dayAbbrev(today)} ${today.dayOfMonth}"
        DatetreeType.WEEK -> listOf(
            today.get(IsoFields.WEEK_BASED_YEAR).toString(),
            "W%02d".format(today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)),
        ) to "${OrgTimestamp.dayAbbrev(today)} ${today.dayOfMonth}"
        DatetreeType.MONTH -> listOf(CaptureInserter.yearTitle(today)) to month
    }
    CaptureTargetBarFrame {
        // The  t breadcrumb shares the row with the trailing pill; only the file
        // name and heading path may shrink (ellipsized), so nothing ever wraps vertically.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                template.targetFile,
                fontFamily = PlexMono, fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp, color = c.accent,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (headings.isNotEmpty()) {
                Text(
                    headings.joinToString(separator = " › ", prefix = " › "),
                    fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink2,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Text(
                branch.joinToString(separator = " › ", prefix = " › ", postfix = " › "),
                fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink2,
                maxLines = 1,
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(c.accentSoft)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    leaf,
                    fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        if (targetHeadingMissing) Pill(stringResource(R.string.capture_pill_not_found), fg = c.red, bg = c.redSoft)
        else Pill(stringResource(R.string.capture_pill_auto_created), fg = c.green, bg = c.greenSoft)
    }
}

@Composable
private fun PromptDialog(
    prompts: List<String>,
    onCancel: () -> Unit,
    onDone: (Map<String, String>) -> Unit,
) {
    val c = MaterialTheme.grove
    var values by remember { mutableStateOf(prompts.associateWith { "" }) }
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = c.surface,
        title = {
            Text(
                prompts.singleOrNull() ?: stringResource(R.string.capture_prompt_fill_in),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink,
            )
        },
        text = {
            Column {
                prompts.forEach { prompt ->
                    if (prompts.size > 1) {
                        Text(prompt, fontFamily = PlexSans, fontSize = 13.sp, color = c.ink2)
                    }
                    OutlinedTextField(
                        value = values[prompt].orEmpty(),
                        onValueChange = { values = values + (prompt to it) },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = PlexSans, color = c.ink),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(values) }) {
                Text(stringResource(R.string.capture_prompt_continue), color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel), color = c.ink2) }
        },
    )
}

/**
 * Capture Editor's Save button. Floating (keyboard down) it is a 54dp FAB, 18dp
 * corners, accent shadow, like the other FABs; [compact] (inside the suggestion
 * strip) it is 36dp tall, 10dp corners, flat. Flipping [compact] morphs between
 * the two over [EditorFabMorphMillis], as EditorMenuFab does.
 */
@Composable
private fun CaptureSaveButton(
    compact: Boolean,
    saving: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val t by animateFloatAsState(if (compact) 1f else 0f, tween(EditorFabMorphMillis), label = "saveMorph")
    val shape = RoundedCornerShape(lerp(18.dp, 10.dp, t))
    Box(
        modifier
            .height(lerp(54.dp, 36.dp, t))
            .shadow(
                elevation = lerp(10.dp, 0.dp, t),
                shape = shape,
                clip = false,
                ambientColor = c.accent,
                spotColor = c.accent,
            )
            .clip(shape)
            .background(c.accent)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("capture_save")
            .padding(horizontal = lerp(22.dp, 16.dp, t)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(if (saving) R.string.capture_saving else R.string.action_save),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = (15f - 1.5f * t).sp, color = c.accentInk,
        )
    }
}

/**
 * The discard dialog's checkbox detail: `2 files added in this capture`, plus
 * `, and the :ID: added to inbox.org` when the no-heading fallback gave the
 * target file one.
 */
/** The discard checkbox's detail: the files, plus the `:ID:` and/or attachment tag added to [addedTo] on disk. */
fun captureAttachmentsDetail(
    res: Resources,
    fileCount: Int,
    addedTo: String?,
    idAdded: Boolean,
    tagAdded: String?,
): String {
    val files = if (fileCount == 0) {
        res.getString(R.string.capture_attach_still_copying)
    } else {
        res.getQuantityString(R.plurals.capture_attach_files_added, fileCount, fileCount)
    }
    val id = ":ID:".takeIf { idAdded } // i18n: org property name
    val tag = tagAdded?.let { res.getString(R.string.capture_attach_mark_tag, ":$it:") }
    val marks = when {
        id != null && tag != null -> res.getString(R.string.capture_attach_marks_both, id, tag)
        else -> id ?: tag
    }
    return if (addedTo == null || marks == null) files else res.getString(R.string.capture_attach_marks_added, files, marks, addedTo)
}
