package dev.shulhi.rex

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ExpressiveWideDockTest {
    @get:Rule val ui=createComposeRule()
    private fun checkWorkspace(dark: Boolean,four: Boolean=false) {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        lateinit var client: RexConnection
        ui.runOnUiThread {client=RexConnection(app,scope,"")}
        val panes=if(four) listOf(PanePlacement("left",0f,0f,.5f,.5f),PanePlacement("top-right",.5f,0f,.5f,.5f),
            PanePlacement("lower-left",0f,.5f,.5f,.5f),PanePlacement("right",.5f,.5f,.5f,.5f))
        else listOf(PanePlacement("left",0f,0f,.5f,1f),PanePlacement("right",.5f,0f,.5f,1f))
        val frame=TerminalScreen(40,20,null,null,-1,0,"~/rexling $".mapIndexed {x,c->TerminalCell(x,0,c.toString(),-1,0,0,1)})
        lateinit var focusedView: TerminalView
        val blocks=panes.map {BlockItem(it.id,it.id)}
        val programs=blocks.associate {it.id to ProgramIdentity.Terminal}
        var focus by mutableStateOf("left")
        try {
            ui.setContent {
                RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomStart) {
                        MultiPaneLayout(client,"session","tab",panes,focus,focus,false,programs,emptySet(),13f,
                            onFocus={id,_->focus=id},onView={focusedView=it;it.screen=frame},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                            keyboardChrome={0},extendsUnderNavigation=true,hazeState=remember {HazeState()},captureBackdrop=false,
                            splits=listOf(PaneSplitLine("split",true,.5f,0f,0f,1f,1f,"left","right")))
                        ExpressiveDock("Editor", "Development",3,false,false,{},{},null,{},wide=true) {
                            ExpressivePanePill(blocks,focus,programs,emptySet(),{focus=it},{})
                        }
                    }
                }
            }
            ui.onNodeWithContentDescription("Move pane").assertDoesNotExist()
            val corner=if(dark) "Pane actions, top left" else "Pane actions"
            ui.onAllNodesWithContentDescription(corner).onFirst().performTouchInput {click()}
            ui.onNodeWithContentDescription("Move pane").assertIsDisplayed()
            ui.onNodeWithContentDescription("Resize panes side by side").assertIsDisplayed()
            if(four) ui.runOnIdle {assertEquals(0f,focusedView.scrollbackBottomExtension)}
            ui.onAllNodesWithContentDescription("Focus pane").onLast().performClick()
            ui.runOnIdle {assertEquals("right",focus);org.junit.Assert.assertTrue(focusedView.scrollbackBottomExtension>0f)}
            ui.onNodeWithText("Development").assertIsDisplayed()
            captureExpressiveScreen(if(four) "wide-four-$dark" else "wide-$dark")
        } finally {ui.runOnIdle {client.close();scope.cancel()}}
    }
    @Test fun paneToolbarKeepsSplitAndCloseActionsInBothWidths() {
        var width by mutableStateOf(360.dp)
        var split: PaneSplit?=null
        var closed=false
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                PaneCornerActions(Modifier,paneWidth=width,enabled=true,onSplit={split=it},onClose={closed=true})
            }
        }
        val first=ui.onNodeWithContentDescription(PaneSplit.RIGHT.label)
        val next=ui.onNodeWithContentDescription(PaneSplit.BELOW.label)
        assertEquals(4f,(next.getUnclippedBoundsInRoot().left-first.getUnclippedBoundsInRoot().right).value,.5f)
        first.performClick()
        ui.runOnIdle {assertEquals(PaneSplit.RIGHT,split);width=128.dp}
        ui.onNodeWithContentDescription("More pane actions").performClick()
        ui.onNodeWithText("Close pane").performClick()
        ui.runOnIdle {assertEquals(true,closed)}
    }
    @Test fun lightWorkspace()=checkWorkspace(false)
    @Test fun darkWorkspace()=checkWorkspace(true)
    @Test fun lightFourPaneWorkspace()=checkWorkspace(false,true)
    @Test fun darkFourPaneWorkspace()=checkWorkspace(true,true)
}
