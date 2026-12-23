package io.github.mislam09.dentontransit.core.gtfs

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/** A validated GTFS schedule. Every id a record refers to is present. */
data class GtfsFeed(
    val info: FeedInfo,
    val stops: List<Stop>,
    val routes: List<Route>,
    val services: List<Service>,
    val trips: List<Trip>,
    val transfers: List<TransferRule>,
)

data class FeedInfo(
    val agencyName: String,
    val agencyUrl: String?,
    val agencyPhone: String?,
    val zone: ZoneId,
    val version: String?,
    val firstDate: LocalDate,
    val lastDate: LocalDate,
)

data class Stop(
    val id: String,
    val name: String,
    val code: String?,
    val description: String?,
    val latitude: Double,
    val longitude: Double,
    val isStation: Boolean,
    val parentId: String?,
    val wheelchair: WheelchairAccess,
)

enum class WheelchairAccess { UNKNOWN, ACCESSIBLE, NOT_ACCESSIBLE }

data class Route(
    val id: String,
    val shortName: String?,
    val longName: String?,
    val color: Int?,
)

data class Service(
    val id: String,
    val days: Set<DayOfWeek>,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    val addedDates: Set<LocalDate>,
    val removedDates: Set<LocalDate>,
) {
    fun runsOn(date: LocalDate): Boolean = when {
        date in removedDates -> false
        date in addedDates -> true
        firstDate == null || lastDate == null -> false
        else -> date in firstDate..lastDate && date.dayOfWeek in days
    }

    /** Whether there is any date at all on which this runs. */
    fun everRuns(): Boolean = addedDates.any(::runsOn) ||
        (firstDate != null && lastDate != null && days.isNotEmpty() &&
            generateSequence(firstDate) { it.plusDays(1) }.takeWhile { it <= lastDate }.any(::runsOn))
}

data class Trip(
    val id: String,
    val routeId: String,
    val serviceId: String,
    val directionId: Int,
    val headsign: String?,
    val stopTimes: List<StopTime>,
)

/**
 * Times are seconds from the start of the service day and pass 86,400 for trips that run after midnight.
 * [approximate] marks times the operator does not hold the vehicle to, and times filled in between two of those.
 */
data class StopTime(
    val stopId: String,
    val arrival: Int,
    val departure: Int,
    val approximate: Boolean,
    val pickup: BoardingRule,
    val dropOff: BoardingRule,
)

enum class BoardingRule { REGULAR, NONE, BY_ARRANGEMENT }

/** A stop or station pair from transfers.txt. */
data class TransferRule(
    val fromStopId: String,
    val toStopId: String,
    val kind: TransferKind,
    val minimumSeconds: Int?,
)

enum class TransferKind { RECOMMENDED, TIMED, MINIMUM_TIME, NOT_POSSIBLE }
