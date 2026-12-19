package app.pillion.nav.link

import app.pillion.protocol.Crc32Mpeg2
import app.pillion.protocol.NaviLiteCodec
import kotlin.random.Random

/** Native-unpack status codes from docs/PROTOCOL.md. */
enum class UnpackStatus(val id: Int) {
    OK(0), SIZE_LESS_THAN_HEADER(1), MAGIC_FAIL(2), PAYLOAD_LENGTH_MISMATCH(3), CHECKSUM_FAIL(7)
}

enum class DashState { WAITING, AWAIT_AUTH, AUTHENTICATED, CONNECTION_ERROR }

/** What the simulated dash is currently showing in its native (non-JPEG) guidance widgets. */
data class DashNativeInfo(
    val navActive: Boolean = false,
    val nextTurn: NavInfoPayloads.NextTurn? = null,
    val road: String = "",
    val etaMinutes: Int = -1,
)

/**
 * A software model of the Yamaha CCU's NaviLite receiver (dash side). Speaks the real handshake
 * (ESN → AUTH → XOR-obfuscated SEC_DATA → nonce echo), validates CRC, enforces the image size the
 * real CCU enforces (wrong size ⇒ "Connection Error", Pillion issue #7), models JPEG decode time
 * and returns IMAGE_ACK. Transport-agnostic: feed it bytes, collect the bytes it wants to send.
 *
 * Timing (decode ≈ 55 ms) is an ESTIMATE taken from comments in Pillion's iOS SampleHandler, not a
 * measurement of the NMAX dash.
 */
class SimDash(
    val partNumber: String = NMAX_PART_NUMBER,
    val width: Int = 480,
    val height: Int = 234,
    var decodeMs: Long = 55,
    private val rnd: Random = Random(1),
    private val log: (String) -> Unit = {},
) {
    var state = DashState.WAITING
        private set
    var errorReason = ""
        private set
    var nativeInfo = DashNativeInfo()
        private set
    var framesDisplayed = 0L
        private set
    var crcFailures = 0L
        private set
    var rejectedFrames = 0L
        private set
    var lastImageSeq = -1
        private set

    /** Invoked with each JPEG the dash accepts and "displays" (at decode completion time). */
    var onImage: ((jpeg: ByteArray, seq: Int, atMs: Long) -> Unit)? = null

    private var nonce = ByteArray(4)
    private var rx = ByteArray(0)
    private val outbox = ArrayList<Pair<Long, ByteArray>>()
    private var decoderFreeAt = 0L
    private var gotEsnAck = false
    private var gotAuthReq = false

    /** Start a session (the bike's CCU speaks first: ESN_UPDATE). */
    fun connect(nowMs: Long) {
        reset()
        state = DashState.WAITING
        send(nowMs, SVC_ESN, PDT_POINTER, "SIM-${partNumber}".encodeToByteArray())
        log("dash: connected, sent ESN_UPDATE")
    }

    fun disconnect() { reset(); state = DashState.WAITING }

    private fun reset() {
        rx = ByteArray(0); outbox.clear(); gotEsnAck = false; gotAuthReq = false
        nativeInfo = DashNativeInfo(); decoderFreeAt = 0; errorReason = ""
    }

    /** Bytes arriving from the phone. */
    fun receive(bytes: ByteArray, nowMs: Long) {
        rx += bytes
        while (true) {
            // Resync to magic.
            var i = 0
            while (i + 4 <= rx.size && !NaviLiteCodec.hasMagicAt(rx, i)) i++
            if (i > 0) { rx = rx.copyOfRange(i, rx.size) }
            val len = NaviLiteCodec.frameLengthAt(rx, 0)
            if (len < 0 || rx.size < len) return
            val frame = rx.copyOfRange(0, len)
            rx = rx.copyOfRange(len, rx.size)
            val st = unpack(frame)
            if (st != UnpackStatus.OK) {
                if (st == UnpackStatus.CHECKSUM_FAIL) crcFailures++
                rejectedFrames++
                log("dash: dropped frame status=${st.name}")
                continue
            }
            handle(NaviLiteCodec.serviceTypeAt(frame, 0), NaviLiteCodec.payloadAt(frame, 0), nowMs)
        }
    }

    /** Bytes the dash wants to send at or before [nowMs]. */
    fun poll(nowMs: Long): List<ByteArray> {
        if (outbox.isEmpty()) return emptyList()
        val ready = outbox.filter { it.first <= nowMs }
        outbox.removeAll(ready)
        return ready.map { it.second }
    }

    private fun handle(svc: Int, p: ByteArray, now: Long) {
        when (svc) {
            SVC_ESN_ACK -> { gotEsnAck = true; maybeChallenge(now) }
            SVC_AUTH_REQUEST -> { gotAuthReq = true; maybeChallenge(now) }
            SVC_SEC_DATA_ACK -> {
                if (state != DashState.AWAIT_AUTH) return
                if (p.contentEquals(nonce)) {
                    state = DashState.AUTHENTICATED; log("dash: authenticated")
                } else {
                    fail("auth failed: bad nonce echo")
                }
            }
            SVC_IMAGE -> image(p, now)
            NavInfoPayloads.SVC_NEXT_TURN_DIST -> if (authed()) NavInfoPayloads.parseNextTurnDistance(p)?.let { nativeInfo = nativeInfo.copy(nextTurn = it) }
            NavInfoPayloads.SVC_ROAD -> if (authed()) nativeInfo = nativeInfo.copy(road = p.decodeToString())
            NavInfoPayloads.SVC_ETA -> if (authed() && p.size >= 4) nativeInfo = nativeInfo.copy(etaMinutes = NavInfoPayloads.readU32(p, 0))
            NavInfoPayloads.SVC_NAV_STATUS -> if (authed() && p.isNotEmpty()) nativeInfo = nativeInfo.copy(navActive = p[0].toInt() != 0)
            else -> Unit // setup-burst services (day/night, gps, zoom…) are accepted silently
        }
    }

    private fun authed() = state == DashState.AUTHENTICATED

    private fun maybeChallenge(now: Long) {
        if (!gotEsnAck || !gotAuthReq || state != DashState.WAITING) return
        nonce = ByteArray(4) { rnd.nextInt(256).toByte() }
        val plain = partNumber.encodeToByteArray() + nonce
        send(now, SVC_SEC_DATA, PDT_POINTER, ByteArray(plain.size) { (plain[it].toInt() xor 0x0a).toByte() })
        state = DashState.AWAIT_AUTH
    }

    private fun image(p: ByteArray, now: Long) {
        if (state != DashState.AUTHENTICATED) { rejectedFrames++; return }
        if (p.size < 3) { rejectedFrames++; return }
        val seq = (p[1].toInt() and 0xff) or ((p[2].toInt() and 0xff) shl 8)
        val jpeg = p.copyOfRange(3, p.size)
        val dims = Jpeg.dimensions(jpeg)
        if (dims == null) { rejectedFrames++; log("dash: not a baseline JPEG"); return }
        if (dims.first != width || dims.second != height) {
            fail("Connection Error: image ${dims.first}x${dims.second}, expected ${width}x$height")
            return
        }
        val start = maxOf(now, decoderFreeAt)
        val done = start + decodeMs
        decoderFreeAt = done
        pendingDisplays += Triple(done, seq, jpeg)
        send(done, SVC_IMAGE_ACK, PDT_VALUE, byteArrayOf(1))
    }

    private val pendingDisplays = ArrayList<Triple<Long, Int, ByteArray>>()

    /** Advance dash time: completes JPEG decodes whose time has come. */
    fun tick(nowMs: Long) {
        if (pendingDisplays.isEmpty()) return
        val ready = pendingDisplays.filter { it.first <= nowMs }
        pendingDisplays.removeAll(ready)
        for ((at, seq, jpeg) in ready) {
            framesDisplayed++; lastImageSeq = seq
            onImage?.invoke(jpeg, seq, at)
        }
    }

    private fun fail(reason: String) {
        state = DashState.CONNECTION_ERROR; errorReason = reason; log("dash: $reason")
    }

    private fun send(at: Long, svc: Int, pdt: Int, payload: ByteArray) {
        outbox += at to NaviLiteCodec.build(FRAME_TYPE_MCU_RESPONSE, svc, pdt, payload)
    }

    companion object {
        /** XMAX/NMAX scooter CCU family (480×234). Exact NMAX Tech MAX suffix unverified. */
        const val NMAX_PART_NUMBER = "006-B3952-00"
        const val FRAME_TYPE_MCU_RESPONSE = 5
        const val PDT_VALUE = 0
        const val PDT_POINTER = 1
        const val SVC_IMAGE = 0
        const val SVC_AUTH_REQUEST = 33
        const val SVC_ESN = 66
        const val SVC_IMAGE_ACK = 80
        const val SVC_ESN_ACK = 81
        const val SVC_SEC_DATA = 83
        const val SVC_SEC_DATA_ACK = 84

        fun unpack(frame: ByteArray): UnpackStatus {
            if (frame.size < NaviLiteCodec.HEADER_SIZE) return UnpackStatus.SIZE_LESS_THAN_HEADER
            if (!NaviLiteCodec.hasMagicAt(frame, 0)) return UnpackStatus.MAGIC_FAIL
            if (NaviLiteCodec.frameLengthAt(frame, 0) != frame.size) return UnpackStatus.PAYLOAD_LENGTH_MISMATCH
            val header = frame.copyOfRange(0, 12)
            val payload = frame.copyOfRange(16, frame.size)
            val listed = NavInfoPayloads.readU32(frame, 12)
            return if (Crc32Mpeg2.compute(header + payload) == listed) UnpackStatus.OK else UnpackStatus.CHECKSUM_FAIL
        }
    }
}

/** Minimal JPEG header inspection (no decoding). */
object Jpeg {
    /** (width, height) from the first SOF marker, or null if not a JPEG. */
    fun dimensions(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 4 || (b[0].toInt() and 0xff) != 0xFF || (b[1].toInt() and 0xff) != 0xD8) return null
        var i = 2
        while (i + 9 < b.size) {
            if ((b[i].toInt() and 0xff) != 0xFF) { i++; continue }
            val marker = b[i + 1].toInt() and 0xff
            if (marker == 0xFF) { i++; continue }
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) { i += 2; continue }
            val len = ((b[i + 2].toInt() and 0xff) shl 8) or (b[i + 3].toInt() and 0xff)
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                val h = ((b[i + 5].toInt() and 0xff) shl 8) or (b[i + 6].toInt() and 0xff)
                val w = ((b[i + 7].toInt() and 0xff) shl 8) or (b[i + 8].toInt() and 0xff)
                return w to h
            }
            i += 2 + len
        }
        return null
    }
}
