package dev.shulhi.rex

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.hazeGlassContainer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal enum class TabBarPosition(val label: String) { BOTTOM("Bottom"), LEFT("Left"), RIGHT("Right") }
internal enum class TabRailStyle(val label: String) { ICONS("Icons"), TITLES("Icons and titles") }

internal fun tabRailWidth(style: TabRailStyle,windowWidthDp: Int=0)=when(style) {
    TabRailStyle.ICONS->52.dp
    TabRailStyle.TITLES->(windowWidthDp/4f).dp.coerceIn(172.dp,240.dp)
}

internal const val MinWideSidebarWidth=172
internal const val MaxWideSidebarWidth=380

@Composable internal fun SidebarSessionHeader(server: ServerProfile,session: String?,onClick: ()->Unit) {
    val scheme=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=8.dp)
        .clip(RoundedCornerShape(12.dp)).background(scheme.surfaceVariant.copy(alpha=.45f))
        .clickable(role=Role.Button,onClickLabel="Switch session",onClick=onClick)
        .padding(horizontal=12.dp,vertical=10.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        ServerGlyph(server.icon,Modifier.size(18.dp),scheme.primary)
        Column(Modifier.weight(1f)) {
            Text(session ?: "Sessions",style=SettingsType.paneTitle,fontWeight=FontWeight.Normal,letterSpacing=0.sp,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if(server!=ServerProfile.Empty) Text(server.label,style=SettingsType.paneDetail,letterSpacing=0.sp,
                color=scheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        ChromeSymbol(ChromeIcon.SWITCH_SESSIONS,Modifier.size(18.dp),scheme.onSurfaceVariant)
    }
}

/** Where the tab bar sits, and how a side rail draws its tabs. Kept separately for folded and unfolded screens. */
internal data class TabBarLayout(val position: TabBarPosition=TabBarPosition.BOTTOM,val style: TabRailStyle=TabRailStyle.ICONS) {
    val side: Boolean get()=position!=TabBarPosition.BOTTOM
    fun encode()="${position.name},${style.name}"
    companion object {
        fun decode(raw: String?,default: TabBarLayout): TabBarLayout {
            val parts=raw?.split(',') ?: return default
            val position=TabBarPosition.entries.firstOrNull {it.name==parts.getOrNull(0)} ?: return default
            val style=TabRailStyle.entries.firstOrNull {it.name==parts.getOrNull(1)} ?: default.style
            return TabBarLayout(position,style)
        }
    }
}

/**
 * Which tab layout setting applies, by the app window's own width: the room the tabs actually have,
 * whether the window is a folded cover screen, the unfolded inner screen, or a split half of it.
 * On a Galaxy Z Fold: a portrait split half (~350dp) is narrow like a phone; the cover screen (~475dp)
 * and a landscape split half (~465dp) are medium; the inner screen held sideways (~933dp) is wide.
 */
internal enum class TabWidthClass(val title: String,val range: String,val key: String) {
    NARROW("Narrow","Under 440 dp","tab_layout_narrow"),
    MEDIUM("Medium","440–759 dp","tab_layout_medium"),
    WIDE("Wide","760 dp and up","tab_layout_wide");
    companion object {
        fun of(widthDp: Int): TabWidthClass = when {
            widthDp<440 -> NARROW
            widthDp<760 -> MEDIUM
            else -> WIDE
        }
    }
}

/** The current app window's width class, and its width in dp; both follow folding, rotation and split-screen resizes. */
@Composable internal fun currentTabWidth(): Pair<TabWidthClass,Int> {
    val width=LocalConfiguration.current.screenWidthDp
    return TabWidthClass.of(width) to width
}

private val LocalSidebarMoving=compositionLocalOf {false}

/** Compact windows put the expanded rail over a visually receding, full-size workspace. */
@Composable internal fun SidebarWorkspace(side: TabBarPosition,open: Boolean,onClose: ()->Unit,
    drawer: @Composable (Dp,HazeState)->Unit,backdropSource: Modifier=Modifier,content: @Composable ()->Unit) {
    val transition=updateTransition(open,label="Sidebar drawer")
    val progress=transition.animateFloat(transitionSpec={tween(260)},label="Sidebar reveal") {if(it) 1f else 0f}
    val moving=transition.currentState!=open || transition.isRunning
    val visible=open || transition.currentState || moving
    val drawerBackdrop=remember {HazeState()}
    val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
    val atStart=side==TabBarPosition.LEFT
    val direction=if(atStart!=rtl) 1f else -1f
    val scheme=MaterialTheme.colorScheme
    val captureSelection=LocalGlassEffects.current && !moving
    BackHandler(enabled=open,onBack=onClose)
    BoxWithConstraints(Modifier.fillMaxSize().then(backdropSource).clipToBounds()
        .background(if(visible) scheme.surfaceVariant else scheme.background)) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val amount=progress.value
            scaleX=1f-.075f*amount
            scaleY=scaleX
            translationX=direction*size.width*.11f*amount
            shape=RoundedCornerShape(24.dp*amount)
            clip=amount>0f
        }.then(if(open) Modifier.semantics {hideFromAccessibility()} else Modifier)) {
            CompositionLocalProvider(LocalSidebarMoving provides moving,content=content)
        }

        if(visible) {
            val interaction=remember {MutableInteractionSource()}
            Box(Modifier.matchParentSize().drawBehind {drawRect(scheme.scrim.copy(alpha=.30f*progress.value))}
                .clickable(interactionSource=interaction,indication=null,onClick=onClose)
                .semantics {contentDescription="Dismiss sidebar"})
            val width=(maxWidth*.68f).coerceAtMost(360.dp)
            val shape=if(atStart) RoundedCornerShape(topEnd=22.dp,bottomEnd=22.dp)
                else RoundedCornerShape(topStart=22.dp,bottomStart=22.dp)
            Box(Modifier.align(if(atStart) Alignment.CenterStart else Alignment.CenterEnd).width(width).fillMaxHeight()
                .graphicsLayer {translationX=-direction*size.width*(1f-progress.value)}
                .clip(shape)
                .pointerInput(Unit) {awaitEachGesture {awaitFirstDown(requireUnconsumed=false)}}) {
                Box(Modifier.matchParentSize().then(if(captureSelection) Modifier.captureHaze(drawerBackdrop) else Modifier)
                    .background(scheme.surface))
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Bottom+
                        if(atStart) WindowInsetsSides.Start else WindowInsetsSides.End)).imePadding()) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface,LocalSidebarMoving provides moving) {
                        drawer(width,drawerBackdrop)
                    }
                }
            }
        }
    }
}

internal data class TabRailSessions(val targets: List<SessionTarget>,val current: String,val onSelect: (String)->Unit,
    val actions: SessionTreeActions=SessionTreeActions({}, {_,_->}),
    val activity: Map<ServerProfile,Map<Pair<String,String>,SidebarTabActivity>> = emptyMap(),
    val hosts: List<ServerProfile> = targets.map {it.server}.distinctBy {it.id},
    val onlineHosts: Set<String> = targets.map {it.server.id}.toSet(),
    val currentHost: String?=targets.firstOrNull {it.key==current}?.server?.id,
    val sidebarNavigation: SidebarNavigationState?=null,
    val offlineHosts: Set<String> = hosts.map {it.id}.filterNot {it in onlineHosts}.toSet())
private val CollapsedTabSelectionShape=ContinuousRoundedCornerShape(12.dp)
private val ExpandedTabSelectionShape=RoundedCornerShape(sidebarSessionCardRadius)
private const val SidebarTabAccentAlpha=.21f
private const val SidebarTabMarkerReflectionOpacity=.47f

private fun DrawScope.drawTabSelectionAccent(markerColor: Color,markerCenter: Dp) {
    val x=markerCenter.toPx()
    val center=Offset(if(layoutDirection==LayoutDirection.Ltr) x else size.width-x,size.height/2f)
    val radius=16.dp.toPx()
    val highlight=Brush.radialGradient(
        0f to markerColor.copy(alpha=SidebarTabAccentAlpha),
        1f to markerColor.copy(alpha=0f),
        center=center,radius=radius,
    )
    scale(scaleX=1f,scaleY=1.15f,pivot=center) {drawCircle(highlight,radius,center)}
}

@Composable
private fun Modifier.sidebarTabSelection(
    backdrop: HazeState,liveGlass: Boolean,markerColor: Color,markerCenter: Dp,shadow: Boolean=true,
    shape: Shape=CollapsedTabSelectionShape,liquidBackdrop: Backdrop?=null,
    drawMarker: DrawScope.()->Unit={},
): Modifier {
    val scheme=MaterialTheme.colorScheme
    val dark=scheme.surface.luminance()<.45f
    val tone=lerp(scheme.surface,scheme.onSurface,if(dark) .16f else .08f)
    if(liquidBackdrop!=null) {
        val liquidShape=shape as? RoundedCornerShape ?: RoundedCornerShape(12.dp)
        return drawBackdrop(
            backdrop=liquidBackdrop,shape={liquidShape},
            effects={
                blur(1.dp.toPx())
                // Grouped tabs place the marker farther from the edge of the pill.
                lens((markerCenter+1.dp).toPx(),12.dp.toPx())
            },
            highlight=if(dark) {{Highlight.Default.copy(width=.5.dp,alpha=.45f)}} else null,
            shadow={Shadow(radius=4.dp,color=Color.Black.copy(alpha=if(dark) .18f else .10f))},
            onDrawBackdrop={drawBackdrop->
                drawBackdrop()
                drawMarker()
            },
        )
    }
    return if(liveGlass) {
        val glass=if(dark) paneIndicatorGlass(backdrop,shape,blur=4.dp,tintOpacity=.40f,
            tint=tone,standaloneShadow=shadow,refraction=12.dp,innerShadow=false)
        else lightSidebarGlass(backdrop,shape,tint=tone.copy(alpha=.25f))
            .clip(shape)
        glass.drawBehind {drawTabSelectionAccent(markerColor,markerCenter)}
    } else {
        background(tone.copy(alpha=if(LocalGlassEffects.current) .70f else 1f),shape)
            .border(.5.dp,scheme.onSurface.copy(alpha=.12f),shape)
    }
}

@Composable
private fun CollapsedTabSelection(backdrop: HazeState,warp: TabMarkerWarp,selected: String,
    markerColor: Color,liveGlass: Boolean,modifier: Modifier,liquidBackdrop: Backdrop?,
    percent: Int?,brightness: ()->Float) {
    val pillStart=2.dp
    val markerCenter=collapsedSidebarMarkerInset+1.5.dp-pillStart
    val mergeGlass=liveGlass && liquidBackdrop==null
    Layout(
        content={
            Box(Modifier.sidebarTabSelection(backdrop,liveGlass,markerColor,markerCenter,liquidBackdrop=liquidBackdrop) {
                val height=warp.currentMarker(selected)?.height ?: return@sidebarTabSelection
                val bounds=tabMarkerBounds(size,layoutDirection,vertical=true,leading=collapsedSidebarMarkerInset-pillStart)
                drawTabMarker(markerColor,Offset(bounds.left,(size.height-height)/2f),Size(bounds.width,height),
                    percent,brightness(),vertical=true,rimFrame=null,opacity=SidebarTabMarkerReflectionOpacity)
            })
            if(mergeGlass) Box(Modifier.sidebarTabSelection(backdrop,true,markerColor,markerCenter,shadow=false))
        },
        modifier=modifier.layout {measurable,constraints->
            val marker=warp.currentMarker(selected)
            val width=constraints.maxWidth
            val height=constraints.maxHeight
            if(marker==null) {
                layout(width,height) {}
            } else {
                val restPadding=8.dp.toPx()
                val stretch=(marker.height-22.dp.toPx()).coerceAtLeast(0f)
                val edgePadding=restPadding+minOf(3.dp.toPx(),stretch*.2f)
                val top=(marker.top-edgePadding).roundToInt()
                val bottom=(marker.bottom+edgePadding).roundToInt()
                val start=pillStart.roundToPx()
                val pill=measurable.measure(Constraints.fixed(
                    (width-start-4.dp.roundToPx()).coerceAtLeast(0),bottom-top,
                ))
                layout(width,height) {pill.placeRelative(start,top)}
            }
        }.semantics {testTag="Collapsed tab selection"}
            .then(if(mergeGlass) Modifier.hazeGlassContainer(mergeDistance=24.dp) else Modifier),
    ) {measurables,constraints->
        val width=constraints.maxWidth
        val height=constraints.maxHeight
        val restHeight=38.dp.roundToPx()
        val stretch=(height-restHeight).coerceAtLeast(0)
        // Two rounded ends separate as the selection stretches. Haze joins them with a narrow bridge.
        val endHeight=if(mergeGlass) maxOf(restHeight-(stretch*.34f).roundToInt(),(height-12.dp.roundToPx()+1)/2)
            .coerceIn(0,height) else height
        val near=measurables[0].measure(Constraints.fixed(width,endHeight))
        val far=measurables.getOrNull(1)?.measure(Constraints.fixed(width,endHeight))
        layout(width,height) {
            near.place(0,0)
            if(stretch>1) far?.place(0,height-endHeight)
        }
    }
}

internal val sidebarLeadingInset=24.dp
internal val sidebarHostIconSize=16.dp
internal val sidebarActionSize=40.dp
internal val sidebarActionEndInset=8.dp
internal val sidebarActionSpacing=8.dp
internal val sidebarTabRowInset=5.dp
internal val sidebarIconWidth=32.dp
internal val sidebarTitleGap=2.dp
internal val sidebarTabTrailingInset=6.dp
internal val groupedSidebarMarkerInset=11.dp
private val sidebarTabIconInset=10.5.dp
private val expandedSidebarMarkerInset=6.5.dp
internal val collapsedSidebarMarkerInset=8.dp
private const val sidebarTransitionMillis=180

@Composable private fun sidebarDensity(windowWidthDp: Int): Density {
    val density=LocalDensity.current
    val scale=if(TabWidthClass.of(windowWidthDp)==TabWidthClass.WIDE) 1.10f else 1.05f
    // Compose text snapshots the numeric density and font scale. Offset the sidebar dp multiplier
    // so text stays on the shared type scale as the controls grow.
    return remember(density,scale) {Density(density.density*scale,density.fontScale/scale)}
}

private fun Modifier.sidebarOverflowFade(list: LazyListState,hasPinnedAddButton: Boolean,fadeTop: Boolean,fadeBottom: Boolean): Modifier =
    graphicsLayer {compositingStrategy=CompositingStrategy.Offscreen}.drawWithContent {
        drawContent()
        val layout=list.layoutInfo
        val pinnedAdd=if(hasPinnedAddButton) layout.visibleItemsInfo.firstOrNull {it.key==0} else null
        val firstScrollableY=pinnedAdd?.let {(it.offset+it.size-layout.viewportStartOffset).toFloat()}
            ?.coerceIn(0f,size.height) ?: 0f
        val fade=minOf(16.dp.toPx(),(size.height-firstScrollableY)/2)
        if(fade<=0f) return@drawWithContent
        if(fadeTop && list.canScrollBackward) {
            // Start below the sticky Add tab button, which stays fully visible.
            drawRect(Brush.verticalGradient(listOf(Color.Transparent,Color.Black),firstScrollableY,firstScrollableY+fade),
                topLeft=Offset(0f,firstScrollableY),size=Size(size.width,fade),blendMode=BlendMode.DstIn)
        }
        if(fadeBottom && list.canScrollForward) {
            val start=size.height-fade
            drawRect(Brush.verticalGradient(listOf(Color.Black,Color.Transparent),start,size.height),
                topLeft=Offset(0f,start),size=Size(size.width,fade),blendMode=BlendMode.DstIn)
        }
    }

/** A vertical tab list beside the terminal; [actions] (switcher, Activity, keyboard) sit at its foot. */
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun TerminalTabRail(windows: List<WindowItem>,selectedId: String,enabled: Boolean,
    onSelect: (String)->Unit,panePrograms: (WindowItem)->List<ProgramIdentity>,selectedPane: (WindowItem)->Int,
    side: TabBarPosition,style: TabRailStyle,paneTitle: (WindowItem,Int)->String={_,_->""},paneWorking: (WindowItem)->Boolean={false},
    onClose: (WindowItem)->Unit={},onMove: (String,String?)->Boolean={_,_->false},reorderKey: String="",
    paneProgress: (WindowItem)->TerminalProgress?={null},tabAttention: (WindowItem)->Int={0},animateWorking: Boolean=true,
    onStyle: (TabRailStyle)->Unit={},extendUnderNav: Boolean=false,onNewTab: (() -> Unit)?=null,
    windowWidthDp: Int=0,sessions: TabRailSessions?=null,headerOverlap: ()->Int={0},
    swipeBackdrop: PaneSwipeBackdrop?=null,hazeState: HazeState?=null,drawerWidth: Dp?=null,
    drawerHeader: (@Composable ()->Unit)?=null,drawerBackdrop: HazeState?=null,wideWidth: Int?=null,onWideWidth: ((Int)->Unit)?=null,
    onSwitchWorkspace: (()->Unit)?=null,onOpenPanes: (()->Unit)?=null,paneDirectory: (WindowItem,Int)->String={_,_->""},
    menuHaze: HazeState?=null,onTabMenuVisible: (Boolean)->Unit={},
    actions: @Composable ()->Unit) = CompositionLocalProvider(LocalDensity provides sidebarDensity(windowWidthDp)) {
    val titles=style==TabRailStyle.TITLES
    val hierarchy=sessions?.takeIf {titles && it.hosts.isNotEmpty()}
    val navigation=sessions?.sidebarNavigation ?: rememberSidebarNavigationState()
    val query=navigation.query
    val hostFilter=navigation.mode
    var searchFocused by remember {mutableStateOf(false)}
    var hostFilterMenuOpen by remember(hierarchy!=null) {mutableStateOf(false)}
    val search=query.trim()
    val searching=search.isNotEmpty()
    val hostIds=hierarchy?.hosts.orEmpty().map {it.id}
    val shownHosts=when(hostFilter) {
        SidebarHostFilter.ALL->hostIds
        SidebarHostFilter.ONLINE->hostIds.filter {it in hierarchy?.onlineHosts.orEmpty()}
        SidebarHostFilter.CURRENT->hostIds.filter {it==hierarchy?.currentHost}
        SidebarHostFilter.CUSTOM->hostIds.filter {it in navigation.hosts}
    }
    val groups=hierarchy?.let {tree->
        val hosts=tree.hosts.filter {it.id in shownHosts}
        val targets=if(searching) tree.targets.map {target->
            if(target.key!=tree.current) target else target.copy(tabItems=windows.map {window->
                val pane=selectedPane(window)
                val block=window.blocks.getOrNull(pane)
                SessionTab(window.id,window.label,block?.id.orEmpty(),block?.label.orEmpty(),
                    panePrograms(window).getOrNull(pane) ?: ProgramIdentity.Loading,paneTitle(window,pane),paneDirectory(window,pane))
            })
        } else tree.targets
        remember(hosts,targets,tree.current,search) {SessionCatalog.sidebarGroups(hosts,targets,tree.current,search)}
    }.orEmpty()
    val sidebarListHaze=remember {HazeState()}
    val filterHaze=remember {HazeState()}
    val captureFilterBackdrop=rememberBackdropCapture(hostFilterMenuOpen)
    var filterBarHeight by remember {mutableIntStateOf(0)}
    var collapsedSessions by rememberSaveable {mutableStateOf(emptyList<String>())}
    val sessionKeys=hierarchy?.targets.orEmpty().filter {it.server.id in shownHosts}.map {it.key}
    LaunchedEffect(sessionKeys,hierarchy?.current,searching) {
        if(hierarchy!=null) hierarchy.targets.forEach {target->
            if(target.server.id in shownHosts && target.key!=hierarchy.current &&
                (searching || target.key !in collapsedSessions)) hierarchy.actions.refreshTabs(target)
        }
    }
    val wide=drawerWidth==null && TabWidthClass.of(windowWidthDp)==TabWidthClass.WIDE
    val allowResize=titles && wide && onWideWidth!=null
    val minWidth=MinWideSidebarWidth.dp
    val maxWidth=minOf(MaxWideSidebarWidth,windowWidthDp/2).coerceAtLeast(MinWideSidebarWidth).dp
    val preferredWidth=if(wide && wideWidth!=null) wideWidth.dp.coerceIn(minWidth,maxWidth)
        else tabRailWidth(TabRailStyle.TITLES,windowWidthDp)
    var dragWidth by remember(allowResize) {mutableStateOf<Dp?>(null)}
    val expandedFraction by animateFloatAsState(if(titles) 1f else 0f,tween(sidebarTransitionMillis),label="Tab rail width")
    val width=lerp(tabRailWidth(TabRailStyle.ICONS),dragWidth ?: preferredWidth,expandedFraction)
    val selectionGlassEnabled=LocalGlassEffects.current && !LocalSidebarMoving.current &&
        (expandedFraction==if(titles) 1f else 0f) && dragWidth==null
    val atStart=side==TabBarPosition.LEFT
    val atLeftEdge=atStart==(LocalLayoutDirection.current==LayoutDirection.Ltr)
    val tabAlignment=animateFloatAsState(if(hierarchy!=null) 0f else 1f,
        spring(dampingRatio=.82f,stiffness=Spring.StiffnessMediumLow),label="Tab rail alignment")
    val tabSpacing=if(hierarchy==null) 4.dp else 0.dp
    val tabArrangement=remember(tabAlignment,tabSpacing) {
        Arrangement.spacedBy(tabSpacing,Alignment.Vertical {size,space->
            ((space-size)*tabAlignment.value).roundToInt()
        })
    }
    val scheme=MaterialTheme.colorScheme
    val divider=scheme.outlineVariant.copy(alpha=.65f)
    val list=rememberLazyListState()
    LaunchedEffect(search,shownHosts) {
        if(hierarchy!=null && (searching || hostFilter!=SidebarHostFilter.ALL)) list.scrollToItem(0)
    }
    var menuId by remember(reorderKey) {mutableStateOf<String?>(null)}
    var revealedTab by remember(reorderKey,hierarchy!=null,search,shownHosts) {mutableStateOf<String?>(null)}
    fun revealTab(key: String,open: Boolean) {
        if(open) {revealedTab=key;menuId=null}
        else if(revealedTab==key) revealedTab=null
    }
    val currentTarget=hierarchy?.targets?.firstOrNull {it.key==hierarchy.current}
    val currentTabMetadata=currentTarget?.tabItems.orEmpty().associateBy {it.id}
    val ids=windows.map {it.id}
    val drag=remember(reorderKey) {TabDrag()}
    val canDrag=hierarchy!=null && !searching
    val activeKeys=ids.takeIf {enabled && canDrag && hierarchy?.current !in collapsedSessions}.orEmpty()
    val remoteGroups=if(canDrag && hierarchy?.actions?.moveTab!=null) groups.flatMap {it.sessions}
        .filter {it.key!=hierarchy.current && it.key !in collapsedSessions}
        .mapNotNull {target->target.tabItems?.takeIf {it.size>1}?.associateBy {sidebarTabKey(target,it)}
            ?.mapValues {(_,tab)->SidebarTabTarget(target,tab)}} else emptyList()
    val remoteGroupByKey=remoteGroups.flatMap {group->group.keys.map {it to group}}.toMap()
    val currentRemoteGroups by rememberUpdatedState(remoteGroupByKey)
    val moveActive by rememberUpdatedState(onMove)
    val moveRemote by rememberUpdatedState(hierarchy?.actions?.moveTab)
    val haptic=LocalHapticFeedback.current
    val density=LocalDensity.current
    val edge=with(density) {32.dp.toPx()}
    val speed=with(density) {420.dp.toPx()}
    LaunchedEffect(drag.id) {
        var previous=withFrameNanos {it}
        while(drag.id!=null) {
            val now=withFrameNanos {it}
            val elapsed=((now-previous)/1_000_000_000f).coerceAtMost(.05f)
            previous=now
            if(!drag.moved) continue
            val end=list.layoutInfo.viewportEndOffset.toFloat()
            val velocity=when {
                drag.pointer<edge -> -((edge-drag.pointer)/edge).coerceIn(0f,1f)
                drag.pointer>end-edge -> ((drag.pointer-end+edge)/edge).coerceIn(0f,1f)
                else -> 0f
            }
            if(velocity!=0f) {list.scrollBy(velocity*speed*elapsed);drag.cross(velocity,list)}
        }
    }
    val tabPlacement: LazyItemScope.(String)->Modifier={key->
        Modifier.animateItem(fadeInSpec=null,fadeOutSpec=null,placementSpec=if(drag.id==key) null else spring())
            .zIndex(if(drag.id==key) 1f else 0f).graphicsLayer {translationY=drag.translation(key,list)}
    }
    val index=ids.indexOf(selectedId)
    val markerWarp=rememberTabMarkerWarp(selectedId,reorderKey,vertical=true)
    val markerInset=when {
        hierarchy!=null -> groupedSidebarMarkerInset
        titles -> expandedSidebarMarkerInset
        else -> collapsedSidebarMarkerInset
    }
    val direction=LocalLayoutDirection.current
    val selectedWindow=windows.getOrNull(index)
    val selectedProgress=selectedWindow?.let(paneProgress)
    val selectedColor=terminalProgressColor(selectedProgress)
    val leadingNewTab=onNewTab.takeUnless {hierarchy!=null}
    val leadingItems=if(leadingNewTab==null) 0 else 1
    val leadingClearance=if(leadingNewTab==null) 0 else with(density) {
        36.dp.roundToPx()+tabSpacing.roundToPx()
    }
    LaunchedEffect(ids) {menuId=null}
    LaunchedEffect(selectedId,reorderKey,index,leadingItems,leadingClearance,hierarchy?.current) {
        if(index>=0 && !searching && drag.id==null) {
            if(hierarchy==null) list.animateScrollToItem(index+leadingItems,scrollOffset=-leadingClearance)
            else if(hierarchy.current !in collapsedSessions && groups.firstOrNull()?.sessions?.firstOrNull()?.key==hierarchy.current &&
                list.layoutInfo.visibleItemsInfo.none {it.key==selectedId}) {
                list.animateScrollToItem(index+2)
            }
        }
    }
    val swiping by remember(swipeBackdrop) {derivedStateOf {(swipeBackdrop?.reveal?.invoke() ?: 0f)>0f}}
    val darkRail=scheme.surface.luminance()<.45f
    val filterGlassBackdrop=if(hierarchy!=null && Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU &&
        LocalGlassEffects.current && !LocalThemeTransition.current) {
        rememberLayerBackdrop {
            drawRect(scheme.surface)
            drawContent()
        }
    } else null
    val collapsed=!titles && drawerWidth==null
    val selectedBreathe=collapsed && animateWorking && (selectedProgress?.let {it.busy && it.percent==null}
        ?: (selectedWindow?.let(paneWorking)==true))
    val collapsedMarkerPhase=rememberWorkingPhase(selectedBreathe)
    val liquidSelection=selectionGlassEnabled && Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU &&
        !LocalThemeTransition.current
    val railSelectionLayer=if(liquidSelection && collapsed) rememberLayerBackdrop() else null
    val expandedSelection=if(liquidSelection && !collapsed) {
        val color=if(hierarchy!=null) sessionTabBackgroundColor() else scheme.surface
        rememberCanvasBackdrop {drawRect(color)}
    } else null
    val captureHazeSelection=selectionGlassEnabled && !liquidSelection
    val keepGlass=collapsed && hazeState!=null
    val glassTint=collapsedChromeTint(scheme.surface)
    val underStatusBar=drawerWidth!=null && drawerHeader==null
    val statusBarInsets=WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    val statusBarInset=if(underStatusBar) with(density) {statusBarInsets.getTop(this).toDp()} else 0.dp
    val statusBarChrome=if(underStatusBar) {
        val surface=if(darkRail && !list.canScrollBackward) Modifier.background(scheme.surface)
        else Modifier.chromeBlur(sidebarListHaze,scheme.surface,opacity=.70f,
            radius=16.dp,desaturate=false,performanceMode=HazePerformanceMode.Performance)
        surface.pointerInput(Unit) {detectTapGestures(onTap={})}
    } else Modifier
    val glass=if(keepGlass && hazeState!=null) Modifier.collapsedChromeFrost(hazeState,scheme.surface) else Modifier
    val selectionBackdrop=drawerBackdrop ?: remember {HazeState()}
    Box(Modifier.zIndex(1f).fillMaxHeight().width(drawerWidth ?: width)
        .then(if(darkRail && LocalGlassEffects.current && captureFilterBackdrop) Modifier.captureHaze(filterHaze) else Modifier)) {
    if(keepGlass && !swiping && hazeState!=null) {
        Box(Modifier.matchParentSize().captureHaze(hazeState).background(scheme.background))
    }
    if(drawerWidth==null) {
        // The selection samples the rail material. Program icons and markers are drawn above it.
        Box(Modifier.matchParentSize().then(if(captureHazeSelection) Modifier.captureHaze(selectionBackdrop) else Modifier)
            .then(if(railSelectionLayer!=null) Modifier.layerBackdrop(railSelectionLayer) else Modifier)
            .then(glass).drawBehind {
            if(!keepGlass) {
                val alpha=if(titles) 1f else 1f-(swipeBackdrop?.reveal?.invoke() ?: 0f)
                drawRect(scheme.surface.copy(alpha=alpha))
            }
        })
    }
    Column(Modifier.fillMaxSize()
        .onSizeChanged {swipeBackdrop?.railWidth=it.width}
        .drawWithContent {
            drawContent()
            if(collapsed && keepGlass) {
                // Feather the screen edge so a bright moving terminal cannot show through as a seam.
                val edgeWidth=2.dp.toPx()
                val outerX=if(atLeftEdge) 0f else size.width
                val innerX=if(atLeftEdge) edgeWidth else size.width-edgeWidth
                val transparent=glassTint.copy(alpha=0f)
                val colors=if(atLeftEdge) listOf(glassTint,transparent) else listOf(transparent,glassTint)
                val startX=minOf(outerX,innerX)
                drawRect(Brush.horizontalGradient(colors,startX=startX,endX=maxOf(outerX,innerX)),
                    topLeft=Offset(startX,0f),size=Size(edgeWidth,size.height))
            }
            val stroke=.5.dp.toPx()
            val x=if(side==TabBarPosition.LEFT) size.width-stroke/2 else stroke/2
            if(drawerWidth==null) drawLine(divider,Offset(x,0f),Offset(x,size.height),strokeWidth=stroke)
        }
        // Reaches the screen edge under the gesture handle; its buttons stay above it.
        .then(if(extendUnderNav) Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else Modifier)
        .then(if(hierarchy!=null && drawerWidth==null) Modifier.layout {measurable,constraints->
            // Keep the expanded sidebar's scrollable lists below the compact header.
            val inset=headerOverlap().coerceIn(0,constraints.maxHeight)
            val content=measurable.measure(constraints.offset(vertical=-inset))
            layout(content.width,content.height+inset) {content.placeRelative(0,inset)}
        } else Modifier)
        .then(if(searchFocused && drawerWidth==null) Modifier.imePadding() else Modifier)
        .then(if(drawerWidth!=null && !underStatusBar) Modifier.windowInsetsPadding(statusBarInsets) else Modifier)
        .padding(top=if(underStatusBar) 0.dp else 4.dp,bottom=4.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        if(drawerWidth!=null) drawerHeader?.invoke()
        val fadeTop=!underStatusBar
        val fadeBottom=hierarchy==null
        val needsOverflowFade by remember(list,fadeTop,fadeBottom) {
            derivedStateOf {(fadeTop && list.canScrollBackward) || (fadeBottom && list.canScrollForward)}
        }
        val filterBarOverlap=if(hierarchy==null) 0 else filterBarHeight
        val filterBarInset=with(density) {filterBarOverlap.toDp()}
        Box(Modifier.weight(1f).fillMaxWidth()
            .then(if(collapsed) Modifier.clipToBounds() else Modifier)
            .then(if(hierarchy!=null) Modifier.layout {measurable,constraints->
                // Keep the filter row fixed while letting tabs scroll beneath it.
                val content=measurable.measure(constraints.offset(vertical=filterBarOverlap))
                layout(content.width,content.height-filterBarOverlap) {content.placeRelative(0,0)}
            } else Modifier)
            .then(if(underStatusBar || (hierarchy!=null && filterGlassBackdrop==null)) Modifier.captureHaze(sidebarListHaze) else Modifier)
            // Capture the scrolling list before drawing the search pill, which is a sibling.
            .then(if(filterGlassBackdrop!=null) Modifier.layerBackdrop(filterGlassBackdrop) else Modifier)
            .then(if(needsOverflowFade) Modifier.sidebarOverflowFade(list,leadingNewTab!=null,fadeTop,fadeBottom) else Modifier)) {
            if(captureHazeSelection) {
                // Feed a small accent source into the glass while keeping the marker itself above it.
                Box(Modifier.matchParentSize().captureHaze(selectionBackdrop).drawBehind {
                    if(!collapsed && !markerWarp.stationary(selectedId)) return@drawBehind
                    val marker=markerWarp.currentMarker(selectedId) ?: return@drawBehind
                    val radius=10.dp.toPx()
                    val center=marker.center
                    val glow=Brush.radialGradient(
                        0f to selectedColor.copy(alpha=SidebarTabAccentAlpha),
                        1f to selectedColor.copy(alpha=0f),
                        center=center,radius=radius,
                    )
                    val verticalRadius=marker.height/2+3.dp.toPx()
                    val startInset=if(hierarchy==null) 2.dp.toPx() else 3.dp.toPx()
                    val ltr=layoutDirection==LayoutDirection.Ltr
                    clipRect(left=if(ltr) startInset else 0f,right=if(ltr) size.width else size.width-startInset) {
                        scale(scaleX=1f,scaleY=verticalRadius/radius,pivot=center) {
                            drawCircle(glow,radius,center)
                        }
                    }
                })
            }
            if(collapsed) CollapsedTabSelection(selectionBackdrop,markerWarp,selectedId,selectedColor,
                selectionGlassEnabled,Modifier.matchParentSize(),railSelectionLayer,selectedProgress?.percent) {
                if(selectedBreathe && markerWarp.stationary(selectedId)) workingBarBrightness(collapsedMarkerPhase.value) else 1f
            }
            LazyColumn(Modifier.fillMaxSize()
                .semantics {contentDescription=if(hierarchy!=null) "Sessions and tabs" else "Tabs"}
                .then(markerWarp.overlay(selectedId,selectedColor,selectedProgress?.percent,showRim=false))
                .pointerInput(activeKeys,remoteGroupByKey.keys,remoteGroups.map {it.keys.toList()}) {
                    if(activeKeys.isNotEmpty() || remoteGroupByKey.isNotEmpty()) detectTabDrag(
                        start={point->
                            val key=list.layoutInfo.visibleItemsInfo.firstOrNull {point.y>=it.offset && point.y<it.offset+it.size}?.key
                            val group=if(key in activeKeys) activeKeys else remoteGroupByKey[key]?.keys?.toList().orEmpty()
                            drag.start(group,list,point.y).also {started->
                                if(started) {revealedTab=null;menuId=null;haptic.performHapticFeedback(HapticFeedbackType.LongPress)}
                            }
                        },
                        move={amount->drag.move(amount.y,viewConfiguration.touchSlop,list)},cancel=drag::cancel,
                        end={
                            val key=drag.id
                            if(key!=null && drag.changed()) {
                                val next=drag.order.getOrNull(drag.order.indexOf(key)+1)
                                if(key in activeKeys) moveActive(key,next)
                                else currentRemoteGroups[key]?.let {group->
                                    group[key]?.let {target->moveRemote?.invoke(target,group[next]?.tab?.id)}
                                }
                            } else if(key!=null && !drag.moved && key in activeKeys) menuId=key
                            drag.cancel()
                        })
                },state=list,userScrollEnabled=drag.id==null,
                contentPadding=PaddingValues(top=if(underStatusBar) statusBarInset+6.dp else 2.dp,bottom=2.dp+filterBarInset),
                verticalArrangement=tabArrangement) {
                val tabRows: LazyListScope.(List<SessionTab>?)->Unit={matchingTabs->
                    // Lay out the add button with the tabs so their placement can animate together.
                    if(leadingNewTab!=null) stickyHeader(key=0) {
                        val placement=Modifier.animateItem(fadeInSpec=null,fadeOutSpec=null)
                        val coversTabs by remember(list) {
                            derivedStateOf {
                                val items=list.layoutInfo.visibleItemsInfo
                                val header=items.firstOrNull {it.key==0}
                                header!=null && items.any {
                                    it.key!=0 && it.offset<header.offset+header.size && it.offset+it.size>header.offset
                                }
                            }
                        }
                        val headerSurface=when {
                            !coversTabs -> Modifier
                            keepGlass -> glass
                            else -> Modifier.background(scheme.surface)
                        }
                        Box(Modifier.fillMaxWidth().then(placement).then(headerSurface),contentAlignment=Alignment.Center) {
                            ChromeButton(if(titles) ChromeIcon.ADD_CIRCLE else ChromeIcon.ADD,"New tab",enabled=enabled,onClick=leadingNewTab)
                        }
                    }
                    val displayed=if(drag.id in activeKeys) {
                        val byId=windows.withIndex().associateBy {it.value.id}
                        drag.order.mapNotNull(byId::get)
                    } else windows.withIndex().toList()
                    val visible=displayed.filter {(_,window)->matchingTabs==null || matchingTabs.any {it.id==window.id}}
                    itemsIndexed(visible,key={_,item->item.value.id}) {row,item->
                        val (i,w)=item
                        fun moveBy(delta: Int): Boolean {
                            val target=i+delta
                            if(target !in windows.indices) return false
                            val reordered=ids.toMutableList().apply {removeAt(i);add(target,w.id)}
                            return onMove(w.id,reordered.getOrNull(target+1))
                        }
                        val active=w.id==selectedId
                        val programs=panePrograms(w)
                        val pane=selectedPane(w)
                        val program=programs.getOrNull(pane) ?: ProgramIdentity.Loading
                        val title=program.tabTitle(w.label,w.blocks.getOrNull(pane)?.label.orEmpty(),i+1,paneTitle(w,pane))
                        val unread=tabAttention(w)
                        val progress=paneProgress(w)
                        val busy=paneWorking(w) || progress?.busy==true
                        val indicator=terminalProgressColor(progress)
                        val showMarker=active || (hierarchy!=null && busy)
                        val breathe=showMarker && animateWorking && if(progress!=null) progress.busy && progress.percent==null else busy
                        val workPhase=if(active && collapsed) collapsedMarkerPhase else rememberWorkingPhase(breathe)
                        val placement=tabPlacement(w.id)
                        DisposableEffect(markerWarp,w.id) {onDispose {markerWarp.forget(w.id)}}
                        val shape=sessionTabShape(row,visible.size)
                        val key="current:${w.id}"
                        val actions=if(currentTarget!=null) currentTabMetadata[w.id]?.let {
                            hierarchy.actions.tabActions(SidebarTabTarget(currentTarget,it))
                        }.orEmpty() else emptyList()
                        val tabContent: @Composable ()->Unit={
                            Box(Modifier.fillMaxWidth().height(if(hierarchy!=null) 38.dp else if(titles) 44.dp else 48.dp)) {
                                if(active && !collapsed) {
                                    val pillStart=if(hierarchy==null) 2.dp else 3.dp
                                    Box(Modifier.matchParentSize()
                                        .padding(start=pillStart,end=4.dp,top=2.dp,bottom=2.dp)
                                        .sidebarTabSelection(selectionBackdrop,selectionGlassEnabled,
                                            indicator,markerInset+1.5.dp-pillStart,shape=ExpandedTabSelectionShape,
                                            liquidBackdrop=expandedSelection) {
                                            if(markerWarp.stationary(selectedId)) {
                                                val bounds=tabMarkerBounds(size,layoutDirection,vertical=true,leading=markerInset-pillStart)
                                                val brightness=if(breathe) workingBarBrightness(workPhase.value) else 1f
                                                drawTabMarker(indicator,bounds.topLeft,bounds.size,progress?.percent,brightness,
                                                    vertical=true,rimFrame=null,opacity=SidebarTabMarkerReflectionOpacity)
                                            }
                                        })
                                }
                                Row(Modifier.fillMaxSize()
                                    .then(markerWarp.item(w.id,density,direction,leading=markerInset))
                                    .drawWithContent {
                                        drawContent()
                                        if(showMarker && (!active || markerWarp.stationary(selectedId))) {
                                            val bounds=tabMarkerBounds(size,layoutDirection,vertical=true,leading=markerInset)
                                            val brightness=if(breathe) workingBarBrightness(workPhase.value) else 1f
                                            drawTabMarker(indicator,bounds.topLeft,bounds.size,progress?.percent,vertical=true,
                                                brightness=brightness,rimFrame=null)
                                        }
                                    }
                                    .semantics(mergeDescendants=true) {contentDescription="Tab $title, ${program.label}"+(progress?.let {", ${it.description}"} ?: if(busy) ", working" else "")}
                                    .semantics {
                                        selected=active
                                        if(canDrag && enabled) onLongClick("Tab options") {revealTab(key,false);menuId=w.id;true}
                                        if(unread>0) stateDescription="$unread new activity items"
                                        if(enabled) customActions=buildList {
                                            if(i>0) add(CustomAccessibilityAction("Move up") {moveBy(-1)})
                                            if(i<windows.lastIndex) add(CustomAccessibilityAction("Move down") {moveBy(1)})
                                            actions.filter {it.enabled}.forEach { action->
                                                add(CustomAccessibilityAction(action.label) {revealTab(key,false);action.run();true})
                                            }
                                        }
                                    }
                                    .combinedClickable(interactionSource=null,indication=null,enabled=enabled,role=Role.Tab,onLongClickLabel="Tab options",
                                        onLongClick=if(canDrag) null else ({revealTab(key,false);menuId=w.id}),
                                        onClick={
                                            val wasRevealed=revealedTab==key
                                            revealedTab=null
                                            if(!wasRevealed) onSelect(w.id)
                                        })
                                    .padding(start=if(hierarchy!=null) sidebarLeadingInset-sidebarTabRowInset else sidebarTabIconInset,
                                        end=if(titles) 8.dp else 0.dp),
                                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(sidebarTitleGap)) {
                                    SidebarTabIcon(w.id,programs,pane,unread,if(active) scheme.surfaceVariant else scheme.surface,
                                        frontOutline=scheme.onSurface.copy(alpha=.42f).takeIf {active && !darkRail},
                                        alignStart=hierarchy!=null)
                                    if(hierarchy!=null) {
                                        SessionTabTitle(title,paneDirectory(w,pane),scheme.onSurface,Modifier.weight(1f))
                                    } else if(titles) Text(title,Modifier.weight(1f),style=SettingsType.row,
                                        maxLines=2,overflow=TextOverflow.Ellipsis,color=if(active) scheme.onSurface else scheme.onSurfaceVariant)
                                }
                            }
                            if(menuId==w.id) {
                                SidebarTabMenu(atLeftEdge,menuHaze ?: hazeState,onTabMenuVisible,onDismiss={menuId=null}) {
                                    if(active && onOpenPanes!=null) TerminalMenuItem("Panes",ChromeIcon.SPLIT,onClick={menuId=null;onOpenPanes()})
                                    TerminalMenuItem("Move up",ChromeIcon.MOVE_TAB_UP,enabled=enabled && i>0,onClick={menuId=null;moveBy(-1)})
                                    TerminalMenuItem("Move down",ChromeIcon.MOVE_TAB_DOWN,enabled=enabled && i<windows.lastIndex,onClick={menuId=null;moveBy(1)})
                                    HorizontalDivider(Modifier.padding(horizontal=12.dp),color=scheme.outlineVariant.copy(alpha=.5f))
                                    TerminalMenuItem("Close tab",ChromeIcon.CLOSE,enabled=enabled,destructive=true,onClick={menuId=null;onClose(w)})
                                }
                            }
                        }
                        if(hierarchy!=null && actions.isNotEmpty()) SwitcherSwipeRow(revealedTab==key,{revealTab(key,it)},
                            actions,enabled,placement.sessionTabBackground(shape),shape=shape,actionHeight=34.dp,transparentAtRest=true,
                            clipAtRest=!active,sidebarActions=true,content=tabContent)
                        else Box(placement.then(if(hierarchy!=null) Modifier.sessionTabBackground(shape)
                            .then(if(active) Modifier else Modifier.clip(shape)) else Modifier)) {
                            tabContent()
                        }
                    }
                    if(hierarchy!=null && hierarchy.actions.newTab==null && onNewTab!=null) item(key=0) {
                        Box(Modifier.fillMaxWidth().animateItem(fadeInSpec=null,fadeOutSpec=null),
                            contentAlignment=Alignment.Center) {
                            ChromeButton(ChromeIcon.ADD_CIRCLE,"New tab",enabled=enabled,onClick=onNewTab)
                        }
                    }
                }
                if(hierarchy==null) tabRows(null) else {
                    if(groups.isEmpty()) item {
                        Text(when {
                            searching->"No matches"
                            hostFilter==SidebarHostFilter.ONLINE->"No online hosts"
                            hostFilter==SidebarHostFilter.CURRENT->"No current host"
                            else->"No hosts selected"
                        },Modifier.padding(horizontal=14.dp,vertical=8.dp),
                            style=SettingsType.detail,color=scheme.onSurfaceVariant)
                        if(hostFilter!=SidebarHostFilter.ALL) TextButton(
                            onClick={navigation.mode=SidebarHostFilter.ALL},
                            modifier=Modifier.padding(horizontal=6.dp),
                        ) { Text("Show all hosts",style=SettingsType.paneDetail) }
                    }
                    sessionTree(groups,hierarchy.current,if(searching) emptyList() else collapsedSessions,
                        hierarchy.actions.copy(openTab={target,tab->
                            revealedTab=null
                            hierarchy.actions.openTab(target,tab)
                        }),
                        hierarchy.activity,animateWorking,hierarchy.onlineHosts,hierarchy.offlineHosts,revealedTab,::revealTab,drag,tabPlacement,canDrag,
                    sessionRow={target->
                        val expanded=searching || target.key !in collapsedSessions
                        val key="session:${target.key}"
                        val actions=buildList {
                            hierarchy.actions.renameSession?.let {action->
                                add(SwitcherRowAction("Rename session",ChromeIcon.EDIT) {action(target)})
                            }
                            hierarchy.actions.closeSession?.let {action->
                                add(SwitcherRowAction("Close session",ChromeIcon.CLOSE,destructive=true) {action(target)})
                            }
                        }
                        val header: @Composable ()->Unit={
                            Row(Modifier.fillMaxWidth()
                                .padding(start=sidebarLeadingInset+sidebarHostIconSize-sidebarActionSize,end=sidebarActionEndInset)
                                .heightIn(min=sidebarActionSize),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(sidebarActionSpacing)) {
                                if(!searching) SessionExpandButton(target,expanded) {
                                    revealTab(key,false)
                                    collapsedSessions=if(expanded) collapsedSessions+target.key else collapsedSessions-target.key
                                    if(!expanded && target.key!=hierarchy.current) hierarchy.actions.refreshTabs(target)
                                } else {
                                    Spacer(Modifier.width(sidebarActionSize))
                                }
                                val active=target.key==hierarchy.current
                                Text(target.session.label,Modifier.weight(1f).semantics {
                                    selected=active
                                    customActions=actions.map {action->CustomAccessibilityAction(action.label) {
                                        revealTab(key,false);action.run();true
                                    }}
                                }.combinedClickable(role=Role.Button,
                                    onLongClickLabel=if(actions.isNotEmpty()) "Session actions" else null,
                                    onLongClick=if(actions.isNotEmpty()) ({ revealTab(key,true) }) else null,
                                    onClick={
                                        val wasRevealed=revealedTab==key
                                        revealedTab=null
                                        if(!wasRevealed) hierarchy.onSelect(target.key)
                                    }).padding(vertical=6.dp),style=SettingsType.section,
                                    color=scheme.onSurface,
                                    maxLines=1,overflow=TextOverflow.Ellipsis)
                                hierarchy.actions.newTab?.let {newTab->
                                    SessionAddButton(target,enabled || !active) {newTab(target)}
                                }
                            }
                        }
                        if(actions.isEmpty()) header()
                        else SwitcherSwipeRow(revealedTab==key,{revealTab(key,it)},actions,enabled=true,
                            actionHeight=sidebarActionSize,transparentAtRest=true,sidebarActions=true,content=header)
                    },currentTabs={tabs->tabRows(tabs.takeIf {searching})})
                }
            }
        }
        if(hierarchy!=null) SidebarNavigationFilters(query,{navigation.query=it},{searchFocused=it},
            hierarchy.hosts,shownHosts,hostFilter,filterHaze,hostFilterMenuOpen,
            {hostFilterMenuOpen=it},
            offlineHosts=hierarchy.offlineHosts,onFilter={navigation.mode=it},onToggleHost={id->
                val next=if(id in shownHosts) shownHosts-id else shownHosts+id
                navigation.hosts=next
                navigation.mode=if(next.size==hostIds.size) SidebarHostFilter.ALL else SidebarHostFilter.CUSTOM
            },modifier=Modifier.zIndex(1f).onSizeChanged {filterBarHeight=it.height}
                .padding(horizontal=8.dp).padding(top=4.dp,bottom=2.dp)
                .then(when {
                    filterGlassBackdrop!=null -> Modifier.drawBackdrop(
                        backdrop=filterGlassBackdrop,shape={CircleShape},
                        effects={
                            blur((if(darkRail) 8.dp else 7.dp).toPx())
                            lens(10.dp.toPx(),17.dp.toPx())
                        },
                        highlight=if(darkRail) {{Highlight.Default.copy(width=.65.dp,alpha=.58f)}} else null,
                        shadow={Shadow(radius=5.dp,color=Color.Black.copy(alpha=if(darkRail) .25f else .14f))},
                        onDrawSurface={
                            val tint=if(darkRail) glassTint else lerp(scheme.surface,Color.White,.75f)
                            drawRect(tint.copy(alpha=if(darkRail) .55f else .50f))
                        },
                    )
                    LocalThemeTransition.current -> Modifier.background(scheme.surface,CircleShape)
                    darkRail -> Modifier.paneFrost(sidebarListHaze,CircleShape,tint=glassTint,
                        opacity=.55f,blur=12.dp,refraction=5.dp,performanceMode=HazePerformanceMode.Performance)
                    else -> Modifier.paneFrost(sidebarListHaze,CircleShape,blur=18.dp,opacity=.56f,refraction=18.dp,
                        tint=lerp(scheme.surface,Color.White,.5f),lightOutline=true)
                })
                .pointerInput(Unit) {detectTapGestures(onTap={})})
        if(!(searchFocused && WindowInsets.ime.getBottom(density)>0)) {
            val switchButton: (@Composable ()->Unit)?=onSwitchWorkspace?.let {switch->
                {ChromeButton(ChromeIcon.LAST_WORKSPACE,"Switch to previous tab or session",enabled=enabled,onClick=switch)}
            }
            if(!titles) switchButton?.invoke()
            HorizontalDivider(Modifier.padding(horizontal=9.dp,vertical=4.dp),thickness=.5.dp,color=divider)
            val towardTerminal=if(atLeftEdge) -90f else 90f
            val toggleWidth=36.dp
            val toggleInset=(tabRailWidth(TabRailStyle.ICONS)-toggleWidth)/2
            val toggle: @Composable ()->Unit={
                ChromeButton(ChromeIcon.CHEVRON,if(drawerWidth!=null) "Close sidebar" else if(titles) "Show icons only" else "Show tab titles",
                    modifier=Modifier.size(toggleWidth)
                        .graphicsLayer {rotationZ=if(titles) -towardTerminal else towardTerminal}) {
                    onStyle(if(titles) TabRailStyle.ICONS else TabRailStyle.TITLES)
                }
            }
            if(!titles) Box(Modifier.padding(bottom=4.dp)) {actions()}
            val actionsInset=if(titles) 6.dp else 0.dp
            val footerWidth=toggleInset+actionsInset+toggleWidth+activityButtonDiameter+
                (if(onOpenPanes!=null) 84.dp else 116.dp)
            val inlineSwitch=titles && switchButton!=null && (drawerWidth ?: width)>=footerWidth
            Column(Modifier.fillMaxWidth()
                .padding(start=if(atStart) toggleInset else actionsInset,end=if(atStart) actionsInset else toggleInset),
                horizontalAlignment=if(atStart) Alignment.Start else Alignment.End) {
                if(titles && !inlineSwitch) switchButton?.invoke()
                Row(Modifier.fillMaxWidth().height(activityButtonDiameter),
                    horizontalArrangement=if(atStart) Arrangement.Start else Arrangement.End,
                    verticalAlignment=Alignment.CenterVertically) {
                    if(atStart) toggle()
                    if(inlineSwitch && atStart) switchButton?.invoke()
                    if(titles) Box(Modifier.weight(1f),contentAlignment=if(atStart) Alignment.CenterEnd else Alignment.CenterStart) {
                        actions()
                    }
                    if(inlineSwitch && !atStart) switchButton?.invoke()
                    if(!atStart) toggle()
                }
            }
        }
    }
    if(underStatusBar && statusBarInset>0.dp) {
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .windowInsetsTopHeight(statusBarInsets).then(statusBarChrome))
    }
    if(allowResize) {
        val density=LocalDensity.current
        val resize=rememberDraggableState {delta->
            val adjustment=with(density) {delta.toDp()}*(if(atLeftEdge) 1f else -1f)
            dragWidth=((dragWidth ?: width)+adjustment).coerceIn(minWidth,maxWidth)
        }
        Box(Modifier.align(if(atStart) Alignment.CenterEnd else Alignment.CenterStart)
            .size(20.dp,72.dp).semantics {
                contentDescription="Resize sidebar"
                progressBarRangeInfo=ProgressBarRangeInfo((dragWidth ?: preferredWidth).value,minWidth.value..maxWidth.value)
                setProgress {
                    onWideWidth(it.coerceIn(minWidth.value,maxWidth.value).roundToInt())
                    true
                }
            }.draggable(resize,Orientation.Horizontal,
                onDragStarted={dragWidth=width},
                onDragStopped={dragWidth?.let {onWideWidth(it.value.roundToInt())};dragWidth=null}),
            contentAlignment=if(atStart) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.size(4.dp,34.dp)
                .background(if(dragWidth!=null) scheme.primary else scheme.onSurface.copy(alpha=.68f),CircleShape))
        }
    }
    }

}
