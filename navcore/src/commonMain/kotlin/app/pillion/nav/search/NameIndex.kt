package app.pillion.nav.search

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng

/**
 * Nationwide offline name search over places pack format 3 (tools/places/name_index.py, docs/GEOCODING.md): finds a
 * place anywhere in the country by the words of its name, whatever the rider's position (format 2 could only search
 * the tiles loaded around the rider: from Quezon City, "Abreeza Mall" in Davao was not found).
 *
 * Only the chunk directory (~370 lines) and the tile table stay in memory; a query inflates one index chunk per
 * query word (cached) and then the 128-line blocks holding the candidate places (cached).
 */
class NameIndex(private val store: Store, private val tiles: List<Tile>, private val lpb: Int, val source: String = "Overture Maps") {
    /** Inflated text of parts of the pack. */
    interface Store {
        /** Block 0 of places-index.bin (the directory). */
        fun directory(): String?
        /** Chunk [i] (0-based, after the directory) of places-index.bin. */
        fun chunk(i: Int): String?
        /** Block [block] of tile [tile] (block 0 = the "#cities" / "#cats" lines, 1.. = [lpb] place lines each). */
        fun tileBlock(tile: Int, block: Int): String?
    }

    companion object {
        /** Upstream letter (8th field of a format-3 place line, build_places.py UPSTREAM_CODE) -> [Place.upstream]. */
        val UPSTREAM = mapOf("m" to "meta", "f" to "foursquare", "s" to "microsoft", "a" to "alltheplaces",
            "u" to "uberall", "p" to "pinmeto", "d" to "dac", "o" to "opentravel")
        /** [Place.upstream] for a pack line's fields ("" when the pack has no upstream field: format 1 / 2). */
        fun upstreamOf(fields: List<String>): String = UPSTREAM[fields.getOrNull(7) ?: ""] ?: ""
    }

    /** One tile of the pack: its box, first place id and place count. */
    class Tile(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double, val first: Int, val count: Int)

    private val chunkKeys: List<String>

    init {
        val d = store.directory() ?: error("places index: no directory")
        chunkKeys = d.fsplit('\n').filter { it.isNotEmpty() }.map { it.substringBefore('\t') }
    }

    // ------------------------------------------------------------ caches

    private class Chunk(val tokens: Array<String>, val lists: Array<String>)
    private val chunkCache = LinkedHashMap<Int, Chunk>()
    private val blockCache = LinkedHashMap<Int, List<String>>()   // key tile * 100000 + block (Int: Longs are boxed in JS)
    private val headCache = LinkedHashMap<Int, Pair<List<String>, List<String>>>()

    private fun <K, V> LinkedHashMap<K, V>.lru(key: K, max: Int, make: () -> V?): V? {
        get(key)?.let { remove(key); put(key, it); return it }
        val v = make() ?: return null
        put(key, v)
        while (size > max) remove(keys.first())
        return v
    }

    private fun chunk(i: Int): Chunk? = chunkCache.lru(i, 16) {
        val t = store.chunk(i) ?: return@lru null
        val lines = t.fsplit('\n').filter { it.isNotEmpty() }
        Chunk(Array(lines.size) { lines[it].substringBefore('\t') }, Array(lines.size) { lines[it].substringAfter('\t') })
    }

    /** Index of the chunk holding tokens with 3-letter key [key]. */
    private fun chunkFor(key: String): Int {
        var lo = 0; var hi = chunkKeys.size - 1; var ans = 0
        while (lo <= hi) { val m = (lo + hi) / 2; if (chunkKeys[m] <= key) { ans = m; lo = m + 1 } else hi = m - 1 }
        return ans
    }

    private fun decode(list: String, into: MutableList<Int>) {
        // Comma-separated base-36 deltas; empty items skipped (native split, perf).
        var prev = 0
        for (x in list.fsplit(',')) if (x.isNotEmpty()) { prev += Fast.toInt36(x); into += prev }
    }

    /**
     * Place ids whose name has a word equal to [token] ([prefix]: a word starting with it; only for tokens of 3+
     * letters), sorted. At most [cap] ids (null when more: too common to be useful alone).
     */
    fun postings(token: String, prefix: Boolean, cap: Int = 200_000): IntArray? {
        if (token.length < 2) return IntArray(0)
        val c = chunk(chunkFor(token.take(3))) ?: return IntArray(0)
        // Lists decoded natively when possible (perf: tens of thousands of ids for a common word), else by [decode].
        val parts = ArrayList<IntArray>()
        var total = 0
        var lo = 0; var hi = c.tokens.size
        while (lo < hi) { val m = (lo + hi) / 2; if (c.tokens[m] < token) lo = m + 1 else hi = m }
        var i = lo
        var lists = 0
        while (i < c.tokens.size && (c.tokens[i] == token || (prefix && token.length >= 3 && c.tokens[i].startsWith(token)))) {
            val fast = Fast.natives?.decodeDeltas36(c.lists[i])
            if (fast != null) { parts += fast; total += fast.size }
            else { val o = ArrayList<Int>(); decode(c.lists[i], o); parts += o.toIntArray(); total += o.size }
            lists++
            if (total > cap) return null
            i++
        }
        val a = IntArray(total)
        var k = 0
        for (p in parts) { p.copyInto(a, k); k += p.size }
        if (lists > 1) a.sort()
        return a
    }

    private fun intersect(a: IntArray, b: IntArray): IntArray {
        val out = ArrayList<Int>(minOf(a.size, b.size))
        var i = 0; var j = 0
        while (i < a.size && j < b.size) {
            when { a[i] < b[j] -> i++; a[i] > b[j] -> j++; else -> { if (out.isEmpty() || out.last() != a[i]) out += a[i]; i++; j++ } }
        }
        return out.toIntArray()
    }

    private fun tileOf(id: Int): Int {
        var lo = 0; var hi = tiles.size - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (tiles[m].first <= id) lo = m else hi = m - 1 }
        return lo
    }

    private fun head(t: Int): Pair<List<String>, List<String>> = headCache.lru(t, 64) {
        val s = store.tileBlock(t, 0) ?: ""
        fun table(tag: String): List<String> {
            val i = s.indexOf("$tag\t"); if (i < 0) return emptyList()
            val e = s.indexOf('\n', i).let { if (it < 0) s.length else it }
            return s.substring(i + tag.length + 1, e).fsplit('\t')
        }
        table("#cities") to table("#cats")
    } ?: (emptyList<String>() to emptyList())

    /** Raw pack line of place [id] (name, street, cityIndex, catIndex, conf, latE5, lonE5), or null. */
    private fun line(id: Int): Pair<Int, String>? {
        val t = tileOf(id)
        val local = id - tiles[t].first
        if (local < 0 || local >= tiles[t].count) return null
        val b = 1 + local / lpb
        val lines = blockCache.lru(t * 100000 + b, 96) { store.tileBlock(t, b)?.fsplit('\n') } ?: return null
        return lines.getOrNull(local % lpb)?.let { t to it }
    }

    /** The place with id [id] (score 0), e.g. for tests / debugging. */
    fun place(id: Int): Place? = line(id)?.let { (t, l) -> toPlace(t, l.fsplit('\t'), 0.0, true, emptyList()) }

    private fun toPlace(t: Int, f: List<String>, score: Double, nameHit: Boolean, missing: List<String>): Place? {
        if (f.size < 7) return null
        val (cities, cats) = head(t)
        val pos = LatLng(tiles[t].minLat + (Fast.toDoubleOrNull(f[5]) ?: return null) / 1e5, tiles[t].minLon + (Fast.toDoubleOrNull(f[6]) ?: return null) / 1e5)
        val city = cities.getOrNull(Fast.toIntOrNull(f[2]) ?: -1) ?: ""
        val addr = listOf(f[1], city).filter { it.isNotEmpty() }.distinct().joinToString(", ")
        return Place(f[0], addr, cats.getOrNull(Fast.toIntOrNull(f[3]) ?: -1) ?: "", pos, source, Fast.toIntOrNull(f[4]) ?: 5, score, nameHit, missing,
            upstream = upstreamOf(f), street = f[1], city = city)
    }

    /** Distance in degrees² from [p] to tile [t]'s box (0 inside), to take the candidates nearest a point first. */
    private fun tileDist(t: Int, p: LatLng): Double {
        val x = tiles[t]
        val dy = if (p.lat < x.minLat) x.minLat - p.lat else if (p.lat > x.maxLat) p.lat - x.maxLat else 0.0
        val dx = if (p.lon < x.minLon) x.minLon - p.lon else if (p.lon > x.maxLon) p.lon - x.maxLon else 0.0
        return dx * dx + dy * dy
    }

    /** Stats of the last [search] (for logs and benchmarks). */
    var lastCandidates = 0; private set

    /**
     * Places anywhere whose NAME holds the query's distinctive words, best first; scored like [PlaceIndex.search]
     * ([PlaceText.score], or [PlaceText.scoreShared] when [exact]) plus confidence minus distance from [anchor] (the
     * rider, or the town the query names; null = no distance term).
     *
     * [placeWord]: query words that are town / province names ("davao" in "SM Lanang Davao"); they need not be in the
     * name (Overture writes "SM Lanang Premier" with the city in the city field), so candidates come from the other
     * words first. [within]: keep only places for which it returns true (e.g. inside the named town's polygon).
     * [distanceKm]: distance used for the ranking instead of the distance to [anchor] (e.g. 0 inside the named town's
     * polygon, else km to its border); [anchor] then only orders the candidates of a too-big set.
     */
    fun search(query: String, anchor: LatLng?, limit: Int = 8, exact: Boolean = false, maxFetch: Int = 150,
               placeWord: (String) -> Boolean = { false }, within: ((LatLng) -> Boolean)? = null,
               distanceKm: ((LatLng) -> Double)? = null): List<Place> {
        val tokens = PlaceText.tokens(query)
        val words = tokens.filter { it.length >= 2 && it !in PlaceText.GENERIC }.distinct()
        if (words.isEmpty()) return emptyList()
        // Postings per word (prefix match for the word being typed and other 3+ letter words when typing).
        val post = HashMap<String, IntArray?>()
        for (w in words) {
            val p = postings(w, prefix = !exact && w.length >= 3)
            val canon = PhAddress.TOKEN_CANON[w]
            post[w] = if (canon != null && p != null) {
                val c = postings(canon, false)
                if (c == null) null else (p + c).also { it.sort() }
            } else p
        }
        /** Ids holding every word of [ws] (words with no postings at all are ignored: misspelt, or only in the street / city field). */
        fun strict(ws: List<String>): IntArray? {
            val known = ws.mapNotNull { w -> post[w] }.filter { it.isNotEmpty() }.sortedBy { it.size }
            if (known.isEmpty()) return null
            var set = known[0]
            for (p in known.drop(1)) { set = intersect(set, p); if (set.isEmpty()) break }
            return set
        }
        val nonPlace = words.filter { !placeWord(it) }
        // Candidate sets, best first: (1) names with every word; (2) names with every non-place word (Overture keeps
        // the town in the city field: "SM Lanang Premier", city "Davao City"); (3) when both are empty, names with
        // every word but one (place words dropped first, then the most common words).
        val sets = ArrayList<IntArray>()
        strict(words)?.let { if (it.isNotEmpty()) sets += it }
        if (nonPlace.isNotEmpty() && nonPlace.size < words.size) strict(nonPlace)?.let { if (it.isNotEmpty()) sets += it }
        if (sets.isEmpty() && words.size >= 2) {
            val dropOrder = words.sortedWith(compareBy<String>({ if (placeWord(it)) 0 else 1 }, { -(post[it]?.size ?: Int.MAX_VALUE) }))
            for (w in dropOrder) strict(words - w)?.let { if (it.isNotEmpty()) sets += it }
        }
        // At most [maxFetch] candidates; a set too big (a chain: "jollibee") gives the ones nearest the anchor first.
        val ids = LinkedHashSet<Int>()
        for (set in sets) {
            if (ids.size >= maxFetch) break
            val room = maxFetch - ids.size
            val take = if (set.size > room && anchor != null) set.sortedBy { tileDist(tileOf(it), anchor) } else set.toList()
            for (id in take) { ids += id; if (ids.size >= maxFetch) break }
        }
        lastCandidates = ids.size
        val found = ArrayList<Place>()
        for (id in ids) {
            val (t, l) = line(id) ?: continue
            val f = l.fsplit('\t')
            if (f.size < 7) continue
            val (cities, cats) = head(t)
            val name = PlaceText.lowerFold(f[0]); val street = PlaceText.lowerFold(f[1])
            val city = PlaceText.lowerFold(cities.getOrNull(Fast.toIntOrNull(f[2]) ?: -1) ?: "")
            val cat = PlaceText.lowerFold(cats.getOrNull(Fast.toIntOrNull(f[3]) ?: -1) ?: "")
            var missing = emptyList<String>()
            var sc: Double; var nameHit: Boolean
            if (exact) {
                val m = PlaceText.scoreShared(tokens, name, street, city, cat)
                    ?: PlaceText.scoreShared(canonTokens(tokens), canonText(name), street, city, cat) ?: continue
                missing = m.missing; sc = m.score; nameHit = true
            } else {
                val m = PlaceText.score(tokens, name, street, city, cat)
                    ?: PlaceText.score(canonTokens(tokens), canonText(name), street, city, cat) ?: continue
                sc = m.first; nameHit = m.second
            }
            val pos = LatLng(tiles[t].minLat + (Fast.toDoubleOrNull(f[5]) ?: continue) / 1e5, tiles[t].minLon + (Fast.toDoubleOrNull(f[6]) ?: continue) / 1e5)
            if (within != null && !within(pos)) continue
            val conf = Fast.toIntOrNull(f[4]) ?: 5
            val km = distanceKm?.invoke(pos) ?: if (anchor == null) 0.0 else Geo.distance(anchor, pos) / 1000.0
            val score = sc + conf * 0.6 - PlaceText.distancePenalty(km)
            toPlace(t, f, score, nameHit, missing)?.let { found += it }
        }
        found.sortByDescending { it.score }
        return PlaceText.dedupe(found.take(limit * 4)).take(limit)
    }

    private fun canonTokens(ts: List<String>) = ts.map { PhAddress.TOKEN_CANON[it] ?: it }
    private fun canonText(folded: String): String = PlaceText.words(folded).joinToString(" ") { PhAddress.TOKEN_CANON[it] ?: it }
}
