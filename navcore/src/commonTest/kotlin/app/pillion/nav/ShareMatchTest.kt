package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.MapLinks
import app.pillion.nav.search.PlaceIndex
import app.pillion.nav.search.PlaceText
import app.pillion.nav.search.ShareCheck
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Shared-place matching (Google Maps → Share → Waypoint). Regression tests for the wrong destinations found
 * with 38 real shared links on 2026-12-22 (tools/search/share_eval.js): 20 went to the wrong place.
 *  - "SEC Motosupply Davao" went to the QC branch, 980 km away: with 3+ words one could be missing, and the
 *    missing one was the branch's town.
 *  - "SEC VALENZUELA" went to "Security Bank … Valenzuela": "sec" matched as a word prefix (typing rule).
 *  - Dropped pins (google.com/maps/search/<lat>,+<lon>) were searched as the words "Dropped pin".
 */
class ShareMatchTest {
    private val minLat = 14.30
    private val minLon = 120.85
    private fun line(name: String, street: String, city: Int, cat: Int, conf: Int, lat: Double, lon: Double) =
        listOf(name, street, "$city", "$cat", "$conf", "${kotlin.math.round((lat - minLat) * 1e5).toLong()}",
            "${kotlin.math.round((lon - minLon) * 1e5).toLong()}").joinToString("\t")

    // Real entries from the Overture pack (positions rounded).
    private val pack = listOf(
        "#cities\tQuezon City\tValenzuela\tManila\tMakati",
        "#cats\tmotorcycle dealer\tbank\trestaurant\tcoffee shop",
        line("SEC Motosupply - FPJ Avenue", "Roosevelt 237", 0, 0, 5, 14.67233, 121.08244),
        line("SEC motosupply VALENZUELA", "4016 Gen. T. de Leon", 1, 0, 4, 14.68583, 120.99329),
        line("Security Bank - One Mall Valenzuela", "6008 Gen. T. de Leon", 1, 1, 7, 14.6862, 120.9990),
        line("Security Bank - J. Abad Santos", "1839 J. Abad Santos Street", 2, 1, 7, 14.6237, 120.9772),
        line("Marugame Udon", "G/F SM City North EDSA", 0, 2, 8, 14.65644, 121.03096),
        line("MUJI Coffee Counter", "SM North Towers", 0, 3, 7, 14.6575, 121.0332),
        line("Eurotel Araneta", "Gen. Araneta Corner Gen. Roxas Street", 0, 2, 6, 14.6222, 121.0510),
    ).joinToString("\n") + "\n"
    private val idx = PlaceIndex(pack, minLat, minLon)
    private val qc = LatLng(14.6760, 121.0437)

    @Test fun shareMustNotMatchAWordPrefix() {
        val r = idx.search("SEC VALENZUELA", qc, exact = true)
        assertEquals("SEC motosupply VALENZUELA", r.first().name)
        assertTrue(r.none { it.name.startsWith("Security Bank") }, "\"sec\" matched \"Security\": ${r.map { it.name }}")
    }

    @Test fun typingStillMatchesPrefixes() {
        assertTrue(idx.search("secur", qc).any { it.name.startsWith("Security Bank") })
    }

    @Test fun missingBranchTownIsReportedNotIgnored() {
        // Only the QC branch is in the pack: it may come back, but with "davao" listed as missing so the share
        // resolver checks it against Davao's position (and rejects it).
        val r = idx.search("SEC Motosupply Davao", qc, exact = true)
        val best = r.first()
        assertEquals("SEC Motosupply - FPJ Avenue", best.name)
        assertEquals(listOf("davao"), best.missing)
        assertEquals(listOf("davao"), ShareCheck.anchorQueries(best.missing))
    }

    @Test fun descriptorWordsMayBeMissing() {
        // Google's name has extra words the open-data name lacks.
        val udon = idx.search("Marugame Udon - Udon and Tempura", qc, exact = true).first()
        assertEquals("Marugame Udon", udon.name); assertEquals(listOf("tempura"), udon.missing)
        val muji = idx.search("Muji Café SM North Towers", qc, exact = true).first()
        assertEquals("MUJI Coffee Counter", muji.name)
        val euro = idx.search("Eurotel Vivaldi Araneta", qc, exact = true).first()
        assertEquals("Eurotel Araneta", euro.name)
    }

    @Test fun brandWordMustBeInTheName() {
        // "Valenzuela" alone (a city word in the address) is not the shop "SEC VALENZUELA".
        assertTrue(idx.search("Jollibee Valenzuela", qc, exact = true).isEmpty())
    }

    @Test fun anchorVerdicts() {
        val qcBranch = LatLng(14.67233, 121.08244)
        val davao = ShareCheck.Anchor("davao", LatLng(7.07, 125.61), ShareCheck.radiusKm("city")!!)
        val fairview = ShareCheck.Anchor("fairview", LatLng(14.7136, 121.0617), ShareCheck.radiusKm("suburb")!!)
        val roosevelt = ShareCheck.Anchor("roosevelt", LatLng(14.6574, 121.0198), ShareCheck.radiusKm("suburb")!!)
        assertEquals(ShareCheck.Verdict.REJECT, ShareCheck.verdict(qcBranch, listOf(davao)))
        assertEquals(ShareCheck.Verdict.REJECT, ShareCheck.verdict(qcBranch, listOf(fairview)))
        assertEquals(ShareCheck.Verdict.ACCEPT, ShareCheck.verdict(LatLng(14.6600, 121.0200), listOf(roosevelt)))
        assertEquals(ShareCheck.Verdict.UNVERIFIED, ShareCheck.verdict(qcBranch, emptyList()))
        assertNull(ShareCheck.radiusKm("country"))
        // Words that are also common barangay names are not used as anchors.
        assertEquals(emptyList(), ShareCheck.anchorQueries(listOf("north", "center", "main")))
        assertEquals(listOf("araneta center cubao", "araneta", "cubao"), ShareCheck.anchorQueries(listOf("araneta", "center", "cubao")))
        // "Sec Motosupply-San Pablo": the town is two words (was looked up as "pablo" alone, found nothing).
        assertEquals(listOf("san pablo", "pablo"), ShareCheck.anchorQueries(listOf("pablo"), listOf("sec", "motosupply", "san", "pablo")))
        // Province radius small enough that a La Union branch (Bauang) is not "in Pangasinan".
        val pangasinan = ShareCheck.Anchor("pangasinan", LatLng(15.89, 120.29), ShareCheck.radiusKm("state")!!)
        assertEquals(ShareCheck.Verdict.REJECT, ShareCheck.verdict(LatLng(16.53, 120.33), listOf(pangasinan)))
        assertEquals(ShareCheck.Verdict.ACCEPT, ShareCheck.verdict(LatLng(16.0374, 120.3447), listOf(pangasinan)))
        // Rosario (Batangas) is not Lipa.
        val lipa = ShareCheck.Anchor("lipa", LatLng(13.9411, 121.1622), ShareCheck.radiusKm("city")!!)
        assertEquals(ShareCheck.Verdict.REJECT, ShareCheck.verdict(LatLng(13.8457, 121.2025), listOf(lipa)))
    }

    @Test fun shortNamesNeedEveryWord() {
        // "Maming hiwalay" went to "Pares Mami Ng Moriones" ("mami ng" squashed = "maming", "hiwalay" missing).
        val p = PlaceIndex(listOf("#cities\tManila", "#cats\trestaurant",
            line("Pares Mami Ng Moriones", "Moriones St 57", 0, 0, 5, 14.6097, 120.96127)).joinToString("\n") + "\n", minLat, minLon)
        assertTrue(p.search("Maming hiwalay", qc, exact = true).isEmpty())
    }

    @Test fun knownPlaceWordsOffline() {
        for (p in listOf("davao", "fairview", "lipa", "pangasinan", "san pablo", "las pinas", "cabanatuan", "silang"))
            assertTrue(app.pillion.nav.search.PhPlaces.isPlace(p), p)
        for (w in listOf("tempura", "vivaldi", "cafe", "udon", "project", "san"))
            assertTrue(!app.pillion.nav.search.PhPlaces.isPlace(w), w)
    }

    @Test fun addressParts() {
        val a = app.pillion.nav.search.AddressText.parse("119 Visayas Ave, Project 8, Quezon City, 1116 Metro Manila")
        assertEquals("119", a.number); assertEquals("Visayas Ave", a.street); assertEquals("Project 8", a.district); assertEquals("Quezon City", a.city)
        assertEquals(listOf("visayas", "ave"), a.streetWords)
        val b = app.pillion.nav.search.AddressText.parse("2nd floor, F&B Packaging Tech Inc., Don Antonio Heights, 9 Doña Isidora, Quezon City, 1122 Metro Manila")
        assertEquals("9", b.number); assertEquals("Doña Isidora", b.street)
        val c = app.pillion.nav.search.AddressText.parse("Congressional Avenue, Quezon City")
        assertEquals("", c.number); assertEquals("Congressional Avenue", c.street); assertEquals("Quezon City", c.city)
        val d = app.pillion.nav.search.AddressText.parse("Lot 13, Grind. Coffee, Block 4, E G Manalo St, Marikina, 1800 Metro Manila")
        assertEquals("E G Manalo St", d.street); assertEquals("Marikina", d.city)
    }

    @Test fun neighboursAtTheSameAddress() {
        // The shared shop is in no data, but another shop lists the same house number and street: the exact spot.
        val p = PlaceIndex(listOf("#cities\tQuezon City", "#cats\tshop",
            line("Wealth Tea", "119 Visayas Avenue", 0, 0, 7, 14.67314, 121.04322),
            line("Some Pharmacy", "1190 Visayas Avenue", 0, 0, 7, 14.68, 121.05),
            line("Other Shop", "119 Congressional Avenue", 0, 0, 7, 14.66, 121.03)).joinToString("\n") + "\n", minLat, minLon)
        val r = p.atAddress("119", listOf("visayas", "ave"), qc)
        assertEquals(listOf("Wealth Tea"), r.map { it.name })
    }

    @Test fun tokenInsideAWordIsNotAMatch() {
        // "Café Eight" went to "Cafe Phil Loyola Heights" ("eight" inside "Heights"); "onestop" = "One-Stop" must still work.
        assertTrue(!PlaceText.joinedWordsHit("cafe phil loyola heights", "eight"))
        assertTrue(PlaceText.joinedWordsHit("one-stop motoparts", "onestop"))
        assertTrue(PlaceText.joinedWordsHit("rc's one stop shop", "onestop"))
        assertTrue(!PlaceText.joinedWordsHit("stoneshop", "onestop"))
        val p = PlaceIndex(listOf("#cities\tQuezon City", "#cats\tcafe",
            line("Cafe Phil Loyola Heights", "J. Escaler St", 0, 0, 7, 14.64, 121.07)).joinToString("\n") + "\n", minLat, minLon)
        assertTrue(p.search("Café Eight", qc, exact = true).isEmpty())
        assertTrue(p.search("Café Eight", qc).isEmpty())
    }

    @Test fun placeAliases() {
        assertEquals(listOf("bonifacio global city"), ShareCheck.anchorQueries(listOf("bgc")))
        assertEquals(listOf("san jose del monte"), ShareCheck.anchorQueries(listOf("sjdm")))
    }

    @Test fun anchorBoundsBeatTheRadius() {
        // San Jose del Monte's centre is within 8 km of Marilao, but Marilao is outside SJDM's bounds.
        val sjdm = ShareCheck.Anchor("san jose del monte", LatLng(14.8139, 121.0453), 8.0, doubleArrayOf(14.76, 121.00, 14.90, 121.15))
        assertEquals(ShareCheck.Verdict.REJECT, ShareCheck.verdict(LatLng(14.7555, 120.9578), listOf(sjdm)))   // Marilao
        assertEquals(ShareCheck.Verdict.ACCEPT, ShareCheck.verdict(LatLng(14.8523, 121.0540), listOf(sjdm)))   // Tungko, SJDM
        // Quezon City is bigger than an 8 km radius: Fairview is inside its bounds.
        val qcA = ShareCheck.Anchor("quezon city", LatLng(14.6488, 121.0509), 8.0, doubleArrayOf(14.59, 121.00, 14.78, 121.14))
        assertEquals(ShareCheck.Verdict.ACCEPT, ShareCheck.verdict(LatLng(14.7348, 121.0591), listOf(qcA)))
    }

    @Test fun droppedPinSearchLink() {
        val s = MapLinks.parse("https://www.google.com/maps/search/14.676500,+121.043700?entry=tts&g_ep=Egoy")
        val pt = assertNotNull(s?.place?.point)
        assertTrue(Geo.distance(pt, LatLng(14.6765, 121.0437)) < 1.0)
        // A search link with words is a text search.
        assertEquals("jollibee near me", MapLinks.parse("https://www.google.com/maps/search/jollibee+near+me/@14.6,121.0,15z")?.place?.text)
    }

    @Test fun placeholderNamesAreNotSearched() {
        for (n in listOf("Dropped pin", "Pinned location", "My location", "Your location", "Shared location"))
            assertTrue(MapLinks.isPlaceholderName(n), n)
        assertTrue(!MapLinks.isPlaceholderName("Wing2x Korean Chicken"))
    }

    @Test fun reviewAndStreetViewLinksNameNoPlace() {
        assertNull(MapLinks.parse("https://www.google.com/maps/reviews/data=!4m8!14m7!1m6!2m5!1sCi9DQUlR")?.place)
        assertNull(MapLinks.parse("https://www.google.com/maps/@14.2915515,120.8803268,104a,90y,168.24h,73.15t/data=!3m5!1e1"))
    }

    @Test fun unicodeQueryKept() {
        val s = MapLinks.parse("https://www.google.com/maps?q=Turquesa+Massage+and+SPA,+100+Perea,+Makati,+1229+Metro+Manila,+%E3%83%95%E3%82%A3%E3%83%AA%E3%83%94%E3%83%B3&ftid=0x1:0x2")
        assertEquals("Turquesa Massage and SPA, 100 Perea, Makati, 1229 Metro Manila, フィリピン", s?.place?.text)
        val r = idx.search("Turquesa Massage and SPA, 100 Perea, Makati, 1229 Metro Manila, フィリピン", qc, exact = true)
        assertTrue(r.isEmpty())   // not in this pack: nothing, rather than a wrong place
    }
}
