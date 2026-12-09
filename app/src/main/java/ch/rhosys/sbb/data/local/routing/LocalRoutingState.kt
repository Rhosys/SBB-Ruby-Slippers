package ch.rhosys.sbb.data.local.routing

import ch.rhosys.sbb.domain.model.Connection

sealed class LocalRoutingState {
    object NoData : LocalRoutingState()
    object Loading : LocalRoutingState()
    data class Results(
        val connections: List<Connection>,
        val isComplete: Boolean,
    ) : LocalRoutingState()
    // [reason]: a known cause, shown as the message title (blank = none found).
    // [details]: everything the search used — stops, walks, date, timetable coverage — for
    // the message's "Details" section, so an unexplained empty result can be diagnosed.
    data class NoResults(val reason: String = "", val details: String = "") : LocalRoutingState()
}
