package ch.rhosys.sbb.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rhosys.sbb.data.local.location.LocationProvider
import ch.rhosys.sbb.data.local.preferences.UserPreferencesRepository
import ch.rhosys.sbb.data.local.routing.LocalRoutingState
import ch.rhosys.sbb.data.local.routing.LocalTransportRepository
import ch.rhosys.sbb.data.local.routing.PAGE_MAX_RESULTS
import ch.rhosys.sbb.data.local.routing.PAGE_SPAN
import ch.rhosys.sbb.data.local.routing.PageDirection
import ch.rhosys.sbb.data.local.routing.algorithm.RoutingTime
import ch.rhosys.sbb.domain.PlaceRepository
import ch.rhosys.sbb.domain.RouteRepository
import ch.rhosys.sbb.domain.TransportRepository
import ch.rhosys.sbb.domain.model.Connection
import ch.rhosys.sbb.domain.model.SearchEndpoint
import ch.rhosys.sbb.domain.model.TripHistoryItem
import ch.rhosys.sbb.ui.journey.JourneyStateHolder
import ch.rhosys.sbb.ui.journey.TripReviewHolder
import ch.rhosys.sbb.util.lowercaseAscii
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import android.util.Log
import ch.rhosys.sbb.data.log.AppLog
import ch.rhosys.sbb.data.log.AppLogEntry
import retrofit2.HttpException
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

private val SWISS_ZONE = ZoneId.of("Europe/Zurich")
private const val TAG = "ConnectionSearch"

// What the search screen shows when the API call fails. The full response (body
// included) is in Settings → Logs and the Android device log (logcat); this only has to say what happened.
internal fun searchErrorText(e: Throwable): String = when (e) {
    is HttpException -> {
        // HTTP/2 responses carry no reason phrase, so name the common ones ourselves.
        val reason = when (e.code()) {
            429 -> "Too Many Requests"
            500 -> "Internal Server Error"
            502 -> "Bad Gateway"
            503 -> "Service Unavailable"
            504 -> "Gateway Timeout"
            else -> e.response()?.raw()?.message?.ifBlank { null }
        }
        val hint = if (e.code() == 429) " — the API's rate limit (3 searches a minute) was hit." else "."
        "transport.opendata.ch answered ${e.code()}${reason?.let { " $it" } ?: ""}$hint See Settings → Logs for the full response."
    }
    is IOException -> "Couldn't reach transport.opendata.ch (${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""})."
    else -> e.message ?: e.javaClass.simpleName
}

// Shown in place of the results when a search produced none: why, and what to do.
// [details]: everything we know about the search (and the error, if any), shown under
// "Details" — never hidden, so a result nobody can explain can still be diagnosed.
data class SearchMessage(
    val title: String,
    val detail: String? = null,
    val isError: Boolean = false,
    val details: String? = null,
)

// The catch-all: used whenever a search ends without results and without a known reason.
// Says plainly that we don't know, and hands over everything we have.
internal fun unexplainedMessage(details: String) = SearchMessage(
    title = "Something went wrong",
    detail = "The search ended without connections and without a reason we recognise. " +
        "Everything we know is under Details.",
    isError = true,
    details = details,
)

// Full report of an error: its type, message, causes and where it happened.
internal fun errorDump(e: Throwable): String = e.stackTraceToString()

private val HHMM = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

// A search that ran fine but found nothing: say for which window, so it reads as an
// answer rather than as the app not having searched.
internal fun noConnectionsMessage(from: String, to: String, at: LocalTime, isArriveBy: Boolean) = SearchMessage(
    title = "No connections found",
    detail = "Nothing from $from to $to " +
        (if (isArriveBy) "arrives in the hour before" else "leaves in the hour after") +
        " ${at.format(HHMM)}. Try another time.",
)

data class ConnectionSearchUiState(
    val fromText: String = "",
    val toText: String = "",
    val fromSuggestions: List<String> = emptyList(),
    val toSuggestions: List<String> = emptyList(),
    val isFromSuggesting: Boolean = false,
    val isToSuggesting: Boolean = false,
    val isFromLocating: Boolean = false,
    val isToLocating: Boolean = false,
    // Name of the nearest stop to the user's last-resolved GPS fix, shown on the
    // "Current location" badge so the user can see it's actually working.
    val fromBadgeStationName: String? = null,
    val toBadgeStationName: String? = null,
    val smartSuggestions: List<String> = emptyList(),
    // Sorted by departure; earlier/later pages are merged in.
    val connections: List<Connection> = emptyList(),
    // Bumped on every new search, so the list starts again at the top.
    val searchId: Int = 0,
    val isLoading: Boolean = false,
    val isLoadingEarlier: Boolean = false,
    val isLoadingLater: Boolean = false,
    // Set once a fetch in that direction finds nothing new, so the list stops asking.
    val noMoreEarlier: Boolean = false,
    val noMoreLater: Boolean = false,
    val message: SearchMessage? = null,
    // "Now" (re-resolved on every query) or a time the user picked.
    val timeMode: SearchTimeMode = SearchTimeMode.Now,
    // Date the displayed results were queried for — earlier/later paging stays on it.
    val searchDate: LocalDate = LocalDate.now(SWISS_ZONE),
    // false = "depart after" the chosen time, true = "arrive by" it.
    val isArriveBy: Boolean = false,
    val showRecentSearches: Boolean = false,
    val recentSearches: List<TripHistoryItem> = emptyList(),
    // Stable key of the currently active (started) journey, if any of the displayed
    // connections is it — drives the "already started" highlight on its card.
    val activeConnectionKey: String? = null,
    // Live from Settings — used to tell whether a tight transfer still covers a normal
    // walk or only a run (see TransferInfo.requiresRunning).
    val walkingPaceKmh: Float = 6f,
    val runningPaceKmh: Float = 10f,
) {
    val fromIsCurrentLocation: Boolean get() = fromText == SearchEndpoint.CURRENT_LOCATION_LABEL
    val toIsCurrentLocation: Boolean get() = toText == SearchEndpoint.CURRENT_LOCATION_LABEL
}

@HiltViewModel
class ConnectionSearchViewModel @Inject constructor(
    private val repository: TransportRepository,
    private val localRouter: LocalTransportRepository,
    private val routeRepository: RouteRepository,
    private val placeRepository: PlaceRepository,
    private val locationProvider: LocationProvider,
    private val tripReviewHolder: TripReviewHolder,
    private val searchNavigationBridge: SearchNavigationBridge,
    private val journeyStateHolder: JourneyStateHolder,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val appLog: AppLog,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConnectionSearchUiState())
    val uiState: StateFlow<ConnectionSearchUiState> = _uiState

    private var fromSuggestTask: Job? = null
    private var toSuggestTask: Job? = null
    private var fromLocalSuggestTask: Job? = null
    private var toLocalSuggestTask: Job? = null
    private var autoSearchTask: Job? = null
    // The running search. A new search cancels it, so an older one (e.g. for half-typed
    // text) can't finish late and overwrite the newer one's results with its own.
    private var searchTask: Job? = null

    // The exact endpoints the currently-displayed connections were resolved against —
    // reused by openTripReview so the review matches what was actually searched instead
    // of re-resolving "Current location" a second time against a possibly different fix.
    private var lastResolvedFrom: SearchEndpoint? = null
    private var lastResolvedTo: SearchEndpoint? = null

    init {
        viewModelScope.launch { loadSmartSuggestions() }

        viewModelScope.launch {
            journeyStateHolder.activeJourney.collect { journey ->
                _uiState.value = _uiState.value.copy(activeConnectionKey = journey?.connection?.stableKey)
            }
        }
        viewModelScope.launch {
            userPreferencesRepository.walkingPaceKmh.collect { kmh ->
                _uiState.value = _uiState.value.copy(walkingPaceKmh = kmh)
            }
        }
        viewModelScope.launch {
            userPreferencesRepository.runningPaceKmh.collect { kmh ->
                _uiState.value = _uiState.value.copy(runningPaceKmh = kmh)
            }
        }
    }

    /**
     * Applies from/to handed to the Search tab (e.g. from Home). Collected only while the
     * search screen is shown — not while it sits under trip details or in a saved tab — so
     * the tab can first see the request and come back to this screen.
     */
    suspend fun applyPendingRequests() {
        searchNavigationBridge.pending.filterNotNull().collect { request ->
            applyIncomingRequest(request)
            searchNavigationBridge.consume()
        }
    }

    private fun applyIncomingRequest(request: SearchNavigationBridge.Request) {
        fromLocalSuggestTask?.cancel(); fromSuggestTask?.cancel()
        toLocalSuggestTask?.cancel(); toSuggestTask?.cancel()
        _uiState.value = _uiState.value.copy(
            fromText = request.from,
            toText = request.to,
            fromSuggestions = emptyList(),
            toSuggestions = emptyList(),
            fromBadgeStationName = null,
            toBadgeStationName = null,
            timeMode = _uiState.value.timeMode.afterHomeTripRequest(),
        )
        scheduleAutoSearch(immediate = true)
    }

    private suspend fun loadSmartSuggestions() {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<String>()

        // 1. Closest saved places ≤3
        val location = locationProvider.getLocationOrNull()
        if (location != null) {
            placeRepository.getPlaces().first()
                .sortedBy { it.distanceMetersTo(location.first, location.second) }
                .take(3)
                .forEach { if (seen.add(it.name)) result.add(it.name) }
        }

        // 2. Last 4 actually travelled (wasLockedIn = true)
        routeRepository.getRecentSearches(50)
            .filter { it.wasLockedIn }
            .distinctBy { it.toName }
            .take(4)
            .forEach { if (seen.add(it.toName)) result.add(it.toName) }

        // 3. Last 4 searched (any)
        routeRepository.getRecentSearches(50)
            .distinctBy { it.toName }
            .take(4)
            .forEach { if (seen.add(it.toName)) result.add(it.toName) }

        val current = _uiState.value
        _uiState.value = current.copy(
            smartSuggestions = result,
            fromSuggestions = if (current.fromText.isEmpty()) result else current.fromSuggestions,
            toSuggestions = if (current.toText.isEmpty()) result else current.toSuggestions,
        )
    }

    fun toggleRecentSearches() {
        val opening = !_uiState.value.showRecentSearches
        _uiState.value = _uiState.value.copy(showRecentSearches = opening)
        if (opening) {
            viewModelScope.launch {
                _uiState.value = _uiState.value.copy(recentSearches = routeRepository.getRecentSearches(20))
            }
        }
    }

    fun dismissRecentSearches() {
        _uiState.value = _uiState.value.copy(showRecentSearches = false)
    }

    fun selectRecentSearch(item: TripHistoryItem) {
        fromLocalSuggestTask?.cancel(); fromSuggestTask?.cancel()
        toLocalSuggestTask?.cancel(); toSuggestTask?.cancel()
        _uiState.value = _uiState.value.copy(
            fromText = item.fromName,
            toText = item.toName,
            fromSuggestions = emptyList(),
            toSuggestions = emptyList(),
            fromBadgeStationName = null,
            toBadgeStationName = null,
            showRecentSearches = false,
        )
        scheduleAutoSearch(immediate = true)
    }

    // Suggestions come from two sources run in parallel: the on-device GTFS stop cache
    // (instant, offline — see LocalTransportRepository.searchStopNames) and the live
    // opendata.ch API (asked once typing pauses for 300 ms). Whichever answers first is shown
    // immediately; the other merges in on top of it, duplicates removed, when it lands.
    fun onFromChanged(value: String) {
        val smart = _uiState.value.smartSuggestions
        _uiState.value = _uiState.value.copy(
            fromText = value,
            fromSuggestions = if (value.isEmpty()) smart else emptyList(),
            fromBadgeStationName = null,
            message = null,
        )
        fromLocalSuggestTask?.cancel()
        fromSuggestTask?.cancel()
        if (value.length >= 2) {
            _uiState.value = _uiState.value.copy(isFromSuggesting = true)
            fromLocalSuggestTask = viewModelScope.launch {
                val local = localRouter.searchStopNames(value).map { it.name }
                _uiState.value = _uiState.value.copy(
                    fromSuggestions = mergeSuggestionNames(local, _uiState.value.fromSuggestions)
                )
            }
            fromSuggestTask = viewModelScope.launch {
                delay(300)
                runCatching { repository.getLocations(value) }
                    .onSuccess { resp ->
                        val remote = resp.stations.take(5).mapNotNull { it.name }
                        _uiState.value = _uiState.value.copy(
                            fromSuggestions = mergeSuggestionNames(_uiState.value.fromSuggestions, remote)
                        )
                    }
                _uiState.value = _uiState.value.copy(isFromSuggesting = false)
            }
        } else {
            _uiState.value = _uiState.value.copy(isFromSuggesting = false)
        }
        scheduleAutoSearch()
    }

    fun onToChanged(value: String) {
        val smart = _uiState.value.smartSuggestions
        _uiState.value = _uiState.value.copy(
            toText = value,
            toSuggestions = if (value.isEmpty()) smart else emptyList(),
            toBadgeStationName = null,
            message = null,
        )
        toLocalSuggestTask?.cancel()
        toSuggestTask?.cancel()
        if (value.length >= 2) {
            _uiState.value = _uiState.value.copy(isToSuggesting = true)
            toLocalSuggestTask = viewModelScope.launch {
                val local = localRouter.searchStopNames(value).map { it.name }
                _uiState.value = _uiState.value.copy(
                    toSuggestions = mergeSuggestionNames(local, _uiState.value.toSuggestions)
                )
            }
            toSuggestTask = viewModelScope.launch {
                delay(300)
                runCatching { repository.getLocations(value) }
                    .onSuccess { resp ->
                        val remote = resp.stations.take(5).mapNotNull { it.name }
                        _uiState.value = _uiState.value.copy(
                            toSuggestions = mergeSuggestionNames(_uiState.value.toSuggestions, remote)
                        )
                    }
                _uiState.value = _uiState.value.copy(isToSuggesting = false)
            }
        } else {
            _uiState.value = _uiState.value.copy(isToSuggesting = false)
        }
        scheduleAutoSearch()
    }

    // ASCII-only lowercase for spotting duplicates — "Zürich" and "zurich" both matched the
    // query, but they're different names and must not collapse into one suggestion.
    private fun mergeSuggestionNames(before: List<String>, after: List<String>, max: Int = 5): List<String> {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<String>()
        for (name in before + after) {
            if (seen.add(name.lowercaseAscii())) result.add(name)
            if (result.size >= max) break
        }
        return result
    }

    fun selectFromSuggestion(name: String) {
        fromLocalSuggestTask?.cancel()
        fromSuggestTask?.cancel()
        _uiState.value = _uiState.value.copy(
            fromText = name, fromSuggestions = emptyList(), isFromSuggesting = false, fromBadgeStationName = null,
        )
        scheduleAutoSearch(immediate = true)
    }

    fun selectToSuggestion(name: String) {
        toLocalSuggestTask?.cancel()
        toSuggestTask?.cancel()
        _uiState.value = _uiState.value.copy(
            toText = name, toSuggestions = emptyList(), isToSuggesting = false, toBadgeStationName = null,
        )
        scheduleAutoSearch(immediate = true)
    }

    // Requests a brand-new GPS fix (never a stale cached one) and resolves the nearest
    // stop name for the badge, so the field always reflects where the user actually is
    // right now rather than wherever they were the last time this was tapped.
    fun fillFromWithNearestStop() {
        fromLocalSuggestTask?.cancel()
        fromSuggestTask?.cancel()
        _uiState.value = _uiState.value.copy(
            fromText = SearchEndpoint.CURRENT_LOCATION_LABEL,
            fromSuggestions = emptyList(),
            isFromSuggesting = false,
            isFromLocating = true,
            fromBadgeStationName = null,
        )
        viewModelScope.launch {
            val stationName = resolveCurrentLocationBadge()
            _uiState.value = _uiState.value.copy(isFromLocating = false, fromBadgeStationName = stationName)
            scheduleAutoSearch(immediate = true)
        }
    }

    fun fillToWithNearestStop() {
        toLocalSuggestTask?.cancel()
        toSuggestTask?.cancel()
        _uiState.value = _uiState.value.copy(
            toText = SearchEndpoint.CURRENT_LOCATION_LABEL,
            toSuggestions = emptyList(),
            isToSuggesting = false,
            isToLocating = true,
            toBadgeStationName = null,
        )
        viewModelScope.launch {
            val stationName = resolveCurrentLocationBadge()
            _uiState.value = _uiState.value.copy(isToLocating = false, toBadgeStationName = stationName)
            scheduleAutoSearch(immediate = true)
        }
    }

    private suspend fun resolveCurrentLocationBadge(): String? {
        val (lat, lng) = locationProvider.getFreshLocationOrNull() ?: return null
        return localRouter.nearestStopName(lat, lng)
            ?: runCatching { repository.getLocationsByCoordinate(lat, lng) }
                .getOrNull()?.stations?.firstOrNull { it.id != null }?.name // skip street addresses
    }

    // Debounced while typing; immediate right after a discrete selection (suggestion tap, GPS fill).
    private fun scheduleAutoSearch(immediate: Boolean = false) {
        autoSearchTask?.cancel()
        if (_uiState.value.fromText.isBlank() || _uiState.value.toText.isBlank()) return
        autoSearchTask = viewModelScope.launch {
            if (!immediate) delay(500)
            search()
        }
    }

    // Resolves the "Current location" placeholder text (typed, tapped, or dragged in)
    // into an actual coordinate-bearing endpoint using a freshly-requested fix — never a
    // location computed for a previous search — falling back to a plain named lookup for
    // everything else.
    // Null when the text is "Current location" but no fix could be had — searching for a
    // stop literally named "Current location" instead would only find nothing.
    private suspend fun endpointFor(text: String): SearchEndpoint? {
        if (text == SearchEndpoint.CURRENT_LOCATION_LABEL) {
            return locationProvider.getFreshLocationOrNull()?.let { (lat, lng) ->
                SearchEndpoint.CurrentLocation(lat, lng)
            }
        }
        return SearchEndpoint.NamedPlace(text)
    }

    fun onDateTimeSelected(dateTime: LocalDateTime) {
        _uiState.value = _uiState.value.copy(timeMode = _uiState.value.timeMode.afterTimePicked(dateTime))
        search()
    }

    fun onToggleArriveBy() {
        _uiState.value = _uiState.value.copy(isArriveBy = !_uiState.value.isArriveBy)
        search()
    }

    // Reverses the from/to endpoints in place and re-runs the search.
    fun swapFromTo() {
        val s = _uiState.value
        _uiState.value = s.copy(
            fromText = s.toText,
            toText = s.fromText,
            fromSuggestions = emptyList(),
            toSuggestions = emptyList(),
            fromBadgeStationName = s.toBadgeStationName,
            toBadgeStationName = s.fromBadgeStationName,
        )
        scheduleAutoSearch(immediate = true)
    }

    fun search() {
        val from = _uiState.value.fromText.trim()
        val to   = _uiState.value.toText.trim()
        if (to.isBlank()) return

        searchTask?.cancel()
        searchTask = viewModelScope.launch {
            try {
                runSearch(from, to)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Connection search $from → $to crashed", e)
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    message = unexplainedMessage(searchSummary(from, to) + "\n\n" + errorDump(e)),
                )
                return@launch
            }
            // Safety net: every way a search ends should leave results or a message. If one
            // doesn't, say so with what we know rather than showing a misleading hint.
            val end = _uiState.value
            if (end.connections.isEmpty() && end.message == null) {
                _uiState.value = end.copy(
                    isLoading = false,
                    message = unexplainedMessage(searchSummary(from, to) + "\nThe search finished without results or an error."),
                )
            } else if (end.isLoading) {
                _uiState.value = end.copy(isLoading = false)
            }
        }
    }

    // What was searched, for a message's Details.
    private fun searchSummary(from: String, to: String): String {
        val s = _uiState.value
        return "From: ${from.ifBlank { to }}\nTo: $to\nDate: ${s.searchDate}, " +
            (if (s.isArriveBy) "arriving by" else "leaving after") + " ${s.timeMode.label()}"
    }

    private suspend fun runSearch(from: String, to: String) {
        val queryAt = _uiState.value.timeMode.queryDateTime(
            LocalDateTime.now(SWISS_ZONE),
            _uiState.value.isArriveBy,
        )
        _uiState.value = _uiState.value.copy(
            searchDate = queryAt.toLocalDate(),
            isLoading = true,
            message = null,
            connections = emptyList(),
            searchId = _uiState.value.searchId + 1,
            isLoadingEarlier = false,
            isLoadingLater = false,
            noMoreEarlier = false,
            noMoreLater = false,
            fromSuggestions = emptyList(),
            toSuggestions = emptyList(),
        )

        val fromEndpoint = endpointFor(from.ifBlank { to })
        val toEndpoint = endpointFor(to)
        if (fromEndpoint == null || toEndpoint == null) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                message = SearchMessage(
                    title = "Couldn't get your location",
                    detail = "Turn on location, or pick a stop instead of \"Current location\".",
                    isError = true,
                    details = searchSummary(from, to) + "\nNo location fix within the time allowed.",
                ),
            )
            return
        }
        lastResolvedFrom = fromEndpoint
        lastResolvedTo = toEndpoint

        val routingTime = routingTimeFor(queryAt.toLocalTime())
        if (localRouter.hasData()) {
            searchLocally(fromEndpoint, toEndpoint, routingTime)
        } else {
            searchViaApi(fromEndpoint, toEndpoint, queryAt.toLocalTime())
        }
    }

    // The list asks for these when it's scrolled near the first / last connection. A page
    // is bounded on one side by that connection's departure and on the other by
    // PAGE_SPAN (24 h) further out, and holds at most PAGE_MAX_RESULTS (10) connections —
    // the ones leaving nearest the edge. The first search doesn't page; it keeps its
    // departure window (see RoutingQuery.window).
    fun loadEarlier() = loadPage(PageDirection.EARLIER)

    fun loadLater() = loadPage(PageDirection.LATER)

    private fun loadPage(direction: PageDirection) {
        val state = _uiState.value
        val busy = when (direction) {
            PageDirection.EARLIER -> state.isLoadingEarlier || state.noMoreEarlier
            PageDirection.LATER -> state.isLoadingLater || state.noMoreLater
        }
        if (busy || state.isLoading) return
        val edgeConnection = when (direction) {
            PageDirection.EARLIER -> state.connections.firstOrNull()
            PageDirection.LATER -> state.connections.lastOrNull()
        } ?: return
        val edge = edgeConnection.departure.scheduledTime
        if (edge == null) {
            _uiState.value = state.withPage(direction, loading = false, noMore = true)
            return
        }

        _uiState.value = state.withPage(direction, loading = true, noMore = false)
        viewModelScope.launch {
            val from = endpointFor(state.fromText.trim().ifBlank { state.toText.trim() })
            val to = endpointFor(state.toText.trim())
            if (from == null || to == null) {
                _uiState.value = _uiState.value.withPage(direction, loading = false, noMore = false)
                return@launch
            }
            val page = if (localRouter.hasData()) {
                localRouter.pageConnections(
                    from, to, edge, direction,
                    walkingPaceKmh = userPreferencesRepository.walkingPaceKmh.first(),
                )
            } else {
                pageViaApi(from, to, edgeConnection, direction)
            }
            val current = _uiState.value
            if (current.searchId != state.searchId) return@launch
            val merged = mergeConnections(current.connections, page)
            _uiState.value = current.copy(connections = merged)
                .withPage(direction, loading = false, noMore = newConnectionCount(current.connections, merged) == 0)
        }
    }

    // transport.opendata.ch already pages by count in a direction: `time` + `isArrivalTime`
    // + `limit`. Later: departing after the last shown departure. Earlier: arriving before
    // the first shown one *arrives* — anything leaving earlier but arriving later is beaten
    // by it anyway. (Asking for arrivals before the first shown *departure*, as this used
    // to, skipped a whole trip-length of connections.) PAGE_SPAN bounds the far side.
    private suspend fun pageViaApi(
        from: SearchEndpoint,
        to: SearchEndpoint,
        edgeConnection: Connection,
        direction: PageDirection,
    ): List<Connection> {
        val edge = edgeConnection.departure.scheduledTime ?: return emptyList()
        val (at, isArriveBy) = when (direction) {
            PageDirection.LATER -> edge.plusSeconds(60) to false
            PageDirection.EARLIER -> (edgeConnection.arrival.scheduledTime ?: edge).minusSeconds(60) to true
        }
        val zoned = at.atZone(SWISS_ZONE)
        val found = runCatching {
            repository.getConnections(
                from, to,
                date = zoned.toLocalDate(),
                time = zoned.toLocalTime(),
                isArrivalTime = isArriveBy,
                limit = PAGE_MAX_RESULTS,
            )
        }.getOrDefault(emptyList())
        return found.filter { c ->
            val dep = c.departure.scheduledTime ?: return@filter false
            when (direction) {
                PageDirection.LATER -> dep.isAfter(edge) && !dep.isAfter(edge.plus(PAGE_SPAN))
                PageDirection.EARLIER -> dep.isBefore(edge) && !dep.isBefore(edge.minus(PAGE_SPAN))
            }
        }
    }

    private fun ConnectionSearchUiState.withPage(direction: PageDirection, loading: Boolean, noMore: Boolean) =
        when (direction) {
            PageDirection.EARLIER -> copy(isLoadingEarlier = loading, noMoreEarlier = noMore)
            PageDirection.LATER -> copy(isLoadingLater = loading, noMoreLater = noMore)
        }

    private fun logSearch(
        from: SearchEndpoint,
        to: SearchEndpoint,
        source: String,
        startedAt: Instant,
        resultCount: Int,
        error: String? = null,
    ) {
        appLog.add(
            AppLogEntry.Search(
                at = Instant.now(),
                from = from.displayName(),
                to = to.displayName(),
                source = source,
                resultCount = resultCount,
                durationMs = Duration.between(startedAt, Instant.now()).toMillis(),
                error = error,
            )
        )
    }

    private fun routingTimeFor(time: LocalTime): RoutingTime =
        if (_uiState.value.isArriveBy) RoutingTime.ArriveBy(time) else RoutingTime.DepartAfter(time)

    private suspend fun searchLocally(from: SearchEndpoint, to: SearchEndpoint, routingTime: RoutingTime) {
        val startedAt = Instant.now()
        localRouter.routeConnections(
            from = from,
            to = to,
            date = _uiState.value.searchDate,
            routingTime = routingTime,
            walkingPaceKmh = userPreferencesRepository.walkingPaceKmh.first(),
        ).collect { state ->
            when (state) {
                is LocalRoutingState.Results -> {
                    val connections = mergeConnections(emptyList(), state.connections)
                    _uiState.value = _uiState.value.copy(connections = connections, isLoading = !state.isComplete)
                    if (state.isComplete) logSearch(from, to, "timetable", startedAt, connections.size)
                }
                is LocalRoutingState.NoResults -> {
                    val message = (state.reason.ifBlank { null }
                        ?.let { SearchMessage(title = it, isError = true) }
                        ?: noConnectionsMessage(from.displayName(), to.displayName(), routingTime.anchorTime(), _uiState.value.isArriveBy))
                        .copy(details = state.details.ifBlank { null })
                    _uiState.value = _uiState.value.copy(isLoading = false, message = message)
                    logSearch(from, to, "timetable", startedAt, 0, state.reason.ifBlank { "No connections found" })
                }
                is LocalRoutingState.NoData -> searchViaApi(from, to, routingTime.anchorTime())
                LocalRoutingState.Loading -> Unit
            }
        }
    }

    private fun RoutingTime.anchorTime(): LocalTime = when (this) {
        is RoutingTime.DepartAfter -> time
        is RoutingTime.ArriveBy -> time
        is RoutingTime.DepartBetween -> from
    }

    private suspend fun searchViaApi(from: SearchEndpoint, to: SearchEndpoint, time: LocalTime) {
        val state = _uiState.value
        val startedAt = Instant.now()
        runCatching {
            repository.getConnections(
                from, to,
                date = state.searchDate,
                time = time,
                isArrivalTime = state.isArriveBy,
            )
        }
            .onSuccess { connections ->
                val merged = mergeConnections(emptyList(), connections)
                _uiState.value = _uiState.value.copy(
                    connections = merged,
                    isLoading = false,
                    message = if (merged.isEmpty()) {
                        noConnectionsMessage(from.displayName(), to.displayName(), time, state.isArriveBy)
                            .copy(details = apiSummary(from, to, time) + "\nThe API answered with 0 connections.")
                    } else null,
                )
                logSearch(from, to, "API", startedAt, merged.size)
            }
            .onFailure { e ->
                // A newer search cancelled this one — not a failure to show.
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Connection search ${from.displayName()} → ${to.displayName()} failed", e)
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    message = SearchMessage(
                        title = "Search failed",
                        detail = searchErrorText(e),
                        isError = true,
                        details = apiSummary(from, to, time) + "\n\n" + errorDump(e),
                    ),
                )
                logSearch(from, to, "API", startedAt, 0, e.toString())
            }
    }

    private fun apiSummary(from: SearchEndpoint, to: SearchEndpoint, time: LocalTime): String {
        val s = _uiState.value
        fun describe(e: SearchEndpoint) = when (e) {
            is SearchEndpoint.CurrentLocation -> "${e.displayName()} (%.5f, %.5f)".format(e.lat, e.lng)
            is SearchEndpoint.NamedPlace -> e.name
        }
        return "From: ${describe(from)}\nTo: ${describe(to)}\nDate: ${s.searchDate}, " +
            (if (s.isArriveBy) "arriving by" else "leaving after") + " $time\n" +
            "Searched: transport.opendata.ch (no on-device timetable)"
    }

    fun openTripReview(connection: Connection) {
        val fromText = _uiState.value.fromText.trim()
        val toText   = _uiState.value.toText.trim()
        tripReviewHolder.set(
            connection = connection,
            from = lastResolvedFrom ?: SearchEndpoint.NamedPlace(fromText.ifBlank { toText }),
            to   = lastResolvedTo ?: SearchEndpoint.NamedPlace(toText),
        )
    }
}
