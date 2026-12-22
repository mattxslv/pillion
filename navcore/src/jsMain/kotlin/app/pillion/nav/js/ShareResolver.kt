package app.pillion.nav.js

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.Place
import app.pillion.nav.search.PlaceText
import app.pillion.nav.search.AddressText
import app.pillion.nav.search.ShareCheck

/**
 * Finds the place a share names (Google Maps → Share → Waypoint). Google/Apple positions may not be used with
 * our OpenStreetMap map (see MapLinks), so the shared NAME is matched in open data, strictly:
 *  1. every source at once: the offline places pack (Overture), Nominatim and Photon (OpenStreetMap), whole
 *     words only, the brand word in the place's own name ([PlaceText.scoreShared]);
 *  2. a match found by two sources within 300 m ranks higher (Overture alone has many misplaced copies);
 *  3. words of the share the match lacks are looked up as places ("Davao", "Fairview", "Cubao"): the match
 *     must lie within that place ([ShareCheck]); if not, the name is searched again around that place;
 *  4. nothing found: the shared address (street level) is offered as an APPROXIMATE destination, clearly
 *     marked, or the share fails with a message. A wrong destination is never substituted silently.
 * Progress and decisions are logged ("nav: share …") for bug reports.
 */
object ShareResolver {
    /** [verified]: the name matched and every place word checked out. False = approximate / unchecked. */
    class Result(val pos: LatLng, val label: String, val verified: Boolean, val how: String, val alternatives: List<Place> = emptyList())

    private fun log(s: String) = NavHost.log("nav: share $s")

    // word -> anchor; null = "not a place". Only successful lookups are cached.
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
                    val r = ShareCheck.radiusKm((p.osm_value as String?) ?: "") ?: continue
                    // Photon extent: [minLon, maxLat, maxLon, minLat] (the town's real bounds: SJDM is not Marilao).
                    val ex = p.extent
                    val bounds = if (ex != null && (ex.length as Int) == 4) doubleArrayOf((ex[3] as Number).toDouble(), (ex[0] as Number).toDouble(), (ex[1] as Number).toDouble(), (ex[2] as Number).toDouble()) else null
                    found = ShareCheck.Anchor(word, LatLng((c[1] as Number).toDouble(), (c[0] as Number).toDouble()), r, bounds)
                    break
                }
            } catch (e: Throwable) { cb(null, true); return@fetchWithin }
            anchorCache[word] = found
            cb(found, false)
        }
    }

    /** Same lookup on Nominatim (Photon down or rate-limited). cb(anchor, lookupFailed). */
    private fun anchorNominatim(word: String, cb: (ShareCheck.Anchor?, Boolean) -> Unit) {
        val url = "${Online.nominatim}search?format=jsonv2&countrycodes=ph&limit=6&q=${js("encodeURIComponent")(word) as String}"
        if (Online.isDown(url)) { cb(null, true); return }
        // 1 request per second: wait for the next slot (the share's 20 s deadline still applies).
        if (!Online.nominatimSlot()) { Online.after(1200) { anchorNominatim(word, cb) }; return }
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
                    found = ShareCheck.Anchor(word, LatLng((r.lat as String).toDouble(), (r.lon as String).toDouble()), rad, bounds)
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

    /** All sources for [query] near [near] (shared-name rules), merged and ranked. */
    private fun candidates(query: String, near: LatLng?, cb: (List<Place>) -> Unit) {
        val local = OfflinePlaces.search(query, near, 8, exact = true)
        var nomi: List<Place>? = null; var phot: List<Place>? = null
        fun both() {
            val n = nomi ?: return; val p = phot ?: return
            val all = local + n + p
            // Found by two sources within 300 m: more likely the real spot (and not a misplaced copy).
            val ranked = all.map { c ->
                val agree = all.any { o -> o.source != c.source && Geo.distance(o.pos, c.pos) < 300 &&
                    (PlaceText.squash(o.name).contains(PlaceText.squash(c.name).take(6)) || PlaceText.squash(c.name).contains(PlaceText.squash(o.name).take(6))) }
                Place(c.name, c.address, c.category, c.pos, c.source, c.confidence, c.score + (if (agree) 6.0 else 0.0), c.nameMatch, c.missing)
            }.sortedByDescending { it.score }
            cb(PlaceText.dedupe(ranked))
        }
        // An exact offline match only waits briefly for the cross-check (no signal must not mean a 12 s wait).
        val wait = if (local.any { it.missing.isEmpty() }) 4000 else 12_000
        Online.nominatimSearch(query, near, exact = true, timeoutMs = wait) { nomi = it; both() }
        Online.photonSearch(query, near, exact = true, timeoutMs = wait) { phot = it; both() }
    }

    private fun labelOf(p: Place) = listOf(p.name, p.address.substringAfterLast(", ").trim())
        .filter { it.isNotEmpty() }.distinct().joinToString(", ")

    /**
     * Resolve a share: [queries] most specific first (e.g. "Name, address", then "Name"), [address] for the
     * approximate fallback. cb(result) or cb(null, message).
     */
    fun resolve(queries: List<String>, address: String, near: LatLng?, cbIn: (Result?, String) -> Unit) {
        val qs = queries.map { it.trim() }.filter { it.isNotEmpty() && !app.pillion.nav.search.MapLinks.isPlaceholderName(it) }.distinct()
        var lastProblem = ""
        // One answer per share, within DEADLINE_MS (a bad connection must not leave the rider waiting a minute).
        var finished = false
        val cb: (Result?, String) -> Unit = { r, m -> if (!finished) { finished = true; cbIn(r, m) } }
        Online.after(DEADLINE_MS) {
            if (!finished) { log("gave up after ${DEADLINE_MS / 1000} s"); cb(null, lastProblem.ifEmpty { "search took too long (slow connection), share again" }) }
        }
        fun fallback() {
            if (address.isBlank()) { cb(null, lastProblem.ifEmpty { "no place found for \"${qs.firstOrNull()?.take(28) ?: "that share"}\"" }); return }
            log("not found by name, trying the address: $address")
            val addr = AddressText.parse(address)
            // 1. Other places listed at the same house number and street (Overture): the exact spot.
            if (addr.number.isNotEmpty()) {
                val same = OfflinePlaces.atAddress(addr.number, addr.streetWords, near)
                    .filter { n -> addr.district.isEmpty() || Geo.distance(n.pos, near ?: n.pos) < 60_000 }
                if (same.isNotEmpty()) {
                    val n = same.first()
                    log("ADDRESS MATCH: ${addr.number} ${addr.streetWords.joinToString(" ")} = ${n.label()} (${n.source})")
                    cb(Result(n.pos, "≈ ${addr.number} ${addr.street} (at ${n.name.take(24)})", false, "same address"), ""); return
                }
            }
            // 2. The street itself (OpenStreetMap), the piece in the shared district when the street is long.
            val q = listOf(addr.number, addr.street).filter { it.isNotEmpty() }.joinToString(" ")
            val qd = if (addr.district.isNotEmpty()) "$q, ${addr.district}" else q
            Online.search(if (qd.isNotEmpty()) qd else address, near) { pos, lbl ->
                if (pos == null) cb(null, lastProblem.ifEmpty { "no place found for \"${qs.firstOrNull()?.take(28) ?: address.take(28)}\"" })
                else { log("APPROXIMATE (street only): $lbl"); cb(Result(pos, "≈ $lbl", false, "address only"), "") }
            }
        }
        var searchQuery: (Int) -> Unit = {}
        fun tryQuery(qi: Int) {
            if (finished) return
            // A query naming a town was rejected ("not in Davao"): the shorter queries (the bare brand) would
            // find any other branch, so they are skipped; only the address fallback is left.
            if (qi >= qs.size || (qi > 0 && lastProblem.isNotEmpty())) { fallback(); return }
            if (qi == 0) {
                // A shared AREA ("Cubao, Quezon City, Metro Manila"): the town / district itself (OpenStreetMap), not
                // a shop that happens to have the area in its name.
                val head = qs[0].substringBefore(",").trim()
                if (head.isNotEmpty() && PlaceText.tokens(head).size <= 3) {
                    anchor(PlaceText.lowerFold(head)) { a, _ ->
                        if (a != null) { log("found: area ${a.word} (OpenStreetMap place)"); cb(Result(a.pos, head, true, "area"), "") }
                        else searchQuery(qi)
                    }
                    return
                }
            }
            searchQuery(qi)
        }
        searchQuery = fun(qi: Int) {
            val q = qs[qi]
            log("searching \"$q\"")
            candidates(q, near) { cands ->
                val top = cands.take(3)
                if (top.isEmpty()) { log("no match for \"$q\""); tryQuery(qi + 1); return@candidates }
                var rejectedBy: ShareCheck.Anchor? = null
                fun check(ci: Int) {
                    if (ci >= top.size) {
                        val a = rejectedBy
                        if (a == null) { tryQuery(qi + 1); return }
                        aroundAnchor(q, a) { r ->
                            if (r != null) { cb(r, ""); return@aroundAnchor }
                            lastProblem = "couldn't find \"${q.take(28)}\" in ${a.word.replaceFirstChar { it.uppercase() }}"
                            tryQuery(qi + 1)
                        }
                        return
                    }
                    val c = top[ci]
                    // Same name at another spot more than 1 km away (branches, or a misplaced copy), or ANOTHER
                    // SOURCE puts the same brand > 1 km away while none agrees with this spot (Overture copies of a
                    // shop are often placed wrong: "Vikings UP Town Center" sat 2.7 km from the mall): the nearest
                    // is taken, but marked to be checked, with the others as "did you mean".
                    val brand = PlaceText.tokens(c.name).firstOrNull { it !in PlaceText.GENERIC } ?: PlaceText.squash(c.name)
                    val agrees = cands.any { o -> o !== c && o.source != c.source && Geo.distance(o.pos, c.pos) < 300 }
                    // Only another FULL match counts as a twin: "SEC Motosupply" elsewhere is not a twin of "SEC Motosupply Noveleta".
                    // (a cross-source twin may lack descriptive words, "The Alley", but not a town word: "SEC
                    // Motosupply" elsewhere is not a twin of "SEC Motosupply Noveleta").
                    val twin = cands.firstOrNull { o -> o !== c && Geo.distance(o.pos, c.pos) > 1000 &&
                        (PlaceText.squash(o.name) == PlaceText.squash(c.name) ||
                            (o.source == c.source && o.missing.isEmpty() && PlaceText.tokens(o.name).count { it !in PlaceText.GENERIC && PlaceText.wordEq(PlaceText.lowerFold(c.name), it) } >= 2) ||
                            (!agrees && o.source != c.source && PlaceText.tokens(o.name).firstOrNull { it !in PlaceText.GENERIC } == brand &&
                                o.missing.none { app.pillion.nav.search.PhPlaces.isPlace(it) })) }
                    if (c.missing.isEmpty()) {
                        if (twin != null) { log("found: ${c.label()} (${c.source}) — NOT SURE: also ${twin.label()} (${twin.source})"); cb(Result(c.pos, labelOf(c), false, "nearest of several", cands.take(6)), ""); return }
                        log("found: ${c.label()} (${c.source})"); cb(Result(c.pos, labelOf(c), true, "name"), ""); return
                    }
                    anchors(c.missing, PlaceText.tokens(q)) { an, failed ->
                        when (ShareCheck.verdict(c.pos, an)) {
                            ShareCheck.Verdict.ACCEPT -> { log("found: ${c.label()} (${c.source}), in ${an.joinToString { it.word }}"); cb(Result(c.pos, labelOf(c), true, "name + place"), "") }
                            ShareCheck.Verdict.UNVERIFIED -> if (failed && ShareCheck.anchorQueries(c.missing, PlaceText.tokens(q)).any { app.pillion.nav.search.PhPlaces.isPlace(it) }) {
                                // A town / province word ("Davao") that could not be checked (no connection): the match
                                // may be another branch. Not used.
                                log("not used: ${c.label()} (${c.source}): town words ${c.missing} could not be checked (no connection)")
                                lastProblem = "couldn't check the town in \"${q.take(28)}\" (no connection)"
                                check(ci + 1)
                            } else if (failed && near != null && Geo.distance(near, c.pos) > 15_000) {
                                // The town words could not be checked (no connection) and the match is far away:
                                // possibly another branch ("Sec Motosupply-San Pablo" went to San Juan, 67 km). Not used.
                                log("not used: ${c.label()} (${c.source}): words ${c.missing} unchecked and ${(Geo.distance(near, c.pos) / 1000).toInt()} km away")
                                lastProblem = "couldn't check \"${q.take(28)}\" (no connection)"
                                check(ci + 1)
                            } else {
                                // Missing words name no place (descriptions such as "Tempura"); unchecked if the lookup failed.
                                log("found: ${c.label()} (${c.source}); words not in its name: ${c.missing}${if (failed) " (place lookup failed)" else ""}")
                                cb(Result(c.pos, labelOf(c), false, if (failed) "unchecked" else "words not matched", cands.take(6)), "")
                            }
                            ShareCheck.Verdict.REJECT -> {
                                log("rejected ${c.label()} (${c.source}): not in ${an.joinToString { it.word }}")
                                if (rejectedBy == null) rejectedBy = an.first()
                                check(ci + 1)
                            }
                        }
                    }
                }
                check(0)
            }
        }
        tryQuery(0)
    }

    /** Longest a share may take before giving up (the phone shows "Finding shared place…" meanwhile). */
    const val DEADLINE_MS = 20_000

    /** The name searched around [a] (e.g. Davao); only matches inside it count. */
    private fun aroundAnchor(query: String, a: ShareCheck.Anchor, cb: (Result?) -> Unit) {
        log("searching \"$query\" around ${a.word}")
        candidates(query, a.pos) { cands ->
            val inside = cands.firstOrNull { c ->
                Geo.distance(c.pos, a.pos) / 1000.0 <= a.radiusKm && c.missing.all { m -> a.word.split(' ').contains(m) || ShareCheck.anchorQueries(listOf(m)).isEmpty() }
            }
            if (inside == null) { log("nothing named \"$query\" in ${a.word}"); cb(null); return@candidates }
            log("found: ${inside.label()} (${inside.source}), in ${a.word}")
            cb(Result(inside.pos, labelOf(inside), true, "name + place"))
        }
    }
}
