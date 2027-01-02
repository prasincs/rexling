package dev.shulhi.rex

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NetworkSheet(server: ServerProfile?=null,serverConnected: Boolean=false,
    hazeState: dev.chrisbanes.haze.HazeState?=null,backgroundConnectionMinutes: Int=0,
    onBackgroundConnectionMinutes: ((Int)->Unit)?=null,tailnetProfile: String="",connectionLabel: String="",
    newConnectionId: String?=null,onUseConnection: ((String) -> Unit)?=null,onClose: ()->Unit) {
    val context=LocalContext.current
    val focus=LocalFocusManager.current
    val scope=rememberCoroutineScope()
    val snapshot by NetworkSettings.status.collectAsState()
    val managingHost=newConnectionId!=null
    val connections=NetworkSettings.tailnetConnections(snapshot).filter {it.id!=newConnectionId}
    var selection by rememberSaveable(tailnetProfile,newConnectionId) {
        mutableStateOf(tailnetProfile.takeIf {id->connections.any {it.id==id}})
    }
    val profile=if(managingHost) selection ?: requireNotNull(newConnectionId) else tailnetProfile
    val status=NetworkSettings.tailnetStatus(snapshot,profile)
    val enabled=NetworkSettings.tailnetEnabled(profile)
    val connection=connections.firstOrNull {it.id==profile}
    var control by rememberSaveable(profile) {mutableStateOf(NetworkSettings.tailnetControl(profile))}
    var deviceName by rememberSaveable(profile) {mutableStateOf(NetworkSettings.tailnetHostname(profile))}
    var error by remember(profile) {mutableStateOf<String?>(null)}
    var busy by remember {mutableStateOf(false)}
    var showSettings by rememberSaveable(profile) {mutableStateOf(!managingHost)}
    var confirmRemove by remember {mutableStateOf(false)}
    val tailscale=status.optJSONObject("tailscale")
    val auth=tailscale?.optString("AuthURL").orEmpty()
    fun openLogin(url: String) {
        val uri=Uri.parse(url)
        require(uri.scheme in listOf("https","http") && !uri.host.isNullOrEmpty()) {"Tailscale returned an invalid sign-in address"}
        context.startActivity(Intent(Intent.ACTION_VIEW,uri))
    }
    fun applySettings() {
        focus.clearFocus()
        busy=true;error=null
        scope.launch {
            try {
                error=NetworkSettings.prepareBuiltIn(control,deviceName,profile,connectionLabel)
                if(error==null) NetworkSettings.refreshStatus()
            } catch(cancelled: kotlinx.coroutines.CancellationException) {throw cancelled}
            catch(failure: Exception) {error=failure.message ?: "Could not apply connection settings"}
            finally {busy=false}
        }
    }
    fun signIn() {
        focus.clearFocus()
        busy=true;error=null
        scope.launch {
            try {
                error=NetworkSettings.prepareBuiltIn(control,deviceName,profile,connectionLabel)
                if(error==null) error=NetworkSettings.login(profile)
                if(error==null) {
                    val url=withTimeoutOrNull(20_000) {
                        awaitTailscaleAuth {
                            NetworkSettings.refreshStatus()
                            NetworkSettings.tailnetStatus(NetworkSettings.status.value,profile)
                        }
                    }
                    if(url==null) error="Sign-in did not return a browser link. Check your connection and try again."
                    else if(url.isNotEmpty()) openLogin(url)
                }
            } catch(cancelled: kotlinx.coroutines.CancellationException) {throw cancelled}
            catch(failure: Exception) {error=failure.message ?: "Could not start Tailscale sign-in"}
            finally {busy=false}
        }
    }
    val surface=if(hazeState==null) MaterialTheme.colorScheme.surface else Color.Transparent
    SettingsDrawer(if(managingHost) "Built-in Tailscale" else "Network","Close network settings",
        onClose,hazeState,onBack=onClose.takeIf {managingHost},backDescription="Close network settings",
        surfaceColor=surface,showClose=!managingHost,dismissEnabled=!busy,scrollUnderHeader=true) {
        Column(Modifier.fillMaxWidth().settingsVerticalScroll().padding(horizontal=16.dp).padding(top=8.dp,bottom=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(server!=null && server.endpoint.isNotBlank()) ServerNetworkStatusCard(server.label,NetworkSettings.route(server.endpoint),serverConnected)
            if(onBackgroundConnectionMinutes!=null) {
                val label="Keep connection open in background"
                Column {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(label,Modifier.weight(1f),style=PreferenceType.row)
                        Text(when(backgroundConnectionMinutes) {
                            0 -> "Off"
                            1 -> "1 minute"
                            else -> "$backgroundConnectionMinutes minutes"
                        },style=PreferenceType.detail)
                    }
                    Slider(backgroundConnectionMinutes.toFloat(),{onBackgroundConnectionMinutes(it.roundToInt())},
                        Modifier.fillMaxWidth().semantics {contentDescription=label},valueRange=0f..30f,steps=29)
                    Text("Rexling keeps the server connection open for this long after you leave the app, so it reopens faster. Off closes it right away.",
                        style=PreferenceType.detail)
                }
            }
            val ready=tailscale?.optString("BackendState")=="Running"
            if(managingHost) {
                TailnetConnectionChoices(connections,selection,ready && selection==null,!busy) {selection=it}
            }
            val showConnectionStatus=!managingHost || selection==null || !ready
            if(showConnectionStatus) {
                TailscaleStatusCard(if(!enabled) "Off" else tailscale?.optString("BackendState").orEmpty(),busy,
                    peers=tailscalePeers(tailscale),networkError=if(enabled) status.optString("error") else "",onSignIn=::signIn)
                if(enabled && auth.isNotBlank() && !ready) PendingTailscaleSignIn(busy,
                    onContinue={runCatching {openLogin(auth)}.onFailure {error=it.message}},
                    onCancel={busy=true;error=null;scope.launch {
                        try {error=NetworkSettings.cancelLogin(profile)}
                        catch(failure: Exception) {error=failure.message}
                        finally {busy=false}
                    }})
            }
            SettingsCard(Modifier.fillMaxWidth(),compact=false) {
                Column {
                    SettingsDisclosureHeader("Connection settings",showSettings,!busy) {showSettings=!showSettings}
                    if(showSettings) {
                        val colors=MaterialTheme.colorScheme
                        HorizontalDivider(Modifier.padding(horizontal=16.dp),color=colors.outlineVariant.copy(alpha=.55f))
                        val fieldColors=TextFieldDefaults.colors(
                            focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,
                            disabledContainerColor=Color.Transparent,focusedIndicatorColor=Color.Transparent,
                            unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent,
                        )
                        TextField(control,{control=it;error=null},Modifier.fillMaxWidth(),
                            label={Text("Control server (optional)")},placeholder={Text("Tailscale")},
                            singleLine=true,enabled=!busy,textStyle=PreferenceType.row,colors=fieldColors)
                        SettingsDivider()
                        TextField(deviceName,{deviceName=it;error=null},Modifier.fillMaxWidth(),
                            label={Text("Device name")},placeholder={Text(TailscaleHostname.DEFAULT)},
                            singleLine=true,enabled=!busy,textStyle=PreferenceType.row,colors=fieldColors)
                        if(!managingHost || enabled) {
                            val changed=control!=NetworkSettings.tailnetControl(profile) ||
                                deviceName!=NetworkSettings.tailnetHostname(profile)
                            Row(Modifier.fillMaxWidth().padding(start=16.dp,end=12.dp,bottom=4.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.weight(1f)) {
                                    if((connection?.hosts ?: 0)>1) {
                                        Text("Applies to ${connection?.hosts} hosts",style=PreferenceType.detail,
                                            color=colors.onSurfaceVariant)
                                    }
                                }
                                FilledTonalButton(onClick=::applySettings,enabled=!busy && (!enabled || changed)) {
                                    Text("Apply",style=PreferenceType.row)
                                }
                            }
                        }
                        if(managingHost && selection!=null && connection!=null) {
                            SettingsDivider()
                            SettingsActionRow("Remove connection",ChromeIcon.DELETE,enabled=!busy && connection.hosts==0,
                                destructive=true,trailing="In use".takeIf {connection.hosts>0}) {
                                focus.clearFocus()
                                confirmRemove=true
                            }
                        }
                    }
                }
            }
            if(managingHost && ready) {
                Button(onClick={onUseConnection?.invoke(profile)},enabled=!busy,modifier=Modifier.fillMaxWidth()) {
                    Text("Use connection",style=PreferenceType.row)
                }
            }
            if(showSettings && !showConnectionStatus) {
                val peers=tailscalePeers(tailscale)
                if(peers.isNotEmpty()) SettingsSection("Active connections") {TailscalePeerRows(peers)}
            }
            error?.let {Text(it,color=MaterialTheme.colorScheme.error,style=PreferenceType.detail)}
        }
    }
    if(confirmRemove && connection!=null) {
        ConfirmationDrawer("Remove connection?","Cancel removing connection",connection.label,
            "This removes the saved Tailscale sign-in from Rexling.","Remove",enabled=!busy,
            hazeState=hazeState,onCancel={confirmRemove=false},onConfirm={
                confirmRemove=false
                busy=true
                scope.launch {
                    try {
                        error=NetworkSettings.removeTailnet(profile)
                        if(error==null) selection=null
                    } finally {busy=false}
                }
            },nested=true)
    }
}

@Composable internal fun TailnetConnectionChoices(connections: List<TailnetConnection>,selected: String?,
    newReady: Boolean,enabled: Boolean,onSelect: (String?)->Unit) {
    val colors=MaterialTheme.colorScheme
    SettingsCard(compact=false) {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            for(connection in connections) {
                TailnetChoice(connection.label,connection.id==selected,connection.ready,enabled,
                    detail=when(connection.hosts) {
                        0 -> "No hosts using this connection"
                        1 -> "Used by 1 remote host"
                        else -> "Used by ${connection.hosts} remote hosts"
                    },onClick={onSelect(connection.id)})
                HorizontalDivider(Modifier.padding(horizontal=16.dp),color=colors.outlineVariant.copy(alpha=.55f))
            }
            TailnetChoice("Set up new connection",selected==null,newReady,enabled,onClick={onSelect(null)})
        }
    }
}

@Composable private fun TailnetChoice(label: String,selected: Boolean,ready: Boolean,enabled: Boolean,detail: String?=null,
    onClick: ()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp).selectable(selected,enabled=enabled,role=Role.RadioButton,onClick=onClick)
        .padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        RadioButton(selected,onClick=null,enabled=enabled)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(label,style=PreferenceType.row)
            detail?.let {Text(it,style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
        if(ready) HostReadyLabel()
    }
}

@Composable internal fun PendingTailscaleSignIn(busy: Boolean,onContinue: ()->Unit,onCancel: ()->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        TextButton(enabled=!busy,onClick=onContinue) {Text("Continue in browser",style=PreferenceType.detail)}
        TextButton(enabled=!busy,onClick=onCancel) {Text("Cancel sign-in",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}

internal suspend fun awaitTailscaleAuth(readStatus: suspend ()->org.json.JSONObject): String {
    while(true) {
        val latest=readStatus()
        latest.optString("error").takeIf {it.isNotBlank()}?.let {throw IllegalStateException(it)}
        val state=latest.optJSONObject("tailscale")
        if(state?.optString("BackendState")=="Running") return ""
        state?.optString("AuthURL")?.takeIf {it.isNotBlank()}?.let {return it}
        delay(300)
    }
}

internal fun tailscaleStatusLabel(state: String)=when(state) {
    "Running"->"Connected";"NeedsLogin"->"Sign-in required";"NeedsMachineAuth"->"Device approval required"
    "Off"->"Not set up";"Stopped"->"Stopped";"Starting"->"Connecting…";else->"Not connected"
}

@Composable internal fun ServerNetworkStatusCard(name: String,route: ServerNetworkRoute,connected: Boolean) {
    SettingsSection("Current server") {
        Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(name,style=PreferenceType.row,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(route.label,style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if(connected) "Connected" else "Disconnected",style=PreferenceType.detail,color=if(connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal data class TailscalePeerStatus(val name: String,val route: String)
internal fun tailscalePeers(status: org.json.JSONObject?): List<TailscalePeerStatus> {
    val peers=status?.optJSONObject("Peer") ?: return emptyList()
    return peers.keys().asSequence().mapNotNull {id->
        val peer=peers.optJSONObject(id)?.takeIf {it.optBoolean("Active")} ?: return@mapNotNull null
        val name=peer.optString("HostName").ifBlank {peer.optString("DNSName").trimEnd('.')}.ifBlank {"Device"}
        val route=if(peer.optString("CurAddr").isNotBlank()) "Direct" else if(peer.optString("PeerRelay").isNotBlank()) "Peer relay" else "Tailscale relay"
        TailscalePeerStatus(name,route)
    }.sortedBy {it.name.lowercase()}.toList()
}

@Composable internal fun TailscaleStatusCard(state: String,busy: Boolean,peers: List<TailscalePeerStatus> = emptyList(),networkError: String="",onSignIn: ()->Unit) {
    SettingsSection("Built-in Tailscale") {
        Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(tailscaleStatusLabel(state),style=PreferenceType.row)
                Text(if(state=="Running") "Built-in Tailscale is ready" else if(state=="NeedsMachineAuth") "Approve this device in your Tailscale admin console" else if(state=="Off") "Optional. Not needed when using the phone’s network or VPN." else "Sign in securely in your browser",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(state=="Running") ChromeSymbol(ChromeIcon.CHECK,Modifier.size(22.dp).testTag("Tailscale connected icon"),color=MaterialTheme.colorScheme.primary)
            else if(busy) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
            else TextButton(onClick=onSignIn) {Text(if(state=="Off") "Set up" else "Sign in",style=PreferenceType.detail)}
        }
        if(state=="Running" && peers.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(horizontal=16.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.5f))
            Text("Active connections",Modifier.padding(start=16.dp,top=12.dp,bottom=4.dp),style=PreferenceType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
            TailscalePeerRows(peers)
            Spacer(Modifier.height(6.dp))
        }
        if(networkError.isNotBlank()) Text(networkError,Modifier.padding(start=16.dp,end=16.dp,bottom=16.dp),style=PreferenceType.detail,color=MaterialTheme.colorScheme.error)
    }
}

@Composable private fun TailscalePeerRows(peers: List<TailscalePeerStatus>) {
    peers.forEach {peer->
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            ServerGlyph(ServerIcon.SERVER,Modifier.size(18.dp))
            Text(peer.name,Modifier.weight(1f),style=PreferenceType.row,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Surface(shape=RoundedCornerShape(6.dp),color=MaterialTheme.colorScheme.primary.copy(alpha=.09f)) {
                Text(peer.route,Modifier.padding(horizontal=8.dp,vertical=4.dp),style=PreferenceType.detail,color=MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable internal fun NetworkPrompts() {
    val status by NetworkSettings.status.collectAsState();val scope=rememberCoroutineScope();val context=LocalContext.current
    val host=status.optJSONArray("hosts")?.optJSONObject(0)
    var hidden by remember {mutableStateOf("")}
    val signature=host?.toString().orEmpty()
    if(host!=null && hidden!=signature) RexAlertDialog(onDismissRequest={hidden=signature},title={Text(if(host.optString("previous").isEmpty()) "Trust SSH host?" else "SSH host key changed")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(host.optString("host"));Text(host.optString("type"),style=PreferenceType.detail);Text(host.optString("fingerprint"),style=PreferenceType.detail)
            val profile=host.optString("tailnet")
            if(profile.isNotEmpty()) NetworkSettings.tailnetConnections(status).firstOrNull {it.id==profile}?.let {
                Text(it.label,style=PreferenceType.detail)
            }
            if(host.optString("previous").isNotEmpty()) Text("Previous: ${host.optString("previous")}",style=PreferenceType.detail)
            Text("Verify this fingerprint with the host before trusting it.",style=PreferenceType.detail)
        }
    },confirmButton={TextButton(onClick={scope.launch {
        NetworkSettings.trust(host.optString("trust_id",host.getString("host")),host.getString("fingerprint"))
    }}) {Text("Trust host")}},dismissButton={TextButton(onClick={hidden=signature}) {Text("Cancel")}})
    else {
        val banners=status.optJSONObject("banners");val endpoint=banners?.keys()?.asSequence()?.firstOrNull();val message=endpoint?.let {banners.optString(it)}.orEmpty()
        if(message.isNotBlank() && hidden!=message) RexAlertDialog(onDismissRequest={hidden=message},title={Text("SSH sign-in")},text={Text(message)},confirmButton={
            TextButton(onClick={(context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("SSH sign-in",message))}) {Text("Copy message")}
        },dismissButton={
            val link=Regex("https?://[^\\s<>]+").find(message)?.value
            if(link!=null) TextButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link)))}) {Text("Open browser")}
            else TextButton(onClick={hidden=message}) {Text("Close")}
        })
    }
}
