package app.pillion.navsim

import app.pillion.nav.link.SimDash
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.net.ServerSocket
import java.net.Socket
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.WindowConstants

/**
 * The simulated dash as a TCP NaviLite server — the role of the `receiver.py` emulator referenced
 * by Pillion's iOS `TCPConn` (Debug builds fall back to it when no bike is connected). Lets a real
 * phone build stream into the simulator. One client at a time.
 */
class TcpDashServer(private val port: Int, private val w: Int, private val h: Int, private val scale: Int) {
    private val codec = JpegCodec()
    @Volatile private var image: BufferedImage? = null
    @Volatile private var status = "listening on :$port"
    private var frames = 0L
    private val t0 = System.currentTimeMillis()
    private fun now() = System.currentTimeMillis() - t0

    fun run() {
        val panel = object : JPanel() {
            init { preferredSize = Dimension(w * scale + 24, h * scale + 60); background = Color(0x111111) }
            override fun paintComponent(g0: Graphics) {
                super.paintComponent(g0)
                val g = g0 as Graphics2D
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
                g.color = Color.BLACK; g.fillRect(12, 12, w * scale, h * scale)
                image?.let { g.drawImage(it, 12, 12, w * scale, h * scale, null) }
                g.color = Color(0xE0E0E0); g.font = Font(Font.MONOSPACED, Font.PLAIN, 13)
                g.drawString("TCP dash ${w}x$h — $status — frames $frames", 12, h * scale + 36)
            }
        }
        SwingUtilities.invokeAndWait {
            JFrame("Pillion simulated dash (TCP :$port)").apply {
                add(panel); pack(); defaultCloseOperation = WindowConstants.EXIT_ON_CLOSE; setLocationRelativeTo(null); isVisible = true
            }
        }
        println("TCP dash listening on port $port (point the phone's emulatorHost at this PC's LAN IP)")
        ServerSocket(port).use { server ->
            while (true) {
                val sock = server.accept()
                status = "client ${sock.inetAddress.hostAddress}"
                println("client connected: ${sock.inetAddress.hostAddress}")
                runCatching { serve(sock, panel) }.onFailure { println("session ended: ${it.message}") }
                status = "listening on :$port"; panel.repaint()
            }
        }
    }

    private fun serve(sock: Socket, panel: JPanel) {
        sock.tcpNoDelay = true
        val dash = SimDash(width = w, height = h, log = { println(it) })
        dash.onImage = { jpeg, _, _ -> codec.decode(jpeg)?.let { image = it; frames++; panel.repaint() } }
        val out = sock.getOutputStream()
        val lock = Object()
        synchronized(lock) { dash.connect(now()) }
        // Pump outbound frames (ACKs are scheduled for decode completion) on a small timer thread.
        val pump = Thread {
            try {
                while (!sock.isClosed) {
                    val ready = synchronized(lock) { dash.tick(now()); dash.poll(now()) }
                    for (b in ready) out.write(b)
                    if (ready.isNotEmpty()) out.flush()
                    Thread.sleep(2)
                }
            } catch (_: Exception) { sock.close() }
        }.apply { isDaemon = true; start() }
        val input = sock.getInputStream()
        val buf = ByteArray(16384)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            synchronized(lock) { dash.receive(buf.copyOf(n), now()) }
            status = "client ${sock.inetAddress.hostAddress} — ${dash.state}"
        }
        sock.close(); pump.join(500)
    }
}
