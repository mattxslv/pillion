package app.pillion.nav.route

import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.Polyline

/**
 * Maneuver categories the engine and dash UI understand. Each maps to the native NaviLite
 * `TurnArrowIconType` ordinal (docs/PROTOCOL.md "Turn Arrow Icon Ordinals") so the same value can
 * drive both our rendered arrow and the dash's own icon in NEXT_TURN_DIST_UPDATE.
 */
enum class ManeuverType(val naviLiteIcon: Int, val label: String) {
    DEPART(9, "Depart"),
    CONTINUE(8, "Continue"),
    SLIGHT_LEFT(6, "Bear left"),
    SLIGHT_RIGHT(7, "Bear right"),
    KEEP_LEFT(6, "Keep left"),
    KEEP_RIGHT(7, "Keep right"),
    LEFT(34, "Turn left"),
    RIGHT(35, "Turn right"),
    SHARP_LEFT(32, "Sharp left"),
    SHARP_RIGHT(33, "Sharp right"),
    UTURN_LEFT(36, "U-turn"),
    UTURN_RIGHT(37, "U-turn"),
    EXIT_LEFT(10, "Exit left"),
    EXIT_RIGHT(11, "Exit right"),
    ROUNDABOUT(14, "Roundabout"),
    ROUNDABOUT_EXIT(14, "Exit roundabout"),
    FERRY(13, "Ferry"),
    ARRIVE(0, "Arrive"),
    ARRIVE_LEFT(1, "Arrive"),
    ARRIVE_RIGHT(2, "Arrive"),
    ;

    val isArrival get() = this == ARRIVE || this == ARRIVE_LEFT || this == ARRIVE_RIGHT
}

/**
 * A guidance point on a route.
 * @param along distance from the route start, metres.
 * @param roundaboutExit 1-based exit number when known (roundabout entries), else 0.
 */
data class Maneuver(
    val along: Double,
    val type: ManeuverType,
    val street: String,
    val instruction: String,
    val roundaboutExit: Int = 0,
) {
    /** Lanes at this turn, left to right, when the router knows them (filled in after routing). */
    var lanes: List<Lane>? = null
    /** "Take the flyover" / "Take the underpass" / "Stay at ground level" (see RouteLevels), or null. */
    var levelHint: String? = null
}

/**
 * One lane at a turn. [arrows]: OSM turn directions ("left", "slight right", "straight", "uturn", ...);
 * [use]: this lane is right for the turn.
 */
class Lane(val arrows: List<String>, val use: Boolean)

const val TRAFFIC_NORMAL = 0
const val TRAFFIC_SLOW = 1
const val TRAFFIC_JAM = 2

/** A computed route: geometry + ordered maneuvers (first = depart, last = arrival). */
class Route(
    val polyline: Polyline,
    maneuvers: List<Maneuver>,
    /** Router's duration estimate in seconds, if it gave one (used for ETA before speed data exists). */
    val durationS: Double? = null,
    val source: String = "unknown",
) {
    /** Ordered maneuvers (first = depart, last = arrival). RouteLevels may insert level hints. */
    var maneuvers: List<Maneuver> = mergeUturns(polyline, straightenTurns(polyline, maneuvers))
        internal set
    val length: Double get() = polyline.length
    val destination: LatLng get() = polyline.points.last()
    /** Metres from the destination asked for to where the route ends (the router snaps to the nearest road). */
    var snapM: Double = 0.0
    /** The router says this route uses a tolled road / an expressway (Valhalla summary has_toll / has_highway). */
    var hasToll = false
    var hasHighway = false
    /** Tolls / expressways matter for this trip: the route uses one, or the router would use one if allowed (the
     *  phone shows the "Avoid tolls / expressways" chips only then). */
    var optionsMatter = false

    /** Traffic per polyline segment (segment i runs from point i to i + 1): [TRAFFIC_NORMAL], [TRAFFIC_SLOW] or
     *  [TRAFFIC_JAM], from Google's speed readings; null = no traffic data. */
    var traffic: IntArray? = null
    /** Live traffic time from a later Google check: [liveRemainingS] seconds left from [liveFromAlong] metres
     *  along this route (the session scales it to the rider's position); [liveFromAlong] < 0 = none yet. */
    var liveFromAlong = -1.0
    var liveRemainingS = 0.0

    /** Level of the road under the route every [levelStepM] (RouteLevels.UNKNOWN where no map), or null. */
    var levels: IntArray? = null
    /** Per sample: another level runs alongside here (a ramp splitting off). */
    var levelAlt: BooleanArray? = null
    val levelStepM: Double get() = kotlin.math.max(15.0, length / 4000)
    /** Level at [along]: > 0 flyover / bridge, < 0 underpass / tunnel, 0 ground or unknown. */
    fun levelAt(along: Double): Int {
        val l = levels ?: return 0
        val i = (along / levelStepM).toInt().coerceIn(0, l.size - 1)
        val v = l[i]
        return if (v == 9) 0 else v
    }

    /** Index of the first maneuver strictly ahead of [along] (+[epsilon]); last index if none. */
    fun nextManeuverIndex(along: Double, epsilon: Double = 1.0): Int {
        val i = maneuvers.indexOfFirst { it.along > along + epsilon }
        return if (i < 0) maneuvers.lastIndex else i
    }
}

/**
 * A "turn" where the route hardly changes direction. Valhalla names maneuvers by the angle between the OSM
 * edges at the junction; at Metro Manila flyover / service-road splits that gave "Turn right" at 10°, "Make a
 * sharp right" at 3° and "Turn left" where the route drifts right (8 sample routes, 2026-12-22): the dash showed
 * a 90° / 135° arrow while the rider went straight on. Such maneuvers keep their side but become KEEP (the fork
 * arrow, "Keep right"): the rider still takes the right branch. The angle is measured on the route itself over
 * 30, 80 and 150 m each way (a slip lane that curves away after 100 m still counts as a turn).
 */
internal fun straightenTurns(pl: app.pillion.nav.geo.Polyline, ms: List<Maneuver>): List<Maneuver> {
    val lefts = setOf(ManeuverType.LEFT, ManeuverType.SHARP_LEFT, ManeuverType.SLIGHT_LEFT)
    val rights = setOf(ManeuverType.RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.SLIGHT_RIGHT)
    fun chord(a: app.pillion.nav.geo.XY, b: app.pillion.nav.geo.XY) =
        app.pillion.nav.geo.Geo.normalize(app.pillion.nav.geo.Geo.toDeg(kotlin.math.atan2(b.x - a.x, b.y - a.y)))
    return ms.map { m ->
        if (m.type !in lefts && m.type !in rights) return@map m
        if (m.along < 20 || m.along + 20 > pl.length) return@map m
        var turn = 0.0
        for (w in doubleArrayOf(30.0, 80.0, 150.0)) {
            val p0 = pl.xyAt(m.along - w); val p = pl.xyAt(m.along); val p1 = pl.xyAt(m.along + w)
            val t = app.pillion.nav.geo.Geo.angleDiff(chord(p0, p), chord(p, p1))
            if (kotlin.math.abs(t) > kotlin.math.abs(turn)) turn = t
        }
        val limit = if (m.type == ManeuverType.SLIGHT_LEFT || m.type == ManeuverType.SLIGHT_RIGHT) 12.0 else 25.0
        if (kotlin.math.abs(turn) >= limit) return@map m
        val left = m.type in lefts
        val text = m.instruction.replaceFirst(Regex("^(Turn|Make a sharp|Make a|Bear) (left|right)"), "Keep $2")
        Maneuver(m.along, if (left) ManeuverType.KEEP_LEFT else ManeuverType.KEEP_RIGHT, m.street, text, m.roundaboutExit)
            .also { it.lanes = m.lanes; it.levelHint = m.levelHint }
    }
}

/**
 * A U-turn through a slot or loop comes from the router as two turns ("Take the exit on the left", 300 m, "Turn
 * left onto EDSA"); the rider sees an exit arrow where the road bends back on itself. When two same-side turns
 * within 400 m together turn the route by 150° or more, they become one U-turn at the first one.
 */
internal fun mergeUturns(pl: app.pillion.nav.geo.Polyline, ms: List<Maneuver>): List<Maneuver> {
    if (ms.size < 3) return ms
    val lefts = setOf(ManeuverType.EXIT_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.LEFT, ManeuverType.SHARP_LEFT)
    val rights = setOf(ManeuverType.EXIT_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.RIGHT, ManeuverType.SHARP_RIGHT)
    val out = ArrayList<Maneuver>(ms.size)
    var i = 0
    while (i < ms.size) {
        val a = ms[i]; val b = ms.getOrNull(i + 1)
        // The first of the pair is the gentle peel-off into the slot (exit / keep / bear); two full turns 60 m
        // apart round a block corner are two turns, not a U-turn.
        val gentle = setOf(ManeuverType.EXIT_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.SLIGHT_LEFT,
            ManeuverType.EXIT_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.SLIGHT_RIGHT)
        if (b != null && a.type in gentle && b.along - a.along in 10.0..400.0 && a.along > 30 && b.along + 30 < pl.length &&
            ((a.type in lefts && b.type in lefts) || (a.type in rights && b.type in rights))) {
            val before = pl.bearingAt(a.along - 25); val after = pl.bearingAt(b.along + 25)
            val turn = app.pillion.nav.geo.Geo.angleDiff(before, after)          // signed, -180..180
            val left = a.type in lefts
            // ... and it comes back alongside the road it left (a long bend round a circle is not a U-turn):
            // the point after B lies within 80 m sideways of the line the route was on before A.
            val p0 = pl.xyAt(a.along - 25); val p1 = pl.xyAt(b.along + 25)
            val br = app.pillion.nav.geo.Geo.toRad(before)
            val lateral = kotlin.math.abs((p1.x - p0.x) * kotlin.math.cos(br) - (p1.y - p0.y) * kotlin.math.sin(br))
            if (lateral < 80 && kotlin.math.abs(turn) >= 150 && ((left && turn < 0) || (!left && turn > 0) || kotlin.math.abs(turn) >= 170)) {
                val m = Maneuver(b.along, if (left) ManeuverType.UTURN_LEFT else ManeuverType.UTURN_RIGHT,
                    b.street.ifEmpty { a.street }, "Make a U-turn" + (if (b.street.isNotEmpty()) " onto ${b.street}" else ""))
                m.lanes = a.lanes
                out += m; i += 2; continue
            }
        }
        out += a; i++
    }
    return out
}
