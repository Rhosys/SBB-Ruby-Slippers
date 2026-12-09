package ch.rhosys.sbb.data.local.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class PersistedJourney(
    val fromName: String,
    val toName: String,
    val arrivalEpoch: Long,
)

@Singleton
class UserPreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    companion object {
        val WALKING_PACE_KMH          = floatPreferencesKey("walking_pace_kmh")
        val RUNNING_PACE_KMH          = floatPreferencesKey("running_pace_kmh")
        val SWITCH_THRESHOLD_MINUTES  = intPreferencesKey("switch_threshold_minutes")
        val CALENDAR_SYNC_ENABLED     = booleanPreferencesKey("calendar_sync_enabled")
        val CALENDAR_SYNC_INTERVAL_HOURS = intPreferencesKey("calendar_sync_interval_hours")
        val HAS_COMPLETED_ONBOARDING  = booleanPreferencesKey("has_completed_onboarding")
        val ACTIVE_JOURNEY            = stringPreferencesKey("active_journey")
        val LIVE_DELAY_TOKEN                  = stringPreferencesKey("rt_token")
        val LIVE_DELAY_LAST_SUCCESS_EPOCH     = longPreferencesKey("rt_last_success_epoch")
        val LIVE_DELAY_LAST_ERROR_EPOCH       = longPreferencesKey("rt_last_error_epoch")
        val LIVE_DELAY_LAST_ERROR_MESSAGE     = stringPreferencesKey("rt_last_error_message")
        // Status bar chip (Android 16+ Live Updates) content: next change vs. total trip remaining.
        // Base-map feature groups the user switched off on the stop map (MapLayerGroup names).
        val HIDDEN_MAP_LAYERS         = stringSetPreferencesKey("hidden_map_layers")
        val JOURNEY_CHIP_SHOWS_TOTAL_REMAINING = booleanPreferencesKey("journey_chip_shows_total_remaining")
    }

    val walkingPaceKmh: Flow<Float>   = dataStore.data.map { it[WALKING_PACE_KMH] ?: 6f }
    val runningPaceKmh: Flow<Float>   = dataStore.data.map { it[RUNNING_PACE_KMH] ?: 10f }
    val switchThresholdMinutes: Flow<Int> = dataStore.data.map { it[SWITCH_THRESHOLD_MINUTES] ?: 1 }
    val calendarSyncEnabled: Flow<Boolean> = dataStore.data.map { it[CALENDAR_SYNC_ENABLED] ?: false }
    val calendarSyncIntervalHours: Flow<Int> = dataStore.data.map { it[CALENDAR_SYNC_INTERVAL_HOURS] ?: 4 }
    val hasCompletedOnboarding: Flow<Boolean> = dataStore.data.map { it[HAS_COMPLETED_ONBOARDING] ?: false }
    val liveDelayToken: Flow<String>         = dataStore.data.map { it[LIVE_DELAY_TOKEN] ?: "" }
    val liveDelayLastSuccessEpoch: Flow<Long?> = dataStore.data.map { it[LIVE_DELAY_LAST_SUCCESS_EPOCH] }
    val liveDelayLastErrorEpoch: Flow<Long?> = dataStore.data.map { it[LIVE_DELAY_LAST_ERROR_EPOCH] }
    val liveDelayLastErrorMessage: Flow<String?> = dataStore.data.map { it[LIVE_DELAY_LAST_ERROR_MESSAGE] }
    val journeyChipShowsTotalRemaining: Flow<Boolean> =
        dataStore.data.map { it[JOURNEY_CHIP_SHOWS_TOTAL_REMAINING] ?: true }
    val activeJourney: Flow<PersistedJourney?> = dataStore.data.map { prefs ->
        prefs[ACTIVE_JOURNEY]?.let { runCatching { Json.decodeFromString<PersistedJourney>(it) }.getOrNull() }
    }

    suspend fun setWalkingPace(kmh: Float)       = dataStore.edit { it[WALKING_PACE_KMH] = kmh }
    suspend fun setRunningPace(kmh: Float)        = dataStore.edit { it[RUNNING_PACE_KMH] = kmh }
    suspend fun setSwitchThreshold(minutes: Int)  = dataStore.edit { it[SWITCH_THRESHOLD_MINUTES] = minutes }
    suspend fun setCalendarSyncEnabled(enabled: Boolean) = dataStore.edit { it[CALENDAR_SYNC_ENABLED] = enabled }
    suspend fun setCalendarSyncIntervalHours(hours: Int) = dataStore.edit { it[CALENDAR_SYNC_INTERVAL_HOURS] = hours }
    suspend fun setHasCompletedOnboarding(done: Boolean) = dataStore.edit { it[HAS_COMPLETED_ONBOARDING] = done }
    suspend fun setLiveDelayToken(token: String) = dataStore.edit { it[LIVE_DELAY_TOKEN] = token }
    suspend fun recordLiveDelaySuccess(epochSecond: Long) = dataStore.edit { it[LIVE_DELAY_LAST_SUCCESS_EPOCH] = epochSecond }
    suspend fun recordLiveDelayError(epochSecond: Long, message: String) = dataStore.edit {
        it[LIVE_DELAY_LAST_ERROR_EPOCH] = epochSecond
        it[LIVE_DELAY_LAST_ERROR_MESSAGE] = message
    }

    val hiddenMapLayers: Flow<Set<String>> = dataStore.data.map { it[HIDDEN_MAP_LAYERS] ?: emptySet() }

    suspend fun setMapLayerHidden(group: String, hidden: Boolean) = dataStore.edit { prefs ->
        val current = prefs[HIDDEN_MAP_LAYERS] ?: emptySet()
        prefs[HIDDEN_MAP_LAYERS] = if (hidden) current + group else current - group
    }

    suspend fun setJourneyChipShowsTotalRemaining(showTotal: Boolean) =
        dataStore.edit { it[JOURNEY_CHIP_SHOWS_TOTAL_REMAINING] = showTotal }

    suspend fun persistActiveJourney(journey: PersistedJourney) = dataStore.edit { prefs ->
        prefs[ACTIVE_JOURNEY] = Json.encodeToString(journey)
    }

    suspend fun clearActiveJourney() = dataStore.edit { prefs ->
        prefs -= ACTIVE_JOURNEY
    }
}
