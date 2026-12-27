package app.pillion.nav

import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.BranchState
import app.pillion.nav.search.Classification
import app.pillion.nav.search.Confidence
import app.pillion.nav.search.DestCandidate
import app.pillion.nav.search.NameMatch
import app.pillion.nav.search.PersonalPlace
import app.pillion.nav.search.PersonalPlaces
import app.pillion.nav.search.PlaceKind
import app.pillion.nav.search.PlaceText
import app.pillion.nav.search.PropertyEvidence
import app.pillion.nav.search.ReasonCode
import app.pillion.nav.search.SourceRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfidenceTest {
    private val qc = LatLng(14.676, 121.0437)
    private fun src(s: String, p: LatLng, id: String = "") = SourceRef(s, id, p, Confidence.upstreamOf(s))
    private fun cand(name: String, p: LatLng, vararg s: String, cat: String = "restaurant", street: String = "", city: String = "",
                     match: NameMatch = NameMatch.FULL, kind: PlaceKind = PlaceKind.BUSINESS) =
        DestCandidate(name, p, kind, match, s.map { src(it, p) }, cat, street, city)

    @Test fun upstreamCounting() {
        val p = LatLng(14.65, 121.03)
        // Nominatim, Photon and an offline OpenStreetMap index are ONE upstream.
        assertEquals(1, Confidence.independentSources(listOf(src("nominatim", p, "node/1"), src("photon", p, "node/1"), src("osm", p))))
        // Overture's Foursquare records and Foursquare itself: one.
        assertEquals(1, Confidence.independentSources(listOf(SourceRef("overture", "x", p, "foursquare"), SourceRef("foursquare", "y", p, "foursquare"))))
        assertEquals(2, Confidence.independentSources(listOf(src("overture", p), src("photon", p))))
        assertEquals("osm", Confidence.upstreamOf("OpenStreetMap (Photon)"))
        assertEquals("foursquare", Confidence.upstreamOf("Overture:Foursquare"))
    }

    @Test fun missingEvidenceIsNullNeverHigh() {
        val c = cand("Wing2X Korean Chicken", qc, "overture")
        Confidence.assess(c)
        assertNull(c.dims.address); assertNull(c.dims.admin); assertNull(c.dims.freshness); assertNull(c.dims.arrival); assertNull(c.dims.branch)
        assertTrue(c.dims.position!! < 0.8, "one source is not strong position evidence")
        assertEquals(Classification.NEEDS_CONFIRMATION, c.classification)
        assertTrue(c.reasons.any { it.code == ReasonCode.SINGLE_SOURCE })
    }

    @Test fun verifiedNeedsTwoUpstreamsOrGeometry() {
        val a = cand("Wing2X Korean Chicken", qc, "overture", "photon")
        Confidence.assess(a)
        assertEquals(Classification.VERIFIED, a.classification, a.reasons.toString())
        // Photon + Nominatim only: still one upstream.
        val b = cand("Kanto Freestyle", qc, "photon", "nominatim")
        Confidence.assess(b)
        assertEquals(Classification.NEEDS_CONFIRMATION, b.classification)
        // A property outline containing it is strong position evidence.
        val c = cand("SM City Fairview", qc, "overture", cat = "shopping mall", kind = PlaceKind.LANDMARK)
        c.property = PropertyEvidence("way/1", true, 0.0)
        Confidence.assess(c)
        assertEquals(Classification.VERIFIED, c.classification, c.reasons.toString())
        // Outside the named town: never verified.
        val d = cand("Wing2X Korean Chicken", qc, "overture", "photon").also { it.adminInside = false }
        Confidence.assess(d)
        assertEquals(Classification.NEEDS_CONFIRMATION, d.classification)
        assertTrue(d.reasons.any { it.code == ReasonCode.OUTSIDE_ADMIN })
    }

    @Test fun calibratedSingleSourcePaths() {
        // One OSM POI, the town the request names agrees: VERIFIED. Without the town: confirmation.
        val osm = cand("Kanto Freestyle Breakfast", qc, "photon", "nominatim").also { it.adminInside = true; it.adminLevel = 3 }
        Confidence.assess(osm)
        assertEquals(Classification.VERIFIED, osm.classification, osm.reasons.toString())
        val osmNoTown = cand("Kanto Freestyle Breakfast", qc, "photon")
        Confidence.assess(osmNoTown)
        assertEquals(Classification.NEEDS_CONFIRMATION, osmNoTown.classification)
        // One Overture record: only the BARANGAY agreeing is enough, a city is not.
        val brgy = cand("Wing2X Korean Chicken", qc, "overture").also { it.adminInside = true; it.adminLevel = 4 }
        Confidence.assess(brgy)
        assertEquals(Classification.VERIFIED, brgy.classification, brgy.reasons.toString())
        val city = cand("Wing2X Korean Chicken", qc, "overture").also { it.adminInside = true; it.adminLevel = 3 }
        Confidence.assess(city)
        assertEquals(Classification.NEEDS_CONFIRMATION, city.classification)
        // A placeholder / stacked coordinate is never verified, whatever else agrees.
        val stacked = cand("Wing2X Korean Chicken", qc, "overture", "photon").also { it.suspect = true }
        Confidence.assess(stacked)
        assertEquals(Classification.NEEDS_CONFIRMATION, stacked.classification)
        assertTrue(stacked.reasons.any { it.code == ReasonCode.ADMIN_CENTROID })
        // An OSM point of the same name agreeing = a second (osm) upstream for an Overture record.
        val agrees = cand("Wing2X Korean Chicken", qc, "overture").also { it.osmPointAgrees = true }
        Confidence.assess(agrees)
        assertEquals(2, agrees.dims.independentSources)
        assertEquals(Classification.VERIFIED, agrees.classification)
        // Outside the property outline (beyond tolerance): position conflict.
        val out = cand("SM City Fairview", qc, "overture", "photon", cat = "shopping mall", kind = PlaceKind.LANDMARK)
        out.property = PropertyEvidence("way/1", false, 900.0, false, "SM City Fairview")
        Confidence.assess(out)
        assertEquals(Classification.NEEDS_CONFIRMATION, out.classification)
        assertTrue(out.reasons.any { it.code == ReasonCode.POSITION_CONFLICT })
    }

    @Test fun exactNamesBeatTenantsAndNumbersMustAgree() {
        val tenant = cand("Timezone Fairview Terraces", LatLng(14.6931, 121.0303), "overture")
        val mall = cand("Fairview Terraces", LatLng(14.7360, 121.0586), "overture", "photon", cat = "shopping mall", kind = PlaceKind.LANDMARK)
        val d = Confidence.decide(listOf(tenant, mall), "Fairview Terraces", qc)
        assertEquals(1, d.candidates.size)
        assertEquals("Fairview Terraces", d.selected!!.name)
        // A town at the START is part of another name; at the end it is a descriptor.
        assertTrue(Confidence.ownWords(cand("San Simon High School, Pampanga", qc, "overture", city = "San Simon"), setOf("pampanga", "high", "school")).isNotEmpty())
        assertTrue(Confidence.ownWords(cand("Lucky Chinatown - Binondo, Manila", qc, "overture"), setOf("lucky", "chinatown")).isEmpty())
        assertTrue(Confidence.ownWords(cand("Makati Homes 2", qc, "overture"), setOf("makati", "homes", "1")).isNotEmpty())
    }

    @Test fun copiesOfOnePlaceResolvedByEvidenceNotDistance() {
        val good = cand("Davao Doctors Hospital", LatLng(7.0704, 125.6047), "overture", "photon", cat = "hospital").also { it.adminInside = true }
        val copy = cand("Davao Doctors Hospital", LatLng(7.1039, 125.6118), "overture", cat = "hospital").also { it.adminInside = true }
        val d = Confidence.decide(listOf(copy, good), "Davao Doctors Hospital", LatLng(7.11, 125.61))   // the copy is nearer
        assertEquals(1, d.candidates.size)
        assertEquals(7.0704, d.selected!!.pos.lat)
        assertEquals(1, d.selected!!.alternatives.size)
        // Different names ("Major" / "Minor" seminary) are never collapsed: a choice.
        val a = cand("Holy Rosary Major Seminary", LatLng(13.62, 123.19), "overture", "photon")
        val b = cand("Holy Rosary Minor Seminary", LatLng(13.64, 123.20), "overture")
        assertEquals("needs_choice", Confidence.decide(listOf(a, b), "holy rosary seminary", qc).state)
    }

    @Test fun wave3ReviewFixes() {
        // #1 an alias that is a bare chain name never makes a strong personal match.
        val saved = PersonalPlace("p1", "Jollibee Commonwealth", listOf("Jollibee"), LatLng(14.695, 121.087))
        assertTrue(!PersonalPlaces.match("Jollibee", "Jollibee SM Megamall", listOf(saved)).single().strong)
        assertTrue(PersonalPlaces.match("Jollibee Commonwealth", "Jollibee Commonwealth", listOf(saved)).single().strong)
        // #13 a landmark merge keeps every piece of evidence.
        val c = cand("Davao Doctors Hospital", qc, "overture").also {
            it.addressAgreement = 1.0; it.personalId = "p9"; it.verifiedAt = "2026-12-01"; it.centroid = false
            it.property = PropertyEvidence("way/1", true, 0.0, true, "DDH"); it.adminInside = true; it.adminLevel = 4
        }
        val m = c.withSources(c.sources + SourceRef("osm", "way/1", qc, "osm"))
        assertEquals(1.0, m.addressAgreement); assertEquals("p9", m.personalId); assertEquals("way/1", m.property?.osm)
        assertEquals(4, m.adminLevel); assertEquals(2, Confidence.independentSources(m.sources))
        // #7 (changed 2026-12-28, exact positions): Google business links' coordinates are the place's position: used.
        assertEquals(14.6, app.pillion.nav.search.MapLinks.parse("https://maps.google.com/?q=14.6,121.0&ftid=0x1:0x2")?.place?.point?.lat)
        assertEquals(14.6, app.pillion.nav.search.MapLinks.parse("https://www.google.com/maps/place/14.6,121.0/data=!4m2!3m1!1s0x1:0x2")?.place?.point?.lat)
        assertEquals(14.6, app.pillion.nav.search.MapLinks.parse("https://www.google.com/maps?q=14.6,121.0")?.place?.point?.lat)
        assertEquals(14.6, app.pillion.nav.search.MapLinks.parse("https://www.google.com/maps/search/14.6,+121.0")?.place?.point?.lat)
    }

    @Test fun chainWithoutBranchNeedsChoiceOrderedByDistance() {
        val far = cand("Jollibee", LatLng(14.695, 121.087), "overture", "photon", street = "Commonwealth Avenue")
        val mid = cand("Jollibee", LatLng(14.653, 121.035), "overture", street = "Visayas Avenue")
        val nearest = cand("Jollibee", LatLng(14.664, 121.041), "overture", "photon", street = "Congressional Avenue")
        val d = Confidence.decide(listOf(far, mid, nearest), "Jollibee", qc)
        assertEquals("needs_choice", d.state)
        assertEquals(3, d.candidates.size)
        assertNull(d.selected)
        assertEquals(ReasonCode.BRANCH_CONFLICT, d.reasons.first().code)
        assertEquals(listOf("c1", "c2", "c3"), d.candidates.map { it.id })
        assertTrue(d.candidates.zipWithNext().all { (a, b) -> a.distanceKm!! <= b.distanceKm!! })
        assertTrue(d.candidates.none { it.classification == Classification.VERIFIED })
        // Without a fix: ordered by town / name / position, still a choice (proximity never picks).
        val d2 = Confidence.decide(listOf(far, mid, nearest), "Jollibee", null)
        assertEquals("needs_choice", d2.state)
        assertTrue(d2.candidates.all { it.distanceKm == null })
    }

    @Test fun chainSingleFoundStillNotVerified() {
        val one = cand("Mercury Drug", qc, "overture", "photon")
        val d = Confidence.decide(listOf(one), "Mercury Drug", qc)
        assertEquals("needs_confirmation", d.state)
        assertEquals(BranchState.UNNAMED, one.branchState)
        assertTrue(d.reasons.any { it.code == ReasonCode.BRANCH_CONFLICT })
    }

    @Test fun branchNamedByStreetOrTown() {
        val cong = cand("Jollibee", LatLng(14.664, 121.041), "overture", "photon", street = "Congressional Avenue", city = "Quezon City")
        val vis = cand("Jollibee", LatLng(14.653, 121.035), "overture", "photon", street = "Visayas Avenue", city = "Quezon City")
        val d = Confidence.decide(listOf(cong, vis), "Jollibee Visayas Avenue", qc)
        assertEquals(1, d.candidates.size)
        assertEquals("Visayas Avenue", d.selected!!.street)
        assertEquals(BranchState.NAMED, d.selected!!.branchState)
        assertEquals(Classification.VERIFIED, d.classification, d.reasons.toString())
        // "SM City" names no branch; "SM City Dasmariñas" does.
        assertEquals(emptyList(), Confidence.branchWords(PlaceText.tokens("SM City"), listOf("sm")))
        assertEquals(listOf("dasmarinas"), Confidence.branchWords(PlaceText.tokens("SM City Dasmariñas"), listOf("sm")))
        assertEquals(listOf("megamall"), Confidence.branchWords(PlaceText.tokens("SM Megamall"), listOf("sm")))
        assertEquals(listOf("mcdonald"), Confidence.chainOf(PlaceText.tokens("McDonald's Cubao")))
        assertEquals(listOf("st", "luke"), Confidence.chainOf(PlaceText.tokens("St. Luke's Medical Center Global City")))
        assertNull(Confidence.chainOf(PlaceText.tokens("Wing2X Korean Chicken")))
    }

    @Test fun branchNamedInTheNameBeatsBranchInsideTheProvince() {
        val dagupan = cand("SEC Motosupply - Pangasinan", LatLng(16.037, 120.344), "overture", city = "Dagupan City")
        val urdaneta = cand("SEC Motosupply - Urdaneta", LatLng(15.976, 120.571), "overture", city = "Urdaneta").also { it.adminInside = true; it.verifiedWords += "pangasinan" }
        val d = Confidence.decide(listOf(urdaneta, dagupan), "SEC Motosupply Pangasinan", qc)
        assertEquals(1, d.candidates.size)
        assertEquals("SEC Motosupply - Pangasinan", d.selected!!.name)
        assertEquals(BranchState.NAMED, d.selected!!.branchState)
    }

    @Test fun areaIsNeverExact() {
        val c = cand("Cubao", LatLng(14.6195, 121.0537), "photon", cat = "suburb", match = NameMatch.PLACE_NAME, kind = PlaceKind.AREA).also { it.centroid = true }
        val d = Confidence.single(c)
        assertEquals("needs_confirmation", d.state)
        assertEquals(Classification.NEEDS_CONFIRMATION, d.classification)
        assertTrue(d.reasons.any { it.code == ReasonCode.AREA_RESULT })
        assertTrue(d.reasons.any { it.code == ReasonCode.ADMIN_CENTROID })
    }

    @Test fun disagreeingSourcesGiveBothWithPositionConflict() {
        val osm = cand("Vikings UP Town Center", LatLng(14.6514, 121.0757), "photon")
        val ovt = cand("Vikings The Alley UP Town Center", LatLng(14.62717, 121.07397), "overture")
        val d = Confidence.decide(listOf(ovt, osm), "Vikings The Alley UP Town", qc)
        assertEquals("needs_choice", d.state)
        assertEquals(2, d.candidates.size)
        assertEquals(ReasonCode.POSITION_CONFLICT, d.reasons.first().code)
        assertTrue(d.candidates.all { it.positionConflict && it.alternatives.size == 1 && it.classification != Classification.VERIFIED })
    }

    @Test fun approximateAddressNeedsConfirmation() {
        val c = cand("≈ Congressional Avenue", qc, "geocoder", cat = "street", match = NameMatch.STREET_ONLY, kind = PlaceKind.STREET)
        val d = Confidence.single(c)
        assertEquals(Classification.NEEDS_CONFIRMATION, d.classification)
        assertTrue(d.reasons.any { it.code == ReasonCode.APPROXIMATE_ADDRESS })
    }

    @Test fun deterministicOrderIndependentOfInputOrder() {
        val a = cand("Jollibee", LatLng(14.664, 121.041), "overture")
        val b = cand("Jollibee", LatLng(14.653, 121.035), "overture")
        val c = cand("Jollibee", LatLng(14.695, 121.087), "overture")
        val x = Confidence.decide(listOf(a, b, c), "Jollibee", null).candidates.map { it.pos.lat }
        val a2 = cand("Jollibee", LatLng(14.664, 121.041), "overture")
        val b2 = cand("Jollibee", LatLng(14.653, 121.035), "overture")
        val c2 = cand("Jollibee", LatLng(14.695, 121.087), "overture")
        val y = Confidence.decide(listOf(c2, a2, b2), "Jollibee", null).candidates.map { it.pos.lat }
        assertEquals(x, y)
    }

    @Test fun categoryTolerances() {
        assertEquals(200.0, Confidence.toleranceM("restaurant"))
        assertEquals(150.0, Confidence.toleranceM("gas station"))
        assertEquals(500.0, Confidence.toleranceM("shopping mall"))
        assertEquals(1000.0, Confidence.toleranceM("university"))
        assertEquals(1200.0, Confidence.toleranceM("residential subdivision"))
        assertEquals(1500.0, Confidence.toleranceM("barangay"))
        assertEquals(3000.0, Confidence.toleranceM("suburb", PlaceKind.AREA))
    }

    @Test fun personalPlacesWin() {
        val home = PersonalPlace("p1", "Tito Boy Garage", listOf("bahay ni tito"), LatLng(14.66, 121.05), LatLng(14.6601, 121.0502), "2026-12-01")
        val m = PersonalPlaces.match("Bahay ni Tito", "Bahay ni Tito", listOf(home))
        assertTrue(m.single().strong)
        val weak = PersonalPlaces.match("Tito Boy Garage Annex", "Tito Boy Garage Annex", listOf(home))
        assertTrue(!weak.single().strong)
        assertTrue(PersonalPlaces.match("Jollibee", "Jollibee", listOf(home)).isEmpty())
        val strongCand = PersonalPlaces.candidate(home, true)
        val other = cand("Tito Boy Garage", LatLng(14.70, 121.10), "overture", "photon")
        val d = Confidence.decide(listOf(other, strongCand), "Tito Boy Garage", qc)
        assertEquals("confirmed", d.state)
        assertEquals(PlaceKind.PERSONAL, d.selected!!.kind)
        assertEquals(Classification.VERIFIED, d.classification)
        // A search result where a personal place is: that place.
        assertEquals("p1", PersonalPlaces.near(LatLng(14.6602, 121.0501), "Tito Boy Garage", listOf(home))?.id)
        assertNull(PersonalPlaces.near(LatLng(14.6602, 121.0501), "Jollibee", listOf(home)))
    }
}
