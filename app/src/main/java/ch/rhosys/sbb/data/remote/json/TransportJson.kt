package ch.rhosys.sbb.data.remote.json

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ── Shared ────────────────────────────────────────────────────────────────────

@Serializable
data class LocationJson(
    val id: String? = null,
    val name: String? = null,
    val score: Double? = null,
    val coordinate: CoordinateJson? = null,
    val distance: Double? = null,
    // "train" / "tram" / "bus" / "ship" / "cableway" — only present on station results.
    val icon: String? = null,
)

@Serializable
data class CoordinateJson(
    val type: String? = null,
    val x: Double? = null,
    val y: Double? = null,
)

@Serializable
data class StopJson(
    val station: LocationJson? = null,
    val departure: String? = null,
    val arrival: String? = null,
    val delay: Int? = null,
    val platform: String? = null,
)

// ── /v1/connections ───────────────────────────────────────────────────────────

@Serializable
data class ConnectionsResponseJson(
    val connections: List<ConnectionJson> = emptyList(),
    val from: LocationJson? = null,
    val to: LocationJson? = null,
)

@Serializable
data class ConnectionJson(
    val from: StopJson? = null,
    val to: StopJson? = null,
    val duration: String? = null,
    val transfers: Int? = null,
    val products: List<String> = emptyList(),
    val sections: List<SectionJson> = emptyList(),
)

@Serializable
data class SectionJson(
    val departure: StopJson? = null,
    val arrival: StopJson? = null,
    val journey: JourneyJson? = null,
    val walk: WalkJson? = null,
)

@Serializable
data class JourneyJson(
    val name: String? = null,
    val category: String? = null,
    val number: String? = null,
    val operator: String? = null,
    val to: String? = null,
)

@Serializable
data class WalkJson(
    val duration: Int? = null,
)

// ── /v1/stationboard ─────────────────────────────────────────────────────────

@Serializable
data class StationboardResponseJson(
    val station: LocationJson? = null,
    val stationboard: List<JourneyEntryJson> = emptyList(),
)

@Serializable
data class JourneyEntryJson(
    val stop: StopJson? = null,
    val name: String? = null,
    val category: String? = null,
    val number: String? = null,
    val operator: String? = null,
    val to: String? = null,
    @SerialName("passList") val passList: List<StopJson> = emptyList(),
)

// ── /v1/locations ─────────────────────────────────────────────────────────────

@Serializable
data class LocationsResponseJson(
    val stations: List<LocationJson> = emptyList(),
)
