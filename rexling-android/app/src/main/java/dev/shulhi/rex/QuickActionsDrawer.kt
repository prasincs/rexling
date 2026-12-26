package dev.shulhi.rex

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

@Composable internal fun QuickActionsDrawer(
    canPaste: Boolean, canAttach: Boolean, canCopy: Boolean, hazeState: HazeState?,
    onPaste: () -> Unit, onPhoto: () -> Unit, onFile: () -> Unit, onCopy: () -> Unit, onClose: () -> Unit,
    onRunAction: () -> Unit = onClose, paneActions: List<TerminalDrawerAction> = emptyList(),
) {
    val context=LocalContext.current
    val clipboard=remember(context) {context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager}
    val focused=LocalWindowInfo.current.isWindowFocused
    var description by remember(clipboard) {mutableStateOf(clipboard.primaryClipDescription)}
    DisposableEffect(clipboard,focused) {
        if(focused) description=clipboard.primaryClipDescription
        val listener=ClipboardManager.OnPrimaryClipChangedListener {description=clipboard.primaryClipDescription}
        clipboard.addPrimaryClipChangedListener(listener)
        onDispose {clipboard.removePrimaryClipChangedListener(listener)}
    }
    val pasteLabel=when {
        description?.hasMimeType("image/*")==true -> "Paste image"
        description?.hasMimeType("text/*")==true -> "Paste text"
        else -> "Paste"
    }
    val clipboardActions=listOf(
        TerminalDrawerAction(pasteLabel,ChromeIcon.PASTE,enabled=canPaste && description!=null,run=onPaste),
        TerminalDrawerAction("Choose photo",ChromeIcon.IMAGE,enabled=canAttach,run=onPhoto),
        TerminalDrawerAction("Attach file",ChromeIcon.FILE,enabled=canAttach,run=onFile),
        TerminalDrawerAction("Copy viewport",ChromeIcon.COPY,enabled=canCopy,run=onCopy),
    )
    SettingsDrawer("Quick actions","Close quick actions",onClose,hazeState) {
        Column(
            Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal=16.dp).padding(bottom=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp),
        ) {
            TerminalActionButtons(clipboardActions,onRunAction)
            if(paneActions.isNotEmpty()) TerminalActionRows(paneActions,onRunAction)
        }
    }
}
