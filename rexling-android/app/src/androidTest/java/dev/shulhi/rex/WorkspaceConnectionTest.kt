package dev.shulhi.rex

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceConnectionTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun addingASessionFromTheSidebarOpensTheFormOnTheChosenHost() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName.endsWith(".renderbench"))
        val preferences=context.getSharedPreferences("rex",0)
        MockWebServer().use { server->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.start(InetAddress.getByName("127.0.0.1"),0)
            val active=ServerProfile.create("Current Rex","http://127.0.0.1:1","current-server")
            val target=ServerProfile.create("Other Rex","http://127.0.0.1:${server.port}","other-server")
            preferences.edit().clear()
                .putString("servers",SavedServers.encode(listOf(active,target)))
                .putString("active_server",active.id)
                .commit()
            try {
                ActivityScenario.launch(MainActivity::class.java).use {
                    ui.onNodeWithText("Try preview").performClick()
                    val sidebar=hasContentDescription("Open sidebar") or
                        hasContentDescription("Show tab titles")
                    ui.waitUntil(10_000) {ui.onAllNodes(sidebar and hasClickAction()).fetchSemanticsNodes().isNotEmpty()}
                    ui.onNode(sidebar and hasClickAction()).performClick()
                    ui.onNodeWithContentDescription("New session on Other Rex").assertIsDisplayed().performClick()
                    ui.onNodeWithText("New session").assertIsDisplayed()
                    ui.onNode(hasText("Other Rex") and hasAnyAncestor(isDialog())).assertIsDisplayed()
                    ui.onNodeWithText("Create").assertIsNotEnabled()
                    assertNotNull("The selected host should start connecting",server.takeRequest(5,TimeUnit.SECONDS))
                }
            } finally {
                preferences.edit().clear().commit()
            }
        }
    }

    @Test fun lastUsedServerReconnectsWithProgressInsteadOfTheServerForm() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName.endsWith(".renderbench"))
        val preferences = context.getSharedPreferences("rex", 0)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val host = ServerProfile.create("Slow Rex", "http://127.0.0.1:${server.port}", "test-server")
            val other = ServerProfile.create("Other Rex", "http://127.0.0.1:1", "other-server")
            preferences.edit().clear()
                .putString("servers", SavedServers.encode(listOf(other, host)))
                .putString("active_server", host.id)
                .putStringSet("connected_servers", setOf(host.id))
                .commit()
            try {
                ActivityScenario.launch(MainActivity::class.java).use {
                    val progress = hasText("Connecting…") or hasText("Reconnecting…")
                    ui.waitUntil(10_000) { ui.onAllNodes(progress).fetchSemanticsNodes().isNotEmpty() }
                    ui.onNode(progress).assertIsDisplayed()
                    ui.onNode(SemanticsMatcher.expectValue(
                        SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
                    )).assertIsDisplayed()
                    ui.onNodeWithText("Connect over Tailscale").assertDoesNotExist()
                    ui.onNodeWithText("Rex server URL").assertDoesNotExist()
                    assertNotNull("Saved connection should start automatically", server.takeRequest(5, TimeUnit.SECONDS))
                }
                preferences.edit().remove("connected_servers").commit()
                ActivityScenario.launch(MainActivity::class.java).use {
                    ui.onNodeWithText("Rex server URL").assertIsDisplayed()
                }
            } finally {
                preferences.edit().clear().commit()
            }
        }
    }
}
