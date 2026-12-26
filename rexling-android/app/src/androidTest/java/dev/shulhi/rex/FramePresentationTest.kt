package dev.shulhi.rex

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class FramePresentationTest {
    @get:Rule val ui=createComposeRule()
    private fun screen(color: Int)=TerminalScreen(20,4,null,null,-1,color,
        (0 until 4).flatMap {y->(0 until 20).map {x->TerminalCell(x,y,"",-1,color,0,1)}})

    @Test fun aChromeRecompositionCannotReplaceANewerDirectlyPresentedScreen() {
        val preview=screen(0xff30445d.toInt());val latest=screen(0xff4d6858.toInt())
        val direct=AtomicReference(preview);val controlled=mutableStateOf(false)
        lateinit var view: TerminalView
        ui.setContent {MaterialTheme {
            TerminalCarousel(listOf(BlockItem("a","shell")),"a","a",preview,{null},emptyMap(),controlled.value,10f,
                {},{},{_,_,_,_,_->},{},{},{_,_->},{},{},{view=it},Modifier.size(320.dp,220.dp),
                bindLiveView={_,terminal->terminal.presentFrame(direct.get());true})
        }}
        ui.runOnIdle {direct.set(latest);view.presentFrame(latest);assertSame(latest,view.screen);controlled.value=true}
        ui.runOnIdle {assertSame("Old Compose frame must not overwrite direct presentation",latest,view.screen)}
    }
    @Test fun aPreviewStaysVisibleUntilTheLiveBindingHasACompleteScreen() {
        val preview=screen(0xff30445d.toInt());val latest=screen(0xff4d6858.toInt())
        val ready=mutableStateOf(false);lateinit var view: TerminalView
        ui.setContent {MaterialTheme {
            TerminalCarousel(listOf(BlockItem("a","shell")),"a","a",preview,{null},emptyMap(),ready.value,10f,
                {},{},{_,_,_,_,_->},{},{},{_,_->},{},{},{view=it},Modifier.size(320.dp,220.dp),
                bindLiveView={_,terminal->if(ready.value){terminal.presentFrame(latest);true}else false})
        }}
        ui.runOnIdle {assertSame(preview,view.screen);ready.value=true}
        ui.runOnIdle {assertSame(latest,view.screen)}
    }

    @Test fun tabRevealRecedesOnlyWhenAnIncomingTabHasAFrame() {
        val session=mutableStateOf("session")
        val tab=mutableStateOf("first")
        val frameReady=mutableStateOf(true)
        val content=mutableStateOf(Color.White)
        ui.setContent {
            val fade=rememberTerminalTabFade(session.value,tab.value,durationMillis=180) {frameReady.value}
            Box(Modifier.size(160.dp).testTag("Tab surface")) {
                Box(Modifier.size(160.dp)
                    .terminalTabReveal(Color.Black,fade,TabBarPosition.LEFT) {frameReady.value}
                    .background(content.value).testTag("Terminal card"))
            }
        }
        fun pixel()=ui.onNodeWithTag("Tab surface").captureToImage().toPixelMap()[40,40]
        val card=ui.onNodeWithTag("Terminal card")
        val resting=card.fetchSemanticsNode().boundsInRoot
        assertEquals(Color.White,pixel())
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {tab.value="second";frameReady.value=false}
        ui.mainClock.advanceTimeBy(200)
        assertEquals(Color.White,pixel())
        assertEquals(resting,card.fetchSemanticsNode().boundsInRoot)
        ui.runOnIdle {frameReady.value=true}
        ui.mainClock.advanceTimeByFrame()
        assertTrue(pixel().red in 0.65f..0.95f)
        val receded=card.fetchSemanticsNode().boundsInRoot
        assertTrue(receded.width<resting.width)
        assertTrue(receded.center.x>resting.center.x)
        ui.mainClock.advanceTimeBy(220)
        assertEquals(Color.White,pixel())
        assertEquals(resting,card.fetchSemanticsNode().boundsInRoot)
        ui.runOnIdle {content.value=Color.Green;frameReady.value=false}
        ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle {frameReady.value=true}
        ui.mainClock.advanceTimeByFrame()
        assertEquals(Color.Green,pixel())
        ui.runOnIdle {session.value="other";tab.value="third"}
        ui.mainClock.advanceTimeByFrame()
        assertEquals(Color.Green,pixel())
        ui.mainClock.autoAdvance=true
    }

    @Test fun aNeighborPreviewDoesNotRebindTheActiveTerminal() {
        val live=screen(0xff30445d.toInt())
        val updated=screen(0xff4d6858.toInt())
        val blocks=listOf(BlockItem("a","shell"),BlockItem("b","shell"))
        val previews=mutableStateOf<Map<String,TerminalScreen>>(emptyMap())
        val selected=mutableStateOf("a")
        lateinit var view: TerminalView
        var binds=0
        ui.setContent {MaterialTheme {
            TerminalCarousel(blocks,selected.value,"a",live,{previews.value[it]},emptyMap(),false,10f,
                {},{},{_,_,_,_,_->},{},{},{_,_->},{},{},{view=it;binds++},Modifier.size(320.dp,220.dp))
        }}
        val initialBinds=ui.runOnIdle {binds}
        ui.runOnIdle {previews.value=mapOf("b" to updated)}
        ui.runOnIdle {
            assertSame(live,view.screen)
            assertEquals(initialBinds,binds)
            selected.value="b"
        }
        ui.runOnIdle {assertSame(updated,view.screen)}
    }
}
