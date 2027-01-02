package dev.shulhi.rex

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ActivitySheetTest {
    @get:Rule val ui=createComposeRule()
    private fun record(state: String,title: String,session: String,block: String)=ActivityRecord.parse(JSONObject()
        .put("session",session).put("sessionLabel","Session $session").put("windowLabel","Tab").put("block",block)
        .put("state",state).put("kind","permission").put("title",title).put("app","codex").put("message","Reported message"))!!
    private fun capture(name: String) {
        ui.waitForIdle()
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync();Thread.sleep(300)
        File(instrumentation.targetContext.cacheDir,name).outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
    private fun expressivePanel(dark: Boolean) {
        val host=ServerProfile.create("Linux","https://linux.example","a")
        val records=listOf(record("working","Building","s1","pane1"),record("blocked","Review","s2","pane2"))
        var markedAll=false
        var marked: ActivityTarget?=null
        var opened: ActivityTarget?=null
        ui.setContent { RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
            ExpressiveSessions(emptyList(),listOf(host),"","",SessionTreeActions({},{_,_->}),
                androidx.compose.runtime.remember {SidebarNavigationState().apply {expressiveHosts=setOf("another-host")}},true,1,emptyMap(),{},{},{},{},onMarkAllSeen={markedAll=true}) {query,listPadding,statuses->
                ExpressiveActivityList(listOf(ActivitySource(host,true,false,"",false,records)),query,{opened=it},{_,_->},statuses=statuses,contentPadding=listPadding,onSeen={marked=it})
            }
        }}
        ui.onNodeWithText("Review").assertIsDisplayed()
        ui.onNodeWithText("Building").assertIsDisplayed()
        ui.onNodeWithTag("Activity unread dot ${records[1].key}",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithTag("Activity unread dot ${records[0].key}",useUnmergedTree=true).assertDoesNotExist()
        ui.onNodeWithContentDescription("Filter").performClick()
        fun option(label:String)=ui.onNode(hasText(label) and hasAnyAncestor(isPopup()))
        option("Working").performClick()
        ui.onNodeWithText("Review").assertDoesNotExist()
        option("Needs you").performClick()
        option("Working").assertIsSelected()
        option("Needs you").assertIsSelected()
        ui.onNodeWithText("Review").assertExists()
        option("All activity").performClick()
        captureExpressiveScreen("activity-$dark")
        ui.onNodeWithText("Reply").assertIsDisplayed()
        ui.onNodeWithContentDescription("Activity").assertIsSelected()
        ui.onNodeWithText("1",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Sessions").assertIsDisplayed()
        ui.onNodeWithContentDescription("New session").assertDoesNotExist()
        ui.onNodeWithContentDescription("Mark all seen").performClick()
        ui.runOnIdle {assertTrue(markedAll)}
        ui.onNodeWithContentDescription("Mark Review seen").performClick()
        ui.runOnIdle {assertEquals("pane2",marked?.record?.block);assertEquals(null,opened)}
        ui.onNodeWithText("Review").performClick()
        ui.runOnIdle {assertEquals("pane2",opened?.record?.block)}
    }
    @Test fun searchAndStatusFiltersFollowUpdatedHostActivity() {
        val host = ServerProfile.create("Linux", "https://linux.example", "host")
        val task = record("working", "Building", "s1", "pane")
        var source by mutableStateOf(ActivitySource(host, true, false, "", false, listOf(task)))
        var query by mutableStateOf("LINUX")
        var statuses by mutableStateOf(setOf(ActivityFilter.WORKING))
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[1]) {
                ExpressiveActivityList(listOf(source), query, {}, { _, _ -> }, statuses = statuses)
            }
        }
        ui.onNodeWithText("Building").assertIsDisplayed()
        ui.runOnIdle { query = "approval" }
        ui.onNodeWithText("Nothing matches.").assertIsDisplayed()
        ui.runOnIdle {
            source = source.copy(items = listOf(task.copy(state = ActivityState.BLOCKED, message = "Approval requested")))
        }
        ui.onNodeWithText("Nothing matches.").assertIsDisplayed()
        ui.runOnIdle { statuses = setOf(ActivityFilter.ATTENTION) }
        ui.onNodeWithText("Building").assertIsDisplayed()
        ui.onNodeWithContentDescription("Mark Building seen").assertIsDisplayed()
        ui.runOnIdle { source = source.copy(seen = setOf(task.key)) }
        ui.onNodeWithContentDescription("Mark Building seen").assertDoesNotExist()
    }

    @Test fun offlineHostsShareOneNoticeAndKeepTheirActivityReadable() {
        val titles=listOf("Filter operator-generated PDFs | shippdf","Clarify request | shippdf-marketing","csv-report-output-comma","Rexling client | rexling")
        val sources=listOf("Shipyard","shulhi-x13","shulhi-mbp-rex").mapIndexed {i,label->
            val host=ServerProfile.create(label,"https://host$i.example","host$i")
            val entries=listOf(listOf(0,1),listOf(2),listOf(3))[i].map {n->
                record("done",titles[n],"session","pane$n").copy(sessionLabel=listOf("ShipPDF","Work","Rexling Development")[i])
            }
            ActivitySource(host,false,false,"Connection interrupted",false,entries,entries.map {it.key}.toSet())
        }
        var refreshed=false
        ui.setContent { RexTheme(false,ThemeCatalog.defaults[1]) {
            ExpressiveSessions(emptyList(),sources.map {it.server},"","",SessionTreeActions({},{_,_->}),
                remember {SidebarNavigationState()},true,0,emptyMap(),{},{},{},{}) {query,padding,statuses->
                ExpressiveActivityList(sources,query,{},{_,_->},onRefresh={refreshed=true},selected={it.record.block=="pane3"},
                    statuses=statuses,contentPadding=padding)
            }
        }}
        ui.onNodeWithText("3 hosts offline").assertIsDisplayed()
        ui.onNodeWithText("Shipyard · shulhi-x13 · shulhi-mbp-rex").assertIsDisplayed()
        ui.onNodeWithText(titles.last()).assertIsNotEnabled()
        capture("activity-offline-review.png")
        ui.onNodeWithContentDescription("Refresh activity").performClick()
        ui.runOnIdle {assertTrue(refreshed)}
    }
    @Test fun terminalOverflowTapAndHoldOpenDifferentControls() {
        var menus=0
        var paneControls=0
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                ExpressiveTopActions(false,true,{},{menus++},onPaneControls={paneControls++})
            }
        }
        val button=ui.onNodeWithContentDescription("Terminal menu")
        button.performTouchInput {longClick()}
        ui.runOnIdle {assertEquals(1,paneControls);assertEquals(0,menus)}
        button.performClick()
        ui.runOnIdle {assertEquals(1,menus)}
    }
    @Test fun expressiveLight()=expressivePanel(false)
    @Test fun expressiveDark()=expressivePanel(true)
}
