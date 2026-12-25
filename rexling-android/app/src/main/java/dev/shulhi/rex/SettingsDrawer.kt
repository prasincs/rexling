package dev.shulhi.rex

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.shadow.Shadow
import dev.chrisbanes.haze.HazeState

private class DrawerPull(val start: ()->Unit,val move: (Float)->Unit,val finish: (Boolean)->Unit)
private val LocalDrawerPull=staticCompositionLocalOf<DrawerPull?> {null}
internal val LocalNestedDrawer=staticCompositionLocalOf {false}
internal val LocalDrawerDismiss=staticCompositionLocalOf<(() -> Unit)?> {null}
internal val LocalDrawerLiquidBackdrop=staticCompositionLocalOf<WindowLiquidBackdrop?> {null}
internal val LocalFullPageSettings=staticCompositionLocalOf {false}
private val LocalWideSettingsPage=staticCompositionLocalOf<Boolean?> {null}
private val LocalSettingsPageBackdrop=staticCompositionLocalOf<Color?> {null}
internal val LocalSettingsHeaderInset=staticCompositionLocalOf {0.dp}

@Composable internal fun Modifier.settingsVerticalScroll(state: ScrollState=rememberScrollState()): Modifier =
    verticalScroll(state).padding(top=LocalSettingsHeaderInset.current)

@Composable internal fun Modifier.settingsTopHaze(state: LazyListState): Modifier =
    settingsTopHaze {
        if(state.firstVisibleItemIndex>0) Float.POSITIVE_INFINITY else state.firstVisibleItemScrollOffset.toFloat()
    }

@Composable private fun Modifier.settingsTopHaze(offset: ()->Float): Modifier {
    val background=LocalSettingsPageBackdrop.current ?: return this
    val currentOffset by rememberUpdatedState(offset)
    val scrolled by remember {derivedStateOf {currentOffset()>0f}}
    if(!scrolled) return this
    val activationDistance=with(LocalDensity.current) {12.dp.toPx()}
    return scrollEdgeHaze(background,atTop=true,strength={currentOffset()/activationDistance})
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DrawerSheet(onClose: ()->Unit,animated: Boolean=true,dismissEnabled: Boolean=true,
    onNavigateUp: (() -> Unit)?=null,surfaceColor: Color=MaterialTheme.colorScheme.surface,tagged: Boolean=true,
    hazeState: HazeState?=null,
    content: @Composable ColumnScope.(() -> Unit)->Unit) {
    val shape=BottomSheetDefaults.ExpandedShape
    val dark=MaterialTheme.colorScheme.surface.luminance()<.45f
    val glassEnabled=LocalGlassEffects.current && !LocalThemeTransition.current
    val liquid=LocalDrawerLiquidBackdrop.current.takeIf {glassEnabled && !dark}
    if(liquid!=null) DisposableEffect(liquid) {
        liquid.visibleSurfaces++
        onDispose {liquid.visibleSurfaces--}
    }
    // Sample the host workspace, which is drawn in a different window.
    val surface=when {
        liquid!=null -> Modifier.background(surfaceColor,shape).drawBackdrop(
            backdrop=liquid,shape={shape},
            effects={
                blur(18.dp.toPx())
                lens(8.dp.toPx(),12.dp.toPx(),depthEffect=true)
            },
            highlight=null,
            shadow={Shadow(radius=8.dp,color=Color.Black.copy(alpha=.14f))},
            onDrawSurface={drawRect(surfaceColor.copy(alpha=.76f))},
        )
        hazeState!=null && glassEnabled && dark -> Modifier.paneFrost(hazeState,shape,edge=false,
            tint=lerp(surfaceColor,Color.Black,.15f),opacity=.70f,blur=24.dp)
        else -> Modifier.clip(shape).background(surfaceColor)
    }
    val close by rememberUpdatedState(onClose)
    var closing by remember {mutableStateOf(false)}
    var entered by remember {mutableStateOf(!animated)}
    var returning by remember {mutableStateOf(false)}
    var dragOffset by remember {mutableFloatStateOf(0f)}
    var drawerHeight by remember {mutableIntStateOf(0)}
    val progress=remember {Animatable(if(animated) 0f else 1f)}
    LaunchedEffect(closing) {
        if(animated || closing) progress.animateTo(if(closing) 0f else 1f,tween(if(closing) 160 else 220))
        if(closing) close() else entered=true
    }
    LaunchedEffect(returning) {
        if(returning) {
            animate(dragOffset,0f,animationSpec=spring(dampingRatio=1f,stiffness=650f)) {value,_->
                if(returning) dragOffset=value
            }
            returning=false
        }
    }
    val dismiss: ()->Unit={
        if(dismissEnabled && !closing) {
            returning=false
            if(onNavigateUp==null) closing=true
            else {
                dragOffset=0f
                onNavigateUp()
            }
        }
    }
    val drawerDensity=LocalDensity.current
    val threshold=with(drawerDensity) {52.dp.toPx()}
    val pull=DrawerPull(
        start={returning=false},
        move={delta->if(dismissEnabled && entered && !closing) dragOffset=(dragOffset+delta).coerceIn(0f,drawerHeight.toFloat())},
        finish={released->
            if(released && dragOffset>=minOf(threshold,drawerHeight*.3f) && dragOffset>0f) dismiss()
            else if(!closing && dragOffset>0f) returning=true
        },
    )
    val scrim=BottomSheetDefaults.ScrimColor
    val immersive=LocalImmersiveStatusBar.current
    val canNavigateBack=dismissEnabled && (LocalNestedDrawer.current || onNavigateUp!=null)
    // Compose recreates the dialog window when its density changes. Zoom only the contents.
    CompositionLocalProvider(LocalDensity provides (LocalUnzoomedDensity.current ?: drawerDensity)) {
        Dialog(onDismissRequest=dismiss,properties=DialogProperties(
            dismissOnBackPress=canNavigateBack,dismissOnClickOutside=false,usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
            val window=(LocalView.current.parent as? DialogWindowProvider)?.window
            val light=MaterialTheme.colorScheme.surface.luminance()>.5f
            SideEffect {
                window?.let {
                    it.setDimAmount(0f)
                    WindowCompat.getInsetsController(it,it.decorView).apply {
                        isAppearanceLightStatusBars=light
                        isAppearanceLightNavigationBars=light
                    }
                }
            }
            LaunchedEffect(window,immersive) {window?.applyImmersiveStatusBar(immersive)}
            CompositionLocalProvider(LocalDensity provides drawerDensity) {
                Box(Modifier.fillMaxSize().drawBehind {
                    val shown=(1f-dragOffset/drawerHeight.coerceAtLeast(1)).coerceIn(0f,1f)
                    drawRect(scrim.copy(alpha=scrim.alpha*progress.value*shown))
                }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).imePadding()) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface,LocalDrawerPull provides pull) {
                        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal=20.dp)
                            .widthIn(max=BottomSheetDefaults.SheetMaxWidth).fillMaxWidth()
                            .onSizeChanged {drawerHeight=it.height}
                            .graphicsLayer {translationY=size.height-progress.value*(size.height-dragOffset.coerceAtMost(size.height))}
                            .then(surface)
                            .then(if(tagged) Modifier.testTag("Drawer surface") else Modifier)) {
                            content(dismiss)
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun DrawerHandle(onDismiss: ()->Unit) {
    val dismissDrawer by rememberUpdatedState(onDismiss)
    val pull by rememberUpdatedState(LocalDrawerPull.current)
    Box(Modifier.fillMaxWidth().height(18.dp),contentAlignment=Alignment.Center) {
        Box(Modifier.width(80.dp).fillMaxHeight().semantics {
            contentDescription="Drawer handle"
            dismiss {dismissDrawer();true}
        }.pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragStart={pull?.start?.invoke()},
                onDragEnd={pull?.finish?.invoke(true)},
                onDragCancel={pull?.finish?.invoke(false)},
                onVerticalDrag={change,amount->change.consume();pull?.move?.invoke(amount)},
            )
        },contentAlignment=Alignment.Center) {
            Box(Modifier.width(28.dp).height(3.dp).background(MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(3.dp)))
        }
    }
}

/** Shared drawer chrome; scrolling stays in the content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SettingsDrawer(title: String,closeDescription: String,onClose: ()->Unit,
    hazeState: HazeState?=null,onBack: (() -> Unit)?=null,fixed: Boolean=false,backDescription: String="Back to appearance",
    subtitle: String?=null,surfaceColor: Color=Color.Transparent,showClose: Boolean=true,dismissEnabled: Boolean=true,
    headerActions: @Composable RowScope.()->Unit={},scrollUnderHeader: Boolean=false,content: @Composable ColumnScope.()->Unit) {
    if(LocalFullPageSettings.current) {
        SettingsPage(
            title,onBack=onBack ?: onClose,
            backDescription=if(onBack==null) "Back" else backDescription,
            subtitle=subtitle,dismissEnabled=dismissEnabled,nested=onBack!=null,headerActions=headerActions,
            scrollUnderHeader=scrollUnderHeader,content=content,
        )
        return
    }
    val surface=if(surfaceColor==Color.Transparent) MaterialTheme.colorScheme.surface else surfaceColor
    DrawerSheet(onClose,animated=!fixed,dismissEnabled=dismissEnabled,onNavigateUp=onBack,surfaceColor=surface,tagged=!fixed,hazeState=hazeState) {dismiss->
        Column(Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
            DrawerHandle(dismiss)
            SettingsSurfaceHeader(title,onBack,backDescription,subtitle,dismissEnabled,headerActions) {
                if(showClose) ChromeButton(ChromeIcon.CLOSE,closeDescription,enabled=dismissEnabled,onClick=dismiss)
            }
            CompositionLocalProvider(LocalDrawerDismiss provides dismiss) {content()}
        }
    }
}

@Composable internal fun SettingsPage(
    title: String,onBack: ()->Unit,backDescription: String="Back",
    subtitle: String?=null,dismissEnabled: Boolean=true,nested: Boolean=false,
    headerActions: @Composable RowScope.()->Unit={},scrollUnderHeader: Boolean=false,
    content: @Composable ColumnScope.()->Unit,
) {
    BackHandler(enabled=dismissEnabled,onBack=onBack)
    val wideChild=LocalWideSettingsPage.current
    val pageContent: @Composable (Modifier)->Unit={modifier->
        val showBack=wideChild!=false || nested
        SettingsPageChrome(modifier,scrollUnderHeader,header={headerModifier->
            SettingsSurfaceHeader(title,onBack.takeIf {showBack},backDescription,subtitle,dismissEnabled,
                headerActions,headerModifier)
        }) {
            CompositionLocalProvider(LocalDrawerDismiss provides onBack) {content()}
        }
    }
    if(wideChild!=null) {
        pageContent(Modifier.fillMaxSize().testTag("Settings detail"))
    } else {
        SettingsPageSurface {
            pageContent(Modifier.widthIn(max=640.dp).fillMaxSize())
        }
    }
}

@Composable private fun SettingsPageChrome(
    modifier: Modifier,scrollUnderHeader: Boolean,
    header: @Composable (Modifier)->Unit,content: @Composable ColumnScope.()->Unit,
) {
    val minimumHeader=56.dp
    val density=LocalDensity.current
    val statusInsets=WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    var headerHeightPx by remember {mutableIntStateOf(0)}
    val headerHeight=with(density) {
        if(headerHeightPx==0) minimumHeader+statusInsets.getTop(this).toDp() else headerHeightPx.toDp()
    }
    val background=MaterialTheme.colorScheme.background
    val haze=remember {HazeState()}
    Box(modifier) {
        val capture=if(scrollUnderHeader) Modifier.captureHaze(haze) else Modifier
        Column(Modifier.fillMaxSize().then(capture).background(background)
            .padding(top=if(scrollUnderHeader) 0.dp else headerHeight)) {
            CompositionLocalProvider(LocalSettingsHeaderInset provides if(scrollUnderHeader) headerHeight else 0.dp) {
                content()
            }
        }
        val material=if(scrollUnderHeader) Modifier.chromeBlur(haze,background,opacity=.78f,radius=16.dp,desaturate=false)
            else Modifier.background(background)
        header(Modifier.align(Alignment.TopCenter)
            .onSizeChanged {headerHeightPx=it.height}.then(material)
            .testTag("Settings header").pointerInput(Unit) {detectTapGestures(onTap={})}
            .windowInsetsPadding(statusInsets).heightIn(min=minimumHeader))
    }
}

internal enum class SettingsCategory(val title: String,val summary: String,val glyph: SettingsGlyph) {
    APPEARANCE("Appearance","Themes, glass, terminal font size, and app zoom",SettingsGlyph.APPEARANCE),
    WORKSPACE("Workspace","Tabs, sidebar, panes, and top bar",SettingsGlyph.WORKSPACE),
    KEYBOARD("Keyboard & shortcuts","Toolbar, Enter behavior, and key shortcuts",SettingsGlyph.COMMAND),
    CONNECTIONS("Connections","Remote hosts, forwarding, and alerts",SettingsGlyph.NETWORK),
    ADVANCED("Advanced","Experimental features",SettingsGlyph.ADVANCED),
    ABOUT("About Rexling","Version, updates, and project information",SettingsGlyph.INFO),
    ;

    val secondary: Boolean get()=this==ADVANCED || this==ABOUT
}

@Composable internal fun <T> SettingsHome(
    sections: List<Pair<T,SettingsCategory>>,onSelect: (T)->Unit,onClose: ()->Unit,
) {
    SettingsPage("Settings",onBack=onClose,backDescription="Back to terminal",scrollUnderHeader=true) {
        Column(Modifier.fillMaxWidth().weight(1f).settingsVerticalScroll()
            .padding(horizontal=16.dp).padding(top=8.dp,bottom=16.dp),
            verticalArrangement=Arrangement.spacedBy(16.dp)) {
            val (primary,secondary)=sections.partition {!it.second.secondary}
            for(group in listOf(primary,secondary)) {
                SettingsSection("",compact=true,showTitle=false) {
                    group.forEachIndexed {index,(destination,category)->
                        if(index>0) SettingsDivider()
                        SettingsRow(category.title,category.summary,category.glyph,{onSelect(destination)})
                    }
                }
            }
        }
    }
}

@Composable internal fun <T> WideSettingsPage(
    sections: List<Pair<T,SettingsCategory>>,selected: T,isChildPage: Boolean,
    onSelect: (T)->Unit,onClose: ()->Unit,detail: @Composable ()->Unit,
) {
    SettingsPageSurface {
        val colors=MaterialTheme.colorScheme
        Row(Modifier.widthIn(max=1120.dp).fillMaxSize().padding(horizontal=16.dp),
            horizontalArrangement=Arrangement.spacedBy(20.dp)) {
            SettingsPageChrome(Modifier.width(246.dp).fillMaxHeight().testTag("Settings navigation"),scrollUnderHeader=true,
                header={header->SettingsSurfaceHeader("Settings",onClose,"Back to terminal",null,true,{},header)}) {
                Column(Modifier.weight(1f).fillMaxWidth().settingsVerticalScroll()
                    .selectableGroup().padding(top=8.dp,bottom=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    sections.forEachIndexed {index,(destination,category)->
                        if(category.secondary && sections.getOrNull(index-1)?.second?.secondary==false) Spacer(Modifier.height(8.dp))
                        val active=destination==selected
                        val shape=RoundedCornerShape(12.dp)
                        Row(Modifier.fillMaxWidth().clip(shape)
                            .background(if(active) colors.primaryContainer else colors.surfaceVariant.copy(alpha=.35f))
                            .selectable(active,role=Role.Tab,onClick={onSelect(destination)})
                            .heightIn(min=48.dp).padding(horizontal=16.dp,vertical=8.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            SettingsIcon(category.glyph)
                            Text(category.title,style=if(active) SettingsType.section else SettingsType.row,
                                color=if(active) colors.onPrimaryContainer else colors.onSurface)
                        }
                    }
                }
            }
            VerticalDivider(Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(vertical=12.dp),color=colors.outlineVariant.copy(alpha=.55f))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(LocalWideSettingsPage provides isChildPage,content=detail)
            }
        }
    }
}

@Composable private fun SettingsPageSurface(content: @Composable BoxScope.()->Unit) {
    val background=MaterialTheme.colorScheme.background
    Surface(
        Modifier.fillMaxSize().testTag("Full settings page").pointerInput(Unit) {
            // Keep empty areas of the page from passing touches to the terminal behind it.
            awaitPointerEventScope {while(true) awaitPointerEvent()}
        },
        color=background,
    ) {
        CompositionLocalProvider(LocalSettingsPageBackdrop provides background) {
            Box(Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal+WindowInsetsSides.Bottom))
                .imePadding(),contentAlignment=Alignment.TopCenter,content=content)
        }
    }
}

@Composable private fun SettingsSurfaceHeader(
    title: String,onBack: (() -> Unit)?,backDescription: String,subtitle: String?,
    dismissEnabled: Boolean,headerActions: @Composable RowScope.()->Unit,
    modifier: Modifier=Modifier,closeAction: @Composable ()->Unit={},
) {
    Row(modifier.fillMaxWidth().heightIn(min=48.dp).padding(start=16.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically) {
        if(onBack!=null) {
            FilledTonalIconButton(
                onClick=onBack,enabled=dismissEnabled,shape=CircleShape,
                colors=IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor=MaterialTheme.colorScheme.surfaceVariant,
                    contentColor=MaterialTheme.colorScheme.onSurface,
                ),
                modifier=Modifier.size(48.dp).semantics {contentDescription=backDescription},
            ) {
                ChromeSymbol(ChromeIcon.LEFT,Modifier.size(24.dp),LocalContentColor.current)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            if(subtitle==null) Text(title,style=SettingsType.title)
            else {
                Text(title,style=SettingsType.title,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(subtitle,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        headerActions()
        closeAction()
    }
}

@Composable internal fun DrawerActionRow(confirmLabel: String,enabled: Boolean,onCancel: ()->Unit,onConfirm: ()->Unit,
    modifier: Modifier=Modifier,destructive: Boolean=false) {
    val cancel=LocalDrawerDismiss.current ?: onCancel
    val colors=MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick=cancel,modifier=Modifier.weight(1f)) {Text("Cancel")}
        Button(onClick=onConfirm,enabled=enabled,modifier=Modifier.weight(1f),
            colors=if(destructive) ButtonDefaults.buttonColors(containerColor=colors.error,contentColor=colors.onError)
                else ButtonDefaults.buttonColors()) {
            Text(confirmLabel)
        }
    }
}

@Composable internal fun ConfirmationDrawer(title: String,closeDescription: String,subject: String,message: String,
    confirmLabel: String,enabled: Boolean,hazeState: HazeState?,onCancel: ()->Unit,onConfirm: ()->Unit,
    destructive: Boolean=true,nested: Boolean=false,error: String?=null) {
    CompositionLocalProvider(LocalNestedDrawer provides (nested || LocalNestedDrawer.current)) {
        SettingsDrawer(title,closeDescription,onCancel,hazeState) {
            Column(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=4.dp,bottom=16.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(subject,style=SettingsType.paneTitle,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(message,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let {Text(it,style=SettingsType.detail,color=MaterialTheme.colorScheme.error)}
                DrawerActionRow(confirmLabel,enabled,onCancel,onConfirm,Modifier.padding(top=8.dp),destructive)
            }
        }
    }
}
