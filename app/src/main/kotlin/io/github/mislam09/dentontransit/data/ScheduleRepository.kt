package io.github.mislam09.dentontransit.data

import androidx.room.withTransaction
import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.Service
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.places.CampusPlaces
import io.github.mislam09.dentontransit.core.planner.Timetable
import io.github.mislam09.dentontransit.core.schedule.ServiceCalendar
import io.github.mislam09.dentontransit.core.schedule.ServiceTime
import io.github.mislam09.dentontransit.data.db.RouteEntity
import io.github.mislam09.dentontransit.data.db.ScheduleInfoEntity
import io.github.mislam09.dentontransit.data.db.StopTimeEntity
import io.github.mislam09.dentontransit.data.db.TransferEntity
import io.github.mislam09.dentontransit.data.db.TransitDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

sealed interface ScheduleState {
    data object Loading : ScheduleState

    data object Missing : ScheduleState

    data class Ready(val schedule: Schedule) : ScheduleState
}

/** The parts of the stored schedule that every screen needs. The planner's timetable loads on first use. */
class Schedule(
    val stops: Map<String, Stop>,
    val routes: Map<String, RouteEntity>,
    /** Routes by the stop they board at, with each station also listed under its own id. */
    val routesByStop: Map<String, List<RouteEntity>>,
    val calendar: ServiceCalendar,
    val time: ServiceTime,
    val latestStopTime: Int,
    private val loadTimetable: Deferred<Timetable>,
) {
    val campus: CampusPlaces? = CampusPlaces.find(stops.values.toList())
    private val platformsByStation = stops.values.filter { it.parentId != null }.groupBy { it.parentId!! }

    suspend fun timetable(): Timetable = loadTimetable.await()

    /** The stop itself, or all bays of a station. */
    fun platformIds(stopId: String): List<String> = platformsByStation[stopId]?.map(Stop::id) ?: listOf(stopId)

    fun station(stop: Stop): Stop? = stop.parentId?.let(stops::get)

    /** The station for a bay, otherwise the stop itself. */
    fun publicName(stop: Stop): String = station(stop)?.name ?: stop.name
}

data class Departure(
    val tripId: String,
    val route: RouteEntity,
    val destination: String,
    val headsign: String?,
    val stop: Stop,
    val serviceDate: LocalDate,
    val time: Instant,
    val approximate: Boolean,
    val byArrangement: Boolean,
)

data class TripDetails(val route: RouteEntity, val destination: String, val headsign: String?, val calls: List<Call>) {
    data class Call(
        val stop: Stop,
        val arrival: Instant,
        val departure: Instant,
        val approximate: Boolean,
        val pickup: BoardingRule,
        val dropOff: BoardingRule,
    )
}

/** One way of running a route on a date: the stops it serves and when it leaves the first of them. */
data class RouteDirection(val origin: String, val destination: String, val stops: List<Stop>, val starts: List<Start>) {
    data class Start(val tripId: String, val time: Instant, val approximate: Boolean)
}

class ScheduleRepository(private val database: TransitDatabase, private val scope: CoroutineScope) {
    private val dao = database.scheduleDao()

    val info: Flow<ScheduleInfoEntity?> = dao.observeInfo()

    /** The date from which another schedule, already on this phone, takes over. */
    val nextStartsOn: Flow<LocalDate?> = dao.observeNext().map { it?.startsOn?.let(LocalDate::ofEpochDay) }

    val schedule: StateFlow<ScheduleState> = combine(info, nextStartsOn, ::Pair)
        .distinctUntilChangedBy { (info, nextStartsOn) -> info?.importedAt to nextStartsOn }
        .map { (info, _) -> if (info == null) ScheduleState.Missing else load() }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, ScheduleState.Loading)

    /** Departures from [stopIds] in [from]..<[until], including trips of the previous service day after midnight. */
    suspend fun departures(
        schedule: Schedule,
        stopIds: Collection<String>,
        from: Instant,
        until: Instant,
    ): List<Departure> = schedule.time.windows(from, until, schedule.latestStopTime)
        .flatMap { window ->
            val services = schedule.calendar.activeOn(window.serviceDate)
            if (services.isEmpty()) return@flatMap emptyList()
            dao.departures(stopIds, services, window.fromSecond, window.untilSecond).mapNotNull { row ->
                Departure(
                    tripId = row.tripId,
                    // An import can finish between reading the schedule and this query; the screen then reloads.
                    route = schedule.routes[row.routeId] ?: return@mapNotNull null,
                    destination = row.destination,
                    headsign = row.headsign,
                    stop = schedule.stops[row.stopId] ?: return@mapNotNull null,
                    serviceDate = window.serviceDate,
                    time = schedule.time.instant(window.serviceDate, row.departure),
                    approximate = row.approximate,
                    byArrangement = row.pickup == BoardingRule.BY_ARRANGEMENT,
                )
            }
        }
        .sortedBy(Departure::time)

    suspend fun nextServiceDate(schedule: Schedule, stopIds: Collection<String>, from: LocalDate): LocalDate? =
        schedule.calendar.nextServiceDate(dao.servicesAt(stopIds), from)

    suspend fun trip(schedule: Schedule, tripId: String, serviceDate: LocalDate): TripDetails? {
        val trip = dao.trip(tripId) ?: return null
        val route = schedule.routes[trip.routeId] ?: return null
        val calls = dao.stopTimesOf(trip.number).mapNotNull { row ->
            TripDetails.Call(
                stop = schedule.stops[row.stopId] ?: return@mapNotNull null,
                arrival = schedule.time.instant(serviceDate, row.arrival),
                departure = schedule.time.instant(serviceDate, row.departure),
                approximate = row.approximate,
                pickup = row.pickup,
                dropOff = row.dropOff,
            )
        }
        return TripDetails(route, trip.destination, trip.headsign, calls)
    }

    /** The stop patterns a route runs on [date], busiest first. Most routes have one in each direction. */
    suspend fun directions(schedule: Schedule, routeId: String, date: LocalDate): List<RouteDirection> {
        val services = schedule.calendar.activeOn(date)
        val times = dao.stopTimesOnRoute(routeId).groupBy(StopTimeEntity::tripNumber)
        return dao.tripsOnRoute(routeId)
            .filter { it.serviceId in services && it.number in times }
            .groupBy { trip -> times.getValue(trip.number).map(StopTimeEntity::stopId) }
            .map { (stopIds, trips) ->
                val stops = stopIds.mapNotNull(schedule.stops::get)
                RouteDirection(
                    origin = schedule.publicName(stops.first()),
                    destination = trips.first().destination,
                    stops = stops,
                    starts = trips.map { trip ->
                        val first = times.getValue(trip.number).first()
                        RouteDirection.Start(trip.id, schedule.time.instant(date, first.departure), first.approximate)
                    }.sortedBy(RouteDirection.Start::time),
                )
            }
            .sortedByDescending { it.starts.size }
    }

    suspend fun nextServiceDateOfRoute(schedule: Schedule, routeId: String, from: LocalDate): LocalDate? =
        schedule.calendar.nextServiceDate(dao.tripsOnRoute(routeId).map { it.serviceId }.distinct(), from)

    private suspend fun load(): ScheduleState = database.withTransaction {
        val info = dao.info() ?: return@withTransaction ScheduleState.Missing
        // From the day the next schedule starts, this one no longer says what runs.
        val lastDate = listOfNotNull(info.lastDate, dao.next()?.let { it.startsOn - 1 }).min()
        val exceptions = dao.serviceExceptions().groupBy { it.serviceId }
        val calendar = ServiceCalendar(
            dao.services().map { it.toService(exceptions[it.id].orEmpty()) },
            LocalDate.ofEpochDay(info.firstDate),
            LocalDate.ofEpochDay(lastDate),
        )
        val stops = dao.stops().map { it.toStop() }.associateBy(Stop::id)
        val routes = dao.routes().associateBy(RouteEntity::id)
        val time = ServiceTime(ZoneId.of(info.zoneId))
        ScheduleState.Ready(
            Schedule(
                stops = stops,
                routes = routes,
                routesByStop = dao.stopRoutes()
                    .flatMap { (stopId, routeId) -> listOfNotNull(stopId, stops[stopId]?.parentId).map { it to routeId } }
                    .distinct()
                    .groupBy({ it.first }, { routes.getValue(it.second) })
                    .mapValues { (_, routes) -> routes.sortedBy(RouteEntity::code) },
                calendar = calendar,
                time = time,
                latestStopTime = info.latestStopTime,
                loadTimetable = scope.async(Dispatchers.Default, CoroutineStart.LAZY) {
                    loadTimetable(info.importedAt, stops.values.toList(), calendar, time)
                },
            ),
        )
    }

    /** Has no trips if another import has replaced the one of [importedAt] since. The screen then reloads. */
    private suspend fun loadTimetable(
        importedAt: Long,
        stops: List<Stop>,
        calendar: ServiceCalendar,
        time: ServiceTime,
    ): Timetable =
        database.withTransaction {
            if (dao.info()?.importedAt != importedAt) {
                return@withTransaction Timetable(stops, emptyList(), emptyList(), calendar, time)
            }
            val stopTimes = dao.stopTimes().groupBy(StopTimeEntity::tripNumber)
            Timetable(
                stops = stops,
                trips = dao.trips().map { it.toTrip(stopTimes.getValue(it.number)) },
                transferRules = dao.transfers().map(TransferEntity::toRule),
                calendar = calendar,
                time = time,
            )
        }
}
