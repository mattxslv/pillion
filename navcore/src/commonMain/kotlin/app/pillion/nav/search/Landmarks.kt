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

    // Name matching data for [LandmarkMatch.identify], computed once per landmark (perf: identify runs over every
    // landmark within reach, thousands in Metro Manila, for each candidate). Plain nullable fields, not `lazy`:
    // tile parsing creates ~10 000 landmarks.
    private var namesW: List<List<String>>? = null
    private var adminW: Set<String>? = null
    /** [LandmarkMatch.words] of [name] then of each alt name. */
    internal val nameWords: List<List<String>> get() = namesW ?: (listOf(name) + altNames).map { if (it.isEmpty()) emptyList() else LandmarkMatch.words(it) }.also { namesW = it }
    /** [LandmarkMatch.adminWords] of the landmark's own addr:city / addr:province / admin tags. */
    internal val adminWords: Set<String> get() = adminW ?: LandmarkMatch.adminWords(tags["addr:city"], tags["addr:province"], tags["admin"]).also { adminW = it }
    private var joinedW: List<String>? = null
    /** Each of [nameWords] joined ("market mall" -> "marketmall"). */
    internal val joinedWords: List<String> get() = joinedW ?: nameWords.map { it.joinToString("") }.also { joinedW = it }
    private var squashedName: String? = null
    private var maskW = -1
    /** Bit set of the first characters of all [nameWords] ([LandmarkMatch.firstMask]); see [mayMatch]. */
    internal val firstMask: Int get() {
        if (maskW == -1) { var m = 0; for (l in nameWords) for (w in l) m = m or LandmarkMatch.charBit(w); maskW = m }
        return maskW
    }
    /** [PlaceText.squash] of [name], cached (perf: chain-name test over every landmark in reach). */
    internal val squashed: String get() = squashedName ?: PlaceText.squash(name).also { squashedName = it }

    /**
     * Can [LandmarkMatch.identify] find a SAME / NAMED_INSIDE relation between this landmark and a candidate with
     * words [cw] (joined: [cj])? False only when it surely cannot: every such relation needs a word in common, or
     * one side's joined words starting with a word of the other (see sameName / namesInside). A cheap prefilter.
     */
    internal fun mayMatch(cw: List<String>, cj: String): Boolean {
        val nw = nameWords
        val js = joinedWords
        for (k in nw.indices) {
            val l = nw[k]
            if (l.isEmpty()) continue
            val lj = js[k]
            for (lw in l) {
                if (cj.startsWith(lw)) return true
                for (w in cw) if (w == lw) return true
            }
            for (w in cw) if (lj.startsWith(w)) return true
        }
        return false
    }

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
class LandmarkTile private constructor(p: Parser) {
    /** Parse [text] at once (see [Parser] for parsing a few lines at a time). */
    constructor(text: String) : this(Parser(text).also { while (!it.step(Int.MAX_VALUE)) {} })

    val originLat: Double = p.originLat
    val originLon: Double = p.originLon
    val landmarks: List<Landmark> = p.lms
    val arrivals: List<ArrivalFeature> = p.afs
    val suspects: List<SuspectPoint> = p.sps
    /** Box holding every landmark outline and suspect point of the tile. */
    val minLat: Double; val minLon: Double; val maxLat: Double; val maxLon: Double

    init {
        var y0 = originLat; var x0 = originLon; var y1 = originLat + 0.5; var x1 = originLon + 0.5
        for (l in landmarks) { y0 = min(y0, l.minLat); x0 = min(x0, l.minLon); y1 = max(y1, l.maxLat); x1 = max(x1, l.maxLon) }
        for (s in suspects) { y0 = min(y0, s.pos.lat); x0 = min(x0, s.pos.lon); y1 = max(y1, s.pos.lat); x1 = max(x1, s.pos.lon) }
        minLat = y0; minLon = x0; maxLat = y1; maxLon = x1
    }

    /**
     * Incremental parse of a tile's text (perf: a Metro Manila tile has ~8 000 landmarks, ~0.3 s without JIT, and the
     * dash renders on the same thread): [step] parses up to maxLines lines, then precomputes the landmarks' name-match
     * words; true when done, then [tile]. The result is the same however the work is cut.
     */
    class Parser(text: String) {
        private val lines = text.fsplit('\n')
        internal val originLat: Double
        internal val originLon: Double
        internal val lms = ArrayList<Landmark>()
        internal val afs = ArrayList<ArrivalFeature>()
        internal val sps = ArrayList<SuspectPoint>()
        private val byOwner = HashMap<Int, MutableList<ArrivalFeature>>()
        private var next = 1
        private var warmed = 0
        private var linked = false

        init {
            val head = lines.firstOrNull()?.fsplit('\t') ?: emptyList()
            require(head.size >= 4 && head[0] == "#landmarks") { "not a landmark tile" }
            originLat = head[2].toDouble(); originLon = head[3].toDouble()
        }

        private fun lat(s: String) = originLat + Fast.toInt(s) / 1e5
        private fun lon(s: String) = originLon + Fast.toInt(s) / 1e5

        /** Parse up to [maxLines] more lines (or warm up as many landmarks); true when the tile is complete. */
        fun step(maxLines: Int): Boolean {
            var n = 0
            while (next < lines.size && n < maxLines) { line(lines[next]); next++; n++ }
            if (next < lines.size) return false
            if (!linked) { for ((i, list) in byOwner) lms[i].arrivals = list; linked = true }
            // Name-match words now, a slice at a time, rather than all at the first identify() over the tile.
            while (warmed < lms.size && n < maxLines) { lms[warmed].firstMask; lms[warmed].joinedWords; lms[warmed].adminWords; lms[warmed].squashed; warmed++; n++ }
            return warmed >= lms.size
        }

        fun tile(): LandmarkTile { while (!step(Int.MAX_VALUE)) {}; return LandmarkTile(this) }

        private fun line(l: String) {
            if (l.length < 3) return
            val f = l.fsplit('\t')
            when (f[0]) {
                "L" -> {
                    val b = f[10].fsplit(',')
                    var wdPos: LatLng? = null; var wdRef = ""; var wd = f[7]
                    if (f[12].isNotEmpty()) {
                        val w = f[12].fsplit(',')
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
                    for (o in f[3].fsplit(',')) {
                        val k = o.indexOf(':')
                        val li = Fast.toInt(o.substring(0, k))
                        if (li < lms.size) { owners += lms[li] to Fast.toInt(o.substring(k + 1)); ownerIdx += li }
                    }
                    val a = ArrivalFeature(f[1], f[2], LatLng(lat(f[4]), lon(f[5])), tagMap(f[6]), owners,
                        f.getOrElse(7) { "" }, originLat, originLon)
                    afs += a
                    for (li in ownerIdx) byOwner.getOrPut(li) { ArrayList() } += a
                }
                "S" -> sps += SuspectPoint(f[1], LatLng(lat(f[2]), lon(f[3])), Fast.toInt(f[4]), f.getOrElse(5) { "" })
            }
        }
    }

    // Grid of the landmarks' boxes (cells of GRID_DEG), built on first use: [near] then tests only the landmarks of
    // the cells around the point (perf: ~8 000 landmarks per Metro Manila tile, several near() calls per candidate).
    private var grid: Array<IntArray>? = null
    private var gRows = 0
    private var gCols = 0
    private fun gRow(lat: Double) = kotlin.math.floor((lat - minLat) / GRID_DEG).toInt().coerceIn(0, gRows - 1)
    private fun gCol(lon: Double) = kotlin.math.floor((lon - minLon) / GRID_DEG).toInt().coerceIn(0, gCols - 1)

    /** Builds the grid now (a [Parser] user warming the tile up). */
    internal fun warmGrid() { if (grid == null) buildGrid() }

    private fun buildGrid(): Array<IntArray> {
        gRows = kotlin.math.floor((maxLat - minLat) / GRID_DEG).toInt() + 1
        gCols = kotlin.math.floor((maxLon - minLon) / GRID_DEG).toInt() + 1
        val cells = Array(gRows * gCols) { ArrayList<Int>() }
        for (i in landmarks.indices) {
            val l = landmarks[i]
            for (r in gRow(l.minLat)..gRow(l.maxLat)) for (c in gCol(l.minLon)..gCol(l.maxLon)) cells[r * gCols + c] += i
        }
        return Array(cells.size) { cells[it].toIntArray() }.also { grid = it }
    }

    /**
     * Indices (ascending) of the landmarks whose box may come within the given degrees of (lat, lon): every landmark
     * whose box comes that close is among them (the caller still tests each one).
     */
    internal fun candidates(lat: Double, lon: Double, dLat: Double, dLon: Double): IntArray {
        val g = grid ?: buildGrid()
        val r0 = gRow(lat - dLat); val r1 = gRow(lat + dLat); val c0 = gCol(lon - dLon); val c1 = gCol(lon + dLon)
        var n = 0
        for (r in r0..r1) for (c in c0..c1) n += g[r * gCols + c].size
        val out = IntArray(n)
        var k = 0
        for (r in r0..r1) for (c in c0..c1) for (i in g[r * gCols + c]) out[k++] = i
        out.sort()
        var u = 0
        for (j in 0 until n) if (u == 0 || out[j] != out[u - 1]) out[u++] = out[j]
        return out.copyOf(u)
    }

    /** Rough metres from [p] to [minLat]..[maxLon] (0 inside). */
    fun boxDistanceM(p: LatLng): Double {
        val dy = max(0.0, max(minLat - p.lat, p.lat - maxLat)) * LandmarkGeo.M_PER_DEG
        val dx = max(0.0, max(minLon - p.lon, p.lon - maxLon)) * LandmarkGeo.M_PER_DEG * cos(Geo.toRad(p.lat))
        return hypot(dx, dy)
    }

    private companion object {
        const val GRID_DEG = 0.02
        fun split(s: String, c: Char) = if (s.isEmpty()) emptyList() else s.fsplit(c)
        fun tagMap(s: String): Map<String, String> {
            if (s.isEmpty()) return emptyMap()
            val m = LinkedHashMap<String, String>()
            for (kv in s.fsplit(';')) { val k = kv.indexOf('='); if (k > 0) m[kv.substring(0, k)] = kv.substring(k + 1) }
            return m
        }
    }
}

/** Rings: ';'-separated, each 'o' (outer) or 'i' (hole) + comma list of E5 ints, first pair from the tile
 *  origin, the rest deltas from the previous point. */
internal fun decodeRings(s: String, oy: Double, ox: Double): List<LandmarkRing> {
    if (s.isEmpty()) return emptyList()
    val out = ArrayList<LandmarkRing>()
    for (r in s.fsplit(';')) {
        if (r.length < 2) continue
        val v = r.substring(1).fsplit(',')
        val n = v.size / 2
        val la = DoubleArray(n); val lo = DoubleArray(n)
        var y = 0; var x = 0
        for (i in 0 until n) { y += Fast.toInt(v[2 * i]); x += Fast.toInt(v[2 * i + 1]); la[i] = oy + y / 1e5; lo[i] = ox + x / 1e5 }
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
    /** [landmarks], flattened only when first read (perf: a position check rarely needs all ~30 000). */
    val landmarksLazy: List<Landmark> get() = object : AbstractList<Landmark>() {
        private var all: List<Landmark>? = null
        private fun l() = all ?: landmarks.also { all = it }
        override val size: Int get() = l().size
        override fun get(index: Int): Landmark = l()[index]
    }
    val suspects: List<SuspectPoint> get() = tiles.flatMap { it.suspects }

    /** Landmarks whose property comes within [radiusM] of [p] (box prefilter, then outline distance). */
    fun near(p: LatLng, radiusM: Double): List<Landmark> {
        val out = ArrayList<Landmark>()
        // = l.boxDistanceM(p) <= radiusM, with cos(lat) once per call and the latitude gap alone ruling out most (perf).
        val c = cos(Geo.toRad(p.lat))
        // Degrees the box test can reach (a little more, against rounding): dy <= radius, dx <= radius.
        val dLat = radiusM / LandmarkGeo.M_PER_DEG * 1.000001 + 1e-7
        val dLon = if (c > 1e-6) radiusM / (LandmarkGeo.M_PER_DEG * c) * 1.000001 + 1e-7 else 360.0
        for (t in tiles) if (t.boxDistanceM(p) <= radiusM) {
            val ls = t.landmarks
            for (i in t.candidates(p.lat, p.lon, dLat, dLon)) {
                val l = ls[i]
                val dy = max(0.0, max(l.minLat - p.lat, p.lat - l.maxLat)) * LandmarkGeo.M_PER_DEG
                if (dy > radiusM) continue
                val dx = max(0.0, max(l.minLon - p.lon, p.lon - l.maxLon)) * LandmarkGeo.M_PER_DEG * c
                if (hypot(dx, dy) <= radiusM) out += l
            }
        }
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

    /**
     * One bit for the first character of [w] (a word of [words]: a-z / 0-9). Two words sharing a first character
     * share the bit; each relation [Landmark.mayMatch] allows needs a landmark word and a candidate word with the
     * same first character (a common word; one side's joined words starting with a word of the other).
     */
    internal fun charBit(w: String): Int {
        if (w.isEmpty()) return 0
        val c = w[0].code
        return 1 shl (if (c in 97..122) c - 97 else 26 + ((c and 0xFFFF) % 6))
    }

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
    fun sameName(cand: String, lmName: String, candAdmin: Set<String>, lmAdmin: Set<String> = emptySet()): Boolean =
        words(cand).let { c -> words(lmName).let { l -> sameWords(c, l, c.joinToString(""), l.joinToString(""), candAdmin, lmAdmin) } }

    /** [sameName] on [words] already split. */
    // [sameName] on words already split and joined ([cj], [lj]). Word lists are a few words long: set tests are done
    // on the lists (same truth as with sets; perf: no hash sets per landmark).
    private fun sameWords(c: List<String>, l: List<String>, cj: String, lj: String, candAdmin: Set<String>, lmAdmin: Set<String>): Boolean {
        if (c.isEmpty() || l.isEmpty()) return false
        if (cj == lj) return substantive(c)
        // A: only the candidate has extra words, all of them admin words
        val c2 = c.filter { it in l || (it !in candAdmin && it !in lmAdmin) }
        if (c2.size < c.size && (c2.joinToString("") == lj || setEq(c2, l))) return substantive(c2)
        // B: only the landmark has extra words, all naming the candidate's stated town / province
        val l2 = l.filter { it in c || it !in candAdmin }
        if (l2.size < l.size && (l2.joinToString("") == cj || setEq(l2, c))) return substantive(l2)
        return setEq(c, l) && substantive(c)
    }

    /** a.toSet() == b.toSet(), for short lists. */
    private fun setEq(a: List<String>, b: List<String>): Boolean = a.all { it in b } && b.all { it in a }

    /** Enough left to identify a place: 2+ words, or one word of 5+ letters. */
    private fun substantive(w: List<String>) = w.size >= 2 || (w.size == 1 && w[0].length >= 5)

    /** Does [cand] name the property [lmName] plus words of its own (see NAMED_INSIDE)? */
    fun namesInside(cand: String, lmName: String, admin: Set<String>): Boolean = insideWords(words(cand), words(lmName), admin)

    /** [namesInside] on [words] already split. */
    private fun insideWords(c: List<String>, l: List<String>, admin: Set<String>): Boolean {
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
        // The candidate's words once, the landmarks' cached on them (perf; same tests as sameName / namesInside).
        val cw = words(name)
        val cj = cw.joinToString("")
        var cmask = 0
        for (w in cw) cmask = cmask or charBit(w)
        for (li in landmarks.indices) {
            val lm = landmarks[li]
            if (!wikidata.isNullOrEmpty() && lm.wikidata == wikidata) { out += Hit(lm, Relation.WIKIDATA, wikidata); continue }
            if (bw.isNotEmpty() && lm.brand.isNotEmpty() && PlaceText.squash(lm.brand) != bw) continue
            // (sameName and namesInside are both false then; a shared first letter is needed for mayMatch.)
            if (cw.isEmpty() || (lm.firstMask and cmask) == 0 || !lm.mayMatch(cw, cj)) continue
            val lmAdm = lm.adminWords
            val nw = lm.nameWords
            val jw = lm.joinedWords
            var same = -1
            for (i in nw.indices) if (nw[i].isNotEmpty() && sameWords(cw, nw[i], cj, jw[i], admin, lmAdm)) { same = i; break }
            if (same >= 0) { out += Hit(lm, Relation.SAME, if (same == 0) lm.name else lm.altNames[same - 1]); continue }
            if (lm.category in PROPERTY_CATS) {
                val adm = admin + lmAdm
                var inside = -1
                for (i in nw.indices) if (nw[i].isNotEmpty() && insideWords(cw, nw[i], adm)) { inside = i; break }
                if (inside >= 0) out += Hit(lm, Relation.NAMED_INSIDE, if (inside == 0) lm.name else lm.altNames[inside - 1])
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
