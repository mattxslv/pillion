package app.pillion.nav.js

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.AddressText
import app.pillion.nav.search.Classification
import app.pillion.nav.search.Confidence
import app.pillion.nav.search.Decision
import app.pillion.nav.search.DestCandidate
import app.pillion.nav.search.DestinationPlugins
import app.pillion.nav.search.ErrorCode
import app.pillion.nav.search.NameMatch
import app.pillion.nav.search.PersonalPlace
import app.pillion.nav.search.PersonalPlaces
import app.pillion.nav.search.PhPlaces
import app.pillion.nav.search.Place
import app.pillion.nav.search.PlaceKind
import app.pillion.nav.search.PlaceText
import app.pillion.nav.search.ShareCheck
import app.pillion.nav.search.SourceRef

/**
 * Finds the place a request names (Google Maps → Share → Waypoint, or typed text). Google/Apple positions may not
 * be used with our OpenStreetMap map (see MapLinks), so the shared NAME is matched in open data, strictly, and the
 * outcome is a set of CANDIDATES with evidence, classified by [Confidence] (docs/DESTINATION_MODEL.md):
 *  0. the rider's personal verified places (a name / alias match wins, no network needed);
 *  1. every source at once: the offline places pack (Overture), Nominatim and Photon (OpenStreetMap) and any
 *     plug-in [app.pillion.nav.search.CandidateSource]; ALL answers (or their deadlines) are awaited and sorted
 *     with stable keys, so network answer order never changes the outcome;
 *  2. records of the same place are merged per category tolerance and counted by UPSTREAM provider
 *     (Nominatim + Photon are one: OpenStreetMap);
 *  3. words of the request the match lacks are looked up as places ("Davao", "Fairview", "Cubao"): matches
 *     outside it are dropped; if none is left the name is searched again around that place ([ShareCheck]);
 *  4. a chain name that names no branch gives ALL credible branches to choose from (proximity only orders them);
 *     an area gives the area (needs confirmation); nothing found: the shared address (street level) as an
 *     approximate candidate, or an error with a distinct code. A network failure is never reported as not found.
 * Progress and decisions are logged ("nav: share …") for bug reports.
 */
object ShareResolver {
    /** Legacy result (shared directions' stops). [verified]: classification VERIFIED. */
    class Result(val pos: LatLng, val label: String, val verified: Boolean, val how: String, val alternatives: List<Place> = emptyList())

    /** A request to resolve: [queries] most specific first, the share's [name] line and [address] (may be ""). */
    class Request(val queries: List<String>, val name: String, val address: String)

    /** What a request resolved to: a [decision] (candidates, state, classification) or an error code + message. */
    class Outcome(val decision: Decision?, val errorCode: String?, val message: String, val how: String)

    /** The rider's personal verified places (set by PhoneNav.setPersonalPlaces). */
    var personal: List<PersonalPlace> = emptyList()

    private fun log(s: String) = NavHost.log("nav: share $s")

    // word -> anchor; null = "not a place". Only successful lookups are cached (a failure is never cached).
    private val anchorCache = HashMap<String, ShareCheck.Anchor?>()

    /** [word] as a town / district / province in the Philippines (Photon `place` objects). cb(anchor, lookupFailed). */
    fun anchor(word: String, cb: (ShareCheck.Anchor?, Boolean) -> Unit) {
        if (anchorCache.containsKey(word)) { cb(anchorCache[word], false); return }
        val url = "${Online.photon}api/?limit=6&osm_tag=place&bbox=116.9,4.5,126.7,21.2&q=${js("encodeURIComponent")(word) as String}"
        if (Online.isDown(url)) { anchorNominatim(word, cb); return }
        Online.fetchWithin(url, 8000) { body, code ->
            Online.markResult(url, code)
            if (body == null || code != 200) { anchorNominatim(word, cb); return@fetchWithin }
            var found: ShareCheck.Anchor? = null
            try {
                val fs = JSON.parse<dynamic>(body).features
                val want = PlaceText.squash(word)
                for (i in 0 until (fs.length as Int)) {
                    val p = fs[i].properties; val c = fs[i].geometry.coordinates
                    val nm = PlaceText.squash((p.name as String?) ?: continue)
                    // "Davao" = "Davao City"; otherwise the place's name must be the word itself.
                    if (nm != want && nm != want + "city" && nm != "cityof$want") continue
                    val type = (p.osm_value as String?) ?: ""
                    val r = ShareCheck.radiusKm(type) ?: continue
                    // Photon extent: [minLon, maxLat, maxLon, minLat] (the town's real bounds: SJDM is not Marilao).
                    val ex = p.extent
                    val bounds = if (ex != null && (ex.length as Int) == 4) doubleArrayOf((ex[3] as Number).toDouble(), (ex[0] as Number).toDouble(), (ex[1] as Number).toDouble(), (ex[2] as Number).toDouble()) else null
                    found = ShareCheck.Anchor(word, LatLng((c[1] as Number).toDouble(), (c[0] as Number).toDouble()), r, bounds, "photon", type)
                    break
                }
            } catch (e: Throwable) { cb(null, true); return@fetchWithin }
            anchorCache[word] = found
            cb(found, false)
        }
    }

    /** Same lookup on Nominatim (Photon down or rate-limited). cb(anchor, lookupFailed). */
    private fun anchorNominatim(word: String, cb: (ShareCheck.Anchor?, Boolean) -> Unit, waited: Int = 0) {
        val url = "${Online.nominatim}search?format=jsonv2&countrycodes=ph&limit=6&q=${js("encodeURIComponent")(word) as String}"
        if (Online.isDown(url)) { cb(null, true); return }
        // 1 request per second: wait for the next slot (bounded; the request's deadline still applies).
        if (!Online.nominatimSlot()) {
            if (waited > 8000) { cb(null, true); return }
            Online.after(1200) { anchorNominatim(word, cb, waited + 1200) }; return
        }
        Online.fetchWithin(url, 8000) { body, code ->
            Online.markResult(url, code)
            if (body == null || code != 200) { cb(null, true); return@fetchWithin }
            var found: ShareCheck.Anchor? = null
            try {
                val arr = JSON.parse<dynamic>(body)
                val want = PlaceText.squash(word)
                for (i in 0 until (arr.length as Int)) {
                    val r = arr[i]
                    val cat = (r.category as String?) ?: ""
                    if (cat != "place" && cat != "boundary") continue
                    val nm = PlaceText.squash((r.name as String?) ?: continue)
                    if (nm != want && nm != want + "city" && nm != "cityof$want") continue
                    val type = (r.addresstype as String?) ?: (r.type as String?) ?: ""
                    val rad = ShareCheck.radiusKm(type) ?: continue
                    // Nominatim boundingbox: [minLat, maxLat, minLon, maxLon] as strings.
                    val bb = r.boundingbox
                    val bounds = if (bb != null && (bb.length as Int) == 4) doubleArrayOf((bb[0] as String).toDouble(), (bb[2] as String).toDouble(), (bb[1] as String).toDouble(), (bb[3] as String).toDouble()) else null
                    found = ShareCheck.Anchor(word, LatLng((r.lat as String).toDouble(), (r.lon as String).toDouble()), rad, bounds, "nominatim", type)
                    break
                }
            } catch (e: Throwable) { cb(null, true); return@fetchWithin }
            anchorCache[word] = found
            cb(found, false)
        }
    }

    /** Anchors for a match's missing words. cb(anchors, someLookupFailed). */
    private fun anchors(missing: List<String>, tokens: List<String>, cb: (List<ShareCheck.Anchor>, Boolean) -> Unit) {
        val qs = ShareCheck.anchorQueries(missing, tokens)
        val out = ArrayList<ShareCheck.Anchor>()
        var failed = false
        fun next(i: Int) {
            if (i == qs.size) { cb(out, failed); return }
            anchor(qs[i]) { a, f -> if (a != null) out += a; failed = failed || f; next(i + 1) }
        }
        next(0)
    }

    // ------------------------------------------------------------------ gathering

    /** Every source's answer for one query: places (stable order) and the sources that failed to answer. */
    private class Gathered(val places: List<Place>, val failed: List<String>) {
        val osmFailed: Boolean get() = "nominatim" in failed && "photon" in failed
    }

    /**
     * All sources for [query] near [near] (shared-name rules), waiting for every one of them (or its deadline).
     * The merged list is sorted by [Place.RANK]: the same answers in any arrival order give the same list.
     */
    private fun gather(query: String, near: LatLng?, cb: (Gathered) -> Unit) {
        val local = OfflinePlaces.search(query, near, 12, exact = true)
        val plugins = DestinationPlugins.sources.toList()
        val parts = arrayOfNulls<List<Place>>(2 + plugins.size)
        val failed = ArrayList<String>()
        var left = parts.size
        fun done(i: Int, list: List<Place>, f: Boolean, name: String) {
            if (parts[i] != null) return
            parts[i] = list; if (f) failed += name
            if (--left > 0) return
            val all = (local + parts.flatMap { it ?: emptyList() }).sortedWith(Place.RANK)
            cb(Gathered(all, failed.sorted()))
        }
        // An exact offline match only waits briefly for the cross-check (no signal must not mean a 12 s wait).
        val wait = if (local.any { it.missing.isEmpty() }) 4000 else 12_000
        Online.nominatimQuery(query, near, exact = true, timeoutMs = wait) { l, f -> done(0, l, f, "nominatim") }
        Online.photonQuery(query, near, exact = true, timeoutMs = wait) { l, f -> done(1, l, f, "photon") }
        plugins.forEachIndexed { i, s ->
            try { s.search(query, near) { l, f -> done(2 + i, l, f, s.name) } } catch (e: Throwable) { done(2 + i, emptyList(), true, s.name) }
        }
    }

    /** Records of one place (several sources, within the category's tolerance). */
    private class Cluster(val places: ArrayList<Place>) {
        val first: Place get() = places[0]
        /** Words missing from EVERY record (a word one source has counts as present). */
        val missing: List<String> get() = first.missing.filter { m -> places.all { m in it.missing } }
    }

    private fun sameName(a: Place, b: Place): Boolean {
        val x = PlaceText.squash(a.name); val y = PlaceText.squash(b.name)
        return x == y || (x.length >= 5 && y.contains(x)) || (y.length >= 5 && x.contains(y)) ||
            (x.length >= 6 && y.length >= 6 && (x.contains(y.take(6)) || y.contains(x.take(6))))
    }

    private fun cluster(places: List<Place>): List<Cluster> {
        val out = ArrayList<Cluster>()
        for (p in places) {
            val c = out.firstOrNull { c -> sameName(c.first, p) &&
                Geo.distance(c.first.pos, p.pos) <= maxOf(Confidence.toleranceM(c.first.category), Confidence.toleranceM(p.category)) }
            if (c != null) c.places += p else out += Cluster(arrayListOf(p))
        }
        return out
    }

    /** The candidate for a cluster, with the evidence the plug-ins and the request give. */
    private fun build(cl: Cluster, match: NameMatch, missing: List<String>, addr: AddressText.Parsed?): DestCandidate {
        val p = cl.first
        val refs = cl.places.map { SourceRef(Confidence.srcKey(it.source), it.id, it.pos, Confidence.upstreamOf(it.upstream.ifEmpty { it.source })) }
            .distinctBy { "${it.src}|${it.id}|${it.pos.lat}|${it.pos.lon}" }.toMutableList()
        val mine = PersonalPlaces.near(p.pos, p.name, personal)
        if (mine != null) refs += SourceRef("personal", mine.id, mine.pos, "personal")
        fun field(f: (Place) -> String) = cl.places.map(f).firstOrNull { it.isNotEmpty() } ?: ""
        val c = DestCandidate(p.name, mine?.pos ?: p.pos, Confidence.kindOf(p.category), match, refs, p.category,
            field { it.street.ifEmpty { it.address.substringBefore(", ", "") } }, field { it.city }, field { it.barangay }, field { it.province }, missing)
        if (mine != null) { c.personalId = mine.id; c.verifiedAt = mine.verifiedAt.ifEmpty { null } }
        val ev = DestinationPlugins.evidence
        try {
            c.property = ev.property(c.name, c.category, c.pos)
            ev.adminAt(c.pos)?.let { a ->
                if (c.barangay.isEmpty()) c.barangay = a.barangay ?: ""
                if (c.city.isEmpty()) c.city = a.city ?: ""
                if (c.province.isEmpty()) c.province = a.province ?: ""
            }
        } catch (e: Throwable) { log("evidence plug-in failed: ${e.message}") }
        c.addressAgreement = addressAgreement(addr, c)
        return c
    }

    /** Shared street address vs the candidate's street: 1 all street words there, 0.5 some, 0.2 none, null = nothing to compare. */
    private fun addressAgreement(addr: AddressText.Parsed?, c: DestCandidate): Double? {
        if (addr == null || c.street.isEmpty()) return null
        val ws = addr.streetWords.filter { it !in PlaceText.GENERIC && it.length >= 3 && !it.all { ch -> ch.isDigit() } }
        if (ws.isEmpty()) return null
        val st = PlaceText.lowerFold(c.street)
        val hit = ws.count { PlaceText.wordEq(st, it) || PlaceText.joinedWordsHit(c.street, it) }
        return when { hit == ws.size -> 1.0; hit > 0 -> 0.5; else -> 0.2 }
    }

    // ------------------------------------------------------------------ resolving

    /** Longest a request may take before giving up (the phone shows "Finding shared place…" meanwhile). */
    const val DEADLINE_MS = 20_000

    /** Partial matches (words missing) whose missing words are looked up as places, per query. */
    const val MAX_PARTIAL = 3

    /**
     * Resolve [req] near [near] (the rider, or null: search still works, the list is then ordered by town / name).
     * [alive]: false once a newer request replaced this one (work stops, nothing is reported). cb exactly once.
     */
    fun resolveRequest(req: Request, near: LatLng?, alive: () -> Boolean = { true }, cbIn: (Outcome) -> Unit) {
        val qs = req.queries.map { it.trim() }.filter { it.isNotEmpty() && !app.pillion.nav.search.MapLinks.isPlaceholderName(it) }.distinct()
        val address = req.address.trim()
        val addr = if (address.isNotEmpty()) AddressText.parse(address) else null
        // Text that decides whether a branch is named: the name plus the street (or else the town) of the address.
        val requestText = listOf(req.name.ifEmpty { qs.firstOrNull()?.substringBefore(",") ?: "" },
            addr?.street?.takeIf { it.isNotEmpty() } ?: addr?.city ?: "").filter { it.isNotEmpty() }.joinToString(" ")
            .ifEmpty { qs.firstOrNull() ?: "" }
        var finished = false
        val cb: (Outcome) -> Unit = { o -> if (!finished) { finished = true; if (alive()) cbIn(o) else log("result dropped (a newer request came in)") } }
        fun live() = !finished && alive()

        // 0. Personal verified places.
        val pm = PersonalPlaces.match(req.name.ifEmpty { qs.firstOrNull()?.substringBefore(",") ?: "" }, (qs + address).joinToString(" "), personal)
        pm.firstOrNull { it.strong }?.let { m ->
            log("found: personal place ${m.place.name} (${m.place.id})")
            cb(Outcome(Confidence.single(PersonalPlaces.candidate(m.place, true)), null, "", "personal")); return
        }
        val weakPersonal = pm.map { PersonalPlaces.candidate(it.place, false) }
        if (qs.isEmpty() && address.isEmpty()) {
            if (weakPersonal.isNotEmpty()) { cb(Outcome(Confidence.decide(weakPersonal, requestText, near), null, "", "personal")); return }
            cb(Outcome(null, ErrorCode.MISSING_INFO, "nothing to search in that share", "")); return
        }

        var lastProblem = ""
        var problemCode = ErrorCode.NOT_FOUND
        var networkMissed = false
        Online.after(DEADLINE_MS) {
            if (live()) { log("gave up after ${DEADLINE_MS / 1000} s"); cb(Outcome(null, ErrorCode.NETWORK_UNAVAILABLE, "search took too long (slow connection), try again", "")) }
        }
        fun finish(cands: List<DestCandidate>, how: String) {
            val d = Confidence.decide(cands + weakPersonal, requestText, near)
            if (d.state == "needs_choice") log("NOT SURE: ${d.candidates.size} candidates (${d.reasons.firstOrNull()?.code}): " +
                d.candidates.take(4).joinToString(" | ") { "${it.label()} (${it.sources.joinToString("+") { s -> s.src }})" })
            else d.selected?.let { c -> log("found: ${c.label()} (${c.sources.joinToString("+") { it.src }}) ${c.classification}" +
                (if (c.reasons.isEmpty()) "" else " [${c.reasons.joinToString(",") { it.code }}]")) }
            cb(Outcome(d, null, "", how))
        }
        fun failNothing() {
            if (weakPersonal.isNotEmpty()) { finish(emptyList(), "personal"); return }
            val what = qs.firstOrNull()?.take(28) ?: address.take(28)
            if (lastProblem.isNotEmpty()) cb(Outcome(null, problemCode, lastProblem, ""))
            else if (networkMissed) cb(Outcome(null, ErrorCode.NETWORK_UNAVAILABLE, "couldn't search for \"$what\" (no connection)", ""))
            else cb(Outcome(null, ErrorCode.NOT_FOUND, "no place found for \"$what\"", ""))
        }
        fun fallback() {
            if (!live()) return
            if (address.isBlank() || addr == null) { failNothing(); return }
            log("not found by name, trying the address: $address")
            // 1. Other places listed at the same house number and street (Overture): the spot, approximately.
            if (addr.number.isNotEmpty()) {
                val same = OfflinePlaces.atAddress(addr.number, addr.streetWords, near)
                if (same.isNotEmpty()) {
                    val n = same.first()
                    log("ADDRESS MATCH: ${addr.number} ${addr.streetWords.joinToString(" ")} = ${n.label()} (${n.source}) APPROXIMATE")
                    val c = DestCandidate("≈ ${addr.number} ${addr.street} (at ${n.name.take(24)})", n.pos, PlaceKind.ADDRESS, NameMatch.ADDRESS_AT,
                        listOf(SourceRef(Confidence.srcKey(n.source), n.id, n.pos, Confidence.upstreamOf(n.upstream.ifEmpty { n.source }))),
                        n.category, n.street, n.city)
                    finish(listOf(c), "same address"); return
                }
            }
            // 2. The street itself (OpenStreetMap), the piece in the shared district when the street is long.
            val q = listOf(addr.number, addr.street).filter { it.isNotEmpty() }.joinToString(" ")
            val qd = if (addr.district.isNotEmpty()) "$q, ${addr.district}" else q
            Online.search(if (qd.isNotEmpty()) qd else address, near) { pos, lbl ->
                if (!live()) return@search
                if (pos == null) {
                    if (Online.isDown(Online.photon) && Online.isDown(Online.nominatim)) networkMissed = true
                    failNothing(); return@search
                }
                log("APPROXIMATE (street only): $lbl")
                val c = DestCandidate("≈ $lbl", pos, PlaceKind.STREET, NameMatch.STREET_ONLY,
                    listOf(SourceRef("geocoder", "", pos, "unknown")), "street", addr.street, addr.city)
                finish(listOf(c), "address only")
            }
        }

        /** The name searched around [a] (e.g. Davao); only matches inside it count. */
        fun aroundAnchor(query: String, a: ShareCheck.Anchor, cb2: (List<DestCandidate>, Boolean) -> Unit) {
            log("searching \"$query\" around ${a.word}")
            gather(query, a.pos) { g ->
                if (!live()) { log("result dropped (a newer request came in)"); return@gather }
                val inside = cluster(g.places).filter { cl ->
                    a.contains(cl.first.pos) && cl.missing.all { m -> a.word.split(' ').contains(m) || ShareCheck.anchorQueries(listOf(m)).isEmpty() }
                }.take(10).map { cl ->
                    build(cl, NameMatch.FULL, emptyList(), addr).also { it.adminInside = true; it.verifiedWords += cl.missing }
                }
                if (inside.isEmpty()) log("nothing named \"$query\" in ${a.word}${if (g.osmFailed) " (online search failed)" else ""}")
                cb2(inside, g.osmFailed)
            }
        }

        var searchQuery: (Int) -> Unit = {}
        fun tryQuery(qi: Int) {
            if (!live()) return
            // A query naming a town was rejected ("not in Davao"): the shorter queries (the bare brand) would
            // find any other branch, so they are skipped; only the address fallback is left.
            if (qi >= qs.size || (qi > 0 && lastProblem.isNotEmpty())) { fallback(); return }
            if (qi == 0) {
                // A shared AREA ("Cubao, Quezon City, Metro Manila"): the town / district itself (OpenStreetMap), not
                // a shop that happens to have the area in its name. Its point is a centre: never presented as exact.
                val head = qs[0].substringBefore(",").trim()
                if (head.isNotEmpty() && PlaceText.tokens(head).size <= 3) {
                    anchor(PlaceText.lowerFold(head)) { a, _ ->
                        if (!live()) return@anchor
                        if (a != null) {
                            log("found: area ${a.word} (OpenStreetMap place) — NOT SURE: area, centre point")
                            val c = DestCandidate(head, a.pos, PlaceKind.AREA, NameMatch.PLACE_NAME, listOf(SourceRef(a.source, "", a.pos, "osm")),
                                a.placeType.ifEmpty { "area" }, "", qs[0].substringAfter(",", "").trim().substringBefore(",").trim())
                            c.centroid = true
                            near?.let { c.distanceKm = Geo.distance(it, c.pos) / 1000.0 }
                            cb(Outcome(Confidence.single(c), null, "", "area"))
                        } else searchQuery(qi)
                    }
                    return
                }
            }
            searchQuery(qi)
        }
        searchQuery = fun(qi: Int) {
            val q = qs[qi]
            val tokens = PlaceText.tokens(q)
            log("searching \"$q\"")
            gather(q, near) { g ->
                if (!live()) { log("result dropped (a newer request came in)"); return@gather }
                if (qi == 0 && g.osmFailed && g.places.isEmpty()) networkMissed = true
                val clusters = cluster(g.places).take(10)
                if (clusters.isEmpty()) { log("no match for \"$q\""); tryQuery(qi + 1); return@gather }
                val credible = ArrayList<DestCandidate>()
                var rejectedBy: ShareCheck.Anchor? = null
                var partialSeen = 0
                fun check(ci: Int) {
                    if (!live()) return
                    if (ci >= clusters.size) {
                        if (credible.isNotEmpty()) { finish(credible, "name"); return }
                        val a = rejectedBy
                        if (a == null) { tryQuery(qi + 1); return }
                        aroundAnchor(q, a) { found, netFailed ->
                            if (found.isNotEmpty()) { finish(found, "name + place"); return@aroundAnchor }
                            val town = a.word.replaceFirstChar { it.uppercase() }
                            // Only the offline pack could be searched there: "not found" would not be the truth.
                            lastProblem = if (netFailed) "couldn't search for \"${q.take(28)}\" in $town (no connection)"
                                else "couldn't find \"${q.take(28)}\" in $town"
                            problemCode = if (netFailed) ErrorCode.NETWORK_UNAVAILABLE else ErrorCode.NOT_FOUND
                            tryQuery(qi + 1)
                        }
                        return
                    }
                    val cl = clusters[ci]
                    val missing = cl.missing
                    if (missing.isEmpty()) { credible += build(cl, NameMatch.FULL, emptyList(), addr); check(ci + 1); return }
                    // Place lookups are sequential network calls: only the best MAX_PARTIAL partial matches are
                    // checked (by rank, so the cut is deterministic); full matches are all kept (chain branches).
                    if (partialSeen++ >= MAX_PARTIAL) { check(ci + 1); return }
                    // Offline admin areas first (AdminAreas plug-in), else the online place lookup.
                    val placeWords = ShareCheck.anchorQueries(missing, tokens)
                    val offline = placeWords.mapNotNull { w -> try { DestinationPlugins.evidence.inAdmin(w, cl.first.pos)?.let { w to it } } catch (e: Throwable) { null } }
                    if (offline.any { it.second }) {
                        val inWords = offline.filter { it.second }.map { it.first }
                        val verified = missing.filter { m -> inWords.any { w -> w.split(' ').contains(m) || ShareCheck.ALIASES[m] == w } }
                        val rest = missing - verified.toSet()
                        credible += build(cl, if (rest.isEmpty()) NameMatch.FULL else NameMatch.DESCRIPTIVE_MISSING, rest, addr)
                            .also { it.adminInside = true; it.verifiedWords += verified }
                        check(ci + 1); return
                    }
                    anchors(missing, tokens) { an, failed ->
                        if (!live()) return@anchors
                        when (ShareCheck.verdict(cl.first.pos, an)) {
                            ShareCheck.Verdict.ACCEPT -> {
                                val inside = an.filter { it.contains(cl.first.pos) }
                                val verified = missing.filter { m -> inside.any { a -> a.word.split(' ').contains(m) || ShareCheck.ALIASES[m] == a.word } }
                                val rest = missing - verified.toSet()
                                log("in ${inside.joinToString { it.word }}: ${cl.first.label()} (${cl.first.source})")
                                credible += build(cl, if (rest.isEmpty()) NameMatch.FULL else NameMatch.DESCRIPTIVE_MISSING, rest, addr)
                                    .also { it.adminInside = true; it.verifiedWords += verified }
                            }
                            ShareCheck.Verdict.UNVERIFIED -> if (failed && placeWords.any { PhPlaces.isPlace(it) }) {
                                // A town / province word ("Davao") that could not be checked (no connection): the match
                                // may be another branch. Not used.
                                log("not used: ${cl.first.label()} (${cl.first.source}): town words $missing could not be checked (no connection)")
                                lastProblem = "couldn't check the town in \"${q.take(28)}\" (no connection)"
                                problemCode = ErrorCode.NETWORK_UNAVAILABLE
                            } else {
                                // Missing words name no place (descriptions such as "Tempura"), or could not be checked.
                                log("words not in its name: $missing${if (failed) " (place lookup failed)" else ""}: ${cl.first.label()}")
                                credible += build(cl, if (failed) NameMatch.UNCHECKED_MISSING else NameMatch.DESCRIPTIVE_MISSING, missing, addr)
                            }
                            ShareCheck.Verdict.REJECT -> {
                                log("rejected ${cl.first.label()} (${cl.first.source}): not in ${an.joinToString { it.word }}")
                                if (rejectedBy == null) rejectedBy = an.first()
                            }
                        }
                        check(ci + 1)
                    }
                }
                check(0)
            }
        }
        tryQuery(0)
    }

    /**
     * Legacy entry (stops of shared directions): the single candidate's position, or null when the request is
     * ambiguous (a branch is never guessed) or failed. cb(result) or cb(null, message).
     */
    fun resolve(queries: List<String>, address: String, near: LatLng?, cb: (Result?, String) -> Unit) {
        resolveRequest(Request(queries, queries.firstOrNull()?.substringBefore(",")?.trim() ?: "", address), near) { o ->
            val d = o.decision
            val c = d?.selected
            if (d == null || c == null) cb(null, o.message.ifEmpty { d?.message ?: "not found" })
            else cb(Result(c.pos, c.label(), d.classification == Classification.VERIFIED, o.how), "")
        }
    }
}
