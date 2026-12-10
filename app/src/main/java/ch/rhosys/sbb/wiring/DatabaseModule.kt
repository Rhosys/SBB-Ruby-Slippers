package ch.rhosys.sbb.wiring

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import ch.rhosys.sbb.data.local.db.ALL_MIGRATIONS
import ch.rhosys.sbb.data.local.db.AppDatabase
import ch.rhosys.sbb.data.local.db.queries.PlaceQueries
import ch.rhosys.sbb.data.local.db.queries.RecurringRouteQueries
import ch.rhosys.sbb.data.local.db.queries.SavedRouteQueries
import ch.rhosys.sbb.data.local.db.queries.TripHistoryQueries
import ch.rhosys.sbb.data.local.repository.RoomPlaceRepository
import ch.rhosys.sbb.data.local.repository.RoomRouteRepository
import ch.rhosys.sbb.domain.PlaceRepository
import ch.rhosys.sbb.domain.RouteRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "sbb_ruby_slippers.db")
            .addMigrations(*ALL_MIGRATIONS)
            // Only wipe on a downgrade (e.g. switching branches locally) — a missing
            // upgrade migration should fail loudly, never silently delete user data.
            .fallbackToDestructiveMigrationOnDowngrade()
            // Android Auto Backup snapshots this .db file as a plain file copy, with no
            // way to flush pending writes first. By default the database keeps recent writes
            // in a separate side file (-wal) that a file-copy backup would miss entirely,
            // so write straight into the one file instead.
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()

    @Provides fun providePlaceQueries(db: AppDatabase): PlaceQueries = db.placeQueries()
    @Provides fun provideSavedRouteQueries(db: AppDatabase): SavedRouteQueries = db.savedRouteQueries()
    @Provides fun provideRecurringRouteQueries(db: AppDatabase): RecurringRouteQueries = db.recurringRouteQueries()
    @Provides fun provideTripHistoryQueries(db: AppDatabase): TripHistoryQueries = db.tripHistoryQueries()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryBindingsModule {
    @Binds @Singleton abstract fun bindPlaceRepository(impl: RoomPlaceRepository): PlaceRepository
    @Binds @Singleton abstract fun bindRouteRepository(impl: RoomRouteRepository): RouteRepository
}
