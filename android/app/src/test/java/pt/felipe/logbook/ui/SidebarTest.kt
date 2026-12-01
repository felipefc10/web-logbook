package pt.felipe.logbook.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SidebarTest {
    @Test
    fun narrowWidthsSnapToTheIconRail() {
        assertEquals(72f, sidebarWidth(10f, 240f))
        assertEquals(72f, sidebarWidth(125f, 240f))
    }

    @Test
    fun widerWidthsStayFullUpToTheWidthThatShowsEverything() {
        assertEquals(180f, sidebarWidth(126f, 240f))
        assertEquals(210f, sidebarWidth(210f, 240f))
        assertEquals(240f, sidebarWidth(900f, 240f))
        assertEquals(240f, sidebarWidth(Float.MAX_VALUE, 240f))
    }

    @Test
    fun aVeryNarrowContentWidthStillAllowsTheNarrowestFullSidebar() {
        assertEquals(180f, sidebarWidth(300f, 150f))
    }
}
