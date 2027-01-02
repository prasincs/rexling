package dev.shulhi.rex

import com.kyant.backdrop.Backdrop
import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val TopNoticeText @Composable get()=ExpressiveType.group
private val CompactNoticeHeight=30.dp

internal enum class ConnectionNoticeKind(val title: String) {
    CONNECTING("Connecting…"),
    RECONNECTING("Reconnecting…"),
    RESUMING_PANE("Reconnecting pane…"),
    OPENING_PANE("Opening pane…"),
    OPENING_SESSION("Opening session…"),
    WAITING_FOR_HOST("Waiting for host…"),
    FAILED("Connection failed"),
    TAILSCALE_STARTING("Waiting for Tailscale…"),
    TAILSCALE_FAILED("Tailscale unavailable"),
    OFFLINE("Waiting for network"),
    PERMISSION("Local network access");

    val working get() = this == CONNECTING || this == RECONNECTING || this == RESUMING_PANE || this == OPENING_PANE ||
        this == OPENING_SESSION || this == WAITING_FOR_HOST || this == TAILSCALE_STARTING
    val failed get() = this == FAILED || this == TAILSCALE_FAILED
}

internal data class ConnectionFeedback(val kind: ConnectionNoticeKind, val detail: String? = null)

internal fun connectionFeedback(
    phase: String, network: Boolean?, error: String = "", timedOut: Boolean = false,
    tailnet: BuiltInTailnetState? = null, retrying: Boolean = false,
): ConnectionFeedback? {
    if (phase == "local_network_permission") {
        return ConnectionFeedback(ConnectionNoticeKind.PERMISSION, "Allow local network access to connect.")
    }
    if (phase !in listOf("connecting", "reconnecting", "error")) return null
    if (network == false) {
        return ConnectionFeedback(ConnectionNoticeKind.OFFLINE, "Your phone is offline.")
    }
    if (retrying) {
        val kind = if (tailnet != null && tailnet != BuiltInTailnetState.READY) {
            ConnectionNoticeKind.TAILSCALE_STARTING
        } else ConnectionNoticeKind.RECONNECTING
        return ConnectionFeedback(kind)
    }
    val startupFailed = "waiting for built-in Tailscale to start" in error
    val tailnetDetail = when (tailnet) {
        BuiltInTailnetState.STARTING -> if (timedOut || startupFailed) "Built-in Tailscale didn’t become ready." else {
            return ConnectionFeedback(ConnectionNoticeKind.TAILSCALE_STARTING)
        }
        BuiltInTailnetState.CONTROL_UNREACHABLE -> "Tailscale control server unreachable."
        BuiltInTailnetState.SIGN_IN_REQUIRED -> "Sign in from Network settings."
        BuiltInTailnetState.STOPPED -> "Built-in Tailscale is off."
        else -> null
    }
    if (tailnetDetail != null) return ConnectionFeedback(ConnectionNoticeKind.TAILSCALE_FAILED, tailnetDetail)

    // A startup error belongs to the old tailnet stage once Tailscale is ready.
    val hostError = if (tailnet == BuiltInTailnetState.READY &&
        (startupFailed || "backend in state NoState" in error)
    ) "" else error
    if (phase == "error" || hostError.isNotBlank() || timedOut) {
        val detail = when {
            hostError.isNotBlank() -> serverCheckFailure(hostError).takeUnless { it == "Connection failed" }
                ?: "The host did not complete the connection."
            timedOut -> "The host took too long to respond."
            else -> null
        }
        return ConnectionFeedback(ConnectionNoticeKind.FAILED, detail)
    }
    return ConnectionFeedback(if (phase == "connecting") ConnectionNoticeKind.CONNECTING else ConnectionNoticeKind.RECONNECTING)
}

@Composable internal fun ConnectionNotice(feedback: ConnectionFeedback,onRetry: ()->Unit,
    modifier: Modifier=Modifier,hazeState: dev.chrisbanes.haze.HazeState?=null,host: ServerProfile?=null,onHosts: (() -> Unit)?=null) {
    val kind=feedback.kind
    val permissionRequired=kind==ConnectionNoticeKind.PERMISSION
    val detail=feedback.detail ?: "Input paused".takeIf {kind==ConnectionNoticeKind.RECONNECTING}
    val scheme=MaterialTheme.colorScheme
    val announce=modifier.semantics {liveRegion=LiveRegionMode.Polite}
    if(host==null) {
        val darkPill=LocalTerminalPalette.current.dark
        val actionInk=noticeActionInk(scheme,darkPill)
        if(permissionRequired) {
            val permissionInk=if(darkPill) scheme.onSurface else scheme.onPrimaryContainer
            TransferNoticeSurface(announce,hazeState,container=scheme.primaryContainer,ink=permissionInk,
                title=null,shape=NoticeCardShape) {
                Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(kind.title,style=ExpressiveType.selected)
                        Text("Needed to reach hosts on your Wi-Fi.",style=ExpressiveType.detail,
                            color=permissionInk.copy(alpha=if(darkPill) .94f else .8f))
                    }
                    Button(onClick=onRetry,modifier=Modifier.fillMaxWidth(),
                        colors=if(darkPill) ButtonDefaults.buttonColors(containerColor=actionInk,contentColor=scheme.surface)
                        else ButtonDefaults.buttonColors()) {
                        Text("Allow access",style=ChromeType.section)
                    }
                }
            }
            return
        }

        if(kind.failed) {
            Surface(announce.widthIn(max=320.dp),shape=NoticeCardShape,color=Color.Transparent,
                contentColor=scheme.onSurface,border=BorderStroke(1.dp,scheme.outlineVariant)) {
                Row(Modifier.noticeBackdrop(hazeState,scheme.surface).padding(start=14.dp,end=8.dp,top=8.dp,bottom=8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    ChromeSymbol(ChromeIcon.UNPLUG,Modifier.size(20.dp),scheme.error)
                    Column(Modifier.weight(1f,fill=false),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(kind.title,style=ExpressiveType.selected)
                        if(detail!=null) Text(detail,style=ExpressiveType.detail,color=scheme.onSurfaceVariant)
                    }
                    FilledTonalButton(onClick=onRetry,contentPadding=PaddingValues(horizontal=14.dp),
                        colors=ButtonDefaults.filledTonalButtonColors(containerColor=scheme.surfaceVariant,contentColor=scheme.onSurface)) {
                        Text("Retry",style=ExpressiveType.group)
                    }
                }
            }
            return
        }

        val ink=scheme.onSurface
        val accentInk=if(darkPill) lerp(scheme.primary,ink,.35f) else scheme.primary
        val detailInk=ink.copy(alpha=if(darkPill) .94f else .8f)
        val statusDetail=detail.takeUnless {kind==ConnectionNoticeKind.OFFLINE}
        val inputPaused=kind==ConnectionNoticeKind.RECONNECTING && feedback.detail==null
        val tint=if(kind.failed) lerp(scheme.surface,scheme.error,if(darkPill) .17f else .11f) else null
        TopNoticePill(announce,hazeState,ink,tint=tint,
            frosted=kind.failed || (statusDetail!=null && !inputPaused),minimumTint=if(kind.failed) .62f else 0f) {
            Row(Modifier.heightIn(min=32.dp).padding(start=12.dp,end=if(kind.failed) 6.dp else 13.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                when {
                    kind.working -> ConnectionLoadingCursor(accentInk)
                    kind.failed -> NoticeStatusCursor(scheme.error)
                    kind==ConnectionNoticeKind.OFFLINE -> NoticeStatusCursor(accentInk,outlined=true)
                }
                if(inputPaused) {
                    Text(buildAnnotatedString {
                        append(kind.title)
                        withStyle(SpanStyle(fontWeight=FontWeight.Normal,color=detailInk)) {append(" Input paused")}
                    },Modifier.weight(1f,fill=false).padding(vertical=6.dp),
                        style=TopNoticeText.copy(fontWeight=FontWeight.SemiBold),maxLines=Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)
                } else {
                    Column(Modifier.weight(1f,fill=false).padding(vertical=6.dp),
                        verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(kind.title,style=TopNoticeText.copy(fontWeight=FontWeight.SemiBold))
                        if(statusDetail!=null) Text(statusDetail,
                            style=ExpressiveType.detail,color=detailInk)
                    }
                }
                if(kind.failed) NoticePillAction("Retry",scheme.error,onRetry)
            }
        }
        return
    }

    if(kind.failed) {
        Surface(announce.widthIn(max=340.dp).fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            color=Color.Transparent,contentColor=scheme.onSurface) {
            Column(Modifier.noticeBackdrop(hazeState,scheme.surfaceContainer).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    ServerGlyph(host.icon,Modifier.size(18.dp),scheme.error,offline=true)
                    Text(host.label,style=ExpressiveType.detail,color=scheme.onSurfaceVariant)
                }
                Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(detail ?: kind.title,style=ExpressiveType.header)
                    if(detail!=null && kind==ConnectionNoticeKind.FAILED)
                        Text(serverCheckAdvice(detail),style=ExpressiveType.row,color=scheme.onSurfaceVariant)
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically) {
                    if(onHosts!=null) TextButton(onClick=onHosts) {Text("Remote hosts",style=ExpressiveType.group)}
                    Spacer(Modifier.width(8.dp))
                    Button(onClick=onRetry) {Text("Retry",style=ExpressiveType.group)}
                }
            }
        }
        return
    }

    val ink=if(kind.failed) scheme.onErrorContainer else scheme.onSurface
    val container=if(kind.failed) scheme.errorContainer else scheme.surface
    Surface(announce.widthIn(max=280.dp),shape=NoticeCardShape,
        color=if(kind.working) Color.Transparent else container,contentColor=ink) {
        Column(Modifier.width(260.dp).padding(horizontal=16.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if(kind.working) ConnectionLoadingCursor(ink)
                Text(kind.title,style=UploadPillText,textAlign=TextAlign.Center)
            }
            if(detail!=null) Text(detail,style=ExpressiveType.detail,color=ink.copy(alpha=.8f),
                textAlign=TextAlign.Center,maxLines=Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)
            val hostInk=ink.copy(alpha=.68f)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                ServerGlyph(host.icon,Modifier.size(13.dp),hostInk,offline=!kind.working)
                Text(host.label,style=ChromeType.detail,color=hostInk,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if(kind.failed || permissionRequired) {
                OutlinedButton(onClick=onRetry,modifier=Modifier.fillMaxWidth(),
                    border=BorderStroke(1.dp,ink.copy(alpha=.55f)),colors=ButtonDefaults.outlinedButtonColors(contentColor=ink)) {
                    Text(if(permissionRequired) "Allow access" else "Retry",style=ChromeType.section)
                }
            }
        }
    }
}

@Composable private fun NoticeStatusCursor(color: Color,outlined: Boolean=false) {
    Box(Modifier.size(16.dp),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(width=8.dp,height=16.dp)) {
            if(outlined) {
                val stroke=1.dp.toPx()
                drawRect(color,topLeft=Offset(stroke/2,stroke/2),
                    size=Size(size.width-stroke,size.height-stroke),style=Stroke(stroke))
            } else drawRect(color)
        }
    }
}

@Composable
private fun TopNoticePill(
    modifier: Modifier,hazeState: dev.chrisbanes.haze.HazeState?,ink: Color,
    tint: Color?=null,frosted: Boolean=false,backdrop: Backdrop?=LocalWorkspaceLiquidBackdrop.current,
    minimumTint: Float=0f,content: @Composable ()->Unit,
) {
    val localHaze=remember {dev.chrisbanes.haze.HazeState()}
    ExpressiveNoticePill(modifier, hazeState, tint ?: MaterialTheme.colorScheme.surface, ink, content)
}

internal fun noticeActionInk(scheme: ColorScheme,dark: Boolean): Color =
    if(dark) lerp(scheme.primary,scheme.onSurface,.65f) else scheme.primary

@Composable private fun NoticePillAction(label: String,color: Color,onClick: ()->Unit,compact: Boolean=false) {
    TextButton(onClick=onClick,contentPadding=PaddingValues(horizontal=10.dp,vertical=0.dp)) {
        Text(label,style=ExpressiveType.group,color=color)
    }
}

// Keep Undo centered. Only stack it below the corner buttons if their bounds would overlap.
internal fun Modifier.clearTopActions(eye: Boolean,menu: Boolean): Modifier = layout {measurable,constraints->
    val notice=measurable.measure(constraints)
    val actionsWidth=when {
        eye && menu -> 90.dp
        eye || menu -> 44.dp
        else -> 0.dp
    }
    val sideSpace=(constraints.maxWidth-notice.width)/2
    val top=if(actionsWidth>0.dp && sideSpace<(actionsWidth+12.dp).roundToPx()) 50.dp.roundToPx() else 0
    layout(notice.width,(notice.height+top).coerceAtMost(constraints.maxHeight)) {notice.place(0,top)}
}

internal val ExpressiveNoticeHeight = 40.dp
private val ExpressiveNoticeShape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)

@Composable internal fun ExpressiveNoticePill(
    modifier: Modifier, haze: dev.chrisbanes.haze.HazeState?,
    container: Color = MaterialTheme.colorScheme.surface,
    ink: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable () -> Unit,
) {
    Surface(modifier, shape = ExpressiveNoticeShape, color = Color.Transparent, contentColor = ink,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Box(Modifier.noticeBackdrop(haze, container).heightIn(min = ExpressiveNoticeHeight),
            contentAlignment = Alignment.Center) { content() }
    }
}

@Composable private fun ActionNotice(
    label: androidx.compose.ui.text.AnnotatedString, action: String, onAction: () -> Unit,
    modifier: Modifier, haze: dev.chrisbanes.haze.HazeState?, onDismiss: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    ExpressiveNoticePill(modifier.semantics { liveRegion = LiveRegionMode.Polite }, haze) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            val dismiss = if (onDismiss == null) Modifier else Modifier.clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Dismiss Undo", onClick = onDismiss)
            Box(Modifier.weight(1f, fill = false).then(dismiss).heightIn(min = 32.dp)
                .padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                Text(label, style = ExpressiveType.group.copy(fontWeight = FontWeight.Normal))
            }
            Box(Modifier.clip(CircleShape).background(colors.primary).clickable(role = Role.Button, onClick = onAction)
                .heightIn(min = 32.dp).padding(horizontal = 14.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                Text(action, style = ExpressiveType.group, color = colors.onPrimary)
            }
        }
    }
}

@Composable internal fun ClosedTerminalNotice(
    tab: Boolean,hazeState: dev.chrisbanes.haze.HazeState,onUndo: ()->Unit,onDismiss: ()->Unit,
    modifier: Modifier=Modifier,
) {
    val colors=MaterialTheme.colorScheme
    ActionNotice(buildAnnotatedString { append(if (tab) "Tab closed" else "Pane closed") },
        "Undo", onUndo, modifier.workspaceNoticeObstacle(), hazeState, onDismiss)
}

@Composable private fun ConnectionLoadingCursor(ink: Color) {
    WorkingTile(Modifier.size(24.dp),ink)
}

@Composable internal fun OpeningTerminalLabel(
    color: Color, modifier: Modifier = Modifier, mirrored: Boolean = false,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkingTile(Modifier.size(20.dp),MaterialTheme.colorScheme.primary)
        Text("Opening terminal…", fontFamily = if (mirrored) null else MonoUi,
            style = if (mirrored) ChromeType.detail else ChromeType.row, color = color)
    }
}

internal fun BoxScope.otherOwnerNoticePosition(headerOverlap: ()->Int,cornerClearance: Dp,start: Boolean=false): Modifier =
    Modifier.align(if(start) Alignment.TopStart else Alignment.TopEnd)
        .offset {IntOffset(0,headerOverlap())}
        .padding(top=cornerClearance+6.dp,start=if(start) 12.dp else 0.dp,end=10.dp)

@Composable internal fun OtherOwnerNotice(block: String,otherOwner: Boolean,ready: Boolean,dimensions: Pair<Int,Int>?,onTake: ()->Unit,modifier: Modifier=Modifier,hazeState: dev.chrisbanes.haze.HazeState?=null,compact: Boolean=false,backdrop: Backdrop?=LocalWorkspaceLiquidBackdrop.current,onVisibleChange: (Boolean)->Unit={}) {
    var visible by remember(block) {mutableStateOf(false)}
    LaunchedEffect(block,otherOwner,ready) {visible=false;if(otherOwner && ready) {delay(350);visible=true}}
    val showing=visible && otherOwner && ready
    val notify by rememberUpdatedState(onVisibleChange)
    LaunchedEffect(showing) {notify(showing)}
    DisposableEffect(Unit) {onDispose {notify(false)}}
    val colors=MaterialTheme.colorScheme
    val dark=LocalTerminalPalette.current.dark
    if (showing) {
        val label = buildAnnotatedString {
            append("Sized elsewhere")
            dimensions?.let { (columns, rows) ->
                withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(" $columns×$rows") }
            }
        }
        ActionNotice(label, "Take over", onTake, modifier, hazeState)
    }
}

@Composable internal fun OwnershipMenuItem(controlled: Boolean,enabled: Boolean,onClick: ()->Unit) {
    TerminalMenuItem(if(controlled) "Release control" else "Take control",ChromeIcon.POINTER,enabled=enabled,onClick=onClick)
}
