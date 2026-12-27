package app.pillion.nav.js

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.route.Arrival
import app.pillion.nav.route.ArrivalCandidate
import app.pillion.nav.route.ArrivalInput
import app.pillion.nav.route.ArrivalType
import app.pillion.nav.route.PersonalArrival
import app.pillion.nav.search.AdminAreas
import app.pillion.nav.search.AdminHit
import app.pillion.nav.search.AdminInfo
import app.pillion.nav.search.ArrivalPlan
import app.pillion.nav.search.ArrivalPlanner
import app.pillion.nav.search.DestCandidate
import app.pillion.nav.search.DestinationPlugins
import app.pillion.nav.search.Entrance
import app.pillion.nav.search.EvidenceProvider
import app.pillion.nav.search.Fast
import app.pillion.nav.search.distinctByKey
import app.pillion.nav.search.Landmark
import app.pillion.nav.search.LandmarkMatch
import app.pillion.nav.search.PlaceKind
import app.pillion.nav.search.PhAddress
import app.pillion.nav.search.PoiCandidate
import app.pillion.nav.search.PositionInfo
import app.pillion.nav.search.PropertyEvidence
import app.pillion.nav.search.Reason
import app.pillion.nav.search.ReasonCode
import app.pillion.nav.search.Severity

/**
 * Wiring of the other modules into the destination pipeline (docs/CONFIDENCE.md §3):
 *  - [OfflineEvidence]: admin areas (OfflinePlaces.locate / AdminAreas polygons) and the landmark pack
 *    (LandmarkPack / PositionCheck: property outlines, proposed positions, suspect coordinates);
 *  - [LandmarkArrival]: Arrival.plan with the landmark pack's outline and entrances.
 * The nationwide name index needs no plug-in: OfflinePlaces.search (the resolver's offline source) already searches
 * it, ranked from the town the query names, else from the rider (ordering only; nothing is cut by distance).
 */
object Wiring {
    private var installed = false
    fun install() {
        if (installed) return
        installed = true
        DestinationPlugins.evidence = OfflineEvidence
        DestinationPlugins.arrival = LandmarkArrival
    }
}

object OfflineEvidence : EvidenceProvider {
    private val LEVELS = setOf(AdminAreas.PROVINCE, AdminAreas.CITY, AdminAreas.BARANGAY, AdminAreas.DISTRICT)
    /** Makati / Taguig: COD-AB still files the Fort Bonifacio barangays (BGC) under Makati (boundary dispute). */
    private val DISPUTED = setOf("makati", "taguig", "bonifacio global city", "fort bonifacio", "bonifacio")

    override fun adminAt(pos: LatLng): AdminInfo? {
        val l = try { OfflinePlaces.locate(pos.lat, pos.lon) } catch (e: Throwable) { null } ?: return null
        return AdminInfo(l.barangay?.name, l.city?.name, l.province?.name)
    }

    override fun adminMatch(name: String, pos: LatLng, context: List<String>): Int? {
        val a = OfflinePlaces.adminAreas() ?: return null
        val key = PhAddress.adminKey(name)
        if (key.length < 3) return null
        val areas = try { a.find(name, context, LEVELS, 40) } catch (e: Throwable) { emptyList() }
        if (areas.isEmpty()) return null
        // Inside (a small pad: a shop on the boundary road still counts).
        val inside = areas.filter { ar -> a.contains(ar, pos.lat, pos.lon, if (ar.level == AdminAreas.BARANGAY) 100.0 else 200.0) }
        if (inside.isNotEmpty()) return inside.maxOf { if (it.level == AdminAreas.DISTRICT) 3 else it.level }
        if (key in DISPUTED) {
            val city = try { a.locate(pos.lat, pos.lon).city?.name } catch (e: Throwable) { null }
            if (city != null && PhAddress.adminKey(city) in DISPUTED) return null
        }
        // Near the border (coast, reclaimed land, inexact polygons, district radius): undecided, never a contradiction.
        val d = areas.minOf { a.distanceM(it, pos.lat, pos.lon) }
        val undecided = areas.maxOf { when (it.level) { AdminAreas.BARANGAY -> 500.0; AdminAreas.DISTRICT -> 3000.0; else -> AdminAreas.SNAP_M } }
        if (d < undecided) return null
        return 0
    }

    private fun centres(statedTowns: List<String>) = statedTowns.mapNotNull { t -> try { OfflinePlaces.findAdmin(t).firstOrNull()?.center } catch (e: Throwable) { null } }

    /** [perf] The points [landmarksNamed] reads landmark tiles around (for LandmarkPack.prepare). */
    fun landmarkPoints(points: List<LatLng>, statedTowns: List<String>): List<LatLng> = (points + centres(statedTowns)).distinct()

    /** [perf] The points [position] reads landmark tiles around (for LandmarkPack.prepare). */
    fun positionPoints(c: DestCandidate, statedTowns: List<String>): List<LatLng> = listOf(c.pos) + centres(statedTowns)

    override fun landmarksNamed(name: String, points: List<LatLng>, statedTowns: List<String>): List<DestCandidate> {
        if (!LandmarkPack.available() || name.isBlank()) return emptyList()
        val centres = statedTowns.mapNotNull { t -> try { OfflinePlaces.findAdmin(t).firstOrNull()?.center } catch (e: Throwable) { null } }
        val pts = (points + centres).distinct()
        if (pts.isEmpty()) return emptyList()
        val idx = LandmarkPack.index(pts)
        // Around what was found (5 km) and inside / near the stated towns (their centres, 15 km).
        val near = Fast.distinctByKey(points.flatMap { idx.near(it, 5_000.0) } + centres.flatMap { idx.near(it, 15_000.0) }) { it.id }   // [perf] = distinctBy { it.id }
        val admin = LandmarkMatch.adminWords(*statedTowns.toTypedArray())
        val hits = LandmarkMatch.identify(name, null, null, near, admin).filter { it.relation == LandmarkMatch.Relation.SAME && it.landmark.source == "osm" }
        return hits.map { h ->
            val lm = h.landmark
            val ad = adminAt(lm.rep)
            DestCandidate(lm.name, lm.rep, PlaceKind.LANDMARK, app.pillion.nav.search.NameMatch.FULL,
                listOf(app.pillion.nav.search.SourceRef("osm", lm.ref, lm.rep, "osm")), lm.category, lm.tags["addr:street"] ?: "",
                ad?.city ?: "", ad?.barangay ?: "", ad?.province ?: "").also {
                if (lm.hasOutline) it.property = PropertyEvidence(lm.ref, true, 0.0, true, lm.name)
                // Found under an alternative / short name of the data ("MOA", "UST"): as exact as the name itself.
                it.aliasMatched = h.via != lm.name
                // A found record inside the outline, or within the family tolerance of it, is this landmark.
                val tol = if (lm.hasOutline) 150.0 else 250.0
                it.containsPoint = { p -> lm.distanceM(p) <= tol }
            }
        }.distinctBy { it.sources.first().id }
            // Many landmarks of one name = a generic or chain-like name: none of them is "the" place.
            .let { if (it.size > 3) emptyList() else it }
    }

    private fun adminHit(lat: Double, lon: Double): AdminHit? =
        try { OfflinePlaces.locate(lat, lon)?.let { AdminHit(it.city?.name, it.province?.name, it.barangay?.name) } } catch (e: Throwable) { null }

    override fun position(c: DestCandidate, others: List<DestCandidate>, statedTowns: List<String>): PositionInfo? {
        if (!LandmarkPack.available()) return null
        fun poi(d: DestCandidate) = PoiCandidate(d.name, d.pos.lat, d.pos.lon, d.sources.firstOrNull()?.src ?: "unknown",
            d.sources.firstOrNull()?.upstream, d.category.ifEmpty { null }, null, null, d.city.ifEmpty { null }, d.province.ifEmpty { null },
            d.sources.firstOrNull()?.id?.ifEmpty { null })
        val centres = statedTowns.mapNotNull { t -> try { OfflinePlaces.findAdmin(t).firstOrNull()?.center } catch (e: Throwable) { null } }
        // 8 km around the candidate and the stated towns (a misplaced copy farther away gets no proposal; the
        // check's cost grows with the number of landmarks in reach: Metro Manila has thousands within 30 km).
        val rep = LandmarkPack.check(poi(c), ::adminHit, others.filter { it !== c }.map { poi(it) }, centres, 8_000.0) ?: return null
        val reasons = ArrayList<Reason>()
        var suspect = false
        var agrees = false
        for (e in rep.evidence) {
            when (e.kind) {
                "outside_property", "far_from_landmark" -> if (e.severity != Severity.INFO) reasons += Reason(ReasonCode.POSITION_CONFLICT, e.text)
                // "outside_admin" (the LISTING's own town vs its point) is not used: NCR has no provinces in COD-AB
                // (districts instead), so it fired on correct Metro Manila places; the request's own towns are checked
                // by adminMatch instead.
                "admin_centroid", "stacked_coordinates" -> if (e.severity != Severity.INFO) suspect = true
                // (duplicate_branch = other records of the name elsewhere: the resolver's decide() weighs those itself.)
                "branch_name_conflict" -> if (e.severity != Severity.INFO) reasons += Reason(ReasonCode.BRANCH_CONFLICT, e.text)
                "landmark_point_agrees" -> agrees = rep.matches.any { it.landmark.source == "osm" }
            }
        }
        val within = rep.has("inside_property") || rep.has("near_property") || rep.has("landmark_point_agrees")
        val prop = rep.property?.let { PropertyEvidence(it.osm, it.inside, it.distanceM, within && !rep.has("outside_property"), it.name) }
        // A proposal only from a landmark the candidate IS (same name / Wikidata item), never from one it is only
        // "in" ("St. Luke's Hospital, Bonifacio Global City" is not the BGC district's point).
        val proposed = rep.proposed?.takeIf { pr -> rep.matches.any { it.relation != LandmarkMatch.Relation.NAMED_INSIDE && it.landmark.ref == pr.property } }
            ?.let { LatLng(it.lat, it.lon) to it.name }
        return PositionInfo(prop, proposed, rep.proposed?.property ?: "", reasons, suspect, agrees)
    }
}

/** Arrival.plan with the landmark pack (outline + mapped entrances), the personal arrival, or the place point. */
object LandmarkArrival : ArrivalPlanner {
    private fun landmarkOf(c: DestCandidate): Landmark? {
        val ref = c.property?.osm ?: return null
        if (!LandmarkPack.available()) return null
        return try { LandmarkPack.index(listOf(c.pos)).near(c.pos, 2000.0).firstOrNull { it.ref == ref } } catch (e: Throwable) { null }
    }

    private fun features(c: DestCandidate, lm: Landmark?): List<app.pillion.nav.route.ArrivalFeature> {
        val src = if (lm != null) lm.arrivals else if (!LandmarkPack.available()) emptyList() else
            try { LandmarkPack.index(listOf(c.pos)).near(c.pos, 150.0).flatMap { it.arrivals } } catch (e: Throwable) { emptyList() }
        return src.distinctBy { it.id }.map { f ->
            app.pillion.nav.route.ArrivalFeature(f.pos.lat, f.pos.lon, f.kind, f.tags, f.tags["name"] ?: "", f.id)
        }
    }

    private fun toPlan(p: app.pillion.nav.route.ArrivalPlan): ArrivalPlan {
        val ents = p.candidates.filter { it.feature != null }.map { e ->
            Entrance(e.id, e.point, e.type.json, e.description, e.feature?.let { Arrival.motorcycleAccess(it.tags) } ?: "yes")
        }
        val ch = p.chosen
        return ArrivalPlan(ch.point, ch.type.json, ch.description, null, ch.confidence, ents, ch)
    }

    override fun plan(c: DestCandidate, personalArrival: LatLng?, cb: (ArrivalPlan) -> Unit) {
        // [perf] the landmark tiles around the place are loaded first, a slice at a time (already done for a resolver
        // outcome, so then this runs at once, as before).
        val warm = LandmarkPack.prepare(listOf(c.pos))
        if (warm.step()) planNow(c, personalArrival, cb) else Work.submit(warm) { planNow(c, personalArrival, cb) }
    }

    private fun planNow(c: DestCandidate, personalArrival: LatLng?, cb: (ArrivalPlan) -> Unit) {
        val lm = landmarkOf(c)
        val rings = lm?.rings?.filter { it.outer }?.map { r -> r.lat.indices.map { LatLng(r.lat[it], r.lon[it]) } } ?: emptyList()
        val plan = try {
            Arrival.plan(ArrivalInput(c.pos, c.name, rings, features(c, lm), personalArrival?.let { PersonalArrival(it.lat, it.lon) }, null, c.street))
        } catch (e: Throwable) { NavHost.log("nav: arrival plan failed: ${e.message}"); null }
        if (plan == null) { cb(ArrivalPlan(c.pos, "place", "The place itself (no entrance data)", null, null)); return }
        NavHost.log("nav: arrival ${plan.chosen.type.json} ${Geo.distance(plan.chosen.point, c.pos).toInt()} m from the place: ${plan.chosen.description}")
        cb(toPlan(plan))
    }

    override fun choose(current: ArrivalPlan, entranceId: String): ArrivalPlan? {
        val e = current.entrances.firstOrNull { it.id == entranceId } ?: return null
        val type = ArrivalType.values().firstOrNull { it.json == e.type } ?: ArrivalType.VEHICLE_ENTRANCE
        return ArrivalPlan(e.pos, e.type, e.label.ifEmpty { "Chosen entrance" }, null, 0.9, current.entrances,
            ArrivalCandidate(e.pos.lat, e.pos.lon, type, e.label, 0.9, e.id))
    }

    /** The rider's own arrival point (setArrival / manual pin). */
    fun manual(place: LatLng, at: LatLng, label: String): ArrivalPlan {
        val ch = Arrival.plan(ArrivalInput(place, manual = at)).chosen
        return ArrivalPlan(at, "manual", label, null, ch.confidence, emptyList(), ch)
    }
}
