package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.AdminHit
import app.pillion.nav.search.LandmarkIndex
import app.pillion.nav.search.LandmarkMatch
import app.pillion.nav.search.LandmarkTile
import app.pillion.nav.search.PoiCandidate
import app.pillion.nav.search.PositionCheck
import app.pillion.nav.search.PositionFamily
import app.pillion.nav.search.Severity
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Landmark pack parsing, strict name identity and position checks on a synthetic tile (fake data shaped like
 * the real pack; coordinates are made up, not the real malls).
 */
class PositionCheckTest {
    private val oy = 14.0; private val ox = 120.5

    /** Square outline of half-size [h] degrees around (lat, lon), encoded like osm_landmarks.py. */
    private fun square(lat: Double, lon: Double, h: Double): String {
        val pts = listOf(lat - h to lon - h, lat - h to lon + h, lat + h to lon + h, lat + h to lon - h)
        val out = ArrayList<Int>(); var py = 0; var px = 0
        pts.forEachIndexed { i, (la, lo) ->
            val y = ((la - oy) * 1e5).roundToInt(); val x = ((lo - ox) * 1e5).roundToInt()
            if (i == 0) { out += y; out += x } else { out += y - py; out += x - px }
            py = y; px = x
        }
        return "o" + out.joinToString(",")
    }

    private fun e5(v: Double, o: Double) = ((v - o) * 1e5).roundToInt().toString()
    private fun lLine(id: String, cat: String, name: String, lat: Double, lon: Double, h: Double?, alts: String = "",
                      tags: String = "", wd: String = "", wdPos: String = ""): String {
        val hh = h ?: 0.0
        val bbox = listOf(e5(lat - hh, oy), e5(lon - hh, ox), e5(lat + hh, oy), e5(lon + hh, ox)).joinToString(",")
        return listOf("L", id, cat, name, alts, "", "", wd, e5(lat, oy), e5(lon, ox), bbox,
            if (h == null) "" else square(lat, lon, h), wdPos, tags).joinToString("\t")
    }

    // "City" mall (big), "Marketmall" 3 km north (small), a Savemore, a Wikidata-only hospital, an entrance and a stack.
    private val tileText = listOf(
        "#landmarks\t1\t14\t120.5",
        lLine("r1", "mall", "SM City Testville", 14.30, 120.95, 0.0015, alts = "SM Testville Mall",
            tags = "addr:city=Testville;addr:province=Cavite", wd = "Q100", wdPos = "${e5(14.3005, oy)},${e5(120.9502, ox)},Q100,imported"),
        lLine("w2", "mall", "SM Marketmall Testville", 14.327, 120.96, 0.0004, tags = "addr:city=Testville"),
        lLine("n3", "supermarket", "SM Savemore Testville", 14.31, 120.94, null),
        lLine("w4", "university", "De La Test University", 14.20, 120.80, 0.003),
        listOf("W", "Q200", "hospital", "Testville Medical Center", "", e5(14.25, oy), e5(120.90, ox), "Testville", "none").joinToString("\t"),
        listOf("A", "n9", "parking_entrance", "0:0", e5(14.2986, oy), e5(120.95, ox), "access=yes;motorcycle=yes", "").joinToString("\t"),
        listOf("S", "stack", e5(14.4, oy), e5(120.7, ox), "12", "A / B / C").joinToString("\t"),
        listOf("S", "place", e5(14.35, oy), e5(120.92, ox), "0", "Testville (city)").joinToString("\t"),
        listOf("S", "placeholder", e5(14.36, oy), e5(120.93, ox), "142", "5 towns: X / Y").joinToString("\t"),
    ).joinToString("\n") + "\n"

    private val tile = LandmarkTile(tileText)
    private val index = LandmarkIndex(listOf(tile))
    private val city = tile.landmarks[0]

    @Test fun parsesTile() {
        assertEquals(5, tile.landmarks.size)
        assertEquals("relation/8646163", LandmarkTile("#landmarks\t1\t14\t120.5\n" + lLine("r8646163", "mall", "X Y", 14.3, 120.9, 0.001)).landmarks[0].ref)
        assertTrue(city.hasOutline)
        assertTrue(city.contains(LatLng(14.30, 120.95)))
        assertFalse(city.contains(LatLng(14.305, 120.95)))
        val d = city.distanceM(LatLng(14.3025, 120.95))           // 0.001° north of the edge
        assertTrue(d in 100.0..125.0, "distance $d")
        assertEquals("Q100", city.wikidata)
        assertEquals("imported", city.wikidataRef)
        assertEquals(1, city.arrivals.size)
        assertEquals("parking_entrance", city.arrivals[0].kind)
        assertEquals("yes", city.arrivals[0].tags["motorcycle"])
        assertEquals("wikidata", tile.landmarks[4].source)
        assertEquals(3, tile.suspects.size)
    }

    @Test fun strictNames() {
        val adm = LandmarkMatch.adminWords("Testville")
        assertTrue(LandmarkMatch.sameName("SM City Testville", "SM City Testville", adm))
        assertTrue(LandmarkMatch.sameName("Sm City Testville, Cavite", "SM City Testville", LandmarkMatch.adminWords("Testville", "Cavite")))
        assertTrue(LandmarkMatch.sameName("SM Market Mall Testville", "SM Marketmall Testville", adm))
        assertFalse(LandmarkMatch.sameName("SM City Testville", "SM Marketmall Testville", adm))
        assertFalse(LandmarkMatch.sameName("SM Marketmall Testville", "SM City Testville", adm))
        assertFalse(LandmarkMatch.sameName("SM Savemore Testville", "SM City Testville", adm))
        assertFalse(LandmarkMatch.sameName("SM Testville", "SM City Testville", adm))
        // different branch words on both sides are never the same, even when both are admin words
        assertFalse(LandmarkMatch.sameName("SM City San Pablo", "SM City Santa Rosa",
            LandmarkMatch.adminWords("San Pablo"), LandmarkMatch.adminWords("Santa Rosa")))
        assertFalse(LandmarkMatch.sameName("SM", "SM Testville", adm))
        // accents
        assertTrue(LandmarkMatch.sameName("SM City Dasmarinas", "SM City Dasmariñas", emptySet()))
        // named premises
        assertTrue(LandmarkMatch.namesInside("Jollibee SM City Testville", "SM City Testville", adm))
        assertFalse(LandmarkMatch.namesInside("SM City Testville Cavite", "SM City Testville", LandmarkMatch.adminWords("Cavite")))
        assertEquals(listOf("mcdonald"), LandmarkMatch.words("McDonald's"))
        assertFalse(LandmarkMatch.namesInside("McDonald's SM City Testville", "McDonald's", adm))   // one real word
        assertFalse(LandmarkMatch.namesInside("Jollibee SM City San Pablo", "San Pablo", LandmarkMatch.adminWords("San Pablo City")))
        // the most specific premises wins over a shorter property name inside the candidate's name
        val extra = LandmarkTile("#landmarks\t1\t14\t120.5\n" + lLine("w7", "station", "Jeepney Terminal", 14.5, 120.6, 0.0002) + "\n")
        val prem = LandmarkMatch.identify("Jeepney Terminal - SM City Testville", null, null, tile.landmarks + extra.landmarks, adm)
        assertEquals(listOf("r1"), prem.map { it.landmark.id })
        val hits = LandmarkMatch.identify("SM City Testville", null, null, tile.landmarks, adm)
        assertEquals(listOf("r1"), hits.map { it.landmark.id })
        assertEquals(listOf("w2"), LandmarkMatch.identify("SM Marketmall Testville", null, null, tile.landmarks, adm).map { it.landmark.id })
        assertEquals(listOf("r1"), LandmarkMatch.identify("Whatever", null, "Q100", tile.landmarks).map { it.landmark.id })
    }

    private fun cand(name: String, lat: Double, lon: Double, cat: String? = "shopping_mall", city: String? = "Testville", id: String? = null) =
        PoiCandidate(name, lat, lon, "overture", "meta", cat, claimedCity = city, id = id)

    @Test fun insideIsQuiet() {
        val r = PositionCheck.check(cand("SM City Testville", 14.3002, 120.9498), index)
        assertEquals(PositionFamily.PROPERTY, r.family)
        assertTrue(r.has("inside_property"))
        assertNull(r.proposed)
        assertEquals("relation/1", r.property!!.osm)
        assertTrue(r.property!!.inside)
        assertTrue(r.has("wikidata_agrees"))
        assertEquals(Severity.INFO, r.worst)
    }

    @Test fun farPointGetsProposal() {
        // listed 3.6 km away from the right mall: flagged + proposal at the outline's inside point, nothing averaged
        val r = PositionCheck.check(cand("SM City Testville", 14.3325, 120.95), index)
        val e = r.evidence.first { it.kind == "outside_property" }
        assertEquals(Severity.BAD, e.severity)
        assertTrue(e.distanceM!! > 3000, "${e.distanceM}")
        val p = assertNotNull(r.proposed)
        assertEquals("relation/1", p.property)
        assertTrue(city.contains(LatLng(p.lat, p.lon)))
        assertTrue(Geo.distance(LatLng(p.lat, p.lon), city.rep) < 1.0)
    }

    @Test fun withinToleranceIsNear() {
        val r = PositionCheck.check(cand("SM City Testville", 14.3025, 120.95), index)   // ~110 m outside
        assertTrue(r.has("near_property"))
        assertNull(r.proposed)
        val r2 = PositionCheck.check(cand("SM City Testville", 14.3035, 120.95), index)  // ~220 m outside
        assertTrue(r2.has("outside_property"))
    }

    @Test fun marketmallIsNotCity() {
        // a point at the Marketmall named "SM City Testville" -> checked against City (3 km), not Marketmall
        val r = PositionCheck.check(cand("SM City Testville", 14.327, 120.96), index)
        assertEquals("relation/1", r.property!!.osm)
        assertTrue(r.has("outside_property"))
        val r2 = PositionCheck.check(cand("SM Marketmall Testville", 14.327, 120.96), index)
        assertEquals("way/2", r2.property!!.osm)
        assertTrue(r2.has("inside_property"))
        // Savemore matches only its own node
        val r3 = PositionCheck.check(cand("SM Savemore Testville", 14.3101, 120.9401, "supermarket"), index)
        assertEquals("node/3", r3.property!!.osm)
        assertTrue(r3.has("landmark_point_agrees"))
    }

    @Test fun shopInsideNamedMall() {
        val ok = PositionCheck.check(cand("Jollibee SM City Testville", 14.3001, 120.9501, "fast_food_restaurant"), index)
        assertTrue(ok.has("inside_property"), "$ok")
        val bad = PositionCheck.check(cand("Jollibee SM City Testville", 14.31, 120.97, "fast_food_restaurant"), index)
        assertTrue(bad.has("outside_property"))
        assertNotNull(bad.proposed)
        assertEquals(PositionFamily.POINT, bad.family)
    }

    @Test fun chainNameNeverProposes() {
        val t = LandmarkTile("#landmarks\t1\t14\t120.5\n" +
            lLine("w11", "supermarket", "Robinsons Supermarket", 14.10, 120.60, 0.0005) + "\n" +
            lLine("w12", "supermarket", "Robinsons Supermarket", 14.45, 120.95, 0.0005) + "\n")
        val c = cand("Robinsons Supermarket", 14.14, 120.60, "supermarket", city = null)
        // only w11 is within reach of the list given, but the population knows the name twice
        val r = PositionCheck.check(c, listOf(t.landmarks[0]), population = t.landmarks)
        assertTrue(r.has("outside_property"))
        assertTrue(r.has("chain_name"))
        assertNull(r.proposed)
    }

    @Test fun noLandmark() {
        val r = PositionCheck.check(cand("Al Dente", 14.3, 120.95, "restaurant"), index)
        assertTrue(r.has("no_landmark"))
        assertNull(r.property); assertNull(r.proposed)
    }

    @Test fun wikidataOnlyNeverProposes() {
        val r = PositionCheck.check(cand("Testville Medical Center", 14.27, 120.90, "hospital"), index)
        assertTrue(r.has("far_from_landmark"))
        assertEquals(Severity.WARN, r.evidence.first { it.kind == "far_from_landmark" }.severity)
        assertNull(r.proposed)
    }

    @Test fun adminChecks() {
        val fake: (Double, Double) -> AdminHit? = { lat, _ -> if (lat > 14.32) AdminHit("Imus", "Cavite") else AdminHit("Testville", "Cavite") }
        val r = PositionCheck.check(cand("SM City Testville", 14.3325, 120.95), index, fake)
        val e = r.evidence.first { it.kind == "outside_admin" }
        assertEquals(Severity.BAD, e.severity)           // the name says Testville too
        assertTrue(e.text.contains("Imus"))
        val ok = PositionCheck.check(cand("SM City Testville", 14.3002, 120.9498, city = "Testville City, Cavite"), index, fake)
        assertFalse(ok.has("outside_admin"))
        // listing city wrong, name and point agree
        val r2 = PositionCheck.check(cand("Imus Bakery", 14.33, 120.95, "bakery", city = "Testville"), index, fake)
        assertTrue(r2.has("branch_name_conflict"))
        // no admin data -> no admin evidence
        assertFalse(PositionCheck.check(cand("SM City Testville", 14.3325, 120.95), index, null).has("outside_admin"))
    }

    @Test fun suspectCoordinates() {
        val r = PositionCheck.check(cand("Some Shop", 14.4, 120.7, "shop"), index)
        assertEquals(Severity.WARN, r.evidence.first { it.kind == "stacked_coordinates" }.severity)
        val t = PositionCheck.check(cand("Other Shop", 14.36, 120.93, "shop"), index)
        assertEquals(Severity.WARN, t.evidence.first { it.kind == "admin_centroid" }.severity)
        assertFalse(PositionCheck.check(cand("Other Shop", 14.361, 120.93, "shop"), index).has("admin_centroid"))
        assertEquals(Severity.INFO, PositionCheck.check(cand("Other Shop", 14.35, 120.92, "shop"), index).evidence.first { it.kind == "admin_centroid" }.severity)
    }

    @Test fun duplicateBranches() {
        val a = cand("Al Dente", 14.30, 120.95, "restaurant", id = "a")
        val b = cand("Al Dente", 14.33, 120.95, "restaurant", id = "b")
        val c = cand("Al Dente", 14.3005, 120.95, "restaurant", id = "c")
        val r = PositionCheck.check(a, index, others = listOf(a, b, c))
        val e = r.evidence.first { it.kind == "duplicate_branch" }
        assertTrue(e.distanceM!! > 3000)
    }

    @Test fun families() {
        assertEquals(PositionFamily.PROPERTY, PositionCheck.family("shopping_mall"))
        assertEquals(PositionFamily.PROPERTY, PositionCheck.family("college_university"))
        assertEquals(PositionFamily.PROPERTY, PositionCheck.family("hospital"))
        assertEquals(PositionFamily.POINT, PositionCheck.family("fast_food_restaurant"))
        assertEquals(PositionFamily.POINT, PositionCheck.family("motorcycle_repair"))
        assertEquals(PositionFamily.AREA, PositionCheck.family("city"))
        assertEquals(PositionFamily.POINT, PositionCheck.family("city_hall"))
    }
}
