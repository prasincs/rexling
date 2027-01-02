package dev.shulhi.rex

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.chrisbanes.haze.HazeState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.Backdrop

internal class PaneSwipeBackdrop(val side: TabBarPosition) {
    var railWidth by mutableIntStateOf(0)
    var reveal by mutableStateOf<()->Float>({0f})
}

/** The pages to draw and their side of the shown one. A slide can go to any pane, so it takes the place of the neighbour there. */
internal fun carouselPages(count: Int,index: Int,neighborSide: Int,slideTarget: Int=-1,slideSide: Int=0): List<Pair<Int,Int>> {
    if(slideTarget in 0 until count && slideTarget!=index) return listOf(index to 0,slideTarget to slideSide)
    val offsets=when(count) {0->emptyList();1->listOf(0);2->listOf(0,neighborSide);else->listOf(-1,0,1)}
    return offsets.map {Math.floorMod(index+it,count) to it}
}

@Composable internal fun TerminalCarousel(blocks: List<BlockItem>,selectedBlock: String,liveBlock: String,
    liveScreen: TerminalScreen?,previewFrame: (String)->TerminalScreen?,programs: Map<String,ProgramIdentity>,controlled: Boolean,fontSize: Float,
    onInput: (String)->Unit,onScroll: (Int)->Unit,onWheel: (Int,Int,Int,Int,Int)->Unit,onActivate: (Boolean)->Unit,onBottom: ()->Unit,onDimensions: (Int,Int)->Unit,onSelect: (String)->Unit,onPanes: ()->Unit,
    onView: (TerminalView)->Unit,modifier: Modifier=Modifier,bindLiveView: ((String,TerminalView)->Boolean)?=null,
    onMouseClick: (Int,Int,Int,Int)->Unit={_,_,_,_->},mouseTarget: ()->String={""},onImage: (android.net.Uri,()->Unit)->Boolean={_,release->release();false},onPaste: ()->Boolean={false},imageTarget: ()->String=mouseTarget,bottomControlsInset: androidx.compose.ui.unit.Dp=0.dp,paneLayout: List<PanePlacement> = emptyList(),titles: Map<String,String> = emptyMap(),directories: Map<String,String> = emptyMap(),hazeState: HazeState?=null,captureBackdrop: Boolean=false,imeEnterSubmits: Boolean=false,keyboardChrome: ()->Int={0},squareCorners: Boolean=false,extendsUnderNavigation: Boolean=false,
    navigationClearance: Dp=0.dp,bottomOverlayInset: Dp=0.dp,headerHeightSaved: ()->Int={0},headerOverlap: ()->Int={0},floatingMotion: FloatingPaneMotion?=null,swipeBackdrop: PaneSwipeBackdrop?=null,
    paneIndicatorStyle: PaneIndicatorStyle=PaneIndicatorStyle.DOTS,scrollbackHeaderPx: Int=0,drawUnderHeader: Boolean=false,fitToKeyboard: Boolean=false,wideTypingInset: Dp?=null,
    dockSwipeMap: MutableState<SwipeMap?>?=null,groupedLatestPane: String?=null,onHorizontalWheel: ((Int, Int, Int, Int, Int) -> Unit)? = null,typography: TerminalTypography=TerminalTypography(),
    slideToSelected: Boolean=false) {
    val switchLayout=remember(paneLayout,blocks) {paneLayout.filter {p->blocks.any {it.id==p.id}}.sortedBy {it.layer}}
    val hasMinimap=blocks.all {b->switchLayout.any {it.id==b.id}}
    val localHaze=remember {HazeState()}
    val haze=hazeState ?: localHaze
    val imeInsets=WindowInsets.ime
    @OptIn(ExperimentalLayoutApi::class) val keyboardOpen=WindowInsets.isImeVisible
    val density=LocalDensity.current
    val navigationInsets=WindowInsets.navigationBars
    val palette=LocalTerminalPalette.current
    val backdrop=MaterialTheme.colorScheme.background
    val scope=rememberCoroutineScope()
    val keepAwake=LocalKeepScreenAwake.current
    val imeHandoff=remember {TerminalImeHandoff(BlockItem::id)}
    var visualId by remember {mutableStateOf(selectedBlock)}
    var drag by remember {mutableFloatStateOf(0f)}
    var settledSwipeOffset by remember {mutableFloatStateOf(0f)}
    var dragging by remember {mutableStateOf(false)}
    var settling by remember {mutableStateOf(false)}
    var settlingTarget by remember {mutableStateOf<String?>(null)}
    var slideSide by remember {mutableIntStateOf(0)}
    if(visualId!=selectedBlock && blocks.none {it.id==visualId}) {
        visualId=selectedBlock
        if(settling) {drag=0f;slideSide=0;settling=false}
    }
    LaunchedEffect(dragging || settling) {
        android.os.Trace.setCounter("Rexlink.paneMotion",if(dragging || settling) 1L else 0L)
    }
    DisposableEffect(Unit) {onDispose {
        android.os.Trace.setCounter("Rexlink.paneMotion",0L)
    }}
    val latestSelect by rememberUpdatedState(onSelect)
    val index=blocks.indexOfFirst {it.id==visualId}.coerceAtLeast(0)
    BoxWithConstraints(if(swipeBackdrop==null) modifier.clipToBounds() else modifier) {
        val cardWidth=maxWidth.coerceAtLeast(80.dp)
        val cardLeft=0.dp
        val stride=with(LocalDensity.current){(cardWidth+8.dp).toPx()}
        val leftPx=with(LocalDensity.current){cardLeft.toPx()}
        val revealDistance=with(LocalDensity.current) {24.dp.toPx()}
        DisposableEffect(swipeBackdrop,stride,revealDistance) {
            swipeBackdrop?.reveal={
                val distance=abs(drag)
                (minOf(distance,abs(stride-distance))/revealDistance).coerceIn(0f,1f)
            }
            onDispose {swipeBackdrop?.reveal={0f}}
        }
        val candidate by remember(stride,blocks) {derivedStateOf {
            if(settling) blocks.indexOfFirst {it.id==(settlingTarget ?: visualId)}.coerceAtLeast(0) else {
                val current=blocks.indexOfFirst {it.id==visualId}.coerceAtLeast(0)
                if(blocks.isEmpty()) 0 else Math.floorMod(current+if(drag< -stride*.12f) 1 else if(drag>stride*.12f) -1 else 0,blocks.size)
            }
        }}
        val flingSpeed=with(LocalDensity.current){450.dp.toPx()}
        fun settle(target: String,step: Int) {
            val from=visualId
            Snapshot.withMutableSnapshot {settlingTarget=target;settling=true;dragging=false}
            scope.launch {
                val animation=Animatable(drag)
                animation.animateTo(if(target==from) 0f else -step*stride,tween(190)) {if(visualId==from) drag=value}
                if(visualId==from) Snapshot.withMutableSnapshot {
                    visualId=target
                    settledSwipeOffset=if(target==from) 0f else step.toFloat()
                    dockSwipeMap?.value=null
                    drag=0f;slideSide=0;settling=false
                }
            }
        }
        fun finish(dx: Float,velocity: Float) {
            val step=if(dx < -stride*.18f || (dx< -20f && velocity < -flingSpeed)) 1 else if(dx > stride*.18f || (dx>20f && velocity>flingSpeed)) -1 else 0
            val target=blocks.getOrNull(if(blocks.isEmpty()) 0 else Math.floorMod(index+step,blocks.size))?.id ?: visualId
            settle(target,step)
            if(target!=visualId) latestSelect(target)
        }
        LaunchedEffect(selectedBlock,settling,dragging) {
            if(settling || dragging || visualId==selectedBlock) return@LaunchedEffect
            val target=blocks.indexOfFirst {it.id==selectedBlock}
            if(slideToSelected && target>=0) {
                slideSide=if(target>index) 1 else -1
                settle(selectedBlock,slideSide)
            } else Snapshot.withMutableSnapshot {visualId=selectedBlock;settlingTarget=selectedBlock;drag=0f}
        }
        // Two-pane rings share one neighbor: render it on the gesture side so
        // each real pane keeps one AndroidView and one stable key.
        val neighborSide by remember { derivedStateOf { if(drag>0) -1 else 1 } }
        val showScrollToLatest by remember(visualId,liveBlock,liveScreen,previewFrame) {
            derivedStateOf {
                val frame=liveScreen.takeIf {visualId==liveBlock} ?: previewFrame(visualId) ?: imeHandoff.frame(visualId)
                (frame?.scroll?.below ?: 0)>0
            }
        }
        val chromeClearance = wideTypingInset ?: if(keyboardOpen) 106.dp else maxOf(bottomOverlayInset, navigationInsets.asPaddingValues().calculateBottomPadding() + 60.dp)
        val scrollbackBottomExtension=with(density) { chromeClearance.toPx() }
        val slideTarget=if(slideSide==0) -1 else blocks.indexOfFirst {it.id==settlingTarget}
        val pages=carouselPages(blocks.size,index,neighborSide,slideTarget,slideSide).map {(page,offset)->blocks[page] to offset}
        val retained=imeHandoff.retainFor(pages.map {it.first})
        val minimizing=floatingMotion?.minimizing?.takeIf {snapshot->
            snapshot.carouselPane!=null && paneLayout.any {it.id==snapshot.id && it.minimized}
        }
        val mountedPages=pages+listOfNotNull(
            retained?.takeUnless {it.pane.id==minimizing?.id}?.let {it.pane to 4},
            minimizing?.carouselPane?.let {it to 0},
        )
        val motion=dragging || settling
        val showLatestButton=visualId!=groupedLatestPane && showScrollToLatest && !motion && minimizing==null
        val controlBackdrop=rememberPaneControlBackdrop(showLatestButton,Color(palette.background))
        val railExtension=if(motion && swipeBackdrop!=null) Modifier.layout {measurable,constraints->
            // Give the haze source room behind the rail and report the original viewport width.
            val inset=swipeBackdrop.railWidth
            val backdrop=measurable.measure(constraints.offset(horizontal=inset))
            layout(constraints.maxWidth,backdrop.height) {
                backdrop.placeRelative(if(swipeBackdrop.side==TabBarPosition.LEFT) -inset else 0,0)
            }
        } else Modifier
        val pageInset=if(motion && swipeBackdrop!=null) Modifier.layout {measurable,constraints->
            val inset=swipeBackdrop.railWidth
            val page=measurable.measure(constraints.offset(horizontal=-inset))
            layout(page.width+inset,page.height) {
                page.placeRelative(if(swipeBackdrop.side==TabBarPosition.LEFT) inset else 0,0)
            }
        } else Modifier
        Box(Modifier.fillMaxSize().then(railExtension)
            .then(if(captureBackdrop || (motion && swipeBackdrop!=null) ||
                (controlBackdrop==null && showLatestButton)) Modifier.captureHaze(haze) else Modifier)
            .then(if(controlBackdrop!=null) Modifier.layerBackdrop(controlBackdrop) else Modifier)
            .clipToBounds().then(pageInset)) {
        for((block,offset) in mountedPages) {
            val outgoing=minimizing?.takeIf {it.id==block.id}
            val retiring=retained?.pane?.id==block.id
            val center=offset==0 && !retiring && outgoing==null
            val preferredFrame=outgoing?.frame ?: if(retiring) retained!!.frame else liveScreen.takeIf {block.id==liveBlock}
            val pageOffset=offset*stride
            key(block.id) {
                DisposableEffect(block.id,floatingMotion) {onDispose {imeHandoff.remove(block.id);floatingMotion?.forget(block.id)}}
                val trackFloating=center && paneLayout.any {it.id==block.id && it.floating}
                val shape=if(motion) RoundedCornerShape(28.dp) else if(squareCorners) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(21.dp)
                var keyboardFocus by remember {mutableStateOf<TerminalKeyboardFocus?>(null)}
                val keyboardPan=remember {TerminalImePanState()}
                Box(Modifier.width(cardWidth).fillMaxHeight().graphicsLayer {
                    val position=pageOffset+drag
                    translationX=kotlin.math.round(leftPx+position)
                    alpha=if(retiring && outgoing==null) 0f else 1f
                    if(outgoing!=null)
                        applyFloatingMinimize(checkNotNull(floatingMotion),outgoing)
                }.then(if(trackFloating) Modifier.floatingPaneViewport(block.id,floatingMotion,shape) else Modifier)
                    .then(if(outgoing!=null) Modifier.zIndex(1f).testTag("Minimizing floating pane") else Modifier)
                    .clip(shape).background(Color(palette.background))
                    .paneScrim(backdrop) {(abs(pageOffset+drag)/stride).coerceIn(0f,1f)*.48f}
                    .then(if(center || retiring || outgoing!=null) Modifier else Modifier.clickable(role=Role.Button){latestSelect(block.id)})) {
                    val files = LocalFilesWorkspace.current
                    if (files != null && block.id in files.browsers) {
                        Box(Modifier.fillMaxSize().draggable(rememberDraggableState { delta ->
                            if (!settling) { dragging = true; settledSwipeOffset = 0f; drag += delta }
                        }, Orientation.Horizontal, enabled = center && blocks.size > 1,
                            onDragStopped = { velocity -> if (!settling) finish(drag, velocity) })) {
                            FilesPane(files, block.id, center, with(density) { scrollbackHeaderPx.toDp() }, chromeClearance) { if (!center) latestSelect(block.id) }
                        }
                    } else CarouselPageFrame(block.id,preferredFrame,previewFrame,imeHandoff) {frame->
                        Box(Modifier.fillMaxSize()) {
                            if(frame!=null) AndroidView(
                                factory={TerminalView(it)},modifier=Modifier.fillMaxSize().terminalImeViewport(imeInsets,navigationInsets,keyboardChrome,
                                    extendsUnderNavigation,headerHeightSaved,headerOverlap,pan=keyboardPan,fitToKeyboard=fitToKeyboard) {keyboardFocus}.clipToBounds(),
                                update={view ->
                                    view.keyboardViewportFitted=fitToKeyboard && center && block.id==liveBlock
                                    view.keepAwakeMode=if(center) keepAwake else KeepScreenAwake.SYSTEM
                                    if(trackFloating) floatingMotion?.trackView(block.id,view)
                                    imeHandoff.mount(block,view)
                                    view.onInputConnectionReady={if(center) imeHandoff.served(block.id,view)}
                                    view.onKeyboardFocus={keyboardFocus=it}
                                    keyboardFocus=view.keyboardFocus
                                    if(outgoing==null) {
                                        view.keyboardPan=keyboardPan.takeIf {center && block.id==liveBlock}
                                        if(view.keyboardPan==null) keyboardPan.followCursor()
                                    }
                                    view.onDimensions=if(center && block.id==liveBlock) onDimensions else {_,_->}
                                    view.setTerminalPaddingDp(12, 0, chromeClearance.value.roundToInt(), headerGutter=scrollbackHeaderPx,bottomDensity=density.density)
                                    view.drawUnderHeader=drawUnderHeader && center
                                    view.scrollbackBottomExtension=scrollbackBottomExtension
                                    view.palette=palette;view.textSp=fontSize;view.typography=typography
                                    if(outgoing!=null) {
                                        if(view.screen==null) view.screen=frame
                                    } else if(retiring || block.id!=liveBlock || bindLiveView?.invoke(block.id,view)!=true) view.screen=frame
                                    view.interactive=center
                                    view.keyboardSuggestions=programs[block.id]?.kind!=ProgramKind.NEOVIM
                                    view.imeEnterSubmits=imeEnterSubmits
                                    view.controlled=center && controlled && block.id==liveBlock
                                    view.imageInputTarget=imageTarget
                                    view.onImage=if(center && block.id==liveBlock) onImage else {_,release->release();false}
                                    view.onPaste=if(center && block.id==liveBlock) onPaste else ({false})
                                    view.onInput=onInput
                                    view.onMouseClick=if(center && block.id==liveBlock) onMouseClick else ({_,_,_,_->})
                                    view.mouseTarget=mouseTarget
                                    view.onActivate=if(center && block.id==liveBlock) onActivate else ({})
                                    view.onWheel=if(center && block.id==liveBlock) onWheel else ({_,_,_,_,_->})
                                    view.reservePaneSwipeEdges=center && blocks.size>1
                                    view.onHorizontalWheel = onHorizontalWheel.takeIf {
                                        center && block.id == liveBlock && programs[block.id]?.supportsHorizontalScroll == true
                                    }
                                    view.onScroll=if(center && block.id==liveBlock) onScroll else {_->}
                                    view.onPaneDrag=if(center) {dx,active ->
                                        if(!settling) {
                                            settledSwipeOffset=0f
                                            dragging=active
                                            drag=if(blocks.size<2) dx*.2f else dx
                                            if(!active) drag=0f
                                        }
                                    } else null
                                    view.onPaneDragEnd=if(center) {dx,velocity->if(!settling) finish(dx,velocity)} else null
                                    view.importantForAccessibility=if(center) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    if(center) onView(view)
                                })
                            else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                                val color=MaterialTheme.colorScheme.onSurfaceVariant
                                if(center) OpeningTerminalLabel(color)
                                else Text(block.label,fontFamily=MonoUi,style=ChromeType.row,color=color)
                            }
                            if(!keyboardOpen && bottomOverlayInset>4.dp) DockContentFade(Color(palette.background),chromeClearance)
                        }
                    }
                }
            }
        }
        }

        if(showLatestButton) {
            val edge=8.dp
            ScrollToLatestButton(haze,Modifier.align(Alignment.BottomEnd)
                .padding(end=edge,bottom=edge+maxOf(chromeClearance,bottomControlsInset)),
                launchDestination=visualId==liveBlock,backdrop=controlBackdrop,onClick=onBottom)
        }
        if(dockSwipeMap!=null) {
            val target=if(motion && slideSide==0 && blocks.size>1) blocks.getOrNull(candidate)?.id else null
            DisposableEffect(dockSwipeMap,switchLayout,target,visualId,stride,blocks) {
                dockSwipeMap.value=target?.let {
                    val from=blocks.indexOfFirst {block->block.id==visualId}.coerceAtLeast(0)
                    SwipeMap(if(hasMinimap) switchLayout else emptyList(),it,visualId,
                        blocks[Math.floorMod(from-1,blocks.size)].id,blocks[(from+1)%blocks.size].id) {
                        if(dragging || settling) (-drag/stride).coerceIn(-1f,1f) else settledSwipeOffset
                    }
                }
                onDispose {dockSwipeMap.value=null}
            }
        }

    }
}

@Composable private fun CarouselPageFrame(
    block: String,preferred: TerminalScreen?,previewFrame: (String)->TerminalScreen?,handoff: TerminalImeHandoff<BlockItem>,
    content: @Composable (TerminalScreen?)->Unit,
) {
    // Observe this pane from its own recompose scope, independently of the other mounted pages.
    val frame=preferred ?: remember(block,previewFrame) {
        derivedStateOf(referentialEqualityPolicy()) {previewFrame(block)}
    }.value ?: handoff.frame(block)
    content(frame)
}
