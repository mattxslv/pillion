package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.AdminHit
import app.pillion.nav.search.LandmarkIndex
import app.pillion.nav.search.LandmarkTile
import app.pillion.nav.search.PoiCandidate
import app.pillion.nav.search.PositionCheck
import app.pillion.nav.search.PositionReport
import kotlin.js.Date

/**
 * Landmark pack (OpenStreetMap outlines + arrival features, Wikidata points, Overture suspect coordinates;
 * built by tools/places/osm_landmarks.py, format in docs/POI_ACCURACY.md), stored next to the offline map /
 * places pack on the map server as landmarks-manifest.json + landmarks-<lat>_<lon>.bin (0.5° tiles, raw DEFLATE).
 *
 * Tiles are loaded on demand around the points asked for (at most [MAX_TILES]), released after 10 idle minutes.
 * Not wired into the download button / share flow yet: the confidence / arrival layers call [index] or [check].
 */
object LandmarkPack {
    init { JsFast.install() }   // perf: engine-native split / number parsing for the pack readers
    private const val MANIFEST = "landmarks-manifest.json"
    private const val MAX_TILES = 6
    private const val REACH_DEG = 0.25
    private fun local(remote: String) = "map-$remote"

    private class Tile(val key: String, val file: String, val size: Double, val minLon: Double, val minLat: Double,
                       val maxLon: Double, val maxLat: Double) {
        var data: LandmarkTile? = null
        var lastUse = 0.0
    }

    private var tiles: List<Tile> = emptyList()
    private var tilesFrom = ""
    private var downloading = false
    var status = ""; private set

    private fun readText(file: String): String? {
        val size = NavHost.fileSize(file)
        if (size <= 0) return null
        return NavHost.readChunk(file, 0.0, size, false)
    }

    private var manifestCache: dynamic = null
    private var manifestSize = -2.0
    /** The parsed manifest, re-read only when its file size changes (perf: this ran several times per candidate). */
    private fun manifest(): dynamic {
        val size = NavHost.fileSize(local(MANIFEST))
        if (size == manifestSize) return manifestCache
        manifestCache = try { JSON.parse<dynamic>(readText(local(MANIFEST))!!) } catch (e: Throwable) { null }
        manifestSize = size
        availableFrom = ""
        return manifestCache
    }

    private fun tileList(m: dynamic): List<Tile> {
        val built = (m.built as String?) ?: ""
        if (tiles.isNotEmpty() && tilesFrom == built) return tiles
        val out = ArrayList<Tile>()
        val arr = m.tiles
        if (arr != null) for (i in 0 until (arr.length as Int)) {
            val t = arr[i]; val b = t.bbox
            out += Tile(t.key as String, t.file as String, (t.size as Number).toDouble(), (b[0] as Number).toDouble(),
                (b[1] as Number).toDouble(), (b[2] as Number).toDouble(), (b[3] as Number).toDouble())
        }
        tiles = out; tilesFrom = built
        return out
    }

    private fun present(t: Tile) = NavHost.fileSize(local(t.file)) == t.size

    /** Manifest "built" for which [availableOk] holds (perf: one file-size call per tile, several times per candidate). */
    private var availableFrom = ""
    private var availableOk = false
    private var availableSize = -3.0

    fun available(): Boolean {
        if (!OfflineMap.supported()) return false
        val m = manifest() ?: return false
        val ts = tileList(m)
        if (availableFrom == "ok" && availableSize == manifestSize) return availableOk
        availableOk = ts.isNotEmpty() && ts.all { present(it) }
        availableFrom = "ok"; availableSize = manifestSize
        return availableOk
    }

    private fun load(t: Tile): Boolean {
        if (t.data != null) return true
        if (!present(t)) return false
        return try {
            val t0 = Date.now()
            val file = local(t.file)
            val text = NavHost.readChunk(file, 0.0, NavHost.fileSize(file), true) ?: return false
            install(t, LandmarkTile(text), t0)
            true
        } catch (e: Throwable) {
            NavHost.log("nav: landmarks tile ${t.key}: ${e.message}"); false
        }
    }

    /** Puts a parsed tile in memory, dropping the least recently used ones beyond [MAX_TILES]. */
    private fun install(t: Tile, data: LandmarkTile, t0: Double) {
        val loaded = tiles.filter { it.data != null }.sortedBy { it.lastUse }
        for (old in loaded.take(maxOf(0, loaded.size - (MAX_TILES - 1)))) old.data = null
        t.data = data
        NavHost.log("nav: landmarks tile ${t.key}: ${data.landmarks.size} in ${(Date.now() - t0).toInt()} ms")
    }

    /** The tiles [index] uses for [points], best first. */
    private fun wanted(m: dynamic, points: List<LatLng>): List<Tile> = tileList(m).filter { t ->
        points.any { p -> p.lon >= t.minLon - REACH_DEG && p.lon < t.maxLon + REACH_DEG && p.lat >= t.minLat - REACH_DEG && p.lat < t.maxLat + REACH_DEG }
    }.sortedBy { t -> points.minOf { p -> val cx = (t.minLon + t.maxLon) / 2; val cy = (t.minLat + t.maxLat) / 2; (p.lon - cx) * (p.lon - cx) + (p.lat - cy) * (p.lat - cy) } }
        .take(MAX_TILES)

    /** Index of the tiles within ~28 km of any of [points] (loaded now; empty when the pack isn't on the phone). */
    fun index(points: List<LatLng>): LandmarkIndex {
        val idx = LandmarkIndex()
        if (!OfflineMap.supported() || points.isEmpty()) return idx
        val m = manifest() ?: return idx
        val now = Date.now()
        val want = wanted(m, points)
        for (t in want) { t.lastUse = now; if (load(t)) idx.add(t.data!!) }
        return idx
    }

    /**
     * [Work] job loading, a slice at a time, the tiles a later [index] call for [points] needs (perf: a tile takes
     * up to ~0.3 s to parse without JIT). Only warms the cache: [index] gives the same result with or without it.
     */
    fun prepare(points: List<LatLng>): Work.Job {
        if (!OfflineMap.supported() || points.isEmpty()) return Work.Job { true }
        val m = manifest() ?: return Work.Job { true }
        val want = wanted(m, points)
        var i = 0
        var parser: LandmarkTile.Parser? = null
        var warmGrid: Tile? = null
        var t0 = 0.0
        return Work.Job {
            warmGrid?.let { g -> warmGrid = null; g.data?.warmGrid(); i++; return@Job i >= want.size }
            while (i < want.size && (want[i].data != null || !present(want[i]))) { want[i].lastUse = Date.now(); i++ }
            if (i >= want.size) return@Job true
            val t = want[i]
            try {
                val p = parser ?: run {
                    t0 = Date.now()
                    val file = local(t.file)
                    val text = NavHost.readChunk(file, 0.0, NavHost.fileSize(file), true)
                    if (text == null) { i++; return@Job false }
                    LandmarkTile.Parser(text).also { parser = it }
                }
                if (p.step(400)) { t.lastUse = Date.now(); install(t, p.tile(), t0); parser = null; warmGrid = t }
                else return@Job false
                // (next step: the tile's spatial grid)
            } catch (e: Throwable) { parser = null; i++ }   // (index() will try, and log, again)
            i >= want.size
        }
    }

    /** [PositionCheck.check] with the tiles around the candidate and the stated town's [centres]; null without the pack. */
    fun check(c: PoiCandidate, adminAt: ((Double, Double) -> AdminHit?)? = null, others: List<PoiCandidate> = emptyList(),
              centres: List<LatLng> = emptyList(), radiusM: Double = 30_000.0): PositionReport? {
        val idx = index(listOf(c.pos) + centres)
        if (idx.landmarks.isEmpty()) return null
        // [confidence agent] radiusM passed through (the resolver uses a smaller one: the check's cost grows with it).
        return try { PositionCheck.check(c, idx, adminAt, others, centres, radiusM) } catch (e: Throwable) { NavHost.log("nav: position check: ${e.message}"); null }
    }

    fun tick(nowMs: Double) {
        for (t in tiles) if (t.data != null && nowMs - t.lastUse > 600_000) t.data = null
    }

    /** Download (or update) the pack from the map server (same folder as the places pack). */
    fun download(done: () -> Unit = {}) {
        if (!OfflineMap.supported() || downloading) return
        downloading = true
        status = "Landmarks: checking…"
        availableFrom = ""
        val base = OfflineMap.baseUrl
        NavHost.download(base + MANIFEST, local(MANIFEST) + ".new") { fin, _, err ->
            if (!fin) return@download
            val m = try { JSON.parse<dynamic>(readText(local(MANIFEST) + ".new")!!) } catch (e: Throwable) { null }
            if (err != null || m == null || m.tiles == null) {
                downloading = false; NavHost.deleteFile(local(MANIFEST) + ".new")
                status = "Landmarks: not available on the map server"; done(); return@download
            }
            val old = manifest()
            val oldFiles = if (old == null) emptySet() else tileList(old).map { it.file }.toSet()
            tiles = emptyList(); tilesFrom = ""
            val ts = tileList(m)
            val todo = ts.filter { !present(it) }
            var i = 0
            fun next() {
                if (i >= todo.size) {
                    for (f in oldFiles - ts.map { it.file }.toSet()) NavHost.deleteFile(local(f))
                    NavHost.download(base + MANIFEST, local(MANIFEST)) { d2, _, _ ->
                        if (!d2) return@download
                        NavHost.deleteFile(local(MANIFEST) + ".new")
                        downloading = false; manifestSize = -2.0; availableFrom = ""; status = "Landmarks: ${ts.size} parts on the phone"; done()
                    }
                    return
                }
                val t = todo[i]
                NavHost.download(base + t.file, local(t.file)) { d, _, e ->
                    if (!d) return@download
                    if (e != null) { downloading = false; status = "Landmarks: download failed ($e)"; done(); return@download }
                    i++; next()
                }
            }
            next()
        }
    }

    fun delete() {
        val m = manifest()
        if (m != null) for (t in tileList(m)) NavHost.deleteFile(local(t.file))
        NavHost.deleteFile(local(MANIFEST)); NavHost.deleteFile(local(MANIFEST) + ".new")
        tiles = emptyList(); tilesFrom = ""; availableFrom = ""; manifestSize = -2.0
    }
}
