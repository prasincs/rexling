package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.height
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ExpressiveTypingTest {
    @get:Rule val ui=createComposeRule()
    @OptIn(ExperimentalLayoutApi::class)
    @Test fun shortKeyboardCompletesQuickPanelHandoffAtItsReportedHeight() {
        val ime=MutableWindowInsets(WindowInsets(bottom=0))
        val target=MutableWindowInsets(WindowInsets(bottom=0))
        var finished=false
        ui.mainClock.autoAdvance=false
        ui.setContent {
            val density=androidx.compose.ui.platform.LocalDensity.current
            LaunchedEffect(Unit) {
                awaitQuickPanelKeyboard(ime,target,density)
                finished=true
            }
        }
        ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle {
            assertEquals(false,finished)
            target.insets=WindowInsets(bottom=120)
            ime.insets=WindowInsets(bottom=72)
        }
        ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle { assertEquals(false,finished); ime.insets=WindowInsets(bottom=120) }
        ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle { assertEquals(true,finished) }
    }

    @Test fun compactFloatingDockLinesUpWithKeyboardButton() {
        var open by mutableStateOf(false)
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                TypingControls({},open,true,null,tabTitle="Editor")
            }
        }
        for (keyboardOpen in listOf(false,true)) {
            ui.runOnIdle {open=keyboardOpen}
            val dock=ui.onNodeWithText("Editor").getUnclippedBoundsInRoot()
            val button=ui.onNodeWithContentDescription(if(keyboardOpen) "Hide keyboard" else "Show keyboard")
            val face=button.getUnclippedBoundsInRoot()
            assertEquals(dock.bottom,face.bottom)
            assertEquals(dock.height,face.height)
            val touch=button.fetchSemanticsNode().touchBoundsInRoot
            org.junit.Assert.assertTrue(touch.height >= with(ui.density) {44.dp.toPx()})
        }
    }

    @Test fun disabledIconUsesMutedInkInBothThemes() {
        var dark by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                ExpressiveIcon(ChromeIcon.ADD,"New tab",{},enabled=enabled)
            }
        }
        val button=ui.onNodeWithContentDescription("New tab")
        fun centerInk(): Float {
            val image=button.captureToImage().toPixelMap()
            return image[image.width/2,image.height/2].red
        }
        for(night in listOf(false,true)) {
            ui.runOnIdle {dark=night;enabled=true}
            button.assertIsEnabled()
            val active=centerInk()
            ui.runOnIdle {enabled=false}
            button.assertIsNotEnabled()
            val muted=centerInk()
            org.junit.Assert.assertTrue("Enabled $active, disabled $muted in dark=$night",
                if(night) active-muted>.15f else muted-active>.15f)
        }
    }

    @Test fun minimapHighlightTracksAndReversesWithTheDrag() {
        val panes=listOf(PanePlacement("a",0f,0f,.5f,1f),PanePlacement("b",.5f,0f,.5f,1f))
        var travel by mutableFloatStateOf(0f)
        ui.setContent {
            PanePositionMap(panes,"a",Modifier.size(80.dp,60.dp).background(Color.White).testTag("map"),
                ink=Color.Black,swipe=SwipeMap(panes,"b","a","b","b"){travel})
        }
        val map=ui.onNodeWithTag("map")
        fun check(position: Float, left: Boolean, middle: Boolean, right: Boolean) {
            ui.runOnIdle {travel=position}
            val image=map.captureToImage().toPixelMap()
            fun highlighted(at: Float)=image[(image.width*at).toInt(),image.height/2].red<.2f
            assertEquals(left,highlighted(.15f))
            assertEquals(middle,highlighted(.5f))
            assertEquals(right,highlighted(.85f))
        }
        check(.5f,false,true,false)
        check(0f,true,false,false)
        check(1f,false,false,true)
    }

    @Test fun dockKeepsTheDestinationHighlightOnTheFirstFrameAfterASwipe() {
        val panes=listOf(BlockItem("a","First"),BlockItem("b","Second"))
        val layout=listOf(PanePlacement("a",0f,0f,.5f,1f),PanePlacement("b",.5f,0f,.5f,1f))
        var swipe by mutableStateOf<SwipeMap?>(null)
        var selected by mutableStateOf("a")
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                Box(Modifier.background(MaterialTheme.colorScheme.surface)) {
                    ExpressivePanePill(panes,selected,emptyMap(),emptySet(),{},{},swipeMap=swipe)
                }
            }
        }
        fun face(label: String): Color {
            val pixels=ui.onNodeWithContentDescription(label).captureToImage().toPixelMap()
            return pixels[pixels.width/2,pixels.height/5]
        }
        val active=face("First")
        val idle=face("Second")
        org.junit.Assert.assertNotEquals(active,idle)
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {swipe=SwipeMap(layout,"b","a","b","b"){1f};selected="b"}
        ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Pane switch layout").assertExists()
        ui.runOnIdle {swipe=null}
        repeat(4) {
            ui.mainClock.advanceTimeByFrame()
            assertEquals(active,face("Second"))
            assertEquals(idle,face("First"))
        }
    }

    @Test fun minimapKeepsFourByThreeAcrossDockSizes() {
        var slot by mutableStateOf(58.dp to 36.dp)
        ui.setContent {
            PanePositionMap(listOf(PanePlacement("one",0f,0f,1f,1f)),"one",
                Modifier.size(slot.first,slot.second).background(Color.White),showOutline=false,ink=Color.Black)
        }
        for(dimensions in listOf(58.dp to 36.dp,48.dp to 22.dp,24.dp to 22.dp)) {
            ui.runOnIdle {slot=dimensions}
            val image=ui.onRoot().captureToImage().toPixelMap()
            val width=with(ui.density){dimensions.first.roundToPx()}
            val height=with(ui.density){dimensions.second.roundToPx()}
            val paintedWidth=(0 until width).count {image[it,height/2].red<.5f}
            val paintedHeight=(0 until height).count {image[width/2,it].red<.5f}
            // The pane fill leaves a 2 dp inset and half a 1 dp gutter per edge.
            val inset=with(ui.density){5.dp.toPx()}
            assertEquals(4f/3f,(paintedWidth+inset)/(paintedHeight+inset),.055f)
        }
    }

    @Test fun swipeMapClearsTheRoundedEndOfASingleIndicatorSlot() {
        var mode by mutableIntStateOf(0)
        ui.setContent {
            Box(Modifier.testTag("Indicator slot")) {
                ExpressivePanePill(listOf(BlockItem("one","Shell")),"one",emptyMap(),emptySet(),{},{},
                    swipeMap=SwipeMap(listOf(PanePlacement("one",0f,0f,1f,1f)),"one"),
                    compactWhenNeeded=mode!=0,miniDock=mode==1)
            }
        }
        for(size in 0..2) {
            ui.runOnIdle {mode=size}
            val slot=ui.onNodeWithTag("Indicator slot").getUnclippedBoundsInRoot()
            val map=ui.onNodeWithContentDescription("Pane switch layout").getUnclippedBoundsInRoot()
            assertEquals(listOf(17f,8f,9f)[size],(slot.right-map.right).value,.6f)
            org.junit.Assert.assertTrue(map.top-slot.top>=2.dp && slot.bottom-map.bottom>=2.dp)
        }
    }

    @Test fun keyboardDockUsesIconsUntilTheyNoLongerFit() {
        val blocks=(1..8).map {BlockItem("p$it","Pane $it")}
        var count by mutableIntStateOf(2)
        var chosen by mutableStateOf("p1")
        var openedList=false
        ui.setContent {
            Box(Modifier.width(390.dp)) {
                TypingControls({},true,true,null,tabTitle="Editor") {
                    ExpressivePanePill(blocks.take(count),chosen,emptyMap(),emptySet(),
                        {chosen=it},{openedList=true},compactWhenNeeded=true,miniDock=true)
                }
            }
        }
        val title=ui.onNode(hasClickAction() and hasText("Editor")).getUnclippedBoundsInRoot()
        val first=ui.onNodeWithContentDescription("Pane 1").getUnclippedBoundsInRoot()
        assertEquals(34f,title.height.value,.5f)
        assertEquals(44f,ui.onNodeWithContentDescription("Hide keyboard").getUnclippedBoundsInRoot().height.value,.5f)
        assertEquals(28f,first.height.value,.5f)
        org.junit.Assert.assertTrue(title.width<96.dp)
        org.junit.Assert.assertTrue(first.left-title.right in 3.dp..5.dp)
        ui.onNodeWithContentDescription("Pane 2").assertIsDisplayed().performClick().assertIsSelected()
        ui.runOnIdle {count=8}
        ui.onNodeWithContentDescription("Pane position indicator").assertIsDisplayed()
            .assert(hasStateDescription("Pane 2 of 8")).performClick()
        ui.runOnIdle {org.junit.Assert.assertTrue(openedList)}
    }

    @Test fun inactiveFloatingButtonKeepsItsAppearanceDuringTiledNavigation() {
        var switching by mutableStateOf(false)
        ui.setContent {
            ExpressiveFloatingPaneButton(listOf(BlockItem("float","Logs")),null,emptyMap(),emptyMap(),emptyMap(),
                emptyMap(),!switching,{},{},Modifier.size(50.dp,44.dp),switchingPane=switching)
        }
        val button=ui.onNodeWithContentDescription("Open floating pane: Logs")
        val resting=button.assertIsEnabled().captureToImage().asAndroidBitmap()
        ui.runOnIdle {switching=true}
        org.junit.Assert.assertTrue(resting.sameAs(button.assertIsNotEnabled().captureToImage().asAndroidBitmap()))
        ui.runOnIdle {switching=false}
        org.junit.Assert.assertTrue(resting.sameAs(button.assertIsEnabled().captureToImage().asAndroidBitmap()))
    }

    @Test fun selectedPaneFollowsTheDockEndInBothLayouts() {
        val panes = listOf(BlockItem("a","First"), BlockItem("b","Second"))
        var docked by mutableStateOf(false)
        var highlight = Color.Unspecified
        ui.setContent {
            RexTheme(true, ThemeCatalog.defaults[0]) {
                highlight = MaterialTheme.colorScheme.dockHighlight
                if (docked) Box(Modifier.size(132.dp,38.dp)) {
                    TypingTabTitle("fish",ProgramIdentity.Terminal,{},{},docked=true) {
                        ExpressivePanePill(panes,"b",emptyMap(),emptySet(),{},{},compactWhenNeeded=true)
                    }
                } else ExpressiveDock("fish","Work",1,false,false,{},{},null,{}) {
                    ExpressivePanePill(panes,"b",emptyMap(),emptySet(),{},{})
                }
            }
        }
        for (inline in listOf(false,true)) {
            ui.runOnIdle { docked = inline }
            val node = ui.onNodeWithContentDescription("Second")
            if (!inline) {
                val keyboard = ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
                val face = node.getUnclippedBoundsInRoot()
                assertEquals(12f, (keyboard.left-face.right).value, .7f)
            }
            val pixels = node.captureToImage().toPixelMap()
            val radius = pixels.height/2f
            val y = pixels.height/8
            val dy = radius-y-.5f
            val expected = pixels.width-radius+kotlin.math.sqrt(radius*radius-dy*dy)
            val edge = (0 until pixels.width).last { pixels[it,y] == highlight }
            assertEquals(expected, edge+1f, 2f)
        }
    }

    @Test fun dockedHighlightAndMinimapFitTheInnerDockHeight() {
        val blocks=listOf(BlockItem("a","First"),BlockItem("b","Second"))
        val layout=listOf(PanePlacement("a",0f,0f,.5f,1f),PanePlacement("b",.5f,0f,.5f,1f))
        var switching by mutableStateOf(false)
        ui.setContent {
            Box(Modifier.width(240.dp).height(38.dp).testTag("Dock")) {
                TypingTabTitle("fish",ProgramIdentity.Terminal,{},{},docked=true) {
                    ExpressivePanePill(blocks,"b",emptyMap(),emptySet(),{},{},
                        swipeMap=if(switching) SwipeMap(layout,"b") else null,compactWhenNeeded=true)
                }
            }
        }
        val dock=ui.onNodeWithTag("Dock").getUnclippedBoundsInRoot()
        val selected=ui.onNodeWithContentDescription("Second").getUnclippedBoundsInRoot()
        for(inset in listOf(dock.right-selected.right,selected.top-dock.top,dock.bottom-selected.bottom))
            assertEquals(3f,inset.value,.6f)
        ui.runOnIdle {switching=true}
        val map=ui.onNodeWithContentDescription("Pane switch layout").getUnclippedBoundsInRoot()
        assertEquals((dock.height/2-6.dp).value,(dock.right-map.right).value,.6f)
        assertEquals(27f,map.height.value,.6f)
        assertEquals(4f/3f,map.width/map.height,.03f)
    }

    @Test fun dockedFloatingPillSharesTheTabTitleSlot() {
        var pillLeft=0f
        var active by mutableStateOf(false)
        ui.setContent {
            Row(Modifier.width(450.dp).height(44.dp)) {
                Box(Modifier.weight(1f)) {
                    DockedTabGroup("fish",{modifier->
                        ExpressiveFloatingPaneButton(listOf(BlockItem("f","Logs")),if(active) "f" else null,
                            emptyMap(),emptyMap(),emptyMap(),emptyMap(),true,{active=!active},{pillLeft=it.left},modifier)
                    }) {
                        Box(Modifier.fillMaxSize().testTag("Docked main title")) {
                            TypingTabTitle("fish",ProgramIdentity.Terminal,{},{},docked=true,panes={})
                        }
                    }
                }
                Spacer(Modifier.width(48.dp))
                TypingKeyboardButtons({},true,true,null,null,null)
            }
        }
        for(open in listOf(false,true)) {
            val pill=ui.onNodeWithContentDescription(if(open) "Minimize floating pane: Logs" else "Open floating pane: Logs")
            val main=ui.onNodeWithTag("Docked main title").getUnclippedBoundsInRoot()
            pill.assertIsDisplayed()
            val left=with(ui.density) {pillLeft.toDp()}
            assertEquals(2f,(left-main.right).value,.6f)
            if(open) {
                val face=pill.captureToImage().toPixelMap()
                val edge=with(ui.density) {2.dp.roundToPx()}
                val y=with(ui.density) {6.dp.roundToPx()}
                val fill=face[face.width/2,y]
                assertEquals(fill,face[edge,y])
                org.junit.Assert.assertNotEquals(fill,face[face.width-1-edge,y])
            }
            pill.performClick()
        }
    }

    @Test fun floatingTitleUsesWidthLeftByMainTitle() {
        val floatingTitle="Compiler output for the integration tests in the development workspace"
        var mainTitle by mutableStateOf("fish")
        var typing by mutableStateOf(false)
        ui.setContent {
            val floating: @Composable (Modifier)->Unit={modifier->
                ExpressiveFloatingPaneButton(listOf(BlockItem("float",floatingTitle)),"float",
                    emptyMap(),emptyMap(),emptyMap(),emptyMap(),true,{},{},modifier)
            }
            Box(Modifier.width(420.dp)) {
                if(typing) TypingControls({},true,true,null,tabTitle=mainTitle,floatingButton=floating)
                else ExpressiveDock(mainTitle,"Work",1,false,false,{},{},null,{},floatingButton=floating,
                    contextProgram=ProgramIdentity.Terminal) {}
            }
        }
        val chip=ui.onNodeWithContentDescription("Minimize floating pane: $floatingTitle")
        for(keyboard in listOf(false,true)) {
            ui.runOnIdle {typing=keyboard;mainTitle="fish"}
            val roomy=chip.getUnclippedBoundsInRoot().width
            ui.runOnIdle {mainTitle="Build results from the latest integration test run on the development server"}
            val shared=chip.getUnclippedBoundsInRoot().width
            org.junit.Assert.assertTrue("Expected more room with a short main title ($roomy vs $shared)",roomy>shared+24.dp)
            ui.onNodeWithContentDescription(if(keyboard) "Hide keyboard" else "Show keyboard").assertIsDisplayed()
        }
    }

    @Test fun floatingPanesShareKeyboardGroupAndOpenUpward() {
        var typing by mutableStateOf(false)
        var panes by mutableStateOf(listOf(BlockItem("a","Build log"),BlockItem("b","Logs")))
        var chosen=""
        var active by mutableStateOf<String?>(null)
        var minimizing by mutableStateOf<String?>(null)
        ui.setContent {
            val button: @Composable (Modifier)->Unit={modifier->
                ExpressiveFloatingPaneButton(panes,active,emptyMap(),emptyMap(),emptyMap(),emptyMap(),true,{chosen=it},{},modifier,minimizing=minimizing)
            }
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomCenter) {
                if(typing) Box(Modifier.testTag("Typing controls preview").background(Color.White)) {
                    TypingControls({},true,true,null,tabTitle="Build: Rescript",floatingButton=button)
                }
                else ExpressiveDock("Tab","Session",1,false,false,{},{},null,{},floatingButton=button) {}
            }
        }
        for(open in listOf(false,true)) {
            ui.runOnIdle {typing=open;active=if(open) "b" else null}
            if(open) {
                val selected=ui.onNodeWithContentDescription("Minimize floating pane: Logs").assertIsSelected()
                ui.onNodeWithText("Logs").assertIsDisplayed()
                ui.onNodeWithText("Build log").assertDoesNotExist()
                val preview=ui.onNodeWithTag("Typing controls preview").captureToImage().asAndroidBitmap()
                val cache=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
                java.io.File(cache,"typing-floating-pill.png").outputStream().use {preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
                val face=selected.captureToImage().toPixelMap()
                val cx=face.width/2
                val cy=face.height/2
                val radius=with(ui.density) {16.dp.roundToPx()}
                val ink=face[cx,cy-radius+3]
                org.junit.Assert.assertTrue("Expected dark selected fill in light theme",maxOf(ink.red,ink.green,ink.blue)<.3f)
                assertEquals(ink,face[3,cy])
                org.junit.Assert.assertNotEquals(ink,face[2,cy-radius+2])
                assertEquals(ink,face[face.width-3,cy+radius-2])
                selected.performClick()
                ui.runOnIdle {assertEquals("b",chosen);minimizing="b"}
                selected.assertIsNotEnabled().assert(hasStateDescription("Minimizing"))
                ui.runOnIdle {active=null}
                ui.onNodeWithContentDescription("Floating panes").assertIsNotEnabled().assert(hasStateDescription("Minimizing"))
                ui.runOnIdle {minimizing=null;active="b"}
                selected.assertIsEnabled()
                ui.onNodeWithContentDescription("Open floating pane: Build log").assertIsNotSelected().performClick()
                ui.runOnIdle {assertEquals("a",chosen);active="a"}
                ui.onNodeWithText("Build log").assertIsDisplayed()
                ui.onNodeWithText("Logs").assertDoesNotExist()
            } else {
                val anchor=ui.onNodeWithContentDescription("Floating panes").assertIsNotSelected()
                val bounds=anchor.getUnclippedBoundsInRoot()
                val keyboard=ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
                assertEquals(2f,(keyboard.left-bounds.right).value,.5f)
                anchor.performClick()
                ui.onNodeWithText("Logs").assertIsDisplayed().performClick()
                ui.runOnIdle {assertEquals("b",chosen)}
            }
        }
        ui.runOnIdle {panes=panes.take(1);active=null}
        ui.onNodeWithContentDescription("Open floating pane: Build log").performClick()
        ui.runOnIdle {assertEquals("a",chosen)}
    }

    private fun check(dark: Boolean) {
        val record=ActivityRecord.parse(JSONObject("""{"session":"session","block":"pane","state":"done","title":"Complete"}"""))!!
        val host=ServerProfile.create("Work","https://work.example","work")
        val source=mutableStateOf(ActivitySource(host,true,false,"",false,listOf(record)))
        var last=""
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),contentAlignment=Alignment.BottomCenter) {
                    ExpressiveTopActions(ActivityBadgePolicy.route(listOf(source.value),host,"other session",emptyList()).outsideTab("current")>0,
                        false,{last="activity"},{},Modifier.align(Alignment.TopEnd))
                    Column(Modifier.width(360.dp).navigationBarsPadding()) {
                        Box {
                            TypingControls({last="keyboard"},true,true,null,tabTitle="Rexling client | rexling",onTabs={last="tabs"},onSessions={last="sessions"},onLatest={last="latest"},onCompose={last="compose"},onPrevious={last="previous"})
                        }
                        KeyboardBar(true,true,ControlKeyState.OFF,false,false,true,{},{},{},{},{},{last=it},
                            onQuickActions={last="actions"},onKeyboard=null,onSettings={last="settings"})
                    }
                }
            }
        }
        ui.onNodeWithContentDescription("Activity").assertIsDisplayed()
        ui.runOnIdle {source.value=source.value.copy(seen=setOf(record.key))}
        ui.onNodeWithContentDescription("Activity").assertDoesNotExist()
        ui.runOnIdle {source.value=source.value.copy(items=listOf(record.copy(state=ActivityState.WORKING)),seen=emptySet())}
        ui.onNodeWithContentDescription("Activity").assertDoesNotExist()
        ui.runOnIdle {source.value=source.value.copy(items=listOf(record.copy(state=ActivityState.BLOCKED)))}
        ui.onNodeWithText("Rexling client | rexling").assertIsDisplayed().performClick()
        ui.runOnIdle {assertEquals("tabs",last)}
        ui.onNodeWithText("Rexling client | rexling").performTouchInput {longClick()}
        ui.runOnIdle {assertEquals("sessions",last)}
        ui.onNodeWithText("Rexling client | rexling").performTouchInput {swipe(center,center.copy(y=center.y-32.dp.toPx()))}
        ui.runOnIdle {assertEquals("previous",last)}
        val quick=ui.onNodeWithContentDescription("Quick actions")
        quick.performTouchInput {longClick()}
        ui.runOnIdle {assertEquals("settings",last)}
        quick.performTouchInput {click()}
        ui.runOnIdle {assertEquals("actions",last)}
        val latest=ui.onNodeWithContentDescription("Scroll to latest")
        val keyboard=ui.onNodeWithContentDescription("Hide keyboard")
        val gap=keyboard.getUnclippedBoundsInRoot().left-latest.getUnclippedBoundsInRoot().right
        org.junit.Assert.assertTrue(gap in 1.dp..3.dp)
        keyboard.performTouchInput {swipeUp()}
        ui.runOnIdle {assertEquals("compose",last)}
        keyboard.performTouchInput {click()}
        ui.runOnIdle {assertEquals("keyboard",last)}
        latest.performClick()
        ui.runOnIdle {assertEquals("latest",last)}
        captureExpressiveScreen("typing-$dark")
        ui.onNodeWithContentDescription("Activity").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals("activity",last) }
        ui.onNodeWithContentDescription("Enter").assertIsDisplayed().performClick()
        ui.runOnIdle {assertEquals("enter",last)}
    }
    @Test fun dockedTitleKeepsWhiteWorkspaceSurfaceOnTintedKeyboard() {
        ui.setContent {
            MaterialTheme(colorScheme=expressiveLight.copy(surface=Color.LightGray)) {
                KeyboardBar(true,true,ControlKeyState.OFF,false,false,true,{},{},{},{},{},{},
                    onQuickActions={},onKeyboard=null,dockColors=expressiveLight,
                    inlineTitle={TypingTabTitle("sh",ProgramIdentity.Terminal,{},{},docked=true)})
            }
        }
        val pixels=ui.onNodeWithText("sh").captureToImage().toPixelMap()
        assertEquals(Color.White,pixels[pixels.width/2,pixels.height/4])
    }

    @Test fun wideTitlePillFillsTheGapEvenWithAShortName() {
        ui.setContent {
            KeyboardBar(true,true,ControlKeyState.OFF,false,false,true,{},{},{},{},{},{},
                onQuickActions={},onKeyboard=null,
                inlineTitle={TypingTabTitle("sh",ProgramIdentity.Terminal,{},{})})
        }
        val quick=ui.onNodeWithContentDescription("Quick actions").getUnclippedBoundsInRoot()
        val title=ui.onNodeWithText("sh").getUnclippedBoundsInRoot()
        val escape=ui.onNodeWithContentDescription(ToolbarKey.ESCAPE.label).getUnclippedBoundsInRoot()
        org.junit.Assert.assertEquals(quick.height,title.height)
        val config=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration
        if(config.screenWidthDp>=800 && config.screenWidthDp>config.screenHeightDp) {
            val previousTitle=(ui.onRoot().getUnclippedBoundsInRoot().width-20.dp-34.dp-48.dp*8)
            org.junit.Assert.assertEquals((previousTitle*.70f).value,title.width.value,4f)
            org.junit.Assert.assertTrue(quick.width>48.dp)
        } else if(config.screenHeightDp>config.screenWidthDp) {
            org.junit.Assert.assertEquals((quick.width*5.9f-8.dp).value,title.width.value,3f)
        }
        org.junit.Assert.assertTrue(title.left-quick.right in 7.dp..9.dp)
        org.junit.Assert.assertTrue(escape.left-title.right in 7.dp..9.dp)
    }

    @Test fun wideTitleAndPaneIconsHaveSeparateTargetsOnTheKeyRow() {
        var action=""
        ui.setContent {
            KeyboardBar(true,true,ControlKeyState.OFF,false,false,true,{},{},{},{},{},{},
                onQuickActions={},onKeyboard=null,onShowSidebar={action="sidebar"},inlineTitle={
                    TypingTabTitle("Work",ProgramIdentity.Terminal,{action="tabs"},{action="sessions"},docked=true,onPrevious={action="previous"}) {
                        ExpressivePanePill(listOf(BlockItem("a","Shell"),BlockItem("b","Editor")),"a",
                            emptyMap(),emptySet(),{action=it},{action="panes"})
                    }
                })
        }
        val sidebar=ui.onNodeWithContentDescription("Show sidebar").assertIsDisplayed()
        val bounds=sidebar.getUnclippedBoundsInRoot()
        val quick=ui.onNodeWithContentDescription("Quick actions").getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue(bounds.right<=quick.left && bounds.top==quick.top)
        sidebar.performClick()
        ui.runOnIdle {assertEquals("sidebar",action)}
        val title=ui.onNodeWithText("Work")
        val pane=ui.onNodeWithContentDescription("Editor").performScrollTo().assertIsDisplayed()
        val titleBounds=title.getUnclippedBoundsInRoot()
        val paneBounds=pane.getUnclippedBoundsInRoot()
        assertEquals(3f,(paneBounds.top-titleBounds.top).value,.5f)
        assertEquals(3f,(titleBounds.bottom-paneBounds.bottom).value,.5f)
        org.junit.Assert.assertTrue(paneBounds.left>=titleBounds.right && paneBounds.top<titleBounds.bottom)
        pane.performTouchInput {click()}
        ui.runOnIdle {assertEquals("b",action)}
        pane.performTouchInput {longClick()}
        ui.runOnIdle {assertEquals("panes",action)}
        title.performTouchInput {longClick()}
        ui.runOnIdle {assertEquals("sessions",action)}
        title.performTouchInput {swipe(center,center.copy(y=center.y-32.dp.toPx()))}
        ui.runOnIdle {assertEquals("previous",action)}
    }

    @Test fun titleSurfacePassesThroughIntermediateWidths() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        var typing by mutableStateOf(false)
        val widths = mutableListOf<Int>()
        ui.setContent {
            DockMotionHost(true) {
                ExpressiveKeyboardTransition(typing) { keys ->
                    Box(Modifier.dockMorph(DockPart.Title)
                        .onSizeChanged { widths.add(it.width) }
                        .size(if (keys) 100.dp else 260.dp, if (keys) 28.dp else 52.dp))
                }
            }
        }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { typing = true }
        repeat(40) { ui.mainClock.advanceTimeByFrame(); ui.waitForIdle() }
        ui.runOnIdle {
            val distinct = widths.distinct()
            org.junit.Assert.assertTrue("Measured title widths: $distinct", distinct.size >= 5)
            org.junit.Assert.assertTrue(distinct.first() > widths.last())
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test fun openingLiftsTitleAndKeyboardButtonTogether() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        var typing by mutableStateOf(false)
        val ime=MutableWindowInsets(WindowInsets(bottom=0))
        ui.setContent {
            DockMotionHost(true) {
                ExpressiveKeyboardTransition(typing,ime=ime,target=WindowInsets(bottom=500)) { compact ->
                    Row(Modifier.padding(top=30.dp)) {
                        DockPart.entries.forEach {part->
                            Box(Modifier.dockMorph(part).size(32.dp).testTag("$part-$compact"))
                        }
                    }
                }
            }
        }
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {typing=true}
        ui.mainClock.advanceTimeBy(1000)
        fun tops()=DockPart.entries.map {ui.onNodeWithTag("$it-true").fetchSemanticsNode().boundsInRoot.top}
        val resting=tops()
        ui.runOnIdle {ime.insets=WindowInsets(bottom=500)}
        ui.mainClock.advanceTimeBy(80)
        val lifted=tops()
        val distance=resting.zip(lifted) {start,peak->start-peak}
        org.junit.Assert.assertTrue("Opening travel: $distance",distance.first()>2f)
        assertEquals(distance.first(),distance.last(),1f)
        ui.mainClock.advanceTimeBy(400)
        assertEquals(resting,tops())
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test fun persistentToolbarWaitsForKeyboardToLandBeforeFading() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        var typing by mutableStateOf(true)
        val ime=MutableWindowInsets(WindowInsets(bottom=600))
        val mounted=mutableSetOf<Boolean>()
        ui.setContent {
            ExpressiveKeyboardTransition(typing, persistentToolbar=true, ime=ime) { keys ->
                DisposableEffect(keys) { mounted.add(keys); onDispose { mounted.remove(keys) } }
                androidx.compose.material3.Text(if(keys) "Keyboard" else "Toolbar")
            }
        }
        ui.mainClock.autoAdvance=false
        ui.runOnIdle { typing=false; ime.insets=WindowInsets(bottom=350) }
        ui.mainClock.advanceTimeBy(1000)
        ui.runOnIdle { assertEquals(setOf(true),mounted); ime.insets=WindowInsets(bottom=0) }
        ui.mainClock.advanceTimeBy(1000)
        ui.runOnIdle { assertEquals(setOf(false),mounted) }
    }

    @Test fun closingKeepsCompactDockUntilBounceFinishes() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        var typing by mutableStateOf(true)
        val mounted = mutableSetOf<Boolean>()
        ui.setContent {
            ExpressiveKeyboardTransition(typing) { keys ->
                DisposableEffect(keys) { mounted.add(keys); onDispose { mounted.remove(keys) } }
                androidx.compose.material3.Text(if (keys) "Compact" else "Full")
            }
        }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { typing = false }
        ui.mainClock.advanceTimeBy(80)
        ui.runOnIdle { assertEquals(setOf(true), mounted); typing = true }
        ui.mainClock.advanceTimeBy(240)
        ui.runOnIdle { assertEquals(setOf(true), mounted); typing = false }
        ui.mainClock.advanceTimeBy(1200)
        ui.runOnIdle { assertEquals(setOf(false), mounted) }
    }

    @Test fun controlsReverseAnInterruptedKeyboardTransition() {
        var typing by mutableStateOf(false)
        val mounted = mutableSetOf<Boolean>()
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[1]) {
                ExpressiveKeyboardTransition(typing) { keys ->
                    DisposableEffect(keys) { mounted.add(keys); onDispose { mounted.remove(keys) } }
                    androidx.compose.material3.Text(if (keys) "Key row" else "Session bar")
                }
            }
        }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { assertEquals(setOf(false), mounted); typing = true }
        ui.mainClock.advanceTimeBy(64)
        ui.runOnIdle {
            assertEquals(if (android.animation.ValueAnimator.areAnimatorsEnabled()) setOf(false, true) else setOf(true), mounted)
            typing = false
        }
        ui.mainClock.advanceTimeBy(1200)
        ui.runOnIdle { assertEquals(setOf(false), mounted); typing = true }
        ui.mainClock.advanceTimeBy(1200)
        ui.runOnIdle { assertEquals(setOf(true), mounted) }
        ui.onNodeWithText("Key row").assertIsDisplayed()
    }

    @Test fun lightTyping()=check(false)
    @Test fun darkTyping()=check(true)
}
