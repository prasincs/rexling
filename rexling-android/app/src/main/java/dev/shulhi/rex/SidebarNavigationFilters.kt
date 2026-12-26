package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class SidebarHostFilter { ALL, ONLINE, CURRENT, CUSTOM }

@Stable internal class SidebarNavigationState(
    mode: SidebarHostFilter=SidebarHostFilter.ALL,hosts: List<String> = emptyList(),query: String="",
) {
    var mode by mutableStateOf(mode)
    var hosts by mutableStateOf(hosts)
    var query by mutableStateOf(query)
}

@Composable internal fun rememberSidebarNavigationState(): SidebarNavigationState = rememberSaveable(saver=listSaver(
    save={listOf(it.mode.name,it.query)+it.hosts},
    restore={SidebarNavigationState(SidebarHostFilter.valueOf(it[0]),it.drop(2),it[1])},
)) {SidebarNavigationState()}

@Composable internal fun SidebarNavigationFilters(
    query: String,onQuery: (String)->Unit,onSearchFocus: (Boolean)->Unit,
    hosts: List<ServerProfile>,shownHosts: List<String>,filter: SidebarHostFilter,
    hazeState: dev.chrisbanes.haze.HazeState,menuOpen: Boolean,onMenuOpen: (Boolean)->Unit,
    onFilter: (SidebarHostFilter)->Unit,onToggleHost: (String)->Unit,modifier: Modifier=Modifier,offlineHosts: Set<String> = emptySet(),
) {
    val scheme=MaterialTheme.colorScheme
    val menuLabel=SettingsType.row
    val focus=LocalFocusManager.current
    val filterButton: @Composable ()->Unit = {
        val filtered=filter!=SidebarHostFilter.ALL
        Box(Modifier.size(sidebarActionSize).clip(CircleShape)
            .clickable(role=Role.Button) {focus.clearFocus();onMenuOpen(true)}
            .semantics {
                contentDescription="Filter hosts"
                stateDescription=when(filter) {
                    SidebarHostFilter.ALL->"All hosts"
                    SidebarHostFilter.ONLINE->"Online hosts, ${shownHosts.size} shown"
                    SidebarHostFilter.CURRENT->"Current host"
                    SidebarHostFilter.CUSTOM->"${shownHosts.size} hosts selected"
                }
            },contentAlignment=Alignment.Center) {
            val ink=if(filtered) scheme.onPrimary else scheme.onSurfaceVariant
            Canvas(Modifier.size(22.dp)) {
                val stroke=1.35.dp.toPx()
                val radius=(size.minDimension-stroke)/2
                if(filtered) drawCircle(scheme.primary,radius)
                else drawCircle(ink,radius,style=Stroke(stroke))
                fun line(y: Float,length: Float) {
                    val halfWidth=size.width*length/2
                    val centerY=size.height*y
                    drawLine(ink,Offset(center.x-halfWidth,centerY),Offset(center.x+halfWidth,centerY),
                        strokeWidth=stroke,cap=StrokeCap.Round)
                }
                line(.35f,.50f)
                line(.50f,.33f)
                line(.65f,.17f)
            }
        }
    }
    Row(modifier.fillMaxWidth().padding(start=2.dp),
        verticalAlignment=Alignment.CenterVertically) {
        filterButton()
        SwitcherSearchField(query,onQuery,"Search",Modifier.weight(1f).onFocusChanged {onSearchFocus(it.isFocused)},
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),
            keyboardActions=KeyboardActions(onDone={focus.clearFocus()}),containerColor=Color.Transparent) {
            if(query.isNotEmpty()) ChromeButton(ChromeIcon.CLOSE,"Clear sidebar search",modifier=Modifier.size(22.dp)) {onQuery("")}
        }
    }
    if (menuOpen) SettingsDrawer("Filter hosts", "Close host filter", { onMenuOpen(false) }, hazeState) {
        val dismiss = LocalDrawerDismiss.current ?: { onMenuOpen(false) }
        Column(Modifier.weight(1f, fill = false).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("Frosted host filter")) {
            val padding = PaddingValues(horizontal = 12.dp)
            val leadingIcon = Modifier.size(18.dp)
            val presets = listOf(
                Triple(SidebarHostFilter.ALL, "All hosts", ChromeIcon.ALL_HOSTS),
                Triple(SidebarHostFilter.ONLINE, "Online hosts", ChromeIcon.ONLINE_HOSTS),
                Triple(SidebarHostFilter.CURRENT, "Current host", ChromeIcon.CURRENT_HOST),
            )
            presets.forEach { (mode, label, icon) ->
                DropdownMenuItem(
                    text = { Text(label, style = menuLabel) },
                    onClick = { onFilter(mode); dismiss() },
                    contentPadding = padding,
                    leadingIcon = { ChromeSymbol(icon, leadingIcon, scheme.onSurfaceVariant) },
                    trailingIcon = {
                        if (filter == mode) ChromeSymbol(ChromeIcon.CHECK, Modifier.size(18.dp), scheme.primary)
                    },
                    modifier = Modifier.semantics { stateDescription = if (filter == mode) "Selected" else "Not selected" },
                )
            }
            if (hosts.isNotEmpty()) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
            hosts.forEach { host ->
                val checked = host.id in shownHosts
                DropdownMenuItem(
                    text = { Text(host.label, style = menuLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { onToggleHost(host.id) },
                    contentPadding = padding,
                    leadingIcon = { ServerGlyph(host.icon, leadingIcon, offline=host.id in offlineHosts) },
                    trailingIcon = { Checkbox(checked, null, modifier = Modifier.size(20.dp)) },
                    modifier = Modifier.semantics { stateDescription = if (checked) "Selected" else "Not selected" },
                )
            }
        }
    }
}
