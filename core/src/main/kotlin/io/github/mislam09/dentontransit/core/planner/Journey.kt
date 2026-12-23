package io.github.mislam09.dentontransit.core.planner

import io.github.mislam09.dentontransit.core.gtfs.StopTime
import io.github.mislam09.dentontransit.core.gtfs.Trip
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

sealed interface Leg {
    val departure: Instant
    val arrival: Instant
}

/** An estimated walk. Names are of the stops or places at its ends. */
data class WalkLeg(
    val from: String,
    val to: String,
    override val departure: Instant,
    override val arrival: Instant,
) : Leg

data class RideLeg(
    val trip: Trip,
    val serviceDate: LocalDate,
    val boardIndex: Int,
    val alightIndex: Int,
    override val departure: Instant,
    override val arrival: Instant,
) : Leg {
    val board: StopTime get() = trip.stopTimes[boardIndex]
    val alight: StopTime get() = trip.stopTimes[alightIndex]
    val stopsRidden: Int get() = alightIndex - boardIndex
}

data class Journey(val legs: List<Leg>) {
    val departure: Instant get() = legs.first().departure
    val arrival: Instant get() = legs.last().arrival
    val duration: Duration get() = Duration.between(departure, arrival)
    val rides: List<RideLeg> get() = legs.filterIsInstance<RideLeg>()
    val transfers: Int get() = (rides.size - 1).coerceAtLeast(0)
    val walkSeconds: Int
        get() = legs.filterIsInstance<WalkLeg>().sumOf { Duration.between(it.departure, it.arrival).seconds.toInt() }
}
