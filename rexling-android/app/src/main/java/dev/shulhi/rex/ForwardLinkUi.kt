package dev.shulhi.rex

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.snapshots.SnapshotStateMap
import kotlin.math.roundToInt
import dev.chrisbanes.haze.HazeState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ForwardRouteDrawer(
    link: ForwardLink,server: ServerProfile,remembered: Boolean,onDismiss: ()->Unit,
    offline: Boolean=false,hazeState: HazeState?=null,onRoute: (LinkRoute, Boolean)->Unit,
) {
    val context=LocalContext.current
    val colors=MaterialTheme.colorScheme
    var rememberRoute by remember(link,server.id) {mutableStateOf(remembered)}
    val target=link.target
    val card=MaterialTheme.shapes.large
    DrawerSheet(onDismiss,hazeState=hazeState) {dismiss->
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
            DrawerHandle(dismiss)
            Column(
                Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(rememberScrollState())
                    .padding(horizontal=16.dp).padding(top=8.dp,bottom=16.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth().background(colors.surfaceVariant,card)
                    .padding(start=12.dp,end=4.dp,top=8.dp,bottom=8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    ChromeSymbol(ChromeIcon.LINK,color=colors.onSurfaceVariant)
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(link.original,fontFamily=MonoUi,fontWeight=FontWeight.Medium,
                            style=PreferenceType.row,maxLines=2,overflow=TextOverflow.Ellipsis)
                        if(link.scheme=="https") Text("Forwarded HTTPS may show a certificate warning.",
                            style=PreferenceType.detail,color=colors.onSurfaceVariant)
                    }
                    ChromeButton(ChromeIcon.COPY,"Copy original link",modifier=Modifier.size(48.dp)) {
                        val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Terminal link",link.original))
                    }
                }
                Spacer(Modifier.height(4.dp))
                ForwardRouteRow("Forward via ${server.label}","Connect to $target",recommended=true,
                    icon={ink->ServerGlyph(server.icon,Modifier.size(22.dp),ink,offline=offline)}) {onRoute(LinkRoute.FORWARD,rememberRoute)}
                ForwardRouteRow("Server localhost","Connect to 127.0.0.1:${link.port} on ${server.label}",
                    icon={ink->ServerGlyph(ServerIcon.SERVER,Modifier.size(22.dp),ink)}) {onRoute(LinkRoute.SERVER_LOCAL,rememberRoute)}
                ForwardRouteRow("Open directly","Use this phone’s network",
                    icon={ink->ChromeSymbol(ChromeIcon.OPEN_EXTERNAL,Modifier.size(22.dp),ink)}) {onRoute(LinkRoute.BROWSER,rememberRoute)}
                Row(Modifier.fillMaxWidth().heightIn(min=52.dp)
                    .toggleable(rememberRoute,role=Role.Checkbox,onValueChange={rememberRoute=it})
                    .padding(horizontal=12.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Checkbox(checked=rememberRoute,onCheckedChange=null)
                    Text("Remember for $target",style=PreferenceType.body)
                }
            }
            FilledTonalButton(onClick=dismiss,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=16.dp)
                .heightIn(min=48.dp)) {
                Text("Cancel",style=PreferenceType.row,fontWeight=FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ForwardRouteRow(
    title: String,detail: String,recommended: Boolean=false,icon: @Composable (Color)->Unit,onClick: ()->Unit,
) {
    val colors=MaterialTheme.colorScheme
    val shape=MaterialTheme.shapes.large
    Row(Modifier.fillMaxWidth().clip(shape)
        .then(Modifier.background(if(recommended) colors.surfaceContainerHighest else colors.surfaceVariant))
        .clickable(role=Role.Button,onClick=onClick).padding(12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(42.dp).background(if(recommended) colors.primary else colors.surfaceVariant.copy(alpha=.6f),
            RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
            icon(if(recommended) colors.onPrimary else colors.onSurface)
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(title,Modifier.align(Alignment.CenterVertically),style=PreferenceType.row,fontWeight=FontWeight.SemiBold)
                if(recommended) Text("Recommended",Modifier.align(Alignment.CenterVertically)
                    .background(colors.primary.copy(alpha=.12f),RoundedCornerShape(50)).padding(horizontal=7.dp),
                    style=PreferenceType.section,color=colors.primary)
            }
            Text(detail,style=PreferenceType.detail,color=colors.onSurfaceVariant)
        }
    }
}

internal val LocalWorkspaceNoticeObstacles=staticCompositionLocalOf<SnapshotStateMap<Any,Rect>?> {null}
internal object FloatingControlsNoticeAnchor
internal object PaneIndicatorNoticeAnchor

@Composable internal fun Modifier.workspaceNoticeObstacle(anchor: Any?=null,verticalInset: Dp=0.dp): Modifier {
    val obstacles=LocalWorkspaceNoticeObstacles.current ?: return this
    val key=anchor ?: remember {Any()}
    val verticalInsetPx=with(LocalDensity.current) {verticalInset.toPx()}
    DisposableEffect(obstacles,key) {onDispose {obstacles.remove(key)}}
    return onGloballyPositioned {
        val bounds=it.boundsInWindow()
        obstacles[key]=Rect(bounds.left,bounds.top+verticalInsetPx,bounds.right,bounds.bottom-verticalInsetPx)
    }
}

/** Find the lowest position in the trailing column that fits the notice group. */
internal fun transferNoticeLift(notice: Rect,workspaceTop: Float,obstacles: Collection<Rect>,gap: Float): Float {
    if(notice.isEmpty) return 0f
    val columnObstacles=obstacles.filter {
        !it.isEmpty && it.right+gap>notice.left && it.left-gap<notice.right
    }
    val highestBottom=minOf(notice.bottom,workspaceTop+notice.height)
    var bottom=notice.bottom
    while(bottom>highestBottom) {
        val next=columnObstacles.filter {it.top-gap<bottom && it.bottom+gap>bottom-notice.height}
            .minOfOrNull {it.top-gap} ?: break
        bottom=next.coerceAtLeast(highestBottom)
    }
    return notice.bottom-bottom
}

/** Place transfer notices above the workspace's measured bottom bar. */
@Composable internal fun BoxScope.WorkspaceTransferNotices(hazeState: HazeState?,endInset: Dp=0.dp,
    upload: @Composable ()->Unit={}) {
    val obstacles=LocalWorkspaceNoticeObstacles.current
    var area by remember {mutableStateOf(Rect.Zero)}
    var anchor by remember {mutableStateOf(Rect.Zero)}
    Box(Modifier.matchParentSize().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom+WindowInsetsSides.Horizontal))
        .padding(start=12.dp,end=12.dp+endInset,top=8.dp,bottom=12.dp)
        .onGloballyPositioned {area=it.boundsInWindow()}) {
        Box(Modifier.align(Alignment.BottomEnd).onGloballyPositioned {anchor=it.boundsInWindow()}) {
            Column(Modifier.offset {
                if(area.isEmpty || anchor.isEmpty || obstacles==null) return@offset IntOffset.Zero
                val indicator=obstacles[PaneIndicatorNoticeAnchor]?.takeUnless {it.isEmpty}
                val alignmentOffset=indicator?.let {it.bottom-anchor.bottom} ?: 0f
                val aligned=anchor.translate(Offset(0f,alignmentOffset))
                val lift=transferNoticeLift(aligned,area.top,obstacles.values,8.dp.toPx())
                IntOffset(0,(alignmentOffset-lift).roundToInt())
            },horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                upload()
                ForwardLinkUi(hazeState=hazeState)
            }
        }
    }
}

@Composable internal fun ForwardLinkUi(modifier: Modifier=Modifier,hazeState: HazeState?=null) {
    val context=LocalContext.current
    val message=PortForwards.linkNotice
    LaunchedEffect(message) {
        if(message?.autoOpen==true) {
            if((context as? ComponentActivity)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true)
                PortForwards.openBrowser(context,message.url)
            if(PortForwards.linkNotice==message) PortForwards.linkNotice=message.copy(autoOpen=false)
        } else if(message!=null && (message.url.isNotBlank() || message.error.isNotBlank())) {
            delay(10_000)
            if(PortForwards.linkNotice==message) PortForwards.linkNotice=null
        }
    }
    if(message!=null) {
        val ready=message.url.isNotBlank() && message.error.isBlank()
        val record=PortForwards.items.firstOrNull {it.id==message.id}
        val colors=MaterialTheme.colorScheme
        val ink=colors.onSurface
        val action=noticeActionInk(colors,LocalTerminalPalette.current.dark)
        val label=when {
            ready->"Forwarding ${record?.target ?: message.url.substringAfter("://").substringBefore('/')}"
            PortForwards.conflict?.id==message.id->"Choose a phone port"
            else->"Starting forward…"
        }
        val failed=message.error.isNotBlank()
        TransferNoticeSurface(modifier,hazeState,container=colors.surfaceVariant.takeIf {failed},ink=ink,
            title="Port forwarding",shape=if(failed) NoticeCardShape else CircleShape) {
            if(message.error.isNotBlank()) {
                TransferFailureContent("Forwarding failed",message.error,ChromeIcon.RIGHT,colors.error,
                    ink,"Dismiss forwarding notice",PortForwards::dismissLinkNotice)
            } else {
                Row(Modifier.padding(start=8.dp,end=2.dp).heightIn(min=32.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(!ready && PortForwards.conflict==null)
                        CircularProgressIndicator(Modifier.size(14.dp),strokeWidth=2.dp)
                    else ChromeSymbol(ChromeIcon.RIGHT,Modifier.size(14.dp),color=action)
                    Text(label,Modifier.weight(1f,fill=false).clip(RoundedCornerShape(4.dp))
                        .clickable(enabled=ready,role=Role.Button,onClick={PortForwards.openBrowser(context,message.url)})
                        .semantics {contentDescription=if(ready) "Open forwarded link" else "Forwarding status"},
                        style=UploadPillText,color=ink,maxLines=Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)
                    if(ready) IconButton(onClick={
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Forwarded link",message.url))
                    },modifier=Modifier.size(32.dp).semantics {contentDescription="Copy forwarded link"}) {
                        ChromeSymbol(ChromeIcon.COPY,Modifier.size(13.dp),color=action)
                    }
                    IconButton(onClick={PortForwards.dismissLinkNotice()},modifier=Modifier.size(32.dp).semantics {contentDescription="Dismiss forwarding notice"}) {
                        ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(13.dp),color=ink.copy(alpha=.6f))
                    }
                }
            }
        }
    }
    val conflict=PortForwards.conflict
    val target=PortForwards.items.firstOrNull {it.id==conflict?.id}
    if(conflict!=null && target!=null) {
        val owner=PortForwards.items.firstOrNull {it.id==conflict.owner}
        RexAlertDialog(onDismissRequest={PortForwards.cancelConflict()},title={Text("Phone port ${target.localPort} is unavailable",style=PreferenceType.title)},
            text={Text(if(owner!=null) "${owner.server} is forwarding ${owner.target} on this port. Choose another port, or stop that forward and reuse the port."
                else "This port is reserved or in use by another app. Rexling can choose an available phone port.",style=PreferenceType.body)},
            confirmButton={Column(horizontalAlignment=Alignment.End) {
                TextButton(onClick={PortForwards.resolve(context,false)}) {Text("Choose another port")}
                if(owner!=null) TextButton(onClick={PortForwards.resolve(context,true)}) {Text("Stop other forward & use port")}
            }},dismissButton={TextButton(onClick={PortForwards.cancelConflict()}) {Text("Cancel")}})
    }
}
