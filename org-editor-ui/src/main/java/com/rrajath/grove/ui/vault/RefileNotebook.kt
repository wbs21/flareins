package com.rrajath.grove.ui.vault

import androidx.compose.runtime.Immutable

/** One step of refile-picker drill-down state (design spec Gestures screen). */
@Immutable
data class RefileNotebook(val fileName: String, val noteCount: Int)
