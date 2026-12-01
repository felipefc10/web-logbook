package pt.felipe.logbook.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.felipe.logbook.engine.Api
import java.time.LocalDate
import java.time.LocalDateTime

/** The cases of upstream's Currency/helpers.test.jsx, plus expiry and window edges. */
class CurrencyTest {
    private fun obj(s: String) = Api.json.parseToJsonElement(s) as JsonObject

    private val flights = listOf(
        obj("""{"date":"2026-05-10","aircraft":{"reg_name":"OK-ABC"},"time":{"total_time":120,"pic_time":120,"cc_time":120}}"""),
        obj("""{"date":"2026-05-15","aircraft":{"reg_name":"OK-ABC"},"time":{"total_time":60,"pic_time":60,"cc_time":60}}"""),
        obj("""{"date":"2026-05-20","aircraft":{"reg_name":"OK-ABC"},"time":{"total_time":180,"pic_time":180,"cc_time":0}}"""),
    )

    @Test fun metricValues() {
        val f = obj("""{"time":{"total_time":180,"pic_time":180,"cc_time":180},"landings":{"day":2,"night":1}}""")
        assertEquals(180, metricValue(f, "time.total_time"))
        assertEquals(3, metricValue(f, "landings.all"))
        assertEquals(1, metricValue(f, "landings.night"))
        assertEquals(0, metricValue(f, "time.ifr_time"))
    }

    @Test fun singleMetric() {
        val r = evaluateCurrency(flights, obj("""{"metric":"time.cc_time","comparison":">=","target_value":3,"time_frame":{"unit":"all_time"},"filters":""}"""), emptyList())!!
        assertEquals(180, r.current)
        assertTrue(r.meets)
        assertTrue(r.subs.isEmpty())
    }

    @Test fun subMetricTiedToMain() {
        val rule = obj("""{"metric":"time.cc_time","comparison":">=","target_value":3,"time_frame":{"unit":"all_time"},"filters":"",
            "sub_metrics":"[{\"id\":\"sub_pic\",\"metric\":\"time.pic_time\",\"comparison\":\">=\",\"target_value\":3}]"}""")
        val r = evaluateCurrency(flights, rule, emptyList())!!
        assertEquals(180, r.subs[0].current)
        assertTrue(r.meets)
    }

    @Test fun subMetricNotMet() {
        val rule = obj("""{"metric":"time.cc_time","comparison":">=","target_value":3,"time_frame":{"unit":"all_time"},"filters":"",
            "sub_metrics":"[{\"id\":\"sub_pic\",\"metric\":\"time.pic_time\",\"comparison\":\">=\",\"target_value\":4}]"}""")
        val r = evaluateCurrency(flights, rule, emptyList())!!
        assertTrue(r.mainMeets)
        assertFalse(r.subs[0].meets)
        assertFalse(r.meets)
    }

    @Test fun ninetyDayLandingsExpireNinetyDaysAfterThirdLastLanding() {
        val l = listOf(
            obj("""{"date":"2026-01-01","landings":{"day":1,"night":0}}"""),
            obj("""{"date":"2026-02-01","landings":{"day":2,"night":0}}"""),
            obj("""{"date":"2026-03-01","landings":{"day":1,"night":0}}"""),
        )
        val rule = obj("""{"metric":"landings.all","comparison":">=","target_value":3,"time_frame":{"unit":"days","value":90},"filters":""}""")
        assertEquals(LocalDate.of(2026, 5, 2), currencyExpiry(l, rule, emptyList(), LocalDate.of(2026, 3, 10)))
        val r = evaluateCurrency(l, rule, emptyList(), LocalDateTime.of(2026, 3, 10, 12, 0))!!
        assertEquals(4, r.current)
        assertTrue(r.meets)
    }

    @Test fun aircraftCategoryFilter() {
        val ac = listOf(obj("""{"reg":"OK-ABC","category":"SEP, Land"}"""))
        val rule = obj("""{"metric":"time.total_time","comparison":">=","target_value":1,"time_frame":{"unit":"all_time"},"filters":"sep"}""")
        assertEquals(360, evaluateCurrency(flights, rule, ac)!!.current)
        assertNull(evaluateCurrency(emptyList(), rule, ac))
    }

    @Test fun statusColours() {
        assertEquals("success", statusColor(true, 100.0, ">="))
        assertEquals("warning", statusColor(false, 80.0, ">="))
        assertEquals("error", statusColor(false, 10.0, ">"))
        assertEquals("success", statusColor(true, 10.0, "<="))
    }
}
