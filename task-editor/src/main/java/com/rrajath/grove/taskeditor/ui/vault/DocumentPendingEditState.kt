package com.rrajath.grove.taskeditor.ui.vault

/**
 * Owns the note editor's unsaved buffer for the open document and the two
 * callbacks that hand changes back to that editor.
 *
 * Kept separate from [DocumentViewModel] so the "fold a read-mode mutation into
 * the buffer instead of writing to disk" policy has one home. The view model
 * still decides *when* to fold; this type only stores the edit and notifies.
 */
internal class DocumentPendingEditState {
    var edit: PendingEdit? = null
        private set

    val fileName: String? get() = edit?.fileName

    private var onBufferChanged: (String) -> Unit = {}
    private var onPersisted: () -> Unit = {}

    fun bind(
        edit: PendingEdit?,
        onBufferChanged: (String) -> Unit = {},
        onPersisted: () -> Unit = {},
    ) {
        this.edit = edit
        this.onBufferChanged = onBufferChanged
        this.onPersisted = onPersisted
    }

    /** The buffer for [fileName], or null when the editor holds no buffer for it. */
    fun forFile(fileName: String): PendingEdit? = edit?.takeIf { it.fileName == fileName }

    fun holds(fileName: String): Boolean = edit?.fileName == fileName

    /** Replace [base]'s buffer text with [text] and tell the editor it changed. */
    fun fold(base: PendingEdit, text: String) {
        edit = base.copy(text = text)
        onBufferChanged(text)
    }

    /** The buffer went to disk; the editor should let go of it. */
    fun persistAndClear() {
        edit = null
        onPersisted()
    }
}
