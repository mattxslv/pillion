package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.route.GraphRouter
import app.pillion.nav.route.ManeuverType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RouteAndRouterTest {
    private val route = Fixtures.qcRoute()
    private val roads = Fixtures.qcRoads()

    @Test fun valhalla_fixture_parses() {
        assertEquals(214, route.polyline.points.size)
        assertEquals(14, route.maneuvers.size)
        assertEquals(4387.0, route.length, 4387.0 * 0.01) // Valhalla summary: 4.387 km
        assertEquals(ManeuverType.DEPART, route.maneuvers.first().type)
        assertTrue(route.maneuvers.last().type.isArrival)
        assertTrue(route.maneuvers.zipWithNext().all { (a, b) -> a.along <= b.along })
        assertTrue(route.maneuvers.any { it.type == ManeuverType.RIGHT && it.street.contains("EDSA") })
    }

    @Test fun road_network_parses() {
        assertEquals(3951, roads.nodes.size)
        assertEquals(815, roads.ways.size)
        assertTrue(roads.ways.any { it.roundabout })
    }

    @Test fun offline_router_finds_a_plausible_route() {
        val r = assertNotNull(GraphRouter(roads).route(route.polyline.points.first(), route.destination, null))
        // The offline graph has no turn restrictions/access rules, so it may legitimately find a
        // shorter path than Valhalla; bound it by the straight-line distance and a detour factor.
        val crow = Geo.distance(route.polyline.points.first(), route.destination)
        assertTrue(r.length in crow..route.length * 1.6, "offline route ${r.length} m, crow $crow m, valhalla ${route.length} m")
        assertEquals(ManeuverType.DEPART, r.maneuvers.first().type)
        assertEquals(ManeuverType.ARRIVE, r.maneuvers.last().type)
        assertTrue(r.maneuvers.size >= 3)
        assertNotNull(r.durationS)
    }

    @Test fun offline_router_respects_one_way_streets() {
        val r = assertNotNull(GraphRouter(roads).route(route.polyline.points.first(), route.destination, null))
        val index = roads.nodes.withIndex().associate { it.value to it.index }
        val ids = r.polyline.points.mapNotNull { index[it] }
        var checked = 0
        for ((a, b) in ids.zipWithNext()) {
            if (roads.adjacency[a].any { it.to == b }) checked++
            else if (roads.adjacency[b].any { it.to == a }) error("route travels against a one-way between $a and $b")
        }
        assertTrue(checked > 10)
    }
}
