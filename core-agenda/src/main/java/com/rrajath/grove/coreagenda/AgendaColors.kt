package com.rrajath.grove.coreagenda

import androidx.compose.ui.graphics.Color
import com.rrajath.grove.coreui.ui.theme.GroveColors

/** Priority accent used by both the Agenda screen and the ledger widget. */
fun GroveColors.agendaPriorityColor(priority: String): Color = when (priority.uppercase()) {
    "A" -> red
    "B" -> amber
    "C" -> blue
    else -> ink3
}

/** Tone-to-theme mapping shared by every agenda row renderer. */
fun GroveColors.metaColor(tone: AgendaMetaTone): Color = when (tone) {
    AgendaMetaTone.NORMAL -> ink2
    AgendaMetaTone.MUTED -> ink3
    AgendaMetaTone.DANGER -> red
    AgendaMetaTone.TAG -> synTag
    AgendaMetaTone.EVENT -> violet
}
