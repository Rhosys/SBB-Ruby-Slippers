package ch.rhosys.sbb.data.local.repository

import ch.rhosys.sbb.data.local.db.queries.PlaceQueries
import ch.rhosys.sbb.data.local.db.entity.PlaceEntity
import ch.rhosys.sbb.data.local.db.entity.toEntity
import ch.rhosys.sbb.domain.PlaceRepository
import ch.rhosys.sbb.domain.model.Place
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class RoomPlaceRepository @Inject constructor(
    private val dao: PlaceQueries,
) : PlaceRepository {

    override fun getPlaces(): Flow<List<Place>> =
        dao.getAllPlaces().map { list -> list.map { it.toDomain() } }

    override suspend fun saveOrUpdatePlace(
        name: String,
        lat: Double,
        lng: Double,
        sortOrder: Int,
        label: String?,
        photoLocation: String?,
        gridX: Int,
        gridY: Int,
        gridWidth: Int,
        gridHeight: Int,
    ): Long = dao.insert(
        PlaceEntity(
            name = name,
            lat = lat,
            lng = lng,
            sortOrder = sortOrder,
            label = label,
            photoLocation = photoLocation,
            gridX = gridX,
            gridY = gridY,
            gridWidth = gridWidth,
            gridHeight = gridHeight,
        )
    )

    override suspend fun updatePlace(place: Place) = dao.update(place.toEntity())

    override suspend fun deletePlace(id: Long) = dao.deleteById(id)
}
