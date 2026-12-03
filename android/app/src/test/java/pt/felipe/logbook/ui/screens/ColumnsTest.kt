package pt.felipe.logbook.ui.screens

import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import pt.felipe.logbook.engine.arr
import pt.felipe.logbook.engine.str

class ColumnsTest {
    private fun col(f: String) = Col(f, f, "", 10.dp, { "" })
    private val all = listOf("date", "remarks", "tags", "custom_fields.x").map(::col)

    @Test fun savedOrderFirstAndAnUnlistedColumnBesideItsNeighbour() {
        val shown = visibleColumns(all, listOf("remarks", "gone", "date"), listOf("tags"))
        assertEquals(listOf("remarks", "custom_fields.x", "date"), shown.map { it.field })
    }

    @Test fun noProfileMeansEveryColumnInDefaultOrder() {
        assertEquals(all.map { it.field }, visibleColumns(all, emptyList(), emptyList()).map { it.field })
    }

    @Test fun readsTheProfileArraysFromSettings() {
        val s = Json.parseToJsonElement("""{"logbook_profile":{"table_columns":["tags","date"],"table_hidden_columns":["remarks"]}}""")
        val order = s.arr("logbook_profile.table_columns").map { it.str("") }
        assertEquals(listOf("tags", "date"), order)
        val hidden = s.arr("logbook_profile.table_hidden_columns").map { it.str("") }
        assertEquals(listOf("tags", "custom_fields.x", "date"), visibleColumns(all, order, hidden).map { it.field })
    }
}
