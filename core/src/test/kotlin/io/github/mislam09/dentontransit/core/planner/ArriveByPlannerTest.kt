package io.github.mislam09.dentontransit.core.planner

import io.github.mislam09.dentontransit.core.call
import io.github.mislam09.dentontransit.core.central
import io.github.mislam09.dentontransit.core.feedOf
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.TransferKind
import io.github.mislam09.dentontransit.core.gtfs.TransferRule
import io.github.mislam09.dentontransit.core.service
import io.github.mislam09.dentontransit.core.stop
import io.github.mislam09.dentontransit.core.trip
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArriveByPlannerTest {
    private val far = listOf(stop("a"), stop("b", 3000.0), stop("c", 6000.0))

    private fun plan(feed: GtfsFeed, deadline: String, from: String = "a", to: String = "c"): List<Journey> {
        val timetable = Timetable(feed)
        val end = central(deadline)
        return ArriveByPlanner(timetable)
            .plan(timetable.place(from)!!, timetable.place(to)!!, end, end.minus(Duration.ofHours(4)))
    }

    private fun Journey.trips() = rides.map { it.trip.id }

    @Test
    fun `arriving exactly at the deadline counts, a minute later does not`() {
        val feed = feedOf(
            far,
            listOf(
                trip("early", call("a", "8:00"), call("c", "8:20")),
                trip("exact", call("a", "8:30"), call("c", "8:50")),
                trip("late", call("a", "8:31"), call("c", "8:51")),
            ),
        )
        assertEquals(listOf("exact"), plan(feed, "2027-02-01T08:50").single().trips())
    }

    @Test
    fun `a direct trip is offered beside a later departure that needs a transfer`() {
        val feed = feedOf(
            far,
            listOf(
                trip("direct", call("a", "8:00"), call("c", "8:50")),
                trip("first", call("a", "8:20"), call("b", "8:30")),
                trip("second", call("b", "8:35"), call("c", "8:45")),
            ),
        )
        assertEquals(
            listOf(listOf("first", "second"), listOf("direct")),
            plan(feed, "2027-02-01T09:00").map { it.trips() },
        )
    }

    @Test
    fun `the later ride is the first one that connects, not the last one before the deadline`() {
        val feed = feedOf(
            far,
            listOf(
                trip("in", call("a", "8:00"), call("b", "8:10")),
                trip("missed", call("b", "8:11"), call("c", "8:20")),
                trip("next", call("b", "8:12"), call("c", "8:21")),
                trip("last", call("b", "8:40"), call("c", "8:49")),
            ),
        )
        val journey = plan(feed, "2027-02-01T09:00").single()
        assertEquals(listOf("in", "next"), journey.trips())
        assertEquals(central("2027-02-01T08:21"), journey.arrival)
    }

    @Test
    fun `of three rides the middle one is also the first that connects`() {
        val feed = feedOf(
            far + stop("d", 9000.0),
            listOf(
                trip("in", call("a", "8:00"), call("b", "8:10")),
                trip("missed", call("b", "8:11"), call("c", "8:20")),
                trip("next", call("b", "8:15"), call("c", "8:25")),
                trip("last", call("b", "8:40"), call("c", "8:50")),
                trip("out", call("c", "9:00"), call("d", "9:10")),
            ),
        )
        // Every middle ride leads to the same arrival, but the last one leaves the least time for the final change.
        assertEquals(listOf("in", "next", "out"), plan(feed, "2027-02-01T09:15", to = "d").single().trips())
    }

    @Test
    fun `a rider gets off a loop the first time it reaches the stop`() {
        val feed = feedOf(
            far + stop("x", 9000.0),
            listOf(
                trip("loop", call("a", "10:00"), call("b", "10:10"), call("x", "10:18"), call("b", "10:25")),
                trip("onward", call("b", "10:30"), call("c", "10:40")),
            ),
        )
        assertEquals(central("2027-02-01T10:10"), plan(feed, "2027-02-01T10:30", to = "b").single().arrival)
        val withChange = plan(feed, "2027-02-01T11:00").single()
        assertEquals(central("2027-02-01T10:10"), withChange.rides.first().arrival)
    }

    @Test
    fun `of two changes that are otherwise alike the one that arrives first is offered`() {
        val feed = feedOf(
            far + stop("d", 9000.0),
            listOf(
                trip("in", call("a", "8:00"), call("b", "8:10"), call("d", "8:20")),
                trip("sooner", call("b", "8:20"), call("c", "8:30")),
                trip("later", call("d", "8:25"), call("c", "8:45")),
            ),
        )
        assertEquals(listOf("in", "sooner"), plan(feed, "2027-02-01T09:00").single().trips())
    }

    @Test
    fun `after midnight the trips of the evening before are used`() {
        val feed = feedOf(
            far,
            listOf(trip("night", call("a", "23:50"), call("c", "24:20"), service = "friday")),
            listOf(service("friday", "2027-02-05", "2027-02-05"), service("other", "2027-01-01", "2027-12-31")),
        )
        assertEquals(central("2027-02-05T23:50"), plan(feed, "2027-02-06T00:30").single().departure)
        assertEquals(emptyList(), plan(feed, "2027-02-05T00:30"))
    }

    @Test
    fun `a transfer can join two service days`() {
        val feed = feedOf(
            far,
            listOf(
                trip("owl", call("a", "24:05"), call("b", "24:15")),
                trip("first", call("b", "0:20"), call("c", "0:30")),
            ),
        )
        assertEquals(listOf("owl", "first"), plan(feed, "2027-02-06T00:45").single().trips())
    }

    @Test
    fun `walking between nearby stops takes walking time plus the transfer minimum`() {
        // 240 m at 1.2 m/s with a detour factor of 1.3 is 260 s; with the 120 s minimum that is 6 min 20 s.
        val stops = listOf(stop("a"), stop("b1", 3000.0), stop("b2", 3240.0), stop("c", 6500.0))
        fun feed(second: String) = feedOf(
            stops,
            listOf(
                trip("in", call("a", "8:00"), call("b1", "8:10")),
                trip("out", call("b2", second), call("c", "8:40")),
            ),
        )
        assertEquals(emptyList(), plan(feed("8:16"), "2027-02-01T09:00"))
        val journey = plan(feed("8:17"), "2027-02-01T09:00").single()
        assertEquals(listOf(RideLeg::class, WalkLeg::class, RideLeg::class), journey.legs.map { it::class })
        assertTrue(journey.walkSeconds in 255..265, "walk was ${journey.walkSeconds} s")
    }

    @Test
    fun `transfer rules in the feed override the estimate`() {
        val trips = listOf(
            trip("in", call("a", "8:00"), call("b", "8:10")),
            trip("tight", call("b", "8:10"), call("c", "8:20")),
            trip("loose", call("b", "8:25"), call("c", "8:35")),
        )
        fun arrivals(kind: TransferKind, minimum: Int? = null) =
            plan(feedOf(far, trips, transfers = listOf(TransferRule("b", "b", kind, minimum))), "2027-02-01T09:00")
                .map { it.trips().last() }
        assertEquals(listOf("tight"), arrivals(TransferKind.TIMED))
        assertEquals(listOf("loose"), arrivals(TransferKind.MINIMUM_TIME, minimum = 900))
        assertEquals(emptyList(), arrivals(TransferKind.MINIMUM_TIME, minimum = 901))
        assertEquals(emptyList(), arrivals(TransferKind.NOT_POSSIBLE))
    }

    @Test
    fun `a rule for a station covers its bays, and a rule for one bay goes before it`() {
        val stops = listOf(
            stop("a"), stop("c", 9000.0), stop("hub", isStation = true), stop("bay1", 3000.0, parent = "hub"),
            stop("bay2", 3010.0, parent = "hub"), stop("yard", isStation = true), stop("only", 3020.0, parent = "yard"),
        )
        fun canChange(from: String, to: String, vararg rules: TransferRule): Boolean {
            val trips = listOf(
                trip("in", call("a", "8:00"), call(from, "8:10")), trip("out", call(to, "8:15"), call("c", "8:30")),
            )
            val feed = feedOf(stops, trips, transfers = rules.toList())
            return plan(feed, "2027-02-01T09:00").isNotEmpty()
        }
        val closed = TransferRule("hub", "hub", TransferKind.NOT_POSSIBLE, null)
        val open = TransferRule("bay1", "bay2", TransferKind.RECOMMENDED, null)
        assertTrue(canChange("bay1", "bay2"))
        assertFalse(canChange("bay1", "bay2", closed))
        // The order in the file does not matter.
        assertTrue(canChange("bay1", "bay2", closed, open))
        assertTrue(canChange("bay1", "bay2", open, closed))
        assertFalse(canChange("bay2", "bay1", open, closed))
        // A station with one bay is still a station.
        val yardClosed = TransferRule("yard", "yard", TransferKind.NOT_POSSIBLE, null)
        val onlyOpen = TransferRule("only", "only", TransferKind.RECOMMENDED, null)
        assertTrue(canChange("only", "only", onlyOpen, yardClosed))
    }

    @Test
    fun `bays of one station can be changed between even when they are far apart`() {
        fun feed(parent: String?) = feedOf(
            listOf(
                stop("a"), stop("c", 9000.0), stop("hub", isStation = true),
                stop("bay1", 3000.0, parent = parent), stop("bay2", 3700.0, parent = parent),
            ),
            listOf(trip("in", call("a", "8:00"), call("bay1", "8:10")), trip("out", call("bay2", "8:30"), call("c", "8:40"))),
        )
        // 700 m is 759 s on foot, past the limit of 600 s for a walk between unrelated stops.
        assertEquals(emptyList(), plan(feed(parent = null), "2027-02-01T09:00"))
        assertEquals(listOf("in", "out"), plan(feed(parent = "hub"), "2027-02-01T09:00").single().trips())
    }

    @Test
    fun `every bay of a station is reached without a walk`() {
        val stops = listOf(
            stop("hub", isStation = true), stop("bay1", parent = "hub"), stop("bay2", 80.0, parent = "hub"),
            stop("c", 6000.0),
        )
        val feed = feedOf(
            stops,
            listOf(
                trip("one", call("bay1", "8:00"), call("c", "8:20")),
                trip("two", call("bay2", "8:10"), call("c", "8:30")),
            ),
        )
        val journey = plan(feed, "2027-02-01T08:40", from = "hub").single()
        assertEquals(listOf("two"), journey.trips())
        assertEquals(0, journey.walkSeconds)
    }

    @Test
    fun `stops close together are offered as a walk`() {
        val feed = feedOf(
            listOf(stop("a"), stop("c", 200.0), stop("z", 9000.0)),
            listOf(trip("t", call("a", "8:00"), call("z", "8:30"))),
        )
        val journey = plan(feed, "2027-02-01T09:00").single()
        assertTrue(journey.legs.single() is WalkLeg)
        assertEquals(central("2027-02-01T09:00"), journey.arrival)
    }
}
