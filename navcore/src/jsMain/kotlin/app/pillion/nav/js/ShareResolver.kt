package app.pillion.nav.js

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.AddressText
import app.pillion.nav.search.AdminArea
import app.pillion.nav.search.AdminAreas
import app.pillion.nav.search.PhAddress
import app.pillion.nav.search.PropertyEvidence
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
    private fun gather(query: String, near: LatLng?, useNominatim: Boolean = true, name: String = "", live: () -> Boolean, cb: (Gathered) -> Unit) {
        // Offline: the query, and the bare name too (cheap): with the town in the query, shops named "X <name> <town>"
        // outscore the place itself, whose town is only in its city field, and the 12-result cut drops it.
        // [perf] = OfflinePlaces.search, run a slice at a time (Work) so the dash keeps drawing.
        val jq = OfflinePlaces.SearchJob(query, near, 12, exact = true)
        val jn = if (name.isNotBlank() && PlaceText.squash(name) != PlaceText.squash(query)) OfflinePlaces.SearchJob(name, near, 8, exact = true) else null
        Work.submit(Work.seq(listOfNotNull(jq, jn)), live) { gatherOnline(query, near, useNominatim, PlaceText.dedupe((jq.result + (jn?.result ?: emptyList())).sortedWith(Place.RANK)), cb) }
    }

    private fun gatherOnline(query: String, near: LatLng?, useNominatim: Boolean, local: List<Place>, cb: (Gathered) -> Unit) {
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
        // Nominatim (1 request/s) only for a request's first search: the later ones (shorter name, around the named
        // town) use Photon and the offline pack, instead of waiting a second for Nominatim's next slot every time.
        if (useNominatim) Online.nominatimQuery(query, near, exact = true, timeoutMs = wait) { l, f -> done(0, l, f, "nominatim") }
        else done(0, emptyList(), true, "nominatim")   // (not asked: only Photon can answer online)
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

    /**
     * Two records name the same place: the same letters, or one name is the other plus only generic / outlet / place
     * words ("SM City North EDSA" = "SM North EDSA"). A tenant ("Starbucks Ayala Malls Feliz") is NOT its mall.
     */
    private fun sameName(a: Place, b: Place): Boolean {
        val x = PlaceText.squash(a.name); val y = PlaceText.squash(b.name)
        if (x == y) return true
        val ta = PlaceText.tokens(a.name).toSet(); val tb = PlaceText.tokens(b.name).toSet()
        fun minor(w: String) = w in PlaceText.GENERIC || w in MINOR_WORDS || PhPlaces.isPlace(w) || w.any { it.isDigit() } || w.length < 3
        return (ta - tb).all { minor(it) } && (tb - ta).all { minor(it) } && ta.intersect(tb).any { !minor(it) }
    }

    /** Words that don't change which place a name means (outlet / branch descriptors). */
    private val MINOR_WORDS = setOf("mall", "malls", "branch", "main", "official", "inc", "corp", "center", "centre", "store", "shop",
        "restaurant", "resto", "cafe", "hospital", "school", "college", "university", "church", "parish", "office", "station")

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

    /** Candidates given the landmark position check, per request. */
    const val MAX_CHECKS = 4

    /** Partial matches (words missing) whose missing words are looked up as places, per query. */
    const val MAX_PARTIAL = 3

    /**
     * Resolve [req] near [near] (the rider, or null: search still works, the list is then ordered by town / name).
     * [alive]: false once a newer request replaced this one (work stops, nothing is reported). cb exactly once.
     */
    fun resolveRequest(req: Request, near: LatLng?, alive: () -> Boolean = { true }, cbIn: (Outcome) -> Unit) {
        // [perf] the offline admin / name tables are built a slice at a time first (once; seconds without JIT).
        Work.submit(OfflinePlaces.warmUp(), alive) { resolveNow(req, near, alive, cbIn) }
    }

    private fun resolveNow(req: Request, near: LatLng?, alive: () -> Boolean, cbIn: (Outcome) -> Unit) {
        val qs = req.queries.map { it.trim() }.filter { it.isNotEmpty() && !app.pillion.nav.search.MapLinks.isPlaceholderName(it) }.distinct()
        val address = req.address.trim()
        val addr = if (address.isNotEmpty()) AddressText.parse(address) else null
        // Text that decides whether a branch is named: the name plus the street (or else the town) of the address.
        val requestText = listOf(req.name.ifEmpty { qs.firstOrNull()?.substringBefore(",") ?: "" },
            addr?.street?.takeIf { it.isNotEmpty() } ?: addr?.city ?: "").filter { it.isNotEmpty() }.joinToString(" ")
            .ifEmpty { qs.firstOrNull() ?: "" }
        // Admin context of the request (PhAddress: barangay, district, city, province of the shared address).
        // No address: a town the name itself names ("estrella hospital silang", "SM City Dasmariñas"), if unambiguous.
        val hints = addr?.parts?.let { p -> listOf(p.barangay, p.district, p.city, p.province) }?.filter { it.isNotEmpty() }?.distinct()?.ifEmpty { null }
            ?: listOfNotNull(trailingTown(req.name.ifEmpty { qs.firstOrNull() ?: "" }))
        var finished = false
        val deliver: (Outcome) -> Unit = { o -> if (alive()) cbIn(o) else log("result dropped (a newer request came in)") }
        // [perf] the arrival plan (run with the outcome) reads the landmark tiles around the place: loaded first, a slice at a time.
        val cb: (Outcome) -> Unit = { o -> if (!finished) { finished = true; val sel = o.decision?.selected
            if (sel != null) Work.submit(LandmarkPack.prepare(listOf(sel.pos))) { deliver(o) } else deliver(o) } }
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
        // [perf] The deadline is for a slow network: while the request's own offline work is still queued (Work, a slice
        // per dash frame) it waits for that work (at most 40 s more), so a slow phone never turns into "no connection".
        var extra = 0
        fun deadline() {
            if (!live()) return
            if (Work.busy && extra < 40_000) { extra += 500; Online.after(500) { deadline() }; return }
            log("gave up after ${DEADLINE_MS / 1000} s"); cb(Outcome(null, ErrorCode.NETWORK_UNAVAILABLE, "search took too long (slow connection), try again", ""))
        }
        Online.after(DEADLINE_MS) { deadline() }
        fun finish(cands0: List<DestCandidate>, how: String) = enrich(cands0, hints, req.name.ifEmpty { qs.firstOrNull()?.substringBefore(",") ?: "" }, near, ::live) { cands ->
            val d = Confidence.decide(cands + weakPersonal, requestText, near, req.name.ifEmpty { qs.firstOrNull()?.substringBefore(",") ?: "" },
                addr?.let { "${it.number} ${it.street}".trim() } ?: "")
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
        /** A fallback position outside every town the shared address names (admin polygons): not that address. */
        fun outsideHints(p: LatLng): Boolean {
            if (hints.isEmpty()) return false
            val ms = hints.map { h -> try { DestinationPlugins.evidence.adminMatch(h, p, hints - h) } catch (e: Throwable) { null } }
            return ms.none { it != null && it > 0 } && ms.any { it == 0 }
        }
        var fallbackWarm = false
        fun fallback() {
            if (!live()) return
            if (address.isBlank() || addr == null) { failNothing(); return }
            // [perf] atAddress reads the place tiles around the rider: loaded first, a slice at a time.
            if (addr.number.isNotEmpty() && !fallbackWarm) { fallbackWarm = true; Work.submit(OfflinePlaces.prepareFor(near), ::live) { fallback() }; return }
            log("not found by name, trying the address: $address")
            // 1. Other places listed at the same house number and street (Overture): the spot, approximately.
            if (addr.number.isNotEmpty()) {
                val same = OfflinePlaces.atAddress(addr.number, addr.streetWords, near).filter { !outsideHints(it.pos) }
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
                if (outsideHints(pos)) { log("street match $lbl is outside ${hints.joinToString()}: not used"); failNothing(); return@search }
                // The geocoder's last resort is any weak match: the street's own words must be in what it found.
                val sw = PlaceText.tokens(addr.street).filter { it !in PlaceText.GENERIC && !it.any { ch -> ch.isDigit() } && it.length >= 3 }
                val lf = PlaceText.lowerFold(lbl)
                if (sw.isNotEmpty() && !sw.all { PlaceText.wordEq(lf, it) || PlaceText.joinedWordsHit(lbl, it) }) {
                    log("street match $lbl lacks the street's words $sw: not used"); failNothing(); return@search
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
            gather(query, a.pos, useNominatim = false, live = ::live) { g ->
                if (!live()) { log("result dropped (a newer request came in)"); return@gather }
                val inside = cluster(g.places).filter { cl ->
                    a.contains(cl.first.pos) && cl.missing.all { m -> a.word.split(' ').contains(m) || ShareCheck.anchorQueries(listOf(m)).isEmpty() } &&
                        (try { DestinationPlugins.evidence.adminMatch(a.word, cl.first.pos, hints) } catch (e: Throwable) { null }) != 0
                }.take(10).map { cl ->
                    build(cl, NameMatch.FULL, emptyList(), addr).also { it.adminInside = true; it.verifiedWords += cl.missing }
                }
                if (inside.isEmpty()) log("nothing named \"$query\" in ${a.word}${if (g.osmFailed) " (online search failed)" else ""}")
                cb2(inside, g.osmFailed)
            }
        }

        var searchQuery: (Int) -> Unit = {}
        var areasWarm = false
        fun tryQuery(qi: Int) {
            if (!live()) return
            // A query naming a town was rejected ("not in Davao"): the shorter queries (the bare brand) would
            // find any other branch, so they are skipped; only the address fallback is left.
            if (qi >= qs.size || (qi > 0 && lastProblem.isNotEmpty())) { fallback(); return }
            if (qi == 0) {
                // A shared AREA ("Cubao, Quezon City, Metro Manila"): the town / district itself (OpenStreetMap), not
                // a shop that happens to have the area in its name. Its point is a centre: never presented as exact.
                val head = qs[0].substringBefore(",").trim()
                val headCtx = (qs[0].substringAfter(",", "").split(',').map { it.trim() }.filter { it.isNotEmpty() } + hints).distinct()
                val areas = if (head.isNotEmpty() && PlaceText.tokens(head).size <= 4) offlineAreas(head, headCtx) else emptyList()
                // [perf] interiorPoint reads the landmark tiles at a town's centre: loaded first, a slice at a time.
                val cityAreas = areas.filter { it.level == AdminAreas.CITY && LandmarkPack.available() }
                if (areas.size == 1 && cityAreas.isNotEmpty() && !areasWarm) {
                    areasWarm = true
                    Work.submit(Work.seq(cityAreas.map { LandmarkPack.prepare(listOf(it.center)) }), ::live) { tryQuery(qi) }
                    return
                }
                fun areaCand(a: AdminArea): DestCandidate {
                    val pt = interiorPoint(a)
                    val chainNames = try { OfflinePlaces.adminAreas()!!.chain(a).drop(1).map { it.name } } catch (e: Throwable) { emptyList() }
                    val c = DestCandidate(head, pt, PlaceKind.AREA, NameMatch.PLACE_NAME,
                        listOf(SourceRef(if (a.isDistrict) "osm" else "admin", a.psgc.ifEmpty { "admin/${a.id}" }, pt, if (a.isDistrict) "osm" else "codab")),
                        a.kind.ifEmpty { "area" }, "", chainNames.firstOrNull() ?: headCtx.firstOrNull() ?: "", "", chainNames.getOrNull(1) ?: "")
                    c.centroid = true
                    near?.let { c.distanceKm = Geo.distance(it, c.pos) / 1000.0 }
                    return c
                }
                if (areas.size == 1) {
                    log("found: area ${areas[0].name} (admin areas) — NOT SURE: area, centre point")
                    cb(Outcome(Confidence.single(areaCand(areas[0])), null, "", "area")); return
                }
                if (areas.size > 1) {
                    // Several places of that name (San Isidro, Malanday): the rider chooses; proximity only orders.
                    fun areasDone(cs: List<DestCandidate>) {
                        for (c in cs) Confidence.assess(c)
                        val ordered = Confidence.order(cs, near).take(10)
                        ordered.forEachIndexed { i, c -> c.id = "c${i + 1}" }
                        log("NOT SURE: ${areas.size} areas named $head: " + ordered.take(4).joinToString(" | ") { it.label() })
                        val rs = listOf(app.pillion.nav.search.Reason(app.pillion.nav.search.ReasonCode.AREA_RESULT, "Several places are called \"$head\": choose one"))
                        cb(Outcome(app.pillion.nav.search.Decision("needs_choice", app.pillion.nav.search.Classification.NEEDS_CONFIRMATION, ordered, null, rs,
                            ordered[0].dims, ErrorCode.AMBIGUOUS, "Several places are called $head"), null, "", "area"))
                    }
                    // [perf] one area per Work slice, its landmark tiles (interiorPoint) loaded first.
                    val cs = ArrayList<DestCandidate>()
                    fun next(i: Int) {
                        if (i >= areas.size) { areasDone(cs); return }
                        val a = areas[i]
                        val warm = if (a.level == AdminAreas.CITY && LandmarkPack.available()) LandmarkPack.prepare(listOf(a.center)) else Work.Job { true }
                        Work.submit(warm, ::live) { cs += areaCand(a); next(i + 1) }
                    }
                    next(0); return
                }
                // The admin pack knows every town / barangay and the OSM districts: no online area lookup then, except for
                // informal districts it lacks (Ortigas Center, Divisoria). Without it (old pack): the online lookup,
                // unless the offline pack already has a place of exactly that name (no wait for a hanging server).
                val askOnline = if (OfflinePlaces.adminAreas() != null) PhAddress.isInformalDistrict(head)
                    else OfflinePlaces.search(head, near, 4, exact = true).none { PlaceText.squash(it.name) == PlaceText.squash(head) }
                if (askOnline && head.isNotEmpty() && PlaceText.tokens(head).size <= 3) {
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
            gather(q, near, useNominatim = qi == 0, name = req.name, live = ::live) { g ->
                if (!live()) { log("result dropped (a newer request came in)"); return@gather }
                if (qi == 0 && g.osmFailed && g.places.isEmpty()) networkMissed = true
                val clusters = cluster(g.places).take(16)
                if (clusters.isEmpty()) { log("no match for \"$q\""); tryQuery(qi + 1); return@gather }
                val credible = ArrayList<DestCandidate>()
                var rejectedBy: ShareCheck.Anchor? = null
                var partialSeen = 0
                // [perf] one cluster per Work slice (admin polygons, place lookups).
                var checkNow: (Int) -> Unit = {}
                fun check(ci: Int) = Work.later(::live) { checkNow(ci) }
                checkNow = fun(ci: Int) {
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
                    val offline = placeWords.mapNotNull { w -> try { DestinationPlugins.evidence.adminMatch(w, cl.first.pos, hints)?.let { w to it } } catch (e: Throwable) { null } }
                    if (offline.any { it.second > 0 }) {
                        val inWords = offline.filter { it.second > 0 }.map { it.first }
                        val verified = missing.filter { m -> inWords.any { w -> w.split(' ').contains(m) || ShareCheck.ALIASES[m] == w } }
                        val rest = missing - verified.toSet()
                        credible += build(cl, if (rest.isEmpty()) NameMatch.FULL else NameMatch.DESCRIPTIVE_MISSING, rest, addr)
                            .also { it.adminInside = true; it.adminLevel = offline.maxOf { o -> o.second }; it.verifiedWords += verified }
                        check(ci + 1); return
                    }
                    // A town / province / district the match is clearly outside of (admin polygons): the wrong branch.
                    // (Barangay names repeat everywhere and appear in business names: they may confirm, never reject.)
                    val outside = offline.filter { it.second == 0 }.map { it.first }.firstOrNull { w -> townAnchor(w, hints) != null }
                    if (outside != null) {
                        log("rejected ${cl.first.label()} (${cl.first.source}): not in $outside (admin areas)")
                        if (rejectedBy == null) rejectedBy = townAnchor(outside, hints)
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
     * The admin areas a request's head names exactly ("Cubao", "Silang" + "Cavite", "Fairview" + "Quezon City"): one,
     * or several distinct places of that name (towns > 30 km apart, districts / barangays > 3 km apart), or none.
     */
    private fun offlineAreas(head: String, ctx: List<String>): List<AdminArea> {
        if (OfflinePlaces.adminAreas() == null || head.length < 3) return emptyList()
        val levels = if (ctx.isNotEmpty()) setOf(AdminAreas.CITY, AdminAreas.PROVINCE, AdminAreas.BARANGAY, AdminAreas.DISTRICT)
            else setOf(AdminAreas.CITY, AdminAreas.PROVINCE, AdminAreas.DISTRICT)
        var found = try { OfflinePlaces.findAdmin(head, ctx, levels) } catch (e: Throwable) { emptyList() }
        // Barangays often carry a sitio / old name after the official one ("San Pedro Cutud" = barangay San Pedro): the
        // head without its last word, as a barangay / district INSIDE the town the share names.
        val ws = head.split(' ').filter { it.isNotEmpty() }
        if (found.isEmpty() && ctx.isNotEmpty() && ws.size >= 3) {
            val aa = OfflinePlaces.adminAreas()!!
            val ck = ctx.map { PhAddress.adminKey(it) }.toSet()
            found = (try { OfflinePlaces.findAdmin(ws.dropLast(1).joinToString(" "), ctx, setOf(AdminAreas.BARANGAY, AdminAreas.DISTRICT)) } catch (e: Throwable) { emptyList() })
                .filter { ar -> aa.chain(ar).drop(1).any { PhAddress.adminKey(it.name) in ck || it.altNames.any { n -> PhAddress.adminKey(n) in ck } } }
        }
        if (found.isEmpty()) return emptyList()
        // Distinct places: a district point near a barangay of the same name is one place; keep the first of each.
        val out = ArrayList<AdminArea>()
        for (a in found) {
            val lim = if (a.level <= AdminAreas.CITY) 30_000.0 else 3_000.0
            if (out.none { o -> Geo.distance(o.center, a.center) < maxOf(lim, if (o.level <= AdminAreas.CITY) 30_000.0 else 3_000.0) }) out += a
        }
        return out
    }

    /** The town / district a name ENDS with ("Estrella Hospital Silang", "SM City Dasmariñas"), if one and unambiguous. */
    private fun trailingTown(name: String): String? {
        if (OfflinePlaces.adminAreas() == null) return null
        val ws = PlaceText.words(name)
        for (n in minOf(3, ws.size - 1) downTo 1) {
            val phrase = ws.takeLast(n).joinToString(" ")
            if (n == 1 && (phrase.length < 4 || phrase in PlaceText.GENERIC)) continue
            // Towns only (district names repeat in school / church names: "Montessori dei San Lorenzo"); a longer
            // phrase naming several towns ("San Fernando") is ambiguous: no hint, and no shorter guess.
            val f = try { OfflinePlaces.findAdmin(phrase, emptyList(), setOf(AdminAreas.CITY)) } catch (e: Throwable) { emptyList() }
            if (f.isEmpty()) continue
            return if (f.all { Geo.distance(it.center, f[0].center) < 30_000 }) f[0].name else null
        }
        return null
    }

    /** A point inside [a] (a district's own point; else the centre of its largest ring if inside, else its box centre). */
    private fun interiorPoint(a: AdminArea): LatLng {
        if (a.isDistrict) return a.center
        val aa = OfflinePlaces.adminAreas() ?: return a.center
        // A town / city: its OpenStreetMap place node (the poblacion, where a "go to <town>" usually means), when the
        // landmark pack has it inside the polygon.
        if (a.level == AdminAreas.CITY && LandmarkPack.available()) try {
            val keys = (listOf(a.name) + a.altNames).map { PhAddress.adminKey(it) }.toSet()
            val node = LandmarkPack.index(listOf(a.center)).suspects.filter { it.kind == "place" && PhAddress.adminKey(it.label.substringBefore(" (")) in keys && aa.contains(a, it.pos.lat, it.pos.lon) }
            if (node.size == 1) return node[0].pos
        } catch (e: Throwable) { }
        return try {
            val ring = aa.polygon(a).maxByOrNull { it.size } ?: return a.center
            val c = LatLng(ring.sumOf { it.lat } / ring.size, ring.sumOf { it.lon } / ring.size)
            if (aa.contains(a, c.lat, c.lon)) c else a.center
        } catch (e: Throwable) { a.center }
    }

    /** A town / province / district named [word] as an anchor (offline admin areas), or null. */
    private fun townAnchor(word: String, ctx: List<String>): ShareCheck.Anchor? {
        val a = (try { OfflinePlaces.findAdmin(word, ctx, setOf(AdminAreas.CITY, AdminAreas.PROVINCE, AdminAreas.DISTRICT)) } catch (e: Throwable) { emptyList() }).firstOrNull() ?: return null
        val r = when (a.level) { AdminAreas.PROVINCE -> 35.0; AdminAreas.DISTRICT -> 3.0; else -> 8.0 }
        val b = if (a.isDistrict) null else doubleArrayOf(a.minLat, a.minLon, a.maxLat, a.maxLon)
        return ShareCheck.Anchor(word, a.center, r, b, "admin", a.kind)
    }

    /**
     * Evidence from the plug-ins for the request's candidates: admin agreement with the shared address (barangay /
     * city / province), the landmark pack's position check (property, suspect coordinates, an OSM point agreeing)
     * and a proposed position from a uniquely identified OSM property (a separate candidate, provenance osm).
     * Candidates clearly outside the shared town are dropped when another one is inside it.
     */
    private fun enrich(cands0: List<DestCandidate>, hints: List<String>, name: String, near: LatLng?, live: () -> Boolean, done: (List<DestCandidate>) -> Unit) {
        val ev = DestinationPlugins.evidence
        // [perf] The landmark tiles each step reads are loaded first, a slice at a time (Work), and each position check
        // runs in its own slice; the steps and their results are the same as when this ran in one go.
        val chain = Confidence.chainOf(PlaceText.tokens(name)) != null
        val lmPoints = (cands0.take(6).map { it.pos } + listOfNotNull(near)).distinct()
        val warm = if (chain || ev !== OfflineEvidence) Work.Job { true } else LandmarkPack.prepare(OfflineEvidence.landmarkPoints(lmPoints, hints))
        Work.submit(warm, live) { Work.laterAlone(live) { enrichNow(cands0, hints, name, near, chain, lmPoints, live, done) } }
    }

    private fun enrichNow(cands0: List<DestCandidate>, hints: List<String>, name: String, near: LatLng?, chain: Boolean,
                          lmPoints: List<LatLng>, live: () -> Boolean, done: (List<DestCandidate>) -> Unit) {
        val ev = DestinationPlugins.evidence
        // OSM landmarks of exactly the requested name near what was found / the stated town: an outline is strong
        // position evidence; a found record lying in / at it gains an independent (osm) source, else it is added.
        val cands = ArrayList(cands0)
        val tl0 = kotlin.js.Date.now()
        // (Not for a chain: a brand names no single landmark.)
        val lms = if (chain) emptyList() else try { ev.landmarksNamed(name, lmPoints, hints) } catch (e: Throwable) { log("landmarks failed: ${e.message}"); emptyList() }
        for (lm in lms) {
            val ref = lm.sources.first()
            val host = cands.firstOrNull { c -> c.kind != PlaceKind.AREA && c.kind != PlaceKind.STREET &&
                (Geo.distance(c.pos, lm.pos) <= Confidence.toleranceM(lm.category, PlaceKind.LANDMARK) || lm.property?.let { p -> false } == true) &&
                Confidence.ownWords(c, PlaceText.tokens(name).toSet()).isEmpty() }
            if (host != null) {
                if (host.sources.none { it.src == "osm" && it.id == ref.id }) {
                    val merged = DestCandidate(host.name, host.pos, host.kind, host.nameMatch, host.sources + ref, host.category, host.street, host.city,
                        host.barangay, host.province, host.missing)
                    merged.adminInside = host.adminInside; merged.adminLevel = host.adminLevel; merged.verifiedWords += host.verifiedWords
                    cands[cands.indexOf(host)] = merged
                    log("landmark ${lm.name} (${ref.id}) agrees with ${host.label()}")
                }
            } else { log("landmark ${lm.name} (${ref.id}) added"); cands += lm }
        }
        val out = ArrayList<DestCandidate>(cands)
        log("timing: landmarks ${(kotlin.js.Date.now() - tl0).toInt()} ms (${lms.size})")
        fun adminOf(c: DestCandidate) {
            if (hints.isEmpty()) return
            val ms = hints.map { h -> try { ev.adminMatch(h, c.pos, hints - h) } catch (e: Throwable) { null } }
            val lv = ms.filterNotNull().filter { it > 0 }.maxOrNull()
            if (lv != null) { if (c.adminInside != false) { c.adminInside = true; c.adminLevel = maxOf(c.adminLevel, lv) } }
            else if (ms.any { it == 0 } && c.adminInside == null) c.adminInside = false
        }
        // A chain named without its branch becomes a choice whatever the positions say: no position checks then.
        val nt = PlaceText.tokens(name)
        val bareChain = Confidence.chainOf(nt)?.let { Confidence.branchWords(nt, it).isEmpty() && hints.isEmpty() } == true
        var checked = if (bareChain) MAX_CHECKS else 0
        fun position(c: DestCandidate) {
            val tp0 = kotlin.js.Date.now()
            val pi0 = try { ev.position(c, cands, hints) } catch (e: Throwable) { null }
            log("timing: position ${c.name.take(20)} ${(kotlin.js.Date.now() - tp0).toInt()} ms")
            val pi = try { pi0 } catch (e: Throwable) { log("position check failed: ${e.message}"); null } ?: return
            pi.property?.let { c.property = it }
            c.suspect = pi.suspect; c.osmPointAgrees = pi.osmPointAgrees; c.checkReasons += pi.reasons
            val pr = pi.proposed ?: return
            val tol = Confidence.toleranceM(c.category, c.kind)
            if (out.any { o -> o !== c && Geo.distance(o.pos, pr.first) <= tol }) return
            log("proposed: ${pr.second} (${pi.proposedRef}) for ${c.label()}, ${Geo.distance(c.pos, pr.first).toInt()} m away")
            val n = DestCandidate(pr.second.ifEmpty { c.name }, pr.first, PlaceKind.LANDMARK, c.nameMatch, listOf(SourceRef("osm", pi.proposedRef, pr.first, "osm")),
                c.category, c.street, c.city, c.barangay, c.province, c.missing)
            n.building = pr.second
            n.property = PropertyEvidence(pi.proposedRef, true, 0.0, true, pr.second)
            n.verifiedWords += c.verifiedWords
            if (c.adminInside == true && hints.isEmpty()) { n.adminInside = true; n.adminLevel = c.adminLevel }
            adminOf(n)
            out += n
        }
        fun finish() {
            if (out.any { it.adminInside == true } && out.any { it.adminInside == false }) {
                log("dropped (outside ${hints.joinToString()}): " + out.filter { it.adminInside == false }.joinToString(" | ") { it.label() })
                out.removeAll { it.adminInside == false }
            }
            done(out)
        }
        // The candidates in order; a position check = its tiles loaded (Work job), then the check, then the next.
        fun loop(k: Int) {
            if (k >= cands.size) { finish(); return }
            val c = cands[k]
            val next = { Work.later(live) { loop(k + 1) } }
            if (c.kind == PlaceKind.PERSONAL || c.kind == PlaceKind.AREA || c.kind == PlaceKind.STREET || c.kind == PlaceKind.COORDINATE) { loop(k + 1); return }
            adminOf(c)
            if (c.kind == PlaceKind.ADDRESS) { next(); return }
            // The position check costs ~0.1-0.4 s per candidate on a PC (more on the phone): the best few (by rank,
            // landmark candidates always) are checked; the rest of a long list gets no evidence (null, never high).
            if (checked++ >= MAX_CHECKS) { next(); return }
            val warm = if (ev !== OfflineEvidence) Work.Job { true } else LandmarkPack.prepare(OfflineEvidence.positionPoints(c, hints))
            Work.submit(warm, live) { Work.laterAlone(live) { position(c); next() } }
        }
        Work.later(live) { loop(0) }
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
