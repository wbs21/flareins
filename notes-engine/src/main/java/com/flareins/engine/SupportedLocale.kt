package com.flareins.engine

/**
 * Locales shipped from day one. Only the App UI is localized — on-disk Markdown,
 * paths, frontmatter and `created::` stay ASCII/ISO forever.
 */
enum class SupportedLocale(
    val raw: String,
    val displayName: String,
) {
    EN("en", "English"),
    JA("ja", "日本語"),
    FR("fr", "Français"),
    DE("de", "Deutsch"),
    ES("es", "Español"),
    ZH_HANS("zh-Hans", "简体中文"),
    ZH_HANT("zh-Hant", "繁體中文");

    companion object {
        fun fromRaw(raw: String?): SupportedLocale = entries.firstOrNull { it.raw == raw } ?: EN
    }
}
