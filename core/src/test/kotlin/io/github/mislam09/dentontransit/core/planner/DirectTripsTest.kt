package io.github.mislam09.dentontransit.core.planner

import io.github.mislam09.dentontransit.core.call
import io.github.mislam09.dentontransit.core.central
import io.github.mislam09.dentontransit.core.feedOf
import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.Trip
import io.github.mislam09.dentontransit.core.service
import io.github.mislam09.dentontransit.core.stop
import io.github.mislam09.dentontransit.core.trip
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class DirectTripsTest {
    private val stops = listOf(
        stop("hub", isStation = true), stop("bay1", parent = "hub"), stop("bay2", 60.0, parent = "hub"),
        stop("x", 1500.0), stop("d", 5000.0),
    )

    /** Rides from the station to D on 13 January 2027, as trip, departure and arrival. */
    private fun rides(vararg trips: Trip): List<String> {
        val timetable = Timetable(feedOf(stops, trips.toList()))
        return timetable.directRides(
            timetable.place("hub")!!, timetable.place("d")!!, central("2027-01-13T00:00"), central("2027-01-14T00:00"),
        ).map { ride ->
            fun clock(instant: Instant) = instant.atZone(timetable.time.zone).toLocalTime()
            "${ride.trip.id} ${clock(ride.departure)}-${clock(ride.arrival)}"
        }
    }

    @Test
    fun `a ride starts and ends only where the trip picks up and sets down`() {
        assertEquals(
            listOf("picksUpLater 08:10-08:30", "setsDownLater 09:00-09:40"),
            rides(
                trip("neverPicksUp", call("bay1", "7:00", pickup = BoardingRule.NONE), call("d", "7:20")),
                trip("neverSetsDown", call("bay1", "7:30"), call("d", "7:50", dropOff = BoardingRule.NONE)),
                trip(
                    "picksUpLater",
                    call("bay1", "8:00", pickup = BoardingRule.NONE), call("bay2", "8:10"), call("d", "8:30"),
                ),
                trip(
                    "setsDownLater",
                    call("bay1", "9:00"), call("d", "9:20", dropOff = BoardingRule.NONE), call("x", "9:30"),
                    call("d", "9:40"),
                ),
            ),
        )
    }

    @Test
    fun `a trip that a later one overtakes is left out`() {
        assertEquals(
            listOf("express 08:10-08:25", "next 08:20-08:50"),
            rides(
                trip("slow", call("bay1", "8:00"), call("x", "8:15"), call("d", "8:40")),
                trip("sameArrival", call("bay1", "8:05"), call("d", "8:25")),
                trip("express", call("bay2", "8:10"), call("d", "8:25")),
                trip("next", call("bay1", "8:20"), call("d", "8:50")),
            ),
        )
    }

    @Test
    fun `each pass of a loop is a ride of its own that ends the first time the stop is reached`() {
        assertEquals(
            listOf("loop 10:05-10:10", "loop 10:20-10:30"),
            rides(
                trip(
                    "loop",
                    call("bay1", "10:00"), call("bay2", "10:05"), call("d", "10:10"), call("bay1", "10:20"),
                    call("d", "10:30"), call("d", "10:40"),
                ),
            ),
        )
    }

    @Test
    fun `the next date with a ride counts trips of the evening before and stops at the end of the schedule`() {
        val owl = trip("owl", call("bay1", "24:10"), call("d", "24:30"), service = "friday")
        val services = listOf(service("friday", "2027-01-15", "2027-01-15"), service("other", last = "2027-01-31"))
        val timetable = Timetable(feedOf(stops, listOf(owl), services))
        fun next(after: String) =
            timetable.nextDateWithDirectRide(timetable.place("hub")!!, timetable.place("d")!!, LocalDate.parse(after))
        assertEquals(LocalDate.of(2027, 1, 16), next("2027-01-13"))
        assertEquals(null, next("2027-01-16"))
    }
}
