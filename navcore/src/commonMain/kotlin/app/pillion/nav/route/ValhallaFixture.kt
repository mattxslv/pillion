package app.pillion.nav.route

import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Polyline

/**
 * Parses the compact route fixture produced by `tools/fixtures/build_fixtures.py` from a Valhalla
 * response:
 * ```
 * P <lat> <lon>
 * M <beginShapeIdx> <valhallaType> <street>|<instruction>
 * ```
 */
object ValhallaFixture {
    fun parse(text: String): Route {
        val pts = ArrayList<LatLng>()
        val raw = ArrayList<Triple<Int, Int, Pair<String, String>>>()
        text.lineSequence().forEachIndexed { n, line ->
            if (line.isBlank() || line.startsWith("#")) return@forEachIndexed
            try {
                when (line[0]) {
                    'P' -> line.split(' ').let { pts += LatLng(it[1].toDouble(), it[2].toDouble()) }
                    'M' -> {
                        val head = line.substringBefore('|').split(' ', limit = 4)
                        raw += Triple(head[1].toInt(), head[2].toInt(), (head.getOrElse(3) { "" }) to line.substringAfter('|'))
                    }
                    else -> error("unknown record '${line[0]}'")
                }
            } catch (e: Exception) {
                throw IllegalArgumentException("route fixture line ${n + 1}: ${e.message}: $line", e)
            }
        }
        val poly = Polyline(pts)
        val maneuvers = raw.map { (idx, type, names) ->
            Maneuver(poly.cumulative[idx.coerceIn(0, pts.lastIndex)], mapType(type), names.first, names.second)
        }
        return Route(poly, maneuvers, source = "valhalla-fixture")
    }

    /** Valhalla `maneuver.type` → [ManeuverType]. */
    fun mapType(t: Int): ManeuverType = when (t) {
        1, 2, 3 -> ManeuverType.DEPART
        4 -> ManeuverType.ARRIVE
        5 -> ManeuverType.ARRIVE_RIGHT
        6 -> ManeuverType.ARRIVE_LEFT
        7, 8, 17, 22 -> ManeuverType.CONTINUE
        9 -> ManeuverType.SLIGHT_RIGHT
        10 -> ManeuverType.RIGHT
        11 -> ManeuverType.SHARP_RIGHT
        12 -> ManeuverType.UTURN_RIGHT
        13 -> ManeuverType.UTURN_LEFT
        14 -> ManeuverType.SHARP_LEFT
        15 -> ManeuverType.LEFT
        16 -> ManeuverType.SLIGHT_LEFT
        18, 20 -> ManeuverType.EXIT_RIGHT
        19, 21 -> ManeuverType.EXIT_LEFT
        23 -> ManeuverType.KEEP_RIGHT
        24 -> ManeuverType.KEEP_LEFT
        25 -> ManeuverType.CONTINUE // merge
        26 -> ManeuverType.ROUNDABOUT
        27 -> ManeuverType.ROUNDABOUT_EXIT
        28, 29 -> ManeuverType.FERRY
        else -> ManeuverType.CONTINUE
    }
}
