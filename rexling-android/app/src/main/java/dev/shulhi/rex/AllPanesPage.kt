package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal val ColorScheme.switcherSearchTint: Color
    get() = surfaceVariant.copy(alpha = .45f)

@Composable internal fun SwitcherSearchField(
    query: String, onQuery: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions=KeyboardOptions.Default,keyboardActions: KeyboardActions=KeyboardActions.Default,
    containerColor: Color?=null,trailing: (@Composable ()->Unit)?=null,
) {
    val colors = MaterialTheme.colorScheme
    val searchStyle = SettingsType.paneTitle.copy(fontWeight = FontWeight.Normal)
    BasicTextField(
        query, onQuery,
        modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp))
            .background(containerColor ?: colors.switcherSearchTint).padding(horizontal = 12.dp, vertical = 10.dp),
        textStyle = searchStyle.copy(color = colors.onSurface),
        singleLine = true,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { field ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChromeSymbol(ChromeIcon.SEARCH, Modifier.size(17.dp), colors.onSurfaceVariant)
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(placeholder, style = searchStyle, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
                trailing?.invoke()
            }
        },
    )
}

@Composable internal fun AllPanesDrawer(
    sources: List<PaneCatalogSource>,currentServer: String,currentSession: String,currentBlock: String,
    onBack: () -> Unit,onRefresh: () -> Unit,hazeState: dev.chrisbanes.haze.HazeState?=null,
    onOpen: (PaneCatalogTarget) -> Boolean,
) {
    SettingsDrawer("All panes","Close all panes",onBack,hazeState,
        onBack=onBack,backDescription="Back to pane list",showClose=false) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f,fill=false)) {
            Column(Modifier.fillMaxWidth().height(minOf(540.dp,maxHeight))) {
                AllPanesPage(sources,currentServer,currentSession,currentBlock,onRefresh,onOpen)
            }
        }
    }
}

@Composable private fun AllPanesPage(
    sources: List<PaneCatalogSource>,
    currentServer: String,
    currentSession: String,
    currentBlock: String,
    onRefresh: () -> Unit,
    onOpen: (PaneCatalogTarget) -> Boolean,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var missedPane by remember { mutableStateOf(false) }
    val loading = sources.any { it.loading }
    val incomplete = sources.any { it.incomplete }
    val results = remember(sources, search) {
        sources.mapNotNull { source ->
            val matching = source.panes.filter { PaneCatalog.matches(it, search.trim()) }
            if (matching.isEmpty()) null else source.server to matching.groupBy { it.session }
        }
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            SwitcherSearchField(search, { search = it }, "Find a pane…", Modifier.weight(1f))
            ChromeButton(ChromeIcon.REFRESH, "Refresh panes", enabled = !loading && sources.isNotEmpty()) {
                missedPane = false
                onRefresh()
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp).height(2.dp))
        if (incomplete || missedPane) Text(
            if (missedPane) "That pane is unavailable. Refresh to update the list." else "Some pane details are unavailable. Refresh to try again.",
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = SettingsType.paneDetail, color = colors.onSurfaceVariant,
        )
        val fadeHeight=48.dp
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                Modifier.fillMaxSize().then(if(fadeHeight > 0.dp) Modifier.background(colors.surface)
                    else Modifier), contentPadding = PaddingValues(start=16.dp,end=16.dp,top=8.dp,bottom=8.dp+fadeHeight),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (results.isEmpty() && !loading) item {
                    Text(
                        if (sources.isEmpty()) "No servers connected" else if (search.isBlank()) "No panes available" else "No matching panes",
                        Modifier.padding(vertical = 16.dp), style = SettingsType.paneTitle, color = colors.onSurfaceVariant,
                    )
                }
                for ((server, sessions) in results) {
                    item(key = "pane-server:${server.id}") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ServerGlyph(server.icon, Modifier.size(16.dp))
                            Text(server.label, style = SettingsType.section, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    for ((session, panes) in sessions) {
                        item(key = "pane-session:${sessionKey(server.id, session.id)}") {
                            Text(session.label, Modifier.padding(start = 4.dp, top = 4.dp), style = SettingsType.paneDetail,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        items(panes, key = { "pane:${it.key}" }) { target ->
                            val current = server.id == currentServer && session.id == currentSession && target.pane.block == currentBlock
                            PaneCatalogRow(target, current) { missedPane = !onOpen(target) }
                        }
                    }
                }
            }
            if (fadeHeight > 0.dp) Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fadeHeight)
                .surfaceEdgeFade(colors.surface, atTop = false))
        }
    }
}

@Composable private fun PaneCatalogRow(target: PaneCatalogTarget, current: Boolean, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (current) colors.primaryContainer else colors.surfaceVariant.copy(alpha = .45f))
            .clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        PaneProgramTile(target.pane.program, Modifier.size(24.dp, 19.dp), large = false, rotation = 0f)
        Column(Modifier.weight(1f)) {
            Text(target.title, style = SettingsType.paneTitle, color = if (current) colors.onPrimaryContainer else colors.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (target.pane.directory.isNotBlank()) Text(
                target.pane.directory, style = SettingsType.paneDetail, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        target.activity?.let { status ->
            Text(status.label, style = SettingsType.paneDetail, color = colors.onSurfaceVariant)
        }
        if (current) ChromeSymbol(ChromeIcon.CHECK, Modifier.size(16.dp), colors.onPrimaryContainer)
    }
}
