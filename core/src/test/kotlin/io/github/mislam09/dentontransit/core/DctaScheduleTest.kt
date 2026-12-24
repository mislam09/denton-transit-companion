package io.github.mislam09.dentontransit.core

import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.gtfs.StopTime
import io.github.mislam09.dentontransit.core.gtfs.WheelchairAccess
import io.github.mislam09.dentontransit.core.places.CampusPlaces
import io.github.mislam09.dentontransit.core.planner.ArriveByPlanner
import io.github.mislam09.dentontransit.core.planner.Journey
import io.github.mislam09.dentontransit.core.planner.JourneyOracle
import io.github.mislam09.dentontransit.core.planner.PlanRequest
import io.github.mislam09.dentontransit.core.planner.PlanResult
import io.github.mislam09.dentontransit.core.planner.TimeConstraint
import io.github.mislam09.dentontransit.core.planner.NoJourneyReason
import io.github.mislam09.dentontransit.core.planner.Timetable
import io.github.mislam09.dentontransit.core.planner.TripPlanner
import io.github.mislam09.dentontransit.core.planner.WalkingModel
import io.github.mislam09.dentontransit.core.planner.assertPossible
import io.github.mislam09.dentontransit.core.planner.directRides
import io.github.mislam09.dentontransit.core.planner.nextDateWithDirectRide
import io.github.mislam09.dentontransit.core.planner.score
import io.github.mislam09.dentontransit.core.schedule.RouteName
import io.github.mislam09.dentontransit.core.schedule.RouteNames
import io.github.mislam09.dentontransit.core.schedule.ServiceCalendar
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Expected values were read from the published tables by hand, not from this code's output. */
class DctaScheduleTest {
    private val feed = DctaSnapshot.feed
    private val timetable = Timetable(feed)
    private val campus = CampusPlaces.find(feed.stops)!!
    private val main = timetable.place(campus.mainCampusStopId)!!
    private val discoveryPark = timetable.place(campus.discoveryParkStopId)!!

    @Test
    fun `every record of the published feed is read`() {
        assertEquals(emptyMap(), DctaSnapshot.result.skippedRows)
        assertEquals(156, feed.stops.size)
        assertEquals(13, feed.routes.size)
        assertEquals(1845, feed.trips.size)
        assertEquals(20_935, feed.trips.sumOf { it.stopTimes.size })
        assertEquals(14_440, feed.trips.sumOf { trip -> trip.stopTimes.count(StopTime::approximate) })
        assertEquals(LocalDate.of(2026, 12, 14), feed.info.firstDate)
        assertEquals(LocalDate.of(2027, 3, 7), feed.info.lastDate)
        assertEquals("Updated: Dec 17, 2026, 1:48 PM", feed.info.version)
    }

    @Test
    fun `winter break, holidays and the spring semester have different services`() {
        val calendar = ServiceCalendar(feed.services, feed.info.firstDate, feed.info.lastDate)
        fun on(date: String) = calendar.activeOn(LocalDate.parse(date))
        assertEquals(setOf("Summer_2/Holiday-Weekday", "A-Train-Mo-Th"), on("2026-12-23"))
        assertEquals(emptySet(), on("2026-12-25"))
        assertEquals(setOf("Summer_2/Holiday-Sa", "A-Train-Sa"), on("2026-12-26"))
        assertEquals(emptySet(), on("2027-01-01"))
        assertEquals(setOf("Summer_2/Holiday-Su"), on("2027-01-10"))
        assertEquals(setOf("Spring-Weekday", "A-Train-Mo-Th"), on("2027-01-11"))
        assertEquals(setOf("Spring-Weekday", "A-Train-Fr"), on("2027-01-15"))
        assertEquals(emptySet(), on("2027-03-08"))
    }

    @Test
    fun `route names say where a route goes`() {
        val names = RouteNames(feed)
        val byCode = feed.routes.map(names::nameOf).associateBy(RouteName::code)
        assertEquals("Discovery Prk", byCode.getValue("DP141").lineName)
        assertEquals(setOf("Discovery Park", "UNT Transfer"), byCode.getValue("DP141").termini.toSet())
        assertEquals("Connect Rt 6", byCode.getValue("R6").lineName)
        assertEquals("AC 101", byCode.getValue("AC101").lineName)
        assertEquals(setOf("DDTC", "Trinity Mills Station"), byCode.getValue("A-train").termini.toSet())
        assertEquals(null, byCode.getValue("A-train").lineName)
        // Both directions carry the same sign, so the sign cannot be the destination.
        val outbound = feed.trips.first { it.headsign == "Discovery Prk" && it.stopTimes.last().stopId == "839387" }
        assertEquals("Discovery Park", names.destination(outbound))
    }

    @Test
    fun `every bay and platform of DDTC is wheelchair accessible`() {
        val station = feed.stops.single { it.name == "DDTC" }
        val access = feed.stops.filter { it.parentId == station.id }.associate { it.name to it.wheelchair }
        assertEquals(WheelchairAccess.ACCESSIBLE, access["DDTC Rail"])
        assertEquals(setOf(WheelchairAccess.ACCESSIBLE), access.values.toSet())
    }

    @Test
    fun `UNT Transfer is all six Union bays`() {
        assertEquals("UNT Transfer", main.name)
        assertEquals((1..6).map { "Union $it" }.toSet(), main.stopIds.map { timetable.stop(it).name }.toSet())
        assertEquals(setOf(campus.discoveryParkStopId), discoveryPark.stopIds)
    }

    private fun direct(date: String) = LocalDate.parse(date).let {
        timetable.directRides(
            main, discoveryPark, timetable.time.startOfCalendarDay(it), timetable.time.startOfCalendarDay(it.plusDays(1)),
        )
    }

    @Test
    fun `the campus shuttle follows the academic calendar`() {
        assertEquals(60, direct("2027-01-13").size)
        assertEquals(18, direct("2026-12-23").size)
        assertEquals(emptyList(), direct("2026-12-25"))
        // On Sundays only the longer Eagle Point B trips connect the campuses.
        assertEquals(setOf("EP131"), direct("2027-01-17").map { ride -> code(ride.trip.routeId) }.toSet())
        assertEquals(
            LocalDate.of(2026, 12, 26),
            timetable.nextDateWithDirectRide(main, discoveryPark, LocalDate.of(2026, 12, 24)),
        )
        assertEquals(null, timetable.nextDateWithDirectRide(main, discoveryPark, LocalDate.of(2027, 3, 7)))
    }

    private fun code(routeId: String) = feed.routes.first { it.id == routeId }.shortName

    private fun plan(date: String, time: String, now: Instant = Instant.EPOCH) = TripPlanner(timetable)
        .plan(PlanRequest(main, discoveryPark, LocalDate.parse(date), LocalTime.parse(time)), now)

    @Test
    fun `a Discovery Park class is reached by the last shuttle before it starts`() {
        val journeys = assertIs<PlanResult.Found>(plan("2027-01-13", "09:30")).journeys
        val latest = journeys.first()
        val expected = direct("2027-01-13").last { it.arrival <= central("2027-01-13T09:30") }
        assertTrue(latest.departure >= expected.departure)
        assertEquals(expected.departure, journeys.first { it.transfers == 0 && it.walkSeconds == 0 }.departure)
    }

    @Test
    fun `leaving now offers the direct shuttle beside a faster trip with a change`() {
        val request = PlanRequest(
            main, discoveryPark, LocalDate.of(2026, 12, 23), LocalTime.of(12, 57), TimeConstraint.DEPART_AFTER,
        )
        val journeys = assertIs<PlanResult.Found>(TripPlanner(timetable).plan(request, Instant.EPOCH)).journeys
        assertEquals(
            listOf(listOf("R7", "R6") to central("2026-12-23T13:38"), listOf("DP141") to central("2026-12-23T13:39")),
            journeys.map { journey -> journey.rides.map { code(it.trip.routeId) } to journey.arrival },
        )
    }

    private fun named(name: String) = timetable.place(feed.stops.single { it.name == name }.id)!!

    private fun times(journeys: List<Journey>) = journeys.map { journey ->
        listOf(journey.departure, journey.arrival)
            .joinToString("-") { it.atZone(timetable.time.zone).truncatedTo(ChronoUnit.MINUTES).toLocalTime().toString() }
    }

    @Test
    fun `an evening deadline finds the last trip on a Saturday, hours before`() {
        val request = PlanRequest(
            named("NB Cardinal @ McKinney"), named("NCTC Campus"), LocalDate.of(2027, 1, 16), LocalTime.of(23, 0),
        )
        val planner = TripPlanner(timetable)
        val result = assertIs<PlanResult.Found>(planner.plan(request, central("2027-01-16T16:40")))
        assertEquals("18:19-18:39" to true, times(result.journeys).first() to result.farFromTime)
        val gone = assertIs<PlanResult.NotFound>(planner.plan(request, central("2027-01-16T18:30")))
        val left = assertIs<NoJourneyReason.LastTripLeft>(gone.reason).departure
        assertEquals(result.journeys.first().departure, left)
    }

    @Test
    fun `asking for earlier trips leaves none out`() {
        val request = PlanRequest(
            named("EB Hickory @ Ave H"), named("WB Oak @ Oakland"), LocalDate.of(2027, 1, 13), LocalTime.of(15, 0),
        )
        val planner = TripPlanner(timetable)
        val first = assertIs<PlanResult.Found>(planner.plan(request, Instant.EPOCH))
        val more = planner.more(request, planner.more(request, first, Instant.EPOCH), Instant.EPOCH)
        val direct = times(more.journeys.filter { it.transfers == 0 && it.walkSeconds < 360 })
        assertEquals(listOf("14:42-14:56", "14:22-14:36", "14:03-14:19", "13:44-13:58"), direct.take(4))
    }

    @Test
    fun `a holiday offers the next date with service`() {
        val result = assertIs<PlanResult.NotFound>(plan("2026-12-25", "09:30"))
        assertEquals(NoJourneyReason.NoServiceThatDay, result.reason)
        assertEquals(LocalDate.of(2026, 12, 26), result.nextDate)
    }

    @Test
    fun `a date after the feed ends is reported, not guessed`() {
        val result = assertIs<PlanResult.NotFound>(plan("2027-03-10", "09:30"))
        assertIs<NoJourneyReason.OutsideSchedule>(result.reason)
        assertEquals(null, result.nextDate)
    }

    /** Two rides and a ninety-minute window are as much as trying every journey can manage on the whole feed. */
    @Test
    fun `agrees with brute force on the published schedule`() {
        val walking = WalkingModel()
        val oracle = JourneyOracle(feed, walking, maximumRides = 2)
        val planner = ArriveByPlanner(timetable, maximumRides = 2)
        val random = Random(141)
        val places = feed.stops.filter { it.parentId == null }.map(Stop::id)
        val dates = listOf("2026-12-23", "2026-12-26", "2027-01-10", "2027-01-13", "2027-01-15", "2027-01-16")
        var answered = 0
        repeat(60) {
            val origin = timetable.place(if (it % 4 == 0) campus.mainCampusStopId else places.random(random))!!
            val destination = timetable.place(if (it % 4 == 1) campus.discoveryParkStopId else places.random(random))!!
            if (origin overlaps destination) return@repeat
            val deadline = central("${dates.random(random)}T08:00").plusSeconds(random.nextLong(0, 12 * 3600))
            val earliest = deadline.minus(Duration.ofMinutes(90))
            val journeys = planner.plan(origin, destination, deadline, earliest)
            assertEquals(
                oracle.bestScores(origin.stopIds, destination.stopIds, deadline, earliest),
                journeys.map(Journey::score).toSet(),
                "${origin.name} to ${destination.name} by $deadline",
            )
            journeys.forEach { journey ->
                assertPossible(journey, origin, destination, deadline, earliest, timetable)
            }
            if (journeys.isNotEmpty()) answered++
        }
        assertTrue(answered >= 25, "only $answered searches had an answer")
    }

    @Test
    fun `the last stop of a trip is never where a ride starts`() {
        val journeys = assertIs<PlanResult.Found>(plan("2027-01-13", "17:00")).journeys
        assertFalse(journeys.flatMap(Journey::rides).any { it.boardIndex == it.trip.stopTimes.lastIndex })
    }
}
