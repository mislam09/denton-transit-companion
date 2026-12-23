package io.github.mislam09.dentontransit.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SavedDao {
    @Query("SELECT * FROM saved_stops ORDER BY savedAt")
    abstract fun observeStops(): Flow<List<SavedStopEntity>>

    @Upsert
    abstract suspend fun saveStop(stop: SavedStopEntity)

    @Query("DELETE FROM saved_stops WHERE stopId = :stopId")
    abstract suspend fun removeStop(stopId: String)

    /** Pinned routes first, then the ones opened most. */
    @Query("SELECT * FROM route_uses ORDER BY pinned DESC, opens DESC, lastOpenedAt DESC")
    abstract fun observeRoutes(): Flow<List<RouteUseEntity>>

    @Transaction
    open suspend fun countRouteOpen(routeId: String, name: String, at: Long) {
        val use = routeUse(routeId) ?: RouteUseEntity(routeId, name, pinned = false, opens = 0, lastOpenedAt = at)
        upsertRoute(use.copy(name = name, opens = use.opens + 1, lastOpenedAt = at))
    }

    @Query("UPDATE route_uses SET pinned = :pinned WHERE routeId = :routeId")
    abstract suspend fun setRoutePinned(routeId: String, pinned: Boolean)

    @Query("DELETE FROM route_uses WHERE routeId = :routeId")
    abstract suspend fun removeRoute(routeId: String)

    @Query("SELECT * FROM recent_trips ORDER BY lastUsedAt DESC LIMIT :limit")
    abstract fun observeTrips(limit: Int): Flow<List<RecentTripEntity>>

    @Query("SELECT * FROM recent_trips WHERE fromStopId = :fromStopId AND toStopId = :toStopId")
    abstract suspend fun recentTrip(fromStopId: String, toStopId: String): RecentTripEntity?

    /** Keeps the previous arrival time when the new use of the trip had none. */
    @Transaction
    open suspend fun recordTrip(trip: RecentTripEntity) {
        val previous = recentTrip(trip.fromStopId, trip.toStopId)
        upsertTrip(trip.copy(arriveByMinute = trip.arriveByMinute ?: previous?.arriveByMinute))
    }

    @Query("DELETE FROM recent_trips WHERE fromStopId = :fromStopId AND toStopId = :toStopId")
    abstract suspend fun removeTrip(fromStopId: String, toStopId: String)

    @Query("SELECT * FROM route_uses WHERE routeId = :routeId")
    protected abstract suspend fun routeUse(routeId: String): RouteUseEntity?

    @Upsert
    protected abstract suspend fun upsertRoute(use: RouteUseEntity)

    @Upsert
    protected abstract suspend fun upsertTrip(trip: RecentTripEntity)
}
