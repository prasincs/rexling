package dev.shulhi.rex

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PreferencesPage(section: SettingsCategory,onClose: ()->Unit,onAlerts: ()->Unit={},
    onRemoteHosts: ()->Unit={},onPortForwards: ()->Unit={},
    onNeovim: ()->Unit={},
    arrowJoystickEnabled: Boolean=true,onArrowJoystick: (Boolean)->Unit={},enterSubmits: Boolean=false,onEnterSubmits: (Boolean)->Unit={},toolbarWithKeyboardOnly: Boolean=false,onToolbarWithKeyboardOnly: (Boolean)->Unit={},codexTitleAttention: Boolean=false,onCodexTitleAttention: (Boolean)->Unit={},
    paneLayouts: Map<PaneOrientation,Boolean> = emptyMap(),paneOrientation: PaneOrientation=currentPaneOrientation(),
    onPaneLayout: (PaneOrientation,Boolean)->Unit={_,_->},
    minimizeFloatingPanes: Boolean=false,onMinimizeFloatingPanes: (Boolean)->Unit={},onNetwork: ()->Unit={},
    paneIndicatorStyle: PaneIndicatorStyle=PaneIndicatorStyle.DOTS,onPaneIndicatorStyle: (PaneIndicatorStyle)->Unit={},
    keepScreenAwake: KeepScreenAwake=KeepScreenAwake.SYSTEM,onKeepScreenAwake: (KeepScreenAwake)->Unit={},onToolbar: ()->Unit={},onControlItems: ()->Unit={},onSshKeys: ()->Unit={},
    immersiveStatusBar: Boolean=false,onImmersiveStatusBar: (Boolean)->Unit={},
    compactFloatingDock: Boolean=false,onCompactFloatingDock: (Boolean)->Unit={},
    toolbarSystemColors: Boolean=false,onToolbarSystemColors: (Boolean)->Unit={},
    hideKeyboardAfterSending: Boolean=false,onHideKeyboardAfterSending: (Boolean)->Unit={},
    separateSendAndNewline: Boolean=false,onSeparateSendAndNewline: (Boolean)->Unit={},
    allowSessionSwitching: Boolean=false,onAllowSessionSwitching: (Boolean)->Unit={},
    followRexFocus: Boolean=false,onFollowRexFocus: (Boolean)->Unit={},
) {
    val scroll=rememberScrollState()
    SettingsPage(section.title,onBack=onClose,scrollUnderHeader=true) {
        Column(Modifier.fillMaxWidth().weight(1f).settingsVerticalScroll(scroll)
            .padding(horizontal=16.dp).padding(top=8.dp,bottom=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(section==SettingsCategory.WORKSPACE) {

                PaneLayoutPreferences(paneLayouts,paneOrientation,onPaneLayout,minimizeFloatingPanes,onMinimizeFloatingPanes)
                SettingsSection("Pane focus",compact=true) {
                    Row(Modifier.fillMaxWidth().toggleable(followRexFocus,role=Role.Switch,onValueChange=onFollowRexFocus)
                        .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Follow Rex’s focus",style=WorkspaceType.row)
                            Text("Show the pane focused by Rex in the current tab.",style=PreferenceType.detail,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked=followRexFocus,onCheckedChange=null)
                    }
                    if (followRexFocus) {
                        SettingsDivider()
                        Row(Modifier.fillMaxWidth().toggleable(allowSessionSwitching,role=Role.Switch,onValueChange=onAllowSessionSwitching)
                            .padding(start=32.dp,end=16.dp,top=10.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("Allow session and tab switching",style=WorkspaceType.row)
                                Text("Let Rex commands sent to this device open a session or tab.",style=PreferenceType.detail,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked=allowSessionSwitching,onCheckedChange=null)
                        }
                    }
                }

            }
            if(section==SettingsCategory.WORKSPACE) SettingsSection("Screen",compact=true) {

                Row(Modifier.fillMaxWidth().toggleable(immersiveStatusBar,role=androidx.compose.ui.semantics.Role.Switch,onValueChange=onImmersiveStatusBar)
                    .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("Immersive mode",style=WorkspaceType.row)
                        Text("Hide the Android status bar. Swipe down from the top to show it briefly.",
                            style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=immersiveStatusBar,onCheckedChange=null)
                }
                SettingsDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp)) {
                    Text("Keep screen awake",style=WorkspaceType.row)
                    Text("Applies while Rexling is in the foreground.",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    KeepScreenAwake.entries.forEach {mode->
                        Row(Modifier.fillMaxWidth().selectable(mode==keepScreenAwake,role=androidx.compose.ui.semantics.Role.RadioButton,onClick={onKeepScreenAwake(mode)}).padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                            RadioButton(selected=mode==keepScreenAwake,onClick=null)
                            Column(Modifier.padding(start=8.dp)) {
                                Text(mode.label,style=WorkspaceType.row)
                                Text(mode.detail,style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if(section==SettingsCategory.KEYBOARD) SettingsSection("Keyboard",compact=true,showTitle=false) {
                SettingsRow("Keyboard toolbar","Choose and arrange up to seven buttons",SettingsGlyph.COMMAND,onToolbar)
                SettingsDivider()
                Row(Modifier.fillMaxWidth().toggleable(toolbarWithKeyboardOnly,role=androidx.compose.ui.semantics.Role.Switch,onValueChange=onToolbarWithKeyboardOnly)
                    .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("Show toolbar only with keyboard",style=WorkspaceType.row)
                        Text("Hide the key row when the keyboard closes.",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=toolbarWithKeyboardOnly,onCheckedChange=null)
                }
                if(!toolbarWithKeyboardOnly) {
                    SettingsDivider()
                    Row(Modifier.fillMaxWidth().toggleable(compactFloatingDock,role=androidx.compose.ui.semantics.Role.Switch,onValueChange=onCompactFloatingDock)
                        .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text("Compact dock",style=WorkspaceType.row)
                            Text("Use a smaller dock above the floating toolbar.",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked=compactFloatingDock,onCheckedChange=null)
                    }
                }
                if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S) {
                    SettingsDivider()
                    Row(Modifier.fillMaxWidth().toggleable(toolbarSystemColors,role=androidx.compose.ui.semantics.Role.Switch,onValueChange=onToolbarSystemColors)
                        .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text("Use system colors for toolbar",style=WorkspaceType.row)
                            Text("Fade to Android’s light or dark palette when the keyboard opens.",
                                style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked=toolbarSystemColors,onCheckedChange=null)
                    }
                }
                SettingsDivider()
                Row(Modifier.fillMaxWidth().toggleable(arrowJoystickEnabled,role=androidx.compose.ui.semantics.Role.Switch,onValueChange=onArrowJoystick)
                    .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("Use joystick for arrows",style=WorkspaceType.row)
                        Text(if(arrowJoystickEnabled) "Tap for arrow buttons. Slide for one step or push farther to repeat." else "Tap for arrow buttons",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=arrowJoystickEnabled,onCheckedChange=null)
                }
                SettingsDivider()
                Row(Modifier.fillMaxWidth().toggleable(enterSubmits,role=androidx.compose.ui.semantics.Role.Switch,onValueChange=onEnterSubmits)
                    .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("Keyboard Enter sends",style=WorkspaceType.row)
                        Text(if(enterSubmits) "Submits, like a hardware Enter. Hold toolbar Shift for a newline." else "A newline. Programs such as Claude Code insert a line instead of submitting.",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=enterSubmits,onCheckedChange=null)
                }
                SettingsDivider()
                Row(Modifier.fillMaxWidth().toggleable(separateSendAndNewline,role=Role.Switch,onValueChange=onSeparateSendAndNewline)
                    .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("Adaptive toolbar Enter",style=WorkspaceType.row)
                        Text("In Claude Code, Codex, OpenCode, and Pi, the toolbar offers the action your Android Enter key doesn’t.",
                            style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=separateSendAndNewline,onCheckedChange=null)
                }
                SettingsDivider()
                Row(Modifier.fillMaxWidth().toggleable(hideKeyboardAfterSending,role=Role.Switch,onValueChange=onHideKeyboardAfterSending)
                    .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("Hide keyboard after sending",style=WorkspaceType.row)
                        Text("After sending with the toolbar, or with Android Enter when Keyboard Enter sends is on.",
                            style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=hideKeyboardAfterSending,onCheckedChange=null)
                }
                SettingsDivider()
                SettingsRow("Ctrl shortcut buttons","Hold Ctrl for shortcuts. Double-tap to lock.",SettingsGlyph.COMMAND,onControlItems)
                SettingsDivider()
                SettingsRow("Neovim shortcuts","Customize the floating key menu",SettingsGlyph.COMMAND,onNeovim)
            }
            if(section==SettingsCategory.CONNECTIONS) SettingsSection("Connections",compact=true,showTitle=false) {
                SettingsRow("Remote hosts","Add, connect to, or edit a Rex host",SettingsGlyph.SERVER,onRemoteHosts)
                SettingsDivider()
                SettingsRow("Network","Built-in Tailscale and control server",SettingsGlyph.NETWORK,onNetwork)
                SettingsDivider()
                SettingsRow("SSH keys","Save and reuse private keys across servers",SettingsGlyph.KEY,onSshKeys)
                SettingsDivider()
                SettingsRow("Background alerts","Task completions and attention alerts",SettingsGlyph.ALERTS,onAlerts)
            }
            if(section==SettingsCategory.CONNECTIONS) SettingsSection("Port forwarding",compact=true) {
                SettingsRow("Port forwards","View, start, and add forwards",SettingsGlyph.PORT_FORWARD,onPortForwards)
                SettingsDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp)) {
                    Text("When the phone port is in use",style=WorkspaceType.row)
                    Text("Prefer the remote port number. Only Rexling forwards can be replaced.",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    PortConflictPolicy.entries.forEach {choice->
                        Row(Modifier.fillMaxWidth().selectable(PortForwards.policy==choice,role=androidx.compose.ui.semantics.Role.RadioButton,onClick={PortForwards.changePolicy(choice)}).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                            RadioButton(selected=PortForwards.policy==choice,onClick=null)
                            Text(choice.label,Modifier.padding(start=8.dp),style=WorkspaceType.row)
                        }
                    }
                }
            }
            if(section==SettingsCategory.ADVANCED) SettingsSection("Experimental",compact=true) {
                Row(Modifier.fillMaxWidth().toggleable(value=codexTitleAttention,role=androidx.compose.ui.semantics.Role.Switch,onValueChange=onCodexTitleAttention)
                    .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text("Codex title attention",style=WorkspaceType.row)
                        Text("Use Codex’s explicit Action Required title when its status stays Working. Depends on Codex’s title format.",style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=codexTitleAttention,onCheckedChange=null)
                }
            }
        }
    }
}

@Composable private fun PaneLayoutPreferences(layouts: Map<PaneOrientation,Boolean>,current: PaneOrientation,
    onChange: (PaneOrientation,Boolean)->Unit,minimizeFloatingPanes: Boolean,onMinimizeFloatingPanes: (Boolean)->Unit) {
    var editing by rememberSaveable(current) {mutableStateOf<PaneOrientation?>(current)}
    PreferenceProfiles("Panes by orientation","Applies in full screen on an unfolded foldable or tablet.") {
        PaneOrientation.entries.forEachIndexed {index,orientation->
            if(index>0) ProfileDivider()
            val multiple=layouts[orientation]==true
            val expanded=orientation==editing
            PreferenceProfile(orientation.title,paneLayoutLabel(multiple),orientation==current,expanded,
                onToggle={editing=if(expanded) null else orientation},icon={PaneOrientationGlyph(orientation,expanded)}) {
                PreferenceSegments(listOf(false,true),multiple,::paneLayoutLabel,
                    showCheck=true,onSelect={onChange(orientation,it)})
            }
        }
        ProfileDivider()
        Row(Modifier.fillMaxWidth().toggleable(minimizeFloatingPanes,role=Role.Switch,onValueChange=onMinimizeFloatingPanes)
            .padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text("Minimize floating panes",style=WorkspaceType.pane)
                Text("Show floating panes in a corner dock. Swipe between tiled panes.",style=PreferenceType.detail,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked=minimizeFloatingPanes,onCheckedChange=null)
        }
    }
}

private fun paneLayoutLabel(multiple: Boolean)=if(multiple) "Multiple panes" else "Single pane"

@Composable private fun PreferenceProfiles(title: String,description: String,modifier: Modifier=Modifier,content: @Composable ColumnScope.()->Unit) {
    val colors=MaterialTheme.colorScheme
    val border=colors.outlineVariant.copy(alpha=.65f)
    Surface(modifier.fillMaxWidth(),
        shape=RoundedCornerShape(16.dp),color=colors.surface,border=BorderStroke(.5.dp,border)) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Column(Modifier.padding(horizontal=4.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(title,style=WorkspaceType.pane,color=colors.primary)
                Text(description,style=PreferenceType.detail,color=colors.onSurfaceVariant)
            }
            Surface(shape=RoundedCornerShape(12.dp),color=colors.surfaceVariant.copy(alpha=.25f),border=BorderStroke(.5.dp,border)) {
                Column(Modifier.fillMaxWidth(),content=content)
            }
        }
    }
}

@Composable private fun ProfileDivider() {
    HorizontalDivider(thickness=.5.dp,color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.65f))
}

@Composable private fun PreferenceProfile(title: String,summary: String,current: Boolean,expanded: Boolean,
    onToggle: ()->Unit,description: String?=null,icon: @Composable ()->Unit,content: @Composable ColumnScope.()->Unit) {
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(if(expanded) colors.surface else Color.Transparent)) {
        Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=onToggle)
            .semantics {stateDescription=if(expanded) "Expanded" else "Collapsed"}.padding(horizontal=12.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            icon()
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(title,style=WorkspaceType.pane)
                    if(current) Surface(shape=RoundedCornerShape(6.dp),color=colors.primaryContainer,contentColor=colors.onPrimaryContainer) {
                        Text("Now",Modifier.padding(horizontal=6.dp,vertical=1.dp),style=PreferenceType.paneDetail)
                    }
                }
                description?.let {Text(it,style=PreferenceType.detail,color=colors.onSurfaceVariant)}
                if(!expanded) Text(summary,style=PreferenceType.paneDetail,color=colors.onSurfaceVariant)
            }
            ChromeSymbol(ChromeIcon.CHEVRON,Modifier.size(16.dp).rotate(if(expanded) 180f else 0f),colors.onSurfaceVariant)
        }
        if(expanded) Column(Modifier.fillMaxWidth().padding(start=62.dp,end=12.dp,bottom=12.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp),content=content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun <T> PreferenceSegments(options: List<T>,selected: T?,label: (T)->String,showCheck: Boolean=false,onSelect: (T)->Unit) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed {index,option->
            val active=option==selected
            val start=if(active || index==0) 26.dp else 7.dp
            val end=if(active || index==options.lastIndex) 26.dp else 7.dp
            Surface(selected=active,onClick={onSelect(option)},modifier=Modifier.weight(1f),
                shape=RoundedCornerShape(start,end,end,start),
                color=if(active) colors.inverseSurface else colors.surface,
                contentColor=if(active) colors.inverseOnSurface else colors.onSurface) {
                Box(Modifier.heightIn(min=52.dp).padding(horizontal=4.dp,vertical=4.dp),contentAlignment=Alignment.Center) {
                    Text(label(option),style=if(active) ExpressiveType.selected else ExpressiveType.row,
                        textAlign=TextAlign.Center)
                }
            }
        }
    }
    return
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed {index,option->
            val active=option==selected
            SegmentedButton(selected=active,onClick={onSelect(option)},
                shape=SegmentedButtonDefaults.itemShape(index,options.size),icon={if(showCheck) SegmentedButtonDefaults.Icon(active)},
                colors=SegmentedButtonDefaults.colors(activeContainerColor=colors.primaryContainer,activeContentColor=colors.onPrimaryContainer)) {
                Text(label(option),style=WorkspaceType.row,fontWeight=if(active) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable private fun PaneOrientationGlyph(orientation: PaneOrientation,active: Boolean) {
    val colors=MaterialTheme.colorScheme
    Canvas(Modifier.size(40.dp,32.dp)) {
        val portrait=orientation==PaneOrientation.PORTRAIT
        val device=if(portrait) Size(18.dp.toPx(),28.dp.toPx()) else Size(28.dp.toPx(),18.dp.toPx())
        val origin=Offset((size.width-device.width)/2,(size.height-device.height)/2)
        val corner=CornerRadius(3.5.dp.toPx())
        if(active) drawRoundRect(colors.primaryContainer,origin,device,corner)
        drawRoundRect(if(active) colors.primary else colors.onSurfaceVariant,origin,device,corner,style=Stroke(1.5.dp.toPx()))
    }
}
