package ch.rhosys.sbb.data.remote

import ch.rhosys.sbb.data.remote.json.ConnectionsResponseJson
import ch.rhosys.sbb.data.remote.json.LocationsResponseJson
import ch.rhosys.sbb.data.remote.json.StationboardResponseJson
import ch.rhosys.sbb.domain.DEFAULT_CONNECTION_LIMIT
import retrofit2.http.GET
import retrofit2.http.Query

interface TransportApi {

    @GET("v1/connections")
    suspend fun getConnections(
        @Query("from") from: String,
        @Query("to") to: String,
        @Query("date") date: String? = null,
        @Query("time") time: String? = null,
        @Query("isArrivalTime") isArrivalTime: Int? = null,
        // More per request means fewer requests per page — route queries are rate-limited
        // (~3/min per IP), results are not.
        @Query("limit") limit: Int = DEFAULT_CONNECTION_LIMIT,
    ): ConnectionsResponseJson

    @GET("v1/stationboard")
    suspend fun getStationboard(
        @Query("station") station: String,
        @Query("limit") limit: Int = 10,
    ): StationboardResponseJson

    @GET("v1/locations")
    suspend fun getLocations(
        @Query("query") query: String,
    ): LocationsResponseJson

    // transport.opendata.ch's x is latitude and y is longitude (the reverse of the usual
    // x = east). Sent the other way round, a Zürich position comes back as Florence.
    @GET("v1/locations")
    suspend fun getLocationsByCoordinate(
        @Query("x") latitude: Double,
        @Query("y") longitude: Double,
    ): LocationsResponseJson
}
