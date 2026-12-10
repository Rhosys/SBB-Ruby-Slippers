package ch.rhosys.sbb.data.local.routing.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LiveDelayStore @Inject constructor() {

    private val _tripUpdates = MutableStateFlow(emptyMap<String, LiveTripUpdate>())
    val tripUpdates: StateFlow<Map<String, LiveTripUpdate>> = _tripUpdates.asStateFlow()

    private val _alerts = MutableStateFlow(emptyList<LiveAlert>())
    val alerts: StateFlow<List<LiveAlert>> = _alerts.asStateFlow()

    fun update(updates: List<LiveTripUpdate>, alerts: List<LiveAlert>) {
        _tripUpdates.value = updates.associateBy { it.tripId }
        _alerts.value = alerts
    }

    fun delaySecondsForStop(tripId: String, stopId: String?): Int? {
        val update = _tripUpdates.value[tripId] ?: return null
        val entry = update.stopDelays.firstOrNull { it.stopId == stopId } ?: return null
        return entry.arrivalDelaySec ?: entry.departureDelaySec
    }

    fun alertsForTrip(tripId: String): List<LiveAlert> =
        _alerts.value.filter { it.informedTripIds.contains(tripId) }

    fun alertsForStop(stopId: String): List<LiveAlert> =
        _alerts.value.filter { it.informedStopIds.contains(stopId) }

    fun allAlerts(): List<LiveAlert> = _alerts.value
}
