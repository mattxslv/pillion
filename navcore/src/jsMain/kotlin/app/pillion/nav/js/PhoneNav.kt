@file:OptIn(ExperimentalJsExport::class)

package app.pillion.nav.js

import org.khronos.webgl.Float64Array
import org.khronos.webgl.set

import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.MapLinks
import app.pillion.nav.search.ArrivalPlan
import app.pillion.nav.search.Confidence
import app.pillion.nav.search.DestCandidate
import app.pillion.nav.search.DestinationPlugins
import app.pillion.nav.search.ErrorCode
import app.pillion.nav.search.NameMatch
import app.pillion.nav.search.PersonalPlace
import app.pillion.nav.search.PlaceKind
import app.pillion.nav.search.SourceRef
import app.pillion.nav.guidance.GpsFix
import app.pillion.nav.guidance.NavStatus
import app.pillion.nav.guidance.NavState
import app.pillion.nav.guidance.NavigationSession
import app.pillion.nav.guidance.RouteLevels
import app.pillion.nav.link.NavInfoPayloads
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.render.DashCanvas
import app.pillion.nav.render.DashRenderer
import app.pillion.nav.render.DashTheme
import app.pillion.nav.render.RenderClock
import app.pillion.nav.render.TextAlign
import app.pillion.nav.route.GraphRouter
import app.pillion.nav.route.Route
import app.pillion.nav.route.RouteProvider
import app.pillion.nav.route.ValhallaFixture
import app.pillion.nav.sim.GpsSimConfig
import app.pillion.nav.sim.GpsSimulator
import kotlin.js.Date

/**
 * Host functions the iPhone app installs into JavaScriptCore (see iosApp ScriptEngine.swift).
 * Drawing is batched: one [submit] per frame keeps JS↔native crossings to a minimum.
 */
external object NavHost {
    /** Plain-array drawing list (older app builds; see [JsCanvas.flush]). */
    fun submit(cmds: dynamic, strs: dynamic)
    /** Float64Array drawing list: the first [count] numbers of [cmds] (newer app builds). */
    fun submitTyped(cmds: Float64Array, count: Int, strs: dynamic)
    fun textWidth(s: String, size: Double, bold: Boolean): Double
    fun log(s: String)
    /** Async HTTP GET; cb(body or null, httpStatus) runs later on the script queue. */
    fun fetch(url: String, cb: (String?, Int) -> Unit)
    /** Async HTTP POST, [headers] a JSON object of header names to values (newer app builds only). */
    fun post(url: String, body: String, headers: String, cb: (String?, Int) -> Unit)
    /** Follow redirects (e.g. maps.app.goo.gl short links); cb(final URL or null) on the script queue. */
    fun resolve(url: String, cb: (String?) -> Unit)
    // Files in the app's maps folder (newer app builds only; check OfflineMap.supported()).
    fun fileSize(name: String): Double
    fun deleteFile(name: String): Boolean
    /** Bytes [offset, offset+length) of a file as UTF-8 text; [inflate] = raw DEFLATE blob. Null on error. */
    fun readChunk(name: String, offset: Double, length: Double, inflate: Boolean): String?
    /** Download to a file; cb(done, bytesSoFar, error) with progress calls (done = false) about twice a second. */
    fun download(url: String, name: String, cb: (Boolean, Double, String?) -> Unit)
    // Settings kept across restarts (newer app builds only; check with Prefs.supported()).
    fun getPref(key: String): String?
    fun setPref(key: String, value: String)
}

/** Script settings that survive a restart (3D, zoom step), when the app build has the store. */
object Prefs {
    fun supported(): Boolean = js("typeof NavHost.getPref === 'function'") as Boolean
    fun get(key: String): String? = if (supported()) NavHost.getPref(key) else null
    fun set(key: String, value: String) { if (supported()) NavHost.setPref(key, value) }
}

/**
 * Records [DashCanvas] calls into one flat Float64Array + string table for [NavHost.submitTyped].
 *
 * Performance notes (the phone's JavaScriptCore has no JIT, and every number used to cross to Swift
 * as a boxed NSNumber): numbers go into a reused typed array that Swift reads in one memcpy, and
 * polylines / polygons are thinned before they are recorded: points closer than ~0.7 px to the last
 * kept one are dropped (invisible at this size) and so are points whose neighbouring segments lie
 * entirely off one side of the screen (nothing of them is drawn). On a dense offline map in 3D this
 * roughly halves the numbers per frame and the CoreGraphics work with it.
 */
class JsCanvas(override val width: Int, override val height: Int) : DashCanvas {
    private var buf = Float64Array(1 shl 15)
    private var n = 0
    private var strs: dynamic = js("[]")
    private val widthCache = HashMap<String, Float>()
    /** Points (pairs of numbers) recorded this frame before / after thinning, for diagnostics. */
    var pointsIn = 0; private set
    var pointsOut = 0; private set

    private fun ensure(k: Int) {
        if (n + k <= buf.length) return
        var len = buf.length
        while (n + k > len) len *= 2
        val nb = Float64Array(len); nb.set(buf); buf = nb
    }
    private fun put(v: Double) { buf[n++] = v }
    private fun put(v: Float) { buf[n++] = v.toDouble() }
    private fun put(v: Int) { buf[n++] = v.toDouble() }

    override fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int) { ensure(6); put(1); put(x); put(y); put(w); put(h); put(color) }
    override fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) { ensure(7); put(2); put(x); put(y); put(w); put(h); put(radius); put(color) }

    /** Which sides of the screen (plus [m] px) a point is beyond: 1 left, 2 right, 4 top, 8 bottom. */
    private fun outcode(x: Float, y: Float, m: Float): Int =
        (if (x < -m) 1 else if (x > width + m) 2 else 0) or (if (y < -m) 4 else if (y > height + m) 8 else 0)

    /**
     * Writes the thinned points of a path after a header of [headerLen] numbers; returns how many points
     * were written (the count is patched into buf[countAt]). First and last points are always kept.
     */
    private fun putPoints(xs: FloatArray, ys: FloatArray, from: Int, n0: Int, margin: Float, countAt: Int): Int {
        ensure(2 * n0)
        pointsIn += n0
        var kept = 0
        var lx = 0f; var ly = 0f; var lcode = 0
        for (k in from until from + n0) {
            val x = xs[k]; val y = ys[k]
            val code = outcode(x, y, margin)
            if (kept > 0 && k < from + n0 - 1) {
                val dx = x - lx; val dy = y - ly
                if (dx * dx + dy * dy < 0.5f) continue                           // < ~0.7 px: invisible
                if (code and lcode and outcode(xs[k + 1], ys[k + 1], margin) != 0) continue   // off one side with both neighbours
            }
            put(x); put(y); kept++
            lx = x; ly = y; lcode = code
        }
        buf[countAt] = kept.toDouble()
        pointsOut += kept
        return kept
    }

    override fun polyline(xs: FloatArray, ys: FloatArray, n: Int, width: Float, color: Int) = polyline(xs, ys, 0, n, width, color)
    override fun polyline(xs: FloatArray, ys: FloatArray, from: Int, n: Int, width: Float, color: Int) {
        if (n < 2) return
        ensure(4)
        val mark = this.n
        put(3); val countAt = this.n; put(n); put(width); put(color)
        if (putPoints(xs, ys, from, n, width + 2f, countAt) < 2) this.n = mark
    }
    override fun fillPolygon(xs: FloatArray, ys: FloatArray, n: Int, color: Int) {
        if (n < 3) return
        ensure(3)
        val mark = this.n
        put(4); val countAt = this.n; put(n); put(color)
        if (putPoints(xs, ys, 0, n, 1f, countAt) < 3) this.n = mark
    }
    override fun fillCircle(cx: Float, cy: Float, r: Float, color: Int) { ensure(5); put(5); put(cx); put(cy); put(r); put(color) }
    override fun strokeCircle(cx: Float, cy: Float, r: Float, width: Float, color: Int) { ensure(6); put(6); put(cx); put(cy); put(r); put(width); put(color) }
    override fun text(s: String, x: Float, y: Float, sizePx: Float, color: Int, bold: Boolean, align: TextAlign) {
        strs.push(s)
        ensure(8); put(7); put((strs.length as Int) - 1); put(x); put(y); put(sizePx); put(color); put(if (bold) 1 else 0); put(align.ordinal)
    }
    override fun textWidth(s: String, sizePx: Float, bold: Boolean): Float =
        widthCache.getOrPut("$bold|$sizePx|$s") { NavHost.textWidth(s, sizePx.toDouble(), bold).toFloat() }
    override fun clip(x: Float, y: Float, w: Float, h: Float) { ensure(5); put(8); put(x); put(y); put(w); put(h) }
    override fun resetClip() { ensure(1); put(9) }
    override fun tile(url: String, u0: Float, v0: Float, u1: Float, v1: Float, u2: Float, v2: Float,
                      a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, quad: Boolean) {
        strs.push(url)
        ensure(16); put(10); put((strs.length as Int) - 1); put(if (quad) 1 else 0)
        put(u0); put(v0); put(u1); put(v1); put(u2); put(v2); put(a); put(b); put(c); put(d); put(e); put(f)
    }
    override fun textHalo(s: String, cx: Float, cy: Float, sizePx: Float, color: Int, bold: Boolean, angleRad: Float, halo: Int) {
        strs.push(s)
        ensure(9); put(11); put((strs.length as Int) - 1); put(cx); put(cy); put(sizePx); put(color); put(if (bold) 1 else 0); put(angleRad); put(halo)
    }

    /** Numbers recorded this frame (after thinning). */
    val count: Int get() = n

    fun flush() {
        val host: dynamic = NavHost
        if (jsTypeOf(host.submitTyped) == "function") host.submitTyped(buf, n, strs)
        else {
            // Older hosts (plain arrays): copy out — slower, but the picture is the same.
            val sub = buf.asDynamic().subarray(0, n)
            NavHost.submit(js("Array").from(sub), strs)
        }
        n = 0; strs = js("[]")
        if (widthCache.size > 2000) widthCache.clear()
    }
}

/**
 * The phone-side entry point, exported to JavaScript. The Swift host feeds it GPS fixes and asks
 * for a frame at the dash's resolution; everything in between (guidance, rerouting, rendering) is
 * the same navcore code the Windows simulator runs.
 */
@JsExport
class PhoneNav {
    private var roads: RoadNetwork? = null
    private var baseRoute: Route? = null
    private var nav: NavigationSession? = null
    private var renderer: DashRenderer? = null
    private var demo: GpsSimulator? = null
    private var followed: Route? = null
    private var canvas: JsCanvas? = null
    private var lastFrameMs = -1.0
    private var liveT0 = -1.0
    private var graph: GraphRouter? = null
    private var lastPos: LatLng? = null
    private var lastHeading: Double? = null
    /** Compass correction learned while riding (circular mean of course - compass) and its sample count. */
    private var offSin = 0.0
    private var offCos = 0.0
    private var offN = 0
    private var target: LatLng? = null
    private var targetName = ""
    private var simulateOnline = false
    private var onlineBusy = false
    private var lastOnlineRerouteMs = -1e12
    /** "day", "night" or "auto" (night between sunset and sunrise where the rider is). */
    var theme: String = "day"

    private fun isNight(nowMs: Double): Boolean = when (theme) {
        "night" -> true
        "auto" -> app.pillion.nav.geo.Sun.altitudeDeg(lastPos ?: LatLng(14.6, 121.0), nowMs) < -2.0     // a little after sunset
        else -> false
    }
    /** "full" (full-screen map with floating cards, default) or "panel" (left guidance panel). */
    var layout: String = "full"
    /** Saved places for the bike's Home / Office commands (place name, address or "lat,lon"). */
    var homeQuery: String = ""
    var workQuery: String = ""

    // Route choice shown before starting (alternatives on an overview map).
    private var preview: List<Route>? = null
    /** Draw the route choice (all routes, times) on the dash; off = the dash shows the live map meanwhile. */
    var routeChoiceOnDash = false
    private var previewSel = 0
    private var previewDeadline = 0.0
    private var previewFrom: LatLng? = null
    private var previewQuery = ""
    /** Destination of the route choice on the dash (becomes [target] when a route is started). */
    private var previewTarget: LatLng? = null
    private var previewArrival: app.pillion.nav.route.ArrivalCandidate? = null
    private var areaCenter: LatLng? = null
    private var areaBusy = false
    /** The roads along a new route are downloading (the area map waits for it). */
    private var corridorBusy = false
    /** The current route's corridor map is on screen. */
    private var corridorLoaded = false
    /** Longer routes: no corridor download (too big a request), area maps along the way. */
    private val LONG_ROUTE_M = 8_000.0
    /** On a route: a bigger area, fetched again halfway to its edge (time to download before the rider gets there). */
    private val ROUTE_AREA_M = 2500
    /** Human-readable progress of the online destination flow (shown in the app panel). */
    var status: String = "idle"
        private set

    /** Load map + route fixtures (text formats from tools/fixtures). Returns a summary line. */
    fun load(roadsText: String, routeText: String): String {
        val r = RoadNetwork.parse(roadsText)
        val route = ValhallaFixture.parse(routeText)
        roads = r; baseRoute = route; renderer = DashRenderer(r); graph = GraphRouter(r)
        restoreView(renderer!!)
        try { OfflineMap.open() } catch (e: Throwable) { NavHost.log("nav: offline map: ${e.message}") }
        return "v12-28 app colours · navcore loaded: ${r.ways.size} roads, route ${(route.length / 100).toInt() / 10.0} km"
    }

    private fun newSession(route: Route = baseRoute!!): NavigationSession {
        // Reroute: instant offline answer from the corridor map, refined by an online request.
        val provider = RouteProvider { from, to, h ->
            if (target != null && !offlineOnly) requestOnlineReroute(from, h)
            graph?.route(from, to, h)
        }
        return NavigationSession(provider, log = { NavHost.log(it) }).also { it.start(route); followed = route }
    }

    private fun say(s: String) { status = s; NavHost.log("nav: $s") }

    /** Offline map state for the app panel. */
    val mapStatus: String get() {
        // Each part on its own: one failing check (unreadable file, host function missing) must not leave the
        // Settings row on "Checking…" forever (2026-12-27 phone report); the error is shown instead.
        val map = try { OfflineMap.peekRemote(); OfflineMap.status.ifEmpty { "Map: checking the map server…" } }
            catch (e: Throwable) { NavHost.log("nav: map status failed: ${e.message}"); "Map: status error (${e.message})" }
        val places = try { OfflinePlaces.refreshStatus(); OfflinePlaces.status }
            catch (e: Throwable) { NavHost.log("nav: places status failed: ${e.message}"); "Places: status error (${e.message})" }
        val lm = try { LandmarkPack.status } catch (e: Throwable) { "" }
        return map + "\n" + places + (if (lm.isEmpty()) "" else "\n" + lm)
    }
    /**
     * Overall progress of the offline download (map + places) for the Settings progress bar: 0..1 while one is
     * running, -1 when none is.
     */
    val downloadProgress: Double get() {
        val total = OfflineMap.progressTotal + OfflinePlaces.progressTotal
        if (total <= 0) return -1.0
        return ((OfflineMap.progressHave + OfflinePlaces.progressHave) / total).coerceIn(0.0, 1.0)
    }

    /** Offline map and the offline places pack (search) download together. */
    fun downloadMap() {
        OfflineMap.download { offlineCell = ""; NavHost.log("nav: offline map downloaded") }
        // Landmark pack (outlines / entrances for the position check and arrival) after the places pack; an older map
        // server without it just says "not available" and everything works as before.
        OfflinePlaces.download { NavHost.log("nav: offline places downloaded"); LandmarkPack.download { NavHost.log("nav: landmarks: ${LandmarkPack.status}") } }
    }
    fun deleteMap() { OfflineMap.delete(); OfflinePlaces.delete(); LandmarkPack.delete(); offlineCell = "" }

    /** Cell the offline map was last loaded around ("" = not loaded). Reloaded when the rider enters another cell. */
    private var offlineCell = ""
    /** Offline reroutes: roads along the whole current route (from the offline map), loaded a cell per frame. */
    private var corridorLoader: OfflineMap.Loader? = null
    private var corridorGraph: GraphRouter? = null
    private var corridorNet: RoadNetwork? = null
    /** Flyover / underpass hints: (re)derived when the route or a map (area or corridor) changes. */
    private var levelsRoute: Route? = null
    private var levelsRoads: RoadNetwork? = null
    private var levelsCorridor: RoadNetwork? = null
    private fun stepRouteLevels(route: Route?) {
        if (route == null) { levelsRoute = null; return }
        val rd = roads; val cn = corridorNet
        if (route === levelsRoute && rd === levelsRoads && cn === levelsCorridor) return
        val t0 = Date.now()
        var hints = 0
        try {
            if (cn != null && (route !== levelsRoute || cn !== levelsCorridor)) hints = RouteLevels.annotate(route, cn)
            if (rd != null && (route !== levelsRoute || rd !== levelsRoads)) hints = RouteLevels.annotate(route, rd)
        } catch (e: Throwable) { NavHost.log("nav: level hints failed: ${e.message}") }
        levelsRoute = route; levelsRoads = rd; levelsCorridor = cn
        route.levels?.let { lv ->                                          // compact run log: "0x12 1x30 ?x3"
            val sb = StringBuilder(); var i = 0
            while (i < lv.size) { var j = i; while (j < lv.size && lv[j] == lv[i]) j++; sb.append(if (lv[i] == 9) "?" else lv[i].toString()).append('x').append(j - i).append(' '); i = j }
            NavHost.log("nav: route levels (${route.levelStepM.toInt()} m steps): $sb")
        }
        NavHost.log("nav: level hints: $hints on the route (${(Date.now() - t0).toInt()} ms)" + route.maneuvers.filter { it.levelHint != null }.joinToString("") { " · ${it.along.toInt()} m ${it.type.name} ${it.street}: ${it.levelHint}" })
    }
    private fun startOfflineCorridor(route: Route) {
        corridorGraph = null; corridorNet = null
        val cells = OfflineMap.cellsAlong(route.polyline.points)
        corridorLoader = if (cells.isEmpty()) null else OfflineMap.Loader(route.polyline.points[0], cells = cells, roadsOnly = true)
        NavHost.log("nav: offline route corridor: ${cells.size} cells")
    }
    private fun stepOfflineCorridor() {
        val l = corridorLoader ?: return
        if (offlineLoader != null) return                       // the map around the rider first
        l.sliceMs = (1000.0 / kotlin.math.max(measuredFps, 4.0) / 8).coerceIn(5.0, 12.0)
        try {
            if (l.step()) {
                corridorLoader = null
                l.result?.let { corridorNet = it; corridorGraph = GraphRouter(it); graph = corridorGraph; NavHost.log("nav: offline reroute ready (${it.ways.size} roads along the route)") }
            }
        } catch (e: Throwable) { corridorLoader = null; NavHost.log("nav: corridor read failed: ${e.message}") }
    }
    private var offlineLoader: OfflineMap.Loader? = null
    /** Where the offline area on screen was loaded for, and whether the rider is now far outside it. */
    private var loadedCenter: LatLng? = null
    private var mapFar = false
    private var bareHere = false
    /** True while the offline map covers [pos] (the online map download is then skipped). */
    private fun ensureOfflineMap(pos: LatLng): Boolean {
        if (!OfflineMap.covers(pos)) { offlineLoader = null; return false }
        val cell = OfflineMap.cellOf(pos)
        if (cell != offlineCell) {
            offlineCell = cell; offlineLoader = OfflineMap.Loader(pos)
            // Is there any map under the rider right now? Crossing into the next cell mid-ride there is (the
            // old 3x3 still covers it): then the old map stays until the new one is complete. After Start
            // (demo jumped to North Avenue) or a reload far away there is not: read fast, show the first cell.
            val rd = roads
            bareHere = rd == null || rd.nodes.none { app.pillion.nav.geo.Geo.distance(it, pos) < 400.0 }
        }
        val l = offlineLoader ?: return true
        // Read a slice per frame (frames come only ~6 times a second over Bluetooth). With no map on screen yet
        // (just started / script reloaded) read much longer slices and show the rider's own cell as soon as it
        // is done; otherwise the current map stays on screen until the new area is complete.
        val empty = roads?.areas.isNullOrEmpty() && (roads?.ways?.size ?: 0) < 50
        // The map on screen is somewhere else (Start jumped the demo to North Avenue, or a reload far away):
        // the rider sees bare ground until the new area is in, so read it fast (a few slow frames) rather than
        // in sips meant to keep a usable map smooth.
        mapFar = !empty && bareHere
        // Loaded map on screen: a slice small enough not to be felt at the current frame rate (~1/3 of a frame).
        l.sliceMs = if (empty) 250.0 else if (mapFar) 120.0 else (1000.0 / kotlin.math.max(measuredFps, 4.0) / 4).coerceIn(8.0, 20.0)
        try {
            val before = l.cellsDone
            // The last step also assembles the network (~30 ms on a PC): no index slice in that frame as well.
            if (l.step()) { offlineLoader = null; loadedCenter = pos; mapFar = false; l.result?.let { useNetwork(it) }; skipIndexFrame = true }
            else if ((empty || mapFar) && before == 0 && l.cellsDone >= 1) l.partial()?.let { loadedCenter = pos; useNetwork(it) }
        } catch (e: Throwable) { offlineLoader = null; NavHost.log("nav: offline map read failed: ${e.message}") }
        return true
    }

    /** The next map area, whose renderer indices are being built a slice per frame (see [stepPendingMap]). */
    private var pendingNet: RoadNetwork? = null
    private var pendingRenderer: DashRenderer? = null
    private var pendingSince = 0.0
    private var skipIndexFrame = false
    /** Swap the map data, keeping zoom / overview / satellite choices. The swap happens once the indices are built. */
    private fun useNetwork(net: RoadNetwork) {
        pendingNet = net; pendingRenderer = DashRenderer(net, eager = false); pendingSince = js("Date.now()") as Double
        if (renderer == null) stepPendingMap(1e9)                      // nothing on screen yet: build it now
    }
    /** Builds the pending renderer for about [budgetMs]; swaps it in when ready. */
    private fun stepPendingMap(budgetMs: Double) {
        val pr = pendingRenderer ?: return
        val net = pendingNet ?: return
        val st0 = pr.stage; val t0 = js("Date.now()") as Double
        val done = pr.prepare(budgetMs)
        val ms = (js("Date.now()") as Double) - t0
        if (ms > budgetMs * 2 + 10 || ms > 25) NavHost.log("nav: index slice stage $st0->${pr.stage} took ${ms.toInt()} ms (budget ${budgetMs.toInt()})")
        if (!done) return
        val old = renderer
        roads = net; graph = corridorGraph ?: GraphRouter(net)
        if (old != null) { pr.busyText = old.busyText; pr.busySub = old.busySub; pr.zoomStep = old.zoomStep; pr.overview = old.overview; pr.satellite = old.satellite; pr.tilt = old.tilt; pr.tileUrl = old.tileUrl }
        renderer = pr
        pendingRenderer = null; pendingNet = null
        NavHost.log("nav: map area ready (${net.ways.size} roads, ${net.areas.size} shapes, indexed over ${((js("Date.now()") as Double) - pendingSince).toInt()} ms)")
    }

    /**
     * Handlebar / app commands. The Swift host maps the bike's NaviLite requests to these:
     * 51 zoomIn, 52 zoomOut, 49 stop, 50 satellite, 53 home, 54 work, 48 start.
     * In the route preview, zoom in/out switch between the route options.
     */
    fun command(name: String): String {
        val r = renderer
        val pv = preview
        // Double-press zoom + (within 0.45 s): the bike may only have zoom +/-, so this is the "OK" key.
        // In route choice it starts the route; otherwise it changes the view (satellite was removed: unreadable
        // on the small TFT).
        //   double +  → 3D
        //   double −  → 2D
        // In route choice: double + starts the route, double − cancels the choice.
        val now = Date.now()
        if (name == "zoomIn" && now - lastZoomIn < 450) {
            lastZoomIn = 0.0
            if (pv != null) { selectRoute(1); startPreview() }                   // undo the first press, start
            else if (fasterOffer != null) { r?.zoomOut(); takeFaster() }          // undo the first press, take it
            else if (r != null) {
                r.zoomOut()                                                       // undo the first press
                r.tilt = true
                r.overview = false; r.showViewToast()
            }
            return status
        }
        if (name == "zoomOut" && now - lastZoomOut < 450) {
            lastZoomOut = 0.0
            if (pv != null) { preview = null; say("route choice cancelled"); freeRide(); r?.showToast("Route choice cancelled") }
            else if (fasterOffer != null) { r?.zoomIn(); fasterOffer = null; say("faster route declined"); r?.showToast("Keeping this route") }
            else if (r != null) {
                r.zoomIn()                                                        // undo the first press
                r.tilt = false
                r.overview = false; r.showViewToast()
            }
            return status
        }
        if (name == "zoomIn") lastZoomIn = now
        if (name == "zoomOut") lastZoomOut = now
        when (name) {
            "zoomIn" -> if (pv != null) selectRoute(-1) else r?.zoomIn()
            "zoomOut" -> if (pv != null) selectRoute(1) else r?.zoomOut()
            "overview" -> r?.toggleOverview()
            "satellite" -> { r?.toggleTilt(); r?.showViewToast() }               // (no satellite any more)
            "tilt" -> { r?.toggleTilt(); r?.showViewToast() }
            "view" -> { r?.toggleTilt(); r?.showViewToast() }
            "map" -> { preview = null; target = null; freeRide(); r?.showToast("Map only") }
            "start" -> if (pv != null) startPreview() else r?.showToast(if (dest?.waitingForRider == true) "Check destination on iPhone" else "Nothing to start")
            "stop" -> if (pv != null) { preview = null; say("route choice cancelled"); freeRide() } else stopNavigation()
            "home" -> goPlace(homeQuery, "Home")
            "work" -> goPlace(workQuery, "Work")
            // Demo ride speed (fake-dash switches 60/61/62; the bike has no such switches).
            "slower", "faster", "speedReset" -> {
                val d = demo
                if (d == null) r?.showToast("No demo running") else {
                    d.cruiseKmh = when (name) { "slower" -> d.cruiseKmh - 10; "faster" -> d.cruiseKmh + 10; else -> 10.0 }.coerceIn(10.0, 120.0)
                    r?.showToast("Demo ${d.cruiseKmh.toInt()} km/h")
                }
            }
            else -> NavHost.log("nav: unknown command $name")
        }
        return status
    }

    private var lastZoomIn = 0.0
    /** The last 3D / zoom choice, kept across restarts (the dash used to come back in 2D + Auto zoom every time). */
    private var savedView = ""
    private var buildShown = false
    private fun restoreView(r: DashRenderer) {
        val v = Prefs.get("view") ?: return
        savedView = v
        val parts = v.split(' ')
        r.tilt = parts.getOrNull(0) == "3D"
        // "z" = the 7-step zoom of 2026-12-28 (about 15 % a step): turned into the 3 steps now.
        val z = parts.getOrNull(1) ?: ""
        r.zoomStep = (if (z.startsWith("z")) (z.drop(1).toIntOrNull() ?: 0) * 3 / 7 else z.toIntOrNull() ?: 0).coerceIn(-3, 3)
        NavHost.log("nav: view restored: $v")
    }
    private fun rememberView(r: DashRenderer) {
        if (r.overview) return                                        // a passing look at the route, not a setting
        val v = "${if (r.tilt) "3D" else "2D"} ${r.zoomStep}"
        if (v != savedView) { savedView = v; Prefs.set("view", v) }
    }
    private var lastZoomOut = 0.0
    /** Parked test while searching / choosing: stand still at the start with a steady (simulated) fix. */
    private var parked = false

    private fun busy(title: String?, sub: String = "") { renderer?.busyText = title; renderer?.busySub = sub }
    private fun fail(msg: String) {
        busy(null); renderer?.showToast(msg.replaceFirstChar { it.uppercase() }, 4000, DashRenderer.ToastKind.ERROR)
    }

    private fun selectRoute(d: Int) {
        val pv = preview ?: return
        previewSel = (previewSel + d + pv.size) % pv.size
        previewDeadline = Date.now() + 10_000
    }

    /** The phone picked route [index] of the route choice (the bike uses zoom +/-). */
    fun chooseRoute(index: Int) {
        val pv = preview ?: return
        if (index in pv.indices) { previewSel = index; previewDeadline = Date.now() + 10_000 }
    }

    private fun startPreview() {
        val pv = preview ?: return
        preview = null
        previewTarget?.let { target = it }
        startOnlineRoute(pv[previewSel], firstStart = true)
    }

    private fun goPlace(q: String, label: String) {
        if (q.isBlank()) { say("set $label in the app first"); renderer?.showToast("Set $label in the app"); return }
        renderer?.showToast("Going $label")
        navigateDirectSearch(q, Double.NaN, Double.NaN, demo != null || simulateOnline)
    }

    fun stopNavigation() = endNavigation("Navigation stopped")

    /** Arrived: after [ARRIVED_HOLD_MS] on the "Arrived" screen the dash goes back to the live map (free ride). */
    private val ARRIVED_HOLD_MS = 8000.0
    private var arrivedAt = -1.0
    private fun checkArrived(s: NavState, nowMs: Double) {
        if (s.status != NavStatus.ARRIVED || target == null) { arrivedAt = -1.0; return }
        if (arrivedAt < 0) { arrivedAt = nowMs; return }
        if (nowMs - arrivedAt >= ARRIVED_HOLD_MS) { arrivedAt = -1.0; endNavigation("Arrived") }
    }

    private fun endNavigation(toast: String) {
        dest?.let { r -> if (r.state != "idle") { r.state = "idle"; r.clearError(); busy(null); shareChoices = "" } }
        afterFix = null
        target = null; preview = null; viaPoints = ArrayList()
        clearTrip()
        say(if (toast == "Arrived") "arrived: live map" else "navigation stopped")
        renderer?.showToast(toast)
        freeRide()
    }

    /** No route: just the map around you (fixes still update the position). */
    private fun freeRide() {
        val pos = lastPos
        demo = null; liveT0 = -1.0
        nav = NavigationSession(RouteProvider { _, _, _ -> null }, log = { NavHost.log(it) })
        if (pos != null) nav!!.onFix(GpsFix(0, pos, 0.0, lastHeading, 10.0))
    }

    /** Free ride / far from loaded data: fetch the roads around us (at most one request at a time). */
    private var lastAreaCheck = 0.0
    /** Radius of the online area map (metres); the map explorer raises it. */
    var areaRadiusM = 1500
    private fun ensureAreaMap(pos: LatLng) {
        if (areaBusy || Date.now() - lastAreaCheck < 3000) return
        lastAreaCheck = Date.now()
        val net = roads
        val near = net != null && net.nodes.any { app.pillion.nav.geo.Geo.distance(it, pos) < 400 }
        val ac = areaCenter
        val onRoute = target != null && lastState?.route != null
        val radius = if (onRoute) maxOf(areaRadiusM, ROUTE_AREA_M) else areaRadiusM
        val keep = radius * (if (onRoute) 0.5 else 0.8)
        if (near && (ac == null || app.pillion.nav.geo.Geo.distance(ac, pos) < keep)) return
        if (ac != null && app.pillion.nav.geo.Geo.distance(ac, pos) < keep) return
        areaBusy = true; areaCenter = pos
        Online.area(pos, radius) { got, msg ->
            areaBusy = false
            if (got == null) {
                // Forget this attempt so it is retried (after ~15 s) instead of leaving a blank map until restart.
                NavHost.log("nav: area map: $msg (retrying)")
                if (areaCenter == pos) areaCenter = null
                lastAreaCheck = Date.now() + 12000
                return@area
            }
            val rd = roads; val here = lastPos ?: pos
            val bare = rd == null || rd.nodes.none { app.pillion.nav.geo.Geo.distance(it, here) < 400 }
            // On a route the downloaded roads along it stay (they cover the whole way) unless the rider left them.
            if ((target == null && preview == null) || bare || !corridorLoaded) useNetwork(got)
        }
    }

    /**
     * Navigate to [query] (place name/address, or "lat,lon") from ([lat],[lon]) or the last GPS fix.
     * [simulate] = ride the route on simulated GPS (parked test). Progress goes to [status].
     * Typed by the rider and Go pressed: the found place goes to the dash's route choice (the dash shows the
     * place FOUND before anything starts); see docs/CONFIDENCE.md for why typed queries keep this flow.
     */
    fun navigateTo(query: String, lat: Double, lon: Double, simulate: Boolean) {
        lastHow = "searched"; lastVerified = true
        // Typed and Go: the same candidates / confidence as a share. One uniquely named place (VERIFIED) goes to the
        // dash's route choice; a chain, an area, an unsure match waits for the rider on the iPhone.
        startRequest("typed-${++autoReq}", query, lat, lon, "typed", simulate)
    }

    /** The old direct search (first name match): Home / Work from the dash, the rider's own saved addresses. */
    private fun navigateDirectSearch(query: String, lat: Double, lon: Double, simulate: Boolean) {
        val r = newRequest("typed-${++autoReq}", query, "typed", simulate)
        r.queryName = query.trim()
        navigate(query, lat, lon, simulate, "", onFound = { pos, name ->
            if (dest !== r) return@navigate
            val c = DestCandidate(name, pos, PlaceKind.BUSINESS, NameMatch.FULL, listOf(SourceRef("search", "", pos, "unknown")))
            c.id = "c1"; Confidence.assess(c)
            r.candidates.clear(); r.candidates += c; r.selected = c
            r.classification = c.classification; r.kind = c.kind; r.reasons = c.reasons.toList(); r.confidence = c.dims
            r.state = "confirmed"; r.how = "searched"; r.routeTarget = pos
            r.arrival = ArrivalPlan(pos, "place", "The place itself (no entrance data)", null, null)
        }, onFail = { code, msg -> if (dest === r) { r.state = "error"; r.setError(code, msg) } })
    }

    // ---------------------------------------------------------------- destination requests (DESTINATION_MODEL.md)

    /** The newest destination request; only it may change (older answers are dropped). */
    private var dest: DestRequest? = null
    private var autoReq = 0
    private var packsCheckedAt = 0.0

    /** Words of share-sheet filler, never a place by themselves. */
    private val FILLER = setOf("this", "that", "place", "here", "there", "location", "my", "our", "your", "the", "a", "an", "at", "to", "link",
        "share", "shared", "check", "out", "see", "look", "meet", "me", "us", "on", "in", "google", "maps", "map", "pin", "dropped", "via", "from",
        "lets", "let", "go", "lugar", "dito", "punta", "tayo", "sa", "ng")

    /** [s] names something searchable: a word of 3+ letters that is not share-sheet filler. */
    private fun meaningful(s: String): Boolean =
        app.pillion.nav.search.PlaceText.words(s).any { w -> w.count { it.isLetter() } >= 3 && w !in FILLER }

    /**
     * Another place named next to [name]: "X or Y" on one line, or a second line that is a place of its own rather
     * than an address (a business / landmark name: no comma, no number, not a street / town / barangay), when the
     * first line is itself a standalone place (not a bare chain name, which the second line would locate:
     * "Jollibee\nSM Megamall" is a Jollibee in SM Megamall).
     */
    private fun twoPlaces(name: String, lines: List<String>): String? {
        val or = Regex("\\s+or\\s+", RegexOption.IGNORE_CASE)
        if (or.containsMatchIn(name)) { val parts = name.split(or).map { it.trim() }.filter { meaningful(it) }; if (parts.size >= 2) return parts[1] }
        if (lines.size != 2) return null
        val second = lines[1]
        if (second.contains(',') || second.any { it.isDigit() } || !meaningful(second)) return null
        val kind = app.pillion.nav.search.PhAddress.classify(second, OfflinePlaces.adminAreas())
        if (kind != app.pillion.nav.search.PhAddress.Kind.BUSINESS) return null
        val t1 = app.pillion.nav.search.PlaceText.tokens(name)
        val chain = Confidence.chainOf(t1)
        if (chain != null && Confidence.branchWords(t1, chain).isEmpty()) return null
        return second
    }
    /** When [lastPos] came from a real fix (ms); an old position is not used to rank a new search. */
    private var lastPosAt = 0.0
    /** The rider's personal verified places (JSON kept as given, see [setPersonalPlaces]). */
    private var personalJson = "[]"

    private fun newRequest(reqId: String, text: String, source: String, simulate: Boolean): DestRequest {
        val r = DestRequest(reqId, text, source)
        r.simulate = simulate
        dest = r
        return r
    }

    private fun fixOf(lat: Double, lon: Double): LatLng? =
        if (!lat.isNaN() && !lon.isNaN() && (lat != 0.0 || lon != 0.0)) LatLng(lat, lon) else null

    /** Position to rank a search around: the given fix, else a recent real one (10 min), else none. */
    private fun searchNear(lat: Double, lon: Double): LatLng? =
        fixOf(lat, lon) ?: lastPos?.takeIf { Date.now() - lastPosAt < 600_000 }

    /**
     * Start resolving a destination request (share text, link or typed text). [lat]/[lon] may be NaN: search
     * works without a fix (only routing needs one). A request is idempotent by [reqId]: the same id again is
     * ignored unless it ended in an error / not found (a retry). The newest request always wins.
     */
    fun submitRequest(reqId: String, text: String, lat: Double, lon: Double, accuracyM: Double, source: String) {
        val cur = dest
        if (cur != null && cur.reqId == reqId && cur.state != "error" && cur.state != "unresolved" && cur.state != "idle") {
            NavHost.log("nav: request $reqId already ${cur.state}: ignored"); return
        }
        startRequest(reqId, text, lat, lon, source, demo != null || simulateOnline)
        Work.pumpSoon()   // [perf] start the queued search work now (Work.kt)
    }

    /**
     * A place shared through the share sheet (Google Maps, Apple Maps, any app). The text is usually
     * "Name\nAddress\nhttps://maps.app.goo.gl/…". Google/Apple place positions may not be used with our
     * OpenStreetMap map (their terms), so the link gives the place's name and address, which are searched in
     * open data (offline places pack, then OpenStreetMap); only coordinates the user picked (a dropped pin,
     * typed lat,lon, a geo: or OpenStreetMap link) are used directly. See MapLinks. (= [submitRequest].)
     */
    fun navigateShared(text: String, lat: Double, lon: Double, simulate: Boolean) {
        startRequest("share-${++autoReq}", text, lat, lon, "share", simulate)
    }

    private fun startRequest(reqId: String, text: String, lat: Double, lon: Double, source: String, simulate: Boolean) {
        Wiring.install()
        val r = newRequest(reqId, text, source, simulate)
        r.lat = lat; r.lon = lon
        requestGen++
        Online.resetSearchDown()                    // a retry really retries (a failure is never kept as "not found")
        shareChoices = ""
        // A new destination: an old route choice must not be startable from the dash meanwhile.
        if (preview != null) { preview = null; if (target == null) freeRide() }
        val near = searchNear(lat, lon)
        val url = Regex("(?:https?://|geo:)\\S+", RegexOption.IGNORE_CASE).find(text)?.value
        val allLines = text.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("http", true) && !it.startsWith("geo:", true) }
        // "Dropped pin" and similar labels are not place names: never searched (they found random places).
        val lines = allLines.filter { !MapLinks.isPlaceholderName(it) }
        // "Directions from Your location to One-Stop Motoparts:" (a shared route) -> "One-Stop Motoparts";
        // "Check out Jollibee on Google Maps" / "Jollibee · Google Maps" (share-sheet wording) -> "Jollibee".
        val name = (lines.firstOrNull() ?: "").replace(Regex("^Directions (?:from .*? )?to ", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(Check out|Look at|See|Meet me at|I'm at|Here's|Location:?)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*(?:[-·|]\\s*)?(?:on|via|in)?\\s*Google Maps\\.?$", RegexOption.IGNORE_CASE), "")
            .trimEnd(':', '!', '.').trim()
        r.queryName = name.substringBefore(" - ").trim()
        // The share's lines with the first one cleaned ("Check out X on Google Maps" -> "X"): those words are
        // the share sheet's, not the place's (they came back as "words not in its name").
        val cleanLines = if (lines.isEmpty()) lines else (listOf(name) + lines.drop(1)).filter { it.isNotEmpty() }
        // Plus code in the text ("H4PJ+5P2 Shop - address"): an open standard, exact spot, no search needed.
        MapLinks.plusCode(lines.joinToString("\n"), near)?.let { (pos, rest) ->
            val label = rest.lines().firstOrNull()?.substringBefore(" - ")?.substringBefore(",")?.trim().orEmpty()
            resolvedPoint(r, pos, label.ifEmpty { "Shared place" }, lat, lon); return
        }
        if (url == null) {
            // Plain text "Name / Address" on two lines (or "Name - address"): the name (with and without the address), strictly;
            // the address alone only as a marked approximate destination.
            if (lines.isEmpty()) { requestError(r, ErrorCode.MISSING_INFO, "nothing to search in that share"); return }
            // Share-sheet filler with no place in it ("Check out this place on Google Maps", emoji): nothing to search.
            if (MapLinks.parseLatLng(text.trim()) == null && !meaningful(name)) { requestError(r, ErrorCode.MISSING_INFO, "no place name in that share: type the place name or address"); return }
            // Typed / pasted coordinates.
            MapLinks.parseLatLng(text.trim())?.let { resolvedPoint(r, it, "Dropped pin", lat, lon); return }
            var nm = name.substringBefore(" - ").trim()
            var addr = if (lines.size > 1) lines.drop(1).joinToString(", ") else name.substringAfter(" - ", "").trim()
            // Two different places in one share: search the first, never verify (the rider says which one).
            twoPlaces(nm, lines)?.let { other ->
                r.twoPlaces = other
                NavHost.log("nav: share names two places: \"${nm.substringBefore(" or ")}\" and \"$other\"")
                nm = nm.substringBefore(" or ").trim(); addr = ""
                resolveShare(r, listOf(nm), "", nm, lat, lon); return
            }
            // One line "Name, Town" (typed, or pasted): the name and its address.
            if (lines.size == 1 && addr.isEmpty() && nm.contains(',')) { addr = nm.substringAfter(',').trim(); nm = nm.substringBefore(',').trim() }
            // A street address typed / shared alone ("100 Dove Street"): also the address for the street fallback.
            if (addr.isEmpty() && app.pillion.nav.search.PhAddress.classify(nm) == app.pillion.nav.search.PhAddress.Kind.STREET) addr = nm
            // One line with a block / lot / house number and a barangay or town ("Blk 8 Lot 22 Brgy. Batasan Hills QC"):
            // an address too (for the town checks and the approximate area).
            if (addr.isEmpty()) app.pillion.nav.search.PhAddress.parse(nm, OfflinePlaces.adminAreas()).let { p ->
                if ((p.block.isNotEmpty() || p.lot.isNotEmpty() || p.houseNo.isNotEmpty()) && (p.barangay.isNotEmpty() || p.city.isNotEmpty())) addr = nm
            }
            r.queryName = nm
            resolveShare(r, listOf(cleanLines.joinToString(", "), nm), addr, nm, lat, lon)
            return
        }
        fun handle(resolved: String?) {
            if (dest !== r) { NavHost.log("nav: shared link opened after a newer request: dropped"); return }
            // NavHost.resolve contract: null = network failure (retry later), "" = the link opened but leads to no
            // Maps place (consent page, other site, HTTP 404 / expired link: retrying won't help), else the target URL.
            val notMaps = resolved != null && resolved.isEmpty()
            val final = resolved?.ifEmpty { null }
            NavHost.log("nav: shared link -> ${if (notMaps) "(not a map place)" else ShortLinks.redact(final ?: url)}")   // [lifecycle] no coordinates in logs
            val link = MapLinks.parse(final ?: url)
            val d = link?.directions
            if (d != null) {
                val label = name.substringBefore(" - ").trim().ifEmpty { d.destination.text.substringBefore(",").trim() }.ifEmpty { "Destination" }
                navigateDirections(r, d, near, lat, lon, label)
                return
            }
            val p = link?.place
            val pt = p?.point
            // a link holding only coordinates has no name: "Dropped pin" (not the numbers)
            if (pt != null) { resolvedPoint(r, pt, name.ifEmpty { p.text.takeIf { MapLinks.parseLatLng(it) == null && MapLinks.parseDms(it) == null } ?: "" }.ifEmpty { "Dropped pin" }, lat, lon); return }
            val linkText = (p?.text ?: "").takeIf { !MapLinks.isPlaceholderName(it) } ?: ""
            if (link == null && final != null && final != url) NavHost.log("nav: share: link format not recognised")
            // Most specific first: the shared name + address, the link's "name, address", the name alone.
            val shared = cleanLines.joinToString(", ")
            // A Google link with no position (the iPhone's "?q=<name, address>&ftid="): ask Google where that place
            // is, so the pin lands where Google Maps shows it, with no open-data search and no "Is this the place?".
            // Falls back to the open-data search when there is no key or Google has no answer.
            val googleText = if (linkText.length > shared.length) linkText else shared
            // No GPS fix yet (the share cold-started the app) is fine: Geocoding needs no origin (owner 2026-12-30:
            // the first share said "can't find", the second, with GPS running, worked).
            val from = near ?: lastPos
            if (link?.provider == MapLinks.Provider.GOOGLE && !r.googleTried && meaningful(googleText) && Online.hasGoogleKey()) {
                r.googleTried = true
                say("asking Google for \"${name.take(40)}\"…")
                Online.googlePlace(from, googleText) { gp, why ->
                    if (dest !== r) return@googlePlace
                    if (gp != null) { NavHost.log("nav: share: Google's position"); resolvedPoint(r, gp, name.ifEmpty { googleText.substringBefore(",") }, lat, lon) }
                    else { NavHost.log("nav: share: Google lookup failed ($why): open-data search"); handle(resolved) }
                }
                return
            }
            // The link's "Name, address" (Google ?q=) is more specific than a share text holding only the name.
            val first = if (linkText.length > shared.length && linkText.lowercase().contains(name.lowercase())) listOf(linkText, shared)
                else listOf(shared, linkText)
            val queries = (first + listOf(name.substringBefore(" - "), linkText.substringBefore(",")))
                .map { it.trim() }.filter { it.isNotEmpty() && meaningful(it) }.distinct()
            // Text lines AFTER the link: another share pasted behind this one (two places).
            val after = text.substringAfter(url, "").lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("http", true) && !MapLinks.isPlaceholderName(it) }
            if (after.isNotEmpty() && queries.isNotEmpty()) r.twoPlaces = after.first()
            if (queries.isEmpty()) {
                // [lifecycle] A bare short link that could not be (or may not be) opened: ask the rider to type it.
                // Coordinator: a link that could not be opened is a network failure (the app retries it when the
                // connection is back), not missing information; the message still offers typing the name.
                if (notMaps) requestError(r, ErrorCode.MISSING_INFO, "Couldn't open the shared link: type the place name or address.")
                else if (final == null && ShortLinks.isShort(url) && ShortLinks.enabled()) requestError(r, ErrorCode.NETWORK_UNAVAILABLE,
                    "Couldn't open the shared link (no internet, or Google didn't answer). Waypoint tries again when online, or type the place name or address.")
                else if (final == null && ShortLinks.isShort(url)) requestError(r, ErrorCode.MISSING_INFO,
                    "Shared links are not opened (setting). Type the place name or address.")
                else requestError(r, ErrorCode.MISSING_INFO, "no place in that link (a map view, not a place)")
                return
            }
            // Address for the approximate fallback: the share's other lines, or the link's text after the name.
            val before = text.substringBefore(url).lines().map { it.trim() }.filter { it.isNotEmpty() && !MapLinks.isPlaceholderName(it) }
            val addr = (if (r.twoPlaces != null) before.drop(1) else lines.drop(1)).joinToString(", ").ifEmpty { linkText.substringAfter(",", "").trim() }
            val nm = name.substringBefore(" - ").trim().ifEmpty { linkText.substringBefore(",").trim() }
            resolveShare(r, if (r.twoPlaces != null) queries.filter { q -> after.none { a -> q.contains(a) } } else queries, addr, nm, lat, lon)
        }
        // [lifecycle] Only Google short links are resolved (redirect target only, see ShortLinks); everything else,
        // full Google and Apple Maps URLs included, is parsed locally.
        // A link shared a moment ago can answer "not found" (HTTP 404) for the first seconds (ride log 2026-12-30: 404
        // at once, the same link worked 5 s later): try again twice, 2 s apart, before saying so.
        fun resolveShort(attempt: Int) {
            NavHost.resolve(url) { res ->
                if (dest !== r) return@resolve
                if (res == "" && attempt < 2) {
                    NavHost.log("nav: short link not ready yet, trying again in 2 s (${attempt + 1})")
                    Online.after(2000) { if (dest === r) resolveShort(attempt + 1) }
                    return@resolve
                }
                handle(res)
            }
        }
        if (ShortLinks.isShort(url) && ShortLinks.enabled()) resolveShort(0) else handle(null)
    }

    /** The request failed with a contract error code; the dash shows the message. */
    private fun requestError(r: DestRequest, code0: String, msg0: String) {
        if (dest !== r) return
        // No connection AND the offline packs are not (completely) on the phone yet: "initializing" — the request
        // waits and resumes by itself as soon as they are (see frame()).
        val packsMissing = code0 == ErrorCode.NETWORK_UNAVAILABLE && OfflineMap.supported() && !OfflinePlaces.available()
        val code = if (packsMissing) ErrorCode.INITIALIZING else code0
        val msg = if (packsMissing) "The offline maps are not on the phone yet: the request resumes when they are (or when online)" else msg0
        r.waitingForPacks = packsMissing
        r.state = if (code == ErrorCode.NOT_FOUND) "unresolved" else "error"
        if (code == ErrorCode.NOT_FOUND) r.classification = app.pillion.nav.search.Classification.UNRESOLVED
        r.setError(code, msg)
        say(msg); fail(msg)
    }

    /** Coordinates the rider picked (dropped pin, geo:, plus code): exact, VERIFIED, routed. */
    private fun resolvedPoint(r: DestRequest, pos: LatLng, label: String, lat: Double, lon: Double) {
        if (dest !== r) return
        val c = DestCandidate(label, pos, PlaceKind.COORDINATE, NameMatch.EXACT_POINT, listOf(SourceRef("rider", "", pos, "personal")))
        searchNear(lat, lon)?.let { c.distanceKm = app.pillion.nav.geo.Geo.distance(it, pos) / 1000.0 }
        applyDecision(r, Confidence.single(c), "dropped pin", lat, lon)
    }

    /**
     * A shared place name -> [ShareResolver] (strict matching, place-word check, confidence) -> VERIFIED: the
     * dash's route choice; otherwise the iPhone confirms first and the dash says "Check destination on iPhone".
     */
    private fun resolveShare(r: DestRequest, queries: List<String>, address: String, sharedName: String, lat: Double, lon: Double) {
        val near = searchNear(lat, lon)
        r.queryName = sharedName.ifEmpty { queries.firstOrNull()?.substringBefore(",") ?: "" }.trim()
        r.queryAddress = address
        r.admin = if (address.isEmpty()) emptyList() else app.pillion.nav.search.AddressText.parse(address).let { listOf(it.district, it.city) }.filter { it.isNotEmpty() }
        say("finding \"${r.queryName}\"…")
        ShareResolver.resolveRequest(ShareResolver.Request(queries, r.queryName, address), near, alive = { dest === r && r.state == "resolving" }) { o ->
            if (dest !== r) { NavHost.log("nav: share result for \"$sharedName\" dropped (a newer request came in)"); return@resolveRequest }
            val d = o.decision
            if (d == null) { requestError(r, o.errorCode ?: ErrorCode.NOT_FOUND, o.message); return@resolveRequest }
            applyDecision(r, d, o.how, lat, lon)
        }
    }

    /** Puts a decision into the request; VERIFIED routes on, anything else waits for the rider on the iPhone. */
    private fun applyDecision(r: DestRequest, d0: app.pillion.nav.search.Decision, how: String, lat: Double, lon: Double) {
        // A share naming two places is never verified: the first one's result, for the rider to confirm.
        val two = r.twoPlaces
        val d = if (two == null || d0.classification != app.pillion.nav.search.Classification.VERIFIED) d0 else {
            val rs = listOf(app.pillion.nav.search.Reason(app.pillion.nav.search.ReasonCode.UNMATCHED_WORDS, "The share also names \"${two.take(40)}\": check which place you mean")) + d0.reasons
            d0.selected?.let { it.classification = app.pillion.nav.search.Classification.NEEDS_CONFIRMATION; it.reasons.add(0, rs[0]) }
            app.pillion.nav.search.Decision("needs_confirmation", app.pillion.nav.search.Classification.NEEDS_CONFIRMATION, d0.candidates, d0.selected, rs, d0.confidence, null, "")
        }
        r.candidates.clear(); r.candidates += d.candidates
        r.selected = d.selected
        r.classification = d.classification
        r.kind = (d.selected ?: d.candidates.firstOrNull())?.kind
        r.reasons = d.reasons
        r.confidence = d.confidence
        r.how = how
        lastHow = how; lastVerified = d.classification == app.pillion.nav.search.Classification.VERIFIED
        if (d.errorCode != null && d.state != "needs_choice") r.setError(d.errorCode, d.message) else r.clearError()
        if (d.state == "unresolved") { requestError(r, d.errorCode ?: ErrorCode.NOT_FOUND, d.message); return }
        r.state = d.state
        if (d.state == "confirmed") {
            // A shared place becomes a pin with its card on the phone; the rider taps Directions (owner 2026-12-28:
            // no auto-route). Routing here would spend a Google route request that the app then throws away.
            if (!autoRouteShares && (r.source == "share" || r.source == "url")) { say("found \"${(r.selected?.name ?: r.queryName).take(40)}\": waiting for Directions"); return }
            planArrival(r) { routeTo(r, lat, lon) }; return
        }
        // Not sure: nothing routes until the rider confirms on the iPhone. The candidates also go to the current
        // app's "Did you mean?" list (a tap routes there, see navigateToPlace).
        if (d.state == "needs_choice") r.setError(ErrorCode.AMBIGUOUS, d.message)
        shareChoices = run {
            val o: dynamic = js("({})")
            o.title = "Check \"${r.queryName.take(30)}\": ${if (d.state == "needs_choice") "which one?" else "is this the place?"}"
            o.at = Date.now()
            o.places = JSON.parse<dynamic>(candidatesJson(d.candidates))
            o.reqId = r.reqId
            JSON.stringify(o)
        }
        d.selected?.let { planArrival(r) {} }
        say("check destination on iPhone: ${r.queryName} (${d.state}${d.reasons.firstOrNull()?.let { ", " + it.code } ?: ""})")
        dashWaitForRider(r)
    }

    /** "Check destination on iPhone" on the dash (a toast while a route runs, else the busy card). */
    private fun dashWaitForRider(r: DestRequest) {
        // Route choice on the phone (the dash keeps the live map): no waiting card on the dash meanwhile.
        if (preview != null && !routeChoiceOnDash) { busy(null); return }
        if (target != null && preview == null && nav?.route != null) { busy(null); renderer?.showToast("Check destination on iPhone", 6000) }
        else busy("Check destination on iPhone", r.queryName.take(40))
    }

    private fun candidatesJson(list: List<DestCandidate>): String {
        val arr = js("[]")
        for (c in list) {
            val o: dynamic = js("({})")
            o.name = c.name; o.address = listOf(c.street, c.city).filter { it.isNotEmpty() }.joinToString(", "); o.category = c.category
            o.source = c.sources.joinToString("+") { it.src }; o.lat = c.pos.lat; o.lon = c.pos.lon
            o.km = c.distanceKm ?: -1.0; o.id = c.id
            arr.push(o)
        }
        return JSON.stringify(arr)
    }

    /** Arrival point for the selected candidate (the Arrival plug-in; default: the place point). */
    private fun planArrival(r: DestRequest, then: () -> Unit) {
        val c = r.selected ?: return
        val personal = c.personalId?.let { id -> myPlaces.firstOrNull { it.id == id } }
        var called = false
        DestinationPlugins.arrival.plan(c, personal?.arrival) { plan ->
            if (called || dest !== r || r.selected !== c) return@plan
            called = true
            r.arrival = plan
            c.arrival = plan.confidence
            then()
        }
    }

    /** Route to the request's arrival point (or wait for a fix: state stays confirmed with gps_unavailable). */
    private fun routeTo(r: DestRequest, lat: Double, lon: Double) {
        if (dest !== r) return
        val c = r.selected ?: return
        val to = r.arrival?.pos ?: c.pos
        val from = fixOf(lat, lon) ?: lastPos?.takeIf { lastPosAt > 0 } ?: r.routeFrom
        if (from == null) {
            r.setError(ErrorCode.GPS_UNAVAILABLE, "Waiting for GPS to route to ${c.name.take(30)}")
            waitForFix(c.name, forever = true) { if (dest === r) { r.clearError(); routeTo(r, Double.NaN, Double.NaN) } }
            return
        }
        r.state = "confirmed"; r.routeTarget = to; r.routeFrom = from
        val onFail: (String, String) -> Unit = { code, msg -> if (dest === r) r.setError(code, msg) }
        if (r.via.isNotEmpty()) { navigateDirect(r.via, to, from, r.simulate, c.label(), onFail); return }
        navigate("${to.lat},${to.lon}", from.lat, from.lon, r.simulate, c.label(), onFail = onFail,
            arrival = r.arrival?.candidate, startNow = r.riderConfirmed, onCheck = { route, chk -> if (dest === r) arrivalChecked(r, route, chk) })
    }

    /**
     * The route's end graded (snap tier, road): snapM / confidence / reasons into the request. A tier that needs
     * the rider (snap >= 75 m, a road closed to motorcycles…) takes a destination the rider has not confirmed yet
     * off the dash's route choice and back to the iPhone.
     */
    private fun arrivalChecked(r: DestRequest, route: Route, chk: app.pillion.nav.route.ArrivalCheck) {
        val rs = chk.reasons.map { app.pillion.nav.search.Reason(it.code, it.text) }
        val a = r.arrival ?: ArrivalPlan(route.destination, "place", "The place itself (no entrance data)", null, null)
        r.arrival = a.withCheck(route.snapM, chk.confidence, rs)
        r.selected?.arrival = chk.confidence
        r.confidence = r.confidence?.let { d -> app.pillion.nav.search.Dimensions(d.identity, d.branch, d.position, d.address, d.admin, d.freshness, d.independentSources, chk.confidence) }
        if (rs.isNotEmpty()) r.reasons = (r.reasons + rs).distinctBy { it.code + it.text }
        if (chk.needsConfirmation && !r.riderConfirmed && r.state == "confirmed" && preview != null) {
            NavHost.log("nav: arrival needs the rider (${chk.tier}): back to the iPhone")
            preview = null
            r.state = "needs_confirmation"
            r.classification = app.pillion.nav.search.Classification.NEEDS_CONFIRMATION
            r.selected?.classification = app.pillion.nav.search.Classification.NEEDS_CONFIRMATION
            dashWaitForRider(r)
        }
    }

    // ---- the iPhone's confirmation screen (contract JS API) ----

    private fun current(reqId: String): DestRequest? = dest?.takeIf { it.reqId == reqId }
        ?: run { NavHost.log("nav: request $reqId is not the current one: ignored"); null }

    /** Personal places as parsed from [personalJson]. */
    private var myPlaces: List<PersonalPlace> = emptyList()

    /** The rider picked a candidate (a branch / result): it is selected and waits for confirmation. */
    fun chooseCandidate(reqId: String, candidateId: String) {
        val r = current(reqId) ?: return
        val c = r.candidates.firstOrNull { it.id == candidateId } ?: run { NavHost.log("nav: no candidate $candidateId"); return }
        // The one already selected (a tap on its own pin): nothing changes (keeps the state and the chosen entrance).
        if (r.selected === c) return
        pointChanged(r)
        r.selected = c
        r.classification = c.classification; r.kind = c.kind; r.reasons = c.reasons.toList(); r.confidence = c.dims
        r.clearError()
        r.arrival = null
        if (r.riderConfirmed) { r.state = "confirmed"; planArrival(r) { routeTo(r, Double.NaN, Double.NaN) }; return }
        r.state = "needs_confirmation"
        planArrival(r) {}
        dashWaitForRider(r)
    }

    /**
     * The destination point of [r] changes (another candidate, a moved pin, another entrance / arrival point): the
     * dash's route choice for the old point goes, and pending route / arrival-check answers for it are dropped.
     */
    private fun pointChanged(r: DestRequest) {
        requestGen++
        if (preview != null) { preview = null; if (target == null) freeRide() }
        r.routeTarget = null
    }

    /** The rider placed / moved the pin: a rider-verified point (kind personal), arrival "manual". */
    fun setManualPin(reqId: String, lat: Double, lon: Double) {
        val r = current(reqId) ?: return
        val pos = LatLng(lat, lon)
        val c = DestCandidate(r.selected?.name ?: r.queryName.ifEmpty { "Pinned spot" }, pos, PlaceKind.PERSONAL, NameMatch.EXACT_POINT,
            listOf(SourceRef("personal", "pin", pos, "personal")), r.selected?.category ?: "", r.selected?.street ?: "", r.selected?.city ?: "")
        Confidence.assess(c)
        c.id = "pin"
        pointChanged(r)
        r.candidates.removeAll { it.id == "pin" }
        r.candidates += c
        r.selected = c
        r.classification = c.classification; r.kind = c.kind; r.reasons = c.reasons.toList(); r.confidence = c.dims
        r.clearError()
        r.arrival = LandmarkArrival.manual(pos, pos, "Your pin")
        // Already confirmed (or riding there): the rider's own pin is the destination now, re-routed at once.
        if (r.riderConfirmed) { r.state = "confirmed"; routeTo(r, Double.NaN, Double.NaN); return }
        r.state = "needs_confirmation"
        dashWaitForRider(r)
    }

    /** The rider picked one of the arrival plan's entrances. */
    fun chooseEntrance(reqId: String, entranceId: String) {
        val r = current(reqId) ?: return
        val a = r.arrival ?: return
        val chosen = DestinationPlugins.arrival.choose(a, entranceId) ?: return
        pointChanged(r)
        r.arrival = chosen; r.selected?.arrival = chosen.confidence
        if (r.riderConfirmed) routeTo(r, Double.NaN, Double.NaN)
    }

    /** The rider set the arrival point by hand. */
    fun setArrival(reqId: String, lat: Double, lon: Double) {
        val r = current(reqId) ?: return
        pointChanged(r)
        r.arrival = LandmarkArrival.manual(r.selected?.pos ?: LatLng(lat, lon), LatLng(lat, lon), "Your arrival point")
        r.selected?.arrival = 1.0
        if (r.riderConfirmed) routeTo(r, Double.NaN, Double.NaN)
    }

    /**
     * The rider confirmed the destination on the iPhone: route now from ([lat],[lon]) (NaN = the last fix; none:
     * state stays confirmed with error gps_unavailable until a fix arrives). The dash shows the route choice.
     */
    fun confirmDestination(reqId: String, lat: Double, lon: Double) {
        val r = current(reqId) ?: return
        if (r.selected == null && r.candidates.size == 1) r.selected = r.candidates[0]
        if (r.selected == null) { NavHost.log("nav: confirm $reqId: no candidate selected"); return }
        r.state = "confirmed"; r.clearError(); r.riderConfirmed = true
        shareChoices = ""
        busy(null)
        if (r.arrival == null) planArrival(r) { routeTo(r, lat, lon) } else routeTo(r, lat, lon)
    }

    /** Back to idle (the route of this request, if any, stops too). */
    fun cancelDestination(reqId: String) {
        val r = current(reqId) ?: return
        val routing = r.routeTarget != null && target != null
        r.state = "idle"; r.clearError()
        shareChoices = ""
        busy(null)
        requestGen++                                   // drop this request's pending answers
        afterFix = null
        if (preview != null) { preview = null; if (target == null) freeRide() }
        if (routing) { target = null; viaPoints = ArrayList(); freeRide() }
    }

    /**
     * The rider's personal verified destinations (JSON array, see app.pillion.nav.search.PersonalPlace), stored by
     * the iPhone app. Invalid JSON keeps the previous list. Returns the number of places taken.
     */
    fun setPersonalPlaces(json: String): Int {
        val list = try { parsePersonal(json) } catch (e: Throwable) { NavHost.log("nav: personal places: bad JSON (${e.message})"); return -1 }
        myPlaces = list; personalJson = json
        ShareResolver.personal = list
        NavHost.log("nav: ${list.size} personal places")
        return list.size
    }

    fun personalPlaces(): String = personalJson

    private fun parsePersonal(json: String): List<PersonalPlace> {
        val a = JSON.parse<dynamic>(json)
        val out = ArrayList<PersonalPlace>()
        for (i in 0 until (a.length as Int)) {
            val o = a[i]
            val lat = (o.lat as Number?)?.toDouble() ?: continue
            val lon = (o.lon as Number?)?.toDouble() ?: continue
            val al = ArrayList<String>()
            val aa = o.aliases
            if (aa != null && aa != undefined) for (j in 0 until (aa.length as Int)) (aa[j] as String?)?.let { al += it }
            val ar = o.arrival
            val arrival = if (ar != null && ar != undefined && ar.lat != null) LatLng((ar.lat as Number).toDouble(), (ar.lon as Number).toDouble()) else null
            out += PersonalPlace(((o.id as Any?) ?: "p$i").toString(), (o.name as String?) ?: continue, al, LatLng(lat, lon), arrival,
                (o.verifiedAt as String?) ?: "", (o.address as String?) ?: "", (o.category as String?) ?: "")
        }
        return out
    }

    /**
     * Directions shared from a map app: each stop and the destination searched (or a picked spot). The
     * destination goes through the same confidence rules: VERIFIED routes via the stops; otherwise the rider
     * confirms first (the stops are kept). A stop that is ambiguous or not found is skipped (logged).
     */
    private fun navigateDirections(r: DestRequest, d: MapLinks.Directions, near: LatLng?, lat: Double, lon: Double, label: String) {
        val stops = ArrayList<LatLng>()
        val names = ArrayList<String>()
        r.queryName = label
        fun next(i: Int) {
            if (dest !== r) { NavHost.log("nav: shared directions dropped (a newer request came in)"); return }
            if (i == d.stops.size) {
                r.via = stops.toList(); r.viaNames = names.toList()
                NavHost.log("nav: shared route: ${stops.size} of ${d.stops.size} stops found")
                val dp = d.destination.point
                if (dp != null) { resolvedPoint(r, dp, label, lat, lon); return }
                fun openData() = resolveShare(r, listOf(d.destination.text, d.destination.text.substringBefore(",")), d.destination.text.substringAfter(",", "").trim(), label, lat, lon)
                // Google's pin for the destination as well (as for a shared place), else the open-data search.
                if (Online.hasGoogleKey() && meaningful(d.destination.text)) Online.googlePlace(near ?: lastPos, d.destination.text) { gp, _ ->
                    if (dest !== r) return@googlePlace
                    if (gp != null) resolvedPoint(r, gp, label, lat, lon) else openData()
                } else openData()
                return
            }
            val s = d.stops[i]
            val pt = s.point
            val nm = s.text.substringBefore(",").trim()
            if (pt != null) { stops += pt; names += nm; next(i + 1); return }
            fun openData() = ShareResolver.resolve(listOf(s.text, s.text.substringBefore(",")), s.text.substringAfter(",", "").trim(), near) { res, _ ->
                if (res != null) { stops += res.pos; names += nm } else NavHost.log("nav: stop \"${s.text.take(30)}\" not found or ambiguous: skipped")
                next(i + 1)
            }
            // Google's pin for the stop's "name, address" (as Google Maps placed it), else the open-data search.
            if (Online.hasGoogleKey() && meaningful(s.text)) Online.googlePlace(near ?: lastPos, s.text) { gp, _ ->
                if (dest !== r) return@googlePlace
                if (gp != null) { stops += gp; names += nm; next(i + 1) } else openData()
            } else openData()
        }
        next(0)
    }

    /** Stops still ahead on a route shared from a map app (kept for online reroutes; dropped when passed). */
    private var viaPoints: MutableList<LatLng> = ArrayList()

    private fun passVia(pos: LatLng) {
        if (viaPoints.isNotEmpty() && app.pillion.nav.geo.Geo.distance(viaPoints[0], pos) < 80) {
            val p = viaPoints.removeAt(0)
            val n = stopNames.remove(p)
            if (target != null) { renderer?.showToast(if (n.isNullOrEmpty()) "Stop reached" else "Stop reached: ${n.substringBefore(",")}"); saveTrip() }
        }
    }

    // ---- stops on the way (phone "Add stop", like Google Maps) ----
    /** Names of the rider's stops (shared directions' stops have none). */
    private val stopNames = HashMap<LatLng, String>()
    private var stopGen = 0

    /**
     * Adds a stop to the route choice or the running route, where it adds the least detour (straight-line), and
     * routes again through it. "" = being added; otherwise why not.
     */
    fun addStop(lat: Double, lon: Double, name: String): String {
        val p = LatLng(lat, lon)
        val dest = (if (preview != null) previewTarget else target) ?: return "No route: choose a destination first"
        if (viaPoints.size >= 8) return "Up to 8 stops"
        val from = lastPos ?: previewFrom ?: return "No GPS position yet"
        val g = app.pillion.nav.geo.Geo
        if (g.distance(from, p) < 100) return "That place is where you are now"
        if (g.distance(dest, p) < 50) return "That's the destination"
        val pts = listOf(from) + viaPoints + listOf(dest)
        var best = viaPoints.size; var bestAdd = Double.MAX_VALUE
        for (i in 0..viaPoints.size) {
            val add = g.distance(pts[i], p) + g.distance(p, pts[i + 1]) - g.distance(pts[i], pts[i + 1])
            if (add < bestAdd) { bestAdd = add; best = i }
        }
        viaPoints.add(best, p); stopNames[p] = name
        NavHost.log("nav: stop added (${viaPoints.size} now, position ${best + 1})")
        rerouteForStops("Stop added: ${name.substringBefore(",").ifEmpty { "stop" }}") { viaPoints.remove(p); stopNames.remove(p) }
        return ""
    }

    /** Removes stop [index] (order of [stopsInfo]) and routes again. */
    fun removeStop(index: Int): String {
        if (index !in viaPoints.indices) return "No such stop"
        val p = viaPoints.removeAt(index); val n = stopNames.remove(p)
        NavHost.log("nav: stop removed (${viaPoints.size} left)")
        rerouteForStops("Stop removed") { viaPoints.add(minOf(index, viaPoints.size), p); if (n != null) stopNames[p] = n }
        return ""
    }

    /** The stops still ahead: JSON [{name,lat,lon}]. */
    fun stopsInfo(): String {
        val arr = js("[]")
        for (p in viaPoints) { val o: dynamic = js("({})"); o.name = stopNames[p] ?: "Stop"; o.lat = p.lat; o.lon = p.lon; arr.push(o) }
        return JSON.stringify(arr)
    }

    private fun rerouteForStops(okToast: String, undo: () -> Unit) {
        val gen = ++stopGen
        val dest = (if (preview != null) previewTarget else target) ?: return
        val from = lastPos ?: previewFrom ?: return
        val via = viaPoints.toList()
        val choosing = preview != null
        say("routing via ${via.size} stop${if (via.size == 1) "" else "s"}…")
        fun failed(msg: String) {
            undo(); say("stop: $msg"); renderer?.showToast("Couldn't route via that stop")
        }
        if (choosing) {
            Online.routes(from, dest, lastHeading, 2, via, previewArrival) { routes, msg ->
                if (gen != stopGen || preview == null) return@routes
                if (routes.isEmpty()) { failed(msg); return@routes }
                preview = routes; previewSel = 0; previewFrom = from
                renderer?.showToast(okToast)
                say("${routes.size} route${if (routes.size > 1) "s" else ""} to ${targetName.substringBefore(",")} via ${via.size} stop(s): choose, then Go / Start")
            }
        } else {
            Online.route(from, dest, lastHeading, via) { route, msg ->
                if (gen != stopGen || target == null) return@route
                if (route == null) { failed(msg); return@route }
                startOnlineRoute(route, firstStart = false)
                renderer?.showToast(okToast)
            }
        }
    }

    /** Runs once the first GPS fix arrives (a share or search that came before it); see [waitForFix]. */
    private var afterFix: (() -> Unit)? = null
    private var afterFixDeadline = 0.0
    /** Called when the 30 s wait for a fix ends without one (the request gets gps_unavailable). */
    private var afterFixTimeout: (() -> Unit)? = null

    /** No position yet (the app was just opened by a share): wait up to 30 s for GPS instead of failing. */
    private fun waitForFix(label: String, forever: Boolean = false, onTimeout: (() -> Unit)? = null, action: () -> Unit) {
        afterFixTimeout = onTimeout
        say("waiting for GPS…")
        busy("Waiting for GPS…", label.take(40))
        afterFix = action
        // A destination the rider confirmed waits for the fix as long as it takes (contract: gps_unavailable).
        afterFixDeadline = if (forever) Double.POSITIVE_INFINITY else Date.now() + 30_000
    }

    /** Route of shared directions: no route choice, the ride starts right away. */
    private fun navigateDirect(stops: List<LatLng>, dest: LatLng, fromIn: LatLng?, simulate: Boolean, label: String,
                               onFail: ((String, String) -> Unit)? = null) {
        val from = fromIn ?: lastPos
        if (from == null) { waitForFix(label) { navigateDirect(stops, dest, lastPos, simulate, label, onFail) }; return }
        preview = null
        if (simulate) { demo = null; target = null; lastPos = from; freeRide(); parked = true }
        simulateOnline = simulate
        target = dest; targetName = label; viaPoints = stops.toMutableList()
        val via = if (stops.isEmpty()) "" else " via ${stops.size} stop${if (stops.size > 1) "s" else ""}"
        say("shared route to $label$via…")
        Online.routes(from, dest, lastHeading, 0, viaPoints) { routes, msg ->
            if (routes.isEmpty()) { onFail?.invoke(ErrorCode.ROUTING_FAILED, msg); say(msg); fail(msg); return@routes }
            busy(null)
            startOnlineRoute(routes[0], firstStart = true)
            renderer?.showToast("Route to ${label.substringBefore(",")}$via")
            warnSnap(routes[0])
        }
    }

    // ---- Destination search for the app panel (search-as-you-type) ----

    private fun placesJson(list: List<app.pillion.nav.search.Place>, near: LatLng?): String {
        val arr = js("[]")
        for (p in list) {
            val o: dynamic = js("({})")
            o.name = p.name; o.address = p.address; o.category = p.category; o.source = p.source
            o.lat = p.pos.lat; o.lon = p.pos.lon
            o.km = if (near == null) -1.0 else app.pillion.nav.geo.Geo.distance(near, p.pos) / 1000.0
            arr.push(o)
        }
        return JSON.stringify(arr)
    }

    private fun nearOf(lat: Double, lon: Double) = if (!lat.isNaN() && !lon.isNaN() && (lat != 0.0 || lon != 0.0)) LatLng(lat, lon) else lastPos

    /** Instant suggestions from the offline places pack: JSON [{name,address,category,source,lat,lon,km}]. */
    fun suggest(query: String, lat: Double, lon: Double): String {
        val near = nearOf(lat, lon)
        return placesJson(OfflinePlaces.search(query, near, 8), near)
    }

    /**
     * Offline suggestions merged with online ones (Photon; Nominatim's policy forbids autocomplete).
     * Call after the rider pauses typing. cb(JSON) on the script queue.
     */
    fun suggestOnline(query: String, lat: Double, lon: Double, cb: (String) -> Unit) {
        val near = nearOf(lat, lon)
        val local = OfflinePlaces.search(query, near, 8)
        if (query.trim().length < 3) { cb(placesJson(local, near)); return }
        Online.photonSearch(query, near) { online ->
            if (local.isEmpty() && online.isEmpty()) { typoRetry(query, near, cb); return@photonSearch }
            val merged = app.pillion.nav.search.PlaceText.dedupe((local + online).sortedByDescending { it.score }).take(10)
            cb(placesJson(merged, near))
        }
    }

    /**
     * Search (Enter, the results list), like Google Maps: places of that name near the rider. Photon inside a box
     * of [NEAR_KM] around the rider, nearest first, kept only when the name / address has every word typed, so
     * "Starbucks Hiraya" still finds that one branch far away. Nothing near: the normal search ([suggestOnline]).
     * No position: the normal search. cb(JSON) on the script queue.
     */
    fun searchPlaces(query: String, lat: Double, lon: Double, cb: (String) -> Unit) {
        val near = nearOf(lat, lon)
        val q = query.trim()
        if (near == null || q.length < 3) { suggestOnline(query, lat, lon, cb); return }
        val dLat = NEAR_KM / 111.32; val dLon = NEAR_KM / (111.32 * kotlin.math.cos(near.lat * kotlin.math.PI / 180))
        val box = "${near.lon - dLon},${near.lat - dLat},${near.lon + dLon},${near.lat + dLat}"
        val words = app.pillion.nav.search.PlaceText.lowerFold(q).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }
        Online.photonQuery(q, near, bbox = box) { online, _ ->
            val hits = online.filter { p ->
                val text = app.pillion.nav.search.PlaceText.lowerFold(p.name + " " + p.address)
                words.all { text.contains(it) } && app.pillion.nav.geo.Geo.distance(near, p.pos) <= NEAR_KM * 1000
            }
            if (hits.isEmpty()) { suggestOnline(query, lat, lon, cb); return@photonQuery }
            NavHost.log("nav: \"$q\": ${hits.size} near (within $NEAR_KM km)")
            cb(placesJson(app.pillion.nav.search.PlaceText.dedupe(hits.sortedBy { app.pillion.nav.geo.Geo.distance(near, it.pos) }).take(10), near))
        }
    }

    /**
     * Nothing found: probably a typo ("starbuks"). Photon matches word beginnings, so search again with shorter
     * beginnings of the longest word (down to 4 letters, at most 3 tries) and keep only places whose name has a
     * word within a small edit distance of what was typed (1 for words up to 5 letters, else 2). General spelling
     * tolerance, no list of corrections. cb gets [] when that finds nothing either.
     */
    private fun typoRetry(query: String, near: LatLng?, cb: (String) -> Unit) {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val word = words.maxByOrNull { it.length } ?: run { cb("[]"); return }
        if (word.length < 5) { cb("[]"); return }
        val typed = word.lowercase()
        val maxDist = if (typed.length <= 5) 1 else 2
        fun close(name: String) = name.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).any { w ->
            w.isNotEmpty() && kotlin.math.abs(w.length - typed.length) <= maxDist && editDistance(w, typed) <= maxDist
        }
        fun attempt(cut: Int, tries: Int) {
            val len = typed.length - cut
            if (len < 4 || tries == 0) { cb("[]"); return }
            val q = words.joinToString(" ") { if (it === word) it.substring(0, len) else it }
            Online.photonSearch(q, near) { online ->
                val good = online.filter { close(it.name) }
                if (good.isNotEmpty()) {
                    NavHost.log("nav: \"$query\" looked like a typo: results for \"$q\" (${good.size})")
                    cb(placesJson(app.pillion.nav.search.PlaceText.dedupe(good.sortedByDescending { it.score }).take(10), near))
                } else attempt(cut + 1, tries - 1)
            }
        }
        attempt(1, 3)
    }

    /** Levenshtein distance (small words only). */
    private fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** Load the places pack ahead of typing (the search panel opened). */
    fun preloadPlaces() { OfflinePlaces.preload(lastPos) }

    /** Attribution line for the search panel. */
    val placesAttribution: String get() = OfflinePlaces.attribution.ifEmpty { "Places © Overture Maps Foundation" } +
        " · Search © OpenStreetMap contributors (Nominatim, Photon)"

    /** A suggestion the rider picked: route straight to its position (no second search). */
    fun navigateToPlace(name: String, placeLat: Double, placeLon: Double, lat: Double, lon: Double, simulate: Boolean) {
        shareChoices = ""
        lastHow = "picked from the list"; lastVerified = true
        val pos = LatLng(placeLat, placeLon)
        // A candidate of the request waiting for the rider ("Did you mean?" in the current app): the rider's choice
        // confirms it. Otherwise a suggestion picked from the search list: the rider's own choice too.
        val cur = dest
        val c0 = cur?.takeIf { it.waitingForRider }?.candidates?.firstOrNull { app.pillion.nav.geo.Geo.distance(it.pos, pos) < 5 }
        val r = if (cur != null && c0 != null) cur else newRequest("pick-${++autoReq}", name, "picked", simulate)
        val c = c0 ?: DestCandidate(name, pos, PlaceKind.BUSINESS, NameMatch.FULL, listOf(SourceRef("search", "", pos, "unknown"))).also {
            it.id = "c1"; Confidence.assess(it); r.candidates += it; r.queryName = name
        }
        r.selected = c; r.classification = c.classification; r.kind = c.kind; r.reasons = c.reasons.toList(); r.confidence = c.dims
        r.clearError(); r.state = "confirmed"; r.how = "picked from the list"; r.routeTarget = pos
        r.arrival = app.pillion.nav.search.ArrivalPlan(pos, "place", "The place itself (no entrance data)", null, null)
        // A shared route's stops (Google Maps "Add stop", shared): the place card's Directions keeps them (ride log
        // 2026-12-30: a route with 2 stops was routed straight to the last place).
        // (the shared place is usually "confirmed" already: match the request by its place, within 5 m)
        val share = cur?.takeIf { q -> q.via.isNotEmpty() && q.candidates.any { app.pillion.nav.geo.Geo.distance(it.pos, pos) < 5 } }
        val via = share?.via ?: emptyList()
        if (share != null) { stopNames.clear(); via.forEachIndexed { i, p -> share.viaNames.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let { stopNames[p] = it } } }
        navigate("$placeLat,$placeLon", lat, lon, simulate, name, onFail = { code, msg -> if (dest === r) r.setError(code, msg) }, via = via)
    }

    /**
     * After a share the resolver was not sure about: JSON {title, at (ms), places:[{name,address,category,
     * source,lat,lon,km}]} for the app's "Did you mean?" list (empty when there is nothing to choose).
     */
    var shareChoices = ""
        private set

    /**
     * Bumped by every new destination request (share, search, Home…): a slow answer to an older request must
     * not replace the newer destination (share A, then B, A's search finishing last used to win).
     */
    private var requestGen = 0
    /** Radius of "near me" for search results (searchPlaces). */
    private val NEAR_KM = 8.0

    private fun navigate(query: String, lat: Double, lon: Double, simulate: Boolean, label: String, fallbacks: List<String> = emptyList(),
                         onFound: ((LatLng, String) -> Unit)? = null, onFail: ((String, String) -> Unit)? = null,
                         arrival: app.pillion.nav.route.ArrivalCandidate? = null, startNow: Boolean = false,
                         onCheck: ((Route, app.pillion.nav.route.ArrivalCheck) -> Unit)? = null,
                         via: List<LatLng> = emptyList()) {
        val from = if (!lat.isNaN() && !lon.isNaN()) LatLng(lat, lon) else lastPos
        val gen = ++requestGen
        if (from == null) {
            waitForFix(label.ifEmpty { query }, onTimeout = { onFail?.invoke(ErrorCode.GPS_UNAVAILABLE, "No GPS position: go outside and try again") }) {
                navigate(query, Double.NaN, Double.NaN, simulate, label, fallbacks, onFound, onFail, arrival, startNow, onCheck, via) }; return
        }
        viaPoints = via.toMutableList()
        // Go again on the same destination while choosing = start the selected route.
        if (preview != null && query.trim().equals(previewQuery, ignoreCase = true)) { startPreview(); return }
        preview = null
        if (simulate) {
            // Parked test: stand still at the start while searching (don't keep riding the old route).
            demo = null; target = null; lastPos = from
            freeRide(); parked = true
        }
        simulateOnline = simulate
        say("searching \"${ShortLinks.redactText(query)}\"…")   // no coordinates in logs
        Online.search(query, from) { pos, name ->
            if (gen != requestGen) { NavHost.log("nav: result for \"$query\" dropped (a newer request came in)"); return@search }
            if (pos == null) {
                if (fallbacks.isNotEmpty()) { navigate(fallbacks[0], lat, lon, simulate, label, fallbacks.drop(1), onFound, onFail, arrival, startNow, onCheck); return@search }
                onFail?.invoke(ErrorCode.NOT_FOUND, name)
                say(name); fail(name); return@search
            }
            onFound?.invoke(pos, name)
            // The running route (if any) keeps its target until the new route actually starts (Go / confirm).
            val label2 = label.ifEmpty { name }
            say("routing to $label2…")
            Online.routes(from, pos, lastHeading, if (startNow) 0 else 2, viaPoints.toList(), arrival = arrival) { routes, msg ->
                if (gen != requestGen) { NavHost.log("nav: routes for \"$query\" dropped (a newer request came in)"); return@routes }
                if (routes.isEmpty()) { onFail?.invoke(ErrorCode.ROUTING_FAILED, msg); say(msg); fail(msg); return@routes }
                busy(null)
                targetName = label2
                if (startNow) {
                    // The rider confirmed on the iPhone: the route starts (it replaces a running one only now).
                    preview = null; target = pos
                    startOnlineRoute(routes[0], firstStart = true)
                    renderer?.showToast("Route to ${label2.substringBefore(",")}")
                    warnSnap(routes[0], pos, arrival, onCheck)
                    return@routes
                }
                // Show the options on the dash; zoom +/- switches; Go / Start (or double-press +) starts.
                preview = routes; previewSel = 0; previewFrom = from; previewQuery = query.trim(); previewTarget = pos; previewArrival = arrival
                previewDeadline = Date.now() + 10_000
                warnSnap(routes[0], pos, arrival, onCheck)
                say("${routes.size} route${if (routes.size > 1) "s" else ""} to ${targetName.substringBefore(",")}: choose, then Go / Start")
            }
        }
    }

    // ---- arrival check (acc/arrival, docs/ARRIVAL.md): tiered snap warning; the request flow is not changed ----
    /** Result of the last arrival check (for destinationInfo().arrival); null before the first route. */
    var lastArrivalCheck: app.pillion.nav.route.ArrivalCheck? = null
        private set

    /**
     * Grades where the route ends: snap distance from the arrival point (0-25 m ok, 25-75 inspect, 75-150 confirm,
     * > 150 manual), the road it ends on (/locate: expressway, closed to motorcycles, tunnel / flyover, private),
     * and a U-turn just before arriving (far side of a divided road). Replaces the single 250 m warning.
     */
    private fun warnSnap(route: Route, to: LatLng? = target, arrivalIn: app.pillion.nav.route.ArrivalCandidate? = null,
                         onCheck: ((Route, app.pillion.nav.route.ArrivalCheck) -> Unit)? = null) {
        val dest = to ?: return
        val arrival = arrivalIn ?: app.pillion.nav.route.Arrival.plan(app.pillion.nav.route.ArrivalInput(dest)).chosen
        val gen = requestGen
        Online.checkArrival(route, arrival) { chk ->
            if (gen != requestGen) return@checkArrival   // a newer destination came in meanwhile
            lastArrivalCheck = chk
            onCheck?.invoke(route, chk)
            val m = route.snapM
            NavHost.log("nav: arrival ${chk.tier} snap ${m.toInt()} m conf ${chk.confidence}" +
                chk.reasons.joinToString("") { "; ${it.code}: ${it.text}" })
            val far = if (m >= 1000) "${(m / 100).toInt() / 10.0} km" else "${m.toInt()} m"
            val toast = when {
                chk.tier == app.pillion.nav.route.SnapTier.MANUAL -> "Destination $far off the road: set the arrival on the iPhone"
                chk.tier == app.pillion.nav.route.SnapTier.CONFIRM && chk.reasons.all { it.code == "snap_far" } -> "Destination $far off the road: check the pin"
                chk.needsConfirmation || chk.tier != app.pillion.nav.route.SnapTier.OK ->
                    chk.reasons.firstOrNull { it.code == "arrival_uncertain" }?.text?.let { "Check arrival: " + it.substringBefore(":").take(60) }
                else -> null
            }
            if (toast != null) renderer?.showToast(toast, 6000)
        }
    }
    // ---- end arrival check ----

    private fun startOnlineRoute(route: Route, firstStart: Boolean) {
        parked = false
        corridorLoaded = false
        saveTrip()
        fasterOffer = null; fasterNextAt = Date.now() + FASTER_EVERY_MS
        val km = (route.length / 100).toInt() / 10.0
        if (firstStart) {
            nav = newSession(route)
            if (simulateOnline) {
                demo = GpsSimulator(route.polyline, roads, GpsSimConfig(cruiseKmh = 40.0)); lastFrameMs = -1.0
            } else { demo = null; liveT0 = -1.0 }
        } else {
            nav?.start(route); followed = null // demo follows on next frame
        }
        if (lastPos?.let { OfflineMap.covers(it) } == true) {
            startOfflineCorridor(route)
            say("navigating: $km km to $targetName (offline map)"); return
        }
        // A long route's corridor is one huge request the map servers refuse (HTTP 414 on a 54.6 km ride, 2026-12-30:
        // no roads on the dash the whole way): long routes get the map around the rider instead, as they ride.
        if (route.length > LONG_ROUTE_M) {
            corridorBusy = false
            say("${if (firstStart) "route" else "rerouted"}: $km km to $targetName (map loads around you as you ride)"); return
        }
        say("${if (firstStart) "route" else "rerouted"}: $km km to $targetName, downloading map…")
        // Roads 800 m either side: the auto zoom shows up to about 770 m to each side when it zooms out for a
        // turn ahead (300 m left the edges of the picture empty). Parks and water stay at 300 m (smaller answer).
        corridorBusy = true
        Online.corridor(route, 800, 300) { net, msg ->
            corridorBusy = false
            if (net == null) { say("$km km to $targetName ($msg; no map, guidance still works)"); return@corridor }
            useNetwork(net); corridorLoaded = true
            say("navigating: $km km to $targetName (${net.ways.size} roads)")
        }
    }

    private fun requestOnlineReroute(from: LatLng, heading: Double?) {
        val dest = target ?: return
        val now = Date.now()
        if (onlineBusy || now - lastOnlineRerouteMs < 8000) return
        onlineBusy = true; lastOnlineRerouteMs = now
        // A stop from Google that the rider has already passed by (now closer to the destination than the
        // stop is) is dropped instead of sending them back to it.
        val g = app.pillion.nav.geo.Geo
        while (viaPoints.isNotEmpty() && g.distance(from, dest) < g.distance(viaPoints[0], dest) - 150) {
            NavHost.log("nav: skipping a passed stop"); viaPoints.removeAt(0)
        }
        Online.route(from, dest, heading, viaPoints.toList()) { route, msg ->
            onlineBusy = false
            if (route == null) { NavHost.log("nav: online reroute failed: $msg"); return@route }
            startOnlineRoute(route, firstStart = false)
        }
    }

    // ---- faster route while riding (Google traffic, owner 2026-12-28) ----
    /** Next check (Date.now() ms); set when a route starts, so the first check is [FASTER_EVERY_MS] into it. */
    private val FASTER_EVERY_MS = 5 * 60_000.0
    private val FASTER_OFFER_MS = 20_000.0
    private val FASTER_DAILY_BUDGET = 20
    private var fasterNextAt = 0.0
    private var fasterBusy = false
    /** A quicker route offered on the dash (double + takes it, double - keeps the current one) until [fasterOfferUntil]. */
    private var fasterOffer: Route? = null
    private var fasterOfferUntil = 0.0

    /**
     * Every [FASTER_EVERY_MS] on a Google route: asks Google again from here. The fresh route that follows the
     * current one updates the time left and the traffic colours; a clearly quicker different route is offered.
     * Only with a real ride (no demo), more than 2 km to go, and while today's Google requests stay under
     * [FASTER_DAILY_BUDGET] (the cap is 30: the rest stays for routing and recalculating).
     */
    private fun checkFaster(s: NavState) {
        val now = Date.now()
        if (fasterOffer != null && now > fasterOfferUntil) { fasterOffer = null; NavHost.log("nav: faster route offer expired") }
        val r = s.route ?: return
        val dest = target ?: return
        val from = lastPos ?: return
        if (demo != null || simulateOnline || r.source != "google" || s.status != NavStatus.NAVIGATING) return
        if (now < fasterNextAt || fasterBusy || onlineBusy || fasterOffer != null || s.remainingM < 2000) return
        fasterNextAt = now + FASTER_EVERY_MS
        val used = Online.googleUsedToday()
        if (used >= FASTER_DAILY_BUDGET) { NavHost.log("nav: faster route check skipped ($used Google requests today)"); return }
        fasterBusy = true
        val along = s.along
        val remainingS = s.remainingS
        Online.googleCheck(from, dest, lastHeading, viaPoints.toList()) { routes, msg ->
            fasterBusy = false
            if (nav?.route !== r) { NavHost.log("nav: faster route check dropped (the route changed)"); return@googleCheck }
            if (routes.isEmpty()) { NavHost.log("nav: faster route check failed: $msg"); return@googleCheck }
            val res = app.pillion.nav.route.FasterRoute.compare(routes, r, along, remainingS)
            res.same?.let { app.pillion.nav.route.FasterRoute.applyLive(r, it, along) }
            val o = res.faster
            NavHost.log("nav: faster route check: ${routes.size} routes, current ${res.same?.durationS?.let { "${(it / 60).toInt()} min" } ?: "not among them"}" +
                (if (o != null) ", offer saves ${(res.savingS / 60).toInt()} min" else ", no quicker way"))
            if (o == null) return@googleCheck
            fasterOffer = o; fasterOfferUntil = Date.now() + FASTER_OFFER_MS
            val min = kotlin.math.round(res.savingS / 60).toInt()
            renderer?.showToast("Faster route: $min min less. Press + twice", FASTER_OFFER_MS.toLong())
        }
    }

    private fun takeFaster() {
        val o = fasterOffer ?: return
        fasterOffer = null
        say("faster route taken")
        startOnlineRoute(o, firstStart = false)
        renderer?.showToast("Faster route")
    }

    /** Cancel the online destination and go back to the built-in test route. */
    fun clearDestination() { target = null; say("idle") }

    /** Simulated ride along the test route (for parked bike tests). */
    /** true = a confirmed shared place routes at once (the old flow: dash-only tests, phonejs/sim.html). */
    var autoRouteShares = false

    /** Ride tests (phonejs/ridetest.js): reroute with the offline map only (no network, same answer every run). */
    var offlineOnly = false

    /**
     * Ride tests: navigate [routeText] (route fixture format; empty = the built-in test route) with fixes fed
     * through [onLocation] exactly as on a real ride, to a real destination (so arrival, the dash bar and the
     * phone's navigation view behave as in the app). [durationS] > 0 = the router's time for the whole route.
     */
    /** Test traffic for [startTestRide] ("slow:a-b,jam:c-d" in metres along the route); empty = none. */
    var testTraffic = ""
    /** Ride tests: a saved Google computeRoutes answer to ride instead of the fixture (its polyline = the ride's path). */
    var testGoogleJson = ""
    fun startTestRide(routeText: String, durationS: Double): String {
        val route = if (testGoogleJson.isNotBlank()) {
            val r0 = JSON.parse<dynamic>(testGoogleJson).routes[0]
            val pts = Online.decodePolyline(r0.polyline.encodedPolyline as String, 1e5)
            Online.parseGoogle(r0, pts.last())
        } else if (routeText.isBlank()) baseRoute!! else ValhallaFixture.parse(routeText)
        // A saved Google route keeps Google's own time (the test's guess is for the offline fixture only).
        val dur = if (testGoogleJson.isNotBlank()) (route.durationS ?: durationS) else durationS
        route.liveFromAlong = if (dur > 0) 0.0 else -1.0
        route.liveRemainingS = dur
        // Ride tests / dash pictures: Google-style traffic on the test route, "slow:2000-2600,jam:2600-3000" (metres).
        if (testTraffic.isNotBlank()) {
            val cum = route.polyline.cumulative
            val out = IntArray(maxOf(0, cum.size - 1))
            for (part in testTraffic.split(',')) {
                val kind = part.substringBefore(':').trim(); val range = part.substringAfter(':').split('-')
                val a = range.getOrNull(0)?.trim()?.toDoubleOrNull() ?: continue; val b = range.getOrNull(1)?.trim()?.toDoubleOrNull() ?: continue
                val lv = if (kind == "jam") app.pillion.nav.route.TRAFFIC_JAM else app.pillion.nav.route.TRAFFIC_SLOW
                for (i in out.indices) if (cum[i + 1] > a && cum[i] < b) out[i] = lv
            }
            route.traffic = out
        }
        demo = null; parked = false; preview = null; offlineOnly = true
        target = route.destination; targetName = "Test destination"
        roads?.let { graph = GraphRouter(it) }
        nav = newSession(route); liveT0 = -1.0
        say("test ride: ${(route.length / 100).toInt() / 10.0} km")
        return "${route.length.toInt()} m, ${route.maneuvers.size} maneuvers"
    }

    fun startDemo(cruiseKmh: Double) {
        nav = newSession()
        demo = GpsSimulator(baseRoute!!.polyline, roads, GpsSimConfig(cruiseKmh = cruiseKmh))
        lastFrameMs = -1.0
    }

    /** Real GPS: fixes arrive through [onLocation]. Navigates the test route if you are near it. */
    /** Real GPS, map only: follows you on the map until a destination is set. */
    fun startLive() {
        parked = false
        target = null; preview = null
        installKeyFile()
        freeRide(); say("map only: set a destination to navigate")
        restoreTrip()
    }

    /**
     * The owner's Google key put into the app's maps folder from the PC (over USB / Wi-Fi, tools/iphone_logs.py
     * style, never through a chat or the repo): saved as the Settings key, then the file is deleted. Only when no
     * key is set yet (owner 2026-12-30: no key on the phone, so routes and arrival times had no Google traffic).
     */
    private fun installKeyFile() {
        try {
            if (!OfflineMap.supported()) return
            val f = "google-key.txt"
            val size = NavHost.fileSize(f)
            if (size <= 0 || size > 200) return
            val k = (NavHost.readChunk(f, 0.0, size, false) ?: "").trim()
            NavHost.deleteFile(f)
            if (!Regex("^AIza[0-9A-Za-z_-]{30,45}$").matches(k)) { NavHost.log("nav: key file ignored (not a Google key)"); return }
            if (Prefs.get("googleKey").isNullOrBlank()) { Prefs.set("googleKey", k); NavHost.log("nav: Google key installed from the PC") }
            else NavHost.log("nav: key file deleted (a key is already set)")
        } catch (e: Throwable) { NavHost.log("nav: key file: ${e.message}") }
    }

    // ---- trip restore: iOS ending the app mid-ride (or a script reload) no longer drops the route ----
    private var tripSavedAt = 0.0
    private val TRIP_FRESH_MS = 20 * 60_000.0
    /** Saved when a route starts and every minute while riding (a real ride only, not a demo). */
    private fun saveTrip() {
        val t = target ?: return
        if (simulateOnline || demo != null) return
        val o: dynamic = js("({})")
        o.lat = t.lat; o.lon = t.lon; o.name = targetName; o.at = Date.now()
        o.via = viaPoints.map { arrayOf(it.lat, it.lon) }.toTypedArray()
        o.viaNames = viaPoints.map { stopNames[it] ?: "" }.toTypedArray()
        Prefs.set("activeTrip", JSON.stringify(o)); tripSavedAt = Date.now()
    }
    private fun clearTrip() { if (tripSavedAt != 0.0 || !Prefs.get("activeTrip").isNullOrEmpty()) Prefs.set("activeTrip", ""); tripSavedAt = 0.0 }
    /** A trip saved less than 20 min ago (the app was ended mid-ride): the route starts again by itself. */
    private fun restoreTrip(): Boolean {
        val txt = Prefs.get("activeTrip")
        if (txt.isNullOrEmpty()) return false
        try {
            val o: dynamic = JSON.parse<dynamic>(txt)
            val age = Date.now() - (o.at as Number).toDouble()
            if (age > TRIP_FRESH_MS || age < 0) { clearTrip(); return false }
            val dest = LatLng((o.lat as Number).toDouble(), (o.lon as Number).toDouble())
            val name = (o.name as String?) ?: "Destination"
            val via = ArrayList<LatLng>()
            val v = o.via
            if (v != null) for (i in 0 until (v.length as Int)) via += LatLng((v[i][0] as Number).toDouble(), (v[i][1] as Number).toDouble())
            val vn = o.viaNames
            if (vn != null) for (i in via.indices) { val n = vn[i] as String?; if (!n.isNullOrEmpty()) stopNames[via[i]] = n }
            NavHost.log("nav: resuming the trip to $name (saved ${(age / 60000).toInt()} min ago, ${via.size} stops)")
            navigateDirect(via, dest, null, false, name)
            return true
        } catch (e: Throwable) { NavHost.log("nav: saved trip unreadable: ${e.message}"); clearTrip(); return false }
    }

    /** Simulated ride along the test route with NO guidance (map-only demo for parked tests). */
    fun startMapDemo(cruiseKmh: Double) {
        target = null; preview = null
        nav = NavigationSession(RouteProvider { _, _, _ -> null }, log = { NavHost.log(it) })
        demo = GpsSimulator(baseRoute!!.polyline, roads, GpsSimConfig(cruiseKmh = cruiseKmh))
        lastFrameMs = -1.0
        say("map only (demo)")
    }

    /**
     * A GPS fix from the phone. [compassDeg] (newer app builds, else undefined / -1) is the phone's compass: like
     * Google Maps, the heading is the GPS course once moving and the compass when stopped or crawling, so the
     * map (and the arrow in overview) turns with the bike at a standstill instead of keeping the last course.
     */
    fun onLocation(timeMs: Double, lat: Double, lon: Double, speedMps: Double, courseDeg: Double, accuracyM: Double, compassDeg: Double = -1.0) {
        // A demo ride owns the position: the real fix (the phone at home) must not move the map or restart the
        // offline map loader for another cell every second.
        if (demo != null) return
        lastPos = LatLng(lat, lon); lastPosAt = Date.now()
        passVia(LatLng(lat, lon))
        // A destination asked for before the first fix (e.g. a share that just opened the app) goes on now.
        afterFix?.let { a -> afterFix = null; afterFixTimeout = null; a() }
        if (courseDeg >= 0 && speedMps > 2) lastHeading = courseDeg
        if (liveT0 < 0) liveT0 = timeMs
        val compass = if (compassDeg == undefined || compassDeg.isNaN()) -1.0 else compassDeg
        // The phone's compass is off on a bike (mounted sideways, in a pocket, next to the engine and steel).
        // While riding steadily the GPS course is right, so learn compass -> course (circular average); a
        // standstill then uses the corrected compass if that offset has been steady, else keeps the last course.
        if (compass >= 0 && courseDeg >= 0 && speedMps > 4) {
            val d = app.pillion.nav.geo.Geo.toRad(app.pillion.nav.geo.Geo.angleDiff(compass, courseDeg))
            offSin += (kotlin.math.sin(d) - offSin) * 0.08; offCos += (kotlin.math.cos(d) - offCos) * 0.08; offN++
        }
        val steady = offN >= 15 && kotlin.math.sqrt(offSin * offSin + offCos * offCos) > 0.85
        val fixedCompass = if (compass >= 0 && steady)
            app.pillion.nav.geo.Geo.normalize(compass + app.pillion.nav.geo.Geo.toDeg(kotlin.math.atan2(offSin, offCos))) else -1.0
        val heading = when {
            courseDeg >= 0 && speedMps > 1.5 -> courseDeg
            fixedCompass >= 0 -> fixedCompass
            lastHeading != null -> lastHeading
            compass >= 0 -> compass
            else -> courseDeg.takeIf { it >= 0 }
        }
        nav?.onFix(GpsFix((timeMs - liveT0).toLong(), LatLng(lat, lon), speedMps.coerceAtLeast(0.0), heading, accuracyM))
    }

    /** Map explorer (phonejs/explore.html): set the zoom step directly (no toast). 0 = default, + = closer. */
    /** Map-accuracy tools (phonejs/compare.html): last frame's view "riderX,riderY,mpp,heading,tilt" and road count. */
    fun viewInfo(): String = (renderer?.viewInfo?.joinToString(",") ?: "") + "," + (roads?.ways?.size ?: 0)

    fun setZoom(step: Int) { renderer?.let { it.zoomStep = step; it.overview = false } }

    /** Route options (Settings, trip card): avoid tolls / expressways (Online.avoidTolls). Changing them while a
     *  route choice is shown fetches the choice again; a running route uses them from its next reroute. */
    fun setRouteOptions(avoidTolls: Boolean, avoidHighways: Boolean) {
        val changed = Online.avoidTolls != avoidTolls || Online.avoidHighways != avoidHighways
        Online.avoidTolls = avoidTolls; Online.avoidHighways = avoidHighways
        if (changed) rerouteChoice()
    }
    /** "tolls,highways" as true / false. */
    fun routeOptions(): String = "${Online.avoidTolls},${Online.avoidHighways}"

    private fun rerouteChoice() {
        val from = previewFrom ?: return; val to = previewTarget ?: return
        if (preview == null) return
        val gen = ++requestGen
        val name = targetName.substringBefore(",")
        say("route options changed: routing to $name again…")
        Online.routes(from, to, lastHeading, 2, arrival = previewArrival) { routes, msg ->
            if (gen != requestGen || preview == null) return@routes
            busy(null)
            if (routes.isEmpty()) { say(msg); renderer?.showToast("No route with these options"); return@routes }
            preview = routes; previewSel = 0; previewDeadline = Date.now() + 10_000
            say("${routes.size} route${if (routes.size > 1) "s" else ""} to $name")
        }
    }

    /** Simulate a wrong turn in demo mode. */
    fun deviate(): Boolean = demo?.deviate() ?: false

    /** Map detail (see DashRenderer.detail). [autoDetail]: lowered while frames reach the bike slowly (busy
     *  maps make big JPEGs, and Bluetooth moves only ~50 KB/s), raised again when there is room. */
    var mapDetail = 2
    var autoDetail = true
    /** Set by the app: how long after frame() the dash shows the frame (ms). The rider is drawn that far ahead. */
    var displayLatencyMs = 0.0
    /** JPEG-light map style, see [DashRenderer.lite]. Default on (the app's "Sharp" preset turns it off). */
    var styleLite = 2
    private var rateT0 = 0.0
    private var rateFrames = 0
    /** Frames per second reaching the host over the last few seconds (frame() is called once per frame sent). */
    var measuredFps = 0.0; private set
    /** Frames per second the host aims for (its pacing cap, 6 on the NMAX); 0 = no cap. Set by the app. */
    var targetFps = 6.0
    private var firstFrameAt = 0.0
    /** Set by the app: true while frames are streamed to the dash (only those frames steer the map detail). */
    var streaming = true
    fun setStreaming(on: Boolean) { streaming = on }
    private var lastSteerFrame = 0.0

    private fun steerDetail(nowMs: Double) {
        // Frames rendered while nothing is streamed to the dash (background keep-alive about once a second) say nothing
        // about the dash's frame rate: not counted. Same for a frame long after the previous one (> 500 ms).
        val gap = nowMs - lastSteerFrame
        lastSteerFrame = nowMs
        if (!streaming || gap > 500) { rateT0 = 0.0; rateFrames = 0; return }
        if (firstFrameAt == 0.0) firstFrameAt = nowMs
        if (rateT0 == 0.0 || nowMs < rateT0) { rateT0 = nowMs; rateFrames = 0; return }
        rateFrames++
        val dt = nowMs - rateT0
        if (dt < 4000) return
        measuredFps = rateFrames * 1000.0 / dt
        rateT0 = nowMs; rateFrames = 0
        if (dt > 15000) return                                    // paused / backgrounded: not a real rate
        if (!autoDetail) return
        // The host paces the stream (6-8 fps on the NMAX), so the rate is judged against that cap, not fixed
        // numbers (with a 6 fps cap the old "> 6.5 fps" never brought the detail back). The first 20 s are
        // not a rate worth steering by either: script and map loading made the roads vanish at start-up and
        // reappear later (bike 2026-12-27).
        if (nowMs - firstFrameAt < 20000) return
        val target = if (targetFps <= 0) 8.0 else targetFps
        val old = mapDetail
        if (measuredFps < target * 0.5 && mapDetail > 0) mapDetail--
        else if (measuredFps > target * 0.8 && mapDetail < 2) mapDetail++
        if (mapDetail != old) NavHost.log("nav: map detail $old -> $mapDetail (${(measuredFps * 10).toInt() / 10.0} fps)")
    }

    /** Render one frame into the host canvas. Returns a short status line for logs. */
    fun frame(nowMs: Double, width: Int, height: Int): String {
        OfflinePlaces.tick(nowMs); LandmarkPack.tick(nowMs); Online.tick(nowMs)
        // A request waiting for the offline packs ("initializing") resumes when they are complete.
        dest?.let { r -> if (r.waitingForPacks && r.state == "error" && nowMs - packsCheckedAt > 2000) {
            packsCheckedAt = nowMs
            if (OfflinePlaces.available()) { NavHost.log("nav: offline packs ready: resuming ${r.reqId}"); startRequest(r.reqId, r.text, r.lat, r.lon, r.source, r.simulate) }
        } }
        Work.frame(nowMs)   // [perf] destination search, a slice per frame (Work.kt)
        if (afterFix != null && Date.now() > afterFixDeadline) {
            afterFix = null; say("no GPS position (30 s)"); fail("No GPS position: go outside and share again")
            afterFixTimeout?.let { t -> afterFixTimeout = null; t() }
        }
        val c = canvas?.takeIf { it.width == width && it.height == height } ?: JsCanvas(width, height).also { canvas = it }
        val themeObj = if (isNight(nowMs)) DashTheme.NIGHT else DashTheme.DAY
        val pv = preview
        // Route choice: made on the phone (2026-12-27 rider request), so the dash keeps the live map at the rider's
        // position; [routeChoiceOnDash] = the old overview of all routes on the dash (bike +/- picks, double + starts).
        if (pv != null && !routeChoiceOnDash && nav == null) freeRide()
        if (pv != null && routeChoiceOnDash) {
            run {
                val labels = pv.map { minutesText(it) }
                val sel = pv[previewSel]
                val eta = Date(nowMs + (sel.durationS ?: 0.0) * 1000)
                val title = if (pv.size > 1) "${pv.size} routes to ${targetName.substringBefore(",")}" else "Route to ${targetName.substringBefore(",")}"
                val sub = if (pv.size > 1) "+/\u2212 switch, Go starts" else "Go starts"
                renderer!!.renderPreview(c, pv, previewSel, labels, lastPos ?: previewFrom, lastHeading ?: 0.0, themeObj, title, sub,
                    listOf(minutesText(sel) to themeObj.accent, " \u00b7 ${(sel.length / 100).toInt() / 10.0} km \u00b7 ${hhmm(eta)}" to themeObj.barSubText),
                    nowMs.toLong())
                c.flush()
                return "preview ${previewSel + 1}/${pv.size}"
            }
        }
        val n = nav ?: run {
            val dark = isNight(nowMs)
            c.fillRect(0f, 0f, width.toFloat(), height.toFloat(), if (dark) 0xFF101418.toInt() else 0xFFE8ECEF.toInt())
            c.text("PILLION NAV", width / 2f, height / 2f - 14, 26f, 0xFF2E7DF6.toInt(), true, TextAlign.CENTER)
            c.text(status.take(60), width / 2f, height / 2f + 22, 16f, if (dark) -1 else 0xFF202020.toInt(), false, TextAlign.CENTER)
            c.flush()
            return status
        }
        val sim = demo
        val t: Long
        if (sim != null) {
            val dt = if (lastFrameMs < 0) 0.0 else (nowMs - lastFrameMs).coerceIn(0.0, 1000.0)
            lastFrameMs = nowMs
            for (f in sim.step(dt.toLong())) { n.onFix(f); lastPos = f.position; passVia(f.position); f.headingDeg?.let { lastHeading = it } }
            t = sim.timeMs
            val cur = n.route
            if (cur != null && cur !== followed) { followed = cur; sim.follow(cur.polyline) }
        } else {
            if (liveT0 < 0) liveT0 = nowMs          // start the clock (map-only / live)
            t = (nowMs - liveT0).toLong()
            if (parked) lastPos?.let { n.onFix(GpsFix(t, it, 0.0, lastHeading, 5.0)) }
        }
        n.tick(t)
        val s0 = n.state(t, displayLatencyMs)
        // Free ride: put the arrow on the road it is on (GPS is often 5-15 m to the side). The offset is found
        // once a second (with the strip's road name) and eased in, so the arrow never jumps.
        val s = if (s0.route == null && s0.displayPosition != null && roads != null) {
            freeStreet(s0, nowMs)
            roadLock(s0)
            val k = 0.25
            shownSnapX += (snapDX - shownSnapX) * k; shownSnapY += (snapDY - shownSnapY) * k
            val p = s0.displayPosition
            val mPerLat = 111320.0; val mPerLon = 111320.0 * kotlin.math.cos(p.lat * kotlin.math.PI / 180)
            // Heading: the road's direction while the GPS course agrees with it (within ~20 deg, fading out by
            // 35 deg so a real turn still shows), eased. GPS course wobbles a few degrees on a straight road.
            var hd = s0.headingDeg
            if (!hd.isNaN() && !snapBearing.isNaN()) {
                val diff = app.pillion.nav.geo.Geo.angleDiff(hd, snapBearing)
                val wt = ((35.0 - kotlin.math.abs(diff)) / 15.0).coerceIn(0.0, 1.0)
                hd = app.pillion.nav.geo.Geo.normalize(hd + diff * wt)
            }
            if (!hd.isNaN()) {
                shownHead = if (shownHead.isNaN()) hd else app.pillion.nav.geo.Geo.normalize(shownHead + app.pillion.nav.geo.Geo.angleDiff(shownHead, hd) * 0.35)
            }
            s0.copy(displayPosition = LatLng(p.lat + shownSnapY / mPerLat, p.lon + shownSnapX / mPerLon),
                headingDeg = if (shownHead.isNaN()) s0.headingDeg else shownHead)
        } else { shownHead = Double.NaN; s0 }
        lastState = s
        if (s.route != null && target != null && preview == null && Date.now() - tripSavedAt > 60_000) saveTrip()
        checkArrived(s, nowMs)
        checkFaster(s)
        // On a route the corridor download brings the map; if it failed (busy map servers) or the rider is off it,
        // the area around the rider instead (owner 2026-12-30: only the route line on the dash, no other roads).
        lastPos?.let { if (!ensureOfflineMap(it) && (s.route == null || !corridorBusy)) ensureAreaMap(it) }
        // Index the next map area a slice per frame (same budget as reading it); the current one stays on screen.
        if (skipIndexFrame && renderer != null) skipIndexFrame = false
        else stepPendingMap(if (renderer == null) 250.0 else if (mapFar) 120.0 else (1000.0 / kotlin.math.max(measuredFps, 4.0) / 5).coerceIn(8.0, 30.0))
        stepRouteLevels(s.route)
        if (s.route != null) stepOfflineCorridor() else if (corridorGraph != null || corridorLoader != null) {
            corridorGraph = null; corridorNet = null; corridorLoader = null; roads?.let { graph = GraphRouter(it) }
        }
        val now = Date(nowMs)
        val eta = Date(nowMs + s.remainingS * 1000)
        // First frame of each dash session: the map data credit (ODbL attribution, docs/DATA_SOURCES.md) + script build.
        // Owner 2026-12-28: no credit line on the dash (the map credit is in the app's About / Settings); build in the log.
        if (!buildShown) { buildShown = true; NavHost.log("nav: dash session, script ${scriptBuild()}") }
        renderer!!.satellite = false
        renderer!!.fullScreen = layout == "full"
        renderer!!.tripInDashBar = nowMs - autoBarAt < 3000
        // Prefs "barMode": "turn" (default, owner 2026-12-28: the next turn in the dash's bar at any distance, no
        // turn card, a small trip line top right) or "trip" (turn card top right, trip line in the dash's bar).
        turnBarMode = Prefs.get("barMode") != "trip"
        renderer!!.hideTurnCard = turnBarMode
        // Live map (no trip): the road you are on as a label above the dash's bar, the bar itself empty (owner).
        renderer!!.freeRoad = if (s.route == null && preview == null) s.currentStreet.ifBlank { freeStreet(s, nowMs) } else ""
        renderer!!.destinationLabel = if (target != null) targetName.substringBefore(",") else ""
        steerDetail(nowMs)
        renderer!!.detail = mapDetail
        renderer!!.lite = styleLite
        rememberView(renderer!!)
        renderer!!.render(c, s, themeObj, RenderClock(hhmm(now), hhmm(eta)))
        c.flush()
        return "${s.status} next=${s.nextManeuver?.type?.label ?: "-"} ${s.distanceToNextM.toInt()}m rem=${s.remainingM.toInt()}m"
    }

    // ---------------------------------------------------------------- destination overview for the app

    /** How the current destination was found ("searched", "picked from the list", or ShareResolver's how). */
    private var lastHow = ""
    private var lastVerified = true
    private var phoneCanvas: JsCanvas? = null
    private var phoneRenderer: DashRenderer? = null
    private var phoneRendererNet: RoadNetwork? = null

    /**
     * The destination state as JSON, exactly per docs/DESTINATION_MODEL.md (reqId, state, error, query,
     * classification, kind, reasons, confidence, candidates, selected, arrival, route, personal), plus the legacy
     * fields label / how / verified / km / min / routes the current iPhone app decodes. "navigating" = this
     * request's route is running; a route choice on the dash = state "confirmed" with route != null.
     */
    private var overlayRoutes: List<Route>? = null
    private var overlaySel = -1
    private var overlayTraffic: IntArray? = null
    private var overlayJson = "{\"v\":0}"
    private var overlayVersion = 0

    /**
     * Route lines for the app's native home map (MapLibre): {"v": version, "sel": i, "routes": [[[lat, lon], …], …]}.
     * The selected route choice or the route being ridden; "v" only changes when the lines do, so the host can
     * poll this once a second cheaply (the JSON is rebuilt only then).
     * "traffic": Google's slow / jammed stretches of the selected route, [[from, to, level], …] as point indices
     * into its "routes" line (level 1 slow, 2 jammed); also rebuilt when a faster-route check brings new traffic.
     */
    fun mapOverlay(): String {
        val pv = preview
        val routes = pv ?: listOfNotNull(lastState?.route)
        val sel = if (pv != null) previewSel else 0
        val same = routes.size == (overlayRoutes?.size ?: -1) && routes.indices.all { routes[it] === overlayRoutes!![it] }
        val traffic = routes.getOrNull(sel)?.traffic
        if (same && sel == overlaySel && traffic === overlayTraffic) return overlayJson
        overlayRoutes = routes; overlaySel = sel; overlayTraffic = traffic; overlayVersion++
        val sb = StringBuilder("{\"v\":").append(overlayVersion).append(",\"sel\":").append(sel)
            .append(",\"choice\":").append(pv != null)
            .append(",\"opts\":").append(routes.any { it.optionsMatter })
        // Minutes and km of each route (the phone shows them as choices to tap).
        sb.append(",\"info\":[")
        for ((i, r) in routes.withIndex()) {
            if (i > 0) sb.append(',')
            val min = ((r.durationS ?: (r.length / 8.3)) / 60).toInt().coerceAtLeast(1)
            sb.append("{\"min\":").append(min).append(",\"km\":").append((r.length / 100).toInt() / 10.0).append('}')
        }
        sb.append("],\"routes\":[")
        for ((i, r) in routes.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[')
            val pts = r.polyline.points
            val step = maxOf(1, pts.size / 1500)
            var first = true
            for (k in pts.indices step step) {
                if (!first) sb.append(','); first = false
                val p = pts[k]
                sb.append('[').append((p.lat * 1e6).toLong() / 1e6).append(',').append((p.lon * 1e6).toLong() / 1e6).append(']')
            }
            if ((pts.size - 1) % step != 0 && pts.isNotEmpty()) { val p = pts.last(); sb.append(",[").append(p.lat).append(',').append(p.lon).append(']') }
            sb.append(']')
        }
        sb.append("],\"traffic\":[")
        val selRoute = routes.getOrNull(sel)
        if (traffic != null && selRoute != null) {
            // Point k of the route is point k / step of the line sent (the last point is always sent).
            val n = selRoute.polyline.points.size
            val step = maxOf(1, n / 1500)
            val lastSent = (n - 1) / step + (if ((n - 1) % step != 0) 1 else 0)
            var first = true
            var k = 0
            while (k < traffic.size) {
                val lv = traffic[k]
                if (lv == app.pillion.nav.route.TRAFFIC_NORMAL) { k++; continue }
                var e = k
                while (e < traffic.size && traffic[e] == lv) e++
                val from = k / step
                val to = minOf(lastSent, (e + step - 1) / step)
                if (to > from) {
                    if (!first) sb.append(','); first = false
                    sb.append('[').append(from).append(',').append(to).append(',').append(lv).append(']')
                }
                k = e
            }
        }
        overlayJson = sb.append("]}").toString()
        return overlayJson
    }

    fun destinationInfo(): String {
        val pv = preview
        val st = lastState
        val r = dest
        val running = pv == null && st?.route != null && target != null
        val route: Pair<Double, Int>? = when {
            pv != null -> pv[previewSel].let { (it.length / 100).toInt() / 10.0 to ((it.durationS ?: 0.0) / 60).toInt() }
            running -> (st!!.remainingM / 100).toInt() / 10.0 to (st.remainingS / 60).toInt()
            else -> null
        }
        val state = when {
            r == null -> if (running) "navigating" else "idle"
            // "navigating" only when the running route is THIS request's (a previous route may still run meanwhile).
            r.state == "confirmed" && running && r.routeTarget?.let { t -> target?.let { app.pillion.nav.geo.Geo.distance(it, t) < 1.0 } } == true -> "navigating"
            else -> r.state
        }
        return DestinationJson.toJson(r, state, if (r == null || pv != null || state == "navigating") route else null,
            pv?.size ?: (if (running) 1 else 0), myPlaces)
    }

    /**
     * Draws the destination overview for the PHONE screen into the host canvas ([width] x [height] logical
     * pixels; the app rasterises it at the screen scale): the route choice (all options, the chosen one
     * highlighted) or the whole active route, north-up, with the destination pin and the rider. A separate
     * renderer instance draws it, so the dash's own camera, zoom and overview state are untouched.
     * Returns "" when there is nothing to show.
     */
    fun overviewFrame(nowMs: Double, width: Int, height: Int): String {
        val pv = preview
        val st = lastState
        if (pv == null && st?.route == null) return ""
        val net = roads
        val r = phoneRenderer?.takeIf { phoneRendererNet === net } ?: DashRenderer(net).also { phoneRenderer = it; phoneRendererNet = net }
        val c = phoneCanvas?.takeIf { it.width == width && it.height == height } ?: JsCanvas(width, height).also { phoneCanvas = it }
        val themeObj = if (isNight(nowMs)) DashTheme.NIGHT else DashTheme.DAY
        r.fullScreen = true; r.detail = 2; r.lite = 0; r.clear = false; r.tilt = false; r.satellite = false; r.overview = true
        r.destinationLabel = targetName.substringBefore(",")
        if (pv != null) {
            val labels = pv.map { minutesText(it) }
            val sel = pv[previewSel]
            val eta = Date(nowMs + (sel.durationS ?: 0.0) * 1000)
            val title = if (pv.size > 1) "${pv.size} routes to ${targetName.substringBefore(",")}" else "Route to ${targetName.substringBefore(",")}"
            r.renderPreview(c, pv, previewSel, labels, lastPos ?: previewFrom, lastHeading ?: 0.0, themeObj, title, "Check the pin, then Start route",
                listOf(minutesText(sel) to themeObj.accent, " · ${(sel.length / 100).toInt() / 10.0} km · ${hhmm(eta)}" to themeObj.barSubText),
                nowMs.toLong())
            c.flush()
            return "choosing"
        }
        val s = st!!
        r.render(c, s, themeObj, RenderClock(hhmm(Date(nowMs)), hhmm(Date(nowMs + s.remainingS * 1000))))
        c.flush()
        return "navigating"
    }

    // [ui agent] Phone confirmation map: delegating hook only, all drawing is in ConfirmMap.kt.
    private val confirmMap = ConfirmMap()
    /** Dark colours for the confirmation map (the phone's appearance, set by the app). */
    var confirmDark: Boolean get() = confirmMap.dark; set(v) { confirmMap.dark = v }
    /** Hidden overscan margin of the confirmation picture (logical px each side), set by newer hosts. */
    var confirmInsetX: Double get() = confirmMap.insetX.toDouble(); set(v) { confirmMap.insetX = v.toFloat() }
    var confirmInsetY: Double get() = confirmMap.insetY.toDouble(); set(v) { confirmMap.insetY = v.toFloat() }
    /** Interactive confirmation map at phone size (see ConfirmMap.frame); returns a JSON status. */
    fun confirmFrame(nowMs: Double, width: Int, height: Int, centerLat: Double, centerLon: Double, zoom: Double): String =
        confirmMap.frame(nowMs, width, height, centerLat, centerLon, zoom, destinationInfo(),
            (preview?.getOrNull(previewSel) ?: lastState?.route)?.polyline?.points, lastPos, roads, target, targetName)

    /**
     * Live guidance for the phone's navigation view (MapLibre follow camera, turn banner, trip bar):
     * {"nav":bool, "lat","lon","heading","speedKmh", "turn":{type,label,street,distM,hint}, "remainM","remainS","arrived"}.
     * "nav" false = no route being ridden (map only / route choice).
     */
    fun navInfo(): String {
        val s = lastState
        val o = js("({})")
        val riding = s?.route != null && preview == null && target != null
        o.nav = riding
        val p = s?.displayPosition ?: s?.position ?: lastPos
        if (p != null) { o.lat = p.lat; o.lon = p.lon }
        o.heading = s?.headingDeg ?: lastHeading ?: -1.0
        o.speedKmh = s?.let { (it.speedMps * 3.6).toInt() } ?: 0
        if (riding && s != null) {
            s.nextManeuver?.let { m ->
                val t = js("({})")
                t.type = m.type.name; t.label = m.type.label; t.street = m.street
                t.distM = s.distanceToNextM.toInt(); t.hint = m.levelHint ?: ""
                s.route?.polyline?.pointAt(m.along)?.let { p -> t.lat = p.lat; t.lon = p.lon }   // for the street bubble
                o.turn = t
                // the turn after it: "toward <street>" and a "Then" box when it comes soon after
                s.followingManeuver?.let { f ->
                    val n = js("({})")
                    n.type = f.type.name; n.label = f.type.label; n.street = f.street; n.gapM = (f.along - m.along).toInt()
                    o.then = n
                }
            }
            o.remainM = s.remainingM.toInt(); o.remainS = s.remainingS.toInt()
            o.along = s.along.toInt()                  // metres ridden along the route (the phone greys that part)
            o.routeLen = s.route?.length?.toInt() ?: 0
            o.arrived = s.status == NavStatus.ARRIVED
        }
        return JSON.stringify(o)
    }

    /** Navigation state as JSON for bug reports. */
    fun debugState(): String {
        val s = lastState
        val r = renderer
        val o = js("({})")
        o.status = status
        o.navStatus = s?.status?.name
        o.mode = when { preview != null -> "route choice"; demo != null -> "demo ride"; parked -> "parked"; target != null -> "navigating"; else -> "map only" }
        o.target = targetName
        o.targetLatLon = target?.let { "${it.lat},${it.lon}" }
        o.route = s?.route?.let { "${it.source} ${(it.length / 100).toInt() / 10.0} km, ${it.maneuvers.size} maneuvers" }
        o.alongM = s?.along?.toInt()
        o.remainingM = s?.remainingM?.toInt()
        o.nextManeuver = s?.nextManeuver?.let { "${it.type.label} ${it.street} in ${s.distanceToNextM.toInt()} m" }
        o.street = s?.currentStreet
        o.position = s?.position?.let { "${it.lat},${it.lon}" }
        o.gpsAgeMs = s?.gpsAgeMs?.toDouble()
        o.speedKmh = s?.let { (it.speedMps * 3.6).toInt() }
        o.headingDeg = s?.headingDeg?.toInt()
        o.reroutes = s?.rerouteCount
        o.lastEvent = s?.lastEvent
        o.lastPos = lastPos?.let { "${it.lat},${it.lon}" }
        o.view = r?.let { "${if (it.satellite) "satellite" else "map"} ${if (it.tilt) "3D" else "2D"} zoom=${it.zoomStep} overview=${it.overview}" }
        o.layout = layout; o.theme = theme
        o.mapRoads = roads?.ways?.size
        o.routeChoices = preview?.size
        return JSON.stringify(o, null, 2)
    }

    /** ETA as minutes after local midnight (for native svc 1), or -1. */
    fun etaMinutes(nowMs: Double): Int {
        val s = lastState ?: return -1
        if (s.route == null || s.status == NavStatus.ARRIVED) return -1
        val eta = Date(nowMs + s.remainingS * 1000)
        return eta.getHours() * 60 + eta.getMinutes()
    }

    /** Native guidance frames (svc 2/3/4/1) as hex strings, so the host can write them as-is. */
    /**
     * What the dash's own text strip under the map shows (sent only when the app's "Road name on the dash
     * strip" switch is on). null = the current road name; otherwise this text. Default: blank. With nothing
     * sent the dash shows its placeholder "▲ Road".
     */
    var stripText: String? = " "
    private var stripPrimedAt = -1e12
    private var stripCallAt = -1e12
    /** When the host last asked for the Auto bar text (the map then leaves the trip pill out). */
    private var autoBarAt = -1e12

    /** The text the dash's own strip shows right now (what nativeFramesHex sends as svc 3), for previews. */
    fun dashStripText(nowMs: Double): String {
        val s = lastState ?: return ""
        return stripText ?: stripSafe(autoStripText(s, nowMs))
    }

    fun nativeFramesHex(nowMs: Double): Array<String> {
        val s = lastState ?: return emptyArray()
        val txt = stripText
        if (txt == null) autoBarAt = nowMs
        // Road text only (svc 3). No "navigation active" (svc 2): on the bike it made the dash's bottom-left
        // flag box show a garbage number ("32558", cut off) instead of "--:--".
        val text = stripSafe(txt ?: cornerPad(autoStripText(s, nowMs)))
        fun road(t: String) = NavInfoPayloads.frame(NavInfoPayloads.SVC_ROAD, app.pillion.protocol.PDT_POINTER, NavInfoPayloads.roadName(t))
        // Dash UI source (Navigation.ewu, NaviCurrentRoad.SetItemBounds): a text wider than the bar (436 px)
        // switches the bar to left alignment, and nothing switches it back. Then every shorter text sits at the
        // far left with the triangle in the corner (what the rider saw while navigating). So a too-wide text
        // goes first, the real one right after it: at the start, after a pause, and every 10 s.
        val prime = stripLeft && text.isNotBlank() && (nowMs - stripPrimedAt > 10000 || nowMs - stripCallAt > 3000)
        stripCallAt = nowMs
        if (prime) stripPrimedAt = nowMs
        val frames = if (prime) listOf(road("W".repeat(30)), road(text)) else listOf(road(text))
        return frames.map { b -> b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } }.toTypedArray()
    }

    /**
     * "Auto" text for the dash's bottom bar (about 30 characters fit; plain words, the dash font may lack
     * arrow symbols): warnings first; on a trip the next turn when it is close, else time / distance /
     * arrival; on a free ride the current road.
     */
    /**
     * EXPERIMENT "corner trick": the dash draws its ▲ just left of the bar text when the text fits, but at the
     * bar's far-left corner when the text is wider than the bar (436 px). So the text gets equal padding of
     * ideographic spaces (U+3000, 24 px each in the dash font, 3 bytes) on both sides to make it "too wide";
     * the dash centres and clips it, so the words stay in the middle. Unverified on the bike.
     */
    var cornerTrick = false
    /** Send a too-wide text first so the dash keeps its bar left-aligned (▲ in the corner). Off (owner
     *  2026-12-28: text in the middle like the dash's own); every bar text stays within the bar's width. */
    var stripLeft = false

    /** Bar text the bike's dash shows: plain, at most 30 bytes (the test strip "PILLION TEST hh:mm:ss" worked). */
    private fun stripSafe(t: String): String {
        fun fits(x: String) = x.encodeToByteArray().size <= 30
        if (cornerTrick || fits(t)) return t
        // Never cut with dots (owner 2026-12-28): drop the last " · " part(s), then whole words.
        var parts = t.split(" \u00b7 ")
        while (parts.size > 1 && !fits(parts.joinToString(" \u00b7 "))) parts = parts.dropLast(1)
        var s = parts.joinToString(" \u00b7 ")
        while (!fits(s) && s.contains(' ')) s = s.substringBeforeLast(' ').trimEnd()
        return if (fits(s)) s else s.take(30)
    }

    private fun cornerPad(text: String): String {
        if (!cornerTrick || text.isBlank()) return text
        // Approximate width in the dash font (Noto Sans CJK JP Medium 24): digits/letters ~13 px, spaces 6, dots 7.
        val w = text.sumOf { ch -> when { ch == ' ' -> 6; ch == '\u00b7' -> 7; ch.code > 0x2000 -> 24; else -> 13 }.toInt() }
        var n = ((500 - w + 47) / 48).coerceAtLeast(1)          // spaces per side (aim for ~500 px total)
        val bytes = text.encodeToByteArray().size
        while (n > 0 && bytes + 6 * n > 64) n--                  // svc 3 holds 64 bytes
        if (n == 0) return text
        val pad = "\u3000".repeat(n)
        return pad + text + pad
    }

    /** false (default): on a trip the bar shows time / distance / arrival (the turn card already shows the next
     *  turn; owner 2026-12-28: the turn in the bar only repeated the card); true: also the next turn. */
    var showTurnsInBar = false
    private var turnBarMode = false

    private var freeStreetAt = 0.0
    private var freeStreetName = ""
    /** Free ride: metres to add to the raw GPS position to put the arrow on the road (x east, y north). */
    private var snapDX = 0.0
    private var snapDY = 0.0
    private var shownSnapX = 0.0
    private var shownSnapY = 0.0
    /** The state the last frame drew (host calls read this; nav.state() would move the smoothed rider). */
    private var lastState: NavState? = null
    /** Free ride: the road the rider is on (index into roads.ways, -1 none), found once a second. */
    private var snapWay = -1
    /** Direction of that road at the rider, the way the rider is going (NaN = no road). */
    private var snapBearing = Double.NaN
    private var shownHead = Double.NaN

    /** Every frame: nearest point on [snapWay] (cheap, one way) -> snap offset and road direction. */
    private fun roadLock(s: NavState) {
        val net = roads; val pos = s.displayPosition
        val w = if (net != null && snapWay in net.ways.indices) net.ways[snapWay] else null
        if (net == null || pos == null || w == null) { snapDX = 0.0; snapDY = 0.0; snapBearing = Double.NaN; return }
        val p = net.projection.toXY(pos)
        val nd = w.nodes
        var best = 20.0; var bx = 0.0; var by = 0.0; var bb = Double.NaN
        for (k in 0 until nd.size - 1) {
            val a = net.xy[nd[k]]; val b = net.xy[nd[k + 1]]
            if (p.x < minOf(a.x, b.x) - best || p.x > maxOf(a.x, b.x) + best || p.y < minOf(a.y, b.y) - best || p.y > maxOf(a.y, b.y) + best) continue
            val dx = b.x - a.x; val dy = b.y - a.y; val l2 = dx * dx + dy * dy
            if (l2 < 1e-6) continue
            val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0.0, 1.0)
            val ex = a.x + dx * t - p.x; val ey = a.y + dy * t - p.y
            val d = kotlin.math.sqrt(ex * ex + ey * ey)
            if (d < best) { best = d; bx = ex; by = ey; bb = app.pillion.nav.geo.Geo.normalize(app.pillion.nav.geo.Geo.toDeg(kotlin.math.atan2(dx, dy))) }
        }
        if (bb.isNaN()) { snapDX = 0.0; snapDY = 0.0; snapBearing = Double.NaN; return }
        val hd = s.headingDeg
        // The way's direction as drawn may be against the rider: flip to the rider's way.
        if (!hd.isNaN() && kotlin.math.abs(app.pillion.nav.geo.Geo.angleDiff(hd, bb)) > 90) bb = app.pillion.nav.geo.Geo.normalize(bb + 180)
        snapDX = bx; snapDY = by; snapBearing = bb
    }
    /** Name of the road under [s]'s position: the nearest named road within 25 m running the rider's way. */
    private fun freeStreet(s: NavState, nowMs: Double): String {
        if (nowMs - freeStreetAt < 1000) return freeStreetName
        freeStreetAt = nowMs
        val net = roads ?: return freeStreetName
        val pos = s.displayPosition ?: s.position ?: return freeStreetName
        val p = net.projection.toXY(pos)
        val hd = s.headingDeg
        var best = 25.0; var name = ""; var bestEX = 0.0; var bestEY = 0.0; var bestWay = -1
        for ((wi, w) in net.ways.withIndex()) {
            if (w.name.isBlank() || w.roadClass == app.pillion.nav.map.RoadClass.PATH) continue
            val nd = w.nodes
            for (k in 0 until nd.size - 1) {
                val a = net.xy[nd[k]]; val b = net.xy[nd[k + 1]]
                // Cheap box test first (tens of thousands of segments).
                if (p.x < minOf(a.x, b.x) - best || p.x > maxOf(a.x, b.x) + best || p.y < minOf(a.y, b.y) - best || p.y > maxOf(a.y, b.y) + best) continue
                val dx = b.x - a.x; val dy = b.y - a.y; val l2 = dx * dx + dy * dy
                if (l2 < 1e-6) continue
                val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0.0, 1.0)
                val ex = a.x + dx * t - p.x; val ey = a.y + dy * t - p.y
                var d = kotlin.math.sqrt(ex * ex + ey * ey)
                if (!hd.isNaN()) {
                    // A crossing street at the junction is not "the road you are on": penalise other directions.
                    val sb = app.pillion.nav.geo.Geo.normalize(app.pillion.nav.geo.Geo.toDeg(kotlin.math.atan2(dx, dy)))
                    var dd = kotlin.math.abs(app.pillion.nav.geo.Geo.angleDiff(hd, sb)); if (dd > 90) dd = 180 - dd
                    if (dd > 40) d += 15.0
                }
                if (d < best) { best = d; name = w.name; bestEX = ex; bestEY = ey; bestWay = wi }
            }
        }
        freeStreetName = name
        snapWay = if (name.isNotEmpty() && best < 20.0) bestWay else -1
        if (name.isNotEmpty() && best < 20.0) { snapDX = bestEX; snapDY = bestEY } else { snapDX = 0.0; snapDY = 0.0 }
        return name
    }

    fun autoStripText(s: NavState, nowMs: Double): String {
        when (s.status) {
            NavStatus.GPS_LOST -> return "No GPS signal"
            NavStatus.OFF_ROUTE, NavStatus.REROUTING -> return "Recalculating\u2026"
            NavStatus.ARRIVED -> return "Arrived"
            else -> {}
        }
        if (s.route == null) {
            // Live map: the bar stays empty (only the dash's own triangle); the road name is a label on the map
            // (owner 2026-12-28). The road lookup still runs (it also snaps the arrow to the road).
            s.currentStreet.ifBlank { freeStreet(s, nowMs) }
            return " "
        }
        // A plain "continue" (the road only changes its name) is no instruction: the bar names the next real turn
        // instead (owner 2026-12-28: "Continue in 860 m" counting down on a straight road was too much). Level
        // hints ("Take the flyover") are kept: they are a choice.
        // Likewise a "keep left / right" that only stays on the road you are on (EDSA's forks at every flyover) is
        // said when it is close (under 300 m, to pick the side), not counted down from kilometres away: until then
        // the bar names the next real turn (owner 2026-12-28: "Keep left in 1 km", then again "in 1.5 km").
        val keepTypes = setOf(app.pillion.nav.route.ManeuverType.KEEP_LEFT, app.pillion.nav.route.ManeuverType.KEEP_RIGHT,
            app.pillion.nav.route.ManeuverType.SLIGHT_LEFT, app.pillion.nav.route.ManeuverType.SLIGHT_RIGHT)
        // Flyover / underpass forks on the same road are said from 500 m (enough to change lanes), with what they are.
        fun real(x: app.pillion.nav.route.Maneuver): Boolean {
            if (x.type == app.pillion.nav.route.ManeuverType.CONTINUE && x.levelHint == null) return false
            val sameRoad = (x.type in keepTypes || x.type == app.pillion.nav.route.ManeuverType.CONTINUE) &&
                (x.street == x.levelHint || (x.street.isNotBlank() && x.street.equals(s.currentStreet, ignoreCase = true)))
            return !sameRoad || x.along - s.along < (if (x.levelHint != null) 500.0 else 300.0)
        }
        val m0 = s.nextManeuver
        val m = if (m0 == null || real(m0)) m0 else s.route?.maneuvers?.firstOrNull { it.along > s.along + 1.0 && real(it) } ?: m0
        val skipped = m !== m0
        val d = if (m == null) s.distanceToNextM else if (skipped) kotlin.math.max(0.0, m.along - s.along) else s.distanceToNextM
        // Distances in calm steps (no metre-by-metre countdown): 10 m under 100 m, 50 m under 500 m, 100 m under
        // 1 km, then 0.5 km.
        fun barDist(x: Double): String = when {
            x < 100 -> "${(kotlin.math.round(x / 10) * 10).toInt()} m"
            x < 500 -> "${(kotlin.math.round(x / 50) * 50).toInt()} m"
            x < 950 -> "${(kotlin.math.round(x / 100) * 100).toInt()} m"
            else -> { val k = kotlin.math.round(x / 500) * 0.5; if (k % 1.0 == 0.0) "${k.toInt()} km" else "$k km" }
        }
        val dist = barDist(d)
        if (m != null && (turnBarMode || (showTurnsInBar && d < 800))) {
            val arrow = if (turnBarMode) null else stripArrow(m.type)
            // A flyover / underpass fork says what it is: "Flyover: keep left", "Take the underpass".
            val lvl = m.levelHint?.let { h -> when (h) { app.pillion.nav.guidance.RouteLevels.FLYOVER -> "Flyover"; app.pillion.nav.guidance.RouteLevels.UNDERPASS -> "Underpass"; else -> "Ground level" } }
            val what = if (m.type.isArrival) "Arrive"
                else if (m.levelHint != null && m.type == app.pillion.nav.route.ManeuverType.CONTINUE) m.levelHint!!
                else if (lvl != null && m.type in keepTypes) "$lvl: ${m.type.label.lowercase()}"
                else m.type.label
            val head = (if (arrow != null) "$arrow " else "") + (if (d < 15) "$what now" else "$what in $dist")
            fun fits(t: String) = t.encodeToByteArray().size <= 30
            val f = if (skipped) null else s.followingManeuver
            if (f != null && f.type != app.pillion.nav.route.ManeuverType.CONTINUE && (f.along - m.along) < 300 && !m.type.isArrival) {
                // Two turns close together: both, short ("Turn left in 110 m · then right").
                val first = if (arrow != null) "$arrow ${if (d < 15) "now" else dist}" else head
                val then = (if (turnBarMode) null else stripArrow(f.type))?.let { "$it ${barDist(f.along - m.along)}" } ?: f.type.label.lowercase()
                val both = "$first · then $then"
                if (fits(both)) return both
            }
            // The last instruction names the place you are going to ("Arrive in 200 m · Jollibee"), not the street.
            val onto = if (m.type.isArrival && target != null && targetName.isNotBlank()) targetName.substringBefore(",").trim()
                else if (m.street == m.levelHint) ""
                // Turn mode: no street names in the bar at all (owner 2026-12-29, ride test: "Feria" still showed
                // whenever the road label and the turn's street were spelled differently or the label was empty).
                else if (turnBarMode) ""
                // The road you are already on is the label above the bar: not repeated ("Keep left in 300 m", not
                // "... · EDSA" on EDSA; owner 2026-12-28). A different road (the one you turn onto) is kept.
                else if (m.street.equals(s.currentStreet, ignoreCase = true)) "" else m.street
            val full = if (onto.isEmpty()) head else "$head · $onto"
            // The dash holds about 30 bytes; never cut with dots (owner): drop the street instead.
            // Shorter forms before anything is cut: without the street, then without "Flyover:" in front.
            val plain = (if (arrow != null) "$arrow " else "") + (if (d < 15) "${m.type.label} now" else "${m.type.label} in $dist")
            return listOfNotNull(full, if (arrow != null && onto.isNotEmpty()) "$arrow $dist · $onto" else null, head, plain).firstOrNull { fits(it) } ?: plain
        }
        val mins = (s.remainingS / 60).toInt().coerceAtLeast(if (s.remainingM > 0) 1 else 0)
        val time = if (mins < 60) "$mins min" else "${mins / 60} h ${mins % 60} min"
        val (rv, ru) = NavInfoPayloads.formatDistance(s.remainingM)
        val rem = if (ru == "m") "${rv.toInt()} m" else "$rv km"
        return "$time \u00b7 $rem \u00b7 ${hhmm(Date(nowMs + s.remainingS * 1000))}"
    }

    /**
     * Arrow for the dash's bottom bar. Its font (Noto Sans CJK JP Medium 24, from the dash UI source) only has
     * the arrows \u2190 and \u2192 (no up / U-turn / roundabout arrows), so other turns are written out.
     */
    private fun stripArrow(t: app.pillion.nav.route.ManeuverType): String? = when (t) {
        app.pillion.nav.route.ManeuverType.LEFT, app.pillion.nav.route.ManeuverType.SHARP_LEFT,
        app.pillion.nav.route.ManeuverType.SLIGHT_LEFT, app.pillion.nav.route.ManeuverType.KEEP_LEFT,
        app.pillion.nav.route.ManeuverType.EXIT_LEFT -> "\u2190"
        app.pillion.nav.route.ManeuverType.RIGHT, app.pillion.nav.route.ManeuverType.SHARP_RIGHT,
        app.pillion.nav.route.ManeuverType.SLIGHT_RIGHT, app.pillion.nav.route.ManeuverType.KEEP_RIGHT,
        app.pillion.nav.route.ManeuverType.EXIT_RIGHT -> "\u2192"
        else -> null
    }

    private fun minutesText(r: Route): String {
        val m = ((r.durationS ?: (r.length / 8.3)) / 60).toInt().coerceAtLeast(1)
        return if (m < 60) "$m min" else "${m / 60} h ${m % 60}"
    }

    private fun hhmm(d: Date) = "${d.getHours().toString().padStart(2, '0')}:${d.getMinutes().toString().padStart(2, '0')}"
}

/** Script entry: expose a ready instance for the host (`navcore.app.pillion.nav.js.PhoneNav`). */
fun main() {
    NavHost.log("navcore.js ready, build ${scriptBuild()}")
}

/** Build stamp appended to navcore.js by the syncPhoneJs task ("" for dev builds). */
fun scriptBuild(): String = (js("typeof NAVCORE_BUILD === 'string' ? NAVCORE_BUILD : ''") as String)
