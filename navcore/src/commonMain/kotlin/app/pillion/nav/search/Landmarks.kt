package app.pillion.nav.search

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * Landmark pack reader + identity matching (pack built by tools/places/osm_landmarks.py; format in
 * docs/POI_ACCURACY.md). Pure common code: the JS loader (js/LandmarkPack.kt) only reads and inflates tiles.
 *
 * Data: OpenStreetMap (ODbL) outlines/arrival features, Wikidata (CC0) coordinates, Overture-derived
 * suspect-coordinate table.
 */

/** One outline ring; [outer] false = a hole. Points in degrees, not closed (last != first). */
class LandmarkRing(val outer: Boolean, val lat: DoubleArray, val lon: DoubleArray)

/** A named property / landmark: an OSM element (id "w123", "r456", "n789") or a Wikidata-only item ("Q123"). */
class Landmark(
    val id: String,
    /** mall, hospital, school, university, college, clinic, fuel, market, townhall, attraction, museum, theme_park,
     *  park, airport, airport_terminal, station, government, supermarket, department_store, retail_area, building
     *  (OSM); Wikidata-only items: mall, hospital, university, college, airport. */
    val category: String,
    val name: String,
    val altNames: List<String>,
    val brand: String,
    val brandWikidata: String,
    val wikidata: String,
    /** A point inside the outline (area centroid when inside, else the middle of the widest inside stretch). */
    val rep: LatLng,
    val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double,
    private val ringText: String,
    private val originLat: Double, private val originLon: Double,
    /** Wikidata's own P625 coordinate for this item (independent-ish evidence), when linked. */
    val wikidataPos: LatLng?,
    /** How that coordinate is referenced on Wikidata: none, imported (from a wiki), stated, url, other. */
    val wikidataRef: String,
    val tags: Map<String, String>,
) {
    val source: String get() = if (id.startsWith("Q")) "wikidata" else "osm"
    val hasOutline: Boolean get() = ringText.isNotEmpty()
    /** "relation/8646163", "way/…", "node/…" (OSM), or "wikidata/Q…". */
    val ref: String get() = when (id[0]) {
        'r' -> "relation/" + id.substring(1); 'w' -> "way/" + id.substring(1); 'n' -> "node/" + id.substring(1)
        else -> "wikidata/$id"
    }
    /** Arrival features in or around this property (filled by the tile parser). */
    var arrivals: List<ArrivalFeature> = emptyList(); internal set

    val rings: List<LandmarkRing> by lazy { decodeRings(ringText, originLat, originLon) }

    /** Inside the outline (holes excluded)? Always false without an outline. */
    fun contains(p: LatLng): Boolean {
        if (!hasOutline || p.lat < minLat || p.lat > maxLat || p.lon < minLon || p.lon > maxLon) return false
        return LandmarkGeo.inside(p, rings)
    }

    /** Metres from [p] to the property: 0 inside, else to the outline; to [rep] when there is no outline. */
    fun distanceM(p: LatLng): Double = when {
        !hasOutline -> Geo.distance(p, rep)
        contains(p) -> 0.0
        else -> LandmarkGeo.distanceToRings(p, rings)
    }

    /** Rough metres from [p] to the bounding box (0 inside it), for prefiltering. */
    fun boxDistanceM(p: LatLng): Double {
        val dy = max(0.0, max(minLat - p.lat, p.lat - maxLat)) * LandmarkGeo.M_PER_DEG
        val dx = max(0.0, max(minLon - p.lon, p.lon - maxLon)) * LandmarkGeo.M_PER_DEG * cos(Geo.toRad(p.lat))
        return hypot(dx, dy)
    }

    override fun toString() = "$id $category \"$name\""
}

/**
 * Something that helps arriving at a property. [kind]: entrance (entrance=*), parking_entrance, parking
 * (amenity=parking area or node), moto_parking (amenity=motorcycle_parking), gate (barrier=gate/lift_gate),
 * service_junction (a node where a highway=service way touching the property meets a public road; tags carry
 * road=<name>, road_class, way=w<id>, end=yes|no plus the service way's service/access/motorcycle/oneway tags).
 * [owners]: the landmarks it belongs to and its distance to each outline in metres (0 = inside; -1 = only the
 * service way, not the junction itself, touches the property).
 */
class ArrivalFeature(
    val id: String, val kind: String, val pos: LatLng, val tags: Map<String, String>,
    val owners: List<Pair<Landmark, Int>>,
    private val ringText: String, private val originLat: Double, private val originLon: Double,
) {
    /** Outline of a parking area, when it is one. */
    val rings: List<LandmarkRing> by lazy { decodeRings(ringText, originLat, originLon) }
    override fun toString() = "$id $kind $tags"
}

/**
 * A coordinate that many sources reuse. [kind]: "stack" = [count] (4-19) differently named Overture places on
 * exactly this coordinate (1e-6 degrees: a building's tenants, a mall's shops, or a placeholder);
 * "placeholder" = 20+ names, or names listed in 3+ different towns, on one coordinate (a geocoder fallback);
 * "place" = an OSM city/town/municipality node (count 0). [label] starts with "<n> towns: " for Overture rows.
 */
class SuspectPoint(val kind: String, val pos: LatLng, val count: Int, val label: String)

/** One parsed tile of the landmark pack. */
class LandmarkTile(text: String) {
    val originLat: Double
    val originLon: Double
    val landmarks: List<Landmark>
    val arrivals: List<ArrivalFeature>
    val suspects: List<SuspectPoint>
    /** Box holding every landmark outline and suspect point of the tile. */
    val minLat: Double; val minLon: Double; val maxLat: Double; val maxLon: Double

    init {
        val lines = text.split('\n')
        val head = lines.firstOrNull()?.split('\t') ?: emptyList()
        require(head.size >= 4 && head[0] == "#landmarks") { "not a landmark tile" }
        originLat = head[2].toDouble(); originLon = head[3].toDouble()
        val lms = ArrayList<Landmark>(); val afs = ArrayList<ArrivalFeature>(); val sps = ArrayList<SuspectPoint>()
        val byOwner = HashMap<Int, MutableList<ArrivalFeature>>()
        fun lat(s: String) = originLat + s.toInt() / 1e5
        fun lon(s: String) = originLon + s.toInt() / 1e5
        for (i in 1 until lines.size) {
            val l = lines[i]
            if (l.length < 3) continue
            val f = l.split('\t')
            when (f[0]) {
                "L" -> {
                    val b = f[10].split(',')
                    var wdPos: LatLng? = null; var wdRef = ""; var wd = f[7]
                    if (f[12].isNotEmpty()) {
                        val w = f[12].split(',')
                        wdPos = LatLng(lat(w[0]), lon(w[1])); if (wd.isEmpty()) wd = w[2]; wdRef = w.getOrElse(3) { "" }
                    }
                    lms += Landmark(f[1], f[2], f[3], split(f[4], '|'), f[5], f[6], wd, LatLng(lat(f[8]), lon(f[9])),
                        lat(b[0]), lon(b[1]), lat(b[2]), lon(b[3]), f[11], originLat, originLon, wdPos, wdRef, tagMap(f[13]))
                }
                "W" -> {
                    val p = LatLng(lat(f[5]), lon(f[6]))
                    val tags = if (f[7].isEmpty()) emptyMap() else mapOf("admin" to f[7])
                    lms += Landmark(f[1], f[2], f[3], split(f[4], '|'), "", "", f[1], p, p.lat, p.lon, p.lat, p.lon, "",
                        originLat, originLon, p, f.getOrElse(8) { "" }, tags)
                }
                "A" -> {
                    val owners = ArrayList<Pair<Landmark, Int>>(); val ownerIdx = ArrayList<Int>()
                    for (o in f[3].split(',')) {
                        val k = o.indexOf(':')
                        val li = o.substring(0, k).toInt()
                        if (li < lms.size) { owners += lms[li] to o.substring(k + 1).toInt(); ownerIdx += li }
                    }
                    val a = ArrivalFeature(f[1], f[2], LatLng(lat(f[4]), lon(f[5])), tagMap(f[6]), owners,
                        f.getOrElse(7) { "" }, originLat, originLon)
                    afs += a
                    for (li in ownerIdx) byOwner.getOrPut(li) { ArrayList() } += a
                }
                "S" -> sps += SuspectPoint(f[1], LatLng(lat(f[2]), lon(f[3])), f[4].toInt(), f.getOrElse(5) { "" })
            }
        }
        for ((i, list) in byOwner) lms[i].arrivals = list
        landmarks = lms; arrivals = afs; suspects = sps
        var y0 = originLat; var x0 = originLon; var y1 = originLat + 0.5; var x1 = originLon + 0.5
        for (l in lms) { y0 = min(y0, l.minLat); x0 = min(x0, l.minLon); y1 = max(y1, l.maxLat); x1 = max(x1, l.maxLon) }
        for (s in sps) { y0 = min(y0, s.pos.lat); x0 = min(x0, s.pos.lon); y1 = max(y1, s.pos.lat); x1 = max(x1, s.pos.lon) }
        minLat = y0; minLon = x0; maxLat = y1; maxLon = x1
    }

    /** Rough metres from [p] to [minLat]..[maxLon] (0 inside). */
    fun boxDistanceM(p: LatLng): Double {
        val dy = max(0.0, max(minLat - p.lat, p.lat - maxLat)) * LandmarkGeo.M_PER_DEG
        val dx = max(0.0, max(minLon - p.lon, p.lon - maxLon)) * LandmarkGeo.M_PER_DEG * cos(Geo.toRad(p.lat))
        return hypot(dx, dy)
    }

    private companion object {
        fun split(s: String, c: Char) = if (s.isEmpty()) emptyList() else s.split(c)
        fun tagMap(s: String): Map<String, String> {
            if (s.isEmpty()) return emptyMap()
            val m = LinkedHashMap<String, String>()
            for (kv in s.split(';')) { val k = kv.indexOf('='); if (k > 0) m[kv.substring(0, k)] = kv.substring(k + 1) }
            return m
        }
    }
}

/** Rings: ';'-separated, each 'o' (outer) or 'i' (hole) + comma list of E5 ints, first pair from the tile
 *  origin, the rest deltas from the previous point. */
internal fun decodeRings(s: String, oy: Double, ox: Double): List<LandmarkRing> {
    if (s.isEmpty()) return emptyList()
    val out = ArrayList<LandmarkRing>()
    for (r in s.split(';')) {
        if (r.length < 2) continue
        val v = r.substring(1).split(',')
        val n = v.size / 2
        val la = DoubleArray(n); val lo = DoubleArray(n)
        var y = 0; var x = 0
        for (i in 0 until n) { y += v[2 * i].toInt(); x += v[2 * i + 1].toInt(); la[i] = oy + y / 1e5; lo[i] = ox + x / 1e5 }
        out += LandmarkRing(r[0] == 'o', la, lo)
    }
    return out
}

object LandmarkGeo {
    const val M_PER_DEG = 111_195.0

    /** Even-odd test over all rings (holes excluded). */
    fun inside(p: LatLng, rings: List<LandmarkRing>): Boolean {
        var c = false
        for (r in rings) {
            val n = r.lat.size
            var j = n - 1
            for (i in 0 until n) {
                val yi = r.lat[i]; val yj = r.lat[j]
                if ((yi > p.lat) != (yj > p.lat)) {
                    val x = r.lon[i] + (p.lat - yi) * (r.lon[j] - r.lon[i]) / (yj - yi)
                    if (p.lon < x) c = !c
                }
                j = i
            }
        }
        return c
    }

    /** Metres from [p] to the nearest ring edge (local plane). */
    fun distanceToRings(p: LatLng, rings: List<LandmarkRing>): Double {
        val k = cos(Geo.toRad(p.lat)) * M_PER_DEG
        var best = Double.MAX_VALUE
        for (r in rings) {
            val n = r.lat.size
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ax = (r.lon[i] - p.lon) * k; val ay = (r.lat[i] - p.lat) * M_PER_DEG
                val bx = (r.lon[j] - p.lon) * k; val by = (r.lat[j] - p.lat) * M_PER_DEG
                val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else min(1.0, max(0.0, -(ax * dx + ay * dy) / l2))
                val d = hypot(ax + t * dx, ay + t * dy)
                if (d < best) best = d
            }
        }
        return best
    }
}

/** Loaded landmark tiles; spatial queries by plain scan with a bounding-box prefilter (≤ ~5 000 per tile). */
class LandmarkIndex(tiles: List<LandmarkTile> = emptyList()) {
    private val tiles = ArrayList(tiles)
    fun add(t: LandmarkTile) { tiles += t }
    val landmarks: List<Landmark> get() = tiles.flatMap { it.landmarks }
    val suspects: List<SuspectPoint> get() = tiles.flatMap { it.suspects }

    /** Landmarks whose property comes within [radiusM] of [p] (box prefilter, then outline distance). */
    fun near(p: LatLng, radiusM: Double): List<Landmark> {
        val out = ArrayList<Landmark>()
        for (t in tiles) if (t.boxDistanceM(p) <= radiusM) for (l in t.landmarks) if (l.boxDistanceM(p) <= radiusM) out += l
        return out
    }

    fun suspectsNear(p: LatLng, radiusM: Double): List<SuspectPoint> =
        tiles.filter { it.boxDistanceM(p) <= radiusM }.flatMap { t -> t.suspects.filter { Geo.distance(it.pos, p) <= radiusM } }

    /** The landmarks with this OSM id ("w158626610") or Wikidata id. */
    fun byId(id: String): List<Landmark> = tiles.flatMap { t -> t.landmarks.filter { it.id == id || (id.startsWith("Q") && it.wikidata == id) } }
}

/**
 * Strict identity matching of a place name against landmark names.
 *
 *  - SAME: same name. Both sides' words (folded, minus a few filler words) must agree exactly, except words that
 *    name the stated admin area (the share's / listing's town or province, or the landmark's addr:city /
 *    addr:province). So "SM City Dasmariñas" ≠ "SM Marketmall Dasmariñas" ≠ "SM Savemore Dasmariñas", and
 *    "SM Dasmariñas" matches none of them; spacing variants ("Market Mall" = "Marketmall") are equal.
 *  - WIKIDATA: the same Wikidata item (candidate wikidata / brand-free).
 *  - NAMED_INSIDE: the candidate's name contains the property's whole name as consecutive words plus words of
 *    its own ("Jollibee SM City Dasmariñas"); only for properties (mall, campus, hospital, airport, market…)
 *    with names of 2+ words. The candidate then claims to be INSIDE that property.
 */
object LandmarkMatch {
    enum class Relation { SAME, WIKIDATA, NAMED_INSIDE }

    class Hit(val landmark: Landmark, val relation: Relation, val via: String) {
        override fun toString() = "$relation ${landmark.id} \"${landmark.name}\" via \"$via\""
    }

    private val FILLER = setOf("the", "of", "and", "ng", "inc", "corp", "corporation", "co", "ltd", "branch", "ph", "philippines")
    /** Properties a shop can be inside of (NAMED_INSIDE). */
    val PROPERTY_CATS = setOf("mall", "university", "college", "school", "hospital", "airport", "airport_terminal",
        "market", "retail_area", "theme_park", "department_store", "supermarket", "station", "park")
    /** Words never counted as admin words (they distinguish branches/formats). */
    private val NOT_ADMIN = setOf("sm", "city", "center", "centre", "mall", "market", "marketmall", "megamall", "savemore",
        "hypermarket", "supermarket", "plaza", "place", "town", "square", "hospital", "medical", "university", "college")

    /** Folded name words minus filler words and stray letters ("McDonald's" -> [mcdonald]). */
    fun words(s: String): List<String> = PlaceText.words(s).filter { it !in FILLER && (it.length > 1 || it[0].isDigit()) }

    /** Admin words for matching, from free-text admin names ("Dasmariñas City, Cavite" -> dasmarinas, cavite). */
    fun adminWords(vararg names: String?): Set<String> =
        names.filterNotNull().flatMap { PlaceText.words(it) }.filter { it.length >= 3 && it !in NOT_ADMIN && it !in FILLER }.toSet()

    private fun containsRun(hay: List<String>, needle: List<String>): Int {
        if (needle.isEmpty() || needle.size > hay.size) return -1
        for (i in 0..hay.size - needle.size) if ((needle.indices).all { hay[i + it] == needle[it] }) return i
        return -1
    }

    /**
     * Is [cand] the same name as [lmName] (see SAME)? Extra words are allowed on ONE side only: candidate words
     * that are admin words ([candAdmin] = the listing's/share's own town/province, [lmAdmin] = the landmark's
     * addr:city/province), or landmark words that name the candidate's stated town ([candAdmin]). Both sides
     * having different extra words ("SM City San Pablo" vs "SM City Santa Rosa") is never the same name.
     */
    fun sameName(cand: String, lmName: String, candAdmin: Set<String>, lmAdmin: Set<String> = emptySet()): Boolean {
        val c = words(cand); val l = words(lmName)
        if (c.isEmpty() || l.isEmpty()) return false
        val cj = c.joinToString(""); val lj = l.joinToString("")
        if (cj == lj) return substantive(c)
        val cs = c.toSet(); val ls = l.toSet()
        // A: only the candidate has extra words, all of them admin words
        val c2 = c.filter { it in ls || (it !in candAdmin && it !in lmAdmin) }
        if (c2.size < c.size && (c2.joinToString("") == lj || c2.toSet() == ls)) return substantive(c2)
        // B: only the landmark has extra words, all naming the candidate's stated town / province
        val l2 = l.filter { it in cs || it !in candAdmin }
        if (l2.size < l.size && (l2.joinToString("") == cj || l2.toSet() == cs)) return substantive(l2)
        return cs == ls && substantive(c)
    }

    /** Enough left to identify a place: 2+ words, or one word of 5+ letters. */
    private fun substantive(w: List<String>) = w.size >= 2 || (w.size == 1 && w[0].length >= 5)

    /** Does [cand] name the property [lmName] plus words of its own (see NAMED_INSIDE)? */
    fun namesInside(cand: String, lmName: String, admin: Set<String>): Boolean {
        val c = words(cand); val l = words(lmName)
        if (l.size < 2 || c.size <= l.size) return false
        if (l.all { it in admin }) return false          // "San Pablo" (a park) is not the premises of "X SM City San Pablo"
        val at = containsRun(c, l)
        if (at < 0) return false
        val rest = c.subList(0, at) + c.subList(at + l.size, c.size)
        return rest.any { it !in admin }
    }

    /**
     * Landmarks among [landmarks] that are the candidate (SAME / WIKIDATA) or that it names as its premises
     * (NAMED_INSIDE). [admin]: admin words allowed to differ (see [adminWords]). A brand on both sides must agree.
     */
    fun identify(name: String, brand: String?, wikidata: String?, landmarks: List<Landmark>, admin: Set<String> = emptySet()): List<Hit> {
        val out = ArrayList<Hit>()
        val bw = brand?.let { PlaceText.squash(it) }.orEmpty()
        for (lm in landmarks) {
            if (!wikidata.isNullOrEmpty() && lm.wikidata == wikidata) { out += Hit(lm, Relation.WIKIDATA, wikidata); continue }
            if (bw.isNotEmpty() && lm.brand.isNotEmpty() && PlaceText.squash(lm.brand) != bw) continue
            val lmAdm = adminWords(lm.tags["addr:city"], lm.tags["addr:province"], lm.tags["admin"])
            val adm = admin + lmAdm
            val names = listOf(lm.name) + lm.altNames
            val same = names.firstOrNull { it.isNotEmpty() && sameName(name, it, admin, lmAdm) }
            if (same != null) { out += Hit(lm, Relation.SAME, same); continue }
            if (lm.category in PROPERTY_CATS) {
                val inside = names.firstOrNull { it.isNotEmpty() && namesInside(name, it, adm) }
                if (inside != null) out += Hit(lm, Relation.NAMED_INSIDE, inside)
            }
        }
        // Premises: only the most specific named property ("Jeepney Terminal - SM City X" -> SM City X, not a
        // "Jeepney Terminal" elsewhere): the hits whose matched name has the most words.
        val prem = out.filter { it.relation == Relation.NAMED_INSIDE }
        if (prem.size > 1) {
            val most = prem.maxOf { words(it.via).size }
            out.removeAll { it.relation == Relation.NAMED_INSIDE && words(it.via).size < most }
        }
        return out
    }
}
