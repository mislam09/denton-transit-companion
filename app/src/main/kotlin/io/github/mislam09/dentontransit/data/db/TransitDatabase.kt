package io.github.mislam09.dentontransit.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec

@Database(
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2, spec = TransitDatabase.WithoutRailFlag::class)],
    entities = [
        ScheduleInfoEntity::class,
        NextScheduleEntity::class,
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

    @DeleteColumn(tableName = "routes", columnName = "isRail")
    class WithoutRailFlag : AutoMigrationSpec

    companion object {
        fun open(context: Context): TransitDatabase =
            Room.databaseBuilder(context, TransitDatabase::class.java, "transit.db").build()
    }
}
