package dev.shulhi.rex

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalEditActionsTest {
    @get:Rule val ui=createComposeRule()
    private val window=mutableStateOf(WindowItem("w","Project",listOf(BlockItem("a","shell"),BlockItem("b","shell"),BlockItem("f","shell")),
        listOf(PanePlacement("a",0f,0f,.5f,1f),PanePlacement("b",.5f,0f,.5f,1f),PanePlacement("f",.1f,.1f,.7f,.7f,floating=true))))
    private val calls=mutableListOf<String>()
    private fun show() {
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            ManagePanesDrawer(window.value,"a",mapOf("a" to ProgramIdentity.resolve(listOf("fish")),"b" to ProgramIdentity.resolve(listOf("claude")),"f" to ProgramIdentity.resolve(listOf("codex"))),
                mapOf("b" to "Agent task","f" to "Floating task"),emptyMap(),true,true,
                {calls+="open-pane"},{_,_->},{},{},
                onRenamePane={tab,id,label->calls+="rename-pane:$tab:$id:$label";true},
                onFloatPane={tab,id->calls+="float:$tab:$id";window.value=window.value.copy(layout=window.value.layout.map {if(it.id==id) it.copy(floating=true) else it});true},
                onDockPane={tab,id,anchor,split->calls+="dock:$tab:$id:$anchor:${split.name}";true})
        }}
    }
    @Test fun paneRenameDoesNotOpenTheTerminal() {
        show()
        ui.onNodeWithContentDescription("Pane fish").swipeForSwitcherActions()
        ui.onNodeWithContentDescription("Rename pane").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("Console")
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {assertEquals(listOf("rename-pane:w:a:Console"),calls)}
    }
    @Test fun dockingChoosesTheTargetAndSideWhileFloatingKeepsOneTiledPane() {
        show()
        ui.onNodeWithContentDescription("Pane Floating task").swipeForSwitcherActions()
        ui.onNodeWithContentDescription("Dock pane").performClick()
        ui.onNodeWithContentDescription("Close dock pane").assertIsDisplayed()
        ui.onNodeWithContentDescription("Back from pane list").assertDoesNotExist()
        ui.onNodeWithContentDescription("Close dock pane").performClick()
        ui.onNodeWithContentDescription("Pane Floating task").swipeForSwitcherActions()
        ui.onNodeWithContentDescription("Dock pane").performClick()
        val map=ui.onNodeWithContentDescription("Pane layout").fetchSemanticsNode().boundsInRoot
        val drawer=ui.onNodeWithTag("Drawer surface").fetchSemanticsNode().boundsInRoot
        assertEquals(4f/3f,map.width/map.height,.01f)
        assertEquals(drawer.center.x,map.center.x,1f)
        assertTrue(map.width<drawer.width)
        ui.onNodeWithContentDescription("Layout pane Floating task").assertDoesNotExist()
        ui.onNodeWithText("Dock right").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Close dock pane").assertDoesNotExist()
        ui.onNodeWithContentDescription("Pane Floating task").swipeForSwitcherActions()
        ui.onNodeWithContentDescription("Dock pane").performClick()
        ui.onNodeWithContentDescription("Layout pane Agent task").performClick().assertIsSelected()
        ui.onNodeWithText("Dock below").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Pane Agent task").swipeForSwitcherActions()
        ui.onNodeWithContentDescription("Float pane").performClick()
        ui.onNodeWithContentDescription("Pane fish").swipeForSwitcherActions()
        ui.onNodeWithContentDescription("Float pane").assertIsNotEnabled()
        ui.runOnIdle {assertEquals(listOf("dock:w:f:a:RIGHT","dock:w:f:b:BELOW","float:w:b"),calls)}
    }
    @Test fun rejectedRenameKeepsTheInputAndSupportsResetToAutomatic() {
        val target=TerminalRenameTarget("w","a",false,"My pane");var accept=false;var closed=0;var value=""
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            TerminalRenameSheet(target,true,{value=it;accept},{closed++},hazeState=null)
        }}
        ui.onNodeWithText("Save").performClick()
        ui.onNode(hasSetTextAction()).assertTextContains("My pane")
        ui.runOnIdle {assertEquals(0,closed);accept=true}
        ui.onNode(hasSetTextAction()).performTextClearance()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {assertEquals("",value);assertEquals(1,closed)}
    }
}
