package app.pillion.nav

import app.pillion.nav.search.AdminAreas
import app.pillion.nav.search.PhAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Point-in-polygon and name lookup over a small synthetic admin pack (the build_admin.py text format). */
class AdminAreasTest {
    /** Square ring "lat,lon" E5 absolute then deltas, counter-clockwise from (lat0, lon0) with side [d] degrees. */
    private fun square(lat0: Double, lon0: Double, d: Double): String {
        val a = (lat0 * 1e5).toLong(); val o = (lon0 * 1e5).toLong(); val s = (d * 1e5).toLong()
        return "$a,$o 0,$s $s,0 0,${-s}"
    }
    private fun bbox(lat0: Double, lon0: Double, d: Double) =
        listOf(lat0, lon0, lat0 + d, lon0 + d).joinToString(",") { (it * 1e5).toLong().toString() }

    // Region 0 > province 1 (Cavite) > cities 2 (San Jose, square 14.0-14.1 / 121.0-121.1, with a hole) and
    // 3 (Rosario, 14.0-14.1 / 121.1-121.2); province 4 (Batangas) > city 5 (San Jose, 13.0-13.1 / 121.0-121.1).
    private val blocks = mapOf(
        0 to listOf("#admin\t1",
            "1\t04\t-1\tRegion IV-A\tCalabarzon\t${bbox(13.0, 121.0, 1.2)}\t3",
            "2\t0421\t0\tCavite\t\t${bbox(14.0, 121.0, 0.2)}\t4",
            "3\t042101\t1\tSan Jose\t\t${bbox(14.0, 121.0, 0.1)}\t5",
            "3\t042102\t1\tCity of Rosario\tRosario\t${bbox(14.0, 121.1, 0.1)}\t6",
            "2\t0410\t0\tBatangas\t\t${bbox(13.0, 121.0, 0.1)}\t7",
            "3\t041001\t4\tSan Jose\t\t${bbox(13.0, 121.0, 0.1)}\t8").joinToString("\n") + "\n",
        // Barangay names (grouped by city in block order): city 2 has two, city 3 one, city 5 one.
        1 to listOf("2\t0\tPoblacion\t", "2\t1\tSan Antonio\t", "3\t0\tBarangay 176\t", "5\t0\tSan Antonio\t").joinToString("\n") + "\n",
        2 to listOf("suburb\tCubao\t\t1405000\t12115000\t3", "quarter\tSmall Place\t\t1302000\t12102000\t5").joinToString("\n") + "\n",
        3 to square(13.0, 121.0, 1.2) + "\n",
        4 to square(14.0, 121.0, 0.2) + "\n",
        // San Jose (Cavite): outer square with a hole 14.04-14.06 / 121.04-121.06; barangays: west half, east half.
        5 to listOf(square(14.0, 121.0, 0.1) + ";" + square(14.04, 121.04, 0.02),
            "04210101\t1400000,12100000,1410000,12105000\t1400000,12100000 0,5000 10000,0 0,-5000",
            "04210102\t1400000,12105000,1410000,12110000\t1400000,12105000 0,5000 10000,0 0,-5000").joinToString("\n") + "\n",
        6 to listOf(square(14.0, 121.1, 0.1), "04210201\t${bbox(14.0, 121.1, 0.1)}\t${square(14.0, 121.1, 0.1)}").joinToString("\n") + "\n",
        7 to square(13.0, 121.0, 0.1) + "\n",
        8 to listOf(square(13.0, 121.0, 0.1), "04100101\t${bbox(13.0, 121.0, 0.1)}\t${square(13.0, 121.0, 0.1)}").joinToString("\n") + "\n",
    )
    private val admin = AdminAreas { blocks[it] }

    @Test fun locatesPointsInPolygons() {
        val l = admin.locate(14.02, 121.02)
        assertEquals("San Jose", l.city?.name); assertEquals("Cavite", l.province?.name); assertEquals("Region IV-A", l.region?.name)
        assertEquals("Poblacion", l.barangay?.name); assertEquals("04210101", l.barangay?.psgc); assertTrue(l.exact)
        assertEquals("San Antonio", admin.locate(14.02, 121.08).barangay?.name)
        val r = admin.locate(14.05, 121.15)
        assertEquals("City of Rosario", r.city?.name); assertEquals("Barangay 176", r.barangay?.name)
        assertEquals("Cubao", r.districts.firstOrNull()?.name)      // 0.5 km away
        assertEquals("Batangas", admin.locate(13.05, 121.05).province?.name)
    }

    @Test fun holesAndSnapping() {
        // Inside the hole of San Jose (Cavite): not San Jose; no other city holds it, nearest border is 1-1.5 km off.
        val h = admin.locate(14.05, 121.05)
        assertNull(h.city)
        // Just outside the province (100 m east of Rosario's east edge): snapped to Rosario, not exact.
        val s = admin.locate(14.05, 121.2009)
        assertEquals("City of Rosario", s.city?.name); assertFalse(s.exact)
        // Far away: nothing.
        assertNull(admin.locate(10.0, 125.0).city)
    }

    @Test fun findsByNameWithContext() {
        val all = admin.find("San Jose")
        assertEquals(2, all.size); assertTrue(all.all { it.level == AdminAreas.CITY })
        assertEquals("Batangas", admin.chain(admin.find("San Jose", listOf("Batangas")).single())[1].name)
        assertEquals("Cavite", admin.chain(admin.find("San Jose", listOf("Cavite", "Region IV-A")).single())[1].name)
        // Unknown context: no filtering.
        assertEquals(2, admin.find("San Jose", listOf("Nowhere")).size)
        assertEquals("City of Rosario", admin.find("Rosario City").single().name)
        assertEquals("City of Rosario", admin.find("rosario").single().name)
        // Barangays: duplicate names resolved by the city / province.
        assertEquals(2, admin.find("Brgy. San Antonio").size)
        val sa = admin.find("Brgy. San Antonio", listOf("Batangas")).single()
        assertEquals(AdminAreas.BARANGAY, sa.level); assertEquals("04100101", sa.psgc)
        assertEquals("Barangay 176", admin.find("Bgy. 176").single().name)
        // Districts are found but marked as districts (not admin units).
        val c = admin.find("Cubao").single()
        assertTrue(c.isDistrict); assertEquals("suburb", c.kind)
        assertTrue(admin.find("Cubao", levels = setOf(AdminAreas.CITY)).isEmpty())
        assertEquals("Region IV-A", admin.find("Calabarzon").single().name)
    }

    @Test fun containmentAndDistance() {
        val sj = admin.find("San Jose", listOf("Cavite")).single()
        assertTrue(admin.contains(sj, 14.01, 121.01))
        assertFalse(admin.contains(sj, 14.05, 121.05))                 // in the hole
        assertFalse(admin.contains(sj, 14.05, 121.1015))               // ~160 m into Rosario
        assertTrue(admin.contains(sj, 14.05, 121.1015, padM = 300.0))  // with 300 m of slack
        val d = admin.distanceM(sj, 14.05, 121.11)
        assertTrue(d in 1000.0..1200.0, "$d")
        assertEquals(0.0, admin.distanceM(sj, 14.02, 121.02))
        val cubao = admin.find("Cubao").single()
        assertTrue(admin.contains(cubao, 14.05, 121.155))              // within the district radius
        assertEquals(4, admin.polygon(sj)[0].size)
        assertEquals(2, admin.polygon(sj).size)                         // outer ring + hole
    }

    @Test fun actsAsAddressLookup() {
        assertEquals(AdminAreas.CITY, admin.level("San Jose", emptyList()))
        assertEquals(AdminAreas.BARANGAY, admin.level("Poblacion", emptyList()))
        assertNull(admin.level("Cubao", emptyList()))
        val p = PhAddress.parse("12 Rizal St, Poblacion, San Jose, Batangas", admin)
        assertEquals("Poblacion", p.barangay); assertEquals("San Jose", p.city); assertEquals("Batangas", p.province)
        assertNotNull(admin.area(sjId()))
    }

    private fun sjId() = admin.find("San Jose", listOf("Cavite")).single().id
}
