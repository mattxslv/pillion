package app.pillion.nav.geo

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** Sun altitude (NOAA-style approximation, a few minutes accurate): drives the automatic night map. */
object Sun {
    private fun rad(d: Double) = d * PI / 180
    fun altitudeDeg(p: LatLng, utcMs: Double): Double {
        val days = utcMs / 86_400_000.0                         // days since 1970-01-01 UTC
        val dayOfYear = ((days % 365.2422) + 365.2422) % 365.2422
        val decl = -23.44 * cos(rad(360.0 / 365.0 * (dayOfYear + 10)))
        val b = rad(360.0 / 365.0 * (dayOfYear - 81))
        val eotMin = 9.87 * sin(2 * b) - 7.53 * cos(b) - 1.5 * sin(b)
        val utcHours = ((utcMs % 86_400_000.0) + 86_400_000.0) % 86_400_000.0 / 3_600_000.0
        val solarHours = utcHours + p.lon / 15 + eotMin / 60
        val h = rad(15 * (solarHours - 12))
        val lat = rad(p.lat); val d = rad(decl)
        return asin(sin(lat) * sin(d) + cos(lat) * cos(d) * cos(h)) * 180 / PI
    }
}
