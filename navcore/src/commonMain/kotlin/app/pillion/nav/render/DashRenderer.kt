package app.pillion.nav.render

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LocalProjection
import app.pillion.nav.geo.XY
import app.pillion.nav.guidance.NavState
import app.pillion.nav.guidance.NavStatus
import app.pillion.nav.link.NavInfoPayloads
import app.pillion.nav.map.MapArea
import app.pillion.nav.map.MapLine
import app.pillion.nav.map.RoadClass
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.map.Way
import app.pillion.nav.route.Maneuver
import app.pillion.nav.route.ManeuverType
import app.pillion.nav.route.Route
import app.pillion.nav.geo.LatLng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Strings that depend on the platform clock/locale, formatted by the caller. */
data class RenderClock(val clock: String, val eta: String)

/**
 * Draws the native navigation UI for the Yamaha TFT viewport (480×234 on the NMAX/XMAX CCU,
 * 480×240 on MT-class). Layout is designed for the panel, not scaled from a phone:
 *
 * ```
 * ┌──────────── 164 ─────────┬───────────── map (heading-up) ─────────────┐
 * │  big maneuver arrow      │ [status banner when GPS lost / rerouting]  │
 * │  350 m                   │                 route + next-turn arrow    │
 * │  EDSA                    │                      ▲ rider               │
 * │  then ↱ 1.2 km           │                                            │
 * ├──────────────────────────┤ 32 km/h                            14:05   │
 * │ 14:32 · 4.2 km · 12 min  │                                            │
 * └──────────────────────────┴────────────────────────────────────────────┘
 * ```
 * Pure function of (state, network, theme, clock) → pixels, so it is deterministic for visual tests.
 */
/**
 * [eager] = false: the heavy indices (boxes, draw order, spatial grids, label chains) are NOT built here but in
 * slices by [prepare], so swapping in a new map area never stalls a frame; [ready] says when it can draw.
 */
class DashRenderer(private val network: RoadNetwork?, eager: Boolean = true) {
    private val proj: LocalProjection? = network?.projection
    /** Node coordinates as one flat [x0, y0, x1, y1, ...] array: the road-projection loop reads this, not List<XY>. */
    private val nodeXY: DoubleArray = DoubleArray((network?.xy?.size ?: 0) * 2).also { f ->
        network?.xy?.forEachIndexed { i, p -> f[2 * i] = p.x; f[2 * i + 1] = p.y }
    }
    private var wayBoxes: Array<FloatArray> = emptyArray()      // plain arrays: no range-checked List.get in the frame loops
    private fun wayBox(w: Way): FloatArray {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (n in w.nodes) {
            val px = nodeXY[2 * n].toFloat(); val py = nodeXY[2 * n + 1].toFloat()
            x0 = min(x0, px); y0 = min(y0, py); x1 = max(x1, px); y1 = max(y1, py)
        }
        return floatArrayOf(x0, y0, x1, y1)
    }
    // Background shapes (buildings, parks, water): bounding boxes in map metres for culling (cheap: from the
    // lat/lon extremes), and the projected outline computed only the first time a shape is drawn, so swapping
    // in a new area with tens of thousands of buildings does not stall a frame.
    private val areaXY = arrayOfNulls<FloatArray>(network?.areas?.size ?: 0)
    private var areaBoxes: Array<FloatArray> = emptyArray()
    private fun areaBox(a: MapArea): FloatArray {
        var la0 = Double.MAX_VALUE; var la1 = -Double.MAX_VALUE; var lo0 = Double.MAX_VALUE; var lo1 = -Double.MAX_VALUE
        for (k in a.lat.indices) { la0 = min(la0, a.lat[k]); la1 = max(la1, a.lat[k]); lo0 = min(lo0, a.lon[k]); lo1 = max(lo1, a.lon[k]) }
        val p0 = network!!.projection.toXY(LatLng(la0, lo0)); val p1 = network.projection.toXY(LatLng(la1, lo1))
        return floatArrayOf(p0.x.toFloat(), p0.y.toFloat(), p1.x.toFloat(), p1.y.toFloat())
    }
    private fun areaOutline(i: Int): FloatArray = areaXY[i] ?: run {
        val a = network!!.areas[i]
        FloatArray(a.lat.size * 2).also { f ->
            for (k in a.lat.indices) { val p = network.projection.toXY(LatLng(a.lat[k], a.lon[k])); f[2 * k] = p.x.toFloat(); f[2 * k + 1] = p.y.toFloat() }
            areaXY[i] = f
        }
    }
    // Railways (above ground only), projected once: [x0, y0, x1, y1, …] and their boxes for culling.
    /**
     * Small rings of service roads / footpaths (driveway and turnaround loops under flyovers, round stations,
     * platform outlines): drawn as roads they look like a grey capsule outline lying on the street. A ring is
     * one closed way, or several service/path ways that join only each other end to end (every node of the
     * group has exactly two of them), under 800 m in all. Found once per map area, for every such loop.
     */
    private val ringWay: BooleanArray by lazy {
        val net = network ?: return@lazy BooleanArray(0)
        val out = BooleanArray(net.ways.size)
        fun small(rc: RoadClass) = rc == RoadClass.SERVICE || rc == RoadClass.PATH
        val deg = HashMap<Int, Int>()
        val ends = HashMap<Int, MutableList<Int>>()
        for ((i, w) in net.ways.withIndex()) {
            if (!small(w.roadClass) || w.nodes.size < 2) continue
            val a = w.nodes[0]; val b = w.nodes[w.nodes.size - 1]
            if (a == b) {
                var len = 0.0
                for (k in 0 until w.nodes.size - 1) { val p = net.xy[w.nodes[k]]; val q = net.xy[w.nodes[k + 1]]; len += hypot(q.x - p.x, q.y - p.y) }
                if (w.nodes.size > 3 && len < 800) out[i] = true
                continue
            }
            deg[a] = (deg[a] ?: 0) + 1; deg[b] = (deg[b] ?: 0) + 1
            ends.getOrPut(a) { ArrayList() }.add(i); ends.getOrPut(b) { ArrayList() }.add(i)
        }
        // Middle nodes of other roads joining a candidate also count (a loop that a street runs into is not
        // a ring of its own only if that street attaches at its *ends*, which is what [ends] tracks).
        val seen = BooleanArray(net.ways.size)
        for ((i, w) in net.ways.withIndex()) {
            if (seen[i] || out[i] || !small(w.roadClass) || w.nodes.size < 2 || w.nodes[0] == w.nodes[w.nodes.size - 1]) continue
            // Walk the group of small ways joined end to end.
            val group = ArrayList<Int>(); val stack = ArrayList<Int>(); stack += i; seen[i] = true
            var ring = true; var len = 0.0
            while (stack.isNotEmpty() && group.size < 40) {
                val g = stack.removeAt(stack.size - 1); group += g
                val gw = net.ways[g]
                for (k in 0 until gw.nodes.size - 1) { val p = net.xy[gw.nodes[k]]; val q = net.xy[gw.nodes[k + 1]]; len += hypot(q.x - p.x, q.y - p.y) }
                for (e in intArrayOf(gw.nodes[0], gw.nodes[gw.nodes.size - 1])) {
                    if (deg[e] != 2) ring = false
                    for (o in ends[e] ?: emptyList()) if (!seen[o]) { seen[o] = true; stack += o }
                }
            }
            if (ring && group.size >= 2 && stack.isEmpty() && len < 800) for (g in group) out[g] = true
        }
        out
    }

    private val railXY: List<FloatArray> = network?.lines?.filter { it.kind < 2 && it.layer >= 0 }?.map { l ->
        FloatArray(l.lat.size * 2).also { f ->
            for (k in l.lat.indices) { val p = network.projection.toXY(LatLng(l.lat[k], l.lon[k])); f[2 * k] = p.x.toFloat(); f[2 * k + 1] = p.y.toFloat() }
        }
    } ?: emptyList()
    private val railBoxes: List<FloatArray> = railXY.map { f ->
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (k in 0 until f.size / 2) { x0 = min(x0, f[2 * k]); x1 = max(x1, f[2 * k]); y0 = min(y0, f[2 * k + 1]); y1 = max(y1, f[2 * k + 1]) }
        floatArrayOf(x0, y0, x1, y1)
    }
    // Creeks, esteros and rivers mapped as lines (blue, under the roads), projected once, with their boxes.
    private val waterLines: List<MapLine> = network?.lines?.filter { it.kind >= 2 } ?: emptyList()
    private val waterXY: List<FloatArray> = waterLines.map { l ->
        FloatArray(l.lat.size * 2).also { f ->
            for (k in l.lat.indices) { val p = network!!.projection.toXY(LatLng(l.lat[k], l.lon[k])); f[2 * k] = p.x.toFloat(); f[2 * k + 1] = p.y.toFloat() }
        }
    }
    private val waterBoxes: List<FloatArray> = waterXY.map { f ->
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (k in 0 until f.size / 2) { x0 = min(x0, f[2 * k]); x1 = max(x1, f[2 * k]); y0 = min(y0, f[2 * k + 1]); y1 = max(y1, f[2 * k + 1]) }
        floatArrayOf(x0, y0, x1, y1)
    }
    // Land use under everything, then parks / woods / water / other greens, squares and car parks (they sit
    // inside parks), buildings on top. Within a layer the bigger areas first, like openstreetmap.org, so a
    // pitch or a pond inside a park stays visible.
    private var areaOrder: List<Int> = emptyList()
    private var drawOrder: List<Int> = emptyList()
    private fun sortAreas(): List<Int> {
        val net = network ?: return emptyList()
        // Layer, then size descending, packed into one double per area WITH its index in the low bits, so a
        // plain primitive sort (native, fast) does it: 2 bits layer | 24 bits size | 21 bits index < 2^53.
        // (sortedBy with a comparator on 20k boxed items took ~40 ms on a PC, 150+ on the phone, in one frame.)
        val n = net.areas.size
        val key = DoubleArray(n)
        val maxQ = (1 shl 24) - 1
        for (i in 0 until n) {
            val layer = when (net.areas[i].kind) {
                in MapArea.RESIDENTIAL..MapArea.CAMPUS -> 0; MapArea.PLAZA, MapArea.PARKING -> 2; MapArea.BUILDING -> 3; else -> 1
            }
            val b = areaBoxes[i]
            val size = (b[2] - b[0]).toDouble() * (b[3] - b[1])                 // m² (map units)
            val q = maxQ - min(maxQ.toDouble(), size * 0.25).toInt()             // 4 m² steps, biggest first
            key[i] = (layer.toDouble() * 16777216.0 + q) * 2097152.0 + i
        }
        key.sort()
        return List(n) { (key[it] % 2097152.0).toInt() }
    }
    /** Ways by draw rank (counting sort; ranks are a handful of small ints, -2..7). */
    private fun sortWays(): List<Int> {
        val net = network ?: return emptyList()
        val off = 2; val maxR = 7 + off
        val cnt = IntArray(maxR + 2)
        for (w in net.ways) cnt[(w.roadClass.drawRank + off).coerceIn(0, maxR) + 1]++
        for (r in 1..maxR + 1) cnt[r] += cnt[r - 1]
        val out = IntArray(net.ways.size)
        for (i in net.ways.indices) { val r = (net.ways[i].roadClass.drawRank + off).coerceIn(0, maxR); out[cnt[r]++] = i }
        return out.asList()
    }

    // ---------------------------------------------------------------- spatial grid
    // A frame only visits the shapes and roads in the grid cells it can see. The loaded offline map has tens of
    // thousands of buildings; testing every box every frame was a large part of the phone's frame time.
    /** Cells of [cell] m holding item RANKS (positions in a draw-order list), each cell's ranks ascending. */
    private class Grid(val x0: Float, val y0: Float, val cell: Float, val w: Int, val h: Int, val start: IntArray, val items: IntArray) {
        /**
         * Appends the ranks of the items whose box touches the query box to [out] from [from] (each at most once:
         * [stamp] per rank, [mark] = this query). Returns the new count. Caller sorts.
         */
        fun collect(qx0: Float, qy0: Float, qx1: Float, qy1: Float, stamp: IntArray, mark: Int, out: IntArray, from: Int): Int {
            val cx0 = max(0, floor((qx0 - x0) / cell).toInt()); val cx1 = min(w - 1, floor((qx1 - x0) / cell).toInt())
            val cy0 = max(0, floor((qy0 - y0) / cell).toInt()); val cy1 = min(h - 1, floor((qy1 - y0) / cell).toInt())
            var n = from
            for (cy in cy0..cy1) for (cx in cx0..cx1) {
                val c = cy * w + cx
                for (q in start[c] until start[c + 1]) {
                    val r = items[q]
                    if (stamp[r] == mark) continue
                    stamp[r] = mark
                    if (n < out.size) out[n++] = r
                }
            }
            return n
        }
    }
    /** Built with a counting sort on flat int arrays: this runs when a map opens, inside a frame, on a phone without JIT. */
    private fun buildGrid(boxes: Array<FloatArray>, order: List<Int>, keep: (Int) -> Boolean): Grid? {
        if (order.isEmpty()) return null
        val n = order.size
        val kept = BooleanArray(n)
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        var any = false
        for (rank in 0 until n) {
            val i = order[rank]
            if (!keep(i)) continue
            kept[rank] = true
            val b = boxes[i]; x0 = min(x0, b[0]); y0 = min(y0, b[1]); x1 = max(x1, b[2]); y1 = max(y1, b[3]); any = true
        }
        if (!any) return null
        var cell = 200f
        while (((x1 - x0) / cell + 1) * ((y1 - y0) / cell + 1) > 60000) cell *= 2   // huge corridors: coarser cells
        val w = floor((x1 - x0) / cell).toInt() + 1; val h = floor((y1 - y0) / cell).toInt() + 1
        // Cell range of every kept item, once (4 ints each), then count, prefix-sum, fill.
        val cr = IntArray(n * 4)
        val start = IntArray(w * h + 1)
        for (rank in 0 until n) {
            if (!kept[rank]) continue
            val b = boxes[order[rank]]
            val cx0 = floor((b[0] - x0) / cell).toInt(); val cx1 = min(w - 1, floor((b[2] - x0) / cell).toInt())
            val cy0 = floor((b[1] - y0) / cell).toInt(); val cy1 = min(h - 1, floor((b[3] - y0) / cell).toInt())
            cr[rank * 4] = cx0; cr[rank * 4 + 1] = cx1; cr[rank * 4 + 2] = cy0; cr[rank * 4 + 3] = cy1
            for (cy in cy0..cy1) for (cx in cx0..cx1) start[cy * w + cx + 1]++
        }
        for (c in 1..w * h) start[c] += start[c - 1]
        val fill = start.copyOf(w * h)
        val items = IntArray(start[w * h])
        for (rank in 0 until n) {
            if (!kept[rank]) continue
            for (cy in cr[rank * 4 + 2]..cr[rank * 4 + 3]) for (cx in cr[rank * 4]..cr[rank * 4 + 1]) { val c = cy * w + cx; items[fill[c]++] = rank }
        }
        return Grid(x0, y0, cell, w, h, start, items)
    }
    private var areaGrid: Grid? = null
    /** Main roads (drawn to the horizon in 3D) and the rest (only near the rider in 3D), looked up separately. */
    private var wayGridMajor: Grid? = null
    private var wayGridMinor: Grid? = null
    private var areaStamp = IntArray(0)
    private var wayStamp = IntArray(0)
    private var rankBuf = IntArray(0)
    private var stampMark = 0

    private var cachedRoute: Route? = null
    private var cachedRouteXY: List<XY> = emptyList()
    private var routePX = FloatArray(0); private var routePY = FloatArray(0)
    private val bufX = FloatArray(4096)
    private val bufY = FloatArray(4096)
    // Per-frame cache of the projected points of the visible roads (each road is drawn twice: edge, then
    // fill), so every point is projected once. Grown as needed; wayOff / wayCnt index it per visible road.
    private var wayPX = FloatArray(1 shl 15)
    private var wayPY = FloatArray(1 shl 15)
    private var wayOff = IntArray(256)
    private var wayCnt = IntArray(256)
    /** 3D: road is beyond [nearR] (drawn without edges, thinned harder). */
    private var wayFar = BooleanArray(256)

    // ---------------------------------------------------------------- view options

    /** Manual zoom steps (+ = closer), -3..3. Zooming out past -3 enters [overview]. */
    var zoomStep = 0
        set(v) { field = v.coerceIn(-3, 3) }
    /** Route overview: the rest of the route ahead, north-up. */
    var overview = false
    /** Satellite imagery under the map (tiles drawn by the host; see [tileUrl]). */
    var satellite = false
    /** Map detail: 2 = everything, 1 = no alleys / service roads / footpaths, 0 = also no buildings. Less detail
     *  = smaller JPEG frames = more frames per second over Bluetooth (PhoneNav steers it by the measured rate). */
    var detail = 2
    /** JPEG-light style (smaller frames = more frames per second), 0 = off. 1 = softer road edges, 2 = also
     *  lower-contrast buildings, 3 = also no edges on thin side streets. Dark outlines round every road and
     *  building are the sharp edges a JPEG spends most of its bytes on. */
    var lite = 0
    /** Clear style for the dash's small JPEG: no building / land-use / car-park fills (flat ground, so the
     *  frame's bytes go to roads and names), darker roads, bigger darker names, thicker thin streets.
     *  Off since 2026-12-28: the owner wants the dash to look exactly like the phone map (same colours, normal
     *  road widths). Frames are a little bigger; the automatic detail / JPEG-light steering still applies. */
    var clear = false
    private fun roadInk(col: Int, night: Boolean) = if (clear && !night) blend(col, 0xFF56708F.toInt(), 0.35f) else col
    /** [a] mixed towards [b] by [k] (0..1), alpha of [a] kept. */
    private fun blend(a: Int, b: Int, k: Float): Int {
        fun ch(s: Int) = (((a shr s) and 0xff) * (1 - k) + ((b shr s) and 0xff) * k + 0.5f).toInt().coerceIn(0, 255)
        return (a and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    /** Last frame's view, for map-accuracy tools: rider x, y (px), metres per px, heading (°), tilt (0..1). */
    var viewInfo = DoubleArray(0); private set
    /** 3-D "look ahead" camera: the map is tilted so you see much further up the road. */
    var tilt = false
    /**
     * Height of the dash's own dark road bar over the bottom of our picture (NMAX 006-B3952: y 186-234, drawn
     * by the dash on top of the frame and not removable). Our cards, badge and labels stay above it.
     */
    var dashBarH = 48f
    /** Small one-way arrows along one-way streets (off by default). */
    var showOneWay = true
    /** Esri World Imagery (no key; attribution shown). {z}/{y}/{x} are substituted. */
    var tileUrl = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    /** Plain background map for zoomed-out views (Esri Canvas, matches day/night), and its place-name layer. */
    var baseUrlDay = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Light_Gray_Base/MapServer/tile/{z}/{y}/{x}"
    var baseUrlNight = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}"
    var refUrlDay = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Light_Gray_Reference/MapServer/tile/{z}/{y}/{x}"
    var refUrlNight = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Reference/MapServer/tile/{z}/{y}/{x}"

    private var toast = ""
    // Popups and the spinner run on a real clock: the map clock restarts when a new session begins.
    private val clock0 = kotlin.time.TimeSource.Monotonic.markNow()

    // ---------------------------------------------------------------- staged index build
    /** Index build stage 0..8 (8 = ready); for slice timing logs. */
    var stage = 0; private set
    private var cursor = 0
    private val wayBoxList = ArrayList<FloatArray>()
    private val areaBoxList = ArrayList<FloatArray>()
    /** True once every index is built (always true for an eager renderer). */
    val ready: Boolean get() = stage >= 8
    /**
     * Builds the indices for about [budgetMs] (a slice per frame on the phone), returns [ready]. A new map area
     * has tens of thousands of shapes; built in one go this took 0.2-0.3 s on a PC and 1-2 s on the phone
     * (one frozen frame every time the rider crossed into the next map cell).
     */
    fun prepare(budgetMs: Double = Double.MAX_VALUE): Boolean {
        val net = network
        if (net == null) { stage = 8; return true }
        val t0 = clock0.elapsedNow().inWholeMicroseconds
        fun over() = (clock0.elapsedNow().inWholeMicroseconds - t0) / 1000.0 >= budgetMs
        while (stage < 8) {
            when (stage) {
                0 -> { while (cursor < net.ways.size) { wayBoxList.add(wayBox(net.ways[cursor])); cursor++; if ((cursor and 1023) == 0 && over()) return false }
                       wayBoxes = wayBoxList.toTypedArray(); cursor = 0; stage = 1 }
                1 -> { while (cursor < net.areas.size) { areaBoxList.add(areaBox(net.areas[cursor])); cursor++; if ((cursor and 2047) == 0 && over()) return false }
                       areaBoxes = areaBoxList.toTypedArray(); cursor = 0; stage = 2 }
                2 -> { areaOrder = sortAreas(); stage = 3 }
                3 -> { drawOrder = sortWays()
                       areaStamp = IntArray(areaOrder.size); wayStamp = IntArray(drawOrder.size); rankBuf = IntArray(max(areaOrder.size, drawOrder.size)); stage = 4 }
                4 -> { areaGrid = buildGrid(areaBoxes, areaOrder) { true }; stage = 5 }
                5 -> { wayGridMajor = buildGrid(wayBoxes, drawOrder) { net.ways[it].roadClass.drawRank >= 3 }; stage = 6 }
                6 -> { wayGridMinor = buildGrid(wayBoxes, drawOrder) { net.ways[it].roadClass.drawRank < 3 }; stage = 7 }
                7 -> { streetClass.size; streetChains.size; stage = 8 }       // label indices (lazy) forced here, not in a frame
            }
            if (stage < 8 && over()) return false
        }
        return true
    }
    private fun wallMs() = clock0.elapsedNow().inWholeMilliseconds
    private var toastUntil = 0L
    /** While set, a "working on it" card with a spinner is shown (search / routing). */
    var busyText: String? = null
    var busySub: String = ""

    fun zoomIn() {
        if (overview) { overview = false; zoomStep = -ZOOM_STEPS } else if (zoomStep < ZOOM_STEPS) zoomStep++
        showToast(zoomLabel(), kind = ToastKind.ZOOM)
    }
    fun zoomOut() {
        if (!overview && zoomStep > -ZOOM_STEPS) zoomStep--
        showToast(zoomLabel(), kind = ToastKind.ZOOM)
    }
    fun toggleOverview() { overview = !overview; showToast(zoomLabel(), kind = ToastKind.ZOOM) }
    fun toggleSatellite() { satellite = !satellite }
    fun toggleTilt() { tilt = !tilt; if (tilt) overview = false }
    /** One button for the bike: 2D map → 3D map → 3D satellite → 2D satellite → … */
    fun cycleView() {
        when {
            !satellite && !tilt -> tilt = true
            !satellite && tilt -> satellite = true
            satellite && tilt -> tilt = false
            else -> satellite = false
        }
        overview = false
    }
    private fun viewLabel() = (if (satellite) "Satellite" else "Map") + (if (tilt) " · 3D look ahead" else " · 2D")
    enum class ToastKind { INFO, ZOOM, VIEW, ERROR }
    /** Map data credit (ODbL) + script build: a small line in the bottom-right corner, not a pill over the road. */
    private var credit = ""
    private var creditUntil = 0L
    fun showCredit(s: String, ms: Long) { credit = s; creditUntil = wallMs() + ms }
    private fun drawCredit(c: DashCanvas, t: DashTheme) {
        if (credit.isEmpty() || wallMs() > creditUntil) return
        val a = ((creditUntil - wallMs()) / 400f).coerceIn(0f, 1f)
        val col = ((if (t.name == "night") 0xFFFFFFFF.toInt() else 0xFF3C4043.toInt()) and 0x00FFFFFF) or ((0xD0 * a).toInt() shl 24)
        val halo = (t.mapBg and 0x00FFFFFF) or ((0xC0 * a).toInt() shl 24)
        val y = c.height - dashBarH - 6f
        val tw = c.textWidth(credit, 9f, false)
        c.textHalo(credit, c.width - 8f - tw / 2, y - 9f * 0.35f, 9f, col, false, 0f, halo)
    }
    private var toastKind = ToastKind.INFO
    private var toastStart = 0L
    fun showToast(s: String, ms: Long = 1800, kind: ToastKind = ToastKind.INFO) {
        // Keep it on screen without re-animating when the same kind updates (e.g. pressing zoom repeatedly).
        if (!(toastKind == kind && wallMs() < toastUntil)) toastStart = wallMs()
        toast = s; toastKind = kind; toastUntil = wallMs() + ms
    }
    /** Show which view is active (2D/3D, map/satellite). */
    fun showViewToast() = showToast(viewLabel(), kind = ToastKind.VIEW)
    private fun zoomLabel() = if (overview) "Route overview" else when {
        zoomStep > 0 -> "Zoom +$zoomStep"
        zoomStep < 0 -> "Zoom −${-zoomStep}"
        else -> "Auto zoom"
    }

    // ---------------------------------------------------------------- camera

    /** What the map shows this frame (navigation or route preview). */
    private class Scene(
        val pos: LatLng?, val riderHeading: Double, val lost: Boolean, val speedMps: Double,
        val routes: List<Route>, val selected: Int, val along: Double,
        val next: Maneuver?, val distToNext: Double, val status: NavStatus,
        val street: String, val timeMs: Long, val preview: Boolean,
    )

    // Eased camera: world centre = rider + offset; heading, scale and screen anchor glide.
    private var camHeading = Double.NaN
    private var camMpp = Double.NaN
    private var camOffX = 0.0
    private var camOffY = 0.0
    private var camAnchorY = Float.NaN
    private var camAnchorX = Float.NaN
    private var camTilt = 0.0           // 0 = flat 2D, 1 = full look-ahead tilt
    /** Screen area covered by the top-left card (overview fitting avoids it): right, bottom. */
    private var cardRight = 0f
    private var cardBottom = 0f
    /** Left edge of that card (the turn card sits top-right, clear of the dash's +/- buttons on the left). */
    private var cardLeft = 0f
    /** Manual zoom: [ZOOM_STEPS] steps either side of auto zoom (step 0). Metres per pixel of each step, closest
     *  first; zoomed out it stops at 2.5 m/px (further out the small dash showed nothing readable). */
    private val ZOOM_STEPS = 3
    private val ZOOM_MPP = doubleArrayOf(0.7, 0.9, 1.15, 0.0, 1.75, 2.1, 2.5)
    private val turnCardW = 150f
    private var camT = 0L

    // Auto zoom, after the Mapbox Navigation SDK following camera (FollowingFrameOptions), sized for a 480 x 234 dash:
    //  - cruising: show the road ahead for the next ~11 s at the current (smoothed) speed, at least 80 m, at most 420 m;
    //  - a turn inside that look-ahead: frame the route from the rider to the turn plus 60 m after it (Mapbox frames
    //    100 m after a maneuver; less here, the screen is small), coalescing a second turn within 150 m of it, so the
    //    map zooms out to show the coming turn and then in as the rider gets close;
    //  - never closer than 0.72 m/px (street detail) nor further than 3.2 m/px (roads stay readable);
    //  - no zoom change while the rider is turning; small changes (< 8 %) are ignored; zooming in is quicker than out.
    private var speedEma = Double.NaN
    /** Live map: the road you are on, shown as a label above the dash's bar ("" = none). */
    var freeRoad = ""
    /** No turn card (the next turn is in the dash's bar instead, PhoneNav "barMode" = "turn"). */
    var hideTurnCard = false
    /** Small road-name pill above the dash's bar while guiding (off). */
    var showRoadPill = false
    /** Close to a fork / ramp / flyover (closer zoom allowed there). */
    private var junctionClose = false
    private var zoomHold = Double.NaN

    private fun followMpp(sc: Scene, projection: LocalProjection, me: XY, upPx: Double, downPx: Double, halfW: Double, dt: Double): Double {
        val v = sc.speedMps.coerceIn(0.0, 40.0)
        speedEma = if (speedEma.isNaN()) v else speedEma + (v - speedEma) * (1 - exp(-dt / 2.0))
        val lookAhead = (speedEma * 11.0).coerceIn(80.0, 420.0)
        var target = lookAhead / upPx
        val route = sc.routes.getOrNull(sc.selected)
        val next = sc.next
        if (route != null && next != null && sc.distToNext <= lookAhead * 1.4 &&
            next.type != ManeuverType.CONTINUE && next.type != ManeuverType.DEPART) {
            val pl = route.polyline
            val junction = next.levelHint != null || next.type == ManeuverType.KEEP_LEFT || next.type == ManeuverType.KEEP_RIGHT ||
                next.type == ManeuverType.EXIT_LEFT || next.type == ManeuverType.EXIT_RIGHT
            junctionClose = junction && sc.distToNext < 250.0
            // A fork shows which branch only once the two roads have separated: 100 m past it, not 60.
            var end = next.along + (if (junction) 100.0 else 60.0)
            route.maneuvers.firstOrNull { it.along > next.along + 1.0 }?.let { f ->
                if (f.along - next.along <= 150.0 && f.type != ManeuverType.CONTINUE) end = f.along + 60.0
            }
            end = min(end, pl.length)
            val hr = Geo.toRad(sc.riderHeading); val sh = sin(hr); val ch = cos(hr)
            var fit = 0.0
            var a = sc.along
            while (true) {
                val q = projection.toXY(pl.pointAt(a))
                val dx = q.x - me.x; val dy = q.y - me.y
                val fwd = dx * sh + dy * ch; val side = dx * ch - dy * sh
                fit = maxOf(fit, if (fwd >= 0) fwd / upPx else -fwd / downPx, abs(side) / halfW)
                if (a >= end) break
                a = min(end, a + 8.0)
            }
            target = fit * 1.1
        }
        if (route == null || next == null || sc.distToNext > lookAhead * 1.4) junctionClose = false
        target = target.coerceIn(if (junctionClose) 0.6 else 0.72, 3.2)
        val turning = !camHeading.isNaN() && abs(Geo.angleDiff(camHeading, sc.riderHeading)) > 20.0
        if (zoomHold.isNaN()) zoomHold = target
        else if (!turning && abs(ln(target / zoomHold)) > 0.08) zoomHold = target
        return zoomHold
    }

    private fun updateCamera(sc: Scene, me: XY, projection: LocalProjection, mapX: Float, mapW: Float, h: Float) {
        val dt = if (camHeading.isNaN()) 0.0 else ((sc.timeMs - camT).coerceIn(0L, 1000L)) / 1000.0
        camT = sc.timeMs
        var tHeading = sc.riderHeading
        var tOffX = 0.0; var tOffY = 0.0
        var tTilt = if (tilt) 1.0 else 0.0
        // The rider sits low on the map (Google: about a quarter up), so most of the screen shows the road ahead.
        var tAnchor = (h - dashBarH) * (if (tilt) 0.72f else if (fullScreen) 0.74f else 0.66f)
        var tAnchorX = mapX + mapW / 2
        // "Auto zoom" (step 0) follows speed and the next turn; a manual step is a fixed scale, so the map does
        // not drift in and out on its own once the rider has chosen one. (3D shows further ahead: more room up.)
        var tMpp = if (zoomStep == 0) followMpp(sc, projection, me, (tAnchor - 18.0) * (if (tilt) 1.6 else 1.0),
                max(20.0, (h - dashBarH) - tAnchor - 8.0), max(40.0, mapW / 2.0 - 16.0), dt)
            else ZOOM_MPP[ZOOM_STEPS - zoomStep.coerceIn(-ZOOM_STEPS, ZOOM_STEPS)]
        if ((overview || sc.preview) && sc.routes.isNotEmpty()) {
            // Fit the rider + what is left of the route(s) between the cards. Try north-up and "trip runs
            // left to right" (the dash is wide and short) and keep whichever shows the route bigger.
            val pts = ArrayList<XY>()
            pts += XY(0.0, 0.0)
            for ((i, r) in sc.routes.withIndex()) {
                val rp = r.polyline.points; val cum = r.polyline.cumulative
                val from = if (i == sc.selected && !sc.preview) sc.along else 0.0
                val step = maxOf(1, rp.size / 300)
                for (k in (rp.indices step step) + rp.lastIndex) if (cum[k] >= from) {
                    val p = projection.toXY(rp[k]); pts += XY(p.x - me.x, p.y - me.y)
                }
            }
            val dest = pts.last()
            val across = (Geo.toDeg(atan2(dest.x, dest.y)) - 90.0 + 360.0) % 360.0
            // (+26 px at the top leaves room for the destination pin, which is drawn above its point.)
            val bottom = h - dashBarH - (if (sc.preview) 14f else 50f)   // (route choice has no bottom pill)
            val areas = if (cardRight <= 0f) listOf(floatArrayOf(mapX + 16f, 30f, mapX + mapW - 16f, bottom))
                else if (cardLeft > 0f) listOf(floatArrayOf(mapX + 16f, cardBottom + 26f, mapX + mapW - 16f, bottom),
                            floatArrayOf(mapX + 16f, 30f, cardLeft - 12f, bottom))
                else listOf(floatArrayOf(mapX + 16f, cardBottom + 26f, mapX + mapW - 16f, bottom),
                            floatArrayOf(cardRight + 12f, 30f, mapX + mapW - 12f, bottom))
            var bestMpp = Double.MAX_VALUE
            for (hd in listOf(0.0, across)) {
                val hr = Geo.toRad(hd); val c0 = cos(hr); val s0 = sin(hr)
                var x0 = 0.0; var x1 = 0.0; var y0 = 0.0; var y1 = 0.0
                for (q in pts) {
                    val rx = q.x * c0 - q.y * s0; val ry = q.x * s0 + q.y * c0
                    x0 = min(x0, rx); x1 = max(x1, rx); y0 = min(y0, ry); y1 = max(y1, ry)
                }
                for (a in areas) {
                    val m = maxOf((x1 - x0) / max(20f, a[2] - a[0]), (y1 - y0) / max(20f, a[3] - a[1]))
                    if (m < bestMpp * 0.9) {                       // prefer north-up unless clearly better
                        bestMpp = m; tHeading = hd
                        val xc = (x0 + x1) / 2; val yc = (y0 + y1) / 2
                        tOffX = xc * c0 + yc * s0; tOffY = -xc * s0 + yc * c0
                        tAnchor = (a[1] + a[3]) / 2; tAnchorX = (a[0] + a[2]) / 2
                    }
                }
            }
            tMpp = maxOf(bestMpp, 0.8) * 1.08
            tTilt = 0.0
        }
        if (camHeading.isNaN()) {
            camHeading = tHeading; camMpp = tMpp; camOffX = tOffX; camOffY = tOffY; camAnchorY = tAnchor; camAnchorX = tAnchorX; camTilt = tTilt; return
        }
        val diff = Geo.angleDiff(camHeading, tHeading)                // shortest way round
        val step = diff * (1 - exp(-dt / 0.45))                       // ~0.45 s time constant
        val maxStep = 120.0 * dt                                       // never faster than 120°/s
        camHeading = (camHeading + step.coerceIn(-maxStep, maxStep) + 360.0) % 360.0
        val kz = 1 - exp(-dt / 0.6)
        val kZoom = 1 - exp(-dt / (if (tMpp < camMpp) 0.8 else 1.4))   // in quicker than out (no pumping)
        camMpp *= (tMpp / camMpp).pow(kZoom)                           // ease zoom in log space
        camOffX += (tOffX - camOffX) * kz; camOffY += (tOffY - camOffY) * kz
        camAnchorY += ((tAnchor - camAnchorY) * kz).toFloat()
        camAnchorX += ((tAnchorX - camAnchorX) * kz).toFloat()
        camTilt += (tTilt - camTilt) * (1 - exp(-dt / 0.16))              // 2D <-> 3D: quick (~0.5 s)
    }

    fun render(c: DashCanvas, s: NavState, theme: DashTheme, clock: RenderClock) {
        val panelW = if (fullScreen) 0f else 164f
        c.resetClip()
        c.fillRect(0f, 0f, c.width.toFloat(), c.height.toFloat(), theme.mapBg)
        val onRoutePos = if (s.status == NavStatus.NAVIGATING) s.route?.polyline?.pointAt(s.along) else null
        val sc = Scene(
            onRoutePos ?: s.displayPosition ?: s.position, s.headingDeg, s.status == NavStatus.GPS_LOST, s.speedMps,
            listOfNotNull(s.route), 0, s.along, s.nextManeuver, s.distanceToNextM, s.status,
            s.currentStreet, s.timeMs, false,
        )
        cardLeft = 0f
        if (fullScreen && s.route == null) { cardRight = 0f; cardBottom = 0f }
        else if (fullScreen && hideTurnCard) { cardRight = 0f; cardBottom = 0f }
        else if (fullScreen) {
            cardLeft = c.width - turnCardW - 12f; cardRight = c.width.toFloat()
            cardBottom = if (s.followingManeuver != null) 80f else 56f
        } else { cardRight = 0f; cardBottom = 0f }
        drawMap(c, theme, panelW, sc)
        if (fullScreen) drawCards(c, s, theme, clock) else drawPanel(c, s, theme, clock, panelW)
        drawCredit(c, theme)
        drawToast(c, theme)
    }

    /**
     * Route choice before starting: all [routes] on an overview map, [selected] highlighted, each
     * labelled with [labels] (e.g. "12 min"). Always full-screen.
     */
    fun renderPreview(
        c: DashCanvas, routes: List<Route>, selected: Int, labels: List<String>, pos: LatLng?, headingDeg: Double,
        theme: DashTheme, title: String, subtitle: String, summary: List<Pair<String, Int>>, nowMs: Long,
    ) {
        val t = theme
        c.resetClip()
        c.fillRect(0f, 0f, c.width.toFloat(), c.height.toFloat(), t.mapBg)
        val wasFull = fullScreen; fullScreen = true
        val sc = Scene(pos, headingDeg, false, 0.0, routes, selected, 0.0, null, 1e9, NavStatus.NAVIGATING, "", nowMs, true)
        val w = c.width.toFloat(); val h = c.height.toFloat()
        // The trip summary (time · km · arrival) is a line of the card, not a pill at the bottom: the route
        // then gets the whole height above the dash's road bar and is drawn bigger (2026-12-27 rider report).
        // Line 2 = time (bold) · km · arrival, then the short hint; same 2-line card as before.
        val sumSizes = summary.indices.map { if (it == 0) 13f else 12f }
        val sumW = summary.indices.sumOf { c.textWidth(summary[it].first, sumSizes[it], it == 0).toDouble() }.toFloat()
        val hint = if (summary.isEmpty()) subtitle else "  · $subtitle"
        val cw = minOf(w - 16f, maxOf(c.textWidth(title, 16f, true), sumW + c.textWidth(hint, 12f, false)) + 28f)
        cardRight = cw + 16f; cardBottom = 62f
        drawMap(c, t, 0f, sc, labels)
        card(c, 8f, 8f, cw, 50f, 14f, t.panelBg)
        c.text(c.fit(title, 16f, true, cw - 24f), 22f, 29f, 16f, t.panelText, true)
        var sx = 22f
        for (i in summary.indices) { c.text(summary[i].first, sx, 47f, sumSizes[i], if (i == 0) t.panelText else t.panelSubText, i == 0); sx += c.textWidth(summary[i].first, sumSizes[i], i == 0) }
        c.text(c.fit(hint, 12f, false, maxOf(20f, cw - 6f - sx)), sx, 47f, 12f, t.panelSubText, false)
        fullScreen = wasFull
        drawCredit(c, t)
        drawToast(c, t)
    }

    /** Search / routing card: spinner + what is happening, centred over the map. */
    private fun drawBusy(c: DashCanvas, t: DashTheme) {
        val title = busyText ?: return
        val w = c.width.toFloat(); val h = c.height.toFloat()
        val cw = minOf(w - 40f, maxOf(c.textWidth(title, 16f, true), c.textWidth(busySub, 12f, false)) + 84f)
        val ch = if (busySub.isEmpty()) 52f else 62f
        val x = (w - cw) / 2; val y = (h - ch) / 2 - 10f
        c.fillRect(0f, 0f, w, h, 0x40000000)                                       // dim the map
        card(c, x, y, cw, ch, 16f, t.panelBg)
        // Spinner: 8 dots, the bright one going round.
        val sx0 = x + 32f; val sy0 = y + ch / 2
        val step = ((wallMs() / 110) % 8).toInt()
        for (i in 0 until 8) {
            val a = i * PI / 4
            val k = ((i - step + 8) % 8)
            val alpha = (255 - k * 28).coerceAtLeast(50)
            c.fillCircle(sx0 + (cos(a) * 11).toFloat(), sy0 + (sin(a) * 11).toFloat(), 3f, (alpha shl 24) or 0xFFFFFF)
        }
        val tx = x + 58f
        if (busySub.isEmpty()) c.text(c.fit(title, 16f, true, cw - 70f), tx, sy0 + 6f, 16f, t.panelText, true)
        else {
            c.text(c.fit(title, 16f, true, cw - 70f), tx, sy0 - 2f, 16f, t.panelText, true)
            c.text(c.fit(busySub, 12f, false, cw - 70f), tx, sy0 + 16f, 12f, t.panelSubText, false)
        }
    }

    /**
     * Status pill at the top of the map (right of the turn card): coloured badge + text, and for zoom a
     * 7-step level indicator. Slides/fades in and out.
     */
    private fun drawToast(c: DashCanvas, t: DashTheme) {
        drawBusy(c, t)
        val now = wallMs()
        if (toast.isEmpty() || now > toastUntil) return
        val inA = ((now - toastStart) / 160f).coerceIn(0f, 1f)
        val outA = ((toastUntil - now) / 260f).coerceIn(0f, 1f)
        val a = min(inA, outA)
        fun al(col: Int) = (col and 0x00FFFFFF) or ((((col ushr 24) and 0xFF) * a).toInt() shl 24)
        val w = c.width.toFloat()
        val night = t.name == "night"
        val bg = if (night) 0xF0202124.toInt() else 0xF8FFFFFF.toInt()
        val fg = if (night) 0xFFE8EAED.toInt() else 0xFF202124.toInt()
        val badgeCol = when (toastKind) { ToastKind.ERROR -> t.warnBg; ToastKind.VIEW -> t.accent; else -> t.route }
        val glyph = when (toastKind) {
            ToastKind.ZOOM -> if (overview) "\u2922" else if (zoomStep >= 0) "+" else "\u2212"
            ToastKind.VIEW -> if (tilt) "3D" else "2D"
            ToastKind.ERROR -> "!"
            ToastKind.INFO -> "i"
        }
        val dots = 2 * ZOOM_STEPS + 1
        val dotsW = if (toastKind == ToastKind.ZOOM && !overview) dots * 9f + 8f else 0f
        val left0 = if (fullScreen && cardRight > 0f && cardLeft <= 0f) cardRight + 8f else 8f
        val right0 = if (fullScreen && cardLeft > 0f) cardLeft - 8f else w - 8f
        // Long messages (e.g. a whole shared address) wrap to a second line (no "…", rider's rule). Measured at the
        // size it is drawn (11 px; it used to measure at 13 px and cut text that fitted).
        val maxTextW = right0 - left0 - (8f + 16f + 6f + 10f + (if (dotsW > 0f) dots * 7f + 6f else 0f))
        val lines = wrap2(c, toast, 11f, true, maxTextW)
        val text = lines[0]
        // Low-key: a small translucent dark pill at the bottom of the map (clear of the dash's +/- buttons
        // and of the turn card), 11 px text, zoom level as small dots.
        val textW = lines.maxOf { c.textWidth(it, 11f, true) }
        val dotsW2 = if (dotsW > 0f) dots * 7f + 6f else 0f
        val pw = 8f + 16f + 6f + textW + dotsW2 + 10f
        val ph = if (lines.size > 1) 36f else 22f
        val x = (w - pw) / 2                                                        // centred on the screen
        val y = c.height - dashBarH - 6f - ph + (1f - inA) * 6f                      // slides up as it appears
        c.fillRoundRect(x, y, pw, ph, 11f, al(0x8C000000.toInt()))
        val bx = x + 8f + 8f; val by = y + ph / 2
        c.fillCircle(bx, by, 8f, al(badgeCol))
        c.text(glyph, bx, by + 3.2f, if (glyph.length > 1) 7.5f else 10.5f, al(0xFFFFFFFF.toInt()), true, TextAlign.CENTER)
        if (lines.size > 1) {
            c.text(lines[0], x + 8f + 16f + 6f, by - 3.2f, 11f, al(0xFFFFFFFF.toInt()), true)
            c.text(lines[1], x + 8f + 16f + 6f, by + 10.8f, 11f, al(0xFFFFFFFF.toInt()), true)
        } else c.text(text, x + 8f + 16f + 6f, by + 3.8f, 11f, al(0xFFFFFFFF.toInt()), true)
        if (dotsW > 0f) {
            val level = zoomStep + ZOOM_STEPS                                         // 0..dots-1
            var dx = x + 8f + 16f + 6f + textW + 8f
            for (i in 0 until dots) {
                val on = i <= level
                c.fillCircle(dx + 2.5f, by, if (i == level) 2.8f else 2f, al(if (on) 0xFFFFFFFF.toInt() else 0x66FFFFFF))
                dx += 7f
            }
        }
    }

    /** true = map fills the screen and guidance floats on cards (no left panel). */
    var fullScreen = true
    /** Trip time / distance / arrival is shown on the dash's own bottom bar: no trip pill on the map. */
    var tripInDashBar = false
    /** Destination name for the arrival screen (empty = use the street from the route). */
    var destinationLabel = ""

    // Guidance text floats on the map with an outline (no card behind it): dark text + light outline on the
    // day map, light text + dark outline at night and on satellite.
    // On the translucent green turn card: white text with a soft dark outline.
    private var onCard = false
    private fun ink(t: DashTheme) = if (satellite || onCard) 0xFFFFFFFF.toInt() else t.barText
    private fun subInk(t: DashTheme) = if (onCard) t.panelSubText else if (satellite) 0xFFE8EAED.toInt() else t.barSubText
    private fun haloOf(t: DashTheme) = if (onCard) 0x50000000 else if (satellite) 0xD0000000.toInt() else (t.labelHalo or (0xFF shl 24))

    /** Text with its baseline at [y] and an outline, aligned like [DashCanvas.text]. */
    private fun hText(c: DashCanvas, s: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean,
                      t: DashTheme, align: TextAlign = TextAlign.LEFT) {
        if (s.isEmpty()) return
        // On the green card the text is clean white, no outline (an outline there looked smudged).
        if (onCard) { c.text(s, x, y, size, color, bold, align); return }
        val tw = c.textWidth(s, size, bold)
        val cx = when (align) { TextAlign.LEFT -> x + tw / 2; TextAlign.CENTER -> x; else -> x - tw / 2 }
        c.textHalo(s, cx, y - size * 0.35f, size, color, bold, 0f, haloOf(t))
    }

    /** Arrow to draw for a lane: the lane's arrow matching the turn if it has one, else its first. */
    private fun laneType(l: app.pillion.nav.route.Lane, turn: ManeuverType): ManeuverType {
        fun of(a: String) = when (a) {
            "left" -> ManeuverType.LEFT; "slight left" -> ManeuverType.SLIGHT_LEFT; "sharp left" -> ManeuverType.SHARP_LEFT
            "right" -> ManeuverType.RIGHT; "slight right" -> ManeuverType.SLIGHT_RIGHT; "sharp right" -> ManeuverType.SHARP_RIGHT
            "uturn" -> ManeuverType.UTURN_LEFT
            else -> ManeuverType.CONTINUE
        }
        val types = l.arrows.map { of(it) }
        if (l.use) {
            val side = when (turn) {
                ManeuverType.LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.EXIT_LEFT -> -1
                ManeuverType.RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.EXIT_RIGHT -> 1
                else -> 0
            }
            types.firstOrNull { tt ->
                val ts = when (tt) { ManeuverType.LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.UTURN_LEFT -> -1
                    ManeuverType.RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.SHARP_RIGHT -> 1; else -> 0 }
                ts == side
            }?.let { return it }
        }
        return types.firstOrNull() ?: ManeuverType.CONTINUE
    }

    /** Turn arrow with an outline. */
    private fun hIcon(c: DashCanvas, type: ManeuverType, x: Float, y: Float, size: Float, color: Int, exit: Int, t: DashTheme) {
        if (onCard) { TurnIcons.draw(c, type, x, y, size, color, exit); return }
        val o = size * 0.06f; val halo = haloOf(t)
        for ((dx, dy) in listOf(-o to 0f, o to 0f, 0f to -o, 0f to o, -o to -o, o to o, -o to o, o to -o))
            TurnIcons.draw(c, type, x + dx, y + dy, size, halo, exit)
        TurnIcons.draw(c, type, x, y, size, color, exit)
    }

    private fun card(c: DashCanvas, x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) {
        c.fillRoundRect(x, y + 2f, w, h, r, 0x2E000000)   // soft drop shadow
        c.fillRoundRect(x, y, w, h, r, color)
    }

    private fun checkBadge(c: DashCanvas, x: Float, y: Float, r: Float, t: DashTheme) {
        c.fillCircle(x, y, r + 5f, 0x33FFFFFF)
        c.fillCircle(x, y, r, 0xFFFFFFFF.toInt())
        val k = r / 26f
        c.polyline(floatArrayOf(x - 11f * k, x - 3f * k, x + 12f * k), floatArrayOf(y + 1f * k, y + 9f * k, y - 8f * k), 3, 5f * k, t.panelBg)
    }

    private fun arrivalLines(r: Route, m: Maneuver?): Pair<String, String> {
        val last = r.maneuvers.lastOrNull()
        val name = destinationLabel.ifEmpty { last?.street ?: "" }.ifEmpty { "Destination" }
        val side = when ((m ?: last)?.type) {
            ManeuverType.ARRIVE_RIGHT -> "on your right"
            ManeuverType.ARRIVE_LEFT -> "on your left"
            else -> ""
        }
        return name to side
    }

    private fun distText(m: Double): String {
        val (d, u) = NavInfoPayloads.formatDistance(m)
        return "${if (u == "m") d.toInt() else d} $u"
    }

    /** Filled box with its own radius per corner (top-left, top-right, bottom-right, bottom-left), one polygon. */
    private fun roundedBox(c: DashCanvas, x: Float, y: Float, w: Float, h: Float, tl: Float, tr: Float, br: Float, bl: Float, col: Int) {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        fun corner(cx: Float, cy: Float, r: Float, a0: Double) {
            if (r <= 0f) { xs += cx; ys += cy; return }
            for (i in 0..6) { val a = a0 + i * PI / 12; xs += (cx + cos(a) * r).toFloat(); ys += (cy + sin(a) * r).toFloat() }
        }
        corner(if (tl > 0f) x + tl else x, if (tl > 0f) y + tl else y, tl, PI)
        corner(if (tr > 0f) x + w - tr else x + w, if (tr > 0f) y + tr else y, tr, 1.5 * PI)
        corner(if (br > 0f) x + w - br else x + w, if (br > 0f) y + h - br else y + h, br, 0.0)
        corner(if (bl > 0f) x + bl else x, if (bl > 0f) y + h - bl else y + h, bl, 0.5 * PI)
        c.fillPolygon(xs.toFloatArray(), ys.toFloatArray(), xs.size, col)
    }

    /** Then-chip content (label, icon, distance), centred in [x, x+w]. */
    private fun thenChip(c: DashCanvas, x: Float, y: Float, w: Float, f: Maneuver, dist: Double, t: DashTheme, bg: Int) {
        val h = 24f
        c.fillRoundRect(x, y, w, h, h / 2, bg)
        val label = "Then"; val d = distText(dist)
        val lw = c.textWidth(label, 12f, false); val dw = c.textWidth(d, 13f, true)
        val icon = 16f; val gap = 7f
        var cx = x + (w - (lw + gap + icon + gap + dw)) / 2
        val base = y + h / 2 + 4.5f
        c.text(label, cx, base, 12f, t.panelSubText, false); cx += lw + gap
        TurnIcons.draw(c, f.type, cx + icon / 2, y + h / 2, icon, t.panelText, f.roundaboutExit); cx += icon + gap
        c.text(d, cx, base, 13f, t.panelText, true)
    }

    // ---------------------------------------------------------------- full-screen cards

    private fun drawCards(c: DashCanvas, s: NavState, t: DashTheme, clock: RenderClock) {
        val w = c.width.toFloat(); val h = c.height.toFloat()
        val r = s.route; val m = s.nextManeuver
        if (r != null && s.status == NavStatus.ARRIVED) {
            val (name, side) = arrivalLines(r, m)
            // A clear card at the top: "You've arrived · on your right" and the place's name (up to 2 lines, no dots).
            val cap = "You\u2019ve arrived" + if (side.isEmpty()) "" else " \u00b7 $side"
            val maxW = w - 120f
            val nameLines = wrap2(c, name, 17f, true, maxW)
            val tw = maxOf(c.textWidth(cap, 12f, true), nameLines.maxOf { c.textWidth(it, 17f, true) })
            val ch = 30f + 19f * nameLines.size
            val cw = 14f + 30f + 12f + tw + 18f; val cx0 = (w - cw) / 2
            card(c, cx0, 10f, cw, ch, 12f, (t.panelBg and 0x00FFFFFF) or (0xE6 shl 24))
            onCard = true
            checkBadge(c, cx0 + 14f + 15f, 10f + ch / 2, 14f, t)
            val tx = cx0 + 14f + 30f + 12f
            hText(c, cap, tx, 29f, 12f, subInk(t), true, t)
            nameLines.forEachIndexed { i, l -> hText(c, l, tx, 48f + 19f * i, 17f, ink(t), true, t) }
            onCard = false
            pill(c, w, h - dashBarH, t, listOf(distText(r.length) to t.barText, " trip \u00b7 ${clock.clock}" to t.barSubText))
        } else if (r != null && m != null && hideTurnCard) {
            // The next turn is in the dash's own bar: no turn card (owner 2026-12-28). The trip line is a small pill
            // in the top-left corner; the road you are on is a label centred just above the dash's bar. No countdown.
            val mins = (s.remainingS / 60).toInt().coerceAtLeast(if (s.remainingM > 0) 1 else 0)
            val a = formatMinutes(mins); val b = " · ${distText(s.remainingM)} · ${clock.eta}"
            val aw = c.textWidth(a, 15f, true); val bw = c.textWidth(b, 13f, false)
            val pw = aw + bw + 22f; val ph = 26f; val px = 10f; val py = 10f
            c.fillRoundRect(px, py + 1.5f, pw, ph, 9f, 0x28000000)
            c.fillRoundRect(px, py, pw, ph, 9f, (t.barBg and 0x00FFFFFF) or (0xE6 shl 24))
            c.text(a, px + 11f, py + 18f, 15f, t.accent, true)
            c.text(b, px + 11f + aw, py + 18f, 13f, t.barSubText, false)
            val road = s.currentStreet
            val toastOn = toast.isNotEmpty() && wallMs() <= toastUntil
            if (road.isNotBlank() && !toastOn && s.status == NavStatus.NAVIGATING) {
                val rw = c.textWidth(road, 12f, true); val rpw = rw + 20f; val rph = 20f
                val rpx = (w - rpw) / 2; val rpy = h - dashBarH - rph - 6f
                c.fillRoundRect(rpx, rpy, rpw, rph, rph / 2, (t.barBg and 0x00FFFFFF) or (0xE0 shl 24))
                c.text(road, rpx + 10f, rpy + 14.5f, 12f, t.barText, true)
            }
        } else if (r != null && m != null) {
            // Next turn, top-right, always the same small size (a long street name is shortened with dots
            // instead of widening the card into the middle of the map, where the road ahead is).
            val margin = 12f; val rightX = w - margin; val top = margin
            val left = rightX - turnCardW
            // No "…" on the card (rider's rule): the street wraps to a second line, the level hint is short.
            val hint = m.levelHint?.takeIf { it != m.street }?.let { shortLevelHint(it) }
            val iconSize0 = 30f
            val textMax0 = rightX - 8f - (left + 8f + iconSize0 + 8f)
            val cardName = if (m.type.isArrival && destinationLabel.isNotEmpty()) destinationLabel else m.street.ifEmpty { m.type.label }
            val streetLines = wrap2(c, cardName, 12f, true, textMax0)
            val hintLines = if (hint != null) wrap2(c, hint, 12f, true, textMax0) else emptyList()
            val countdown = s.distanceToNextM < 300 && !m.type.isArrival
            val ch = 44f + 14f * (streetLines.size - 1) + 14f * hintLines.size + (if (countdown) 5f else 0f)
            val (d, unit0) = NavInfoPayloads.formatDistance(s.distanceToNextM)
            val num = if (unit0 == "m") d.toInt().toString() else d.toString()
            val unit = unit0
            val iconSize = 30f
            val textX = left + 8f + iconSize + 8f
            val textMax = rightX - 8f - textX
            val nw = c.textWidth(num, 20f, true)
            val lanes = m.lanes
            val showLanes = lanes != null && s.distanceToNextM < 600
            val f = s.followingManeuver
            val showThen = f != null && (f.along - m.along) < 500 && !m.type.isArrival
            // The "Then" pill sits under the card on its own (not inside it).
            val bottom = top + ch + (if (showLanes) 24f else 0f)
            val cardCol = (t.panelBg and 0x00FFFFFF) or (0xC8 shl 24)
            roundedBox(c, left, top, turnCardW, bottom - top, 0f, 0f, 0f, 0f, cardCol)   // square corners (rider's choice)
            onCard = true
            hIcon(c, m.type, left + 8f + iconSize / 2, top + 22f, iconSize, 0xFFFFFFFF.toInt(), m.roundaboutExit, t)
            hText(c, num, textX, top + 22f, 20f, ink(t), true, t)
            hText(c, unit, textX + nw + 3f, top + 22f, 12f, subInk(t), true, t)
            streetLines.forEachIndexed { i, l -> hText(c, l, textX, top + 37f + 14f * i, 12f, ink(t), true, t) }
            // Countdown bar along the card's bottom edge (Google): fills over the last 300 m before the turn.
            if (countdown) {
                val frac = (1.0 - s.distanceToNextM / 300.0).coerceIn(0.0, 1.0).toFloat()
                val by = top + ch - 4f
                c.fillRect(left + 8f, by, turnCardW - 16f, 3f, 0x40FFFFFF)
                c.fillRect(left + 8f, by, (turnCardW - 16f) * frac, 3f, 0xFFFFFFFF.toInt())
            }
            // Level hint ("Flyover"): the one thing "keep left" does not tell you at an interchange.
            val hintY = top + 37f + 14f * streetLines.size
            hintLines.forEachIndexed { i, l -> hText(c, l, textX, hintY + 14f * i, 12f, 0xFFFFD54F.toInt(), true, t) }
            // Lane arrows (when the router knows them): lanes for this turn bold, the others faint.
            if (showLanes) {
                val lw = min(18f, (turnCardW - 12f) / lanes!!.size); val total = lanes.size * lw
                var lx = left + (turnCardW - total) / 2
                val ly = top + ch + 11f
                for (ln in lanes) {
                    val type = laneType(ln, m.type)
                    val col = if (ln.use) ink(t) else ((subInk(t) and 0x00FFFFFF) or (0x80 shl 24))
                    if (ln.use) hIcon(c, type, lx + lw / 2, ly, 15f, col, 0, t)
                    else TurnIcons.draw(c, type, lx + lw / 2, ly, 15f, col, 0)
                    lx += lw
                }
            }
            if (showThen) {
                // Google's "Then" tab (on the right here): a darker green tab joined to the card's bottom-right edge (square top
                // corners, round bottom ones), "Then" and the following turn's icon, no distance.
                val lw = c.textWidth("Then", 12f, true)
                val pw = 10f + lw + 6f + 16f + 10f
                val tx = rightX - pw; val ty = bottom; val ph = 24f                   // under the card's right edge
                val tabCol = (blend(t.panelBg, 0xFF000000.toInt(), 0.3f) and 0x00FFFFFF) or (0xD4 shl 24)
                roundedBox(c, tx, ty, pw, ph, 0f, 0f, 0f, 0f, tabCol)
                val y2 = ty + ph / 2
                hText(c, "Then", tx + 10f, y2 + 4.2f, 12f, ink(t), true, t)
                hIcon(c, f!!.type, tx + 10f + lw + 6f + 8f, y2, 15f, ink(t), f.roundaboutExit, t)
            }
            onCard = false
            val toastOn = toast.isNotEmpty() && wallMs() <= toastUntil
            // Road-name pill above the bar: off (owner 2026-12-28: clutter next to the dash's bar); kept behind a flag.
            if (showRoadPill && tripInDashBar && !toastOn && s.currentStreet.isNotBlank() && s.status == NavStatus.NAVIGATING) {
                val st = s.currentStreet
                val sw = c.textWidth(st, 12f, true); val pw = sw + 20f; val ph = 20f
                val px = (w - pw) / 2; val py = h - dashBarH - ph - 6f
                c.fillRoundRect(px, py, pw, ph, ph / 2, (t.barBg and 0x00FFFFFF) or (0xE0 shl 24))
                c.text(st, px + 10f, py + 14.5f, 12f, t.barText, true)
            }
            val mins = (s.remainingS / 60).toInt().coerceAtLeast(if (s.remainingM > 0) 1 else 0)
            if (!tripInDashBar) pill(c, w, h - dashBarH, t, listOf(formatMinutes(mins) to t.accent, " \u00b7 ${distText(s.remainingM)} \u00b7 ${clock.eta}" to t.barSubText))
        } else {
            // Map only (no destination): the road you are on, centred above the dash's bar (like while guiding).
            val road = freeRoad
            val toastOn = toast.isNotEmpty() && wallMs() <= toastUntil
            if (road.isNotBlank() && !toastOn) {
                val rw = c.textWidth(road, 12f, true); val rpw = rw + 20f; val rph = 20f
                val rpx = (w - rpw) / 2; val rpy = h - dashBarH - rph - 6f
                c.fillRoundRect(rpx, rpy, rpw, rph, rph / 2, (t.barBg and 0x00FFFFFF) or (0xE0 shl 24))
                c.text(road, rpx + 10f, rpy + 14.5f, 12f, t.barText, true)
            }
        }
    }

    /** Bottom-centre pill with mixed-colour text runs (first run bold, larger). */
    private fun pill(c: DashCanvas, w: Float, h: Float, t: DashTheme, runs: List<Pair<String, Int>>) {
        val sizes = runs.indices.map { if (it == 0) 17f else 14f }
        val widths = runs.indices.map { c.textWidth(runs[it].first, sizes[it], it == 0) }
        val pw = widths.sum() + 32f
        val x = (w - pw) / 2; val y = h - 42f
        // A translucent bar-coloured card (Google's bottom sheet), not outlined text on the map.
        val ph = 32f
        c.fillRoundRect(x, y + 2f, pw, ph, 10f, 0x28000000)
        c.fillRoundRect(x, y, pw, ph, 10f, (t.barBg and 0x00FFFFFF) or (0xEA shl 24))
        var cx = x + 16f
        for (i in runs.indices) {
            c.text(runs[i].first, cx, y + 22f, sizes[i], runs[i].second, i == 0); cx += widths[i]
        }
    }

    // ---------------------------------------------------------------- map

    private fun drawMap(c: DashCanvas, t: DashTheme, panelW: Float, sc: Scene, routeLabels: List<String> = emptyList()) {
        val mapX = panelW
        val mapW = c.width - panelW
        val h = c.height.toFloat()
        c.clip(mapX, 0f, mapW, h)
        val pos = sc.pos
        val projection = proj ?: sc.routes.firstOrNull()?.polyline?.projection
        if (pos == null || projection == null) {
            c.text("Waiting for GPS…", mapX + mapW / 2, h / 2, 18f, t.barSubText, true, TextAlign.CENTER)
            c.resetClip(); return
        }
        val me = projection.toXY(pos)
        updateCamera(sc, me, projection, mapX, mapW, h)
        val mpp = camMpp
        val cx = camAnchorX
        val cy = camAnchorY
        val ctrX = me.x + camOffX; val ctrY = me.y + camOffY
        val hr = Geo.toRad(camHeading)
        val sinH = sin(hr); val cosH = cos(hr)
        // Pitched camera ("look ahead"): ground point at X right / Y ahead (px at the focus) is seen at depth
        // z = D + Y·sinθ, so things far ahead shrink toward a horizon. θ = 0 gives the flat 2-D map.
        val theta = Geo.toRad(54.0 * camTilt)                      // 64 hid the road ahead on the bike
        val sinT = sin(theta); val cosT = cos(theta)
        val camD = 420.0
        // When tilted, anything well behind the rider is off screen anyway; flatten it onto a line below
        // the screen so lines through "behind the camera" can't fold back into view.
        val gyMin = if (camTilt > 0.02) -400.0 / camTilt else -1e9
        fun sx(p: XY): Float {
            val dx = p.x - ctrX; val dy = p.y - ctrY
            val gx = (dx * cosH - dy * sinH) / mpp; val gy = max(gyMin, (dx * sinH + dy * cosH) / mpp)
            return (cx + gx * camD / max(camD + gy * sinT, camD * 0.12)).toFloat()
        }
        fun sy(p: XY): Float {
            val dx = p.x - ctrX; val dy = p.y - ctrY
            val gy = max(gyMin, (dx * sinH + dy * cosH) / mpp)
            return (cy - gy * cosT * camD / max(camD + gy * sinT, camD * 0.12)).toFloat()
        }
        // Projection is the hot spot of a frame on the phone (no JIT): the paths below go through this single
        // function (one set of multiplies per point) instead of sx + sy, and points closer together than
        // ~0.7 px (in ground metres, so no projection needed to decide) are skipped on the way.
        fun project(x: Double, y: Double, k: Int) {
            val dx = x - ctrX; val dy = y - ctrY
            val gx = (dx * cosH - dy * sinH) / mpp; val gy = max(gyMin, (dx * sinH + dy * cosH) / mpp)
            val z = camD / max(camD + gy * sinT, camD * 0.12)
            bufX[k] = (cx + gx * z).toFloat(); bufY[k] = (cy - gy * cosT * z).toFloat()
        }
        val minD2 = (0.7 * mpp) * (0.7 * mpp)
        /**
         * Can any of box [b] (map metres) be on screen, with [m] px to spare? The screen is a rotated rectangle on
         * the ground (2D) or a trapezoid opening up to the horizon (3D); the old "within one diagonal of the centre"
         * circle covered ~8x the screen's ground area, so most of what was projected was never visible.
         */
        val mapMidX = mapX + mapW / 2
        fun inView(b: FloatArray, m: Float): Boolean {
            // Cheap first: the box's centre and a radius that covers it (one rotation, not four). Most candidates
            // (thousands of buildings a frame) are thrown out here.
            val rb = ((b[2] - b[0]) + (b[3] - b[1])) * 0.5 / mpp
            val cdx = (b[0] + b[2]) * 0.5 - ctrX; val cdy = (b[1] + b[3]) * 0.5 - ctrY
            val gyc = (cdx * sinH + cdy * cosH) / mpp
            if (gyc + rb < (cy - h - m) / cosT) return false                  // behind the rider
            val gxc = (cdx * cosH - cdy * sinH) / mpp
            val halfW = (mapW / 2 + abs(cx - mapMidX) + m) * (camD + max(0.0, gyc + rb) * sinT) / camD
            if (abs(gxc) - rb > halfW) return false                            // beside the screen
            var gx0 = Double.MAX_VALUE; var gx1 = -Double.MAX_VALUE; var gy0 = Double.MAX_VALUE; var gy1 = -Double.MAX_VALUE
            for (q in 0 until 4) {
                val dx = (if (q and 1 == 0) b[0] else b[2]) - ctrX; val dy = (if (q < 2) b[1] else b[3]) - ctrY
                val gx = (dx * cosH - dy * sinH) / mpp; val gy = (dx * sinH + dy * cosH) / mpp
                if (gx < gx0) gx0 = gx; if (gx > gx1) gx1 = gx; if (gy < gy0) gy0 = gy; if (gy > gy1) gy1 = gy
            }
            val bottom = (cy - h - m) / cosT                                   // ground row at the screen bottom
            if (gy1 < bottom) return false                                     // all behind the rider
            if (sinT < 0.05 && gy0 > (cy + m) / cosT) return false             // flat map: all above the screen top
            val zNear = camD / max(camD + max(gy0, bottom) * sinT, camD * 0.12)   // perspective scale, nearest row
            val zFar = camD / max(camD + gy1 * sinT, camD * 0.12)                 // ... farthest row
            val maxX = if (gx1 >= 0) gx1 * zNear else gx1 * zFar
            val minX = if (gx0 <= 0) gx0 * zNear else gx0 * zFar
            return cx + maxX >= mapX - m && cx + minX <= mapX + mapW + m
        }
        /** Projects a flat [x0, y0, x1, y1, ...] path into bufX / bufY (thinned); returns the point count. */
        fun projectPath(f: FloatArray): Int {
            val n0 = f.size / 2
            var k = 0
            var lx = 0.0; var ly = 0.0
            for (i in 0 until n0) {
                val x = f[2 * i].toDouble(); val y = f[2 * i + 1].toDouble()
                if (k > 0 && i < n0 - 1) { val ddx = x - lx; val ddy = y - ly; if (ddx * ddx + ddy * ddy < minD2) continue }
                if (k >= bufX.size) break
                project(x, y, k); k++; lx = x; ly = y
            }
            return k
        }
        // Ground radius to draw: further when tilted (we can see much more road ahead).
        // Was 4 diagonals: all of it squeezed into the last 50 px under the horizon (a blur, but a third of the
        // frame's draw work and JPEG bytes); a haze band hides the cut-off instead.
        val radius = (sqrt((mapW * mapW + h * h).toDouble()) * mpp * (1.0 + 0.8 * camTilt)).toFloat()
        // 3D: small streets, paths, buildings and land areas only this close; far ahead they all squeeze into a
        // thin, busy strip under the horizon, which costs a lot of JPEG size (= frames per second) and can't be
        // read anyway. Main roads still go to the horizon.
        // 3D: far enough to reach the top of the screen (the ground row seen at y = 0), so the whole picture has
        // its streets and buildings; capped at 2 diagonals.
        val diagM = sqrt((mapW * mapW + h * h).toDouble()) * mpp
        val topRow = run {
            val den = cosT * camD - cy * sinT
            if (camTilt > 0.02 && den > 1.0) cy * camD / den * mpp else diagM * 2
        }
        val nearR = (if (camTilt > 0.02) min(diagM * 2.0, topRow * 1.05 + diagM * 0.15) else diagM).toFloat()
        val buildR = diagM * 1.25
        /** 3D: 1 well inside [nearR], falling to 0 at its edge (small streets and buildings fade in ahead
         *  instead of popping up). */
        fun nearFade(b: FloatArray): Float {
            if (camTilt < 0.02) return 1f
            val dx = max(0.0, max(b[0] - ctrX, ctrX - b[2])); val dy = max(0.0, max(b[1] - ctrY, ctrY - b[3]))
            return ((buildR - sqrt(dx * dx + dy * dy)) / (0.3 * buildR)).toFloat().coerceIn(0f, 1f)
        }
        fun near(b: FloatArray): Boolean {
            if (camTilt < 0.02) return true
            val dx = max(0.0, max(b[0] - ctrX, ctrX - b[2])); val dy = max(0.0, max(b[1] - ctrY, ctrY - b[3]))
            return dx * dx + dy * dy <= nearR.toDouble() * nearR
        }
        /**
         * Map-space box (x0, y0, x1, y1) round the ground the screen can show, at most [aheadM] metres ahead and
         * to the sides. A rotated screen's box is much smaller than the "one diagonal every way" square the grid
         * used to be asked for (2D: about a quarter of the candidates; 3D: nothing behind the rider).
         */
        fun viewBox(aheadM: Float): FloatArray {
            val behind = (h - cy + 24f) / cosT * mpp
            val ahead = min(aheadM.toDouble(), if (sinT < 0.05) (cy + 24f) / cosT * mpp else aheadM.toDouble())
            val halfW = min(aheadM.toDouble(), (mapW / 2 + abs(cx - mapMidX) + 24f) * (camD + ahead / mpp * sinT) / camD * mpp)
            var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
            for (q in 0 until 4) {
                val gx = if (q and 1 == 0) -halfW else halfW; val gy = if (q < 2) -behind else ahead
                val dx = gx * cosH + gy * sinH; val dy = -gx * sinH + gy * cosH
                x0 = min(x0, dx); x1 = max(x1, dx); y0 = min(y0, dy); y1 = max(y1, dy)
            }
            return floatArrayOf((ctrX + x0).toFloat(), (ctrY + y0).toFloat(), (ctrX + x1).toFloat(), (ctrY + y1).toFloat())
        }
        val sat = satellite
        val night = t.name == "night"
        // Zoomed far out (overview / route choice) our own road data only covers a corridor, so a plain
        // background map with place names fills the rest. Also used when no road data is loaded at all.
        val baseMap = !sat && (mpp > 4.0 || network == null)

        if (sat) {
            // Dark base so loading tiles never flash white; a coarse layer fills in while the sharp one loads.
            c.fillRect(mapX, 0f, mapW, h, 0xFF2E3530.toInt())
            drawTiles(c, projection, ctrX, ctrY, mpp, radius.toDouble(), mapX, mapW, h, ::sx, ::sy, coarse = true, url = tileUrl)
            drawTiles(c, projection, ctrX, ctrY, mpp, radius.toDouble(), mapX, mapW, h, ::sx, ::sy, coarse = false, url = tileUrl)
        } else if (baseMap) {
            val u = if (night) baseUrlNight else baseUrlDay
            drawTiles(c, projection, ctrX, ctrY, mpp, radius.toDouble(), mapX, mapW, h, ::sx, ::sy, coarse = true, url = u)
            drawTiles(c, projection, ctrX, ctrY, mpp, radius.toDouble(), mapX, mapW, h, ::sx, ::sy, coarse = false, url = u)
            // Place names are baked into these tiles, so only show them while the map is (nearly) north-up.
            if (abs(Geo.angleDiff(camHeading, 0.0)) < 8.0 && camTilt < 0.05)
                drawTiles(c, projection, ctrX, ctrY, mpp, radius.toDouble(), mapX, mapW, h, ::sx, ::sy, coarse = false,
                    url = if (night) refUrlNight else refUrlDay)
        }

        // Roads: casing pass, then fill pass, in rank order so major roads sit on top.
        // Satellite: translucent roads only (hybrid look; also the fallback while tiles load).
        val net = network
        var visible: List<Int> = emptyList()
        if (net != null && !baseMap && !sat && areaBoxes.isNotEmpty()) {
            // Buildings are the most expensive thing on the map (each is a polygon to draw and makes the JPEG
            // bigger, i.e. fewer frames per second on the bike). Shown at every riding zoom, 2D and 3D, but at
            // most ~900 of them and none under 2 px. Only buildings actually on screen count (dense areas used to
            // run out of the allowance on ones just off screen and show gaps).
            var budget = 1100
            var buildings = 900
            val showBuildings = mpp <= 2.6 && detail >= 1
            val vb = viewBox(if (camTilt > 0.02) nearR else radius)
            val nCand = areaGrid?.collect(vb[0], vb[1], vb[2], vb[3], areaStamp, ++stampMark, rankBuf, 0) ?: 0
            rankBuf.sort(0, nCand)
            val tilted3d = camTilt > 0.02
            if (tilted3d) buildings = 220                       // far ones are a blur anyway, and cost JPEG bytes
            for (ci in 0 until nCand) {
                val i = areaOrder[rankBuf[ci]]
                val b = areaBoxes[i]
                val a = net.areas[i]
                // Dash = navigation only (owner 2026-12-28): no buildings, car parks, plazas or land-use colours;
                // parks, woods and water stay (they show where you are). The phone map has the details.
                if (a.kind == MapArea.BUILDING || a.kind == MapArea.PARKING || a.kind == MapArea.PLAZA ||
                    a.kind in MapArea.RESIDENTIAL..MapArea.CAMPUS) continue
                if (a.kind == MapArea.BUILDING) {
                    // Cheap tests first (thousands of candidates): too small on screen, counting perspective.
                    if (!showBuildings || buildings <= 0) continue
                    var px = max(b[2] - b[0], b[3] - b[1]) / mpp
                    if (tilted3d) {
                        val gyc = (((b[0] + b[2]) * 0.5 - ctrX) * sinH + ((b[1] + b[3]) * 0.5 - ctrY) * cosH) / mpp
                        px *= camD / (camD + max(0.0, gyc) * sinT)
                    }
                    if (px < (if (tilted3d) 3.0 else 2.2)) continue
                }
                if (!near(b)) continue
                // Buildings in 3D only within ~1.25 diagonals: farther they are specks under the horizon that cost
                // as much to draw as near ones (streets still go on to the top of the screen).
                if (a.kind == MapArea.BUILDING && camTilt > 0.02) {
                    val dx = max(0.0, max(b[0] - ctrX, ctrX - b[2])); val dy = max(0.0, max(b[1] - ctrY, ctrY - b[3]))
                    if (dx * dx + dy * dy > buildR * buildR) continue
                }
                if (!inView(b, 4f)) continue
                if (a.kind == MapArea.BUILDING) {
                    val mid = XY((b[0] + b[2]) / 2.0, (b[1] + b[3]) / 2.0)
                    val hs = (max(b[2] - b[0], b[3] - b[1]) / mpp * 0.75).toFloat()
                    val px = sx(mid); val py = sy(mid)
                    if (px < mapX - hs || px > mapX + mapW + hs || py < -hs || py > h + hs) continue
                    buildings--
                }
                if (budget-- <= 0) break
                val n = projectPath(areaOutline(i))
                val areaCol = when (a.kind) {
                    MapArea.PARK -> t.park; MapArea.WOOD -> t.wood; MapArea.WATER -> t.water; MapArea.PLAZA -> t.plaza; MapArea.PARKING -> t.parking
                    in MapArea.RESIDENTIAL..MapArea.CAMPUS -> t.landuse[a.kind - MapArea.RESIDENTIAL]
                    in MapArea.GRASS..MapArea.SCRUB -> t.nature[a.kind - MapArea.GRASS]
                    else -> if (lite >= 2) blend(t.building, t.mapBg, 0.45f) else t.building }
                val af = nearFade(b)
                c.fillPolygon(bufX, bufY, n, if (af < 1f) blend(t.mapBg, areaCol, af) else areaCol)
            }
            // Waterway lines: rivers / canals about 10 m wide, creeks about 4 m (never thinner than 2 / 1.5 px).
            for ((i, f) in waterXY.withIndex()) {
                val b = waterBoxes[i]
                if (!inView(b, 12f)) continue
                if (waterLines[i].kind == 3 && !near(b)) continue
                if (budget-- <= 0) break
                val n = projectPath(f)
                val wide = waterLines[i].kind == 2
                c.polyline(bufX, bufY, n, max(if (wide) 2f else 1.5f, ((if (wide) 10.0 else 4.0) / mpp).toFloat()), t.water)
            }
        }
        if (net != null && !baseMap) {
            val vbMajor = viewBox(radius)
            // 3D: residential streets go on past [nearR] as thin plain lines (to 1.7x), so the street grid reaches
            // toward the horizon instead of ending in a washed-out edge; alleys / paths stop at [nearR].
            val farR = nearR
            val vbMinor = if (camTilt > 0.02) viewBox(farR) else vbMajor
            stampMark++
            var nCand = wayGridMajor?.collect(vbMajor[0], vbMajor[1], vbMajor[2], vbMajor[3], wayStamp, stampMark, rankBuf, 0) ?: 0
            nCand = wayGridMinor?.collect(vbMinor[0], vbMinor[1], vbMinor[2], vbMinor[3], wayStamp, stampMark, rankBuf, nCand) ?: nCand
            rankBuf.sort(0, nCand)
            val vis = ArrayList<Int>(nCand)
            for (ci in 0 until nCand) {
                val i = drawOrder[rankBuf[ci]]
                val b = wayBoxes[i]
                if (ringWay[i]) continue
                val rk = net.ways[i].roadClass.drawRank
                val farOk = camTilt > 0.02 && rk >= 0 && run {
                    val dx = max(0.0, max(b[0] - ctrX, ctrX - b[2])); val dy = max(0.0, max(b[1] - ctrY, ctrY - b[3]))
                    dx * dx + dy * dy <= farR.toDouble() * farR
                }
                // Roads a motorcycle can ride: streets, alleys and pedestrian streets (not for cars, but bikes use
                // them); no footpaths, steps or cycleways.
                val street = rk >= RoadClass.SERVICE.drawRank || net.ways[i].pedestrian
                if ((rk >= 3 || near(b) || farOk) && street && inView(b, 24f)) vis.add(i)
            }
            visible = vis
            // Level by level (tunnels, ground, bridges), each with its edges first, so a flyover is drawn over
            // the road it crosses, like on openstreetmap.org. Tunnels are drawn faint.
            val levels = visible.map { net.ways[it].level }.distinct().sorted()
            // Project every visible road once (thinned), into the per-frame cache.
            if (wayOff.size < visible.size) { wayOff = IntArray(visible.size * 2); wayCnt = IntArray(visible.size * 2); wayFar = BooleanArray(visible.size * 2) }
            var total = 0
            val tilted3d = camTilt > 0.02
            for ((j, i) in visible.withIndex()) {
                val nodes = net.ways[i].nodes
                if (total + nodes.size > wayPX.size) { wayPX = wayPX.copyOf(max(wayPX.size * 2, total + nodes.size)); wayPY = wayPY.copyOf(wayPX.size) }
                val b = wayBoxes[i]
                // Far in 3D (beyond one diagonal): fill only, no edge line (half the draw work for the far grid).
                wayFar[j] = tilted3d && run {
                    val dx = max(0.0, max(b[0] - ctrX, ctrX - b[2])); val dy = max(0.0, max(b[1] - ctrY, ctrY - b[3]))
                    dx * dx + dy * dy > 4.0 * diagM * diagM          // only beyond 2 diagonals (off screen)
                }
                // Far roads shrink with perspective: thin them by the same factor (0.7 px on screen, not on the ground).
                var d2 = minD2
                if (tilted3d) {
                    val gyC = ((b[0] + b[2]) * 0.5 - ctrX) * sinH + ((b[1] + b[3]) * 0.5 - ctrY) * cosH
                    val zc = (camD / (camD + max(0.0, gyC / mpp) * sinT)).coerceAtLeast(0.25)
                    d2 = minD2 / (zc * zc)
                }
                var k = 0
                var lx = 0.0; var ly = 0.0
                val last = nodes.size - 1
                for (q in 0..last) {
                    val px = nodeXY[2 * nodes[q]]; val py = nodeXY[2 * nodes[q] + 1]
                    if (k > 0 && q < last) { val ddx = px - lx; val ddy = py - ly; if (ddx * ddx + ddy * ddy < d2) continue }
                    val dx = px - ctrX; val dy = py - ctrY
                    val gx = (dx * cosH - dy * sinH) / mpp; val gy = max(gyMin, (dx * sinH + dy * cosH) / mpp)
                    val z = camD / max(camD + gy * sinT, camD * 0.12)
                    wayPX[total + k] = (cx + gx * z).toFloat(); wayPY[total + k] = (cy - gy * cosT * z).toFloat()
                    k++; lx = px; ly = py
                }
                wayOff[j] = total; wayCnt[j] = k; total += k
            }
            for (lv in levels) for (pass in (if (sat) 1..1 else 0..1)) for ((j, i) in visible.withIndex()) {
                val w = net.ways[i]
                if (w.level != lv) continue
                val width = roadWidth(w, mpp)
                val n = wayCnt[j]; val off = wayOff[j]
                val faint = w.tunnel
                val st = streetLike(w)
                val nf = 1f
                fun fade(col0: Int): Int {
                    val col = if (nf < 1f) blend(t.mapBg, col0, nf) else col0
                    return if (faint) (col and 0x00FFFFFF) or (0x70 shl 24) else col
                }
                if (pass == 0) {
                    if ((st || (w.roadClass != RoadClass.PATH && w.roadClass != RoadClass.SERVICE)) && !wayFar[j] &&
                        !(lite >= 3 && width < 3.5f && w.roadClass.drawRank < 3 && !w.bridge)) {
                        // Bridges: the normal edge, a shade darker (a black outline made pill shapes wherever a
                        // flyover's two carriageways split and rejoin).
                        val edge = if (w.bridge) 2f else 1.5f
                        var col = if (w.bridge) blend(t.casing(w.roadClass), if (night) 0xFF000000.toInt() else 0xFF56687E.toInt(), 0.25f)
                            else if (st) t.casing(RoadClass.RESIDENTIAL) else t.casing(w.roadClass)
                        if (lite >= 1 && !clear && !w.bridge) col = blend(col, if (st) t.roadFill(RoadClass.RESIDENTIAL) else t.roadFill(w.roadClass), 0.45f)
                        c.polyline(wayPX, wayPY, off, n, width + edge, fade(roadInk(col, night)))
                    }
                }
                else if (sat) c.polyline(wayPX, wayPY, off, n, max(1.5f, width * 0.6f), if (w.roadClass.drawRank >= 4) 0x99FFE082.toInt() else 0x66FFFFFF)
                // Named alleys and pedestrian streets look like streets (Google), not like the near-white plaza areas.
                else c.polyline(wayPX, wayPY, off, n, width, fade(roadInk(if (st) t.roadFill(RoadClass.RESIDENTIAL)
                    // unnamed alleys and pedestrian streets: lighter than the streets (DashTheme SERVICE colour)
                    else if (w.pedestrian) t.roadFill(RoadClass.SERVICE)
                    else t.roadFill(w.roadClass), night)))
            }
        }

        // 3D: distance haze under the horizon. Hides where the far roads stop and takes the busiest (most JPEG
        // bytes per pixel) strip of the frame out of the picture.
        if (!sat && camTilt > 0.3 && sinT > 0.05) {
            val yH = cy - (camD * cosT / sinT).toFloat()             // horizon row
            val band = 56f
            if (yH + band > 0f) {
                val bg = t.mapBg and 0x00FFFFFF
                if (yH > 0f) c.fillRect(mapX, 0f, mapW, yH, t.mapBg)
                val steps = 7
                for (q in 0 until steps) {
                    val y0 = yH + band * q / steps
                    val a = (255 * (1.0 - (q + 0.5) / steps)).toInt().coerceIn(0, 255)
                    c.fillRect(mapX, y0, mapW, band / steps + 0.5f, bg or (a shl 24))
                }
            }
        }

        // One-way arrows on streets when zoomed in (like openstreetmap.org).
        val tilted = camTilt > 0.5
        // One-way arrows on the roads: turned off (rider's choice, 2026-12-20); kept behind this flag.
        if (showOneWay && !clear && net != null && !baseMap && !sat && (mpp <= 1.7 && (!tilted || mpp <= 1.5))) {
            val col = if (t.name == "night") 0xFF3E4C78.toInt() else 0xFF687B8F.toInt()
            var budget = 160
            for ((j, i) in visible.withIndex()) {
                val w = net.ways[i]
                if (w.oneway == 0 || w.roundabout || w.roadClass == RoadClass.PATH || w.roadClass.drawRank > 5) continue
                if (roadWidth(w, mpp) < 3.5f || (tilted && wayFar[j])) continue
                // Placed every P metres along the way from its first node (P from a 2^k ladder near 110 px), so the
                // arrows are fixed to the road: spacing them along the projected, thinned outline made them slide
                // whenever the set of drawn points changed.
                var period = 16.0
                while (period * 2 <= 110.0 * mpp) period *= 2
                if (period * 1.4 < 110.0 * mpp) period *= 2
                val nodes = w.nodes
                var acc = period / 2                                  // metres to the next arrow
                for (k in 0 until nodes.size - 1) {
                    val wa = net.xy[nodes[k]]; val wb = net.xy[nodes[k + 1]]
                    val lenM = hypot(wb.x - wa.x, wb.y - wa.y); if (lenM < 0.01) continue
                    if (acc > lenM) { acc -= lenM; continue }
                    val x0 = sx(wa); val y0 = sy(wa); val dx = sx(wb) - x0; val dy = sy(wb) - y0
                    val len = sqrt(dx * dx + dy * dy)
                    var sM = acc
                    while (sM <= lenM) {
                        val fr = (sM / lenM).toFloat(); sM += period
                        if (len < 0.5f) continue
                        val px = x0 + dx * fr; val py = y0 + dy * fr
                        // 3D: only the near half (above the focus row they shrink into clutter), bigger nearer.
                        // Everywhere on the map (3D: smaller with distance, none in the far strip under the horizon).
                        val gFar = if (tilted) (1f + (py - cy) / max(1f, h - cy) * 0.6f) else 1f
                        if (px > mapX && px < mapX + mapW && py > 0f && py < h && gFar >= 0.55f) {
                            val dir = if (w.oneway < 0) -1f else 1f
                            val ux = dx / len * dir; val uy = dy / len * dir
                            // Small and quiet: a 1.3 px stem and a filled head, ~8 px long.
                            val g = if (tilted) (1f + (py - cy) / max(1f, h - cy) * 0.6f) else 1f
                            val hx = px + ux * 4f * g; val hy = py + uy * 4f * g
                            c.polyline(floatArrayOf(px - ux * 4f * g, hx - ux * 1.5f * g), floatArrayOf(py - uy * 4f * g, hy - uy * 1.5f * g), 2, 1.3f * g, col)
                            c.fillPolygon(floatArrayOf(hx, hx - ux * 3.2f * g + uy * 2.2f * g, hx - ux * 3.2f * g - uy * 2.2f * g),
                                floatArrayOf(hy, hy - uy * 3.2f * g - ux * 2.2f * g, hy - uy * 3.2f * g + ux * 2.2f * g), 3, col)
                            budget--
                        }
                    }
                    acc = sM - lenM
                    if (budget <= 0) break
                }
                if (budget <= 0) break
            }
        }

        // Railways (MRT/LRT/PNR), like Google Maps: a thin light-grey line with small cross ties.
        if (net != null && !baseMap && !sat) {
            val railCol = if (night) 0xFF5E6A80.toInt() else 0xFFC3C7CD.toInt()
            // Each tie is one draw command, so only segments that can be on screen get them.
            var ties = 600
            val sx0 = mapX - 4f; val sx1 = mapX + mapW + 4f; val sy1 = h + 4f
            for ((i, f) in railXY.withIndex()) {
                val b = railBoxes[i]
                if (!inView(b, 8f)) continue
                val n = projectPath(f)
                c.polyline(bufX, bufY, n, 1.2f, railCol)
                // Ties fixed to the ground (every P metres, P from a 2^k ladder near 7 px) so they ride with the map.
                var period = 2f
                while (period * 2f <= 7f * mpp) period *= 2f
                if (period * 1.4f < 7f * mpp) period *= 2f
                var accM = 0f
                val n0 = f.size / 2
                for (k in 0 until n0 - 1) {
                    val wx0 = f[2 * k]; val wy0 = f[2 * k + 1]; val wdx = f[2 * k + 2] - wx0; val wdy = f[2 * k + 3] - wy0
                    val lenM = sqrt(wdx * wdx + wdy * wdy); if (lenM < 0.01f) continue
                    val x0 = sx(XY(wx0.toDouble(), wy0.toDouble())); val y0 = sy(XY(wx0.toDouble(), wy0.toDouble()))
                    val x1 = sx(XY((wx0 + wdx).toDouble(), (wy0 + wdy).toDouble())); val y1 = sy(XY((wx0 + wdx).toDouble(), (wy0 + wdy).toDouble()))
                    if ((x0 < sx0 && x1 < sx0) || (x0 > sx1 && x1 > sx1) || (y0 < -4f && y1 < -4f) || (y0 > sy1 && y1 > sy1)) { accM = (accM + lenM) % period; continue }
                    if (ties <= 0) break
                    val sl = hypot(x1 - x0, y1 - y0); if (sl < 0.01f) { accM = (accM + lenM) % period; continue }
                    val nx = -(y1 - y0) / sl * 2.4f; val ny = (x1 - x0) / sl * 2.4f      // half a tie, across the line
                    var s = (period - accM % period) % period
                    while (s < lenM && ties > 0) {
                        val fr = s / lenM
                        val px = x0 + (x1 - x0) * fr; val py = y0 + (y1 - y0) * fr
                        c.polyline(floatArrayOf(px - nx, px + nx), floatArrayOf(py - ny, py + ny), 2, 1f, railCol)
                        s += period; ties--
                    }
                    accM = (accM + lenM) % period
                }
            }
        }

        // Alternative routes (preview) under the selected one.
        val altFill = if (t.name == "night") 0xFF6B7380.toInt() else 0xFFAAB2BD.toInt()
        val altCasing = if (t.name == "night") 0xFF2E333A.toInt() else 0xFF7C8591.toInt()
        for ((i, alt) in sc.routes.withIndex()) {
            if (i == sc.selected) continue
            var n = 0
            for (p in alt.polyline.points) if (n < bufX.size) { val q = projection.toXY(p); bufX[n] = sx(q); bufY[n] = sy(q); n++ }
            c.polyline(bufX, bufY, n, 10f, altCasing)
            c.polyline(bufX, bufY, n, 7f, altFill)
        }

        // Route: travelled part greyed, remaining part bold blue with casing.
        val r = sc.routes.getOrNull(sc.selected)
        if (r != null) {
            if (cachedRoute !== r) { cachedRoute = r; cachedRouteXY = r.polyline.points.map { projection.toXY(it) } }
            val cum = r.polyline.cumulative
            // The blue part starts a little behind the rider (under the chevron), so the grey/blue join is hidden
            // by the chevron instead of cutting across the line at its middle.
            val backAlong = max(0.0, sc.along - 10.0 * mpp)
            val split = projection.toXY(r.polyline.pointAt(backAlong))
            var n = 0
            for (k in cachedRouteXY.indices) if (cum[k] <= backAlong && n < bufX.size - 1) { bufX[n] = sx(cachedRouteXY[k]); bufY[n] = sy(cachedRouteXY[k]); n++ }
            bufX[n] = sx(split); bufY[n] = sy(split); n++
            // The part already ridden: no wider than the line ahead (owner 2026-12-28: in 3D it was drawn up to
            // ~45 px under the arrow, bigger than the road ahead). Same width as the route, no perspective growth.
            if (n >= 2) c.polyline(bufX, bufY, n, (5.5 / mpp).toFloat().coerceIn(7f, 9f), t.routeTraveled)
            // Remaining route in runs of one level: flyovers a little brighter with a light edge, underpasses
            // dimmer, so the line is seen to climb or dive before the ramp.
            val hasLevels = r.levels != null
            // One colour on every level (a lighter flyover run read as a different, broken route).
            val up = t.route; val upEdge = t.routeCasing
            val down = t.route; val downEdge = t.routeCasing
            // Projected once, then drawn in two passes (all edges, then all fills): drawing each run edge+fill in
            // turn put the next run's edge over this run's fill, a dark notch at every level change.
            if (routePX.size < cachedRouteXY.size) { routePX = FloatArray(cachedRouteXY.size); routePY = FloatArray(cachedRouteXY.size) }
            var first = -1
            for (k in cachedRouteXY.indices) {
                if (cum[k] <= backAlong) continue
                if (first < 0) first = k
                routePX[k] = sx(cachedRouteXY[k]); routePY[k] = sy(cachedRouteXY[k])
            }
            val splitX = sx(split); val splitY = sy(split)
            // Like the phone's navigation line (6 pt + edge on a ~390 pt wide screen = ~7 px on the 480 px dash):
            // 7 px, a little wider only when zoomed very close (owner 2026-12-28: the old 9-18 px was too thick).
            val routeW = (5.5 / mpp).toFloat().coerceIn(7f, 9f)
            // Tilted: the ground is magnified toward the bottom of the screen (roads there are drawn wide), so
            // the line follows suit. Its width is the perspective factor of each row relative to the rider's;
            // drawn as one filled shape per level run (left edge out, right edge back) so the width changes
            // smoothly, with a disc at each bend for the join. Flat map: plain polylines.
            val tanT = if (camTilt > 0.02) sinT / cosT else 0.0
            val zRider = 1.0 - (cy - splitY) * tanT / camD
            // Half the perspective (square root): the far end of the line stays bold instead of a thread.
            fun wAt(py: Float): Float = if (tanT == 0.0) 1f else sqrt(((1.0 - (cy - py) * tanT / camD) / zRider).coerceIn(0.45, 2.4)).toFloat().coerceAtLeast(0.75f)
            // The pieces: on-screen segments spanning many rows are cut into ~18 px steps (a straight ground
            // line is straight on screen, so screen-space interpolation stays on the route).
            // Runs are keyed by Google's traffic on each segment (0 normal, 1 slow, 2 jammed; Route.traffic): one colour
            // on every road level (owner), orange / red where traffic is slow, like Google Maps.
            val tr = r.traffic
            fun trAt(seg: Int) = if (tr != null && seg >= 0 && seg < tr.size) tr[seg] else 0
            val pX = ArrayList<Float>(); val pY = ArrayList<Float>(); val pLv = ArrayList<Int>()
            pX += splitX; pY += splitY; pLv += trAt(first - 1)
            if (first >= 0) for (k in first until cachedRouteXY.size) {
                val lv = trAt(k - 1)
                val px = routePX[k]; val py = routePY[k]
                val lx = pX[pX.size - 1]; val ly = pY[pY.size - 1]
                val span = abs(py - ly)
                if (tanT != 0.0 && span > 18f && (py > -40f || ly > -40f) && (py < h + 40f || ly < h + 40f)) {
                    val m = (span / 18f).toInt() + 1
                    for (q in 1..m) { val f = q.toFloat() / m; pX += lx + (px - lx) * f; pY += ly + (py - ly) * f; pLv += lv }
                } else { pX += px; pY += py; pLv += lv }
            }
            val np = pX.size
            val ex = FloatArray(2 * np); val ey = FloatArray(2 * np)
            for (pass in 0..1) {
                val night = t.name == "night"
                fun colour(level: Int) = if (pass == 0) t.routeCasing
                    else when (level) { 2 -> if (night) 0xFFFF6E66.toInt() else 0xFFD93025.toInt(); 1 -> if (night) 0xFFFFB74D.toInt() else 0xFFF29900.toInt(); else -> t.route }
                val base = if (pass == 0) routeW + 2f else routeW
                // Run [i0, i1] of one level.
                fun run(i0: Int, i1: Int, level: Int) {
                    val cnt = i1 - i0 + 1
                    if (cnt < 2) return
                    val col = colour(level)
                    if (tanT == 0.0) {
                        for (i in i0..i1) { bufX[i - i0] = pX[i]; bufY[i - i0] = pY[i] }
                        c.polyline(bufX, bufY, cnt, base, col); return
                    }
                    // One convex quad per segment (its width at each end from the perspective) and a disc at each
                    // bend. The old single strip per run used only the next segment's direction at a vertex, so at
                    // a bend its outline crossed itself and left notches ("teeth") in the line (owner 2026-12-28).
                    val qx = FloatArray(4); val qy = FloatArray(4)
                    val W = c.width.toFloat()
                    for (i in i0 until i1) {
                        val x0 = pX[i]; val y0 = pY[i]; val x1 = pX[i + 1]; val y1 = pY[i + 1]
                        if ((x0 < -30f && x1 < -30f) || (x0 > W + 30f && x1 > W + 30f) || (y0 < -30f && y1 < -30f) || (y0 > h + 30f && y1 > h + 30f)) continue
                        var dx = x1 - x0; var dy = y1 - y0
                        val len = sqrt(dx * dx + dy * dy); if (len < 1e-3f) continue
                        dx /= len; dy /= len
                        val h0 = base * wAt(y0) * 0.5f; val h1 = base * wAt(y1) * 0.5f
                        qx[0] = x0 - dy * h0; qy[0] = y0 + dx * h0
                        qx[1] = x1 - dy * h1; qy[1] = y1 + dx * h1
                        qx[2] = x1 + dy * h1; qy[2] = y1 - dx * h1
                        qx[3] = x0 + dy * h0; qy[3] = y0 - dx * h0
                        c.fillPolygon(qx, qy, 4, col)
                    }
                    for (i in i0 + 1 until i1) {
                        val ax = pX[i] - pX[i - 1]; val ay = pY[i] - pY[i - 1]; val bx = pX[i + 1] - pX[i]; val by = pY[i + 1] - pY[i]
                        val cross = ax * by - ay * bx; val dot = ax * bx + ay * by
                        if (abs(atan2(cross, dot)) > 0.03 && pX[i] > -30f && pX[i] < W + 30f && pY[i] > -30f && pY[i] < h + 30f)
                            c.fillCircle(pX[i], pY[i], base * wAt(pY[i]) * 0.5f, col)
                    }
                }
                var i0 = 0
                for (i in 1 until np) if (pLv[i] != pLv[i0]) { run(i0, i, pLv[i0]); i0 = i }
                run(i0, np - 1, pLv[i0])
            }
            // Next-maneuver arrow drawn on the road (Google-style).
            val m = sc.next
            if (!overview && m != null && !m.type.isArrival && m.type != ManeuverType.DEPART && sc.distToNext < 400) {
                val a0 = max(sc.along, m.along - 22.0)
                val keepType = m.type == ManeuverType.KEEP_LEFT || m.type == ManeuverType.KEEP_RIGHT
                val bend = if (keepType) Geo.angleDiff(r.polyline.bearingAt(max(0.0, m.along - 10.0)), r.polyline.bearingAt(min(r.length, m.along + 30.0))) else 0.0
                val keep = false                                   // the arrow stays inside the line (no lean)
                val a1 = min(r.length, m.along + (if (keepType) 0.0 else 18.0))
                val pts = ArrayList(r.polyline.slice(a0, a1).map { projection.toXY(it) })
                if (keep && pts.size >= 2) {
                    // Keep left/right: the route is all but straight here, so the arrow itself leans to that side
                    // (same picture as the fork on the card) instead of pointing straight on.
                    val side = if (m.type == ManeuverType.KEEP_LEFT) -1.0 else 1.0
                    val brg = Geo.toRad(r.polyline.bearingAt(m.along) + side * 28.0)
                    val e = pts.last()
                    pts += XY(e.x + sin(brg) * 9.0, e.y + cos(brg) * 9.0)
                    pts += XY(e.x + sin(brg) * 16.0, e.y + cos(brg) * 16.0)
                }
                var k = 0
                for (p in pts) { if (k < bufX.size) { bufX[k] = sx(p); bufY[k] = sy(p); k++ } }
                // Keep left/right (the card shows a fork): the tip bends 28 deg toward that side on screen, short
                // enough that the head stays inside the blue line.
                var headK = 0.4f
                if (keepType && k >= 2 && k < bufX.size) {
                    var ux = bufX[k - 1] - bufX[k - 2]; var uy = bufY[k - 1] - bufY[k - 2]
                    val ul = sqrt(ux * ux + uy * uy)
                    if (ul > 0.01f) {
                        ux /= ul; uy /= ul
                        val sgn = if (m.type == ManeuverType.KEEP_LEFT) 1f else -1f      // left of travel = (uy, -ux)
                        val a = Geo.toRad(28.0).toFloat(); val ca = cos(a); val sa = sin(a)
                        val dx = ux * ca + uy * sgn * sa; val dy = uy * ca - ux * sgn * sa
                        val ext = routeW * 0.55f * wAt(bufY[k - 1]).coerceIn(0.45f, 1.6f)
                        // The other branch: straight on, lighter, no head (drawn first, under ours).
                        val fw = routeW * 0.36f * wAt(bufY[k - 1]).coerceIn(0.45f, 1.6f)
                        val b2 = Geo.toRad(24.0).toFloat(); val cb = cos(b2); val sb = sin(b2)
                        val ox = ux * cb - uy * sgn * sb; val oy = uy * cb + ux * sgn * sb          // other side
                        c.polyline(floatArrayOf(bufX[k - 1], bufX[k - 1] + ox * ext * 1.1f), floatArrayOf(bufY[k - 1], bufY[k - 1] + oy * ext * 1.1f), 2, fw, 0x99FFFFFF.toInt())
                        bufX[k] = bufX[k - 1] + dx * ext; bufY[k] = bufY[k - 1] + dy * ext; k++
                        headK = 0.3f
                    }
                }
                if (k >= 2) {
                    // Sized with the road under it: in 3D a turn far ahead is small, like the line it sits on.
                    // Google's arrow: a fat white body inside the blue line (about half its width) ending in a
                    // wide filled head as broad as the line, with a thin dark edge; sized with the line under it.
                    val f = wAt(bufY[k - 1]).coerceIn(0.45f, 1.6f)
                    val body = routeW * 0.36f * f
                    c.polyline(bufX, bufY, k, body + 2f, t.maneuverArrowCasing)
                    c.polyline(bufX, bufY, k, body, t.maneuverArrow)
                    // Head: 2 x size wide, so 0.4 keeps it (with its edge) inside the line.
                    arrowHead(c, bufX[k - 2], bufY[k - 2], bufX[k - 1], bufY[k - 1], routeW * headK * f, t.maneuverArrow, t.maneuverArrowCasing)
                }
            }
        }

        // Street names along the roads.
        val riderX = sx(me); val riderY = sy(me)
        viewInfo = doubleArrayOf(riderX.toDouble(), riderY.toDouble(), mpp, camHeading, camTilt)
        // Turn bubble pinned to the next turn's point (Google style): icon + exit / street, pointer at the spot.
        val bubbleBox = if (!overview && r != null) drawTurnBubble(c, sc, r, t, projection, mapX, mapW, h, riderX, riderY, ::sx, ::sy) else null
        val routeAhead = if (r != null && !overview) {
            val cum = r.polyline.cumulative
            val out = ArrayList<XY>(); out += projection.toXY(r.polyline.pointAt(sc.along))
            for (k in cachedRouteXY.indices) if (cum[k] > sc.along && cum[k] < sc.along + 1500) out += cachedRouteXY[k]
            out
        } else null
        turnStreet = sc.next?.street ?: ""
        if (net != null) drawLabels(c, net, visible, t, sat, mpp, mapX, mapW, h, riderX, riderY, ::sx, ::sy, sc.street, bubbleBox, routeAhead)

        // Route time chips (preview), each placed where its route is furthest from the others.
        val chipBoxes = ArrayList<FloatArray>()
        for ((i, alt) in sc.routes.withIndex()) {
            val label = routeLabels.getOrNull(i) ?: continue
            var bestA = alt.length * 0.5; var bestD = -1.0
            for (k in 1..19) {
                val a = alt.length * k / 20.0
                val q = alt.polyline.pointAt(a)
                var dmin = Double.MAX_VALUE
                for ((j, o) in sc.routes.withIndex()) if (j != i) {
                    var m = 0.0
                    while (m <= o.length) { dmin = min(dmin, Geo.distance(q, o.polyline.pointAt(m))); m += o.length / 30 }
                }
                if (sc.routes.size == 1) dmin = 1.0 - abs(k - 10) / 10.0
                if (dmin > bestD) { bestD = dmin; bestA = a }
            }
            val q = projection.toXY(alt.polyline.pointAt(bestA))
            val lx = sx(q); var ly = sy(q)
            val tw = c.textWidth(label, 12f, true) + 16f
            // Nudge down if it would sit on another chip.
            while (chipBoxes.any { it[0] < lx + tw / 2 && lx - tw / 2 < it[2] && it[1] < ly && ly - 22f < it[3] }) ly += 22f
            chipBoxes += floatArrayOf(lx - tw / 2, ly - 22f, lx + tw / 2, ly)
            val sel = i == sc.selected
            card(c, lx - tw / 2, ly - 22f, tw, 20f, 10f, if (sel) t.route else t.barBg)
            c.text(label, lx, ly - 8f, 12f, if (sel) 0xFFFFFFFF.toInt() else t.barText, true, TextAlign.CENTER)
        }

        // Destination marker.
        if (r != null) { val d = projection.toXY(r.destination); drawPin(c, sx(d), sy(d), t) }

        // Rider chevron, rotated by how far the map heading differs from the travel heading.
        drawRider(c, riderX, riderY, t, sc.lost, sc.riderHeading - camHeading, cos(theta).toFloat())
        if (sc.status == NavStatus.ARRIVED && r != null) {
            // Destination on top of the rider, with a halo.
            val d = projection.toXY(r.destination)
            val px = sx(d); val py = sy(d)
            c.fillCircle(px, py, 22f, (t.accent and 0x00FFFFFF) or 0x40000000)
            c.fillCircle(px, py, 12f, (t.accent and 0x00FFFFFF) or 0x60000000)
            drawPin(c, px, py, t)
        }

        if (!sc.preview) {
            // (No current-road label under the rider: the road names are on the map itself.)

        }

        if (baseMap) c.text("© Esri", mapX + mapW - 6f, h - 4f, 8f, if (night) 0xCCFFFFFF.toInt() else 0xCC000000.toInt(), false, TextAlign.RIGHT)
        if (sat) c.text("Imagery © Esri", mapX + mapW - 6f, h - 4f, 8f, 0xCCFFFFFF.toInt(), false, TextAlign.RIGHT)

        // Status banner on top of the map.
        val banner = when (sc.status) {
            NavStatus.GPS_LOST -> "GPS signal lost"
            NavStatus.OFF_ROUTE -> "Recalculating…"
            NavStatus.REROUTING -> "Recalculating…"
            else -> null
        }
        if (banner != null && !sc.preview) {
            // Full screen: sits right of the maneuver card.
            val bx0 = mapX + 8f
            val bw = (if (fullScreen && cardLeft > 0f) cardLeft - 8f else mapX + mapW - 8f) - bx0
            card(c, bx0, 8f, bw, 28f, 14f, t.warnBg)
            c.text(c.fit(banner, 15f, true, bw - 20), bx0 + bw / 2, 27f, 15f, t.warnText, true, TextAlign.CENTER)
        }
        c.resetClip()
    }

    /**
     * Web-Mercator raster tiles under the map, level-of-detail by screen size (like real map apps): a tile is
     * split into its 4 children at the next zoom while it covers more than ~300 px on screen, so the road
     * near you is sharp and the far distance in the 3-D view uses a few coarse tiles. Each drawn tile is
     * placed with affine transforms (two exact triangles per piece when tilted, so perspective has no gaps).
     * [coarse] stops 3 levels early: a quick-loading layer that fills gaps while sharp tiles download.
     */
    private fun drawTiles(
        c: DashCanvas, projection: LocalProjection, ctrX: Double, ctrY: Double, mpp: Double, radiusM: Double,
        mapX: Float, mapW: Float, h: Float, sx: (XY) -> Float, sy: (XY) -> Float, coarse: Boolean, url: String,
    ) {
        val ctr = projection.toLatLng(XY(ctrX, ctrY))
        val latR = Geo.toRad(ctr.lat)
        val zMax = (ceil(ln(156543.03 * cos(latR) / mpp) / ln(2.0)).toInt() - if (coarse) 3 else 0).coerceIn(3, 19)
        val z0 = (zMax - 5).coerceAtLeast(2)
        val tilted = camTilt > 0.02
        fun lon(x: Double, n: Int) = x / n * 360.0 - 180.0
        fun lat(y: Double, n: Int) = Geo.toDeg(atan(sinh(PI * (1 - 2.0 * y / n))))
        fun corner(fx: Double, fy: Double, n: Int): XY = projection.toXY(LatLng(lat(fy, n), lon(fx, n)))
        var budget = 700                                            // max tile draws per layer per frame

        // Piece = tile-space square (u, v, size) of tile (x, y, z). Split until it is (nearly) affine on screen.
        fun piece(tileUrl: String, x: Int, y: Int, n: Int, u: Float, v: Float, size: Float, depth: Int) {
            val fx = x + u / 256.0; val fy = y + v / 256.0; val st = size / 256.0
            val nw = corner(fx, fy, n); val ne = corner(fx + st, fy, n); val sw = corner(fx, fy + st, n); val se = corner(fx + st, fy + st, n)
            val ox = sx(nw); val oy = sy(nw); val ex = sx(ne); val ey = sy(ne)
            val wx = sx(sw); val wy = sy(sw); val qx = sx(se); val qy = sy(se)
            if (maxOf(ox, ex, wx, qx) < mapX || minOf(ox, ex, wx, qx) > mapX + mapW || maxOf(oy, ey, wy, qy) < 0f || minOf(oy, ey, wy, qy) > h) return
            val err = hypot(qx - (ex + wx - ox), qy - (ey + wy - oy))          // how far from a parallelogram
            if (tilted && err > 1.5f && depth < 5 && size > 8f) {
                val hs = size / 2
                piece(tileUrl, x, y, n, u, v, hs, depth + 1); piece(tileUrl, x, y, n, u + hs, v, hs, depth + 1)
                piece(tileUrl, x, y, n, u, v + hs, hs, depth + 1); piece(tileUrl, x, y, n, u + hs, v + hs, hs, depth + 1)
                return
            }
            if (budget-- <= 0) return
            if (!tilted) {
                val a = (ex - ox) / size; val b = (ey - oy) / size; val cc = (wx - ox) / size; val d = (wy - oy) / size
                c.tile(tileUrl, u - 0.6f, v - 0.6f, u + size + 0.6f, v - 0.6f, u - 0.6f, v + size + 0.6f,
                    a, b, cc, d, ox - a * u - cc * v, oy - b * u - d * v, quad = true)
                return
            }
            run {
                val a = (ex - ox) / size; val b = (ey - oy) / size; val cc = (wx - ox) / size; val d = (wy - oy) / size
                c.tile(tileUrl, u - 0.7f, v - 0.7f, u + size + 1.4f, v - 0.7f, u - 0.7f, v + size + 1.4f,
                    a, b, cc, d, ox - a * u - cc * v, oy - b * u - d * v, quad = false)
            }
            run {
                val a = (qx - wx) / size; val b = (qy - wy) / size; val cc = (qx - ex) / size; val d = (qy - ey) / size
                c.tile(tileUrl, u + size + 0.7f, v + size + 0.7f, u - 1.4f, v + size + 0.7f, u + size + 0.7f, v - 1.4f,
                    a, b, cc, d, qx - a * (u + size) - cc * (v + size), qy - b * (u + size) - d * (v + size), quad = false)
            }
        }

        // Quadtree: refine while the tile is big on screen.
        fun node(x: Int, y: Int, z: Int) {
            val n = 1 shl z
            if (y < 0 || y >= n) return
            val nw = corner(x.toDouble(), y.toDouble(), n); val ne = corner(x + 1.0, y.toDouble(), n)
            val sw = corner(x.toDouble(), y + 1.0, n); val se = corner(x + 1.0, y + 1.0, n)
            val xs = floatArrayOf(sx(nw), sx(ne), sx(sw), sx(se)); val ys = floatArrayOf(sy(nw), sy(ne), sy(sw), sy(se))
            if (xs.max() < mapX || xs.min() > mapX + mapW || ys.max() < 0f || ys.min() > h) return
            val edge = maxOf(hypot(xs[1] - xs[0], ys[1] - ys[0]), hypot(xs[2] - xs[0], ys[2] - ys[0]),
                hypot(xs[3] - xs[2], ys[3] - ys[2]), hypot(xs[3] - xs[1], ys[3] - ys[1]))
            if (z < zMax && edge > 300f) {
                node(2 * x, 2 * y, z + 1); node(2 * x + 1, 2 * y, z + 1); node(2 * x, 2 * y + 1, z + 1); node(2 * x + 1, 2 * y + 1, z + 1)
                return
            }
            val xw = ((x % n) + n) % n
            piece(url.replace("{z}", z.toString()).replace("{x}", xw.toString()).replace("{y}", y.toString()), x, y, n, 0f, 0f, 256f, 0)
        }

        val n0 = 1 shl z0
        fun tx(lon: Double) = (lon + 180.0) / 360.0 * n0
        fun ty(lat: Double): Double { val r = Geo.toRad(lat); return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * n0 }
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * cos(latR))
        val x0 = floor(tx(ctr.lon - dLon)).toInt(); val x1 = floor(tx(ctr.lon + dLon)).toInt()
        val y0 = floor(ty(ctr.lat + dLat)).toInt(); val y1 = floor(ty(ctr.lat - dLat)).toInt()
        if ((x1 - x0 + 1) * (y1 - y0 + 1) > 64) return
        for (y in y0..y1) for (x in x0..x1) node(x, y, z0)
    }

    /** Level hint for the small turn card: "Take the underpass" -> "Underpass" (the card is narrow). */
    private fun shortLevelHint(h: String): String = when (h) {
        app.pillion.nav.guidance.RouteLevels.FLYOVER -> "Flyover"
        app.pillion.nav.guidance.RouteLevels.UNDERPASS -> "Underpass"
        else -> h.removePrefix("Take the ").removePrefix("Stay at ").replaceFirstChar { it.uppercase() }
    }

    /** [s] on one line, or two lines broken between words; only a single word longer than the line is shortened. */
    private fun wrap2(c: DashCanvas, s: String, size: Float, bold: Boolean, maxW: Float): List<String> {
        if (c.textWidth(s, size, bold) <= maxW) return listOf(s)
        val words = s.split(' ').filter { it.isNotEmpty() }
        var first = ""; var i = 0
        while (i < words.size) {
            val next = if (first.isEmpty()) words[i] else "$first ${words[i]}"
            if (c.textWidth(next, size, bold) > maxW) break
            first = next; i++
        }
        if (first.isEmpty()) return listOf(c.fit(s, size, bold, maxW))
        val rest = words.drop(i).joinToString(" ")
        return if (rest.isEmpty()) listOf(first) else listOf(first, c.fit(rest, size, bold, maxW))
    }

    /** Liang–Barsky: parameter range [t0, t1] of segment (x0,y0)-(x1,y1) inside the rectangle, or null. */
    private fun clipT(x0: Float, y0: Float, x1: Float, y1: Float, l: Float, t: Float, r: Float, b: Float): FloatArray? {
        var t0 = 0f; var t1 = 1f
        val dx = x1 - x0; val dy = y1 - y0
        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(x0 - l, r - x0, y0 - t, b - y0)
        for (i in 0 until 4) {
            if (p[i] == 0f) { if (q[i] < 0f) return null; continue }
            val u = q[i] / p[i]
            if (p[i] < 0f) { if (u > t1) return null; if (u > t0) t0 = u } else { if (u < t0) return null; if (u < t1) t1 = u }
        }
        return floatArrayOf(t0, t1)
    }

    /**
     * Each street joined into continuous node chains (OSM splits one street into many short ways, often each
     * too short for its own name). Built once per network.
     */
    /** Highest road class of each street name. */
    private val streetClass: Map<String, RoadClass> by lazy {
        val out = HashMap<String, RoadClass>()
        network?.ways?.forEach { w -> if (w.name.isNotBlank()) { val o = out[w.name]; if (o == null || w.roadClass.drawRank > o.drawRank) out[w.name] = w.roadClass } }
        out
    }

    private val streetChains: Map<String, List<IntArray>> by lazy {
        val out = HashMap<String, List<IntArray>>()
        val net = network ?: return@lazy out
        val byName = HashMap<String, MutableList<IntArray>>()
        for (w in net.ways) if (w.name.isNotBlank()) byName.getOrPut(w.name) { ArrayList() } += w.nodes
        for ((name, parts) in byName) {
            val left = ArrayList(parts)
            val chains = ArrayList<IntArray>()
            while (left.isNotEmpty()) {
                val ch = ArrayDeque<Int>(); left.removeAt(0).forEach { ch.addLast(it) }
                var grown = true
                while (grown) {
                    grown = false
                    val it = left.iterator()
                    while (it.hasNext()) {
                        val r = it.next()
                        when {
                            r.first() == ch.last() -> { for (k in 1 until r.size) ch.addLast(r[k]) }
                            r.last() == ch.last() -> { for (k in r.size - 2 downTo 0) ch.addLast(r[k]) }
                            r.last() == ch.first() -> { for (k in r.size - 2 downTo 0) ch.addFirst(r[k]) }
                            r.first() == ch.first() -> { for (k in 1 until r.size) ch.addFirst(r[k]) }
                            else -> continue
                        }
                        it.remove(); grown = true
                    }
                }
                chains += ch.toIntArray()
            }
            out[name] = chains
        }
        out
    }

    /** A street name laid along a piece of road (world coordinates), so it moves and bends with the map. */
    private class Label(val name: String, var pts: List<XY>, var alpha: Float, var shown: Boolean, var mx: Float, var my: Float) {
        /** World point under the middle of the text (the stretch [pts] is longer than the text). */
        var anchor: XY = pts[pts.size / 2]
        /** Off the map or no longer fitting: a new stretch may be chosen for the name (while this one fades). */
        var gone = false
    }
    private val labels = LinkedHashMap<String, Label>()
    private val shortNames = HashMap<String, String>()
    /** Street name as Google writes it on the map: "Tandang Sora Avenue" -> "Tandang Sora Ave", "Street" -> "St". */
    private fun shortName(n: String): String = shortNames.getOrPut(n) {
        var s = n.trim()
        val words = listOf("Street" to "St", "Avenue" to "Ave", "Road" to "Rd", "Boulevard" to "Blvd", "Drive" to "Dr",
            "Extension" to "Ext", "Highway" to "Hwy", "Circle" to "Cir", "Lane" to "Ln", "Expressway" to "Expy",
            "Northbound" to "NB", "Southbound" to "SB", "Service Road" to "Service Rd")
        for ((a, b) in words) s = s.replace(Regex("\\b$a\\b"), b)
        s
    }
    private var labelT = 0L
    /** Names that just faded out: no new spot before this time (a name that leaves comes back later, not at once). */
    private val labelCooldown = HashMap<String, Long>()

    /** Screen polyline helper: points + cumulative lengths. */
    private class SPath(val x: FloatArray, val y: FloatArray, val w: List<XY>) {
        val cum = FloatArray(x.size).also { for (i in 1 until x.size) it[i] = it[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1]) }
        val length get() = cum.last()
        fun seg(s: Float): Int { var i = 1; while (i < x.size - 1 && cum[i] < s) i++; return i }
        fun at(s: Float): FloatArray {
            val i = seg(s); val l = cum[i] - cum[i - 1]
            val f = if (l > 0f) ((s - cum[i - 1]) / l).coerceIn(0f, 1f) else 0f
            return floatArrayOf(x[i - 1] + (x[i] - x[i - 1]) * f, y[i - 1] + (y[i] - y[i - 1]) * f,
                atan2(y[i] - y[i - 1], x[i] - x[i - 1]), f, i.toFloat())
        }
        fun worldAt(s: Float): XY {
            val a = at(s); val i = a[4].toInt(); val f = a[3]
            return XY(w[i - 1].x + (w[i].x - w[i - 1].x) * f, w[i - 1].y + (w[i].y - w[i - 1].y) * f)
        }
        /** Arc position (screen px along the path) of world point [a], which lies on the path. */
        fun arcOf(a: XY): Float {
            var best = 0f; var bestD = Double.MAX_VALUE
            for (i in 1 until w.size) {
                val dx = w[i].x - w[i - 1].x; val dy = w[i].y - w[i - 1].y
                val l2 = dx * dx + dy * dy
                val f = if (l2 < 1e-9) 0.0 else (((a.x - w[i - 1].x) * dx + (a.y - w[i - 1].y) * dy) / l2).coerceIn(0.0, 1.0)
                val ex = w[i - 1].x + dx * f - a.x; val ey = w[i - 1].y + dy * f - a.y
                val d = ex * ex + ey * ey
                if (d < bestD) { bestD = d; best = cum[i - 1] + (cum[i] - cum[i - 1]) * f.toFloat() }
            }
            return best
        }
        /** World points of the stretch [s0, s1]. */
        fun worldSlice(s0: Float, s1: Float): List<XY> {
            val out = arrayListOf(worldAt(s0))
            for (i in 1 until x.size - 1) if (cum[i] > s0 && cum[i] < s1) out += w[i]
            out += worldAt(s1)
            return out
        }
        /** Largest direction change between consecutive pieces inside [s0, s1] (radians). */
        fun maxTurn(s0: Float, s1: Float): Double {
            var prev = Double.NaN; var m = 0.0
            for (i in 1 until x.size) {
                if (cum[i] <= s0 || cum[i - 1] >= s1 || cum[i] - cum[i - 1] < 0.5f) continue
                val a = atan2((y[i] - y[i - 1]).toDouble(), (x[i] - x[i - 1]).toDouble())
                if (!prev.isNaN()) { var d = abs(a - prev); if (d > PI) d = 2 * PI - d; m = max(m, d) }
                prev = a
            }
            return m
        }
        /** Total bend over [s0, s1]: the sum of all direction changes (radians). A name over a tight loop made of
         *  many small bends gets unreadable even when each bend alone is small. */
        fun totalTurn(s0: Float, s1: Float): Double {
            var prev = Double.NaN; var m = 0.0
            for (i in 1 until x.size) {
                if (cum[i] <= s0 || cum[i - 1] >= s1 || cum[i] - cum[i - 1] < 0.5f) continue
                val a = atan2((y[i] - y[i - 1]).toDouble(), (x[i] - x[i - 1]).toDouble())
                if (!prev.isNaN()) { var d = abs(a - prev); if (d > PI) d = 2 * PI - d; m += d }
                prev = a
            }
            return m
        }
    }

    /**
     * Street names along the roads, bent to follow the road (letter by letter, like Google Maps). A name stays
     * on its piece of road while that still fits; when it scrolls off or gets blocked it moves straight to
     * another visible piece of the same street. New names only take free space; names fade in and out.
     */
    /** Street of the next turn (its name is shown on the map even when it is a small street). */
    private var turnStreet = ""

    private fun drawLabels(
        c: DashCanvas, net: RoadNetwork, visible: List<Int>, t: DashTheme, sat: Boolean, mpp: Double,
        mapX: Float, mapW: Float, h: Float, riderX: Float, riderY: Float, sx: (XY) -> Float, sy: (XY) -> Float,
        currentStreet: String = "", reserved: FloatArray? = null, routeAhead: List<XY>? = null,
    ) {
        val size = if (clear) 13.5f else 12.5f
        // Small streets get Google's smaller label text, so their names fit on short blocks.
        fun sizeOf(name: String): Float = if ((streetClass[name]?.drawRank ?: 0) >= 3) size else if (clear) 11.5f else 10.5f
        fun tw(name: String) = c.textWidth(shortName(name), sizeOf(name), true)
        val color = if (sat) 0xFFFFFFFF.toInt() else if (clear && t.name != "night") 0xFF1B2430.toInt() else t.label
        val halo = if (sat) 0xD0000000.toInt() else t.labelHalo
        val dt = ((camT - labelT).coerceIn(0L, 500L)) / 1000f
        labelT = camT
        val fade = dt / 0.3f
        val maxTurn = 0.75                                                        // ~43° between pieces
        val maxBend = 1.1                                                         // ~63° over the whole name

        val placed = ArrayList<FloatArray>()
        if (fullScreen) {
            if (cardRight > 0f) placed += floatArrayOf(if (cardLeft > 0f) cardLeft - 4f else 0f, 0f, cardRight + 4f, cardBottom + 4f)
            // The trip pill (only while navigating with the trip not on the dash's own bar): its real size. A
            // fixed 260 x 120 px box here, kept even in free ride, covered the rider's road and the lower map,
            // so most streets never got a name.
            if (cardRight > 0f && !tripInDashBar) placed += floatArrayOf(mapX + mapW / 2 - 110f, h - dashBarH - 46f, mapX + mapW / 2 + 110f, h)
        }
        placed += floatArrayOf(mapX, h - dashBarH, mapX + mapW, h)                       // dash road bar
        if (reserved != null) placed += reserved                                         // turn bubble
        placed += floatArrayOf(mapX, 64f, mapX + 56f, 152f)                              // dash +/- buttons
        placed += floatArrayOf(riderX - 14f, riderY - 16f, riderX + 14f, riderY + 14f)       // the chevron itself
        fun free(b: FloatArray) = placed.none { it[0] < b[2] && b[0] < it[2] && it[1] < b[3] && b[1] < it[3] }
        /** A new spot needs room to spare: the camera still eases after it is chosen, and a name that is placed
         *  touching the rider or a card would be hidden again a few frames later. */
        fun freeWithMargin(b: FloatArray) = free(floatArrayOf(b[0] - 12f, b[1] - 12f, b[2] + 12f, b[3] + 12f))
        val l0 = mapX + 12f; val t0 = 8f; val r0 = mapX + mapW - 12f; val b0 = h - 8f

        fun boxOf(p: SPath, s0: Float, s1: Float): FloatArray {
            var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            var s = s0
            while (true) {
                val a = p.at(min(s, s1))
                x0 = min(x0, a[0]); y0 = min(y0, a[1]); x1 = max(x1, a[0]); y1 = max(y1, a[1])
                if (s >= s1) break
                s += 8f
            }
            return floatArrayOf(x0 - 6f, y0 - 6f, x1 + 6f, y1 + 6f)
        }

        // Visible named streets, major roads first. Small streets only when it is the road you are on or the one
        // you turn into next (owner 2026-12-28: the dash shows navigation, not every side-street name).
        val names = LinkedHashSet<String>()
        for (i in visible.asReversed()) {
            val w = net.ways[i]
            if (w.name.isNotBlank() && (w.roadClass.drawRank >= 3 || w.name == currentStreet || w.name == turnStreet)) names += w.name
        }

        /** On-screen pieces of street [name]: its chains projected and clipped to the map area. */
        fun pieces(name: String): List<SPath> {
            val out = ArrayList<SPath>()
            // The road under the rider: its name goes on the route line (EDSA has two carriageways; the name
            // on the other one, beside the blue line, looked misplaced).
            val chains: List<List<XY>> = if (name == currentStreet && routeAhead != null && routeAhead.size >= 2) listOf(routeAhead)
                else (streetChains[name] ?: return out).map { nodes -> nodes.map { net.xy[it] } }
            for (wx in chains) {
                val px = FloatArray(wx.size) { sx(wx[it]) }; val py = FloatArray(wx.size) { sy(wx[it]) }
                var cx = ArrayList<Float>(); var cy = ArrayList<Float>(); var cw = ArrayList<XY>()
                fun flush() { if (cx.size >= 2) out += SPath(cx.toFloatArray(), cy.toFloatArray(), cw); cx = ArrayList(); cy = ArrayList(); cw = ArrayList() }
                for (i in 0 until wx.size - 1) {
                    val cl = clipT(px[i], py[i], px[i + 1], py[i + 1], l0, t0, r0, b0)
                    if (cl == null) { flush(); continue }
                    fun add(tt: Float) {
                        cx += px[i] + (px[i + 1] - px[i]) * tt; cy += py[i] + (py[i + 1] - py[i]) * tt
                        cw += XY(wx[i].x + (wx[i + 1].x - wx[i].x) * tt, wx[i].y + (wx[i + 1].y - wx[i].y) * tt)
                    }
                    if (cx.isEmpty() || cl[0] > 0f) { flush(); add(cl[0]) }
                    add(cl[1])
                    if (cl[1] < 1f) flush()
                }
                flush()
            }
            return out
        }

        /** Best free, gently curving stretch of [name] that fits the text, nearest to (prefX, prefY). */
        fun findSpot(name: String, tw: Float, prefX: Float, prefY: Float): Array<Any>? {
            val need = tw + 8f
            var best: Array<Any>? = null; var bestD = Float.MAX_VALUE
            for (p in pieces(name)) {
                if (p.length < need) continue
                var s = 0f
                while (s + need <= p.length) {
                    if (p.maxTurn(s, s + need) <= maxTurn && p.totalTurn(s, s + need) <= maxBend) {
                        val mid = p.at(s + need / 2)
                        val d = hypot(mid[0] - prefX, mid[1] - prefY)
                        if (d < bestD) {
                            val box = boxOf(p, s, s + need)
                            // Keep a stretch 1.7x the text (where the road allows): zooming out later must not
                            // make the name "not fit" and lose its place.
                            // A long stretch (the text is centred on its anchor): later camera moves, zoom and
                            // perspective must not make the name "not fit" and vanish while it is still on screen.
                            val e0 = max(0f, s - need * 2f); val e1 = min(p.length, s + need * 3f)
                            // Room to spare preferred; a tight fit (no margin) only if nothing better turns up.
                            val roomy = freeWithMargin(box)
                            val dd = if (roomy) d else d + 400f
                            if (dd < bestD && (roomy || free(box))) { bestD = dd; best = arrayOf(p.worldSlice(e0, e1), box, mid[0], mid[1], p.worldAt(s + need / 2)) }
                        }
                    }
                    s += 12f
                }
            }
            return best
        }

        fun project(l: Label): SPath = SPath(FloatArray(l.pts.size) { sx(l.pts[it]) }, FloatArray(l.pts.size) { sy(l.pts[it]) }, l.pts)

        // 1) Keep labels where they are (glued to their stretch of road, like Google Maps) as long as their middle
        //    is still on the map and nothing overlaps them; a label slides off the edge rather than jumping to a new
        //    spot. Only when it has left the map, or no longer fits, is it moved along its street.
        for (l in labels.values) {
            val tw = tw(l.name)
            val p = project(l)
            val sa = p.arcOf(l.anchor)
            val mid0 = p.at(sa)
            val inside = mid0[0] in (mapX + 4f)..(mapX + mapW - 4f) && mid0[1] in 4f..(h - dashBarH - 4f)
            val s0 = max(0f, sa - tw / 2); val s1 = min(p.length, sa + tw / 2)
            // A placed name stays as long as its middle is on the map: no length / curve / "road still drawn"
            // tests any more (each made names vanish in plain view as the camera moved). Only being covered by
            // the rider, a card, the bubble or an older name hides it.
            val fits = inside
            if (fits) {
                val box = boxOf(p, s0, s1)
                if (free(box)) {
                    l.mx = mid0[0]; l.my = mid0[1]
                    l.shown = true; placed += box; continue
                }
                // Under the rider, a card or another name: fade out where it is (it comes back once clear). Moving
                // it to the nearest free stretch instead made names crawl along the road beside the rider.
                l.shown = false; continue
            }
            // Off the map (or squeezed to nothing by the perspective): fade out where it is. The name is never
            // moved while it can still be seen; once it has gone it may be placed again, after a pause.
            l.shown = false
        }

        // 2) New names in the remaining space, nearest the map centre.
        var active = labels.values.count { it.shown }
        val ccx = mapX + mapW / 2; val ccy = h / 2
        // At most a few searches per frame (each projects the street's chains): with the whole 3D screen drawn
        // there are dozens of named streets, and trying all of them every frame cost several ms.
        var tries = 0
        for (name in names) {
            if (active >= 14 || tries >= 3) break
            if (labels.containsKey(name)) continue
            if ((labelCooldown[name] ?: 0L) > camT) continue
            tries++
            labelCooldown[name] = camT + 700                     // not tried again for a moment if it finds no spot
            val r = findSpot(name, tw(name), ccx, ccy) ?: continue
            placed += r[1] as FloatArray
            @Suppress("UNCHECKED_CAST")
            labels[name] = Label(name, r[0] as List<XY>, 0f, true, r[2] as Float, r[3] as Float).also { it.anchor = r[4] as XY }
            active++
        }

        // 3) Fade, then draw each name letter by letter along its road: all halos first, then all letters.
        val iter = labels.values.iterator()
        val draw = ArrayList<Pair<Label, SPath>>()
        while (iter.hasNext()) {
            val l = iter.next()
            l.alpha = if (l.shown) min(1f, l.alpha + fade) else l.alpha - fade
            if (l.alpha <= 0f) { iter.remove(); labelCooldown[l.name] = camT + (if (l.name == currentStreet) 60000 else 2000); continue }
            var p = project(l)
            if (p.x.last() < p.x.first()) {                                       // read left to right
                val n = p.x.size
                p = SPath(FloatArray(n) { p.x[n - 1 - it] }, FloatArray(n) { p.y[n - 1 - it] }, p.w.asReversed())
            }
            draw += l to p
        }
        for (pass in 0..1) for ((l, p) in draw) {
            fun withAlpha(col: Int) = (col and 0x00FFFFFF) or ((((col ushr 24) and 0xFF) * l.alpha).toInt() shl 24)
            // Big roads: the outline takes the road's own colour, so the name reads as written inside the road.
            val rc = streetClass[l.name]
            val onRoute = !sat && l.name == currentStreet && currentStreet.isNotEmpty()
            // Day: main roads (the dark slate ones) get white names with a slate halo, like Google; names on the
            // light streets are dark grey with a white halo.
            val mainDay = !sat && t.name != "night" && rc != null && rc.drawRank >= 5
            val color = if (onRoute || mainDay) 0xFFFFFFFF.toInt() else color
            val halo = if (onRoute) t.routeCasing else if (mainDay) 0xF0607A9C.toInt()
                else if (!sat && rc != null && rc.drawRank >= 3 && t.name == "night") t.roadFill(rc) or (0xFF shl 24) else halo
            val lsz = sizeOf(l.name)
            val shown = shortName(l.name)
            val tw = c.textWidth(shown, lsz, true)
            var s = p.arcOf(l.anchor) - tw / 2
            for (ch in shown) {
                val str = ch.toString()
                val cw = c.textWidth(str, lsz, true)
                val a = p.at((s + cw / 2).coerceIn(0f, p.length))
                if (pass == 0) c.textHalo(str, a[0], a[1], lsz, 0, true, a[2], withAlpha(halo))
                else c.textHalo(str, a[0], a[1], lsz, withAlpha(color), true, a[2], 0)
                s += cw
            }
        }
    }

    /**
     * Google-style callout at the next turn: a dark-blue pill with the turn icon and the exit number or street,
     * its pointer on the turn's point. Drawn while the turn is 60..1500 m ahead and its point is on the map and
     * clear of the rider and the turn card. Returns the box it covers (so no street name goes under it).
     */
    /** Turn bubble fade state: alpha, and the last geometry so it can fade out where it was. */
    private var bubbleA = 0f
    private var bubbleT = 0L
    private var bubbleLast: Array<Any>? = null
    private fun drawTurnBubble(
        c: DashCanvas, sc: Scene, r: Route, t: DashTheme, projection: LocalProjection, mapX: Float, mapW: Float, h: Float,
        riderX: Float, riderY: Float, sx: (XY) -> Float, sy: (XY) -> Float,
    ): FloatArray? {
        val dt = ((sc.timeMs - bubbleT).coerceIn(0L, 500L)) / 1000f
        bubbleT = sc.timeMs
        val m = sc.next
        var px = 0f; var py = 0f
        val want = m != null && !m.type.isArrival && m.type != ManeuverType.DEPART && sc.distToNext >= 60 && sc.distToNext <= 1500 && run {
            val p = projection.toXY(r.polyline.pointAt(m.along))
            px = sx(p); py = sy(p)
            px >= mapX + 20f && px <= mapX + mapW - 20f && py >= 20f && py <= h - dashBarH - 20f && hypot(px - riderX, py - riderY) >= 30f
        }
        if (want) {
            bubbleA = min(1f, bubbleA + dt / 0.25f)
            bubbleLast = arrayOf(m!!, px, py)
        } else {
            bubbleA = max(0f, bubbleA - dt / 0.35f)
            if (bubbleA <= 0f) { bubbleLast = null; return null }
        }
        return drawBubbleAt(c, bubbleLast ?: return null, t, mapX, mapW, h, bubbleA)
    }
    private fun drawBubbleAt(c: DashCanvas, last: Array<Any>, t: DashTheme, mapX: Float, mapW: Float, h: Float, alpha: Float): FloatArray? {
        val m = last[0] as Maneuver; val px = last[1] as Float; val py = last[2] as Float
        fun al(col: Int) = (col and 0x00FFFFFF) or ((((col ushr 24) and 0xFF) * alpha).toInt() shl 24)
        val raw = m.street.ifEmpty { when (m.levelHint) { app.pillion.nav.guidance.RouteLevels.FLYOVER -> "Flyover"; app.pillion.nav.guidance.RouteLevels.UNDERPASS -> "Underpass"; app.pillion.nav.guidance.RouteLevels.GROUND -> "Ground level"; else -> m.type.label } }
        var fs = 12f
        var text = raw
        if (c.textWidth(raw, fs, true) > 150f) { fs = 11f; text = c.fit(raw, fs, true, 150f) }
        val tw = c.textWidth(text, fs, true)
        val bh = 24f; val bw = 10f + 18f + 6f + tw + 10f
        // Beside the point (right, or left when the turn card is in the way), its pointer on the point, so the
        // arrow drawn on the road stays uncovered.
        val by = (py - bh / 2).coerceIn(4f, h - dashBarH - bh - 4f)
        var right = true
        var bx = px + 14f
        if (bx + bw > mapX + mapW - 4f || (cardRight > 0f && bx + bw > (if (cardLeft > 0f) cardLeft else mapX) - 6f && by < cardBottom + 6f)) { right = false; bx = px - 14f - bw }
        if (bx < mapX + 4f) { right = true; bx = px + 14f }
        // Never under the turn card (it was drawn half hidden there).
        if (cardRight > 0f && by < cardBottom + 4f && bx + bw > (if (cardLeft > 0f) cardLeft else mapX) - 4f && (cardLeft <= 0f || bx < cardRight)) return null
        val bg = al(t.maneuverArrowCasing)
        val tipX = if (right) bx else bx + bw
        val cy = (py).coerceIn(by + 8f, by + bh - 8f)
        c.fillPolygon(floatArrayOf(tipX, tipX, px + (if (right) 3f else -3f)), floatArrayOf(cy - 6f, cy + 6f, py), 3, bg)
        c.fillRoundRect(bx, by, bw, bh, 8f, bg)
        TurnIcons.draw(c, m.type, bx + 10f + 9f, by + bh / 2, 17f, al(0xFFFFFFFF.toInt()), m.roundaboutExit)
        c.text(text, bx + 10f + 18f + 6f, by + bh / 2 + 4.2f, fs, al(0xFFFFFFFF.toInt()), true)
        return floatArrayOf(min(bx, px) - 4f, by - 4f, max(bx + bw, px) + 4f, by + bh + 4f)
    }

    /**
     * A named alley or pedestrian street: in Metro Manila many are ordinary streets that motorcycles use (OSM tags
     * them service=alley or highway=pedestrian; Google draws them as roads), so they are drawn like a street.
     * Unnamed ones (driveways, parking aisles, footpaths) stay hidden.
     */
    private fun streetLike(w: Way) = w.name.isNotBlank() && (w.pedestrian || w.roadClass == RoadClass.SERVICE)

    /**
     * Drawn width from the road's real size: OSM lanes × 3.2 m (+ edges) when known, else a typical width for
     * its class; one carriageway of a divided road (one-way major road without lane data) is about half.
     */
    private fun roadWidth(w: Way, mpp: Double): Float {
        val rc = w.roadClass
        if (streetLike(w)) return roadWidth(RoadClass.RESIDENTIAL, mpp)
        if (w.pedestrian) return roadWidth(RoadClass.SERVICE, mpp)
        if (w.lanes > 0 && rc != RoadClass.PATH) {
            val metres = w.lanes * 3.2 + 1.2
            val minPx = if (rc == RoadClass.SERVICE) 2f else if (clear) 3.5f else 2.5f
            return (metres / mpp * ROAD_SCALE).toFloat().coerceIn(minPx, MAX_ROAD_PX)
        }
        val base = roadWidth(rc, mpp)
        return if (w.oneway != 0 && !w.roundabout && rc.drawRank >= 3) max(2.5f, base * 0.6f) else base
    }

    private fun roadWidth(rc: RoadClass, mpp: Double): Float {
        val metres = when (rc) {
            RoadClass.MOTORWAY, RoadClass.TRUNK -> 18.0
            RoadClass.PRIMARY -> 14.0
            RoadClass.SECONDARY -> 11.0
            RoadClass.TERTIARY -> 9.0
            RoadClass.LINK -> 7.0
            RoadClass.SERVICE -> 4.5
            RoadClass.PATH -> 2.5
            else -> 6.0
        }
        val minPx = when (rc) { RoadClass.PATH -> 1.5f; RoadClass.SERVICE -> 2f; else -> if (clear) 3.5f else 2.5f }
        return (metres / mpp * ROAD_SCALE).toFloat().coerceIn(minPx, MAX_ROAD_PX)
    }
    // Roads a bit narrower than their real width and at most 10 px, like the phone map at riding zoom (owner
    // 2026-12-28: real width up to 14-40 px looked too thick on the dash).
    private val ROAD_SCALE = 0.65
    private val MAX_ROAD_PX = 10f

    private fun drawRider(c: DashCanvas, x: Float, y: Float, t: DashTheme, lost: Boolean, angleDeg: Double = 0.0, flat: Float = 1f) {
        val a = Geo.toRad(angleDeg); val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        // 3D: the puck lies on the road, so it is squashed vertically like the ground (not all the way: 0.55 min).
        val sq = flat.coerceIn(0.55f, 1f)
        fun poly(px: FloatArray, py: FloatArray, col: Int) {
            val xs = FloatArray(px.size) { x + px[it] * ca - py[it] * sa }
            val ys = FloatArray(px.size) { y + (px[it] * sa + py[it] * ca) * sq }
            c.fillPolygon(xs, ys, px.size, col)
        }
        fun disc(cy: Float, r: Float, col: Int) {
            if (sq >= 0.99f) { c.fillCircle(x, cy, r, col); return }
            val n = 28
            c.fillPolygon(FloatArray(n) { x + cos(it * 2 * PI / n).toFloat() * r }, FloatArray(n) { cy + sin(it * 2 * PI / n).toFloat() * r * sq }, n, col)
        }
        // Google style: a soft blue disc round the rider, a white chevron with a thin dark-blue edge.
        // Google navigation puck. Day: near-white disc with a soft shadow, solid blue arrow. Night: blue disc,
        // white arrow. Grey when the GPS is lost.
        val night = t.name == "night"
        val discCol = if (lost) 0xB0DDE1E6.toInt() else if (night) 0xA82B6EBA.toInt() else 0xB8FFFFFF.toInt()
        val arrow = if (lost) 0xFF7A8594.toInt() else if (night) 0xFFFFFFFF.toInt() else 0xFF1A73E8.toInt()   // day: the phone's navigation arrow blue
        disc(y, 22f, discCol)
        poly(floatArrayOf(0f, 13f, 0f, -13f), floatArrayOf(-15.5f, 12.5f, 5.5f, 12.5f), arrow)
    }

    private fun drawPin(c: DashCanvas, x: Float, y: Float, t: DashTheme) {
        c.fillPolygon(floatArrayOf(x - 6f, x + 6f, x), floatArrayOf(y - 12f, y - 12f, y), 3, t.warnBg)
        c.fillCircle(x, y - 16f, 8f, t.warnBg)
        c.fillCircle(x, y - 16f, 3f, 0xFFFFFFFF.toInt())
    }

    private fun arrowHead(c: DashCanvas, x0: Float, y0: Float, x1: Float, y1: Float, size: Float, fill: Int, casing: Int) {
        val dx = x1 - x0; val dy = y1 - y0
        val len = sqrt(dx * dx + dy * dy).takeIf { it > 0.01f } ?: return
        val ux = dx / len; val uy = dy / len
        fun tri(s: Float, col: Int) {
            val tipX = x1 + ux * s * 0.9f; val tipY = y1 + uy * s * 0.9f
            c.fillPolygon(
                floatArrayOf(tipX, x1 - uy * s, x1 + uy * s),
                floatArrayOf(tipY, y1 + ux * s, y1 - ux * s), 3, col,
            )
        }
        tri(size + 2.5f, casing); tri(size, fill)
    }

    // ---------------------------------------------------------------- left panel

    private fun drawPanel(c: DashCanvas, s: NavState, t: DashTheme, clock: RenderClock, w: Float) {
        val h = c.height.toFloat()
        val barH = 44f
        c.fillRect(0f, 0f, w, h - barH, t.panelBg)
        c.fillRect(0f, h - barH, w, barH, t.barBg)
        // Thin separator between panel and map.
        c.fillRect(w - 1f, 0f, 1f, h, t.roadCasing)

        val r = s.route
        val m = s.nextManeuver
        if (r == null || m == null) {
            TurnIcons.draw(c, ManeuverType.CONTINUE, w / 2, 62f, 70f, t.panelText, 0)
            c.text("No route", w / 2, 132f, 22f, t.panelText, true, TextAlign.CENTER)
            c.text(c.fit(s.currentStreet.ifEmpty { "Free ride" }, 15f, false, w - 16), w / 2, 156f, 15f, t.panelSubText, false, TextAlign.CENTER)
        } else if (s.status == NavStatus.ARRIVED) {
            val (name, side) = arrivalLines(r, m)
            checkBadge(c, w / 2, 58f, 28f, t)
            c.text("You\u2019ve arrived", w / 2, 120f, 21f, t.panelText, true, TextAlign.CENTER)
            c.text(c.fit(name, 15f, true, w - 16), w / 2, 144f, 15f, t.panelSubText, true, TextAlign.CENTER)
            if (side.isNotEmpty()) c.text(side, w / 2, 163f, 13f, t.panelSubText, false, TextAlign.CENTER)
        } else {
            TurnIcons.draw(c, m.type, w / 2, 56f, 84f, t.panelText, m.roundaboutExit)
            val (d, unit0) = NavInfoPayloads.formatDistance(s.distanceToNextM)
            val num = if (unit0 == "m") d.toInt().toString() else d.toString()
            val unit = unit0
            val numW = c.textWidth(num, 40f, true)
            val unitW = c.textWidth(unit, 20f, true)
            val x0 = (w - numW - 4f - unitW) / 2
            c.text(num, x0, 138f, 40f, t.panelText, true)
            c.text(unit, x0 + numW + 4f, 138f, 20f, t.panelSubText, true)
            val street = m.street.ifEmpty { m.type.label }
            c.text(c.fit(street, 17f, true, w - 14), w / 2, 160f, 17f, t.panelText, true, TextAlign.CENTER)
            val hint = m.levelHint?.takeIf { it != m.street }
            if (hint != null) c.text(c.fit(hint, 13f, true, w - 14), w / 2, 176f, 13f, 0xFFFFD54F.toInt(), true, TextAlign.CENTER)
            val f = s.followingManeuver
            if (f != null && (f.along - m.along) < 500 && !m.type.isArrival) {
                // "Then" chip for closely spaced maneuvers, content centred.
                thenChip(c, 12f, if (hint != null) 182f else 166f, w - 24f, f, f.along - m.along, t, 0x38000000)
            }
        }

        // Bottom bar (Google-style): trip time in green; distance; arrival time on the right.
        c.fillRect(0f, h - barH, w, 1f, t.roadCasing)
        if (r != null && s.status != NavStatus.ARRIVED) {
            val mins = (s.remainingS / 60).toInt().coerceAtLeast(if (s.remainingM > 0) 1 else 0)
            val (rd, ru) = NavInfoPayloads.formatDistance(s.remainingM)
            c.text(formatMinutes(mins), 10f, h - 21f, 21f, t.accent, true)
            c.text("${if (ru == "m") rd.toInt() else rd} $ru", 10f, h - 6f, 13f, t.barSubText, false)
            c.text(clock.eta, w - 10f, h - 21f, 17f, t.barText, true, TextAlign.RIGHT)
            c.text("arrival", w - 10f, h - 6f, 11f, t.barSubText, false, TextAlign.RIGHT)
        } else if (r != null) {
            // Arrived: trip distance + time, same layout as the trip bar.
            c.text(distText(r.length), 10f, h - 21f, 17f, t.barText, true)
            c.text("trip", 10f, h - 6f, 11f, t.barSubText, false)
            c.text(clock.clock, w - 10f, h - 21f, 17f, t.barText, true, TextAlign.RIGHT)
            c.text("now", w - 10f, h - 6f, 11f, t.barSubText, false, TextAlign.RIGHT)
        } else {
            c.text(clock.clock, 10f, h - 15f, 21f, t.barText, true)
        }
    }

    private fun formatMinutes(m: Int) = if (m < 60) "$m min" else "${m / 60} h ${m % 60}"

    // Last member on purpose: an eager build touches lazies and buffers declared above.
    init { if (eager) prepare() }
}
