package dev.shulhi.rex

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import kotlin.math.abs
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*

internal object AboveTriggerEnd : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect,windowSize: IntSize,layoutDirection: LayoutDirection,popupContentSize: IntSize): IntOffset {
        val left=if(layoutDirection==LayoutDirection.Ltr) anchorBounds.right-popupContentSize.width else anchorBounds.left
        return IntOffset(left.coerceIn(0,(windowSize.width-popupContentSize.width).coerceAtLeast(0)),
            (anchorBounds.top-popupContentSize.height).coerceAtLeast(0))
    }
}

private val sidebarPickerRadius=16.dp
private val pickerRowInset=4.dp
private val floatingGroupInset=4.dp
internal val dockJoinRadius=7.dp
internal val LocalSidebarFloatingPanes=compositionLocalOf {false}
internal val LocalDockedTabGroup=compositionLocalOf {false}
internal val DockGroupLeadingShape=RoundedCornerShape(CornerSize(50),CornerSize(dockJoinRadius),CornerSize(dockJoinRadius),CornerSize(50))
private val DockGroupTrailingShape=RoundedCornerShape(CornerSize(dockJoinRadius),CornerSize(50),CornerSize(50),CornerSize(dockJoinRadius))

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable internal fun ExpressiveFloatingPaneButton(panes: List<BlockItem>,active: String?,programs: Map<String,ProgramIdentity>,
    titles: Map<String,String>,directories: Map<String,String>,unread: Map<String,Int>,enabled: Boolean,
    onChoose: (String)->Unit,onBounds: (Rect)->Unit,modifier: Modifier=Modifier,minimizing: String?=null,swipe: SwipeMap?=null,
    switchingPane: Boolean=false) {
    if(panes.isEmpty()) return
    var expanded by remember(panes.map {it.id},enabled,active) {mutableStateOf(false)}
    fun title(pane: BlockItem)=(programs[pane.id] ?: ProgramIdentity.Loading).paneTitle(pane.label,titles[pane.id].orEmpty())
    val single=panes.singleOrNull()
    val label=when {
        single==null -> "Floating panes"
        else -> "Open floating pane: ${title(single)}"
    }
    val colors=MaterialTheme.colorScheme
    val trailing=LocalDockedTabGroup.current
    val highlightInset=if(trailing) 3.dp else floatingGroupInset
    val inactiveFill=if(trailing) {
        val tint=if(colors.surfaceContainer.luminance()>.5f) .08f else .30f
        lerp(colors.surfaceContainer,colors.onSurface,tint)
    } else colors.surfaceContainer
    if(LocalSidebarFloatingPanes.current) {
        val current=panes.firstOrNull {it.id==active}
        var lastActive by remember {mutableStateOf<String?>(null)}
        LaunchedEffect(current?.id) {if(current!=null) lastActive=current.id}
        val preview=panes.firstOrNull {it.id==lastActive} ?: panes.first()
        val showList=current!=null || expanded
        BackHandler(enabled=expanded && current==null) {expanded=false}
        Surface(modifier.onGloballyPositioned {onBounds(it.boundsInWindow())},
            shape=RoundedCornerShape(sidebarPickerRadius),
            color=if(showList) colors.surface else colors.surfaceContainer,
            border=if(showList) BorderStroke(1.dp,colors.outlineVariant) else null) {
            Column(Modifier.animateContentSize(MaterialTheme.motionScheme.fastSpatialSpec(),Alignment.BottomStart)) {
                if(showList) FloatingPaneRows(panes,active,programs,titles,directories,unread,
                    enabled=enabled && minimizing==null,sidebar=true) {id->onChoose(id)}
                else Row(Modifier.fillMaxWidth().height(44.dp).clickable(enabled=enabled && minimizing==null,role=Role.Button) {expanded=!expanded}
                    .semantics {contentDescription="Floating panes";stateDescription=if(expanded) "Expanded" else "Collapsed"}
                    .padding(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(contentAlignment=Alignment.Center) {
                        ProgramIcon(programs[preview.id] ?: ProgramIdentity.Terminal,Modifier.size(18.dp))
                        if(minimizing!=null) CircularWavyProgressIndicator(Modifier.size(26.dp),color=colors.onSurface)
                        if(panes.any {(unread[it.id] ?: 0)>0}) ExpressiveUnreadDot("Floating dock unread dot")
                    }
                    Text(title(preview),Modifier.weight(1f),style=ExpressiveType.detail,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(panes.size.toString(),style=ExpressiveType.count,color=colors.onSurfaceVariant)
                }
            }
        }
        return
    }
    val shape=if(trailing) DockGroupTrailingShape else DockGroupLeadingShape
    Box(Modifier.animateContentSize(MaterialTheme.motionScheme.fastSpatialSpec(), alignment=Alignment.CenterEnd)) {
        if(active!=null) {
            val index=panes.indexOfFirst {it.id==active}.coerceAtLeast(0)
            val strip=rememberScrollState()
            val origin=panes.indexOfFirst {it.id==swipe?.origin}
            val highlight=remember(panes.map {it.id},origin>=0) {Animatable(index.toFloat())}
            val spring=MaterialTheme.motionScheme.fastSpatialSpec<Float>()
            LaunchedEffect(highlight,index) {
                if(origin<0) highlight.animateTo(index.toFloat(),spring)
            }
            val position={
                if(origin<0 || swipe==null) highlight.value else {
                    val offset=swipe.offset()
                    val next=Math.floorMod(origin+if(offset<0) -1 else 1,panes.size)
                    origin+(next-origin)*abs(offset)
                }
            }
            BoxWithConstraints(modifier,contentAlignment=Alignment.Center) {
                // Align the first circle with the rounded leading end.
                val diameter=(maxHeight-highlightInset*2).coerceIn(0.dp,44.dp)
                val gap=2.dp
                val density=LocalDensity.current
                val measurer=rememberTextMeasurer()
                val titleStyle=ExpressiveType.detail
                val inset=highlightInset*2
                val visibleIcons=minOf(panes.size,2)
                val labelLimit=(maxWidth-inset-diameter*visibleIcons-gap*(visibleIcons-1)).coerceAtLeast(0.dp)
                val titleWidths=panes.map {pane->
                    val labelText=title(pane)
                    remember(measurer,labelText,titleStyle,density,labelLimit) {
                        with(density) {(measurer.measure(labelText,style=titleStyle,maxLines=1).size.width.toDp()+8.dp).coerceAtMost(labelLimit)}
                    }
                }
                val pos=position().coerceIn(0f,panes.lastIndex.toFloat())
                fun selectionAt(i: Int)=(1f-abs(pos-i)).coerceIn(0f,1f)
                val titleWidth=titleWidths.foldIndexed(0.dp) {i,width,item->width+item*selectionAt(i)}
                val groupWidth=(diameter*panes.size+gap*(panes.size-1)+highlightInset*2+titleWidth).coerceAtMost(maxWidth)
                LaunchedEffect(index,diameter,strip.maxValue) {
                    val start=with(density) {((diameter+gap)*index).roundToPx()}
                    strip.animateScrollTo(start.coerceAtMost(strip.maxValue))
                }
                Surface(Modifier.fillMaxHeight().width(groupWidth)
                    .onGloballyPositioned {onBounds(it.boundsInWindow())},
                    shape=shape,color=colors.dockFill,
                    border=BorderStroke(1.dp,colors.outlineVariant)) {
                    Box(Modifier.padding(horizontal=highlightInset).horizontalScroll(strip)) {
                    Row(Modifier.fillMaxHeight().movingPaneHighlight(position,panes.size,diameter,diameter,
                        colors.inverseSurface,gap,groupEnd=if(trailing) null else dockJoinRadius-highlightInset,
                        extraWidth=titleWidth,groupStart=if(trailing) dockJoinRadius-highlightInset else null),
                        horizontalArrangement=Arrangement.spacedBy(gap),verticalAlignment=Alignment.CenterVertically) {
                        panes.forEachIndexed {paneIndex,pane->
                            val current=pane.id==active
                            val pending=pane.id==minimizing
                            val selection=selectionAt(paneIndex)
                            val fill=lerp(colors.dockFill,colors.inverseSurface,selection)
                            val ink=lerp(colors.secondary,colors.inverseOnSurface,selection)
                            Row(Modifier.width(diameter+titleWidths[paneIndex]*selection).fillMaxHeight().clickable(enabled=enabled && !pending,role=Role.Button) {onChoose(pane.id)}
                                .semantics {
                                    selected=current
                                    if(pending) stateDescription="Minimizing"
                                    contentDescription=(if(current) "Minimize floating pane: " else "Open floating pane: ")+title(pane)
                                },verticalAlignment=Alignment.CenterVertically) {
                                Box(Modifier.size(diameter),contentAlignment=Alignment.Center) {
                                    ProgramIcon(programs[pane.id] ?: ProgramIdentity.Terminal,Modifier.size(18.dp),
                                        ink,background=fill)
                                    if(pending) CircularWavyProgressIndicator(Modifier.size(30.dp),color=ink)
                                    if((unread[pane.id] ?: 0)>0) ExpressiveUnreadDot("Floating pane unread dot ${pane.id}")
                                }
                                if(selection>.5f) Text(title(pane),Modifier.padding(end=8.dp).graphicsLayer {alpha=2f*selection-1f},
                                    color=ink,style=ExpressiveType.detail,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                    }
                }
            }
        } else Surface(onClick={if(single==null) expanded=!expanded else onChoose(single.id)},enabled=enabled && minimizing==null,
            modifier=modifier.onGloballyPositioned {onBounds(it.boundsInWindow())}.semantics {
                contentDescription=label
                selected=false
                if(minimizing!=null) stateDescription="Minimizing"
            },
            shape=shape,color=inactiveFill,
            contentColor=colors.onSurface) {
            Row(Modifier.then(if(trailing && single==null) Modifier.padding(start=6.dp,end=10.dp) else Modifier)
                .then(if(enabled || minimizing!=null || switchingPane) Modifier else Modifier.graphicsLayer {alpha=.38f}),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                Box(contentAlignment=Alignment.Center) {
                    val program=programs[minimizing ?: panes.first().id] ?: ProgramIdentity.Terminal
                    ProgramIcon(program,Modifier.size(if(minimizing==null) 18.dp else 14.dp),background=inactiveFill)
                    if(minimizing!=null) CircularWavyProgressIndicator(Modifier.size(32.dp),color=colors.onSurface)
                    if(panes.any {(unread[it.id] ?: 0)>0}) ExpressiveUnreadDot("Floating dock unread dot")
                }
                if(single==null) Text(panes.size.toString(),Modifier.padding(start=3.dp),style=ExpressiveType.count)
            }
        }
        if(expanded) FloatingPanePicker(panes,active,programs,titles,directories,unread,onChoose) {expanded=false}
    }
}

@Composable internal fun FloatingPanePicker(panes: List<BlockItem>,active: String?,programs: Map<String,ProgramIdentity>,
    titles: Map<String,String>,directories: Map<String,String>,unread: Map<String,Int>,onChoose: (String)->Unit,onDismiss: ()->Unit) {
    val colors=MaterialTheme.colorScheme
    BackHandler(onBack=onDismiss)
    Popup(AboveTriggerEnd,onDismissRequest=onDismiss,properties=PopupProperties(focusable=false)) {
        Surface(Modifier.padding(bottom=4.dp).widthIn(max=280.dp),shape=MaterialTheme.shapes.large,
            color=colors.surface,border=BorderStroke(1.dp,colors.outlineVariant)) {
            FloatingPaneRows(panes,active,programs,titles,directories,unread) {id->onDismiss();onChoose(id)}
        }
    }
}

@Composable private fun FloatingPaneRows(panes: List<BlockItem>,active: String?,programs: Map<String,ProgramIdentity>,
    titles: Map<String,String>,directories: Map<String,String>,unread: Map<String,Int>,enabled: Boolean=true,sidebar: Boolean=false,onChoose: (String)->Unit) {
    val colors=MaterialTheme.colorScheme
    fun title(pane: BlockItem)=(programs[pane.id] ?: ProgramIdentity.Loading).paneTitle(pane.label,titles[pane.id].orEmpty())
    val list=rememberLazyListState(initialFirstVisibleItemIndex=panes.indexOfFirst {it.id==active}.coerceAtLeast(0))
    val selectedFill=if(sidebar && colors.surface.luminance()>.5f) androidx.compose.ui.graphics.Color.Black else colors.inverseSurface
    LaunchedEffect(active) {
        val index=panes.indexOfFirst {it.id==active}
        if(index>=0 && list.layoutInfo.visibleItemsInfo.none {it.index==index}) list.scrollToItem(index)
    }
    LazyColumn(Modifier.heightIn(max=256.dp),state=list,contentPadding=PaddingValues(pickerRowInset)) {
        items(panes,key={it.id}) {pane->
            val current=pane.id==active
            val shape=if(sidebar) {
                val outer=sidebarPickerRadius-pickerRowInset
                val top=if(pane.id==panes.first().id) outer else 4.dp
                val bottom=if(pane.id==panes.last().id) outer else 4.dp
                RoundedCornerShape(top,top,bottom,bottom)
            } else MaterialTheme.shapes.medium
            DropdownMenuItem(enabled=enabled,text={
                Text(if(sidebar) title(pane) else listOf(title(pane),directories[pane.id].orEmpty()).filter {it.isNotBlank()}.joinToString(" · "),
                    color=if(current) colors.inverseOnSurface else colors.onSurface,
                    style=if(current) ExpressiveType.selected else ExpressiveType.group,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            },leadingIcon={
                Box(contentAlignment=Alignment.Center) {
                    ProgramIcon(programs[pane.id] ?: ProgramIdentity.Loading,Modifier.size(18.dp),
                        if(current) colors.inverseOnSurface else null,
                        background=if(current) selectedFill else colors.surface)
                    if((unread[pane.id] ?: 0)>0) ExpressiveUnreadDot("Floating pane unread dot ${pane.id}")
                }
            },trailingIcon=if(current) ({ChromeSymbol(ChromeIcon.CHECK,Modifier.size(18.dp),colors.inverseOnSurface)}) else null,
                modifier=Modifier.semantics {selected=current}.then(if(current)
                Modifier.clip(shape).background(selectedFill) else Modifier),
                onClick={onChoose(pane.id)})
        }
    }
}
