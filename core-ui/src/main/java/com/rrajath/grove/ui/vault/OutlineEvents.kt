package com.rrajath.grove.coreui.ui.vault

import com.rrajath.grove.coremodel.ui.util.UiText

/** Transient bottom-center pill message (design spec: ~1.9s). */
data class OutlineToast(val message: UiText, val id: Long)


/**
 * Undoable-operation snackbar (design spec: ~4.2s with an UNDO action). A
 * notice with nothing to undo sets [undoable] false, so the bar shows no UNDO
 * and a tap can't revert an earlier action.
 */
data class OutlineSnack(val message: UiText, val id: Long, val undoable: Boolean = true)

