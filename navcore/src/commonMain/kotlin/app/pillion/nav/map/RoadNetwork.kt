package app.pillion.nav.map

import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.LocalProjection
import app.pillion.nav.geo.XY

/** Road class, ordered by drawing priority (low → high). */
enum class RoadClass(val defaultKmh: Double, val drawRank: Int) {
    /** Footpaths and pedestrian streets: drawn on the map, never routed. */
    PATH(5.0, -2),
    /** Service roads, alleys, driveways, tracks. */
    SERVICE(15.0, -1),
    LIVING(10.0, 0), RESIDENTIAL(25.0, 1), UNCLASSIFIED(30.0, 1), LINK(35.0, 2),
    TERTIARY(35.0, 3), SECONDARY(40.0, 4), PRIMARY(45.0, 5), TRUNK(60.0, 6), MOTORWAY(80.0, 7);

    companion object {
        fun fromOsm(highway: String): RoadClass = when {
            highway.endsWith("_link") -> LINK
            highway == "motorway" -> MOTORWAY
            highway == "trunk" -> TRUNK
            highway == "primary" -> PRIMARY
            highway == "secondary" -> SECONDARY
            highway == "tertiary" -> TERTIARY
            highway == "unclassified" -> UNCLASSIFIED
            highway == "living_street" -> LIVING
            highway == "service" || highway == "track" -> SERVICE
            highway in setOf("pedestrian", "footway", "path", "steps", "cycleway", "bridleway") -> PATH
            else -> RESIDENTIAL
        }
    }
}

/** @param oneway 1 = forward only, -1 = reverse only, 0 = both. */
class Way(
    val roadClass: RoadClass,
    val oneway: Int,
    val maxKmh: Int,
    val roundabout: Boolean,
    val name: String,
    val nodes: IntArray,
) {
    val speedKmh: Double get() = if (maxKmh > 0) maxKmh.toDouble() else roadClass.defaultKmh
}

/** Background shape drawn under the roads (building, park, water). Closed ring of points. */
class MapArea(val kind: Int, val lat: DoubleArray, val lon: DoubleArray) {
    companion object { const val BUILDING = 0; const val PARK = 1; const val WATER = 2 }
}

/** A directed graph edge between two node indices along one way segment. */
class Edge(val from: Int, val to: Int, val way: Int, val length: Double)

/**
 * The offline road graph used by the simulator's router and the dash map renderer. Loaded from the
 * compact OSM fixture written by `tools/fixtures/build_fixtures.py`.
 */
class RoadNetwork(val nodes: List<LatLng>, val ways: List<Way>, val areas: List<MapArea> = emptyList()) {
    val projection = LocalProjection(
        LatLng(nodes.sumOf { it.lat } / nodes.size, nodes.sumOf { it.lon } / nodes.size),
    )
    val xy: List<XY> = nodes.map { projection.toXY(it) }

    /** Outgoing directed edges per node. */
    val adjacency: Array<MutableList<Edge>> = Array(nodes.size) { ArrayList() }

    /** Number of distinct ways touching each node (≥2 ⇒ intersection). */
    val wayDegree = IntArray(nodes.size)

    init {
        ways.forEachIndexed { wi, w ->
            // Drawn only (no routing, no junctions): footpaths, and expressways (closed to small motorcycles in PH).
            if (w.roadClass == RoadClass.PATH || w.roadClass == RoadClass.MOTORWAY) return@forEachIndexed
            val seen = HashSet<Int>()
            for (k in 0 until w.nodes.size - 1) {
                val a = w.nodes[k]
                val b = w.nodes[k + 1]
                val len = (xy[b] - xy[a]).length()
                if (w.oneway >= 0) adjacency[a] += Edge(a, b, wi, len)
                if (w.oneway <= 0) adjacency[b] += Edge(b, a, wi, len)
            }
            for (n in w.nodes) if (seen.add(n)) wayDegree[n]++
        }
    }

    /** Graph out-degree counting both directions of travel (for "is this a junction?"). */
    fun isJunction(node: Int) = wayDegree[node] >= 2 || adjacency[node].size >= 3

    data class EdgeSnap(val edge: Edge, val t: Double, val point: XY, val distance: Double)

    /** Nearest directed edge to [p] (brute force; the fixture is a few thousand segments). */
    fun nearestEdge(p: LatLng, filter: (Edge) -> Boolean = { true }): EdgeSnap? {
        val q = projection.toXY(p)
        var best: EdgeSnap? = null
        for (list in adjacency) for (e in list) {
            if (!filter(e)) continue
            val a = xy[e.from]
            val ab = xy[e.to] - a
            val len2 = ab.dot(ab)
            val t = if (len2 == 0.0) 0.0 else ((q - a).dot(ab) / len2).coerceIn(0.0, 1.0)
            val s = a + ab * t
            val d = (q - s).length()
            if (best == null || d < best.distance) best = EdgeSnap(e, t, s, d)
        }
        return best
    }

    companion object {
        fun parse(text: String): RoadNetwork {
            val nodes = ArrayList<LatLng>()
            val ways = ArrayList<Way>()
            text.lineSequence().forEachIndexed { n, line ->
                if (line.isBlank() || line.startsWith("#")) return@forEachIndexed
                try {
                    when (line[0]) {
                        'N' -> line.split(' ').let { nodes += LatLng(it[1].toDouble(), it[2].toDouble()) }
                        'W' -> {
                            val head = line.substringBefore('|').split(' ', limit = 6)
                            val ids = line.substringAfter('|').trim().split(' ').map { it.toInt() }.toIntArray()
                            ways += Way(
                                RoadClass.fromOsm(head[1]), head[2].toInt(), head[3].toInt(),
                                head[4] == "1", head.getOrElse(5) { "" }, ids,
                            )
                        }
                        else -> error("unknown record '${line[0]}'")
                    }
                } catch (e: Exception) {
                    throw IllegalArgumentException("road fixture line ${n + 1}: ${e.message}", e)
                }
            }
            require(nodes.isNotEmpty() && ways.isNotEmpty()) { "road fixture is empty" }
            return RoadNetwork(nodes, ways)
        }
    }
}
