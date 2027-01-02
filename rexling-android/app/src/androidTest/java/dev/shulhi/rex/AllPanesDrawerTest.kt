package dev.shulhi.rex

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AllPanesDrawerTest {
    @get:Rule val ui=createComposeRule()
    private val mac=ServerProfile.create("Shulhi MBP","https://fixture.example","mac")
    private val linux=ServerProfile.create("Ubuntu","https://linux.example","linux")
    @Test fun lastPaneScrollsAboveExpressiveFade() {
        val session=SessionItem("s","Workspace")
        val panes=(1..32).map {i->
            PaneCatalogTarget(mac,session,PaneCatalogEntry("s","p$i","Terminal",ProgramIdentity.Terminal,
                "Task $i","~/work"),null)
        }
        var opened: PaneCatalogTarget?=null
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                AllPanesDrawer(listOf(PaneCatalogSource(mac,panes,false,false)),mac.id,"s","p1",{},{}) {opened=it;true}
            }
        }
        val list=ui.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(panes.size+1)
        val last=ui.onNodeWithText("Task 32")
        assertTrue(list.getUnclippedBoundsInRoot().bottom-last.getUnclippedBoundsInRoot().bottom>=32.dp)
        last.performClick()
        ui.runOnIdle {assertEquals(panes.last(),opened)}
    }

    @Test fun allPanesSearchesRemoteDirectoriesAndKeepsTheExactServerTarget() {
        val codex=ProgramIdentity.resolve(listOf("codex"))
        val local=PaneCatalogTarget(mac,SessionItem("s","Rexling development"),
            PaneCatalogEntry("s","pane","Terminal",codex,"Local task","~/Dev/rexling"),ActivityState.WORKING)
        val remote=PaneCatalogTarget(linux,SessionItem("s","Ubuntu server"),
            PaneCatalogEntry("s","pane","Terminal",codex,"Deployment task","~/infra/builds"),null)
        val remoteState=AppState(phase="connected",sessions=listOf(remote.session),selectedSession=remote.session.id,
            windows=listOf(WindowItem("w","Terminal",listOf(BlockItem("pane","Terminal")))),
            paneCatalog=PaneCatalogSnapshot(listOf(remote.pane),partial=false,error=false))
        val sources=listOf(PaneCatalogSource(mac,listOf(local),false,false),PaneCatalog.collect(linux,remoteState))
        var opened: PaneCatalogTarget?=null
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            var allPanes by remember {mutableStateOf(false)}
            if(allPanes) AllPanesDrawer(sources,mac.id,"s","pane",{allPanes=false},{}) {opened=it;true}
            else ManagePanesDrawer(null,"",emptyMap(),emptyMap(),emptyMap(),true,false,
                {},{_,_->},{},{},onAllPanes={allPanes=true})
        }}
        ui.onNodeWithText("All panes").performClick()
        ui.onNodeWithText("Shulhi MBP").assertIsDisplayed()
        ui.onNodeWithText("Local task").assertIsDisplayed()
        ui.onNodeWithText("Local task",useUnmergedTree=true).assertPaneTitleTypography()
        ui.onNodeWithText("~/Dev/rexling",useUnmergedTree=true).assertPaneDetailTypography()
        ui.onNode(hasSetTextAction()).performTextReplacement("infra/builds")
        ui.onNodeWithText("Local task").assertDoesNotExist()
        ui.onNodeWithText("Ubuntu server").assertIsDisplayed()
        ui.onNodeWithText("Deployment task").performClick()
        ui.runOnIdle {assertEquals(remote,opened);assertNotEquals(local.key,remote.key)}
        ui.onNodeWithContentDescription("Back to pane list").performClick()
        ui.onNodeWithText("All panes").assertIsDisplayed()
    }

}
