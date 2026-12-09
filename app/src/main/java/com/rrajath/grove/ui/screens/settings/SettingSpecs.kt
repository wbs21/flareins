package com.rrajath.grove.ui.screens.settings

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalResources
import com.rrajath.grove.R

/** A Settings sub-page with anchored, searchable rows. */
enum class SettingsPageId {
    APPEARANCE,
    CAPTURE_TEMPLATES,
    REMINDERS,
}

enum class SettingKind {
    TOGGLE,
    /** A segmented control (or another pick-one control). */
    CHOICE,
    /** A text or number field, slider, picker or action. */
    OTHER,
    /** A whole page with no single row to reveal (Help and About entries). */
    PAGE,
}

/**
 * One settings row: the single source of its label and description, and the id its row is
 * tagged with for the reveal.
 *
 * [description] is a representative hint. Pages whose hint depends on the current value
 * (or carries styling) keep their own hint and leave this as a representative one, or null.
 *
 * [revealFallback] is revealed instead when this row is hidden behind another setting.
 */
class SettingSpec(
    val id: String,
    val page: SettingsPageId,
    @StringRes val label: Int,
    @StringRes val description: Int? = null,
    val kind: SettingKind = SettingKind.OTHER,
    val descriptionArgs: List<Any> = emptyList(),
    val revealFallback: String? = null,
    /** The lowest API level whose page shows this row. */
    val minSdk: Int = 0,
) {
    val testTag: String get() = "setting:$id"
}

fun SettingSpec.labelString(res: Resources): String = res.getString(label)

fun SettingSpec.descriptionString(res: Resources): String? = description?.let { d ->
    val args = descriptionArgs
    if (args.isEmpty()) res.getString(d) else res.getString(d, *args.toTypedArray())
}

@Composable
@ReadOnlyComposable
fun SettingSpec.labelText(): String =
    labelString(LocalResources.current)

@Composable
@ReadOnlyComposable
fun SettingSpec.descriptionText(): String? =
    descriptionString(LocalResources.current)

/** Every settings row, in page order. Add a spec with every new settings row. */
object SettingSpecs {
    private fun s(
        id: String,
        page: SettingsPageId,
        @StringRes label: Int,
        @StringRes description: Int? = null,
        kind: SettingKind = SettingKind.OTHER,
        args: List<Any> = emptyList(),
        fallback: String? = null,
        minSdk: Int = 0,
    ) = SettingSpec(id, page, label, description, kind, args, fallback, minSdk)

    private val TOGGLE = SettingKind.TOGGLE
    private val CHOICE = SettingKind.CHOICE

    // Appearance
    val AppearanceTheme = s("appearance.theme", SettingsPageId.APPEARANCE, R.string.settings_appearance_theme, kind = CHOICE)
    val AppearanceSyncIcon = s("appearance.syncIcon", SettingsPageId.APPEARANCE, R.string.settings_appearance_sync_icon, kind = TOGGLE)
    val AppearanceTextSize = s(
        "appearance.textSize", SettingsPageId.APPEARANCE,
        R.string.settings_appearance_text_size, R.string.settings_appearance_text_size_hint, CHOICE,
    )
    val AppearanceDateLanguage = s(
        "appearance.dateLanguage", SettingsPageId.APPEARANCE,
        R.string.settings_appearance_date_language, R.string.settings_appearance_date_language_hint, CHOICE,
    )

    // Capture templates
    val TemplatesNew = s("templates.new", SettingsPageId.CAPTURE_TEMPLATES, R.string.settings_templates_new)
    val TemplatesNotification = s(
        "templates.notification", SettingsPageId.CAPTURE_TEMPLATES, R.string.settings_templates_notification, kind = TOGGLE,
    )

    // Reminders: all navigate-only, the page owns the permission rows.
    val RemindersEnable = s(
        "reminders.enable", SettingsPageId.REMINDERS, R.string.settings_reminders_enable, R.string.settings_reminders_enable_hint,
        TOGGLE, args = listOf("<2026-10-30 Thu 09:00>"), // i18n: org timestamp syntax
    )
    val RemindersLeadTime = s(
        "reminders.leadTime", SettingsPageId.REMINDERS,
        R.string.settings_reminders_notify_me, R.string.settings_reminders_notify_me_hint, CHOICE, fallback = "reminders.enable",
    )
    val RemindersUntimed = s(
        "reminders.untimed", SettingsPageId.REMINDERS,
        R.string.settings_reminders_untimed, R.string.settings_reminders_untimed_hint, TOGGLE, fallback = "reminders.enable",
    )
    val RemindersMorningBrief = s(
        "reminders.morningBrief", SettingsPageId.REMINDERS,
        R.string.settings_reminders_morning_brief, R.string.settings_reminders_morning_brief_hint, TOGGLE,
    )
    val RemindersSendAt = s(
        "reminders.sendAt", SettingsPageId.REMINDERS,
        R.string.settings_reminders_send_at, R.string.settings_reminders_send_at_hint, fallback = "reminders.morningBrief",
    )

    val all: List<SettingSpec> = listOf(
        AppearanceTheme, AppearanceSyncIcon, AppearanceTextSize, AppearanceDateLanguage,
        TemplatesNew, TemplatesNotification,
        RemindersEnable, RemindersLeadTime, RemindersUntimed, RemindersMorningBrief, RemindersSendAt,
    )

    fun byId(id: String): SettingSpec? = all.firstOrNull { it.id == id }
}
