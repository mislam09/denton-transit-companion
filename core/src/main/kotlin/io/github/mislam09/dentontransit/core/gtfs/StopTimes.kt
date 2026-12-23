package io.github.mislam09.dentontransit.core.gtfs

import kotlin.math.roundToInt

internal class RawStopTime(
    val sequence: Int,
    val stop: Stop,
    val arrival: Int?,
    val departure: Int?,
    val timepoint: Boolean,
    val pickup: BoardingRule,
    val dropOff: BoardingRule,
)

internal class Frequency(val start: Int, val end: Int, val headway: Int, val exact: Boolean)

/**
 * Orders the rows by sequence and fills blank intermediate times in proportion to the distance travelled.
 * Returns null when the trip cannot be trusted: fewer than two stops, a repeated sequence number, no time at
 * either end, or time running backwards.
 */
internal fun completeStopTimes(rows: List<RawStopTime>): List<StopTime>? {
    val ordered = rows.sortedBy(RawStopTime::sequence)
    if (ordered.size < 2 || ordered.first().arrival == null || ordered.last().arrival == null) return null
    if (ordered.zipWithNext().any { (a, b) -> a.sequence == b.sequence }) return null

    val travelled = ordered.zipWithNext { a, b -> distanceMeters(a.stop, b.stop) }.runningFold(0.0, Double::plus)
    val result = ArrayList<StopTime>(ordered.size)
    var previousTimed = 0
    var previousDeparture = Int.MIN_VALUE
    for ((index, row) in ordered.withIndex()) {
        val arrival: Int
        val departure: Int
        if (row.arrival != null && row.departure != null) {
            arrival = row.arrival
            departure = row.departure
            previousTimed = index
        } else {
            val nextTimed = (index + 1..ordered.lastIndex).first { ordered[it].arrival != null }
            val start = ordered[previousTimed].departure!!
            val end = ordered[nextTimed].arrival!!
            val span = travelled[nextTimed] - travelled[previousTimed]
            val share = if (span > 0) {
                (travelled[index] - travelled[previousTimed]) / span
            } else {
                (index - previousTimed).toDouble() / (nextTimed - previousTimed)
            }
            arrival = start + ((end - start) * share).roundToInt()
            departure = arrival
        }
        if (arrival < previousDeparture || departure < arrival) return null
        previousDeparture = departure
        result += StopTime(
            stopId = row.stop.id,
            arrival = arrival,
            departure = departure,
            approximate = row.arrival == null || !row.timepoint,
            pickup = row.pickup,
            dropOff = row.dropOff,
        )
    }
    return result
}

/** Turns a headway-based trip into one trip per departure. Without exact_times the departures are approximate. */
internal fun expandFrequencies(template: Trip, frequencies: List<Frequency>): List<Trip> =
    frequencies.flatMap { frequency ->
        (frequency.start until frequency.end step frequency.headway).map { start ->
            val shift = start - template.stopTimes.first().departure
            template.copy(
                id = "${template.id}@$start",
                stopTimes = template.stopTimes.map {
                    it.copy(
                        arrival = it.arrival + shift,
                        departure = it.departure + shift,
                        approximate = it.approximate || !frequency.exact,
                    )
                },
            )
        }
    }
