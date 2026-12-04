package pt.felipe.logbook.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** The same cases as the web logbook's util/crossCountry.test.js. */
class CrossCountryTest {
    @Test fun rule() {
        listOf(
            listOf("LPPT", "LPFR", "", 90, 90),
            listOf("LPCS", "LPCS", "", 90, 0),
            listOf("LPVL", "LPVL", "night, xc ", 60, 60),
            listOf("LPVL", "LPVL", "XCountry", 60, 0),
            listOf("LPPT", "", "", 60, 0),
            listOf("LPPT", "LPFR", "", 0, 0),
        ).forEach { (dep, arr, tags, total, want) ->
            assertEquals("$dep-$arr $tags", want, crossCountryOf(dep as String, arr as String, tags as String, total as Int))
        }
    }
}
