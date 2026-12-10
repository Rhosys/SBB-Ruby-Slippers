package ch.rhosys.sbb.data.remote

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import ch.rhosys.sbb.data.local.preferences.UserPreferencesRepository
import ch.rhosys.sbb.data.remote.json.ConnectionJson
import ch.rhosys.sbb.data.remote.json.ConnectionsResponseJson
import ch.rhosys.sbb.data.remote.json.CoordinateJson
import ch.rhosys.sbb.data.remote.json.LocationJson
import ch.rhosys.sbb.data.remote.json.LocationsResponseJson
import ch.rhosys.sbb.data.remote.json.SectionJson
import ch.rhosys.sbb.data.remote.json.StationboardResponseJson
import ch.rhosys.sbb.data.remote.json.StopJson
import ch.rhosys.sbb.domain.model.SearchEndpoint
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.LocalTime

// Without a downloaded timetable, searches go to transport.opendata.ch. We — not the API —
// choose the start stop: nearest real stop within 500 m / 1 km / 2 km, walk counted.
class ApiStopChoiceTest {

    @get:Rule val tmp = TemporaryFolder()

    // Records what was asked; answers with [nearby] for position lookups.
    private class FakeApi(val nearby: List<LocationJson>) : TransportApi {
        var asked: Pair<Double, Double>? = null
        var connectionFrom: String? = null
        override suspend fun getConnections(from: String, to: String, date: String?, time: String?, isArrivalTime: Int?, limit: Int): ConnectionsResponseJson {
            connectionFrom = from
            val stop = StopJson(station = LocationJson(name = from), departure = "2026-06-01T08:00:00+0200")
            val end = StopJson(station = LocationJson(name = to), arrival = "2026-06-01T09:00:00+0200")
            return ConnectionsResponseJson(listOf(ConnectionJson(from = stop, to = end, sections = listOf(SectionJson(departure = stop, arrival = end)))))
        }
        override suspend fun getStationboard(station: String, limit: Int) = StationboardResponseJson()
        override suspend fun getLocations(query: String) = LocationsResponseJson()
        override suspend fun getLocationsByCoordinate(latitude: Double, longitude: Double): LocationsResponseJson {
            asked = latitude to longitude
            return LocationsResponseJson(nearby)
        }
    }

    // The API's x is latitude, y is longitude.
    private fun stop(id: String?, name: String, lat: Double, lng: Double) =
        LocationJson(id = id, name = name, coordinate = CoordinateJson(x = lat, y = lng))

    private fun repo(api: TransportApi) = ApiTransportRepository(
        api,
        UserPreferencesRepository(PreferenceDataStoreFactory.create { tmp.newFile("prefs.preferences_pb") }),
    )

    private suspend fun search(api: TransportApi, lat: Double, lng: Double) = repo(api).getConnections(
        SearchEndpoint.CurrentLocation(lat, lng), SearchEndpoint.NamedPlace("Bern"),
        LocalDate.of(2026, 6, 1), LocalTime.of(8, 0), isArrivalTime = false, limit = 4,
    )

    @Test
    fun `asks with latitude as x, skips addresses, picks the nearest stop and counts the walk`() = runTest {
        val api = FakeApi(listOf(
            stop(null, "Bahnhofplatz 15, Zürich", 47.37800, 8.54070), // address: never a stop
            stop("2", "Far stop", 47.38500, 8.54030),                  // ~800 m
            stop("1", "Zürich HB", 47.37978, 8.54030),                  // ~100 m
        ))
        val found = search(api, 47.37888, 8.54030)
        assertEquals(47.37888 to 8.54030, api.asked)
        assertEquals("Zürich HB", api.connectionFrom)
        // ~100 m at the default 6 km/h ≈ 60 s on foot.
        assertTrue("${found.first().walkToFirstStop}", found.first().walkToFirstStop.seconds in 50..70)
    }

    @Test
    fun `no stop within 2 km is an error, never a guess by the API`() = runTest {
        val api = FakeApi(listOf(stop("1", "Far away", 47.45, 8.54))) // ~8 km
        try {
            search(api, 47.37888, 8.54030)
            fail("expected NoStopNearbyException")
        } catch (e: NoStopNearbyException) {
            assertTrue(e.message!!, e.message!!.contains("Far away"))
        }
        assertEquals(null, api.connectionFrom)
    }
}
