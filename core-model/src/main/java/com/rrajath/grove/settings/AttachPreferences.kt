package com.rrajath.grove.coremodel.settings

import androidx.annotation.StringRes
import com.rrajath.grove.coremodel.R
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coremodel.ui.util.text

/**
 * Settings § Attachments: how Camera and Photos images are stored. [longEdge] is
 * the target long edge in px, or null to keep full resolution (HEIC is still
 * converted to JPEG). Files-picker attachments are always copied as-is.
 */
enum class AttachPhotoSize(val storageKey: String, @StringRes val labelRes: Int, val longEdge: Int?) {
    ORIGINAL("ORIGINAL", R.string.settings_attach_photo_size_original, null),
    LARGE("LARGE", R.string.settings_attach_photo_size_large, 2560),
    MEDIUM("MEDIUM", R.string.settings_attach_photo_size_medium, 1920),
    SMALL("SMALL", R.string.settings_attach_photo_size_small, 1280);

    companion object {
        fun fromStorage(value: String?): AttachPhotoSize = entries.firstOrNull { it.storageKey == value } ?: ORIGINAL
    }
}

/** Settings § Attachments: default read-mode width for inline images. */
enum class AttachImageWidth(val storageKey: String, @StringRes val labelRes: Int) {
    FIT("FIT", R.string.settings_attach_image_width_fit),
    FIXED("FIXED", R.string.settings_attach_image_width_fixed);

    companion object {
        const val DEFAULT_PX = 320
        const val MIN_PX = 120
        const val MAX_PX = 1200
        const val STEP_PX = 40

        fun fromStorage(value: String?): AttachImageWidth = entries.firstOrNull { it.storageKey == value } ?: FIT

        fun clampPx(px: Int): Int = px.coerceIn(MIN_PX, MAX_PX)
    }
}

/**
 * Settings § Attachments: the attachment folder (`org-attach-id-dir`). One or
 * more plain folder names, relative to each note's folder (`attach/`,
 * `.attach/`, `media/files/`), or with a leading `/` one folder at the vault
 * root (`/attach/`; see the attach module's `AttachConfig.isVaultRoot`).
 * No climbing or home-relative paths.
 */
object AttachFolder {
    const val DEFAULT = "data/"

    /** Why [raw] can't be used, or null when it can. */
    fun error(raw: String): UiText? {
        val v = raw.trim()
        val segments = v.split('/').filter { it.isNotEmpty() }
        val id = when {
            v.isEmpty() -> R.string.settings_attach_folder_error_empty
            '~' in v -> R.string.settings_attach_folder_error_tilde
            '\\' in v -> R.string.settings_attach_folder_error_backslash
            segments.isEmpty() -> R.string.settings_attach_folder_error_empty
            segments.any { it.trim() == ".." } -> R.string.settings_attach_folder_error_parent
            segments.any { it.trim() == "." } -> R.string.settings_attach_folder_error_dot
            segments.any { it != it.trim() } -> R.string.settings_attach_folder_error_space
            else -> return null
        }
        return UiText.res(id)
    }

    /**
     * [raw] trimmed, repeated `/` collapsed, one trailing `/`, and one leading
     * `/` kept for a vault-root folder; null when [error] rejects it.
     */
    fun normalize(raw: String): String? {
        if (error(raw) != null) return null
        val v = raw.trim()
        val root = if (v.startsWith("/")) "/" else ""
        return root + v.split('/').filter { it.isNotEmpty() }.joinToString("/") + "/"
    }

    /** A stored or imported value, falling back to [DEFAULT] when missing or invalid. */
    fun sanitize(raw: String?): String = raw?.let(::normalize) ?: DEFAULT
}

/**
 * Settings § Attachments: the tag a heading gets when files are attached to it
 * (`org-attach-auto-tag`), stored without colons. Empty means no tag.
 */
object AttachAutoTag {
    const val DEFAULT = "ATTACH"

    /** Why [raw] can't be used, or null when it can: blank (no tag) or a valid heading tag. */
    fun error(raw: String): UiText? = if (raw.isBlank()) null else com.rrajath.grove.coreorg.org.OrgTags.error(raw)?.text()

    /** [raw] trimmed (empty for no tag); null when [error] rejects it. */
    fun normalize(raw: String): String? = if (error(raw) != null) null else raw.trim()

    /** A stored or imported value: missing or invalid falls back to [DEFAULT]; empty stays empty. */
    fun sanitize(raw: String?): String = raw?.let(::normalize) ?: DEFAULT
}
