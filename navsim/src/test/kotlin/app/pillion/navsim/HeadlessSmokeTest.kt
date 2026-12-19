package app.pillion.navsim

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** One end-to-end smoke test: render → JPEG → simulated BT → dash decode works headlessly. */
class HeadlessSmokeTest {
    @Test fun headless_ride_streams_frames_to_the_dash() {
        val out = File(System.getProperty("navsim.outDir") ?: "build/visual")
        val r = runHeadless(SimOptions(), 20.0, out)
        assertTrue(r.framesShown > 50, r.toString())
        assertTrue(File(out, "phone-0015s.png").exists())
        assertTrue(File(out, "dash-0015s.png").exists())
    }
}
