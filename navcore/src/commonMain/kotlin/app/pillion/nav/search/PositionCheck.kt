package app.pillion.nav.search

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import kotlin.math.roundToInt

/** Where a point lies administratively (provided by the geocode layer: admin point-in-polygon). */
data class AdminHit(val city: String?, val province: String?, val barangay: String? = null)

/**
 * A candidate position for a destination, from any source. [source]: overture, osm, nominatim, photon,
 * wikidata, personal; [upstream]: meta, foursquare, microsoft, alltheplaces, osm (see DESTINATION_MODEL.md).
 * [claimedCity]/[claimedProvince]: the town/province the listing or the share states (free text is fine:
 * "Dasmariñas City, Cavite").
 */
data class PoiCandidate(
    val name: String,
    val lat: Double,
    val lon: Double,
    val source: String,
    val upstream: String? = null,
    val category: String? = null,
    val brand: String? = null,
    val wikidata: String? = null,
    val claimedCity: String? = null,
    val claimedProvince: String? = null,
    val id: String? = null,
) {
    val pos: LatLng get() = LatLng(lat, lon)
}

enum class Severity { INFO, WARN, BAD }

/**
 * One piece of position evidence. [kind] (stable codes):
 *  inside_property, near_property, outside_property, far_from_landmark, landmark_point_agrees,
 *  landmark_ambiguous, no_landmark, chain_name, wikidata_agrees, wikidata_disagrees, outside_admin, branch_name_conflict,
 *  stacked_coordinates, admin_centroid, duplicate_branch.
 * Mapping to destinationInfo reason codes: outside_property / far_from_landmark / wikidata_disagrees ->
 * position_conflict; outside_admin -> outside_admin; admin_centroid and stacked_coordinates -> admin_centroid;
 * branch_name_conflict / duplicate_branch -> branch_conflict.
 */
data class Evidence(val kind: String, val severity: Severity, val distanceM: Double?, val text: String)

/** The matched property, in destinationInfo's candidate.property shape. */
data class PropertyRef(val osm: String, val name: String, val category: String, val inside: Boolean, val distanceM: Double)

/**
 * A better position from a uniquely identified landmark: its representative point (inside the outline).
 * Never an average; the caller shows it as an alternative / asks for confirmation, it never overwrites silently.
 */
data class ProposedPosition(val lat: Double, val lon: Double, val property: String, val name: String, val text: String)

/** Category family of a place -> how far its listed point may be from the real thing. */
enum class PositionFamily(val toleranceM: Double?) {
    /** A shop, restaurant, office: one door. */
    POINT(75.0),
    /** Mall, campus, hospital, airport, market, park: inside the outline or this close to it. */
    PROPERTY(150.0),
    /** A town, district, barangay, street: no position tolerance. */
    AREA(null),
}

class PositionReport(
    val evidence: List<Evidence>,
    val family: PositionFamily,
    /** Landmarks that are the candidate (SAME/WIKIDATA) or that it names as premises (NAMED_INSIDE). */
    val matches: List<LandmarkMatch.Hit>,
    /** The single property the candidate was checked against, or null (none / ambiguous). */
    val property: PropertyRef?,
    val proposed: ProposedPosition?,
) {
    val worst: Severity get() = evidence.maxOfOrNull { it.severity } ?: Severity.INFO
    fun has(kind: String) = evidence.any { it.kind == kind }
    override fun toString() = "PositionReport(${family}, property=$property, proposed=$proposed, evidence=$evidence)"
}

/**
 * Position sanity checks for a candidate (pure; the caller supplies the landmarks near the candidate and around
 * the stated town, the suspect-coordinate table and an admin locator).
 */
object PositionCheck {
    /** Point-landmark (an OSM node / Wikidata point) agreement radius for a property without an outline. */
    const val PROPERTY_POINT_M = 250.0
    /** Same-name listings this far apart are flagged as duplicate / outdated branches. */
    const val DUPLICATE_M = 1000.0
    /** Wikidata coordinates this far from the OSM outline are reported. */
    const val WIKIDATA_FAR_M = 500.0
    /** Within this of a suspect coordinate = on it. */
    const val SUSPECT_M = 3.0

    private val PROPERTY_WORDS = setOf("mall", "shopping", "university", "college", "school", "hospital", "airport",
        "market", "campus", "park", "theme", "terminal", "station", "medical_center", "supermarket", "department")
    private val AREA_WORDS = setOf("city", "town", "village", "barangay", "district", "suburb", "neighbourhood",
        "neighborhood", "province", "region", "municipality", "street", "road", "area", "locality", "island")

    /** Family from a category string (Overture basic_category / taxonomy, OSM category, Nominatim type). */
    fun family(category: String?, landmark: Landmark? = null): PositionFamily {
        val c = (category ?: "").lowercase()
        val ws = c.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.toSet()
        if (ws.any { it in AREA_WORDS } && ws.none { it in PROPERTY_WORDS } && !c.contains("hall")) return PositionFamily.AREA
        if (ws.any { it in PROPERTY_WORDS } || c == "shopping_mall" || c == "college_university") return PositionFamily.PROPERTY
        if (c.isEmpty() && landmark != null && landmark.category in LandmarkMatch.PROPERTY_CATS) return PositionFamily.PROPERTY
        return PositionFamily.POINT
    }

    private fun m(d: Double) = if (d >= 1000) "${(d / 100).roundToInt() / 10.0} km" else "${d.roundToInt()} m"

    /** Do two free-text admin names agree ("Dasmariñas City, Cavite" vs "Dasmariñas")? */
    fun adminAgrees(a: String?, b: String?): Boolean? {
        val x = LandmarkMatch.adminWords(a); val y = LandmarkMatch.adminWords(b)
        if (x.isEmpty() || y.isEmpty()) return null
        return x.containsAll(y) || y.containsAll(x)
    }

    private fun nameHasAdmin(name: String, admin: String?): Boolean {
        val w = LandmarkMatch.adminWords(admin)
        return w.isNotEmpty() && PlaceText.words(name).containsAll(w)
    }

    /**
     * Check [c] against [landmarks] (those near it and near its stated town), [suspects] (stacked pins / town
     * points around it), [adminAt] (null = no admin data) and [others] (the other candidates of the same request).
     */
    fun check(
        c: PoiCandidate,
        landmarks: List<Landmark>,
        suspects: List<SuspectPoint> = emptyList(),
        adminAt: ((Double, Double) -> AdminHit?)? = null,
        others: List<PoiCandidate> = emptyList(),
        population: List<Landmark> = landmarks,
    ): PositionReport {
        val ev = ArrayList<Evidence>()
        val p = c.pos
        val admin = LandmarkMatch.adminWords(c.claimedCity, c.claimedProvince)
        val hits = LandmarkMatch.identify(c.name, c.brand, c.wikidata, landmarks, admin)
            .let { hs -> dedupe(hs) }
        val ident = hits.filter { it.relation != LandmarkMatch.Relation.NAMED_INSIDE }
        val premises = hits.filter { it.relation == LandmarkMatch.Relation.NAMED_INSIDE }
        val family = if (ident.isNotEmpty() && c.category.isNullOrEmpty()) family(null, ident[0].landmark) else family(c.category)

        var property: PropertyRef? = null
        var proposed: ProposedPosition? = null
        // Identity first (the candidate IS the landmark), else premises (the candidate is inside it).
        val osmIdent = ident.filter { it.landmark.source == "osm" }
        val use = when {
            osmIdent.isNotEmpty() -> osmIdent
            ident.isNotEmpty() -> ident
            else -> premises
        }
        val inPremises = use === premises
        val tol = if (inPremises) PositionFamily.POINT.toleranceM!! else (family.toleranceM ?: PositionFamily.PROPERTY.toleranceM!!)
        if (use.isEmpty()) {
            ev += Evidence("no_landmark", Severity.INFO, null, "No open-data landmark matches \"${c.name}\"")
        } else {
            val distinct = use.map { it.landmark }
            if (distinct.size > 1) {
                val near = distinct.minByOrNull { it.distanceM(p) }!!
                ev += Evidence("landmark_ambiguous", Severity.INFO, near.distanceM(p),
                    "${distinct.size} landmarks match \"${c.name}\" (${distinct.take(3).joinToString { it.name }}); none chosen")
                if (near.distanceM(p) <= tol || near.contains(p)) {
                    property = PropertyRef(near.ref, near.name, near.category, near.contains(p), near.distanceM(p))
                }
            } else {
                val lm = distinct[0]
                val d = lm.distanceM(p)
                val inside = lm.contains(p)
                property = PropertyRef(lm.ref, lm.name, lm.category, inside, d)
                val what = if (inPremises) "the property it names (${lm.name})" else lm.name
                when {
                    lm.hasOutline && inside ->
                        ev += Evidence("inside_property", Severity.INFO, 0.0, "Inside the outline of $what")
                    lm.hasOutline && d <= tol ->
                        ev += Evidence("near_property", Severity.INFO, d, "${m(d)} from the outline of $what")
                    !lm.hasOutline && d <= (if (inPremises || family == PositionFamily.POINT) tol else PROPERTY_POINT_M) ->
                        ev += Evidence("landmark_point_agrees", Severity.INFO, d, "${m(d)} from ${lm.source.uppercase()}'s point for $what")
                    family == PositionFamily.AREA && !inPremises -> {}
                    else -> {
                        val kind = if (lm.hasOutline) "outside_property" else "far_from_landmark"
                        val sev = if (lm.source == "osm") Severity.BAD else Severity.WARN
                        val src = c.source.replaceFirstChar { it.uppercase() }
                        ev += Evidence(kind, sev, d, if (lm.hasOutline) "$src puts it ${m(d)} outside the outline of $what"
                                                      else "$src puts it ${m(d)} from ${lm.source.uppercase()}'s point for $what")
                        // Proposal only from an OSM element (outline: its inside point; node: the node).
                        // A chain name (the bare brand, or the same name on 2+ landmarks of [population]) may be
                        // another branch: no proposal ("Robinsons Supermarket" 27 km away is not this one).
                        val sq = PlaceText.squash(lm.name)
                        val chain = (lm.brand.isNotEmpty() && PlaceText.squash(lm.brand) == sq) ||
                            population.count { it.id != lm.id && it.squashed == sq } > 0
                        if (chain) ev += Evidence("chain_name", Severity.INFO, null, "\"${lm.name}\" is a chain name: no position proposed")
                        if (lm.source == "osm" && !chain) proposed = ProposedPosition(lm.rep.lat, lm.rep.lon, lm.ref, lm.name,
                            if (lm.hasOutline) "Inside the outline of ${lm.name} (OpenStreetMap)" else "${lm.name} (OpenStreetMap point)")
                    }
                }
                // Wikidata's coordinate as a second opinion (weak: often copied, see wikidataRef).
                val wd = lm.wikidataPos
                if (wd != null && lm.source == "osm") {
                    val dw = lm.distanceM(wd)
                    if (dw > WIKIDATA_FAR_M) ev += Evidence("wikidata_disagrees", Severity.INFO, dw,
                        "Wikidata's coordinate is ${m(dw)} from the OpenStreetMap outline (ref: ${lm.wikidataRef.ifEmpty { "none" }})")
                    else {
                        val dc = Geo.distance(wd, p)
                        ev += Evidence(if (dc <= tol + 100) "wikidata_agrees" else "wikidata_disagrees", Severity.INFO, dc,
                            "Wikidata's coordinate is ${m(dc)} from this point")
                    }
                }
            }
        }

        // Admin area
        val hit = adminAt?.invoke(c.lat, c.lon)
        if (hit != null) {
            val claimed = c.claimedCity ?: c.claimedProvince
            val actual = if (c.claimedCity != null) hit.city else hit.province
            val agree = adminAgrees(claimed, actual)
            if (agree == false) {
                val nameAgrees = nameHasAdmin(c.name, claimed)
                ev += Evidence("outside_admin", if (nameAgrees) Severity.BAD else Severity.WARN, null,
                    "Listed in $claimed but the point is in $actual" + if (nameAgrees) " (the name says $claimed too)" else "")
                if (!nameAgrees && nameHasAdmin(c.name, actual))
                    ev += Evidence("branch_name_conflict", Severity.WARN, null, "The name says ${actual}, the listing says $claimed")
            }
            if (c.claimedProvince != null && c.claimedCity != null && adminAgrees(c.claimedProvince, hit.province) == false)
                ev += Evidence("outside_admin", Severity.BAD, null, "Listed in province ${c.claimedProvince} but the point is in ${hit.province}")
        }

        // Suspect coordinates
        val insideOwn = property?.inside == true
        // Nearby rows at slightly different 1e-6 points describe one pile: report the biggest of each kind.
        val onPoint = suspects.filter { Geo.distance(it.pos, p) <= SUSPECT_M }
        val biggest = onPoint.groupBy { it.kind }.values.map { g -> g.maxByOrNull { it.count }!! }
        for (s in biggest) {
            val d = Geo.distance(s.pos, p)
            when (s.kind) {
                "stack" -> ev += Evidence("stacked_coordinates", if (insideOwn) Severity.INFO else Severity.WARN, d,
                    "${s.count} differently named places share exactly this point (${s.label})")
                "placeholder" -> ev += Evidence("admin_centroid", if (insideOwn) Severity.INFO else Severity.WARN, d,
                    "${s.count} unrelated places (${s.label.substringBefore(':')}) share exactly this point: a placeholder position")
                "place" -> ev += Evidence("admin_centroid", Severity.INFO, d,
                    "On the town's own map point (${s.label})")
            }
        }
        if (ev.count { it.kind == "admin_centroid" } > 1) {      // placeholder + town node at one point: report once
            val keep = ev.first { it.kind == "admin_centroid" }
            ev.removeAll { it.kind == "admin_centroid" && it !== keep }
        }

        // Same-name listings elsewhere (duplicate / outdated branch)
        val cw = LandmarkMatch.words(c.name)
        val dups = others.filter { o -> o !== c && o.id != c.id && LandmarkMatch.words(o.name) == cw }
            .map { it to Geo.distance(it.pos, p) }.filter { it.second > DUPLICATE_M }
        if (dups.isNotEmpty()) {
            val (o, d) = dups.minByOrNull { it.second }!!
            ev += Evidence("duplicate_branch", Severity.WARN, d,
                "Another listing named \"${o.name}\" (${o.source}) is ${m(d)} away" + if (dups.size > 1) " (+${dups.size - 1} more)" else "")
        }
        return PositionReport(ev, family, hits, property, proposed)
    }

    /** Convenience: landmarks and suspects from [index] around the candidate and the extra [centres]. */
    fun check(
        c: PoiCandidate,
        index: LandmarkIndex,
        adminAt: ((Double, Double) -> AdminHit?)? = null,
        others: List<PoiCandidate> = emptyList(),
        centres: List<LatLng> = emptyList(),
        radiusM: Double = 30_000.0,
    ): PositionReport {
        // The first landmark of each id, in order (= a LinkedHashMap by id; perf: no Kotlin hashing of thousands of ids).
        val lms = Fast.distinctByKey((listOf(c.pos) + centres).flatMap { q -> index.near(q, radiusM) }) { it.id }
        return check(c, lms, index.suspectsNear(c.pos, SUSPECT_M + 1), adminAt, others, index.landmarksLazy)
    }

    /**
     * One hit per real-world thing: the same element seen in two tiles once; an OSM node lying inside (or within
     * 300 m of) a matched outline of the same relation dropped in favour of the outline; Wikidata items linked to
     * a matched OSM element dropped.
     */
    private fun dedupe(hs: List<LandmarkMatch.Hit>): List<LandmarkMatch.Hit> {
        val byId = LinkedHashMap<String, LandmarkMatch.Hit>()
        for (h in hs) byId.getOrPut(h.landmark.id) { h }
        val list = byId.values.toList()
        return list.filter { h ->
            val l = h.landmark
            list.none { o ->
                o !== h && o.relation == h.relation && o.landmark.hasOutline && !l.hasOutline &&
                    (o.landmark.contains(l.rep) || o.landmark.distanceM(l.rep) <= 300.0 ||
                        (l.source == "wikidata" && l.wikidata.isNotEmpty() && l.wikidata == o.landmark.wikidata))
            } && !(l.source == "wikidata" && list.any { o -> o !== h && o.landmark.source == "osm" && o.landmark.wikidata == l.wikidata })
        }
    }
}
