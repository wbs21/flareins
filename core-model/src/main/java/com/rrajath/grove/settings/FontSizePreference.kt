package com.rrajath.grove.coremodel.settings

import androidx.annotation.StringRes
import com.rrajath.grove.coremodel.R

enum class FontSizePreference(val storageKey: String, val scale: Float, @StringRes val labelRes: Int) {
    SMALL("small", 0.9f, R.string.settings_font_size_small),
    MEDIUM("medium", 1.0f, R.string.settings_font_size_medium),
    LARGE("large", 1.12f, R.string.settings_font_size_large);

    companion object {
        fun fromStorage(value: String?): FontSizePreference =
            entries.firstOrNull { it.storageKey == value } ?: MEDIUM
    }
}

