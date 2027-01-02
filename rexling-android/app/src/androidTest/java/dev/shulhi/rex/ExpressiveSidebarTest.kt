package dev.shulhi.rex

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ExpressiveSidebarTest {
    @get:Rule val ui=createComposeRule()
    @Test fun loadingLineFollowsOnlyTheHostFetchingTabs() {
        val local=ServerProfile.create("Workstation","https://work.example","work")
        val remote=ServerProfile.create("Build server","https://build.example","build")
        val localSession=SessionTarget(local,SessionItem("dev","Development"),
            tabItems=listOf(SessionTab("editor","Editor","editor"),SessionTab("shell","Shell","shell")))
        val remoteSession=SessionTarget(remote,SessionItem("ci","Continuous integration"))
        val loading=androidx.compose.runtime.mutableStateOf(true)
        ui.mainClock.autoAdvance=false
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                ExpressiveSessions(listOf(localSession,remoteSession),listOf(local,remote),localSession.key,"editor",
                    SessionTreeActions({},{_,_->},newTab={}),androidx.compose.runtime.remember {SidebarNavigationState()},
                    false,0,emptyMap(),{},{},{},{},hostsLoadingTabs=if(loading.value) setOf(remote.id) else emptySet())
            }
        }
        val wave=ui.onNodeWithContentDescription("Loading tabs for Build server",useUnmergedTree=true).assertIsDisplayed()
        ui.mainClock.advanceTimeBy(800)
        val pixels=wave.captureToImage().toPixelMap()
        val centers=(1 until pixels.width-1).mapNotNull {x->
            val line=(0 until pixels.height).filter {y->pixels[x,y].red<.65f}
            if(line.isEmpty()) null else line.average()
        }
        org.junit.Assert.assertTrue("Active segment should be visible",centers.isNotEmpty())
        val excursion=centers.max()-centers.min()
        val density=ui.density.density
        org.junit.Assert.assertTrue("Shallow wave, measured ${excursion/density} dp",
            excursion/density in .25..3.5)
        ui.onNodeWithContentDescription("Loading tabs for Workstation",useUnmergedTree=true).assertDoesNotExist()
        captureExpressiveScreen("sidebar-host-line")
        ui.mainClock.autoAdvance=true
        ui.runOnIdle {loading.value=false}
        ui.onNodeWithContentDescription("Loading tabs for Build server",useUnmergedTree=true).assertDoesNotExist()
    }

    @Test fun sessionLoadingReplacesOnlyPendingHosts() {
        val local=ServerProfile.create("Workstation","https://work.example","work")
        val remote=ServerProfile.create("Build server","https://build.example","build")
        val session=SessionTarget(local,SessionItem("dev","Development"),tabItems=listOf(SessionTab("editor","Editor","editor")))
        var pending by androidx.compose.runtime.mutableStateOf(setOf(local.id,remote.id))
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                ExpressiveSessions(if(local.id in pending) emptyList() else listOf(session),listOf(local,remote),"","",SessionTreeActions({},{_,_->}),
                    androidx.compose.runtime.remember {SidebarNavigationState()},false,0,emptyMap(),{},{},{},{},
                    hostsLoadingSessions=pending)
            }
        }
        ui.onNodeWithContentDescription("Loading sessions").assertIsDisplayed()
        ui.onNodeWithText(local.label).assertDoesNotExist()
        captureExpressiveScreen("sessions-all-loading")
        ui.runOnIdle {pending=setOf(remote.id)}
        ui.onNodeWithText(local.label).assertIsDisplayed()
        val pendingHost=ui.onNodeWithContentDescription("Loading sessions for Build server").assertIsDisplayed()
        assertEquals(ui.onRoot().getUnclippedBoundsInRoot().let {(it.left+it.right).value/2},
            pendingHost.getUnclippedBoundsInRoot().let {(it.left+it.right).value/2},.5f)
        ui.onNodeWithText("Editor").assertIsDisplayed()
        captureExpressiveScreen("sessions-partial")
        ui.runOnIdle {pending=emptySet()}
        ui.onNodeWithText(remote.label).assertIsDisplayed()
        ui.onNodeWithContentDescription("Loading sessions for Build server").assertDoesNotExist()
    }

    private fun checkRows(dark: Boolean) {
        val host=ServerProfile.create("Workstation","https://work.example","work")
        val second=ServerProfile.create("Laptop","https://laptop.example","laptop")
        val panes=listOf(BlockItem("editor","nvim"),BlockItem("shell","fish"))
        val window=WindowItem("tab","Editor",panes)
        val tab=SessionTab("tab","Editor","editor",directory="/dev/rexling",blocks=panes.map {it.id})
        val session=SessionTarget(host,SessionItem("project","Development"),tabItems=listOf(tab))
        var action=""
        ui.setContent {
            CompositionLocalProvider(LocalGlassEffects provides false) {
                RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                    ExpressiveSessions(listOf(session),listOf(host,second),session.key,window.id,
                        SessionTreeActions({},{_,_->action="open"},newSession={action=it.id},newTab={action=it.key},tabActions={listOf(
                            SwitcherRowAction("Rename tab",ChromeIcon.EDIT){action="rename"},
                            SwitcherRowAction("Close tab",ChromeIcon.CLOSE,destructive=true){action="close"})}),
                        androidx.compose.runtime.remember {SidebarNavigationState()},false,0,emptyMap(),{},{},{},{action=it?.id.orEmpty()})

                }
            }
        }
        // A uniform sidebar stays the same color all the way through the blur.
        val image=ui.onRoot().captureToImage().toPixelMap()
        val x=image.width/2
        assertEquals(image[x,image.height/2],image[x,image.height-2])
        if(!dark) assertEquals(androidx.compose.ui.graphics.Color.White,image[x,image.height-2])
        val row=ui.onNodeWithText("Editor")
        row.assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").assertIsDisplayed()
        val heading=ui.onNodeWithText("Workstation",useUnmergedTree=true).getUnclippedBoundsInRoot()
        val sessionName=ui.onNodeWithText("Development",useUnmergedTree=true).getUnclippedBoundsInRoot()
        assertEquals(23f,(heading.left-sessionName.left).value,.5f)
        org.junit.Assert.assertTrue(sessionName.top-heading.bottom in 0.dp..16.dp)
        ui.onNodeWithContentDescription("New session").performClick()
        ui.onNodeWithText("New session on").assertIsDisplayed()
        captureExpressiveScreen("new-session-$dark")
        ui.onNode(hasText("Laptop") and hasAnyAncestor(isPopup())).performClick()
        ui.runOnIdle {assertEquals(second.id,action);action=""}
        ui.onNodeWithText("Laptop").performTouchInput { longClick() }
        ui.onNodeWithText("New session").performClick()
        ui.runOnIdle {assertEquals(second.id,action)}
        ui.onNodeWithText("Development").performTouchInput { longClick() }
        ui.onNodeWithText("New tab").performClick()
        ui.runOnIdle {assertEquals(session.key,action); action=""}
        captureExpressiveScreen("sidebar-$dark")
        ui.onNodeWithContentDescription("Filter").performClick()
        ui.onNode(hasText("Workstation") and isSelectable()).performClick()
        ui.onNode(hasText("Laptop") and isSelectable()).performClick()
        ui.onNode(hasText("Laptop") and isSelectable()).assertIsSelected()
        ui.onNode(hasText("Workstation") and isSelectable()).assertIsSelected()
        captureExpressiveScreen("host-filter-$dark")
        val firstBounds=ui.onNode(hasText("Workstation") and isSelectable()).getUnclippedBoundsInRoot()
        val nextBounds=ui.onNode(hasText("Laptop") and isSelectable()).getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue(nextBounds.top-firstBounds.bottom >= 3.5.dp)
        ui.onNodeWithContentDescription("Filter by ${tab.program.label}").assertDoesNotExist()
        ui.onNode(hasText("Laptop") and isSelectable()).performClick()
        ui.onNodeWithText("All sessions").performClick()
        row.swipeForSwitcherActions()
        captureExpressiveScreen("sidebar-swiped-$dark")
        row.assertIsDisplayed().performTouchInput {click()}
        ui.runOnIdle {assertEquals("",action)}
        row.swipeForSwitcherActions()
        ui.onNodeWithContentDescription("Rename tab").performClick()
        ui.runOnIdle {assertEquals("rename",action)}
    }
    @Test fun fullCatalogDismissesAnOpenNativeKeyboard() {
        val open=androidx.compose.runtime.mutableStateOf(false)
        lateinit var editor: android.widget.EditText
        ui.setContent {
            androidx.compose.foundation.layout.Box {
                androidx.compose.ui.viewinterop.AndroidView(factory={context->
                    android.widget.EditText(context).also {editor=it}
                })
                if(open.value) ExpressiveCatalogPanel(false,{}) {}
            }
        }
        fun keyboardVisible()=ui.runOnIdle {
            androidx.core.view.ViewCompat.getRootWindowInsets(editor)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true
        }
        ui.runOnIdle {
            editor.requestFocus()
            androidx.core.view.ViewCompat.getWindowInsetsController(editor)?.show(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        ui.waitUntil(5000) {keyboardVisible()}
        ui.runOnIdle {open.value=true}
        ui.waitUntil(5000) {!keyboardVisible()}
    }

    @Test fun pinnedCatalogLeavesAdjacentPaneInteractive() {
        val pinned=androidx.compose.runtime.mutableStateOf(false)
        val savedWidth=androidx.compose.runtime.mutableStateOf(267.dp)
        val preview=androidx.compose.runtime.mutableStateOf<androidx.compose.ui.unit.Dp?>(null)
        val hidden=androidx.compose.runtime.mutableStateOf(false)
        var keyboardClicks=0
        var paneClicks=0
        var dismissals=0
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                    androidx.compose.material3.TextButton({paneClicks++},Modifier.align(Alignment.CenterEnd)) {
                        androidx.compose.material3.Text("Terminal pane")
                    }
                    val width=preview.value ?: savedWidth.value
                    if(hidden.value) androidx.compose.foundation.layout.Box(Modifier.align(Alignment.BottomStart)) {
                        ExpressiveDock("Shell","Session",1,false,false,{},{},null,{},wide=true,
                            onRestoreSidebar={hidden.value=false}) {}
                    } else ExpressiveCatalogPanel(true,{dismissals++},if(pinned.value) width else 0.dp,
                        resizeHandle={SidebarResizeHandle(width,ExpressiveSidebarMinWidth,360.dp,true,
                            onPreview={preview.value=it},onCommit={savedWidth.value=it})}) {
                        ExpressiveSessions(emptyList(),emptyList(),"","",SessionTreeActions({},{_,_->}),
                            androidx.compose.runtime.remember {SidebarNavigationState()},false,0,emptyMap(),{},{},{},{},
                            pinned=pinned.value,onTogglePin={pinned.value=!pinned.value},
                            onHide=if(pinned.value) ({hidden.value=true}) else null,
                            onKeyboard=if(pinned.value) ({keyboardClicks++}) else null)
                    }
                }
            }
        }
        ui.onNodeWithContentDescription("Pin sidebar").performClick()
        ui.onNodeWithContentDescription("Resize sidebar").performTouchInput {
            swipe(center,center.copy(x=center.x-100.dp.toPx()))
        }
        ui.runOnIdle {assertEquals(ExpressiveSidebarMinWidth,savedWidth.value);assertEquals(false,hidden.value)}
        val footer=listOf("Hide sidebar","Show keyboard","New session").map {
            ui.onNodeWithContentDescription(it).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val headerButton=ui.onNodeWithContentDescription("Filter").getUnclippedBoundsInRoot()
        footer.forEach { button ->
            assertEquals(footer.first().width.value,button.width.value,.5f)
            assertEquals(headerButton.height.value,button.height.value,.5f)
        }
        assertEquals(footer[0].top,footer[1].top)
        assertEquals(footer[1].top,footer[2].top)
        assertEquals(4f,(footer[2].left-footer[1].right).value,.5f)
        ui.onNodeWithContentDescription("Hide sidebar").performTouchInput {click()}
        ui.onNodeWithContentDescription("Unpin sidebar").assertDoesNotExist()
        val restore=ui.onNodeWithContentDescription("Show pinned sidebar").assertIsDisplayed()
        val tabs=ui.onNodeWithContentDescription("Tabs, 1").getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue(restore.getUnclippedBoundsInRoot().right < tabs.left)
        val restoreBounds=restore.getUnclippedBoundsInRoot()
        val keyboard=ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
        assertEquals((keyboard.right-keyboard.left).value,(restoreBounds.right-restoreBounds.left).value,.5f)
        assertEquals((keyboard.bottom-keyboard.top).value,(restoreBounds.bottom-restoreBounds.top).value,.5f)
        restore.performClick()
        ui.runOnIdle {assertEquals(true,pinned.value);assertEquals(ExpressiveSidebarMinWidth,savedWidth.value)}
        val buttons=listOf("Unpin sidebar","Filter","Search","More").map {
            ui.onNodeWithContentDescription(it).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        buttons.zipWithNext().forEach {(left,right)->
            assertEquals(left.top,right.top)
            org.junit.Assert.assertTrue(right.left-left.right >= 3.5.dp)
        }
        ui.onNodeWithContentDescription("Show keyboard").assertIsDisplayed().performClick()
        ui.runOnIdle {assertEquals(1,keyboardClicks)}
        ui.onNodeWithText("Terminal pane").performTouchInput {click()}
        ui.runOnIdle {assertEquals(1,paneClicks);assertEquals(0,dismissals)}
        ui.onNodeWithContentDescription("Unpin sidebar").performClick()
        ui.onNodeWithContentDescription("Back").assertIsDisplayed()
    }
    @Test fun pinnedFloatingPanePickerKeepsItsWidth() {
        var width by androidx.compose.runtime.mutableStateOf(250.dp)
        var activity by androidx.compose.runtime.mutableStateOf(false)
        var chosen=""
        var active by androidx.compose.runtime.mutableStateOf<String?>(null)
        val panes=listOf(BlockItem("logs","Build logs"),BlockItem("shell","Build shell"))
        val host=ServerProfile.create("Workstation","https://work.example","work")
        val session=SessionTarget(host,SessionItem("dev","Development"),
            tabItems=listOf(SessionTab("editor","Editor","editor"),SessionTab("shell","Shell","shell")))
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                androidx.compose.foundation.layout.Box(Modifier.width(width).height(400.dp).testTag("Pinned sidebar")) {
                    ExpressiveSessions(listOf(session),listOf(host),session.key,"editor",SessionTreeActions({},{_,_->}),
                        androidx.compose.runtime.remember {SidebarNavigationState()},activity,0,emptyMap(),{activity=it},{},{},{chosen="new"},
                        pinned=true,onTogglePin={},onHide={},onKeyboard={},onMarkAllSeen={chosen="seen"},
                        floatingButton={modifier->ExpressiveFloatingPaneButton(panes,active,emptyMap(),emptyMap(),emptyMap(),emptyMap(),
                            true,{active=if(it==active) null else it},{},modifier)})
                }
            }
        }
        fun capture(state: String) {
            val dir=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            java.io.File(dir,"pinned-floating-$state.png").outputStream().use {
                ui.onNodeWithTag("Pinned sidebar").captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
        }
        val hide=ui.onNodeWithContentDescription("Hide sidebar")
        for(testWidth in listOf(224.dp,360.dp)) {
            ui.runOnIdle {width=testWidth; activity=false}
            val button=ui.onNodeWithContentDescription("Floating panes")
            hide.assertIsDisplayed()
            val collapsedWidth=button.getUnclippedBoundsInRoot().width
            assertEquals((testWidth-8.dp).value,collapsedWidth.value,.6f)
            if(testWidth==224.dp) capture("minimized")
            button.performClick()
            button.assertDoesNotExist()
            if(testWidth==224.dp) capture("expanded")
            ui.onNodeWithText("Build logs").performClick()
            ui.onNode(hasText("Build logs") and isSelected()).assertIsDisplayed()
            if(testWidth==224.dp) capture("active")
            ui.onNodeWithText("Build shell").performClick()
            ui.onNode(hasText("Build shell") and isSelected()).assertIsDisplayed()
            if(testWidth==224.dp) capture("active-bottom")
            ui.onNode(hasText("Build shell") and isSelected()).performClick()
            button.assertIsDisplayed()
            assertEquals(collapsedWidth,button.getUnclippedBoundsInRoot().width)
            hide.assertIsDisplayed()
            ui.onNodeWithContentDescription("Sessions").performClick()
            ui.onNodeWithContentDescription("New session").performClick()
            ui.runOnIdle {assertEquals("new",chosen)}
            ui.onNodeWithContentDescription("Activity").performClick()
            ui.onNodeWithContentDescription("Mark all seen").performClick()
            ui.runOnIdle {assertEquals("seen",chosen)}
        }
    }

    @Test fun ungroupedHostUsesAvailableWidthAndWrapsWithItsIcon() {
        val host = ServerProfile.create("Development MacBook", "https://mac.example", "mac")
        val session = SessionTarget(host, SessionItem("1", "Build tools"))
        var width by androidx.compose.runtime.mutableStateOf(340.dp)
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[1]) {
                androidx.compose.foundation.layout.Box(Modifier.width(width)) {
                    ExpressiveSessions(listOf(session), listOf(host), session.key, "",
                        SessionTreeActions({}, { _, _ -> }, newTab = {}),
                        androidx.compose.runtime.remember { SidebarNavigationState().apply { groupByHost = false } },
                        false, 0, emptyMap(), {}, {}, {}, {})
                }
            }
        }
        val title = ui.onNodeWithText("Build tools", useUnmergedTree = true)
        val name = ui.onNodeWithText(host.label, useUnmergedTree = true)
        for (available in listOf(340.dp, 224.dp)) {
            ui.runOnIdle { width = available }
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            name.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(results) }
            org.junit.Assert.assertFalse(results.single().isLineEllipsized(0))
            val titleBounds = title.getUnclippedBoundsInRoot()
            val hostBounds = name.getUnclippedBoundsInRoot()
            if (available == 340.dp) org.junit.Assert.assertTrue(hostBounds.left > titleBounds.right)
            else org.junit.Assert.assertTrue(hostBounds.top >= titleBounds.bottom)
        }
    }

    @Test fun sessionFilterCanSortAcrossHostsAndRestoreGrouping() {
        val mac=ServerProfile.create("Mac","https://mac.example","mac")
        val linux=ServerProfile.create("Linux","https://linux.example","linux")
        val alpha=SessionTarget(mac,SessionItem("1","Alpha"))
        val zebra=SessionTarget(linux,SessionItem("1","Zebra"))
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                ExpressiveSessions(listOf(alpha,zebra),listOf(mac,linux),alpha.key,"",SessionTreeActions({},{_,_->}),
                    androidx.compose.runtime.remember {SidebarNavigationState()},false,0,emptyMap(),{},{},{},{},
                    latestActivity=mapOf(zebra.key to 2L,alpha.key to 1L))
            }
        }
        fun choose(label: String) {
            ui.onNodeWithContentDescription("Filter").performClick()
            ui.onNodeWithText(label).performScrollTo().performClick()
        }
        fun top(label: String)=ui.onNodeWithText(label,useUnmergedTree=true).getUnclippedBoundsInRoot().top
        choose("Latest activity")
        choose("Group by host")
        org.junit.Assert.assertTrue(top("Zebra")<top("Alpha"))
        choose("Alphabetical")
        org.junit.Assert.assertTrue(top("Alpha")<top("Zebra"))
        choose("Group by host")
        org.junit.Assert.assertTrue(top("Mac")<top("Alpha") && top("Linux")<top("Zebra"))
    }

    @Test fun activityCountHasCircularBoundsAcrossDigitCounts() {
        var count by androidx.compose.runtime.mutableIntStateOf(1)
        var fill = Color.Transparent
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                fill = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer
                ExpressiveSessions(emptyList(),emptyList(),"","",SessionTreeActions({},{_,_->}),
                    androidx.compose.runtime.remember {SidebarNavigationState()},false,count,emptyMap(),{},{},{},{})
            }
        }
        for (value in listOf(1,12,100)) {
            ui.runOnIdle { count=value }
            val pixels=ui.onNodeWithContentDescription("Activity").captureToImage().toPixelMap()
            val points=buildList {
                for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                    if (pixels[x,y].toArgb()==fill.toArgb()) add(x to y)
                }
            }
            val left=points.minOf {it.first}
            val top=points.minOf {it.second}
            val width=points.maxOf {it.first}-left+1
            val height=points.maxOf {it.second}-top+1
            assertEquals(width.toFloat(),height.toFloat(),1f)
            org.junit.Assert.assertFalse((left to top) in points)
        }
    }

    @Test fun sidebarTabsMoveBelowActionsWhenBothLabelsCannotFit() {
        var width by androidx.compose.runtime.mutableStateOf(240.dp)
        ui.setContent {
            androidx.compose.foundation.layout.Box(Modifier.width(width)) {
                ExpressiveSessions(emptyList(),emptyList(),"","",SessionTreeActions({},{_,_->}),
                    androidx.compose.runtime.remember {SidebarNavigationState()},false,0,emptyMap(),{},{},{},{},
                    pinned=true,onTogglePin={})
            }
        }
        for(narrow in listOf(true,false,true)) {
            ui.runOnIdle {width=if(narrow) 240.dp else 405.dp}
            val title=ui.onNodeWithText("Sessions").getUnclippedBoundsInRoot()
            val pin=ui.onNodeWithContentDescription("Unpin sidebar").getUnclippedBoundsInRoot()
            val more=ui.onNodeWithContentDescription("More").getUnclippedBoundsInRoot()
            if(narrow) {
                org.junit.Assert.assertTrue(title.top>=pin.bottom)
                assertEquals((width-16.dp).value,(more.right-pin.left).value,.6f)
            } else {
                org.junit.Assert.assertTrue(title.top<more.bottom && title.right<=pin.left)
            }
        }
    }

    @Test fun hostHeadingStaysAboveSessionAtPinnedWidths() {
        val width=androidx.compose.runtime.mutableStateOf(360.dp)
        val host=ServerProfile.create("Production workstation","https://work.example","work")
        val session=SessionTarget(host,SessionItem("project","Rexling Development"),tabItems=emptyList())
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                androidx.compose.foundation.layout.Box(Modifier.width(width.value)) {
                    ExpressiveSessions(listOf(session),listOf(host),session.key,"",SessionTreeActions({},{_,_->}),
                        androidx.compose.runtime.remember {SidebarNavigationState()},false,0,emptyMap(),{},{},{},{})
                }
            }
        }
        val title=ui.onNodeWithText(session.session.label,useUnmergedTree=true)
        val label=ui.onNodeWithText(host.label,useUnmergedTree=true)
        fun hostEllipsized(): Boolean {
            val layouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            label.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {it(layouts)}
            return layouts.single().isLineEllipsized(0)
        }
        org.junit.Assert.assertTrue(label.getUnclippedBoundsInRoot().bottom <= title.getUnclippedBoundsInRoot().top)
        ui.runOnIdle {width.value=224.dp}
        org.junit.Assert.assertTrue(label.getUnclippedBoundsInRoot().bottom <= title.getUnclippedBoundsInRoot().top)
        assertEquals(false,hostEllipsized())
        ui.runOnIdle {width.value=118.dp}
        assertEquals(true,hostEllipsized())
    }
    @Test fun lastTabScrollsClearOfCompactFloatingFooter() {
        val host=ServerProfile.create("Workstation","https://work.example","work")
        val tabs=(1..32).map { SessionTab("tab-$it","Editor $it","pane-$it") }
        val session=SessionTarget(host,SessionItem("project","Development"),tabItems=tabs)
        var opened=""
        ui.setContent {
            androidx.compose.foundation.layout.Box(Modifier.width(224.dp)) {
                ExpressiveSessions(listOf(session),listOf(host),session.key,tabs.first().id,
                    SessionTreeActions({},{_,tab->opened=tab.id}),androidx.compose.runtime.remember {SidebarNavigationState()},
                    false,0,emptyMap(),{},{},{},{},pinned=true,onTogglePin={},onHide={},onKeyboard={})
            }
        }
        val list=ui.onNode(hasScrollToIndexAction())
        val footer=ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue(list.getUnclippedBoundsInRoot().bottom > footer.bottom)
        list.performScrollToIndex(6)
        captureExpressiveScreen("sidebar-under-footer")
        list.performScrollToIndex(tabs.size+1)
        val last=ui.onNodeWithText("Editor 32")
        org.junit.Assert.assertTrue(last.getUnclippedBoundsInRoot().bottom <= footer.top-63.dp)
        last.performTouchInput { click() }
        ui.runOnIdle {assertEquals(tabs.last().id,opened)}
    }

    @Test fun listStaysSharpAndFadesBehindFooter() {
        ui.setContent {
            ExpressiveSessions(emptyList(),emptyList(),"","",SessionTreeActions({},{_,_->}),
                androidx.compose.runtime.remember {SidebarNavigationState()},true,0,emptyMap(),{},{},{},{},
                activityList={_,_,_ ->
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color.White)
                        for (x in 0 until size.width.toInt() step 6) {
                            drawLine(Color.Black,Offset(x.toFloat(),0f),Offset(x.toFloat(),size.height),3f)
                        }
                    }
                })
        }
        val image=ui.onRoot().captureToImage().toPixelMap()
        fun contrast(y: Int): Float {
            val samples=(image.width/2 until image.width/2+18).map {image[it,y].red}
            return samples.max()-samples.min()
        }
        org.junit.Assert.assertTrue("List details above the footer must stay sharp",contrast(image.height/2)>.95f)
        val footerTop = ui.onNodeWithContentDescription("Mark all seen").getUnclippedBoundsInRoot().top
        val y = with(ui.density) { (footerTop-36.dp).roundToPx() }
        org.junit.Assert.assertTrue("Rows should fade as they reach the buttons",contrast(y) in .35f.. .98f)
        org.junit.Assert.assertTrue("Rows should disappear before the buttons",contrast(with(ui.density) { (footerTop-7.dp).roundToPx() })<.05f)
        val brightest = (image.width/2 until image.width/2+18).maxOf {image[it,y].red}
        org.junit.Assert.assertTrue("White gaps between strokes must stay white",brightest > .99f)
        org.junit.Assert.assertTrue("Rows should disappear at the bottom edge",contrast(image.height-2)<.05f)
    }

    @Test fun sidebarRowsRevealFromTopToBottom() {
        val progress=androidx.compose.runtime.mutableFloatStateOf(.5f)
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                CompositionLocalProvider(LocalSidebarReveal provides {progress.floatValue}) {
                    SidebarList(Modifier.width(60.dp).height(90.dp).testTag("rows"),
                        androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        items(3) {
                            Canvas(Modifier.width(60.dp).height(30.dp)) { drawRect(Color.Black) }
                        }
                    }
                }
            }
        }
        fun sample() = ui.onNodeWithTag("rows").captureToImage().toPixelMap()
        val midway=sample()
        val x=midway.width/2
        org.junit.Assert.assertTrue(midway[x,midway.height/6].red < .05f)
        org.junit.Assert.assertTrue(midway[x,midway.height/2].red in .25f.. .75f)
        org.junit.Assert.assertTrue(midway[x,5*midway.height/6].red > .9f)
        ui.runOnIdle { progress.floatValue=1f }
        val open=sample()
        org.junit.Assert.assertTrue(open[x,5*open.height/6].red < .05f)
    }

    @Test fun lightRows()=checkRows(false)
    @Test fun darkRows()=checkRows(true)
}
