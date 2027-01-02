package dev.shulhi.rex

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PaneSlideTest {
    @get:Rule val ui=createComposeRule()
    private fun screen(color: Int)=TerminalScreen(20,4,null,null,-1,color,
        (0 until 4).flatMap {y->(0 until 20).map {x->TerminalCell(x,y,"",-1,color,0,1)}})
    private val screens=listOf("list","old","agent","log").associateWith {screen(it.hashCode() or 0xff000000.toInt())}
    private data class Shown(val panes: List<String>,val selected: String,val focusMoved: Boolean=false)
    private var shown by mutableStateOf(Shown(listOf("list","old"),"list"))
    private val swipe=PaneSwipeBackdrop(TabBarPosition.LEFT)
    private lateinit var view: TerminalView

    private fun start(first: Shown,animatePicks: Boolean=false) {
        shown=first
        ui.setContent {MaterialTheme {
            TerminalCarousel(shown.panes.map {BlockItem(it,it)},shown.selected,shown.selected,screens[shown.selected],{screens[it]},
                emptyMap(),false,10f,{},{},{_,_,_,_,_->},{},{},{_,_->},::pick,{},{view=it},Modifier.size(320.dp,220.dp),
                swipeBackdrop=swipe,slideToSelected=animatePicks || shown.focusMoved)
        }}
        ui.waitForIdle()
        ui.mainClock.autoAdvance=false
    }
    private fun pick(pane: String) {shown=shown.copy(selected=pane)}
    private fun change(next: Shown) {ui.runOnIdle {shown=next}}
    /** Whether any frame of the next 400 ms shows two panes. */
    private fun slides(): Boolean = (1..25).count {ui.mainClock.advanceTimeByFrame();ui.runOnIdle {swipe.reveal()>0f}}>0
    private fun assertRestsOn(pane: String) {
        ui.mainClock.autoAdvance=true
        ui.runOnIdle {assertEquals(0f,swipe.reveal());assertSame(screens[pane],view.screen)}
    }

    @Test fun slidesToAPaneRexFocusesAsItOpens() {
        start(Shown(listOf("list","old"),"list"))
        change(Shown(listOf("list","agent"),"agent",focusMoved=true))
        assertTrue(slides())
        assertRestsOn("agent")
    }
    @Test fun slidesToAPaneThatIsNotANeighbour() {
        start(Shown(listOf("list","old","log","agent","extra"),"list"))
        change(Shown(listOf("list","old","log","agent","extra"),"log",focusMoved=true))
        assertTrue(slides())
        assertRestsOn("log")
    }
    @Test fun pickingTheFourthPaneSlidesDirectlyFromTheFirst() {
        val panes=listOf("list","old","agent","log")
        start(Shown(panes,"list"),animatePicks=true)
        change(Shown(panes,"log"))
        assertTrue(slides())
        assertEquals(listOf(0 to 0,3 to 1),carouselPages(4,0,1,3,1))
        assertRestsOn("log")
    }
    @Test fun opensAPanePickedOnThePhoneAtOnce() {
        start(Shown(listOf("list","agent"),"list"))
        change(Shown(listOf("list","agent"),"agent"))
        assertFalse(slides())
        assertRestsOn("agent")
    }
    @Test fun aSwipeSettlesOnTheNeighbourAndWraps() {
        start(Shown(listOf("list","agent","log"),"list"))
        for((dx,pane) in listOf(-200f to "agent",200f to "list",200f to "log",-200f to "list",-20f to "list")) {
            ui.runOnIdle {view.onPaneDrag!!(dx,true)}
            ui.runOnIdle {view.onPaneDragEnd!!(dx,0f)}
            assertTrue(slides())
            assertEquals(pane,shown.selected)
            assertRestsOn(pane)
            ui.mainClock.autoAdvance=false
        }
    }
    @Test fun opensTheReplacementOfAClosedPaneAtOnce() {
        start(Shown(listOf("list","old"),"old"))
        change(Shown(listOf("list","agent"),"agent",focusMoved=true))
        assertFalse(slides())
        assertRestsOn("agent")
    }
    @Test fun restsOnTheTargetWhenThePaneItLeavesClosesOnTheWay() {
        start(Shown(listOf("list","agent"),"list"))
        change(Shown(listOf("list","agent"),"agent",focusMoved=true))
        repeat(5) {ui.mainClock.advanceTimeByFrame();ui.waitForIdle()}
        ui.runOnIdle {assertTrue(swipe.reveal()>0f)}
        change(Shown(listOf("agent"),"agent",focusMoved=true))
        assertFalse(slides())
        assertRestsOn("agent")
        // The next move slides again.
        ui.mainClock.autoAdvance=false
        change(Shown(listOf("agent","log"),"log",focusMoved=true))
        assertTrue(slides())
        assertRestsOn("log")
    }
}
