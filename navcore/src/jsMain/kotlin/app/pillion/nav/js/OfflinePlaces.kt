@file:OptIn(ExperimentalJsExport::class)

package app.pillion.nav.js

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.AddressText
import app.pillion.nav.search.AdminArea
import app.pillion.nav.search.AdminAreas
import app.pillion.nav.search.AdminLocation
import app.pillion.nav.search.NameIndex
import app.pillion.nav.search.PhAddress
import app.pillion.nav.search.PhPlaces
import app.pillion.nav.search.Place
import app.pillion.nav.search.PlaceIndex
import app.pillion.nav.search.PlaceText
import kotlin.js.Date

/**
 * Offline places pack (Overture Maps Places, built by tools/places/build_places.py + name_index.py, stored on the
 * `mapdata` branch next to the offline map): shops and places for instant, signal-free destination search, plus the
 * offline admin-area pack (build_admin.py). File formats: docs/GEOCODING.md.
 *
 * Format 3 (current): the 0.5° tiles cut into deflated blocks + `places-index.bin`, a nationwide name-word index, so
 * a place is found ANYWHERE by name whatever the rider's position ([NameIndex]); the tiles around the rider are still
 * loaded whole for street / category matches nearby (at most [MAX_TILES], released after 10 idle minutes).
 * Optional `admin-areas.bin` ([AdminAreas]): point-in-polygon region / province / city / barangay and admin names.
 * Format 2 (tiles only, search near the rider only) and format 1 (one file) are still read.
 *
 * Needs an app build with NavHost.readChunk/download (older builds search online only).
 */
object OfflinePlaces {
    init { JsFast.install() }   // perf: engine-native split / number parsing for the pack readers
    private const val MANIFEST = "places-manifest.json"
    private const val MAX_TILES = 4
    /** Tiles whose box comes within this of the search point are loaded (~28 km). */
    private const val REACH_DEG = 0.25
    private fun local(remote: String) = "map-$remote"

    private class Tile(val key: String, val file: String, val size: Double, val minLon: Double, val minLat: Double,
                       val maxLon: Double, val maxLat: Double, val first: Int = 0, val count: Int = 0,
                       /** Format 3: compressed length of each block (block 0 = tables). Null = one DEFLATE stream. */
                       val blocks: IntArray? = null) {
        var index: PlaceIndex? = null
        var lastUse = 0.0
        val offsets: DoubleArray? = blocks?.let { b -> DoubleArray(b.size + 1).also { o -> for (i in b.indices) o[i + 1] = o[i] + b[i] } }
    }

    /** A blocked file (index / admin pack): name, size and block offsets. */
    private class Blocked(val file: String, val size: Double, lens: IntArray) {
        val offsets = DoubleArray(lens.size + 1).also { o -> for (i in lens.indices) o[i + 1] = o[i] + lens[i] }
        fun read(i: Int): String? = if (i < 0 || i + 1 >= offsets.size) null else NavHost.readChunk(local(file), offsets[i], offsets[i + 1] - offsets[i], true)
        fun present() = NavHost.fileSize(local(file)) == size
    }

    private var tiles: List<Tile> = emptyList()
    private var tilesFrom = ""      // manifest "built" the tile list was read from
    private var downloading = false
    private var meta = ""
    var status = ""; private set
    /** Bytes downloaded / to download in the running download (Settings progress bar); total 0 = none running. */
    var progressHave = 0.0; private set
    var progressTotal = 0.0; private set
    var attribution = ""; private set

    private fun readText(file: String): String? {
        val size = NavHost.fileSize(file)
        if (size <= 0) return null
        return NavHost.readChunk(file, 0.0, size, false)
    }

    private var manifestCache: dynamic = null
    private var manifestSize = -2.0
    /** The parsed manifest; re-read only when its file size changes (format 3 manifests are ~100 kB of JSON, and this
     *  runs on every search / locate). */
    private fun manifest(): dynamic {
        val size = NavHost.fileSize(local(MANIFEST))
        if (size == manifestSize) return manifestCache
        manifestCache = try { JSON.parse<dynamic>(readText(local(MANIFEST))!!) } catch (e: Throwable) { null }
        manifestSize = size
        return manifestCache
    }

    private fun lens36(s: String?): IntArray? = s?.split(',')?.map { it.toInt(36) }?.toIntArray()

    /** Tile list from the manifest (format 2 / 3), or the single file as one tile (format 1). */
    private fun tileList(m: dynamic): List<Tile> {
        val built = (m.built as String?) ?: ""
        if (tiles.isNotEmpty() && tilesFrom == built) return tiles
        val out = ArrayList<Tile>()
        // Format 3 lists its tiles under "tiles3", so an older navcore.js (which would inflate only the first block of
        // each blocked tile) sees "no pack on the server" and keeps its format-2 files instead.
        val tl = m.tiles3 ?: m.tiles
        if (tl != null) {
            val arr = tl
            for (i in 0 until (arr.length as Int)) {
                val t = arr[i]; val b = t.bbox
                out += Tile(t.key as String, t.file as String, (t.size as Number).toDouble(), (b[0] as Number).toDouble(),
                    (b[1] as Number).toDouble(), (b[2] as Number).toDouble(), (b[3] as Number).toDouble(),
                    ((t.first as Number?) ?: 0).toInt(), ((t.count as Number?) ?: 0).toInt(), lens36(t.blocks as String?))
            }
        } else if (m.file != null) {
            val b = m.bbox
            out += Tile("all", m.file as String, (m.size as Number).toDouble(), (b[0] as Number).toDouble(),
                (b[1] as Number).toDouble(), (b[2] as Number).toDouble(), (b[3] as Number).toDouble())
        }
        tiles = out; tilesFrom = built
        names = null; namesFrom = ""
        admin = null; adminFrom = ""
        return out
    }

    private fun present(t: Tile) = NavHost.fileSize(local(t.file)) == t.size

    private fun indexFile(m: dynamic): Blocked? {
        val ix = m.index ?: return null
        val dir = (ix.dir as Number).toInt()
        // Chunk lengths are in the directory itself; for the download / presence check only name + size matter.
        return Blocked(ix.file as String, (ix.size as Number).toDouble(), intArrayOf(dir))
    }

    private fun adminFile(m: dynamic): Blocked? {
        val a = m.admin ?: return null
        return Blocked(a.file as String, (a.size as Number).toDouble(), lens36(a.blocks as String?) ?: return null)
    }

    /** Every file the manifest lists (tiles, index, admin pack): (name, size). */
    private fun allFiles(m: dynamic): List<Pair<String, Double>> =
        tileList(m).map { it.file to it.size } + listOfNotNull(indexFile(m), adminFile(m)).map { it.file to it.size }

    /** On the phone and complete? (Doesn't load anything.) */
    fun available(): Boolean {
        if (!OfflineMap.supported()) return false
        val m = manifest() ?: return false
        val fs = allFiles(m)
        return tileList(m).isNotEmpty() && fs.all { NavHost.fileSize(local(it.first)) == it.second }
    }

    /** How many files are on the phone, of how many. */
    private fun presentCount(): Pair<Int, Int> {
        val m = manifest() ?: return 0 to 0
        val fs = allFiles(m)
        return fs.count { NavHost.fileSize(local(it.first)) == it.second } to fs.size
    }

    fun refreshStatus() {
        val m = if (OfflineMap.supported()) manifest() else null
        status = when {
            downloading -> status
            m == null -> "Places: not downloaded (tap Download / update map)"
            !available() -> { val (have, all) = presentCount(); "Places: download incomplete ($have of $all parts; tap Download / update map)" }
            else -> {
                attribution = (m.attribution as String?) ?: "Places © Overture Maps Foundation"
                if (m.admin != null) attribution += " · " + ((m.admin.attribution as String?) ?: "Boundaries: NAMRIA, PSA via OCHA COD-AB")
                meta = "${(m.count as Number).toInt()} places, Overture ${m.release}"
                val scope = if (m.index != null) "nationwide search" else "search near you only (update the map for nationwide search)"
                "Places: $meta, $scope, works with no signal"
            }
        }
    }

    /** Covers [p] (some tile's box holds it)? */
    fun covers(p: LatLng): Boolean {
        val m = manifest() ?: return false
        return tileList(m).any { p.lon >= it.minLon && p.lon < it.maxLon && p.lat >= it.minLat && p.lat < it.maxLat && present(it) }
    }

    private fun readTile(t: Tile): String? {
        val file = local(t.file)
        val o = t.offsets ?: return NavHost.readChunk(file, 0.0, NavHost.fileSize(file), true)
        val sb = StringBuilder()
        for (i in 0 until o.size - 1) sb.append(NavHost.readChunk(file, o[i], o[i + 1] - o[i], true) ?: return null)
        return sb.toString()
    }

    private fun load(t: Tile): Boolean {
        if (t.index != null) return true
        if (!present(t)) return false
        return try {
            val t0 = Date.now()
            val text = readTile(t) ?: return false
            install(t, text, t0)
            true
        } catch (e: Throwable) {
            NavHost.log("nav: places tile ${t.key}: ${e.message}"); status = "Places: damaged, download again"; false
        }
    }

    /** Index [text] as tile [t], making room first (the least recently used tiles are dropped). */
    private fun install(t: Tile, text: String, t0: Double, folded: String? = null, newlines: Int = -1) {
        val loaded = tiles.filter { it.index != null }.sortedBy { it.lastUse }
        for (old in loaded.take(maxOf(0, loaded.size - (MAX_TILES - 1)))) { old.index = null; NavHost.log("nav: places tile ${old.key} unloaded") }
        t.index = PlaceIndex(text, t.minLat, t.minLon, "Overture Maps", folded, newlines)
        NavHost.log("nav: places tile ${t.key} loaded: ${t.index!!.count} in ${(Date.now() - t0).toInt()} ms")
    }

    /** The tiles [tilesFor] searches around [near] (null: [tilesFor] takes whatever is loaded). */
    private fun wanted(ts: List<Tile>, near: LatLng?): List<Tile>? {
        if (ts.size == 1) return ts
        val p = near ?: return null
        return ts.filter { p.lon >= it.minLon - REACH_DEG && p.lon < it.maxLon + REACH_DEG && p.lat >= it.minLat - REACH_DEG && p.lat < it.maxLat + REACH_DEG }
            // The tile holding the point first, then by distance to its centre; at most MAX_TILES.
            .sortedBy { val cx = (it.minLon + it.maxLon) / 2; val cy = (it.minLat + it.maxLat) / 2; (p.lon - cx) * (p.lon - cx) + (p.lat - cy) * (p.lat - cy) }
            .take(MAX_TILES)
    }

    /** Tiles to search for a point: those whose box comes within [REACH_DEG] of it (loaded now). */
    private fun tilesFor(near: LatLng?): List<Tile> {
        val m = manifest() ?: return emptyList()
        val ts = tileList(m)
        if (ts.size == 1) return if (load(ts[0])) ts else emptyList()
        val want = wanted(ts, near) ?: return ts.filter { it.index != null }     // no position: whatever is loaded
        val now = Date.now()
        for (t in want) t.lastUse = now
        return want.filter { load(it) }
    }

    /**
     * [Work] job reading, a block at a time, the tiles a later [tilesFor] call for [near] loads (perf: a Metro Manila
     * tile is ~100 000 places in ~40 blocks). Only warms the cache: [tilesFor] gives the same tiles with or without it.
     */
    /** [prepareTiles] for callers outside (e.g. before [atAddress]). */
    fun prepareFor(near: LatLng?): Work.Job = if (OfflineMap.supported()) prepareTiles(near) else Work.Job { true }

    private fun prepareTiles(near: LatLng?): Work.Job {
        val m = manifest() ?: return Work.Job { true }
        val want = wanted(tileList(m), near) ?: return Work.Job { true }
        var i = 0; var b = 0
        var sb: StringBuilder? = null
        // The folded copy and the line count are built block by block too. lowerFold works char by char (JS
        // lowercase is context-free except a final sigma, decided by the next char): folding whole lines gives the
        // same text as folding the whole tile. A block not ending a line: the whole text is folded at the end.
        var fb = StringBuilder(); var nl = 0; var foldOk = true
        var t0 = 0.0
        return Work.Job {
            while (i < want.size && (want[i].index != null || !present(want[i]) || want[i].offsets == null)) { want[i].lastUse = Date.now(); i++ }
            if (i >= want.size) return@Job true
            val t = want[i]; val o = t.offsets!!
            try {
                if (sb == null) { sb = StringBuilder(); fb = StringBuilder(); nl = 0; foldOk = true; b = 0; t0 = Date.now() }
                if (b < o.size - 1) {
                    val chunk = NavHost.readChunk(local(t.file), o[b], o[b + 1] - o[b], true)
                    if (chunk == null) { sb = null; i++; return@Job i >= want.size }   // (tilesFor will try, and fail, again)
                    sb!!.append(chunk); b++
                    if (foldOk) {
                        if (b < o.size - 1 && !chunk.endsWith("\n")) foldOk = false
                        else { fb.append(PlaceText.lowerFold(chunk)); var k = chunk.indexOf("\n"); while (k >= 0) { nl++; k = chunk.indexOf("\n", k + 1) } }
                    }
                } else {
                    t.lastUse = Date.now()
                    install(t, sb.toString(), t0, if (foldOk) fb.toString() else null, if (foldOk) nl else -1)
                    sb = null; fb = StringBuilder(); i++
                }
            } catch (e: Throwable) { sb = null; i++ }   // (tilesFor will try, and log, again)
            i >= want.size
        }
    }

    /**
     * [search] as a [Work] job, a slice at a time: tiles read block by block, each tile searched a few thousand lines
     * per step, then the nationwide index. [result] = exactly what [search] returns.
     */
    class SearchJob(private val query: String, private val near: LatLng?, private val limit: Int, private val exact: Boolean) : Work.Job {
        var result: List<Place> = emptyList(); private set
        private val prep: Work.Job? = if (query.isBlank() || !OfflineMap.supported()) null else prepareTiles(near)
        private var phase = if (prep == null) 9 else 0
        private var n: NameIndex? = null
        private var ts: List<Tile> = emptyList()
        private var ti = 0
        private var cur: PlaceIndex.Search? = null
        private val all = ArrayList<Place>()
        private var failed = false
        private var area: AdminArea? = null
        private var areaFailed: Throwable? = null

        override fun step(): Boolean {
            when (phase) {
                0 -> if (prep!!.step()) phase = 1
                1 -> {
                    n = nameIndex()
                    ts = if (near == null && n != null) emptyList() else tilesFor(near)
                    phase = 2
                }
                2 -> {
                    if (ti >= ts.size || failed) { phase = 3; return false }
                    try {
                        val s = cur ?: ts[ti].index!!.Search(query, near, limit, 40000, exact).also { cur = it }
                        if (s.step(700)) { all += s.result; cur = null; ti++ }
                    } catch (e: Throwable) { NavHost.log("nav: places search: ${e.message}"); failed = true; cur = null }
                }
                3 -> {
                    // (searchNationwide in two steps: the named town, then the index search.)
                    if (n != null) try { area = namedArea(query) } catch (e: Throwable) { areaFailed = e }
                    phase = 4
                }
                4 -> {
                    if (n != null) try { areaFailed?.let { throw it }; all += searchNationwide(query, near, limit, exact, area) }
                    catch (e: Throwable) { NavHost.log("nav: places name search: ${e.message}") }
                    result = when {
                        all.isEmpty() -> emptyList()
                        ts.size == 1 && n == null -> ArrayList(all)
                        else -> PlaceText.dedupe(all.sortedWith(compareByDescending<Place> { it.nameMatch }.thenByDescending { it.score })).take(limit)
                    }
                    phase = 9
                }
            }
            return phase == 9
        }
    }

    // ------------------------------------------------------------ nationwide name index (format 3)

    private var names: NameIndex? = null
    private var namesFrom = ""
    /** Last use of the name index / admin pack: their caches (~20 MB each when full) are dropped after 10 idle minutes. */
    private var geoLastUse = 0.0

    /** The nationwide name index, or null (format 1 / 2 pack, not on the phone, damaged). */
    fun nameIndex(): NameIndex? {
        if (!OfflineMap.supported()) return null
        val m = manifest() ?: return null
        val ts = tileList(m)
        val built = (m.built as String?) ?: ""
        geoLastUse = Date.now()
        names?.let { if (namesFrom == built) return it }
        val ix = indexFile(m) ?: return null
        if (!ix.present() || ts.any { it.blocks == null || !present(it) }) return null
        return try {
            val t0 = Date.now()
            val file = local(ix.file)
            val dirLen = ix.offsets[1]
            val dirText = NavHost.readChunk(file, 0.0, dirLen, true) ?: return null
            val lens = dirText.split('\n').filter { it.isNotEmpty() }.map { it.substringAfter('\t').toInt(36) }
            val off = DoubleArray(lens.size + 1).also { o -> o[0] = dirLen; for (i in lens.indices) o[i + 1] = o[i] + lens[i] }
            val store = object : NameIndex.Store {
                override fun directory() = dirText
                override fun chunk(i: Int) = if (i < 0 || i >= lens.size) null else NavHost.readChunk(file, off[i], off[i + 1] - off[i], true)
                override fun tileBlock(tile: Int, block: Int): String? {
                    val t = ts[tile]; val o = t.offsets ?: return null
                    if (block < 0 || block + 1 >= o.size) return null
                    return NavHost.readChunk(local(t.file), o[block], o[block + 1] - o[block], true)
                }
            }
            val n = NameIndex(store, ts.map { NameIndex.Tile(it.minLat, it.minLon, it.maxLat, it.maxLon, it.first, it.count) },
                ((m.lpb as Number?) ?: 128).toInt(), "Overture Maps")
            names = n; namesFrom = built
            NavHost.log("nav: places name index ready: ${lens.size} chunks in ${(Date.now() - t0).toInt()} ms")
            n
        } catch (e: Throwable) { NavHost.log("nav: places index: ${e.message}"); null }
    }

    // ------------------------------------------------------------ admin areas

    private var admin: AdminAreas? = null
    private var adminFrom = ""

    /** The offline admin-area pack (COD-AB boundaries + OSM districts), or null when not on the phone. */
    fun adminAreas(): AdminAreas? {
        if (!OfflineMap.supported()) return null
        val m = manifest() ?: return null
        tileList(m)
        val built = (m.built as String?) ?: ""
        geoLastUse = Date.now()
        admin?.let { if (adminFrom == built) return it }
        val f = adminFile(m) ?: return null
        if (!f.present()) return null
        return try {
            val t0 = Date.now()
            val a = AdminAreas { i -> f.read(i) }
            admin = a; adminFrom = built
            AddressText.adminLookup = a
            NavHost.log("nav: admin areas ready: ${a.count} areas in ${(Date.now() - t0).toInt()} ms")
            a
        } catch (e: Throwable) { NavHost.log("nav: admin areas: ${e.message}"); null }
    }

    /** [Work] job building the admin pack's and the name index's tables a piece per step (perf: once per app run). */
    fun warmUp(): Work.Job {
        var stage = 0
        return Work.Job {
            when (stage) {
                0 -> { adminAreas(); stage = 1 }
                1 -> if (adminAreas()?.warmStep() != false) stage = 2
                2 -> { nameIndex(); stage = 3 }
            }
            stage >= 3
        }
    }

    /** Region / province / city / barangay at a point (offline), or null without the admin pack. */
    fun locate(lat: Double, lon: Double): AdminLocation? = adminAreas()?.locate(lat, lon)

    /** Admin areas / districts named [name] (offline; see [AdminAreas.find]); empty without the admin pack. */
    fun findAdmin(name: String, context: List<String> = emptyList(), levels: Set<Int>? = null): List<AdminArea> =
        adminAreas()?.find(name, context, levels) ?: emptyList()

    /**
     * The town / province / district a query names ("jollibee davao" -> Davao City), when exactly one such area (or
     * several within 30 km of each other) fits; its centre anchors the ranking instead of the rider.
     */
    fun namedArea(query: String): AdminArea? {
        val a = adminAreas() ?: return null
        val ws = PlaceText.words(query)
        for (n in minOf(4, ws.size) downTo 1) for (i in 0..ws.size - n) {
            val phrase = ws.subList(i, i + n).joinToString(" ")
            if (n == 1 && (phrase.length < 3 || phrase in PlaceText.GENERIC)) continue
            val isDistrict = PhAddress.isInformalDistrict(phrase)
            val levels = if (isDistrict) setOf(AdminAreas.CITY, AdminAreas.PROVINCE, AdminAreas.DISTRICT) else setOf(AdminAreas.CITY, AdminAreas.PROVINCE)
            val ctx = ws.filterIndexed { j, _ -> j < i || j >= i + n }
            var found = a.find(phrase, ctx, levels, 12)
            if (found.isEmpty()) continue
            // A city and a province of the same name (Iloilo, Cebu): the city. Several towns of that name, one of
            // them a city (Bacolod City vs Bacolod, Lanao del Norte): the city.
            val cities = found.filter { it.level == AdminAreas.CITY }
            if (cities.isNotEmpty()) {
                found = cities
                val real = cities.filter { PhAddress.normalize(it.name).let { n -> n.startsWith("city of ") || n.endsWith(" city") } }
                if (real.size == 1) found = real
            }
            val c0 = found[0].center
            if (found.all { Geo.distance(it.center, c0) < 30_000 }) return found[0]
        }
        return null
    }

    /** Town / province word test for [NameIndex.search] (built-in list, or a city / province of the admin pack). */
    private fun placeWord(w: String): Boolean {
        if (PhPlaces.isPlace(w)) return true
        val a = adminAreas() ?: return false
        return w.length >= 4 && w !in PlaceText.GENERIC && a.find(w, levels = setOf(AdminAreas.CITY, AdminAreas.PROVINCE), limit = 1).isNotEmpty()
    }

    /** Nationwide name-index matches only ([NameIndex.search]), ranked from the town the query names, else from [near]. */
    fun searchNationwide(query: String, near: LatLng?, limit: Int, exact: Boolean = false): List<Place> =
        searchNationwide(query, near, limit, exact, if (nameIndex() == null) null else namedArea(query))

    /** [searchNationwide] with [namedArea] of the query already found. */
    private fun searchNationwide(query: String, near: LatLng?, limit: Int, exact: Boolean, area: AdminArea?): List<Place> {
        val n = nameIndex() ?: return emptyList()
        val a = adminAreas()
        // Named town: distance to its polygon (0 inside), not to its box centre (Cebu City's box centre is in the hills).
        val dist: ((LatLng) -> Double)? = if (area != null && a != null) { p -> a.distanceM(area, p.lat, p.lon).coerceAtMost(2e6) / 1000.0 } else null
        return n.search(query, area?.center ?: near, limit, exact, placeWord = ::placeWord, distanceKm = dist)
    }

    // ------------------------------------------------------------ search

    /**
     * Offline matches for [query]: the nationwide name index (format 3; ranked from the town the query names, else
     * from [near]) merged with the whole-tile scan around [near] (street / category matches). Empty when the pack
     * isn't on the phone. [near] may be null (no GPS fix): the name index still searches the whole country.
     */
    fun search(query: String, near: LatLng?, limit: Int, exact: Boolean = false): List<Place> {
        if (query.isBlank() || !OfflineMap.supported()) return emptyList()
        val n = nameIndex()
        // No GPS fix: format 2 searched "whatever tiles are loaded" (arbitrary, unranked by distance); with the
        // nationwide index that is skipped, so the result doesn't depend on which tiles happen to be in memory.
        val ts = if (near == null && n != null) emptyList() else tilesFor(near)
        val all = ArrayList<Place>()
        try {
            for (t in ts) all += t.index!!.search(query, near, limit, exact = exact)
        } catch (e: Throwable) { NavHost.log("nav: places search: ${e.message}") }
        if (n != null) try { all += searchNationwide(query, near, limit, exact) }
        catch (e: Throwable) { NavHost.log("nav: places name search: ${e.message}") }
        if (all.isEmpty()) return emptyList()
        if (ts.size == 1 && n == null) return all
        // A place whose own NAME has a query word beats one that matched only by street / city / category (docs/SEARCH.md:
        // "a shop beats the street it is on"), whatever the distance; then by score.
        return PlaceText.dedupe(all.sortedWith(compareByDescending<Place> { it.nameMatch }.thenByDescending { it.score })).take(limit)
    }

    /** Places listed at a street address (see PlaceIndex.atAddress), nearest to [near] first. */
    fun atAddress(number: String, streetWords: List<String>, near: LatLng?): List<Place> {
        if (!OfflineMap.supported()) return emptyList()
        val ts = tilesFor(near)
        return try { ts.flatMap { it.index!!.atAddress(number, streetWords, near) }.sortedByDescending { it.score }.take(5) }
        catch (e: Throwable) { emptyList() }
    }

    /** Load the tiles around [near] ahead of typing (the panel opened), so the first letter is instant. */
    fun preload(near: LatLng? = null) { if (OfflineMap.supported()) { tilesFor(near ?: LatLng(14.65, 121.03)); nameIndex() } }

    /** Free the memory after 10 minutes without a search (called from the frame loop). */
    fun tick(nowMs: Double) {
        for (t in tiles) if (t.index != null && nowMs - t.lastUse > 600_000) { t.index = null; NavHost.log("nav: places tile ${t.key} unloaded (idle)") }
        if ((names != null || admin != null) && nowMs - geoLastUse > 600_000) {
            names = null; admin = null; AddressText.adminLookup = null
            NavHost.log("nav: places name index / admin areas released (idle)")
        }
    }

    /** Download (or update) the pack: the manifest, then every file (tiles, name index, admin pack) not yet on the phone. */
    fun download(done: () -> Unit = {}) {
        if (!OfflineMap.supported() || downloading) return
        downloading = true
        status = "Places: checking…"
        val base = OfflineMap.baseUrl
        NavHost.download(base + MANIFEST, local(MANIFEST) + ".new") { fin, _, err ->
            if (!fin) return@download
            val m = try { JSON.parse<dynamic>(readText(local(MANIFEST) + ".new")!!) } catch (e: Throwable) { null }
            if (err != null || m == null || (m.file == null && m.tiles == null && m.tiles3 == null)) {
                downloading = false; progressTotal = 0.0; NavHost.deleteFile(local(MANIFEST) + ".new")
                status = if (err != null) "Places: download failed ($err). Tap Download to try again" else "Places: not available yet on the map server"; return@download
            }
            val old = manifest()
            val oldFiles = if (old == null) emptySet() else allFiles(old).map { it.first }.toSet()
            tiles = emptyList(); tilesFrom = ""
            val fs = allFiles(m)
            val todo = fs.filter { NavHost.fileSize(local(it.first)) != it.second }
            var i = 0
            var doneBytes = 0.0
            progressHave = 0.0; progressTotal = todo.sumOf { it.second }
            fun commit() {
                // Files of the previous pack that the new one doesn't use.
                for (f in oldFiles - fs.map { it.first }.toSet()) NavHost.deleteFile(local(f))
                NavHost.download(base + MANIFEST, local(MANIFEST)) { d2, _, _ ->
                    if (!d2) return@download
                    NavHost.deleteFile(local(MANIFEST) + ".new")
                    downloading = false; progressTotal = 0.0
                    tiles = emptyList(); tilesFrom = ""; manifestSize = -2.0
                    refreshStatus(); done()
                }
            }
            fun next() {
                if (i >= todo.size) { commit(); return }
                val (file, size) = todo[i]
                NavHost.download(base + file, local(file)) { d, bytes, e ->
                    if (!d) {
                        progressHave = doneBytes + bytes
                        val pct = if (progressTotal > 0) (progressHave / progressTotal * 100).toInt() else 0
                        status = "Places: downloading ${(progressHave / 1e6).toInt()} of ${(progressTotal / 1e6).toInt()} MB ($pct %)…"
                        return@download
                    }
                    if (e != null) { downloading = false; progressTotal = 0.0; status = "Places: download stopped ($e). Tap Download to continue"; return@download }
                    doneBytes += size; progressHave = doneBytes; i++; next()
                }
            }
            next()
        }
    }

    fun delete() {
        val m = manifest()
        if (m != null) for (f in allFiles(m)) NavHost.deleteFile(local(f.first))
        NavHost.deleteFile(local(MANIFEST)); NavHost.deleteFile(local(MANIFEST) + ".new")
        tiles = emptyList(); tilesFrom = ""; manifestSize = -2.0
        names = null; admin = null; AddressText.adminLookup = null
        refreshStatus()
    }
}

/**
 * JSON view of the offline geocoding API for JavaScript callers (node benchmarks / tests, and the app if it wants
 * it): `navcore.app.pillion.nav.js.OfflineGeo`. Kotlin code should call [OfflinePlaces] / [AdminAreas] directly.
 */
@JsExport
object OfflineGeo {
    private fun areaJson(a: AdminArea?): dynamic {
        if (a == null) return null
        val o: dynamic = js("({})")
        o.id = a.id; o.level = a.level; o.levelName = AdminAreas.levelName(a.level); o.psgc = a.psgc; o.name = a.name
        o.alt = a.altNames.toTypedArray(); o.bbox = arrayOf(a.minLat, a.minLon, a.maxLat, a.maxLon); o.kind = a.kind
        return o
    }

    /** {barangay, city, province, region, exact, districts[]} at a point, or "null" without the admin pack. */
    fun locate(lat: Double, lon: Double): String {
        val l = OfflinePlaces.locate(lat, lon) ?: return "null"
        val o: dynamic = js("({})")
        o.barangay = areaJson(l.barangay); o.city = areaJson(l.city); o.province = areaJson(l.province); o.region = areaJson(l.region)
        o.exact = l.exact; o.districts = l.districts.map { areaJson(it) }.toTypedArray()
        return JSON.stringify(o)
    }

    /** Admin areas named [name]; [contextCsv] = other names, comma separated. JSON array (with "chain" = parents). */
    fun findAdmin(name: String, contextCsv: String): String {
        val a = OfflinePlaces.adminAreas() ?: return "[]"
        val ctx = contextCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return JSON.stringify(a.find(name, ctx).map { x ->
            val o = areaJson(x)
            o.chain = a.chain(x).drop(1).map { p -> p.name }.toTypedArray()
            o
        }.toTypedArray())
    }

    /** Distance in metres from a point to an admin area's border (0 inside), -1 when unknown. */
    fun distanceToArea(id: Int, lat: Double, lon: Double): Double {
        val a = OfflinePlaces.adminAreas() ?: return -1.0
        val x = a.area(id) ?: return -1.0
        return a.distanceM(x, lat, lon)
    }

    /** Structured parse of a Philippine address (PhAddress.parse, with the admin pack when present). */
    fun parseAddress(address: String): String {
        val p = PhAddress.parse(address, OfflinePlaces.adminAreas())
        val o: dynamic = js("({})")
        o.houseNo = p.houseNo; o.unit = p.unit; o.building = p.building; o.block = p.block; o.lot = p.lot; o.phase = p.phase
        o.street = p.street; o.crossStreet = p.crossStreet; o.purok = p.purok; o.sitio = p.sitio; o.subdivision = p.subdivision
        o.barangay = p.barangay; o.district = p.district; o.city = p.city; o.province = p.province; o.region = p.region
        o.zip = p.zip; o.extra = p.extra.toTypedArray()
        return JSON.stringify(o)
    }

    /** Nationwide name-index matches only (no nearby tile scan): JSON [{name,address,category,lat,lon,score,upstream}]. */
    fun searchNationwide(query: String, lat: Double, lon: Double, limit: Int, exact: Boolean): String {
        val near = if (lat.isNaN() || lon.isNaN()) null else LatLng(lat, lon)
        return JSON.stringify(OfflinePlaces.searchNationwide(query, near, limit, exact).map { p ->
            val o: dynamic = js("({})")
            o.name = p.name; o.address = p.address; o.category = p.category; o.lat = p.pos.lat; o.lon = p.pos.lon; o.score = p.score
            o.upstream = p.upstream
            o
        }.toTypedArray())
    }

    /** PhAddress.adminKey / normalize (parity check against tools/places/ph_names.py). */
    fun adminKey(s: String): String = PhAddress.adminKey(s)
    fun normalize(s: String): String = PhAddress.normalize(s)

    /** Is the nationwide index / admin pack ready? Loads them (first call reads the directories). */
    fun ready(): String = """{"nameIndex":${OfflinePlaces.nameIndex() != null},"admin":${OfflinePlaces.adminAreas() != null}}"""
}
