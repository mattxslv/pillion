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

/** A computed route: geometry + ordered maneuvers (first = depart, last = arrival). */
class Route(
    val polyline: Polyline,
    maneuvers: List<Maneuver>,
    /** Router's duration estimate in seconds, if it gave one (used for ETA before speed data exists). */
    val durationS: Double? = null,
    val source: String = "unknown",
) {
    /** Ordered maneuvers (first = depart, last = arrival). RouteLevels may insert level hints. */
    var maneuvers: List<Maneuver> = maneuvers
        internal set
    val length: Double get() = polyline.length
    val destination: LatLng get() = polyline.points.last()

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
