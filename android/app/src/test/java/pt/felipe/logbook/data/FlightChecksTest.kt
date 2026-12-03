package pt.felipe.logbook.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The same cases as the web logbook's util/flightChecks.test.js. */
class FlightChecksTest {
    private fun flight(time: String, dep: String = "", arr: String = ""): JsonObject =
        Json.parseToJsonElement("""{"time":{$time},"departure":{"time":"$dep"},"arrival":{"time":"$arr"}}""").jsonObject
    private fun codes(f: JsonObject) = checkFlight(f).map { it.code }

    @Test fun acceptsACompleteSingleEngineFlight() =
        assertEquals(emptyList<String>(), codes(flight(""""total_time":70,"se_time":70,"pic_time":70,"night_time":0""", "1130", "1240")))

    @Test fun flagsAMissingSinglePilotTime() =
        assertEquals(listOf("pilots"), codes(flight(""""total_time":70,"pic_time":70""")))

    @Test fun flagsAMissingFunctionTime() =
        assertEquals(listOf("function"), codes(flight(""""total_time":70,"se_time":70""")))

    @Test fun acceptsMultiPilotTimeEqualToTheTotal() =
        assertEquals(emptyList<String>(), codes(flight(""""total_time":120,"me_time":120,"mcc_time":120,"co_pilot_time":120""")))

    @Test fun flagsMultiPilotTimeThatIsNotTheTotal() =
        assertEquals(listOf("pilots"), codes(flight(""""total_time":120,"mcc_time":100,"co_pilot_time":120""")))

    @Test fun acceptsInstructorTimeOnTopOfPic() =
        assertEquals(emptyList<String>(), codes(flight(""""total_time":60,"se_time":60,"pic_time":60,"instructor_time":60""")))

    @Test fun acceptsInstructorTimeInsteadOfPic() =
        assertEquals(emptyList<String>(), codes(flight(""""total_time":60,"se_time":60,"instructor_time":60""")))

    @Test fun flagsNightAndIfrAboveTheTotal() =
        assertEquals(listOf("night", "ifr"), codes(flight(""""total_time":60,"se_time":60,"pic_time":60,"night_time":61,"ifr_time":90""")))

    @Test fun flagsATotalThatIsNotTheBlockTimeAcrossMidnightToo() {
        assertEquals(listOf("block"), codes(flight(""""total_time":60,"se_time":60,"pic_time":60""", "2330", "0040")))
        assertEquals(emptyList<String>(), codes(flight(""""total_time":70,"se_time":70,"pic_time":70""", "2330", "0040")))
    }

    @Test fun onlyChecksNightAndIfrOnAnFstdSession() =
        assertEquals(emptyList<String>(), codes(flight(""""total_time":0,"night_time":0""", "1000", "1200")))

    @Test fun writesTheTimesWithTheGivenFormat() =
        assertEquals("SE + ME 0h is not the total 1.5h",
            checkFlight(flight(""""total_time":90,"pic_time":90""")) { "${it / 60.0}h".replace(".0h", "h") }.first().message)

    @Test fun readsHhmmTimesOnly() {
        assertEquals(90, blockMinutes("1000", "1130"))
        assertEquals(null, blockMinutes("10:00", "1130"))
        assertEquals(null, blockMinutes("", "1130"))
        assertEquals(null, blockMinutes("2500", "1130"))
    }

    @Test fun listsOnlyTheFlightsWithIssues() {
        val ok = flight(""""total_time":60,"se_time":60,"pic_time":60""")
        val bad = flight(""""total_time":60,"pic_time":60""")
        assertEquals(listOf(bad), checkLogbook(listOf(ok, bad, ok)) { "$it" }.map { it.first })
    }
}
