package com.rrajath.grove.coremodel.ui.util

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/**
 * Text a ViewModel (or anything without a Context) hands to the UI, resolved against
 * string resources only when it's shown. This keeps ViewModel messages translatable
 * and makes them follow a language change without being rebuilt.
 *
 * Arguments may themselves be [UiText]; they're resolved first, so a message can embed
 * another translated phrase.
 */
sealed interface UiText {

    /** A `<string>` resource with optional format arguments. */
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText

    /** A `<plurals>` resource; [count] picks the form and, by default, is also the first argument. */
    data class Plural(@PluralsRes val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText

    /** Text that isn't ours to translate: a file name, a heading title, an OS error message. */
    data class Raw(val value: String) : UiText

    companion object {
        fun res(@StringRes id: Int, vararg args: Any): UiText = Res(id, args.toList())
        fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): UiText =
            Plural(id, count, if (args.isEmpty()) listOf(count) else args.toList())
        fun raw(value: String): UiText = Raw(value)
    }
}
