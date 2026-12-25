package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable internal fun ManagePanesDrawer(
    window: WindowItem?,selectedBlock: String,programs: Map<String,ProgramIdentity>,
    titles: Map<String,String>,directories: Map<String,String>,enabled: Boolean,canCreatePane: Boolean,
    onPane: (String)->Unit,onNewPane: (String,PaneSplit)->Unit,onClosePane: (BlockItem)->Unit,onClose: ()->Unit,
    onMovePane: (String,String,String?)->Boolean={_,_,_->false},reorderKey: String="",
    onRenamePane: (String,String,String)->Boolean={_,_,_->false},
    onFloatPane: (String,String)->Boolean={_,_->false},
    onDockPane: (String,String,String,PaneSplit)->Boolean={_,_,_,_->false},
    error: String="",hazeState: dev.chrisbanes.haze.HazeState?=null,onAllPanes: (()->Unit)?=null,
) {
    val selectedWindow=window?.id.orEmpty()
    val panes=window?.blocks.orEmpty()
    val placements=window?.layout.orEmpty().associateBy {it.id}
    val tiledCount=window?.tiledPanes().orEmpty().size
    val hasLayout=panes.isNotEmpty() && panes.all {it.id in placements}
    var rename by remember(reorderKey,selectedWindow) {mutableStateOf<TerminalRenameTarget?>(null)}
    var dock by remember(reorderKey,selectedWindow) {mutableStateOf<String?>(null)}
    var showLayout by rememberSaveable(reorderKey,selectedWindow) {mutableStateOf(false)}
    val preferredHeight=112.dp+76.dp*panes.size.coerceIn(3,7)
    if(dock==null) SettingsDrawer("Pane list","Close pane list",onClose,hazeState,
        onBack=onClose,backDescription="Back from pane list",showClose=false,headerActions={
        if(onAllPanes!=null) TextButton(onClick=onAllPanes) {Text("All panes",style=SettingsType.row)}
    }) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f,fill=false)) {
            Column(Modifier.fillMaxWidth().height(minOf(preferredHeight,maxHeight))) {
                if(error.isNotBlank()) Text(error,Modifier.padding(horizontal=16.dp,vertical=4.dp),
                    style=SettingsType.detail,color=MaterialTheme.colorScheme.error,maxLines=2,overflow=TextOverflow.Ellipsis)
                val ids=panes.map {it.id}
                val list=rememberLazyListState()
                val drag=remember(reorderKey,selectedWindow) {TabDrag()}
                var revealedRow by remember(reorderKey,selectedWindow) {mutableStateOf<String?>(null)}
                val haptic=LocalHapticFeedback.current
                val edge=with(LocalDensity.current) {32.dp.toPx()}
                val speed=with(LocalDensity.current) {420.dp.toPx()}
                fun move(id: String,before: String?)=onMovePane(selectedWindow,id,before)
                fun reveal(id: String,open: Boolean) {
                    if(open) revealedRow=id else if(revealedRow==id) revealedRow=null
                }
                fun moveBy(id: String,delta: Int): Boolean {
                    val index=ids.indexOf(id);val to=index+delta
                    if(index<0 || to !in ids.indices) return false
                    val order=ids.toMutableList().apply {removeAt(index);add(to,id)}
                    return move(id,order.getOrNull(to+1))
                }
                fun rowModifier(id: String)=Modifier
                    .zIndex(if(drag.id==id) 1f else 0f).graphicsLayer {translationY=drag.translation(id,list)}
                fun rowActions(id: String): List<CustomAccessibilityAction> =
                        if(enabled) buildList {
                            val index=ids.indexOf(id)
                            if(index>0) add(CustomAccessibilityAction("Move up") {moveBy(id,-1)})
                            if(index>=0 && index<ids.lastIndex) add(CustomAccessibilityAction("Move down") {moveBy(id,1)})
                        } else emptyList()
                LaunchedEffect(ids,enabled) {drag.cancel()}
                LaunchedEffect(drag.id) {
                    var previous=withFrameNanos {it}
                    while(drag.id!=null) {
                        val now=withFrameNanos {it};val dt=((now-previous)/1_000_000_000f).coerceAtMost(.05f);previous=now
                        if(!drag.moved) continue
                        val end=list.layoutInfo.viewportEndOffset.toFloat()
                        val velocity=when {
                            drag.pointer<edge -> -((edge-drag.pointer)/edge).coerceIn(0f,1f)
                            drag.pointer>end-edge -> ((drag.pointer-end+edge)/edge).coerceIn(0f,1f)
                            else -> 0f
                        }
                        if(velocity!=0f) {list.scrollBy(velocity*speed*dt);drag.cross(velocity,list)}
                    }
                }
                if(hasLayout) FilterChip(
                    selected=showLayout,onClick={
                        showLayout=!showLayout
                        if(showLayout) list.requestScrollToItem(0)
                    },
                    label={Text(if(showLayout) "Hide map" else "Show map",style=SettingsType.row)},
                    leadingIcon={ChromeSymbol(ChromeIcon.SPLIT,Modifier.size(15.dp),LocalContentColor.current)},
                    shape=RoundedCornerShape(percent=50),
                    modifier=Modifier.align(Alignment.End).padding(horizontal=16.dp),
                )
                LazyColumn(Modifier.fillMaxWidth().weight(1f).selectableGroup().semantics {contentDescription="Reorder panes"}
                    .pointerInput(enabled,ids,reorderKey,selectedWindow) {
                        if(enabled) detectTabDrag(
                            start={point->
                                val started=drag.start(ids,list,point.y)
                                if(started) {revealedRow=null;haptic.performHapticFeedback(HapticFeedbackType.LongPress)}
                                started
                            },
                            move={amount->drag.move(amount.y,viewConfiguration.touchSlop,list)},
                            cancel={drag.cancel()},end={
                                val id=drag.id
                                if(id!=null && drag.changed()) move(id,drag.order.getOrNull(drag.order.indexOf(id)+1))
                                drag.cancel()
                            })
                    },state=list,userScrollEnabled=drag.id==null,
                    contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    if(panes.isEmpty()) item {SwitcherEmpty("No panes yet","Choose a tab or create a new one.")}
                    else if(hasLayout && showLayout) item(key="layout") {
                        PaneLayoutMap(window!!,selectedBlock,programs,titles,enabled,onSelect=onPane)
                        Spacer(Modifier.height(4.dp))
                    }
                    val displayed=if(drag.id==null) panes else drag.order.mapNotNull {id->panes.firstOrNull {it.id==id}}
                    items(displayed,key={it.id}) {block->
                        val program=programs[block.id] ?: ProgramIdentity.Loading
                        val title=program.paneTitle(block.label,titles[block.id].orEmpty())
                        val placement=placements[block.id]
                        val subtitle=listOfNotNull(if(block.id==selectedBlock) "Viewing" else null,if(placement?.floating==true) "Floating" else null,directories[block.id].orEmpty().ifBlank {program.label}).joinToString(" · ")
                        SwitcherItem(title,subtitle,listOf(program),0,block.id==selectedBlock,
                            "Pane $title",enabled,enabled,{
                                if(revealedRow==block.id) reveal(block.id,false) else onPane(block.id)
                            },
                            Modifier.animateItem(fadeInSpec=null,fadeOutSpec=null,placementSpec=if(drag.id==block.id) null else androidx.compose.animation.core.spring()).then(rowModifier(block.id)),
                            rowActions(block.id),revealedRow==block.id,{reveal(block.id,it)},buildList {
                                add(SwitcherRowAction(PaneSplit.RIGHT.label,ChromeIcon.SPLIT_RIGHT,enabled=canCreatePane) {onNewPane(block.id,PaneSplit.RIGHT)})
                                add(SwitcherRowAction(PaneSplit.BELOW.label,ChromeIcon.SPLIT_BELOW,enabled=canCreatePane) {onNewPane(block.id,PaneSplit.BELOW)})
                                add(SwitcherRowAction("Rename pane",ChromeIcon.EDIT) {rename=TerminalRenameTarget(selectedWindow,block.id,false,block.label)})
                                if(placement?.floating==true) {
                                    add(SwitcherRowAction("Dock pane",ChromeIcon.SPLIT,enabled=tiledCount>0) {dock=block.id})
                                } else if(placement!=null) {
                                    add(SwitcherRowAction("Float pane",ChromeIcon.FLOAT,enabled=tiledCount>1) {onFloatPane(selectedWindow,block.id)})
                                }
                                add(SwitcherRowAction("Close pane",ChromeIcon.CLOSE,destructive=true) {onClosePane(block)})
                            },
                            trailing={
                                if(placement!=null) PanePositionMap(
                                    window?.layout.orEmpty(),block.id,
                                    Modifier.size(34.dp,22.dp).testTag("Pane position: ${block.id}"),
                                )
                            })
                    }
                }
            }
        }
    }
    rename?.let {target->
        TerminalRenameSheet(target,enabled && panes.any {it.id==target.id},
            onSave={label->onRenamePane(target.window,target.id,label)},onClose={rename=null},hazeState=hazeState)
    }
    dock?.let {id->
        DockPaneSheet(window,programs,titles,enabled && window?.floatingPanes()?.any {it.id==id}==true,hazeState,
            onDock={anchor,split->onDockPane(selectedWindow,id,anchor,split)},onClose={dock=null})
    }
}

@Composable private fun SwitcherEmpty(title: String,description: String) {
    Column(Modifier.fillMaxWidth().padding(vertical=24.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(title,style=SettingsType.paneTitle)
        Text(description,style=SettingsType.paneDetail,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun SwitcherItem(title: String,subtitle: String,programs: List<ProgramIdentity>,focus: Int,active: Boolean,
    description: String,enabled: Boolean,canOpen: Boolean,onSelect: ()->Unit,modifier: Modifier,
    reorderActions: List<CustomAccessibilityAction>,revealed: Boolean,onReveal: (Boolean)->Unit,actions: List<SwitcherRowAction>,
    trailing: @Composable ()->Unit={}) {
    val scheme=MaterialTheme.colorScheme
    SwitcherSwipeRow(revealed,onReveal,actions,enabled,modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min=56.dp).background(scheme.surfaceVariant.copy(alpha=if(active) .8f else .35f))
            .selectable(active,enabled=canOpen,role=Role.RadioButton,onClick=onSelect)
            .semantics {
                contentDescription=description
                stateDescription=if(active) "Selected" else ""
                customActions=if(enabled) reorderActions+actions.filter {it.enabled}.map {action->
                    CustomAccessibilityAction(action.label) {onReveal(false);action.run();true}
                } else emptyList()
            }.padding(start=8.dp,end=12.dp,top=4.dp,bottom=4.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(3.dp).height(22.dp).then(if(active) Modifier.background(scheme.primary,RoundedCornerShape(2.dp)) else Modifier))
            Box(Modifier.width(36.dp),contentAlignment=Alignment.Center) {ProgramStack(programs,focus,fixedSlot=true)}
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.dp)) {
                Text(title,style=SettingsType.paneTitle,color=if(active) scheme.primary else scheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(subtitle,style=SettingsType.paneDetail,color=scheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            trailing()
        }
    }
}
