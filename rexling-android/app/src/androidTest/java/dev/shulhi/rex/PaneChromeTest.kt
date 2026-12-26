package dev.shulhi.rex

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PaneChromeTest {
    @get:Rule val ui=createComposeRule()
    private lateinit var terminal: TerminalView
    private val selected=mutableListOf<String>()
    private var opened=0
    private var scrolledToLatest=0
    private fun carousel(initial: String="a",count: Int=3,history: Boolean=false,titles: Map<String,String> = emptyMap(),directories: Map<String,String> = emptyMap(),colored: Boolean=false,dark: Boolean=false,
        indicatorStyle: PaneIndicatorStyle=PaneIndicatorStyle.DOTS,glassLevel: Int=0) {
        val blocks=listOf(BlockItem("a","shell"),BlockItem("b","shell"),BlockItem("c","shell")).take(count)
        val cells=if(colored) (0 until 60).flatMap {y->(0 until 80).map {x->TerminalCell(x,y,"",-1,if(x%2==0) 0xffff0000.toInt() else 0xff0000ff.toInt(),0,1)}} else emptyList()
        val screen=TerminalScreen(if(colored) 80 else 20,if(colored) 60 else 10,null,null,-1,0,cells,if(history) TerminalScroll(80,10,10) else TerminalScroll())
        ui.setContent {
            var selected by remember {mutableStateOf(initial)}
            MaterialTheme(colorScheme=if(dark) darkColorScheme() else MaterialTheme.colorScheme) {
                CompositionLocalProvider(LocalOverlayGlassLevel provides glassLevel) {
                    TerminalCarousel(blocks,selected,selected,screen,{screen},
                        mapOf("a" to ProgramIdentity(ProgramKind.TERMINAL,"fish"),
                            "b" to ProgramIdentity(ProgramKind.CODEX,"Codex"),"c" to ProgramIdentity(ProgramKind.NEOVIM,"Neovim")),
                        false,10f,{},{},{_,_,_,_,_->},{},{scrolledToLatest++},{_,_->},{selected=it;this@PaneChromeTest.selected.add(it)},{opened++},{terminal=it},Modifier.size(320.dp,480.dp).testTag("Terminal carousel"),paneLayout=listOf(PanePlacement("a",0f,0f,.5f,1f),PanePlacement("b",.5f,0f,.5f,.5f),PanePlacement("c",.5f,.5f,.5f,.5f)).filter {p->blocks.any {it.id==p.id}},titles=titles,directories=directories,
                        paneIndicatorStyle=indicatorStyle)
                }
            }
        }
        ui.mainClock.autoAdvance=false
    }
    @Test fun swipingDrawsBehindLeftSidebar() = swipeBehindSidebar(TabBarPosition.LEFT)
    @Test fun swipingDrawsBehindRightSidebar() = swipeBehindSidebar(TabBarPosition.RIGHT)

    @Test fun darkSidebarLetsTheTerminalThroughWithoutLosingItsDarkTint() = swipeBehindSidebar(TabBarPosition.LEFT,dark=true)

    @Test fun expandedInlineSidebarUsesAnOpaqueSurfaceInBothThemes() {
        val surface=mutableStateOf(Color.White)
        ui.setContent {
            val colors=if(surface.value==Color.White) lightColorScheme(surface=surface.value,background=Color.Magenta)
                else darkColorScheme(surface=surface.value,background=Color.Magenta)
            MaterialTheme(colorScheme=colors) {
                val haze=remember {HazeState()}
                Box(Modifier.size(220.dp,300.dp).testTag("Expanded inline sidebar")) {
                    TerminalTabRail(emptyList(),"",true,{},{emptyList()},{0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                        windowWidthDp=900,hazeState=haze) {}
                }
            }
        }
        fun sidebarPixel(): Color {
            val pixels=ui.onNodeWithTag("Expanded inline sidebar").captureToImage().toPixelMap()
            return pixels[pixels.width/8,pixels.height/4]
        }
        assertEquals(Color.White,sidebarPixel())
        val dark=Color(0xff202126)
        ui.runOnIdle {surface.value=dark}
        assertEquals(dark,sidebarPixel())
    }

    @Test fun slideOutSidebarCoversBrightAndDarkTerminalBands() {
        val surface=Color(0xff202126)
        ui.setContent {
            MaterialTheme(colorScheme=darkColorScheme(surface=surface)) {
                Box(Modifier.size(280.dp,320.dp).testTag("Sidebar workspace")) {
                    SidebarWorkspace(TabBarPosition.LEFT,open=true,onClose={},drawer={_,_->}) {
                        Box(Modifier.fillMaxSize().drawBehind {
                            drawRect(Color.White,size=Size(size.width,size.height/2))
                            drawRect(Color.Black,topLeft=Offset(0f,size.height/2),
                                size=Size(size.width,size.height/2))
                        })
                    }
                }
            }
        }
        val pixels=ui.onNodeWithTag("Sidebar workspace").captureToImage().toPixelMap()
        val x=(pixels.width*.45f).toInt()
        assertEquals(surface,pixels[x,pixels.height/4])
        assertEquals(surface,pixels[x,pixels.height*3/4])
    }

    @Test fun collapsedActiveTabKeepsTheAccentNearTheMarker() =
        checkActiveTabHighlight(TabRailStyle.ICONS)

    @Test fun collapsedTabHighlightStretchesTowardTheNextTab() {
        ui.setContent {
            MaterialTheme {
                var selected by remember {mutableStateOf("fish")}
                val tabs=listOf("fish","bash").map {WindowItem(it,it,listOf(BlockItem(it,it)))}
                Box(Modifier.size(220.dp,300.dp)) {
                    TerminalTabRail(tabs,selected,true,{selected=it},{emptyList()},{0},
                        TabBarPosition.LEFT,TabRailStyle.ICONS) {}
                }
            }
        }
        val pill=ui.onNodeWithTag("Collapsed tab selection")
        val start=pill.fetchSemanticsNode().boundsInRoot
        ui.mainClock.autoAdvance=false
        ui.onNodeWithContentDescription("Tab bash,",substring=true).performClick()
        ui.mainClock.advanceTimeBy(MarkerWarpMs/2L)
        val moving=pill.fetchSemanticsNode().boundsInRoot
        ui.mainClock.advanceTimeBy(MarkerWarpMs.toLong())
        val end=pill.fetchSemanticsNode().boundsInRoot
        assertTrue(moving.center.y>start.center.y && moving.center.y<end.center.y)
        assertTrue("The moving pill should stretch beyond its resting height",moving.height>start.height*1.25f)
        assertEquals(start.height,end.height,1f)
    }

    @Test fun expandedActiveTabKeepsTheAccentNearTheMarker() =
        checkActiveTabHighlight(TabRailStyle.TITLES)

    @Test fun groupedActiveTabKeepsTheAccentNearTheMarker() =
        checkActiveTabHighlight(TabRailStyle.TITLES,grouped=true)

    @Test fun groupedDarkActiveTabKeepsTheAccentNearTheMarker() =
        checkActiveTabHighlight(TabRailStyle.TITLES,grouped=true,dark=true)

    private fun checkActiveTabHighlight(style: TabRailStyle,grouped: Boolean=false,dark: Boolean=false) {
        val surface=if(dark) Color(0xff222222) else Color.White
        val colors=if(dark) darkColorScheme(surface=surface,background=surface,primary=Color(0xff7799ff))
            else lightColorScheme(surface=surface,background=surface,primary=Color.Blue)
        ui.setContent {
            MaterialTheme(colorScheme=colors) {
                val haze=remember {HazeState()}
                val tabs=listOf("fish","bash").map {WindowItem(it,it,listOf(BlockItem(it,it)))}
                Box(Modifier.size(220.dp,300.dp)) {
                    val sessions=if(grouped) {
                        val host=ServerProfile("mac","MacBook","https://mac.example",ServerIcon.MACBOOK)
                        val target=SessionTarget(host,SessionItem("workspace","Workspace"),
                            tabItems=tabs.map {SessionTab(it.id,it.label,it.id,blocks=listOf(it.id))})
                        TabRailSessions(listOf(target),target.key,{})
                    } else null
                    TerminalTabRail(tabs,"fish",true,{}, {emptyList()}, {0},TabBarPosition.LEFT,style,
                        hazeState=haze,sessions=sessions) {}
                }
            }
        }
        val activeImage=ui.onNodeWithContentDescription("Tab fish,",substring=true).captureToImage()
        val active=activeImage.toPixelMap()
        val inactive=ui.onNodeWithContentDescription("Tab bash,",substring=true).captureToImage().toPixelMap()
        // Sample the compact pill halfway down its right side, clear of the rounded cap and icon.
        val compact=style==TabRailStyle.ICONS
        val x=(active.width*(if(compact) .86f else .82f)).toInt()
        val y=active.height/(if(compact) 2 else 6)
        val rowFill=active[x,y]
        val inactiveFill=inactive[x,y]
        if(android.os.Build.VERSION.SDK_INT>=33) {
            assertTrue("The glass center should keep the sidebar's color: $rowFill vs $inactiveFill",
                kotlin.math.abs(rowFill.red-inactiveFill.red)<.02f &&
                    kotlin.math.abs(rowFill.green-inactiveFill.green)<.02f &&
                    kotlin.math.abs(rowFill.blue-inactiveFill.blue)<.02f)
        } else {
            assertTrue("The active tab should have a visible highlight: $rowFill vs $inactiveFill",
                kotlin.math.abs(rowFill.red-inactiveFill.red)>.015f)
        }
        assertTrue("The row highlight should be neutral",kotlin.math.abs(rowFill.red-rowFill.blue)<.06f)

        val inset=with(ui.density) {1.dp.roundToPx()}
        val center=active.height/2
        val markerCenter=with(ui.density) {
            (when {
                grouped -> groupedSidebarMarkerInset+1.5.dp
                style==TabRailStyle.ICONS -> collapsedSidebarMarkerInset+1.5.dp
                else -> 8.dp
            }).roundToPx()
        }
        val shadeOffset=with(ui.density) {7.dp.roundToPx()}
        val top=active[markerCenter,center-shadeOffset]
        val bottom=active[markerCenter,center+shadeOffset]
        assertTrue("The accent marker should be lighter toward its top: $top to $bottom",top.red>bottom.red+.06f)

        val startingRim=active[inset,center]
        assertTrue("The active tab should have a neutral leading edge: $startingRim",
            kotlin.math.abs(startingRim.blue-startingRim.red)<.025f)
        val endingRim=active[active.width-inset,center]
        assertTrue("The active tab should have a neutral trailing edge: $endingRim",
            kotlin.math.abs(endingRim.blue-endingRim.red)<.025f)

        val leadingEdge=markerCenter-with(ui.density) {4.dp.roundToPx()}
        val nearMarker=markerCenter-with(ui.density) {2.5.dp.roundToPx()}
        val accent=(leadingEdge..nearMarker).maxOf {x->active[x,center].run {blue-red}}
        assertTrue("The glass beside the sharp marker should pick up a faint accent: $accent",accent in 0.035f..0.62f)
    }

    @Test fun collapsedInlineSidebarKeepsGlassAtRest() {
        ui.setContent {
            MaterialTheme(colorScheme=lightColorScheme(surface=Color.White,background=Color.Black)) {
                val haze=remember {HazeState()}
                Box(Modifier.size(220.dp,300.dp).testTag("Resting sidebar")) {
                    TerminalTabRail(emptyList(),"",true,{},{emptyList()},{0},TabBarPosition.LEFT,TabRailStyle.ICONS,
                        windowWidthDp=900,hazeState=haze) {}
                }
            }
        }
        val pixels=ui.onNodeWithTag("Resting sidebar").captureToImage().toPixelMap()
        val glass=pixels[pixels.width/8,pixels.height/4]
        assertTrue("The collapsed glass should show the dark backdrop through the white tint: $glass",
            glass.red in 0.25f..0.85f && kotlin.math.abs(glass.red-glass.blue)<.02f)
    }

    private fun swipeBehindSidebar(side: TabBarPosition,dark: Boolean=false) {
        val blocks=listOf(BlockItem("a","shell"),BlockItem("b","shell"))
        val screen=TerminalScreen(20,10,null,null,-1,0,emptyList())
        ui.setContent {
            val palette=if(dark) TerminalPalette.Dark.copy(background=Color(0xffff9d32).toArgb()) else TerminalPalette.Dark
            CompositionLocalProvider(LocalTerminalPalette provides palette) {
                MaterialTheme(colorScheme=if(dark) darkColorScheme(background=Color(0xff173c90)) else MaterialTheme.colorScheme) {
                    val backdrop=remember {PaneSwipeBackdrop(side)}
                    val haze=remember {HazeState()}
                    val rail: @Composable ()->Unit={
                        TerminalTabRail(emptyList(),"",true,{},{emptyList()},{0},side,TabRailStyle.ICONS,
                            swipeBackdrop=backdrop,hazeState=haze) {}
                    }
                    Row(Modifier.size(300.dp,400.dp).clipToBounds().testTag("swipe workspace")) {
                        if(side==TabBarPosition.LEFT) rail()
                        TerminalCarousel(blocks,"a","a",screen,{screen},emptyMap(),false,10f,
                            {},{},{_,_,_,_,_->},{},{},{_,_->},{},{},{terminal=it},
                            Modifier.weight(1f),squareCorners=true,hazeState=haze,swipeBackdrop=backdrop)
                        if(side==TabBarPosition.RIGHT) rail()
                    }
                }
            }
        }
        val workspace=ui.onNodeWithTag("swipe workspace")
        fun railPixel(outerEdge: Boolean=false): Color {
            val pixels=workspace.captureToImage().toPixelMap()
            val inset=if(outerEdge) 0 else pixels.width/12
            val x=if(side==TabBarPosition.LEFT) inset else pixels.width-1-inset
            return pixels[x,pixels.height/4]
        }
        val resting=railPixel()
        val width=ui.runOnIdle {terminal.width}
        val dx=width*.45f*if(side==TabBarPosition.LEFT) -1 else 1
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)}
        val moving=railPixel()
        if(dark) {
            assertTrue("The glass should pick up light from the moving terminal: $resting to $moving",
                moving.red>resting.red+.02f)
            assertTrue("The tint should remain dark and neutral: $moving",maxOf(moving.red,moving.green,moving.blue)<.35f &&
                kotlin.math.abs(moving.red-moving.green)<.05f)
            val outerEdge=railPixel(outerEdge=true)
            assertTrue("The screen edge should remain dark during the swipe: $outerEdge",outerEdge.red<resting.red+.04f)
        } else assertTrue("The rail should show the dark terminal behind its surface",resting.red-moving.red>.1f)
        ui.runOnIdle {
            assertEquals(width,terminal.width)
            terminal.onPaneDrag?.invoke(0f,false)
        }
        assertEquals(resting,railPixel())
    }

    private fun badge()=ui.onNodeWithContentDescription("Pane switch indicator")
    @Test fun badgeNeverDisappearsOrChangesPaneAcrossTheAnimationHandoff() {
        carousel()
        badge().assertDoesNotExist()
        ui.onNodeWithContentDescription("Pane switch layout").assertDoesNotExist()
        val dx=-terminal.width*.55f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)}
        ui.mainClock.advanceTimeByFrame()
        badge().assertExists().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"b"))
        ui.onNodeWithContentDescription("Pane switch layout").assertExists().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"b"))
        val map=ui.onNodeWithContentDescription("Pane switch layout").fetchSemanticsNode().boundsInRoot
        val caption=ui.onNodeWithText("codex").fetchSemanticsNode().boundsInRoot
        assertTrue("Caption must sit below the minimap",caption.top>=map.bottom)
        badge().captureToImage().asAndroidBitmap().let {bitmap->
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"pane-switch-badge-minimap.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)}
        // Sample every frame, including the frame where visualId changes.
        repeat(22) {
            ui.mainClock.advanceTimeByFrame()
            badge().assertExists().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"b"))
        }
        ui.mainClock.advanceTimeBy(1200)
        badge().assertDoesNotExist()
    }
    @Test fun cancelledSwipeDoesNotRestartTheBadgeAfterSettling() {
        carousel()
        val dx=-terminal.width*.14f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)}
        ui.mainClock.advanceTimeByFrame();badge().assertExists()
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)}
        ui.mainClock.advanceTimeBy(250)
        badge().assertDoesNotExist()
        ui.mainClock.advanceTimeBy(1200)
        badge().assertDoesNotExist()
    }
    private fun swipe(step: Int,expected: String) {
        val dx=terminal.width*.55f*if(step>0) -1f else 1f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)}
        ui.mainClock.advanceTimeByFrame()
        badge().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,expected))
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)}
        repeat(22) {ui.mainClock.advanceTimeByFrame();badge().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,expected))}
    }
    @Test fun firstAndLastPanesWrapWithoutReversingTheAnimationTarget() {
        carousel();swipe(-1,"c");swipe(1,"a")
        ui.runOnIdle {assertEquals(listOf("c","a"),selected)}
    }
    @Test fun twoPanesLoopInBothDirectionsWithoutDuplicateSelections() {
        carousel(count=2);swipe(-1,"b");swipe(-1,"a");swipe(1,"b");swipe(1,"a")
        ui.runOnIdle {assertEquals(listOf("b","a","b","a"),selected)}
    }
    @Test fun cancellingAtTheWrapBoundaryDoesNotSelectTheOppositePane() {
        carousel();val dx=terminal.width*.14f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)};ui.mainClock.advanceTimeByFrame()
        badge().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"c"))
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)};ui.mainClock.advanceTimeBy(1200)
        badge().assertDoesNotExist();ui.runOnIdle {assertTrue(selected.isEmpty())}
    }
    @Test fun singlePaneDoesNotNavigateToItself() {
        carousel(count=1);val dx=terminal.width*.55f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true);terminal.onPaneDragEnd?.invoke(dx,0f)}
        ui.mainClock.advanceTimeBy(500);badge().assertDoesNotExist();ui.runOnIdle {assertTrue(selected.isEmpty())}
        ui.onNodeWithContentDescription("Pane position indicator").assertDoesNotExist()
    }

    @Test fun oneFixedIndicatorAndProgramAnchorStayPutThroughoutASwipe() {
        carousel()
        val fixed=ui.onNodeWithContentDescription("Pane position indicator")
        val before=fixed.fetchSemanticsNode().boundsInRoot
        val dimensions=terminal.width to terminal.height
        ui.onAllNodesWithContentDescription("Pane position indicator").assertCountEquals(1)
        val next=-terminal.width*.4f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(next,true)};ui.mainClock.advanceTimeByFrame()
        assertEquals(before,fixed.fetchSemanticsNode().boundsInRoot)
        val program=badge().fetchSemanticsNode().boundsInRoot
        assertEquals(before.center.x,program.center.x,1f)
        assertTrue("Short labels should fit their content",program.width<terminal.width*.5f)
        ui.runOnIdle {terminal.onPaneDrag?.invoke(-next,true)};ui.mainClock.advanceTimeByFrame()
        val opposite=badge().fetchSemanticsNode().boundsInRoot
        assertEquals(program.center.x,opposite.center.x,1f)
        assertEquals(program.top,opposite.top,1f)
        assertEquals(program.bottom,opposite.bottom,1f)
        assertEquals(before,fixed.fetchSemanticsNode().boundsInRoot)
        assertEquals(dimensions,terminal.width to terminal.height)
        ui.onAllNodes(hasContentDescription("Switch pane",substring=true)).assertCountEquals(0)
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(-next,0f)}
        ui.mainClock.advanceTimeBy(300)
        ui.onAllNodesWithContentDescription("Pane position indicator").assertCountEquals(1)
        assertEquals(before,fixed.fetchSemanticsNode().boundsInRoot)
    }
    @Test fun theFixedIndicatorStillOpensPaneSelection() {
        carousel()
        ui.onNodeWithContentDescription("Pane position indicator").performClick()
        ui.runOnIdle {assertEquals(1,opened)}
    }
    @Test fun twoPaneIndicatorHasALocalTapTargetAndStillStartsASwipe() {
        carousel(count=2,indicatorStyle=PaneIndicatorStyle.PROGRAM_ICONS)
        val indicator=ui.onNodeWithContentDescription("Pane position indicator")
        val target=indicator.fetchSemanticsNode().boundsInRoot
        val paneWidth=terminal.width
        val carousel=ui.onNodeWithTag("Terminal carousel").fetchSemanticsNode().boundsInRoot
        assertEquals(with(ui.density) {6.dp.toPx()},carousel.bottom-target.bottom,1f)
        assertTrue("The tap target should stay close to the pill",target.width<paneWidth/3f)
        indicator.performTouchInput {click()}
        ui.runOnIdle {assertEquals(1,opened)}
        indicator.performTouchInput {
            swipe(center,center-Offset(paneWidth*.4f,0f))
        }
        ui.mainClock.advanceTimeBy(400)
        ui.runOnIdle {
            assertEquals(listOf("b"),selected)
            assertEquals(1,opened)
        }
    }

    @Test fun theProgramLabelDoesNotOverlapTheReturnToLatestButton() {
        carousel(history=true,indicatorStyle=PaneIndicatorStyle.PROGRAM_ICONS)
        val dx=-terminal.width*.4f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)}
        ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)}
        ui.mainClock.advanceTimeBy(250)
        val latestButton=ui.onNodeWithContentDescription("Scroll to latest")
            .assertHasClickAction().assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        val latest=latestButton.fetchSemanticsNode().boundsInRoot
        val indicator=ui.onNodeWithContentDescription("Pane position indicator").fetchSemanticsNode().boundsInRoot
        val latestGlassBottom=latest.bottom-with(ui.density) {6.dp.roundToPx()}
        assertEquals(indicator.bottom,latestGlassBottom,1f)
        assertFalse(latest.overlaps(indicator))
        val program=badge().fetchSemanticsNode().boundsInRoot
        assertFalse("$latest overlaps $program",latest.overlaps(program))
        latestButton.performClick()
        ui.runOnIdle {assertEquals(1,scrolledToLatest)}
    }

    @Test fun switchCaptionUsesTheTopBarTitleAndDirectoryOnSeparateLines() {
        carousel(titles=mapOf("b" to "Investigate sync"),directories=mapOf("b" to "~/Dev/rexling"))
        ui.runOnIdle {terminal.onPaneDrag?.invoke(-terminal.width*.4f,true)};ui.mainClock.advanceTimeByFrame()
        val map=ui.onNodeWithContentDescription("Pane switch layout").fetchSemanticsNode().boundsInRoot
        val title=ui.onNodeWithText("Investigate sync").fetchSemanticsNode().boundsInRoot
        val directory=ui.onNodeWithText("~/Dev/rexling").fetchSemanticsNode().boundsInRoot
        assertTrue(title.top>=map.bottom);assertTrue(directory.top>=title.bottom)
        assertEquals(title.left,directory.left,1f)
        badge().captureToImage().asAndroidBitmap().let {bitmap->
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"pane-switch-title-directory.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
    }

    @Test fun darkPaneSwitchCaptionUsesTheBrightForegroundForBothLines() {
        carousel(initial="b",titles=mapOf("b" to "Glass title"),directories=mapOf("b" to "/tmp/glass"),dark=true)
        ui.runOnIdle {terminal.onPaneDrag?.invoke(0f,true)}
        ui.mainClock.advanceTimeBy(120)
        for(label in listOf("Glass title","/tmp/glass")) {
            val layouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            ui.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) {get->
                assertTrue(get(layouts))
            }
            assertEquals(darkColorScheme().onSurface,layouts.single().layoutInput.style.color)
        }
    }

    @Test fun captionUsesZeroLetterSpacingAndBlursTheAndroidTerminalBehindIt() {
        carousel(initial="b",titles=mapOf("b" to "Glass title"),directories=mapOf("b" to "/tmp/glass"),colored=true,glassLevel=55)
        ui.runOnIdle {terminal.onPaneDrag?.invoke(0f,true)};ui.mainClock.advanceTimeBy(120)
        var text: androidx.compose.ui.text.TextLayoutResult?=null
        ui.onNodeWithText("Glass title").performSemanticsAction(SemanticsActions.GetTextLayoutResult) {get->
            val results=mutableListOf<androidx.compose.ui.text.TextLayoutResult>();get(results);text=results.single()
        }
        assertEquals(0.sp,text!!.layoutInput.style.letterSpacing)
        assertEquals(13.sp,text!!.layoutInput.style.fontSize)
        val image=ui.onNodeWithContentDescription("Pane switch caption").captureToImage()
        val pixels=image.toPixelMap()
        val density=InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val y=(2*density).toInt();val x=image.width/2
        val color=pixels[x,y]
        assertTrue("Frost should sample the red/blue terminal rather than draw an opaque surface: $color",minOf(color.red,color.blue)>color.green+.07f)
        val left=pixels[(x-8*density).toInt(),y];val right=pixels[(x+8*density).toInt(),y]
        assertTrue("Terminal stripes should be blurred",kotlin.math.abs(left.red-right.red)<.20f)
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"pane-frosted-caption.png").outputStream().use {image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)}
    }

    @Test fun theProgramIndicatorHighlightsOnlyTheActiveGlassSegment() {
        var selected by mutableIntStateOf(0)
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            val haze=remember {HazeState()}
            val background=Color(0xff141414)
            val backdrop=rememberPaneControlBackdrop(true,background)
            Box(Modifier.size(240.dp,100.dp)) {
                Box(Modifier.fillMaxSize().hazeSource(haze)
                    .then(if(backdrop!=null) Modifier.layerBackdrop(backdrop) else Modifier).background(background))
                ProgramPanePositionIndicator(selected,listOf(BlockItem("a","shell"),BlockItem("b","shell")),
                    emptyMap(),haze,Modifier.testTag("Program indicator"),backdrop=backdrop,offset={0f})
            }
        }}
        fun segments(): Pair<Color,Color> {
            val pixels=ui.onNodeWithTag("Program indicator").captureToImage().toPixelMap()
            val inset=with(ui.density) {7.dp.roundToPx()}
            val pitch=with(ui.density) {26.dp.roundToPx()}
            val y=pixels.height/2
            return pixels[inset,y] to pixels[inset+pitch,y]
        }
        val (activeLeft,idleRight)=segments()
        assertTrue("Only the left segment should be lit: $activeLeft and $idleRight",activeLeft.red>idleRight.red+.07f)
        ui.runOnIdle {selected=1}
        val (idleLeft,activeRight)=segments()
        assertTrue("Only the right segment should be lit: $idleLeft and $activeRight",activeRight.red>idleLeft.red+.07f)
    }

    @Test @SdkSuppress(minSdkVersion=33)
    fun bothPaneControlsFollowTheGlassFrostLevel() {
        val level=mutableIntStateOf(0)
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            CompositionLocalProvider(LocalOverlayGlassLevel provides level.intValue) {
                val haze=remember {HazeState()}
                val background=Color(0xff2858b0)
                val backdrop=rememberPaneControlBackdrop(true,background)
                Box(Modifier.size(240.dp,100.dp)) {
                    Box(Modifier.fillMaxSize().captureHaze(haze)
                        .then(if(backdrop!=null) Modifier.layerBackdrop(backdrop) else Modifier).background(background))
                    ProgramPanePositionIndicator(0,listOf(BlockItem("a","shell"),BlockItem("b","shell")),
                        emptyMap(),haze,Modifier.align(Alignment.BottomCenter).testTag("Program indicator"),
                        backdrop=backdrop,offset={0f})
                    ScrollToLatestButton(haze,Modifier.align(Alignment.BottomEnd),backdrop=backdrop,onClick={})
                }
            }
        }}
        fun samples(): List<Color> {
            val indicator=ui.onNodeWithTag("Program indicator").captureToImage().toPixelMap()
            val latest=ui.onNodeWithContentDescription("Scroll to latest").captureToImage().toPixelMap()
            val indicatorInset=with(ui.density) {7.dp.roundToPx()}
            val buttonInset=with(ui.density) {11.dp.roundToPx()}
            return listOf(indicator[indicator.width-indicatorInset,indicator.height/2],
                latest[latest.width/2+buttonInset,latest.height/2])
        }
        val clear=samples()
        ui.runOnIdle {level.intValue=50}
        val middle=samples()
        ui.runOnIdle {level.intValue=100}
        val frosted=samples()
        for(index in clear.indices) {
            assertTrue("Clear glass should preserve the blue terminal backdrop: ${clear[index]}",
                clear[index].blue-clear[index].red>.46f)
            assertTrue("The middle setting should tint more than Clear",middle[index].red>clear[index].red+.10f)
            assertTrue("The maximum should tint more than the middle",frosted[index].red>middle[index].red+.10f)
        }
    }

    @Test @SdkSuppress(minSdkVersion=33)
    fun clearLatestButtonBendsTheBackdropAtItsEdge() {
        val backdropInk=Color(0xff102030)
        val stripeInk=Color(0xff08ffff)
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            CompositionLocalProvider(LocalOverlayGlassLevel provides 0) {
                val haze=remember {HazeState()}
                val backdrop=checkNotNull(rememberPaneControlBackdrop(true,backdropInk))
                Box(Modifier.size(160.dp,100.dp).testTag("Refraction sample")) {
                    androidx.compose.foundation.Canvas(Modifier.matchParentSize().layerBackdrop(backdrop)) {
                        drawRect(backdropInk)
                        val top=35.dp.toPx()
                        drawRect(stripeInk,topLeft=Offset(0f,top),size=Size(size.width,4.dp.toPx()))
                    }
                    ScrollToLatestButton(haze,Modifier.align(Alignment.TopCenter).padding(top=20.dp),
                        backdrop=backdrop,onClick={})
                }
            }
        }}
        val sample=ui.onNodeWithTag("Refraction sample").captureToImage().toPixelMap()
        val y=with(ui.density) {30.dp.roundToPx()}
        val outside=sample[1,y]
        val rim=sample[sample.width/2,y]
        assertTrue("The rim should bend the cyan stripe above its source: $outside to $rim",
            outside.green<.2f && rim.green>.45f && rim.blue>rim.red+.25f)
    }

    @Test fun glassEffectsOffUseSolidSurfacesOverTheTerminal() {
        val enabled=mutableStateOf(false)
        val backdrop=mutableStateOf(Color.Magenta)
        ui.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGlassEffects provides enabled.value) {
                    val haze=remember {HazeState()}
                    Box(Modifier.size(180.dp,120.dp).testTag("Glass test surface")) {
                        Box(Modifier.fillMaxSize().hazeSource(haze).background(backdrop.value))
                        Row(Modifier.align(Alignment.Center)) {
                            Box(Modifier.size(60.dp).paneFrost(haze,androidx.compose.foundation.shape.CircleShape))
                            Box(Modifier.size(60.dp).paneIndicatorGlass(haze,androidx.compose.foundation.shape.CircleShape))
                        }
                    }
                }
            }
        }
        fun colors(): List<Color> {
            val pixels=ui.onNodeWithTag("Glass test surface").captureToImage().toPixelMap()
            return listOf(pixels[pixels.width/3,pixels.height/2],pixels[pixels.width*2/3,pixels.height/2])
        }
        val solid=colors()
        ui.runOnIdle {backdrop.value=Color.Green}
        assertEquals(solid,colors())
        ui.runOnIdle {enabled.value=true}
        val frosted=colors()
        assertTrue(frosted.zip(solid).all {(live,flat)->live.green-live.red>flat.green-flat.red+.08f})
    }

    @Test fun singlePaneCornerPillShowsSplitFloatDockAndCloseInOneRow() {
        var floating by mutableStateOf(false)
        val actions=mutableListOf<String>()
        ui.setContent {MaterialTheme {
            val haze=remember {HazeState()}
            Box(Modifier.size(320.dp,380.dp).testTag("Pane toolbar host")) {
                Box(Modifier.fillMaxSize().hazeSource(haze).background(Color.Magenta))
                PaneCornerActions(Modifier.align(Alignment.TopEnd),enabled=true,hazeState=haze,
                    onSplit={actions+=it.label},onFloat=if(!floating) ({actions+="float";floating=true}) else null,
                    onDock=if(floating) ({actions+="dock";floating=false}) else null,onClose={actions+="close"})
            }
        }}
        ui.onNodeWithContentDescription("More pane actions").assertDoesNotExist()
        ui.onNodeWithContentDescription("Zoom pane").assertDoesNotExist()
        ui.onNodeWithContentDescription("Dock pane").assertDoesNotExist()
        ui.onNodeWithContentDescription("Manage panes").assertDoesNotExist()
        val buttons=listOf(PaneSplit.RIGHT.label,PaneSplit.BELOW.label,"Float pane","Close pane")
            .map {ui.onNodeWithContentDescription(it).assertIsDisplayed()}
        val bounds=buttons.map {it.fetchSemanticsNode().boundsInRoot}
        val host=ui.onNodeWithTag("Pane toolbar host")
        val origin=host.fetchSemanticsNode().boundsInRoot.topLeft
        val first=bounds.first()
        val point=Offset(first.left+first.width*.18f,first.center.y)-origin
        val tint=host.captureToImage().toPixelMap()[point.x.toInt(),point.y.toInt()]
        assertTrue("The toolbar must sample the magenta terminal behind it: $tint",
            minOf(tint.red,tint.blue)>tint.green+.10f)
        for((left,right) in bounds.zipWithNext()) {
            assertEquals(left.center.y,right.center.y,.5f)
            assertTrue(left.right<=right.left)
        }
        ui.onNodeWithTag("Pane close glass").assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp)
        val (lastAction,close)=bounds.takeLast(2)
        assertTrue("Close should have its own segment",close.left-lastAction.right>=with(ui.density) {11.dp.toPx()})
        val gap=Offset((lastAction.right+close.left)/2,lastAction.center.y)-origin
        val background=host.captureToImage().toPixelMap()[gap.x.toInt(),gap.y.toInt()]
        assertEquals("The gap should show the terminal behind the toolbar",Color.Magenta,background)
        buttons.take(3).forEach {it.performClick()}
        ui.onNodeWithContentDescription("Float pane").assertDoesNotExist()
        ui.onNodeWithContentDescription("Dock pane").performClick()
        buttons.last().performClick()
        ui.runOnIdle {assertEquals(listOf(PaneSplit.RIGHT.label,PaneSplit.BELOW.label,"float","dock","close"),actions)}
    }

    @Test fun paneToolbarOffersZoomInlineAndFromOverflowWithoutManagePanes() {
        var narrow by mutableStateOf(false)
        var zooms=0
        ui.setContent {MaterialTheme {
            Box(Modifier.size(320.dp,160.dp)) {
                PaneCornerActions(Modifier.align(Alignment.TopEnd),paneWidth=if(narrow) 142.dp else 320.dp,
                    enabled=true,onSplit={},onZoom={zooms++},onClose={})
            }
        }}
        val manage=ui.onNodeWithContentDescription("Manage panes")
        val split=ui.onNodeWithContentDescription(PaneSplit.BELOW.label)
        split.assertIsDisplayed()
        manage.assertDoesNotExist()
        ui.onNodeWithContentDescription("Zoom pane").assertIsDisplayed().performClick()
        ui.runOnIdle {assertEquals(1,zooms);narrow=true}
        manage.assertDoesNotExist()
        ui.onNodeWithContentDescription("More pane actions").performClick()
        ui.onNodeWithText("Manage panes").assertDoesNotExist()
        ui.onNodeWithText("Zoom pane").assertIsDisplayed().performClick()
        ui.runOnIdle {assertEquals(2,zooms)}
    }

    @Test fun flushSideTabsKeepTheIconStackAndFooterActionsVisible() {
        val windows=listOf(
            WindowItem("tab","PDF preview",listOf(BlockItem("a","shell"),BlockItem("b","shell"))),
            WindowItem("other","Other work",listOf(BlockItem("c","shell"))),
            WindowItem("progress","Reported progress",listOf(BlockItem("d","shell"))),
        )
        val programs=listOf(ProgramIdentity.resolve(listOf("codex")),ProgramIdentity.resolve(listOf("fish")))
        val actions=mutableListOf<String>()
        val unread=mutableIntStateOf(0)
        var keyboardVisible by mutableStateOf(false)
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            var style by remember {mutableStateOf(TabRailStyle.TITLES)}
            Row(Modifier.size(440.dp,380.dp).background(MaterialTheme.colorScheme.background).testTag("Side tabs fixture")) {
                TerminalTabRail(windows,"tab",true,{actions+=it},{programs},{0},TabBarPosition.LEFT,style,
                    paneWorking={true},paneProgress={if(it.id=="progress") TerminalProgress("indeterminate",null) else null},
                    tabAttention={if(it.id=="tab") unread.intValue else 0},onStyle={style=it},animateWorking=false,onNewTab={actions+="new tab"}) {
                    TerminalActions(true,true,{actions+="activity"},{actions+="switcher"},attentionCount=1,
                        vertical=style==TabRailStyle.ICONS,showSwitcher=false) {
                        TerminalKeyboardButton(true,true,keyboardVisible) {actions+="keyboard"}
                    }
                }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
            }
        }}
        ui.onNodeWithContentDescription("Tab PDF preview, Codex, working").assertIsDisplayed()
        ui.onNodeWithTag("Tab unread dot tab",useUnmergedTree=true).assertDoesNotExist()
        ui.onNodeWithTag("Tab working dot tab",useUnmergedTree=true).assertDoesNotExist()
        ui.runOnIdle {unread.intValue=1}
        fun check(width: androidx.compose.ui.unit.Dp,mode: String) {
            val rail=ui.onNodeWithContentDescription("Tabs").assertWidthIsEqualTo(width)
            val fixture=ui.onNodeWithTag("Side tabs fixture")
            assertEquals(fixture.fetchSemanticsNode().boundsInRoot.left,rail.fetchSemanticsNode().boundsInRoot.left,1f)
            val tab=ui.onNodeWithContentDescription("Tab PDF preview, Codex",substring=true).assertIsDisplayed().assertIsSelected()
            val newTab=ui.onNodeWithContentDescription("New tab").assertIsDisplayed()
            val tabBounds=tab.fetchSemanticsNode().boundsInRoot
            val addBounds=newTab.fetchSemanticsNode().boundsInRoot
            val railNode=rail.fetchSemanticsNode()
            val railBounds=railNode.boundsInRoot
            val railDensity=railNode.layoutInfo.density
            assertTrue(addBounds.bottom<=tabBounds.top)
            val lastTab=ui.onNodeWithContentDescription("Tab Reported progress,",substring=true)
            assertTrue(railBounds.bottom-lastTab.fetchSemanticsNode().boundsInRoot.bottom<=with(railDensity) {4.dp.toPx()})
            if(mode=="titles") {
                val collapse=ui.onNodeWithContentDescription("Show icons only").fetchSemanticsNode().boundsInRoot
                val keyboard=ui.onNodeWithContentDescription("Show keyboard").fetchSemanticsNode().boundsInRoot
                val activity=ui.onNodeWithContentDescription("Activity").fetchSemanticsNode().boundsInRoot
                ui.onNodeWithContentDescription("Open sidebar").assertDoesNotExist()
                assertTrue(keyboard.right<=activity.left)
                assertEquals(railBounds.left+with(railDensity) {26.dp.toPx()},collapse.center.x,1f)
                assertTrue(collapse.right<=keyboard.left)
                assertEquals(collapse.center.y,keyboard.center.y,1f)
                assertEquals(keyboard.center.y,activity.center.y,1f)
                val activitySurface=ui.onNodeWithTag("Activity button surface",useUnmergedTree=true)
                    .assertWidthIsEqualTo(activityButtonDiameter).fetchSemanticsNode().boundsInRoot
                assertEquals(with(railDensity) {6.dp.toPx()},railBounds.right-activitySurface.right,1f)
            }
            newTab.performClick()
            val pixels=tab.captureToImage().toPixelMap()
            val markerX=with(railDensity) {(if(mode=="titles") 8.dp else collapsedSidebarMarkerInset+1.5.dp).toPx()}.toInt()
            val rowCenter=pixels.height/2
            assertNotEquals("The selected tab should have an inset marker",pixels[1,rowCenter],pixels[markerX,rowCenter])
            val edgeBase=pixels[1,pixels.height-3]
            fun distanceFromEdge(color: Color)=maxOf(kotlin.math.abs(color.red-edgeBase.red),
                kotlin.math.abs(color.green-edgeBase.green),kotlin.math.abs(color.blue-edgeBase.blue))
            assertTrue("The glass rim should be subtler than the tab marker",
                distanceFromEdge(pixels[1,rowCenter])<distanceFromEdge(pixels[markerX,rowCenter])/2f)
            for(title in listOf("Other work","Reported progress")) {
                val inactive=ui.onNodeWithContentDescription("Tab $title,",substring=true).captureToImage().toPixelMap()
                assertEquals("Only the active tab should have a marker",inactive[1,rowCenter],inactive[markerX,rowCenter])
            }
            val dot=ui.onNodeWithTag("Tab unread dot tab",useUnmergedTree=true).assertIsDisplayed()
                .assertWidthIsEqualTo(10.dp).fetchSemanticsNode().boundsInRoot
            val icon=ui.onNodeWithTag("Tab program icon tab",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val frontTileCenter=icon.topLeft+with(railDensity) {Offset(16.5.dp.toPx(),12.5.dp.toPx())}
            val eye=ui.onNodeWithContentDescription("Activity").fetchSemanticsNode().boundsInRoot
            val eyeDot=ui.onNodeWithTag("Activity unread dot",useUnmergedTree=true).assertWidthIsEqualTo(10.dp)
            val eyeDotCenter=eyeDot.fetchSemanticsNode().boundsInRoot.center
            assertEquals(with(railDensity) {7.dp.toPx()},eyeDotCenter.x-eye.center.x,1f)
            assertEquals(with(railDensity) {(-5.5).dp.toPx()},eyeDotCenter.y-eye.center.y,1f)
            assertEquals(eyeDotCenter.x-eye.center.x,dot.center.x-frontTileCenter.x,2f)
            assertEquals(with(railDensity) {(-7.5).dp.toPx()},dot.center.y-frontTileCenter.y,2f)
            val eyePixels=eyeDot.captureToImage().toPixelMap()
            assertNotEquals("The eye dot should have a contrasting outline",
                eyePixels[1,eyePixels.height/2],eyePixels[eyePixels.width/2,eyePixels.height/2])
            listOf("Show keyboard","Activity").forEach {description->
                ui.onNodeWithContentDescription(description).assertIsDisplayed().assertWidthIsEqualTo(36.dp).performClick()
            }
            val bitmap=fixture.captureToImage().asAndroidBitmap()
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"side-tabs-$mode.png")
                .outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
        fun tabIconInset(): Float {
            val row=ui.onNodeWithContentDescription("Tab PDF preview, Codex",substring=true).fetchSemanticsNode().boundsInRoot
            val icon=ui.onNodeWithTag("Tab program icon tab",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            return icon.left-row.left
        }
        check(172.dp,"titles")
        ui.onNodeWithContentDescription("Tabs").performTouchInput {swipeLeft()}
        ui.onNodeWithContentDescription("Show icons only").assertIsDisplayed()
        val expandedIconInset=tabIconInset()
        val collapse=ui.onNodeWithContentDescription("Show icons only")
        val expandedToggle=collapse.fetchSemanticsNode().boundsInRoot
        collapse.performClick()
        check(52.dp,"icons")
        assertEquals("The tab icon should keep the same distance from the marker",
            expandedIconInset,tabIconInset(),.5f)
        val expand=ui.onNodeWithContentDescription("Show tab titles")
        val collapsedToggle=expand.fetchSemanticsNode().boundsInRoot
        assertEquals(expandedToggle,collapsedToggle)
        val collapsedRail=ui.onNodeWithContentDescription("Tabs").fetchSemanticsNode().boundsInRoot
        assertEquals(collapsedRail.center.x,collapsedToggle.center.x,1f)
        val activity=ui.onNodeWithContentDescription("Activity").fetchSemanticsNode().boundsInRoot
        val keyboard=ui.onNodeWithContentDescription("Show keyboard").fetchSemanticsNode().boundsInRoot
        assertTrue(activity.bottom<=keyboard.top && keyboard.bottom<=collapsedToggle.top)
        assertEquals(keyboard.center.x,collapsedToggle.center.x,1f)
        ui.runOnIdle {keyboardVisible=true}
        val hideKeyboard=ui.onNodeWithContentDescription("Hide keyboard").assertIsDisplayed()
        assertEquals(keyboard,hideKeyboard.fetchSemanticsNode().boundsInRoot)
        ui.runOnIdle {keyboardVisible=false}
        expand.performClick()
        assertEquals(expandedToggle,collapse.fetchSemanticsNode().boundsInRoot)
        ui.runOnIdle {assertEquals(List(2) {listOf("new tab","keyboard","activity")}.flatten(),actions)}
    }

    @Test fun sidebarNewTabButtonMovesWithTheTabsWhenTheKeyboardCloses() {
        var height by mutableStateOf(240.dp)
        var count by mutableIntStateOf(2)
        var created=0
        ui.setContent {MaterialTheme {
            Box(Modifier.size(320.dp,height)) {
                TerminalTabRail(List(count) {WindowItem("tab-$it","Shell $it",listOf(BlockItem("pane-$it","shell")))},
                    "tab-0",true,{}, {listOf(ProgramIdentity.resolve(listOf("fish")))},{0},TabBarPosition.LEFT,TabRailStyle.ICONS,
                    onNewTab={created++}) {}
            }
        }}
        val newTab=ui.onNodeWithContentDescription("New tab")
        val firstTab=ui.onNodeWithContentDescription("Tab Shell 0,",substring=true)
        fun top(node: SemanticsNodeInteraction)=node.fetchSemanticsNode().boundsInRoot.top
        val initialTab=top(firstTab)
        val initialButton=top(newTab)
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {height=380.dp}
        ui.mainClock.advanceTimeBy(64)
        val movingTab=top(firstTab)
        val movingButton=top(newTab)
        ui.mainClock.advanceTimeBy(1000)
        assertTrue("The tab should animate toward its new position",movingTab>initialTab && movingTab<top(firstTab))
        assertEquals(movingTab-initialTab,movingButton-initialButton,1f)
        ui.mainClock.autoAdvance=true
        ui.runOnIdle {count=12}
        ui.onNodeWithContentDescription("Tabs").performScrollToIndex(12)
        ui.onNodeWithContentDescription("Tab Shell 11,",substring=true).assertIsDisplayed()
        newTab.assertIsDisplayed().performClick()
        ui.runOnIdle {assertEquals(1,created)}
    }

    @Test fun sidebarSessionLongPressRenamesTheSessionOnItsOwnHost() {
        val local=ServerProfile("mac","MacBook","https://mac.example",ServerIcon.MACBOOK)
        val remote=ServerProfile("remote","Shipyard","https://remote.example",ServerIcon.CLOUD)
        val current=SessionTarget(local,SessionItem("shared","Local session"))
        val other=SessionTarget(remote,SessionItem("shared","Remote session"))
        var renaming by mutableStateOf<SessionTarget?>(null)
        var saved: Pair<SessionTarget,String>?=null
        val selections=mutableListOf<String>()
        ui.setContent {MaterialTheme {
            Box(Modifier.size(360.dp,480.dp)) {
                TerminalTabRail(emptyList(),"",true,{}, {emptyList()},{0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                    sessions=TabRailSessions(listOf(current,other),current.key,{selections.add(it)},
                        SessionTreeActions({}, {_,_->},renameSession={renaming=it}))) {}
                renaming?.let {target->
                    SessionRenameSheet(target,true,onSave={saved=target to it;renaming=null},
                        onDismiss={renaming=null},hazeState=null)
                }
            }
        }}
        ui.onNodeWithContentDescription("Rename session").assertDoesNotExist()
        ui.onNodeWithText("Remote session").performTouchInput { longClick() }
        ui.onNodeWithContentDescription("Rename session").performClick()
        ui.onNodeWithText("Rename session").assertIsDisplayed()
        ui.onNode(hasSetTextAction() and hasText("Remote session")).performTextReplacement("Builds")
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {
            assertEquals(other to "Builds",saved)
            assertTrue(selections.isEmpty())
        }
    }

    @Test fun sidebarSessionSwipeConfirmsBeforeClosingTheSessionOnItsOwnHost() {
        val local=ServerProfile("mac","MacBook","https://mac.example",ServerIcon.MACBOOK)
        val remote=ServerProfile("remote","Shipyard","https://remote.example",ServerIcon.CLOUD)
        val current=SessionTarget(local,SessionItem("shared","Local session"))
        val other=SessionTarget(remote,SessionItem("shared","Remote session"))
        var confirming by mutableStateOf<SessionTarget?>(null)
        val closed=mutableListOf<SessionTarget>()
        ui.setContent {MaterialTheme {
            Box(Modifier.size(360.dp,480.dp)) {
                TerminalTabRail(emptyList(),"",true,{}, {emptyList()},{0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                    sessions=TabRailSessions(listOf(current,other),current.key,{},
                        SessionTreeActions({}, {_,_->},renameSession={},closeSession={confirming=it}))) {}
                confirming?.let {target->
                    SessionCloseSheet(target,enabled=true,hazeState=null,onCancel={confirming=null},
                        onConfirm={closed.add(target);confirming=null})
                }
            }
        }}
        fun revealClose() {
            ui.onNodeWithText("Remote session").swipeForSwitcherActions()
            ui.onNodeWithContentDescription("Close session").performClick()
            ui.onNodeWithText("Close session?").assertIsDisplayed()
            ui.onNodeWithText("All tabs and panes in this session on Shipyard",substring=true).assertIsDisplayed()
        }
        revealClose()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {assertTrue(closed.isEmpty())}
        revealClose()
        ui.onNodeWithText("Close session").performClick()
        ui.runOnIdle {assertEquals(listOf(other),closed)}
    }

    @Test fun sidebarCreatesSessionsOnTheChosenHostWithoutAHostManagementButton() {
        val host = ServerProfile("mac", "MacBook", "https://mac.example", ServerIcon.MACBOOK)
        val target = SessionTarget(host, SessionItem("s", "Work"))
        val remote = ServerProfile("remote", "Shipyard", "https://shipyard.example", ServerIcon.CLOUD)
        val other = SessionTarget(remote, SessionItem("r", "ShipPDF"))
        val newSessions = mutableListOf<ServerProfile>()
        ui.setContent { MaterialTheme {
            Box(Modifier.size(360.dp, 480.dp)) {
                TerminalTabRail(emptyList(), "", true, {}, { emptyList() }, { 0 }, TabBarPosition.LEFT, TabRailStyle.TITLES,
                    sessions = TabRailSessions(listOf(target, other), target.key, {},
                        SessionTreeActions({}, { _, _ -> }, newTab = {}, newSession = { newSessions.add(it) }))) {}
            }
        } }
        val newSession = ui.onNodeWithContentDescription("New session on Shipyard").assertIsDisplayed()
        val newTab = ui.onNodeWithContentDescription("New tab in ShipPDF").assertIsDisplayed()
        newSession.assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp)
        newTab.assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp)
        val sessionCenter = newSession.fetchSemanticsNode().boundsInRoot.center
        val tabCenter = newTab.fetchSemanticsNode().boundsInRoot.center
        val chevron = ui.onNodeWithContentDescription("Collapse tabs for ShipPDF").fetchSemanticsNode().boundsInRoot
        val sessionName = ui.onNodeWithText("ShipPDF").fetchSemanticsNode().boundsInRoot
        val hostName = ui.onNodeWithText("Shipyard").fetchSemanticsNode().boundsInRoot
        assertTrue(chevron.right <= sessionName.left)
        assertTrue(sessionName.right <= newTab.fetchSemanticsNode().boundsInRoot.left)
        assertEquals(hostName.left, sessionName.left, 1f)
        assertEquals(sessionCenter.x, tabCenter.x, 1f)
        assertEquals(hostName.center.y, sessionCenter.y, 1f)
        assertEquals(sessionName.center.y, tabCenter.y, 1f)
        newSession.performClick()
        ui.runOnIdle { assertEquals(listOf(remote), newSessions) }
        ui.onNodeWithContentDescription("Remote hosts").assertDoesNotExist()
        ui.onNodeWithContentDescription("Filter hosts").assertIsDisplayed()
        ui.onNodeWithText("Search").assertIsDisplayed()
    }

    @Test fun collapsedTabMenuOpensOnTheTerminalSideOfEitherRail() {
        var side by mutableStateOf(TabBarPosition.LEFT)
        val moves=mutableListOf<Pair<String,String?>>()
        ui.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(if(side==TabBarPosition.LEFT) Alignment.CenterStart else Alignment.CenterEnd)) {
                        TerminalTabRail(listOf("Alpha","Beta").map {WindowItem(it,it,emptyList())},
                            "Beta",true,{}, {listOf(ProgramIdentity.Terminal)}, {0},side,TabRailStyle.ICONS,
                            onMove={id,before->moves+=id to before;true}) {}
                    }
                }
            }
        }
        for(railSide in listOf(TabBarPosition.LEFT,TabBarPosition.RIGHT)) {
            ui.runOnIdle {side=railSide}
            val tab=ui.onNodeWithContentDescription("Tab Beta,",substring=true)
            tab.performTouchInput {longClick()}
            val anchor=tab.fetchSemanticsNode().layoutInfo.coordinates
            val menu=ui.onNodeWithTag("Sidebar tab menu").fetchSemanticsNode().layoutInfo.coordinates
            val anchorLeft=anchor.positionOnScreen().x
            val menuLeft=menu.positionOnScreen().x
            if(railSide==TabBarPosition.LEFT) assertTrue(menuLeft>=anchorLeft+anchor.size.width)
            else assertTrue(menuLeft+menu.size.width<=anchorLeft)
            ui.onNodeWithText("Move down").assertIsNotEnabled()
            ui.onNodeWithText("Move up").performClick()
            ui.onNodeWithTag("Sidebar tab menu").assertDoesNotExist()
        }
        ui.runOnIdle {assertEquals(listOf("Beta" to "Alpha","Beta" to "Alpha"),moves)}
    }

    @Test fun heldSidebarTabMovesOnlyWithinItsOwnSession() {
        val local=ServerProfile("mac","MacBook","https://mac.example",ServerIcon.MACBOOK)
        val remote=ServerProfile("remote","Shipyard","https://remote.example",ServerIcon.CLOUD)
        val current=SessionTarget(local,SessionItem("s","Local session"))
        var localOrder by mutableStateOf(listOf("Alpha","Beta"))
        var remoteOrder by mutableStateOf(listOf("Gamma","Delta"))
        val moves=mutableListOf<Triple<String,String,String?>>()
        val opens=mutableListOf<String>()
        ui.setContent {MaterialTheme {
            val other=SessionTarget(remote,SessionItem("s","Remote session"),
                tabItems=remoteOrder.map {SessionTab(it,it,"pane-$it")})
            Box(Modifier.size(360.dp,480.dp)) {
                TerminalTabRail(localOrder.map {WindowItem(it,it,emptyList())},"Alpha",true,{opens+=it},
                    {listOf(ProgramIdentity.Terminal)},{0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                    onMove={id,before->
                        moves+=Triple(current.key,id,before)
                        localOrder=moveTabBefore(localOrder,id,before)!!
                        true
                    },
                    sessions=TabRailSessions(listOf(current,other),current.key,{},
                        SessionTreeActions({}, {_,tab->opens+=tab.id},moveTab={target,before->
                            moves+=Triple(target.session.key,target.tab.id,before)
                            remoteOrder=moveTabBefore(remoteOrder,target.tab.id,before)!!
                            true
                        }))) {}
            }
        }}
        fun drag(from: String,to: String,offset: Float) {
            val rail=ui.onNodeWithContentDescription("Sessions and tabs")
            val start=ui.onNodeWithText(from).fetchSemanticsNode().boundsInRoot.center
            val finish=ui.onNodeWithText(to).fetchSemanticsNode().boundsInRoot.center
            val origin=rail.fetchSemanticsNode().boundsInRoot.topLeft
            ui.mainClock.autoAdvance=false
            rail.performTouchInput {down(start-origin)}
            ui.mainClock.advanceTimeBy(700);ui.waitForIdle()
            rail.performTouchInput {moveTo(finish-origin+Offset(0f,offset),200)}
            ui.mainClock.advanceTimeBy(100);ui.waitForIdle()
            rail.performTouchInput {up()}
            ui.mainClock.advanceTimeBy(500)
            ui.mainClock.autoAdvance=true
        }
        drag("Alpha","Beta",10f)
        drag("Delta","Gamma",-10f)
        drag("Delta","Alpha",-10f)
        ui.runOnIdle {
            assertEquals(listOf("Beta","Alpha"),localOrder)
            assertEquals(listOf("Delta","Gamma"),remoteOrder)
            assertEquals(listOf(Triple(current.key,"Alpha",null),Triple(sessionKey(remote.id,"s"),"Delta","Gamma")),moves)
            assertTrue(opens.isEmpty())
        }
    }

    @Test fun expandedSidebarGroupsTabsAcrossWindowWidths() {
        val mac=ServerProfile("mac","MacBook","https://mac.example",ServerIcon.MACBOOK)
        val remote=ServerProfile("remote","Shipyard","https://remote.example",ServerIcon.CLOUD)
        val localSession=SessionTarget(mac,SessionItem("shared-id","Local work"),
            tabItems=listOf(SessionTab("tab","Shell workspace","local-pane",blocks=listOf("local-pane"))))
        val offline=ServerProfile("offline","Spare host","https://offline.example",ServerIcon.CLOUD)
        val remoteTab=SessionTab("remote-tab","Terminal 2","remote-pane",
            program=ProgramIdentity.resolve(listOf("python")),title="Remote build",directory="~/tools",blocks=listOf("remote-pane"))
        val remoteSession=SessionTarget(remote,SessionItem("shared-id","Remote work"),tabItems=listOf(remoteTab))
        var windowWidth by mutableIntStateOf(800)
        var currentHost by mutableStateOf(mac.id)
        val loaded=mutableListOf<String>()
        val opened=mutableListOf<Pair<String,String>>()
        val added=mutableListOf<String>()
        var panesOpened=0
        val swiped=mutableListOf<Pair<String,String>>()
        ui.setContent {MaterialTheme {
            var style by remember {mutableStateOf(TabRailStyle.TITLES)}
            val navigation=rememberSidebarNavigationState()
            Row(Modifier.size(360.dp,480.dp)) {
                key(currentHost) {TerminalTabRail(listOf(WindowItem("tab","Shell workspace",emptyList())),"tab",true,{},
                    {listOf(ProgramIdentity.resolve(listOf("fish")))},{0},TabBarPosition.LEFT,style,onStyle={style=it},
                    onNewTab={},windowWidthDp=windowWidth,wideWidth=224,animateWorking=false,onSwitchWorkspace={},
                    onOpenPanes=if(style==TabRailStyle.TITLES) ({panesOpened++}) else null,
                    sessions=TabRailSessions(listOf(localSession,remoteSession),localSession.key,{},
                        SessionTreeActions({loaded+=it.key},{session,tab->opened+=session.key to tab.id},
                            newTab={added+=it.key},tabActions={target->listOf(
                                SwitcherRowAction("Rename tab",ChromeIcon.EDIT) {swiped+=target.session.key to "rename"},
                                SwitcherRowAction("Close tab",ChromeIcon.CLOSE,destructive=true) {swiped+=target.session.key to "close"},
                            )}),
                        activity=mapOf(remote to mapOf((remoteSession.session.id to remoteTab.id) to SidebarTabActivity(2,true,null))),
                        hosts=listOf(mac,remote,offline),currentHost=currentHost,sidebarNavigation=navigation)) {
                    TerminalActions(true,true,{},{},vertical=style==TabRailStyle.ICONS,showSwitcher=false) {
                        TerminalKeyboardButton(true,true,false) {}
                    }
                }}
                Box(Modifier.weight(1f).fillMaxSize().testTag("Terminal area"))
            }
        }}
        val currentTab=ui.onNodeWithContentDescription("Tab Shell workspace,",substring=true)
        val terminal=ui.onNodeWithTag("Terminal area")
        val expectedLabelPixels=with(ui.density) {13.sp.toPx()}
        for(width in listOf(800,600,400)) {
            ui.runOnIdle {windowWidth=width}
            val bounds=terminal.fetchSemanticsNode().boundsInRoot
            val list=ui.onNodeWithContentDescription("Sessions and tabs").assertIsDisplayed().fetchSemanticsNode()
            val hostName=ui.onNodeWithText("MacBook").assertIsDisplayed()
            val host=hostName.fetchSemanticsNode().boundsInRoot
            val layouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            hostName.performSemanticsAction(SemanticsActions.GetTextLayoutResult) {get->assertTrue(get(layouts))}
            val nameLayout=layouts.single().layoutInput
            assertEquals(13.sp,nameLayout.style.fontSize)
            assertEquals(expectedLabelPixels,with(nameLayout.density) {nameLayout.style.fontSize.toPx()},.01f)
            val filter=ui.onNodeWithContentDescription("Filter hosts").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(host.top-list.boundsInRoot.top<=with(list.layoutInfo.density) {12.dp.toPx()})
            assertTrue(list.boundsInRoot.bottom>=filter.bottom)
            val previous=ui.onNodeWithContentDescription("Switch to previous tab or session").fetchSemanticsNode().boundsInRoot
            val chevron=ui.onNodeWithContentDescription("Show icons only").fetchSemanticsNode().boundsInRoot
            if(width==800) {
                val keyboard=ui.onNodeWithContentDescription("Show keyboard").fetchSemanticsNode().boundsInRoot
                assertEquals(chevron.center.y,previous.center.y,1f)
                assertEquals(chevron.right,previous.left,1f)
                assertTrue(previous.right<=keyboard.left)
            } else {
                assertEquals(chevron.center.x,previous.center.x,1f)
                assertTrue(previous.bottom<=chevron.top)
            }
            ui.onNodeWithText("Local work").assertIsDisplayed()
            val localIcon=ui.onNodeWithTag("Tab program icon tab",useUnmergedTree=true)
                .fetchSemanticsNode().boundsInRoot
            val remoteIcon=ui.onNodeWithTag("Tab program icon remote-tab",useUnmergedTree=true)
                .fetchSemanticsNode().boundsInRoot
            assertEquals(localIcon.left,remoteIcon.left,1f)
            val localTitle=ui.onNodeWithText("Shell workspace",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val remoteTitle=ui.onNodeWithText("Remote build",substring=true,useUnmergedTree=true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(host.left<localTitle.left)
            assertEquals(localTitle.left,remoteTitle.left,1f)
            currentTab.assertIsDisplayed().performTouchInput {longClick()}
            ui.onNodeWithText("Panes").performClick()
            currentTab.swipeForSwitcherActions()
            ui.onNodeWithContentDescription("Rename tab").performClick()
            val background=ui.onNodeWithContentDescription("Tab Remote build, Python, working")
            background.swipeForSwitcherActions()
            ui.onNodeWithContentDescription("Close tab").performClick()
            val tab=ui.onNodeWithText("Remote build",substring=true)
            tab.assertIsDisplayed()
            ui.onNodeWithContentDescription("Python",ignoreCase=true,useUnmergedTree=true).assertIsDisplayed()
            ui.onNodeWithContentDescription("Tab Remote build, Python, working").assertIsDisplayed()
            ui.onNodeWithTag("Tab unread dot remote-tab",useUnmergedTree=true).assertIsDisplayed()
            ui.onNodeWithContentDescription("New tab in Remote work").performClick()
            ui.onNodeWithContentDescription("Collapse tabs for Remote work").performClick()
            tab.assertDoesNotExist()
            ui.onNodeWithContentDescription("Expand tabs for Remote work").performClick()
            tab.assertIsDisplayed().performClick()
            assertEquals(bounds,terminal.fetchSemanticsNode().boundsInRoot)
        }
        ui.runOnIdle {
            assertEquals(List(4) {remoteSession.key},loaded)
            assertEquals(List(3) {remoteSession.key},added)
            assertEquals(List(3) {remoteSession.key to remoteTab.id},opened)
            assertEquals(3,panesOpened)
            assertEquals(List(3) {listOf(localSession.key to "rename",remoteSession.key to "close")}.flatten(),swiped)
        }
        ui.onNodeWithText("Spare host").assertIsDisplayed()
        val filter=ui.onNodeWithContentDescription("Filter hosts")
        filter.performClick()
        ui.onNodeWithTag("Frosted host filter").assertIsDisplayed()
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        File(instrumentation.targetContext.cacheDir,"sidebar-host-filter.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)
        }
        ui.onNodeWithText("Current host").performClick()
        ui.onNodeWithText("Local work").assertIsDisplayed()
        ui.onNodeWithText("Remote work").assertDoesNotExist()
        ui.runOnIdle {currentHost=remote.id}
        ui.onNodeWithText("Remote work").assertIsDisplayed()
        ui.onNodeWithText("Local work").assertDoesNotExist()
        ui.runOnIdle {currentHost=mac.id}
        filter.performClick()
        ui.onNodeWithText("Online hosts").performClick()
        ui.onNodeWithText("Spare host").assertDoesNotExist()
        val search=ui.onNode(hasSetTextAction())
        search.performTextInput("~/tools")
        val hierarchy=ui.onNodeWithContentDescription("Sessions and tabs")
        hierarchy.performScrollToNode(hasText("Remote work"))
        ui.onNodeWithText("Remote work").assertIsDisplayed()
        hierarchy.performScrollToNode(hasText("Remote build",substring=true))
        ui.onNodeWithText("Remote build",substring=true).assertIsDisplayed()
        ui.onNodeWithText("Local work").assertDoesNotExist()
        filter.performClick()
        ui.onNode(isDialog()).assertIsDisplayed()
        ui.onNode(hasText("Shipyard") and hasAnyAncestor(isDialog()),useUnmergedTree=true).performClick()
        ui.onNodeWithContentDescription("Close host filter").performClick()
        ui.runOnIdle {currentHost=remote.id}
        search.assertTextContains("~/tools")
        ui.onNodeWithText("No matches").assertIsDisplayed()
        ui.onNodeWithText("Show all hosts").performClick()
        hierarchy.performScrollToNode(hasText("Remote build",substring=true))
        ui.onNodeWithText("Remote build",substring=true).assertIsDisplayed()
        ui.runOnIdle {currentHost=mac.id}
        ui.onNodeWithContentDescription("Clear sidebar search").performClick()
        search.performImeAction()
        hierarchy.performScrollToNode(hasContentDescription("Tab Shell workspace,",substring=true))
        currentTab.assertIsDisplayed()
        ui.onNodeWithContentDescription("Show icons only").performClick()
        ui.onNodeWithText("Local work").assertDoesNotExist()
        ui.onNodeWithContentDescription("Tabs").assertWidthIsEqualTo(52.dp)
        currentTab.assertIsDisplayed()
    }
}
