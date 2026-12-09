package ch.rhosys.sbb.data.local.db.queries

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import ch.rhosys.sbb.data.local.db.entity.TripHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TripHistoryQueries {
    @Query("SELECT * FROM trip_history ORDER BY searchedAtMillis DESC LIMIT 50")
    fun getRecentHistory(): Flow<List<TripHistoryEntity>>

    @Query("SELECT * FROM trip_history WHERE wasLockedIn = 1 ORDER BY departureEpoch DESC, searchedAtMillis DESC")
    fun getLockedInHistory(): Flow<List<TripHistoryEntity>>

    @Query("SELECT * FROM trip_history ORDER BY searchedAtMillis DESC LIMIT :limit")
    suspend fun getRecentHistoryOnce(limit: Int = 20): List<TripHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: TripHistoryEntity): Long

    @Query("UPDATE trip_history SET wasCancelled = 1 WHERE id = :id")
    suspend fun markCancelled(id: Long)

    @Query("DELETE FROM trip_history WHERE id NOT IN (SELECT id FROM trip_history ORDER BY searchedAtMillis DESC LIMIT 200)")
    suspend fun pruneOldEntries()

    @Query("DELETE FROM trip_history WHERE wasLockedIn = 0 AND arrivalEpoch IS NOT NULL AND arrivalEpoch < :nowEpoch")
    suspend fun pruneExpiredBrowsed(nowEpoch: Long)
}
