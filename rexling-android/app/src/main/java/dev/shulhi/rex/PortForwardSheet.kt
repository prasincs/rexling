package dev.shulhi.rex

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PortForwardSheet(servers: List<ForwardServer>,selectedServer: String,hazeState: HazeState?,onClose: ()->Unit,onStart: ((String)->Unit)?=null,
    onAdd: (ForwardServer,String,Int,Int)->Unit) {
    val context=LocalContext.current
    var editing by remember {mutableStateOf(false)}
    val listState=rememberLazyListState()
    val canAdd=servers.any {it.connected && it.session.isNotBlank()} && PortForwards.items.size<64
    val subtitle="All servers · ${PortForwards.items.count {it.running}} running"
    if(!editing) SettingsDrawer("Port forwards","Close port forwards",onClose,hazeState,subtitle=subtitle,
        scrollUnderHeader=PortForwards.notice==null && PortForwards.items.isNotEmpty(),headerActions={
        ChromeButton(ChromeIcon.ADD,"Forward port",enabled=canAdd) {editing=true}
    }) {
        PortForwards.notice?.let {notice->
            Text(notice,Modifier.padding(horizontal=16.dp,vertical=8.dp),style=PreferenceType.detail,color=MaterialTheme.colorScheme.error)
            TextButton(onClick={PortForwards.notice=null}) {Text("Dismiss")}
        }
        if(PortForwards.items.isEmpty()) {
            Text("Tap a localhost link, long-press a web link and choose Forward via Rex, or add a forward.",Modifier.padding(16.dp),style=PreferenceType.detail)
            TextButton(onClick={editing=true},enabled=canAdd,modifier=Modifier.padding(horizontal=8.dp)) {Text("Forward port",style=PreferenceType.section)}
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max=440.dp),state=listState,contentPadding=PaddingValues(start=16.dp,end=16.dp,top=LocalSettingsHeaderInset.current+8.dp,bottom=28.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            PortForwards.items.groupBy {it.serverId.ifBlank {it.endpoint}}.forEach {(serverId,entries)->
                item(key="server:$serverId") {
                    val server=servers.firstOrNull {it.profile.id==serverId}
                    val profile=server?.profile
                    Row(Modifier.fillMaxWidth().padding(top=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        ServerGlyph(profile?.icon ?: ServerIcon.GLOBE,Modifier.size(16.dp),offline=server?.connected==false)
                        Text(profile?.label ?: entries.first().server,style=PreferenceType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(entries,key={it.id}) {item->
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.45f),RoundedCornerShape(12.dp)).padding(start=4.dp,end=0.dp,top=4.dp,bottom=4.dp)) {
                        Row(Modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                            val stateColor=when(item.phase) {
                                "active"->MaterialTheme.colorScheme.primary
                                "connecting","reconnecting"->Color(0xFFD69B42)
                                "failed"->MaterialTheme.colorScheme.error
                                else->MaterialTheme.colorScheme.outline
                            }
                            Box(Modifier.size(48.dp),contentAlignment=Alignment.Center) {
                                IconButton(onClick={
                                    if(item.running) PortForwards.stop(context,item.id) else (onStart ?: {id: String->PortForwards.requestStart(context,id)})(item.id)
                                },modifier=Modifier.fillMaxSize().semantics {contentDescription=if(item.running) "Stop" else "Start"}) {
                                    Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha=.09f)),contentAlignment=Alignment.Center) {
                                        ChromeSymbol(if(item.running) ChromeIcon.STOP else ChromeIcon.PLAY,Modifier.size(19.dp),color=MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.size(6.dp).background(stateColor,CircleShape).semantics {contentDescription="Forward ${item.phase}"})
                            Spacer(Modifier.width(6.dp))
                            Text("${item.boundPort.takeIf {it>0} ?: "auto"}",style=PreferenceType.row.copy(fontFamily=MonoUi),color=MaterialTheme.colorScheme.onSurface)
                            ChromeSymbol(ChromeIcon.RIGHT,Modifier.padding(horizontal=4.dp).size(16.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(item.target,Modifier.weight(1f),style=PreferenceType.row.copy(fontFamily=MonoUi),color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Spacer(Modifier.width(8.dp))
                            IconButton(onClick={PortForwards.remove(context,item.id)},modifier=Modifier.size(48.dp).semantics {contentDescription="Remove forward to ${item.target}"}) {
                                ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(18.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if(item.error.isNotBlank()) Text(item.error,Modifier.padding(start=68.dp,bottom=4.dp),style=PreferenceType.detail,color=MaterialTheme.colorScheme.error)
                        if(item.address.isNotBlank() && item.phase=="active") Row(Modifier.padding(start=68.dp).height(32.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(item.url,Modifier.weight(1f),style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                            TextButton(onClick={PortForwards.openBrowser(context,item.url)},modifier=Modifier.height(32.dp),contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)) {Text("Open",style=PreferenceType.detail)}
                            IconButton(onClick={
                                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Forwarded URL",item.url))
                            },modifier=Modifier.width(48.dp).height(32.dp).semantics {contentDescription="Copy forwarded URL"}) {
                                ChromeSymbol(ChromeIcon.COPY,Modifier.size(19.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    if(editing) ForwardEditor(servers,selectedServer,onClose={editing=false}) {target,host,port,local->editing=false;onAdd(target,host,port,local)}
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ForwardEditor(
    servers: List<ForwardServer>,selectedServer: String,onClose: ()->Unit,onSave: (ForwardServer,String,Int,Int)->Unit,
) {
    var serverId by remember {
        val available=servers.filter {it.connected && it.session.isNotBlank()}
        mutableStateOf((available.firstOrNull {it.profile.id==selectedServer} ?: available.firstOrNull())?.profile?.id)
    }
    var serverMenu by remember {mutableStateOf(false)}
    val server=servers.firstOrNull {it.profile.id==serverId}
    var host by remember {mutableStateOf("127.0.0.1")}
    var port by remember {mutableStateOf("")}
    var local by remember {mutableStateOf("")}
    var error by remember {mutableStateOf<String?>(null)}
    var advanced by remember {mutableStateOf(false)}
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(10.dp)

    fun forward() {
        val remote=port.toIntOrNull()
        val localPort=if(local.isBlank()) remote else local.toIntOrNull()
        val name=host.trim().removeSurrounding("[","]")
        if(remote==null || remote !in 1..65535 || localPort==null || localPort !in 0..65535) error="Enter valid ports from 1 to 65535."
        else if(name.isBlank() || name.length>253 || name.any {it.isWhitespace() || it=='/' || it.isISOControl()}) error="Enter a hostname or IP address."
        else if(server==null || !server.connected || server.session.isBlank()) error="Connect a server first."
        else onSave(server,name,remote,localPort)
    }

    SettingsDrawer("Forward port","Close port forward editor",onClose,
        onBack=onClose,backDescription="Back to port forwards",surfaceColor=colors.surface,showClose=false,
        headerActions={
            Button(::forward,modifier=Modifier.padding(end=8.dp),
                contentPadding=PaddingValues(horizontal=16.dp,vertical=6.dp)) {
                Text("Forward",style=PreferenceType.section)
            }
        }) {
        HorizontalDivider(color=colors.outlineVariant.copy(alpha=.55f))
        Column(Modifier.fillMaxWidth().weight(1f,fill=false).heightIn(max=560.dp)
            .settingsVerticalScroll().padding(horizontal=16.dp).padding(top=12.dp,bottom=28.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            ExposedDropdownMenuBox(serverMenu,{serverMenu=it}) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min=56.dp).menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .clip(shape).border(1.dp,if(serverMenu) colors.primary else colors.outline,shape)
                        .padding(horizontal=14.dp,vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp),
                ) {
                    server?.let {ServerGlyph(it.profile.icon,Modifier.size(20.dp),offline=!it.connected)}
                    Column(Modifier.weight(1f)) {
                        Text("Server",style=PreferenceType.detail,color=colors.onSurfaceVariant)
                        Text(server?.profile?.label ?: "Choose server",style=PreferenceType.body,
                            maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    ChromeSymbol(ChromeIcon.CHEVRON,Modifier.size(20.dp).rotate(if(serverMenu) 180f else 0f),
                        color=colors.onSurfaceVariant)
                }
                ExposedDropdownMenu(serverMenu,{serverMenu=false}) {
                    servers.forEach {target->
                        val available=target.connected && target.session.isNotBlank()
                        DropdownMenuItem(text={Text(target.profile.label+if(available) "" else " · connect first",style=WorkspaceType.menu)},
                            leadingIcon={ServerGlyph(target.profile.icon,Modifier.size(19.dp),offline=!target.connected)},enabled=available,
                            onClick={serverId=target.profile.id;serverMenu=false;error=null})
                    }
                }
            }
            OutlinedTextField(port,{port=it;error=null},Modifier.fillMaxWidth(),label={Text("Remote port")},singleLine=true,
                shape=shape,textStyle=PreferenceType.body.copy(fontFamily=MonoUi),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            TextButton(onClick={advanced=!advanced},contentPadding=PaddingValues(horizontal=12.dp)) {
                Text(if(advanced) "Hide advanced" else "Advanced",style=PreferenceType.row)
            }
            if(advanced) {
                OutlinedTextField(host,{host=it;error=null},Modifier.fillMaxWidth(),label={Text("Remote host")},singleLine=true,
                    shape=shape,textStyle=PreferenceType.body.copy(fontFamily=MonoUi))
                OutlinedTextField(local,{local=it;error=null},Modifier.fillMaxWidth(),label={Text("Phone port")},
                    placeholder={Text("Same as remote port",style=PreferenceType.detail)},
                    supportingText={Text("Use 0 to choose an available port.",style=PreferenceType.detail)},singleLine=true,
                    shape=shape,textStyle=PreferenceType.body.copy(fontFamily=MonoUi),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            }
            error?.let {Text(it,style=PreferenceType.detail,color=colors.error)}
        }
    }
}
