package io.github.mislam09.dentontransit.data

import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.GtfsFeed
import io.github.mislam09.dentontransit.core.gtfs.Service
import io.github.mislam09.dentontransit.core.gtfs.Stop
import io.github.mislam09.dentontransit.core.gtfs.StopTime
import io.github.mislam09.dentontransit.core.gtfs.TransferRule
import io.github.mislam09.dentontransit.core.gtfs.Trip
import io.github.mislam09.dentontransit.core.schedule.RouteNames
import io.github.mislam09.dentontransit.data.db.RouteEntity
import io.github.mislam09.dentontransit.data.db.ScheduleInfoEntity
import io.github.mislam09.dentontransit.data.db.ScheduleRows
import io.github.mislam09.dentontransit.data.db.ServiceEntity
import io.github.mislam09.dentontransit.data.db.ServiceExceptionEntity
import io.github.mislam09.dentontransit.data.db.StopEntity
import io.github.mislam09.dentontransit.data.db.StopTimeEntity
import io.github.mislam09.dentontransit.data.db.TransferEntity
import io.github.mislam09.dentontransit.data.db.TripEntity
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

internal fun GtfsFeed.toRows(
    validators: FeedValidators,
    importedAt: Instant,
    checkedAt: Instant = importedAt,
): ScheduleRows {
    val names = RouteNames(this)
    return ScheduleRows(
        info = ScheduleInfoEntity(
            agencyName = info.agencyName,
            agencyUrl = info.agencyUrl,
            agencyPhone = info.agencyPhone,
            zoneId = info.zone.id,
            version = info.version,
            firstDate = info.firstDate.toEpochDay(),
            lastDate = info.lastDate.toEpochDay(),
            latestStopTime = trips.maxOf { it.stopTimes.last().departure },
            tripCount = trips.size,
            etag = validators.etag,
            lastModified = validators.lastModified,
            importedAt = importedAt.toEpochMilli(),
            checkedAt = checkedAt.toEpochMilli(),
        ),
        stops = stops.map {
            StopEntity(
                it.id, it.name, it.code, it.description, it.latitude, it.longitude, it.isStation, it.parentId,
                it.wheelchair,
            )
        },
        routes = routes.map { route ->
            val name = names.nameOf(route)
            RouteEntity(
                route.id, name.code, name.lineName, name.termini.getOrNull(0), name.termini.getOrNull(1), route.color,
            )
        },
        trips = trips.mapIndexed { number, trip ->
            TripEntity(
                number, trip.id, trip.routeId, trip.serviceId, trip.directionId, trip.headsign, names.destination(trip),
            )
        },
        stopTimes = trips.flatMapIndexed { number, trip ->
            trip.stopTimes.mapIndexed { position, it ->
                StopTimeEntity(
                    number, position, it.stopId, it.arrival, it.departure, it.approximate, it.pickup, it.dropOff,
                    canBoard = position < trip.stopTimes.lastIndex && it.pickup != BoardingRule.NONE,
                )
            }
        },
        services = services.map { service ->
            ServiceEntity(
                service.id, service.days.fold(0) { bits, day -> bits or day.bit },
                service.firstDate?.toEpochDay(), service.lastDate?.toEpochDay(),
            )
        },
        serviceExceptions = services.flatMap { service ->
            service.addedDates.map { ServiceExceptionEntity(service.id, it.toEpochDay(), added = true) } +
                (service.removedDates - service.addedDates)
                    .map { ServiceExceptionEntity(service.id, it.toEpochDay(), added = false) }
        },
        transfers = transfers.distinctBy { it.fromStopId to it.toStopId }
            .map { TransferEntity(it.fromStopId, it.toStopId, it.kind, it.minimumSeconds) },
    )
}

internal fun StopEntity.toStop() =
    Stop(id, name, code, description, latitude, longitude, isStation, parentId, wheelchair)

internal fun ServiceEntity.toService(exceptions: List<ServiceExceptionEntity>): Service {
    val (added, removed) = exceptions.partition(ServiceExceptionEntity::added)
    return Service(
        id = id,
        days = DayOfWeek.entries.filterTo(mutableSetOf()) { days and it.bit != 0 },
        firstDate = firstDate?.let(LocalDate::ofEpochDay),
        lastDate = lastDate?.let(LocalDate::ofEpochDay),
        addedDates = added.mapTo(mutableSetOf()) { LocalDate.ofEpochDay(it.date) },
        removedDates = removed.mapTo(mutableSetOf()) { LocalDate.ofEpochDay(it.date) },
    )
}

internal fun StopTimeEntity.toStopTime() = StopTime(stopId, arrival, departure, approximate, pickup, dropOff)

internal fun TripEntity.toTrip(stopTimes: List<StopTimeEntity>) =
    Trip(id, routeId, serviceId, directionId, headsign, stopTimes.map(StopTimeEntity::toStopTime))

internal fun TransferEntity.toRule() = TransferRule(fromStopId, toStopId, kind, minimumSeconds)

private val DayOfWeek.bit: Int get() = 1 shl ordinal
