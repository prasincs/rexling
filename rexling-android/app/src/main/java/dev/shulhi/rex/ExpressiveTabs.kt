package dev.shulhi.rex

import androidx.compose.foundation.shape.CircleShape

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable internal fun FannedPrograms(programs: List<ProgramIdentity>, focus: Int, backing: Color,
    working: Boolean=false, selected: Boolean=false, useProgramColors: Boolean=false, iconSize: Dp=21.dp, tileSize: Dp=40.dp) {
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(tileSize * .35f)
    val face = if (selected) colors.surfaceContainerHigh else if (working) colors.surfaceContainerHighest else colors.surfaceVariant
    val fan=programs.size>1 && !working
    Box(Modifier.size(if(fan) tileSize * 1.2f else tileSize,tileSize),contentAlignment=Alignment.CenterStart) {
        if(fan) Spacer(Modifier.offset(x=tileSize * .15f).size(tileSize).rotate(10f).background(colors.outline,shape))
        Box(Modifier.size(tileSize),contentAlignment=Alignment.Center) {
            if(working) WorkingTile(Modifier.fillMaxSize(),face, glyphScale = 1.38f)
            else Spacer(Modifier.fillMaxSize().background(face,shape)
                .then(if(fan) Modifier.border(2.dp,backing,shape) else Modifier))
            val program = programs.getOrNull(focus) ?: ProgramIdentity.Terminal
            val tint = when {
                !useProgramColors -> colors.onSurface
                program.kind == ProgramKind.TERMINAL ->
                    if (colors.secondaryContainer.luminance() > face.luminance() &&
                        colors.onSecondaryContainer.luminance() < face.luminance()) colors.secondaryContainer else colors.onSecondaryContainer
                else -> null
            }
            ProgramIcon(program, Modifier.size(if (working) 16.dp else iconSize), tint, background = face)
        }
    }
}

@Composable internal fun WorkspaceMenu(width: Dp,onDismiss: ()->Unit,controlsClearance: Dp?=null,content: @Composable ColumnScope.()->Unit) {
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(28.dp)
    BackHandler(onBack=onDismiss)
    BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomStart) {
        val limit=maxHeight*.6f
        Spacer(Modifier.fillMaxSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
        Column(Modifier.then(if(controlsClearance==null) Modifier.navigationBarsPadding() else Modifier)
            .padding(start=12.dp,end=12.dp,bottom=controlsClearance ?: 68.dp)
            .width(width).heightIn(max=limit).shadow(4.dp,shape).clip(shape)
            .background(colors.surface).border(1.dp,colors.outlineVariant,shape).padding(6.dp),content=content)
    }
}

@Composable internal fun MenuFooter(actions: List<SwitcherRowAction>) {
    Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
        actions.forEachIndexed {i,action->
            val left=if(i==0) 21.dp else 7.dp
            val right=if(i==actions.lastIndex) 21.dp else 7.dp
            SplitButtonAnchor(Modifier.weight(1f).height(46.dp),action.alternate,action.enabled,RoundedCornerShape(left,right,right,left),{it()}) { button, buttonShape, alt, hold ->
                ExpressiveIcon(alt?.split?.icon ?: action.icon,alt?.split?.label ?: action.label,alt?.run ?: action.run,button.fillMaxSize(),onHold=hold,
                    fill=MaterialTheme.colorScheme.surfaceVariant,enabled=action.enabled,
                    shape=buttonShape)
            }
        }
    }
}

internal fun reorderRowActions(ids: List<String>,id: String,onMove: ((String,String?)->Boolean)?): List<CustomAccessibilityAction> {
    val index=ids.indexOf(id)
    if(onMove==null || index<0) return emptyList()
    return buildList {
        if(index>0) add(CustomAccessibilityAction("Move up"){onMove(id,ids[index-1])})
        if(index<ids.lastIndex) add(CustomAccessibilityAction("Move down"){onMove(id,ids.getOrNull(index+2))})
    }
}

@Composable internal fun RowOptions(open: Boolean,onClose: ()->Unit,options: List<CustomAccessibilityAction>) {
    DropdownMenu(open,onClose,containerColor=MaterialTheme.colorScheme.surface) {
        options.forEach {option->DropdownMenuItem(text={Text(option.label,style=ExpressiveType.row)},onClick={onClose();option.action()})}
    }
}

@Composable internal fun ReorderMenuList(
    ids: List<String>, modifier: Modifier, onMove: ((String,String?)->Boolean)?, revealed: String?,
    row: @Composable (String,Int,List<CustomAccessibilityAction>)->Unit,
) {
    val list=rememberLazyListState()
    val drag=remember(ids) {TabDrag()}
    val move by rememberUpdatedState(onMove)
    val revealedId by rememberUpdatedState(revealed)
    var optionsFor by remember(ids) {mutableStateOf<String?>(null)}
    val haptic=LocalHapticFeedback.current
    val edge=with(LocalDensity.current) {32.dp.toPx()}
    val speed=with(LocalDensity.current) {420.dp.toPx()}
    LaunchedEffect(drag,drag.moved) {
        if(!drag.moved) return@LaunchedEffect
        var previous=withFrameNanos {it}
        while(drag.id!=null) {
            val now=withFrameNanos {it};val dt=((now-previous)/1_000_000_000f).coerceAtMost(.05f);previous=now
            val end=list.layoutInfo.viewportEndOffset.toFloat()
            val velocity=when {
                drag.pointer<edge -> -((edge-drag.pointer)/edge).coerceIn(0f,1f)
                drag.pointer>end-edge -> ((drag.pointer-end+edge)/edge).coerceIn(0f,1f)
                else -> 0f
            }
            if(velocity!=0f) {list.scrollBy(velocity*speed*dt);drag.cross(velocity,list)}
        }
    }
    LazyColumn(modifier.pointerInput(drag,onMove!=null) {
        if(onMove!=null && ids.size>1) detectTabDrag(
            start={point->
                val key=list.layoutInfo.visibleItemsInfo.firstOrNull {point.y>=it.offset && point.y<it.offset+it.size}?.key
                (key!=revealedId && drag.start(ids,list,point.y)).also {started->
                    if(started) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            },
            move={drag.move(it.y,viewConfiguration.touchSlop,list)},cancel=drag::cancel,end={
                val id=drag.id
                if(id!=null && drag.changed()) move?.invoke(id,drag.order.getOrNull(drag.order.indexOf(id)+1))
                else if(!drag.moved) optionsFor=id
                drag.cancel()
            })
    },state=list,userScrollEnabled=drag.id==null) {
        itemsIndexed(if(drag.id==null) ids else drag.order,key={_,id->id}) {index,id->
            val options=reorderRowActions(ids,id,onMove)
            Box(Modifier.animateItem(fadeInSpec=null,fadeOutSpec=null,
                placementSpec=if(drag.id==id) null else androidx.compose.animation.core.spring())
                .zIndex(if(drag.id==id) 1f else 0f).graphicsLayer {translationY=drag.translation(id,list)}) {
                row(id,index,options)
                if(optionsFor==id) RowOptions(true,{optionsFor=null},options)
            }
        }
    }
}

@Composable internal fun WorkspaceMenuRow(title: String,active: Boolean,revealed: Boolean,onReveal: (Boolean)->Unit,
    onOpen: ()->Unit,actions: List<SwitcherRowAction>,icon: @Composable (Color)->Unit,
    subtitle: String?=null,options: List<CustomAccessibilityAction> = emptyList(),enabled: Boolean=true,disabledAlpha: Float=.38f,dragReorder: Boolean=false,trailing: @Composable ()->Unit={}) {
    val colors=MaterialTheme.colorScheme
    val bg=if(active) colors.surfaceVariant else colors.surface
    var menu by remember {mutableStateOf(false)}
    Box {
    SwitcherSwipeRow(revealed,onReveal,actions,enabled,shape=CircleShape,actionHeight=44.dp,transparentAtRest=true) {
        Row(Modifier.fillMaxWidth().height(if(subtitle==null) 52.dp else 60.dp).background(bg).then(if(enabled) Modifier else Modifier.graphicsLayer {alpha=disabledAlpha})
            .combinedClickable(enabled=enabled,role=Role.Button,onClick={if(revealed) onReveal(false) else onOpen()},
                onLongClick=if(dragReorder || options.isEmpty()) null else ({menu=true}))
            .semantics {selected=active;customActions=options+actions.filter {it.enabled}.map {action->
                CustomAccessibilityAction(action.label) {onReveal(false);action.run();true}
            }}.padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            icon(bg)
            Column(Modifier.weight(1f)) {
                Text(title,color=colors.onSurface,fontSize=ExpressiveType.group.fontSize,style=if(active) ExpressiveType.selected else ExpressiveType.row,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(subtitle!=null) Text(subtitle,color=colors.secondary,style=ExpressiveType.detail,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            trailing()
        }
    }
    if(menu) RowOptions(true,{menu=false},options)
    }
}

internal fun WindowItem.expressiveTabTitle(focus: Int, number: Int, state: AppState): String {
    val block = blocks.getOrNull(focus)
    val program = state.programs[block?.id] ?: ProgramIdentity.Terminal
    return program.displayNameForTitle(program.tabTitle(label, block?.label.orEmpty(), number, state.titles[block?.id].orEmpty()))
}

@Composable internal fun ExpressiveTabs(windows: List<WindowItem>,selected: String,state: AppState,
    paneIndex: (WindowItem)->Int,onSelect: (String)->Unit,onNew: ()->Unit,onSidebar: ()->Unit,
    onDismiss: ()->Unit,onRename: (WindowItem)->Unit,onClose: (WindowItem)->Unit,onMove: ((String,String?)->Boolean)?=null,controlsClearance: Dp?=null,
    onPrevious: (() -> Unit)?=null) {
    var revealed by remember {mutableStateOf<String?>(null)}
    WorkspaceMenu(324.dp,onDismiss,controlsClearance) {
        ReorderMenuList(windows.map {it.id},Modifier.weight(1f,fill=false),onMove,revealed) {id,i,options->
            val w=windows.first {it.id==id}
            val focus=paneIndex(w)
            val programs=w.blocks.map { state.programs[it.id] ?: ProgramIdentity.Terminal }
            val title=w.expressiveTabTitle(focus,i+1,state)
            WorkspaceMenuRow(title,w.id==selected,revealed==w.id,{revealed=if(it) w.id else null},
                {onSelect(w.id);onDismiss()},listOf(
                    SwitcherRowAction("Rename tab",ChromeIcon.EDIT){onRename(w)},
                    SwitcherRowAction("Close tab",ChromeIcon.CLOSE,destructive=true){onClose(w)}
                ),icon={bg->FannedPrograms(programs,focus,bg,w.blocks.any {it.id in state.workingBlocks},w.id==selected,useProgramColors=true,iconSize=16.dp)},
                options=options,dragReorder=onMove!=null)
        }
        MenuFooter(listOfNotNull(SwitcherRowAction("New tab",ChromeIcon.ADD){onDismiss();onNew()},
            onPrevious?.let { switch ->
                SwitcherRowAction("Switch to previous tab or session",ChromeIcon.LAST_WORKSPACE) { onDismiss(); switch() }
            },
            SwitcherRowAction("All sessions",ChromeIcon.WINDOW_STACK,run=onSidebar)))
    }
}
