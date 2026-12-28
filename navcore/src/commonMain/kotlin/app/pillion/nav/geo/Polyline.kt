package app.pillion.nav.geo

import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/** Result of snapping a point onto a [Polyline]. */
data class PolylineProjection(
    /** Distance along the polyline from its start to the snapped point, metres. */
    val along: Double,
    /** Perpendicular distance from the query point to the polyline, metres. */
    val offset: Double,
    /** Index of the segment (points[i]..points[i+1]) the snap landed on. */
    val segment: Int,
    val snapped: LatLng,
)

/**
 * An immutable polyline with cumulative distances, measured in a local metric projection.
 * All route-progress maths (snap, distance-along, point/bearing at distance) lives here.
 */
class Polyline(val points: List<LatLng>, projection: LocalProjection? = null) {
    init {
        require(points.size >= 2) { "a polyline needs at least 2 points, got ${points.size}" }
    }

    val projection: LocalProjection = projection ?: LocalProjection(points.first())
    private val xy: List<XY> = points.map { this.projection.toXY(it) }

    /** cumulative[i] = distance from points[0] to points[i]. */
    val cumulative: DoubleArray = DoubleArray(points.size).also { c ->
        for (i in 1 until points.size) c[i] = c[i - 1] + (xy[i] - xy[i - 1]).length()
    }
    val length: Double get() = cumulative.last()

    /**
     * Snap [p] to the closest point. [fromAlong]/[toAlong] restrict the search window, which keeps
     * route matching monotonic and stops a snap jumping to a parallel/overlapping stretch.
     */
    fun project(p: LatLng, fromAlong: Double = 0.0, toAlong: Double = Double.MAX_VALUE, headingDeg: Double? = null): PolylineProjection {
        val q = projection.toXY(p)
        // With a heading: a stretch going the other way (the far side of a U-turn slot, a parallel carriageway)
        // counts as 30 m further away, so the snap stays on the stretch the rider is actually riding.
        var bestScore = Double.MAX_VALUE
        var best: PolylineProjection? = null
        var bestD = Double.MAX_VALUE
        for (i in 0 until xy.size - 1) {
            if (cumulative[i + 1] < fromAlong || cumulative[i] > toAlong) continue
            val a = xy[i]
            val b = xy[i + 1]
            val ab = b - a
            val len2 = ab.dot(ab)
            var t = if (len2 == 0.0) 0.0 else ((q - a).dot(ab) / len2).coerceIn(0.0, 1.0)
            // Clamp into the window so the result honours fromAlong/toAlong exactly.
            val segLen = cumulative[i + 1] - cumulative[i]
            if (segLen > 0) {
                val tMin = ((fromAlong - cumulative[i]) / segLen).coerceIn(0.0, 1.0)
                val tMax = ((toAlong - cumulative[i]) / segLen).coerceIn(0.0, 1.0)
                t = t.coerceIn(tMin, max(tMin, tMax))
            }
            val s = a + ab * t
            val d = (q - s).length()
            val score = if (headingDeg == null || len2 == 0.0) d else {
                val segBearing = Geo.normalize(Geo.toDeg(atan2(ab.x, ab.y)))
                if (kotlin.math.abs(Geo.angleDiff(segBearing, headingDeg)) > 100.0) d + 30.0 else d
            }
            if (score < bestScore) {
                bestScore = score
                bestD = d
                best = PolylineProjection(cumulative[i] + segLen * t, d, i, projection.toLatLng(s))
            }
        }
        return best ?: project(p, headingDeg = headingDeg) // empty window → global search
    }

    private fun segmentAt(along: Double): Int {
        val a = along.coerceIn(0.0, length)
        var lo = 0
        var hi = points.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (cumulative[mid] <= a) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun pointAt(along: Double): LatLng = projection.toLatLng(xyAt(along))

    fun xyAt(along: Double): XY {
        val a = along.coerceIn(0.0, length)
        val i = segmentAt(a)
        val segLen = cumulative[i + 1] - cumulative[i]
        val t = if (segLen == 0.0) 0.0 else (a - cumulative[i]) / segLen
        return xy[i] + (xy[i + 1] - xy[i]) * t
    }

    /** Travel bearing (degrees) of the segment at [along]. */
    fun bearingAt(along: Double): Double {
        var i = segmentAt(along)
        // Skip zero-length segments.
        while (i < xy.size - 2 && cumulative[i + 1] - cumulative[i] < 1e-6) i++
        val d = xy[i + 1] - xy[i]
        return Geo.normalize(Geo.toDeg(atan2(d.x, d.y)))
    }

    /** Sub-polyline between two distances (inclusive), for drawing the remaining route etc. */
    fun slice(fromAlong: Double, toAlong: Double): List<LatLng> {
        val a = max(0.0, min(fromAlong, toAlong))
        val b = min(length, max(fromAlong, toAlong))
        val out = ArrayList<LatLng>()
        out += pointAt(a)
        for (i in points.indices) if (cumulative[i] > a && cumulative[i] < b) out += points[i]
        out += pointAt(b)
        return out
    }
}
