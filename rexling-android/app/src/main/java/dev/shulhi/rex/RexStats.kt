package dev.shulhi.rex

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Local-only startup and connection stats, for diagnosing slow starts and reconnects during normal
 * use. One JSON line per event, appended to Android/data/<package>/files/rexstats/stats.jsonl
 * (readable with `adb pull`, no root) and echoed to logcat under the tag RexStats.
 *
 * Only durations, enums and counts: no hostnames, addresses, keys, account names or terminal content.
 * Nothing is uploaded. The file rotates at 512 KiB, keeping one previous file (about 1 MiB in total).
 */
internal object RexStats {
    private const val TAG="RexStats"
    private const val ROTATE_BYTES=512*1024L
    @Volatile private var dir: File?=null
    @Volatile private var context: Context?=null
    private val writer=Executors.newSingleThreadExecutor {Thread(it,"rex-stats").apply {isDaemon=true;priority=Thread.MIN_PRIORITY}}

    fun init(app: Context) {
        context=app.applicationContext
        dir=File(app.getExternalFilesDir(null) ?: app.filesDir,"rexstats")
    }

    /** Device and app state at the moment of an event: did Doze, screen-off or backgrounding play a part? */
    fun device(): JSONObject {
        val json=JSONObject()
        val app=context ?: return json
        runCatching {
            val power=app.getSystemService(PowerManager::class.java)
            json.put("interactive",power.isInteractive).put("doze",power.isDeviceIdleMode).put("power_save",power.isPowerSaveMode)
            val info=ActivityManager.RunningAppProcessInfo().also {ActivityManager.getMyMemoryState(it)}
            json.put("foreground",info.importance<=ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
        }
        return json
    }

    fun record(kind: String,fields: JSONObject) {
        val line=fields.put("kind",kind).put("t",System.currentTimeMillis())
            .put("build",BuildConfig.GIT_REVISION.take(10)).toString()
        Log.i(TAG,line)
        val target=dir ?: return
        writer.execute {
            runCatching {
                target.mkdirs()
                val file=File(target,"stats.jsonl")
                if(file.length()>ROTATE_BYTES) file.renameTo(File(target,"stats.1.jsonl"))
                file.appendText(line+"\n")
            }
        }
    }

    /** "first_after_update" for the first launch of a new build, otherwise "cold" (a new process). */
    fun launchType(): String {
        val app=context ?: return "cold"
        val preferences=app.getSharedPreferences("rexstats",0)
        val build=BuildConfig.GIT_REVISION
        if(preferences.getString("build","")==build) return "cold"
        preferences.edit().putString("build",build).apply()
        return "first_after_update"
    }

    /** Coarse failure class from an error message, so the message itself (which may name a host) is never stored. */
    fun errorClass(message: String): String {
        val m=message.lowercase()
        return when {
            m.isBlank() -> "none"
            "timeout" in m || "timed out" in m || "deadline" in m -> "timeout"
            "refused" in m -> "refused"
            "no such host" in m || "resolve" in m || "dns" in m -> "dns"
            "unreachable" in m || "no route" in m -> "unreachable"
            "tailscale" in m || "nostate" in m -> "tailscale"
            "auth" in m || "permission" in m || "denied" in m || "key" in m -> "auth"
            "tls" in m || "certificate" in m || "x509" in m -> "tls"
            "reset" in m || "broken pipe" in m || "eof" in m || "closed" in m -> "dropped"
            else -> "other"
        }
    }
}
