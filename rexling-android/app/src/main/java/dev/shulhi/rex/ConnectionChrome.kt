package dev.shulhi.rex

import com.kyant.backdrop.Backdrop
import android.animation.ValueAnimator
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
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

private val TopNoticeText=SettingsType.row.copy(lineHeight=15.sp)
private val CompactNoticeHeight=30.dp

internal enum class ConnectionNoticeKind(val title: String) {
    CONNECTING("Connecting…"),
    RECONNECTING("Reconnecting…"),
    FAILED("Connection failed"),
    TAILSCALE_STARTING("Waiting for Tailscale…"),
    TAILSCALE_FAILED("Tailscale unavailable"),
    OFFLINE("Waiting for network"),
    PERMISSION("Local network access");

    val working get() = this == CONNECTING || this == RECONNECTING || this == TAILSCALE_STARTING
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
    modifier: Modifier=Modifier,hazeState: dev.chrisbanes.haze.HazeState?=null,host: ServerProfile?=null) {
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
                        Text(kind.title,style=SettingsType.section)
                        Text("Needed to reach hosts on your Wi-Fi.",style=SettingsType.detail,
                            color=permissionInk.copy(alpha=if(darkPill) .94f else .8f))
                    }
                    Button(onClick=onRetry,modifier=Modifier.fillMaxWidth(),
                        colors=if(darkPill) ButtonDefaults.buttonColors(containerColor=actionInk,contentColor=scheme.surface)
                        else ButtonDefaults.buttonColors()) {
                        Text("Allow access",style=SettingsType.section)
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
        TopNoticePill(announce.widthIn(max=320.dp),hazeState,ink,tint=tint,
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
                        style=TopNoticeText.copy(fontWeight=FontWeight.SemiBold),maxLines=1,overflow=TextOverflow.Ellipsis)
                } else {
                    Column(Modifier.weight(1f,fill=false).padding(vertical=6.dp),
                        verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(kind.title,style=TopNoticeText.copy(fontWeight=FontWeight.SemiBold))
                        if(statusDetail!=null) Text(statusDetail,
                            style=SettingsType.detail.copy(lineHeight=TopNoticeText.lineHeight),color=detailInk)
                    }
                }
                if(kind.failed) NoticePillAction("Retry",scheme.error,onRetry)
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
            if(detail!=null) Text(detail,style=SettingsType.paneDetail,color=ink.copy(alpha=.8f),
                textAlign=TextAlign.Center,maxLines=1,overflow=TextOverflow.Ellipsis)
            val hostInk=ink.copy(alpha=.68f)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                ServerGlyph(host.icon,Modifier.size(13.dp),hostInk,offline=!kind.working)
                Text(host.label,style=SettingsType.paneDetail,color=hostInk,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if(kind.failed || permissionRequired) {
                OutlinedButton(onClick=onRetry,modifier=Modifier.fillMaxWidth(),
                    border=BorderStroke(1.dp,ink.copy(alpha=.55f)),colors=ButtonDefaults.outlinedButtonColors(contentColor=ink)) {
                    Text(if(permissionRequired) "Allow access" else "Retry",style=SettingsType.section)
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
    Box(modifier,contentAlignment=Alignment.Center) {
        Box(Modifier.matchParentSize()
            .paneControlGlass(hazeState ?: localHaze,backdrop,tint=tint,readable=frosted,minimumTint=minimumTint))
        CompositionLocalProvider(LocalContentColor provides ink,content=content)
    }
}

internal fun noticeActionInk(scheme: ColorScheme,dark: Boolean): Color =
    if(dark) lerp(scheme.primary,scheme.onSurface,.65f) else scheme.primary

@Composable private fun NoticePillAction(label: String,color: Color,onClick: ()->Unit,compact: Boolean=false) {
    VerticalDivider(Modifier.height(18.dp),thickness=.5.dp,color=MaterialTheme.colorScheme.outlineVariant)
    val textStyle=if(compact) SettingsType.detail else TopNoticeText
    Box(Modifier.heightIn(min=if(compact) CompactNoticeHeight else 32.dp).clickable(role=Role.Button,onClick=onClick)
        .padding(horizontal=6.dp,vertical=5.dp),contentAlignment=Alignment.Center) {
        Text(label,style=textStyle.copy(fontWeight=FontWeight.SemiBold),color=color,maxLines=1)
    }
}

@Composable internal fun ClosedTerminalNotice(
    tab: Boolean,hazeState: dev.chrisbanes.haze.HazeState,onUndo: ()->Unit,onDismiss: ()->Unit,
    modifier: Modifier=Modifier,
) {
    val colors=MaterialTheme.colorScheme
    TopNoticePill(modifier.semantics {liveRegion=LiveRegionMode.Polite},hazeState,colors.onSurface) {
        Row(Modifier.heightIn(min=32.dp).workspaceNoticeObstacle().padding(start=6.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f,fill=false).heightIn(min=32.dp)
                .clickable(role=Role.Button,onClickLabel="Dismiss Undo",onClick=onDismiss)
                .padding(horizontal=7.dp,vertical=5.dp),contentAlignment=Alignment.Center) {
                Text(if(tab) "Tab closed" else "Pane closed",
                    style=TopNoticeText.copy(fontWeight=FontWeight.SemiBold),maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            NoticePillAction("Undo",noticeActionInk(colors,LocalTerminalPalette.current.dark),onUndo)
        }
    }
}

@Composable private fun ConnectionLoadingCursor(ink: Color) {
    LaunchLoadingSlot(ink) {
        if (!LocalLaunchCursorVisible.current) {
            BlinkingLoadingCursor(ink, Modifier.align(Alignment.Center))
        }
    }
}

@Composable private fun BlinkingLoadingCursor(color: Color, modifier: Modifier) {
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        while (true) {
            delay(LoadingCursorBlinkMs)
            lit = !lit
        }
    }
    Canvas(modifier.size(width = 8.dp, height = 16.dp)) {
        if (lit) drawRoundRect(color, cornerRadius = CornerRadius(1.dp.toPx()))
    }
}

@Composable private fun LaunchLoadingSlot(
    color: Color,
    openingTerminal: Boolean = false,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val reportPosition = LocalLaunchLoadingPosition.current
    Box(Modifier.size(16.dp).onGloballyPositioned { coordinates ->
        if (coordinates.isAttached && reportPosition != null) {
            val center = coordinates.localToScreen(Offset(coordinates.size.width / 2f, coordinates.size.height / 2f))
            if (center.x.isFinite() && center.y.isFinite()) {
                reportPosition(LaunchLoadingPosition(center, openingTerminal, color.toArgb()))
            }
        }
    }, content = content)
}

@Composable internal fun OpeningTerminalLabel(
    color: Color, modifier: Modifier = Modifier, mirrored: Boolean = false,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!mirrored && LocalLaunchCursorVisible.current) LaunchLoadingSlot(MaterialTheme.colorScheme.primary, openingTerminal = true)
        else Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            BlinkingLoadingCursor(MaterialTheme.colorScheme.primary, Modifier)
        }
        Text("Opening terminal…", fontFamily = if (mirrored) null else MonoUi,
            style = if (mirrored) SettingsType.detail else SettingsType.row, color = color)
    }
}

internal fun BoxScope.otherOwnerNoticePosition(headerOverlap: ()->Int,cornerClearance: Dp): Modifier =
    Modifier.align(Alignment.TopEnd)
        .offset {IntOffset(0,headerOverlap())}
        .padding(top=cornerClearance+6.dp,end=10.dp)

@Composable internal fun OtherOwnerNotice(block: String,otherOwner: Boolean,ready: Boolean,dimensions: Pair<Int,Int>?,onTake: ()->Unit,modifier: Modifier=Modifier,hazeState: dev.chrisbanes.haze.HazeState?=null,compact: Boolean=false,backdrop: Backdrop?=LocalWorkspaceLiquidBackdrop.current,onVisibleChange: (Boolean)->Unit={}) {
    var visible by remember(block) {mutableStateOf(false)}
    LaunchedEffect(block,otherOwner,ready) {visible=false;if(otherOwner && ready) {delay(350);visible=true}}
    val showing=visible && otherOwner && ready
    val notify by rememberUpdatedState(onVisibleChange)
    LaunchedEffect(showing) {notify(showing)}
    DisposableEffect(Unit) {onDispose {notify(false)}}
    val colors=MaterialTheme.colorScheme
    val dark=LocalTerminalPalette.current.dark
    if(showing) TopNoticePill(modifier, hazeState, colors.onSurface,backdrop=backdrop) {
        val textStyle=if(compact) SettingsType.detail else TopNoticeText
        Row(Modifier.heightIn(min=if(compact) CompactNoticeHeight else 32.dp).padding(start=13.dp,end=6.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            Text(buildAnnotatedString {
                append("Sized elsewhere")
                dimensions?.let { (columns,rows)->
                    withStyle(SpanStyle(fontWeight=FontWeight.Normal,
                        color=if(dark) colors.onSurface.copy(alpha=.88f) else colors.onSurfaceVariant)) {
                        append(" $columns×$rows")
                    }
                }
            },Modifier.weight(1f,fill=false),style=textStyle.copy(fontWeight=FontWeight.SemiBold),
                maxLines=1,overflow=TextOverflow.Ellipsis,color=colors.onSurface)
            NoticePillAction("Take over",noticeActionInk(colors,dark),onTake,compact=compact)
        }
    }
}

@Composable internal fun OwnershipMenuItem(controlled: Boolean,enabled: Boolean,onClick: ()->Unit) {
    TerminalMenuItem(if(controlled) "Release control" else "Take control",ChromeIcon.POINTER,enabled=enabled,onClick=onClick)
}
