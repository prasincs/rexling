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
        indicatorStyle: PaneIndicatorStyle=PaneIndicatorStyle.DOTS,glassLevel: Int=0,expressive: Boolean=false) {
        val blocks=listOf(BlockItem("a","shell"),BlockItem("b","shell"),BlockItem("c","shell"),BlockItem("d","shell")).take(count)
        val cells=if(colored) (0 until 60).flatMap {y->(0 until 80).map {x->TerminalCell(x,y,"",-1,if(x%2==0) 0xffff0000.toInt() else 0xff0000ff.toInt(),0,1)}} else emptyList()
        val screen=TerminalScreen(if(colored) 80 else 20,if(colored) 60 else 10,null,null,-1,0,cells,if(history) TerminalScroll(80,10,10) else TerminalScroll())
        ui.setContent {
            var selected by remember {mutableStateOf(initial)}
            MaterialTheme(colorScheme=if(dark) darkColorScheme() else MaterialTheme.colorScheme) {
                CompositionLocalProvider(LocalOverlayGlassLevel provides glassLevel) {
                    val swipeMap=remember {mutableStateOf<SwipeMap?>(null)}
                    androidx.compose.foundation.layout.Column {
                    TerminalCarousel(blocks,selected,selected,screen,{screen},
                        mapOf("a" to ProgramIdentity(ProgramKind.TERMINAL,"fish"),
                            "b" to ProgramIdentity(ProgramKind.CODEX,"Codex"),"c" to ProgramIdentity(ProgramKind.NEOVIM,"Neovim")),
                        false,10f,{},{},{_,_,_,_,_->},{},{scrolledToLatest++},{_,_->},{selected=it;this@PaneChromeTest.selected.add(it)},{opened++},{terminal=it},Modifier.size(320.dp,480.dp).testTag("Terminal carousel"),paneLayout=listOf(PanePlacement("a",0f,0f,.5f,1f),PanePlacement("b",.5f,0f,.5f,.5f),PanePlacement("c",.5f,.5f,.5f,.5f)).filter {p->blocks.any {it.id==p.id}},titles=titles,directories=directories,
                        paneIndicatorStyle=indicatorStyle,dockSwipeMap=swipeMap)
                    if(expressive) Box(Modifier.testTag("Dock pane slot")) {
                        ExpressivePanePill(blocks,selected,emptyMap(),emptySet(),{},{},swipeMap=swipeMap.value)
                    }
                    }
                }
            }
        }
        ui.mainClock.autoAdvance=false
    }
    private fun badge()=ui.onNodeWithContentDescription("Pane switch indicator")

    private fun swipe(step: Int,expected: String) {
        val dx=terminal.width*.55f*if(step>0) -1f else 1f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)}
        ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)}
        ui.mainClock.advanceTimeBy(650)
        ui.runOnIdle {assertEquals(expected,selected.last())}
    }
    private fun expressiveWrap(count: Int) {
        carousel(count=count, expressive=true)
        val ids=listOf("a","b","c","d").take(count)
        var index=0
        val steps=listOf(-1)+List(count+1){1}+List(count+1){-1}
        val expected=mutableListOf<String>()
        for(step in steps) {
            index=Math.floorMod(index+step,count)
            expected+=ids[index]
            val dx=terminal.width * -.6f * step
            ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true)}
            ui.mainClock.advanceTimeBy(32)
            ui.onNodeWithContentDescription("Pane switch caption",useUnmergedTree=true).assertDoesNotExist()
            val map=ui.onNodeWithContentDescription("Pane switch layout")
            if(count==2) {
                map.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,ids[index]))
                val bounds=map.getUnclippedBoundsInRoot()
                val slot=ui.onNodeWithTag("Dock pane slot").getUnclippedBoundsInRoot()
                assertTrue(bounds.left>=slot.left && bounds.right<=slot.right && bounds.top>=slot.top && bounds.bottom<=slot.bottom)
                ui.onAllNodesWithContentDescription("shell").assertCountEquals(0)
            } else map.assertDoesNotExist()
            ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)}
            ui.mainClock.advanceTimeBy(650)
            map.assertDoesNotExist()
            ui.onAllNodesWithContentDescription("shell").assertCountEquals(count)
        }
        ui.runOnIdle {assertEquals(expected,selected)}
    }
    @Test fun expressiveTwoPanesWrapWithMapInDock()=expressiveWrap(2)
    @Test fun expressiveFourPanesWrapWithIncompleteMapGeometry()=expressiveWrap(4)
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
        ui.runOnIdle {terminal.onPaneDragEnd?.invoke(dx,0f)};ui.mainClock.advanceTimeBy(1200)
        badge().assertDoesNotExist();ui.runOnIdle {assertTrue(selected.isEmpty())}
    }
    @Test fun singlePaneDoesNotNavigateToItself() {
        carousel(count=1);val dx=terminal.width*.55f
        ui.runOnIdle {terminal.onPaneDrag?.invoke(dx,true);terminal.onPaneDragEnd?.invoke(dx,0f)}
        ui.mainClock.advanceTimeBy(500);badge().assertDoesNotExist();ui.runOnIdle {assertTrue(selected.isEmpty())}
        ui.onNodeWithContentDescription("Pane position indicator").assertDoesNotExist()
    }

    @Test fun singlePaneCornerPillShowsSplitFloatDockAndCloseInOneRow() {
        var floating by mutableStateOf(false)
        val actions=mutableListOf<String>()
        var expectedFill=Color.Unspecified
        ui.setContent {MaterialTheme {
            expectedFill=MaterialTheme.colorScheme.surfaceContainer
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
        assertEquals(expectedFill.toArgb(),tint.toArgb())
        for((left,right) in bounds.zipWithNext()) {
            assertEquals(left.center.y,right.center.y,.5f)
            assertTrue(left.right<=right.left)
        }
        buttons.last().assertWidthIsEqualTo(44.dp).assertHeightIsEqualTo(44.dp)
        val (lastAction,close)=bounds.takeLast(2)
        assertEquals(with(ui.density) {4.dp.toPx()},close.left-lastAction.right,1f)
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

}
