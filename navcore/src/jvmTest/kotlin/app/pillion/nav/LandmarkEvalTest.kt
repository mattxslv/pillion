package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.AdminHit
import app.pillion.nav.search.Landmark
import app.pillion.nav.search.LandmarkGeo
import app.pillion.nav.search.LandmarkIndex
import app.pillion.nav.search.LandmarkMatch
import app.pillion.nav.search.LandmarkRing
import app.pillion.nav.search.LandmarkTile
import app.pillion.nav.search.PlaceText
import app.pillion.nav.search.PoiCandidate
import app.pillion.nav.search.PositionCheck
import app.pillion.nav.search.PositionReport
import app.pillion.nav.search.Severity
import java.io.File
import java.net.URLDecoder
import java.util.zip.Inflater
import kotlin.random.Random
import kotlin.test.Test

/**
 * Offline evaluation of the landmark pack + PositionCheck (tools only; skipped unless LANDMARK_PACK is set).
 *
 *   LANDMARK_PACK  folder made by tools/places/osm_landmarks.py
 *   PLACES_PACK    Overture places pack folder (format 2 tiles, tools/places/build_places.py)
 *   ADMIN_FILE     admin polygons from tools/places/osm_landmarks_admin.py (optional; enables outside_admin)
 *   SHARE_TSV      tools/search/share_links.tsv (Google's pin in the link is the ORACLE here only)
 *   LANDMARK_EVAL_OUT  file for the per-case report (optional)
 *
 * Run: tools/places/osm_landmarks_eval.sh (sets the variables and runs this test).
 */
class LandmarkEvalTest {
    private fun inflate(b: ByteArray): String {
        val inf = Inflater(true); inf.setInput(b)
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(1 shl 16)
        while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0 && inf.needsInput()) break; out.write(buf, 0, n) }
        return out.toString(Charsets.UTF_8)
    }

    class Ov(val name: String, val street: String, val city: String, val cat: String, val conf: Int, val pos: LatLng)

    private fun loadPlaces(dir: File): List<Ov> {
        val out = ArrayList<Ov>()
        for (f in dir.listFiles()!!.filter { it.name.startsWith("places-") && it.name.endsWith(".bin") }) {
            val (oy, ox) = f.name.removePrefix("places-").removeSuffix(".bin").split('_').map { it.toDouble() }
            val lines = inflate(f.readBytes()).split('\n')
            val cities = lines[0].split('\t').drop(1); val cats = lines[1].split('\t').drop(1)
            for (i in 2 until lines.size) {
                val p = lines[i].split('\t'); if (p.size < 7) continue
                out += Ov(p[0], p[1], cities.getOrElse(p[2].toInt()) { "" }, cats.getOrElse(p[3].toInt()) { "" }, p[4].toInt(),
                    LatLng(oy + p[5].toInt() / 1e5, ox + p[6].toInt() / 1e5))
            }
        }
        return out
    }

    class Admin(val level: String, val name: String, val rings: List<LandmarkRing>, val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double)

    private fun loadAdmin(f: File): List<Admin> = f.readLines().mapNotNull { l ->
        val p = l.split('\t'); if (p.size < 4 || p[3].isEmpty()) return@mapNotNull null
        val rings = decode(p[3])
        Admin(p[0], p[1], rings, rings.minOf { it.lat.min() }, rings.minOf { it.lon.min() }, rings.maxOf { it.lat.max() }, rings.maxOf { it.lon.max() })
    }

    private fun decode(s: String): List<LandmarkRing> = s.split(';').filter { it.length > 1 }.map { r ->
        val v = r.substring(1).split(',').map { it.toInt() }
        val n = v.size / 2; val la = DoubleArray(n); val lo = DoubleArray(n); var y = 0; var x = 0
        for (i in 0 until n) { y += v[2 * i]; x += v[2 * i + 1]; la[i] = y / 1e5; lo[i] = x / 1e5 }
        LandmarkRing(r[0] == 'o', la, lo)
    }

    private fun pct(xs: List<Double>, q: Double) = if (xs.isEmpty()) Double.NaN else xs.sorted()[((xs.size - 1) * q).toInt()]
    private fun r0(d: Double) = if (d.isNaN()) "-" else Math.round(d).toString()

    @Test fun evaluate() {
        val lmDir = System.getenv("LANDMARK_PACK") ?: return
        val t0 = System.currentTimeMillis()
        val tiles = File(lmDir).listFiles()!!.filter { it.name.startsWith("landmarks-") && it.name.endsWith(".bin") }
        val loadT = System.nanoTime()
        val parsed = tiles.map { LandmarkTile(inflate(it.readBytes())) }
        val index = LandmarkIndex(parsed)
        val all = index.landmarks
        val parseMs = (System.nanoTime() - loadT) / 1e6
        val manila = tiles.first { it.name == "landmarks-14.5_121.bin" }
        val mt = System.nanoTime(); val mTile = LandmarkTile(inflate(manila.readBytes())); val mMs = (System.nanoTime() - mt) / 1e6
        val outlinesMs = System.nanoTime().let { s -> mTile.landmarks.forEach { it.rings }; (System.nanoTime() - s) / 1e6 }
        val report = StringBuilder()
        fun say(s: String) { println(s); report.appendLine(s) }
        say("landmarks: ${all.size} in ${tiles.size} tiles, parse all ${r0(parseMs)} ms (JVM); Manila tile ${mTile.landmarks.size} landmarks parse ${r0(mMs)} ms + outlines ${r0(outlinesMs)} ms")

        val admins = System.getenv("ADMIN_FILE")?.let { loadAdmin(File(it)) } ?: emptyList()
        val adminAt: ((Double, Double) -> AdminHit?)? = if (admins.isEmpty()) null else { lat, lon ->
            val p = LatLng(lat, lon)
            fun find(lv: String) = admins.firstOrNull { it.level == lv && lat >= it.minLat && lat <= it.maxLat && lon >= it.minLon && lon <= it.maxLon && LandmarkGeo.inside(p, it.rings) }?.name
            val c = find("6"); val pr = find("4")
            if (c == null && pr == null) null else AdminHit(c, pr)
        }
        val places = System.getenv("PLACES_PACK")?.let { loadPlaces(File(it)) } ?: emptyList()
        say("overture places: ${places.size}; admin polygons: ${admins.size}")

        // Word index of landmark names (for nationwide name lookups)
        val byWord = HashMap<String, MutableList<Landmark>>()
        for (l in all) for (n in listOf(l.name) + l.altNames) for (w in LandmarkMatch.words(n).toSet()) byWord.getOrPut(w) { ArrayList() } += l
        fun lmCandidates(name: String): List<Landmark> {
            val ws = LandmarkMatch.words(name).filter { it.length >= 2 }
            val rare = ws.minByOrNull { byWord[it]?.size ?: 0 } ?: return emptyList()
            return (byWord[rare] ?: emptyList<Landmark>()).distinctBy { it.id }
        }
        // Overture word index, only for the words of the names looked up below (memory)
        val shareNames = System.getenv("SHARE_TSV")?.let { f -> File(f).readLines().mapNotNull { l ->
            Regex("/maps/place/([^/]+)/").find(l)?.let { URLDecoder.decode(it.groupValues[1].replace("+", "%20"), "UTF-8") } } } ?: emptyList()
        val smIds = listOf("r8646163", "w158626610", "w160105347", "w42401251", "r8754473")
        val needWords = (shareNames + all.filter { it.id in smIds }.map { it.name }).flatMap { PlaceText.words(it) }.toSet()
        val ovByWord = HashMap<String, MutableList<Ov>>()
        for (o in places) for (w in PlaceText.words(o.name).toSet()) if (w in needWords) ovByWord.getOrPut(w) { ArrayList() } += o
        fun suspectsAt(p: LatLng) = index.suspectsNear(p, PositionCheck.SUSPECT_M + 1)
        fun cand(o: Ov) = PoiCandidate(o.name, o.pos.lat, o.pos.lon, "overture", null, o.cat, claimedCity = o.city.ifEmpty { null })
        fun checkOv(o: Ov, others: List<PoiCandidate>): PositionReport {
            val c = cand(o)
            val near = index.near(o.pos, 30_000.0)
            return PositionCheck.check(c, near, suspectsAt(o.pos), adminAt, others, all)
        }
        val positionKinds = setOf("outside_property", "far_from_landmark", "outside_admin", "admin_centroid", "stacked_coordinates")
        fun flagged(r: PositionReport) = r.evidence.any { it.kind in positionKinds && it.severity >= Severity.WARN }

        // ---------------------------------------------------------------- 1. share-link benchmark
        System.getenv("SHARE_TSV")?.let { tsv ->
            say("\n== share links (oracle = Google pin in the link, tools only) ==")
            say("case\tname\tlm_same\tlm_inside\tproposal_m\tov_cands\tov_right(<=250)\tov_wrong\twrong_flagged\tright_flagged\tfinal_right\tnotes")
            var n = 0; var withLm = 0; var withInside = 0; var propN = 0; var propOk = 0
            var ovCases = 0; var rightTot = 0; var wrongTot = 0; var wrongFlag = 0; var rightFlag = 0; var finalRight = 0; var finalTot = 0
            var single = 0; var singleRight = 0; var singleRightFlag = 0; var singleWrong = 0; var singleWrongFlag = 0
            for (line in File(tsv).readLines()) {
                val (id, url) = line.split('\t').let { it[0] to it.getOrElse(1) { "" } }
                val m = Regex("/maps/place/([^/]+)/").find(url) ?: continue
                val name = URLDecoder.decode(m.groupValues[1].replace("+", "%20"), "UTF-8")
                val o = Regex("!3d(-?[0-9.]+)!4d(-?[0-9.]+)").find(url) ?: continue
                val oracle = LatLng(o.groupValues[1].toDouble(), o.groupValues[2].toDouble())
                n++
                val hits = LandmarkMatch.identify(name, null, null, lmCandidates(name))
                val same = hits.filter { it.relation != LandmarkMatch.Relation.NAMED_INSIDE }
                val inside = hits.filter { it.relation == LandmarkMatch.Relation.NAMED_INSIDE }
                if (same.isNotEmpty()) withLm++
                if (inside.isNotEmpty()) withInside++
                // Landmark-only proposal: a unique OSM identity match (no oracle used to choose)
                val osm = same.filter { it.landmark.source == "osm" }.map { it.landmark }.distinctBy { it.id }
                var propD = Double.NaN
                if (osm.size == 1 || (osm.size > 1 && osm.all { a -> osm.all { b -> Geo.distance(a.rep, b.rep) < 300 } })) {
                    val lm = osm.firstOrNull { it.hasOutline } ?: osm[0]
                    propD = Geo.distance(lm.rep, oracle); propN++; if (propD <= 250) propOk++
                }
                // Overture candidates the strict share matcher would accept (all words found), checked one by one
                val toks = PlaceText.tokens(name)
                val rare = toks.filter { it !in PlaceText.GENERIC }.minByOrNull { ovByWord[it]?.size ?: Int.MAX_VALUE }
                val ovs = (rare?.let { ovByWord[it] } ?: emptyList()).filter {
                    PlaceText.scoreShared(toks, PlaceText.lowerFold(it.name), PlaceText.lowerFold(it.street), PlaceText.lowerFold(it.city), PlaceText.lowerFold(it.cat))?.missing?.isEmpty() == true
                }
                val others = ovs.map { cand(it) }
                var right = 0; var wrong = 0; var wf = 0; var rf = 0; var fr = 0
                val notes = ArrayList<String>()
                for (ov in ovs) {
                    val r = checkOv(ov, others)
                    val d = Geo.distance(ov.pos, oracle)
                    val fin = r.proposed?.let { Geo.distance(LatLng(it.lat, it.lon), oracle) } ?: d
                    if (d <= 250) { right++; if (flagged(r)) { rf++; notes += "FALSE-ALARM ${ov.name}@${r0(d)}m: " + r.evidence.filter { it.severity >= Severity.WARN }.joinToString { it.kind } } }
                    else if (d <= 20_000) { wrong++; if (flagged(r)) { wf++; notes += "flagged ${ov.name}@${r0(d)}m: " + r.evidence.filter { it.severity >= Severity.WARN }.joinToString { it.kind + " " + it.text } } else notes += "missed ${ov.name}@${r0(d)}m" }
                    if (fin <= 250) fr++
                    if (r.proposed != null) notes += "proposal ${ov.name}: ${r0(d)}m -> ${r0(fin)}m"
                }
                if (ovs.isNotEmpty()) { ovCases++; finalTot += ovs.size }
                if (ovs.size == 1) { single++; if (right == 1) { singleRight++; if (rf > 0) singleRightFlag++ } else if (wrong == 1) { singleWrong++; if (wf > 0) singleWrongFlag++ } }
                rightTot += right; wrongTot += wrong; wrongFlag += wf; rightFlag += rf; finalRight += fr
                say("$id\t$name\t${same.size}\t${inside.size}\t${r0(propD)}\t${ovs.size}\t$right\t$wrong\t$wf\t$rf\t$fr\t${notes.take(4).joinToString(" | ")}")
            }
            say("SUMMARY share links: $n with a place name+pin; landmark identity match $withLm, named-premises match $withInside; " +
                "unique-landmark proposals $propN, within 250 m $propOk")
            say("SUMMARY overture candidates (strict name, <=20 km from oracle counted as wrong-position): cases with candidates $ovCases; " +
                "right(<=250 m) $rightTot, flagged $rightFlag (false alarms); wrong(250 m-20 km) $wrongTot, flagged $wrongFlag; " +
                "after proposals, candidates within 250 m: $finalRight of $finalTot")
            say("SUMMARY single-candidate cases (the strict name finds exactly one Overture record = the business itself): $single; " +
                "right position $singleRight (flagged $singleRightFlag), wrong position $singleWrong (flagged $singleWrongFlag)")
        }

        // ---------------------------------------------------------------- 2. SM malls named in the task
        say("\n== SM malls (OSM ids from the brief) vs Overture records of the same name ==")
        for (oid in smIds) {
            val lm = all.firstOrNull { it.id == oid } ?: run { say("$oid: NOT in the pack"); null } ?: continue
            say("$oid ${lm.category} \"${lm.name}\" outline=${lm.hasOutline} rep=${"%.6f,%.6f".format(lm.rep.lat, lm.rep.lon)} wikidata=${lm.wikidata} wdPos=${lm.wikidataPos?.let { r0(lm.distanceM(it)) + " m from outline (" + lm.wikidataRef + ")" }} arrivals=${lm.arrivals.groupingBy { it.kind }.eachCount()}")
            val rare = LandmarkMatch.words(lm.name).minByOrNull { ovByWord[it]?.size ?: Int.MAX_VALUE }
            for (ov in (rare?.let { ovByWord[it] } ?: emptyList()).filter { Geo.distance(it.pos, lm.rep) < 60_000 }) {
                val h = LandmarkMatch.identify(ov.name, null, null, listOf(lm), LandmarkMatch.adminWords(ov.city))
                if (h.isEmpty()) continue
                val r = checkOv(ov, emptyList())
                say("   ov \"${ov.name}\" [${ov.cat}] ${ov.city}: ${h[0].relation}, ${r0(lm.distanceM(ov.pos))} m from outline -> " +
                    r.evidence.filter { it.kind != "no_landmark" }.joinToString { "${it.kind}/${it.severity}" } + (r.proposed?.let { " PROPOSE ${it.property}" } ?: "") +
                    (if (r.has("landmark_ambiguous")) " AMBIG=" + r.matches.joinToString { "${it.relation}:${it.landmark.id}:${it.landmark.name}" } else ""))
            }
        }

        // ---------------------------------------------------------------- 3. calibration
        if (places.isNotEmpty()) {
            say("\n== calibration: Overture records that ARE an OSM property (SAME identity), distance to the outline ==")
            val propCats = setOf("mall", "hospital", "university", "college", "airport", "market")
            val dist = HashMap<String, MutableList<Double>>()
            val seen = HashSet<String>()
            val farMall = ArrayList<String>()
            for (ov in places) {
                val cands = lmCandidates(ov.name).filter { it.category in propCats && it.hasOutline && it.boxDistanceM(ov.pos) < 30_000 }
                if (cands.isEmpty()) continue
                val h = LandmarkMatch.identify(ov.name, null, null, cands, LandmarkMatch.adminWords(ov.city))
                    .filter { it.relation == LandmarkMatch.Relation.SAME }
                if (h.size != 1) continue
                val lm = h[0].landmark
                if (!seen.add(ov.name + "@" + ov.pos)) continue
                val dd = lm.distanceM(ov.pos)
                dist.getOrPut(lm.category) { ArrayList() } += dd
                if (dd > 500 && lm.category == "mall") farMall += "   \"${ov.name}\" [${ov.cat}] ${ov.city} -> ${lm.id} \"${lm.name}\" ${r0(dd)} m"
            }
            say("category\tn\tinside\t<=50m\t<=150m\t<=500m\t>500m\tp50\tp90")
            for ((cat, ds) in dist.entries.sortedByDescending { it.value.size }) {
                val n = ds.size.toDouble()
                fun f(c: Int) = "%.0f%%".format(100 * c / n)
                say("$cat\t${ds.size}\t${f(ds.count { it == 0.0 })}\t${f(ds.count { it <= 50 })}\t${f(ds.count { it <= 150 })}\t${f(ds.count { it <= 500 })}\t${f(ds.count { it > 500 })}\t${r0(pct(ds, 0.5))}\t${r0(pct(ds, 0.9))}")
            }

            say("mall records > 500 m from the outline (${farMall.size}), random 15, to check the matching:")
            farMall.shuffled(Random(7)).take(15).forEach { say(it) }
            say("\n== tenants: Overture places whose name contains a mall's full name (NAMED_INSIDE), inside that mall? ==")
            val pairs = ArrayList<Pair<Ov, Landmark>>()
            for (ov in places) {
                val ws = PlaceText.words(ov.name)
                if (ws.size < 3) continue
                val cands = lmCandidates(ov.name).filter { it.category == "mall" && it.hasOutline && it.boxDistanceM(ov.pos) < 30_000 }
                if (cands.isEmpty()) continue
                val h = LandmarkMatch.identify(ov.name, null, null, cands, LandmarkMatch.adminWords(ov.city)).filter { it.relation == LandmarkMatch.Relation.NAMED_INSIDE }
                if (h.size == 1) pairs += ov to h[0].landmark
            }
            fun tenantStats(label: String, ps: List<Pair<Ov, Landmark>>) {
                val ds = ps.map { (o, l) -> l.distanceM(o.pos) }
                val n = ds.size.toDouble()
                say("$label: n=${ds.size} inside ${"%.0f".format(100 * ds.count { it == 0.0 } / n)}%, <=75 m ${"%.0f".format(100 * ds.count { it <= 75 } / n)}%, " +
                    "<=150 m ${"%.0f".format(100 * ds.count { it <= 150 } / n)}%, >500 m ${"%.0f".format(100 * ds.count { it > 500 } / n)}%, p50 ${r0(pct(ds, 0.5))} m, p90 ${r0(pct(ds, 0.9))} m")
            }
            tenantStats("all tenant pairs", pairs)
            val sample = pairs.shuffled(Random(42)).take(300)
            tenantStats("random sample (seed 42)", sample)
            for ((o, l) in sample.take(12)) say("   \"${o.name}\" [${o.cat}] -> ${l.name}: ${r0(l.distanceM(o.pos))} m")

            say("\n== point businesses: OSM fuel stations with a brand vs nearest Overture station of that brand (<=500 m) ==")
            val ovFuel = places.filter { it.cat.contains("gas station") || it.cat.contains("gas_station") || it.cat.contains("fuel") }
            val fuelByBrand = ovFuel.groupBy { PlaceText.words(it.name).firstOrNull() ?: "" }
            val fd = ArrayList<Double>()
            for (l in all.filter { it.category == "fuel" && it.brand.isNotEmpty() }) {
                val b = PlaceText.words(l.brand).firstOrNull() ?: continue
                val near = fuelByBrand[b]?.minOfOrNull { Geo.distance(it.pos, l.rep) } ?: continue
                if (near <= 500) fd += near
            }
            say("pairs ${fd.size}: p50 ${r0(pct(fd, 0.5))} m, p75 ${r0(pct(fd, 0.75))} m, p90 ${r0(pct(fd, 0.9))} m, p95 ${r0(pct(fd, 0.95))} m, <=75 m ${"%.0f".format(100.0 * fd.count { it <= 75 } / fd.size)}%")

            say("\n== suspect coordinates ==")
            val sp = index.suspects
            val stacks = sp.filter { it.kind == "stack" }; val ph = sp.filter { it.kind == "placeholder" }
            fun insideAny(p: LatLng) = index.near(p, 0.0).any { it.hasOutline && it.contains(p) }
            say("stack points ${stacks.size}, inside some OSM landmark outline ${stacks.count { insideAny(it.pos) }}; " +
                "placeholder points ${ph.size}, inside an outline ${ph.count { insideAny(it.pos) }}")
        }
        say("\neval time ${(System.currentTimeMillis() - t0) / 1000} s")
        System.getenv("LANDMARK_EVAL_OUT")?.let { File(it).writeText(report.toString()) }
    }
}
