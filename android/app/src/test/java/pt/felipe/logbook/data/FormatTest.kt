package pt.felipe.logbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test fun formatsLikeTheWebLogbook() {
        assertEquals("01:30", formatTime(90, 1))
        assertEquals("1:30", formatTime(90, 2))
        assertEquals("1:30", formatTime(90, 0))
        assertEquals("1.5", formatTime(90, 3))
        assertEquals("0.8", formatTime(45, 3))
        assertEquals("", formatTime(0, 1))
        assertEquals("00:00", formatTime(0, 1, formatZero = true))
        assertEquals("125:05", formatTime(7505, 1))
    }

    @Test fun parsesLikeTheWebLogbook() {
        assertEquals(90, parseTime("1:30"))
        assertEquals(90, parseTime("1.5"))
        assertEquals(90, parseTime("1,5"))
        assertEquals(90, parseTime("1.5", 3))
        assertEquals(45, parseTime("45"))
        assertEquals(0, parseTime(""))
        assertEquals(0, parseTime("abc"))
    }

    @Test fun masksTimeInput() {
        assertEquals("1:30", maskTimeInput("130", 1))
        assertEquals("12:30", maskTimeInput("12:3x0", 1))
        assertEquals("1.5", maskTimeInput("1,5", 3))
    }

    @Test fun blockTimeCrossesMidnight() {
        assertEquals(70, blockMinutes("1130", "1240"))
        assertEquals(60, blockMinutes("2330", "0030"))
        assertNull(blockMinutes("113", "1240"))
    }

    @Test fun datesUseTheSettingsFormat() {
        assertEquals("02/06/2026", formatDate("2026-06-02", "DD/MM/YYYY"))
        assertEquals("2026-06-02", formatDate("2026-06-02", "YYYY-MM-DD"))
    }
}
