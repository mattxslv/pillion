package app.pillion.nav.search

import app.pillion.nav.geo.LatLng
import kotlin.math.floor

/**
 * Reads places out of shared map links and text: "lat,lon", plus codes, geo: URIs, OpenStreetMap links, and
 * Google Maps / Apple Maps links.
 *
 * Exact positions (owner's decision 2026-12-28, personal use): a shared place must land exactly where Google
 * Maps shows it, so the place position embedded in Google links (`!3d<lat>!4d<lon>`, directions `!1d<lon>!2d<lat>`)
 * and Apple's `ll=` of a named place ARE used. (Earlier builds took only the name and address and searched them
 * in open data, because Google Maps Platform Terms §3.2.3(e) / Apple DPLA Att. 6 §2.4 restrict using those
 * positions with a non-Google / non-Apple map.) Links without a position (Google `?q=name&ftid=…`) still go
 * through the name/address search. The map camera (`@lat,lon`, `center=`, `#map=`) is never a place position.
 */
object MapLinks {
    enum class Provider { GOOGLE, APPLE, OSM, GEO, OTHER }

    /** A place from a link: [point] only when the link holds coordinates we may use, else [text] to search. */
    class PlaceRef(val text: String, val point: LatLng?) {
        override fun toString() = if (point != null) "${point.lat},${point.lon}" else text
    }

    /** Directions: stops in order, then the destination. */
    class Directions(val stops: List<PlaceRef>, val destination: PlaceRef, val twoWheeler: Boolean)

    class Shared(val provider: Provider, val place: PlaceRef?, val directions: Directions?)

    private const val NUM = "(-?\\d{1,3}(?:\\.\\d+)?)"

    /** "14.65,121.04" (or with spaces) -> LatLng, else null. */
    fun parseLatLng(q: String): LatLng? {
        val p = q.trim().split(',').map { it.trim().toDoubleOrNull() }
        return if (p.size == 2 && p[0] != null && p[1] != null && p[0]!! in -90.0..90.0 && p[1]!! in -180.0..180.0 &&
            q.contains('.')) LatLng(p[0]!!, p[1]!!) else null
    }

    /** Degrees-minutes-seconds as Google writes dropped pins: 14°39'15.1"N 121°02'10.3"E. */
    fun parseDms(q: String): LatLng? {
        val m = Regex("(\\d{1,3})°\\s*(\\d{1,2})['′]\\s*([\\d.]+)[\"″]?\\s*([NS])[\\s,+]*(\\d{1,3})°\\s*(\\d{1,2})['′]\\s*([\\d.]+)[\"″]?\\s*([EW])")
            .find(q) ?: return null
        val g = m.groupValues
        fun v(d: String, mi: String, s: String, h: String) =
            (d.toDouble() + mi.toDouble() / 60 + (s.toDoubleOrNull() ?: 0.0) / 3600) * (if (h == "S" || h == "W") -1 else 1)
        return LatLng(v(g[1], g[2], g[3], g[4]), v(g[5], g[6], g[7], g[8]))
    }

    /** %XX (UTF-8) decoding; "+" stays (callers decide). Malformed escapes are kept as they are. */
    fun percentDecode(s: String): String {
        val out = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val h = s.substring(i + 1, i + 3)
                val v = if (h.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) h.toInt(16) else null
                if (v != null) { out += v.toByte(); i += 3; continue }
            }
            for (b in c.toString().encodeToByteArray()) out += b
            i++
        }
        return out.toByteArray().decodeToString()
    }

    private fun decodeUrl(u: String) = percentDecode(u.replace('+', ' '))

    private fun param(u: String, k: String): String? =
        Regex("[?&]$k=([^&#]*)").find(u)?.groupValues?.get(1)?.let { decodeUrl(it).trim() }?.takeIf { it.isNotEmpty() }

    private const val OLC = "23456789CFGHJMPQRVWX"

    /**
     * Open Location Code (plus code, an open standard) in text: "H4PJ+5P2 Shop - address", sometimes with
     * the "+" turned into a space. Returns its centre and the rest of the text. Short codes (4 + 2/3 chars)
     * are completed with the 1° cell nearest to [near], as in the official recoverNearest.
     */
    fun plusCode(text: String, near: LatLng?): Pair<LatLng, String>? {
        val m = Regex("(?:^|\\s)([$OLC]{8}|[$OLC]{4})[+ ]([$OLC]{2,3})(?=\\s|,|$)", RegexOption.IGNORE_CASE).find(text.uppercase())
            ?: return null
        var head = m.groupValues[1]
        val tail = m.groupValues[2]
        val rest = text.removeRange(m.range).trim()
        if (head.length == 4) {
            val ref = near ?: return null
            fun digit(v: Double, r: Double) = OLC[(floor(v / r).toInt() % 20 + 20) % 20]
            head = "${digit(ref.lat + 90, 20.0)}${digit(ref.lon + 180, 20.0)}${digit(ref.lat + 90, 1.0)}${digit(ref.lon + 180, 1.0)}" + head
            val c = decodeOlc(head + tail)
            var lat = c.lat; var lon = c.lon
            if (ref.lat + 0.5 < lat && lat - 1 >= -90) lat -= 1.0 else if (ref.lat - 0.5 > lat && lat + 1 <= 90) lat += 1.0
            if (ref.lon + 0.5 < lon) lon -= 1.0 else if (ref.lon - 0.5 > lon) lon += 1.0
            return LatLng(lat, lon) to rest
        }
        return decodeOlc(head + tail) to rest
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

    fun provider(url: String): Provider {
        val host = Regex("^[a-z]+://([^/?#]+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.lowercase() ?: ""
        return when {
            url.startsWith("geo:", ignoreCase = true) -> Provider.GEO
            host.contains("google.") || host.endsWith("goo.gl") || host == "g.co" -> Provider.GOOGLE
            host.contains("maps.apple") || host == "apple.co" -> Provider.APPLE
            host.contains("openstreetmap.org") || host == "osm.org" -> Provider.OSM
            else -> Provider.OTHER
        }
    }

    /**
     * Labels map apps put on a spot that is not a named place ("Dropped pin"): never searched as a name.
     */
    fun isPlaceholderName(s: String): Boolean = s.trim().lowercase().trimEnd(':', '.') in setOf(
        "dropped pin", "pinned location", "my location", "your location", "current location", "shared location",
        "marked location", "location", "map", "google maps", "apple maps", "unnamed road",
    )

    /** A user-picked spot written in [s] as numbers ("14.6,121.0" or DMS), else null. */
    private fun pin(s: String?): LatLng? = s?.let { parseLatLng(it) ?: parseDms(it) }

    private fun ref(text: String): PlaceRef = PlaceRef(text, pin(text))

    /** Parse a (resolved) link. Null when it names no place we can use. */
    fun parse(url: String): Shared? {
        val p = provider(url)
        return when (p) {
            Provider.GEO -> parseGeo(url)
            Provider.GOOGLE -> parseGoogle(url)
            Provider.APPLE -> parseApple(url)
            Provider.OSM -> {
                val lat = param(url, "mlat")?.toDoubleOrNull(); val lon = param(url, "mlon")?.toDoubleOrNull()
                if (lat != null && lon != null) Shared(p, PlaceRef("", LatLng(lat, lon)), null) else null
            }
            Provider.OTHER -> {
                val q = param(url, "q") ?: param(url, "query") ?: param(url, "ll")
                q?.let { Shared(p, ref(it), null) }
            }
        }
    }

    private fun parseGeo(url: String): Shared? {
        // geo:14.6,121.0?q=14.6,121.0(Label)  or  geo:0,0?q=Some+address
        val body = url.substringAfter(':').substringBefore('?')
        val q = param("?" + url.substringAfter('?', ""), "q")
        val label = q?.let { Regex("\\(([^)]*)\\)").find(it)?.groupValues?.get(1) } ?: ""
        val qPoint = q?.substringBefore('(')?.let { parseLatLng(it) }
        val point = qPoint ?: parseLatLng(body.substringBefore(';'))?.takeIf { it.lat != 0.0 || it.lon != 0.0 }
        if (point != null) return Shared(Provider.GEO, PlaceRef(label, point), null)
        return q?.substringBefore('(')?.trim()?.takeIf { it.isNotEmpty() }?.let { Shared(Provider.GEO, PlaceRef(it, null), null) }
    }

    /** Google's position of the place in a link's data blob ("…!8m2!3d14.6554!4d121.0336…"), the last one. */
    fun googlePlacePoint(u: String): LatLng? =
        Regex("!3d(-?\\d{1,3}\\.\\d+)!4d(-?\\d{1,3}\\.\\d+)").findAll(u).lastOrNull()?.let {
            LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble())
        }?.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }

    /**
     * One entry of Google's `geocode=` parameter: base64 protobuf with the position as field 2 (latitude) and
     * field 3 (longitude), each a fixed32 in millionths of a degree ("FTLq3wAdOoI3Bw==" = 14.674482, 121.07833).
     * Null for an empty or unreadable entry, or no position in it.
     */
    fun googleGeocodePoint(entry: String): LatLng? {
        val b = base64(entry.trim()) ?: return null
        var i = 0; var lat: Int? = null; var lon: Int? = null
        fun fixed32(at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)
        fun varint(): Long? {
            var v = 0L; var shift = 0
            while (i < b.size && shift < 64) { val x = b[i++].toInt() and 0xFF; v = v or ((x and 0x7F).toLong() shl shift); if (x < 0x80) return v; shift += 7 }
            return null
        }
        while (i < b.size) {
            val key = varint() ?: return null
            val field = (key shr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> varint() ?: return null
                1 -> i += 8
                2 -> { val n = varint() ?: return null; i += n.toInt() }
                5 -> { if (i + 4 > b.size) return null; val v = fixed32(i); i += 4; if (field == 2) lat = v else if (field == 3) lon = v }
                else -> return null
            }
        }
        val la = (lat ?: return null) / 1e6; val lo = (lon ?: return null) / 1e6
        return LatLng(la, lo).takeIf { la in -90.0..90.0 && lo in -180.0..180.0 && (la != 0.0 || lo != 0.0) }
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    /** Standard or URL-safe base64, padding optional; null when it is not base64. */
    private fun base64(s: String): ByteArray? {
        val t = s.trimEnd('=').replace(' ', '+').replace('-', '+').replace('_', '/')   // '+' read back as a space
        if (t.isEmpty()) return null
        val out = ArrayList<Byte>(t.length * 3 / 4)
        var acc = 0; var bits = 0
        for (ch in t) {
            val v = B64.indexOf(ch); if (v < 0) return null
            acc = (acc shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; out += ((acc shr bits) and 0xFF).toByte() }
        }
        return out.toByteArray()
    }

    /** Directions link: the destination's position ("…!2m2!1d<lon>!2d<lat>…", the last waypoint). */
    private fun googleDirPoint(u: String): LatLng? =
        Regex("!1d(-?\\d{1,3}\\.\\d+)!2d(-?\\d{1,3}\\.\\d+)").findAll(u).lastOrNull()?.let {
            LatLng(it.groupValues[2].toDouble(), it.groupValues[1].toDouble())
        }?.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }

    private fun parseGoogle(raw: String): Shared? {
        val u = raw
        // The place's exact position when the link has one (dropped pins and typed coordinates come first).
        fun place(text: String): PlaceRef {
            val r = ref(text)
            if (r.point != null) return r
            return googlePlacePoint(u)?.let { PlaceRef(text, it) } ?: r
        }
        // Older style directions: maps.google.com/?saddr=…&daddr=<place>[+to:<next>]. Google Maps on the iPhone
        // shares a route this way; `geocode=` then holds Google's own position of the start and each place, in
        // order, so the destination is exact instead of searched by its address text.
        param(u, "daddr")?.let { d ->
            val places = d.split(" to:", "+to:").map { it.trim() }.filter { it.isNotEmpty() }
            if (places.isEmpty()) return null
            val points = param(u, "geocode")?.split(';')?.map { googleGeocodePoint(it) } ?: emptyList()
            // geocode = saddr;daddr parts: the last [places.size] entries are the places (when the counts match).
            val placePoints = if (points.size >= places.size) points.takeLast(places.size) else List(places.size) { null }
            val refs = places.mapIndexed { i, t -> val r = ref(t); if (r.point == null && placePoints[i] != null) PlaceRef(t, placePoints[i]) else r }
            return Shared(Provider.GOOGLE, null, Directions(refs.dropLast(1), refs.last(), u.contains("dirflg=2")))
        }
        val path = decodeUrl(u.substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#'))
        if (path.startsWith("maps/dir") || path.contains("/maps/dir")) {
            if (u.contains("api=1")) {
                val dest = param(u, "destination") ?: return null
                val stops = (param(u, "waypoints") ?: "").split('|').map { it.trim() }.filter { it.isNotEmpty() }
                return Shared(Provider.GOOGLE, null, Directions(stops.map { ref(it) }, ref(dest), param(u, "travelmode") == "two-wheeler"))
            }
            // /maps/dir/<origin>/<stop>/…/<destination>/@camera/data=…  ("Your location" leaves the origin empty).
            val segs = path.substringAfter("maps/dir/").split('/').takeWhile { !it.startsWith("@") && !it.startsWith("data=") }
                .map { it.trim() }
            val places = segs.drop(1).filter { it.isNotEmpty() }
            if (places.isEmpty()) return null
            val last = ref(places.last())
            val dest = if (last.point == null) googleDirPoint(u)?.let { PlaceRef(last.text, it) } ?: last else last
            return Shared(Provider.GOOGLE, null, Directions(places.dropLast(1).map { ref(it) }, dest, u.contains("!3e9")))
        }
        if (u.contains("api=1")) param(u, "query")?.let { return Shared(Provider.GOOGLE, ref(it), null) }
        // Review pages (/maps/reviews/…) and Street View / map views name no place we can read.
        if (path.contains("maps/reviews")) return Shared(Provider.GOOGLE, null, null)
        // /maps/search/<lat>,+<lon> (a dropped pin, as Google Maps shares it) or /maps/search/<words>.
        Regex("maps/search/([^/@?]+)").find(path)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            return Shared(Provider.GOOGLE, ref(it.replace(Regex(",\\s+"), ",")), null)
        }
        // /maps/place/<name or dropped-pin coordinates>/@camera/data=…
        Regex("/place/([^/@?]+)").find(path)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            return Shared(Provider.GOOGLE, place(it), null)
        }
        // ?q=<name, address> or ?q=<lat,lon> (a dropped pin; with ftid/cid a business: coordinates dropped).
        (param(u, "q") ?: param(u, "query"))?.let { return Shared(Provider.GOOGLE, place(it.removePrefix("loc:")), null) }
        return null
    }

    private fun parseApple(u: String): Shared? {
        val name = param(u, "q") ?: param(u, "name")
        val address = param(u, "address")
        val daddr = param(u, "daddr")
        if (daddr != null) return Shared(Provider.APPLE, null, Directions(emptyList(), ref(daddr), false))
        val text = listOfNotNull(name, address).distinct().joinToString(", ")
        // ll / coordinate: the place's exact position (a named place too, see the note at the top).
        val pinned = pin(name) ?: pin(param(u, "ll") ?: param(u, "coordinate") ?: param(u, "sll"))
        if (pinned != null) return Shared(Provider.APPLE, PlaceRef(text, pinned), null)
        return if (text.isNotEmpty()) Shared(Provider.APPLE, PlaceRef(text, null), null) else null
    }
}
