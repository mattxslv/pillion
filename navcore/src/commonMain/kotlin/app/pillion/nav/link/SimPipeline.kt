package app.pillion.nav.link

/**
 * Wires phone sender ⇄ simulated link ⇄ simulated dash and runs the session lifecycle
 * (connect → handshake → stream → detect death → back off → reconnect), the same loop Pillion's
 * iOS extension runs. Entirely time-driven: call [step] with a monotonically increasing clock.
 *
 * This is the MOCK transport. Production Bluetooth code (EAConn / RfcommByteChannel) is untouched.
 */
class SimPipeline(
    profile: LinkProfile = LinkProfile.BT_TYPICAL,
    senderConfig: SenderConfig = SenderConfig(),
    encode: (quality: Double, detail: Double, width: Int, height: Int) -> EncodedFrame?,
    val dash: SimDash = SimDash(),
    private val log: (String) -> Unit = {},
    private val retryMs: Long = 1500,
) {
    val link = SimLink(profile)
    private var now = 0L
    val phone = PhoneSender(senderConfig, write = { link.toDash.send(it, now) }, encode = encode, log = log)
    private var retryAt = 0L
    var reconnects = 0
        private set
    private var sessions = 0
    val renderMeter = RateMeter()
    val displayMeter = RateMeter()

    init {
        val prev = dash.onImage
        dash.onImage = { jpeg, seq, at -> displayMeter.mark(at); prev?.invoke(jpeg, seq, at) }
    }

    /** Hook for the UI: replaces the dash image callback while keeping display-FPS metering. */
    fun onDashImage(cb: (jpeg: ByteArray, seq: Int, atMs: Long) -> Unit) {
        dash.onImage = { jpeg, seq, at -> displayMeter.mark(at); cb(jpeg, seq, at) }
    }

    fun step(nowMs: Long, substepMs: Long = 2) {
        var t = maxOf(now, nowMs - 200) // never simulate more than 200 ms of backlog in one call
        while (t < nowMs) {
            t = minOf(nowMs, t + substepMs)
            stepOnce(t)
        }
    }

    private fun stepOnce(t: Long) {
        now = t
        // Session lifecycle (mirrors SampleHandler.sessionLoop).
        if (!link.connected) {
            if (phone.state != PhoneState.DISCONNECTED) {
                log("session: link lost"); phone.linkLost(t); dash.disconnect()
            }
            retryAt = t + 1000 // Pillion polls for the accessory about once a second
        } else if (phone.state == PhoneState.DISCONNECTED && t >= retryAt) {
            if (sessions > 0) reconnects++
            sessions++
            log("session: connecting (#$sessions)")
            link.toDash.clear(); link.toPhone.clear()
            phone.begin(t); dash.connect(t)
        }
        val wasActive = phone.state != PhoneState.DISCONNECTED
        // Bytes phone → dash.
        for (b in link.toDash.receive(t)) dash.receive(b, t)
        dash.tick(t)
        // Bytes dash → phone.
        for (b in dash.poll(t)) if (link.connected) link.toPhone.send(b, t)
        for (b in link.toPhone.receive(t)) phone.onBytes(b, t)
        phone.step(t)
        if (wasActive && phone.state == PhoneState.DISCONNECTED) {
            // The phone declared the session dead (watchdog): tear down, back off, retry.
            log("session: ended (${phone.deadReason}) — retrying in ${retryMs} ms")
            dash.disconnect(); retryAt = t + retryMs
        }
    }

    fun stats(nowMs: Long) = PipelineStats(
        renderFps = renderMeter.rate(nowMs),
        encodeFps = phone.encodeMeter.rate(nowMs),
        sentFps = phone.sentMeter.rate(nowMs),
        displayedFps = displayMeter.rate(nowMs),
        encodeMs = phone.encodeMs.value,
        jpegBytes = phone.lastJpegBytes,
        bandwidthBps = phone.bytesMeter.rate(nowMs),
        ackLatencyMs = phone.ackMs.value,
        queueDelayMs = link.toDash.queueDelayMs(nowMs),
        droppedFrames = phone.droppedFrames,
        lostFrames = link.toDash.lost + link.toPhone.lost,
        crcFailures = dash.crcFailures,
        quality = phone.quality,
        detail = phone.detail,
        phoneState = phone.state.name,
        dashState = dash.state.name + if (dash.errorReason.isNotEmpty()) " (${dash.errorReason})" else "",
        reconnects = reconnects,
        linkProfile = link.profile.name,
    )
}
