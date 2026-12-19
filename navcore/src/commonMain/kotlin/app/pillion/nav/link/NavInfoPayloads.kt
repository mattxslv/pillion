package app.pillion.nav.link

import app.pillion.nav.guidance.NavState
import app.pillion.nav.guidance.NavStatus
import app.pillion.protocol.FRAME_TYPE_PHONE
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.PDT_POINTER
import app.pillion.protocol.PDT_VALUE

/**
 * NaviLite *native* guidance messages: tiny frames that make the dash draw its own turn icon,
 * distance and road name. These need no JPEG at all, so they are the most robust way to keep
 * guidance on the TFT when bandwidth is poor or the phone is locked.
 *
 * Payload layouts come from docs/PROTOCOL.md. String encoding (UInt8 length prefix) is INFERRED
 * from the captured SPEED_LIMIT payload `00000000 03 6d7068` ("mph"); it has NOT yet been verified
 * on a physical NMAX dash for NEXT_TURN_DIST_UPDATE.
 */
object NavInfoPayloads {
    const val SVC_ETA = 1
    const val SVC_NAV_STATUS = 2
    const val SVC_ROAD = 3
    const val SVC_NEXT_TURN_DIST = 4

    /** NEXT_TURN_DIST_UPDATE (4): turnIcon u8, distance f32 LE, unit (u8 len + UTF-8), road (u8 len + UTF-8). */
    fun nextTurnDistance(icon: Int, distance: Float, unit: String, road: String): ByteArray =
        byteArrayOf(icon.toByte()) + f32le(distance) + lpString(unit, 8) + lpString(road, 64)

    /** CUR_ROAD_NAME_UPDATE (3): raw UTF-8, max 64 bytes, no length prefix. */
    fun roadName(name: String): ByteArray = truncUtf8(name, 64)

    /** ETA_UPDATE (1): u32 LE minutes after local midnight. */
    fun eta(minutesAfterMidnight: Int): ByteArray = u32le(minutesAfterMidnight)

    /** NAVIGATION_STATUS_UPDATE (2): observed `01 00` = active, `00 00` = idle. */
    fun navStatus(active: Boolean): ByteArray = byteArrayOf(if (active) 1 else 0, 0)

    /** Dash-style distance formatting: metres under 1 km (rounded to 10 m), else km with 1 decimal. */
    fun formatDistance(m: Double): Pair<Float, String> = when {
        m < 1000 -> ((kotlin.math.round(m / 10.0) * 10).toFloat()) to "m"
        else -> ((kotlin.math.round(m / 100.0) / 10.0).toFloat()) to "km"
    }

    /**
     * Full set of native guidance frames for a nav state. [etaMinutesAfterMidnight] is supplied by the
     * caller because local time is platform-specific.
     */
    fun framesFor(state: NavState, etaMinutesAfterMidnight: Int): List<ByteArray> {
        val active = state.route != null && state.status != NavStatus.ARRIVED
        val out = ArrayList<ByteArray>()
        out += frame(SVC_NAV_STATUS, PDT_VALUE, navStatus(active))
        if (!active) return out
        val next = state.nextManeuver
        val (d, unit) = formatDistance(state.distanceToNextM)
        out += frame(SVC_NEXT_TURN_DIST, PDT_POINTER,
            nextTurnDistance(next?.type?.naviLiteIcon ?: 8, d, unit, next?.street ?: ""))
        out += frame(SVC_ROAD, PDT_POINTER, roadName(state.currentStreet))
        out += frame(SVC_ETA, PDT_VALUE, eta(etaMinutesAfterMidnight))
        return out
    }

    fun frame(svc: Int, pdt: Int, payload: ByteArray) = NaviLiteCodec.build(FRAME_TYPE_PHONE, svc, pdt, payload)

    // --- decoding (used by the simulated dash) -------------------------------------------------

    data class NextTurn(val icon: Int, val distance: Float, val unit: String, val road: String)

    fun parseNextTurnDistance(p: ByteArray): NextTurn? = runCatching {
        var o = 0
        val icon = p[o++].toInt() and 0xff
        val dist = Float.fromBits(readU32(p, o)); o += 4
        val ul = p[o++].toInt() and 0xff
        val unit = p.copyOfRange(o, o + ul).decodeToString(); o += ul
        val rl = p[o++].toInt() and 0xff
        val road = p.copyOfRange(o, o + rl).decodeToString()
        NextTurn(icon, dist, unit, road)
    }.getOrNull()

    // --- helpers -------------------------------------------------------------------------------

    private fun truncUtf8(s: String, max: Int): ByteArray {
        var b = s.encodeToByteArray()
        if (b.size <= max) return b
        var n = max
        // Don't cut a multi-byte UTF-8 sequence in half.
        while (n > 0 && (b[n].toInt() and 0xC0) == 0x80) n--
        b = b.copyOf(n)
        return b
    }

    private fun lpString(s: String, max: Int): ByteArray {
        val b = truncUtf8(s, minOf(max, 255))
        return byteArrayOf(b.size.toByte()) + b
    }

    fun f32le(f: Float): ByteArray = u32le(f.toRawBits())

    fun u32le(v: Int) = byteArrayOf(
        (v and 0xff).toByte(), ((v ushr 8) and 0xff).toByte(),
        ((v ushr 16) and 0xff).toByte(), ((v ushr 24) and 0xff).toByte(),
    )

    fun readU32(p: ByteArray, o: Int): Int =
        (p[o].toInt() and 0xff) or ((p[o + 1].toInt() and 0xff) shl 8) or
            ((p[o + 2].toInt() and 0xff) shl 16) or ((p[o + 3].toInt() and 0xff) shl 24)
}
