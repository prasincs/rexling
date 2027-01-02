package dev.shulhi.rex

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class ActivityCommandKind(val label: String,val icon: ChromeIcon) {
    RIGHT("Split right",ChromeIcon.SPLIT_RIGHT), BELOW("Split below",ChromeIcon.SPLIT_BELOW),
    LEFT("Split left",ChromeIcon.SPLIT_LEFT), ABOVE("Split above",ChromeIcon.SPLIT_ABOVE),
    RENAME("Rename pane",ChromeIcon.EDIT), FLOAT("Float pane",ChromeIcon.FLOAT), CLOSE("Close pane",ChromeIcon.CLOSE)
}
internal data class ActivityCommand(val target: ActivityTarget,val kind: ActivityCommandKind,val request: Long)

@Composable internal fun ExpressiveActivityList(sources: List<ActivitySource>,query: String,
    onSelect: (ActivityTarget)->Unit,onAction: (ActivityTarget,ActivityCommandKind)->Unit,
    onSeen: (ActivityTarget)->Unit={},onRefresh: ()->Unit={},selected: (ActivityTarget)->Boolean={false},floating: (ActivityTarget)->Boolean={false},
    statuses: Set<ActivityFilter>,contentPadding: PaddingValues=PaddingValues(horizontal=12.dp,vertical=8.dp)) {
    val colors=MaterialTheme.colorScheme
    var revealed by remember {mutableStateOf<ActivityTarget?>(null)}
    val catalog = remember(sources) {
        ActivityFilter.entries.filter { it != ActivityFilter.ALL }.associateWith { group ->
            sources.flatMap { source ->
                ActivityCatalog.records(source, group).map { ActivityTarget(source.server, it) to source }
            }
        }
    }
    val groups = remember(catalog, query, statuses) {
        val selectedGroups = if (statuses.isEmpty()) catalog else catalog.filterKeys { it in statuses }
        if (query.isEmpty()) selectedGroups else selectedGroups.mapValues { (_, rows) ->
            rows.filter { (target, _) ->
                val record = target.record
                target.server.label.contains(query, ignoreCase = true) ||
                    record.sessionLabel.contains(query, ignoreCase = true) ||
                    record.label.contains(query, ignoreCase = true) ||
                    record.message.contains(query, ignoreCase = true)
            }
        }
    }
    SidebarList(Modifier.fillMaxSize().semantics {customActions=listOf(CustomAccessibilityAction("Refresh activity"){onRefresh();true})},contentPadding=contentPadding) {
        val affected=sources.filter {it.partial || it.error.isNotBlank()}
        if(affected.isNotEmpty()) item(key="host-status") {
            Row(Modifier.fillMaxWidth().padding(bottom=8.dp)
                .background(colors.surfaceVariant,RoundedCornerShape(20.dp)).padding(start=14.dp,end=6.dp,top=8.dp,bottom=8.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                ChromeSymbol(ChromeIcon.UNPLUG,color=colors.onSurfaceVariant)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    affected.groupBy {it.error.ifBlank {"Activity partially refreshed"}}.forEach { (message,hosts)->
                        val offline=message=="Connection interrupted" && hosts.all {!it.connected}
                        Text(if(offline) (if(hosts.size==1) "1 host offline" else "${hosts.size} hosts offline") else message,
                            style=ExpressiveType.selected,color=colors.onSurface)
                        Text(hosts.joinToString(" · ") {it.server.label},style=ExpressiveType.detail,color=colors.onSurfaceVariant)
                    }
                }
                ChromeButton(ChromeIcon.REFRESH,"Refresh activity",onClick=onRefresh)
            }
        }
        if(groups.values.all {it.isEmpty()}) item {
            Text(if(query.isNotEmpty() || statuses.isNotEmpty()) "Nothing matches." else if(sources.any {it.loading}) "Checking activity…" else "No activity to show",
                Modifier.padding(12.dp),style=ExpressiveType.row)
        }
        for((group,records) in groups) {
            if(records.isEmpty()) continue
            item {Row(Modifier.fillMaxWidth().heightIn(min=36.dp).padding(start=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(group.label,Modifier.weight(1f),style=ExpressiveType.group,color=colors.onSurfaceVariant)
            }}
            items(records,key={it.first.server.id+":"+it.first.record.key}) {(target,source)->
                val record=target.record
                val unread=record.notifiable && record.key !in source.seen
                val attention=group==ActivityFilter.ATTENTION
                val actions=ActivityCommandKind.entries.filterNot {it==ActivityCommandKind.LEFT || it==ActivityCommandKind.ABOVE}.map {kind->
                    val alternate=when(kind) {
                        ActivityCommandKind.RIGHT->SplitOption(PaneSplit.LEFT){onAction(target,ActivityCommandKind.LEFT)}
                        ActivityCommandKind.BELOW->SplitOption(PaneSplit.ABOVE){onAction(target,ActivityCommandKind.ABOVE)}
                        else->null
                    }
                    SwitcherRowAction(if(kind==ActivityCommandKind.FLOAT && floating(target)) "Dock pane" else kind.label,
                        kind.icon,enabled=source.connected,alternate=alternate,destructive=kind==ActivityCommandKind.CLOSE){onAction(target,kind)}
                }
                WorkspaceMenuRow(record.label,selected(target),revealed==target,{revealed=if(it) target else null},
                    {onSelect(target)},actions,icon={bg->
                        Box(Modifier.semantics {if(unread) stateDescription="Unread activity"}) {
                            FannedPrograms(listOf(record.program),0,bg,group==ActivityFilter.WORKING,selected(target),useProgramColors=true,iconSize=16.dp,tileSize=32.dp)
                            if(unread) ExpressiveUnreadDot("Activity unread dot ${record.key}")
                        }
                    },enabled=source.connected,disabledAlpha=.76f,options=if(source.connected && unread) listOf(
                        CustomAccessibilityAction("Mark seen"){onSeen(target);true}) else emptyList(),subtitle=if(attention) record.message.takeIf {record.kind=="question" && it.isNotBlank()} ?: "Waiting for you"
                        else record.sessionLabel+" · "+source.server.label) {
                    if(attention && source.connected) Text("Reply",Modifier.background(colors.secondaryContainer,CircleShape).padding(horizontal=10.dp,vertical=4.dp),
                        color=colors.onSecondaryContainer,style=ExpressiveType.detail)
                    if(source.connected && unread)
                        ChromeButton(ChromeIcon.CHECK,"Mark ${record.label} seen") {onSeen(target)}
                }
            }
        }
    }
}
