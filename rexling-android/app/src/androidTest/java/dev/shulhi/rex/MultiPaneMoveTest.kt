package dev.shulhi.rex

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class MultiPaneMoveTest {
    @get:Rule val ui=createComposeRule()

    @Test fun bottomAnchoredFloatFollowsToolbarHeight() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        lateinit var client:RexConnection
        ui.runOnUiThread { client=RexConnection(app,scope,"") }
        var statusHeight=0
        val toolbar=mutableStateOf(0.dp)
        try {
            ui.setContent {
                statusHeight=WindowInsets.statusBars.getTop(LocalDensity.current)
                Box(Modifier.width(380.dp).height(300.dp).testTag("Workspace")) {
                    MultiPaneLayout(client,"session","tab",listOf(PanePlacement("base",0f,0f,1f,1f)),
                        "base","base",false,emptyMap(),emptySet(),11f,onFocus={_,_->},onView={},
                        onImage={_,_->false},onPaste={false},imeEnterSubmits=false,keyboardChrome={0},
                        extendsUnderNavigation=false,hazeState=remember {HazeState()},captureBackdrop=false,
                        floatingControlsHeight=toolbar.value,
                        floatingPanes=listOf(PanePlacement("float",.25f,0f,.5f,1f,layer=1,floating=true)))
                }
            }
            for(height in listOf(60.dp,96.dp,44.dp,0.dp)) {
                ui.runOnIdle {toolbar.value=height}
                val workspace=ui.onNodeWithTag("Workspace").fetchSemanticsNode().boundsInRoot
                val pane=ui.onNodeWithTag("Floating terminal pane").fetchSemanticsNode().boundsInRoot
                assertEquals(workspace.top+statusHeight,pane.top,1f)
                assertEquals(workspace.bottom-with(ui.density){height.toPx()},pane.bottom,1f)
            }
        } finally {
            ui.runOnIdle {client.close();scope.cancel()}
        }
    }

    @Test fun expressiveSplitDrawsBothPaneEdgesAndMovesFocus() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        lateinit var client:RexConnection
        ui.runOnUiThread {client=RexConnection(app,scope,"")}
        val focused=mutableStateOf("left")
        val panes=listOf(PanePlacement("left",0f,0f,.5f,1f),PanePlacement("right",.5f,0f,.5f,1f))
        try {
            ui.setContent {
                MaterialTheme(colorScheme=expressiveLight) {
                    Box(Modifier.width(380.dp).height(300.dp).testTag("Split")) {
                        MultiPaneLayout(client,"session","tab",panes,focused.value,focused.value,false,
                            emptyMap(),emptySet(),11f,onFocus={_,_->},onView={},onImage={_,_->false},onPaste={false},
                            imeEnterSubmits=false,keyboardChrome={0},extendsUnderNavigation=false,
                            hazeState=remember {HazeState()},captureBackdrop=false,wideTypingInset=44.dp)
                    }
                }
            }
            fun checkEdges(left:Color,right:Color) {
                val pixels=ui.onNodeWithTag("Split").captureToImage().toPixelMap()
                val gutter=with(ui.density) {DockHorizontalInset.roundToPx()}
                assertEquals(expressiveLight.background,pixels[gutter-2,pixels.height/2])
                assertEquals(left,pixels[gutter+1,pixels.height/2])
                assertEquals(right,pixels[pixels.width-gutter-2,pixels.height/2])
                // Fractional split origins and pane widths round independently.
                for(x in pixels.width-gutter+1 until pixels.width)
                    assertEquals(expressiveLight.background,pixels[x,pixels.height/2])
                val bottom=pixels.height-with(ui.density) {44.dp.roundToPx()}-2
                assertEquals(left,pixels[pixels.width/4,bottom])
                assertEquals(expressiveLight.background,pixels[2,bottom])
                assertEquals(expressiveLight.background,pixels[pixels.width-3,bottom])
            }
            checkEdges(expressiveLight.onSurfaceVariant,expressiveLight.outline)
            ui.runOnIdle {focused.value="right"}
            checkEdges(expressiveLight.outline,expressiveLight.onSurfaceVariant)
        } finally {
            ui.runOnIdle {client.close();scope.cancel()}
        }
    }

    @Test fun takeoverNoticesStayInTheirPanesAndTargetTheTappedPane() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope = CoroutineScope(Dispatchers.Main)
        val ownership = mutableStateOf(AppState.parse("""{"otherOwnedBlocks":["left","lower"]}""").otherOwnedBlocks)
        val takes = mutableListOf<String>()
        val placements = listOf(
            PanePlacement("left", 0f, 0f, .5f, 1f),
            PanePlacement("upper", .5f, 0f, .5f, .5f),
            PanePlacement("lower", .5f, .5f, .5f, .5f),
        )
        lateinit var client: RexConnection
        ui.runOnUiThread { client = RexConnection(app, scope, "") }
        try {
            ui.setContent {
                MaterialTheme {
                    Box(Modifier.width(380.dp).height(320.dp).testTag("Workspace")) {
                        MultiPaneLayout(
                            client, "session", "tab", placements, focused = "left", liveBlock = "left",
                            controlled = false, programs = emptyMap(), waiting = emptySet(), fontSize = 11f,
                            onFocus = { _, _ -> }, onView = {}, onImage = { _, _ -> false },
                            onPaste = { false }, imeEnterSubmits = false, keyboardChrome = { 0 },
                            extendsUnderNavigation = false, hazeState = remember { HazeState() },
                            captureBackdrop = false, otherOwnedBlocks = ownership.value,
                            onTakePane = { id, _ ->
                                takes += id
                                ownership.value = ownership.value - id
                            },
                        )
                    }
                }
            }
            ui.mainClock.advanceTimeBy(450)
            val workspace = ui.onNodeWithTag("Workspace").fetchSemanticsNode().boundsInRoot
            val left = ui.onNodeWithTag("Takeover notice left").assertIsDisplayed()
            val lower = ui.onNodeWithTag("Takeover notice lower").assertIsDisplayed()
            assertTrue(left.fetchSemanticsNode().boundsInRoot.right <= workspace.center.x)
            assertTrue(lower.fetchSemanticsNode().boundsInRoot.left >= workspace.center.x)
            assertTrue(lower.fetchSemanticsNode().boundsInRoot.top >= workspace.center.y)
            ui.onNodeWithTag("Takeover notice upper").assertDoesNotExist()
            val inLowerNotice = hasAnyAncestor(hasTestTag("Takeover notice lower"))
            for (label in listOf("Sized elsewhere", "Take over")) {
                val layouts = mutableListOf<TextLayoutResult>()
                ui.onNode(hasText(label) and inLowerNotice)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                assertEquals(12.sp, layouts.single().layoutInput.style.fontSize)
            }
            lower.assertHeightIsEqualTo(30.dp)
            ui.onNode(hasText("Take over") and inLowerNotice).performClick()
            lower.assertDoesNotExist()
            left.assertIsDisplayed()
            ui.runOnIdle { assertEquals(listOf("lower"), takes) }
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }

    @Test fun paneAndSidebarGuttersAreNarrowWithWideDividerTargets() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        val side=mutableStateOf(TabBarPosition.LEFT)
        val acknowledgedRatio=mutableFloatStateOf(.5f)
        val singlePane=mutableStateOf(false)
        val focusedPane=mutableStateOf("")
        val displayedTab=mutableStateOf("tab")
        val tabReady=mutableStateOf(true)
        val placements=listOf(
            PanePlacement("left",0f,0f,.5f,1f),
            PanePlacement("upper",.5f,0f,.5f,.5f),
            PanePlacement("lower",.5f,.5f,.5f,.5f),
        )
        val splits=listOf(
            PaneSplitLine("columns",true,.5f,0f,0f,1f,1f,"left","upper"),
            PaneSplitLine("rows",false,.5f,.5f,0f,.5f,1f,"upper","lower"),
        )
        lateinit var client: RexConnection
        var accent=Color.Unspecified
        ui.runOnUiThread {client=RexConnection(app,scope,"")}
        try {
            ui.setContent {MaterialTheme {
                val rail=side.value
                val tabFade=rememberTerminalTabFade("session",displayedTab.value,PaneOutlineFadeMillis,LinearEasing) {tabReady.value}
                val primary=MaterialTheme.colorScheme.primary
                SideEffect {accent=primary}
                val (serverPanes,serverSplits)=if(singlePane.value) listOf(placements.first()) to emptyList()
                    else movedSplit(placements,splits,splits.first(),acknowledgedRatio.floatValue)
                val sidebar: @androidx.compose.runtime.Composable ()->Unit={
                    Box(Modifier.width(52.dp).fillMaxHeight().testTag("Tabs"))
                }
                Row(Modifier.width(380.dp).height(360.dp)) {
                    if(rail==TabBarPosition.LEFT) sidebar()
                    Box(Modifier.weight(1f).fillMaxHeight().testTag("Tiled workspace")) {
                        MultiPaneLayout(client,"session",displayedTab.value,serverPanes,focused=focusedPane.value,liveBlock="",controlled=false,
                            programs=emptyMap(),waiting=emptySet(),fontSize=11f,onFocus={_,_->},onView={},
                            onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                            keyboardChrome={0},extendsUnderNavigation=false,hazeState=remember {HazeState()},
                            captureBackdrop=false,splits=serverSplits,tabOutlineOpacity={tabFade.value})
                    }
                    if(rail==TabBarPosition.RIGHT) sidebar()
                }
            }}
            val paneBorder=with(ui.density) {1.5.dp.roundToPx()}
            val gutter=with(ui.density) {4.dp.toPx()}
            for(rail in listOf(TabBarPosition.BOTTOM,TabBarPosition.LEFT,TabBarPosition.RIGHT)) {
                ui.runOnIdle {side.value=rail}
                val workspace=ui.onNodeWithTag("Tiled workspace").fetchSemanticsNode().boundsInRoot
                val (left,upper,lower)=ui.onAllNodesWithContentDescription("Focus pane").fetchSemanticsNodes().map {it.boundsInRoot}
                assertEquals(gutter,upper.left-left.right-2*paneBorder,2f)
                assertEquals(gutter,lower.top-upper.bottom-2*paneBorder,2f)
                assertEquals(gutter,left.top-workspace.top-paneBorder,2f)
                assertEquals(gutter,workspace.bottom-left.bottom-paneBorder,2f)
                assertEquals(gutter,left.left-workspace.left-paneBorder,2f)
                assertEquals(gutter,workspace.right-upper.right-paneBorder,2f)
                if(rail!=TabBarPosition.BOTTOM) {
                    val tabs=ui.onNodeWithContentDescription("Tabs").fetchSemanticsNode().boundsInRoot
                    val sidebarGap=if(rail==TabBarPosition.LEFT) left.left-tabs.right else tabs.left-upper.right
                    assertEquals(gutter,sidebarGap-paneBorder,2f)
                }
                ui.runOnIdle {singlePane.value=true}
                val single=ui.onNodeWithContentDescription("Focus pane").fetchSemanticsNode().boundsInRoot
                assertEquals(left.top,single.top,1f)
                assertEquals(left.bottom,single.bottom,1f)
                assertEquals(left.left,single.left,1f)
                assertEquals(upper.right,single.right,1f)
                ui.runOnIdle {singlePane.value=false}
            }
            val columns=ui.onNodeWithContentDescription("Resize panes side by side").assertWidthIsEqualTo(24.dp)
            ui.onNodeWithContentDescription("Resize stacked panes").assertHeightIsEqualTo(24.dp)
            val before=columns.fetchSemanticsNode().boundsInRoot.center.x
            columns.performTouchInput {
                val from=center+Offset(8.dp.toPx(),0f)
                swipe(from,from+Offset(32.dp.toPx(),0f))
            }
            val first=columns.fetchSemanticsNode().boundsInRoot.center.x
            assertTrue(first>before)
            val workspace=ui.onNodeWithTag("Tiled workspace").fetchSemanticsNode().boundsInRoot
            val firstRatio=.5f+(first-before)/(workspace.width-gutter)
            columns.performTouchInput {
                down(center)
                moveBy(Offset(28.dp.toPx(),0f),delayMillis=100)
            }
            val second=columns.fetchSemanticsNode().boundsInRoot.center.x
            assertTrue(second>first)
            ui.runOnIdle {acknowledgedRatio.floatValue=firstRatio}
            assertEquals(second,columns.fetchSemanticsNode().boundsInRoot.center.x,2f)
            columns.performTouchInput {
                moveBy(Offset(20.dp.toPx(),0f),delayMillis=100)
                up()
            }
            assertTrue(columns.fetchSemanticsNode().boundsInRoot.center.x>second)

            fun paneOutline(): Color {
                val pixels=ui.onNodeWithTag("Tiled workspace").captureToImage().toPixelMap()
                val y=with(ui.density) {2*2.dp.roundToPx()}+paneBorder/2
                return pixels[pixels.width/4,y]
            }
            val unfocused=paneOutline()
            ui.mainClock.autoAdvance=false
            ui.runOnIdle {focusedPane.value="left"}
            ui.mainClock.advanceTimeBy(48)
            val fading=paneOutline()
            assertNotEquals(unfocused,fading)
            assertNotEquals(accent,fading)
            ui.mainClock.advanceTimeBy(260)
            assertEquals(accent,paneOutline())

            ui.runOnIdle {displayedTab.value="next-tab";tabReady.value=false}
            ui.mainClock.advanceTimeBy(300)
            assertEquals(unfocused,paneOutline())
            ui.runOnIdle {tabReady.value=true}
            ui.mainClock.advanceTimeBy(112)
            val enteringTab=paneOutline()
            assertNotEquals(unfocused,enteringTab)
            assertNotEquals(accent,enteringTab)
            ui.mainClock.advanceTimeBy(260)
            assertEquals(accent,paneOutline())
            ui.mainClock.autoAdvance=true
            ui.runOnIdle {singlePane.value=true}
            assertTrue(paneOutline()!=accent)
            ui.onNodeWithContentDescription("Pane actions").performClick()
            ui.onNodeWithContentDescription(PaneSplit.RIGHT.label).assertIsDisplayed()
            ui.onNodeWithContentDescription("Move pane").assertDoesNotExist()
        } finally {
            ui.runOnIdle {client.close();scope.cancel()}
        }
    }

    @Test fun aSharedWindowCallbackDisablesFullWorkspaceEvenBeforeBoundsChange() {
        lateinit var activity: ComponentActivity
        ui.setContent {
            val host=LocalActivity.current as ComponentActivity
            SideEffect {activity=host}
            Text(if(isUnfoldedFullScreen()) "Full workspace" else "Compact workspace")
        }
        assumeTrue(ui.onAllNodesWithText("Full workspace").fetchSemanticsNodes().isNotEmpty())
        ui.runOnIdle {activity.onMultiWindowModeChanged(true,Configuration(activity.resources.configuration))}
        ui.onNodeWithText("Compact workspace").assertIsDisplayed()
        ui.runOnIdle {activity.onMultiWindowModeChanged(false,Configuration(activity.resources.configuration))}
        ui.onNodeWithText("Full workspace").assertIsDisplayed()
    }

    @Test fun floatingPaneOpensOverTheTilesAndMinimizingRestoresThePreviousPane() {
        val application=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        val focused=mutableStateOf("right")
        val minimized=mutableStateOf(true)
        val savedBounds=mutableStateOf(PaneBounds(.25f,.25f,.5f,.5f))
        val adjustments=mutableListOf<PaneBounds>()
        val actions=mutableListOf<String>()
        val pane=BlockItem("floating","Logs")
        val layout=listOf(
            PanePlacement("left",0f,0f,.5f,1f),PanePlacement("right",.5f,0f,.5f,1f),
            PanePlacement(pane.id,.25f,.25f,.5f,.5f,layer=1,floating=true,layerId="layer:test",layerBounds=savedBounds.value),
        )
        val window=WindowItem("tab","Project",listOf(BlockItem("left","Left"),BlockItem("right","Right"),pane),layout)
        val navigation=FloatingPaneNavigation()
        navigation.remember("session",window,focused.value)
        lateinit var client: RexConnection
        ui.runOnUiThread {client=RexConnection(application,scope,"")}
        try {
            ui.setContent {MaterialTheme {
                val selected=focused.value
                val original=layout.last()
                val bounds=savedBounds.value
                val currentWindow=window.copy(layout=layout.dropLast(1)+
                    bounds.positionIn(original.layerBounds!!,original).copy(layerBounds=bounds,minimized=minimized.value))
                val overlay=currentWindow.visibleFloatingPlacements()
                fun minimize() {
                    minimized.value=true
                    if(focused.value==pane.id) focused.value=navigation.returnPane("session",window)!!
                }
                val haze=remember {HazeState()}
                Box(Modifier.width(380.dp).height(320.dp).testTag("Workspace")) {
                    MultiPaneLayout(
                        client,"session",window.id,multiPaneTiles(currentWindow,selected,allowFloatingOverlay=true)!!,
                        focused=selected,liveBlock=selected,controlled=true,programs=emptyMap(),
                        waiting=emptySet(),fontSize=11f,onFocus={id,_->focused.value=id},
                        onView={},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                        keyboardChrome={0},extendsUnderNavigation=false,
                        hazeState=haze,captureBackdrop=false,floatingPanes=overlay,allowFloat=true,
                        onFloat={actions+="float:$it"},onDockFloating={actions+="dock:$it"},
                        onClosePane={actions+="close:$it"},
                        onMinimizeFloating={minimize()},
                        onFloatingBounds={_,next->adjustments+=next;savedBounds.value=next;true},
                        onSplit={id,split->actions+="split:$id:$split"},
                    )
                    ExpressiveFloatingPaneButton(listOf(pane),pane.id.takeIf {it==selected},emptyMap(),emptyMap(),
                        emptyMap(),emptyMap(),true,{if(it==selected) minimize() else {minimized.value=false;focused.value=it}},
                        {},Modifier.align(Alignment.BottomEnd))
                }
            }}
            ui.onNodeWithTag("Floating terminal pane").assertDoesNotExist()
            ui.onNodeWithContentDescription("Open floating pane: Logs").performClick()
            ui.onAllNodesWithContentDescription("Focus pane").assertCountEquals(2)
            val overlay=ui.onNodeWithTag("Floating terminal pane").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val workspace=ui.onNodeWithTag("Workspace").fetchSemanticsNode().boundsInRoot
            assertEquals(.5f,overlay.width/workspace.width,.025f)
            assertEquals(.5f,overlay.height/workspace.height,.025f)
            assertEquals(workspace.center.x,overlay.center.x,2f)
            assertEquals(workspace.center.y,overlay.center.y,2f)
            ui.onAllNodesWithContentDescription("Focus pane")[1].performClick()
            ui.runOnIdle {assertEquals("right",focused.value)}
            assertEquals(overlay,ui.onNodeWithTag("Floating terminal pane").assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
            val floatingCorner=hasAnyAncestor(hasTestTag("Floating terminal pane"))
            fun revealCorner()=ui.onNode(hasContentDescription("Pane actions, top left") and floatingCorner).performClick()
            revealCorner()
            ui.onNodeWithContentDescription("Move floating pane").performTouchInput {swipe(center,center+androidx.compose.ui.geometry.Offset(48f,28f))}
            ui.runOnIdle {assertTrue(adjustments.single().x>.25f);assertEquals(.5f,adjustments.single().width,.01f)}
            ui.onNodeWithContentDescription("Resize floating pane").performTouchInput {swipe(center,center+androidx.compose.ui.geometry.Offset(64f,52f))}
            ui.runOnIdle {
                assertTrue("Move and resize should each commit once: $adjustments",adjustments.size==2)
                assertTrue("Resize should increase both dimensions: $adjustments",adjustments.last().width>.5f && adjustments.last().height>.5f)
            }
            ui.onNodeWithContentDescription("More pane actions").performClick()
            ui.onNodeWithText("Split right").performClick()
            revealCorner()
            ui.onNodeWithContentDescription("More pane actions").performClick()
            ui.onNodeWithText("Dock pane").performClick()
            revealCorner()
            ui.onNodeWithContentDescription("More pane actions").performClick()
            ui.onNodeWithText("Close pane").performClick()
            revealCorner()
            ui.onNodeWithContentDescription("More pane actions").performClick()
            ui.onNodeWithText("Minimize floating pane").performClick()
            ui.onNodeWithTag("Floating terminal pane").assertDoesNotExist()
            ui.onAllNodesWithContentDescription("Pane actions, top left")[1].performClick()
            ui.onNodeWithContentDescription("More pane actions").performClick()
            ui.onNodeWithText("Float pane").performClick()
            ui.onAllNodesWithContentDescription("Pane actions, top left")[0].performClick()
            ui.onNodeWithContentDescription("More pane actions").performClick()
            ui.onNodeWithText("Close pane").performClick()
            ui.runOnIdle {
                assertEquals("right",focused.value)
                assertEquals(listOf("split:floating:RIGHT","dock:floating","close:floating","float:right","close:left"),actions)
            }
        } finally {
            ui.runOnIdle {client.close();scope.cancel()}
        }
    }

    @Test fun workspaceMenuReturnsWhenPaneToolbarTimesOut() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        lateinit var client:RexConnection
        ui.runOnUiThread {client=RexConnection(app,scope,"")}
        try {
            ui.setContent {
                val visible=remember {mutableStateOf(false)}
                Box(Modifier.width(380.dp).height(320.dp)) {
                    MultiPaneLayout(client,"session","tab",listOf(PanePlacement("a",0f,0f,.5f,1f),
                        PanePlacement("b",.5f,0f,.5f,1f)),"a","a",true,emptyMap(),emptySet(),11f,
                        onFocus={_,_->},onView={},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                        keyboardChrome={0},extendsUnderNavigation=false,hazeState=remember {HazeState()},
                        captureBackdrop=false,onPaneToolbarVisible={visible.value=it})
                    ExpressiveTopActions(false,!visible.value,{},{},Modifier.align(Alignment.TopEnd))
                }
            }
            val menu=ui.onNodeWithContentDescription("Terminal menu")
            menu.assertIsDisplayed()
            ui.onAllNodesWithContentDescription("Pane actions, top left")[0].performClick()
            menu.assertDoesNotExist()
            ui.mainClock.advanceTimeBy(4200)
            menu.assertIsDisplayed()
        } finally {ui.runOnUiThread {client.close();scope.cancel()}}
    }

    @Test fun eitherCornerRevealsTheHandleAndDropPositionChoosesSwapOrSplit() {
        val application=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        val drops=mutableListOf<Triple<String,String,PaneDropPosition>>()
        val splits=mutableListOf<Pair<String,PaneSplit>>()
        lateinit var client: RexConnection
        ui.runOnUiThread {client=RexConnection(application,scope,"")}
        try {
            ui.setContent {MaterialTheme {
                Box(Modifier.width(380.dp).height(320.dp)) {
                    MultiPaneLayout(
                        client,"session","tab",listOf(
                            PanePlacement("left",0f,0f,.5f,1f),
                            PanePlacement("right",.5f,0f,.5f,1f),
                        ),focused="left",liveBlock="left",controlled=true,programs=emptyMap(),
                        waiting=emptySet(),fontSize=11f,onFocus={_,_->error("Dragging must preserve focus")},
                        onView={},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                        keyboardChrome={0},extendsUnderNavigation=false,
                        hazeState=remember {HazeState()},captureBackdrop=false,
                        onSplit={id,split->splits+=id to split},
                        onDrop={source,target,position->drops+=Triple(source,target,position)},
                    )
                }
            }}
            ui.onAllNodesWithContentDescription("Pane actions, top left")[0].performClick()
            val grip=ui.onNodeWithContentDescription("Move pane").assertIsDisplayed()
            ui.onNodeWithTag("Pane move glass").assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp)
            val zoom=ui.onNodeWithContentDescription("Zoom pane").assertIsDisplayed()
            val start=grip.fetchSemanticsNode().boundsInRoot
            assertTrue(start.right<zoom.fetchSemanticsNode().boundsInRoot.left)
            val target=ui.onNodeWithContentDescription("Focus pane").fetchSemanticsNode().boundsInRoot
            fun destination(x: Float,y: Float)=target.topLeft+Offset(target.width*x,target.height*y)-start.topLeft
            grip.performTouchInput {
                down(center)
                moveTo(destination(.5f,.9f),delayMillis=200)
                cancel()
            }
            ui.runOnIdle {assertTrue(drops.isEmpty())}
            val positions=listOf(
                PaneDropPosition.CENTER to destination(.5f,.5f),
                PaneDropPosition.BELOW to destination(.5f,.9f),
                PaneDropPosition.RIGHT to destination(.9f,.5f),
                PaneDropPosition.ABOVE to destination(.5f,.1f),
                PaneDropPosition.LEFT to destination(.1f,.5f),
            )
            positions.forEachIndexed {index,(_,end)->
                if(index>0) ui.onAllNodesWithContentDescription("Pane actions, top left")[0].performClick()
                grip.performTouchInput {swipe(center,end,durationMillis=300)}
            }
            ui.runOnIdle {assertEquals(positions.map {Triple("left","right",it.first)},drops)}
            ui.onAllNodesWithContentDescription("Pane actions")[1].performClick()
            ui.onNodeWithContentDescription("Move pane").assertIsDisplayed()
            ui.onNodeWithContentDescription("Zoom pane").assertIsDisplayed()
            ui.onNodeWithContentDescription("Split right").assertIsDisplayed().performClick()
            ui.onAllNodesWithContentDescription("Pane actions")[1].performClick()
            ui.onNodeWithContentDescription("Split below").assertIsDisplayed().performClick()
            ui.runOnIdle {assertEquals(listOf("right" to PaneSplit.RIGHT,"right" to PaneSplit.BELOW),splits)}
        } finally {
            ui.runOnIdle {client.close();scope.cancel()}
        }
    }
}
