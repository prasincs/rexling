package dev.shulhi.rex.metrics

import android.os.Build
import android.os.Trace
import java.util.concurrent.atomic.AtomicReference

/**
 * Typing and output latency without looking at terminal content.
 *
 * Input: a key or paste sent at t0 is attached to the next terminal update that is queued for
 * display; when the frame drawing that update commits, t_commit - t0 is "input to next paint".
 * Output: for each presented frame, decode / queue / draw / total, measured from the oldest update
 * coalesced into it. All main-thread except [decoded] (poll thread) and [frameCommitted] (frame thread).
 *
 * Each input is also a Perfetto async slice "Rexling.keystroke" from the key handler to the frame
 * that shows the response (only while tracing; idea and send stage from shulhi/rexling#5).
 */
internal object LatencyProbe {
    private const val CAPACITY=8
    private const val UNMATCHED_NS=2_000_000_000L
    private const val QUIET_NS=100_000_000L

    /** A fixed-size set of sent inputs (time + kind + quiet flag + trace cookie), oldest first. */
    private class Inputs {
        val times=LongArray(CAPACITY)
        val flags=IntArray(CAPACITY)
        val cookies=IntArray(CAPACITY)
        var size=0
        fun add(time: Long, flag: Int, cookie: Int) {
            if(size==CAPACITY) {unmatched(1)}
            times[size]=time;flags[size]=flag;cookies[size]=cookie;size++
        }
        fun dropFirst(n: Int) {
            for(i in n until size) {times[i-n]=times[i];flags[i-n]=flags[i];cookies[i-n]=cookies[i]}
            size-=n
        }
        /** The first [n] inputs will never be matched to a frame. */
        fun unmatched(n: Int) {
            for(i in 0 until n) endTrace(cookies[i])
            dropFirst(n);Catalog.inputEchoUnmatched.add(n.toLong())
        }
        /** Moves inputs sent before [time] into [target]. */
        fun moveBefore(time: Long, target: Inputs) {
            var n=0
            while(n<size && times[n]<time) {target.add(times[n],flags[n],cookies[n]);n++}
            if(n>0) dropFirst(n)
        }
        fun expire(now: Long) {
            var n=0
            while(n<size && now-times[n]>UNMATCHED_NS) n++
            if(n>0) unmatched(n)
        }
        fun copy()=Inputs().also {c-> System.arraycopy(times,0,c.times,0,size);System.arraycopy(flags,0,c.flags,0,size)
            System.arraycopy(cookies,0,c.cookies,0,size);c.size=size}
        fun clear() {size=0}
    }

    private var nextCookie=0
    private fun beginTrace(): Int {
        if(Build.VERSION.SDK_INT<29 || !Trace.isEnabled()) return 0
        val cookie=++nextCookie and 0x7fffffff
        Trace.beginAsyncSection("Rexling.keystroke", cookie)
        return cookie
    }
    private fun endTrace(cookie: Int) {if(cookie!=0 && Build.VERSION.SDK_INT>=29) Trace.endAsyncSection("Rexling.keystroke", cookie)}

    private class Pending(val received: Long, val inputs: Inputs, val route: Route) {@Volatile var drawEnd=0L}

    private val sent=Inputs()
    private val queued=Inputs()
    private var queuedReceived=0L
    private var queuedRoute=Route.UNKNOWN
    private var drawPending: Pending?=null
    private val commitSlot=AtomicReference<Pending?>(null)
    @Volatile private var lastUpdate=0L

    private val outputAttrs=Array(LatencyPhase.entries.size) {p-> Array(Route.entries.size) {r->
        Attrs.of {put(Keys.LATENCY_PHASE, LatencyPhase.entries[p]);put(Keys.ROUTE, Route.entries[r])}}}
    // [screen][route][flags]: flags bit 0 = paste, bit 1 = quiet.
    private val echoAttrs=Array(Screen.entries.size) {s-> Array(Route.entries.size) {r-> Array(4) {f->
        Attrs.of {
            put(Keys.SCREEN, Screen.entries[s]);put(Keys.ROUTE, Route.entries[r])
            put(Keys.INPUT_KIND, if((f and 1)!=0) InputKind.PASTE else InputKind.KEY);put(Keys.INPUT_QUIET, (f and 2)!=0)
        }}}}

    private val sendAttrs=InputKind.entries.map {k-> Attrs.of {put(Keys.INPUT_KIND, k)}}

    private fun ms(ns: Long)=(ns/1_000_000).coerceAtLeast(0)

    /**
     * An input entered the key handler at [started] (System.nanoTime) and the native layer has
     * accepted it now. Echo latency counts from [started], so it includes the send stage.
     */
    fun input(kind: InputKind, started: Long=System.nanoTime()) {
        val now=System.nanoTime()
        sent.expire(now)
        val quiet=started-lastUpdate>QUIET_NS
        Catalog.inputSendDuration.record(ms(now-started), sendAttrs[kind.ordinal])
        sent.add(started, (if(kind==InputKind.PASTE) 1 else 0) or (if(quiet) 2 else 0), beginTrace())
        (if(kind==InputKind.PASTE) Catalog.inputPastes else Catalog.inputKeys).add()
    }

    /** Poll thread: an update arrived at [received] and took [decodeNs] to decode. */
    fun decoded(received: Long, decodeNs: Long, route: Route) {
        lastUpdate=received
        Catalog.outputUpdates.add()
        Catalog.outputLatency.record(ms(decodeNs), outputAttrs[LatencyPhase.DECODE.ordinal][route.ordinal])
    }

    /** An update received at [received] was offered for display. */
    fun queued(received: Long, route: Route) {
        if(queuedReceived==0L || received<queuedReceived) queuedReceived=received
        queuedRoute=route
        sent.expire(System.nanoTime())
        sent.moveBefore(received, queued)
        FrameStats.want()
    }

    /** The queued update was handed to the terminal view; [shown] is false when it was skipped. */
    fun presented(shown: Boolean) {
        val received=queuedReceived
        queuedReceived=0L
        if(received==0L) return
        if(!shown) {queued.unmatched(queued.size);return}
        Catalog.outputFramesPresented.add()
        Catalog.outputLatency.record(ms(System.nanoTime()-received), outputAttrs[LatencyPhase.QUEUE.ordinal][queuedRoute.ordinal])
        drawPending?.let {it.inputs.unmatched(it.inputs.size)}
        drawPending=Pending(received, queued.copy(), queuedRoute)
        queued.clear()
    }

    /** TerminalView.onDraw finished; the next committed frame carries the presented update. */
    fun drawn(start: Long, end: Long) {
        val pending=drawPending ?: return
        drawPending=null
        Catalog.outputLatency.record(ms(end-start), outputAttrs[LatencyPhase.DRAW.ordinal][pending.route.ordinal])
        pending.drawEnd=end
        commitSlot.getAndSet(pending)?.let {it.inputs.unmatched(it.inputs.size)}
    }

    /** Frame thread: a frame finished at [commit] (nanoTime base). */
    fun frameCommitted(commit: Long) {
        val pending=commitSlot.get() ?: return
        if(commit<pending.drawEnd || !commitSlot.compareAndSet(pending, null)) return
        Catalog.outputLatency.record(ms(commit-pending.drawEnd), outputAttrs[LatencyPhase.PRESENT.ordinal][pending.route.ordinal])
        Catalog.outputLatency.record(ms(commit-pending.received), outputAttrs[LatencyPhase.TOTAL.ordinal][pending.route.ordinal])
        val screen=Metrics.screen.ordinal
        val inputs=pending.inputs
        for(i in 0 until inputs.size) {
            Catalog.inputEchoLatency.record(ms(commit-inputs.times[i]), echoAttrs[screen][pending.route.ordinal][inputs.flags[i]])
            endTrace(inputs.cookies[i])
        }
    }
}
