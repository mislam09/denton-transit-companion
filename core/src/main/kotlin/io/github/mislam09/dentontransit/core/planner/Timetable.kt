package io.github.mislam09.dentontransit.core.planner

import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.gtfs.TransferKind
import io.github.mislam09.dentontransit.core.gtfs.TransferRule
import io.github.mislam09.dentontransit.core.gtfs.Trip
import io.github.mislam09.dentontransit.core.gtfs.distanceMeters
import io.github.mislam09.dentontransit.core.schedule.ServiceCalendar
import io.github.mislam09.dentontransit.core.schedule.ServiceTime
import java.time.Instant
import java.time.LocalDate
import kotlin.math.ceil

/**
 * Estimates for getting between stops on foot. The feed has no transfer times or footpaths, so walks are the
 * straight-line distance stretched by [detourFactor] at [metersPerSecond]. [minimumTransferSeconds] is added to
 * every change of vehicle, at the same stop too.
 */
data class WalkingModel(
    val metersPerSecond: Double = 1.2,
    val detourFactor: Double = 1.3,
    val maximumWalkSeconds: Int = 600,
    val minimumTransferSeconds: Int = 120,
) {
    fun secondsBetween(a: Stop, b: Stop): Int =
        ceil(distanceMeters(a, b) * detourFactor / metersPerSecond).toInt()
}

/** Somewhere a journey can start or end: one stop, or every bay of a station. */
data class Place(val id: String, val name: String, val stopIds: Set<String>) {
    infix fun overlaps(other: Place): Boolean = stopIds.any { it in other.stopIds }
}

/** A schedule arranged for journey searches. Immutable apart from a cache, and safe to share between threads. */
class Timetable(
    stops: List<Stop>,
    trips: List<Trip>,
    transferRules: List<TransferRule>,
    val calendar: ServiceCalendar,
    val time: ServiceTime,
    val walking: WalkingModel = WalkingModel(),
) {
    constructor(feed: GtfsFeed, walking: WalkingModel = WalkingModel()) : this(
        stops = feed.stops,
        trips = feed.trips,
        transferRules = feed.transfers,
        calendar = ServiceCalendar(feed.services, feed.info.firstDate, feed.info.lastDate),
        time = ServiceTime(feed.info.zone),
        walking = walking,
    )

    private val stopsById = stops.associateBy(Stop::id)
    internal val platforms: List<Stop> = stops.filterNot(Stop::isStation)
    private val indexByStopId = platforms.withIndex().associate { (index, stop) -> stop.id to index }
    private val latestStopTime = trips.maxOfOrNull { it.stopTimes.last().departure } ?: 0
    private val lanes = buildLanes(trips)
    private val changesInto = buildChanges(transferRules)
    private val lanesByServices = LinkedHashMap<Set<String>, List<Lane>>()

    fun place(stopId: String): Place? {
        val stop = stopsById[stopId] ?: return null
        val members = if (stop.isStation) platforms.filter { it.parentId == stopId }.map(Stop::id) else listOf(stopId)
        return Place(stopId, stop.name, members.toSet())
    }

    fun stop(stopId: String): Stop = stopsById.getValue(stopId)

    internal fun indexOf(stopId: String): Int = indexByStopId.getValue(stopId)

    /** Every way to leave a vehicle and be ready to board at [stopIndex], including staying at that stop. */
    internal fun changesInto(stopIndex: Int): List<Change> = changesInto[stopIndex]

    /** Walking seconds between each platform and [place]; [UNREACHABLE] beyond the walking limit. */
    internal fun walksTo(place: Place): IntArray {
        val members = place.stopIds.map(stopsById::getValue)
        return IntArray(platforms.size) { index ->
            val platform = platforms[index]
            if (platform.id in place.stopIds) {
                0
            } else {
                members.minOfOrNull { walking.secondsBetween(platform, it) }
                    ?.takeIf { it <= walking.maximumWalkSeconds }
                    ?: UNREACHABLE
            }
        }
    }

    /** The trips that can be running in [from]..<[until], grouped so that no trip in a run overtakes another. */
    internal fun runs(from: Instant, until: Instant): List<Run> =
        time.windows(from, until, latestStopTime).flatMap { window ->
            val start = time.startOf(window.serviceDate).epochSecond
            lanesFor(calendar.activeOn(window.serviceDate)).map { Run(it, window.serviceDate, start) }
        }

    private fun lanesFor(services: Set<String>): List<Lane> {
        if (services.isEmpty()) return emptyList()
        return synchronized(lanesByServices) {
            lanesByServices.getOrPut(services) {
                lanes.mapNotNull { lane ->
                    lane.trips.filter { it.serviceId in services }
                        .takeIf(List<Trip>::isNotEmpty)
                        ?.let { Lane(lane.pattern, it) }
                }
            }
        }
    }

    private fun buildLanes(trips: List<Trip>): List<Lane> = trips
        .groupBy { trip -> trip.stopTimes.map { Triple(it.stopId, it.pickup, it.dropOff) } }
        .flatMap { (key, sameStops) ->
            val pattern = Pattern(
                stops = IntArray(key.size) { indexByStopId.getValue(key[it].first) },
                canBoard = BooleanArray(key.size) { key[it].second != BoardingRule.NONE },
                canAlight = BooleanArray(key.size) { key[it].third != BoardingRule.NONE },
            )
            splitByOvertaking(sameStops).map { Lane(pattern, it) }
        }

    /** Binary search over a lane needs its trips in one order at every stop, so an overtaking trip starts a new lane. */
    private fun splitByOvertaking(trips: List<Trip>): List<List<Trip>> {
        val lanes = ArrayList<MutableList<Trip>>()
        for (trip in trips.sortedWith(compareBy({ it.stopTimes.first().departure }, { it.stopTimes.last().arrival }))) {
            val lane = lanes.firstOrNull { !overtakes(trip, it.last()) }
            if (lane != null) lane += trip else lanes += mutableListOf(trip)
        }
        return lanes
    }

    private fun overtakes(later: Trip, earlier: Trip): Boolean = later.stopTimes.indices.any {
        later.stopTimes[it].arrival < earlier.stopTimes[it].arrival ||
            later.stopTimes[it].departure < earlier.stopTimes[it].departure
    }

    private fun buildChanges(rules: List<TransferRule>): List<List<Change>> {
        val ruleByPair = HashMap<Pair<String, String>, TransferRule>()
        // Rules between stations apply to all their platforms; a rule naming a platform is more specific and wins.
        for (rule in rules.sortedByDescending { listOf(it.fromStopId, it.toStopId).count(::isStation) }) {
            for (from in membersOf(rule.fromStopId)) {
                for (to in membersOf(rule.toStopId)) ruleByPair[from to to] = rule
            }
        }
        return platforms.mapIndexed { toIndex, to ->
            platforms.mapIndexedNotNull { fromIndex, from ->
                val rule = ruleByPair[from.id to to.id]
                val walk = if (fromIndex == toIndex) 0 else walking.secondsBetween(from, to)
                val sameStation = from.parentId != null && from.parentId == to.parentId
                val allowed = when (rule?.kind) {
                    TransferKind.NOT_POSSIBLE -> false
                    null -> sameStation || walk <= walking.maximumWalkSeconds
                    else -> true
                }
                if (!allowed) return@mapIndexedNotNull null
                val total = when {
                    rule?.kind == TransferKind.TIMED -> 0
                    rule?.minimumSeconds != null -> rule.minimumSeconds
                    else -> walk + walking.minimumTransferSeconds
                }
                // The operator's own figure is better evidence than a straight-line estimate.
                Change(fromIndex, minOf(walk, total), total)
            }
        }
    }

    private fun isStation(stopId: String): Boolean = stopsById[stopId]?.isStation == true

    private fun membersOf(stopId: String): Set<String> = place(stopId)?.stopIds.orEmpty()

    internal companion object {
        const val UNREACHABLE = -1
    }
}

/** Getting off at platform [from] and boarding elsewhere takes [totalSeconds], of which [walkSeconds] is walking. */
internal class Change(val from: Int, val walkSeconds: Int, val totalSeconds: Int)

internal class Pattern(val stops: IntArray, val canBoard: BooleanArray, val canAlight: BooleanArray)

/** Trips with the same stops, in an order that holds at every stop. */
internal class Lane(val pattern: Pattern, val trips: List<Trip>)

/** A [lane] on one service date. Times are epoch seconds. */
internal class Run(val lane: Lane, val serviceDate: LocalDate, private val start: Long) {
    val pattern: Pattern get() = lane.pattern

    fun arrival(trip: Int, position: Int): Long = start + lane.trips[trip].stopTimes[position].arrival

    fun departure(trip: Int, position: Int): Long = start + lane.trips[trip].stopTimes[position].departure

    /** Index of the last trip that reaches [position] by [deadline], or -1. */
    fun lastArrivingBy(position: Int, deadline: Long): Int = partition { arrival(it, position) <= deadline } - 1

    /** Index of the first trip that leaves [position] at or after [earliest], or the trip count. */
    fun firstLeavingFrom(position: Int, earliest: Long): Int = partition { departure(it, position) < earliest }

    private inline fun partition(holdsUntil: (Int) -> Boolean): Int {
        var low = 0
        var high = lane.trips.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (holdsUntil(middle)) low = middle + 1 else high = middle
        }
        return low
    }
}
