@file:OptIn(ExperimentalJsExport::class)

package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.guidance.GpsFix
import app.pillion.nav.guidance.NavStatus
import app.pillion.nav.guidance.NavigationSession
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
    fun submit(cmds: dynamic, strs: dynamic)
    fun textWidth(s: String, size: Double, bold: Boolean): Double
    fun log(s: String)
    /** Async HTTP GET; cb(body or null, httpStatus) runs later on the script queue. */
    fun fetch(url: String, cb: (String?, Int) -> Unit)
}

/** Records [DashCanvas] calls into a flat number array + string table for [NavHost.submit]. */
class JsCanvas(override val width: Int, override val height: Int) : DashCanvas {
    private var cmds: dynamic = js("[]")
    private var strs: dynamic = js("[]")
    private val widthCache = HashMap<String, Float>()

    private fun push(vararg v: Number) { for (x in v) cmds.push(x) }

    override fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int) = push(1, x, y, w, h, color)
    override fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) = push(2, x, y, w, h, radius, color)
    override fun polyline(xs: FloatArray, ys: FloatArray, n: Int, width: Float, color: Int) {
        if (n < 2) return
        push(3, n, width, color); for (i in 0 until n) push(xs[i], ys[i])
    }
    override fun fillPolygon(xs: FloatArray, ys: FloatArray, n: Int, color: Int) {
        push(4, n, color); for (i in 0 until n) push(xs[i], ys[i])
    }
    override fun fillCircle(cx: Float, cy: Float, r: Float, color: Int) = push(5, cx, cy, r, color)
    override fun strokeCircle(cx: Float, cy: Float, r: Float, width: Float, color: Int) = push(6, cx, cy, r, width, color)
    override fun text(s: String, x: Float, y: Float, sizePx: Float, color: Int, bold: Boolean, align: TextAlign) {
        strs.push(s)
        push(7, (strs.length as Int) - 1, x, y, sizePx, color, if (bold) 1 else 0, align.ordinal)
    }
    override fun textWidth(s: String, sizePx: Float, bold: Boolean): Float =
        widthCache.getOrPut("$bold|$sizePx|$s") { NavHost.textWidth(s, sizePx.toDouble(), bold).toFloat() }
    override fun clip(x: Float, y: Float, w: Float, h: Float) = push(8, x, y, w, h)
    override fun resetClip() = push(9)

    fun flush() {
        NavHost.submit(cmds, strs)
        cmds = js("[]"); strs = js("[]")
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
    private var target: LatLng? = null
    private var targetName = ""
    private var simulateOnline = false
    private var onlineBusy = false
    private var lastOnlineRerouteMs = -1e12
    var theme: String = "day"
    /** "panel" (left guidance panel) or "full" (full-screen map with floating cards). */
    var layout: String = "panel"
    /** Human-readable progress of the online destination flow (shown in the app panel). */
    var status: String = "idle"
        private set

    /** Load map + route fixtures (text formats from tools/fixtures). Returns a summary line. */
    fun load(roadsText: String, routeText: String): String {
        val r = RoadNetwork.parse(roadsText)
        val route = ValhallaFixture.parse(routeText)
        roads = r; baseRoute = route; renderer = DashRenderer(r); graph = GraphRouter(r)
        return "navcore loaded: ${r.ways.size} roads, route ${(route.length / 100).toInt() / 10.0} km"
    }

    private fun newSession(route: Route = baseRoute!!): NavigationSession {
        // Reroute: instant offline answer from the corridor map, refined by an online request.
        val provider = RouteProvider { from, to, h ->
            if (target != null) requestOnlineReroute(from, h)
            graph?.route(from, to, h)
        }
        return NavigationSession(provider, log = { NavHost.log(it) }).also { it.start(route); followed = route }
    }

    private fun say(s: String) { status = s; NavHost.log("nav: $s") }

    /**
     * Navigate to [query] (place name/address, or "lat,lon") from ([lat],[lon]) or the last GPS fix.
     * [simulate] = ride the route on simulated GPS (parked test). Progress goes to [status].
     */
    fun navigateTo(query: String, lat: Double, lon: Double, simulate: Boolean) {
        val from = if (!lat.isNaN() && !lon.isNaN()) LatLng(lat, lon) else lastPos
        if (from == null) { say("no GPS position yet"); return }
        simulateOnline = simulate
        say("searching \"$query\"…")
        Online.search(query, from) { pos, name ->
            if (pos == null) { say(name); return@search }
            target = pos; targetName = name
            say("routing to $name…")
            Online.route(from, pos, lastHeading) { route, msg ->
                if (route == null) { say(msg); return@route }
                startOnlineRoute(route, firstStart = true)
            }
        }
    }

    private fun startOnlineRoute(route: Route, firstStart: Boolean) {
        val km = (route.length / 100).toInt() / 10.0
        if (firstStart) {
            nav = newSession(route)
            if (simulateOnline) {
                demo = GpsSimulator(route.polyline, roads, GpsSimConfig(cruiseKmh = 40.0)); lastFrameMs = -1.0
            } else { demo = null; liveT0 = -1.0 }
        } else {
            nav?.start(route); followed = null // demo follows on next frame
        }
        say("${if (firstStart) "route" else "rerouted"}: $km km to $targetName — downloading map…")
        Online.corridor(route, 300) { net, msg ->
            if (net == null) { say("$km km to $targetName ($msg; no map, guidance still works)"); return@corridor }
            roads = net; renderer = DashRenderer(net); graph = GraphRouter(net)
            demo?.let { /* keep simulating on the old network snapshot; path follows the route */ }
            say("navigating: $km km to $targetName (${net.ways.size} roads)")
        }
    }

    private fun requestOnlineReroute(from: LatLng, heading: Double?) {
        val dest = target ?: return
        val now = Date.now()
        if (onlineBusy || now - lastOnlineRerouteMs < 8000) return
        onlineBusy = true; lastOnlineRerouteMs = now
        Online.route(from, dest, heading) { route, msg ->
            onlineBusy = false
            if (route == null) { NavHost.log("nav: online reroute failed: $msg"); return@route }
            startOnlineRoute(route, firstStart = false)
        }
    }

    /** Cancel the online destination and go back to the built-in test route. */
    fun clearDestination() { target = null; say("idle") }

    /** Simulated ride along the test route (for parked bike tests). */
    fun startDemo(cruiseKmh: Double) {
        nav = newSession()
        demo = GpsSimulator(baseRoute!!.polyline, roads, GpsSimConfig(cruiseKmh = cruiseKmh))
        lastFrameMs = -1.0
    }

    /** Real GPS: fixes arrive through [onLocation]. Navigates the test route if you are near it. */
    fun startLive() {
        target = null
        nav = newSession(); demo = null; liveT0 = -1.0
        // If we are nowhere near the test route, wait for a destination instead of "off route".
        lastPos?.let { p -> if (app.pillion.nav.geo.Geo.distance(p, baseRoute!!.polyline.points.first()) > 5000) { nav = null; say("set a destination") } }
    }

    fun onLocation(timeMs: Double, lat: Double, lon: Double, speedMps: Double, courseDeg: Double, accuracyM: Double) {
        lastPos = LatLng(lat, lon)
        if (courseDeg >= 0 && speedMps > 2) lastHeading = courseDeg
        if (demo != null) return
        if (liveT0 < 0) liveT0 = timeMs
        nav?.onFix(GpsFix((timeMs - liveT0).toLong(), LatLng(lat, lon), speedMps.coerceAtLeast(0.0),
            courseDeg.takeIf { it >= 0 }, accuracyM))
    }

    /** Simulate a wrong turn in demo mode. */
    fun deviate(): Boolean = demo?.deviate() ?: false

    /** Render one frame into the host canvas. Returns a short status line for logs. */
    fun frame(nowMs: Double, width: Int, height: Int): String {
        val c = canvas?.takeIf { it.width == width && it.height == height } ?: JsCanvas(width, height).also { canvas = it }
        val n = nav ?: run {
            val dark = theme == "night"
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
            for (f in sim.step(dt.toLong())) n.onFix(f)
            t = sim.timeMs
            val cur = n.route
            if (cur != null && cur !== followed) { followed = cur; sim.follow(cur.polyline) }
        } else {
            t = if (liveT0 < 0) 0L else (nowMs - liveT0).toLong()
        }
        n.tick(t)
        val s = n.state(t)
        val now = Date(nowMs)
        val eta = Date(nowMs + s.remainingS * 1000)
        renderer!!.fullScreen = layout == "full"
        renderer!!.destinationLabel = if (target != null) targetName.substringBefore(",") else ""
        renderer!!.render(c, s, if (theme == "night") DashTheme.NIGHT else DashTheme.DAY, RenderClock(hhmm(now), hhmm(eta)))
        c.flush()
        return "${s.status} next=${s.nextManeuver?.type?.label ?: "-"} ${s.distanceToNextM.toInt()}m rem=${s.remainingM.toInt()}m"
    }

    /** ETA as minutes after local midnight (for native svc 1), or -1. */
    fun etaMinutes(nowMs: Double): Int {
        val s = nav?.state() ?: return -1
        if (s.route == null || s.status == NavStatus.ARRIVED) return -1
        val eta = Date(nowMs + s.remainingS * 1000)
        return eta.getHours() * 60 + eta.getMinutes()
    }

    /** Native guidance frames (svc 2/3/4/1) as hex strings, so the host can write them as-is. */
    fun nativeFramesHex(nowMs: Double): Array<String> {
        val s = nav?.state() ?: return emptyArray()
        val eta = etaMinutes(nowMs).coerceAtLeast(0)
        return NavInfoPayloads.framesFor(s, eta).map { b -> b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } }.toTypedArray()
    }

    private fun hhmm(d: Date) = "${d.getHours().toString().padStart(2, '0')}:${d.getMinutes().toString().padStart(2, '0')}"
}

/** Script entry: expose a ready instance for the host (`navcore.app.pillion.nav.js.PhoneNav`). */
fun main() {
    NavHost.log("navcore.js ready")
}
