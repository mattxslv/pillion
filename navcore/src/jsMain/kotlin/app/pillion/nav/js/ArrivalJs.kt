@file:OptIn(ExperimentalJsExport::class)

package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.route.Arrival
import app.pillion.nav.route.ArrivalFeature
import app.pillion.nav.route.ArrivalInput
import app.pillion.nav.route.PersonalArrival
import app.pillion.nav.route.RouteEnd
import app.pillion.nav.route.SnappedEdge

/**
 * JSON bridge to [Arrival] for test harnesses (tools/route/arrival_eval.js) and, if wanted, the app.
 * Input of [plan] / [check]:
 *   {"place":[lat,lon], "name":"", "street":"", "rings":[[[lat,lon],...]], "personal":{lat,lon,label,verified}|null,
 *    "manual":[lat,lon]|null, "features":[{"id","lat","lon","type","tags":{},"label","road"}]}
 */
@JsExport
object ArrivalJs {
    private fun ll(a: dynamic) = LatLng((a[0] as Number).toDouble(), (a[1] as Number).toDouble())

    private fun input(json: String): ArrivalInput {
        val j = JSON.parse<dynamic>(json)
        val rings = ArrayList<List<LatLng>>()
        val rs = j.rings
        if (rs != null && rs != undefined) for (i in 0 until (rs.length as Int)) {
            val r = rs[i]; rings += (0 until (r.length as Int)).map { ll(r[it]) }
        }
        val feats = ArrayList<ArrivalFeature>()
        val fs = j.features
        if (fs != null && fs != undefined) for (i in 0 until (fs.length as Int)) {
            val f = fs[i]
            val tags = HashMap<String, String>()
            val t = f.tags
            if (t != null && t != undefined) for (k in js("Object").keys(t) as Array<String>) tags[k] = t[k].toString()
            feats += ArrivalFeature((f.lat as Number).toDouble(), (f.lon as Number).toDouble(), f.type as String, tags,
                (f.label ?: "") as String, (f.id ?: "") as String, (f.road ?: "") as String)
        }
        val p = j.personal
        val personal = if (p == null || p == undefined) null else
            PersonalArrival((p.lat as Number).toDouble(), (p.lon as Number).toDouble(), (p.label ?: "") as String, p.verified != false)
        val m = j.manual
        return ArrivalInput(ll(j.place), (j.name ?: "") as String, rings, feats, personal,
            if (m == null || m == undefined) null else ll(m), (j.street ?: "") as String)
    }

    /** {chosen:{lat,lon,type,description,confidence,id,location}, candidates:[...], rejected:[{id,why}], areaM2, arrival} */
    fun plan(inputJson: String, preferSameSide: Boolean): String {
        val p = Arrival.plan(input(inputJson))
        val o: dynamic = js("({})")
        fun cand(c: app.pillion.nav.route.ArrivalCandidate): dynamic {
            val x: dynamic = js("({})")
            x.lat = c.lat; x.lon = c.lon; x.type = c.type.json; x.description = c.description; x.confidence = c.confidence
            x.id = c.id; x.location = Arrival.valhallaLocation(c, preferSameSide)
            return x
        }
        o.chosen = cand(p.chosen)
        o.candidates = p.candidates.map { cand(it) }.toTypedArray()
        o.rejected = p.rejected.map { val r: dynamic = js("({})"); r.id = it.first.id; r.why = it.second; r }.toTypedArray()
        o.areaM2 = p.propertyAreaM2
        o.arrival = JSON.parse(Arrival.toJson(p))
        return JSON.stringify(o)
    }

    /**
     * Grades a route end for the chosen arrival of [inputJson]. [edgeJson]: {roadClass,use,motorcycleAccess,bridge,
     * tunnel,link,destinationOnly} or "" when unknown. [side]: "right"/"left"/"". [uturnBeforeEndM] < 0: no U-turn.
     * Returns {tier, confidence, needsConfirmation, reasons:[{code,text}]}.
     */
    fun check(inputJson: String, snapM: Double, side: String, uturnBeforeEndM: Double, edgeJson: String): String {
        val c = Arrival.plan(input(inputJson)).chosen
        val e: dynamic = if (edgeJson.isBlank()) null else JSON.parse<dynamic>(edgeJson)
        val edge = if (e == null) null else
            SnappedEdge((e.roadClass ?: "unknown") as String, (e.use ?: "road") as String, e.motorcycleAccess != false,
                e.bridge == true, e.tunnel == true, e.link == true, e.destinationOnly == true)
        val chk = Arrival.check(c, RouteEnd(snapM, side.ifBlank { null }, if (uturnBeforeEndM < 0) null else uturnBeforeEndM, edge))
        val o: dynamic = js("({})")
        o.tier = chk.tier.name; o.confidence = chk.confidence; o.needsConfirmation = chk.needsConfirmation
        o.reasons = chk.reasons.map { val r: dynamic = js("({})"); r.code = it.code; r.text = it.text; r }.toTypedArray()
        return JSON.stringify(o)
    }
}
