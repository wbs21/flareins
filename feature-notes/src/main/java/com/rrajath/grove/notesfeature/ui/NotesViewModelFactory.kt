package com.rrajath.grove.notesfeature.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/**
 * Feature-local ViewModel factory. Notes screens are handed their [Engine] and
 * dispatchers by the host, so these ViewModels never need to reach for the
 * application object. Kept here so every notes ViewModel shares one shape.
 */
internal fun <T : ViewModel> notesViewModelFactory(create: () -> T): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <V : ViewModel> create(modelClass: Class<V>): V = create() as V
    }
