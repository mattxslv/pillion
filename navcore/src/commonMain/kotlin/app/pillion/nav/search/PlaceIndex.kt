package app.pillion.nav.search

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import kotlin.math.ceil
import kotlin.math.ln

/** A search result from any source (offline places pack, Nominatim, Photon). */
class Place(
    val name: String,
    val address: String,
    val category: String,
    val pos: LatLng,
    val source: String,
    val confidence: Int = 5,
    /** Ranking score (higher is better); only comparable within one search. */
    val score: Double = 0.0,
    /** The name itself has a distinctive word of the query (a brand or shop name), not just the street/city. */
    val nameMatch: Boolean = true,
    /** Shared-place matching only: distinctive query words found nowhere in this place (see [ShareCheck]). */
    val missing: List<String> = emptyList(),
    /** Source record id when known ("node/123" for OpenStreetMap), for provenance (see [Confidence]). */
    val id: String = "",
    /** Upstream data provider ("osm", "meta", "foursquare"...; "" = derive from [source], see [Confidence.upstreamOf]). */
    val upstream: String = "",
    /** Address parts when the source gives them separately ([address] is "street, city"). */
    val street: String = "",
    val city: String = "",
    val barangay: String = "",
    val province: String = "",
) {
    fun label(): String = if (address.isEmpty()) name else "$name, $address"

    /** Same place with another score (keeps every other field). */
    fun withScore(s: Double) = Place(name, address, category, pos, source, confidence, s, nameMatch, missing, id, upstream, street, city, barangay, province)

    companion object {
        /**
         * Deterministic ranking order: score, then stable keys (source, name, position), so equal scores never
         * depend on which network answer arrived first.
         */
        val RANK: Comparator<Place> = compareByDescending<Place> { it.score }.thenBy { it.source }.thenBy { it.name }
            .thenBy { it.pos.lat }.thenBy { it.pos.lon }
    }
}

/** Text helpers shared by every search source. */
object PlaceText {
    /** Words that say little about which place is meant: they may be missing from a result's name. */
    val GENERIC = setOf(
        "the", "of", "and", "at", "in", "near", "ng", "sa", "shop", "store", "branch", "inc", "corp", "co", "ltd",
        "ave", "avenue", "st", "street", "rd", "road", "blvd", "hwy", "highway", "cor", "corner", "ext", "extension",
        "city", "brgy", "barangay", "metro", "manila", "philippines", "ph", "village", "subd", "subdivision",
    )

    private val ACCENTS = listOf("[àáâãäå]" to "a", "[ç]" to "c", "[èéêë]" to "e", "[ìíîï]" to "i", "[ñ]" to "n",
        "[òóôõöø]" to "o", "[ùúûü]" to "u", "[ýÿ]" to "y").map { Regex(it.first) to it.second }

    /** Lowercase with Latin accents removed; the same length as the input (so positions line up). */
    fun lowerFold(s: String): String {
        var t = s.lowercase()
        if (t.any { it.code >= 0xC0 }) for ((r, v) in ACCENTS) t = r.replace(t, v)
        return t
    }

    /** Folded words (letters and digits), e.g. "One-Stop Motoparts, Inc." -> [one, stop, motoparts, inc]. */
    fun words(s: String): List<String> = lowerFold(s).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    /** Letters and digits only: "One-Stop Motoparts" -> "onestopmotoparts" (so "onestop" finds it). */
    fun squash(s: String): String = words(s).joinToString("")

    fun isWordChar(c: Char) = c in 'a'..'z' || c in '0'..'9' || c.code >= 0xC0

    /**
     * [token] equals two or more CONSECUTIVE whole words of [name] run together ("onestop" = "One-Stop", "upto wn"
     * no). A plain substring test on the squashed name matched inside words: "eight" inside "Heights" sent a
     * "Café Eight" share to "Cafe Phil Loyola Heights" (2026-12-22).
     */
    fun joinedWordsHit(name: String, token: String): Boolean {
        if (token.length < 4) return false
        val ws = words(name)
        for (i in ws.indices) {
            if (!token.startsWith(ws[i])) continue
            val sb = StringBuilder(ws[i])
            var j = i + 1
            while (j < ws.size && sb.length < token.length) { sb.append(ws[j]); j++ }
            if (j > i + 1 && sb.toString() == token) return true
        }
        return false
    }

    /** [token] starts a word in the folded text [field] (prefix match, for typing). */
    fun wordHit(field: String, token: String): Boolean {
        var i = field.indexOf(token)
        while (i >= 0) {
            if (i == 0 || !isWordChar(field[i - 1])) return true
            i = field.indexOf(token, i + 1)
        }
        return false
    }

    /**
     * Score of a place with folded [name]/[street]/[city]/[category] against the query [tokens], or null if it
     * doesn't match well enough. Every distinctive (non-generic) token must be found, except that one may be
     * missing when there are three or more; generic words only add a little.
     */
    fun score(tokens: List<String>, name: String, street: String, city: String, category: String): Pair<Double, Boolean>? {
        if (tokens.isEmpty()) return null
        val sq = squash(name)
        var s = 0.0
        var nameHit = false
        var missing = 0
        val distinct = tokens.count { it !in GENERIC }
        for (t in tokens) {
            val generic = t in GENERIC
            val inName = wordHit(name, t) || joinedWordsHit(name, t)
            when {
                inName -> { s += if (generic) 2.0 else 10.0; if (!generic) nameHit = true }
                wordHit(street, t) -> s += if (generic) 1.0 else 4.0
                wordHit(city, t) -> s += if (generic) 1.0 else 3.0
                wordHit(category, t) -> s += if (generic) 1.0 else 3.0
                generic -> {}
                else -> { missing++; s -= 8.0 }
            }
        }
        val allowed = if (distinct >= 3) 1 else 0
        if (missing > allowed) return null
        if (distinct == 0 && s <= 0) return null
        val q = tokens.joinToString("")
        // Small bonuses only: a bare exact name ("Hardware", "Dental Clinic") must not beat a nearer real shop.
        if (sq == q) s += 5.0 else if (sq.startsWith(q)) s += 3.0
        else if (tokens.first() !in GENERIC && sq.startsWith(tokens.first())) s += 1.5
        return s to nameHit
    }

    /** [token] is a whole word of the folded text [field] (no prefixes: shared names are complete). */
    fun wordEq(field: String, token: String): Boolean {
        var i = field.indexOf(token)
        while (i >= 0) {
            val end = i + token.length
            if ((i == 0 || !isWordChar(field[i - 1])) && (end == field.length || !isWordChar(field[end]))) return true
            i = field.indexOf(token, i + 1)
        }
        return false
    }

    /** Result of [scoreShared]: score, and the distinctive query words this place lacks. */
    class Shared(val score: Double, val missing: List<String>)

    /**
     * Stricter scoring for a place NAME that came from a share (Google Maps, Apple Maps…), where the name is
     * complete and exact: whole words only (no typing prefixes, so "SEC" never matches "Security"), the
     * first distinctive word (the brand) must be in the place's own name, and at least half of the distinctive
     * words must be found. Missing words are returned so the caller can check them: a missing town or
     * district ("SEC Motosupply Davao") must not be ignored (see [ShareCheck]).
     */
    fun scoreShared(tokens: List<String>, name: String, street: String, city: String, category: String): Shared? {
        val distinct = tokens.filter { it !in GENERIC }
        if (distinct.isEmpty()) return null
        val sq = squash(name)
        fun inName(t: String) = wordEq(name, t) || joinedWordsHit(name, t)
        if (!inName(distinct.first())) return null
        var s = 0.0
        val missing = ArrayList<String>()
        for (t in tokens) {
            val generic = t in GENERIC
            when {
                inName(t) -> s += if (generic) 2.0 else 10.0
                wordEq(street, t) || joinedWordsHit(street, t) -> s += if (generic) 1.0 else 4.0
                wordEq(city, t) -> s += if (generic) 1.0 else 3.0
                wordEq(category, t) -> s += if (generic) 1.0 else 3.0
                generic -> {}
                else -> { missing += t; s -= 3.0 }
            }
        }
        // Short names ("Maming Hiwalay", "SEC Valenzuela") need every word; longer ones at least half.
        if (if (distinct.size <= 2) missing.isNotEmpty() else (distinct.size - missing.size) * 2 < distinct.size) return null
        val q = tokens.joinToString("")
        if (sq == q) s += 5.0 else if (sq.startsWith(q)) s += 3.0
        return Shared(s, missing)
    }

    /** Ranking penalty for distance: 0 at the rider, about -6 at 2 km, -13 at 8 km, -23 at 40 km. */
    fun distancePenalty(km: Double): Double = 7.0 * ln(1.0 + km / 1.5)

    /** Query -> folded tokens (at least 2 characters, or a single digit for house numbers). */
    fun tokens(query: String): List<String> = words(query).filter { it.length >= 2 || it[0].isDigit() }.distinct()

    /**
     * Merge results naming the same place: same squashed name (or one containing the other) within 150 m,
     * keeping the first (best ranked). Works across sources.
     */
    fun dedupe(places: List<Place>): List<Place> {
        val out = ArrayList<Place>()
        for (p in places) {
            val sq = squash(p.name)
            val dup = out.any { o ->
                val osq = squash(o.name)
                (osq == sq || (sq.length >= 5 && osq.contains(sq)) || (osq.length >= 5 && sq.contains(osq))) &&
                    Geo.distance(o.pos, p.pos) < 150.0
            }
            if (!dup) out += p
        }
        return out
    }
}

/**
 * Offline place search over the places pack (tools/places/build_places.py): instant search-as-you-type with
 * no network. The pack text stays one big string; a search finds the lines holding the query's longest words
 * with indexOf over a lowercased copy, then scores only those lines. No per-place objects are kept, so
 * ~400 000 places cost about twice the text size in memory.
 */
class PlaceIndex(private val text: String, private val minLat: Double, private val minLon: Double, val source: String = "Overture") {
    private val lower = PlaceText.lowerFold(text)
    private val cities: List<String>
    private val cats: List<String>
    val count: Int

    init {
        fun table(tag: String): List<String> {
            val i = text.indexOf("$tag\t")
            if (i < 0) return emptyList()
            val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
            return text.substring(i + tag.length + 1, end).split('\t')
        }
        cities = table("#cities"); cats = table("#cats")
        var n = 0; var i = text.indexOf('\n')
        while (i >= 0) { n++; i = text.indexOf('\n', i + 1) }
        count = maxOf(0, n - 2)
        require(lower.length == text.length) { "places text changes length when lowercased" }
    }

    /**
     * Places AT a street address: house number [number] and the street's distinctive words in the place's own
     * street field ("119 Visayas Avenue" → every shop listed at 119 Visayas Ave). Used to place a shared
     * address exactly when the shared business itself is in no data (Metro Manila OpenStreetMap has almost no
     * house numbers, so a geocoder only gives the street). Nearest to [near] first.
     */
    fun atAddress(number: String, streetWords: List<String>, near: LatLng?, limit: Int = 5): List<Place> {
        val words = streetWords.filter { it !in PlaceText.GENERIC && it.length >= 3 }
        if (number.isEmpty() || words.isEmpty()) return emptyList()
        val found = ArrayList<Place>()
        var p = lower.indexOf(number)
        var scanned = 0
        while (p >= 0 && scanned < 20000) {
            scanned++
            val s = lower.lastIndexOf('\n', p) + 1
            val e = lower.indexOf('\n', p).let { if (it < 0) lower.length else it }
            p = lower.indexOf(number, e)
            if (s < text.length && text[s] == '#') continue
            val f = text.substring(s, e).split('\t')
            if (f.size < 7) continue
            val street = PlaceText.lowerFold(f[1])
            // The number as a whole word in the STREET field, and every street word there too.
            if (!PlaceText.wordEq(street, number) || !words.all { PlaceText.wordHit(street, it) }) continue
            val pos = LatLng(minLat + (f[5].toDoubleOrNull() ?: continue) / 1e5, minLon + (f[6].toDoubleOrNull() ?: continue) / 1e5)
            val city = cities.getOrNull(f[2].toIntOrNull() ?: -1) ?: ""
            val km = if (near == null) 0.0 else Geo.distance(near, pos) / 1000.0
            val addr = listOf(f[1], city).filter { it.isNotEmpty() }.distinct().joinToString(", ")
            found += Place(f[0], addr, cats.getOrNull(f[3].toIntOrNull() ?: -1) ?: "", pos, source, f[4].toIntOrNull() ?: 5, -km, false,
                street = f[1], city = city, upstream = NameIndex.upstreamOf(f))   // geocode hook: format-3 upstream letter
        }
        return found.sortedWith(Place.RANK).take(limit)
    }

    /** Best matches for [query] near [near] (or anywhere), at most [limit], duplicates merged. */
    fun search(query: String, near: LatLng?, limit: Int = 8, maxCandidates: Int = 40000, exact: Boolean = false): List<Place> {
        val tokens = PlaceText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        // Scan for the two longest words (distinctive ones first); a line holding neither cannot match well.
        val scan = tokens.sortedWith(compareBy<String>({ it in PlaceText.GENERIC }, { it.all { c -> c.isDigit() } }, { -it.length })).take(2)
        val starts = LinkedHashSet<Int>()
        // Two letters match a huge share of the pack: score fewer lines then (typing goes on anyway).
        val cap = if (scan.first().length <= 2) minOf(maxCandidates, 4000) else maxCandidates
        for (t in scan) {
            var p = lower.indexOf(t)
            while (p >= 0 && starts.size < cap) {
                val s = lower.lastIndexOf('\n', p) + 1
                starts += s
                val e = lower.indexOf('\n', p)
                p = if (e < 0) -1 else lower.indexOf(t, e)
            }
        }
        // "onestop" written "One-Stop": also look for the word with a space or hyphen inside it.
        if (starts.size < limit) for (t in scan.filter { it.length >= 5 && it !in PlaceText.GENERIC }) {
            val r = Regex(t.toCharArray().joinToString("[ .'&-]?") { Regex.escape(it.toString()) })
            for (m in r.findAll(lower)) {
                if (starts.size >= cap) break
                starts += lower.lastIndexOf('\n', m.range.first) + 1
            }
        }
        val found = ArrayList<Place>()
        for (s in starts) {
            if (s < text.length && text[s] == '#') continue
            val e = text.indexOf('\n', s).let { if (it < 0) text.length else it }
            val f = text.substring(s, e).split('\t')
            if (f.size < 7) continue
            val lf = lower.substring(s, e).split('\t')
            val city = cities.getOrNull(f[2].toIntOrNull() ?: -1) ?: ""
            val cat = cats.getOrNull(f[3].toIntOrNull() ?: -1) ?: ""
            var missing = emptyList<String>()
            val (sc, nameHit) = if (exact) {
                val m = PlaceText.scoreShared(tokens, lf[0], lf[1], PlaceText.lowerFold(city), PlaceText.lowerFold(cat)) ?: continue
                missing = m.missing; m.score to true
            } else PlaceText.score(tokens, lf[0], lf[1], PlaceText.lowerFold(city), PlaceText.lowerFold(cat)) ?: continue
            val pos = LatLng(minLat + (f[5].toDoubleOrNull() ?: continue) / 1e5, minLon + (f[6].toDoubleOrNull() ?: continue) / 1e5)
            val conf = f[4].toIntOrNull() ?: 5
            val km = if (near == null) 0.0 else Geo.distance(near, pos) / 1000.0
            val score = sc + conf * 0.6 - PlaceText.distancePenalty(km)
            val addr = listOf(f[1], city).filter { it.isNotEmpty() }.distinct().joinToString(", ")
            found += Place(f[0], addr, cat, pos, source, conf, score, nameHit, missing, street = f[1], city = city,
                upstream = NameIndex.upstreamOf(f))   // geocode hook: format-3 upstream letter (meta / foursquare...)
        }
        found.sortWith(Place.RANK)
        return PlaceText.dedupe(found.take(limit * 4)).take(limit)
    }
}
