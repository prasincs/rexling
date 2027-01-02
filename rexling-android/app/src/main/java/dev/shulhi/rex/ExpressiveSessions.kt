package dev.shulhi.rex

import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val LocalSidebarReveal = staticCompositionLocalOf<() -> Float> { { 1f } }

internal fun Modifier.sidebarSlideOffset(fraction: () -> Float) = layout { measurable, constraints ->
    val panel = measurable.measure(constraints)
    layout(panel.width, panel.height) {
        panel.placeRelative((panel.width * fraction()).roundToInt(), 0)
    }
}

@Composable internal fun SidebarList(modifier: Modifier, contentPadding: PaddingValues, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    val reveal = LocalSidebarReveal.current
    val surface = MaterialTheme.colorScheme.surface
    LazyColumn(modifier.drawWithContent {
        drawContent()
        val progress = reveal().coerceIn(0f, 1f)
        if (progress < 1f) {
            val layout = state.layoutInfo
            val rows = layout.visibleItemsInfo
            rows.forEachIndexed { index, row ->
                val start = .65f * index / (rows.size - 1).coerceAtLeast(1)
                val alpha = ((progress - start) / .35f).coerceIn(0f, 1f)
                if (alpha < 1f) drawRect(surface, Offset(0f, (row.offset - layout.viewportStartOffset).toFloat()),
                    Size(size.width, row.size.toFloat()), alpha = 1f - alpha)
            }
        }
    }, state=state, contentPadding=contentPadding, content=content)
}

internal val ExpressiveSidebarMinWidth=224.dp

@Composable private fun FilterCheckmark(compact: Boolean=false) {
    val colors=MaterialTheme.colorScheme
    Box(Modifier.size(if(compact) 20.dp else 26.dp).background(colors.surfaceVariant,CircleShape),contentAlignment=Alignment.Center) {
        ChromeSymbol(ChromeIcon.CHECK,Modifier.size(16.dp),colors.onSurface)
    }
}

private fun filterMenuRadius(compact: Boolean) = if(compact) 18.dp else 28.dp

@Composable internal fun FilterPopup(expanded: Boolean,onDismiss: ()->Unit,compactWidth: Dp?=null,
    content: @Composable ColumnScope.()->Unit) {
    val colors=MaterialTheme.colorScheme
    DropdownMenu(expanded,onDismiss,modifier=Modifier.width(compactWidth ?: 252.dp),shape=RoundedCornerShape(filterMenuRadius(compactWidth!=null)),
        offset=DpOffset(0.dp,4.dp),
        containerColor=colors.surface,border=BorderStroke(1.dp,colors.outlineVariant)) {
        // DropdownMenu supplies 8 dp of vertical padding. Match it on both sides.
        Column(Modifier.padding(horizontal=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp),content=content)
    }
}

@Composable internal fun FilterOption(label: String,checked: Boolean,onClick: ()->Unit,compact: Boolean=false,icon: @Composable ()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=if(compact) 40.dp else 52.dp).clip(RoundedCornerShape(filterMenuRadius(compact)-8.dp))
        .selectable(selected=checked,role=Role.Checkbox,onClick=onClick).padding(horizontal=if(compact) 8.dp else 12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(if(compact) 6.dp else 10.dp)) {
        icon()
        Text(label,Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurface,style=if(compact) ExpressiveType.group else ExpressiveType.row)
        if(checked) FilterCheckmark(compact)
    }
}

private val SidebarButtonSize=Modifier.size(46.dp,44.dp)
private val SidebarGroupStart=RoundedCornerShape(22.dp,7.dp,7.dp,22.dp)
private val SidebarGroupMiddle=RoundedCornerShape(7.dp)
private val SidebarGroupEnd=RoundedCornerShape(7.dp,22.dp,22.dp,7.dp)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable private fun HostLoadingWave(description: String) {
    val stroke=with(LocalDensity.current) {Stroke(width=2.dp.toPx(),cap=StrokeCap.Round)}
    Box(Modifier.size(48.dp,12.dp),contentAlignment=Alignment.Center) {
        LinearWavyProgressIndicator(
            modifier=Modifier.fillMaxWidth().height(5.dp).semantics {contentDescription=description},
            color=MaterialTheme.colorScheme.primary,
            trackColor=MaterialTheme.colorScheme.primary.copy(alpha=.16f),
            stroke=stroke,trackStroke=stroke,gapSize=2.dp,wavelength=16.dp
        )
    }
}

@Composable private fun SidebarTabs(activity: Boolean, unread: Int, countLabel: String, badgeDiameter: Dp, onActivity: (Boolean)->Unit, bottomGap: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val selectedLabel = if (activity) "Activity" else "Sessions"
    val labelPixels = rememberTextMeasurer().measure(selectedLabel, style = ExpressiveType.selected).size.width
    val indicatorWidth = with(LocalDensity.current) { labelPixels.toDp() }
    PrimaryTabRow(selectedTabIndex = if (activity) 1 else 0, modifier = modifier,
        containerColor = colors.background, contentColor = colors.onSurface, divider = {},
        indicator = {
            TabRowDefaults.PrimaryIndicator(Modifier.tabIndicatorOffset(if (activity) 1 else 0, matchContentSize = false),
                width = indicatorWidth, color = colors.onSurface)
        }) {
        for (isActivity in listOf(false, true)) {
            val label = if (isActivity) "Activity" else "Sessions"
            val selected = activity == isActivity
            Tab(selected = selected, onClick = { onActivity(isActivity) },
                modifier = Modifier.height(48.dp + bottomGap).semantics {
                    contentDescription = label
                    if (isActivity && unread > 0) stateDescription = "Unread activity: $unread"
                }) {
                Row(Modifier.padding(bottom=bottomGap), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, style = ExpressiveType.selected, maxLines = 1,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                    if (isActivity && unread > 0) {
                        Text(countLabel, Modifier.size(badgeDiameter).background(colors.secondaryContainer, CircleShape)
                            .wrapContentSize(Alignment.Center), style = MaterialTheme.typography.labelSmall,
                            color = colors.onSecondaryContainer, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable internal fun ExpressiveSessions(targets: List<SessionTarget>,hosts: List<ServerProfile>,current: String,
    tabId: String,actions: SessionTreeActions,filters: SidebarNavigationState,activity: Boolean,unreadCount: Int,
    working: Map<ServerProfile,Map<Pair<String,String>,SidebarTabActivity>>,onActivity: (Boolean)->Unit,
    onClose: ()->Unit,onMore: ()->Unit,onNew: (ServerProfile?)->Unit,onMarkAllSeen: ()->Unit={},pinned: Boolean=false,onTogglePin: (() -> Unit)?=null,
    latestActivity: Map<String,Long> = emptyMap(),
    footerClearance: androidx.compose.ui.unit.Dp=0.dp,onHide: (() -> Unit)?=null,onKeyboard: (() -> Unit)?=null,onCompose: (() -> Unit)?=null,floatingButton: (@Composable (Modifier)->Unit)?=null,hostsLoadingTabs: Set<String> = emptySet(),
    hostsLoadingSessions: Set<String> = emptySet(),activityList: @Composable (String,PaddingValues,Set<ActivityFilter>)->Unit={_,_,_->}) {
    val colors=MaterialTheme.colorScheme
    var pickingHost by remember(activity) {mutableStateOf(false)}
    var filtering by remember {mutableStateOf(false)}
    var searching by rememberSaveable(activity) {mutableStateOf(false)}
    var query by rememberSaveable(activity) {mutableStateOf("")}
    var collapsed by rememberSaveable {mutableStateOf(listOf<String>())}
    var revealed by remember {mutableStateOf<String?>(null)}
    val selectedHosts=hosts.filter {it.id in filters.expressiveHosts}
    val host=selectedHosts.singleOrNull()
    fun back() {
        when {
            filtering -> filtering=false
            searching -> {searching=false;query=""}
            else -> onClose()
        }
    }
    val gap=if(onTogglePin!=null) 4.dp else 2.dp
    BackHandler(enabled=!pinned || filtering || searching) {back()}
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().imePadding().padding(bottom=footerClearance)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=if(pinned) 8.dp else 12.dp)) {
        val showPin=onTogglePin!=null && !searching
        val showFilter=!(pinned && searching)
        val showBack=!pinned || searching
        val filterActive=if(activity) filters.activityFilters.isNotEmpty() else selectedHosts.isNotEmpty()
        val groupWidth=46.dp*2+gap+(if(showPin) 44.dp+gap else 0.dp)+(if(showFilter) 46.dp+gap else 0.dp)
        val backWidth = if(showBack) 48.dp else 0.dp
        val tabsStart = backWidth + if(showBack) 8.dp else 0.dp
        val measure = rememberTextMeasurer()
        val density = LocalDensity.current
        val countLabel = if (unreadCount > 99) "99+" else unreadCount.toString()
        val badgeDiameter = if (unreadCount > 0) with(density) {
            val text = measure.measure(countLabel, style = MaterialTheme.typography.labelSmall).size
            maxOf(16.dp, text.height.toDp(), text.width.toDp() + 4.dp)
        } else 0.dp
        val badgeWidth = if (unreadCount > 0) badgeDiameter + 6.dp else 0.dp
        val tabsWidth = with(density) {
            val sessions = measure.measure("Sessions",style=ExpressiveType.selected).size.width.toDp()
            val activityLabel = measure.measure("Activity",style=ExpressiveType.selected).size.width.toDp()
            (maxOf(sessions, activityLabel + badgeWidth) + 24.dp) * 2
        }
        val stacked = searching || tabsStart + tabsWidth + 8.dp + groupWidth > maxWidth
        val progress by animateFloatAsState(if(stacked) 1f else 0f,MaterialTheme.motionScheme.fastSpatialSpec(),label="Sidebar tabs layout")
        val fraction = progress.coerceIn(0f,1f)
        val actionsWidth = if(pinned && !searching) androidx.compose.ui.unit.lerp(groupWidth,maxWidth,fraction) else groupWidth
        val availableWidth = maxWidth
        val tabsTop = 48.dp * fraction
        val bottomGap = 4.dp * (1f - fraction)
        Box(Modifier.fillMaxWidth().height(48.dp + tabsTop + bottomGap)) {
        SidebarTabs(activity, unreadCount, countLabel, badgeDiameter, onActivity, bottomGap, Modifier.offset(x=tabsStart*(1f-fraction),y=tabsTop)
            .width(androidx.compose.ui.unit.lerp(tabsWidth.coerceAtMost(availableWidth),availableWidth,fraction)))
        Row(Modifier.width(if(searching) (availableWidth-actionsWidth).coerceAtLeast(0.dp) else backWidth).height(48.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if(showBack) NavigationBackButton({back()})
            if(searching) {
                val focus=remember {FocusRequester()}
                BasicTextField(query,{query=it},Modifier.weight(1f).padding(horizontal=10.dp).focusRequester(focus)
                    .semantics {contentDescription="Search"},singleLine=true,textStyle=ExpressiveType.row.copy(color=colors.onSurface),
                    decorationBox={field->Box {if(query.isEmpty()) Text("Search",style=ExpressiveType.row,color=colors.onSurfaceVariant);field()}})
                LaunchedEffect(Unit) {focus.requestFocus()}
            }
        }
        Row(Modifier.align(Alignment.TopEnd).width(actionsWidth).height(48.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if(showPin && onTogglePin!=null) {
                ExpressiveIcon(ChromeIcon.PIN,if(pinned) "Unpin sidebar" else "Pin sidebar",onTogglePin,Modifier.weight(44f).height(44.dp).semantics {selected=pinned},
                    fill=if(pinned) colors.surfaceContainerHighest else colors.surfaceContainerLowest,
                    shape=SidebarGroupStart)
                Spacer(Modifier.width(gap))
            }
            if(showFilter) {
                ExpressiveIcon(ChromeIcon.FILTER,"Filter",{filtering=!filtering},Modifier.weight(46f).height(44.dp).semantics { stateDescription=if(filterActive) "Filtered" else "All" },
                    if(filterActive) colors.primary else colors.surfaceContainerLowest,
                    if(filterActive) colors.onPrimary else colors.onSurface,shape=if(showPin) SidebarGroupMiddle else SidebarGroupStart)
                Spacer(Modifier.width(gap))
            }
            ExpressiveIcon(ChromeIcon.SEARCH,"Search",{searching=!searching;query=""},Modifier.weight(46f).height(44.dp).semantics {selected=searching},
                fill=if(searching) colors.surfaceContainerHighest else colors.surfaceContainerLowest,
                shape=if(showPin || showFilter) SidebarGroupMiddle else SidebarGroupStart)
            Spacer(Modifier.width(gap))
            Box(Modifier.weight(46f)) {
                ExpressiveIcon(ChromeIcon.MORE,"More",onMore,Modifier.fillMaxWidth().height(44.dp),shape=SidebarGroupEnd)
                FilterPopup(filtering,{filtering=false}) {
                        if(activity) {
                            for(status in ActivityFilter.entries) {
                                val all=status==ActivityFilter.ALL
                                val selected=if(all) filters.activityFilters.isEmpty() else status in filters.activityFilters
                                DropdownMenuItem(text={Text(if(all) "All activity" else status.label,style=ExpressiveType.row)},
                                    modifier=Modifier.semantics { this.selected=selected; role=Role.Checkbox },
                                    trailingIcon=if(selected) ({FilterCheckmark()}) else null,
                                    onClick={
                                        filters.activityFilters=when {
                                            all -> emptySet()
                                            selected -> filters.activityFilters-status
                                            else -> filters.activityFilters+status
                                        }
                                        if(all) filtering=false
                                    })
                            }
                        } else for(h in listOf<ServerProfile?>(null)+hosts) {
                            val active=if(h==null) selectedHosts.isEmpty() else h in selectedHosts
                            FilterOption(h?.label ?: "All sessions",active,onClick={
                                    if(h==null) {
                                        filters.expressiveHosts=emptySet()
                                        filtering=false
                                    } else {
                                        filters.expressiveHosts=if(active) filters.expressiveHosts-h.id else filters.expressiveHosts+h.id
                                    }
                            }) {
                                if(h==null) ChromeSymbol(ChromeIcon.WINDOW_STACK,Modifier.size(21.dp),colors.onSurface)
                                else ServerGlyph(h.icon,Modifier.size(21.dp),colors.onSurface)
                            }
                        }
                        if(!activity) {
                            SettingsDivider()
                            for(order in SidebarSort.entries) {
                                val checked=filters.sort==order
                                DropdownMenuItem(text={Text(order.label,style=ExpressiveType.row)},
                                    modifier=Modifier.semantics {selected=checked;role=Role.RadioButton},
                                    trailingIcon=if(checked) ({FilterCheckmark()}) else null,
                                    onClick={filters.sort=order;filtering=false})
                            }
                            SettingsDivider()
                            DropdownMenuItem(text={Text("Group by host",style=ExpressiveType.row)},
                                modifier=Modifier.semantics {selected=filters.groupByHost;role=Role.Checkbox},
                                trailingIcon=if(filters.groupByHost) ({FilterCheckmark()}) else null,
                                onClick={filters.groupByHost=!filters.groupByHost;filtering=false})
                        }
                }
            }
        }
        }
        }
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart=32.dp,topEnd=32.dp)).background(colors.surface)) {
            var footerHeightPx by remember { mutableIntStateOf(0) }
            val footerHeight=with(LocalDensity.current) { footerHeightPx.toDp() }
            val footerGapAbove=8.dp
            val listPadding = PaddingValues(start=12.dp,end=12.dp,top=8.dp,
                bottom=footerHeight + footerGapAbove)
            Box(Modifier.fillMaxSize()) {
                if(activity) activityList(query,listPadding,filters.activityFilters) else {
                    val groups=remember(hosts,targets,current,query,filters.expressiveHosts) {
                        SessionCatalog.sidebarGroups(hosts,targets,current,query)
                            .filter {selectedHosts.isEmpty() || it.server.id in filters.expressiveHosts}
                    }
                    val sections=remember(groups,filters.groupByHost,filters.sort,latestActivity) {
                        SessionCatalog.sidebarSections(groups,filters.groupByHost,filters.sort,latestActivity)
                    }
                    SidebarList(Modifier.fillMaxSize(),contentPadding=listPadding) {
                        val allLoading=groups.isNotEmpty() && groups.all {it.sessions.isEmpty() && it.server.id in hostsLoadingSessions}
                        val flatLoading=!filters.groupByHost && groups.any {it.server.id in hostsLoadingSessions || it.server.id in hostsLoadingTabs}
                        if(groups.isEmpty() || (!filters.groupByHost && !flatLoading && sections.all {it.sessions.isEmpty()}))
                            item {Text("Nothing matches.",Modifier.padding(12.dp),color=colors.onSurfaceVariant,style=ExpressiveType.row)}
                        if(allLoading || flatLoading) item(key="sessions-loading") {
                            Row(Modifier.fillMaxWidth().height(48.dp),horizontalArrangement=Arrangement.Center,
                                verticalAlignment=Alignment.CenterVertically) { HostLoadingWave("Loading sessions") }
                        }
                        if(!allLoading) for(section in sections) {
                            val sectionHost=section.host
                            if(sectionHost!=null) item(key="host:${sectionHost.id}") {
                                var menu by remember { mutableStateOf(false) }
                                val create = actions.newSession
                                Box {
                                    val openMenu = if (create == null) Modifier else Modifier.combinedClickable(
                                        role = Role.Button, onClickLabel = "Host actions", onClick = { menu = true },
                                        onLongClickLabel = "Host actions", onLongClick = { menu = true })
                                    Row(Modifier.fillMaxWidth().then(openMenu).padding(start=8.dp,end=8.dp,top=7.dp),
                                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                        if(section.sessions.isEmpty() && sectionHost.id in hostsLoadingSessions) {
                                            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                                                HostLoadingWave("Loading sessions for ${sectionHost.label}")
                                            }
                                        } else {
                                            ServerGlyph(sectionHost.icon,Modifier.size(15.dp),colors.secondary)
                                            Text(sectionHost.label,Modifier.weight(1f,fill=false),color=colors.secondary,
                                                style=ExpressiveType.detail.copy(fontSize=12.sp,lineHeight=16.sp),
                                                maxLines=1,overflow=TextOverflow.Ellipsis)
                                            if(sectionHost.id in hostsLoadingTabs) HostLoadingWave("Loading tabs for ${sectionHost.label}")
                                        }
                                    }
                                    if (menu && create != null) RowOptions(true, { menu = false }, listOf(
                                        CustomAccessibilityAction("New session") { create(sectionHost); true }
                                    ))
                                }
                            }
                            for(target in section.sessions) {
                                item(key="session:${target.key}") {
                                    LaunchedEffect(target.key,target.tabItems==null) {if(target.tabItems==null) actions.refreshTabs(target)}
                                    var rowMenu by remember {mutableStateOf(false)}
                                    val options=buildList {
                                        actions.newTab?.let {add(CustomAccessibilityAction("New tab"){it(target);true})}
                                        actions.renameSession?.let {add(CustomAccessibilityAction("Rename session"){it(target);true})}
                                        actions.closeSession?.let {add(CustomAccessibilityAction("Close session"){it(target);true})}
                                    }
                                    Box {
                                    Row(Modifier.fillMaxWidth().padding(start=8.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically) {
                                        FlowRow(
                                            Modifier.weight(1f).heightIn(min=44.dp).combinedClickable(onLongClick={rowMenu=true},onClick={
                                                collapsed=if(target.key in collapsed) collapsed-target.key else collapsed+target.key
                                            }).semantics {customActions=options},
                                            horizontalArrangement=Arrangement.spacedBy(8.dp),
                                            verticalArrangement=Arrangement.Center,
                                            itemVerticalAlignment=Alignment.CenterVertically,
                                        ) {
                                            val chevron: @Composable () -> Unit = {
                                                ChromeSymbol(ChromeIcon.CHEVRON,
                                                    Modifier.size(16.dp).rotate(if(target.key in collapsed) -90f else 0f),colors.onSurfaceVariant)
                                            }
                                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                                Text(target.session.label,Modifier.weight(1f,fill=false),color=colors.onSurface,
                                                    style=ExpressiveType.group,maxLines=1,overflow=TextOverflow.Ellipsis)
                                                if(sectionHost!=null) chevron()
                                            }
                                            if(sectionHost==null) Row(verticalAlignment=Alignment.CenterVertically,
                                                horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                                                ServerGlyph(target.server.icon,Modifier.size(15.dp),colors.onSurfaceVariant)
                                                Text(target.server.label,Modifier.weight(1f,fill=false),
                                                    style=ExpressiveType.detail,color=colors.onSurfaceVariant)
                                                chevron()
                                            }
                                        }
                                        actions.newTab?.let { create ->
                                            ChromeButton(ChromeIcon.ADD, "New tab in ${target.session.label}",
                                                modifier=Modifier.size(sidebarActionSize)) { create(target) }
                                        }
                                    }
                                    if(rowMenu) RowOptions(true,{rowMenu=false},options)
                                    }
                                }
                                if(target.key !in collapsed) itemsIndexed(target.tabItems.orEmpty(),key={_,tab->sidebarTabKey(target,tab)}) {i,tab->
                                    val key=sidebarTabKey(target,tab)
                                    val active=target.key==current && tab.id==tabId
                                    val tabActivity=working[target.server]?.get(target.session.id to tab.id)
                                    WorkspaceMenuRow(tab.program.displayNameForTitle(tab.displayTitle(i+1)),active,revealed==key,{revealed=if(it) key else null},
                                        {actions.openTab(target,tab)},actions.tabActions(SidebarTabTarget(target,tab)),icon={bg->
                                            Box {
                                                FannedPrograms(List((tab.blocks?.size ?: 1).coerceIn(1,2)){tab.program},0,bg,
                                                    tabActivity?.working==true,active,useProgramColors=true,iconSize=16.dp,tileSize=32.dp)
                                                if((tabActivity?.unread ?: 0)>0) ExpressiveUnreadDot("Sidebar unread dot $key")
                                            }
                                        },options=reorderRowActions(target.tabItems.orEmpty().map {it.id},tab.id, actions.moveTab?.let {move->
                                            {_,before->move(SidebarTabTarget(target,tab),before)}
                                        }))
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).onSizeChanged {footerHeightPx=it.height}
                .navigationBarsPadding().fillMaxWidth().padding(bottom=8.dp)) {
                val pinnedControls=pinned && onHide!=null && onKeyboard!=null
                val inset=if(pinned) 4.dp else 12.dp
                val buttonSize=SidebarButtonSize
                val sessionActions: @Composable ()->Unit = {
                    if(onKeyboard!=null) ExpressiveIcon(ChromeIcon.KEYBOARD,"Show keyboard",onKeyboard,buttonSize
                        .then(if(onCompose!=null) Modifier.upwardFlick("sidebar keyboard","Compose",onCompose) else Modifier),fill=colors.surfaceVariant,shape=SidebarGroupStart)
                    val density = LocalDensity.current
                    val topInset = WindowInsets.safeDrawing.getTop(density)
                    var spaceAbove by remember { mutableStateOf(0.dp) }
                    Box(Modifier.onGloballyPositioned {
                        spaceAbove = with(density) { (it.boundsInWindow().top - topInset).toDp() }
                    }) {
                        val primaryLabel=if(activity) "Mark all seen" else "New session"
                        val primaryAction={
                            if(activity) {onMarkAllSeen()}
                            else if(host!=null || hosts.size<=1) {onNew(host ?: hosts.singleOrNull())} else pickingHost=true
                        }
                        DockPrimaryAction(if(activity) ChromeIcon.DOUBLE_CHECK else if(pickingHost) ChromeIcon.CLOSE else ChromeIcon.NEW_SESSION,
                            primaryLabel,primaryAction,modifier=buttonSize,iconSize=22.dp,joined=onKeyboard!=null)
                        if (pickingHost) {
                            Popup(AboveTriggerEnd, onDismissRequest = { pickingHost = false },
                                properties = PopupProperties(focusable = true)) {
                                Surface(Modifier.padding(bottom = 2.dp).width(196.dp),
                                    shape = RoundedCornerShape(22.dp), color = colors.surface,
                                    border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 3.dp) {
                                    Column(Modifier.heightIn(max = (spaceAbove - 2.dp).coerceAtLeast(0.dp))
                                        .verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                                        Text("New session on", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                            color = colors.onSurfaceVariant, style = ExpressiveType.detail)
                                        hosts.forEach { server ->
                                            DropdownMenuItem(text = { Text(server.label, style = ExpressiveType.row) },
                                                leadingIcon = { ServerGlyph(server.icon, Modifier.size(20.dp), colors.onSurfaceVariant) },
                                                onClick = { pickingHost = false; onNew(server) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal=inset),verticalArrangement=Arrangement.spacedBy(gap)) {
                    if(pinnedControls && floatingButton!=null) {
                        CompositionLocalProvider(LocalSidebarFloatingPanes provides true) {
                            floatingButton(Modifier.fillMaxWidth())
                        }
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        if(onHide!=null) ExpressiveIcon(ChromeIcon.SIDEBAR,"Hide sidebar",onHide,buttonSize,fill=colors.surfaceVariant,shape=CircleShape)
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement=Arrangement.spacedBy(gap)) {sessionActions()}
                    }
                }
            }
        }
    }
}

internal val PinnedSidebarGap = 4.dp

@Composable internal fun ExpressiveCatalogPanel(wide: Boolean,onDismiss: ()->Unit,pinnedWidth: androidx.compose.ui.unit.Dp=0.dp,
    slideProgress: ()->Float={1f},resizeHandle: @Composable BoxScope.()->Unit={},content: @Composable ()->Unit) {
    if(pinnedWidth==0.dp) {
        val view=LocalView.current
        LaunchedEffect(view) {
            ViewCompat.getWindowInsetsController(view)?.hide(WindowInsetsCompat.Type.ime())
        }
    }
    val slide = if(pinnedWidth==0.dp) Modifier.sidebarSlideOffset {slideProgress().coerceIn(0f,1f)-1f} else Modifier
    if (!wide) {
        Surface(Modifier.fillMaxSize().then(slide), color = MaterialTheme.colorScheme.background) { content() }
        return
    }
    Box(Modifier.fillMaxSize()) {
        if(pinnedWidth==0.dp) Spacer(Modifier.fillMaxSize().drawBehind {drawRect(androidx.compose.ui.graphics.Color.Black,alpha=.4f*slideProgress().coerceIn(0f,1f))}
            .clickable(indication=null,interactionSource=null,onClick=onDismiss))
        Surface(
            modifier = Modifier.width(if(pinnedWidth>0.dp) pinnedWidth else 440.dp).fillMaxHeight().then(slide),
            shape = if(pinnedWidth>0.dp) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp),
            color = MaterialTheme.colorScheme.background,
            content = content,
        )
        if(pinnedWidth>0.dp) {
            Box(Modifier.width(pinnedWidth+PinnedSidebarGap).fillMaxHeight(),content=resizeHandle)
        }
    }
}
