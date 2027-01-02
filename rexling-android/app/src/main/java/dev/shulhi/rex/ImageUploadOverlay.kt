package dev.shulhi.rex

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal val UploadPillText @Composable get()=ExpressiveType.group
internal val NoticeCardShape=RoundedCornerShape(20.dp)

@Composable internal fun ImageUploadOverlay(status: ImageUploadStatus,onRetry: ()->Unit,onCancel: ()->Unit,modifier: Modifier=Modifier,retryable: Boolean=true,hazeState: dev.chrisbanes.haze.HazeState?=null) {
    val scheme=MaterialTheme.colorScheme
    val failed=status.phase==ImagePhase.FAILED
    val success=status.phase==ImagePhase.SUCCESS
    val uploading=status.phase==ImagePhase.UPLOADING && status.progress>0f
    val percent=(status.progress.coerceIn(0f,1f)*100).roundToInt()
    val dark=LocalTerminalPalette.current.dark
    val green=if(dark) Color(0xff8cdfa9) else Color(0xff27884f)
    val ink=scheme.onSurface
    val action=noticeActionInk(scheme,dark)
    val surface=if(failed) scheme.surfaceVariant else scheme.surface
    val successSurface=lerp(scheme.surface,green,if(dark) .19f else .12f)
    val container by animateColorAsState(if(success) successSurface else surface,tween(200),label="Upload success fill")
    val accent by animateColorAsState(if(success) green else action,tween(200),label="Upload success ring")
    val titleColor by animateColorAsState(if(success && !dark) Color(0xff1e7143) else ink,tween(200),label="Upload success text")
    TransferNoticeSurface(modifier,hazeState,container,ink,"File upload",
        shape=if(failed) NoticeCardShape else CircleShape,outline=accent.copy(alpha=.25f)) {
        Column(Modifier.animateContentSize(spring(dampingRatio=.9f,stiffness=500f),alignment=Alignment.BottomEnd)) {
            if(failed) {
                TransferFailureContent("Upload failed",status.error,ChromeIcon.IMAGE,scheme.error,
                    ink,"Dismiss upload error",onCancel,
                    retry=onRetry.takeIf {retryable},actionColor=action)
            } else Row(Modifier.padding(start=8.dp,end=if(success) 8.dp else 2.dp).heightIn(min=32.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                UploadRing(status.progress,indeterminate=!uploading && !success,color=accent,success=success)
                AnimatedContent(when(status.phase) {
                    ImagePhase.PREPARING->"Preparing file"
                    ImagePhase.UPLOADING->"Uploading file"
                    ImagePhase.FINISHING->"Finishing upload"
                    ImagePhase.SUCCESS->"File uploaded"
                    ImagePhase.FAILED->"Upload failed"
                },Modifier.weight(1f,fill=false),transitionSpec={uploadTextTransition()},label="Upload label") {label->
                    val softness by transition.animateFloat(transitionSpec={tween(200)},label="Upload label softness") {
                        if(it==EnterExitState.Visible) 0f else 2.5f
                    }
                    Text(label,Modifier.blur(softness.dp,BlurredEdgeTreatment.Unbounded),style=UploadPillText,
                        color=titleColor,maxLines=Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)
                }
                if(uploading) UploadPercentage(percent)
                if(!success) IconButton(onClick=onCancel,modifier=Modifier.size(32.dp).semantics {
                    contentDescription="Cancel file upload"
                }) {ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(13.dp),ink.copy(alpha=.6f))}
            }
        }
    }
}

@Composable internal fun TransferFailureContent(
    title: String,detail: String,icon: ChromeIcon,iconColor: Color,ink: Color,dismissLabel: String,
    onDismiss: ()->Unit,retry: (()->Unit)?=null,actionColor: Color=ink,
) {
    Column(Modifier.fillMaxWidth().padding(top=6.dp,bottom=if(retry==null) 12.dp else 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(start=12.dp,end=2.dp),verticalAlignment=Alignment.Top,
            horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            ChromeSymbol(icon,Modifier.padding(top=6.dp).size(18.dp),iconColor)
            Column(Modifier.weight(1f).padding(top=5.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(title,style=ExpressiveType.selected,color=ink)
                if(detail.isNotBlank()) Text(detail,style=ExpressiveType.detail,color=ink.copy(alpha=.75f))
            }
            IconButton(onClick=onDismiss,modifier=Modifier.size(32.dp).semantics {
                contentDescription=dismissLabel
            }) {ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(16.dp),ink.copy(alpha=.6f))}
        }
        if(retry!=null) TextButton(onClick=retry,modifier=Modifier.align(Alignment.End).padding(end=4.dp),
            colors=ButtonDefaults.textButtonColors(contentColor=actionColor)) {
            Text("Retry",style=ExpressiveType.group)
        }
    }
}

private fun uploadTextTransition() =
    (slideInVertically(tween(220,easing=LinearOutSlowInEasing)) {it/5}+fadeIn(tween(180))) togetherWith
        (slideOutVertically(tween(180)) {-it/5}+fadeOut(tween(140)))

@Composable private fun UploadRing(progress: Float,indeterminate: Boolean,color: Color,success: Boolean) {
    val sweep by animateFloatAsState(progress.coerceIn(0f,1f)*360f,tween(240),label="Upload ring progress")
    val ringWidth by animateFloatAsState(if(success) 1.1f else 2f,tween(180),label="Upload ring weight")
    val check by animateFloatAsState(if(success) 1f else 0f,tween(180),label="Upload check")
    val rotation=if(indeterminate) rememberInfiniteTransition(label="Upload activity").animateFloat(
        0f,360f,infiniteRepeatable(tween(1100,easing=LinearEasing)),label="Upload ring rotation") else rememberUpdatedState(0f)
    Canvas(Modifier.size(14.dp).semantics {
        progressBarRangeInfo=if(indeterminate) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress.coerceIn(0f,1f),0f..1f)
    }) {
        val stroke=ringWidth.dp.toPx();val inset=stroke/2
        val origin=androidx.compose.ui.geometry.Offset(inset,inset)
        val extent=androidx.compose.ui.geometry.Size(size.width-stroke,size.height-stroke)
        drawArc(color.copy(alpha=.14f),0f,360f,false,origin,extent,style=Stroke(stroke,cap=StrokeCap.Round))
        drawArc(color,-90f+rotation.value,if(indeterminate) 260f else sweep.coerceAtLeast(2f),false,origin,extent,
            style=Stroke(stroke,cap=StrokeCap.Round))
        if(check>0f) {
            val u=size.minDimension/18f
            val mark=androidx.compose.ui.graphics.Path().apply {moveTo(5f*u,9f*u);lineTo(8f*u,12f*u);lineTo(13f*u,6.5f*u)}
            drawPath(mark,color.copy(alpha=check),style=Stroke(1.2f*u,cap=StrokeCap.Round))
        }
    }
}

@Composable private fun UploadPercentage(percent: Int) {
    val digitWidth=with(LocalDensity.current) {(9.sp).toDp()}
    Row(Modifier.clearAndSetSemantics {contentDescription="$percent%"},verticalAlignment=Alignment.CenterVertically) {
        val digits=percent.toString()
        digits.forEachIndexed {index,digit->
            key(digits.length-index) {
                AnimatedContent(digit,Modifier.width(digitWidth).alignByBaseline().clipToBounds(),
                    transitionSpec={uploadTextTransition()},contentAlignment=Alignment.Center,label="Upload digit") {value->
                    val softness by transition.animateFloat(transitionSpec={tween(200)},label="Upload digit softness") {
                        if(it==EnterExitState.Visible) 0f else 2.5f
                    }
                    Text(value.toString(),Modifier.blur(softness.dp,BlurredEdgeTreatment.Unbounded),
                        style=UploadPillText.copy(fontFeatureSettings="tnum"),maxLines=1)
                }
            }
        }
        Text("%",Modifier.alignByBaseline(),style=UploadPillText)
    }
}

/** Shared surface used by upload and forwarding notices. */
@Composable internal fun TransferNoticeSurface(modifier: Modifier,hazeState: dev.chrisbanes.haze.HazeState?,
    container: Color?=null,ink: Color=MaterialTheme.colorScheme.onSurface,title: String?,
    shape: Shape=CircleShape,outline: Color?=null,content: @Composable ()->Unit) {
    val localHaze=remember {dev.chrisbanes.haze.HazeState()}
    val colors=MaterialTheme.colorScheme
    if (shape == CircleShape) {
        val semantics = if (title == null) Modifier else Modifier.semantics { paneTitle = title }
        ExpressiveNoticePill(modifier.then(semantics), hazeState, container ?: colors.surface, ink, content)
        return
    }
    Surface(modifier.widthIn(max=280.dp).then(if(title!=null) Modifier.semantics {paneTitle=title} else Modifier),
        shape=shape,color=Color.Transparent,contentColor=ink,
        border=BorderStroke(1.dp,outline ?: colors.outlineVariant),shadowElevation=2.dp) {
        Box(Modifier.noticeBackdrop(hazeState,container ?: colors.surfaceContainerLowest)) {content()}
    }
}
