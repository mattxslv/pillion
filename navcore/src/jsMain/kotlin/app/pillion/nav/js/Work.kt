package app.pillion.nav.js

import kotlin.js.Date

/**
 * Destination-search work queue (perf round 2026-12-27). Search runs in the same JavaScriptCore context, on the same
 * serial queue, as the 6 fps dash renderer (no JIT for an app's JSContext): one long synchronous call stalls the
 * dash. Heavy search work is queued here as [Job]s and run a slice at a time from the frame loop ([pump] from
 * PhoneNav.frame) and at the end of the script's other entry points ([pumpSoon]: submitRequest, network callbacks),
 * each slice within a time budget. The same pattern as PhoneNav.stepPendingMap.
 *
 * Determinism: jobs run strictly in submission order, and a job only loads data / computes the same thing whenever
 * it runs; the results never depend on how the work was sliced (cache warm-ups never change a result).
 */
object Work {
    /** A piece of work done in steps: [step] does a little and returns true when finished. */
    fun interface Job { fun step(): Boolean }

    private class Entry(val job: Job, val alive: () -> Boolean, val then: () -> Unit, val alone: Boolean = false)
    private val ALWAYS: () -> Boolean = { true }
    private val queue = ArrayList<Entry>()
    private var pumping = false
    private var lastFrame = 0.0

    /**
     * Budget per dash frame (ms of script time on top of the frame itself), and when no frame came for a while. A
     * step is only started when the previous step's time still fits in the budget, so a slice stays near it.
     */
    const val FRAME_BUDGET_MS = 40.0
    const val IDLE_BUDGET_MS = 600.0

    val busy: Boolean get() = queue.isNotEmpty()

    /**
     * Run [job] to completion (a step at a time, in order with the rest of the queue), then [then]. Once [alive] is
     * false (the request was replaced or cancelled) the job and [then] are dropped.
     */
    fun submit(job: Job, alive: () -> Boolean = ALWAYS, then: () -> Unit) { queue += Entry(job, alive, then); schedule() }

    /** Run [fn] later, as its own slice (after the work queued before it); dropped once [alive] is false. */
    fun later(alive: () -> Boolean = ALWAYS, fn: () -> Unit) { queue += Entry(DONE, alive, fn); schedule() }

    // Host timer (an app build with NavHost.later(ms, cb), see docs/PERF_CHECKLIST.md): slices also run between dash
    // frames, so the search finishes sooner. Without it (current app, node tools) only frames / callbacks pump.
    /** Like [later] for a heavy piece of work (~a frame's budget by itself): it starts a slice of its own (unless the
     *  current slice has used under 15 ms). */
    fun laterAlone(alive: () -> Boolean = ALWAYS, fn: () -> Unit) { queue += Entry(DONE, alive, fn, alone = true); schedule() }

    private var scheduled = false
    private fun schedule() {
        if (scheduled || queue.isEmpty()) return
        val host: dynamic = NavHost
        if (js("typeof host.later") != "function") return
        scheduled = true
        host.later(15) { scheduled = false; pump(FRAME_BUDGET_MS); schedule() }
    }

    private val DONE = Job { true }

    /** From the frame loop: run queued work for this frame's budget (bigger when the dash isn't drawing). */
    fun frame(nowMs: Double) {
        val idle = nowMs - lastFrame > 700
        lastFrame = nowMs
        if (queue.isNotEmpty()) pump(if (idle) IDLE_BUDGET_MS else FRAME_BUDGET_MS)
    }

    /** At the end of an entry point (request submitted, network answer): start the queued work now, briefly. */
    fun pumpSoon() { if (queue.isNotEmpty()) pump(FRAME_BUDGET_MS) }

    /** Run queued jobs for about [budgetMs]: whole steps, so a slice may overrun by one step. */
    fun pump(budgetMs: Double) {
        if (pumping) return
        pumping = true
        try {
            val end = Date.now() + budgetMs
            var last = 0.0
            val start = Date.now()
            while (queue.isNotEmpty()) {
                val e = queue[0]
                if (!e.alive()) { queue.removeAt(0); continue }
                val t0 = Date.now()
                if (t0 + last >= end) break
                // A heavy item starts its own slice unless this one has hardly begun (JIT: everything is quick).
                if (e.alone && t0 - start > 15) break

                val done = try { e.job.step() } catch (t: Throwable) { NavHost.log("nav: search work failed: ${t.message}"); true }
                if (done) {
                    queue.removeAt(0)
                    try { e.then() } catch (t: Throwable) { NavHost.log("nav: search work failed: ${t.message}") }
                }
                last = Date.now() - t0
            }
        } finally { pumping = false }
    }

    /** Jobs run one after the other as one job. */
    fun seq(jobs: List<Job>): Job {
        var i = 0
        return Job {
            if (i < jobs.size && jobs[i].step()) i++
            i >= jobs.size
        }
    }
}
