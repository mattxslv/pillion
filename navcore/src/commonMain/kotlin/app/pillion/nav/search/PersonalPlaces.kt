package app.pillion.nav.search

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng

/**
 * A destination the rider verified themselves (confirmed on the iPhone map, or saved). Stored by the iPhone app
 * (Swift, outside the map / POI packs) and handed over as JSON (`PhoneNav.setPersonalPlaces`):
 *
 * ```json
 * [ { "id": "p1", "name": "SEC Motosupply FPJ", "aliases": ["sec fpj", "parts shop"], "lat": 14.672, "lon": 121.082,
 *     "arrival": { "lat": 14.6721, "lon": 121.0823 } , "verifiedAt": "2026-12-27", "address": "237 Roosevelt Ave",
 *     "category": "motorcycle parts" } ]
 * ```
 * `arrival`, `aliases`, `address`, `category` are optional.
 */
class PersonalPlace(
    val id: String,
    val name: String,
    val aliases: List<String>,
    val pos: LatLng,
    val arrival: LatLng? = null,
    val verifiedAt: String = "",
    val address: String = "",
    val category: String = "",
)

/** Matching a request against the rider's personal verified places. */
object PersonalPlaces {
    class Match(val place: PersonalPlace, val strong: Boolean)

    private fun distinct(s: String) = PlaceText.tokens(s).filter { it !in PlaceText.GENERIC }.toSet()

    /**
     * Personal places the request names. STRONG: the request's name is the place's name or an alias (same
     * distinctive words, or the same letters: "OneStop" = "One-Stop"). WEAK: every distinctive word of a name /
     * alias is in the request, but the request says more (or the request is a part of the name). [name] = the
     * request's name line, [full] = its whole text. Ordered: strong first, then by name, id.
     */
    fun match(name: String, full: String, places: List<PersonalPlace>): List<Match> {
        val qn = distinct(name)
        val qf = distinct(full)
        val sqName = PlaceText.squash(name)
        val out = ArrayList<Match>()
        for (p in places) {
            var strong = false
            var weak = false
            for (form in listOf(p.name) + p.aliases) {
                val f = distinct(form)
                if (f.isEmpty()) continue
                // A bare chain / brand name ("Jollibee") never names ONE saved branch: at most a weak match.
                val chainOnly = Confidence.chainOf(PlaceText.tokens(form))?.let { Confidence.branchWords(PlaceText.tokens(form), it).isEmpty() } == true
                if ((sqName.isNotEmpty() && PlaceText.squash(form) == sqName) || (qn.isNotEmpty() && qn == f)) {
                    if (chainOnly) { weak = true; continue }
                    strong = true; break
                }
                if (f.all { it in qf }) weak = true
                else if (qn.isNotEmpty() && qn.all { it in f } && qn.any { it.length >= 4 }) weak = true
            }
            if (strong || weak) out += Match(p, strong)
        }
        return out.sortedWith(compareBy<Match>({ if (it.strong) 0 else 1 }, { it.place.name }, { it.place.id }))
    }

    /**
     * A personal place within [radiusM] of a search result with the same brand word: the result is the place the
     * rider verified there (its position and arrival point are the rider's).
     */
    fun near(pos: LatLng, name: String, places: List<PersonalPlace>, radiusM: Double = 100.0): PersonalPlace? {
        val brand = PlaceText.tokens(name).firstOrNull { it !in PlaceText.GENERIC } ?: return null
        return places.filter { p ->
            Geo.distance(p.pos, pos) <= radiusM &&
                (listOf(p.name) + p.aliases).any { PlaceText.tokens(it).firstOrNull { w -> w !in PlaceText.GENERIC } == brand }
        }.minByOrNull { Geo.distance(it.pos, pos) }
    }

    /** The candidate for a personal place. */
    fun candidate(p: PersonalPlace, strong: Boolean): DestCandidate =
        DestCandidate(p.name, p.pos, PlaceKind.PERSONAL, if (strong) NameMatch.PERSONAL else NameMatch.PERSONAL_WEAK,
            listOf(SourceRef("personal", p.id, p.pos, "personal")), p.category, p.address).also {
            it.personalId = p.id; it.verifiedAt = p.verifiedAt.ifEmpty { null }
        }
}
