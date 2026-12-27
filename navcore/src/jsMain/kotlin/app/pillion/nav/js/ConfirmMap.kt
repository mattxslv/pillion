@file:OptIn(ExperimentalJsExport::class)

package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.map.MapArea
import app.pillion.nav.map.RoadClass
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.render.DashTheme
import app.pillion.nav.render.TextAlign
import org.khronos.webgl.Float64Array
import org.khronos.webgl.get
import org.khronos.webgl.set
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The iPhone's destination-confirmation map (docs/CONFIRM_SCREEN.md): our own OpenStreetMap data (offline map
 * pack around the destination, else the network the dash is using) drawn north-up at PHONE resolution, with
 * the destination, numbered candidates, source disagreements, the property outline, the arrival point and
 * entrances, the final-approach route and road names. No MapKit, no tile servers.
 *
 * Camera = Web Mercator at a fractional [zoom] with 256-px tiles in LOGICAL pixels, the view centre in the
 * middle of the canvas. The Swift host uses the same formula to turn touches into coordinates (pan, pinch,
 * manual pin), so the two never disagree:
 *   worldPx = 256 * 2^zoom;  x = (lon + 180) / 360 * worldPx;  y = (1 - ln(tan φ + sec φ) / π) / 2 * worldPx
 *   screen = (x - xCentre + w / 2, y - yCentre + h / 2)
 *
 * The roads are drawn by this small north-up painter rather than DashRenderer: DashRenderer's camera is a
 * smoothed, heading-up riding camera whose exact projection the host cannot reproduce, and the phone needs a
 * pixel-exact one for touches. Colours are the dash's DashTheme, so the look matches.
 *
 * Cost: per-network caches (node positions in world units, way / area bounding boxes) are built once; a
 * frame only projects what is on screen, skips buildings below zoom 15.5 and small streets when zoomed out.
 * Reading a new map area is sliced (about [loadBudgetMs] per call); the frame reports `loading` so the host
 * asks again shortly instead of blocking the dash, which shares the engine queue.
 */
class ConfirmMap {
    /** Dark colours (the phone is in dark mode). */
    var dark = false
    /** Longest a single call may spend reading offline map cells, ms. */
    var loadBudgetMs = 35.0

    private var canvas: JsCanvas? = null

    // ---- map data
    private var net: RoadNetwork? = null
    private var netSource = "none"
    private var netCentreLat = 0.0
    private var netCentreLon = 0.0
    private var netRing = 0
    private var cache: NetCache? = null
    private var loader: OfflineMap.Loader? = null
    private var loaderLat = 0.0
    private var loaderLon = 0.0
    private var loaderRing = 0
    private var pendingNet: RoadNetwork? = null
    private var pendingLat = 0.0
    private var pendingLon = 0.0
    private var pendingRing = 0
    private var pendingRoadsOnly = false
    private var loaderRoadsOnly = false
    private var netRoadsOnly = false

    /** Per-network precomputation: everything in "world units" (Web Mercator, 0..1), independent of zoom. */
    private class NetCache(val net: RoadNetwork) {
        val nx = Float64Array(net.nodes.size)
        val ny = Float64Array(net.nodes.size)
        val wayBox = Float64Array(net.ways.size * 4)
        val areaX = ArrayList<DoubleArray>(net.areas.size)
        val areaY = ArrayList<DoubleArray>(net.areas.size)
        val areaBox = Float64Array(net.areas.size * 4)
        val lineX = ArrayList<DoubleArray>(net.lines.size)
        val lineY = ArrayList<DoubleArray>(net.lines.size)
        /** Way indices by drawing rank (low first). */
        val order: IntArray

        init {
            for (i in net.nodes.indices) { val p = net.nodes[i]; nx[i] = wx(p.lon); ny[i] = wy(p.lat) }
            for ((i, w) in net.ways.withIndex()) {
                var x0 = 9.0; var y0 = 9.0; var x1 = -9.0; var y1 = -9.0
                for (n in w.nodes) { val x = nx[n]; val y = ny[n]; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
                wayBox[4 * i] = x0; wayBox[4 * i + 1] = y0; wayBox[4 * i + 2] = x1; wayBox[4 * i + 3] = y1
            }
            for ((i, a) in net.areas.withIndex()) {
                val xs = DoubleArray(a.lat.size) { wx(a.lon[it]) }; val ys = DoubleArray(a.lat.size) { wy(a.lat[it]) }
                areaX += xs; areaY += ys
                var x0 = 9.0; var y0 = 9.0; var x1 = -9.0; var y1 = -9.0
                for (k in xs.indices) { x0 = min(x0, xs[k]); x1 = max(x1, xs[k]); y0 = min(y0, ys[k]); y1 = max(y1, ys[k]) }
                areaBox[4 * i] = x0; areaBox[4 * i + 1] = y0; areaBox[4 * i + 2] = x1; areaBox[4 * i + 3] = y1
            }
            for (l in net.lines) { lineX += DoubleArray(l.lat.size) { wx(l.lon[it]) }; lineY += DoubleArray(l.lat.size) { wy(l.lat[it]) } }
            order = net.ways.indices.sortedBy { net.ways[it].roadClass.drawRank * 10 + net.ways[it].level }.toIntArray()
        }
    }

    // ---- camera of the current frame
    private var scale = 1.0      // world units -> logical px
    private var ox = 0.0         // world x at screen x = 0
    private var oy = 0.0
    private var vw = 0f
    private var vh = 0f
    private fun sx(worldX: Double) = ((worldX - ox) * scale).toFloat()
    private fun sy(worldY: Double) = ((worldY - oy) * scale).toFloat()
    private fun sx(p: LatLng) = sx(wx(p.lon))
    private fun sy(p: LatLng) = sy(wy(p.lat))

    private var bufX = FloatArray(4096)
    private var bufY = FloatArray(4096)
    private fun ensureBuf(n: Int) { if (bufX.size < n) { var s = bufX.size; while (s < n) s *= 2; bufX = FloatArray(s); bufY = FloatArray(s) } }

    private val hits = ArrayList<String>()

    /**
     * Draws one confirmation-map frame into the host canvas and returns a JSON status (see the class doc and
     * docs/CONFIRM_SCREEN.md): {ok, loading, data, zoom, lat, lon, hits:[{k, id, x, y}], ms}.
     * [infoJson] = PhoneNav.destinationInfo() (the contract JSON; the older {state,label,...} form works too,
     * using [fallbackTarget]). [route] = the route being offered or ridden (its last part is drawn).
     */
    fun frame(
        nowMs: Double, width: Int, height: Int, centerLat: Double, centerLon: Double, zoomIn: Double,
        infoJson: String, route: List<LatLng>?, rider: LatLng?, fallbackNet: RoadNetwork?,
        fallbackTarget: LatLng?, fallbackName: String,
    ): String {
        val t0 = kotlin.js.Date.now()
        val c = canvas?.takeIf { it.width == width && it.height == height } ?: JsCanvas(width, height).also { canvas = it }
        val t = if (dark) DashTheme.NIGHT else DashTheme.DAY
        val info: dynamic = parse(ConfirmDemo.info.ifEmpty { infoJson })
        val cands = candidates(info, fallbackTarget, fallbackName)
        val selId: String? = (info?.selected as? String) ?: cands.singleOrNull()?.id
        val sel = cands.firstOrNull { it.id == selId }
        val zoom = if (zoomIn.isNaN()) 17.0 else zoomIn.coerceIn(3.0, 20.5)
        // NaN centre = "on the destination" (the host's first frame before it knows where that is).
        val focus = sel ?: cands.firstOrNull()
        val cLat = if (centerLat.isNaN() || centerLon.isNaN()) focus?.lat ?: rider?.lat ?: 14.6 else centerLat
        val cLon = if (centerLat.isNaN() || centerLon.isNaN()) focus?.lon ?: rider?.lon ?: 121.0 else centerLon
        val centre = LatLng(cLat.coerceIn(-85.0, 85.0), ((cLon + 540.0) % 360.0) - 180.0)
        scale = 256.0 * 2.0.pow(zoom)
        vw = width.toFloat(); vh = height.toFloat()
        ox = wx(centre.lon) - vw / 2.0 / scale
        oy = wy(centre.lat) - vh / 2.0 / scale
        hits.clear()
        visibleCount = 0

        // Zoomed out (our offline cells only cover ~4 km around the centre) or where there is no offline map:
        // a plain background map from tiles (the same Esri canvas basemap the dash uses for its overview), our
        // own roads on top from zoom 14 (2026-12-27 rider report: "zoomed out it doesn't show the map").
        val offlineHere = OfflineMap.ready && OfflineMap.covers(centre)
        val useTiles = zoom < OWN_DATA_ZOOM || !offlineHere
        val drawOwn = zoom >= OWN_DATA_ZOOM
        val loadingData = if (drawOwn) ensureData(centre, zoom, fallbackNet) else false

        c.resetClip()
        c.fillRect(0f, 0f, vw, vh, t.mapBg)
        val tilesLoading = if (useTiles) drawBaseTiles(c, zoom, nowMs, if (dark) BASE_NIGHT else BASE_DAY) else false
        val loading = loadingData || tilesLoading
        val cc = cache?.takeIf { drawOwn }
        if (cc != null) {
            drawAreas(c, t, cc, zoom)
            drawLines(c, t, cc, zoom)
        }
        sel?.let { drawProperty(c, t, it, cc) }
        if (cc != null) drawRoads(c, t, cc, zoom)
        (route ?: demoRoute(info))?.let { drawRoute(c, t, it, info) }
        if (useTiles && zoom < 15.0) drawBaseTiles(c, zoom, nowMs, if (dark) REF_NIGHT else REF_DAY)   // place names
        if (cc != null && zoom >= 14.5) drawLabels(c, t, cc, zoom)
        sel?.let { drawAlternatives(c, t, it) }
        drawArrival(c, t, info?.arrival, sel)
        // Candidates: the others first (numbered), the chosen one last (on top).
        for ((i, cd) in cands.withIndex()) if (cd !== sel) drawNumbered(c, t, cd, i + 1, cands.size > 1)
        sel?.let { drawDestinationPin(c, t, it, cands.indexOf(it) + 1, cands.size > 1) }
        rider?.let { drawRider(c, t, it) }
        if (!useTiles && (cc == null || visibleCount == 0) && !loading) noMapCard(c, t)
        c.text("© OpenStreetMap contributors" + (if (useTiles) " · © Esri" else ""), vw - insetX - 6f, vh - insetY - 5f, 9f, if (dark) 0xCCFFFFFF.toInt() else 0xAA000000.toInt(), false, TextAlign.RIGHT)
        c.flush()

        val ms = kotlin.js.Date.now() - t0
        return "{\"ok\":1,\"loading\":${if (loading) 1 else 0},\"data\":\"$netSource\",\"zoom\":$zoom," +
            "\"lat\":${centre.lat},\"lon\":${centre.lon},\"ms\":${ms.toInt()},\"hits\":[${hits.joinToString(",")}]}"
    }

    // ------------------------------------------------------------------ data

    /** Keeps [net] covering the view: offline pack cells around the centre (sliced reading), else the dash's map. */
    private fun ensureData(centre: LatLng, zoom: Double, fallbackNet: RoadNetwork?): Boolean {
        // Zoomed out: a wider area, roads only (buildings / land use are not drawn there anyway, and a 5 x 5-cell
        // network with areas took ~250 ms to assemble on a PC).
        val ring = if (zoom < 15.0) 2 else 1
        val roadsOnly = ring == 2
        // A finished read: its caches are built in a call of their own (then the next call draws), so no single
        // call does reading + assembling + caching + drawing (~250 ms in jitless node, more on the phone).
        pendingNet?.let { r ->
            pendingNet = null
            setNet(r, "offline")
            netCentreLat = pendingLat; netCentreLon = pendingLon; netRing = pendingRing; netRoadsOnly = pendingRoadsOnly
            return true
        }
        if (OfflineMap.ready && OfflineMap.covers(centre)) {
            val cell = 0.01
            val needNew = netSource != "offline" ||
                abs(centre.lat - netCentreLat) > cell * (netRing - 0.1) || abs(centre.lon - netCentreLon) > cell * (netRing - 0.1) ||
                ring > netRing || (netRoadsOnly && !roadsOnly)
            if (needNew) {
                val l = loader?.takeIf {
                    abs(centre.lat - loaderLat) <= cell * (loaderRing - 0.1) && abs(centre.lon - loaderLon) <= cell * (loaderRing - 0.1) &&
                        loaderRing >= ring && (!loaderRoadsOnly || roadsOnly)
                } ?: OfflineMap.Loader(centre, ring, roadsOnly = roadsOnly).also {
                    loader = it; loaderLat = centre.lat; loaderLon = centre.lon; loaderRing = ring; loaderRoadsOnly = roadsOnly
                }
                l.sliceMs = 12.0
                val t0 = kotlin.js.Date.now()
                var done = false
                while (true) {
                    // Reading cells is sliced; assembling the network (after the last cell) starts a call of its own.
                    if (l.cellsDone >= l.cellCount && kotlin.js.Date.now() - t0 > 1.0) break
                    if (l.step()) { done = true; break }
                    if (kotlin.js.Date.now() - t0 >= loadBudgetMs) break
                }
                if (done) {
                    loader = null
                    val r = l.result
                    if (r != null) {
                        pendingNet = r
                        // Centre of the centre cell, which is what the loader read around.
                        pendingLat = (floor(loaderLat / cell) + 0.5) * cell; pendingLon = (floor(loaderLon / cell) + 0.5) * cell
                        pendingRing = loaderRing; pendingRoadsOnly = loaderRoadsOnly
                        return true
                    }
                } else return true
            } else return false
        }
        if (netSource != "offline" || !(OfflineMap.ready && OfflineMap.covers(centre))) {
            if (fallbackNet != null && net !== fallbackNet && (netSource != "offline" || !covers(net, centre))) setNet(fallbackNet, "dash")
        }
        return false
    }

    private fun covers(n: RoadNetwork?, p: LatLng): Boolean {
        val cc = cache ?: return false
        if (n == null || cc.net !== n) return false
        val x = wx(p.lon); val y = wy(p.lat)
        var x0 = 9.0; var y0 = 9.0; var x1 = -9.0; var y1 = -9.0
        for (i in 0 until n.nodes.size) { x0 = min(x0, cc.nx[i]); x1 = max(x1, cc.nx[i]); y0 = min(y0, cc.ny[i]); y1 = max(y1, cc.ny[i]) }
        return x in x0..x1 && y in y0..y1
    }

    private fun setNet(n: RoadNetwork, source: String) {
        if (net === n) return
        net = n; netSource = source
        val tC = kotlin.js.Date.now()
        cache = NetCache(n)
        NavHost.log("nav: confirm map $source: ${n.ways.size} roads, ${n.areas.size} areas, cache ${(kotlin.js.Date.now() - tC).toInt()} ms")
    }

    // ------------------------------------------------------------------ base map

    private fun visible(box: Float64Array, i: Int, pad: Double): Boolean {
        val x0 = (box[4 * i] - ox) * scale; val x1 = (box[4 * i + 2] - ox) * scale
        val y0 = (box[4 * i + 1] - oy) * scale; val y1 = (box[4 * i + 3] - oy) * scale
        return x1 >= -pad && x0 <= vw + pad && y1 >= -pad && y0 <= vh + pad
    }
    private fun boxPx(box: Float64Array, i: Int): Double = max(box[4 * i + 2] - box[4 * i], box[4 * i + 3] - box[4 * i + 1]) * scale

    private fun areaColor(t: DashTheme, kind: Int): Int? = when (kind) {
        MapArea.BUILDING -> t.building
        MapArea.PARK -> t.park
        MapArea.WATER -> t.water
        MapArea.PLAZA -> t.plaza
        MapArea.PARKING -> t.parking
        MapArea.RESIDENTIAL, MapArea.COMMERCIAL, MapArea.INDUSTRIAL, MapArea.CAMPUS -> t.landuse.getOrNull(kind - MapArea.RESIDENTIAL)
        MapArea.WOOD -> t.wood
        MapArea.GRASS, MapArea.PITCH, MapArea.CEMETERY, MapArea.SCRUB -> t.nature.getOrNull(kind - MapArea.GRASS)
        else -> null
    }
    /** Land use first, then nature / water, then squares and car parks, buildings last. */
    private fun areaPass(kind: Int): Int = when (kind) {
        MapArea.RESIDENTIAL, MapArea.COMMERCIAL, MapArea.INDUSTRIAL, MapArea.CAMPUS -> 0
        MapArea.BUILDING -> 3
        MapArea.PLAZA, MapArea.PARKING -> 2
        else -> 1
    }

    private fun drawAreas(c: JsCanvas, t: DashTheme, cc: NetCache, zoom: Double) {
        val areas = cc.net.areas
        for (pass in 0..3) {
            if (pass == 3 && zoom < 15.5) break
            for (i in areas.indices) {
                val a = areas[i]
                if (areaPass(a.kind) != pass) continue
                if (!visible(cc.areaBox, i, 2.0) || boxPx(cc.areaBox, i) < 2.5) continue
                val col = areaColor(t, a.kind) ?: continue
                val xs = cc.areaX[i]; val ys = cc.areaY[i]
                ensureBuf(xs.size + 1)
                for (k in xs.indices) { bufX[k] = sx(xs[k]); bufY[k] = sy(ys[k]) }
                c.fillPolygon(bufX, bufY, xs.size, col)
                if (pass == 3 && zoom >= 17.0 && xs.size >= 3) {
                    bufX[xs.size] = bufX[0]; bufY[xs.size] = bufY[0]
                    c.polyline(bufX, bufY, xs.size + 1, 0.6f, darker(col, 0.12f))
                }
            }
        }
    }

    private fun drawLines(c: JsCanvas, t: DashTheme, cc: NetCache, zoom: Double) {
        for ((i, l) in cc.net.lines.withIndex()) {
            val xs = cc.lineX[i]; val ys = cc.lineY[i]
            ensureBuf(xs.size)
            var any = false
            for (k in xs.indices) { bufX[k] = sx(xs[k]); bufY[k] = sy(ys[k]); if (bufX[k] in -50f..vw + 50f && bufY[k] in -50f..vh + 50f) any = true }
            if (!any) continue
            when (l.kind) {
                2 -> c.polyline(bufX, bufY, xs.size, if (zoom >= 16) 4f else 2.5f, t.water)
                3 -> if (zoom >= 15.5) c.polyline(bufX, bufY, xs.size, 1.5f, t.water)
                else -> if (zoom >= 14.5) c.polyline(bufX, bufY, xs.size, 1.5f, if (dark) 0xFF6D7F94.toInt() else 0xFFA0A7B0.toInt())
            }
        }
    }

    /** Road width in logical px for a class at this zoom (roughly the openstreetmap.org look at phone size). */
    private fun roadWidth(rc: RoadClass, zoom: Double): Float {
        val base = when (rc) {
            RoadClass.MOTORWAY, RoadClass.TRUNK -> 9.0
            RoadClass.PRIMARY -> 8.0
            RoadClass.SECONDARY -> 7.0
            RoadClass.TERTIARY -> 6.0
            RoadClass.LINK -> 5.0
            RoadClass.RESIDENTIAL, RoadClass.UNCLASSIFIED, RoadClass.LIVING -> 5.0
            RoadClass.SERVICE -> 3.0
            RoadClass.PATH -> 1.6
        }
        // Width doubles per zoom level above 17 (true scale), shrinks below 16.
        val f = when {
            zoom >= 17 -> 2.0.pow(min(zoom - 17, 2.0)) * 1.0
            zoom >= 15 -> 0.55 + (zoom - 15) * 0.225
            else -> 0.4 + (zoom - 13).coerceAtLeast(0.0) * 0.075
        }
        return (base * f).toFloat().coerceAtLeast(if (rc == RoadClass.PATH) 1f else 1.2f)
    }

    private fun minZoomFor(rc: RoadClass): Double = when (rc) {
        RoadClass.PATH -> 16.0
        RoadClass.SERVICE -> 15.0
        RoadClass.RESIDENTIAL, RoadClass.UNCLASSIFIED, RoadClass.LIVING -> 13.5
        else -> 0.0
    }

    private var visibleWays = IntArray(0)
    private var visibleCount = 0

    private fun drawRoads(c: JsCanvas, t: DashTheme, cc: NetCache, zoom: Double) {
        val ways = cc.net.ways
        if (visibleWays.size < ways.size) visibleWays = IntArray(ways.size)
        visibleCount = 0
        for (i in cc.order) {
            val w = ways[i]
            if (zoom < minZoomFor(w.roadClass)) continue
            if (!visible(cc.wayBox, i, 20.0)) continue
            visibleWays[visibleCount++] = i
        }
        // Casings, then fills, so junctions read cleanly.
        for (pass in 0..1) {
            for (k in 0 until visibleCount) {
                val i = visibleWays[k]
                val w = ways[i]
                val n = w.nodes.size
                ensureBuf(n)
                for (j in 0 until n) { val nd = w.nodes[j]; bufX[j] = sx(cc.nx[nd]); bufY[j] = sy(cc.ny[nd]) }
                val wd = roadWidth(w.roadClass, zoom)
                if (pass == 0) {
                    if (w.roadClass != RoadClass.PATH) c.polyline(bufX, bufY, n, wd + if (wd > 3f) 2f else 1.2f, t.casing(w.roadClass))
                } else {
                    val fill = if (dark) t.roadFill(w.roadClass) else when {
                        // Day: white streets, grey-blue main roads (readable at phone size, like the OSM website).
                        w.roadClass.drawRank >= 5 -> t.roadFill(w.roadClass)
                        w.roadClass == RoadClass.PATH -> t.roadPath
                        else -> 0xFFFFFFFF.toInt()
                    }
                    c.polyline(bufX, bufY, n, wd, fill)
                }
            }
        }
    }

    // ------------------------------------------------------------------ labels

    private class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
        fun hits(o: Box) = x0 < o.x1 && o.x0 < x1 && y0 < o.y1 && o.y0 < y1
    }

    private fun drawLabels(c: JsCanvas, t: DashTheme, cc: NetCache, zoom: Double) {
        val ways = cc.net.ways
        val placed = ArrayList<Box>()
        val namesAt = HashMap<String, MutableList<Pair<Float, Float>>>()
        val size = if (zoom >= 17.5) 12f else 11f
        // Biggest roads get first pick of the space.
        val idx = (0 until visibleCount).map { visibleWays[it] }.filter { ways[it].name.isNotBlank() && ways[it].roadClass != RoadClass.PATH }
            .sortedByDescending { ways[it].roadClass.drawRank }
        var count = 0
        for (i in idx) {
            if (count >= 30) break
            val w = ways[i]
            val label = w.name.trim()
            val tw = c.textWidth(label, size, false)
            // Longest straight-ish run of the way on screen (consecutive segments turning < ~20 degrees, all
            // on screen), labelled at its middle along the line through its ends.
            val n = w.nodes.size
            var bestLen = 0f; var bx0 = 0f; var by0 = 0f; var bx1 = 0f; var by1 = 0f
            var runLen = 0f; var rx0 = 0f; var ry0 = 0f; var lastAng = 0f; var inRun = false
            for (j in 0 until n - 1) {
                val a = w.nodes[j]; val b = w.nodes[j + 1]
                val x0 = sx(cc.nx[a]); val y0 = sy(cc.ny[a]); val x1 = sx(cc.nx[b]); val y1 = sy(cc.ny[b])
                val lx = insetX + 16f; val ly = insetY + 16f; val hx = vw - insetX - 16f; val hy = vh - insetY - 16f
                val onScreen = x0 in lx..hx && y0 in ly..hy && x1 in lx..hx && y1 in ly..hy
                val len = hypot(x1 - x0, y1 - y0)
                if (len < 0.5f) continue
                val sa = atan2(y1 - y0, x1 - x0)
                var turn = abs(sa - lastAng); if (turn > PI) turn = (2 * PI).toFloat() - turn
                if (!onScreen) { inRun = false; continue }
                if (!inRun || turn > 0.35f) { inRun = true; runLen = 0f; rx0 = x0; ry0 = y0 }
                runLen += len; lastAng = sa
                // The chord (not the path length) has to hold the text.
                val chord = hypot(x1 - rx0, y1 - ry0)
                if (chord > bestLen && chord > runLen * 0.9f) { bestLen = chord; bx0 = rx0; by0 = ry0; bx1 = x1; by1 = y1 }
            }
            if (bestLen < tw + 16f) continue
            val mx = (bx0 + bx1) / 2; val my = (by0 + by1) / 2
            var ang = atan2(by1 - by0, bx1 - bx0)
            if (ang > PI / 2) ang -= PI.toFloat() else if (ang < -PI / 2) ang += PI.toFloat()
            // Same name close by (a dual carriageway, the next block): skip.
            val near = namesAt[label]
            if (near != null && near.any { hypot(it.first - mx, it.second - my) < 180f }) continue
            val hw = (abs(cos(ang)) * tw / 2 + abs(sin(ang)) * size / 2).toFloat() + 3f
            val hh = (abs(sin(ang)) * tw / 2 + abs(cos(ang)) * size / 2).toFloat() + 3f
            val box = Box(mx - hw, my - hh, mx + hw, my + hh)
            if (placed.any { it.hits(box) }) continue
            placed += box
            namesAt.getOrPut(label) { ArrayList() } += mx to my
            c.textHalo(label, mx, my, size, t.label, w.roadClass.drawRank >= 5, ang.toFloat(), t.labelHalo or (0xFF shl 24))
            count++
        }
    }

    // ------------------------------------------------------------------ destination layers

    private class Cand(val id: String, val lat: Double, val lon: Double, val name: String, val raw: dynamic)

    private fun candidates(info: dynamic, fallback: LatLng?, fallbackName: String): List<Cand> {
        val out = ArrayList<Cand>()
        val arr = info?.candidates
        if (arr != null && jsTypeOf(arr) == "object" && arr.length != undefined) {
            for (i in 0 until (arr.length as Int)) {
                val o = arr[i]
                val lat = num(o.lat) ?: continue; val lon = num(o.lon) ?: continue
                out += Cand((o.id as? String) ?: "c${i + 1}", lat, lon, (o.name as? String) ?: "", o)
            }
        }
        if (out.isEmpty() && fallback != null) out += Cand("dest", fallback.lat, fallback.lon, fallbackName, null)
        return out
    }

    /** The building / site outline: from the candidate's `property.outline` / `property.rings` when present,
     *  else (the candidate has a `property` but no outline) the smallest site or building under the point. */
    private fun drawProperty(c: JsCanvas, t: DashTheme, cd: Cand, cc: NetCache?) {
        val prop = cd.raw?.property ?: return
        if (prop == null) return
        val rings = ArrayList<List<LatLng>>()
        fun ring(r: dynamic) {
            if (r == null || r.length == undefined) return
            val pts = ArrayList<LatLng>()
            for (k in 0 until (r.length as Int)) {
                val p = r[k]
                val la = num(p[0]) ?: num(p.lat) ?: continue; val lo = num(p[1]) ?: num(p.lon) ?: continue
                pts += LatLng(la, lo)
            }
            if (pts.size >= 3) rings += pts
        }
        if (prop.outline != null) ring(prop.outline)
        if (prop.rings != null && prop.rings.length != undefined) for (k in 0 until (prop.rings.length as Int)) ring(prop.rings[k])
        // The contract's property is {osm, inside, distanceM}: the outline itself comes from the landmark pack
        // (the same LandmarkPack / PositionCheck data that judged it), looked up by its OSM ref.
        if (rings.isEmpty()) (prop.osm as? String)?.let { ref -> rings += landmarkOutline(ref, cd.lat, cd.lon) }
        var guessed = false
        if (rings.isEmpty() && cc != null) {
            areaUnder(cc, cd.lat, cd.lon)?.let { rings += it; guessed = true }
        }
        val fill = (t.route and 0x00FFFFFF) or (if (guessed) 0x14000000 else 0x22000000)
        val stroke = (t.route and 0x00FFFFFF) or (if (guessed) 0x99000000.toInt() else 0xDD000000.toInt())
        for (r in rings) {
            ensureBuf(r.size + 1)
            for (k in r.indices) { bufX[k] = sx(r[k]); bufY[k] = sy(r[k]) }
            c.fillPolygon(bufX, bufY, r.size, fill)
            bufX[r.size] = bufX[0]; bufY[r.size] = bufY[0]
            if (guessed) dashed(c, bufX, bufY, r.size + 1, 2f, stroke, 6f, 4f)
            else c.polyline(bufX, bufY, r.size + 1, 2.5f, stroke)
        }
    }

    private val outlineCache = HashMap<String, List<List<LatLng>>>()

    /** Outer rings of landmark [ref] ("way/…", "relation/…") from the landmark pack; empty when not on the phone. */
    private fun landmarkOutline(ref: String, lat: Double, lon: Double): List<List<LatLng>> {
        if (!outlineCache.containsKey(ref) && !LandmarkPack.available()) return emptyList()   // not cached: the pack may come later
        return outlineCache.getOrPut(ref) { readOutline(ref, lat, lon) }
    }

    private fun readOutline(ref: String, lat: Double, lon: Double): List<List<LatLng>> {
        return try {
            val lm = LandmarkPack.index(listOf(LatLng(lat, lon))).landmarks.firstOrNull { it.ref == ref && it.hasOutline }
                ?: return emptyList()
            lm.rings.filter { it.outer && it.lat.size >= 3 }.map { r -> r.lat.indices.map { LatLng(r.lat[it], r.lon[it]) } }
        } catch (e: Throwable) { NavHost.log("nav: confirm map outline $ref: ${e.message}"); emptyList() }
    }

    /** Smallest site (commercial / campus / car park / square) or building polygon containing the point. */
    private fun areaUnder(cc: NetCache, lat: Double, lon: Double): List<LatLng>? {
        val x = wx(lon); val y = wy(lat)
        var best = -1; var bestSize = Double.MAX_VALUE
        for ((i, a) in cc.net.areas.withIndex()) {
            if (a.kind !in SITE_KINDS) continue
            val b = cc.areaBox
            if (x < b[4 * i] || x > b[4 * i + 2] || y < b[4 * i + 1] || y > b[4 * i + 3]) continue
            val size = (b[4 * i + 2] - b[4 * i]) * (b[4 * i + 3] - b[4 * i + 1])
            if (size >= bestSize) continue
            if (inside(cc.areaX[i], cc.areaY[i], x, y)) { best = i; bestSize = size }
        }
        if (best < 0) return null
        val a = cc.net.areas[best]
        return a.lat.indices.map { LatLng(a.lat[it], a.lon[it]) }
    }

    private fun inside(xs: DoubleArray, ys: DoubleArray, x: Double, y: Double): Boolean {
        var inside = false
        var j = xs.size - 1
        for (i in xs.indices) {
            if ((ys[i] > y) != (ys[j] > y) && x < (xs[j] - xs[i]) * (y - ys[i]) / (ys[j] - ys[i]) + xs[i]) inside = !inside
            j = i
        }
        return inside
    }

    private fun drawRoute(c: JsCanvas, t: DashTheme, pts: List<LatLng>, info: dynamic) {
        if (pts.size < 2) return
        ensureBuf(pts.size)
        for (k in pts.indices) { bufX[k] = sx(pts[k]); bufY[k] = sy(pts[k]) }
        c.polyline(bufX, bufY, pts.size, 8f, t.routeCasing)
        c.polyline(bufX, bufY, pts.size, 5.5f, t.route)
        // Route end -> arrival point -> destination: dotted walk / ride-in.
        val end = pts.last()
        val arr = info?.arrival
        val aLat = num(arr?.lat); val aLon = num(arr?.lon)
        if (aLat != null && aLon != null) {
            val d = hypot(sx(end) - sx(wx(aLon)), sy(end) - sy(wy(aLat)))
            if (d > 6f) dashed(c, floatArrayOf(sx(end), sx(wx(aLon))), floatArrayOf(sy(end), sy(wy(aLat))), 2, 3f, t.route, 4f, 5f)
        }
    }

    /** Where other credible sources put the same place: hollow orange markers, dashed to the chosen point. */
    private fun drawAlternatives(c: JsCanvas, t: DashTheme, cd: Cand) {
        val alts = cd.raw?.alternatives ?: return
        if (alts == null || alts.length == undefined) return
        val px = sx(wx(cd.lon)); val py = sy(wy(cd.lat))
        for (k in 0 until (alts.length as Int)) {
            val a = alts[k]
            val la = num(a.lat) ?: continue; val lo = num(a.lon) ?: continue
            val ax = sx(wx(lo)); val ay = sy(wy(la))
            dashed(c, floatArrayOf(px, ax), floatArrayOf(py, ay), 2, 2.5f, 0xFFE37400.toInt(), 7f, 5f)
            c.fillCircle(ax, ay, 13f, 0xFFFFFFFF.toInt())
            c.strokeCircle(ax, ay, 11f, 3f, 0xFFE37400.toInt())
            c.text("?", ax, ay + 5f, 14f, 0xFFE37400.toInt(), true, TextAlign.CENTER)
            val src = (a.src as? String)?.let { srcName(it) } ?: ""
            if (src.isNotEmpty()) c.textHalo(src, ax, ay + 24f, 11f, 0xFFB35C00.toInt(), true, 0f, 0xF0FFFFFF.toInt())
            hit("alt", k.toString(), ax, ay)
        }
    }

    private fun drawArrival(c: JsCanvas, t: DashTheme, arr: dynamic, sel: Cand?) {
        if (arr == null) return
        val aLat = num(arr.lat); val aLon = num(arr.lon)
        val ents = arr.entrances
        var atEntrance = false
        if (ents != null && ents.length != undefined) {
            for (k in 0 until (ents.length as Int)) {
                val e = ents[k]
                val la = num(e.lat) ?: continue; val lo = num(e.lon) ?: continue
                val ex = sx(wx(lo)); val ey = sy(wy(la))
                val chosen = aLat != null && aLon != null && abs(la - aLat) < 2e-5 && abs(lo - aLon) < 2e-5
                if (chosen) atEntrance = true
                c.fillRoundRect(ex - 9f, ey - 9f, 18f, 18f, 5f, if (chosen) 0xFF137333.toInt() else 0xFFFFFFFF.toInt())
                c.fillRoundRect(ex - 7f, ey - 7f, 14f, 14f, 4f, if (chosen) 0xFF137333.toInt() else 0xFF5F6368.toInt())
                c.text("${k + 1}", ex, ey + 4.5f, 11f, 0xFFFFFFFF.toInt(), true, TextAlign.CENTER)
                hit("ent", (e.id as? String) ?: "e${k + 1}", ex, ey)
            }
        }
        if (aLat == null || aLon == null) return
        val x = sx(wx(aLon)); val y = sy(wy(aLat))
        hit("arrival", "arrival", x, y)
        // The chosen entrance already shows it (green); the destination point itself needs no second marker.
        if (atEntrance && !((arr.type as? String) ?: "").contains("parking")) return
        if (sel != null && abs(sel.lat - aLat) < 1e-6 && abs(sel.lon - aLon) < 1e-6) return
        c.fillCircle(x, y, 13f, 0xFFFFFFFF.toInt())
        c.fillCircle(x, y, 11f, 0xFF137333.toInt())
        val type = (arr.type as? String) ?: ""
        if (type.contains("parking")) c.text("P", x, y + 5f, 14f, 0xFFFFFFFF.toInt(), true, TextAlign.CENTER)
        else c.fillPolygon(floatArrayOf(x - 4f, x + 6f, x - 4f), floatArrayOf(y - 6f, y, y + 6f), 3, 0xFFFFFFFF.toInt())   // "ride in here"

    }

    private fun drawNumbered(c: JsCanvas, t: DashTheme, cd: Cand, n: Int, numbered: Boolean) {
        val x = sx(wx(cd.lon)); val y = sy(wy(cd.lat))
        c.fillCircle(x, y + 1.5f, 14f, 0x33000000)
        c.fillCircle(x, y, 13f, 0xFFFFFFFF.toInt())
        c.fillCircle(x, y, 11f, 0xFF5F6368.toInt())
        c.text(if (numbered) "$n" else "", x, y + 4.5f, 12f, 0xFFFFFFFF.toInt(), true, TextAlign.CENTER)
        hit("cand", cd.id, x, y)
    }

    private fun drawDestinationPin(c: JsCanvas, t: DashTheme, cd: Cand, n: Int, numbered: Boolean) {
        val x = sx(wx(cd.lon)); val y = sy(wy(cd.lat))
        val red = 0xFFD93025.toInt()
        // Teardrop pin whose tip is the point.
        c.fillCircle(x, y, 4f, 0x55000000)
        val hx = floatArrayOf(x - 9f, x + 9f, x); val hy = floatArrayOf(y - 26f, y - 26f, y)
        c.fillPolygon(hx, hy, 3, 0xFFA50E0E.toInt())
        c.fillCircle(x, y - 30f, 14f, 0xFFA50E0E.toInt())
        c.fillCircle(x, y - 30f, 12.5f, red)
        if (numbered) c.text("$n", x, y - 25.5f, 13f, 0xFFFFFFFF.toInt(), true, TextAlign.CENTER)
        else c.fillCircle(x, y - 30f, 5f, 0xFFFFFFFF.toInt())
        hit("cand", cd.id, x, y - 20f)
    }

    private fun drawRider(c: JsCanvas, t: DashTheme, p: LatLng) {
        val x = sx(p); val y = sy(p)
        if (x < -20 || y < -20 || x > vw + 20 || y > vh + 20) return
        c.fillCircle(x, y, 14f, 0x331A73E8)
        c.fillCircle(x, y, 8f, 0xFFFFFFFF.toInt())
        c.fillCircle(x, y, 6f, 0xFF1A73E8.toInt())
    }

    /** Demo / screenshot only: `_demoRoute` [[lat, lon], ...] in the ConfirmDemo JSON stands in for the route. */
    private fun demoRoute(info: dynamic): List<LatLng>? {
        if (ConfirmDemo.info.isEmpty()) return null
        val r = info?._demoRoute ?: return null
        if (r.length == undefined) return null
        val out = ArrayList<LatLng>()
        for (k in 0 until (r.length as Int)) { val la = num(r[k][0]) ?: continue; val lo = num(r[k][1]) ?: continue; out += LatLng(la, lo) }
        return out.takeIf { it.size >= 2 }
    }

    /**
     * Hidden margin of the picture on each side (logical px): the host renders larger than its view so a pinch
     * or drag shows map instead of blank edges until the next picture. Attribution and cards stay inside it.
     */
    var insetX = 0f
    var insetY = 0f

    private var tileKey = ""
    private var tileUntil = 0.0

    /**
     * Web-Mercator tiles under / over the map ([url] with {z}/{y}/{x}). Returns true for ~2 s after the visible
     * tile set changed, so the host draws again while they arrive (the host loads tiles asynchronously).
     */
    private fun drawBaseTiles(c: JsCanvas, zoom: Double, nowMs: Double, url: String): Boolean {
        val zt = floor(zoom + 0.35).toInt().coerceIn(3, 16)           // the canvas basemap stops at 16
        val n = 1 shl zt
        val k = (scale / (256.0 * n)).toFloat()                       // screen px per tile px
        val tx0 = floor(ox * n).toInt().coerceAtLeast(0)
        val tx1 = floor((ox + vw / scale) * n).toInt().coerceAtMost(n - 1)
        val ty0 = floor(oy * n).toInt().coerceAtLeast(0)
        val ty1 = floor((oy + vh / scale) * n).toInt().coerceAtMost(n - 1)
        if ((tx1 - tx0 + 1) * (ty1 - ty0 + 1) > 120) return false
        for (ty in ty0..ty1) for (tx in tx0..tx1) {
            val e = ((tx.toDouble() / n - ox) * scale).toFloat()
            val f = ((ty.toDouble() / n - oy) * scale).toFloat()
            val u = url.replace("{z}", zt.toString()).replace("{y}", ty.toString()).replace("{x}", tx.toString())
            c.tile(u, -0.6f, -0.6f, 256.6f, -0.6f, -0.6f, 256.6f, k, 0f, 0f, k, e, f, quad = true)
        }
        val key = "$url|$zt|$tx0|$ty0|$tx1|$ty1"
        if (key != tileKey) { tileKey = key; tileUntil = nowMs + 2000.0 }
        return nowMs < tileUntil
    }

    private fun noMapCard(c: JsCanvas, t: DashTheme) {
        val msg = "No map here yet"
        val sub = if (OfflineMap.ready) "This area is outside the offline map" else "Download the offline map in Settings"
        val w = max(c.textWidth(msg, 15f, true), c.textWidth(sub, 12f, false)) + 28f
        val x = (vw - w) / 2; val y = 56f + insetY   // below the app's verification pill
        c.fillRoundRect(x, y, w, 46f, 12f, if (dark) 0xE6202124.toInt() else 0xF2FFFFFF.toInt())
        c.text(msg, vw / 2, y + 20f, 15f, if (dark) 0xFFFFFFFF.toInt() else 0xFF202124.toInt(), true, TextAlign.CENTER)
        c.text(sub, vw / 2, y + 37f, 12f, if (dark) 0xFFBDC1C6.toInt() else 0xFF5F6368.toInt(), false, TextAlign.CENTER)
    }

    // ------------------------------------------------------------------ helpers

    private fun hit(kind: String, id: String, x: Float, y: Float) {
        if (x < -30 || y < -30 || x > vw + 30 || y > vh + 30) return
        hits += "{\"k\":\"$kind\",\"id\":${JSON.stringify(id)},\"x\":${r1(x)},\"y\":${r1(y)}}"
    }
    private fun r1(v: Float) = (v * 10).toInt() / 10.0

    private fun dashed(c: JsCanvas, xs: FloatArray, ys: FloatArray, n: Int, width: Float, color: Int, on: Float, off: Float) {
        val sxs = FloatArray(2); val sys = FloatArray(2)
        var carry = 0f; var drawing = true
        for (k in 0 until n - 1) {
            val x0 = xs[k]; val y0 = ys[k]; val dx = xs[k + 1] - x0; val dy = ys[k + 1] - y0
            val len = sqrt(dx * dx + dy * dy)
            if (len < 0.01f) continue
            var pos = 0f
            var segs = 0
            while (pos < len && segs < 400) {
                val step = min((if (drawing) on else off) - carry, len - pos)
                if (drawing) {
                    sxs[0] = x0 + dx * pos / len; sys[0] = y0 + dy * pos / len
                    sxs[1] = x0 + dx * (pos + step) / len; sys[1] = y0 + dy * (pos + step) / len
                    c.polyline(sxs, sys, 2, width, color)
                }
                pos += step; carry += step; segs++
                if (carry >= (if (drawing) on else off) - 0.001f) { carry = 0f; drawing = !drawing }
            }
        }
    }

    private fun darker(col: Int, k: Float): Int {
        fun ch(s: Int) = (((col shr s) and 0xff) * (1 - k)).toInt().coerceIn(0, 255)
        return (col and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun srcName(s: String) = when (s) {
        "overture" -> "Overture"; "osm" -> "OpenStreetMap"; "nominatim" -> "Nominatim"; "photon" -> "Photon"
        "wikidata" -> "Wikidata"; "personal" -> "Your saved place"; else -> s
    }

    companion object {
        private val SITE_KINDS = setOf(MapArea.BUILDING, MapArea.COMMERCIAL, MapArea.CAMPUS, MapArea.PARKING, MapArea.PLAZA)
        /** From this zoom our own (offline / downloaded) roads are drawn; below it only the tile basemap. */
        private const val OWN_DATA_ZOOM = 14.0
        // Same Esri canvas basemap as DashRenderer.baseUrlDay / baseUrlNight / refUrl* (dash overview).
        private const val BASE_DAY = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Light_Gray_Base/MapServer/tile/{z}/{y}/{x}"
        private const val BASE_NIGHT = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}"
        private const val REF_DAY = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Light_Gray_Reference/MapServer/tile/{z}/{y}/{x}"
        private const val REF_NIGHT = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Reference/MapServer/tile/{z}/{y}/{x}"
        /** Web Mercator x in world units (0..1). */
        fun wx(lon: Double) = (lon + 180.0) / 360.0
        /** Web Mercator y in world units (0..1, north at 0). */
        fun wy(lat: Double): Double {
            val r = lat.coerceIn(-85.0511, 85.0511) * PI / 180.0
            return (1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0
        }
        private fun parse(s: String): dynamic = try { if (s.isBlank()) null else JSON.parse<dynamic>(s) } catch (e: Throwable) { null }
        private fun num(v: dynamic): Double? {
            if (v == null || v == undefined) return null
            if (jsTypeOf(v) != "number") return null
            val d = v as Double
            return if (d.isNaN()) null else d
        }
    }
}

/**
 * DEBUG / screenshot aid: a destinationInfo JSON the confirmation map draws instead of PhoneNav's own
 * (the app's `-WaypointDemoConfirm` launch argument and tools/phonejs/confirm_render.js). "" = off.
 */
object ConfirmDemo { var info = "" }

/** Sets [ConfirmDemo.info] from the host (`navcore.app.pillion.nav.js.confirmSetDemoInfo`). */
@JsExport
fun confirmSetDemoInfo(json: String) { ConfirmDemo.info = json }
