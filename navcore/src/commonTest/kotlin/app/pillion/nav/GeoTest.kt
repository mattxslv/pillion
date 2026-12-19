package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Polyline
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeoTest {
    private val qc = LatLng(14.6516, 121.0493)

    @Test fun distance_and_bearing_are_consistent_with_offset() {
        for (b in listOf(0.0, 45.0, 90.0, 180.0, 270.0, 333.0)) {
            val p = Geo.offset(qc, b, 1000.0)
            assertEquals(1000.0, Geo.distance(qc, p), 0.5)
            assertEquals(0.0, Geo.angleDiff(b, Geo.bearing(qc, p)), 0.05)
        }
    }

    @Test fun one_degree_of_latitude_is_about_111_km() {
        assertEquals(111_195.0, Geo.distance(LatLng(14.0, 121.0), LatLng(15.0, 121.0)), 50.0)
    }

    @Test fun angle_diff_wraps() {
        assertEquals(20.0, Geo.angleDiff(350.0, 10.0), 1e-9)
        assertEquals(-20.0, Geo.angleDiff(10.0, 350.0), 1e-9)
        assertEquals(180.0, abs(Geo.angleDiff(0.0, 180.0)), 1e-9)
    }

    @Test fun polyline_projection_point_and_slice() {
        val a = qc
        val b = Geo.offset(a, 90.0, 500.0)
        val c = Geo.offset(b, 0.0, 300.0)
        val pl = Polyline(listOf(a, b, c))
        assertEquals(800.0, pl.length, 1.0)
        val q = Geo.offset(Geo.offset(a, 90.0, 200.0), 0.0, 10.0) // 10 m north of the first leg
        val p = pl.project(q)
        assertEquals(200.0, p.along, 1.0)
        assertEquals(10.0, p.offset, 0.5)
        assertEquals(0, p.segment)
        assertEquals(90.0, pl.bearingAt(100.0), 0.5)
        assertEquals(0.0, abs(Geo.angleDiff(0.0, pl.bearingAt(650.0))), 0.5)
        assertEquals(0.0, Geo.distance(pl.pointAt(500.0), b), 1.0)
        assertEquals(3, pl.slice(400.0, 600.0).size)
        // The search window restricts the snap: a leg-2 point can't land past the window end.
        val onLeg2 = Geo.offset(b, 0.0, 150.0)
        assertTrue(pl.project(onLeg2, 0.0, 300.0).along <= 300.0 + 1e-6)
    }
}
