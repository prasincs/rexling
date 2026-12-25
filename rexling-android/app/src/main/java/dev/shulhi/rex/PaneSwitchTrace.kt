package dev.shulhi.rex

import android.os.SystemClock
import android.util.Log

/**
 * Diagnostics for pane switching (logcat -s RexPane): milliseconds from the click (the pointer-down
 * event's own time, so dispatch delay counts) to the focus border drawn, Rex confirming the switch,
 * and the pane's first live frame. Durations only.
 */
internal object PaneSwitchTrace {
    @Volatile var pressUptimeMs=0L
    private var start=0L
    private var block=""
    private var bordered=false
    private var confirmed=false
    // The connection that made the switch: every server has its own engine and request numbering,
    // and only this one's requests and milestones belong to the switch.
    private var owner: Any?=null
    private var navigation=0L
    private var marksLogged=0
    private fun log(what: String) {Log.i("RexPane","$what ${SystemClock.uptimeMillis()-start} ms after click")}
    fun select(connection: Any,id: String,navigationId: Long) {
        val now=SystemClock.uptimeMillis()
        start=pressUptimeMs.takeIf {now-it in 0..1000} ?: now
        block=id;bordered=false;confirmed=false
        owner=connection;navigation=navigationId;marksLogged=0
        log("select")
    }
    fun border(id: String) {if(id==block && !bordered) {bordered=true;log("border")}}
    fun confirmed(id: String) {if(start!=0L && id==block && !confirmed) {confirmed=true;log("confirmed")}}
    fun frame(id: String) {if(start!=0L && id==block && confirmed) {log("first-frame");block=""}}
    private val lastRpc=java.util.WeakHashMap<Any,Long>()
    /**
     * The switching connection's control round trips that completed since its last state, while
     * the switch is recent (3 s): when each was sent and answered, from the click, so a switch's
     * time splits into network waits and app work. Then the engine's milestones for this switch.
     */
    fun rpc(connection: Any,timings: List<RpcTiming>,marks: SwitchMarks) {
        val recent=connection===owner && start!=0L && SystemClock.uptimeMillis()-start<=3000
        val newest=timings.lastOrNull()?.serial
        if(newest!=null) {
            val last=lastRpc[connection]?.takeIf {it<=newest} ?: 0L // a new engine restarts the numbering
            if(recent) for(t in timings) if(t.serial>last) {
                val sent=t.sent-start
                Log.i("RexPane","rpc ${t.method} ${t.ms} ms, sent $sent done ${sent+t.ms} seen ${SystemClock.uptimeMillis()-start} ms after click")
            }
            lastRpc[connection]=newest
        }
        if(recent && marks.navigation==navigation) {
            for(i in marksLogged until marks.marks.size) {
                val (phase,at)=marks.marks[i]
                Log.i("RexPane","engine $phase ${at-start} ms after click")
            }
            marksLogged=maxOf(marksLogged,marks.marks.size)
        }
    }
}
