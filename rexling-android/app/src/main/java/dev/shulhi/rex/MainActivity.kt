package dev.shulhi.rex

import dev.shulhi.rex.metrics.Metrics
import dev.shulhi.rex.metrics.Screen
import com.kyant.backdrop.backdrops.layerBackdrop
import dev.chrisbanes.haze.HazeState

import kotlinx.coroutines.flow.first
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import android.Manifest
import android.animation.ValueAnimator
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onSizeChanged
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
import kotlin.math.roundToInt
import java.lang.ref.WeakReference

class MainActivity : ComponentActivity() {
    private val model: RexModel by viewModels()
    private var stopLaunchReveal: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StartupTrace.mark("MainActivity.onCreate")
        runCatching {dev.shulhi.rex.metrics.FrameStats.attach(window)}
        window.decorView.let {decor->
            decor.viewTreeObserver.addOnDrawListener(object: android.view.ViewTreeObserver.OnDrawListener {
                override fun onDraw() {StartupTrace.firstFrame();decor.post {decor.viewTreeObserver.removeOnDrawListener(this)}}
            })
        }
        if (savedInstanceState == null) stopLaunchReveal = installExpressiveLaunchReveal()
        StartupTrace.section("RexModel + alerts") {consumeAlert(intent)}
        StartupTrace.mark("setContent")
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            val dark=when(model.appearance) {Appearance.SYSTEM->isSystemInDarkTheme();Appearance.DARK->true;Appearance.LIGHT->false}
            LaunchedEffect(model.appearance) {
                if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S) {
                    val launchTheme=when(model.appearance) {
                        Appearance.SYSTEM -> R.style.Theme_Rex_ExpressiveLaunch
                        Appearance.LIGHT -> R.style.Theme_Rex_ExpressiveLaunch_Light
                        Appearance.DARK -> R.style.Theme_Rex_ExpressiveLaunch_Dark
                    }
                    splashScreen.setSplashScreenTheme(launchTheme)
                }
            }
            val immersive=model.immersiveStatusBar
            LaunchedEffect(immersive) {window.applyImmersiveStatusBar(immersive)}
            CompositionLocalProvider(
                LocalExpressiveMonochrome provides model.expressiveMonochrome,
                LocalMonochromeIcons provides model.expressiveMonochromeIcons,
                LocalImmersiveStatusBar provides immersive,
            ) {
                WithAppZoom(model.appZoomLevels) {
                    RexThemeTransition(dark,model.theme(dark),model.glassEffects,model.overlayGlassLevels.forAppearance(dark)) { displayedDark ->
                        SideEffect {WindowCompat.getInsetsController(window,window.decorView).isAppearanceLightStatusBars=!displayedDark}
                        val messages=remember {SnackbarHostState()}
                        val backdrop=if(messages.currentSnackbarData!=null && model.glassEffects) remember {HazeState()} else null
                        Box(if(backdrop!=null) Modifier.captureHaze(backdrop) else Modifier) {
                            RexApp(model)
                        }
                        ExpressiveMessageHost(messages,backdrop)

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
    override fun onStop(){stopLaunchReveal?.invoke();if(!isChangingConfigurations) BackgroundAlerts.foreground.value=false;model.pause();Metrics.activityStopped(isChangingConfigurations,isFinishing);super.onStop()}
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
        RexMaterialTheme(dark,theme,content)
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
        LocalNoticeHazeEnabled provides glassEffects,
        LocalGlassEffects provides false,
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
@Composable internal fun RexApp(model: RexModel,onTerminalView: ((TerminalView)->Unit)?=null) {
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
            RexWorkspace(model,client,requestLocalNetwork,onTerminalView,sidebarNavigation,
                onSidebarNewSession={server->
                    model.connectServer(server,onPermissionRequired={requestLocalNetwork({}, {})})
                    sidebarNewSessionHost=server.takeIf {it==model.activeServerId}
                },
                onSidebarNewSessionOpened=if(sidebarNewSessionHost==model.activeServerId) ({sidebarNewSessionHost=null}) else null,
            )
        }
    }
    if(model.notificationNotice.isNotBlank()) RexAlertDialog(onDismissRequest={model.notificationNotice=""},title={Text("Notification")},text={Text(model.notificationNotice)},confirmButton={TextButton(onClick={model.notificationNotice=""}) {Text("OK")}})
}

private data class TerminalCloseTarget(val session: String,val id: String,val label: String,val tab: Boolean,val blocks: List<String>)

private data class TabRenameRequest(val target: TerminalRenameTarget,val save: (String)->Boolean)

private enum class WorkspaceDrawer(val settingsCategory: SettingsCategory?=null) {
    ACTIONS, ACTION_SESSIONS, SWAP_PANE, PREFERENCES, ALERTS, NETWORK, SSH_KEYS,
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
    onTerminalView: ((TerminalView)->Unit)?,sidebarNavigation: SidebarNavigationState,
    onSidebarNewSession: (String)->Unit,onSidebarNewSessionOpened: (()->Unit)?,
) {
    val state by client.chromeState.collectAsState()
    val connectionRequested=model.activeConnectionRequested
    val localNetworkBlocked=model.needsLocalNetwork(model.activeServerId)
    val hostNotice=model.hostConnectionFeedback(model.activeServerId,ServerStatus(state.phase,state.error))
        .takeIf {model.servers.isNotEmpty()}
    val connectionNotice=hostNotice ?: if(state.resumingTerminalStream)
        ConnectionFeedback(ConnectionNoticeKind.RESUMING_PANE) else null
    val navigation=client.navigationRequest
    val displayedSession=navigation.session ?: state.selectedSession
    val currentSessionKey=sessionKey(model.activeServerId,displayedSession)
    val offlineHosts=model.servers.filter { (model.serverStatuses[it.id] ?: ServerStatus()).offline }.map {it.id}.toSet()
    val sessionLabel=state.sessions.firstOrNull {it.id==displayedSession}?.label
    val displayedBlock=navigation.block ?: state.selectedBlock
    val changingSession=navigation.session!=null && navigation.session!=state.selectedSession
    val windows=if(changingSession) emptyList() else client.orderedWindows(state)
    val serverWindow=windows.firstOrNull {w->w.blocks.any {it.id==displayedBlock}} ?: windows.firstOrNull {it.blocks.isNotEmpty()}
    var previewRestore by remember(client,displayedSession,serverWindow?.id) {mutableStateOf<String?>(null)}
    val restoringPreview=previewRestore?.takeIf {it==navigation.block}
    // A cached preview can start opening while Rex confirms the restore. Navigation
    // keeps input disabled and drops this projection if the restore fails.
    val pendingRequest=client.pendingFloatingMinimize
    val pendingMinimize=pendingRequest?.takeIf {it.session==displayedSession && it.window==serverWindow?.id}?.pane
    val window=remember(serverWindow,restoringPreview,pendingRequest) {
        serverWindow?.previewFloatingRestore(restoringPreview)?.let {tab->
            if(pendingMinimize!=null) pendingRequest.preview(tab) else tab
        }
    }
    val activeWindowId=window?.id.orEmpty()
    val ready=state.connected && !navigation.pending && !state.creating && pendingRequest==null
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
    var wheelBackdrop by remember {mutableStateOf(false)}
    var ownerBackdrop by remember {mutableStateOf(false)}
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
    @OptIn(ExperimentalLayoutApi::class) val keyboardTarget=WindowInsets.imeAnimationTarget
    val fitKeyboardViewport=keyboardViewportFits(keyboardInsets,keyboardTarget)
    val keyboardVisible by remember(keyboardInsets,keyboardDensity) {derivedStateOf {keyboardInsets.getBottom(keyboardDensity)>0}}
    // Follow where the keyboard is heading, not its animated inset: the inset stays above zero until
    // the hide animation ends, which left the toolbar showing after the keyboard was gone.
    @OptIn(ExperimentalLayoutApi::class) val keyboardShown=WindowInsets.isImeVisible
    val tabWidth=currentTabWidth()
    val fontSize=model.fontSizes.getValue(tabWidth.first)
    // Whether the bottom panel shows (it then takes the bottom inset).
    val panelShown=state.connected || state.phase=="preview" || client.hasScreen
    val unfoldedFullScreen=isUnfoldedFullScreen()
    val paneOrientation=currentPaneOrientation()
    val wideSidebar = unfoldedFullScreen
    val pinEnabled=wideSidebar && model.expressiveSidebarPinned
    var temporarilyHidden by rememberSaveable(pinEnabled) {mutableStateOf(false)}
    var restoreActivity by rememberSaveable(pinEnabled) {mutableStateOf(false)}
    val pinnedSidebar=pinEnabled && !temporarilyHidden
    val pinnedMaxWidth=minOf(MaxWideSidebarWidth.dp,LocalConfiguration.current.screenWidthDp.dp / 2)
        .coerceAtLeast(ExpressiveSidebarMinWidth)
    var sidebarDragWidth by remember(pinnedSidebar,pinnedMaxWidth) {mutableStateOf<Dp?>(null)}
    val sidebarWidth=(sidebarDragWidth ?: (model.wideSidebarWidth ?: 267).dp)
        .coerceIn(ExpressiveSidebarMinWidth,pinnedMaxWidth)
    val sidebarSlide=if(pinEnabled) updateTransition(pinnedSidebar,label="Pinned sidebar") else null
    val reveal=sidebarSlide?.animateFloat(
        transitionSpec={MaterialTheme.motionScheme.defaultSpatialSpec()},label="Sidebar slide"
    ) { if(it) 1f else 0f }
    val showPinnedPanel=pinnedSidebar || sidebarSlide?.currentState==true || sidebarSlide?.isRunning==true
    // Translate during motion and resize the terminal grid once at the settled width.
    val workspaceInset=if(pinnedSidebar && sidebarSlide?.currentState==true) sidebarWidth else 0.dp
    val pinnedWidth=if(showPinnedPanel) sidebarWidth else 0.dp
    val modalActivity = model.activityVisible && !pinnedSidebar
    val multiplePanes=model.paneLayouts[paneOrientation]==true
    val hasHinge=remember(context) {context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)}
    val allowFloatingOverlay=unfoldedFullScreen
    var sidebarOpen by rememberSaveable(tabWidth.first) {mutableStateOf(false)}
    val restoreSidebar: (() -> Unit)?=if(pinEnabled && temporarilyHidden && !sidebarOpen && !model.activityVisible) ({
        temporarilyHidden=false
        if(restoreActivity) model.showActivity(true)
    }) else null
    var expressiveTabs by rememberSaveable(displayedSession) {mutableStateOf(false)}
    var openComposer by remember(client) {mutableStateOf<String?>(null)}
    if(onSidebarNewSessionOpened!=null) {
        LaunchedEffect(Unit) {
            sidebarOpen=false
            pushDrawer(WorkspaceDrawer.NEW_SESSION)
            onSidebarNewSessionOpened()
        }
    }
    // A foldable's cover screen can fall in the medium tab width class.
    val squarePaneCorners=tabWidth.first==TabWidthClass.NARROW || (hasHinge && !unfoldedFullScreen)
    val blocks=window?.blocks ?: if(state.phase=="preview") listOf(BlockItem("preview","Terminal")) else emptyList()
    val requested=window?.layout?.firstOrNull {it.id==displayedBlock}
    val visibleBlocks=window?.visiblePanes() ?: blocks
    val chosen=displayedBlock.takeUnless {it.isBlank() || requested?.minimized==true}
        ?: window?.takeIf {pendingMinimize!=null}?.let {client.floatingNavigation.returnPane(displayedSession,it)}
        ?: visibleBlocks.firstOrNull {it.id==state.selectedBlock}?.id.orEmpty().ifBlank {visibleBlocks.firstOrNull()?.id.orEmpty()}
    val tiles=if(multiplePanes && unfoldedFullScreen) multiPaneTiles(window,chosen,allowFloatingOverlay,allPanes=true) else null
    val hideTiledDock=pinnedSidebar && (tiles?.size ?: 0)>1 && window?.zoomed.isNullOrEmpty()
    val dockedFloats=if(model.minimizeFloatingPanes) window?.floatingPanes().orEmpty() else emptyList()
    val carouselBlocks=window?.carouselPanes(model.minimizeFloatingPanes,chosen) ?: blocks
    // Only keyboard-closed scrollback extends behind the header.
    val singlePane=if(window!=null && tiles==null && ready) carouselBlocks.firstOrNull {it.id==chosen} else null
    var showSinglePaneActions by remember(displayedSession,window?.id,singlePane?.id) {mutableStateOf(false)}
    LaunchedEffect(showSinglePaneActions) {
        if(showSinglePaneActions) {kotlinx.coroutines.delay(4000);showSinglePaneActions=false}
    }
    val activeFloating=window?.layout?.firstOrNull {it.id==chosen && it.floating && !it.minimized}

    val floatingOverlay=if(allowFloatingOverlay && tiles!=null) window?.visibleFloatingPlacements(model.minimizeFloatingPanes,chosen).orEmpty()
        else emptyList()
    val floatingMotion=remember(client,displayedSession,window?.id) {FloatingPaneMotion()}
    LaunchedEffect(floatingMotion,floatingMotion.restoring) {
        val id=floatingMotion.restoring ?: return@LaunchedEffect
        kotlinx.coroutines.delay(3000)
        if(floatingMotion.restoring==id) floatingMotion.restoring=null
    }
    var dockFloatingPane by remember(displayedSession,window?.id) {mutableStateOf<String?>(null)}
    val controlled=state.controlled && ready && client.hasScreen
    val promptTarget=client.imageInputTarget()
    val promptPane=PromptPane(model.activeServerId,displayedSession,chosen)
    var exitingComposer by remember(promptPane,openComposer) { mutableStateOf<PromptDraft?>(null) }
    val composer=if(openComposer==promptTarget && controlled && chosen==state.selectedBlock)
        exitingComposer ?: model.promptDrafts[promptPane] else null
    val workspaceView=androidx.compose.ui.platform.LocalView.current
    val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val canCompose=controlled && chosen==state.selectedBlock && model.promptDrafts[promptPane]?.sending!=true
    fun openPrompt() {
        if(!canCompose || promptTarget!=client.imageInputTarget()) return
        sidebarOpen=false
        model.promptDrafts.getOrPut(promptPane) {PromptDraft(promptPane)}
        terminalView?.flushComposingText()
        client.cancelKeyRepeats()
        openComposer=promptTarget
    }
    fun closeComposer() {
        if (composer == null || exitingComposer != null) return
        exitingComposer = composer
    }
    val composerExit = remember(composer) { Animatable(0f) }
    LaunchedEffect(composer, exitingComposer) {
        val draft = exitingComposer ?: return@LaunchedEffect
        if (composer !== draft) return@LaunchedEffect
        composerExit.animateTo(1f, tween(170, easing = androidx.compose.animation.core.FastOutLinearInEasing))
        if (!draft.hasContent) model.promptDrafts.remove(promptPane)
        openComposer = null
        terminalView?.keyboard()
    }
    LaunchedEffect(composer,openComposer) {
        if(composer==null) openComposer=null
    }
    BackHandler(enabled=composer!=null && drawer==null) {closeComposer()}
    fun sendPrompt() {
        val draft=composer ?: return
        if(exitingComposer!=null) return
        if(model.insertDraft(draft,promptTarget)) closeComposer()
        else draft.error="Could not insert the prompt. Try again."
    }
    var quickHeight by remember(model.activeServerId, displayedSession, chosen, drawer, sidebarOpen, panelShown) { mutableIntStateOf(0) }
    val quickOpen=quickHeight>0
    var quickOverKeyboard by remember {mutableStateOf(false)}
    var restoringIme by remember(quickOpen) { mutableStateOf(false) }
    val extraKeys=remember(keyTarget,composer!=null) {mutableStateOf(false)}
    LaunchedEffect(keyboardVisible) {if(!keyboardVisible && !quickOpen) extraKeys.value=false}
    var requestedFunctionKeys by remember(keyTarget) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(requestedFunctionKeys) {
        val requested=requestedFunctionKeys ?: return@LaunchedEffect
        kotlinx.coroutines.withTimeoutOrNull(2000) {
            snapshotFlow { keyboardInsets.getBottom(keyboardDensity)>0 }.first {it}
            extraKeys.value=requested
        }
        requestedFunctionKeys=null
    }
    fun showKeyboard() {
        if(composer!=null) keyboard?.show() else if(!controlled) client.takeControl() else terminalView?.keyboard()
    }
    fun toggleKeyboard() {
        sidebarOpen=false
        if(quickOpen) {
            restoringIme=true
        } else if(keyboardShown || keyboardVisible) {
            workspaceView.hideWorkspaceIme()
        } else showKeyboard()
    }
    val linkServer=model.activeServer
    var routeChoice by remember(currentSessionKey,chosen,linkServer.endpoint) {mutableStateOf<ForwardLink?>(null)}
    val paneObscured=routeChoice!=null || drawer!=null || modalActivity || closeTarget!=null || dockFloatingPane!=null
    val undoClose=state.undoClose?.takeIf {ready && !paneObscured && it.serial!=dismissedUndo}
    val zoomed=window?.zoomed.orEmpty()
    val activityPaneIds=remember(chosen,tiles,floatingOverlay,zoomed) {activityPaneCandidates(chosen,tiles,floatingOverlay,zoomed)}
    val liveBlock=if(pendingMinimize!=null) "" else state.selectedBlock.ifBlank {if(state.phase=="preview") "preview" else ""}
    val display=client.displayLayout.collectAsState()
    val headerScrollback by remember(client,display,chosen,liveBlock) {
        derivedStateOf {
            if(chosen==liveBlock) display.value.below else (client.paneFrames[chosen]?.scroll?.below ?: 0)>0
        }
    }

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
    val topRightPane = if (tiles.isNullOrEmpty()) chosen else tiles.minWithOrNull(
        compareBy<PanePlacement> { it.y }.thenByDescending { it.x + it.width })?.id
    val panePrograms = remember(state.programs,window?.fileBrowsers) {
        val browsers = window?.fileBrowsers.orEmpty()
        if (browsers.isEmpty()) state.programs else state.programs + browsers.associate { it.id to ProgramIdentity.Files }
    }
    val filesAtCorner = window?.fileBrowsers?.any { it.id == topRightPane } == true
    val tiledToolbarVisible=remember(displayedSession,window?.id) {mutableStateOf(false)}
    val tiledPaneMenu=remember(displayedSession,window?.id) {mutableStateOf<String?>(null)}
    val openPaneControls: (() -> Unit)?=when {
        singlePane!=null -> ({showSinglePaneActions=true})
        ready && tiles!=null && chosen.isNotBlank() -> ({tiledPaneMenu.value=chosen})
        else -> null
    }
    val paneControlsVisible=showSinglePaneActions || tiledToolbarVisible.value
    val showWorkspaceEye=!paneControlsVisible && !pinnedSidebar && activityBadges.outsideTab(activeWindowId)>0
    val menuAvailable= !paneControlsVisible && !pinnedSidebar && !keyboardShown && !keyboardVisible && composer==null && keyboardPopupBackdrop.visiblePanels==0
    val showWorkspaceMenu=menuAvailable && !filesAtCorner
    val topActionsClearance=if(wideSidebar && (showWorkspaceMenu || showWorkspaceEye)) 52.dp else 0.dp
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
        if(pendingMinimize==id) return
        val tab=window ?: return
        val pane=tab.layout.firstOrNull {it.id==id && it.floating && !it.minimized} ?: return
        val tiled=tab.tiledPanes().firstOrNull()
        val returnsToCarousel=tiled!=null && (!multiplePanes || !unfoldedFullScreen ||
            multiPaneTiles(tab,tiled.id,allowFloatingOverlay,allPanes=true)==null)
        if(client.minimizeFloating(displayedSession,tab.id,pane,optimistic=model.minimizeFloatingPanes)) {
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
    val terminalReveal=Modifier.terminalTabReveal(Color(palette.background),tabFade,TabBarPosition.BOTTOM,incomingTabFrameReady)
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
    val command=sidebarNavigation.activityCommand
    LaunchedEffect(command,navigation,state.connected,state.selectedBlock,window) {
        if(command==null) return@LaunchedEffect
        val target=command.target
        val record=target.record
        if(model.activeServer.id!=target.server.id || model.activeServer.endpoint!=target.server.endpoint ||
            !state.connected || navigation.id!=command.request) {
            sidebarNavigation.activityCommand=null
            return@LaunchedEffect
        }
        if(navigation.pending) return@LaunchedEffect
        sidebarNavigation.activityCommand=null
        if(state.selectedSession!=record.session || state.selectedBlock!=record.block || window==null) return@LaunchedEffect
        val pane=window.blocks.firstOrNull {it.id==record.block} ?: return@LaunchedEffect
        when(command.kind) {
            ActivityCommandKind.RIGHT,ActivityCommandKind.BELOW->client.createPane(
                if(command.kind==ActivityCommandKind.RIGHT) PaneSplit.RIGHT else PaneSplit.BELOW,pane.id)
            ActivityCommandKind.LEFT->client.createPane(PaneSplit.LEFT,pane.id)
            ActivityCommandKind.ABOVE->client.createPane(PaneSplit.ABOVE,pane.id)
            ActivityCommandKind.RENAME->renameTab=TabRenameRequest(TerminalRenameTarget(window.id,pane.id,false,pane.label)) {
                client.editTerminal(record.session,window.id,pane.id,"rename_pane",label=it)
            }
            ActivityCommandKind.FLOAT->if(window.layout.any {it.id==pane.id && it.floating}) dockFloatingPane=pane.id
                else if(window.tiledPanes().size>1) client.editTerminal(record.session,window.id,pane.id,"float_pane")
            ActivityCommandKind.CLOSE->closeTarget=closePaneTarget(pane)
        }
    }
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
        if(controlled && composer==null) {
            terminalView?.requestFocus()
            client.applySize()
        }
    }
    // A modal drawer holds window focus until it closes. Keep the keyboard request until the terminal can receive it.
    val windowFocused=LocalWindowInfo.current.isWindowFocused
    val fullSidebarOpen=!pinnedSidebar && (sidebarOpen || model.activityVisible)
    val modalSlide=updateTransition(fullSidebarOpen,label="Modal sidebar")
    val modalReveal=modalSlide.animateFloat(
        transitionSpec={MaterialTheme.motionScheme.defaultSpatialSpec()},label="Sidebar push"
    ) { if(it) 1f else 0f }
    val showModalPanel=fullSidebarOpen || modalSlide.currentState || modalSlide.isRunning
    LaunchedEffect(controlled,client.keyboardRequest,terminalView,displayedBlock,drawer,windowFocused,fullSidebarOpen) {
        if(fullSidebarOpen) {
            if(client.keyboardRequest.isNotEmpty()) client.keyboardShown()
            return@LaunchedEffect
        }
        val view=terminalView
        if(windowFocused && drawer==null && composer==null && controlled && view!=null && client.keyboardRequest.isNotEmpty() && client.keyboardRequest==displayedBlock) {
            view.keyboard()
            client.keyboardShown()
        }
    }
    val chosenBlock=blocks.firstOrNull {it.id==chosen}
    val paneTitle=if(model.servers.isEmpty()) stringResource(R.string.app_name) else
        (state.programs[chosen] ?: ProgramIdentity.Loading).let { program ->
            val title = program.paneTitle(chosenBlock?.label.orEmpty(),state.titles[chosen].orEmpty())
            program.displayNameForTitle(title)
        }
    val workspaceBackdrop=rememberBackdropCapture(routeChoice!=null || (drawer!=null && !fullPagePreferences) || modalActivity || dockFloatingPane!=null || closeTarget!=null || renameTab!=null || sidebarCloseTab!=null || renameSessionTarget!=null || closeSessionTarget!=null)
    val captureKeyboardPopup=rememberBackdropCapture(LocalGlassEffects.current && keyboardPopupBackdrop.visiblePanels>0)
    val captureLiquidBackdrop=rememberBackdropCapture((windowLiquidBackdrop?.visibleSurfaces ?: 0)>0)
    val sidebarDrawerVisible=!pinnedSidebar && sidebarOpen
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
    val contentInsets=workspaceInsets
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
    fun renameExpressiveTab(tab: WindowItem) {
        val session=model.sessionTargets.firstOrNull {it.key==currentSessionKey} ?: return
        val item=session.tabItems?.firstOrNull {it.id==tab.id} ?: return
        renameTab=TabRenameRequest(TerminalRenameTarget(tab.id,tab.id,true,tab.label)) {
            model.editSidebarTab(SidebarTabTarget(session,item),it)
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
        (composer!=null || trackNoticeObstacles || undoClose!=null || showConnectionNotice || ownerBackdrop ||
            showSinglePaneActions || dockedFloats.isNotEmpty() || showNeovimShortcuts),Color(palette.background))
    val promptOverlay: (@Composable BoxScope.() -> Unit)?=if(composer!=null) ({
        PromptComposer(composer,terminalHaze,liquidOverlayBackdrop, exitProgress = { composerExit.value }, onClose = ::closeComposer)
    }) else null
    val fileTargets = remember(model.activeServer.id, displayedSession, window?.id) { mutableStateMapOf<String,BrowserLocation>() }
    val filesFocused = window?.fileBrowsers?.any { it.id == chosen } == true
    LaunchedEffect(model.activeServer.id, displayedSession, chosen, filesFocused) {
        if (filesFocused) workspaceView.hideWorkspaceIme()
    }
    val filesDockLeft=remember {mutableStateOf<Float?>(null)}
    val filesTabLeft=remember {mutableStateOf<Float?>(null)}
    val folderRefresh = remember {mutableStateMapOf<String,Int>()}
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target=model.pendingFolderUpload
        model.pendingFolderUpload=null
        if(uri!=null && target!=null) withUploadNetwork({
            model.images.start(uri,ImageTarget(target.server.id,target.server.endpoint,target.session,target.block,
                0,0,ProgramKind.TERMINAL,target.path,target.path),onInserted={
                folderRefresh[target.block]=(folderRefresh[target.block] ?: 0)+1
            })
        })
    }
    fun paneLayoutActions(): List<TerminalDrawerAction> {
        val tiled=window?.layout.orEmpty().filterNot {it.floating}.map {it.id}
        return buildList {
            if(ready && window!=null && chosenBlock!=null) {
                val placement=window.layout.firstOrNull {it.id==chosen}
                val tiledCount=window.tiledPanes().size
                val zoomed=window.zoomed==chosen
                if(!zoomed || tiles==null) {
                    val create: (PaneSplit)->Unit = { split ->
                        client.createPane(split,chosen,keepTiled=floatingOverlay.any {it.id==chosen})
                    }
                    for ((split,alternate) in listOf(PaneSplit.RIGHT to PaneSplit.LEFT, PaneSplit.BELOW to PaneSplit.ABOVE)) {
                        add(TerminalDrawerAction(split.label,split.icon,
                            alternate=SplitOption(alternate) {create(alternate)}) {create(split)})
                    }
                    if(placement?.floating==false && tiledCount>1 && (tiles==null || allowFloatingOverlay)) {
                        add(TerminalDrawerAction("Float",ChromeIcon.FLOAT) {
                            client.editTerminal(displayedSession,window.id,chosen,"float_pane",focus=tiles!=null)
                        })
                    }
                    if(placement?.floating==true && tiledCount>0) {
                        add(TerminalDrawerAction("Dock",ChromeIcon.FLOAT,opensDrawer=true) {
                            closeDrawers()
                            dockFloatingPane=chosen
                        })
                    }
                }
                if (!zoomed && chosen in tiled && tiled.size>1) {
                    add(TerminalDrawerAction("Swap",ChromeIcon.SWITCH_SESSIONS,opensDrawer=tiled.size>2) {
                        if (tiled.size==2) client.dropPane(displayedSession,window.id,chosen,tiled.first {it!=chosen},PaneDropPosition.CENTER,tiled)
                        else pushDrawer(WorkspaceDrawer.SWAP_PANE)
                    })
                }
                if(activeFloating!=null) {
                    add(TerminalDrawerAction("Minimize floating pane",ChromeIcon.MINIMIZE) {minimizeFloating(chosen)})
                }
            }
        }
    }
    val uploadToFolder: (FileDownloadTarget)->Unit={ target ->
        model.pendingFolderUpload=target
        folderPicker.launch(arrayOf("*/*"))
    }
    CompositionLocalProvider(
        LocalFilesWorkspace provides window?.let { FilesWorkspace(model.activeServer, displayedSession, it.fileBrowsers.map { browser -> browser.id }.toSet(), model.downloads, fileTargets, fontSize.toFloat(),
            topRightPane.takeIf { filesAtCorner && showWorkspaceEye }, { temporarilyHidden=false;model.showActivity(true) },
            topMenuPane=topRightPane.takeIf {filesAtCorner && menuAvailable},onMenu={pushDrawer(WorkspaceDrawer.ACTIONS)},
            onPaneControls=openPaneControls,hideHeaderButtons=paneControlsVisible,actionsInPane=hideTiledDock || keyboardShown || keyboardVisible,
            onUpload=uploadToFolder,refresh=folderRefresh,dockLeft=filesDockLeft,tabLeft=filesTabLeft) },
        LocalWorkspaceNoticeObstacles provides noticeObstacles.takeIf {trackNoticeObstacles || (composer!=null)},
        LocalKeyboardPopupBackdrop provides keyboardPopupBackdrop,
        LocalWorkspaceLiquidBackdrop provides liquidOverlayBackdrop,
    ) {
    val liquidSource=if(captureLiquidBackdrop && LocalGlassEffects.current && !LocalThemeTransition.current)
        windowLiquidBackdrop?.source() ?: Modifier else Modifier
    val floatingControls = panelShown
    val sidebarGap=if(pinnedSidebar) PinnedSidebarGap else 0.dp
    val safeTop = if(floatingControls) WindowInsets.safeDrawing.getTop(keyboardDensity) else 0
    val overlayTop = { safeTop }
    val dockHaze = if (floatingControls && model.glassEffects) remember { HazeState() } else null
    val typing=keyboardShown || composer!=null || quickOpen
    LaunchedEffect(client,typing) {client.typing(typing)}
    // A files pane takes no terminal keys, and its actions live in the dock.
    val persistentToolbar=!model.toolbarWithKeyboardOnly && !filesFocused
    val compactControls=keyboardShown || composer!=null || (quickOpen && quickOverKeyboard)
    if(!panelShown || !compactControls || model.toolbarWithKeyboardOnly) AppGestureBarContrast(!palette.dark)
    val groupedLatestPane = chosen.takeIf { floatingControls && (!hideTiledDock || compactControls) && ready && chosen==liveBlock && headerScrollback }
    val groupedLatest = if(groupedLatestPane!=null) client::scrollToBottom else null
    val sharedKeyHost=pinnedSidebar && panelShown && model.servers.isNotEmpty()
    var measuredKeyHeight by remember {mutableIntStateOf(0)}
    val sharedKeyHeight=if(sharedKeyHost) with(keyboardDensity) {measuredKeyHeight.toDp()} else 0.dp
    val floatingFocused=activeFloating!=null && dockedFloats.any {it.id==activeFloating.id}
    val contextPane=if(floatingFocused) client.floatingNavigation.returnPane(displayedSession,window) else null
    val dockProgram=panePrograms[contextPane ?: chosen] ?: ProgramIdentity.Terminal
    val tabTitle = window?.expressiveTabTitle(window.blocks.indexOfFirst {it.id==contextPane}.takeIf {it>=0} ?: client.tabPaneIndex(window),
        windows.indexOfFirst { it.id == activeWindowId } + 1, state).orEmpty()
    val dockSwipeMap=remember(displayedSession,activeWindowId) {mutableStateOf<SwipeMap?>(null)}
    val wideKeyRow=unfoldedFullScreen
    val wideTyping=wideKeyRow && compactControls
    @Composable fun PaneIndicators(compact: Boolean=false, mini: Boolean=false) {
        val indicatorPanes=when {
            !model.minimizeFloatingPanes -> blocks
            activeFloating!=null -> window.tiledPanes()
            tiles==null -> carouselBlocks
            else -> visibleBlocks.filter {block->
                tiles.any {it.id==block.id} || floatingOverlay.any {it.id==block.id}
            }
        }
        AnimatedVisibility(visible=!floatingFocused,
            enter=expandHorizontally(animationSpec=MaterialTheme.motionScheme.fastSpatialSpec()),
            exit=shrinkHorizontally(animationSpec=MaterialTheme.motionScheme.fastSpatialSpec())) {
            ExpressivePanePill(indicatorPanes,chosen,panePrograms,state.workingBlocks,
            ::openPane,
            {pushDrawer(WorkspaceDrawer.PANES)},activityBadges.panes,dockSwipeMap.value,compactWhenNeeded=compact,miniDock=mini)
        }
    }
    val buttonPanes=dockedFloats
    val currentFloatingId=activeFloating?.id
    val switchingTiledPane=state.connected && !state.creating && pendingRequest==null &&
        navigation.session==null && navigation.block!=null && requested?.floating==false &&
        window.blocks.any {it.id==state.selectedBlock}
    val chooseFloating: (String)->Unit={id->if(id==currentFloatingId) minimizeFloating(id) else restoreFloating(id)}
    val floatingButton: (@Composable (Modifier)->Unit)?=if(buttonPanes.isNotEmpty()) ({modifier->
        ExpressiveFloatingPaneButton(buttonPanes,currentFloatingId,panePrograms,state.titles,state.directories,
            activityBadges.panes,ready,onChoose=chooseFloating,
            onBounds={floatingMotion.dockBounds=it},modifier=modifier,minimizing=pendingMinimize,swipe=if(currentFloatingId!=null) dockSwipeMap.value else null,
            switchingPane=switchingTiledPane)
    }) else null
    val keyboardCompose = if(canCompose && composer==null) ::openPrompt else null
    fun openSessionsSidebar() {
        workspaceView.hideWorkspaceIme()
        temporarilyHidden=false
        expressiveTabs=false
        model.showActivity(false)
        sidebarOpen=true
    }
    var controlsHeight by remember { mutableIntStateOf(0) }
    val floatingControlsHeight=if(floatingControls) with(keyboardDensity) {controlsHeight.toDp()} else 0.dp
    // Tiled panes stop above system navigation. Only the part of the dock inside their
    // viewport needs additional clearance; imePadding already handles the open keyboard.
    val tiledControlsHeight=if(tiles!=null) with(keyboardDensity) {
        val navBelowPanes=(WindowInsets.navigationBars.getBottom(this)-WindowInsets.ime.getBottom(this)).coerceAtLeast(0)
        (floatingControlsHeight-navBelowPanes.toDp()).coerceAtLeast(0.dp)
    } else floatingControlsHeight
    val wideTypingInset=tiledControlsHeight.takeIf {floatingControls && (wideTyping || (persistentToolbar && !compactControls && hideTiledDock))}
    val quickExit = remember(quickOpen) { Animatable(0f) }
    fun returnToKeyboard() {
        restoringIme=true
    }
    LaunchedEffect(restoringIme) {
        if(restoringIme) {
            quickExit.animateTo(1f, tween(170, easing = androidx.compose.animation.core.FastOutLinearInEasing))
            showKeyboard()
            awaitQuickPanelKeyboard(keyboardInsets,keyboardTarget,keyboardDensity)
            quickHeight=0
        }
    }
    BackHandler(quickOpen) {
        quickHeight=0
        workspaceView.hideWorkspaceIme()
    }
    val workspaceKeyRow: @Composable (Boolean)->Unit = { floating ->
        WorkspaceBottomBar(model,client,state,changingSession,
            controlled,ready,keyboardVisible || quickOpen,keyTarget,extraKeys,
            floating=floating,floatingHaze=dockHaze,onPaste=::pasteClipboard,quickOpen=quickOpen,
            onSettings=if(composer==null) ::openSettings else null,
            onQuickActions={
                    when {
                        composer!=null -> closeComposer()
                        quickOpen -> if(quickOverKeyboard) returnToKeyboard() else quickHeight=0
                        else -> {
                            quickOverKeyboard=keyboardShown
                            quickHeight=keyboardInsets.getBottom(keyboardDensity).coerceAtLeast(with(keyboardDensity){200.dp.roundToPx()})
                            workspaceView.hideWorkspaceIme()
                        }
                    }
                },
            composer=composer,onSendPrompt=::sendPrompt,onCompose=null,

            onShowSidebar=if(wideKeyRow && !floating) restoreSidebar else null,
            inlineTitle=if(!floating && wideKeyRow && (tabTitle.isNotBlank() || floatingButton!=null)) ({
                DockedTabGroup(tabTitle,floatingButton) {
                    TypingTabTitle(tabTitle,dockProgram,{expressiveTabs=true},::openSessionsSidebar,docked=true,onPrevious=switchWorkspace,
                    panes=if(blocks.isEmpty()) null else ({ PaneIndicators(compact=true) }))
                }
            }) else null,
            inlineKeyboard=if(!floating && wideKeyRow) ({
                // Hiding the local IME does not depend on the destination pane acknowledging focus.
                TypingKeyboardButtons(::toggleKeyboard,!quickOpen && keyboardShown,
                    quickOpen || keyboardShown || ready,if(controlled) ({pasteClipboard()}) else null,groupedLatest,keyboardCompose)
            }) else null) {
            if(quickOpen) {
                val navigationBars=WindowInsets.navigationBars
                val closePane=if(ready && chosenBlock!=null && (window?.visiblePanes()?.size ?: 0)>1) ({
                    closeTarget=closePaneTarget(chosenBlock)
                }) else null
                QuickActionPanel(allowInput=controlled && chosen==liveBlock,canAttach=model.images.state==null,
                    canCompose=canCompose,keysOpen=extraKeys.value,layout=paneLayoutActions().filter {it.icon!=ChromeIcon.MINIMIZE},
                    onCompose=::openPrompt,onPaste={pasteClipboard();if(quickOverKeyboard) showKeyboard()},onPhoto=::chooseImage,onFile=::chooseFile,
                    onKeys={if(quickOverKeyboard) {requestedFunctionKeys=!extraKeys.value;showKeyboard()} else extraKeys.value=!extraKeys.value},onClosePane=closePane,
                    onMenu={pushDrawer(WorkspaceDrawer.ACTIONS)},onDismiss={quickHeight=0},
                    modifier=Modifier.clipToBounds().layout { measurable,constraints ->
                        // The panel slides within its slot. The incoming IME consumes the slot from below.
                        val panel=measurable.measure(constraints.copy(minHeight=0))
                        val nav=navigationBars.getBottom(this)
                        val travel=(quickHeight-nav).coerceAtLeast(1)
                        val overlap=(keyboardInsets.getBottom(this)-nav).coerceAtLeast(0)
                        val height=if(restoringIme) (panel.height-overlap).coerceAtLeast(0)
                            else (panel.height*(1f-overlap.coerceAtMost(travel).toFloat()/travel)).roundToInt()
                        layout(panel.width,height) {
                            panel.placeRelative(0,(panel.height*quickExit.value).roundToInt())
                        }
                    },onTerminalKey={client.keyForTarget(it,keyTarget)},
                    onCloseTab=if(ready && window!=null) ({closeTarget=closeTabTarget(window)}) else null)
            }
        }
    }
    DockMotionHost(true) {
    Box(Modifier.fillMaxSize().then(liquidSource)
        .then(if(!wideSidebar && showModalPanel) Modifier.sidebarSlideOffset { modalReveal.value.coerceIn(0f,1f) } else Modifier)
        .then(if(reveal!=null) Modifier.padding(start=workspaceInset).offset {
            IntOffset((sidebarWidth*reveal.value-workspaceInset).roundToPx(),0)
        } else Modifier).clipToBounds()) {
    Surface(Modifier.fillMaxSize()
        .then(if((captureKeyboardPopup && keyboardPopupBackdrop.liquid==null) ||
            (palette.dark && model.glassEffects && workspaceBackdrop)) Modifier.captureHaze(workspaceHaze) else Modifier)
        .then(if(fullPagePreferences || fullSidebarOpen) Modifier.semantics {hideFromAccessibility()} else Modifier),
        color=MaterialTheme.colorScheme.background) {
        // The workspace leaves the navigation inset to the lowest element. imePadding consumes
        // the keyboard first so that element's navigation padding shrinks when the keyboard opens.
            @Composable fun MiniDock() {
                TypingControls(::toggleKeyboard,!quickOpen && keyboardShown,quickOpen || keyboardShown || ready || !compactControls,haze=dockHaze,
                    onPaste=if(controlled) ({pasteClipboard()}) else null, tabTitle=tabTitle,
                    program=dockProgram,
                    onTabs={expressiveTabs=true},onSessions=::openSessionsSidebar,onLatest=groupedLatest,onCompose=keyboardCompose,onRestoreSidebar=restoreSidebar,onPrevious=switchWorkspace,floatingButton=floatingButton,
                    panes=if(blocks.isEmpty()) null else ({ PaneIndicators(compact=true,mini=true) }))
            }
            val controlRow: @Composable (Boolean) -> Unit = { showKeys -> Box(Modifier.fillMaxWidth()) {
                var dockHeight by remember { mutableIntStateOf(0) }
                val mini=persistentToolbar && model.compactFloatingDock
                val fade=if(!showKeys && persistentToolbar) Modifier.floatingToolbarFade(
                    MaterialTheme.colorScheme.surface,sidebarGap,if(mini) CompactDockActionHeight else DockActionHeight) { if(hideTiledDock) 0 else dockHeight } else Modifier
                Column(fade) {
                    if(!showKeys) {
                        if(!hideTiledDock) Box(Modifier.onSizeChanged { dockHeight=it.height }) {
                            if(mini) MiniDock() else ExpressiveDock(tabTitle,sessionLabel ?: displayedSession,windows.size,
                            expressiveTabs,windows.any { it.id!=activeWindowId && it.blocks.any { block->block.id in state.workingBlocks } },
                            onTabs={expressiveTabs=!expressiveTabs},onSessions=::openSessionsSidebar,
                            onPrevious=switchWorkspace,onKeyboard=::toggleKeyboard,wide=unfoldedFullScreen,haze=dockHaze,onLatest=groupedLatest,onCompose=keyboardCompose,onRestoreSidebar=restoreSidebar,floatingButton=floatingButton,contextProgram=dockProgram.takeIf {floatingFocused},filesFocused=filesFocused,
                            fileAction={joined->fileTargets[chosen]?.let {BrowserActionButton(it,model.downloads,uploadToFolder,joined)}},
                            toolbarBelow=persistentToolbar,panes={ PaneIndicators() })
                        }
                        if(persistentToolbar) workspaceKeyRow(true)
                    } else {
                        if(!unfoldedFullScreen) {
                            MiniDock()
                        }
                        if(pinnedSidebar) Spacer(Modifier.height(sharedKeyHeight))
                        else if(unfoldedFullScreen) workspaceKeyRow(false)
                        else Box(Modifier.dockLandingSpace()) { workspaceKeyRow(false) }
                    }
                }
            } }
            val workspaceControls: @Composable () -> Unit = {
                ExpressiveKeyboardTransition(compactControls, bounceOnClose=!hideTiledDock, persistentToolbar=persistentToolbar, content=controlRow)
            }
        if(model.servers.isEmpty()) {
            Box(Modifier.fillMaxSize().imePadding()) {
                EmptyServerContent(onAdd={pushDrawer(WorkspaceDrawer.ADD_SERVER)},
                    onScan={pushDrawer(WorkspaceDrawer.SCAN_SERVER)},onSettings=::openSettings)
                if(showTransferLayer) WorkspaceTransferNotices(terminalHaze)
            }
        } else Box(Modifier.fillMaxSize().windowInsetsPadding(if(floatingControls) contentInsets.only(WindowInsetsSides.Horizontal) else contentInsets).imePadding()
            .then(if(panelShown) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))) {
            Column(Modifier.fillMaxSize()) {

            Box(Modifier.weight(1f).fillMaxWidth()
                .padding(start=sidebarGap)
                .then(if(dockHaze != null) Modifier.captureHaze(dockHaze) else Modifier)) {
                Column(Modifier.fillMaxSize()) {
                    if(!connectionRequested && state.phase=="disconnected" && !client.hasScreen) {
                        Surface(Modifier.padding(top=52.dp).padding(12.dp),shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface) {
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
                        ) {
                        val paneCoordinates=remember {arrayOfNulls<LayoutCoordinates>(1)}
                        val viewLocation=remember {IntArray(2)}
                        val paneCornerSize=44.dp
                        val cornerSize=with(keyboardDensity) {paneCornerSize.toPx()}
                        val rightCorner=LocalLayoutDirection.current==LayoutDirection.Ltr
                        Box(Modifier.weight(1f).fillMaxHeight()
                            .windowInsetsPadding(if(tiles!=null) WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                                else WindowInsets(bottom=0.dp))
                            .onPlaced {floatingMotion.workspaceOrigin=it.positionInWindow()}
                            .then(if(singlePane==null) Modifier else Modifier.onGloballyPositioned {paneCoordinates[0]=it}
                                .semantics {
                                    if(!showSinglePaneActions) customActions=listOf(CustomAccessibilityAction("Show pane actions") {
                                        showSinglePaneActions=true;true
                                    })
                                })) {
                        val onView: (TerminalView)->Unit={view->
                            terminalView=view
                            if(canRevealCursor) onTerminalView?.invoke(view)
                            view.onPaneControlsTap=if(singlePane==null) null else tap@{x,y->
                                val coordinates=paneCoordinates[0]?.takeIf {it.isAttached} ?: return@tap false
                                view.getLocationInWindow(viewLocation)
                                val point=coordinates.windowToLocal(Offset(viewLocation[0]+x,viewLocation[1]+y))
                                val fromEnd=if(rightCorner) coordinates.size.width-point.x else point.x
                                val fromStart=coordinates.size.width-fromEnd
                                val atEnd=fromEnd>=0 && fromEnd<cornerSize
                                val atStart=fromStart>=0 && fromStart<cornerSize
                                val top=overlayTop() + if(atEnd) with(keyboardDensity) {topActionsClearance.roundToPx()} else 0
                                val inCorner=(atStart || atEnd) && point.y>=top && point.y<top+cornerSize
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
                        val captureTerminal=composer!=null || dockedFloats.isNotEmpty() || wheelBackdrop || ownerBackdrop || showConnectionNotice ||
                            model.images.state!=null || PortForwards.linkNotice!=null || undoClose!=null || showSinglePaneActions
                        CompositionLocalProvider(LocalFooterDrawsFade provides (floatingControls && persistentToolbar && !compactControls)) {
                            if(carouselBlocks.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                                Text("Floating panes minimized",style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            else if(tiles!=null && window!=null) MultiPaneLayout(
                                client,displayedSession,window.id,tiles,chosen,liveBlock,controlled,state.programs,state.mirrorWaiting,
                                fontSize,onFocus={id,grid->client.selectBlock(id,grid,keepTiled=true)},
                                onView=onView,onImage=imageCommit,onPaste=::pasteClipboard,imeEnterSubmits=model.enterSubmits,
                                keyboardChrome={0},extendsUnderNavigation=false,
                                fitToKeyboard=fitKeyboardViewport,groupedLatestPane=groupedLatestPane,wideTypingInset=wideTypingInset,
                                hazeState=terminalHaze,captureBackdrop=captureTerminal,
                                bottomPaddingDp=if(dockedFloats.isNotEmpty()) 28 else 6,
                                floatingControlsHeight=tiledControlsHeight,splits=window.splits,zoomed=window.zoomed,paneActionsEnabled=ready,closedDockVisible=!hideTiledDock,topActionsClearance=topActionsClearance,
                                paneMenuState=tiledPaneMenu,onPaneToolbarVisible=({tiledToolbarVisible.value=it}),
                                otherOwnedBlocks=state.otherOwnedBlocks,
                                floatingPanes=floatingOverlay,allowFloat=allowFloatingOverlay && tiles.size>1,
                                onSwipeFloating=if(dockedFloats.size>1) ({step->client.swipePane(step,keepTiled=true)}) else null,
                                onMinimizeFloating=::minimizeFloating,onDockFloating={dockFloatingPane=it},
                                onClosePane={id->blocks.firstOrNull {it.id==id}?.let {closeTarget=closePaneTarget(it)}},
                                floatingMotion=floatingMotion,tabOutlineOpacity={tabFade.value},typography=model.terminalTypography,
                                overlayLayer=liquidOverlayBackdrop,composer=promptOverlay,
                            )
                            else LiveTerminal(client,carouselBlocks,chosen,liveBlock,state.programs,controlled,fontSize,
                                client::type,client::scroll,client::wheel,client::takeControl,client::scrollToBottom,client::resize,{id->if(model.minimizeFloatingPanes && activeFloating!=null) openPane(id) else client.selectBlock(id)},{pushDrawer(WorkspaceDrawer.PANES)},onView,
                                Modifier.fillMaxSize().then(terminalReveal)
                                    .then(if(liquidOverlayBackdrop!=null) Modifier.layerBackdrop(liquidOverlayBackdrop) else Modifier),
                                bottomOverlayInset=floatingControlsHeight + 4.dp,
                                dockSwipeMap=dockSwipeMap,floatingDock=dockedFloats.isNotEmpty(),paneLayout=window?.layout.orEmpty(),titles=state.titles,directories=state.directories,
                                hazeState=terminalHaze,captureBackdrop=captureTerminal,onImage=imageCommit,onPaste=::pasteClipboard,imeEnterSubmits=model.enterSubmits,
                                keyboardChrome={0},extendsUnderNavigation=false,
                                fitToKeyboard=fitKeyboardViewport,groupedLatestPane=groupedLatestPane,wideTypingInset=wideTypingInset,
                                squareCorners=squarePaneCorners || floatingControls,
                                floatingMotion=floatingMotion,
                                paneIndicatorStyle=model.paneIndicatorStyle,scrollbackHeaderPx=if(floatingControls) WindowInsets.statusBars.getTop(keyboardDensity) else 0,typography=model.terminalTypography,
                                slideToChosen=true)
                        }
                        if(floatingControls && pinnedSidebar && tiles!=null && tiles.size>1) {
                            Spacer(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                                .windowInsetsTopHeight(WindowInsets.statusBars)
                                .background(MaterialTheme.colorScheme.background))
                        } else if(floatingControls && !(tiles==null && filesAtCorner)) {
                            val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 20.dp
                            val color = Color(LocalTerminalPalette.current.background)
                            Spacer(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top).surfaceEdgeFade(color, atTop = true))
                        }
                        if(showSinglePaneActions && window!=null && singlePane!=null) {
                            val placement=window.layout.firstOrNull {it.id==singlePane.id}
                            val tiledCount=window.layout.count {!it.floating}
                            PaneCornerActions(
                                Modifier.align(Alignment.TopEnd).offset {IntOffset(0,overlayTop())}.padding(top=topActionsClearance).padding(6.dp),
                                enabled=true,hazeState=terminalHaze,
                                onFiles={showSinglePaneActions=false;client.openFiles(window,singlePane.id)},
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
                            Modifier.align(Alignment.TopCenter).offset {IntOffset(0,overlayTop())}.padding(8.dp),
                            hazeState=terminalHaze)
                        if(tiles==null) OtherOwnerNotice(chosen,!filesFocused && state.otherOwner && !controlled,ready,client.screenDimensions,{client.takeControl()},
                            otherOwnerNoticePosition(overlayTop,if(showSinglePaneActions && singlePane!=null) paneCornerSize else 0.dp, start=floatingControls),
                            hazeState=terminalHaze,onVisibleChange={ownerBackdrop=it})
                        if(showNeovimShortcuts) {
                            NeovimShortcutButton(model.neovimShortcuts,keyTarget,controlled,
                                onChoose={item,target->client.neovimShortcut(item,target)},onCustomize={pushDrawer(WorkspaceDrawer.NEOVIM)},layout=model.neovimShortcutLayout,effect=model.neovimShortcutEffect,hapticsEnabled=model.neovimShortcutHaptics,hazeState=terminalHaze,onExpandedChange={wheelBackdrop=it},popupBackdrop=windowLiquidBackdrop,
                                modifier=Modifier.fillMaxSize(),position=model.neovimShortcutPosition,onPosition=model::moveNeovimShortcut,bottomInset=(if(dockedFloats.isNotEmpty() || carouselBlocks.size>1) 64.dp else 10.dp))
                        }
                        val minimizingId=floatingMotion.minimizing?.id
                        MinimizingFloatingPane(floatingMotion,window?.layout?.any {it.id==minimizingId && it.minimized}==true) {
                            pendingMinimize!=null || tiles!=null || chosen.isBlank() || chosen in client.paneFrames ||
                                (chosen==liveBlock && display.value.hasScreen)
                        }

                        if(tiles==null) promptOverlay?.invoke(this)
                        }
                    } else Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp),contentAlignment=Alignment.Center) {
                        if(connectionNotice!=null) ConnectionNotice(connectionNotice,::retryConnection,host=model.activeServer,
                            onHosts={pushDrawer(WorkspaceDrawer.SERVERS)})
                        else if(state.connected || !connectionRequested) Text(if(state.connected) "Choose a session, or start a new one." else "Your terminals, anywhere.",
                            fontFamily=MonoUi,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if(showTransferLayer) WorkspaceTransferNotices(terminalHaze) {
                    model.images.state?.let {status->
                        ImageUploadOverlay(status,model.images::retry,model.images::cancel,
                            retryable=model.images.retryable,hazeState=terminalHaze)
                    }
                }
                undoClose?.let { close ->
                    ClosedTerminalNotice(
                        tab=close.tab,hazeState=terminalHaze,
                        onUndo={client.undoClose(close.serial)},onDismiss={dismissedUndo=close.serial},
                        modifier=Modifier.align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                            .padding(horizontal=8.dp,vertical=6.dp)
                            .clearTopActions(showWorkspaceEye,showWorkspaceMenu),
                    )
                }
                // Loading feedback must not resize the terminal grid during navigation.
                if((state.creating || navigation.pending)) {
                    if(connectionNotice==null && state.connected && state.error.isBlank() && undoClose==null) {
                        val waiting = when {
                            navigation.block != null -> ConnectionNoticeKind.OPENING_PANE
                            navigation.session != null -> ConnectionNoticeKind.OPENING_SESSION
                            else -> ConnectionNoticeKind.WAITING_FOR_HOST
                        }
                        key(client, navigation.id, waiting) {
                            var show by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) { kotlinx.coroutines.delay(400); show=true }
                            if(show) ConnectionNotice(ConnectionFeedback(waiting),::retryConnection,
                                Modifier.align(Alignment.TopCenter)
                                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                                    .padding(horizontal=8.dp,vertical=6.dp)
                                    .clearTopActions(showWorkspaceEye,showWorkspaceMenu),hazeState=terminalHaze)
                        }
                    }
                }

            }
            }
            ExpressiveTopActions(
                showEye=showWorkspaceEye && !filesAtCorner,
                showMenu=showWorkspaceMenu,onPaneControls=openPaneControls,
                onActivity={temporarilyHidden=false;model.showActivity(true)},onMenu={pushDrawer(WorkspaceDrawer.ACTIONS)},
                modifier=Modifier.align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(top=4.dp,end=12.dp),
            )
            if (floatingControls) {
                Box(Modifier.align(Alignment.BottomCenter).workspaceNoticeObstacle(FloatingControlsNoticeAnchor)
                    .onSizeChanged { controlsHeight=it.height }) { workspaceControls() }
                if(expressiveTabs) Box(Modifier.fillMaxSize().windowInsetsPadding(contentInsets.only(WindowInsetsSides.Top))) {
                    ExpressiveTabs(windows,activeWindowId,state,client::tabPaneIndex,client::selectWindow,client::createTab,
                        onSidebar=::openSessionsSidebar,onDismiss={expressiveTabs=false},onPrevious=switchWorkspace.takeIf {ready},
                        onRename=::renameExpressiveTab,onClose={closeTarget=closeTabTarget(it)},onMove=client::moveTab,
                        controlsClearance=with(keyboardDensity) { controlsHeight.toDp() }+8.dp)
                }
            }
        }
    }
    }
    if(restoreSidebar!=null && !panelShown) Box(Modifier.fillMaxSize().navigationBarsPadding().padding(12.dp),
        contentAlignment=Alignment.BottomStart) {SidebarVisibilityButton(true,restoreSidebar,Modifier.size(56.dp,52.dp))}
    if(showPinnedPanel || showModalPanel) Box(Modifier.fillMaxSize().offset {
        IntOffset(if(showPinnedPanel && reveal!=null) (sidebarWidth*(reveal.value-1f)).roundToPx() else 0,0)
    }) {
        ExpressiveCatalogPanel(unfoldedFullScreen,{sidebarOpen=false;model.showActivity(false)},pinnedWidth,
            slideProgress={if(showPinnedPanel) 1f else modalReveal.value},
            resizeHandle={SidebarResizeHandle(pinnedWidth,ExpressiveSidebarMinWidth,pinnedMaxWidth,true,
                onPreview={sidebarDragWidth=it},onCommit={model.changeWideSidebarWidth(it.value.roundToInt())})}) {
            CompositionLocalProvider(LocalSidebarReveal provides {if(showPinnedPanel) reveal?.value ?: 1f else modalReveal.value}) {
                var lastActivityVisible by remember { mutableStateOf(model.activityVisible) }
                if(fullSidebarOpen || pinnedSidebar) SideEffect { lastActivityVisible=model.activityVisible }
                val sidebarActivityVisible=if(fullSidebarOpen || pinnedSidebar) model.activityVisible else lastActivityVisible
                ExpressiveSessions(model.sessionTargets,model.servers,currentSessionKey,activeWindowId,
                sessionTreeActions,sidebarNavigation,sidebarActivityVisible,model.attentionCount,
                sidebarActivity,latestActivity=if(sidebarNavigation.sort==SidebarSort.LATEST) remember(model.activitySources) {
                    SessionCatalog.latestActivity(model.activitySources)
                } else emptyMap(),hostsLoadingSessions=model.hostsLoadingSessions,hostsLoadingTabs=model.hostsLoadingTabs,onMarkAllSeen=model::markAllActivitySeen,onActivity={sidebarOpen=true;model.showActivity(it)},onClose={sidebarOpen=false;model.showActivity(false)},
                onMore={sidebarOpen=false;model.showActivity(false);pushDrawer(WorkspaceDrawer.ACTIONS)},
                onHide=if(showPinnedPanel) ({
                    restoreActivity=model.activityVisible
                    model.showActivity(false)
                    sidebarOpen=false
                    temporarilyHidden=true
                }) else null,
                onKeyboard=if(!filesFocused && hideTiledDock && panelShown && !compactControls) ::toggleKeyboard else null,
                onCompose=if(canCompose && composer==null) ::openPrompt else null,
                floatingButton=floatingButton,
                footerClearance=sharedKeyHeight,pinned=showPinnedPanel,onTogglePin=if(wideSidebar) ({
                    sidebarOpen=pinnedSidebar
                    model.changeExpressiveSidebarPinned(!pinnedSidebar)
                }) else null,
                onNew={server->sidebarOpen=false;model.showActivity(false);onSidebarNewSession((server ?: model.activeServer).id)}) {query,listPadding,statuses->
                    ExpressiveActivityList(model.activitySources,query,{sidebarOpen=false;model.openActivity(it)},
                        onAction={target,kind->
                            sidebarOpen=false
                            model.openActivity(target)
                            val request=model.activeClient.navigationRequest
                            if(request.session==target.record.session && request.block==target.record.block && model.activeServer.id==target.server.id)
                                sidebarNavigation.activityCommand=ActivityCommand(target,kind,request.id)
                        },statuses=statuses,contentPadding=listPadding,onSeen=model::markActivitySeen,onRefresh=model::refreshActivity,selected={it.server.id==model.activeServerId && it.record.session==displayedSession && it.record.block==chosen},
                        floating={it.server.id==model.activeServerId && it.record.session==displayedSession &&
                            state.windows.any {w->w.layout.any {p->p.id==it.record.block && p.floating}}})
                }
            }
        }
    }
    if(sharedKeyHost) Box(Modifier.fillMaxSize()
        .windowInsetsPadding(contentInsets.only(WindowInsetsSides.Horizontal)).imePadding(),contentAlignment=Alignment.BottomCenter) {
        Box(Modifier.fillMaxWidth().onSizeChanged {measuredKeyHeight=it.height}) {
            ExpressiveKeyboardTransition(compactControls, bounceOnClose=wideKeyRow && !hideTiledDock, persistentToolbar=persistentToolbar) {showKeys->if(showKeys) workspaceKeyRow(false)}
        }
    }
    }
    }

    NetworkPrompts()
    if(model.images.notice.isNotEmpty()) RexAlertDialog(onDismissRequest={model.images.notice=""},title={Text("File upload")},text={Text(model.images.notice)},confirmButton={TextButton(onClick={model.images.notice=""}) {Text("OK")}})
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
                    onNetwork={pushDrawer(WorkspaceDrawer.NETWORK)},onSshKeys={pushDrawer(WorkspaceDrawer.SSH_KEYS)},onClose=onBack,
                    onNeovim={pushDrawer(WorkspaceDrawer.NEOVIM)},arrowJoystickEnabled=model.arrowJoystickEnabled,onArrowJoystick=model::changeArrowJoystick,
                    enterSubmits=model.enterSubmits,onEnterSubmits=model::changeEnterSubmits,
                    hideKeyboardAfterSending=model.hideKeyboardAfterSending,onHideKeyboardAfterSending=model::changeHideKeyboardAfterSending,
                    separateSendAndNewline=model.separateSendAndNewline,onSeparateSendAndNewline=model::changeSeparateSendAndNewline,
                    compactFloatingDock=model.compactFloatingDock,onCompactFloatingDock=model::changeCompactFloatingDock,
                    toolbarWithKeyboardOnly=model.toolbarWithKeyboardOnly,onToolbarWithKeyboardOnly=model::changeToolbarWithKeyboardOnly,
                    toolbarSystemColors=model.toolbarSystemColors,onToolbarSystemColors=model::changeToolbarSystemColors,

                    immersiveStatusBar=model.immersiveStatusBar,onImmersiveStatusBar=model::changeImmersiveStatusBar,
                    paneLayouts=model.paneLayouts,paneOrientation=paneOrientation,onPaneLayout=model::changePaneLayout,
                    paneIndicatorStyle=model.paneIndicatorStyle,onPaneIndicatorStyle=model::changePaneIndicatorStyle,
                    codexTitleAttention=model.experimentalCodexAttention,onCodexTitleAttention=model::changeCodexAttention,
                    allowSessionSwitching=model.allowSessionSwitching,onAllowSessionSwitching=model::changeAllowSessionSwitching,
                    followRexFocus=model.followRexFocus,onFollowRexFocus=model::changeFollowRexFocus,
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
                    onGlassEffects=model::changeGlassEffects,
                    fontSizes=model.fontSizes,onFontSize=model::changeFontSize,
                    typography=model.terminalTypography,onTypography=model::changeTerminalTypography,
                    terminalFonts=model.terminalFonts,onImportFont=model::addTerminalFont,
                    appZoomLevels=model.appZoomLevels,onAppZoom=model::changeAppZoom,currentWidth=tabWidth.first,
                    monochrome=model.expressiveMonochrome,onMonochrome=model::changeExpressiveMonochrome,
                    monochromeIcons=model.expressiveMonochromeIcons,onMonochromeIcons=model::changeExpressiveMonochromeIcons) {onBack()}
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
                val layoutActions=paneLayoutActions()
                val paneCount=window?.visiblePanes()?.size ?: 0
                val controlActions=buildList {
                    if (paneCount>1) add(TerminalDrawerAction("Panes",ChromeIcon.SPLIT,opensDrawer=true) { pushDrawer(WorkspaceDrawer.PANES) })
                    if(ready && chosen.isNotBlank() && chosen==liveBlock && client.hasScreen) {
                        add(TerminalDrawerAction(if(controlled) "Release control" else "Take over",ChromeIcon.POINTER) {
                            if(controlled) client.releaseControl() else client.takeControl()
                        })
                    }
                    if(ready && window!=null && chosenBlock!=null) {
                        val zoomed=window.zoomed==chosen
                        if(zoomed || (tiles!=null && window.tiledPanes().size>1)) {
                            add(TerminalDrawerAction(if(zoomed) "Restore pane layout" else "Zoom pane",
                                if(zoomed) ChromeIcon.UNZOOM else ChromeIcon.ZOOM) {client.zoom(chosen,!zoomed)})
                        }
                    }
                    if(unfoldedFullScreen) add(TerminalDrawerAction(if(multiplePanes) "Single pane" else "Multiple panes", ChromeIcon.MULTI_PANE_LAYOUT) {
                        model.changePaneLayout(paneOrientation,!multiplePanes)
                    })
                }
                WorkspaceActionSheet(::popDrawer) {
                    ContextMenuHeader(sessionLabel ?: "Sessions",
                        listOfNotNull(model.activeServer.label, if(showProgramResume) resumeDetail(state.programResume) else paneTitle).joinToString(" · "),
                        {pushDrawer(WorkspaceDrawer.ACTION_SESSIONS)},palette.dark,
                        {model.changeAppearance(if(palette.dark) Appearance.LIGHT else Appearance.DARK)},::openSettings)
                    layoutActions.chunked(4).forEach {TerminalActionButtons(it,::closeDrawers)}
                    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        ContextMenuRow(listOf(
                            TerminalDrawerAction("Port forwards",ChromeIcon.PORT_FORWARD,opensDrawer=true){pushDrawer(WorkspaceDrawer.FORWARDS)},
                            TerminalDrawerAction("Remote hosts",ChromeIcon.SERVER,opensDrawer=true,onlineHostCount=model.connectedCount){pushDrawer(WorkspaceDrawer.SERVERS)}),::closeDrawers,last=controlActions.isEmpty())
                        controlActions.forEachIndexed {index,action->
                            ContextMenuRow(listOf(action),::closeDrawers,first=false,last=index==controlActions.lastIndex) {
                                if(action.icon==ChromeIcon.SPLIT && window!=null) PanePositionMap(window.layout,chosen,Modifier.size(32.dp,22.dp))
                            }
                        }
                    }
                    if(ready && window!=null) ContextMenuRow(buildList {
                        if(paneCount>1 && chosenBlock!=null) add(TerminalDrawerAction("Close pane",ChromeIcon.CLOSE){closeTarget=closePaneTarget(chosenBlock)})
                        add(TerminalDrawerAction("Close tab",ChromeIcon.CLOSE){closeTarget=closeTabTarget(window)})
                    },::closeDrawers,centered=true)
                }
            }
            if(drawer==WorkspaceDrawer.ACTION_SESSIONS) {
                WorkspaceActionSheet(::popDrawer) {
                    SessionMenu(model.sessionTargets,currentSessionKey,onBack=::popDrawer,
                        onSelect={closeDrawers();model.selectSessionTarget(it.key)},
                        canCreate=ready,onNew={pushDrawer(WorkspaceDrawer.NEW_SESSION)},
                        canEdit=ready && model.renamingSessionKey.isBlank() && model.closingSessionKey.isBlank(),
                        onRename={closeDrawers();model.clearSessionActionError();renameSessionTarget=it},
                        onCloseSession={closeDrawers();model.clearSessionActionError();closeSessionTarget=it})
                }
            }
            if(drawer==WorkspaceDrawer.SWAP_PANE) {
                val tiled=window?.layout.orEmpty().filterNot {it.floating}
                WorkspaceActionSheet(::popDrawer) {
                    SwapMenu(paneTitle,tiled,chosen,ready && window?.zoomed.isNullOrBlank(),{id->
                        val block=window?.blocks?.firstOrNull {it.id==id}
                        (state.programs[id] ?: ProgramIdentity.Terminal).paneTitle(block?.label.orEmpty(),state.titles[id].orEmpty())
                    },model.activeServer.label,::popDrawer) {target->
                        if(window!=null) client.dropPane(displayedSession,window.id,chosen,target,PaneDropPosition.CENTER,tiled.map {it.id})
                        closeDrawers()
                    }
                }
            }
            if(drawer==WorkspaceDrawer.FORWARDS) portForwardContent(::popDrawer)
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
                        client.createPane(split,anchor,keepTiled=allowFloatingOverlay && tiles!=null && floatingOverlay.any {it.id==anchor})
                    },
                    onClosePane={closeDrawers();closeTarget=closePaneTarget(it)},
                    onClose=::popDrawer,onMovePane=client::movePane,reorderKey=currentSessionKey,
                    onRenamePane={tab,id,label->client.editTerminal(displayedSession,tab,id,"rename_pane",label=label)},
                    onFloatPane={tab,id->client.editTerminal(displayedSession,tab,id,"float_pane")},
                    onDockPane={tab,id,anchor,split->client.editTerminal(displayedSession,tab,id,"dock_pane",anchor=anchor,split=split)},
                    onOpenFiles=window?.let { {closeDrawers();client.openFiles(it,chosen)} },
                    working=state.workingBlocks,sessionLabel=sessionLabel.orEmpty(),error=state.error,hazeState=workspaceHaze,onAllPanes={pushDrawer(WorkspaceDrawer.ALL_PANES)})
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
    if(model.sidebarTabError.isNotBlank()) RexAlertDialog(onDismissRequest={model.sidebarTabError=""},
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

internal fun android.view.View.hideWorkspaceIme() {
    androidx.core.view.ViewCompat.getWindowInsetsController(this)?.hide(androidx.core.view.WindowInsetsCompat.Type.ime())
}

@Composable private fun WorkspaceBottomBar(
    model: RexModel,client: RexConnection,state: AppState,changingSession: Boolean,
    controlled: Boolean,ready: Boolean,keyboardVisible: Boolean,keyTarget: String,extraKeys: androidx.compose.runtime.MutableState<Boolean>,
    floating: Boolean,floatingHaze: HazeState?,onPaste: ()->Boolean,quickOpen: Boolean,onQuickActions: ()->Unit,onSettings: (() -> Unit)?,
    composer: PromptDraft?,onSendPrompt: ()->Unit,onCompose: (() -> Unit)?,
    onShowSidebar: (() -> Unit)?,inlineTitle: (@Composable ()->Unit)?,inlineKeyboard: (@Composable RowScope.()->Unit)?,
    panel: @Composable ()->Unit,
) {
    val context=LocalContext.current
    val navigation=WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
    val toolbarCoversNavigation=!model.toolbarWithKeyboardOnly
    val enterAction = if(composer!=null) ToolbarEnterAction.SEND else ToolbarEnterAction.resolve(
        model.separateSendAndNewline && !client.controlModifier && !client.altModifier && !client.shiftModifier,
        model.enterSubmits,
        state.programs[state.selectedBlock].takeUnless { state.selectedBlock in state.cachedPrograms },
    )
    val workspaceColors=MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        val footer=when {
            floating -> Modifier.windowInsetsPadding(navigation).padding(bottom=8.dp)
            toolbarCoversNavigation || quickOpen -> Modifier
            else -> Modifier.windowInsetsPadding(navigation)
        }
        Column(Modifier.fillMaxWidth().then(footer)) {
            KeyboardBar(controlled,ready,client.controlState,client.altModifier,client.shiftModifier,keyboardVisible,
                client::changeControl,client::toggleAlt,client::toggleShift,client::pressShift,client::releaseShift,
                {key->if(composer==null) client.keyForTarget(key,keyTarget)
                    else if(key=="esc") onQuickActions() else composer.move(key)},
                readable=state.connected,onControlShortcut={client.controlShortcut(it,keyTarget)},
                inputKey=if(composer==null) keyTarget else "compose:$keyTarget",
                arrowJoystickEnabled=model.arrowJoystickEnabled,
                onPaste={if(composer!=null) composer.pasteClipboard(context) else onPaste()},
                onPrompt=if(composer==null && client.hasSemanticPrompts && !changingSession) client::scrollPrompt else null,
                toolbarKeys=model.toolbarKeys,controlItems=model.controlItems,showTopDivider=false,onKeyboard=null,
                enterAction=enterAction,onEnter={if(composer==null) client.toolbarEnter(it,keyTarget) else onSendPrompt()},
                extraKeys=extraKeys,composer=composer,quickOpen=quickOpen,onQuickActions=onQuickActions,onCompose=onCompose,onSettings=onSettings,
                onShowSidebar=onShowSidebar,inlineTitle=inlineTitle,dockColors=workspaceColors,inlineKeyboard=inlineKeyboard,floatingHaze=floatingHaze,compactFloatingDock=floating && model.compactFloatingDock)
            panel()
        }
    }
    if(floating) {
        CompositionLocalProvider(LocalFloatingKeyRow provides true,content=content)
    } else KeyboardToolbarTheme(model.toolbarSystemColors,coverNavigation=toolbarCoversNavigation || quickOpen,
        replacingKeyboard=quickOpen,content=content)
}

internal val DockFadeLeadIn = 16.dp

internal fun Modifier.floatingToolbarFade(surface: Color,startInset: Dp=0.dp,keyHeight: Dp=DockActionHeight,dockHeight: ()->Int): Modifier = drawWithCache {
    val lead=DockFadeLeadIn.toPx()
    val end=lead+dockHeight()+(keyHeight+ToolbarKeyVerticalPadding).toPx()
    val border=lead/end
    val fade=Brush.verticalGradient(
        0f to surface.copy(alpha=0f), border to surface.copy(alpha=.70f),
        border+(1f-border)*.25f to surface.copy(alpha=.93f),
        border+(1f-border)*.5f to surface.copy(alpha=.97f), 1f to surface, endY=end,
    )
    val gap=startInset.roundToPx().toFloat().coerceAtMost(size.width)
    val origin=if(layoutDirection==LayoutDirection.Ltr) Offset(gap,0f) else Offset.Zero
    val paneSize=Size(size.width-gap,size.height)
    onDrawBehind { drawRect(fade,topLeft=origin,size=paneSize) }
}.padding(top=DockFadeLeadIn)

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
    replacingKeyboard: Boolean=false,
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
        Box(Modifier.background(MaterialTheme.colorScheme.surface).then(navigationPadding)) {content()}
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
    val imeBlend by remember(ime,source,target,navigation,density) {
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
    val descending=coverNavigation && source.getBottom(density)>target.getBottom(density) && ime.getBottom(density)>navigation.getBottom(density)
    val blend=if(replacingKeyboard || LocalHoldKeyboardColors.current || descending) 1f else imeBlend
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
    val edge=if(gboard && !replacingKeyboard) Modifier.drawWithCache {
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


@Composable private fun LiveTerminal(client: RexConnection,blocks: List<BlockItem>,chosen: String,liveBlock: String,
    programs: Map<String,ProgramIdentity>,controlled: Boolean,fontSize: Float,
    onInput: (String)->Unit,onScroll: (Int)->Unit,onWheel: (Int,Int,Int,Int,Int)->Unit,onActivate: (Boolean)->Unit,onBottom: ()->Unit,onDimensions: (Int,Int)->Unit,
    onSelect: (String)->Unit,onPanes: ()->Unit,onView: (TerminalView)->Unit,modifier: Modifier=Modifier,
    floatingDock: Boolean=false,paneLayout: List<PanePlacement> = emptyList(),titles: Map<String,String> = emptyMap(),directories: Map<String,String> = emptyMap(),hazeState: HazeState?=null,captureBackdrop: Boolean=false,onImage: (android.net.Uri,()->Unit)->Boolean={_,release->release();false},onPaste: ()->Boolean={false},imeEnterSubmits: Boolean=false,keyboardChrome: ()->Int={0},squareCorners: Boolean=false,extendsUnderNavigation: Boolean=false,
    navigationClearance: Dp=0.dp,bottomOverlayInset: Dp=0.dp,headerHeightSaved: ()->Int={0},floatingMotion: FloatingPaneMotion?=null,swipeBackdrop: PaneSwipeBackdrop?=null,
    paneIndicatorStyle: PaneIndicatorStyle=PaneIndicatorStyle.DOTS,scrollbackHeaderPx: Int=0,fitToKeyboard: Boolean=false,
    dockSwipeMap: MutableState<SwipeMap?>?=null, groupedLatestPane: String?=null, wideTypingInset: Dp?=null, typography: TerminalTypography=TerminalTypography(),
    slideToChosen: Boolean=false) {
    val layout by client.displayLayout.collectAsState()
    val screen=client.screenForLayout(layout)
    TerminalCarousel(blocks,chosen,liveBlock,screen,{client.paneFrames[it]},programs,controlled,fontSize,
        onInput,onScroll,onWheel,onActivate,onBottom,onDimensions,onSelect,onPanes,onView,modifier,client::bindTerminalView,onMouseClick=client::click,mouseTarget=client::keyTarget,onImage=onImage,onPaste=onPaste,imageTarget=client::imageInputTarget,bottomControlsInset=if(floatingDock) 56.dp else 0.dp,paneLayout=paneLayout,titles=titles,directories=directories,hazeState=hazeState,captureBackdrop=captureBackdrop,imeEnterSubmits=imeEnterSubmits,keyboardChrome=keyboardChrome,squareCorners=squareCorners,extendsUnderNavigation=extendsUnderNavigation,
        navigationClearance=navigationClearance,bottomOverlayInset=bottomOverlayInset,headerHeightSaved=headerHeightSaved,floatingMotion=floatingMotion,
        paneIndicatorStyle=paneIndicatorStyle,scrollbackHeaderPx=scrollbackHeaderPx,drawUnderHeader=scrollbackHeaderPx>0,fitToKeyboard=fitToKeyboard,onHorizontalWheel=client::wheelHorizontal,
        dockSwipeMap=dockSwipeMap,groupedLatestPane=groupedLatestPane,wideTypingInset=wideTypingInset,typography=typography,
        slideToSelected=slideToChosen)
}

@Composable private fun BackgroundAlertsDialog(model: RexModel,hazeState: HazeState?=null,onClose: ()->Unit) {
    val context=LocalContext.current
    var denied by remember {mutableStateOf(false)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {granted->
        if(granted) {model.setBackgroundAlerts(true);denied=false} else denied=true
    }
    val connected=model.servers.any {model.serverStatuses[it.id]?.maintained==true}
    val enabled=model.backgroundAlerts
    val change: (Boolean)->Unit={value->
        if(!value) model.setBackgroundAlerts(false)
        else if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else if(BackgroundAlerts.allowed(context)) {model.setBackgroundAlerts(true);denied=false} else denied=true
    }
    SettingsDrawer("Background alerts","Close background alerts",onClose,hazeState,scrollUnderHeader=true) {
        Column(Modifier.fillMaxWidth().settingsVerticalScroll().padding(horizontal=16.dp)
            .padding(top=8.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            SettingsCard {
                Row(Modifier.fillMaxWidth().toggleable(enabled,enabled=enabled || connected,role=Role.Switch,onValueChange=change)
                    .padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    SettingsIcon(SettingsGlyph.ALERTS)
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text("Notify about task updates",style=WorkspaceType.row)
                        Text(if(!connected && !enabled) "Connect a host to enable alerts."
                            else "Get alerts when a task finishes, fails or needs your input.",
                            style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=enabled,onCheckedChange=null,enabled=enabled || connected)
                }
            }
            SettingsSection("Notification filter") {
                Row(Modifier.fillMaxWidth().toggleable(model.needsYouAlertsOnly,role=Role.Switch,onValueChange=model::changeNeedsYouAlertsOnly)
                    .padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text("Needs you only",style=WorkspaceType.row)
                        Text("Only notify when a task is waiting for input, approval or sign-in.",style=PreferenceType.detail,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=model.needsYouAlertsOnly,onCheckedChange=null)
                }
            }
            if((denied || enabled) && !BackgroundAlerts.allowed(context)) {
                SettingsSection("Notification permission") {
                    SettingsRow("Android notification settings","Allow Rexling to send task alerts.",SettingsGlyph.ALERTS,onClick={
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
                    })
                }
            }
            SettingsSection("Background monitoring") {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text("While Rexling is in the background",style=WorkspaceType.row)
                    Text("Alerts also work when your phone is locked. Android may delay delivery while it sleeps.",
                        style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SettingsDivider()
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text("Stop monitoring",style=WorkspaceType.row)
                    Text("Tap Stop in the monitoring notification or close Rexling.",
                        style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
