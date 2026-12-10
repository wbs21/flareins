package com.rrajath.grove.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capturefeature.ui.capture.CaptureViewModel
import com.rrajath.grove.capturefeature.ui.capture.TemplatesViewModel
import com.rrajath.grove.clock.asTaskEditorClock

/**
 * Host-side ViewModel factories for the Capture feature. They live in `:app`
 * so the feature module never reads `GroveApplication`.
 */
object CaptureViewModelFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as GroveApplication
        return CaptureViewModel(
            templatesRepository = app.templatesRepository,
            database = app.database,
            sync = app.syncManager,
            vaultFlow = app.vault,
            settings = app.settingsRepository,
            dispatchers = app.dispatchers,
            orgIds = { app.orgIdAllocator.next() },
            clockService = app.clockService.asTaskEditorClock(),
        ) as T
    }
}

object TemplatesViewModelFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as GroveApplication
        return TemplatesViewModel(
            app.templatesRepository,
            app.database,
            app.vault,
            app.dispatchers,
        ) as T
    }
}
