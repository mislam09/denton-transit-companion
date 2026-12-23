package io.github.mislam09.dentontransit.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/*
 * What the user has saved. An import only changes an id here to follow a stop or route that got another one. Each row
 * keeps the name it was saved under, so that it can still be shown when a later schedule lacks the stop or route.
 */

@Entity(tableName = "saved_stops")
data class SavedStopEntity(@PrimaryKey val stopId: String, val name: String, val savedAt: Long)

@Entity(tableName = "route_uses")
data class RouteUseEntity(
    @PrimaryKey val routeId: String,
    val name: String,
    val pinned: Boolean,
    val opens: Int,
    val lastOpenedAt: Long,
)

/** A pair of places the user has planned between, with the arrival time last asked for. */
@Entity(tableName = "recent_trips", primaryKeys = ["fromStopId", "toStopId"])
data class RecentTripEntity(
    val fromStopId: String,
    val toStopId: String,
    val fromName: String,
    val toName: String,
    val arriveByMinute: Int?,
    val lastUsedAt: Long,
)
