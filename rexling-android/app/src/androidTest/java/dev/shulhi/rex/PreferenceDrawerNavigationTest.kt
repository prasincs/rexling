package dev.shulhi.rex

import android.content.pm.ActivityInfo
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreferenceDrawerNavigationTest {
    @get:Rule val ui=createEmptyComposeRule()

    @Test fun workspacePaneLayoutTogglesBeforeThemeInTerminalMenu() {
        assumeTrue(Build.VERSION.SDK_INT>=30)
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName.endsWith(".renderbench"))
        val preferences=context.getSharedPreferences("rex",0)
        val savedServers=preferences.getString("servers",null)
        val savedActiveServer=preferences.getString("active_server",null)
        val host=ServerProfile.create("Test Rex","http://127.0.0.1:1","pane-layout-test")
        preferences.edit().putString("servers",SavedServers.encode(listOf(host)))
            .putString("active_server",host.id).commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario->
                var supportsMultiPane=false
                scenario.onActivity {activity->
                    val screen=activity.windowManager.maximumWindowMetrics.bounds
                    val window=activity.windowManager.currentWindowMetrics.bounds
                    supportsMultiPane=fullWorkspaceWindow(IntSize(window.width(),window.height()),
                        IntSize(screen.width(),screen.height()),activity.resources.displayMetrics.density,activity.isInMultiWindowMode)
                }
                assumeTrue("This device can show the full workspace layout",supportsMultiPane)

                val menu=ui.onNodeWithContentDescription("Terminal menu")
                menu.performClick()
                val paneLayout=ui.onNode(hasText("Multiple panes") or hasText("Single pane")).assertIsDisplayed()
                val target=if(ui.onAllNodes(hasText("Multiple panes")).fetchSemanticsNodes().isNotEmpty()) "Multiple panes" else "Single pane"
                val opposite=if(target=="Multiple panes") "Single pane" else "Multiple panes"
                val theme=ui.onNode(hasText("Light theme") or hasText("Dark theme")).assertIsDisplayed()
                val layoutBounds=paneLayout.fetchSemanticsNode().boundsInRoot
                val themeBounds=theme.fetchSemanticsNode().boundsInRoot
                assertTrue(layoutBounds.right<=themeBounds.left && layoutBounds.top==themeBounds.top)

                paneLayout.performClick()
                menu.performClick()
                ui.onNodeWithText(opposite).assertIsDisplayed().performClick()
                menu.performClick()
                ui.onNodeWithText(target).assertIsDisplayed()
            }
        } finally {
            preferences.edit().putString("servers",savedServers).putString("active_server",savedActiveServer).commit()
        }
    }

    private fun openSettings(): String {
        if(ui.onAllNodesWithContentDescription("Terminal menu").fetchSemanticsNodes().isEmpty()) {
            ui.onNodeWithContentDescription("Settings").performClick()
            return "Settings"
        }
        ui.onNodeWithContentDescription("Terminal menu").performClick()
        ui.onNodeWithText("Settings").performScrollTo().performClick()
        return "Terminal menu"
    }

    @Test fun backReturnsFromEachSettingsPageToItsParent() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val entry=openSettings()
            ui.onNodeWithTag("Full settings page").assertIsDisplayed()
            ui.onNodeWithContentDescription("Drawer handle").assertDoesNotExist()
            ui.onNodeWithText("Settings").assertIsDisplayed()

            ui.onNodeWithText("Appearance").performScrollTo().performClick()
            ui.onNodeWithTag("Full settings page").assertIsDisplayed()
            ui.onNodeWithContentDescription("Close appearance").assertDoesNotExist()
            ui.onNodeWithText("Terminal font size").performScrollTo().assertIsDisplayed()
            ui.onNodeWithContentDescription("Increase font size").assertIsDisplayed()
            ui.onNodeWithText("App zoom").performScrollTo().assertIsDisplayed()
            ui.onNodeWithContentDescription("Increase app zoom").assertIsDisplayed()
            ui.onNodeWithText("Appearance").assertIsDisplayed()
            ui.onNodeWithText("Light theme").performScrollTo().performClick()
            ui.onNodeWithContentDescription("Back to appearance").performClick()
            ui.onNodeWithText("Appearance").assertIsDisplayed()
            ui.onNodeWithContentDescription("Back").performClick()
            ui.onNodeWithContentDescription("Back to terminal").assertIsDisplayed()

            ui.onNodeWithText("Connections").performScrollTo().performClick()
            ui.onNodeWithText("Remote hosts").performScrollTo().performClick()
            ui.onNodeWithText("Remote hosts").assertIsDisplayed()
            ui.onNodeWithContentDescription("Back from remote hosts").performClick()
            ui.onNodeWithText("Port forwards").performScrollTo().performClick()
            ui.onNodeWithText("Port forwards").assertIsDisplayed()
            ui.onNodeWithContentDescription("Back").performClick()
            ui.onNodeWithContentDescription("Back").performClick()

            ui.onNodeWithText("About Rexling").performScrollTo().performClick()
            ui.onNodeWithContentDescription("Back").performClick()
            ui.onNodeWithContentDescription("Back to terminal").assertIsDisplayed()
            ui.onNodeWithText("About Rexling").assertIsDisplayed()

            ui.onNodeWithContentDescription("Back to terminal").performClick()
            ui.onNodeWithContentDescription("Close terminal menu").assertDoesNotExist()
            ui.onNodeWithContentDescription(entry).assertIsDisplayed()
        }
    }

    @Test fun wideSettingsKeepsNavigationVisibleWhileChangingSectionsAndOpeningSubpages() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario->
            var canBeWide=false
            scenario.onActivity {activity->
                val config=activity.resources.configuration
                canBeWide=maxOf(config.screenHeightDp,config.screenWidthDp)>=760
                if(canBeWide) activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            assumeTrue("This device can show the wide Settings layout",canBeWide)
            ui.waitUntil(8_000) {
                var wide=false
                scenario.onActivity {wide=it.resources.configuration.screenWidthDp>=760}
                wide
            }
            val entry=openSettings()

            val navigation=ui.onNodeWithTag("Settings navigation").assertIsDisplayed()
            val detail=ui.onNodeWithTag("Settings detail").assertIsDisplayed()
            assertTrue(navigation.fetchSemanticsNode().boundsInRoot.right<detail.fetchSemanticsNode().boundsInRoot.left)
            val inNavigation=hasAnyAncestor(hasTestTag("Settings navigation"))
            ui.onNode(hasText("Appearance") and inNavigation).assertIsSelected()
            ui.onNodeWithText("Light theme").assertIsDisplayed()

            val keyboard=ui.onNode(hasText("Keyboard & shortcuts") and inNavigation)
            keyboard.performScrollTo().performClick().assertIsSelected()
            ui.onNodeWithText("Keyboard toolbar").performScrollTo().performClick()
            navigation.assertIsDisplayed()
            keyboard.assertIsSelected()
            ui.onNodeWithContentDescription("Back").performClick()
            ui.onNodeWithText("Keyboard toolbar").assertIsDisplayed()

            ui.onNodeWithContentDescription("Back to terminal").performClick()
            navigation.assertDoesNotExist()
            ui.onNodeWithContentDescription(entry).assertIsDisplayed()
        }
    }

}
