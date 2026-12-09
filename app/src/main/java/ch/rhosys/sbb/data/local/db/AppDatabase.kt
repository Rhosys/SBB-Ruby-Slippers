package ch.rhosys.sbb.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import ch.rhosys.sbb.data.local.db.queries.PlaceQueries
import ch.rhosys.sbb.data.local.db.queries.RecurringRouteQueries
import ch.rhosys.sbb.data.local.db.queries.SavedRouteQueries
import ch.rhosys.sbb.data.local.db.queries.TripHistoryQueries
import ch.rhosys.sbb.data.local.db.entity.PlaceEntity
import ch.rhosys.sbb.data.local.db.entity.RecurringRouteEntity
import ch.rhosys.sbb.data.local.db.entity.SavedRouteEntity
import ch.rhosys.sbb.data.local.db.entity.TripHistoryEntity

@Database(
    entities = [
        PlaceEntity::class,
        SavedRouteEntity::class,
        RecurringRouteEntity::class,
        TripHistoryEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun placeQueries(): PlaceQueries
    abstract fun savedRouteQueries(): SavedRouteQueries
    abstract fun recurringRouteQueries(): RecurringRouteQueries
    abstract fun tripHistoryQueries(): TripHistoryQueries
}
