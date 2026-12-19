package app.pillion.navsim

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.locks.LockSupport
import javax.imageio.ImageIO
import javax.swing.JButton
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.WindowConstants

/**
 * Desktop window: simulated TFT (post-Bluetooth, decoded on the "dash") at integer pixel scale,
 * the phone-side render, live diagnostics, and controls. The engine runs on its own thread at
 * ~60 Hz; UI actions are queued onto that thread so the engine stays single-threaded.
 */
class SimWindow(private val engine: SimEngine, private val scale: Int, private val shotDir: File) {
    private val actions = ConcurrentLinkedQueue<() -> Unit>()
    @Volatile private var running = true
    private val frame = JFrame("Pillion NMAX native-nav simulator")
    private val w = engine.options.width
    private val h = engine.options.height

    private val tft = object : JPanel() {
        init { preferredSize = Dimension(w * scale + 24, h * scale + 40); background = Color(0x111111) }
        override fun paintComponent(g0: Graphics) {
            super.paintComponent(g0)
            val g = g0 as Graphics2D
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
            g.color = Color(0xAAAAAA); g.font = Font(Font.SANS_SERIF, Font.BOLD, 12)
            g.drawString("Simulated Yamaha TFT ${w}x$h  ×$scale  (what the dash decoded after Bluetooth)", 12, 16)
            g.color = Color(0x000000); g.fillRoundRect(6, 22, w * scale + 12, h * scale + 12, 18, 18)
            val img = engine.dashFrame
            if (img != null) g.drawImage(img, 12, 28, w * scale, h * scale, null)
            val st = engine.stats
            val dashState = st?.dashState ?: ""
            if (img == null || dashState.startsWith("CONNECTION_ERROR") || st?.phoneState == "DISCONNECTED") {
                g.color = Color(0, 0, 0, 170); g.fillRect(12, 28, w * scale, h * scale)
                g.color = if (dashState.startsWith("CONNECTION_ERROR")) Color(0xFF5252) else Color.WHITE
                g.font = Font(Font.SANS_SERIF, Font.BOLD, 14 + 4 * scale)
                val msg = when {
                    dashState.startsWith("CONNECTION_ERROR") -> "Connection Error"
                    st?.phoneState == "DISCONNECTED" -> "Bluetooth disconnected — reconnecting…"
                    else -> "Connecting…"
                }
                g.drawString(msg, 30, 28 + h * scale / 2)
            }
        }
    }

    private val phone = object : JPanel() {
        init { preferredSize = Dimension(w + 24, h + 30); background = Color(0x1A1A1A) }
        override fun paintComponent(g0: Graphics) {
            super.paintComponent(g0)
            g0.color = Color(0xAAAAAA); g0.font = Font(Font.SANS_SERIF, Font.BOLD, 12)
            g0.drawString("Phone render (pre-JPEG, 1:1)", 12, 14)
            g0.drawImage(engine.phoneFrame, 12, 20, null)
        }
    }

    private val diag = object : JPanel() {
        init { preferredSize = Dimension(430, 0); background = Color(0x15181C) }
        override fun paintComponent(g0: Graphics) {
            super.paintComponent(g0)
            val g = g0 as Graphics2D
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.font = Font(Font.MONOSPACED, Font.PLAIN, 13)
            var y = 20
            fun line(s: String, c: Color = Color(0xE0E0E0)) { g.color = c; g.drawString(s, 12, y); y += 17 }
            val s = engine.stats
            val n = engine.navState
            line("PIPELINE (simulated — not hardware data)", Color(0x80CBC4))
            if (s != null) {
                line("render FPS       %6.1f".format(s.renderFps))
                line("encoded FPS      %6.1f".format(s.encodeFps))
                line("sent FPS         %6.1f".format(s.sentFps))
                line("dash shown FPS   %6.1f".format(s.displayedFps), Color(0xFFF59D))
                line("encode time      %6.1f ms".format(s.encodeMs))
                line("JPEG size        %6.1f KB".format(s.jpegBytes / 1024.0))
                line("bandwidth        %6.1f KB/s".format(s.bandwidthBps / 1024.0))
                line("ACK latency      %6.0f ms".format(s.ackLatencyMs))
                line("link queue       %6d ms".format(s.queueDelayMs))
                line("dropped/lost/crc %d / %d / %d".format(s.droppedFrames, s.lostFrames, s.crcFailures))
                line("quality/detail   %.2f / %.1f".format(s.quality, s.detail))
                line("phone            ${s.phoneState}")
                line("dash             ${s.dashState.take(40)}")
                line("reconnects       ${s.reconnects}")
                line("link profile     ${s.linkProfile}")
                val c = engine.pipeline.phone.config
                line("fps cap ${c.maxFps}  maxQ %.2f  images %s".format(c.maxQuality, if (c.sendImages) "on" else "OFF"))
            }
            y += 6
            line("NAVIGATION", Color(0x80CBC4))
            if (n != null) {
                line("status    ${n.status}")
                line("next      ${n.nextManeuver?.type?.label ?: "-"} in ${n.distanceToNextM.toInt()} m")
                line("street    ${(n.nextManeuver?.street ?: "").take(30)}")
                line("remaining %.2f km, %d min".format(n.remainingM / 1000, (n.remainingS / 60).toInt()))
                line("speed     %.0f km/h   heading %.0f°".format(n.speedMps * 3.6, n.headingDeg))
                line("reroutes  ${n.rerouteCount}   route ${n.route?.source ?: "-"}")
                line("sim x%.2f%s%s".format(engine.simSpeed, if (engine.gps.paused) "  PAUSED" else "", if (engine.gps.signalLost) "  GPS LOST" else ""))
            }
            val info = engine.pipeline.dash.nativeInfo
            y += 6
            line("DASH NATIVE INFO (svc 1/2/3/4)", Color(0x80CBC4))
            line("active=${info.navActive} icon=${info.nextTurn?.icon ?: "-"} ${info.nextTurn?.distance ?: ""} ${info.nextTurn?.unit ?: ""}")
            line("road='${info.road.take(28)}' eta=${if (info.etaMinutes >= 0) "%02d:%02d".format(info.etaMinutes / 60, info.etaMinutes % 60) else "-"}")
            y += 6
            line("KEYS", Color(0x80CBC4))
            for (k in listOf("Space pause  G gps-loss  D wrong turn", "C cut/restore BT  L link profile", "F fps cap  Q/A quality  I images on/off",
                "T theme  S screenshot  +/- sim speed", "R restart route")) line(k, Color(0x9E9E9E))
            y += 6
            line("EVENTS", Color(0x80CBC4))
            g.font = Font(Font.MONOSPACED, Font.PLAIN, 11)
            synchronized(engine.events) { engine.events.toList() }.takeLast(10).forEach { line(it.take(60), Color(0xBDBDBD)) }
        }
    }

    fun show() {
        SwingUtilities.invokeAndWait {
            val left = JPanel(BorderLayout()).apply { add(tft, BorderLayout.NORTH); add(phone, BorderLayout.CENTER) } // TFT never squeezed
            val bar = JPanel(FlowLayout(FlowLayout.LEFT, 4, 2))
            fun btn(label: String, a: () -> Unit) = bar.add(JButton(label).apply { isFocusable = false; addActionListener { actions += a } })
            btn("Pause") { engine.togglePause() }
            btn("GPS loss") { engine.toggleGpsLoss() }
            btn("Wrong turn") { engine.deviate() }
            btn("Cut BT") { engine.toggleLink() }
            btn("Link profile") { engine.cycleProfile() }
            btn("FPS cap") { engine.cycleFps() }
            btn("Theme") { engine.toggleTheme() }
            btn("Screenshot") { screenshot() }
            btn("Restart") { engine.restart() }
            frame.contentPane.layout = BorderLayout()
            frame.add(bar, BorderLayout.NORTH)
            frame.add(left, BorderLayout.CENTER)
            frame.add(diag, BorderLayout.EAST)
            frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
            frame.addWindowListener(object : java.awt.event.WindowAdapter() {
                override fun windowClosed(e: java.awt.event.WindowEvent?) { running = false }
            })
            frame.addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    actions += when (e.keyCode) {
                        KeyEvent.VK_SPACE -> engine::togglePause
                        KeyEvent.VK_G -> engine::toggleGpsLoss
                        KeyEvent.VK_D -> engine::deviate
                        KeyEvent.VK_C -> engine::toggleLink
                        KeyEvent.VK_L -> engine::cycleProfile
                        KeyEvent.VK_F -> engine::cycleFps
                        KeyEvent.VK_Q -> { { engine.adjustQuality(0.05) } }
                        KeyEvent.VK_A -> { { engine.adjustQuality(-0.05) } }
                        KeyEvent.VK_I -> engine::toggleImages
                        KeyEvent.VK_T -> engine::toggleTheme
                        KeyEvent.VK_S -> ::screenshot
                        KeyEvent.VK_R -> engine::restart
                        KeyEvent.VK_EQUALS, KeyEvent.VK_ADD, KeyEvent.VK_PLUS -> { { engine.changeSpeed(2.0) } }
                        KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT -> { { engine.changeSpeed(0.5) } }
                        else -> return
                    }
                }
            })
            frame.pack()
            frame.setLocationRelativeTo(null)
            frame.isVisible = true
        }
        loop()
    }

    /** Engine thread: fixed ~60 Hz step, then repaint. */
    private fun loop() {
        val periodNs = 1_000_000_000L / 60
        var last = System.nanoTime()
        var next = last + periodNs
        while (running) {
            while (true) { val a = actions.poll() ?: break; runCatching(a).onFailure { engine.event("action failed: $it") } }
            val now = System.nanoTime()
            val dtMs = ((now - last) / 1_000_000).coerceIn(1, 100)
            last += dtMs * 1_000_000
            try { engine.advance(dtMs) } catch (e: Exception) { engine.event("engine error: $e"); e.printStackTrace() }
            frame.repaint()
            val sleep = next - System.nanoTime()
            if (sleep > 0) LockSupport.parkNanos(sleep)
            next += periodNs
            if (System.nanoTime() - next > 5 * periodNs) next = System.nanoTime() + periodNs // fell behind: resync
        }
    }

    private fun screenshot() {
        shotDir.mkdirs()
        val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
        val phoneFile = File(shotDir, "phone-$ts.png")
        ImageIO.write(engine.phoneFrame, "png", phoneFile)
        engine.dashFrame?.let { ImageIO.write(it, "png", File(shotDir, "dash-$ts.png")) }
        engine.event("screenshot -> ${phoneFile.parentFile.absolutePath}")
    }
}
