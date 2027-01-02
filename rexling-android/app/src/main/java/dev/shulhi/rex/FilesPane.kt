package dev.shulhi.rex

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class BrowserLocation(val target: FileDownloadTarget, val directory: Boolean)

internal data class FilesWorkspace(val server: ServerProfile, val session: String, val browsers: Set<String>, val downloads: FileDownloads, val targets: MutableMap<String,BrowserLocation>, val textSize: Float, val eyePane: String?, val openActivity: () -> Unit,
    val topMenuPane: String?=null, val onMenu: ()->Unit={}, val onPaneControls: (()->Unit)?=null,
    val hideHeaderButtons: Boolean=false, val actionsInPane: Boolean=false,
    val onUpload: (FileDownloadTarget)->Unit={}, val refresh: Map<String,Int> = emptyMap(),
    val dockLeft: MutableState<Float?>?=null, val tabLeft: MutableState<Float?>?=null)
internal val LocalFilesWorkspace = compositionLocalOf<FilesWorkspace?> { null }
private data class FileRow(val name: String, val file: Boolean, val bytes: Long?, val modified: java.time.Instant?)
private data class Folder(val path: String, val shell: String, val entries: List<FileRow>, val truncated: Boolean)

@Composable internal fun FilesPane(workspace: FilesWorkspace, id: String, focused: Boolean, topInset: Dp, bottomInset: Dp, compactHeader: Boolean = false, activate: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var destination by rememberSaveable(id) { mutableStateOf("") }
    var folder by remember(id) { mutableStateOf<Folder?>(null) }
    var problem by remember { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf(false) }
    val input = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf("") }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var selected by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var hostSearch by remember(destination, id) { mutableStateOf(false) }
    val prefix = if (hostSearch && search) query else ""
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(workspace.server.endpoint, workspace.session, id, destination, attempt, prefix, workspace.refresh[id]) {
        if (prefix.isNotEmpty()) delay(250)
        busy = true
        problem = ""
        try {
            folder = withContext(Dispatchers.IO) {
                val data = JSONObject(NativeBridge.browserFolder(workspace.server.endpoint, workspace.session, id, destination, prefix))
                check(!data.has("error")) { data.optString("error") }
                val entries = data.optJSONArray("entries")
                val rows = List(entries?.length() ?: 0) { index ->
                    val entry = entries!!.getJSONObject(index)
                    FileRow(entry.getString("name"), entry.optBoolean("file"),
                        entry.optLong("size",-1).takeIf { it>=0 },
                        entry.optString("modified_at").takeIf {it.isNotBlank()}?.let {
                            runCatching {java.time.Instant.parse(it)}.getOrNull()
                        })
                }.sortedWith(compareBy<FileRow> { it.file }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name })
                Folder(data.getString("path"), data.getString("block"), rows, data.optBoolean("truncated"))
            }
            if (folder?.truncated == true) hostSearch = true
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (error: Exception) { problem = error.localizedMessage ?: "Could not open this folder." }
        finally { busy = false }
    }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { loading = false; if (busy) { delay(300); loading = true } }
    val path = folder?.path.orEmpty()
    LaunchedEffect(path) { if(path.isNotEmpty()) listState.scrollToItem(0) }
    val target = selected?.let { name -> folder?.let { FileDownloadTarget(workspace.server,workspace.session,it.shell,path.trimEnd('/')+"/"+name) } }
    val location = when {
        target != null -> BrowserLocation(target,false)
        folder != null && problem.isEmpty() && !busy && (destination.isEmpty() || destination==path) ->
            BrowserLocation(FileDownloadTarget(workspace.server,workspace.session,id,path),true)
        else -> null
    }
    DisposableEffect(workspace.targets,id,location) {
        if(location!=null) workspace.targets[id]=location
        onDispose { workspace.targets.remove(id) }
    }
    fun navigate(next: String) { activate(); selected = null; query = ""; search = false; destination = next; attempt++ }
    BackHandler(focused && (selected != null || search || path.length > 1)) {
        if (selected != null) selected = null else if (search) { search = false; query = "" }
        else navigate(path.substringBeforeLast('/').ifEmpty { "/" })
    }
    val density = LocalDensity.current
    var paneLeft by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(Modifier.fillMaxSize().background(scheme.surface)
        .onGloballyPositioned { paneLeft = it.positionInRoot().x }) {
        val contentStart = workspace.tabLeft?.value?.let { with(density) { (it-paneLeft).toDp() } }
            ?.takeIf { it >= 0.dp && it < maxWidth/2 } ?: DockHorizontalInset
        val headerStart = if (compactHeader) 8.dp else contentStart
        val listStart = if (compactHeader) 6.dp else (contentStart-6.dp).coerceAtLeast(0.dp)
        val compact = maxWidth < 360.dp
        val stackedMetadata = maxWidth < 258.dp
        val showEye = workspace.eyePane == id
        val showMenu = workspace.topMenuPane == id
        val folderButtons = target == null && !workspace.hideHeaderButtons
        val buttonSize = if (compactHeader) 36.dp else 44.dp
        val compactMenuWidth = if (compactHeader) (maxWidth-16.dp).coerceIn(1.dp,200.dp) else null
        val iconSize = buttonSize / 2
        val buttonCount = (if (folderButtons) 2 else 0) + (if (showEye) 1 else 0) + (if (showMenu) 1 else 0)
        val buttonWidth = buttonSize * buttonCount + 2.dp * (buttonCount - 1).coerceAtLeast(0)
        val searching = search && target == null
        val inputGap = if (searching && buttonCount > 0) 8.dp else 0.dp
        val pathHeight = if (searching) buttonSize else 28.dp
        val stackedHeader = maxWidth - headerStart - 8.dp - buttonWidth - inputGap < 104.dp && buttonCount > 0
        val headerHeight = topInset + buttonSize + if (stackedHeader) pathHeight + inputGap else 0.dp
        if(target!=null) {
            FilePreview(target,workspace.downloads,workspace.textSize,Modifier.fillMaxSize().padding(top=headerHeight),bottomInset,
                onClose={selected=null})
        } else if(problem.isNotEmpty()) {
            Column(Modifier.padding(top=headerHeight)) {
            Text(problem,Modifier.padding(14.dp),color=scheme.onSurface)
            TextButton(onClick={attempt++}) {Text("Retry")}
            }
        } else if(loading) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {WorkingTile(Modifier.size(36.dp),scheme.primary)}
        else if(!busy) {
            val rows=remember(folder,hidden,query) {folder?.entries.orEmpty().filter {(hidden || !it.name.startsWith('.')) && it.name.contains(query,true)}}
            val showSize=remember(rows) {rows.any {it.bytes!=null}}
            val showModified=remember(rows) {rows.any {it.modified!=null}}
            val context=androidx.compose.ui.platform.LocalContext.current
            val locale=androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            val dateFormat=remember(locale,compact,context) {
                java.text.SimpleDateFormat(
                    android.text.format.DateFormat.getBestDateTimePattern(
                        locale,
                        if(compact) "MMMd" else if(android.text.format.DateFormat.is24HourFormat(context)) "MMMdHm" else "MMMdhm"
                    ),locale)
            }
            val hasColumnHeader = !stackedMetadata && (showSize || showModified)
            Column(Modifier.fillMaxSize().padding(start=listStart,end=6.dp,
                top=headerHeight + if(hasColumnHeader) 8.dp else 2.dp)) {
                if(hasColumnHeader) {
                    FileColumns(Modifier.heightIn(min=26.dp),compact,stackedMetadata,"Size".takeIf {showSize},"Modified".takeIf {showModified}) {
                        Spacer(Modifier.width(16.dp))
                        Text("Name",style=ExpressiveType.detail,color=scheme.secondary)
                    }
                }
                LazyColumn(modifier=Modifier.fillMaxSize(),state=listState,contentPadding=PaddingValues(bottom=bottomInset + 16.dp)) {
                    if(folder?.truncated==true) item {Text("Too many files. Type the start of a name to narrow the list.",Modifier.padding(12.dp),fontSize=15.sp)}
                    if(rows.isEmpty() && folder?.truncated!=true) item {Text(if(query.isEmpty()) "This folder is empty." else "Nothing matches.",Modifier.padding(12.dp),fontSize=15.sp)}
                    items(rows,key={it.name}) { row ->
                        val size=row.bytes?.let {android.text.format.Formatter.formatShortFileSize(context,it)}
                        val modified=row.modified?.let {dateFormat.format(java.util.Date.from(it))}
                        FileColumns(Modifier.clip(RoundedCornerShape(22.dp)).clickable {
                            activate()
                            if(row.file) { selected=row.name;input?.hide() } else navigate(path.trimEnd('/')+"/"+row.name)
                        }.heightIn(min=38.dp),compact,stackedMetadata,size.orEmpty().takeIf {showSize},modified.orEmpty().takeIf {showModified}) {
                            ChromeSymbol(if(row.file) ChromeIcon.FILE else ChromeIcon.FOLDER,Modifier.size(16.dp),
                                if(row.file) scheme.secondary else scheme.onSurface)
                            Text(row.name,fontSize=14.sp,lineHeight=18.sp,fontWeight=FontWeight.Medium,
                                maxLines=1,overflow=TextOverflow.MiddleEllipsis,color=scheme.onSurface)
                        }
                    }
                }
            }
        }
        if(bottomInset>8.dp) DockContentFade(scheme.surface,bottomInset)
        Column(Modifier.align(Alignment.TopCenter)) {
            Spacer(Modifier.fillMaxWidth().height(topInset).background(scheme.surface))
            val pathContent: @Composable () -> Unit = {
                if (searching) BasicTextField(query,{query=it},Modifier.fillMaxWidth().height(buttonSize).clip(RoundedCornerShape(50))
                    .background(scheme.surfaceVariant),singleLine=true,
                    textStyle=LocalTextStyle.current.copy(color=scheme.onSurface,fontSize=15.sp),
                    decorationBox={field -> Box(Modifier.fillMaxSize().padding(horizontal=12.dp),contentAlignment=Alignment.CenterStart) {
                        if(query.isEmpty()) Text("Find a file",fontSize=15.sp,maxLines=1,color=scheme.secondary)
                        field()
                    }})
                else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    val parts=(target?.path ?: path).split('/').filter { it.isNotEmpty() }
                    if(parts.isEmpty()) Text("/",color=scheme.secondary)
                    for (index in (parts.size-(if(compact) 2 else 3)).coerceAtLeast(0) until parts.size) {
                        val last=index==parts.lastIndex
                        Text(parts[index]+if(last) "" else " / ",Modifier.weight(1f,fill=false).clickable {
                            if(target==null || !last) navigate("/"+parts.take(index+1).joinToString("/"))
                        },fontSize=15.sp,lineHeight=20.sp,fontWeight=if(last) FontWeight(550) else FontWeight(450),
                            color=if(last) scheme.onSurface else scheme.secondary,maxLines=1,overflow=if(last) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().background(scheme.surface).padding(start=headerStart,end=8.dp)) {
                if(stackedHeader) {
                    Box(Modifier.fillMaxWidth().height(pathHeight),contentAlignment=Alignment.CenterStart) { pathContent() }
                    Spacer(Modifier.height(inputGap))
                }
                Row(Modifier.fillMaxWidth().height(buttonSize).then(if (buttonWidth > this@BoxWithConstraints.maxWidth - headerStart - 8.dp) Modifier.horizontalScroll(rememberScrollState()) else Modifier),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.End) {
                    if(!stackedHeader) {
                        Box(Modifier.weight(1f)) { pathContent() }
                        Spacer(Modifier.width(inputGap))
                    }
                    if (folderButtons) {
                        ExpressiveIcon(ChromeIcon.FILTER,"View files",{menu=true},Modifier.size(buttonSize),
                            fill=if(hidden) scheme.primary else scheme.surfaceContainer,
                            ink=if(hidden) scheme.onPrimary else scheme.onSurface,
                            shape=RoundedCornerShape(22.dp,7.dp,7.dp,22.dp),iconSize=iconSize)
                        Spacer(Modifier.width(2.dp))
                        ExpressiveIcon(ChromeIcon.SEARCH,"Find a file",{search=!search;query="";selected=null},Modifier.size(buttonSize),scheme.surfaceContainer,
                            shape=if(showEye || showMenu) RoundedCornerShape(7.dp) else RoundedCornerShape(7.dp,22.dp,22.dp,7.dp),iconSize=iconSize)
                    }
                    if(folderButtons && (showEye || showMenu)) Spacer(Modifier.width(2.dp))
                    ExpressiveTopActions(showEye,showMenu,workspace.openActivity,workspace.onMenu,
                        onPaneControls=workspace.onPaneControls,joinedStart=folderButtons,buttonSize=buttonSize)
                    if(folderButtons) Box(Modifier.width(0.dp).height(buttonSize)) {
                        FilterPopup(menu,{menu=false},compactWidth=compactMenuWidth) {
                            FilterOption("Show hidden files",hidden,onClick={hidden=!hidden},compact=compactHeader) {
                                ChromeSymbol(ChromeIcon.EYE,Modifier.size(if(compactHeader) 18.dp else 21.dp),scheme.onSurface)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.fillMaxWidth().height(6.dp).background(
                Brush.verticalGradient(listOf(scheme.surface, scheme.surface.copy(alpha=0f)))))
        }
        if(workspace.actionsInPane && focused && location!=null) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end=DockHorizontalInset,bottom=bottomInset)) {
                BrowserActionButton(location,workspace.downloads,workspace.onUpload,compactMenuWidth=compactMenuWidth)
            }
        }
    }
}

@Composable internal fun BrowserActionButton(location: BrowserLocation, downloads: FileDownloads,
    onUpload: (FileDownloadTarget)->Unit, joined: Boolean=false, compactMenuWidth: Dp?=null) {
    val compact=compactMenuWidth!=null
    val directory=location.directory
    val transferIcon=if(directory) ChromeIcon.UPLOAD else ChromeIcon.DOWNLOAD
    val target=location.target
    var expanded by remember(location) {mutableStateOf(false)}
    val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
    Box {
        DockPrimaryAction(transferIcon,
            if(directory) "Folder actions" else "File actions",{expanded=true},joined=joined,
            modifier=if(compact) Modifier.size(36.dp) else Modifier,
            iconSize=if(compact) 18.dp else 24.dp,shapeOverride=if(compact) RoundedCornerShape(12.dp) else null)
        if(expanded) Popup(AboveTriggerEnd,onDismissRequest={expanded=false},properties=PopupProperties(focusable=true)) {
            val radius=if(compact) 14.dp else 18.dp
            val inset=4.dp
            KeyboardPopupPanel(Modifier.padding(bottom=4.dp).widthIn(min=compactMenuWidth?.coerceAtMost(172.dp) ?: 200.dp)
                .width(IntrinsicSize.Max),RoundedCornerShape(radius)) {
                Column(Modifier.padding(inset).clip(RoundedCornerShape(radius-inset))) {
                    TerminalMenuItem(if(directory) "Upload" else "Download",transferIcon,compact=compact) {
                        expanded=false
                        if(directory) onUpload(target) else downloads.offer(target)
                    }
                    TerminalMenuItem(if(directory) "Copy directory path" else "Copy file path",ChromeIcon.COPY,compact=compact) {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(target.path))
                        expanded=false
                    }
                }
            }
        }
    }
}

@Composable private fun FileColumns(modifier: Modifier,compact: Boolean,stacked: Boolean,size: String?,modified: String?,name: @Composable RowScope.()->Unit) {
    val muted=MaterialTheme.colorScheme.secondary
    val detail=ExpressiveType.detail.copy(fontSize=12.sp,lineHeight=15.sp,fontFeatureSettings="tnum")
    if(stacked) {
        Column(modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=3.dp),verticalArrangement=Arrangement.Center) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp),content=name)
            val metadata=listOfNotNull(size?.takeIf { it.isNotBlank() },modified?.takeIf { it.isNotBlank() }).joinToString(" · ")
            if(metadata.isNotEmpty()) Text(metadata,Modifier.padding(start=22.dp),style=detail,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        return
    }
    Row(modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp),content=name)
        if(size!=null) {
            Spacer(Modifier.width(8.dp))
            Text(size,Modifier.width(46.dp),style=detail,color=muted,
                textAlign=androidx.compose.ui.text.style.TextAlign.End,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        if(modified!=null) {
            Spacer(Modifier.width(8.dp))
            Text(modified,Modifier.width(if(compact) 54.dp else 90.dp),style=detail,color=muted,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}
