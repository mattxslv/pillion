package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.MapLinks
import app.pillion.nav.search.Place
import app.pillion.nav.search.PlaceIndex
import app.pillion.nav.search.PlaceText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchTest {
    private val minLat = 14.30
    private val minLon = 120.85

    /** A tiny pack in the build_places.py format (positions as offsets from minLat/minLon in 1e-5 degrees). */
    private fun line(name: String, street: String, city: Int, cat: Int, conf: Int, lat: Double, lon: Double) =
        listOf(name, street, "$city", "$cat", "$conf", "${kotlin.math.round((lat - minLat) * 1e5).toLong()}",
            "${kotlin.math.round((lon - minLon) * 1e5).toLong()}").joinToString("\t")

    private val pack = listOf(
        "#cities\tQuezon City\tMarikina\tParañaque\tCaloocan City",
        "#cats\tvehicle service\tfast food restaurant\tpharmacy and drug store\thardware store\tconvenience store\tvehicle parts store",
        line("One-Stop Motoparts", "Congressional Ave 10", 0, 0, 3, 14.67003, 121.03728),
        line("Rc's onestopshop", "K-9th 89a", 0, 5, 7, 14.63154, 121.05509),
        line("Jollibee", "Congressional Avenue Extension, cor Visayas Ave", 0, 1, 9, 14.672, 121.04478),
        line("Jollibee Marikina Riverbanks", "A. Bonifacio Ave", 1, 1, 9, 14.6311, 121.0838),
        line("Jollibee", "Congressional Avenue Extension cor Visayas Avenue", 0, 1, 6, 14.67205, 121.04481),   // duplicate
        line("Mercury Drug Tandang Sora Avenue - Visayas", "Tandang Sora Ave, Corner Golden St", 0, 2, 9, 14.67624, 121.04294),
        line("ACE Hardware Fairview", "Quirino Hwy", 0, 3, 8, 14.7346, 121.0577),
        line("Ministop", "Congressional Avenue", 0, 4, 7, 14.656, 121.0269),
        line("Kainan sa Parañaque", "Dr A. Santos Ave", 2, 1, 6, 14.4793, 121.0198),
        line("Kai's One Stop Shop", "Bayanihan St 69", 3, 4, 3, 14.67606, 121.00526),
    ).joinToString("\n") + "\n"

    private val idx = PlaceIndex(pack, minLat, minLon)
    private val congressional = LatLng(14.6760, 121.0437)   // rider near Congressional / Visayas

    @Test fun countsPlaces() = assertEquals(10, idx.count)

    @Test fun shareTextFindsShopWrittenDifferently() {
        // Google Maps share: "OneStop Shop, Congressional Ave, Quezon City" -> "One-Stop Motoparts" on Congressional.
        val r = idx.search("OneStop Shop, Congressional Ave, Quezon City", congressional)
        assertEquals("One-Stop Motoparts", r.first().name)
        assertTrue(r.first().nameMatch)
    }

    @Test fun brandPlusStreetBeatsOtherBranches() {
        val r = idx.search("jollibee congressional", congressional)
        assertEquals("Jollibee", r.first().name)
        assertTrue(r.first().address.contains("Congressional"))
    }

    @Test fun duplicatesMerged() {
        val r = idx.search("jollibee", congressional)
        assertEquals(1, r.count { it.address.startsWith("Congressional Avenue Extension") })
        assertEquals(2, r.size)   // Congressional + Marikina
    }

    @Test fun nearerBranchRanksFirst() {
        val marikina = LatLng(14.6330, 121.0900)
        assertEquals("Jollibee Marikina Riverbanks", idx.search("jollibee", marikina).first().name)
        assertEquals("Jollibee", idx.search("jollibee", congressional).first().name)
    }

    @Test fun typingPrefixSuggests() {
        assertEquals("Mercury Drug Tandang Sora Avenue - Visayas", idx.search("mercu", congressional).first().name)
        assertEquals("Jollibee", idx.search("jolli", congressional).first().name)
    }

    @Test fun categoryAndAreaSearch() {
        val r = idx.search("hardware fairview", congressional)
        assertEquals("ACE Hardware Fairview", r.first().name)
    }

    @Test fun accentsIgnored() {
        assertEquals("Kainan sa Parañaque", idx.search("kainan paranaque", null).first().name)
    }

    @Test fun missingPlaceGivesNothing() {
        assertTrue(idx.search("Starbucks Reserve Eastwood", congressional).isEmpty())
        assertTrue(idx.search("   ", congressional).isEmpty())
    }

    @Test fun streetOnlyMatchIsNotANameMatch() {
        // Only the street matches: listed, but not treated as the named place.
        val r = idx.search("congressional", congressional)
        assertTrue(r.isNotEmpty())
        assertTrue(r.none { it.nameMatch })
    }

    @Test fun dedupeAcrossSources() {
        val a = Place("SM City North EDSA", "North Ave", "mall", LatLng(14.6565, 121.0290), "Overture")
        val b = Place("SM North EDSA", "Quezon City", "mall", LatLng(14.6570, 121.0293), "OpenStreetMap")
        val c = Place("SM North EDSA", "Quezon City", "mall", LatLng(14.70, 121.10), "OpenStreetMap")   // far: not a dup
        val d = Place("SM City North EDSA", "", "", LatLng(14.6566, 121.0291), "Photon")
        assertEquals(listOf(a, b, c), PlaceText.dedupe(listOf(a, b, c, d)))
    }

    @Test fun scoringRules() {
        assertNull(PlaceText.score(listOf("starbucks"), "jollibee", "", "", ""))
        assertNotNull(PlaceText.score(listOf("onestop"), "one-stop motoparts", "", "", ""))
        // one distinctive word may be missing when there are three or more
        assertNotNull(PlaceText.score(listOf("jollibee", "congressional", "bahay", "toro"), "jollibee", "congressional ave bahay", "", ""))
        assertTrue(PlaceText.wordHit("rc's onestopshop", "onestop"))
        assertTrue(!PlaceText.wordHit("kasm", "sm"))   // inside a word: no; word starts are prefix matches (typing)
    }

    // ---- links ----

    @Test fun latLngAndDms() {
        assertEquals(LatLng(14.65, 121.04), MapLinks.parseLatLng("14.65, 121.04"))
        assertNull(MapLinks.parseLatLng("10, 20"))           // house numbers, not coordinates
        assertNull(MapLinks.parseLatLng("95.0,121.0"))
        val d = MapLinks.parseDms("14°39'15.1\"N 121°02'10.3\"E")!!
        assertTrue(Geo.distance(d, LatLng(14.654194, 121.036194)) < 5)
    }

    @Test fun plusCodes() {
        val (p, rest) = MapLinks.plusCode("H4PJ+5P2 CYA Industries - Cainta", LatLng(14.6, 121.1))!!
        assertTrue(p.lat in 14.0..15.0 && p.lon in 121.0..122.0)
        assertEquals("CYA Industries - Cainta", rest)
        assertNull(MapLinks.plusCode("H4PJ+5P2 Shop", null))   // short code needs a reference
        assertNull(MapLinks.plusCode("no code here", null))
    }

    @Test fun googlePlaceLinkGivesNameNotGoogleCoordinates() {
        val s = MapLinks.parse("https://www.google.com/maps/place/TriNoma/@14.6553,121.0331,17z/data=!3m1!4b1!4m6!3m5!1s0x0!8m2!3d14.6554!4d121.0336")!!
        assertEquals(MapLinks.Provider.GOOGLE, s.provider)
        assertEquals("TriNoma", s.place!!.text)
        assertEquals(LatLng(14.6554, 121.0336), s.place!!.point)   // !3d!4d: Google's place position (not the @camera)
    }

    @Test fun googleQueryLinks() {
        val a = MapLinks.parse("https://maps.google.com/?q=OneStop+Shop,+Congressional+Ave,+Quezon+City&ftid=0x3397b6:0x1&entry=gps")!!
        assertEquals("OneStop Shop, Congressional Ave, Quezon City", a.place!!.text)
        assertNull(a.place!!.point)
        val pin = MapLinks.parse("https://maps.google.com/?q=14.5995,120.9842")!!
        assertEquals(LatLng(14.5995, 120.9842), pin.place!!.point)   // a dropped pin: the user's own spot
        val dms = MapLinks.parse("https://www.google.com/maps/place/14%C2%B039'15.1%22N+121%C2%B002'10.3%22E/@14.65,121.03,17z")!!
        assertNotNull(dms.place!!.point)
        val enc = MapLinks.parse("https://www.google.com/maps/search/?api=1&query=Caf%C3%A9+Ole%2C+Marikina")!!
        assertEquals("Café Ole, Marikina", enc.place!!.text)
    }

    @Test fun cameraOnlyLinkIsNotADestination() {
        assertNull(MapLinks.parse("https://www.google.com/maps/@14.6553,121.0331,15z"))
        assertNull(MapLinks.parse("https://www.openstreetmap.org/#map=17/14.65/121.03"))
    }

    @Test fun googleDirections() {
        val d = MapLinks.parse("https://www.google.com/maps/dir//SM+North+EDSA/Trinoma,+Quezon+City/@14.65,121.03,15z/data=!4m14!4m13!1m0!1m5!1m1!1s0x0!2m2!1d121.03!2d14.65!3e9")!!.directions!!
        assertEquals(1, d.stops.size)
        assertEquals("SM North EDSA", d.stops[0].text)
        assertEquals("Trinoma, Quezon City", d.destination.text)
        assertEquals(LatLng(14.65, 121.03), d.destination.point)   // !1d<lon>!2d<lat>: the destination's position
        assertTrue(d.twoWheeler)
        val old = MapLinks.parse("https://maps.google.com/maps?saddr=My+Location&daddr=14.6,121.0+to:Trinoma&geocode=FQ;FR&dirflg=2")!!.directions!!
        assertEquals(LatLng(14.6, 121.0), old.stops[0].point)
        assertEquals("Trinoma", old.destination.text)
        val api = MapLinks.parse("https://www.google.com/maps/dir/?api=1&destination=UP+Diliman&waypoints=14.65,121.03|Cubao&travelmode=two-wheeler")!!.directions!!
        assertEquals("UP Diliman", api.destination.text)
        assertEquals(LatLng(14.65, 121.03), api.stops[0].point)
        assertEquals("Cubao", api.stops[1].text)
    }

    @Test fun appleLinks() {
        val named = MapLinks.parse("https://maps.apple.com/?q=Thing&address=Quezon+City&ll=14.676,121.0437")!!
        assertEquals("Thing, Quezon City", named.place!!.text)
        assertEquals(LatLng(14.676, 121.0437), named.place!!.point)   // Apple's position of the named place
        val pin = MapLinks.parse("https://maps.apple.com/?ll=14.676,121.0437")!!
        assertEquals(LatLng(14.676, 121.0437), pin.place!!.point)
    }

    @Test fun geoAndOsmLinks() {
        assertEquals(LatLng(14.6, 121.0), MapLinks.parse("geo:14.6,121.0?q=14.6,121.0(My+spot)")!!.place!!.point)
        assertEquals("My spot", MapLinks.parse("geo:14.6,121.0?q=14.6,121.0(My+spot)")!!.place!!.text)
        assertEquals("Cubao, Quezon City", MapLinks.parse("geo:0,0?q=Cubao,+Quezon+City")!!.place!!.text)
        assertEquals(LatLng(14.65, 121.03), MapLinks.parse("https://www.openstreetmap.org/?mlat=14.65&mlon=121.03#map=17/14.65/121.03")!!.place!!.point)
    }

    @Test fun invalidLinks() {
        assertNull(MapLinks.parse("https://example.com/hello"))
        assertNull(MapLinks.parse("https://www.google.com/"))
        assertNull(MapLinks.parse("not a url"))
        assertEquals("100%", MapLinks.percentDecode("100%"))
        assertEquals("a%zzb", MapLinks.percentDecode("a%zzb"))
    }
}
