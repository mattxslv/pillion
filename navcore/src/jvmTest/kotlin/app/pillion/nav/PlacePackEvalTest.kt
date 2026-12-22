package app.pillion.nav

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.PlaceIndex
import java.io.File
import java.util.zip.Inflater
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Searches the real places pack (set PLACES_PACK to a folder made by tools/places/build_places.py; skipped
 * otherwise) and prints the top results and timings for Metro Manila searches. Writes the table to
 * PLACES_EVAL_OUT if set.
 */
class PlacePackEvalTest {
    private fun inflate(b: ByteArray): String {
        val inf = Inflater(true); inf.setInput(b)
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(1 shl 16)
        while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0 && inf.needsInput()) break; out.write(buf, 0, n) }
        return out.toString(Charsets.UTF_8)
    }

    @Test fun realPack() {
        val dir = System.getenv("PLACES_PACK") ?: return
        val text = inflate(File(dir, "places.bin").readBytes())
        val t0 = System.nanoTime()
        val idx = PlaceIndex(text, 14.30, 120.85)
        val loadMs = (System.nanoTime() - t0) / 1e6
        val qc = LatLng(14.6760, 121.0437)          // Congressional / Visayas Ave
        val commonwealth = LatLng(14.6880, 121.0870)
        val fairview = LatLng(14.7340, 121.0600)
        val cubao = LatLng(14.6190, 121.0530)
        val marikina = LatLng(14.6330, 121.0990)
        val cases = listOf(
            "OneStop Shop, Congressional Ave, Quezon City" to qc,
            "onestop congressional" to qc,
            "jollibee congressional" to qc,
            "mercury drug visayas" to qc,
            "motorcycle parts" to qc,
            "yamaha" to commonwealth,
            "hardware" to commonwealth,
            "puregold commonwealth" to commonwealth,
            "dental clinic" to fairview,
            "sm fairview" to fairview,
            "vulcanizing" to fairview,
            "araneta coliseum" to cubao,
            "farmers market cubao" to cubao,
            "riverbanks" to marikina,
            "marikina shoe museum" to marikina,
            "concepcion dos" to marikina,
            "mang inasal" to marikina,
            "honda" to cubao,
        )
        val sb = StringBuilder("places: ${idx.count}, load ${"%.0f".format(loadMs)} ms\n")
        for ((q, near) in cases) {
            val t = System.nanoTime()
            val r = idx.search(q, near, 5)
            val ms = (System.nanoTime() - t) / 1e6
            sb.append("== \"$q\"  (${"%.0f".format(ms)} ms)\n")
            for (p in r) sb.append("   %-45s %-45s %5.1f km %s\n".format(p.name.take(45), p.address.take(45),
                Geo.distance(near, p.pos) / 1000, if (p.nameMatch) "" else "(street/area only)"))
            // Typing: every prefix of the query, as search-as-you-type would ask.
            if (q == "jollibee congressional") {
                var worst = 0.0
                for (k in 2..q.length) { val tk = System.nanoTime(); idx.search(q.take(k), near, 8); worst = maxOf(worst, (System.nanoTime() - tk) / 1e6) }
                sb.append("   (typing it letter by letter: slowest keystroke ${"%.0f".format(worst)} ms)\n")
            }
        }
        println(sb)
        System.getenv("PLACES_EVAL_OUT")?.let { File(it).writeText(sb.toString()) }
        assertTrue(idx.count > 100000)
    }
}
