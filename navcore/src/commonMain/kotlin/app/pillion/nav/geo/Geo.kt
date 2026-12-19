package app.pillion.nav.geo

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** WGS-84 coordinate in degrees. */
data class LatLng(val lat: Double, val lon: Double)

/** A point in a local metric plane (x = east, y = north), metres. */
data class XY(val x: Double, val y: Double) {
    operator fun minus(o: XY) = XY(x - o.x, y - o.y)
    operator fun plus(o: XY) = XY(x + o.x, y + o.y)
    operator fun times(k: Double) = XY(x * k, y * k)
    fun dot(o: XY) = x * o.x + y * o.y
    fun length() = sqrt(x * x + y * y)
}

object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8

    fun toRad(d: Double) = d * PI / 180.0
    fun toDeg(r: Double) = r * 180.0 / PI

    /** Great-circle distance in metres. */
    fun distance(a: LatLng, b: LatLng): Double {
        val dLat = toRad(b.lat - a.lat)
        val dLon = toRad(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(toRad(a.lat)) * cos(toRad(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Initial bearing a→b, degrees clockwise from north in [0, 360). */
    fun bearing(a: LatLng, b: LatLng): Double {
        val la1 = toRad(a.lat)
        val la2 = toRad(b.lat)
        val dLon = toRad(b.lon - a.lon)
        val y = sin(dLon) * cos(la2)
        val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
        return normalize(toDeg(atan2(y, x)))
    }

    /** Point reached travelling [meters] from [from] on [bearingDeg]. */
    fun offset(from: LatLng, bearingDeg: Double, meters: Double): LatLng {
        val d = meters / EARTH_RADIUS_M
        val b = toRad(bearingDeg)
        val la1 = toRad(from.lat)
        val lo1 = toRad(from.lon)
        val la2 = asin(sin(la1) * cos(d) + cos(la1) * sin(d) * cos(b))
        val lo2 = lo1 + atan2(sin(b) * sin(d) * cos(la1), cos(d) - sin(la1) * sin(la2))
        return LatLng(toDeg(la2), toDeg(lo2))
    }

    fun normalize(deg: Double): Double {
        val r = deg % 360.0
        return if (r < 0) r + 360.0 else r
    }

    /** Signed smallest difference b − a in (−180, 180]. Positive = clockwise (right). */
    fun angleDiff(a: Double, b: Double): Double {
        var d = normalize(b) - normalize(a)
        if (d > 180) d -= 360
        if (d <= -180) d += 360
        return d
    }
}

/**
 * Equirectangular projection around [origin]. Accurate to well under 0.1 % across a city-sized area,
 * which is all the dash map and route matching need, and far cheaper than repeated haversines.
 */
class LocalProjection(val origin: LatLng) {
    private val mPerDegLat = Geo.EARTH_RADIUS_M * PI / 180.0
    private val mPerDegLon = mPerDegLat * cos(Geo.toRad(origin.lat))

    fun toXY(p: LatLng) = XY((p.lon - origin.lon) * mPerDegLon, (p.lat - origin.lat) * mPerDegLat)
    fun toLatLng(p: XY) = LatLng(origin.lat + p.y / mPerDegLat, origin.lon + p.x / mPerDegLon)
}
