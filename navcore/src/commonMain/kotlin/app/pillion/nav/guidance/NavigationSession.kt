package app.pillion.nav.guidance

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.route.Maneuver
import app.pillion.nav.route.Route
import app.pillion.nav.route.RouteProvider
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** One location update (from Core Location on iOS, or the GPS simulator). */
data class GpsFix(
    val timeMs: Long,
    val position: LatLng,
    val speedMps: Double,
    /** Course over ground; null when unknown (stationary / no course). */
    val headingDeg: Double?,
    val accuracyM: Double = 5.0,
)

enum class NavStatus { IDLE, NAVIGATING, OFF_ROUTE, REROUTING, ARRIVED, GPS_LOST }

/** Everything the dash UI and NaviLite nav payloads need for one frame. Immutable snapshot. */
data class NavState(
    val status: NavStatus,
    val timeMs: Long,
    val position: LatLng?,
    /** Position snapped to the route (equal to [position] when off-route or idle). */
    val displayPosition: LatLng?,
    val headingDeg: Double,
    val speedMps: Double,
    val route: Route?,
    val along: Double,
    val nextManeuver: Maneuver?,
    val followingManeuver: Maneuver?,
    val distanceToNextM: Double,
    val remainingM: Double,
    val remainingS: Double,
    val currentStreet: String,
    val offRouteM: Double,
    val gpsAgeMs: Long,
    val rerouteCount: Int,
    val lastEvent: String,
)

data class NavConfig(
    val offRouteMinM: Double = 35.0,
    val offRouteFixes: Int = 3,
    /** ...and off for at least this long (one bad patch of GPS under a flyover is not a missed turn). */
    val offRouteMinMs: Long = 6000,
    val wrongWayDeg: Double = 120.0,
    val rerouteCooldownMs: Long = 4000,
    val arriveM: Double = 20.0,
    val gpsTimeoutMs: Long = 3000,
    /** Standing still the phone sends fixes rarely (every few seconds or less), so allow a much older fix. */
    val stillGpsTimeoutMs: Long = 60000,
    /** Dead-reckon along the route for this long after GPS loss (tunnels, flyovers). */
    val deadReckonMaxMs: Long = 15000,
    val fallbackSpeedMps: Double = 30 / 3.6,
)

/**
 * The guidance engine: route matching, maneuver progress, ETA, off-route detection and automatic
 * rerouting. Pure logic: time only advances through [onFix]/[tick], so it is fully deterministic in
 * tests and identical in the simulator and (later) on the phone.
 */
class NavigationSession(
    private val router: RouteProvider,
    private val config: NavConfig = NavConfig(),
    private val log: (String) -> Unit = {},
) {
    var route: Route? = null
        private set
    var destination: LatLng? = null
        private set

    private var along = 0.0
    private var lastFix: GpsFix? = null
    private var offCount = 0
    private var offSinceMs = 0L
    /** Last position matched from a real fix; [along] may run ahead of it by dead reckoning (see [tick]). */
    private var matchedAlong = 0.0
    private var deadReckoned = false
    private var lastOffset = 0.0
    private var lastRerouteMs = Long.MIN_VALUE / 2
    private var rerouteCount = 0
    private var arrived = false
    private var lastEvent = ""
    private var lastTick = 0L
    /** Smoothed progress for display: extrapolated between 1 Hz fixes, never moves backwards. */
    private var shownAlong = 0.0
    // Smooth shown position: advances with the speed every frame and is eased towards the dead-reckoned
    // fix, so a new GPS fix (once a second) never shows as a jump or a pause at 15 fps.
    private var shownT = 0L
    private var freeShown: LatLng? = null
    /** Rate of turn from the last two fixes (deg/s, + = right), used to dead-reckon round a bend. */
    private var yawRate = 0.0
    /** Speed smoothed over ~1 s: the shown position advances with this, not with each fix's reading. */
    private var smoothSpeed = -1.0
    /** Easing time of the shown position towards the dead-reckoned fix: slow for GPS-noise-sized errors. */
    private fun easeK(dt: Double, errM: Double) = 1 - exp(-dt / (if (errM < 6.0) 1.6 else 0.7))
    // The rider's real pace this trip (kept across reroutes): distance ridden / time since the first fix,
    // stops included. Blended into the remaining time once there is enough of it (see [state]).
    private var tripStartMs = -1L
    private var tripM = 0.0
    // Shown arrival time (session clock), eased towards the estimate so the dash's minutes and clock do not go
    // up and down with every light, pace change or traffic refresh (rider report 2026-12-28). Kept across
    // reroutes; a change of more than [ETA_SNAP_MS] (a different route, a long jam) shows at once.
    private var shownArrivalMs = Double.NaN
    private var displayArrivalMs = Double.NaN
    private var arrivalT = 0L
    private val ETA_SNAP_MS = 4 * 60_000.0
    private val ETA_TAU_S = 45.0

    /** Since when the rider has been standing still (session clock), or -1 while moving. */
    private var stillSinceMs = -1L
    /** A normal red light is already in the route's time: the shown arrival holds that long before it slides later. */
    private val ETA_HOLD_STILL_MS = 120_000L

    private fun smoothArrival(nowMs: Long, rawS: Double): Double {
        val raw = nowMs + rawS * 1000
        val dt = if (arrivalT == 0L) 0.0 else ((nowMs - arrivalT).coerceIn(0L, 5000L)) / 1000.0
        arrivalT = nowMs
        val moving = (lastFix?.speedMps ?: 0.0) > 1.0
        if (moving) stillSinceMs = -1L else if (stillSinceMs < 0) stillSinceMs = nowMs
        val holding = !moving && nowMs - stillSinceMs < ETA_HOLD_STILL_MS && raw > shownArrivalMs
        shownArrivalMs = if (shownArrivalMs.isNaN() || abs(raw - shownArrivalMs) > ETA_SNAP_MS) raw
            else if (holding) shownArrivalMs
            else shownArrivalMs + (raw - shownArrivalMs) * (1 - exp(-dt / ETA_TAU_S))
        // Hysteresis: an estimate hovering on a minute boundary must not flicker the dash clock (20:22 / 20:23).
        if (displayArrivalMs.isNaN() || abs(shownArrivalMs - displayArrivalMs) >= 40_000) displayArrivalMs = shownArrivalMs
        return max(0.0, (displayArrivalMs - nowMs) / 1000.0)
    }

    fun start(route: Route) {
        this.route = route
        destination = route.destination
        along = 0.0; offCount = 0; arrived = false; lastOffset = 0.0; shownAlong = 0.0; matchedAlong = 0.0; deadReckoned = false
        event("route started (${route.source}, ${(route.length / 100).toInt() / 10.0} km, ${route.maneuvers.size} maneuvers)")
    }

    fun stop() {
        route = null; destination = null; tripStartMs = -1L; tripM = 0.0; shownArrivalMs = Double.NaN; displayArrivalMs = Double.NaN; arrivalT = 0L
        event("navigation stopped")
    }

    /**
     * Remaining time: the route's estimate, then more and more the rider's own pace (up to 60 % after 20 min;
     * up to 35 % on a Google route, whose time already includes live traffic). The pace clock starts when the
     * rider first moves, so waiting before setting off does not make the arrival time late.
     */
    fun blendedRemainingS(routeS: Double, remainingM: Double, nowMs: Long): Double {
        val elapsedS = if (tripStartMs < 0) 0.0 else (nowMs - tripStartMs) / 1000.0
        if (elapsedS < 180 || tripM < 800) return routeS
        val pace = max(tripM / elapsedS, 1.5)                    // m/s, stops included
        val cap = if (route?.source == "google") 0.35 else 0.6
        val w = min(cap, elapsedS / 2000.0)
        return routeS * (1 - w) + remainingM / pace * w
    }

    fun onFix(fix: GpsFix) {
        val prev = lastFix
        lastFix = fix
        lastTick = max(lastTick, fix.timeMs)
        // Turn rate between fixes: a straight-line prediction lurches sideways at every fix in a bend (the
        // position AND the map rotation), which shows as a stutter at high frame rates.
        val dts = if (prev != null) (fix.timeMs - prev.timeMs) / 1000.0 else 0.0
        smoothSpeed = if (smoothSpeed < 0 || prev == null || dts > 3.0) fix.speedMps
            else smoothSpeed + (fix.speedMps - smoothSpeed) * (1 - exp(-dts / 1.0))
        yawRate = if (prev?.headingDeg != null && fix.headingDeg != null && dts in 0.2..3.0 && fix.speedMps > 2 && prev.speedMps > 2)
            (yawRate + (Geo.angleDiff(prev.headingDeg, fix.headingDeg) / dts).coerceIn(-70.0, 70.0)) / 2 else 0.0
        val r = route ?: return
        if (tripStartMs < 0) { if (fix.speedMps > 2.0) tripStartMs = fix.timeMs }
        else if (prev != null && fix.accuracyM < 30) {
            // Distance ridden, ignoring GPS jumps faster than 200 km/h.
            val d = Geo.distance(prev.position, fix.position)
            val dts = (fix.timeMs - prev.timeMs) / 1000.0
            if (dts > 0 && d / dts < 55) tripM += d
        }
        if (arrived) return
        val dt = if (prev != null) (fix.timeMs - prev.timeMs).coerceIn(0, 10_000) / 1000.0 else 1.0
        // Monotonic search window: a bit behind (GPS jitter) to plausibly far ahead.
        val ahead = 60.0 + max(fix.speedMps, 15.0) * max(dt, 1.0) * 3
        // After dead reckoning (no fixes for a while) [along] may be ahead of the rider: search from the last
        // real match so the rider is not "off route" behind the search window.
        val from = (if (deadReckoned) min(along, matchedAlong) else along) - 40.0
        val heading = fix.headingDeg
        val moving = heading != null && fix.speedMps > 3.0
        val proj = r.polyline.project(fix.position, from, along + ahead, if (moving) heading else null)
        lastOffset = proj.offset
        val routeBearing = r.polyline.bearingAt(proj.along)
        // Near a turn the route line bends sharply and the GPS course lags the real heading.
        val nearTurn = r.maneuvers.any { abs(it.along - proj.along) < 30.0 }
        val wrongWay = moving && !nearTurn && abs(Geo.angleDiff(routeBearing, heading!!)) > config.wrongWayDeg
        val threshold = max(config.offRouteMinM, fix.accuracyM * 1.5)
        if (proj.offset > threshold || wrongWay) {
            if (offCount == 0) offSinceMs = fix.timeMs
            offCount++
            if (offCount >= config.offRouteFixes && fix.timeMs - offSinceMs >= config.offRouteMinMs)
                tryReroute(fix, if (wrongWay) "wrong direction" else "off route ${proj.offset.toInt()} m")
        } else {
            offCount = 0
            along = if (deadReckoned) proj.along else max(along, proj.along)
            matchedAlong = along; deadReckoned = false
            if (r.length - along <= config.arriveM) {
                arrived = true; event("arrived")
            }
        }
    }

    /** Advance the clock without a fix (detects GPS loss; dead-reckons along the route). */
    fun tick(nowMs: Long) {
        val f = lastFix ?: return
        val r = route ?: return
        val age = nowMs - f.timeMs
        // Only when it was really moving: slowing for a light the last fix still has some speed, and the phone
        // sends few fixes standing still, so the arrow would run on ahead.
        if (age > config.gpsTimeoutMs && age < config.deadReckonMaxMs && !arrived && offCount == 0 && f.speedMps > 4.0) {
            val dt = (nowMs - max(lastTick, f.timeMs)) / 1000.0
            if (dt > 0) {
                if (!deadReckoned) { matchedAlong = along; deadReckoned = true }
                along = (along + f.speedMps * dt).coerceAtMost(r.length)
            }
        }
        lastTick = max(lastTick, nowMs)
    }

    private fun tryReroute(fix: GpsFix, why: String) {
        val dest = destination ?: return
        if (fix.timeMs - lastRerouteMs < config.rerouteCooldownMs) return
        lastRerouteMs = fix.timeMs
        event("$why — rerouting")
        val next = router.route(fix.position, dest, fix.headingDeg)
        if (next == null) { event("reroute failed (no route)"); return }
        // The instant offline answer uses map speed limits (much slower than real riding): give it the old
        // route's time per metre instead, so the arrival time does not jump until the online route lands.
        val old = route
        if (next.source == "offline-graph" && old?.durationS != null && old.length > 0 && next.length > 0) {
            next.liveFromAlong = 0.0; next.liveRemainingS = old.durationS * next.length / old.length
        }
        rerouteCount++
        route = next
        along = next.polyline.project(fix.position, 0.0, 200.0).along
        matchedAlong = along; deadReckoned = false
        shownAlong = along
        offCount = 0
        event("rerouted #$rerouteCount (${next.source}, ${(next.length / 100).toInt() / 10.0} km)")
    }

    private fun event(s: String) { lastEvent = s; log(s) }

    /**
     * [lookAheadMs]: how long after now the frame being drawn will be seen (draw + Bluetooth + dash decode);
     * the shown position is dead-reckoned that much further so the map is where the rider IS when it appears.
     * Capped, and only applied while moving with a usable heading, like the glide between fixes.
     */
    fun state(nowMs: Long = lastTick, lookAheadMs: Double = 0.0): NavState {
        val f = lastFix
        val r = route
        val look = lookAheadMs.coerceIn(0.0, 700.0)
        val gpsAge = if (f == null) Long.MAX_VALUE else nowMs - f.timeMs
        val timeout = if (f != null && f.speedMps < 1.5) max(config.gpsTimeoutMs, config.stillGpsTimeoutMs) else config.gpsTimeoutMs
        // "Lost" only after we had a fix; before the first one the map just says "Waiting for GPS…".
        val gpsLost = f != null && gpsAge > timeout
        if (r == null) {
            // Free ride: glide along the heading between fixes (capped) instead of jumping once per fix.
            val dt = if (shownT == 0L) 0.0 else ((nowMs - shownT).coerceIn(0L, 1000L)) / 1000.0
            shownT = nowMs
            var heading = f?.headingDeg ?: 0.0
            val shown = if (f != null && !gpsLost && f.speedMps > 2 && f.headingDeg != null) {
                // Dead-reckon along the current bend (heading keeps turning at the measured rate, capped).
                val tau = ((nowMs - f.timeMs).coerceIn(0L, 1200L) + look) / 1000.0
                // Below ~6 deg/s it is GPS-course noise, not a bend (a 100 m bend at 40 km/h is ~6.4 deg/s).
                val yr = if (abs(yawRate) < 6.0) 0.0 else yawRate - kotlin.math.sign(yawRate) * 6.0
                val turn = (yr * tau).coerceIn(-90.0, 90.0)
                heading = Geo.normalize(f.headingDeg + turn)
                val target = Geo.offset(f.position, f.headingDeg + turn / 2, f.speedMps * tau)
                val prev = freeShown
                val errM = if (prev == null) 0.0 else Geo.distance(prev, target)
                if (prev == null || errM > 30.0) target
                else {
                    // Keep moving at the (smoothed) speed, then ease the remaining error away: slowly when it is
                    // only GPS noise (a few metres), faster when it is real.
                    val moved = Geo.offset(prev, heading, smoothSpeed * dt)
                    val k = easeK(dt, errM)
                    LatLng(moved.lat + (target.lat - moved.lat) * k, moved.lon + (target.lon - moved.lon) * k)
                }
            } else f?.position
            freeShown = shown
            return NavState(
                if (gpsLost) NavStatus.GPS_LOST else NavStatus.IDLE, nowMs, f?.position, shown,
                heading, f?.speedMps ?: 0.0, null, 0.0, null, null, 0.0, 0.0, 0.0, "", 0.0,
                gpsAge, rerouteCount, lastEvent,
            )
        }
        // A few seconds of GPS drift (under a flyover) keep the arrow on the route and show no "Recalculating": only a
        // real departure (the reroute rule in [onFix]) does, and the banner stays a moment after a reroute.
        val offLongEnough = offCount >= config.offRouteFixes && (f?.timeMs ?: 0L) - offSinceMs >= config.offRouteMinMs
        val onRoute = !offLongEnough && nowMs - lastRerouteMs >= 2500
        // Glide between fixes: dead-reckon from the last fix (capped), so the map moves smoothly at
        // any frame rate instead of jumping once per GPS fix.
        val dt = if (shownT == 0L) 0.0 else ((nowMs - shownT).coerceIn(0L, 1000L)) / 1000.0
        shownT = nowMs
        if (onRoute && !arrived && f != null && !gpsLost) {
            val ext = f.speedMps * ((nowMs - f.timeMs).coerceIn(0L, 1500L) + look) / 1000.0
            val target = min(r.length, along + ext)
            // Advance at the GPS speed every frame; ease towards the dead-reckoned fix (~0.7 s) instead of
            // waiting for it to catch up (a pause) or jumping to it. Big errors (map-match corrections) snap.
            val err = target - shownAlong
            shownAlong = if (err < -25.0 || err > 40.0) target
                else min(r.length, shownAlong + smoothSpeed * dt + err * easeK(dt, abs(err)))
        } else shownAlong = along
        val along = shownAlong
        val idx = r.nextManeuverIndex(along)
        val next = r.maneuvers.getOrNull(idx)
        val following = r.maneuvers.getOrNull(idx + 1)
        val current = r.maneuvers.lastOrNull { it.along <= along + 1.0 }
        val remaining = max(0.0, r.length - along)
        val rawS = blendedRemainingS(when {
            r.liveFromAlong >= 0 && r.length - r.liveFromAlong > 1.0 -> r.liveRemainingS * remaining / (r.length - r.liveFromAlong)
            r.durationS != null && r.length > 0 -> r.durationS * remaining / r.length
            else -> remaining / config.fallbackSpeedMps
        }, remaining, nowMs)
        val remainingS = if (arrived) 0.0 else smoothArrival(nowMs, rawS)
        val status = when {
            arrived -> NavStatus.ARRIVED
            gpsLost -> NavStatus.GPS_LOST
            !onRoute -> NavStatus.OFF_ROUTE
            else -> NavStatus.NAVIGATING
        }
        val snapped = if (onRoute) r.polyline.pointAt(along) else f?.position
        // On route: bearing of the road over a short window (no GPS-course jitter); the renderer eases rotation.
        val heading = if (onRoute || f?.headingDeg == null || gpsLost)
            Geo.bearing(r.polyline.pointAt(max(0.0, along - 4.0)), r.polyline.pointAt(min(r.length, along + 20.0)))
        else f.headingDeg
        return NavState(
            status, nowMs, f?.position, snapped, heading, f?.speedMps ?: 0.0, r, along, next, following,
            max(0.0, (next?.along ?: r.length) - along), remaining, remainingS,
            // The road's name, never an added level hint ("Take the underpass" is an instruction, not a road:
            // owner 2026-12-28 saw it as the road while already in the underpass).
            r.maneuvers.lastOrNull { it.along <= along + 1.0 && it.street.isNotEmpty() && it.street != it.levelHint }?.street
                ?: next?.street?.takeIf { it != next.levelHint } ?: "",
            lastOffset, gpsAge, rerouteCount, lastEvent,
        )
    }
}
