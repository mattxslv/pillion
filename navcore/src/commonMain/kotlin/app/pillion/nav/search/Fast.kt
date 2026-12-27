package app.pillion.nav.search

/**
 * Number parsing and splitting for the pack readers and the search scoring loops (perf round 2026-12-27). In the
 * phone's JavaScriptCore there is no JIT, and Kotlin/JS's generic `split`, `toDoubleOrNull` (regex-validated),
 * `toInt` (char by char) and boxed `Long` cost microseconds per call: seconds per search over a 100 000-place tile,
 * a 10 000-landmark tile or a city's polygons. The JS build installs [natives] (the engine's own split / number
 * conversion, see js/JsFast.kt); elsewhere plain Kotlin is used. Every function returns exactly what the standard
 * function named in its comment returns, for any input.
 */
object Fast {
    /** Engine-native helpers (null = plain Kotlin). */
    interface Natives {
        /** Same as `s.split(sep)` (every piece, empty ones too). */
        fun split(s: String, sep: Char): List<String>
        /** Value of [s] when it is a plain decimal integer (`-?[0-9]{1,15}`), else NaN. */
        fun plainInt(s: String): Double
        /** Same as `t.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }`. */
        fun alnumWords(t: String): List<String>
        /** Same as `t.filter { it in 'a'..'z' || it in '0'..'9' }`. */
        fun alnumOnly(t: String): String
        /** Same as `t.any { it.code >= 0xC0 }`. */
        fun hasC0(t: String): Boolean
        /** Value of [s] when it is 1..5 base-36 digits (`[0-9a-z]`), else NaN. */
        fun plainInt36(s: String): Double
        /** [PlaceText.lowerFold]'s accent replacements ([PlaceText.ACCENT_CLASSES]) in one pass. */
        fun foldAccents(t: String): String
        /** NameIndex posting list ("3f,a,1b": base-36 deltas, empty items skipped) as running sums (Int arithmetic), or
         *  null when it isn't plain 1..5-digit base-36 items (then decoded in Kotlin). */
        fun decodeDeltas36(list: String): IntArray?
        /** For each key: is it the first occurrence of that key in [keys]? */
        fun firstOccurrences(keys: Array<String>): BooleanArray
    }

    var natives: Natives? = null

    /** Value of [s] when it is a plain decimal integer (optional '-', 1..15 digits), else NaN. */
    fun plainInt(s: String): Double {
        natives?.let { return it.plainInt(s) }
        val n = s.length
        var i = 0
        if (n == 0) return Double.NaN
        val neg = s[0] == '-'
        if (neg) i++
        if (i >= n || n - i > 15) return Double.NaN
        var v = 0.0
        while (i < n) {
            val d = s[i].code - 48
            if (d < 0 || d > 9) return Double.NaN
            v = v * 10 + d
            i++
        }
        return if (neg) -v else v
    }

    /** Same as [String.toDoubleOrNull]. */
    fun toDoubleOrNull(s: String): Double? {
        val v = plainInt(s)
        return if (v.isNaN()) s.toDoubleOrNull() else v
    }

    /** Same as [String.toDouble]. */
    fun toDouble(s: String): Double {
        val v = plainInt(s)
        return if (v.isNaN()) s.toDouble() else v
    }

    /** Same as [String.toIntOrNull]. */
    fun toIntOrNull(s: String): Int? {
        val v = plainInt(s)
        return if (v.isNaN() || v > Int.MAX_VALUE || v < Int.MIN_VALUE) s.toIntOrNull() else v.toInt()
    }

    /** Same as [String.toInt]. */
    fun toInt(s: String): Int = toIntOrNull(s) ?: s.toInt()

    /** Same as `s.toInt(36)`. */
    fun toInt36(s: String): Int {
        val v = natives?.plainInt36(s) ?: Double.NaN
        return if (v.isNaN()) s.toInt(36) else v.toInt()
    }

    /** Same as `s.split(c)` (every piece, empty ones too). */
    fun split(s: String, c: Char): List<String> {
        natives?.let { return it.split(s, c) }
        val out = ArrayList<String>()
        var start = 0
        while (true) {
            val i = s.indexOf(c, start)
            if (i < 0) { out += s.substring(start); return out }
            out += s.substring(start, i)
            start = i + 1
        }
    }

    /** Same as `t.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }`. */
    fun alnumWords(t: String): List<String> {
        natives?.let { return it.alnumWords(t) }
        val out = ArrayList<String>()
        var start = -1
        for (i in 0..t.length) {
            val c = if (i < t.length) t[i] else ' '
            if (c in 'a'..'z' || c in '0'..'9') { if (start < 0) start = i }
            else if (start >= 0) { out += t.substring(start, i); start = -1 }
        }
        return out
    }

    /** Same as `t.filter { it in 'a'..'z' || it in '0'..'9' }`. */
    fun alnumOnly(t: String): String {
        natives?.let { return it.alnumOnly(t) }
        val sb = StringBuilder(t.length)
        for (c in t) if (c in 'a'..'z' || c in '0'..'9') sb.append(c)
        return sb.toString()
    }
}

/** Same as `t.any { it.code >= 0xC0 }`. */
internal fun Fast.hasC0(t: String): Boolean = natives?.hasC0(t) ?: t.any { it.code >= 0xC0 }

/** Same as `list.distinctBy(key)` (the first element of each key, in order). */
internal fun <T> Fast.distinctByKey(list: List<T>, key: (T) -> String): List<T> {
    val n = natives ?: return list.distinctBy(key)
    val first = n.firstOccurrences(Array(list.size) { key(list[it]) })
    val out = ArrayList<T>(list.size)
    for (i in list.indices) if (first[i]) out += list[i]
    return out
}

/** [Fast.split] as an extension: same result as `split(c)`. */
internal fun String.fsplit(c: Char): List<String> = Fast.split(this, c)
