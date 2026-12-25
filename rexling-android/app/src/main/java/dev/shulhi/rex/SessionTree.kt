package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val sidebarHostGlyphOffset=(-2).dp

internal data class SessionTreeActions(
    val refreshTabs: (SessionTarget)->Unit,
    val openTab: (SessionTarget,SessionTab)->Unit,
    val newTab: ((SessionTarget)->Unit)?=null,
    val newSession: ((ServerProfile)->Unit)?=null,
    val tabActions: (SidebarTabTarget)->List<SwitcherRowAction> = {emptyList()},
    val moveTab: ((SidebarTabTarget,String?)->Boolean)?=null,
    val renameSession: ((SessionTarget)->Unit)?=null,
    val closeSession: ((SessionTarget)->Unit)?=null,
)

internal fun sidebarTabKey(target: SessionTarget,tab: SessionTab)="tab:${target.key}:${tab.id}"

internal fun LazyListScope.sessionTree(
    groups: List<SessionGroup>,current: String,collapsed: List<String>,actions: SessionTreeActions,
    activity: Map<ServerProfile,Map<Pair<String,String>,SidebarTabActivity>>,animateWorking: Boolean,
    onlineHosts: Set<String>,offlineHosts: Set<String>,revealedTab: String?,onTabReveal: (String,Boolean)->Unit,
    drag: TabDrag,tabPlacement: LazyItemScope.(String)->Modifier,canReorder: Boolean,
    sessionRow: @Composable (SessionTarget)->Unit,currentTabs: LazyListScope.(List<SessionTab>?)->Unit,
) {
    groups.forEach {group->
        item(key="server:${group.server.id}") {
            Row(
                Modifier.fillMaxWidth().padding(start = sidebarLeadingInset, end = sidebarActionEndInset, top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(sidebarActionSpacing),
            ) {
                val ink = MaterialTheme.colorScheme.onSurfaceVariant
                ServerGlyph(group.server.icon, Modifier.offset(x=sidebarHostGlyphOffset).size(sidebarHostIconSize), ink,
                    offline=group.server.id in offlineHosts)
                Column(Modifier.weight(1f)) {
                    Text(group.server.label, style = SettingsType.section,
                        color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (group.sessions.isEmpty()) {
                        Text(if (group.server.id in onlineHosts) "No sessions" else "Offline",
                            style = SettingsType.detail, color = ink)
                    }
                }
                actions.newSession?.let { create ->
                    ChromeButton(ChromeIcon.NEW_SESSION, "New session on ${group.server.label}",
                        modifier = Modifier.size(sidebarActionSize)) { create(group.server) }
                }
            }
        }
        group.sessions.forEach {target->
            item(key="session:${target.key}") {sessionRow(target)}
            if(target.key !in collapsed) {
                if(target.key==current) currentTabs(target.tabItems)
                else {
                    val original=target.tabItems
                    val tabs=original?.let {items->
                        if(items.any {sidebarTabKey(target,it)==drag.id}) {
                            val byKey=items.associateBy {sidebarTabKey(target,it)}
                            drag.order.mapNotNull(byKey::get)
                        } else items
                    }
                    if(tabs.isNullOrEmpty()) item(key="empty-tabs:${target.key}") {
                        if(tabs==null) TextButton(onClick={actions.refreshTabs(target)},modifier=Modifier.padding(start=sidebarLeadingInset)) {
                            Text("Load tabs",style=SettingsType.paneDetail)
                        }
                        else Text("No tabs yet",Modifier.padding(start=sidebarLeadingInset,top=6.dp,bottom=6.dp),
                            style=SettingsType.paneDetail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else itemsIndexed(tabs,key={_,tab->sidebarTabKey(target,tab)}) {index,tab->
                        val status=activity[target.server]?.get(target.session.id to tab.id)
                        val key=sidebarTabKey(target,tab)
                        val destination=SidebarTabTarget(target,tab)
                        val move=actions.moveTab
                        val reorder=if(canReorder && move!=null) buildList {
                            val ids=original.orEmpty().map {it.id}
                            val i=ids.indexOf(tab.id)
                            fun moveBy(delta: Int): Boolean {
                                val to=i+delta
                                if(to !in ids.indices) return false
                                val order=ids.toMutableList().apply {removeAt(i);add(to,tab.id)}
                                return move(destination,order.getOrNull(to+1))
                            }
                            if(i>0) add(CustomAccessibilityAction("Move up") {moveBy(-1)})
                            if(i<ids.lastIndex) add(CustomAccessibilityAction("Move down") {moveBy(1)})
                        } else emptyList()
                        RemoteSessionTabRow(tab,index,tabs.size,status,animateWorking,
                            actions.tabActions(destination),reorder,revealedTab==key,tabPlacement(key),
                            {onTabReveal(key,it)}) {actions.openTab(target,tab)}
                    }
                }
            }
        }
    }
}

@Composable internal fun SessionExpandButton(target: SessionTarget,expanded: Boolean,onToggle: ()->Unit) {
    val name=target.session.label
    Box(Modifier.size(sidebarActionSize).clip(RoundedCornerShape(12.dp))
        .clickable(role=Role.Button,onClick=onToggle)
        .semantics {
            contentDescription=if(expanded) "Collapse tabs for $name" else "Expand tabs for $name"
            stateDescription=if(expanded) "Expanded" else "Collapsed"
        },contentAlignment=Alignment.Center) {
        ChromeSymbol(ChromeIcon.CHEVRON,Modifier
            .offset(x=(sidebarActionSize-sidebarHostIconSize)/2+sidebarHostGlyphOffset)
            .graphicsLayer {rotationZ=if(expanded) 0f else -90f},
            MaterialTheme.colorScheme.onSurface.copy(alpha=.85f))
    }
}

@Composable internal fun SessionAddButton(target: SessionTarget,enabled: Boolean,onAdd: ()->Unit) {
    ChromeButton(ChromeIcon.ADD_CIRCLE,"New tab in ${target.session.label}",enabled=enabled,
        modifier=Modifier.size(sidebarActionSize),onClick=onAdd)
}

internal val sidebarSessionCardRadius=12.dp

internal fun sessionTabShape(index: Int,count: Int): RoundedCornerShape {
    val top=if(index==0) sidebarSessionCardRadius else 0.dp
    val bottom=if(index==count-1) sidebarSessionCardRadius else 0.dp
    return RoundedCornerShape(topStart=top,topEnd=top,bottomStart=bottom,bottomEnd=bottom)
}

@Composable internal fun sessionTabBackgroundColor(): Color {
    val scheme=MaterialTheme.colorScheme
    return if(scheme.surface.luminance()<.45f) {
        lerp(scheme.surface,scheme.onSurface,.10f).copy(alpha=1f)
    } else {
        scheme.switcherSearchTint.compositeOver(scheme.surface)
    }
}

@Composable internal fun Modifier.sessionTabBackground(shape: RoundedCornerShape): Modifier =
    padding(start=sidebarTabRowInset,end=sidebarTabTrailingInset).background(sessionTabBackgroundColor(),shape)

@Composable internal fun SessionTabTitle(title: String,directory: String,color: Color,modifier: Modifier=Modifier) {
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    Text(buildAnnotatedString {
        append(title)
        if(directory.isNotBlank()) withStyle(SpanStyle(color=muted,fontSize=SettingsType.detail.fontSize)) {
            append("  ");append(directory)
        }
    },modifier,style=SettingsType.row,color=color,maxLines=1,overflow=TextOverflow.Ellipsis)
}

@Composable internal fun SidebarTabIcon(id: String,programs: List<ProgramIdentity>,focus: Int,unread: Int,background: Color,
    frontOutline: Color?=null,alignStart: Boolean=false) {
    Box(Modifier.semantics {testTag="Tab program icon $id"},contentAlignment=Alignment.Center) {
        ProgramStack(programs.map {if(it.pending) ProgramIdentity.Terminal else it},focus,fixedSlot=!alignStart,
            frontOutline=frontOutline,leadingSlotWidth=sidebarIconWidth.takeIf {alignStart},
            unreadTag="Tab unread dot $id".takeIf {unread>0},unreadOutline=background)
    }
}

@Composable private fun RemoteSessionTabRow(tab: SessionTab,index: Int,count: Int,status: SidebarTabActivity?,
    animateWorking: Boolean,actions: List<SwitcherRowAction>,reorder: List<CustomAccessibilityAction>,revealed: Boolean,
    modifier: Modifier,onReveal: (Boolean)->Unit,onClick: ()->Unit) {
    val scheme=MaterialTheme.colorScheme
    val title=tab.displayTitle(index+1)
    val unread=status?.unread ?: 0
    val busy=status?.working==true
    val progress=status?.progress
    val breathe=busy && animateWorking && progress?.percent==null
    val phase=rememberWorkingPhase(breathe)
    val indicator=terminalProgressColor(progress)
    val shape=sessionTabShape(index,count)
    SwitcherSwipeRow(revealed,onReveal,actions,enabled=actions.isNotEmpty(),
        modifier=modifier.sessionTabBackground(shape),shape=shape,actionHeight=34.dp,transparentAtRest=true,sidebarActions=true) {
        Row(Modifier.fillMaxWidth().clickable(interactionSource=null,indication=null,
            enabled=tab.block.isNotBlank() || revealed,role=Role.Tab,
            onClick={if(revealed) onReveal(false) else onClick()})
            .heightIn(min=38.dp)
            .drawBehind {
                if(busy) {
                    val bounds=tabMarkerBounds(size,layoutDirection,vertical=true,leading=groupedSidebarMarkerInset)
                    val brightness=if(breathe) workingBarBrightness(phase.value) else 1f
                    drawTabMarker(indicator,bounds.topLeft,bounds.size,progress?.percent,brightness,vertical=true,rimFrame=null)
                }
            }
            .semantics {
                contentDescription="Tab $title, ${tab.program.label}"+(progress?.let {", ${it.description}"} ?: if(busy) ", working" else "")
                if(unread>0) stateDescription="$unread new activity items"
                customActions=reorder+actions.filter {it.enabled}.map {action->CustomAccessibilityAction(action.label) {
                    onReveal(false);action.run();true
                }}
            }
            .padding(start=sidebarLeadingInset-sidebarTabRowInset,end=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(sidebarTitleGap)) {
            SidebarTabIcon(tab.id,listOf(tab.program),0,unread,scheme.surface,alignStart=true)
            SessionTabTitle(title,tab.directory,scheme.onSurface,Modifier.weight(1f))
        }
    }
}
