package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SidebarWorkspaceTest {
    @get:Rule val ui=createComposeRule()

    @Test fun drawerCardsTheWorkspaceWithoutChangingTheTerminalLayout() {
        val expanded=mutableStateOf(false)
        var terminalSize=IntSize.Zero
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                SidebarWorkspace(TabBarPosition.LEFT,expanded.value,{expanded.value=false},
                    drawer={_,_->Box(Modifier.fillMaxSize().testTag("Expanded rail"))}) {
                    Box(Modifier.fillMaxSize().testTag("Workspace").onSizeChanged {terminalSize=it})
                }
            }
        }
        val workspace=ui.onNodeWithTag("Workspace")
        val size=ui.runOnIdle {terminalSize}
        val full=workspace.fetchSemanticsNode().boundsInRoot
        ui.runOnIdle {expanded.value=true}

        val drawer=ui.onNodeWithTag("Expanded rail")
        val card=workspace.fetchSemanticsNode().boundsInRoot
        assertTrue(card.left>full.left)
        assertTrue(card.height<full.height)
        assertEquals(size,ui.runOnIdle {terminalSize})

        drawer.performTouchInput {click(center)}
        assertTrue(ui.runOnIdle {expanded.value})
        ui.onNodeWithContentDescription("Dismiss sidebar").performTouchInput {click(Offset(width*.95f,height*.5f))}
        drawer.assertDoesNotExist()
        assertEquals(full,workspace.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun sidebarCoversTheWorkspaceDuringTheSlideAndAtRest() {
        val expanded=mutableStateOf(false)
        val color=mutableStateOf(Color.Green)
        var surface=Color.Unspecified
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                surface=MaterialTheme.colorScheme.surface
                Box(Modifier.fillMaxSize().testTag("Sidebar host")) {
                    SidebarWorkspace(TabBarPosition.LEFT,expanded.value,{expanded.value=false},
                        drawer={_,_->Box(Modifier.fillMaxSize().testTag("Expanded rail"))}) {
                        Box(Modifier.fillMaxSize().background(color.value))
                    }
                }
            }
        }
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {expanded.value=true}
        ui.mainClock.advanceTimeBy(210)
        val drawer=ui.onNodeWithTag("Expanded rail")
        val host=ui.onNodeWithTag("Sidebar host")
        val bounds=drawer.fetchSemanticsNode().boundsInRoot
        val root=host.fetchSemanticsNode().boundsInRoot
        val x=(bounds.left-root.left+bounds.width*.65f).toInt()
        val y=(bounds.center.y-root.top).toInt()
        fun backdropColor()=host.captureToImage().toPixelMap()[x,y]
        assertEquals(surface.toArgb(),backdropColor().toArgb())
        ui.mainClock.autoAdvance=true
        assertTrue(drawer.fetchSemanticsNode().boundsInRoot.right>bounds.right)
        ui.runOnIdle {color.value=Color.Magenta}
        assertEquals(surface.toArgb(),backdropColor().toArgb())
    }

    @Test fun expandedTabSelectionStaysDistinctOverTheOpaqueDrawer() {
        val workspaceColor=mutableStateOf(Color.Gray)
        val selected=mutableStateOf("fish")
        ui.setContent {
            RexTheme(true,ThemeCatalog.defaults[0]) {
                SidebarWorkspace(TabBarPosition.LEFT,true,{},drawer={width,backdrop->
                    val tabs=listOf("fish","bash").map {WindowItem(it,it,listOf(BlockItem(it,it)))}
                    TerminalTabRail(tabs,selected.value,true,{selected.value=it}, {emptyList()}, {0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                        drawerWidth=width,drawerBackdrop=backdrop) {}
                }) {
                    Box(Modifier.fillMaxSize().background(workspaceColor.value))
                }
            }
        }
        fun tab(title: String)=ui.onNodeWithContentDescription("Tab $title,",substring=true)
        fun rowColor(title: String): Color {
            val pixels=tab(title).captureToImage().toPixelMap()
            val markerCenter=with(ui.density) {8.dp.roundToPx()}
            return pixels[markerCenter,pixels.height/2]
        }
        val selection=rowColor("fish")
        val inactive=rowColor("bash")
        assertTrue("The active row should show its marker",selection!=inactive)
        fun assertSelectionColor(actual: Color) {
            assertEquals(selection.red,actual.red,.01f)
            assertEquals(selection.green,actual.green,.01f)
            assertEquals(selection.blue,actual.blue,.01f)
        }
        ui.runOnIdle {selected.value="bash"}
        assertSelectionColor(rowColor("bash"))
        assertEquals(inactive,rowColor("fish"))
        ui.runOnIdle {workspaceColor.value=Color.Black}
        assertSelectionColor(rowColor("bash"))
        assertEquals(inactive,rowColor("fish"))
    }

    @Test fun darkSessionHeaderUsesTheThemeForegroundAndOpensSessions() {
        var opened=0
        var foreground=Color.Unspecified
        ui.setContent {
            RexTheme(true,ThemeCatalog.defaults[0]) {
                foreground=MaterialTheme.colorScheme.onSurface
                SidebarWorkspace(TabBarPosition.LEFT,true,{},drawer={width,_->
                    TerminalTabRail(listOf(WindowItem("tab","fish",listOf(BlockItem("pane","fish")))),
                        "tab",true,{}, {emptyList()}, {0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                        drawerWidth=width,drawerHeader={
                            SidebarSessionHeader(ServerProfile("server","Shipyard","https://example.com"),"Work") {opened++}
                        }) {}
                }) {}
            }
        }
        val header=ui.onNodeWithText("Work")
        val tab=ui.onNodeWithText("fish")
        val footer=ui.onNodeWithContentDescription("Close sidebar")
        val headerBounds=header.fetchSemanticsNode().boundsInRoot
        val tabBounds=tab.fetchSemanticsNode().boundsInRoot
        val footerBounds=footer.fetchSemanticsNode().boundsInRoot
        assertTrue(footerBounds.top-tabBounds.bottom<tabBounds.top-headerBounds.bottom)

        val layouts=mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Work",useUnmergedTree=true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) {assertTrue(it(layouts))}
        assertEquals(foreground,layouts.single().layoutInput.style.color)
        assertEquals(FontWeight.Normal,layouts.single().layoutInput.style.fontWeight)
        header.performClick()
        assertEquals(1,ui.runOnIdle {opened})
    }

    @Test fun wideSidebarDragResizesTheRailAndSavesItsWidth() {
        val preferred=mutableIntStateOf(200)
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                TerminalTabRail(listOf(WindowItem("tab","fish",listOf(BlockItem("pane","fish")))),
                    "tab",true,{}, {emptyList()}, {0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                    windowWidthDp=900,wideWidth=preferred.intValue,onWideWidth={preferred.intValue=it}) {}
            }
        }
        val tabs=ui.onNodeWithContentDescription("Tabs")
        val before=tabs.fetchSemanticsNode().boundsInRoot.width
        ui.onNodeWithContentDescription("Resize sidebar").performTouchInput {
            swipe(center,center+Offset(130f,0f),durationMillis=400)
        }
        assertTrue(ui.runOnIdle {preferred.intValue>200})
        assertTrue(tabs.fetchSemanticsNode().boundsInRoot.width>before)
    }
}
