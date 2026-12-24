package io.github.mislam09.dentontransit.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mislam09.dentontransit.R
import io.github.mislam09.dentontransit.core.planner.Place
import io.github.mislam09.dentontransit.ui.Navigator
import io.github.mislam09.dentontransit.ui.common.DepartureRow
import io.github.mislam09.dentontransit.ui.common.FootNote
import io.github.mislam09.dentontransit.ui.common.IconAction
import io.github.mislam09.dentontransit.ui.common.ListDivider
import io.github.mislam09.dentontransit.ui.common.ListRow
import io.github.mislam09.dentontransit.ui.common.LoadingBox
import io.github.mislam09.dentontransit.ui.common.LocalFormats
import io.github.mislam09.dentontransit.ui.common.Notice
import io.github.mislam09.dentontransit.ui.common.Panel
import io.github.mislam09.dentontransit.ui.common.RouteBadge
import io.github.mislam09.dentontransit.ui.common.Screen
import io.github.mislam09.dentontransit.ui.common.ScreenTitle
import io.github.mislam09.dentontransit.ui.common.SectionHeader
import io.github.mislam09.dentontransit.ui.common.TimeButton
import io.github.mislam09.dentontransit.ui.common.TimedRow
import io.github.mislam09.dentontransit.ui.common.routeTitle
import java.time.LocalDate
import java.time.LocalTime

@Composable
fun HomeScreen(state: HomeState?, viewModel: HomeViewModel, navigator: Navigator) {
    Screen(
        title = { ScreenTitle(stringResource(R.string.app_name)) },
        onBack = null,
        actions = { IconAction(R.drawable.ic_info, R.string.schedule_and_about, navigator::openSchedule) },
    ) { padding ->
        if (state == null) return@Screen LoadingBox(Modifier.padding(padding))
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(horizontal = 16.dp)) {
            items(state.notices) { ScheduleNoticeCard(it, navigator::openSchedule) }
            item {
                if (state.campus != null) {
                    CampusCard(state.campus, state.today, viewModel, navigator)
                } else {
                    Notice(stringResource(R.string.campus_missing), text = stringResource(R.string.campus_missing_text))
                }
            }
            item { SectionHeader(stringResource(R.string.saved_stops)) }
            if (state.savedStops.isEmpty()) {
                item { Hint(stringResource(R.string.saved_stops_empty)) }
            }
            items(state.savedStops, key = { it.saved.stopId }) { stop ->
                SavedStopPanel(stop, viewModel, navigator)
            }
            item { SectionHeader(stringResource(R.string.your_routes)) }
            if (state.routes.isEmpty()) {
                item { Hint(stringResource(R.string.your_routes_empty)) }
            } else {
                item { RoutesPanel(state.routes, viewModel, navigator) }
            }
            if (state.trips.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.recent_trips)) }
                item { TripsPanel(state.trips, viewModel, navigator) }
            }
            item { FootNote(stringResource(R.string.scheduled_footnote)) }
        }
    }
}

@Composable
private fun ScheduleNoticeCard(notice: ScheduleNotice, onOpen: () -> Unit) {
    val formats = LocalFormats.current
    val (title, text) = when (notice) {
        is ScheduleNotice.Ended ->
            stringResource(R.string.notice_ended, formats.fullDate(notice.on)) to R.string.notice_ended_text
        is ScheduleNotice.NotStarted ->
            stringResource(R.string.notice_not_started, formats.fullDate(notice.startsOn)) to
                R.string.notice_not_started_text
        is ScheduleNotice.NoServiceToday ->
            stringResource(R.string.no_service_that_day, formats.date(notice.on)) to R.string.no_service_that_day_text
        is ScheduleNotice.NextStarts ->
            stringResource(R.string.notice_next_starts, formats.fullDate(notice.on)) to R.string.notice_next_starts_text
        is ScheduleNotice.EndsSoon ->
            stringResource(R.string.notice_ends_soon, formats.fullDate(notice.on)) to R.string.notice_ends_soon_text
        is ScheduleNotice.NotChecked ->
            stringResource(R.string.notice_not_checked, formats.dateAndTime(notice.since)) to
                R.string.notice_not_checked_text
        ScheduleNotice.NewerUnusable ->
            stringResource(R.string.notice_newer_unusable) to R.string.notice_newer_unusable_text
    }
    val aNewScheduleMayHelp = notice !is ScheduleNotice.NoServiceToday && notice !is ScheduleNotice.NextStarts
    Notice(
        title,
        Modifier.padding(bottom = 12.dp),
        text = stringResource(text),
        warning = aNewScheduleMayHelp,
        action = if (aNewScheduleMayHelp) stringResource(R.string.check_for_update) else null,
        onAction = onOpen,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CampusCard(card: CampusCard, today: LocalDate, viewModel: HomeViewModel, navigator: Navigator) {
    val formats = LocalFormats.current
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(Modifier.padding(vertical = 16.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
                    Text(stringResource(R.string.from_place, campusName(card.from)))
                    Text(
                        stringResource(R.string.to_place, campusName(card.to)),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                IconAction(R.drawable.ic_swap, R.string.swap_direction, viewModel::swapCampuses)
            }
            Text(
                when (card.date) {
                    null -> stringResource(R.string.campus_no_more_service)
                    today -> stringResource(R.string.campus_next_departures)
                    else -> stringResource(R.string.campus_next_service, formats.date(card.date))
                },
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (card.date == today) null else FontWeight.SemiBold,
            )
            for (ride in card.rides) {
                CampusRideRow(ride) { navigator.openTrip(ride.ride.trip.id, ride.ride.serviceDate, ride.ride.board.stopId) }
            }
            if (card.classDate != null) {
                FlowRow(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.class_at), style = MaterialTheme.typography.bodyLarge)
                    TimeButton(card.classTime, viewModel::setClassTime)
                    Button({ navigator.openPlan(card.from.id, card.to.id, card.classDate, card.classTime) }) {
                        Text(
                            if (card.classDate == today) {
                                stringResource(R.string.plan_today)
                            } else {
                                stringResource(R.string.plan_for_date, formats.date(card.classDate))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun campusName(place: Place): String =
    if (place.stopIds.size > 1) stringResource(R.string.main_campus, place.name) else place.name

@Composable
private fun CampusRideRow(item: CampusRide, onClick: () -> Unit) {
    TimedRow(item.ride.departure, item.ride.board.approximate, item.route, onClick) {
        Text(
            stringResource(R.string.campus_ride_detail, item.boardStop, LocalFormats.current.time(item.ride.arrival)),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun SavedStopPanel(stop: SavedStop, viewModel: HomeViewModel, navigator: Navigator) {
    Panel(Modifier.padding(bottom = 10.dp)) {
        if (!stop.inSchedule) {
            ListRow(
                title = stop.saved.name,
                detail = stringResource(R.string.stop_not_in_schedule),
                onClick = null,
                trailing = {
                    IconAction(R.drawable.ic_close, R.string.remove_saved_stop) { viewModel.removeStop(stop.saved.stopId) }
                },
            )
            return@Panel
        }
        ListRow(
            title = stop.saved.name,
            detail = if (stop.departures.isEmpty()) noServiceText(stop.nextServiceDate) else null,
            onClick = { navigator.openStop(stop.saved.stopId) },
        )
        for (departure in stop.departures) {
            ListDivider()
            DepartureRow(departure, showBay = departure.stop.id != stop.saved.stopId) {
                navigator.openTrip(departure.tripId, departure.serviceDate, departure.stop.id)
            }
        }
    }
}

@Composable
private fun noServiceText(next: LocalDate?): String =
    if (next == null) {
        stringResource(R.string.no_more_departures)
    } else {
        stringResource(R.string.no_more_departures_today, LocalFormats.current.date(next))
    }

@Composable
private fun RoutesPanel(routes: List<RouteShortcut>, viewModel: HomeViewModel, navigator: Navigator) {
    Panel {
        routes.forEachIndexed { index, shortcut ->
            if (index > 0) ListDivider()
            val route = shortcut.route
            if (route == null) {
                ListRow(
                    title = shortcut.use.name,
                    detail = stringResource(R.string.route_not_in_schedule),
                    onClick = null,
                    trailing = {
                        IconAction(R.drawable.ic_close, R.string.remove_route) {
                            viewModel.removeRoute(shortcut.use.routeId)
                        }
                    },
                )
            } else {
                ListRow(
                    title = routeTitle(route),
                    detail = if (shortcut.use.pinned) stringResource(R.string.pinned) else null,
                    leading = { RouteBadge(route) },
                    onClick = { navigator.openRoute(route.id) },
                )
            }
        }
    }
}

@Composable
private fun TripsPanel(trips: List<TripShortcut>, viewModel: HomeViewModel, navigator: Navigator) {
    Panel {
        trips.forEachIndexed { index, (trip, inSchedule) ->
            if (index > 0) ListDivider()
            val time = trip.arriveByMinute?.let { LocalTime.of(it / 60, it % 60) }
            ListRow(
                title = stringResource(R.string.trip_from_to, trip.fromName, trip.toName),
                detail = if (inSchedule) {
                    time?.let { stringResource(R.string.arrive_by_time, LocalFormats.current.time(it)) }
                } else {
                    stringResource(R.string.trip_stop_not_in_schedule)
                },
                onClick = if (inSchedule) {
                    { navigator.openPlan(trip.fromStopId, trip.toStopId, date = null, arriveBy = time) }
                } else {
                    null
                },
                trailing = {
                    IconAction(R.drawable.ic_close, R.string.remove_trip) { viewModel.removeTrip(trip) }
                },
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
