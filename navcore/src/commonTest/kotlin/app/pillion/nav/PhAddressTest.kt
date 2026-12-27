package app.pillion.nav

import app.pillion.nav.search.PhAddress
import app.pillion.nav.search.PhAddress.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Philippine address normalisation and parsing (strings written from general knowledge of PH address styles). */
class PhAddressTest {
    private fun fields(p: PhAddress.Parts) = mapOf("houseNo" to p.houseNo, "unit" to p.unit, "building" to p.building,
        "block" to p.block, "lot" to p.lot, "phase" to p.phase, "street" to p.street, "cross" to p.crossStreet,
        "purok" to p.purok, "sitio" to p.sitio, "subdivision" to p.subdivision, "barangay" to p.barangay,
        "district" to p.district, "city" to p.city, "province" to p.province, "region" to p.region, "zip" to p.zip)

    /** address -> expected fields (only the listed ones are checked; "" = must be empty). */
    private val CASES: List<Pair<String, Map<String, String>>> = listOf(
        "119 Visayas Ave, Project 8, Quezon City, 1116 Metro Manila" to
            mapOf("houseNo" to "119", "street" to "Visayas Ave", "district" to "Project 8", "city" to "Quezon City", "zip" to "1116", "region" to "Metro Manila"),
        "Governor's Dr, Dasmariñas, 4114 Cavite" to mapOf("street" to "Governor's Dr", "city" to "Dasmariñas", "zip" to "4114", "province" to "Cavite"),
        "Blk 5 Lot 12 Ph 2, Mabuhay Homes Subd., Brgy. Salawag, Dasmariñas, 4114 Cavite" to
            mapOf("block" to "5", "lot" to "12", "phase" to "2", "subdivision" to "Mabuhay Homes Subd", "barangay" to "Salawag", "city" to "Dasmariñas", "province" to "Cavite", "zip" to "4114"),
        "Congressional Ave cor. Visayas Ave, Quezon City" to mapOf("street" to "Congressional Ave", "cross" to "Visayas Ave", "city" to "Quezon City"),
        "Aurora Blvd corner Gilmore Ave, New Manila, Quezon City" to mapOf("street" to "Aurora Blvd", "cross" to "Gilmore Ave", "district" to "New Manila", "city" to "Quezon City"),
        "Purok 3, Brgy. Poblacion, Tagum City, Davao del Norte" to mapOf("purok" to "3", "barangay" to "Poblacion", "city" to "Tagum City", "province" to "Davao del Norte"),
        "Sitio Maligaya, Brgy. San Isidro, Rodriguez, Rizal" to mapOf("sitio" to "Maligaya", "barangay" to "San Isidro", "city" to "Rodriguez", "province" to "Rizal"),
        "Unit 1203, One Corporate Center, Julia Vargas Ave, Ortigas Center, Pasig, 1605 Metro Manila" to
            mapOf("unit" to "Unit 1203", "building" to "One Corporate Center", "street" to "Julia Vargas Ave", "district" to "Ortigas Center", "city" to "Pasig", "zip" to "1605"),
        "5th Ave cor. 26th St, Bonifacio Global City, Taguig, 1634 Metro Manila" to
            mapOf("street" to "5th Ave", "cross" to "26th St", "district" to "Bonifacio Global City", "city" to "Taguig", "zip" to "1634"),
        "2nd Floor, SM City North EDSA, North Ave, Bagong Pag-asa, Quezon City" to
            mapOf("unit" to "2nd Floor", "street" to "North Ave", "city" to "Quezon City"),
        "G/F Robinsons Place, Pedro Gil St, Ermita, Manila, 1000 Metro Manila" to mapOf("street" to "Pedro Gil St", "district" to "Ermita", "city" to "Manila", "zip" to "1000"),
        "#45 Sampaguita St, Brgy. Holy Spirit, QC" to mapOf("houseNo" to "45", "street" to "Sampaguita St", "barangay" to "Holy Spirit", "city" to "QC"),
        "12-B Kamuning Rd, Kamuning, Quezon City" to mapOf("houseNo" to "12-B", "street" to "Kamuning Rd", "district" to "Kamuning", "city" to "Quezon City"),
        "Lot 7 Blk 3, Camella Homes, Molino III, Bacoor, Cavite" to mapOf("lot" to "7", "block" to "3", "subdivision" to "Camella Homes", "city" to "Bacoor", "province" to "Cavite"),
        "B12 L4 Phase II, Greenwoods Executive Village, Pasig City" to mapOf("block" to "12", "lot" to "4", "phase" to "II", "subdivision" to "Greenwoods Executive Village", "city" to "Pasig City"),
        "1234 E. Rodriguez Sr. Ave, Brgy. Immaculate Concepcion, Cubao, Quezon City" to
            mapOf("houseNo" to "1234", "street" to "E. Rodriguez Sr. Ave", "barangay" to "Immaculate Concepcion", "district" to "Cubao", "city" to "Quezon City"),
        "Gen. Luna St, Sta. Cruz, Manila" to mapOf("street" to "Gen. Luna St", "district" to "Sta. Cruz", "city" to "Manila"),
        "MacArthur Hwy, Brgy. Abangan Norte, Marilao, Bulacan" to mapOf("street" to "MacArthur Hwy", "barangay" to "Abangan Norte", "city" to "Marilao", "province" to "Bulacan"),
        "Quirino Hwy, Novaliches, Quezon City, 1123 Metro Manila" to mapOf("street" to "Quirino Hwy", "district" to "Novaliches", "city" to "Quezon City", "zip" to "1123"),
        "Km. 30 Aguinaldo Hwy, Imus, Cavite" to mapOf("street" to "Km. 30 Aguinaldo Hwy", "city" to "Imus", "province" to "Cavite"),
        "J.P. Laurel Ave, Bajada, Davao City, 8000 Davao del Sur" to mapOf("street" to "J.P. Laurel Ave", "district" to "Bajada", "city" to "Davao City", "zip" to "8000", "province" to "Davao del Sur"),
        "Gorordo Ave, Lahug, Cebu City, 6000 Cebu" to mapOf("street" to "Gorordo Ave", "district" to "Lahug", "city" to "Cebu City", "zip" to "6000", "province" to "Cebu"),
        "Osmeña Blvd, Cebu City, Cebu" to mapOf("street" to "Osmeña Blvd", "city" to "Cebu City", "province" to "Cebu"),
        "Brgy. 176, Bagong Silang, Caloocan" to mapOf("barangay" to "176", "city" to "Caloocan"),
        "Sto. Niño St, Brgy. Sto. Niño, Marikina" to mapOf("street" to "Sto. Niño St", "barangay" to "Sto. Niño", "city" to "Marikina"),
        "Daang Hari Rd, Molino IV, Bacoor, 4102 Cavite" to mapOf("street" to "Daang Hari Rd", "city" to "Bacoor", "zip" to "4102", "province" to "Cavite"),
        "Real St, Brgy. Pulo, Cabuyao, Laguna" to mapOf("street" to "Real St", "barangay" to "Pulo", "city" to "Cabuyao", "province" to "Laguna"),
        "National Hwy, Brgy. Parian, Calamba, 4027 Laguna" to mapOf("street" to "National Hwy", "barangay" to "Parian", "city" to "Calamba", "zip" to "4027", "province" to "Laguna"),
        "Tandang Sora Ave, Tandang Sora, Quezon City" to mapOf("street" to "Tandang Sora Ave", "district" to "Tandang Sora", "city" to "Quezon City"),
        "88 Kalayaan Ave, Diliman, Quezon City, 1101 Metro Manila, Philippines" to mapOf("houseNo" to "88", "street" to "Kalayaan Ave", "district" to "Diliman", "city" to "Quezon City", "zip" to "1101"),
        "Ayala Ave, Makati, Metro Manila" to mapOf("street" to "Ayala Ave", "city" to "Makati", "region" to "Metro Manila"),
        "Commonwealth Ave, Fairview, Quezon City" to mapOf("street" to "Commonwealth Ave", "district" to "Fairview", "city" to "Quezon City"),
        "Tutuban Center, C.M. Recto Ave, Divisoria, Manila" to mapOf("building" to "Tutuban Center", "street" to "C.M. Recto Ave", "district" to "Divisoria", "city" to "Manila"),
        "Marcos Hwy, Brgy. Mayamot, Antipolo, Rizal" to mapOf("street" to "Marcos Hwy", "barangay" to "Mayamot", "city" to "Antipolo", "province" to "Rizal"),
        "Ortigas Ave Ext, Cainta, 1900 Rizal" to mapOf("street" to "Ortigas Ave Ext", "city" to "Cainta", "zip" to "1900", "province" to "Rizal"),
        "Tagaytay-Nasugbu Hwy, Tagaytay, Cavite" to mapOf("street" to "Tagaytay-Nasugbu Hwy", "city" to "Tagaytay", "province" to "Cavite"),
        "San Jose del Monte, Bulacan" to mapOf("city" to "San Jose del Monte", "province" to "Bulacan"),
        "Muzon, SJDM, Bulacan" to mapOf("city" to "SJDM", "province" to "Bulacan"),
        "Governor's Drive, Brgy. Pasong Kawayan II, GenTri, Cavite" to mapOf("street" to "Governor's Drive", "barangay" to "Pasong Kawayan II", "city" to "GenTri", "province" to "Cavite"),
        "Corrales Ave, CDO, Misamis Oriental" to mapOf("street" to "Corrales Ave", "city" to "CDO", "province" to "Misamis Oriental"),
        "Pioneer Ave, GenSan, South Cotabato" to mapOf("street" to "Pioneer Ave", "city" to "GenSan", "province" to "South Cotabato"),
        "Brgy. Bagbag, Nova, QC" to mapOf("barangay" to "Bagbag", "district" to "Nova", "city" to "QC"),
        "Emilio Aguinaldo Hwy, Dasma, Cavite" to mapOf("street" to "Emilio Aguinaldo Hwy", "city" to "Dasma", "province" to "Cavite"),
        "Lot 13, Grind. Coffee, Block 4, E G Manalo St, Marikina, 1800 Metro Manila" to mapOf("lot" to "13", "block" to "4", "street" to "E G Manalo St", "city" to "Marikina", "zip" to "1800"),
        "Mindanao Ave near SM City Novaliches, Quezon City" to mapOf("street" to "Mindanao Ave", "city" to "Quezon City"),
        "Rizal St, Poblacion, Santa Maria, Bulacan" to mapOf("street" to "Rizal St", "city" to "Santa Maria", "province" to "Bulacan"),
        "Zone 5, Brgy. Bulua, Cagayan de Oro City" to mapOf("barangay" to "Bulua", "city" to "Cagayan de Oro City"),
        "Sumulong Hwy, Antipolo City 1870" to mapOf("street" to "Sumulong Hwy", "city" to "Antipolo City", "zip" to "1870"),
        "Brgy. San Antonio, Biñan, Laguna" to mapOf("barangay" to "San Antonio", "city" to "Biñan", "province" to "Laguna"),
        "Marikina-Infanta Hwy, Brgy. San Roque, Antipolo, Rizal" to mapOf("street" to "Marikina-Infanta Hwy", "barangay" to "San Roque", "city" to "Antipolo"),
        "C5 Road, Ugong, Pasig, Metro Manila" to mapOf("street" to "C5 Road", "district" to "Ugong", "city" to "Pasig"),
        "Ninoy Aquino Ave, Parañaque, 1700 Metro Manila" to mapOf("street" to "Ninoy Aquino Ave", "city" to "Parañaque", "zip" to "1700"),
        "Alabang-Zapote Rd, Las Piñas, Metro Manila" to mapOf("street" to "Alabang-Zapote Rd", "city" to "Las Piñas"),
    )

    @Test fun parsesRealWorldStyleAddresses() {
        assertTrue(CASES.size >= 40)
        val failures = ArrayList<String>()
        for ((addr, want) in CASES) {
            val got = fields(PhAddress.parse(addr))
            for ((k, v) in want) if (got[k] != v) failures += "$addr\n   $k: want '$v' got '${got[k]}'   [${PhAddress.parse(addr)}]"
        }
        assertTrue(failures.isEmpty(), "${failures.size} field(s) wrong:\n" + failures.joinToString("\n"))
    }

    @Test fun normalizesAbbreviations() {
        assertEquals("barangay san antonio", PhAddress.normalize("Brgy. San Antonio"))
        assertEquals("barangay san antonio", PhAddress.normalize("Bgy San Antonio"))
        assertEquals("block 5 lot 12 phase 2", PhAddress.normalize("Blk. 5 Lt. 12 Ph. 2"))
        assertEquals("santa rosa", PhAddress.normalize("Sta. Rosa"))
        assertEquals("santo nino", PhAddress.normalize("Sto. Niño"))
        assertEquals("visayas avenue", PhAddress.normalize("Visayas Ave."))
        assertEquals("macarthur highway", PhAddress.normalize("MacArthur Hwy"))
        assertEquals("ortigas avenue extension", PhAddress.normalize("Ortigas Ave. Ext."))
        assertEquals("mabuhay homes subdivision", PhAddress.normalize("Mabuhay Homes Subd."))
        assertEquals("pedro gil street", PhAddress.normalize("Pedro Gil St."))
        assertEquals("saint lukes medical center", PhAddress.normalize("St. Luke's Medical Center"))
        assertEquals("governor drive", PhAddress.normalize("Gov. Dr."))
        assertEquals("doctor a santos avenue", PhAddress.normalize("Dr. A. Santos Ave"))
        assertEquals("governor drive", PhAddress.normalize("Governor's Drive"))
        assertEquals("dasmarinas", PhAddress.normalize("DASMARIÑAS"))
    }

    @Test fun adminKeysAndAliases() {
        assertEquals("quezon city", PhAddress.adminKey("QC"))
        assertEquals("quezon city", PhAddress.adminKey("Quezon City"))
        assertEquals("quezon", PhAddress.adminKey("Quezon Province"))
        assertEquals("bonifacio global city", PhAddress.adminKey("BGC"))
        assertEquals("san jose del monte", PhAddress.adminKey("SJDM"))
        assertEquals("san jose del monte", PhAddress.adminKey("City of San Jose del Monte"))
        assertEquals("dasmarinas", PhAddress.adminKey("Dasma"))
        assertEquals("dasmarinas", PhAddress.adminKey("City of Dasmariñas"))
        assertEquals("dasmarinas", PhAddress.adminKey("Dasmariñas City"))
        assertEquals("general trias", PhAddress.adminKey("GenTri"))
        assertEquals("general trias", PhAddress.adminKey("Gen. Trias"))
        assertEquals("cagayan de oro", PhAddress.adminKey("CDO"))
        assertEquals("general santos", PhAddress.adminKey("GenSan"))
        assertEquals("novaliches", PhAddress.adminKey("Nova"))
        assertEquals("metro manila", PhAddress.adminKey("NCR"))
        assertEquals("san antonio", PhAddress.adminKey("Brgy. San Antonio"))
        assertEquals("barangay 176", PhAddress.adminKey("Brgy. 176"))
        assertEquals("taytay", PhAddress.adminKey("Municipality of Taytay"))
        assertEquals("malolos", PhAddress.adminKey("City of Malolos (Capital)"))
        assertEquals("paranaque", PhAddress.adminKey("Parañaque"))
        assertEquals("santa rosa", PhAddress.adminKey("Sta. Rosa"))
    }

    @Test fun tellsAdminFromDistrictsAndBusinesses() {
        for (d in listOf("Cubao", "Ortigas", "BGC", "Divisoria", "Project 8", "Diliman", "Eastwood", "Alabang"))
            assertEquals(Kind.DISTRICT, PhAddress.classify(d), d)
        assertEquals(Kind.CITY, PhAddress.classify("Quezon City"))
        assertEquals(Kind.CITY, PhAddress.classify("QC"))
        assertEquals(Kind.CITY, PhAddress.classify("City of Dasmariñas"))
        assertEquals(Kind.CITY, PhAddress.classify("Marikina"))
        assertEquals(Kind.PROVINCE, PhAddress.classify("Cavite"))
        assertEquals(Kind.PROVINCE, PhAddress.classify("Davao del Sur"))
        assertEquals(Kind.REGION, PhAddress.classify("Metro Manila"))
        assertEquals(Kind.REGION, PhAddress.classify("Calabarzon"))
        assertEquals(Kind.BARANGAY, PhAddress.classify("Brgy. Holy Spirit"))
        assertEquals(Kind.STREET, PhAddress.classify("Visayas Ave"))
        assertEquals(Kind.BUSINESS, PhAddress.classify("Jollibee"))
        assertEquals(Kind.BUSINESS, PhAddress.classify("SEC Motosupply"))
        // With a lookup (e.g. the offline admin pack), every barangay is known.
        val lookup = PhAddress.AdminLookup { n, _ -> if (PhAddress.adminKey(n) == "pasong tamo") 4 else null }
        assertEquals(Kind.BARANGAY, PhAddress.classify("Pasong Tamo", lookup))
        val p = PhAddress.parse("Tandang Sora Ave, Pasong Tamo, Quezon City", lookup)
        assertEquals("Pasong Tamo", p.barangay)
    }
}
