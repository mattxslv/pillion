package app.pillion.navsim

import app.pillion.nav.geo.LatLng
import app.pillion.nav.guidance.GpsFix
import app.pillion.nav.guidance.NavigationSession
import app.pillion.nav.map.MapArea
import app.pillion.nav.map.RoadNetwork
import app.pillion.nav.render.DashRenderer
import app.pillion.nav.render.DashTheme
import app.pillion.nav.render.RenderClock
import app.pillion.nav.route.RouteProvider
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Renders one map-only frame from a local OSM extract (N/W fixture lines + "A kind lat,lon;…" areas) to a PNG.
 * Skipped unless -Dmaplook.in=<fixture> is given (dev tool for checking the map style).
 */
class MapLookTest {
    @Test fun render_map_look() {
        val input = System.getProperty("maplook.in")?.takeIf { it.isNotBlank() } ?: return
        val lines = File(input).readLines()
        val base = RoadNetwork.parse(lines.filter { it.startsWith("N") || it.startsWith("W") }.joinToString("\n"))
        val areas = lines.filter { it.startsWith("A ") }.map { l ->
            val (_, k, pts) = l.split(' ', limit = 3)
            val ps = pts.split(';').map { it.split(',') }
            MapArea(k.toInt(), DoubleArray(ps.size) { ps[it][0].toDouble() }, DoubleArray(ps.size) { ps[it][1].toDouble() })
        }
        val net = RoadNetwork(base.nodes, base.ways, areas)
        val (lat, lon) = (System.getProperty("maplook.at") ?: "14.6740,121.0795").split(',').map { it.toDouble() }
        val heading = (System.getProperty("maplook.heading") ?: "0").toDouble()
        val nav = NavigationSession(RouteProvider { _, _, _ -> null })
        // -Dmaplook.route=<route fixture>: navigate it (the rider is snapped to it, the next turn's arrow drawn).
        val route = System.getProperty("maplook.route")?.takeIf { it.isNotBlank() }?.let { app.pillion.nav.route.ValhallaFixture.parse(File(it).readText()) }
        var t0 = 0L
        if (route != null) {
            // Ride the route from its start up to the given point first (1 Hz fixes), so the session is locked on.
            nav.start(route)
            val at = route.polyline.project(LatLng(lat, lon)).along
            var a = 0.0
            while (a < at) { nav.onFix(GpsFix(t0, route.polyline.pointAt(a), 8.0, route.polyline.bearingAt(a), 5.0)); nav.tick(t0); t0 += 1000; a += 20.0 }
        }
        nav.onFix(GpsFix(t0, LatLng(lat, lon), 8.0, heading, 5.0))
        val r = DashRenderer(net).also { it.fullScreen = true; it.tilt = System.getProperty("maplook.tilt") == "1" }
        val img = BufferedImage(480, 234, BufferedImage.TYPE_INT_RGB)
        val c = Java2DCanvas(img)
        for (t in t0..t0 + 3000L step 100L) r.render(c, nav.state(t), if (System.getProperty("maplook.theme") == "night") DashTheme.NIGHT else DashTheme.DAY, RenderClock("12:00", "12:30"))
        val out = File(System.getProperty("maplook.out") ?: "build/maplook.png")
        ImageIO.write(img, "png", out)
        println("wrote ${out.absolutePath}: ${net.ways.size} roads, ${areas.size} areas")
    }
}
