package dev.shulhi.rex

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun settingsGroupShape(index: Int,lastIndex: Int): RoundedCornerShape {
    val top=if(index==0) 22.dp else 7.dp
    val bottom=if(index==lastIndex) 22.dp else 7.dp
    return RoundedCornerShape(top,top,bottom,bottom)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun WorkspaceActionSheet(onDismiss: ()->Unit,content: @Composable ColumnScope.()->Unit) {
    val colors=MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest=onDismiss,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        sheetMaxWidth=560.dp,shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),containerColor=colors.surface,
        contentColor=colors.onSurface,scrimColor=Color.Black.copy(alpha=.5f),dragHandle=null) {
        Column(Modifier.fillMaxWidth().padding(horizontal=12.dp).padding(top=8.dp,bottom=12.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.align(Alignment.CenterHorizontally).size(28.dp,4.dp).background(colors.outlineVariant,CircleShape))
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
        }
    }
}

@Composable private fun MenuIcon(icon: ChromeIcon,label: String,onClick: ()->Unit) {
    FilledTonalIconButton(onClick=onClick,colors=IconButtonDefaults.filledTonalIconButtonColors(containerColor=MaterialTheme.colorScheme.surfaceVariant),
        modifier=Modifier.semantics {contentDescription=label}) { ChromeSymbol(icon,Modifier.size(20.dp)) }
}

@Composable internal fun ContextMenuHeader(title: String,detail: String,onSessions: ()->Unit,dark: Boolean,onTheme: ()->Unit,onSettings: ()->Unit) {
    Row(Modifier.padding(bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick=onSessions).padding(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,Modifier.weight(1f,fill=false),style=ExpressiveType.selected,maxLines=1,overflow=TextOverflow.Ellipsis)
                ChromeSymbol(ChromeIcon.CHEVRON_FORWARD,Modifier.size(18.dp),MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(detail,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        MenuIcon(if(dark) ChromeIcon.SUN else ChromeIcon.MOON,if(dark) "Light theme" else "Dark theme",onTheme)
        MenuIcon(ChromeIcon.SETTINGS,"Settings",onSettings)
    }
}

@Composable internal fun ContextMenuRow(actions: List<TerminalDrawerAction>,onDismiss: ()->Unit,centered: Boolean=false,
    first: Boolean=true,last: Boolean=true,trailing: @Composable ()->Unit={}) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
        actions.forEachIndexed {i,action->
            val shape=RoundedCornerShape(if(i==0 && first) 22.dp else 5.dp,if(i==actions.lastIndex && first) 22.dp else 5.dp,
                if(i==actions.lastIndex && last) 22.dp else 5.dp,if(i==0 && last) 22.dp else 5.dp)
            Row(Modifier.weight(1f).clip(shape).background(colors.surfaceVariant).clickable(enabled=action.enabled){
                if(!action.opensDrawer) onDismiss()
                action.run()
            }.heightIn(min=48.dp).padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=if(centered) Arrangement.Center else Arrangement.Start) {
                Text(action.label,if(centered) Modifier else Modifier.weight(1f),style=WorkspaceType.menu,
                    color=if(!action.enabled) colors.onSurface.copy(alpha=.38f) else if(action.destructive) colors.error else colors.onSurface)
                action.onlineHostCount?.let {Text(it.toString(),style=SettingsType.detail)}
                trailing()
            }
        }
    }
}

@Composable internal fun SessionMenu(targets: List<SessionTarget>,current: String,onBack: ()->Unit,onSelect: (SessionTarget)->Unit,
    canCreate: Boolean,onNew: ()->Unit,canEdit: Boolean,onRename: (SessionTarget)->Unit,onCloseSession: (SessionTarget)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        NavigationBackButton(onBack)
        Spacer(Modifier.width(12.dp))
        Text("Sessions",Modifier.weight(1f),style=ExpressiveType.settings)
        Button(onClick=onNew,enabled=canCreate) {Text("New session",style=WorkspaceType.menu)}
    }
    val ordered=targets.sortedBy {it.key!=current}
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
        ordered.forEachIndexed {index,target->
            val active=target.key==current
            Row(Modifier.fillMaxWidth().clip(settingsGroupShape(if(active || index==1 && ordered.first().key==current) 0 else index,
                if(active) 1 else ordered.lastIndex)).background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable {onSelect(target)}.heightIn(min=54.dp).padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(target.session.label,style=WorkspaceType.menu,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(listOfNotNull(target.server.label,target.tabItems?.firstOrNull()?.program?.label).joinToString(" · "),
                        style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(active) ChromeSymbol(ChromeIcon.CHECK,Modifier.size(18.dp))
            }
            if(active) {
                ContextMenuRow(listOf(TerminalDrawerAction("Rename",ChromeIcon.EDIT,enabled=canEdit){onRename(target)},
                    TerminalDrawerAction("Close session",ChromeIcon.CLOSE,enabled=canEdit,destructive=true){onCloseSession(target)}),{},centered=true,first=false)
                if(ordered.size>1) Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable internal fun SwapMenu(title: String,panes: List<PanePlacement>,chosen: String,enabled: Boolean,
    name: (String)->String,host: String,onCancel: ()->Unit,onSwap: (String)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text("Swap $title with",Modifier.weight(1f),style=ExpressiveType.settings,maxLines=1,overflow=TextOverflow.Ellipsis)
        FilledTonalButton(onClick=onCancel) {Text("Cancel")}
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(208.dp).clip(RoundedCornerShape(18.dp))) {
        panes.forEach {pane->
            val active=pane.id==chosen
            val colors=MaterialTheme.colorScheme
            Column(Modifier.offset(maxWidth*pane.x,maxHeight*pane.y).size(maxWidth*pane.width,maxHeight*pane.height)
                .padding(1.dp).clip(RoundedCornerShape(8.dp)).background(if(active) colors.inverseSurface else colors.surfaceVariant)
                .clickable(enabled=enabled && !active && panes.any {it.id==chosen}) {onSwap(pane.id)}.padding(4.dp),
                verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                val ink=if(active) colors.inverseOnSurface else colors.onSurface
                Text(name(pane.id),style=WorkspaceType.menu,color=ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(if(active) "This pane" else host,style=SettingsType.detail,color=ink,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}
