package io.github.mislam09.dentontransit.ui.stop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.core.gtfs.WheelchairAccess
import io.github.mislam09.dentontransit.ui.Navigator
import io.github.mislam09.dentontransit.ui.common.DateButton
import io.github.mislam09.dentontransit.ui.common.DepartureRow
import io.github.mislam09.dentontransit.ui.common.FootNote
import io.github.mislam09.dentontransit.ui.common.IconAction
import io.github.mislam09.dentontransit.ui.common.LoadingBox
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.Notice
import io.github.mislam09.dentontransit.ui.common.Screen
import io.github.mislam09.dentontransit.ui.common.ScreenTitle
import io.github.mislam09.dentontransit.ui.common.SectionHeader

@Composable
fun StopScreen(state: StopState?, viewModel: StopViewModel, navigator: Navigator) {
    val ready = state as? StopState.Ready
    Screen(
        title = { ScreenTitle(ready?.stop?.name.orEmpty()) },
        onBack = navigator::back,
        actions = {
            if (ready != null) {
                IconAction(
                    if (ready.isSaved) R.drawable.ic_star else R.drawable.ic_star_outline,
                    if (ready.isSaved) R.string.remove_saved_stop else R.string.save_stop,
                    viewModel::toggleSaved,
                )
            }
        },
    ) { padding ->
        when (state) {
            null -> LoadingBox(Modifier.padding(padding))
            StopState.NotInSchedule -> Notice(
                stringResource(R.string.stop_not_in_schedule), Modifier.padding(padding).padding(16.dp), warning = true,
            )
            is StopState.Ready -> StopContent(state, viewModel, navigator, padding)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StopContent(
    state: StopState.Ready,
    viewModel: StopViewModel,
    navigator: Navigator,
    padding: PaddingValues,
) {
    var routeFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val departures = state.departures.filter { routeFilter == null || it.route.id == routeFilter }
    LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            StopFacts(state)
            FlowRow(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button({ navigator.openPlan(from = state.stop.id) }) { Text(stringResource(R.string.plan_from_here)) }
                OutlinedButton({ navigator.openPlan(to = state.stop.id) }) { Text(stringResource(R.string.plan_to_here)) }
            }
            FlowRow(
                Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(stringResource(R.string.scheduled_departures), Modifier.weight(1f))
                DateButton(state.date, state.today, state.available, viewModel::setDate)
            }
            if (state.routes.size > 1) {
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (route in state.routes) {
                        FilterChip(
                            selected = routeFilter == route.id,
                            onClick = { routeFilter = if (routeFilter == route.id) null else route.id },
                            label = { Text(route.code) },
                        )
                    }
                }
            }
        }
        items(departures, key = { "${it.serviceDate}/${it.tripId}/${it.stop.id}/${it.time}" }) { departure ->
            DepartureRow(departure, showBay = departure.stop.id != state.stop.id) {
                navigator.openTrip(departure.tripId, departure.serviceDate, departure.stop.id)
            }
        }
        item {
            if (state.departures.isEmpty()) {
                NoDepartures(state, viewModel)
            } else if (departures.isEmpty()) {
                FootNote(stringResource(R.string.no_departures_on_route), Modifier.padding(horizontal = 16.dp))
            }
            FootNote(stringResource(R.string.scheduled_footnote), Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun StopFacts(state: StopState.Ready) {
    val facts = listOfNotNull(
        state.station?.let { stringResource(R.string.bay_of, it.name) },
        state.stop.description,
        state.stop.code?.let { stringResource(R.string.stop_code, it) },
        when (state.stop.wheelchair) {
            WheelchairAccess.ACCESSIBLE -> stringResource(R.string.wheelchair_yes)
            WheelchairAccess.NOT_ACCESSIBLE -> stringResource(R.string.wheelchair_no)
            WheelchairAccess.UNKNOWN -> null
        },
    )
    Text(
        facts.joinToString(" \u00b7 "),
        Modifier.padding(horizontal = 16.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NoDepartures(state: StopState.Ready, viewModel: StopViewModel) {
    val formats = LocalFormats.current
    val next = state.nextServiceDate
    Notice(
        title = if (state.date == state.today) {
            stringResource(R.string.no_more_departures_title)
        } else {
            stringResource(R.string.no_departures_on, formats.date(state.date))
        },
        modifier = Modifier.padding(16.dp),
        text = if (next == null) stringResource(R.string.no_more_departures) else null,
        action = next?.let { stringResource(R.string.show_date, formats.date(it)) },
        onAction = { next?.let(viewModel::setDate) },
    )
}
