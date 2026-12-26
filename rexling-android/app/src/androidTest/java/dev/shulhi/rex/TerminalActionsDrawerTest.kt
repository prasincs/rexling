package dev.shulhi.rex

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.positionInRoot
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalActionsDrawerTest {
    @get:Rule val ui = createComposeRule()

    @Test fun actionsScrollWhileHeaderStaysVisible() {
        val open = mutableStateOf(true)
        val connectedHosts = mutableStateOf(2)
        val events = mutableListOf<String>()
        ui.setContent {
            RexTheme(true, ThemeCatalog.defaults[0]) {
                if (open.value) TerminalActionsDrawer(
                    title = "nvim",
                    subtitle = "Work · Shipyard",
                    buttons = listOf(
                        TerminalDrawerAction("Settings", ChromeIcon.SETTINGS, opensDrawer = true) { events += "settings" },
                        TerminalDrawerAction("Port forwarding", ChromeIcon.PORT_FORWARD, opensDrawer = true) {},
                        TerminalDrawerAction("Remote hosts", ChromeIcon.SERVER, opensDrawer = true,
                            onlineHostCount = connectedHosts.value) {},
                        TerminalDrawerAction("Light theme", ChromeIcon.SUN) { events += "theme" },
                    ),
                    sessionActions = listOf(
                        TerminalDrawerAction("New session", ChromeIcon.ADD, opensDrawer = true) {},
                        TerminalDrawerAction("Rename session", ChromeIcon.EDIT) {},
                        TerminalDrawerAction("Refresh sessions", ChromeIcon.REFRESH) {},
                        TerminalDrawerAction("Close session", ChromeIcon.CLOSE, destructive = true) {},
                    ),
                    onDismiss = { open.value = false; events += "dismiss" },
                )
            }
        }

        ui.onNodeWithText("nvim").assertIsDisplayed()
        ui.onNodeWithText("Quick actions").assertDoesNotExist()
        ui.onNodeWithText("Release control").assertDoesNotExist()
        ui.onNodeWithText("Close pane").assertDoesNotExist()
        val buttons = listOf("Settings", "Port forwarding", "Remote hosts", "Light theme")
        val bounds = buttons.map { ui.onNodeWithText(it).assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().boundsInRoot }
        val remoteHosts = ui.onNodeWithText("Remote hosts")
        remoteHosts.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "2 online hosts"))
        ui.runOnIdle { connectedHosts.value = 0 }
        remoteHosts.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0 online hosts"))
        for ((left, right) in bounds.zipWithNext()) {
            assertTrue(left.right <= right.left)
            assertEquals(left.top, right.top, 1f)
        }
        ui.onNodeWithText("Settings").performClick()
        ui.runOnIdle { assertEquals(listOf("settings"), events) }
        ui.onNodeWithText("Close session").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Close terminal menu").assertIsDisplayed()
        val rows = listOf("New session", "Rename session", "Refresh sessions", "Close session")
        for ((upper, lower) in rows.zipWithNext()) {
            val first = ui.onNodeWithText(upper).fetchSemanticsNode().layoutInfo.coordinates.positionInRoot().y
            val second = ui.onNodeWithText(lower).fetchSemanticsNode().layoutInfo.coordinates.positionInRoot().y
            assertTrue("$upper should precede $lower", first < second)
        }
        ui.onNodeWithText("Light theme").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(listOf("settings", "dismiss", "theme"), events) }
    }
}
