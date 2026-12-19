package app.pillion.nav.link

import kotlin.random.Random

/**
 * Parameters of the simulated phone↔dash Bluetooth link.
 *
 * The presets are ESTIMATES derived from Pillion's own notes (≈14–15 fps at JPEG q≈40, ≈80 ms
 * transmit per frame, ≈55 ms dash decode) — NOT measurements of an NMAX. Calibrate them against
 * real logs (see docs/HARDWARE_TEST_CHECKLIST.md) before trusting absolute numbers.
 */
data class LinkProfile(
    val name: String,
    /** Payload throughput, bytes per second. 0 = unlimited. */
    val bytesPerSec: Int,
    val latencyMs: Long,
    val jitterMs: Long,
    /** Probability a whole message is lost. iAP2/RFCOMM are reliable transports, so this models
     *  dropped frames at the app layer (e.g. an ACK that never comes), not raw radio loss. */
    val lossRate: Double = 0.0,
    /** Probability a message arrives with a flipped byte (exercises the dash CRC path). */
    val corruptRate: Double = 0.0,
) {
    companion object {
        val IDEAL = LinkProfile("ideal", 0, 0, 0)
        val BT_TYPICAL = LinkProfile("bt-typical (est.)", 160_000, 15, 8)
        val BT_CONGESTED = LinkProfile("bt-congested (est.)", 60_000, 40, 25)
        val BT_LOSSY = LinkProfile("bt-lossy (est.)", 120_000, 25, 15, lossRate = 0.03, corruptRate = 0.01)
        val PRESETS = listOf(BT_TYPICAL, BT_CONGESTED, BT_LOSSY, IDEAL)
    }
}

/**
 * One direction of a serial link: FIFO, bandwidth-limited, with latency/jitter/loss. Purely
 * time-driven (no threads) so tests are deterministic.
 */
class LinkDirection(var profile: LinkProfile, private val rnd: Random) {
    private val queue = ArrayList<Pair<Long, ByteArray>>() // (deliveryTime, bytes), ordered
    private var busyUntil = 0L
    var bytesSent = 0L
        private set
    var lost = 0L
        private set
    var corrupted = 0L
        private set

    /** Bytes queued but not yet delivered. */
    val bytesInFlight: Long get() = queue.sumOf { it.second.size.toLong() }

    fun send(bytes: ByteArray, nowMs: Long) {
        bytesSent += bytes.size
        val start = maxOf(nowMs, busyUntil)
        val txMs = if (profile.bytesPerSec <= 0) 0L else (bytes.size * 1000L + profile.bytesPerSec - 1) / profile.bytesPerSec
        busyUntil = start + txMs
        if (profile.lossRate > 0 && rnd.nextDouble() < profile.lossRate) { lost++; return }
        var payload = bytes
        if (profile.corruptRate > 0 && rnd.nextDouble() < profile.corruptRate && bytes.size > 16) {
            payload = bytes.copyOf()
            val i = 16 + rnd.nextInt(bytes.size - 16)
            payload[i] = (payload[i].toInt() xor 0x5a).toByte()
            corrupted++
        }
        val jitter = if (profile.jitterMs > 0) rnd.nextLong(0, profile.jitterMs + 1) else 0
        // FIFO: never deliver before an earlier message.
        val at = maxOf(busyUntil + profile.latencyMs + jitter, queue.lastOrNull()?.first ?: 0L)
        queue += at to payload
    }

    fun receive(nowMs: Long): List<ByteArray> {
        var n = 0
        while (n < queue.size && queue[n].first <= nowMs) n++
        if (n == 0) return emptyList()
        val out = queue.subList(0, n).map { it.second }
        repeat(n) { queue.removeAt(0) }
        return out
    }

    /** Milliseconds a message sent now would wait before starting to transmit. */
    fun queueDelayMs(nowMs: Long) = maxOf(0L, busyUntil - nowMs)

    fun clear() { queue.clear(); busyUntil = 0 }
}

/** A full-duplex simulated link with connect/disconnect. */
class SimLink(profile: LinkProfile, seed: Int = 3) {
    private val rnd = Random(seed)
    val toDash = LinkDirection(profile, rnd)
    val toPhone = LinkDirection(profile, rnd)
    var connected = true
        private set
    var disconnects = 0
        private set

    var profile: LinkProfile = profile
        set(v) { field = v; toDash.profile = v; toPhone.profile = v }

    fun disconnect() {
        if (!connected) return
        connected = false; disconnects++; toDash.clear(); toPhone.clear()
    }

    fun reconnect() { connected = true }
}
