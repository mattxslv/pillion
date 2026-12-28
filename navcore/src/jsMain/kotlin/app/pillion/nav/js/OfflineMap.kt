package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.map.MapArea
import app.pillion.nav.map.RoadClass
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.map.Way
import kotlin.math.floor

/**
 * Offline map pack (OpenStreetMap, built by tools/mappack/build_mappack.py, stored on the `mapdata` branch).
 * Downloaded once into the app's maps folder through the host file functions; afterwards the roads, buildings,
 * parks and water around the rider are read cell by cell from the phone, with no network.
 *
 * Needs an app build with NavHost.readChunk/download (older builds simply keep using the online map).
 */
object OfflineMap {
    var baseUrl = "https://raw.githubusercontent.com/mattxslv/pillion/mapdata/"
    private const val MANIFEST = "manifest.json"
    private const val INDEX = "index.txt"
    private fun local(remote: String) = "map-$remote"

    class Entry(val part: Int, val offset: Double, val length: Double)

    private var index: dynamic = null            // JS Map "latCell,lonCell" -> Entry
    private var parts: List<String> = emptyList()
    private var compressed = true
    private var cellDeg = 0.01
    var name = ""; private set
    var ready = false; private set
    var status = ""; private set
    /** Bytes downloaded / to download in the running download (Settings progress bar); total 0 = none running. */
    var progressHave = 0.0; private set
    var progressTotal = 0.0; private set
    private var peekAt = 0.0
    private var downloading = false
    private var remoteInfo = ""                  // "Metro Manila, 120 MB (built 2026-12-19)" once fetched

    fun supported(): Boolean = js("typeof NavHost.readChunk === 'function' && typeof NavHost.download === 'function'") as Boolean

    private fun readText(file: String): String? {
        val size = NavHost.fileSize(file)
        if (size <= 0) return null
        return NavHost.readChunk(file, 0.0, size, false)
    }

    /** Open the downloaded pack (if complete). Returns true when the offline map is usable. */
    fun open(): Boolean {
        ready = false
        if (!supported()) { status = "Needs the new app build (offline map not supported by this one)"; return false }
        val mText = readText(local(MANIFEST)) ?: run { status = notDownloaded(); return false }
        val m = try { JSON.parse<dynamic>(mText) } catch (e: Throwable) { status = "Map files damaged: download again"; return false }
        val ps = ArrayList<String>()
        val pa = m.parts
        for (i in 0 until (pa.length as Int)) {
            val f = pa[i].file as String
            if (NavHost.fileSize(local(f)) != (pa[i].size as Number).toDouble()) {
                status = "Map download incomplete: tap Download to finish"; return false
            }
            ps += local(f)
        }
        val idx = readText(local(INDEX)) ?: run { status = "Map download incomplete: tap Download to finish"; return false }
        val map: dynamic = js("new Map()")
        for (line in idx.split('\n')) {
            val f = line.split(' ')
            if (f.size < 5) continue
            map.set("${f[0]},${f[1]}", Entry(f[2].toInt(), f[3].toDouble(), f[4].toDouble()))
        }
        index = map; parts = ps
        compressed = m.compressed != false
        cellDeg = (m.cellDeg as? Number)?.toDouble() ?: 0.01
        name = (m.name as? String) ?: "Offline map"
        val mb = ((m.totalBytes as Number).toDouble() / 1e6).toInt()
        status = "$name on phone ($mb MB, OpenStreetMap ${m.built}), works with no signal"
        ready = true
        NavHost.log("nav: offline map ready: $status, ${map.size} cells")
        return true
    }

    private fun notDownloaded() = "Not downloaded" + (if (remoteInfo.isNotEmpty() && remoteInfo != "…") ": $remoteInfo" else " (tap Download)")

    /** Fetch the remote manifest just to show the size before downloading. */
    fun peekRemote() {
        // A size check that never answered (no signal, a stalled request) is tried again after 20 s instead of
        // leaving Settings on "checking" for good (rider report 2026-12-28).
        if (remoteInfo == "…" && kotlin.js.Date.now() - peekAt > 20_000) remoteInfo = ""
        if (remoteInfo.isNotEmpty() || ready || downloading || !supported()) return
        remoteInfo = "…"; peekAt = kotlin.js.Date.now()
        if (status.isEmpty()) status = "Not downloaded (tap Download)"
        NavHost.fetch(baseUrl + "manifest.json") { body, code ->
            remoteInfo = try {
                val m = JSON.parse<dynamic>(body!!)
                "${m.name}, ${((m.totalBytes as Number).toDouble() / 1e6).toInt()} MB (built ${m.built})"
            } catch (e: Throwable) { "map not available yet (HTTP $code)" }
            if (!ready && !downloading) status = notDownloaded()
        }
    }

    /** Download (or finish / update) the pack: manifest, index, then each part not already complete. */
    fun download(onReady: () -> Unit) {
        if (!supported()) { status = "Needs the new app build"; return }
        if (downloading) return
        downloading = true
        status = "Map: starting the download…"
        progressHave = 0.0; progressTotal = 0.0
        NavHost.download(baseUrl + "manifest.json", local(MANIFEST) + ".new") { done, _, err ->
            if (!done) return@download
            if (err != null) { downloading = false; status = "Map: download failed ($err). Tap Download to try again"; return@download }
            val m = try { JSON.parse<dynamic>(readText(local(MANIFEST) + ".new")!!) } catch (e: Throwable) {
                downloading = false; status = "Map: the map server gave a bad file. Tap Download to try again"; return@download
            }
            val total = (m.totalBytes as Number).toDouble()
            val todo = ArrayList<Pair<String, Double>>()
            todo += (m.index.file as String) to (m.index.size as Number).toDouble()
            val pa = m.parts
            for (i in 0 until (pa.length as Int)) todo += (pa[i].file as String) to (pa[i].size as Number).toDouble()
            // A rebuilt pack replaces everything; otherwise parts already complete are kept (resume).
            val oldBuilt = try { JSON.parse<dynamic>(readText(local(MANIFEST))!!).built as String } catch (e: Throwable) { "" }
            val fresh = oldBuilt != (m.built as String)
            var have = 0.0
            progressTotal = total
            fun next(i: Int) {
                if (i >= todo.size) {
                    // Commit: the manifest goes last, so a half-finished download is never opened.
                    val text = readText(local(MANIFEST) + ".new")
                    NavHost.deleteFile(local(MANIFEST) + ".new")
                    if (text == null) { downloading = false; progressTotal = 0.0; status = "Map: download failed. Tap Download to try again"; return }
                    NavHost.download(baseUrl + "manifest.json", local(MANIFEST)) { d2, _, e2 ->
                        if (!d2) return@download
                        downloading = false; progressTotal = 0.0
                        if (e2 != null) { status = "Map: download failed ($e2). Tap Download to try again"; return@download }
                        if (open()) onReady()
                    }
                    return
                }
                val (file, size) = todo[i]
                if (!fresh && NavHost.fileSize(local(file)) == size) { have += size; progressHave = have; next(i + 1); return }
                NavHost.download(baseUrl + file, local(file)) { d, bytes, e ->
                    if (!d) {
                        progressHave = have + bytes
                        val pct = if (total > 0) (progressHave / total * 100).toInt() else 0
                        status = "Map: downloading ${(progressHave / 1e6).toInt()} of ${(total / 1e6).toInt()} MB ($pct %)…"
                        return@download
                    }
                    if (e != null) { downloading = false; progressTotal = 0.0; status = "Map: download stopped ($e). Tap Download to continue where it stopped"; return@download }
                    have += size; progressHave = have; next(i + 1)
                }
            }
            ready = false
            next(0)
        }
    }

    fun delete() {
        val m = readText(local(MANIFEST))
        val names = ArrayList(listOf(local(MANIFEST), local(INDEX), local(MANIFEST) + ".new"))
        try { val pa = JSON.parse<dynamic>(m!!).parts; for (i in 0 until (pa.length as Int)) names += local(pa[i].file as String) } catch (e: Throwable) {}
        for (i in 0..20) names += local("part$i.bin")
        for (n in names) if (NavHost.fileSize(n) >= 0) NavHost.deleteFile(n)
        ready = false; index = null; remoteInfo = ""
        status = "Deleted. " + notDownloaded()
    }

    /** Cells within one cell of a polyline (for the roads along a whole route). */
    fun cellsAlong(points: List<LatLng>): List<Pair<Int, Int>> {
        val out = LinkedHashSet<Pair<Int, Int>>()
        var prev: LatLng? = null
        for (p in points) {
            // Fill long segments so no crossed cell is skipped.
            val q = prev
            val steps = if (q == null) 0 else (maxOf(kotlin.math.abs(p.lat - q.lat), kotlin.math.abs(p.lon - q.lon)) / (cellDeg / 2)).toInt()
            for (k in 0..steps) {
                val f = if (steps == 0) 1.0 else k.toDouble() / steps
                val lat = if (q == null) p.lat else q.lat + (p.lat - q.lat) * f
                val lon = if (q == null) p.lon else q.lon + (p.lon - q.lon) * f
                val a = floor(lat / cellDeg).toInt(); val b = floor(lon / cellDeg).toInt()
                for (da in -1..1) for (db in -1..1) if (index?.has("${a + da},${b + db}") == true) out += (a + da) to (b + db)
            }
            prev = p
        }
        return out.toList()
    }

    fun cellOf(p: LatLng): String = "${floor(p.lat / cellDeg).toInt()},${floor(p.lon / cellDeg).toInt()}"
    fun covers(p: LatLng): Boolean = ready && index.has(cellOf(p)) as Boolean

    /** Roads, buildings, parks and water of the cells within [ring] cells of [center], merged (all at once). */
    fun network(center: LatLng, ring: Int = 1): RoadNetwork? {
        val l = Loader(center, ring)
        while (!l.step()) {}
        return l.result
    }

    /**
     * Reads the cells around [center] one per [step] call, so a slow phone spreads the work over several
     * frames instead of freezing the dash. [result] is set once [step] returns true.
     */
    class Loader(center: LatLng, ring: Int = 1, cells: List<Pair<Int, Int>>? = null, private val roadsOnly: Boolean = false) {
        private val ca = floor(center.lat / cellDeg).toInt()
        private val cb = floor(center.lon / cellDeg).toInt()
        // Explicit cells (absolute), or the centre cell first, then its neighbours (relative to the centre).
        private val todo = (cells?.map { (a, b) -> (a - ca) to (b - cb) }
            ?: (-ring..ring).flatMap { a -> (-ring..ring).map { b -> a to b } }
                .sortedBy { maxOf(kotlin.math.abs(it.first), kotlin.math.abs(it.second)) }).toMutableList()
        val cellCount = todo.size
        /** Cells completely read so far. */
        var cellsDone = 0; private set
        private val nodes = ArrayList<LatLng>()
        private val nodeIdx: dynamic = js("new Map()")
        private val seen: dynamic = js("new Set()")
        private val ways = ArrayList<Way>()
        private val areas = ArrayList<MapArea>()
        private val rails = ArrayList<app.pillion.nav.map.MapLine>()
        private var ms = 0.0
        var result: RoadNetwork? = null; private set

        // The cell being read: its lines and how far we got (a step reads for at most [sliceMs]).
        private var lines: List<String>? = null
        private var lineIdx = 0
        var sliceMs = 15.0

        /** Reads for about [sliceMs], then returns; true once every cell is read and [result] is set. */
        fun step(): Boolean {
            if (result != null) return true
            val t0 = kotlin.js.Date.now()
            while (kotlin.js.Date.now() - t0 < sliceMs) {
                val cur = lines
                if (cur == null) {
                    if (todo.isEmpty()) break
                    val (da, db) = todo.removeAt(0)
                    lines = cellLines(ca + da, cb + db); lineIdx = 0
                    if (lines == null) cellsDone++
                    continue
                }
                var k = 0
                while (lineIdx < cur.size && k < 200) { readLine(cur[lineIdx]); lineIdx++; k++ }
                if (lineIdx >= cur.size) { lines = null; cellsDone++ }
            }
            val readNow = kotlin.js.Date.now() - t0
            ms += readNow
            if (todo.isNotEmpty() || lines != null) return false
            // Assembling the network takes ~30 ms on a PC (100+ on the phone): give it a frame of its own
            // instead of adding it to the frame that read the last slice.
            if (readNow > 2.0) return false
            if (nodes.isNotEmpty() && ways.isNotEmpty()) {
                val tN = kotlin.js.Date.now()
                result = RoadNetwork(nodes, ways, areas, rails)
                NavHost.log("nav: offline map ${ways.size} roads, ${areas.size} areas, ${ms.toInt()} ms reading, network ${(kotlin.js.Date.now() - tN).toInt()} ms")
            }
            return true
        }

        /** What is read so far, as its own network (copies: reading goes on into the same lists). */
        fun partial(): RoadNetwork? =
            if (nodes.isEmpty() || ways.isEmpty()) null else RoadNetwork(ArrayList(nodes), ArrayList(ways), ArrayList(areas), ArrayList(rails))

        private fun cellLines(a: Int, b: Int): List<String>? {
            if (!ready) return null
            val e = index.get("$a,$b") as Entry? ?: return null
            return NavHost.readChunk(parts[e.part], e.offset, e.length, compressed)?.split('\n')
        }

        // Coordinate runs ("lat,lon lat,lon ..." as 1e-6 degrees, delta-coded after the first) are parsed with
        // a hand-rolled scanner: split + substring + toInt per number was most of the time a map cell took to
        // read (a third of a second on a PC per cell, three on the phone, all inside frames).
        private var cLat = 0; private var cLon = 0
        /** Reads one signed integer from [s] starting at [from]; stops at [stop]; returns the index after it. */
        private fun scanInt(s: String, from: Int, stop: Char): Int {
            var i = from; var neg = false; var v = 0
            if (i < s.length && s[i] == '-') { neg = true; i++ }
            while (i < s.length) { val c = s[i]; if (c == stop) break; v = v * 10 + (c.code - 48); i++ }
            scanVal = if (neg) -v else v
            return i
        }
        private var scanVal = 0
        /** Calls [each] with the absolute lat/lon (1e-6 deg) of every coordinate from [from] on; returns their count. */
        private inline fun coords(line: String, from: Int, each: (Int, Int) -> Unit): Int {
            var i = from; var k = 0
            val n = line.length
            while (i < n) {
                if (line[i] == ' ') { i++; continue }
                i = scanInt(line, i, ','); val a = scanVal
                i = scanInt(line, i + 1, ' '); val b = scanVal
                if (k == 0) { cLat = a; cLon = b } else { cLat += a; cLon += b }
                each(cLat, cLon); k++
            }
            return k
        }
        /** Index just after the [n]th space of [line] (0 if none). */
        private fun afterSpaces(line: String, n: Int): Int {
            var i = 0; var c = 0
            while (c < n) { i = line.indexOf(' ', i); if (i < 0) return line.length; i++; c++ }
            return i
        }
        private fun readLine(line: String) {
            run {
                if (line.length < 4) return
                if (line[0] == 'W') {
                    val bar = line.indexOf('|')
                    val head = line.substring(0, bar).split(' ', limit = 7)
                    val key = "w" + head[1]
                    if (seen.has(key) as Boolean) return
                    seen.add(key)
                    val ids = ArrayList<Int>()
                    coords(line, bar + 1) { la, lo ->
                        val nk = "$la,$lo"
                        var ni = nodeIdx.get(nk)
                        if (ni == undefined) { ni = nodes.size; nodeIdx.set(nk, ni); nodes += LatLng(la / 1e6, lo / 1e6) }
                        ids += ni as Int
                    }
                    if (ids.size >= 2) ways += Way.make(head[2], head[3].toInt(), head[4].toInt(), head[5] == "1",
                        head.getOrElse(6) { "" }, ids.toIntArray())
                } else if (line[0] == 'A' && !roadsOnly) {
                    val f = line.split(' ', limit = 4)
                    val key = "a" + f[1]
                    if (seen.has(key) as Boolean) return
                    seen.add(key)
                    val from = afterSpaces(line, 3)
                    var n = 0; for (q in from until line.length) if (line[q] == ',') n++
                    val lat = DoubleArray(n); val lon = DoubleArray(n); var k = 0
                    coords(line, from) { la, lo -> if (k < n) { lat[k] = la / 1e6; lon[k] = lo / 1e6; k++ } }
                    areas += MapArea(f[2].toInt(), lat, lon)
                } else if ((line[0] == 'R' || line[0] == 'L') && !roadsOnly) {
                    // R = railway, L = waterway line (same fields: id kind layer coords)
                    val f = line.split(' ')
                    val key = line[0].toString() + f[1]
                    if (seen.has(key) as Boolean) return
                    seen.add(key)
                    val n = f.size - 4
                    val lat = DoubleArray(n); val lon = DoubleArray(n)
                    var la = 0; var lo = 0
                    for (k in 0 until n) {
                        val c = f[k + 4]; val comma = c.indexOf(',')
                        val a = c.substring(0, comma).toInt(); val b = c.substring(comma + 1).toInt()
                        if (k == 0) { la = a; lo = b } else { la += a; lo += b }
                        lat[k] = la / 1e6; lon[k] = lo / 1e6
                    }
                    if (n >= 2) rails += app.pillion.nav.map.MapLine(f[2].toInt(), f[3].toInt(), lat, lon)
                }
            }
        }
    }
}
