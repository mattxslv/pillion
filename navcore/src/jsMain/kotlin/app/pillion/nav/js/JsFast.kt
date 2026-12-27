package app.pillion.nav.js

import app.pillion.nav.search.Fast
import app.pillion.nav.search.PlaceText

/**
 * The JavaScript engine's own string split / number conversion / regex for [Fast] (perf round 2026-12-27: in the
 * phone's JavaScriptCore, without JIT, Kotlin's generic versions cost several times more). Same results as the
 * Kotlin functions [Fast] documents. Installed by [install] before the packs are read.
 */
object JsFast : Fast.Natives {
    private val plain = js("/^-?[0-9]{1,15}$/")
    private val nonAlnum = js("/[^a-z0-9]+/")
    private val nonAlnumG = js("/[^a-z0-9]+/g")
    private val high = js("/[\u00C0-\uFFFF]/")

    override fun split(s: String, sep: Char): List<String> =
        (s.asDynamic().split(sep.toString()) as Array<String>).asList()

    override fun plainInt(s: String): Double =
        if (plain.test(s) as Boolean) js("Number")(s) as Double else Double.NaN

    override fun alnumWords(t: String): List<String> {
        val a = t.asDynamic().split(nonAlnum) as Array<String>
        // Only the first / last piece can be empty (the separators are runs).
        var from = 0; var to = a.size
        if (to > 0 && a[0].isEmpty()) from = 1
        if (to > from && a[to - 1].isEmpty()) to--
        return if (from == 0 && to == a.size) a.asList() else a.copyOfRange(from, to).asList()
    }

    override fun alnumOnly(t: String): String = t.asDynamic().replace(nonAlnumG, "") as String

    override fun hasC0(t: String): Boolean = high.test(t) as Boolean

    private val b36 = js("/^[0-9a-z]{1,5}$/")
    override fun plainInt36(s: String): Double = if (b36.test(s) as Boolean) js("parseInt")(s, 36) as Double else Double.NaN

    private val accentMap: dynamic = makeAccentMap()
    private fun makeAccentMap(): dynamic {
        val m: dynamic = js("({})")
        for ((cs, v) in PlaceText.ACCENT_CLASSES) for (c in cs) m[c.toString()] = v
        return m
    }
    private val accentRe = js("RegExp")("[" + PlaceText.ACCENT_CLASSES.joinToString("") { it.first } + "]", "g")
    private val accentFn: dynamic = { c: String -> accentMap[c] }
    override fun foldAccents(t: String): String = t.asDynamic().replace(accentRe, accentFn) as String

    private val list36 = js("/^[0-9a-z,]*$/")
    override fun decodeDeltas36(list: String): IntArray? {
        if (!(list36.test(list) as Boolean)) return null
        val parts = list.asDynamic().split(",")
        val n = parts.length as Int
        val out = js("[]")
        var prev = 0
        for (i in 0 until n) {
            val p = parts[i] as String
            if (p.isEmpty()) continue
            if (p.length > 5) return null
            prev += (js("parseInt")(p, 36) as Double).toInt()
            out.push(prev)
        }
        return js("Int32Array").from(out) as IntArray
    }

    override fun firstOccurrences(keys: Array<String>): BooleanArray {
        val seen = js("new Set()")
        val out = BooleanArray(keys.size)
        for (i in keys.indices) { val k = keys[i]; if (!(seen.has(k) as Boolean)) { seen.add(k); out[i] = true } }
        return out
    }

    fun install() { if (Fast.natives == null) Fast.natives = this }
}
