package io.github.mislam09.dentontransit.data

import io.github.mislam09.dentontransit.central
import io.github.mislam09.dentontransit.closeAfter
import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.FeedInfo
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.Route
import io.github.mislam09.dentontransit.core.gtfs.Service
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.gtfs.StopTime
import io.github.mislam09.dentontransit.core.gtfs.TransferKind
import io.github.mislam09.dentontransit.core.gtfs.TransferRule
import io.github.mislam09.dentontransit.core.gtfs.Trip
import io.github.mislam09.dentontransit.core.gtfs.WheelchairAccess
import io.github.mislam09.dentontransit.core.planner.ArriveByPlanner
import io.github.mislam09.dentontransit.core.planner.Journey
import io.github.mislam09.dentontransit.core.planner.Timetable
import io.github.mislam09.dentontransit.core.planner.directRides
import io.github.mislam09.dentontransit.core.planner.nextDateWithDirectRide
import io.github.mislam09.dentontransit.CENTRAL
import io.github.mislam09.dentontransit.data.db.NextScheduleEntity
import io.github.mislam09.dentontransit.data.db.RecentTripEntity
import io.github.mislam09.dentontransit.data.db.SavedStopEntity
import io.github.mislam09.dentontransit.inMemoryDatabase
import io.github.mislam09.dentontransit.ready
import io.github.mislam09.dentontransit.snapshotFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleStorageTest {
    private val database = inMemoryDatabase()
    private val dao = database.scheduleDao()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val repository = ScheduleRepository(database, scope)

    @After
    fun close() = database.closeAfter(scope)

    private suspend fun import(feed: GtfsFeed, at: Instant = central("2026-12-23T12:00")) =
        dao.replaceSchedule(feed.toRows(FeedValidators("\"1\"", null), at))

    private fun times(departures: List<Departure>) = departures.map { it.time.atZone(CENTRAL).toLocalTime().toString() }

    @Test
    fun publishedScheduleIsStoredWhole() = runBlocking {
        import(snapshotFeed)
        val schedule = repository.ready()
        assertEquals(156, schedule.stops.size)
        assertEquals(13, schedule.routes.size)
        assertEquals(1845, dao.trips().size)
        assertEquals(20_935, dao.stopTimes().size)
        assertEquals(LocalDate.of(2027, 3, 7), schedule.calendar.lastDate)
    }

    @Test
    fun departuresFollowTheServiceCalendar() = runBlocking {
        import(snapshotFeed)
        val schedule = repository.ready()
        val union4 = "2394644"
        suspend fun morning(date: String) =
            times(repository.departures(schedule, listOf(union4), central("${date}T07:00"), central("${date}T09:00")))
        assertEquals(listOf("07:27", "08:17"), morning("2026-12-23"))
        assertEquals(emptyList(), morning("2026-12-25"))
        assertEquals(
            listOf("07:13", "07:29", "07:44", "08:00", "08:15", "08:31", "08:46", "08:59"), morning("2027-01-13"),
        )
        assertEquals(
            LocalDate.of(2026, 12, 26), repository.nextServiceDate(schedule, listOf(union4), LocalDate.of(2026, 12, 25)),
        )
    }

    @Test
    fun theScheduleCountsOnlyUntilTheNextOneStarts() = runBlocking {
        import(snapshotFeed)
        assertEquals(LocalDate.of(2027, 3, 7), repository.ready().calendar.lastDate)
        val startsOn = LocalDate.of(2027, 1, 11)
        dao.setNext(NextScheduleEntity(startsOn.toEpochDay(), etag = null, lastModified = null))
        withTimeout(30_000) { repository.schedule.first { it is ScheduleState.Ready && it.schedule.calendar.lastDate < startsOn } }
        assertEquals(LocalDate.of(2027, 1, 10), repository.ready().calendar.lastDate)
    }

    @Test
    fun plansFromStorageMatchPlansFromTheFeed() = runBlocking {
        import(snapshotFeed)
        val stored = repository.ready().timetable()
        val direct = Timetable(snapshotFeed)
        fun plan(timetable: Timetable, from: String, to: String): List<Journey> = ArriveByPlanner(timetable).plan(
            timetable.place(from)!!, timetable.place(to)!!, central("2027-01-13T17:00"), central("2027-01-13T14:00"),
        )
        for ((from, to) in listOf("4216846" to "839387", "3461986" to "839387", "839276" to "4216846")) {
            val expected = plan(direct, from, to)
            assertTrue(expected.isNotEmpty(), "$from to $to")
            assertEquals(expected, plan(stored, from, to), "$from to $to")
        }
    }

    @Test
    fun aTimetableFirstNeededAfterAnotherImportHasNoTripsAndTheNextScheduleHasItsOwn() = runBlocking {
        import(smallFeed())
        val replaced = repository.ready()
        import(snapshotFeed, at = central("2026-12-23T13:00"))
        val timetable = replaced.timetable()
        val (from, to) = timetable.place("a")!! to timetable.place("c")!!
        assertEquals(emptyList(), timetable.directRides(from, to, central("2027-02-05T00:00"), central("2027-02-07T00:00")))
        assertNull(timetable.nextDateWithDirectRide(from, to, LocalDate.of(2027, 2, 1)))

        val current = withTimeout(30_000) {
            repository.schedule.first { it is ScheduleState.Ready && it.schedule.stops.size == 156 }
        } as ScheduleState.Ready
        val stored = current.schedule.timetable()
        val rides = stored.directRides(
            stored.place("4216846")!!, stored.place("839387")!!, central("2027-01-13T00:00"), central("2027-01-14T00:00"),
        )
        assertEquals(60, rides.size)
    }

    @Test
    fun afterMidnightTheEveningBeforeIsStillListed() = runBlocking {
        import(smallFeed())
        val schedule = repository.ready()
        val departures = repository.departures(schedule, listOf("b"), central("2027-02-06T00:05"), central("2027-02-06T03:00"))
        assertEquals(listOf("00:10"), times(departures))
        assertEquals(LocalDate.of(2027, 2, 5), departures.single().serviceDate)
        assertEquals(
            emptyList(), repository.departures(schedule, listOf("b"), central("2027-02-05T00:05"), central("2027-02-05T03:00")),
        )
    }

    @Test
    fun placesWhereNobodyCanBoardAreNotDepartures() = runBlocking {
        import(smallFeed())
        val schedule = repository.ready()
        val evening = central("2027-02-05T23:00") to central("2027-02-06T03:00")
        assertEquals(emptyList(), repository.departures(schedule, listOf("c"), evening.first, evening.second), "last stop")
        assertEquals(emptyList(), repository.departures(schedule, listOf("d"), evening.first, evening.second), "drop-off only")
        assertNull(repository.nextServiceDate(schedule, listOf("c"), LocalDate.of(2027, 2, 1)))
    }

    @Test
    fun servicesAndTransfersSurviveStorage() = runBlocking {
        val feed = smallFeed()
        import(feed)
        val exceptions = dao.serviceExceptions().groupBy { it.serviceId }
        assertEquals(feed.services, dao.services().map { it.toService(exceptions[it.id].orEmpty()) })
        assertEquals(feed.transfers, dao.transfers().map { it.toRule() })
        assertEquals(feed.stops, dao.stops().map { it.toStop() })
    }

    @Test
    fun aFailedImportLeavesTheOldSchedule() = runBlocking {
        import(snapshotFeed, at = central("2026-12-20T12:00"))
        val broken = smallFeed().let { it.copy(trips = it.trips + it.trips) } // repeats a trip id
        assertFails { import(broken) }
        assertEquals(central("2026-12-20T12:00").toEpochMilli(), dao.info()?.importedAt)
        assertEquals(156, dao.stops().size)
        assertEquals(20_935, dao.stopTimes().size)
    }

    @Test
    fun savedStopsOutliveTheStopsTheyNamed() = runBlocking {
        import(snapshotFeed)
        val saved = SavedStopEntity("839387", "Discovery Park", savedAt = 1)
        database.savedDao().saveStop(saved)
        import(smallFeed())
        assertEquals(listOf(saved), database.savedDao().observeStops().first())
    }

    @Test
    fun whatWasSavedFollowsANewIdWithTheSameName() = runBlocking {
        val saved = database.savedDao()
        import(smallFeed())
        saved.saveStop(SavedStopEntity("a", "Stop a", savedAt = 1))
        saved.saveStop(SavedStopEntity("b", "Stop b", savedAt = 2))
        saved.countRouteOpen("r", "R", at = 1)
        saved.recordTrip(RecentTripEntity("a", "d", "Stop a", "Stop d", arriveByMinute = 570, lastUsedAt = 2))
        saved.recordTrip(RecentTripEntity("b", "a", "Stop b", "Stop a", arriveByMinute = null, lastUsedAt = 1))
        fun renumber(id: String) = "new-$id"
        val feed = smallFeed()
        import(
            feed.copy(
                // Two stops now share the name "Stop b", so there is no telling which one was saved.
                stops = feed.stops.map { it.copy(id = renumber(it.id), name = if (it.id == "c") "Stop b" else it.name) },
                routes = feed.routes.map { it.copy(id = renumber(it.id)) },
                trips = feed.trips.map { trip ->
                    trip.copy(
                        routeId = renumber(trip.routeId),
                        stopTimes = trip.stopTimes.map { it.copy(stopId = renumber(it.stopId)) },
                    )
                },
                transfers = emptyList(),
            ),
        )
        assertEquals(listOf("new-a", "b"), saved.observeStops().first().map { it.stopId })
        assertEquals(listOf("new-r"), saved.observeRoutes().first().map { it.routeId })
        assertEquals(570, saved.recentTrip("new-a", "new-d")?.arriveByMinute)
        assertEquals(listOf("new-d", "new-a"), saved.observeTrips(5).first().map { it.toStopId })
        assertEquals("b", saved.observeTrips(5).first().last().fromStopId)
    }

    @Test
    fun departureQueriesUseIndexes() {
        val query = """
            EXPLAIN QUERY PLAN SELECT stop_times.departure
            FROM stop_times JOIN trips ON trips.number = stop_times.tripNumber
            WHERE stop_times.stopId IN ('a', 'b') AND stop_times.departure >= 1 AND stop_times.departure < 9
                AND stop_times.canBoard AND trips.serviceId IN ('x')
        """
        val steps = database.openHelper.readableDatabase.query(query).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("detail"))) }
        }
        assertTrue(steps.any { "index_stop_times_stopId_departure" in it }, steps.toString())
        assertTrue(steps.none { it.startsWith("SCAN") }, steps.toString())
    }

    /** One late-evening trip that crosses midnight, on Friday 5 February 2027 only. */
    private fun smallFeed(): GtfsFeed {
        fun stop(id: String) = Stop(id, "Stop $id", null, null, 33.2, -97.1, false, null, WheelchairAccess.UNKNOWN)
        fun call(stop: String, time: Int, pickup: BoardingRule = BoardingRule.REGULAR) =
            StopTime(stop, time, time, approximate = false, pickup, BoardingRule.REGULAR)
        val friday = LocalDate.of(2027, 2, 5)
        return GtfsFeed(
            info = FeedInfo("Test", null, null, CENTRAL, null, LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28)),
            stops = listOf("a", "b", "c", "d").map(::stop),
            routes = listOf(Route("r", "R", null, color = null)),
            services = listOf(
                Service("friday", emptySet(), null, null, setOf(friday), emptySet()),
                Service(
                    "monday", setOf(DayOfWeek.MONDAY), LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28), emptySet(),
                    setOf(LocalDate.of(2027, 2, 15)),
                ),
            ),
            trips = listOf(
                Trip(
                    "night", "r", "friday", 0, null,
                    listOf(call("a", 85_800), call("d", 86_100, BoardingRule.NONE), call("b", 87_000), call("c", 88_200)),
                ),
            ),
            transfers = listOf(TransferRule("a", "b", TransferKind.MINIMUM_TIME, 90)),
        )
    }
}
