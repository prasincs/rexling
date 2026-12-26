package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState

internal data class TerminalDrawerAction(
    val label: String,
    val icon: ChromeIcon,
    val enabled: Boolean = true,
    val opensDrawer: Boolean = false,
    val destructive: Boolean = false,
    val onlineHostCount: Int? = null,
    val run: () -> Unit,
)

@Composable internal fun TerminalActionsDrawer(
    title: String,
    subtitle: String,
    buttons: List<TerminalDrawerAction>,
    sessionActions: List<TerminalDrawerAction>,
    onDismiss: () -> Unit,
    hazeState: HazeState? = null,
    showProgramResume: Boolean = false,
    programResume: ProgramResumeStatus? = null,
) {
    SettingsDrawer(title, "Close terminal menu", onDismiss, hazeState, subtitle = subtitle.ifBlank { null }) {
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TerminalActionButtons(buttons, onRunAction = onDismiss)
            if (showProgramResume) SettingsCard { ProgramResumeRow(programResume) }
            TerminalActionRows(sessionActions, onRunAction = onDismiss)
        }
    }
}

@Composable internal fun TerminalActionButtons(
    actions: List<TerminalDrawerAction>,
    onRunAction: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val buttonColor = colors.surfaceVariant.copy(alpha = .45f).compositeOver(colors.surface)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (action in actions) {
            val tint = if (action.enabled) colors.onSurface else colors.onSurface.copy(alpha = .38f)
            Column(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                    .clip(shape).background(buttonColor)
                    .clickable(enabled = action.enabled, role = Role.Button) {
                        if (!action.opensDrawer) onRunAction()
                        action.run()
                    }
                    .semantics {
                        action.onlineHostCount?.let { count ->
                            stateDescription = if (count == 1) "1 online host" else "$count online hosts"
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Box(Modifier.size(20.dp)) {
                    ChromeSymbol(action.icon, Modifier.size(20.dp), tint)
                    action.onlineHostCount?.let { count ->
                        val diameter = with(LocalDensity.current) { (if (count > 99) 20.sp else 14.5.sp).toDp() }
                        Box(
                            Modifier.align(Alignment.Center).offset(x = 12.dp, y = (-6).dp)
                                .wrapContentSize(Alignment.Center, unbounded = true).size(diameter)
                                .background(if (count > 0) colors.primary else colors.surfaceVariant, CircleShape)
                                .border(1.dp, if (count > 0) colors.surface else colors.outline, CircleShape)
                                .clearAndSetSemantics {},
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(if (count > 99) "99+" else count.toString(),
                                style = SettingsType.detail.copy(fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold),
                                color = if (count > 0) colors.onPrimary else colors.onSurfaceVariant,
                                maxLines = 1)
                        }
                    }
                }
                Text(action.label, style = SettingsType.row, color = tint, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable internal fun TerminalActionRows(
    actions: List<TerminalDrawerAction>,
    onRunAction: () -> Unit,
) {
    SettingsCard {
        Column(Modifier.fillMaxWidth()) {
            actions.forEachIndexed { index, action ->
                if (index > 0) SettingsDivider()
                TerminalDrawerRow(action) {
                    if (!action.opensDrawer) onRunAction()
                    action.run()
                }
            }
        }
    }
}

@Composable private fun ProgramResumeRow(status: ProgramResumeStatus?) {
    val colors = MaterialTheme.colorScheme
    val text = when (status?.state) {
        "ready" -> "Ready to resume"
        "blocked" -> "Can’t resume"
        "none" -> "No resume record"
        "notSelected" -> "No program selected to resume"
        "unavailable" -> "Status unavailable"
        else -> "Checking…"
    }
    val reason = if (status?.state == "blocked") when (status.reason) {
        "no_rule" -> "No matching resume rule"
        "dir_not_allowed" -> "Working directory is outside the rule"
        "flag_not_listed" -> "A launch flag is outside the rule"
        "flag_value", "flags_differ" -> "Launch flags don’t match the rule"
        "program_differs" -> "The resume command names a different program"
        "wrapped" -> "The program runs inside a wrapper"
        "launch_unreadable" -> "Rex couldn’t read the launch arguments"
        "config_incomplete" -> "Rex couldn’t load its configuration"
        else -> "Rex didn’t trust the resume command"
    } else null
    val detail = listOfNotNull(status?.program?.takeIf { it.isNotBlank() }, text, reason).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val ready = status?.state == "ready"
        ChromeSymbol(if (ready) ChromeIcon.CHECK else ChromeIcon.REFRESH, Modifier.size(20.dp),
            if (ready) colors.primary else colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text("Program resume", style = SettingsType.row)
            Text(detail, style = SettingsType.detail, color = colors.onSurfaceVariant)
        }
    }
}

@Composable private fun TerminalDrawerRow(action: TerminalDrawerAction, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        !action.enabled -> colors.onSurface.copy(alpha = .38f)
        action.destructive -> colors.error
        else -> colors.onSurface
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = action.enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ChromeSymbol(action.icon, Modifier.size(20.dp), if (action.destructive || !action.enabled) tint else colors.onSurfaceVariant)
        Text(action.label, Modifier.weight(1f), style = SettingsType.row, color = tint)
        if (action.opensDrawer) ChromeSymbol(ChromeIcon.CHEVRON, Modifier.size(16.dp).rotate(-90f), colors.onSurfaceVariant)
    }
}
