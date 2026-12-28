package app.pillion.nav.route

import app.pillion.nav.geo.Geo
import kotlin.math.max

/**
 * Faster-route check while riding (Google traffic): a fresh set of Google routes from the rider's position is
 * compared with the route being ridden. The fresh route that follows the current one gives its live traffic time
 * and traffic colours; a clearly different route that is clearly quicker is offered on the dash.
 */
object FasterRoute {
    /** A fresh route with this share of its length on the current route is the current route. */
    const val SAME_SHARE = 0.9
    /** A fresh route with less than this share on the current route is a different way. */
    const val OTHER_SHARE = 0.7
    /** An offer must save at least this many seconds and this share of the trip time. */
    const val MIN_SAVING_S = 180.0
    const val MIN_SAVING_SHARE = 0.1

    class Result(
        /** The fresh route following the current one, or null. */
        val same: Route?,
        /** A different, quicker route worth offering, or null. */
        val faster: Route?,
        /** Seconds [faster] saves (0 without an offer). */
        val savingS: Double,
    )

    /**
     * [fresh]: Google's routes from the rider's position; [current] ridden from [along] metres;
     * [currentRemainingS]: the time left on the current route when no fresh route follows it.
     */
    fun compare(fresh: List<Route>, current: Route, along: Double, currentRemainingS: Double): Result {
        val shares = fresh.map { it to shareOn(it, current, along) }
        val same = shares.filter { it.second >= SAME_SHARE }.maxByOrNull { it.second }?.first
        val baseline = same?.durationS ?: currentRemainingS
        val best = shares.filter { it.second < OTHER_SHARE && it.first.durationS != null }.minByOrNull { it.first.durationS!! }?.first
        val saving = if (best == null) 0.0 else baseline - best.durationS!!
        val worth = best != null && saving >= max(MIN_SAVING_S, MIN_SAVING_SHARE * baseline)
        return Result(same, if (worth) best else null, if (worth) saving else 0.0)
    }

    /** Share of [candidate]'s length (sampled every 50 m) within 25 m of [current] ahead of [along]. */
    fun shareOn(candidate: Route, current: Route, along: Double): Double {
        val len = candidate.length
        if (len <= 0.0) return 0.0
        var hits = 0; var total = 0
        var d = 0.0
        var from = max(0.0, along - 100.0)
        while (d <= len) {
            val p = candidate.polyline.pointAt(d)
            val proj = current.polyline.project(p, from)
            total++
            if (Geo.distance(p, proj.snapped) <= 25.0) { hits++; from = max(from, proj.along - 100.0) }
            d += 50.0
        }
        return hits.toDouble() / total
    }

    /**
     * Live traffic from [same] (starting at the rider, [along] metres into [current]) put on [current]: its time
     * left and the traffic colour of every segment ahead. The two lines are the same road, so a metre on one is
     * taken as a metre on the other.
     */
    fun applyLive(current: Route, same: Route, along: Double) {
        same.durationS?.let { current.liveFromAlong = along; current.liveRemainingS = it }
        val fresh = same.traffic ?: return
        val cum = current.polyline.cumulative
        val sameCum = same.polyline.cumulative
        val out = current.traffic?.copyOf() ?: IntArray(cum.size - 1)
        var j = 0
        for (k in 0 until cum.size - 1) {
            if (cum[k + 1] <= along) continue
            val d = (cum[k] + cum[k + 1]) / 2 - along
            if (d > same.length) break
            while (j < sameCum.size - 2 && sameCum[j + 1] < d) j++
            out[k] = fresh.getOrElse(j) { TRAFFIC_NORMAL }
        }
        current.traffic = out
    }
}
