package pt.felipe.logbook.ui.screens

import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.str

class FiltersTest {
    private fun flight(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private val a = flight("""{"uuid":"a","date":"2024-03-01","departure":{"place":"LPPT"},"time":{"total_time":90},"has_track":1,"tags":"ferry, night"}""")
    private val b = flight("""{"uuid":"b","date":"2025-07-15","departure":{"place":"LPPR"},"time":{"total_time":30},"has_track":0,"tags":"night"}""")
    private val c = flight("""{"uuid":"c","date":"2026-01-10","departure":{"place":"LEMD"},"time":{"total_time":0},"has_track":0,"tags":""}""")
    private val all = listOf(a, b, c)

    private val cols = listOf(
        Col("date", "Date", "", 80.dp, { it.str("date") }, kind = Kind.DATE),
        Col("departure_place", "Place", "Departure", 50.dp, { it.str("departure.place") }),
        Col("total_time", "Total", "Total", 50.dp, { "" }, minutes = { it.int("time.total_time") }),
        Col("has_track", "⌖", "", 20.dp, { if (it.int("has_track") > 0) "⌖" else "" }, kind = Kind.YES_NO),
        Col("tags", "Tags", "", 80.dp, { it.str("tags") }, kind = Kind.TAGS),
    )

    private fun ids(vararg f: LogFilter) = applyFilters(all, cols, f.toList()).map { it.str("uuid") }

    @Test fun noFiltersKeepsEverything() = assertEquals(listOf("a", "b", "c"), ids())
    @Test fun textContainsIgnoresCase() = assertEquals(listOf("a", "b"), ids(LogFilter("departure_place", "contains", "lpp")))
    @Test fun datesBetweenMinAndMax() =
        assertEquals(listOf("b"), ids(LogFilter("date", ">=", "2025-01-01"), LogFilter("date", "<=", "2025-12-31")))
    @Test fun timeMinimum() = assertEquals(listOf("a", "b"), ids(LogFilter("total_time", ">=", "30")))
    @Test fun withAndWithoutTrack() {
        assertEquals(listOf("a"), ids(LogFilter("has_track", "equals", "true")))
        assertEquals(listOf("b", "c"), ids(LogFilter("has_track", "equals", "false")))
    }
    @Test fun everyChosenTagMustBePresent() {
        assertEquals(listOf("a", "b"), ids(LogFilter("tags", "equals", "night")))
        assertEquals(listOf("a"), ids(LogFilter("tags", "equals", "night, ferry")))
    }
    @Test fun aFilterOnAHiddenColumnIsIgnored() = assertEquals(listOf("a", "b", "c"), ids(LogFilter("remarks", "contains", "x")))
    @Test fun filtersSurviveBeingSaved() {
        val list = listOf(LogFilter("date", ">=", "2025-01-01"), LogFilter("tags", "equals", "night, ferry"))
        assertEquals(list, decodeFilters(encodeFilters(list)))
        assertEquals(emptyList<LogFilter>(), decodeFilters(""))
    }
}
