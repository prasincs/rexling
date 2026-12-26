package dev.shulhi.rex

import dev.shulhi.rex.metrics.Metrics
import dev.shulhi.rex.metrics.Screen
import com.kyant.backdrop.backdrops.layerBackdrop
import dev.chrisbanes.haze.HazeState

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.Manifest
import android.animation.ValueAnimator
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.ui.platform.LocalContext
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import java.lang.ref.WeakReference

class MainActivity : ComponentActivity() {
    private val model: RexModel by viewModels()
    private var launchTerminal: WeakReference<TerminalView>? = null
    private var launchCursorVisible by mutableStateOf(false)
    private var launchLoadingPosition: LaunchLoadingPosition? = null
    private var launchLatestTarget: (() -> LaunchCursor?)? = null
    private val recordLaunchLatestTarget: (() -> LaunchCursor?) -> Unit = { launchLatestTarget = it }
    private val recordLaunchLoadingPosition: (LaunchLoadingPosition) -> Unit = { launchLoadingPosition = it }
    private var stopLaunchReveal: (() -> Unit)? = null
    private var stopConnectionWarp: (() -> Unit)? = null

    private fun setLaunchTerminal(view: TerminalView?) {
        if (launchTerminal?.get() !== view) launchTerminal = view?.let { WeakReference(it) }
    }

    private fun latestLoadingCursor(): LaunchCursor? {
        val terminal = launchTerminal?.get()
        return if (terminal?.isAttachedToWindow == true && model.activeClient.displayLayout.value.below) {
            launchLatestTarget?.invoke()
        } else null
    }

    private fun terminalLoading(): Boolean {
        val state = model.activeClient.state.value
        val feedback = model.hostConnectionFeedback(model.activeServerId, ServerStatus(state.phase, state.error))
        return model.activeConnectionRequested && (feedback == null || feedback.kind.working) && when (state.phase) {
                "disconnected", "paused", "connecting", "reconnecting" -> true
                else -> state.connected && (state.sessions.isNotEmpty() || state.selectedBlock.isNotBlank()) &&
                    launchTerminal?.get()?.let { it.isAttachedToWindow && it.screen != null } != true
            }
    }

    private fun setLoadingCursorVisible(visible: Boolean) {
        launchCursorVisible = visible
        if (!visible) {
            launchLoadingPosition = null
        }
    }

    private fun warpConnectionCursor(client: RexConnection) {
        if (launchCursorVisible || model.activeClient !== client) return
        val position = launchLoadingPosition?.takeUnless { it.openingTerminal } ?: return
        fun liveTerminal(): TerminalView? =
            launchTerminal?.get()?.takeIf { model.activeClient === client && client.hasLiveDisplay(it) }
        stopConnectionWarp = startConnectionCursorWarp(
            position,
            terminalCursor = { liveTerminal()?.launchCursor() },
            latestCursor = { if (liveTerminal() != null) latestLoadingCursor() else null },
            hasScrollback = { model.activeClient === client && client.displayLayout.value.below },
            terminalPending = {
                model.activeClient === client && (terminalLoading() ||
                    client.state.value.connected && client.state.value.selectedBlock.isNotBlank() && liveTerminal() == null)
            },
            loadingPosition = { launchLoadingPosition },
            onVisibleChange = {
                setLoadingCursorVisible(it)
                if (!it) stopConnectionWarp = null
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StartupTrace.mark("MainActivity.onCreate")
        runCatching {dev.shulhi.rex.metrics.FrameStats.attach(window)}
        window.decorView.let {decor->
            decor.viewTreeObserver.addOnDrawListener(object: android.view.ViewTreeObserver.OnDrawListener {
                override fun onDraw() {StartupTrace.firstFrame();decor.post {decor.viewTreeObserver.removeOnDrawListener(this)}}
            })
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopLaunchReveal = installLaunchReveal(
            accentColor = {
                val dark = when (model.appearance) {
                    Appearance.SYSTEM -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                        Configuration.UI_MODE_NIGHT_YES
                    Appearance.DARK -> true
                    Appearance.LIGHT -> false
                }
                model.theme(dark).terminal.accent
            },
            terminalCursor = { launchTerminal?.get()?.launchCursor() },
            latestCursor = ::latestLoadingCursor,
            hasScrollback = { model.activeClient.displayLayout.value.below },
            terminalPending = ::terminalLoading,
            loadingPosition = { launchLoadingPosition },
            onVisibleChange = ::setLoadingCursorVisible,
        )
        StartupTrace.section("RexModel + alerts") {consumeAlert(intent)}
        StartupTrace.mark("setContent")
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            val dark=when(model.appearance) {Appearance.SYSTEM->isSystemInDarkTheme();Appearance.DARK->true;Appearance.LIGHT->false}
            val immersive=model.immersiveStatusBar
            LaunchedEffect(immersive) {window.applyImmersiveStatusBar(immersive)}
            CompositionLocalProvider(
                LocalImmersiveStatusBar provides immersive,
                LocalLaunchCursorVisible provides launchCursorVisible,
                LocalLaunchLoadingPosition provides recordLaunchLoadingPosition,
                LocalLaunchLatestTarget provides recordLaunchLatestTarget,
            ) {
                WithAppZoom(model.appZoomLevels) {
                    RexThemeTransition(dark,model.theme(dark),model.glassEffects,model.overlayGlassLevels.forAppearance(dark)) { displayedDark ->
                        SideEffect {WindowCompat.getInsetsController(window,window.decorView).isAppearanceLightStatusBars=!displayedDark}
                        RexApp(model,::setLaunchTerminal,::warpConnectionCursor)
                    }
                }
            }
        }
    }
    private fun consumeAlert(intent: Intent?) {
        AlertDestinations(BackgroundAlerts.preferences(this)).consume(intent?.data)?.let(model::openAlert)
        intent?.data=null
    }
    override fun onNewIntent(intent: Intent) {super.onNewIntent(intent);consumeAlert(intent)}
    override fun onWindowFocusChanged(hasFocus: Boolean) {super.onWindowFocusChanged(hasFocus);Metrics.windowFocus(hasFocus);model.windowFocusChanged(hasFocus)}
    override fun onStart(){super.onStart();Metrics.activityStarted();BackgroundAlerts.foreground.value=true;model.resume()}
    override fun onResume(){super.onResume();Metrics.activityResumed()}
    override fun onPause(){Metrics.activityPaused();super.onPause()}
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {super.onTopResumedActivityChanged(isTopResumedActivity);Metrics.topResumed(isTopResumedActivity)}
    override fun onStop(){stopLaunchReveal?.invoke();stopConnectionWarp?.invoke();if(!isChangingConfigurations) BackgroundAlerts.foreground.value=false;model.pause();Metrics.activityStopped(isChangingConfigurations,isFinishing);super.onStop()}
}

internal const val DefaultAppZoom=100
internal const val AppZoomStep=5
internal val AppZoomRange=80..120
internal val LocalUnzoomedDensity=staticCompositionLocalOf<Density?> {null}

@Composable internal fun WithAppZoom(levels: Map<TabWidthClass,Int>,content: @Composable ()->Unit) {
    val percent=levels[currentTabWidth().first] ?: DefaultAppZoom
    val systemDensity=LocalDensity.current
    val zoomDensity=remember(systemDensity,percent) {
        if(percent==DefaultAppZoom) systemDensity
        else Density(systemDensity.density*(percent.toFloat()/DefaultAppZoom),systemDensity.fontScale)
    }
    // Native terminal text keeps its Android font metrics. Only the Compose UI uses this density.
    CompositionLocalProvider(LocalUnzoomedDensity provides systemDensity,LocalDensity provides zoomDensity,content=content)
}

private val LocalDeviceDark=compositionLocalOf<Boolean?> {null}

@Composable internal fun RexTheme(dark: Boolean,theme: AppTheme,content: @Composable ()->Unit) {
    val deviceDark=LocalDeviceDark.current ?: isSystemInDarkTheme()
    val configuration=LocalConfiguration.current
    val night=if(dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    val themedConfiguration=remember(configuration,night) {
        if((configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==night) configuration
        else Configuration(configuration).apply {
            uiMode=(uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
    }
    // Haze reads Compose's night mode, including when Appearance previews the other theme.
    CompositionLocalProvider(LocalTerminalPalette provides theme.terminal,LocalConfiguration provides themedConfiguration,
        LocalDeviceDark provides deviceDark) {
        MaterialTheme(colorScheme=rexColorScheme(dark,theme.ui),typography=SettingsType.material,content=content)
    }
}

@Composable internal fun RexThemeTransition(
    dark: Boolean,theme: AppTheme,glassEffects: Boolean,overlayGlassLevel: Int=0,
    modifier: Modifier=Modifier.fillMaxSize(),content: @Composable (Boolean)->Unit,
) {
    val requested=dark to theme
    var displayed by remember {mutableStateOf(requested)}
    var settling by remember {mutableStateOf(false)}
    val overlayAlpha=remember {Animatable(0f)}
    var overlayColor by remember {mutableStateOf(Color.Transparent)}
    val transitioning=settling || requested!=displayed
    LaunchedEffect(requested) {
        if(!transitioning) return@LaunchedEffect
        settling=true
        val animate=requested!=displayed && ValueAnimator.areAnimatorsEnabled()
        if(animate) {
            if(overlayAlpha.value==0f) {
                overlayColor=rexColorScheme(displayed.first,displayed.second.ui).background
            }
            overlayAlpha.animateTo(1f,tween(90,easing=LinearEasing))
        } else overlayAlpha.snapTo(0f)
        // Give HWUI a frame with the old backdrop sources and effects detached before changing colors.
        repeat(2) {withFrameNanos {}}
        displayed=requested
        // The new palette must render before glass starts capturing the workspace again.
        repeat(2) {withFrameNanos {}}
        settling=false
        if(animate) overlayAlpha.animateTo(0f,tween(180,easing=LinearOutSlowInEasing))
    }
    val detachGlass=transitioning || LocalThemeTransition.current
    CompositionLocalProvider(
        LocalThemeTransition provides detachGlass,
        LocalOverlayGlassLevel provides overlayGlassLevel,
        LocalGlassEffects provides (glassEffects && !detachGlass),
    ) {
        RexTheme(displayed.first,displayed.second) {
            Box(modifier) {
                content(displayed.first)
                Box(Modifier.matchParentSize().drawBehind {
                    val alpha=overlayAlpha.value
                    if(alpha>0f) drawRect(overlayColor.copy(alpha=alpha))
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun RexApp(model: RexModel,onLaunchTerminal: (TerminalView?)->Unit,onConnectionReady: (RexConnection)->Unit) {
    val client=model.activeClient
    val context=LocalContext.current
    var pendingPermission by remember {mutableStateOf<Pair<()->Unit,()->Unit>?>(null)}
    val localNetwork=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {granted->
        val pending=pendingPermission
        pendingPermission=null
        LocalNetworkPermission.refresh(context)
        if(granted) {
            model.localNetworkPermissionGranted()
            pending?.first?.invoke()
        } else pending?.second?.invoke()
    }
    DisposableEffect(Unit) {onDispose {pendingPermission?.second?.invoke();pendingPermission=null}}
    val requestLocalNetwork: LocalNetworkRequest = {onGranted,onDenied->
        if(LocalNetworkPermission.available(context)) {
            LocalNetworkPermission.refresh(context)
            model.localNetworkPermissionGranted()
            onGranted()
        }
        else if(pendingPermission!=null) onDenied()
        else {
            pendingPermission=onGranted to onDenied
            localNetwork.launch(LocalNetworkPermission.NAME)
        }
    }
    val sidebarNavigation=rememberSidebarNavigationState()
    // Switching hosts replaces RexWorkspace, so keep the sidebar request above its host key.
    var sidebarNewSessionHost by rememberSaveable {mutableStateOf<String?>(null)}
    CompositionLocalProvider(LocalKeepScreenAwake provides model.keepScreenAwake) {
        key(model.activeServerId) {
            RexWorkspace(model,client,requestLocalNetwork,onLaunchTerminal,onConnectionReady,sidebarNavigation,
                onSidebarNewSession={server->
                    model.connectServer(server,onPermissionRequired={requestLocalNetwork({}, {})})
                    sidebarNewSessionHost=server.takeIf {it==model.activeServerId}
                },
                onSidebarNewSessionOpened=if(sidebarNewSessionHost==model.activeServerId) ({sidebarNewSessionHost=null}) else null,
            )
        }
    }
    if(model.notificationNotice.isNotBlank()) AlertDialog(onDismissRequest={model.notificationNotice=""},title={Text("Notification")},text={Text(model.notificationNotice)},confirmButton={TextButton(onClick={model.notificationNotice=""}) {Text("OK")}})
}

private data class TerminalCloseTarget(val session: String,val id: String,val label: String,val tab: Boolean,val blocks: List<String>)

private data class TabRenameRequest(val target: TerminalRenameTarget,val save: (String)->Boolean)

private enum class WorkspaceDrawer(val settingsCategory: SettingsCategory?=null) {
    ACTIONS, QUICK_ACTIONS, PREFERENCES, ALERTS, NETWORK, SSH_KEYS,
    NEOVIM, KEYBOARD, CONTROL, FORWARDS, SERVERS, ADD_SERVER, SCAN_SERVER, PANES, ALL_PANES, NEW_SESSION,
    APPEARANCE(SettingsCategory.APPEARANCE), SETTINGS_LAYOUT(SettingsCategory.WORKSPACE),
    SETTINGS_KEYBOARD(SettingsCategory.KEYBOARD), SETTINGS_CONNECTIONS(SettingsCategory.CONNECTIONS),
    SETTINGS_ADVANCED(SettingsCategory.ADVANCED), ABOUT(SettingsCategory.ABOUT),
}

private val settingsSections=SettingsCategory.entries.map {category->
    WorkspaceDrawer.entries.first {it.settingsCategory==category} to category
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun RexWorkspace(model: RexModel,client: RexConnection,requestLocalNetwork: LocalNetworkRequest,
    onLaunchTerminal: (TerminalView?)->Unit,onConnectionReady: (RexConnection)->Unit,sidebarNavigation: SidebarNavigationState,
    onSidebarNewSession: (String)->Unit,onSidebarNewSessionOpened: (()->Unit)?,
) {
    val state by client.chromeState.collectAsState()
    val connectionRequested=model.activeConnectionRequested
    val localNetworkBlocked=model.needsLocalNetwork(model.activeServerId)
    val connectionNotice=model.hostConnectionFeedback(model.activeServerId,ServerStatus(state.phase,state.error))
        .takeIf {model.servers.isNotEmpty()}
    val navigation=client.navigationRequest
    val displayedSession=navigation.session ?: state.selectedSession
    val currentSessionKey=sessionKey(model.activeServerId,displayedSession)
    val offlineHosts=model.servers.filter { (model.serverStatuses[it.id] ?: ServerStatus()).offline }.map {it.id}.toSet()
    val sessionLabel=state.sessions.firstOrNull {it.id==displayedSession}?.label
    val sessionStrip=SessionCatalog.strip(model.sessionTargets,SessionTarget(model.activeServer,
        SessionItem(displayedSession,sessionLabel ?: if(state.connected) "No session" else connectionNotice?.kind?.title ?: state.phase)))
    val displayedBlock=navigation.block ?: state.selectedBlock
    val changingSession=navigation.session!=null && navigation.session!=state.selectedSession
    val windows=if(changingSession) emptyList() else client.orderedWindows(state)
    val serverWindow=windows.firstOrNull {w->w.blocks.any {it.id==displayedBlock}} ?: windows.firstOrNull {it.blocks.isNotEmpty()}
    var previewRestore by remember(client,displayedSession,serverWindow?.id) {mutableStateOf<String?>(null)}
    val restoringPreview=previewRestore?.takeIf {it==navigation.block}
    // A cached preview can start opening while Rex confirms the restore. Navigation
    // keeps input disabled and drops this projection if the restore fails.
    val window=remember(serverWindow,restoringPreview) {serverWindow?.previewFloatingRestore(restoringPreview)}
    val activeWindowId=window?.id.orEmpty()
    val ready=state.connected && !navigation.pending && !state.creating
    val currentWorkspace=WorkspaceVisit(model.activeServerId,displayedSession,activeWindowId)
    SideEffect {
        if(ready && displayedSession.isNotBlank() && window?.blocks?.any {it.id==state.selectedBlock}==true)
            model.recentWorkspace.visit(currentWorkspace)
    }
    val confirmedSessionKey=sessionKey(model.activeServerId,state.selectedSession)
    val previousWorkspace=model.recentWorkspace.previous?.takeIf {previous->
        if(previous.sessionKey==confirmedSessionKey)
            state.windows.any {it.id==previous.tab && it.visiblePanes().isNotEmpty()}
        else model.sessionTargets.any {it.key==previous.sessionKey}
    }
    val switchWorkspace: (()->Unit)?=previousWorkspace?.let {previous->
        {
            if(ready) {
                if(previous.sessionKey==currentSessionKey) client.selectWindow(previous.tab)
                else model.selectSessionTarget(previous.sessionKey)
            }
        }
    }
    var dismissedUndo by remember(client) {mutableLongStateOf(0)}
    val keyTarget=client.keyTarget()
    val terminalHaze=remember {HazeState()}
    val workspaceHaze=remember {HazeState()}
    val windowLiquidBackdrop=rememberWindowLiquidBackdrop()
    val keyboardPopupBackdrop=rememberKeyboardPopupBackdrop(workspaceHaze,windowLiquidBackdrop)
    val headerHaze=remember {HazeState()}
    var wheelBackdrop by remember {mutableStateOf(false)}
    var ownerBackdrop by remember {mutableStateOf(false)}
    var tabMenuVisible by remember {mutableStateOf(false)}
    val palette=LocalTerminalPalette.current
    var endpoint by rememberSaveable {mutableStateOf(client.savedEndpoint)}
    var drawers by rememberSaveable {mutableStateOf(emptyList<WorkspaceDrawer>())}
    val drawer=drawers.lastOrNull()
    val fullPagePreferences=drawers.firstOrNull()==WorkspaceDrawer.PREFERENCES
    val drawerState=rememberSaveableStateHolder()
    fun pushDrawer(child: WorkspaceDrawer) {if(drawers.lastOrNull()!=child) drawers=drawers+child}
    fun popDrawer() {
        val current=drawers.lastOrNull() ?: return
        drawerState.removeState(current.name)
        drawers=drawers.dropLast(1)
    }
    fun closeDrawers() {
        drawers.forEach {drawerState.removeState(it.name)}
        drawers=emptyList()
    }
    var connectionError by remember {mutableStateOf<String?>(null)}
    var closeTarget by remember {mutableStateOf<TerminalCloseTarget?>(null)}
    var renameSessionTarget by remember {mutableStateOf<SessionTarget?>(null)}
    var closeSessionTarget by remember {mutableStateOf<SessionTarget?>(null)}
    var renameTab by remember {mutableStateOf<TabRenameRequest?>(null)}
    var sidebarCloseTab by remember {mutableStateOf<SidebarTabTarget?>(null)}
    var terminalView by remember {mutableStateOf<TerminalView?>(null)}
    val context=LocalContext.current
    // Which screen frame and latency metrics are attributed to (dev.shulhi.rex.metrics).
    val metricsScreen=when(drawers.lastOrNull()) {
        null -> if(closeTarget!=null) Screen.SHEET_OTHER else Screen.TERMINAL
        WorkspaceDrawer.SERVERS, WorkspaceDrawer.ADD_SERVER, WorkspaceDrawer.SCAN_SERVER -> Screen.SERVERS
        WorkspaceDrawer.PANES -> Screen.SWITCHER
        WorkspaceDrawer.ALL_PANES -> Screen.ALL_PANES
        WorkspaceDrawer.ACTIONS, WorkspaceDrawer.QUICK_ACTIONS, WorkspaceDrawer.FORWARDS, WorkspaceDrawer.NEW_SESSION -> Screen.SHEET_OTHER
        else -> Screen.SETTINGS
    }
    SideEffect {Metrics.screen(metricsScreen)}
    fun withUploadNetwork(action: ()->Unit,onDenied: ()->Unit={}) {
        requestLocalNetwork(action) {onDenied();model.images.notice="Allow local network access to connect to Rex."}
    }
    val showConnectionNotice=connectionNotice!=null
    val connectionCursorShowing=connectionNotice?.kind?.working==true
    var connectionCursorWasShowing by remember {mutableStateOf(false)}
    LaunchedEffect(connectionCursorShowing,state.connected) {
        if(connectionCursorWasShowing && !connectionCursorShowing && state.connected) onConnectionReady(client)
        connectionCursorWasShowing=connectionCursorShowing
    }
    fun retryConnection() {
        if(localNetworkBlocked) requestLocalNetwork({},{})
        else model.retryServer(model.activeServerId,manual=true)
    }
    val imageCommit: (android.net.Uri,()->Unit)->Boolean={uri,release->
        val target=model.imageTarget()
        if(target==null) model.attachImage(uri,target,release)
        else {withUploadNetwork({model.attachImage(uri,target,release)},release);true}
    }
    fun pasteClipboard(): Boolean = runCatching {
        pasteTerminalClipboard(context,{uri->imageCommit(uri,{})},client::paste)
    }.getOrElse {model.images.notice="Could not read the clipboard file. Try Attach file instead.";false}
    val photoPicker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {uri->
        val target=model.pendingImageTarget;model.pendingImageTarget=null
        if(uri!=null) withUploadNetwork({model.attachImage(uri,target)})
    }
    fun chooseImage() {
        val target=model.imageTarget()
        if(target==null) {model.images.notice="Take control of a pane before attaching a file.";return}
        model.pendingImageTarget=target
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    // Rex accepts any file type, so the document picker allows everything.
    val filePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {uri->
        val target=model.pendingImageTarget;model.pendingImageTarget=null
        if(uri!=null) withUploadNetwork({model.attachImage(uri,target)})
    }
    fun chooseFile() {
        val target=model.imageTarget()
        if(target==null) {model.images.notice="Take control of a pane before attaching a file.";return}
        model.pendingImageTarget=target
        filePicker.launch(arrayOf("*/*"))
    }

    DisposableEffect(client) {onDispose {model.setVisibleActivityPanes(null)}}
    val keyboardDensity=LocalDensity.current
    val keyboardInsets=WindowInsets.ime
    @OptIn(ExperimentalLayoutApi::class) val fitKeyboardViewport=keyboardViewportFits(keyboardInsets,WindowInsets.imeAnimationTarget)
    val keyboardVisible by remember(keyboardInsets,keyboardDensity) {derivedStateOf {keyboardInsets.getBottom(keyboardDensity)>0}}
    // Follow where the keyboard is heading, not its animated inset: the inset stays above zero until
    // the hide animation ends, which left the toolbar showing after the keyboard was gone.
    @OptIn(ExperimentalLayoutApi::class) val keyboardShown=WindowInsets.isImeVisible
    val toolbarHidden=model.toolbarWithKeyboardOnly && !keyboardShown
    val tabWidth=currentTabWidth()
    val fontSize=model.fontSizes.getValue(tabWidth.first)
    // Whether the bottom panel shows (it then takes the bottom inset), and whether the terminal row
    // instead extends under the gesture handle: side tabs with the key toolbar hidden.
    val panelShown=state.connected || state.phase=="preview" || client.hasScreen
    if(!panelShown || model.toolbarWithKeyboardOnly) AppGestureBarContrast(!palette.dark)
    val unfoldedFullScreen=isUnfoldedFullScreen()
    val paneOrientation=currentPaneOrientation()
    val multiplePanes=model.paneLayouts[paneOrientation]==true
    val hasHinge=remember(context) {context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)}
    val allowFloatingOverlay=unfoldedFullScreen && hasHinge
    val tabLayout=model.tabLayout(tabWidth.first)
    val compactSidebar=tabLayout.side && tabWidth.first!=TabWidthClass.WIDE
    var sidebarOpen by rememberSaveable(tabWidth.first,tabLayout.position,tabLayout.style) {
        mutableStateOf(compactSidebar && tabLayout.style==TabRailStyle.TITLES)
    }
    fun openQuickActions() {
        sidebarOpen=false
        pushDrawer(WorkspaceDrawer.QUICK_ACTIONS)
    }
    if(onSidebarNewSessionOpened!=null) {
        LaunchedEffect(Unit) {
            sidebarOpen=false
            pushDrawer(WorkspaceDrawer.NEW_SESSION)
            onSidebarNewSessionOpened()
        }
    }
    // A foldable's cover screen can fall in the medium tab width class.
    val squarePaneCorners=tabLayout.side || tabWidth.first==TabWidthClass.NARROW || (hasHinge && !unfoldedFullScreen)
    // From the setting, not the keyboard, so the layout keeps one mode while the keyboard animates.
    val extendUnderNav=panelShown && tabLayout.side && model.toolbarWithKeyboardOnly
    // Keep text and controls clear of the navigation area when the workspace extends under it.
    val navigationClearance=with(keyboardDensity) {
        val inset=WindowInsets.navigationBars.getBottom(this).toDp()
        when {
            !extendUnderNav || inset==0.dp -> 0.dp
            inset<40.dp -> 14.dp
            else -> inset+3.dp
        }
    }
    // The auto-hidden toolbar's unclipped height (divider + key row until measured). Written during its
    // measurement and read by the terminal's, so it is a plain holder rather than snapshot state.
    val toolbarHeight=remember(keyboardDensity) {intArrayOf(with(keyboardDensity) {1.dp.roundToPx()+45.dp.roundToPx()})}
    val blocks=window?.blocks ?: if(state.phase=="preview") listOf(BlockItem("preview","Terminal")) else emptyList()
    val compactHeaderMode=model.compactHeaderMode
    val keyboardHeader=compactHeaderMode!=CompactHeaderMode.NEVER && blocks.isNotEmpty()
    // The header is measured before the weighted workspace in the same layout pass.
    val headerHeightSaved=remember {intArrayOf(0)}
    val currentHeaderSavings: ()->Int={if(keyboardHeader) headerHeightSaved[0] else 0}
    val requested=window?.layout?.firstOrNull {it.id==displayedBlock}
    val visibleBlocks=window?.visiblePanes() ?: blocks
    val chosen=displayedBlock.takeUnless {it.isBlank() || requested?.minimized==true}
        ?: visibleBlocks.firstOrNull {it.id==state.selectedBlock}?.id.orEmpty().ifBlank {visibleBlocks.firstOrNull()?.id.orEmpty()}
    val tiles=if(multiplePanes && unfoldedFullScreen) multiPaneTiles(window,chosen,allowFloatingOverlay) else null
    val alignHeaderToRail=tabLayout.position==TabBarPosition.LEFT && blocks.isNotEmpty()
    val headerIconSlot=if(alignHeaderToRail) tabRailWidth(TabRailStyle.ICONS) else HeaderIconSlotWidth
    val showAllFloating=model.minimizeFloatingPanes || (allowFloatingOverlay && tiles!=null)
    val floating=window?.floatingPanes(minimizedOnly=!showAllFloating).orEmpty()
    val carouselBlocks=window?.carouselPanes(model.minimizeFloatingPanes,chosen) ?: blocks
    // Only keyboard-closed scrollback extends behind the header.
    val singlePaneHeader=keyboardHeader && tiles==null && carouselBlocks.isNotEmpty()
    val scrollbackHeaderPx=if(singlePaneHeader && !keyboardShown && !keyboardVisible) {
        with(LocalDensity.current) {24.dp.roundToPx()}
    } else 0
    val workspaceHeaderOverlap: ()->Int={scrollbackHeaderPx}
    val singlePane=if(window!=null && tiles==null && ready) carouselBlocks.firstOrNull {it.id==chosen} else null
    var showSinglePaneActions by remember(displayedSession,window?.id,singlePane?.id) {mutableStateOf(false)}
    LaunchedEffect(showSinglePaneActions) {
        if(showSinglePaneActions) {kotlinx.coroutines.delay(4000);showSinglePaneActions=false}
    }
    val activeFloating=window?.layout?.firstOrNull {it.id==chosen && it.floating && !it.minimized}
        ?.takeIf {pane->floating.any {it.id==pane.id}}
    val flushSinglePane=tabLayout.side && tiles==null
    val tiledNavigationClearance=if(tiles!=null) navigationClearance else 0.dp
    val singlePaneNavigationClearance=if(flushSinglePane) navigationClearance else 0.dp
    val bottomOverlayInset=if(keyboardShown) 0.dp else singlePaneNavigationClearance
    val floatingOverlay=if(allowFloatingOverlay && tiles!=null) window?.visibleFloatingPlacements().orEmpty()
        else emptyList()
    val floatingMotion=remember(client,displayedSession,window?.id) {FloatingPaneMotion()}
    LaunchedEffect(floatingMotion,floatingMotion.restoring) {
        val id=floatingMotion.restoring ?: return@LaunchedEffect
        kotlinx.coroutines.delay(3000)
        if(floatingMotion.restoring==id) floatingMotion.restoring=null
    }
    var dockFloatingPane by remember(displayedSession,window?.id) {mutableStateOf<String?>(null)}
    val controlled=state.controlled && ready && client.hasScreen
    fun showKeyboard() {if(!controlled) client.takeControl() else terminalView?.keyboard()}
    fun toggleKeyboard() {
        sidebarOpen=false
        if(controlled && keyboardVisible) terminalView?.hideKeyboard() else showKeyboard()
    }
    val keyboardAction: (@Composable ()->Unit)?=when {
        tabLayout.side -> ({
            TerminalKeyboardButton(controlled,ready,keyboardVisible,readable=state.connected,inputKey=keyTarget,
                onPaste={pasteClipboard()},onClick=::toggleKeyboard)
        })
        toolbarHidden -> ({
            ChromeButton(ChromeIcon.KEYBOARD,if(controlled) "Show keyboard" else "Take control and show keyboard",
                enabled=state.connected && state.selectedSession.isNotBlank(),onClick=::showKeyboard)
        })
        else -> null
    }
    val linkServer=model.activeServer
    var routeChoice by remember(currentSessionKey,chosen,linkServer.endpoint) {mutableStateOf<ForwardLink?>(null)}
    val paneObscured=routeChoice!=null || drawer!=null || model.activityVisible || closeTarget!=null || dockFloatingPane!=null
    val undoClose=state.undoClose?.takeIf {ready && !paneObscured && it.serial!=dismissedUndo}
    val zoomed=window?.zoomed.orEmpty()
    val activityPaneIds=remember(chosen,tiles,floatingOverlay,zoomed) {activityPaneCandidates(chosen,tiles,floatingOverlay,zoomed)}
    val liveBlock=state.selectedBlock.ifBlank {if(state.phase=="preview") "preview" else ""}
    val display=client.displayLayout.collectAsState()
    val headerScrollback by remember(client,display,chosen,liveBlock) {
        derivedStateOf {
            if(chosen==liveBlock) display.value.below else (client.paneFrames[chosen]?.scroll?.below ?: 0)>0
        }
    }
    var applicationHeaderScrollback by remember(displayedSession,chosen,singlePaneHeader) {mutableStateOf(false)}
    val scrollbackHaze=scrollbackHeaderPx>0 && (headerScrollback || applicationHeaderScrollback)
    // Frame contents change far more often than which panes have something on screen.
    val visibleActivityBlocks by remember(client,display,activityPaneIds,ready,paneObscured,state.selectedBlock) {
        derivedStateOf<Set<String>>(structuralEqualityPolicy()) {
            if(!ready || paneObscured) emptySet() else activityPaneIds.filterTo(mutableSetOf()) {id->
                id==state.selectedBlock && display.value.hasScreen || id in client.paneFrames
            }
        }
    }
    val activityServer=model.activeServer
    val activityBadges=remember(model.activitySources,activityServer,displayedSession,windows,visibleActivityBlocks) {
        ActivityBadgePolicy.route(model.activitySources,activityServer,displayedSession,windows,visibleActivityBlocks)
    }
    SideEffect {
        model.setVisibleActivityPanes(visibleActivityBlocks.takeIf {it.isNotEmpty()}?.let {
            WatchedPanes(activityServer.id,activityServer.endpoint,displayedSession,state.selectedBlock,it)
        })
    }
    fun openPane(id: String) {
        client.selectBlock(id,null,keepTiled=tiles!=null,restoreMinimized=true)
    }
    fun restoreFloating(id: String) {
        val placement=serverWindow?.layout?.firstOrNull {it.id==id && it.floating}
        if(placement!=null && (placement.minimized || tiles==null)) floatingMotion.restoring=id
        previewRestore=id.takeIf {placement?.minimized==true && it in client.paneFrames}
        openPane(id)
    }
    fun minimizeFloating(id: String) {
        val tab=window ?: return
        val pane=tab.layout.firstOrNull {it.id==id && it.floating && !it.minimized} ?: return
        val tiled=tab.tiledPanes().firstOrNull()
        val returnsToCarousel=tiled!=null && (!multiplePanes || !unfoldedFullScreen ||
            multiPaneTiles(tab,tiled.id,allowFloatingOverlay)==null)
        if(client.minimizeFloating(displayedSession,tab.id,pane)) {
            floatingMotion.capture(id,singlePane?.takeIf {it.id==id && returnsToCarousel})
        }
    }
    LaunchedEffect(navigation.pending) {
        if(!navigation.pending) previewRestore=null
    }
    LaunchedEffect(model.minimizeFloatingPanes) {
        if(model.minimizeFloatingPanes && activeFloating!=null && tiles==null)
            client.floatingNavigation.returnPane(displayedSession,window)?.let(client::selectBlock)
    }
    SideEffect {window?.let {client.floatingNavigation.remember(displayedSession,it,chosen)}}
    BackHandler(enabled=ready && !paneObscured && activeFloating?.layerId?.isNotBlank()==true) {
        activeFloating?.let {minimizeFloating(it.id)}
    }
    val canRevealCursor=!showConnectionNotice && (ready || state.phase=="preview") && chosen.isNotBlank() && chosen==liveBlock
    SideEffect {if(!canRevealCursor) onLaunchTerminal(null)}
    val incomingTabFrameReady={
        val cached=chosen in client.paneFrames
        val live=ready && chosen==liveBlock && display.value.hasScreen
        if(tiles==null) cached || live else ready && chosen==liveBlock && (cached || live)
    }
    // A cached pane can draw during navigation, but the accent should become visible
    // only once Rex has confirmed which pane is focused in the incoming tab.
    val tabFade=rememberTerminalTabFade(currentSessionKey,activeWindowId,
        durationMillis=if(tiles==null) 180 else PaneOutlineFadeMillis,
        easing=if(tiles==null) LinearOutSlowInEasing else LinearEasing,frameReady=incomingTabFrameReady)
    val terminalReveal=Modifier.terminalTabReveal(Color(palette.background),tabFade,tabLayout.position,incomingTabFrameReady)
    fun forwardLink(link: ForwardLink) {
        if(!ready || chosen!=liveBlock || displayedSession.isBlank()) {
            PortForwards.linkNotice=ForwardLinkNotice("offline","Port forwarding",
                error="Wait for this pane to connect before forwarding its link.")
            return
        }
        withUploadNetwork({
            if(model.servers.any {it.id==linkServer.id && it.endpoint==linkServer.endpoint})
                PortForwards.openLink(context,linkServer,displayedSession,link)
        })
    }
    fun openLinkRoute(link: ForwardLink,route: LinkRoute) {
        when(route) {
            LinkRoute.BROWSER->PortForwards.openBrowser(context,link.original)
            LinkRoute.FORWARD->forwardLink(link)
            LinkRoute.SERVER_LOCAL->forwardLink(link.serverLocal())
            LinkRoute.ASK->routeChoice=link
        }
    }
    routeChoice?.let {link->
        ForwardRouteDrawer(link,linkServer,remembered=PortForwards.rememberedRoute(linkServer,link)!=null,
            onDismiss={routeChoice=null},offline=linkServer.id in offlineHosts,hazeState=workspaceHaze,onRoute={route,remember->
                routeChoice=null
                PortForwards.rememberRoute(linkServer,link,route.takeIf {remember})
                openLinkRoute(link,route)
            })
    }
    fun closePaneTarget(block: BlockItem)=TerminalCloseTarget(state.selectedSession,block.id,
        (state.programs[block.id] ?: ProgramIdentity.Loading).paneTitle(block.label,state.titles[block.id].orEmpty()),false,listOf(block.id))
    fun closeTabTarget(tab: WindowItem): TerminalCloseTarget {
        val pane=client.tabPaneIndex(tab);val block=tab.blocks.getOrNull(pane)
        val program=state.programs[block?.id] ?: ProgramIdentity.Loading
        return TerminalCloseTarget(state.selectedSession,tab.id,program.tabTitle(tab.label,block?.label.orEmpty(),1,state.titles[block?.id].orEmpty()),true,tab.blocks.map {it.id})
    }
    LaunchedEffect(state.selectedSession) {closeTarget=null}
    LaunchedEffect(palette) { model.updateTerminalTheme(palette) }
    LaunchedEffect(state.connected,state.selectedSession,state.selectedBlock,state.windows,navigation.pending) {
        client.openPreferredTerminal();client.rememberCurrentTerminal()
    }
    LaunchedEffect(state.connected,state.selectedSession,window?.id,state.selectedBlock,carouselBlocks,tiles!=null) {
        if(tiles!=null) return@LaunchedEffect
        val blocks=carouselBlocks
        val index=blocks.indexOfFirst {it.id==state.selectedBlock}
        if(index>=0 && blocks.size>1) client.prefetchPanes(listOf(blocks[Math.floorMod(index-1,blocks.size)].id,blocks[(index+1)%blocks.size].id).distinct())
    }
    LaunchedEffect(ready,chosen,client.hasScreen) {if(ready) client.claimActivePane()}
    LaunchedEffect(controlled,terminalView) {
        if(controlled) {
            terminalView?.requestFocus()
            client.applySize()
        }
    }
    // A modal drawer holds window focus until it closes. Keep the keyboard request until the terminal can receive it.
    val windowFocused=LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(controlled,client.keyboardRequest,terminalView,displayedBlock,drawer,windowFocused) {
        val view=terminalView
        if(windowFocused && drawer==null && controlled && view!=null && client.keyboardRequest.isNotEmpty() && client.keyboardRequest==displayedBlock) {
            view.keyboard()
            client.keyboardShown()
        }
    }
    val chosenBlock=blocks.firstOrNull {it.id==chosen}
    val paneTitle=if(model.servers.isEmpty()) stringResource(R.string.app_name) else
        (state.programs[chosen] ?: ProgramIdentity.Loading).paneTitle(chosenBlock?.label.orEmpty(),state.titles[chosen].orEmpty())
    val captureTabMenu=rememberBackdropCapture(tabMenuVisible)
    val workspaceBackdrop=rememberBackdropCapture(tabMenuVisible || routeChoice!=null || (drawer!=null && !fullPagePreferences) || model.activityVisible || dockFloatingPane!=null || closeTarget!=null || renameTab!=null || sidebarCloseTab!=null || renameSessionTarget!=null || closeSessionTarget!=null)
    val captureKeyboardPopup=rememberBackdropCapture(keyboardPopupBackdrop.visiblePanels>0)
    val captureLiquidBackdrop=rememberBackdropCapture((windowLiquidBackdrop?.visibleSurfaces ?: 0)>0)
    val sidebarDrawerVisible=sidebarOpen && (!tabLayout.side || compactSidebar && blocks.isNotEmpty())
    val sidebarSide=if(tabLayout.side) tabLayout.position else TabBarPosition.LEFT
    if((workspaceBackdrop || sidebarDrawerVisible) && tiles!=null) DisposableEffect(client) {
        client.setMirrorObscured(true)
        onDispose {client.setMirrorObscured(false)}
    }
    val topCutout=if(model.immersiveStatusBar) workspaceTopCutout() else null
    val safety=WindowInsets.safeDrawing
    val immersiveTop=immersiveTopInsets()
    val workspaceInsets=if(model.immersiveStatusBar &&
        (topCutout!=null || WindowInsets.displayCutout.getTop(keyboardDensity)<=immersiveTop.getTop(keyboardDensity))) {
        safety.only(WindowInsetsSides.Horizontal).union(immersiveTop)
    } else safety.only(WindowInsetsSides.Top+WindowInsetsSides.Horizontal)
    // Keep the inset with the header before the IME starts. The glass and overlap
    // can then grow across both bars without changing the layout's inset ownership.
    val headerStatusInsets=workspaceInsets.only(WindowInsetsSides.Top)
        .takeIf {keyboardHeader && !model.immersiveStatusBar}
    val contentInsets=if(headerStatusInsets!=null) workspaceInsets.only(WindowInsetsSides.Horizontal) else workspaceInsets
    val tabActions: @Composable (Boolean,Boolean)->Unit={vertical,sidebar->
        TerminalActions(model.servers.isNotEmpty(),model.connectedCount>0,
            {sidebarOpen=false;model.showActivity(true)},
            {
                sidebarOpen=true
                if(keyboardVisible) terminalView?.hideKeyboard()
            },
            attentionCount=activityBadges.elsewhere,vertical=vertical,showSwitcher=!sidebar,
            keyboard=keyboardAction)
    }
    val railBackdrop=remember(tabLayout.position) {PaneSwipeBackdrop(tabLayout.position)}
    val swipeBackdrop=railBackdrop.takeIf {tabLayout.side && tiles==null && carouselBlocks.size>1}
    val sessionTreeActions=SessionTreeActions(model::refreshSessionTabs,
        openTab={target,tab->if(model.openSessionTab(target,tab)) {sidebarOpen=false;closeDrawers()}},
        newTab={target->if(model.createSessionTab(target)) {sidebarOpen=false;closeDrawers()}},
        newSession={server->
            sidebarOpen=false
            onSidebarNewSession(server.id)
        },
        moveTab=model::moveSidebarTab,
        renameSession={target->sidebarOpen=false;model.clearSessionActionError();renameSessionTarget=target},
        closeSession={target->sidebarOpen=false;model.clearSessionActionError();closeSessionTarget=target},
        tabActions={target->listOf(
            SwitcherRowAction("Rename tab",ChromeIcon.EDIT) {
                sidebarOpen=false
                renameTab=TabRenameRequest(TerminalRenameTarget(target.tab.id,target.tab.id,true,target.tab.label)) {
                    model.editSidebarTab(target,it)
                }
            },
            SwitcherRowAction("Close tab",ChromeIcon.CLOSE,enabled=target.tab.blocks!=null,destructive=true) {
                sidebarOpen=false;sidebarCloseTab=target
            },
        )})
    val sidebarActivity=remember(model.activitySources) {ActivityBadgePolicy.sidebarTabs(model.activitySources)}
    val tabRail: @Composable (Dp?,HazeState?)->Unit={drawerWidth,drawerBackdrop->
        val railStyle=when {
            drawerWidth!=null -> TabRailStyle.TITLES
            compactSidebar -> TabRailStyle.ICONS
            else -> tabLayout.style
        }
        TerminalTabRail(windows,activeWindowId,state.connected&&!state.creating&&!changingSession,
            {id->sidebarOpen=false;client.selectWindow(id)},client::tabPrograms,client::tabPaneIndex,
            sidebarSide,railStyle,paneTitle={w,pane->state.titles[w.blocks.getOrNull(pane)?.id].orEmpty()},paneWorking={w->w.blocks.any {it.id in state.workingBlocks}},
            onClose={sidebarOpen=false;closeTarget=closeTabTarget(it)},onMove=client::moveTab,reorderKey=displayedSession,
            paneProgress={w->state.terminalProgress[w.blocks.getOrNull(client.tabPaneIndex(w))?.id] ?: w.blocks.mapNotNull {state.terminalProgress[it.id]}.firstOrNull()},
            tabAttention={w->activityBadges.tabs[w.id] ?: 0},animateWorking=!workspaceBackdrop,
            onStyle={style->
                if(compactSidebar || !tabLayout.side) {
                    sidebarOpen=style==TabRailStyle.TITLES
                    if(sidebarOpen && keyboardVisible) terminalView?.hideKeyboard()
                } else model.changeTabLayout(tabWidth.first,tabLayout.copy(style=style))
            },extendUnderNav=extendUnderNav && drawerWidth==null,
            onNewTab={sidebarOpen=false;client.createTab()},windowWidthDp=tabWidth.second,
            onOpenPanes=if(railStyle==TabRailStyle.TITLES) ({sidebarOpen=false;pushDrawer(WorkspaceDrawer.PANES)}) else null,
            onSwitchWorkspace=switchWorkspace?.let {switch->{if(ready) {sidebarOpen=false;switch()}}},
            sessions=TabRailSessions(model.sessionTargets,currentSessionKey,{key->
                sidebarOpen=false;model.selectSessionTarget(key)
            },sessionTreeActions,sidebarActivity,model.servers,
                model.serverStatuses.filterValues {it.connected}.keys,currentHost=model.activeServer.id,sidebarNavigation=sidebarNavigation,
                offlineHosts=offlineHosts),
            paneDirectory={w,pane->state.directories[w.blocks.getOrNull(pane)?.id].orEmpty()},
            headerOverlap=workspaceHeaderOverlap,swipeBackdrop=railBackdrop.takeIf {drawerWidth==null},hazeState=terminalHaze,
            drawerWidth=drawerWidth,drawerBackdrop=drawerBackdrop,wideWidth=model.wideSidebarWidth,onWideWidth=model::changeWideSidebarWidth,
            menuHaze=workspaceHaze,onTabMenuVisible={tabMenuVisible=it}) {
            tabActions(railStyle==TabRailStyle.ICONS,true)
        }
    }
    fun openSettings() {
        terminalView?.hideKeyboard()
        closeDrawers()
        pushDrawer(WorkspaceDrawer.PREFERENCES)
        if(tabWidth.first==TabWidthClass.WIDE) pushDrawer(WorkspaceDrawer.APPEARANCE)
    }
    val noticeObstacles=remember {mutableStateMapOf<Any,Rect>()}
    val trackNoticeObstacles=PortForwards.linkNotice!=null || model.images.state!=null
    val showTransferLayer=trackNoticeObstacles || PortForwards.conflict!=null
    val showNeovimShortcuts=model.neovimShortcutsEnabled && ready && chosen==liveBlock &&
        chosen !in state.cachedPrograms && state.programs[chosen]?.kind==ProgramKind.NEOVIM && model.neovimShortcuts.isNotEmpty()
    val liquidOverlayBackdrop=rememberPaneControlBackdrop(carouselBlocks.isNotEmpty() &&
        (trackNoticeObstacles || undoClose!=null || showConnectionNotice || ownerBackdrop ||
            showSinglePaneActions || floating.isNotEmpty() || showNeovimShortcuts),Color(palette.background))
    CompositionLocalProvider(
        LocalWorkspaceNoticeObstacles provides noticeObstacles.takeIf {trackNoticeObstacles},
        LocalKeyboardPopupBackdrop provides keyboardPopupBackdrop,
        LocalDrawerLiquidBackdrop provides windowLiquidBackdrop,
        LocalWorkspaceLiquidBackdrop provides liquidOverlayBackdrop,
    ) {
    val liquidSource=if(captureLiquidBackdrop && LocalGlassEffects.current && !LocalThemeTransition.current)
        windowLiquidBackdrop?.source() ?: Modifier else Modifier
    SidebarWorkspace(sidebarSide,sidebarDrawerVisible,{sidebarOpen=false},drawer=tabRail,backdropSource=liquidSource) {
    Surface(Modifier.fillMaxSize()
        .then(if(captureTabMenu || (captureKeyboardPopup && keyboardPopupBackdrop.liquid==null) ||
            (palette.dark && model.glassEffects && workspaceBackdrop)) Modifier.captureHaze(workspaceHaze) else Modifier)
        .then(if(fullPagePreferences) Modifier.semantics {hideFromAccessibility()} else Modifier),
        color=MaterialTheme.colorScheme.background) {
        // The workspace leaves the navigation inset to the lowest element. imePadding consumes
        // the keyboard first so that element's navigation padding shrinks when the keyboard opens.
        if(model.servers.isEmpty()) {
            Box(Modifier.fillMaxSize().imePadding()) {
                EmptyServerContent(onAdd={pushDrawer(WorkspaceDrawer.ADD_SERVER)},
                    onScan={pushDrawer(WorkspaceDrawer.SCAN_SERVER)},onSettings=::openSettings)
                if(showTransferLayer) WorkspaceTransferNotices(terminalHaze)
            }
        } else Column(Modifier.fillMaxSize().windowInsetsPadding(contentInsets).imePadding()
            .then(if(panelShown) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))) {
            SessionHeader(sessionStrip,currentSessionKey,state.connected,model.sessionTargets.isNotEmpty(),
                blocks.map {state.programs[it.id] ?: ProgramIdentity.Loading},blocks.indexOfFirst {it.id==chosen}.coerceAtLeast(0),null,model::selectSessionTarget,model::jumpLastSession,
                serverIcons=model.sessionTargets.associate {it.key to it.server.icon}+(currentSessionKey to model.activeServer.icon),
                offlineSessions=model.sessionTargets.filter {it.server.id in offlineHosts}.map {it.key}.toSet()
                    .let {if(model.activeServer.id in offlineHosts) it+currentSessionKey else it},
                working=chosen in state.workingBlocks,title=paneTitle,directory=state.directories[chosen].orEmpty(),collapseForIme=keyboardInsets.takeIf {keyboardHeader},
                alwaysCompact=compactHeaderMode==CompactHeaderMode.ALWAYS,
                onHeaderHeightSaved={headerHeightSaved[0]=it},headerHaze=headerHaze.takeIf {scrollbackHaze},
                iconSlotWidth=headerIconSlot,topCutout=topCutout,modifier=Modifier.zIndex(1f)
                    .then(if(scrollbackHeaderPx>0 && !scrollbackHaze) Modifier.background(MaterialTheme.colorScheme.background) else Modifier),
                statusBarInsets=headerStatusInsets,scrollbackHaze=scrollbackHaze,menu={
                    ChromeButton(ChromeIcon.MORE,"Terminal menu") {pushDrawer(WorkspaceDrawer.ACTIONS)}
                })
            Box(Modifier.weight(1f).fillMaxWidth()
                .then(if(scrollbackHeaderPx>0) Modifier.underWorkspaceHeader(workspaceHeaderOverlap) else Modifier)
                .then(if(scrollbackHaze) Modifier.captureHaze(headerHaze) else Modifier)) {
                Column(Modifier.fillMaxSize()) {
                    if(!connectionRequested && state.phase=="disconnected" && !client.hasScreen) {
                        Surface(Modifier.padding(12.dp),shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface) {
                            Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.app_name),style=SettingsType.title)
                                Text(stringResource(R.string.app_subtitle),style=SettingsType.row,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Connect over Tailscale",fontWeight=FontWeight.SemiBold)
                                OutlinedTextField(endpoint,{endpoint=it},Modifier.fillMaxWidth(),label={Text("Rex server URL")},singleLine=true,
                                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri),shape=RoundedCornerShape(12.dp))
                                connectionError?.let {Text(it,color=MaterialTheme.colorScheme.error,style=SettingsType.detail)}
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    Button(onClick={connectionError=model.connect(endpoint) {requestLocalNetwork({}, {})}},
                                        enabled=endpoint.isNotBlank()){Text("Connect")}
                                    TextButton(onClick={pushDrawer(WorkspaceDrawer.SERVERS)}) {Text("Remote hosts")}
                                    TextButton(onClick={model.previewServer(model.activeServerId)}){Text("Try preview")}
                                }
                            }
                        }
                    }
                    if(blocks.isEmpty() && state.connected && !state.creating && state.sessions.isEmpty()) {
                        EmptySessionContent(model.activeServer.label,ready,{pushDrawer(WorkspaceDrawer.NEW_SESSION)},Modifier.weight(1f).fillMaxWidth())
                    }
                    if(state.error.isNotBlank() && !showConnectionNotice) Text(state.error,Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(10.dp),
                        color=MaterialTheme.colorScheme.onErrorContainer,style=SettingsType.detail,maxLines=3,overflow=TextOverflow.Ellipsis)
                    if(blocks.isNotEmpty()) Row(Modifier.weight(1f).fillMaxWidth()
                        .then(if(swipeBackdrop==null) Modifier else Modifier.clipToBounds())) {
                        if(tabLayout.position==TabBarPosition.LEFT) tabRail(null,null)
                        val paneCoordinates=remember {arrayOfNulls<LayoutCoordinates>(1)}
                        val viewLocation=remember {IntArray(2)}
                        val paneCornerSize=44.dp
                        val cornerSize=with(keyboardDensity) {paneCornerSize.toPx()}
                        val rightCorner=LocalLayoutDirection.current==LayoutDirection.Ltr
                        Box(Modifier.weight(1f).fillMaxHeight()
                            .windowInsetsPadding(WindowInsets(bottom=tiledNavigationClearance))
                            .onPlaced {floatingMotion.workspaceOrigin=it.positionInWindow()}
                            .then(if(singlePane==null) Modifier else Modifier.onGloballyPositioned {paneCoordinates[0]=it}
                                .semantics {
                                    if(!showSinglePaneActions) customActions=listOf(CustomAccessibilityAction("Show pane actions") {
                                        showSinglePaneActions=true;true
                                    })
                                })) {
                        val onView: (TerminalView)->Unit={view->
                            terminalView=view
                            view.onApplicationHeaderScrollback=if(singlePaneHeader) ({visible->
                                if(view===terminalView) applicationHeaderScrollback=visible
                            }) else null
                            if(canRevealCursor) onLaunchTerminal(view)
                            view.onPaneControlsTap=if(singlePane==null) null else tap@{x,y->
                                val coordinates=paneCoordinates[0]?.takeIf {it.isAttached} ?: return@tap false
                                view.getLocationInWindow(viewLocation)
                                val point=coordinates.windowToLocal(Offset(viewLocation[0]+x,viewLocation[1]+y))
                                val top=workspaceHeaderOverlap().toFloat()
                                val fromEnd=if(rightCorner) coordinates.size.width-point.x else point.x
                                val inCorner=fromEnd>=0 && fromEnd<cornerSize && point.y>=top && point.y<top+cornerSize
                                if(inCorner) showSinglePaneActions=true
                                inCorner
                            }
                            view.onForwardLink={link->if(link.loopback) forwardLink(link) else routeChoice=link}
                            view.onOpenLink={url->
                                val remotePath=TerminalLinks.filePath(url)
                                val link=ForwardLink.parse(url)
                                if(remotePath!=null) {
                                    if(ready && chosen==liveBlock && displayedSession.isNotBlank()) {
                                        model.downloads.offer(FileDownloadTarget(model.activeServer,displayedSession,chosen,remotePath))
                                    } else model.downloads.notice="Wait for this pane to connect before downloading its file."
                                }
                                else if(link==null) PortForwards.openBrowser(context,url)
                                else openLinkRoute(link,PortForwards.rememberedRoute(linkServer,link)
                                    ?: PortForwards.tapRoute(linkServer.endpoint,link))
                            }
                        }
                        val captureTerminal=floating.isNotEmpty() || wheelBackdrop || ownerBackdrop || showConnectionNotice ||
                            model.images.state!=null || PortForwards.linkNotice!=null || undoClose!=null || showSinglePaneActions
                        if(carouselBlocks.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                            Text("Floating panes minimized",style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        else if(tiles!=null && window!=null) MultiPaneLayout(
                            client,displayedSession,window.id,tiles,chosen,liveBlock,controlled,state.programs,state.mirrorWaiting,
                            fontSize,onFocus={id,grid->client.selectBlock(id,grid,keepTiled=true)},
                            onView=onView,onImage=imageCommit,onPaste=::pasteClipboard,imeEnterSubmits=model.enterSubmits,
                            keyboardChrome={if(model.toolbarWithKeyboardOnly) toolbarHeight[0] else 0},
                            headerHeightSaved=currentHeaderSavings,fitToKeyboard=fitKeyboardViewport,
                            extendsUnderNavigation=extendUnderNav,hazeState=terminalHaze,captureBackdrop=captureTerminal,
                            bottomPaddingDp=if(floating.isNotEmpty()) 28 else 6,navigationClearance=tiledNavigationClearance,
                            splits=window.splits,zoomed=window.zoomed,paneActionsEnabled=ready,
                            otherOwnedBlocks=state.otherOwnedBlocks,
                            floatingPanes=floatingOverlay,allowFloat=allowFloatingOverlay && tiles.size>1,
                            onMinimizeFloating=::minimizeFloating,onDockFloating={dockFloatingPane=it},
                            onClosePane={id->blocks.firstOrNull {it.id==id}?.let {closeTarget=closePaneTarget(it)}},
                            floatingMotion=floatingMotion,tabOutlineOpacity={tabFade.value},typography=model.terminalTypography,
                            overlayLayer=liquidOverlayBackdrop,
                        )
                        else LiveTerminal(client,carouselBlocks,chosen,liveBlock,state.programs,controlled,fontSize,
                            client::type,client::scroll,client::wheel,client::takeControl,client::scrollToBottom,client::resize,::openPane,{pushDrawer(WorkspaceDrawer.PANES)},onView,
                            Modifier.fillMaxSize().then(terminalReveal)
                                .then(if(liquidOverlayBackdrop!=null) Modifier.layerBackdrop(liquidOverlayBackdrop) else Modifier),
                            floatingDock=floating.isNotEmpty(),paneLayout=window?.layout.orEmpty(),titles=state.titles,directories=state.directories,
                            hazeState=terminalHaze,captureBackdrop=captureTerminal,onImage=imageCommit,onPaste=::pasteClipboard,imeEnterSubmits=model.enterSubmits,
                            keyboardChrome={if(model.toolbarWithKeyboardOnly) toolbarHeight[0] else 0},
                            headerHeightSaved=currentHeaderSavings,fitToKeyboard=fitKeyboardViewport,
                            squareCorners=squarePaneCorners,extendsUnderNavigation=extendUnderNav,
                            navigationClearance=singlePaneNavigationClearance,bottomOverlayInset=bottomOverlayInset,floatingMotion=floatingMotion,swipeBackdrop=swipeBackdrop,
                            paneIndicatorStyle=model.paneIndicatorStyle,scrollbackHeaderPx=scrollbackHeaderPx,typography=model.terminalTypography)
                        if(showSinglePaneActions && window!=null && singlePane!=null) {
                            val placement=window.layout.firstOrNull {it.id==singlePane.id}
                            val tiledCount=window.layout.count {!it.floating}
                            PaneCornerActions(
                                Modifier.align(Alignment.TopEnd).offset {IntOffset(0,workspaceHeaderOverlap())}.padding(6.dp),
                                enabled=true,hazeState=terminalHaze,
                                onSplit={showSinglePaneActions=false;client.createPane(it,singlePane.id)},
                                onFloat=if(placement?.floating==false && tiledCount>1) ({
                                    showSinglePaneActions=false
                                    client.editTerminal(displayedSession,window.id,singlePane.id,"float_pane")
                                }) else null,
                                onDock=if(placement?.floating==true && tiledCount>0) ({showSinglePaneActions=false;dockFloatingPane=singlePane.id}) else null,
                                onClose={showSinglePaneActions=false;closeTarget=closePaneTarget(singlePane)},
                            )
                        }
                        if(connectionNotice!=null) ConnectionNotice(connectionNotice,::retryConnection,
                            Modifier.align(Alignment.TopCenter).offset {IntOffset(0,workspaceHeaderOverlap())}.padding(8.dp),
                            hazeState=terminalHaze)
                        if(tiles==null) OtherOwnerNotice(chosen,state.otherOwner && !controlled,ready,client.screenDimensions,{client.takeControl()},
                            otherOwnerNoticePosition(workspaceHeaderOverlap,if(showSinglePaneActions && singlePane!=null) paneCornerSize else 0.dp),
                            hazeState=terminalHaze,onVisibleChange={ownerBackdrop=it})
                        if(showNeovimShortcuts) {
                            NeovimShortcutButton(model.neovimShortcuts,keyTarget,controlled,
                                onChoose={item,target->client.neovimShortcut(item,target)},onCustomize={pushDrawer(WorkspaceDrawer.NEOVIM)},layout=model.neovimShortcutLayout,effect=model.neovimShortcutEffect,hapticsEnabled=model.neovimShortcutHaptics,hazeState=terminalHaze,onExpandedChange={wheelBackdrop=it},popupBackdrop=windowLiquidBackdrop,
                                modifier=Modifier.fillMaxSize(),position=model.neovimShortcutPosition,onPosition=model::moveNeovimShortcut,bottomInset=bottomOverlayInset+(if(floating.isNotEmpty() || carouselBlocks.size>1) 64.dp else 10.dp))
                        }
                        val minimizingId=floatingMotion.minimizing?.id
                        MinimizingFloatingPane(floatingMotion,window?.layout?.any {it.id==minimizingId && it.minimized}==true) {
                            tiles!=null || chosen.isBlank() || chosen in client.paneFrames ||
                                (chosen==liveBlock && display.value.hasScreen)
                        }
                        if(floating.isNotEmpty()) FloatingPaneDock(floating,activeFloating?.id,state.programs,state.titles,ready,
                            ::restoreFloating,{activeFloating?.let {minimizeFloating(it.id)}},Modifier.matchParentSize().padding(bottom=bottomOverlayInset),
                            directories=state.directories,hazeState=terminalHaze,onDockBounds={floatingMotion.dockBounds=it},
                            position=model.floatingDockPosition,onMove=model::moveFloatingDock,unread=activityBadges.panes,topOcclusion=workspaceHeaderOverlap)
                        }
                        if(tabLayout.position==TabBarPosition.RIGHT) tabRail(null,null)
                    } else Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp),contentAlignment=Alignment.Center) {
                        if(connectionNotice!=null) ConnectionNotice(connectionNotice,::retryConnection,host=model.activeServer)
                        else if(state.connected || !connectionRequested) Text(if(state.connected) "Choose a session, or start a new one." else "Your terminals, anywhere.",
                            fontFamily=MonoUi,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val railInset=if(blocks.isNotEmpty()) with(keyboardDensity) {railBackdrop.railWidth.toDp()} else 0.dp
                val undoClearance=if(tiles==null && carouselBlocks.size>1) paneIndicatorStripHeight+4.dp else 0.dp
                if(showTransferLayer) WorkspaceTransferNotices(terminalHaze,
                    endInset=if(tabLayout.position==TabBarPosition.RIGHT) railInset else 0.dp) {
                    model.images.state?.let {status->
                        ImageUploadOverlay(status,model.images::retry,model.images::cancel,
                            retryable=model.images.retryable,hazeState=terminalHaze)
                    }
                }
                undoClose?.let { close ->
                    ClosedTerminalNotice(
                        tab=close.tab,hazeState=terminalHaze,
                        onUndo={client.undoClose(close.serial)},onDismiss={dismissedUndo=close.serial},
                        modifier=Modifier.align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(
                            start=10.dp+if(tabLayout.position==TabBarPosition.LEFT) railInset else 0.dp,
                            end=10.dp+if(tabLayout.position==TabBarPosition.RIGHT) railInset else 0.dp,
                            bottom=12.dp+undoClearance,
                        ),
                    )
                }
                // Loading feedback must not resize the terminal grid during navigation.
                if((state.creating || navigation.pending) && !LocalLaunchCursorVisible.current)
                    LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp))

            }
            if(panelShown) {
                WorkspaceBottomBar(model,client,state,windows,activeWindowId,displayedSession,
                    tabLayout.side,extendUnderNav,changingSession,!workspaceBackdrop,activityBadges.tabs,
                    controlled,ready,keyboardVisible,keyTarget,toolbarHeight,
                    onCloseTab={closeTarget=closeTabTarget(it)},onPaste=::pasteClipboard,onKeyboard=::toggleKeyboard,
                    onQuickActions=::openQuickActions,
                    onSwitchWorkspace=switchWorkspace,
                    actions={tabActions(false,false)})
            }
        }
    }
    }
    }
    if(model.activityVisible) ActivitySheet(model.activitySources,model::refreshActivity,model::openActivity,onClose={model.showActivity(false)},onSeen=model::markActivitySeen,onMarkAll=model::markAllActivitySeen,hazeState=workspaceHaze)
    NetworkPrompts()
    if(model.images.notice.isNotEmpty()) AlertDialog(onDismissRequest={model.images.notice=""},title={Text("File upload")},text={Text(model.images.notice)},confirmButton={TextButton(onClick={model.images.notice=""}) {Text("OK")}})
    FileDownloadDialogs(model.downloads) {action->
        withUploadNetwork(action) {model.downloads.notice="Allow local network access to download from this server."}
    }
    val portForwardContent: @Composable (()->Unit)->Unit={onBack->
        PortForwardSheet(model.forwardServers(),model.activeServerId,workspaceHaze,onClose=onBack,onStart={id->
            val saved=PortForwards.items.firstOrNull {it.id==id}
            val target=model.forwardServers().firstOrNull {it.profile.id==saved?.serverId && it.profile.endpoint==saved.endpoint}
            if(saved!=null && target!=null && target.session.isNotBlank()) PortForwards.update(saved.copy(session=target.session,server=target.profile.label))
            withUploadNetwork({PortForwards.requestStart(context,id)})
        }) {target,host,port,local->
            withUploadNetwork({PortForwards.start(context,target.profile,target.session,host,port,local)})
        }
    }
    val settingsContent: @Composable (WorkspaceDrawer,()->Unit)->Unit={drawer,onBack->
        CompositionLocalProvider(
            LocalNestedDrawer provides (drawers.size>1),
            LocalFullPageSettings provides true,
        ) {
            drawerState.SaveableStateProvider(drawer.name) {
                if(drawer==WorkspaceDrawer.SSH_KEYS) SshKeysSheet(onClose=onBack,hazeState=workspaceHaze)
                if(drawer==WorkspaceDrawer.NETWORK) NetworkSheet(model.activeServer,state.connected,hazeState=workspaceHaze,
                    backgroundConnectionMinutes=model.backgroundConnectionMinutes,onBackgroundConnectionMinutes=model::changeBackgroundConnectionMinutes,
                    tailnetProfile=NetworkSettings.tailnetProfile(model.activeServer.endpoint)) {onBack()}
                if(drawer==WorkspaceDrawer.PREFERENCES) SettingsHome(settingsSections,::pushDrawer,onBack)
                if(drawer==WorkspaceDrawer.SERVERS) ServersSheet(model,requestLocalNetwork,hazeState=workspaceHaze,onDismiss=onBack)
                if(drawer==WorkspaceDrawer.FORWARDS) portForwardContent(onBack)
                val category=drawer.settingsCategory
                if(category!=null && category!=SettingsCategory.APPEARANCE && category!=SettingsCategory.ABOUT) PreferencesPage(
                    section=category,onAlerts={pushDrawer(WorkspaceDrawer.ALERTS)},
                    onRemoteHosts={pushDrawer(WorkspaceDrawer.SERVERS)},onPortForwards={pushDrawer(WorkspaceDrawer.FORWARDS)},
                    onNetwork={pushDrawer(WorkspaceDrawer.NETWORK)},onSshKeys={pushDrawer(WorkspaceDrawer.SSH_KEYS)},onClose=onBack,shortcutGesture=model.shortcutGesture,onShortcutGesture=model::changeShortcutGesture,
                    onNeovim={pushDrawer(WorkspaceDrawer.NEOVIM)},arrowJoystickEnabled=model.arrowJoystickEnabled,onArrowJoystick=model::changeArrowJoystick,
                    enterSubmits=model.enterSubmits,onEnterSubmits=model::changeEnterSubmits,
                    hideKeyboardAfterSending=model.hideKeyboardAfterSending,onHideKeyboardAfterSending=model::changeHideKeyboardAfterSending,
                    separateSendAndNewline=model.separateSendAndNewline,onSeparateSendAndNewline=model::changeSeparateSendAndNewline,
                    toolbarWithKeyboardOnly=model.toolbarWithKeyboardOnly,onToolbarWithKeyboardOnly=model::changeToolbarWithKeyboardOnly,
                    toolbarSystemColors=model.toolbarSystemColors,onToolbarSystemColors=model::changeToolbarSystemColors,
                    compactHeaderMode=model.compactHeaderMode,onCompactHeaderMode=model::changeCompactHeaderMode,
                    immersiveStatusBar=model.immersiveStatusBar,onImmersiveStatusBar=model::changeImmersiveStatusBar,
                    tabLayouts=model.tabLayouts,tabWidth=tabWidth,onTabLayout=model::changeTabLayout,
                    paneLayouts=model.paneLayouts,paneOrientation=paneOrientation,onPaneLayout=model::changePaneLayout,
                    paneIndicatorStyle=model.paneIndicatorStyle,onPaneIndicatorStyle=model::changePaneIndicatorStyle,
                    codexTitleAttention=model.experimentalCodexAttention,onCodexTitleAttention=model::changeCodexAttention,
                    minimizeFloatingPanes=model.minimizeFloatingPanes,onMinimizeFloatingPanes=model::changeMinimizeFloatingPanes,
                    keepScreenAwake=model.keepScreenAwake,onKeepScreenAwake=model::changeKeepScreenAwake,onToolbar={pushDrawer(WorkspaceDrawer.KEYBOARD)},onControlItems={pushDrawer(WorkspaceDrawer.CONTROL)})
                if(drawer==WorkspaceDrawer.CONTROL) ControlShortcutsSheet(model.controlItems,model::saveControlShortcuts,onClose=onBack,hazeState=workspaceHaze)
                if(drawer==WorkspaceDrawer.KEYBOARD) KeyboardToolbarSheet(model.toolbarKeys,model::changeToolbar,onClose=onBack,hazeState=workspaceHaze)
                if(drawer==WorkspaceDrawer.NEOVIM) NeovimShortcutsSheet(model.neovimShortcuts,model::saveNeovimShortcuts,onClose=onBack,
                    enabled=model.neovimShortcutsEnabled,onEnabled=model::enableNeovimShortcuts,
                    layout=model.neovimShortcutLayout,onLayout=model::changeNeovimShortcutLayout,effect=model.neovimShortcutEffect,onEffect=model::changeNeovimShortcutEffect,
                    hapticsEnabled=model.neovimShortcutHaptics,onHaptics=model::changeNeovimShortcutHaptics,hazeState=workspaceHaze)
                if(drawer==WorkspaceDrawer.ABOUT) AboutSheet(hazeState=workspaceHaze) {onBack()}
                if(drawer==WorkspaceDrawer.ALERTS) BackgroundAlertsDialog(model,hazeState=workspaceHaze) {onBack()}
                if(drawer==WorkspaceDrawer.APPEARANCE) AppearanceSheet(model.appearance,model.themes,model.theme(false),model.theme(true),
                    model::changeAppearance,model::chooseTheme,hazeState=workspaceHaze,glassEffects=model.glassEffects,
                    onGlassEffects=model::changeGlassEffects,overlayGlassLevels=model.overlayGlassLevels,
                    onOverlayGlassLevel=model::changeOverlayGlassLevel,fontSizes=model.fontSizes,onFontSize=model::changeFontSize,
                    typography=model.terminalTypography,onTypography=model::changeTerminalTypography,
                    terminalFonts=model.terminalFonts,onImportFont=model::addTerminalFont,
                    appZoomLevels=model.appZoomLevels,onAppZoom=model::changeAppZoom,currentWidth=tabWidth.first) {onBack()}
            }
        }
    }
    if(fullPagePreferences && drawer!=null) {
        if(tabWidth.first==TabWidthClass.WIDE) {
            val section=drawers.getOrNull(1) ?: WorkspaceDrawer.APPEARANCE
            val detail=if(drawer==WorkspaceDrawer.PREFERENCES) section else drawer
            val child=detail!=section
            WideSettingsPage(settingsSections,section,child,onSelect={selected->
                if(detail!=selected) {
                    drawers.drop(1).forEach {drawerState.removeState(it.name)}
                    drawers=listOf(WorkspaceDrawer.PREFERENCES,selected)
                }
            },onClose=::closeDrawers) {
                settingsContent(detail,if(child) ::popDrawer else ::closeDrawers)
            }
        } else {
            settingsContent(drawer,::popDrawer)
        }
    } else if(drawer!=null) CompositionLocalProvider(LocalNestedDrawer provides (drawers.size>1)) {
        drawerState.SaveableStateProvider(drawer.name) {
            if(drawer==WorkspaceDrawer.ACTIONS) {
                val showProgramResume=ready && chosenBlock!=null && chosen==liveBlock && state.supportsProgramResume
                if(showProgramResume) {
                    DisposableEffect(client,state.selectedSession,liveBlock,state.connectionEpoch,state.navigationId) {
                        client.watchProgramResume(state,true)
                        onDispose {client.watchProgramResume(state,false)}
                    }
                }
                val currentSession=model.sessionTargets.firstOrNull {it.key==currentSessionKey}
                val canEditSession=ready && currentSession!=null &&
                    model.renamingSessionKey.isBlank() && model.closingSessionKey.isBlank()
                TerminalActionsDrawer(
                    title=if(chosenBlock==null) "Terminal actions" else paneTitle,
                    subtitle=listOfNotNull(sessionLabel,model.activeServer.label.takeIf {model.servers.isNotEmpty()}).joinToString(" · "),
                    buttons=buildList {
                        add(TerminalDrawerAction("Settings",ChromeIcon.SETTINGS,opensDrawer=true,run=::openSettings))
                        add(TerminalDrawerAction("Port forwarding",ChromeIcon.PORT_FORWARD,opensDrawer=true) {pushDrawer(WorkspaceDrawer.FORWARDS)})
                        add(TerminalDrawerAction("Remote hosts",ChromeIcon.SERVER,opensDrawer=true,onlineHostCount=model.connectedCount) {
                            pushDrawer(WorkspaceDrawer.SERVERS)
                        })
                        if(unfoldedFullScreen) {
                            add(TerminalDrawerAction(if(multiplePanes) "Single pane" else "Multiple panes",
                                if(multiplePanes) ChromeIcon.SINGLE_PANE_LAYOUT else ChromeIcon.MULTI_PANE_LAYOUT) {
                                model.changePaneLayout(paneOrientation,!multiplePanes)
                            })
                        }
                        add(TerminalDrawerAction(if(palette.dark) "Light theme" else "Dark theme",
                            if(palette.dark) ChromeIcon.SUN else ChromeIcon.MOON) {
                            model.changeAppearance(if(palette.dark) Appearance.LIGHT else Appearance.DARK)
                        })
                    },
                    sessionActions=listOf(
                        TerminalDrawerAction("New session",ChromeIcon.ADD,enabled=ready,opensDrawer=true) {
                            pushDrawer(WorkspaceDrawer.NEW_SESSION)
                        },
                        TerminalDrawerAction("Rename session",ChromeIcon.EDIT,enabled=canEditSession) {
                            model.clearSessionActionError()
                            renameSessionTarget=currentSession
                        },
                        TerminalDrawerAction("Refresh sessions",ChromeIcon.REFRESH,enabled=state.connected) {client.refresh()},
                        TerminalDrawerAction("Close session",ChromeIcon.CLOSE,enabled=canEditSession,destructive=true) {
                            model.clearSessionActionError()
                            closeSessionTarget=currentSession
                        },
                    ),
                    showProgramResume=showProgramResume,
                    programResume=state.programResume,
                    onDismiss=::popDrawer,
                    hazeState=workspaceHaze,
                )
            }
            if(drawer==WorkspaceDrawer.FORWARDS) portForwardContent(::popDrawer)
            if(drawer==WorkspaceDrawer.QUICK_ACTIONS) {
                val paneActions=buildList {
                    if(ready && chosen.isNotBlank() && chosen==liveBlock && client.hasScreen) {
                        add(TerminalDrawerAction(if(controlled) "Release control" else "Take over",ChromeIcon.POINTER) {
                            if(controlled) client.releaseControl() else client.takeControl()
                        })
                    }
                    if(ready && window!=null && chosenBlock!=null) {
                        val placement=window.layout.firstOrNull {it.id==chosen}
                        val tiledCount=window.tiledPanes().size
                        val zoomed=window.zoomed==chosen
                        if(!zoomed || tiles==null) {
                            add(TerminalDrawerAction(PaneSplit.RIGHT.label,ChromeIcon.SPLIT_RIGHT) {
                                client.createPane(PaneSplit.RIGHT,chosen,keepTiled=floatingOverlay.any {it.id==chosen})
                            })
                            add(TerminalDrawerAction(PaneSplit.BELOW.label,ChromeIcon.SPLIT_BELOW) {
                                client.createPane(PaneSplit.BELOW,chosen,keepTiled=floatingOverlay.any {it.id==chosen})
                            })
                            if(placement?.floating==false && tiledCount>1 && (tiles==null || allowFloatingOverlay)) {
                                add(TerminalDrawerAction("Float pane",ChromeIcon.FLOAT) {
                                    client.editTerminal(displayedSession,window.id,chosen,"float_pane",focus=tiles!=null)
                                })
                            }
                            if(placement?.floating==true && tiledCount>0) {
                                add(TerminalDrawerAction("Dock pane",ChromeIcon.FLOAT,opensDrawer=true) {
                                    closeDrawers()
                                    dockFloatingPane=chosen
                                })
                            }
                        }
                        if(zoomed || (tiles!=null && tiledCount>1)) {
                            add(TerminalDrawerAction(if(zoomed) "Restore pane layout" else "Zoom pane",
                                if(zoomed) ChromeIcon.UNZOOM else ChromeIcon.ZOOM) {client.zoom(chosen,!zoomed)})
                        }
                        val moveTargets=window.paneMoveTargets(chosen)
                        if(moveTargets.isNotEmpty()) {
                            val tiled=window.layout.filterNot {it.floating}.map {it.id}
                            for((direction,target) in moveTargets) {
                                add(TerminalDrawerAction(direction.label,direction.icon) {
                                    client.dropPane(displayedSession,window.id,chosen,target,PaneDropPosition.CENTER,tiled)
                                })
                            }
                        }
                        if(activeFloating!=null) {
                            add(TerminalDrawerAction("Minimize floating pane",ChromeIcon.MINIMIZE) {minimizeFloating(chosen)})
                        }
                        add(TerminalDrawerAction("Pane list",ChromeIcon.SPLIT,opensDrawer=true) {
                            pushDrawer(WorkspaceDrawer.PANES)
                        })
                    }
                    if(ready && chosenBlock!=null) {
                        add(TerminalDrawerAction("Close pane",ChromeIcon.CLOSE,destructive=true) {
                            closeTarget=closePaneTarget(chosenBlock)
                        })
                    }
                }
                // Read the live frame when Copy is tapped: reading StateFlow.value here would not
                // recompose on new frames, and collecting it would recompose this drawer per frame.
                fun visibleScreen()=if(chosen==liveBlock) client.terminal.value else client.paneFrames[chosen]
                val hasScreen=chosen==liveBlock || client.paneFrames[chosen]!=null
                val canPaste=controlled && chosen==liveBlock
                QuickActionsDrawer(canPaste,canPaste && model.images.state==null,hasScreen,workspaceHaze,
                    onPaste={pasteClipboard()},onPhoto=::chooseImage,onFile=::chooseFile,onCopy={
                        visibleScreen()?.let {screen->
                            (getClipboard(context) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Rex terminal",screen.plainText()))
                        }
                    },onClose=::popDrawer,onRunAction=::closeDrawers,paneActions=paneActions)
            }
            if(drawer==WorkspaceDrawer.SERVERS) ServersSheet(model,requestLocalNetwork,hazeState=workspaceHaze){popDrawer()}
            if(drawer==WorkspaceDrawer.ADD_SERVER || drawer==WorkspaceDrawer.SCAN_SERVER)
                ServerEditor(null,onClose=::popDrawer,requestLocalNetwork=requestLocalNetwork,scanOnOpen=drawer==WorkspaceDrawer.SCAN_SERVER,hazeState=workspaceHaze,
                validateEndpoint={model.validateHostEndpoint(null,it)},
                onSave={label,url,icon->model.saveServer(null,label,url,icon)})
            if(drawer==WorkspaceDrawer.PANES) {
                ManagePanesDrawer(window,chosen,state.programs,state.titles,state.directories,ready,
                    canCreatePane=ready && state.selectedSession.isNotBlank(),
                    onPane={closeDrawers();openPane(it)},
                    onNewPane={anchor,split->
                        closeDrawers()
                        client.createPane(split,anchor,keepTiled=allowFloatingOverlay && tiles!=null && floating.any {it.id==anchor})
                    },
                    onClosePane={closeDrawers();closeTarget=closePaneTarget(it)},
                    onClose=::popDrawer,onMovePane=client::movePane,reorderKey=currentSessionKey,
                    onRenamePane={tab,id,label->client.editTerminal(displayedSession,tab,id,"rename_pane",label=label)},
                    onFloatPane={tab,id->client.editTerminal(displayedSession,tab,id,"float_pane")},
                    onDockPane={tab,id,anchor,split->client.editTerminal(displayedSession,tab,id,"dock_pane",anchor=anchor,split=split)},
                    error=state.error,hazeState=workspaceHaze,onAllPanes={pushDrawer(WorkspaceDrawer.ALL_PANES)})
            }
            if(drawer==WorkspaceDrawer.ALL_PANES) {
                DisposableEffect(model) {
                    model.showPaneCatalog(true)
                    onDispose {model.showPaneCatalog(false)}
                }
                AllPanesDrawer(model.paneCatalogSources,model.activeServerId,displayedSession,chosen,
                    onBack=::popDrawer,onRefresh=model::refreshPaneCatalog,hazeState=workspaceHaze) {target->
                    model.openCatalogPane(target).also {opened->if(opened) closeDrawers()}
                }
            }
            if(drawer==WorkspaceDrawer.NEW_SESSION) NewSessionSheet(model.activeServer.label,ready,client::createSession,
                ::popDrawer,::closeDrawers,workspaceHaze,connectionStatus=connectionNotice?.kind?.title.takeUnless {ready})
        }
    }
    dockFloatingPane?.let {id->
        if(window!=null && window.layout.any {it.id==id && it.floating && !it.minimized}) {
            DockPaneSheet(window,state.programs,state.titles,ready,workspaceHaze,
                onDock={anchor,split->client.editTerminal(displayedSession,window.id,id,"dock_pane",anchor=anchor,split=split)},
                onClose={dockFloatingPane=null})
        }
    }
    LaunchedEffect(window?.layout,dockFloatingPane) {
        if(window?.layout?.any {it.id==dockFloatingPane && it.floating && !it.minimized}!=true) dockFloatingPane=null
    }
    renameSessionTarget?.let {target->
        var submitted by remember(target.key) {mutableStateOf(false)}
        val busy=model.renamingSessionKey.isNotBlank() || model.closingSessionKey.isNotBlank()
        LaunchedEffect(submitted,busy,model.sessionActionError) {
            if(submitted && !busy) {
                if(model.sessionActionError.isBlank()) renameSessionTarget=null
                submitted=false
            }
        }
        SessionRenameSheet(target,enabled=!busy,onSave={label->submitted=model.renameSession(target,label)},
            onDismiss={renameSessionTarget=null},hazeState=workspaceHaze,submitError=model.sessionActionError.takeIf {it.isNotBlank()})
    }
    closeSessionTarget?.let {target->
        var submitted by remember(target.key) {mutableStateOf(false)}
        val busy=model.closingSessionKey.isNotBlank() || model.renamingSessionKey.isNotBlank()
        LaunchedEffect(submitted,busy,model.sessionActionError) {
            if(submitted && !busy && model.sessionActionError.isBlank()) closeSessionTarget=null
        }
        SessionCloseSheet(target,enabled=!busy,hazeState=workspaceHaze,onCancel={closeSessionTarget=null},
            onConfirm={model.closeSession(target);submitted=true},
            error=model.sessionActionError.takeIf {submitted && it.isNotBlank()})
    }
    renameTab?.let {request->
        TerminalRenameSheet(request.target,enabled=true,onSave=request.save,onClose={renameTab=null},hazeState=workspaceHaze)
    }
    sidebarCloseTab?.let {target->
        val local=target.session.key==currentSessionKey
        val undoable=local && state.supportsUndoClose
        val name=target.tab.displayTitle((target.session.tabItems?.indexOf(target.tab) ?: 0).coerceAtLeast(0)+1)
        val location="${target.session.server.label} · ${target.session.session.label}"
        ConfirmationDrawer("Close tab?","Cancel closing tab",subject="$name · $location",
            message=if(undoable) "You can undo this for a short time from the terminal."
                else "This ends every program in the tab.",
            confirmLabel="Close tab",enabled=true,hazeState=workspaceHaze,onCancel={sidebarCloseTab=null},onConfirm={
                sidebarCloseTab=null
                if(!model.editSidebarTab(target,null)) model.sidebarTabError="This tab changed or is unavailable. Review it before closing."
            })
    }
    if(model.sidebarTabError.isNotBlank()) AlertDialog(onDismissRequest={model.sidebarTabError=""},
        title={Text("Tab action failed")},text={Text(model.sidebarTabError)},
        confirmButton={TextButton(onClick={model.sidebarTabError=""}) {Text("OK")}})
    closeTarget?.let {target->
        val action=if(target.tab) "Close tab" else "Close pane"
        ConfirmationDrawer("$action?",if(target.tab) "Cancel closing tab" else "Cancel closing pane",
            subject=target.label,message=when {
                state.supportsUndoClose -> "You can undo this for a short time from the terminal."
                target.tab -> "This ends every program in the tab’s ${target.blocks.size} ${if(target.blocks.size==1) "pane" else "panes"}."
                else -> "This ends the program running in this pane."
            },confirmLabel=action,enabled=ready,hazeState=workspaceHaze,onCancel={closeTarget=null},onConfirm={
                closeTarget=null
                if(target.tab) client.closeTab(target.session,target.id,target.blocks) else client.closePane(target.session,target.id)
            })
    }

}

@Composable private fun WorkspaceBottomBar(
    model: RexModel,client: RexConnection,state: AppState,windows: List<WindowItem>,activeWindowId: String,session: String,
    sideTabs: Boolean,extendUnderNav: Boolean,changingSession: Boolean,animateWorking: Boolean,tabAttention: Map<String,Int>,
    controlled: Boolean,ready: Boolean,keyboardVisible: Boolean,keyTarget: String,toolbarHeight: IntArray,
    onCloseTab: (WindowItem)->Unit,onPaste: ()->Boolean,onKeyboard: ()->Unit,onQuickActions: ()->Unit,
    onSwitchWorkspace: (()->Unit)?,actions: @Composable ()->Unit,
) {
    val navigation=WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
    val toolbarCoversNavigation=!model.toolbarWithKeyboardOnly && !extendUnderNav
    val enterAction = ToolbarEnterAction.resolve(
        model.separateSendAndNewline && !client.controlModifier && !client.altModifier && !client.shiftModifier,
        model.enterSubmits,
        state.programs[state.selectedBlock].takeUnless { state.selectedBlock in state.cachedPrograms },
    )
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
        .then(if(extendUnderNav || toolbarCoversNavigation) Modifier else Modifier.windowInsetsPadding(navigation))) {
        if(!sideTabs) TerminalTabs(windows,activeWindowId,state.connected && !state.creating && !changingSession,client::selectWindow,
            panePrograms=client::tabPrograms,selectedPane=client::tabPaneIndex,
            paneTitle={window,pane->state.titles[window.blocks.getOrNull(pane)?.id].orEmpty()},
            paneWorking={window->window.blocks.any {it.id in state.workingBlocks}},
            onClose=onCloseTab,onMove=client::moveTab,reorderKey=session,animateWorking=animateWorking,
            tabAttention={window->tabAttention[window.id] ?: 0},paneProgress={window->
                state.terminalProgress[window.blocks.getOrNull(client.tabPaneIndex(window))?.id]
                    ?: window.blocks.firstNotNullOfOrNull {state.terminalProgress[it.id]}
            },contentReady=client.hasScreen && !state.creating && !changingSession && windows.isNotEmpty() && windows.all {window->
                val block=window.blocks.getOrNull(client.tabPaneIndex(window))
                block!=null && state.programs[block.id]?.pending==false
            },onNewTab=client::createTab,onSwitchWorkspace=onSwitchWorkspace,actions=actions)
        Box(Modifier.fillMaxWidth().then(if(model.toolbarWithKeyboardOnly)
            Modifier.keyboardRevealed(WindowInsets.ime,WindowInsets.navigationBars) {toolbarHeight[0]=it} else Modifier)) {
            KeyboardToolbarTheme(model.toolbarSystemColors,coverNavigation=toolbarCoversNavigation) {
                KeyboardBar(controlled,ready,client.controlModifier,client.altModifier,client.shiftModifier,keyboardVisible,
                    client::toggleControl,client::toggleAlt,client::toggleShift,client::pressShift,client::releaseShift,
                    {client.keyForTarget(it,keyTarget)},readable=state.connected,onControlShortcut={client.controlShortcut(it,keyTarget)},
                    inputKey=keyTarget,shortcutGesture=model.shortcutGesture,arrowJoystickEnabled=model.arrowJoystickEnabled,onPaste={onPaste()},
                    onPrompt=if(client.hasSemanticPrompts && !changingSession) client::scrollPrompt else null,
                    toolbarKeys=model.toolbarKeys,controlItems=model.controlItems,showTopDivider=sideTabs && !keyboardVisible,
                    enterAction=enterAction,onEnter={client.toolbarEnter(it,keyTarget)},onQuickActions=onQuickActions,
                    onKeyboard=onKeyboard.takeUnless {sideTabs})
            }
        }
    }
}

@Composable private fun AppGestureBarContrast(useDarkHandle: Boolean) {
    val window=LocalActivity.current?.window ?: return
    LaunchedEffect(window,useDarkHandle) {
        WindowCompat.getInsetsController(window,window.decorView).isAppearanceLightNavigationBars=useDarkHandle
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun KeyboardToolbarTheme(
    enabled: Boolean,
    coverNavigation: Boolean=false,
    ime: WindowInsets=WindowInsets.ime,
    source: WindowInsets=WindowInsets.imeAnimationSource,
    target: WindowInsets=WindowInsets.imeAnimationTarget,
    navigation: WindowInsets=WindowInsets.navigationBars,
    content: @Composable ()->Unit,
) {
    val navigationPadding=if(coverNavigation) Modifier.windowInsetsPadding(navigation.only(WindowInsetsSides.Bottom)) else Modifier
    val appDark=LocalTerminalPalette.current.dark
    if(!enabled || Build.VERSION.SDK_INT<Build.VERSION_CODES.S) {
        if(coverNavigation) AppGestureBarContrast(!appDark)
        Box(navigationPadding) {content()}
        return
    }
    val context=LocalContext.current
    val configuration=LocalConfiguration.current
    val dark=LocalDeviceDark.current ?: isSystemInDarkTheme()
    val systemColors=remember(context,configuration,dark) {
        if(dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    val appColors=MaterialTheme.colorScheme
    val density=LocalDensity.current
    // Keep the fade in step with the keyboard's movement.
    val blend by remember(ime,source,target,navigation,density) {
        derivedStateOf {
            val nav=navigation.getBottom(density)
            val current=(ime.getBottom(density)-nav).coerceAtLeast(0)
            val before=(source.getBottom(density)-nav).coerceAtLeast(0)
            val after=(target.getBottom(density)-nav).coerceAtLeast(0)
            when {
                current==0 -> 0f
                before>0 && after>0 -> 1f
                else -> (current.toFloat()/maxOf(1,before,after)).coerceAtMost(1f)
            }
        }
    }
    val toolbarColors=when(blend) {
        0f -> appColors
        1f -> systemColors
        else -> appColors.copy(
            surface=lerp(appColors.surface,systemColors.surface,blend),
            surfaceVariant=lerp(appColors.surfaceVariant,systemColors.surfaceVariant,blend),
            surfaceContainer=lerp(appColors.surfaceContainer,systemColors.surfaceContainer,blend),
            onSurface=lerp(appColors.onSurface,systemColors.onSurface,blend),
            onSurfaceVariant=lerp(appColors.onSurfaceVariant,systemColors.onSurfaceVariant,blend),
            primary=lerp(appColors.primary,systemColors.primary,blend),
            onPrimary=lerp(appColors.onPrimary,systemColors.onPrimary,blend),
            outline=lerp(appColors.outline,systemColors.outline,blend),
        )
    }
    val background=lerp(appColors.surface,systemColors.surfaceContainer,blend)
    val keyboardOpen=blend>0f
    val gboard=remember(context,keyboardOpen) {
        keyboardOpen && Settings.Secure.getString(context.contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')=="com.google.android.inputmethod.latin"
    }
    // Gboard shades the top few pixels of the app behind its window. Offset that dimming only
    // along the shared edge when the toolbar is set to match the keyboard.
    val edge=if(gboard) Modifier.drawWithCache {
        val height=minOf(size.height,6.dp.toPx())
        val start=size.height-height
        fun lifted(shadow: Float): Color {
            val transmission=1f-shadow*blend
            return background.copy(red=(background.red/transmission).coerceAtMost(1f),
                green=(background.green/transmission).coerceAtMost(1f),blue=(background.blue/transmission).coerceAtMost(1f))
        }
        val brush=Brush.verticalGradient(
            0f to background,.35f to lifted(.006f),.70f to lifted(.024f),1f to lifted(.048f),
            startY=start,endY=size.height,
        )
        onDrawBehind {if(height>0f) drawRect(brush,topLeft=Offset(0f,start),size=Size(size.width,height))}
    } else Modifier
    if(coverNavigation) AppGestureBarContrast(if(blend==0f) !appDark else background.luminance()>.18f)
    CompositionLocalProvider(LocalKeyboardPopupColors provides appColors) {
        MaterialTheme(colorScheme=toolbarColors) {
            Box(Modifier.background(background).then(edge).then(navigationPadding)) {content()}
        }
    }
}

private fun getClipboard(context: Context)=context.getSystemService(Context.CLIPBOARD_SERVICE)

@Composable private fun LiveTerminal(client: RexConnection,blocks: List<BlockItem>,chosen: String,liveBlock: String,
    programs: Map<String,ProgramIdentity>,controlled: Boolean,fontSize: Float,
    onInput: (String)->Unit,onScroll: (Int)->Unit,onWheel: (Int,Int,Int,Int,Int)->Unit,onActivate: (Boolean)->Unit,onBottom: ()->Unit,onDimensions: (Int,Int)->Unit,
    onSelect: (String)->Unit,onPanes: ()->Unit,onView: (TerminalView)->Unit,modifier: Modifier=Modifier,
    floatingDock: Boolean=false,paneLayout: List<PanePlacement> = emptyList(),titles: Map<String,String> = emptyMap(),directories: Map<String,String> = emptyMap(),hazeState: HazeState?=null,captureBackdrop: Boolean=false,onImage: (android.net.Uri,()->Unit)->Boolean={_,release->release();false},onPaste: ()->Boolean={false},imeEnterSubmits: Boolean=false,keyboardChrome: ()->Int={0},squareCorners: Boolean=false,extendsUnderNavigation: Boolean=false,
    navigationClearance: Dp=0.dp,bottomOverlayInset: Dp=0.dp,headerHeightSaved: ()->Int={0},floatingMotion: FloatingPaneMotion?=null,swipeBackdrop: PaneSwipeBackdrop?=null,
    paneIndicatorStyle: PaneIndicatorStyle=PaneIndicatorStyle.DOTS,scrollbackHeaderPx: Int=0,fitToKeyboard: Boolean=false,
    typography: TerminalTypography=TerminalTypography()) {
    val layout by client.displayLayout.collectAsState()
    val screen=client.screenForLayout(layout)
    TerminalCarousel(blocks,chosen,liveBlock,screen,{client.paneFrames[it]},programs,controlled,fontSize,
        onInput,onScroll,onWheel,onActivate,onBottom,onDimensions,onSelect,onPanes,onView,modifier,client::bindTerminalView,onMouseClick=client::click,mouseTarget=client::keyTarget,onImage=onImage,onPaste=onPaste,imageTarget=client::imageInputTarget,bottomControlsInset=if(floatingDock) 56.dp else 0.dp,paneLayout=paneLayout,titles=titles,directories=directories,hazeState=hazeState,captureBackdrop=captureBackdrop,imeEnterSubmits=imeEnterSubmits,keyboardChrome=keyboardChrome,squareCorners=squareCorners,extendsUnderNavigation=extendsUnderNavigation,
        navigationClearance=navigationClearance,bottomOverlayInset=bottomOverlayInset,headerHeightSaved=headerHeightSaved,floatingMotion=floatingMotion,swipeBackdrop=swipeBackdrop,
        paneIndicatorStyle=paneIndicatorStyle,scrollbackHeaderPx=scrollbackHeaderPx,drawUnderHeader=scrollbackHeaderPx>0,fitToKeyboard=fitToKeyboard,onHorizontalWheel=client::wheelHorizontal,
        typography=typography)
}

@Composable private fun BackgroundAlertsDialog(model: RexModel,hazeState: HazeState?=null,onClose: ()->Unit) {
    val context=LocalContext.current
    var denied by remember {mutableStateOf(false)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {granted->
        if(granted) {model.setBackgroundAlerts(true);denied=false} else denied=true
    }
    SettingsDrawer("Background alerts","Close background alerts",onClose,hazeState,scrollUnderHeader=true) {
        Column(Modifier.fillMaxWidth().heightIn(max=600.dp).settingsVerticalScroll().padding(horizontal=16.dp).padding(top=8.dp,bottom=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("Get notified when a task finishes, needs input, approval, sign-in, or fails while Rexling is in the background or your phone is locked.",style=SettingsType.body)
            Text("A quiet monitoring notification stays visible. Stop it there, or turn this off. Closing Rexling stops monitoring.",style=SettingsType.body)
            Text("Your phone may delay alerts while sleeping.",style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Notify about task updates",Modifier.weight(1f),style=SettingsType.row)
                Switch(checked=model.backgroundAlerts,onCheckedChange={enabled->
                    if(!enabled) model.setBackgroundAlerts(false)
                    else if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else if(BackgroundAlerts.allowed(context)) {model.setBackgroundAlerts(true);denied=false} else denied=true
                },enabled=model.servers.any {model.serverStatuses[it.id]?.maintained==true})
            }
            if(model.servers.none {model.serverStatuses[it.id]?.maintained==true}) Text("Connect a server to enable alerts.",style=SettingsType.detail)
            if(denied || (model.backgroundAlerts && !BackgroundAlerts.allowed(context))) {
                Text("Allow notifications in Android settings to receive alerts.",style=SettingsType.detail)
                TextButton(onClick={context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))}) {Text("Notification settings")}
            }
        }
            TextButton(onClick=onClose,modifier=Modifier.align(Alignment.End)) {Text("Done")}
    }
}
