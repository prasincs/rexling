package dev.shulhi.rex.metrics

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Log
import android.view.Display
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Serializes records to Android/data/<package>/files/rexstats/metrics.jsonl on one MIN-priority
 * thread. Rotates at 512 KiB to metrics.1..3.jsonl (2 MiB cap); each new file starts with a
 * resource line. The only place in the metrics package that touches JSON or the disk.
 */
internal object MetricsWriter {
    private const val TAG="RexStats"
    private const val SCHEMA=1
    private const val SCHEMA_MINOR=0
    private const val ROTATE_BYTES=512*1024L
    private const val KEEP_FILES=3
    private const val CHECKPOINT="session.partial.jsonl"
    private val executor=Executors.newSingleThreadScheduledExecutor {Thread(it,"rex-stats").apply {isDaemon=true;priority=Thread.MIN_PRIORITY}}

    // Writer-thread state.
    private var dir: File?=null
    private var resource: Map<String, Any> =emptyMap()
    private var resourceWritten=false
    private var seq=0L
    private var checkpoint: ScheduledFuture<*>?=null
    private var eventFlush: ScheduledFuture<*>?=null

    fun init(app: Context) {
        executor.execute {
            runCatching {
                val target=File(app.getExternalFilesDir(null) ?: app.filesDir,"rexstats").also {it.mkdirs()}
                dir=target
                resource=buildResource(app)
                recoverCheckpoint(target)
                cleanLegacy(target)
                previousExit(app)
            }.onFailure {Log.w(TAG,"metrics init failed: ${it.javaClass.simpleName}")}
        }
    }

    /** Events emitted outside a foreground session are written a few seconds later. */
    fun scheduleEventFlush() {
        executor.execute {
            if(eventFlush?.isDone==false) return@execute
            eventFlush=executor.schedule(Runnable {writeLines(eventLines(Metrics.drainEvents()))},5,TimeUnit.SECONDS)
        }
    }

    fun startCheckpoints() {
        executor.execute {
            if(checkpoint?.isDone==false) return@execute
            checkpoint=executor.scheduleWithFixedDelay(Runnable {writeCheckpoint()},60,60,TimeUnit.SECONDS)
        }
    }

    fun stopCheckpoints() {executor.execute {checkpoint?.cancel(false);checkpoint=null}}

    fun flush(closed: ClosedSession) {
        executor.execute {
            val records=eventLines(Metrics.drainEvents())+sessionLines(closed)
            writeLines(records)
            dir?.let {File(it,CHECKPOINT).delete()}
        }
    }

    // ---- Records ----

    private fun envelope(rt: String, name: String, t: Long, up: Long, sess: String?, assignSeq: Boolean=true): LinkedHashMap<String, Any> {
        val map=LinkedHashMap<String, Any>()
        map["v"]=SCHEMA;map["rt"]=rt;map["name"]=name;map["t"]=t;map["up"]=up
        map["seq"]=if(assignSeq) seq++ else -1L
        map["proc"]=Metrics.procId
        if(sess!=null) map["sess"]=sess
        return map
    }

    private fun attrsMap(attrs: Attrs): Map<String, Any> = attrs.entries.associate {it.first.name to it.second}

    private fun eventLines(events: List<EventRecord>, assignSeq: Boolean=true) = events.map {e->
        envelope("event", e.def.name, e.t, e.up, e.sess, assignSeq).apply {
            put("a", attrsMap(e.attrs))
            if(e.measures.isNotEmpty()) put("m", e.measures)
            if(e.local.isNotEmpty()) put("l", e.local)
        }
    }

    private fun sessionLines(closed: ClosedSession, assignSeq: Boolean=true): List<Map<String, Any>> {
        val s=closed.session
        val lines=ArrayList<Map<String, Any>>()
        val counters=LinkedHashMap<String, Long>()
        Catalog.counters.forEach {c-> s.counters.get(c.index).takeIf {it!=0L}?.let {counters[c.name]=it}}
        lines+=envelope("session","rex.session",closed.t,closed.up,s.id,assignSeq).apply {
            put("a", mapOf(Keys.SESSION_END.name to closed.end.wire, Keys.SESSION_INDEX.name to s.index, Keys.SESSION_PARTIAL.name to closed.partial))
            put("d", closed.durations)
            put("c", counters)
        }
        for((histogram,series) in s.histograms) for((attrs,data) in series) {
            val snap=data.snapshot()
            if(snap.n==0L) continue
            lines+=envelope("hist",histogram.name,closed.t,closed.up,s.id,assignSeq).apply {
                put("unit", histogram.unit.ucum);put("layout", histogram.layout.id);put("a", attrsMap(attrs))
                put("n", snap.n);put("sum", snap.sum);put("min", snap.min);put("max", snap.max);put("b", snap.buckets)
            }
        }
        return lines
    }

    // ---- Files ----

    private fun writeLines(records: List<Map<String, Any>>) {
        if(records.isEmpty()) return
        val target=dir ?: return
        runCatching {
            val file=File(target,"metrics.jsonl")
            if(file.length()>ROTATE_BYTES) {rotate(target);resourceWritten=false}
            val text=StringBuilder()
            if(!resourceWritten || file.length()==0L) {
                text.append(JSONObject(envelope("resource","rex.resource",System.currentTimeMillis(),Metrics.up(),null)+mapOf("res" to resource)).toString()).append('\n')
                resourceWritten=true
            }
            records.forEach {text.append(JSONObject(it).toString()).append('\n')}
            append(file,text.toString())
            if(dev.shulhi.rex.BuildConfig.DEBUG) text.lineSequence().filter {it.isNotEmpty()}.forEach {Log.i(TAG,it)}
        }.onFailure {Log.w(TAG,"metrics write failed: ${it.javaClass.simpleName}")}
        val exporters=Metrics.activeExporters
        if(exporters.isNotEmpty()) {
            val public=records.map {r-> r.filterKeys {it!="l"}}
            exporters.forEach {runCatching {it.export(public)}}
        }
    }

    private fun append(file: File, text: String) {
        FileOutputStream(file,true).use {out-> out.write(text.toByteArray(Charsets.UTF_8));out.fd.sync()}
    }

    private fun rotate(target: File) {
        File(target,"metrics.$KEEP_FILES.jsonl").delete()
        for(i in KEEP_FILES-1 downTo 1) File(target,"metrics.$i.jsonl").takeIf {it.exists()}?.renameTo(File(target,"metrics.${i+1}.jsonl"))
        File(target,"metrics.jsonl").renameTo(File(target,"metrics.1.jsonl"))
    }

    /** Rewrites the checkpoint (temp file + rename) so a killed process still leaves its session behind. */
    private fun writeCheckpoint() {
        val target=dir ?: return
        val closed=Metrics.checkpointSnapshot() ?: return
        runCatching {
            val lines=eventLines(Metrics.peekEvents(),false)+sessionLines(closed,false)
            val text=StringBuilder()
            text.append(JSONObject(envelope("resource","rex.resource",closed.t,closed.up,null,false)+mapOf("res" to resource)).toString()).append('\n')
            lines.forEach {text.append(JSONObject(it).toString()).append('\n')}
            val temp=File(target,"$CHECKPOINT.tmp")
            temp.writeText(text.toString())
            temp.renameTo(File(target,CHECKPOINT))
        }
    }

    private fun recoverCheckpoint(target: File) {
        val file=File(target,CHECKPOINT)
        if(!file.exists()) return
        runCatching {
            val text=file.readText()
            val out=File(target,"metrics.jsonl")
            if(out.length()>ROTATE_BYTES) rotate(target)
            if(text.isNotBlank()) append(out,if(text.endsWith("\n")) text else text+"\n")
        }
        file.delete()
    }

    private fun cleanLegacy(target: File) {
        val cutoff=System.currentTimeMillis()-30L*24*3600*1000
        listOf("stats.jsonl","stats.1.jsonl").map {File(target,it)}.filter {it.exists() && it.lastModified()<cutoff}.forEach {it.delete()}
    }

    // ---- Resource ----

    private val versionPattern=Regex("[0-9A-Za-z.+-]{1,24}")
    private val buildPattern=Regex("[0-9a-f]{1,10}")

    private fun buildResource(app: Context): Map<String, Any> {
        val pm=app.packageManager
        val version=runCatching {pm.getPackageInfo(app.packageName,0).versionName}.getOrNull().orEmpty()
        val build=dev.shulhi.rex.BuildConfig.GIT_REVISION.take(10).lowercase()
        val am=app.getSystemService(ActivityManager::class.java)
        val memory=ActivityManager.MemoryInfo().also {am.getMemoryInfo(it)}
        val gib=Math.ceil(memory.totalMem/1073741824.0).toInt()
        val refresh=runCatching {app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).refreshRate}.getOrDefault(0f)
        val map=LinkedHashMap<String, Any>()
        map["service.name"]="rexling-android"
        map["service.version"]=if(versionPattern.matches(version)) version else "invalid"
        map["rex.build"]=if(buildPattern.matches(build)) build else "invalid"
        map["rex.build.type"]=when(dev.shulhi.rex.BuildConfig.BUILD_TYPE) {"debug"->"debug";"benchmark"->"benchmark";else->"release"}
        map["rex.schema.minor"]=SCHEMA_MINOR
        map["rex.semconv"]="1.3x"
        map["os.name"]="android"
        map["android.os.api_level"]=Build.VERSION.SDK_INT
        map["rex.device.form"]=formFactor(app)
        map["rex.device.abi"]=when(Build.SUPPORTED_ABIS.firstOrNull()) {"arm64-v8a"->"arm64-v8a";"armeabi-v7a"->"armeabi-v7a";"x86_64"->"x86_64";"x86"->"x86";else->"other"}
        map["rex.device.ram_class"]=when {gib<=3->"le3";gib<=4->"4";gib<=6->"6";gib<=8->"8";gib<=12->"12";else->"ge16"}
        map["rex.device.cores"]=Runtime.getRuntime().availableProcessors().coerceIn(1,64)
        map["rex.device.refresh_hz"]=when(Math.round(refresh)) {60->"60";90->"90";120->"120";144->"144";else->"other"}
        map["rex.device.low_ram"]=am.isLowRamDevice
        return map
    }

    private fun formFactor(app: Context): String {
        val pm=app.packageManager
        return when {
            pm.hasSystemFeature("org.chromium.arc") || pm.hasSystemFeature("org.chromium.arc.device_management") -> "chromebook"
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) -> "tv"
            pm.hasSystemFeature("android.hardware.sensor.hinge_angle") -> "foldable"
            app.resources.configuration.smallestScreenWidthDp>=600 &&
                app.resources.configuration.smallestScreenWidthDp!=Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED -> "tablet"
            else -> "phone"
        }
    }

    // ---- Previous process exit ----

    private fun previousExit(app: Context) {
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R) previousExitApi30(app)
        else Catalog.processExit.emit(Attrs.of {put(Keys.EXIT_REASON, ExitReason.UNAVAILABLE)})
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun previousExitApi30(app: Context) {
        val am=app.getSystemService(ActivityManager::class.java)
        val info=runCatching {am.getHistoricalProcessExitReasons(app.packageName,0,1).firstOrNull()}.getOrNull()
        runCatching {am.setProcessStateSummary(Metrics.procBytes)}
        if(info==null) {
            Catalog.processExit.emit(Attrs.of {put(Keys.EXIT_REASON, ExitReason.UNAVAILABLE)})
            return
        }
        val age=((System.currentTimeMillis()-info.timestamp)/1000).coerceAtLeast(0)
        // The dead process's id, linking its exit to its own records in this file. LOCAL; the description is never read.
        val previous=info.processStateSummary?.takeIf {it.size==8}?.let(Metrics::hex)
        Catalog.processExit.emit(Attrs.of {put(Keys.EXIT_REASON, ExitReason.of(info.reason));put(Keys.EXIT_IMPORTANCE, ExitImportance.of(info.importance))},
            mapOf("age" to age), previous?.let {mapOf(LocalField.PREV_PROC to it)} ?: emptyMap())
    }
}
