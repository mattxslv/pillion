package app.pillion.nav

import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Sun
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertTrue

/** Manila, 20 Dec 2026: sunrise ~06:13, sunset ~17:30 (PHT, UTC+8). */
class SunTest {
    private val manila = LatLng(14.6, 121.0)
    private fun alt(hhmm: String) = Sun.altitudeDeg(manila, ZonedDateTime.parse("2026-12-20T$hhmm:00+08:00").toInstant().toEpochMilli().toDouble())

    @Test fun day_and_night_in_manila() {
        assertTrue(alt("12:00") > 45, "noon ${alt("12:00")}")
        assertTrue(alt("17:10") > 0, "before sunset ${alt("17:10")}")
        assertTrue(alt("17:55") < -2, "after sunset ${alt("17:55")}")
        assertTrue(alt("23:00") < -30, "night ${alt("23:00")}")
        assertTrue(alt("05:50") < -2, "before sunrise ${alt("05:50")}")
        assertTrue(alt("06:40") > 0, "after sunrise ${alt("06:40")}")
    }
}
