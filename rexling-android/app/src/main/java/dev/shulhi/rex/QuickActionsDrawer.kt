package dev.shulhi.rex

import androidx.compose.foundation.combinedClickable

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val wideKeyRows=listOf(
    (1..12).map { "F$it" to "f$it" },
    listOf("home" to "home","end" to "end","pgup" to "pageup","pgdn" to "pagedown","ins" to "insert","del" to "delete"),
)

@Composable internal fun QuickActionPanel(
    allowInput: Boolean, canAttach: Boolean, canCompose: Boolean, keysOpen: Boolean,
    layout: List<TerminalDrawerAction>, onCompose: ()->Unit, onPaste: ()->Unit, onPhoto: ()->Unit, onFile: ()->Unit,
    onKeys: ()->Unit, onClosePane: (()->Unit)?, onMenu: ()->Unit, onDismiss: ()->Unit, modifier: Modifier=Modifier,
    onTerminalKey: ((String)->Unit)?=null, onCloseTab: (()->Unit)?=null,
) {
    val context=LocalContext.current
    val clipboard=remember(context) {context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager}
    val focused=LocalWindowInfo.current.isWindowFocused
    var pasteAvailable by remember {mutableStateOf(false)}
    DisposableEffect(clipboard,focused) {
        val listener=ClipboardManager.OnPrimaryClipChangedListener {pasteAvailable=clipboard.hasPrimaryClip()}
        if(focused) listener.onPrimaryClipChanged()
        clipboard.addPrimaryClipChangedListener(listener)
        onDispose {clipboard.removePrimaryClipChangedListener(listener)}
    }
    val colors=MaterialTheme.colorScheme
    fun run(action: ()->Unit) {onDismiss();action()}
    val actionColors=LocalKeyboardPopupColors.current ?: colors
    val compose: @Composable (Modifier)->Unit = {size->
        QuickTile("Compose",ChromeIcon.COMPOSE,size,canCompose,actionColors.primary,
            ink=actionColors.onPrimary,showLabel=true,emphasized=true){run(onCompose)}
    }
    val attachments: @Composable RowScope.()->Unit = {
        QuickTile("Paste",ChromeIcon.PASTE,Modifier.weight(1f),allowInput && pasteAvailable,colors.surfaceContainerHighest){run(onPaste)}
        QuickTile("Photo",ChromeIcon.IMAGE,Modifier.weight(1f),allowInput && canAttach,colors.surfaceContainerHighest){run(onPhoto)}
        QuickTile("File",ChromeIcon.FILE,Modifier.weight(1f),allowInput && canAttach,colors.surfaceContainerHighest){run(onFile)}
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide=maxWidth>=600.dp
        val paneTools: @Composable ()->Unit = {
            Row(horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                layout.forEachIndexed {index,action->
                    SplitButtonAnchor(Modifier.weight(1f),action.alternate,action.enabled,keyGroupShape(index,layout.lastIndex),{run(it)}) { button, buttonShape, alt, hold ->
                        QuickTile(alt?.split?.label ?: action.label,alt?.split?.icon ?: action.icon,button,action.enabled,colors.surfaceVariant,
                            shape=buttonShape,minHeight=if(wide) 58.dp else 48.dp,onHold=hold){ if(alt!=null) alt.run() else run(action.run) }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterVertically)) {
            if(wide) {
                Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    wideKeyRows.forEachIndexed {rowIndex,keys->
                        Row(horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                            keys.forEachIndexed {index,(label,key)->
                                val shape=RoundedCornerShape(
                                    if(rowIndex==0 && index==0) 24.dp else 6.dp,
                                    if(rowIndex==0 && index==keys.lastIndex) 24.dp else 6.dp,
                                    if(rowIndex==wideKeyRows.lastIndex && index==keys.lastIndex) 24.dp else 6.dp,
                                    if(rowIndex==wideKeyRows.lastIndex && index==0) 24.dp else 6.dp)
                                QuickTile(label,null,Modifier.weight(1f),allowInput && onTerminalKey!=null,
                                    colors.surfaceVariant,showLabel=true,shape=shape,minHeight=44.dp) {onTerminalKey?.invoke(key)}
                            }
                        }
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        compose(Modifier.fillMaxWidth().heightIn(min=58.dp))
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp),content=attachments)
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        if(layout.isNotEmpty()) paneTools()
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            if(onClosePane!=null) QuickTile("Close pane",null,Modifier.weight(2f),true,colors.surfaceVariant,showLabel=true){run(onClosePane)}
                            QuickTile("Close tab",null,Modifier.weight(2f),onCloseTab!=null,colors.surfaceVariant,showLabel=true){onCloseTab?.let(::run)}
                            QuickTile("Menu",ChromeIcon.MORE,Modifier.weight(1f),true,colors.surfaceVariant){run(onMenu)}
                        }
                    }
                }
            } else {
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    compose(Modifier.weight(2f))
                    attachments()
                }
                if(layout.isNotEmpty()) paneTools()
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    QuickTile("F1–F12",null,Modifier.weight(2f),allowInput,
                        if(keysOpen) colors.surfaceContainerHighest else colors.surfaceVariant,showLabel=true){run(onKeys)}
                    if(onClosePane!=null) QuickTile("Close pane",null,Modifier.weight(2f),true,colors.surfaceVariant,showLabel=true){run(onClosePane)}
                    QuickTile("Menu",ChromeIcon.MORE,Modifier.weight(1f),true,colors.surfaceVariant){run(onMenu)}
                }
            }
        }
    }
}

private fun keyGroupShape(index: Int,lastIndex: Int): RoundedCornerShape {
    val start=if(index==0) 24.dp else 6.dp
    val end=if(index==lastIndex) 24.dp else 6.dp
    return RoundedCornerShape(start,end,end,start)
}

@Composable private fun QuickTile(label: String,icon: ChromeIcon?,modifier: Modifier,enabled: Boolean,background: Color,
    ink: Color=MaterialTheme.colorScheme.onSurface,showLabel: Boolean=false,shape: RoundedCornerShape=CircleShape,minHeight: androidx.compose.ui.unit.Dp=48.dp,emphasized: Boolean=false,onHold: (() -> Unit)?=null,onClick: ()->Unit) {
    val tint=if(enabled) ink else ink.copy(alpha=if(emphasized) .7f else .38f)
    Row(modifier.heightIn(min=minHeight).clip(shape).background(background).combinedClickable(enabled=enabled,role=Role.Button,onLongClick=onHold,onClick=onClick)
        .then(if(showLabel) Modifier else Modifier.semantics {contentDescription=label}).padding(horizontal=3.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterHorizontally)) {
        if(icon!=null) ChromeSymbol(icon,Modifier.size(20.dp),tint)
        if(showLabel) Text(label,style=WorkspaceType.menu,color=tint,fontWeight=if(emphasized) FontWeight.Bold else null)
    }
}
