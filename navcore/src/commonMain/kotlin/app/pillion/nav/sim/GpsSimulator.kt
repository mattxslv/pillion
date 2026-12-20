package app.pillion.nav.sim

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Polyline
import app.pillion.nav.guidance.GpsFix
import app.pillion.nav.map.RoadNetwork
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

data class GpsSimConfig(
    val cruiseKmh: Double = 40.0,
    val accelMps2: Double = 1.5,
    val brakeMps2: Double = 2.5,
    /** Phone GPS delivers ~1 Hz; Core Location with BestForNavigation is similar. */
    val fixIntervalMs: Long = 1000,
    val noiseM: Double = 2.0,
    val accuracyM: Double = 5.0,
    val seed: Int = 7,
)

/**
 * Rides a simulated motorcycle along a path and emits [GpsFix]es: realistic speed (slows for bends),
 * heading, positional noise, pause/resume, GPS signal loss, and deliberate wrong turns over the road
 * network to exercise off-route detection and rerouting. Time advances only via [step].
 */
class GpsSimulator(
    path: Polyline,
    private val network: RoadNetwork? = null,
    private val config: GpsSimConfig = GpsSimConfig(),
) {
    var path: Polyline = path
        private set
    var along = 0.0
        private set
    var speedMps = 0.0
        private set
    var timeMs = 0L
        private set
    var paused = false
        private set
    var deviating = false
        private set
    private var signalLostUntil = -1L
    private var signalLostForever = false
    private var nextFixAt = 0L
    private val rnd = Random(config.seed)
    /** Cruising speed; changed while riding by the demo speed switches. */
    var cruiseKmh = config.cruiseKmh

    val position: LatLng get() = path.pointAt(along)
    val headingDeg: Double get() = path.bearingAt(along)
    val finished: Boolean get() = along >= path.length - 0.5
    val signalLost: Boolean get() = signalLostForever || timeMs < signalLostUntil

    fun pause() { paused = true }
    fun resume() { paused = false }
    fun togglePause() { paused = !paused }

    /** Drop GPS for [durationMs] (or until [restoreSignal] if null). */
    fun loseSignal(durationMs: Long? = null) {
        if (durationMs == null) signalLostForever = true else signalLostUntil = timeMs + durationMs
    }

    fun restoreSignal() { signalLostForever = false; signalLostUntil = -1 }

    /** Ride a new path from the closest point to where we are now (e.g. after a reroute). */
    fun follow(newPath: Polyline) {
        val here = position
        path = newPath
        along = newPath.project(here, 0.0, 250.0).along
        deviating = false
    }

    /**
     * Take a wrong turn at the next suitable junction ahead and keep riding away from the route for
     * ~[detourM] metres. Returns false if no junction with a usable side road is found.
     */
    fun deviate(detourM: Double = 300.0, lookaheadM: Double = 900.0): Boolean {
        val net = network ?: return false
        // Candidate junctions on the path, 25 m to [lookaheadM] ahead, nearest first.
        val candidates = ArrayList<Pair<Int, Double>>()
        for (n in net.nodes.indices) {
            if (!net.isJunction(n)) continue
            val p = path.project(net.nodes[n], along + 25.0, along + lookaheadM)
            if (p.offset <= 8.0 && p.along >= along + 25.0) candidates += n to p.along
        }
        candidates.sortBy { it.second }
        for ((junction, junctionAlong) in candidates) {
            val pathBearing = path.bearingAt(junctionAlong)
            val sides = net.adjacency[junction]
                .filter { abs(Geo.angleDiff(pathBearing, edgeBearing(net, it))) in 50.0..150.0 }
                .sortedBy { abs(abs(Geo.angleDiff(pathBearing, edgeBearing(net, it))) - 90) }
            for (side in sides) {
                val detour = walk(net, side, detourM)
                // Reject side roads that just run parallel (service lanes, split carriageways):
                // a real wrong turn must take the rider well away from the planned path.
                val maxOff = detour.maxOfOrNull { path.project(it).offset } ?: 0.0
                if (detour.size < 2 || maxOff < 60.0) continue
                path = Polyline((path.slice(along, junctionAlong) + detour).distinctAdjacent(), network.projection)
                along = 0.0
                deviating = true
                return true
            }
        }
        return false
    }

    /** Follow the network from [first], always taking the straightest continuation. */
    private fun walk(net: RoadNetwork, first: app.pillion.nav.map.Edge, maxM: Double): List<LatLng> {
        val pts = arrayListOf(net.nodes[first.from], net.nodes[first.to])
        var walked = first.length
        var heading = edgeBearing(net, first)
        var prev = first.from
        var cur = first.to
        val visited = hashSetOf(first.from)
        while (walked < maxM && visited.add(cur)) {
            val e = net.adjacency[cur].filter { it.to != prev }
                .minByOrNull { abs(Geo.angleDiff(heading, edgeBearing(net, it))) } ?: break
            heading = edgeBearing(net, e)
            pts += net.nodes[e.to]
            walked += e.length
            prev = cur; cur = e.to
        }
        return pts
    }

    private fun edgeBearing(net: RoadNetwork, e: app.pillion.nav.map.Edge): Double {
        val d = net.xy[e.to] - net.xy[e.from]
        return Geo.normalize(Geo.toDeg(atan2(d.x, d.y)))
    }

    /** Speed limit from the sharpest heading change within braking range ahead. */
    private fun targetSpeed(): Double {
        val cruise = cruiseKmh / 3.6
        if (paused) return 0.0
        val remaining = path.length - along
        // Brake to stop at the end of the path.
        var target = min(cruise, sqrt(2 * config.brakeMps2 * max(0.0, remaining - 2.0)))
        val look = speedMps * speedMps / (2 * config.brakeMps2) + 25.0
        val h0 = path.bearingAt(along)
        var d = 5.0
        while (d <= look && along + d < path.length) {
            val turn = abs(Geo.angleDiff(h0, path.bearingAt(along + d)))
            val vTurn = when {
                turn < 20 -> cruise
                turn < 50 -> 28 / 3.6
                turn < 110 -> 18 / 3.6
                else -> 10 / 3.6
            }
            // v² = vTurn² + 2·a·(distance to bend) — begin braking early enough.
            target = min(target, sqrt(vTurn * vTurn + 2 * config.brakeMps2 * max(0.0, d - 10.0)))
            d += 5.0
        }
        return target
    }

    /** Advance simulated time by [dtMs]; returns any GPS fixes produced in that interval. */
    fun step(dtMs: Long): List<GpsFix> {
        val out = ArrayList<GpsFix>(1)
        var remaining = dtMs
        while (remaining > 0) {
            val slice = min(remaining, 50L)
            val dt = slice / 1000.0
            val target = targetSpeed()
            speedMps = if (target > speedMps) min(target, speedMps + config.accelMps2 * dt)
            else max(target, speedMps - config.brakeMps2 * dt)
            along = min(path.length, along + speedMps * dt)
            timeMs += slice
            remaining -= slice
            if (timeMs >= nextFixAt) {
                nextFixAt = timeMs + config.fixIntervalMs
                if (!signalLost) out += fix()
            }
        }
        return out
    }

    private fun fix(): GpsFix {
        val p = position
        val noisy = if (config.noiseM > 0) {
            Geo.offset(p, rnd.nextDouble(0.0, 360.0), abs(rnd.nextDouble(-1.0, 1.0)) * config.noiseM)
        } else p
        return GpsFix(timeMs, noisy, speedMps, if (speedMps > 0.5) headingDeg else null, config.accuracyM)
    }
}

private fun List<LatLng>.distinctAdjacent(): List<LatLng> {
    val out = ArrayList<LatLng>(size)
    for (p in this) if (out.isEmpty() || out.last() != p) out += p
    return out
}
