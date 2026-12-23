package io.github.mislam09.dentontransit.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import io.github.mislam09.dentontransit.core.gtfs.TransferKind
import io.github.mislam09.dentontransit.core.gtfs.WheelchairAccess

/*
 * The imported schedule. An import replaces every row of these tables in one transaction. The importer has already
 * checked all references, so there are no foreign keys. Dates are epoch days and times are seconds of the service day.
 */

/** The single row that describes the stored schedule. No row means nothing has been imported yet. */
@Entity(tableName = "schedule_info")
data class ScheduleInfoEntity(
    val agencyName: String,
    val agencyUrl: String?,
    val agencyPhone: String?,
    val zoneId: String,
    val version: String?,
    val firstDate: Long,
    val lastDate: Long,
    val latestStopTime: Int,
    val tripCount: Int,
    val etag: String?,
    val lastModified: String?,
    val importedAt: Long,
    val checkedAt: Long,
    @PrimaryKey val id: Int = 1,
)

/**
 * The single row that describes a schedule that is on this phone but does not start yet. The feed itself is kept as a
 * file, and becomes the stored schedule on [startsOn].
 */
@Entity(tableName = "next_schedule")
data class NextScheduleEntity(
    val startsOn: Long,
    val etag: String?,
    val lastModified: String?,
    @PrimaryKey val id: Int = 1,
)

@Entity(tableName = "stops", indices = [Index("parentId")])
data class StopEntity(
    @PrimaryKey val id: String,
    val name: String,
    val code: String?,
    val description: String?,
    val latitude: Double,
    val longitude: Double,
    val isStation: Boolean,
    val parentId: String?,
    val wheelchair: WheelchairAccess,
)

@Entity(tableName = "routes")
data class RouteEntity(
    @PrimaryKey val id: String,
    val code: String,
    val lineName: String?,
    val firstTerminus: String?,
    val secondTerminus: String?,
    val color: Int?,
)

@Entity(tableName = "trips", indices = [Index("id", unique = true), Index("routeId", "directionId")])
data class TripEntity(
    /** A compact key for [StopTimeEntity]; GTFS trip ids are long strings. Changes with every import. */
    @PrimaryKey val number: Int,
    val id: String,
    val routeId: String,
    val serviceId: String,
    val directionId: Int,
    val headsign: String?,
    val destination: String,
)

@Entity(tableName = "stop_times", primaryKeys = ["tripNumber", "position"], indices = [Index("stopId", "departure")])
data class StopTimeEntity(
    val tripNumber: Int,
    val position: Int,
    val stopId: String,
    val arrival: Int,
    val departure: Int,
    val approximate: Boolean,
    val pickup: BoardingRule,
    val dropOff: BoardingRule,
    /** False at the last stop and where the trip only sets down. */
    val canBoard: Boolean,
)

@Entity(tableName = "services")
data class ServiceEntity(
    @PrimaryKey val id: String,
    /** Bit 0 is Monday. */
    val days: Int,
    val firstDate: Long?,
    val lastDate: Long?,
)

@Entity(tableName = "service_exceptions", primaryKeys = ["serviceId", "date"])
data class ServiceExceptionEntity(val serviceId: String, val date: Long, val added: Boolean)

@Entity(tableName = "transfers", primaryKeys = ["fromStopId", "toStopId"])
data class TransferEntity(
    val fromStopId: String,
    val toStopId: String,
    val kind: TransferKind,
    val minimumSeconds: Int?,
)
