package io.github.mislam09.dentontransit.ui.route

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.data.RouteDirection
import io.github.mislam09.dentontransit.ui.Navigator
import io.github.mislam09.dentontransit.ui.common.DateButton
import io.github.mislam09.dentontransit.ui.common.FootNote
import io.github.mislam09.dentontransit.ui.common.IconAction
import io.github.mislam09.dentontransit.ui.common.ListDivider
import io.github.mislam09.dentontransit.ui.common.ListRow
import io.github.mislam09.dentontransit.ui.common.LoadingBox
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.MinimumTapHeight
import io.github.mislam09.dentontransit.ui.common.Notice
import io.github.mislam09.dentontransit.ui.common.RouteBadge
import io.github.mislam09.dentontransit.ui.common.Screen
import io.github.mislam09.dentontransit.ui.common.ScreenTitle
import io.github.mislam09.dentontransit.ui.common.SectionHeader
import io.github.mislam09.dentontransit.ui.common.TimeStyle
import io.github.mislam09.dentontransit.ui.common.routeTitle

@Composable
fun RouteScreen(state: RouteState?, viewModel: RouteViewModel, navigator: Navigator) {
    val ready = state as? RouteState.Ready
    Screen(
        title = {
            if (ready != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RouteBadge(ready.route)
                    ScreenTitle(ready.route.lineName ?: ready.route.code)
                }
            }
        },
        onBack = navigator::back,
        actions = {
            if (ready != null) {
                IconAction(
                    if (ready.isPinned) R.drawable.ic_star else R.drawable.ic_star_outline,
                    if (ready.isPinned) R.string.unpin_route else R.string.pin_route,
                    viewModel::togglePinned,
                )
            }
        },
    ) { padding ->
        when (state) {
            null -> LoadingBox(Modifier.padding(padding))
            RouteState.NotInSchedule -> Notice(
                stringResource(R.string.route_not_in_schedule), Modifier.padding(padding).padding(16.dp), warning = true,
            )
            is RouteState.Ready -> RouteContent(state, viewModel, navigator, padding)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteContent(
    state: RouteState.Ready,
    viewModel: RouteViewModel,
    navigator: Navigator,
    padding: PaddingValues,
) {
    val formats = LocalFormats.current
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val direction = state.directions.getOrNull(chosen.coerceAtMost(state.directions.lastIndex))
    LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(routeTitle(state.route), style = MaterialTheme.typography.bodyLarge)
                DateButton(state.date, state.today, state.available, viewModel::setDate)
                if (direction == null) {
                    val next = state.nextServiceDate
                    Notice(
                        title = stringResource(R.string.route_not_running, formats.date(state.date)),
                        text = if (next == null) stringResource(R.string.route_no_later_service) else null,
                        action = next?.let { stringResource(R.string.show_date, formats.date(it)) },
                        onAction = { next?.let(viewModel::setDate) },
                    )
                } else {
                    FlowRow(
                        Modifier.selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.directions.forEachIndexed { index, item ->
                            FilterChip(
                                selected = item === direction,
                                onClick = { chosen = index },
                                label = { Text(stringResource(R.string.trip_from_to, item.origin, item.destination)) },
                            )
                        }
                    }
                }
            }
        }
        if (direction != null) {
            item { Starts(direction, state, navigator) }
            item { SectionHeader(stringResource(R.string.stops), Modifier.padding(horizontal = 16.dp)) }
            itemsIndexed(direction.stops) { index, stop ->
                if (index > 0) ListDivider()
                ListRow(title = stop.name, onClick = { navigator.openStop(stop.id) })
            }
            item { FootNote(stringResource(R.string.scheduled_footnote), Modifier.padding(horizontal = 16.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Starts(direction: RouteDirection, state: RouteState.Ready, navigator: Navigator) {
    val formats = LocalFormats.current
    Column(Modifier.padding(horizontal = 16.dp)) {
        SectionHeader(stringResource(R.string.scheduled_from, direction.stops.first().name))
        val style = TimeStyle.copy(fontSize = MaterialTheme.typography.bodyLarge.fontSize)
        // Room for "12:59 PM". It is a multiple of the font size because Android scales large sp values by less.
        val width = with(LocalDensity.current) { style.fontSize.toDp() } * 4.75f
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (start in direction.starts) {
                val passed = start.time < state.now
                Text(
                    formats.time(start.time),
                    Modifier
                        .clickable(onClickLabel = stringResource(R.string.show_trip)) {
                            navigator.openTrip(start.tripId, state.date, direction.stops.first().id)
                        }
                        .sizeIn(minWidth = width, minHeight = MinimumTapHeight)
                        .wrapContentHeight(),
                    style = style,
                    fontWeight = if (passed) FontWeight.Normal else FontWeight.SemiBold,
                    color = if (passed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
