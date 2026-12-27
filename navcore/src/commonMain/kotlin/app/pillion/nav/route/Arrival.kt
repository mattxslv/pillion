package app.pillion.nav.route

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.geo.LocalProjection
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where the motorcycle should actually stop for a destination (docs/ARRIVAL.md): a parking entrance, a gate, a
 * driveway, or the right road beside the place, instead of whatever road happens to be nearest the centre of a
 * big property. Pure logic, no network: [Arrival.plan] ranks the candidates, [Arrival.valhallaLocation] turns
 * the chosen one into a Valhalla location, [Arrival.check] grades the route Valhalla returned (snap distance
 * measured from the ARRIVAL point, the road it ended on, side of street, U-turn at the end).
 */

/**
 * A mapped feature that may serve as the arrival point (landmark pack / OSM). [type] is one of
 * `entrance | parking_entrance | parking | gate | service_road_end | driveway`; [tags] are the raw OSM tags
 * (access, motorcycle, motor_vehicle, vehicle, foot, service, highway, barrier, entrance, amenity, parking, name).
 */
data class ArrivalFeature(
    val lat: Double,
    val lon: Double,
    val type: String,
    val tags: Map<String, String> = emptyMap(),
    val label: String = "",
    val id: String = "",
    /** Name of the public road the feature joins, when the pack knows it ("Governor's Drive"). */
    val road: String = "",
)

/** The rider's own saved arrival point for this place (personal DB). */
data class PersonalArrival(val lat: Double, val lon: Double, val label: String = "", val verified: Boolean = true)

data class ArrivalInput(
    /** The place's position (the selected candidate). */
    val place: LatLng,
    val placeName: String = "",
    /** Property outline as outer rings (lat/lon); empty when unknown. */
    val property: List<List<LatLng>> = emptyList(),
    val features: List<ArrivalFeature> = emptyList(),
    val personal: PersonalArrival? = null,
    /** A point the rider set by hand for this request (`setArrival`); it overrides everything else. */
    val manual: LatLng? = null,
    /** Street the place is on, for the roadside description. */
    val street: String = "",
)

/** Arrival types of the contract (docs/DESTINATION_MODEL.md `arrival.type`), best first. */
enum class ArrivalType(val json: String, val rank: Int, val baseConfidence: Double) {
    MANUAL("manual", 0, 0.9),
    PERSONAL("personal", 1, 0.95),
    MOTO_PARKING_ENTRANCE("moto_parking_entrance", 2, 0.85),
    PARKING_ENTRANCE("parking_entrance", 2, 0.8),
    VEHICLE_ENTRANCE("vehicle_entrance", 3, 0.75),
    DRIVEWAY("driveway", 4, 0.65),
    ROADSIDE("roadside", 5, 0.6),
}

data class ArrivalCandidate(
    val lat: Double,
    val lon: Double,
    val type: ArrivalType,
    val description: String,
    /** 0..1 before the route is known; [Arrival.check] lowers it from the route's end. */
    val confidence: Double,
    val id: String = "",
    /** Order inside a type (lower first): a mapped entrance before a parking area's centre, etc. */
    val sub: Int = 0,
    /** Metres from the place point. */
    val fromPlaceM: Double = 0.0,
    /** For a roadside arrival: the point the rider wants to be beside (Valhalla display_lat/lon). */
    val display: LatLng? = null,
    val feature: ArrivalFeature? = null,
) {
    val point: LatLng get() = LatLng(lat, lon)
}

data class ArrivalPlan(
    val chosen: ArrivalCandidate,
    /** All usable candidates, best first (chosen = first). */
    val candidates: List<ArrivalCandidate>,
    /** Features that were not usable, with the reason (private, foot only, delivery, ...). */
    val rejected: List<Pair<ArrivalFeature, String>>,
    /** Property outline area in m² (0 without an outline). */
    val propertyAreaM2: Double,
)

/** Snap tiers (docs/ARRIVAL.md, calibrated with tools/route/arrival_eval.js). */
enum class SnapTier { OK, INSPECT, CONFIRM, MANUAL }

/** The road a route ended on, from Valhalla /locate (verbose) at the route's end. */
data class SnappedEdge(
    /** Valhalla classification: motorway, trunk, primary, secondary, tertiary, unclassified, residential, service_other. */
    val roadClass: String,
    /** Valhalla use: road, service_road, driveway, parking_aisle, ramp, footway, ... */
    val use: String = "road",
    val motorcycleAccess: Boolean = true,
    val bridge: Boolean = false,
    val tunnel: Boolean = false,
    val link: Boolean = false,
    val destinationOnly: Boolean = false,
    val names: List<String> = emptyList(),
)

/** What the route looks like at its end. */
data class RouteEnd(
    /** Metres from the arrival point asked for to where the route ends. */
    val snapM: Double,
    /** "right" / "left" from Valhalla's arrival maneuver (destination on the right/left), null = straight ahead. */
    val side: String? = null,
    /** Metres before the end of the last U-turn of the route, null if it has none. */
    val uturnBeforeEndM: Double? = null,
    val edge: SnappedEdge? = null,
)

data class ArrivalReason(val code: String, val text: String)

data class ArrivalCheck(
    val tier: SnapTier,
    val confidence: Double,
    val reasons: List<ArrivalReason>,
    /** The rider must confirm the arrival before routing (tier CONFIRM/MANUAL or a road the bike may not use). */
    val needsConfirmation: Boolean,
)

object Arrival {
    /** Snap tier limits in metres (OK below the first, MANUAL from the last). */
    var tierLimitsM = doubleArrayOf(25.0, 75.0, 150.0)
    /** A feature counts for a property when inside its outline or this close to it. */
    const val NEAR_PROPERTY_M = 40.0
    /** Without an outline, features this close to the place point count. */
    const val NEAR_PLACE_M = 80.0
    /** A U-turn this close to the end means the route probably arrives on the far carriageway. */
    const val UTURN_NEAR_END_M = 300.0

    private val DENY = setOf("no", "private", "delivery", "agricultural", "forestry", "emergency", "military", "permit", "staff")
    private val FOOT_HIGHWAYS = setOf("footway", "path", "pedestrian", "steps", "cycleway", "bridleway", "corridor", "elevator")
    private val BLOCKING_BARRIERS = setOf("bollard", "kissing_gate", "turnstile", "full-height_turnstile", "jersey_barrier",
        "chain", "barrier_board", "block", "stile", "cycle_barrier", "log", "planter", "fence", "wall")
    private val BAD_SERVICE = setOf("emergency_access", "loading", "loading_dock", "delivery")
    private val BAD_ENTRANCE = setOf("service", "emergency", "exit", "staircase", "fire_exit")
    private val BAD_WORDS = Regex("""\b(delivery|deliveries|loading|receiving|staff|employees?|personnel|emergency|service entrance|exit only|fire exit)\b""",
        RegexOption.IGNORE_CASE)
    private val YES = setOf("yes", "designated", "permissive", "destination", "customers", "public")

    /** The access value that applies to a motorcycle: the most specific tag present wins. */
    fun motorcycleAccess(tags: Map<String, String>): String? =
        listOf("motorcycle", "motor_vehicle", "vehicle", "access").firstNotNullOfOrNull { tags[it]?.trim()?.lowercase()?.substringBefore(';') }

    /** Why [f] cannot be the arrival point of a motorcycle, or null when it can. */
    fun rejectReason(f: ArrivalFeature): String? {
        val t = f.tags
        val acc = motorcycleAccess(t)
        if (acc != null && acc in DENY) {
            val key = listOf("motorcycle", "motor_vehicle", "vehicle", "access").first { t[it] != null }
            return "$key=$acc"
        }
        val vehicleYes = listOf("motorcycle", "motor_vehicle", "vehicle").any { t[it]?.lowercase() in YES }
        val hw = t["highway"]?.lowercase()
        if (hw in FOOT_HIGHWAYS && !vehicleYes) return "foot only (highway=$hw)"
        if (t["access"]?.lowercase() in DENY && t["foot"]?.lowercase() in YES && !vehicleYes) return "foot only"
        t["service"]?.lowercase()?.let { if (it in BAD_SERVICE) return "service=$it" }
        t["entrance"]?.lowercase()?.let { if (it in BAD_ENTRANCE) return "entrance=$it" }
        val words = listOf(f.label, t["name"] ?: "").joinToString(" ")
        BAD_WORDS.find(words)?.let { return "delivery/staff/emergency entrance (\"${it.value}\")" }
        val barrier = t["barrier"]?.lowercase()
        if (barrier != null && barrier != "entrance") {
            if (barrier in BLOCKING_BARRIERS && t["motorcycle"]?.lowercase() !in YES) return "barrier=$barrier blocks motorcycles"
            if (acc == null && !vehicleYes) return "barrier=$barrier without access tags"
        }
        return null
    }

    private fun vehicleEvidence(t: Map<String, String>) =
        listOf("motorcycle", "motor_vehicle", "vehicle").any { t[it]?.lowercase() in YES } ||
            t["entrance"]?.lowercase() == "garage" || t["highway"] != null

    private fun motoEvidence(t: Map<String, String>) =
        t["amenity"] == "motorcycle_parking" || t["motorcycle"]?.lowercase() in setOf("yes", "designated", "permissive")

    /** Point-in-polygon over the outer rings. */
    fun inside(rings: List<List<LatLng>>, p: LatLng): Boolean {
        var hit = false
        for (r in rings) {
            var j = r.size - 1
            for (i in r.indices) {
                val a = r[i]; val b = r[j]
                if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) hit = !hit
                j = i
            }
        }
        return hit
    }

    /** Metres from [p] to the outline (0 inside). */
    fun distanceToProperty(rings: List<List<LatLng>>, p: LatLng): Double {
        if (rings.isEmpty()) return Double.MAX_VALUE
        if (inside(rings, p)) return 0.0
        val pr = LocalProjection(p)
        var best = Double.MAX_VALUE
        for (r in rings) for (i in 0 until r.size - 1) {
            val a = pr.toXY(r[i]); val b = pr.toXY(r[i + 1])
            val d = b - a
            val l = d.dot(d)
            val u = if (l == 0.0) 0.0 else (-(a.dot(d)) / l).coerceIn(0.0, 1.0)
            best = min(best, (a + d * u).length())
        }
        return best
    }

    fun areaM2(rings: List<List<LatLng>>): Double {
        val r = rings.firstOrNull() ?: return 0.0
        if (r.size < 3) return 0.0
        val pr = LocalProjection(r[0])
        var s = 0.0
        for (i in r.indices) { val a = pr.toXY(r[i]); val b = pr.toXY(r[(i + 1) % r.size]); s += a.x * b.y - b.x * a.y }
        return kotlin.math.abs(s) / 2
    }

    private fun on(road: String) = if (road.isBlank()) "" else " on ${road.trim()}"
    private fun named(label: String) = if (label.isBlank()) "" else " (${label.trim()})"

    /** Ranked arrival candidates for [input]; always at least the roadside point of the place. */
    fun plan(input: ArrivalInput): ArrivalPlan {
        val out = ArrayList<ArrivalCandidate>()
        val rejected = ArrayList<Pair<ArrivalFeature, String>>()
        val place = input.place
        val hasProperty = input.property.isNotEmpty() && input.property[0].size >= 3
        val area = if (hasProperty) areaM2(input.property) else 0.0
        input.manual?.let { out += ArrivalCandidate(it.lat, it.lon, ArrivalType.MANUAL, "Your pin", ArrivalType.MANUAL.baseConfidence,
            id = "manual", fromPlaceM = Geo.distance(place, it)) }
        input.personal?.let { p ->
            val c = if (p.verified) ArrivalType.PERSONAL.baseConfidence else 0.75
            out += ArrivalCandidate(p.lat, p.lon, ArrivalType.PERSONAL, p.label.ifBlank { "Your saved arrival point" }, c,
                id = "personal", sub = if (p.verified) 0 else 1, fromPlaceM = Geo.distance(place, LatLng(p.lat, p.lon)))
        }
        // Outside a known outline a feature may belong to the neighbour: a little less sure.
        val near = if (hasProperty) 1.0 else 0.9
        for (f in input.features) {
            val p = LatLng(f.lat, f.lon)
            val d = Geo.distance(place, p)
            val belongs = if (hasProperty) distanceToProperty(input.property, p) <= NEAR_PROPERTY_M else d <= NEAR_PLACE_M
            if (!belongs) continue
            val why = rejectReason(f)
            if (why != null) { rejected += f to why; continue }
            val t = f.tags
            val label = f.label.ifBlank { t["name"] ?: "" }
            val road = f.road
            fun cand(type: ArrivalType, desc: String, sub: Int = 0, display: LatLng? = null, conf: Double = type.baseConfidence) =
                ArrivalCandidate(f.lat, f.lon, type, desc, conf * near, f.id, sub, d, display, f)
            when (f.type) {
                "parking", "parking_entrance" -> {
                    val isEntrance = f.type == "parking_entrance" || t["amenity"] == "parking_entrance"
                    val what = if (isEntrance) "entrance" else ""
                    if (motoEvidence(t)) out += cand(ArrivalType.MOTO_PARKING_ENTRANCE,
                        "Motorcycle parking${if (what.isEmpty()) "" else " $what"}${named(label)}${on(road)}", if (isEntrance) 0 else 1)
                    else out += cand(ArrivalType.PARKING_ENTRANCE,
                        "Parking${if (what.isEmpty()) "" else " $what"}${named(label)}${on(road)}", if (isEntrance) 0 else 1,
                        conf = if (isEntrance) ArrivalType.PARKING_ENTRANCE.baseConfidence else 0.7)
                }
                "gate" -> out += cand(ArrivalType.VEHICLE_ENTRANCE, "Vehicle entrance${named(label)}${on(road)}", 0)
                "entrance" ->
                    if (vehicleEvidence(t)) out += cand(ArrivalType.VEHICLE_ENTRANCE, "Vehicle entrance${named(label)}${on(road)}", 1)
                    // A pedestrian entrance: stop on the road beside it.
                    else out += cand(ArrivalType.ROADSIDE,
                        if (t["entrance"] == "main") "Roadside by the main entrance${named(label)}" else "Roadside by an entrance${named(label)}",
                        if (t["entrance"] == "main") 0 else 1, display = p, conf = 0.65)
                "service_road_end", "driveway" -> {
                    val via = t["name"]?.takeIf { it.isNotBlank() }
                    out += cand(ArrivalType.DRIVEWAY,
                        if (via != null) "Entrance road $via" else "Driveway into ${input.placeName.ifBlank { "the property" }}${on(road)}",
                        if (f.type == "driveway" || t["highway"] == "service") 0 else 1)
                }
                else -> rejected += f to "unknown feature type ${f.type}"
            }
        }
        // The place itself: Valhalla stops on the road beside it (display point = the place).
        val bigProperty = area > 20_000
        out += ArrivalCandidate(place.lat, place.lon, ArrivalType.ROADSIDE,
            when {
                input.street.isNotBlank() -> "Roadside on ${input.street.trim()}"
                input.placeName.isNotBlank() -> "Nearest road to ${input.placeName.trim()}"
                else -> "Nearest road"
            },
            // The centre of a big property says little about where its gate is.
            if (bigProperty) 0.45 else ArrivalType.ROADSIDE.baseConfidence, id = "place", sub = 2, display = place)
        val sorted = out.sortedWith(compareBy<ArrivalCandidate>({ it.type.rank }, { it.type.ordinal }, { it.sub },
            { (it.fromPlaceM * 10).roundToInt() }, { it.id }))
        return ArrivalPlan(sorted.first(), sorted, rejected, area)
    }

    private fun num(d: Double) = ((d * 1e6).roundToInt() / 1e6).toString()

    /**
     * Valhalla location JSON for [c] (verified on valhalla1.openstreetmap.de, docs/ARRIVAL.md). A roadside
     * arrival sends the place as display point (side of street) and keeps the route off tunnels / bridges /
     * ramps above or below the place ([roadsideFilter]); a mapped entrance is routed to as is.
     * [preferSameSide]: ask Valhalla to arrive with the place on the right (drives on the right).
     */
    fun valhallaLocation(c: ArrivalCandidate, preferSameSide: Boolean = false, roadsideFilter: Boolean = true): String {
        val sb = StringBuilder("""{"lat":${num(c.lat)},"lon":${num(c.lon)}""")
        if (c.type == ArrivalType.ROADSIDE) {
            val d = c.display ?: c.point
            sb.append(""","display_lat":${num(d.lat)},"display_lon":${num(d.lon)}""")
            if (preferSameSide) sb.append(""","preferred_side":"same"""")
            if (roadsideFilter) sb.append(""","search_filter":{"exclude_tunnel":true,"exclude_bridge":true,"exclude_ramp":true}""")
        }
        return sb.append('}').toString()
    }

    fun tier(snapM: Double): SnapTier = when {
        snapM < tierLimitsM[0] -> SnapTier.OK
        snapM < tierLimitsM[1] -> SnapTier.INSPECT
        snapM < tierLimitsM[2] -> SnapTier.CONFIRM
        else -> SnapTier.MANUAL
    }

    /** End of a [Route] as [RouteEnd]: side from the arrival maneuver, last U-turn, snap from [arrival]. */
    fun routeEnd(route: Route, arrival: LatLng, edge: SnappedEdge? = null): RouteEnd {
        val last = route.maneuvers.lastOrNull()?.type
        val side = when (last) { ManeuverType.ARRIVE_RIGHT -> "right"; ManeuverType.ARRIVE_LEFT -> "left"; else -> null }
        val u = route.maneuvers.lastOrNull { it.type == ManeuverType.UTURN_LEFT || it.type == ManeuverType.UTURN_RIGHT }
        return RouteEnd(Geo.distance(arrival, route.destination), side, u?.let { max(0.0, route.length - it.along) }, edge)
    }

    private fun dist(m: Double) = if (m >= 1000) "${(m / 100).roundToInt() / 10.0} km" else "${m.roundToInt()} m"

    /** Grades the route's end for the chosen arrival [c]. */
    fun check(c: ArrivalCandidate, end: RouteEnd): ArrivalCheck {
        var tier = tier(end.snapM)
        var conf = c.confidence
        var confirm = false
        val reasons = ArrayList<ArrivalReason>()
        fun atLeast(t: SnapTier) { if (t.ordinal > tier.ordinal) tier = t }
        when (tier) {
            SnapTier.OK -> {}
            SnapTier.INSPECT -> conf *= 0.8
            SnapTier.CONFIRM -> { conf = min(conf, 0.45); confirm = true
                reasons += ArrivalReason("snap_far", "The route ends ${dist(end.snapM)} from the arrival point: check it is the right road.") }
            SnapTier.MANUAL -> { conf = min(conf, 0.2); confirm = true
                reasons += ArrivalReason("snap_far", "No road the bike can use within ${dist(end.snapM)} of the arrival point: set the arrival by hand or pick another entrance.") }
        }
        val e = end.edge
        val onRoadType = c.type == ArrivalType.ROADSIDE
        if (e != null) {
            if (!e.motorcycleAccess) { conf = min(conf, 0.2); confirm = true; atLeast(SnapTier.CONFIRM)
                reasons += ArrivalReason("arrival_uncertain", "The route ends on a road closed to motorcycles.") }
            if (e.roadClass == "motorway" || (e.link && e.roadClass in setOf("motorway", "trunk"))) {
                conf = min(conf, 0.3); confirm = true; atLeast(SnapTier.CONFIRM)
                reasons += ArrivalReason("arrival_uncertain", "The route ends on an expressway or its ramp (closed to motorcycles under 400 cc).")
            }
            if (onRoadType && (e.bridge || e.tunnel)) { conf = min(conf, 0.4); atLeast(SnapTier.INSPECT)
                reasons += ArrivalReason("arrival_uncertain", "The route ends on a ${if (e.bridge) "bridge or flyover" else "tunnel or underpass"}, not at the place's level.") }
            // Valhalla marks most driveways / parking aisles destination_only (8/8 and 5/5 on the 2026-12-27 set) and 11 of
            // 50 well-snapped shop destinations ended on one: only a small confidence cut, no warning (docs/ARRIVAL.md).
            if (onRoadType && e.destinationOnly && e.use in setOf("service_road", "driveway", "parking_aisle")) conf *= 0.9
        }
        val u = end.uturnBeforeEndM
        if (u != null && u <= UTURN_NEAR_END_M) { conf *= 0.75; atLeast(SnapTier.INSPECT)
            reasons += ArrivalReason("arrival_uncertain", "The route makes a U-turn ${dist(u)} before arriving: the place may be across a divided road.") }
        else if (end.side == "left") conf *= 0.95
        return ArrivalCheck(tier, (conf * 100).roundToInt() / 100.0, reasons, confirm)
    }

    private fun esc(s: String): String {
        val sb = StringBuilder("\"")
        for (ch in s) when {
            ch == '"' -> sb.append("\\\""); ch == '\\' -> sb.append("\\\\"); ch == '\n' -> sb.append("\\n")
            ch < ' ' -> sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            else -> sb.append(ch)
        }
        return sb.append('"').toString()
    }

    /** The contract's `arrival` object (docs/DESTINATION_MODEL.md) for [plan], after [check] when the route is known. */
    fun toJson(plan: ArrivalPlan, check: ArrivalCheck? = null, snapM: Double? = null): String {
        val c = plan.chosen
        val ents = plan.candidates.filter { it.feature != null }.joinToString(",") { e ->
            val acc = e.feature?.let { motorcycleAccess(it.tags) } ?: "yes"
            """{"id":${esc(e.id)},"lat":${num(e.lat)},"lon":${num(e.lon)},"type":${esc(e.type.json)},"label":${esc(e.description)},"access":${esc(acc)}}"""
        }
        val snap = snapM?.let { it.roundToInt().toString() } ?: "null"
        val conf = check?.confidence ?: c.confidence
        return """{"lat":${num(c.lat)},"lon":${num(c.lon)},"type":${esc(c.type.json)},"description":${esc(c.description)},""" +
            """"snapM":$snap,"confidence":$conf,"entrances":[$ents]}"""
    }
}
