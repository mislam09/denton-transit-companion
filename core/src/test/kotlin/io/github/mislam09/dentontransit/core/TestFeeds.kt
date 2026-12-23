package io.github.mislam09.dentontransit.core

import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.FeedInfo
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.GtfsReader
import io.github.mislam09.dentontransit.core.gtfs.Route
import io.github.mislam09.dentontransit.core.gtfs.Service
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.gtfs.StopTime
import io.github.mislam09.dentontransit.core.gtfs.TransferRule
import io.github.mislam09.dentontransit.core.gtfs.Trip
import io.github.mislam09.dentontransit.core.gtfs.WheelchairAccess
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

val CENTRAL: ZoneId = ZoneId.of("America/Chicago")

fun central(text: String): Instant = LocalDateTime.parse(text).atZone(CENTRAL).toInstant()

/** The published DCTA schedule of 17 December 2026. See the README beside the file. */
object DctaSnapshot {
    val file = File(checkNotNull(javaClass.getResource("/dcta-gtfs-2026-12-17.zip")).toURI())
    val result by lazy { GtfsReader.read(file) }
    val feed get() = result.feed
}

fun seconds(clock: String): Int {
    val (hours, minutes) = clock.split(':').map(String::toInt)
    return hours * 3600 + minutes * 60
}

/** A stop placed [metersEast] and [metersNorth] of a fixed point in Denton. */
fun stop(
    id: String,
    metersEast: Double = 0.0,
    metersNorth: Double = 0.0,
    parent: String? = null,
    isStation: Boolean = false,
) = Stop(
    id = id,
    name = "Stop $id",
    code = null,
    description = null,
    latitude = 33.21 + metersNorth / 111_195.0,
    longitude = -97.14 + metersEast / 93_040.0,
    isStation = isStation,
    parentId = parent,
    wheelchair = WheelchairAccess.UNKNOWN,
)

fun call(
    stop: String,
    arrival: String,
    departure: String = arrival,
    pickup: BoardingRule = BoardingRule.REGULAR,
    dropOff: BoardingRule = BoardingRule.REGULAR,
) = StopTime(stop, seconds(arrival), seconds(departure), approximate = false, pickup, dropOff)

fun trip(id: String, vararg calls: StopTime, service: String = "daily", route: String = "r") =
    Trip(id, route, service, directionId = 0, headsign = null, stopTimes = calls.toList())

fun service(
    id: String = "daily",
    first: String = "2027-01-01",
    last: String = "2027-12-31",
    days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    added: Set<String> = emptySet(),
    removed: Set<String> = emptySet(),
) = Service(
    id, days, LocalDate.parse(first), LocalDate.parse(last),
    added.mapTo(mutableSetOf(), LocalDate::parse), removed.mapTo(mutableSetOf(), LocalDate::parse),
)

fun feedOf(
    stops: List<Stop>,
    trips: List<Trip>,
    services: List<Service> = listOf(service()),
    transfers: List<TransferRule> = emptyList(),
) = GtfsFeed(
    info = FeedInfo(
        "Test agency", null, null, CENTRAL, "test",
        services.minOf { it.firstDate!! }, services.maxOf { it.lastDate!! },
    ),
    stops = stops,
    routes = trips.map(Trip::routeId).distinct().map { Route(it, it, null, isRail = false, color = null) },
    services = services,
    trips = trips,
    transfers = transfers,
)
