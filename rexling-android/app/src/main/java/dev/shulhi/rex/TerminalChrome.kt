package dev.shulhi.rex

import android.os.SystemClock
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.HazeState
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class ChromeIcon { SIDEBAR, PIN, FILTER, SPLIT, SPLIT_RIGHT, SPLIT_BELOW, SPLIT_LEFT, SPLIT_ABOVE, SINGLE_PANE_LAYOUT, FUNCTION_KEYS, MULTI_PANE_LAYOUT, SEARCH, ALL_HOSTS, ONLINE_HOSTS, CURRENT_HOST, CHEVRON_FORWARD, CHEVRON, CHEVRONS_DOWN, SESSIONS, WINDOW_STACK, NEW_SESSION, SWITCH_SESSIONS, LAST_WORKSPACE, SCAN_QR, COPY, LINK, OPEN_EXTERNAL, MORE, ADD, ADD_CIRCLE, KEYBOARD, HIDE_KEYBOARD, LEFT, RIGHT, UP, DOWN, MOVE_TAB_UP, MOVE_TAB_DOWN, TAB, CLOSE, ESCAPE, CONTROL, CONTROL_LOCKED, ALT, SHIFT, POINTER, EYE, BACKSPACE, ARROWS, ENTER, SEND, SETTINGS, QUICK_ACTIONS, PASTE, IMAGE, UPLOAD, DOWNLOAD, FILE, FOLDER, SERVER, PORT_FORWARD, REFRESH, SUN, MOON, EDIT, COMPOSE, UNPLUG, DELETE, FLOAT, MINIMIZE, RESIZE, CHECK, DOUBLE_CHECK, PLAY, STOP, ZOOM, UNZOOM, MOVE }

@Composable internal fun ChromeSymbol(icon: ChromeIcon, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier.size(19.dp)) {
        val u = size.minDimension / 24f
        val width = 1.65f * u
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, Offset(x1*u,y1*u), Offset(x2*u,y2*u), width, StrokeCap.Round)
        fun box(x: Float, y: Float, w: Float, h: Float, radius: Float = 2f) = drawRoundRect(color,
            Offset(x*u,y*u), Size(w*u,h*u), CornerRadius(radius*u), style = Stroke(width))
        fun arrow(dx: Float, dy: Float) {
            val x=12f; val y=12f
            line(x-dx*6,y-dy*6,x+dx*6,y+dy*6)
            line(x+dx*6,y+dy*6,x+dx*2-dy*4,y+dy*2+dx*4)
            line(x+dx*6,y+dy*6,x+dx*2+dy*4,y+dy*2-dx*4)
        }
        when(icon) {
            ChromeIcon.SIDEBAR -> {box(2f,4f,20f,16f,2.7f);line(6.5f,9f,6.5f,15f)}
            ChromeIcon.PIN -> {
                line(8f,4f,16f,4f); line(9f,4f,9f,11f); line(15f,4f,15f,11f)
                line(9f,11f,6f,15f); line(15f,11f,18f,15f); line(6f,15f,18f,15f); line(12f,15f,12f,21f)
            }
            ChromeIcon.PLAY -> {drawPath(Path().apply {moveTo(8f*u,5f*u);lineTo(19f*u,12f*u);lineTo(8f*u,19f*u);close()},color,style=Stroke(width,join=StrokeJoin.Round))}
            ChromeIcon.STOP -> {box(6f,6f,12f,12f,1.5f)}
            ChromeIcon.FLOAT -> {box(3f,7f,14f,14f);box(10f,3f,11f,10f)}
            ChromeIcon.MINIMIZE -> line(5f,12f,19f,12f)
            ChromeIcon.RESIZE -> {line(6f,18f,18f,6f);line(12f,18f,18f,12f)}
            ChromeIcon.SPLIT -> { box(3f,4f,18f,16f);line(12f,4f,12f,20f) }
            ChromeIcon.SINGLE_PANE_LAYOUT -> box(3f,4f,18f,16f)
            ChromeIcon.MULTI_PANE_LAYOUT -> {
                box(3f,4f,8f,16f,1.5f)
                box(14f,4f,7f,6.5f,1.5f)
                box(14f,13.5f,7f,6.5f,1.5f)
            }
            ChromeIcon.SPLIT_RIGHT, ChromeIcon.SPLIT_BELOW, ChromeIcon.SPLIT_LEFT, ChromeIcon.SPLIT_ABOVE -> {
                val right=icon==ChromeIcon.SPLIT_RIGHT || icon==ChromeIcon.SPLIT_LEFT
                val fillOrigin=when(icon) { ChromeIcon.SPLIT_RIGHT -> Offset(12f*u,5f*u); ChromeIcon.SPLIT_BELOW -> Offset(4f*u,12f*u); else -> Offset(4f*u,5f*u) }
                val fillSize=if(right) Size(8f*u,14f*u) else Size(16f*u,7f*u)
                drawRoundRect(color.copy(alpha=color.alpha*.23f),fillOrigin,fillSize,CornerRadius(u))
                box(3f,4f,18f,16f)
                if(right) line(12f,4f,12f,20f) else line(3f,12f,21f,12f)
            }
            ChromeIcon.FILTER -> {line(3f,6f,21f,6f);line(6f,12f,18f,12f);line(10f,18f,14f,18f)}
            ChromeIcon.SEARCH -> { drawCircle(color,6f*u,Offset(10f*u,10f*u),style=Stroke(width));line(15f,15f,21f,21f) }
            ChromeIcon.ALL_HOSTS -> {
                line(4f,9f,12f,4f);line(12f,4f,20f,9f)
                line(20f,9f,12f,14f);line(12f,14f,4f,9f)
                line(4f,13f,12f,18f);line(12f,18f,20f,13f)
                line(4f,17f,12f,22f);line(12f,22f,20f,17f)
            }
            ChromeIcon.ONLINE_HOSTS -> {
                line(3f,16f,9f,10f);line(9f,10f,14f,14f);line(14f,14f,21f,7f)
            }
            ChromeIcon.CURRENT_HOST -> {
                drawCircle(color,8f*u,Offset(12f*u,12f*u),style=Stroke(width))
                drawCircle(color,3f*u,Offset(12f*u,12f*u))
            }
            ChromeIcon.CHEVRON_FORWARD -> {
                val rtl=layoutDirection==androidx.compose.ui.unit.LayoutDirection.Rtl
                val start=if(rtl) 15f else 9f
                val tip=24f-start
                drawPath(Path().apply {moveTo(start*u,5.5f*u);lineTo(tip*u,12f*u);lineTo(start*u,18.5f*u)},color,
                    style=Stroke(2f*u,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
            ChromeIcon.CHEVRON -> {line(7f,10f,12f,15f);line(12f,15f,17f,10f)}
            ChromeIcon.CHEVRONS_DOWN -> {
                line(7f,6f,12f,11f);line(12f,11f,17f,6f)
                line(7f,13f,12f,18f);line(12f,18f,17f,13f)
            }
            ChromeIcon.SESSIONS -> { box(4f,8f,13f,12f); line(8f,4f,20f,4f); line(20f,4f,20f,16f); line(7f,12f,11f,12f); line(7f,16f,13f,16f) }
            ChromeIcon.WINDOW_STACK -> {
                box(3f, 9f, 18f, 12f, 2.5f)
                line(5f, 6f, 19f, 6f)
                line(8f, 3f, 16f, 3f)
            }
            ChromeIcon.FUNCTION_KEYS -> {
                line(8f, 1f, 16f, 1f)
                line(5f, 4f, 19f, 4f)
                box(3f, 7f, 18f, 16f, 2.5f)
                val letters=Path().apply {
                    moveTo(6.75f*u,19.25f*u)
                    lineTo(6.75f*u,10.75f*u)
                    lineTo(11f*u,10.75f*u)
                    moveTo(6.75f*u,14.5f*u)
                    lineTo(10.5f*u,14.5f*u)
                    moveTo(13.25f*u,19.25f*u)
                    lineTo(13.25f*u,13.5f*u)
                    moveTo(13.25f*u,15.75f*u)
                    cubicTo(13.25f*u,12.75f*u,17.25f*u,12.75f*u,17.25f*u,15.75f*u)
                    lineTo(17.25f*u,19.25f*u)
                }
                drawPath(letters,color,style=Stroke(1.4f*u,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
            ChromeIcon.NEW_SESSION -> {
                line(10f,3f,20f,3f)
                line(8f,6f,21f,6f)
                val front = Path().apply {
                    moveTo(6f*u,12f*u)
                    lineTo(6f*u,11f*u)
                    quadraticTo(6f*u,9f*u,8f*u,9f*u)
                    lineTo(21f*u,9f*u)
                    quadraticTo(23f*u,9f*u,23f*u,11f*u)
                    lineTo(23f*u,19f*u)
                    quadraticTo(23f*u,21f*u,21f*u,21f*u)
                    lineTo(12f*u,21f*u)
                }
                drawPath(front, color, style = Stroke(width, cap = StrokeCap.Round))
                drawCircle(color, 4.5f*u, Offset(5.5f*u,18f*u), style = Stroke(1.4f*u))
                line(3.5f,18f,7.5f,18f)
                line(5.5f,16f,5.5f,20f)
            }
            ChromeIcon.SWITCH_SESSIONS -> {
                line(4f,8f,20f,8f);line(16f,4f,20f,8f);line(16f,12f,20f,8f)
                line(20f,16f,4f,16f);line(8f,12f,4f,16f);line(8f,20f,4f,16f)
            }
            ChromeIcon.LAST_WORKSPACE -> {
                line(4f,7f,17f,7f);line(13f,3.5f,17f,7f);line(13f,10.5f,17f,7f)
                line(20f,3f,20f,11f)
                line(20f,17f,7f,17f);line(11f,13.5f,7f,17f);line(11f,20.5f,7f,17f)
                line(4f,13f,4f,21f)
            }
            ChromeIcon.SCAN_QR -> {
                line(3f,8f,3f,3f);line(3f,3f,8f,3f)
                line(16f,3f,21f,3f);line(21f,3f,21f,8f)
                line(21f,16f,21f,21f);line(21f,21f,16f,21f)
                line(8f,21f,3f,21f);line(3f,21f,3f,16f)
                box(7f,7f,3f,3f);box(14f,7f,3f,3f);box(7f,14f,3f,3f)
                line(14f,14f,14f,17f);line(17f,17f,17f,17f+.1f)
            }
            ChromeIcon.LINK -> {
                drawLine(color,Offset(8f*u,16f*u),Offset(16f*u,8f*u),width,StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(9f*u,8f*u);lineTo(13f*u,4f*u);quadraticBezierTo(16f*u,1f*u,20f*u,4f*u)
                    quadraticBezierTo(23f*u,8f*u,20f*u,11f*u);lineTo(16f*u,15f*u)
                    moveTo(8f*u,9f*u);lineTo(4f*u,13f*u);quadraticBezierTo(1f*u,16f*u,4f*u,20f*u)
                    quadraticBezierTo(8f*u,23f*u,11f*u,20f*u);lineTo(15f*u,16f*u)
                },color,style=Stroke(width,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
            ChromeIcon.OPEN_EXTERNAL -> {
                line(19f,12f,19f,20f);line(19f,20f,4f,20f);line(4f,20f,4f,5f);line(4f,5f,12f,5f)
                line(11f,13f,21f,3f);line(15f,3f,21f,3f);line(21f,3f,21f,9f)
            }
            ChromeIcon.COPY -> { box(8f,8f,12f,12f); line(15f,4f,4f,4f); line(4f,4f,4f,15f) }
            ChromeIcon.QUICK_ACTIONS -> {
                fun layer(offset: Float) = Path().apply {
                    moveTo(10.5f*u,(3f+offset)*u)
                    quadraticTo(12f*u,(2f+offset)*u,13.5f*u,(3f+offset)*u)
                    lineTo(20.5f*u,(8f+offset)*u)
                    quadraticTo(22.5f*u,(9.5f+offset)*u,20.5f*u,(11f+offset)*u)
                    lineTo(13.5f*u,(16f+offset)*u)
                    quadraticTo(12f*u,(17f+offset)*u,10.5f*u,(16f+offset)*u)
                    lineTo(3.5f*u,(11f+offset)*u)
                    quadraticTo(1.5f*u,(9.5f+offset)*u,3.5f*u,(8f+offset)*u)
                    close()
                }
                val stroke = Stroke(width,join=StrokeJoin.Round)
                val lower = layer(5f)
                val upper = layer(0f)
                drawPath(lower,color,style=stroke)
                drawPath(upper,color,style=stroke)
            }
            ChromeIcon.PASTE -> {box(6f,5f,14f,16f);box(9f,3f,6f,4f,1f);line(10f,12f,16f,12f);line(10f,16f,15f,16f)}
            ChromeIcon.COMPOSE -> {
                val page=Path().apply {
                    moveTo(12f*u,4f*u)
                    lineTo(6f*u,4f*u)
                    quadraticTo(3.5f*u,4f*u,3.5f*u,6.5f*u)
                    lineTo(3.5f*u,18f*u)
                    quadraticTo(3.5f*u,20.5f*u,6f*u,20.5f*u)
                    lineTo(17.5f*u,20.5f*u)
                    quadraticTo(20f*u,20.5f*u,20f*u,18f*u)
                    lineTo(20f*u,12f*u)
                }
                val pen=Path().apply {
                    moveTo(9f*u,15f*u)
                    lineTo(10f*u,11f*u)
                    lineTo(18f*u,3f*u)
                    quadraticTo(21f*u,3f*u,21f*u,6f*u)
                    lineTo(13f*u,14f*u)
                    close()
                }
                val stroke=Stroke(width,cap=StrokeCap.Round,join=StrokeJoin.Round)
                drawPath(page,color,style=stroke)
                drawPath(pen,color,style=stroke)
            }
            ChromeIcon.EDIT -> {
                val pencil=Path().apply {moveTo(4f*u,16f*u);lineTo(16f*u,4f*u);lineTo(20f*u,8f*u);lineTo(8f*u,20f*u);lineTo(4f*u,20f*u);close()}
                drawPath(pencil,color,style=Stroke(width));line(14f,6f,18f,10f)
            }
            ChromeIcon.UNPLUG -> {box(7f,7f,10f,7f);line(9f,3f,9f,7f);line(15f,3f,15f,7f);line(12f,14f,12f,20f);line(12f,20f,18f,20f);line(3f,3f,21f,21f)}
            ChromeIcon.DELETE -> {box(7f,8f,10f,13f,1f);line(5f,6f,19f,6f);box(9f,3f,6f,3f,1f);line(10f,11f,10f,17f);line(14f,11f,14f,17f)}
            ChromeIcon.MOVE -> {
                line(4f,12f,20f,12f);line(12f,4f,12f,20f)
                line(4f,12f,7f,9f);line(4f,12f,7f,15f)
                line(20f,12f,17f,9f);line(20f,12f,17f,15f)
                line(12f,4f,9f,7f);line(12f,4f,15f,7f)
                line(12f,20f,9f,17f);line(12f,20f,15f,17f)
            }
            // Arrows out to opposite corners, and back in toward the middle.
            ChromeIcon.ZOOM -> {line(13f,11f,20f,4f);line(15f,4f,20f,4f);line(20f,4f,20f,9f);line(11f,13f,4f,20f);line(4f,15f,4f,20f);line(4f,20f,9f,20f)}
            ChromeIcon.UNZOOM -> {line(20f,4f,13f,11f);line(13f,6f,13f,11f);line(13f,11f,18f,11f);line(4f,20f,11f,13f);line(6f,13f,11f,13f);line(11f,13f,11f,18f)}
            ChromeIcon.FOLDER -> {
                line(3f,6f,9f,6f); line(9f,6f,12f,9f); line(12f,9f,21f,9f)
                line(21f,9f,21f,19f); line(21f,19f,3f,19f); line(3f,19f,3f,6f)
            }
            ChromeIcon.FILE -> {line(6f,3f,14f,3f);line(14f,3f,19f,8f);line(19f,8f,19f,21f);line(19f,21f,6f,21f);line(6f,21f,6f,3f);line(14f,3f,14f,8f);line(14f,8f,19f,8f)}
            ChromeIcon.IMAGE -> {box(3f,4f,18f,16f);drawCircle(color,1.4f*u,Offset(16f*u,8f*u));line(3f,17f,8f,12f);line(8f,12f,12f,16f);line(12f,16f,15f,13f);line(15f,13f,21f,18f)}
            ChromeIcon.SERVER -> {
                for(y in listOf(4f,14f)) {box(4f,y,16f,6f,1.5f);drawCircle(color,.8f*u,Offset(7f*u,(y+3f)*u));line(11f,y+3f,17f,y+3f)}
            }
            ChromeIcon.PORT_FORWARD -> {
                drawCircle(color,2f*u,Offset(5f*u,5f*u),style=Stroke(width))
                val route=Path().apply {
                    moveTo(5f*u,7f*u)
                    lineTo(5f*u,12f*u)
                    quadraticTo(5f*u,16f*u,9f*u,16f*u)
                    lineTo(20f*u,16f*u)
                }
                drawPath(route,color,style=Stroke(width,cap=StrokeCap.Round))
                line(15f,11f,20f,16f)
                line(20f,16f,15f,21f)
            }
            ChromeIcon.REFRESH -> {drawArc(color,50f,270f,false,Offset(4f*u,4f*u),Size(16f*u,16f*u),style=Stroke(width));line(18f,7f,13f,7f);line(18f,7f,18f,2f)}
            ChromeIcon.SETTINGS -> {
                val gear=Path().apply {
                    repeat(32) {i->
                        val angle=-PI/2+i*PI/16
                        val r=if(i%4==0 || i%4==3) 9.5f else 7.8f
                        val x=(12f+cos(angle).toFloat()*r)*u;val y=(12f+sin(angle).toFloat()*r)*u
                        if(i==0) moveTo(x,y) else lineTo(x,y)
                    };close()
                }
                drawPath(gear,color,style=Stroke(width));drawCircle(color,3f*u,Offset(12f*u,12f*u),style=Stroke(width))
            }
            ChromeIcon.SUN -> {
                drawCircle(color,4f*u,Offset(12f*u,12f*u),style=Stroke(width))
                repeat(8) {i->val angle=i*PI/4;val x=cos(angle).toFloat();val y=sin(angle).toFloat();line(12f+x*7.5f,12f+y*7.5f,12f+x*10f,12f+y*10f)}
            }
            ChromeIcon.MOON -> {
                val moon=Path().apply {
                    moveTo(20.5f*u,13.8f*u)
                    cubicTo(18.8f*u,20.8f*u,10.5f*u,23f*u,5.6f*u,17.9f*u)
                    cubicTo(.7f*u,12.8f*u,3.2f*u,4.6f*u,10.3f*u,3f*u)
                    cubicTo(7.1f*u,9.3f*u,13.7f*u,16.4f*u,20.5f*u,13.8f*u);close()
                }
                drawPath(moon,color,style=Stroke(width))
            }
            ChromeIcon.MORE -> { for(y in listOf(5f,12f,19f)) drawCircle(color,1.4f*u,Offset(12f*u,y*u)) }
            ChromeIcon.DOUBLE_CHECK -> {line(2f,12f,6f,16f);line(6f,16f,15f,7f);line(10f,14f,12f,16f);line(12f,16f,21f,7f)}
            ChromeIcon.CHECK -> {line(5f,12f,10f,17f);line(10f,17f,20f,6f)}
            ChromeIcon.CLOSE -> {line(6f,6f,18f,18f);line(6f,18f,18f,6f)}
            ChromeIcon.ADD -> { line(5f,12f,19f,12f); line(12f,5f,12f,19f) }
            ChromeIcon.ADD_CIRCLE -> {
                drawCircle(color, 9f*u, Offset(12f*u,12f*u), style = Stroke(width))
                line(8f,12f,16f,12f)
                line(12f,8f,12f,16f)
            }
            ChromeIcon.LEFT -> arrow(-1f,0f)
            ChromeIcon.RIGHT -> arrow(1f,0f)
            ChromeIcon.UPLOAD, ChromeIcon.DOWNLOAD -> {
                val tip = if (icon == ChromeIcon.UPLOAD) 3.5f else 15f
                val wing = if (icon == ChromeIcon.UPLOAD) 8f else 10.5f
                line(12f,3.5f,12f,15f)
                line(7.5f,wing,12f,tip)
                line(12f,tip,16.5f,wing)
                line(4f,15f,4f,20f)
                line(4f,20f,20f,20f)
                line(20f,20f,20f,15f)
            }
            ChromeIcon.UP -> arrow(0f,-1f)
            ChromeIcon.DOWN -> arrow(0f,1f)
            ChromeIcon.MOVE_TAB_UP, ChromeIcon.MOVE_TAB_DOWN -> {
                val up=icon==ChromeIcon.MOVE_TAB_UP
                val tip=if(up) 5f else 19f
                val shoulder=if(up) 9f else 15f
                line(7f,5f,7f,19f)
                line(7f,tip,3f,shoulder)
                line(7f,tip,11f,shoulder)
                line(14f,8f,21f,8f)
                line(14f,16f,21f,16f)
            }
            ChromeIcon.ARROWS -> {
                val center=Offset(12f*u,12f*u)
                drawCircle(color,10.5f*u,center,style=Stroke(width))
                drawCircle(color,4.25f*u,center)
                val directions=Path().apply {
                    moveTo(12f*u,3.2f*u);lineTo(10f*u,6.2f*u);lineTo(14f*u,6.2f*u);close()
                    moveTo(20.8f*u,12f*u);lineTo(17.8f*u,10f*u);lineTo(17.8f*u,14f*u);close()
                    moveTo(12f*u,20.8f*u);lineTo(10f*u,17.8f*u);lineTo(14f*u,17.8f*u);close()
                    moveTo(3.2f*u,12f*u);lineTo(6.2f*u,10f*u);lineTo(6.2f*u,14f*u);close()
                }
                drawPath(directions,color)
            }
            ChromeIcon.ENTER -> {line(20f,5f,20f,12f);line(20f,12f,4f,12f);line(4f,12f,9f,7f);line(4f,12f,9f,17f)}
            ChromeIcon.SEND -> {
                line(21f,3f,3f,10f);line(3f,10f,10f,14f);line(10f,14f,14f,21f)
                line(14f,21f,21f,3f);line(10f,14f,21f,3f)
            }
            ChromeIcon.ESCAPE -> {drawArc(color,-90f,270f,false,Offset(4f*u,4f*u),Size(16f*u,16f*u),style=Stroke(width));line(4f,4f,12f,12f);line(4f,4f,4f,9f);line(4f,4f,9f,4f)}
            ChromeIcon.EYE -> {
                val eye=Path().apply {
                    moveTo(2f*u,12f*u)
                    cubicTo(7f*u,4f*u,17f*u,4f*u,22f*u,12f*u)
                    cubicTo(17f*u,20f*u,7f*u,20f*u,2f*u,12f*u)
                    close()
                }
                drawPath(eye,color,style=Stroke(width))
                drawCircle(color,3f*u,Offset(12f*u,12f*u),style=Stroke(width))
            }
            ChromeIcon.BACKSPACE -> {line(9f,5f,21f,5f);line(21f,5f,21f,19f);line(21f,19f,9f,19f);line(9f,19f,2f,12f);line(2f,12f,9f,5f);line(12f,9f,17f,15f);line(17f,9f,12f,15f)}
            ChromeIcon.POINTER -> {line(5f,3f,5f,20f);line(5f,20f,10f,15f);line(10f,15f,14f,22f);line(14f,22f,17f,20f);line(17f,20f,13f,13f);line(13f,13f,20f,13f);line(20f,13f,5f,3f)}
            ChromeIcon.CONTROL -> {line(6f,15f,12f,9f);line(12f,9f,18f,15f)}
            ChromeIcon.CONTROL_LOCKED -> {
                line(6f,7f,12f,2f);line(12f,2f,18f,7f)
                box(7f,14f,10f,8f,1.5f)
                drawArc(color,180f,180f,false,Offset(9f*u,10f*u),Size(6f*u,6f*u),style=Stroke(width))
                line(9f,13f,9f,14f);line(15f,13f,15f,14f)
            }
            ChromeIcon.ALT -> {line(3f,6f,8f,6f);line(8f,6f,15f,18f);line(15f,18f,21f,18f);line(14f,6f,21f,6f)}
            ChromeIcon.SHIFT -> {line(12f,3f,3f,12f);line(3f,12f,8f,12f);line(8f,12f,8f,21f);line(8f,21f,16f,21f);line(16f,21f,16f,12f);line(16f,12f,21f,12f);line(21f,12f,12f,3f)}
            ChromeIcon.TAB -> { line(4f,12f,17f,12f); line(12f,7f,17f,12f); line(12f,17f,17f,12f); line(20f,6f,20f,18f) }
            ChromeIcon.KEYBOARD, ChromeIcon.HIDE_KEYBOARD -> {
                box(2f,4f,20f,14f)
                for(x in listOf(6f,10f,14f,18f)) { line(x,8f,x+.2f,8f); line(x,11f,x+.2f,11f) }
                line(8f,14f,16f,14f)
                if(icon==ChromeIcon.HIDE_KEYBOARD) { line(9f,21f,12f,23f); line(12f,23f,15f,21f) }
            }
        }
    }
}

internal val scrollToLatestHitSize=48.dp
internal val scrollToLatestGlassSize=36.dp

@Composable internal fun ScrollToLatestButton(
    hazeState: HazeState,modifier: Modifier=Modifier,launchDestination: Boolean=false,
    visualOffset: Dp=0.dp,backdrop: Backdrop?=null,onClick: ()->Unit,
) {
    val scheme=MaterialTheme.colorScheme
    Box(modifier.size(scrollToLatestHitSize).workspaceNoticeObstacle().clickable(role=Role.Button,onClick=onClick)
        .semantics {contentDescription="Scroll to latest"},contentAlignment=Alignment.Center) {
        Box(Modifier.offset(y=visualOffset).size(scrollToLatestGlassSize).paneControlGlass(hazeState,backdrop),
            contentAlignment=Alignment.Center) {
            ChromeSymbol(ChromeIcon.CHEVRONS_DOWN,color=scheme.onSurface)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun ChromeButton(icon: ChromeIcon, description: String, enabled: Boolean = true,
    modifier: Modifier = Modifier, readable: Boolean = enabled, onLongClick: (() -> Unit)?=null, onClick: () -> Unit) {
    Box(modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
        .combinedClickable(enabled=enabled,role=Role.Button,onLongClickLabel=if(onLongClick!=null) "Paste clipboard" else null,onLongClick=onLongClick,onClick=onClick)
        .semantics { contentDescription=description }, contentAlignment=Alignment.Center) {
        ChromeSymbol(icon, color=MaterialTheme.colorScheme.onSurface.copy(alpha=if(enabled) 1f else .38f))
    }
}

internal val MonoUi = FontFamily(Font(R.font.jetbrains_mono_regular),Font(R.font.jetbrains_mono_bold,FontWeight.Bold))
@Composable internal fun BoxScope.UnreadDot(tag: String,outline: Color,yOffset: Dp=(-5.5).dp,fill: Color=MaterialTheme.colorScheme.primary) {
    Box(Modifier.align(Alignment.Center).offset(x=7.dp,y=yOffset).size(10.dp)
        .border(1.5.dp,outline,CircleShape)
        .background(fill,CircleShape).testTag(tag))
}

internal val ToolbarKeyVerticalPadding = 3.dp
internal val FloatingKeyRowHeight = DockActionHeight + ToolbarKeyVerticalPadding * 2
internal val LocalFloatingKeyRow = compositionLocalOf { false }
private val LocalToolbarKeyShape = compositionLocalOf { RoundedCornerShape(11.dp) }

@Composable internal fun Modifier.toolbarKeySurface(active: Boolean): Modifier =
    clip(if(LocalFloatingKeyRow.current) CircleShape else LocalToolbarKeyShape.current).background(
        if(active) MaterialTheme.colorScheme.primary else if(LocalFloatingKeyRow.current) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant)

private fun ToolbarKey?.isGroupedControl() =
    this != null && this != ToolbarKey.QUICK_ACTIONS && this != ToolbarKey.ENTER

private fun toolbarKeysJoin(left: ToolbarKey?,right: ToolbarKey?): Boolean =
    if(left==ToolbarKey.FUNCTION_KEYS || right==ToolbarKey.FUNCTION_KEYS)
        left==ToolbarKey.QUICK_ACTIONS || right==ToolbarKey.QUICK_ACTIONS
    else left.isGroupedControl() && right.isGroupedControl()

@Composable internal fun KeyboardBar(controlled: Boolean,enabled: Boolean,control: ControlKeyState,alt: Boolean,shift: Boolean,
    keyboardVisible: Boolean,onControl: (ControlKeyState)->Unit,onAlt: ()->Unit,onShift: ()->Unit,onShiftPress: ()->Unit,onShiftRelease: (Boolean)->Unit,onKey: (String)->Unit,readable: Boolean=enabled,onControlShortcut: (String)->Unit={},inputKey: String="",arrowJoystickEnabled: Boolean=true,onPaste: (() ->Unit)?=null,onPrompt: ((Int)->Unit)?=null,toolbarKeys: List<ToolbarKey> = ToolbarLayout.defaults,controlItems: List<ControlShortcut> = ControlShortcutConfig.defaults,showTopDivider: Boolean=true,
    enterAction: ToolbarEnterAction=ToolbarEnterAction.ENTER,onEnter: (ToolbarEnterAction)->Unit={onKey("enter")},onQuickActions: (() -> Unit)?=null,onKeyboard: (() ->Unit)?,
    composer: PromptDraft?=null,onCompose: (() -> Unit)?=null,
    onSettings: (() -> Unit)?=null,onShowSidebar: (() -> Unit)?=null,inlineTitle: (@Composable ()->Unit)?=null,dockColors: androidx.compose.material3.ColorScheme=MaterialTheme.colorScheme,inlineKeyboard: (@Composable RowScope.()->Unit)?=null,
    quickOpen: Boolean=false,extraKeys: androidx.compose.runtime.MutableState<Boolean> = remember(composer) {mutableStateOf(false)},
    floatingHaze: HazeState?=null,compactFloatingDock: Boolean=false) {
    val configuredKeys=if(composer==null) ToolbarLayout.normalize(toolbarKeys)
        else (toolbarKeys+listOf(ToolbarKey.ARROWS,ToolbarKey.ENTER)).distinct()
    val terminalKeys=controlled && composer==null
    val toolbar=when {
        onQuickActions==null -> configuredKeys.filterNot {it==ToolbarKey.QUICK_ACTIONS}
        ToolbarKey.QUICK_ACTIONS !in configuredKeys -> listOf(ToolbarKey.QUICK_ACTIONS)+configuredKeys
        else -> configuredKeys
    }
    var expanded by extraKeys
    // The extra-key trigger starts outside the initial viewport.
    val keyScroll=rememberScrollState(initial=Int.MAX_VALUE)
    val keyFling=remember {object : androidx.compose.foundation.gestures.FlingBehavior {
        override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float {
            // This row reveals one button. Settle immediately so it accepts the next tap.
            if(initialVelocity!=0f) scrollBy(if(initialVelocity>0f) keyScroll.maxValue.toFloat() else -keyScroll.maxValue.toFloat())
            return 0f
        }
    }}
    var previouslyVisible by remember {mutableStateOf(keyboardVisible)}
    LaunchedEffect(keyboardVisible) {
        if(previouslyVisible && !keyboardVisible) {expanded=false;keyScroll.scrollTo(keyScroll.maxValue)}
        previouslyVisible=keyboardVisible
    }
    val swipeFn=ToolbarKey.FUNCTION_KEYS !in toolbar
    val revealMotion=MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(expanded,toolbar) {
        if(swipeFn) {
            if(expanded) keyScroll.animateScrollTo(0,revealMotion)
            else keyScroll.scrollTo(keyScroll.maxValue)
        }
    }
    val fnBeforeQuick=swipeFn && toolbar.firstOrNull()==ToolbarKey.QUICK_ACTIONS
    val revealedFn by remember(keyScroll) {derivedStateOf {keyScroll.value<keyScroll.maxValue}}
    val keys: @Composable RowScope.()->Unit={
        val config=androidx.compose.ui.platform.LocalConfiguration.current
        val landscapeTitle=inlineTitle!=null && config.screenWidthDp>config.screenHeightDp &&
            config.screenWidthDp>=toolbar.size*48+260
        val renderKey: @Composable (ToolbarKey,Modifier)->Unit = { item,keySize ->
            when(item) {
                ToolbarKey.FUNCTION_KEYS->DockKey("Fn",terminalKeys,expanded,description="Function keys",modifier=keySize,icon=item.icon,readable=readable) {expanded=!expanded}
                ToolbarKey.CONTROL->ControlDockKey(terminalKeys,control,readable,keySize,onControl,onControlShortcut,controlItems,inputKey)
                ToolbarKey.ALT->DockKey("alt",terminalKeys,alt,description="Alt",modifier=keySize,icon=ChromeIcon.ALT,readable=readable,onClick=onAlt)
                ToolbarKey.SHIFT->ShiftDockKey(terminalKeys,shift,keySize,onShift,onShiftPress,onShiftRelease,readable=readable)
                ToolbarKey.ARROWS->ArrowJoystickDockKey(controlled,keySize,onKey,readable,inputKey,keyboardVisible,arrowJoystickEnabled,onPrompt)
                ToolbarKey.QUICK_ACTIONS->DockKey(if(composer!=null) "Save draft" else item.label,
                    enabled && onQuickActions!=null,active=quickOpen,
                    modifier=keySize.then(if(enabled && terminalKeys && onCompose!=null)
                        Modifier.upwardFlick(inputKey,"Compose",onCompose) else Modifier),
                    icon=item.icon,readable=readable,onHold=onSettings,onHoldLabel="Open settings") {onQuickActions?.invoke()}
                ToolbarKey.PASTE->DockKey("paste",controlled && onPaste!=null,description="Paste",modifier=keySize,icon=ChromeIcon.PASTE,readable=readable) {onPaste?.invoke()}
                ToolbarKey.ENTER->DockKey(enterAction.label,controlled && (composer==null || composer.hasContent),modifier=keySize,icon=enterAction.icon,readable=readable) {
                    onEnter(enterAction)
                }
                else->DockKey(item.label,terminalKeys || (controlled && item in listOf(
                    ToolbarKey.ESCAPE,ToolbarKey.UP,ToolbarKey.DOWN,ToolbarKey.LEFT,ToolbarKey.RIGHT)),description=if(item==ToolbarKey.TAB) "Tab key" else item.label,
                    modifier=keySize,icon=item.icon,readable=readable,
                    repeat=item in listOf(ToolbarKey.BACKSPACE,ToolbarKey.DELETE,ToolbarKey.UP,ToolbarKey.DOWN,ToolbarKey.LEFT,ToolbarKey.RIGHT),inputKey=inputKey) {
                    if(item.controlLetter.isNotBlank()) onControlShortcut(item.controlLetter) else onKey(item.terminal)
                }
            }
        }
        val keyButtons: @Composable RowScope.(Modifier)->Unit = { keySize ->
            // With the default eight keys this grows the portrait title from 30% to 42% of weighted space.
            val titleWeight=if(config.screenHeightDp>config.screenWidthDp) 5.9f else if(config.screenWidthDp>config.screenHeightDp) 2.2f else 3.5f
            val afterQuick=toolbar.indexOf(ToolbarKey.QUICK_ACTIONS)+1
            val titleIndex=if(afterQuick>0 && toolbar.getOrNull(afterQuick)==ToolbarKey.FUNCTION_KEYS) afterQuick+1 else afterQuick
            val titleSlot: @Composable ()->Unit = {
                if(inlineTitle!=null) Box(Modifier.weight(titleWeight).fillMaxHeight().padding(start=8.dp),propagateMinConstraints=true) {
                    MaterialTheme(colorScheme=dockColors) { inlineTitle() }
                }
            }
            toolbar.forEachIndexed {index,item->key(item.id) {
                if(index==titleIndex) titleSlot()
                val previous=toolbar.getOrNull(index-1)
                val next=toolbar.getOrNull(index+1)
                val joinsPrevious=toolbarKeysJoin(previous,item) || (index==0 && fnBeforeQuick && revealedFn)
                val joinsNext=toolbarKeysJoin(item,next)
                if(index>0) Spacer(Modifier.width(if(joinsPrevious) 2.dp else 8.dp))
                val start=if(joinsPrevious) 6.dp else 24.dp
                val end=if(joinsNext) 6.dp else 24.dp
                CompositionLocalProvider(LocalToolbarKeyShape provides
                    RoundedCornerShape(start,end,end,start)) {
                    renderKey(item,keySize)
                }
            }}
            if(titleIndex==toolbar.size) titleSlot()
        }
        if(LocalFloatingKeyRow.current) {
            // Preserve the configured order. Quick actions and Enter each get their own capsule.
            val groups=remember(toolbar) {
                buildList<List<ToolbarKey>> {
                    var middle=mutableListOf<ToolbarKey>()
                    for(item in toolbar) {
                        if(item==ToolbarKey.QUICK_ACTIONS || item==ToolbarKey.ENTER) {
                            if(middle.isNotEmpty()) add(middle)
                            middle=mutableListOf()
                            add(listOf(item))
                        } else middle.add(item)
                    }
                    if(middle.isNotEmpty()) add(middle)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val gaps=6.dp*(groups.size-1).coerceAtLeast(0)
                val enterWidth=if(compactFloatingDock) CompactDockActionWidth else DockActionWidth
                val fitsDockAction=maxWidth >= enterWidth+gaps+32.dp*(toolbar.size-1)
                Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    groups.forEach { group ->
                        val single=group.singleOrNull()
                        val width=if(single==ToolbarKey.ENTER && fitsDockAction) Modifier.width(enterWidth)
                            else Modifier.weight(group.size.toFloat())
                        val capsule=if(quickOpen && single==ToolbarKey.QUICK_ACTIONS) Modifier
                            else Modifier.dockSurface(dockColors,floatingHaze)
                        Row(width.fillMaxHeight().then(capsule)) {
                            group.forEach { item -> key(item.id) { renderKey(item,Modifier.weight(1f)) } }
                        }
                    }
                }
            }
        } else if(landscapeTitle && toolbar.isNotEmpty()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val gaps=toolbar.zipWithNext().sumOf { (left,right) ->
                    if(toolbarKeysJoin(left,right)) 2L else 8L
                }.toInt().dp + 8.dp
                val previousTitle=(maxWidth-gaps-48.dp*toolbar.size).coerceAtLeast(0.dp)
                val keyWidth=48.dp+previousTitle*.30f/toolbar.size
                Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically) {
                    keyButtons(Modifier.width(keyWidth))
                }
            }
        } else keyButtons(Modifier.weight(1f))
        if(inlineKeyboard!=null) {
            Spacer(Modifier.width(8.dp))
            inlineKeyboard()
        }
    }
    Column(Modifier.fillMaxWidth()) {

        val rowModifier=Modifier.fillMaxWidth().padding(top=if(LocalFloatingKeyRow.current) 0.dp else 2.dp).height(if(compactFloatingDock) CompactDockActionHeight+ToolbarKeyVerticalPadding*2 else if(LocalFloatingKeyRow.current) FloatingKeyRowHeight else 44.dp)
            .padding(horizontal=if(LocalFloatingKeyRow.current) DockHorizontalInset else KeyRowHorizontalInset,vertical=ToolbarKeyVerticalPadding)
        Row(rowModifier,horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically) {
            if(onShowSidebar!=null) {
                ExpressiveIcon(ChromeIcon.SIDEBAR,"Show sidebar",onShowSidebar,Modifier.width(48.dp).fillMaxHeight(),
                    fill=MaterialTheme.colorScheme.surfaceContainer,iconSize=20.dp,shape=CircleShape)
            }
            if(!swipeFn) Row(Modifier.weight(1f).fillMaxHeight(),verticalAlignment=Alignment.CenterVertically,content=keys)
            else BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val visibleWidth=maxWidth
                val keyWidth=44.dp
                Row(Modifier.fillMaxSize().systemGestureExclusion().horizontalScroll(keyScroll,flingBehavior=keyFling,overscrollEffect=null)
                    .semantics {contentDescription="Terminal keys"},horizontalArrangement=Arrangement.spacedBy(if(fnBeforeQuick) 2.dp else 4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(keyWidth).fillMaxHeight().clip(if(fnBeforeQuick) RoundedCornerShape(24.dp,6.dp,6.dp,24.dp) else CircleShape).background(if(expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .semantics {selected=expanded;contentDescription=if(expanded) "Hide extra keys" else "Show extra keys";stateDescription=if(expanded) "Expanded" else "Collapsed"}
                        .clickable(enabled=enabled && composer==null,role=Role.Button) {expanded=!expanded},contentAlignment=Alignment.Center) {
                        ChromeSymbol(ChromeIcon.FUNCTION_KEYS,Modifier.size(20.dp),if(expanded) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                    // Give the visible group an exact viewport width so pixel rounding
                    // cannot clip Esc when the hidden trigger is scrolled away.
                    Row(Modifier.width(visibleWidth).fillMaxHeight(),horizontalArrangement=Arrangement.spacedBy(0.dp),
                        verticalAlignment=Alignment.CenterVertically) {keys()}
                }
            }

        }
        if(expanded && composer==null && !quickOpen) {
            val escape=if(ToolbarKey.ESCAPE in toolbar) emptyList() else listOf("Escape" to "esc")
            val extra=listOf(escape+(1..6).map {"F$it" to "f$it"},(7..12).map {"F$it" to "f$it"},
                listOf("Home" to "home","PgUp" to "pageup","PgDn" to "pagedown","End" to "end","Ins" to "insert","Del" to "delete","Backspace" to "backspace"))
            for(row in extra) Row(Modifier.fillMaxWidth().height(43.dp).padding(horizontal=8.dp).padding(bottom=6.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                for((label,key) in row) DockKey(label,controlled,description=if(key.startsWith("f")) "Function key $label" else label,modifier=Modifier.weight(1f),readable=readable,icon=if(key=="backspace") ChromeIcon.BACKSPACE else null,repeat=key in listOf("delete","backspace"),inputKey=inputKey) {onKey(key)}
            }
        }
    }
}

@Composable internal fun Modifier.upwardFlick(inputKey: String,label: String,onCompose: ()->Unit): Modifier {
    val latest by rememberUpdatedState(onCompose)
    return semantics {
        customActions=listOf(CustomAccessibilityAction(label) {latest();true})
    }.pointerInput(inputKey) {
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false)
            val start=awaitTouchSlopOrCancellation(down.id) {change,delta->
                if(delta.y < -abs(delta.x)) change.consume()
            } ?: return@awaitEachGesture
            var end=start.position
            val released=drag(start.id) {change->
                end=change.position
                change.consume()
            }
            val delta=end-down.position
            if(released && -delta.y>=18.dp.toPx() && -delta.y>=abs(delta.x)*1.3f) latest()
        }
    }
}

@Composable private fun DockKey(label: String,enabled: Boolean,active: Boolean=false,description: String=label,modifier: Modifier=Modifier.width(if(label=="ctrl") 47.dp else 40.dp),icon: ChromeIcon?=null,readable: Boolean=enabled,repeat: Boolean=false,inputKey: String="",onHold: (() -> Unit)?=null,onHoldLabel: String?=null,onClick: ()->Unit) {
    Box(modifier.fillMaxHeight().toolbarKeySurface(active)
        .semantics(mergeDescendants=true) {contentDescription=description;selected=active}
        .then(when {
            repeat -> Modifier.repeatKey(enabled,inputKey,onKey=onClick)
            onHold!=null -> Modifier.combinedClickable(enabled=enabled,role=Role.Button,onLongClickLabel=onHoldLabel,onLongClick=onHold,onClick=onClick)
            else -> Modifier.clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        }),contentAlignment=Alignment.Center) {
        val color=(if(active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface).copy(alpha=if(readable) 1f else .38f)
        if(icon!=null) ChromeSymbol(icon,Modifier.size(20.dp),color)
        else Text(label,fontFamily=MonoUi,style=ChromeType.detail,fontWeight=if(active) FontWeight.SemiBold else FontWeight.Normal,color=color)
    }
}


@Composable private fun ShiftDockKey(enabled: Boolean,active: Boolean,modifier: Modifier,
    onToggle: ()->Unit,onPress: ()->Unit,onRelease: (Boolean)->Unit,readable: Boolean=enabled) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    Box(modifier.fillMaxHeight().toolbarKeySurface(active)
        .semantics {
            contentDescription="Shift";selected=active;role=Role.Button
            stateDescription=if(active) "On" else "Off"
            if(enabled) onClick {onToggle();true} else disabled()
        }.pointerInput(enabled) {
            if(!enabled) return@pointerInput
            awaitEachGesture {
                val down=awaitFirstDown();down.consume();press()
                var cancelled=true
                try {
                    while(true) {
                        val change=awaitPointerEvent().changes.firstOrNull {it.id==down.id} ?: break
                        if(change.isConsumed) break
                        change.consume()
                        if(!change.pressed) {
                            cancelled=change.position.x !in 0f..size.width.toFloat() || change.position.y !in 0f..size.height.toFloat()
                            break
                        }
                    }
                } finally {release(cancelled)}
            }
        },contentAlignment=Alignment.Center) {
        ChromeSymbol(ChromeIcon.SHIFT,Modifier.size(20.dp),
            (if(active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface).copy(alpha=if(readable) 1f else .38f))
    }
}
