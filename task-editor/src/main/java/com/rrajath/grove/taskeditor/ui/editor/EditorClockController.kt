package com.rrajath.grove.taskeditor.ui.editor

import com.rrajath.grove.coreorg.clock.ClockFix
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.ClockResult
import com.rrajath.grove.coreorg.clock.FileWrite
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.runningClock
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.taskeditor.port.TaskEditorClock
import com.rrajath.grove.taskeditor.ui.clock.ClockAction
import com.rrajath.grove.taskeditor.ui.clock.ClockActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/**
 * Clock actions for the editor buffer (clock in / out / cancel). They only
 * rewrite the in-memory buffer — the clock is saved with it, never on its own —
 * so this controller stays free of vault and save-lock concerns: the view model
 * hands in the parsed buffer, applies the patched text, and receives the disk
 * writes of a clock-in that closed other clocks.
 */
internal class EditorClockController(
    private val clock: TaskEditorClock?,
    private val scope: CoroutineScope,
    private val bufferHeadline: () -> Pair<OrgDocument, OrgHeadline>?,
    private val currentFileName: () -> String,
    /** Apply [result]'s buffer to the field if it still holds [from]. */
    private val applyBuffer: (from: String, result: ClockResult, action: ClockAction, minutes: Int?) -> Unit,
    /** Disk writes of a clock-in that closed other clocks (see `onClockWrites`). */
    private val onWrites: suspend (List<FileWrite>) -> Unit,
) {

    private val _actions = ClockActions()

    /** The switch and resolve dialogs a clock-in from this buffer waits on; shown by `ClockDialogsHost`. */
    val actions: ClockActions = _actions

    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)

    /** What to tell the user after a clock action, shown as a toast (an Undo here would have nothing to undo). */
    val messages: SharedFlow<UiText> = _messages

    /** Emit one post-action toast (the view model decides the applied/failed case). */
    fun emitMessage(message: UiText) {
        _messages.tryEmit(message)
    }

    /**
     * Clock in on the buffer's heading (`org-clock-in`) in the buffer only: the
     * new clock is saved with the buffer, never on its own. A clock running in
     * another file, or elsewhere in this one, is closed on disk once the switch
     * (or resolve) dialog is answered; [fixes] and [switchConfirmed] carry those
     * answers. The buffer changes as any metadata-sheet edit does.
     */
    fun clockIn(fixes: Map<ClockId, ClockFix> = emptyMap(), switchConfirmed: Boolean = false) {
        val service = clock ?: return
        scope.launch {
            val (doc, h) = bufferHeadline() ?: return@launch
            val fileName = currentFileName().ifEmpty { null }
            val result = service.clockInBuffer(fileName, doc, h.lineIndex, fixes, switchConfirmed)
            if (_actions.offer(result, h.title) { f, confirmed -> clockIn(f, confirmed) }) return@launch
            if (result is ClockResult.Done) onWrites(result.writes)
            applyBuffer(doc.text, result, ClockAction.IN, null)
        }
    }

    /** Clock out the buffer's heading (`org-clock-out`), in the buffer only. */
    fun clockOut() {
        val service = clock ?: return
        scope.launch {
            val (doc, h) = bufferHeadline() ?: return@launch
            val start = doc.runningClock(h)?.start ?: return@launch
            val text = service.clockOutBuffer(doc, h.lineIndex)
            val result = ClockActions.bufferResult(text)
            val minutes = ClockActions.loggedMinutes(text, doc.keywords, start)
            applyBuffer(doc.text, result, ClockAction.OUT, minutes)
        }
    }

    /** Cancel the buffer's running clock (`org-clock-cancel`), in the buffer only. */
    fun cancelClock() {
        val service = clock ?: return
        val (doc, h) = bufferHeadline() ?: return
        val result = ClockActions.bufferResult(service.cancelBuffer(doc, h.lineIndex))
        applyBuffer(doc.text, result, ClockAction.CANCEL, null)
    }
}
