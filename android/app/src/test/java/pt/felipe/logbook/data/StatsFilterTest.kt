package pt.felipe.logbook.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.felipe.logbook.engine.str
import java.time.LocalDate

class StatsFilterTest {
    private fun o(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private val flights = listOf(
        o("""{"uuid":"a","date":"2025-02-01","aircraft":{"model":"C152","reg_name":"CS-AAA"},"departure":{"place":"LPCS"},"arrival":{"place":"LPPT"},"tags":"club, night"}"""),
        o("""{"uuid":"b","date":"2025-06-01","aircraft":{"model":"PA28","reg_name":"CS-BBB"},"departure":{"place":"LPPT"},"arrival":{"place":"LPCS"},"tags":"night"}"""),
        o("""{"uuid":"c","date":"2026-01-05","sim":{"type":"FNPT II"},"tags":""}"""),
    )
    private val models = listOf(o("""{"model":"C152","category":"SEP, Trainer"}"""), o("""{"model":"PA28","category":"SEP"}"""))
    private val aircrafts = listOf(o("""{"reg":"CS-BBB","category":"Club"}"""))
    private val all = StatsFilter(LocalDate.of(1903, 12, 17), LocalDate.of(2030, 1, 1))

    private fun ids(f: StatsFilter) = filterStats(flights, f, models, aircrafts).map { it.str("uuid") }

    @Test fun datesAreInclusive() = assertEquals(listOf("b"), ids(all.copy(from = LocalDate.of(2025, 6, 1), to = LocalDate.of(2025, 6, 1))))
    @Test fun typesAlsoMatchSims() = assertEquals(listOf("a", "c"), ids(all.copy(types = setOf("C152", "FNPT II"))))
    @Test fun registrations() = assertEquals(listOf("b"), ids(all.copy(regs = setOf("CS-BBB"))))
    @Test fun categoryFromTypeOrRegistration() {
        assertEquals(listOf("a"), ids(all.copy(categories = setOf("Trainer"))))
        assertEquals(listOf("b"), ids(all.copy(categories = setOf("Club"))))
        assertEquals(listOf("c"), ids(all.copy(categories = setOf("FNPT II"))))
        assertEquals(emptyList<String>(), ids(all.copy(categories = setOf("Glider"))))
    }
    @Test fun tagsAnyOrAll() {
        assertEquals(listOf("a", "b"), ids(all.copy(tags = setOf("club", "night"))))
        assertEquals(listOf("a"), ids(all.copy(tags = setOf("club", "night"), tagsAll = true)))
    }
    @Test fun places() {
        assertEquals(listOf("a"), ids(all.copy(departures = setOf("LPCS"))))
        assertEquals(listOf("a", "b"), ids(all.copy(arrivals = setOf("LPCS", "LPPT"))))
    }
    @Test fun matchesValuesRules() {
        assertTrue(matchesValues("x", emptySet()))
        assertTrue(matchesValues("a, b", setOf("b")))
        assertFalse(matchesValues("a", setOf("a", "b"), all = true))
    }
}
