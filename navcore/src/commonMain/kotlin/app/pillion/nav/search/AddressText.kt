package app.pillion.nav.search

/**
 * Pulls the parts out of a Philippine street address as Google writes it: "119 Visayas Ave, Project 8,
 * Quezon City, 1116 Metro Manila" → number "119", street "Visayas Ave", district "Project 8", city "Quezon
 * City". Used to place a shared address when the business itself is in no open data.
 */
object AddressText {
    class Parsed(val number: String, val street: String, val district: String, val city: String) {
        val streetWords: List<String> get() = PlaceText.words(street).filter { it != PlaceText.lowerFold(number) }
    }

    private val CITY_WORDS = setOf("city", "manila", "quezon", "makati", "pasig", "taguig", "marikina", "mandaluyong",
        "caloocan", "valenzuela", "paranaque", "pasay", "muntinlupa", "malabon", "navotas", "pateros", "antipolo",
        "cainta", "taytay", "bacoor", "imus", "dasmarinas", "binan", "calamba", "san", "juan", "las", "pinas")
    private val POSTAL = Regex("^\\d{4}\\b.*")

    fun parse(address: String): Parsed {
        val parts = address.split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.equals("Philippines", true) }
        if (parts.isEmpty()) return Parsed("", "", "", "")
        var number = ""; var street = ""; var district = ""; var city = ""
        // The street part: the first part with a house number, else the first part that is not a floor/unit.
        val unit = Regex("^(2nd|3rd|\\d+(st|nd|rd|th)|ground|g/f|gf|lg|ug|unit|lot|blk|block|level|floor|room|rm|stall|bldg|building)\\b", RegexOption.IGNORE_CASE)
        val streetWord = Regex("\\b(st|street|ave|avenue|rd|road|blvd|boulevard|hwy|highway|dr|drive|ln|lane|ext|extension|cor|corner|kalye|daan)\\b\\.?", RegexOption.IGNORE_CASE)
        val numbered = Regex("^#?\\d+[a-z]?\\s+\\D")
        // The street part: a numbered street ("119 Visayas Ave"), else any part with a street word, else a
        // numbered part, else the first part that is not a floor / unit ("2nd floor", "Lot 13").
        var si = parts.indexOfFirst { numbered.containsMatchIn(it.lowercase()) && !unit.containsMatchIn(it) && streetWord.containsMatchIn(it) }
        if (si < 0) si = parts.indexOfFirst { streetWord.containsMatchIn(it) && !unit.containsMatchIn(it) }
        if (si < 0) si = parts.indexOfFirst { numbered.containsMatchIn(it.lowercase()) && !unit.containsMatchIn(it) }
        if (si < 0) si = parts.indexOfFirst { !unit.containsMatchIn(it) && !POSTAL.matches(it) }
        if (si < 0) si = 0
        val sp = parts[si]
        val m = Regex("^#?(\\d+[a-z]?)\\s+(.+)$", RegexOption.IGNORE_CASE).find(sp)
        if (m != null) { number = m.groupValues[1].lowercase(); street = m.groupValues[2].trim() } else street = sp
        val rest = parts.drop(si + 1)
        for (r in rest) {
            val w = PlaceText.words(r)
            if (POSTAL.matches(r) || w.isEmpty()) continue
            if (city.isEmpty() && (w.any { it in CITY_WORDS } || r == rest.last())) { city = r; continue }
            if (district.isEmpty() && city.isEmpty()) district = r
        }
        // "1116 Metro Manila" as the city: the part before it is the city.
        if (city.isEmpty() && rest.isNotEmpty()) city = rest.last()
        return Parsed(number, street, district, city)
    }
}
