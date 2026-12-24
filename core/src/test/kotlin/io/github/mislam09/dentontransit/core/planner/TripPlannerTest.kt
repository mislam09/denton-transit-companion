package io.github.mislam09.dentontransit.core.planner

import io.github.mislam09.dentontransit.core.call
import io.github.mislam09.dentontransit.core.central
import io.github.mislam09.dentontransit.core.feedOf
import io.github.mislam09.dentontransit.core.service
import io.github.mislam09.dentontransit.core.stop
import io.github.mislam09.dentontransit.core.trip
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TripPlannerTest {
    private val timetable = Timetable(
        feedOf(
            stops = listOf(stop("a"), stop("b", 5000.0), stop("unserved", 20_000.0)),
            trips = listOf(
                trip("1", call("a", "8:00"), call("b", "8:20"), service = "weekday"),
                trip("2", call("a", "9:00"), call("b", "9:20"), service = "weekday"),
                trip("3", call("a", "10:00"), call("b", "10:20"), service = "weekday"),
                trip("back", call("b", "11:00"), call("a", "11:20"), service = "saturday"),
            ),
            services = listOf(
                service(
                    "weekday", "2027-01-11", "2027-02-26",
                    DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY, removed = setOf("2027-01-18"),
                ),
                service("saturday", "2027-01-11", "2027-02-26", setOf(DayOfWeek.SATURDAY)),
            ),
        ),
    )
    private val planner = TripPlanner(timetable)

    private fun request(date: String, time: String, constraint: TimeConstraint = TimeConstraint.ARRIVE_BY) =
        PlanRequest(
            timetable.place("a")!!, timetable.place("b")!!, LocalDate.parse(date), LocalTime.parse(time), constraint,
        )

    private fun trips(result: PlanResult) =
        assertIs<PlanResult.Found>(result).journeys.map { journey -> journey.rides.single().trip.id }

    private fun failure(result: PlanResult) = assertIs<PlanResult.NotFound>(result)

    @Test
    fun `a deadline before the first arrival says when the first arrival is`() {
        val result = failure(planner.plan(request("2027-01-13", "08:10"), Instant.EPOCH))
        assertEquals(NoJourneyReason.DeadlineTooEarly(central("2027-01-13T08:20")), result.reason)
        assertEquals(null, result.nextDate)
    }

    @Test
    fun `a timetable without trips finds nothing`() {
        val empty = TripPlanner(
            Timetable(listOf(stop("a"), stop("b", 5000.0)), emptyList(), emptyList(), timetable.calendar, timetable.time),
        )
        for (constraint in TimeConstraint.entries) {
            val result = failure(empty.plan(request("2027-01-13", "09:30", constraint), Instant.EPOCH))
            assertEquals(NoJourneyReason.NoConnection, result.reason)
            assertEquals(null, result.nextDate)
        }
    }

    @Test
    fun `trips that have left are not offered`() {
        val now = central("2027-01-13T09:01")
        assertEquals(
            NoJourneyReason.DeadlineTooEarly(central("2027-01-13T10:20")),
            failure(planner.plan(request("2027-01-13", "09:30"), now)).reason,
        )
        assertEquals(listOf("3"), trips(planner.plan(request("2027-01-13", "10:30"), now)))
    }

    @Test
    fun `a holiday, a weekend and a date outside the schedule each give their own reason and the next date`() {
        val holiday = failure(planner.plan(request("2027-01-18", "09:30"), Instant.EPOCH))
        assertEquals(NoJourneyReason.NoServiceThatDay to LocalDate.of(2027, 1, 19), holiday.reason to holiday.nextDate)

        val saturday = failure(planner.plan(request("2027-01-16", "09:30"), Instant.EPOCH))
        assertEquals(NoJourneyReason.NoConnection to LocalDate.of(2027, 1, 19), saturday.reason to saturday.nextDate)

        val outside = NoJourneyReason.OutsideSchedule(LocalDate.of(2027, 1, 11), LocalDate.of(2027, 2, 26))
        val before = failure(planner.plan(request("2026-12-20", "09:30"), Instant.EPOCH))
        assertEquals(outside to LocalDate.of(2027, 1, 11), before.reason to before.nextDate)
        val after = failure(planner.plan(request("2027-03-01", "09:30"), Instant.EPOCH))
        assertEquals(outside to null, after.reason to after.nextDate)
    }

    @Test
    fun `a trip long before the deadline is offered when it is the last one that day`() {
        val near = assertIs<PlanResult.Found>(planner.plan(request("2027-01-13", "14:00"), Instant.EPOCH))
        assertEquals(listOf("3") to false, trips(near) to near.farFromTime)
        val far = assertIs<PlanResult.Found>(planner.plan(request("2027-01-13", "23:00"), Instant.EPOCH))
        assertEquals(listOf("3") to true, trips(far) to far.farFromTime)
        // At one in the morning the last trip was the evening before, and on a Tuesday after a holiday there is none.
        val smallHours = assertIs<PlanResult.Found>(planner.plan(request("2027-01-14", "01:00"), Instant.EPOCH))
        assertEquals(central("2027-01-13T10:00"), smallHours.journeys.single().departure)
        assertEquals(
            NoJourneyReason.DeadlineTooEarly(central("2027-01-19T08:20")),
            failure(planner.plan(request("2027-01-19", "01:00"), Instant.EPOCH)).reason,
        )
    }

    @Test
    fun `leaving long before the first trip offers that trip`() {
        val far = assertIs<PlanResult.Found>(
            planner.plan(request("2027-01-13", "04:00", TimeConstraint.DEPART_AFTER), Instant.EPOCH),
        )
        assertEquals(listOf("1") to true, trips(far) to far.farFromTime)
    }

    @Test
    fun `when the last trip has left the answer says when, and offers the next date`() {
        val now = central("2027-01-13T10:01")
        val tonight = failure(planner.plan(request("2027-01-13", "23:00"), now))
        assertEquals(NoJourneyReason.LastTripLeft(central("2027-01-13T10:00")), tonight.reason)
        assertEquals(LocalDate.of(2027, 1, 14), tonight.nextDate)
    }

    @Test
    fun `asking for more goes back to the first trip of the day and then stops`() {
        val request = request("2027-01-13", "23:00")
        val first = assertIs<PlanResult.Found>(planner.plan(request, Instant.EPOCH))
        val all = planner.more(request, first, Instant.EPOCH)
        assertEquals(listOf("3", "2", "1"), trips(all))
        assertEquals(null, all.continueAt)

        val now = central("2027-01-13T08:30")
        val stillAhead = planner.more(request, assertIs<PlanResult.Found>(planner.plan(request, now)), now)
        assertEquals(listOf("3", "2"), trips(stillAhead))
    }

    @Test
    fun `asking for more after a time to leave goes on to the last trip of the day`() {
        val request = request("2027-01-13", "07:30", TimeConstraint.DEPART_AFTER)
        val first = assertIs<PlanResult.Found>(planner.plan(request, Instant.EPOCH))
        assertEquals(listOf("1"), trips(first))
        val all = planner.more(request, first, Instant.EPOCH)
        assertEquals(listOf("1", "2", "3"), trips(all))
        assertEquals(null, all.continueAt)
    }

    @Test
    fun `asking for more crosses a gap of many hours`() {
        val sparse = Timetable(
            feedOf(
                listOf(stop("a"), stop("b", 5000.0)),
                listOf(trip("early", call("a", "6:00"), call("b", "6:20")), trip("late", call("a", "14:00"), call("b", "14:20"))),
            ),
        )
        fun all(time: String, constraint: TimeConstraint): List<String> {
            val request = request("2027-01-13", time, constraint)
                .copy(origin = sparse.place("a")!!, destination = sparse.place("b")!!)
            val first = assertIs<PlanResult.Found>(TripPlanner(sparse).plan(request, Instant.EPOCH))
            return trips(TripPlanner(sparse).more(request, first, Instant.EPOCH))
        }
        assertEquals(listOf("late", "early"), all("15:00", TimeConstraint.ARRIVE_BY))
        assertEquals(listOf("early", "late"), all("05:00", TimeConstraint.DEPART_AFTER))
    }

    @Test
    fun `getting off the same bus one stop early is not another trip`() {
        val timetable = Timetable(
            feedOf(
                listOf(stop("a"), stop("before", 4900.0), stop("b", 5000.0)),
                listOf(
                    trip("1", call("a", "8:00"), call("before", "8:17"), call("b", "8:20")),
                    trip("2", call("a", "9:00"), call("before", "9:17"), call("b", "9:20")),
                ),
            ),
        )
        for (constraint in TimeConstraint.entries) {
            val request = request("2027-01-13", if (constraint == TimeConstraint.ARRIVE_BY) "10:00" else "07:30", constraint)
                .copy(origin = timetable.place("a")!!, destination = timetable.place("b")!!)
            val first = assertIs<PlanResult.Found>(TripPlanner(timetable).plan(request, Instant.EPOCH))
            assertEquals(2, TripPlanner(timetable).more(request, first, Instant.EPOCH).journeys.size, "$constraint")
        }
    }

    @Test
    fun `a walk is offered once and not again for every second`() {
        val nearby = Timetable(
            feedOf(
                listOf(stop("a"), stop("b", 300.0), stop("z", 9000.0)),
                listOf(trip("t", call("a", "8:00"), call("z", "8:30"))),
            ),
        )
        for (constraint in TimeConstraint.entries) {
            val request = request("2027-01-13", "10:00", constraint)
                .copy(origin = nearby.place("a")!!, destination = nearby.place("b")!!)
            val found = assertIs<PlanResult.Found>(TripPlanner(nearby).plan(request, Instant.EPOCH))
            assertEquals(1 to null, found.journeys.size to found.continueAt)
        }
    }

    @Test
    fun `leaving after a time finds the earliest arrival`() {
        assertEquals(
            listOf("2"), trips(planner.plan(request("2027-01-13", "08:01", TimeConstraint.DEPART_AFTER), Instant.EPOCH)),
        )
        val tooLate = failure(planner.plan(request("2027-01-13", "10:01", TimeConstraint.DEPART_AFTER), Instant.EPOCH))
        assertEquals(NoJourneyReason.LastTripLeft(central("2027-01-13T10:00")), tooLate.reason)
        assertEquals(null, tooLate.nextDate)
    }

    @Test
    fun `a ride can leave and arrive in the very minute that was asked for`() {
        val adjacent = Timetable(
            feedOf(listOf(stop("a"), stop("b", 900.0)), listOf(trip("t", call("a", "8:00"), call("b", "8:00")))),
        )
        for (constraint in TimeConstraint.entries) {
            val request = request("2027-01-13", "08:00", constraint)
                .copy(origin = adjacent.place("a")!!, destination = adjacent.place("b")!!)
            assertEquals(listOf("t"), trips(TripPlanner(adjacent).plan(request, Instant.EPOCH)))
            assertEquals(listOf("t"), trips(TripPlanner(adjacent).plan(request, central("2027-01-13T08:00"))))
        }
    }

    @Test
    fun `origin and destination in the same place need no trip`() {
        val request = request("2027-01-13", "10:30").copy(destination = timetable.place("a")!!)
        assertEquals(NoJourneyReason.SamePlace, failure(planner.plan(request, Instant.EPOCH)).reason)
    }

    @Test
    fun `options that only save a few steps are dropped`() {
        fun journey(leave: String, rides: Int, walkMinutes: Long): Journey {
            val start = central("2027-01-13T$leave")
            val walk = WalkLeg("x", "y", start, start.plusSeconds(walkMinutes * 60))
            val trip = timetable.runs(start, start.plusSeconds(60)).first().lane.trips.first()
            return Journey(
                listOf(walk) + List(rides) { RideLeg(trip, LocalDate.of(2027, 1, 13), 0, 1, walk.arrival, walk.arrival) },
            )
        }
        val best = journey("09:00", rides = 2, walkMinutes = 6)
        val fewSteps = journey("08:50", rides = 2, walkMinutes = 5)
        val lessWalking = journey("08:40", rides = 2, walkMinutes = 3)
        val direct = journey("08:30", rides = 1, walkMinutes = 8)
        val slowerDirect = journey("08:20", rides = 1, walkMinutes = 7)
        assertEquals(
            listOf(best, lessWalking, direct),
            dropMinorAlternatives(listOf(direct, fewSteps, best, slowerDirect, lessWalking)),
        )
    }
}
