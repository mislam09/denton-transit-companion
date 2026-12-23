package io.github.mislam09.dentontransit.ui.trip

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.TripDetails
import io.github.mislam09.dentontransit.ui.Navigator
import io.github.mislam09.dentontransit.ui.common.FootNote
import io.github.mislam09.dentontransit.ui.common.ListDivider
import io.github.mislam09.dentontransit.ui.common.LoadingBox
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.MinimumTapHeight
import io.github.mislam09.dentontransit.ui.common.Notice
import io.github.mislam09.dentontransit.ui.common.RouteBadge
import io.github.mislam09.dentontransit.ui.common.ScheduledTime
import io.github.mislam09.dentontransit.ui.common.Screen
import io.github.mislam09.dentontransit.ui.common.ScreenTitle
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

/** [details] is null when an update has replaced the schedule the trip came from. */
data class TripState(val details: TripDetails?)

class TripViewModel(container: AppContainer, tripId: String, serviceDate: LocalDate) : ViewModel() {
    val state: StateFlow<TripState?> = container.repository.schedule
        .filterIsInstance<ScheduleState.Ready>()
        .map { TripState(container.repository.trip(it.schedule, tripId, serviceDate)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun TripScreen(state: TripState?, boardStopId: String?, navigator: Navigator) {
    val details = state?.details
    Screen(
        title = {
            if (details != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RouteBadge(details.route)
                    ScreenTitle(stringResource(R.string.towards, details.destination))
                }
            }
        },
        onBack = navigator::back,
    ) { padding ->
        when {
            state == null -> LoadingBox(Modifier.padding(padding))
            details == null -> Notice(
                stringResource(R.string.trip_not_in_schedule),
                Modifier.padding(padding).padding(16.dp),
                text = stringResource(R.string.trip_not_in_schedule_text),
                warning = true,
            )
            else -> Calls(details, boardStopId, navigator, padding)
        }
    }
}

@Composable
private fun Calls(
    details: TripDetails,
    boardStopId: String?,
    navigator: Navigator,
    padding: PaddingValues,
) {
    val list = rememberLazyListState()
    LaunchedEffect(details) {
        val board = details.calls.indexOfFirst { it.stop.id == boardStopId }
        if (board > LINES_ABOVE) list.scrollToItem(board - LINES_ABOVE)
    }
    LazyColumn(Modifier.padding(padding), list, contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            val sign = details.headsign?.let { stringResource(R.string.sign, it) }
            val date = stringResource(R.string.scheduled_on, LocalFormats.current.date(details.calls.first().departure))
            Text(
                listOfNotNull(date, sign).joinToString(" \u00b7 "),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        itemsIndexed(details.calls) { index, call ->
            if (index > 0) ListDivider()
            CallRow(call, isLast = index == details.calls.lastIndex, isBoarding = call.stop.id == boardStopId) {
                navigator.openStop(call.stop.id)
            }
        }
        item { FootNote(stringResource(R.string.scheduled_footnote), Modifier.padding(horizontal = 16.dp)) }
    }
}

@Composable
private fun CallRow(call: TripDetails.Call, isLast: Boolean, isBoarding: Boolean, onClick: () -> Unit) {
    val notes = listOfNotNull(
        stringResource(R.string.your_stop).takeIf { isBoarding },
        when {
            isLast || call.pickup == BoardingRule.NONE -> stringResource(R.string.drop_off_only)
            call.dropOff == BoardingRule.NONE -> stringResource(R.string.pickup_only)
            call.pickup == BoardingRule.BY_ARRANGEMENT || call.dropOff == BoardingRule.BY_ARRANGEMENT ->
                stringResource(R.string.pickup_by_arrangement)
            else -> null
        },
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isBoarding) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .heightIn(min = MinimumTapHeight)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScheduledTime(if (isLast) call.arrival else call.departure, call.approximate)
        Column(Modifier.weight(1f)) {
            Text(
                call.stop.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isBoarding) FontWeight.SemiBold else null,
            )
            if (notes.isNotEmpty()) Text(notes.joinToString(" \u00b7 "), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val LINES_ABOVE = 2
