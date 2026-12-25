package dev.shulhi.rex

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

private val CarouselButtonSize=52.dp
private val CarouselEdge=14.dp
private val CarouselStripHeight=56.dp
private val CarouselSetLabelOffset=35.dp
private val CarouselSetPeek=5.dp
private val CarouselTitleLine=SettingsType.row.lineHeight
private val CarouselKeyLine=SettingsType.detail.lineHeight
private fun carouselSelectedWidth(width: Dp)=minOf(116.dp,width*.44f)
private fun carouselNeighborWidth(width: Dp)=minOf(72.dp,(width-carouselSelectedWidth(width)-20.dp).coerceAtLeast(0.dp)/2)
private fun carouselPitch(width: Dp)=(carouselSelectedWidth(width)+carouselNeighborWidth(width))/2+3.dp

private fun carouselFlick(delta: Offset,elapsed: Long,density: Float): Int {
    val distance=abs(delta.y)/density
    if(elapsed !in 1..300 || distance<18f ||
        abs(delta.y)<abs(delta.x)*1.3f || distance*1000/elapsed<150f) return 0
    return if(delta.y<0) 1 else -1
}

private class CarouselSwipe(private val density: Float,private val slop: Float,private val start: Offset,time: Long) {
    var horizontal=false
        private set
    var dragging=false
        private set
    private var delta=Offset.Zero
    private var startedAt=time
    private var previous=start

    fun move(point: Offset,now: Long,onScroll: (Float)->Unit) {
        delta=point-start
        if(!dragging && delta.getDistance()<4f*density) startedAt=now
        dragging=dragging || delta.getDistance()>slop
        if(!horizontal && abs(delta.x)>maxOf(slop,10f*density) && abs(delta.x)>=abs(delta.y)) {
            horizontal=true
            previous=start
        }
        if(horizontal) {
            onScroll(point.x-previous.x)
            previous=point
        }
    }

    fun flick(now: Long)=if(horizontal) 0 else carouselFlick(delta,now-startedAt,density)
}

private class CarouselState(items: List<NeovimShortcut>) {
    val sets=items.groupBy {it.group}.values.toList()
    var open by mutableStateOf(false)
        private set
    var set by mutableIntStateOf(0)
        private set
    var direction=1
        private set
    var outgoing=0f
        private set
    var position by mutableFloatStateOf(0f)
        private set
    private val items get()=sets.getOrNull(set).orEmpty()
    private var settling: Job?=null

    fun show() {
        stop()
        set=0
        position=0f
        open=items.isNotEmpty()
    }

    fun close() {
        stop()
        open=false
    }

    fun toggle() {if(open) close() else show()}

    fun changeSet(delta: Int): Boolean {
        if(sets.size<2) return false
        stop()
        direction=delta
        outgoing=position
        position=0f
        set=Math.floorMod(set+delta,sets.size)
        return true
    }

    fun stop() {settling?.cancel();settling=null}

    fun selected(): NeovimShortcut?=items.takeIf {it.isNotEmpty()}?.let {it[Math.floorMod(position.roundToInt(),it.size)]}

    fun scroll(distance: Float,tick: ()->Unit) {
        if(items.size<2) return
        val before=position.roundToInt()
        position+=distance
        repeat(abs(position.roundToInt()-before)) {tick()}
    }

    fun snap(velocity: Float,scope: CoroutineScope,tick: ()->Unit) {
        if(items.size<2) return
        stop()
        val target=(position+(velocity*.16f).coerceIn(-5f,5f)).roundToInt()
        settling=scope.launch {
            animate(position,target.toFloat(),animationSpec=tween(if(abs(velocity)>2f) 310 else 180, easing=FastOutSlowInEasing)) {value,_ ->
                scroll(value-position,tick)
            }
            position=Math.floorMod(target,items.size).toFloat()
        }
    }
}

@Composable internal fun NeovimCarouselButton(
    items: List<NeovimShortcut>,target: String,enabled: Boolean,onChoose: (NeovimShortcut,String)->Unit,
    modifier: Modifier,position: Offset,onPosition: (Offset)->Unit,bottomInset: Dp,hapticsEnabled: Boolean,
    hazeState: HazeState?,onExpandedChange: (Boolean)->Unit,
) {
    val carousel=remember(items,target) {CarouselState(items)}
    val colors=MaterialTheme.colorScheme
    val scope=rememberCoroutineScope()
    val density=LocalDensity.current
    val textHeight=with(density) {(CarouselTitleLine.toPx()+CarouselKeyLine.toPx()).toDp()}
    val extraHeight=(textHeight+8.dp-40.dp).coerceAtLeast(0.dp)
    val stripHeight=CarouselStripHeight+extraHeight
    val haptics=LocalHapticFeedback.current
    val latestHaptics by rememberUpdatedState(hapticsEnabled)
    val notifyBackdrop by rememberUpdatedState(onExpandedChange)
    val choose by rememberUpdatedState(onChoose)
    val savePosition by rememberUpdatedState(onPosition)
    val latestPosition by rememberUpdatedState(position)
    val tick={if(latestHaptics) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)}
    var buttonCoordinates by remember {mutableStateOf<LayoutCoordinates?>(null)}
    var dragged by remember(carousel) {mutableStateOf<Offset?>(null)}
    var snap by remember(carousel) {mutableStateOf<Job?>(null)}
    val showing=enabled && carousel.open

    DisposableEffect(carousel) {onDispose {carousel.close()}}
    DisposableEffect(showing,hazeState) {
        if(showing && hazeState!=null) notifyBackdrop(true)
        onDispose {if(showing && hazeState!=null) notifyBackdrop(false)}
    }
    LaunchedEffect(enabled) {if(!enabled) carousel.close()}
    BackHandler(showing) {carousel.close()}

    BoxWithConstraints(modifier.fillMaxSize(),contentAlignment=AbsoluteAlignment.TopLeft) {
        val edgeX=minOf(CarouselEdge,((maxWidth-CarouselButtonSize)/2).coerceAtLeast(0.dp))
        val edgeY=minOf(CarouselEdge,(maxHeight-CarouselButtonSize).coerceAtLeast(0.dp))
        val range=with(density) {
            Offset((maxWidth-2*edgeX-CarouselButtonSize).coerceAtLeast(0.dp).toPx(),
                (maxHeight-edgeY-bottomInset-CarouselButtonSize).coerceAtLeast(0.dp).toPx())
        }
        val edgeSize=with(density) {Offset(edgeX.toPx(),edgeY.toPx())}
        val onRight=position.x>=.5f
        val stripWidth=(maxWidth-edgeX*2-CarouselButtonSize-10.dp).coerceAtLeast(0.dp)
        val stripX=if(onRight) edgeX else edgeX+CarouselButtonSize+10.dp
        val pitch=with(density) {carouselPitch(stripWidth).toPx()}
        LaunchedEffect(range) {snap?.cancel();dragged=null}
        fun resting()=Offset(range.x*(if(latestPosition.x>=.5f) 1f else 0f),range.y*latestPosition.y)

        if(showing) {
            Box(Modifier.matchParentSize().semantics {contentDescription="Close Neovim shortcuts"}
                .clickable(interactionSource=null,indication=null) {carousel.close()})
            val buttonY=edgeY+with(density) {resting().y.toDp()}
            // Leave room for the label at the top and the peeking strip below.
            val bottomLimit=(maxHeight-stripHeight-CarouselSetPeek).coerceAtLeast(0.dp)
            val stripY=(buttonY+(CarouselButtonSize-stripHeight)/2)
                .coerceIn(minOf(CarouselSetLabelOffset+extraHeight,bottomLimit),bottomLimit)
            if(stripWidth>0.dp) CarouselPanel(carousel,stripWidth,stripHeight,extraHeight,pitch,tick,hazeState,onChoose={item->
                carousel.close()
                choose(item,target)
            },modifier=Modifier.absoluteOffset(stripX,stripY-CarouselSetLabelOffset-extraHeight))
        }
        Box(Modifier.absoluteOffset {
            val at=edgeSize+(dragged ?: resting())
            IntOffset(at.x.roundToInt(),at.y.roundToInt())
        }.size(CarouselButtonSize).onGloballyPositioned {buttonCoordinates=it}.systemGestureExclusion()
            .semantics {
                contentDescription="Neovim shortcuts"
                role=Role.Button
                stateDescription=if(showing) "Open" else "Closed"
                if(enabled) {
                    onClick {carousel.toggle();true}
                    onLongClick(label="Open Neovim shortcut carousel") {carousel.show();true}
                } else disabled()
            }.pointerInput(enabled,carousel,range,pitch) {
                if(!enabled) return@pointerInput
                awaitEachGesture {
                    val down=awaitFirstDown(pass=PointerEventPass.Initial)
                    val coordinates=buttonCoordinates?.takeIf {it.isAttached} ?: return@awaitEachGesture
                    val origin=coordinates.localToScreen(down.position)
                    down.consume()
                    snap?.cancel()
                    val initial=dragged ?: resting()
                    var held=false
                    var moving=false
                    var ignoredTap=false
                    var swipe: CarouselSwipe?=null
                    var finishStroke: Job?=null
                    var swipeOrigin=origin
                    var lastStrokePoint=origin
                    var lastStrokeTime=down.uptimeMillis
                    var completed=false
                    fun finishHeldStroke() {
                        val direction=swipe?.flick(lastStrokeTime) ?: 0
                        if(direction!=0) carousel.changeSet(direction)
                        swipe=null
                        swipeOrigin=lastStrokePoint
                    }
                    val timer=scope.launch {
                        delay(viewConfiguration.longPressTimeoutMillis)
                        held=true
                        carousel.show()
                    }
                    try {
                        while(true) {
                            val change=awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull {it.id==down.id} ?: break
                            if(change.isConsumed || !coordinates.isAttached) break
                            change.consume()
                            val screen=coordinates.localToScreen(change.position)
                            val delta=screen-origin
                            if(held && swipe!=null && change.uptimeMillis-lastStrokeTime>=65) {
                                finishStroke?.cancel()
                                finishHeldStroke()
                            }
                            if(!change.pressed) {
                                completed=true
                                if(held) {
                                    swipe?.move(screen,change.uptimeMillis) {carousel.scroll(-it/pitch,tick)}
                                    swipe?.flick(change.uptimeMillis)?.takeIf {it!=0}?.let(carousel::changeSet)
                                    val at=coordinates.screenToLocal(screen)
                                    val onButton=at.x>=0 && at.x<coordinates.size.width && at.y>=0 && at.y<coordinates.size.height
                                    val item=carousel.selected().takeUnless {onButton}
                                    carousel.close()
                                    item?.let {choose(it,target)}
                                } else if(moving) {
                                    dragged?.let {released->
                                        val edge=if(released.x<range.x/2) 0f else 1f
                                        val destination=range.x*edge
                                        val y=if(range.y>0f) released.y/range.y else latestPosition.y
                                        savePosition(Offset(edge,y))
                                        snap=scope.launch {
                                            animate(released.x,destination,animationSpec=tween(180,easing=FastOutSlowInEasing)) {x,_ ->
                                                dragged=Offset(x,released.y)
                                            }
                                            dragged=null
                                        }
                                    }
                                } else if(!ignoredTap) carousel.toggle()
                                break
                            }
                            if(held) {
                                val gesture=swipe ?: CarouselSwipe(this.density,viewConfiguration.touchSlop,swipeOrigin,
                                    change.uptimeMillis-16).also {swipe=it}
                                gesture.move(screen,change.uptimeMillis) {carousel.scroll(-it/pitch,tick)}
                                lastStrokeTime=change.uptimeMillis
                                lastStrokePoint=screen
                                finishStroke?.cancel()
                                finishStroke=scope.launch {
                                    delay(65)
                                    // Give the next held stroke its own axis after the finger pauses.
                                    finishHeldStroke()
                                }
                            } else if(!carousel.open && (moving || delta.getDistance()>viewConfiguration.touchSlop)) {
                                timer.cancel()
                                moving=true
                                val at=initial+delta
                                dragged=Offset(at.x.coerceIn(0f,range.x),at.y.coerceIn(0f,range.y))
                            } else if(delta.getDistance()>viewConfiguration.touchSlop) {
                                timer.cancel()
                                ignoredTap=true
                            }
                        }
                    } finally {
                        timer.cancel()
                        finishStroke?.cancel()
                        if(!completed) {
                            dragged=null
                            if(held) carousel.close()
                        }
                    }
                }
            },contentAlignment=Alignment.Center) {
            NeovimShortcutButtonFace(showing,enabled,activeColor=colors.primary.copy(alpha=.92f),activeContentColor=colors.onPrimary)
        }
    }
}

@Composable private fun CarouselPanel(
    carousel: CarouselState,width: Dp,stripHeight: Dp,extraHeight: Dp,pitch: Float,
    onTick: ()->Unit,haze: HazeState?,onChoose: (NeovimShortcut)->Unit,modifier: Modifier,
) {
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(32.dp)
    val backdrop=LocalWorkspaceLiquidBackdrop.current
    val fallbackHaze=remember {HazeState()}
    val glassHaze=haze ?: fallbackHaze
    val panelGlass=if(backdrop!=null) Modifier.paneControlGlass(glassHaze,backdrop,shape,
        readable=true,standaloneShadow=false,frostLevel=100) else Modifier.controlPillFrost(haze,shape)
    val peekGlass=if(backdrop!=null) panelGlass else Modifier.controlPillFrost(haze,shape,opacity=.46f,blur=14.dp)
    val labelGlass=if(backdrop!=null) Modifier.paneControlGlass(glassHaze,backdrop,CircleShape,
        readable=true,standaloneShadow=false,frostLevel=100) else Modifier.controlPillFrost(haze,CircleShape)
    val scope=rememberCoroutineScope()
    val latestTick by rememberUpdatedState(onTick)
    val slide=with(LocalDensity.current) {16.dp.roundToPx()}
    val set=carousel.set
    val label=carousel.sets[set].first().group.ifBlank {"Shortcuts"}
    val labelHeight=32.dp+extraHeight
    val labelOffset=CarouselSetLabelOffset+extraHeight

    // Keep the hit area and rounded glass in place while the commands slide.
    Box(modifier.width(width).height(labelOffset+stripHeight+CarouselSetPeek)
        .pointerInput(carousel,pitch) {
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                carousel.stop()
                val gesture=CarouselSwipe(density,viewConfiguration.touchSlop,down.position,down.uptimeMillis)
                val velocity=VelocityTracker()
                val scroll: (Float)->Unit={carousel.scroll(-it/pitch,latestTick)}
                velocity.addPosition(down.uptimeMillis,down.position)
                var finished=false
                try {
                    while(true) {
                        val change=awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull {it.id==down.id} ?: break
                        gesture.move(change.position,change.uptimeMillis,scroll)
                        velocity.addPosition(change.uptimeMillis,change.position)
                        if(gesture.dragging) change.consume()
                        if(!change.pressed) {
                            finished=true
                            val direction=gesture.flick(change.uptimeMillis)
                            if(direction!=0 && carousel.changeSet(direction)) break
                            carousel.snap(if(gesture.horizontal) -velocity.calculateVelocity().x/pitch else 0f,scope,latestTick)
                            break
                        }
                    }
                } finally {
                    if(!finished && gesture.horizontal) carousel.snap(0f,scope,latestTick)
                }
            }
        },contentAlignment=AbsoluteAlignment.TopLeft) {
        if(carousel.sets.size>1 && width>40.dp) {
            for(offset in listOf(-CarouselSetPeek,CarouselSetPeek)) {
                Box(Modifier.align(Alignment.TopCenter).offset(y=labelOffset+offset)
                    .width(width-32.dp).height(stripHeight)
                    .then(peekGlass))
            }
        }
        Box(Modifier.offset(y=labelOffset).fillMaxWidth().height(stripHeight)
            .shadow(9.dp,shape,clip=true)
            .then(panelGlass)
            .semantics {
                contentDescription="Shortcut carousel"
                if(carousel.sets.size>1) customActions=listOf(
                    CustomAccessibilityAction("Previous set") {carousel.changeSet(-1)},
                    CustomAccessibilityAction("Next set") {carousel.changeSet(1)},
                )
            }) {
            Box(Modifier.fillMaxSize().graphicsLayer {compositingStrategy=CompositingStrategy.Offscreen}
                .drawWithContent {
                    drawContent()
                    val fade=minOf(13.dp.toPx(),size.width*.08f)
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent,Color.Black),0f,fade),
                        size=Size(fade,size.height),blendMode=BlendMode.DstIn)
                    drawRect(Brush.horizontalGradient(listOf(Color.Black,Color.Transparent),size.width-fade,size.width),
                        topLeft=Offset(size.width-fade,0f),size=Size(fade,size.height),blendMode=BlendMode.DstIn)
                }) {
                AnimatedContent(set,transitionSpec={
                    val direction=carousel.direction
                    (slideInVertically(tween(260,easing=FastOutSlowInEasing)) {slide*direction} + fadeIn(tween(220))) togetherWith
                        (slideOutVertically(tween(240,easing=FastOutSlowInEasing)) {-slide*direction} + fadeOut(tween(190)))
                },label="Shortcut set") {page->
                    CarouselStrip(carousel.sets[page],if(page==carousel.set) carousel.position else carousel.outgoing,
                        width,extraHeight,onChoose=if(page==carousel.set) onChoose else null)
                }
            }
        }
        Row(Modifier.padding(start=10.dp).shadow(4.dp,CircleShape)
            .then(labelGlass)
            .height(labelHeight)
            .then(if(carousel.sets.size>1) Modifier.clickable(role=Role.Button,onClickLabel="Next set") {carousel.changeSet(1)} else Modifier)
            .padding(horizontal=10.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(label,color=colors.onSurface,style=SettingsType.section,
                maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
            if(carousel.sets.size>1) {
                CarouselSetDots(carousel.sets.size,set,colors.onSurface.copy(alpha=.55f))
                Canvas(Modifier.size(12.dp)) {
                    val stroke=1.6.dp.toPx()
                    fun chevron(edge: Float,point: Float) {
                        val tip=Offset(center.x,size.height*point)
                        drawLine(colors.onSurface,Offset(size.width*.26f,size.height*edge),tip,stroke,StrokeCap.Round)
                        drawLine(colors.onSurface,tip,Offset(size.width*.74f,size.height*edge),stroke,StrokeCap.Round)
                    }
                    chevron(.40f,.18f)
                    chevron(.60f,.82f)
                }
            }
        }
    }
}

@Composable private fun CarouselSetDots(count: Int,selected: Int,muted: Color) {
    val accent=MaterialTheme.colorScheme.primary
    Canvas(Modifier.width((count*7+6).coerceAtMost(82).dp).height(8.dp)
        .semantics {contentDescription="Set ${selected+1} of $count"}) {
        val unit=size.width/(count*7+6)
        var x=1.5f*unit
        repeat(count) {index->
            val width=(if(index==selected) 10 else 4)*unit
            val height=minOf(4.dp.toPx(),width)
            drawRoundRect(if(index==selected) accent else muted,Offset(x,(size.height-height)/2),Size(width,height),CornerRadius(height/2))
            x+=width+3*unit
        }
    }
}

private val forcedExCommand=Regex("""^:(?:(?:q(?:uit)?|qa(?:ll)?|quita(?:ll)?|e(?:dit)?|bd(?:elete)?|bw(?:ipeout)?|bun(?:load)?|wq(?:all)?|xa(?:ll)?|cq(?:uit)?)!)($|\s)""",RegexOption.IGNORE_CASE)

private fun carouselLabel(item: NeovimShortcut): String {
    if(item.label!=item.keys) return item.label
    return when(item.keys) {
        ":w"->"Save"
        ":q"->"Quit"
        ":wq"->"Save and quit"
        ":wa"->"Save all"
        ":qa"->"Quit all"
        ":nohlsearch"->"Clear highlights"
        else->item.label
    }
}

@Composable private fun CarouselStrip(items: List<NeovimShortcut>,position: Float,width: Dp,extraHeight: Dp,onChoose: ((NeovimShortcut)->Unit)?) {
    val colors=MaterialTheme.colorScheme
    val center=position.roundToInt()
    val spacing=carouselPitch(width)
    val selectedWidth=carouselSelectedWidth(width)
    val neighborWidth=carouselNeighborWidth(width)
    val stripCenter=width/2
    fun centerAt(at: Float): Dp {
        val distance=abs(at)
        val step=spacing*minOf(distance,1f)+minOf(70.dp,spacing)*((distance-1f).coerceIn(0f,1f))+
            minOf(61.dp,spacing)*(distance-2f).coerceAtLeast(0f)
        return stripCenter+step*at.sign
    }

    Box(Modifier.fillMaxSize().clipToBounds(),contentAlignment=AbsoluteAlignment.TopLeft) {
        val visibleSteps=(width.value/(2*minOf(61f,spacing.value).coerceAtLeast(1f))).toInt()+2
        val indices=if(items.size==1) 0..0 else (floor(position).toInt()-visibleSteps)..(floor(position).toInt()+visibleSteps+1)
        for(index in indices) {
            val item=items[Math.floorMod(index,items.size)]
            val relative=index-position
            val distance=abs(relative)
            val selected=index==center
            val normalWidth=minOf(if(distance<1.5f) 72.dp else if(distance<2.5f) 64.dp else 58.dp,neighborWidth)
            val emphasis=(1f-distance).coerceIn(0f,1f)
            val itemWidth=normalWidth+(selectedWidth-normalWidth)*emphasis
            val x=centerAt(relative)
            val visibleWidth=minOf(width,x+itemWidth/2)-maxOf(0.dp,x-itemWidth/2)
            if(visibleWidth<minOf(14.dp,itemWidth/2)) continue
            val dangerous=forcedExCommand.containsMatchIn(item.keys.trim())
            val ink=when {
                selected && dangerous -> colors.onError
                selected -> colors.onPrimary
                dangerous -> colors.onErrorContainer
                else -> colors.onSurface
            }
            val fill=when {
                dangerous && selected -> colors.error
                dangerous -> colors.errorContainer
                selected -> colors.primary
                else -> Color.Transparent
            }
            val itemShape=RoundedCornerShape(16.dp)
            Box(Modifier.align(AbsoluteAlignment.CenterLeft).absoluteOffset(x=x-itemWidth/2)
                .size(itemWidth,40.dp+10.dp*emphasis+extraHeight).clip(itemShape).background(fill)
                .then(if(onChoose!=null) Modifier.selectable(selected,role=Role.Button) {onChoose(item)} else Modifier.clearAndSetSemantics {})
                .padding(horizontal=4.dp),contentAlignment=Alignment.Center) {
                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    val textStyle=TextStyle(platformStyle=PlatformTextStyle(includeFontPadding=false))
                    Text(carouselLabel(item),color=ink,
                        style=textStyle.merge(SettingsType.row).copy(
                            fontWeight=if(selected) FontWeight.SemiBold else FontWeight.Medium),
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(item.keys,color=if(selected) ink.copy(alpha=.9f) else ink,
                        style=textStyle.merge(SettingsType.detail).copy(fontFamily=MonoUi),
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}
