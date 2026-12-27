package app.pillion.nav.search

import app.pillion.nav.geo.LatLng
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * A Philippine administrative area (region, province, city / municipality, barangay) from the offline admin pack,
 * or an informal district (OpenStreetMap suburb / quarter / neighbourhood point: Cubao, Diliman...).
 *
 * [id]: 0.. regions / provinces / cities, 100000+ barangays, 200000+ districts (stable within one pack build only;
 * use [psgc] across builds). Bounds are in degrees; a district has a zero-size box at its point.
 */
class AdminArea(
    val id: Int, val level: Int, val psgc: String, val name: String, val altNames: List<String>, val parentId: Int,
    val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double,
    /** Districts: OpenStreetMap place kind (suburb, quarter, neighbourhood, locality); else "". */
    val kind: String = "",
) {
    val isDistrict: Boolean get() = level == AdminAreas.DISTRICT
    val center: LatLng get() = LatLng((minLat + maxLat) / 2, (minLon + maxLon) / 2)
    fun inBox(lat: Double, lon: Double, padDeg: Double = 0.0) =
        lat >= minLat - padDeg && lat <= maxLat + padDeg && lon >= minLon - padDeg && lon <= maxLon + padDeg
    override fun toString() = "$name (${AdminAreas.levelName(level)}${if (psgc.isNotEmpty()) " $psgc" else ""})"
}

/** Where a point is: the admin areas holding it (null when unknown), and informal districts near it. */
class AdminLocation(
    val barangay: AdminArea?, val city: AdminArea?, val province: AdminArea?, val region: AdminArea?,
    /** false when the point was just outside every polygon (simplified borders, coast) and the nearest area within [AdminAreas.SNAP_M] was taken. */
    val exact: Boolean,
    /** OpenStreetMap districts within [AdminAreas.DISTRICT_NEAR_M], nearest first (informal: Cubao, Ortigas...). */
    val districts: List<AdminArea> = emptyList(),
) {
    override fun toString() = listOfNotNull(barangay?.name, city?.name, province?.name, region?.name).joinToString(", ") +
        (if (exact) "" else " (nearest)") + (if (districts.isEmpty()) "" else " near ${districts.joinToString { it.name }}")
}

/**
 * Offline administrative areas: point-in-polygon [locate] and name lookup [find] over the admin pack built by
 * tools/places/build_admin.py (OCHA COD-AB boundaries with PSGC codes, simplified; OpenStreetMap districts). See
 * docs/GEOCODING.md for the file format. Polygon blocks are read on demand through [Store] and cached (a few at a
 * time); only the area table (~1 750 lines) stays in memory, the barangay name list and districts are read the first
 * time they are needed.
 */
class AdminAreas(private val store: Store) : PhAddress.AdminLookup {
    /** Inflated text of block [index] of admin-areas.bin, or null when it can't be read. */
    fun interface Store { fun block(index: Int): String? }

    companion object {
        const val REGION = 1; const val PROVINCE = 2; const val CITY = 3; const val BARANGAY = 4; const val DISTRICT = 5
        const val BRGY_BASE = 100000; const val DISTRICT_BASE = 200000
        /**
         * A point outside every polygon takes the nearest area within this, flagged not exact: simplified borders, and
         * reclaimed land the COD-AB coastline leaves out (SM Seaside on Cebu's South Road Properties is 540 m outside
         * Cebu City's polygon).
         */
        const val SNAP_M = 1000.0
        const val DISTRICT_NEAR_M = 1500.0
        /** Radius a district point stands for in [contains] / [distanceM] checks. */
        const val DISTRICT_RADIUS_M = 1500.0
        private const val CACHE = 64   // city blocks (polygons parsed on demand); 64: adminMatch checks up to 40 areas
        fun levelName(l: Int) = when (l) { REGION -> "region"; PROVINCE -> "province"; CITY -> "city/municipality"; BARANGAY -> "barangay"; DISTRICT -> "district"; else -> "?" }
    }

    private class Poly(val rings: List<DoubleArray>)   // each ring: lat0, lon0, lat1, lon1, ...
    /** A barangay of a city block: its polygon is parsed on first use (perf: [find] / [area] only need the box). */
    private inner class Brgy(val area: AdminArea, private val text: String) {
        private var p: Poly? = null
        val poly: Poly get() = p ?: parsePoly(text).also { p = it }
    }
    private inner class CityBlock(private val ownText: String, val brgy: List<Brgy>) {
        private var p: Poly? = null
        val own: Poly get() = p ?: parsePoly(ownText).also { p = it }
    }

    private val areas: List<AdminArea>
    private val polyBlock: IntArray
    private val children = HashMap<Int, MutableList<Int>>()
    val count: Int get() = areas.size

    init {
        val t = store.block(0) ?: error("admin pack: no area table")
        val out = ArrayList<AdminArea>(); val pb = ArrayList<Int>()
        for (line in t.fsplit('\n')) {
            if (line.isEmpty() || line[0] == '#') continue
            val f = line.fsplit('\t')
            val bb = f[5].fsplit(',').map { Fast.toDouble(it) / 1e5 }
            out += AdminArea(out.size, Fast.toInt(f[0]), f[1], f[3], alts(f[4]), Fast.toInt(f[2]), bb[0], bb[1], bb[2], bb[3])
            pb += Fast.toInt(f[6])
        }
        areas = out; polyBlock = pb.toIntArray()
        for (a in areas) if (a.parentId >= 0) children.getOrPut(a.parentId) { ArrayList() } += a.id
    }

    private fun alts(s: String) = if (s.isEmpty()) emptyList() else s.fsplit('|')

    // ------------------------------------------------------------ blocks and caches

    private val cache = LinkedHashMap<Int, Any>()
    private fun cached(key: Int, make: () -> Any?): Any? {
        cache[key]?.let { cache.remove(key); cache[key] = it; return it }
        val v = make() ?: return null
        cache[key] = v
        while (cache.size > CACHE) cache.remove(cache.keys.first())
        return v
    }

    private fun parsePoly(s: String): Poly = Poly(s.fsplit(';').filter { it.isNotEmpty() }.map { ring -> fastRing(ring) ?: slowRing(ring) })

    /** "dlat,dlon dlat,dlon ..." (E5 deltas) by hand (perf); null on anything unexpected (then [slowRing] decides). */
    private fun fastRing(ring: String): DoubleArray? {
        val pts = ring.fsplit(' ')
        val a = DoubleArray(pts.size * 2)
        var la = 0.0; var lo = 0.0
        for (i in pts.indices) {
            val p = pts[i]
            val c = p.indexOf(',')
            if (c < 0) return null
            val y = Fast.plainInt(p.substring(0, c)); val x = Fast.plainInt(p.substring(c + 1))
            if (y.isNaN() || x.isNaN()) return null
            la += y; lo += x
            a[2 * i] = la / 1e5; a[2 * i + 1] = lo / 1e5
        }
        return a
    }

    private fun slowRing(ring: String): DoubleArray {
        val pts = ring.fsplit(' ')
        val a = DoubleArray(pts.size * 2)
        var la = 0L; var lo = 0L
        for ((i, p) in pts.withIndex()) {
            val c = p.indexOf(',')
            la += p.substring(0, c).toLong(); lo += p.substring(c + 1).toLong()
            a[2 * i] = la / 1e5; a[2 * i + 1] = lo / 1e5
        }
        return a
    }

    private fun cityBlock(cityId: Int): CityBlock? = cached(cityId) {
        val text = store.block(polyBlock[cityId]) ?: return@cached null
        val lines = text.fsplit('\n')
        val list = ArrayList<Brgy>()
        val base = brgyBase(cityId)
        for ((i, l) in lines.withIndex()) {
            if (i == 0 || l.isEmpty()) continue
            val f = l.fsplit('\t')
            val id = BRGY_BASE + base + i - 1
            // The same AdminArea object every time the block is re-read (perf: [area] finds it without the block).
            val ar = brgyAreas.getOrPut(id) {
                val bb = f[1].fsplit(',').map { Fast.toDouble(it) / 1e5 }
                val nm = brgyNames()?.getOrNull(base + i - 1)
                AdminArea(id, BARANGAY, f[0], nm?.second ?: f[0], nm?.third ?: emptyList(), cityId, bb[0], bb[1], bb[2], bb[3])
            }
            list += Brgy(ar, f[2])
        }
        CityBlock(lines[0], list)
    } as CityBlock?

    /** Barangay areas seen so far, by id (small objects; polygons stay in the block cache). */
    private val brgyAreas = HashMap<Int, AdminArea>()

    private fun areaPoly(a: AdminArea): Poly? = when {
        a.level == CITY -> cityBlock(a.id)?.own
        a.level == BARANGAY -> cityBlock(a.parentId)?.brgy?.firstOrNull { it.area.id == a.id }?.poly
        a.level == DISTRICT -> null
        else -> cached(-1 - a.id) { store.block(polyBlock[a.id])?.let { parsePoly(it.substringBefore('\n')) } } as Poly?
    }

    /** Barangay names: (cityId, name, alts) per barangay, in id order; read once. */
    private var brgyList: List<Triple<Int, String, List<String>>>? = null
    private var brgyStart: IntArray? = null
    /** Precomputed name keys per barangay / district (last pack field, tools/places/ph_names.py), when present. */
    private var brgyKeys: List<List<String>>? = null
    private var districtKeys: List<List<String>>? = null
    /** Barangay rows being read a slice at a time ([readBrgy]; null = not started). */
    private var brgyRows: List<String>? = null
    private val brgyConv = ArrayList<Triple<Int, String, List<String>>>()
    private val brgyKeyConv = ArrayList<List<String>>()
    private var brgyAllKeys = true
    private fun brgyNames(): List<Triple<Int, String, List<String>>>? {
        brgyList?.let { return it }
        readBrgy(Int.MAX_VALUE)
        return brgyList
    }

    /**
     * Reads up to [max] more barangay rows (perf: 42 000 rows; [warmStep] reads them a slice at a time); after the
     * last one the list, keys and start table are set exactly as one full read would set them. Unreadable block:
     * nothing is kept (tried again next time).
     */
    private fun readBrgy(max: Int) {
        if (brgyList != null) return
        val rows = brgyRows ?: (store.block(1) ?: return).fsplit('\n').filter { it.isNotEmpty() }.also { brgyRows = it }
        var n = 0
        while (brgyConv.size < rows.size && n++ < max) {
            val f = rows[brgyConv.size].fsplit('\t')
            brgyKeyConv += if (f.size > 4) alts(f[4]) else { brgyAllKeys = false; emptyList() }
            brgyConv += Triple(Fast.toInt(f[0]), f[2], alts(f.getOrElse(3) { "" }))
        }
        if (brgyConv.size < rows.size) return
        val l = ArrayList(brgyConv)
        if (brgyAllKeys) brgyKeys = ArrayList(brgyKeyConv)
        val start = IntArray(areas.size) { -1 }
        for ((i, b) in l.withIndex()) if (start[b.first] < 0) start[b.first] = i
        brgyRows = null; brgyConv.clear(); brgyKeyConv.clear()
        brgyList = l; brgyStart = start
    }

    private fun brgyBase(cityId: Int): Int { brgyNames(); return brgyStart?.getOrNull(cityId)?.coerceAtLeast(0) ?: 0 }

    private var districtList: List<AdminArea>? = null
    private var districtRows: List<String>? = null
    private var districtDone = 0
    private val districtConv = ArrayList<AdminArea>()
    private val districtKeyConv = ArrayList<List<String>>()
    private fun districts(): List<AdminArea> {
        districtList?.let { return it }
        readDistricts(Int.MAX_VALUE)
        return districtList ?: emptyList()
    }

    /** Reads up to [max] more district lines ([warmStep] reads them a slice at a time); the same list as one read. */
    private fun readDistricts(max: Int) {
        if (districtList != null) return
        val rows = districtRows ?: (store.block(2) ?: run { districtList = emptyList(); return }).fsplit('\n').also { districtRows = it }
        var n = 0
        while (districtDone < rows.size && n++ < max) {
            val l = rows[districtDone++]
            if (l.isEmpty()) continue
            val f = l.fsplit('\t')
            val la = Fast.toDouble(f[3]) / 1e5; val lo = Fast.toDouble(f[4]) / 1e5
            districtConv += AdminArea(DISTRICT_BASE + districtConv.size, DISTRICT, "", f[1], alts(f[2]), Fast.toInt(f[5]), la, lo, la, lo, f[0])
            if (f.size > 6) districtKeyConv += alts(f[6])
        }
        if (districtDone < rows.size) return
        if (districtKeyConv.size == districtConv.size) districtKeys = ArrayList(districtKeyConv)
        districtList = ArrayList(districtConv)
        districtRows = null; districtConv.clear(); districtKeyConv.clear()
    }

    // ------------------------------------------------------------ geometry

    private fun inside(p: Poly, lat: Double, lon: Double): Boolean {
        var c = false
        for (r in p.rings) {
            val n = r.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val yi = r[2 * i]; val xi = r[2 * i + 1]; val yj = r[2 * j]; val xj = r[2 * j + 1]
                if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) c = !c
                j = i
            }
        }
        return c
    }

    /** Distance in metres from (lat, lon) to the polygon's edge (local flat approximation). */
    private fun edgeM(p: Poly, lat: Double, lon: Double): Double {
        val kx = 111320.0 * cos(lat * kotlin.math.PI / 180); val ky = 110574.0
        var best = Double.MAX_VALUE
        for (r in p.rings) {
            val n = r.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ax = (r[2 * i + 1] - lon) * kx; val ay = (r[2 * i] - lat) * ky
                val bx = (r[2 * j + 1] - lon) * kx; val by = (r[2 * j] - lat) * ky
                val dx = bx - ax; val dy = by - ay
                val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
                val ex = ax + t * dx; val ey = ay + t * dy
                val d = ex * ex + ey * ey
                if (d < best) best = d
            }
        }
        return sqrt(best)
    }

    private fun flatM(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val kx = 111320.0 * cos(aLat * kotlin.math.PI / 180)
        val dx = (bLon - aLon) * kx; val dy = (bLat - aLat) * 110574.0
        return sqrt(dx * dx + dy * dy)
    }

    // ------------------------------------------------------------ public API

    fun area(id: Int): AdminArea? = when {
        id < 0 -> null
        id < BRGY_BASE -> areas.getOrNull(id)
        id < DISTRICT_BASE -> brgyAreas[id] ?: brgyNames()?.getOrNull(id - BRGY_BASE)?.let { b -> cityBlock(b.first)?.brgy?.firstOrNull { it.area.id == id }?.area }
        else -> districts().getOrNull(id - DISTRICT_BASE)
    }

    /** [a] and its parents up to the region (barangay -> city -> province -> region; a district starts at its city). */
    fun chain(a: AdminArea): List<AdminArea> {
        val out = arrayListOf(a)
        var p = a.parentId
        while (p >= 0) { val x = areas.getOrNull(p) ?: break; out += x; p = x.parentId }
        return out
    }

    /** All areas whose parent is [a] (regions -> provinces -> cities). Barangays of a city: [barangays]. */
    fun childrenOf(a: AdminArea): List<AdminArea> = children[a.id]?.map { areas[it] } ?: emptyList()
    fun barangays(city: AdminArea): List<AdminArea> = if (city.level != CITY) emptyList() else cityBlock(city.id)?.brgy?.map { it.area } ?: emptyList()

    /** The region / province / city / barangay holding (lat, lon), plus informal districts near it. */
    fun locate(lat: Double, lon: Double): AdminLocation {
        // Memoised by point (perf: the resolver asks for the same candidates' points several times).
        val key = "$lat,$lon"
        locateMemo[key]?.let { return it }
        val r = locateUncached(lat, lon)
        locateMemo[key] = r
        while (locateMemo.size > 256) locateMemo.remove(locateMemo.keys.first())
        return r
    }

    private val locateMemo = LinkedHashMap<String, AdminLocation>()

    private fun locateUncached(lat: Double, lon: Double): AdminLocation {
        var city: AdminArea? = null
        var exact = true
        val cand = areas.filter { it.level == CITY && it.inBox(lat, lon) }.sortedBy { (it.maxLat - it.minLat) * (it.maxLon - it.minLon) }
        for (c in cand) { val p = cityBlock(c.id)?.own ?: continue; if (inside(p, lat, lon)) { city = c; break } }
        if (city == null) {
            exact = false
            var best = SNAP_M
            for (c in areas) if (c.level == CITY && c.inBox(lat, lon, 0.01)) {
                val d = cityBlock(c.id)?.own?.let { edgeM(it, lat, lon) } ?: continue
                if (d < best) { best = d; city = c }
            }
        }
        var brgy: AdminArea? = null
        if (city != null) {
            val bs = cityBlock(city.id)?.brgy ?: emptyList()
            brgy = bs.firstOrNull { it.area.inBox(lat, lon) && inside(it.poly, lat, lon) }?.area
            if (brgy == null) {
                var best = SNAP_M
                for (b in bs) if (b.area.inBox(lat, lon, 0.01)) { val d = edgeM(b.poly, lat, lon); if (d < best) { best = d; brgy = b.area } }
                if (brgy != null) exact = false
            }
        }
        val prov = city?.let { areas.getOrNull(it.parentId) }?.takeIf { it.level == PROVINCE }
        val region = (prov ?: city)?.let { areas.getOrNull(it.parentId) }?.takeIf { it.level == REGION }
        // (A plain loop over the districts, then the same stable sort, perf.)
        val ds = districts()
        val within = ArrayList<Pair<AdminArea, Double>>()
        for (i in ds.indices) {
            val d = ds[i]
            if (abs(d.minLat - lat) < 0.02 && abs(d.minLon - lon) < 0.02) { val m = flatM(lat, lon, d.minLat, d.minLon); if (m <= DISTRICT_NEAR_M) within += d to m }
        }
        val near = within.sortedBy { it.second }.map { it.first }.take(5)
        return AdminLocation(brgy, city, prov, region, exact && city != null, near)
    }

    /** Is (lat, lon) inside [a] (its polygon; a district: within [DISTRICT_RADIUS_M] of its point), with [padM] of slack? */
    fun contains(a: AdminArea, lat: Double, lon: Double, padM: Double = 0.0): Boolean = distanceM(a, lat, lon) <= padM

    /** 0 inside [a], else metres to its border (a district: metres beyond [DISTRICT_RADIUS_M] from its point). */
    fun distanceM(a: AdminArea, lat: Double, lon: Double): Double {
        if (a.isDistrict) return maxOf(0.0, flatM(lat, lon, a.minLat, a.minLon) - DISTRICT_RADIUS_M)
        val p = areaPoly(a) ?: return Double.MAX_VALUE
        if (a.inBox(lat, lon) && inside(p, lat, lon)) return 0.0
        return edgeM(p, lat, lon)
    }

    /** The (simplified) polygon of [a] as rings of points; empty for a district. */
    fun polygon(a: AdminArea): List<List<LatLng>> = areaPoly(a)?.rings?.map { r -> List(r.size / 2) { LatLng(r[2 * it], r[2 * it + 1]) } } ?: emptyList()

    // ------------------------------------------------------------ names

    /** Name key -> ids, built on first use per group (0 regions / provinces / cities, 1 barangays, 2 districts), so a
     *  town lookup never pays for the 42 000 barangay names. */
    private val keyIndex = arrayOfNulls<HashMap<String, MutableList<Int>>>(3)
    /** Key index being built a slice at a time ([buildKeys]) per group, and the items done. */
    private val keyPart = arrayOfNulls<HashMap<String, MutableList<Int>>>(3)
    private val keyDone = IntArray(3)
    private fun keys(group: Int): HashMap<String, MutableList<Int>> {
        buildKeys(group, Int.MAX_VALUE)
        return keyIndex[group]!!
    }

    /**
     * Adds up to [max] more items to group [group]'s key index, in the order a single pass adds them (so the index
     * is the same however it is cut); true once keyIndex[group] is set.
     */
    private fun buildKeys(group: Int, max: Int): Boolean {
        if (keyIndex[group] != null) return true
        val m = keyPart[group] ?: HashMap<String, MutableList<Int>>().also { keyPart[group] = it }
        fun add(k: String, id: Int) { if (k.isNotEmpty()) { val l = m.getOrPut(k) { ArrayList(2) }; if (id !in l) l += id } }
        fun addAll(id: Int, name: String, alts: List<String>) {
            val n = PhAddress.normalize(name)
            add(PhAddress.adminKey(name), id); add(n, id)
            for (x in alts) add(PhAddress.adminKey(x), id)
        }
        var n = 0
        val done: Boolean
        when (group) {
            0 -> {
                while (keyDone[0] < areas.size && n++ < max) { val a = areas[keyDone[0]++]; addAll(a.id, a.name, a.altNames) }
                done = keyDone[0] >= areas.size
            }
            1 -> {
                val bn = brgyNames(); val ks = brgyKeys
                if (bn != null && ks != null) {
                    while (keyDone[1] < ks.size && n++ < max) { val i = keyDone[1]++; for (x in ks[i]) add(x, BRGY_BASE + i) }
                    done = keyDone[1] >= ks.size
                } else if (bn != null) {
                    while (keyDone[1] < bn.size && n++ < max) { val i = keyDone[1]++; val b = bn[i]; addAll(BRGY_BASE + i, b.second, b.third) }
                    done = keyDone[1] >= bn.size
                } else done = true
            }
            else -> {
                val ds = districts(); val ks = districtKeys
                if (ks != null) {
                    while (keyDone[2] < ks.size && n++ < max) { val i = keyDone[2]++; for (x in ks[i]) add(x, DISTRICT_BASE + i) }
                    done = keyDone[2] >= ks.size
                } else {
                    while (keyDone[2] < ds.size && n++ < max) { val d = ds[keyDone[2]++]; addAll(d.id, d.name, d.altNames) }
                    done = keyDone[2] >= ds.size
                }
            }
        }
        if (done) { keyIndex[group] = m; keyPart[group] = null }
        return done
    }

    private fun levelOf(id: Int) = when { id >= DISTRICT_BASE -> DISTRICT; id >= BRGY_BASE -> BARANGAY; else -> areas[id].level }
    private fun cityOf(id: Int): Int = when { id >= DISTRICT_BASE -> districts()[id - DISTRICT_BASE].parentId; id >= BRGY_BASE -> brgyNames()!![id - BRGY_BASE].first; else -> id }
    /** Folded keys of [id] and all its parents (for context matching), without loading polygons. */
    private val areaKeyMemo = HashMap<Int, Set<String>>()
    /** Keys of area [id] and all its parents (memoised: ~1 750 areas). */
    private fun areaChainKeys(id: Int): Set<String> = areaKeyMemo.getOrPut(id) {
        val out = HashSet<String>()
        var p = id
        while (p >= 0) {
            val a = areas.getOrNull(p) ?: break
            out += PhAddress.adminKey(a.name); out += PhAddress.normalize(a.name); a.altNames.forEach { out += PhAddress.adminKey(it) }
            p = a.parentId
        }
        out
    }
    /** Keys of [id] itself (barangay / district: precomputed when the pack has them) and of all its parents. */
    private fun chainKeys(id: Int): Set<String> {
        val own: List<String> = when {
            id >= DISTRICT_BASE -> districtKeys?.getOrNull(id - DISTRICT_BASE) ?: listOf(PhAddress.adminKey(districts()[id - DISTRICT_BASE].name))
            id >= BRGY_BASE -> brgyKeys?.getOrNull(id - BRGY_BASE) ?: listOf(PhAddress.adminKey(brgyNames()!![id - BRGY_BASE].second))
            else -> emptyList()
        }
        val c = cityOf(id)
        return if (own.isEmpty()) areaChainKeys(c) else areaChainKeys(c) + own
    }

    /**
     * Admin areas / districts named [name] (any spelling: "QC", "City of Dasmariñas", "Brgy. Holy Spirit", "Dasma").
     * [context]: other names from the same address / share ("Cavite", "Quezon City", "Metro Manila"); when some
     * candidates lie inside context areas, ONLY those inside the most of them are returned ("San Jose" + "Batangas" ->
     * San Jose, Batangas).
     * Order: context matches, then level (city, province, region, barangay, district), then exact primary name,
     * then pack order. [levels] restricts the levels. Never picks by distance (the caller may order by it).
     */
    fun find(name: String, context: List<String> = emptyList(), levels: Set<Int>? = null, limit: Int = 20): List<AdminArea> {
        // Memoised (perf: the resolver asks the same names for every candidate; the answer depends on the pack only).
        val key = name + "\u0001" + context.joinToString("\u0002") + "\u0001" + (levels?.sorted()?.joinToString(",") ?: "*") + "\u0001" + limit
        findMemo[key]?.let { findMemo.remove(key); findMemo[key] = it; return ArrayList(it) }
        val r = findUncached(name, context, levels, limit)
        findMemo[key] = r
        while (findMemo.size > 512) findMemo.remove(findMemo.keys.first())
        return ArrayList(r)
    }

    private val findMemo = LinkedHashMap<String, List<AdminArea>>()

    private fun findUncached(name: String, context: List<String>, levels: Set<Int>?, limit: Int): List<AdminArea> {
        val k = PhAddress.adminKey(name)
        if (k.isEmpty()) return emptyList()
        val ids = LinkedHashSet<Int>()
        val norm = PhAddress.normalize(name)
        for (g in 0..2) {
            if (levels != null && when (g) { 0 -> levels.none { it <= CITY }; 1 -> BARANGAY !in levels; else -> DISTRICT !in levels }) continue
            val idx = keys(g)
            idx[k]?.let { ids += it }
            idx[norm]?.let { ids += it }
        }
        var list = ids.filter { levels == null || levelOf(it) in levels }
        if (list.isEmpty()) return emptyList()
        val ctx = context.map { PhAddress.adminKey(it) }.filter { it.isNotEmpty() && it != k }.toSet()
        if (ctx.isNotEmpty()) {
            // Keep the candidates inside the MOST context areas ("San Jose" + "Cavite, Region IV-A": the Cavite one,
            // though the Batangas one is in Region IV-A too).
            val hits = list.associateWith { id -> chainKeys(id).let { ck -> ctx.count { it in ck } } }
            val best = hits.values.maxOrNull() ?: 0
            if (best > 0) list = list.filter { hits[it] == best }
        }
        val order = mapOf(CITY to 0, PROVINCE to 1, REGION to 2, BARANGAY to 3, DISTRICT to 4)
        fun primary(id: Int): Boolean = when {
            id >= DISTRICT_BASE -> (districtKeys?.getOrNull(id - DISTRICT_BASE)?.firstOrNull() ?: PhAddress.adminKey(districts()[id - DISTRICT_BASE].name)) == k
            id >= BRGY_BASE -> (brgyKeys?.getOrNull(id - BRGY_BASE)?.firstOrNull() ?: PhAddress.adminKey(brgyNames()!![id - BRGY_BASE].second)) == k
            else -> PhAddress.adminKey(areas[id].name) == k
        }
        return list.sortedWith(compareBy<Int>({ order[levelOf(it)] ?: 9 }, { if (primary(it)) 0 else 1 }, { it }))
            .take(limit).mapNotNull { area(it) }
    }

    private var warmStage = 0
    /** Builds the tables [find] and [locate] read (barangay names, name keys, districts) a piece per call, so the
     *  first search needn't build them all in one go (perf); true when all are built. Results are unaffected. */
    fun warmStep(): Boolean {
        when (warmStage) {
            0 -> { readBrgy(3000); if (brgyList == null && brgyRows != null) return false }
            1 -> if (!buildKeys(0, 150)) return false
            2 -> if (!buildKeys(1, 4000)) return false
            3 -> { readDistricts(3000); if (districtList == null && districtRows != null) return false }
            4 -> if (!buildKeys(2, 3000)) return false
            else -> return true
        }
        warmStage++
        return warmStage > 4
    }

    /** [PhAddress.AdminLookup]: the most likely admin level of [name] (1-4), or null (districts are not admin units). */
    override fun level(name: String, context: List<String>): Int? =
        find(name, context, setOf(REGION, PROVINCE, CITY, BARANGAY), 1).firstOrNull()?.level
}
