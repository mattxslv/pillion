package app.pillion.nav.link

/** Counts events in a sliding time window to give per-second rates. */
class RateMeter(private val windowMs: Long = 1000) {
    private val times = ArrayDeque<Long>()
    private val weights = ArrayDeque<Long>()

    fun mark(nowMs: Long, weight: Long = 1) {
        times.addLast(nowMs); weights.addLast(weight); trim(nowMs)
    }

    /** Events (or summed weight) per second over the window. */
    fun rate(nowMs: Long): Double {
        trim(nowMs)
        return weights.sum() * 1000.0 / windowMs
    }

    private fun trim(nowMs: Long) {
        while (times.isNotEmpty() && times.first() <= nowMs - windowMs) { times.removeFirst(); weights.removeFirst() }
    }
}

/** Exponential moving average. */
class Ema(private val alpha: Double = 0.2) {
    var value = 0.0
        private set
    private var init = false
    fun add(v: Double) { value = if (!init) v else value + alpha * (v - value); init = true }
}

/** One immutable diagnostics snapshot for the overlay / logs / tests. */
data class PipelineStats(
    val renderFps: Double,
    val encodeFps: Double,
    val sentFps: Double,
    val displayedFps: Double,
    val encodeMs: Double,
    val jpegBytes: Int,
    val bandwidthBps: Double,
    val ackLatencyMs: Double,
    val queueDelayMs: Long,
    val droppedFrames: Long,
    val lostFrames: Long,
    val crcFailures: Long,
    val quality: Double,
    val detail: Double,
    val phoneState: String,
    val dashState: String,
    val reconnects: Int,
    val linkProfile: String,
)
