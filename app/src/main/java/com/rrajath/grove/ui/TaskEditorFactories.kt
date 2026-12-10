package com.rrajath.grove.ui

import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModelProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.clock.asTaskEditorClock
import com.rrajath.grove.taskeditor.ui.editor.EditorViewModel
import com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel

/**
 * Factories for the `:task-editor` view models. They live in `:app` because
 * they read [GroveApplication]: the module's view models only know their ports.
 */
internal fun editorViewModelFactory(): ViewModelProvider.Factory = factory { app ->
    EditorViewModel(
        app.vault,
        app.syncManager,
        app.database,
        app.settingsRepository,
        app.keywords,
        app.dispatchers,
        attachFollow = app.attachmentFollow,
        attachDirMoves = app.attachDirMoves,
        attachmentLifecycle = app::attachmentLifecycle,
        orgIds = app.orgIdAllocator::next,
        clock = app.clockService.asTaskEditorClock(),
        appLifecycle = ProcessLifecycleOwner.get().lifecycle,
    )
}

internal fun documentViewModelFactory(): ViewModelProvider.Factory = factory { app ->
    DocumentViewModel(
        vaultFlow = app.vault,
        keywordsFlow = app.keywords,
        sync = app.syncManager,
        database = app.database,
        settings = app.settingsRepository,
        favorites = app.favoritesRepository,
        dispatchers = app.dispatchers,
        app = app,
        orgIds = app.orgIdAllocator::allocate,
        clock = app.clockService.asTaskEditorClock(),
        fileIndexed = app.fileIndexed,
    )
}
