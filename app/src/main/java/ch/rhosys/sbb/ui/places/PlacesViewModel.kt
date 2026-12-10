package ch.rhosys.sbb.ui.places

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rhosys.sbb.data.local.photo.PlacePhotoStore
import ch.rhosys.sbb.data.local.routing.LocalTransportRepository
import ch.rhosys.sbb.domain.PlaceRepository
import ch.rhosys.sbb.domain.TransportRepository
import ch.rhosys.sbb.domain.model.Place
import ch.rhosys.sbb.ui.common.findFreeGridSlot
import ch.rhosys.sbb.ui.common.rectOverlapsAnyPlace
import ch.rhosys.sbb.util.lowercaseAscii
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeEditUiState(
    val places: List<Place> = emptyList(),
    val addQuery: String = "",
    val addLabel: String = "",
    val addPhotoLocation: String? = null,
    val addSuggestions: List<SuggestionItem> = emptyList(),
    val isAddSuggesting: Boolean = false,
    val showAddDialog: Boolean = false,
    val selectedSuggestion: SuggestionItem? = null,
    val addError: String? = null,
    val editingPlace: Place? = null,
    val editLabel: String = "",
    val editPhotoLocation: String? = null,
    val showDeleteConfirm: Boolean = false,
)

data class SuggestionItem(
    val name: String,
    val lat: Double,
    val lng: Double,
)

@HiltViewModel
class HomeEditViewModel @Inject constructor(
    private val placeRepository: PlaceRepository,
    private val transportRepository: TransportRepository,
    private val localRouter: LocalTransportRepository,
    private val photoStore: PlacePhotoStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeEditUiState())
    val uiState: StateFlow<HomeEditUiState> = _uiState

    private var suggestTask: Job? = null
    private var localSuggestTask: Job? = null

    init {
        viewModelScope.launch {
            placeRepository.getPlaces().collect { places ->
                _uiState.value = _uiState.value.copy(places = places)
            }
        }
    }

    fun onTileTap(place: Place) {
        _uiState.value = _uiState.value.copy(
            editingPlace = place,
            editLabel = place.label ?: "",
            editPhotoLocation = place.photoLocation,
        )
    }

    fun onEditLabelChanged(label: String) {
        _uiState.value = _uiState.value.copy(editLabel = label)
    }

    // A picked photo is copied into app storage immediately (see PlacePhotoStore) so it
    // survives Android Auto Backup, but that means the copy sitting in editPhotoLocation is
    // only "real" once confirmEdit() actually saves it — replacing or cancelling has to
    // clean up whichever copy never got attached to the place, without ever touching the
    // place's still-current saved photo.
    fun onEditPhotoSelected(pickedPhoto: Uri?) {
        val original = _uiState.value.editingPlace?.photoLocation
        val uncommittedPrevious = _uiState.value.editPhotoLocation.takeIf { it != original }
        if (pickedPhoto == null) {
            _uiState.value = _uiState.value.copy(editPhotoLocation = null)
            viewModelScope.launch { photoStore.delete(uncommittedPrevious) }
            return
        }
        viewModelScope.launch {
            val storedPhoto = photoStore.copyToLocalStorage(pickedPhoto)
            _uiState.value = _uiState.value.copy(editPhotoLocation = storedPhoto)
            photoStore.delete(uncommittedPrevious)
        }
    }

    fun confirmEdit() {
        val place = _uiState.value.editingPlace ?: return
        val finalPhotoLocation = _uiState.value.editPhotoLocation
        viewModelScope.launch {
            placeRepository.updatePlace(
                place.copy(
                    label = _uiState.value.editLabel.takeIf { it.isNotBlank() },
                    photoLocation = finalPhotoLocation,
                )
            )
            if (finalPhotoLocation != place.photoLocation) photoStore.delete(place.photoLocation)
        }
        clearEditDialogState()
    }

    fun dismissEditDialog() {
        val original = _uiState.value.editingPlace?.photoLocation
        val uncommitted = _uiState.value.editPhotoLocation.takeIf { it != original }
        if (uncommitted != null) {
            viewModelScope.launch { photoStore.delete(uncommitted) }
        }
        clearEditDialogState()
    }

    private fun clearEditDialogState() {
        _uiState.value = _uiState.value.copy(
            editingPlace = null,
            editLabel = "",
            editPhotoLocation = null,
            showDeleteConfirm = false,
        )
    }

    fun requestDeleteConfirm() {
        _uiState.value = _uiState.value.copy(showDeleteConfirm = true)
    }

    fun dismissDeleteConfirm() {
        _uiState.value = _uiState.value.copy(showDeleteConfirm = false)
    }

    fun confirmDeleteFromEditDialog() {
        val place = _uiState.value.editingPlace ?: return
        val uncommitted = _uiState.value.editPhotoLocation.takeIf { it != place.photoLocation }
        if (uncommitted != null) {
            viewModelScope.launch { photoStore.delete(uncommitted) }
        }
        deletePlace(place.id)
        clearEditDialogState()
    }

    // Commits a move or resize from the edit screen's drag gesture. The screen already
    // validated the candidate rect live (via rectOverlapsAnyPlace) while dragging, so
    // this is a final defensive check rather than the primary guard.
    fun updateTileRect(id: Long, gridX: Int, gridY: Int, gridWidth: Int, gridHeight: Int) {
        val place = _uiState.value.places.firstOrNull { it.id == id } ?: return
        if (rectOverlapsAnyPlace(gridX, gridY, gridWidth, gridHeight, _uiState.value.places, excludingId = id)) return
        viewModelScope.launch {
            placeRepository.updatePlace(place.copy(gridX = gridX, gridY = gridY, gridWidth = gridWidth, gridHeight = gridHeight))
        }
    }

    fun openAddDialog() {
        _uiState.value = _uiState.value.copy(
            showAddDialog = true,
            addQuery = "",
            addLabel = "",
            addPhotoLocation = null,
            addSuggestions = emptyList(),
            selectedSuggestion = null,
            addError = null,
        )
    }

    fun dismissAddDialog() {
        localSuggestTask?.cancel()
        suggestTask?.cancel()
        val staged = _uiState.value.addPhotoLocation
        if (staged != null) {
            viewModelScope.launch { photoStore.delete(staged) }
        }
        clearAddDialogState()
    }

    private fun clearAddDialogState() {
        _uiState.value = _uiState.value.copy(
            showAddDialog = false,
            addQuery = "",
            addLabel = "",
            addPhotoLocation = null,
            addSuggestions = emptyList(),
            selectedSuggestion = null,
            addError = null,
        )
    }

    // The downloaded timetable (instant, offline) and the live API (asked once typing pauses)
    // run in parallel; each merges its results into whatever's already showing, duplicates removed by an
    // ASCII-only lowercase key so accented station names never collapse together.
    fun onQueryChanged(query: String) {
        _uiState.value = _uiState.value.copy(
            addQuery = query,
            addSuggestions = emptyList(),
            selectedSuggestion = null,
            addError = null,
        )
        localSuggestTask?.cancel()
        suggestTask?.cancel()
        if (query.length >= 2) {
            _uiState.value = _uiState.value.copy(isAddSuggesting = true)
            localSuggestTask = viewModelScope.launch {
                val local = localRouter.searchStopNames(query).map { SuggestionItem(it.name, it.lat, it.lng) }
                _uiState.value = _uiState.value.copy(
                    addSuggestions = mergeSuggestions(local, _uiState.value.addSuggestions)
                )
            }
            suggestTask = viewModelScope.launch {
                delay(300)
                runCatching { transportRepository.getLocations(query) }
                    .onSuccess { resp ->
                        val remote = resp.stations.take(5).mapNotNull { s ->
                            val name = s.name ?: return@mapNotNull null
                            // The API's x is latitude, y is longitude.
                            val lat = s.coordinate?.x ?: return@mapNotNull null
                            val lng = s.coordinate?.y ?: return@mapNotNull null
                            SuggestionItem(name, lat, lng)
                        }
                        _uiState.value = _uiState.value.copy(
                            addSuggestions = mergeSuggestions(_uiState.value.addSuggestions, remote)
                        )
                    }
                _uiState.value = _uiState.value.copy(isAddSuggesting = false)
            }
        } else {
            _uiState.value = _uiState.value.copy(isAddSuggesting = false)
        }
    }

    private fun mergeSuggestions(before: List<SuggestionItem>, after: List<SuggestionItem>, max: Int = 5): List<SuggestionItem> {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<SuggestionItem>()
        for (item in before + after) {
            if (seen.add(item.name.lowercaseAscii())) result.add(item)
            if (result.size >= max) break
        }
        return result
    }

    fun onLabelChanged(label: String) {
        _uiState.value = _uiState.value.copy(addLabel = label)
    }

    fun onPhotoSelected(pickedPhoto: Uri?) {
        val previous = _uiState.value.addPhotoLocation
        if (pickedPhoto == null) {
            _uiState.value = _uiState.value.copy(addPhotoLocation = null)
            viewModelScope.launch { photoStore.delete(previous) }
            return
        }
        viewModelScope.launch {
            val storedPhoto = photoStore.copyToLocalStorage(pickedPhoto)
            _uiState.value = _uiState.value.copy(addPhotoLocation = storedPhoto)
            photoStore.delete(previous)
        }
    }

    fun selectSuggestion(item: SuggestionItem) {
        localSuggestTask?.cancel()
        suggestTask?.cancel()
        _uiState.value = _uiState.value.copy(
            addQuery = item.name,
            addSuggestions = emptyList(),
            selectedSuggestion = item,
            addError = null,
            isAddSuggesting = false,
        )
    }

    // Only a place picked from the suggestion list (a real, resolvable station) can be
    // saved — typing text that was never matched to a suggestion has no coordinates and
    // would silently create an unroutable tile, so it's rejected with an inline error.
    fun confirmAdd() {
        val item = _uiState.value.selectedSuggestion
        if (item == null || item.name != _uiState.value.addQuery.trim()) {
            _uiState.value = _uiState.value.copy(
                addError = "Pick a location from the suggestions list",
            )
            return
        }

        val (gridX, gridY) = findFreeGridSlot(_uiState.value.places)
        viewModelScope.launch {
            placeRepository.saveOrUpdatePlace(
                name = item.name,
                lat = item.lat,
                lng = item.lng,
                label = _uiState.value.addLabel.takeIf { it.isNotBlank() },
                photoLocation = _uiState.value.addPhotoLocation,
                gridX = gridX,
                gridY = gridY,
            )
        }
        clearAddDialogState()
    }

    fun deletePlace(id: Long) {
        val photoLocation = _uiState.value.places.firstOrNull { it.id == id }?.photoLocation
        viewModelScope.launch {
            placeRepository.deletePlace(id)
            photoStore.delete(photoLocation)
        }
    }
}
