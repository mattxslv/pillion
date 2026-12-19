package app.pillion.nav

import app.pillion.nav.guidance.NavStatus
import app.pillion.nav.guidance.NavigationSession
import app.pillion.nav.route.GraphRouter
import app.pillion.nav.sim.GpsSimConfig
import app.pillion.nav.sim.GpsSimulator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NavigationSessionTest {
    private val route = Fixtures.qcRoute()
    private val roads = Fixtures.qcRoads()

    private fun ride(sim: GpsSimulator, nav: NavigationSession, ms: Long, each: (Long) -> Unit = {}) {
        var t = 0L
        while (t < ms) {
            sim.step(100).forEach { nav.onFix(it) }
            nav.tick(sim.timeMs)
            each(sim.timeMs)
            t += 100
        }
    }

    @Test fun rides_the_whole_route_and_arrives() {
        val sim = GpsSimulator(route.polyline, roads)
        val nav = NavigationSession(GraphRouter(roads)).also { it.start(route) }
        var lastRemaining = Double.MAX_VALUE
        val maneuversSeen = HashSet<Int>()
        ride(sim, nav, 30 * 60_000L) { now ->
            val s = nav.state(now)
            if (s.status == NavStatus.NAVIGATING) {
                assertTrue(s.remainingM <= lastRemaining + 1.0, "remaining distance must not grow on route")
                lastRemaining = s.remainingM
                s.nextManeuver?.let { maneuversSeen += route.maneuvers.indexOf(it) }
            }
        }
        val end = nav.state(sim.timeMs)
        assertEquals(NavStatus.ARRIVED, end.status, "last event: ${end.lastEvent}")
        assertEquals(0, end.rerouteCount, "no reroutes expected on a clean ride")
        assertTrue(maneuversSeen.size >= route.maneuvers.size - 2, "saw ${maneuversSeen.size} maneuvers")
    }

    @Test fun eta_and_distance_to_next_are_sane() {
        val sim = GpsSimulator(route.polyline, roads)
        val nav = NavigationSession(GraphRouter(roads)).also { it.start(route) }
        ride(sim, nav, 60_000)
        val s = nav.state(sim.timeMs)
        assertEquals(NavStatus.NAVIGATING, s.status)
        assertTrue(s.along > 100, "should have progressed, along=${s.along}")
        assertTrue(s.distanceToNextM >= 0 && s.distanceToNextM < route.length)
        assertTrue(s.remainingS > 0 && s.remainingS < 3600)
        assertEquals(route.length - s.along, s.remainingM, 1.0)
    }

    @Test fun gps_loss_is_reported_and_position_dead_reckons() {
        val sim = GpsSimulator(route.polyline, roads)
        val nav = NavigationSession(GraphRouter(roads)).also { it.start(route) }
        ride(sim, nav, 40_000)
        val before = nav.state(sim.timeMs).along
        sim.loseSignal(8_000)
        ride(sim, nav, 5_000)
        val lost = nav.state(sim.timeMs)
        assertEquals(NavStatus.GPS_LOST, lost.status)
        assertTrue(lost.along > before + 10, "dead reckoning should advance along the route")
        ride(sim, nav, 6_000)
        assertEquals(NavStatus.NAVIGATING, nav.state(sim.timeMs).status)
    }

    @Test fun wrong_turn_triggers_reroute_and_new_route_reaches_destination() {
        val sim = GpsSimulator(route.polyline, roads, GpsSimConfig(noiseM = 1.0))
        val nav = NavigationSession(GraphRouter(roads)).also { it.start(route) }
        // Elliptical Road has few drivable side exits; keep riding until a side road comes up.
        var deviated = false
        repeat(30) { if (!deviated) { ride(sim, nav, 10_000); deviated = sim.deviate() } }
        assertTrue(deviated, "simulator should find a side road to take")
        var sawOffRoute = false
        var t = 0L
        while (t < 240_000 && nav.state(sim.timeMs).rerouteCount == 0) {
            sim.step(100).forEach { nav.onFix(it) }
            if (nav.state(sim.timeMs).status == NavStatus.OFF_ROUTE) sawOffRoute = true
            t += 100
        }
        val s = nav.state(sim.timeMs)
        assertTrue(s.rerouteCount >= 1, "expected a reroute, last event: ${s.lastEvent}")
        assertTrue(sawOffRoute, "OFF_ROUTE should be visible before the reroute lands")
        assertEquals("offline-graph", s.route!!.source)
        // Obey the new route (and any further reroutes) and finish the ride.
        sim.follow(s.route!!.polyline)
        var followed = s.route
        ride(sim, nav, 30 * 60_000L) {
            val cur = nav.route
            if (cur != null && cur !== followed) { followed = cur; sim.follow(cur.polyline) }
        }
        assertEquals(NavStatus.ARRIVED, nav.state(sim.timeMs).status, nav.state(sim.timeMs).lastEvent)
    }

    @Test fun pause_stops_the_bike() {
        val sim = GpsSimulator(route.polyline, roads)
        repeat(300) { sim.step(100) }
        sim.pause()
        repeat(100) { sim.step(100) }
        val at = sim.along
        repeat(50) { sim.step(100) }
        assertEquals(at, sim.along, 0.01)
        assertEquals(0.0, sim.speedMps, 0.01)
        sim.resume()
        repeat(50) { sim.step(100) }
        assertTrue(sim.along > at)
    }

    @Test fun remaining_time_moves_toward_the_riders_real_pace() {
        // Router says 60 km/h; the rider actually does ~20 km/h. After a while the ETA must follow the rider.
        val fast = app.pillion.nav.route.Route(route.polyline, route.maneuvers, durationS = route.length / (60 / 3.6), source = "test")
        val sim = GpsSimulator(route.polyline, roads, GpsSimConfig(cruiseKmh = 20.0, noiseM = 0.0))
        val nav = NavigationSession(GraphRouter(roads)).also { it.start(fast) }
        val early = run { ride(sim, nav, 60_000L); nav.state(sim.timeMs) }
        val routeOnlyEarly = fast.durationS!! * early.remainingM / fast.length
        assertEquals(routeOnlyEarly, early.remainingS, 1.0, "first minute: router estimate only")
        ride(sim, nav, 9 * 60_000L)
        val later = nav.state(sim.timeMs)
        val routeOnly = fast.durationS!! * later.remainingM / fast.length
        val riderOnly = later.remainingM / (20 / 3.6)
        assertTrue(later.remainingS > routeOnly * 1.3, "blended ${later.remainingS} vs router $routeOnly")
        assertTrue(later.remainingS < riderOnly * 1.1, "blended ${later.remainingS} vs rider pace $riderOnly")
    }
}
