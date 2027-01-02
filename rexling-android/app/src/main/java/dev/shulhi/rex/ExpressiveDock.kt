package dev.shulhi.rex

import kotlin.math.roundToInt

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.floor
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import androidx.compose.ui.unit.sp

@Composable internal fun ExpressiveIcon(icon: ChromeIcon, label: String, onClick: ()->Unit,
    modifier: Modifier=Modifier.size(52.dp), fill: Color=MaterialTheme.colorScheme.surfaceContainerLowest,
    ink: Color=MaterialTheme.colorScheme.onSurface, radius: Int=20, badge: Int=0,showDot: Boolean=false,enabled: Boolean=true,onHold: (() -> Unit)?=null,
    shape: androidx.compose.ui.graphics.Shape=RoundedCornerShape(radius.dp),
    iconSize: androidx.compose.ui.unit.Dp=24.dp) {
    val interaction=remember {MutableInteractionSource()}
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if(pressed) .95f else 1f,MaterialTheme.motionScheme.fastSpatialSpec(),label="Control press")
    Box(modifier.graphicsLayer {scaleX=scale;scaleY=scale}.clip(shape).background(fill).combinedClickable(interactionSource=interaction,indication=LocalIndication.current,enabled=enabled,role=Role.Button,onLongClick=onHold,onClick=onClick)
        .semantics {contentDescription=label;if(showDot) stateDescription="Unread activity"},contentAlignment=Alignment.Center) {
        ChromeSymbol(icon,Modifier.size(iconSize),if(enabled) ink else MaterialTheme.colorScheme.onSurface.copy(alpha=.38f))
        if(showDot) ExpressiveUnreadDot("Unread dot $label")
        if(badge>0) Badge(Modifier.align(Alignment.TopEnd).padding(top=2.dp,end=2.dp),containerColor=MaterialTheme.colorScheme.onTertiaryContainer) {
            Text(badge.toString(),color=MaterialTheme.colorScheme.tertiaryContainer)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable internal fun WorkingTile(modifier: Modifier, color: Color, glyphScale: Float = 1f) {
    if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
        LoadingIndicator(modifier.scale(glyphScale), color = color)
    } else {
        LoadingIndicator(progress = { 0f }, modifier = modifier.scale(glyphScale), color = color)
    }
}

internal val ColorScheme.dockFill: Color
    get() = if (surface.luminance() > .5f) surface else surfaceContainer

@Composable internal fun Modifier.dockSurface(colors: ColorScheme, haze: HazeState? = null,
    shape: androidx.compose.ui.graphics.Shape=CircleShape): Modifier =
    clip(shape)
        .then(if (haze == null) Modifier.background(colors.dockFill)
            else Modifier.chromeBlur(haze, colors.dockFill, opacity = .68f, radius = 18.dp, desaturate = false))
        .border(1.dp,colors.outlineVariant,shape)

internal val ColorScheme.dockHighlight: Color
    get() = if (surface.luminance() > .5f) surfaceVariant else surfaceContainerHigh

/** Draw behind the icons so taps and accessibility targets stay stationary. */
internal fun Modifier.movingPaneHighlight(position: ()->Float,count: Int,width: Dp,height: Dp,
    color: Color,gap: Dp=0.dp,groupEnd: Dp?=null,extraWidth: Dp=0.dp,groupStart: Dp?=null): Modifier = drawBehind {
    val pos=position().coerceIn(0f,(count-1).coerceAtLeast(0).toFloat())
    val fraction=pos-floor(pos)
    // Match the rounded pixel widths used to place the children, including the last slot.
    val w=(width+extraWidth).roundToPx().toFloat()
    val h=height.roundToPx().toFloat()
    val stride=(width.roundToPx()+gap.roundToPx()).toFloat()
    val stretch=stride*.25f*4*fraction*(1-fraction)
    val rtl=layoutDirection==LayoutDirection.Rtl
    val x=if(rtl) size.width-w-pos*stride else pos*stride
    val top=(size.height-h)/2
    val startWeight=(1f-pos).coerceIn(0f,1f)
    val startRadius=h/2+((groupStart?.toPx() ?: h/2)-h/2)*startWeight
    val endWeight=(pos-(count-2)).coerceIn(0f,1f)
    val endRadius=h/2+((groupEnd?.toPx() ?: h/2)-h/2)*endWeight
    // A narrow slot can fit the full end cap if the opposite corners use the remaining width.
    // Otherwise Skia scales all four corners, flattening the edge next to the dock outline.
    val span=w+2*stretch
    val end=CornerRadius(minOf(endRadius,span/2+(endRadius-span/2).coerceAtLeast(0f)*endWeight))
    val start=CornerRadius(minOf(startRadius,span-end.x))
    val left=if(rtl) end else start
    val right=if(rtl) start else end
    drawPath(Path().apply {addRoundRect(RoundRect(Rect(x-stretch,top,x+w+stretch,top+h),left,right,right,left))},color)
}

@Composable internal fun BoxScope.ExpressiveUnreadDot(tag: String) {
    UnreadDot(tag, outline=Color.White)
}

internal data class SwipeMap(val layout: List<PanePlacement>, val pane: String,val origin: String=pane,val previous: String=pane,val next: String=pane,val offset: ()->Float={0f})

private val LocalDockedFaceHeight=compositionLocalOf {30.dp}

@Composable internal fun ExpressivePanePill(blocks: List<BlockItem>, selected: String,
    programs: Map<String,ProgramIdentity>, working: Set<String>, onPane: (String)->Unit,onList: ()->Unit, unreadPanes: Map<String,Int> = emptyMap(), swipeMap: SwipeMap?=null, compactWhenNeeded: Boolean=false, miniDock: Boolean=false) {
    if (blocks.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val scroll=rememberScrollState()
    val slotWidth=if(miniDock) 28.dp else if(compactWhenNeeded) 24.dp else 46.dp
    val docked=compactWhenNeeded && !miniDock
    val slotHeight=if(docked) LocalDockedFaceHeight.current else if(miniDock) 28.dp else 44.dp
    val selectedIndex=blocks.indexOfFirst {it.id==selected}
    val origin=blocks.indexOfFirst {it.id==swipeMap?.origin}
    // A completed drag has already animated to its destination. Start the idle
    // indicator there on its first frame; only later tap changes need a spring.
    val highlight=remember(blocks.map {it.id},origin>=0) {Animatable(selectedIndex.coerceAtLeast(0).toFloat())}
    val spring=MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(highlight,selectedIndex) {
        if(origin<0 && selectedIndex>=0) highlight.animateTo(selectedIndex.toFloat(),spring)
    }
    val position={
        if(origin>=0 && swipeMap!=null) {
            val offset=swipeMap.offset()
            val neighbor=Math.floorMod(origin+if(offset<0) -1 else 1,blocks.size)
            origin+(neighbor-origin)*kotlin.math.abs(offset)
        } else highlight.value
    }
    if(swipeMap!=null && swipeMap.layout.isNotEmpty()) {
        // The parent already supplies 3.dp. Place the visible edge 6.dp past the tangent.
        val endRadius=when {
            docked && LocalDockedTabGroup.current -> dockJoinRadius
            docked -> (slotHeight+6.dp)/2
            miniDock -> 17.dp
            else -> 26.dp
        }
        val endInset=endRadius-3.dp-6.dp
        val mapHeight=if(docked) (slotHeight-5.dp).coerceAtLeast(0.dp) else minOf(36.dp,slotHeight-6.dp)
        val mapWidth=if(docked) mapHeight*4/3 else minOf(mapHeight*4/3,(slotWidth*blocks.size-9.dp).coerceAtLeast(0.dp))
        Box(Modifier.padding(start=4.dp,end=endInset.coerceAtLeast(0.dp)).offset(x=(-endInset).coerceAtLeast(0.dp)).height(slotHeight),contentAlignment=Alignment.CenterEnd) {
            PanePositionMap(swipeMap.layout,swipeMap.pane,Modifier.widthIn(max=mapWidth).aspectRatio(4f/3f).semantics {
                contentDescription="Pane switch layout"
                stateDescription=swipeMap.pane
            }, highContrast=colors.surface.luminance()<.45f, swipe=swipeMap)
        }
        return
    }
    BoxWithConstraints(Modifier.padding(start=4.dp)) {
        val faceWidth=if(docked) (maxWidth/blocks.size).coerceIn(slotWidth,maxOf(slotWidth,slotHeight)) else slotWidth
        val dots=compactWhenNeeded && slotWidth*blocks.size>maxWidth
        if(dots) {
            val index=blocks.indexOfFirst {it.id==selected}.coerceAtLeast(0)
            Box(Modifier.height(slotHeight).clip(CircleShape)
                .combinedClickable(role=Role.Button,onClick=onList,onLongClickLabel="Pane list",onLongClick=onList)
                .semantics {
                    contentDescription="Pane position indicator"
                    stateDescription=buildString {
                        append("Pane ${index+1} of ${blocks.size}")
                        if(working.isNotEmpty()) append(", working")
                        if(unreadPanes.isNotEmpty()) append(", unread activity")
                    }
                },contentAlignment=Alignment.Center) {
                PanePositionIndicator(if(origin>=0) origin else index,blocks.size,offset={swipeMap?.offset?.invoke() ?: 0f},
                    animatedPosition=if(origin<0) position else null)
                if(unreadPanes.isNotEmpty()) ExpressiveUnreadDot("Pane indicator unread dot")
            }
        } else Row(Modifier.padding(end=if(!compactWhenNeeded) 1.dp else 0.dp).horizontalScroll(scroll).then(
            if(selectedIndex>=0 && selected !in working) Modifier.movingPaneHighlight(position,blocks.size,faceWidth,slotHeight,colors.dockHighlight,
                groupEnd=if(LocalDockedTabGroup.current) dockJoinRadius-3.dp else null)
            else Modifier)) {
            for (block in blocks) {
                val active = block.id == selected
                val busy = block.id in working
                val workingFace = if (active && colors.surface.luminance() < .5f) colors.dockHighlight else colors.surfaceContainerHighest
                Box(Modifier.size(faceWidth,slotHeight).clip(CircleShape)
                    .combinedClickable(role=Role.Button, onLongClickLabel="Pane list", onLongClick=onList, onClick={onPane(block.id)})
                    .semantics {
                        contentDescription = block.label.ifBlank { "Pane" }
                        this.selected = active
                        when {
                            block.id in unreadPanes -> stateDescription = if (busy) "Working, unread activity" else "Unread activity"
                            busy -> stateDescription = "Working"
                        }
                    },
                    contentAlignment=Alignment.Center) {
                    if (busy) WorkingTile(Modifier.size(slotHeight),
                        workingFace, glyphScale = 1.38f)
                    ProgramIcon(programs[block.id] ?: ProgramIdentity.Terminal, Modifier.size(if(compactWhenNeeded) 13.dp else 16.dp),
                        if(active) colors.onSurface else colors.secondary,
                        background = if(busy) workingFace else if(active) colors.dockHighlight else colors.dockFill)
                    if (block.id in unreadPanes) ExpressiveUnreadDot("Pane unread dot ${block.id}")
                }
            }
        }
    }
}

@Composable internal fun ExpressiveTopActions(showEye: Boolean, showMenu: Boolean,
    onActivity: () -> Unit, onMenu: () -> Unit, modifier: Modifier=Modifier,onPaneControls: (() -> Unit)?=null,joinedStart: Boolean=false,buttonSize: Dp=44.dp) {
    if(!showEye && !showMenu) return
    val colors=MaterialTheme.colorScheme
    Row(modifier,horizontalArrangement=Arrangement.spacedBy(2.dp)) {
        if(showEye) ExpressiveIcon(ChromeIcon.EYE,"Activity",onActivity,Modifier.size(buttonSize),
            fill=colors.surfaceContainer,iconSize=buttonSize/2,showDot=true,
            shape=if(joinedStart) {if(showMenu) RoundedCornerShape(7.dp) else RoundedCornerShape(7.dp,22.dp,22.dp,7.dp)} else if(showMenu) RoundedCornerShape(22.dp,7.dp,7.dp,22.dp) else CircleShape)
        if(showMenu) ExpressiveIcon(ChromeIcon.MORE,"Terminal menu",onMenu,Modifier.size(buttonSize),onHold=onPaneControls,
            fill=colors.surfaceContainer,iconSize=buttonSize/2,
            shape=if(showEye || joinedStart) RoundedCornerShape(7.dp,22.dp,22.dp,7.dp) else CircleShape)
    }
}

internal val DockKeyboardShape=RoundedCornerShape(18.dp)

internal val DockHorizontalInset = 12.dp
internal val KeyRowHorizontalInset = 10.dp

internal val MiniDockFaceHeight = 34.dp
internal val CompactDockActionWidth = 50.dp
internal val CompactDockActionHeight = 44.dp
internal val DockActionWidth = 56.dp
internal val DockActionHeight = 52.dp

@Composable internal fun DockPrimaryAction(icon: ChromeIcon, label: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, gesture: Modifier = Modifier, joined: Boolean = false,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp,shapeOverride: androidx.compose.ui.graphics.Shape?=null) {
    val colors = MaterialTheme.colorScheme
    ExpressiveIcon(icon,label,onClick,modifier.size(DockActionWidth,DockActionHeight).then(gesture),
        fill=colors.primary,ink=colors.onPrimary,iconSize=iconSize,
        shape=shapeOverride ?: if(joined) RoundedCornerShape(7.dp,26.dp,26.dp,7.dp) else DockKeyboardShape)
}

@Composable internal fun SidebarVisibilityButton(expand: Boolean,onClick: ()->Unit,modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape=DockKeyboardShape) {
    ExpressiveIcon(ChromeIcon.SIDEBAR,
        if(expand) "Show pinned sidebar" else "Hide sidebar",onClick,modifier,
        fill=MaterialTheme.colorScheme.surfaceContainer,iconSize=24.dp,shape=shape)
}

// A weighted main dock is measured after the floating group. Reserve the width its
// title needs, up to half the space shared by the two labels when both are long.
@Composable private fun Modifier.reserveDockTitle(title: String, typing: Boolean, controls: Dp): Modifier {
    val measurer=rememberTextMeasurer()
    val style=if(typing) ExpressiveType.detail.copy(fontWeight=FontWeight.SemiBold) else ExpressiveType.group
    val titlePixels=remember(measurer,title,style) {measurer.measure(title,style=style,maxLines=1).size.width}
    val titleChrome=if(typing) 43.dp else 54.dp
    return layout {measurable,constraints->
        val shared=(constraints.maxWidth-controls.roundToPx()).coerceAtLeast(0)
        val reserved=(titlePixels+titleChrome.roundToPx()).coerceAtMost(shared/2)
        val limit=(shared-reserved).coerceIn(constraints.minWidth,constraints.maxWidth)
        val child=measurable.measure(constraints.copy(maxWidth=limit))
        layout(child.width,child.height) {child.placeRelative(0,0)}
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable private fun DockTabCounter(tabs: Int, working: Boolean, tabLeft: MutableState<Float?>?) {
    val colors=MaterialTheme.colorScheme
    val motionEnabled=android.animation.ValueAnimator.areAnimatorsEnabled()
    val transition by animateFloatAsState(if(working) 1f else 0f,
        MaterialTheme.motionScheme.fastEffectsSpec(),label="Tab count outline")
    val fraction=if(motionEnabled) transition.coerceIn(0f,1f) else if(working) 1f else 0f
    val ink=colors.secondary
    val squareWidth=with(androidx.compose.ui.platform.LocalDensity.current) {22.dp.roundToPx()}
    DisposableEffect(tabLeft) { onDispose { tabLeft?.value=null } }
    Box(Modifier.size(30.dp).then(if(tabLeft==null) Modifier else Modifier.onGloballyPositioned {
        tabLeft.value=it.positionInRoot().x+((it.size.width-squareWidth)/2f).roundToInt()
    }),contentAlignment=Alignment.Center) {
        if(fraction<1f) Spacer(Modifier.size((22+4*fraction).dp)
            .border(1.5.dp,ink.copy(alpha=.72f*(1f-fraction)),RoundedCornerShape((4+9*fraction).dp)))
        if(fraction>0f) {
            val ring=Modifier.size(26.dp).graphicsLayer {alpha=fraction}.clearAndSetSemantics {}
            val stroke=with(androidx.compose.ui.platform.LocalDensity.current) {
                androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx(),cap=androidx.compose.ui.graphics.StrokeCap.Round)
            }
            if(motionEnabled) CircularWavyProgressIndicator(modifier=ring,color=ink,trackColor=colors.outlineVariant,
                stroke=stroke,trackStroke=stroke)
            else CircularWavyProgressIndicator(progress={.28f},modifier=ring,color=ink,trackColor=colors.outlineVariant,
                stroke=stroke,trackStroke=stroke)
        }
        Text(tabs.toString(),color=ink,style=ExpressiveType.count.copy(fontWeight=FontWeight.Medium),maxLines=1)
    }
}

@Composable internal fun ExpressiveDock(tabTitle: String, session: String, tabs: Int, menuOpen: Boolean,
    anotherTabWorking: Boolean, onTabs: ()->Unit, onSessions: ()->Unit, onPrevious: (()->Unit)?,
    onKeyboard: ()->Unit, wide: Boolean=false, haze: HazeState?=null, onLatest: (() -> Unit)?=null, onCompose: (() -> Unit)?=null,onRestoreSidebar: (() -> Unit)?=null,floatingButton: (@Composable (Modifier)->Unit)?=null,contextProgram: ProgramIdentity?=null, filesFocused: Boolean=false, fileAction: (@Composable (Boolean)->Unit)?=null, toolbarBelow: Boolean=false, panes: @Composable ()->Unit) {
    val colors=MaterialTheme.colorScheme
    val fileAnchor=LocalFilesWorkspace.current?.dockLeft.takeIf {filesFocused}
    DisposableEffect(fileAnchor) {onDispose {fileAnchor?.value=null}}
    Row(Modifier.fillMaxWidth().then(if(toolbarBelow) Modifier.padding(horizontal=DockHorizontalInset).padding(bottom=4.dp) else Modifier.navigationBarsPadding().padding(start=DockHorizontalInset,end=DockHorizontalInset,bottom=8.dp)),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(onRestoreSidebar!=null) SidebarVisibilityButton(true,onRestoreSidebar,Modifier.size(56.dp,52.dp))
        Box(Modifier.weight(1f)) {
        BoxWithConstraints((if(wide && !toolbarBelow) Modifier.widthIn(max=531.dp) else Modifier).dockMorph(DockPart.Title).fillMaxWidth().height(52.dp)
            .then(if(fileAnchor==null) Modifier else Modifier.onGloballyPositioned {fileAnchor.value=it.positionInRoot().x})
            .dockSurface(colors,haze).padding(3.dp)) {
            val narrow = maxWidth < 260.dp
            val paneLimit=(maxWidth-96.dp).coerceAtLeast(0.dp)
            Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically) {
                Row(Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                    .background(if(menuOpen) colors.dockHighlight else Color.Transparent)
                    .then(if(onPrevious!=null) Modifier.upwardFlick("tabs","Previous tab",onPrevious) else Modifier)
                    .combinedClickable(role=Role.Button,onLongClickLabel="Sessions",onLongClick=onSessions,onClick=onTabs)
                    .semantics {
                        contentDescription="Tabs, $tabs"
                        if (anotherTabWorking) stateDescription="Another tab is working"
                    }.padding(horizontal=if(narrow) 5.dp else 10.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(if(narrow) 4.dp else 8.dp)) {
                    if(contextProgram!=null) ProgramIcon(contextProgram,Modifier.size(24.dp),colors.onSurface,background=colors.dockFill)
                    else DockTabCounter(tabs,anotherTabWorking,LocalFilesWorkspace.current?.tabLeft.takeIf { filesFocused })
                    Column(verticalArrangement = Arrangement.Center) {
                        Text(tabTitle, color = colors.onSurface, style = ExpressiveType.group,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (session.isNotBlank()) Text(session, color = colors.secondary,
                            style = ExpressiveType.detail.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.widthIn(max=paneLimit)) { panes() }

            }
        }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(2.dp)) {
            floatingButton?.invoke(Modifier.height(52.dp).widthIn(min=48.dp).reserveDockTitle(tabTitle,false,
                DockActionWidth+10.dp+if(onLatest!=null) 50.dp else 0.dp))
            if(onLatest!=null) ExpressiveIcon(ChromeIcon.CHEVRONS_DOWN,"Scroll to latest",onLatest,Modifier.size(48.dp,52.dp),
                fill=colors.surfaceContainer,shape=if(floatingButton==null) RoundedCornerShape(26.dp,7.dp,7.dp,26.dp) else RoundedCornerShape(7.dp))
            if(filesFocused) fileAction?.invoke(onLatest!=null || floatingButton!=null)
            else if(!filesFocused) DockPrimaryAction(ChromeIcon.KEYBOARD,"Show keyboard",onKeyboard,Modifier.dockMorph(DockPart.Keyboard),
                gesture=if(onCompose!=null) Modifier.upwardFlick("keyboard","Compose",onCompose) else Modifier,
                joined=onLatest!=null || floatingButton!=null)
        }
    }
}

@Composable internal fun TypingControls(onKeyboard: ()->Unit, keyboardOpen: Boolean, ready: Boolean, onPaste: (() -> Unit)?, tabTitle: String="",
    program: ProgramIdentity=ProgramIdentity.Terminal, onTabs: ()->Unit={}, onSessions: (() -> Unit)?=null, onLatest: (() -> Unit)?=null, onCompose: (() -> Unit)?=null,onRestoreSidebar: (() -> Unit)?=null,onPrevious: (() -> Unit)?=null,floatingButton: (@Composable (Modifier)->Unit)?=null, haze: HazeState?=null, panes: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal=DockHorizontalInset).padding(bottom=6.dp),
        verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.End) {
        if(onRestoreSidebar!=null) SidebarVisibilityButton(true,onRestoreSidebar,Modifier.padding(end=4.dp).size(50.dp,MiniDockFaceHeight),shape=CircleShape)
        Box(Modifier.weight(1f).padding(end=6.dp),contentAlignment=Alignment.CenterStart) {
            if(tabTitle.isNotBlank() || panes!=null)
                TypingTabTitle(tabTitle,program,onTabs,onSessions,onPrevious=onPrevious,haze=haze,panes=panes)
        }
        TypingKeyboardButtons(onKeyboard,keyboardOpen,ready,onPaste,onLatest,onCompose,floatingButton,tabTitle,MiniDockFaceHeight)
    }
}

@Composable internal fun DockedTabGroup(tabTitle: String,floatingButton: (@Composable (Modifier)->Unit)?,
    title: @Composable ()->Unit) {
    if(floatingButton==null) {
        title()
        return
    }
    Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(2.dp),
        verticalAlignment=Alignment.CenterVertically) {
        CompositionLocalProvider(LocalDockedTabGroup provides true) {
            Box(Modifier.weight(1f).fillMaxHeight(),propagateMinConstraints=true) {title()}
            floatingButton(Modifier.fillMaxHeight().widthIn(min=38.dp).reserveDockTitle(tabTitle,true,0.dp))
        }
    }
}

@Composable internal fun TypingTabTitle(tabTitle: String,program: ProgramIdentity,onTabs: ()->Unit,
    onSessions: (() -> Unit)?,docked: Boolean=false,onPrevious: (() -> Unit)?=null,haze: HazeState?=null,panes: (@Composable ()->Unit)?=null) {
    val colors=MaterialTheme.colorScheme
    val surface=Modifier.dockMorph(DockPart.Title).dockSurface(colors,haze,
        if(LocalDockedTabGroup.current) DockGroupLeadingShape else CircleShape)
    val minHeight=if(docked) 28.dp else MiniDockFaceHeight
    val title: @Composable (Modifier)->Unit = {modifier->
        Row(modifier.then(if(onPrevious!=null) Modifier.upwardFlick("tabs","Previous tab",onPrevious) else Modifier)
            .combinedClickable(role=Role.Button,onClickLabel="Open tabs",onClick=onTabs,
            onLongClickLabel="Sessions",onLongClick=onSessions)
            .heightIn(min=minHeight).padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            ProgramIcon(program,Modifier.size(14.dp),colors.onSurface,background=colors.dockFill)
            Text(tabTitle,style=ExpressiveType.detail.copy(fontWeight=FontWeight.SemiBold),
                color=colors.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    if(panes==null) title(surface) else BoxWithConstraints(if(docked) Modifier.fillMaxSize() else Modifier) {
        val paneLimit=minOf(142.dp,maxWidth*.48f)
        Row(if(docked) surface.fillMaxSize() else surface.heightIn(min=minHeight),verticalAlignment=Alignment.CenterVertically) {
            if(tabTitle.isNotBlank()) title(Modifier.weight(1f,fill=docked).then(if(docked) Modifier.fillMaxHeight() else Modifier))
            Box(Modifier.widthIn(max=paneLimit).padding(top=3.dp,end=3.dp,bottom=3.dp)) {
                if(docked) CompositionLocalProvider(LocalDockedFaceHeight provides (this@BoxWithConstraints.maxHeight-6.dp).coerceAtLeast(0.dp)) {panes()}
                else panes()
            }
        }
    }
}

@Composable internal fun RowScope.TypingKeyboardButtons(onKeyboard: ()->Unit,keyboardOpen: Boolean,ready: Boolean,onPaste: (() -> Unit)?,
    onLatest: (() -> Unit)?,onCompose: (() -> Unit)?,floatingButton: (@Composable (Modifier)->Unit)?=null,tabTitle: String="",buttonHeight: androidx.compose.ui.unit.Dp=CompactDockActionHeight) {
    val colors=MaterialTheme.colorScheme
    if(floatingButton!=null) {
        floatingButton(Modifier.height(buttonHeight).widthIn(min=50.dp).reserveDockTitle(tabTitle,true,
            58.dp+if(onLatest!=null) 52.dp else 0.dp))
        Spacer(Modifier.width(2.dp))
    }
    if(onLatest!=null) {
        ExpressiveIcon(ChromeIcon.CHEVRONS_DOWN,"Scroll to latest",onLatest,Modifier.size(50.dp,buttonHeight),
            fill=colors.surfaceContainer,shape=if(floatingButton==null) RoundedCornerShape(22.dp,7.dp,7.dp,22.dp) else RoundedCornerShape(7.dp))
        Spacer(Modifier.width(2.dp))
    }
    ExpressiveIcon(if(keyboardOpen) ChromeIcon.HIDE_KEYBOARD else ChromeIcon.KEYBOARD,
        if(keyboardOpen) "Hide keyboard" else "Show keyboard",onKeyboard,Modifier.dockMorph(DockPart.Keyboard).size(CompactDockActionWidth,buttonHeight)
        .then(if(ready && onCompose!=null) Modifier.upwardFlick("keyboard","Compose",onCompose) else Modifier),
        fill=colors.surfaceContainer,enabled=ready,onHold=onPaste,
        shape=if(onLatest!=null || floatingButton!=null) RoundedCornerShape(7.dp,22.dp,22.dp,7.dp) else CircleShape)
}
