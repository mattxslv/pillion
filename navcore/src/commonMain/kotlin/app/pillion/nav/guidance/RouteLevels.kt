package app.pillion.nav.guidance

import app.pillion.nav.geo.Geo
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.route.Maneuver
import app.pillion.nav.route.ManeuverType
import app.pillion.nav.route.Route
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Which level the route runs on (flyover, ground, underpass), from the bridge / tunnel / layer tags of the
 * roads under it, and the resulting hints: "Take the flyover", "Take the underpass", "Stay at ground level"
 * where another level splits off. Routers only say "keep left"; at a Commonwealth Ave or C-5 interchange
 * that is not enough to know whether to climb the ramp.
 */
object RouteLevels {
    const val UNKNOWN = 9
    /** Hint texts (also the street line of an inserted maneuver). */
    const val FLYOVER = "Take the flyover"
    const val UNDERPASS = "Take the underpass"
    const val GROUND = "Stay at ground level"

    /**
     * Samples the route every [Route.levelStepM] metres, looks up the road under each sample in [net]
     * (nearest segment within 14 m running the same way, so a crossing road at another level is not picked),
     * and records its level. Earlier answers are kept where [net] has none, so this can be called again
     * with every map area that loads. Then (re)derives the hints. Returns the number of hints on the route.
     */
    fun annotate(route: Route, net: RoadNetwork): Int {
        val pl = route.polyline
        val step = route.levelStepM
        val n = (pl.length / step).toInt() + 1
        val levels = route.levels ?: IntArray(n) { UNKNOWN }.also { route.levels = it }
        val alt = route.levelAlt ?: BooleanArray(n).also { route.levelAlt = it }
        if (levels.size != n) return hints(route)

        // Segments of every routable road in a coarse grid (the net's own projection).
        val proj = net.projection
        val cell = 60.0
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (p in net.xy) { minX = min(minX, p.x); minY = min(minY, p.y); maxX = max(maxX, p.x); maxY = max(maxY, p.y) }
        if (minX > maxX) return hints(route)
        val gw = (floor((maxX - minX) / cell).toInt() + 1).coerceAtMost(4000)
        val gh = (floor((maxY - minY) / cell).toInt() + 1).coerceAtMost(4000)
        if (gw.toLong() * gh > 4_000_000L) return hints(route)
        var segs = 0
        for (w in net.ways) if (w.roadClass != app.pillion.nav.map.RoadClass.PATH) segs += w.nodes.size - 1
        val segWay = IntArray(segs); val segA = IntArray(segs); val segB = IntArray(segs); val segCell = IntArray(segs)
        val cnt = IntArray(gw * gh + 1)
        var k = 0
        fun cellOf(x: Double, y: Double): Int {
            val cx = floor((x - minX) / cell).toInt().coerceIn(0, gw - 1); val cy = floor((y - minY) / cell).toInt().coerceIn(0, gh - 1)
            return cy * gw + cx
        }
        for ((wi, w) in net.ways.withIndex()) {
            if (w.roadClass == app.pillion.nav.map.RoadClass.PATH) continue
            for (q in 0 until w.nodes.size - 1) {
                val a = net.xy[w.nodes[q]]; val b = net.xy[w.nodes[q + 1]]
                val c = cellOf((a.x + b.x) / 2, (a.y + b.y) / 2)
                segWay[k] = wi; segA[k] = w.nodes[q]; segB[k] = w.nodes[q + 1]; segCell[k] = c; cnt[c + 1]++; k++
            }
        }
        for (c in 1..gw * gh) cnt[c] += cnt[c - 1]
        val items = IntArray(segs); val fill = cnt.copyOf()
        for (i in 0 until segs) items[fill[segCell[i]]++] = i

        for (s in 0 until n) {
            val along = min(s * step, pl.length)
            val p = proj.toXY(pl.pointAt(along))
            val brg = pl.bearingAt(along)
            if (p.x < minX - cell || p.x > maxX + cell || p.y < minY - cell || p.y > maxY + cell) continue
            val cx = floor((p.x - minX) / cell).toInt(); val cy = floor((p.y - minY) / cell).toInt()
            var bestD = 14.0; var bestLevel = UNKNOWN; var bestWay = -1
            var altSeen = false
            for (dy in -1..1) for (dx in -1..1) {
                val gx = cx + dx; val gy = cy + dy
                if (gx < 0 || gy < 0 || gx >= gw || gy >= gh) continue
                val c = gy * gw + gx
                for (q in cnt[c] until cnt[c + 1]) {
                    val i = items[q]
                    val a = net.xy[segA[i]]; val b = net.xy[segB[i]]
                    val abx = b.x - a.x; val aby = b.y - a.y
                    val len2 = abx * abx + aby * aby
                    if (len2 < 1e-6) continue
                    // Same direction of travel (either way): segments crossing the route are not "under" it.
                    val sb = Geo.normalize(Geo.toDeg(kotlin.math.atan2(abx, aby)))
                    var dd = abs(Geo.angleDiff(brg, sb)); if (dd > 90) dd = 180 - dd
                    if (dd > 35) continue
                    val t = (((p.x - a.x) * abx + (p.y - a.y) * aby) / len2).coerceIn(0.0, 1.0)
                    val ex = a.x + abx * t - p.x; val ey = a.y + aby * t - p.y
                    val d = sqrt(ex * ex + ey * ey)
                    val lv = net.ways[segWay[i]].level
                    if (d < bestD) {
                        if (bestWay >= 0 && lv != bestLevel) altSeen = true
                        bestD = d; bestLevel = lv; bestWay = segWay[i]
                    } else if (d < 45.0 && bestWay >= 0 && lv != bestLevel) altSeen = true
                }
            }
            if (bestWay >= 0) {
                levels[s] = bestLevel
                if (altSeen) alt[s] = true
            }
        }
        return hints(route)
    }

    /** Derives the hints from [Route.levels]: attached to a nearby maneuver, or inserted as one. */
    private fun hints(route: Route): Int {
        val levels = route.levels ?: return 0
        val alt = route.levelAlt ?: return 0
        val step = route.levelStepM
        val ms = ArrayList(route.maneuvers)
        var added = 0
        val forks = setOf(ManeuverType.KEEP_LEFT, ManeuverType.KEEP_RIGHT, ManeuverType.SLIGHT_LEFT, ManeuverType.SLIGHT_RIGHT)
        fun place(at: Double, text: String, forkOnly: Boolean) {
            // Already said within 250 m? (re-annotation with another map area, or the same ramp twice)
            if (ms.any { it.levelHint == text && abs(it.along - at) < 600 }) return
            // The fork is a little before the ramp: the router's "keep left/right" there carries the hint.
            val host = ms.filter { !it.type.isArrival && it.type != ManeuverType.DEPART && it.levelHint == null && it.along in (at - 320)..(at + 60) &&
                    (!forkOnly || it.type in forks) }
                .minByOrNull { abs(it.along - (at - 80)) }
            if (host != null) { host.levelHint = text; added++; return }
            // "Stay at ground level" is only worth saying where the router itself sees a fork; an elevated road
            // merely running alongside (EDSA under its flyovers) is not a choice.
            if (forkOnly) return
            val m = Maneuver(max(0.0, at - 150), ManeuverType.CONTINUE, text, text)
            m.levelHint = text
            val idx = ms.indexOfFirst { it.along > m.along }
            if (idx < 0) ms.add(ms.size - 1, m) else ms.add(idx, m)
            added++
        }
        // A flyover is often several OSM ways with a short untagged piece between them, and the map may miss
        // a few samples: runs shorter than 10 samples (~150 m) between two equal levels are treated as that level.
        val lv2 = levels.copyOf()
        run {
            var i = 0
            while (i < lv2.size) {
                val v = lv2[i]; var j = i
                while (j < lv2.size && lv2[j] == v) j++
                if (j - i < 10 && i > 0) {
                    val before = lv2[i - 1]
                    var k2 = j; while (k2 < lv2.size && lv2[k2] == UNKNOWN) k2++
                    val after = if (k2 < lv2.size) lv2[k2] else UNKNOWN
                    if (before != UNKNOWN && (after == before || after == UNKNOWN)) for (q in i until j) lv2[q] = before
                }
                i = j
            }
        }
        var prev = UNKNOWN; var prevAt = 0
        var altRun = 0
        for (s in lv2.indices) {
            val lv = lv2[s]
            if (lv == UNKNOWN) { altRun = 0; continue }
            if (prev != UNKNOWN && lv != prev && s - prevAt <= 6) {           // a change within ~90 m of the last known sample
                val at = s * step
                // Only where there is a choice: a road at another level runs alongside near the change. A bridge
                // over a creek or a railway (also tagged bridge) has no ground alternative and gets no hint.
                var choice = false
                for (q in max(0, s - 10)..min(alt.size - 1, s + 10)) if (alt[q]) { choice = true; break }
                if (choice && prev == 0 && lv > 0) place(at, FLYOVER, forkOnly = false)
                else if (choice && prev == 0 && lv < 0) place(at, UNDERPASS, forkOnly = false)
            }
            // A road at another level starts running alongside while the route stays on the ground: the rider
            // has a choice here, and the ground one is right.
            if (lv == 0 && alt[s]) { altRun++; if (altRun == 2 && s >= 2 && !alt[s - 2]) place(s * step, GROUND, forkOnly = true) }
            else if (!alt[s]) altRun = 0
            prev = lv; prevAt = s
        }
        if (added > 0) route.maneuvers = ms
        return ms.count { it.levelHint != null }
    }
}
