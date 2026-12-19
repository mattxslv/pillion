package app.pillion.navsim

import app.pillion.nav.Fixtures
import app.pillion.nav.guidance.NavState
import app.pillion.nav.guidance.NavigationSession
import app.pillion.nav.link.EncodedFrame
import app.pillion.nav.link.LinkProfile
import app.pillion.nav.link.NavInfoPayloads
import app.pillion.nav.link.PipelineStats
import app.pillion.nav.link.SenderConfig
import app.pillion.nav.link.SimPipeline
import app.pillion.nav.render.DashRenderer
import app.pillion.nav.render.DashTheme
import app.pillion.nav.render.RenderClock
import app.pillion.nav.route.GraphRouter
import app.pillion.nav.route.Route
import app.pillion.nav.sim.GpsSimConfig
import app.pillion.nav.sim.GpsSimulator
import java.awt.image.BufferedImage
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class SimOptions(
    val theme: DashTheme = DashTheme.DAY,
    val width: Int = 480,
    val height: Int = 234,
    val profile: LinkProfile = LinkProfile.BT_TYPICAL,
    val maxFps: Int = 15,
    val quality: Double = 0.40,
    val simSpeed: Double = 1.0,
    val startClock: LocalTime = LocalTime.of(14, 0),
    val cruiseKmh: Double = 40.0,
)

/**
 * Wires the whole native-nav pipeline for the desktop: GPS simulator -> NavigationSession →
 * DashRenderer (Java2D) -> JPEG -> PhoneSender -> simulated Bluetooth -> SimDash -> decoded TFT image.
 *
 * Two clocks: navigation time runs at [simSpeed]× (fast-forward a ride); the transport runs in real
 * time so FPS/latency diagnostics stay meaningful. Single-threaded: call [advance] from one thread.
 */
class SimEngine(var options: SimOptions = SimOptions(), private val log: (String) -> Unit = ::println) {
    val roads = Fixtures.qcRoads()
    private val router = GraphRouter(roads)
    val baseRoute: Route = Fixtures.qcRoute()
    private val renderer = DashRenderer(roads)
    private val codec = JpegCodec()
    private val fmt = DateTimeFormatter.ofPattern("HH:mm")

    lateinit var gps: GpsSimulator; private set
    lateinit var nav: NavigationSession; private set
    private var followedRoute: Route? = null

    var theme = options.theme
    var simSpeed = options.simSpeed

    /** Latest phone-side render (exact dash resolution). Replaced, never mutated after publish. */
    @Volatile var phoneFrame: BufferedImage = BufferedImage(options.width, options.height, BufferedImage.TYPE_INT_RGB); private set
    /** Latest image the simulated dash decoded and "displayed". */
    @Volatile var dashFrame: BufferedImage? = null; private set
    @Volatile var navState: NavState? = null; private set
    @Volatile var stats: PipelineStats? = null; private set
    val events = ArrayDeque<String>()

    private var back = BufferedImage(options.width, options.height, BufferedImage.TYPE_INT_RGB)
    private var backCanvas = Java2DCanvas(back)
    private var front = BufferedImage(options.width, options.height, BufferedImage.TYPE_INT_RGB)

    val pipeline = SimPipeline(
        options.profile,
        SenderConfig(maxFps = options.maxFps, maxQuality = options.quality),
        encode = { q, detail, w, h -> encodeCurrent(q, detail, w, h) },
        log = ::event,
    )

    var realMs = 0L; private set

    init {
        pipeline.onDashImage { jpeg, _, _ -> codec.decode(jpeg)?.let { dashFrame = it } }
        restart()
    }

    fun restart() {
        gps = GpsSimulator(baseRoute.polyline, roads, GpsSimConfig(cruiseKmh = options.cruiseKmh))
        nav = NavigationSession(router, log = ::event).also { it.start(baseRoute) }
        followedRoute = baseRoute
    }

    fun event(s: String) {
        val line = "[%7.1fs] %s".format(realMs / 1000.0, s)
        log(line)
        synchronized(events) { events.addLast(line); while (events.size > 12) events.removeFirst() }
    }

    private fun encodeCurrent(q: Double, detail: Double, w: Int, h: Int): EncodedFrame? {
        val img = front
        if (img.width != w || img.height != h) {
            event("dash wants ${w}x$h but renderer is ${img.width}x${img.height} — check --size")
        }
        val t0 = System.nanoTime()
        val jpeg = codec.encode(img, q, detail)
        return EncodedFrame(jpeg, (System.nanoTime() - t0) / 1e6)
    }

    /** Advance by [realDtMs] of wall time: GPS + guidance (scaled), render one frame, run transport. */
    fun advance(realDtMs: Long) {
        realMs += realDtMs
        val simDt = (realDtMs * simSpeed).toLong()
        for (fix in gps.step(simDt)) nav.onFix(fix)
        nav.tick(gps.timeMs)
        // Rider obeys reroutes (like a real rider following the new directions).
        val r = nav.route
        if (r != null && r !== followedRoute) { followedRoute = r; gps.follow(r.polyline) }
        val s = nav.state(gps.timeMs)
        navState = s

        // Render into the back buffer, then publish by swapping.
        val clockNow = options.startClock.plusNanos(gps.timeMs * 1_000_000)
        val eta = clockNow.plusSeconds(s.remainingS.toLong())
        renderer.render(backCanvas, s, theme, RenderClock(clockNow.format(fmt), eta.format(fmt)))
        val published = back
        back = front; front = published
        backCanvas = Java2DCanvas(back)
        phoneFrame = published
        pipeline.renderMeter.mark(realMs)
        pipeline.phone.markFrameDirty()
        pipeline.phone.setNavInfo(NavInfoPayloads.framesFor(s, eta.hour * 60 + eta.minute))

        pipeline.step(realMs)
        stats = pipeline.stats(realMs)
    }

    // ---- controls -------------------------------------------------------------------------

    fun togglePause() { gps.togglePause(); event(if (gps.paused) "GPS sim paused" else "GPS sim resumed") }

    fun toggleGpsLoss() {
        if (gps.signalLost) { gps.restoreSignal(); event("GPS signal restored") } else { gps.loseSignal(); event("GPS signal lost (simulated)") }
    }

    fun deviate() { event(if (gps.deviate()) "rider takes a wrong turn" else "no side road ahead to deviate onto") }

    fun toggleLink() {
        val l = pipeline.link
        if (l.connected) { l.disconnect(); event("Bluetooth link cut (simulated)") } else { l.reconnect(); event("Bluetooth link restored") }
    }

    fun cycleProfile() {
        val p = LinkProfile.PRESETS
        val next = p[(p.indexOf(pipeline.link.profile) + 1) % p.size]
        pipeline.link.profile = next; event("link profile -> ${next.name}")
    }

    fun cycleFps() {
        val steps = listOf(10, 15, 20, 30, 60)
        val cur = pipeline.phone.config.maxFps
        val next = steps[(steps.indexOf(cur).coerceAtLeast(0) + 1) % steps.size]
        pipeline.phone.config = pipeline.phone.config.copy(maxFps = next); event("fps cap -> $next")
    }

    fun adjustQuality(delta: Double) {
        val c = pipeline.phone.config
        val q = (c.maxQuality + delta).coerceIn(0.10, 0.90)
        pipeline.phone.config = c.copy(maxQuality = q); event("max JPEG quality -> %.2f".format(q))
    }

    fun toggleImages() {
        val c = pipeline.phone.config
        pipeline.phone.config = c.copy(sendImages = !c.sendImages)
        event(if (c.sendImages) "images OFF — native guidance frames only" else "images ON")
    }

    fun toggleTheme() { theme = if (theme === DashTheme.DAY) DashTheme.NIGHT else DashTheme.DAY; event("theme -> ${theme.name}") }

    fun changeSpeed(f: Double) { simSpeed = (simSpeed * f).coerceIn(0.25, 16.0); event("sim speed -> ${simSpeed}x") }
}
