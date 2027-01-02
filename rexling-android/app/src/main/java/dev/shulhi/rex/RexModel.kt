package dev.shulhi.rex

import android.app.Application
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

private const val ConnectionFeedbackTimeoutMs = 12_000L
// The native bridge gives embedded Tailscale 30 seconds before the Rex host dial.
private const val TailnetStartupFeedbackTimeoutMs = 32_000L

internal val TerminalFontSizes=8f..20f
internal const val TerminalFontSizeStep=.5f
internal const val HIDE_KEYBOARD_AFTER_SENDING = "keyboard_hide_after_sending"
internal const val KEYBOARD_ENTER_SUBMITS = "keyboard_enter_submits"
internal const val SEPARATE_SEND_AND_NEWLINE = "keyboard_separate_send_and_newline"
internal const val DefaultSeparateSendAndNewline=true

/** Returning to the app after at least this long re-checks the built-in Tailscale network. */
private const val WAKE_AFTER_MS=30_000L

class RexModel @JvmOverloads constructor(application: Application, preferenceName: String="rex") : AndroidViewModel(application) {
    internal var activityVisible by mutableStateOf(false)
        private set
    internal var activitySources by mutableStateOf<List<ActivitySource>>(emptyList())
        private set
    internal fun showActivity(open: Boolean) {
        if(open) activeClient.cancelKeyRepeats()
        activityVisible=open;connections.values.forEach {it.activity(open)};updateActivity()
    }
    internal fun refreshActivity() {connections.values.forEach {it.activity(activityVisible)}}
    internal var attentionCount by mutableIntStateOf(0)
        private set
    internal var networkAvailable by mutableStateOf<Boolean?>(null)
        private set
    private var visibleActivityPanes: WatchedPanes?=null
    internal fun setVisibleActivityPanes(panes: WatchedPanes?) {
        if(visibleActivityPanes==panes) return
        visibleActivityPanes=panes
        updateActivity()
    }
    private fun updateActivity() {
        val visible=visibleActivityPanes
        val active=connections[activeServerId]
        if(visible!=null && active!=null) {
            val app=getApplication<Application>()
            val state=active.state.value
            val profile=activeServer
            val watched=ActivityFocusPolicy.watched(profile,state,visible,foreground && windowFocused && !activityVisible,active.navigationRequest.pending,
                app.getSystemService(android.os.PowerManager::class.java).isInteractive,app.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)
            ActivityFocusPolicy.acknowledge(profile,state.activity,watched,active::isActivitySeen).takeIf {it.isNotEmpty()}?.let(active::markActivitySeen)
        }
        attentionCount=connections.values.sumOf {client->if(client.state.value.connected) ActivityFocusPolicy.unread(client.state.value.activity,client::isActivitySeen) else 0}
        activitySources=servers.mapNotNull {server->connections[server.id]?.state?.value?.let {state->
            if(state.phase in listOf("disconnected","preview")) null else ActivitySource(server,state.connected,state.activityLoading,
                if(state.connected) state.activityError else "Connection interrupted",state.activityPartial,state.activity,state.activity.filter {connections[server.id]?.isActivitySeen(it)==true}.map {it.key}.toSet())
        }}
    }
    internal fun markActivitySeen(target: ActivityTarget) {
        val client=connections[target.server.id] ?: return
        if(client.savedEndpoint!=target.server.endpoint) return
        val current=client.state.value.activity.firstOrNull {it.key==target.record.key && it.attentionVersion==target.record.attentionVersion} ?: return
        client.markActivitySeen(listOf(current));updateActivity()
    }
    internal fun markAllActivitySeen() {
        activitySources.filter {it.connected}.forEach {source->connections[source.server.id]?.markActivitySeen(source.items)};updateActivity()
    }
    internal fun openActivity(target: ActivityTarget) {
        val profile=servers.firstOrNull {it.id==target.server.id && it.endpoint==target.server.endpoint} ?: return
        val source=activitySources.firstOrNull {it.server.id==profile.id && it.connected} ?: return
        val record=source.items.firstOrNull {it.key==target.record.key} ?: return
        markActivitySeen(target);rememberLastSession();connectServer(profile.id);activeClient.openPane(record.session,record.block);showActivity(false)
    }
    private val preferences=application.getSharedPreferences(preferenceName,0)
    private var serverSwitchSerial=0L
    internal val promptDrafts=mutableMapOf<PromptPane,PromptDraft>()
    internal var pendingFolderUpload: FileDownloadTarget?=null
    internal var pendingImageTarget: ImageTarget?=null
    internal val images=ImageUploads(application,viewModelScope)
    internal val downloads=FileDownloads(application,viewModelScope)
    internal fun insertDraft(draft: PromptDraft, target: String): Boolean {
        val client=activeClient
        val destination=imageTarget() ?: return false
        if(draft.sending || target!=client.imageInputTarget() || draft.pane!=PromptPane(
                destination.server,destination.session,destination.block)) return false
        val attachment=draft.attachment
        val text=draft.value.text
        if(attachment==null) {
            if(!client.insertPrompt(target,text)) return false
            promptDrafts.remove(draft.pane)
            return true
        }
        // Rex inserts the uploaded path itself. Only append the text after it confirms the upload.
        draft.sending=true
        val started=images.start(attachment,destination,onInserted={
            draft.sending=false
            draft.attachment=null
            if(text.isBlank() || activeClient===client && client.insertPrompt(target," $text")) {
                promptDrafts.remove(draft.pane)
            } else {
                images.notice="File inserted. Reopen Compose in the original pane to insert the saved text."
            }
        },onCancelled={draft.sending=false})
        if(!started) draft.sending=false
        return started
    }
    internal fun imageTarget(): ImageTarget? {
        val client=activeClient;val state=client.state.value
        if(!foreground || !state.connected || !state.controlled || state.creating || client.navigationRequest.pending || state.selectedBlock.isBlank()) return null
        val program=state.programs[state.selectedBlock] ?: ProgramIdentity.Terminal
        return ImageTarget(activeServerId,activeServer.endpoint,state.selectedSession,state.selectedBlock,client.selectionVersion,serverSwitchSerial,program.kind,"${program.title} · ${activeServer.label}")
    }
    internal fun attachImage(uri: android.net.Uri,target: ImageTarget?,onCopied: ()->Unit={}): Boolean {
        if(target==null) {onCopied();images.notice="Take control of a pane before attaching a file.";return false}
        val profile=servers.firstOrNull {it.id==target.server && it.endpoint==target.endpoint}
        if(profile==null) {onCopied();images.notice="The original Rex server is no longer available.";return false}
        return images.start(uri,target,onCopied=onCopied)
    }
    internal var expressiveMonochrome by mutableStateOf(preferences.getBoolean("expressive_monochrome", false))
        private set
    internal fun changeExpressiveMonochrome(enabled: Boolean) {
        preferences.edit { putBoolean("expressive_monochrome", enabled) }
        expressiveMonochrome = enabled
    }

    internal var expressiveMonochromeIcons by mutableStateOf(preferences.getBoolean("expressive_monochrome_icons", false))
        private set
    internal fun changeExpressiveMonochromeIcons(enabled: Boolean) {
        preferences.edit { putBoolean("expressive_monochrome_icons", enabled) }
        expressiveMonochromeIcons = enabled
    }

    internal var expressiveSidebarPinned by mutableStateOf(preferences.getBoolean("expressive_sidebar_pinned", true))
        private set
    internal fun changeExpressiveSidebarPinned(pinned: Boolean) {
        preferences.edit { putBoolean("expressive_sidebar_pinned", pinned) }
        expressiveSidebarPinned = pinned
    }

    internal var experimentalCodexAttention by mutableStateOf(CodexAttentionPolicy.enabled(preferences))
        private set
    internal fun changeCodexAttention(enabled: Boolean) {
        experimentalCodexAttention=enabled;preferences.edit {putBoolean(CodexAttentionPolicy.ENABLED,enabled)}
        connections.values.forEach {it.refreshActivityPolicy()};updateActivity()
    }
    internal var backgroundAlerts by mutableStateOf(preferences.getBoolean(BackgroundAlerts.ENABLED,false))
        private set
    internal var needsYouAlertsOnly by mutableStateOf(preferences.getBoolean(BackgroundAlerts.NEEDS_YOU_ONLY,false))
        private set
    internal fun changeNeedsYouAlertsOnly(value: Boolean) {
        needsYouAlertsOnly=value
        preferences.edit {putBoolean(BackgroundAlerts.NEEDS_YOU_ONLY,value)}
    }
    internal var notificationNotice by mutableStateOf("")
    private var pendingAlert: AlertDestination?=null
    private val alertsListener=SharedPreferences.OnSharedPreferenceChangeListener {_,key->if(key==BackgroundAlerts.ENABLED) {
        viewModelScope.launch {backgroundAlerts=preferences.getBoolean(BackgroundAlerts.ENABLED,false)}
    }}
    internal fun setBackgroundAlerts(enabled: Boolean) {
        backgroundAlerts=enabled;preferences.edit {putBoolean(BackgroundAlerts.ENABLED,enabled)}
        BackgroundAlerts.reconcile(getApplication())
    }
    internal fun openAlert(target: AlertDestination) {
        val profile=servers.firstOrNull {it.id==target.serverId && it.endpoint==target.endpoint}
        if(profile==null) {notificationNotice="That server is no longer saved.";return}
        pendingAlert=target;connectServer(profile.id);tryOpenAlert()
    }
    private fun tryOpenAlert() {
        val target=pendingAlert ?: return
        val client=connections[target.serverId] ?: return
        val state=client.state.value
        if(!state.connected || !foreground) return
        pendingAlert=null
        if(state.sessions.none {it.id==target.session}) {notificationNotice="That session is no longer available.";return}
        client.markAttentionSeen(target.attentionKey,target.attentionVersion)
        client.openPane(target.session,target.block);showActivity(false)
    }
    internal val themes by lazy {ThemeCatalog.load(application)}
    private var darkTheme by mutableStateOf(preferences.getString("dark_theme","charcoal-atelier").orEmpty())
    private var lightTheme by mutableStateOf(preferences.getString("light_theme","rexlink-default-light").orEmpty())
    internal var keepScreenAwake by mutableStateOf(runCatching {KeepScreenAwake.valueOf(preferences.getString("keep_screen_awake","ACTIVE")!!)}.getOrDefault(KeepScreenAwake.ACTIVE))
        private set
    internal fun changeKeepScreenAwake(value: KeepScreenAwake) {keepScreenAwake=value;preferences.edit {putString("keep_screen_awake",value.name)}}
    internal var backgroundConnectionMinutes by mutableIntStateOf(preferences.getInt("background_connection_minutes",5).coerceIn(0,30))
        private set
    internal fun changeBackgroundConnectionMinutes(value: Int) {
        val minutes=value.coerceIn(0,30)
        if(backgroundConnectionMinutes==minutes) return
        backgroundConnectionMinutes=minutes
        preferences.edit {putInt("background_connection_minutes",minutes)}
    }
    internal var glassEffects by mutableStateOf(preferences.getBoolean("glass_effects",true))
        private set
    internal fun changeGlassEffects(enabled: Boolean) {
        glassEffects=enabled
        preferences.edit {putBoolean("glass_effects",enabled)}
    }
    private fun readOverlayGlassLevel(theme: String,default: Int): Int {
        val legacyLevel=when(preferences.getString("notice_glass_$theme",null)) {
            "CLEAR" -> 0
            "REGULAR" -> 100
            else -> default
        }
        return preferences.getInt("overlay_glass_level_$theme",legacyLevel).coerceIn(0,100)
    }
    internal val overlayGlassLevels = OverlayGlassLevels().let { defaults ->
        OverlayGlassLevels(
            light = readOverlayGlassLevel("light", defaults.light),
            dark = readOverlayGlassLevel("dark", defaults.dark),
        )
    }
    internal var immersiveStatusBar by mutableStateOf(preferences.getBoolean("immersive_status_bar",false))
        private set
    internal fun changeImmersiveStatusBar(value: Boolean) {
        immersiveStatusBar=value
        preferences.edit {putBoolean("immersive_status_bar",value)}
    }
    internal var appZoomLevels by mutableStateOf(TabWidthClass.entries.associateWith {profile->
        val previous=preferences.getInt("app_zoom_percent",DefaultAppZoom)
        preferences.getInt(appZoomKey(profile),previous).coerceIn(AppZoomRange)
    })
        private set
    private fun appZoomKey(profile: TabWidthClass)="app_zoom_percent_${profile.name.lowercase()}"

    internal fun changeAppZoom(profile: TabWidthClass,percent: Int) {
        val zoom=percent.coerceIn(AppZoomRange)
        if(appZoomLevels[profile]==zoom) return
        appZoomLevels=appZoomLevels+(profile to zoom)
        preferences.edit {putInt(appZoomKey(profile),zoom)}
    }

    internal var fontSizes by mutableStateOf(TabWidthClass.entries.associateWith {profile->
        val key=fontSizeKey(profile)
        val default=if(profile==TabWidthClass.NARROW) 11.5f else 12f
        val previous=when {
            preferences.contains(key)->preferences.getInt(key,11).toFloat()
            preferences.contains("font_size")->preferences.getInt("font_size",11).toFloat()
            else->default
        }
        // SharedPreferences stores integers and floats as different types.
        preferences.getFloat("${key}_sp",previous).coerceIn(TerminalFontSizes)
    })
        private set
    internal var terminalFonts by mutableStateOf(terminalFontDirectory(application).listFiles()
        .orEmpty().filter {it.isFile && it.extension=="font"}.sortedBy(::terminalFontLabel))
        private set
    internal var terminalTypography by mutableStateOf(TerminalTypography(
        font=terminalFonts.firstOrNull {it.name==preferences.getString("terminal_font",null)},
        family=TerminalFontFamily.entries.firstOrNull {it.name==preferences.getString("terminal_font_family",null)}
            ?: TerminalFontFamily.JETBRAINS,
        weight=TerminalFontWeight.entries.firstOrNull {it.name==preferences.getString("terminal_font_weight",null)}
            ?: TerminalTypography().weight,
        lineHeight=preferences.getInt("terminal_line_height",100)
            .coerceIn(TerminalLineHeights.first,TerminalLineHeights.last),
    ))
        private set

    internal fun changeTerminalTypography(value: TerminalTypography) {
        if(terminalTypography==value) return
        terminalTypography=value
        preferences.edit {
            putString("terminal_font",value.font?.name)
            putString("terminal_font_family",value.family.name)
            putString("terminal_font_weight",value.weight.name)
            putInt("terminal_line_height",value.lineHeight)
        }
    }

    internal fun addTerminalFont(uri: Uri,onFinished: (String?)->Unit) {
        viewModelScope.launch {
            val result=withContext(Dispatchers.IO) {
                runCatching {importTerminalFont(getApplication<Application>(),uri)}
            }
            result.onSuccess {file: File->
                terminalFonts=(terminalFonts+file).sortedBy(::terminalFontLabel)
                changeTerminalTypography(terminalTypography.copy(font=file))
            }
            onFinished(result.exceptionOrNull()?.let {error->
                if(error is IllegalArgumentException || error is IllegalStateException) error.message
                    ?: "Couldn’t import the font." else "Couldn’t import the font."
            })
        }
    }

    private fun fontSizeKey(profile: TabWidthClass)="font_size_${profile.name.lowercase()}"

    internal fun changeFontSize(profile: TabWidthClass,size: Float) {
        val clamped=size.coerceIn(TerminalFontSizes)
        if(fontSizes[profile]==clamped) return
        fontSizes=fontSizes+(profile to clamped)
        preferences.edit {putFloat("${fontSizeKey(profile)}_sp",clamped)}
    }

    internal fun theme(dark: Boolean): AppTheme {
        val id=if(dark) darkTheme else lightTheme
        return ThemeCatalog.defaults.firstOrNull {it.id==id && it.terminal.dark==dark} ?: ThemeCatalog.resolve(themes,dark,id)
    }
    internal fun chooseTheme(id: String) {
        val theme=themes.firstOrNull {it.id==id} ?: return
        if(theme.terminal.dark) darkTheme=id else lightTheme=id
        preferences.edit {putString(if(theme.terminal.dark) "dark_theme" else "light_theme",id)}
    }
    var appearance by mutableStateOf(runCatching {Appearance.valueOf(preferences.getString("appearance","LIGHT")!!)}.getOrDefault(Appearance.LIGHT))
        private set
    internal var followRexFocus by mutableStateOf(preferences.getBoolean(FOLLOW_REX_FOCUS,false))
        private set
    internal var allowSessionSwitching by mutableStateOf(preferences.getBoolean(ALLOW_SESSION_SWITCHING,false))
        private set
    internal fun changeAllowSessionSwitching(value: Boolean) {
        allowSessionSwitching=value
        preferences.edit {putBoolean(ALLOW_SESSION_SWITCHING,value)}
        connections.values.forEach {it.setFollowRexFocus(followRexFocus)}
    }
    internal fun changeFollowRexFocus(value: Boolean) {
        followRexFocus=value
        preferences.edit {putBoolean(FOLLOW_REX_FOCUS,value)}
        connections.values.forEach {it.setFollowRexFocus(value)}
    }
    internal var minimizeFloatingPanes by mutableStateOf(preferences.minimizeFloatingPanes())
        private set
    internal fun changeMinimizeFloatingPanes(value: Boolean) {
        minimizeFloatingPanes=value
        preferences.edit {putBoolean(MINIMIZE_FLOATING_PANES,value)}
    }
    internal var paneIndicatorStyle by mutableStateOf(
        PaneIndicatorStyle.entries.firstOrNull {it.name==preferences.getString("pane_indicator_style",null)}
            ?: PaneIndicatorStyle.PROGRAM_ICONS,
    )
        private set
    internal fun changePaneIndicatorStyle(value: PaneIndicatorStyle) {
        paneIndicatorStyle=value
        preferences.edit {putString("pane_indicator_style",value.name)}
    }
    internal var floatingDockPosition by mutableStateOf(androidx.compose.ui.geometry.Offset(
        preferences.getFloat("floating_dock_x",.9744f).takeIf {it.isFinite()}?.coerceIn(0f,1f) ?: .9744f,
        preferences.getFloat("floating_dock_y",1f).takeIf {it.isFinite()}?.coerceIn(0f,1f) ?: 1f))
        private set
    internal fun moveFloatingDock(value: androidx.compose.ui.geometry.Offset) {
        floatingDockPosition=value
        preferences.edit {putFloat("floating_dock_x",value.x);putFloat("floating_dock_y",value.y)}
    }
    internal var controlItems by mutableStateOf(ControlShortcutConfig.restore(preferences.getString("control_shortcut_items",null)))
        private set
    internal fun saveControlShortcuts(text: String): String? = runCatching {
        val items=ControlShortcutConfig.parse(text)
        controlItems=items;preferences.edit {putString("control_shortcut_items",ControlShortcutConfig.editorText(items))}
    }.exceptionOrNull()?.message
    internal var toolbarKeys by mutableStateOf(ToolbarLayout.decode(preferences.getString("keyboard_toolbar",null)))
        private set
    internal fun changeToolbar(keys: List<ToolbarKey>) {
        toolbarKeys=ToolbarLayout.normalize(keys)
        preferences.edit {putString("keyboard_toolbar",ToolbarLayout.encode(toolbarKeys))}
    }
    internal var arrowJoystickEnabled by mutableStateOf(preferences.getBoolean("arrow_joystick_enabled",true))
        private set
    internal fun changeArrowJoystick(value: Boolean) {arrowJoystickEnabled=value;preferences.edit {putBoolean("arrow_joystick_enabled",value)}}
    internal var wideSidebarWidth by mutableStateOf(preferences.getInt("wide_sidebar_width",267)
        .takeIf {it in MinWideSidebarWidth..MaxWideSidebarWidth})
        private set
    internal fun changeWideSidebarWidth(width: Int) {
        val clamped=width.coerceIn(MinWideSidebarWidth,MaxWideSidebarWidth)
        if(wideSidebarWidth==clamped) return
        wideSidebarWidth=clamped
        preferences.edit {putInt("wide_sidebar_width",clamped)}
    }

    /** Full-screen large layouts inherit the previous choice until configured per orientation. */
    internal var paneLayouts by mutableStateOf(PaneOrientation.entries.associateWith {orientation->
        preferences.getBoolean(orientation.preferenceKey,preferences.getBoolean("multi_pane_unfolded",orientation==PaneOrientation.LANDSCAPE))
    })
        private set

    internal fun changePaneLayout(orientation: PaneOrientation,multiple: Boolean) {
        paneLayouts=paneLayouts+(orientation to multiple)
        preferences.edit {putBoolean(orientation.preferenceKey,multiple)}
    }
    internal var toolbarWithKeyboardOnly by mutableStateOf(preferences.getBoolean("keyboard_toolbar_auto_hide",true))
        private set
    internal fun changeToolbarWithKeyboardOnly(value: Boolean) {toolbarWithKeyboardOnly=value;preferences.edit {putBoolean("keyboard_toolbar_auto_hide",value)}}
    internal var compactFloatingDock by mutableStateOf(preferences.getBoolean("compact_floating_dock",false))
        private set
    internal fun changeCompactFloatingDock(value: Boolean) {
        compactFloatingDock=value
        preferences.edit { putBoolean("compact_floating_dock",value) }
    }
    internal var toolbarSystemColors by mutableStateOf(preferences.getBoolean("keyboard_toolbar_system_colors",true))
        private set
    internal fun changeToolbarSystemColors(value: Boolean) {toolbarSystemColors=value;preferences.edit {putBoolean("keyboard_toolbar_system_colors",value)}}
    internal var enterSubmits by mutableStateOf(preferences.getBoolean(KEYBOARD_ENTER_SUBMITS,false))
        private set
    internal fun changeEnterSubmits(value: Boolean) {enterSubmits=value;preferences.edit {putBoolean(KEYBOARD_ENTER_SUBMITS,value)}}
    internal var separateSendAndNewline by mutableStateOf(preferences.getBoolean(SEPARATE_SEND_AND_NEWLINE,DefaultSeparateSendAndNewline))
        private set
    internal fun changeSeparateSendAndNewline(value: Boolean) {
        separateSendAndNewline = value
        preferences.edit { putBoolean(SEPARATE_SEND_AND_NEWLINE, value) }
    }
    internal var hideKeyboardAfterSending by mutableStateOf(preferences.getBoolean(HIDE_KEYBOARD_AFTER_SENDING, false))
        private set
    internal fun changeHideKeyboardAfterSending(value: Boolean) {
        hideKeyboardAfterSending = value
        preferences.edit { putBoolean(HIDE_KEYBOARD_AFTER_SENDING, value) }
    }
    internal var neovimShortcutLayout by mutableStateOf(runCatching {NeovimShortcutLayout.valueOf(preferences.getString("neovim_shortcut_layout","CIRCULAR")!!)}.getOrDefault(NeovimShortcutLayout.CIRCULAR))
        private set
    internal fun changeNeovimShortcutLayout(value: NeovimShortcutLayout) {neovimShortcutLayout=value;preferences.edit {putString("neovim_shortcut_layout",value.name)}}
    internal var neovimShortcutEffect by mutableStateOf(NeovimShortcutEffect.fromPreference(preferences.getString("neovim_shortcut_effect","FAN_OUT")))
        private set
    internal fun changeNeovimShortcutEffect(value: NeovimShortcutEffect) {neovimShortcutEffect=value;preferences.edit {putString("neovim_shortcut_effect",value.name)}}
    internal var neovimShortcutHaptics by mutableStateOf(preferences.getBoolean("neovim_shortcut_haptics",true))
        private set
    internal fun changeNeovimShortcutHaptics(value: Boolean) {neovimShortcutHaptics=value;preferences.edit {putBoolean("neovim_shortcut_haptics",value)}}
    internal var neovimShortcuts by mutableStateOf(NeovimShortcuts.decode(preferences.getString("neovim_shortcuts",null)))
        private set
    internal var neovimShortcutsEnabled by mutableStateOf(preferences.getBoolean("neovim_shortcuts_enabled",true))
        private set
    internal fun enableNeovimShortcuts(value: Boolean) {neovimShortcutsEnabled=value;preferences.edit {putBoolean("neovim_shortcuts_enabled",value)}}
    private var standardNeovimPosition by mutableStateOf(androidx.compose.ui.geometry.Offset(
        preferences.getFloat("neovim_shortcut_x",.5465f).takeIf {it.isFinite()}?.coerceIn(0f,1f) ?: .5465f,
        preferences.getFloat("neovim_shortcut_y",.3445f).takeIf {it.isFinite()}?.coerceIn(0f,1f) ?: .3445f))
        private set
    private var carouselNeovimPosition by mutableStateOf(androidx.compose.ui.geometry.Offset(
        preferences.getFloat("neovim_carousel_edge",1f).takeIf {it==0f} ?: 1f,
        preferences.getFloat("neovim_carousel_y",.53658f).takeIf {it.isFinite()}?.coerceIn(0f,1f) ?: .53658f))
    internal val neovimShortcutPosition get()=if(neovimShortcutLayout==NeovimShortcutLayout.CAROUSEL) carouselNeovimPosition else standardNeovimPosition
    internal fun moveNeovimShortcut(value: androidx.compose.ui.geometry.Offset) {
        if(!value.x.isFinite() || !value.y.isFinite()) return
        val position=androidx.compose.ui.geometry.Offset(value.x.coerceIn(0f,1f),value.y.coerceIn(0f,1f))
        if(neovimShortcutLayout==NeovimShortcutLayout.CAROUSEL) {
            carouselNeovimPosition=position
            preferences.edit {putFloat("neovim_carousel_edge",position.x);putFloat("neovim_carousel_y",position.y)}
        } else {
            standardNeovimPosition=position
            preferences.edit {putFloat("neovim_shortcut_x",position.x);putFloat("neovim_shortcut_y",position.y)}
        }
    }
    internal fun saveNeovimShortcuts(text: String): String? = runCatching {
        val items=NeovimShortcuts.parse(text)
        neovimShortcuts=items;preferences.edit {putString("neovim_shortcuts",NeovimShortcuts.encode(items))}
    }.exceptionOrNull()?.message
    var servers by mutableStateOf(SavedServers.decode(preferences.getString("servers",null),preferences.getString("endpoint","").orEmpty()))
        private set
    var activeServerId by mutableStateOf(preferences.getString("active_server",null)?.takeIf {id->servers.any {it.id==id}} ?: servers.firstOrNull()?.id.orEmpty())
        private set
    var serverStatuses by mutableStateOf<Map<String,ServerStatus>>(emptyMap())
        private set
    internal var hostsLoadingSessions by mutableStateOf(emptySet<String>())
        private set
    internal var hostsLoadingTabs by mutableStateOf(emptySet<String>())
        private set
    internal var sessionTargets by mutableStateOf<List<SessionTarget>>(emptyList())
        private set
    internal var paneCatalogSources by mutableStateOf<List<PaneCatalogSource>>(emptyList())
        private set
    private var paneCatalogVisible=false
    internal val recentWorkspace=RecentWorkspace()
    internal var lastSessionKey by mutableStateOf(preferences.getString("last_global_session","").orEmpty())
        private set
    var closingSessionKey by mutableStateOf("")
        private set
    var sessionActionError by mutableStateOf("")
        private set
    internal var renamingSessionKey by mutableStateOf("")
        private set
    private var renameServerId=""
    private var renameSessionId=""
    private var renameLabel=""
    private var closingServerId=""
    private var closingSessionId=""
    private val connections=mutableMapOf<String,RexConnection>()
    private val observers=mutableMapOf<String,Job>()
    private var desired by mutableStateOf(preferences.getStringSet("connected_servers",emptySet()).orEmpty().filter {id->servers.any {it.id==id}}.toSet())
    private var palette: TerminalPalette?=null
    private var windowFocused=false
    internal fun windowFocusChanged(focused: Boolean) {windowFocused=focused;updateActivity()}
    private var foreground=true
    private var networkJob: Job?=null
    private val networkChecks=mutableMapOf<String,Job>()
    private val connectionFeedbackTimers=mutableMapOf<String,Job>()
    private var timedOutConnections by mutableStateOf(emptySet<String>())
    private var manualRetries by mutableStateOf(emptySet<String>())
    private var tailnetStatus by mutableStateOf(NetworkSettings.status.value)
    private var localNetworkBlocked by mutableStateOf(emptySet<String>())
    internal fun needsLocalNetwork(id: String)=id in localNetworkBlocked
    internal fun hostConnectionFeedback(
        id: String, status: ServerStatus = serverStatuses[id] ?: ServerStatus(),
    ): ConnectionFeedback? {
        val phase = when {
            needsLocalNetwork(id) -> "local_network_permission"
            id in desired && status.phase in listOf("disconnected", "paused") ->
                if (connections[id]?.hasScreen == true) "reconnecting" else "connecting"
            else -> status.phase
        }
        val tailnet = hostTailnetState(id)
        return connectionFeedback(phase, networkAvailable, status.error, id in timedOutConnections, tailnet, id in manualRetries)
    }

    private fun hostTailnetState(id: String,snapshot: org.json.JSONObject=tailnetStatus): BuiltInTailnetState? {
        val endpoint=servers.firstOrNull {it.id==id}?.endpoint ?: return null
        if(NetworkSettings.route(endpoint)!=ServerNetworkRoute.BUILTIN) return null
        return builtInTailnetState(NetworkSettings.tailnetStatus(snapshot,NetworkSettings.tailnetProfile(endpoint)))
    }

    private fun resetConnectionFeedback(id: String) {
        connectionFeedbackTimers.remove(id)?.cancel()
        timedOutConnections -= id
        manualRetries -= id
    }

    private fun updateConnectionFeedbackTimer(id: String, phase: String) {
        if (!foreground || id !in desired || networkAvailable == false || needsLocalNetwork(id) ||
            phase !in listOf("disconnected", "paused", "connecting", "reconnecting")
        ) {
            resetConnectionFeedback(id)
        } else if (id !in connectionFeedbackTimers && id !in timedOutConnections) {
            val timeout = if (hostTailnetState(id)?.let {it!=BuiltInTailnetState.READY}==true)
                TailnetStartupFeedbackTimeoutMs else ConnectionFeedbackTimeoutMs
            connectionFeedbackTimers[id] = viewModelScope.launch {
                delay(timeout)
                connectionFeedbackTimers.remove(id)
                timedOutConnections += id
                manualRetries -= id
            }
        }
    }

    private val networkMonitor=NetworkMonitor(application) {change->viewModelScope.launch {
        val wasOffline=networkAvailable==false;networkAvailable=change.available
        if(wasOffline || !change.available) desired.forEach {id->
            updateConnectionFeedbackTimer(id,serverStatuses[id]?.phase ?: "disconnected")
        }
        if(!change.available || change.retry || wasOffline) {
            networkJob?.cancel();networkJob=viewModelScope.launch {
                if(change.available) delay(300)
                if(foreground) connections.filterKeys {it in desired}.forEach {(id,client)->
                    if(change.available && needsLocalNetwork(id)) connectServer(id,select=false)
                    else client.networkChanged(change)
                }
            }
        }
    }}
    internal var activeClient by mutableStateOf(connection(activeServer))
        private set
    val activeServer: ServerProfile get()=servers.firstOrNull {it.id==activeServerId} ?: ServerProfile.Empty
    internal val activeConnectionRequested: Boolean get()=activeServerId in desired
    val connectedCount: Int get()=serverStatuses.values.count {it.connected}

    init {StartupTrace.section("RexModel.init") {
        viewModelScope.launch {
            NetworkSettings.status.collect {current->
                val previous=tailnetStatus
                tailnetStatus=current
                desired.filter {id->
                    hostTailnetState(id,current)==BuiltInTailnetState.READY &&
                        hostTailnetState(id,previous)!=BuiltInTailnetState.READY
                }.forEach {id->
                    val phase = serverStatuses[id]?.phase ?: "disconnected"
                    resetConnectionFeedback(id)
                    updateConnectionFeedbackTimer(id, phase)
                }
            }
        }
        viewModelScope.launch {NetworkSettings.revision.drop(1).collect {desired.forEach {retryServer(it)}}}
        // Connections waiting on built-in Tailscale retry as soon as it is running, not at their next backoff.
        viewModelScope.launch {NetworkSettings.tailscaleUp.drop(1).collect {connections.filterKeys {it in desired}.values.filter {!it.state.value.connected}.forEach {it.retryNow(ifDown=true)}}}
        viewModelScope.launch {NetworkSettings.routeChanges.collect {endpoint->
            servers.firstOrNull {it.endpoint==endpoint}?.let {retryServer(it.id)}
        }}
        preferences.registerOnSharedPreferenceChangeListener(alertsListener)
        desired.toList().forEach {id->connectServer(id,select=false)}
    }}

    private fun connection(profile: ServerProfile): RexConnection = connections.getOrPut(profile.id) {
        RexConnection(getApplication(),viewModelScope,profile.endpoint,preferences).also {client->
            client.visible=profile.id==activeServerId
            if(activityVisible) client.activity(true)
            palette?.let(client::updateTerminalTheme)
            if(!foreground) client.pause()
            observers[profile.id]=viewModelScope.launch {
                client.chromeState.collect {state->
                    val previous=serverStatuses[profile.id]
                    val wasConnected=previous?.connected==true
                    val next=ServerStatus(state.phase,state.error,state.serverVersion)
                    if(previous!=next) serverStatuses=serverStatuses+(profile.id to next)
                    if(state.error.isNotBlank() && state.error!=previous?.error) manualRetries -= profile.id
                    updateConnectionFeedbackTimer(profile.id,state.phase)

                    updateSessionTargets()
                    if(paneCatalogVisible) {
                        if(state.connected && !wasConnected) client.requestPaneCatalog(true)
                        updatePaneCatalog()
                    }
                    if(profile.id==pendingAlert?.serverId) tryOpenAlert()
                    updateActivity()
                    sidebarTabPending?.takeIf {it.first==profile.id}?.let {(_,request)->
                        val result=state.sidebarTabResult?.takeIf {it.request==request}
                        if(result!=null || !state.connected) {
                            sidebarTabError=result?.error ?: "Connection interrupted. Check the tab before trying again."
                            sidebarTabPending=null
                        }
                    }
                    if(renamingSessionKey.isNotBlank() && profile.id==renameServerId) {
                        if(!state.creating && state.sessions.any {it.id==renameSessionId && it.label==renameLabel}) renamingSessionKey=""
                        else if(state.error.isNotBlank() || !state.connected || state.sessions.none {it.id==renameSessionId}) {
                            renamingSessionKey="";sessionActionError=state.error.ifBlank {if(state.connected) "That session is no longer available" else "Connection interrupted. Check the session name before retrying."}
                        }
                    }
                    if(closingSessionKey.isNotBlank() && profile.id==closingServerId) {
                        if(state.sessions.none {it.id==closingSessionId}) closingSessionKey=""
                        else if(state.error.isNotBlank() || !state.connected) {
                            sessionActionError=state.error.ifBlank {"Connection interrupted. Refresh the session list before trying again."}
                            closingSessionKey=""
                        }
                    }
                }
            }
        }
    }
    private fun updateSessionTargets() {
        val states=connections.mapValues {it.value.state.value}
        hostsLoadingSessions=states.filterValues {it.phase=="connecting" || it.phase=="reconnecting"}.keys
        hostsLoadingTabs=states.filterValues {it.connected && it.sessionTabsLoading}.keys
        val next=SessionCatalog.collect(servers,states)
        if(next!=sessionTargets) sessionTargets=next
    }
    private fun updatePaneCatalog() {
        paneCatalogSources=servers.mapNotNull {server->
            val state=connections[server.id]?.chromeState?.value ?: return@mapNotNull null
            if(state.connected) PaneCatalog.collect(server,state) else null
        }
    }
    internal fun showPaneCatalog(visible: Boolean) {
        if(paneCatalogVisible==visible) return
        paneCatalogVisible=visible
        if(visible) {
            updatePaneCatalog()
            refreshPaneCatalog()
        } else {
            connections.values.forEach {it.requestPaneCatalog(false)}
            paneCatalogSources=emptyList()
        }
    }
    internal fun refreshPaneCatalog() {
        connections.values.filter {it.chromeState.value.connected}.forEach {it.requestPaneCatalog(true)}
    }
    internal fun openCatalogPane(target: PaneCatalogTarget): Boolean {
        val client=connections[target.server.id] ?: return false
        val state=client.chromeState.value
        if(!state.connected || state.creating || client.savedEndpoint!=target.server.endpoint) return false
        if(paneCatalogSources.none {source->source.server==target.server && source.panes.any {it.key==target.key}}) return false
        val current=client.navigationRequest.session ?: state.selectedSession
        if(activeServerId==target.server.id && current!=target.session.id) rememberLastSession()
        connectServer(target.server.id)
        activeClient.openPane(target.session.id,target.pane.block)
        return true
    }
    private fun rememberLastSession() {
        val session=activeClient.navigationRequest.session ?: activeClient.state.value.selectedSession
        if(session.isNotBlank()) {
            lastSessionKey=sessionKey(activeServerId,session)
            preferences.edit {putString("last_global_session",lastSessionKey)}
        }
    }
    internal fun selectSessionTarget(key: String) {
        val target=sessionTargets.firstOrNull {it.key==key} ?: return
        if(activeServerId==target.server.id) {
            val current=activeClient.navigationRequest.session ?: activeClient.state.value.selectedSession
            if(current==target.session.id) return
            rememberLastSession()
        }
        connectServer(target.server.id)
        activeClient.selectSession(target.session.id)
    }
    internal fun refreshSessionTabs(target: SessionTarget) {
        connections[target.server.id]?.takeIf {it.savedEndpoint==target.server.endpoint}?.refreshSessionTabs(target.session.id)
    }
    internal fun openSessionTab(target: SessionTarget,tab: SessionTab): Boolean {
        val client=connections[target.server.id] ?: return false
        val latest=sessionTargets.firstOrNull {it.key==target.key && it.server.endpoint==target.server.endpoint} ?: return false
        val block=latest.tabItems?.firstOrNull {it.id==tab.id}?.block?.takeIf {it.isNotBlank()} ?: return false
        if(!client.state.value.connected || client.state.value.creating || client.savedEndpoint!=target.server.endpoint) return false
        if(activeServerId==target.server.id && client.state.value.selectedSession!=target.session.id) rememberLastSession()
        connectServer(target.server.id)
        client.openPane(target.session.id,block)
        return true
    }
    internal fun createSessionTab(target: SessionTarget): Boolean {
        val client=connections[target.server.id] ?: return false
        val state=client.state.value
        if(!state.connected || state.creating || client.navigationRequest.pending || client.savedEndpoint!=target.server.endpoint ||
            state.sessions.none {it.id==target.session.id}) return false
        if(activeServerId==target.server.id && state.selectedSession!=target.session.id) rememberLastSession()
        connectServer(target.server.id)
        return client.createTabInSession(target.session.id)
    }
    private var sidebarTabRequest=0L
    private var sidebarTabPending: Pair<String,Long>?=null
    internal var sidebarTabError by mutableStateOf("")

    private fun cancelSidebarTabAction(server: String) {
        if(sidebarTabPending?.first!=server) return
        sidebarTabPending=null
        sidebarTabError="Connection interrupted. Check the tab before trying again."
    }

    internal fun editSidebarTab(target: SidebarTabTarget,label: String?): Boolean {
        val server=target.session.server
        val client=connections[server.id]?.takeIf {it.savedEndpoint==server.endpoint} ?: return false
        val latest=sessionTargets.firstOrNull {it.key==target.session.key && it.server.endpoint==server.endpoint}
            ?.tabItems?.firstOrNull {it.id==target.tab.id} ?: return false
        if(label==null && (target.tab.blocks==null || target.tab.blocks!=latest.blocks) ||
            label!=null && terminalLabelError(label)!=null || sidebarTabPending!=null) return false
        val state=client.state.value
        if(server.id==activeServerId && target.session.session.id==state.selectedSession) {
            if(label!=null) return client.editTerminal(state.selectedSession,latest.id,latest.id,"rename_tab",label)
            if(!state.connected || state.creating || client.navigationRequest.pending) return false
            client.closeTab(state.selectedSession,latest.id,target.tab.blocks.orEmpty())
            return true
        }
        val action=if(label!=null) "label" to label else "blocks" to org.json.JSONArray(target.tab.blocks)
        return sendSidebarTabAction(client,target,action)
    }

    internal fun moveSidebarTab(target: SidebarTabTarget,before: String?): Boolean {
        val server=target.session.server
        val client=connections[server.id]?.takeIf {it.savedEndpoint==server.endpoint} ?: return false
        val latest=sessionTargets.firstOrNull {it.key==target.session.key && it.server.endpoint==server.endpoint}
            ?.tabItems?.map {it.id} ?: return false
        val order=moveTabBefore(latest,target.tab.id,before) ?: return false
        if(order==latest) return false
        if(server.id==activeServerId && client.state.value.selectedSession==target.session.session.id) {
            return client.moveTab(target.tab.id,before)
        }
        return sendSidebarTabAction(client,target,"before" to before.orEmpty())
    }

    private fun sendSidebarTabAction(client: RexConnection,target: SidebarTabTarget,action: Pair<String,Any>): Boolean {
        if(sidebarTabPending!=null) return false
        val request=++sidebarTabRequest
        if(!client.editSidebarTab(target,request,action)) return false
        sidebarTabPending=target.session.server.id to request
        return true
    }

    internal fun clearSessionActionError() {sessionActionError=""}

    internal fun renameSession(target: SessionTarget,label: String): Boolean {
        if(closingSessionKey.isNotBlank() || renamingSessionKey.isNotBlank()) return false
        sessionActionError=""
        sessionNameError(label)?.let {sessionActionError=it;return false}
        val current=sessionTargets.firstOrNull {it.key==target.key && it.server.endpoint==target.server.endpoint}
        if(current==null) {sessionActionError="That session is no longer available";return false}
        renameServerId=target.server.id;renameSessionId=target.session.id;renameLabel=label.trim();renamingSessionKey=target.key
        if(connections[target.server.id]?.renameSession(target.session.id,renameLabel)!=true) {
            renamingSessionKey="";sessionActionError="Wait for the server to finish its current operation, then try again.";return false
        }
        return true
    }
    internal fun closeSession(target: SessionTarget) {
        if(closingSessionKey.isNotBlank() || renamingSessionKey.isNotBlank()) return
        sessionActionError=""
        val current=sessionTargets.firstOrNull {it.key==target.key && it.server.endpoint==target.server.endpoint}
        if(current==null) {sessionActionError="That session is no longer available";return}
        closingSessionKey=target.key;closingServerId=target.server.id;closingSessionId=target.session.id
        if(connections[target.server.id]?.closeSession(target.session.id)!=true) {
            closingSessionKey="";sessionActionError="Wait for the server to finish its current operation, then try again."
        }
    }
    internal fun jumpLastSession() {
        if(sessionTargets.any {it.key==lastSessionKey}) selectSessionTarget(lastSessionKey)
        else activeClient.jumpLastSession()
    }
    internal fun refreshSessionDetails() {connections.values.filter {it.state.value.connected}.forEach {it.refreshSessionDetails()}}
    private fun persist() {updateSessionTargets();if(paneCatalogVisible) updatePaneCatalog();preferences.edit {
        putString("servers",SavedServers.encode(servers));putString("active_server",activeServerId)
        putStringSet("connected_servers",desired)
    };if(foreground && BackgroundAlerts.foreground.value) BackgroundAlerts.reconcile(getApplication())}
    fun connectServer(id: String,select: Boolean=true,onPermissionRequired: ()->Unit={}) {
        val profile=servers.firstOrNull {it.id==id} ?: return
        val client=connection(profile)
        if(select && activeServerId!=id) {
            rememberLastSession();serverSwitchSerial++
            activeClient.releaseControl();activeClient.visible=false
            client.visible=true;activeServerId=id;activeClient=client
        }
        desired=desired+id;persist()
        startServer(profile,client,onPermissionRequired=onPermissionRequired)
    }

    private fun startServer(profile: ServerProfile,client: RexConnection,resume: Boolean=false,retry: Boolean=false,
        manualRetry: Boolean=false,
        onPermissionRequired: ()->Unit={}) {
        if(!foreground) return
        val id=profile.id
        networkChecks.remove(id)?.cancel()
        networkChecks[id]=viewModelScope.launch {
            if(NetworkSettings.requiresLocalNetworkPermission(profile.endpoint,NetworkSettings.route(profile.endpoint))) {
                localNetworkBlocked=localNetworkBlocked+id
                resetConnectionFeedback(id)
                if(client.state.value.phase in listOf("connected","connecting","reconnecting","paused")) client.pause()
                onPermissionRequired()
            } else {
                val wasBlocked=needsLocalNetwork(id)
                localNetworkBlocked=localNetworkBlocked-id
                if(retry) resetConnectionFeedback(id)
                if(manualRetry) manualRetries += id
                updateConnectionFeedbackTimer(id,if(manualRetry) "reconnecting" else client.state.value.phase)
                when {
                    client.state.value.phase in listOf("disconnected","error","preview") -> {
                        if(resume || wasBlocked) client.resume()
                        client.connect(profile.endpoint)
                    }
                    resume || client.state.value.phase=="paused" -> client.resume()
                    retry -> client.retryNow()
                }
            }
        }
    }

    internal fun retryServer(id: String, manual: Boolean = false) {
        if(id !in desired) return
        val profile=servers.firstOrNull {it.id==id} ?: return
        startServer(profile,connection(profile),retry=true,manualRetry=manual)
    }

    internal fun localNetworkPermissionGranted() {
        localNetworkBlocked.forEach {id->retryServer(id)}
    }

    /** The legacy URL form also adds a new host without disconnecting existing ones. */
    fun connect(endpoint: String,onPermissionRequired: ()->Unit={}): String? = runCatching {
        val normalized=ServerProfile.normalizeEndpoint(endpoint)
        val existing=servers.firstOrNull {it.endpoint==normalized}
        if(existing!=null) connectServer(existing.id,onPermissionRequired=onPermissionRequired)
        else saveServer(null,"",normalized,onPermissionRequired=onPermissionRequired)?.let {throw IllegalArgumentException(it)}
    }.exceptionOrNull()?.message

    internal fun forwardServers(): List<ForwardServer> {
        val knownSessions=sessionTargets
        return servers.map {server->
        val state=connections[server.id]?.state?.value
        ForwardServer(server,state?.selectedSession?.takeIf {it.isNotBlank()} ?: knownSessions.firstOrNull {it.server.id==server.id}?.session?.id.orEmpty(),serverStatuses[server.id]?.connected==true)
        }
    }
    internal fun validateHostEndpoint(id: String?,endpoint: String): String? =
        "That remote host is already saved".takeIf {servers.any {it.id!=id && it.endpoint==endpoint}}

    fun saveServer(id: String?,label: String,endpoint: String,icon: ServerIcon?=null,onPermissionRequired: ()->Unit={}): String? = runCatching {
        val profile=ServerProfile.create(label,endpoint,id ?: java.util.UUID.randomUUID().toString(),icon ?: servers.firstOrNull {it.id==id}?.icon ?: ServerIcon.GLOBE)
        validateHostEndpoint(id,profile.endpoint)?.let {throw IllegalArgumentException(it)}
        val old=servers.firstOrNull {it.id==profile.id}
        if(old!=null && old.endpoint!=profile.endpoint) {
            PortForwards.forgetServer(getApplication(),old.id)
            images.forget(old.id)
            cancelSidebarTabAction(old.id)
            connections.remove(old.id)?.let {it.releaseControl();it.disconnect();it.close()}
            observers.remove(old.id)?.cancel();serverStatuses=serverStatuses-old.id
            resetConnectionFeedback(old.id)
        }
        servers=if(old==null) servers+profile else servers.map {if(it.id==profile.id) profile else it}
        if(old!=null && old.endpoint!=profile.endpoint) NetworkSettings.forget(old.endpoint,servers.map {it.endpoint})
        persist()
        val client=connection(profile)
        if(activeServerId==profile.id) {activeClient=client;client.visible=true}
        connectServer(profile.id,onPermissionRequired=onPermissionRequired)
        updateActivity()
    }.exceptionOrNull()?.message

    fun disconnectServer(id: String) {
        cancelSidebarTabAction(id)
        resetConnectionFeedback(id)
        networkChecks.remove(id)?.cancel()
        localNetworkBlocked=localNetworkBlocked-id
        desired=desired-id;persist()
        connections[id]?.let {it.releaseControl();it.disconnect()}
    }
    fun forgetServer(id: String) {
        PortForwards.forgetServer(getApplication(),id)
        servers.firstOrNull {it.id==id}?.let {profile->NetworkSettings.forget(profile.endpoint,servers.filter {it.id!=id}.map {it.endpoint})}
        images.forget(id)
        promptDrafts.keys.removeAll {it.server==id}
        if(activeServerId==id) serverSwitchSerial++
        disconnectServer(id)
        observers.remove(id)?.cancel();connections.remove(id)?.close()
        servers=servers.filterNot {it.id==id};serverStatuses=serverStatuses-id
        if(activeServerId==id) {
            activeServerId=servers.firstOrNull()?.id.orEmpty()
            activeClient=connection(activeServer);activeClient.visible=true
        }
        persist()
    }
    fun previewServer(id: String) {
        if(id!=activeServerId) return
        networkChecks.remove(id)?.cancel()
        localNetworkBlocked=localNetworkBlocked-id
        desired=desired-id;persist();activeClient.preview()
    }
    fun updateTerminalTheme(value: TerminalPalette) {palette=value;connections.values.forEach {it.updateTerminalTheme(value)}}
    fun changeAppearance(value: Appearance) {appearance=value;preferences.edit {putString("appearance",value.name)}}
    private var pausedAt=0L
    fun pause() {
        pausedAt=android.os.SystemClock.elapsedRealtime();foreground=false;updateActivity();networkJob?.cancel();networkChecks.values.forEach {it.cancel()};networkChecks.clear();networkMonitor.stop()
        connectionFeedbackTimers.keys.toList().forEach(::resetConnectionFeedback)
        timedOutConnections=emptySet()
        connections.forEach {(id,client)->client.pause(backgroundConnectionMinutes,if(backgroundAlerts && id in desired) id else "")}
    }
    fun resume() {
        // Re-STUN only after a real absence (the device may have slept), never on a cold start or a quick switch.
        if(pausedAt>0 && android.os.SystemClock.elapsedRealtime()-pausedAt>=WAKE_AFTER_MS) NetworkSettings.wake()
        foreground=true;networkMonitor.start();LocalNetworkPermission.refresh(getApplication())
        connections.forEach {(id,client)->
            val profile=servers.firstOrNull {it.id==id}
            if(profile!=null && id in desired) startServer(profile,client,resume=true) else client.resume()
        }
        tryOpenAlert();BackgroundAlerts.reconcile(getApplication())
    }
    override fun onCleared() {images.close();preferences.unregisterOnSharedPreferenceChangeListener(alertsListener);networkJob?.cancel();networkMonitor.stop();observers.values.forEach {it.cancel()};connections.values.forEach {it.close()}}
}
