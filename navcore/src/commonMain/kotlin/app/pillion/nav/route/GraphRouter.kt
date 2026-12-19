package app.pillion.nav.route

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Polyline
import app.pillion.nav.geo.XY
import app.pillion.nav.map.Edge
import app.pillion.nav.map.RoadNetwork
import kotlin.math.abs
import kotlin.math.atan2

/** Anything that can compute a route. Online providers (Valhalla, MapKit) implement this too. */
fun interface RouteProvider {
    /** @param headingDeg current travel heading, used to avoid routes that begin with a U-turn. */
    fun route(from: LatLng, to: LatLng, headingDeg: Double?): Route?
}

/**
 * Offline A* router over a [RoadNetwork], respecting one-way streets. Generates its own maneuvers
 * from junction geometry. Used by the simulator for deterministic rerouting tests; it is NOT a
 * replacement for a production routing engine (no turn restrictions, traffic, or road quality).
 */
class GraphRouter(private val net: RoadNetwork) : RouteProvider {

    override fun route(from: LatLng, to: LatLng, headingDeg: Double?): Route? {
        val start = net.nearestEdge(from) { e -> headingDeg == null || abs(Geo.angleDiff(headingDeg, edgeBearing(e))) < 100 }
            ?: net.nearestEdge(from) ?: return null
        val goal = net.nearestEdge(to) ?: return null
        val path = astar(start, goal) ?: return null
        return buildRoute(start, goal, path)
    }

    private fun edgeBearing(e: Edge): Double {
        val d = net.xy[e.to] - net.xy[e.from]
        return Geo.normalize(Geo.toDeg(atan2(d.x, d.y)))
    }

    private fun cost(e: Edge) = e.length / (net.ways[e.way].speedKmh / 3.6)

    /** Returns node sequence from start.edge.to … goal.edge.from (both may coincide). */
    private fun astar(start: RoadNetwork.EdgeSnap, goal: RoadNetwork.EdgeSnap): List<Int>? {
        val n = net.nodes.size
        val g = DoubleArray(n) { Double.MAX_VALUE }
        val prev = IntArray(n) { -1 }
        val prevWay = IntArray(n) { -1 }
        val target = goal.edge.from
        val goalXY = net.xy[target]
        val vmax = 80 / 3.6
        fun h(i: Int) = (net.xy[i] - goalXY).length() / vmax
        val heap = MinHeap()
        val s = start.edge.to
        g[s] = cost(start.edge) * (1 - start.t)
        prevWay[s] = start.edge.way
        heap.push(s, g[s] + h(s))
        while (heap.isNotEmpty()) {
            val (u, f) = heap.pop()
            if (f - h(u) > g[u] + 1e-9) continue
            if (u == target) break
            for (e in net.adjacency[u]) {
                var c = g[u] + cost(e)
                // Small turn penalty keeps routes from zig-zagging through side streets.
                if (prevWay[u] >= 0 && prevWay[u] != e.way) c += 4.0
                if (prev[u] == e.to) c += 120.0 // no U-turn on the same segment
                if (c < g[e.to]) {
                    g[e.to] = c; prev[e.to] = u; prevWay[e.to] = e.way
                    heap.push(e.to, c + h(e.to))
                }
            }
        }
        if (g[target] == Double.MAX_VALUE) return null
        val out = ArrayList<Int>()
        var cur = target
        while (cur != -1) { out += cur; if (cur == s) break; cur = prev[cur] }
        if (out.last() != s) return null
        return out.reversed()
    }

    private fun buildRoute(start: RoadNetwork.EdgeSnap, goal: RoadNetwork.EdgeSnap, path: List<Int>): Route? {
        val pts = ArrayList<LatLng>()
        val ways = ArrayList<Int>() // ways[i] = way used to arrive at pts[i+1]
        val ptNode = ArrayList<Int>() // graph node behind pts[i], or -1 for the snapped endpoints
        pts += net.projection.toLatLng(start.point); ptNode += -1
        for ((k, node) in path.withIndex()) {
            val way = if (k == 0) start.edge.way else wayBetween(path[k - 1], node)
            if (pts.last() != net.nodes[node]) { pts += net.nodes[node]; ways += way; ptNode += node }
        }
        val end = net.projection.toLatLng(goal.point)
        if (pts.last() != end) { pts += end; ways += goal.edge.way; ptNode += -1 }
        if (pts.size < 2) return null
        val poly = Polyline(pts, net.projection)

        val maneuvers = ArrayList<Maneuver>()
        val firstName = net.ways[ways.first()].name
        maneuvers += Maneuver(0.0, ManeuverType.DEPART, firstName, "Head ${compass(poly.bearingAt(0.0))}" + onto(firstName))
        // Junction maneuvers: pts[i] for 1..size-2 corresponds to path nodes.
        var inRoundabout = false
        var exits = 0
        var rbEntryAlong = 0.0
        for (i in 1 until pts.size - 1) {
            val node = ptNode[i]
            if (node < 0) continue
            val wIn = net.ways[ways[i - 1]]
            val wOut = net.ways[ways[i]]
            val turn = Geo.angleDiff(bearing(pts[i - 1], pts[i]), bearing(pts[i], pts[i + 1]))
            if (wOut.roundabout && !wIn.roundabout) {
                inRoundabout = true; exits = 0; rbEntryAlong = poly.cumulative[i]; continue
            }
            if (inRoundabout) {
                if (wOut.roundabout) { if (net.isJunction(node)) exits++; continue }
                inRoundabout = false
                val n = exits + 1
                maneuvers += Maneuver(rbEntryAlong, ManeuverType.ROUNDABOUT, wOut.name,
                    "Enter the roundabout and take the ${ordinal(n)} exit" + onto(wOut.name), roundaboutExit = n)
                continue
            }
            if (!net.isJunction(node)) continue
            val type = classify(turn)
            val nameChanged = wOut.name != wIn.name && wOut.name.isNotEmpty()
            if (type == ManeuverType.CONTINUE && !nameChanged) continue
            val text = if (type == ManeuverType.CONTINUE) "Continue" + onto(wOut.name) else type.label + onto(wOut.name)
            maneuvers += Maneuver(poly.cumulative[i], type, wOut.name, text)
        }
        maneuvers += Maneuver(poly.length, ManeuverType.ARRIVE, "", "You have arrived")
        val duration = (0 until pts.size - 1).sumOf { k ->
            (poly.cumulative[k + 1] - poly.cumulative[k]) / (net.ways[ways[k]].speedKmh / 3.6)
        }
        return Route(poly, maneuvers, duration, source = "offline-graph")
    }

    private fun wayBetween(a: Int, b: Int): Int = net.adjacency[a].firstOrNull { it.to == b }?.way ?: -1

    private fun bearing(a: LatLng, b: LatLng): Double {
        val d: XY = net.projection.toXY(b) - net.projection.toXY(a)
        return Geo.normalize(Geo.toDeg(atan2(d.x, d.y)))
    }

    companion object {
        fun classify(turn: Double): ManeuverType {
            val a = abs(turn)
            val right = turn > 0
            return when {
                a < 25 -> ManeuverType.CONTINUE
                a < 50 -> if (right) ManeuverType.SLIGHT_RIGHT else ManeuverType.SLIGHT_LEFT
                a < 135 -> if (right) ManeuverType.RIGHT else ManeuverType.LEFT
                a < 165 -> if (right) ManeuverType.SHARP_RIGHT else ManeuverType.SHARP_LEFT
                else -> if (right) ManeuverType.UTURN_RIGHT else ManeuverType.UTURN_LEFT
            }
        }

        fun compass(b: Double) = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")[
            ((Geo.normalize(b) + 22.5) / 45).toInt() % 8]

        private fun onto(name: String) = if (name.isNotEmpty()) " onto $name" else ""

        private fun ordinal(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }
    }
}

/** Minimal binary min-heap of (node, priority) — commonMain has no PriorityQueue. */
internal class MinHeap {
    private var nodes = IntArray(64)
    private var prio = DoubleArray(64)
    private var size = 0
    fun isNotEmpty() = size > 0

    fun push(node: Int, p: Double) {
        if (size == nodes.size) { nodes = nodes.copyOf(size * 2); prio = prio.copyOf(size * 2) }
        var i = size++
        nodes[i] = node; prio[i] = p
        while (i > 0) {
            val parent = (i - 1) / 2
            if (prio[parent] <= prio[i]) break
            swap(i, parent); i = parent
        }
    }

    fun pop(): Pair<Int, Double> {
        val top = nodes[0] to prio[0]
        size--
        nodes[0] = nodes[size]; prio[0] = prio[size]
        var i = 0
        while (true) {
            val l = 2 * i + 1
            val r = l + 1
            var m = i
            if (l < size && prio[l] < prio[m]) m = l
            if (r < size && prio[r] < prio[m]) m = r
            if (m == i) break
            swap(i, m); i = m
        }
        return top
    }

    private fun swap(a: Int, b: Int) {
        val n = nodes[a]; nodes[a] = nodes[b]; nodes[b] = n
        val p = prio[a]; prio[a] = prio[b]; prio[b] = p
    }
}
