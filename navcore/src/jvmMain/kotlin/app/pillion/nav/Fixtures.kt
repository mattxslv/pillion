package app.pillion.nav

import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.route.Route
import app.pillion.nav.route.ValhallaFixture

/** Loads the bundled offline fixtures (Quezon City, PH) from the classpath. */
object Fixtures {
    fun text(name: String): String =
        (Fixtures::class.java.getResourceAsStream("/$name") ?: error("fixture '$name' not on classpath"))
            .use { it.readBytes().decodeToString() }

    /** Quezon Memorial Circle → SM North EDSA, 4.4 km, motorcycle costing (Valhalla, OSM data). */
    fun qcRoute(): Route = ValhallaFixture.parse(text("qc.route.txt"))

    /** Drivable OSM roads around the test route. */
    fun qcRoads(): RoadNetwork = RoadNetwork.parse(text("qc.roads.txt"))
}
