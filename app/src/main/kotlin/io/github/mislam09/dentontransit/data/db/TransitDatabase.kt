package io.github.mislam09.dentontransit.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    version = 1,
    entities = [
        ScheduleInfoEntity::class,
        StopEntity::class,
        RouteEntity::class,
        TripEntity::class,
        StopTimeEntity::class,
        ServiceEntity::class,
        ServiceExceptionEntity::class,
        TransferEntity::class,
        SavedStopEntity::class,
        RouteUseEntity::class,
        RecentTripEntity::class,
    ],
)
abstract class TransitDatabase : RoomDatabase() {
    abstract fun scheduleDao(): ScheduleDao

    abstract fun savedDao(): SavedDao

    companion object {
        fun open(context: Context): TransitDatabase =
            Room.databaseBuilder(context, TransitDatabase::class.java, "transit.db").build()
    }
}
