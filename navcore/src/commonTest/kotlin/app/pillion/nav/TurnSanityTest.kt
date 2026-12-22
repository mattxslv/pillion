package app.pillion.nav

import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Polyline
import app.pillion.nav.route.Maneuver
import app.pillion.nav.route.ManeuverType
import app.pillion.nav.route.Route
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * "It shows I'm turning right while I go straight" (rider, 2026-12-22). Valhalla routes in Metro Manila had
 * "Turn right" at 10°, "Make a sharp right" at 3°, "Turn left" where the route drifted right (tools: turn
 * audit of 8 routes). Such maneuvers must show the fork arrow (Keep right/left), real turns must not change.
 */
class TurnSanityTest {
    private val lat0 = 14.65; private val lon0 = 121.03
    private val mLat = 1.0 / 111_320.0
    private val mLon = 1.0 / (111_320.0 * kotlin.math.cos(lat0 * kotlin.math.PI / 180))
    /** Points from (east, north) offsets in metres. */
    private fun pl(vararg en: Pair<Double, Double>) = Polyline(en.map { (e, n) -> LatLng(lat0 + n * mLat, lon0 + e * mLon) })
    private fun route(p: Polyline, at: Double, t: ManeuverType, text: String) = Route(p, listOf(
        Maneuver(0.0, ManeuverType.DEPART, "", "Depart"),
        Maneuver(at, t, "Luzon Avenue", text),
        Maneuver(p.length, ManeuverType.ARRIVE, "", "Arrive"),
    ))

    @Test fun nearlyStraightRightBecomesKeepRight() {
        // 400 m north with an 8° kink at 200 m, "Turn right" there.
        val p = pl(0.0 to 0.0, 0.0 to 200.0, 28.0 to 400.0)
        val m = route(p, 200.0, ManeuverType.RIGHT, "Turn right onto Luzon Avenue.").maneuvers[1]
        assertEquals(ManeuverType.KEEP_RIGHT, m.type)
        assertEquals("Keep right onto Luzon Avenue.", m.instruction)
        assertEquals("Luzon Avenue", m.street)
    }

    @Test fun sharpRightOnAStraightRoadBecomesKeepRight() {
        val p = pl(0.0 to 0.0, 0.0 to 200.0, 5.0 to 400.0)
        assertEquals(ManeuverType.KEEP_RIGHT, route(p, 200.0, ManeuverType.SHARP_RIGHT, "Make a sharp right toward Pasig City.").maneuvers[1].type)
    }

    @Test fun leftThatDriftsRightKeepsItsSideAsKeepLeft() {
        val p = pl(0.0 to 0.0, 0.0 to 200.0, 20.0 to 400.0)
        val m = route(p, 200.0, ManeuverType.LEFT, "Turn left toward Cubao.").maneuvers[1]
        assertEquals(ManeuverType.KEEP_LEFT, m.type)
        assertEquals("Keep left toward Cubao.", m.instruction)
    }

    @Test fun realTurnsUnchanged() {
        val p = pl(0.0 to 0.0, 0.0 to 200.0, 200.0 to 200.0)                    // 90° right
        assertEquals(ManeuverType.RIGHT, route(p, 200.0, ManeuverType.RIGHT, "Turn right.").maneuvers[1].type)
        val q = pl(0.0 to 0.0, 0.0 to 200.0, -150.0 to 260.0)                    // ~70° left
        assertEquals(ManeuverType.LEFT, route(q, 200.0, ManeuverType.LEFT, "Turn left.").maneuvers[1].type)
        val b = pl(0.0 to 0.0, 0.0 to 200.0, 90.0 to 380.0)                     // ~27° bear right
        assertEquals(ManeuverType.SLIGHT_RIGHT, route(b, 200.0, ManeuverType.SLIGHT_RIGHT, "Bear right.").maneuvers[1].type)
    }

    @Test fun slipLaneThatCurvesLaterStaysATurn() {
        // Leaves the road almost straight, then curves 90° right 100 m later (a turning slip lane).
        val p = pl(0.0 to 0.0, 0.0 to 200.0, 3.0 to 300.0, 200.0 to 300.0)
        assertEquals(ManeuverType.RIGHT, route(p, 200.0, ManeuverType.RIGHT, "Turn right.").maneuvers[1].type)
    }

    @Test fun keepAndExitAreLeftAlone() {
        val p = pl(0.0 to 0.0, 0.0 to 400.0)
        assertEquals(ManeuverType.KEEP_RIGHT, route(p, 200.0, ManeuverType.KEEP_RIGHT, "Keep right.").maneuvers[1].type)
        assertEquals(ManeuverType.EXIT_LEFT, route(p, 200.0, ManeuverType.EXIT_LEFT, "Take the exit on the left.").maneuvers[1].type)
    }
}
