package io.github.mislam09.dentontransit.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.mislam09.dentontransit.core.gtfs.BoardingRule
import kotlinx.coroutines.flow.Flow

data class DepartureRow(
    val tripId: String,
    val routeId: String,
    val destination: String,
    val headsign: String?,
    val stopId: String,
    val departure: Int,
    val approximate: Boolean,
    val pickup: BoardingRule,
)

data class StopRouteRow(val stopId: String, val routeId: String)

@Dao
abstract class ScheduleDao {
    @Query("SELECT * FROM schedule_info")
    abstract fun observeInfo(): Flow<ScheduleInfoEntity?>

    @Query("SELECT * FROM schedule_info")
    abstract suspend fun info(): ScheduleInfoEntity?

    @Query("UPDATE schedule_info SET checkedAt = :checkedAt")
    abstract suspend fun markChecked(checkedAt: Long)

    @Query("SELECT * FROM next_schedule")
    abstract fun observeNext(): Flow<NextScheduleEntity?>

    @Query("SELECT * FROM next_schedule")
    abstract suspend fun next(): NextScheduleEntity?

    @Upsert
    abstract suspend fun setNext(next: NextScheduleEntity)

    @Query("DELETE FROM next_schedule")
    abstract suspend fun clearNext()

    @Query("SELECT * FROM stops")
    abstract suspend fun stops(): List<StopEntity>

    @Query("SELECT * FROM routes")
    abstract suspend fun routes(): List<RouteEntity>

    @Query("SELECT * FROM services")
    abstract suspend fun services(): List<ServiceEntity>

    @Query("SELECT * FROM service_exceptions")
    abstract suspend fun serviceExceptions(): List<ServiceExceptionEntity>

    @Query("SELECT * FROM transfers")
    abstract suspend fun transfers(): List<TransferEntity>

    @Query("SELECT * FROM trips ORDER BY number")
    abstract suspend fun trips(): List<TripEntity>

    @Query("SELECT * FROM stop_times ORDER BY tripNumber, position")
    abstract suspend fun stopTimes(): List<StopTimeEntity>

    @Query(
        """
        SELECT DISTINCT stop_times.stopId, trips.routeId
        FROM stop_times JOIN trips ON trips.number = stop_times.tripNumber
        """,
    )
    abstract suspend fun stopRoutes(): List<StopRouteRow>

    @Query(
        """
        SELECT trips.id AS tripId, trips.routeId, trips.destination, trips.headsign,
            stop_times.stopId, stop_times.departure, stop_times.approximate, stop_times.pickup
        FROM stop_times JOIN trips ON trips.number = stop_times.tripNumber
        WHERE stop_times.stopId IN (:stopIds)
            AND stop_times.departure >= :fromSecond AND stop_times.departure < :untilSecond
            AND stop_times.canBoard AND trips.serviceId IN (:serviceIds)
        ORDER BY stop_times.departure
        """,
    )
    abstract suspend fun departures(
        stopIds: Collection<String>,
        serviceIds: Collection<String>,
        fromSecond: Int,
        untilSecond: Int,
    ): List<DepartureRow>

    @Query(
        """
        SELECT DISTINCT trips.serviceId
        FROM stop_times JOIN trips ON trips.number = stop_times.tripNumber
        WHERE stop_times.stopId IN (:stopIds) AND stop_times.canBoard
        """,
    )
    abstract suspend fun servicesAt(stopIds: Collection<String>): List<String>

    @Query("SELECT * FROM trips WHERE id = :tripId")
    abstract suspend fun trip(tripId: String): TripEntity?

    @Query("SELECT * FROM trips WHERE routeId = :routeId")
    abstract suspend fun tripsOnRoute(routeId: String): List<TripEntity>

    @Query("SELECT * FROM stop_times WHERE tripNumber = :tripNumber ORDER BY position")
    abstract suspend fun stopTimesOf(tripNumber: Int): List<StopTimeEntity>

    @Query(
        """
        SELECT stop_times.* FROM trips JOIN stop_times ON stop_times.tripNumber = trips.number
        WHERE trips.routeId = :routeId ORDER BY stop_times.tripNumber, stop_times.position
        """,
    )
    abstract suspend fun stopTimesOnRoute(routeId: String): List<StopTimeEntity>

    /** Replaces the whole schedule, and forgets the next one. If anything fails, the previous schedule is left as it was. */
    @Transaction
    open suspend fun replaceSchedule(rows: ScheduleRows) {
        clearNext()
        clearInfo()
        clearStops()
        clearRoutes()
        clearTrips()
        clearStopTimes()
        clearServices()
        clearServiceExceptions()
        clearTransfers()
        insertStops(rows.stops)
        insertRoutes(rows.routes)
        insertServices(rows.services)
        insertServiceExceptions(rows.serviceExceptions)
        insertTransfers(rows.transfers)
        insertTrips(rows.trips)
        rows.stopTimes.chunked(INSERT_CHUNK).forEach { insertStopTimes(it) }
        insertInfo(rows.info)
        relinkSavedStops()
        relinkRouteUses()
        relinkTripStarts()
        relinkTripEnds()
    }

    /** A new feed can give a stop another id. Follow it when exactly one stop still has the saved name. */
    @Query(
        """
        UPDATE OR IGNORE saved_stops SET stopId = (SELECT id FROM stops WHERE stops.name = saved_stops.name)
        WHERE stopId NOT IN (SELECT id FROM stops)
            AND (SELECT COUNT(*) FROM stops WHERE stops.name = saved_stops.name) = 1
        """,
    )
    protected abstract suspend fun relinkSavedStops()

    @Query(
        """
        UPDATE OR IGNORE route_uses SET routeId = (SELECT id FROM routes WHERE routes.code = route_uses.name)
        WHERE routeId NOT IN (SELECT id FROM routes)
            AND (SELECT COUNT(*) FROM routes WHERE routes.code = route_uses.name) = 1
        """,
    )
    protected abstract suspend fun relinkRouteUses()

    @Query(
        """
        UPDATE OR IGNORE recent_trips SET fromStopId = (SELECT id FROM stops WHERE stops.name = recent_trips.fromName)
        WHERE fromStopId NOT IN (SELECT id FROM stops)
            AND (SELECT COUNT(*) FROM stops WHERE stops.name = recent_trips.fromName) = 1
        """,
    )
    protected abstract suspend fun relinkTripStarts()

    @Query(
        """
        UPDATE OR IGNORE recent_trips SET toStopId = (SELECT id FROM stops WHERE stops.name = recent_trips.toName)
        WHERE toStopId NOT IN (SELECT id FROM stops)
            AND (SELECT COUNT(*) FROM stops WHERE stops.name = recent_trips.toName) = 1
        """,
    )
    protected abstract suspend fun relinkTripEnds()

    @Insert protected abstract suspend fun insertInfo(info: ScheduleInfoEntity)
    @Insert protected abstract suspend fun insertStops(stops: List<StopEntity>)
    @Insert protected abstract suspend fun insertRoutes(routes: List<RouteEntity>)
    @Insert protected abstract suspend fun insertTrips(trips: List<TripEntity>)
    @Insert protected abstract suspend fun insertStopTimes(stopTimes: List<StopTimeEntity>)
    @Insert protected abstract suspend fun insertServices(services: List<ServiceEntity>)
    @Insert protected abstract suspend fun insertServiceExceptions(exceptions: List<ServiceExceptionEntity>)
    @Insert protected abstract suspend fun insertTransfers(transfers: List<TransferEntity>)

    @Query("DELETE FROM schedule_info") protected abstract suspend fun clearInfo()
    @Query("DELETE FROM stops") protected abstract suspend fun clearStops()
    @Query("DELETE FROM routes") protected abstract suspend fun clearRoutes()
    @Query("DELETE FROM trips") protected abstract suspend fun clearTrips()
    @Query("DELETE FROM stop_times") protected abstract suspend fun clearStopTimes()
    @Query("DELETE FROM services") protected abstract suspend fun clearServices()
    @Query("DELETE FROM service_exceptions") protected abstract suspend fun clearServiceExceptions()
    @Query("DELETE FROM transfers") protected abstract suspend fun clearTransfers()

    private companion object {
        const val INSERT_CHUNK = 5_000
    }
}

class ScheduleRows(
    val info: ScheduleInfoEntity,
    val stops: List<StopEntity>,
    val routes: List<RouteEntity>,
    val trips: List<TripEntity>,
    val stopTimes: List<StopTimeEntity>,
    val services: List<ServiceEntity>,
    val serviceExceptions: List<ServiceExceptionEntity>,
    val transfers: List<TransferEntity>,
)
