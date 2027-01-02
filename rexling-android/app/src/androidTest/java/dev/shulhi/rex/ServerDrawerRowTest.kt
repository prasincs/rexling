package dev.shulhi.rex

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ServerDrawerRowTest {
    @get:Rule val ui=createComposeRule()

    @Test fun tappingOpensTheEditorAndSwipingKeepsTheRowInPlace() {
        val host=ServerProfile.create("Shipyard","https://shipyard.example")
        var editing by mutableStateOf(false)
        val status=ServerStatus("connected",version="0.1.0-preview.25")
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                if(editing) ServerEditor(host,onClose={editing=false},status=status) {_,_,_->null}
                else ServerDrawerRow(host,status,selected=true,unread=false,working=false,onEdit={editing=true})
            }
        }
        val row=ui.onNodeWithContentDescription("Host Shipyard")
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Connected, Viewing"))
        ui.onNodeWithText("Connected").assertDoesNotExist()
        val address=ui.onNodeWithText(host.endpoint,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val version=ui.onNodeWithText("Rex 0.1.0-preview.25",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        assertTrue(address.bottom<=version.top)
        val restingBounds=row.fetchSemanticsNode().boundsInRoot
        row.swipeForSwitcherActions()
        assertEquals(restingBounds,row.fetchSemanticsNode().boundsInRoot)
        row.performClick()
        ui.onNodeWithText("Edit remote host").assertIsDisplayed()
        ui.onNodeWithText("Shipyard").assertIsDisplayed()
    }

    @Test fun disconnectInEditorRequiresConfirmationAndRemainsOpen()=checkDisconnect(false)
    @Test fun expressiveDisconnectRequiresConfirmationAndRemainsOpen()=checkDisconnect(true)

    private fun checkDisconnect(expressive: Boolean) {
        val host=ServerProfile.create("Shipyard","https://shipyard.example")
        var status by mutableStateOf(ServerStatus("connected"))
        var disconnects=0
        var closes=0
        ui.setContent { RexTheme(false,ThemeCatalog.defaults[1]) {
            ServerEditor(host,onClose={closes++},status=status,onDisconnect={
                disconnects++
                status=ServerStatus()
            },onRemove={}) {_,_,_->null}
        }}
        val disconnect=ui.onNodeWithText("Disconnect",substring=false)
        disconnect.performScrollTo().performClick()
        ui.onNodeWithText("Disconnect host?").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {assertEquals(0,disconnects)}
        disconnect.performScrollTo().performClick()
        ui.onAllNodesWithText("Disconnect",substring=false).onLast().performClick()
        disconnect.assertIsNotEnabled()
        ui.onNodeWithText("Edit remote host").assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(1,disconnects)
            assertEquals(0,closes)
        }
    }
}
