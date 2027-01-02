package dev.shulhi.rex

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URI

@Composable internal fun EmptyServerContent(onAdd: ()->Unit,onScan: ()->Unit,onSettings: (()->Unit)?=null) {
    val canScan=hasQrCamera()
    val colors=MaterialTheme.colorScheme
    val manualLabel="Add remote host manually"
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val viewportHeight=maxHeight
        Column(
            Modifier.align(Alignment.Center).widthIn(max=360.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).heightIn(min=viewportHeight)
                .padding(horizontal=24.dp,vertical=32.dp),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center,
        ) {
            Image(painterResource(R.drawable.rexlink_dinosaur),contentDescription=null,modifier=Modifier.size(120.dp))
            Spacer(Modifier.height(16.dp))
            Text("Welcome to Rexling",Modifier.semantics {heading()},
                style=PreferenceType.title.copy(fontSize=26.sp,lineHeight=31.sp),textAlign=TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(if(canScan) "Scan the QR code in Rex’s Tailscale settings or enter your host address."
                else "Enter your Rex host address to get started.",
                style=PreferenceType.body,color=colors.onSurfaceVariant,textAlign=TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            if(canScan) {
                Button(onClick=onScan,modifier=Modifier.heightIn(min=48.dp)) {ScanServerLabel()}
                Spacer(Modifier.height(4.dp))
                TextButton(onClick=onAdd) {Text(manualLabel,style=PreferenceType.section,textAlign=TextAlign.Center)}
            } else Button(onClick=onAdd,modifier=Modifier.heightIn(min=48.dp)) {
                Text(manualLabel,style=PreferenceType.section,textAlign=TextAlign.Center)
            }
        }
        if(onSettings!=null) ChromeButton(ChromeIcon.SETTINGS,"Settings",
            modifier=Modifier.align(Alignment.TopEnd).padding(8.dp),onClick=onSettings)
    }
}

@Composable private fun hasQrCamera(): Boolean {
    val context=LocalContext.current
    return remember(context) {context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)}
}

@Composable private fun ScanServerLabel() {
    ChromeSymbol(ChromeIcon.SCAN_QR,Modifier.size(18.dp),color=LocalContentColor.current)
    Spacer(Modifier.width(8.dp))
    Text("Pair via QR Code")
}

@Composable internal fun ServersSheet(model: RexModel,requestLocalNetwork: LocalNetworkRequest,
    hazeState: HazeState?=null,onDismiss: ()->Unit) {
    var editingId by rememberSaveable {mutableStateOf<String?>(null)}
    var editor by rememberSaveable {mutableStateOf(false)}
    val scroll=rememberLazyListState()
    val activity=model.activitySources.associateBy {it.server.id}
    if(!editor) SettingsDrawer("Remote hosts","Close remote hosts",onDismiss,hazeState,
        onBack=onDismiss,backDescription="Back from remote hosts",showClose=false,
        scrollUnderHeader=true,headerActions={
        HostHeaderAction(ChromeIcon.ADD,"Add remote host") {editingId=null;editor=true}
    }) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false).heightIn(max=560.dp),state=scroll,
            contentPadding=PaddingValues(start=16.dp,end=16.dp,top=LocalSettingsHeaderInset.current+8.dp,bottom=28.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            if(model.servers.isEmpty()) item {
                Text("Add a remote host to get started.",Modifier.padding(vertical=12.dp),style=PreferenceType.paneDetail,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(model.servers,key={it.id}) {server->
                val source=activity[server.id]?.takeIf {it.connected}
                ServerDrawerRow(
                    server,model.serverStatuses[server.id] ?: ServerStatus(),server.id==model.activeServerId,
                    feedback=model.hostConnectionFeedback(server.id),
                    onRetry={model.retryServer(server.id,manual=true)},
                    unread=source?.items?.any {it.notifiable && it.key !in source.seen}==true,
                    working=source?.items?.any {it.state==ActivityState.WORKING}==true,
                    onEdit={editingId=server.id;editor=true},
                )
            }
        }
    }
    if(editor) {
        val server=model.servers.firstOrNull {it.id==editingId}
        ServerEditor(server,onClose={editor=false},status=model.serverStatuses[server?.id] ?: ServerStatus(),
            onRemove=server?.let {profile->{model.forgetServer(profile.id)}},
            onDisconnect=server?.let {profile->{model.disconnectServer(profile.id)}},
            requestLocalNetwork=requestLocalNetwork,
            validateEndpoint={model.validateHostEndpoint(server?.id,it)},
            hazeState=hazeState,onSave={label,endpoint,icon->model.saveServer(server?.id,label,endpoint,icon)})
    }
}

@Composable private fun HostHeaderAction(icon: ChromeIcon,label: String,enabled: Boolean=true,onClick: ()->Unit) {
    ExpressiveIcon(icon,label,onClick,Modifier.padding(end=8.dp).size(40.dp),
        fill=MaterialTheme.colorScheme.surfaceVariant,enabled=enabled,shape=CircleShape,iconSize=20.dp)
}

@Composable private fun HostEditorDivider() {
    SettingsDivider()
}

@Composable internal fun ServerDrawerRow(
    server: ServerProfile,status: ServerStatus,selected: Boolean,unread: Boolean,working: Boolean,
    onEdit: ()->Unit,
    feedback: ConnectionFeedback?=connectionFeedback(status.phase,null,status.error),onRetry: (() -> Unit)?=null,
) {
    val colors=MaterialTheme.colorScheme
    val connecting=feedback?.kind?.working==true
    val failed=feedback?.kind?.failed==true || feedback?.kind==ConnectionNoticeKind.PERMISSION
    val inactive=!status.connected && !connecting && !failed
    val connection=feedback?.kind?.title ?: when(status.phase) {
        "connected" -> "Connected"
        "paused" -> "Paused"
        else -> "Disconnected"
    }
    val accessibilityStatus=listOfNotNull(connection,"Viewing".takeIf {selected},"Working".takeIf {working},
        "Unread activity".takeIf {unread}).joinToString(", ")
    val labelColor=if(inactive && !selected) colors.onSurfaceVariant else colors.onSurface
    val rowBackground=if(selected) colors.surfaceContainerHighest else colors.surfaceVariant
    val dark=LocalTerminalPalette.current.dark
    val connectionColor=when {
        status.connected -> if(dark) Color(0xff73cd87) else Color(0xff217638)
        connecting -> if(dark) Color(0xffedbc74) else Color(0xff955a0c)
        failed -> colors.error
        else -> colors.outline
    }
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp)
        .clip(MaterialTheme.shapes.large)
        .background(rowBackground)
        // Let a horizontal drag cancel the row tap.
        .pointerInput(Unit) {detectHorizontalDragGestures {_,_->}}
        .clickable(role=Role.Button,onClickLabel="Edit host",onClick=onEdit)
        .semantics {
            contentDescription="Host ${server.label}"
            stateDescription=accessibilityStatus
        }
        .padding(start=8.dp,end=12.dp,top=10.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {

        Box(Modifier.size(36.dp),contentAlignment=Alignment.Center) {
            Box(Modifier.size(22.dp)) {
                ServerGlyph(server.icon,Modifier.matchParentSize(),if(selected || working) colors.primary else labelColor,
                    offline=status.offline && !connecting || feedback?.kind==ConnectionNoticeKind.OFFLINE)
                if(unread) ServerIconDot(colors.primary,rowBackground,Modifier.align(Alignment.TopEnd).offset(x=2.dp,y=(-2).dp))
                ServerIconDot(connectionColor,rowBackground,Modifier.align(Alignment.BottomEnd).offset(x=2.dp,y=2.dp))
            }
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(server.label,Modifier.weight(1f),style=PreferenceType.paneTitle,
                    color=labelColor,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(!status.connected && (feedback!=null || status.phase=="paused")) {
                    Text(connection,Modifier.widthIn(max=118.dp),style=PreferenceType.paneDetail,
                        color=if(failed) colors.error else colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Text(server.endpoint,style=PreferenceType.paneDetail,fontFamily=MonoUi,color=colors.onSurfaceVariant,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if(status.connected && status.version.isNotBlank()) {
                Text("Rex ${status.version}",style=PreferenceType.paneDetail,color=colors.onSurfaceVariant,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if(feedback!=null && feedback.kind.failed && onRetry!=null) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(feedback.detail.orEmpty(),Modifier.weight(1f),style=PreferenceType.paneDetail,
                        color=colors.error,maxLines=2,overflow=TextOverflow.Ellipsis)
                    OutlinedButton(onClick=onRetry,contentPadding=PaddingValues(horizontal=12.dp)) {
                        Text("Retry",style=PreferenceType.row)
                    }
                }
            } else feedback?.detail?.let {detail->
                Text(detail,style=PreferenceType.paneDetail,color=if(failed) colors.error else colors.onSurfaceVariant,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
        ChromeSymbol(ChromeIcon.CHEVRON,Modifier.size(18.dp).graphicsLayer {rotationZ=-90f},colors.onSurfaceVariant)
    }
}

@Composable private fun ServerIconDot(color: Color,background: Color,modifier: Modifier) {
    Box(modifier.size(10.dp).border(1.5.dp,background,CircleShape).background(color,CircleShape))
}

@Composable internal fun ServerEditor(
    server: ServerProfile?,onClose: ()->Unit,status: ServerStatus=ServerStatus(),
    onRemove: (() -> Unit)?=null,requestLocalNetwork: LocalNetworkRequest={_,denied->denied()},
    scanOnOpen: Boolean=false,hazeState: HazeState?=null,onDisconnect: (() -> Unit)?=null,
    validateEndpoint: (String)->String?={null},
    onSave: (String,String,ServerIcon)->String?,
) {
    val networkStatus by NetworkSettings.status.collectAsState()
    val savedRoute=remember(server?.endpoint) {NetworkSettings.route(server?.endpoint.orEmpty())}
    val savedTailnet=remember(server?.endpoint) {NetworkSettings.tailnetProfile(server?.endpoint.orEmpty())}
    var ownTailnet by rememberSaveable(server?.id) {mutableStateOf(java.util.UUID.randomUUID().toString())}
    val legacyTailnet=server!=null && savedRoute==ServerNetworkRoute.BUILTIN && savedTailnet.isEmpty()
    var tailnet by rememberSaveable(server?.id) {mutableStateOf(if(legacyTailnet) "" else savedTailnet.ifEmpty {ownTailnet})}
    val tailnetState=NetworkSettings.tailnetStatus(networkStatus,tailnet).optJSONObject("tailscale")
        ?.optString("BackendState").orEmpty().ifBlank {"Off"}
    val tailnetConnected=tailnetState=="Running"
    val savedKey=remember(server?.endpoint) {NetworkSettings.selectedKey(server?.endpoint.orEmpty())}
    var name by rememberSaveable(server?.id) {mutableStateOf(server?.label.orEmpty())}
    var endpoint by remember(server?.id) {mutableStateOf(server?.endpoint.orEmpty())}
    var icon by rememberSaveable(server?.id) {mutableStateOf(server?.icon ?: ServerIcon.GLOBE)}
    var error by remember {mutableStateOf<String?>(null)}
    var nameError by remember {mutableStateOf<String?>(null)}
    var route by rememberSaveable(server?.id) {mutableStateOf(savedRoute)}
    var selectedKey by rememberSaveable(server?.id) {mutableStateOf(savedKey)}
    val adding=server==null
    var advanced by rememberSaveable(server?.id) {mutableStateOf(!adding)}
    var addressFocused by remember {mutableStateOf(false)}
    var addressEdited by rememberSaveable(server?.id) {mutableStateOf(false)}
    var retryCheck by remember {mutableIntStateOf(0)}
    var networkOpen by rememberSaveable {mutableStateOf(false)}
    var confirmation by remember(server?.id) {mutableStateOf<ServerConfirmation?>(null)}
    var busy by remember {mutableStateOf(false)}
    val permissionGranted by LocalNetworkPermission.granted.collectAsState()
    val scope=rememberCoroutineScope()
    val scroll=rememberScrollState()
    val colors=MaterialTheme.colorScheme
    val address=remember(endpoint) {runCatching {ServerProfile.normalizeEndpoint(endpoint)}}
    val normalized=address.getOrNull()
    val invitation=adding && endpoint.trim().startsWith("rex://pair?")
    val paired=normalized?.startsWith("pair://")==true
    var pairCode by remember {mutableStateOf<String?>(null)}
    var pairJob by remember {mutableStateOf<kotlinx.coroutines.Job?>(null)}
    val addressError=address.exceptionOrNull()?.message
        ?.takeIf {!invitation && addressEdited && !addressFocused && endpoint.isNotBlank()}
    val ssh=normalized?.startsWith("ssh://")==true
    val reachable=status.connected && normalized!=null && normalized==server?.endpoint &&
        route==savedRoute && (route!=ServerNetworkRoute.BUILTIN || tailnet==savedTailnet) && (!ssh || selectedKey==savedKey)

    val checkAllowed=normalized!=null && !busy && !networkOpen
    val checkingKey=selectedKey.takeIf {ssh}
    var urlCheck by remember(normalized,route,checkingKey,checkAllowed,tailnet,tailnetConnected) {
        mutableStateOf<ServerUrlCheck>(ServerUrlCheck.Editing)
    }
    LaunchedEffect(normalized,route,checkingKey,checkAllowed,tailnet,tailnetConnected,reachable,permissionGranted,retryCheck) {
        if(normalized==null || !checkAllowed || reachable) return@LaunchedEffect
        if(urlCheck!=ServerUrlCheck.Checking) delay(700)
        if(route==ServerNetworkRoute.BUILTIN && !tailnetConnected) {
            urlCheck=ServerUrlCheck.Error("Connect to built-in Tailscale first")
        } else {
            urlCheck=ServerUrlCheck.Checking
            urlCheck=NetworkSettings.checkServer(normalized,route,checkingKey,tailnet)
        }
    }
    val urlState=if(reachable) ServerUrlCheck.Reachable(status.version) else urlCheck

    fun openTailnet() {networkOpen=true}

    fun save(checkPermission: Boolean=true) {
        if(busy) return
        val target=runCatching {ServerProfile.normalizeEndpoint(endpoint)}.getOrElse {error=it.message;return}
        validateEndpoint(target)?.let {error=it;return}
        if(route==ServerNetworkRoute.BUILTIN && tailnet.isNotEmpty() && !tailnetConnected) {
            openTailnet()
            return
        }
        val profile=runCatching {ServerProfile.create(name,target,icon=icon)}.getOrElse {nameError=it.message;return}
        val requestedRoute=route
        val requestedTailnet=tailnet.takeIf {requestedRoute==ServerNetworkRoute.BUILTIN} ?: savedTailnet
        val requestedKey=selectedKey
        val usesSsh=profile.endpoint.startsWith("ssh://")
        busy=true
        error=null
        scope.launch {
            if(checkPermission && NetworkSettings.requiresLocalNetworkPermission(profile.endpoint,requestedRoute)) {
                requestLocalNetwork(
                    {busy=false;save(checkPermission=false)},
                    {busy=false;error="Allow local network access to connect to this host."})
                return@launch
            }
            val previousRoute=NetworkSettings.route(profile.endpoint)
            val previousTailnet=NetworkSettings.tailnetProfile(profile.endpoint)
            val previousKey=NetworkSettings.selectedKey(profile.endpoint)
            var committed=false
            try {
                error=NetworkSettings.saveRoute(profile.endpoint,requestedRoute,requestedTailnet) ?:
                    (if(usesSsh) NetworkSettings.assignKey(profile.endpoint,requestedKey) else null) ?:
                    onSave(profile.label,profile.endpoint,profile.icon)
                committed=error==null
            } catch(cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch(failure: Exception) {
                error=failure.message ?: "Could not save remote host"
            } finally {
                if(!committed) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if(previousRoute!=requestedRoute || previousTailnet!=requestedTailnet) {
                        NetworkSettings.saveRoute(profile.endpoint,previousRoute,previousTailnet)
                    }
                    if(usesSsh && previousKey!=requestedKey) NetworkSettings.assignKey(profile.endpoint,previousKey)
                }
                busy=false
            }
            if(committed) onClose()
        }
    }

    fun pair(raw: String) {
        if(busy) return
        busy=true
        error=null
        pairJob=scope.launch {
            try {
                val reply=NetworkSettings.requestPair(raw.trim())
                reply.optString("error").takeIf {it.isNotBlank()}?.let {throw IllegalArgumentException(it)}
                val target=reply.getString("endpoint")
                validateEndpoint(target)?.let {throw IllegalArgumentException(it)}
                val label=name.ifBlank {reply.optString("name").take(64).filterNot(Char::isISOControl).ifBlank {"Rex host"}}
                val profile=ServerProfile.create(label,target,icon=icon)
                val credential=reply.getJSONObject("credential")
                if(name.isBlank()) name=profile.label
                pairCode=reply.getString("code")
                val approved=kotlinx.coroutines.withTimeoutOrNull(120_000L) {
                    while(!NetworkSettings.pairApproved(credential)) delay(1500)
                    true
                } ?: false
                check(approved) {"Pairing timed out. Create a fresh invitation and try again."}
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    NetworkSettings.storePair(target,credential)
                    try {
                        onSave(profile.label,target,icon)?.let {throw IllegalStateException(it)}
                    } catch(failure: Exception) {
                        NetworkSettings.storePair(target,null)
                        throw failure
                    }
                }
                onClose()
            } catch(cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch(failure: Exception) {
                error=failure.message ?: "Pairing failed"
            } finally {
                pairCode=null
                busy=false
                pairJob=null
            }
        }
    }

    val canScan=adding && hasQrCamera()
    val focus=LocalFocusManager.current
    val scanner=rememberLauncherForActivityResult(ScanContract()) {result->
        val payload=result.contents ?: return@rememberLauncherForActivityResult
        if(payload.trim().startsWith("rex://pair?")) {
            endpoint=payload.trim()
            pair(endpoint)
            return@rememberLauncherForActivityResult
        }
        val address=scannedServerAddress(payload)
        if(address==null) {
            error="Scan a Rex pairing invitation or a host address QR code."
        } else {
            val host=URI(address).host
            if(name.isBlank()) name=host.substringBefore('.').take(64)
            endpoint=address
            route=ServerNetworkRoute.PHONE
            save()
        }
    }
    fun scan() {
        focus.clearFocus()
        error=null
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Scan a Rex host QR code").setBeepEnabled(false).setOrientationLocked(false))
    }
    var openedScanner by rememberSaveable {mutableStateOf(false)}
    LaunchedEffect(scanOnOpen,canScan) {
        if(scanOnOpen && canScan && !openedScanner) {
            openedScanner=true
            scan()
        }
    }

    if(networkOpen) {
        NetworkSheet(tailnetProfile=tailnet,connectionLabel=name.trim(),newConnectionId=ownTailnet,
            onUseConnection={id->
                tailnet=id
                if(id==ownTailnet) ownTailnet=java.util.UUID.randomUUID().toString()
                networkOpen=false
            },onClose={networkOpen=false})
        return
    }

    SettingsDrawer(if(adding) "Add remote host" else "Edit remote host","Close remote host editor",onClose,
        onBack=onClose,backDescription=if(adding) "Back from Add remote host" else "Back to remote hosts",
        surfaceColor=colors.surface,showClose=false,dismissEnabled=!busy,headerActions={
            if(canScan) HostHeaderAction(ChromeIcon.SCAN_QR,"Pair via QR Code",enabled=!busy,onClick=::scan)
        }) {
        Column(Modifier.fillMaxWidth().weight(1f,fill=false).heightIn(max=560.dp).settingsVerticalScroll(scroll)
            .padding(horizontal=16.dp).padding(top=6.dp,bottom=12.dp),
            verticalArrangement=Arrangement.spacedBy(16.dp)) {
            if(adding) Text("Paste a host address or a Rex pairing invitation.",Modifier.fillMaxWidth(),
                style=PreferenceType.body,color=colors.onSurfaceVariant,textAlign=TextAlign.Center)

            val fieldColors=TextFieldDefaults.colors(
                focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,
                disabledContainerColor=Color.Transparent,errorContainerColor=Color.Transparent,
                focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,
                disabledIndicatorColor=Color.Transparent,errorIndicatorColor=Color.Transparent,
            )
            SettingsCard(Modifier.fillMaxWidth(),compact=false) {
                Column {
                    TextField(endpoint,{endpoint=it;addressEdited=true;error=null},
                        Modifier.fillMaxWidth().onFocusChanged {addressFocused=it.isFocused},
                        visualTransformation=if(invitation) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        label={Text(if(invitation) "Pairing invitation" else "Host address")},enabled=!busy && (adding || !paired),singleLine=true,colors=fieldColors,
                        isError=addressError!=null || urlState is ServerUrlCheck.Error || urlState==ServerUrlCheck.SshHostKeyChanged,
                        textStyle=PreferenceType.body.copy(fontFamily=MonoUi),
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri),
                        placeholder={Text("https://host.tailnet.ts.net",style=PreferenceType.detail,fontFamily=MonoUi)})
                    HostEditorDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp)) {
                        val formError=error ?: addressError
                        if(formError!=null) HostFormError(formError)
                        else if(pairCode!=null) {
                            Text(pairCode.orEmpty().chunked(3).joinToString("\u00a0"),
                                modifier=Modifier.fillMaxWidth().padding(bottom=4.dp),textAlign=TextAlign.Center,
                                fontFamily=MonoUi,fontSize=24.sp,
                                lineHeight=30.sp,letterSpacing=1.sp,fontWeight=FontWeight.Medium)
                            Text("Match this code in Rex on the host and approve this device.",style=PreferenceType.body)
                        } else if(invitation) Text(if(busy) "Contacting Rex…" else "Ready to pair",style=PreferenceType.body)
                        else ServerUrlStatus(urlState,onRetry={
                            urlCheck=ServerUrlCheck.Checking
                            retryCheck++
                        },canRetry=!busy && (route!=ServerNetworkRoute.BUILTIN || tailnetConnected))
                        if(urlState==ServerUrlCheck.LocalNetworkPermission) {
                            TextButton(enabled=!busy,onClick={requestLocalNetwork({error=null},{error="Local network access was denied. Allow it to check this host."})}) {
                                Text("Allow local network access",style=PreferenceType.section)
                            }
                        }
                        if(!advanced && normalized!=null && route==ServerNetworkRoute.BUILTIN && !tailnetConnected) {
                            TextButton(enabled=!busy,onClick=::openTailnet) {
                                Text("Set up",style=PreferenceType.section)
                            }
                        }
                    }
                }
            }

            SettingsSection("Host details",compact=false) {
                Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    ServerIconPicker(icon,compact=true,enabled=!busy) {icon=it}
                    TextField(name,{name=it;nameError=null;error=null},Modifier.weight(1f),label={Text("Name")},singleLine=true,
                        enabled=!busy,isError=nameError!=null,textStyle=PreferenceType.body,colors=fieldColors)
                }
                nameError?.let {message->
                    Box(Modifier.padding(start=16.dp,end=16.dp,bottom=10.dp)) {HostFormError(message)}
                }
            }

            if(!invitation && !paired) SettingsCard(Modifier.fillMaxWidth(),compact=false) {
                Column {
                    SettingsDisclosureHeader("Advanced",advanced,!busy,subtitle=route.label) {advanced=!advanced}
                    if(advanced) {
                        HostEditorDivider()
                        Column(Modifier.selectableGroup().padding(top=10.dp,bottom=4.dp)) {
                            Text("Connection network",Modifier.padding(horizontal=16.dp),style=PreferenceType.section)
                            for(choice in ServerNetworkRoute.entries) {
                                val selected=route==choice
                                val builtIn=choice==ServerNetworkRoute.BUILTIN
                                val showTailscaleAction=builtIn && selected
                                val statusBaseline=if(showTailscaleAction && tailnetConnected) LastBaseline else FirstBaseline
                                Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                                    .selectable(selected,enabled=!busy,role=Role.RadioButton) {
                                        route=choice
                                        error=null
                                    }.padding(horizontal=16.dp),
                                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                    RadioButton(selected,onClick=null,enabled=!busy)
                                    Column(Modifier.weight(1f).alignBy(statusBaseline).padding(vertical=6.dp),
                                        verticalArrangement=Arrangement.spacedBy(2.dp)) {
                                        Text(choice.label,style=PreferenceType.row)
                                        Text(if(builtIn) "Use a tailnet IP or device name."
                                            else "Use this phone’s network and existing VPN.",
                                            style=PreferenceType.detail,color=colors.onSurfaceVariant)
                                    }
                                    if(showTailscaleAction) {
                                        ServerEditorTailscaleStatus(tailnetState,!busy,
                                            Modifier.widthIn(max=144.dp).alignBy(statusBaseline),onManage=::openTailnet)
                                    }
                                }
                            }
                        }
                        if(ssh) {
                            HostEditorDivider()
                            Box(Modifier.padding(horizontal=12.dp,vertical=8.dp)) {
                                SshKeyEditor(selectedKey,enabled=!busy) {selectedKey=it}
                            }
                        }
                    }
                }
            }
            if(onDisconnect!=null || onRemove!=null) {
                SettingsSection("Host actions",compact=false) {
                    if(onDisconnect!=null) SettingsActionRow(
                        "Disconnect",ChromeIcon.UNPLUG,enabled=!busy && status.maintained,
                    ) {
                        focus.clearFocus()
                        confirmation=ServerConfirmation.DISCONNECT
                    }
                    if(onDisconnect!=null && onRemove!=null) SettingsDivider()
                    if(onRemove!=null) SettingsActionRow(
                        "Remove host",ChromeIcon.DELETE,enabled=!busy,destructive=true,
                    ) {
                        focus.clearFocus()
                        confirmation=ServerConfirmation.REMOVE
                    }
                }
            }
        }
        Button(onClick={if(invitation && busy) pairJob?.cancel() else if(invitation) {focus.clearFocus();pair(endpoint)} else save()},enabled=invitation || (normalized!=null && !busy && (!paired || server?.endpoint==normalized)),
            modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(top=4.dp,bottom=16.dp).heightIn(min=48.dp)) {
            Text(if(invitation) {if(busy) "Cancel pairing" else "Pair"} else if(adding) {
                if(busy) "Connecting…" else "Connect"
            } else if(busy) "Saving…" else "Save",style=PreferenceType.row)
        }
    }
    if(server!=null) confirmation?.let {action->
        ServerConfirmationSheet(server,action,hazeState,onCancel={confirmation=null},onConfirm={
            confirmation=null
            when(action) {
                ServerConfirmation.DISCONNECT -> onDisconnect?.invoke()
                ServerConfirmation.REMOVE -> {
                    onRemove?.invoke()
                    onClose()
                }
            }
        })
    }
}

@Composable internal fun ServerEditorTailscaleStatus(state: String,enabled: Boolean,modifier: Modifier=Modifier,
    onManage: ()->Unit) {
    val colors=MaterialTheme.colorScheme
    val action=when(state) {
        "Off" -> "Set up"
        "Running" -> "Manage"
        "NeedsLogin" -> "Sign in"
        else -> "Open Tailscale"
    }
    val touchTarget=modifier.heightIn(min=48.dp)
        .clickable(enabled=enabled,role=Role.Button,onClickLabel=action,onClick=onManage).padding(vertical=6.dp)
    val actionTint=if(enabled) colors.primary else colors.onSurface.copy(alpha=.38f)
    if(state=="Running") {
        Box(touchTarget,contentAlignment=Alignment.BottomEnd) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                HostReadyLabel()
                Text(action,style=PreferenceType.detail.copy(fontWeight=FontWeight.SemiBold),color=actionTint)
            }
        }
        return
    }
    Column(touchTarget,verticalArrangement=Arrangement.spacedBy(2.dp,Alignment.CenterVertically),
        horizontalAlignment=Alignment.End) {
        if(state!="Off") Text(tailscaleStatusLabel(state),style=PreferenceType.detail,
            color=colors.onSurfaceVariant,textAlign=TextAlign.End)
        Text(action,style=PreferenceType.detail,color=actionTint,textAlign=TextAlign.End)
    }
}

@Composable internal fun HostReadyLabel() {
    val green=hostSuccessTint()
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        HostSuccessCheck(green)
        Text("Ready",style=PreferenceType.detail,color=green)
    }
}

@Composable private fun hostSuccessTint() =
    if(LocalTerminalPalette.current.dark) Color(0xff73cd87) else Color(0xff217638)

@Composable private fun HostSuccessCheck(tint: Color) {
    Box(Modifier.size(16.dp).border(1.dp,tint,CircleShape),contentAlignment=Alignment.Center) {
        ChromeSymbol(ChromeIcon.CHECK,Modifier.size(10.dp),tint)
    }
}

@Composable private fun HostFormError(title: String,detail: String?=null) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().semantics {liveRegion=LiveRegionMode.Polite},
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.Top) {
        Box(Modifier.padding(top=2.dp).size(15.dp).border(1.dp,colors.error,CircleShape),
            contentAlignment=Alignment.Center) {
            Text("!",style=PreferenceType.detail,color=colors.error,modifier=Modifier.clearAndSetSemantics {})
        }
        Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(title,style=PreferenceType.section,color=colors.error)
            detail?.let {Text(it,style=PreferenceType.detail,color=colors.onSurfaceVariant)}
        }
    }
}

@Composable private fun ServerUrlStatus(status: ServerUrlCheck,onRetry: ()->Unit,canRetry: Boolean) {
    val colors=MaterialTheme.colorScheme
    val green=hostSuccessTint()
    when(status) {
        ServerUrlCheck.Editing -> Text("HTTPS address or ssh://user@host",style=PreferenceType.detail)
        ServerUrlCheck.SshHostKeyChanged -> HostFormError("SSH host key changed",
            "Verify the new fingerprint with your host before connecting.")
        is ServerUrlCheck.Error -> {
            HostFormError("Can’t reach host","${status.reason}. ${serverCheckAdvice(status.reason)}")
            if(canRetry) TextButton(onClick=onRetry) {Text("Retry check",style=PreferenceType.section)}
        }
        else -> Row(Modifier.semantics {liveRegion=LiveRegionMode.Polite},
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            when(status) {
                ServerUrlCheck.Checking -> {
                    CircularProgressIndicator(Modifier.size(14.dp),strokeWidth=1.5.dp,color=colors.onSurfaceVariant)
                    Text("Checking…",style=PreferenceType.detail,color=colors.onSurfaceVariant)
                }
                is ServerUrlCheck.Reachable -> {
                    HostSuccessCheck(green)
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(color=green)) {append("Reachable")}
                        if(status.version.isNotBlank()) withStyle(SpanStyle(color=colors.onSurfaceVariant)) {
                            append(" · Rex ${status.version}")
                        }
                    },style=PreferenceType.detail)
                }
                ServerUrlCheck.VerifySshHost -> Text("Verify the SSH fingerprint when connecting",style=PreferenceType.detail)
                ServerUrlCheck.LocalNetworkPermission -> Text("Local network access is needed to check this host",style=PreferenceType.detail)
                else -> Unit
            }
        }
    }
}

private enum class ServerConfirmation(val label: String) { DISCONNECT("Disconnect"), REMOVE("Remove") }

@Composable private fun ServerConfirmationSheet(
    server: ServerProfile,action: ServerConfirmation,hazeState: HazeState?,onCancel: ()->Unit,onConfirm: ()->Unit,
) {
    ConfirmationDrawer("${action.label} host?",
        if(action==ServerConfirmation.REMOVE) "Cancel removing host" else "Cancel disconnecting host",
        subject=server.label,message=when(action) {
            ServerConfirmation.DISCONNECT -> "Disconnect this phone from the host. Its sessions keep running."
            ServerConfirmation.REMOVE -> "Remove this host from the saved list on this phone."
        },confirmLabel=action.label,enabled=true,hazeState=hazeState,onCancel=onCancel,onConfirm=onConfirm,
        destructive=action==ServerConfirmation.REMOVE,nested=true)
}
