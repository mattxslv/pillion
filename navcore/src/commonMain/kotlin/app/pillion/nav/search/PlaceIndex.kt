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

    /** Accented letters and their plain letter (the classes are disjoint; the replacements are plain ASCII). */
    val ACCENT_CLASSES = listOf("àáâãäå" to "a", "ç" to "c", "èéêë" to "e", "ìíîï" to "i", "ñ" to "n",
        "òóôõöø" to "o", "ùúûü" to "u", "ýÿ" to "y")
    private val ACCENTS = ACCENT_CLASSES.map { Regex("[${it.first}]") to it.second }

    /** Lowercase with Latin accents removed; the same length as the input (so positions line up). */
    fun lowerFold(s: String): String {
        var t = s.lowercase()
        if (Fast.hasC0(t)) { val n = Fast.natives; if (n != null) t = n.foldAccents(t) else for ((r, v) in ACCENTS) t = r.replace(t, v) }
        return t
    }

    /** Folded words (letters and digits), e.g. "One-Stop Motoparts, Inc." -> [one, stop, motoparts, inc]. */
    fun words(s: String): List<String> = Fast.alnumWords(lowerFold(s))

    /** Letters and digits only: "One-Stop Motoparts" -> "onestopmotoparts" (so "onestop" finds it). */
    fun squash(s: String): String = Fast.alnumOnly(lowerFold(s))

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
    fun scoreShared(tokens: List<String>, name: String, street: String, city: String, category: String): Shared? =
        SharedQuery(tokens).score(name, street, city, category)

    /** [scoreShared] for one query over many places: the token tests done once (perf: thousands of lines per search). */
    class SharedQuery(private val tokens: List<String>) {
        private val generic = BooleanArray(tokens.size) { tokens[it] in GENERIC }
        private val distinct = generic.count { !it }
        private val first: String? = tokens.indices.firstOrNull { !generic[it] }?.let { tokens[it] }
        private val q = tokens.joinToString("")

        private fun inName(name: String, t: String) = wordEq(name, t) || joinedWordsHit(name, t)

        /** The first test of [score] alone (the brand in the place's own name): false = [score] is null. */
        fun nameOk(name: String): Boolean = first != null && inName(name, first)

        fun score(name: String, street: String, city: String, category: String): Shared? {
            if (!nameOk(name)) return null
            val sq = squash(name)
            var s = 0.0
            val missing = ArrayList<String>()
            for (i in tokens.indices) {
                val t = tokens[i]
                val generic = generic[i]
                when {
                    inName(name, t) -> s += if (generic) 2.0 else 10.0
                    wordEq(street, t) || joinedWordsHit(street, t) -> s += if (generic) 1.0 else 4.0
                    wordEq(city, t) -> s += if (generic) 1.0 else 3.0
                    wordEq(category, t) -> s += if (generic) 1.0 else 3.0
                    generic -> {}
                    else -> { missing += t; s -= 3.0 }
                }
            }
            // Short names ("Maming Hiwalay", "SEC Valenzuela") need every word; longer ones at least half.
            if (if (distinct <= 2) missing.isNotEmpty() else (distinct - missing.size) * 2 < distinct) return null
            if (sq == q) s += 5.0 else if (sq.startsWith(q)) s += 3.0
            return Shared(s, missing)
        }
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
class PlaceIndex(private val text: String, private val minLat: Double, private val minLon: Double, val source: String = "Overture",
                 /** [PlaceText.lowerFold] of [text] when the caller already has it (folded block by block, perf), else null. */
                 folded: String? = null,
                 /** Number of '\n' in [text] when the caller already counted them, else -1. */
                 newlines: Int = -1) {
    private val lower = folded ?: PlaceText.lowerFold(text)
    private val cities: List<String>
    private val cats: List<String>
    val count: Int

    init {
        fun table(tag: String): List<String> {
            val i = text.indexOf("$tag\t")
            if (i < 0) return emptyList()
            val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
            return text.substring(i + tag.length + 1, end).fsplit('\t')
        }
        cities = table("#cities"); cats = table("#cats")
        var n = newlines
        if (n < 0) { n = 0; var i = text.indexOf('\n'); while (i >= 0) { n++; i = text.indexOf('\n', i + 1) } }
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
            val f = text.substring(s, e).fsplit('\t')
            if (f.size < 7) continue
            val street = PlaceText.lowerFold(f[1])
            // The number as a whole word in the STREET field, and every street word there too.
            if (!PlaceText.wordEq(street, number) || !words.all { PlaceText.wordHit(street, it) }) continue
            val pos = LatLng(minLat + (Fast.toDoubleOrNull(f[5]) ?: continue) / 1e5, minLon + (Fast.toDoubleOrNull(f[6]) ?: continue) / 1e5)
            val city = cities.getOrNull(Fast.toIntOrNull(f[2]) ?: -1) ?: ""
            val km = if (near == null) 0.0 else Geo.distance(near, pos) / 1000.0
            val addr = listOf(f[1], city).filter { it.isNotEmpty() }.distinct().joinToString(", ")
            found += Place(f[0], addr, cats.getOrNull(Fast.toIntOrNull(f[3]) ?: -1) ?: "", pos, source, Fast.toIntOrNull(f[4]) ?: 5, -km, false,
                street = f[1], city = city, upstream = NameIndex.upstreamOf(f))   // geocode hook: format-3 upstream letter
        }
        return found.sortedWith(Place.RANK).take(limit)
    }

    /** Insertion-ordered set of line starts; each run (one scan word) adds ascending values. */
    private class Starts {
        val order = ArrayList<Int>()
        private val runs = ArrayList<ArrayList<Int>>()
        val size: Int get() = order.size
        fun newRun() { runs += ArrayList<Int>() }
        private fun has(x: Int): Boolean {
            for (r in runs) {
                var lo = 0; var hi = r.size - 1
                while (lo <= hi) { val m = (lo + hi) ushr 1; val v = r[m]; if (v < x) lo = m + 1 else if (v > x) hi = m - 1 else return true }
            }
            return false
        }
        fun add(x: Int) {
            val run = runs.last()
            // Within a run values never decrease; a value equal to the run's last one is a duplicate.
            if (run.isNotEmpty() && run[run.size - 1] == x) return
            if (has(x)) return
            run += x; order += x
        }
    }

    /** Folded city / category names (perf: once per name, not per scored line). */
    private val cityFold = HashMap<String, String>()
    private val catFold = HashMap<String, String>()
    private fun foldedCity(s: String) = cityFold.getOrPut(s) { PlaceText.lowerFold(s) }
    private fun foldedCat(s: String) = catFold.getOrPut(s) { PlaceText.lowerFold(s) }

    /** Best matches for [query] near [near] (or anywhere), at most [limit], duplicates merged. */
    fun search(query: String, near: LatLng?, limit: Int = 8, maxCandidates: Int = 40000, exact: Boolean = false): List<Place> =
        Search(query, near, limit, maxCandidates, exact).run()

    /**
     * [search] done a slice at a time (perf: a chain name scans tens of thousands of lines of a Metro Manila tile,
     * too long for one go on the phone's JavaScriptCore without JIT): [step] does up to `units` lines of work and
     * returns true when [result] is ready. The same result however the work is cut.
     */
    inner class Search(query: String, private val near: LatLng?, private val limit: Int, maxCandidates: Int, private val exact: Boolean) {
        private val tokens = PlaceText.tokens(query)
        // Scan for the two longest words (distinctive ones first); a line holding neither cannot match well.
        private val scan = tokens.sortedWith(compareBy<String>({ it in PlaceText.GENERIC }, { it.all { c -> c.isDigit() } }, { -it.length })).take(2)
        // Line starts in first-seen order, no duplicates (an ordered set kept as ascending runs, one per scan: perf,
        // Kotlin's hash sets are slow without JIT and a common word gives tens of thousands of lines).
        private val starts = Starts()
        // Two letters match a huge share of the pack: score fewer lines then (typing goes on anyway).
        private val cap = if (scan.isEmpty()) 0 else if (scan.first().length <= 2) minOf(maxCandidates, 4000) else maxCandidates
        private val shared = if (exact) PlaceText.SharedQuery(tokens) else null
        private val found = ArrayList<Place>()
        private var phase = if (tokens.isEmpty()) 3 else 0
        private var scanI = 0
        private var p = -2
        private var lineI = 0
        var result: List<Place> = emptyList(); private set

        fun run(): List<Place> { while (!step(Int.MAX_VALUE)) {}; return result }

        fun step(units: Int): Boolean {
            var n = 0
            if (phase == 0) {
                while (scanI < scan.size) {
                    val t = scan[scanI]
                    if (p == -2) { starts.newRun(); p = lower.indexOf(t) }
                    while (p >= 0 && starts.size < cap) {
                        if (n++ >= units) return false
                        val s = lower.lastIndexOf("\n", p) + 1
                        starts.add(s)
                        val e = lower.indexOf("\n", p)
                        p = if (e < 0) -1 else lower.indexOf(t, e)
                    }
                    scanI++; p = -2
                }
                phase = 1
            }
            if (phase == 1) {
                // "onestop" written "One-Stop": also look for the word with a space or hyphen inside it.
                if (starts.size < limit) for (t in scan.filter { it.length >= 5 && it !in PlaceText.GENERIC }) {
                    starts.newRun()
                    val r = Regex(t.toCharArray().joinToString("[ .'&-]?") { Regex.escape(it.toString()) })
                    for (m in r.findAll(lower)) {
                        if (starts.size >= cap) break
                        starts.add(lower.lastIndexOf("\n", m.range.first) + 1)
                    }
                }
                phase = 2
                if (n >= units) return false
            }
            if (phase == 2) {
                val order = starts.order
                while (lineI < order.size) {
                    if (n++ >= units) return false
                    line(order[lineI++])
                }
                phase = 3
            }
            if (phase == 3) {
                found.sortWith(Place.RANK)
                result = PlaceText.dedupe(found.take(limit * 4)).take(limit)
                phase = 4
            }
            return true
        }

        private fun line(s: Int) {
            if (s < text.length && text[s] == '#') return
            val e = text.indexOf("\n", s).let { if (it < 0) text.length else it }
            // Exact (shared-name) search: the brand must be in the place's own name; test that on the name field
            // alone before splitting the line (most lines found by a short / digit scan word fail it).
            if (shared != null) {
                val t1 = lower.indexOf("\t", s)
                if (!shared.nameOk(lower.substring(s, if (t1 < 0 || t1 > e) e else t1))) return
            }
            val f = text.substring(s, e).fsplit('\t')
            if (f.size < 7) return
            val lf = lower.substring(s, e).fsplit('\t')
            val city = cities.getOrNull(Fast.toIntOrNull(f[2]) ?: -1) ?: ""
            val cat = cats.getOrNull(Fast.toIntOrNull(f[3]) ?: -1) ?: ""
            var missing = emptyList<String>()
            val sc: Double; val nameHit: Boolean
            if (shared != null) {
                val m = shared.score(lf[0], lf[1], foldedCity(city), foldedCat(cat)) ?: return
                missing = m.missing; sc = m.score; nameHit = true
            } else {
                val m = PlaceText.score(tokens, lf[0], lf[1], foldedCity(city), foldedCat(cat)) ?: return
                sc = m.first; nameHit = m.second
            }
            val pos = LatLng(minLat + (Fast.toDoubleOrNull(f[5]) ?: return) / 1e5, minLon + (Fast.toDoubleOrNull(f[6]) ?: return) / 1e5)
            val conf = Fast.toIntOrNull(f[4]) ?: 5
            val km = if (near == null) 0.0 else Geo.distance(near, pos) / 1000.0
            val score = sc + conf * 0.6 - PlaceText.distancePenalty(km)
            val addr = listOf(f[1], city).filter { it.isNotEmpty() }.distinct().joinToString(", ")
            found += Place(f[0], addr, cat, pos, source, conf, score, nameHit, missing, street = f[1], city = city,
                upstream = NameIndex.upstreamOf(f))   // geocode hook: format-3 upstream letter (meta / foursquare...)
        }
    }
}
