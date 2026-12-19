package app.pillion.nav

import app.pillion.nav.link.DashState
import app.pillion.nav.link.EncodedFrame
import app.pillion.nav.link.Jpeg
import app.pillion.nav.link.LinkProfile
import app.pillion.nav.link.PhoneState
import app.pillion.nav.link.SenderConfig
import app.pillion.nav.link.SimDash
import app.pillion.nav.link.SimPipeline
import app.pillion.protocol.Auth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Synthetic "JPEG": valid SOI + SOF0 header with the requested size, padded to [bytes]. */
fun fakeJpeg(w: Int, h: Int, bytes: Int): ByteArray {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xC0.toByte(), 0, 11, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 1, 1, 0x11, 0,
    )
    return head + ByteArray(maxOf(0, bytes - head.size - 2)) + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
}

class SimPipelineTest {
    private fun pipeline(profile: LinkProfile, size: (Double) -> Int = { 12_000 }, fps: Int = 15, wrongSize: Boolean = false) =
        SimPipeline(profile, SenderConfig(maxFps = fps), encode = { q, _, w, h ->
            EncodedFrame(fakeJpeg(w, if (wrongSize) 240 else h, size(q)), 3.0)
        })

    private fun SimPipeline.run(fromMs: Long, toMs: Long) {
        var t = fromMs
        while (t < toMs) { t += 16; phone.markFrameDirty(); step(t) }
    }

    @Test fun jpeg_dimensions_are_read_from_sof() {
        assertEquals(480 to 234, Jpeg.dimensions(fakeJpeg(480, 234, 500)))
    }

    @Test fun handshake_authenticates_and_resolves_the_nmax_viewport() {
        val p = pipeline(LinkProfile.IDEAL)
        p.run(0, 500)
        assertEquals(DashState.AUTHENTICATED, p.dash.state)
        assertEquals(SimDash.NMAX_PART_NUMBER, p.phone.ccuPartNumber)
        assertEquals(480, p.phone.dashWidth)
        assertEquals(234, p.phone.dashHeight)
        // The captured XMAX vector still resolves through the shared (real) Auth code.
        val xmax = byteArrayOf(0x3a, 0x3a, 0x3c, 0x27, 0x48, 0x39, 0x33, 0x3f, 0x38, 0x27, 0x3a, 0x39, 0x25, 0x04, 0x21, 0x1c)
        assertEquals("006-B3952-03", Auth.partNumber(xmax))
    }

    @Test fun ideal_link_reaches_the_fps_cap() {
        val p = pipeline(LinkProfile.IDEAL)
        p.run(0, 5000)
        val s = p.stats(5000)
        assertEquals(PhoneState.STREAMING.name, s.phoneState)
        assertTrue(s.displayedFps in 13.0..16.0, "displayed ${s.displayedFps}")
    }

    @Test fun typical_bt_link_is_bandwidth_limited() {
        val p = pipeline(LinkProfile.BT_TYPICAL, fps = 30)
        p.run(0, 8000)
        val s = p.stats(8000)
        // 160 KB/s / ~12 KB ≈ 13 fps ceiling (an estimate, not a hardware number).
        assertTrue(s.displayedFps in 6.0..14.5, "displayed ${s.displayedFps}")
        assertTrue(s.bandwidthBps <= 165_000, "bandwidth ${s.bandwidthBps}")
    }

    @Test fun congested_link_sheds_quality() {
        val p = pipeline(LinkProfile.BT_CONGESTED, size = { q -> (q * 60_000).toInt() })
        p.run(0, 10_000)
        assertTrue(p.phone.quality < 0.40, "quality should drop, was ${p.phone.quality}")
    }

    @Test fun disconnect_then_reconnect_resumes_streaming() {
        val p = pipeline(LinkProfile.BT_TYPICAL)
        p.run(0, 3000)
        val shownBefore = p.dash.framesDisplayed
        assertTrue(shownBefore > 10, "shown $shownBefore")
        p.link.disconnect()
        p.run(3000, 5000)
        assertEquals(PhoneState.DISCONNECTED, p.phone.state)
        p.link.reconnect()
        p.run(5000, 9000)
        assertEquals(PhoneState.STREAMING, p.phone.state)
        assertTrue(p.reconnects >= 1)
        assertTrue(p.dash.framesDisplayed > shownBefore + 10)
    }

    @Test fun lossy_link_recovers_from_lost_acks() {
        val p = pipeline(LinkProfile.BT_LOSSY)
        p.run(0, 20_000)
        val s = p.stats(20_000)
        assertTrue(s.lostFrames > 0)
        assertTrue(p.dash.framesDisplayed > 100, "displayed ${p.dash.framesDisplayed}")
    }

    @Test fun wrong_image_size_trips_connection_error_like_the_real_dash() {
        val p = pipeline(LinkProfile.IDEAL, wrongSize = true)
        p.run(0, 1000)
        assertEquals(DashState.CONNECTION_ERROR, p.dash.state)
        assertTrue(p.dash.errorReason.contains("480x240"))
    }

    @Test fun dead_link_watchdog_reconnects() {
        val p = pipeline(LinkProfile.IDEAL)
        p.run(0, 2000)
        p.dash.decodeMs = 60_000 // dash stops ACKing (frozen CCU)
        p.run(2000, 9000)
        assertTrue(p.reconnects >= 1, "watchdog should have torn down and reconnected")
    }
}
