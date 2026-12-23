package io.github.mislam09.dentontransit.core.planner

import java.time.Duration
import java.time.Instant

/**
 * Finds what to take when leaving at some time, by asking [planner] about different deadlines. Whether a suitable
 * journey exists by a deadline can only change from no to yes as the deadline moves later, so bisecting on it gives
 * the earliest arrival without a second, forward search.
 */
class LeaveAfterPlanner(private val planner: ArriveByPlanner) {
    /**
     * The earliest arrival, then each easier journey that arrives soon after it. Without those, a trip with a change
     * and a walk would hide the direct bus that arrives a minute later. With a [walk] that the rider knows of, only
     * journeys that are easier than it count.
     */
    fun plan(
        origin: Place,
        destination: Place,
        from: Instant,
        until: Instant,
        walk: Journey? = null,
    ): List<Journey> {
        val kept = ArrayList<Journey>()
        var limit = until
        while (true) {
            fun suitable(deadline: Instant) = planner.search(origin, destination, deadline, from)
                .filter { journey -> (kept + listOfNotNull(walk)).all(journey::isEasierThan) }
            val arrival = earliest(from, limit) { suitable(it).minOfOrNull(Journey::arrival) } ?: return kept
            kept += dropMinorAlternatives(suitable(arrival))
            limit = minOf(until, kept.first().arrival.plus(WORTH_ARRIVING_LATER))
        }
    }

    fun earliestArrival(origin: Place, destination: Place, from: Instant, until: Instant): Instant? =
        earliest(from, until) { planner.search(origin, destination, it, from).minOfOrNull(Journey::arrival) }

    private fun earliest(from: Instant, until: Instant, arrivalBy: (deadline: Instant) -> Instant?): Instant? {
        var best = arrivalBy(until) ?: return null
        var impossible = from
        while (Duration.between(impossible, best).seconds > 1) {
            val middle = impossible.plusSeconds(Duration.between(impossible, best).seconds / 2)
            val arrival = arrivalBy(middle)
            if (arrival != null) best = arrival else impossible = middle
        }
        return best
    }

    companion object {
        /** How much later than the earliest arrival an easier journey may get there and still be offered. */
        val WORTH_ARRIVING_LATER: Duration = Duration.ofMinutes(15)
    }
}
