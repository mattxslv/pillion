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
import app.pillion.nav.route.Lane
import app.pillion.nav.route.Maneuver
import app.pillion.nav.route.Route
import app.pillion.nav.route.ValhallaFixture

/**
 * Free, key-less OpenStreetMap services (no paid APIs; see docs/PHONE_SCRIPT.md for usage policies):
 *  - Nominatim: place search (max 1 request/s, identifying User-Agent set by the Swift host)
 *  - Valhalla (FOSSGIS public server): motorcycle routing
 *  - Overpass: road data along the route corridor (for drawing the map and offline rerouting)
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

    /**
     * Reads a Google Maps URL: exact place coordinates (`!3d…!4d…`), `q=`/`ll=`/`destination=` coordinates,
     * or the map centre `@lat,lon`; plus the place name from `/place/<name>/` or a text `q=`.
     */
    fun parseGoogleMaps(rawUrl: String): Pair<LatLng?, String> {
        val u = try { (js("decodeURIComponent")(rawUrl.replace("+", " ")) as String) } catch (e: Throwable) { rawUrl }
        fun ll(m: MatchResult?) = m?.let { LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
        val num = "(-?\\d{1,3}\\.\\d+)"
        val name = Regex("/place/([^/@?]+)").find(u)?.groupValues?.get(1)?.trim()
            ?: Regex("[?&](?:q|query)=([^&]+)").find(u)?.groupValues?.get(1)?.takeIf { parseLatLng(it) == null }?.trim()
            ?: ""
        val exact = ll(Regex("!3d$num!4d$num").find(u))
            ?: ll(Regex("[?&](?:q|ll|sll|query|destination|daddr|center|coordinate)=$num,\\s*$num").find(u))
        // The "@lat,lon" map centre is only a fallback when there is no name to search for.
        val centre = if (name.isEmpty()) ll(Regex("@$num,$num").find(u)) else null
        return (exact ?: centre) to name
    }

    /** A shared Google Maps *directions* link: stops (in order) and the destination. */
    class Directions(val stops: List<LatLng>, val destination: LatLng?, val destName: String, val twoWheeler: Boolean)

    /**
     * Reads Google Maps directions URLs, e.g.
     * `/maps/dir/<origin>/<stop>/<destination>/@…/data=…!1m5!1m1!1s0x…!2m2!1d<lon>!2d<lat>…!3e9`
     * or `/maps/dir/?api=1&destination=…&waypoints=…`. Places without coordinates in the path take the next
     * `!1d<lon>!2d<lat>` pair from the data part. Returns null when it is not a directions link.
     */
    fun parseGoogleDirections(rawUrl: String): Directions? {
        val u = try { (js("decodeURIComponent")(rawUrl.replace("+", " ")) as String) } catch (e: Throwable) { rawUrl }
        // Older style: maps.google.com/?saddr=…&daddr=<place or lat,lon>[+to:<next>]
        // (Google Maps for iPhone shares directions like this.) `geocode=` holds one packed coordinate per place:
        // start;stop…;destination, each base64 of protobuf fields 2 = lat·1e6, 3 = lon·1e6 (fixed32).
        Regex("[?&]daddr=([^&]+)").find(u)?.groupValues?.get(1)?.let { d ->
            val places = d.split("+to:", " to:").map { it.trim() }.filter { it.isNotEmpty() }
            val destText = places.lastOrNull() ?: return null
            val geo = Regex("[?&]geocode=([^&]+)").find(rawUrl)?.groupValues?.get(1)
                ?.let { try { js("decodeURIComponent")(it) as String } catch (e: Throwable) { it } }
                ?.split(';')?.map { packedLatLng(it) } ?: emptyList()
            // Without "saddr" there is no start entry in geocode.
            val g = if (Regex("[?&]saddr=").containsMatchIn(u) && geo.size > places.size) geo.drop(1) else geo
            val saddr = Regex("[?&]saddr=([^&]+)").find(u)?.groupValues?.get(1)?.let { parseLatLng(it) }
            fun place(i: Int, text: String) = g.getOrNull(i) ?: parseLatLng(text) ?: plusCode(text, saddr)?.first
            val dest = place(places.lastIndex, destText)
            val name = (plusCode(destText, saddr)?.second ?: destText).substringBefore(" - ").substringBefore(",").trim()
            return Directions(places.dropLast(1).mapIndexedNotNull { i, t -> place(i, t) }, dest,
                if (parseLatLng(name) == null) name else "", u.contains("dirflg=2"))
        }
        if (!u.contains("/maps/dir")) return null
        val num = "(-?\\d{1,3}\\.\\d+)"
        if (u.contains("api=1")) {
            fun param(k: String) = Regex("[?&]$k=([^&]+)").find(u)?.groupValues?.get(1)?.trim()
            val dest = param("destination") ?: return null
            val stops = (param("waypoints") ?: "").split('|').mapNotNull { parseLatLng(it) }
            return Directions(stops, parseLatLng(dest), if (parseLatLng(dest) == null) dest else "", param("travelmode") == "two-wheeler")
        }
        val path = u.substringAfter("/maps/dir/").substringBefore("/@").substringBefore("/data=").substringBefore("?")
        // "Your location" as the start leaves the first place empty (/maps/dir//Destination/...): keep its slot.
        val all = path.split('/').map { it.trim() }
        val segs = listOf(all.first()) + all.drop(1).filter { it.isNotEmpty() }
        if (segs.size < 2) return null
        val pairs = Regex("!1d$num!2d$num").findAll(u).map { LatLng(it.groupValues[2].toDouble(), it.groupValues[1].toDouble()) }.toMutableList()
        // Which path places need a coordinate pair from the data part (origin only if there are spare pairs).
        val needs = segs.drop(1).count { parseLatLng(it) == null }
        val origin = segs[0]
        if (parseLatLng(origin) == null && pairs.size > needs) pairs.removeAt(0)
        val pts = segs.drop(1).map { s -> parseLatLng(s) ?: pairs.removeFirstOrNull() }
        val destName = segs.last().let { if (parseLatLng(it) != null) "" else it.substringBefore(",").trim() }
        return Directions(pts.dropLast(1).filterNotNull(), pts.last(), destName, u.contains("!3e9"))
    }

    /** Google's packed coordinate (base64 protobuf: 0x15 lat·1e6, 0x1d lon·1e6, little-endian fixed32). */
    private fun packedLatLng(b64: String): LatLng? {
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val bytes = ArrayList<Int>()
        var buf = 0; var bits = 0
        for (ch in b64.trim().replace('-', '+').replace('_', '/')) {
            val v = abc.indexOf(ch); if (v < 0) continue
            buf = (buf shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; bytes += (buf shr bits) and 0xFF }
        }
        fun i32(at: Int) = bytes[at] or (bytes[at + 1] shl 8) or (bytes[at + 2] shl 16) or (bytes[at + 3] shl 24)
        var lat: Double? = null; var lon: Double? = null
        var i = 0
        while (i < bytes.size) {
            val tag = bytes[i]; i++
            when {
                tag == 0x15 && i + 4 <= bytes.size -> { lat = i32(i) / 1e6; i += 4 }
                tag == 0x1d && i + 4 <= bytes.size -> { lon = i32(i) / 1e6; i += 4 }
                tag and 7 == 5 -> i += 4                                   // other fixed32
                tag and 7 == 1 -> i += 8                                   // fixed64 (e.g. the place id)
                tag and 7 == 0 -> { while (i < bytes.size && bytes[i] and 0x80 != 0) i++; i++ }   // varint
                else -> break
            }
        }
        val la = lat ?: return null; val lo = lon ?: return null
        return if (la in -90.0..90.0 && lo in -180.0..180.0 && (la != 0.0 || lo != 0.0)) LatLng(la, lo) else null
    }

    private fun short(q: String) = q.trim().let { if (it.length > 28) it.take(27).trimEnd() + "…" else it }

    private const val OLC = "23456789CFGHJMPQRVWX"

    /**
     * Google Maps shares often carry an Open Location Code ("H4PJ+5P2 Shop name - address", sometimes with
     * the "+" turned into a space). Returns the code's centre and the text around it, or null. Short codes
     * (4 + 2/3 chars) are completed with the 1°-cell nearest to [near], as in the official recoverNearest.
     */
    fun plusCode(text: String, near: LatLng?): Pair<LatLng, String>? {
        val m = Regex("(?:^|\\s)([$OLC]{8}|[$OLC]{4})[+ ]([$OLC]{2,3})(?=\\s|,|$)", RegexOption.IGNORE_CASE).find(text.uppercase())
            ?: return null
        var head = m.groupValues[1]
        val tail = m.groupValues[2]
        val pad = 8 - head.length
        if (pad > 0) {
            val ref = near ?: return null
            val res = 1.0
            fun digit(v: Double, r: Double) = OLC[(kotlin.math.floor(v / r).toInt() % 20 + 20) % 20]
            // The 4 missing characters are the 20° and 1° pairs of the reference position.
            head = "${digit(ref.lat + 90, 20.0)}${digit(ref.lon + 180, 20.0)}${digit(ref.lat + 90, 1.0)}${digit(ref.lon + 180, 1.0)}" + head
            val c = decodeOlc(head + tail)
            var lat = c.lat; var lon = c.lon
            if (ref.lat + res / 2 < lat && lat - res >= -90) lat -= res else if (ref.lat - res / 2 > lat && lat + res <= 90) lat += res
            if (ref.lon + res / 2 < lon) lon -= res else if (ref.lon - res / 2 > lon) lon += res
            return LatLng(lat, lon) to text.removeRange(m.range).trim()
        }
        return decodeOlc(head + tail) to text.removeRange(m.range).trim()
    }

    private fun decodeOlc(code: String): LatLng {
        var lat = -90.0; var lon = -180.0; var r = 20.0
        val pairs = code.take(10)
        var i = 0
        while (i + 1 < pairs.length) {
            lat += OLC.indexOf(pairs[i]) * r; lon += OLC.indexOf(pairs[i + 1]) * r
            i += 2; if (i < pairs.length) r /= 20
        }
        var latSize = r; var lonSize = r
        if (code.length > 10) {
            val g = OLC.indexOf(code[10]); latSize = r / 5; lonSize = r / 4
            lat += (g / 4) * latSize; lon += (g % 4) * lonSize
        }
        return LatLng(lat + latSize / 2, lon + lonSize / 2)
    }

    /** "14.65,121.04" → LatLng, else null. */
    fun parseLatLng(q: String): LatLng? {
        val p = q.split(',').map { it.trim().toDoubleOrNull() }
        return if (p.size == 2 && p[0] != null && p[1] != null && p[0]!! in -90.0..90.0) LatLng(p[0]!!, p[1]!!) else null
    }

    /** Photon (komoot): free OSM search with fuzzier matching than Nominatim; fair use, no key. */
    var photon = "https://photon.komoot.io/"

    private class Hit(val pos: LatLng, val name: String, val label: String, val importance: Double, val poi: Boolean = true)

    private val NOT_POI = setOf("highway", "place", "boundary")
    private val GENERIC = setOf("the", "shop", "store", "branch", "inc", "inc.", "corp", "co", "ltd", "and", "&", "-")

    /**
     * Best match for [query] near [near]. Asks Apple Maps (app builds with NavHost.placeSearch), then
     * Nominatim, then Photon, and stops at the first result whose name has the query's first word (the
     * brand: "Jollibee", "OneStop"), so a shop beats the street it is on. Without one, the first plain
     * result (often the street from the address) is used and logged as approximate. OSM results farther
     * than 300 km are dropped unless the query names a wider area (has a comma), so a bare shop name never
     * routes to another country. cb(position, displayName) or cb(null, error).
     */
    fun search(query: String, near: LatLng?, cb: (LatLng?, String) -> Unit) {
        parseLatLng(query)?.let { cb(it, query); return }
        // Plus code typed or pasted ("H4PJ+5P2 Shop - address"): exact spot, no search needed.
        plusCode(query, near)?.let { (pos, rest) -> cb(pos, rest.substringBefore(" - ").substringBefore(",").trim().ifEmpty { query }); return }
        val ql = query.trim().lowercase()
        val head = ql.substringBefore(",").split(Regex("[\\s,]+")).firstOrNull { it.isNotEmpty() && it !in GENERIC } ?: ""
        val maxKm = if (query.contains(',')) 20000.0 else 300.0
        fun close(h: Hit) = near == null || Geo.distance(near, h.pos) <= maxKm * 1000
        fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        fun strong(h: Hit): Boolean {
            if (head.isEmpty() || !h.poi) return false
            val w = words(h.name)
            return w.any { it == head || (head.length >= 4 && it.startsWith(head)) } || h.name.lowercase().replace(" ", "").startsWith(head)
        }
        var fallback: Hit? = null
        fun done(h: Hit, how: String) { NavHost.log("nav: $how: ${h.label}"); cb(h.pos, h.label) }
        // Strong close hit -> done. Else remember the first close hit as the approximate fallback.
        fun take(hits: List<Hit>, src: String, prefer: (List<Hit>) -> Hit? = { it.firstOrNull() }): Boolean {
            val ok = hits.filter { close(it) }
            val s = ok.filter { strong(it) }
            val h = prefer(s)
            if (h != null) { done(h, "found by $src"); return true }
            // Fallback = a street/area result (the address), never some other business.
            if (fallback == null) fallback = ok.firstOrNull { !it.poi }
            return false
        }
        fun finish() {
            val f = fallback
            if (f != null) done(f, "approximate (no exact match)") else cb(null, "no place found for \"${short(query)}\"")
        }
        fun photonStep() {
            var url = "${photon}api/?limit=8&q=${enc(query)}"
            if (near != null) url += "&lat=${near.lat}&lon=${near.lon}"
            NavHost.fetch(url) { body, code ->
                val hits = ArrayList<Hit>()
                if (body != null && code == 200) try {
                    val fs = JSON.parse<dynamic>(body).features
                    for (i in 0 until (fs.length as Int)) {
                        val p = fs[i].properties; val c = fs[i].geometry.coordinates
                        val nm = (p.name as String?) ?: (p.street as String?) ?: ""
                        val area = listOfNotNull(p.street as String?, p.district as String?, p.city as String?).filter { it != nm }
                        hits += Hit(LatLng((c[1] as Number).toDouble(), (c[0] as Number).toDouble()), nm,
                            (listOf(nm) + area).filter { it.isNotEmpty() }.take(2).joinToString(", "), 0.0,
                            (p.osm_key as String?) !in NOT_POI)
                    }
                } catch (e: Throwable) { }
                if (!take(hits, "Photon")) finish()
            }
        }
        fun nominatimStep() {
            var url = "${nominatim}search?format=jsonv2&limit=8&q=${enc(query)}"
            if (near != null) {
                val d = 0.5
                url += "&viewbox=${near.lon - d},${near.lat + d},${near.lon + d},${near.lat - d}"
            }
            NavHost.fetch(url) { body, code ->
                val hits = ArrayList<Hit>()
                if (body != null && code == 200) try {
                    val arr = JSON.parse<dynamic>(body)
                    for (i in 0 until (arr.length as Int)) {
                        val r = arr[i]
                        hits += Hit(LatLng((r.lat as String).toDouble(), (r.lon as String).toDouble()), (r.name as String?) ?: "",
                            (r.display_name as String).split(", ").take(2).joinToString(", "), (r.importance as Number?)?.toDouble() ?: 0.0,
                            (r.category as String?) !in NOT_POI)
                    }
                } catch (e: Throwable) { }
                else NavHost.log("nav: Nominatim search failed (HTTP $code)")
                // Among name matches the most important (a city over a street of the same name).
                if (!take(hits, "OpenStreetMap") { l -> l.maxByOrNull { it.importance } }) photonStep()
            }
        }
        if (js("typeof NavHost.placeSearch === 'function'") as Boolean) {
            NavHost.placeSearch(query, near?.lat ?: Double.NaN, near?.lon ?: Double.NaN) { body, err ->
                val hits = ArrayList<Hit>()
                if (body != null) try {
                    val arr = JSON.parse<dynamic>(body)
                    for (i in 0 until (arr.length as Int)) {
                        val r = arr[i]; val nm = (r.name as String?) ?: ""
                        val addr = ((r.address as String?) ?: "").split(", ").firstOrNull { it.isNotEmpty() && it != nm }
                        hits += Hit(LatLng((r.lat as Number).toDouble(), (r.lon as Number).toDouble()), nm,
                            listOfNotNull(nm.ifEmpty { null }, addr).joinToString(", "), 0.0, r.poi != false)
                    }
                } catch (e: Throwable) { }
                if (err != null) NavHost.log("nav: Apple Maps search: $err")
                if (!take(hits, "Apple Maps")) nominatimStep()
            }
        } else nominatimStep()
    }

    /** Motorcycle route. cb(route, msg). */
    fun route(from: LatLng, to: LatLng, headingDeg: Double?, via: List<LatLng> = emptyList(), cb: (Route?, String) -> Unit) =
        routes(from, to, headingDeg, 0, via) { list, msg -> cb(list.firstOrNull(), msg) }

    /** Best route plus up to [alternates] alternatives (Valhalla `alternates`). cb(routes, msg). */
    fun routes(from: LatLng, to: LatLng, headingDeg: Double?, alternates: Int, via: List<LatLng> = emptyList(),
               cb: (List<Route>, String) -> Unit) {
        val h = if (headingDeg != null) ""","heading":${headingDeg.toInt()},"heading_tolerance":60""" else ""
        // Valhalla only offers alternatives between two points.
        val alt = if (alternates > 0 && via.isEmpty()) ""","alternates":$alternates""" else ""
        // Stops from a shared Google route: pass through them (no stop, no U-turn).
        val mid = via.joinToString("") { """,{"lat":${it.lat},"lon":${it.lon},"type":"through"}""" }
        val req = """{"locations":[{"lat":${from.lat},"lon":${from.lon}$h}$mid,{"lat":${to.lat},"lon":${to.lon}}],""" +
            // Philippine expressways (Skyway, NLEX, SLEX, ...) are closed to motorcycles under 400 cc (NMAX 155):
            // without these options Valhalla happily routes onto the Skyway.
            """"costing":"motorcycle","costing_options":{"motorcycle":{"use_highways":0.3,"use_tolls":0}}""" +
            """$alt,"directions_options":{"units":"kilometers"}}"""
        NavHost.fetch("${valhalla}route?json=${enc(req)}") { body, code ->
            if (body == null) { cb(emptyList(), "routing failed (no connection)"); return@fetch }
            val j = JSON.parse<dynamic>(body)
            if (code != 200 || j.trip == undefined) { cb(emptyList(), "routing failed: ${j.error ?: "HTTP $code"}"); return@fetch }
            val out = arrayListOf(parseValhalla(j))
            val alts = j.alternates
            if (alts != undefined) for (i in 0 until (alts.length as Int)) {
                try { out += parseValhalla(alts[i]) } catch (e: Throwable) { NavHost.log("nav: bad alternate: ${e.message}") }
            }
            cb(out, "ok")
            // Lane arrows: the same request in OSRM format carries lane data; attach it to the turns afterwards
            // (guidance does not wait for it).
            NavHost.fetch("${valhalla}route?json=${enc(req.replace(alt, "").dropLast(1) + ""","format":"osrm"}""")}") { b2, c2 ->
                if (b2 == null || c2 != 200) return@fetch
                try { attachLanes(JSON.parse<dynamic>(b2), out) } catch (e: Throwable) { NavHost.log("nav: lanes: ${e.message}") }
            }
        }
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

    fun parseValhalla(j: dynamic): Route {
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
        return Route(poly, ms, durationS = (j.trip.summary.time as Number).toDouble() * timeFactor, source = "valhalla")
    }

    /** Roads within [radiusM] of [route] (corridor), for the map and offline rerouting. */
    fun corridor(route: Route, radiusM: Int, cb: (RoadNetwork?, String) -> Unit) {
        val pts = route.polyline.points
        val step = maxOf(120.0, route.length / 180)
        val samples = ArrayList<LatLng>()
        var last: LatLng? = null
        for (p in pts) if (last == null || Geo.distance(last, p) >= step) { samples += p; last = p }
        if (samples.last() != pts.last()) samples += pts.last()
        roadsAround(samples, radiusM, cb)
    }

    /** Roads within [radiusM] of a point (free ride map). */
    fun area(center: LatLng, radiusM: Int, cb: (RoadNetwork?, String) -> Unit) = roadsAround(listOf(center), radiusM, cb)

    private fun roadsAround(samples: List<LatLng>, radiusM: Int, cb: (RoadNetwork?, String) -> Unit) {
        val coords = samples.joinToString(",") { "${(it.lat * 1e5).toInt() / 1e5},${(it.lon * 1e5).toInt() / 1e5}" }
        // Roads (incl. alleys and footpaths for the map; footpaths are never routed), plus buildings, parks and
        // water closer in. Ways with tags first, then their points without tags (smaller answer).
        val b = minOf(radiusM, 700)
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

    fun decodePolyline6(s: String): List<LatLng> {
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
            out += LatLng(lat / 1e6, lon / 1e6)
        }
        return out
    }
}
