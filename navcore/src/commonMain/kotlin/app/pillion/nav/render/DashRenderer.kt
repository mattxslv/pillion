package app.pillion.nav.render

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LocalProjection
import app.pillion.nav.geo.XY
import app.pillion.nav.guidance.NavState
import app.pillion.nav.guidance.NavStatus
import app.pillion.nav.link.NavInfoPayloads
import app.pillion.nav.map.RoadClass
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.route.ManeuverType
import app.pillion.nav.route.Route
import kotlin.math.cos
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
class DashRenderer(private val network: RoadNetwork?) {
    private val proj: LocalProjection? = network?.projection
    private val wayBoxes: List<FloatArray> = network?.ways?.map { w ->
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (n in w.nodes) {
            val p = network.xy[n]
            x0 = min(x0, p.x.toFloat()); y0 = min(y0, p.y.toFloat()); x1 = max(x1, p.x.toFloat()); y1 = max(y1, p.y.toFloat())
        }
        floatArrayOf(x0, y0, x1, y1)
    } ?: emptyList()
    private val drawOrder: List<Int> = network?.ways?.indices?.sortedBy { network.ways[it].roadClass.drawRank } ?: emptyList()

    private var cachedRoute: Route? = null
    private var cachedRouteXY: List<XY> = emptyList()
    private val bufX = FloatArray(4096)
    private val bufY = FloatArray(4096)

    // Camera easing: heading and zoom glide toward their targets instead of snapping.
    private var camHeading = Double.NaN
    private var camMpp = Double.NaN
    private var camT = 0L

    private fun updateCamera(s: NavState) {
        val dt = if (camHeading.isNaN()) 0.0 else ((s.timeMs - camT).coerceIn(0L, 1000L)) / 1000.0
        camT = s.timeMs
        val targetMpp = metersPerPixel(s)
        if (camHeading.isNaN()) { camHeading = s.headingDeg; camMpp = targetMpp; return }
        val diff = Geo.angleDiff(camHeading, s.headingDeg)          // -180..180, shortest way round
        val step = diff * (1 - exp(-dt / 0.45))                     // ~0.45 s time constant
        val maxStep = 120.0 * dt                                     // never faster than 120°/s
        camHeading = (camHeading + step.coerceIn(-maxStep, maxStep) + 360.0) % 360.0
        camMpp += (targetMpp - camMpp) * (1 - exp(-dt / 0.8))
    }

    fun render(c: DashCanvas, s: NavState, theme: DashTheme, clock: RenderClock) {
        val panelW = 164f
        c.resetClip()
        c.fillRect(0f, 0f, c.width.toFloat(), c.height.toFloat(), theme.mapBg)
        updateCamera(s)
        drawMap(c, s, theme, panelW)
        drawPanel(c, s, theme, clock, panelW)
    }

    // ---------------------------------------------------------------- map

    /** Metres per pixel: zoom out with speed, zoom in approaching a maneuver. */
    fun metersPerPixel(s: NavState): Double {
        val bySpeed = 0.9 + (s.speedMps * 3.6).coerceIn(0.0, 80.0) / 80.0 * 1.6
        val near = if (s.route != null && s.distanceToNextM < 180) 0.85 + s.distanceToNextM / 180 * (bySpeed - 0.85) else bySpeed
        return near.coerceIn(0.8, 2.5)
    }

    private fun drawMap(c: DashCanvas, s: NavState, t: DashTheme, panelW: Float) {
        val mapX = panelW
        val mapW = c.width - panelW
        val h = c.height.toFloat()
        c.clip(mapX, 0f, mapW, h)
        val pos = s.displayPosition ?: s.position
        val projection = proj ?: s.route?.polyline?.projection
        if (pos == null || projection == null) {
            c.text("Waiting for GPS…", mapX + mapW / 2, h / 2, 18f, t.barSubText, true, TextAlign.CENTER)
            c.resetClip(); return
        }
        val mpp = camMpp
        val cx = mapX + mapW / 2
        val cy = h * 0.70f
        val me = projection.toXY(pos)
        val hr = Geo.toRad(camHeading)
        val sinH = sin(hr); val cosH = cos(hr)
        fun sx(p: XY): Float { val dx = p.x - me.x; val dy = p.y - me.y; return (cx + (dx * cosH - dy * sinH) / mpp).toFloat() }
        fun sy(p: XY): Float { val dx = p.x - me.x; val dy = p.y - me.y; return (cy - (dx * sinH + dy * cosH) / mpp).toFloat() }
        val radius = (sqrt((mapW * mapW + h * h).toDouble()) * mpp).toFloat()

        // Roads: casing pass, then fill pass, in rank order so major roads sit on top.
        val net = network
        if (net != null) {
            val visible = drawOrder.filter { i ->
                val b = wayBoxes[i]
                b[2] >= me.x - radius && b[0] <= me.x + radius && b[3] >= me.y - radius && b[1] <= me.y + radius
            }
            for (pass in 0..1) for (i in visible) {
                val w = net.ways[i]
                val width = roadWidth(w.roadClass, mpp)
                val n = min(w.nodes.size, bufX.size)
                for (k in 0 until n) { val p = net.xy[w.nodes[k]]; bufX[k] = sx(p); bufY[k] = sy(p) }
                if (pass == 0) c.polyline(bufX, bufY, n, width + 2f, t.roadCasing)
                else c.polyline(bufX, bufY, n, width, t.roadFill(w.roadClass))
            }
        }

        // Route: travelled part greyed, remaining part bold blue with casing.
        val r = s.route
        if (r != null) {
            if (cachedRoute !== r) { cachedRoute = r; cachedRouteXY = r.polyline.points.map { projection.toXY(it) } }
            val cum = r.polyline.cumulative
            val split = projection.toXY(r.polyline.pointAt(s.along))
            var n = 0
            for (k in cachedRouteXY.indices) if (cum[k] <= s.along && n < bufX.size - 1) { bufX[n] = sx(cachedRouteXY[k]); bufY[n] = sy(cachedRouteXY[k]); n++ }
            bufX[n] = sx(split); bufY[n] = sy(split); n++
            if (n >= 2) c.polyline(bufX, bufY, n, 7f, t.routeTraveled)
            n = 0
            bufX[n] = sx(split); bufY[n] = sy(split); n++
            for (k in cachedRouteXY.indices) if (cum[k] > s.along && n < bufX.size) { bufX[n] = sx(cachedRouteXY[k]); bufY[n] = sy(cachedRouteXY[k]); n++ }
            if (n >= 2) {
                c.polyline(bufX, bufY, n, 11f, t.routeCasing)
                c.polyline(bufX, bufY, n, 8f, t.route)
            }
            // Destination marker.
            val d = projection.toXY(r.destination)
            drawPin(c, sx(d), sy(d), t)
            // Next-maneuver arrow drawn on the road (Google-style).
            val m = s.nextManeuver
            if (m != null && !m.type.isArrival && m.type != ManeuverType.DEPART && s.distanceToNextM < 400) {
                val a0 = max(s.along, m.along - 22.0)
                val a1 = min(r.length, m.along + 18.0)
                val pts = r.polyline.slice(a0, a1).map { projection.toXY(it) }
                var k = 0
                for (p in pts) { if (k < bufX.size) { bufX[k] = sx(p); bufY[k] = sy(p); k++ } }
                if (k >= 2) {
                    c.polyline(bufX, bufY, k, 7f, t.maneuverArrowCasing)
                    c.polyline(bufX, bufY, k, 4f, t.maneuverArrow)
                    arrowHead(c, bufX[k - 2], bufY[k - 2], bufX[k - 1], bufY[k - 1], 9f, t.maneuverArrow, t.maneuverArrowCasing)
                }
            }
        }

        // Rider chevron (always points up: heading-up map).
        drawRider(c, cx, cy, t, s.status == NavStatus.GPS_LOST)

        // Speed badge (bottom-left of map), Google-style.
        val bx = mapX + 30f; val by = h - 30f
        c.fillCircle(bx, by, 24f, t.roadCasing)
        c.fillCircle(bx, by, 22f, t.barBg)
        c.text("${(s.speedMps * 3.6).toInt()}", bx, by + 5f, 19f, t.barText, true, TextAlign.CENTER)
        c.text("km/h", bx, by + 16f, 9f, t.barSubText, false, TextAlign.CENTER)

        // Status banner on top of the map.
        val banner = when (s.status) {
            NavStatus.GPS_LOST -> "GPS signal lost"
            NavStatus.OFF_ROUTE -> "Off route — recalculating"
            NavStatus.REROUTING -> "Recalculating…"
            NavStatus.ARRIVED -> "You have arrived"
            else -> null
        }
        if (banner != null) {
            val bg = if (s.status == NavStatus.ARRIVED) t.okBg else t.warnBg
            c.fillRoundRect(mapX + 8, 6f, mapW - 16, 28f, 6f, bg)
            c.text(c.fit(banner, 17f, true, mapW - 28), mapX + mapW / 2, 26f, 17f, t.warnText, true, TextAlign.CENTER)
        }
        c.resetClip()
    }

    private fun roadWidth(rc: RoadClass, mpp: Double): Float {
        val metres = when (rc) {
            RoadClass.MOTORWAY, RoadClass.TRUNK -> 18.0
            RoadClass.PRIMARY -> 14.0
            RoadClass.SECONDARY -> 11.0
            RoadClass.TERTIARY -> 9.0
            RoadClass.LINK -> 7.0
            else -> 6.0
        }
        return (metres / mpp).toFloat().coerceIn(2.5f, 14f)
    }

    private fun drawRider(c: DashCanvas, x: Float, y: Float, t: DashTheme, lost: Boolean) {
        val xs = floatArrayOf(x, x + 11f, x, x - 11f)
        val ys = floatArrayOf(y - 14f, y + 10f, y + 4f, y + 10f)
        val ox = floatArrayOf(x, x + 14f, x, x - 14f)
        val oy = floatArrayOf(y - 18f, y + 13f, y + 7f, y + 13f)
        c.fillPolygon(ox, oy, 4, t.riderOutline)
        c.fillPolygon(xs, ys, 4, if (lost) t.routeTraveled else t.rider)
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
            TurnIcons.draw(c, ManeuverType.ARRIVE, w / 2, 62f, 76f, t.panelText, 0)
            c.text("Arrived", w / 2, 136f, 26f, t.panelText, true, TextAlign.CENTER)
        } else {
            TurnIcons.draw(c, m.type, w / 2, 56f, 84f, t.panelText, m.roundaboutExit)
            val (d, unit) = NavInfoPayloads.formatDistance(s.distanceToNextM)
            val num = if (unit == "m") d.toInt().toString() else d.toString()
            val numW = c.textWidth(num, 40f, true)
            val unitW = c.textWidth(unit, 20f, true)
            val x0 = (w - numW - 4f - unitW) / 2
            c.text(num, x0, 138f, 40f, t.panelText, true)
            c.text(unit, x0 + numW + 4f, 138f, 20f, t.panelSubText, true)
            val street = m.street.ifEmpty { m.type.label }
            c.text(c.fit(street, 17f, true, w - 14), w / 2, 160f, 17f, t.panelText, true, TextAlign.CENTER)
            val f = s.followingManeuver
            if (f != null && (f.along - m.along) < 300 && !m.type.isArrival) {
                // "Then" chip for closely spaced maneuvers.
                c.fillRoundRect(10f, 168f, w - 20, 20f, 10f, 0x33FFFFFF)
                c.text("then", 20f, 183f, 13f, t.panelSubText, true)
                TurnIcons.draw(c, f.type, 66f, 178f, 16f, t.panelText, f.roundaboutExit)
                val (fd, fu) = NavInfoPayloads.formatDistance(f.along - m.along)
                c.text("${if (fu == "m") fd.toInt() else fd} $fu", 82f, 183f, 13f, t.panelText, true)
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
        } else {
            c.text(clock.clock, 10f, h - 15f, 21f, t.barText, true)
        }
    }

    private fun formatMinutes(m: Int) = if (m < 60) "$m min" else "${m / 60} h ${m % 60}"
}
