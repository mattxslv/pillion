package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.Place
import app.pillion.nav.search.PlaceIndex
import app.pillion.nav.search.PlaceText
import kotlin.js.Date

/**
 * Offline places pack (Overture Maps Places, built by tools/places/build_places.py, stored on the `mapdata`
 * branch next to the offline map): shops and places for instant, signal-free destination search.
 *
 * Format 2 (nationwide, ~1.1 million places, 29 MB): 0.5° tiles. Only the tiles around the rider (or around
 * the town a shared place names) are loaded, at most [MAX_TILES] at a time, released after 10 minutes without
 * a search (the central Manila tile is ~15 MB of text while loaded). Format 1 (one file) is still read.
 *
 * Needs an app build with NavHost.readChunk/download (older builds search online only).
 */
object OfflinePlaces {
    private const val MANIFEST = "places-manifest.json"
    private const val MAX_TILES = 4
    /** Tiles whose box comes within this of the search point are loaded (~28 km). */
    private const val REACH_DEG = 0.25
    private fun local(remote: String) = "map-$remote"

    private class Tile(val key: String, val file: String, val size: Double, val minLon: Double, val minLat: Double,
                       val maxLon: Double, val maxLat: Double) {
        var index: PlaceIndex? = null
        var lastUse = 0.0
    }

    private var tiles: List<Tile> = emptyList()
    private var tilesFrom = ""      // manifest "built" the tile list was read from
    private var downloading = false
    private var meta = ""
    var status = ""; private set
    var attribution = ""; private set

    private fun readText(file: String): String? {
        val size = NavHost.fileSize(file)
        if (size <= 0) return null
        return NavHost.readChunk(file, 0.0, size, false)
    }

    private fun manifest(): dynamic = try { JSON.parse<dynamic>(readText(local(MANIFEST))!!) } catch (e: Throwable) { null }

    /** Tile list from the manifest (format 2), or the single file as one tile (format 1). */
    private fun tileList(m: dynamic): List<Tile> {
        val built = (m.built as String?) ?: ""
        if (tiles.isNotEmpty() && tilesFrom == built) return tiles
        val out = ArrayList<Tile>()
        if (m.tiles != null) {
            val arr = m.tiles
            for (i in 0 until (arr.length as Int)) {
                val t = arr[i]; val b = t.bbox
                out += Tile(t.key as String, t.file as String, (t.size as Number).toDouble(), (b[0] as Number).toDouble(),
                    (b[1] as Number).toDouble(), (b[2] as Number).toDouble(), (b[3] as Number).toDouble())
            }
        } else if (m.file != null) {
            val b = m.bbox
            out += Tile("all", m.file as String, (m.size as Number).toDouble(), (b[0] as Number).toDouble(),
                (b[1] as Number).toDouble(), (b[2] as Number).toDouble(), (b[3] as Number).toDouble())
        }
        tiles = out; tilesFrom = built
        return out
    }

    private fun present(t: Tile) = NavHost.fileSize(local(t.file)) == t.size

    /** On the phone and complete? (Doesn't load anything.) */
    fun available(): Boolean {
        if (!OfflineMap.supported()) return false
        val m = manifest() ?: return false
        val ts = tileList(m)
        return ts.isNotEmpty() && ts.all { present(it) }
    }

    /** How many tiles are on the phone, of how many. */
    private fun presentCount(): Pair<Int, Int> {
        val m = manifest() ?: return 0 to 0
        val ts = tileList(m)
        return ts.count { present(it) } to ts.size
    }

    fun refreshStatus() {
        val m = if (OfflineMap.supported()) manifest() else null
        status = when {
            downloading -> status
            m == null -> "Places: not downloaded (tap Download / update map)"
            !available() -> { val (have, all) = presentCount(); "Places: download incomplete ($have of $all parts; tap Download / update map)" }
            else -> {
                attribution = (m.attribution as String?) ?: "Places © Overture Maps Foundation"
                meta = "${(m.count as Number).toInt()} places, Overture ${m.release}"
                "Places: $meta — search works with no signal"
            }
        }
    }

    /** Covers [p] (some tile's box holds it)? */
    fun covers(p: LatLng): Boolean {
        val m = manifest() ?: return false
        return tileList(m).any { p.lon >= it.minLon && p.lon < it.maxLon && p.lat >= it.minLat && p.lat < it.maxLat && present(it) }
    }

    private fun load(t: Tile): Boolean {
        if (t.index != null) return true
        if (!present(t)) return false
        return try {
            val t0 = Date.now()
            // Room for it: drop the least recently used tiles first.
            val loaded = tiles.filter { it.index != null }.sortedBy { it.lastUse }
            for (old in loaded.take(maxOf(0, loaded.size - (MAX_TILES - 1)))) { old.index = null; NavHost.log("nav: places tile ${old.key} unloaded") }
            val file = local(t.file)
            val text = NavHost.readChunk(file, 0.0, NavHost.fileSize(file), true) ?: return false
            t.index = PlaceIndex(text, t.minLat, t.minLon, "Overture Maps")
            NavHost.log("nav: places tile ${t.key} loaded: ${t.index!!.count} in ${(Date.now() - t0).toInt()} ms")
            true
        } catch (e: Throwable) {
            NavHost.log("nav: places tile ${t.key}: ${e.message}"); status = "Places: damaged, download again"; false
        }
    }

    /** Tiles to search for a point: those whose box comes within [REACH_DEG] of it (loaded now). */
    private fun tilesFor(near: LatLng?): List<Tile> {
        val m = manifest() ?: return emptyList()
        val ts = tileList(m)
        if (ts.size == 1) return if (load(ts[0])) ts else emptyList()
        val p = near ?: return ts.filter { it.index != null }     // no position: whatever is loaded
        val want = ts.filter { p.lon >= it.minLon - REACH_DEG && p.lon < it.maxLon + REACH_DEG && p.lat >= it.minLat - REACH_DEG && p.lat < it.maxLat + REACH_DEG }
            // The tile holding the point first, then by distance to its centre; at most MAX_TILES.
            .sortedBy { val cx = (it.minLon + it.maxLon) / 2; val cy = (it.minLat + it.maxLat) / 2; (p.lon - cx) * (p.lon - cx) + (p.lat - cy) * (p.lat - cy) }
            .take(MAX_TILES)
        val now = Date.now()
        for (t in want) t.lastUse = now
        return want.filter { load(it) }
    }

    /** Offline matches near [near] (empty when the pack isn't on the phone). */
    fun search(query: String, near: LatLng?, limit: Int, exact: Boolean = false): List<Place> {
        if (query.isBlank() || !OfflineMap.supported()) return emptyList()
        val ts = tilesFor(near)
        if (ts.isEmpty()) return emptyList()
        return try {
            val all = ArrayList<Place>()
            for (t in ts) all += t.index!!.search(query, near, limit, exact = exact)
            if (ts.size == 1) all else PlaceText.dedupe(all.sortedByDescending { it.score }).take(limit)
        } catch (e: Throwable) { NavHost.log("nav: places search: ${e.message}"); emptyList() }
    }

    /** Places listed at a street address (see PlaceIndex.atAddress), nearest to [near] first. */
    fun atAddress(number: String, streetWords: List<String>, near: LatLng?): List<Place> {
        if (!OfflineMap.supported()) return emptyList()
        val ts = tilesFor(near)
        return try { ts.flatMap { it.index!!.atAddress(number, streetWords, near) }.sortedByDescending { it.score }.take(5) }
        catch (e: Throwable) { emptyList() }
    }

    /** Load the tiles around [near] ahead of typing (the panel opened), so the first letter is instant. */
    fun preload(near: LatLng? = null) { if (OfflineMap.supported()) tilesFor(near ?: LatLng(14.65, 121.03)) }

    /** Free the memory after 10 minutes without a search (called from the frame loop). */
    fun tick(nowMs: Double) {
        for (t in tiles) if (t.index != null && nowMs - t.lastUse > 600_000) { t.index = null; NavHost.log("nav: places tile ${t.key} unloaded (idle)") }
    }

    /** Download (or update) the pack: the manifest, then every tile not yet on the phone. */
    fun download(done: () -> Unit = {}) {
        if (!OfflineMap.supported() || downloading) return
        downloading = true
        status = "Places: checking…"
        val base = OfflineMap.baseUrl
        NavHost.download(base + MANIFEST, local(MANIFEST) + ".new") { fin, _, err ->
            if (!fin) return@download
            val m = try { JSON.parse<dynamic>(readText(local(MANIFEST) + ".new")!!) } catch (e: Throwable) { null }
            if (err != null || m == null || (m.file == null && m.tiles == null)) {
                downloading = false; NavHost.deleteFile(local(MANIFEST) + ".new")
                status = "Places: not available yet on the map server"; return@download
            }
            val old = manifest()
            val oldFiles = if (old == null) emptySet() else tileList(old).map { it.file }.toSet()
            tiles = emptyList(); tilesFrom = ""
            val ts = tileList(m)
            val todo = ts.filter { !present(it) }
            var i = 0
            fun commit() {
                // Files of the previous pack that the new one doesn't use.
                for (f in oldFiles - ts.map { it.file }.toSet()) NavHost.deleteFile(local(f))
                NavHost.download(base + MANIFEST, local(MANIFEST)) { d2, _, _ ->
                    if (!d2) return@download
                    NavHost.deleteFile(local(MANIFEST) + ".new")
                    downloading = false
                    refreshStatus(); done()
                }
            }
            fun next() {
                if (i >= todo.size) { commit(); return }
                val t = todo[i]
                NavHost.download(base + t.file, local(t.file)) { d, bytes, e ->
                    if (!d) { status = "Places: downloading part ${i + 1} of ${todo.size} (${(bytes / 1e6).toInt()} / ${(t.size / 1e6).toInt()} MB)…"; return@download }
                    if (e != null) { downloading = false; status = "Places: download failed ($e), tap again to continue"; return@download }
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
        tiles = emptyList(); tilesFrom = ""
        refreshStatus()
    }
}
