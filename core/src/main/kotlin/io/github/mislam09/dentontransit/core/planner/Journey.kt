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

/** What makes one journey better than another. The planner offers at most one for each. */
internal data class Effort(val departure: Instant, val rides: Int, val walkSeconds: Int)

internal val Journey.effort: Effort get() = Effort(departure, rides.size, walkSeconds)

private const val WORTHWHILE_WALK_SAVING_SECONDS = 180

/** Whether this saves a ride or at least three minutes of walking. A smaller difference is not worth a mention. */
internal fun Journey.isEasierThan(other: Journey): Boolean =
    rides.size < other.rides.size || other.walkSeconds - walkSeconds >= WORTHWHILE_WALK_SAVING_SECONDS

/** Whether this uses the same vehicles as [other] and only trades a stop's ride for a short walk. */
internal fun Journey.isVariantOf(other: Journey): Boolean =
    rides.map { it.trip.id to it.serviceDate } == other.rides.map { it.trip.id to it.serviceDate } && !isEasierThan(other)

/**
 * The exact Pareto set holds options that save a few steps by leaving much earlier. This keeps an option only if it is
 * easier than every later departure already kept.
 */
internal fun dropMinorAlternatives(journeys: List<Journey>): List<Journey> {
    val kept = ArrayList<Journey>()
    for (journey in journeys.sortedWith(compareByDescending(Journey::departure).thenBy { it.rides.size })) {
        if (kept.all(journey::isEasierThan)) kept += journey
    }
    return kept
}
