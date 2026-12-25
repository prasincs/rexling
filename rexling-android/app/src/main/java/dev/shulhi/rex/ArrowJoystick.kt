package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

internal const val JoystickRepeatDelayMs=400L
internal const val JoystickRepeatIntervalMs=110L
private val arrowIcons=mapOf("left" to ChromeIcon.LEFT,"down" to ChromeIcon.DOWN,"up" to ChromeIcon.UP,"right" to ChromeIcon.RIGHT)

/** Claims the whole press/slide gesture; a neutral center pauses repeat without releasing. */
@Composable internal fun ArrowJoystickDockKey(enabled: Boolean,modifier: Modifier,onKey: (String)->Unit,readable: Boolean=enabled,inputKey: String="",keyboardVisible: Boolean=true,useJoystick: Boolean=true,onPrompt: ((Int)->Unit)?=null) {
    var active by remember(inputKey) {mutableStateOf(false)}
    var steeringPreview by remember(inputKey) {mutableStateOf(false)}
    var popupOpen by remember(inputKey) {mutableStateOf(false)}
    val available=enabled || onPrompt!=null
    LaunchedEffect(available,useJoystick) {popupOpen=false}
    var direction by remember(inputKey) {mutableStateOf<String?>(null)}
    var displacement by remember(inputKey) {mutableStateOf(Offset.Zero)}
    val latest by rememberUpdatedState(onKey)
    val haptics=LocalHapticFeedback.current
    val configuration=LocalViewConfiguration.current
    val density=LocalDensity.current
    val deadZone=maxOf(with(density) {14.dp.toPx()},configuration.touchSlop)
    val repeatRadius=deadZone*3.2f
    val faceGap=with(density) {8.dp.roundToPx()}
    val popupProvider=rememberSpeechBubblePositioner(tailSize=0.dp)
    val facePosition=remember(faceGap) {object: PopupPositionProvider {
        override fun calculatePosition(anchorBounds: IntRect,windowSize: IntSize,layoutDirection: LayoutDirection,popupContentSize: IntSize): IntOffset {
            val x=(anchorBounds.center.x-popupContentSize.width/2).coerceIn(0,(windowSize.width-popupContentSize.width).coerceAtLeast(0))
            val y=(anchorBounds.top-faceGap-popupContentSize.height).coerceAtLeast(0)
            return IntOffset(x,y)
        }
    }}
    var atRim by remember(inputKey) {mutableStateOf(false)}
    Box(modifier.fillMaxHeight().systemGestureExclusion().clip(RoundedCornerShape(11.dp))
        .background(if(active || popupOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
        .semantics {
            contentDescription="Arrow keys";role=Role.Button;selected=active || popupOpen
            stateDescription=if(steeringPreview) direction?.let {"${it.replaceFirstChar(Char::uppercaseChar)} arrow"} ?: "Neutral" else if(popupOpen) "Arrow popup expanded" else if(useJoystick && enabled) "Tap for arrows or slide to steer" else "Tap for arrows"
            if(available) {
                onClick(label="Toggle arrow popup") {popupOpen=!popupOpen;true}
                customActions=(if(enabled) arrowIcons.keys.toList() else emptyList()).map {key->CustomAccessibilityAction("${key.replaceFirstChar(Char::uppercaseChar)} arrow") {latest(key);true}}
            } else disabled()
        }.pointerInput(enabled,available,inputKey,deadZone,useJoystick,keyboardVisible) {
            if(!available) return@pointerInput
            coroutineScope {
                awaitEachGesture {
                    // Consuming in Initial prevents ancestor swipe/back handlers taking the drag.
                    val down=awaitFirstDown(pass=PointerEventPass.Initial);down.consume()
                    val send=latest // Freeze the original pane's guarded callback for this gesture.
                    active=true;direction=null;displacement=Offset.Zero;atRim=false
                    var repeating: Job?=null
                    var steering=false
                    try {
                        while(true) {
                            val change=awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull {it.id==down.id} ?: break
                            if(change.isConsumed) break
                            change.consume()
                            if(!change.pressed) {
                                val inside=change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat()
                                if(!steering && inside) popupOpen=!popupOpen
                                break
                            }
                            val delta=change.position-down.position
                            val distance=delta.getDistance()
                            if(!steering && distance<configuration.touchSlop) continue
                            steering=true
                            if(!useJoystick || !enabled) continue
                            steeringPreview=true
                            displacement=delta
                            val next=joystickDirection(delta,distance,deadZone,direction)
                            if(next!=direction) {
                                repeating?.cancel();repeating=null
                                direction=next
                                if(next!=null) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    send(next)
                                }
                            }
                            atRim=next!=null && distance>=repeatRadius
                            if(atRim && next!=null && repeating==null) {
                                repeating=launch {
                                    delay(JoystickRepeatDelayMs)
                                    while(isActive) {send(next);delay(JoystickRepeatIntervalMs)}
                                }
                            } else if(!atRim) {
                                repeating?.cancel();repeating=null
                            }
                        }
                    } finally {
                        repeating?.cancel()
                        direction=null
                        displacement=Offset.Zero
                        atRim=false
                        steeringPreview=false
                        active=false
                    }
                }
            }
        },contentAlignment=Alignment.Center) {
        ChromeSymbol(ChromeIcon.ARROWS,Modifier.size(20.dp),
            (if(active || popupOpen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface).copy(alpha=if(readable) 1f else .38f))
        if(steeringPreview && enabled && useJoystick) Popup(popupPositionProvider=facePosition,properties=PopupProperties(focusable=false,dismissOnClickOutside=false,dismissOnBackPress=false,clippingEnabled=false)) {
            ArrowJoystickFace(direction,displacement,96.dp,repeatRadius,atRim)
        } else if(popupOpen && available) Popup(popupPositionProvider=popupProvider,onDismissRequest={popupOpen=false},
            properties=PopupProperties(focusable=false,dismissOnClickOutside=false,dismissOnBackPress=false)) {
            KeyboardPopupPanel(Modifier.width(200.dp).semantics {contentDescription="Arrow key popup"}) {
                Column(Modifier.padding(8.dp)) {
                    ArrowKeyPad(enabled,Modifier.fillMaxWidth().height(100.dp),latest,readable,inputKey,joystickBehavior=useJoystick)
                    if(onPrompt!=null) Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        listOf(-1 to "Prev command",1 to "Next command").forEach {(direction,label)->
                            Box(Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(8.dp))
                                .clickable(role=Role.Button) {onPrompt(direction)},contentAlignment=Alignment.Center) {
                                Text(label,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun joystickDirection(delta: Offset,distance: Float,deadZone: Float,previous: String?): String? {
    if(distance<deadZone) return null
    val horizontal=abs(delta.x)
    val vertical=abs(delta.y)
    // Bias the current axis near a diagonal so steering does not flicker between directions.
    val useHorizontal=when(previous) {
        "left","right" -> horizontal>=vertical*.85f
        "up","down" -> vertical<horizontal*.85f
        else -> horizontal>vertical
    }
    return if(useHorizontal) {
        if(delta.x<0f) "left" else "right"
    } else {
        if(delta.y<0f) "up" else "down"
    }
}

@Composable private fun ArrowJoystickFace(direction: String?,displacement: Offset,diameter: Dp,repeatRadius: Float,atRim: Boolean) {
    KeyboardPopupPanel(Modifier.size(diameter).semantics {
        contentDescription="Arrow joystick"
        stateDescription=when {
            direction==null -> "Neutral"
            atRim -> "${direction.replaceFirstChar(Char::uppercaseChar)} repeat"
            else -> direction.replaceFirstChar(Char::uppercaseChar)
        }
    },shape=CircleShape) {
        val colors=MaterialTheme.colorScheme
        Canvas(Modifier.fillMaxSize()) {
            val radius=size.minDimension/2f
            val travel=radius*.64f
            val distance=displacement.getDistance()
            val offset=if(distance>0f) displacement*(travel/maxOf(distance,repeatRadius)) else Offset.Zero
            drawCircle(colors.outlineVariant,radius-.5.dp.toPx(),style=Stroke(1.dp.toPx()))
            direction?.let {
                val angle=when(it) {"right"->0f;"down"->90f;"left"->180f;else->270f}
                drawArc(colors.primary.copy(alpha=.18f),startAngle=angle-32f,sweepAngle=64f,useCenter=true,
                    topLeft=Offset(radius-travel,radius-travel),size=androidx.compose.ui.geometry.Size(travel*2f,travel*2f))
            }
            drawCircle(if(atRim) colors.primary else colors.outlineVariant,travel,style=Stroke(1.dp.toPx()))
            drawCircle(if(direction!=null) colors.primary else colors.onSurfaceVariant,if(atRim) radius*.14f else radius*.10f,
                center+offset)
        }
    }
}
