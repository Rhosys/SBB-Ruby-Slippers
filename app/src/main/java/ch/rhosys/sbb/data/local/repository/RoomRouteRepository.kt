package ch.rhosys.sbb.data.local.repository

import ch.rhosys.sbb.data.local.db.queries.RecurringRouteQueries
import ch.rhosys.sbb.data.local.db.queries.SavedRouteQueries
import ch.rhosys.sbb.data.local.db.queries.TripHistoryQueries
import ch.rhosys.sbb.data.local.db.entity.SavedRouteEntity
import ch.rhosys.sbb.data.local.db.entity.TripHistoryEntity
import ch.rhosys.sbb.data.local.db.entity.toEntity
import ch.rhosys.sbb.data.local.db.entity.toStoredConnectionOrNull
import ch.rhosys.sbb.data.local.db.entity.toStoredJson
import ch.rhosys.sbb.domain.RouteRepository
import ch.rhosys.sbb.domain.model.Connection
import ch.rhosys.sbb.domain.model.RecurringRoute
import ch.rhosys.sbb.domain.model.SavedRoute
import ch.rhosys.sbb.domain.model.TripHistoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject

class RoomRouteRepository @Inject constructor(
    private val savedRouteQueries: SavedRouteQueries,
    private val recurringRouteQueries: RecurringRouteQueries,
    private val tripHistoryQueries: TripHistoryQueries,
) : RouteRepository {

    override fun getSavedRoutes(): Flow<List<SavedRoute>> =
        savedRouteQueries.getAllSavedRoutes().map { list -> list.map { it.toDomain() } }

    override fun getRecurringRoutes(): Flow<List<RecurringRoute>> =
        recurringRouteQueries.getAllRecurringRoutes().map { list -> list.map { it.toDomain() } }

    override fun getLockedInTripHistory(): Flow<List<TripHistoryItem>> =
        tripHistoryQueries.getLockedInHistory().map { list -> list.map { it.toDomain() } }

    override suspend fun insertSavedRoute(route: SavedRoute): Long =
        savedRouteQueries.insert(route.toEntity())

    override suspend fun updateSavedRoute(route: SavedRoute) =
        savedRouteQueries.update(route.toEntity())

    override suspend fun deleteSavedRoute(id: Long) =
        savedRouteQueries.deleteById(id)

    override suspend fun insertRecurringRoute(route: RecurringRoute): Long =
        recurringRouteQueries.insert(route.toEntity())

    override suspend fun updateRecurringRoute(route: RecurringRoute) =
        recurringRouteQueries.update(route.toEntity())

    override suspend fun deleteRecurringRoute(id: Long) =
        recurringRouteQueries.deleteById(id)

    override suspend fun saveOrUpdateCalendarRoute(
        calendarEventId: Long,
        destinationName: String,
        destinationLat: Double,
        destinationLng: Double,
        scheduledAtMillis: Long,
        label: String?,
    ) {
        val existing = savedRouteQueries.getByCalendarEventId(calendarEventId)
        val entity = SavedRouteEntity(
            id = existing?.id ?: 0,
            label = label,
            destinationName = destinationName,
            destinationLat = destinationLat,
            destinationLng = destinationLng,
            scheduledAtMillis = scheduledAtMillis,
            calendarEventId = calendarEventId,
            isCalendarLinked = true,
            createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis(),
        )
        savedRouteQueries.insert(entity)
    }

    override suspend fun pruneStaleCalendarRoutes(activeEventIds: Set<Long>) {
        if (activeEventIds.isEmpty()) return
        savedRouteQueries.deleteStaleCalendarRoutes(activeEventIds.toList())
    }

    override suspend fun recordSearch(
        fromName: String,
        toName: String,
        toLat: Double,
        toLng: Double,
        wasLockedIn: Boolean,
        departureEpoch: Long?,
        arrivalEpoch: Long?,
        connection: Connection?,
    ): Long {
        val id = tripHistoryQueries.insert(
            TripHistoryEntity(
                fromName = fromName,
                toName = toName,
                toLat = toLat,
                toLng = toLng,
                wasLockedIn = wasLockedIn,
                departureEpoch = departureEpoch,
                arrivalEpoch = arrivalEpoch,
                connectionJson = connection?.toStoredJson(),
            )
        )
        tripHistoryQueries.pruneOldEntries()
        return id
    }

    override suspend fun markTripCancelled(id: Long) =
        tripHistoryQueries.markCancelled(id)

    override suspend fun getRecentSearches(limit: Int): List<TripHistoryItem> =
        tripHistoryQueries.getRecentHistoryOnce(limit).map { it.toDomain() }

    override suspend fun pruneExpiredBrowsedTrips() {
        tripHistoryQueries.pruneExpiredBrowsed(Instant.now().epochSecond)
    }
}

private fun TripHistoryEntity.toDomain() = TripHistoryItem(
    id = id,
    fromName = fromName,
    toName = toName,
    searchedAtMillis = searchedAtMillis,
    wasLockedIn = wasLockedIn,
    wasCancelled = wasCancelled,
    departureEpoch = departureEpoch,
    arrivalEpoch = arrivalEpoch,
    connection = connectionJson?.toStoredConnectionOrNull(),
)
