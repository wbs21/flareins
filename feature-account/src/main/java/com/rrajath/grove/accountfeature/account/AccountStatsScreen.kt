package com.rrajath.grove.accountfeature.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.accountfeature.R
import com.rrajath.grove.coreui.ui.components.SegmentedControl
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreorg.vault.FileStore
import java.time.LocalDate
import java.time.YearMonth
import com.flareins.record.AccountOrg

private enum class AccountStatsPeriod { MONTH, YEAR }

@Composable
fun AccountStatsScreen(store: FileStore) {
    val c = MaterialTheme.grove
    val viewModel: AccountViewModel = viewModel(
        key = "account_stats",
        factory = AccountViewModel.factory(store),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    var period by remember { mutableStateOf(AccountStatsPeriod.MONTH) }
    var anchor by remember { mutableStateOf(LocalDate.now().withDayOfMonth(1)) }
    val today = LocalDate.now()

    LaunchedEffect(Unit) { viewModel.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    val range = remember(period, anchor) { accountStatsRange(period, anchor) }
    val filtered = remember(state.records, range) {
        state.records.filter { it.date >= range.first && it.date <= range.second }
    }
    val total = filtered.sumOf { it.amountCents }
    val categories = remember(filtered) {
        filtered.groupBy { it.category }
            .mapValues { (_, values) ->
                values.sumOf { it.amountCents } to values.size
            }
            .toList()
            .sortedWith(
                compareByDescending<Pair<String, Pair<Long, Int>>> { it.second.first }
                    .thenBy { it.first },
            )
    }
    val canGoNext = when (period) {
        AccountStatsPeriod.MONTH -> YearMonth.from(anchor) < YearMonth.from(today)
        AccountStatsPeriod.YEAR -> anchor.year < today.year
    }

    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .background(c.bg)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            stringResource(R.string.account_stats_title),
            style = MaterialTheme.typography.titleLarge,
            color = c.ink,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(12.dp))
        SegmentedControl(
            options = listOf(
                stringResource(R.string.account_period_month),
                stringResource(R.string.account_period_year),
            ),
            selectedIndex = period.ordinal,
            onSelect = { period = AccountStatsPeriod.entries[it] },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { anchor = shiftPeriod(period, anchor, -1) },
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.account_stats_previous),
                    tint = c.ink,
                )
            }
            Text(
                accountStatsLabel(period, anchor),
                fontFamily = PlexMono,
                fontSize = 15.sp,
                color = c.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                enabled = canGoNext,
                onClick = { anchor = shiftPeriod(period, anchor, 1) },
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.account_stats_next),
                    tint = if (canGoNext) c.ink else c.ink3,
                )
            }
        }

        if (state.loading && state.records.isEmpty()) {
            Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = c.accent,
                    modifier = Modifier.size(24.dp),
                )
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
            ) {
                item {
                    Column(Modifier.padding(vertical = 10.dp)) {
                        Text(
                            stringResource(
                                R.string.account_stats_total,
                                AccountOrg.formatAmount(total),
                            ),
                            fontFamily = PlexMono,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 28.sp,
                            color = c.ink,
                        )
                        Text(
                            stringResource(R.string.account_stats_count, filtered.size),
                            fontFamily = PlexMono,
                            fontSize = 12.sp,
                            color = c.ink3,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                if (categories.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.account_stats_empty),
                            fontFamily = PlexSans,
                            fontSize = 13.sp,
                            color = c.ink3,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                } else {
                    items(categories, key = { it.first }) { (category, values) ->
                        val (amountCents, count) = values
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AccountTagChip(category)
                            Spacer(Modifier.weight(1f))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    stringResource(
                                        R.string.account_amount_with_unit,
                                        AccountOrg.formatAmount(amountCents),
                                    ),
                                    fontFamily = PlexMono,
                                    fontSize = 13.sp,
                                    color = c.ink,
                                )
                                Text(
                                    stringResource(R.string.account_stats_entries, count),
                                    fontFamily = PlexMono,
                                    fontSize = 11.sp,
                                    color = c.ink3,
                                )
                            }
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
    }
}

private fun shiftPeriod(
    period: AccountStatsPeriod,
    anchor: LocalDate,
    delta: Long,
): LocalDate = when (period) {
    AccountStatsPeriod.MONTH -> anchor.plusMonths(delta).withDayOfMonth(1)
    AccountStatsPeriod.YEAR -> anchor.plusYears(delta).withDayOfMonth(1)
}

private fun accountStatsRange(
    period: AccountStatsPeriod,
    anchor: LocalDate,
): Pair<LocalDate, LocalDate> = when (period) {
    AccountStatsPeriod.MONTH -> {
        val month = YearMonth.from(anchor)
        month.atDay(1) to month.atEndOfMonth()
    }
    AccountStatsPeriod.YEAR -> LocalDate.of(anchor.year, 1, 1) to LocalDate.of(anchor.year, 12, 31)
}

private fun accountStatsLabel(
    period: AccountStatsPeriod,
    anchor: LocalDate,
): String = when (period) {
    AccountStatsPeriod.MONTH -> YearMonth.from(anchor).toString()
    AccountStatsPeriod.YEAR -> anchor.year.toString()
}
