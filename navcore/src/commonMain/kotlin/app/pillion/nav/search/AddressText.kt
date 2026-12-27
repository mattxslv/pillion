package app.pillion.nav.search

/**
 * Pulls the parts out of a Philippine street address as Google writes it: "119 Visayas Ave, Project 8,
 * Quezon City, 1116 Metro Manila" → number "119", street "Visayas Ave", district "Project 8", city "Quezon
 * City". Used to place a shared address when the business itself is in no open data.
 *
 * Thin view over [PhAddress.parse] (the full structured parse: block / lot / phase, barangay, province, ZIP...).
 */
object AddressText {
    class Parsed(val number: String, val street: String, val district: String, val city: String,
                 /** The full parse, for callers that need more than the four classic fields. */
                 val parts: PhAddress.Parts = PhAddress.Parts()) {
        val streetWords: List<String> get() = PlaceText.words(street).filter { it != PlaceText.lowerFold(number) }
    }

    /** Optional admin lookup (the offline admin pack) used by [parse]; set by the platform layer when loaded. */
    var adminLookup: PhAddress.AdminLookup? = null

    fun parse(address: String): Parsed {
        val p = PhAddress.parse(address, adminLookup)
        // District = the locality between street and city (informal district, else the barangay).
        val district = p.district.ifEmpty { p.barangay }
        val city = p.city.ifEmpty { p.province.ifEmpty { p.region } }
        return Parsed(p.houseNo.lowercase(), p.street, district, city, p)
    }
}
