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
    /** OSM lanes (0 = unknown), layer, bridge / tunnel: drawn width and what goes over what. */
    val lanes: Int = 0,
    val layer: Int = 0,
    val bridge: Boolean = false,
    val tunnel: Boolean = false,
    /** highway=pedestrian (a street for walking, drawn grey-lavender and wide like openstreetmap.org). */
    val pedestrian: Boolean = false,
) {
    val speedKmh: Double get() = if (maxKmh > 0) maxKmh.toDouble() else roadClass.defaultKmh
    /** Drawing level: bridges above ground roads, tunnels below. */
    val level: Int get() = if (bridge) maxOf(layer, 1) else if (tunnel) minOf(layer, -1) else layer

    companion object {
        /**
         * Map data road token: `highway` or `highway/lanes/flags` (flags: `b` bridge, `t` tunnel, then the
         * layer number), e.g. `primary/5/b1`. Lets old files keep working.
         */
        fun make(token: String, oneway: Int, maxKmh: Int, roundabout: Boolean, name: String, nodes: IntArray): Way {
            val p = token.split('/')
            val lanes = p.getOrNull(1)?.toIntOrNull() ?: 0
            val f = p.getOrNull(2) ?: ""
            val layer = f.trimStart('b', 't').toIntOrNull() ?: 0
            return Way(RoadClass.fromOsm(p[0]), oneway, maxKmh, roundabout, name, nodes, lanes, layer, 'b' in f, 't' in f,
                p[0] == "pedestrian")
        }

        /** The token for OSM tags (inverse of [make]). */
        fun token(highway: String, lanes: String?, layer: String?, bridge: String?, tunnel: String?): String {
            val ln = lanes?.split(';')?.firstOrNull()?.trim()?.toIntOrNull()?.coerceIn(0, 12) ?: 0
            val ly = layer?.trim()?.toIntOrNull()?.coerceIn(-5, 5) ?: 0
            val b = bridge != null && bridge != "no"
            val t = tunnel != null && tunnel != "no" && tunnel != "building_passage"
            if (ln == 0 && ly == 0 && !b && !t) return highway
            return "$highway/$ln/${if (b) "b" else ""}${if (t) "t" else ""}${if (ly != 0) ly.toString() else ""}"
        }
    }
}

/** Background shape drawn under the roads (building, park, water). Closed ring of points. */
class MapArea(val kind: Int, val lat: DoubleArray, val lon: DoubleArray) {
    companion object { const val BUILDING = 0; const val PARK = 1; const val WATER = 2; const val PLAZA = 3; const val PARKING = 4
        /** Land use (openstreetmap.org background colours), drawn under everything else. */
        const val RESIDENTIAL = 5; const val COMMERCIAL = 6; const val INDUSTRIAL = 7; const val CAMPUS = 8
        /** Woods / forest (darker green than parks). */
        const val WOOD = 9
        /** Other greens, each its own openstreetmap.org shade: grass / meadow, sports pitches, cemeteries, scrub. */
        const val GRASS = 10; const val PITCH = 11; const val CEMETERY = 12; const val SCRUB = 13 }
}

/** A drawn-only line (never routed). kind 0 = rail, 1 = light rail / metro (layer < 0 = underground),
 *  2 = river / canal, 3 = stream / drain / ditch (creeks and esteros mapped as lines). */
class MapLine(val kind: Int, val layer: Int, val lat: DoubleArray, val lon: DoubleArray)

/** Joins way pieces (node-id lists) of a multipolygon into closed rings. Pieces that never close are dropped. */
object Rings {
    fun <T> assemble(pieces: List<List<T>>): List<List<T>> {
        val left = pieces.filter { it.size >= 2 }.toMutableList()
        val out = ArrayList<List<T>>()
        while (left.isNotEmpty()) {
            val ring = ArrayList(left.removeAt(0))
            var grown = true
            while (ring.first() != ring.last() && grown) {
                grown = false
                val i = left.indexOfFirst { it.first() == ring.last() || it.last() == ring.last() }
                if (i >= 0) {
                    val p = left.removeAt(i)
                    ring.addAll((if (p.first() == ring.last()) p else p.reversed()).drop(1)); grown = true
                }
            }
            if (ring.size >= 4 && ring.first() == ring.last()) out += ring
        }
        return out
    }
}

/** A directed graph edge between two node indices along one way segment. */
class Edge(val from: Int, val to: Int, val way: Int, val length: Double)

/**
 * The offline road graph used by the simulator's router and the dash map renderer. Loaded from the
 * compact OSM fixture written by `tools/fixtures/build_fixtures.py`.
 */
class RoadNetwork(
    val nodes: List<LatLng>, val ways: List<Way>, val areas: List<MapArea> = emptyList(),
    val lines: List<MapLine> = emptyList(),
) {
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
                            ways += Way.make(head[1], head[2].toInt(), head[3].toInt(), head[4] == "1", head.getOrElse(5) { "" }, ids)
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
