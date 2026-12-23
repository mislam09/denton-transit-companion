package io.github.mislam09.dentontransit.core.planner

import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.gtfs.TransferKind
import io.github.mislam09.dentontransit.core.gtfs.Trip
import java.time.Instant
import java.time.LocalTime

/** Arrival only decides between journeys that are otherwise alike, because any time before the deadline will do. */
data class Score(val departure: Long, val arrival: Long, val rides: Int, val walkSeconds: Int) {
    fun beats(other: Score) = when {
        departure == other.departure && rides == other.rides && walkSeconds == other.walkSeconds -> arrival < other.arrival
        else -> departure >= other.departure && rides <= other.rides && walkSeconds <= other.walkSeconds
    }
}

/**
 * Tries every journey, forwards in time, with no pruning. It shares only the walking estimate with the planner:
 * it reads the feed directly and works out calendars, times and transfers for itself.
 */
class JourneyOracle(private val feed: GtfsFeed, private val walking: WalkingModel, private val maximumRides: Int) {
    private class Departure(val trip: Trip, val start: Long, val index: Int)

    private val stops = feed.stops.filterNot(Stop::isStation).associateBy(Stop::id)
    private val callsByStop = HashMap<String, MutableList<Pair<Trip, Int>>>().apply {
        for (trip in feed.trips) {
            trip.stopTimes.forEachIndexed { index, call -> getOrPut(call.stopId, ::mutableListOf) += trip to index }
        }
    }

    fun bestScores(from: Set<String>, to: Set<String>, deadline: Instant, earliest: Instant): Set<Score> {
        val found = HashSet<Score>()
        val access = stops.keys.mapNotNull { id -> walkTo(id, from)?.let { id to it } }
        val egress = stops.keys.mapNotNull { id -> walkTo(id, to)?.let { id to it } }.toMap()
        val limit = deadline.epochSecond

        from.mapNotNull(egress::get).minOrNull()
            ?.takeIf { limit - it >= earliest.epochSecond }
            ?.let { found += Score(limit - it, limit, 0, it) }

        fun ride(boarding: Departure, leave: Long, walked: Int, rides: Int) {
            for (index in boarding.index + 1..boarding.trip.stopTimes.lastIndex) {
                val call = boarding.trip.stopTimes[index]
                val arrival = boarding.start + call.arrival
                if (arrival > limit) return
                if (call.dropOff == BoardingRule.NONE) continue
                egress[call.stopId]?.let { walk ->
                    if (arrival + walk <= limit) found += Score(leave, arrival + walk, rides, walked + walk)
                }
                if (rides == maximumRides) continue
                for (next in stops.keys) {
                    val (walk, total) = change(call.stopId, next) ?: continue
                    for (departure in departures(next, arrival + total, limit)) {
                        ride(departure, leave, walked + walk, rides + 1)
                    }
                }
            }
        }

        for ((stop, walk) in access) {
            for (departure in departures(stop, earliest.epochSecond + walk, limit)) {
                val leave = departure.start + departure.trip.stopTimes[departure.index].departure - walk
                ride(departure, leave, walk, 1)
            }
        }
        return found.filterTo(HashSet()) { score -> found.none { it.beats(score) } }
    }

    private fun walkTo(stop: String, place: Set<String>): Int? =
        if (stop in place) {
            0
        } else {
            place.minOf { walking.secondsBetween(stops.getValue(stop), stops.getValue(it)) }
                .takeIf { it <= walking.maximumWalkSeconds }
        }

    private fun change(from: String, to: String): Pair<Int, Int>? {
        val a = stops.getValue(from)
        val b = stops.getValue(to)
        val walk = if (from == to) 0 else walking.secondsBetween(a, b)
        // A rule for a station covers its bays, unless another rule names the bays themselves.
        val rule = feed.transfers
            .filter { it.fromStopId in setOf(from, a.parentId) && it.toStopId in setOf(to, b.parentId) }
            .groupBy { (if (it.fromStopId == from) 1 else 0) + (if (it.toStopId == to) 1 else 0) }
            .maxByOrNull { it.key }?.value?.last()
        return when {
            rule?.kind == TransferKind.NOT_POSSIBLE -> null
            rule?.kind == TransferKind.TIMED -> 0 to 0
            rule?.minimumSeconds != null -> minOf(walk, rule.minimumSeconds) to rule.minimumSeconds
            rule != null || walk <= walking.maximumWalkSeconds || (a.parentId != null && a.parentId == b.parentId) ->
                walk to walk + walking.minimumTransferSeconds
            else -> null
        }
    }

    private fun departures(stop: String, from: Long, until: Long): List<Departure> {
        val dates = -3L..1L
        val lastDate = Instant.ofEpochSecond(until).atZone(feed.info.zone).toLocalDate()
        return callsByStop[stop].orEmpty().flatMap { (trip, index) ->
            val call = trip.stopTimes[index]
            if (index == trip.stopTimes.lastIndex || call.pickup == BoardingRule.NONE) return@flatMap emptyList()
            dates.map(lastDate::plusDays)
                .filter { date -> feed.services.first { it.id == trip.serviceId }.runsOn(date) }
                .filter { it in feed.info.firstDate..feed.info.lastDate }
                .map { it.atTime(LocalTime.NOON).atZone(feed.info.zone).toEpochSecond() - 43_200 }
                .filter { start -> start + call.departure in from..until }
                .map { start -> Departure(trip, start, index) }
        }
    }
}

fun Journey.score() = Score(departure.epochSecond, arrival.epochSecond, rides.size, walkSeconds)
