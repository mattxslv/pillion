package app.pillion.nav.search

/**
 * Philippine provinces, cities and well-known towns / Metro Manila districts (folded, lowercase), so a town word
 * in a shared name ("SEC Motosupply Davao") is recognised as a PLACE even with no connection, when it can't be
 * looked up. Used only to refuse an unchecked match (see ShareResolver); positions come from the online lookup.
 */
object PhPlaces {
    private val NAMES = """
abra agusan apayao aurora basilan bataan batanes batangas benguet biliran bohol bukidnon bulacan cagayan
camarines catanduanes cavite cebu cotabato davao guimaras ifugao ilocos iloilo isabela kalinga laguna lanao
leyte maguindanao marinduque masbate mindoro misamis mountain negros palawan pampanga pangasinan quezon quirino
rizal romblon samar sarangani siquijor sorsogon sulu surigao tarlac tawi zambales zamboanga nueva ecija vizcaya
la union ilocos norte ilocos sur occidental oriental
manila caloocan makati mandaluyong marikina muntinlupa navotas paranaque pasay pasig pateros taguig valenzuela
malabon las pinas san juan quezon city
fairview novaliches commonwealth cubao diliman kamuning project ortigas bgc bonifacio alabang tondo sampaloc
binondo ermita malate quiapo paco pandacan sta mesa santa mesa tandang sora batasan payatas lagro kamias
antipolo cainta taytay angono binangonan san mateo rodriguez montalban tanay morong teresa baras pililla
bacoor imus dasmarinas general trias trece martires tagaytay silang kawit noveleta rosario tanza naic carmona
gma amadeo indang alfonso mendez maragondon ternate magallanes
calamba santa rosa binan san pedro cabuyao los banos san pablo sta cruz santa cruz pagsanjan bay
meycauayan marilao bocaue balagtas guiguinto malolos plaridel pulilan baliuag baliwag san jose del monte
sjdm norzagaray santa maria sta maria obando hagonoy calumpit
san fernando angeles mabalacat mexico guagua apalit lubao porac
tarlac city capas concepcion paniqui cabanatuan gapan palayan san jose olongapo subic iba
dagupan urdaneta alaminos lingayen san carlos bauang vigan laoag candon baguio la trinidad
lipa batangas city tanauan santo tomas sto tomas nasugbu lucena tayabas naga legazpi iriga tabaco ligao
sorsogon city masbate city puerto princesa calapan
cebu city mandaue lapu lapu talisay danao toledo iloilo city bacolod dumaguete tacloban ormoc roxas
cagayan de oro iligan butuan davao city tagum digos general santos koronadal cotabato city zamboanga city
pagadian dipolog ozamiz surigao city valencia malaybalay marawi
""".trim().split(Regex("\\s+")).toSet()

    /** Multi-word names, folded ("san pablo", "las pinas"). */
    private val PHRASES = """
nueva ecija|nueva vizcaya|la union|ilocos norte|ilocos sur|las pinas|san juan|quezon city|tandang sora|santa mesa|
sta mesa|san mateo|general trias|trece martires|santa rosa|los banos|san pablo|santa cruz|sta cruz|san jose del monte|
santa maria|sta maria|san fernando|tarlac city|san jose|san carlos|la trinidad|batangas city|santo tomas|sto tomas|
sorsogon city|masbate city|puerto princesa|cebu city|lapu lapu|iloilo city|cagayan de oro|davao city|general santos|
cotabato city|zamboanga city|surigao city|san pedro|camarines sur|camarines norte|mountain province|
""".split('|').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Words that are also everyday words; known places, but too common to refuse a match on alone. */
    private val TOO_COMMON = setOf("project", "bay", "mexico", "valencia", "concepcion", "rosario", "magallanes",
        "occidental", "oriental", "mountain", "commonwealth", "teresa", "baras", "iba", "capas", "roxas", "naga",
        "quezon", "rizal", "santa", "sta", "san", "general", "city", "union", "norte", "sur", "del", "de")

    /** [text] (folded words, "san pablo" or "davao") is a known Philippine place name. */
    fun isPlace(text: String): Boolean {
        val t = text.trim()
        if (t.contains(' ')) return t in PHRASES
        return t in NAMES && t !in TOO_COMMON
    }
}
