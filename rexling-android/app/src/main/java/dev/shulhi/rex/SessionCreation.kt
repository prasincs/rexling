package dev.shulhi.rex

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

@Composable internal fun NewSessionSheet(serverLabel: String,enabled: Boolean,onCreate: (String)->Boolean,
    onDismiss: ()->Unit,onCreated: ()->Unit,hazeState: HazeState?,connectionStatus: String?=null) {
    var name by rememberSaveable {mutableStateOf("")}
    SettingsDrawer("New session","Cancel new session",onDismiss,hazeState,subtitle=serverLabel) {
        Column(Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(rememberScrollState())
                .padding(horizontal=16.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(connectionStatus!=null) {
                Text(connectionStatus,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),singleLine=true,
                textStyle=SettingsType.row,label={Text("Name (optional)",style=SettingsType.detail)},
                supportingText={Text("Leave blank for a name from Rex.",style=SettingsType.detail)})
            DrawerActionRow("Create",enabled,onDismiss,{if(onCreate(name)) onCreated()})
        }
    }
}

@Composable internal fun EmptySessionContent(serverLabel: String,enabled: Boolean,onNew: ()->Unit,modifier: Modifier=Modifier) {
    Column(modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(10.dp,Alignment.CenterVertically),horizontalAlignment=Alignment.CenterHorizontally) {
        Text("No sessions yet",style=SettingsType.title)
        Text("Start a session on $serverLabel.",style=SettingsType.body,color=MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick=onNew,enabled=enabled) {
            ChromeSymbol(ChromeIcon.ADD,Modifier.size(17.dp));Spacer(Modifier.width(6.dp))
            Text("New session",style=SettingsType.row)
        }
    }
}
