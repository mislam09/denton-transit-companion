package io.github.mislam09.dentontransit.ui.plan

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.planner.Journey
import io.github.mislam09.dentontransit.core.planner.NoJourneyReason
import io.github.mislam09.dentontransit.core.planner.PlanResult
import io.github.mislam09.dentontransit.core.planner.TimeConstraint
import io.github.mislam09.dentontransit.ui.Navigator
import io.github.mislam09.dentontransit.ui.common.DateButton
import io.github.mislam09.dentontransit.ui.common.FootNote
import io.github.mislam09.dentontransit.ui.common.IconAction
import io.github.mislam09.dentontransit.ui.common.LoadingBox
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.Notice
import io.github.mislam09.dentontransit.ui.common.Panel
import io.github.mislam09.dentontransit.ui.common.Screen
import io.github.mislam09.dentontransit.ui.common.ScreenTitle
import io.github.mislam09.dentontransit.ui.common.TimeButton
import io.github.mislam09.dentontransit.ui.common.roundUpToMinute
import io.github.mislam09.dentontransit.ui.search.StopPicker
import java.time.Instant

private enum class End { FROM, TO }

@Composable
fun PlanScreen(state: PlanState?, viewModel: PlanViewModel, navigator: Navigator) {
    LifecycleResumeEffect(viewModel) {
        viewModel.dropDeparted()
        onPauseOrDispose {}
    }
    var choosing by rememberSaveable { mutableStateOf<End?>(null) }
    if (state != null && choosing != null) {
        BackHandler { choosing = null }
        StopPicker(
            title = stringResource(if (choosing == End.FROM) R.string.choose_from else R.string.choose_to),
            schedule = state.schedule,
            onBack = { choosing = null },
            onChoose = { stopId ->
                if (choosing == End.FROM) viewModel.setFrom(stopId) else viewModel.setTo(stopId)
                choosing = null
            },
        )
        return
    }
    Screen(title = { ScreenTitle(stringResource(R.string.plan_title)) }, onBack = navigator.backFromTab()) { padding ->
        if (state == null) return@Screen LoadingBox(Modifier.padding(padding))
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { EndsPanel(state, viewModel, onChoose = { choosing = it }) }
            item { WhenControls(state, viewModel) }
            when (val outcome = state.outcome) {
                is PlanOutcome.Incomplete -> item {
                    if (outcome.stopIsGone) {
                        Notice(stringResource(R.string.plan_stop_gone), text = stringResource(R.string.plan_stop_gone_text))
                    } else {
                        FootNote(stringResource(R.string.plan_incomplete))
                    }
                }
                PlanOutcome.Searching -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                is PlanOutcome.Answer -> when (val result = outcome.result) {
                    is PlanResult.NotFound -> item { NotFoundNotice(result, state, viewModel) }
                    is PlanResult.Found -> options(result, state, viewModel, navigator)
                }
            }
        }
    }
}

private fun LazyListScope.options(
    found: PlanResult.Found,
    state: PlanState,
    viewModel: PlanViewModel,
    navigator: Navigator,
) {
    if (found.farFromTime) item { FarFromTimeNotice(found, state) }
    itemsIndexed(found.journeys, key = { _, it -> it.listKey() }) { index, journey ->
        JourneyCard(
            journey = journey,
            schedule = state.schedule,
            deadline = state.requested.takeIf { state.constraint == TimeConstraint.ARRIVE_BY },
            initiallyOpen = index == 0,
            onOpenRide = { navigator.openTrip(it.trip.id, it.serviceDate, it.board.stopId) },
        )
    }
    item {
        if (found.continueAt != null) {
            OutlinedButton(viewModel::showMore, Modifier.fillMaxWidth()) {
                Text(
                    when (state.constraint) {
                        TimeConstraint.ARRIVE_BY -> stringResource(R.string.show_earlier)
                        TimeConstraint.DEPART_AFTER -> stringResource(R.string.show_later)
                    },
                )
            }
        }
        FootNote(stringResource(R.string.plan_footnote))
    }
}

/** Two options that leave together always differ in rides or walking, or one of them would have been dropped. */
private fun Journey.listKey() = "$departure/${rides.size}/$walkSeconds"

@Composable
private fun FarFromTimeNotice(found: PlanResult.Found, state: PlanState) {
    val formats = LocalFormats.current
    val nearest = found.journeys.first().departure
    val (title, text) = when (state.constraint) {
        TimeConstraint.ARRIVE_BY -> R.string.far_before to R.string.far_before_text
        TimeConstraint.DEPART_AFTER -> R.string.far_after to R.string.far_after_text
    }
    Notice(
        stringResource(title, formats.time(state.time)),
        text = stringResource(text, formats.time(nearest), formats.date(state.schedule.time.dateOf(nearest))),
    )
}

@Composable
private fun EndsPanel(state: PlanState, viewModel: PlanViewModel, onChoose: (End) -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                EndRow(R.string.from, state.from) { onChoose(End.FROM) }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                EndRow(R.string.to, state.to) { onChoose(End.TO) }
            }
            IconAction(R.drawable.ic_swap, R.string.swap_direction, viewModel::swap)
        }
    }
}

@Composable
private fun EndRow(label: Int, stop: Stop?, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.change), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stop?.name ?: stringResource(R.string.choose_stop),
            style = MaterialTheme.typography.bodyLarge,
            color = if (stop == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WhenControls(state: PlanState, viewModel: PlanViewModel) {
    val calendar = state.schedule.calendar
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val options = listOf(
                TimeConstraint.ARRIVE_BY to R.string.arrive_by,
                TimeConstraint.DEPART_AFTER to R.string.leave_after,
            )
            options.forEachIndexed { index, (constraint, label) ->
                SegmentedButton(
                    selected = state.constraint == constraint,
                    onClick = { viewModel.setConstraint(constraint) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) { Text(stringResource(label)) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TimeButton(state.time, viewModel::setTime)
            DateButton(state.date, state.today, calendar.firstDate..calendar.lastDate, viewModel::setDate)
        }
    }
}

@Composable
private fun NotFoundNotice(result: PlanResult.NotFound, state: PlanState, viewModel: PlanViewModel) {
    val formats = LocalFormats.current
    val time = formats.time(state.time)
    val date = formats.date(state.date)
    fun dateOf(instant: Instant) = formats.date(state.schedule.time.dateOf(instant))
    val (title, text) = when (val reason = result.reason) {
        NoJourneyReason.SamePlace -> stringResource(R.string.same_place) to stringResource(R.string.same_place_text)
        NoJourneyReason.NoServiceThatDay ->
            stringResource(R.string.no_service_that_day, date) to stringResource(R.string.no_service_that_day_text)
        is NoJourneyReason.OutsideSchedule -> stringResource(R.string.outside_schedule, date) to stringResource(
            R.string.outside_schedule_text, formats.fullDate(reason.firstDate), formats.fullDate(reason.lastDate),
        )
        is NoJourneyReason.DeadlineTooEarly -> {
            val earliest = reason.earliestArrival.roundUpToMinute()
            stringResource(R.string.deadline_too_early, time) to
                stringResource(R.string.deadline_too_early_text, formats.time(earliest), dateOf(earliest))
        }
        is NoJourneyReason.LastTripLeft -> {
            val last = formats.time(reason.departure)
            when {
                state.constraint == TimeConstraint.ARRIVE_BY ->
                    stringResource(R.string.last_trip_left) to stringResource(R.string.last_trip_by_text, time, date, last)
                reason.departure >= state.requested ->
                    stringResource(R.string.last_trip_left) to stringResource(R.string.last_trip_text, last)
                else ->
                    stringResource(R.string.nothing_after, time, date) to stringResource(R.string.last_trip_text, last)
            }
        }
        NoJourneyReason.NoConnection ->
            stringResource(R.string.no_connection, date) to stringResource(R.string.no_connection_text)
    }
    val next = result.nextDate
    Notice(
        title = title,
        text = if (next == null && result.reason != NoJourneyReason.SamePlace) {
            text + " " + stringResource(R.string.no_later_date)
        } else {
            text
        },
        action = next?.let { stringResource(R.string.try_date, formats.date(it)) },
        onAction = { next?.let(viewModel::setDate) },
    )
}
