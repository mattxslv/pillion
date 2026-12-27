package app.pillion.nav.search

import app.pillion.nav.geo.Geo
import app.pillion.nav.geo.LatLng

/*
 * Destination confidence (docs/DESTINATION_MODEL.md, docs/CONFIDENCE.md). Pure functions over candidates that the
 * resolver (jsMain ShareResolver) gathered: separate evidence dimensions, each 0..1 or null when there is no
 * evidence (null is never treated as high), plain-language reasons, and the classification
 * VERIFIED / NEEDS_CONFIRMATION / UNRESOLVED. Nothing here does I/O, so it is unit-tested in commonTest.
 */

/** Classification of a destination (contract values). */
enum class Classification { VERIFIED, NEEDS_CONFIRMATION, UNRESOLVED }

/** Contract `kind`. */
enum class PlaceKind(val json: String) {
    BUSINESS("business"), LANDMARK("landmark"), AREA("area"), ADDRESS("address"), STREET("street"),
    COORDINATE("coordinate"), PERSONAL("personal"),
}

/** How the candidate's own data carries what the rider asked for (drives the identity dimension). */
enum class NameMatch {
    /** Coordinates the rider picked (dropped pin, geo:, plus code). */
    EXACT_POINT,
    /** A personal verified place whose name / alias the request names. */
    PERSONAL,
    /** A personal place that only partly matches the request. */
    PERSONAL_WEAK,
    /** Every distinctive word of the request is in the place's name / street / town (or verified as its town). */
    FULL,
    /** Words not in the place that name no known place ("Tempura"): probably descriptions. */
    DESCRIPTIVE_MISSING,
    /** Words not in the place that could not be checked (no connection). */
    UNCHECKED_MISSING,
    /** An area / town found by its own name (its point is a centroid). */
    PLACE_NAME,
    /** The business is in no data; other shops at the same house number and street. */
    ADDRESS_AT,
    /** The business is in no data; only the street (or district) was found. */
    STREET_ONLY,
}

/** Whether the request identifies one branch of a chain. */
enum class BranchState {
    NOT_CHAIN,
    /** The request's NAME names the branch ("SM City Dasmariñas", "Jollibee Visayas Avenue"). */
    NAMED,
    /** Only the shared ADDRESS (a street, a town) points at this branch: a long street may have several. */
    NAMED_BY_ADDRESS,
    UNNAMED,
}

/** Contract reason codes. */
object ReasonCode {
    const val BRANCH_CONFLICT = "branch_conflict"
    const val POSITION_CONFLICT = "position_conflict"
    const val OUTSIDE_ADMIN = "outside_admin"
    const val ADMIN_CENTROID = "admin_centroid"
    const val NO_GEOMETRY = "no_geometry"
    const val AREA_RESULT = "area_result"
    const val APPROXIMATE_ADDRESS = "approximate_address"
    const val UNMATCHED_WORDS = "unmatched_words"
    const val SNAP_FAR = "snap_far"
    const val ARRIVAL_UNCERTAIN = "arrival_uncertain"
    const val SINGLE_SOURCE = "single_source"
    const val STALE = "stale"
}

/** Contract error codes. */
object ErrorCode {
    const val MISSING_INFO = "missing_info"
    const val NOT_FOUND = "not_found"
    const val GPS_UNAVAILABLE = "gps_unavailable"
    const val LOCATION_DENIED = "location_denied"
    const val NETWORK_UNAVAILABLE = "network_unavailable"
    const val INITIALIZING = "initializing"
    const val AMBIGUOUS = "ambiguous"
    const val UNVERIFIED = "unverified"
    const val ROUTING_FAILED = "routing_failed"
}

class Reason(val code: String, val text: String) {
    override fun toString() = "$code: $text"
}

/** One source record behind a candidate. [upstream] = who really collected the data (see [Confidence.upstreamOf]). */
class SourceRef(val src: String, val id: String, val pos: LatLng, val upstream: String)

/** The candidate against a landmark / property outline (PositionCheck plug-in). */
class PropertyEvidence(val osm: String, val inside: Boolean, val distanceM: Double,
    /** Inside, or within the category's tolerance of the outline (PositionCheck: inside / near property, point agrees). */
    val withinTolerance: Boolean = inside, val name: String = "")

/** What the position check (landmark pack, admin areas, suspect coordinates) says about one candidate. */
class PositionInfo(
    val property: PropertyEvidence?,
    /** A better position from a uniquely identified OSM property (its representative point), with its name / ref. */
    val proposed: Pair<LatLng, String>?,
    val proposedRef: String = "",
    /** Contract reasons from the check (position_conflict, outside_admin, admin_centroid, branch_conflict). */
    val reasons: List<Reason> = emptyList(),
    /** A placeholder / stacked coordinate: the point says nothing about where the place is. */
    val suspect: Boolean = false,
    /** An OpenStreetMap point of the same name within the point tolerance (an independent position, upstream osm). */
    val osmPointAgrees: Boolean = false,
)

/** Another position given for the SAME candidate (another source disagreeing). */
class Alternative(val src: String, val pos: LatLng, val distanceM: Double, val why: String)

/** Evidence dimensions, each 0..1 or null = no evidence. */
class Dimensions(
    val identity: Double?, val branch: Double?, val position: Double?, val address: Double?, val admin: Double?,
    val freshness: Double?, val independentSources: Int, val arrival: Double?,
) {
    override fun toString() = "identity=$identity branch=$branch position=$position address=$address admin=$admin " +
        "freshness=$freshness sources=$independentSources arrival=$arrival"
}

/**
 * A destination candidate with its evidence. The resolver fills the evidence fields; [Confidence.assess] fills
 * [dims], [reasons] and [classification].
 */
class DestCandidate(
    val name: String,
    val pos: LatLng,
    val kind: PlaceKind,
    val nameMatch: NameMatch,
    val sources: List<SourceRef> = emptyList(),
    val category: String = "",
    val street: String = "",
    var city: String = "",
    var barangay: String = "",
    var province: String = "",
    /** Distinctive request words found nowhere in this place. */
    val missing: List<String> = emptyList(),
) {
    var id = ""
    var branch: String? = null
    var building: String? = null
    var property: PropertyEvidence? = null
    val alternatives = ArrayList<Alternative>()
    /** Inside the admin area(s) the request names (true), outside (false), not checked (null). */
    var adminInside: Boolean? = null
    /** Request words verified as the admin area this candidate lies in ("davao" -> Davao City contains it). */
    val verifiedWords = HashSet<String>()
    /** The shared street address against the candidate's own street / town: 0..1, null = nothing to compare. */
    var addressAgreement: Double? = null
    /** The point is an area's centre (centroid), not a building. */
    var centroid = false
    var freshness: Double? = null
    var arrival: Double? = null
    var personalId: String? = null
    var verifiedAt: String? = null
    var distanceKm: Double? = null
    /** Set by [Confidence.decide]: independent sources put the same place far apart. */
    var positionConflict = false
    var branchState = BranchState.NOT_CHAIN
    /** Words of a chain candidate's own name that are neither the brand, the branch, nor its street / town ("Petron TREATS"). */
    var extraWords: List<String> = emptyList()
    /** Set by the resolver: the chain/brand display name when the request names a chain. */
    var chainName: String? = null
    /** Admin level at which the candidate lies inside the area the request names (4 barangay, 3 city, 2 province). */
    var adminLevel = 0
    /** Placeholder / stacked coordinate (PositionCheck). */
    var suspect = false
    /** An OSM point of the same name agrees within the point tolerance (counts as an osm upstream). */
    var osmPointAgrees = false
    /** Extra reasons from the position check. */
    val checkReasons = ArrayList<Reason>()
    /** Its own name states a town it lies outside of (a misplaced copy). */
    var nameTownConflict = false
    /** Matched by an alternative / short name of the data (OSM alt_name / short_name: "MOA", "UST"): an exact name. */
    var aliasMatched = false
    /** For a landmark candidate: does its outline (plus the family tolerance) hold [p]? Set by the landmark plug-in. */
    var containsPoint: ((LatLng) -> Boolean)? = null

    /** The same candidate with other [sources], keeping every piece of evidence (landmark merge). */
    fun withSources(src: List<SourceRef>, at: LatLng = pos): DestCandidate {
        val n = DestCandidate(name, at, kind, nameMatch, src, category, street, city, barangay, province, missing)
        n.id = id; n.branch = branch; n.building = building; n.property = property; n.alternatives += alternatives
        n.adminInside = adminInside; n.verifiedWords += verifiedWords; n.addressAgreement = addressAgreement; n.centroid = centroid
        n.freshness = freshness; n.arrival = arrival; n.personalId = personalId; n.verifiedAt = verifiedAt; n.distanceKm = distanceKm
        n.positionConflict = positionConflict; n.branchState = branchState; n.chainName = chainName; n.extraWords = extraWords
        n.adminLevel = adminLevel; n.suspect = suspect; n.osmPointAgrees = osmPointAgrees; n.checkReasons += checkReasons
        n.containsPoint = containsPoint; n.nameTownConflict = nameTownConflict; n.aliasMatched = aliasMatched
        return n
    }

    var dims = Dimensions(null, null, null, null, null, null, 0, null)
    val reasons = ArrayList<Reason>()
    var classification = Classification.UNRESOLVED

    val upstreams: Set<String> get() = sources.map { Confidence.upstreamOf(it.upstream.ifEmpty { it.src }) }.toSet()
    fun label(): String = listOf(name, city).filter { it.isNotEmpty() }.distinct().joinToString(", ")
}

/** Result of [Confidence.decide] for a whole request. */
class Decision(
    /** Contract state: confirmed (VERIFIED, may route), needs_choice, needs_confirmation, unresolved. */
    val state: String,
    val classification: Classification,
    /** Ordered (distance with a fix, else town / name), ids c1, c2… assigned. */
    val candidates: List<DestCandidate>,
    val selected: DestCandidate?,
    val reasons: List<Reason>,
    val confidence: Dimensions?,
    val errorCode: String?,
    val message: String,
)

object Confidence {
    // ------------------------------------------------------------------ provenance

    /**
     * Upstream provider of a source key or name. Nominatim, Photon and an offline OpenStreetMap index all serve
     * OpenStreetMap data: ONE upstream ("osm"). Overture's Foursquare records and Foursquare itself: one
     * ("foursquare"). Overture records whose dataset is unknown (the current pack drops it): "overture".
     */
    fun upstreamOf(src: String): String {
        val s = src.lowercase()
        return when {
            s.isEmpty() -> "unknown"
            "personal" in s || s == "rider" -> "personal"
            "openstreetmap" in s || "nominatim" in s || "photon" in s || s == "osm" || s.startsWith("osm") -> "osm"
            "foursquare" in s || s == "fsq" -> "foursquare"
            "meta" in s || "facebook" in s -> "meta"
            "microsoft" in s || "bing" in s -> "microsoft"
            "alltheplaces" in s || "all the places" in s -> "alltheplaces"
            "wikidata" in s -> "wikidata"
            "overture" in s -> "overture"
            else -> s
        }
    }

    /** Contract `src` key for a [Place.source] string. */
    fun srcKey(source: String): String {
        val s = source.lowercase()
        return when {
            "photon" in s -> "photon"
            "personal" in s -> "personal"
            "openstreetmap" in s || "nominatim" in s -> "nominatim"
            "overture" in s -> "overture"
            "wikidata" in s -> "wikidata"
            else -> s.ifEmpty { "unknown" }
        }
    }

    /** Number of independent upstreams behind [sources] (personal counts as its own upstream). */
    fun independentSources(sources: List<SourceRef>): Int =
        sources.map { upstreamOf(it.upstream.ifEmpty { it.src }) }.distinct().size

    // ------------------------------------------------------------------ categories

    private fun has(c: String, vararg ws: String) = ws.any { c.contains(it) }

    /**
     * How far apart two records of the SAME place may lie and still agree, by category: a small shop or
     * restaurant ~200 m, a fuel station 150 m, a mall 500 m, a hospital / park 400 m, a campus 1 km, a
     * subdivision 1.2 km, a barangay 1.5 km, an area (district / town) 3 km.
     */
    fun toleranceM(category: String, kind: PlaceKind = PlaceKind.BUSINESS): Double {
        if (kind == PlaceKind.AREA) return 3000.0
        if (kind == PlaceKind.STREET) return 1000.0
        val c = PlaceText.lowerFold(category)
        return when {
            has(c, "fuel", "gas station", "petrol", "gasoline") -> 150.0
            has(c, "airport") -> 2000.0
            has(c, "barangay", "suburb", "neighbourhood", "neighborhood", "quarter", "district") -> 1500.0
            has(c, "subdivision", "residential", "village", "housing", "estate") -> 1200.0
            has(c, "university", "college", "campus") -> 1000.0
            has(c, "mall", "shopping cent", "department store", "market", "supermarket", "hypermarket") -> 500.0
            has(c, "hospital", "stadium", "park", "cemetery", "church", "cathedral", "terminal", "station", "museum") -> 400.0
            has(c, "school") -> 300.0
            else -> 200.0
        }
    }

    /** Big named things (malls, hospitals, campuses…) are landmarks; other named places are businesses. */
    fun kindOf(category: String): PlaceKind {
        val c = PlaceText.lowerFold(category)
        return if (has(c, "mall", "shopping cent", "hospital", "university", "college", "campus", "school", "stadium",
                "park", "church", "cathedral", "museum", "airport", "terminal", "monument", "plaza", "cemetery", "arena")) PlaceKind.LANDMARK
        else PlaceKind.BUSINESS
    }

    // ------------------------------------------------------------------ chains and branches

    /**
     * Brands with many branches in the Philippines (folded tokens, as [PlaceText.tokens] gives them). A request
     * that starts with one and names no branch never goes straight to one branch.
     */
    val CHAINS: List<List<String>> = listOf(
        "jollibee", "mcdonald", "mcdo", "starbucks", "italianni", "al dente", "sm", "robinsons", "petron", "shell",
        "caltex", "seaoil", "phoenix", "cleanfuel", "unioil", "total", "mercury drug", "7 eleven", "seven eleven",
        "ministop", "familymart", "lawson", "alfamart", "chowking", "greenwich", "mang inasal", "kfc", "max",
        "red ribbon", "goldilocks", "puregold", "savemore", "waltermart", "watsons", "generika", "the generics pharmacy",
        "south star drug", "rose pharmacy", "bdo", "bpi", "metrobank", "landbank", "security bank", "pnb", "rcbc",
        "unionbank", "chinabank", "eastwest", "cebuana lhuillier", "lhuillier", "palawan pawnshop", "lbc",
        "ace hardware", "wilcon", "handyman", "citymall", "vista mall", "ayala malls", "gaisano", "shakey",
        "pizza hut", "yellow cab", "army navy", "bonchon", "potato corner", "burger king", "wendy", "tokyo tokyo",
        "yoshinoya", "coffee bean", "tim hortons", "dunkin", "krispy kreme", "kenny rogers", "andok", "baliwag",
        "sbarro", "gong cha", "chatime", "serenitea", "infinitea", "cafe amazon", "but first coffee", "highlands coffee",
        "motortrade", "yamaha", "honda", "suzuki", "kawasaki", "toyota", "mitsubishi", "nissan", "hyundai", "ford",
        "st luke", "saint luke", "medical city", "makati medical", "unihealth", "healthway", "hi precision",
        "ever", "national book store", "fully booked", "miniso", "daiso", "uniqlo", "landers", "s r", "snr",
        "shopwise", "rustan", "metro supermarket", "dali", "uncle john", "family mart",
    ).map { PlaceText.tokens(it) }.sortedByDescending { it.size }

    /**
     * Words of a chain's name that say WHAT kind of outlet it is, not WHICH one: "SM City" or "Petron Gas
     * Station" name no branch. ("Megamall", "North EDSA", a town or street do.)
     */
    private val OUTLET_WORDS = setOf(
        "city", "supermarket", "hypermarket", "store", "department", "drug", "drugs", "drugstore", "pharmacy",
        "station", "gas", "service", "branch", "outlet", "express", "kiosk", "drive", "thru", "dt", "reserve",
        "restaurant", "resto", "cafe", "coffee", "bank", "atm", "medical", "center", "centre", "hospital", "clinic",
        "dealer", "dealership", "shop", "3s", "motors", "motor", "cars", "pawnshop", "hardware", "mall", "malls",
        "pizza", "bakeshop", "foods", "food", "chicken", "grill", "and", "philippines", "inc", "corp",
    )

    /** Outlet words that never make another place ("branch", "inc"); "mall", "hospital", "center" do ("UST Hospital"). */
    private val MINOR_OUTLET = setOf("branch", "outlet", "inc", "corp", "main", "official", "philippines", "and")

    /** The chain the request [tokens] start with (its tokens), or null. */
    fun chainOf(tokens: List<String>): List<String>? {
        val t = if (tokens.firstOrNull() == "the") tokens.drop(1) else tokens
        return CHAINS.firstOrNull { b -> b.isNotEmpty() && t.size >= b.size && t.subList(0, b.size) == b }
    }

    /**
     * Words of the request that could name the branch: distinctive words after the brand, minus outlet-type
     * words, house numbers and postal codes ("SM City Dasmariñas" -> [dasmarinas]; "Jollibee" -> []).
     */
    fun branchWords(tokens: List<String>, brand: List<String>): List<String> {
        val t = if (tokens.firstOrNull() == "the") tokens.drop(1) else tokens
        val rest = if (t.size >= brand.size && t.subList(0, brand.size) == brand) t.drop(brand.size) else t.filter { it !in brand }
        // ("manila" is generic for search, but names a branch: "Robinsons Place Manila".)
        return rest.filter { (it !in PlaceText.GENERIC || it == "manila") && it !in OUTLET_WORDS && !it.any { c -> c.isDigit() } && it.length >= 2 }.distinct()
    }

    /** [word] (or its alias' words: "bgc" -> bonifacio global city) is in the candidate's name, street or towns. */
    fun present(c: DestCandidate, word: String): Boolean {
        val fields = listOf(c.name, c.street, c.city, c.barangay, c.province).map { PlaceText.lowerFold(it) }
        fun hit(w: String) = fields.any { PlaceText.wordEq(it, w) } || PlaceText.joinedWordsHit(c.name, w)
        if (hit(word) || word in c.verifiedWords) return true
        val alias = ShareCheck.ALIASES[word] ?: return false
        val aw = PlaceText.tokens(alias).filter { it !in PlaceText.GENERIC }
        return aw.isNotEmpty() && aw.all { hit(it) }
    }

    /** Distinctive words of [c]'s name that the request doesn't have (generic, outlet, place words and its own street / town excluded). */
    fun ownWords(c: DestCandidate, requestTokens0: Set<String>, chainMode: Boolean = false): List<String> {
        // The request's words with their well-known expansions ("bgc" -> bonifacio global city, "qc" -> quezon city).
        val requestTokens = requestTokens0 + requestTokens0.flatMap { w -> listOfNotNull(ShareCheck.ALIASES[w], PhAddress.ALIASES[w]).flatMap { PlaceText.tokens(it) } }
        val outlet = if (chainMode) OUTLET_WORDS else MINOR_OUTLET
        if (c.kind == PlaceKind.AREA || c.kind == PlaceKind.STREET || c.kind == PlaceKind.ADDRESS || c.kind == PlaceKind.COORDINATE || c.aliasMatched) return emptyList()
        val own = PlaceText.lowerFold(listOf(c.street, c.city, c.barangay, c.province).joinToString(" "))
        fun placeLike(w: String) = w in PlaceText.GENERIC || w in outlet || PlaceText.wordEq(own, w) || PhPlaces.isPlace(w) ||
            ShareCheck.ALIASES.containsKey(w) || w.any { ch -> ch.isDigit() }
        // Town / street words count as descriptors only at the END of the name ("Lucky Chinatown Mall - Binondo,
        // Manila"); at the start they are part of another name ("San Simon High School" is not "Pampanga High School").
        val ws = PlaceText.tokens(c.name).toMutableList()
        // A number the request has and the name contradicts ("Makati Homes 1" vs "Makati Homes 2", "Phase 3").
        val rn = requestTokens.filter { t -> t.all { it.isDigit() } }.toSet()
        val cn = ws.filter { t -> t.all { it.isDigit() } }.toSet()
        val numClash = rn.isNotEmpty() && cn.isNotEmpty() && rn.intersect(cn).isEmpty()
        while (ws.isNotEmpty() && ws.last() !in requestTokens && placeLike(ws.last())) ws.removeAt(ws.size - 1)
        return (if (numClash) listOf("#" + cn.sorted().joinToString("/")) else emptyList()) + ws.filter { w -> w !in requestTokens && w !in PlaceText.GENERIC && w !in outlet && w.length >= 3 &&
            !w.any { ch -> ch.isDigit() } && requestTokens.none { r -> r.length >= 4 && (w.startsWith(r) || r.startsWith(w)) } }
    }

    /** Longest common prefix of the candidates' distinctive name words: the brand of a chain found in the data. */
    private fun commonBrand(cands: List<DestCandidate>): List<String> {
        val lists = cands.map { PlaceText.tokens(it.name).filter { w -> w !in PlaceText.GENERIC } }
        val first = lists.firstOrNull() ?: return emptyList()
        var n = first.size
        for (l in lists) { var i = 0; while (i < n && i < l.size && l[i] == first[i]) i++; n = i }
        return first.take(maxOf(n, 1))
    }

    // ------------------------------------------------------------------ one candidate

    private fun identityOf(m: NameMatch): Double = when (m) {
        NameMatch.EXACT_POINT, NameMatch.PERSONAL -> 1.0
        NameMatch.FULL -> 0.9
        NameMatch.PLACE_NAME -> 0.8
        NameMatch.PERSONAL_WEAK, NameMatch.DESCRIPTIVE_MISSING -> 0.6
        NameMatch.UNCHECKED_MISSING -> 0.45
        NameMatch.ADDRESS_AT -> 0.3
        NameMatch.STREET_ONLY -> 0.15
    }

    /**
     * Fills [c]'s dimensions, reasons and classification. VERIFIED needs strong identity (>= 0.8), strong
     * position (>= 0.8: two independent upstreams agree, a property outline contains it, a personal place or a
     * picked point), no branch conflict, not outside the named town, and no blocking reason.
     */
    fun assess(c: DestCandidate) {
        c.reasons.clear()
        val n0 = independentSources(c.sources)
        // An OSM point of the same name confirming the position is an independent (osm) upstream when we lack one.
        val n = if (c.osmPointAgrees && "osm" !in c.upstreams) n0 + 1 else n0
        val exact = c.nameMatch == NameMatch.EXACT_POINT || c.nameMatch == NameMatch.PERSONAL || c.personalId != null
        // A chain candidate with words of its own ("Petron Treats" for "Petron") may be another business using the brand.
        val identity = if (c.extraWords.isNotEmpty()) minOf(0.6, identityOf(c.nameMatch)) else identityOf(c.nameMatch)
        val branch: Double? = when (c.branchState) {
            BranchState.NAMED -> if (c.adminInside == true) 0.95 else 0.9
            BranchState.NAMED_BY_ADDRESS -> 0.7
            BranchState.UNNAMED -> 0.2
            BranchState.NOT_CHAIN -> if (c.positionConflict) 0.3 else null
        }
        val prop = c.property
        var position: Double = when {
            exact -> 1.0
            c.suspect -> 0.3
            prop != null && prop.withinTolerance -> 0.95
            prop != null -> 0.25
            c.centroid -> 0.3
            c.kind == PlaceKind.STREET || c.nameMatch == NameMatch.STREET_ONLY -> 0.2
            c.kind == PlaceKind.ADDRESS || c.nameMatch == NameMatch.ADDRESS_AT -> 0.5
            c.positionConflict -> 0.25
            n >= 2 -> 0.85
            // One OpenStreetMap POI (Nominatim / Photon / offline OSM count once): mapped on imagery, usually at its
            // door; strong when the name is the request's and the town agrees (checked below).
            c.upstreams.firstOrNull() == "osm" -> 0.7
            // One Overture record lying inside the BARANGAY the request names: the listing's area agrees with
            // the share's at street-block scale (a city is too big to say anything about a shop's door).
            n == 1 && c.adminLevel >= 4 -> 0.75
            n == 1 -> 0.5
            else -> 0.3
        }
        // Inside the town / barangay the request names (offline admin polygons, or the online place lookup).
        if (!exact && c.adminInside == true && position >= 0.5 && !c.positionConflict) position = minOf(0.95, position + 0.1)
        if (c.adminInside == false) position = minOf(position, 0.2)
        position = kotlin.math.round(position * 1000) / 1000      // 0.7 + 0.1 must be 0.8, not 0.7999…
        val admin: Double? = when (c.adminInside) { true -> 1.0; false -> 0.0; null -> null }
        c.dims = Dimensions(identity, branch, position, c.addressAgreement, admin, c.freshness, n, c.arrival)

        val what = c.chainName ?: c.name
        if (c.branchState == BranchState.NAMED_BY_ADDRESS)
            c.reasons += Reason(ReasonCode.BRANCH_CONFLICT, "Only the address points at this branch of $what: check it is the right one")
        if (c.branchState == BranchState.UNNAMED)
            c.reasons += Reason(ReasonCode.BRANCH_CONFLICT, "$what has several branches and the request doesn't say which one")
        if (c.positionConflict)
            c.reasons += Reason(ReasonCode.POSITION_CONFLICT, "Sources put \"${c.name}\" at different spots" +
                (c.alternatives.firstOrNull()?.let { " (${fmtM(it.distanceM)} apart)" } ?: ""))
        if (prop != null && !prop.withinTolerance)
            c.reasons += Reason(ReasonCode.POSITION_CONFLICT, "${fmtM(prop.distanceM)} outside the outline of ${prop.name.ifEmpty { c.name }}")
        for (r in c.checkReasons) if (c.reasons.none { it.code == r.code }) c.reasons += r
        if (c.suspect && c.reasons.none { it.code == ReasonCode.ADMIN_CENTROID })
            c.reasons += Reason(ReasonCode.ADMIN_CENTROID, "The pin is a placeholder point shared by many places")
        if (c.adminInside == false) c.reasons += Reason(ReasonCode.OUTSIDE_ADMIN, "Not inside the town the request names")
        if (c.kind == PlaceKind.AREA) c.reasons += Reason(ReasonCode.AREA_RESULT, "\"${c.name}\" is an area, not one building")
        if (c.centroid) c.reasons += Reason(ReasonCode.ADMIN_CENTROID, "The pin is the centre of ${c.name}, not an exact spot")
        if (c.kind == PlaceKind.ADDRESS || c.kind == PlaceKind.STREET)
            c.reasons += Reason(ReasonCode.APPROXIMATE_ADDRESS, if (c.kind == PlaceKind.STREET) "Only the street was found, not the place itself"
                else "Found by its street address, not by name")
        if (c.nameMatch == NameMatch.DESCRIPTIVE_MISSING || c.nameMatch == NameMatch.UNCHECKED_MISSING || c.nameMatch == NameMatch.PERSONAL_WEAK) {
            val ws = c.missing.joinToString(", ")
            c.reasons += Reason(ReasonCode.UNMATCHED_WORDS, if (c.nameMatch == NameMatch.UNCHECKED_MISSING) "Couldn't check \"$ws\" (no connection)"
                else if (ws.isEmpty()) "The name only partly matches" else "Words not in its name: $ws")
        }
        if (c.extraWords.isNotEmpty())
            c.reasons += Reason(ReasonCode.UNMATCHED_WORDS, "Its name has words the request doesn't: ${c.extraWords.joinToString(", ")}")
        if (c.kind == PlaceKind.LANDMARK && prop == null && !exact)
            c.reasons += Reason(ReasonCode.NO_GEOMETRY, "No outline of ${c.name} to check the position against")
        if (!exact && n <= 1 && c.kind != PlaceKind.AREA && c.kind != PlaceKind.STREET && c.kind != PlaceKind.ADDRESS)
            c.reasons += Reason(ReasonCode.SINGLE_SOURCE, "Only one data source knows this place")
        c.arrival?.let { if (it < 0.5) c.reasons += Reason(ReasonCode.ARRIVAL_UNCERTAIN, "The way in is not known") }
        c.freshness?.let { if (it < 0.5) c.reasons += Reason(ReasonCode.STALE, "The data may be out of date") }

        val blocking = setOf(ReasonCode.BRANCH_CONFLICT, ReasonCode.POSITION_CONFLICT, ReasonCode.OUTSIDE_ADMIN,
            ReasonCode.AREA_RESULT, ReasonCode.ADMIN_CENTROID, ReasonCode.APPROXIMATE_ADDRESS, ReasonCode.UNMATCHED_WORDS)
        c.classification = when {
            identity < 0.1 -> Classification.UNRESOLVED
            identity >= 0.8 && position >= 0.8 && (branch == null || branch >= 0.8) && admin != 0.0 &&
                c.reasons.none { it.code in blocking } -> Classification.VERIFIED
            else -> Classification.NEEDS_CONFIRMATION
        }
    }

    private fun fmtM(m: Double) = if (m >= 1000) "${(m / 100).toInt() / 10.0} km" else "${m.toInt()} m"

    // ------------------------------------------------------------------ the whole request

    /**
     * Decides a request from its credible candidates ([cands]: wrong-town matches already removed).
     * [requestText] = the most specific text of the request (name + address), used to tell whether it names a
     * branch. [near] = the rider (orders the list only; it never picks a branch).
     */
    fun decide(cands: List<DestCandidate>, requestText: String, near: LatLng?, nameText: String = requestText, streetText: String = ""): Decision {
        if (cands.isEmpty()) return Decision("unresolved", Classification.UNRESOLVED, emptyList(), null, emptyList(), null,
            ErrorCode.NOT_FOUND, "no place found")
        for (c in cands) c.distanceKm = near?.let { Geo.distance(it, c.pos) / 1000.0 }

        // A personal verified place the request names wins outright.
        val strong = cands.filter { it.nameMatch == NameMatch.PERSONAL }.sortedWith(compareBy({ it.name }, { it.pos.lat }, { it.pos.lon }))
        if (strong.isNotEmpty()) return single(strong.first())

        val personal = cands.filter { it.kind == PlaceKind.PERSONAL }
        val tokens = PlaceText.tokens(requestText)
        val chain = chainOf(tokens)
        var others = cands.filter { it.kind != PlaceKind.PERSONAL }
        // A unique (non-chain) name: records whose name is exactly the request's (apart from generic, outlet and
        // place words, or words of their own street / town) are the place; records that only CONTAIN the name
        // ("Timezone Fairview Terraces", "Admitting Section - Davao Doctors Hospital") are tenants or departments
        // and drop out when an exact one exists.
        if ((chain == null || branchWords(tokens, chain).isNotEmpty()) && others.size > 1) {
            val nameTokens = PlaceText.tokens(nameText).toSet() + tokens
            val exact = others.filter { ownWords(it, nameTokens, chain != null).isEmpty() }
            // (Only records of an upstream that also has the exact name drop out: those are its tenants / departments;
            // another upstream writing the name a little differently may well be the same place.)
            if (exact.isNotEmpty() && exact.size < others.size) {
                val ups = exact.flatMap { it.upstreams }.toSet()
                // The exact name confirmed by two upstreams or an outline: every other record is a tenant / department.
                val confirmed = ups.size >= 2 || exact.any { it.property?.withinTolerance == true }
                // Unconfirmed exact name: records far from it (> 5 km) that start with the same words are other places
                // of that name ("Ateneo" -> Ateneo de Manila / de Davao), kept so the rider can choose.
                fun farFromExact(c: DestCandidate) = exact.all { e -> Geo.distance(e.pos, c.pos) > 5000 }
                // A one-word request ("Ateneo", "UST") names a family of places: far records are kept even then.
                val oneWord = nameTokens.count { it !in PlaceText.GENERIC } <= 1
                others = others.filter { c -> c in exact || (!confirmed && c.upstreams.none { it in ups }) || ((!confirmed || oneWord) && farFromExact(c)) }
            }
        }
        var keep = others
        var reason: Reason? = null

        fun far(a: DestCandidate, b: DestCandidate) =
            Geo.distance(a.pos, b.pos) > maxOf(toleranceM(a.category, a.kind), toleranceM(b.category, b.kind))
        val pairs = ArrayList<Pair<DestCandidate, DestCandidate>>()
        for (i in others.indices) for (j in i + 1 until others.size) if (far(others[i], others[j])) pairs += others[i] to others[j]
        val sameUpstreamFar = pairs.any { (a, b) -> a.upstreams.intersect(b.upstreams).isNotEmpty() }
        val named = cands.firstOrNull()?.name ?: ""
        // Copies of ONE (non-chain) place inside the town the request names (Overture often lists an institution
        // twice): when exactly one of them has independent position evidence (a property outline it lies in, two
        // upstreams agreeing, an OSM point of that name) and the others have none, it is the place; the others
        // are kept as alternatives. Evidence decides, never proximity.
        fun strong(c: DestCandidate) = c.adminInside != false && !c.suspect &&
            (c.property?.withinTolerance == true || independentSources(c.sources) >= 2 || c.osmPointAgrees)
        var resolvedCopies = false
        val reqTokens = PlaceText.tokens(nameText).toSet() + tokens
        if (chain == null && pairs.isNotEmpty() && others.size >= 2 && others.all { ownWords(it, reqTokens).isEmpty() }) {
            val st = others.filter { strong(it) }
            if (st.size == 1 && others.filter { it !== st[0] }.all { o -> independentSources(o.sources) <= 1 && o.property?.withinTolerance != true && !o.osmPointAgrees }) {
                val w = st[0]
                for (o in others) if (o !== w) {
                    val d = Geo.distance(o.pos, w.pos)
                    w.alternatives += Alternative(srcList(o), o.pos, d, "${srcList(o)} lists it ${fmtM(d)} away (no other source agrees)")
                }
                keep = listOf(w); resolvedCopies = true
            }
        }
        val chainLike = !resolvedCopies && (chain != null || sameUpstreamFar)

        if (resolvedCopies) {
            // nothing more to decide
        } else if (chainLike && others.isNotEmpty()) {
            val brand = chain ?: commonBrand(others)
            val bw = branchWords(tokens, brand)
            // A word of the shared STREET must be in the candidate's street or name ("Quezon Avenue" is not "Quezon City").
            val streetOnly = PlaceText.tokens(streetText).toSet() - PlaceText.tokens(nameText).toSet()
            fun hit(c: DestCandidate, w: String) = if (w in streetOnly) {
                val nm = PlaceText.lowerFold(c.name).replace("$w city", " ")
                PlaceText.wordEq(PlaceText.lowerFold(c.street), w) || PlaceText.joinedWordsHit(c.street, w) || PlaceText.wordEq(nm, w)
            } else present(c, w)
            val matching = if (bw.isEmpty()) emptyList() else others.filter { c -> bw.all { hit(c, it) } }
            // A branch whose own NAME carries the branch words ("SEC Motosupply - Pangasinan") beats one that only
            // lies in the named province / town ("SEC Motosupply - Urdaneta", also in Pangasinan).
            val byName = matching.filter { c -> bw.all { w -> PlaceText.wordEq(PlaceText.lowerFold(c.name), w) || PlaceText.joinedWordsHit(c.name, w) } }
            // A branch word that is an area ("BGC"): records lying in it (verified by the admin areas) beat records that
            // only mention it in their name (a doctor's clinic "St. Luke's … BGC" placed in Quezon City).
            val inArea = matching.filter { c -> bw.any { it in c.verifiedWords } }
            val both = inArea.filter { c -> c in byName }
            var identified = when { both.isNotEmpty() -> both; byName.isNotEmpty() -> byName; inArea.isNotEmpty() -> inArea; else -> matching }
            if (identified.size > 1 && identified.all { ownWords(it, reqTokens, true).isEmpty() }) {
                // Several records of the SAME named branch ("SM Southmall" listed three times): one with independent
                // position evidence and the others with none -> it is the branch, the others are alternatives.
                val st = identified.filter { strong(it) }
                if (st.size == 1 && identified.filter { it !== st[0] }.all { o -> independentSources(o.sources) <= 1 && o.property?.withinTolerance != true && !o.osmPointAgrees }) {
                    for (o in identified) if (o !== st[0]) {
                        val d = Geo.distance(o.pos, st[0].pos)
                        st[0].alternatives += Alternative(srcList(o), o.pos, d, "${srcList(o)} lists it ${fmtM(d)} away (no other source agrees)")
                    }
                    identified = st
                }
            }
            val chainName = if (chain != null) displayBrand(named, chain) else displayBrand(named, brand)
            if (chain != null) for (c in others) {
                val own = listOf(c.street, c.city, c.barangay, c.province).joinToString(" ").let { PlaceText.lowerFold(it) }
                c.extraWords = PlaceText.tokens(c.name).filter { w -> w !in brand && w !in tokens && w !in PlaceText.GENERIC && w !in OUTLET_WORDS &&
                    !w.any { ch -> ch.isDigit() } && w.length >= 3 && !PlaceText.wordEq(own, w) && !PhPlaces.isPlace(w) && !ShareCheck.ALIASES.containsKey(w) }
            }
            for (c in others) c.chainName = chainName
            when {
                identified.size == 1 -> {
                    keep = identified
                    // Named by the request's own name, or only by its address (street / town)?
                    val bwName = branchWords(PlaceText.tokens(nameText), brand)
                    // Named by the shared street AND house number, both in the record's own street field: the branch.
                    // (A street alone does not name a branch: a long road has several.)
                    val num = PlaceText.tokens(streetText).firstOrNull { t -> t.any { it.isDigit() } }
                    val st0 = PlaceText.lowerFold(identified[0].street)
                    val viaStreet = num != null && PlaceText.wordEq(st0, num) && bw.filter { it in streetOnly }.let { sw -> sw.isNotEmpty() &&
                        sw.all { PlaceText.wordEq(st0, it) || PlaceText.joinedWordsHit(identified[0].street, it) } }
                    identified[0].branchState = if ((bwName.isNotEmpty() && bwName.all { present(identified[0], it) }) || viaStreet) BranchState.NAMED
                        else BranchState.NAMED_BY_ADDRESS
                }
                identified.size > 1 -> { keep = identified; for (c in keep) c.branchState = BranchState.UNNAMED }
                else -> { keep = others; for (c in keep) c.branchState = BranchState.UNNAMED }
            }
            if (keep.size > 1 || keep.firstOrNull()?.branchState == BranchState.UNNAMED)
                reason = Reason(ReasonCode.BRANCH_CONFLICT, if (keep.size > 1) "$chainName: ${keep.size} branches found, the request doesn't say which one"
                    else "$chainName has several branches; only this one was found")
        } else if (pairs.isNotEmpty()) {
            // Different upstreams put the same (non-chain) name far apart: a misplaced record. Show both.
            for ((a, b) in pairs) {
                a.positionConflict = true; b.positionConflict = true
                val d = Geo.distance(a.pos, b.pos)
                a.alternatives += Alternative(srcList(b), b.pos, d, "${srcList(b)} puts it ${fmtM(d)} away")
                b.alternatives += Alternative(srcList(a), a.pos, d, "${srcList(a)} puts it ${fmtM(d)} away")
            }
            keep = others
            reason = Reason(ReasonCode.POSITION_CONFLICT, "Sources disagree where \"$named\" is")
        } else if (others.size > 1) {
            // Several near-identical results close together (one place, names written differently): the best.
            keep = listOf(others.first())
        }

        val all = keep + personal
        for (c in all) assess(c)
        val ordered = order(all, near, positionFirst = reason?.code == ReasonCode.POSITION_CONFLICT)
        ordered.forEachIndexed { i, c -> c.id = "c${i + 1}" }
        if (ordered.size == 1) {
            val c = ordered[0]
            val rs = (listOfNotNull(reason) + c.reasons).distinctBy { it.code + it.text }
            return Decision(if (c.classification == Classification.VERIFIED) "confirmed" else "needs_confirmation", c.classification,
                ordered, c, rs, c.dims, null, "")
        }
        val top = ordered.first()
        val d = top.dims
        val conf = Dimensions(d.identity, ordered.mapNotNull { it.dims.branch }.minOrNull(), d.position, d.address, d.admin, d.freshness,
            d.independentSources, d.arrival)
        val rs = listOfNotNull(reason) + ordered.flatMap { it.reasons }.filter { it.code != reason?.code }.distinctBy { it.code }
        return Decision("needs_choice", Classification.NEEDS_CONFIRMATION, ordered, null, rs, conf, ErrorCode.AMBIGUOUS,
            if (reason?.code == ReasonCode.POSITION_CONFLICT) "Sources disagree: choose the right spot" else "Several found: choose one")
    }

    /** One candidate on its own (a personal place, a dropped pin, an area). */
    fun single(c: DestCandidate): Decision {
        assess(c); c.id = "c1"
        return Decision(if (c.classification == Classification.VERIFIED) "confirmed" else "needs_confirmation", c.classification,
            listOf(c), c, c.reasons.toList(), c.dims, null, "")
    }

    private fun srcList(c: DestCandidate) = c.sources.map { it.src }.distinct().joinToString("+").ifEmpty { "another source" }

    /** The chain's name as written in [name] ("Jollibee Visayas" with brand [jollibee] -> "Jollibee"). */
    private fun displayBrand(name: String, brand: List<String>): String {
        val ws = name.split(Regex("\\s+"))
        var n = 0; var k = 0
        for (w in ws) { if (k >= brand.size) break; n++; if (PlaceText.tokens(w).isNotEmpty()) k += PlaceText.tokens(w).size }
        return ws.take(maxOf(1, n)).joinToString(" ").trimEnd(',', '-', ' ').ifEmpty { name }
    }

    /**
     * Stable order: by distance when there is a fix, else by town then name; ties by position. With a position
     * conflict the better-supported record comes first. Network answer order never matters.
     */
    fun order(cands: List<DestCandidate>, near: LatLng?, positionFirst: Boolean = false): List<DestCandidate> {
        val personalFirst = compareBy<DestCandidate> { if (it.kind == PlaceKind.PERSONAL) 0 else 1 }
        val byPos = if (positionFirst) personalFirst.thenByDescending { it.dims.position ?: 0.0 }.thenByDescending { it.dims.independentSources } else personalFirst
        val c = if (near != null) byPos.thenBy { it.distanceKm ?: 0.0 } else byPos.thenBy { PlaceText.lowerFold(it.city) }.thenBy { PlaceText.lowerFold(it.name) }
        return cands.sortedWith(c.thenBy { it.name }.thenBy { it.pos.lat }.thenBy { it.pos.lon })
    }
}

// ---------------------------------------------------------------------- plug-in interfaces (see docs/CONFIDENCE.md)

/**
 * Offline position evidence (PositionCheck / Landmarks / AdminAreas plug in here). Synchronous: answers come from
 * packs already on the phone. Default: no evidence (every dimension it feeds stays null).
 */
interface EvidenceProvider {
    /**
     * Full position check of [c] (PositionCheck with the landmark pack): property, a proposed position, suspect
     * coordinates, admin contradictions. [others] = the request's other candidates, [statedTowns] = towns the
     * request names. Null = no evidence.
     */
    fun position(c: DestCandidate, others: List<DestCandidate>, statedTowns: List<String>): PositionInfo? = null
    /**
     * Landmarks (OSM outlines / points) whose name IS the request's [name] (strict SAME), near [points] (the
     * candidates found, the stated towns, the rider). Each becomes a candidate of upstream osm with its own outline.
     */
    fun landmarksNamed(name: String, points: List<LatLng>, statedTowns: List<String>): List<DestCandidate> = emptyList()

    /** The candidate against the outline of the property it names (mall, campus, hospital…), or null if unknown. */
    fun property(name: String, category: String, pos: LatLng): PropertyEvidence? = null
    /** Barangay / city / province containing [pos] (admin point-in-polygon), or null if unknown. */
    fun adminAt(pos: LatLng): AdminInfo? = null
    /** True / false when [pos] lies inside / outside the admin area named [name]; null when the area is unknown. */
    fun inAdmin(name: String, pos: LatLng): Boolean? = adminMatch(name, pos)?.let { it > 0 }
    /**
     * [pos] against the admin area(s) named [name] ([context] = other names of the request, to pick the right
     * "San Jose"): the level of the area containing it (2 province, 3 city, 4 barangay, 5 district), 0 = clearly
     * outside, null = unknown / undecidable (no such area, near a border, a boundary dispute).
     */
    fun adminMatch(name: String, pos: LatLng, context: List<String> = emptyList()): Int? = null
}

/** Admin areas of a point (from the AdminAreas plug-in). */
class AdminInfo(val barangay: String?, val city: String?, val province: String?)

/** The arrival point of a destination (the Arrival module plugs in here). */
class ArrivalPlan(
    val pos: LatLng,
    /** personal|moto_parking_entrance|parking_entrance|vehicle_entrance|driveway|roadside|manual|place */
    val type: String,
    val description: String,
    val snapM: Double?,
    val confidence: Double?,
    val entrances: List<Entrance> = emptyList(),
    /** The Arrival module's chosen candidate (Valhalla location options); null = route to [pos] plainly. */
    val candidate: app.pillion.nav.route.ArrivalCandidate? = null,
    /** Reasons from the route check (snap_far, arrival_uncertain). */
    val reasons: List<Reason> = emptyList(),
) {
    fun withCheck(snap: Double?, conf: Double?, rs: List<Reason>) = ArrivalPlan(pos, type, description, snap, conf, entrances, candidate, rs)
}

class Entrance(val id: String, val pos: LatLng, val type: String, val label: String, val access: String)

/**
 * Plans where to arrive at a candidate. Asynchronous (it may query a network service). Default
 * [PlacePointArrival]: the place's own point (or a personal place's stored arrival point).
 */
interface ArrivalPlanner {
    fun plan(c: DestCandidate, personalArrival: LatLng?, cb: (ArrivalPlan) -> Unit)
    /** The rider picked [entranceId] of [current]; null = unknown id (keep the current plan). */
    fun choose(current: ArrivalPlan, entranceId: String): ArrivalPlan? =
        current.entrances.firstOrNull { it.id == entranceId }?.let { e ->
            ArrivalPlan(e.pos, e.type, e.label.ifEmpty { "Chosen entrance" }, null, 0.9, current.entrances)
        }
}

object PlacePointArrival : ArrivalPlanner {
    override fun plan(c: DestCandidate, personalArrival: LatLng?, cb: (ArrivalPlan) -> Unit) {
        if (personalArrival != null) cb(ArrivalPlan(personalArrival, "personal", "Your saved arrival point", null, 1.0))
        else cb(ArrivalPlan(c.pos, "place", "The place itself (no entrance data)", null, null))
    }
}

object NoEvidence : EvidenceProvider

/**
 * An extra candidate source (offline nationwide index, landmark pack…). [search] must call [cb] exactly once;
 * failed = true when it could not answer (never report a failure as "nothing found").
 */
interface CandidateSource {
    val name: String
    fun search(query: String, near: LatLng?, cb: (places: List<Place>, failed: Boolean) -> Unit)
}

/** Where the coordinator plugs other agents' modules in (see docs/CONFIDENCE.md, "Wiring"). */
object DestinationPlugins {
    var evidence: EvidenceProvider = NoEvidence
    var arrival: ArrivalPlanner = PlacePointArrival
    val sources = ArrayList<CandidateSource>()
}
