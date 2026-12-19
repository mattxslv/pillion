package app.pillion.nav

import app.pillion.nav.guidance.NavigationSession
import app.pillion.nav.render.DashCanvas
import app.pillion.nav.render.DashRenderer
import app.pillion.nav.render.DashTheme
import app.pillion.nav.render.RenderClock
import app.pillion.nav.render.TextAlign
import app.pillion.nav.route.GraphRouter
import app.pillion.nav.sim.GpsSimConfig
import app.pillion.nav.sim.GpsSimulator
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Offline tile-request counter (docs/google-maps-cost-estimate.md). Rides the real 4.4 km Quezon City route with the
 * real renderer and camera at the dash frame rate and counts which raster tiles the renderer asks for.
 * No network: tile URLs are only recorded. The host cache is modelled like ScriptEngine.swift
 * (200 decoded tiles, oldest evicted first, one request per tile while it loads).
 */
class TileUsageSimTest {
    private class CountingCanvas : DashCanvas {
        override val width = 480
        override val height = 234
        val frameUrls = LinkedHashSet<String>()
        override fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int) {}
        override fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) {}
        override fun polyline(xs: FloatArray, ys: FloatArray, n: Int, width: Float, color: Int) {}
        override fun fillPolygon(xs: FloatArray, ys: FloatArray, n: Int, color: Int) {}
        override fun fillCircle(cx: Float, cy: Float, r: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, r: Float, width: Float, color: Int) {}
        override fun text(s: String, x: Float, y: Float, sizePx: Float, color: Int, bold: Boolean, align: TextAlign) {}
        override fun textWidth(s: String, sizePx: Float, bold: Boolean) = s.length * sizePx * 0.55f
        override fun clip(x: Float, y: Float, w: Float, h: Float) {}
        override fun resetClip() {}
        override fun tile(url: String, u0: Float, v0: Float, u1: Float, v1: Float, u2: Float, v2: Float,
                          a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, quad: Boolean) { frameUrls += url }
    }

    private data class Result(val label: String, val km: Double, val minutes: Double, val frames: Int,
                              val unique: Int, val fifo200: Int, val perFrameMax: Int, val zooms: String)

    private fun ride(label: String, kmh: Double, tilt: Boolean, fps: Int = 12): Result {
        val route = Fixtures.qcRoute(); val roads = Fixtures.qcRoads()
        val sim = GpsSimulator(route.polyline, roads, GpsSimConfig(cruiseKmh = kmh))
        val nav = NavigationSession(GraphRouter(roads)).also { it.start(route) }
        // Tile layer drawn every frame (stands in for a Google 2D roadmap layer).
        val r = DashRenderer(roads).also { it.satellite = true; it.tilt = tilt; it.tileUrl = "t/{z}/{x}/{y}" }
        val c = CountingCanvas()
        val unique = HashSet<String>()
        val cache = LinkedHashSet<String>()      // FIFO of 200, like ScriptEngine.tileOrder
        var fifoRequests = 0; var frames = 0; var perFrameMax = 0
        val zoomCount = HashMap<Int, Int>()
        val dt = 1000L / fps
        while (sim.timeMs < 40 * 60_000L) {
            sim.step(dt).forEach { nav.onFix(it) }
            nav.tick(sim.timeMs)
            val s = nav.state(sim.timeMs)
            c.frameUrls.clear()
            r.render(c, s, DashTheme.DAY, RenderClock("12:00", "12:30"))
            frames++
            perFrameMax = maxOf(perFrameMax, c.frameUrls.size)
            for (u in c.frameUrls) {
                if (unique.add(u)) zoomCount.merge(u.split('/')[1].toInt(), 1, Int::plus)
                if (u !in cache) {
                    fifoRequests++; cache += u
                    if (cache.size > 200) cache.remove(cache.first())
                }
            }
            if (s.status.name == "ARRIVED") break
        }
        val km = route.length / 1000
        return Result(label, km, sim.timeMs / 60000.0, frames, unique.size, fifoRequests, perFrameMax,
            zoomCount.toSortedMap().entries.joinToString(" ") { "z${it.key}:${it.value}" })
    }

    @Test fun count_tile_requests_along_a_real_route() {
        val results = listOf(
            ride("2D, 25 km/h city", 25.0, false),
            ride("2D, 40 km/h", 40.0, false),
            ride("2D, 60 km/h", 60.0, false),
            ride("3D tilt, 40 km/h", 40.0, true),
            ride("2D, 40 km/h, 15 fps", 40.0, false, fps = 15),
        )
        val out = StringBuilder("label | km | min | frames | unique tiles | requests (200-tile FIFO cache) | per km | max tiles/frame | zooms\n")
        for (x in results) out.append("${x.label} | ${"%.2f".format(x.km)} | ${"%.1f".format(x.minutes)} | ${x.frames} | ${x.unique} | ${x.fifo200} | " +
            "${"%.0f".format(x.fifo200 / x.km)} | ${x.perFrameMax} | ${x.zooms}\n")
        println(out)
        File("build/tile-usage-sim.txt").writeText(out.toString())
        assertTrue(results.all { it.unique > 0 })
    }
}
