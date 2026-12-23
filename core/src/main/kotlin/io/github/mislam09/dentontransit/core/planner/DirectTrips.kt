package io.github.mislam09.dentontransit.core.planner

import java.time.Instant
import java.time.LocalDate

/**
 * Rides from [origin] to [destination] without a change that leave in [from]..<[until], in order of departure.
 * A ride is left out when a later one arrives no later.
 */
fun Timetable.directRides(origin: Place, destination: Place, from: Instant, until: Instant): List<RideLeg> {
    val origins = origin.stopIds.mapTo(HashSet(), ::indexOf)
    val destinations = destination.stopIds.mapTo(HashSet(), ::indexOf)
    val earliest = from.epochSecond
    val rides = ArrayList<RideLeg>()
    for (run in runs(from, until)) {
        val pattern = run.pattern
        for (board in pattern.stops.indices) {
            if (pattern.stops[board] !in origins || !pattern.canBoard[board]) continue
            val alight = (board + 1..pattern.stops.lastIndex)
                .firstOrNull { pattern.stops[it] in destinations && pattern.canAlight[it] } ?: break
            for (trip in run.firstLeavingFrom(board, earliest) until run.lane.trips.size) {
                val departure = run.departure(trip, board)
                if (departure >= until.epochSecond) break
                rides += RideLeg(
                    trip = run.lane.trips[trip],
                    serviceDate = run.serviceDate,
                    boardIndex = board,
                    alightIndex = alight,
                    departure = Instant.ofEpochSecond(departure),
                    arrival = Instant.ofEpochSecond(run.arrival(trip, alight)),
                )
            }
        }
    }
    rides.sortWith(compareBy(RideLeg::departure).thenByDescending(RideLeg::arrival))
    var earliestLaterArrival = Instant.MAX
    return rides.asReversed().filter { ride ->
        (ride.arrival < earliestLaterArrival).also { if (it) earliestLaterArrival = ride.arrival }
    }.asReversed()
}

/** The first date after [date] with a direct ride, or null when the schedule has none left. */
fun Timetable.nextDateWithDirectRide(origin: Place, destination: Place, date: LocalDate): LocalDate? =
    calendar.datesFrom(date.plusDays(1)).firstOrNull {
        directRides(origin, destination, time.startOfCalendarDay(it), time.startOfCalendarDay(it.plusDays(1)))
            .isNotEmpty()
    }
