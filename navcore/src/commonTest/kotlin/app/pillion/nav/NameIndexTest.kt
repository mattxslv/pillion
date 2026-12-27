package app.pillion.nav

import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.NameIndex
import app.pillion.nav.search.PhAddress
import app.pillion.nav.search.PlaceText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Nationwide name index (places pack format 3) over a tiny in-memory pack built the way name_index.py builds it. */
class NameIndexTest {
    private val lpb = 2
    // Tile 0: Quezon City area (14.5, 121.0); tile 1: Davao (7.0, 125.5).
    private val tileDefs = listOf(
        Triple(14.5, 121.0, listOf("#cities\tQuezon City", "#cats\tmall\trestaurant") to listOf(
            "Island Grill\tAbreeza Mall\t0\t1\t5\t15000\t5000",
            "Jollibee\tVisayas Ave\t0\t1\t8\t17600\t4370",
            "SM City North EDSA\tNorth Ave\t0\t0\t9\t15500\t3000",
            "Sta. Lucia East Grand Mall\tMarcos Hwy\t0\t0\t8\t12000\t20000",
            "Mercury Drug\tCongressional Ave\t0\t1\t7\t16900\t3900")),
        Triple(7.0, 125.5, listOf("#cities\tDavao City", "#cats\tmall\trestaurant") to listOf(
            "Abreeza Ayala Mall\tJ.P. Laurel Ave\t0\t0\t9\t7500\t11500",
            "Jollibee\tTimes Square\t0\t1\t8\t6900\t10700",
            "SM Lanang Premier\tJ.P. Laurel Ave\t0\t0\t9\t9900\t13300\tf")),
    )

    private fun tokensOf(name: String) = PlaceText.words(name).filter { it.length >= 2 && it !in PlaceText.GENERIC }
        .flatMap { listOfNotNull(it, PhAddress.TOKEN_CANON[it]?.takeIf { c -> c != it }) }.toSet()

    private val index: NameIndex
    init {
        val post = HashMap<String, MutableList<Int>>()
        val tiles = ArrayList<NameIndex.Tile>()
        var first = 0
        for ((lat, lon, d) in tileDefs) {
            for ((i, l) in d.second.withIndex()) for (t in tokensOf(l.substringBefore('\t'))) post.getOrPut(t) { ArrayList() } += first + i
            tiles += NameIndex.Tile(lat, lon, lat + 0.5, lon + 0.5, first, d.second.size)
            first += d.second.size
        }
        // One chunk per 3-letter key (the builder merges small ones; both are valid).
        val chunks: List<Pair<String, String>> = post.keys.sorted().groupBy { it.take(3) }.entries.sortedBy { it.key }.map { e ->
            e.key to e.value.joinToString("") { t ->
                var prev = 0
                t + "\t" + post.getValue(t).joinToString(",") { v -> (v - prev).toString(36).also { prev = v } } + "\n"
            }
        }
        val store = object : NameIndex.Store {
            override fun directory() = chunks.joinToString("") { "${it.first}\t0\n" }
            override fun chunk(i: Int) = chunks.getOrNull(i)?.second
            override fun tileBlock(tile: Int, block: Int): String? {
                val (head, lines) = tileDefs[tile].third
                return if (block == 0) head.joinToString("\n") + "\n" else lines.drop((block - 1) * lpb).take(lpb).joinToString("\n") + "\n"
            }
        }
        index = NameIndex(store, tiles, lpb)
    }

    private val qc = LatLng(14.676, 121.0437)

    @Test fun findsFarPlacesWhateverTheRiderPosition() {
        for (rider in listOf(qc, LatLng(7.07, 125.61), null)) {
            val r = index.search("Abreeza Mall", rider, 5)
            assertTrue(r.any { it.name == "Abreeza Ayala Mall" }, "rider $rider: ${r.map { it.name }}")
            assertEquals("SM Lanang Premier", index.search("SM Lanang", rider, 3).first().name)
        }
    }

    @Test fun townWordMayBeInTheCityField() {
        // "Davao" is not in the name "SM Lanang Premier", only in its city field.
        val r = index.search("SM Lanang Davao", qc, 3, placeWord = { it == "davao" })
        assertEquals("SM Lanang Premier", r.first().name)
        // A chain plus a town: the branch in that town (from the anchor), not the one near the rider.
        val j = index.search("Jollibee Davao", LatLng(7.07, 125.61), 3, placeWord = { it == "davao" })
        assertEquals("Davao City", j.first().address.substringAfterLast(", "))
    }

    @Test fun nearerBranchRanksFirstAndTypingPrefixesWork() {
        assertEquals("Visayas Ave, Quezon City", index.search("jollibee", qc, 2).first().address)
        assertEquals("Abreeza Ayala Mall", index.search("abree", qc, 3).first { it.nameMatch }.name)
        // Exact (shared) names: whole words only, so the prefix "abree" finds nothing.
        assertTrue(index.search("abree", qc, 3, exact = true).isEmpty())
        assertTrue(index.search("Abreeza Ayala Mall", null, 3, exact = true).isNotEmpty())
    }

    @Test fun abbreviationsMatchFullWords() {
        assertEquals("Sta. Lucia East Grand Mall", index.search("Santa Lucia", qc, 3).first().name)
        assertEquals("Sta. Lucia East Grand Mall", index.search("sta lucia", qc, 3).first().name)
    }

    @Test fun postingsAndRecords() {
        assertEquals(2, index.postings("jollibee", false)!!.size)
        assertEquals(0, index.postings("nothing", true)!!.size)
        assertEquals("SM Lanang Premier", index.place(7)!!.name)
        assertEquals(7.099, index.place(7)!!.pos.lat, 1e-6)
        // Format-3 upstream letter (8th field) -> Place.upstream; lines without it (format 1 / 2) -> "".
        assertEquals("foursquare", index.place(7)!!.upstream)
        assertEquals("", index.place(0)!!.upstream)
        assertEquals("foursquare", index.search("SM Lanang", null, 1).first().upstream)
    }
}
