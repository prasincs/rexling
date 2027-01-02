package dev.shulhi.rex

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FloatingPaneDockTest {
    @get:Rule val ui=createComposeRule()
    @Test fun carouselMinimizesTheSameTerminalViewWhileTheNextPaneIsLoading() {
        val floating=BlockItem("floating","Logs")
        val tiled=BlockItem("tiled","Shell")
        val placement=PanePlacement(floating.id,0f,0f,1f,1f,floating=true)
        val frame=TerminalScreen(16,9,null,null,-1,0,listOf(TerminalCell(0,0,"Logs",-1,0,0,1)))
        val confirmed=mutableStateOf(false)
        val ready=mutableStateOf(false)
        val motion=FloatingPaneMotion()
        lateinit var original: TerminalView
        ui.setContent {MaterialTheme {
            Box(Modifier.size(320.dp,400.dp)) {
                val current=if(confirmed.value) tiled else floating
                TerminalCarousel(listOf(current),current.id,current.id,frame.takeIf {!confirmed.value || ready.value},
                    {null},emptyMap(),false,10f,{},{},{_,_,_,_,_->},{},{},{_,_->},{},{},
                    {if(!confirmed.value) original=it},Modifier.fillMaxSize(),
                    paneLayout=listOf(placement.copy(minimized=confirmed.value)),floatingMotion=motion)
                MinimizingFloatingPane(motion,confirmed.value) {ready.value}
            }
        }}
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {
            motion.dockBounds=Rect(260f,330f,298f,368f)
            motion.capture(floating.id,floating)
            assertNull(checkNotNull(motion.minimizing).image)
            confirmed.value=true
        }
        val collapsing=ui.onNodeWithTag("Minimizing floating pane")
        ui.mainClock.advanceTimeBy(96)
        val full=collapsing.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        ui.runOnIdle {
            assertTrue(original.isAttachedToWindow)
            assertSame(frame,original.screen)
            assertFalse(original.interactive)
            ready.value=true
        }
        ui.mainClock.advanceTimeBy(124)
        val shrinking=collapsing.fetchSemanticsNode().boundsInRoot
        assertTrue(shrinking.width<full.width)
        ui.mainClock.advanceTimeBy(320)
        collapsing.assertDoesNotExist()
        ui.mainClock.autoAdvance=true
        ui.runOnIdle {assertFalse(original.isAttachedToWindow)}
    }

    @Test fun preferenceCanBeEnabledAndDisabled() {
        val enabled=mutableStateOf(false)
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            PreferencesPage(SettingsCategory.WORKSPACE,{},minimizeFloatingPanes=enabled.value,onMinimizeFloatingPanes={enabled.value=it})
        }}
        val toggle=ui.onNode(hasText("Minimize floating panes") and isToggleable())
        toggle.performScrollTo().assertIsOff().performClick().assertIsOn().performClick().assertIsOff()
    }
}
