package dev.shulhi.rex

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.NetworkInterface
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class BuiltInTailnetState {
    STARTING, READY, CONTROL_UNREACHABLE, SIGN_IN_REQUIRED, STOPPED
}

internal data class TailnetConnection(val id: String,val label: String,val hosts: Int,val ready: Boolean)

internal fun builtInTailnetState(backend: String, health: List<String>, hasSignInUrl: Boolean): BuiltInTailnetState = when {
    backend == "Running" -> BuiltInTailnetState.READY
    health.any { warning ->
        val detail = warning.lowercase()
        ("last login error" in detail || "control server" in detail) &&
            ("deadline exceeded" in detail || "timed out" in detail || "timeout" in detail ||
                "connection refused" in detail || "network is unreachable" in detail)
    } -> BuiltInTailnetState.CONTROL_UNREACHABLE
    backend == "NeedsMachineAuth" || backend == "NeedsLogin" && hasSignInUrl -> BuiltInTailnetState.SIGN_IN_REQUIRED
    backend == "Stopped" -> BuiltInTailnetState.STOPPED
    else -> BuiltInTailnetState.STARTING
}

internal fun builtInTailnetState(status: JSONObject): BuiltInTailnetState {
    val tailnet = status.optJSONObject("tailscale")
    val health = tailnet?.optJSONArray("Health")
    return builtInTailnetState(
        tailnet?.optString("BackendState").orEmpty(),
        List(health?.length() ?: 0) { health?.optString(it).orEmpty() },
        tailnet?.optString("AuthURL").orEmpty().isNotBlank(),
    )
}

class RexApplication: Application() {
    override fun onCreate() {
        super.onCreate()
        StartupTrace.mark("Application.onCreate")
        dev.shulhi.rex.metrics.Metrics.init(this)
        StartupTrace.watchMainThread()
        // Start loading librex_android (Rust + Go, ~30 MB) right away, so the main thread doesn't wait for it later.
        Thread({runCatching {NativeBridge.preload()}},"rex-native-preload").start()
        // Warm the terminal font cache in parallel; TerminalView would otherwise load it on the main thread.
        Thread({StartupTrace.section("preload terminal fonts") {runCatching {TerminalFonts.preload(this)}}},"rex-font-preload").start()
        // The program-tile catalog is a 2 MB JSON asset; parse it here instead of during first composition.
        Thread({android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);StartupTrace.section("preload program tiles") {runCatching {ProgramTilePicture.preload(assets)}}},"rex-tile-preload").start()
        StartupTrace.section("PortForwards.initialize") {PortForwards.initialize(this)}
        StartupTrace.section("NetworkSettings.initialize") {NetworkSettings.initialize(this)}
    }
}

/** Keys are encrypted individually with an app-only, non-exportable Android Keystore key. */
internal object NetworkSettings {
    private lateinit var context: Application
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val mutex=Mutex()
    /** Completes once the saved network configuration is installed in the native module. */
    private val ready=CompletableDeferred<Unit>()
    val isReady get()=ready.isCompleted
    suspend fun awaitReady()=ready.await()
    val status=MutableStateFlow(JSONObject())
    val revision=MutableStateFlow(0L)
    /** Counts transitions of built-in Tailscale to Running, so waiting connections can retry at once. */
    val tailscaleUp=MutableStateFlow(0L)
    val routeChanges=MutableSharedFlow<String>(extraBufferCapacity=16)
    val sshKeys=MutableStateFlow<List<SshKeyInfo>>(emptyList())
    private val serverChecks=Dispatchers.IO.limitedParallelism(2)
    val sshKeyBindings=MutableStateFlow<Map<String,String>>(emptyMap())
    private val preferences get()=context.getSharedPreferences("network",Context.MODE_PRIVATE)
    val builtIn get()=preferences.getBoolean("built_in",false)
    fun route(endpoint: String)=ServerNetworkRoute.decode(JSONObject(preferences.getString("routes","{}")!!).optString(endpoint))
    private fun tailnetRoutes()=JSONObject(preferences.getString("tailnet_routes","{}")!!)
    private fun tailnetProfiles()=JSONObject(preferences.getString("tailnets","{}")!!)
    fun tailnetProfile(endpoint: String)=tailnetRoutes().optString(endpoint)
    fun tailnetStatus(snapshot: JSONObject,profile: String): JSONObject =
        if(profile.isEmpty()) snapshot else snapshot.optJSONObject("tailnets")?.optJSONObject(profile) ?: JSONObject()
    fun tailnetEnabled(profile: String): Boolean =
        if(profile.isEmpty()) tailscaleEnabled else tailnetProfiles().optJSONObject(profile)?.let {!it.optBoolean("suspended")}==true
    fun tailnetControl(profile: String)=
        if(profile.isEmpty()) controlUrl else tailnetProfiles().optJSONObject(profile)?.optString("control_url").orEmpty()
    fun tailnetHostname(profile: String)=
        if(profile.isEmpty()) hostname else tailnetProfiles().optJSONObject(profile)?.optString("hostname").orEmpty()
    fun tailnetConnections(snapshot: JSONObject): List<TailnetConnection> {
        val profiles=tailnetProfiles()
        val bindings=tailnetRoutes()
        val routes=JSONObject(preferences.getString("routes","{}")!!)
        val attached=routes.keys().asSequence().filter {routes.optString(it)=="builtin"}
            .groupingBy {bindings.optString(it)}.eachCount()
        fun ready(id: String)=tailnetStatus(snapshot,id).optJSONObject("tailscale")?.optString("BackendState")=="Running"
        return buildList {
            if(tailscaleEnabled || preferences.getBoolean("tailscale_prepared",false) || (attached[""] ?: 0)>0) {
                add(TailnetConnection("","Existing Tailscale sign-in",attached[""] ?: 0,ready("")))
            }
            profiles.keys().asSequence().forEach {id->
                val details=tailnetStatus(snapshot,id).optJSONObject("tailscale")
                val name=details?.optJSONObject("CurrentTailnet")?.optString("Name").orEmpty()
                    .ifBlank {profiles.optJSONObject(id)?.optString("label").orEmpty()}
                    .ifBlank {"Tailscale connection"}
                add(TailnetConnection(id,name,attached[id] ?: 0,ready(id)))
            }
        }
    }
    val tailscaleEnabled get()=!preferences.getBoolean("tailscale_suspended",false) && (builtIn || preferences.getBoolean("tailscale_prepared",false) || JSONObject(preferences.getString("routes","{}")).let {routes->
        val scoped=tailnetRoutes()
        routes.keys().asSequence().any {routes.optString(it)=="builtin" && scoped.optString(it).isEmpty()}
    })
    val controlUrl get()=preferences.getString("control_url","").orEmpty()
    /** The built-in Tailscale device name; blank means the default, rexling-android. */
    val hostname get()=preferences.getString("tailscale_hostname","").orEmpty()
    private fun vaultKey(): SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply {load(null)}
        (store.getKey("rexling-ssh",null) as? SecretKey)?.let {return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("rexling-ssh",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun encrypt(text: String): String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply {init(Cipher.ENCRYPT_MODE,vaultKey())}
        return Base64.encodeToString(cipher.iv+cipher.doFinal(text.toByteArray()),Base64.NO_WRAP)
    }
    private fun decrypt(text: String): String {
        val bytes=Base64.decode(text,Base64.NO_WRAP)
        return String(Cipher.getInstance("AES/GCM/NoPadding").apply {init(Cipher.DECRYPT_MODE,vaultKey(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))}.doFinal(bytes.copyOfRange(12,bytes.size)))
    }
    suspend fun requestPair(invite: String)=withContext(Dispatchers.IO) {
        command("pair_start",JSONObject().put("endpoint",invite).put("name","Rexling · "+android.os.Build.MODEL))
    }
    suspend fun pairApproved(credential: JSONObject)=withContext(Dispatchers.IO) {
        command("pair_verify",JSONObject().put("credential",credential)).optBoolean("approved")
    }
    private fun pairedSecrets()=JSONObject(preferences.getString("paired_hosts","{}")!!)
    suspend fun storePair(endpoint: String,credential: JSONObject?)=withContext(Dispatchers.IO) {mutex.withLock {
        val hosts=pairedSecrets()
        if(credential==null) hosts.remove(endpoint) else {
            require(!hosts.has(endpoint)) {"This host is already paired"}
            hosts.put(endpoint,encrypt(credential.toString()))
        }
        check(preferences.edit().putString("paired_hosts",hosts.toString()).commit()) {"Could not save paired host"}
        configure(notify=false)?.let {error(it)}
    }}
    private fun keyLibrary()=SshKeyLibrary(preferences.getString("ssh_library",null))
    fun selectedKey(endpoint: String)=keyLibrary().selected(endpoint)
    suspend fun checkServer(endpoint: String,route: ServerNetworkRoute,keyId: String?,tailnet: String=tailnetProfile(endpoint)): ServerUrlCheck =
        withContext(serverChecks) {
            awaitReady()
            if(requiresLocalNetworkPermission(endpoint,route)) return@withContext ServerUrlCheck.LocalNetworkPermission
            val response=try {
                val key=keyId?.let {decrypt(keyLibrary().secret(it))}.orEmpty()
                JSONObject(NativeBridge.probeServer(endpoint,route==ServerNetworkRoute.BUILTIN,key,tailnet))
            } catch(error: Exception) {
                if(error is CancellationException) throw error
                return@withContext ServerUrlCheck.Error("Connection check failed")
            }
            val failure=response.optString("error")
            if(failure.isBlank()) ServerUrlCheck.Reachable(response.optString("version","")
                .takeUnless {response.isNull("version")}.orEmpty().filterNot {it.isISOControl()}.take(100))
            else serverCheckFailureState(failure)
        }

    fun hasKey(endpoint: String)=selectedKey(endpoint)!=null
    fun keyEndpoints(id: String)=keyLibrary().endpoints(id)
    private fun saveLibrary(library: SshKeyLibrary) {
        check(preferences.edit().putString("ssh_library",library.encode()).commit()) {"Could not save SSH keys"}
        sshKeys.value=library.list();sshKeyBindings.value=library.assigned()
    }
    private fun migrateKeys() {
        if(!preferences.contains("ssh_library")) {
            val library=SshKeyLibrary.migrate(JSONObject(preferences.getString("keys","{}")!!)) {encrypted->
                val info=command("import_key",JSONObject().put("key",decrypt(encrypted)))
                info.getString("fingerprint") to info.getString("kind")
            }
            check(preferences.edit().putString("ssh_library",library.encode()).remove("keys").commit()) {"Could not migrate SSH keys"}
        }
        val library=keyLibrary();sshKeys.value=library.list();sshKeyBindings.value=library.assigned()
    }
    private fun command(type: String,body: JSONObject=JSONObject()): JSONObject = JSONObject(NativeBridge.networkCommand(body.put("type",type).toString()))
    /** The app is back in the foreground (maybe after sleep): have built-in Tailscale re-check the network and re-STUN. */
    fun wake() {if(::context.isInitialized) scope.launch {runCatching {command("wake")}}}
    fun initialize(application: Context) {
        context=application.applicationContext as Application
        LocalNetworkPermission.refresh(context)
        if(!preferences.getBoolean("per_server_routes",false)) {
            val app=context.getSharedPreferences("rex",Context.MODE_PRIVATE)
            val endpoints=SavedServers.decode(app.getString("servers",null),app.getString("endpoint","").orEmpty()).map {it.endpoint}
            val routes=migratedServerRoutes(JSONObject(preferences.getString("routes","{}")!!),endpoints,builtIn)
            preferences.edit().putString("routes",routes.toString()).putBoolean("tailscale_prepared",tailscaleEnabled)
                .putBoolean("built_in",false).putBoolean("per_server_routes",true).commit()
        }
        // Loading the native library, reading interfaces, decrypting SSH keys and starting built-in
        // Tailscale are kept off the main thread so they don't delay the first frame. Connections wait
        // for [awaitReady], so configuration is still installed before any terminal or monitor connects,
        // and later changes queue behind the same mutex.
        scope.launch {
            try {
                mutex.withLock {
                    StartupTrace.section("network: migrateKeys") {migrateKeys()}
                    StartupTrace.section("network: interfaces") {interfaces()}
                    StartupTrace.section("network: configure") {configure(startup=true)}
                }
            } catch(error: Exception) {
                android.util.Log.w("RexNetwork","Network setup failed",error)
            } finally {
                ready.complete(Unit)
                StartupTrace.milestone("network setup ready")
            }
            val manager=context.getSystemService(android.net.ConnectivityManager::class.java)
            runCatching {manager.registerDefaultNetworkCallback(object: android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {scope.launch {interfaces()}}
                override fun onLost(network: android.net.Network) {scope.launch {interfaces()}}
                override fun onLinkPropertiesChanged(network: android.net.Network,properties: android.net.LinkProperties) {scope.launch {interfaces()}}
            })}
            val polling=android.os.SystemClock.uptimeMillis()
            var running=false
            // Upstream polls status only while the app is visible (less idle CPU for background
            // alerts). `running` outlives the pauses, so Tailscale coming up while hidden still
            // bumps tailscaleUp on the first poll after returning.
            BackgroundAlerts.foreground.collectLatest {visible ->
                if (visible) while(isActive) {
                    runCatching {
                        val asked=android.os.SystemClock.uptimeMillis()
                        status.value=command("status")
                        val backend=status.value.optJSONObject("tailscale")?.optString("BackendState")
                        if(backend!=null) StartupTrace.noteOnce("ts:$backend")
                        StartupTrace.note("ts_built_in",status.value.optBoolean("built_in"))
                        StartupTrace.early("status poll ${android.os.SystemClock.uptimeMillis()-asked} ms: built_in=${status.value.optBoolean("built_in")} backend=$backend enabled=$tailscaleEnabled error=${status.value.optString("error")}")
                        val now=backend=="Running"
                        if(now) StartupTrace.milestone("tailscale running")
                        if(now && !running) tailscaleUp.value=tailscaleUp.value+1
                        running=now
                    }
                    // For the first 20 s, until Tailscale reports Running, check often so connections that tried
                    // too early retry as soon as it's up. Not gated on tailscaleEnabled: that preference-derived
                    // flag can be false while the built-in node is still coming up (seen on a phone: Running was
                    // only noticed on the 1.5 s tick, delaying half the reconnects by ~1.4 s).
                    val starting=!running && android.os.SystemClock.uptimeMillis()-polling<20_000
                    delay(if(starting) 300 else 1500)
                }
            }
        }
    }

    // Runs on IO so the editor and saved-server connections use the same hostname check.
    suspend fun requiresLocalNetworkPermission(endpoint: String,route: ServerNetworkRoute): Boolean {
        if(endpoint.startsWith("pair://") || android.os.Build.VERSION.SDK_INT<37 || route!=ServerNetworkRoute.PHONE || LocalNetworkPermission.available(context)) return false
        return withContext(Dispatchers.IO) {isLocalNetworkServer(context,endpoint)}
    }
    private fun interfaces() {
        val list=JSONArray()
        runCatching {NetworkInterface.getNetworkInterfaces()?.toList()?.forEach {item->
            var flags=0
            if(item.isUp) flags=flags or 1
            if(item.interfaceAddresses.any {it.broadcast!=null}) flags=flags or 2
            if(item.isLoopback) flags=flags or 4
            if(item.isPointToPoint) flags=flags or 8
            if(item.supportsMulticast()) flags=flags or 16
            list.put(JSONObject().put("name",item.name).put("index",item.index).put("mtu",item.mtu).put("flags",flags)
                .put("addresses",JSONArray(item.interfaceAddresses.map {"${it.address.hostAddress?.substringBefore('%')}/${it.networkPrefixLength}"})))
        }}
        command("interfaces",JSONObject().put("interfaces",list))
    }
    /** [startup] installs the saved configuration; it is not a change, so connections are not retried. */
    private fun configure(notify: Boolean=true,startup: Boolean=false): String? {
        val ssh=JSONObject();val library=keyLibrary()
        library.assigned().forEach {(endpoint,id)->runCatching {ssh.put(endpoint,JSONObject().put("key",decrypt(library.secret(id))))}}
        val paired=JSONObject()
        val hosts=pairedSecrets()
        hosts.keys().forEach {endpoint->runCatching {paired.put(endpoint,JSONObject(decrypt(hosts.getString(endpoint))))}}
        val config=JSONObject().put("paired",paired).put("built_in",builtIn).put("control_url",controlUrl).put("hostname",hostname).put("directory",context.filesDir.resolve("tailscale").absolutePath)
            .put("built_in_suspended",preferences.getBoolean("tailscale_suspended",false)).put("built_in_enabled",tailscaleEnabled).put("routes",JSONObject(preferences.getString("routes","{}")!!))
            .put("tailnets",tailnetProfiles()).put("tailnet_routes",tailnetRoutes())
            .put("ssh",ssh).put("trusted",JSONObject(preferences.getString("trusted","{}")!!))
        val error=command("configure",JSONObject().put("config",config).put("scoped",!notify)).optString("error").takeIf {it.isNotEmpty()}
        if(error==null && notify && !startup) revision.value=revision.value+1
        return error
    }
    suspend fun save(enabled: Boolean,url: String): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val trimmed=url.trim().trimEnd('/')
        if(trimmed.isNotEmpty()) {
            val uri=runCatching {java.net.URI(trimmed)}.getOrNull()
            if(uri==null || uri.scheme !in listOf("https","http") || uri.host.isNullOrEmpty() || uri.userInfo!=null || uri.query!=null || uri.fragment!=null) return@withLock "Enter a complete control server HTTP(S) URL"
        }
        preferences.edit().putBoolean("built_in",enabled).apply {if(enabled) putBoolean("tailscale_suspended",false)}.putString("control_url",trimmed).commit()
        configure()
    }}
    suspend fun saveRoute(endpoint: String,route: ServerNetworkRoute,tailnet: String=tailnetProfile(endpoint)): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val routes=JSONObject(preferences.getString("routes","{}")!!)
        val bindings=tailnetRoutes()
        if(ServerNetworkRoute.decode(routes.optString(endpoint))==route && bindings.optString(endpoint)==tailnet) return@withLock null
        val preserveLegacy=routes.optString(endpoint)=="builtin" && bindings.optString(endpoint).isEmpty() && tailscaleEnabled
        routes.put(endpoint,route.key)
        if(tailnet.isEmpty()) bindings.remove(endpoint) else bindings.put(endpoint,tailnet)
        preferences.edit().putString("routes",routes.toString()).putString("tailnet_routes",bindings.toString())
            .apply {if(preserveLegacy) putBoolean("tailscale_prepared",true)}.commit()
        val error=configure(notify=false)
        if(error==null) routeChanges.emit(endpoint)
        error
    }}
    suspend fun prepareBuiltIn(url: String,name: String=hostname,profile: String="",label: String=""): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val trimmed=url.trim().trimEnd('/')
        if(trimmed.isNotEmpty()) {
            val uri=runCatching {java.net.URI(trimmed)}.getOrNull()
            if(uri==null || uri.scheme !in listOf("http","https") || uri.host.isNullOrEmpty() || uri.userInfo!=null || uri.query!=null || uri.fragment!=null) return@withLock "Enter a complete control server HTTP(S) URL"
        }
        val device=TailscaleHostname.normalize(name) ?: return@withLock TailscaleHostname.ERROR
        if(profile.isEmpty()) {
            preferences.edit().putBoolean("tailscale_suspended",false).putBoolean("tailscale_prepared",true)
                .putString("control_url",trimmed).putString("tailscale_hostname",device).commit()
        } else {
            val profiles=tailnetProfiles()
            val previous=profiles.optJSONObject(profile)
            val connectionLabel=label.ifBlank {previous?.optString("label").orEmpty()}
            val unchanged=previous!=null && !previous.optBoolean("suspended") &&
                previous.optString("control_url")==trimmed && previous.optString("hostname")==device
            if(unchanged && previous.optString("label")==connectionLabel) return@withLock null
            val profileConfig=JSONObject().put("control_url",trimmed).put("hostname",device).put("label",connectionLabel)
            preferences.edit().putString("tailnets",profiles.put(profile,profileConfig).toString()).commit()
            if(unchanged) return@withLock null
        }
        val error=configure(notify=profile.isEmpty())
        if(error==null && profile.isNotEmpty()) {
            val bindings=tailnetRoutes()
            for(endpoint in bindings.keys()) if(bindings.optString(endpoint)==profile) routeChanges.emit(endpoint)
        }
        error
    }}
    suspend fun cancelLogin(profile: String=""): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val response=command("cancel_login",JSONObject().put("tailnet",profile))
        val error=response.optString("error").takeIf {it.isNotBlank()}
        if(error==null) {
            if(profile.isEmpty()) {
                preferences.edit().putBoolean("tailscale_suspended",true).putBoolean("tailscale_prepared",false).commit()
            } else {
                val profiles=tailnetProfiles()
                profiles.optJSONObject(profile)?.put("suspended",true)
                preferences.edit().putString("tailnets",profiles.toString()).commit()
            }
            // Do not reconfigure or bump the revision: phone-network SSH/Rex
            // connections must remain untouched by cancelling an enrollment.
        }
        status.value=command("status")
        error
    }}
    suspend fun refreshStatus()=withContext(Dispatchers.IO) {status.value=command("status")}
    suspend fun removeTailnet(profile: String): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val routes=JSONObject(preferences.getString("routes","{}")!!)
        val bindings=tailnetRoutes()
        if(profile.isEmpty() && builtIn ||
            routes.keys().asSequence().any {routes.optString(it)=="builtin" && bindings.optString(it)==profile}) {
            return@withLock "Change the connection for every host using it before removing it."
        }
        val profiles=tailnetProfiles()
        val previousProfiles=profiles.toString()
        val previousBindings=bindings.toString()
        val previousPrepared=preferences.getBoolean("tailscale_prepared",false)
        val previousSuspended=preferences.getBoolean("tailscale_suspended",false)
        if(profile.isEmpty()) {
            preferences.edit().putBoolean("tailscale_prepared",false).putBoolean("tailscale_suspended",true).commit()
        } else {
            if(profiles.remove(profile)==null) return@withLock null
            bindings.keys().asSequence().filter {bindings.optString(it)==profile}.toList().forEach {bindings.remove(it)}
            preferences.edit().putString("tailnets",profiles.toString()).putString("tailnet_routes",bindings.toString()).commit()
        }
        val failure=configure(notify=false)
        if(failure!=null) {
            preferences.edit().putBoolean("tailscale_prepared",previousPrepared).putBoolean("tailscale_suspended",previousSuspended)
                .putString("tailnets",previousProfiles).putString("tailnet_routes",previousBindings).commit()
            return@withLock failure
        }
        val response=command("remove_tailnet_state",JSONObject().put("tailnet",profile))
        status.value=command("status")
        response.optString("error").takeIf {it.isNotBlank()}
    }}
    suspend fun addKey(name: String,text: String,passphrase: String): SshKeyImportResult = withContext(Dispatchers.IO) {mutex.withLock {
        if(name.trim().isEmpty() || name.trim().length>80) return@withLock SshKeyImportResult(error="Enter a key name of up to 80 characters")
        if(text.toByteArray().size>131072) return@withLock SshKeyImportResult(error="SSH key is too large")
        val response=command("import_key",JSONObject().put("key",text).put("passphrase",passphrase))
        if(response.has("error")) return@withLock SshKeyImportResult(error=response.getString("error"))
        val library=keyLibrary()
        val id=library.add(name,response.getString("fingerprint"),response.getString("kind"),encrypt(response.getString("key")))
        saveLibrary(library) // An unassigned key must not restart any connections.
        SshKeyImportResult(id=id)
    }}
    suspend fun assignKey(endpoint: String,id: String?): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val library=keyLibrary()
        if(library.selected(endpoint)==id) return@withLock null
        library.assign(endpoint,id);saveLibrary(library);configure()
    }}
    suspend fun renameKey(id: String,name: String): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val library=keyLibrary();library.rename(id,name);saveLibrary(library);null
    }}
    suspend fun deleteKey(id: String): String? = withContext(Dispatchers.IO) {mutex.withLock {
        val library=keyLibrary();val used=library.endpoints(id).isNotEmpty()
        library.remove(id);saveLibrary(library);if(used) configure() else null
    }}
    suspend fun importKey(endpoint: String,text: String,passphrase: String): String? {
        val result=addKey("${runCatching {java.net.URI(endpoint).host}.getOrNull() ?: "Imported"} key",text,passphrase)
        return result.error ?: assignKey(endpoint,result.id)
    }
    suspend fun removeKey(endpoint: String)=assignKey(endpoint,null)
    suspend fun trust(host: String,fingerprint: String)=withContext(Dispatchers.IO) {mutex.withLock {
        val trusted=JSONObject(preferences.getString("trusted","{}")!!).put(host,fingerprint)
        preferences.edit().putString("trusted",trusted.toString()).commit();configure()
    }}
    fun forget(endpoint: String,remaining: List<String>) {scope.launch {mutex.withLock {
        val library=keyLibrary();if(endpoint !in remaining) library.assign(endpoint,null)
        val trusted=JSONObject(preferences.getString("trusted","{}")!!)
        fun authority(value: String): String? = runCatching {val uri=java.net.URI(value);val host=uri.host.removePrefix("[").removeSuffix("]");if(uri.scheme!="ssh") null else "${if(host.contains(':')) "[$host]" else host}:${if(uri.port<0) 22 else uri.port}"}.getOrNull()
        val routes=JSONObject(preferences.getString("routes","{}")!!)
        val bindings=tailnetRoutes()
        fun trustProfile(address: String)=bindings.optString(address).takeIf {routes.optString(address)=="builtin"}.orEmpty()
        authority(endpoint)?.let {host->
            val profile=trustProfile(endpoint)
            if(remaining.none {authority(it)==host && trustProfile(it)==profile}) {
                trusted.remove(if(profile.isEmpty()) host else "${profile}\n${tailnetControl(profile)}\n$host")
            }
        }
        val preserveLegacy=routes.optString(endpoint)=="builtin" && bindings.optString(endpoint).isEmpty() && tailscaleEnabled
        if(endpoint !in remaining) {
            val hosts=pairedSecrets()
            hosts.remove(endpoint)
            preferences.edit().putString("paired_hosts",hosts.toString()).commit()
            routes.remove(endpoint)
            bindings.remove(endpoint)
        }
        saveLibrary(library)
        preferences.edit().putString("trusted",trusted.toString()).putString("routes",routes.toString())
            .putString("tailnet_routes",bindings.toString()).apply {if(preserveLegacy) putBoolean("tailscale_prepared",true)}
            .commit();configure(notify=false)
    }}}
    suspend fun login(profile: String=""): String? = withContext(Dispatchers.IO) {
        awaitReady()
        command("login",JSONObject().put("tailnet",profile)).optString("error").takeIf {it.isNotEmpty()}
    }
}

/** Validation for the built-in Tailscale device name: one DNS label, as Tailscale machine names are. */
internal object TailscaleHostname {
    const val DEFAULT="rexling-android"
    const val ERROR="Use letters, digits and hyphens for the device name (up to 63, not starting or ending with a hyphen)."
    private val label=Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    /** The name to store: blank for the default, lower-cased otherwise; null if Tailscale would not accept it. */
    fun normalize(raw: String): String? {
        val name=raw.trim().lowercase()
        if(name.isEmpty()) return ""
        return name.takeIf {label.matches(it)}
    }
}

