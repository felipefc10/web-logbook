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

    // Excel-style filter, sort and value list (fork).
    private fun inList(field: String, vararg v: String) = LogFilter(field, "in", v.joinToString("$VALUE_SEP"))

    @Test fun excelFilterKeepsTheTickedCells() {
        assertEquals(listOf("a", "c"), ids(inList("departure_place", "LPPT", "LEMD")))
        assertEquals(listOf("b", "c"), ids(inList("has_track", BLANK)))
    }
    @Test fun uuidsFilterKeepsTheListedFlights() = assertEquals(listOf("a", "c"), ids(LogFilter("uuid", "uuids", "c${VALUE_SEP}a")))
    @Test fun excelFilterSurvivesSavingAndReading() {
        val list = listOf(inList("departure_place", "LPPT", BLANK), LogFilter("uuid", "uuids", "a${VALUE_SEP}b"))
        assertEquals(list, decodeFilters(encodeFilters(list)))
    }
    @Test fun distinctValuesWithCountsSortedAndBlanksLast() {
        val place = cols[1]
        assertEquals(listOf("LEMD" to 1, "LPPR" to 1, "LPPT" to 1), distinctValues(place, all))
        assertEquals(listOf("⌖" to 1, BLANK to 2), distinctValues(cols[3], all))
        val total = Col("t", "T", "", 10.dp, { it.int("time.total_time").toString() }, minutes = { it.int("time.total_time") })
        assertEquals(listOf("0", "30", "90"), distinctValues(total, all).map { it.first }) // as numbers, not text
    }
    @Test fun sortsLikeExcel() {
        assertEquals(listOf("c", "b", "a"), sortFlights(all, cols[2], ascending = true).map { it.str("uuid") })
        assertEquals(listOf("c", "b", "a"), sortFlights(all, cols[0], ascending = false).map { it.str("uuid") })
    }
    // Upstream's dateWithDepartureTimeComparator cases.
    @Test fun sameDayFlightsSortByDepartureTime() {
        val late = flight("""{"uuid":"late","date":"2012-09-21","departure":{"time":"0744"}}""")
        val early = flight("""{"uuid":"early","date":"2012-09-21","departure":{"time":"0458"}}""")
        val noTime = flight("""{"uuid":"none","date":"2012-09-21"}""")
        val dayBefore = flight("""{"uuid":"before","date":"2012-09-20","departure":{"time":"1200"}}""")
        val day = listOf(late, noTime, early, dayBefore)
        assertEquals(listOf("before", "none", "early", "late"), sortFlights(day, cols[0], ascending = true).map { it.str("uuid") })
        assertEquals(listOf("late", "early", "none", "before"), sortFlights(day, cols[0], ascending = false).map { it.str("uuid") })
        assertEquals(listOf("2012-09-20" to 1, "2012-09-21" to 3), distinctValues(cols[0], day)) // the filter still lists days
    }
    @Test fun countsOnlyFiltersThatApply() =
        assertEquals(2, activeFilters(listOf(inList("departure_place", "LPPT"), LogFilter("uuid", "uuids", "a"), LogFilter("gone", "contains", "x")), cols))
    @Test fun groupsDatesByYearAndMonthWithBlanksApart() {
        val values = listOf("01/03/2024" to 2, "15/03/2024" to 1, "10/01/2026" to 1, BLANK to 3)
        val iso = mapOf("01/03/2024" to "2024-03-01", "15/03/2024" to "2024-03-15", "10/01/2026" to "2026-01-10")
        val (years, blanks) = groupDates(values, iso)
        assertEquals(listOf("2024" to 3, "2026" to 1), years.map { it.label to it.count })
        assertEquals(listOf("March"), years[0].months.map { it.label })
        assertEquals(listOf("01/03/2024", "15/03/2024"), years[0].months[0].values.map { it.first })
        assertEquals(listOf(BLANK to 3), blanks)
    }
}
