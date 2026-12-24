package io.github.mislam09.dentontransit.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mislam09.dentontransit.AppContainer
import io.github.mislam09.dentontransit.core.planner.Place
import io.github.mislam09.dentontransit.core.planner.RideLeg
import io.github.mislam09.dentontransit.core.planner.directRides
import io.github.mislam09.dentontransit.core.planner.nextDateWithDirectRide
import io.github.mislam09.dentontransit.data.Departure
import io.github.mislam09.dentontransit.data.Schedule
import io.github.mislam09.dentontransit.data.ScheduleState
import io.github.mislam09.dentontransit.data.UpdateFailure
import io.github.mislam09.dentontransit.data.UpdateState
import io.github.mislam09.dentontransit.data.db.RecentTripEntity
import io.github.mislam09.dentontransit.data.db.RouteEntity
import io.github.mislam09.dentontransit.data.db.RouteUseEntity
import io.github.mislam09.dentontransit.data.db.SavedStopEntity
import io.github.mislam09.dentontransit.ui.common.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

data class HomeState(
    val today: LocalDate,
    val notices: List<ScheduleNotice>,
    val campus: CampusCard?,
    val savedStops: List<SavedStop>,
    val routes: List<RouteShortcut>,
    val trips: List<TripShortcut>,
)

/** Something about the stored schedule that the user should know before relying on it. */
sealed interface ScheduleNotice {
    data class Ended(val on: LocalDate) : ScheduleNotice

    data class NotStarted(val startsOn: LocalDate) : ScheduleNotice

    data class NoServiceToday(val on: LocalDate) : ScheduleNotice

    /** Another schedule, already on this phone, takes over then. */
    data class NextStarts(val on: LocalDate) : ScheduleNotice

    data class EndsSoon(val on: LocalDate) : ScheduleNotice

    data class NotChecked(val since: Instant) : ScheduleNotice

    /** DCTA has published something newer that the app had to reject. */
    data object NewerUnusable : ScheduleNotice
}

data class CampusCard(
    val from: Place,
    val to: Place,
    /** The date [rides] run: today, or else the next date with a direct ride. Null when the schedule has none left. */
    val date: LocalDate?,
    val rides: List<CampusRide>,
    val classTime: LocalTime,
    val classDate: LocalDate?,
)

data class CampusRide(val ride: RideLeg, val route: RouteEntity, val boardStop: String)

data class SavedStop(
    val saved: SavedStopEntity,
    val inSchedule: Boolean,
    val departures: List<Departure>,
    val nextServiceDate: LocalDate?,
)

data class RouteShortcut(val use: RouteUseEntity, val route: RouteEntity?)

data class TripShortcut(val trip: RecentTripEntity, val inSchedule: Boolean)

class HomeViewModel(private val container: AppContainer) : ViewModel() {
    private val repository = container.repository
    private val towardsDiscoveryPark = MutableStateFlow(true)
    private val chosenClassTime = MutableStateFlow<LocalTime?>(null)

    private val schedule: Flow<Schedule> =
        repository.schedule.filterIsInstance<ScheduleState.Ready>().map { it.schedule }

    private val now = container.clock.minutes()

    /** Stays true while the app checks again or is offline, until a check succeeds. */
    private val newerUnusable = container.updater.state.mapNotNull { update ->
        when (update) {
            is UpdateState.Done -> false
            UpdateState.Failed(UpdateFailure.INVALID_FEED) -> true
            else -> null
        }
    }.onStart { emit(false) }.distinctUntilChanged()

    private val notices = combine(repository.info, repository.nextStartsOn, schedule, now, newerUnusable) {
            info, next, schedule, now, newerUnusable ->
        info?.let { noticesFor(schedule, next, Instant.ofEpochMilli(it.checkedAt), now, newerUnusable) }.orEmpty()
    }

    private val recentTrips = container.saved.observeTrips(RECENT_TRIPS)

    private val trips = combine(schedule, recentTrips) { schedule, trips ->
        trips.map { TripShortcut(it, it.fromStopId in schedule.stops && it.toStopId in schedule.stops) }
    }

    // A plan can change the class time stored for the campus trip, so the card is rebuilt when the trips change.
    private val campus = combine(schedule, towardsDiscoveryPark, chosenClassTime, now, recentTrips) {
            schedule, towardsDiscoveryPark, chosenTime, now, _ ->
        campusCard(schedule, towardsDiscoveryPark, chosenTime, now)
    }

    private val savedStops = combine(schedule, container.saved.observeStops(), now) { schedule, stops, now ->
        stops.map { savedStop(schedule, it, now) }
    }

    private val routes = combine(schedule, container.saved.observeRoutes()) { schedule, uses ->
        uses.take(ROUTE_SHORTCUTS).map { RouteShortcut(it, schedule.routes[it.routeId]) }
    }

    private val saved = combine(savedStops, routes, trips, ::Triple)

    val state: StateFlow<HomeState?> = combine(schedule, now, notices, campus, saved) { schedule, now, notices, campus, saved ->
        val (stops, routes, trips) = saved
        HomeState(schedule.time.dateOf(now), notices, campus, stops, routes, trips)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun swapCampuses() = towardsDiscoveryPark.update { !it }

    fun setClassTime(time: LocalTime) {
        chosenClassTime.value = time
    }

    fun removeStop(stopId: String) = viewModelScope.launch { container.saved.removeStop(stopId) }

    fun removeRoute(routeId: String) = viewModelScope.launch { container.saved.removeRoute(routeId) }

    fun removeTrip(trip: RecentTripEntity) =
        viewModelScope.launch { container.saved.removeTrip(trip.fromStopId, trip.toStopId) }

    private fun noticesFor(
        schedule: Schedule,
        nextStartsOn: LocalDate?,
        checkedAt: Instant,
        now: Instant,
        newerUnusable: Boolean,
    ): List<ScheduleNotice> {
        val today = schedule.time.dateOf(now)
        val calendar = schedule.calendar
        val next = nextStartsOn?.let(ScheduleNotice::NextStarts)
        val current = when {
            today > calendar.lastDate -> ScheduleNotice.Ended(calendar.lastDate)
            today < calendar.firstDate -> ScheduleNotice.NotStarted(calendar.firstDate)
            calendar.activeOn(today).isEmpty() -> ScheduleNotice.NoServiceToday(today)
            next == null && today.plusDays(ENDS_SOON_DAYS) >= calendar.lastDate -> ScheduleNotice.EndsSoon(calendar.lastDate)
            !newerUnusable && Duration.between(checkedAt, now) > CHECK_OVERDUE -> ScheduleNotice.NotChecked(checkedAt)
            else -> null
        }
        return listOfNotNull(ScheduleNotice.NewerUnusable.takeIf { newerUnusable }, current, next)
    }

    private suspend fun campusCard(
        schedule: Schedule,
        towardsDiscoveryPark: Boolean,
        chosenTime: LocalTime?,
        now: Instant,
    ): CampusCard? {
        val campus = schedule.campus ?: return null
        val timetable = schedule.timetable()
        val main = timetable.place(campus.mainCampusStopId) ?: return null
        val discoveryPark = timetable.place(campus.discoveryParkStopId) ?: return null
        val (from, to) = if (towardsDiscoveryPark) main to discoveryPark else discoveryPark to main

        val time = schedule.time
        val today = time.dateOf(now)
        fun ridesOn(date: LocalDate) = timetable.directRides(
            from, to, maxOf(now, time.startOfCalendarDay(date)), time.startOfCalendarDay(date.plusDays(1)),
        )
        val ridesToday = ridesOn(today)
        val laterDate by lazy { timetable.nextDateWithDirectRide(from, to, today) }
        val date = if (ridesToday.isNotEmpty()) today else laterDate
        val rides = when (date) {
            null -> emptyList()
            today -> ridesToday
            else -> ridesOn(date)
        }
        val classTime = chosenTime
            ?: container.saved.recentTrip(from.id, to.id)?.arriveByMinute?.let { LocalTime.of(it / 60, it % 60) }
            ?: DEFAULT_CLASS_TIME
        val classStillAhead = today.atTime(classTime).atZone(time.zone).toInstant() > now
        return CampusCard(
            from = from,
            to = to,
            date = date,
            rides = rides.take(CAMPUS_RIDES).map {
                CampusRide(it, schedule.routes.getValue(it.trip.routeId), timetable.stop(it.board.stopId).name)
            },
            classTime = classTime,
            classDate = if (ridesToday.isNotEmpty() && classStillAhead) today else laterDate,
        )
    }

    private suspend fun savedStop(schedule: Schedule, saved: SavedStopEntity, now: Instant): SavedStop {
        if (saved.stopId !in schedule.stops) {
            return SavedStop(saved, inSchedule = false, departures = emptyList(), nextServiceDate = null)
        }
        val platforms = schedule.platformIds(saved.stopId)
        val today = schedule.time.dateOf(now)
        val endOfDay = schedule.time.startOfCalendarDay(today.plusDays(1))
        val departures = repository.departures(schedule, platforms, now, endOfDay).take(SAVED_STOP_DEPARTURES)
        val nextDate = if (departures.isEmpty()) {
            repository.nextServiceDate(schedule, platforms, today.plusDays(1))
        } else {
            null
        }
        return SavedStop(saved, inSchedule = true, departures, nextDate)
    }

    private companion object {
        const val CAMPUS_RIDES = 3
        const val SAVED_STOP_DEPARTURES = 3
        const val ROUTE_SHORTCUTS = 6
        const val RECENT_TRIPS = 4
        const val ENDS_SOON_DAYS = 7L
        val CHECK_OVERDUE: Duration = Duration.ofDays(14)
        val DEFAULT_CLASS_TIME: LocalTime = LocalTime.of(9, 30)
    }
}
