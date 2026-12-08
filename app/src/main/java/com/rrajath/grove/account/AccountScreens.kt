package com.rrajath.grove.account

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.ui.components.SegmentedControl
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.vault.FileStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters

private val accountDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

private data class AccountEntryTarget(
    val date: LocalDate,
    val record: AccountRecord? = null,
)

private enum class AccountPeriod { WEEK, MONTH, YEAR }

@Composable
fun AccountHomeScreen(store: FileStore) {
    val c = MaterialTheme.grove
    val viewModel: AccountViewModel = viewModel(
        key = "account",
        factory = AccountViewModel.factory(store),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    var month by remember { mutableStateOf(YearMonth.now()) }
    var daySheet by remember { mutableStateOf<LocalDate?>(null) }
    var entry by remember { mutableStateOf<AccountEntryTarget?>(null) }
    var statsOpen by remember { mutableStateOf(false) }
    val today = LocalDate.now()

    LaunchedEffect(Unit) { viewModel.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    val byDate = remember(state.records) { state.records.groupBy { it.date } }
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]
    val weekdays = remember(locale) {
        DayOfWeek.entries.map { it.getDisplayName(TextStyle.SHORT, locale) }
    }
    val cells = remember(month) {
        buildList {
            repeat(month.atDay(1).dayOfWeek.value - 1) { add(null) }
            for (day in 1..month.lengthOfMonth()) add(month.atDay(day))
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { month = month.minusMonths(1) }) {
                Text("‹", fontSize = 22.sp)
            }
            Text(
                month.toString(),
                fontFamily = PlexMono,
                fontSize = 14.sp,
                color = c.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = month.isBefore(YearMonth.now()),
                onClick = { month = month.plusMonths(1) },
            ) {
                Text("›", fontSize = 22.sp)
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            weekdays.forEach { label ->
                Text(
                    label,
                    fontFamily = PlexSans,
                    fontSize = 10.sp,
                    color = c.ink3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                week.forEach { date ->
                    Box(Modifier.weight(1f).height(46.dp).padding(2.dp)) {
                        if (date != null) {
                            val future = date.isAfter(today)
                            val hasRecords = byDate[date].orEmpty().isNotEmpty()
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (date == today) c.surface2 else Color.Transparent)
                                    .clickable(enabled = !future) { daySheet = date },
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        date.dayOfMonth.toString(),
                                        fontFamily = PlexSans,
                                        fontSize = 12.sp,
                                        color = if (future) c.ink3 else c.ink,
                                    )
                                    if (hasRecords) {
                                        Box(
                                            Modifier
                                                .padding(top = 3.dp)
                                                .size(4.dp)
                                                .clip(CircleShape)
                                                .background(c.accent),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        Spacer(Modifier.height(18.dp))
        Button(
            onClick = { entry = AccountEntryTarget(today) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.account_add), fontFamily = PlexSans)
        }
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = { statsOpen = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(R.string.account_stats),
                fontFamily = PlexSans,
                color = c.accent,
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    daySheet?.let { date ->
        AccountDayDialog(
            date = date,
            records = byDate[date].orEmpty(),
            onEdit = { record -> entry = AccountEntryTarget(record.date, record) },
            onAdd = { entry = AccountEntryTarget(date) },
            onDismiss = { daySheet = null },
        )
    }

    entry?.let { target ->
        AccountEntryDialog(
            target = target,
            purposes = state.purposes,
            onDismiss = { entry = null },
            onSave = { date, amountCents, purpose ->
                if (target.record == null) {
                    viewModel.add(date, amountCents, purpose)
                } else {
                    viewModel.update(target.record, date, amountCents, purpose)
                }
                month = YearMonth.from(date)
                entry = null
            },
            onDelete = { record ->
                viewModel.delete(record)
                entry = null
            },
        )
    }

    if (statsOpen) {
        AccountStatsDialog(
            records = state.records,
            onDismiss = { statsOpen = false },
        )
    }
}

@Composable
private fun AccountDayDialog(
    date: LocalDate,
    records: List<AccountRecord>,
    onEdit: (AccountRecord) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    val total = records.sumOf { it.amountCents }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(date.format(accountDateFormatter), fontFamily = PlexMono) },
        text = {
            Column {
                if (records.isEmpty()) {
                    Text(
                        stringResource(R.string.account_no_records),
                        fontFamily = PlexSans,
                        fontSize = 13.sp,
                        color = c.ink3,
                    )
                } else {
                    Text(
                        stringResource(
                            R.string.account_day_total,
                            AccountOrg.formatAmount(total),
                        ),
                        fontFamily = PlexMono,
                        fontSize = 13.sp,
                        color = c.ink2,
                    )
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(records, key = { it.id }) { record ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onEdit(record) }
                                    .padding(vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AccountTagChip(record.purpose)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    stringResource(
                                        R.string.account_amount_with_unit,
                                        AccountOrg.formatAmount(record.amountCents),
                                    ),
                                    fontFamily = PlexMono,
                                    fontSize = 13.sp,
                                    color = c.ink,
                                )
                            }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(c.line),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAdd) {
                Text(stringResource(R.string.account_add), color = c.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun AccountEntryDialog(
    target: AccountEntryTarget,
    purposes: List<String>,
    onDismiss: () -> Unit,
    onSave: (LocalDate, Long, String) -> Unit,
    onDelete: (AccountRecord) -> Unit,
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val today = LocalDate.now()
    var date by remember(target) {
        mutableStateOf(target.record?.date ?: target.date)
    }
    var amount by remember(target) {
        mutableStateOf(target.record?.let { AccountOrg.formatAmount(it.amountCents) }.orEmpty())
    }
    var purpose by remember(target) {
        mutableStateOf(target.record?.purpose.orEmpty())
    }
    var confirmDelete by remember { mutableStateOf(false) }

    val amountCents = AccountOrg.parseAmountToCents(amount)
    val normalizedPurpose = AccountOrg.normalizePurpose(purpose)
    val amountError = amount.isNotBlank() && amountCents == null
    val purposeError = purpose.isNotBlank() && normalizedPurpose.isEmpty()
    val valid = amountCents != null &&
        normalizedPurpose.isNotEmpty() &&
        !date.isAfter(today)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (target.record == null) R.string.account_new_title
                    else R.string.account_edit_title,
                ),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedButton(
                    onClick = {
                        showAccountDatePicker(context, date) { date = it }
                    },
                ) {
                    Text(
                        date.format(accountDateFormatter) + " ▾",
                        fontFamily = PlexMono,
                    )
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = sanitizeAmountInput(it) },
                    label = { Text(stringResource(R.string.account_amount)) },
                    trailingIcon = {
                        Text(stringResource(R.string.account_amount_unit))
                    },
                    singleLine = true,
                    isError = amountError,
                    supportingText = if (amountError) {
                        { Text(stringResource(R.string.account_invalid_amount)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = purpose,
                    onValueChange = { purpose = it },
                    label = { Text(stringResource(R.string.account_purpose)) },
                    singleLine = true,
                    isError = purposeError,
                    supportingText = {
                        Text(
                            if (purposeError) {
                                stringResource(R.string.account_invalid_purpose)
                            } else {
                                stringResource(R.string.account_purpose_hint)
                            },
                        )
                    },
                )
                if (normalizedPurpose.isNotEmpty() &&
                    normalizedPurpose != purpose.trim()
                ) {
                    Text(
                        stringResource(R.string.account_tag_preview, normalizedPurpose),
                        fontFamily = PlexMono,
                        fontSize = 11.sp,
                        color = c.ink3,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (purposes.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.account_recent_purposes),
                        fontFamily = PlexSans,
                        fontSize = 12.sp,
                        color = c.ink3,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        purposes.forEach { value ->
                            AccountTagChip(value, onClick = { purpose = value })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { onSave(date, amountCents ?: return@TextButton, normalizedPurpose) },
            ) {
                Text(stringResource(R.string.action_save), color = c.accent)
            }
        },
        dismissButton = {
            Row {
                if (target.record != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(stringResource(R.string.action_delete), color = c.red)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )

    val record = target.record
    if (confirmDelete && record != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.account_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.account_delete_confirm_message,
                        AccountOrg.formatAmount(record.amountCents),
                        record.purpose,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete(record)
                    },
                ) {
                    Text(stringResource(R.string.action_delete), color = c.red)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun AccountStatsDialog(
    records: List<AccountRecord>,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    var period by remember { mutableStateOf(AccountPeriod.MONTH) }
    var anchor by remember { mutableStateOf(LocalDate.now()) }
    val range = remember(period, anchor) { accountPeriodRange(period, anchor) }
    val filtered = remember(records, range) {
        records.filter { it.date >= range.first && it.date <= range.second }
    }
    val total = filtered.sumOf { it.amountCents }
    val categories = remember(filtered) {
        filtered.groupBy { it.purpose }
            .mapValues { (_, values) -> values.sumOf { it.amountCents } }
            .toList()
            .sortedWith(
                compareByDescending<Pair<String, Long>> { it.second }
                    .thenBy { it.first },
            )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.account_stats_title)) },
        text = {
            Column {
                SegmentedControl(
                    options = listOf(
                        stringResource(R.string.account_period_week),
                        stringResource(R.string.account_period_month),
                        stringResource(R.string.account_period_year),
                    ),
                    selectedIndex = period.ordinal,
                    onSelect = { period = AccountPeriod.entries[it] },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            showAccountDatePicker(context, anchor) { anchor = it }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            accountPeriodLabel(period, range.first, range.second) + " ▾",
                            fontFamily = PlexMono,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { anchor = LocalDate.now() }) {
                        Text(
                            stringResource(R.string.account_stats_back_to_now),
                            fontFamily = PlexSans,
                            fontSize = 12.sp,
                            color = c.accent,
                        )
                    }
                }
                Text(
                    stringResource(
                        R.string.account_stats_total,
                        AccountOrg.formatAmount(total),
                    ),
                    fontFamily = PlexMono,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    color = c.ink,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
                if (categories.isEmpty()) {
                    Text(
                        stringResource(R.string.account_stats_empty),
                        fontFamily = PlexSans,
                        fontSize = 13.sp,
                        color = c.ink3,
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(categories, key = { it.first }) { (purpose, cents) ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AccountTagChip(purpose)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    stringResource(
                                        R.string.account_amount_with_unit,
                                        AccountOrg.formatAmount(cents),
                                    ),
                                    fontFamily = PlexMono,
                                    fontSize = 13.sp,
                                    color = c.ink,
                                )
                            }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(c.line),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun AccountTagChip(
    text: String,
    onClick: (() -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.surface3)
            .border(1.dp, c.line2, RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            fontFamily = PlexMono,
            fontSize = 11.sp,
            color = c.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
    }
}

private fun accountPeriodRange(period: AccountPeriod, anchor: LocalDate): Pair<LocalDate, LocalDate> =
    when (period) {
        AccountPeriod.WEEK -> {
            val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            start to start.plusDays(6)
        }
        AccountPeriod.MONTH -> {
            val month = YearMonth.from(anchor)
            month.atDay(1) to month.atEndOfMonth()
        }
        AccountPeriod.YEAR -> LocalDate.of(anchor.year, 1, 1) to LocalDate.of(anchor.year, 12, 31)
    }

private fun accountPeriodLabel(
    period: AccountPeriod,
    start: LocalDate,
    end: LocalDate,
): String = when (period) {
    AccountPeriod.WEEK -> "${start.format(accountDateFormatter)} ~ ${end.format(accountDateFormatter)}"
    AccountPeriod.MONTH -> YearMonth.from(start).toString()
    AccountPeriod.YEAR -> start.year.toString()
}

private fun sanitizeAmountInput(raw: String): String {
    val filtered = raw.filter { it.isDigit() || it == '.' }
    if (filtered.isEmpty()) return ""
    val dot = filtered.indexOf('.')
    if (dot < 0) return filtered.take(9)
    val integer = filtered.substring(0, dot).take(9).ifEmpty { "0" }
    val fraction = filtered.substring(dot + 1).filter { it.isDigit() }.take(2)
    return "$integer.$fraction"
}

private fun showAccountDatePicker(
    context: Context,
    initial: LocalDate,
    onPick: (LocalDate) -> Unit,
) {
    val dialog = DatePickerDialog(
        context,
        { _, year, month, day -> onPick(LocalDate.of(year, month + 1, day)) },
        initial.year,
        initial.monthValue - 1,
        initial.dayOfMonth,
    )
    dialog.datePicker.maxDate = System.currentTimeMillis()
    dialog.show()
}
