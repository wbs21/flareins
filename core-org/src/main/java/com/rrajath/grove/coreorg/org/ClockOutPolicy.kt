package com.rrajath.grove.coreorg.org

/**
 * What closing a clock does: `org-clock-out-when-done` ([whenDone], whether a
 * done transition clocks the heading out) and
 * `org-clock-out-remove-zero-time-clocks` ([removeZero]). The defaults are
 * FlareIns' setting defaults; Emacs' own default for [removeZero] is off.
 *
 * Lives in the pure-Kotlin `:core-org` module that :core-model builds on, so
 * settings can expose it without dragging Android into the org parser.
 */
data class ClockOutPolicy(val whenDone: Boolean = true, val removeZero: Boolean = true)
