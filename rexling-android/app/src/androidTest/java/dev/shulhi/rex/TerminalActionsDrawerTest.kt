package dev.shulhi.rex

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalActionsDrawerTest {
    @get:Rule val ui = createComposeRule()

    private fun expressiveSettings(dark: Boolean) {
        val themeLabel=if(dark) "Light theme" else "Dark theme"
        var theme=dark
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                WorkspaceActionSheet({}) {
                    ContextMenuHeader("Workspace","Host · pane",{ },dark,{theme=!dark},{})
                    TerminalActionButtons(listOf(
                        TerminalDrawerAction("Split right",ChromeIcon.SPLIT_RIGHT){},TerminalDrawerAction("Split below",ChromeIcon.SPLIT_BELOW){},
                        TerminalDrawerAction("Float",ChromeIcon.FLOAT){},TerminalDrawerAction("Swap",ChromeIcon.SWITCH_SESSIONS){}
                    ),{})
                    ContextMenuRow(listOf(TerminalDrawerAction("Port forwards",ChromeIcon.PORT_FORWARD){},
                        TerminalDrawerAction("Remote hosts",ChromeIcon.SERVER,onlineHostCount=2){}),{})
                    ContextMenuRow(listOf(TerminalDrawerAction("Close pane",ChromeIcon.CLOSE){},
                        TerminalDrawerAction("Close tab",ChromeIcon.CLOSE){}),{},centered=true)
                }
            }
        }
        ui.onNodeWithContentDescription("Settings").assertIsDisplayed()
        captureExpressiveScreen("context-$dark")
        ui.onNodeWithText("Port forwards").assertHasClickAction()
        ui.onNodeWithText("Remote hosts").assertHasClickAction()
        ui.onNodeWithContentDescription(themeLabel).performClick()
        ui.runOnIdle {assertEquals(!dark,theme)}
    }
    @Test fun expressiveLight()=expressiveSettings(false)
    @Test fun expressiveDark()=expressiveSettings(true)

    @Test fun sessionsSelectByHostAndSession() {
        val first=SessionTarget(ServerProfile("local","Mac",""),SessionItem("one","Workspace"))
        val second=SessionTarget(ServerProfile("remote","Linux",""),SessionItem("one","Build"))
        var selected=""
        ui.setContent { RexTheme(false,ThemeCatalog.defaults[1]) {
            WorkspaceActionSheet({}) {
                SessionMenu(listOf(first,second),first.key,{}, {selected=it.key},true,{},true,{},{})
            }
        } }
        ui.onNodeWithText("Rename").assertIsDisplayed()
        ui.onNodeWithText("Close session").assertIsDisplayed()
        ui.onNodeWithText("Build").performClick()
        ui.runOnIdle {assertEquals(second.key,selected)}
    }

    @Test fun swapUsesPaneGeometryAndExcludesTheSource() {
        val panes=listOf(PanePlacement("a",0f,0f,.5f,1f),PanePlacement("b",.5f,0f,.5f,.5f),PanePlacement("c",.5f,.5f,.5f,.5f))
        var target=""
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                WorkspaceActionSheet({}) {
                    SwapMenu("codex",panes,"a",true,{it},"rexling",{}) {target=it}
                }
            }
        }
        ui.onNodeWithText("This pane").assertIsDisplayed()
        val a=ui.onNodeWithText("a").fetchSemanticsNode().boundsInRoot
        val b=ui.onNodeWithText("b").fetchSemanticsNode().boundsInRoot
        val c=ui.onNodeWithText("c").fetchSemanticsNode().boundsInRoot
        assertTrue(a.right<=b.left && b.bottom<=c.top)
        ui.onNodeWithText("c").performClick()
        ui.runOnIdle {assertEquals("c",target)}
    }
}
