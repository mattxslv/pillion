package app.pillion.nav.search

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng

/**
 * Guards a shared place against the wrong branch / wrong town. A shared name such as "SEC Motosupply Davao"
 * often holds a place name (Davao, Fairview, Cubao) that the open-data entry lacks. When the best match lacks
 * such a word, the word is looked up as a place (town, district…) and the match is accepted only if it lies
 * within that place; otherwise the search is repeated around the place, and failing that nothing is
 * returned (a wrong destination is worse than "not found").
 */
object ShareCheck {
    /** A place-name word from the share, found as a town/district at [pos]; matches must be within [radiusKm]. */
    class Anchor(val word: String, val pos: LatLng, val radiusKm: Double,
                 /** The place's own bounds (minLat, minLon, maxLat, maxLon) when the geocoder gave them: used instead of the radius. */
                 val bounds: DoubleArray? = null,
                 /** Where the lookup came from ("photon" / "nominatim"; both OpenStreetMap) and the OSM place type. */
                 val source: String = "photon", val placeType: String = "") {
        /** Inside the bounds (padded by ~300 m: a shop at the town's edge), else within [radiusKm] of the centre. */
        fun contains(p: LatLng): Boolean {
            val b = bounds
            if (b != null && b[2] > b[0] && b[3] > b[1]) {
                val pad = 0.003   // ~300 m: a shop on the boundary road still counts, the next town does not
                return p.lat >= b[0] - pad && p.lat <= b[2] + pad && p.lon >= b[1] - pad && p.lon <= b[3] + pad
            }
            return Geo.distance(p, pos) / 1000.0 <= radiusKm
        }
    }

    enum class Verdict {
        /** The place lies in (one of) the named places. */
        ACCEPT,
        /** The missing words name no place we know: descriptive words ("Tempura", "Vivaldi"), accepted. */
        UNVERIFIED,
        /** The place is outside the named place: wrong branch or town. */
        REJECT,
    }

    /**
     * Words that are also common barangay / street names in the Philippines, or plain descriptions: never used
     * as place anchors (a "North" or "Centro" exists in many towns and would reject correct matches).
     */
    private val NOT_ANCHORS = setOf(
        "north", "south", "east", "west", "center", "centre", "central", "centro", "main", "branch", "new", "old",
        "upper", "lower", "poblacion", "san", "santa", "santo", "sto", "sta", "del", "de", "la", "las", "los",
        "tower", "towers", "building", "bldg", "mall", "plaza", "square", "market", "park", "heights", "hills",
        "station", "terminal", "town", "uptown", "downtown", "grand", "royal", "city", "food", "restaurant",
        "resto", "cafe", "coffee", "bar", "grill", "kitchen", "hotel", "inn", "outlet", "express", "hub", "corner",
    )

    /** Short forms Filipinos write in place names; the lookup uses the full name. */
    val ALIASES = mapOf(
        "bgc" to "bonifacio global city", "qc" to "quezon city", "sjdm" to "san jose del monte", "gentri" to "general trias",
        "dasma" to "dasmarinas", "nova" to "novaliches", "mnl" to "manila", "cdo" to "cagayan de oro", "gensan" to "general santos",
        "paranaque" to "paranaque", "las pinas" to "las pinas", "pque" to "paranaque", "mla" to "manila", "makati cbd" to "makati",
        "ortigas" to "ortigas center", "edsa" to "edsa", "katipunan" to "katipunan", "nlex" to "nlex", "slex" to "slex",
    )

    /**
     * Place lookups for a match's missing words: the whole phrase (if several), each missing word with the
     * query word before it ("san pablo", "las pinas": many town names are two words), then each usable word.
     * [tokens] = all query words in order.
     */
    fun anchorQueries(missing: List<String>, tokens: List<String> = missing): List<String> {
        fun usable(w: String) = w.length >= 4 && w !in NOT_ANCHORS && w !in PlaceText.GENERIC && !w.all { c -> c.isDigit() }
        val words = missing.filter { usable(it) }
        val out = ArrayList<String>()
        if (missing.size > 1 && words.isNotEmpty()) out += missing.joinToString(" ")
        for (m in missing) {
            val i = tokens.indexOf(m)
            if (i > 0 && tokens[i - 1] !in missing && m.length >= 3) out += "${tokens[i - 1]} $m"
        }
        out += words
        for (m in missing) ALIASES[m]?.let { out += it }
        return out.map { ALIASES[it] ?: it }.distinct()
    }

    /**
     * How far from a found place's centre a match may lie, by OpenStreetMap place type (Photon `osm_value`).
     * Null: too big to say anything (a country).
     */
    fun radiusKm(placeType: String): Double? = when (placeType) {
        "country", "continent" -> null
        // A province's point is somewhere inside it; 35 km still told La Union from Pangasinan and Ilocos Sur
        // (80 km did not). Cities / towns: the point is the town centre (Rosario is 13 km from Lipa's).
        "state", "province", "region", "archipelago", "island" -> 35.0
        "county", "city", "municipality" -> 8.0
        "town" -> 6.0
        "district", "borough" -> 5.0
        "suburb", "quarter", "village", "neighbourhood", "hamlet", "locality", "isolated_dwelling", "city_block", "plot" -> 3.0
        else -> 6.0
    }

    fun verdict(pos: LatLng, anchors: List<Anchor>): Verdict {
        if (anchors.isEmpty()) return Verdict.UNVERIFIED
        return if (anchors.any { it.contains(pos) }) Verdict.ACCEPT else Verdict.REJECT
    }
}
