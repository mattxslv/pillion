package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.route.Arrival
import app.pillion.nav.route.ArrivalFeature
import app.pillion.nav.route.ArrivalInput
import app.pillion.nav.route.ArrivalType
import app.pillion.nav.route.PersonalArrival
import app.pillion.nav.route.RouteEnd
import app.pillion.nav.route.SnapTier
import app.pillion.nav.route.SnappedEdge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArrivalTest {
    // A made-up 300 m x 200 m property (synthetic geometry, not real data).
    private val c = LatLng(14.30, 120.95)
    private fun off(e: Double, n: Double) = Geo.offset(Geo.offset(c, 90.0, e), 0.0, n)
    private val box = listOf(listOf(off(-150.0, -100.0), off(150.0, -100.0), off(150.0, 100.0), off(-150.0, 100.0), off(-150.0, -100.0)))
    private fun f(type: String, e: Double, n: Double, vararg tags: Pair<String, String>, label: String = "", id: String = type) =
        ArrivalFeature(off(e, n).lat, off(e, n).lon, type, tags.toMap(), label, id)

    @Test fun no_features_gives_roadside_at_the_place_with_display_point() {
        val p = Arrival.plan(ArrivalInput(c, "Some Shop", street = "Governor's Drive"))
        assertEquals(ArrivalType.ROADSIDE, p.chosen.type)
        assertEquals("Roadside on Governor's Drive", p.chosen.description)
        val loc = Arrival.valhallaLocation(p.chosen)
        assertTrue(loc.contains("\"display_lat\":14.3"), loc)
        assertTrue(loc.contains("exclude_tunnel"), loc)
        assertFalse(loc.contains("preferred_side"), loc)
        assertTrue(Arrival.valhallaLocation(p.chosen, preferSameSide = true).contains("\"preferred_side\":\"same\""))
    }

    @Test fun priority_order() {
        val feats = listOf(
            f("service_road_end", 150.0, 0.0, "highway" to "service", id = "drive"),
            f("gate", -150.0, 0.0, "barrier" to "gate", "access" to "yes", id = "gate"),
            f("parking_entrance", 0.0, -100.0, "amenity" to "parking_entrance", id = "pe"),
            f("parking", 50.0, 50.0, "amenity" to "motorcycle_parking", id = "moto"),
        )
        val base = ArrivalInput(c, "Mall", box, feats)
        val p = Arrival.plan(base)
        assertEquals(listOf("moto", "pe", "gate", "drive", "place"), p.candidates.map { it.id })
        assertEquals(ArrivalType.MOTO_PARKING_ENTRANCE, p.chosen.type)
        // A personal verified point beats all of them; a rider's own pin beats that.
        val withPersonal = Arrival.plan(base.copy(personal = PersonalArrival(14.301, 120.951, "Back gate")))
        assertEquals(ArrivalType.PERSONAL, withPersonal.chosen.type)
        assertEquals("Back gate", withPersonal.chosen.description)
        assertEquals(ArrivalType.MANUAL, Arrival.plan(base.copy(personal = PersonalArrival(14.301, 120.951), manual = off(10.0, 10.0))).chosen.type)
    }

    @Test fun parking_with_motorcycle_yes_counts_as_motorcycle_parking() {
        val p = Arrival.plan(ArrivalInput(c, "Mall", box, listOf(f("parking", 0.0, 0.0, "amenity" to "parking", "motorcycle" to "yes"))))
        assertEquals(ArrivalType.MOTO_PARKING_ENTRANCE, p.chosen.type)
    }

    @Test fun rejected_features() {
        val bad = listOf(
            f("gate", 0.0, -100.0, "barrier" to "gate", "access" to "private", id = "priv"),
            f("parking", 10.0, 10.0, "amenity" to "parking", "motorcycle" to "no", id = "nomoto"),
            f("service_road_end", 150.0, 0.0, "highway" to "service", "motor_vehicle" to "no", id = "nomv"),
            f("service_road_end", 150.0, 20.0, "highway" to "service", "vehicle" to "no", id = "noveh"),
            f("service_road_end", 150.0, 40.0, "highway" to "footway", id = "foot"),
            f("service_road_end", 150.0, 60.0, "highway" to "service", "service" to "emergency_access", id = "emerg"),
            f("entrance", 0.0, 100.0, "entrance" to "service", id = "svc"),
            f("entrance", 20.0, 100.0, "entrance" to "yes", label = "Delivery entrance", id = "deliv"),
            f("gate", -150.0, 0.0, "barrier" to "lift_gate", id = "noacc"),
            f("gate", -150.0, 20.0, "barrier" to "bollard", "access" to "yes", id = "bollard"),
        )
        val p = Arrival.plan(ArrivalInput(c, "Hospital", box, bad))
        assertEquals(bad.map { it.id }.toSet(), p.rejected.map { it.first.id }.toSet())
        assertEquals(ArrivalType.ROADSIDE, p.chosen.type)
        assertEquals(0.45, p.chosen.confidence)   // centre of a big property
    }

    @Test fun specific_access_tag_wins() {
        // access=private but motorcycle=yes: allowed; access=yes but motorcycle=no: not.
        assertNull(Arrival.rejectReason(f("gate", 0.0, 0.0, "barrier" to "gate", "access" to "private", "motorcycle" to "yes")))
        assertNotNull(Arrival.rejectReason(f("gate", 0.0, 0.0, "barrier" to "gate", "access" to "yes", "motorcycle" to "no")))
        assertNull(Arrival.rejectReason(f("gate", 0.0, 0.0, "barrier" to "gate", "access" to "customers")))
        assertNull(Arrival.rejectReason(f("gate", 0.0, 0.0, "barrier" to "entrance")))
    }

    @Test fun features_far_from_the_property_are_ignored() {
        val p = Arrival.plan(ArrivalInput(c, "Mall", box, listOf(f("parking_entrance", 0.0, -200.0, "amenity" to "parking_entrance"))))
        assertEquals(ArrivalType.ROADSIDE, p.chosen.type)
        // Without an outline: 80 m around the place.
        val q = Arrival.plan(ArrivalInput(c, "Shop", features = listOf(f("parking_entrance", 0.0, -60.0, "amenity" to "parking_entrance"))))
        assertEquals(ArrivalType.PARKING_ENTRANCE, q.chosen.type)
        assertTrue(q.chosen.confidence < ArrivalType.PARKING_ENTRANCE.baseConfidence)
    }

    @Test fun pedestrian_main_entrance_becomes_roadside_anchor() {
        val p = Arrival.plan(ArrivalInput(c, "Library", box, listOf(f("entrance", 0.0, -100.0, "entrance" to "main"))))
        assertEquals(ArrivalType.ROADSIDE, p.chosen.type)
        assertEquals("Roadside by the main entrance", p.chosen.description)
        assertEquals(off(0.0, -100.0).lat, p.chosen.display!!.lat, 1e-9)
    }

    @Test fun deterministic_regardless_of_input_order() {
        val feats = listOf(f("parking_entrance", 0.0, -100.0, "amenity" to "parking_entrance", id = "a"),
            f("parking_entrance", 0.0, 100.0, "amenity" to "parking_entrance", id = "b"))
        val a = Arrival.plan(ArrivalInput(c, "Mall", box, feats)).candidates.map { it.id }
        val b = Arrival.plan(ArrivalInput(c, "Mall", box, feats.reversed())).candidates.map { it.id }
        assertEquals(a, b)
    }

    @Test fun snap_tiers() {
        assertEquals(SnapTier.OK, Arrival.tier(10.0))
        assertEquals(SnapTier.INSPECT, Arrival.tier(40.0))
        assertEquals(SnapTier.CONFIRM, Arrival.tier(100.0))
        assertEquals(SnapTier.MANUAL, Arrival.tier(400.0))
        val cand = Arrival.plan(ArrivalInput(c, "Shop")).chosen
        val ok = Arrival.check(cand, RouteEnd(8.0, "right", null, SnappedEdge("residential")))
        assertEquals(SnapTier.OK, ok.tier); assertTrue(ok.reasons.isEmpty()); assertFalse(ok.needsConfirmation)
        val far = Arrival.check(cand, RouteEnd(120.0))
        assertTrue(far.needsConfirmation); assertEquals("snap_far", far.reasons.single().code); assertTrue(far.confidence <= 0.45)
        val manual = Arrival.check(cand, RouteEnd(500.0))
        assertEquals(SnapTier.MANUAL, manual.tier); assertTrue(manual.confidence <= 0.2)
    }

    @Test fun edge_problems() {
        val cand = Arrival.plan(ArrivalInput(c, "Shop")).chosen
        val mw = Arrival.check(cand, RouteEnd(5.0, edge = SnappedEdge("motorway")))
        assertTrue(mw.needsConfirmation); assertEquals(SnapTier.CONFIRM, mw.tier)
        val noMoto = Arrival.check(cand, RouteEnd(5.0, edge = SnappedEdge("primary", motorcycleAccess = false)))
        assertTrue(noMoto.needsConfirmation)
        val bridge = Arrival.check(cand, RouteEnd(5.0, edge = SnappedEdge("primary", bridge = true)))
        assertEquals(SnapTier.INSPECT, bridge.tier); assertTrue(bridge.confidence <= 0.4)
        val uturn = Arrival.check(cand, RouteEnd(5.0, "right", 120.0, SnappedEdge("trunk")))
        assertEquals(SnapTier.INSPECT, uturn.tier); assertTrue(uturn.reasons.any { "U-turn" in it.text })
        val privateService = Arrival.check(cand, RouteEnd(5.0, edge = SnappedEdge("service_other", "service_road", destinationOnly = true)))
        assertEquals(SnapTier.OK, privateService.tier); assertTrue(privateService.confidence < cand.confidence)
    }

    @Test fun contract_json() {
        val p = Arrival.plan(ArrivalInput(c, "Mall", box, listOf(f("parking_entrance", 0.0, -100.0, "amenity" to "parking_entrance", id = "e1")
            .copy(road = "Governor's Drive"))))
        val j = Arrival.toJson(p, Arrival.check(p.chosen, RouteEnd(12.0)), 12.0)
        assertTrue(j.contains("\"type\":\"parking_entrance\""), j)
        assertTrue(j.contains("\"description\":\"Parking entrance on Governor's Drive\""), j)
        assertTrue(j.contains("\"snapM\":12"), j)
        assertTrue(j.contains("\"entrances\":[{\"id\":\"e1\""), j)
    }
}
