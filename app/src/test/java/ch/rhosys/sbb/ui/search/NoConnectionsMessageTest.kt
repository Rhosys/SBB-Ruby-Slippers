package ch.rhosys.sbb.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class NoConnectionsMessageTest {
    @Test
    fun `depart after names the hour after`() {
        assertEquals(
            "Nothing from Current location to Zürich HB leaves in the hour after 16:51. Try another time.",
            noConnectionsMessage("Current location", "Zürich HB", LocalTime.of(16, 51), isArriveBy = false).detail,
        )
    }

    @Test
    fun `arrive by names the hour before`() {
        assertEquals(
            "Nothing from Bern to Zürich HB arrives in the hour before 08:05. Try another time.",
            noConnectionsMessage("Bern", "Zürich HB", LocalTime.of(8, 5), isArriveBy = true).detail,
        )
    }
}
