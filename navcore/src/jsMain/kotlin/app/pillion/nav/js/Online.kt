package app.pillion.nav.js

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Polyline
import app.pillion.nav.map.MapArea
import app.pillion.nav.map.MapLine
import app.pillion.nav.map.Rings
import app.pillion.nav.map.RoadClass
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.map.Way
import app.pillion.nav.route.Arrival
import app.pillion.nav.route.ArrivalCandidate
import app.pillion.nav.route.ArrivalCheck
import app.pillion.nav.route.ArrivalInput
import app.pillion.nav.route.Lane
import app.pillion.nav.route.Maneuver
import app.pillion.nav.route.ManeuverType
import app.pillion.nav.route.Route
import app.pillion.nav.route.SnappedEdge
import app.pillion.nav.route.TRAFFIC_JAM
import app.pillion.nav.route.TRAFFIC_NORMAL
import app.pillion.nav.route.TRAFFIC_SLOW
import app.pillion.nav.route.ValhallaFixture
import app.pillion.nav.search.MapLinks
import app.pillion.nav.search.Place
import app.pillion.nav.search.PlaceText
import app.pillion.nav.search.ShareCheck

/**
 * Free, key-less OpenStreetMap services (no paid APIs; see docs/PHONE_SCRIPT.md for usage policies):
 *  - Nominatim: place search (max 1 request/s, identifying User-Agent set by the Swift host; no autocomplete)
 *  - Photon: place search, also used for search-as-you-type (fair use)
 *  - Valhalla (FOSSGIS public server): motorcycle routing
 *  - Overpass: road data along the route corridor (for drawing the map and offline rerouting)
 * Optional, paid, owner-approved 2026-12-28: Google Routes API (two-wheeler, traffic-aware) when the rider has
 * entered a key in Settings; Valhalla is the fallback whenever there is no key or Google fails.
 * Requests go through [NavHost.fetch] (async, Swift URLSession); callbacks run on the script queue.
 */
object Online {
    var nominatim = "https://nominatim.openstreetmap.org/"
    var valhalla = "https://valhalla1.openstreetmap.de/"
    /**
     * Valhalla's motorcycle times are far slower than real Metro Manila riding (Quezon City -> Cainta:
     * Valhalla 65 min for 18 km, Google two-wheeler 36 min for 16 km, about 0.6x per km). Scaled here; during the
     * ride the rider's own pace takes over (NavigationSession.blendedRemainingS).
     */
    var timeFactor = 0.6
    /** Tried in order (public Overpass servers are often busy). */
    var overpass = listOf("https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter")

    private val DRIVABLE = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|" +
        "motorway_link|trunk_link|primary_link|secondary_link|tertiary_link"
    private const val MINOR = "service|track|pedestrian|footway|path|steps|cycleway"

    private fun enc(s: String): String = js("encodeURIComponent")(s) as String

    private fun short(q: String) = q.trim().let { if (it.length > 28) it.take(27).trimEnd() + "…" else it }

    /** "14.65,121.04" → LatLng, else null. */
    fun parseLatLng(q: String): LatLng? = MapLinks.parseLatLng(q)

    /** Photon (komoot): free OSM search made for search-as-you-type; fair use, no key. */
    var photon = "https://photon.komoot.io/"

    private val NOT_POI = setOf("highway", "place", "boundary")

    /**
     * An online result as a [Place], scored like the offline ones. Streets/areas ([poi] false) never count as
     * the named place itself, so they are only an approximate fallback for a shop search.
     */
    private fun scored(query: String, near: LatLng?, name: String, street: String, city: String, cat: String,
                       pos: LatLng, source: String, poi: Boolean, exact: Boolean = false,
                       id: String = "", barangay: String = "", province: String = ""): Place? {
        val tokens = PlaceText.tokens(query)
        var missing = emptyList<String>()
        val (sc, nameHit) = if (exact) {
            if (!poi) return null                                     // a shared shop is never a street or a town
            val m = PlaceText.scoreShared(tokens, PlaceText.lowerFold(name), PlaceText.lowerFold(street),
                PlaceText.lowerFold(city), PlaceText.lowerFold(cat)) ?: return null
            missing = m.missing; m.score to true
        } else PlaceText.score(tokens, PlaceText.lowerFold(name), PlaceText.lowerFold(street),
            PlaceText.lowerFold(city), PlaceText.lowerFold(cat)) ?: return null
        val km = if (near == null) 0.0 else Geo.distance(near, pos) / 1000.0
        // Bare names stay within 300 km (a shop name once matched a shop in Northern Ireland). Shares are
        // bounded by the Philippines instead (a branch in Davao is 980 km from Manila).
        if (exact) { if (!inPhilippines(pos)) return null } else if (!query.contains(',') && km > 300) return null
        val addr = listOf(street, city).filter { it.isNotEmpty() && it != name }.distinct().joinToString(", ")
        return Place(name, addr, cat, pos, source, 6, sc + 3.6 - PlaceText.distancePenalty(km), nameHit && poi, missing,
            id = id, upstream = "osm", street = street, city = city, barangay = barangay, province = province)
    }

    private var lastNominatim = 0.0

    /** Nominatim usage policy: at most one request per second. True = a request may be sent now (and counts). */
    fun nominatimSlot(): Boolean {
        val now = kotlin.js.Date.now()
        if (now - lastNominatim < 1100) return false
        lastNominatim = now; return true
    }

    /** Rough box around the Philippines (shared places outside it are not considered). */
    private const val PH_BBOX = "116.9,4.5,126.7,21.2"
    private fun inPhilippines(p: LatLng) = p.lat in 4.5..21.2 && p.lon in 116.9..126.7

    // ---- Network deadlines (the phone's fetch can wait 45 s; a share must not hang that long) ----

    private class Pending(val deadline: Double, val cb: (String?, Int) -> Unit) { var done = false }
    private val pending = ArrayList<Pending>()

    /** NavHost.fetch with a deadline: cb(null, -1) when no answer came within [ms] (checked from [tick]). */
    fun fetchWithin(url: String, ms: Int, cb: (String?, Int) -> Unit) {
        val p = Pending(kotlin.js.Date.now() + ms, cb)
        pending += p
        NavHost.fetch(url) { body, code ->
            if (p.done) return@fetch
            p.done = true; pending.remove(p); cb(body, code)
            Work.pumpSoon()   // [perf] search work the answer queued starts now (Work.kt)
        }
    }

    /** Runs [fn] after [ms] (from [tick]; the phone's script has no timers). */
    fun after(ms: Int, fn: () -> Unit) { pending += Pending(kotlin.js.Date.now() + ms) { _, _ -> fn() } }

    // A search server that just failed (no connection, rate limit, 5xx) is skipped for 30 s: a share on a bad
    // connection must not wait 12 s for it again at every step.
    private val downUntil = HashMap<String, Double>()
    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/')
    fun isDown(url: String): Boolean = (downUntil[hostOf(url)] ?: 0.0) > kotlin.js.Date.now()
    /**
     * Forget which search servers failed: a NEW destination request (the rider shares / retries) tries them again,
     * so a failure is never kept as "not found" (the 30 s skip only spares the steps of one request).
     */
    fun resetSearchDown() { downUntil.remove(hostOf(photon)); downUntil.remove(hostOf(nominatim)) }
    fun markResult(url: String, code: Int) {
        if (code == 200) downUntil.remove(hostOf(url))
        else { downUntil[hostOf(url)] = kotlin.js.Date.now() + 30_000; NavHost.log("nav: ${hostOf(url)} unavailable (HTTP $code), skipped for 30 s") }
    }

    /** Fires the deadlines (called from the frame loop). */
    fun tick(nowMs: Double) {
        if (pending.isEmpty()) return
        for (p in pending.filter { !it.done && nowMs > it.deadline }) {
            p.done = true; pending.remove(p)
            NavHost.log("nav: request timed out")
            p.cb(null, -1)
        }
    }

    class StreetHit(val name: String, val pos: LatLng, val area: String, val id: String)
    private val ROAD_VALUES = setOf("residential", "primary", "secondary", "tertiary", "unclassified", "service", "living_street",
        "trunk", "primary_link", "secondary_link", "tertiary_link", "road", "pedestrian", "track")
    private val STREET_SUFFIX = setOf("street", "st", "avenue", "ave", "road", "rd", "drive", "dr", "lane", "ln", "boulevard", "blvd",
        "extension", "ext", "highway", "hwy", "kalye", "daan", "corner", "cor")
    private fun streetCore(s: String) = PlaceText.tokens(s).filter { it !in STREET_SUFFIX }

    /**
     * A ROAD named [street] (Photon, OpenStreetMap roads only): the same words apart from Street / Drive / St,
     * nearest to [near]. For addresses whose house is not mapped: the street beats the subdivision's centre.
     */
    fun streetNamed(street: String, town: String, near: LatLng?, cb: (StreetHit?) -> Unit) {
        val want = streetCore(street)
        if (want.isEmpty()) { cb(null); return }
        var url = "${photon}api/?limit=15&osm_tag=highway&q=${enc(listOf(street, town).filter { it.isNotEmpty() }.joinToString(", "))}"
        if (near != null) url += "&lat=${near.lat}&lon=${near.lon}"
        if (isDown(url)) { cb(null); return }
        fetchWithin(url, 12_000) { body, code ->
            markResult(url, code)
            val hits = ArrayList<StreetHit>()
            if (body != null && code == 200) try {
                val fs = JSON.parse<dynamic>(body).features
                for (i in 0 until (fs.length as Int)) {
                    val p = fs[i].properties; val c = fs[i].geometry.coordinates
                    if ((p.osm_value as String?) !in ROAD_VALUES) continue
                    val nm = (p.name as String?) ?: continue
                    if (streetCore(nm) != want) continue
                    val pos = LatLng((c[1] as Number).toDouble(), (c[0] as Number).toDouble())
                    if (!inPhilippines(pos)) continue
                    hits += StreetHit(nm, pos, (p.city as String?) ?: (p.locality as String?) ?: "", osmId(p.osm_type as String?, p.osm_id))
                }
            } catch (e: Throwable) { NavHost.log("nav: Photon: bad reply") }
            cb(if (near == null) hits.firstOrNull() else hits.minByOrNull { Geo.distance(near, it.pos) })
        }
    }

    /** Photon results for [query] near [near] (cb gets an empty list on any failure). */
    fun photonSearch(query: String, near: LatLng?, exact: Boolean = false, timeoutMs: Int = 12_000, cb: (List<Place>) -> Unit) =
        photonQuery(query, near, exact, timeoutMs) { list, _ -> cb(list) }

    /** OpenStreetMap object id as "node/123" (Photon writes N/W/R, Nominatim node/way/relation). */
    private fun osmId(type: String?, id: dynamic): String {
        if (type == null || id == null || id == undefined) return ""
        val t = when (type.lowercase()) { "n", "node" -> "node"; "w", "way" -> "way"; "r", "relation" -> "relation"; else -> type.lowercase() }
        return "$t/${id.toString()}"
    }

    /** Photon results; cb(places, failed): failed = no answer / error, which is NOT the same as "no match". */
    fun photonQuery(query: String, near: LatLng?, exact: Boolean = false, timeoutMs: Int = 12_000,
                    bbox: String? = null, cb: (List<Place>, Boolean) -> Unit) {
        var url = "${photon}api/?limit=10&q=${enc(query)}"
        if (near != null) url += "&lat=${near.lat}&lon=${near.lon}"
        if (bbox != null) url += "&bbox=$bbox" else if (exact) url += "&bbox=$PH_BBOX"
        if (isDown(url)) { cb(emptyList(), true); return }
        fetchWithin(url, timeoutMs) { body, code ->
            markResult(url, code)
            val out = ArrayList<Place>()
            var failed = false
            if (body != null && code == 200) try {
                val fs = JSON.parse<dynamic>(body).features
                for (i in 0 until (fs.length as Int)) {
                    val p = fs[i].properties; val c = fs[i].geometry.coordinates
                    val nm = (p.name as String?) ?: (p.street as String?) ?: continue
                    val street = listOfNotNull(p.housenumber as String?, p.street as String?).joinToString(" ")
                    val city = (p.city as String?) ?: (p.district as String?) ?: ""
                    val cat = ((p.osm_value as String?) ?: "").replace('_', ' ')
                    scored(query, near, nm, street, city, cat, LatLng((c[1] as Number).toDouble(), (c[0] as Number).toDouble()),
                        "OpenStreetMap (Photon)", (p.osm_key as String?) !in NOT_POI, exact,
                        id = osmId(p.osm_type as String?, p.osm_id), barangay = (p.locality as String?) ?: (p.district as String?) ?: "",
                        province = (p.state as String?) ?: (p.county as String?) ?: "")?.let { out += it }
                }
            } catch (e: Throwable) { NavHost.log("nav: Photon: bad reply"); failed = true }
            else { NavHost.log("nav: Photon search failed (HTTP $code)"); failed = true }
            cb(out.sortedWith(Place.RANK), failed)
        }
    }

    /** Nominatim results (not for search-as-you-type: its usage policy forbids autocomplete). */
    fun nominatimSearch(query: String, near: LatLng?, exact: Boolean = false, timeoutMs: Int = 12_000, cb: (List<Place>) -> Unit) =
        nominatimQuery(query, near, exact, timeoutMs, waitForSlot = false) { list, _ -> cb(list) }

    /**
     * Nominatim results; cb(places, failed). [waitForSlot]: wait for the next 1-request-per-second slot (within
     * [timeoutMs]) instead of skipping, so whether Nominatim contributes never depends on request timing.
     */
    fun nominatimQuery(query: String, near: LatLng?, exact: Boolean = false, timeoutMs: Int = 12_000, waitForSlot: Boolean = true,
                       cb: (List<Place>, Boolean) -> Unit) {
        var url = "${nominatim}search?format=jsonv2&addressdetails=1&limit=8&q=${enc(query)}"
        if (exact) url += "&countrycodes=ph"
        if (near != null) {
            val d = 0.5
            url += "&viewbox=${near.lon - d},${near.lat + d},${near.lon + d},${near.lat - d}"
        }
        if (isDown(url)) { cb(emptyList(), true); return }
        // Usage policy: at most one request per second (a share may search twice in a row).
        if (!nominatimSlot()) {
            if (!waitForSlot || timeoutMs < 1200) { NavHost.log("nav: Nominatim skipped (1 request/s)"); cb(emptyList(), true); return }
            after(1150) { nominatimQuery(query, near, exact, timeoutMs - 1150, true, cb) }
            return
        }
        fetchWithin(url, timeoutMs) { body, code ->
            markResult(url, code)
            val out = ArrayList<Place>()
            var failed = false
            if (body != null && code == 200) try {
                val arr = JSON.parse<dynamic>(body)
                for (i in 0 until (arr.length as Int)) {
                    val r = arr[i]; val a = r.address
                    val nm = (r.name as String?)?.takeIf { it.isNotEmpty() } ?: (r.display_name as String).substringBefore(",")
                    val street = if (a == null) "" else listOfNotNull(a.house_number as String?, a.road as String?).joinToString(" ")
                    val city = if (a == null) "" else ((a.city as String?) ?: (a.town as String?) ?: (a.municipality as String?) ?: (a.suburb as String?) ?: "")
                    val brgy = if (a == null) "" else ((a.quarter as String?) ?: (a.village as String?) ?: (a.neighbourhood as String?) ?: "")
                    val prov = if (a == null) "" else ((a.province as String?) ?: (a.state as String?) ?: "")
                    val cat = ((r.type as String?) ?: "").replace('_', ' ')
                    scored(query, near, nm, street, city, cat, LatLng((r.lat as String).toDouble(), (r.lon as String).toDouble()),
                        "OpenStreetMap", (r.category as String?) !in NOT_POI, exact,
                        id = osmId(r.osm_type as String?, r.osm_id), barangay = brgy, province = prov)?.let { out += it }
                }
            } catch (e: Throwable) { NavHost.log("nav: Nominatim: bad reply"); failed = true }
            else { NavHost.log("nav: Nominatim search failed (HTTP $code)"); failed = true }
            cb(out.sortedWith(Place.RANK), failed)
        }
    }

    /**
     * Best match for [query] near [near]: the offline places pack (Overture Maps, on the phone) first, then
     * Nominatim, then Photon. The first result whose own name matches (not just its street) wins; without one,
     * the best street/area match is used as an approximate destination. cb(position, label) or cb(null, error).
     */
    fun search(query: String, near: LatLng?, cb: (LatLng?, String) -> Unit) {
        parseLatLng(query)?.let { cb(it, query); return }
        MapLinks.parseDms(query)?.let { cb(it, "Dropped pin"); return }
        // Plus code typed or pasted ("H4PJ+5P2 Shop - address"): exact spot, no search needed.
        MapLinks.plusCode(query, near)?.let { (pos, rest) -> cb(pos, rest.substringBefore(" - ").substringBefore(",").trim().ifEmpty { query }); return }
        val weak = ArrayList<Place>()
        fun done(p: Place, how: String) { NavHost.log("nav: $how: ${p.label()} (${p.source})"); cb(p.pos, p.label().take(60)) }
        fun finish() {
            val f = PlaceText.dedupe(weak.sortedByDescending { it.score }).firstOrNull()
            if (f != null) done(f, "approximate (no exact match)") else cb(null, "no place found for \"${short(query)}\"")
        }
        fun step(found: List<Place>, next: () -> Unit) {
            val strong = found.firstOrNull { it.nameMatch }
            if (strong != null) { done(strong, "found"); return }
            weak += found
            next()
        }
        // [perf] = OfflinePlaces.search(query, near, 8), a slice at a time (Work.kt)
        val job = OfflinePlaces.SearchJob(query, near, 8, exact = false)
        Work.submit(job) {
            step(job.result) {
                nominatimSearch(query, near) { n -> step(n) { photonSearch(query, near) { p -> step(p) { finish() } } } }
            }
        }
    }

    /** Motorcycle route. cb(route, msg). */
    fun route(from: LatLng, to: LatLng, headingDeg: Double?, via: List<LatLng> = emptyList(), arrival: ArrivalCandidate? = null,
              cb: (Route?, String) -> Unit) =
        routes(from, to, headingDeg, 0, via, arrival) { list, msg -> cb(list.firstOrNull(), msg) }

    /**
     * Arrival with the destination on the right (Valhalla `preferred_side:"same"`). Off: on the 2026-12-27 test set
     * it lengthened routes for little gain (docs/ARRIVAL.md); the display point alone already gives side_of_street.
     */
    var preferSameSide = false

    /**
     * Route options (Settings, trip card). Philippine expressways (Skyway, NLEX, SLEX, CAVITEX, ...) are closed to
     * motorcycles under 400 cc (NMAX 155) and most are tolled, so both are avoided by default: use_tolls 0,
     * use_highways 0.3 (QC -> Tagaytay 2026-12-28: no toll, no expressway, 215 min; 0 also avoided them but took
     * 233 min; with both off the route takes SLEX / tolls, 143 min). The public server ignores Valhalla's hard
     * exclusions ("Hard exclusions are not allowed on this server").
     */
    var avoidTolls = true
    var avoidHighways = true

    /**
     * Best route plus up to [alternates] alternatives (Valhalla `alternates`). cb(routes, msg).
     * [arrival]: where to stop (Arrival.plan); null = the roadside of [to] (display point + no tunnel/bridge/ramp
     * snapping, docs/ARRIVAL.md). If the server rejects the arrival options (HTTP 400) the plain point is retried.
     * Route.snapM is measured from the arrival point.
     */
    fun routes(from: LatLng, to: LatLng, headingDeg: Double?, alternates: Int, via: List<LatLng> = emptyList(),
               arrival: ArrivalCandidate? = null, cb: (List<Route>, String) -> Unit) {
        val arr = arrival ?: Arrival.plan(ArrivalInput(to)).chosen
        val end = LatLng(arr.lat, arr.lon)
        val key = googleKey()
        if (key == null) { valhallaRoutes(from, headingDeg, alternates, via, arr, end, cb); return }
        googleRoutes(key, from, end, headingDeg, via) { rs, msg ->
            if (rs.isEmpty()) {
                NavHost.log("nav: Google routing failed ($msg): free routing instead")
                valhallaRoutes(from, headingDeg, alternates, via, arr, end, cb)
            } else cb(if (alternates > 0) rs.take(alternates + 1) else rs.take(1), "ok")
        }
    }

    /**
     * Faster-route check while riding (PhoneNav): Google's routes from [from] to [to], no free-routing fallback
     * (a free route can't be compared with Google's traffic times). cb(routes, msg); empty = no key or failed.
     */
    fun googleCheck(from: LatLng, to: LatLng, headingDeg: Double?, via: List<LatLng>, cb: (List<Route>, String) -> Unit) {
        val key = googleKey() ?: run { cb(emptyList(), "no Google key"); return }
        googleRoutes(key, from, to, headingDeg, via, cb)
    }

    /**
     * Google's own position of a shared place whose link has no position (Google Maps on the iPhone shares
     * `?q=<name, address>&ftid=…`): one Routes API request to [text] as an address, reading only where Google
     * ends the route. Cheapest Routes tier (DRIVE, no traffic, no options: "Compute Routes Essentials"), counted in
     * the daily Google requests. cb(null, why) when there is no key, no answer, or the spot is implausibly far.
     */
    fun googlePlace(from: LatLng?, text: String, cb: (LatLng?, String) -> Unit) {
        val key = googleKey() ?: run { cb(null, "no Google key"); return }
        // Google's exact pin first (Geocoding API, owner OK 2026-12-28: free 10,000 a month, then $5 per 1,000);
        // the Routes API's road spot only when Geocoding is not enabled for the key or has no precise answer.
        googleGeocode(key, from, text) { p, why ->
            if (p != null) { NavHost.log("nav: share: Google's pin (Geocoding)"); cb(p, "ok"); return@googleGeocode }
            // Routes needs an origin: without a GPS fix yet (cold start from a share) Geocoding is the only try.
            if (from == null) { cb(null, why); return@googleGeocode }
            NavHost.log("nav: share: Geocoding: $why, asking Routes")
            googleRouteEnd(key, from, text, cb)
        }
    }

    /** Geocoding API requests sent today (own daily cap, separate from the Routes quota). */
    private fun geocodeUsedToday(): Int {
        val parts = (Prefs.get("geocodeDay") ?: "").split(' ')
        return if (parts.size == 2 && parts[0] == today()) parts[1].toIntOrNull() ?: 0 else 0
    }

    /**
     * Google's position for "name, address" (the Geocoding API: what Google Maps pins for that text). Only a
     * precise answer counts (a building, a place, a street address, an exact house): a town or region centre
     * is no pin. cb(null, why) otherwise.
     */
    private fun googleGeocode(key: String, from: LatLng?, text: String, cb: (LatLng?, String) -> Unit) {
        if (geocodeUsedToday() >= 100) { cb(null, "daily geocoding cap (100) used up"); return }
        Prefs.set("geocodeDay", "${today()} ${geocodeUsedToday() + 1}")
        val url = "https://maps.googleapis.com/maps/api/geocode/json?region=ph&language=en&address=${enc(text)}&key=${enc(key)}"
        fetchWithin(url, 10_000) { body, code ->
            if (body == null) { cb(null, "no connection"); return@fetchWithin }
            val j = try { JSON.parse<dynamic>(body) } catch (e: Throwable) { null }
            val st = (j?.status as String?) ?: "HTTP $code"
            if (j == null || st != "OK") { cb(null, if (st == "REQUEST_DENIED") "not enabled for the key (${j?.error_message ?: ""})" else st); return@fetchWithin }
            val r = j.results[0]
            val types = (0 until (r.types.length as Int)).map { r.types[it] as String }
            val coarse = types.any { it in COARSE_TYPES } && types.none { it in PRECISE_TYPES }
            if (coarse) { cb(null, "only a town / area (${types.joinToString()})"); return@fetchWithin }
            val ll = r.geometry.location
            val pos = LatLng((ll.lat as Number).toDouble(), (ll.lng as Number).toDouble())
            if (from != null && Geo.distance(from, pos) > 300_000) { cb(null, "too far"); return@fetchWithin }
            cb(pos, "ok")
        }
    }
    private val PRECISE_TYPES = setOf("street_address", "premise", "subpremise", "establishment", "point_of_interest", "plus_code", "intersection")
    private val COARSE_TYPES = setOf("locality", "sublocality", "sublocality_level_1", "neighborhood", "administrative_area_level_1",
        "administrative_area_level_2", "administrative_area_level_3", "administrative_area_level_4", "administrative_area_level_5",
        "colloquial_area", "country", "postal_code", "political")

    /** The Routes API's end of a route to [text]: the road spot in front of the place (fallback of [googlePlace]). */
    private fun googleRouteEnd(key: String, from: LatLng, text: String, cb: (LatLng?, String) -> Unit) {
        if (googleUsedToday() >= 28) { cb(null, "daily Google requests used up"); return }
        val body = """{"origin":{"location":{"latLng":{"latitude":${from.lat},"longitude":${from.lon}}}},""" +
            """"destination":{"address":${JSON.stringify(text)}},"travelMode":"DRIVE","routingPreference":"TRAFFIC_UNAWARE","languageCode":"en"}"""
        val headers = """{"Content-Type":"application/json","X-Goog-Api-Key":${JSON.stringify(key)},"X-Goog-FieldMask":"routes.legs.endLocation"}"""
        countGoogleRequest()
        NavHost.post("https://routes.googleapis.com/directions/v2:computeRoutes", body, headers) { t, code ->
            if (t == null) { cb(null, "no connection"); return@post }
            val j = try { JSON.parse<dynamic>(t) } catch (e: Throwable) { null }
            if (j == null || code != 200) { cb(null, "HTTP $code ${j?.error?.status ?: ""}".trim()); return@post }
            val ll = try { j.routes[0].legs[0].endLocation.latLng } catch (e: Throwable) { null }
            if (ll == null || ll == undefined) { cb(null, "no place"); return@post }
            val p = LatLng((ll.latitude as Number).toDouble(), (ll.longitude as Number).toDouble())
            if (Geo.distance(from, p) > 300_000) { cb(null, "too far"); return@post }
            cb(p, "ok")
        }
    }

    /** Google route requests sent today (phone clock), all kinds: the daily cap is 30 (Cloud console quota). */
    fun googleUsedToday(): Int {
        val parts = (Prefs.get("googleDay") ?: "").split(' ')
        return if (parts.size == 2 && parts[0] == today()) parts[1].toIntOrNull() ?: 0 else 0
    }

    private fun countGoogleRequest() { Prefs.set("googleDay", "${today()} ${googleUsedToday() + 1}") }

    private fun today(): String {
        val d = kotlin.js.Date()
        return "${d.getFullYear()}-${d.getMonth() + 1}-${d.getDate()}"
    }

    fun hasGoogleKey(): Boolean = googleKey() != null

    /** The rider's Google Routes API key (Settings, kept on the phone), or null: Valhalla only. */
    private fun googleKey(): String? {
        if (!(js("typeof NavHost.post === 'function'") as Boolean)) return null
        return Prefs.get("googleKey")?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Google Routes API computeRoutes: TWO_WHEELER (the Google Maps motorcycle tab), traffic-aware, the same
     * avoid tolls / expressways options. Alternatives are always asked for (same price) and sorted by time, so
     * the first route is the fastest, like the one picked in Google Maps. Google gives no lane data.
     * Traffic on the line (TRAFFIC_ON_POLYLINE) adds no cost: two-wheeler routing is already Google's top
     * (Enterprise) price tier.
     */
    private fun googleRoutes(key: String, from: LatLng, end: LatLng, headingDeg: Double?, via: List<LatLng>,
                             cb: (List<Route>, String) -> Unit) {
        fun point(p: LatLng, extra: String = "") = """{"location":{"latLng":{"latitude":${p.lat},"longitude":${p.lon}}$extra}}"""
        val h = if (headingDeg != null) ""","heading":${((headingDeg.toInt() % 360) + 360) % 360}""" else ""
        val mid = if (via.isEmpty()) "" else
            ""","intermediates":[${via.joinToString(",") { """{"via":true,${point(it).drop(1).dropLast(1)}}""" }}]"""
        // Google refuses alternatives with intermediate points.
        val alt = if (via.isEmpty()) ""","computeAlternativeRoutes":true""" else ""
        val body = """{"origin":${point(from, h)},"destination":${point(end)}$mid,"travelMode":"TWO_WHEELER",""" +
            """"routingPreference":"TRAFFIC_AWARE"$alt,"extraComputations":["TRAFFIC_ON_POLYLINE"],"routeModifiers":{"avoidTolls":$avoidTolls,"avoidHighways":$avoidHighways},""" +
            """"languageCode":"en","units":"METRIC"}"""
        val fields = "routes.duration,routes.polyline.encodedPolyline,routes.legs.steps.startLocation," +
            "routes.legs.steps.navigationInstruction,routes.travelAdvisory.tollInfo,routes.travelAdvisory.speedReadingIntervals"
        val headers = """{"Content-Type":"application/json","X-Goog-Api-Key":${JSON.stringify(key)},"X-Goog-FieldMask":"$fields"}"""
        countGoogleRequest()
        NavHost.post("https://routes.googleapis.com/directions/v2:computeRoutes", body, headers) { text, code ->
            if (text == null) { cb(emptyList(), "no connection"); return@post }
            val j = try { JSON.parse<dynamic>(text) } catch (e: Throwable) { null }
            if (j == null || code != 200) { cb(emptyList(), "HTTP $code ${j?.error?.status ?: ""} ${j?.error?.message ?: ""}".trim()); return@post }
            val list = j.routes
            if (list == undefined || (list.length as Int) == 0) { cb(emptyList(), "no route"); return@post }
            val out = ArrayList<Route>()
            for (i in 0 until (list.length as Int)) {
                try { out += parseGoogle(list[i], end) } catch (e: Throwable) { NavHost.log("nav: bad Google route: ${e.message}") }
            }
            out.sortBy { it.durationS ?: Double.MAX_VALUE }
            NavHost.log("nav: Google routes: ${out.size} (${out.joinToString { "${(it.length / 100).toInt() / 10.0} km ${((it.durationS ?: 0.0) / 60).toInt()} min" }})")
            cb(out, if (out.isEmpty()) "unreadable answer" else "ok")
        }
    }

    private val googleOnto = Regex(" (?:onto|to stay on) (.+)$")
    private val googleOn = Regex(" on (.+?)(?: toward .*)?$")
    private val googleExit = Regex("take the (\\d+)(?:st|nd|rd|th) exit")

    fun parseGoogle(r: dynamic, requestedEnd: LatLng): Route {
        val poly = Polyline(decodePolyline(r.polyline.encodedPolyline as String, 1e5))
        val ms = ArrayList<Maneuver>()
        var prevAlong = 0.0
        var arriveType = ManeuverType.ARRIVE
        val legs = r.legs
        for (li in 0 until (legs.length as Int)) {
            val steps = legs[li].steps ?: continue
            for (k in 0 until (steps.length as Int)) {
                val st = steps[k]
                val ni = st.navigationInstruction
                // "Continue onto <new name>": the same road, no turn to show on the dash.
                if (ms.isNotEmpty() && ni?.maneuver == "NAME_CHANGE") continue
                val text = ((ni?.instructions as String?) ?: "").split("\n")
                val first = text.first().trim()
                if (text.any { it.contains("Destination will be on the right") }) arriveType = ManeuverType.ARRIVE_RIGHT
                if (text.any { it.contains("Destination will be on the left") }) arriveType = ManeuverType.ARRIVE_LEFT
                // Google sends "Keep left to continue on ..." as TURN_LEFT: the words decide (a fork, not a turn).
                val type = if (ms.isEmpty()) ManeuverType.DEPART
                    else if (first.startsWith("Keep left")) ManeuverType.KEEP_LEFT
                    else if (first.startsWith("Keep right")) ManeuverType.KEEP_RIGHT
                    else googleType(ni?.maneuver as String?)
                val loc = st.startLocation?.latLng
                val along = if (ms.isEmpty() || loc == undefined) 0.0 else
                    poly.project(LatLng((loc.latitude as Number).toDouble(), (loc.longitude as Number).toDouble()), prevAlong).along
                prevAlong = along
                // "Commonwealth Ave/Don Mariano Marcos Ave/Route 170/R-7": the first is the everyday name.
                val street = (googleOnto.find(first) ?: googleOn.find(first))?.groupValues?.get(1)?.split("/")?.first()?.trim() ?: ""
                val exit = googleExit.find(first)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val mv = Maneuver(along, type, street, first, exit)
                // "... onto/continue on Epifanio de los Santos Ave/Kamuning Flyover/..." or "EDSA-Shaw Underpass": the ramp's level.
                val names = (googleOnto.find(first) ?: googleOn.find(first))?.groupValues?.get(1)?.split("/") ?: emptyList()
                if (names.any { it.contains("Flyover", ignoreCase = true) }) mv.levelHint = app.pillion.nav.guidance.RouteLevels.FLYOVER
                else if (names.any { it.contains("Underpass", ignoreCase = true) || it.contains("Tunnel", ignoreCase = true) }) mv.levelHint = app.pillion.nav.guidance.RouteLevels.UNDERPASS
                ms += mv
            }
        }
        if (ms.isEmpty()) ms += Maneuver(0.0, ManeuverType.DEPART, "", "Depart")
        ms += Maneuver(poly.length, arriveType, "", "Arrive at your destination")
        val secs = (r.duration as String?)?.removeSuffix("s")?.toDoubleOrNull()
        val route = Route(poly, ms, durationS = secs, source = "google")
        route.hasToll = r.travelAdvisory?.tollInfo != undefined
        route.traffic = googleTraffic(r.travelAdvisory?.speedReadingIntervals, poly.points.size)
        route.optionsMatter = true
        route.snapM = Geo.distance(requestedEnd, poly.points.last())
        return route
    }

    /** Google's speed readings (point index ranges, speed NORMAL / SLOW / TRAFFIC_JAM) per segment, or null. */
    private fun googleTraffic(intervals: dynamic, points: Int): IntArray? {
        if (intervals == undefined || intervals == null || (intervals.length as Int) == 0) return null
        val out = IntArray(points - 1)
        for (i in 0 until (intervals.length as Int)) {
            val iv = intervals[i]
            val level = when (iv.speed as String?) { "SLOW" -> TRAFFIC_SLOW; "TRAFFIC_JAM" -> TRAFFIC_JAM; else -> TRAFFIC_NORMAL }
            if (level == TRAFFIC_NORMAL) continue
            // A missing start index is 0 (proto3 leaves zero values out).
            val a = ((iv.startPolylinePointIndex as Number?)?.toInt() ?: 0).coerceIn(0, points - 1)
            val b = ((iv.endPolylinePointIndex as Number?)?.toInt() ?: 0).coerceIn(0, points - 1)
            for (k in a until b) out[k] = level
        }
        return out
    }

    private fun googleType(m: String?): ManeuverType = when (m) {
        "TURN_SLIGHT_LEFT" -> ManeuverType.SLIGHT_LEFT
        "TURN_SLIGHT_RIGHT" -> ManeuverType.SLIGHT_RIGHT
        "TURN_LEFT" -> ManeuverType.LEFT
        "TURN_RIGHT" -> ManeuverType.RIGHT
        "TURN_SHARP_LEFT" -> ManeuverType.SHARP_LEFT
        "TURN_SHARP_RIGHT" -> ManeuverType.SHARP_RIGHT
        "UTURN_LEFT" -> ManeuverType.UTURN_LEFT
        "UTURN_RIGHT" -> ManeuverType.UTURN_RIGHT
        "RAMP_LEFT" -> ManeuverType.EXIT_LEFT
        "RAMP_RIGHT" -> ManeuverType.EXIT_RIGHT
        "FORK_LEFT" -> ManeuverType.KEEP_LEFT
        "FORK_RIGHT" -> ManeuverType.KEEP_RIGHT
        "ROUNDABOUT_LEFT", "ROUNDABOUT_RIGHT" -> ManeuverType.ROUNDABOUT
        "FERRY", "FERRY_TRAIN" -> ManeuverType.FERRY
        else -> ManeuverType.CONTINUE
    }

    private fun valhallaRoutes(from: LatLng, headingDeg: Double?, alternates: Int, via: List<LatLng>,
                               arr: ArrivalCandidate, end: LatLng, cb: (List<Route>, String) -> Unit) {
        val h = if (headingDeg != null) ""","heading":${headingDeg.toInt()},"heading_tolerance":60""" else ""
        // Valhalla only offers alternatives between two points.
        val alt = if (alternates > 0 && via.isEmpty()) ""","alternates":$alternates""" else ""
        // Stops from a shared Google route: pass through them (no stop, no U-turn).
        val mid = via.joinToString("") { """,{"lat":${it.lat},"lon":${it.lon},"type":"through"}""" }
        val tolls = avoidTolls; val highways = avoidHighways
        fun request(dest: String) = """{"locations":[{"lat":${from.lat},"lon":${from.lon}$h}$mid,$dest],""" +
            """"costing":"motorcycle","costing_options":{"motorcycle":{"use_highways":${if (highways) 0.3 else 0.5},""" +
            """"use_tolls":${if (tolls) 0 else 0.5}}}$alt,"directions_options":{"units":"kilometers"}}"""
        val plain = request("""{"lat":${end.lat},"lon":${end.lon}}""")
        val withOptions = request(Arrival.valhallaLocation(arr, preferSameSide))
        // With tolls / expressways avoided the routes never show them, so ask (in parallel, one route, no options)
        // whether the router would use one on this trip: only then are the options worth showing.
        var probe: Boolean? = if (tolls || highways) null else false
        var result: Pair<List<Route>, String>? = null
        fun finish() {
            val (rs, msg) = result ?: return
            val p = probe ?: return
            for (r in rs) r.optionsMatter = p || r.hasToll || r.hasHighway
            cb(rs, msg)
        }
        val done: (List<Route>, String) -> Unit = { rs, msg -> result = rs to msg; finish() }
        if (probe == null) {
            val probeReq = """{"locations":[{"lat":${from.lat},"lon":${from.lon}$h}$mid,{"lat":${end.lat},"lon":${end.lon}}],""" +
                """"costing":"motorcycle","directions_options":{"units":"kilometers"}}"""
            NavHost.fetch("${valhalla}route?json=${enc(probeReq)}") { body, code ->
                val s = if (body != null && code == 200) try { JSON.parse<dynamic>(body).trip.summary } catch (e: Throwable) { null } else null
                probe = s != null && (s.has_toll == true || s.has_highway == true)
                finish()
            }
        }
        fun send(req: String, fallback: Boolean) {
            NavHost.fetch("${valhalla}route?json=${enc(req)}") { body, code ->
                if (body == null) { done(emptyList(), "routing failed (no connection)"); return@fetch }
                val j = try { JSON.parse<dynamic>(body) } catch (e: Throwable) { null }
                if (fallback && code == 400 && req != plain) {
                    // Arrival options rejected by this server: the old request (plain destination point).
                    NavHost.log("nav: arrival options rejected (${j?.error ?: "HTTP 400"}): plain destination")
                    send(plain, false); return@fetch
                }
                if (j == null || code != 200 || j.trip == undefined) { done(emptyList(), "routing failed: ${j?.error ?: "HTTP $code"}"); return@fetch }
                val out = arrayListOf(parseValhalla(j, end))
                val alts = j.alternates
                if (alts != undefined) for (i in 0 until (alts.length as Int)) {
                    try { out += parseValhalla(alts[i], end) } catch (e: Throwable) { NavHost.log("nav: bad alternate: ${e.message}") }
                }
                // Valhalla orders by its cost (which includes the toll / expressway penalties), not by time: the
                // fastest first, so the first choice ("Fastest") really is the quickest.
                out.sortBy { it.durationS ?: Double.MAX_VALUE }
                done(out, "ok")
                // Lane arrows: the same request in OSRM format carries lane data; attach it to the turns afterwards
                // (guidance does not wait for it).
                NavHost.fetch("${valhalla}route?json=${enc(req.replace(alt, "").dropLast(1) + ""","format":"osrm"}""")}") { b2, c2 ->
                    if (b2 == null || c2 != 200) return@fetch
                    try { attachLanes(JSON.parse<dynamic>(b2), out) } catch (e: Throwable) { NavHost.log("nav: lanes: ${e.message}") }
                }
            }
        }
        send(withOptions, true)
    }

    /**
     * The road a route ended on: Valhalla /locate (verbose) at the arrival point with the same location options,
     * the candidate edge whose correlated point is nearest [routeEnd]. cb(null) on any failure.
     */
    fun locateEdge(arrival: ArrivalCandidate, routeEnd: LatLng, cb: (SnappedEdge?) -> Unit) {
        val req = """{"locations":[${Arrival.valhallaLocation(arrival, preferSameSide)}],"costing":"motorcycle","verbose":true}"""
        NavHost.fetch("${valhalla}locate?json=${enc(req)}") { body, code ->
            if (body == null || code != 200) { cb(null); return@fetch }
            try { cb(parseLocate(JSON.parse<dynamic>(body), routeEnd)) } catch (e: Throwable) { NavHost.log("nav: locate: ${e.message}"); cb(null) }
        }
    }

    fun parseLocate(j: dynamic, routeEnd: LatLng): SnappedEdge? {
        val edges = j[0].edges ?: return null
        var best: dynamic = null
        var bestD = Double.MAX_VALUE
        for (i in 0 until (edges.length as Int)) {
            val e = edges[i]
            val d = Geo.distance(routeEnd, LatLng((e.correlated_lat as Number).toDouble(), (e.correlated_lon as Number).toDouble()))
            if (d < bestD) { bestD = d; best = e }
        }
        if (best == null || best.edge == undefined) return null
        val ed = best.edge
        val cls = ed.classification
        val names = best.edge_info?.names
        return SnappedEdge(
            roadClass = (cls?.classification as? String) ?: "unknown",
            use = (cls?.use as? String) ?: "road",
            motorcycleAccess = ed.access?.motorcycle != false,
            bridge = ed.bridge == true, tunnel = ed.tunnel == true, link = cls?.link == true,
            destinationOnly = ed.destination_only == true,
            names = if (names == null || names == undefined) emptyList() else (0 until (names.length as Int)).map { names[it] as String },
        )
    }

    /** Grades [route]'s end for [arrival] (snap tier, road it ends on, U-turn / side): docs/ARRIVAL.md. */
    fun checkArrival(route: Route, arrival: ArrivalCandidate, cb: (ArrivalCheck) -> Unit) {
        locateEdge(arrival, route.destination) { edge -> cb(Arrival.check(arrival, Arrival.routeEnd(route, arrival.point, edge))) }
    }

    /**
     * Copies lane data from an OSRM-format route onto the matching turns of [routes]. The lanes for a turn are
     * on the last intersection with lanes before it (within 150 m) or on the turn itself. Only kept when they
     * say something (some lanes are wrong for the turn).
     */
    fun attachLanes(j: dynamic, routes: List<Route>) {
        val legs = j.routes[0].legs
        class Hint(val at: LatLng, val lanes: List<Lane>)
        val hints = ArrayList<Hint>()
        for (li in 0 until (legs.length as Int)) {
            val steps = legs[li].steps
            var carry: Pair<LatLng, List<Lane>>? = null
            for (k in 0 until (steps.length as Int)) {
                val st = steps[k]
                val loc = st.maneuver.location
                val at = LatLng((loc[1] as Number).toDouble(), (loc[0] as Number).toDouble())
                val ints = st.intersections
                fun lanesOf(ix: dynamic): List<Lane>? {
                    val ls = ix.lanes ?: return null
                    return (0 until (ls.length as Int)).map { q ->
                        val ind = ls[q].indications
                        Lane((0 until (ind.length as Int)).map { ind[it] as String }, ls[q].valid as Boolean)
                    }
                }
                val own = if (ints != undefined && (ints.length as Int) > 0) lanesOf(ints[0]) else null
                val prev = carry?.takeIf { app.pillion.nav.geo.Geo.distance(it.first, at) < 150 }?.second
                val ls = own ?: prev
                if (ls != null && ls.size >= 2 && ls.any { !it.use } && ls.any { it.use }) hints += Hint(at, ls)
                carry = null
                if (ints != undefined) for (q in (ints.length as Int) - 1 downTo 1) {
                    val l2 = lanesOf(ints[q]) ?: continue
                    val p = ints[q].location
                    carry = LatLng((p[1] as Number).toDouble(), (p[0] as Number).toDouble()) to l2
                    break
                }
            }
        }
        var n = 0
        for (r in routes) for (m in r.maneuvers) {
            val p = r.polyline.pointAt(m.along)
            val h = hints.minByOrNull { app.pillion.nav.geo.Geo.distance(it.at, p) } ?: continue
            if (app.pillion.nav.geo.Geo.distance(h.at, p) < 25) { m.lanes = h.lanes; n++ }
        }
        if (n > 0) NavHost.log("nav: lane arrows for $n turns")
    }

    private val refLike = Regex("^(AH|N|E|R)?-?[0-9]+[A-Z]?$")
    private fun isRef(s: String) = refLike.matches(s.trim())

    fun parseValhalla(j: dynamic, requestedEnd: LatLng? = null): Route {
        val leg = j.trip.legs[0]
        val poly = Polyline(decodePolyline6(leg.shape as String))
        val ms = ArrayList<Maneuver>()
        val arr = leg.maneuvers
        for (i in 0 until (arr.length as Int)) {
            val m = arr[i]
            val idx = (m.begin_shape_index as Int).coerceIn(0, poly.points.lastIndex)
            val names = m.street_names
            var street = ""
            if (names != undefined) {
                // Prefer a real name over a route number ("1", "AH26", "C-5" stay if nothing else).
                for (q in 0 until (names.length as Int)) { val nm = names[q] as String; if (street.isEmpty() || (isRef(street) && !isRef(nm))) street = nm }
            }
            val exit = if (m.roundabout_exit_count != undefined) m.roundabout_exit_count as Int else 0
            ms += Maneuver(poly.cumulative[idx], ValhallaFixture.mapType(m.type as Int), street, m.instruction as String, exit)
        }
        val r = Route(poly, ms, durationS = (j.trip.summary.time as Number).toDouble() * timeFactor, source = "valhalla")
        r.hasToll = j.trip.summary.has_toll == true; r.hasHighway = j.trip.summary.has_highway == true
        if (requestedEnd != null) r.snapM = Geo.distance(requestedEnd, poly.points.last())
        return r
    }

    /** Roads within [radiusM] of [route] (corridor), for the map and offline rerouting; parks, water etc. within [areaM]. */
    fun corridor(route: Route, radiusM: Int, areaM: Int, cb: (RoadNetwork?, String) -> Unit) {
        val pts = route.polyline.points
        val step = maxOf(120.0, route.length / 180)
        val samples = ArrayList<LatLng>()
        var last: LatLng? = null
        for (p in pts) if (last == null || Geo.distance(last, p) >= step) { samples += p; last = p }
        if (samples.last() != pts.last()) samples += pts.last()
        roadsAround(samples, radiusM, minOf(areaM, radiusM, 700), cb)
    }

    /** Roads within [radiusM] of a point (free ride map). */
    fun area(center: LatLng, radiusM: Int, cb: (RoadNetwork?, String) -> Unit) = roadsAround(listOf(center), radiusM, minOf(radiusM, 700), cb)

    private fun roadsAround(samples: List<LatLng>, radiusM: Int, b: Int, cb: (RoadNetwork?, String) -> Unit) {
        val coords = samples.joinToString(",") { "${(it.lat * 1e5).toInt() / 1e5},${(it.lon * 1e5).toInt() / 1e5}" }
        // Roads (incl. alleys and footpaths for the map; footpaths are never routed), plus buildings, parks and
        // water closer in. Ways with tags first, then their points without tags (smaller answer).
        val q = "[out:json][timeout:60];(" +
            "way(around:$radiusM,$coords)[\"highway\"~\"^($DRIVABLE|$MINOR)$\"][\"footway\"!~\"^(sidewalk|crossing)$\"][\"area\"!=\"yes\"];" +
            "way(around:$b,$coords)[\"building\"];" +
            "way(around:$b,$coords)[\"leisure\"~\"^(park|garden|pitch|playground|golf_course)$\"];" +
            "way(around:$b,$coords)[\"landuse\"~\"^(grass|recreation_ground|cemetery|forest|meadow)$\"];" +
            "way(around:$b,$coords)[\"natural\"~\"^(water|wood|scrub|grassland)$\"];" +
            "way(around:$b,$coords)[\"landuse\"=\"village_green\"];" +
            "way(around:$b,$coords)[\"leisure\"=\"track\"][\"area\"=\"yes\"];" +
            "way(around:$b,$coords)[\"waterway\"~\"^(river|canal|stream|drain|ditch)$\"][\"tunnel\"!~\".\"];" +
            "way(around:$b,$coords)[\"highway\"=\"pedestrian\"][\"area\"=\"yes\"];" +
            "way(around:$b,$coords)[\"place\"=\"square\"];" +
            "way(around:$b,$coords)[\"landuse\"~\"^(residential|commercial|retail|industrial|education)$\"];" +
            "way(around:$b,$coords)[\"amenity\"~\"^(university|college|school|hospital)$\"];" +
            "rel(around:$b,$coords)[\"type\"=\"multipolygon\"][\"landuse\"~\"^(residential|commercial|retail|industrial|education)$\"];" +
            "rel(around:$b,$coords)[\"type\"=\"multipolygon\"][\"amenity\"~\"^(university|college|school|hospital)$\"];" +
            "way(around:$b,$coords)[\"amenity\"=\"parking\"][\"parking\"!~\"^(multi-storey|underground|rooftop)$\"];" +
            "way(around:$radiusM,$coords)[\"railway\"~\"^(rail|light_rail|subway|monorail)$\"][!\"service\"];" +
            // Big parks, rivers and lakes are often multipolygon relations (their outlines are member ways).
            "rel(around:$b,$coords)[\"type\"=\"multipolygon\"][\"leisure\"~\"^(park|garden|pitch|playground|golf_course)$\"];" +
            "rel(around:$b,$coords)[\"type\"=\"multipolygon\"][\"landuse\"~\"^(grass|recreation_ground|cemetery|forest|meadow)$\"];" +
            "rel(around:$b,$coords)[\"type\"=\"multipolygon\"][\"natural\"~\"^(water|wood|scrub|grassland)$\"];" +
            "rel(around:$b,$coords)[\"type\"=\"multipolygon\"][\"building\"];" +
            ");out body qt;>;out skel qt;"
        fun attempt(i: Int) {
            NavHost.fetch("${overpass[i]}?data=${enc(q)}") { body, code ->
                if (body == null || code != 200) {
                    NavHost.log("nav: map server ${i + 1} failed (HTTP $code)")
                    if (i + 1 < overpass.size) attempt(i + 1) else cb(null, "map download failed (HTTP $code)")
                    return@fetch
                }
                // Busy servers answer 200 with an XML error page: treat like a failure and try the next one.
                val net = try { parseOverpass(JSON.parse(body)) } catch (e: Throwable) { null }
                if (net != null) cb(net, "ok")
                else if (i + 1 < overpass.size) { NavHost.log("nav: map server ${i + 1} gave no data"); attempt(i + 1) }
                else cb(null, "map download failed (servers busy)")
            }
        }
        attempt(0)
    }

    fun parseOverpass(j: dynamic): RoadNetwork? {
        val els = j.elements
        val nodeIdx = HashMap<Double, Int>()
        val raw = HashMap<Double, LatLng>()
        val n = els.length as Int
        for (i in 0 until n) { val e = els[i]; if (e.type == "node") raw[(e.id as Number).toDouble()] = LatLng(e.lat as Double, e.lon as Double) }
        val nodes = ArrayList<LatLng>()
        val ways = ArrayList<Way>()
        val areas = ArrayList<MapArea>()
        val rails = ArrayList<MapLine>()
        fun kindOf(t: dynamic) = when {
            t.building != undefined -> MapArea.BUILDING
            t.natural == "water" -> MapArea.WATER
            t.natural == "wood" || t.landuse == "forest" -> MapArea.WOOD
            t.highway == "pedestrian" || t.place == "square" -> MapArea.PLAZA
            t.amenity == "parking" -> MapArea.PARKING
            t.landuse == "residential" -> MapArea.RESIDENTIAL
            t.landuse == "commercial" || t.landuse == "retail" -> MapArea.COMMERCIAL
            t.landuse == "industrial" -> MapArea.INDUSTRIAL
            t.landuse == "education" || t.amenity == "university" || t.amenity == "college" || t.amenity == "school" || t.amenity == "hospital" -> MapArea.CAMPUS
            t.leisure == "pitch" || t.leisure == "track" -> MapArea.PITCH
            t.landuse == "cemetery" -> MapArea.CEMETERY
            t.natural == "scrub" -> MapArea.SCRUB
            t.landuse == "grass" || t.landuse == "meadow" || t.landuse == "village_green" || t.natural == "grassland" -> MapArea.GRASS
            else -> MapArea.PARK
        }
        // Multipolygon relations: join their outer member ways into rings.
        val wayNodes = HashMap<Double, List<Double>>()
        for (i in 0 until n) {
            val e = els[i]
            if (e.type == "way") { val wn = e.nodes; wayNodes[(e.id as Number).toDouble()] = (0 until (wn.length as Int)).map { (wn[it] as Number).toDouble() } }
        }
        for (i in 0 until n) {
            val e = els[i]
            if (e.type != "relation" || e.tags == undefined) continue
            val ms = e.members ?: continue
            val pieces = (0 until (ms.length as Int)).mapNotNull { k ->
                val m = ms[k]
                if (m.type == "way" && (m.role == "outer" || m.role == "")) wayNodes[(m.ref as Number).toDouble()] else null
            }
            for (ring in Rings.assemble(pieces)) {
                val pts = ring.mapNotNull { raw[it] }
                if (pts.size >= 3) areas += MapArea(kindOf(e.tags), DoubleArray(pts.size) { pts[it].lat }, DoubleArray(pts.size) { pts[it].lon })
            }
        }
        for (i in 0 until n) {
            val e = els[i]
            if (e.type != "way") continue
            val t = e.tags ?: continue
            val hw = t.highway as String?
            val rw = t.railway as String?
            if (hw == null && rw != null) {
                val wn = e.nodes
                val pts = (0 until (wn.length as Int)).mapNotNull { raw[(wn[it] as Number).toDouble()] }
                var layer = ((t.layer as String?) ?: "0").toIntOrNull() ?: 0
                if (t.tunnel != undefined && t.tunnel != "no") layer = minOf(layer, -1)
                if (pts.size >= 2) rails += MapLine(if (rw == "rail") 0 else 1, layer, DoubleArray(pts.size) { pts[it].lat }, DoubleArray(pts.size) { pts[it].lon })
                continue
            }
            val ww = t.waterway as String?
            if (hw == null && t.natural == undefined && ww in setOf("river", "canal", "stream", "drain", "ditch")) {
                val wn = e.nodes
                val pts = (0 until (wn.length as Int)).mapNotNull { raw[(wn[it] as Number).toDouble()] }
                if (pts.size >= 2) rails += MapLine(if (ww == "river" || ww == "canal") 2 else 3, 0, DoubleArray(pts.size) { pts[it].lat }, DoubleArray(pts.size) { pts[it].lon })
                continue
            }
            if (hw == null || t.area == "yes") {
                val kind = kindOf(t)
                val wn = e.nodes
                val pts = (0 until (wn.length as Int)).mapNotNull { raw[(wn[it] as Number).toDouble()] }
                if (pts.size >= 3) areas += MapArea(kind, DoubleArray(pts.size) { pts[it].lat }, DoubleArray(pts.size) { pts[it].lon })
                continue
            }
            val ow = (t.oneway as String?) ?: "no"
            val rb = t.junction == "roundabout" || t.junction == "circular"
            var oneway = if (ow == "yes" || ow == "true" || ow == "1") 1 else if (ow == "-1") -1 else 0
            if (rb && oneway == 0) oneway = 1
            val ms = ((t.maxspeed as String?) ?: "0").split(' ')[0].toIntOrNull() ?: 0
            val name = ((t.name as String?) ?: (t.ref as String?) ?: "").replace("|", "/")
            val ids = ArrayList<Int>()
            val wn = e.nodes
            for (k in 0 until (wn.length as Int)) {
                val id = (wn[k] as Number).toDouble()
                val p = raw[id] ?: continue
                ids += nodeIdx.getOrPut(id) { nodes += p; nodes.size - 1 }
            }
            val tok = Way.token(hw, t.lanes as String?, t.layer as String?, t.bridge as String?, t.tunnel as String?)
            if (ids.size >= 2) ways += Way.make(tok, oneway, ms, rb, name, ids.toIntArray())
        }
        return if (nodes.isEmpty() || ways.isEmpty()) null else RoadNetwork(nodes, ways, areas, rails)
    }

    fun decodePolyline6(s: String): List<LatLng> = decodePolyline(s, 1e6)

    fun decodePolyline(s: String, scale: Double): List<LatLng> {
        val out = ArrayList<LatLng>()
        var i = 0; var lat = 0L; var lon = 0L
        while (i < s.length) {
            for (which in 0..1) {
                var shift = 0; var result = 0L
                while (true) {
                    val b = s[i++].code - 63
                    result = result or ((b and 0x1f).toLong() shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                val d = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
                if (which == 0) lat += d else lon += d
            }
            out += LatLng(lat / scale, lon / scale)
        }
        return out
    }
}
