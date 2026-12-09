package ch.rhosys.sbb.data.local.routing.algorithm

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

sealed class RoutingTime {
    // Find earliest arrival at destination departing no earlier than this time
    data class DepartAfter(val time: LocalTime) : RoutingTime()
    // Find latest departure from origin arriving no later than this time (the routing algorithm run backwards from the destination)
    data class ArriveBy(val time: LocalTime) : RoutingTime()
    // Every journey nothing else beats on every criterion, whose door departure is in [from, to] (both inclusive)
    // — used to page outward from an edge of the list already shown. `window` is ignored.
    data class DepartBetween(val from: LocalTime, val to: LocalTime) : RoutingTime()
}

val DEFAULT_SEARCH_WINDOW: Duration = Duration.ofMinutes(60)

// Default: 6 km/h, matching UserPreferencesRepository's default walking pace.
const val DEFAULT_WALKING_PACE_METERS_PER_SECOND: Double = 6.0 * 1000.0 / 3600.0

data class RoutingQuery(
    val originStopIds: List<Int>,
    val destinationStopIds: List<Int>,
    val date: LocalDate,
    val routingTime: RoutingTime,
    val walkToFirstStop: Duration,
    val walkFromLastStop: Duration,
    // Used to convert a GtfsTransfer's distanceMeters into a walking duration —
    // transfers are stored as distance so this can reflect the user's own pace rather
    // than a fixed, unpersonalised time baked into the GTFS feed.
    val walkingPaceMetersPerSecond: Double = DEFAULT_WALKING_PACE_METERS_PER_SECOND,
    // Every journey nothing else beats on every criterion, leaving within this window is returned, not just the
    // single fastest one. DepartAfter: the window opens at the first departure at or after
    // the requested time (so a quiet evening still returns something). ArriveBy: it closes
    // at the latest departure that still makes the deadline.
    val window: Duration = DEFAULT_SEARCH_WINDOW,
    // Seconds on foot from where the user actually is to each origin stop, and from each
    // destination stop to where they're going. Missing = 0 (a stop picked by name). Counted
    // in the door-to-door time, so a stop 1 km away is only used when it's worth the walk.
    val originWalkSeconds: Map<Int, Int> = emptyMap(),
    val destinationWalkSeconds: Map<Int, Int> = emptyMap(),
) {
    val departureAfterSeconds: Int? get() =
        (routingTime as? RoutingTime.DepartAfter)?.time?.toSecondOfDay()

    val arriveBySeconds: Int? get() =
        (routingTime as? RoutingTime.ArriveBy)?.time?.toSecondOfDay()
}
