package app.pillion.nav.search

/**
 * Philippine address understanding: abbreviation / alias normalisation (Brgy. = Barangay, Sta. = Santa, QC = Quezon
 * City, Dasma = Dasmariñas...), accent-insensitive keys (ñ = n; display names are never changed) and parsing of
 * addresses as Google / Waze / people write them into structured [Parts]:
 *
 *   "119 Visayas Ave, Project 8, Quezon City, 1116 Metro Manila"
 *     -> houseNo 119, street "Visayas Ave", district "Project 8", city "Quezon City", zip 1116, region "Metro Manila"
 *   "Blk 5 Lot 12 Ph 2, Mabuhay Homes Subd., Brgy. Salawag, Dasmariñas, 4114 Cavite"
 *     -> block 5, lot 12, phase 2, subdivision "Mabuhay Homes Subd.", barangay "Salawag", city "Dasmariñas", ...
 *
 * Admin units (region, province, city / municipality, barangay) are told apart from informal districts (Cubao,
 * Ortigas, BGC, Divisoria: not admin units, they have no official boundary) and from business / building names.
 * The parser works with built-in lists only; pass an [AdminLookup] (e.g. the offline [AdminAreas] pack) to recognise
 * every one of the ~1 640 cities / municipalities and ~42 000 barangays.
 */
object PhAddress {
    /** What kind of name a string is. */
    enum class Kind { REGION, PROVINCE, CITY, BARANGAY, DISTRICT, STREET, BUSINESS }

    /** Optional admin-name resolver: the admin level (1 region, 2 province, 3 city / municipality, 4 barangay) a name is known as, else null. */
    fun interface AdminLookup { fun level(name: String, context: List<String>): Int? }

    /**
     * Structured address. Every field keeps the ORIGINAL spelling (trimmed; display text); use [normalize] /
     * [adminKey] to compare. Empty string = not present.
     */
    class Parts(
        val houseNo: String = "", val unit: String = "", val building: String = "",
        val block: String = "", val lot: String = "", val phase: String = "",
        val street: String = "", val crossStreet: String = "",
        val purok: String = "", val sitio: String = "", val subdivision: String = "",
        val barangay: String = "", val district: String = "",
        val city: String = "", val province: String = "", val region: String = "", val zip: String = "",
        val extra: List<String> = emptyList(),
    ) {
        /** Admin names from the smallest to the largest (barangay, city, province, region), non-empty only. */
        val adminHints: List<String> get() = listOf(barangay, city, province, region).filter { it.isNotEmpty() }
        override fun toString(): String = listOf("houseNo" to houseNo, "unit" to unit, "building" to building, "block" to block,
            "lot" to lot, "phase" to phase, "street" to street, "cross" to crossStreet, "purok" to purok, "sitio" to sitio,
            "subdivision" to subdivision, "barangay" to barangay, "district" to district, "city" to city,
            "province" to province, "region" to region, "zip" to zip)
            .filter { it.second.isNotEmpty() }.joinToString(", ") { "${it.first}=${it.second}" } +
            if (extra.isEmpty()) "" else ", extra=$extra"
    }

    // ---------------------------------------------------------------- normalisation

    /** Single-word abbreviations -> full word (folded). "st" and "dr" depend on their position, see [normalize]. */
    private val ABBR = mapOf(
        "brgy" to "barangay", "bgy" to "barangay", "brgy." to "barangay", "bry" to "barangay", "brg" to "barangay", "bgry" to "barangay",
        "blk" to "block", "bk" to "block", "lt" to "lot", "subd" to "subdivision", "sub" to "subdivision", "vill" to "village",
        "sta" to "santa", "sto" to "santo", "ave" to "avenue", "av" to "avenue", "avn" to "avenue", "hwy" to "highway",
        "hiway" to "highway", "hway" to "highway", "rd" to "road", "ext" to "extension", "extn" to "extension",
        "blvd" to "boulevard", "cor" to "corner", "gen" to "general", "pres" to "president", "mt" to "mount", "ft" to "fort",
        "natl" to "national", "pob" to "poblacion", "bldg" to "building", "flr" to "floor", "fl" to "floor", "rm" to "room",
        "mun" to "municipality", "prov" to "province", "nat" to "national", "ln" to "lane", "cmpd" to "compound",
        "cpd" to "compound", "hts" to "heights", "tws" to "towers", "twr" to "tower", "intl" to "international",
        "univ" to "university", "hosp" to "hospital", "mkt" to "market", "ctr" to "center", "centre" to "center",
        "elem" to "elementary", "sr" to "senior", "jr" to "junior", "capt" to "captain", "sen" to "senator",
        "gov" to "governor", "engr" to "engineer", "atty" to "attorney", "col" to "colonel", "sgt" to "sergeant",
    )

    /**
     * Abbreviations the offline name index also stores under their full word (index tokens; keep in sync with
     * tools/places/name_index.py TOKEN_CANON). Only unambiguous ones: "st" / "ave" are GENERIC and not indexed.
     */
    val TOKEN_CANON: Map<String, String> = mapOf("sta" to "santa", "sto" to "santo", "gen" to "general", "mt" to "mount",
        "ft" to "fort", "pres" to "president", "sr" to "senor", "dr" to "doctor", "hosp" to "hospital", "univ" to "university",
        "mkt" to "market", "ctr" to "center", "centre" to "center", "intl" to "international", "natl" to "national",
        "elem" to "elementary", "pob" to "poblacion", "bgc" to "bonifacio", "qc" to "quezon")

    /** Short / informal names of places -> official name (folded). */
    val ALIASES: Map<String, String> = mapOf(
        "qc" to "quezon city", "q c" to "quezon city", "bgc" to "bonifacio global city", "the fort" to "bonifacio global city",
        "sjdm" to "san jose del monte", "dasma" to "dasmarinas", "gentri" to "general trias", "gen trias" to "general trias",
        "cdo" to "cagayan de oro", "gensan" to "general santos", "gen san" to "general santos",
        "nova" to "novaliches", "mm" to "metro manila", "ncr" to "metro manila", "national capital region" to "metro manila",
        "mla" to "manila", "pque" to "paranaque", "lapulapu" to "lapu lapu", "lapu-lapu" to "lapu lapu",
        "lb" to "los banos",
        "makati cbd" to "makati central business district", "ortigas cbd" to "ortigas center", "moa" to "mall of asia",
        "zambo" to "zamboanga", "gma" to "general mariano alvarez", "trece" to "trece martires", "baliuag" to "baliwag",
    )

    /** Informal districts / business districts (folded): NOT admin units, no official boundary. */
    private val DISTRICTS = setOf(
        "cubao", "ortigas", "ortigas center", "bgc", "bonifacio global city", "fort bonifacio", "the fort", "divisoria",
        "diliman", "fairview", "novaliches", "kamuning", "commonwealth", "project 2", "project 3", "project 4",
        "project 6", "project 7", "project 8", "tandang sora", "lagro", "batasan hills", "timog", "tomas morato",
        "eastwood", "greenhills", "rockwell", "salcedo village", "legaspi village", "makati central business district",
        "ayala center", "alabang", "filinvest city", "madrigal business park", "tondo", "binondo", "quiapo", "ermita",
        "malate", "sampaloc", "santa cruz", "san nicolas", "paco", "pandacan", "santa mesa", "intramuros", "port area",
        "san miguel", "santa ana", "baclaran", "libertad", "kalentong", "araneta center", "gateway", "mall of asia",
        "aseana", "bay area", "entertainment city", "newport", "kapitolyo", "marikina heights", "parang", "concepcion",
        "it park", "cebu it park", "cebu business park", "lahug", "mabolo", "banilad", "lanang", "matina", "bajada",
        "uptown", "downtown", "nuvali", "vista city", "lancaster", "evia", "molino", "salawag", "paliparan",
        "sm city", "ugong", "kalayaan", "san lorenzo", "dasmarinas village", "forbes park", "urdaneta village",
    )

    private val REGIONS = setOf("metro manila", "ncr", "national capital region", "calabarzon", "mimaropa", "central luzon",
        "ilocos region", "cagayan valley", "bicol region", "bicol", "western visayas", "central visayas", "eastern visayas",
        "zamboanga peninsula", "northern mindanao", "davao region", "soccsksargen", "caraga", "barmm", "bangsamoro",
        "cordillera administrative region", "car", "luzon", "visayas", "mindanao", "region iv a", "region iv-a",
        "region 4a", "region iii", "region 3", "region i", "region ii", "region v", "region vi", "region vii",
        "region viii", "region ix", "region x", "region xi", "region xii", "region xiii", "mimaropa region")

    private val PROVINCES = setOf("abra", "agusan del norte", "agusan del sur", "aklan", "albay", "antique", "apayao", "aurora",
        "basilan", "bataan", "batanes", "batangas", "benguet", "biliran", "bohol", "bukidnon", "bulacan", "cagayan",
        "camarines norte", "camarines sur", "camiguin", "capiz", "catanduanes", "cavite", "cebu", "cotabato",
        "north cotabato", "davao de oro", "compostela valley", "davao del norte", "davao del sur", "davao occidental",
        "davao oriental", "dinagat islands", "eastern samar", "guimaras", "ifugao", "ilocos norte", "ilocos sur",
        "iloilo", "isabela", "kalinga", "la union", "laguna", "lanao del norte", "lanao del sur", "leyte", "maguindanao",
        "maguindanao del norte", "maguindanao del sur", "marinduque", "masbate", "misamis occidental", "misamis oriental",
        "mountain province", "negros occidental", "negros oriental", "northern samar", "nueva ecija", "nueva vizcaya",
        "occidental mindoro", "oriental mindoro", "palawan", "pampanga", "pangasinan", "quezon", "quirino", "rizal",
        "romblon", "samar", "western samar", "sarangani", "siquijor", "sorsogon", "south cotabato", "southern leyte",
        "sultan kudarat", "sulu", "surigao del norte", "surigao del sur", "tarlac", "tawi tawi", "zambales",
        "zamboanga del norte", "zamboanga del sur", "zamboanga sibugay")

    /** Accent-free lowercase (ñ -> n), same length as the input. */
    fun fold(s: String): String = PlaceText.lowerFold(s)

    /**
     * Matching form of free text: folded, punctuation dropped, abbreviations expanded ("Brgy." -> barangay,
     * "Sta." -> santa, "Ave." -> avenue), "St" = street at the end of a name and saint before one, "Dr" = drive at the
     * end and doctor before a name, "Ph 2" = phase 2, multi-word aliases kept as written (see [adminKey]).
     * "Gov. Drive, Sta. Rosa" -> "governor drive santa rosa".
     */
    fun normalize(s: String): String {
        val out = StringBuilder(s.length)
        val ws = ArrayList<String>(8)
        val w = StringBuilder()
        // Hand-rolled tokenizer (no regex): runs ~65 000 times when the admin name keys are built on the phone.
        fun flushSeg() {
            for (i in ws.indices) {
                val x = ws[i]
                val next = ws.getOrNull(i + 1)
                val t = when (x) {
                    "st" -> if (next == null || next == "cor" || next == "corner" || i == ws.size - 1) "street" else if (i == 0) "saint" else "street"
                    "dr" -> if (next == null || next == "cor" || next == "corner") "drive" else "doctor"
                    "ph", "phs" -> if (next != null && (next[0].isDigit() || next in ROMAN)) "phase" else ABBR[x] ?: x
                    "govs", "governors" -> "governor"
                    else -> ABBR[x] ?: x
                }
                if (out.isNotEmpty()) out.append(' ')
                out.append(t)
            }
            ws.clear()
        }
        for (ch0 in s) {
            val ch = foldChar(ch0)
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> w.append(ch)
                ch == '\'' || ch == '’' -> {}
                else -> {
                    if (w.isNotEmpty()) { ws += w.toString(); w.clear() }
                    if (ch == ',' || ch == ';' || ch == '\n') flushSeg()
                }
            }
        }
        if (w.isNotEmpty()) ws += w.toString()
        flushSeg()
        return out.toString()
    }

    /** Lowercase, Latin accents dropped (the same letters as [PlaceText.lowerFold]). */
    private fun foldChar(c: Char): Char {
        if (c in 'a'..'z' || c in '0'..'9') return c
        if (c in 'A'..'Z') return c + 32
        if (c.code < 0xC0) return c
        return when (c.lowercaseChar()) {
            'à', 'á', 'â', 'ã', 'ä', 'å' -> 'a'; 'ç' -> 'c'; 'è', 'é', 'ê', 'ë' -> 'e'; 'ì', 'í', 'î', 'ï' -> 'i'; 'ñ' -> 'n'
            'ò', 'ó', 'ô', 'õ', 'ö', 'ø' -> 'o'; 'ù', 'ú', 'û', 'ü' -> 'u'; 'ý', 'ÿ' -> 'y'; else -> c.lowercaseChar()
        }
    }

    private val ROMAN = setOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii")
    private val PARENS = Regex("\\([^)]*\\)")
    private val NUMBERED_BRGY = Regex("^barangay \\d+[a-z]?$")
    private val PROJECT_N = Regex("^project \\d+$")

    /**
     * Comparison key of an admin / place name: [normalize]d, aliases resolved (QC -> quezon city, Dasma ->
     * dasmarinas), and the admin wrappers dropped: "City of Dasmariñas" = "Dasmariñas City" = "dasmarinas",
     * "Brgy. San Antonio" = "san antonio", "Municipality of Taytay" = "taytay", "Province of Cavite" = "cavite".
     * "Quezon City" keeps "city" (it is part of the name; "Quezon" alone is the province) and so do numbered
     * barangays ("Barangay 176").
     */
    fun adminKey(s: String): String {
        var t = normalize(if (s.indexOf('(') >= 0) s.replace(PARENS, " ") else s)
        ALIASES[t]?.let { return it }
        if (t == "quezon city" || t == "bonifacio global city") return t
        t = t.removePrefix("the ")
        for (p in listOf("city of ", "municipality of ", "province of ", "town of ")) if (t.startsWith(p)) t = t.removePrefix(p)
        if (t.startsWith("barangay ") && !NUMBERED_BRGY.matches(t)) t = t.removePrefix("barangay ")
        if (t.endsWith(" city") && t != "quezon city") t = t.removeSuffix(" city")
        for (p in listOf(" province", " municipality")) if (t.endsWith(p)) t = t.removeSuffix(p)
        return ALIASES[t] ?: t.trim()
    }

    /** [name] (any spelling) is a known informal district (Cubao, Ortigas, BGC...), not an admin unit. */
    fun isInformalDistrict(name: String): Boolean {
        val k = normalize(name)
        return k in DISTRICTS || adminKey(name) in DISTRICTS || PROJECT_N.matches(k)
    }


    fun isRegion(name: String): Boolean { val k = normalize(name); return k in REGIONS || ALIASES[k] == "metro manila" || k.startsWith("region ") }
    fun isProvince(name: String): Boolean = adminKey(name) in PROVINCES
    /** City / municipality by its wording ("City of X", "X City") or the built-in town list ([PhPlaces]). */
    fun looksLikeCity(name: String): Boolean {
        val n = normalize(name)
        if (n.startsWith("city of ") || n.startsWith("municipality of ") || (n.endsWith(" city") && n.split(' ').size <= 4)) return true
        val k = adminKey(name)
        return k != "" && k !in DISTRICTS && k !in PROVINCES && (PhPlaces.isPlace(k) || k in CITIES)
    }

    /** Cities / municipalities beyond [PhPlaces] that addresses name often (folded keys). */
    private val CITIES = setOf("quezon city", "manila", "general santos", "cagayan de oro", "san jose del monte",
        "dasmarinas", "general trias", "lapu lapu", "bacoor", "imus", "kawit", "rosario", "tanza", "naic", "silang",
        "general mariano alvarez", "carmona", "biñan", "binan", "santa rosa", "cabuyao", "calamba", "san pedro",
        "taytay", "cainta", "antipolo", "rodriguez", "san mateo", "marilao", "meycauayan", "bocaue", "malolos",
        "baliwag", "angeles", "mabalacat", "san fernando", "tarlac", "olongapo", "baguio", "dagupan", "lipa", "batangas",
        "tanauan", "lucena", "naga", "legazpi", "iloilo", "bacolod", "cebu", "mandaue", "talisay", "tacloban",
        "ormoc", "dumaguete", "tagbilaran", "davao", "tagum", "digos", "panabo", "samal", "zamboanga", "iligan",
        "butuan", "surigao", "cotabato", "koronadal", "puerto princesa", "calapan", "valenzuela", "malabon", "navotas",
        "caloocan", "pateros", "taguig", "pasig", "makati", "mandaluyong", "san juan", "marikina", "pasay",
        "paranaque", "las pinas", "muntinlupa", "novaliches")

    /** Classify a single name (no commas): admin level, informal district, street, or a business / building name. */
    fun classify(name: String, admin: AdminLookup? = null, context: List<String> = emptyList()): Kind {
        val n = normalize(name)
        if (n.isEmpty()) return Kind.BUSINESS
        if (n.startsWith("barangay ") || n.startsWith("purok ") || n.startsWith("sitio ")) return Kind.BARANGAY
        if (isRegion(name)) return Kind.REGION
        // Many district names are also barangays somewhere ("Fairview", "Commonwealth"): with a context (the address's
        // city / province) the admin lookup decides first; without one the district list wins.
        val lvl = if (admin != null && (context.isNotEmpty() || !isInformalDistrict(name))) admin.level(name, context) else null
        if (lvl == null && isInformalDistrict(name)) return Kind.DISTRICT
        when (lvl) { 1 -> return Kind.REGION; 2 -> return Kind.PROVINCE; 3 -> return Kind.CITY; 4 -> return Kind.BARANGAY }
        if (isProvince(name) && !n.endsWith(" city")) return Kind.PROVINCE
        if (looksLikeCity(name)) return Kind.CITY
        if (STREET_WORD.containsMatchIn(n)) return Kind.STREET
        return Kind.BUSINESS
    }

    // ---------------------------------------------------------------- parsing

    private val STREET_WORD = Regex("\\b(street|avenue|road|boulevard|highway|drive|lane|extension|kalye|daan|circle|circumferential|expressway|service road|bypass|diversion|access road|alley|path|crossing)\\b")
    private val SUBD_WORD = Regex("\\b(subdivision|village|homes|heights|estates?|townhomes|residences|hills|ville|compound|park|gardens|executive|townhouse|condominium|condo|towers?|place|plaza|city homes|meadows|grove|enclave)\\b")
    private val UNIT_RE = Regex("^(unit|units|rm|room|stall|suite|apt|apartment|door|space)\\b\\.?\\s*([a-z0-9-]+)?|^(\\d+(st|nd|rd|th)|ground|upper ground|lower ground|g|ug|lg|mezzanine|basement|\\d+)\\s*(/\\s*)?(f|flr|floor|level|lvl)\\b\\.?|^(g/f|gf|ug|lg|2f|3f|4f|5f)\\b|^(floor|level|lvl)\\s*\\d+", RegexOption.IGNORE_CASE)
    private val ZIP_LEAD = Regex("^(\\d{4})\\s+(.+)$")
    private val ZIP_TAIL = Regex("^(.+?)\\s+(\\d{4})$")
    private val ZIP_ONLY = Regex("^\\d{4}$")
    private val HOUSE = Regex("^(?:#\\s*|no\\.?\\s*|number\\s+)?(\\d+[a-z]?(?:[-/]\\d*[a-z]?)?)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val BLK = Regex("\\b(?:blk|block|bk|b)\\.?\\s*#?\\s*(\\d+[a-z]?)\\b", RegexOption.IGNORE_CASE)
    private val LOT = Regex("\\b(?:lot|lt|l)\\.?\\s*#?\\s*(\\d+[a-z]?(?:-[a-z0-9]+)?)\\b", RegexOption.IGNORE_CASE)
    private val PHASE = Regex("\\b(?:phase|ph|phs)\\.?\\s*([0-9]+[a-z]?|i{1,3}|iv|v|vi{0,3}|ix|x)\\b", RegexOption.IGNORE_CASE)
    private val PUROK = Regex("\\b(purok|prk)\\.?\\s*([0-9]+[a-z]?|[a-z][a-z .'-]*)", RegexOption.IGNORE_CASE)
    private val SITIO = Regex("\\b(sitio|so\\.)\\s*([a-z0-9][a-z0-9 .'-]*)", RegexOption.IGNORE_CASE)
    private val ZONE = Regex("^(zone|zn)\\.?\\s*\\d+[a-z]?$", RegexOption.IGNORE_CASE)
    private val CROSS = Regex("\\s+(?:cor\\.?|corner|crnr\\.?|&|and|at|kanto ng|x)\\s+", RegexOption.IGNORE_CASE)
    private val NEAR = Regex("\\s*\\b(?:near|beside|in front of|infront of|across|across from|tapat ng|malapit sa|behind|along|inside|within)\\b\\s*", RegexOption.IGNORE_CASE)
    private val BRGY_PREFIX = Regex("^(?:brgy|bgy|barangay|bry|brg|bgry)\\.?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val COUNTRY = setOf("philippines", "ph", "pilipinas", "phl", "republic of the philippines")

    /** Splits [address] into its parts. [admin] (optional) recognises admin names beyond the built-in lists. */
    fun parse(address: String, admin: AdminLookup? = null): Parts {
        var houseNo = ""; var unit = ""; var building = ""; var block = ""; var lot = ""; var phase = ""
        var street = ""; var cross = ""; var purok = ""; var sitio = ""; var subd = ""; var brgy = ""; var district = ""
        var city = ""; var province = ""; var region = ""; var zip = ""
        val extra = ArrayList<String>()
        val segs = address.replace('\n', ',').replace(';', ',').split(',').map { it.trim().trim('.', ' ') }
            .filter { it.isNotEmpty() && normalize(it) !in COUNTRY }.toMutableList()

        // 1. From the end: ZIP, region, province, city.
        val tail = ArrayList<String>()
        var i = segs.size - 1
        while (i >= 0) {
            var s = segs[i]
            ZIP_ONLY.find(s)?.let { zip = s; i--; continue }
            ZIP_LEAD.find(s)?.let { zip = it.groupValues[1]; s = it.groupValues[2].trim() }
            ZIP_TAIL.find(s)?.let { if (zip.isEmpty()) { zip = it.groupValues[2]; s = it.groupValues[1].trim() } }
            val ctx = segs.subList(i + 1, segs.size).toList()
            val lvl = admin?.level(s, ctx)
            val isCity = lvl == 3 || (looksLikeCity(s) && !isInformalDistrict(s))
            val isProv = lvl == 2 || (isProvince(s) && !normalize(s).endsWith(" city"))
            // "Lucena, Quezon": a province name that is also a town name is the province when a town comes before it.
            val prevIsCity = i > 0 && segs[i - 1].replace(ZIP_TAIL, "$1").let { p -> admin?.level(p, listOf(s) + ctx) == 3 || looksLikeCity(p) }
            when {
                region.isEmpty() && province.isEmpty() && city.isEmpty() && (isRegion(s) || lvl == 1) -> region = s
                province.isEmpty() && city.isEmpty() && isProv && (!isCity || prevIsCity) -> province = s
                city.isEmpty() && isCity -> city = s
                else -> break
            }
            tail += s
            i--
        }
        val head = segs.subList(0, i + 1).toMutableList()

        // 2. The rest from the start: unit / building / business, block-lot-phase, street, subdivision, barangay...
        var streetIdx = -1
        // Find the street segment: a numbered segment with a street word, else any street word, else a numbered one.
        fun streetLike(s: String) = STREET_WORD.containsMatchIn(normalize(s)) || Regex("\\b(st|ave|rd|blvd|hwy|dr|ext|ln)\\.?$", RegexOption.IGNORE_CASE).containsMatchIn(s)
        fun numbered(s: String) = HOUSE.matches(s) && !UNIT_RE.containsMatchIn(s) && !BLK.containsMatchIn(s.substringBefore(' ') + " ") &&
            !Regex("^\\d+\\s*(st|nd|rd|th)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)
        streetIdx = head.indexOfFirst { numbered(it) && streetLike(it) }
        if (streetIdx < 0) streetIdx = head.indexOfFirst { streetLike(it) && !UNIT_RE.containsMatchIn(it) && !SUBD_WORD.containsMatchIn(normalize(it)) }
        if (streetIdx < 0) streetIdx = head.indexOfFirst { streetLike(it) && !UNIT_RE.containsMatchIn(it) }
        if (streetIdx < 0) streetIdx = head.indexOfFirst { numbered(it) && classify(it.replace(HOUSE, "$2"), admin) !in setOf(Kind.CITY, Kind.PROVINCE, Kind.REGION, Kind.DISTRICT) }

        for ((k, seg0) in head.withIndex()) {
            var seg = seg0
            // Block / lot / phase can sit anywhere ("Blk 5 Lot 12 Ph 2", "B5 L12", "Lot 13").
            fun take(re: Regex, set: (String) -> Unit) {
                val m = re.find(seg) ?: return
                set(m.groupValues[m.groupValues.size - 1].ifEmpty { m.groupValues[1] })
                seg = (seg.substring(0, m.range.first) + " " + seg.substring(m.range.last + 1)).trim().trim(',', '-', ' ')
            }
            if (!streetLike(seg) || k != streetIdx || BLK.containsMatchIn(seg) || LOT.containsMatchIn(seg)) {
                if (block.isEmpty() && Regex("\\b(blk|block|bk)\\b|\\bb\\d", RegexOption.IGNORE_CASE).containsMatchIn(seg)) take(BLK) { block = it }
                if (lot.isEmpty() && Regex("\\b(lot|lt)\\b|\\bl\\d", RegexOption.IGNORE_CASE).containsMatchIn(seg)) take(LOT) { lot = it }
            }
            if (phase.isEmpty() && Regex("\\b(phase|ph|phs)\\.?\\s*([0-9]|[ivx]+\\b)", RegexOption.IGNORE_CASE).containsMatchIn(seg)) take(PHASE) { phase = it }
            PUROK.find(seg)?.let { if (purok.isEmpty()) { purok = it.groupValues[2].trim(); seg = seg.removeRange(it.range).trim() } }
            SITIO.find(seg)?.let { if (sitio.isEmpty()) { sitio = it.groupValues[2].trim(); seg = seg.removeRange(it.range).trim() } }
            if (seg.isEmpty()) continue
            if (ZONE.matches(seg)) { extra += seg; continue }
            val bm = BRGY_PREFIX.find(seg)
            when {
                k == streetIdx -> {
                    // "near X" / "beside X": a landmark, not the street.
                    val nearM = NEAR.find(seg)
                    var st = seg
                    if (nearM != null && nearM.range.first > 0) { extra += seg.substring(nearM.range.last + 1).trim(); st = seg.substring(0, nearM.range.first).trim() }
                    val hm = HOUSE.find(st)
                    if (hm != null && numbered(st)) { houseNo = hm.groupValues[1]; st = hm.groupValues[2].trim() }
                    val parts = st.split(CROSS, limit = 2)
                    street = parts[0].trim()
                    if (parts.size > 1) cross = parts[1].trim()
                }
                UNIT_RE.containsMatchIn(seg) -> if (unit.isEmpty()) unit = seg else extra += seg
                bm != null -> if (brgy.isEmpty()) brgy = bm.groupValues[1].trim() else extra += seg
                k > streetIdx && streetIdx >= 0 && cross.isEmpty() && street.isNotEmpty() && streetLike(seg) && !SUBD_WORD.containsMatchIn(normalize(seg)) -> cross = seg
                SUBD_WORD.containsMatchIn(normalize(seg)) && classify(seg, admin) != Kind.DISTRICT && (k < streetIdx || streetIdx < 0 || k > streetIdx) && subd.isEmpty() &&
                    !(k < streetIdx && unit.isEmpty() && building.isEmpty() && Regex("\\b(tower|towers|plaza|place|condominium|condo)\\b").containsMatchIn(normalize(seg))) -> subd = seg
                isInformalDistrict(seg) && (admin == null || admin.level(seg, tail) != 4) -> if (district.isEmpty()) district = seg else extra += seg
                k > streetIdx && streetIdx >= 0 || (streetIdx < 0 && k > 0) -> {
                    // After the street, before the city: barangay (known or likely) or a district.
                    when (classify(seg, admin, tail)) {
                        Kind.BARANGAY -> if (brgy.isEmpty()) brgy = seg else extra += seg
                        Kind.CITY -> if (city.isEmpty()) city = seg else if (brgy.isEmpty()) brgy = seg else extra += seg
                        Kind.PROVINCE -> if (province.isEmpty()) province = seg else extra += seg
                        Kind.DISTRICT -> if (district.isEmpty()) district = seg else extra += seg
                        else -> when {
                            // Unknown locality between street and city: Google writes the barangay or a district here.
                            admin != null && brgy.isEmpty() -> district = if (district.isEmpty()) seg else { extra += seg; district }
                            district.isEmpty() -> district = seg
                            brgy.isEmpty() -> brgy = seg
                            else -> extra += seg
                        }
                    }
                }
                else -> {
                    // Before the street: unit, building or business name.
                    if (building.isEmpty() && Regex("\\b(building|bldg|tower|towers|plaza|center|centre|mall|condominium|condo|arcade|complex|hall|wing)\\b", RegexOption.IGNORE_CASE).containsMatchIn(seg)) building = seg
                    else extra += seg
                }
            }
        }
        // Nothing recognised as the city but a trailing locality: "Congressional Ave, Marikina" when Marikina was not listed.
        if (city.isEmpty() && district.isNotEmpty() && head.lastOrNull() == district && tail.isEmpty() && admin == null && !isInformalDistrict(district)) { city = district; district = "" }
        return Parts(houseNo, unit, building, block, lot, phase, street, cross, purok, sitio, subd, brgy, district,
            city, province, region, zip, extra)
    }
}
