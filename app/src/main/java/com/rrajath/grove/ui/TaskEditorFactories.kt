package com.rrajath.grove.ui

import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModelProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.clock.asTaskEditorClock
import com.rrajath.grove.taskeditor.port.TaskTemplate
import com.rrajath.grove.taskeditor.port.TemplateProvider
import com.rrajath.grove.taskeditor.ui.editor.EditorViewModel
import com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel
import kotlinx.coroutines.flow.map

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
        templates = app.templateProvider,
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

/** The editor's template port over [GroveApplication.templatesRepository]. */
internal val GroveApplication.templateProvider: TemplateProvider
    get() = object : TemplateProvider {
        override val templates = templatesRepository.templates.map { list ->
            list.map { TaskTemplate(it.id, it.name, it.targetFile) }
        }
    }
