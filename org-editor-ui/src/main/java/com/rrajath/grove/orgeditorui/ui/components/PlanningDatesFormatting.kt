package com.rrajath.grove.orgeditorui.ui.components

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import com.rrajath.grove.orgeditorui.R
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.LocalDates
import com.rrajath.grove.coreorg.org.PlanningKind
import com.rrajath.grove.coreorg.org.Repeater
import com.rrajath.grove.coreorg.org.RepeaterType
import com.rrajath.grove.coreorg.org.ShorthandParse
import com.rrajath.grove.coreui.ui.util.uppercaseForUi
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Date/time/repeat label helpers for the planning-date pickers. Split from
 * PlanningDatesScreen.kt so the screen files stay about layout and state.
 */

// ---- formatting helpers -----------------------------------------------------

internal val HumanDate: DateTimeFormatter get() = LocalDates.formatter("EEEMMMd", "EEE, MMM d")
internal val ShortDate: DateTimeFormatter get() = LocalDates.formatter("MMMd", "MMM d")
internal val MonthLabel: DateTimeFormatter get() = LocalDates.formatter("yMMM", "MMM yyyy")
internal val ClockTime: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** A tab's name as shown: the org keyword for SCHEDULED / DEADLINE, translated for active timestamps. */
@Composable
@ReadOnlyComposable
internal fun tabLabel(kind: PlanningKind): String = when (kind) {
    PlanningKind.SCHEDULED, PlanningKind.DEADLINE -> kind.name
    PlanningKind.ACTIVE -> stringResource(R.string.planning_tab_active).uppercaseForUi()
}

internal fun datePresets(today: LocalDate): List<Pair<Int, LocalDate>> {
    fun next(target: java.time.DayOfWeek): LocalDate {
        val delta = ((target.value - today.dayOfWeek.value + 7) % 7).let { if (it == 0) 7 else it }
        return today.plusDays(delta.toLong())
    }
    return listOf(
        R.string.planning_preset_today to today,
        R.string.planning_preset_tomorrow to today.plusDays(1),
        R.string.planning_preset_this_weekend to next(java.time.DayOfWeek.SATURDAY),
        R.string.planning_preset_next_week to next(java.time.DayOfWeek.MONDAY),
    )
}

/** "**Time** · All day": the label is semibold, the current value is not. */
internal fun timeLabel(res: Resources, ts: OrgTimestamp?, ink: Color, ink2: Color): AnnotatedString {
    val value = ts?.time?.let { t ->
        t.format(ClockTime) + (ts.endTime?.let { " – ${it.format(ClockTime)}" } ?: "")
    } ?: res.getString(R.string.planning_all_day)
    return buildAnnotatedString {
        withStyle(SpanStyle(color = ink, fontWeight = FontWeight.SemiBold)) { append(res.getString(R.string.planning_time)) }
        withStyle(SpanStyle(color = ink2)) { append(" · $value") }
    }
}

/** "week" for one unit, "2 weeks" for more: the interval in the repeat sentence and the echo. */
internal fun intervalLabel(res: Resources, rep: Repeater): String {
    val n = rep.value
    return when (rep.unit) {
        'd' -> if (n == 1) res.getString(R.string.planning_unit_day) else res.getQuantityString(R.plurals.planning_units_day, n, n)
        'm' -> if (n == 1) res.getString(R.string.planning_unit_month) else res.getQuantityString(R.plurals.planning_units_month, n, n)
        'y' -> if (n == 1) res.getString(R.string.planning_unit_year) else res.getQuantityString(R.plurals.planning_units_year, n, n)
        'h' -> if (n == 1) res.getString(R.string.planning_unit_hour) else res.getQuantityString(R.plurals.planning_units_hour, n, n)
        else -> if (n == 1) res.getString(R.string.planning_unit_week) else res.getQuantityString(R.plurals.planning_units_week, n, n)
    }
}

/** "one week" for one unit, "2 weeks" for more: the interval inside the kind hints. */
internal fun intervalPhrase(res: Resources, rep: Repeater): String {
    if (rep.value != 1) return intervalLabel(res, rep)
    return res.getString(
        when (rep.unit) {
            'd' -> R.string.planning_one_day
            'm' -> R.string.planning_one_month
            'y' -> R.string.planning_one_year
            'h' -> R.string.planning_one_hour
            else -> R.string.planning_one_week
        },
    )
}

internal fun kindWords(res: Resources, type: RepeaterType): String = res.getString(
    when (type) {
        RepeaterType.CUMULATIVE -> R.string.planning_repeat_kind_cumulative
        RepeaterType.CATCH_UP -> R.string.planning_repeat_kind_catch_up
        RepeaterType.FUTURE -> R.string.planning_repeat_kind_future
    },
)

internal fun kindHint(res: Resources, rep: Repeater): String = res.getString(
    when (rep.type) {
        RepeaterType.CUMULATIVE -> R.string.planning_repeat_hint_cumulative
        RepeaterType.CATCH_UP -> R.string.planning_repeat_hint_catch_up
        RepeaterType.FUTURE -> R.string.planning_repeat_hint_future
    },
    intervalPhrase(res, rep),
)

internal fun relativeDay(res: Resources, date: LocalDate, today: LocalDate): String {
    val n = ChronoUnit.DAYS.between(today, date).toInt()
    return when {
        n == 0 -> res.getString(R.string.planning_relative_today)
        n == 1 -> res.getString(R.string.planning_relative_tomorrow)
        n == -1 -> res.getString(R.string.planning_relative_yesterday)
        n > 0 -> res.getQuantityString(R.plurals.planning_relative_in_days, n, n)
        else -> res.getQuantityString(R.plurals.planning_relative_days_ago, abs(n), abs(n))
    }
}

/**
 * The line under the shorthand field. [targetLabel] names the tab it will set and
 * [arrow] points at it ([forwardArrowGlyph], so it flips under RTL).
 */
internal fun shorthandEcho(
    res: Resources,
    parse: ShorthandParse,
    today: LocalDate,
    activeTab: PlanningKind,
    targetLabel: (PlanningKind) -> String,
    arrow: String,
): String = when (parse) {
    is ShorthandParse.Unrecognised ->
        // i18n: shorthand the parser understands, English only
        res.getString(R.string.planning_shorthand_not_understood, "fri", "+2w", "aug 3 10-11am")
    is ShorthandParse.Ok -> {
        val sh = parse.value
        // No explicit s:/d:/a: prefix falls back to the open tab (the same
        // fallback applyShorthand() uses), so the echo always names its target.
        val target = sh.target ?: activeTab
        val pointer = "$arrow ${targetLabel(target)}"
        val segments = listOfNotNull(
            sh.date?.let { "${it.format(HumanDate)} · ${relativeDay(res, it, today)}" },
            sh.time?.let { t ->
                t.format(ClockTime) + (sh.endTime?.let { "–${it.format(ClockTime)}" } ?: "")
            },
            sh.repeater?.let { r -> res.getString(R.string.planning_echo_every, intervalLabel(res, r), r.toString()) },
        )
        if (segments.isEmpty()) pointer else segments.joinToString("  ·  ") + "  " + pointer
    }
}
