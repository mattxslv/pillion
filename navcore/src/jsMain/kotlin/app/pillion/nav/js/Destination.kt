package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.ArrivalPlan
import app.pillion.nav.search.Classification
import app.pillion.nav.search.DestCandidate
import app.pillion.nav.search.Dimensions
import app.pillion.nav.search.PersonalPlace
import app.pillion.nav.search.PlaceKind
import app.pillion.nav.search.Reason

/**
 * One destination request and its state machine (docs/DESTINATION_MODEL.md):
 *
 * ```
 * resolving ─┬─> confirmed (VERIFIED) ──> [route choice on the dash] ──> navigating
 *            ├─> needs_choice ──chooseCandidate──> needs_confirmation ──confirmDestination──> confirmed
 *            ├─> needs_confirmation ──confirmDestination──> confirmed
 *            ├─> unresolved / error
 *            └─ cancelDestination (any state) ──> idle
 * ```
 * Only the newest request (PhoneNav.dest) may change; an older request's late answers are dropped.
 */
class DestRequest(val reqId: String, val text: String, val source: String) {
    var state = "resolving"
    /** A Google link with no position was already looked up at Google (Online.googlePlace). */
    var googleTried = false
    var errorCode: String? = null
    var errorMessage = ""
    var queryName = ""
    var queryAddress = ""
    var admin: List<String> = emptyList()
    var classification: Classification? = null
    var kind: PlaceKind? = null
    var reasons: List<Reason> = emptyList()
    var confidence: Dimensions? = null
    val candidates = ArrayList<DestCandidate>()
    var selected: DestCandidate? = null
    var arrival: ArrivalPlan? = null
    /** How it was found (legacy "how" for the current iPhone app and logs). */
    var how = ""
    var simulate = false
    /** Stops of shared directions, routed through once the destination is confirmed. */
    var via: List<LatLng> = emptyList()
    /** Names of [via] (the shared route's stop texts), shown in the trip card's stop list. */
    var viaNames: List<String> = emptyList()
    /** The point the route was asked to (to tell "navigating" this request from another route). */
    var routeTarget: LatLng? = null
    /** The rider confirmed this destination on the iPhone (confirmDestination): its route starts at once. */
    var riderConfirmed = false
    /** Where the last route of this request started (a re-route after a pin / entrance change uses it without a fresh fix). */
    var routeFrom: LatLng? = null
    /** The position given with the request (NaN = none), to resume it the same way. */
    var lat = Double.NaN
    var lon = Double.NaN
    /** "initializing": waiting for the offline packs; resumed by PhoneNav when they are on the phone. */
    var waitingForPacks = false
    /** The share names two different places ("X\nY", "X or Y", two shares pasted): never verified. */
    var twoPlaces: String? = null

    fun setError(code: String, message: String) { errorCode = code; errorMessage = message }
    fun clearError() { errorCode = null; errorMessage = "" }
    val label: String get() = selected?.label() ?: queryName
    val waitingForRider: Boolean get() = state == "needs_choice" || state == "needs_confirmation"
}

/** destinationInfo() JSON (contract) plus the legacy fields the current iPhone app decodes. */
object DestinationJson {
    private fun obj(): dynamic = js("({})")
    private fun arr(): dynamic = js("[]")
    private fun num(v: Double?): Any? = v?.let { kotlin.math.round(it * 1000) / 1000 }
    private fun r6(v: Double) = kotlin.math.round(v * 1e6) / 1e6

    fun candidate(c: DestCandidate): dynamic {
        val o = obj()
        o.id = c.id; o.name = c.name; o.branch = c.branch; o.building = c.building
        o.street = c.street.ifEmpty { null }; o.barangay = c.barangay.ifEmpty { null }; o.city = c.city.ifEmpty { null }
        o.province = c.province.ifEmpty { null }
        o.lat = r6(c.pos.lat); o.lon = r6(c.pos.lon); o.kind = c.kind.json
        o.category = c.category.ifEmpty { null }
        o.distanceKm = num(c.distanceKm)
        val ss = arr()
        for (s in c.sources) {
            val x = obj(); x.src = s.src; x.id = s.id; x.lat = r6(s.pos.lat); x.lon = r6(s.pos.lon); x.upstream = s.upstream; ss.push(x)
        }
        o.sources = ss
        val p = c.property
        o.property = if (p == null) null else { val x = obj(); x.osm = p.osm; x.inside = p.inside; x.distanceM = kotlin.math.round(p.distanceM); x }
        val al = arr()
        for (a in c.alternatives) { val x = obj(); x.src = a.src; x.lat = r6(a.pos.lat); x.lon = r6(a.pos.lon); x.distanceM = kotlin.math.round(a.distanceM); x.why = a.why; al.push(x) }
        o.alternatives = al
        o.classification = c.classification.name
        o.reasons = reasons(c.reasons)
        o.confidence = dims(c.dims)
        return o
    }

    private fun reasons(rs: List<Reason>): dynamic {
        val a = arr()
        for (r in rs) { val x = obj(); x.code = r.code; x.text = r.text; a.push(x) }
        return a
    }

    private fun dims(d: Dimensions?): dynamic {
        if (d == null) return null
        val o = obj()
        o.identity = num(d.identity); o.branch = num(d.branch); o.position = num(d.position); o.address = num(d.address)
        o.admin = num(d.admin); o.freshness = num(d.freshness); o.independentSources = d.independentSources; o.arrival = num(d.arrival)
        return o
    }

    private fun arrival(a: ArrivalPlan?): dynamic {
        if (a == null) return null
        val o = obj()
        o.lat = r6(a.pos.lat); o.lon = r6(a.pos.lon); o.type = a.type; o.description = a.description
        o.snapM = num(a.snapM); o.confidence = num(a.confidence)
        val es = arr()
        for (e in a.entrances) { val x = obj(); x.id = e.id; x.lat = r6(e.pos.lat); x.lon = r6(e.pos.lon); x.type = e.type; x.label = e.label; x.access = e.access; es.push(x) }
        o.entrances = es
        return o
    }

    /**
     * [state] = the state to report (PhoneNav turns "confirmed" into "navigating" once this request's route runs);
     * [route] = (km, min) of the chosen / running route. Legacy fields (label, how, verified, km, min, routes) keep
     * the current iPhone app's decoder working until it moves to the contract fields.
     */
    fun toJson(r: DestRequest?, state: String, route: Pair<Double, Int>?, routes: Int, personal: List<PersonalPlace>): String {
        val o = obj()
        o.reqId = r?.reqId; o.source = r?.source
        o.state = state
        o.error = if (r?.errorCode == null) null else { val e = obj(); e.code = r.errorCode; e.message = r.errorMessage; e }
        o.query = if (r == null) null else {
            val q = obj(); q.raw = r.text; q.name = r.queryName; q.address = r.queryAddress
            val ad = arr(); for (a in r.admin) ad.push(a); q.admin = ad; q
        }
        o.classification = r?.classification?.name
        o.kind = r?.kind?.json
        o.reasons = reasons(r?.reasons ?: emptyList())
        o.confidence = dims(r?.confidence)
        val cs = arr()
        for (c in r?.candidates ?: emptyList<DestCandidate>()) cs.push(candidate(c))
        o.candidates = cs
        o.selected = r?.selected?.id
        o.arrival = arrival(r?.arrival)
        o.route = if (route == null) null else { val x = obj(); x.km = route.first; x.min = route.second; x }
        val pid = r?.selected?.personalId
        o.personal = if (pid == null) null else {
            val x = obj(); x.id = pid; x.verifiedAt = personal.firstOrNull { it.id == pid }?.verifiedAt?.ifEmpty { null }; x
        }
        // ---- legacy (current iPhone app): state "choosing" mapped by the app from route != null && state confirmed.
        o.label = r?.label ?: ""
        o.how = r?.how ?: ""
        o.verified = r?.classification == Classification.VERIFIED
        o.km = route?.first ?: 0
        o.min = route?.second ?: 0
        o.routes = routes
        return JSON.stringify(o)
    }
}
