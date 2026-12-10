package ch.rhosys.sbb.data.remote

import ch.rhosys.sbb.data.remote.json.ConnectionJson
import ch.rhosys.sbb.data.remote.json.JourneyEntryJson
import ch.rhosys.sbb.data.remote.json.LocationsResponseJson
import ch.rhosys.sbb.data.remote.json.SectionJson
import ch.rhosys.sbb.data.remote.json.StopJson
import ch.rhosys.sbb.domain.TransportRepository
import ch.rhosys.sbb.domain.model.Connection
import ch.rhosys.sbb.domain.model.Departure
import ch.rhosys.sbb.domain.model.Leg
import ch.rhosys.sbb.domain.model.SearchEndpoint
import ch.rhosys.sbb.domain.model.Stop
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import ch.rhosys.sbb.data.local.preferences.UserPreferencesRepository
import ch.rhosys.sbb.data.local.routing.STOP_SEARCH_RADII_METERS
import ch.rhosys.sbb.data.local.routing.haversineMeters
import kotlinx.coroutines.flow.first
import kotlin.math.roundToLong

// transport.opendata.ch returns offsets without a colon (e.g. "+0100"), which
// DateTimeFormatter.ISO_OFFSET_DATE_TIME / OffsetDateTime.parse(CharSequence) rejects.
private val API_OFFSET_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXX")
private val API_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val API_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

class ApiTransportRepository @Inject constructor(
    private val api: TransportApi,
    private val preferences: UserPreferencesRepository,
) : TransportRepository {

    override suspend fun getConnections(
        from: SearchEndpoint,
        to: SearchEndpoint,
        date: LocalDate,
        time: LocalTime,
        isArrivalTime: Boolean,
        limit: Int,
    ): List<Connection> {
        val pace = preferences.walkingPaceKmh.first() * 1000.0 / 3600.0 // metres per second
        val fromStop = chooseStop(from)
        val toStop = chooseStop(to)
        return api.getConnections(
            from = fromStop.name,
            to = toStop.name,
            date = date.format(API_DATE_FMT),
            time = time.format(API_TIME_FMT),
            isArrivalTime = if (isArrivalTime) 1 else 0,
            limit = limit,
        ).connections.map {
            it.toDomainConnection().copy(
                walkToFirstStop = Duration.ofSeconds((fromStop.meters / pace).roundToLong()),
                walkFromLastStop = Duration.ofSeconds((toStop.meters / pace).roundToLong()),
            )
        }
    }

    override suspend fun getStationboard(station: String): List<Departure> =
        api.getStationboard(station).stationboard.map { it.toDomain() }

    override suspend fun getLocations(query: String): LocationsResponseJson =
        api.getLocations(query)

    override suspend fun getLocationsByCoordinate(lat: Double, lng: Double): LocationsResponseJson =
        api.getLocationsByCoordinate(longitude = lng, latitude = lat)

    private data class ChosenStop(val name: String, val meters: Double)

    // We choose the stop, never the API: a named place is used as named; a position gets the
    // nearest stop within 500 m, else 1 km, else 2 km (the same radii as the on-device search),
    // measured by us from the stops the API lists near that position. The API takes one start
    // stop per request at ~3 requests a minute, so this path can't search from several.
    private suspend fun chooseStop(endpoint: SearchEndpoint): ChosenStop {
        val (lat, lng) = when (endpoint) {
            is SearchEndpoint.CurrentLocation -> endpoint.lat to endpoint.lng
            is SearchEndpoint.NamedPlace -> {
                val lat = endpoint.lat
                val lng = endpoint.lng
                if (lat == null || lng == null) return ChosenStop(endpoint.name, 0.0)
                lat to lng
            }
        }
        val nearest = api.getLocationsByCoordinate(longitude = lng, latitude = lat).stations
            .mapNotNull { s ->
                if (s.id == null) return@mapNotNull null // a street address, not a stop
                val name = s.name ?: return@mapNotNull null
                val sLat = s.coordinate?.x ?: return@mapNotNull null
                val sLng = s.coordinate.y ?: return@mapNotNull null
                ChosenStop(name, haversineMeters(lat, lng, sLat, sLng))
            }
            .minByOrNull { it.meters }
        if (nearest == null || nearest.meters > STOP_SEARCH_RADII_METERS.last()) {
            throw NoStopNearbyException(endpoint.displayName(), nearest?.let { "${it.name}, ${it.meters.toInt()} m away" })
        }
        return nearest
    }

    private fun JourneyEntryJson.toDomain(): Departure = Departure(
        lineName = lineDisplayName(category, number, name),
        lineCategory = category ?: "",
        direction = to ?: "",
        scheduledDeparture = stop?.departure?.toInstantOrNull(),
        delayMinutes = stop?.delay ?: 0,
        platform = stop?.platform,
        operator = operator,
    )

}

// The trip itself runs from the first boarding to the last alighting — any walk from
// the user's origin (e.g. a street address) to the first stop, or from the last stop to
// the destination, comes back as a leading/trailing walk section and is carried in
// walkToFirstStop/walkFromLastStop instead, so it's displayed separately from the trip
// times rather than silently moving them.
internal fun ConnectionJson.toDomainConnection(): Connection {
    val allLegs = sections.map { it.toDomain() }
    val firstTransit = allLegs.indexOfFirst { it is Leg.Transit }
    val lastTransit = allLegs.indexOfLast { it is Leg.Transit }
    if (firstTransit < 0) {
        return Connection(
            departure = from?.toDomainDeparture() ?: Stop(stationName = ""),
            arrival = to?.toDomainArrival() ?: Stop(stationName = ""),
            legs = allLegs,
            transfers = transfers ?: 0,
            walkToFirstStop = Duration.ZERO,
            walkFromLastStop = Duration.ZERO,
        )
    }
    fun walkMinutes(legs: List<Leg>) = legs.filterIsInstance<Leg.Walk>().sumOf { it.durationMinutes }.toLong()
    return Connection(
        departure = (allLegs[firstTransit] as Leg.Transit).departure,
        arrival = (allLegs[lastTransit] as Leg.Transit).arrival,
        legs = allLegs.subList(firstTransit, lastTransit + 1),
        transfers = transfers ?: 0,
        walkToFirstStop = Duration.ofMinutes(walkMinutes(allLegs.subList(0, firstTransit))),
        walkFromLastStop = Duration.ofMinutes(walkMinutes(allLegs.subList(lastTransit + 1, allLegs.size))),
    )
}

// transport.opendata.ch's `name` is the trip number (e.g. "021644"); `number` is the
// line ("31", "5", "1"). Show category + line ("B 31", "S 5", "IC 1"), falling back to
// `name` only when no line is given.
internal fun lineDisplayName(category: String?, number: String?, name: String?): String {
    val line = number?.takeIf { it.isNotBlank() }
        ?: return name?.takeIf { it.isNotBlank() } ?: category.orEmpty()
    val cat = category?.takeIf { it.isNotBlank() && !line.startsWith(it) }
    return if (cat != null) "$cat $line" else line
}

private fun StopJson.toDomainDeparture(): Stop = Stop(
    stationName = station?.name ?: "",
    stationId = station?.id,
    scheduledTime = departure?.toInstantOrNull(),
    delayMinutes = delay ?: 0,
    platform = platform,
)

private fun StopJson.toDomainArrival(): Stop = Stop(
    stationName = station?.name ?: "",
    stationId = station?.id,
    scheduledTime = arrival?.toInstantOrNull(),
    delayMinutes = delay ?: 0,
    platform = platform,
)

private fun SectionJson.toDomain(): Leg {
    val jny = journey
    return if (jny != null) {
        Leg.Transit(
            departure = this.departure?.toDomainDeparture() ?: Stop(stationName = ""),
            arrival = this.arrival?.toDomainArrival() ?: Stop(stationName = ""),
            lineName = lineDisplayName(jny.category, jny.number, jny.name),
            lineCategory = jny.category ?: "",
            direction = jny.to ?: "",
            operator = jny.operator,
            tripNumber = jny.name?.takeIf { it.isNotBlank() && it != jny.number },
        )
    } else {
        // walk.duration is frequently absent (notably for address → stop walks), so the
        // section's own departure/arrival timestamps are the primary source.
        val start = this.departure?.departure?.toInstantOrNull()
        val end = this.arrival?.arrival?.toInstantOrNull()
        val fromTimestamps = if (start != null && end != null && !end.isBefore(start)) {
            Duration.between(start, end).toMinutes().toInt()
        } else null
        Leg.Walk(
            fromName = this.departure?.station?.name ?: "",
            toName = this.arrival?.station?.name ?: "",
            durationMinutes = fromTimestamps ?: walk?.duration ?: 0,
        )
    }
}

private fun String.toInstantOrNull(): Instant? =
    runCatching { OffsetDateTime.parse(this).toInstant() }
        .recoverCatching { OffsetDateTime.parse(this, API_OFFSET_TIME_FMT).toInstant() }
        .getOrNull()

// No stop within 2 km of a position: the position (or the API's stop list) is wrong.
class NoStopNearbyException(place: String, nearest: String?) : Exception(
    "No stops within 2 km of $place. That shouldn't happen in Switzerland: the position is probably wrong." +
        (nearest?.let { " Nearest stop the API listed: $it." } ?: " The API listed no stops nearby."),
)
