package app.pillion.navsim

import app.pillion.nav.link.LinkProfile
import app.pillion.nav.render.DashTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

private const val USAGE = """
Pillion NMAX native-navigation simulator

  run-simulator.cmd [options]           (or: gradlew :navsim:run --args="...")

Options:
  --scale N            TFT preview scale (integer, default 2)
  --theme day|night    start theme (default day)
  --size WxH           dash viewport (default 480x234 = NMAX/XMAX CCU; MT-class is 480x240)
  --link NAME          typical | congested | lossy | ideal   (estimated BT profiles)
  --fps N              phone send cap (default 15)
  --quality Q          max JPEG quality 0.1-0.9 (default 0.40)
  --speed X            simulation speed multiplier (default 1)
  --headless           no window: run --duration seconds as fast as possible, write PNGs + CSV
  --duration S         headless ride length in simulated seconds (default 120)
  --out DIR            output dir for screenshots/headless results (default navsim-out)
  --tcp-dash [PORT]    run ONLY the simulated dash as a TCP NaviLite server (default 7220) so a
                       Pillion Debug build (TCPConn fallback) can stream to it
  --help
"""

fun main(args: Array<String>) {
    val a = args.toList()
    fun opt(name: String): String? = a.indexOf(name).takeIf { it >= 0 }?.let { a.getOrNull(it + 1) }
    if ("--help" in a || "-h" in a) { println(USAGE); return }
    try {
        val (w, h) = (opt("--size") ?: "480x234").lowercase().split("x").map { it.toInt() }
        val profile = when (opt("--link") ?: "typical") {
            "typical" -> LinkProfile.BT_TYPICAL
            "congested" -> LinkProfile.BT_CONGESTED
            "lossy" -> LinkProfile.BT_LOSSY
            "ideal" -> LinkProfile.IDEAL
            else -> error("unknown --link (use typical|congested|lossy|ideal)")
        }
        val options = SimOptions(
            theme = if (opt("--theme") == "night") DashTheme.NIGHT else DashTheme.DAY,
            width = w, height = h, profile = profile,
            maxFps = opt("--fps")?.toInt() ?: 15,
            quality = opt("--quality")?.toDouble() ?: 0.40,
            simSpeed = opt("--speed")?.toDouble() ?: 1.0,
        )
        val out = File(opt("--out") ?: "navsim-out")
        when {
            "--tcp-dash" in a -> TcpDashServer(opt("--tcp-dash")?.toIntOrNull() ?: 7220, w, h, opt("--scale")?.toInt() ?: 2).run()
            "--headless" in a -> {
                val r = runHeadless(options, (opt("--duration")?.toDouble() ?: 120.0), out)
                println(r)
            }
            else -> SimWindow(SimEngine(options), opt("--scale")?.toInt() ?: 2, File(out, "screenshots")).show()
        }
    } catch (e: Exception) {
        System.err.println("navsim: ${e.message ?: e}")
        System.err.println(USAGE)
        exitProcess(2)
    }
}

data class HeadlessResult(val seconds: Double, val framesShown: Long, val avgShownFps: Double, val finalStatus: String, val outDir: File) {
    override fun toString() = "headless: %.0f s simulated, %d dash frames (%.1f fps avg), nav=%s, output %s"
        .format(seconds, framesShown, avgShownFps, finalStatus, outDir.absolutePath)
}

/** Runs the full pipeline on virtual time (no sleeping) and writes periodic screenshots + stats CSV. */
fun runHeadless(options: SimOptions, seconds: Double, out: File): HeadlessResult {
    out.mkdirs()
    val engine = SimEngine(options, log = {})
    engine.renderer.fullScreen = System.getProperty("navsim.panel") != "1"
    val csv = File(out, "stats.csv").bufferedWriter()
    csv.write("t_s,render_fps,encode_fps,sent_fps,shown_fps,encode_ms,jpeg_bytes,bandwidth_Bps,ack_ms,dropped,lost,quality,phone,dash,nav_status,dist_next_m,remaining_m\n")
    val stepMs = 16L
    var t = 0L
    var nextShot = 0L
    while (t < seconds * 1000) {
        engine.advance(stepMs); t += stepMs
        if (t % 1000 < stepMs) {
            val s = engine.stats!!; val n = engine.navState!!
            csv.write("%.1f,%.1f,%.1f,%.1f,%.1f,%.2f,%d,%.0f,%.0f,%d,%d,%.2f,%s,%s,%s,%.0f,%.0f\n".format(
                t / 1000.0, s.renderFps, s.encodeFps, s.sentFps, s.displayedFps, s.encodeMs, s.jpegBytes, s.bandwidthBps,
                s.ackLatencyMs, s.droppedFrames, s.lostFrames, s.quality, s.phoneState, s.dashState.replace(',', ';'), n.status, n.distanceToNextM, n.remainingM))
        }
        if (t >= nextShot) {
            nextShot += 15_000
            ImageIO.write(engine.phoneFrame, "png", File(out, "phone-%04ds.png".format(t / 1000)))
            engine.dashFrame?.let { ImageIO.write(it, "png", File(out, "dash-%04ds.png".format(t / 1000))) }
        }
    }
    csv.close()
    val shown = engine.pipeline.dash.framesDisplayed
    return HeadlessResult(seconds, shown, shown / seconds, engine.navState?.status?.name ?: "?", out)
}
