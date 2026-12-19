package app.pillion.nav.link

import app.pillion.protocol.Auth
import app.pillion.protocol.FRAME_TYPE_PHONE
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.PDT_POINTER
import app.pillion.protocol.PDT_VALUE
import app.pillion.protocol.ServiceType

/** A JPEG produced by the platform encoder. */
class EncodedFrame(val jpeg: ByteArray, val encodeMs: Double)

enum class PhoneState { DISCONNECTED, AWAIT_ESN, AWAIT_SEC_DATA, STREAMING }

data class SenderConfig(
    val maxFps: Int = 15,
    /** Frames allowed un-ACKed at once. Pillion iOS uses 2 (overlaps dash decode with transmit). */
    val window: Int = 2,
    val maxQuality: Double = 0.40,
    val minQuality: Double = 0.12,
    val ackTimeoutMs: Long = 1000,
    val deadLinkMs: Long = 5000,
    val handshakeTimeoutMs: Long = 12000,
    /** Re-send an unchanged frame at least this often so the dash never looks frozen. */
    val keepAliveMs: Long = 1000,
    val sendImages: Boolean = true,
    val sendNativeInfo: Boolean = true,
)

/**
 * Phone side of NaviLite, event-driven. A faithful port of the streaming logic in Pillion's iOS
 * `SampleHandler` (handshake, 2-frame ACK window, adaptive quality -> detail controller, ACK timeout
 * and 5 s dead-link watchdog), plus native guidance frames. Platform-free: bytes in, bytes out, and
 * an injected JPEG encoder.
 */
class PhoneSender(
    var config: SenderConfig = SenderConfig(),
    private val write: (ByteArray) -> Unit,
    private val encode: (quality: Double, detail: Double, width: Int, height: Int) -> EncodedFrame?,
    private val log: (String) -> Unit = {},
) {
    var state = PhoneState.DISCONNECTED
        private set
    var dashWidth = 480
        private set
    var dashHeight = 240
        private set
    var ccuPartNumber = ""
        private set
    /** Set when the sender decided the link is dead; the session owner should tear down + retry. */
    var deadReason: String? = null
        private set

    var quality = config.maxQuality
        private set
    var detail = 1.0
        private set

    // stats
    val encodeMeter = RateMeter()
    val sentMeter = RateMeter()
    val ackMeter = RateMeter()
    val bytesMeter = RateMeter()
    val encodeMs = Ema()
    val ackMs = Ema()
    var lastJpegBytes = 0
        private set
    var droppedFrames = 0L
        private set

    private var rx = ByteArray(0)
    private val inFlight = ArrayDeque<Long>()
    private var lastSend = Long.MIN_VALUE / 2
    private var lastAck = 0L
    private var stateSince = 0L
    private var seq = 1
    private var frameDirty = true
    private var navInfo: List<ByteArray> = emptyList()
    private var navInfoDirty = false
    private var lastNavInfoSend = Long.MIN_VALUE / 2

    /** Transport opened — wait for the dash's ESN_UPDATE. */
    fun begin(nowMs: Long) {
        rx = ByteArray(0); inFlight.clear(); seq = 1; deadReason = null
        quality = config.maxQuality; detail = 1.0
        setState(PhoneState.AWAIT_ESN, nowMs)
    }

    fun linkLost(nowMs: Long) { setState(PhoneState.DISCONNECTED, nowMs); inFlight.clear() }

    /** Tell the sender the rendered image changed (otherwise only keep-alive frames are sent). */
    fun markFrameDirty() { frameDirty = true }

    /** Latest native guidance frames (see [NavInfoPayloads.framesFor]); sent when they change. */
    fun setNavInfo(frames: List<ByteArray>) {
        if (frames.size != navInfo.size || frames.indices.any { !frames[it].contentEquals(navInfo[it]) }) {
            navInfo = frames; navInfoDirty = true
        }
    }

    fun onBytes(bytes: ByteArray, nowMs: Long) {
        rx += bytes
        while (true) {
            var i = 0
            while (i + 4 <= rx.size && !NaviLiteCodec.hasMagicAt(rx, i)) i++
            if (i > 0) rx = rx.copyOfRange(i, rx.size)
            val len = NaviLiteCodec.frameLengthAt(rx, 0)
            if (len < 0 || rx.size < len) return
            val svc = NaviLiteCodec.serviceTypeAt(rx, 0)
            val payload = NaviLiteCodec.payloadAt(rx, 0)
            rx = rx.copyOfRange(len, rx.size)
            handle(svc, payload, nowMs)
        }
    }

    private fun handle(svc: Int, p: ByteArray, now: Long) {
        when {
            svc == ServiceType.ESN_UPDATE && state == PhoneState.AWAIT_ESN -> {
                send(ServiceType.ESN_ACK, PDT_VALUE, byteArrayOf(1, 0))
                send(ServiceType.AUTH_REQUEST, PDT_POINTER, AUTH_REQUEST_PAYLOAD)
                setState(PhoneState.AWAIT_SEC_DATA, now)
            }
            svc == ServiceType.SEC_DATA && state == PhoneState.AWAIT_SEC_DATA -> {
                send(ServiceType.SEC_DATA_ACK, PDT_POINTER, Auth.secDataAckPayload(p))
                ccuPartNumber = Auth.partNumber(p)
                val (w, h) = dashSizeFor(ccuPartNumber)
                dashWidth = w; dashHeight = h
                for ((s, t, pl) in SETUP_BURST) send(s, t, pl)
                log("phone: CCU $ccuPartNumber -> ${w}x$h, streaming")
                lastAck = now; frameDirty = true; navInfoDirty = true
                setState(PhoneState.STREAMING, now)
            }
            svc == ServiceType.IMAGE_ACK && state == PhoneState.STREAMING -> {
                lastAck = now
                val sentAt = inFlight.removeFirstOrNull() ?: return // stray ACK after a window reset
                steer((now - sentAt).toDouble())
            }
        }
    }

    /** Adaptive two-stage controller, same thresholds as Pillion iOS (ms instead of s). */
    private fun steer(ackMsValue: Double) {
        ackMeter.mark(lastAck)
        ackMs.add(ackMsValue)
        if (ackMsValue > 250) {
            if (quality > config.minQuality) quality = maxOf(config.minQuality, quality - 0.05) else detail = 0.6
        } else if (ackMsValue < 140) {
            if (detail < 1.0) detail = 1.0 else quality = minOf(config.maxQuality, quality + 0.02)
        }
    }

    fun step(nowMs: Long) {
        when (state) {
            PhoneState.DISCONNECTED -> return
            PhoneState.AWAIT_ESN, PhoneState.AWAIT_SEC_DATA ->
                if (nowMs - stateSince > config.handshakeTimeoutMs) dead("handshake timeout in $state", nowMs)
            PhoneState.STREAMING -> stream(nowMs)
        }
    }

    private fun stream(now: Long) {
        // ACK timeout on the oldest in-flight frame: reset the window (ACKs carry no seq), shed quality.
        val oldest = inFlight.firstOrNull()
        if (oldest != null && now - oldest > config.ackTimeoutMs) {
            droppedFrames += inFlight.size
            inFlight.clear()
            steer(1000.0)
        }
        if (now - lastAck > config.deadLinkMs && (inFlight.isNotEmpty() || now - lastSend < config.deadLinkMs)) {
            if (config.sendImages) { dead("no IMAGE_ACK for ${config.deadLinkMs / 1000}s — link dead", now); return }
        }
        if (config.sendNativeInfo && navInfo.isNotEmpty() && (navInfoDirty || now - lastNavInfoSend >= 2000)) {
            for (f in navInfo) write(f).also { bytesMeter.mark(now, f.size.toLong()) }
            navInfoDirty = false; lastNavInfoSend = now
        }
        if (!config.sendImages) return
        val interval = 1000L / config.maxFps.coerceIn(1, 60)
        if (now - lastSend < interval) return
        if (!frameDirty && now - lastSend < config.keepAliveMs) return
        if (inFlight.size >= config.window) return
        // Idle gap: the old ACK time says nothing about the link.
        if (inFlight.isEmpty() && now - lastSend > 3000) lastAck = now
        val frame = encode(quality, detail, dashWidth, dashHeight) ?: return
        encodeMeter.mark(now); encodeMs.add(frame.encodeMs)
        val payload = byteArrayOf(3, (seq and 0xff).toByte(), ((seq shr 8) and 0xff).toByte()) + frame.jpeg
        seq = (seq + 1) and 0xffff
        val bytes = NaviLiteCodec.build(FRAME_TYPE_PHONE, ServiceType.IMAGE, PDT_POINTER, payload)
        write(bytes)
        bytesMeter.mark(now, bytes.size.toLong())
        sentMeter.mark(now)
        lastJpegBytes = frame.jpeg.size
        lastSend = now
        frameDirty = false
        inFlight.addLast(now)
    }

    private fun dead(reason: String, now: Long) {
        log("phone: $reason"); deadReason = reason; setState(PhoneState.DISCONNECTED, now); inFlight.clear()
    }

    private fun setState(s: PhoneState, now: Long) { state = s; stateSince = now }

    private fun send(svc: Int, pdt: Int, payload: ByteArray) =
        write(NaviLiteCodec.build(FRAME_TYPE_PHONE, svc, pdt, payload))

    companion object {
        private val AUTH_REQUEST_PAYLOAD = byteArrayOf(0x1c, 0x07, 0, 1, 0, 0, 0, 0)

        // Same setup burst as Pillion (Handshake.kt / SampleHandler.swift).
        private val SETUP_BURST: List<Triple<Int, Int, ByteArray>> = listOf(
            Triple(ServiceType.NAV_STATUS, PDT_VALUE, byteArrayOf(0, 0)),
            Triple(ServiceType.DAY_NIGHT, PDT_VALUE, byteArrayOf(1, 0)),
            Triple(ServiceType.HOME, PDT_VALUE, byteArrayOf(0, 0)),
            Triple(ServiceType.OFFICE, PDT_VALUE, byteArrayOf(0, 0)),
            Triple(ServiceType.GPS, PDT_VALUE, byteArrayOf(1, 0)),
            Triple(ServiceType.APP_SETTING, PDT_VALUE, byteArrayOf(0, 0)),
            Triple(ServiceType.ZOOM, PDT_POINTER, byteArrayOf(0x07, 0x19, 0x06, 0x00, 0x30, 0x2e, 0x32, 0x20, 0x6d, 0x69)),
            Triple(ServiceType.ROAD, PDT_POINTER, ByteArray(0)),
            Triple(ServiceType.SPEED_LIMIT, PDT_POINTER, byteArrayOf(0, 0, 0, 0, 0x03, 0x6d, 0x70, 0x68)),
            Triple(ServiceType.GPS, PDT_VALUE, byteArrayOf(1, 0)),
            Triple(ServiceType.APP_SETTING, PDT_VALUE, byteArrayOf(1, 0)),
        )

        /** Mirrors composeApp `NaviLiteDisplay.forCcuPartNumber` (XMAX/NMAX CCU -> 480×234). */
        fun dashSizeFor(partNumber: String): Pair<Int, Int> =
            if (partNumber.startsWith("006-B3952")) 480 to 234 else 480 to 240
    }
}
